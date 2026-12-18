package kr.magi.mirror.common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Runs one {@link SasPairing} over a connected stream on the transport thread. UI decisions arrive
 * through {@link #decide(boolean)} from any thread; only the transport thread writes to the socket.
 * Every failure, including a disconnect, is reported as a terminal {@link SasPairing.PairingException}.
 */
public final class SasExchange {
    public interface Listener { void sas(String code); }

    private static final Object MATCH = new Object(), MISMATCH = new Object(), CANCEL = new Object(), PEER_ERROR = new Object();
    private final LinkedBlockingQueue<Object> events = new LinkedBlockingQueue<>();

    public void decide(boolean match) { events.offer(match ? MATCH : MISMATCH); }
    public void cancel() { events.offer(CANCEL); }

    public void run(SasPairing pairing, Socket socket, DataInputStream input, DataOutputStream output,
                    Listener listener) throws SasPairing.PairingException {
        try {
            SasPairing.Message first = pairing.start(now());
            if (first != null) SasPairing.write(output, first);
            while (pairing.state() != SasPairing.State.COMPARE) {
                socket.setSoTimeout((int) Math.max(1, pairing.remaining(now())));
                SasPairing.Message reply = pairing.receive(SasPairing.read(input), now());
                if (reply != null) SasPairing.write(output, reply);
            }
            listener.sas(pairing.sas());
            // Exactly one peer message (its CONFIRM) follows; anything after it belongs to the video protocol.
            socket.setSoTimeout((int) Math.max(1, pairing.remaining(now())) + 1000);
            Thread reader = new Thread(() -> {
                try { events.offer(SasPairing.read(input)); } catch (IOException exception) { events.offer(PEER_ERROR); }
            }, "sas-confirm-reader");
            reader.setDaemon(true);
            reader.start();
            while (!pairing.verified()) {
                Object event = events.poll(Math.max(1, pairing.remaining(now())), TimeUnit.MILLISECONDS);
                if (event == null) {
                    if (pairing.expired(now())) throw new SasPairing.PairingException("TIMEOUT");
                } else if (event == MATCH || event == MISMATCH) {
                    SasPairing.Message reply = pairing.decide(event == MATCH, now());
                    try { SasPairing.write(output, reply); }
                    catch (IOException exception) { pairing.cancel("DISCONNECTED"); }
                    if (pairing.state() == SasPairing.State.FAILED) throw new SasPairing.PairingException(pairing.failure());
                } else if (event == CANCEL) {
                    pairing.cancel("CANCELLED");
                    throw new SasPairing.PairingException("CANCELLED");
                } else if (event == PEER_ERROR) {
                    pairing.cancel("DISCONNECTED");
                    throw new SasPairing.PairingException("DISCONNECTED");
                } else {
                    pairing.receive((SasPairing.Message) event, now());
                }
            }
        } catch (SasPairing.PairingException exception) {
            pairing.cancel(exception.getMessage());
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            pairing.cancel("INTERRUPTED");
            throw new SasPairing.PairingException("INTERRUPTED");
        } catch (IOException | RuntimeException exception) {
            pairing.cancel("DISCONNECTED");
            throw new SasPairing.PairingException("DISCONNECTED");
        }
    }

    public static long now() { return System.nanoTime() / 1000000L; }
}
