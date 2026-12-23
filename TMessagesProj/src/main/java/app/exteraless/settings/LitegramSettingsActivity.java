package app.exteraless.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.content.SharedPreferences;
import android.view.View;
import android.text.InputFilter;
import android.text.TextUtils;
import android.widget.EditText;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.LayoutHelper;
import android.widget.FrameLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import app.exteraless.chats.ChatsConfig;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.ProxyListActivity;
import org.telegram.ui.SettingsActivity;
import org.telegram.ui.WsProxySettingsDialog;
import org.telegram.ui.XrayImportDialog;

import java.util.ArrayList;

public class LitegramSettingsActivity extends BaseFragment {
    private static final int TRAFFIC = 1, XRAY = 2, WS_PROXY = 19, PROXY = 3, NOTIFICATIONS = 4;
    private static final int APPEARANCE = 5, PREVIEW = 7, HIDE_PRIVATE = 8, HIDE_GROUP = 9, HIDE_CHANNEL = 10;

    private static final int QUANTA = 11, BANNER_ACTION = 12, BANNER_LABEL = 13, CONFIRM_JOIN = 14;
    private static final int HIDE_BOT_OPEN = 15, TYPING_STICKER = 16, HIDE_BIRTHDAYS = 17;
    private static final int SOUND_CHOICE = 18, INFINITE_ROUND = 20, MATERIAL_ACCENT = 21, PICK_AUDIO = 7193;
    private static final String ACTION_KEY = "litegram_banner_action";
    private static final String LABEL_KEY = "litegram_banner_open_label";

    enum BannerAction {
        OPEN(R.string.Open), READ(R.string.MarkAsRead), NONE(R.string.None);

        final int label;
        BannerAction(int label) { this.label = label; }
    }

    private enum Page { HOME, NOTIFICATIONS, QUANTA }

    private static final String[] KEYS = {
            "forward", "enabled", "private", "groups", "channels", "bots", "muted", "archive",
            "mentions", "other_accounts", "chat_list_only", "bottom", "text", "sound"
    };
    private static final int[] LABELS = {
            R.string.LgConfirmForward, R.string.LgBannerEnabled, R.string.LgBannerPrivate,
            R.string.LgBannerGroups, R.string.LgBannerChannels, R.string.LgBannerBots,
            R.string.LgBannerMuted, R.string.LgBannerArchive, R.string.LgBannerMentions,
            R.string.LgBannerAccounts, R.string.LgBannerList, R.string.LgBannerBottom,
            R.string.LgBannerText, R.string.LgBannerSound
    };

    private static final int TOGGLE = 100;
    private final Page page;
    private AboutHeaderCell header;
    private UniversalRecyclerView list;
    private View statusBarScrim;
    private View actionBarBackdrop;

    public LitegramSettingsActivity() { this(Page.HOME); }

    private LitegramSettingsActivity(Page page) { this.page = page; }

    private static SharedPreferences preferences() {
        return MessagesController.getGlobalMainSettings();
    }

    private static String key(int index) { return "litegram_ui_" + KEYS[index]; }

    public static boolean confirmForwards() { return enabled(0); }

    public static boolean confirmJoining() {
        return preferences().getBoolean("litegram_confirm_join", false);
    }

    public static boolean hideBirthdayAlerts() {
        return preferences().getBoolean("litegram_hide_birthdays", false);
    }

    public static boolean infiniteRoundVideos() {
        return preferences().getBoolean("litegram_infinite_round_videos", true);
    }

    static BannerAction bannerAction() {
        String saved = preferences().getString(ACTION_KEY, BannerAction.OPEN.name());
        for (BannerAction action : BannerAction.values()) {
            if (action.name().equals(saved)) return action;
        }
        return BannerAction.OPEN;
    }

    static String openLabel() {
        String label = preferences().getString(LABEL_KEY, "");
        return TextUtils.isEmpty(label) ? getString(R.string.Open) : label;
    }

    private static boolean enabled(int index) {
        return preferences().getBoolean(key(index), switch (index) {
            case 0, 2, 3, 4, 5, 7, 12, 13 -> true;
            default -> false;
        });
    }

    public static boolean bannerOption(String key) {
        for (int i = 1; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) return enabled(i);
        }
        throw new IllegalArgumentException(key);
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(switch (page) {
            case HOME -> R.string.LgSettings;
            case NOTIFICATIONS -> R.string.LgInAppBanners;
            case QUANTA -> R.string.LgQuanta;
        }));
        if (page == Page.HOME) {
            header = new AboutHeaderCell(context, R.drawable.exteraless_icon, R.string.LgSettings);
            header.setTag(RecyclerListView.TAG_NOT_SECTION);
            actionBar.setCastShadows(false);
            actionBar.setBackground(null);
            actionBar.setAddToContainer(false);
            if (actionBar.getTitleTextView() != null) actionBar.getTitleTextView().setAlpha(0f);
        }
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        list = new UniversalRecyclerView(this, this::fill, this::click, null);
        list.setSections();
        if (page != Page.HOME) {
            actionBar.setCastShadows(false);
            ThemeBind.backgroundColor(actionBar, Theme.key_windowBackgroundGray, getResourceProvider());
        }
        FrameLayout root = new FrameLayout(context);
        ThemeBind.backgroundColor(root, Theme.key_windowBackgroundGray, getResourceProvider());
        root.addView(list, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        if (page == Page.HOME) {
            actionBarBackdrop = new View(context);
            ThemeBind.backgroundColor(actionBarBackdrop, Theme.key_windowBackgroundGray, getResourceProvider());
            actionBarBackdrop.setAlpha(0f);
            root.addView(actionBarBackdrop, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
            statusBarScrim = new View(context);
            ThemeBind.backgroundColor(statusBarScrim, Theme.key_windowBackgroundGray, getResourceProvider());
            root.addView(statusBarScrim, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.TOP));
            root.addView(actionBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
            list.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@androidx.annotation.NonNull androidx.recyclerview.widget.RecyclerView recyclerView, int dx, int dy) {
                    updateHomeActionBarBackdrop();
                }
            });
        }
        return fragmentView = root;
    }

    private void updateHomeActionBarBackdrop() {
        if (page != Page.HOME || list == null || actionBarBackdrop == null) return;
        float progress = 1f;
        if (list.getChildCount() > 0) {
            View first = list.getChildAt(0);
            int pos = list.getChildAdapterPosition(first);
            if (pos == 0) {
                float range = Math.max(1f, first.getHeight() * 0.6f);
                progress = Math.max(0f, Math.min(1f, (list.getPaddingTop() - first.getTop()) / range));
            }
        } else {
            progress = 0f;
        }
        actionBarBackdrop.setAlpha(progress);
        if (actionBar.getTitleTextView() != null) {
            actionBar.getTitleTextView().setAlpha(progress);
        }
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        if (list != null) {
            list.setPadding(left, page == Page.HOME ? top : 0, right, bottom);
            list.setClipToPadding(false);
        }
        if (statusBarScrim != null && statusBarScrim.getLayoutParams() != null) {
            statusBarScrim.getLayoutParams().height = top;
            statusBarScrim.requestLayout();
        }
        if (actionBarBackdrop != null && actionBarBackdrop.getLayoutParams() != null) {
            actionBarBackdrop.getLayoutParams().height = top + ActionBar.getCurrentActionBarHeight();
            actionBarBackdrop.requestLayout();
        }
    }

    private void toggle(ArrayList<UItem> items, int index) {
        items.add(UItem.asCheck(TOGGLE + index, getString(LABELS[index])).setChecked(enabled(index)));
    }

    private void fill(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (page == Page.NOTIFICATIONS) {
            adapter.whiteSectionStart();
            toggle(items, 1);
            adapter.whiteSectionEnd();
            items.add(UItem.asHeader(getString(R.string.LgBannerSources)));
            adapter.whiteSectionStart();
            for (int i = 2; i <= 9; i++) toggle(items, i);
            adapter.whiteSectionEnd();
            items.add(UItem.asHeader(getString(R.string.LgBannerDisplay)));
            adapter.whiteSectionStart();
            for (int i : new int[]{10, 12, 13}) toggle(items, i);
            if (bannerOption("sound")) {
                items.add(UItem.asButton(SOUND_CHOICE, getString(R.string.LgBannerTone), getString(BannerSound.selected().label)));
            }
            items.add(UItem.asButton(BANNER_ACTION, getString(R.string.LgBannerAction), getString(bannerAction().label)));
            if (bannerAction() == BannerAction.OPEN) {
                items.add(UItem.asButton(BANNER_LABEL, getString(R.string.LgBannerButtonLabel), openLabel()));
            }
            items.add(UItem.asButton(PREVIEW, getString(R.string.LgBannerPlacement)));
            adapter.whiteSectionEnd();
            return;
        }
        if (page == Page.QUANTA) {
            adapter.whiteSectionStart();
            toggle(items, 0);
            items.add(UItem.asCheck(HIDE_BOT_OPEN, getString(R.string.LgHideBotOpen)).setChecked(xyz.nextalone.nagram.NaConfig.INSTANCE.getDisableBotOpenButton().Bool()));
            items.add(UItem.asCheck(HIDE_BIRTHDAYS, getString(R.string.LgHideBirthdays)).setChecked(hideBirthdayAlerts()));
            items.add(UItem.asCheck(TYPING_STICKER, getString(R.string.LgTypingSticker))
                    .setChecked(tw.nekomimi.nekogram.NekoConfig.disableChoosingSticker.Bool()));
            items.add(UItem.asCheck(CONFIRM_JOIN, getString(R.string.LgConfirmJoin)).setChecked(confirmJoining()));
            adapter.whiteSectionEnd();
            return;
        }
        if (header != null) items.add(UItem.asCustomShadow(header, LayoutHelper.WRAP_CONTENT));
        items.add(UItem.asHeader(getString(R.string.LgNetworkSection)));
        adapter.whiteSectionStart();
        items.add(SettingsActivity.SettingCell.Factory.of(
                TRAFFIC, 0xFF6FA8FF, 0xFF4F88F0, R.drawable.msg_stats,
                getString(R.string.LitegramTrafficTitle), getString(R.string.LgTrafficSubtitle)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                XRAY, 0xFF6FA8FF, 0xFF4F88F0, R.drawable.msg_link2,
                getString(R.string.LgXraySettings), getString(R.string.LgXraySubtitle)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                WS_PROXY, 0xFF6FA8FF, 0xFF4F88F0, R.drawable.msg_speed,
                getString(R.string.LgWsProxySettings), getString(R.string.LgWsProxySubtitle)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                PROXY, 0xFF6FA8FF, 0xFF4F88F0, R.drawable.settings_data,
                getString(R.string.ProxySettings), getString(R.string.LgProxySubtitle)));
        adapter.whiteSectionEnd();
        items.add(UItem.asHeader(getString(R.string.OpenExteraChats)));
        adapter.whiteSectionStart();
        items.add(UItem.asCheck(INFINITE_ROUND, getString(R.string.LgInfiniteRoundVideos))
                .setChecked(infiniteRoundVideos()));
        items.add(SettingsActivity.SettingCell.Factory.of(
                NOTIFICATIONS, 0xFFE86FD8, 0xFFD958C6, R.drawable.settings_sounds,
                getString(R.string.LgInAppBanners), getString(R.string.LgBannersSubtitle)));
        items.add(SettingsActivity.SettingCell.Factory.of(
                QUANTA, 0xFFE86FD8, 0xFFD958C6, R.drawable.msg_plugins,
                getString(R.string.LgQuanta), getString(R.string.LgQuantaSubtitle)));
        adapter.whiteSectionEnd();
        items.add(UItem.asHeader(getString(R.string.LgAppearanceSection)));
        adapter.whiteSectionStart();
        items.add(SettingsActivity.SettingCell.Factory.of(
                MATERIAL_ACCENT, 0xFF5CD68D, 0xFF42C075, R.drawable.settings_chat,
                getString(R.string.LgMaterialAccent), currentAccentLabel()));
        items.add(SettingsActivity.SettingCell.Factory.of(
                APPEARANCE, 0xFF5CD68D, 0xFF42C075, R.drawable.filled_profile_settings,
                getString(R.string.OpenExteraAppearance), getString(R.string.LgAppearanceSubtitle)));
        adapter.whiteSectionEnd();
        ChatsConfig.ensureLoaded();
        items.add(UItem.asHeader(getString(R.string.OEChatsHideReactions)));
        adapter.whiteSectionStart();
        items.add(UItem.asCheck(HIDE_PRIVATE, getString(R.string.OEChatsHideReactionsPrivate)).setChecked(ChatsConfig.hideReactionsInPrivate.Bool()));
        items.add(UItem.asCheck(HIDE_GROUP, getString(R.string.OEChatsHideReactionsGroups)).setChecked(ChatsConfig.hideReactionsInGroups.Bool()));
        items.add(UItem.asCheck(HIDE_CHANNEL, getString(R.string.OEChatsHideReactionsChannels)).setChecked(ChatsConfig.hideReactionsInChannels.Bool()));
        adapter.whiteSectionEnd();
    }

    private String currentAccentLabel() {
        int mode = app.exteraless.appearance.MaterialYouColors.getAccentMode();
        if (mode == app.exteraless.appearance.MaterialYouColors.ACCENT_SYSTEM) {
            return getString(R.string.LgMaterialAccentSystem);
        }
        if (mode == app.exteraless.appearance.MaterialYouColors.ACCENT_CUSTOM) {
            return String.format("#%06X", 0xFFFFFF & app.exteraless.appearance.MaterialYouColors.getCustomAccentColor());
        }
        return getString(R.string.LgMaterialAccentTheme);
    }

    private void chooseMaterialAccent() {
        String[] options = new String[]{
                getString(R.string.LgMaterialAccentSystem),
                getString(R.string.LgMaterialAccentTheme),
                getString(R.string.LgMaterialAccentLavender) + " (#BFC0F6)",
                getString(R.string.LgMaterialAccentBlue) + " (#8AB4F8)",
                getString(R.string.LgMaterialAccentMint) + " (#81C995)",
                getString(R.string.LgMaterialAccentCoral) + " (#F28B82)",
                getString(R.string.LgMaterialAccentAmber) + " (#FDD663)",
                getString(R.string.LgMaterialAccentRose) + " (#F48FB1)",
                getString(R.string.LgMaterialAccentCustomHex)
        };
        int[] presetColors = new int[]{
                0, 0,
                0xFFBFC0F6, 0xFF8AB4F8, 0xFF81C995, 0xFFF28B82, 0xFFFDD663, 0xFFF48FB1
        };
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LgMaterialAccent))
                .setItems(options, (dialog, index) -> {
                    if (index == 0) {
                        app.exteraless.appearance.MaterialYouColors.setAccentMode(app.exteraless.appearance.MaterialYouColors.ACCENT_SYSTEM);
                        list.adapter.update(true);
                    } else if (index == 1) {
                        app.exteraless.appearance.MaterialYouColors.setAccentMode(app.exteraless.appearance.MaterialYouColors.ACCENT_THEME);
                        list.adapter.update(true);
                    } else if (index < presetColors.length) {
                        app.exteraless.appearance.MaterialYouColors.setCustomAccentColor(presetColors[index]);
                        list.adapter.update(true);
                    } else {
                        editCustomAccentHex();
                    }
                })
                .create());
    }

    private void editCustomAccentHex() {
        EditText field = new EditText(getParentActivity());
        field.setSingleLine(true);
        field.setHint("#BFC0F6");
        field.setText(String.format("#%06X", 0xFFFFFF & app.exteraless.appearance.MaterialYouColors.getCustomAccentColor()));
        field.setTextColor(getThemedColor(Theme.key_dialogTextBlack));
        field.setHintTextColor(getThemedColor(Theme.key_dialogTextHint));
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LgMaterialAccentCustomHex))
                .setView(field)
                .setPositiveButton(getString(R.string.Save), (d, w) -> {
                    String raw = field.getText().toString().trim();
                    if (!raw.startsWith("#")) raw = "#" + raw;
                    try {
                        int parsed = android.graphics.Color.parseColor(raw);
                        app.exteraless.appearance.MaterialYouColors.setCustomAccentColor(parsed);
                        list.adapter.update(true);
                    } catch (IllegalArgumentException ignored) {
                    }
                })
                .setNegativeButton(getString(R.string.Cancel), null)
                .create());
    }

    private void chooseSound() {
        BannerSound[] sounds = BannerSound.values();
        String[] labels = new String[sounds.length];
        for (int i = 0; i < sounds.length; i++) labels[i] = getString(sounds[i].label);
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LgBannerTone))
                .setItems(labels, (dialog, index) -> {
                    BannerSound sound = sounds[index];
                    if (sound == BannerSound.CUSTOM) {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        try {
                            startActivityForResult(intent, PICK_AUDIO);
                        } catch (ActivityNotFoundException e) {
                            BannerSound.reportFailure();
                        }
                    } else {
                        sound.select(null);
                        list.adapter.update(true);
                    }
                }).create());
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != PICK_AUDIO || resultCode != Activity.RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        try {
            BannerSound.CUSTOM.select(uri);
            if (list != null) list.adapter.update(true);
        } catch (SecurityException e) {
            BannerSound.reportFailure();
        }
    }

    private void chooseBannerAction() {
        BannerAction[] actions = BannerAction.values();
        String[] labels = new String[actions.length];
        for (int i = 0; i < actions.length; i++) labels[i] = getString(actions[i].label);
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LgBannerAction))
                .setItems(labels, (dialog, index) -> {
                    preferences().edit().putString(ACTION_KEY, actions[index].name()).apply();
                    list.adapter.update(true);
                }).create());
    }

    private void editBannerLabel() {
        EditText field = new EditText(getParentActivity());
        field.setSingleLine();
        field.setHint(getString(R.string.Open));
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(20)});
        field.setText(preferences().getString(LABEL_KEY, ""));
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LgBannerButtonLabel))
                .setView(field)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setNeutralButton(getString(R.string.LgResetBannerLabel), (d, w) -> {
                    preferences().edit().remove(LABEL_KEY).apply();
                    list.adapter.update(true);
                })
                .setPositiveButton(getString(R.string.Save), (d, w) -> {
                    preferences().edit().putString(LABEL_KEY, field.getText().toString().trim()).apply();
                    list.adapter.update(true);
                }).create());
    }

    private void click(UItem item, View view, int position, float x, float y) {
        if (item.id >= TOGGLE) {
            int index = item.id - TOGGLE;
            preferences().edit().putBoolean(key(index), !enabled(index)).apply();
            list.adapter.update(true);
            return;
        }
        switch (item.id) {
            case TRAFFIC -> presentFragment(new LitegramTrafficActivity());
            case XRAY -> XrayImportDialog.showFor(this);
            case WS_PROXY -> WsProxySettingsDialog.showFor(this);
            case PROXY -> presentFragment(new ProxyListActivity());
            case INFINITE_ROUND -> {
                preferences().edit().putBoolean("litegram_infinite_round_videos", !infiniteRoundVideos()).apply();
                list.adapter.update(true);
            }
            case NOTIFICATIONS -> presentFragment(new LitegramSettingsActivity(Page.NOTIFICATIONS));
            case QUANTA -> presentFragment(new LitegramSettingsActivity(Page.QUANTA));
            case CONFIRM_JOIN -> {
                preferences().edit().putBoolean("litegram_confirm_join", !confirmJoining()).apply();
                list.adapter.update(true);
            }
            case BANNER_ACTION -> chooseBannerAction();
            case SOUND_CHOICE -> chooseSound();
            case BANNER_LABEL -> editBannerLabel();
            case MATERIAL_ACCENT -> chooseMaterialAccent();
            case APPEARANCE -> presentFragment(new OpenExteraAppearanceActivity());
            case HIDE_PRIVATE -> ChatsConfig.hideReactionsInPrivate.setConfigBool(!ChatsConfig.hideReactionsInPrivate.Bool());
            case HIDE_GROUP -> ChatsConfig.hideReactionsInGroups.setConfigBool(!ChatsConfig.hideReactionsInGroups.Bool());
            case HIDE_CHANNEL -> ChatsConfig.hideReactionsInChannels.setConfigBool(!ChatsConfig.hideReactionsInChannels.Bool());
            case PREVIEW -> presentFragment(new BannerPlacement.Editor());
            case HIDE_BOT_OPEN -> {
                var setting = xyz.nextalone.nagram.NaConfig.INSTANCE.getDisableBotOpenButton();
                setting.setConfigBool(!setting.Bool());
                list.adapter.update(true);
            }
            case HIDE_BIRTHDAYS -> {
                preferences().edit().putBoolean("litegram_hide_birthdays", !hideBirthdayAlerts()).apply();
                list.adapter.update(true);
            }
            case TYPING_STICKER -> {
                var setting = tw.nekomimi.nekogram.NekoConfig.disableChoosingSticker;
                setting.setConfigBool(!setting.Bool());
                list.adapter.update(true);
            }
        }
        if (item.id >= HIDE_PRIVATE && item.id <= HIDE_CHANNEL) list.adapter.update(true);
    }
}
