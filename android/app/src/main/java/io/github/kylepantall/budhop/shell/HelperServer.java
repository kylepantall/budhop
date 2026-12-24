package io.github.kylepantall.budhop.shell;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

import io.github.kylepantall.budhop.BuildConfig;
import io.github.kylepantall.budhop.Logx;
import io.github.kylepantall.budhop.helper.HelperClient;
import io.github.kylepantall.budhop.helper.HelperProtocol;
import io.github.kylepantall.budhop.helper.HelperProtocol.Error;
import io.github.kylepantall.budhop.helper.HelperProtocol.Response;

/**
 * The long-running helper. It runs as the adb shell user, which may start
 * Bluetooth audio connections, and does so when the app asks.
 *
 * It accepts three commands for devices already paired with the phone and
 * nothing else; see {@link HelperProtocol} for how requests are authorised.
 */
final class HelperServer {

    private static final int READ_TIMEOUT_MS = 2000;
    private static final int MAX_CLIENTS = 4;
    private static final long APK_CHECK_INTERVAL_MS = 60_000;
    private static final int STATUS_SUCCESS = 0;

    private final BluetoothAdapter adapter;
    private final String key;
    private final Semaphore slots = new Semaphore(MAX_CLIENTS);

    private HelperServer(BluetoothAdapter adapter, String key) {
        this.adapter = adapter;
        this.key = key;
    }

    /** Serves until the process is killed or the app's APK goes away. */
    static int run(BluetoothAdapter adapter) throws IOException {
        String key = System.getenv(HelperProtocol.ENV_KEY);
        if (!HelperProtocol.isKey(key)) {
            System.out.println("result=bad_key");
            return 2;
        }
        int port = port();
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(true);
        // Loopback only: the helper is never reachable from the network.
        server.bind(new InetSocketAddress(HelperClient.loopback(), port), MAX_CLIENTS);

        HelperServer helper = new HelperServer(adapter, key);
        Thread accept = new Thread(() -> helper.acceptLoop(server), "budhop-accept");
        accept.setDaemon(true);
        accept.start();
        Thread watch = new Thread(HelperServer::exitWhenApkIsGone, "budhop-watch");
        watch.setDaemon(true);
        watch.start();

        Logx.i("helper started", "port", port, "version", BuildConfig.VERSION_CODE);
        System.out.println("result=started");
        System.out.flush();
        // The Bluetooth adapter keeps itself current through messages on
        // this thread, for example after Bluetooth is turned off and on.
        Looper.loop();
        return 0;
    }

    private static int port() {
        String value = System.getenv(HelperProtocol.ENV_PORT);
        if (value != null) {
            try {
                int port = Integer.parseInt(value);
                if (port > 1024 && port < 65536) {
                    return port;
                }
            } catch (NumberFormatException e) {
                // Falls through to the default.
            }
        }
        return HelperProtocol.DEFAULT_PORT;
    }

    /** An update or uninstall replaces the APK this process was started from. */
    private static void exitWhenApkIsGone() {
        String classpath = System.getenv("CLASSPATH");
        if (classpath == null) {
            return;
        }
        File apk = new File(classpath);
        while (true) {
            try {
                Thread.sleep(APK_CHECK_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
            if (!apk.exists()) {
                Logx.i("helper stopping: app package changed");
                System.exit(0);
            }
        }
    }

    private void acceptLoop(ServerSocket server) {
        while (true) {
            Socket client;
            try {
                client = server.accept();
            } catch (IOException e) {
                Logx.w("helper stopping: accept failed", e);
                System.exit(1);
                return;
            }
            if (!slots.tryAcquire()) {
                closeQuietly(client);
                continue;
            }
            Thread worker = new Thread(() -> {
                try {
                    serve(client);
                } finally {
                    closeQuietly(client);
                    slots.release();
                }
            }, "budhop-client");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private void serve(Socket client) {
        try {
            client.setSoTimeout(READ_TIMEOUT_MS);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();

            String appNonce = HelperProtocol.parseHello(HelperClient.readLine(in));
            if (appNonce == null) {
                write(out, HelperProtocol.formatResponse(Response.error(Error.MALFORMED)));
                return;
            }
            String helperNonce = HelperProtocol.newNonce();
            write(out, HelperProtocol.formatProof(key, appNonce, helperNonce));

            HelperProtocol.Parsed parsed =
                    HelperProtocol.parseRequest(HelperClient.readLine(in), key, appNonce, helperNonce);
            Response response = parsed.error != null
                    ? Response.error(parsed.error)
                    : handle(parsed.request);
            write(out, HelperProtocol.formatResponse(response));
        } catch (IOException e) {
            // A client that stalls or hangs up gets no answer.
        }
    }

    private static void write(OutputStream out, String line) throws IOException {
        out.write(line.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private Response handle(HelperProtocol.Request request) {
        switch (request.command) {
            case PING:
                return Response.ok(BuildConfig.VERSION_CODE);
            case CONNECT:
                return act(request.address, "connect");
            case DISCONNECT:
                return act(request.address, "disconnect");
            default:
                return Response.error(Error.UNKNOWN_COMMAND);
        }
    }

    private Response act(String address, String method) {
        try {
            if (!adapter.isEnabled()) {
                return Response.error(Error.BLUETOOTH_UNAVAILABLE);
            }
            BluetoothDevice device = bonded(address);
            if (device == null) {
                return Response.error(Error.NOT_BONDED);
            }
            // BluetoothDevice.connect()/disconnect(): every enabled audio
            // profile at once, as tapping the device in Bluetooth settings does.
            Object status = BluetoothDevice.class.getMethod(method).invoke(device);
            Logx.i("helper request done", "action", method, "status", status);
            return Integer.valueOf(STATUS_SUCCESS).equals(status)
                    ? Response.ok(STATUS_SUCCESS)
                    : Response.error(Error.REFUSED);
        } catch (InvocationTargetException e) {
            Logx.w("helper request failed", e.getCause(), "action", method);
            return Response.error(Error.REFUSED);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Logx.w("helper request failed", e, "action", method);
            return Response.error(Error.REFUSED);
        }
    }

    private BluetoothDevice bonded(String address) {
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            if (device.getAddress().equalsIgnoreCase(address)) {
                return device;
            }
        }
        return null;
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Nothing to do about a socket that will not close.
        }
    }
}
