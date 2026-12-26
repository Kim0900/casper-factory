package kr.magi.gnsskeeper;

/**
 * v0.3 (§18-0) per-session HARD cap, raised 20 → 100 MB in v0.4 (대표 지시 12/27: 약 7시간에서 기록이 멈춤 #8528),
 * applied over the whole session folder, metadata included.
 * The last 64 KB is reserved for terminal/recovery events. Summary rows stop at cap − reserve;
 * nothing is ever written past the hard cap.
 */
final class LogBudget {
    static final long HARD_CAP_BYTES = 100L * 1024L * 1024L;
    static final long TERMINAL_RESERVE_BYTES = 64L * 1024L;
    /**
     * G1V4 P1 (카산드라 #8025): session.json is rewritten via session.json.tmp → rename, so while the new copy is
     * being written the OLD session.json and the NEW tmp coexist on disk. Rows (summary and terminal) therefore
     * always leave room for one extra copy of the current metadata plus this slack (new metadata may be a little
     * larger, e.g. end_reason/state filled in).
     */
    static final long METADATA_SLACK_BYTES = 1024L;

    private final long hardCap, reserve, slack;
    private long used, metadata, orphan;
    private boolean capped;

    LogBudget() { this(HARD_CAP_BYTES, TERMINAL_RESERVE_BYTES, METADATA_SLACK_BYTES); }
    LogBudget(long hardCap, long reserve) { this(hardCap, reserve, METADATA_SLACK_BYTES); }
    LogBudget(long hardCap, long reserve, long slack) {
        if (reserve < 0 || reserve >= hardCap) throw new IllegalArgumentException("reserve");
        if (slack < 0 || slack >= hardCap - reserve) throw new IllegalArgumentException("slack");
        this.hardCap = hardCap; this.reserve = reserve; this.slack = slack;
    }

    /** Ordinary rows. Returns false (and latches capped) once the summary area is exhausted. */
    synchronized boolean trySummary(long bytes) {
        if (capped) return false;
        if (used + metadata + bytes > hardCap - reserve - rewriteHeadroom()) { capped = true; return false; }
        used += bytes;
        return true;
    }

    /** Terminal/recovery events may use the reserve but never exceed the hard cap. */
    synchronized boolean tryTerminal(long bytes) {
        if (used + metadata + bytes > hardCap - rewriteHeadroom()) return false;
        used += bytes;
        return true;
    }

    /** Room kept for the temporary second copy during a metadata rewrite. */
    private long rewriteHeadroom() { return metadata + slack; }

    /**
     * Before writing session.json.tmp: the peak on disk is rows + old session.json + new tmp (+ any orphan tmp).
     * Returns false if that peak would exceed the hard cap; nothing is written then.
     */
    synchronized boolean beginMetadataRewrite(long newBytes) {
        return used + orphan + metadata + newBytes <= hardCap;
    }

    /** Rename succeeded: only the new copy remains. */
    synchronized void commitMetadata(long newBytes) { metadata = newBytes; }

    /**
     * Rename failed. If the tmp file could not be deleted it keeps occupying disk: account it so later writes
     * still respect the hard cap. If it was deleted, nothing changes.
     */
    synchronized void abortMetadataRewrite(long tmpBytes, boolean tmpStillOnDisk) {
        if (tmpStillOnDisk) orphan += tmpBytes;
    }

    /** Kept for compatibility with existing callers/tests: single-copy accounting check. */
    synchronized boolean setMetadata(long bytes) {
        if (!beginMetadataRewrite(bytes)) return false;
        commitMetadata(bytes);
        return true;
    }

    synchronized boolean capped() { return capped; }
    synchronized long total() { return used + metadata + orphan; }
}
