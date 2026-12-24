package io.github.kylepantall.budhop.adb;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import io.github.kylepantall.budhop.BudHopListenerService;
import io.github.kylepantall.budhop.BuildConfig;
import io.github.kylepantall.budhop.Logx;
import io.github.kylepantall.budhop.Prefs;
import io.github.kylepantall.budhop.helper.HelperClient;
import io.github.kylepantall.budhop.helper.HelperProtocol;
import io.github.kylepantall.budhop.shell.ShellMain;
import io.github.muntashirakon.adb.AdbPairingRequiredException;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/**
 * Starts the helper from inside the app, over the phone's own Wireless
 * debugging. Everything here blocks: call it off the main thread.
 */
public final class HelperControl {

    public enum Outcome {
        RUNNING,
        /** The phone has not been paired with BudHop yet, or the pairing was removed. */
        NOT_PAIRED,
        /** Wireless debugging is off and BudHop may not turn it on itself yet. */
        WIRELESS_DEBUGGING_OFF,
        /** Wireless debugging did not come up: no Wi-Fi, or a Wi-Fi network the phone does not trust for it. */
        NO_ADB_SERVICE,
        /** Something answered on the adb port that could not show it is this phone's adb. */
        NOT_ADB,
        START_FAILED
    }

    /** The system setting behind the Wireless debugging switch. */
    private static final String WIRELESS_DEBUGGING = "adb_wifi_enabled";

    private static final long DISCOVERY_TIMEOUT_MS = 15_000;
    private static final long START_TIMEOUT_MS = 8_000;
    /** The longest one adb connection is kept, whatever the other end does. */
    private static final long CONNECTION_LIMIT_MS = 25_000;
    private static final long PROBE_WAIT_MS = 2_000;
    /** The longest name a thread can show the rest of the system. */
    private static final int PROBE_LENGTH = 15;
    private static final int MAX_OUTPUT_BYTES = 64 * 1024;
    private static final long POLL_MS = 250;
    private static final Pattern PAIRING_CODE = Pattern.compile("[0-9]{6}");
    /** What a package name or a class name may contain; anything else is kept out of the shell. */
    private static final Pattern PLAIN_NAME = Pattern.compile("[A-Za-z0-9._$]+");

    private HelperControl() {}

    public static boolean isRunning(Context context) {
        HelperProtocol.Response ping = new HelperClient(new Prefs(context).helperKey(), HelperProtocol.DEFAULT_PORT)
                .send(HelperProtocol.Command.PING, null);
        return ping.ok && ping.value == BuildConfig.VERSION_CODE;
    }

    public static boolean isPairingCode(String code) {
        return code != null && PAIRING_CODE.matcher(code).matches();
    }

    /** Pairs with the phone's adb service using the code its pairing dialog shows. */
    public static boolean pair(Context context, int port, String code) {
        if (!isPairingCode(code)) {
            return false;
        }
        try {
            return AdbLink.get(context).pair(AdbLink.HOST, port, code);
        } catch (Exception e) {
            Logx.w("pairing failed", e);
            return false;
        }
    }

    /**
     * Makes sure a current helper is running, starting one if needed.
     *
     * Wireless debugging is only needed for the moment it takes to start the
     * helper. If BudHop turned it on, BudHop turns it off again. With
     * {@code turnOffAfter}, it is also turned off after a successful start
     * when the user turned it on, as they do during setup.
     */
    public static synchronized Outcome ensureRunning(Context context, boolean turnOffAfter) {
        Prefs prefs = new Prefs(context);
        boolean isOn = Settings.Global.getInt(context.getContentResolver(), WIRELESS_DEBUGGING, 0) == 1;
        // Set if an earlier start was cut short after switching it on: then it is still ours to switch off.
        boolean leftOnByUs = prefs.switchedOnWirelessDebugging();
        if (isRunning(context)) {
            if (isOn && leftOnByUs) {
                setWirelessDebugging(context, false);
            }
            prefs.setSwitchedOnWirelessDebugging(false);
            return Outcome.RUNNING;
        }
        boolean wasOn = isOn && !leftOnByUs;
        if (!isOn) {
            if (!maySwitchWirelessDebugging(context)) {
                return Outcome.WIRELESS_DEBUGGING_OFF;
            }
            prefs.setSwitchedOnWirelessDebugging(true);
            setWirelessDebugging(context, true);
        }
        Outcome outcome = Outcome.START_FAILED;
        AdbLink link = null;
        ScheduledExecutorService limit = Executors.newSingleThreadScheduledExecutor();
        try {
            int port = AdbLink.findPort(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, DISCOVERY_TIMEOUT_MS);
            if (port < 0) {
                outcome = Outcome.NO_ADB_SERVICE;
                return outcome;
            }
            link = AdbLink.get(context);
            if (link.isConnected()) {
                link.disconnect();
            }
            // Whatever answered on that port, it gets a bounded amount of BudHop's time.
            AdbLink connected = link;
            limit.schedule(() -> {
                try {
                    connected.disconnect();
                } catch (IOException e) {
                    // Already gone.
                }
            }, CONNECTION_LIMIT_MS, TimeUnit.MILLISECONDS);
            if (!link.connect(AdbLink.HOST, port)) {
                return outcome;
            }
            if (!isThisPhonesShell(link)) {
                outcome = Outcome.NOT_ADB;
                return outcome;
            }
            if (start(context, link)) {
                outcome = Outcome.RUNNING;
            }
            return outcome;
        } catch (AdbPairingRequiredException e) {
            outcome = Outcome.NOT_PAIRED;
            return outcome;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return outcome;
        } catch (Exception e) {
            Logx.w("could not start the helper", e);
            return outcome;
        } finally {
            limit.shutdownNow();
            if (link != null) {
                try {
                    link.disconnect();
                } catch (Exception e) {
                    // The helper does not depend on this connection once started.
                }
            }
            if (!wasOn || (turnOffAfter && outcome == Outcome.RUNNING)) {
                setWirelessDebugging(context, false);
            }
            prefs.setSwitchedOnWirelessDebugging(false);
            Logx.i("helper start finished", "outcome", outcome);
        }
    }

    private static boolean maySwitchWirelessDebugging(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static void setWirelessDebugging(Context context, boolean on) {
        // Checked each time: starting the helper is what grants this.
        if (!maySwitchWirelessDebugging(context)) {
            return;
        }
        try {
            Settings.Global.putInt(context.getContentResolver(), WIRELESS_DEBUGGING, on ? 1 : 0);
        } catch (SecurityException e) {
            Logx.w("could not switch wireless debugging", e);
        }
    }

    /**
     * Makes the other end show that it is this phone's adb shell before it
     * is told anything secret.
     *
     * The port was found by network discovery, which any app can answer,
     * and adb has no way for a client to check who it reached. So BudHop
     * names one of its own threads at random and asks for the names of its
     * threads. The adb shell can read those; other apps cannot see this
     * process at all.
     */
    private static boolean isThisPhonesShell(AdbLink link) throws Exception {
        String name = HelperProtocol.newNonce().substring(0, PROBE_LENGTH);
        CountDownLatch named = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        Thread marker = new Thread(() -> {
            named.countDown();
            try {
                finished.await(CONNECTION_LIMIT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, name);
        marker.setDaemon(true);
        marker.start();
        try {
            if (!named.await(PROBE_WAIT_MS, TimeUnit.MILLISECONDS)) {
                return false;
            }
            String names = output(link, "cat /proc/" + Process.myPid() + "/task/*/comm");
            boolean shown = Arrays.asList(names.split("\\s+")).contains(name);
            if (!shown) {
                Logx.w("the adb port was answered by something else");
            }
            return shown;
        } finally {
            finished.countDown();
        }
    }

    /** Runs a shell command and returns what it printed. Carries nothing secret either way. */
    private static String output(AdbLink link, String command) throws IOException, InterruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (AdbStream stream = link.openStream("shell:" + command)) {
            byte[] buffer = new byte[4096];
            int read;
            while (out.size() < MAX_OUTPUT_BYTES && (read = stream.read(buffer, 0, buffer.length)) >= 0) {
                out.write(buffer, 0, read);
            }
        } catch (IOException e) {
            // The stream ends this way when the command is done; what arrived still counts.
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    private static boolean start(Context context, AdbLink link) throws Exception {
        String apk = context.getApplicationInfo().sourceDir;
        String app = context.getPackageName();
        String listener = new ComponentName(context, BudHopListenerService.class).flattenToString();
        String main = ShellMain.class.getName();
        // Everything placed in the command is checked first, though all of it
        // comes from this app or the system and none of it from outside.
        if (apk.indexOf('\'') >= 0
                || !PLAIN_NAME.matcher(app).matches()
                || !PLAIN_NAME.matcher(listener.replace("/", "")).matches()
                || !PLAIN_NAME.matcher(main).matches()) {
            return false;
        }
        // A new key for each helper: whatever an old helper knew dies with it.
        String key = new Prefs(context).newHelperKey();
        String command = "pkill -f '^" + HelperProtocol.PROCESS_NAME + "$'; "
                // Lets BudHop switch Wireless debugging on by itself after a restart.
                + "pm grant " + app + " " + Manifest.permission.WRITE_SECURE_SETTINGS + "; "
                // Lets BudHop see when media starts, without a trip to Settings.
                + "cmd notification allow_listener " + listener + "; "
                + HelperProtocol.ENV_KEY + "=" + key
                + " CLASSPATH='" + apk + "'"
                + " setsid nohup app_process / --nice-name=" + HelperProtocol.PROCESS_NAME
                + " " + main + " daemon </dev/null >/dev/null 2>&1 &";
        try (AdbStream stream = link.openStream("shell:" + command)) {
            long deadline = SystemClock.elapsedRealtime() + START_TIMEOUT_MS;
            while (SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(POLL_MS);
                if (isRunning(context)) {
                    return true;
                }
            }
            return false;
        }
    }
}
