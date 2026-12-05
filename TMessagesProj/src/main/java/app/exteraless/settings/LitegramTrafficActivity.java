package app.exteraless.settings;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NetworkProfiler;
import org.telegram.messenger.R;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.TrafficPolicy;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;

public class LitegramTrafficActivity extends BaseNekoSettingsActivity implements TrafficPolicy.Listener {

    private static final int TYPE_TABS = 100;

    private final TrafficPolicy policy = TrafficPolicy.getInstance();
    private final Handler tickerHandler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (listAdapter != null) {
                listAdapter.notifyItemRangeChanged(speedRow, totalRow - speedRow + 1);
            }
            tickerHandler.postDelayed(this, 1000);
        }
    };

    private boolean showingSpeed;
    private boolean resumed;
    private int tabsRow;
    private int modeRow;
    private int autoRow;
    private int speedRow;
    private int averageRow;
    private int latencyRow;
    private int networkRow;
    private int linkHintRow;
    private int sessionRow;
    private int totalRow;

    @Override
    public boolean onFragmentCreate() {
        policy.init();
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        resumed = true;
        policy.addListener(this);
        if (showingSpeed) {
            tickerHandler.post(ticker);
        } else {
            onTrafficModeChanged(policy.getMode(), policy.isAutoEnabled());
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        resumed = false;
        policy.removeListener(this);
        tickerHandler.removeCallbacks(ticker);
    }

    @Override
    protected void updateRows() {
        super.updateRows();
        tabsRow = addRow();
        modeRow = autoRow = -1;
        if (showingSpeed) {
            speedRow = addRow("litegramTrafficSpeed");
            averageRow = addRow("litegramTrafficAverage");
            latencyRow = addRow("litegramTrafficLatency");
            networkRow = addRow("litegramTrafficNetwork");
            linkHintRow = addRow("litegramTrafficLinkHint");
            sessionRow = addRow("litegramTrafficSession");
            totalRow = addRow("litegramTrafficTotal");
        } else {
            modeRow = addRow("litegramTrafficMode");
            autoRow = addRow("litegramTrafficAuto");
        }
    }

    private void selectTab(boolean speed) {
        if (showingSpeed == speed) {
            return;
        }
        showingSpeed = speed;
        tickerHandler.removeCallbacks(ticker);
        updateRows();
        listAdapter.notifyDataSetChanged();
        if (showingSpeed && resumed) {
            tickerHandler.postDelayed(ticker, 1000);
        }
    }

    @Override
    public void scrollToRow(String key, Runnable unknown) {
        if (!rowMap.containsKey(key) && listAdapter != null) {
            selectTab(!showingSpeed);
            if (!rowMap.containsKey(key)) {
                selectTab(!showingSpeed);
            }
        }
        super.scrollToRow(key, unknown);
    }

    @Override
    protected String getActionBarTitle() {
        return getString(R.string.LitegramTrafficTitle);
    }

    @Override
    public int getSearchGuid() {
        return 25100;
    }

    @Override
    public int getSearchIcon() {
        return R.drawable.msg_stats;
    }

    @Override
    public String getSearchPrefix() {
        return "LitegramTraffic";
    }

    @Override
    protected String getKey() {
        return "litegram_traffic";
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == autoRow) {
            policy.setAutoEnabled(!policy.isAutoEnabled());
            listAdapter.notifyItemRangeChanged(modeRow, 2);
        } else if (position == modeRow && !policy.isAutoEnabled() && getParentActivity() != null) {
            TrafficPolicy.Mode[] modes = TrafficPolicy.Mode.values();
            CharSequence[] labels = new CharSequence[modes.length];
            for (int i = 0; i < modes.length; i++) {
                labels[i] = modes[i].displayName;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
            builder.setTitle(getString(R.string.LitegramTrafficModeDialog));
            builder.setItems(labels, (dialog, which) -> policy.setManualMode(modes[which]));
            builder.setNegativeButton(getString(R.string.Cancel), null);
            showDialog(builder.create());
        }
    }

    @Override
    public void onTrafficModeChanged(TrafficPolicy.Mode mode, boolean automatic) {
        if (listAdapter != null && modeRow >= 0) {
            listAdapter.notifyItemChanged(modeRow);
        }
    }

    private static String bytes(long value) {
        return AndroidUtilities.formatFileSize(Math.max(0, value));
    }

    private static String speed(double bytesPerSecond) {
        return formatString(R.string.LitegramTrafficKbps, Math.round(bytesPerSecond * 8 / 1000));
    }

    private static String direction(long rx, long tx) {
        return "↓ " + bytes(rx) + "   ↑ " + bytes(tx);
    }

    private class TrafficTabs extends LinearLayout {
        private final TextView modeTab;
        private final TextView speedTab;

        TrafficTabs(Context context) {
            super(context);
            setTag(RecyclerListView.TAG_NOT_SECTION);
            setPadding(dp(16), dp(8), dp(16), dp(8));
            modeTab = addTab(R.string.LitegramTrafficMode, false);
            speedTab = addTab(R.string.LitegramTrafficSpeedTab, true);
        }

        private TextView addTab(int title, boolean speed) {
            TextView tab = new TextView(getContext());
            tab.setGravity(Gravity.CENTER);
            tab.setText(getString(title));
            tab.setTextSize(14);
            tab.setTypeface(AndroidUtilities.bold());
            tab.setOnClickListener(v -> selectTab(speed));
            addView(tab, LayoutHelper.createLinear(0, 48, 1f));
            return tab;
        }

        void bind() {
            style(modeTab, !showingSpeed);
            style(speedTab, showingSpeed);
        }

        private void style(TextView tab, boolean selected) {
            int accent = getThemedColor(Theme.key_windowBackgroundWhiteBlueText);
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(dp(24));
            background.setColor(selected ? ColorUtils.setAlphaComponent(accent, 35)
                    : getThemedColor(Theme.key_windowBackgroundWhite));
            tab.setBackground(background);
            tab.setTextColor(selected ? accent : getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
            tab.setSelected(selected);
        }
    }

    private class ListAdapter extends BaseListAdapter {

        ListAdapter(Context context) {
            super(context);
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            if (viewType == TYPE_TABS) {
                TrafficTabs tabs = new TrafficTabs(parent.getContext());
                tabs.setLayoutParams(new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(tabs);
            }
            return super.onCreateViewHolder(parent, viewType);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position, boolean partial) {
            if (position == tabsRow) {
                ((TrafficTabs) holder.itemView).bind();
            } else if (position == autoRow) {
                ((TextCheckCell) holder.itemView).setTextAndCheck(getString(R.string.LitegramTrafficAuto),
                        policy.isAutoEnabled(), false);
            } else if (position == modeRow) {
                TextCell cell = (TextCell) holder.itemView;
                cell.setTextAndValue(getString(R.string.LitegramTrafficMode), policy.getMode().displayName, true);
                cell.setEnabled(!policy.isAutoEnabled(), false);
            } else {
                bindStat((TextSettingsCell) holder.itemView, position);
            }
        }

        private void bindStat(TextSettingsCell cell, int position) {
            NetworkProfiler profiler = NetworkProfiler.getInstance();
            int label;
            String value;
            if (position == speedRow) {
                label = R.string.LitegramTrafficSpeed;
                value = speed(profiler.getSpeedBps());
            } else if (position == averageRow) {
                label = R.string.LitegramTrafficAverage;
                value = speed(profiler.getAverageBps());
            } else if (position == latencyRow) {
                label = R.string.LitegramTrafficLatency;
                var sample = profiler.getObservations().latency();
                value = sample == null ? "—" : formatString(
                        R.string.LitegramTrafficMs, Math.round(sample.value()));
            } else if (position == networkRow) {
                label = R.string.LitegramTrafficNetwork;
                String name = profiler.getNetworkName();
                value = name.isEmpty() ? "—" : name + " · " + getString(profiler.isMetered()
                        ? R.string.LitegramTrafficMetered : R.string.LitegramTrafficUnmetered);
            } else if (position == linkHintRow) {
                label = R.string.LitegramTrafficLinkHint;
                int kbps = profiler.getLinkDownKbps();
                value = kbps > 0 ? formatString(R.string.LitegramTrafficKbps, kbps) : "—";
            } else if (position == sessionRow) {
                label = R.string.LitegramTrafficSession;
                value = direction(profiler.getSessionRxBytes(), profiler.getSessionTxBytes());
            } else {
                label = R.string.LitegramTrafficTotal;
                StatsController stats = StatsController.getInstance(currentAccount);
                long rx = 0;
                long tx = 0;
                for (int network = 0; network <= StatsController.TYPE_ROAMING; network++) {
                    rx += stats.getReceivedBytesCount(network, StatsController.TYPE_TOTAL);
                    tx += stats.getSentBytesCount(network, StatsController.TYPE_TOTAL);
                }
                value = direction(rx, tx);
            }
            cell.setTextAndValue(getString(label), value, position != totalRow);
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int position = holder.getAdapterPosition();
            return position >= 0 && (position == autoRow || position == modeRow && !policy.isAutoEnabled());
        }

        @Override
        public int getItemViewType(int position) {
            if (position == tabsRow) {
                return TYPE_TABS;
            }
            return position == autoRow ? TYPE_CHECK : position == modeRow ? TYPE_TEXT : TYPE_SETTINGS;
        }
    }
}
