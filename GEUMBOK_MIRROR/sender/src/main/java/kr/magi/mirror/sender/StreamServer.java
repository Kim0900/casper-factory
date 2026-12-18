package kr.magi.mirror.sender;

import android.os.SystemClock;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import java.io.DataInputStream;
import java.security.SecureRandom;
import kr.magi.mirror.common.Diagnostics;
import kr.magi.mirror.common.SasExchange;
import kr.magi.mirror.common.SasPairing;
import kr.magi.mirror.common.SessionTrace;
import kr.magi.mirror.common.SessionTrace.Reason;
import kr.magi.mirror.common.SessionTrace.Stage;
import kr.magi.mirror.common.TlsIdentity;
import kr.magi.mirror.common.WifiRoute;
import kr.magi.mirror.common.Wire;

final class StreamServer implements AutoCloseable {
    static final int PORT=38443;
    private final WifiRoute route;
    private final TlsIdentity identity;
    private volatile String peerPin;
    private final SasExchange.Listener sasListener;
    private volatile SasExchange exchange;
    private final Diagnostics diagnostics;
    private final SessionTrace trace;
    private final Runnable failed;
    private final SyntheticEncoder encoder;
    private final ArrayBlockingQueue<Wire.Packet> queue=new ArrayBlockingQueue<>(2);
    private volatile boolean running=true, authenticated;
    private volatile byte[] configuration;
    private volatile SSLSocket client;
    private volatile ServerSocket server;

    /** peerPin null = six-digit SAS pairing on the first connection; non-null = advanced manual pin (unchanged path). */
    StreamServer(WifiRoute route,TlsIdentity identity,String peerPin,SasExchange.Listener sasListener,Diagnostics diagnostics,
                 int width,int height,int fps,int bitrate,SyntheticEncoder.Listener preview,Runnable failed) {
        this.route=route; this.identity=identity; this.peerPin=peerPin; this.sasListener=sasListener;
        this.diagnostics=diagnostics; this.trace=diagnostics.trace; this.failed=failed;
        encoder=new SyntheticEncoder(width,height,fps,bitrate,diagnostics,new SyntheticEncoder.Listener() {
            @Override public void config(byte[] data) { configuration=data; }
            @Override public void frame(Wire.Packet packet) {
                diagnostics.frames++;
                if(authenticated && !queue.offer(packet)) {
                    diagnostics.flow.droppedQueueFull(SystemClock.elapsedRealtime());
                    if(running) trace.fail(Stage.STREAM,Reason.QUEUE_FULL);
                    diagnostics.event("QUEUE_OVERFLOW"); disconnect();
                }
            }
            @Override public void preview(long frame) { preview.preview(frame); }
            @Override public void failed() { if(running) trace.fail(Stage.CODEC,Reason.CODEC_ERROR); failed.run(); }
        });
    }
    android.graphics.Bitmap map() { return encoder.map; }
    void start() { new Thread(this::run,"synthetic-server").start(); }
    void lowerBitrate() { encoder.lowerBitrate(); }
    void sasDecision(boolean match) { SasExchange current=exchange; if(current!=null) current.decide(match); }
    private void run() {
        boolean sourceStarted=false;
        long deadline=SystemClock.elapsedRealtime()+120000;
        try {
            trace.enter(Stage.BIND_LISTEN);
            server=route.listen(PORT);
            trace.ok(Stage.BIND_LISTEN);
            while(running && route.valid() && SystemClock.elapsedRealtime()<deadline) {
                if(trace.current()!=Stage.TCP) trace.enter(Stage.TCP);
                Socket accepted;
                try { accepted=server.accept(); } catch(SocketTimeoutException exception) { continue; }
                if(!route.allows(accepted.getInetAddress())) { diagnostics.event("PEER_OFF_SUBNET_REJECTED"); accepted.close(); continue; }
                accepted.setTcpNoDelay(true);
                trace.ok(Stage.TCP);
                try {
                    // Listener is bound to the selected Wi-Fi address, never 0.0.0.0.
                    String pin=peerPin;
                    TlsIdentity.PeerCapture capture=pin==null?new TlsIdentity.PeerCapture():null;
                    SSLContext context=pin==null?identity.provisionalContext(capture):identity.context(pin);
                    SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(accepted,
                            accepted.getInetAddress().getHostAddress(),accepted.getPort(),true);
                    client=tls; TlsIdentity.configure(tls,false); tls.setSoTimeout(3500);
                    trace.enter(Stage.TLS);
                    try {tls.startHandshake();} catch(javax.net.ssl.SSLException exception) {
                        if(running) trace.fail(Stage.TLS,SessionTrace.tlsReason(exception));
                        throw new SSLHandshakeException("Peer authentication failed");
                    }
                    if(!route.valid() || !running) throw new IOException("Network ended");
                    trace.ok(Stage.TLS);
                    diagnostics.connections++; diagnostics.event(pin==null?"TLS_PROVISIONAL":"TLS_AUTHENTICATED");
                    DataOutputStream output=new DataOutputStream(tls.getOutputStream());
                    if(pin==null) {
                        trace.enter(Stage.SAS);
                        byte[] peerFingerprint=capture.fingerprint();
                        if(peerFingerprint==null) throw new SasPairing.PairingException("NO_PEER_IDENTITY");
                        SasPairing pairing=new SasPairing(SasPairing.Role.SENDER,identity.fingerprintBytes(),peerFingerprint,
                                SasExchange.now(),new SecureRandom());
                        SasExchange current=new SasExchange(); exchange=current;
                        try { current.run(pairing,tls,new DataInputStream(tls.getInputStream()),output,sasListener); }
                        finally { exchange=null; capture.clear(); }
                        if(!running || !route.valid()) throw new IOException("Network ended");
                        // Confirmed by both users: the provisional pin becomes this session's pin for reconnects.
                        peerPin=TlsIdentity.hex(peerFingerprint);
                        java.util.Arrays.fill(peerFingerprint,(byte)0);
                        diagnostics.event("SAS_CONFIRMED");
                        trace.ok(Stage.SAS);
                        tls.setSoTimeout(3500);
                    }
                    // No video encoding or transmission starts before the SAS (or manual pin) check above.
                    trace.enter(Stage.CODEC);
                    if(!sourceStarted) { encoder.start(); diagnostics.encoderCreations++; sourceStarted=true; }
                    queue.clear();
                    long configDeadline=SystemClock.elapsedRealtime()+2500;
                    while(running && configuration==null && SystemClock.elapsedRealtime()<configDeadline) Thread.sleep(10);
                    if(configuration==null) {
                        if(running) trace.fail(Stage.CODEC,Reason.CODEC_ERROR);
                        throw new IOException("Encoder configuration unavailable");
                    }
                    trace.ok(Stage.CODEC);
                    {
                        trace.enter(Stage.FIRST_FRAME);
                        Wire.write(output,new Wire.Packet(Wire.CONFIG,0,0,0,configuration));
                        long freshAfterUs=SystemClock.elapsedRealtimeNanos()/1000;
                        authenticated=true; encoder.requestKeyFrame();
                        boolean waitingForIdr=true;
                        while(running && route.valid() && !tls.isClosed()) {
                            Wire.Packet frame=queue.poll(1000,TimeUnit.MILLISECONDS);
                            long now=SystemClock.elapsedRealtime();
                            diagnostics.flow.queue(queue.size(),now);
                            if(frame==null) {
                                if(running) trace.fail(waitingForIdr?Stage.FIRST_FRAME:Stage.STREAM,Reason.CODEC_ERROR);
                                throw new IOException("Encoder stalled");
                            }
                            if(frame.presentationUs<freshAfterUs || (waitingForIdr && frame.flags!=1)) { diagnostics.flow.droppedStale(now); continue; }
                            Wire.write(output,frame);
                            diagnostics.flow.frame(frame.data.length,now);
                            if(waitingForIdr) { trace.ok(Stage.FIRST_FRAME); trace.enter(Stage.STREAM); }
                            waitingForIdr=false;
                        }
                    }
                } catch(SasPairing.PairingException exception) {
                    if(running && trace.current()!=null) trace.fail(Stage.SAS,SessionTrace.classify(Stage.SAS,exception));
                    diagnostics.event("SAS_REJECTED_TERMINAL"); throw exception;
                } catch(SSLHandshakeException exception) {
                    if(running && trace.current()!=null) trace.fail(Stage.TLS,Reason.TLS_REJECTED);
                    diagnostics.event("TLS_REJECTED_TERMINAL"); throw exception;
                } catch(IOException exception) {
                    if(running && trace.current()!=null) trace.fail(null,route.valid()?SessionTrace.classify(trace.current(),exception):Reason.NETWORK);
                    if(running) diagnostics.event("SOCKET_OUTAGE");
                } finally {
                    authenticated=false; queue.clear(); disconnect(); accepted.close();
                }
                deadline=SystemClock.elapsedRealtime()+15000;
            }
            // Q-1217-C72: the accept loop ended without a connection (no peer within the deadline, or Wi-Fi changed).
            Stage open=trace.current();
            if(running && open!=null) trace.fail(open,!route.valid()?Reason.NETWORK:open==Stage.TCP?Reason.TIMEOUT:Reason.OTHER);
        } catch(Exception exception) {
            if(running && trace.current()!=null) trace.fail(null,SessionTrace.classify(trace.current(),exception));
            if(running) diagnostics.event("SERVER_ENDED");
        }
        finally { boolean notify=running; close(); if(notify) failed.run(); }
    }
    private void disconnect() {
        authenticated=false;
        SSLSocket socket=client;
        if(socket!=null) try {socket.close();} catch(IOException ignored) { }
        client=null;
    }
    @Override public void close() {
        running=false; SasExchange current=exchange; if(current!=null) current.cancel(); disconnect(); queue.clear(); encoder.close();
        ServerSocket listener=server;
        if(listener!=null) try {listener.close();} catch(IOException ignored) { }
    }
}
