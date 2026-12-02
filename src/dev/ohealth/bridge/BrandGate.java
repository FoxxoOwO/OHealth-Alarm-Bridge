package dev.ohealth.bridge;

import android.os.Build;

import java.util.Locale;

/**
 * Brand gate: OPPO-family phones natively support watch-phone sync via private ColorOS APIs,
 * so the module stays idle on those devices to avoid interference.
 * Enabled automatically on non-OPPO brands (Samsung, Xiaomi, Honor, Pixel, etc.).
 */
public class BrandGate {

    private static final String[] OPLUS_FAMILY = {"oppo", "oneplus", "realme", "oplus"};

    public final String mode;

    private BrandGate(String mode) {
        this.mode = mode;
    }

    public static BrandGate fromConfig() {
        return new BrandGate(Config.get().brandMode);
    }

    public boolean enabledHere() {
        if ("force".equals(mode)) {
            return true;
        }
        String mfr = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String brand = Build.BRAND == null ? "" : Build.BRAND.toLowerCase(Locale.ROOT);
        for (String o : OPLUS_FAMILY) {
            if (mfr.contains(o) || brand.contains(o)) {
                return false;
            }
        }
        return true;
    }
}
