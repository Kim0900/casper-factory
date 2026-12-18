package kr.magi.mirror.receiver;

import android.os.SystemClock;
import android.view.Surface;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import kr.magi.mirror.common.Diagnostics;
import java.io.DataOutputStream;
import java.security.SecureRandom;
import kr.magi.mirror.common.RetryBudget;
import kr.magi.mirror.common.SasExchange;
import kr.magi.mirror.common.SasPairing;
import kr.magi.mirror.common.SessionTrace;
import kr.magi.mirror.common.SessionTrace.Reason;
import kr.magi.mirror.common.SessionTrace.Stage;
import kr.magi.mirror.common.TlsIdentity;
import kr.magi.mirror.common.WifiRoute;
import kr.magi.mirror.common.Wire;

final class StreamClient implements AutoCloseable {
    interface Listener { void configured(int width,int height); void epoch(long presentationUs); void blackout(); void ended(); }
    private final WifiRoute route;
    private final TlsIdentity identity;
    private volatile String peerPin;
    private final SasExchange.Listener sasListener;
    private volatile SasExchange exchange;
    private final InetAddress peer;
    private final Surface surface;
    private final Diagnostics diagnostics;
    private final SessionTrace trace;
    private final Listener listener;
    private volatile boolean running=true;
    private volatile Socket connection;

    /** peerPin null = six-digit SAS pairing on the first connection; non-null = advanced manual pin (unchanged path). */
    StreamClient(WifiRoute route,TlsIdentity identity,String peerPin,SasExchange.Listener sasListener,InetAddress peer,Surface surface,
                 Diagnostics diagnostics,Listener listener) {
        this.route=route; this.identity=identity; this.peerPin=peerPin; this.sasListener=sasListener; this.peer=peer;
        this.surface=surface; this.diagnostics=diagnostics; this.trace=diagnostics.trace; this.listener=listener;
    }
    void start() { new Thread(this::run,"synthetic-client").start(); }
    void interruptSocket() { closeSocket(); }
    void sasDecision(boolean match) { SasExchange current=exchange; if(current!=null) current.decide(match); }
    private void run() {
        RetryBudget outage=null;
        try {
            while(running&&route.valid()) {
                VideoDecoder decoder=null;
                try {
                    int timeout=outage==null?3500:outage.connectTimeout(SystemClock.elapsedRealtime());
                    trace.enter(Stage.TCP);
                    Socket raw=route.connect(peer,38443,timeout); connection=raw;
                    if(!running) break;
                    trace.ok(Stage.TCP);
                    // A new context forbids TLS session resumption from bypassing a fresh pin check.
                    String pin=peerPin;
                    TlsIdentity.PeerCapture capture=pin==null?new TlsIdentity.PeerCapture():null;
                    SSLContext context=pin==null?identity.provisionalContext(capture):identity.context(pin);
                    SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(raw,peer.getHostAddress(),38443,true);
                    connection=tls; TlsIdentity.configure(tls,true); tls.setSoTimeout(timeout);
                    trace.enter(Stage.TLS);
                    try {tls.startHandshake();} catch(javax.net.ssl.SSLException exception) {
                        if(running) trace.fail(Stage.TLS,SessionTrace.tlsReason(exception));
                        throw new SSLHandshakeException("Peer authentication failed");
                    }
                    if(!running||!route.valid()) break;
                    trace.ok(Stage.TLS);
                    diagnostics.connections++; diagnostics.event(pin==null?"TLS_PROVISIONAL":"TLS_AUTHENTICATED");
                    tls.setSoTimeout(3500);
                    DataInputStream input=new DataInputStream(tls.getInputStream());
                    if(pin==null) {
                        trace.enter(Stage.SAS);
                        byte[] peerFingerprint=capture.fingerprint();
                        if(peerFingerprint==null) throw new SasPairing.PairingException("NO_PEER_IDENTITY");
                        SasPairing pairing=new SasPairing(SasPairing.Role.RECEIVER,identity.fingerprintBytes(),peerFingerprint,
                                SasExchange.now(),new SecureRandom());
                        SasExchange current=new SasExchange(); exchange=current;
                        try { current.run(pairing,tls,input,new DataOutputStream(tls.getOutputStream()),sasListener); }
                        finally { exchange=null; capture.clear(); }
                        if(!running||!route.valid()) break;
                        // Confirmed by both users: the provisional pin becomes this session's pin for reconnects.
                        peerPin=TlsIdentity.hex(peerFingerprint);
                        java.util.Arrays.fill(peerFingerprint,(byte)0);
                        diagnostics.event("SAS_CONFIRMED");
                        trace.ok(Stage.SAS);
                        tls.setSoTimeout(3500);
                    }
                    // No decoder is created and no video is read before the SAS (or manual pin) check above.
                    trace.enter(Stage.CODEC);
                    Wire.Packet config=Wire.read(input);
                    if(config.type!=Wire.CONFIG) throw new Wire.ProtocolException("Unexpected frame sequence");
                    try { decoder=new VideoDecoder(config.data,surface,diagnostics); }
                    catch(Exception exception) { if(running) trace.fail(Stage.CODEC,Reason.CODEC_ERROR); throw exception; }
                    diagnostics.decoderCreations++;
                    trace.ok(Stage.CODEC);
                    trace.enter(Stage.FIRST_FRAME);
                    listener.configured(decoder.width,decoder.height);
                    tls.setSoTimeout(750);
                    boolean needsIdr=true;
                    long lastSequence=-1;
                    while(running&&route.valid()) {
                        Wire.Packet packet=Wire.read(input);
                        if(packet.type!=Wire.FRAME||packet.sequence<=lastSequence) throw new Wire.ProtocolException("Unexpected frame sequence");
                        if(needsIdr&&packet.flags!=1) throw new Wire.ProtocolException("Unexpected frame sequence");
                        if(needsIdr) listener.epoch(packet.presentationUs);
                        needsIdr=false; lastSequence=packet.sequence;
                        diagnostics.flow.frame(packet.data.length,SystemClock.elapsedRealtime());
                        boolean rendered;
                        try { rendered=decoder.feed(packet); }
                        catch(Exception exception) { if(running) trace.fail(null,Reason.CODEC_ERROR); throw exception; }
                        if(rendered) {
                            outage=null;
                            if(trace.current()==Stage.FIRST_FRAME) { trace.ok(Stage.FIRST_FRAME); trace.enter(Stage.STREAM); }
                        }
                    }
                } catch(SSLHandshakeException exception) {
                    if(running && trace.current()!=null) trace.fail(Stage.TLS,Reason.TLS_REJECTED);
                    diagnostics.event("TLS_REJECTED_TERMINAL"); break;
                } catch(SasPairing.PairingException exception) {
                    if(running && trace.current()!=null) trace.fail(Stage.SAS,SessionTrace.classify(Stage.SAS,exception));
                    diagnostics.event("SAS_REJECTED_TERMINAL"); break;
                } catch(Wire.ProtocolException exception) {
                    if(running && trace.current()!=null) trace.fail(null,SessionTrace.classify(trace.current(),exception));
                    diagnostics.event("PROTOCOL_REJECTED_TERMINAL"); break;
                } catch(IOException exception) {
                    if(running && trace.current()!=null) trace.fail(null,route.valid()?SessionTrace.classify(trace.current(),exception):Reason.NETWORK);
                    listener.blackout();
                    if(!running||!route.valid()) break;
                    if(outage==null) outage=new RetryBudget(SystemClock.elapsedRealtime());
                    long delay=outage.nextDelay(RetryBudget.Failure.SOCKET,SystemClock.elapsedRealtime());
                    if(delay<0) { diagnostics.event("RETRY_EXHAUSTED"); break; }
                    diagnostics.event("SOCKET_RETRY");
                    // Close the old decoder and transport before waiting or authenticating again.
                    if(decoder!=null) {decoder.close(); decoder=null;}
                    closeSocket();
                    Thread.sleep(delay);
                } finally {
                    if(decoder!=null) decoder.close();
                    closeSocket(); listener.blackout();
                }
            }
        } catch(Exception exception) {
            if(running && trace.current()!=null) trace.fail(null,SessionTrace.classify(trace.current(),exception));
            if(running) diagnostics.event("RECEIVER_ENDED");
        }
        finally { boolean notify=running; close(); if(notify) listener.ended(); }
    }
    private void closeSocket() {
        Socket socket=connection;
        if(socket!=null) try {socket.close();} catch(IOException ignored) { }
        connection=null;
    }
    @Override public void close() { running=false; SasExchange current=exchange; if(current!=null) current.cancel(); closeSocket(); listener.blackout(); }
}
