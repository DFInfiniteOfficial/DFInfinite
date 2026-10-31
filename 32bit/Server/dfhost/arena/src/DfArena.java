/*
 * [arena mode, rev 2 2026-10-24: Source/notes/arena_server_vps.md 12, Source/notes/game_mode_protocol.md] The arena game mode
 * around "The Black Ring" (tile x27). GameLogic only (default package: game classes). Active only when its config file exists
 * (-Ddfhost.arena.file, default ../arena_mode.properties from the host cwd); -Ddfhost.arena=false switches it off.
 *
 * Layout (the owner's drawing, 2026-10-24): the ring in the middle, the RED team platform WEST of it, the BLUE team platform
 * EAST, the LOBBY a wide platform SOUTH. Everything about WHERE is data (arena_mode.properties) and can be set in game by a GM
 * from where he stands (!arena place / bounds / arrive / spawnpoint), saved to the file and applied at once:
 *   * the LOBBY holds ONE stone, the bindstone "Arena Lobby" (everybody is bound there). F on it: the team pick window.
 *   * each team platform holds ONE team stone (F: roster + ready + game type vote) and 3 gear vendors (free gear).
 * The stones and vendors are NOT in the zone object files any more: this class creates them at run time with the game's own
 * messages (the ones lob sends when a level loads: 17411 jjb -> bindstone manager bi, 20225 lnk -> vendor manager jwe) and
 * removes them with the game's own remove messages (17414 fpp, 20227 bzv), so a GM move is a remove + create that every client
 * in range sees through the normal object replication. Stones / vendors of the old layout that a data copy still carries
 * (level 955 blocks) are removed once at start ("legacy").
 *
 * Match (TEAM STONES): players join Red or Blue at the lobby bindstone, ready up and vote Free-for-All / Team vs Team at their
 * team stone. Rules:
 *   * type = majority of the votes of the READY players (no ready player yet: of all team players); a tie or no vote keeps the
 *     last match's type (Team vs Team before the first match).
 *   * Team vs Team needs match.minPerTeam (1) ready player on EACH side; uneven teams are fine (match.maxTeamDiff > 0 caps the
 *     difference when joining). When the vote says Team vs Team but only one side has ready players, it is Free-for-All.
 *   * Free-for-All needs match.minFfa (2) ready players; everybody fights everybody, Red and Blue alike.
 *   * when EVERY team player is ready: countdown at once. When enough are ready but not all: the match starts after
 *     match.graceSeconds (60) with the ready ones (an AFK player cannot block the arena); the window shows the time.
 * Then as before: countdown (countdownSeconds), FIGHT (healed, moved into the ring: Red at the WEST gate, Blue at the EAST gate,
 * FFA on a circle; ring sealed both ways; no reagents / arrows for participants), END (winner on screen, survivors healed and
 * back on their platform after endSeconds). Out: dead, logged out, left the team. Time limit limitSeconds.
 *
 * Client: the generic game-mode channel (DfGameMode, "[mode] ..." lines; DfUiMode in the New UI): hello / teams / zone / map /
 * rules / state / me / roster / open / close. A client that did not acknowledge the channel gets readable chat text instead.
 * Commands: !arena ... and !ready (chat, any client); !mode ... (the New UI windows).
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.BufferedReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfArena {
    private DfArena() {
    }

    static final boolean SWITCH = !"false".equalsIgnoreCase(System.getProperty("dfhost.arena", "true"));
    static final File FILE = new File(System.getProperty("dfhost.arena.file", "../arena_mode.properties"));

    static final int NONE = 0, RED = 1, BLUE = 2, FFA = 3;
    static final String[] TEAM = {"none", "red", "blue", "ffa"};
    static final String[] TEAM_LABEL = {"no team", "Red team", "Blue team", "Free-for-All"};
    static final int IDLE = 0, COUNTDOWN = 2, FIGHT = 3, END = 4;
    static final String[] STATE = {"idle", "setup", "countdown", "fight", "end"};
    static final int TVT = 1, FFA_MATCH = 2, CHAMP = 3;
    static final String[] TYPE = {"none", "tvt", "ffa", "champ"};
    /** [v1.1] the match modifiers (id, label|hint); only the enabled ones (mod.<id>.enabled) are announced and voted */
    static final String[][] MODS = {{"monsters", "Random monsters|monsters join the fight now and then"},
        {"spells", "Random area spells|a warned area spell hits a random spot now and then"}};

    /** the placeable objects: config key object.<key>; kind stone / vendor; team; default display name / vendor file */
    static final String[] OBJECTS = {"lobbystone", "redstone", "bluestone", "redloadout", "blueloadout", "redvendor1", "redvendor2", "redvendor3", "redvendor4",
        "redvendor5", "bluevendor1", "bluevendor2", "bluevendor3", "bluevendor4", "bluevendor5"};
    static final String[] VENDOR_TRADES = {"armourer", "weapons", "bowyer", "jeweller", "provisioner"};

    // ------------------------------------------------------------------ config (arena_mode.properties)

    static final class Box {
        String name;
        double x0, x1, z0, z1, top;
        SFVector3 arrive;   // where players are put (default: the middle of the box)

        boolean contains(SFVector3 p, double margin) {
            return p != null && p.x >= x0 - margin && p.x <= x1 + margin && p.z >= z0 - margin && p.z <= z1 + margin && p.y >= top - 2.5 && p.y <= top + 8;
        }

        SFVector3 centre() {
            return arrive != null ? new SFVector3(arrive) : new SFVector3((float) ((x0 + x1) / 2), (float) (top + 0.6), (float) ((z0 + z1) / 2));
        }
    }

    static boolean loaded = false, active = false;
    static Properties cfg = new Properties();
    static double cx, cz, floorY, sealR, zoneR, mapR, spotR, margin = 3;
    static boolean worldScope = true;
    static Box lobby, red, blue;
    static final List<SFVector3> spawnBlue = new ArrayList<SFVector3>(), spawnRed = new ArrayList<SFVector3>(), spawnFfa = new ArrayList<SFVector3>();
    static int countdownSec = 10, limitSec = 600, endSec = 6, graceSec = 60, minFfa = 2, minPerTeam = 1, maxTeamDiff = 0;
    static final Map<Integer, int[]> sets = new HashMap<Integer, int[]>();   // token resource type -> the set's item types
    static final Map<Integer, String> setNames = new HashMap<Integer, String>();
    static String configNote = "";
    static boolean maxOut = true;
    static boolean freeEverywhere = true;   // [2026-10-24] rules.freeEverywhere: no reagents / arrows needed anywhere on the arena
    static int maxedChars = 0;
    static int bleedSec = 60;          // [v1.1] knocked down this long without a revive = out
    static boolean champOn = false;    // [v1.1] Champion Spawn offered (needs the ring's navmesh + spawnpoint)   // [max-out 2026-10-24] maxout=true|false

    static double d(String k, double def) {
        try {
            return Double.parseDouble(cfg.getProperty(k, String.valueOf(def)).trim());
        } catch (Exception e) {
            return def;
        }
    }

    static String s(String k, String def) {
        String v = cfg.getProperty(k);
        return v == null || v.trim().length() == 0 ? def : v.trim();
    }

    static SFVector3 vec(String s) {
        String[] p = s.trim().split("\\s*,\\s*");
        return new SFVector3(Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]));
    }

    static Box box(String name) {
        String v = cfg.getProperty("platform." + name);
        if (v == null) return null;
        String[] p = v.trim().split("\\s*,\\s*");
        Box b = new Box();
        b.name = name;
        b.x0 = Math.min(Double.parseDouble(p[0]), Double.parseDouble(p[1]));
        b.x1 = Math.max(Double.parseDouble(p[0]), Double.parseDouble(p[1]));
        b.z0 = Math.min(Double.parseDouble(p[2]), Double.parseDouble(p[3]));
        b.z1 = Math.max(Double.parseDouble(p[2]), Double.parseDouble(p[3]));
        b.top = Double.parseDouble(p[4]);
        String a = cfg.getProperty("arrive." + name);
        if (a != null && a.trim().length() > 0) b.arrive = vec(a);
        return b;
    }

    static void spots(String key, List<SFVector3> out) {
        out.clear();
        for (String s : cfg.getProperty(key, "").split(";")) if (s.trim().length() > 0) out.add(vec(s));
    }

    /** object.<key> = x,y,z,yawDegrees -> {x, y, z, yawRadians} or null */
    static float[] objectAt(String key) {
        String v = cfg.getProperty("object." + key);
        if (v == null || v.trim().length() == 0) return null;
        try {
            String[] p = v.trim().split("\\s*,\\s*");
            return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]), p.length > 3 ? (float) Math.toRadians(Float.parseFloat(p[3])) : 0f};
        } catch (Exception e) {
            return null;
        }
    }

    static String objectName(String key) {
        if (key.equals("lobbystone")) return s("name.lobbystone", "Arena Lobby");
        if (key.equals("redstone")) return s("name.redstone", "Red Team Stone");
        if (key.equals("bluestone")) return s("name.bluestone", "Blue Team Stone");
        if (key.equals("redloadout")) return s("name.redloadout", "Red Loadouts");
        if (key.equals("blueloadout")) return s("name.blueloadout", "Blue Loadouts");
        return key;
    }

    /** the platform an object belongs on (lobbystone -> lobby, red* -> red, blue* -> blue) */
    static Box platformOf(String key) {
        return key.startsWith("lobby") ? lobby : key.startsWith("red") ? red : blue;
    }

    /** "" or a warning: the object's spot is outside its platform's bounds (players walking up to it would be pulled back) */
    static String outside(String key) {
        float[] a = objectAt(key);
        Box b = platformOf(key);
        if (a == null || b == null) return "";
        SFVector3 p = new SFVector3(a[0], a[1] + 0.6f, a[2]);
        return b.contains(p, 0) ? "" : " OUTSIDE platform " + b.name + " (players walking to it are pulled back - fix with !arena place or !arena bounds)";
    }

    static boolean isStone(String key) {
        return key.endsWith("stone");
    }

    /** [rev 5b] the Loadouts manager is a vendor NPC ("Quartermaster"); F on it opens the Loadouts window, never a shop */
    static boolean isLoadout(String key) {
        return key.endsWith("loadout");
    }

    /** vendor.<key> = the vendor description file (xml-files/server/vendor/vendors/) */
    static String vendorFile(String key) {
        String team = key.startsWith("red") ? "red" : "blue";
        if (isLoadout(key)) return s("vendor." + key, "arena_" + team + "_quartermaster.xml");
        int slot = key.charAt(key.length() - 1) - '1';
        return s("vendor." + key, "arena_" + team + "_" + VENDOR_TRADES[Math.max(0, Math.min(VENDOR_TRADES.length - 1, slot))] + ".xml");
    }

    static void load() {
        loaded = true;
        active = false;
        if (!SWITCH || !FILE.isFile()) {
            log("arena mode: off (" + (SWITCH ? "no " + FILE.getAbsolutePath() : "-Ddfhost.arena=false") + ")");
            return;
        }
        try {
            Properties p = new Properties();
            FileInputStream in = new FileInputStream(FILE);
            try {
                p.load(in);
            } finally {
                in.close();
            }
            cfg = p;
            cx = d("centre.x", 7680);
            cz = d("centre.z", -10752);
            floorY = d("floor.y", 222);
            sealR = d("seal.radius", 46);
            zoneR = d("zone.radius", 160);
            mapR = d("map.radius", 200);
            spotR = d("platform.spotRadius", 2.5);
            margin = Math.max(0, d("platform.margin", 3));   // [2026-10-24] metres of slack around every platform (railings, a step off the edge)
            worldScope = !"zone".equalsIgnoreCase(cfg.getProperty("scope", "world").trim());
            lobby = box("lobby");
            red = box("red");
            blue = box("blue");
            spots("spawn.blue", spawnBlue);
            spots("spawn.red", spawnRed);
            spots("spawn.ffa", spawnFfa);
            countdownSec = (int) d("match.countdownSeconds", 10);
            limitSec = (int) d("match.limitSeconds", 600);
            endSec = (int) d("match.endSeconds", 6);
            graceSec = (int) d("match.graceSeconds", 60);
            minFfa = Math.max(2, (int) d("match.minFfa", 2));
            minPerTeam = Math.max(1, (int) d("match.minPerTeam", 1));
            maxTeamDiff = (int) d("match.maxTeamDiff", 0);
            maxOut = !"false".equalsIgnoreCase(s("maxout", "true"));
            freeEverywhere = !"false".equalsIgnoreCase(s("rules.freeEverywhere", "true"));
            bleedSec = Math.max(5, (int) d("match.bleedSeconds", 60));
            champOn = "true".equalsIgnoreCase(s("champ.enabled", "false"));
            // an all-PvP arena: no 2-minute invulnerability after a spawn / respawn / teleport
            if (!"true".equalsIgnoreCase(cfg.getProperty("spawnProtection", "false").trim())) knm.kCg = true;
            sets.clear();
            setNames.clear();
            dux tree = hsj.bvJ();
            for (Iterator it = cfg.keySet().iterator(); it.hasNext();) {
                String k = (String) it.next();
                if (!k.startsWith("set.")) continue;
                int token = tree.getType(k.substring(4));
                List<Integer> types = new ArrayList<Integer>();
                for (String n : cfg.getProperty(k).split(";")) {
                    int t = tree.getType(n.trim());
                    if (t > 0) types.add(t);
                    else log("arena mode: set " + k + ": unknown item '" + n + "'");
                }
                if (token <= 0 || types.isEmpty()) {
                    log("arena mode: set token " + k.substring(4) + " is not in the resource tree - skipped");
                    continue;
                }
                int[] a = new int[types.size()];
                for (int i = 0; i < a.length; i++) a[i] = types.get(i);
                sets.put(token, a);
                setNames.put(token, k.substring(4));
            }
            List<String> missing = new ArrayList<String>();
            if (lobby == null) missing.add("platform.lobby");
            if (red == null) missing.add("platform.red");
            if (blue == null) missing.add("platform.blue");
            if (spawnRed.isEmpty()) missing.add("spawn.red");
            if (spawnBlue.isEmpty()) missing.add("spawn.blue");
            if (spawnFfa.isEmpty()) missing.add("spawn.ffa");
            configNote = missing.isEmpty() ? "" : "missing " + missing;
            active = missing.isEmpty();
            int objs = 0;
            for (String k : OBJECTS) if (objectAt(k) != null) objs++;
            if (active) for (String k : OBJECTS) if (outside(k).length() > 0) log("arena mode: WARNING " + k + outside(k));
            log("arena mode: " + (active ? "ON" : "config incomplete (" + configNote + ") - OFF") + " (" + FILE.getAbsolutePath() + "), centre " + cx + "," + cz
                    + ", scope " + (worldScope ? "world" : "zone") + ", " + objs + "/" + OBJECTS.length + " objects placed, " + sets.size() + " gear sets, limit "
                    + limitSec + " s, grace " + graceSec + " s");
            if (active && cfg.getProperty("layout.rev3") == null) migrateRev3();
            if (active && !DfGameMode.on()) DfGameMode.install("arena", s("mode.title", "The Black Ring"), MODE);
        } catch (Throwable t) {
            log("arena mode: config failed: " + t);
        }
    }

    /**
     * [rev 3 2026-10-24, owner's feedback] once per config: the 3 vendors of each team platform turn 180 degrees (they faced
     * away from the team), vendors 4 + 5 (Jeweller, Provisioner) continue the line of vendors 1-3, and the Loadouts stone goes
     * half-way between the team stone and vendor 2. Written back with layout.rev3=1.
     */
    static void migrateRev3() {
        Map<String, String> ch = new LinkedHashMap<String, String>();
        for (String team : new String[]{"red", "blue"}) {
            float[][] v = new float[4][];
            for (int i = 1; i <= 3; i++) {
                float[] a = objectAt(team + "vendor" + i);
                if (a == null) continue;
                v[i] = a;
                ch.put("object." + team + "vendor" + i, f1(a[0]) + "," + f1(a[1]) + "," + f1(a[2]) + "," + Math.round((Math.toDegrees(a[3]) + 180) % 360));
            }
            if (v[1] != null && v[2] != null && objectAt(team + "vendor4") == null)
                ch.put("object." + team + "vendor4", f1(2 * v[1][0] - v[2][0]) + "," + f1(v[1][1]) + "," + f1(2 * v[1][2] - v[2][2]) + "," + Math.round((Math.toDegrees(v[1][3]) + 180) % 360));
            if (v[3] != null && v[2] != null && objectAt(team + "vendor5") == null)
                ch.put("object." + team + "vendor5", f1(2 * v[3][0] - v[2][0]) + "," + f1(v[3][1]) + "," + f1(2 * v[3][2] - v[2][2]) + "," + Math.round((Math.toDegrees(v[3][3]) + 180) % 360));
            float[] st = objectAt(team + "stone");
            if (st != null && v[2] != null && objectAt(team + "loadout") == null)
                ch.put("object." + team + "loadout", f1((st[0] + v[2][0]) / 2) + "," + f1(st[1]) + "," + f1((st[2] + v[2][2]) / 2) + "," + Math.round(Math.toDegrees(st[3])));
        }
        ch.put("layout.rev3", "1");
        log("layout rev 3 (vendors turned, 2 more vendors, Loadouts stones): " + ch);
        save(ch);
    }

    /**
     * Write key=value into the config file (replacing that key's line, or appending under "# set in game"), keep every other
     * line and comment as it is. The first save of a server run keeps a copy <file>.bak.
     */
    static boolean saved = false;

    static synchronized boolean save(Map<String, String> changes) {
        try {
            List<String> lines = new ArrayList<String>();
            if (FILE.isFile()) {
                BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(FILE), "ISO-8859-1"));
                try {
                    for (String l; (l = r.readLine()) != null;) lines.add(l);
                } finally {
                    r.close();
                }
                if (!saved) {
                    File bak = new File(FILE.getPath() + ".bak");
                    Writer w = new OutputStreamWriter(new FileOutputStream(bak), "ISO-8859-1");
                    try {
                        for (String l : lines) w.write(l + "\n");
                    } finally {
                        w.close();
                    }
                    saved = true;
                }
            }
            Map<String, String> left = new LinkedHashMap<String, String>(changes);
            for (int i = 0; i < lines.size(); i++) {
                String l = lines.get(i), t = l.trim();
                if (t.startsWith("#") || t.indexOf('=') < 0) continue;
                String k = t.substring(0, t.indexOf('=')).trim();
                if (!left.containsKey(k)) continue;
                String v = left.remove(k);
                if (v == null) lines.remove(i--);
                else lines.set(i, k + "=" + v);
            }
            boolean header = false;
            for (Map.Entry<String, String> en : left.entrySet()) {
                if (en.getValue() == null) continue;
                if (!header) {
                    lines.add("# set in game (!arena place / bounds / arrive / spawnpoint)");
                    header = true;
                }
                lines.add(en.getKey() + "=" + en.getValue());
            }
            File tmp = new File(FILE.getPath() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "ISO-8859-1");
            try {
                for (String l : lines) w.write(l + "\n");
            } finally {
                w.close();
            }
            if (!tmp.renameTo(FILE)) {
                FILE.delete();
                if (!tmp.renameTo(FILE)) throw new java.io.IOException("rename " + tmp + " -> " + FILE);
            }
            for (Map.Entry<String, String> en : changes.entrySet()) {
                if (en.getValue() == null) cfg.remove(en.getKey());
                else cfg.setProperty(en.getKey(), en.getValue());
            }
            log("config saved: " + changes);
            return true;
        } catch (Throwable t) {
            log("config save failed: " + t);
            return false;
        }
    }

    static boolean save(String k, String v) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put(k, v);
        return save(m);
    }

    // ------------------------------------------------------------------ players

    static final class Entry {
        int m;
        String name = "?";
        jis pso;
        beo body;
        int team = NONE, vote = 0;
        boolean seen, placed, welcomed, exempt, ready, participant, wasStanding, bound;
        long firstSeen, lastMove, bindAt;
        long retryAt;      // no move / bind before this time (back-off after a failure)
        int fails;
        guv space;
        int pushes, kills, matchTeam, ganks;
        long downAt;          // [v1.1] knocked down since (0 = standing / not in a fight)
        Object downEvent;     // [v1.1] the last damage event when he went down (a NEW one at his death = a gank)
        boolean outOfMatch, winner;
        boolean spectating;   // [9.7] free camera from the Lobby
        final java.util.Set<String> mods = new java.util.HashSet<String>();   // [v1.1] his modifier picks
        SFVector3 spawn, moveDest;
        long moveAt;
        float[] cornerA;   // !arena bounds <area> a
        long maxAt;        // [max-out] second pass (levels + vitals) due at, 0 = none
        boolean maxDone;   // [max-out] checked in this world entry
        List<amg> maxAdded;
        long maxStartAt;   // [max-out] pass 1 not before (after the client's ack, or 4 s for a client without the channel)
    }

    static final Map<Integer, Entry> players = new LinkedHashMap<Integer, Entry>();

    static int matchType = 0, state = IDLE, lastType = 0;
    static long stateAt = 0, lastTick = 0, lastSecond = -1, graceAt = 0, lastGraceSay = 0;
    static int matches = 0, pushesTotal = 0, movesTotal = 0, setsGiven = 0;
    static String lastResult = "none yet";
    static int nextType = TVT;
    static String nextWhy = "default";
    static boolean viable = false;

    static final Map<String, Integer> failed = new HashMap<String, Integer>();

    static void fail(String kind, Entry e, Throwable t) {
        Integer n = failed.get(kind);
        n = n == null ? 1 : n + 1;
        failed.put(kind, n);
        if (e != null) {
            e.fails++;
            e.retryAt = System.currentTimeMillis() + Math.min(30000L, 2000L * e.fails);
        }
        if (n == 1) {
            java.io.StringWriter w = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(w));
            log(kind + " failed for " + (e == null ? "?" : e.name + " (M=" + e.m + ")") + ": " + w.toString().replace('\r', ' ').replace('\n', '|'));
        } else if (n % 100 == 0) log(kind + " failed " + n + " times (last: " + (e == null ? "?" : e.name) + ": " + t + ")");
    }

    /**
     * A character whose spawn is outside his platform gets it as its spawn BEFORE the world entry (11035) is built (PSO spawn
     * record kpe fvQ / fvR / fvT, session arw.L, player object). Never resends a world entry (a real client that gets two
     * stays on "Preparing the world").
     */
    static final java.util.Set<Integer> preDone = new java.util.HashSet<Integer>();
    static java.lang.reflect.Field fSpaces, fQ, fR, fT, fSent;
    static int preFixed = 0, preLate = 0;

    static void preEntry() {
        if (jej.gcl == null || lobby == null) return;
        try {
            if (fSpaces == null) {
                fSpaces = SFObjectSpaceManager.class.getDeclaredField("aFw");
                fSpaces.setAccessible(true);
                fQ = kpe.class.getDeclaredField("fvQ");
                fR = kpe.class.getDeclaredField("fvR");
                fT = kpe.class.getDeclaredField("fvT");
                fSent = hnd.class.getDeclaredField("iqk");
                fQ.setAccessible(true);
                fR.setAccessible(true);
                fT.setAccessible(true);
                fSent.setAccessible(true);
            }
            Object[] spaces = ((List) fSpaces.get(jej.gcl)).toArray();
            java.util.Set<Integer> present = new java.util.HashSet<Integer>();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                guv space = (guv) spaces[i];
                SFGUID g = space.getGUID();
                if (g == null) continue;
                kof o = space.br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (!(o instanceof jis)) continue;
                int m = g.getObjectSpaceGUID();
                present.add(m);
                if (preDone.contains(m)) continue;
                jis pso = (jis) o;
                beo body = pso.bQR();
                if (body != null && body.getMessageDelegator() != null) {
                    preDone.add(m);
                    continue;
                }
                kof so = space.br(new SFGUID(g.getNodeID(), m, 51));
                if (so instanceof hnd && fSent.getBoolean(so)) {
                    preDone.add(m);
                    preLate++;
                    log("pre-entry: " + pso.kQ() + " (M=" + m + ") - world entry already sent, he loads where he is and is moved after it");
                    continue;
                }
                kpe k = pso.bRd();
                if (k == null) continue;
                SFVector3 at = fT.getBoolean(k) ? (SFVector3) fR.get(k) : (SFVector3) fQ.get(k);
                Entry e = players.get(m);
                Box home = e != null ? home(e) : lobby;
                if (at != null && !Float.isNaN(at.x + at.y + at.z) && home.contains(at, 2)) {
                    preDone.add(m);
                    continue;
                }
                SFVector3 dest = spot(home, m);
                fQ.set(k, new SFVector3(dest));
                fR.set(k, new SFVector3(dest));
                fT.setBoolean(k, true);
                String what = "spawn record";
                if (so instanceof arw) {
                    ((arw) so).L(new SFVector3(dest));
                    what += ", session";
                }
                if (body != null && body.bu() instanceof biw) {
                    ((biw) body.bu()).setPosition(new SFVector3(dest));
                    what += ", player object";
                }
                preDone.add(m);
                preFixed++;
                log("pre-entry spawn of " + pso.kQ() + " (M=" + m + ") " + fmt(at) + " -> " + fmt(dest) + " (" + what + ", before the world entry)");
            }
            preDone.retainAll(present);
        } catch (Throwable t) {
            fail("pre-entry", null, t);
        }
    }

    static boolean inWorld(Entry e) {
        try {
            return e.body != null && e.body.getMessageDelegator() != null && e.body.yg() != null && e.pso != null;
        } catch (Throwable t) {
            return false;
        }
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[arena] " + s);
        } catch (Throwable t) {
            dkh.c(3, "DfArena", s);
        }
    }

    static void scan(long now) {
        for (Entry e : players.values()) e.seen = false;
        if (jej.gcl == null) return;
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((List) f.get(jej.gcl)).toArray();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                SFGUID g = ((guv) spaces[i]).getGUID();
                if (g == null) continue;
                kof o = ((guv) spaces[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (!(o instanceof jis)) continue;
                jis pso = (jis) o;
                beo body = pso.bQR();
                if (body == null || body.bu() == null) continue;
                int m = g.getObjectSpaceGUID();
                Entry e = players.get(m);
                if (e == null) {
                    e = new Entry();
                    e.m = m;
                    e.firstSeen = now;
                    players.put(m, e);
                }
                if (e.body != body) {   // a new world entry (login, or a relog): place him again
                    e.placed = false;
                    e.moveDest = null;
                    e.firstSeen = now;
                    e.fails = 0;
                    e.retryAt = 0;
                    e.bound = false;
                    e.maxDone = false;
                    e.maxAt = 0;
                }
                e.seen = true;
                e.space = (guv) spaces[i];
                e.pso = pso;
                e.body = body;
                e.name = pso.kQ();
            }
        } catch (Throwable t) {
            log("scan failed: " + t);
        }
        for (Iterator<Entry> it = players.values().iterator(); it.hasNext();) {
            Entry e = it.next();
            if (e.seen || e.body == null) continue;
            if (e.participant) out(e, "logged out", now);
            DfGameMode.forget(e.m);
            DfArenaGuard.forget(e.m);
            e.spectating = false;
            e.body = null;
            e.pso = null;
            e.moveDest = null;
            e.ready = false;
            e.placed = false;
            dirty = true;
        }
    }

    static int lifeMode(Entry e) {
        try {
            return e.body.iH().LI().bBF();
        } catch (Throwable t) {
            return 0;
        }
    }

    static boolean standing(Entry e) {
        return e.body != null && lifeMode(e) == 1;
    }

    static SFVector3 pos(Entry e) {
        try {
            return e.body.bu().getPosition();
        } catch (Throwable t) {
            return null;
        }
    }

    /** the player's facing (yaw, radians, the level files' Rotation Y) */
    static float yaw(Entry e) {
        try {
            return e.body.bu().getRotation().bPb().y;
        } catch (Throwable t) {
            return 0f;
        }
    }

    static Box home(Entry e) {
        return e.team == RED ? red : e.team == BLUE ? blue : lobby;
    }

    static boolean onPlatform(SFVector3 p) {
        return p != null && (lobby.contains(p, margin) || red.contains(p, margin) || blue.contains(p, margin));
    }

    static double flat(SFVector3 p) {
        double dx = p.x - cx, dz = p.z - cz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    static boolean online(Entry e) {
        return e.pso != null && e.body != null;
    }

    // ------------------------------------------------------------------ chat / screen

    static void say(Entry e, String text) {
        if (e.pso != null) DfChatCommands.say(e.pso, text, false);
    }

    static void screen(Entry e, String big, String small, boolean large) {
        if (e.pso == null) return;
        try {
            e.pso.g(large ? SFChatConstants$ChatNotificationType.NOTIFICATION_AI_ONSCREEN_LARGE : SFChatConstants$ChatNotificationType.NOTIFICATION_AI_ONSCREEN_SMALL,
                    new hbe[]{new lns(big), new lns(small == null ? "" : small)});
        } catch (Throwable t) {
            log("screen: " + t);
        }
    }

    static void sayAll(String text) {
        for (Entry e : players.values()) if (e.pso != null) say(e, text);
        log(text);
    }

    static void sayTeams(String text) {
        for (Entry e : players.values()) if (e.pso != null && e.team != NONE) say(e, text);
        log(text);
    }

    static void screenAll(String big, String small, boolean large) {
        for (Entry e : players.values()) if (e.pso != null) screen(e, big, small, large);
    }

    // ------------------------------------------------------------------ moves

    static boolean teleport(Entry e, SFVector3 dest, String why) {
        try {
            arw session = e.body.yg();
            if (session == null) return false;
            bts b = (bts) e.body.getMessageDelegator().a(11052, e.body.getGUID(), session.getGUID());
            b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
            b.Position = new SFVector3(dest);
            b.cQt = false;
            ((esw) session).receiveMessage(b);
            e.moveDest = null;
            e.fails = 0;
            movesTotal++;
            e.lastMove = System.currentTimeMillis();
            log("move " + e.name + " (M=" + e.m + ") -> " + fmt(dest) + " [" + why + "]");
            return true;
        } catch (Throwable t) {
            fail("teleport", e, t);
            return false;
        }
    }

    static void quick(Entry e, SFVector3 dest, String why) {
        try {
            e.body.T(new SFVector3(dest));
            e.moveDest = new SFVector3(dest);
            e.moveAt = System.currentTimeMillis();
            movesTotal++;
            e.lastMove = System.currentTimeMillis();
            log("quick move " + e.name + " (M=" + e.m + ") -> " + fmt(dest) + " [" + why + "]");
        } catch (Throwable t) {
            fail("quick move", e, t);
            teleport(e, dest, why);
        }
    }

    static String fmt(SFVector3 p) {
        return p == null ? "?" : String.format("(%.1f, %.1f, %.1f)", p.x, p.y, p.z);
    }

    /** spot i of a platform: the arrival point, or one of 8 points on a small circle around it */
    static SFVector3 spot(Box b, int i) {
        SFVector3 c = b.centre();
        int k = Math.abs(i) % 9;
        if (k == 0) return c;
        double a = (k - 1) * Math.PI / 4;
        return new SFVector3((float) (c.x + Math.cos(a) * spotR), c.y, (float) (c.z + Math.sin(a) * spotR));
    }

    /** moves inside the arena zone are quick moves (beo.T, no reload); far ones full teleports */
    static void move(Entry e, SFVector3 dest, String why) {
        SFVector3 p = pos(e);
        if (p == null || flat(p) > zoneR) teleport(e, dest, why);
        else quick(e, dest, why);
    }

    static void sendHome(Entry e, String why) {
        move(e, spot(home(e), e.m), why);
    }

    // ------------------------------------------------------------------ health

    static void heal(Entry e) {
        try {
            int[] at = {352, 384, 400};
            for (int i = 0; i < at.length; i++) {
                efr a = e.body.aup().jt(at[i]);
                if (a instanceof cbw) a.cL(((cbw) a).abn());
            }
        } catch (Throwable t) {
            log("heal " + e.name + ": " + t);
        }
    }

    static void revive(Entry e) {
        try {
            exv md = e.body.getMessageDelegator();
            sc s = (sc) md.a(12806, e.body.getGUID(), e.body.getGUID());
            s.ND = 3;
            s.NF = 1;
            s.IW = e.body.getGUID();
            s.NG = e.body.br();
            s.SkillLevel = 100f;
            md.x(s);
            log("revive " + e.name);
        } catch (Throwable t) {
            log("revive " + e.name + ": " + t);
        }
    }

    static int lastAttacker(Entry e) {
        Object ev = lastEvent(e);
        return ev instanceof kcj && ((kcj) ev).IW != null ? ((kcj) ev).IW.getObjectSpaceGUID() : -1;
    }

    /** the body's last damage event object (beo.cmF -> bjm(), kcj) or null */
    static Object lastEvent(Entry e) {
        try {
            Object knq = DfGank.field(e.body, "cmF");
            if (knq == null) return null;
            java.lang.reflect.Method m = null;
            for (Class<?> k = knq.getClass(); k != null && m == null; k = k.getSuperclass()) {
                try {
                    m = k.getDeclaredMethod("bjm");
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (m == null) return null;
            m.setAccessible(true);
            return m.invoke(knq);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ world objects (stones + vendors), created at run time

    /** key -> the live object's GUID (stones: known at once from the manager; vendors: found after the AI node made them) */
    static final Map<String, SFGUID> placed = new LinkedHashMap<String, SFGUID>();
    /** key -> {x, y, z, yaw} the object was created with (to find a vendor, and to see what a reload changed) */
    static final Map<String, float[]> placedAt = new HashMap<String, float[]>();
    /** vendor key -> time of the create (not found yet) */
    static final Map<String, Long> pendingVendor = new HashMap<String, Long>();
    static final Map<String, Integer> vendorTries = new HashMap<String, Integer>();
    /** key -> the objects of that kind that existed before its create: never taken for the new one (an old object at the same
     *  spot, e.g. a level 955 block of an older data copy, must not be mistaken for it) */
    static final Map<String, java.util.Set<SFGUID>> before = new HashMap<String, java.util.Set<SFGUID>>();

    static java.util.Set<SFGUID> existing(boolean stones) throws Exception {
        java.util.Set<SFGUID> s = new java.util.HashSet<SFGUID>();
        if (stones) {
            Map m = stonesMap();
            if (m != null) for (Object g : m.keySet()) s.add((SFGUID) g);
        } else s.addAll(vendorsMap().keySet());
        return s;
    }
    static long objectsAt = 0, firstTick = 0;
    static boolean objectsDone = false, legacyDone = false;
    static int created = 0, removed = 0, legacyRemoved = 0;

    static esw bindMgr() {
        Object o = jej.gcl == null ? null : jej.gcl.br(bvd.cWz);
        return o instanceof esw ? (esw) o : null;
    }

    static esw vendorMgr() {
        Object o = jej.gcl == null ? null : jej.gcl.br(bvd.cWF);
        return o instanceof esw ? (esw) o : null;
    }

    static Map field(Object o, Class<?> k, String name) throws Exception {
        java.lang.reflect.Field f = k.getDeclaredField(name);
        f.setAccessible(true);
        return (Map) f.get(o);
    }

    /** GUID -> bindstone (jxq) of the world bindstones (bi.cn) */
    static Map stonesMap() throws Exception {
        esw b = bindMgr();
        return b == null ? null : field(b, bi.class, "cn");
    }

    /** every vendor NPC the vendor manager made (jwe.jSZ + jTa): GUID -> jlu */
    static Map<SFGUID, jlu> vendorsMap() throws Exception {
        Map<SFGUID, jlu> all = new LinkedHashMap<SFGUID, jlu>();
        esw v = vendorMgr();
        if (v == null) return all;
        for (String f : new String[]{"jSZ", "jTa"}) {
            Map m = field(v, jwe.class, f);
            for (Iterator it = m.entrySet().iterator(); it.hasNext();) {
                Map.Entry en = (Map.Entry) it.next();
                if (en.getValue() instanceof jlu) all.put((SFGUID) en.getKey(), (jlu) en.getValue());
            }
        }
        return all;
    }

    static SFVector3 objPos(Object o) {
        try {
            return ((gcu) o).bu().getPosition();
        } catch (Throwable t) {
            return null;
        }
    }

    static double dist(SFVector3 p, float[] q) {
        if (p == null || q == null) return 1e9;
        double dx = p.x - q[0], dy = p.y - q[1], dz = p.z - q[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static void createStone(String key, float[] at) throws Exception {
        esw mgr = bindMgr();
        exv md = mgr.getMessageDelegator();
        int type = hsj.bvJ().getType(s("stone.resource", "r_bindstone chaos"));
        before.put(key, existing(true));
        jjb j = (jjb) md.a(17411, mgr.getGUID(), bvd.cWz);
        j.qo = objectName(key);
        j.ResourceType = type;
        j.Position = new SFVector3(at[0], at[1], at[2]);
        j.Rotation = new jei(new SFVector3(0f, at[3], 0f));
        md.w(j);
        created++;
        // the manager answers through the object factory (6145 / 6146): the stone is in bi.cn a moment later (resolve())
        placedAt.put(key, at);
        placed.remove(key);
        log("create stone " + key + " '" + objectName(key) + "' at " + fmtA(at));
    }

    static void createVendor(String key, float[] at) throws Exception {
        esw mgr = vendorMgr();
        exv md = mgr.getMessageDelegator();
        if (!pendingVendor.containsKey(key)) before.put(key, existing(false));   // a retry keeps the first snapshot
        lnk l = (lnk) md.a(20225, mgr.getGUID(), bvd.cWF);
        l.rR(vendorFile(key));
        l.setPosition(new SFVector3(at[0], at[1], at[2]));
        l.setRotation(new jei(new SFVector3(0f, at[3], 0f)));
        l.pa(true);
        md.w(l);
        created++;
        placedAt.put(key, at);
        placed.remove(key);
        pendingVendor.put(key, Long.valueOf(System.currentTimeMillis()));
        Integer n = vendorTries.get(key);
        vendorTries.put(key, n == null ? 1 : n + 1);
        log("create vendor " + key + " (" + vendorFile(key) + ") at " + fmtA(at));
    }

    static void removeStone(SFGUID g, String why) {
        try {
            esw mgr = bindMgr();
            exv md = mgr.getMessageDelegator();
            fpp f = (fpp) md.a(17414, mgr.getGUID(), bvd.cWz);
            f.bB(g);
            f.iU(false);
            md.w(f);
            removed++;
            log("remove stone " + g + " [" + why + "]");
        } catch (Throwable t) {
            fail("remove stone", null, t);
        }
    }

    static void removeVendor(SFGUID g, String why) {
        try {
            esw mgr = vendorMgr();
            exv md = mgr.getMessageDelegator();
            bzv b = (bzv) md.a(20227, mgr.getGUID(), bvd.cWF);
            b.dW(g);
            b.dY(field(mgr, jwe.class, "jTa").containsKey(g));
            md.w(b);
            removed++;
            log("remove vendor " + g + " [" + why + "]");
        } catch (Throwable t) {
            fail("remove vendor", null, t);
        }
    }

    static String fmtA(float[] a) {
        return a == null ? "?" : String.format("(%.1f, %.1f, %.1f) facing %.0f deg", a[0], a[1], a[2], Math.toDegrees(a[3]));
    }

    /** (re)create one object at its configured spot; the old one (if any) goes */
    static void respawn(String key, String why) {
        try {
            SFGUID old = placed.remove(key);
            if (old == null && placedAt.containsKey(key) && !pendingVendor.containsKey(key)) old = find(key);
            if (old != null) {
                if (isStone(key)) removeStone(old, why);
                else removeVendor(old, why);
            }
            pendingVendor.remove(key);
            float[] at = objectAt(key);
            if (at == null) {
                placedAt.remove(key);
                return;
            }
            if (isStone(key)) createStone(key, at);
            else createVendor(key, at);
            if (key.equals("lobbystone")) {
                lobbyStone = null;
                for (Entry e : players.values()) e.bound = false;   // everybody is bound to the new stone
            }
        } catch (Throwable t) {
            fail("respawn " + key, null, t);
        }
    }

    /** the live object of a key: by name (stones) or next to its spot (vendors) */
    static SFGUID find(String key) throws Exception {
        float[] at = placedAt.get(key);
        java.util.Set<SFGUID> old = before.get(key);
        if (old == null) old = new java.util.HashSet<SFGUID>();
        if (isStone(key)) {
            Map m = stonesMap();
            if (m == null) return null;
            SFGUID best = null;
            double bd = 1e9;
            for (Iterator it = m.entrySet().iterator(); it.hasNext();) {
                Map.Entry en = (Map.Entry) it.next();
                jxq s = (jxq) en.getValue();
                if (old.contains(en.getKey()) || !objectName(key).equalsIgnoreCase(s.wC())) continue;
                double dd = dist(objPos(s), at);
                if (dd < bd) {
                    bd = dd;
                    best = (SFGUID) en.getKey();
                }
            }
            return bd < 3 ? best : null;
        }
        SFGUID best = null;
        double bd = 1e9;
        for (Map.Entry<SFGUID, jlu> en : vendorsMap().entrySet()) {
            if (placed.containsValue(en.getKey()) || old.contains(en.getKey())) continue;
            double dd = dist(objPos(en.getValue()), at);
            if (dd < bd) {
                bd = dd;
                best = en.getKey();
            }
        }
        return bd < 3 ? best : null;
    }

    /** every tick: start the objects, find the created ones, remove what the old layout left, retry a vendor that did not come */
    static void objects(long now) {
        if (bindMgr() == null || vendorMgr() == null) return;
        if (firstTick == 0) firstTick = now;
        boolean someone = false;
        for (Entry e : players.values()) if (online(e)) someone = true;
        if (!objectsDone) {
            if (!someone && now - firstTick < 45000) return;   // the world (and the AI node that makes vendor NPCs) settles first
            objectsDone = true;
            objectsAt = now;
            for (String k : OBJECTS) respawn(k, "start");
            return;
        }
        try {
            for (String k : OBJECTS) {
                if (placed.containsKey(k) || !placedAt.containsKey(k)) continue;
                SFGUID g = find(k);
                if (g != null) {
                    placed.put(k, g);
                    pendingVendor.remove(k);
                    log("live: " + k + " = " + g);
                    if (!isStone(k)) noStartingWeapons(k, g);
                    if (k.equals("lobbystone")) lobbyStone = null;
                    continue;
                }
                Long t = pendingVendor.get(k);
                Integer n = vendorTries.get(k);
                if (t != null && now - t.longValue() > 20000 && (n == null || n < 3)) {
                    log("vendor " + k + " did not appear in 20 s - asking again");
                    createVendor(k, placedAt.get(k));
                }
            }
            if (!legacyDone && now - objectsAt > 12000) {
                legacyDone = true;
                legacy();
            }
        } catch (Throwable t) {
            fail("objects", null, t);
        }
    }

    /**
     * [2026-10-24] The game gives EVERY vendor whose InteractionType lacks bit 0x80 a "change weapon" logic (fcf: (n2 & 0x80) == 0
     * -> lbm, type 16 = the client's "Starting Weapons" tab; 0x80 itself would add a house "Buy/Manage" tab). Arena vendors only
     * sell: that logic is taken out of the vendor's interaction manager again (kqe.kGA, dTj bit 16) and the flags resent.
     */
    static void noStartingWeapons(String key, SFGUID g) {
        try {
            jlu v = vendorsMap().get(g);
            kqe m = v == null ? null : v.bhC();
            if (m == null) {
                log("vendor " + key + ": no interaction manager on this node - Starting Weapons stays");
                return;
            }
            java.lang.reflect.Field fl = kqe.class.getDeclaredField("kGA"), fd = kqe.class.getDeclaredField("dTj");
            fl.setAccessible(true);
            fd.setAccessible(true);
            List logics = (List) fl.get(m);
            int removedN = 0;
            for (Iterator it = logics.iterator(); it.hasNext();) {
                Object o = it.next();
                if (o instanceof ffc && ((ffc) o).aOe() == 16) {
                    it.remove();
                    removedN++;
                }
            }
            int flags = fd.getInt(m) & ~16;
            fd.setInt(m, flags);
            try {
                java.lang.reflect.Method dc = m.getClass().getDeclaredMethod("DC", int.class);
                dc.setAccessible(true);
                dc.invoke(m, Integer.valueOf(flags));
            } catch (NoSuchMethodException x) {
                // not an inn: the flags go out with the next interaction
            }
            log("vendor " + key + ": Starting Weapons logic removed (" + removedN + "), flags " + flags);
        } catch (Throwable t) {
            fail("vendor tabs", null, t);
        }
    }

    /** stones / vendors inside the arena zone that are not ours (the level 955 blocks of an older data copy) are removed */
    static void legacy() throws Exception {
        Map m = stonesMap();
        List<SFGUID> drop = new ArrayList<SFGUID>();
        if (m != null) for (Iterator it = m.entrySet().iterator(); it.hasNext();) {
            Map.Entry en = (Map.Entry) it.next();
            SFVector3 p = objPos(en.getValue());
            if (p != null && flat(p) <= zoneR && !placed.containsValue(en.getKey())) drop.add((SFGUID) en.getKey());
        }
        for (SFGUID g : drop) {
            removeStone(g, "legacy (old layout)");
            legacyRemoved++;
        }
        drop.clear();
        for (Map.Entry<SFGUID, jlu> en : vendorsMap().entrySet()) {
            SFVector3 p = objPos(en.getValue());
            if (p != null && flat(p) <= zoneR && !placed.containsValue(en.getKey())) drop.add(en.getKey());
        }
        for (SFGUID g : drop) {
            removeVendor(g, "legacy (old layout)");
            legacyRemoved++;
        }
        lobbyStone = null;
        log("legacy objects removed: " + legacyRemoved);
    }

    // ------------------------------------------------------------------ binding

    static SFGUID lobbyStone = null;

    static SFGUID lobbyStoneGuid() {
        if (lobbyStone != null) return lobbyStone;
        SFGUID g = placed.get("lobbystone");
        if (g != null) {
            lobbyStone = g;
            return g;
        }
        return null;
    }

    static void bind(Entry e) {
        try {
            SFGUID stone = lobbyStoneGuid();
            if (stone == null) return;
            kpe k = e.pso.bRd();
            if (k != null && stone.equals(k.aGK())) {
                e.bound = true;
                return;
            }
            exv md = e.body.getMessageDelegator();
            aot a = (aot) md.a(17423, e.body.getGUID(), bvd.dO(e.body.getGUID()));
            a.aNd = stone;
            md.w(a);
            e.bound = true;
            log("bound " + e.name + " to " + objectName("lobbystone"));
        } catch (Throwable t) {
            fail("bind", e, t);
        }
    }

    // ------------------------------------------------------------------ the tick

    public static void tick() {
        if (!loaded) load();
        if (!active) return;
        preEntry();
        long now = System.currentTimeMillis();
        if (now - lastTick < 250) return;
        lastTick = now;
        scan(now);
        objects(now);
        for (Entry e : players.values()) {
            if (e.body == null) continue;
            try {
                place(e, now);
                gear(e);
            } catch (Throwable t) {
                log("player " + e.name + ": " + t);
            }
        }
        try {
            match(now);
        } catch (Throwable t) {
            log("match: " + t);
        }
        try {
            DfArenaLoadouts.tick(now);
        } catch (Throwable t) {
            log("loadouts: " + t);
        }
        try {
            DfArenaGuard.tick(now);   // [rev 5] only match participants affect each other; platforms + lobby are safe zones
        } catch (Throwable t) {
            log("guard: " + t);
        }
        if (dirty && now - lastBroadcast >= 600) {
            dirty = false;
            lastBroadcast = now;
            broadcast();
        }
    }

    static void place(Entry e, long now) {
        if (now < e.retryAt) return;
        if (e.maxAt > 0 && now >= e.maxAt && inWorld(e)) maxOutFinish(e);
        if (e.placed && !e.maxDone && e.maxStartAt > 0 && (now >= e.maxStartAt || (e.pso != null && DfGameMode.acked(e.pso) && now >= e.maxStartAt - 5000)) && inWorld(e))
            maxOutStart(e, now);
        if (!inWorld(e)) {
            e.firstSeen = now;
            return;
        }
        if (!e.bound && e.placed && now >= e.bindAt) {   // retried until the lobby stone exists (it is made at start)
            e.bindAt = now + 3000;
            bind(e);
        }
        int lm = lifeMode(e);
        if (lm != 1) return;
        SFVector3 p = pos(e);
        if (p == null) return;
        if (e.moveDest != null && now - e.moveAt > 3000) {
            // [2026-10-24, owner] no full teleport after a quick move any more: a real client lands the quick move, but its own
            // position stream lags, which made the old 3 s check send a second (loading-screen) teleport every time
            e.moveDest = null;
        }
        if (!e.placed) {
            if (now - e.firstSeen < 3000) return;
            e.placed = true;
            bind(e);
            heal(e);
            hello(e);
            e.maxStartAt = now + 6000;   // pass 1 after the ack: the client knows "quiet_skill_added" first
            if (!e.welcomed) say(e, "Welcome to The Black Ring arena. Press F at the Lobby bindstone to choose the Red or Blue team, then ready up at your team's stone.");
            e.welcomed = true;
            if (!e.participant && !home(e).contains(p, margin)) sendHome(e, "login");
            return;
        }
        if (e.spectating && !lobby.contains(p, margin)) spectate(e, false, "left-lobby");
        if (e.exempt) return;
        if (now - e.lastMove < 2500) return;
        if (e.participant && state == END) return;
        if (e.participant && state == FIGHT) {
            // [rev 4 2026-10-24, owner] anywhere inside the walls is fine (right up against them, jumping, knockback). Only a
            // player who really ends up OUTSIDE the ring walls (3D: beyond the wall's outer line + tolerance, or under the
            // floor) is out of the match, counted as a gank, and goes back to his platform like any eliminated player.
            double outer = d("seal.outer", 51.0);
            boolean outside = flat(p) > outer || p.y < floorY - 6;
            if (!outside) {
                e.pushes = 0;
                return;
            }
            pushesTotal++;
            int k = lastAttacker(e);
            Entry g = players.get(k);
            if (g != null && g != e && g.participant) {
                g.ganks++;
                sayAll(g.name + " ganked " + e.name + " (out of the ring).");
            } else sayAll(e.name + " left the ring.");
            out(e, "outside the ring walls", now);
            heal(e);
            sendHome(e, "outside the ring walls");
            return;
        }
        if (home(e).contains(p, margin)) return;
        if (!worldScope && flat(p) > zoneR) return;
        pushesTotal++;
        if (flat(p) < 50 && p.y < floorY + 14) say(e, state == FIGHT ? "A match is running in the ring - watch from the platforms." : "The ring is closed between matches.");
        else if (onPlatform(p)) say(e, e.team == NONE ? "Join a team at the Lobby bindstone (F) to go to a team platform." : "You belong on the " + TEAM_LABEL[e.team] + "'s platform.");
        sendHome(e, "off his platform");
    }

    // ------------------------------------------------------------------ max-out (owner 2026-10-24: every skill + spell at max,
    // every attribute at max, on every world entry; only what is not max yet is changed; the game's own GM paths, so the
    // normal persistence and replication apply)

    /** pass 1 at the world entry (the shared DfMaxOut, also used by the main server's tester token): the missing skills /
     *  spells that the CLIENT defines are added, the attributes set to their maximum; pass 2 three seconds later */
    static void maxOutStart(Entry e, long now) {
        if (e.maxDone) return;
        e.maxDone = true;
        if (!maxOut) {
            arrows(e);
            return;
        }
        try {
            DfMaxOut.Start s = DfMaxOut.start(e.body);
            if (s.changed()) {
                e.maxAt = now + 3000;
                log("max-out " + e.name + ": " + s);
            } else arrows(e);
        } catch (Throwable t) {
            fail("max-out", e, t);
        }
    }

    /** [2026-10-24] a bow needs an item in the ammunition slot (the game's paperdoll rule): one arrow stack, never used up */
    static void arrows(Entry e) {
        try {
            String want = s("arrows.item", "r_Arrow_01");
            int type = hsj.bvJ().getType(want);
            if (type <= 0) return;
            jua inv = (jua) e.body.eR().rK();
            for (Object o : inv.ccW().aoX().values()) {
                Object x = ((aji) o).xA();
                if (x instanceof buk && hsj.bvJ().getName(((buk) x).br()).toLowerCase().startsWith("r_arrow")) return;
            }
            for (buk b : DfArenaLoadouts.wornItems(inv)) if (hsj.bvJ().getName(b.br()).toLowerCase().startsWith("r_arrow")) return;
            fve expander = new fve();
            List list = new ArrayList();
            expander.a(type, (int) d("arrows.qty", 50), false, list);
            ft[] arr = new ft[list.size()];
            list.toArray(arr);
            java.lang.reflect.Method m = DfStaffCommands.createMethod(e.body);
            m.setAccessible(true);
            m.invoke(e.body, new Object[]{e.body.getGUID(), arr, Boolean.FALSE, Boolean.FALSE});
            log("arrows: " + want + " x" + (int) d("arrows.qty", 50) + " -> " + e.name);
        } catch (Throwable t) {
            fail("arrows", e, t);
        }
    }

    static void maxOutFinish(Entry e) {
        e.maxAt = 0;
        arrows(e);
        try {
            String r = DfMaxOut.finish(e.body);
            maxedChars++;
            log("maxed " + e.name + ": " + r);
        } catch (Throwable t) {
            fail("max-out finish", e, t);
        }
    }

    /** lvl hook (a free stall row was bought) */
    public static boolean freeSale(SFGUID inventory, int type, int qty) {
        if (!loaded) load();
        if (!active || inventory == null || type <= 0) return false;
        Entry e = players.get(inventory.getObjectSpaceGUID());
        if (e == null || e.body == null) return false;
        try {
            int[] items = sets.get(type);
            if (items == null) items = new int[]{type};
            int n = Math.max(1, Math.min(qty, 100));
            fve expander = new fve();
            List list = new ArrayList();
            for (int k = 0; k < (sets.containsKey(type) ? 1 : n); k++)
                for (int i = 0; i < items.length; i++) expander.a(items[i], 1, false, list);
            ft[] arr = new ft[list.size()];
            list.toArray(arr);
            java.lang.reflect.Method m = DfStaffCommands.createMethod(e.body);
            m.setAccessible(true);
            m.invoke(e.body, new Object[]{e.body.getGUID(), arr, Boolean.FALSE, Boolean.FALSE});
            setsGiven++;
            String name = hsj.bvJ().getName(type);
            if (sets.containsKey(type)) say(e, "Your " + setNames.get(type).replaceFirst("^r_Full Set ", "") + " set is in your backpack (" + items.length + " pieces, free).");
            log("free stall: " + name + " x" + n + " -> " + e.name + " (" + arr.length + " stacks)");
            return true;
        } catch (Throwable t) {
            log("free stall for " + e.name + ": " + t);
            return false;
        }
    }

    /** a bought full-set token turns into the set */
    static void gear(Entry e) {
        if (sets.isEmpty()) return;
        try {
            jua inv = (jua) e.body.eR().rK();
            List<buk> found = new ArrayList<buk>();
            for (Object o : inv.ccW().aoX().values()) {
                aji n = (aji) o;
                if (n.xA() instanceof buk && sets.containsKey(((buk) n.xA()).br())) found.add((buk) n.xA());
            }
            for (buk b : found) {
                int[] items = sets.get(b.br());
                String name = setNames.get(b.br());
                if (!inv.A(b.getGUID(), b.eo())) {
                    log("set token of " + e.name + " could not be removed yet");
                    continue;
                }
                fve expander = new fve();
                List list = new ArrayList();
                for (int i = 0; i < items.length; i++) expander.a(items[i], 1, false, list);
                ft[] arr = new ft[list.size()];
                list.toArray(arr);
                java.lang.reflect.Method m = DfStaffCommands.createMethod(e.body);
                m.setAccessible(true);
                m.invoke(e.body, new Object[]{e.body.getGUID(), arr, Boolean.FALSE, Boolean.FALSE});
                setsGiven++;
                say(e, "Your " + name.replaceFirst("^r_", "") + " is in your backpack (" + items.length + " pieces).");
                log("set " + name + " -> " + e.name + " (" + items.length + " items)");
            }
        } catch (Throwable t) {
            log("gear " + e.name + ": " + t);
        }
    }

    // ------------------------------------------------------------------ the match

    static long secondsLeft() {
        long el = (System.currentTimeMillis() - stateAt) / 1000;
        if (state == COUNTDOWN) return Math.max(0, countdownSec - el);
        if (state == FIGHT) return Math.max(0, limitSec - el);
        if (state == END) return Math.max(0, endSec - el);
        return 0;
    }

    /** seconds until the grace start (enough ready, not all), or -1 */
    static long autoStart() {
        if (state != IDLE || graceAt == 0) return -1;
        return Math.max(0, graceSec - (System.currentTimeMillis() - graceAt) / 1000);
    }

    static void setState(int s) {
        state = s;
        stateAt = System.currentTimeMillis();
        lastSecond = -1;
        log("state -> " + STATE[s]);
        dirty = true;
    }

    /** online team players who can play (not exempt staff) */
    static List<Entry> members() {
        List<Entry> l = new ArrayList<Entry>();
        for (Entry e : players.values()) if (online(e) && !e.exempt && (e.team == RED || e.team == BLUE)) l.add(e);
        return l;
    }

    static List<Entry> participants() {
        List<Entry> l = new ArrayList<Entry>();
        for (Entry e : players.values()) if (e.participant) l.add(e);
        return l;
    }

    static int count(List<Entry> l, int team, boolean readyOnly) {
        int n = 0;
        for (Entry e : l) if ((team == 0 || e.team == team) && (!readyOnly || e.ready)) n++;
        return n;
    }

    /** the vote: majority of the ready players (none ready: of all), tie / no vote = last type (TvT at first) */
    static void decide(List<Entry> mem) {
        List<Entry> voters = new ArrayList<Entry>();
        for (Entry e : mem) if (e.ready) voters.add(e);
        if (voters.isEmpty()) voters = mem;
        int[] n = new int[TYPE.length];
        for (Entry e : voters) if (e.vote > 0 && e.vote < n.length && (e.vote != CHAMP || champOn)) n[e.vote]++;
        int best = 0, top = 0, tied = 0;
        for (int i = 1; i < n.length; i++) {
            if (n[i] > top) {
                top = n[i];
                best = i;
                tied = 1;
            } else if (n[i] == top && top > 0) tied++;
        }
        if (top > 0 && tied == 1) {
            nextType = best;
            nextWhy = "majority";
        } else {
            boolean lastTied = lastType != 0 && (top == 0 || n[lastType] == top) && (lastType != CHAMP || champOn);
            nextType = lastTied ? lastType : top == 0 || n[TVT] == top ? TVT : n[FFA_MATCH] == top ? FFA_MATCH : CHAMP;
            nextWhy = top == 0 ? (lastTied ? "last" : "default") : (lastTied ? "tie-last" : "tie-default");
        }
        int rr = count(mem, RED, true), rb = count(mem, BLUE, true), ready = rr + rb;
        if (nextType == TVT && (rr < minPerTeam || rb < minPerTeam) && (rr == 0 || rb == 0) && ready >= minFfa) {
            nextType = FFA_MATCH;
            nextWhy = "one-side";
        }
        viable = nextType == TVT ? rr >= minPerTeam && rb >= minPerTeam : nextType == CHAMP ? ready >= 1 : ready >= minFfa;
    }

    static int votes(int type) {
        int n = 0;
        for (Entry e : members()) if (e.vote == type) n++;
        return n;
    }

    static void match(long now) {
        long el = (now - stateAt) / 1000;
        if (state == IDLE) {
            List<Entry> mem = members();
            boolean wasViable = viable;
            int wasType = nextType;
            decide(mem);
            if (wasViable != viable || wasType != nextType) dirty = true;
            if (!viable) {
                if (graceAt != 0) dirty = true;
                graceAt = 0;
                return;
            }
            int ready = count(mem, 0, true);
            if (ready == mem.size()) {
                begin("everyone is ready");
                return;
            }
            if (graceAt == 0) {
                graceAt = now;
                lastGraceSay = now;
                dirty = true;
                sayTeams(typeName(nextType) + ": " + ready + " of " + mem.size() + " ready. The match starts when everyone is ready, or in " + graceSec + " s with the ready players.");
            }
            long left = graceSec - (now - graceAt) / 1000;
            if (left <= 0) {
                begin("the " + graceSec + " s wait is over");
                return;
            }
            if (now - lastGraceSay >= 20000) {
                lastGraceSay = now;
                sayTeams(typeName(nextType) + ": " + ready + " of " + mem.size() + " ready - starting in " + left + " s.");
                dirty = true;
            }
            return;
        }
        if (state == COUNTDOWN) {
            List<Entry> ps = participants();
            if (!countdownViable(ps)) {
                sayAll("Not enough players are left - the countdown was cancelled.");
                for (Entry e : ps) e.participant = false;
                graceAt = 0;
                setState(IDLE);
                return;
            }
            long left = countdownSec - el;
            if (left != lastSecond && left > 0) {
                lastSecond = left;
                dirty = true;
                for (Entry e : players.values()) if (e.pso != null) screen(e, "Match starts in " + left, e.participant ? "Get ready!" : "", left <= 3 || left == countdownSec);
            }
            if (left <= 0) fight();
            return;
        }
        if (state == FIGHT) {
            for (Entry e : participants()) {
                boolean st = standing(e);
                int lm = e.body == null ? 0 : lifeMode(e);
                if (e.wasStanding && !st) {
                    int k = lastAttacker(e);
                    Entry killer = players.get(k);
                    if (killer != null && killer != e && killer.participant) {
                        killer.kills++;
                        sayAll(killer.name + " took down " + e.name + ".");
                    } else {
                        sayAll(e.name + " is down.");
                    }
                    e.downAt = now;
                    e.downEvent = lastEvent(e);
                    dirty = true;
                }
                if (st && e.downAt > 0) {   // revived
                    e.downAt = 0;
                    sayAll(e.name + " is back on his feet.");
                    dirty = true;
                }
                if (e.wasStanding != st) dirty = true;
                e.wasStanding = st;
                // [v1.1] out = ganked (a NEW damage event at the death), bled out, released, left; a knockdown alone is not
                if (e.body == null) out(e, "left", now);
                else if (lm >= 3) {
                    Object ev = lastEvent(e);
                    Entry g = ev instanceof kcj && ((kcj) ev).IW != null ? players.get(((kcj) ev).IW.getObjectSpaceGUID()) : null;
                    if (ev != null && ev != e.downEvent && g != null && g != e && g.participant) {
                        g.ganks++;
                        sayAll(g.name + " ganked " + e.name + ".");
                        out(e, "ganked", now);
                    } else out(e, "died", now);
                } else if (lm == 2 && e.downAt > 0 && now - e.downAt > bleedSec * 1000L) {
                    out(e, "bled out", now);
                    revive(e);
                    heal(e);
                }
            }
            int playing = participants().size();
            if (matchType == CHAMP) {
                if (DfArenaPve.champTick(now, playing)) dirty = true;
            } else if (modsRunning.contains("monsters")) DfArenaPve.modTick(now, playing);
            if (modsRunning.contains("spells")) DfArenaPve.spellTick(now, participants());
            String win = winner(false);
            if (win != null) {
                finish(win);
                return;
            }
            long left = limitSec - el;
            if (left <= 0) {
                finish(winner(true));
                return;
            }
            if (left != lastSecond && (left == 60 || left == 30 || left <= 10)) {
                lastSecond = left;
                for (Entry e : participants()) screen(e, left + " s left", null, false);
                if (left == 60 || left == 30) sayAll(left + " seconds left in the match.");
            }
            if ((el % 15 == 0 || matchType == CHAMP) && lastSecond != -100 - el) {
                lastSecond = -100 - el;
                dirty = true;   // the windows' clock
            }
            return;
        }
        if (state == END) {
            if (el >= endSec) {
                for (Entry e : participants()) {
                    if (e.body != null) {
                        if (lifeMode(e) == 2) revive(e);
                        heal(e);
                        if (lifeMode(e) == 1) sendHome(e, "match over");
                    }
                    e.participant = false;
                    rules(e);
                }
                for (Entry e : players.values()) {
                    e.ready = false;
                    e.matchTeam = NONE;
                }
                DfArenaPve.despawnAll("match over");
                for (Entry x : players.values()) spectate(x, false, "match-over");
                matchType = 0;
                graceAt = 0;
                modsRunning.clear();
                setState(IDLE);
            } else if (el == 2 && lastSecond != 2) {
                lastSecond = 2;
                for (Entry e : participants()) if (e.body != null) {
                    if (lifeMode(e) == 2) revive(e);
                    heal(e);
                }
            }
        }
    }

    static boolean countdownViable(List<Entry> ps) {
        int b = 0, r = 0, n = 0;
        for (Entry e : ps) if (e.body != null) {
            n++;
            if (e.matchTeam == BLUE) b++;
            if (e.matchTeam == RED) r++;
        }
        return matchType == TVT ? b >= 1 && r >= 1 : matchType == CHAMP ? n >= 1 : n >= 2;
    }

    static int startedWith = 0;

    static void begin(String why) {
        List<Entry> ready = new ArrayList<Entry>();
        for (Entry e : members()) if (e.ready) ready.add(e);
        matchType = nextType;
        startedWith = ready.size();
        for (Entry e : players.values()) {
            e.participant = false;
            e.kills = 0;
            e.ganks = 0;
            e.downAt = 0;
            e.outOfMatch = false;
            e.winner = false;
        }
        int ib = 0, ir = 0, iff = 0;
        StringBuilder names = new StringBuilder();
        for (Entry e : ready) {
            e.participant = true;
            e.matchTeam = matchType == TVT ? e.team : FFA;   // Free-for-All and Champion Spawn: everybody on his own / together
            if (e.matchTeam == BLUE) e.spawn = new SFVector3(spawnBlue.get(ib++ % spawnBlue.size()));
            else if (e.matchTeam == RED) e.spawn = new SFVector3(spawnRed.get(ir++ % spawnRed.size()));
            else e.spawn = new SFVector3(spawnFfa.get(iff++ % spawnFfa.size()));
            names.append(names.length() > 0 ? ", " : "").append(e.name).append(matchType == TVT ? " (" + TEAM[e.team] + ")" : "");
            DfGameMode.close(e.pso, "teamstone");
            DfGameMode.close(e.pso, "teampick");
        }
        for (Entry e : members()) if (!e.participant) say(e, "You were not ready - you sit this match out.");
        modsRunning = modsNext();
        sayAll(typeName(matchType) + " match (" + why + "): " + names + "." + (modsRunning.isEmpty() ? "" : " Modifiers: " + modsText(modsRunning) + ".")
                + " Starting in " + countdownSec + " s.");
        graceAt = 0;
        setState(COUNTDOWN);
    }

    static void fight() {
        matches++;
        for (Entry e : participants()) {
            if (e.body == null) continue;
            if (lifeMode(e) == 2) revive(e);
            heal(e);
            e.wasStanding = true;
            e.pushes = 0;
            move(e, e.spawn, "match start");
        }
        setState(FIGHT);
        for (Entry e : participants()) rules(e);   // after FIGHT: rules() reads the state
        DfArenaPve.clear();
        DfArenaPve.modNext = 0;
        if (matchType == CHAMP) DfArenaPve.champStart(System.currentTimeMillis(), participants().size());
        for (Entry e : players.values()) if (e.pso != null) screen(e, "FIGHT!", typeName(matchType) + (limitSec > 0 ? " - " + (limitSec / 60) + " min" : ""), true);
        sayAll("The ring is sealed. " + typeName(matchType) + " match " + matches + " has begun.");
    }

    static void out(Entry e, String why, long now) {
        if (!e.participant) return;
        e.participant = false;
        e.outOfMatch = true;
        e.downAt = 0;
        e.ready = false;
        rules(e);
        if (state == FIGHT || state == END) sayAll(e.name + " is out of the match (" + why + ").");
        log("out: " + e.name + " (" + why + ")");
        dirty = true;
    }

    /** null while the match goes on; at the time limit always an answer */
    static String winner(boolean timeUp) {
        List<Entry> ps = participants();
        if (matchType == CHAMP) {
            int st = 0;
            for (Entry e : ps) if (standing(e)) st++;
            String title = DfArenaPve.champTitle();
            if (DfArenaPve.championDead) return "players|" + Character.toUpperCase(title.charAt(0)) + title.substring(1) + " is slain - the players win";
            if (st == 0) return "monsters|Nobody is left standing - the champion's army wins";
            if (timeUp) return "monsters|Time is up - the champion's army holds the ring";
            return null;
        }
        if (matchType == TVT) {
            int b = 0, r = 0, kb = 0, kr = 0;
            for (Entry e : ps) {
                boolean st = standing(e);
                if (e.matchTeam == BLUE) {
                    if (st) b++;
                    kb += e.kills;
                } else {
                    if (st) r++;
                    kr += e.kills;
                }
            }
            for (Entry e : players.values()) if (!e.participant && e.matchTeam == BLUE) kb += e.kills;
            for (Entry e : players.values()) if (!e.participant && e.matchTeam == RED) kr += e.kills;
            if (!timeUp) {
                if (b == 0 && r == 0) return "draw|Nobody is left standing";
                if (b == 0) return "red|Red team wins";
                if (r == 0) return "blue|Blue team wins";
                return null;
            }
            if (b != r) return (b > r ? "blue|Blue team wins" : "red|Red team wins") + " on time (" + Math.max(b, r) + " to " + Math.min(b, r) + " standing)";
            if (kb != kr) return (kb > kr ? "blue|Blue team wins" : "red|Red team wins") + " on time (more takedowns)";
            return "draw|Draw on time";
        }
        List<Entry> st = new ArrayList<Entry>();
        for (Entry e : ps) if (standing(e)) st.add(e);
        if (!timeUp) {
            if (startedWith < 2) return null;
            if (st.size() == 1) return "p" + st.get(0).m + "|" + st.get(0).name + " wins";
            if (st.isEmpty()) return "draw|Nobody is left standing";
            return null;
        }
        if (st.size() == 1) return "p" + st.get(0).m + "|" + st.get(0).name + " wins on time";
        Entry best = null;
        boolean tie = false;
        for (Entry e : st) {
            if (best == null || e.kills > best.kills) {
                best = e;
                tie = false;
            } else if (e.kills == best.kills) tie = true;
        }
        if (best == null || tie) return "draw|Draw on time";
        return "p" + best.m + "|" + best.name + " wins on time (most takedowns)";
    }

    static void finish(String result) {
        String text = result.substring(result.indexOf('|') + 1);
        lastResult = text;
        lastType = matchType;
        StringBuilder board = new StringBuilder();
        for (Entry e : players.values()) if (e.matchTeam != NONE && (e.participant || e.kills > 0))
            board.append(board.length() > 0 ? ", " : "").append(e.name).append(" ").append(e.kills);
        String who = result.substring(0, result.indexOf('|'));
        for (Entry e : players.values()) {
            if (e.matchTeam == NONE) continue;
            e.winner = who.equals(TEAM[e.matchTeam]) || who.equals("p" + e.m) || (who.equals("players") && matchType == CHAMP);
        }
        StringBuilder gk = new StringBuilder();
        for (Entry e : players.values()) if (e.matchTeam != NONE && e.ganks > 0) gk.append(gk.length() > 0 ? ", " : "").append(e.name).append(" ").append(e.ganks);
        setState(END);
        DfArenaPve.despawnAll("match decided");
        sayAll("MATCH OVER: " + text + "." + (board.length() > 0 ? " Takedowns: " + board + "." : "") + (gk.length() > 0 ? " Ganks: " + gk + "." : ""));
        StringBuilder sc = new StringBuilder();
        for (Entry e : players.values()) if (e.matchTeam != NONE)
            sc.append(sc.length() > 0 ? ";" : "").append(e.name.replace(':', ' ').replace(';', ' ')).append(':').append(TEAM[e.team]).append(':').append(e.kills)
                    .append(':').append(e.ganks).append(':').append(e.winner ? "W" : "").append(e.outOfMatch ? "O" : "");
        for (Entry e : players.values()) if (e.pso != null && e.placed) DfGameMode.line(e.pso, "score " + sc);
        for (Entry e : players.values()) if (e.pso != null) screen(e, text.toUpperCase(), "Match over", true);
    }

    /** stop everything; keepTeams=false also clears every team and vote */
    static void reset(boolean keepTeams) {
        for (Entry e : players.values()) {
            e.participant = false;
            e.ready = false;
            e.matchTeam = NONE;
            if (!keepTeams) {
                e.team = NONE;
                e.vote = 0;
            }
            if (e.pso != null) rules(e);
        }
        DfArenaPve.despawnAll("reset");
        matchType = 0;
        graceAt = 0;
        modsRunning.clear();
        setState(IDLE);
    }

    static String typeName(int t) {
        return t == TVT ? "Team vs Team" : t == FFA_MATCH ? "Free-for-All" : t == CHAMP ? "Champion Spawn" : "no";
    }

    // ------------------------------------------------------------------ the game-mode channel (DfGameMode / New UI DfUiMode)

    static boolean dirty = false;
    static long lastBroadcast = 0;

    /** the client rules for one player: reagents / arrows free while he fights in the running match */
    static void rules(Entry e) {
        rules(e, false);
    }

    static void rules(Entry e, boolean force) {
        if (e.pso == null) return;
        String v = freeEverywhere || (e.participant && (state == FIGHT || state == END)) ? "on" : "off";
        DfGameMode.rule(e.pso, "free_reagents", v, force);
        DfGameMode.rule(e.pso, "free_ammo", v, force);
        DfGameMode.rule(e.pso, "quiet_skill_added", maxOut ? "on" : "off", force);   // v1.1: the client hides the max-out's "skill added" burst
        dirty = true;
    }

    static void hello(Entry e) {
        DfGameMode.hello(e.pso);
        rules(e, true);   // records the rule switches for the server's own checks (sent once the client acknowledges)
    }

    static void snapshot(Entry e) {
        if (e.pso == null) return;
        DfGameMode.team(e.pso, "red", (int) Long.parseLong(s("team.red.colour", "DC4A3C"), 16), s("team.red.label", "Red team"));
        DfGameMode.team(e.pso, "blue", (int) Long.parseLong(s("team.blue.colour", "3B82F6"), 16), s("team.blue.label", "Blue team"));
        DfGameMode.zone(e.pso, "ring", String.format(java.util.Locale.ROOT, "circle %.1f %.1f %.1f %.1f %.1f", cx, cz, sealR, floorY - 4, floorY + 14), "sealed");
        DfGameMode.line(e.pso, String.format(java.util.Locale.ROOT, "map %.1f %.1f %.1f", cx, cz, mapR));
        DfGameMode.line(e.pso, "type tvt " + s("type.tvt.label", "Team vs Team|Red against Blue; a team is out when all its players are out"));
        DfGameMode.line(e.pso, "type ffa " + s("type.ffa.label", "Free-for-All|everybody against everybody, last one standing wins"));
        if (champOn) DfGameMode.line(e.pso, "type champ " + s("type.champ.label", "Champion Spawn|all together against waves of monsters and their champion"));
        for (String[] m : MODS) if (modEnabled(m[0])) DfGameMode.line(e.pso, "mod " + m[0] + " " + s("mod." + m[0] + ".label", m[1]));
        rules(e, true);
        personal(e);
        stateTo(e);
        rostersTo(e);
    }

    static String stateLine() {
        List<Entry> mem = members();
        return "phase=" + STATE[state] + " next=" + TYPE[nextType] + " why=" + nextWhy + " ok=" + (viable ? 1 : 0) + " type=" + TYPE[matchType]
                + " tvt=" + votes(TVT) + " ffa=" + votes(FFA_MATCH) + " ready=" + count(mem, 0, true) + " members=" + mem.size()
                + " red=" + count(mem, RED, false) + " blue=" + count(mem, BLUE, false) + " auto=" + autoStart() + " left=" + secondsLeft()
                + " last=" + TYPE[lastType] + " minffa=" + minFfa + " minteam=" + minPerTeam + " matches=" + matches
                + " votes=tvt:" + votes(TVT) + ",ffa:" + votes(FFA_MATCH) + (champOn ? ",champ:" + votes(CHAMP) : "") + " mods=" + modsText(state == IDLE ? modsNext() : modsRunning)
                + " bleed=" + bleedSec + " spectators=" + spectators();
    }

    // ------------------------------------------------------------------ [v1.1] match modifiers (vote like the type)

    static java.util.Set<String> modsRunning = new java.util.HashSet<String>();

    static boolean modEnabled(String id) {
        return "true".equalsIgnoreCase(s("mod." + id + ".enabled", "false"));
    }

    /** ON next match: more than half of the ready players want it (nobody ready: of all team players) */
    static java.util.Set<String> modsNext() {
        java.util.Set<String> on = new java.util.HashSet<String>();
        List<Entry> mem = members(), base = new ArrayList<Entry>();
        for (Entry e : mem) if (e.ready) base.add(e);
        if (base.isEmpty()) base = mem;
        for (String[] m : MODS) {
            if (!modEnabled(m[0]) || base.isEmpty()) continue;
            int want = 0;
            for (Entry e : base) if (e.mods.contains(m[0])) want++;
            if (want * 2 > base.size()) on.add(m[0]);
        }
        return on;
    }

    static String modsText(java.util.Set<String> s) {
        if (s.isEmpty()) return "-";
        StringBuilder b = new StringBuilder();
        for (String[] m : MODS) if (s.contains(m[0])) b.append(b.length() > 0 ? "," : "").append(m[0]);
        return b.length() == 0 ? "-" : b.toString();
    }

    static void modStates(Entry e) {
        java.util.Set<String> next = state == IDLE ? modsNext() : modsRunning;
        List<Entry> mem = members(), base = new ArrayList<Entry>();
        for (Entry x : mem) if (x.ready) base.add(x);
        for (String[] m : MODS) {
            if (!modEnabled(m[0])) continue;
            int want = 0;
            for (Entry x : base) if (x.mods.contains(m[0])) want++;
            DfGameMode.line(e.pso, "modstate " + m[0] + " want=" + want + " ready=" + base.size() + " on=" + (next.contains(m[0]) ? 1 : 0));
        }
    }

    static void mod(Entry e, String id, String how) {
        boolean known = false;
        for (String[] m : MODS) if (m[0].equals(id) && modEnabled(id)) known = true;
        if (!known) {
            say(e, "There is no match modifier '" + id + "' on this server.");
            return;
        }
        boolean on = how.equals("on") ? true : how.equals("off") ? false : !e.mods.contains(id);
        if (on) e.mods.add(id);
        else e.mods.remove(id);
        dirty = true;
    }

    static void stateTo(Entry e) {
        DfGameMode.state(e.pso, stateLine());
    }

    static void personal(Entry e) {
        long bleed = e.downAt > 0 && state == FIGHT ? Math.max(0, bleedSec - (System.currentTimeMillis() - e.downAt) / 1000) : -1;
        DfGameMode.me(e.pso, "team=" + TEAM[e.team] + " ready=" + (e.ready ? 1 : 0) + " vote=" + TYPE[e.vote] + " in=" + (e.participant ? 1 : 0)
                + " gm=" + (gm(e) ? 1 : 0) + " mods=" + modsText(e.mods) + " bleed=" + bleed + " spec=" + (e.spectating ? 1 : 0) + " name=" + DfGameMode.clean(e.name));   // name last: its value is the rest of the line
    }

    static List<String> roster(int team) {
        List<String> l = new ArrayList<String>();
        for (Entry x : players.values()) {
            if (!online(x) || x.team != team) continue;
            StringBuilder f = new StringBuilder();
            if (x.ready) f.append('R');
            if (x.vote == TVT) f.append('T');
            if (x.vote == FFA_MATCH) f.append('F');
            if (x.participant) f.append('M');
            if (x.vote == CHAMP) f.append('C');
            boolean down = x.participant && state == FIGHT && !standing(x);
            boolean gone = x.outOfMatch && (state == FIGHT || state == END);
            if (down) f.append('K');
            if (gone) f.append('O');
            if (down || gone) f.append('D');
            if (x.winner && state == END) f.append('W');
            if (x.exempt) f.append('X');
            l.add(x.name.replace(':', ' ') + ":" + f);
        }
        return l;
    }

    static void rostersTo(Entry e) {
        DfGameMode.roster(e.pso, "red", roster(RED));
        DfGameMode.roster(e.pso, "blue", roster(BLUE));
    }

    static void broadcast() {
        String st = stateLine();
        String champLine = matchType == CHAMP ? DfArenaPve.progress(System.currentTimeMillis()) : "";
        List<String> r = roster(RED), b = roster(BLUE);
        for (Entry e : players.values()) {
            if (!online(e) || !e.placed) continue;
            DfGameMode.state(e.pso, st);
            personal(e);
            modStates(e);
            if (matchType == CHAMP && (state == FIGHT || state == END)) DfGameMode.line(e.pso, champLine);
            DfGameMode.roster(e.pso, "red", r);
            DfGameMode.roster(e.pso, "blue", b);
        }
    }

    static boolean gm(Entry e) {
        try {
            return e.pso.bRw() != null && e.pso.bRw().ordinal() >= DfChatCommands.TIER_MIN[DfChatCommands.GM];
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ [9.7] spectate (free camera from the Lobby)

    static void spectate(Entry e, boolean on, String reason) {
        if (e.pso == null) return;
        if (!on) {
            if (!e.spectating) return;
            e.spectating = false;
            DfGameMode.line(e.pso, "spectate off " + reason);
            dirty = true;
            return;
        }
        SFVector3 p = pos(e);
        if (e.team != NONE || e.participant || p == null || !lobby.contains(p, margin)) {
            String why = "Only from the Lobby without a team.";
            say(e, why);
            if (DfGameMode.acked(e.pso)) DfGameMode.notice(e.pso, why);
            return;
        }
        if (!DfGameMode.acked(e.pso)) {
            say(e, "Spectating needs the New UI (it moves the camera, not your character).");
            return;
        }
        e.spectating = true;
        DfGameMode.line(e.pso, String.format(java.util.Locale.ROOT, "spectate on %.1f %.1f %.1f %.1f %.1f", cx, cz, d("spectate.radius", 120),
                d("spectate.y0", floorY - 8), d("spectate.y1", floorY + 78)));
        dirty = true;
    }

    static int spectators() {
        int n = 0;
        for (Entry e : players.values()) if (e.spectating && online(e)) n++;
        return n;
    }

    static final DfGameMode.Handler MODE = new DfGameMode.Handler() {
        public void action(jis pso, String verb, String[] args, int level) {
            Entry e = entry(pso);
            String a = args.length > 0 ? args[0].toLowerCase() : "";
            if (verb.equals("join")) join(e, a.equals("red") ? RED : a.equals("blue") ? BLUE : NONE);
            else if (verb.equals("leave")) join(e, NONE);
            else if (verb.equals("ready")) ready(e, a.equals("on") ? 1 : a.equals("off") ? 0 : -1);
            else if (verb.equals("vote")) vote(e, a);
            else if (verb.equals("mod")) mod(e, a, args.length > 1 ? args[1].toLowerCase() : "toggle");
            else if (verb.equals("spectate")) spectate(e, a.equals("on") || (a.length() == 0 && !e.spectating), "stopped");
            else if (verb.equals("loadouts") || verb.equals("catalog") || verb.equals("loadout")) DfArenaLoadouts.action(e, verb, args);
            else DfGameMode.notice(pso, "Unknown action: " + verb);
        }

        public void snapshot(jis pso) {
            DfArena.snapshot(entry(pso));
        }
    };

    // ------------------------------------------------------------------ actions (stones, windows, commands)

    static Entry entry(jis pso) {
        if (pso == null) return null;
        int m = pso.getGUID().getObjectSpaceGUID();
        Entry e = players.get(m);
        if (e == null) {
            e = new Entry();
            e.m = m;
            e.firstSeen = System.currentTimeMillis();
            players.put(m, e);
        }
        e.pso = pso;
        e.body = pso.bQR();
        e.name = pso.kQ();
        return e;
    }

    static void join(Entry e, int team) {
        if (e.team == team) {
            if (team != NONE && !home(e).contains(pos(e), margin)) sendHome(e, "team " + TEAM[team]);
            dirty = true;
            return;
        }
        if (e.participant && (state == COUNTDOWN || state == FIGHT)) {
            if (state == COUNTDOWN) {
                e.participant = false;
                say(e, "You left the match before it began.");
            } else {
                out(e, "left the team", System.currentTimeMillis());
                heal(e);
            }
        }
        if (team != NONE && maxTeamDiff > 0) {
            List<Entry> mem = members();
            int mine = count(mem, team, false) + 1, other = count(mem, team == RED ? BLUE : RED, false) - (e.team != NONE && e.team != team ? 1 : 0);
            if (mine - other > maxTeamDiff) {
                String msg = "The " + TEAM_LABEL[team] + " is full for now (" + (mine - 1) + " v " + other + ") - join the other team.";
                say(e, msg);
                if (e.pso != null) DfGameMode.notice(e.pso, msg);
                return;
            }
        }
        if (team != NONE) spectate(e, false, "joined-team");
        e.team = team;
        e.ready = false;
        if (team == NONE) e.vote = 0;
        say(e, team == NONE ? "You left your team; you are back in the lobby." : "You joined the " + TEAM_LABEL[team] + ". Press F at your team's stone to ready up.");
        sendHome(e, "team " + TEAM[team]);
        if (state == COUNTDOWN || state == FIGHT) say(e, "A match is running - you will be in the next one.");
        if (e.pso != null && DfGameMode.acked(e.pso)) DfGameMode.close(e.pso, "teampick");
        dirty = true;
    }

    /** on: 1 = ready, 0 = not ready, -1 = toggle */
    static void ready(Entry e, int on) {
        if (e.team == NONE) {
            say(e, "Join the Red or Blue team first (the Lobby bindstone, F).");
            return;
        }
        if (e.participant && state != IDLE) {
            if (state == COUNTDOWN && on != 1) {
                e.participant = false;
                e.ready = false;
                sayAll(e.name + " left the match before it began.");
                dirty = true;
            }
            return;
        }
        boolean want = on < 0 ? !e.ready : on == 1;
        if (want == e.ready) {
            dirty = true;
            return;
        }
        e.ready = want;
        List<Entry> mem = members();
        int r = count(mem, 0, true);
        for (Entry x : mem) say(x, e.name + (e.ready ? " is READY" : " is not ready") + " (" + r + " of " + mem.size() + ")."
                + (state != IDLE && e.ready ? " (next match)" : ""));
        dirty = true;
    }

    static void vote(Entry e, String what) {
        if (e.team == NONE) {
            say(e, "Join a team first to vote.");
            return;
        }
        int v = what.equals("ffa") || what.equals("free") ? FFA_MATCH : what.equals("tvt") || what.equals("team") ? TVT
                : (what.equals("champ") || what.equals("champion")) && champOn ? CHAMP : 0;
        e.vote = v;
        say(e, v == 0 ? "Your vote is cleared." : "You vote for " + typeName(v) + ".");
        dirty = true;
    }

    static void status(Entry e) {
        decide(members());
        say(e, "Arena: " + STATE[state] + (state != IDLE ? " (" + typeName(matchType) + ", " + secondsLeft() + " s)" : "") + ". You: " + TEAM_LABEL[e.team]
                + (e.participant ? ", in the match" : e.ready ? ", ready" : "") + (e.vote != 0 ? ", vote " + typeName(e.vote) : "") + ". Next match: "
                + typeName(nextType) + " (votes TvT " + votes(TVT) + ", FFA " + votes(FFA_MATCH) + "). Last result: " + lastResult + ".");
        for (int t = RED; t <= BLUE; t++) {
            StringBuilder b = new StringBuilder();
            for (Entry x : players.values()) if (online(x) && x.team == t)
                b.append(b.length() > 0 ? ", " : "").append(x.name).append(x.participant ? (state == FIGHT && !standing(x) ? " [down]" : " [in match]") : x.ready ? " [ready]" : "");
            say(e, TEAM_LABEL[t] + ": " + (b.length() == 0 ? "nobody" : b.toString()));
        }
    }

    /** dgy hook: F on one of the arena's stones. true = handled here (the stone's own use does not run). */
    public static boolean use(SFGUID source, Object target) {
        if (!loaded) load();
        if (!active || !(target instanceof gcu)) return false;
        try {
            gcu g = (gcu) target;
            String hit = null;
            for (Map.Entry<String, SFGUID> en : placed.entrySet()) if (en.getValue().equals(g.getGUID())) hit = en.getKey();
            if (hit == null) {   // not resolved yet: by position
                SFVector3 p = objPos(g);
                for (Map.Entry<String, float[]> en : placedAt.entrySet())
                    if ((isStone(en.getKey()) || isLoadout(en.getKey())) && dist(p, en.getValue()) < 2) hit = en.getKey();
            }
            if (hit == null || !(isStone(hit) || isLoadout(hit))) return false;
            kof o = jej.gcl.br(source);
            beo body = o instanceof beo ? (beo) o : null;
            if (body == null || body.Kw() == null) return true;
            Entry e = entry(body.Kw());
            log("use " + hit + " by " + e.name);
            boolean ui = DfGameMode.acked(e.pso);
            if (hit.equals("lobbystone")) {
                bind(e);
                if (ui) {
                    snapshot(e);
                    DfGameMode.open(e.pso, "teampick", "");
                } else {
                    status(e);
                    say(e, "Choose a team: type !arena join red or !arena join blue (the New UI shows a window here).");
                }
            } else if (hit.endsWith("loadout")) {
                int team = hit.startsWith("red") ? RED : BLUE;
                if (e.team != team) {
                    say(e, "These are the " + TEAM_LABEL[team] + "'s loadouts. Choose your team at the Lobby bindstone.");
                    return true;
                }
                if (ui) {
                    DfArenaLoadouts.list(e);
                    DfGameMode.open(e.pso, "loadouts", TEAM[team]);
                } else {
                    DfArenaLoadouts.action(e, "loadout", new String[]{"list"});
                    say(e, "Loadouts: !arena loadout save <1-" + DfArenaLoadouts.max() + "> <name>, !arena loadout equip <n>, !arena loadout delete <n>, !arena loadout list.");
                }
            } else {
                int team = hit.equals("redstone") ? RED : BLUE;
                if (e.team != team) {
                    say(e, "This is the " + TEAM_LABEL[team] + "'s stone. Choose your team at the Lobby bindstone.");
                    return true;
                }
                if (ui) {
                    snapshot(e);
                    DfGameMode.open(e.pso, "teamstone", TEAM[team]);
                } else {
                    status(e);
                    say(e, "Type !ready to toggle READY, !arena vote ffa or !arena vote tvt to vote, !arena join none to leave the team.");
                }
            }
            return true;
        } catch (Throwable t) {
            log("use: " + t);
            return false;
        }
    }

    // ------------------------------------------------------------------ commands

    static final String[] DETAILS = {
        "!arena                       status + this help",
        "!arena join red|blue|none    pick a side (the Lobby bindstone's window does the same)",
        "!ready (!arena ready)        ready / not ready (the team stone's window does the same)",
        "!arena vote ffa|tvt|none     your vote for the next match's type",
        "!arena leave                 leave your team (forfeits a running match)",
        "!arena loadout list|save <n> <name>|equip <n>|delete <n>  your saved gear sets (the Loadouts stone does the same)",
        "staff: !arena start          start the countdown now with the ready players",
        "staff: !arena stop           end the running match (no winner), everyone back to the platforms",
        "staff: !arena reset          stop + clear all teams + re-read the config + re-place the objects",
        "staff: !arena place <obj> [yaw]  put lobbystone|redstone|bluestone|redvendor1..3|bluevendor1..3 where you stand, facing your way (or yaw degrees)",
        "staff: !arena bounds lobby|red|blue a|b|show  record a platform's area: stand on one corner (a), then the opposite corner (b)",
        "staff: !arena arrive lobby|red|blue  where players arrive on that platform (where you stand)",
        "staff: !arena spawnpoint red|blue|ffa add|clear|show  the match start spots in the ring",
        "staff: !arena layout         print every position of the config",
        "staff: !arena set <key> <value>  any other config value (match.bleedSeconds, match.graceSeconds, mod.<id>.enabled, maxout ...)",
        "staff: !arena reload         re-read the config file and move what changed",
        "staff: !arena limit <s>      match time limit in seconds (this server run)",
        "staff: !arena exempt [on|off]  the platform / ring rule leaves you alone (to walk around)"};

    public static void register() {
        DfGameMode.register();
        DfChatCommands.register("arena", "[join <team>|ready|vote <type>|leave|status]", "the arena game mode (teams, matches)", DETAILS, DfChatCommands.PLAYER,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) {
                        command(c, c.args.length > 0 ? c.args[0].toLowerCase() : "");
                    }
                });
        DfChatCommands.register("ready", "", "ready / not ready for the next arena match", new String[]{"!ready  toggles your READY for the next arena match"},
                DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) {
                        command(c, "ready");
                    }
                });
    }

    static final String[] AREAS = {"lobby", "red", "blue"};

    static boolean oneOf(String s, String[] a) {
        for (String x : a) if (x.equals(s)) return true;
        return false;
    }

    static String f1(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    static void command(DfChatCommands.Ctx c, String sub) {
        if (!loaded) load();
        if (!active && !(c.level >= DfChatCommands.TIER_MIN[DfChatCommands.GM] && (sub.equals("layout") || sub.equals("reload")))) {
            c.error("The arena mode is not running on this server" + (configNote.length() > 0 ? " (" + configNote + ")" : "") + ".");
            return;
        }
        Entry e = entry(c.pso);
        boolean gm = c.level >= DfChatCommands.TIER_MIN[DfChatCommands.GM];
        String arg = c.args.length > 1 ? c.args[1].toLowerCase() : "";
        String arg2 = c.args.length > 2 ? c.args[2].toLowerCase() : "";
        if (sub.equals("") || sub.equals("help")) {
            status(e);
            for (String l : DETAILS) if (gm || !l.startsWith("staff")) c.say("  " + l);
        } else if (sub.equals("status")) status(e);
        else if (sub.equals("join")) {
            int t = arg.equals("blue") ? BLUE : arg.equals("red") ? RED : arg.equals("none") || arg.equals("lobby") || arg.equals("spectate") ? NONE : -1;
            if (t < 0) c.error("Usage: !arena join red|blue|none");
            else join(e, t);
        } else if (sub.equals("ready")) ready(e, arg.equals("on") ? 1 : arg.equals("off") ? 0 : -1);
        else if (sub.equals("vote")) vote(e, arg);
        else if (sub.equals("leave")) join(e, NONE);
        else if (sub.equals("spectate")) spectate(e, arg.equals("on") || (arg.length() == 0 && !e.spectating), "stopped");
        else if (sub.equals("loadout") || sub.equals("loadouts")) {
            String[] rest = new String[Math.max(0, c.args.length - 1)];
            for (int i = 1; i < c.args.length; i++) rest[i - 1] = c.args[i];
            DfArenaLoadouts.action(e, "loadout", rest);
        } else if (!gm) c.error("(error) unknown arena command: " + sub + " (!arena for help)");
        else if (sub.equals("start")) {
            if (state != IDLE) {
                c.say("A match is already " + STATE[state] + ".");
                return;
            }
            decide(members());
            if (!viable) {
                c.say("Not enough ready players for " + typeName(nextType) + " (Team vs Team: " + minPerTeam + " per side; Free-for-All: " + minFfa + ").");
                return;
            }
            DfChatCommands.audit("!arena start by " + c.pso.kQ());
            begin("started by staff");
        } else if (sub.equals("stop")) {
            if (state == IDLE) {
                c.say("No match is running.");
                return;
            }
            DfChatCommands.audit("!arena stop by " + c.pso.kQ());
            sayAll("The match was stopped by " + c.pso.kQ() + ".");
            for (Entry x : participants()) if (x.body != null) {
                if (lifeMode(x) == 2) revive(x);
                heal(x);
                sendHome(x, "match stopped");
            }
            screenAll("Match stopped", "", true);
            reset(true);
        } else if (sub.equals("reset")) {
            DfChatCommands.audit("!arena reset by " + c.pso.kQ());
            for (Entry x : participants()) if (x.body != null) {
                if (lifeMode(x) == 2) revive(x);
                heal(x);
            }
            reset(false);
            reload(c);
            for (Entry x : players.values()) if (x.body != null && !x.exempt && pos(x) != null && !lobby.contains(pos(x), margin)) sendHome(x, "arena reset");
            sayAll("The arena was reset by " + c.pso.kQ() + ": all teams cleared.");
        } else if (sub.equals("reload")) {
            DfChatCommands.audit("!arena reload by " + c.pso.kQ());
            reload(c);
        } else if (sub.equals("limit")) {
            try {
                limitSec = Math.max(30, Integer.parseInt(arg));
                c.say("Match time limit: " + limitSec + " s.");
            } catch (Exception x) {
                c.error("Usage: !arena limit <seconds>");
            }
        } else if (sub.equals("exempt")) {
            e.exempt = arg.equals("") ? !e.exempt : arg.equals("on");
            c.say("Arena rules for you: " + (e.exempt ? "OFF (you can go anywhere)" : "ON") + ".");
            dirty = true;
        } else if (sub.equals("place")) {
            if (!oneOf(arg, OBJECTS)) {
                c.error("Usage: !arena place lobbystone|redstone|bluestone|redloadout|blueloadout|redvendor1..5|bluevendor1..5 [yaw degrees]");
                return;
            }
            SFVector3 p = pos(e);
            if (p == null) {
                c.error("Your position is not known yet.");
                return;
            }
            double deg = Math.toDegrees(yaw(e));
            if (arg2.length() > 0) try {
                deg = Double.parseDouble(arg2);
            } catch (Exception x) {
                c.error("yaw must be degrees");
                return;
            }
            String v = f1(p.x) + "," + f1(p.y) + "," + f1(p.z) + "," + Math.round(((deg % 360) + 360) % 360);
            if (!save("object." + arg, v)) {
                c.error("Could not write " + FILE + " (see the GL log).");
                return;
            }
            DfChatCommands.audit("!arena place " + arg + " = " + v + " by " + c.pso.kQ());
            respawn(arg, "placed by " + c.pso.kQ());
            c.say("Placed " + arg + " at " + v + " (x,y,z,facing). Saved to " + FILE.getName() + "." + outside(arg));
        } else if (sub.equals("bounds")) {
            if (!oneOf(arg, AREAS)) {
                c.error("Usage: !arena bounds lobby|red|blue a|b|show   (a = stand on one corner of the platform, b = the opposite corner)");
                return;
            }
            Box b = arg.equals("lobby") ? lobby : arg.equals("red") ? red : blue;
            if (arg2.equals("show") || arg2.equals("")) {
                c.say(arg + ": " + (b == null ? "not set" : "x " + f1(b.x0) + ".." + f1(b.x1) + ", z " + f1(b.z0) + ".." + f1(b.z1) + ", floor " + f1(b.top)
                        + ", arrive " + fmt(b.centre())));
                return;
            }
            SFVector3 p = pos(e);
            if (p == null) {
                c.error("Your position is not known yet.");
                return;
            }
            if (arg2.equals("a")) {
                e.cornerA = new float[]{p.x, p.y, p.z};
                c.say("Corner A of " + arg + " = " + fmt(p) + ". Now stand on the opposite corner and type !arena bounds " + arg + " b.");
                return;
            }
            if (!arg2.equals("b") || e.cornerA == null) {
                c.error("First !arena bounds " + arg + " a (one corner), then b (the opposite corner).");
                return;
            }
            float[] a = e.cornerA;
            double x0 = Math.min(a[0], p.x), x1 = Math.max(a[0], p.x), z0 = Math.min(a[2], p.z), z1 = Math.max(a[2], p.z), top = Math.min(a[1], p.y);
            if (x1 - x0 < 3 || z1 - z0 < 3) {
                c.error("That area is smaller than 3 x 3 m - stand on two opposite corners.");
                return;
            }
            String v = f1(x0) + "," + f1(x1) + "," + f1(z0) + "," + f1(z1) + "," + f1(top);
            if (!save("platform." + arg, v)) {
                c.error("Could not write " + FILE + ".");
                return;
            }
            e.cornerA = null;
            DfChatCommands.audit("!arena bounds " + arg + " = " + v + " by " + c.pso.kQ());
            Box nb = box(arg);
            if (arg.equals("lobby")) lobby = nb;
            else if (arg.equals("red")) red = nb;
            else blue = nb;
            StringBuilder warn = new StringBuilder();
            for (String k : OBJECTS) if (platformOf(k) == nb && outside(k).length() > 0) warn.append(" ").append(k).append(" is").append(outside(k)).append(".");
            c.say("Platform " + arg + " = x " + f1(x0) + ".." + f1(x1) + ", z " + f1(z0) + ".." + f1(z1) + ", floor " + f1(top) + ". Saved; in force now." + warn);
            dirty = true;
        } else if (sub.equals("arrive")) {
            if (!oneOf(arg, AREAS)) {
                c.error("Usage: !arena arrive lobby|red|blue   (stand where players should arrive)");
                return;
            }
            SFVector3 p = pos(e);
            String v = f1(p.x) + "," + f1(p.y + 0.3) + "," + f1(p.z);
            if (!save("arrive." + arg, v)) return;
            Box nb = box(arg);
            if (arg.equals("lobby")) lobby = nb;
            else if (arg.equals("red")) red = nb;
            else blue = nb;
            c.say("Players arrive on " + arg + " at " + v + ".");
        } else if (sub.equals("spawnpoint")) {
            if (!oneOf(arg, new String[]{"red", "blue", "ffa"})) {
                c.error("Usage: !arena spawnpoint red|blue|ffa add|clear|show");
                return;
            }
            List<SFVector3> l = arg.equals("red") ? spawnRed : arg.equals("blue") ? spawnBlue : spawnFfa;
            if (arg2.equals("add")) {
                SFVector3 p = pos(e);
                String cur = cfg.getProperty("spawn." + arg, "").trim();
                if (cur.length() > 0 && cfg.getProperty("spawn." + arg + ".set", "").length() == 0) cur = "";   // the first add replaces the shipped list
                String v = (cur.length() > 0 ? cur + ";" : "") + f1(p.x) + "," + f1(p.y + 0.3) + "," + f1(p.z);
                Map<String, String> ch = new LinkedHashMap<String, String>();
                ch.put("spawn." + arg, v);
                ch.put("spawn." + arg + ".set", "1");
                if (!save(ch)) return;
                spots("spawn." + arg, l);
                c.say("Spawn points " + arg + ": " + l.size() + ".");
            } else if (arg2.equals("clear")) {
                Map<String, String> ch = new LinkedHashMap<String, String>();
                ch.put("spawn." + arg + ".set", "");
                save(ch);
                c.say("The next !arena spawnpoint " + arg + " add starts a new list (the current " + l.size() + " stay until then).");
            } else c.say("Spawn points " + arg + " (" + l.size() + "): " + cfg.getProperty("spawn." + arg, ""));
        } else if (sub.equals("set")) {   // [v1.1] any plain config key (timings, switches); saved + re-read at once
            String key = c.args.length > 1 ? c.args[1] : "";
            String val = c.rest(2);
            if (key.length() == 0 || key.startsWith("object.") || key.startsWith("platform.") || key.startsWith("set.") || key.indexOf('=') >= 0) {
                c.error("Usage: !arena set <key> <value>  (e.g. match.bleedSeconds 60, mod.monsters.enabled true; positions: !arena place / bounds)");
                return;
            }
            if (!save(key, val.length() == 0 ? null : val)) {
                c.error("Could not write " + FILE + ".");
                return;
            }
            DfChatCommands.audit("!arena set " + key + " = " + val + " by " + c.pso.kQ());
            reload(null);
            c.say("Config " + key + " = " + (val.length() == 0 ? "(removed)" : val) + ". Saved and in force.");
        } else if (sub.equals("pve")) {   // [v1.1] monster tools: spawn <resource> at your spot, scan, clear
            if (arg.equals("spawn") && c.args.length > 2) {
                SFVector3 p = pos(e);
                String res = c.rest(2);
                if (!res.startsWith("r_")) res = "r_" + res;
                c.say(DfArenaPve.spawn(res, new SFVector3(p.x + 3, p.y, p.z)) ? "Spawn of " + res + " requested (the AI node makes it in a few seconds)." : "Could not spawn " + res + ".");
            } else if (arg.equals("clear")) {
                DfArenaPve.despawnAll("cleared by " + c.pso.kQ());
                c.say("Monsters in the ring sent away.");
            } else {
                String d = DfArenaPve.diag();
                log("pve diag: " + d);
                c.say("PvE: " + DfArenaPve.report() + " | " + d);
            }
        } else if (sub.equals("layout")) {
            c.say("Arena layout (" + FILE + "): centre " + f1(cx) + "," + f1(cz) + ", floor " + f1(floorY) + ", sealed ring " + f1(sealR) + " m"
                    + (configNote.length() > 0 ? " - " + configNote : ""));
            for (String a : AREAS) {
                Box b = a.equals("lobby") ? lobby : a.equals("red") ? red : blue;
                c.say("  platform " + a + ": " + (b == null ? "NOT SET" : "x " + f1(b.x0) + ".." + f1(b.x1) + ", z " + f1(b.z0) + ".." + f1(b.z1) + ", floor "
                        + f1(b.top) + ", arrive " + fmt(b.centre())));
            }
            for (String k : OBJECTS) c.say("  " + k + ": " + (objectAt(k) == null ? "NOT SET" : cfg.getProperty("object." + k)) + (placed.containsKey(k) ? " (live)"
                    : placedAt.containsKey(k) ? " (being made)" : "") + (isStone(k) ? " '" + objectName(k) + "'" : " " + vendorFile(k)) + outside(k));
            c.say("  spawn points: red " + spawnRed.size() + ", blue " + spawnBlue.size() + ", ffa " + spawnFfa.size() + "; timings: countdown " + countdownSec
                    + " s, wait " + graceSec + " s, limit " + limitSec + " s; min FFA " + minFfa + ", min per team " + minPerTeam);
        } else c.error("(error) unknown arena command: " + sub + " (!arena for help)");
    }

    /** re-read the file; objects whose spot changed are moved, the platforms / spawns / timings apply at once */
    static void reload(DfChatCommands.Ctx c) {
        Map<String, float[]> before = new HashMap<String, float[]>();
        for (String k : OBJECTS) before.put(k, objectAt(k));
        load();
        int moved = 0;
        if (objectsDone) for (String k : OBJECTS) {
            float[] a = before.get(k), b = objectAt(k);
            boolean same = a == null ? b == null : b != null && a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
            if (!same || (b != null && !placedAt.containsKey(k))) {
                respawn(k, "reload");
                moved++;
            }
        }
        if (c != null) c.say("Arena config re-read: " + (active ? "ON" : "OFF " + configNote) + ", " + moved + " object(s) moved.");
        for (Entry x : players.values()) if (x.pso != null && x.placed && DfGameMode.acked(x.pso)) snapshot(x);   // types / modifiers may have changed
        dirty = true;
    }

    // ------------------------------------------------------------------ rules (DfArenaRules)

    /** kept for older hooks: is anything free for this player right now */
    static boolean freeFor(int m) {
        return active && (DfGameMode.ruleOn(m, "free_reagents") || DfGameMode.ruleOn(m, "free_ammo"));
    }

    public static String report() {
        return "arena: " + (active ? "on" : "off") + " state=" + STATE[state] + " matches=" + matches + " players=" + players.size() + " pushes=" + pushesTotal
                + " moves=" + movesTotal + " preEntry=" + preFixed + "/" + preLate + " sets=" + setsGiven + " objects=" + placed.size() + "/" + placedAt.size()
                + " created=" + created + " removed=" + removed + " maxed=" + maxedChars + " legacy=" + legacyRemoved + " rulesFree=" + DfArenaRules.freeUses + " | " + DfArenaPve.report() + " | " + DfArenaLoadouts.report() + " | " + DfArenaGuard.report() + " | " + DfGameMode.report();
    }
}
