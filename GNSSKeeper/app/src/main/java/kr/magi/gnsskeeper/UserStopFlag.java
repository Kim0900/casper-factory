package kr.magi.gnsskeeper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * G1V4 P1 (카산드라 #8025): durable "the user stopped Keeper" flag, independent of SharedPreferences.
 *
 * ACTION_STOP writes this flag (fsync) BEFORE committing run_intent=false. A system STICKY re-creation checks it
 * first, so a failed prefs commit followed by process death can no longer restore a session the user stopped.
 * Only an explicit start from the app clears it, and only after that start's own state commit succeeded.
 * If clearing fails the flag stays set: the failure direction is "no automatic restart", never "unwanted restart".
 * Pure java.io so it is exercised by JVM tests.
 */
final class UserStopFlag {
    static final String NAME = "user_stop.flag";
    private final File file;

    UserStopFlag(File dir) { this.file = new File(dir, NAME); }

    /** @return true when the flag is durably on disk. */
    boolean set() {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) return false;
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write('1');
                out.getFD().sync();
            }
            return file.isFile();
        } catch (IOException | SecurityException ex) {
            return false;
        }
    }

    boolean isSet() {
        try { return file.exists(); } catch (SecurityException ex) { return true; } // unreadable → assume stopped
    }

    /** @return true when the flag is gone afterwards. */
    boolean clear() {
        try { return !file.exists() || file.delete() || !file.exists(); }
        catch (SecurityException ex) { return false; }
    }
}
