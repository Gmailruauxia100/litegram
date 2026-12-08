package app.exteraless.settings;

import static app.exteraless.settings.LitegramSettingsActivity.bannerOption;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.LruCache;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.TLObject;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.MainTabsActivity;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.Forum.ForumUtilities;

import java.util.List;

public final class LitegramBanners {
    private static final LruCache<String, Boolean> seen = new LruCache<>(128);
    private static final Runnable flush = LitegramBanners::showPending;
    private static MessageObject pending;
    private static SoundPool sound;
    private static int soundId;
    private static boolean soundReady;
    private static long soundTime;

    private LitegramBanners() {}

    public static void onMessages(int account, long dialogId, List<MessageObject> messages) {
        if (ApplicationLoader.mainInterfacePaused || !bannerOption("enabled") || DialogObject.isEncryptedDialog(dialogId)) return;
        BaseFragment visible = eligibleFragment();
        if (visible == null || (!bannerOption("other_accounts") && account != UserConfig.selectedAccount)) return;

        MessagesController controller = MessagesController.getInstance(account);
        TLRPC.Chat chat = dialogId < 0 ? controller.getChat(-dialogId) : null;
        TLRPC.User user = dialogId > 0 ? controller.getUser(dialogId) : null;
        if (chat == null && user == null) return;
        if (chat != null && ChatObject.isNotInChat(chat)) return;
        String source = user != null ? (user.bot ? "bots" : "private")
                : (ChatObject.isChannelAndNotMegaGroup(chat) ? "channels" : "groups");
        if (!bannerOption(source)) return;
        TLRPC.Dialog dialog = controller.getDialog(dialogId);
        if (!bannerOption("archive") && dialog != null && dialog.folder_id == 1) return;

        int now = org.telegram.tgnet.ConnectionsManager.getInstance(account).getCurrentTime();
        for (MessageObject message : messages) {
            if (message.isOut() || !message.isUnread() || message.getId() == 0
                    || message.isSponsored() || now - message.messageOwner.date > 120) continue;
            boolean mentioned = message.messageOwner.mentioned;
            if (bannerOption("mentions") && !mentioned) continue;
            if (!bannerOption("muted") && !mentioned && controller.isDialogMuted(dialogId, message.getTopicId())) continue;
            if (isOpen(visible, message)) continue;

            String key = account + ":" + dialogId + ":" + message.getId();
            if (seen.get(key) != null) continue;
            seen.put(key, Boolean.TRUE);
            if (pending == null) AndroidUtilities.runOnUIThread(flush, 250);
            if (pending == null || pending.messageOwner.date <= message.messageOwner.date) pending = message;
        }
    }

    private static BaseFragment eligibleFragment() {
        if (ApplicationLoader.mainInterfacePaused || SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter) return null;
        BaseFragment visible = LaunchActivity.getSafeLastFragment();
        if (visible == null || visible.getParentActivity() == null || visible.getLayoutContainer() == null || visible.isFinished) return null;
        if (bannerOption("chat_list_only")) {
            BaseFragment current = visible instanceof MainTabsActivity tabs ? tabs.getCurrentVisibleFragment() : visible;
            if (!(current instanceof DialogsActivity)) return null;
        }
        return visible;
    }

    private static boolean isOpen(BaseFragment visible, MessageObject message) {
        return visible instanceof ChatActivity chat && visible.getCurrentAccount() == message.currentAccount
                && chat.getDialogId() == message.getDialogId()
                && (chat.getTopicId() == 0 || chat.getTopicId() == message.getTopicId());
    }

    private static void showPending() {
        MessageObject message = pending;
        pending = null;
        BaseFragment visible = eligibleFragment();
        if (message == null || visible == null || !bannerOption("enabled") || isOpen(visible, message)) return;
        int account = message.currentAccount;
        if (account != UserConfig.selectedAccount && !bannerOption("other_accounts")) return;
        long dialogId = message.getDialogId();
        MessagesController controller = MessagesController.getInstance(account);
        TLRPC.Chat chat = dialogId < 0 ? controller.getChat(-dialogId) : null;
        TLRPC.User user = dialogId > 0 ? controller.getUser(dialogId) : null;
        if (user == null && chat == null) return;
        String title = DialogObject.getDialogTitle(chat != null ? chat : user);
        if (chat != null && message.getTopicId() > 0) {
            TLRPC.TL_forumTopic topic = controller.getTopicsController().findTopic(chat.id, message.getTopicId());
            if (topic != null && !TextUtils.isEmpty(topic.title)) title += " · " + topic.title;
        }
        if (account != UserConfig.selectedAccount) {
            TLRPC.User self = UserConfig.getInstance(account).getCurrentUser();
            if (self != null) title = DialogObject.getDialogTitle(self) + " · " + title;
        }
        CharSequence body = getString(R.string.LgBannerNewMessage);
        if (bannerOption("text") && MessagesController.getNotificationsSettings(account).getBoolean("EnableInAppPreview", true)
                && !message.isSecretMedia() && !message.isSensitive() && !TextUtils.isEmpty(message.messageText)) {
            body = message.messageText.subSequence(0, Math.min(256, message.messageText.length()));
        }
        show(visible, title, body, chat != null ? chat : user, account, message);
        if (bannerOption("sound") && !message.messageOwner.silent) playSound();
    }

    private static void open(MessageObject message) {
        LaunchActivity activity = LaunchActivity.instance;
        if (activity == null || eligibleFragment() == null) return;
        int account = message.currentAccount;
        if (account != UserConfig.selectedAccount) {
            if (!UserConfig.getInstance(account).isClientActivated()) return;
            activity.switchToAccount(account, true);
        }
        BaseFragment visible = LaunchActivity.getSafeLastFragment();
        if (visible == null) return;
        Bundle args = new Bundle();
        long dialogId = message.getDialogId();
        args.putLong(dialogId < 0 ? "chat_id" : "user_id", Math.abs(dialogId));
        args.putInt("message_id", message.getId());
        if (!MessagesController.getInstance(account).checkCanOpenChat(args, visible)) return;
        ChatActivity chat = new ChatActivity(args);
        chat.setCurrentAccount(account);
        long topicId = message.getTopicId();
        if (ChatObject.isForum(account, dialogId) && topicId > 0) {
            ForumUtilities.applyTopic(chat, MessagesStorage.TopicKey.of(dialogId, topicId));
        }
        activity.presentFragment(chat);
    }

    public static void preview(BaseFragment fragment) {
        int account = fragment.getCurrentAccount();
        show(fragment, getString(R.string.LgInAppBanners), getString(R.string.LgBannerPreviewText),
                UserConfig.getInstance(account).getCurrentUser(), account, null);
        if (bannerOption("sound")) playSound();
    }

    private static void show(BaseFragment fragment, String title, CharSequence content, TLObject peer,
                             int account, MessageObject message) {
        BulletinFactory factory = BulletinFactory.of(fragment);
        Bulletin.TwoLineBackupLayout layout = new Bulletin.TwoLineBackupLayout(factory.getContext(), fragment.getResourceProvider());
        layout.titleTextView.setText(title);
        layout.titleTextView.setSingleLine(true);
        layout.titleTextView.setEllipsize(TextUtils.TruncateAt.END);
        layout.subtitleTextView.setText(content);
        layout.subtitleTextView.setMaxLines(2);
        layout.subtitleTextView.setEllipsize(TextUtils.TruncateAt.END);
        if (peer != null) {
            AvatarDrawable placeholder = new AvatarDrawable();
            if (peer instanceof TLRPC.Chat chat) placeholder.setInfo(account, chat);
            else if (peer instanceof TLRPC.User user) placeholder.setInfo(account, user);
            layout.imageView.getImageReceiver().setCurrentAccount(account);
            layout.imageView.setRoundRadius(AndroidUtilities.dp(16));
            layout.imageView.setForUserOrChat(peer, placeholder);
        } else {
            layout.hideImage();
        }

        LitegramSettingsActivity.BannerAction action = LitegramSettingsActivity.bannerAction();
        if (action != LitegramSettingsActivity.BannerAction.NONE) {
            CharSequence label = action == LitegramSettingsActivity.BannerAction.OPEN
                    ? LitegramSettingsActivity.openLabel() : getString(action.label);
            Bulletin.UndoButton button = new Bulletin.UndoButton(factory.getContext(), true, fragment.getResourceProvider())
                    .setText(label).setUndoAction(() -> {
                        if (message == null || eligibleFragment() == null) return;
                        switch (action) {
                            case OPEN -> open(message);
                            case READ -> MessagesController.getInstance(account).markDialogAsRead(
                                    message.getDialogId(), message.getId(), message.getId(), message.messageOwner.date,
                                    false, message.getTopicId(), 0, true, 0);
                        }
                    });
            button.undoTextView.setSingleLine(true);
            button.undoTextView.setEllipsize(TextUtils.TruncateAt.END);
            button.undoTextView.setMaxWidth(AndroidUtilities.dp(96));
            layout.setButton(button);
        }

        Bulletin bulletin = factory.create(layout, 4500);
        if (message != null) {
            layout.setOnClickListener(v -> {
                bulletin.hide();
                open(message);
            });
        }
        bulletin.show(!bannerOption("bottom"));
    }

    private static void playSound() {
        Context context = ApplicationLoader.applicationContext;
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null || audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return;
        long now = SystemClock.elapsedRealtime();
        if (now - soundTime < 1300) return;
        soundTime = now;
        if (sound == null) {
            sound = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
            sound.setOnLoadCompleteListener((pool, sample, status) -> {
                soundReady = status == 0;
                if (soundReady && !ApplicationLoader.mainInterfacePaused && !SharedConfig.appLocked
                        && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL && bannerOption("sound")) {
                    pool.play(sample, .45f, .45f, 1, 0, 1f);
                }
            });
            soundId = sound.load(context, R.raw.litegram_chime, 1);
        } else if (soundReady) {
            sound.play(soundId, .45f, .45f, 1, 0, 1f);
        }
    }
}
