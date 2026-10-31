/*
 * [game mode protocol 2026-10-24, Source/notes/game_mode_protocol.md] The SERVER half of the generic "game mode / rules" channel
 * between a server and the official New UI client. GameLogic only, default package (game classes).
 *
 * A server that runs a game mode (the arena today; a siege server later) announces it to every player with machine lines in
 * chat notifications (NOTIFICATION_GENERIC, the channel [recall] / [portal] / [houses] already use). The New UI (DfUiMode) reads
 * them, never shows them, and enables ONLY what was announced; a server that announces nothing (the main server) changes
 * nothing on the client. The server stays the authority for every rule: the client only shows windows and lifts its own
 * pre-send checks (the reagent / arrow check) while the server says a rule is on for this player.
 *
 *   server -> client      "[mode] <verb> ..."   hello, team, zone, rule, state, me, roster, open, close, notice, bye
 *   client -> server      "!mode <verb> ..."    hello (ack), join, ready, vote, leave, refresh, ... (a hidden chat line)
 *
 * This class knows nothing about any one mode: a mode registers a Handler (verbs from the client) and calls the emitters.
 * Rules are kept per player here as well (rule(...) records + sends), so the server's own patched checks (DfArenaRules)
 * read the SAME switch the client was told about (ruleOn).
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DfGameMode {
    private DfGameMode() {
    }

    /** protocol version announced in "hello" (the client accepts 1) */
    public static final int VERSION = 1;
    /** a machine line is at most this long; rosters are split into parts ("roster <team> <i>/<n> ...") */
    public static final int CHUNK = Integer.getInteger("dfhost.mode.chunkChars", 1800).intValue();

    public interface Handler {
        /** a "!mode <verb> args" line of a player (verb lower case); level = the account access level */
        void action(jis pso, String verb, String[] args, int level);

        /** the full picture for one player (after "hello" / "refresh") */
        void snapshot(jis pso);
    }

    static Handler handler;
    static String modeId = "", title = "";
    static int linesSent = 0, actions = 0;

    /** M -> rule name -> on */
    static final Map<Integer, Map<String, Boolean>> rules = new HashMap<Integer, Map<String, Boolean>>();
    /** M of players whose client acknowledged the protocol ("!mode hello <v>") - only they get windows instead of chat text */
    static final Set<Integer> acked = new HashSet<Integer>();

    public static void install(String id, String modeTitle, Handler h) {
        modeId = id;
        title = modeTitle;
        handler = h;
    }

    public static boolean on() {
        return handler != null;
    }

    static int m(jis pso) {
        return pso == null || pso.getGUID() == null ? -1 : pso.getGUID().getObjectSpaceGUID();
    }

    // ------------------------------------------------------------------ emitters

    public static void line(jis pso, String text) {
        if (pso == null) return;
        // [2026-10-24] a client that has not acknowledged the channel (an older client, which would SHOW these lines in its
        // chat) gets nothing but the one "hello" per world entry; everything else starts with its "!mode hello 1"
        if (!text.startsWith("hello ") && !acked(pso)) return;
        try {
            DfChatCommands.say(pso, "[mode] " + text, false);
            linesSent++;
        } catch (Throwable t) {
            // the player left
        }
    }

    /** a new world entry: forget what this player's client knew, announce the mode (the client resets on hello) */
    public static void hello(jis pso) {
        int m = m(pso);
        rules.remove(m);
        acked.remove(m);
        line(pso, "hello " + VERSION + " " + modeId + " " + clean(title));
    }

    public static void team(jis pso, String id, int rgb, String label) {
        line(pso, "team " + id + " " + hex(rgb) + " " + clean(label));
    }

    /** an area the client may show or use for a zone rule: circle <x> <z> <r> <y0> <y1> or box <x0> <x1> <z0> <z1> <y0> <y1>; flags e.g. sealed */
    public static void zone(jis pso, String id, String shape, String flags) {
        line(pso, "zone " + id + " " + shape + (flags == null || flags.length() == 0 ? "" : " " + flags));
    }

    /** a rule for this player: value "on", "off" or "zone:<id>" (only inside that zone). Recorded for the server's own checks. */
    public static void rule(jis pso, String name, String value) {
        rule(pso, name, value, false);
    }

    /** force = send even when unchanged (a full snapshot) */
    public static void rule(jis pso, String name, String value, boolean force) {
        int m = m(pso);
        Map<String, Boolean> r = rules.get(m);
        if (r == null) rules.put(m, r = new HashMap<String, Boolean>());
        Boolean before = r.get(name);
        boolean now = !"off".equals(value);
        r.put(name, Boolean.valueOf(now));
        if (force || before == null || before.booleanValue() != now) line(pso, "rule " + name + " " + value);
    }

    /** the server's own check: is the rule on for this player (M)? */
    public static boolean ruleOn(int m, String name) {
        Map<String, Boolean> r = rules.get(m);
        Boolean b = r == null ? null : r.get(name);
        return b != null && b.booleanValue();
    }

    /** key=value pairs (values without spaces; use clean()) */
    public static void state(jis pso, String pairs) {
        line(pso, "state " + pairs);
    }

    public static void me(jis pso, String pairs) {
        line(pso, "me " + pairs);
    }

    /** a team's member list in parts: entries "Name:flags" (flags = letters, see the protocol note), ';' between entries */
    public static void roster(jis pso, String team, List<String> entries) {
        List<String> parts = new ArrayList<String>();
        StringBuilder b = new StringBuilder();
        for (String e : entries) {
            String s = e.replace(';', ',');
            if (b.length() > 0 && b.length() + s.length() + 1 > CHUNK) {
                parts.add(b.toString());
                b.setLength(0);
            }
            b.append(b.length() > 0 ? ";" : "").append(s);
        }
        parts.add(b.toString());
        for (int i = 0; i < parts.size(); i++) line(pso, "roster " + team + " " + (i + 1) + "/" + parts.size() + (parts.get(i).length() > 0 ? " " + parts.get(i) : ""));
    }

    public static void open(jis pso, String window, String arg) {
        line(pso, "open " + window + (arg == null || arg.length() == 0 ? "" : " " + arg));
    }

    public static void close(jis pso, String window) {
        line(pso, "close " + window);
    }

    public static void notice(jis pso, String text) {
        line(pso, "notice " + clean(text));
    }

    public static boolean acked(jis pso) {
        return acked.contains(Integer.valueOf(m(pso)));
    }

    /** a player left the world: his rules are void */
    public static void forget(int m) {
        rules.remove(m);
        acked.remove(m);
    }

    static String clean(String s) {
        return s == null ? "" : s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    static String hex(int rgb) {
        String h = Integer.toHexString(rgb & 0xFFFFFF).toUpperCase();
        while (h.length() < 6) h = "0" + h;
        return h;
    }

    // ------------------------------------------------------------------ client -> server

    public static void register() {
        DfChatCommands.register("mode", "<verb> [args]", "the game mode channel of the New UI (windows at the stones)",
                new String[]{"!mode is sent by the New UI's game mode windows (team pick, team stone); players use the stones (F)."},
                DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) {
                        command(c);
                    }
                });
    }

    static void command(DfChatCommands.Ctx c) {
        if (handler == null) {
            c.error("This server runs no game mode.");
            return;
        }
        String verb = c.args.length > 0 ? c.args[0].toLowerCase() : "refresh";
        String[] rest = new String[Math.max(0, c.args.length - 1)];
        for (int i = 1; i < c.args.length; i++) rest[i - 1] = c.args[i];
        actions++;
        if (verb.equals("hello")) {
            acked.add(Integer.valueOf(m(c.pso)));
            handler.snapshot(c.pso);
            return;
        }
        if (verb.equals("refresh")) {
            handler.snapshot(c.pso);
            return;
        }
        handler.action(c.pso, verb, rest, c.level);
    }

    public static String report() {
        return "mode: " + (handler == null ? "none" : modeId) + " lines=" + linesSent + " actions=" + actions + " acked=" + acked.size();
    }
}
