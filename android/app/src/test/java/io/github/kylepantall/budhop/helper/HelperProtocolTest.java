package io.github.kylepantall.budhop.helper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import io.github.kylepantall.budhop.helper.HelperProtocol.Command;
import io.github.kylepantall.budhop.helper.HelperProtocol.Error;
import io.github.kylepantall.budhop.helper.HelperProtocol.Parsed;
import io.github.kylepantall.budhop.helper.HelperProtocol.Response;

public class HelperProtocolTest {

    private static final String KEY = repeat("ab", 32);
    private static final String OTHER_KEY = repeat("cd", 32);
    private static final String APP_NONCE = repeat("01", 16);
    private static final String HELPER_NONCE = repeat("02", 16);
    private static final String OTHER_NONCE = repeat("03", 16);
    private static final String ADDRESS = "AA:BB:CC:DD:EE:FF";

    private static String repeat(String s, int times) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++) {
            out.append(s);
        }
        return out.toString();
    }

    /** A formatted line as the other side reads it: without its newline. */
    private static String strip(String line) {
        assertTrue(line.endsWith("\n"));
        return line.substring(0, line.length() - 1);
    }

    private static String request(String key, Command command, String address) {
        return strip(HelperProtocol.formatRequest(key, APP_NONCE, HELPER_NONCE, command, address));
    }

    private static Parsed parse(String line) {
        return HelperProtocol.parseRequest(line, KEY, APP_NONCE, HELPER_NONCE);
    }

    private static void assertRejected(Error error, String line) {
        Parsed parsed = parse(line);
        assertNull(parsed.request);
        assertEquals(error, parsed.error);
    }

    // Hello.

    @Test
    public void aHelloCarriesTheAppNonce() {
        assertEquals(APP_NONCE, HelperProtocol.parseHello(strip(HelperProtocol.formatHello(APP_NONCE))));
    }

    @Test
    public void anythingElseIsNotAHello() {
        assertNull(HelperProtocol.parseHello(null));
        assertNull(HelperProtocol.parseHello(""));
        assertNull(HelperProtocol.parseHello("HELLO"));
        assertNull(HelperProtocol.parseHello("HELLO short"));
        assertNull(HelperProtocol.parseHello("HELLO " + APP_NONCE + " extra"));
        assertNull(HelperProtocol.parseHello("PING " + APP_NONCE));
        assertNull(HelperProtocol.parseHello("HELLO " + APP_NONCE.toUpperCase().replace('0', 'A')));
    }

    // The helper's proof.

    @Test
    public void aHelperWithTheKeyIsTrusted() {
        String proof = strip(HelperProtocol.formatProof(KEY, APP_NONCE, HELPER_NONCE));
        assertEquals(HELPER_NONCE, HelperProtocol.verifyProof(proof, KEY, APP_NONCE));
    }

    @Test
    public void aHelperWithAnotherKeyIsNotTrusted() {
        String proof = strip(HelperProtocol.formatProof(OTHER_KEY, APP_NONCE, HELPER_NONCE));
        assertNull(HelperProtocol.verifyProof(proof, KEY, APP_NONCE));
    }

    @Test
    public void aProofForAnotherConnectionIsNotTrusted() {
        String proof = strip(HelperProtocol.formatProof(KEY, OTHER_NONCE, HELPER_NONCE));
        assertNull(HelperProtocol.verifyProof(proof, KEY, APP_NONCE));
    }

    @Test
    public void silenceOrGarbageIsNotAProof() {
        assertNull(HelperProtocol.verifyProof(null, KEY, APP_NONCE));
        assertNull(HelperProtocol.verifyProof("", KEY, APP_NONCE));
        assertNull(HelperProtocol.verifyProof("OK 1", KEY, APP_NONCE));
        assertNull(HelperProtocol.verifyProof(HELPER_NONCE, KEY, APP_NONCE));
        assertNull(HelperProtocol.verifyProof(HELPER_NONCE + " ", KEY, APP_NONCE));
    }

    @Test
    public void theProofDoesNotContainTheKey() {
        assertFalse(HelperProtocol.formatProof(KEY, APP_NONCE, HELPER_NONCE).contains(KEY));
        assertFalse(HelperProtocol.formatRequest(KEY, APP_NONCE, HELPER_NONCE, Command.CONNECT, ADDRESS)
                .contains(KEY));
    }

    // Requests.

    @Test
    public void aSignedConnectParsesBack() {
        Parsed parsed = parse(request(KEY, Command.CONNECT, ADDRESS));
        assertNull(parsed.error);
        assertNotNull(parsed.request);
        assertEquals(Command.CONNECT, parsed.request.command);
        assertEquals(ADDRESS, parsed.request.address);
    }

    @Test
    public void aSignedPingParsesBackWithoutAnAddress() {
        Parsed parsed = parse(request(KEY, Command.PING, null));
        assertNull(parsed.error);
        assertEquals(Command.PING, parsed.request.command);
        assertNull(parsed.request.address);
    }

    @Test
    public void aRequestSignedWithAnotherKeyIsRefused() {
        assertRejected(Error.UNAUTHORIZED, request(OTHER_KEY, Command.CONNECT, ADDRESS));
    }

    @Test
    public void aRequestRecordedOnAnotherConnectionIsRefused() {
        String recorded = strip(HelperProtocol.formatRequest(KEY, APP_NONCE, OTHER_NONCE, Command.CONNECT, ADDRESS));
        assertRejected(Error.UNAUTHORIZED, recorded);
    }

    @Test
    public void aSignatureDoesNotCarryOverToAnotherCommand() {
        String connect = request(KEY, Command.CONNECT, ADDRESS);
        String signature = connect.substring(connect.lastIndexOf(' ') + 1);
        assertRejected(Error.UNAUTHORIZED, "DISCONNECT " + ADDRESS + " " + signature);
    }

    @Test
    public void theHelpersProofCannotBeUsedAsARequestSignature() {
        String proof = strip(HelperProtocol.formatProof(KEY, APP_NONCE, HELPER_NONCE));
        String proofMac = proof.substring(proof.lastIndexOf(' ') + 1);
        assertRejected(Error.UNAUTHORIZED, HELPER_NONCE + " " + proofMac);
        assertRejected(Error.UNAUTHORIZED, "PING " + proofMac);
    }

    @Test
    public void unsignedLinesAreRefusedBeforeTheCommandIsLookedAt() {
        assertRejected(Error.UNAUTHORIZED, "");
        assertRejected(Error.UNAUTHORIZED, "PING");
        assertRejected(Error.UNAUTHORIZED, "NOT_A_COMMAND " + repeat("00", 32));
        assertRejected(Error.UNAUTHORIZED, "CONNECT " + ADDRESS + " ");
    }

    @Test
    public void aSignedButMalformedAddressIsRefused() {
        assertRejected(Error.BAD_ADDRESS, request(KEY, Command.CONNECT, "X"));
        assertRejected(Error.BAD_ADDRESS, request(KEY, Command.CONNECT, "aa:bb:cc:dd:ee:ff"));
    }

    @Test
    public void aHelperWithoutAValidKeyAcceptsNothing() {
        Parsed parsed = HelperProtocol.parseRequest(request(KEY, Command.PING, null), "", APP_NONCE, HELPER_NONCE);
        assertNull(parsed.request);
        assertNotNull(parsed.error);
        assertRejected(Error.MALFORMED, null);
    }

    // Keys, nonces and addresses.

    @Test
    public void keysAreSixtyFourLowercaseHexCharacters() {
        assertTrue(HelperProtocol.isKey(KEY));
        assertTrue(HelperProtocol.isKey(HelperProtocol.newKey()));
        assertFalse(HelperProtocol.isKey(KEY.toUpperCase()));
        assertFalse(HelperProtocol.isKey(KEY + "a"));
        assertFalse(HelperProtocol.isKey(null));
    }

    @Test
    public void freshKeysAndNoncesDiffer() {
        assertNotEquals(HelperProtocol.newKey(), HelperProtocol.newKey());
        assertNotEquals(HelperProtocol.newNonce(), HelperProtocol.newNonce());
        assertTrue(HelperProtocol.isNonce(HelperProtocol.newNonce()));
    }

    @Test
    public void onlyAWellFormedAddressIsOne() {
        assertTrue(HelperProtocol.isAddress(ADDRESS));
        assertFalse(HelperProtocol.isAddress("aa:bb:cc:dd:ee:ff"));
        assertFalse(HelperProtocol.isAddress("AA:BB:CC:DD:EE"));
        assertFalse(HelperProtocol.isAddress(";reboot"));
        assertFalse(HelperProtocol.isAddress(""));
        assertFalse(HelperProtocol.isAddress(null));
    }

    // Responses.

    @Test
    public void responsesRoundTrip() {
        Response ok = HelperProtocol.parseResponse(strip(HelperProtocol.formatResponse(Response.ok(7))));
        assertTrue(ok.ok);
        assertEquals(7, ok.value);

        Response refused = HelperProtocol.parseResponse(
                strip(HelperProtocol.formatResponse(Response.error(Error.NOT_BONDED))));
        assertFalse(refused.ok);
        assertEquals(Error.NOT_BONDED, refused.error);
    }

    @Test
    public void noAnswerAndGarbageAreErrors() {
        assertEquals(Error.UNREACHABLE, HelperProtocol.parseResponse(null).error);
        assertEquals(Error.MALFORMED, HelperProtocol.parseResponse("OK").error);
        assertEquals(Error.MALFORMED, HelperProtocol.parseResponse("OK seven").error);
        assertEquals(Error.MALFORMED, HelperProtocol.parseResponse("ERR SOMETHING_NEW").error);
    }
}
