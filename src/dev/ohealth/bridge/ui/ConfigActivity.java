package dev.ohealth.bridge.ui;

import android.app.Activity;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.HookEntry;
import dev.ohealth.bridge.util.SuShell;

/**
 * Module configuration UI (HyperOS-style, pure programmatic layout, no lambdas).
 * Under libxposed API 101/102 the module has no remote Context — settings are written via root to the target app side.
 */
public class ConfigActivity extends Activity {

    private static final String HEALTH_PKG = HookEntry.TARGET_PKG;
    private static final String HEALTH_DIAG_XML =
            "/data/data/" + HEALTH_PKG + "/shared_prefs/ohealth_bridge.xml";
    private static final String HEALTH_CFG_XML =
            "/data/data/" + HEALTH_PKG + "/shared_prefs/ohealth_bridge_cfg.xml";

    /** Local UI mirror (for displaying current values on reopen) */
    private SharedPreferences uiPrefs;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Hide system window title to avoid duplicating the in-page header
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        uiPrefs = getSharedPreferences("ui_mirror", MODE_PRIVATE);

        int pageBg = Miuix.pageBg(this);
        Window w = getWindow();
        w.setStatusBarColor(pageBg);
        w.setNavigationBarColor(pageBg);
        int flags = w.getDecorView().getSystemUiVisibility();
        if (!Miuix.dark(this)) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        w.getDecorView().setSystemUiVisibility(flags);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(pageBg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Miuix.dp(this, 16);
        root.setPadding(pad, Miuix.dp(this, 20), pad, Miuix.dp(this, 28));
        scroll.addView(root);
        setContentView(scroll);

        /* ---------- Header ---------- */
        TextView title = new TextView(this);
        title.setText("OHealth Alarm Bridge");
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Miuix.textMain(this));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Sync alarms with OPPO/OnePlus watches on non-OPPO phones");
        sub.setTextSize(14);
        sub.setTextColor(Miuix.textSub(this));
        sub.setPadding(0, Miuix.dp(this, 4), 0, 0);
        root.addView(sub);

        /* ---------- Features ---------- */
        root.addView(Miuix.sectionTitle(this, "Features"));
        LinearLayout cardFn = Miuix.card(this);
        root.addView(cardFn);

        final boolean[] vEnabled = {uiPrefs.getBoolean("enabled", true)};
        cardFn.addView(Miuix.switchRow(this, "Enable Module", "Master switch for alarm sync",
                vEnabled[0], new Miuix.SwitchRowListener() {
                    public void onChanged(boolean checked) {
                        vEnabled[0] = checked;
                        uiPrefs.edit().putBoolean("enabled", checked).apply();
                    }
                }));
        Miuix.addDivider(this, cardFn);

        final boolean[] vAlarm = {uiPrefs.getBoolean("alarm_sync", true)};
        cardFn.addView(Miuix.switchRow(this, "Alarm Sync", "Forward ringing alarms to watch with dismiss and snooze support",
                vAlarm[0], new Miuix.SwitchRowListener() {
                    public void onChanged(boolean checked) {
                        vAlarm[0] = checked;
                        uiPrefs.edit().putBoolean("alarm_sync", checked).apply();
                    }
                }));

        /* ---------- Alarm Detection ---------- */
        root.addView(Miuix.sectionTitle(this, "Alarm Detection"));
        LinearLayout cardAlarm = Miuix.card(this);
        root.addView(cardAlarm);

        final boolean[] vAny = {uiPrefs.getBoolean("any_package", true)};
        cardAlarm.addView(Miuix.switchRow(this, "Match by Notification Category", "Detect alarm notifications from any app (best compatibility)",
                vAny[0], new Miuix.SwitchRowListener() {
                    public void onChanged(boolean checked) {
                        vAny[0] = checked;
                        uiPrefs.edit().putBoolean("any_package", checked).apply();
                    }
                }));
        Miuix.addDivider(this, cardAlarm);

        LinearLayout pkgRow = Miuix.row(this);
        pkgRow.setOrientation(LinearLayout.VERTICAL);
        TextView pkgLabel = new TextView(this);
        pkgLabel.setText("App Whitelist");
        pkgLabel.setTextSize(16);
        pkgLabel.setTextColor(Miuix.textMain(this));
        pkgRow.addView(pkgLabel);
        TextView pkgHint = new TextView(this);
        pkgHint.setText("Used when the option above is off; separate package names with commas");
        pkgHint.setTextSize(13);
        pkgHint.setTextColor(Miuix.textSub(this));
        pkgHint.setPadding(0, Miuix.dp(this, 2), 0, Miuix.dp(this, 8));
        pkgRow.addView(pkgHint);
        final EditText editPkgs = Miuix.edit(this,
                uiPrefs.getString("clock_pkgs", Config.DEFAULT_CLOCK_PKGS));
        pkgRow.addView(editPkgs);
        cardAlarm.addView(pkgRow);

        /* ---------- Status ---------- */
        root.addView(Miuix.sectionTitle(this, "Status"));
        LinearLayout cardStat = Miuix.card(this);
        root.addView(cardStat);

        status = new TextView(this);
        status.setTextSize(12);
        status.setTypeface(Typeface.MONOSPACE);
        status.setTextColor(Miuix.textMain(this));
        status.setText("No data yet. Tap \"Save & Apply\" first, then restart OHealth.");
        int sh = Miuix.dp(this, 16);
        status.setPadding(sh, Miuix.dp(this, 14), sh, Miuix.dp(this, 14));
        cardStat.addView(status);

        Button btnDiag = Miuix.button(this, "Runtime Status");
        Button btnLog = Miuix.button(this, "Module Logs");
        cardStat.addView(Miuix.buttonPair(this, btnDiag, btnLog));

        /* ---------- Maintenance ---------- */
        root.addView(Miuix.sectionTitle(this, "Maintenance"));
        LinearLayout cardTool = Miuix.card(this);
        root.addView(cardTool);

        cardTool.addView(Miuix.noteRow(this,
                "If the module is not working, try the actions below in order."));

        Button btnLsp = Miuix.button(this, "Check Scope");
        Button btnLogs = Miuix.button(this, "Full LSPosed Log");
        cardTool.addView(Miuix.buttonPair(this, btnLsp, btnLogs));

        Button btnDb = Miuix.button(this, "Query Scope DB");
        Button btnRestart = Miuix.button(this, "Restart OHealth");
        cardTool.addView(Miuix.buttonPair(this, btnDb, btnRestart));

        /* ---------- Save ---------- */
        LinearLayout saveWrap = new LinearLayout(this);
        saveWrap.setOrientation(LinearLayout.VERTICAL);
        saveWrap.setPadding(0, Miuix.dp(this, 20), 0, 0);
        root.addView(saveWrap);
        Button save = Miuix.primaryButton(this, "Save & Apply");
        saveWrap.addView(save);

        TextView foot = new TextView(this);
        foot.setText("After saving, restart OHealth and reconnect your watch via Bluetooth.\nLogs: logcat -s OHealthBridge");
        foot.setTextSize(12);
        foot.setTextColor(Miuix.textSub(this));
        foot.setPadding(Miuix.dp(this, 4), Miuix.dp(this, 14), Miuix.dp(this, 4), 0);
        saveWrap.addView(foot);

        /* ---------- Actions ---------- */
        btnDiag.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDiag();
            }
        });

        btnLsp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAsync("echo '== DB registration (occurrences) =='; "
                        + "grep -ahoE '(dev.ohealth.bridge|" + HEALTH_PKG + ")' /data/adb/lspd/config/modules_config.db /data/adb/lspd/config/modules_config.db-wal 2>/dev/null | sort | uniq -c; "
                        + "echo '== modules.log entries =='; "
                        + "grep -ai ohealth /data/adb/lspd/log/modules_*.log 2>/dev/null | tail -20; "
                        + "echo '== verbose.log entries =='; "
                        + "grep -ai ohealth /data/adb/lspd/log/verbose_*.log 2>/dev/null | tail -20; "
                        + "true",
                        "dev.ohealth.bridge indicates registration; logs show module load results");
            }
        });

        btnLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAsync("logcat -d -s OHealthBridge OHealthBridge.Alarm OHealthBridge.ClockLink | tail -80",
                        "OHealthBridge live logcat");
            }
        });

        btnDb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                queryLspDb();
            }
        });

        btnLogs.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAsync("echo '== modules.log last 60 lines =='; tail -60 /data/adb/lspd/log/modules_*.log 2>/dev/null; true",
                        "LSPosed module logs");
            }
        });

        btnRestart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartHealth();
            }
        });

        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveConfigToHealth(vEnabled[0], vAlarm[0],
                        vAny[0], editPkgs.getText().toString().trim());
            }
        });
    }

    /* ---------------- Config: write target app prefs via root ---------------- */

    private void saveConfigToHealth(boolean enabled, boolean alarm,
                                    boolean anyPkg, String pkgs) {
        pkgs = pkgs == null ? "" : pkgs.replace("\r", "").replace("\n", "");
        // Local mirror
        uiPrefs.edit()
                .putBoolean("enabled", enabled)
                .putBoolean("alarm_sync", alarm)
                .putBoolean("any_package", anyPkg)
                .putString("clock_pkgs", pkgs)
                .apply();

        // Target prefs XML (SharedPreferences format)
        StringBuilder x = new StringBuilder();
        x.append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n");
        x.append("    <boolean name=\"enabled\" value=\"").append(enabled).append("\" />\n");
        x.append("    <boolean name=\"alarm_sync\" value=\"").append(alarm).append("\" />\n");
        x.append("    <boolean name=\"any_package\" value=\"").append(anyPkg).append("\" />\n");
        x.append("    <string name=\"brand_mode\">auto</string>\n");
        x.append("    <string name=\"clock_pkgs\">").append(pkgs.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</string>\n");
        x.append("</map>\n");
        final String xml = x.toString();

        post("Writing configuration…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 1. Write file and fix ownership/permissions (heredoc delimiter must be on its own line)
                String script =
                        "mkdir -p /data/data/" + HEALTH_PKG + "/shared_prefs\n"
                                + "cat > '" + HEALTH_CFG_XML + "' << 'OHEOF'\n"
                                + xml
                                + "OHEOF\n"
                                + "chown $(stat -c %u:%g /data/data/" + HEALTH_PKG + ") '"
                                + HEALTH_CFG_XML + "'\n"
                                + "chmod 660 '" + HEALTH_CFG_XML + "'\n"
                                + "restorecon '" + HEALTH_CFG_XML + "' 2>/dev/null; true";
                SuShell.Result r = SuShell.exec(script, 25L);
                if (!r.success) {
                    post("Write failed. Please verify root access:\n" + r.output);
                    return;
                }
                // 2. Restart OHealth separately so slow force-stop doesn't affect file-write status
                SuShell.Result r2 = SuShell.exec("am force-stop " + HEALTH_PKG, 20L);
                post(r2.success ? "Configuration saved. Reopen OHealth to take effect."
                        : "Configuration saved, but failed to restart OHealth. Please reopen it manually.");
            }
        }).start();
    }

    /* ---------------- Diagnostics: read back target side via root ---------------- */
    private void restartHealth() {
        post("Restarting OHealth…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                SuShell.exec("am force-stop " + HEALTH_PKG);
                try {
                    Thread.sleep(1200);
                } catch (InterruptedException ignored) {
                }
                SuShell.exec("monkey -p " + HEALTH_PKG + " -c android.intent.category.LAUNCHER 1");
                post("Restarted. Reconnect watch Bluetooth once, then test alarm sync.");
            }
        }).start();
    }

    private void queryLspDb() {
        post("Reading LSPosed config database…");
        final String dst = getFilesDir().getAbsolutePath() + "/mc.db";
        new Thread(new Runnable() {
            @Override
            public void run() {
                SuShell.exec("rm -f " + dst + " " + dst + "-wal " + dst + "-shm"
                        + " && cp /data/adb/lspd/config/modules_config.db " + dst
                        + " && cp /data/adb/lspd/config/modules_config.db-wal " + dst + "-wal 2>/dev/null"
                        + " ; chown $(stat -c %u /data/data/dev.ohealth.bridge):$(stat -c %g /data/data/dev.ohealth.bridge) "
                        + dst + " " + dst + "-wal 2>/dev/null ; chmod 600 " + dst + " ; true");
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        dumpDb(dst);
                    }
                });
            }
        }).start();
    }

    private void showDiag() {
        post("Reading runtime status…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                SuShell.Result r = SuShell.exec("cat " + HEALTH_DIAG_XML);
                final String out = (r.success && r.output != null && r.output.contains("module_state"))
                        ? r.output.replace("><", ">" + (char) 10 + "<")
                        : null;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (out == null) {
                            status.setText("No data yet: module has not reported status.\nTap \"Save & Apply\" first, then restart OHealth.");
                        } else {
                            status.setText("--- Raw Status ---" + (char) 10 + out);
                        }
                    }
                });
            }
        }).start();
    }

    private void dumpDb(String path) {
        StringBuilder sb = new StringBuilder();
        try {
            SQLiteDatabase d = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE);
            sb.append("== modules (detected) ==\012");
            appendRows(sb, d, "SELECT module_pkg_name, apk_path FROM modules");
            sb.append("\012== modules_state (1 = enabled) ==\012");
            appendRows(sb, d, "SELECT module_pkg_name, user_id, enabled, scope_request_blocked FROM modules_state");
            sb.append("\012== scope (should include " + HEALTH_PKG + ") ==\012");
            appendRows(sb, d, "SELECT module_pkg_name, app_pkg_name, user_id FROM scope");
            d.close();
        } catch (Throwable t) {
            sb.append("Failed to open database: ").append(t);
        }
        final String out = sb.toString();
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                status.setText(out);
            }
        });
    }

    private void appendRows(StringBuilder sb, SQLiteDatabase d, String sql) {
        try {
            Cursor c = d.rawQuery(sql, null);
            while (c.moveToNext()) {
                StringBuilder row = new StringBuilder();
                for (int i = 0; i < c.getColumnCount(); i++) {
                    if (i > 0) {
                        row.append(" | ");
                    }
                    row.append(c.getString(i));
                }
                sb.append(row).append('\012');
            }
            c.close();
        } catch (Throwable t) {
            sb.append("query failed: ").append(t);
        }
    }

    private void runAsync(String cmd, String note) {
        status.setText("Running: " + cmd.substring(0, Math.min(50, cmd.length())) + "…");
        final String c = cmd;
        final String n = note;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final SuShell.Result r = SuShell.exec(c);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        status.setText((r.success ? "Done" : "Failed") + "\n" + n + "\n----\n" + r.output);
                    }
                });
            }
        }).start();
    }

    private void post(final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                status.setText(s);
            }
        });
    }
}
