package kr.magi.mirror.common;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Stutter metrics only (Q-1217-C72 [5]): frames, drops, bytes per window and queue length.
 * It measures and never adjusts bitrate, queue size or retry behaviour. Pure Java for JVM tests.
 */
public final class FlowMeter {
    public static final String FIELDS = "elapsed_ms,flow,frames,dropped_queue_full,dropped_stale,kbps,queue_max";
    static final int MAX_ROWS = 600;
    private final long windowMillis;
    private final ArrayDeque<String> rows = new ArrayDeque<>();
    private long windowStart = -1, windowBytes, windowFrames, windowQueueFull, windowStale;
    private int windowQueueMax;
    public long totalFrames, totalBytes, totalQueueFull, totalStale;

    public FlowMeter(long windowMillis) { this.windowMillis = windowMillis; }

    public synchronized void frame(int bytes, long now) { roll(now); windowFrames++; windowBytes += bytes; totalFrames++; totalBytes += bytes; }
    public synchronized void droppedQueueFull(long now) { roll(now); windowQueueFull++; totalQueueFull++; }
    public synchronized void droppedStale(long now) { roll(now); windowStale++; totalStale++; }
    public synchronized void queue(int length, long now) { roll(now); windowQueueMax = Math.max(windowQueueMax, length); }

    /** Closes the current window when it is at least windowMillis old. Keeps only the newest MAX_ROWS rows. */
    public synchronized void roll(long now) {
        if (windowStart < 0) { windowStart = now; return; }
        long span = now - windowStart;
        if (span < windowMillis) return;
        long kbps = windowBytes * 8L / Math.max(1, span);
        rows.addLast(now + ",flow," + windowFrames + "," + windowQueueFull + "," + windowStale + "," + kbps + "," + windowQueueMax);
        while (rows.size() > MAX_ROWS) rows.removeFirst();
        windowStart = now; windowBytes = 0; windowFrames = 0; windowQueueFull = 0; windowStale = 0; windowQueueMax = 0;
    }

    public synchronized List<String> rows() { return new ArrayList<>(rows); }
    public synchronized String summary() {
        return "flow_total_frames=" + totalFrames + "\nflow_total_bytes=" + totalBytes + "\nflow_dropped_queue_full=" + totalQueueFull
                + "\nflow_dropped_stale=" + totalStale + "\n";
    }
}
