package dev.ohealth.bridge;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

import dev.ohealth.bridge.alarm.AlarmBridge;
import dev.ohealth.bridge.alarm.ClockSide;
import dev.ohealth.bridge.clock.ClockLink;
import dev.ohealth.bridge.util.Diag;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

/**
 * OHealthBridge entry point (libxposed API 101/102).
 */
public class HookEntry extends XposedModule {

    public static final String TARGET_PKG = "com.heytap.health.international";
    public static final String MODULE_VERSION = "2.43";
    private static final String TAG = "OHealthBridge";
    private static boolean sNotified = false;
    private static boolean sInstalled = false;
    private static volatile String sProcessName;

    /** Always-true after hook */
    private static final Xp.MethodHook TRUE_HOOK = new Xp.MethodHook() {
        @Override
        protected Object after(XposedInterface.Chain chain, Object result) {
            return Boolean.TRUE;
        }
    };

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Xp.init(this, null);
        sProcessName = param.getProcessName();
        Xp.log(TAG, "onModuleLoaded process=" + sProcessName
                + " framework=" + getFrameworkName() + " api=" + getApiVersion());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        installAll(param.getPackageName(), param.getClassLoader(), "ready");
    }

    /** Support both lifecycle callbacks: some frameworks only invoke onPackageLoaded */
    @Override
    public void onPackageLoaded(io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam param) {
        installAll(param.getPackageName(), param.getDefaultClassLoader(), "loaded");
    }

    private void installAll(String pkg, ClassLoader cl, String phase) {
        try {
            if (ClockSide.SAMSUNG_CLOCK.equals(pkg)) {
                synchronized (HookEntry.class) {
                    if (sInstalled) {
                        return;
                    }
                    sInstalled = true;
                }
                Xp.setAppClassLoader(cl);
                Xp.hookMethod(Application.class, "attachBaseContext",
                        new Class<?>[]{Context.class}, new Xp.MethodHook() {
                            @Override
                            protected Object after(XposedInterface.Chain chain, Object result) {
                                try {
                                    Context c = (Context) chain.getArg(0);
                                    Context target = c == null ? null : c.getApplicationContext();
                                    ClockSide.install(target != null ? target : c);
                                } catch (Throwable t) {
                                    Xp.log(TAG, "clock side install failed", t);
                                }
                                return null;
                            }
                        });
                return;
            }
            if (!TARGET_PKG.equals(pkg)) {
                return;
            }
            Xp.setAppClassLoader(cl);
            Config.reload();
            Diag.record("module_version", MODULE_VERSION);
            Diag.record("target_gen", Targets.gen() == Targets.GEN_INT ? "INT(5.x)"
                    : (Targets.isNewGen() ? "NEW(6.10+)" : "OLD(6.7-6.9)"));
            Diag.record("package_loaded", pkg + " phase=" + phase
                    + " @" + System.currentTimeMillis());

            if (!Config.get().enabled) {
                Diag.record("module_state", "disabled_by_config");
                return;
            }
            BrandGate gate = BrandGate.fromConfig();
            if (!gate.enabledHere()) {
                Xp.log(TAG, "device is OPPO-family (native support), module idle.");
                Diag.record("module_state", "idle_oplus_family");
                return;
            }

            synchronized (HookEntry.class) {
                if (sInstalled) {
                    return;
                }
                sInstalled = true;
            }

            hookAppAnchor();
            installUiGateHooks();
            if (Config.get().alarmSync) installAlarmHooks();
            installInitHooks();
            Diag.record("module_state", "installed_all_hooks");
        } catch (Throwable t) {
            Xp.log(TAG, "installAll failed in phase " + phase, t);
            Diag.record("module_state", "installAll FAILED: " + t);
        }
    }

    /* ---------------- Target App Context Anchor + Injection Notification ---------------- */

    private void hookAppAnchor() {
        boolean ok = Xp.hookMethod(Application.class, "attachBaseContext",
                new Class<?>[]{Context.class}, new Xp.MethodHook() {
                    @Override
                    protected Object after(XposedInterface.Chain chain, Object result) {
                        try {
                            Context c = (Context) chain.getArg(0);
                            Object thiz = chain.getThisObject();
                            Context app = thiz instanceof Context ? (Context) thiz
                                    : (c != null && c.getApplicationContext() != null
                                        ? c.getApplicationContext() : c);
                            if (app != null) {
                                Diag.setTargetContext(app);
                                notifyInjected(app);
                            }
                        } catch (Throwable t) {
                            Xp.log(TAG, "anchor diag failed", t);
                        }
                        return null;
                    }
                });
        boolean okCreate = Xp.hookMethod(Application.class, "onCreate", new Class<?>[0],
                new Xp.MethodHook() {
                    @Override
                    protected Object after(XposedInterface.Chain chain, Object result) {
                        try {
                            if (!Diag.hasTargetContext() && chain.getThisObject() instanceof Context) {
                                Diag.setTargetContext((Context) chain.getThisObject());
                            }
                        } catch (Throwable t) {
                            Xp.log(TAG, "anchor onCreate failed", t);
                        }
                        return result;
                    }
                });
        Diag.record("hook_anchor", (ok && okCreate) ? "installed"
                : "PARTIAL(" + ok + "," + okCreate + ")");
    }

    private void notifyInjected(Context c) {
        if (sNotified || c == null) {
            return;
        }
        sNotified = true;
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            String ch = "ohealth_bridge";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(ch, "OHealth Alarm Bridge",
                        NotificationManager.IMPORTANCE_LOW));
                Notification n = new Notification.Builder(c, ch)
                        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                        .setContentTitle("OHealth Alarm Bridge")
                        .setContentText("Alarm sync active")
                        .setAutoCancel(true)
                        .build();
                nm.notify(1001, n);
            }
        } catch (Throwable t) {
            Xp.log(TAG, "notifyInjected failed", t);
        }
    }

    /* ---------------- UI Entry / Handshake Spoof Gate ---------------- */

    /** Stack whitelist check: use contains for readable class names, exact match for obfuscated names */
    private static boolean stackHit(String[] containsList, String[] exactList) {
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (StackTraceElement e : st) {
            String cn = e.getClassName();
            for (String w : containsList) {
                if (cn.contains(w)) {
                    return true;
                }
            }
            for (String w : exactList) {
                if (cn.equals(w)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Direct caller class name of the hooked method (belonging to hookedCls) */
    private static String directCallerOf(String hookedCls) {
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (int i = 0; i < st.length - 1; i++) {
            if (st[i].getClassName().equals(hookedCls)) {
                return st[i + 1].getClassName();
            }
        }
        return "";
    }

    private static final String[] LINKAGE_STACK_CONTAINS = {
            "MoreSettingItemAbility",
            "MessageEventBuild",
            "ClockMessageManager",
            "ClockOobeReceiver",
            "ClockLinkManager",
            "GlobalClockDataController",
            "InterConnSyncMainInitializer",
            "ClockSyncHandler",
            "InterAbility",
            // Alarm/clock/watch settings package prefixes (internal alarm settings flow)
            "com.heytap.wearable.watch.clock",
            "com.heytap.health.settings.watch",
            "SleepSettingUtil",
            "DeviceSetCardItem",
            "device_settings",
            // v2.20 new flow
            "DoNotDisturbManager",
            "com.heytap.device.sleep",
            "sleep.disturb",
            "linkage.watch",
            "moresettings",
    };
    private static final String[] LINKAGE_STACK_EXACT = {
            "mt.c", // 6.10.15 DeviceInfoRequesterData packet builder
            "tt.c", // 6.11.10 DeviceInfoRequesterData packet builder
    };

    private static boolean isHandshakeCaller(String systemUtilsClass) {
        String expected = Targets.gen() == Targets.GEN_611 ? "tt.c" : "mt.c";
        return expected.equals(directCallerOf(systemUtilsClass));
    }

    private void installUiGateHooks() {
        if (Targets.gen() == Targets.GEN_INT) {
            if (!Config.get().alarmSync) {
                return;
            }
            // Int'l 5.1.x: UI & protocol callers are obfuscated under com.oplus.aiunit.vision.*;
            // gates are nf8.b/c(Context), xim.y() (isLinkageRom), and xim.o() (ROM version)
            try {
                Class<?> nf8 = Xp.findClass("com.oplus.aiunit.vision.nf8");
                Class<?> ctx = Xp.findClass("android.content.Context");
                boolean ok1 = Xp.hookMethod(nf8, "b", new Class<?>[]{ctx}, TRUE_HOOK);
                boolean ok2 = Xp.hookMethod(nf8, "c", new Class<?>[]{ctx}, TRUE_HOOK);
                Diag.record("hook_ui_clock", (ok1 && ok2) ? "installed(int nf8.b/c)"
                        : "PARTIAL(" + ok1 + ok2 + ")");
            } catch (Throwable t) {
                Diag.record("hook_ui_clock", "FAILED(int): " + t);
            }
            try {
                Class<?> su = Targets.systemUtilsClass();
                boolean ok1 = Xp.hookMethod(su, "y", new Class<?>[0], TRUE_HOOK);
                boolean ok2 = Xp.hookMethod(su, "o", new Class<?>[0], new Xp.MethodHook() {
                    @Override
                    protected Object after(XposedInterface.Chain chain, Object result) {
                        int v = result instanceof Integer ? (Integer) result : 0;
                        return v < 17 ? Integer.valueOf(17) : result;
                    }
                });
                Diag.record("hook_coloros_ver", (ok1 && ok2) ? "installed(int xim.y/o)"
                        : "PARTIAL(" + ok1 + ok2 + ")");
            } catch (Throwable t) {
                Diag.record("hook_coloros_ver", "FAILED(int): " + t);
            }
            return;
        }

        // Clock version gate (legacy versions only; newer alarm flows do not use it)
        try {
            Class<?> gcv = Xp.findClass("com.heytap.health.base.oplus.GlobalClockVersionUtils");
            Class<?> ctx = Xp.findClass("android.content.Context");
            boolean ok1 = Xp.hookMethod(gcv, "isClockInstalled", new Class<?>[]{ctx},
                    new Xp.MethodHook() {
                        @Override
                        protected Object after(XposedInterface.Chain chain, Object result) {
                            return Boolean.TRUE;
                        }
                    });
            boolean ok2 = Xp.hookMethod(gcv, "isClockVersion7_2", new Class<?>[]{ctx},
                    new Xp.MethodHook() {
                        @Override
                        protected Object after(XposedInterface.Chain chain, Object result) {
                            return Boolean.TRUE;
                        }
                    });
            Diag.record("hook_ui_clock", (ok1 && ok2) ? "installed" : "FAILED(" + ok1 + "," + ok2 + ")");
        } catch (Throwable t) {
            Diag.record("hook_ui_clock", "N/A(new gen): " + t.getClass().getSimpleName());
        }

        // 3. ColorOS version spoof: legacy MessageEventBuild.getColorOsVersion()I,
        //    new base.app.v.g()I (getRomVersionCode) — allowed only within linkage stack / mt.c scope
        try {
            Class<?> meb = Xp.findClass("com.heytap.health.devicemanager.pbbuild.MessageEventBuild");
            boolean ok = Xp.hookMethod(meb, "getColorOsVersion", new Class<?>[0],
                    new Xp.MethodHook() {
                        @Override
                        protected Object after(XposedInterface.Chain chain, Object result) {
                            int v = result instanceof Integer ? (Integer) result : 0;
                            return v < 17 ? Integer.valueOf(17) : result;
                        }
                    });
            Diag.record("hook_coloros_ver", ok ? "installed" : "FAILED");
        } catch (Throwable tOld) {
            try {
                final String suName = Targets.systemUtilsClass().getName();
                boolean ok = Xp.hookMethod(Targets.systemUtilsClass(), "g", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object after(XposedInterface.Chain chain, Object result) {
                                int v = result instanceof Integer ? (Integer) result : 0;
                                if (v >= 17) {
                                    return result;
                                }
                                if (stackHit(LINKAGE_STACK_CONTAINS, LINKAGE_STACK_EXACT)
                                        || isHandshakeCaller(suName)) {
                                    return Integer.valueOf(17);
                                }
                                return result;
                            }
                        });
                Diag.record("hook_coloros_ver", ok ? "installed(new v.g)" : "FAILED(new)");
            } catch (Throwable tNew) {
                Diag.record("hook_coloros_ver", "FAILED: " + tNew);
            }
        }

        // 4. Linkage ROM gate: legacy SystemUtils.isLinkageRom (stack whitelist) /
        //    new base.app.v.o() (ColorOS>=17, shared by interconnection.V, same stack whitelist) +
        //    base.app.v.r() (Oplus-family check, allowed only during mt.c packet build to avoid breaking updates/push)
        try {
            Class<?> su = Targets.systemUtilsClass();
            String name = Targets.isNewGen() ? "isLinkageRom" : "isLinkageRom";
            boolean ok;
            if (!Targets.isNewGen() && Targets.gen() != Targets.GEN_INT) {
                ok = Xp.hookMethod(su, name, new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object after(XposedInterface.Chain chain, Object result) {
                                if (Boolean.TRUE.equals(result)) {
                                    return result;
                                }
                                return stackHit(LINKAGE_STACK_CONTAINS, LINKAGE_STACK_EXACT)
                                        ? Boolean.TRUE : result;
                            }
                        });
                Diag.record("hook_linkage_rom", ok ? "installed" : "FAILED");
            } else {
                final String suName = su.getName();
                boolean okO = Xp.hookMethod(su, "o", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object after(XposedInterface.Chain chain, Object result) {
                                if (Boolean.TRUE.equals(result)) {
                                    return result;
                                }
                                if (stackHit(LINKAGE_STACK_CONTAINS, LINKAGE_STACK_EXACT)
                                        || isHandshakeCaller(suName)) {
                                    return Boolean.TRUE;
                                }
                                return result;
                            }
                        });
                boolean okR = Xp.hookMethod(su, "r", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object after(XposedInterface.Chain chain, Object result) {
                                if (Boolean.TRUE.equals(result)) {
                                    return result;
                                }
                                return isHandshakeCaller(suName)
                                        ? Boolean.TRUE : result;
                            }
                        });
                Diag.record("hook_linkage_rom", (okO && okR) ? "installed(new v.o+v.r)"
                        : "PARTIAL(new " + okO + okR + ")");
                ok = okO && okR;
            }
            if (!ok && !Targets.isNewGen()) {
                Diag.record("hook_linkage_rom", "FAILED");
            }
        } catch (Throwable t) {
            Diag.record("hook_linkage_rom", "FAILED: " + t);
        }
    }

    /* ---------------- Alarm Sync ---------------- */

    private void installAlarmHooks() {
        if (Targets.gen() == Targets.GEN_INT) {
            // Int'l 5.1.x: watch commands are forwarded by ClockLinkManager(ia3).m() to
            // obfuscated AlarmDataController(uz).f()/g(); hook both directly
            try {
                Class<?> ctrl = Targets.alarmControllerClass();
                boolean ok1 = Xp.hookMethod(ctrl, "f", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object before(XposedInterface.Chain chain) {
                                return AlarmBridge.dismissCurrent() ? null : Xp.MethodHook.PROCEED;
                            }
                        });
                boolean ok2 = Xp.hookMethod(ctrl, "g", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object before(XposedInterface.Chain chain) {
                                return AlarmBridge.snoozeCurrent() ? null : Xp.MethodHook.PROCEED;
                            }
                        });
                Diag.record("hook_alarm_ctrl", (ok1 && ok2) ? "installed(int f/g)"
                        : "PARTIAL(" + ok1 + ok2 + ")");
            } catch (Throwable t) {
                Diag.record("hook_alarm_ctrl", "FAILED: " + t);
            }
        } else if (!Targets.isNewGen()) {
            // Legacy (6.7-6.9): watch->phone dismiss/snooze entry points are in AlarmDataController
            try {
                Class<?> ctrl = Targets.alarmControllerClass();
                boolean ok1 = Xp.hookMethod(ctrl, "closePhoneAlarm", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object before(XposedInterface.Chain chain) {
                                return AlarmBridge.dismissCurrent() ? null : Xp.MethodHook.PROCEED;
                            }
                        });
                boolean ok2 = Xp.hookMethod(ctrl, "delayPhoneAlarm", new Class<?>[0],
                        new Xp.MethodHook() {
                            @Override
                            protected Object before(XposedInterface.Chain chain) {
                                return AlarmBridge.snoozeCurrent() ? null : Xp.MethodHook.PROCEED;
                            }
                        });
                Xp.log(TAG, "Alarm controller hooks installed");
                Diag.record("hook_alarm_ctrl", (ok1 && ok2) ? "installed" : "PARTIAL(" + ok1 + ok2 + ")");
            } catch (Throwable t) {
                Xp.log(TAG, "Alarm controller hooks FAILED", t);
                Diag.record("hook_alarm_ctrl", "FAILED: " + t);
            }
        } else {
            // Modern (6.10+): command handling inlined into ClockSyncHandler.onMessageReceived
            // (svc=10, cmd=9/24 dismiss, 10/25 snooze; original relies on OPPO Clock AIDL)
            try {
                Class<?> handler = Targets.clockSyncHandlerClass();
                int n = Xp.hookAllMethods(handler, "onMessageReceived", new Xp.MethodHook() {
                    @Override
                    protected Object before(XposedInterface.Chain chain) {
                        try {
                            java.util.List<Object> args = chain.getArgs();
                            Object evt = args.isEmpty() ? null : args.get(args.size() - 1);
                            if (Targets.dispatchWatchAlarmCommand(evt)) {
                                return null; // Handled; skip original AIDL logic
                            }
                        } catch (Throwable t) {
                            Diag.record("hook_alarm_ctrl", "dispatch FAILED: " + t);
                        }
                        return Xp.MethodHook.PROCEED;
                    }
                });
                Xp.log(TAG, "ClockSyncHandler hooks installed x" + n);
                Diag.record("hook_alarm_ctrl", n > 0 ? "installed(clocksynchandler x" + n + ")"
                        : "FAILED");
            } catch (Throwable t) {
                Xp.log(TAG, "ClockSyncHandler hooks FAILED", t);
                Diag.record("hook_alarm_ctrl", "FAILED: " + t);
            }
        }

        // Phone->watch: ringing notification listener (same class/signature across generations)
        try {
            Class<?> svc = Xp.findClass(
                    "com.heytap.health.watch.commonnotification.HeytapNotificationListenerService");
            int n1 = Xp.hookAllMethods(svc, "onNotificationPosted", new Xp.MethodHook() {
                @Override
                protected Object after(XposedInterface.Chain chain, Object result) {
                    Object sbn = chain.getArgs().isEmpty() ? null : chain.getArg(0);
                    Object thiz = chain.getThisObject();
                    if (sbn != null && thiz instanceof Context) {
                        AlarmBridge.onNotificationPosted((Context) thiz, sbn);
                    }
                    return null;
                }
            });
            int n2 = Xp.hookAllMethods(svc, "onNotificationRemoved", new Xp.MethodHook() {
                @Override
                protected Object after(XposedInterface.Chain chain, Object result) {
                    Object sbn = chain.getArgs().isEmpty() ? null : chain.getArg(0);
                    if (sbn != null) {
                        AlarmBridge.onNotificationRemoved(sbn);
                    }
                    return null;
                }
            });
            Xp.log(TAG, "NotificationListener hooks installed x" + n1 + "/" + n2);
            Diag.record("hook_ntl", (n1 > 0 && n2 > 0) ? "installed" : "PARTIAL(" + n1 + "," + n2 + ")");
        } catch (Throwable t) {
            Xp.log(TAG, "NotificationListener hooks FAILED", t);
            Diag.record("hook_ntl", "FAILED: " + t);
        }
    }

    /* ---------------- Initialization Fallback ---------------- */

    private void installInitHooks() {
        try {
            Class<?> main = Xp.findClass("com.heytap.health.main.MainActivity");
            Xp.hookMethod(main, "onResume", new Class<?>[0], new Xp.MethodHook() {
                private boolean done = false;

                @Override
                protected Object after(XposedInterface.Chain chain, Object result) {
                    if (done) {
                        return result;
                    }
                    done = true;
                    Diag.record("module_active", "onResume@" + System.currentTimeMillis());
                    try {
                        ClockLink.warmUp();
                    } catch (Throwable t) {
                        Xp.log(TAG, "ClockLink warmUp failed", t);
                    }
                    return result;
                }
            });
            Xp.log(TAG, "init hooks installed");
            Diag.record("hook_init", "installed");
        } catch (Throwable t) {
            Xp.log(TAG, "MainActivity hook FAILED (non-fatal)", t);
            Diag.record("hook_init", "FAILED: " + t);
        }
    }
}
