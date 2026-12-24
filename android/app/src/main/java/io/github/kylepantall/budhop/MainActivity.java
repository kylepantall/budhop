package io.github.kylepantall.budhop;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.kylepantall.budhop.adb.HelperControl;
import io.github.kylepantall.budhop.direct.DataLink;
import io.github.kylepantall.budhop.helper.HelperClient;
import io.github.kylepantall.budhop.helper.HelperProtocol;

/** Setup and status: what BudHop needs, and whether each part is in place. */
public final class MainActivity extends Activity {

    private static final int REQUEST_BLUETOOTH = 1;
    private static final int REQUEST_NOTIFICATIONS = 2;
    private static final String EXTRA_TRIAL_DATA_LINK = "trial_data_link";
    /** Scrolls Developer options to the Wireless debugging row. */
    private static final String SETTINGS_HIGHLIGHT = ":settings:fragment_args_key";
    private static final String WIRELESS_DEBUGGING_ROW = "toggle_adb_wireless";

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private Prefs prefs;
    private LinearLayout root;
    private TextView budsStatus;
    private TextView helperStatus;
    private Button setupButton;
    private TextView takeResult;
    private TextView bluetoothHeading;
    private TextView bluetoothStatus;
    private Button bluetoothButton;
    private TextView accessHeading;
    private TextView accessStatus;
    private Button accessButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = text(R.string.app_name, 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text(R.string.intro, 15));

        Switch enabled = new Switch(this);
        enabled.setText(R.string.enabled_label);
        enabled.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        enabled.setChecked(prefs.enabled());
        enabled.setOnCheckedChangeListener((view, checked) -> prefs.setEnabled(checked));
        root.addView(enabled, spaced());

        heading(R.string.section_buds);
        budsStatus = status();
        button(R.string.buds_button, v -> chooseBuds());

        heading(R.string.section_setup);
        helperStatus = status();
        setupButton = button(R.string.setup_button, v -> setUp());
        button(R.string.take_button, v -> takeBudsNow());
        takeResult = status();

        // The last two sections only show while something is missing.
        bluetoothHeading = heading(R.string.section_bluetooth);
        bluetoothStatus = status();
        bluetoothStatus.setText(R.string.bluetooth_missing);
        bluetoothButton = button(R.string.bluetooth_button, v ->
                requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH));

        accessHeading = heading(R.string.section_access);
        accessStatus = status();
        accessStatus.setText(R.string.access_missing);
        accessButton = button(R.string.access_button, v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);

        if (!Buds.mayUseBluetooth(this)) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
        }
        trialDataLink(getIntent());
    }

    /**
     * Debug builds only: opens the buds' data channel for the given number
     * of seconds, to see whether the buds follow it to this phone.
     */
    private void trialDataLink(Intent intent) {
        if (!BuildConfig.DEBUG || intent == null || !intent.hasExtra(EXTRA_TRIAL_DATA_LINK)) {
            return;
        }
        int holdSeconds = intent.getIntExtra(EXTRA_TRIAL_DATA_LINK, 20);
        Buds.chooseIfObvious(this, prefs);
        String address = prefs.budsAddress();
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        if (address == null || manager == null || manager.getAdapter() == null || !Buds.mayUseBluetooth(this)) {
            Logx.w("data link trial: not ready");
            return;
        }
        BluetoothDevice device = manager.getAdapter().getRemoteDevice(address);
        new Thread(() -> {
            try {
                UUID service = DataLink.serviceOf(device);
                Logx.i("data link trial: opening", "service", service);
                try (BluetoothSocket socket = DataLink.open(device, service)) {
                    Logx.i("data link trial: open", "holdSeconds", holdSeconds);
                    Thread.sleep(holdSeconds * 1000L);
                }
                Logx.i("data link trial: closed");
            } catch (IOException | SecurityException e) {
                Logx.w("data link trial: failed", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "data-link-trial").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refresh();
        if (requestCode == REQUEST_NOTIFICATIONS && mayNotify()) {
            setUp();
        }
    }

    private void refresh() {
        if (isDestroyed()) {
            return;
        }
        show(!Buds.mayUseBluetooth(this), bluetoothHeading, bluetoothStatus, bluetoothButton);

        Buds.chooseIfObvious(this, prefs);
        String name = prefs.budsName();
        if (name != null) {
            budsStatus.setText(name);
        } else {
            budsStatus.setText(Buds.galaxyBuds(this).size() > 1 ? R.string.buds_several : R.string.buds_none);
        }

        boolean access = getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, BudHopListenerService.class));
        show(!access, accessHeading, accessStatus, accessButton);

        helperStatus.setText(R.string.helper_checking);
        io.execute(() -> {
            boolean running = HelperControl.isRunning(this);
            runOnUiThread(() -> showHelper(running, prefs.paired()));
        });
    }

    private void showHelper(boolean running, boolean paired) {
        helperStatus.setText(running ? R.string.helper_running
                : paired ? R.string.helper_stopped
                : R.string.helper_not_set_up);
        setupButton.setText(paired ? R.string.restart_button : R.string.setup_button);
        setupButton.setVisibility(running ? View.GONE : View.VISIBLE);
    }

    private static void show(boolean visible, View... views) {
        for (View view : views) {
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private boolean mayNotify() {
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Starts the helper if BudHop is already paired, and walks through pairing if not. */
    private void setUp() {
        if (!mayNotify()) {
            // The pairing code is typed into a notification.
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        if (!prefs.paired()) {
            explainSetup();
            return;
        }
        helperStatus.setText(R.string.helper_starting);
        setupButton.setEnabled(false);
        io.execute(() -> {
            HelperControl.Outcome outcome = HelperControl.ensureRunning(this, false);
            runOnUiThread(() -> {
                setupButton.setEnabled(true);
                refresh();
                boolean needsPairing = outcome == HelperControl.Outcome.NOT_PAIRED
                        || outcome == HelperControl.Outcome.WIRELESS_DEBUGGING_OFF;
                if (needsPairing && !isFinishing()) {
                    explainSetup();
                }
            });
        });
    }

    private void explainSetup() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.setup_dialog_title)
                .setMessage(R.string.setup_dialog_steps)
                .setPositiveButton(R.string.setup_dialog_open, (dialog, which) -> {
                    SetupService.showPrompt(this);
                    openWirelessDebugging();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openWirelessDebugging() {
        Intent developerOptions = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(SETTINGS_HIGHLIGHT, WIRELESS_DEBUGGING_ROW);
        try {
            startActivity(developerOptions);
        } catch (ActivityNotFoundException | SecurityException e) {
            // Developer options are off: the steps say how to turn them on.
            startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
        }
    }

    private void chooseBuds() {
        if (!Buds.mayUseBluetooth(this)) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
            return;
        }
        // Galaxy Buds if any are paired; otherwise everything, so other earbuds can be tried.
        List<BluetoothDevice> devices = Buds.galaxyBuds(this);
        if (devices.isEmpty()) {
            devices = Buds.paired(this);
        }
        List<BluetoothDevice> choices = devices;
        List<String> names = new ArrayList<>();
        for (BluetoothDevice device : choices) {
            names.add(Buds.name(device));
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.buds_dialog_title);
        if (choices.isEmpty()) {
            dialog.setMessage(R.string.buds_dialog_empty);
        } else {
            dialog.setItems(names.toArray(new String[0]), (d, which) -> {
                prefs.setBuds(choices.get(which).getAddress(), names.get(which));
                refresh();
            });
        }
        dialog.setNegativeButton(android.R.string.cancel, null).show();
    }

    private void takeBudsNow() {
        String address = prefs.budsAddress();
        if (address == null) {
            takeResult.setText(R.string.take_no_buds);
            return;
        }
        String key = prefs.helperKey();
        io.execute(() -> {
            HelperProtocol.Response response = new HelperClient(key, HelperProtocol.DEFAULT_PORT)
                    .send(HelperProtocol.Command.CONNECT, address);
            String text = response.ok
                    ? getString(R.string.take_ok)
                    : getString(R.string.take_failed, response.error.name());
            runOnUiThread(() -> takeResult.setText(text));
        });
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(20);
        return params;
    }

    private TextView text(int resource, int sizeSp) {
        TextView view = new TextView(this);
        view.setText(resource);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        return view;
    }

    private TextView heading(int resource) {
        TextView view = text(resource, 13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setAllCaps(true);
        root.addView(view, spaced());
        return view;
    }

    private TextView status() {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        root.addView(view);
        return view;
    }

    private Button button(int resource, View.OnClickListener onClick) {
        Button view = new Button(this);
        view.setText(resource);
        view.setOnClickListener(onClick);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        root.addView(view, params);
        return view;
    }
}
