package kr.magi.mirror.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

/**
 * Six-digit short authentication string (SAS) confirmation, run inside the mutually authenticated TLS
 * session before any video is encoded, sent or decoded (Q-1214-C70).
 *
 * Fixed commit-reveal order: receiver sends C=SHA-256("GBM-SAS-v1-commit"||nR); sender sends nS;
 * receiver reveals nR; sender recomputes C. SAS = first four bytes (big-endian, unsigned) of
 * SHA-256("GBM-SAS-v1"||fpSender||fpReceiver||nS||nR) mod 1,000,000, zero-padded to six digits.
 * Both users must press [일치] and each side must receive the other's confirmation before video starts.
 * Any order violation, duplicate, bad length, mismatch, cancel, timeout or disconnect ends the session.
 */
public final class SasPairing {
    public enum Role { SENDER, RECEIVER }
    public enum State { AWAIT_COMMIT, AWAIT_NONCE, AWAIT_REVEAL, COMPARE, VERIFIED, FAILED }

    public static final int MAGIC = 0x47425341;
    public static final int COMMIT = 1, NONCE = 2, REVEAL = 3, CONFIRM = 4;
    public static final int RANDOM_BYTES = 32, FINGERPRINT_BYTES = 32;
    public static final long TIMEOUT_MS = 120000;
    private static final byte[] COMMIT_LABEL = "GBM-SAS-v1-commit".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SAS_LABEL = "GBM-SAS-v1".getBytes(StandardCharsets.US_ASCII);

    public static final class Message {
        public final int type;
        final byte[] body;
        public Message(int type, byte[] body) { this.type = type; this.body = body.clone(); }
    }

    /** Terminal: a pairing failure never retries and always ends the session. */
    public static final class PairingException extends IOException {
        public PairingException(String reason) { super(reason); }
    }

    private final Role role;
    private final SecureRandom random;
    private final long deadline;
    private byte[] senderFingerprint, receiverFingerprint, receiverNonce, senderNonce, commitment;
    private State state;
    private String sas, failure;
    private boolean localConfirmed, peerConfirmed;

    public SasPairing(Role role, byte[] ownFingerprint, byte[] peerFingerprint, long nowMillis, SecureRandom random) {
        this(role, ownFingerprint, peerFingerprint, nowMillis, random, TIMEOUT_MS);
    }

    SasPairing(Role role, byte[] ownFingerprint, byte[] peerFingerprint, long nowMillis, SecureRandom random, long timeoutMillis) {
        if (ownFingerprint == null || peerFingerprint == null
                || ownFingerprint.length != FINGERPRINT_BYTES || peerFingerprint.length != FINGERPRINT_BYTES) {
            throw new IllegalArgumentException("Fingerprints must be SHA-256 digests");
        }
        this.role = role;
        this.random = random;
        this.deadline = nowMillis + timeoutMillis;
        senderFingerprint = (role == Role.SENDER ? ownFingerprint : peerFingerprint).clone();
        receiverFingerprint = (role == Role.SENDER ? peerFingerprint : ownFingerprint).clone();
        state = role == Role.SENDER ? State.AWAIT_COMMIT : State.AWAIT_NONCE;
    }

    /** The receiver opens with its commitment; the sender sends nothing first. */
    public synchronized Message start(long nowMillis) throws PairingException {
        checkTime(nowMillis);
        if (role == Role.SENDER) return null;
        if (receiverNonce != null) throw fail("DUPLICATE_START");
        receiverNonce = new byte[RANDOM_BYTES];
        random.nextBytes(receiverNonce);
        return new Message(COMMIT, commit(receiverNonce));
    }

    public synchronized Message receive(Message message, long nowMillis) throws PairingException {
        checkTime(nowMillis);
        if (message == null) throw fail("NO_MESSAGE");
        int expectedLength = message.type == CONFIRM ? 1 : RANDOM_BYTES;
        if (message.body.length != expectedLength) throw fail("BAD_LENGTH");
        switch (state) {
            case AWAIT_COMMIT:
                if (message.type != COMMIT) throw fail("ORDER");
                commitment = message.body.clone();
                senderNonce = new byte[RANDOM_BYTES];
                random.nextBytes(senderNonce);
                state = State.AWAIT_REVEAL;
                return new Message(NONCE, senderNonce);
            case AWAIT_NONCE:
                if (message.type != NONCE || receiverNonce == null) throw fail("ORDER");
                senderNonce = message.body.clone();
                sas = compute(senderFingerprint, receiverFingerprint, senderNonce, receiverNonce);
                state = State.COMPARE;
                return new Message(REVEAL, receiverNonce);
            case AWAIT_REVEAL:
                if (message.type != REVEAL) throw fail("ORDER");
                if (!MessageDigest.isEqual(commitment, commit(message.body))) throw fail("COMMIT_MISMATCH");
                receiverNonce = message.body.clone();
                sas = compute(senderFingerprint, receiverFingerprint, senderNonce, receiverNonce);
                state = State.COMPARE;
                return null;
            case COMPARE:
                if (message.type != CONFIRM || peerConfirmed) throw fail("ORDER");
                if (message.body[0] == 0) throw fail("PEER_MISMATCH");
                if (message.body[0] != 1) throw fail("BAD_CONFIRM");
                peerConfirmed = true;
                settle();
                return null;
            default:
                throw fail("ORDER");
        }
    }

    /** Local [일치]/[불일치]. A mismatch returns the message to send and leaves the pairing FAILED. */
    public synchronized Message decide(boolean match, long nowMillis) throws PairingException {
        checkTime(nowMillis);
        if (state != State.COMPARE || localConfirmed) throw fail("ORDER");
        if (!match) {
            fail("LOCAL_MISMATCH");
            return new Message(CONFIRM, new byte[]{0});
        }
        localConfirmed = true;
        settle();
        return new Message(CONFIRM, new byte[]{1});
    }

    public synchronized void cancel(String reason) { if (state != State.FAILED) fail(reason); }

    /** Returns true and fails the pairing once the 120-second window is over. */
    public synchronized boolean expired(long nowMillis) {
        if (state == State.VERIFIED || state == State.FAILED) return state == State.FAILED;
        if (nowMillis <= deadline) return false;
        fail("TIMEOUT");
        return true;
    }

    public synchronized long remaining(long nowMillis) { return Math.max(0, deadline - nowMillis); }
    public synchronized String sas() { return sas; }
    public synchronized State state() { return state; }
    public synchronized String failure() { return failure; }
    /** Video may start only when this is true. */
    public synchronized boolean verified() { return state == State.VERIFIED; }
    public synchronized boolean localConfirmed() { return localConfirmed; }
    public synchronized boolean peerConfirmed() { return peerConfirmed; }
    synchronized boolean secretsCleared() { return receiverNonce == null && senderNonce == null && commitment == null; }

    private void settle() {
        if (localConfirmed && peerConfirmed) {
            state = State.VERIFIED;
            wipe();
        }
    }

    private void checkTime(long nowMillis) throws PairingException {
        if (state == State.FAILED) throw new PairingException(failure);
        if (state == State.VERIFIED) throw fail("ALREADY_VERIFIED");
        if (nowMillis > deadline) throw fail("TIMEOUT");
    }

    private PairingException fail(String reason) {
        state = State.FAILED;
        failure = reason;
        sas = null;
        wipe();
        return new PairingException(reason);
    }

    private void wipe() {
        for (byte[] value : new byte[][]{receiverNonce, senderNonce, commitment}) if (value != null) Arrays.fill(value, (byte) 0);
        receiverNonce = senderNonce = commitment = null;
    }

    static byte[] commit(byte[] receiverNonce) {
        MessageDigest digest = sha256();
        digest.update(COMMIT_LABEL);
        digest.update(receiverNonce);
        return digest.digest();
    }

    public static String compute(byte[] senderFingerprint, byte[] receiverFingerprint, byte[] senderNonce, byte[] receiverNonce) {
        MessageDigest digest = sha256();
        digest.update(SAS_LABEL);
        digest.update(senderFingerprint);
        digest.update(receiverFingerprint);
        digest.update(senderNonce);
        digest.update(receiverNonce);
        byte[] value = digest.digest();
        long head = ((value[0] & 0xffL) << 24) | ((value[1] & 0xffL) << 16) | ((value[2] & 0xffL) << 8) | (value[3] & 0xffL);
        return format(head);
    }

    public static String format(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative SAS input");
        return String.format(Locale.ROOT, "%06d", value % 1000000L);
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    public static void write(DataOutputStream output, Message message) throws IOException {
        output.writeInt(MAGIC);
        output.writeByte(message.type);
        output.writeShort(message.body.length);
        output.write(message.body);
        output.flush();
    }

    /** Strict framing: unknown magic, type or length is a terminal pairing failure. */
    public static Message read(DataInputStream input) throws IOException {
        if (input.readInt() != MAGIC) throw new PairingException("BAD_FRAMING");
        int type = input.readUnsignedByte();
        int length = input.readUnsignedShort();
        if (type < COMMIT || type > CONFIRM) throw new PairingException("BAD_TYPE");
        if (length != (type == CONFIRM ? 1 : RANDOM_BYTES)) throw new PairingException("BAD_LENGTH");
        byte[] body = new byte[length];
        input.readFully(body);
        return new Message(type, body);
    }
}
