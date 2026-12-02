package dev.ohealth.bridge;

import android.content.Context;

import java.lang.reflect.Method;

import dev.ohealth.bridge.alarm.AlarmBridge;
import dev.ohealth.bridge.util.Diag;

/**
 * Target app version resolver (v2.20).
 *
 * GEN_OLD: 6.7.x - 6.9.x  — key class names remain readable
 *   (DoNotDisturbManager / DoNotDisturbRepository$Companion / AlarmDataController /
 *    ClockLinkManager / DNDMsgProcessor / SystemUtils / MessageEventBuild / DMHeytap ...)
 * GEN_NEW: 6.10.x+        — R8 obfuscated names, preserving package layout / singleton fields / protocol classes
 *   Observed 6.10.15 mapping:
 *     com.heytap.device.sleep.DoNotDisturbManager               -> com.heytap.device.sleep.d
 *     com.heytap.device.sleep.DoNotDisturbRepository$Companion  -> com.heytap.device.sleep.e
 *     com.heytap.device.data.sporthealth.receive.DNDMsgProcessor-> com.heytap.device.data.sporthealth.receive.q
 *     com.heytap.wearable.watch.clock.manager.AlarmDataController-> com.heytap.wearable.watch.clock.manager.d
 *     com.heytap.wearable.watch.clock.manager.ClockLinkManager  -> com.heytap.wearable.watch.clock.manager.f
 *     com.heytap.health.base.app.SystemUtils                    -> com.heytap.health.base.app.v
 *     com.heytap.health.devicemanager.client.DMHeytap           -> ys.n
 *     com.heytap.health.base.base.GlobalApplicationHolder       -> com.heytap.health.base.base.m
 * GEN_611: 6.11.10, separate resolution for transport and app context anchors.
 * Strategy: look up old method names first, falling back to observed obfuscated names;
 * try both old and new class candidates so all target app generations work.
 */
public final class Targets {

    public static final int GEN_OLD = 0;
    public static final int GEN_NEW = 1;
    public static final int GEN_611 = 2;
    /** International OHealth 5.x (com.heytap.health.international): obfuscated under com.oplus.aiunit.vision.* */
    public static final int GEN_INT = 3;

    private static volatile int sGen = -1;

    private Targets() {
    }

    public static int gen() {
        int g = sGen;
        if (g >= 0) {
            return g;
        }
        synchronized (Targets.class) {
            if (sGen >= 0) {
                return sGen;
            }
            if (hasClass("com.oplus.aiunit.vision.ia3")
                    && hasClass("com.oplus.aiunit.vision.uz")) {
                sGen = GEN_INT;
            } else if (hasClass("com.heytap.device.sleep.DoNotDisturbManager")) {
                sGen = GEN_OLD;
            } else if (hasClass("com.heytap.device.sleep.c") && hasClass("ft.n")) {
                sGen = GEN_611;
            } else if (hasClass("com.heytap.device.sleep.d")
                    && hasClass("com.heytap.device.sleep.e")) {
                sGen = GEN_NEW;
            } else {
                sGen = GEN_OLD;
            }
            return sGen;
        }
    }

    public static boolean isNewGen() {
        return gen() == GEN_NEW || gen() == GEN_611;
    }

    private static boolean hasClass(String name) {
        try {
            Xp.findClass(name);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Class<?> pick(String oldName, String newName) throws ClassNotFoundException {
        try {
            return Xp.findClass(oldName);
        } catch (Throwable ignoredOld) {
            return Xp.findClass(newName);
        }
    }

    /* ================= Alarm ================= */

    /** AlarmDataController or its obfuscated equivalent (…clock.manager.d / int'l com.oplus.aiunit.vision.uz) */
    public static Class<?> alarmControllerClass() throws ClassNotFoundException {
        if (gen() == GEN_INT) {
            return Xp.findClass("com.oplus.aiunit.vision.uz");
        }
        return pick("com.heytap.wearable.watch.clock.manager.AlarmDataController",
                "com.heytap.wearable.watch.clock.manager.d");
    }

    /** ClockLinkManager or its obfuscated equivalent (…clock.manager.f / int'l com.oplus.aiunit.vision.ia3) */
    public static Class<?> clockLinkManagerClass() throws ClassNotFoundException {
        if (gen() == GEN_INT) {
            return Xp.findClass("com.oplus.aiunit.vision.ia3");
        }
        return pick("com.heytap.wearable.watch.clock.manager.ClockLinkManager",
                "com.heytap.wearable.watch.clock.manager.f");
    }

    /** Watch alarm command entry point (same class name across versions, different first param type) */
    public static Class<?> clockSyncHandlerClass() throws ClassNotFoundException {
        return Xp.findClass("com.heytap.wearable.watch.export.ClockSyncHandler");
    }

    /**
     * ClockSyncHandler in 6.10.15 and 6.11.10 dispatches watch dismiss/snooze by command ID.
     * Skip the app's original handling only when forwarded to the phone clock successfully.
     */
    public static boolean dispatchWatchAlarmCommand(Object evt) {
        if (evt == null || !Integer.valueOf(10).equals(Xp.callMethod(evt, "getServiceId"))) {
            return false;
        }
        Object command = Xp.callMethod(evt, "getCommandId");
        if (!(command instanceof Integer)) {
            return false;
        }
        int commandId = (Integer) command;
        switch (commandId) {
            case 9:
            case 24:
                Diag.record("watch_alarm_cmd", "cmd=" + commandId + " dismiss");
                return AlarmBridge.dismissCurrent();
            case 10:
            case 25:
                Diag.record("watch_alarm_cmd", "cmd=" + commandId + " snooze");
                return AlarmBridge.snoozeCurrent();
            default:
                return false;
        }
    }

    /* ================= DM Transport Layer ================= */

    /** DMHeytap (old) / ys.n (new) / lo4 (int'l) — static fields managerApi / devicePrimary */
    public static Class<?> dmHolderClass() throws ClassNotFoundException {
        if (gen() == GEN_INT) {
            return Xp.findClass("com.oplus.aiunit.vision.lo4");
        }
        if (gen() == GEN_611) {
            return Xp.findClass("ft.n");
        }
        return pick("com.heytap.health.devicemanager.client.DMHeytap", "ys.n");
    }

    public static Object managerApi() {
        try {
            Class<?> cls = dmHolderClass();
            if (gen() == GEN_INT) {
                Object api = Xp.getStaticObjectField(cls, "b");
                if (api != null) {
                    return api;
                }
            }
            return Xp.getStaticObjectField(cls, "managerApi");
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isCurrentConnected() {
        try {
            Object api = managerApi();
            if (api == null) {
                return false;
            }
            Object r = Xp.callMethod(api, "isCurrentConnected");
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Primary device message channel:
     * Old: DMHeytap.devicePrimary.messageApi (DMClientPrimary)
     * Int'l: lo4.e.b
     * New: ys.n.devicePrimary.b (dt.h, d(MessageEvent)Z)
     */
    public static Object primaryMessageApi() {
        try {
            Class<?> cls = dmHolderClass();
            if (gen() == GEN_INT) {
                Object dp = Xp.getStaticObjectField(cls, "e");
                return dp == null ? null : Xp.getObjectField(dp, "b");
            }
            Object dp = Xp.getStaticObjectField(cls, "devicePrimary");
            if (dp == null) {
                return null;
            }
            Object api = Xp.getObjectField(dp, "messageApi");
            if (api != null) {
                return api;
            }
            return Xp.getObjectField(dp, "b");
        } catch (Throwable t) {
            return null;
        }
    }

    /** sendMessage(MessageEvent): old by name, new by finding single (MessageEvent) method */
    public static boolean sendMessageToWatch(Object evt) {
        try {
            Object api = primaryMessageApi();
            if (api == null || evt == null) {
                return false;
            }
            Class<?> evtCls = evt.getClass();
            if (gen() == GEN_INT) {
                Object r = Xp.findMethodExact(api.getClass(), "b", evtCls).invoke(api, evt);
                return !(r instanceof Boolean) || (Boolean) r;
            }
            if (gen() == GEN_611) {
                return Boolean.TRUE.equals(Xp.findMethodExact(api.getClass(), "d", evtCls)
                        .invoke(api, evt));
            }
            try {
                Method m = api.getClass().getMethod("sendMessage", evtCls);
                Object r = m.invoke(api, evt);
                return !(r instanceof Boolean) || (Boolean) r;
            } catch (Throwable ignoredName) {
                for (Method m : api.getClass().getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length == 1 && p[0].isAssignableFrom(evtCls)) {
                        m.setAccessible(true);
                        Object r = m.invoke(api, evt);
                        return !(r instanceof Boolean) || (Boolean) r;
                    }
                }
            }
            return false;
        } catch (Throwable t) {
            Xp.log("OHealthBridge", "sendMessageToWatch failed", t);
            return false;
        }
    }

    /* ================= Misc ================= */

    /** SystemUtils (old com.heytap.health.base.app.SystemUtils / new …base.app.v / int'l …aiunit.vision.xim) */
    public static Class<?> systemUtilsClass() throws ClassNotFoundException {
        if (gen() == GEN_INT) {
            return Xp.findClass("com.oplus.aiunit.vision.xim");
        }
        return pick("com.heytap.health.base.app.SystemUtils", "com.heytap.health.base.app.v");
    }

    /** Global App Context: old GlobalApplicationHolder.getAppContext() / new base.base.m.a() static */
    public static Context appContext() {
        if (gen() == GEN_INT) {
            try {
                // jf8.a() = OHealth global Context holder
                Object c = Xp.callStaticMethod(Xp.findClass("com.oplus.aiunit.unit.jf8"), "a");
                if (c instanceof Context) {
                    return (Context) c;
                }
            } catch (Throwable ignoredInt) {
            }
        }
        try {
            Class<?> holder = Xp.findClass("com.heytap.health.base.base.GlobalApplicationHolder");
            Object c = Xp.callStaticMethod(holder, "getAppContext");
            if (c instanceof Context) {
                return (Context) c;
            }
        } catch (Throwable ignoredOld) {
        }
        try {
            Class<?> m = Xp.findClass(gen() == GEN_611
                    ? "com.badlogic.gdx.scenes.scene2d.ui.s" : "com.heytap.health.base.base.m");
            Object c = Xp.getStaticObjectField(m, "a");
            if (!(c instanceof Context) && gen() != GEN_611) {
                c = Xp.callStaticMethod(m, "a");
            }
            if (c instanceof Context) {
                return (Context) c;
            }
        } catch (Throwable ignoredNew) {
        }
        return null;
    }
}

