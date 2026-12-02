package dev.ohealth.bridge;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * Module configuration (API 101/102: module has no own remote Context).
 * The UI writes settings via root to the target app's private prefs file ohealth_bridge_cfg.xml,
 * and the hook side (same UID) reads it directly via java.io; defaults (all enabled) apply if unreadable.
 */
public class Config {

    public static final String MODULE_PKG = "dev.ohealth.bridge";
    public static final String TARGET_PKG = HookEntry.TARGET_PKG;
    public static final String CFG_FILE =
            "/data/data/" + TARGET_PKG + "/shared_prefs/ohealth_bridge_cfg.xml";
    public static final String DEFAULT_CLOCK_PKGS =
            "com.android.deskclock,com.hihonor.deskclock,com.google.android.deskclock,com.sec.android.app.clockpackage";

    public final boolean enabled;
    public final boolean alarmSync;
    /** true: identify alarms solely by notification.category == alarm without package filtering */
    public final boolean anyPackage;
    /** true: strictly distinguish upcoming reminders from actually firing alarms (default true); set false for loose matching */
    public final boolean strictRinging;
    /** Comma-separated package whitelist for alarm notifications (used when anyPackage=false) */
    public final java.util.List<String> clockPackages;
    /** auto: enable automatically on non-OPPO devices; force: always enable */
    public final String brandMode;

    private static volatile Config instance;

    private Config(boolean enabled, boolean alarm, boolean anyPkg,
                   boolean strict, String mode, java.util.List<String> pkgs) {
        this.enabled = enabled;
        this.alarmSync = alarm;
        this.anyPackage = anyPkg;
        this.strictRinging = strict;
        this.brandMode = mode;
        this.clockPackages = pkgs;
    }

    private static java.util.List<String> parsePkgs(String csv) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (csv != null) {
            for (String s : csv.split(",")) {
                s = s.trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    public static Config get() {
        Config c = instance;
        if (c == null) {
            synchronized (Config.class) {
                c = instance;
                if (c == null) {
                    instance = c = load();
                }
            }
        }
        return c;
    }

    private static Config load() {
        boolean enabled = true, alarm = true, anyPkg = true, strict = true;
        String mode = "auto", pkgs = DEFAULT_CLOCK_PKGS;

        // Target app private prefs file (written and chowned by UI via root; read directly by hook under same UID)
        try {
            File f = new File(CFG_FILE);
            if (f.canRead()) {
                StringBuilder sb = new StringBuilder();
                BufferedReader r = new BufferedReader(new FileReader(f));
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                r.close();
                String xml = sb.toString();
                enabled = parseBool(xml, "enabled", enabled);
                alarm = parseBool(xml, "alarm_sync", alarm);
                anyPkg = parseBool(xml, "any_package", anyPkg);
                strict = parseBool(xml, "strict_ringing", strict);
                mode = parseString(xml, "brand_mode", mode);
                pkgs = parseString(xml, "clock_pkgs", pkgs);
            }
        } catch (Throwable ignored) {
        }

        return new Config(enabled, alarm, anyPkg, strict, mode, parsePkgs(pkgs));
    }

    /** SharedPreferences XML: boolean/int use value="..", string uses element text */
    private static boolean parseBool(String xml, String name, boolean def) {
        String v = attrValue(xml, name, "value");
        if (v == null) {
            v = elementText(xml, name);
        }
        return v == null ? def : Boolean.parseBoolean(v);
    }

    private static String parseString(String xml, String name, String def) {
        String v = elementText(xml, name);
        if (v == null) {
            v = attrValue(xml, name, "value");
        }
        return v == null ? def : v;
    }

    private static String attrValue(String xml, String name, String attr) {
        int i = xml.indexOf("name=\"" + name + "\"");
        if (i < 0) {
            return null;
        }
        int tagEnd = xml.indexOf('>', i);
        int v = xml.indexOf(attr + "=\"", i);
        if (v < 0 || (tagEnd > 0 && v > tagEnd)) {
            return null;
        }
        int s = v + attr.length() + 2;
        int e = xml.indexOf('"', s);
        return (e > 0 && (tagEnd < 0 || e < tagEnd)) ? xml.substring(s, e) : null;
    }

    private static String elementText(String xml, String name) {
        int i = xml.indexOf("name=\"" + name + "\"");
        if (i < 0) {
            return null;
        }
        int gt = xml.indexOf('>', i);
        if (gt <= 0 || xml.charAt(gt - 1) == '/') {
            return null;
        }
        int lt = xml.indexOf("</string>", gt);
        if (lt > gt) {
            return xml.substring(gt + 1, lt)
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&amp;", "&");
        }
        return null;
    }

    /** Called on the hook side when the target package loads to refresh configuration */
    public static void reload() {
        instance = load();
    }
}
