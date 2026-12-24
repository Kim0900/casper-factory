package kr.magi.kimsiljangwatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Simulated scenarios for Q-1222-C76 (device 2h/24h/72h tests are separate). */
public class WatchEngineTest {
    static final long MIN = 60_000L;
    // 2026-12-24 22:00 KST (inside window) and 12:00 KST (outside)
    static final long NIGHT = ZonedDateTime.of(2026, 12, 24, 22, 0, 0, 0, WatchPolicy.KST)
            .toInstant().toEpochMilli();
    static final long NOON = ZonedDateTime.of(2026, 12, 24, 12, 0, 0, 0, WatchPolicy.KST)
            .toInstant().toEpochMilli();

    final List<String> logged = new ArrayList<>();
    final WatchEngine.Log log = (k, b, c) -> logged.add(k + "|" + b + "|" + c);

    WatchEngine started(String boot) {
        WatchEngine e = new WatchEngine(log);
        e.onStart(boot);
        return e;
    }

    static void allAlive(WatchEngine e, long t, long seq) {
        for (String b : Signal.BOTS) e.onSignal(Signal.of(b, Signal.Stage.ALIVE, true, seq), t);
    }

    @Test public void notLinkedBotsAreUnknownAndNeverAlert() {
        WatchEngine e = started("7");
        for (int i = 0; i < 300; i++) {
            assertTrue(e.tick(i * MIN, NIGHT + i * MIN, true, false).isEmpty());
        }
        assertEquals(WatchEngine.Verdict.UNKNOWN, e.verdict("airport", 0, NIGHT, true, false));
    }

    @Test public void lockOrLongIdleOneMissSuspectTwoMissesAlertOnce() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        assertTrue(e.tick(5 * MIN, NIGHT, true, false).isEmpty());
        assertEquals(WatchEngine.Verdict.SUSPECT, e.verdict("bus", 7 * MIN, NIGHT, true, false));
        assertTrue(e.tick(7 * MIN, NIGHT, true, false).isEmpty());
        List<WatchEngine.Alert> a = e.tick(12 * MIN, NIGHT, true, false);
        assertEquals(5, a.size());
        assertEquals(WatchEngine.Verdict.BOT_SUSPECT, a.get(0).verdict);
        // still down 30 min later: no duplicate alerts
        assertTrue(e.tick(42 * MIN, NIGHT, true, false).isEmpty());
    }

    @Test public void globalCapLimitsAlertsPerHour() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        e.tick(12 * MIN, NIGHT, true, false); // 5 alerts
        allAlive(e, 13 * MIN, 2);
        e.tick(13 * MIN, NIGHT, true, false); // 5 recoveries (not capped)
        List<WatchEngine.Alert> a = e.tick(25 * MIN, NIGHT, true, false);
        assertEquals(1, a.size()); // 6 per hour cap
        assertTrue(logged.contains("ALERT_CAPPED|traffic|BOT_SUSPECT"));
    }

    @Test public void networkDownIsNotBotFailure() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        assertTrue(e.tick(30 * MIN, NIGHT, false, false).isEmpty());
        assertEquals(WatchEngine.Verdict.NETWORK_DOWN, e.verdict("train", 30 * MIN, NIGHT, false, false));
    }

    @Test public void queryOnlyAndSendOnlyFailuresAreSeparated() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        e.onSignal(Signal.of("airport", Signal.Stage.QUERY, false, 2), MIN);
        e.onSignal(Signal.of("traffic", Signal.Stage.SEND, false, 2), MIN);
        List<WatchEngine.Alert> a = e.tick(2 * MIN, NIGHT, true, false);
        assertEquals(2, a.size());
        assertEquals(WatchEngine.Verdict.QUERY_FAIL, a.get(0).verdict);
        assertEquals("airport", a.get(0).botId);
        assertEquals(WatchEngine.Verdict.SEND_FAIL, a.get(1).verdict);
        // recovery path: query OK again -> one RECOVERED notice
        e.onSignal(Signal.of("airport", Signal.Stage.QUERY, true, 3), 3 * MIN);
        a = e.tick(3 * MIN, NIGHT, true, false);
        assertEquals(1, a.size());
        assertTrue(a.get(0).recovered);
        assertTrue(e.tick(4 * MIN, NIGHT, true, false).isEmpty());
    }

    @Test public void rebootVoidsOldMonotonicTimesAndRestoresState() {
        WatchEngine e = started("7");
        allAlive(e, 50 * MIN, 9);
        String saved = e.save();
        WatchEngine r = new WatchEngine(log);
        r.restore(saved);
        r.onStart("8"); // new boot: elapsed restarted near zero
        assertTrue(logged.contains("REBOOT_RESTORE|-|boot"));
        assertEquals(WatchEngine.Verdict.UNKNOWN, r.verdict("airport", MIN, NIGHT, true, false));
        assertTrue(r.tick(MIN, NIGHT, true, false).isEmpty());
        // seq restarts after reboot are accepted
        assertTrue(r.onSignal(Signal.of("airport", Signal.Stage.ALIVE, true, 1), 2 * MIN));
        assertEquals(WatchEngine.Verdict.OK, r.verdict("airport", 3 * MIN, NIGHT, true, false));
    }

    @Test public void processRestartSameBootKeepsAlertDedup() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        assertEquals(5, e.tick(12 * MIN, NIGHT, true, false).size());
        WatchEngine r = new WatchEngine(log);
        r.restore(e.save());
        r.onStart("7");
        assertTrue(r.tick(15 * MIN, NIGHT, true, false).isEmpty());
        assertFalse(r.onSignal(Signal.of("bus", Signal.Stage.ALIVE, true, 1), 16 * MIN));
    }

    @Test public void plannedStopAndOffHoursSilence() {
        WatchEngine e = started("7");
        allAlive(e, 0, 1);
        assertTrue(e.tick(60 * MIN, NIGHT, true, true).isEmpty());
        assertTrue(e.tick(60 * MIN, NOON, true, false).isEmpty());
        assertTrue(WatchPolicy.inWindow(NIGHT));
        assertFalse(WatchPolicy.inWindow(NOON));
        long at0829 = ZonedDateTime.of(2026, 12, 25, 8, 29, 0, 0, WatchPolicy.KST).toInstant().toEpochMilli();
        long at1630 = ZonedDateTime.of(2026, 12, 25, 16, 30, 0, 0, WatchPolicy.KST).toInstant().toEpochMilli();
        assertTrue(WatchPolicy.inWindow(at0829));
        assertTrue(WatchPolicy.inWindow(at1630));
        assertFalse(WatchPolicy.inWindow(at0829 + MIN));
    }

    @Test public void duplicateOrOldSeqRejected() {
        WatchEngine e = started("7");
        assertTrue(e.onSignal(Signal.of("subway", Signal.Stage.ALIVE, true, 5), 0));
        assertFalse(e.onSignal(Signal.of("subway", Signal.Stage.ALIVE, true, 5), MIN));
        assertFalse(e.onSignal(Signal.of("subway", Signal.Stage.ALIVE, true, 4), MIN));
    }

    @Test public void parserAcceptsCodesOnlyNoContent() {
        assertEquals("train", Signal.parse("train|SEND|FAIL|12").botId);
        assertNull(Signal.parse("train|SEND|FAIL|12|승객 메시지"));
        assertNull(Signal.parse("chat|ALIVE|OK|1"));
        assertNull(Signal.parse("train|ALIVE|OK|-1"));
        assertNull(Signal.parse("train|alive|OK|1"));
        assertNull(Signal.parse("train|ALIVE|OK|1 동대구"));
        assertNull(Signal.parse(null));
    }

    @Test public void restoreIgnoresMalformed() {
        WatchEngine e = new WatchEngine(log);
        e.restore("airport|x|y\nbogus|1|2|3|111|OK|-1\ntrain|7|abc|1|111|OK|-1\n");
        e.onStart("7");
        assertEquals(WatchEngine.Verdict.UNKNOWN, e.verdict("train", 0, NIGHT, true, false));
    }

    @Test public void eventLogKeepsCodesOnlyAndRotates() throws Exception {
        File dir = Files.createTempDirectory("ksw").toFile();
        File f = new File(dir, "watch.log");
        EventLog el = new EventLog(f, new EventLog.Clock() {
            public long wallMs() { return NIGHT; }
            public long elapsedMs() { return 5; }
            public String bootId() { return "7"; }
        });
        el.write("ALERT", "bus 승객 010-0000", "BOT_SUSPECT\n위조줄");
        String line = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertEquals("2026-12-24 22:00:00|7|5|ALERT|bus010-0000|BOT_SUSPECT\n", line);
        for (int i = 0; i < 6000; i++) el.write("SIGNAL", "bus", "ALIVE_OK");
        assertTrue(f.length() <= EventLog.MAX_BYTES);
        assertTrue(new File(dir, "watch.log.1").exists());
        assertTrue(el.tail(3).split("\n").length == 3);
    }
}
