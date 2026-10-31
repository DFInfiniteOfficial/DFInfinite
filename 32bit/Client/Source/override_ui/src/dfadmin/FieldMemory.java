package dfadmin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Remembers field values, the current view, the search text and recent commands between opens (the GUI rebuilds the window on every open). */
public final class FieldMemory {
    public static final String VIEW_QUICK = "quick";
    public static final String VIEW_RECENT = "recent";
    public static final String VIEW_SEARCH = "search";
    public static final int RECENT_MAX = 40;

    private static final Map VALUES = new HashMap();   // "word/param" -> String
    private static final List RECENT = new ArrayList();   // of String command lines, newest first
    private static String view = VIEW_QUICK;            // a category name, or one of the VIEW_ constants
    private static String search = "";
    private static boolean allErrors;

    private FieldMemory() {}

    public static String key(Command c, Param p) {
        return c.word + "/" + p.name;
    }

    public static String get(Command c, Param p) {
        Object v;
        synchronized (VALUES) {
            v = VALUES.get(key(c, p));
        }
        return v != null ? (String) v : p.defaultValue();
    }

    public static void put(Command c, Param p, String value) {
        synchronized (VALUES) {
            VALUES.put(key(c, p), value);
        }
    }

    public static String view() {
        return view;
    }

    public static void setView(String v) {
        view = v;
    }

    public static String search() {
        return search;
    }

    public static void setSearch(String s) {
        search = s == null ? "" : s;
    }

    public static boolean allErrors() {
        return allErrors;
    }

    public static void setAllErrors(boolean b) {
        allErrors = b;
    }

    public static void addRecent(String line) {
        if (line == null || line.trim().length() == 0) return;
        synchronized (RECENT) {
            RECENT.remove(line);
            RECENT.add(0, line);
            while (RECENT.size() > RECENT_MAX) RECENT.remove(RECENT.size() - 1);
        }
    }

    public static List recent() {
        synchronized (RECENT) {
            return new ArrayList(RECENT);
        }
    }

    public static void clearRecent() {
        synchronized (RECENT) {
            RECENT.clear();
        }
    }
}
