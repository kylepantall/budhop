package io.github.kylepantall.budhop.helper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** The app's side of the helper link. Blocking: call it off the main thread. */
public final class HelperClient {

    private static final int CONNECT_TIMEOUT_MS = 500;
    private static final int READ_TIMEOUT_MS = 4000;

    private final String key;
    private final int port;

    public HelperClient(String key, int port) {
        this.key = key;
        this.port = port;
    }

    /** IPv4 loopback, spelled out so both ends agree on the exact address. */
    public static InetAddress loopback() {
        try {
            return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public HelperProtocol.Response send(HelperProtocol.Command command, String address) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(loopback(), port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            String appNonce = HelperProtocol.newNonce();
            write(out, HelperProtocol.formatHello(appNonce));
            String helperNonce = HelperProtocol.verifyProof(readLine(in), key, appNonce);
            if (helperNonce == null) {
                // Whatever is listening does not hold the key: tell it nothing more.
                return HelperProtocol.Response.error(HelperProtocol.Error.UNTRUSTED);
            }
            write(out, HelperProtocol.formatRequest(key, appNonce, helperNonce, command, address));
            return HelperProtocol.parseResponse(readLine(in));
        } catch (IOException e) {
            return HelperProtocol.Response.error(HelperProtocol.Error.UNREACHABLE);
        }
    }

    private static void write(OutputStream out, String line) throws IOException {
        out.write(line.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Returns null for a line that is too long or never finished. */
    public static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                return line.toString(StandardCharsets.UTF_8.name());
            }
            if (line.size() >= HelperProtocol.MAX_LINE_BYTES) {
                return null;
            }
            line.write(b);
        }
        return null;
    }
}
