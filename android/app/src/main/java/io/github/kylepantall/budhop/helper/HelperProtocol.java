package io.github.kylepantall.budhop.helper;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The line protocol between the app and its helper.
 *
 * The helper runs as the adb shell user and listens on a loopback port. Any
 * app on the phone can open that port, and any app can listen on it while
 * the helper is not running. So each side proves it holds the shared key
 * before the other trusts it, and the key itself is never sent:
 *
 *   app:     HELLO <app-nonce>
 *   helper:  <helper-nonce> <mac("S", app-nonce, helper-nonce)>
 *   app:     <COMMAND> [<address>] <mac("C", app-nonce, helper-nonce, "<COMMAND> [<address>]")>
 *   helper:  OK <number>   or   ERR <ERROR>
 *
 * The app sends nothing after HELLO unless the helper's proof checks out, so
 * an impostor on the port learns neither the key nor the buds' address. The
 * nonces are fresh per connection, so a recorded exchange cannot be replayed.
 */
public final class HelperProtocol {

    public static final int DEFAULT_PORT = 47633;
    /** Longest line either side reads before giving up on it. */
    public static final int MAX_LINE_BYTES = 160;
    public static final int KEY_HEX_LENGTH = 64;
    public static final int NONCE_HEX_LENGTH = 32;

    public static final String ENV_KEY = "BUDHOP_KEY";
    public static final String ENV_PORT = "BUDHOP_PORT";
    public static final String PROCESS_NAME = "budhop_helper";

    private static final String HELLO = "HELLO";
    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{" + KEY_HEX_LENGTH + "}");
    private static final Pattern NONCE = Pattern.compile("[0-9a-f]{" + NONCE_HEX_LENGTH + "}");
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-F]{2}(:[0-9A-F]{2}){5}");
    private static final SecureRandom RANDOM = new SecureRandom();

    public enum Command {
        /** Answers with the helper's app version, so the app can spot a stale helper. */
        PING(false),
        CONNECT(true),
        DISCONNECT(true);

        public final boolean needsAddress;

        Command(boolean needsAddress) {
            this.needsAddress = needsAddress;
        }
    }

    public enum Error {
        MALFORMED,
        UNAUTHORIZED,
        UNKNOWN_COMMAND,
        BAD_ADDRESS,
        NOT_BONDED,
        BLUETOOTH_UNAVAILABLE,
        REFUSED,
        /** Client side only: nothing answered on the port. */
        UNREACHABLE,
        /** Client side only: something answered that does not hold the key. */
        UNTRUSTED
    }

    public static final class Request {
        public final Command command;
        /** Null for commands that take none. */
        public final String address;

        Request(Command command, String address) {
            this.command = command;
            this.address = address;
        }
    }

    /** Exactly one of {@link #request} and {@link #error} is set. */
    public static final class Parsed {
        public final Request request;
        public final Error error;

        private Parsed(Request request, Error error) {
            this.request = request;
            this.error = error;
        }
    }

    public static final class Response {
        public final boolean ok;
        public final int value;
        public final Error error;

        private Response(boolean ok, int value, Error error) {
            this.ok = ok;
            this.value = value;
            this.error = error;
        }

        public static Response ok(int value) {
            return new Response(true, value, null);
        }

        public static Response error(Error error) {
            return new Response(false, 0, error);
        }
    }

    private HelperProtocol() {}

    public static boolean isKey(String value) {
        return value != null && KEY.matcher(value).matches();
    }

    public static boolean isNonce(String value) {
        return value != null && NONCE.matcher(value).matches();
    }

    public static boolean isAddress(String value) {
        return value != null && ADDRESS.matcher(value).matches();
    }

    public static String newKey() {
        return randomHex(KEY_HEX_LENGTH / 2);
    }

    public static String newNonce() {
        return randomHex(NONCE_HEX_LENGTH / 2);
    }

    // Step 1: the app says hello.

    public static String formatHello(String appNonce) {
        return HELLO + " " + appNonce + "\n";
    }

    /** Returns the app's nonce, or null if the line is not a hello. */
    public static String parseHello(String line) {
        if (line == null) {
            return null;
        }
        String[] parts = line.split(" ", -1);
        return parts.length == 2 && parts[0].equals(HELLO) && isNonce(parts[1]) ? parts[1] : null;
    }

    // Step 2: the helper proves it holds the key.

    public static String formatProof(String key, String appNonce, String helperNonce) {
        return helperNonce + " " + mac(key, "S", appNonce, helperNonce) + "\n";
    }

    /** Returns the helper's nonce if its proof is valid, or null. */
    public static String verifyProof(String line, String key, String appNonce) {
        if (line == null || !isKey(key) || !isNonce(appNonce)) {
            return null;
        }
        String[] parts = line.split(" ", -1);
        if (parts.length != 2 || !isNonce(parts[0])) {
            return null;
        }
        return same(parts[1], mac(key, "S", appNonce, parts[0])) ? parts[0] : null;
    }

    // Step 3: the app sends a command, signed for this connection.

    public static String formatRequest(String key, String appNonce, String helperNonce,
            Command command, String address) {
        String body = command.needsAddress ? command.name() + " " + address : command.name();
        return body + " " + mac(key, "C", appNonce, helperNonce, body) + "\n";
    }

    /**
     * Parses one request line (without its newline). The signature is
     * checked before anything else, so a caller without the key learns
     * nothing about which commands or addresses are valid.
     */
    public static Parsed parseRequest(String line, String key, String appNonce, String helperNonce) {
        if (line == null || !isKey(key) || !isNonce(appNonce) || !isNonce(helperNonce)) {
            return failed(Error.MALFORMED);
        }
        int split = line.lastIndexOf(' ');
        String body = split < 0 ? "" : line.substring(0, split);
        String signature = line.substring(split + 1);
        if (!same(signature, mac(key, "C", appNonce, helperNonce, body))) {
            return failed(Error.UNAUTHORIZED);
        }
        String[] parts = body.split(" ", -1);
        Command command;
        try {
            command = Command.valueOf(parts[0]);
        } catch (IllegalArgumentException e) {
            return failed(Error.UNKNOWN_COMMAND);
        }
        if (!command.needsAddress) {
            return parts.length == 1
                    ? new Parsed(new Request(command, null), null)
                    : failed(Error.MALFORMED);
        }
        if (parts.length != 2) {
            return failed(Error.MALFORMED);
        }
        if (!isAddress(parts[1])) {
            return failed(Error.BAD_ADDRESS);
        }
        return new Parsed(new Request(command, parts[1]), null);
    }

    // Step 4: the helper answers.

    public static String formatResponse(Response response) {
        return response.ok ? "OK " + response.value + "\n" : "ERR " + response.error.name() + "\n";
    }

    public static Response parseResponse(String line) {
        if (line == null) {
            return Response.error(Error.UNREACHABLE);
        }
        String[] parts = line.split(" ", -1);
        if (parts.length != 2) {
            return Response.error(Error.MALFORMED);
        }
        try {
            if (parts[0].equals("OK")) {
                return Response.ok(Integer.parseInt(parts[1]));
            }
            if (parts[0].equals("ERR")) {
                return Response.error(Error.valueOf(parts[1]));
            }
        } catch (IllegalArgumentException e) {
            // Falls through: a number or error name this version does not know.
        }
        return Response.error(Error.MALFORMED);
    }

    /**
     * The label keeps a proof from being reused as a request signature. The
     * fields before the last are fixed-format hex, so joining them with a
     * separator cannot make two different inputs look alike.
     */
    private static String mac(String key, String label, String... fields) {
        try {
            Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), MAC_ALGORITHM));
            mac.update(label.getBytes(StandardCharsets.UTF_8));
            for (String field : fields) {
                mac.update((byte) '|');
                mac.update(field.getBytes(StandardCharsets.UTF_8));
            }
            return hex(mac.doFinal());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Compares in constant time, so response timing does not leak a valid signature. */
    private static boolean same(String given, String expected) {
        return MessageDigest.isEqual(
                given.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    private static String randomHex(int bytes) {
        byte[] random = new byte[bytes];
        RANDOM.nextBytes(random);
        return hex(random);
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return out.toString();
    }

    private static Parsed failed(Error error) {
        return new Parsed(null, error);
    }
}
