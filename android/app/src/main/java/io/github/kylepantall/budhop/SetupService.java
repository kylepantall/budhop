package io.github.kylepantall.budhop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.kylepantall.budhop.adb.AdbLink;
import io.github.kylepantall.budhop.adb.HelperControl;
import io.github.muntashirakon.adb.android.AdbMdns;

/**
 * The one-time setup: takes the pairing code the user types into BudHop's
 * notification, pairs with the phone's Wireless debugging and starts the
 * helper.
 *
 * The code is typed into a notification because the phone's pairing dialog
 * closes as soon as another app comes to the front.
 */
public final class SetupService extends Service {

    private static final String ACTION_CODE = "io.github.kylepantall.budhop.action.PAIRING_CODE";
    private static final String CHANNEL = "setup";
    private static final String KEY_CODE = "code";
    private static final int NOTIFICATION_ID = 1;
    private static final long PAIRING_DIALOG_TIMEOUT_MS = 10_000;
    private static final long SETTLE_MS = 1_500;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    /** Shows the notification the pairing code is typed into. */
    public static void showPrompt(Context context) {
        manager(context).notify(NOTIFICATION_ID, build(context, R.string.setup_note_prompt, true, false));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification working = build(this, R.string.setup_note_working, false, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, working, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(NOTIFICATION_ID, working);
        }
        String code = digits(intent);
        io.execute(() -> {
            int result = run(code);
            main.post(() -> finish(result, startId));
        });
        return START_NOT_STICKY;
    }

    /** The system allows a short service about three minutes; setup needs far less. */
    @Override
    public void onTimeout(int startId) {
        finish(R.string.setup_note_not_started, startId);
    }

    @Override
    public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    /** The typed code with anything but digits dropped, so "123 456" works too. */
    private static String digits(Intent intent) {
        Bundle results = intent != null ? RemoteInput.getResultsFromIntent(intent) : null;
        CharSequence typed = results != null ? results.getCharSequence(KEY_CODE) : null;
        return typed == null ? "" : typed.toString().replaceAll("[^0-9]", "");
    }

    /** Returns the message to leave in the notification. */
    private int run(String code) {
        if (!HelperControl.isPairingCode(code)) {
            return R.string.setup_note_bad_code;
        }
        try {
            int port = AdbLink.findPort(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING, PAIRING_DIALOG_TIMEOUT_MS);
            if (port < 0) {
                return R.string.setup_note_no_dialog;
            }
            if (!HelperControl.pair(this, port, code)) {
                return R.string.setup_note_bad_code;
            }
            new Prefs(this).setPaired(true);
            Logx.i("paired with wireless debugging");

            HelperControl.Outcome outcome = HelperControl.ensureRunning(this, true);
            if (outcome != HelperControl.Outcome.RUNNING) {
                // The phone can take a moment to accept a pairing it has just made.
                Thread.sleep(SETTLE_MS);
                outcome = HelperControl.ensureRunning(this, true);
            }
            return outcome == HelperControl.Outcome.RUNNING
                    ? R.string.setup_note_done
                    : R.string.setup_note_not_started;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return R.string.setup_note_not_started;
        }
    }

    private void finish(int message, int startId) {
        boolean done = message == R.string.setup_note_done;
        stopForeground(STOP_FOREGROUND_DETACH);
        // Posting again also clears the spinner the reply field shows.
        manager(this).notify(NOTIFICATION_ID, build(this, message, !done, false));
        stopSelf(startId);
    }

    private static NotificationManager manager(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL, context.getString(R.string.setup_channel), NotificationManager.IMPORTANCE_HIGH));
        return manager;
    }

    private static Notification build(Context context, int message, boolean withReply, boolean working) {
        String text = context.getString(message);
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(context.getString(R.string.setup_note_title))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(working)
                .setOnlyAlertOnce(true);
        if (working) {
            builder.setProgress(0, 0, true);
        }
        if (withReply) {
            Intent reply = new Intent(context, SetupService.class).setAction(ACTION_CODE);
            // Mutable so the system can add the typed code; the intent names this service exactly.
            PendingIntent send = PendingIntent.getForegroundService(context, 0, reply,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            RemoteInput input = new RemoteInput.Builder(KEY_CODE)
                    .setLabel(context.getString(R.string.setup_note_hint))
                    .build();
            builder.addAction(new Notification.Action.Builder(null,
                    context.getString(R.string.setup_note_action), send)
                    .addRemoteInput(input)
                    .build());
        }
        return builder.build();
    }
}
