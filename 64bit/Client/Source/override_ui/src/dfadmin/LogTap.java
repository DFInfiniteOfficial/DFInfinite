package dfadmin;

import java.util.ArrayList;
import java.util.List;

/**
 * Ring buffer fed by the game's logger (the override of dkh calls onLog from dkh.c before its own level check).
 * Thread-safe: dkh.c is called from every game thread; the admin window polls from the GUI thread.
 * Keeps warnings and errors (level >= 4, where dkh's levels are 0 Debug .. 5 Error, 6 Fatal).
 */
public final class LogTap {
    public static final int MAX = 300;
    private static final Object LOCK = new Object();
    private static final List LINES = new ArrayList();   // of Entry
    private static long generation;
    private static long total;

    public static final class Entry {
        public final long seq;
        public final int level;
        public final String tag;
        public final String message;
        public final long millis;

        Entry(long seq, int level, String tag, String message) {
            this.seq = seq;
            this.level = level;
            this.tag = tag;
            this.message = message;
            this.millis = System.currentTimeMillis();
        }

        /** The chat system and its proxies: what a typed command prints when it rejects the input. */
        public boolean isChatRelated() {
            String t = tag == null ? "" : tag;
            return t.indexOf("Chat") >= 0 || t.indexOf("/log>") >= 0 || t.indexOf("SFResourceConstants") >= 0
                    || t.indexOf("SFListItemTree") >= 0 || t.indexOf("Admin") >= 0;
        }

        public String levelName() {
            switch (level) {
                case 6: return "FATAL";
                case 5: return "ERROR";
                case 4: return "WARN";
                case 3: return "NOTE";
                default: return "INFO";
            }
        }
    }

    private LogTap() {}

    /** Called by dkh.c(level, tag, message). Never throws. */
    public static void onLog(int level, String tag, String message) {
        if (level < 4) return;
        try {
            synchronized (LOCK) {
                total++;
                LINES.add(new Entry(total, level, tag, message));
                if (LINES.size() > MAX) LINES.remove(0);
                generation++;
            }
        } catch (Throwable t) {
            // a logger hook must never break the logger
        }
    }

    /** Lines the admin window itself adds (sent commands, local errors). */
    public static void note(String message) {
        onLog(4, "AdminMenu", message);
    }

    public static long generation() {
        synchronized (LOCK) {
            return generation;
        }
    }

    /** Newest last. chatOnly keeps the chat-command related tags only. */
    public static List snapshot(boolean chatOnly, int max) {
        List out = new ArrayList();
        synchronized (LOCK) {
            for (int i = LINES.size() - 1; i >= 0 && out.size() < max; i--) {
                Entry e = (Entry) LINES.get(i);
                if (chatOnly && !e.isChatRelated()) continue;
                out.add(0, e);
            }
        }
        return out;
    }

    public static void clear() {
        synchronized (LOCK) {
            LINES.clear();
            generation++;
        }
    }
}
