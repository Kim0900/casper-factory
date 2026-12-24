package kr.magi.kimsiljangwatch;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;

/** Fixed thresholds from Q-1222-Y1 PASS #8844. */
public final class WatchPolicy {
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    public static final long INTERVAL_MS = 300_000L;      // 300 s liveness
    public static final long GRACE_MS = 60_000L;          // jitter allowance per interval
    public static final int ALERT_AFTER_MISSES = 2;        // 1 miss = SUSPECT, 2 = BOT_SUSPECT
    public static final long REPEAT_SUPPRESS_MS = 3_600_000L; // same incident re-alert at most hourly
    public static final int MAX_ALERTS_PER_HOUR = 6;      // global cap (no alert storms)
    public static final LocalTime WINDOW_START = LocalTime.of(16, 30);
    public static final LocalTime WINDOW_END = LocalTime.of(8, 30);

    private WatchPolicy() {}

    /** Operating window 16:30 to next-day 08:30 KST. */
    public static boolean inWindow(long wallMs) {
        LocalTime t = Instant.ofEpochMilli(wallMs).atZone(KST).toLocalTime();
        return !t.isBefore(WINDOW_START) || t.isBefore(WINDOW_END);
    }

    /** Number of missed 300 s intervals for a gap (grace applied per interval). */
    public static int missedIntervals(long gapMs) {
        if (gapMs <= INTERVAL_MS + GRACE_MS) return 0;
        if (gapMs <= 2 * INTERVAL_MS + GRACE_MS) return 1;
        return (int) Math.min(1000, gapMs / INTERVAL_MS);
    }
}
