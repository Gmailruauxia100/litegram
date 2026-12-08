package com.exteragram.messenger.badges;

import android.content.Context;
import com.exteragram.messenger.components.supporter.SupporterArrowView;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;
import org.telegram.ui.ActionBar.AlertDialog;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

final class SupporterMenu {
    static void show(BaseFragment fragment, TLRPC.User user, int account, Theme.ResourcesProvider theme) {
        Context context = fragment.getParentActivity();
        boolean own = UserConfig.getInstance(account).getClientUserId() == user.id;
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(context);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), AndroidUtilities.dp(16));
        scroll.addView(body);
        int number = ProfileBadgeIndex.number(user.id);
        SupporterArrowView art = new SupporterArrowView(context, theme);
        if (number >= 0) art.setNumber("#" + number);
        body.addView(art, -1, AndroidUtilities.dp(190));
        TextView title = line(body, own ? text(R.string.LgSupporterFeatures) : UserObject.getUserName(user), 22, theme);
        title.setGravity(Gravity.CENTER);
        TextView numberView = line(body, text(R.string.ExteraSupporterBadge) + (number >= 0 ? "  #" + number : ""), 16, theme);
        numberView.setGravity(Gravity.CENTER);
        BottomSheet sheet = new BottomSheet.Builder(context, false, theme).setCustomView(content).create();
        feature(body, R.drawable.msg_fave, R.string.LgNumberTitle, R.string.LgBadgePerk, theme);
        View music = feature(body, R.drawable.msg_voice_headphones, R.string.LgMusicTitle, R.string.LgMusicPerk, theme);
        feature(body, R.drawable.msg_calendar2, R.string.LgDateTitle, R.string.LgDatePerk, theme);
        TextView credit = line(body, text(R.string.LgSupporterCredit), 13, theme);
        credit.setTextColor(Theme.getColor(Theme.key_dialogTextLink, theme));
        credit.setOnClickListener(v -> Browser.openUrl(context, "https://github.com/exteraSquad/exteraGram"));
        if (own) {
            music.setOnClickListener(v -> {
                sheet.dismiss();
                setupMusic(fragment);
            });
            LinearLayout actions = new LinearLayout(context);
            actions.setOrientation(LinearLayout.VERTICAL);
            int inset = AndroidUtilities.dp(16);
            actions.setPadding(inset, 0, inset, inset);
            content.addView(actions, -1, -2);
            action(actions, R.string.LgEarlyBuilds, "https://t.me/+TykLhANaxutiNmMy", sheet, theme);
            action(actions, R.string.LgBadgeTransfer, "https://t.me/exteraAuthBot?start=transfer", sheet, theme);
        }
        fragment.showDialog(sheet);
    }

    private static View feature(LinearLayout body, int icon, int title, int description, Theme.ResourcesProvider theme) {
        LinearLayout row = new LinearLayout(body.getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(row, -1, -2);
        ImageView image = new ImageView(body.getContext());
        image.setImageResource(icon);
        image.setColorFilter(Theme.getColor(Theme.key_dialogTextBlack, theme));
        row.addView(image, AndroidUtilities.dp(28), AndroidUtilities.dp(28));
        LinearLayout labels = new LinearLayout(body.getContext());
        labels.setOrientation(LinearLayout.VERTICAL);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        line(labels, text(title), 16, theme).setTypeface(AndroidUtilities.bold());
        TextView detail = line(labels, text(description), 14, theme);
        detail.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), AndroidUtilities.dp(10));
        detail.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, theme));
        return row;
    }

    private static void setupMusic(BaseFragment fragment) {
        String[] providers = {"Last.fm", "stats.fm", text(R.string.LgDisconnectMusic)};
        fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity()).setTitle(text(R.string.LgMusicTitle))
                .setItems(providers, (d, index) -> {
                    AlertDialog.Builder edit = new AlertDialog.Builder(fragment.getParentActivity()).setTitle(providers[index])
                            .setNegativeButton(text(R.string.Cancel), null);
                    if (index == 2) {
                        edit.setPositiveButton(providers[index], (dialog, which) -> updateMusic(fragment, "clear_now_playing"));
                    } else {
                        EditText field = new EditText(fragment.getParentActivity());
                        field.setSingleLine(true);
                        field.setHint(text(R.string.Username));
                        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
                        edit.setView(field).setPositiveButton(text(R.string.Save), (dialog, which) -> {
                            String name = field.getText().toString().trim();
                            if (name.isEmpty() || name.length() > 128 || name.matches(".*\\s.*")) {
                                report(fragment, false);
                                return;
                            }
                            updateMusic(fragment, "set_now_playing " + (index == 0 ? "LAST_FM " : "STATS_FM ") + name);
                        });
                    }
                    fragment.showDialog(edit.create());
                }).create());
    }

    private static void updateMusic(BaseFragment fragment, String query) {
        fragment.getMessagesController().getUserNameResolver().resolve("exteraAuthBot", id -> {
            if (fragment.isFinished) return;
            TLRPC.User bot = id != null && id == 8083294286L ? fragment.getMessagesController().getUser(id) : null;
            if (bot == null || !bot.bot) {
                report(fragment, false);
                return;
            }
            TLRPC.TL_messages_getInlineBotResults req = new TLRPC.TL_messages_getInlineBotResults();
            req.bot = fragment.getMessagesController().getInputUser(bot);
            req.peer = new TLRPC.TL_inputPeerEmpty();
            req.query = query;
            req.offset = "";
            fragment.getConnectionsManager().sendRequest(req, (result, error) -> {
                boolean ok = result instanceof TLRPC.messages_BotResults results && !results.results.isEmpty()
                        && results.results.get(0).send_message != null && "ok".equals(results.results.get(0).send_message.message);
                AndroidUtilities.runOnUIThread(() -> report(fragment, ok));
            });
        });
    }

    private static void report(BaseFragment fragment, boolean ok) {
        if (fragment.getParentActivity() != null && !fragment.isFinished) {
            Toast.makeText(fragment.getParentActivity(), text(ok ? R.string.LgMusicSaved : R.string.LgMusicFailed), Toast.LENGTH_LONG).show();
        }
    }

    private static void action(LinearLayout body, int label, String url, BottomSheet sheet, Theme.ResourcesProvider theme) {
        TextView button = line(body, text(label), 16, theme);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(Theme.getColor(label == R.string.LgEarlyBuilds ? Theme.key_featuredStickers_buttonText : Theme.key_dialogTextBlack, theme));
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(24),
                Theme.getColor(label == R.string.LgEarlyBuilds ? Theme.key_featuredStickers_addButton : Theme.key_dialogBackgroundGray, theme),
                Theme.getColor(Theme.key_listSelector, theme)));
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) button.getLayoutParams();
        params.topMargin = AndroidUtilities.dp(6);
        button.setLayoutParams(params);
        button.setOnClickListener(v -> {
            sheet.dismiss();
            Browser.openUrl(body.getContext(), url);
        });
    }

    private static String text(int id) { return LocaleController.getString(id); }

    private static TextView line(LinearLayout body, CharSequence text, int size, Theme.ResourcesProvider theme) {
        TextView view = new TextView(body.getContext());
        int inset = AndroidUtilities.dp(10);
        view.setPadding(inset, inset, inset, inset);
        view.setTextSize(size);
        view.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, theme));
        view.setText(text);
        body.addView(view, -1, -2);
        return view;
    }
}
