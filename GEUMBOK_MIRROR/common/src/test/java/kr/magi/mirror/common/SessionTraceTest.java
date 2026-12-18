package kr.magi.mirror.common;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import kr.magi.mirror.common.SessionTrace.Reason;
import kr.magi.mirror.common.SessionTrace.Stage;

/** Q-1217-C72: stage trace, failure-injection classification, NOT_VISIBLE preservation and stutter metrics. */
public class SessionTraceTest {
    private final AtomicLong clock = new AtomicLong(1000);
    private final List<String> rows = new ArrayList<>();
    private final SessionTrace trace = new SessionTrace(clock::get, rows::add);

    private void walkOk(Stage... stages) {
        for (Stage stage : stages) { trace.enter(stage); clock.addAndGet(10); trace.ok(stage); }
    }

    @Test public void everyStageRecordsSuccessAndMilliseconds() {
        trace.begin();
        walkOk(Stage.PREPARE, Stage.BIND_LISTEN, Stage.TCP, Stage.TLS, Stage.SAS, Stage.CODEC, Stage.FIRST_FRAME);
        List<String> records = trace.records();
        assertEquals(7, records.size());
        assertEquals("STAGE,1,TLS,OK,-,10", records.get(3));
        assertNull(trace.failure());
        assertEquals("현재 단계: 첫 프레임 완료", trace.line());
    }

    @Test public void failureIsRecordedWithStageReasonAndDuration() {
        trace.begin(); walkOk(Stage.PREPARE, Stage.TCP);
        trace.enter(Stage.TLS); clock.addAndGet(3500);
        trace.fail(null, Reason.TIMEOUT);
        assertEquals(Stage.TLS, trace.failedStage());
        assertEquals(Reason.TIMEOUT, trace.failure());
        assertTrue(trace.records().contains("STAGE,1,TLS,FAIL,TIMEOUT,3500"));
        assertEquals("실패 단계: TLS · 사유: 시간 초과", trace.line());
    }

    @Test public void notVisibleNeverOverwritesEarlierFailure() {
        trace.begin(); walkOk(Stage.PREPARE);
        trace.enter(Stage.TCP); trace.fail(Stage.TCP, Reason.REFUSED);
        trace.end(SessionTrace.endReason("NOT_VISIBLE"));
        assertEquals(Reason.REFUSED, trace.failure());
        assertEquals(Stage.TCP, trace.failedStage());
        assertEquals(Reason.NOT_VISIBLE, trace.endReason());
        assertEquals("실패 단계: TCP 연결 · 사유: 연결 거부(상대 대기 아님) · 이후 종료: 화면 비가시", trace.line());
        assertTrue(rows.get(rows.size() - 1).startsWith("END,1,NOT_VISIBLE,first_failure=TCP:REFUSED"));
        // A second end and later late failures from a closing thread are ignored.
        trace.end(Reason.USER_STOP); trace.fail(Stage.STREAM, Reason.EOF);
        assertEquals(Reason.REFUSED, trace.failure());
        assertEquals(Reason.NOT_VISIBLE, trace.endReason());
    }

    @Test public void onlyFirstFailureIsTheSessionResult() {
        trace.begin(); walkOk(Stage.PREPARE, Stage.TCP, Stage.TLS, Stage.SAS, Stage.CODEC, Stage.FIRST_FRAME);
        trace.enter(Stage.STREAM); trace.fail(Stage.STREAM, Reason.QUEUE_FULL);
        trace.enter(Stage.TCP); trace.fail(null, Reason.TIMEOUT); // reconnect attempt fails afterwards
        assertEquals(Reason.QUEUE_FULL, trace.failure());
        assertEquals(Stage.STREAM, trace.failedStage());
    }

    @Test public void prepareThenNotVisibleShowsLastSuccessfulStage() {
        // The S25+ field log: PREPARE followed only by NOT_VISIBLE (#8603).
        trace.begin(); walkOk(Stage.PREPARE);
        trace.end(SessionTrace.endReason("NOT_VISIBLE"));
        assertNull(trace.failure());
        assertEquals("종료: 화면 비가시 · 마지막 성공 단계: 준비", trace.line());
    }

    @Test public void endDuringStageRecordsAbort() {
        trace.begin(); walkOk(Stage.PREPARE, Stage.BIND_LISTEN);
        trace.enter(Stage.TCP); clock.addAndGet(42000);
        trace.end(SessionTrace.endReason("STOPPED"));
        assertTrue(trace.records().contains("STAGE,1,TCP,ABORT,USER_STOP,42000"));
        assertNull(trace.failure());
        assertFalse(trace.active());
    }

    @Test public void newSessionResetsResultAndIgnoresCallsWhileInactive() {
        trace.enter(Stage.TCP); trace.fail(Stage.TCP, Reason.EOF);
        assertNull(trace.failure());
        trace.begin(); trace.fail(Stage.PREPARE, Reason.NETWORK); trace.end(Reason.OTHER);
        trace.begin();
        assertNull(trace.failure()); assertTrue(trace.records().isEmpty());
        assertTrue(rows.contains("BEGIN,2"));
    }

    @Test public void recordsAreBounded() {
        trace.begin();
        for (int i = 0; i < 500; i++) { trace.enter(Stage.TCP); trace.fail(null, Reason.TIMEOUT); }
        assertEquals(SessionTrace.MAX_RECORDS, trace.records().size());
    }

    @Test public void endSessionReasonsMapToFixedCodes() {
        assertEquals(Reason.USER_STOP, SessionTrace.endReason("STOPPED"));
        assertEquals(Reason.NOT_VISIBLE, SessionTrace.endReason("NOT_VISIBLE"));
        assertEquals(Reason.NOT_VISIBLE, SessionTrace.endReason("SURFACE_DESTROYED"));
        assertEquals(Reason.LOCKED, SessionTrace.endReason("LOCKED"));
        assertEquals(Reason.THERMAL, SessionTrace.endReason("THERMAL_SEVERE"));
        assertEquals(Reason.NETWORK, SessionTrace.endReason("NETWORK_CHANGED"));
        assertEquals(Reason.OTHER, SessionTrace.endReason("START_FAILED"));
    }

    // ---- failure injection: real sockets where the JVM can produce the condition ----

    @Test public void injectedPortInUseIsClassified() throws Exception {
        try (ServerSocket first = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            ServerSocket second = new ServerSocket();
            try {
                second.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), first.getLocalPort()), 1);
                fail("bind should fail");
            } catch (IOException error) {
                assertEquals(Reason.PORT_IN_USE, SessionTrace.classify(Stage.BIND_LISTEN, error));
            } finally { second.close(); }
        }
    }

    @Test public void injectedRefusedConnectIsClassified() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { port = probe.getLocalPort(); }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000);
            fail("connect should be refused");
        } catch (IOException error) {
            assertEquals(Reason.REFUSED, SessionTrace.classify(Stage.TCP, error));
        }
    }

    @Test public void injectedTimeoutAndEofAreClassified() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
             Socket accepted = server.accept()) {
            client.setSoTimeout(50);
            try { client.getInputStream().read(); fail("read should time out"); }
            catch (IOException error) { assertEquals(Reason.TIMEOUT, SessionTrace.classify(Stage.TLS, error)); }
            accepted.close();
            try { new DataInputStream(client.getInputStream()).readInt(); fail("read should hit EOF"); }
            catch (IOException error) { assertEquals(Reason.EOF, SessionTrace.classify(Stage.STREAM, error)); }
        }
    }

    @Test public void injectedPairingCodesAreClassified() {
        assertEquals(Reason.TIMEOUT, SessionTrace.classify(Stage.SAS, new SasPairing.PairingException("TIMEOUT")));
        assertEquals(Reason.EOF, SessionTrace.classify(Stage.SAS, new SasPairing.PairingException("DISCONNECTED")));
        assertEquals(Reason.USER_STOP, SessionTrace.classify(Stage.SAS, new SasPairing.PairingException("CANCELLED")));
        assertEquals(Reason.SAS_REJECTED, SessionTrace.classify(Stage.SAS, new SasPairing.PairingException("COMMIT_MISMATCH")));
        assertEquals(Reason.SAS_REJECTED, SessionTrace.classify(Stage.SAS, new SasPairing.PairingException("PEER_MISMATCH")));
    }

    @Test public void injectedTlsPermissionCodecAndProtocolFailuresAreClassified() {
        SSLException dropped = new SSLHandshakeException("x"); dropped.initCause(new EOFException());
        assertEquals(Reason.EOF, SessionTrace.tlsReason(dropped));
        SSLException slow = new SSLException("x", new SocketTimeoutException());
        assertEquals(Reason.TIMEOUT, SessionTrace.tlsReason(slow));
        assertEquals(Reason.TLS_REJECTED, SessionTrace.tlsReason(new SSLHandshakeException("bad pin")));
        assertEquals(Reason.TLS_REJECTED, SessionTrace.classify(Stage.TLS, new SSLHandshakeException("bad pin")));
        assertEquals(Reason.PERMISSION, SessionTrace.classify(Stage.BIND_LISTEN, new SecurityException()));
        assertEquals(Reason.CODEC_ERROR, SessionTrace.classify(Stage.CODEC, new IllegalStateException()));
        assertEquals(Reason.CODEC_ERROR, SessionTrace.classify(Stage.CODEC, new Wire.ProtocolException("Unsupported profile")));
        assertEquals(Reason.PROTOCOL, SessionTrace.classify(Stage.STREAM, new Wire.ProtocolException("Unexpected frame sequence")));
        assertEquals(Reason.NETWORK, SessionTrace.classify(Stage.TCP, new NoRouteToHostException()));
        assertEquals(Reason.OTHER, SessionTrace.classify(Stage.TCP, new IllegalStateException()));
    }

    @Test public void exceptionTextIsNeverRecorded() {
        String secret = "PIN-0123456789abcdef-192.168.0.7";
        trace.begin(); trace.enter(Stage.TLS);
        trace.fail(null, SessionTrace.classify(Stage.TLS, new SSLHandshakeException(secret)));
        trace.end(Reason.OTHER);
        for (String row : rows) assertFalse(row, row.contains(secret) || row.contains("192.168"));
        assertFalse(trace.line().contains(secret));
    }

    // ---- stutter metrics ----

    @Test public void flowMeterReportsDropsBitrateAndQueueWithoutAdjusting() {
        FlowMeter flow = new FlowMeter(1000);
        flow.roll(0);
        for (int i = 0; i < 15; i++) flow.frame(12500, i * 60);   // 187,500 bytes in the first second
        flow.droppedQueueFull(500); flow.droppedStale(600); flow.droppedStale(700);
        flow.queue(2, 800); flow.queue(1, 900);
        flow.roll(1000);
        List<String> out = flow.rows();
        assertEquals(1, out.size());
        assertEquals("1000,flow,15,1,2,1500,2", out.get(0));
        assertEquals(15, flow.totalFrames); assertEquals(1, flow.totalQueueFull); assertEquals(2, flow.totalStale);
        flow.roll(1500);
        assertEquals(1, flow.rows().size());
    }

    @Test public void flowMeterKeepsOnlyNewestRows() {
        FlowMeter flow = new FlowMeter(10);
        for (int i = 0; i <= FlowMeter.MAX_ROWS + 50; i++) flow.roll(i * 10L);
        List<String> out = flow.rows();
        assertEquals(FlowMeter.MAX_ROWS, out.size());
        assertTrue(out.get(out.size() - 1).startsWith(((FlowMeter.MAX_ROWS + 50) * 10) + ",flow,"));
    }
}
