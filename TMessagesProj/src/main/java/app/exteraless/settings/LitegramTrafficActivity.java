package app.exteraless.settings;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NetworkProfiler;
import org.telegram.messenger.R;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.TrafficPolicy;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/**
 * Litegram: «Трафик».
 *
 * <p>Две вкладки в стиле Material You: «Режим» — выбор режима экономии
 * (включая авто по скорости), «Статистика» — живой метр. Длинных пояснений нет:
 * только короткая подпись под цифрами.
 */
public class LitegramTrafficActivity extends BaseFragment {

    private static final int TAB_MODE = 0;
    private static final int TAB_STATS = 1;

    private int currentTab = TAB_MODE;

    private TextView modeTab;
    private TextView statsTab;
    private View modeView;
    private View statsView;

    private final ArrayList<ModeRow> modeRows = new ArrayList<>();

    private TextView speedValue;
    private TextView networkValue;
    private TextView averageValue;
    private TextView sessionValue;
    private TextView totalValue;
    private TextView linkHintValue;

    private final Handler tickerHandler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateStats();
            updateModeSubtitles();
            tickerHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public boolean onFragmentCreate() {
        TrafficPolicy.getInstance().init();
        return super.onFragmentCreate();
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle(getString(R.string.LitegramTrafficTitle));
        simpleActionBar.setActionBarMenuOnItemClick(new org.telegram.ui.ActionBar.ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new FrameLayout(context);
        fragmentView.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        FrameLayout root = (FrameLayout) fragmentView;

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        content.addView(createSegmentedControl(context), LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, dp(44)));

        FrameLayout container = new FrameLayout(context);
        content.addView(container, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 0));

        modeView = createModeView(context);
        statsView = createStatsView(context);
        container.addView(modeView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(statsView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        selectTab(TAB_MODE, false);
        updateModeChecks();
        updateStats();
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        tickerHandler.removeCallbacks(ticker);
        tickerHandler.post(ticker);
    }

    @Override
    public void onPause() {
        super.onPause();
        tickerHandler.removeCallbacks(ticker);
    }

    @Override
    public void onFragmentDestroy() {
        tickerHandler.removeCallbacks(ticker);
        super.onFragmentDestroy();
    }

    // ---------------------------------------------------------------- segmented control

    private View createSegmentedControl(Context context) {
        LinearLayout tabs = new LinearLayout(context);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabs.setBackground(rounded(getThemedColor(Theme.key_windowBackgroundWhite), 100));

        modeTab = createTabButton(context, getString(R.string.LitegramTrafficTabMode));
        statsTab = createTabButton(context, getString(R.string.LitegramTrafficTabStats));
        tabs.addView(modeTab, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        tabs.addView(statsTab, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));

        modeTab.setOnClickListener(v -> selectTab(TAB_MODE, true));
        statsTab.setOnClickListener(v -> selectTab(TAB_STATS, true));
        return tabs;
    }

    private TextView createTabButton(Context context, CharSequence text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        view.setTypeface(AndroidUtilities.bold());
        view.setGravity(Gravity.CENTER);
        view.setOnClickListener(null);
        return view;
    }

    private void selectTab(int tab, boolean animated) {
        currentTab = tab;
        modeView.setVisibility(tab == TAB_MODE ? View.VISIBLE : View.GONE);
        statsView.setVisibility(tab == TAB_STATS ? View.VISIBLE : View.GONE);

        int accent = getThemedColor(Theme.key_featuredStickers_addButton);
        int secondary = getThemedColor(Theme.key_windowBackgroundWhiteGrayText);
        styleTab(modeTab, tab == TAB_MODE, accent, secondary);
        styleTab(statsTab, tab == TAB_STATS, accent, secondary);
    }

    private void styleTab(TextView view, boolean selected, int accent, int secondary) {
        view.setTextColor(selected ? 0xFFFFFFFF : secondary);
        view.setBackground(selected ? rounded(accent, 100) : null);
    }

    // ---------------------------------------------------------------- mode tab

    private View createModeView(Context context) {
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        modeRows.clear();

        addModeRow(context, list, null,
                getString(R.string.LitegramTrafficModeAuto),
                getString(R.string.LitegramTrafficModeAutoDesc));
        addModeRow(context, list, TrafficPolicy.Mode.FULL,
                TrafficPolicy.Mode.FULL.displayName,
                getString(R.string.LitegramTrafficModeFullDesc));
        addModeRow(context, list, TrafficPolicy.Mode.ECO,
                TrafficPolicy.Mode.ECO.displayName,
                getString(R.string.LitegramTrafficModeEcoDesc));
        addModeRow(context, list, TrafficPolicy.Mode.LITE,
                TrafficPolicy.Mode.LITE.displayName,
                getString(R.string.LitegramTrafficModeLiteDesc));
        addModeRow(context, list, TrafficPolicy.Mode.SEND_ONLY,
                TrafficPolicy.Mode.SEND_ONLY.displayName,
                getString(R.string.LitegramTrafficModeSendOnlyDesc));

        TextView caption = new TextView(context);
        caption.setText(getString(R.string.LitegramTrafficModeCaption));
        caption.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        caption.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        caption.setLineSpacing(dp(2), 1f);
        list.addView(caption, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 8, 4, 0));
        return list;
    }

    private void addModeRow(Context context, LinearLayout parent, TrafficPolicy.Mode mode,
                            CharSequence title, CharSequence subtitle) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(rounded(getThemedColor(Theme.key_windowBackgroundWhite), 20));
        card.setForeground(Theme.createSelectorDrawable(
                getThemedColor(Theme.key_listSelector),
                Theme.RIPPLE_MASK_ROUNDRECT_6DP, dp(20)));
        card.setClickable(true);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        card.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        titleView.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        texts.addView(titleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView subtitleView = new TextView(context);
        subtitleView.setText(subtitle);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        subtitleView.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        texts.addView(subtitleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        ImageView check = new ImageView(context);
        check.setImageResource(R.drawable.msg_check);
        check.setColorFilter(getThemedColor(Theme.key_featuredStickers_addButton));
        check.setVisibility(View.INVISIBLE);
        card.addView(check, LayoutHelper.createLinear(dp(22), dp(22), 12, 0, 0, 0));

        card.setOnClickListener(v -> applyMode(mode));
        parent.addView(card, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, dp(8)));

        modeRows.add(new ModeRow(mode, subtitleView, check));
    }

    private void applyMode(TrafficPolicy.Mode mode) {
        TrafficPolicy.getInstance().setManualMode(mode);
        updateModeChecks();
        updateModeSubtitles();
    }

    private void updateModeChecks() {
        TrafficPolicy policy = TrafficPolicy.getInstance();
        TrafficPolicy.Mode manual = policy.getManualMode();
        for (ModeRow row : modeRows) {
            boolean selected = row.mode == manual;
            row.check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        }
    }

    private void updateModeSubtitles() {
        TrafficPolicy policy = TrafficPolicy.getInstance();
        String now = getString(R.string.LitegramTrafficNow) + ": " + policy.getMode().displayName;
        for (ModeRow row : modeRows) {
            if (row.mode == null) {
                row.subtitle.setText(now);
            }
        }
    }

    private static final class ModeRow {
        final TrafficPolicy.Mode mode;
        final TextView subtitle;
        final ImageView check;

        ModeRow(TrafficPolicy.Mode mode, TextView subtitle, ImageView check) {
            this.mode = mode;
            this.subtitle = subtitle;
            this.check = check;
        }
    }

    // ---------------------------------------------------------------- stats tab

    private View createStatsView(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(20), dp(20), dp(18));
        hero.setBackground(rounded(getThemedColor(Theme.key_windowBackgroundWhite), 24));
        column.addView(hero, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView caption = new TextView(context);
        caption.setText(getString(R.string.LitegramTrafficStatsSpeed));
        caption.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        caption.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        hero.addView(caption, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout speedLine = new LinearLayout(context);
        speedLine.setOrientation(LinearLayout.HORIZONTAL);
        speedLine.setGravity(Gravity.BOTTOM);
        hero.addView(speedLine, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        speedValue = new TextView(context);
        speedValue.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 44);
        speedValue.setTypeface(AndroidUtilities.bold());
        speedValue.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        speedValue.setIncludeFontPadding(false);
        speedLine.addView(speedValue, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        TextView unit = new TextView(context);
        unit.setText("/s");
        unit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        unit.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        unit.setIncludeFontPadding(false);
        speedLine.addView(unit, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, dp(7)));

        networkValue = new TextView(context);
        networkValue.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        networkValue.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        hero.addView(networkValue, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        LinearLayout details = new LinearLayout(context);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setBackground(rounded(getThemedColor(Theme.key_windowBackgroundWhite), 24));
        column.addView(details, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));

        averageValue = addDetailRow(context, details, getString(R.string.LitegramTrafficAverage), true);
        sessionValue = addDetailRow(context, details, getString(R.string.LitegramTrafficSession), true);
        totalValue = addDetailRow(context, details, getString(R.string.LitegramTrafficTotal), true);
        linkHintValue = addDetailRow(context, details, getString(R.string.LitegramTrafficLinkHint), false);

        TextView footer = new TextView(context);
        footer.setText(getString(R.string.LitegramTrafficStatsCaption));
        footer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        footer.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        column.addView(footer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 12, 4, 0));
        return column;
    }

    private TextView addDetailRow(Context context, LinearLayout parent, CharSequence label, boolean divider) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(18), dp(14));

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        labelView.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        row.addView(labelView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView valueView = new TextView(context);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        valueView.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        valueView.setGravity(Gravity.END);
        row.addView(valueView, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        parent.addView(row, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (divider) {
            View line = new View(context);
            line.setBackgroundColor(getThemedColor(Theme.key_divider));
            parent.addView(line, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, 1, 18, 0, 18, 0));
        }
        return valueView;
    }

    private void updateStats() {
        if (speedValue == null) {
            return;
        }
        NetworkProfiler profiler = NetworkProfiler.getInstance();
        TrafficPolicy policy = TrafficPolicy.getInstance();

        speedValue.setText(bytes((long) profiler.getSpeedBps()));

        String network = profiler.getNetworkName();
        if (network.isEmpty()) {
            network = "—";
        } else {
            network += " · " + getString(profiler.isMetered()
                    ? R.string.LitegramTrafficMetered
                    : R.string.LitegramTrafficUnmetered);
        }
        networkValue.setText(network + " · " + policy.getMode().displayName);

        averageValue.setText(bytes((long) profiler.getAverageBps()) + "/s");
        sessionValue.setText(direction(profiler.getSessionRxBytes(), profiler.getSessionTxBytes()));

        long rx = 0;
        long tx = 0;
        int account = UserConfig.selectedAccount;
        if (account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT) {
            StatsController stats = StatsController.getInstance(account);
            for (int net = 0; net <= StatsController.TYPE_ROAMING; net++) {
                rx += stats.getReceivedBytesCount(net, StatsController.TYPE_TOTAL);
                tx += stats.getSentBytesCount(net, StatsController.TYPE_TOTAL);
            }
        }
        totalValue.setText(direction(rx, tx));

        int kbps = profiler.getLinkDownKbps();
        linkHintValue.setText(kbps > 0 ? bytes(kbps * 1000L / 8) + "/s" : "—");
    }

    // ---------------------------------------------------------------- utils

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private static String bytes(long value) {
        return AndroidUtilities.formatFileSize(Math.max(0, value));
    }

    private static String direction(long rx, long tx) {
        return "↓ " + bytes(rx) + "   ↑ " + bytes(tx);
    }
}
