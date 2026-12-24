package io.github.kylepantall.budhop.shell;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.os.Looper;
import android.os.Process;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Entry point for the part of BudHop that runs with adb-level rights.
 *
 * Android only lets system apps start a Bluetooth audio connection. The adb
 * shell user holds that right, so this class is run through app_process as
 * that user (by hand over adb, or by Shizuku on the phone) to ask the
 * Bluetooth stack to connect the buds to this phone.
 *
 *   app_process / io.github.kylepantall.budhop.shell.ShellMain list
 *   app_process / io.github.kylepantall.budhop.shell.ShellMain connect <name-or-address>
 *   app_process / io.github.kylepantall.budhop.shell.ShellMain disconnect <name-or-address>
 *   app_process / io.github.kylepantall.budhop.shell.ShellMain daemon
 *
 * "daemon" is what the app uses: it stays running and takes requests from
 * the app; see HelperServer. The others are one-shot, for use by hand.
 */
public final class ShellMain {

    private ShellMain() {}

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (InvocationTargetException e) {
            e.getCause().printStackTrace(System.out);
            code = 3;
        } catch (Throwable t) {
            t.printStackTrace(System.out);
            code = 3;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int run(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: list | connect <name-or-address> | disconnect <name-or-address> | daemon");
            return 2;
        }
        System.out.println("uid=" + Process.myUid());

        BluetoothAdapter adapter = adapter();
        if (adapter == null) {
            System.out.println("result=no_adapter");
            return 1;
        }

        switch (args[0]) {
            case "daemon":
                return HelperServer.run(adapter);
            case "list":
                for (BluetoothDevice device : adapter.getBondedDevices()) {
                    System.out.println("bonded name=" + device.getName()
                            + " connected=" + call(device, "isConnected"));
                }
                return 0;
            case "connect":
            case "disconnect": {
                if (args.length < 2) {
                    System.out.println("result=missing_target");
                    return 2;
                }
                BluetoothDevice device = find(adapter, args[1]);
                if (device == null) {
                    System.out.println("result=not_bonded");
                    return 1;
                }
                // BluetoothDevice.connect()/disconnect(): every enabled audio
                // profile at once, which is what tapping the device in
                // Bluetooth settings does.
                Object status = call(device, args[0]);
                System.out.println("result=" + status);
                return Integer.valueOf(0).equals(status) ? 0 : 1;
            }
            default:
                System.out.println("result=unknown_command");
                return 2;
        }
    }

    /** A process started by app_process has none of an app's setup, so do the parts Bluetooth needs. */
    private static BluetoothAdapter adapter() throws Exception {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper();
        }
        // Registers the Bluetooth module's service lookup, which an app gets
        // for free when its process starts.
        Class.forName("android.app.ActivityThread")
                .getMethod("initializeMainlineModules")
                .invoke(null);
        return BluetoothAdapter.getDefaultAdapter();
    }

    private static BluetoothDevice find(BluetoothAdapter adapter, String target) {
        String wanted = target.toLowerCase(Locale.ROOT);
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            String name = device.getName();
            if (device.getAddress().equalsIgnoreCase(target)
                    || (name != null && name.toLowerCase(Locale.ROOT).contains(wanted))) {
                return device;
            }
        }
        return null;
    }

    private static Object call(BluetoothDevice device, String method) throws Exception {
        Method m = BluetoothDevice.class.getMethod(method);
        return m.invoke(device);
    }
}
