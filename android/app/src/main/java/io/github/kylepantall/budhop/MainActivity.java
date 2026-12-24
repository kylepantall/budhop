package io.github.kylepantall.budhop;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.kylepantall.budhop.helper.HelperClient;
import io.github.kylepantall.budhop.helper.HelperProtocol;

/** Setup and status: what BudHop needs, and whether each part is in place. */
public final class MainActivity extends Activity {

    private static final int REQUEST_BLUETOOTH = 1;

    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private Prefs prefs;
    private LinearLayout root;
    private TextView bluetoothStatus;
    private Button bluetoothButton;
    private TextView budsStatus;
    private TextView accessStatus;
    private Button accessButton;
    private TextView helperStatus;
    private TextView takeResult;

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

        heading(R.string.section_bluetooth);
        bluetoothStatus = status();
        bluetoothButton = button(R.string.bluetooth_button, v ->
                requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH));

        heading(R.string.section_buds);
        budsStatus = status();
        button(R.string.buds_button, v -> chooseBuds());

        heading(R.string.section_access);
        accessStatus = status();
        accessButton = button(R.string.access_button, v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        heading(R.string.section_helper);
        helperStatus = status();
        button(R.string.take_button, v -> takeBudsNow());
        takeResult = status();

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);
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
    }

    private void refresh() {
        boolean bluetooth = mayUseBluetooth();
        bluetoothStatus.setText(bluetooth ? R.string.bluetooth_granted : R.string.bluetooth_missing);
        bluetoothButton.setVisibility(bluetooth ? View.GONE : View.VISIBLE);

        String name = prefs.budsName();
        if (name != null) {
            budsStatus.setText(name);
        } else {
            budsStatus.setText(R.string.buds_none);
        }

        boolean access = getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, BudHopListenerService.class));
        accessStatus.setText(access ? R.string.access_granted : R.string.access_missing);
        accessButton.setVisibility(access ? View.GONE : View.VISIBLE);

        helperStatus.setText(R.string.helper_checking);
        String key = prefs.helperKey();
        io.execute(() -> {
            HelperProtocol.Response ping = new HelperClient(key, HelperProtocol.DEFAULT_PORT)
                    .send(HelperProtocol.Command.PING, null);
            int text = !ping.ok ? R.string.helper_stopped
                    : ping.value == BuildConfig.VERSION_CODE ? R.string.helper_running
                    : R.string.helper_stale;
            runOnUiThread(() -> helperStatus.setText(text));
        });
    }

    private boolean mayUseBluetooth() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void chooseBuds() {
        if (!mayUseBluetooth()) {
            requestPermissions(new String[] {Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BLUETOOTH);
            return;
        }
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
        List<BluetoothDevice> devices = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (adapter != null) {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                String name = device.getName();
                devices.add(device);
                names.add(name != null ? name : device.getAddress());
            }
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.buds_dialog_title);
        if (devices.isEmpty()) {
            dialog.setMessage(R.string.buds_dialog_empty);
        } else {
            dialog.setItems(names.toArray(new String[0]), (d, which) -> {
                prefs.setBuds(devices.get(which).getAddress(), names.get(which));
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

    private void heading(int resource) {
        TextView view = text(resource, 13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setAllCaps(true);
        root.addView(view, spaced());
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
