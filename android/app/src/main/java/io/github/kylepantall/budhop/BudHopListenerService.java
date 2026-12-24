package io.github.kylepantall.budhop;

import android.Manifest;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import io.github.kylepantall.budhop.adb.HelperControl;
import io.github.kylepantall.budhop.core.PlaybackSession;
import io.github.kylepantall.budhop.core.SwitchPolicy;
import io.github.kylepantall.budhop.helper.HelperClient;
import io.github.kylepantall.budhop.helper.HelperProtocol;

/**
 * Watches for media starting and for calls, and asks the helper to bring the
 * buds to this phone when either happens while they are elsewhere.
 *
 * It is a notification listener because that is the access Android ties to
 * seeing other apps' media sessions, and because the system keeps listeners
 * running and restarts them after a reboot. It never reads a notification.
 *
 * That also makes it the place to start the helper again after a restart:
 * the helper does not survive one, and nothing else of BudHop is running.
 */
public final class BudHopListenerService extends NotificationListenerService {

    private static final long NEVER = Long.MIN_VALUE / 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<MediaSession.Token, Watched> watched = new HashMap<>();
    private final PlaybackSession playback = new PlaybackSession();
    private final Runnable evaluate = this::evaluate;

    private Prefs prefs;
    private AudioManager audio;
    private MediaSessionManager sessions;
    private BluetoothAdapter bluetooth;
    private BluetoothA2dp a2dp;
    private BluetoothHeadset headset;

    private ConnectivityManager connectivity;

    private boolean watching;
    private boolean proxiesRequested;
    /** Starting the helper needs Wireless debugging, which needs Wi-Fi. */
    private volatile boolean wifiUp;
    /**
     * Set when a start did not work on the current Wi-Fi network, so it is
     * not tried over and over: on a network the phone does not trust for
     * Wireless debugging, each try makes the phone ask the user about it.
     */
    private volatile boolean startFailedHere;
    private boolean callActive;
    private boolean callAttempted;
    private long lastAttemptAt = NEVER;

    private static final class Watched {
        final MediaController controller;
        final MediaController.Callback callback;

        Watched(MediaController controller, MediaController.Callback callback) {
            this.controller = controller;
            this.callback = callback;
        }
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = this::watch;

    private final AudioManager.OnModeChangedListener modeChanged = mode -> onMode(mode);

    private final BluetoothProfile.ServiceListener proxies = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile == BluetoothProfile.A2DP) {
                a2dp = (BluetoothA2dp) proxy;
            } else if (profile == BluetoothProfile.HEADSET) {
                headset = (BluetoothHeadset) proxy;
            }
            scheduleEvaluate(0);
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == BluetoothProfile.A2DP) {
                a2dp = null;
            } else if (profile == BluetoothProfile.HEADSET) {
                headset = null;
            }
        }
    };

    private final ConnectivityManager.NetworkCallback wifi = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            wifiUp = true;
            startFailedHere = false;
            startHelperIfNeeded();
        }

        @Override
        public void onLost(Network network) {
            wifiUp = false;
        }
    };

    private final BroadcastReceiver linkChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            Logx.i("buds link changed",
                    "profile", intent.getAction(),
                    "state", intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1));
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        audio = getSystemService(AudioManager.class);
        sessions = getSystemService(MediaSessionManager.class);
        connectivity = getSystemService(ConnectivityManager.class);
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        bluetooth = manager != null ? manager.getAdapter() : null;
    }

    @Override
    public void onListenerConnected() {
        startWatching();
    }

    @Override
    public void onListenerDisconnected() {
        stopWatching();
    }

    @Override
    public void onDestroy() {
        stopWatching();
        io.shutdown();
        super.onDestroy();
    }

    private void startWatching() {
        if (watching) {
            return;
        }
        watching = true;
        ComponentName self = new ComponentName(this, BudHopListenerService.class);
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, self, main);
            watch(sessions.getActiveSessions(self));
        } catch (SecurityException e) {
            Logx.w("cannot watch media sessions", e);
        }
        audio.addOnModeChangedListener(getMainExecutor(), modeChanged);
        onMode(audio.getMode());
        connectProxies();

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        // Exported: these come from the Bluetooth app, not from this one.
        // Both are protected broadcasts, so no other app can send them.
        registerReceiver(linkChanged, filter, Context.RECEIVER_EXPORTED);

        // Reports straight away if Wi-Fi is already connected, and again each time it comes back.
        connectivity.registerNetworkCallback(
                new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                wifi);
        Logx.i("watching for media and calls");
    }

    private void stopWatching() {
        if (!watching) {
            return;
        }
        watching = false;
        main.removeCallbacks(evaluate);
        sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
        for (Watched w : watched.values()) {
            w.controller.unregisterCallback(w.callback);
        }
        watched.clear();
        audio.removeOnModeChangedListener(modeChanged);
        unregisterReceiver(linkChanged);
        connectivity.unregisterNetworkCallback(wifi);
        wifiUp = false;
        if (bluetooth != null) {
            if (a2dp != null) {
                bluetooth.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
            }
            if (headset != null) {
                bluetooth.closeProfileProxy(BluetoothProfile.HEADSET, headset);
            }
        }
        a2dp = null;
        headset = null;
        proxiesRequested = false;
    }

    private boolean mayUseBluetooth() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    /** The proxies answer "are the buds connected to this phone". */
    private void connectProxies() {
        if (proxiesRequested || bluetooth == null || !mayUseBluetooth()) {
            return;
        }
        proxiesRequested = true;
        bluetooth.getProfileProxy(this, proxies, BluetoothProfile.A2DP);
        bluetooth.getProfileProxy(this, proxies, BluetoothProfile.HEADSET);
    }

    /** Follows every media session's play state; called whenever the set of sessions changes. */
    private void watch(List<MediaController> controllers) {
        Map<MediaSession.Token, Watched> next = new HashMap<>();
        if (controllers != null) {
            for (MediaController controller : controllers) {
                Watched existing = watched.remove(controller.getSessionToken());
                if (existing != null) {
                    next.put(controller.getSessionToken(), existing);
                    continue;
                }
                MediaController.Callback callback = new MediaController.Callback() {
                    @Override
                    public void onPlaybackStateChanged(PlaybackState state) {
                        onMediaChanged();
                    }

                    @Override
                    public void onAudioInfoChanged(MediaController.PlaybackInfo info) {
                        onMediaChanged();
                    }
                };
                controller.registerCallback(callback, main);
                next.put(controller.getSessionToken(), new Watched(controller, callback));
            }
        }
        for (Watched gone : watched.values()) {
            gone.controller.unregisterCallback(gone.callback);
        }
        watched.clear();
        watched.putAll(next);
        onMediaChanged();
    }

    private void onMediaChanged() {
        boolean playing = false;
        for (Watched w : watched.values()) {
            if (isPlayingHere(w.controller)) {
                playing = true;
                break;
            }
        }
        boolean was = playback.isActive();
        playback.update(playing, SystemClock.elapsedRealtime());
        if (was != playing) {
            Logx.i("media state changed", "playing", playing);
        }
        scheduleEvaluate(0);
    }

    /** Playing on this phone, as opposed to a session that controls a TV or a cast target. */
    private static boolean isPlayingHere(MediaController controller) {
        PlaybackState state = controller.getPlaybackState();
        if (state == null || state.getState() != PlaybackState.STATE_PLAYING) {
            return false;
        }
        MediaController.PlaybackInfo info = controller.getPlaybackInfo();
        return info == null || info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL;
    }

    private void onMode(int mode) {
        boolean active = mode == AudioManager.MODE_RINGTONE
                || mode == AudioManager.MODE_IN_CALL
                || mode == AudioManager.MODE_IN_COMMUNICATION;
        if (active != callActive) {
            callActive = active;
            if (!active) {
                callAttempted = false;
            }
            Logx.i("call state changed", "active", active, "mode", mode);
        }
        scheduleEvaluate(0);
    }

    private void scheduleEvaluate(long delayMs) {
        main.removeCallbacks(evaluate);
        main.postDelayed(evaluate, delayMs);
    }

    private void evaluate() {
        if (!watching) {
            return;
        }
        connectProxies();
        Buds.chooseIfObvious(this, prefs);
        String address = prefs.budsAddress();
        long now = SystemClock.elapsedRealtime();

        SwitchPolicy.Input in = new SwitchPolicy.Input();
        in.enabled = prefs.enabled();
        in.budsChosen = address != null && mayUseBluetooth();
        in.mediaActive = playback.isActive();
        in.mediaActiveForMs = playback.activeForMs(now);
        in.mediaAttempted = playback.attempted();
        in.callActive = callActive;
        in.callAttempted = callAttempted;
        in.sinceLastAttemptMs = now - lastAttemptAt;
        if (in.budsChosen) {
            in.mediaLinkUp = linkUp(a2dp, address);
            in.callLinkUp = linkUp(headset, address);
        }

        SwitchPolicy.Decision decision = SwitchPolicy.decide(in);
        switch (decision.kind) {
            case WAIT:
                scheduleEvaluate(decision.waitMs);
                break;
            case CONNECT:
                lastAttemptAt = now;
                if (decision.trigger == SwitchPolicy.Trigger.CALL) {
                    callAttempted = true;
                } else {
                    playback.markAttempted();
                }
                takeBuds(address, decision.trigger);
                break;
            case IDLE:
                if (decision.reason == SwitchPolicy.IdleReason.COOLING_DOWN) {
                    scheduleEvaluate(SwitchPolicy.COOLDOWN_MS - in.sinceLastAttemptMs);
                }
                break;
        }
    }

    private boolean linkUp(BluetoothProfile proxy, String address) {
        if (proxy == null || bluetooth == null) {
            return false;
        }
        try {
            BluetoothDevice device = bluetooth.getRemoteDevice(address);
            return proxy.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED;
        } catch (SecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private boolean mayStartHelper() {
        return prefs.paired() && wifiUp && !startFailedHere;
    }

    /** Called when Wi-Fi comes up: after a restart, that is the first moment the helper can be started. */
    private void startHelperIfNeeded() {
        if (!mayStartHelper()) {
            return;
        }
        try {
            io.execute(this::startHelper);
        } catch (RejectedExecutionException e) {
            // The service is shutting down.
        }
    }

    /** Runs on the io thread. Returns whether a helper is running afterwards. */
    private boolean startHelper() {
        if (!mayStartHelper()) {
            return false;
        }
        boolean running = HelperControl.ensureRunning(this, false) == HelperControl.Outcome.RUNNING;
        if (!running) {
            startFailedHere = true;
        }
        return running;
    }

    private HelperProtocol.Response askForBuds(String address) {
        return new HelperClient(prefs.helperKey(), HelperProtocol.DEFAULT_PORT)
                .send(HelperProtocol.Command.CONNECT, address);
    }

    private void takeBuds(String address, SwitchPolicy.Trigger trigger) {
        Logx.i("taking the buds", "trigger", trigger);
        io.execute(() -> {
            HelperProtocol.Response response = askForBuds(address);
            boolean noHelper = response.error == HelperProtocol.Error.UNREACHABLE
                    || response.error == HelperProtocol.Error.UNTRUSTED;
            if (noHelper && startHelper()) {
                response = askForBuds(address);
            }
            if (response.ok) {
                Logx.i("helper accepted the connect", "trigger", trigger);
            } else {
                Logx.w("helper did not connect", "trigger", trigger, "error", response.error);
            }
        });
    }
}
