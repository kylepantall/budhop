package io.github.kylepantall.budhop.direct;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.ParcelUuid;

import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

import io.github.kylepantall.budhop.core.GalaxyBuds;

/**
 * Opens the buds' own data channel: the serial link their companion apps
 * talk over.
 *
 * An ordinary app may do this, unlike starting an audio connection. Reaching
 * out to the buds this way is what makes them leave another device, so it
 * may be all that is needed to bring them to this phone.
 */
public final class DataLink {

    private static final UUID SERIAL_PORT = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");

    private DataLink() {}

    /** The service to open: the buds' own if they list one, otherwise the standard serial port. */
    public static UUID serviceOf(BluetoothDevice device) {
        ParcelUuid[] offered = device.getUuids();
        if (offered != null) {
            for (ParcelUuid uuid : offered) {
                String text = uuid.toString().toLowerCase(Locale.ROOT);
                if (GalaxyBuds.isBudsService(text)) {
                    return uuid.getUuid();
                }
            }
        }
        return SERIAL_PORT;
    }

    /** Connects and returns the open socket. Blocks for as long as the buds take to answer. */
    public static BluetoothSocket open(BluetoothDevice device, UUID service) throws IOException {
        BluetoothSocket socket = device.createRfcommSocketToServiceRecord(service);
        try {
            socket.connect();
            return socket;
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Nothing was open.
            }
            throw e;
        }
    }
}
