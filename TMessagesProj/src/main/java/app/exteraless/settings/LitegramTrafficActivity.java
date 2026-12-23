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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NetworkProfiler;
import org.telegram.messenger.R;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.TelegramSpeedProbe;
import org.telegram.messenger.TrafficPolicy;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import app.exteraless.appearance.MaterialYouColors;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;

public class LitegramTrafficActivity extends BaseNekoSettingsActivity implements TrafficPolicy.Listener {

    private static final int TYPE_TABS = 100;
    private int speedHeader, connectionHeader, usageHeader, diagnosticHeader, logRow;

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
    private int modeDescRow;
    private int speedRow;
    private int probeRow;
    private int connectionRow;
    private int reconnectRow;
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
        modeRow = autoRow = modeDescRow = probeRow = reconnectRow = -1;
        if (showingSpeed) {
            speedHeader = addRow();
            speedRow = addRow("litegramTrafficSpeed");
            averageRow = addRow("litegramTrafficAverage");
            probeRow = addRow("litegramTrafficProbe");
            connectionHeader = addRow();
            networkRow = addRow("litegramTrafficNetwork");
            connectionRow = addRow("litegramTrafficTelegramConnection");
            latencyRow = addRow("litegramTrafficLatency");
            linkHintRow = addRow("litegramTrafficLinkHint");
            reconnectRow = addRow("litegramTrafficReconnect");
            usageHeader = addRow();
            sessionRow = addRow("litegramTrafficSession");
            totalRow = addRow("litegramTrafficTotal");
            diagnosticHeader = addRow();
            logRow = addRow("litegramTrafficLog");
        } else {
            modeRow = addRow("litegramTrafficMode");
            autoRow = addRow("litegramTrafficAuto");
            modeDescRow = addRow("litegramTrafficModeDesc");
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
        if (showingSpeed && position == logRow) {
            String report = policy.diagnosticReport();
            AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
            builder.setTitle(getString(R.string.LitegramTrafficLog));
            builder.setMessage(report);
            builder.setPositiveButton(getString(R.string.Copy), (dialog, which) -> AndroidUtilities.addToClipboard(report));
            builder.setNegativeButton(getString(R.string.Close), null);
            showDialog(builder.create());
        } else if (position == probeRow) {
            policy.logDiagnostic("manual test");
            policy.getSpeedProbe().startManual();
            listAdapter.notifyItemChanged(probeRow);
        } else if (position == reconnectRow) {
            policy.logDiagnostic("manual reconnect");
            NetworkProfiler.getInstance().resetConnectionMeasurements();
            getConnectionsManager().retryTelegramConnection();
            listAdapter.notifyItemRangeChanged(probeRow, connectionRow - probeRow + 1);
        } else if (position == autoRow) {
            policy.setAutoEnabled(!policy.isAutoEnabled());
            listAdapter.notifyItemRangeChanged(modeRow, 3);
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
            listAdapter.notifyItemRangeChanged(modeRow, modeDescRow >= 0 ? 3 : 1);
        }
    }

    private String modeDescription() {
        int descRes = switch (policy.getMode()) {
            case FULL -> R.string.LgTrafficModeFullDesc;
            case ECO -> R.string.LgTrafficModeEcoDesc;
            case LITE -> R.string.LgTrafficModeLiteDesc;
            case TEXT -> R.string.LgTrafficModeTextDesc;
        };
        return getString(descRes) + "\n" + policy.getStatusHint();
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

    private class TrafficTabs extends FrameLayout {
        private final LinearLayout segments;
        private final TextView modeTab;
        private final TextView speedTab;

        TrafficTabs(Context context) {
            super(context);
            setTag(RecyclerListView.TAG_NOT_SECTION);
            setPadding(dp(16), dp(8), dp(16), dp(8));
            segments = new LinearLayout(context);
            segments.setLayoutDirection(LocaleController.isRTL ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            addView(segments, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            modeTab = addTab(R.string.LitegramTrafficMode, false);
            speedTab = addTab(R.string.LitegramTrafficSpeedTab, true);
        }

        private TextView addTab(int title, boolean speed) {
            TextView tab = new TextView(getContext());
            tab.setGravity(Gravity.CENTER);
            tab.setText(getString(title));
            tab.setTextSize(14);
            tab.setTypeface(AndroidUtilities.bold());
            tab.setMinHeight(dp(46));
            tab.setPadding(dp(8), dp(8), dp(8), dp(8));
            tab.setOnClickListener(v -> selectTab(speed));
            segments.addView(tab, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
            return tab;
        }

        void bind() {
            GradientDrawable outline = new GradientDrawable();
            outline.setCornerRadius(dp(24));
            outline.setColor(getThemedColor(Theme.key_windowBackgroundWhite));
            outline.setStroke(dp(1), MaterialYouColors.outline(getResourceProvider()));
            segments.setBackground(outline);
            segments.setPadding(dp(1), dp(1), dp(1), dp(1));
            style(modeTab, !LocaleController.isRTL, !showingSpeed);
            style(speedTab, LocaleController.isRTL, showingSpeed);
        }

        private void style(TextView tab, boolean roundLeft, boolean selected) {
            Theme.ResourcesProvider provider = getResourceProvider();
            int textColor = selected ? MaterialYouColors.onSecondaryContainer(provider)
                    : getThemedColor(Theme.key_windowBackgroundWhiteBlackText);
            int fill = selected ? MaterialYouColors.secondaryContainer(provider) : 0;
            int left = roundLeft ? dp(23) : 0;
            int right = roundLeft ? 0 : dp(23);
            tab.setBackground(Theme.createSimpleSelectorRoundRectDrawable(left, right, right, left,
                    fill, Theme.multAlpha(textColor, 0.12f), 0xFFFFFFFF));
            tab.setTextColor(textColor);
            tab.setSelected(selected);
        }
    }

    private class ListAdapter extends BaseListAdapter {

        ListAdapter(Context context) {
            super(context);
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View view;
            if (viewType == TYPE_TABS) {
                view = new TrafficTabs(parent.getContext());
            } else {
                return super.onCreateViewHolder(parent, viewType);
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position, boolean partial) {
            if (position == tabsRow) {
                ((TrafficTabs) holder.itemView).bind();
            } else if (holder.getItemViewType() == TYPE_HEADER) {
                int title = position == speedHeader ? R.string.LitegramTrafficSpeedTab
                        : position == connectionHeader ? R.string.LitegramTrafficConnectionGroup
                        : position == usageHeader ? R.string.LitegramTrafficUsageGroup : R.string.LitegramTrafficDiagnostics;
                ((tw.nekomimi.nekogram.ui.cells.HeaderCell) holder.itemView).setText(getString(title));
            } else if (position == autoRow) {
                ((TextCheckCell) holder.itemView).setTextAndCheck(getString(R.string.LitegramTrafficAuto),
                        policy.isAutoEnabled(), false);
            } else if (position == modeRow) {
                TextCell cell = (TextCell) holder.itemView;
                cell.setTextAndValue(getString(R.string.LitegramTrafficMode), policy.getMode().displayName, true);
                cell.setEnabled(!policy.isAutoEnabled(), false);
            } else if (position == modeDescRow) {
                ((TextInfoPrivacyCell) holder.itemView).setText(modeDescription());
            } else {
                bindStat((TextSettingsCell) holder.itemView, position);
            }
        }

        private void bindStat(TextSettingsCell cell, int position) {
            NetworkProfiler profiler = NetworkProfiler.getInstance();
            int label;
            String value;
            cell.setEnabled(position == logRow || position == reconnectRow || isProbeAvailable(position));
            if (position == speedRow) {
                label = R.string.LitegramTrafficSpeed;
                value = speed(profiler.getSpeedBps());
            } else if (position == logRow) {
                label = R.string.LitegramTrafficLog;
                value = "";
            } else if (position == probeRow) {
                label = R.string.LitegramTrafficProbe;
                var result = policy.getSpeedProbe().getResult();
                value = switch (result.status()) {
                    case IDLE -> "";
                    case RUNNING -> getString(R.string.LitegramTrafficProbeRunning);
                    case READY -> formatString(R.string.LitegramTrafficKbps, result.kbps());
                    case WAITING_FOR_TELEGRAM -> getString(R.string.LitegramTrafficProbeWaiting);
                    case SENDING_TEXT -> getString(R.string.LitegramTrafficProbeSending);
                    case NO_SAMPLE -> getString(R.string.LitegramTrafficProbeNoSample);
                    case UNAVAILABLE -> getString(R.string.LitegramTrafficProbeUnavailable);
                    case TIMED_OUT -> getString(R.string.LitegramTrafficProbeTimeout);
                };
            } else if (position == connectionRow) {
                label = R.string.LitegramTrafficTelegramConnection;
                value = getString(switch (getConnectionsManager().getConnectionState()) {
                    case ConnectionsManager.ConnectionStateConnected -> R.string.Connected;
                    case ConnectionsManager.ConnectionStateUpdating -> R.string.Updating;
                    case ConnectionsManager.ConnectionStateConnectingToProxy -> R.string.ConnectingToProxy;
                    case ConnectionsManager.ConnectionStateWaitingForNetwork -> R.string.WaitingForNetwork;
                    default -> R.string.Connecting;
                });
            } else if (position == reconnectRow) {
                label = R.string.LitegramTrafficReconnect;
                value = "";
            } else if (position == averageRow) {
                label = R.string.LitegramTrafficAverage;
                value = speed(profiler.getAverageBps());
            } else if (position == latencyRow) {
                label = R.string.LitegramTrafficLatency;
                var sample = profiler.getObservations().ping();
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
            cell.setTextAndValue(getString(label), value, position != probeRow && position != reconnectRow && position != totalRow && position != logRow);
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int position = holder.getAdapterPosition();
            return position >= 0 && (position == autoRow || position == modeRow && !policy.isAutoEnabled()
                    || showingSpeed && position == logRow || position == reconnectRow || isProbeAvailable(position));
        }

        @Override
        protected boolean cardConnected(int posA, int posB) {
            if (showingSpeed && getItemViewType(Math.max(posA, posB)) == TYPE_HEADER) {
                return false;
            }
            return super.cardConnected(posA, posB);
        }

        private boolean isProbeAvailable(int position) {
            return position == probeRow && policy.getSpeedProbe().getResult().status() != TelegramSpeedProbe.Status.RUNNING;
        }

        @Override
        public int getItemViewType(int position) {
            if (position == tabsRow) {
                return TYPE_TABS;
            }
            if (showingSpeed && (position == speedHeader || position == connectionHeader || position == usageHeader || position == diagnosticHeader)) {
                return TYPE_HEADER;
            }
            if (position == modeDescRow) {
                return TYPE_INFO_PRIVACY;
            }
            return position == autoRow ? TYPE_CHECK : position == modeRow ? TYPE_TEXT : TYPE_SETTINGS;
        }
    }
}
