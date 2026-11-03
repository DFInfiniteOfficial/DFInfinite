/*
  * [chat commands 2026-10-23, notes/chat_commands.md] Our server-side chat commands as a registry (default package, game classes). Players type them as / commands (the New UI client sends them as a hidden "!" chat line, see DfUiSlash); the "!" line is the machine channel. GM commands answer non-GMs with the stock "unknown command".
 *
 * Transport (dfhost.ChatCommandRelay, hooked in from RecallRelay like !citybuild): the gld's chat server takes a client's chat line
 * "!name ..." for a REGISTERED name off the delivery path (never broadcast) and forward() sends it, in the client's name, as a 2316 cmt
 * to the player's object on his GameLogic; there handle() looks the name up, checks the access level, runs the handler and answers with
 * NOTIFICATION_GENERIC lines (errors: NOTIFICATION_GENERIC_ERROR). No client change is needed.
 *
 * To add a command: write a Handler and call register(...) in the static block at the bottom of "COMMANDS" - name, usage, one-line
 * summary, longer help lines, TIER (SUPPORT, GM, ADMIN: the ladder table at the top of this class). /gmhelp lists what the asker's tier allows, from this registry. Commands handled elsewhere
 * (!recall, !citybuild, !unstuck) are listed as help-only entries (registerExternal). Nothing else needs touching.
 *
 * A command can be moved to another tier with -Ddfhost.chatcmd.tier.<name>=<Support|GM|Admin>.
 * -Ddfhost.chatcmd=false disables the whole thing.
 */
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;

public final class DfChatCommands {
    public static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.chatcmd", "true"));

    /**
     * THE PERMISSION LADDER (owner's tiers; the one place to adjust). Index = tier, TIER_MIN = the lowest account access level
     * (SFPlayerAccessLevelType ordinal) of the tier. Player 0 = no staff commands at all (a staff command answers "unknown command");
     * Support 1-14 = help players: teleport self, unstick others, revive, lookups (no giving, killing, stats); GM 15 (MASTER) = all GM work,
     * not access changes / server switches / bans / ADMIN-only game commands; Admin 16 = everything. Commands name their tier below (register(...)).
     * The New UI mirrors the two client-side thresholds in DfUiSlash.LEVELS (it only decides whether a typed / command is sent at all).
     */
    public static final String[] TIER_NAMES = {"Player", "Support", "GM", "Admin"};
    public static final int[] TIER_MIN = {0, 1, 15, 16};
    public static final int PLAYER = 0, SUPPORT = 1, GM = 2, ADMIN = 3;

    /** the tier index of an account access level */
    public static int tierOf(int level) {
        int t = 0;
        for (int i = 0; i < TIER_MIN.length; i++) if (level >= TIER_MIN[i]) t = i;
        return t;
    }

    /** "GM or higher" for the tier that starts at (or contains) this access level; "Admin" for the top tier */
    public static String needs(int minLevel) {
        int t = tierOf(minLevel);
        return TIER_NAMES[t] + (t == TIER_NAMES.length - 1 ? "" : " or higher");
    }

    /** the access level a tier starts at; -Ddfhost.chatcmd.tier.<command>=<tier name> moves one command to another tier */
    static int minLevel(String command, int tier) {
        String o = System.getProperty("dfhost.chatcmd.tier." + command);
        if (o != null) for (int i = 0; i < TIER_NAMES.length; i++) if (TIER_NAMES[i].equalsIgnoreCase(o.trim())) return TIER_MIN[i];
        return TIER_MIN[tier];
    }

    /** One chat command run: who asked, the words after the command name, the whole line. */
    public static final class Ctx {
        public jis pso;
        public String name;
        public String[] args;
        public String line;
        public int level;
        public Object message;   // the chat line (cmt) being handled

        /** The words from index i on, joined with one space (quotes around the whole thing removed). */
        public String rest(int i) {
            StringBuilder b = new StringBuilder();
            for (int k = i; k < args.length; k++) b.append(b.length() > 0 ? " " : "").append(args[k]);
            return b.toString().replaceAll("^[\"']+|[\"']+$", "").trim();
        }

        public void say(String text) {
            DfChatCommands.say(pso, text, false);
        }

        public void error(String text) {
            DfChatCommands.say(pso, text, true);
        }
    }

    public interface Handler {
        void run(Ctx c) throws Exception;
    }

    /** A registered command. level = access ordinal needed to use it at all; help-only ("external") entries have no handler. */
    public static final class Cmd {
        final String name, usage, summary;
        String show;   // the name /gmhelp shows (the typed form), default = name
        final String[] details;
        final int level;
        final Handler handler;
        final String requiresClass;   // external entries: listed only when this class exists on the server
        int used = 0, refused = 0, failed = 0;

        Cmd(String name, String usage, String summary, String[] details, int tier, Handler handler, String requiresClass) {
            this.name = name;
            this.show = name;
            this.usage = usage;
            this.summary = summary;
            this.details = details;
            this.level = minLevel(name, tier);
            this.handler = handler;
            this.requiresClass = requiresClass;
        }
    }

    static final Map<String, Cmd> COMMANDS = new LinkedHashMap<String, Cmd>();
    static int taken = 0, forwarded = 0, handled = 0, denied = 0, unknown = 0;

    static int intProp(String key, int def) {
        try {
            return Integer.parseInt(System.getProperty(key, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static void register(String name, String usage, String summary, String[] details, int tier, Handler h) {
        COMMANDS.put(name.toLowerCase(), new Cmd(name.toLowerCase(), usage, summary, details, tier, h, null));
    }

    /** A command that lives elsewhere (own relay): only listed by !help. */
    static void registerExternal(String name, String usage, String summary, String requiresClass) {
        COMMANDS.put(name.toLowerCase(), new Cmd(name.toLowerCase(), usage, summary, new String[0], 0, null, requiresClass));
    }

    // ------------------------------------------------------------------ entry points (dfhost.ChatCommandRelay)

    /** Router thread: the first word of the chat line is the name of one of OUR handled commands (not an external or unknown "!word"). */
    public static boolean isCommand(String text) {
        if (!ENABLED || text == null) return false;
        String t = text.trim();
        if (t.length() < 2 || t.charAt(0) != '!') return false;
        int sp = t.indexOf(' ');
        Cmd c = COMMANDS.get((sp < 0 ? t.substring(1) : t.substring(1, sp)).toLowerCase());
        return c != null && c.handler != null;
    }

    /** On the gld: the chat line goes on, in the client's name, as a 2316 cmt to the player's object on his GameLogic. */
    public static String forward(Object message) {
        if (!(message instanceof cmt)) return "chatcmd: not a chat line: " + message;
        cmt c = (cmt) message;
        Map clients = DfRecall.chatClients();
        Object f = clients == null || c.cC() == null ? null : clients.get(bvd.i(bvd.cXO, c.cC().getNodeID()));
        if (!(f instanceof ffj) || ((ffj) f).mu == null) return "chatcmd: no chat client record for " + c.cC();
        String own = DfOwnership.denyChat(c, f, "chatcmd");   // [audit3 W0-C L1-03] the record must be the source node's own
        if (own != null) return own;
        Object ccs = jej.gcl.br(bvd.cWb);
        exv md = ((esw) ccs).getMessageDelegator();
        cmt n = (cmt) md.a(2316, c.cC(), ((ffj) f).mu);
        n.dNi = c.dNi;
        n.dNj = c.dNj;
        n.dNk = c.dNk;
        n.dNl = c.dNl;
        n.dNm = c.dNm;
        n.dNn = c.dNn;
        md.w(n);
        forwarded++;
        return "chatcmd: chat '" + c.dNk.trim() + "' from " + c.cC() + " -> 2316 to " + ((ffj) f).mu;
    }

    /** On the GameLogic: the forwarded chat line, addressed to the player's object (or PSO). */
    public static String handle(Object message) {
        if (!(message instanceof cmt)) return "chatcmd: unexpected " + message;
        cmt c = (cmt) message;
        jis pso = pso(c.alC());
        if (pso == null) return "chatcmd: chat line without a player target on this GameLogic: " + c.alC();
        // [audit3 W0-C L1-03] the line runs with the access level of the player it is addressed to: only his own client may send it
        String own = DfOwnership.deny(message, "chatcmd");
        if (own != null) {
            denied++;
            return own;
        }
        String line = c.dNk == null ? "" : c.dNk.trim();
        String[] w = line.substring(line.startsWith("!") ? 1 : 0).trim().split("\\s+");
        Cmd cmd = COMMANDS.get(w[0].toLowerCase());
        if (cmd == null || cmd.handler == null) {
            unknown++;
            say(pso, "(error) unknown command: " + w[0].toLowerCase(), true);
            return "chatcmd: unknown '" + line + "' from " + pso.kQ();
        }
        Ctx x = new Ctx();
        x.pso = pso;
        x.name = cmd.name;
        x.line = line;
        x.args = new String[w.length - 1];
        System.arraycopy(w, 1, x.args, 0, x.args.length);
        x.level = level(pso);
        x.message = message;
        handled++;
        if (x.level < cmd.level) {
            denied++;
            cmd.refused++;
            // a Player gets the stock "unknown command" (GM commands do not exist for them); a Support below the tier is told the tier
            say(pso, tierOf(x.level) == PLAYER ? "(error) unknown command: " + cmd.name : "Needs " + needs(cmd.level) + ".", true);
            return "chatcmd: DENIED /" + cmd.name + " for " + pso.kQ() + " (level " + x.level + " < " + cmd.level + ", needs " + needs(cmd.level) + ")";
        }
        try {
            cmd.used++;
            cmd.handler.run(x);
        } catch (Throwable e) {
            cmd.failed++;
            say(pso, "/" + cmd.name + " failed: " + e + ". Nothing more was done.", true);
            dkh.c(5, "DfChatCommands", "/" + cmd.name + " failed for " + pso.kQ() + ": " + e);
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            return "chatcmd: FAILED '" + line + "' from " + pso.kQ() + ": " + sw;
        }
        return "chatcmd: ran '" + line + "' for " + pso.kQ();
    }

    /** Game thread, every tick on a GameLogic: delayed follow-up lines. */
    public static void tick() {
        try { DfPartyCommands.tick(); } catch (Throwable e) { }   // [party leader + kick 2026-10-23] party watcher (notes/party_impl.md 8)
        try { DfTesterToken.tick(); } catch (Throwable e) { }     // [tester token 2026-10-24] new_char equipment + token uses in progress (notes/tester_token.md)
        try { DfStaffBadge.tick(); } catch (Throwable e) { }      // [staff badge 2026-11-01] hidden badges stay hidden after the game resets attribute 1136
        try { DfDrawnWeapon.tick(); } catch (Throwable e) { }     // [drawn weapon 2026-11-01] WeaponMode Combat back for a weapon still drawn after a respawn
        if (pending.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
            Pending p = it.next();
            if (now < p.due) continue;
            it.remove();
            try {
                p.run();
            } catch (Throwable e) {
                dkh.c(5, "DfChatCommands", "follow-up: " + e);
            }
        }
    }

    public static String report() {
        StringBuilder b = new StringBuilder("chatcmd: lines=" + handled + " forwarded=" + forwarded + " denied=" + denied + " unknown=" + unknown);
        for (Cmd c : COMMANDS.values()) if (c.handler != null) b.append(" | !").append(c.name).append(" used=").append(c.used).append(" refused=").append(c.refused).append(" failed=").append(c.failed);
        return b.toString();
    }

    // ------------------------------------------------------------------ helpers for handlers

    static abstract class Pending {
        long due;

        abstract void run() throws Exception;
    }

    static final List<Pending> pending = new ArrayList<Pending>();

    /** Run something about delay milliseconds from now on the game thread (derived stats settle after a tick). */
    static void later(long delay, Pending p) {
        p.due = System.currentTimeMillis() + delay;
        pending.add(p);
    }

    static jis pso(SFGUID g) {
        if (g == null || jej.gcl == null) return null;
        kof o = jej.gcl.br(g);
        if (o instanceof jis) return (jis) o;
        if (o instanceof beo) return ((beo) o).Kw();
        return null;
    }

    static beo body(jis pso) {
        Object o = pso == null ? null : pso.bQR();
        return o instanceof beo ? (beo) o : null;
    }

    static int level(jis pso) {
        SFPlayerAccessLevelType l = pso.bRw();
        return l == null ? 0 : l.ordinal();
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }

    /**
     * An online player of this GameLogic by character name ("First Last", any case), or null. Every player has an object space
     * (os = character id M) with his PSO at (node, M, 50); the GameLogic's object-space manager (aFw) lists them.
     */
    static jis findPlayer(String name) {
        String want = norm(name);
        if (jej.gcl == null) return null;
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((List) f.get(jej.gcl)).toArray();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                SFGUID g = ((guv) spaces[i]).getGUID();
                if (g == null) continue;
                kof pso = ((guv) spaces[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (pso instanceof jis && ((jis) pso).bQR() != null && norm(((jis) pso).kQ()).equalsIgnoreCase(want)) return (jis) pso;
            }
        } catch (Throwable e) {
            dkh.c(5, "DfChatCommands", "player lookup failed: " + e);
        }
        return null;
    }

    static void say(jis pso, String text, boolean error) {
        try {
            pso.g(error ? SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC_ERROR : SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC,
                    new hbe[]{new lns(text)});
        } catch (Throwable e) {
            dkh.c(5, "DfChatCommands", "say: " + e);
        }
    }

    static void audit(String text) {
        try {
            dfhost.HostBridge.hostLog("[chatcmd] AUDIT " + text);
        } catch (Throwable e) {
            dkh.c(3, "DfChatCommands", "AUDIT " + text);
        }
    }

    // ------------------------------------------------------------------ the commands

    static {
        register("gmhelp", "[command]", "lists the staff chat commands you may use",
                new String[]{"/gmhelp            the commands you may use, with their syntax", "/gmhelp <command>  the details of one command"},
                SUPPORT, new Handler() {
            public void run(Ctx c) {
                help(c);
            }
        });
        register("attributes", "[<value|max|min> [First Last]] | show [First Last]", "sets or shows ALL seven attributes in one go (GM)",
                DfAttributesCommand.DETAILS, GM, new Handler() {
            public void run(Ctx c) throws Exception {
                DfAttributesCommand.run(c);
            }
        });
        register("give", "<item[:qty]> <First Last> [--all]", "create an item in another player's backpack", DfStaffCommands.GIVE_DETAILS, GM, new Handler() {
            public void run(Ctx c) throws Exception {
                DfStaffCommands.give(c);
            }
        });
        register("gmunstuck", "<First Last>", "unstick another player (a player's own is /unstuck)", DfStaffCommands.UNSTUCK_DETAILS, SUPPORT, new Handler() {
            public void run(Ctx c) {
                DfStaffCommands.unstuck(c);
            }
        });
        COMMANDS.get("gmunstuck").show = "unstuck";
        register("gmcitybuild", "rank <rank> clan <Clan Name>", "staff tool: set ANOTHER clan's city building rule (clan players use /citybuild)",
                new String[]{"/gmcitybuild rank <Recruit|Private|...|Supreme General|1-10> clan <Clan Name>", "Clan features follow the player's clan rank only (/citybuild); this is the separate staff override for fixing a clan."},
                GM, new Handler() {
            public void run(Ctx c) {
                gmCityBuild(c);
            }
        });
        register("partykick", "<First Last>", "remove a member from your party (party leader)", DfPartyCommands.KICK_DETAILS, PLAYER, new Handler() {
            public void run(Ctx c) {
                DfPartyCommands.kick(c);
            }
        });
        register("partyleader", "[First Last]", "show the party leader / make another member the leader (party leader)", DfPartyCommands.LEADER_DETAILS, PLAYER, new Handler() {
            public void run(Ctx c) {
                DfPartyCommands.leader(c);
            }
        });
        register("spawninfo", "[metres] [all]", "spawnpoints near you: state and why nothing spawns (GM)", DfSpawnInfo.DETAILS, GM, new Handler() {
            public void run(Ctx c) throws Exception {
                DfSpawnInfo.run(c);
            }
        });
        register("testertoken", "[First Last]", "give a Tester's Token to an online player / show the token state (GM)", DfTesterToken.DETAILS, GM, new Handler() {
            public void run(Ctx c) throws Exception {
                DfTesterToken.command(c);
            }
        });
        register("badge", "[on|off]", "show or hide the staff shield badge over your head (kept after relog)", DfStaffBadge.DETAILS, SUPPORT, new Handler() {
            public void run(Ctx c) {
                DfStaffBadge.command(c);
            }
        });
        registerExternal("citybuild","[rank <rank> [clan <Clan Name>]]", "clan leaders: who in the clan may build in the city (players)", "DfCityRights");
        registerExternal("unstuck", "", "get out of a below-the-world or stuck spot (players; /stuck is the game's own)", "DfFallRescue");
    }

    /** Staff override of a clan's city building rule: DfCityRights.handle with its staff flag set (the player command never has it). */
    static void gmCityBuild(Ctx c) {
        boolean named = false;
        for (int i = 0; i < c.args.length; i++) if (c.args[i].equalsIgnoreCase("clan")) named = true;
        if (!(c.message instanceof cmt) || !named || c.args.length < 4) {
            c.error("Usage: /gmcitybuild rank <rank> clan <Clan Name>");
            return;
        }
        cmt m = (cmt) c.message;
        String old = m.dNk;
        m.dNk = "!citybuild " + c.rest(0);
        DfCityRights.gmTool = true;
        try {
            audit("/gmcitybuild " + c.rest(0) + " by " + c.pso.kQ() + " (level " + c.level + "): " + DfCityRights.handle(m));
        } finally {
            DfCityRights.gmTool = false;
            m.dNk = old;
        }
    }

    static void help(Ctx c) {
        if (c.args.length > 0) {
            String n = c.args[0].toLowerCase().replaceFirst("^[!/]", "");
            Cmd d = COMMANDS.get(n);
            if (d == null || d.level > c.level || (d.requiresClass != null && !exists(d.requiresClass))) {
                c.error("(error) unknown command: " + n);
                return;
            }
            c.say("/" + d.show + (d.usage.length() > 0 ? " " + d.usage : "") + " - " + d.summary);
            for (String l : d.details) c.say("  " + l);
            if (d.level > 0) c.say("  Needs " + needs(d.level) + ".");
            return;
        }
        c.say("Staff chat commands for " + TIER_NAMES[tierOf(c.level)] + " (<> = required, [] = optional):");
        for (Cmd d : COMMANDS.values()) {
            if (d.level > c.level || (d.requiresClass != null && !exists(d.requiresClass))) continue;
            c.say("/" + d.show + (d.usage.length() > 0 ? " " + d.usage : "") + " - " + d.summary + (d.level > 0 ? " [" + needs(d.level) + "]" : ""));
        }
        c.say("/gmhelp <command> shows the details of one command. /stuck is the game's own (everyone).");
    }

    static boolean exists(String cls) {
        try {
            Class.forName(cls);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
