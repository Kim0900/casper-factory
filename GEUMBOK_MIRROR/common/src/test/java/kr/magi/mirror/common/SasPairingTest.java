package kr.magi.mirror.common;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.*;
import javax.net.ssl.SSLSocket;

public class SasPairingTest {
    private static final long T0 = 1000;
    private final SecureRandom random = new SecureRandom();

    private static byte[] fp(int seed) { byte[] value = new byte[32]; java.util.Arrays.fill(value, (byte) seed); return value; }

    private SasPairing[] compareStage(byte[] fpSender, byte[] fpReceiver) throws Exception {
        SasPairing sender = new SasPairing(SasPairing.Role.SENDER, fpSender, fpReceiver, T0, random);
        SasPairing receiver = new SasPairing(SasPairing.Role.RECEIVER, fpReceiver, fpSender, T0, random);
        assertNull(sender.start(T0));
        SasPairing.Message commit = receiver.start(T0);
        SasPairing.Message nonce = sender.receive(commit, T0);
        SasPairing.Message reveal = receiver.receive(nonce, T0);
        assertNull(sender.receive(reveal, T0));
        return new SasPairing[]{sender, receiver};
    }

    @Test public void sameInputsGiveSameSixDigitCodeOnBothSides() throws Exception {
        SasPairing[] pair = compareStage(fp(1), fp(2));
        assertNotNull(pair[0].sas());
        assertEquals(pair[0].sas(), pair[1].sas());
        assertTrue(pair[0].sas().matches("[0-9]{6}"));
        assertEquals(SasPairing.compute(fp(1), fp(2), fp(3), fp(4)), SasPairing.compute(fp(1), fp(2), fp(3), fp(4)));
    }

    @Test public void zeroPaddingAndModulo() {
        assertEquals("000042", SasPairing.format(42));
        assertEquals("000000", SasPairing.format(1000000));
        assertEquals("967295", SasPairing.format(0xffffffffL));
    }

    @Test public void sasMatchesSpecifiedFormula() throws Exception {
        byte[] nS = fp(5), nR = fp(6);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update("GBM-SAS-v1".getBytes("US-ASCII"));
        digest.update(fp(1)); digest.update(fp(2)); digest.update(nS); digest.update(nR);
        byte[] d = digest.digest();
        long head = ((d[0] & 0xffL) << 24) | ((d[1] & 0xffL) << 16) | ((d[2] & 0xffL) << 8) | (d[3] & 0xffL);
        assertEquals(String.format(java.util.Locale.ROOT, "%06d", head % 1000000), SasPairing.compute(fp(1), fp(2), nS, nR));
    }

    @Test public void swappedNonceAfterCommitEndsSession() throws Exception {
        SasPairing sender = new SasPairing(SasPairing.Role.SENDER, fp(1), fp(2), T0, random);
        SasPairing receiver = new SasPairing(SasPairing.Role.RECEIVER, fp(2), fp(1), T0, random);
        SasPairing.Message nonce = sender.receive(receiver.start(T0), T0);
        receiver.receive(nonce, T0);
        byte[] forged = new byte[32]; random.nextBytes(forged);
        try { sender.receive(new SasPairing.Message(SasPairing.REVEAL, forged), T0); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("COMMIT_MISMATCH", expected.getMessage()); }
        assertEquals(SasPairing.State.FAILED, sender.state());
        assertNull(sender.sas());
        assertTrue(sender.secretsCleared());
    }

    @Test public void oneSidedConfirmationNeverStartsVideo() throws Exception {
        SasPairing[] pair = compareStage(fp(1), fp(2));
        SasPairing.Message confirm = pair[0].decide(true, T0);
        assertFalse(pair[0].verified());
        pair[1].receive(confirm, T0);
        assertFalse("receiver user has not pressed 일치", pair[1].verified());
        assertTrue(pair[1].peerConfirmed());
        // Receiver presses 일치 but the sender has not yet received it.
        SasPairing.Message back = pair[1].decide(true, T0);
        assertTrue(pair[1].verified());
        assertFalse(pair[0].verified());
        pair[0].receive(back, T0);
        assertTrue(pair[0].verified());
        assertTrue(pair[0].secretsCleared() && pair[1].secretsCleared());
    }

    @Test public void localMismatchEndsAndDiscards() throws Exception {
        SasPairing[] pair = compareStage(fp(1), fp(2));
        SasPairing.Message no = pair[0].decide(false, T0);
        assertEquals(SasPairing.State.FAILED, pair[0].state());
        assertTrue(pair[0].secretsCleared());
        try { pair[1].receive(no, T0); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("PEER_MISMATCH", expected.getMessage()); }
        assertTrue(pair[1].secretsCleared());
        assertFalse(pair[1].verified());
    }

    @Test public void cancelEndsAndDiscards() throws Exception {
        SasPairing[] pair = compareStage(fp(1), fp(2));
        pair[0].cancel("CANCELLED");
        assertEquals(SasPairing.State.FAILED, pair[0].state());
        assertTrue(pair[0].secretsCleared());
        try { pair[0].decide(true, T0); fail(); } catch (SasPairing.PairingException expected) { }
        assertFalse(pair[0].verified());
    }

    @Test public void timeoutAfter120SecondsEndsAndDiscards() throws Exception {
        SasPairing[] pair = compareStage(fp(1), fp(2));
        assertFalse(pair[0].expired(T0 + 120000));
        assertTrue(pair[0].expired(T0 + 120001));
        assertTrue(pair[0].secretsCleared());
        try { pair[1].decide(true, T0 + 120001); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("TIMEOUT", expected.getMessage()); }
        assertFalse(pair[1].verified());
    }

    @Test public void revealBeforeCommitEndsSession() throws Exception {
        SasPairing sender = new SasPairing(SasPairing.Role.SENDER, fp(1), fp(2), T0, random);
        try { sender.receive(new SasPairing.Message(SasPairing.REVEAL, fp(9)), T0); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("ORDER", expected.getMessage()); }
    }

    @Test public void duplicateMessagesEndSession() throws Exception {
        SasPairing sender = new SasPairing(SasPairing.Role.SENDER, fp(1), fp(2), T0, random);
        SasPairing receiver = new SasPairing(SasPairing.Role.RECEIVER, fp(2), fp(1), T0, random);
        SasPairing.Message commit = receiver.start(T0);
        sender.receive(commit, T0);
        try { sender.receive(commit, T0); fail(); } catch (SasPairing.PairingException expected) { }
        SasPairing[] pair = compareStage(fp(1), fp(2));
        SasPairing.Message yes = pair[1].decide(true, T0);
        pair[0].receive(yes, T0);
        try { pair[0].receive(yes, T0); fail(); } catch (SasPairing.PairingException expected) { }
        assertFalse(pair[0].verified());
        SasPairing[] again = compareStage(fp(1), fp(2));
        again[0].decide(true, T0);
        try { again[0].decide(true, T0); fail(); } catch (SasPairing.PairingException expected) { }
    }

    @Test public void wrongLengthsEndSession() throws Exception {
        SasPairing sender = new SasPairing(SasPairing.Role.SENDER, fp(1), fp(2), T0, random);
        try { sender.receive(new SasPairing.Message(SasPairing.COMMIT, new byte[31]), T0); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("BAD_LENGTH", expected.getMessage()); }
        SasPairing[] pair = compareStage(fp(1), fp(2));
        try { pair[0].receive(new SasPairing.Message(SasPairing.CONFIRM, new byte[]{1, 1}), T0); fail(); }
        catch (SasPairing.PairingException expected) { }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(SasPairing.MAGIC); out.writeByte(SasPairing.NONCE); out.writeShort(33); out.write(new byte[33]);
        try { SasPairing.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("BAD_LENGTH", expected.getMessage()); }
        bytes.reset(); out.writeInt(Wire.MAGIC); out.writeByte(1); out.writeShort(1); out.write(1);
        try { SasPairing.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))); fail(); }
        catch (SasPairing.PairingException expected) { assertEquals("BAD_FRAMING", expected.getMessage()); }
    }

    @Test public void differentFingerprintsChangeSas() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] nS = fp(7), nR = fp(8), receiver = fp(2);
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            byte[] sender = MessageDigest.getInstance("SHA-256").digest(generator.generateKeyPair().getPublic().getEncoded());
            codes.add(SasPairing.compute(sender, receiver, nS, nR));
        }
        // Birthday bound for 100 draws from 10^6: expected collisions ~0.005; allow at most one.
        assertTrue("collisions=" + (100 - codes.size()), codes.size() >= 99);
        assertNotEquals(SasPairing.compute(fp(1), fp(2), nS, nR), SasPairing.compute(fp(2), fp(1), nS, nR));
    }

    // ---- Over a real TLS loopback with provisional pins: video gate and exchange driver ----

    @Test public void tlsExchangeConfirmsBothThenPinsPeer() throws Exception {
        Result result = runTls(true, true, 5000);
        assertTrue(result.serverVerified && result.clientVerified);
        assertEquals(result.serverCode, result.clientCode);
        assertEquals(result.clientIdentity, result.serverSawClient);
        assertEquals(result.serverIdentity, result.clientSawServer);
        assertEquals(42, result.firstVideoByte);
    }

    @Test public void tlsExchangeOneSidedConfirmTimesOutWithoutVideo() throws Exception {
        Result result = runTls(true, false, 1500);
        assertFalse(result.serverVerified || result.clientVerified);
        assertEquals(-1, result.firstVideoByte);
    }

    @Test public void tlsExchangeMismatchEndsBoth() throws Exception {
        Result result = runTls(false, true, 5000);
        assertFalse(result.serverVerified || result.clientVerified);
        assertEquals(-1, result.firstVideoByte);
    }

    private static final class Result {
        volatile boolean serverVerified, clientVerified;
        volatile String serverCode, clientCode, serverIdentity, clientIdentity, serverSawClient, clientSawServer;
        volatile int firstVideoByte = -1;
    }

    private Result runTls(boolean senderMatch, boolean receiverConfirms, long timeoutMs) throws Exception {
        Result result = new Result();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (TlsIdentity server = new TlsIdentity(); TlsIdentity client = new TlsIdentity();
             ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            result.serverIdentity = server.fingerprint(); result.clientIdentity = client.fingerprint();
            Future<?> serverSide = executor.submit(() -> {
                TlsIdentity.PeerCapture capture = new TlsIdentity.PeerCapture();
                try (Socket raw = listener.accept(); SSLSocket tls = (SSLSocket) server.provisionalContext(capture)
                        .getSocketFactory().createSocket(raw, "127.0.0.1", raw.getPort(), true)) {
                    TlsIdentity.configure(tls, false); tls.setSoTimeout(3000); tls.startHandshake();
                    result.serverSawClient = TlsIdentity.hex(capture.fingerprint());
                    SasPairing pairing = new SasPairing(SasPairing.Role.SENDER, server.fingerprintBytes(), capture.fingerprint(),
                            SasExchange.now(), new SecureRandom(), timeoutMs);
                    SasExchange exchange = new SasExchange();
                    DataOutputStream out = new DataOutputStream(tls.getOutputStream());
                    exchange.run(pairing, tls, new DataInputStream(tls.getInputStream()), out, code -> {
                        result.serverCode = code; exchange.decide(senderMatch);
                    });
                    result.serverVerified = pairing.verified();
                    out.write(42); out.flush();   // stands in for the first video packet
                    tls.setSoTimeout(1000);
                    tls.getInputStream().read();
                } catch (Exception ignored) { }
                return null;
            });
            Future<?> clientSide = executor.submit(() -> {
                TlsIdentity.PeerCapture capture = new TlsIdentity.PeerCapture();
                try (SSLSocket tls = (SSLSocket) client.provisionalContext(capture).getSocketFactory()
                        .createSocket("127.0.0.1", listener.getLocalPort())) {
                    TlsIdentity.configure(tls, true); tls.setSoTimeout(3000); tls.startHandshake();
                    result.clientSawServer = TlsIdentity.hex(capture.fingerprint());
                    SasPairing pairing = new SasPairing(SasPairing.Role.RECEIVER, client.fingerprintBytes(), capture.fingerprint(),
                            SasExchange.now(), new SecureRandom(), timeoutMs);
                    SasExchange exchange = new SasExchange();
                    DataInputStream in = new DataInputStream(tls.getInputStream());
                    exchange.run(pairing, tls, in, new DataOutputStream(tls.getOutputStream()), code -> {
                        result.clientCode = code; if (receiverConfirms) exchange.decide(true);
                    });
                    result.clientVerified = pairing.verified();
                    tls.setSoTimeout(1000);
                    result.firstVideoByte = in.read();
                } catch (Exception ignored) { }
                return null;
            });
            serverSide.get(15, TimeUnit.SECONDS);
            clientSide.get(15, TimeUnit.SECONDS);
        } finally { executor.shutdownNow(); }
        return result;
    }
}
