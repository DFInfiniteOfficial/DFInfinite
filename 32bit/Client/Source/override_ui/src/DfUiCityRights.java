// override_ui (city build rights, 2026-10-23; owner: "Only members of a certain rank should be able to build";
// Source/notes/ui_overhaul.md 5j, server side Source/notes/holdings_impl.md 9).
//
// What the server says about the player's right to build in his clan's cities. The GameLogic sends, whenever the City
// Builder's structure list is asked for (opening it) and after "!citybuild" in chat, a chat notification with the machine
// line "[citybuild] status clan=<0|1> rank=<r> min=<m> can=<0|1> leader=<0|1> mayor=<0|1> default=<0|1> name=<Clan Name>"
// (rank / min = SFClanAccessLevelType ordinals: 1 Recruit .. 5 Lieutenant .. 9 General, 10 Supreme General); a refused
// build also brings "[citybuild] refused rank min=<m> rank=<r>". em.a hands every server notification here first: a
// machine line is read and never shown or kept (like DfUiRecall's "[recall] ..."); the readable line before it stays in
// the System tab. DfUiCityBuilder shows the window read-only while viewOnly() (no Build / Upgrade button, a "View only"
// chip and the rule in words). The server is the authority: it refuses a build anyway.
// Pure state + parsing (no game classes in parse / format), so the simulator tests it headless.
public final class DfUiCityRights {
    static final String[] RANKS = {"No Member", "Recruit", "Private", "Corporal", "Sergeant", "Lieutenant", "Captain", "Major",
        "Colonel", "General", "Supreme General"};

    static boolean known;          // a status / refusal has been seen this session
    static boolean can = true;     // may build (unknown = true: the server decides)
    static boolean leader;
    static int rank = -1, min = 5;
    static String clan = "";
    static int changes;            // bumped on every line (the City Builder rebuilds)

    private DfUiCityRights() {
    }

    /** the machine part of a chat text ("[citybuild] status ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[citybuild] ");
        if (p < 0) return null;
        return text.substring(p + 12).trim();
    }

    public static void onLine(String line) {
        String[] w = line.trim().split("\\s+");
        if (w.length == 0) return;
        changes++;
        if (w[0].equals("status") || w[0].equals("refused")) {
            for (int i = 1; i < w.length; i++) {
                int eq = w[i].indexOf('=');
                if (eq < 0) continue;
                String k = w[i].substring(0, eq), v = w[i].substring(eq + 1);
                if (k.equals("name")) {                        // the clan name is the rest of the line (it may have spaces)
                    int at = line.indexOf(" name=");
                    clan = at >= 0 ? line.substring(at + 6).trim() : v;
                    break;
                }
                try {
                    if (k.equals("rank")) rank = Integer.parseInt(v);
                    else if (k.equals("min")) min = Integer.parseInt(v);
                    else if (k.equals("can")) can = v.equals("1");
                    else if (k.equals("leader")) leader = v.equals("1");
                } catch (NumberFormatException ignored) {
                }
            }
            if (w[0].equals("refused") && w.length > 1 && w[1].equals("rank")) can = false;
            if (w[0].equals("status") || (w.length > 1 && w[1].equals("rank"))) known = true;
        }
    }

    /** the server said this player may not build (the City Builder is read-only) */
    public static boolean viewOnly() {
        return known && !can;
    }

    public static String rankName(int r) {
        return r >= 0 && r < RANKS.length ? RANKS[r] : "?";
    }

    /** "Lieutenant and above" / "only the leader" */
    public static String rule() {
        return min >= 10 ? "only the clan leader" : rankName(min) + " and above";
    }

    /** one sentence for the City Builder */
    public static String why() {
        return "Your rank (" + rankName(rank) + ") can only look: in " + (clan.length() > 0 ? clan : "your clan") + " " + rule()
                + " can build. Ask your clan leader.";
    }

    /** em.a: true when the notification was a "[citybuild] ..." machine line (read here, never shown) */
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
