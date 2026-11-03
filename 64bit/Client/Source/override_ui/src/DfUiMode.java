// override_ui (game mode protocol v1, 2026-10-24, Source/notes/game_mode_protocol.md): the client's GENERIC game-mode registry.
// One official client for every server: a server that runs a game mode (the arena today, a siege server later) announces it
// with "[mode] hello ..." and a snapshot; the client then switches on ONLY what was announced (windows, rules, map view,
// match HUD). A server that never sends "[mode] hello" (the main MMORPG server) changes nothing: active stays false, every
// hook that reads this class is inert.
//
// Server -> client: chat notifications carrying "[mode] <verb> ..." (em.a -> fromChat; taken out of the chat, never shown):
//   hello / team / zone / map / rule / me / state / roster / open / close / notice / bye   (unknown verbs and keys: ignored)
// Client -> server: hidden chat lines "!mode <verb> ..." (hello 1 / refresh / join / ready / vote / leave), queued 1.2 s
// apart (the chat proxy allows ~1 line a second) and sent through amh.aHw.d("say '...'") like the recall buttons.
//
// The parsing and every text the windows show are pure (no game classes), so Source/tools/mode_sim tests them headless and
// renders the windows; the game glue (frame tick, sending, opening windows) is at the end and only runs once a hello came.
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

public final class DfUiMode {
    private DfUiMode() {
    }

    public static final int VERSION = 1;
    public static final long SEND_GAP_MS = 1200L;
    public static final long NOTICE_MS = 12000L;

    // ---- registry (reset on every hello and on bye) ------------------------------------------------------------------

    /** true after "[mode] hello" from THIS server; false on a normal server (nothing announced) and after "bye" */
    public static volatile boolean active = false;
    public static int version;
    public static String modeId = "", title = "";
    public static final List teams = new ArrayList();          // Team, in display order
    public static final Map zones = new HashMap();              // id -> Zone
    public static final Map rules = new HashMap();              // name -> "on" / "off" / "zone:<id>"
    public static final Map me = new HashMap();                 // key -> value
    public static final Map state = new HashMap();              // key -> value
    static final Map rosters = new HashMap();                   // teamId -> List of Member (complete lists)
    static final Map partial = new HashMap();                   // teamId -> List of Member (parts still arriving)
    /** map view: centre (x, z) and radius in metres; mapOn = a "map" line came */
    public static boolean mapOn;
    public static float mapX, mapZ, mapR;
    public static String notice = "";
    public static long noticeAt;
    /** local clock of "left" (state left=<s>): the end time, so the windows count down between broadcasts */
    public static long leftEnd, autoEnd;
    /** bumped on every change the windows show (they rebuild when it moves) */
    public static int changes;
    public static int lines;

    public static final class Team {
        public final String id, label;
        public final int rgb;

        Team(String id, int rgb, String label) {
            this.id = id;
            this.rgb = rgb;
            this.label = label;
        }
    }

    public static final class Zone {
        public final String id, shape;
        public final float[] v;               // circle: x z r y0 y1 ; box: x0 x1 z0 z1 y0 y1
        public final List flags = new ArrayList();

        Zone(String id, String shape, float[] v) {
            this.id = id;
            this.shape = shape;
            this.v = v;
        }

        public boolean contains(float x, float y, float z) {
            if (this.shape.equals("circle")) {
                float dx = x - this.v[0], dz = z - this.v[1];
                return dx * dx + dz * dz <= this.v[2] * this.v[2] && y >= this.v[3] && y <= this.v[4];
            }
            return x >= this.v[0] && x <= this.v[1] && z >= this.v[2] && z <= this.v[3] && y >= this.v[4] && y <= this.v[5];
        }
    }

    public static final class Member {
        public final String name, flags;

        Member(String name, String flags) {
            this.name = name;
            this.flags = flags;
        }

        public boolean has(char c) {
            return this.flags.indexOf(c) >= 0;
        }
    }

    // ---- v1.1 (spec section 9) -------------------------------------------------------------------------------------------
    /** a match type / modifier the server offers: id, label, hint */
    public static final class Choice {
        public final String id, label, hint;

        Choice(String id, String label, String hint) {
            this.id = id;
            this.label = label;
            this.hint = hint;
        }
    }

    public static final List types = new ArrayList();           // Choice, display order ("type" lines)
    public static final List mods = new ArrayList();            // Choice ("mod" lines)
    public static final Map modstate = new HashMap();           // id -> int[]{want, ready, on}
    public static final Map champ = new HashMap();              // "champ" keys
    public static long champLeftEnd, bleedEnd;
    public static final List warns = new ArrayList();           // float[]{x, z, r}
    public static final List warnLabels = new ArrayList();
    public static final List warnEnds = new ArrayList();        // Long end ms
    public static final List score = new ArrayList();           // String[]{name, team, takedowns, ganks, flags}
    public static long scoreAt;

    /** window requests from open / close lines, taken by the glue (or the simulator) */
    public static final LinkedList windowOps = new LinkedList();   // String[]{"open"|"close", window, arg}

    // ---- parsing ---------------------------------------------------------------------------------------------------------

    /** the machine part of a chat text ("[mode] hello 1 arena ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[mode] ");
        if (p < 0) return null;
        return text.substring(p + 7).trim();
    }

    public static void reset() {
        active = false;
        version = 0;
        modeId = "";
        title = "";
        teams.clear();
        zones.clear();
        rules.clear();
        me.clear();
        state.clear();
        rosters.clear();
        partial.clear();
        mapOn = false;
        mapX = mapZ = mapR = 0f;
        notice = "";
        noticeAt = 0L;
        leftEnd = autoEnd = 0L;
        windowOps.clear();
        queue.clear();
        types.clear();
        mods.clear();
        modstate.clear();
        champ.clear();
        champLeftEnd = bleedEnd = 0L;
        warns.clear();
        warnLabels.clear();
        warnEnds.clear();
        score.clear();
        scoreAt = 0L;
        changes++;
    }

    /** one machine line (without "[mode] ") received at now (ms) */
    public static void onLine(String line, long now) {
        if (line == null) return;
        String t = line.trim();
        if (t.length() == 0) return;
        String[] w = t.split("\\s+");
        String verb = w[0];
        lines++;
        if (verb.equals("hello")) {
            String was = modeId;
            reset();
            if (!was.equals(w.length > 2 ? w[2] : "")) DfUiLoadout.reset();   // the builder survives a re-hello (teleport / relog) on the same server
            active = true;
            version = parseInt(w.length > 1 ? w[1] : "1", 1);
            modeId = w.length > 2 ? w[2] : "";
            title = rest(t, 3);
            request("hello " + VERSION);
            changes++;
            return;
        }
        if (!active) return;                                    // nothing before a hello (a stray line keeps the client normal)
        changes++;
        if (DfUiLoadout.onLine(verb, t, w)) return;               // spec 9.6: loadouts / loadout / loadoutitems / catalog
        if (verb.equals("spectate")) {                            // spec 9.7: the free camera
            DfUiSpectate.onLine(w, now);
            return;
        }
        if (verb.equals("bye")) {
            windowOps.add(new String[]{"close", "*", ""});
            if (DfUiSpectate.on) DfUiSpectate.pending = -1;
            reset();
            DfUiLoadout.reset();
            return;
        }
        if (verb.equals("team") && w.length >= 3) {
            String id = w[1];
            Team old = team(id);
            Team n = new Team(id, parseHex(w[2]), w.length > 3 ? rest(t, 3) : id);
            if (old != null) teams.set(teams.indexOf(old), n);
            else teams.add(n);
        } else if (verb.equals("zone") && w.length >= 3) {
            boolean circle = w[2].equals("circle");
            int n = circle ? 5 : w[2].equals("box") ? 6 : -1;
            if (n < 0 || w.length < 3 + n) return;
            float[] v = new float[n];
            for (int i = 0; i < n; i++) v[i] = parseFloat(w[3 + i]);
            Zone z = new Zone(w[1], w[2], v);
            for (int i = 3 + n; i < w.length; i++) z.flags.add(w[i]);
            zones.put(w[1], z);
        } else if (verb.equals("map") && w.length >= 4) {
            mapX = parseFloat(w[1]);
            mapZ = parseFloat(w[2]);
            mapR = Math.max(10f, parseFloat(w[3]));
            mapOn = true;
        } else if (verb.equals("rule") && w.length >= 3) {
            rules.put(w[1], w[2]);
        } else if (verb.equals("me")) {
            int np = t.indexOf(" name=");
            keys((np >= 0 ? t.substring(0, np) : t).split("\\s+"), me);
            if (np >= 0) me.put("name", t.substring(np + 6).trim());   // the character name (spaces inside), always the last key
            int bl = parseInt(str(me, "bleed", "-1"), -1);
            bleedEnd = bl >= 0 ? now + bl * 1000L : 0L;
        } else if (verb.equals("state")) {
            keys(w, state);
            int left = parseInt(str(state, "left", "0"), 0);
            leftEnd = left > 0 ? now + left * 1000L : 0L;
            int auto = parseInt(str(state, "auto", "-1"), -1);
            autoEnd = auto >= 0 ? now + auto * 1000L : 0L;
        } else if (verb.equals("roster") && w.length >= 3) {
            String id = w[1];
            int slash = w[2].indexOf('/');
            int part = parseInt(slash > 0 ? w[2].substring(0, slash) : w[2], 1);
            int parts = parseInt(slash > 0 ? w[2].substring(slash + 1) : "1", 1);
            List l = part <= 1 ? new ArrayList() : (List)partial.get(id);
            if (l == null) return;                              // a later part without its first: wait for the next full list
            if (w.length > 3) {
                String[] e = rest(t, 3).split(";");
                for (int i = 0; i < e.length; i++) {
                    String s = e[i].trim();
                    if (s.length() == 0) continue;
                    int c = s.lastIndexOf(':');
                    l.add(new Member(c > 0 ? s.substring(0, c) : s, c > 0 ? s.substring(c + 1) : ""));
                }
            }
            if (part >= parts) {
                rosters.put(id, l);
                partial.remove(id);
            } else {
                partial.put(id, l);
            }
        } else if ((verb.equals("type") || verb.equals("mod")) && w.length >= 2) {
            String r = rest(t, 2);
            int bar = r.indexOf('|');
            Choice c = new Choice(w[1], bar >= 0 ? r.substring(0, bar).trim() : r.length() > 0 ? r : w[1], bar >= 0 ? r.substring(bar + 1).trim() : "");
            List l = verb.equals("type") ? types : mods;
            int at = -1;
            for (int i = 0; i < l.size(); i++) if (((Choice)l.get(i)).id.equals(c.id)) at = i;
            if (at >= 0) l.set(at, c);
            else l.add(c);
        } else if (verb.equals("modstate") && w.length >= 2) {
            Map k = new HashMap();
            keys(w, k);
            modstate.put(w[1], new int[]{num(k, "want", 0), num(k, "ready", 0), num(k, "on", 0)});
        } else if (verb.equals("champ")) {
            champ.clear();
            keys(w, champ);
            int l = num(champ, "left", -1);
            champLeftEnd = l >= 0 ? now + l * 1000L : 0L;
        } else if (verb.equals("warn") && w.length >= 5) {
            warns.add(new float[]{parseFloat(w[1]), parseFloat(w[2]), parseFloat(w[3])});
            warnEnds.add(new Long(now + (long)(parseFloat(w[4]) * 1000f)));
            warnLabels.add(rest(t, 5));
            while (warns.size() > 8) {
                warns.remove(0);
                warnEnds.remove(0);
                warnLabels.remove(0);
            }
        } else if (verb.equals("score")) {
            score.clear();
            String[] e = rest(t, 1).split(";");
            for (int i = 0; i < e.length; i++) {
                String[] f = e[i].trim().split(":");
                if (f.length >= 2 && f[0].length() > 0) {
                    score.add(new String[]{f[0], f[1], f.length > 2 ? f[2] : "0", f.length > 3 ? f[3] : "0", f.length > 4 ? f[4] : ""});
                }
            }
            scoreAt = now;
            windowOps.add(new String[]{"result", "result", ""});
        } else if (verb.equals("open") && w.length >= 2) {
            windowOps.add(new String[]{"open", w[1], w.length > 2 ? w[2] : ""});
        } else if (verb.equals("close") && w.length >= 2) {
            windowOps.add(new String[]{"close", w[1], w.length > 2 ? w[2] : ""});
        } else if (verb.equals("notice")) {
            notice = rest(t, 1);
            noticeAt = now;
        }
    }

    static void keys(String[] w, Map into) {
        for (int i = 1; i < w.length; i++) {
            int eq = w[i].indexOf('=');
            if (eq > 0) into.put(w[i].substring(0, eq), w[i].substring(eq + 1));
        }
    }

    /** the text after the first n words of a line (single spaces kept as typed) */
    static String rest(String t, int n) {
        int i = 0, words = 0;
        while (i < t.length() && words < n) {
            while (i < t.length() && t.charAt(i) == ' ') i++;
            while (i < t.length() && t.charAt(i) != ' ') i++;
            words++;
        }
        return i >= t.length() ? "" : t.substring(i).trim();
    }

    static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable e) {
            return def;
        }
    }

    static float parseFloat(String s) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Throwable e) {
            return 0f;
        }
    }

    static int parseHex(String s) {
        try {
            String h = s.startsWith("#") ? s.substring(1) : s;
            return Integer.parseInt(h, 16) & 0xFFFFFF;
        } catch (Throwable e) {
            return 0x9AA4B1;
        }
    }

    public static String str(Map m, String k, String def) {
        Object v = m.get(k);
        return v == null ? def : (String)v;
    }

    public static int num(Map m, String k, int def) {
        return parseInt(str(m, k, String.valueOf(def)), def);
    }

    // ---- queries (windows, HUD, rules) ------------------------------------------------------------------------------------

    public static Team team(String id) {
        for (int i = 0; i < teams.size(); i++) {
            Team t = (Team)teams.get(i);
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    public static List roster(String id) {
        List l = (List)rosters.get(id);
        return l == null ? new ArrayList() : l;
    }

    public static String myTeam() {
        String t = str(me, "team", "none");
        return team(t) == null ? "none" : t;
    }

    public static boolean meReady() {
        return str(me, "ready", "0").equals("1");
    }

    public static String myVote() {
        return str(me, "vote", "none");
    }

    public static boolean meIn() {
        return str(me, "in", "0").equals("1");
    }

    public static String phase() {
        return str(state, "phase", "idle");
    }

    public static int readyCount(String id) {
        List l = roster(id);
        int n = 0;
        for (int i = 0; i < l.size(); i++) if (((Member)l.get(i)).has('R')) n++;
        return n;
    }

    /** players of a team still standing in the running match (M and not D) */
    public static int aliveCount(String id) {
        List l = roster(id);
        int n = 0;
        for (int i = 0; i < l.size(); i++) {
            Member m = (Member)l.get(i);
            if (m.has('M') && !m.has('D')) n++;
        }
        return n;
    }

    public static int leftSeconds(long now) {
        return leftEnd <= now ? 0 : (int)((leftEnd - now + 999L) / 1000L);
    }

    public static int autoSeconds(long now) {
        return autoEnd <= 0L ? -1 : autoEnd <= now ? 0 : (int)((autoEnd - now + 999L) / 1000L);
    }

    /** the notice line while it is fresh, else "" */
    public static String noticeText(long now) {
        return notice.length() > 0 && now - noticeAt < NOTICE_MS ? notice : "";
    }

    /**
     * Is a rule on for this player at position (x, y, z)? "on" / "off" / "zone:<id>" (on only inside that zone).
     * Never true on a server that announced no mode.
     */
    public static boolean ruleOn(String name, float x, float y, float z, boolean posKnown) {
        if (!active) return false;
        String v = (String)rules.get(name);
        if (v == null || v.equals("off")) return false;
        if (v.equals("on")) return true;
        if (v.startsWith("zone:")) {
            Zone zn = (Zone)zones.get(v.substring(5));
            return zn != null && posKnown && zn.contains(x, y, z);
        }
        return false;
    }

    public static boolean ruleNeedsPosition(String name) {
        String v = (String)rules.get(name);
        return v != null && v.startsWith("zone:");
    }

    // ---- texts (pure; the windows, HUD and simulator use them) ----------------------------------------------------------

    public static String typeName(String t) {
        Choice c = choice(types, t);
        if (c != null) return c.label;
        if (t.equals("tvt")) return "Team vs Team";
        if (t.equals("ffa")) return "Free-for-All";
        if (t.equals("champ")) return "Champion Spawn";
        return t.length() == 0 || t.equals("none") ? "No match" : t;   // a type this client does not know yet: its id
    }

    public static Choice choice(List l, String id) {
        for (int i = 0; i < l.size(); i++) if (((Choice)l.get(i)).id.equals(id)) return (Choice)l.get(i);
        return null;
    }

    /** the match types to vote for: the server's "type" lines, or v1's two */
    public static List voteTypes() {
        if (!types.isEmpty()) return types;
        List l = new ArrayList();
        l.add(new Choice("tvt", "Team vs Team", "Red against Blue"));
        l.add(new Choice("ffa", "Free-for-All", "everybody against everybody"));
        return l;
    }

    /** the tally of a type: state votes=tvt:2,ffa:1 (v1.1) or the v1 key */
    public static int votes(String id) {
        String v = str(state, "votes", "");
        String[] p = v.split(",");
        for (int i = 0; i < p.length; i++) {
            int c = p[i].indexOf(':');
            if (c > 0 && p[i].substring(0, c).equals(id)) return parseInt(p[i].substring(c + 1), 0);
        }
        return num(state, id, 0);
    }

    /** a roster entry's type vote as a short tag (flags T / F / C), or null */
    public static String flagTypeShort(Member m) {
        if (m.has('T')) return "TvT";
        if (m.has('F')) return "FFA";
        if (m.has('C')) return "Champ";
        return null;
    }

    public static boolean myMod(String id) {
        String v = "," + str(me, "mods", "-") + ",";
        return v.indexOf("," + id + ",") >= 0;
    }

    public static int[] modState(String id) {
        int[] v = (int[])modstate.get(id);
        return v == null ? new int[]{0, 0, 0} : v;
    }

    /** players of a team knocked down and revivable (K) */
    public static int downedCount(String id) {
        List l = roster(id);
        int n = 0;
        for (int i = 0; i < l.size(); i++) if (((Member)l.get(i)).has('K')) n++;
        return n;
    }

    public static int bleedSeconds(long now) {
        return bleedEnd <= 0L ? -1 : bleedEnd <= now ? 0 : (int)((bleedEnd - now + 999L) / 1000L);
    }

    /** Champion Spawn progress 0..100 for the HUD bar (kills / target, or the champion's health), -1 = no bar */
    public static int champProgress() {
        if (champ.isEmpty() || !phase().equals("fight")) return -1;
        if (str(champ, "boss", "0").equals("1")) return Math.max(0, Math.min(100, num(champ, "bosshp", 100)));
        int t = num(champ, "target", 0);
        return t <= 0 ? -1 : Math.max(0, Math.min(100, num(champ, "kills", 0) * 100 / t));
    }

    /** the most urgent active area-spell warning: {text, "1" if the player stands in it}, or null */
    public static String[] warnText(long now, float px, float pz, boolean posKnown) {
        String best = null;
        boolean inside = false;
        long bestEnd = Long.MAX_VALUE;
        for (int i = warns.size() - 1; i >= 0; i--) {
            long end = ((Long)warnEnds.get(i)).longValue();
            if (end + 500L < now) {
                warns.remove(i);
                warnEnds.remove(i);
                warnLabels.remove(i);
                continue;
            }
            float[] v = (float[])warns.get(i);
            float dx = v[0] - px, dz = v[1] - pz;
            boolean in = posKnown && dx * dx + dz * dz <= (v[2] + 1.5f) * (v[2] + 1.5f);
            if ((in && !inside) || (in == inside && end < bestEnd)) {
                inside = in;
                bestEnd = end;
                String lab = (String)warnLabels.get(i);
                int secs = (int)Math.max(0L, (end - now + 999L) / 1000L);
                String dir = "";
                if (posKnown && !in) {
                    double ang = Math.toDegrees(Math.atan2(dx, dz));   // x east, z north
                    String[] d8 = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
                    int k = (int)Math.floor(((ang + 360.0 + 22.5) % 360.0) / 45.0) % 8;
                    dir = " - " + (int)Math.sqrt(dx * dx + dz * dz) + " m " + d8[k];
                }
                best = (in ? "MOVE! " : "") + (lab.length() > 0 ? lab : "Area spell") + (in ? " hits here in " : " in ") + secs + " s" + dir;
            }
        }
        return best == null ? null : new String[]{best, inside ? "1" : "0"};
    }

    /** the result headline from the score board */
    public static String resultTitle() {
        if (score.isEmpty()) return "Match result";
        java.util.Set winTeams = new java.util.HashSet();
        String winName = null;
        int winners = 0;
        for (int i = 0; i < score.size(); i++) {
            String[] e = (String[])score.get(i);
            if (e[4].indexOf('W') >= 0) {
                winners++;
                winTeams.add(e[1]);
                winName = e[0];
            }
        }
        String type = str(state, "type", "none");
        if (type.equals("none")) type = str(state, "last", "none");
        if (type.equals("champ")) return winners > 0 ? "Victory - the champion is dead" : "Defeat - the champion stands";
        if (winners == 0) return "Draw - nobody wins";
        if (type.equals("ffa") && winners == 1) return winName + " wins";
        if (winTeams.size() == 1) {
            String id = (String)winTeams.iterator().next();
            Team t = team(id);
            return (t != null ? t.label : id) + " wins";
        }
        return winners == 1 ? winName + " wins" : "Match over";
    }

    /** score rows sorted by takedowns, then ganks */
    public static List scoreSorted() {
        List l = new ArrayList(score);
        java.util.Collections.sort(l, new java.util.Comparator() {
            public int compare(Object a, Object b) {
                String[] x = (String[])a, y = (String[])b;
                int c = parseInt(y[2], 0) - parseInt(x[2], 0);
                return c != 0 ? c : parseInt(y[3], 0) - parseInt(x[3], 0);
            }
        });
        return l;
    }

    public static String clock(int s) {
        if (s < 60) return Math.max(0, s) + " s";
        int m = s / 60, sec = s % 60;
        return m + ":" + (sec < 10 ? "0" : "") + sec;
    }

    /** the big line of the match card: "Waiting for players" / "Countdown 7 s" / "Fight - 9:32 left" / "Match over" */
    public static String phaseTitle(long now) {
        String p = phase();
        String type = typeName(str(state, "type", "none"));
        if (p.equals("countdown")) return type + " starts in " + clock(leftSeconds(now));
        if (p.equals("fight")) return type + " - " + clock(leftSeconds(now)) + " left";
        if (p.equals("end")) return "Match over";
        return str(state, "ok", "0").equals("1") ? "Ready to start" : "Waiting for players";
    }

    static String whyText(String why) {
        if (why.equals("majority")) return "most votes";
        if (why.equals("tie-last")) return "tie: same as last match";
        if (why.equals("tie-default")) return "tie";
        if (why.equals("last")) return "no votes: same as last match";
        if (why.equals("default")) return "no votes yet";
        if (why.equals("one-side")) return "only one side is ready";
        return why;
    }

    /** the status line under it (spec 5: next type and why, ready count, what starts it or what is missing) */
    public static String statusLine(long now) {
        String p = phase();
        if (p.equals("countdown") || p.equals("fight")) {
            StringBuilder b = new StringBuilder();
            if (p.equals("fight") && !champ.isEmpty() && !str(champ, "boss", "0").equals("1") && num(champ, "target", 0) > 0) {
                b.append(num(champ, "kills", 0)).append(" of ").append(num(champ, "target", 0)).append(" slain   ");
            }
            if (p.equals("fight") && !champ.isEmpty()) {         // co-op: everybody together
                int st = 0, dn = 0;
                for (int i = 0; i < teams.size(); i++) {
                    st += aliveCount(((Team)teams.get(i)).id);
                    dn += downedCount(((Team)teams.get(i)).id);
                }
                return b.append(st).append(" standing").append(dn > 0 ? ", " + dn + " downed" : "").toString();
            }
            for (int i = 0; i < teams.size(); i++) {
                Team t = (Team)teams.get(i);
                if (b.length() > 0) b.append("   ");
                int dn = downedCount(t.id);
                b.append(t.label).append(": ").append(aliveCount(t.id)).append(" standing").append(dn > 0 ? ", " + dn + " downed" : "");
            }
            return b.toString();
        }
        if (p.equals("end")) return "Survivors are healed and sent back to their platforms.";
        String next = str(state, "next", "tvt");
        int ready = num(state, "ready", 0), members = num(state, "members", 0);
        StringBuilder b = new StringBuilder();
        b.append("Next: ").append(typeName(next)).append(" (").append(whyText(str(state, "why", "default"))).append(")");
        b.append(" - ").append(ready).append(" of ").append(members).append(" ready");
        int sp = num(state, "spectators", 0);
        if (sp > 0) b.append(" - ").append(sp).append(" watching");
        return b.toString();
    }

    /** the second status line: what starts the match, or what is missing */
    public static String startLine(long now) {
        if (!phase().equals("idle")) return "";
        String next = str(state, "next", "tvt");
        if (str(state, "ok", "0").equals("1")) {
            int a = autoSeconds(now);
            return a >= 0 ? "Starts when everyone is ready, or in " + clock(a) + " with the ready players."
                    : "Starts when everyone is ready.";
        }
        if (next.equals("champ")) return typeName("champ") + " needs just one ready player - ready up.";   // spec 9.4: co-op, one player is enough
        if (next.equals("tvt")) {
            int min = num(state, "minteam", 1);
            return "Team vs Team needs " + min + " ready player" + (min == 1 ? "" : "s") + " on each side.";
        }
        if (!next.equals("ffa")) return "Ready up to start.";      // a match type this client does not know: no guessed minimum
        int min = num(state, "minffa", 2);
        return "Free-for-All needs " + min + " ready players.";
    }

    /** the compact HUD line (only while the player's match runs or counts down) */
    public static String hudText(long now) {
        String p = phase();
        int bleed = bleedSeconds(now);
        if (p.equals("fight") && bleed >= 0) return "You are down - revive in " + clock(bleed) + " or you are out";
        if (p.equals("fight") && !champ.isEmpty()) {
            if (str(champ, "boss", "0").equals("1")) return "The champion - " + num(champ, "bosshp", 100) + "% health";
            int ph = num(champ, "phase", 1), n = num(champ, "phases", 1);
            int cl = champLeftEnd <= 0L ? -1 : (int)Math.max(0L, (champLeftEnd - now + 999L) / 1000L);
            return typeName("champ") + " - phase " + ph + " of " + n + (cl >= 0 ? " - " + clock(cl) : "");
        }
        if (p.equals("countdown")) return typeName(str(state, "type", "none")) + " - starts in " + clock(leftSeconds(now));
        if (p.equals("fight")) return typeName(str(state, "type", "none")) + " - " + clock(leftSeconds(now)) + " left";
        return "";
    }

    // ---- requests -----------------------------------------------------------------------------------------------------------

    static final LinkedList queue = new LinkedList();
    static long nextSend;

    /** queue "!mode <what>"; an identical request already waiting is not queued twice */
    public static void request(String what) {
        if (queue.contains(what)) return;
        // a newer ready / vote / join replaces a waiting one of the same verb (the last click wins)
        String verb = what.indexOf(' ') > 0 ? what.substring(0, what.indexOf(' ')) : what;
        if (verb.equals("ready") || verb.equals("vote") || verb.equals("join")) {
            for (int i = queue.size() - 1; i >= 0; i--) {
                String q = (String)queue.get(i);
                if (q.startsWith(verb + " ") || (verb.equals("join") && q.equals("leave"))) queue.remove(i);
            }
        }
        if (verb.equals("mod") && what.lastIndexOf(' ') > 4) {    // "mod <id> on|off": a newer pick for the same modifier wins
            String key = what.substring(0, what.lastIndexOf(' ') + 1);
            for (int i = queue.size() - 1; i >= 0; i--) if (((String)queue.get(i)).startsWith(key)) queue.remove(i);
        }
        queue.add(what);
    }

    /** the next line to send at now ("!mode ..."), or null (nothing queued / too soon) */
    public static String nextLine(long now) {
        if (queue.isEmpty() || now < nextSend) return null;
        nextSend = now + SEND_GAP_MS;
        return "!mode " + (String)queue.removeFirst();
    }

    public static void join(String teamId) {
        request("join " + teamId);
    }

    public static void leave() {
        request("leave");
    }

    public static void ready(boolean on) {
        request("ready " + (on ? "on" : "off"));
    }

    public static void vote(String type) {
        request("vote " + type);
    }

    public static void mod(String id, boolean on) {
        request("mod " + id + " " + (on ? "on" : "off"));
    }

    public static void refresh() {
        request("refresh");
    }

    // ---- spec 9.5: rule quiet_skill_added (the arena's max-out of a new character: ~370 "skill added" notifications) ----------

    /** the notifications the max-out produces (skills / spells added, levels raised) */
    static boolean skillNoise(String type) {
        return type.equals("NOTIFICATION_SKILL_ADDED") || type.equals("NOTIFICATION_SKILL_POINT_UP") || type.equals("NOTIFICATION_SKILL_POWERGROUP_UP")
                || type.equals("NOTIFICATION_SKILL_POWERGROUP_MAX") || type.equals("NOTIFICATION_VENDOR_SKILL_WAS_LEARNED");
    }

    public static int quietCount;
    static long quietLastAt;
    static boolean summaryDue;
    static em chatOwner;

    /** pure part: should a notification of this type be swallowed now (rule on), counting it */
    public static boolean quietTake(String type, long now) {
        if (!active || type == null || !"on".equals(rules.get("quiet_skill_added")) || !skillNoise(type)) return false;
        quietCount++;
        quietLastAt = now;
        return true;
    }

    /** the summary line, once after a quiet burst (the rule went off, or 8 s without another swallowed line); null = none */
    public static String quietSummary(long now) {
        if (quietCount <= 0) return null;
        boolean on = "on".equals(rules.get("quiet_skill_added"));
        if (on && now - quietLastAt < 8000L) return null;
        int n = quietCount;
        quietCount = 0;
        return "Your character is ready: all skills and spells at max (" + n + " skill" + (n == 1 ? "" : "s") + " added).";
    }

    /** em.a hook: a skill notification while the server says quiet - not shown, not kept, no sound (counted for the summary) */
    static boolean quietFromChat(em owner, avz e, boolean history) {
        chatOwner = owner;
        if (e.blZ == null || !active) return false;
        return quietTake(e.blZ.name(), System.currentTimeMillis()) || (history && "on".equals(rules.get("quiet_skill_added")) && skillNoise(e.blZ.name()));
    }

    // ---- game glue -----------------------------------------------------------------------------------------------------------

    private static bcs hookedOn;
    private static final hcz FRAME = new hcz() {
        public void w() {
            DfUiMode.frame();
        }
    };

    /** em.a: a server notification carrying "[mode] ..." is read here and not shown (only server notifications count) */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) {
            boolean was = active;
            try {
                onLine(m, System.currentTimeMillis());
            } catch (Throwable t) {
                dkh.c(4, "DfUiMode", "line '" + m + "': " + t);
            }
            if (active != was) dkh.c(3, "DfUiMode", active ? "mode on: " + modeId + " (" + title + ")" : "mode off");
            if (active || was) {
                hook();
                frame();
            }
        }
        return true;
    }

    /** the frame tick on the game GUI, from the first hello on (a normal server never gets here) */
    static void hook() {
        try {
            if (amh.aHw == null) return;
            bcs ui = amh.aHw.cM();
            if (ui == null || ui == hookedOn) return;
            if (hookedOn != null) {
                try {
                    hookedOn.JP.aun().a(false, FRAME);
                } catch (Throwable t) {
                    // the old GUI is gone
                }
            }
            ui.JP.aun().a(true, FRAME);
            hookedOn = ui;
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "frame hook: " + t);
        }
    }

    static void frame() {
        long now = System.currentTimeMillis();
        try {
            String sum = quietSummary(now);
            if (sum != null && chatOwner != null) {
                chatOwner.a(false, new avz(now, sum, title.length() > 0 ? title : "Arena", null,
                        spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatMessageTarget.CHATTARGET_AREA, null, 0, null));
                dkh.c(3, "DfUiMode", "quiet skill burst: " + sum);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "summary: " + t);
        }
        try {
            String line = nextLine(now);
            if (line != null) {
                amh.aHw.d("say '" + line + "'", null, "");
                dkh.c(3, "DfUiMode", "sent " + line);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "send: " + t);
        }
        try {
            DfUiSpectate.frame(now);
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "spectate: " + t);
        }
        try {
            while (!windowOps.isEmpty()) {
                String[] op = (String[])windowOps.removeFirst();
                if (op[0].equals("result")) DfUiModeWindow.openResult(true);
                else if (op[0].equals("open")) DfUiModeWindow.open(op[1], op[2]);
                else DfUiModeWindow.close(op[1]);
            }
            DfUiModeWindow.frame(now);
            DfUiModeHud.frame(now);
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "frame: " + t);
        }
        try {
            DfUiPerfHud.frame(now);                                   // HDRP mirror: the 3D world's FPS readout (top right)
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "perf readout: " + t);
        }
    }

    /** the player's position for zone rules (amh.aHN = the own character), or null */
    static float[] myPosition() {
        try {
            spenefett.util.SFVector3 p = amh.aHw.aHN.getPosition();
            return new float[]{p.x, p.y, p.z};
        } catch (Throwable t) {
            return null;
        }
    }

    /** a rule for the own character where it stands now (DfUiArenaRules) */
    public static boolean ruleOnHere(String name) {
        if (!active) return false;
        if (!ruleNeedsPosition(name)) return ruleOn(name, 0f, 0f, 0f, false);
        float[] p = myPosition();
        return p != null && ruleOn(name, p[0], p[1], p[2], true);
    }
}
