package kr.magi.gnsskeeper;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** v0.4 화면 상태 판단(안드로이드 의존 없음). 화면은 이 결과를 그리기만 한다. */
final class KeeperModel {
    enum Mode { STOPPED, STARTING, STOPPING, ERROR, WAITING, LIVE, LATE }
    enum Accent { CYAN, ORANGE, GRAY }

    /** GnssSnapshot 을 한 번에 읽어 둔 값. 시험에서는 직접 채운다. */
    static final class State {
        String phase = "STOPPED", mode = GnssSnapshot.MODE_NONE, provider = "";
        boolean running;
        long fixNanos, statusNanos, sessionStartNanos, logUsed;
        float accuracy = Float.NaN;
        boolean capped;
        List<SkyView.Sat> sky = Collections.emptyList();
        static State read() {
            State s = new State();
            s.phase = GnssSnapshot.phase; s.mode = GnssSnapshot.mode; s.provider = GnssSnapshot.sourceProvider;
            s.running = GnssSnapshot.running; s.fixNanos = GnssSnapshot.lastFixElapsedRealtimeNanos;
            s.statusNanos = GnssSnapshot.lastStatusNanos; s.sessionStartNanos = GnssSnapshot.sessionStartNanos;
            s.accuracy = GnssSnapshot.accuracyM; s.logUsed = GnssSnapshot.logUsedBytes; s.capped = GnssSnapshot.logCapped;
            s.sky = GnssSnapshot.sky;
            return s;
        }
    }

    Mode screen; Accent accent;
    String digits, pill, satellites, satelliteDetail, modeText, requestText, lastFix, provider, elapsed, logText, logBadge, logRemain;
    float logFraction;
    List<SkyView.Sat> sky;

    static String clock(long nanos) {
        long s = Math.max(0, nanos) / 1_000_000_000L;
        return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }
    static String mb(long bytes) { return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0); }

    static KeeperModel of(State s, long now) {
        KeeperModel m = new KeeperModel();
        boolean active = GnssSnapshot.MODE_ACTIVE.equals(s.mode), passive = GnssSnapshot.MODE_PASSIVE.equals(s.mode);
        long age = s.fixNanos > 0 && now >= s.fixNanos ? now - s.fixNanos : -1;
        if ("ERROR".equals(s.phase)) m.screen = Mode.ERROR;
        else if ("STARTING".equals(s.phase)) m.screen = Mode.STARTING;
        else if ("STOPPING".equals(s.phase)) m.screen = Mode.STOPPING;
        else if (!s.running) m.screen = Mode.STOPPED;
        else if (age < 0) m.screen = Mode.WAITING;
        else m.screen = age <= GnssSnapshot.STALE_AFTER_NANOS ? Mode.LIVE : Mode.LATE;
        switch (m.screen) {
            case LIVE: m.accent = Accent.CYAN; m.pill = "실시간 수신 중"; break;
            case LATE:
                // PASSIVE 는 다른 앱이 위치를 요청하지 않으면 멈춰 있는 것이 정상이라 경고색을 쓰지 않는다.
                m.accent = passive ? Accent.CYAN : Accent.ORANGE;
                m.pill = (passive ? "다른 앱 위치 대기 · " : "새 위치 없음 · ") + ago(age); break;
            case WAITING: m.accent = Accent.CYAN; m.pill = passive ? "다른 앱 위치를 기다리는 중" : "첫 위치를 기다리는 중"; break;
            case STARTING: m.accent = Accent.CYAN; m.pill = "시작 준비 중"; break;
            case STOPPING: m.accent = Accent.GRAY; m.pill = "기록 마무리 중"; break;
            case ERROR: m.accent = Accent.ORANGE; m.pill = "오류로 중지됨"; break;
            default: m.accent = Accent.GRAY; m.pill = "기록 꺼짐";
        }
        m.digits = m.screen == Mode.LIVE && !Float.isNaN(s.accuracy) ? String.format(Locale.ROOT, "%.1f", s.accuracy) : "--.-";
        boolean freshSky = s.running && active && GnssSnapshot.fresh(s.statusNanos, now);
        m.sky = freshSky ? s.sky : Collections.emptyList();
        if (freshSky) {
            int used = SkyView.used(s.sky);
            m.satellites = "● 사용 위성 " + used + "개   ○ 보이기만 " + (s.sky.size() - used) + "개";
            m.satelliteDetail = SkyView.summary(s.sky);
        } else {
            m.satellites = !s.running ? "" : passive ? "위성 정보는 수신 유지 모드에서만" : "위성 정보 대기 중";
            m.satelliteDetail = "";
        }
        boolean live = s.running || m.screen == Mode.STARTING; // 멈춘 뒤에는 지난 모드를 보여 주지 않는다
        m.modeText = !live ? "기록 대기" : active ? "수신 유지 (ACTIVE)" : passive ? "관찰만 (PASSIVE)" : "기록 대기";
        m.requestText = !s.running ? "위치 요청 없음" : active ? "GPS 1초 간격 요청" : "직접 요청 안 함";
        m.lastFix = age < 0 ? "없음" : ago(age);
        m.provider = s.provider.isEmpty() ? "없음" : s.provider.toUpperCase(Locale.ROOT);
        long run = s.running && s.sessionStartNanos > 0 ? now - s.sessionStartNanos : 0;
        m.elapsed = s.running ? clock(run) : "0:00:00";
        long cap = LogBudget.HARD_CAP_BYTES;
        m.logFraction = Math.min(1f, Math.max(0f, s.logUsed / (float) cap));
        m.logText = mb(s.logUsed) + " / " + cap / 1048576L + " MB";
        m.logBadge = s.capped ? "용량 가득 · 기록 멈춤" : s.running ? "기록 중" : "꺼짐";
        m.logRemain = "";
        // 10분은 지나야 속도가 안정된다. 그 전에는 추정하지 않는다.
        if (s.running && !s.capped && run >= 600_000_000_000L && s.logUsed > 0) {
            double hours = (cap - LogBudget.TERMINAL_RESERVE_BYTES - s.logUsed) / (s.logUsed / (run / 3.6e12));
            m.logRemain = hours >= 1 ? "약 " + (long) hours + "시간 더 기록 가능" : "1시간 안에 가득 참";
        }
        return m;
    }

    private static String ago(long nanos) {
        double s = nanos / 1e9;
        if (s < 10) return String.format(Locale.ROOT, "%.1f초 전", s);
        if (s < 60) return (long) s + "초 전";
        if (s < 3600) return (long) (s / 60) + "분 전";
        return (long) (s / 3600) + "시간 전";
    }
}
