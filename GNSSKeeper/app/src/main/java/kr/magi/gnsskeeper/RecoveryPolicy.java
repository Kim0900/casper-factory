package kr.magi.gnsskeeper;

import java.util.Iterator;

/**
 * v0.3 (§18-6, authoritative constants §18-0): restore order for a system STICKY re-creation.
 * halted → run_intent → prior exit reason → same-boot monotonic loop window → persist attempt
 * (fail closed) → only then may the caller touch foreground service / location.
 */
final class RecoveryPolicy {
    static final long LOOP_WINDOW_MS = 10L * 60L * 1000L;
    static final int MAX_RESTARTS_IN_WINDOW = 3;
    static final int MAX_CONSECUTIVE_START_FAILURES = 2;
    /** A restart counts as a success only if the first valid fix arrived and the session survived this long. */
    static final long SUCCESS_AFTER_MS = 60_000L;

    enum Outcome { RESTORE, SKIP_HALTED, SKIP_NOT_RUNNING, SKIP_USER_STOP, HALT_LOOP, HALT_COMMIT_FAIL }

    private RecoveryPolicy() { }

    static Outcome onSystemRestart(RecoveryState.Store store, RecoveryState s, ExitReasons.Kind priorExit,
            int bootCount, long elapsedMs) {
        return onSystemRestart(store, s, false, priorExit, bootCount, elapsedMs);
    }

    /**
     * @param userStopFlag durable stop flag (UserStopFlag). Checked right after halted so that a stop whose prefs
     *                     commit failed (run_intent may still read true) is never restored. G1V4 P1.
     */
    static Outcome onSystemRestart(RecoveryState.Store store, RecoveryState s, boolean userStopFlag,
            ExitReasons.Kind priorExit, int bootCount, long elapsedMs) {
        if (s.halted) return Outcome.SKIP_HALTED;                       // 1. halted first, before anything else
        if (userStopFlag) {                                              // 1b. durable in-app stop marker
            if (s.runIntent) { s.runIntent = false; s.sessionClosed = true; store.commit(s); } // best effort repair
            return Outcome.SKIP_USER_STOP;
        }
        if (!s.runIntent) return Outcome.SKIP_NOT_RUNNING;               // 2. user switched it off in the app
        if (priorExit == ExitReasons.Kind.USER_STOP) {                   // 3. Task Manager / force stop
            s.runIntent = false;
            store.commit(s);                                             // best effort: not restoring either way
            return Outcome.SKIP_USER_STOP;
        }
        int recent = 0;                                                  // 4. same boot, monotonic window only
        for (Iterator<long[]> it = s.history.iterator(); it.hasNext(); ) {
            long[] h = it.next();
            boolean sameBoot = h[0] == bootCount && bootCount >= 0;
            boolean inWindow = sameBoot && elapsedMs >= h[1] && elapsedMs - h[1] <= LOOP_WINDOW_MS;
            if (inWindow) recent++; else it.remove();
        }
        if (recent >= MAX_RESTARTS_IN_WINDOW || s.consecutiveFailures >= MAX_CONSECUTIVE_START_FAILURES) {
            s.halted = true;
            store.commit(s);
            return Outcome.HALT_LOOP;
        }
        s.history.add(new long[]{bootCount, elapsedMs});                 // 5. persist the attempt BEFORE risky work
        s.consecutiveFailures++;                                         //    undone only by onRestoreSucceeded
        if (!store.commit(s)) return Outcome.HALT_COMMIT_FAIL;           //    fail closed
        return Outcome.RESTORE;
    }

    /** First valid fix arrived and the session lived SUCCESS_AFTER_MS. */
    static boolean onRestoreSucceeded(RecoveryState.Store store, RecoveryState s) {
        s.consecutiveFailures = 0;
        return store.commit(s);
    }

    /** Explicit start from the app screen: the ONLY way to clear a halt. */
    static boolean onManualStart(RecoveryState.Store store, RecoveryState s, String mode) {
        s.runIntent = true; s.lastMode = mode; s.halted = false;
        s.consecutiveFailures = 0; s.history.clear();
        return store.commit(s);
    }

    /** Result of an in-app stop. {@code durable} = at least one of flag/prefs landed, so no sticky restore. */
    static final class StopResult {
        final boolean flagWritten, prefsCommitted;
        StopResult(boolean flagWritten, boolean prefsCommitted) { this.flagWritten = flagWritten; this.prefsCommitted = prefsCommitted; }
        boolean durable() { return flagWritten || prefsCommitted; }
    }

    /**
     * In-app stop (G1V4 P1). Order: durable flag first, then prefs (retried once). The flag alone is enough to
     * block a later STICKY restore even if prefs never landed.
     */
    static StopResult onUserStop(RecoveryState.Store store, RecoveryState s, UserStopFlag flag) {
        boolean flagOk = flag != null && flag.set();
        s.runIntent = false; s.sessionClosed = true;
        boolean prefsOk = store.commit(s) || store.commit(s);
        return new StopResult(flagOk, prefsOk);
    }

    /** Legacy form (no flag) — prefs only. */
    static boolean onUserStop(RecoveryState.Store store, RecoveryState s) {
        return onUserStop(store, s, null).prefsCommitted;
    }

    /**
     * Explicit start: commit the new state first; clear the stop flag only if that commit landed.
     * @return true when the state committed. Auto restore is armed only if this is true AND {@code flagCleared[0]};
     *         a flag-clear failure keeps the flag (auto restore stays blocked — safe direction).
     */
    static boolean onManualStart(RecoveryState.Store store, RecoveryState s, String mode, UserStopFlag flag, boolean[] flagCleared) {
        boolean ok = onManualStart(store, s, mode);
        boolean cleared = ok && (flag == null || flag.clear());
        if (flagCleared != null && flagCleared.length > 0) flagCleared[0] = cleared;
        return ok;
    }
}
