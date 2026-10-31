// [arena mode 2026-10-23, ARENA_MODE.md (old map lab, not in the workspace); Research/Notes/notes/arena_server_vps.md 7] The client side of the arena game mode. INERT on every
// server that is not an arena server: nothing happens until the server sends an "[arena] ..." machine line (DfUiArena.seen), and
// only arena servers (DfArena) send them - the main server never does, so its players see no change at all.
// The server (DfArena) sends machine lines in chat notifications; they are read here and never shown (em.a hands them over,
// like DfUiRecall's "[recall] ..."):
//     [arena] in                    you are a participant of the running match: your spells need no reagents and your bow
//                                   no arrows (DfUiArenaRules lifts the CLIENT's own constraint check, which would otherwise
//                                   refuse the cast before it reaches the server; the server applies the same rule itself)
//     [arena] out                   back to the normal rules
//     [arena] state <s> type=<t> left=<n> team=<t> ready=<0|1> in=<0|1>    the match board state (kept for the UI)
//     [arena] team <t>, [arena] result <who> <text>
// Big texts (countdown, FIGHT!, the winner) come from the server as the game's own on-screen notifications.
// Pure logic, no game classes: the simulator / headless checks call onLine directly.
public final class DfUiArena {
    private DfUiArena() {
    }

    /** true while the server says this character fights in the running match (read by DfUiArenaRules) */
    public static volatile boolean in = false;
    public static volatile String state = "idle", type = "none", team = "none", lastResult = "";
    public static volatile int left = 0;
    public static volatile boolean ready = false;
    public static volatile int lines = 0;
    /** [arena 2026-10-23] true once THIS server sent an "[arena] ..." line (only arena servers do): until then every arena hook
     *  is inert - no /arena or /ready, no change to the reagent / ammunition check (one client for every server) */
    public static volatile boolean seen = false;

    /** the machine part of a chat text ("[arena] in") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[arena] ");
        if (p < 0) return null;
        return text.substring(p + 8).trim();
    }

    public static void onLine(String line) {
        String[] w = line.trim().split("\\s+");
        if (w.length == 0) return;
        lines++;
        seen = true;
        if (w[0].equals("in")) {
            in = true;
        } else if (w[0].equals("out")) {
            in = false;
        } else if (w[0].equals("team") && w.length > 1) {
            team = w[1];
        } else if (w[0].equals("result")) {
            lastResult = line.substring(Math.min(line.length(), 7)).trim();
        } else if (w[0].equals("state")) {
            if (w.length > 1) state = w[1];
            for (int i = 2; i < w.length; i++) {
                int eq = w[i].indexOf('=');
                if (eq < 0) continue;
                String k = w[i].substring(0, eq), v = w[i].substring(eq + 1);
                if (k.equals("type")) type = v;
                else if (k.equals("team")) team = v;
                else if (k.equals("left")) left = parse(v);
                else if (k.equals("ready")) ready = v.equals("1");
                else if (k.equals("in")) in = v.equals("1");
            }
        }
    }

    static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** em.a hook: a server notification carrying an "[arena] ..." machine line is read here and not shown */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;                       // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }
}
