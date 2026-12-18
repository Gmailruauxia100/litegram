package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.proxy.LocalTransports;

import java.util.ArrayList;
import java.util.Collections;
import java.util.function.BiConsumer;

public final class XrayImportDialog {
    private final BaseFragment fragment;
    private final BiConsumer<String, String> activate;
    private final SharedPreferences sources;

    XrayImportDialog(BaseFragment fragment, BiConsumer<String, String> activate) {
        this.fragment = fragment;
        this.activate = activate;
        sources = fragment.getParentActivity().getSharedPreferences("litegram_xray_subscriptions", Context.MODE_PRIVATE);
    }

    public static void showFor(BaseFragment fragment) {
        new XrayImportDialog(fragment, (config, label) -> {
            try {
                LocalTransports.activate(LocalTransports.XRAY, config, label);
                Toast.makeText(fragment.getParentActivity(), text(R.string.LgXraySelected), Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(fragment.getParentActivity(), text(R.string.LiteLocalTransportFailed), Toast.LENGTH_LONG).show();
            }
        }).show();
    }

    void show() {
        ArrayList<String> urls = new ArrayList<>(sources.getAll().keySet());
        Collections.sort(urls);
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();

        labels.add(text(R.string.LgImportXray));
        actions.add(() -> edit(""));

        String currentOutbound = LocalTransports.outbound();
        boolean current = !currentOutbound.isEmpty();
        if (current) {
            labels.add(text(R.string.LgCurrentXray));
            actions.add(() -> edit(currentOutbound));

            labels.add(text(R.string.LgXrayOutbounds));
            actions.add(() -> showOutbounds(currentOutbound));
        }

        labels.add(text(R.string.LgXraySniffing) + " · " + sniffingLabel(LocalTransports.getXraySniffingMode()));
        actions.add(this::chooseSniffingMode);

        labels.add(text(R.string.LgXrayLogs));
        actions.add(this::showLogs);

        org.telegram.messenger.SharedConfig.loadProxyList();
        org.telegram.messenger.SharedConfig.ProxyInfo active = org.telegram.messenger.SharedConfig.currentProxy;
        boolean xrayEnabled = org.telegram.messenger.SharedConfig.isProxyEnabled() && active != null
                && LocalTransports.XRAY.equals(LocalTransports.kind(active.settings));
        if (xrayEnabled) {
            labels.add(text(R.string.LgXrayDisconnect));
            actions.add(() -> org.telegram.messenger.SharedConfig.setProxyEnable(false));
        }

        for (int i = 0; i < urls.size(); i++) {
            final String url = urls.get(i);
            labels.add(text(R.string.LgSubscription) + " " + (i + 1) + " · " + Uri.parse(url).getHost());
            actions.add(() -> subscription(url));
        }

        String title = "Xray";
        String activeLabel = LocalTransports.outboundLabel();
        if (current && !TextUtils.isEmpty(activeLabel)) {
            title = "Xray · " + activeLabel;
        }
        menu(title, labels.toArray(new String[0]), index -> actions.get(index).run());
    }

    private void showOutbounds(String configJson) {
        try {
            JSONObject parsed = LocalTransports.parseConfig(configJson);
            JSONArray outbounds = parsed.optJSONArray("outbounds");
            if (outbounds == null || outbounds.length() == 0) return;
            JSONObject routing = parsed.optJSONObject("routing");
            JSONArray rules = routing != null ? routing.optJSONArray("rules") : null;
            int rulesCount = rules != null ? rules.length() : 0;

            String[] items = new String[outbounds.length()];
            for (int i = 0; i < outbounds.length(); i++) {
                JSONObject ob = outbounds.optJSONObject(i);
                String proto = ob != null ? ob.optString("protocol", "?") : "?";
                String tag = ob != null ? ob.optString("tag", "") : "";
                String name = tag.isEmpty() ? proto : tag + " (" + proto + ")";
                if (i == 0) {
                    name += " · " + text(R.string.LgXrayDefaultOutbound);
                }
                items[i] = (i + 1) + ". " + name;
            }
            String title = text(R.string.LgXrayOutbounds) + " (" + outbounds.length() + ", rules: " + rulesCount + ")";
            menu(title, items, index -> {
                if (index > 0 && LocalTransports.promoteOutbound(index)) {
                    Toast.makeText(fragment.getParentActivity(), text(R.string.LgXraySelected), Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(fragment.getParentActivity(), text(R.string.LiteXrayInvalid), Toast.LENGTH_SHORT).show();
        }
    }

    private void chooseSniffingMode() {
        String[] options = new String[]{
                text(R.string.LgXraySniffingAuto),
                text(R.string.LgXraySniffingAlways),
                text(R.string.LgXraySniffingOff)
        };
        menu(text(R.string.LgXraySniffing), options, LocalTransports::setXraySniffingMode);
    }

    private static String sniffingLabel(int mode) {
        return switch (mode) {
            case LocalTransports.SNIFFING_ALWAYS -> text(R.string.LgXraySniffingAlways);
            case LocalTransports.SNIFFING_OFF -> text(R.string.LgXraySniffingOff);
            default -> text(R.string.LgXraySniffingAuto);
        };
    }

    private void showLogs() {
        String log = LocalTransports.getLastXrayLog();
        fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity())
                .setTitle(text(R.string.LgXrayLogs))
                .setMessage(TextUtils.isEmpty(log) ? text(R.string.LgXrayNoLogs) : log)
                .setPositiveButton(text(R.string.OK), null)
                .create());
    }

    private void subscription(String url) {
        menu(Uri.parse(url).getHost(), new String[]{text(R.string.LgChooseServer), text(R.string.Refresh),
                text(R.string.Delete)}, index -> {
            if (index == 1) edit(url);
            else if (index == 2) {
                fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity())
                        .setMessage(text(R.string.LgDeleteSubscription))
                        .setNegativeButton(text(R.string.Cancel), null)
                        .setPositiveButton(text(R.string.Delete), (d, w) -> sources.edit().remove(url).apply()).create());
            } else {
                try {
                    choose(new JSONObject(sources.getString(url, "{}")));
                } catch (Exception e) {
                    edit(url);
                }
            }
        });
    }

    private void edit(String initial) {
        EditText field = new EditText(fragment.getParentActivity());
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        field.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setHint(text(R.string.LiteXrayPrompt));
        field.setMaxLines(8);
        LinearLayout form = new LinearLayout(fragment.getParentActivity());
        form.setOrientation(LinearLayout.VERTICAL);
        form.addView(field);
        EditText userAgent = headerField(form, "User-Agent");
        EditText hwid = headerField(form, "HWID");
        if (initial.startsWith("https://")) {
            try {
                JSONObject cached = new JSONObject(sources.getString(initial, "{}"));
                userAgent.setText(cached.optString("userAgent"));
                hwid.setText(cached.optString("hwid"));
            } catch (org.json.JSONException ignored) { }
        }
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void afterTextChanged(Editable s) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                int visibility = s.toString().trim().startsWith("https://") ? View.VISIBLE : View.GONE;
                userAgent.setVisibility(visibility);
                hwid.setVisibility(visibility);
            }
        });
        field.setText(initial);
        AlertDialog dialog = new AlertDialog.Builder(fragment.getParentActivity()).setTitle(text(R.string.LgImportXray))
                .setView(form).setPositiveButton(text(R.string.Done), null)
                .setNegativeButton(text(R.string.Cancel), null).create();
        fragment.showDialog(dialog);
        android.view.View submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.setOnClickListener(v -> {
            String input = field.getText().toString().trim();
            String agent = userAgent.getText().toString().trim();
            String device = hwid.getText().toString().trim();
            userAgent.setEnabled(false);
            hwid.setEnabled(false);
            submit.setEnabled(false);
            field.setEnabled(false);
            dialog.setTitle(text(R.string.Loading));
            new Thread(() -> {
                JSONObject result = null;
                try {
                    result = LocalTransports.readNodes(input, agent, device);
                    if (input.startsWith("https://")) result.put("userAgent", agent).put("hwid", device);
                } catch (Exception ignored) {
                    // Input and subscription URLs may contain credentials.
                }
                JSONObject nodes = result;
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.isFinished || !dialog.isShowing()) return;
                    if (nodes == null) {
                        dialog.setTitle(text(R.string.LgImportXray));
                        submit.setEnabled(true);
                        field.setEnabled(true);
                        userAgent.setEnabled(true);
                        hwid.setEnabled(true);
                        field.setError(text(R.string.LiteXrayInvalid));
                        return;
                    }
                    if (input.startsWith("https://") && !input.contains("\n")) {
                        sources.edit().putString(input, nodes.toString()).apply();
                    }
                    dialog.dismiss();
                    choose(nodes);
                });
            }, "LitegramXrayImport").start();
        });
    }

    private EditText headerField(LinearLayout form, String label) {
        EditText field = new EditText(form.getContext());
        field.setSingleLine(true);
        field.setHint(label + " · " + text(R.string.LgOptional));
        field.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        field.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        field.setVisibility(View.GONE);
        form.addView(field);
        return field;
    }

    private void choose(JSONObject result) {
        JSONArray configs = result.optJSONArray("nodes");
        if (configs == null || configs.length() == 0) return;
        String[] names = new String[configs.length()];
        for (int i = 0; i < names.length; i++) names[i] = configs.optJSONObject(i).optString("label", "Xray");
        int skipped = result.optInt("skipped");
        String title = text(R.string.LgChooseServer);
        if (skipped > 0) title += " · " + LocaleController.formatString(R.string.LgSkippedServers, skipped);
        menu(title, names, index -> {
            JSONObject entry = configs.optJSONObject(index);
            JSONObject config = entry != null ? entry.optJSONObject("config") : null;
            String label = entry != null ? entry.optString("label", "") : "";
            if (config == null) return;
            AlertDialog progress = new AlertDialog.Builder(fragment.getParentActivity())
                    .setMessage(text(R.string.LgCheckingConfig)).setNegativeButton(text(R.string.Cancel), null).create();
            fragment.showDialog(progress);
            new Thread(() -> {
                boolean valid;
                try {
                    LocalTransports.validateXray(config.toString());
                    valid = true;
                } catch (Exception e) {
                    valid = false;
                }
                final boolean ok = valid;
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.isFinished || !progress.isShowing()) return;
                    progress.dismiss();
                    if (ok) activate.accept(config.toString(), label);
                    else Toast.makeText(fragment.getParentActivity(), text(R.string.LiteXrayInvalid), Toast.LENGTH_LONG).show();
                });
            }, "LitegramXrayCheck").start();
        });
    }

    private void menu(String title, String[] items, java.util.function.Consumer<Integer> click) {
        fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity()).setTitle(title)
                .setItems(items, (d, index) -> click.accept(index)).create());
    }

    private static String text(int id) { return LocaleController.getString(id); }
}
