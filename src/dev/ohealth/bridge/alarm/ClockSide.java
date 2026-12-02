package dev.ohealth.bridge.alarm;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;

import dev.ohealth.bridge.HookEntry;

/**
 * Runs inside the Samsung Clock process: receives "watch-side dismiss/snooze" commands
 * from OHealth and re-emits AlarmStopAlert / AlarmSnooze from the Clock process itself
 * (requires Samsung Clock's signature-level broadcast permission).
 */
public final class ClockSide {

    public static final String SAMSUNG_CLOCK = "com.sec.android.app.clockpackage";
    /** OHealth process -> Samsung Clock process */
    public static final String ACTION_CONTROL = "dev.ohealth.bridge.action.CLOCK_CONTROL";
    public static final String EXTRA_SNOOZE = "snooze";
    public static final String EXTRA_TOKEN = "token";

    private static final String ACTION_ALARM_STOP_ALERT = "AlarmStopAlert";
    private static final String ACTION_ALARM_SNOOZE = "AlarmSnooze";

    private static boolean sInstalled;
    private static Context sCtx;

    public static synchronized void install(final Context ctx) {
        Log.i("OHealthBridge", "clock_side install ctx=" + ctx);
        if (sInstalled || ctx == null) {
            return;
        }
        sInstalled = true;
        sCtx = ctx;
        IntentFilter f = new IntentFilter(ACTION_CONTROL);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                try {
                    String sender = Build.VERSION.SDK_INT >= 34 ? getSentFromPackage() : null;
                    if (sender == null) {
                        PendingIntent token = intent.getParcelableExtra(EXTRA_TOKEN);
                        sender = token == null ? null : token.getCreatorPackage();
                    }
                    if (!HookEntry.TARGET_PKG.equals(sender)) {
                        Log.w("OHealthBridge", "clock_side_reject sender=" + sender);
                        return;
                    }
                    boolean snooze = intent.getBooleanExtra(EXTRA_SNOOZE, false);
                    Intent action = new Intent(snooze ? ACTION_ALARM_SNOOZE : ACTION_ALARM_STOP_ALERT);
                    action.setPackage(SAMSUNG_CLOCK);
                    c.sendBroadcast(action);
                    Log.i("OHealthBridge", "clock_side_stop snooze=" + snooze + " action=" + action.getAction());
                } catch (Throwable t) {
                    Log.w("OHealthBridge", "clock_side_stop_fail", t);
                }
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                sCtx.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
            } else {
                sCtx.registerReceiver(r, f);
            }
            Log.i("OHealthBridge", "clock_side receiver installed");
        } catch (Throwable t) {
            Log.w("OHealthBridge", "clock_side_fail", t);
        }
    }
}
