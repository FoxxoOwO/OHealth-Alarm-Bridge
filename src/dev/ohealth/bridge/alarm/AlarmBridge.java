package dev.ohealth.bridge.alarm;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.app.Notification;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import java.lang.reflect.Method;
import java.util.Locale;

import dev.ohealth.bridge.Config;
import dev.ohealth.bridge.Xp;
import dev.ohealth.bridge.clock.ClockLink;
import dev.ohealth.bridge.util.Diag;

/**
 * Alarm synchronization bridge:
 *
 * Phone -> Watch: When the clock app rings, it posts a category=alarm notification;
 *                 this extracts title/time/PendingIntent into PlatformClockInfo and calls
 *                 AlarmDataController.alarmClockRing() so the watch rings in sync.
 * Watch -> Phone: Dismiss/snooze invokes the notification's button PendingIntent directly,
 *                 or delegates via ClockSide broadcast / DISMISS_ALARM / SNOOZE_ALARM fallback.
 * Phone dismiss/snooze (not watch-initiated) -> onNotificationRemoved / update -> stops watch alert.
 */
public final class AlarmBridge {

    private static final String TAG = "OHealthBridge.Alarm";
    private static final String ACTION_DISMISS = "android.intent.action.DISMISS_ALARM";
    private static final String ACTION_SNOOZE = "android.intent.action.SNOOZE_ALARM";

    /** 0=phone-initiated, 1=watch dismiss, 2=watch snooze (loop prevention) */
    private static int sWatchAction = 0;
    private static Context sContext;
    private static String sNotificationKey;
    /** Key of the forwarded firing alarm notification (allows pre-alarm -> firing reuse of same key) */
    private static String sForwardedKey;
    private static String sClockPkg;
    private static long sAlarmId;
    private static PendingIntent sDismissIntent;
    private static PendingIntent sSnoozeIntent;
    /** Whether DISMISS/SNOOZE command was already sent to watch for this ring (dedups update+remove) */
    private static boolean sWatchCommandSent = false;

    private AlarmBridge() {
    }

    /* ================= Phone -> Watch: forward ringing alarm ================= */

    public static void onNotificationPosted(Context context, Object sbnObj) {
        synchronized (AlarmBridge.class) {
            try {
                StatusBarNotification sbn = (StatusBarNotification) sbnObj;
                Notification n = sbn.getNotification();
                String verdict = classify(sbn, n);
                String key = sbn.getKey();
                recordFingerprint(sbn, n, verdict);
                recordCandidateForDiag(sbn, n);

                // Same forwarded notification is no longer FIRING => dismissed or snoozed on phone.
                // Some ROMs update the notification to a dismissed/snoozed state instead of removing it.
                boolean sameAsFiring = TextUtils.equals(key, sForwardedKey);
                if (sameAsFiring || !verdict.startsWith("IGNORE")) {
                    Diag.record("phone_alarm_event", "POSTED verdict=" + verdict
                            + " key=" + key + " @" + System.currentTimeMillis());
                }
                if (sameAsFiring && !sWatchCommandSent) {
                    String endKind = phoneEndKind(sbn, n, verdict);
                    if (endKind != null) {
                        handlePhoneEnd(endKind, "UPDATED");
                        return;
                    }
                }
                if (!verdict.startsWith("FIRING")) {
                    return; // PRE_ALARM / IGNORE: log only, never forward as ringing
                }
                Notification.Action[] actions = n.actions;
                if (actions == null) {
                    actions = new Notification.Action[0]; // Samsung ringing notifications have no action buttons
                }
                Diag.record("last_alarm_candidate",
                        sbn.getPackageName() + " cat=" + n.category
                                + " actions=" + actions.length + " verdict=" + verdict
                                + " @" + System.currentTimeMillis());
                PendingIntent dismissPi = null;
                PendingIntent snoozePi = null;
                for (Notification.Action action : actions) {
                    String title = String.valueOf(action.title).toLowerCase(Locale.ROOT);
                    // Multi-language notification action button matchers (Chinese + English)
                    if (title.contains("贪睡") || title.contains("稍后")
                            || title.contains("推迟") || title.contains("延迟") || title.contains("snooze")) {
                        snoozePi = action.actionIntent;
                    } else if (title.contains("关闭") || title.contains("停止")
                            || title.contains("dismiss") || title.contains("stop")) {
                        dismissPi = action.actionIntent;
                    }
                }
                if (dismissPi == null && actions.length > 0) {
                    PendingIntent first = actions[0].actionIntent;
                    dismissPi = first != null && first.equals(snoozePi)
                            ? (actions.length > 1 ? actions[1].actionIntent : null) : first;
                }
                if (snoozePi == null && actions.length > 1
                        && !java.util.Objects.equals(dismissPi, actions[1].actionIntent)) {
                    snoozePi = actions[1].actionIntent;
                }
                if (dismissPi == null) {
                    // Actionless notifications (e.g. Samsung Clock): still forward; dismiss via ClockSide/fallback
                    Diag.record("forward_step", "no dismiss PendingIntent");
                }
                Context app = context.getApplicationContext();
                if (app != null) {
                    context = app;
                }
                sContext = context;
                dev.ohealth.bridge.util.Diag.setTargetContext(context);

                if (sameAsFiring) {
                    sDismissIntent = dismissPi;
                    sSnoozeIntent = snoozePi;
                    return; // Already forwarded for this ring (action update only)
                }
                sNotificationKey = key;
                sClockPkg = sbn.getPackageName();
                sDismissIntent = dismissPi;
                sSnoozeIntent = snoozePi;
                long alarmTime = resolveAlarmTime(sbn, n);
                boolean xiaomiClock = "xiaomi".equalsIgnoreCase(Build.MANUFACTURER)
                        && "com.android.deskclock".equals(sClockPkg);
                sAlarmId = xiaomiClock ? occurrenceId(key, alarmTime) : resolveAlarmId(sbn);
                sWatchAction = 0;
                sWatchCommandSent = false;

                Object controller = ClockLink.getAlarmController(sContext);
                if (controller == null) {
                    Xp.log(TAG, "AlarmDataController unavailable, skip");
                    dev.ohealth.bridge.util.Diag.record("forward_fail",
                            "controller=null @" + System.currentTimeMillis());
                    return;
                }
                dev.ohealth.bridge.util.Diag.record("forward_step", "controller ok");
                Object info = buildClockInfo(n, alarmTime, xiaomiClock ? 10 : 60);
                Xp.findMethodExact(controller.getClass(), "alarmClockRing", info.getClass())
                        .invoke(controller, info);
                Xp.log(TAG, "submitted ringing alarm to watch: " + key
                        + " id=" + sAlarmId + " when=" + alarmTime);
                sForwardedKey = key;
                Diag.record("alarm_firing", "FIRING key=" + key + " @" + System.currentTimeMillis());
                dev.ohealth.bridge.util.Diag.record("last_forward", key + " @" + System.currentTimeMillis());
            } catch (Throwable t) {
                Xp.log(TAG, "unable to forward alarm to watch");
                Xp.log(TAG, "error", t);
                dev.ohealth.bridge.util.Diag.record("forward_fail",
                        String.valueOf(t) + " @" + System.currentTimeMillis());
            }
        }
    }

    /* ================= Phone alarm ended -> notify watch to stop ================= */

    public static void onNotificationRemoved(Object sbnObj) {
        synchronized (AlarmBridge.class) {
            try {
                StatusBarNotification sbn = (StatusBarNotification) sbnObj;
                String key = sbn == null ? "null" : sbn.getKey();
                boolean isFiring = sbn != null
                        && TextUtils.equals(sbn.getPackageName(), sClockPkg)
                        && (TextUtils.equals(key, sForwardedKey)
                            || TextUtils.equals(key, sNotificationKey));
                if (isFiring) {
                    Diag.record("phone_alarm_event", "REMOVED key=" + key
                            + " isFiring=" + isFiring + " watchAction=" + sWatchAction
                            + " @" + System.currentTimeMillis());
                    if (sWatchAction == 0 && !sWatchCommandSent) {
                        handlePhoneEnd("DISMISS", "REMOVED");
                    }
                    clearAlarm();
                }
            } catch (Throwable t) {
                Xp.log(TAG, "unable to stop watch alarm");
                Xp.log(TAG, "error", t);
                Diag.record("forward_fail", String.valueOf(t) + " @" + System.currentTimeMillis());
            }
        }
    }

    /** Phone alarm end kind: SNOOZE / DISMISS / null (still firing) */
    private static String phoneEndKind(StatusBarNotification sbn, Notification n, String verdict) {
        long now = System.currentTimeMillis();
        if (n.when > now + FUTURE_TOLERANCE_MS) {
            return "SNOOZE";
        }
        if (verdict.startsWith("FIRING")) {
            return null;
        }
        String text = notificationText(n);
        // Multi-language snooze text matchers (Chinese + English)
        boolean snoozeWord = text != null && (text.contains("贪睡") || text.contains("稍后")
                || text.toLowerCase(Locale.ROOT).contains("snooz"));
        return snoozeWord ? "SNOOZE" : "DISMISS";
    }

    /** Phone dismiss/snooze -> command to watch */
    private static void handlePhoneEnd(String kind, String via) {
        if (sWatchAction != 0) {
            Diag.record("phone_dismiss_detected", "ignored watch-origin=" + sWatchAction
                    + " @" + System.currentTimeMillis());
            clearAlarm();
            return;
        }
        Diag.record("phone_dismiss_detected", kind + " via=" + via + " key=" + sForwardedKey
                + " @" + System.currentTimeMillis());
        Diag.record("forward_dismiss_to_watch", kind + " id=" + sAlarmId
                + " @" + System.currentTimeMillis());
        sendWatchCommand(kind);
        // Reset session: a snoozed alarm often reuses the same notification key when it rings again
        clearAlarm();
    }

    /**
     * Observed AlarmDataController methods (6.9.37):
     *   dismissClock(J)V -> ClockAbility.getCloseCmId() -> sendAlarmCommand(7/22)
     *   snoozeClock(J)V  -> ClockAbility.getDelayCmId() -> sendAlarmCommand(8/23)
     *   sendAlarmCommand(I)V -> MessageEvent(10, cmdId, AlarmCommand) -> DMMessageApi
     * Invoke via exact reflection so exceptions are surfaced in diagnostics.
     */
    private static void sendWatchCommand(String kind) {
        String method = "SNOOZE".equals(kind) ? "snoozeClock" : "dismissClock";
        String connected = String.valueOf(isCurrentConnected());
        Diag.record("watch_command_method", method + "(J)V args=id:" + sAlarmId
                + " connected=" + connected);
        Object controller = ClockLink.getAlarmController(sContext);
        if (controller == null) {
            Diag.record("watch_command_result", "FAILED controller=null @" + System.currentTimeMillis());
            return;
        }
        try {
            Method m = Xp.findMethodExact(controller.getClass(), method, long.class);
            m.invoke(controller, Long.valueOf(sAlarmId));
            sWatchCommandSent = true;
            Xp.log(TAG, "forwarded phone " + kind + " to watch");
            Diag.record("watch_command_result", "ok method=" + method
                    + " @" + System.currentTimeMillis());
            Diag.record("last_dismiss_notify", "@" + System.currentTimeMillis());
        } catch (Throwable t) {
            Diag.record("watch_command_result", method + " FAILED: " + t
                    + " @" + System.currentTimeMillis());
            Xp.log(TAG, method + " failed, fallback sendAlarmCommand", t);
            sendAlarmCommandFallback(kind);
        }
    }

    /** dismissClock relies on device capability lookup and may throw; fall back directly to command IDs */
    private static void sendAlarmCommandFallback(String kind) {
        int cmd = -1;
        try {
            Object mgrApi = dev.ohealth.bridge.Targets.managerApi();
            Object mac = Xp.callMethod(mgrApi, "getCurrentConnectId");
            Object ability = Xp.callStaticMethod(
                    Xp.findClass("com.heytap.health.deviceability.ClockAbilityTool"),
                    "buildByMac", mac);
            Object v = Xp.callMethod(ability,
                    "SNOOZE".equals(kind) ? "getDelayCmId" : "getCloseCmId");
            if (v instanceof Integer) {
                cmd = (Integer) v;
            }
        } catch (Throwable ignored) {
            // 6.10+ has no ClockAbilityTool; use default command IDs (legacy 7/8, modern 22/23)
        }
        if (cmd < 0) {
            cmd = "SNOOZE".equals(kind) ? 23 : 22; // Default ClockAbility command IDs
        }
        try {
            Object controller = ClockLink.getAlarmController(sContext);
            Method sm;
            try {
                sm = Xp.findMethodExact(controller.getClass(), "sendAlarmCommand", int.class);
            } catch (Throwable t610) {
                try {
                    // 6.10+ obfuscated name manager.d.b(I)
                    sm = Xp.findMethodExact(controller.getClass(), "b", int.class);
                } catch (Throwable tInt) {
                    // Int'l 5.1.x obfuscated name uz.k(I)
                    sm = Xp.findMethodExact(controller.getClass(), "k", int.class);
                }
            }
            sm.invoke(controller, Integer.valueOf(cmd));
            sWatchCommandSent = true;
            Diag.record("watch_command_result", "fallback sendAlarmCommand(" + cmd + ") ok"
                    + " @" + System.currentTimeMillis());
        } catch (Throwable t) {
            Diag.record("watch_command_result", "fallback FAILED: " + t);
            Xp.log(TAG, "sendAlarmCommand fallback failed", t);
        }
    }

    private static boolean isCurrentConnected() {
        return dev.ohealth.bridge.Targets.isCurrentConnected();
    }

    /* ================= Watch -> Phone: Dismiss / Snooze ================= */

    public static boolean dismissCurrent() {
        return applyWatchAction(false);
    }

    public static boolean snoozeCurrent() {
        return applyWatchAction(true);
    }

    private static synchronized boolean applyWatchAction(boolean snooze) {
        String what = snooze ? "snooze" : "dismiss";
        if (sNotificationKey == null || sClockPkg == null) {
            Diag.record("watch_alarm_result", what + " no active phone alarm");
            return false;
        }
        int previousAction = sWatchAction;
        sWatchAction = snooze ? 2 : 1;
        boolean applied = sendPendingIntent(snooze ? sSnoozeIntent : sDismissIntent, what);
        if (!applied && ClockSide.SAMSUNG_CLOCK.equals(sClockPkg) && sContext != null) {
            // Samsung ringing notifications have no buttons: hand off to receiver inside Clock process
            // so it emits signed broadcasts without hitting Android 10+ BAL background startActivity blocks
            try {
                Intent i = new Intent(ClockSide.ACTION_CONTROL);
                i.setPackage(ClockSide.SAMSUNG_CLOCK);
                i.putExtra(ClockSide.EXTRA_SNOOZE, snooze);
                if (Build.VERSION.SDK_INT >= 34) {
                    Bundle opts = android.app.BroadcastOptions.makeBasic()
                            .setShareIdentityEnabled(true)
                            .toBundle();
                    sContext.sendBroadcast(i, null, opts);
                } else {
                    PendingIntent token = PendingIntent.getBroadcast(
                            sContext, 0,
                            new Intent("dev.ohealth.bridge.TOKEN").setPackage(sContext.getPackageName()),
                            PendingIntent.FLAG_IMMUTABLE);
                    i.putExtra(ClockSide.EXTRA_TOKEN, token);
                    sContext.sendBroadcast(i);
                }
                applied = true;
            } catch (Throwable t) {
                Diag.record("watch_alarm_broadcast_fail", String.valueOf(t));
            }
        }
        if (!applied) {
            applied = startAlarmAction(snooze ? ACTION_SNOOZE : ACTION_DISMISS, what);
        }
        if (!applied) {
            sWatchAction = previousAction;
        }
        Diag.record("watch_alarm_result", what + (applied ? " dispatched" : " failed"));
        return applied;
    }

    /* ================= Internals ================= */

    /** Tolerance margin for "upcoming alarm" notifications: when > now + 2min is treated as upcoming */
    private static final long FUTURE_TOLERANCE_MS = 120000L;

    /**
     * Event classification: only FIRING notifications may invoke AlarmDataController.alarmClockRing().
     *
     * Xiaomi DeskClock posts an early "upcoming alarm" reminder with actions=1, ongoing=false,
     * when=future; actual ringing uses actions=2, ongoing=true, when~=now. Check when & ongoing.
     */
    private static String classify(StatusBarNotification sbn, Notification n) {
        if (sbn == null || n == null) {
            return "IGNORE(null)";
        }
        int actions = n.actions == null ? 0 : n.actions.length;
        if (!matchReason(sbn, n)) {
            return "IGNORE(no_match)";
        }
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return "IGNORE(group_summary)";
        }
        if (Build.VERSION.SDK_INT >= 26) {
            String ch = n.getChannelId();
            if (ch != null) {
                String chLower = ch.toLowerCase(Locale.ROOT);
                if (chLower.contains("snooz") || chLower.contains("upcoming") || chLower.contains("missed")) {
                    return "PRE_ALARM(channel=" + ch + ")";
                }
            }
        }
        if (actions == 0) {
            // Samsung One UI: ringing notifications have no action buttons, but category=alarm + ongoing + when~=now
            long t = System.currentTimeMillis();
            if (Config.get().clockPackages.contains(sbn.getPackageName())
                    && Notification.CATEGORY_ALARM.equals(n.category)
                    && sbn.isOngoing()
                    && n.when <= t + FUTURE_TOLERANCE_MS
                    && !looksLikeUpcoming(notificationText(n))) {
                return "FIRING(no_action_ongoing)";
            }
            return "IGNORE(no_actions)";
        }
        if (!Config.get().strictRinging) {
            return "FIRING(relaxed)";
        }
        long now = System.currentTimeMillis();
        if (n.when > now + FUTURE_TOLERANCE_MS) {
            return "PRE_ALARM(future_when=+" + (n.when - now) / 60000L + "min)";
        }
        boolean catAlarm = Notification.CATEGORY_ALARM.equals(n.category);
        boolean ongoing = sbn.isOngoing();
        if (!ongoing && !catAlarm) {
            return "PRE_ALARM(not_ongoing,cat=" + n.category + ",act=" + actions + ")";
        }
        String text = notificationText(n);
        if (looksLikeUpcoming(text)) {
            return "PRE_ALARM(text)";
        }
        if (ongoing || catAlarm || actions >= 2) {
            return "FIRING(ong=" + ongoing + ",cat=" + n.category + ",act=" + actions + ")";
        }
        return "PRE_ALARM(single_action)";
    }

    private static boolean looksLikeUpcoming(String t) {
        if (t == null) {
            return false;
        }
        String s = t.toLowerCase(Locale.ROOT);
        // Multi-language upcoming alarm matchers (Chinese + English)
        return s.contains("即将") || s.contains("将在") || s.contains("还有")
                || s.contains("upcoming") || s.contains("about to")
                || s.contains("in ") && s.contains("min");
    }

    /** Extract notification text (title/text/subText/bigText) collapsed to one line for diagnostics */
    private static String notificationText(Notification n) {
        StringBuilder sb = new StringBuilder();
        try {
            Bundle e = n.extras;
            if (e != null) {
                appendExtra(sb, e, Notification.EXTRA_TITLE);
                appendExtra(sb, e, Notification.EXTRA_TEXT);
                appendExtra(sb, e, Notification.EXTRA_SUB_TEXT);
                appendExtra(sb, e, Notification.EXTRA_BIG_TEXT);
            }
        } catch (Throwable ignored) {
        }
        String s = sb.toString().replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 140 ? s.substring(0, 140) : s;
    }

    private static void appendExtra(StringBuilder sb, Bundle e, String key) {
        CharSequence v = e.getCharSequence(key);
        if (!TextUtils.isEmpty(v)) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(v);
        }
    }

    /** Record full notification field fingerprint + verdict for diagnostics */
    private static void recordFingerprint(StatusBarNotification sbn, Notification n, String verdict) {
        try {
            String pkg = sbn.getPackageName();
            int actions = n.actions == null ? 0 : n.actions.length;
            boolean interesting = Config.get().clockPackages.contains(pkg)
                    || Notification.CATEGORY_ALARM.equals(n.category)
                    || actions > 0;
            if (!interesting) {
                return;
            }
            long now = System.currentTimeMillis();
            StringBuilder act = new StringBuilder();
            if (n.actions != null) {
                for (int i = 0; i < n.actions.length && i < 3; i++) {
                    if (i > 0) {
                        act.append('/');
                    }
                    act.append(n.actions[i].title == null ? "?" : n.actions[i].title);
                }
            }
            Diag.record("ntl_detail", pkg + " cat=" + n.category + " act=" + actions
                    + "(" + act + ") ong=" + sbn.isOngoing()
                    + " when=" + n.when + "(+" + (n.when - now) / 1000L + "s)"
                    + " post=" + sbn.getPostTime()
                    + " ci=" + (n.contentIntent != null) + " di=" + (n.deleteIntent != null)
                    + " txt=" + notificationText(n));
            Diag.record("ntl_verdict", verdict + " @" + now);
        } catch (Throwable ignored) {
        }
    }

    private static boolean matchReason(StatusBarNotification sbn, Notification n) {
        String pkg = sbn.getPackageName();
        boolean categoryHit = Notification.CATEGORY_ALARM.equals(n.category);
        boolean pkgHit = Config.get().clockPackages.contains(pkg);
        boolean any = Config.get().anyPackage;
        // Category match: any=true matches any package; any=false restricts to whitelist packages
        // Whitelisted clock package matches even without category=alarm (e.g. Xiaomi Clock)
        return (categoryHit && (any || pkgHit)) || pkgHit;
    }

    /** Diagnostics: record candidate alarm notification (whitelisted package, category=alarm, or ongoing w/ actions) */
    private static void recordCandidateForDiag(StatusBarNotification sbn, Notification n) {
        try {
            String pkg = sbn.getPackageName();
            boolean interesting = Config.get().clockPackages.contains(pkg)
                    || Notification.CATEGORY_ALARM.equals(n.category)
                    || (n.actions != null && n.actions.length > 0 && sbn.isOngoing());
            if (interesting) {
                dev.ohealth.bridge.util.Diag.record("last_ntl",
                        pkg + " cat=" + n.category + " actions=" + (n.actions == null ? 0 : n.actions.length)
                                + " ongoing=" + sbn.isOngoing()
                                + " match=" + (n.actions != null && n.actions.length > 0 && matchReason(sbn, n))
                                + " @" + System.currentTimeMillis());
            }
        } catch (Throwable ignored) {
        }
    }

    private static long resolveAlarmId(StatusBarNotification sbn) {
        long id = sbn.getId() & 0x7FFFFFFFL;
        if (id == 0) {
            String key = sbn.getKey();
            if (key == null) {
                return 1L;
            }
            id = key.hashCode() & 0x7FFFFFFFL;
            if (id == 0) {
                id = 1L;
            }
        }
        return id;
    }

    /** Reuse the same ID for repeated notifications of one ring; generate a new ID after snooze changes alarmTime. */
    static int occurrenceId(String key, long alarmTime) {
        long combined = 31L * alarmTime + key.hashCode();
        int id = Long.hashCode(combined) & Integer.MAX_VALUE;
        return id == 0 ? 1 : id;
    }

    private static long resolveAlarmTime(StatusBarNotification sbn, Notification n) {
        if (n.when > 0) {
            return n.when;
        }
        long post = sbn.getPostTime();
        return post > 0 ? post : System.currentTimeMillis();
    }

    private static String resolveAlarmTitle(Notification n) {
        try {
            Bundle extras = n.extras;
            if (extras != null) {
                CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
                if (!TextUtils.isEmpty(title)) {
                    return title.toString();
                }
            }
        } catch (Throwable ignored) {
        }
        return "Alarm";
    }

    /** Build com.coloros.platformalarmclock.PlatformClockInfo via reflection */
    private static Object buildClockInfo(Notification n, long alarmTime, int duration) throws Exception {
        Class<?> cls = Xp.findClass(
                "com.coloros.platformalarmclock.PlatformClockInfo");
        Object info = Xp.newInstance(cls);
        Xp.callMethod(info, "setScheduleId", sAlarmId);
        Xp.callMethod(info, "setAlarmTime", alarmTime);
        Xp.callMethod(info, "setTagName", resolveAlarmTitle(n));
        Xp.callMethod(info, "setDelayReminder", sSnoozeIntent != null || ClockSide.SAMSUNG_CLOCK.equals(sClockPkg));
        Xp.callMethod(info, "setLanguage", Locale.getDefault().getLanguage());
        if (dev.ohealth.bridge.Targets.gen() != dev.ohealth.bridge.Targets.GEN_INT) {
            try {
                Xp.callMethod(info, "setmIsGarbAlarm", false);
                // OHealth serializes this field as AlarmMessage.ringDuration.
                Xp.callMethod(info, "setmSnoozeTime", duration);
                Xp.callMethod(info, "setmRingNum", 1);
            } catch (Throwable ignored) {
            }
        }
        return info;
    }

    private static boolean sendPendingIntent(PendingIntent pi, String what) {
        if (pi == null) {
            return false;
        }
        try {
            pi.send();
            Xp.log(TAG, "applied watch " + what + " via notification action");
            return true;
        } catch (Throwable t) {
            Xp.log(TAG, "notification " + what + " action failed: " + t);
            return false;
        }
    }

    private static boolean startAlarmAction(String action, String what) {
        Context c = sContext;
        if (c == null) {
            return false;
        }
        try {
            Intent i = new Intent(action).setPackage(sClockPkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            Xp.log(TAG, "applied watch " + what + " via AlarmClock intent");
            return true;
        } catch (Throwable t) {
            Xp.log(TAG, "AlarmClock " + what + " fallback failed: " + t);
            return false;
        }
    }

    private static void clearAlarm() {
        sNotificationKey = null;
        sForwardedKey = null;
        sClockPkg = null;
        sAlarmId = 0;
        sDismissIntent = null;
        sSnoozeIntent = null;
        sWatchAction = 0;
        sWatchCommandSent = false;
    }
}
