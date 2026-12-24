package kr.magi.kimsiljangwatch;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * One liveness/stage signal from a bot. Only whitelisted codes are kept:
 * bot_id, stage, result code, seq. Message text, chat names, passenger or
 * query content are never accepted (Q-1222-Y1 #8843 C76 input).
 *
 * The signal IPC from MessengerBotR is NOT wired in v0.1.0 (Y1: authenticated
 * local IPC only after approval of bot changes and compatibility tests).
 * Until then every bot stays UNKNOWN on the device; the parser exists so the
 * contract is fixed and tested.
 */
public final class Signal {
    public static final List<String> BOTS = Collections.unmodifiableList(
            Arrays.asList("airport", "traffic", "bus", "train", "subway"));

    public enum Stage { ALIVE, QUERY, RECEIVE, SEND }

    public final String botId;
    public final Stage stage;
    public final boolean ok;
    public final long seq;

    private Signal(String botId, Stage stage, boolean ok, long seq) {
        this.botId = botId;
        this.stage = stage;
        this.ok = ok;
        this.seq = seq;
    }

    public static Signal of(String botId, Stage stage, boolean ok, long seq) {
        if (!BOTS.contains(botId)) throw new IllegalArgumentException("unknown bot");
        if (seq < 0) throw new IllegalArgumentException("seq");
        return new Signal(botId, stage, ok, seq);
    }

    /**
     * Strict parser for "bot|STAGE|OK|seq" (max 64 chars). Returns null for
     * anything else, so free text can never reach the log.
     */
    public static Signal parse(String line) {
        if (line == null || line.length() > 64) return null;
        String[] p = line.split("\\|", -1);
        if (p.length != 4) return null;
        if (!BOTS.contains(p[0])) return null;
        Stage stage;
        try {
            stage = Stage.valueOf(p[1]);
        } catch (IllegalArgumentException e) {
            return null;
        }
        boolean ok;
        if ("OK".equals(p[2])) ok = true;
        else if ("FAIL".equals(p[2])) ok = false;
        else return null;
        if (!p[3].matches("[0-9]{1,12}")) return null;
        return new Signal(p[0], stage, ok, Long.parseLong(p[3]));
    }
}
