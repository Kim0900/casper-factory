package kr.magi.mirror.common;

import java.io.EOFException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLException;

/**
 * Per-session stage trace (Q-1217-C72). Records success/failure and elapsed milliseconds for each stage
 * and keeps the FIRST failure of the session: a later session end such as NOT_VISIBLE never overwrites it.
 * Only fixed enum codes are stored; exception messages, pins, keys and addresses are never recorded.
 * Pure Java (no android.*) so it runs in JVM unit tests.
 */
public final class SessionTrace {
    public enum Stage {
        PREPARE("준비"), BIND_LISTEN("bind/listen"), TCP("TCP 연결"), TLS("TLS"), SAS("6자리 확인"),
        CODEC("인코더/디코더"), FIRST_FRAME("첫 프레임"), STREAM("전송 중");
        public final String label;
        Stage(String label) { this.label = label; }
    }
    public enum Reason {
        TIMEOUT("시간 초과"), EOF("상대 연결 끊김(EOF)"), REFUSED("연결 거부(상대 대기 아님)"), PORT_IN_USE("포트 사용중"),
        PERMISSION("권한"), QUEUE_FULL("큐 포화"), CODEC_ERROR("코덱 오류"), USER_STOP("사용자 중지"),
        NOT_VISIBLE("화면 비가시"), NETWORK("Wi-Fi/네트워크"), TLS_REJECTED("TLS 인증 거부"),
        SAS_REJECTED("6자리 확인 실패"), NOT_PREPARED("기기 확인 준비 안 됨"), PROTOCOL("프로토콜 오류"), LOCKED("화면 잠금"), THERMAL("발열 중단"),
        OTHER("기타");
        public final String label;
        Reason(String label) { this.label = label; }
    }

    static final int MAX_RECORDS = 64;
    private final LongSupplier clock;
    private final Consumer<String> sink;
    private final List<String> records = new ArrayList<>();
    private long session;
    private Stage current;
    private long stageStarted;
    private Stage failedStage;
    private Reason failure, endReason;
    private Stage lastOk;
    private boolean active;

    /** @param clock monotonic milliseconds; @param sink receives one fixed-format row per transition (may be null). */
    public SessionTrace(LongSupplier clock, Consumer<String> sink) { this.clock = clock; this.sink = sink; }

    /** Starts a new session; the previous session's result stays in the exported rows only. */
    public synchronized void begin() {
        session++; records.clear(); current = null; failedStage = null; failure = null; endReason = null; lastOk = null;
        active = true;
        emit("BEGIN," + session);
    }

    public synchronized void enter(Stage stage) {
        if (!active) return;
        current = stage; stageStarted = clock.getAsLong();
    }

    public synchronized void ok(Stage stage) {
        if (!active) return;
        long took = stage == current ? clock.getAsLong() - stageStarted : 0;
        lastOk = stage; current = null;
        record(stage, "OK", null, took);
    }

    /** Records a failure of the given stage (or the current one if null). Only the first failure is kept as the result. */
    public synchronized void fail(Stage stage, Reason reason) {
        if (!active) return;
        Stage at = stage != null ? stage : current != null ? current : lastOk != null ? Stage.STREAM : Stage.PREPARE;
        long took = at == current ? clock.getAsLong() - stageStarted : 0;
        if (failure == null) { failure = reason; failedStage = at; }
        current = null;
        record(at, "FAIL", reason, took);
    }

    /** Ends the session. The end reason is stored separately and never replaces an earlier failure. */
    public synchronized void end(Reason reason) {
        if (!active) return;
        if (current != null) record(current, "ABORT", reason, clock.getAsLong() - stageStarted);
        endReason = reason; active = false; current = null;
        emit("END," + session + "," + reason + ",first_failure=" + (failure == null ? "NONE" : failedStage + ":" + failure));
    }

    public synchronized boolean active() { return active; }
    public synchronized Reason failure() { return failure; }
    public synchronized Stage failedStage() { return failedStage; }
    public synchronized Reason endReason() { return endReason; }
    public synchronized Stage current() { return current; }
    public synchronized List<String> records() { return new ArrayList<>(records); }

    /** One line for the screen: current stage, or the preserved first failure. */
    public synchronized String line() {
        if (failure != null) {
            String tail = endReason != null && endReason != failure ? " · 이후 종료: " + endReason.label : "";
            return "실패 단계: " + failedStage.label + " · 사유: " + failure.label + tail;
        }
        if (active && current != null) return "현재 단계: " + current.label + " 진행 중";
        if (active && lastOk != null) return "현재 단계: " + lastOk.label + " 완료";
        if (!active && endReason != null) return "종료: " + endReason.label + (lastOk == null ? "" : " · 마지막 성공 단계: " + lastOk.label);
        return "단계 기록 없음";
    }

    private void record(Stage stage, String state, Reason reason, long took) {
        String row = "STAGE," + session + "," + stage + "," + state + "," + (reason == null ? "-" : reason.name()) + "," + Math.max(0, took);
        if (records.size() < MAX_RECORDS) records.add(row);
        emit(row);
    }
    private void emit(String row) { if (sink != null) sink.accept(row); }

    /** Maps an exception to a fixed code by type only (message text is never read, except our own pairing codes). */
    public static Reason classify(Stage stage, Throwable error) {
        if (error instanceof SasPairing.PairingException) {
            String code = error.getMessage();
            if ("TIMEOUT".equals(code)) return Reason.TIMEOUT;
            if ("DISCONNECTED".equals(code)) return Reason.EOF;
            if ("CANCELLED".equals(code) || "INTERRUPTED".equals(code)) return Reason.USER_STOP;
            return Reason.SAS_REJECTED;
        }
        if (error instanceof SocketTimeoutException) return Reason.TIMEOUT;
        if (error instanceof EOFException) return Reason.EOF;
        if (error instanceof BindException) return Reason.PORT_IN_USE;
        if (error instanceof ConnectException) return Reason.REFUSED;
        if (error instanceof NoRouteToHostException) return Reason.NETWORK;
        if (error instanceof SecurityException) return Reason.PERMISSION;
        if (error instanceof SSLException) return Reason.TLS_REJECTED;
        if (error instanceof Wire.ProtocolException) return stage == Stage.CODEC ? Reason.CODEC_ERROR : Reason.PROTOCOL;
        if (stage == Stage.CODEC) return Reason.CODEC_ERROR;
        if (error instanceof java.net.SocketException) return Reason.EOF;
        return Reason.OTHER;
    }

    /** TLS handshake failure by cause type only: a dropped transport is EOF/TIMEOUT, anything else an authentication rejection. */
    public static Reason tlsReason(SSLException error) {
        Throwable cause = error.getCause();
        if (cause instanceof SocketTimeoutException) return Reason.TIMEOUT;
        if (cause instanceof EOFException || cause instanceof java.net.SocketException) return Reason.EOF;
        return Reason.TLS_REJECTED;
    }

    /** Maps the existing endSession() reason strings to fixed codes. */
    public static Reason endReason(String reason) {
        switch (reason) {
            case "STOPPED": case "PREPARE": return Reason.USER_STOP;
            case "NOT_VISIBLE": case "SURFACE_DESTROYED": return Reason.NOT_VISIBLE;
            case "LOCKED": return Reason.LOCKED;
            case "THERMAL_SEVERE": return Reason.THERMAL;
            case "NETWORK_CHANGED": return Reason.NETWORK;
            default: return Reason.OTHER;
        }
    }
}
