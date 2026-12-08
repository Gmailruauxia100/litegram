package app.exteraless.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.FrameLayout;
import org.telegram.ui.ActionBar.Theme;
import app.exteraless.chats.ChatsConfig;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.ProxyListActivity;
import org.telegram.ui.XrayImportDialog;

import java.util.ArrayList;

public class LitegramSettingsActivity extends BaseFragment {
    private static final int TRAFFIC = 1, XRAY = 2, PROXY = 3, NOTIFICATIONS = 4;
    private static final int APPEARANCE = 5, PREVIEW = 7, HIDE_PRIVATE = 8, HIDE_GROUP = 9, HIDE_CHANNEL = 10;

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
    private final boolean notifications;
    private UniversalRecyclerView list;

    public LitegramSettingsActivity() { this(false); }

    private LitegramSettingsActivity(boolean notifications) { this.notifications = notifications; }

    private static SharedPreferences preferences() {
        return MessagesController.getGlobalMainSettings();
    }

    private static String key(int index) { return "litegram_ui_" + KEYS[index]; }

    public static boolean confirmForwards() { return enabled(0); }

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
        actionBar.setTitle(getString(notifications ? R.string.LgInAppBanners : R.string.LgSettings));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        list = new UniversalRecyclerView(this, this::fill, this::click, null);
        list.setSections();
        actionBar.setAdaptiveBackground(list);
        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        root.addView(list, new FrameLayout.LayoutParams(-1, -1));
        return fragmentView = root;
    }

    private void toggle(ArrayList<UItem> items, int index) {
        items.add(UItem.asCheck(TOGGLE + index, getString(LABELS[index])).setChecked(enabled(index)));
    }

    private void fill(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (notifications) {
            toggle(items, 1);
            items.add(UItem.asHeader(getString(R.string.LgBannerSources)));
            for (int i = 2; i <= 9; i++) toggle(items, i);
            items.add(UItem.asHeader(getString(R.string.LgBannerDisplay)));
            for (int i = 10; i < KEYS.length; i++) toggle(items, i);
            items.add(UItem.asButton(PREVIEW, getString(R.string.LgBannerPreview)));
            return;
        }
        items.add(UItem.asHeader(getString(R.string.LgNetworkSection)));
        items.add(UItem.asButton(TRAFFIC, R.drawable.msg_stats, getString(R.string.LitegramTrafficTitle)));
        items.add(UItem.asButton(XRAY, getString(R.string.LgXraySettings)));
        items.add(UItem.asButton(PROXY, getString(R.string.ProxySettings)));
        items.add(UItem.asHeader(getString(R.string.OpenExteraChats)));
        items.add(UItem.asButton(NOTIFICATIONS, getString(R.string.LgInAppBanners)));
        toggle(items, 0);
        ChatsConfig.ensureLoaded();
        items.add(UItem.asHeader(getString(R.string.OEChatsHideReactions)));
        items.add(UItem.asCheck(HIDE_PRIVATE, getString(R.string.OEChatsHideReactionsPrivate)).setChecked(ChatsConfig.hideReactionsInPrivate.Bool()));
        items.add(UItem.asCheck(HIDE_GROUP, getString(R.string.OEChatsHideReactionsGroups)).setChecked(ChatsConfig.hideReactionsInGroups.Bool()));
        items.add(UItem.asCheck(HIDE_CHANNEL, getString(R.string.OEChatsHideReactionsChannels)).setChecked(ChatsConfig.hideReactionsInChannels.Bool()));
        items.add(UItem.asButton(APPEARANCE, getString(R.string.OpenExteraAppearance)));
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
            case PROXY -> presentFragment(new ProxyListActivity());
            case NOTIFICATIONS -> presentFragment(new LitegramSettingsActivity(true));
            case APPEARANCE -> presentFragment(new OpenExteraAppearanceActivity());
            case HIDE_PRIVATE -> ChatsConfig.hideReactionsInPrivate.setConfigBool(!ChatsConfig.hideReactionsInPrivate.Bool());
            case HIDE_GROUP -> ChatsConfig.hideReactionsInGroups.setConfigBool(!ChatsConfig.hideReactionsInGroups.Bool());
            case HIDE_CHANNEL -> ChatsConfig.hideReactionsInChannels.setConfigBool(!ChatsConfig.hideReactionsInChannels.Bool());
            case PREVIEW -> LitegramBanners.preview(this);
        }
        if (item.id >= HIDE_PRIVATE && item.id <= HIDE_CHANNEL) list.adapter.update(true);
    }
}
