package app.exteraless.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NetworkProfiler;
import org.telegram.messenger.R;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.TrafficPolicy;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;

import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.ui.cells.HeaderCell;

/**
 * Экран Litegram «Трафик и режим»: пассивный метр (скорость, сеть, сессия),
 * текущий режим и переключатель авто-выбора. Поведение клиента подключается
 * к {@link TrafficPolicy} отдельно — здесь только наблюдение и настройка.
 */
public class LitegramTrafficActivity extends BaseNekoSettingsActivity implements TrafficPolicy.Listener {

    private int headerRow;
    private int modeRow;
    private int autoRow;
    private int speedRow;
    private int averageRow;
    private int networkRow;
    private int linkHintRow;
    private int sessionRow;
    private int totalRow;
    private int infoRow;

    private final Handler tickerHandler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (listAdapter != null) {
                listAdapter.notifyDataSetChanged();
            }
            tickerHandler.postDelayed(this, 1000);
        }
    };

    @Override
    public boolean onFragmentCreate() {
        TrafficPolicy.getInstance().init();
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        TrafficPolicy.getInstance().addListener(this);
        tickerHandler.removeCallbacks(ticker);
        tickerHandler.post(ticker);
    }

    @Override
    public void onPause() {
        super.onPause();
        TrafficPolicy.getInstance().removeListener(this);
        tickerHandler.removeCallbacks(ticker);
    }

    @Override
    protected void updateRows() {
        super.updateRows();

        headerRow = addRow("litegramTrafficHeader");
        modeRow = addRow("litegramTrafficMode");
        autoRow = addRow("litegramTrafficAuto");
        speedRow = addRow("litegramTrafficSpeed");
        averageRow = addRow("litegramTrafficAverage");
        networkRow = addRow("litegramTrafficNetwork");
        linkHintRow = addRow("litegramTrafficLinkHint");
        sessionRow = addRow("litegramTrafficSession");
        totalRow = addRow("litegramTrafficTotal");
        infoRow = addRow();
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
        if (position == modeRow) {
            showModeDialog();
        } else if (position == autoRow) {
            TrafficPolicy policy = TrafficPolicy.getInstance();
            boolean enabled = !policy.isAutoEnabled();
            policy.setAutoEnabled(enabled);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(enabled);
            }
            if (enabled) {
                policy.setManualMode(null);
            }
            if (listAdapter != null) {
                listAdapter.notifyDataSetChanged();
            }
        }
    }

    private void showModeDialog() {
        if (getParentActivity() == null) {
            return;
        }
        TrafficPolicy policy = TrafficPolicy.getInstance();
        String[] items = new String[]{
                getString(R.string.LitegramTrafficModeAuto),
                TrafficPolicy.Mode.FULL.displayName,
                TrafficPolicy.Mode.ECO.displayName,
                TrafficPolicy.Mode.LITE.displayName,
                TrafficPolicy.Mode.SEND_ONLY.displayName
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(getString(R.string.LitegramTrafficModeDialog));
        builder.setItems(items, (dialog, which) -> {
            if (which == 0) {
                policy.setManualMode(null);
            } else {
                policy.setAutoEnabled(false);
                policy.setManualMode(TrafficPolicy.Mode.values()[which - 1]);
            }
            if (listAdapter != null) {
                listAdapter.notifyDataSetChanged();
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    @Override
    public void onTrafficModeChanged(TrafficPolicy.Mode mode, boolean automatic) {
        if (listAdapter != null) {
            listAdapter.notifyDataSetChanged();
        }
    }

    private static String bytes(long value) {
        return AndroidUtilities.formatFileSize(Math.max(0, value));
    }

    private static String direction(long rx, long tx) {
        return "↓ " + bytes(rx) + "   ↑ " + bytes(tx);
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position, boolean partial) {
            TrafficPolicy policy = TrafficPolicy.getInstance();
            NetworkProfiler profiler = NetworkProfiler.getInstance();

            switch (holder.getItemViewType()) {
                case TYPE_HEADER: {
                    HeaderCell cell = (HeaderCell) holder.itemView;
                    if (position == headerRow) {
                        cell.setText(getString(R.string.LitegramTrafficHeader));
                    }
                    break;
                }
                case TYPE_CHECK: {
                    TextCheckCell cell = (TextCheckCell) holder.itemView;
                    if (position == autoRow) {
                        cell.setTextAndCheck(getString(R.string.LitegramTrafficAuto),
                                policy.isAutoEnabled(), true);
                    }
                    break;
                }
                case TYPE_TEXT: {
                    TextCell cell = (TextCell) holder.itemView;
                    if (position == modeRow) {
                        String value = policy.getManualMode() == null
                                ? getString(R.string.LitegramTrafficModeAuto) + " · " + policy.getMode().displayName
                                : policy.getMode().displayName;
                        cell.setTextAndValue(getString(R.string.LitegramTrafficMode), value, true);
                    } else if (position == speedRow) {
                        cell.setTextAndValue(getString(R.string.LitegramTrafficSpeed),
                                bytes((long) profiler.getSpeedBps()) + "/s", true);
                    } else if (position == averageRow) {
                        cell.setTextAndValue(getString(R.string.LitegramTrafficAverage),
                                bytes((long) profiler.getAverageBps()) + "/s", true);
                    } else if (position == networkRow) {
                        String name = profiler.getNetworkName();
                        if (name.isEmpty()) {
                            name = "—";
                        } else {
                            name += " · " + getString(profiler.isMetered()
                                    ? R.string.LitegramTrafficMetered
                                    : R.string.LitegramTrafficUnmetered);
                        }
                        cell.setTextAndValue(getString(R.string.LitegramTrafficNetwork), name, true);
                    } else if (position == linkHintRow) {
                        int kbps = profiler.getLinkDownKbps();
                        String value = kbps > 0
                                ? AndroidUtilities.formatFileSize(kbps * 1000L / 8) + "/s"
                                : "—";
                        cell.setTextAndValue(getString(R.string.LitegramTrafficLinkHint), value, true);
                    } else if (position == sessionRow) {
                        cell.setTextAndValue(getString(R.string.LitegramTrafficSession),
                                direction(profiler.getSessionRxBytes(), profiler.getSessionTxBytes()), true);
                    } else if (position == totalRow) {
                        long rx = 0;
                        long tx = 0;
                        int account = UserConfig.selectedAccount;
                        if (account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT) {
                            StatsController stats = StatsController.getInstance(account);
                            for (int network = 0; network <= StatsController.TYPE_ROAMING; network++) {
                                rx += stats.getReceivedBytesCount(network, StatsController.TYPE_TOTAL);
                                tx += stats.getSentBytesCount(network, StatsController.TYPE_TOTAL);
                            }
                        }
                        cell.setTextAndValue(getString(R.string.LitegramTrafficTotal),
                                direction(rx, tx), true);
                    }
                    break;
                }
                case TYPE_INFO_PRIVACY: {
                    TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    if (position == infoRow) {
                        cell.setText(getString(R.string.LitegramTrafficInfo));
                        cell.setBackground(Theme.getThemedDrawable(mContext,
                                R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow));
                    }
                    break;
                }
            }
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int type = holder.getItemViewType();
            return type == TYPE_TEXT || type == TYPE_CHECK;
        }

        @Override
        public int getItemViewType(int position) {
            if (position == headerRow) {
                return TYPE_HEADER;
            } else if (position == autoRow) {
                return TYPE_CHECK;
            } else if (position == infoRow) {
                return TYPE_INFO_PRIVACY;
            }
            return TYPE_TEXT;
        }
    }
}
