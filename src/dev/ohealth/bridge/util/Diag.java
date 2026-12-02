package dev.ohealth.bridge.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.ohealth.bridge.HookEntry;
import dev.ohealth.bridge.Xp;

/**
 * Diagnostic recorder (under API 101/102 the module has no remote Context;
 * writes into target app's private prefs + external file, read back by UI via root).
 */
public final class Diag {

    private static final String PREFS = "ohealth_bridge";
    private static final Map<String, String> pending = new LinkedHashMap<>();
    private static volatile Context sTargetContext;

    private Diag() {
    }

    /** Target app Context (provided by Application.attachBaseContext hook anchor) */
    public static void setTargetContext(Context c) {
        if (c != null) {
            sTargetContext = c;
            record("target_context", "attached@" + System.currentTimeMillis());
        }
    }

    public static Context getTargetContext() {
        return sTargetContext;
    }

    public static void record(String key, String value) {
        synchronized (pending) {
            pending.put(key, value);
        }
        flush();
    }

    public static String shortName(String pkg) {
        return pkg == null ? "?" : pkg.substring(pkg.lastIndexOf('.') + 1);
    }

    public static void flush() {
        Context c = sTargetContext;
        if (c == null) {
            // Fallback: request context directly from target app (callbacks can fire before anchor)
            Context fallback = dev.ohealth.bridge.Targets.appContext();
            if (fallback != null) {
                sTargetContext = fallback;
                c = sTargetContext;
            }
        }
        if (c == null) {
            return;
        }
        Map<String, String> snapshot;
        synchronized (pending) {
            if (pending.isEmpty()) {
                return;
            }
            snapshot = new LinkedHashMap<>(pending);
            pending.clear();
        }
        try {
            SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            for (Map.Entry<String, String> en : snapshot.entrySet()) {
                e.putString(en.getKey(), en.getValue() == null ? "null" : en.getValue());
            }
            e.apply();
        } catch (Throwable t) {
            Xp.log("OHealthBridge.Diag", "flush prefs failed", t);
        }
        // Secondary log: append to target app external files dir (readable via root)
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir != null) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> en : snapshot.entrySet()) {
                    sb.append(en.getKey()).append('=').append(en.getValue()).append('\n');
                }
                File f = new File(dir, "ohealth_bridge_diag.txt");
                boolean append = !f.exists() || f.length() < 262144L;
                FileOutputStream fo = null;
                try {
                    fo = new FileOutputStream(f, append);
                    fo.write(("---- @" + System.currentTimeMillis() + "\n" + sb).getBytes());
                } finally {
                    if (fo != null) {
                        fo.close();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Used by HookEntry to defer records while target context is not yet attached */
    public static boolean hasTargetContext() {
        return sTargetContext != null;
    }

    public static void flushWhenAttached() {
        if (hasTargetContext() && !pending.isEmpty()) {
            flush();
        }
    }

    /** Prevent unused import warning */
    static String marker() {
        return HookEntry.TARGET_PKG;
    }
}
