// override_ui (2026-10-23, Source/notes/chat_commands.md): our server-side chat commands typed as / commands.
// The client's own command manager (jmd) knows only the commands its proxies registered and answers anything else with
// "unknown command", so amh.d() asks bang() first: for one of OUR commands (and an access level that may use it) the line
// becomes the hidden chat line "!name args" (sent as say '...', taken by the server before any broadcast - the same machine
// channel the recall buttons use). The server stays the authority: it re-checks the access level and answers a non-GM with the
// stock "unknown command". For a lower access level the client does NOT intercept, so the stock jmd rejects the line itself
// (no hint that the command exists). Pure logic (no game classes): the simulator tests it.
public final class DfUiSlash {
    /** name, lowest account access level that may use it (mirrors the server tier ladder, DfChatCommands.TIER_MIN: Support 1, GM 15, Admin 16; the server re-checks) */
    static final String[] NAMES = {"attributes", "gmhelp", "gmcitybuild", "give", "unstuck", "citybuild", "partykick", "partyleader", "spawninfo", "arena", "ready", "testertoken", "badge"};
    static final int[] LEVELS = {15, 1, 15, 15, 0, 0, 0, 0, 15, 0, 0, 15, 1};   // [arena 2026-10-23] /arena, /ready: every player, ONLY on an arena server (DfUiArena.seen)   // partykick / partyleader: every player, the server checks "party leader" (party_impl.md 8)

    static final int SUPPORT = 1;

    private DfUiSlash() {
    }

    /** line = the chat input without the leading slash; returns the hidden chat line ("!name args") or null (not ours / not allowed) */
    public static String bang(String line, int accessLevel) {
        if (line == null) return null;
        String t = line.trim();
        if (t.length() == 0 || t.charAt(0) == '!') return null;
        int sp = t.indexOf(' ');
        String word = (sp < 0 ? t : t.substring(0, sp)).toLowerCase();
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(word)) {
                if (accessLevel < LEVELS[i]) return null;
                if ((word.equals("arena") || word.equals("ready")) && !DfUiArena.seen && !(DfUiMode.active && DfUiMode.modeId.equals("arena"))) return null;   // not an arena server (no "[mode] hello 1 arena", no [arena] line): the stock "unknown command"
                // /unstuck <First Last> (Support+) is the staff version for another player; without a name, or for a Player, it is the player's own !unstuck
                if (word.equals("unstuck")) return sp < 0 || accessLevel < SUPPORT ? "!unstuck" : "!gmunstuck" + t.substring(sp);
                return "!" + word + (sp < 0 ? "" : t.substring(sp));
            }
        }
        return null;
    }
}
