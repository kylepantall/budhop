package io.github.kylepantall.budhop;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.ParcelUuid;

import java.util.ArrayList;
import java.util.List;

import io.github.kylepantall.budhop.core.GalaxyBuds;

/** Finds the user's buds among the devices paired with this phone. */
public final class Buds {

    private Buds() {}

    public static boolean mayUseBluetooth(Context context) {
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Every paired device, or none if Bluetooth is off or not allowed. */
    public static List<BluetoothDevice> paired(Context context) {
        List<BluetoothDevice> devices = new ArrayList<>();
        if (!mayUseBluetooth(context)) {
            return devices;
        }
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
        if (adapter == null) {
            return devices;
        }
        try {
            devices.addAll(adapter.getBondedDevices());
        } catch (SecurityException e) {
            Logx.w("cannot list paired devices", e);
        }
        return devices;
    }

    /** The paired devices that are Galaxy Buds. */
    public static List<BluetoothDevice> galaxyBuds(Context context) {
        List<BluetoothDevice> buds = new ArrayList<>();
        for (BluetoothDevice device : paired(context)) {
            if (GalaxyBuds.offers(services(device))) {
                buds.add(device);
            }
        }
        return buds;
    }

    /**
     * If no buds are chosen yet and exactly one paired device is Galaxy
     * Buds, chooses it. Returns whether buds are chosen afterwards.
     */
    public static boolean chooseIfObvious(Context context, Prefs prefs) {
        if (prefs.budsAddress() != null) {
            return true;
        }
        BluetoothDevice only = GalaxyBuds.onlyOne(galaxyBuds(context));
        if (only == null) {
            return false;
        }
        prefs.setBuds(only.getAddress(), name(only));
        Logx.i("chose the only paired Galaxy Buds");
        return true;
    }

    public static String name(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name != null ? name : device.getAddress();
        } catch (SecurityException e) {
            return device.getAddress();
        }
    }

    private static List<String> services(BluetoothDevice device) {
        List<String> services = new ArrayList<>();
        try {
            ParcelUuid[] uuids = device.getUuids();
            if (uuids != null) {
                for (ParcelUuid uuid : uuids) {
                    services.add(uuid.toString());
                }
            }
        } catch (SecurityException e) {
            // Without the permission there is nothing to tell devices apart by.
        }
        return services;
    }
}
