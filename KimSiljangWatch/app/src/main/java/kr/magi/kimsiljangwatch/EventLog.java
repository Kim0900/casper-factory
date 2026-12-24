package kr.magi.kimsiljangwatch;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * Append-only local log in app-private storage (no backup, no upload).
 * Line: KST time | boot id | elapsed ms | kind | bot | code. Codes only.
 * Size-capped with one rotation file so a stuck loop cannot fill the disk.
 */
public final class EventLog implements WatchEngine.Log {
    static final long MAX_BYTES = 256 * 1024;
    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(WatchPolicy.KST);

    public interface Clock { long wallMs(); long elapsedMs(); String bootId(); }

    private final File file;
    private final Clock clock;

    public EventLog(File file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    private static String clean(String s) {
        if (s == null) return "-";
        String c = s.replaceAll("[^A-Za-z0-9_\\-]", "");
        return c.isEmpty() ? "-" : (c.length() > 32 ? c.substring(0, 32) : c);
    }

    @Override
    public synchronized void write(String kind, String botId, String code) {
        String line = FMT.format(Instant.ofEpochMilli(clock.wallMs())) + "|"
                + clean(clock.bootId()) + "|" + clock.elapsedMs() + "|" + clean(kind) + "|"
                + clean(botId) + "|" + clean(code) + "\n";
        try {
            if (file.length() + line.length() > MAX_BYTES) {
                File old = new File(file.getPath() + ".1");
                if (old.exists() && !old.delete()) return;
                if (!file.renameTo(old)) return;
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true),
                    StandardCharsets.UTF_8)) {
                w.write(line);
            }
        } catch (IOException ignored) {
            // logging must never crash the watchdog
        }
    }

    /** Last n lines for the status screen. */
    public synchronized String tail(int n) {
        try {
            if (!file.exists()) return "";
            java.util.List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - n);
            return String.join("\n", lines.subList(from, lines.size()));
        } catch (IOException e) {
            return "";
        }
    }
}
