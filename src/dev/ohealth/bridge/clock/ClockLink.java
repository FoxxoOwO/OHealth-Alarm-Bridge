package dev.ohealth.bridge.clock;

import android.content.Context;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import dev.ohealth.bridge.Targets;
import dev.ohealth.bridge.Xp;
import dev.ohealth.bridge.util.Diag;

/**
 * ClockLinkManager / AlarmDataController resolver (supports 6.7.x - 6.10.x and int'l 5.1.x).
 *
 * Legacy (6.7 - 6.9):
 *  - 6.9.x: AlarmDataController is a Kotlin lazy property exposed via getMAlarmDataController();
 *  - 6.7.x: assigned directly to field mAlarmDataController inside init(Context);
 *  - Fallback: invoke getValue() on mAlarmDataController$delegate (kotlin.Lazy).
 *
 * Modern (6.10+): class names obfuscated by R8
 *  - ClockLinkManager -> com.heytap.wearable.watch.clock.manager.f
 *      fields a/b/c are kotlin.Lazy: a->AlarmDataController(d), b->Global(g), c->Third(h)
 *  - AlarmDataController -> com.heytap.wearable.watch.clock.manager.d
 *      methods preserved: alarmClockRing(PlatformClockInfo) / dismissClock(J) / snoozeClock(J)
 */
public final class ClockLink {

    private static final String TAG = "OHealthBridge.ClockLink";
    private static final String CLM = "com.heytap.wearable.watch.clock.manager.ClockLinkManager";
    private static final String ADC = "com.heytap.wearable.watch.clock.manager.AlarmDataController";
    private static final String NEW_CLM = "com.heytap.wearable.watch.clock.manager.f";
    private static final String NEW_ADC = "com.heytap.wearable.watch.clock.manager.d";

    private static boolean sLoggedUnavailable = false;

    private ClockLink() {
    }

    /** Warm up on MainActivity.onResume to materialize singleton & controller early */
    public static void warmUp() {
        getAlarmController(null);
    }

    /** Check whether object provides alarmClockRing(PlatformClockInfo) */
    private static boolean looksLikeAlarmController(Object o) {
        if (o == null) {
            return false;
        }
        try {
            Class<?> info = Xp.findClass("com.coloros.platformalarmclock.PlatformClockInfo");
            o.getClass().getMethod("alarmClockRing", info);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Obtain the AlarmDataController instance using version-specific strategies.
     * @param context nullable; only needed by legacy init(Context)
     */
    public static Object getAlarmController(Context context) {
        Object found = null;

        // ---- Int'l 5.1.x: ClockLinkManager(ia3) static field a -> f() = AlarmDataController(uz) ----
        if (Targets.gen() == Targets.GEN_INT) {
            try {
                Object clm = Xp.getStaticObjectField(Targets.clockLinkManagerClass(), "a");
                if (clm == null) {
                    clm = Xp.newInstance(Targets.clockLinkManagerClass());
                }
                Object r = Xp.callMethod(clm, "f");
                if (looksLikeAlarmController(r)) {
                    Diag.record("clocklink", "strategy int.ok(ia3.f)");
                    return r;
                }
            } catch (Throwable t) {
                Diag.record("clocklink", "strategy int failed: " + t);
            }
        }

        // ---- Legacy (6.7 - 6.9) ----
        try {
            Class<?> clmCls = Xp.findClass(CLM);
            Object clm = resolveManager(clmCls);

            // Strategy 1: 6.9.x getter (created lazily)
            try {
                Method m = clmCls.getMethod("getMAlarmDataController");
                Object r = m.invoke(clm);
                if (r != null) {
                    Diag.record("clocklink", "strategy1 ok");
                    found = r;
                }
            } catch (Throwable ignored) {
            }

            // Strategy 2: direct field (6.7.x)
            if (found == null) {
                found = getFieldValue(clm, "mAlarmDataController");
                if (found != null) {
                    Diag.record("clocklink", "strategy2 ok");
                }
            }

            // Strategy 3: legacy init(Context), then read field
            if (found == null && context != null && hasMethod(clmCls, "init", Context.class)) {
                Xp.callMethod(clm, "init", context);
                found = getFieldValue(clm, "mAlarmDataController");
                if (found == null) {
                    // Legacy gate was gated by OPPO check; instantiate and assign manually
                    Object created = Xp.newInstance(Xp.findClass(ADC));
                    trySetField(clm, "mContext", context);
                    trySetField(clm, "mAlarmDataController", created);
                    found = created;
                }
                if (found != null) {
                    Diag.record("clocklink", "strategy3 ok");
                }
            }

            // Strategy 4: lazy delegate
            if (found == null) {
                Object delegate = getFieldValue(clm, "mAlarmDataController$delegate");
                if (delegate != null) {
                    found = Xp.callMethod(delegate, "getValue");
                    if (found != null) {
                        Diag.record("clocklink", "strategy4 ok");
                    }
                }
            }
        } catch (Throwable ignoredOld) {
            // Expected on modern builds where legacy class names do not exist
        }

        if (found != null) {
            return found;
        }

        // ---- Modern (6.10+): manager.f INSTANCE + kotlin.Lazy fields ----
        try {
            Class<?> f = Xp.findClass(NEW_CLM);
            Object inst = Xp.getStaticObjectField(f, "INSTANCE");
            if (inst != null) {
                for (Field fl : f.getDeclaredFields()) {
                    if (!"kotlin.Lazy".equals(fl.getType().getName())) {
                        continue;
                    }
                    fl.setAccessible(true);
                    Object lazy = fl.get(inst);
                    if (lazy == null) {
                        continue;
                    }
                    Object ctrl = Xp.callMethod(lazy, "getValue");
                    if (looksLikeAlarmController(ctrl)) {
                        Diag.record("clocklink", "strategy5 ok(field=" + fl.getName() + ")");
                        return ctrl;
                    }
                }
            }
        } catch (Throwable t) {
            Diag.record("clocklink", "strategy5 failed: " + t);
        }

        // ---- Modern fallback: instantiate manager.d directly ----
        try {
            Object ctrl = Xp.newInstance(Xp.findClass(NEW_ADC));
            if (ctrl != null) {
                Diag.record("clocklink", "strategy6 ok(direct new)");
                return ctrl;
            }
        } catch (Throwable t) {
            Diag.record("clocklink", "strategy6 failed: " + t);
        }

        if (!sLoggedUnavailable) {
            sLoggedUnavailable = true;
            Xp.log(TAG, "getAlarmController: all strategies failed");
        }
        return null;
    }

    /**
     * Resolve the ClockLinkManager singleton.
     *  - 6.9.x: Kotlin object with static INSTANCE field (no getInstance() method)
     *  - 6.7.x: static getInstance()
     */
    private static Object resolveManager(Class<?> clmCls) {
        Object m = Xp.getStaticObjectField(clmCls, "INSTANCE");
        if (m != null) {
            Diag.record("clocklink", "singleton=INSTANCE");
            return m;
        }
        m = Xp.callStaticMethod(clmCls, "getInstance");
        if (m != null) {
            Diag.record("clocklink", "singleton=getInstance");
        }
        return m;
    }

    private static Object getFieldValue(Object o, String name) {
        try {
            return Xp.getObjectField(o, name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void trySetField(Object o, String name, Object value) {
        try {
            Xp.setObjectField(o, name, value);
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasMethod(Class<?> c, String name, Class<?>... params) {
        try {
            c.getMethod(name, params);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
