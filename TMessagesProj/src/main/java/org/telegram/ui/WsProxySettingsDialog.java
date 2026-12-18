package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.proxy.LocalTransports;

public final class WsProxySettingsDialog {
    private WsProxySettingsDialog() {
    }

    public static void showFor(BaseFragment fragment) {
        Context context = fragment.getParentActivity();
        if (context == null) return;

        ScrollView scroll = new ScrollView(context);
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(12), dp(20), dp(8));
        scroll.addView(layout);

        JSONObject status = LocalTransports.wsStatus();
        TextView statusView = new TextView(context);
        statusView.setTextSize(13);
        statusView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        boolean running = status.optBoolean("running", false);
        StringBuilder info = new StringBuilder();
        info.append(running ? text(R.string.LgWsStatusRunning) : text(R.string.LgWsStatusStopped));
        if (running) {
            info.append(" · WS ").append(status.optInt("connections_ws"))
                    .append(" · CF ").append(status.optInt("connections_cfproxy"))
                    .append(" · H2 ").append(status.optInt("connections_h2"))
                    .append(" · err ").append(status.optInt("ws_errors"));
            long up = status.optLong("bytes_up");
            long down = status.optLong("bytes_down");
            if (up > 0 || down > 0) {
                info.append("\n↑ ").append(AndroidUtilities.formatFileSize(up))
                        .append("  ↓ ").append(AndroidUtilities.formatFileSize(down));
            }
        }
        statusView.setText(info.toString());
        statusView.setPadding(0, 0, 0, dp(10));
        layout.addView(statusView);

        CheckBox cfCheck = check(context, text(R.string.LgWsFallbackCf), LocalTransports.wsFallbackCf());
        CheckBox h2Check = check(context, text(R.string.LgWsH2Media), LocalTransports.wsH2Media());
        CheckBox noTlsCheck = check(context, text(R.string.LgWsNoTls), LocalTransports.wsDisableSecure());
        cfCheck.setOnCheckedChangeListener((b, checked) -> h2Check.setEnabled(checked));
        h2Check.setEnabled(cfCheck.isChecked());
        layout.addView(cfCheck);
        layout.addView(h2Check);
        layout.addView(noTlsCheck);

        TextView poolLabel = label(context, text(R.string.LgWsPoolSize) + " (0–8)");
        EditText poolField = field(context, "2", String.valueOf(LocalTransports.wsPoolSize()),
                InputType.TYPE_CLASS_NUMBER);
        layout.addView(poolLabel);
        layout.addView(poolField);

        TextView fakeTlsLabel = label(context, text(R.string.LgWsFakeTlsDomain));
        EditText fakeTlsField = field(context, "example.com", LocalTransports.wsFakeTlsDomain(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        layout.addView(fakeTlsLabel);
        layout.addView(fakeTlsField);

        TextView cfLabel = label(context, text(R.string.LgWsCfDomains));
        EditText cfField = field(context, "domain1.example, domain2.example", LocalTransports.wsCfDomains(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        layout.addView(cfLabel);
        layout.addView(cfField);

        TextView workerLabel = label(context, text(R.string.LgWsWorkerDomains));
        EditText workerField = field(context, "worker.workers.dev", LocalTransports.wsCfWorkerDomains(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        layout.addView(workerLabel);
        layout.addView(workerField);

        TextView dcLabel = label(context, text(R.string.LgWsDcRedirects));
        EditText dcField = field(context, "2:149.154.167.220, 4:149.154.167.220", LocalTransports.wsDcRedirects(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        layout.addView(dcLabel);
        layout.addView(dcField);

        AlertDialog dialog = new AlertDialog.Builder(context, fragment.getResourceProvider())
                .setTitle(text(R.string.LgWsProxySettings))
                .setView(scroll)
                .setPositiveButton(text(R.string.Save), (d, w) -> {
                    int poolSize = LocalTransports.wsPoolSize();
                    String poolText = poolField.getText().toString().trim();
                    if (!TextUtils.isEmpty(poolText)) {
                        try {
                            poolSize = Integer.parseInt(poolText);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    LocalTransports.setWsFallbackCf(cfCheck.isChecked());
                    LocalTransports.setWsH2Media(h2Check.isChecked());
                    LocalTransports.setWsDisableSecure(noTlsCheck.isChecked());
                    LocalTransports.setWsPoolSize(poolSize);
                    LocalTransports.setWsFakeTlsDomain(fakeTlsField.getText().toString());
                    LocalTransports.setWsCfDomains(cfField.getText().toString());
                    LocalTransports.setWsCfWorkerDomains(workerField.getText().toString());
                    LocalTransports.setWsDcRedirects(dcField.getText().toString());
                    LocalTransports.restartIfActive(LocalTransports.WS);
                    Toast.makeText(context, text(R.string.LgWsSettingsSaved), Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(text(R.string.LgWsRestart), (d, w) -> LocalTransports.restartIfActive(LocalTransports.WS))
                .setNegativeButton(text(R.string.Cancel), null)
                .create();
        fragment.showDialog(dialog);
    }

    private static CheckBox check(Context context, String title, boolean checked) {
        CheckBox cb = new CheckBox(context);
        cb.setText(title);
        cb.setChecked(checked);
        cb.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        cb.setGravity(Gravity.CENTER_VERTICAL);
        cb.setPadding(dp(4), dp(6), dp(4), dp(6));
        return cb;
    }

    private static TextView label(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextBlue));
        tv.setPadding(0, dp(10), 0, dp(2));
        return tv;
    }

    private static EditText field(Context context, String hint, String value, int inputType) {
        EditText et = new EditText(context);
        et.setInputType(inputType | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setHint(hint);
        et.setText(value);
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setMaxLines(3);
        return et;
    }

    private static String text(int id) {
        return LocaleController.getString(id);
    }
}
