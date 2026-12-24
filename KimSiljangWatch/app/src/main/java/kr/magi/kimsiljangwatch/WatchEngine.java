package kr.magi.kimsiljangwatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java watch logic (no Android types, unit-testable).
 *
 * Gaps are measured only with the monotonic clock (elapsedRealtime) of the
 * same boot. After a reboot (boot id change) old timestamps are void and the
 * bot is UNKNOWN until a fresh signal arrives. Automatic recovery is OFF
 * (no official external restart path, Y1 #8843): alerts carry manual guidance.
 */
public final class WatchEngine {

    public enum Verdict { OK, SUSPECT, BOT_SUSPECT, QUERY_FAIL, SEND_FAIL, RECEIVE_FAIL,
        NETWORK_DOWN, PLANNED_STOP, OFF_HOURS, UNKNOWN;
        boolean alerting() {
            return this == BOT_SUSPECT || this == QUERY_FAIL || this == SEND_FAIL
                    || this == RECEIVE_FAIL;
        }
    }

    /** Alert or recovery notice to show locally. */
    public static final class Alert {
        public final String botId;
        public final Verdict verdict;
        public final boolean recovered;
        Alert(String botId, Verdict verdict, boolean recovered) {
            this.botId = botId; this.verdict = verdict; this.recovered = recovered;
        }
        public String text() {
            if (recovered) return "[김실장 감시] " + botId + " 정상 신호 복귀";
            return "[김실장 감시] " + botId + " " + verdict.name()
                    + " — 메신저봇R을 열어 해당 봇 상태 확인·재컴파일(수동). 자동 복구 없음";
        }
    }

    static final class BotState {
        String bootId = "";
        long lastAliveElapsed = -1;
        long lastSeq = -1;
        boolean queryOk = true, sendOk = true, receiveOk = true;
        Verdict alerted = Verdict.OK;
        long alertedAtElapsed = -1;
    }

    /** Sink for the persistent local log. */
    public interface Log { void write(String kind, String botId, String code); }

    private final Map<String, BotState> bots = new LinkedHashMap<>();
    private final List<Long> recentAlerts = new ArrayList<>();
    private final Log log;
    private String bootId = "";

    public WatchEngine(Log log) {
        this.log = log;
        for (String b : Signal.BOTS) bots.put(b, new BotState());
    }

    /** Call on service start with the current boot id (reboot detection). */
    public void onStart(String currentBootId) {
        if (!bootId.isEmpty() && bootId.equals(currentBootId)) return;
        boolean rebooted = false;
        for (BotState s : bots.values()) {
            if (!s.bootId.isEmpty() && !s.bootId.equals(currentBootId)) {
                rebooted = true;
                s.lastAliveElapsed = -1;
                s.lastSeq = -1;
                s.alertedAtElapsed = -1;
                s.bootId = "";
            }
        }
        bootId = currentBootId;
        log.write(rebooted ? "REBOOT_RESTORE" : "START", "-", "boot");
    }

    /** Returns false when rejected (wrong boot, duplicate or old seq). */
    public boolean onSignal(Signal sig, long nowElapsed) {
        BotState s = bots.get(sig.botId);
        if (s.bootId.equals(bootId) && sig.seq <= s.lastSeq) {
            log.write("DUP_SIGNAL", sig.botId, sig.stage.name());
            return false;
        }
        s.bootId = bootId;
        s.lastSeq = sig.seq;
        s.lastAliveElapsed = nowElapsed;
        switch (sig.stage) {
            case QUERY: s.queryOk = sig.ok; break;
            case SEND: s.sendOk = sig.ok; break;
            case RECEIVE: s.receiveOk = sig.ok; break;
            default: break;
        }
        log.write("SIGNAL", sig.botId, sig.stage.name() + (sig.ok ? "_OK" : "_FAIL"));
        return true;
    }

    public Verdict verdict(String botId, long nowElapsed, long nowWall,
                           boolean networkValidated, boolean plannedStop) {
        BotState s = bots.get(botId);
        if (plannedStop) return Verdict.PLANNED_STOP;
        if (!WatchPolicy.inWindow(nowWall)) return Verdict.OFF_HOURS;
        if (s.lastAliveElapsed < 0 || !s.bootId.equals(bootId)) return Verdict.UNKNOWN;
        if (!networkValidated) return Verdict.NETWORK_DOWN;
        int missed = WatchPolicy.missedIntervals(nowElapsed - s.lastAliveElapsed);
        if (missed >= WatchPolicy.ALERT_AFTER_MISSES) return Verdict.BOT_SUSPECT;
        if (!s.queryOk) return Verdict.QUERY_FAIL;
        if (!s.sendOk) return Verdict.SEND_FAIL;
        if (!s.receiveOk) return Verdict.RECEIVE_FAIL;
        if (missed == 1) return Verdict.SUSPECT;
        return Verdict.OK;
    }

    /** Periodic evaluation. Returns alerts to post (deduplicated, rate-limited). */
    public List<Alert> tick(long nowElapsed, long nowWall, boolean networkValidated,
                            boolean plannedStop) {
        List<Alert> out = new ArrayList<>();
        recentAlerts.removeIf(t -> nowElapsed - t >= 3_600_000L || t > nowElapsed);
        for (Map.Entry<String, BotState> e : bots.entrySet()) {
            String id = e.getKey();
            BotState s = e.getValue();
            Verdict v = verdict(id, nowElapsed, nowWall, networkValidated, plannedStop);
            if (v.alerting()) {
                boolean same = s.alerted == v && s.alertedAtElapsed >= 0
                        && s.alertedAtElapsed <= nowElapsed
                        && nowElapsed - s.alertedAtElapsed < WatchPolicy.REPEAT_SUPPRESS_MS;
                if (same) continue;
                if (recentAlerts.size() >= WatchPolicy.MAX_ALERTS_PER_HOUR) {
                    log.write("ALERT_CAPPED", id, v.name());
                    continue;
                }
                s.alerted = v;
                s.alertedAtElapsed = nowElapsed;
                recentAlerts.add(nowElapsed);
                log.write("ALERT", id, v.name());
                out.add(new Alert(id, v, false));
            } else if (v == Verdict.OK && s.alerted != Verdict.OK) {
                s.alerted = Verdict.OK;
                s.alertedAtElapsed = -1;
                log.write("RECOVERED", id, "OK");
                out.add(new Alert(id, Verdict.OK, true));
            }
        }
        return out;
    }

    /** Serialize state (codes and numbers only) for restore after process death. */
    public String save() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, BotState> e : bots.entrySet()) {
            BotState s = e.getValue();
            sb.append(e.getKey()).append('|').append(s.bootId.isEmpty() ? "-" : s.bootId)
                    .append('|').append(s.lastAliveElapsed).append('|').append(s.lastSeq)
                    .append('|').append(s.queryOk ? 1 : 0).append(s.sendOk ? 1 : 0)
                    .append(s.receiveOk ? 1 : 0).append('|').append(s.alerted.name())
                    .append('|').append(s.alertedAtElapsed).append('\n');
        }
        return sb.toString();
    }

    /** Restore; malformed lines are ignored. Call before onStart(). */
    public void restore(String data) {
        if (data == null) return;
        for (String line : data.split("\n")) {
            String[] p = line.split("\\|", -1);
            if (p.length != 7 || !bots.containsKey(p[0]) || p[4].length() != 3) continue;
            try {
                BotState s = new BotState();
                s.bootId = "-".equals(p[1]) ? "" : p[1];
                s.lastAliveElapsed = Long.parseLong(p[2]);
                s.lastSeq = Long.parseLong(p[3]);
                s.queryOk = p[4].charAt(0) == '1';
                s.sendOk = p[4].charAt(1) == '1';
                s.receiveOk = p[4].charAt(2) == '1';
                s.alerted = Verdict.valueOf(p[5]);
                s.alertedAtElapsed = Long.parseLong(p[6]);
                bots.put(p[0], s);
            } catch (RuntimeException ignored) {
                // keep defaults for this bot
            }
        }
    }
}
