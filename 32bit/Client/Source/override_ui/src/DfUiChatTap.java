// override_ui (2026-10-23, Source/notes/admin_menu.md section 11): the last chat lines the client received, for the
// admin window's "Server replies" pane (what the server answered a command: gm_list_players, inventory lists, errors).
// em.a(history, line) offers every incoming line after its display text is computed. Pure Java, ring buffer, never
// throws; it ships with the New UI (it names no admin class) and costs one small list.
import java.util.ArrayList;
import java.util.List;

public final class DfUiChatTap {
    public static final int MAX = 200;
    private static final Object LOCK = new Object();
    private static final List LINES = new ArrayList();   // Line
    private static long generation;

    public static final class Line {
        public final long millis;
        public final String text;
        public final boolean server;     // a server notification (system / command reply), not a player's chat line

        Line(long millis, String text, boolean server) {
            this.millis = millis;
            this.text = text;
            this.server = server;
        }
    }

    private DfUiChatTap() {
    }

    /** em.a: one incoming line (history = replayed from the saved chat log, skipped) */
    public static void offer(String text, boolean server, boolean history) {
        if (history || text == null) return;
        String t = text.trim();
        if (t.length() == 0) return;
        try {
            synchronized (LOCK) {
                LINES.add(new Line(System.currentTimeMillis(), t, server));
                if (LINES.size() > MAX) LINES.remove(0);
                generation++;
            }
        } catch (Throwable e) {
            // never break the chat
        }
    }

    public static long generation() {
        synchronized (LOCK) {
            return generation;
        }
    }

    /** newest last; serverOnly drops players' chat lines */
    public static List snapshot(boolean serverOnly, int max) {
        List out = new ArrayList();
        synchronized (LOCK) {
            for (int i = LINES.size() - 1; i >= 0 && out.size() < max; i--) {
                Line l = (Line) LINES.get(i);
                if (serverOnly && !l.server) continue;
                out.add(0, l);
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
