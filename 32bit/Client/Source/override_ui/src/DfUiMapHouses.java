// override_ui (map sharing pass, 2026-10-23; owner: player-housing markers on the world map - available house plots vs owned
// houses, the player's own house highlighted; Source/notes/ui_overhaul.md 6h).
//
// The world map's "Houses" layer reads its markers from here. The DATA SOURCE is the housing system's (another agent's fix,
// documented in Source/notes/housing_impl.md "Map marker data"); until that is wired this is a clean hook with no data:
//   DfUiMapHouses.set(list of House)   replace all markers (any thread; the map rebuilds on the next frame)
//   DfUiMapHouses.onLine(String)       a "[houses] ..." machine line, if the housing server sends one (em.a hands it here):
//        "[houses] full | plot <x> <z> <name> | owned <x> <z> <name> | mine <x> <z> <name>" starts a new set (replaces the old),
//        "[houses] more | ..." lines append to the set the last "full" started (a big list is split over several lines,
//        housing_impl.md 5 / 8), "[houses] clear" = no houses. A "more" with no "full" before it is ignored.
// Kinds: PLOT = free house plot, OWNED = somebody's house, MINE = the player's own house.
// Pure state + parsing, tested headless by ui_sim.
import java.util.ArrayList;
import java.util.List;

public final class DfUiMapHouses {
    public static final int PLOT = 0, OWNED = 1, MINE = 2;
    public static final String[] KIND_NAMES = {"House plot (available)", "Owned house", "Your house"};

    public static final class House {
        public int kind;
        public float x, z;
        public String name = "";

        public House(int kind, float x, float z, String name) {
            this.kind = kind;
            this.x = x;
            this.z = z;
            this.name = name == null ? "" : name;
        }
    }

    private static volatile List houses = new ArrayList();
    static volatile int changes;

    private DfUiMapHouses() {
    }

    /** the data hook: replace every house marker */
    public static void set(List list) {
        houses = list == null ? new ArrayList() : new ArrayList(list);
        changes++;
    }

    public static List all() {
        return houses;
    }

    public static int count(int kind) {
        List l = houses;
        int n = 0;
        for (int i = 0; i < l.size(); i++) if (((House)l.get(i)).kind == kind) n++;
        return n;
    }

    /** the machine part of a chat text ("[houses] ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[houses] ");
        return p < 0 ? null : text.substring(p + 9).trim();
    }

    /** the set being received: "full" starts it, "more" lines append to it, "clear" drops it (null = no "full" seen yet) */
    private static List receiving;

    public static void onLine(String line) {
        String[] parts = line.split(" \\| ");
        String head = parts[0].trim();
        if (head.equals("clear")) {
            receiving = null;
            set(null);
            return;
        }
        boolean full = head.startsWith("full"), more = head.startsWith("more");
        if (!full && !more) return;
        if (more && receiving == null) return;                 // a continuation without its start: ignored
        List l = full ? new ArrayList() : receiving;
        for (int i = 1; i < parts.length; i++) {
            String[] w = parts[i].trim().split(" ", 4);
            if (w.length < 3) continue;
            int k = w[0].equals("mine") ? MINE : w[0].equals("owned") ? OWNED : w[0].equals("plot") ? PLOT : -1;
            if (k < 0) continue;
            try {
                l.add(new House(k, Float.parseFloat(w[1]), Float.parseFloat(w[2]), w.length > 3 ? w[3] : ""));
            } catch (NumberFormatException ignored) {
            }
        }
        receiving = l;
        set(l);                                                // published after every line (the map rebuilds at most once a frame)
    }

    /** em.a: true when the notification was a "[houses] ..." machine line (read here, never shown) */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }

    /** tooltip lines */
    public static String[] hover(House h) {
        String kind = KIND_NAMES[Math.max(0, Math.min(2, h.kind))];
        return h.name.length() > 0 ? new String[]{h.name, kind} : new String[]{kind};
    }
}
