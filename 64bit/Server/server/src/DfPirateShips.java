/*
 * [pirate ships 2026-10-28, Research\Reports64\PIRATE_SHIPS_2026-10-28.md] PIRATE SHIPS (GameLogic node, default package: game
 * classes). Off unless the properties file says enabled=true (-Ddfhost.pirates.file, re-read every 10 s; -Ddfhost.pirates=false
 * switches the whole feature off whatever the file says).
 *
 *   spawn     a random warship (r_Warship_01..04) at a random OPEN-SEA point (sea-level water, deep under the hull and on a ring
 *             around it: far from shores, so far from cities and safe zones) through the boat manager's own spawn (3073 fja to dog,
 *             as a figurine does, no figurine, no owner, all its cannons), named "Pirate Warship";
 *   roam      the server pilots the hull with NO monsters aboard: legs of open water picked by a worker thread, turning at a
 *             limited rate; the pose is fed to the hull's own pilot stream ONE sample per physics step (feg.fYt, exactly what a
 *             player at the helm streams), so clients draw and carry it like a player-sailed ship;
 *   aggressive  players (and their ships) within aggroRadius: the ship brings them abeam and its cannons fire through the game's own
 *             cannon (8452 jqs to the aje), one gun at a time (cannonSalvoGap) with damage x cannonDamageMultiplier;
 *   damage    only CANNONS hurt the pirate hull (bni override drops every other effect on it: spells, arrows, melee);
 *   disabled  hull health <= disabledAtHull (50 %): the ship decelerates to a natural stop (stopDeceleration), stays a normal hull,
 *             every cannon breaks; crewSpawnDelay s later the crew (crew.<ship> = min-max, spread over every deck level of the hull)
 *             and the captain at the helm spawn (dfhost.services.PirateDecks on the AI node); the captain is held at the helm and
 *             INVULNERABLE until the whole crew is dead, then fights as the boss;
 *   timeout   nobody on the deck within boardTimeoutMinutes of the disable: the ship sinks (game sinking), no loot;
 *   destroyed hull to 0 % before the captain died: the game sinks it; a wreck (Debris) floats there with wreck.<ship> min-max
 *             r_Module Ship (no captain loot);
 *   captain   dies -> corpse with the treasure (kls override), LOOTED; cleanupMinutes later the hull is removed;
 *   respawn   respawnMinutes after a ship is gone, up to maxShips;
 *   restart   pirate hulls the boat manager restored from its save (name = shipName, no owner) are removed on start.
 *   boss      [pirate boss 2026-10-31] the captain fights as a boss once his crew is dead: DfPirateBoss (phases, specials, [pb] events).
 * test      [GM test ship 2026-10-31] !pirates test [crew]: a pirate ship (the nearest within 1500 m, else a new one 200-900 m away)
 *             is STOPPED at once without the hull gate (test flag on that ship only: no 50 % hull, no board timeout, no respawn delay),
 *             spawns only the captain (or her full crew with "crew") and the GM is teleported onto her deck next to the captain.
 * GM command !pirates (status | test [crew] | spawn [here] | disable | hull <percent> | killcrew | killcaptain | board | timeout | sink | clear | reload | boss ...).
 */
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfPirateShips {
    private DfPirateShips() { }

    static final boolean MASTER = !"false".equalsIgnoreCase(System.getProperty("dfhost.pirates", "true"));
    static final String FILE = System.getProperty("dfhost.pirates.file", "../pirate_ships.properties");
    static final float SEA = 214.84f;
    static final Random rnd = new Random();

    // ------------------------------------------------------------------ configuration (pirate_ships.properties)

    static final class Cfg {
        boolean enabled = false;
        int maxShips = 4;
        String[] ships = {"r_Warship_01", "r_Warship_02", "r_Warship_03", "r_Warship_04"};
        String shipName = "Pirate Warship";
        float[] area = {-16384f, -16384f, 16384f, 16384f};
        float minDepth = 12f, shoreClearance = 150f;
        float speed = 4f, turnRateDeg = 4f, legMin = 300f, legMax = 1200f;
        float aggroRadius = 250f, broadsideDistance = 110f;
        boolean cannons = true;
        float cannonSalvoGap = 0.35f;
        float cannonRange = 250f, cannonReload = 6f, cannonArcDeg = 40f, cannonSpreadDeg = 1.2f, cannonMuzzleSpeed = 180f;
        float disabledAtHull = 0.5f, stopDeceleration = 0.3f, crewSpawnDelay = 2f, boardTimeoutMinutes = 20f, cannonDamageMultiplier = 0.5f;
        final Map<String, int[]> crewBy = new HashMap<String, int[]>(), wreckBy = new HashMap<String, int[]>();
        String wreckModule = "r_Module Ship";
        Cfg() {
            crewBy.put("r_warship_04", new int[] {20, 25}); crewBy.put("r_warship_01", new int[] {14, 18});
            crewBy.put("r_warship_02", new int[] {12, 16}); crewBy.put("r_warship_03", new int[] {10, 13});
            wreckBy.put("r_warship_04", new int[] {30, 40}); wreckBy.put("r_warship_01", new int[] {22, 30});
            wreckBy.put("r_warship_02", new int[] {20, 27}); wreckBy.put("r_warship_03", new int[] {15, 21});
        }
        int[] crewOf(String res) { int[] r = crewBy.get(res.toLowerCase(Locale.ROOT)); return r != null ? r : new int[] {crewSize, crewSize}; }
        int[] wreckOf(String res) { int[] r = wreckBy.get(res.toLowerCase(Locale.ROOT)); return r != null ? r : new int[] {15, 20}; }
        String[] crew = {"r_Bonecrew Mariner", "r_Bonecrew Mutineer"};
        int crewSize = 6;
        String captain = "r_Shroud Knight";
        float captainHealthMultiplier = 8f;
        String captainName = "Pirate Captain";
        int lootGold = 50000;
        String goldResource = "r_Gold";
        String[] treasureMaps = {"r_Small Treasure Map Item", "r_Treasure Map Item", "r_Large Treasure Map Item"};
        float deedChance = 0.35f;
        String[] deeds = {"r_House Deed_01", "r_House Deed_02", "r_House Deed_03", "r_House Deed_04", "r_House Deed_05"};
        int furnitureRolls = 3;
        float furnitureChance = 0.5f;
        String[] furniture = {"r_Bookshelf Item", "r_Large Bookshelf Item", "r_Bar Counter Item", "r_Large Bar Counter Item", "r_Cupboard Item",
                "r_Oak Cupboard Item", "r_Oak Table and Chairs Item", "r_Small Table and Chairs Item", "r_Carpet_01 Item", "r_Carpet_02 Item",
                "r_Carpet_03 Item", "r_Carpet_04 Item", "r_Tapestry Big_01 Item", "r_Tapestry Big_02 Item", "r_Tapestry Big_03 Item",
                "r_Tapestry Big_04 Item", "r_Mounted Bear Head Item", "r_Mounted Lion Head Item", "r_Mounted Minotaur Head Item",
                "r_Mounted Wolf Head Item", "r_Potted Palm Item", "r_Small Anvil Item", "r_Small Oven Item", "r_Small Workbench Item",
                "r_Small Enchantment Station Item", "r_Player House Safe Item", "r_Fountain Item", "r_Dragon Pillar Item",
                "r_Flame Carrier Statue Item", "r_Solar Sphere Item", "r_Weather Vane Item", "r_Small Golden Spire Item"};
        float respawnMinutes = 30f, cleanupMinutes = 15f, firstSpawnSeconds = 60f;
        float frameHz = 10f;
    }

    static Cfg cfg = new Cfg();
    static long cfgStamp = -1, nextCfg = 0;
    static String cfgNote = "defaults (no file)";

    static void readConfig(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now < nextCfg) return;
        nextCfg = now + 10000;
        File f = new File(FILE);
        long stamp = f.isFile() ? f.lastModified() : 0;
        if (!force && stamp == cfgStamp) return;
        cfgStamp = stamp;
        Cfg c = new Cfg();
        if (stamp != 0) {
            Properties p = new Properties();
            try {
                FileInputStream in = new FileInputStream(f);
                try { p.load(in); } finally { in.close(); }
                c.enabled = bool(p, "enabled", c.enabled);
                c.maxShips = Math.max(0, Math.min(20, (int) num(p, "maxShips", c.maxShips)));
                c.ships = list(p, "ships", c.ships);
                c.shipName = p.getProperty("shipName", c.shipName).trim();
                String[] a = list(p, "area", null);
                if (a != null && a.length == 4) for (int i = 0; i < 4; i++) c.area[i] = Float.parseFloat(a[i]);
                c.minDepth = num(p, "minDepth", c.minDepth); c.shoreClearance = num(p, "shoreClearance", c.shoreClearance);
                c.speed = num(p, "speed", c.speed); c.turnRateDeg = num(p, "turnRateDeg", c.turnRateDeg);
                c.legMin = num(p, "legMin", c.legMin); c.legMax = num(p, "legMax", c.legMax);
                c.aggroRadius = num(p, "aggroRadius", c.aggroRadius); c.broadsideDistance = num(p, "broadsideDistance", c.broadsideDistance);
                c.cannons = bool(p, "cannons", c.cannons);
                c.cannonRange = num(p, "cannonRange", c.cannonRange); c.cannonReload = Math.max(3f, num(p, "cannonReload", c.cannonReload));
                c.cannonArcDeg = num(p, "cannonArcDeg", c.cannonArcDeg); c.cannonSpreadDeg = num(p, "cannonSpreadDeg", c.cannonSpreadDeg);
                c.cannonMuzzleSpeed = num(p, "cannonMuzzleSpeed", c.cannonMuzzleSpeed);
                c.cannonSalvoGap = Math.max(0f, num(p, "cannonSalvoGap", c.cannonSalvoGap));
                c.disabledAtHull = num(p, "disabledAtHull", c.disabledAtHull); c.stopDeceleration = Math.max(0.05f, num(p, "stopDeceleration", c.stopDeceleration));
                c.crewSpawnDelay = num(p, "crewSpawnDelay", c.crewSpawnDelay); c.boardTimeoutMinutes = num(p, "boardTimeoutMinutes", c.boardTimeoutMinutes);
                c.cannonDamageMultiplier = Math.max(0f, num(p, "cannonDamageMultiplier", c.cannonDamageMultiplier));
                c.wreckModule = p.getProperty("wreck.module", c.wreckModule).trim();
                for (String k : p.stringPropertyNames()) {
                    String[] mm = p.getProperty(k).trim().split("-");
                    try {
                        int lo = Integer.parseInt(mm[0].trim()), hi = mm.length > 1 ? Integer.parseInt(mm[1].trim()) : lo;
                        if (k.startsWith("crew.")) c.crewBy.put(k.substring(5).toLowerCase(Locale.ROOT), new int[] {lo, Math.max(lo, hi)});
                        if (k.startsWith("wreck.") && !k.equals("wreck.module")) c.wreckBy.put(k.substring(6).toLowerCase(Locale.ROOT), new int[] {lo, Math.max(lo, hi)});
                    } catch (NumberFormatException e) { }
                }
                c.crew = list(p, "crew", c.crew); c.crewSize = Math.max(0, Math.min(16, (int) num(p, "crewSize", c.crewSize)));
                c.captain = p.getProperty("captain", c.captain).trim();
                c.captainHealthMultiplier = num(p, "captainHealthMultiplier", c.captainHealthMultiplier);
                c.captainName = p.getProperty("captainName", c.captainName).trim();
                c.lootGold = (int) num(p, "loot.gold", c.lootGold); c.goldResource = p.getProperty("loot.goldResource", c.goldResource).trim();
                c.treasureMaps = list(p, "loot.treasureMaps", c.treasureMaps);
                c.deedChance = num(p, "loot.deedChance", c.deedChance); c.deeds = list(p, "loot.deeds", c.deeds);
                c.furnitureRolls = (int) num(p, "loot.furnitureRolls", c.furnitureRolls); c.furnitureChance = num(p, "loot.furnitureChance", c.furnitureChance);
                c.furniture = list(p, "loot.furniture", c.furniture);
                c.respawnMinutes = num(p, "respawnMinutes", c.respawnMinutes); c.cleanupMinutes = num(p, "cleanupMinutes", c.cleanupMinutes);
                c.firstSpawnSeconds = num(p, "firstSpawnSeconds", c.firstSpawnSeconds); c.frameHz = Math.max(2f, num(p, "frameHz", c.frameHz));
                cfgNote = f.getPath();
                DfPirateBoss.readConfig(p);   // [pirate boss 2026-10-31] boss.* keys
            } catch (Throwable e) {
                cfgNote = f.getPath() + " UNREADABLE (" + e + "), defaults";
            }
        } else {
            cfgNote = f.getPath() + " missing, defaults (enabled=false)";
            DfPirateBoss.readConfig(null);
        }
        boolean was = cfg.enabled;
        cfg = c;
        log("config " + cfgNote + ": enabled=" + c.enabled + " maxShips=" + c.maxShips + " ships=" + join(c.ships) + " crew=" + c.crewSize
                + " captain=" + c.captain + " x" + c.captainHealthMultiplier + " speed=" + c.speed + " aggro=" + c.aggroRadius + " cannons=" + c.cannons
                + " range=" + c.cannonRange + " reload=" + c.cannonReload + " gap=" + c.cannonSalvoGap + " damage x" + c.cannonDamageMultiplier
                + " disabled<=" + c.disabledAtHull + " boardTimeout=" + c.boardTimeoutMinutes + "min");
        if (was && !c.enabled) clearAll("feature switched off");
    }

    static boolean bool(Properties p, String k, boolean d) { String v = p.getProperty(k); return v == null ? d : "true".equalsIgnoreCase(v.trim()) || "on".equalsIgnoreCase(v.trim()); }
    static float num(Properties p, String k, float d) { String v = p.getProperty(k); try { return v == null ? d : Float.parseFloat(v.trim()); } catch (NumberFormatException e) { return d; } }
    static String[] list(Properties p, String k, String[] d) {
        String v = p.getProperty(k);
        if (v == null || v.trim().length() == 0) return d;
        String[] a = v.split(",");
        List<String> l = new ArrayList<String>();
        for (String s : a) if (s.trim().length() > 0) l.add(s.trim());
        return l.toArray(new String[l.size()]);
    }

    // ------------------------------------------------------------------ one pirate ship

    static final int SEARCH = 0, WAIT_HULL = 1, SAILING = 2, DISABLED = 3, FIGHT = 4, LOOTED = 5;
    static final String[] STATE = {"search", "launching", "sailing", "disabled", "fight", "looted"};

    static final class Pirate {
        final int id;
        int state = SEARCH;
        String res;
        int resType;
        float x, z, yaw, speed;          // pose (flat sailing frame, y = SEA)
        float wx = Float.NaN, wz;        // waypoint
        boolean legPending = false;
        double t0, stateT, nextSafety, nextFrame, nextCensus, nextDiag, nextGun;
        int stepNo;
        feg hull;
        boolean disabled = false, cannonsBroken = false, boardedEver = false, cannonsTuned = false, scuttled = false;
        float lastHp = 1f;
        int crewSeen = 0, crewAlive = 0, crewRequested = 0, censusZero = 0, captainMissing = 0;
        kls captainSession;
        drx captain;
        boolean captainBuffed = false, captainDead = false;
        String target = "";
        int shots = 0;
        final Map<Object, Double> reload = new IdentityHashMap<Object, Double>();
        float lastVx, lastVz, lastYawRate;
        DfPirateBoss.Boss boss;   // [pirate boss 2026-10-31] the captain's boss behaviour (DfPirateBoss)
        boolean test, testCrew;   // [GM test ship 2026-10-31] !pirates test: stopped without the hull gate; crew only with "crew"
        jis testGm; double testT; // the GM to put on her deck once the captain is aboard (or testT + 20 s)
        double nextParts; float[][] parts;   // [on-ship mobs 2026-11-01] keep-out boxes of her parts (helm, masts, cannons) for the crew
        Pirate(int id) { this.id = id; }
        float[] box() { return dfhost.services.DeployProbe.hullBox(res); }
    }

    static final List<Pirate> pirates = new ArrayList<Pirate>();
    static int nextId = 1;
    static double nextSpawnAt = -1, lastTick = -1;
    static boolean registered = false, swept = false;
    static int spawned, killedCaptains, removed, refusedSpots, cvqs, totalShots, frames;
    static final Map<kls, Pirate> captainSessions = new IdentityHashMap<kls, Pirate>();

    // ------------------------------------------------------------------ registration / tick (ChatCommandRelay, GameLogic game thread)

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("pirates", "[status | test [crew] | spawn [here] | disable | hull <percent> | killcrew | killcaptain | board | timeout | sink | clear | reload | boss ...]",
                "pirate ships: status and GM test controls", new String[] {
                    "Pirate warships roam the open sea with a crew of monsters and a captain at the helm (pirate_ships.properties).",
                    "!pirates = status; spawn = one more ship on open water near you (here = at your position); clear = remove all;",
                    "test [crew] = a STOPPED pirate ship (no hull gate) with her captain (crew = her full crew too); you are put on her deck;",
                    "disable / hull <percent> / killcrew / killcaptain / board / timeout / sink = test shortcuts on the nearest pirate ship; reload = re-read the file."},
                DfChatCommands.GM, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception { command(c); }
                });
        readConfig(true);
    }

    static double now() {
        dog m = mgr();
        try { return m == null ? System.currentTimeMillis() / 1000.0 : m.getMessageDelegator().yx().TotalTime; } catch (Throwable e) { return System.currentTimeMillis() / 1000.0; }
    }

    static boolean broken = false;

    public static void tick() {
        if (!MASTER || broken) return;
        try {
            readConfig(false);
            dog m = mgr();
            if (m == null) return;
            double t = now();
            float dt = lastTick < 0 ? 0f : (float) Math.max(0, Math.min(0.25, t - lastTick));
            lastTick = t;
            if (!swept && t > 20) { swept = true; sweepOrphans(m, "start"); }
            if (!cfg.enabled) return;
            if (nextSpawnAt < 0) nextSpawnAt = t + cfg.firstSpawnSeconds;
            int live = pirates.size();
            if (live < cfg.maxShips && t >= nextSpawnAt && !searching()) {
                Pirate p = new Pirate(nextId++);
                p.res = cfg.ships[rnd.nextInt(cfg.ships.length)];
                p.t0 = t; p.stateT = t;
                pirates.add(p);
                findSpawn(p, null);
                nextSpawnAt = t + 20;   // the next empty slot is filled 20 s later at the earliest (respawn timers push it further)
            }
            for (Pirate p : new ArrayList<Pirate>(pirates)) {
                try { step(m, p, t, dt); } catch (Throwable e) { log("ship " + p.id + " step failed: " + e); e.printStackTrace(); }
            }
        } catch (Throwable e) {
            broken = true;
            log("STOPPED after " + e);
            e.printStackTrace();
        }
    }

    static boolean searching() { for (Pirate p : pirates) if (p.state == SEARCH) return true; return false; }

    static void setState(Pirate p, int s, double t, String why) {
        log("ship " + p.id + " (" + p.res + ") " + STATE[p.state] + " -> " + STATE[s] + ": " + why + " at " + f(p.x) + "," + f(p.z));
        p.state = s; p.stateT = t;
    }

    static void step(dog m, Pirate p, double t, float dt) {
        switch (p.state) {
            case SEARCH:
                if (Float.isNaN(p.wx)) return;   // worker still searching
                if (p.wx == Float.NEGATIVE_INFINITY) { pirates.remove(p); log("ship " + p.id + ": no open sea found, retry later"); testTell(p, "no open sea found 200-900 m from you - move nearer the open sea."); if (!p.test) nextSpawnAt = t + 60; return; }
                p.x = p.wx; p.z = p.wz; p.yaw = (float) (rnd.nextFloat() * Math.PI * 2); p.wx = Float.NaN;
                launch(m, p);
                setState(p, WAIT_HULL, t, "fja sent");
                return;
            case WAIT_HULL:
                if (p.hull == null) p.hull = findHull(m, p);
                if (p.hull != null && p.hull.bu() != null && p.hull.bu().isReadyToRun()) { hullsOfPirates.put(p.hull, p); setState(p, SAILING, t, "hull " + p.hull.getGUID() + ", no crew aboard while she sails"); return; }
                if (t - p.stateT > 60) { pirates.remove(p); log("ship " + p.id + ": hull never appeared, dropped"); testTell(p, "the hull never appeared."); if (!p.test) nextSpawnAt = t + 60; }
                return;
            default:
                break;
        }
        if (p.hull == null || !alive(m, p.hull)) {   // sunk (destroyed, scuttled) or removed by someone else
            log("ship " + p.id + ": hull gone in state " + STATE[p.state] + " (last hull " + (int) (p.lastHp * 100) + "%" + (p.scuttled ? ", scuttled" : "") + ")");
            if (!p.scuttled && !p.captainDead && p.lastHp <= 0.02f) wreck(m, p);
            finish(p, t, false);
            return;
        }
        keepFresh(p.hull, t);
        float hp = hullFraction(p.hull);
        if (hp >= 0f) p.lastHp = hp;
        if (p.test && p.state == SAILING) testStop(p, t);   // [GM test ship] the hull gate is skipped for this ship only
        if (p.state == SAILING && !p.cannonsTuned) tuneCannons(p);
        // hull below the threshold: DISABLED - natural stop, cannons broken, crew + captain aboard
        if (p.state == SAILING && hp >= 0f && hp <= cfg.disabledAtHull) disable(p, t, hp);
        if (p.state >= DISABLED && p.state <= FIGHT) {
            if (p.crewRequested == 0 && t - p.stateT >= cfg.crewSpawnDelay) requestCrew(m, p);
            if (t >= p.nextCensus) { p.nextCensus = t + 1.0; census(p, t); }
            if (!p.boardedEver && boarded(p)) { p.boardedEver = true; log("ship " + p.id + ": boarded - the sinking clock stops"); }
            if (!p.boardedEver && p.state == DISABLED && t - p.stateT > cfg.boardTimeoutMinutes * 60.0) scuttle(p, t, "nobody boarded within " + (int) cfg.boardTimeoutMinutes + " min");
            if (p.state == DISABLED) keepCaptainAlive(p);
            DfPirateBoss.tick(p, t);   // [pirate boss 2026-10-31] phases, specials, drowned crewmen, [pb] events
        }
        sail(m, p, t, dt);
        if (p.state == SAILING && cfg.cannons) cannons(m, p, t);
        if (t >= p.nextFrame) { p.nextFrame = t + 1.0 / cfg.frameHz; frame(p); }
        if (p.state == LOOTED && t - p.stateT > cfg.cleanupMinutes * 60.0) finish(p, t, true);
        if (p.test) testTick(p, t);
    }

    // ------------------------------------------------------------------ [GM test ship 2026-10-31] !pirates test

    /** the test ship stops where she is: no hull gate, no board timeout, cannons broken, captain (+ crew with "crew") in crewSpawnDelay s */
    static void testStop(Pirate p, double t) {
        p.disabled = true; p.boardedEver = true; p.speed = 0f; p.testT = t;
        setState(p, DISABLED, t, "GM test ship: stopped without the hull gate, cannons broken, " + (p.testCrew ? "crew + " : "no crew, ") + "captain in " + cfg.crewSpawnDelay + " s");
        breakCannons(p);
    }

    static void testTell(Pirate p, String text) {
        if (p.test && p.testGm != null) { try { DfChatCommands.say(p.testGm, "pirates test: " + text, true); } catch (Throwable e) { } p.testGm = null; }
    }

    /** puts the waiting GM on the deck once the captain is aboard (5 m from him), or at the helm spot 20 s after the stop */
    static void testTick(Pirate p, double t) {
        if (p.testGm == null || p.state < DISABLED || p.state == LOOTED) return;
        boolean cap = p.captain != null && p.captain.bu() != null && p.captain.bu().getPosition() != null;
        if (!cap && t - p.testT < 20) return;
        jis gm = p.testGm;
        p.testGm = null;
        beo b = DfChatCommands.body(gm);
        if (b == null) { log("ship " + p.id + ": test GM gone before the teleport"); return; }
        float[] w;
        if (cap) {
            SFVector3 cp = p.captain.bu().getPosition();
            float[] l = dfhost.services.PirateDecks.toLocal(p.x, p.z, p.yaw, cp.x, cp.z);
            float[] box = p.box();
            float lz = l[1] + 5f;
            if (box != null && lz > box[3] - 3f) lz = l[1] - 5f;
            float[] xz = dfhost.services.PirateDecks.toWorld(p.x, p.z, p.yaw, l[0], lz);
            w = new float[] {xz[0], cp.y + 0.3f, xz[1]};
        } else {
            SFVector3 h = null;
            try { h = p.hull.aNL(); } catch (Throwable e) { }
            if (h == null) h = new SFVector3(0f, 6f, ((p.box() == null ? -30f : p.box()[2]) * 0.8f));
            float[] xz = dfhost.services.PirateDecks.toWorld(p.x, p.z, p.yaw, h.x, h.z + 3f);
            w = new float[] {xz[0], SEA + h.y + 1f, xz[1]};
        }
        String err = teleport(b, w);
        DfChatCommands.say(gm, err != null ? "pirates test: teleport failed (" + err + ")." : "pirates test: ship " + p.id + " - you are on her deck "
                + (cap ? "next to the captain" : "at the helm (no captain seen yet)") + String.format(Locale.ROOT, " [%.1f, %.1f, %.1f].", w[0], w[1], w[2])
                + " She is stopped; the fight " + (p.state == FIGHT ? "is on" : "starts when her crew is dead") + ". !pirates boss cast reaper|bomb, !pirates boss knockback <x>.", err != null);
        log("ship " + p.id + ": test GM " + gm.kQ() + " teleported " + (cap ? "next to the captain" : "to the helm") + " " + f(w[0]) + "," + f(w[1]) + "," + f(w[2]) + (err == null ? "" : " FAILED " + err));
    }

    /** the game's own teleport (11052 bts, LimboStates.TELEPORTING to the player's session), as DfPortal / DfRecall do */
    static String teleport(beo player, float[] w) {
        try {
            arw session = player.yg();
            if (session == null) return "no session";
            bts m = (bts) player.getMessageDelegator().a(11052, player.getGUID(), session.getGUID());
            m.a(spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates.TELEPORTING);
            m.Position = new SFVector3(w[0], w[1], w[2]);
            ((esw) session).receiveMessage(m);
            return null;
        } catch (Throwable e) { return String.valueOf(e); }
    }

    static void testCommand(DfChatCommands.Ctx c) {
        if (DfChatCommands.tierOf(c.level) < DfChatCommands.GM) { DfChatCommands.say(c.pso, "pirates test: needs GM.", true); return; }   // the command itself is GM-only too
        if (!cfg.enabled) { DfChatCommands.say(c.pso, "pirates: the feature is off (enabled=false in " + FILE + ").", true); return; }
        boolean crew = c.args.length > 1 && c.args[1].equalsIgnoreCase("crew");
        beo b = DfChatCommands.body(c.pso);
        SFVector3 q = b == null || b.bu() == null ? null : b.bu().getPosition();
        if (q == null) { DfChatCommands.say(c.pso, "pirates: no position.", true); return; }
        Pirate use = null;
        double bd = 1500;
        for (Pirate p : pirates) {
            if (p.state == LOOTED || p.scuttled || p.captainDead) continue;
            if (p.test) { use = p; break; }   // the running test ship (also while she is still launching)
            double d = Math.hypot(q.x - p.x, q.z - p.z);
            if (p.state >= SAILING && d < bd) { bd = d; use = p; }
        }
        double t = now();
        if (use == null) {
            use = new Pirate(nextId++);
            use.res = cfg.ships[rnd.nextInt(cfg.ships.length)];
            use.t0 = use.stateT = t;
            use.test = true; use.testCrew = crew;
            pirates.add(use);
            findSpawn(use, new float[] {q.x, q.z});
            DfChatCommands.say(c.pso, "pirates test: ship " + use.id + " (" + use.res + ") is being launched 200-900 m from you, stopped, " + (crew ? "with her crew" : "captain only")
                    + "; you are put on her deck in about 10-20 s.", false);
        } else {
            if (use.state <= SAILING) use.testCrew = crew;   // crew not requested yet
            use.test = true;
            if (use.state >= DISABLED) use.testT = t;
            DfChatCommands.say(c.pso, "pirates test: ship " + use.id + " (" + STATE[use.state] + ", " + (int) Math.hypot(q.x - use.x, q.z - use.z) + " m away) is the test ship"
                    + (use.state <= SAILING ? ", stopping now" : "") + "; you are put on her deck shortly.", false);
        }
        use.testGm = c.pso;
        log("ship " + use.id + ": GM test by " + c.pso.kQ() + " (crew=" + use.testCrew + ", state " + STATE[use.state] + ")");
    }

    static void disable(Pirate p, double t, float hp) {
        if (p.disabled) return;
        p.disabled = true;
        setState(p, DISABLED, t, "hull at " + (int) (hp * 100) + "% (<= " + (int) (cfg.disabledAtHull * 100) + "%): coming to a stop, cannons broken, crew + captain spawn in " + cfg.crewSpawnDelay + " s");
        breakCannons(p);
        tell(p, 400f, "The pirate warship is crippled! Her guns are wrecked and she drifts to a stop - her crew swarms the decks.");
    }

    /** sinks the hull through the game's own destruction (hull health below its minimum); no loot */
    static void scuttle(Pirate p, double t, String why) {
        if (p.scuttled) return;
        p.scuttled = true;
        log("ship " + p.id + " SINKS: " + why + " (no loot)");
        tell(p, 400f, "The pirate warship takes on water and sinks - her treasure is lost.");
        sendGone(p);   // the crew goes down with her
        try { p.hull.aup().jt(352).cL(-1f); } catch (Throwable e) { log("scuttle failed: " + e); }
        p.stateT = t;
        p.state = LOOTED;            // no captain loot; if the game does not sink her, the cleanup removes the hull
        p.captainDead = true;
    }

    /** destroyed: a floating wreck (the game's own ship Debris lootbox) with ship modules where she sank */
    static void wreck(dog m, Pirate p) {
        try {
            int[] r = cfg.wreckOf(p.res);
            int n = r[0] + rnd.nextInt(r[1] - r[0] + 1);
            int type = hsj.bvJ().getType(cfg.wreckModule);
            java.lang.reflect.Method mk = dog.class.getDeclaredMethod("a", exv.class);
            mk.setAccessible(true);
            duc d = (duc) mk.invoke(null, m.getMessageDelegator());
            d.oP(p.resType);
            d.bu().setPosition(new SFVector3(p.x, SEA, p.z));
            d.bu().setRotation(new jei(0f, (float) Math.sin(p.yaw / 2f), 0f, (float) Math.cos(p.yaw / 2f)));
            ft f = new ft(); f.ResourceType = type; f.jW = n; f.jX = false;
            d.b(new ft[] {f});
            m.getMessageDelegator().a(d);
            log("ship " + p.id + " DESTROYED: wreck at " + f(p.x) + "," + f(p.z) + " with " + n + " x " + cfg.wreckModule);
            tell(p, 500f, "The pirate warship is destroyed! Her wreck floats where she went down.");
        } catch (Throwable e) {
            log("wreck failed: " + e);
        }
    }

    /** the captain takes no damage while any of his crew lives (health back to full every tick) */
    static void keepCaptainAlive(Pirate p) {
        if (p.captain == null) return;
        try {
            efr h = p.captain.aup().jt(352);
            if (h instanceof cbw) { float mx = ((cbw) h).abn(); if (h.OX() < mx) h.cL(mx); }
        } catch (Throwable e) { }
    }

    /** every pirate cannon gets its own copy of the cannon info with the damage x cannonDamageMultiplier (player cannons keep theirs) */
    static void tuneCannons(Pirate p) {
        List<Object> guns = cannonsOf(p.hull);
        if (guns.isEmpty()) return;
        int n = 0;
        for (Object o : guns) {
            try {
                java.lang.reflect.Field q = guh.class.getDeclaredField("hGq"); q.setAccessible(true);
                Object info = q.get(o);
                if (info == null) return;   // not set up yet: next tick
                cvt c = new cvt();
                for (Class<?> k = cvt.class; k != null && k != Object.class; k = k.getSuperclass())
                    for (java.lang.reflect.Field fl : k.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(fl.getModifiers())) continue;
                        fl.setAccessible(true); fl.set(c, fl.get(info));
                    }
                c.ed(((cvt) info).akh() * cfg.cannonDamageMultiplier);
                q.set(o, c);
                n++;
            } catch (Throwable e) { log("cannon tuning failed: " + e); return; }
        }
        p.cannonsTuned = true;
        log("ship " + p.id + ": " + n + " cannons, damage x" + cfg.cannonDamageMultiplier);
    }

    // ------------------------------------------------------------------ bni override: only cannons damage a pirate hull

    static final Map<Object, Pirate> hullsOfPirates = new IdentityHashMap<Object, Pirate>();
    static int droppedEffects = 0;

    /** bni.receiveMessage: the effect records of a 5377 knr on a pirate hull are kept only when their source is a cannon */
    public static boolean filterHullEffects(Object hull, Object message) {
        try {
            if (!(message instanceof knr) || hullsOfPirates.get(hull) == null) return false;
            knr k = (knr) message;
            if (k.kCX == null) return false;
            List<igd> keep = new ArrayList<igd>();
            for (igd e : k.kCX) if (e != null && isCannon(e.bDD())) keep.add(e);
            if (keep.size() == k.kCX.length) return false;
            droppedEffects += k.kCX.length - keep.size();
            if (keep.isEmpty()) return true;   // consumed: nothing for the hull
            k.kCX = keep.toArray(new igd[keep.size()]);
            return false;
        } catch (Throwable e) {
            return false;
        }
    }

    static boolean isCannon(int type) {
        try { return type > 0 && (hsj.bvJ().isDescendant(type, lft.lcW) || type == lft.lel); } catch (Throwable e) { return false; }
    }

    static void finish(Pirate p, double t, boolean removeHull) {
        DfPirateBoss.end(p, p.scuttled || (!removeHull && !p.captainDead) ? "sunk" : "removed");
        if (removeHull && p.hull != null) { removeHull(p.hull); removed++; }
        sendGone(p);
        if (p.hull != null) hullsOfPirates.remove(p.hull);
        if (p.captainSession != null) captainSessions.remove(p.captainSession);
        pirates.remove(p);
        if (!p.test) nextSpawnAt = Math.max(nextSpawnAt, t + cfg.respawnMinutes * 60.0);   // a GM test ship does not delay the normal respawn
        log("ship " + p.id + " finished (" + (removeHull ? "cleanup" : "lost") + "); next pirate ship in " + (int) cfg.respawnMinutes + " min or later");
    }

    // ------------------------------------------------------------------ open sea (worker thread)

    static final LinkedList<Runnable> jobs = new LinkedList<Runnable>();
    static Thread worker;

    static void submit(Runnable r) {
        synchronized (jobs) {
            jobs.add(r);
            if (worker == null) {
                worker = new Thread(new Runnable() {
                    public void run() {
                        while (true) {
                            Runnable j;
                            synchronized (jobs) {
                                while (jobs.isEmpty()) { try { jobs.wait(); } catch (InterruptedException e) { return; } }
                                j = jobs.removeFirst();
                            }
                            try { j.run(); } catch (Throwable e) { log("worker: " + e); }
                        }
                    }
                }, "dfhost-pirates");
                worker.setDaemon(true);
                worker.setPriority(Thread.MIN_PRIORITY);
                worker.start();
            }
            jobs.notifyAll();
        }
    }

    /** open sea at (x, z): sea-level water at least minDepth deep */
    static boolean sea(float x, float z, float depth) {
        float w = dfhost.services.FallProbe.liquidTop(x, z);
        if (Float.isNaN(w) || Math.abs(w - SEA) > 1f) return false;
        float g = dfhost.services.FallProbe.terrainTop(x, z);
        return Float.isNaN(g) || g < w - depth;
    }

    /** open sea with shore clearance: the point and a ring of 8 (and 4 at half radius) around it */
    static boolean openSea(float x, float z) {
        if (!sea(x, z, cfg.minDepth)) return false;
        float r = cfg.shoreClearance;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            if (!sea(x + (float) (r * Math.sin(a)), z + (float) (r * Math.cos(a)), cfg.minDepth * 0.5f)) return false;
            if (i % 2 == 0 && !sea(x + (float) (r * 0.5 * Math.sin(a)), z + (float) (r * 0.5 * Math.cos(a)), cfg.minDepth)) return false;
        }
        return true;
    }

    /** the straight leg (x0, z0) -> (x1, z1) is open sea every 25 m, also at the hull's sides + 20 m */
    static boolean legClear(float x0, float z0, float x1, float z1, float halfBeam) {
        float dx = x1 - x0, dz = z1 - z0, len = (float) Math.hypot(dx, dz);
        if (len < 1) return true;
        float ux = dx / len, uz = dz / len, side = halfBeam + 20f;
        for (float s = 0; s <= len; s += 25f) {
            float px = x0 + ux * s, pz = z0 + uz * s;
            if (!sea(px, pz, cfg.minDepth)) return false;
            if (!sea(px + uz * side, pz - ux * side, cfg.minDepth * 0.6f) || !sea(px - uz * side, pz + ux * side, cfg.minDepth * 0.6f)) return false;
        }
        return openSea(x1, z1);
    }

    /** worker: a spawn point (near = around a GM, radius 200..900 m; else anywhere in the area); result in p.wx/wz (-inf = none) */
    static void findSpawn(final Pirate p, final float[] near) {
        submit(new Runnable() {
            public void run() {
                Cfg c = cfg;
                for (int i = 0; i < (near != null ? 300 : 4000); i++) {
                    float x, z;
                    if (near != null && near.length == 3) { x = near[0]; z = near[2]; }
                    else if (near != null) {
                        double a = rnd.nextDouble() * Math.PI * 2, r = 200 + rnd.nextDouble() * 700;
                        x = near[0] + (float) (r * Math.sin(a)); z = near[1] + (float) (r * Math.cos(a));
                    } else {
                        x = c.area[0] + rnd.nextFloat() * (c.area[2] - c.area[0]); z = c.area[1] + rnd.nextFloat() * (c.area[3] - c.area[1]);
                    }
                    boolean ok = near != null && near.length == 3 ? sea(x, z, 9f) : openSea(x, z);
                    if (ok) { p.wz = z; p.wx = x; log("ship " + p.id + ": open sea at " + f(x) + "," + f(z) + " after " + (i + 1) + " tries"); return; }
                    if (near != null && near.length == 3) break;
                }
                refusedSpots++;
                p.wx = Float.NEGATIVE_INFINITY;
            }
        });
    }

    /** worker: the next leg from the current pose; preferring ahead (+-100 deg), shorter legs after failures */
    static void findLeg(final Pirate p) {
        if (p.legPending) return;
        p.legPending = true;
        final float sx = p.x, sz = p.z, syaw = p.yaw;
        final float half = p.box() == null ? 9f : Math.max(-p.box()[0], p.box()[1]);
        submit(new Runnable() {
            public void run() {
                Cfg c = cfg;
                for (int i = 0; i < 60; i++) {
                    float len = c.legMin + rnd.nextFloat() * (c.legMax - c.legMin);
                    if (i > 30) len *= 0.4f;
                    double a = syaw + (i < 40 ? (rnd.nextDouble() - 0.5) * Math.toRadians(200) : rnd.nextDouble() * Math.PI * 2);
                    float x = sx + (float) (len * Math.sin(a)), z = sz + (float) (len * Math.cos(a));
                    if (x < c.area[0] || x > c.area[2] || z < c.area[1] || z > c.area[3]) continue;
                    if (legClear(sx, sz, x, z, half)) { p.wz = z; p.wx = x; p.legPending = false; return; }
                }
                p.wx = Float.NaN; p.legPending = false;   // no leg: stay (drift) and try again
            }
        });
    }

    // ------------------------------------------------------------------ hull: spawn, find, pilot, remove

    static dog mgr() {
        try { Object m = jej.gcl == null ? null : jej.gcl.br(bvd.cWt); return m instanceof dog ? (dog) m : null; } catch (Throwable e) { return null; }
    }

    static Object field(Object o, Class<?> c, String n) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(n); f.setAccessible(true); return f.get(o);
    }

    static void launch(dog m, Pirate p) {
        p.resType = hsj.bvJ().getType(p.res);
        fja fja2 = (fja) m.getMessageDelegator().a(3073, m.getGUID(), m.getGUID());
        fja2.ResourceType = p.resType;
        fja2.geU = 50;                       // every cannon point gets its cannon (dog clamps to the hull's gun points)
        fja2.Position = new SFVector3(p.x, SEA, p.z);
        fja2.Rotation = new jei(0f, (float) Math.sin(p.yaw / 2f), 0f, (float) Math.cos(p.yaw / 2f));
        fja2.Lf = cfg.shipName;
        fja2.Ld = 0f;
        fja2.vK = null;                      // no owner
        m.receiveMessage(fja2);
        spawned++;
        log("ship " + p.id + ": launching " + p.res + " (type " + p.resType + ") at " + f(p.x) + "," + f(p.z) + " yaw " + (int) Math.toDegrees(p.yaw));
    }

    static Map<SFGUID, feg> hulls(dog m) {
        try { return (Map<SFGUID, feg>) field(m, dog.class, "exz"); } catch (Throwable e) { return new HashMap<SFGUID, feg>(); }
    }

    static String name(feg b) {
        try { Object e = b.aup().js(1360); return e == null ? "" : e.toString(); } catch (Throwable e) { return ""; }
    }

    static boolean tracked(feg b) { for (Pirate p : pirates) if (p.hull == b) return true; return false; }

    static feg findHull(dog m, Pirate p) {
        for (feg b : new ArrayList<feg>(hulls(m).values())) {
            if (b == null || b.bu() == null || tracked(b) || b.br() != p.resType) continue;
            SFVector3 q = b.bu().getPosition();
            if (q != null && Math.hypot(q.x - p.x, q.z - p.z) < 40) return b;
        }
        return null;
    }

    static boolean alive(dog m, feg b) {
        if (!hulls(m).containsValue(b)) return false;
        try {
            if (((List) field(m, dog.class, "exG")).contains(b) || ((List) field(m, dog.class, "exI")).contains(b)) return false;   // sinking
            if (((List) field(m, dog.class, "exJ")).contains(b)) return false;
        } catch (Throwable e) { }
        return b.bu() != null;
    }

    /** decay timer of an unused vessel (mp.vH: last use) kept fresh, so a roaming pirate hull never starts to rot */
    static void keepFresh(feg b, double t) {
        try { java.lang.reflect.Field f = mp.class.getDeclaredField("vH"); f.setAccessible(true); f.setDouble(b, t); } catch (Throwable e) { }
    }

    static float hullFraction(feg b) {
        try {
            efr a = b.aup().jt(352);
            float max = b.aup().ps(352);
            return a == null || max <= 0 ? -1f : a.OX() / max;
        } catch (Throwable e) { return -1f; }
    }

    static void sail(dog m, Pirate p, double t, float dt) {
        float target = 0f;
        float want = p.yaw;
        p.target = "";
        if (p.state == SAILING) {
            target = cfg.speed;
            // engage: the nearest player / player ship within the aggression radius is brought abeam
            float[] tg = nearestTarget(m, p, cfg.aggroRadius);
            if (tg != null) {
                float dx = tg[0] - p.x, dz = tg[2] - p.z, d = (float) Math.hypot(dx, dz);
                float bearing = (float) Math.atan2(dx, dz);
                if (d > cfg.broadsideDistance * 1.4f) want = bearing;
                else {
                    float a1 = wrap(bearing + (float) Math.PI / 2), a2 = wrap(bearing - (float) Math.PI / 2);
                    want = Math.abs(wrap(a1 - p.yaw)) < Math.abs(wrap(a2 - p.yaw)) ? a1 : a2;
                }
                p.target = (tg[3] > 0 ? "ship" : "player") + " at " + (int) d + " m";
                p.wx = Float.NaN;   // a new roaming leg after the fight
            } else {
                if (Float.isNaN(p.wx)) { findLeg(p); target *= 0.3f; }
                else {
                    float dx = p.wx - p.x, dz = p.wz - p.z;
                    if (Math.hypot(dx, dz) < 40) { p.wx = Float.NaN; findLeg(p); }
                    else want = (float) Math.atan2(dx, dz);
                }
            }
            // look-ahead: never into shallow water / land (also while engaging)
            if (t >= p.nextSafety) {
                p.nextSafety = t + 2.0;
                float ax = p.x + (float) Math.sin(p.yaw) * 90f, az = p.z + (float) Math.cos(p.yaw) * 90f;
                if (!sea(ax, az, cfg.minDepth * 0.6f)) {
                    p.wx = Float.NaN; findLeg(p);
                    target = 0.5f;
                    p.lastYawRate = (float) Math.toRadians(cfg.turnRateDeg);
                    want = p.yaw + 1.5f;   // turn away
                    log("ship " + p.id + ": shallows ahead at " + f(ax) + "," + f(az) + ", turning");
                }
            }
        }
        // [smooth hull 2026-10-29] the pose is integrated per PHYSICS STEP (0.04 s, dgt) and fed to the hull's pilot stream for exactly
        // that step, 2 steps ahead of the GameLogic clock - like a pilot's client streams its ship. Integrating per GameLogic tick and
        // keying the sample by the tick's step gave uneven steps (0.09 / 0.18 m alternating at 4 m/s): the hull skipped under the riders.
        if (p.hull.iG() != null) { followPilot(p); return; }
        int now = dgt.ab(m.getMessageDelegator().yx().TotalTime);
        if (p.stepNo == 0 || p.stepNo < now - 25 || p.stepNo > now + 10) p.stepNo = now;   // first sample / after a stall: restart at the clock
        int until = now + 2;
        while (p.stepNo < until) {
            p.stepNo++;
            integrate(p, 0.04f, target, want);
            pilot(p, p.stepNo);
        }
    }

    static void integrate(Pirate p, float dt, float target, float want) {
        // speed ramps (0.5 m/s^2 under sail, stopDeceleration when disabled: a natural stop), turn rate limited (slower while slow)
        float acc = (p.state == SAILING ? 0.5f : cfg.stopDeceleration) * dt;
        p.speed += Math.max(-acc, Math.min(acc, target - p.speed));
        float maxTurn = (float) Math.toRadians(cfg.turnRateDeg) * dt * Math.max(0.3f, Math.min(1f, p.speed / Math.max(0.1f, cfg.speed)));
        float dy = Math.max(-maxTurn, Math.min(maxTurn, wrap(want - p.yaw)));
        p.yaw = wrap(p.yaw + dy);
        float vx = (float) Math.sin(p.yaw) * p.speed, vz = (float) Math.cos(p.yaw) * p.speed;
        p.x += vx * dt; p.z += vz * dt;
        p.lastVx = vx; p.lastVz = vz; p.lastYawRate = dy / dt;
    }

    static float wrap(float a) { while (a > Math.PI) a -= 2 * Math.PI; while (a < -Math.PI) a += 2 * Math.PI; return a; }

    /** a player took the helm: he sails her (prize ship); the pose follows his */
    static void followPilot(Pirate p) {
        feg b = p.hull;
        SFVector3 q = b.bu().getPosition();
        if (q != null) { p.x = q.x; p.z = q.z; jei r = b.bu().getRotation(); if (r != null) p.yaw = (float) Math.atan2(2 * (r.x * r.z + r.jxk * r.y), 1 - 2 * (r.x * r.x + r.y * r.y)); }
        p.speed = 0f; p.stepNo = 0;
    }

    /** the pose of physics step stepNo as the pilot's stream of the hull (feg.fYt, a gmq keyed by physics step): the game's doTick applies it */
    static void pilot(Pirate p, int stepNo) {
        feg b = p.hull;
        try {
            gmq g = (gmq) field(b, feg.class, "fYt");
            if ((Boolean) field(g, gmq.class, "hsZ")) g.start();   // stopped by a pilot who left the helm
            jei r = new jei(0f, (float) Math.sin(p.yaw / 2f), 0f, (float) Math.cos(p.yaw / 2f));
            g.l(new mq(stepNo, new SFVector3(p.x, SEA, p.z), r, false));
        } catch (Throwable e) {
            log("ship " + p.id + ": pilot failed: " + e);
        }
    }

    /** removal without the figurine-less debris blast of dog.arH (players looting on deck are not hurt): effect, parts, object */
    static void removeHull(feg b) {
        try {
            dog m = mgr();
            SFVector3 pos = b.bu().getPosition();
            try { b.b(b.Tc().buT(), new SFVector3(pos.x, pos.y + 1f, pos.z), b.bu().getRotation()); } catch (Throwable e) { }
            b.aNH();
            b.aNI();
            hulls(m).remove(b.getGUID());
            m.getMessageDelegator().bv(b.getGUID());
            dct d = (dct) m.getMessageDelegator().a(6159, m.getGUID(), bvd.cXA);
            d.eoz = false;
            d.ResourceType = b.br();
            m.getMessageDelegator().w(d);
            log("hull " + b.getGUID() + " (" + b.getResourceName() + ") removed at " + f(pos.x) + "," + f(pos.z));
        } catch (Throwable e) {
            log("hull removal failed: " + e);
        }
    }

    /** pirate hulls nobody tracks (the boat manager restored them from its save after a restart): removed */
    static void sweepOrphans(dog m, String why) {
        int n = 0;
        for (feg b : new ArrayList<feg>(hulls(m).values())) {
            if (b == null || b.bu() == null || tracked(b)) continue;
            if (!name(b).equals(cfg.shipName)) continue;
            Object owner = null;
            try { owner = b.jG(); } catch (Throwable e) { }
            if (owner != null) continue;
            removeHull(b);
            n++;
        }
        if (n > 0) log("orphan sweep (" + why + "): " + n + " pirate hull(s) from an earlier run removed");
    }

    static void clearAll(String why) {
        double t = now();
        for (Pirate p : new ArrayList<Pirate>(pirates)) { killSessions(p, true); finish(p, t, true); }
        log("all pirate ships cleared: " + why);
    }

    // ------------------------------------------------------------------ AI node: deck frames, crew requests

    static int aiNode() { return Integer.getInteger("dfhost.gmSpawnNode", 400).intValue(); }

    static void frame(Pirate p) {
        int st = p.state == FIGHT ? dfhost.services.PirateDecks.FIGHT : p.state == LOOTED ? dfhost.services.PirateDecks.LOOTED : dfhost.services.PirateDecks.SAILING;   // SAILING = the captain is held at the helm
        SFVector3 h = null;
        try { h = p.hull.aNL(); } catch (Throwable e) { }
        if (h == null) h = new SFVector3(0f, 6f, ((p.box() == null ? -30f : p.box()[2]) * 0.8f));
        int cap = hsj.bvJ().getType(cfg.captain);
        boolean moving = p.speed > 0.01f;
        // [on-ship mobs 2026-11-01] the hull pose for the line-of-sight tests on this node (spells, melee reach, the boss's specials) and
        // the parts' keep-out boxes (every 5 s) for the crew's deck walking on the AI node
        dfhost.services.PirateDecks.hullPose(p.id, p.res, p.x, SEA, p.z, p.yaw);
        double tn = now();
        if (tn >= p.nextParts) { p.nextParts = tn + 5.0; float[][] k = dfhost.services.PirateDecks.partBoxes(p.id, p.res, p.x, SEA, p.z, p.yaw); if (k != null) p.parts = k; }
        send(dfhost.services.PirateDecks.encode(p.id, st, p.resType, cap, p.x, SEA, p.z, p.yaw, moving ? p.lastVx : 0f, moving ? p.lastVz : 0f, moving ? p.lastYawRate : 0f, h.x, h.y, h.z,
                p.boss == null ? 0L : p.boss.duelGuid, p.boss == null ? 0 : p.boss.phase, p.parts));
    }

    /** a player standing on the deck (any level) */
    static boolean boarded(Pirate p) {
        for (beo b : DfSkillExt.onlineBodies()) {
            try { if (onDeck(p, b.bu().getPosition(), 0.5f)) return true; } catch (Throwable e) { }
        }
        return false;
    }

    static void sendGone(Pirate p) {
        dfhost.services.PirateDecks.hullGone(p.id);
        send(dfhost.services.PirateDecks.encode(p.id, dfhost.services.PirateDecks.GONE, p.resType, 0, p.x, SEA, p.z, p.yaw, 0, 0, 0, 0, 0, 0));
    }

    static void send(byte[] payload) {
        try {
            dfhost.cluster.Router r = dfhost.HostBridge.routerIfAny();
            if (r != null && r.sendFrame(dfhost.services.PirateDecks.TYPE, new SFGUID(mgr() == null ? 300 : mgr().getGUID().getNodeID(), 0, 0).getGUID(), new SFGUID(aiNode(), 0, 0).getGUID(), payload)) frames++;
        } catch (Throwable e) {
            if (frames == 0) log("frame failed: " + e);
        }
    }

    static void requestCrew(dog m, Pirate p) {
        List<String> list = new ArrayList<String>();
        int[] cr = cfg.crewOf(p.res);
        int size = cr[0] + rnd.nextInt(cr[1] - cr[0] + 1);
        if (p.test && !p.testCrew) size = 0;   // [GM test ship] captain only
        for (int i = 0; i < size; i++) list.add(cfg.crew[i % cfg.crew.length]);
        for (int i = 0; i < list.size(); i++) cvq(m, p, list.get(i), i);
        cvq(m, p, cfg.captain, -1);
        p.crewRequested = Math.max(1, list.size());   // > 0 = requested (a captain-only test ship requests 0 crew)
        log("ship " + p.id + ": crew of " + list.size() + " (" + join(cfg.crew) + ") + captain " + cfg.captain + " requested from AI node " + aiNode());
    }

    /** [pirate boss 2026-10-31] a crewman spawned at a world point on the deck: the display "pirate|ship|slot|lx|ly|lz" carries the
     *  hull-local spot (DfPirateSpawnpoint snaps it to the nearest walkable deck cell of that height) */
    static void cvqAt(dog m, Pirate p, String res, int slot, float[] w) {
        float[] l = dfhost.services.PirateDecks.toLocal(p.x, p.z, p.yaw, w[0], w[2]);
        cvq(m, p, res, slot, String.format(Locale.ROOT, "|%.2f|%.2f|%.2f", l[0], w[1] - SEA, l[1]));
    }

    static void cvq(dog m, Pirate p, String res, int slot) { cvq(m, p, res, slot, ""); }

    static void cvq(dog m, Pirate p, String res, int slot, String spot) {
        int type = hsj.bvJ().getType(res);
        if (type <= 0) { log("unknown monster resource '" + res + "'"); return; }
        SFGUID to = bvd.f(bvd.cUM, aiNode(), bvd.cUM.getObjectSpaceGUID());
        cvq c = (cvq) m.getMessageDelegator().a(11015, m.getGUID(), to);
        c.ecV = false;
        c.dD = m.getGUID();
        c.ecW = type;
        c.rH = "pirate|" + p.id + "|" + slot + spot;
        c.ecX = new SFVector3(p.x, SEA + 6f, p.z);
        c.ecY = new jei();
        DfGmSpawn.stamp(c);
        m.getMessageDelegator().w(c);
        cvqs++;
    }

    // ------------------------------------------------------------------ census of the crew (GameLogic monster sessions on the deck)

    /** every monster session (kls) of this GameLogic: object spaces aFw -> objects hJn */
    static boolean diagSessions = true;
    static final Map<String, Integer> hist = new java.util.TreeMap<String, Integer>();

    static List<kls> sessions() {
        List<kls> l = new ArrayList<kls>();
        if (l.isEmpty() && hist.isEmpty() && pirates.size() > 0 && pirates.get(0).crewRequested > 0 && now() - pirates.get(0).stateT > 20) diagSessions = true;
        try {
            Object[] spaces = ((List) field(jej.gcl, SFObjectSpaceManager.class, "aFw")).toArray();
            java.lang.reflect.Field objs = guv.class.getDeclaredField("hJm");   // the objects (hJn holds message lists)
            objs.setAccessible(true);
            for (Object s : spaces) {
                if (!(s instanceof guv)) continue;
                Object[] vals;
                synchronized (s) { vals = ((Map) objs.get(s)).values().toArray(); }
                for (Object o : vals) {
                    if (o instanceof kls) l.add((kls) o);
                    else if (diagSessions && ((guv) s).getGUID() != null && ((guv) s).getGUID().getObjectSpaceGUID() >= 1100000) {
                        String k = o.getClass().getName(); Integer c = hist.get(k); hist.put(k, c == null ? 1 : c + 1);
                    }
                }
            }
            if (diagSessions) { diagSessions = false; log("session scan: " + spaces.length + " spaces, objects of monster session spaces: " + hist); }
        } catch (Throwable e) {
            log("session scan failed: " + e);
        }
        return l;
    }

    static boolean onDeck(Pirate p, SFVector3 q, float margin) {
        float[] b = p.box();
        if (q == null || b == null) return false;
        if (q.y < SEA - 8f || q.y > SEA + 30f) return false;
        float[] l = dfhost.services.PirateDecks.toLocal(p.x, p.z, p.yaw, q.x, q.z);
        return l[0] >= b[0] - margin && l[0] <= b[1] + margin && l[1] >= b[2] - margin && l[1] <= b[3] + margin;
    }

    static float hp(drx mo) { try { efr h = mo.aup().jt(352); return h == null ? -1f : h.OX(); } catch (Throwable e) { return -1f; } }
    static boolean alive(drx mo) { return hp(mo) > 0f; }

    static boolean isCrewType(int t) {
        for (String c : cfg.crew) if (hsj.bvJ().getType(c) == t) return true;
        return false;
    }

    static void census(Pirate p, double t) {
        if (p.state < DISABLED || p.state == LOOTED) return;
        int cap = hsj.bvJ().getType(cfg.captain);
        int crew = 0, all = 0;
        boolean capSeen = false;
        boolean diag = t >= p.nextDiag;
        String near = "";
        float nd = 1e9f;
        for (kls s : sessions()) {
            all++;
            drx mo = s.dfMonster();
            if (mo == null || mo.bu() == null) continue;
            if (!alive(mo)) continue;   // dying / dead
            SFVector3 q = mo.bu().getPosition();
            if (diag && q != null) {
                float dd = (float) Math.hypot(q.x - p.x, q.z - p.z);
                if (dd < nd) { nd = dd; float[] l = dfhost.services.PirateDecks.toLocal(p.x, p.z, p.yaw, q.x, q.z); near = mo.getResourceName() + " at " + f(q.x) + "," + f(q.y) + "," + f(q.z) + " local " + f(l[0]) + "," + f(l[1]) + " hp " + (int) hp(mo); }
            }
            if (s == p.captainSession) capSeen = true;   // the captain counts as alive while his session lives, wherever he stands
            if (!onDeck(p, q, 1.5f)) continue;
            int r = mo.br();
            if (r == cap && (p.captainSession == null || p.captainSession == s)) {
                capSeen = true;
                if (p.captainSession == null) {
                    p.captainSession = s; p.captain = mo; captainSessions.put(s, p);
                    log("ship " + p.id + ": captain " + mo.getGUID() + " at the helm (" + f(q.x) + "," + f(q.y) + "," + f(q.z) + ")");
                    DfPirateBoss.appear(p);
                }
                if (!p.captainBuffed) buffCaptain(p, mo);
            } else if (isCrewType(r)) crew++;
        }
        p.crewAlive = crew;
        if (crew > p.crewSeen) p.crewSeen = crew;
        if (diag) { p.nextDiag = t + 30; log("ship " + p.id + " census: " + all + " monster session(s), crew on deck " + crew + ", captain " + capSeen + "; nearest " + near + " (" + (int) nd + " m)"); }
        if (p.state == DISABLED && p.crewRequested > 0) {
            boolean empty = p.crewSeen > 0 ? crew == 0 : p.test && !p.testCrew ? p.captainSession != null : t - p.stateT > 60;   // captain-only test ship: fight once he is aboard
            p.censusZero = empty ? p.censusZero + 1 : 0;
            if (p.censusZero >= 2) {
                setState(p, FIGHT, t, "all " + p.crewSeen + " crew dead: the ship stops, the captain leaves the helm");
                tell(p, 300f, "The last of the crew falls - the pirate captain releases the helm and draws his blade!");
            }
        }
        p.captainMissing = p.captainSession != null && !capSeen ? p.captainMissing + 1 : 0;
        if (p.captainMissing >= 5 && !p.captainDead && (p.state == FIGHT || p.state == DISABLED)) {
            // the session vanished without the death hook (terminated by the AI node): treat as dead
            captainDied(p, t, "captain session gone");
        }
    }

    static void buffCaptain(Pirate p, drx mo) {
        p.captainBuffed = true;
        try {
            efr h = mo.aup().jt(352);
            if (h instanceof cbw && cfg.captainHealthMultiplier > 1f) {
                efr max = ((cbw) h).abj();
                float m0 = ((cbw) h).abn(), nm = m0 * cfg.captainHealthMultiplier;
                if (max != null) { max.cL(nm); setRaw(max, nm); }   // the maximum attribute clamps its own value: set it raw too
                h.cL(nm);
                if (h.OX() < nm - 1f) setRaw(h, nm);
                log("ship " + p.id + ": captain health " + (int) m0 + " -> " + (int) h.OX() + " (max " + (int) ((cbw) h).abn() + ")");
            }
            Object e = mo.aup().js(1328);
            if (e instanceof eme && cfg.captainName.length() > 0) ((eme) e).ib(cfg.captainName);
        } catch (Throwable e) {
            log("captain buff failed: " + e);
        }
    }

    static void setRaw(efr a, float v) {
        for (Class<?> c = a.getClass(); c != null; c = c.getSuperclass()) {
            try { java.lang.reflect.Field f = c.getDeclaredField("ake"); f.setAccessible(true); f.setFloat(a, v); return; } catch (NoSuchFieldException e) { } catch (Throwable e) { return; }
        }
    }

    static void captainDied(Pirate p, double t, String why) {
        if (p.captainDead) return;
        p.captainDead = true;
        killedCaptains++;
        setState(p, LOOTED, t, "captain dead (" + why + "); hull removed in " + (int) cfg.cleanupMinutes + " min");
        tell(p, 300f, "The pirate captain is slain! His corpse holds the ship's treasure.");
        DfPirateBoss.died(p);   // [pirate boss 2026-10-31] "[pb] death" + the killers
    }

    // ------------------------------------------------------------------ kls hooks (kls override): the captain's corpse

    static Pirate captainOf(kls s) {
        Pirate p = captainSessions.get(s);
        if (p != null) return p;
        // a session the census has not seen yet: by position / type
        try {
            drx mo = s.dfMonster();
            if (mo == null || mo.br() != hsj.bvJ().getType(cfg.captain)) return null;
            for (Pirate q : pirates) if (q.state >= DISABLED && onDeck(q, mo.bu().getPosition(), 3f) && (q.captainSession == null || q.captainSession == s)) return q;
        } catch (Throwable e) { }
        return null;
    }

    /** kls.anc (the monster died): a pirate captain always leaves his corpse; marks the ship LOOTED */
    public static boolean alwaysCorpse(kls s) {
        try {
            Pirate p = captainOf(s);
            if (p == null) return false;
            captainDied(p, now(), "killed");
            return true;
        } catch (Throwable e) { return false; }
    }

    /** kls.a(cfm) (the corpse's items): the captain's treasure is added */
    public static void addLoot(kls s, List items) {
        try {
            Pirate p = captainOf(s);
            if (p == null) return;
            List<String> got = new ArrayList<String>();
            add(items, cfg.goldResource, cfg.lootGold, got);
            for (String m : cfg.treasureMaps) add(items, m, 1, got);
            if (cfg.deeds.length > 0 && rnd.nextFloat() < cfg.deedChance) add(items, cfg.deeds[rnd.nextInt(cfg.deeds.length)], 1, got);
            for (int i = 0; i < cfg.furnitureRolls && cfg.furniture.length > 0; i++) if (rnd.nextFloat() < cfg.furnitureChance) add(items, cfg.furniture[rnd.nextInt(cfg.furniture.length)], 1, got);
            DfPirateBoss.loot(items, got);   // [pirate boss 2026-10-31] unique loot hook (boss.uniqueLoot)
            log("ship " + p.id + ": captain's corpse holds " + got + " plus his own loot (" + (items.size() - got.size()) + " item(s))");
        } catch (Throwable e) {
            log("loot failed: " + e);
        }
    }

    static void add(List items, String res, int n, List<String> got) {
        int t = hsj.bvJ().getType(res);
        if (t <= 0 || n <= 0) { log("loot: unknown resource '" + res + "' skipped"); return; }
        ft f = new ft();
        f.ResourceType = t;
        f.jW = n;
        f.jX = false;
        items.add(f);
        got.add(res + (n > 1 ? " x" + n : ""));
    }

    // ------------------------------------------------------------------ cannons

    static List<Object> cannonsOf(feg b) {
        try { return new ArrayList<Object>((List) field(b, feg.class, "fYp")); } catch (Throwable e) { return new ArrayList<Object>(); }
    }

    /** nearest target {x, y, z, isShip} within r: player bodies not on this deck, player-owned hulls */
    static float[] nearestTarget(dog m, Pirate p, float r) {
        float[] best = null;
        float bd = r;
        for (beo b : DfSkillExt.onlineBodies()) {
            try {
                SFVector3 q = b.bu().getPosition();
                if (q == null || onDeck(p, q, 4f)) continue;
                float d = (float) Math.hypot(q.x - p.x, q.z - p.z);
                if (d < bd) { bd = d; best = new float[] {q.x, q.y, q.z, 0f}; }
            } catch (Throwable e) { }
        }
        for (feg h : new ArrayList<feg>(hulls(m).values())) {
            if (h == null || h.bu() == null || tracked(h)) continue;
            SFVector3 q = h.bu().getPosition();
            if (q == null) continue;
            float d = (float) Math.hypot(q.x - p.x, q.z - p.z);
            if (d < bd) { bd = d; best = new float[] {q.x, q.y + 2f, q.z, 1f}; }
        }
        return best;
    }

    /** every ready cannon whose arc covers a target in range fires through the game's own SFGunObject (8452 jqs) */
    static void cannons(dog m, Pirate p, double t) {
        List<Object> guns = cannonsOf(p.hull);
        if (guns.isEmpty()) return;
        List<float[]> targets = new ArrayList<float[]>();
        for (beo b : DfSkillExt.onlineBodies()) {
            try { SFVector3 q = b.bu().getPosition(); if (q != null && !onDeck(p, q, 4f) && Math.hypot(q.x - p.x, q.z - p.z) < cfg.cannonRange + 60) targets.add(new float[] {q.x, q.y + 1f, q.z}); } catch (Throwable e) { }
        }
        for (feg h : new ArrayList<feg>(hulls(m).values())) {
            if (h == null || h.bu() == null || tracked(h)) continue;
            SFVector3 q = h.bu().getPosition();
            if (q != null && Math.hypot(q.x - p.x, q.z - p.z) < cfg.cannonRange + 60) targets.add(new float[] {q.x, q.y + 2f, q.z});
        }
        if (targets.isEmpty()) return;
        float arc = (float) Math.toRadians(cfg.cannonArcDeg);
        // rolling broadside: one gun at a time, cannonSalvoGap seconds apart (0 = every ready gun at once); every gun still fires
        // once its reload is over, the guns of a side ripple along the hull instead of one single salvo
        if (cfg.cannonSalvoGap > 0f && t < p.nextGun) return;
        java.util.Collections.rotate(guns, p.shots % Math.max(1, guns.size()));
        for (Object o : guns) {
            if (!(o instanceof aje)) continue;
            aje g = (aje) o;
            Double due = p.reload.get(g);
            if (due != null && t < due) continue;
            try {
                if (field(g, guh.class, "hGq") == null || g.bu() == null) continue;
                SFVector3 mz = g.bu().getPosition();
                jei r = g.bu().getRotation();
                if (mz == null || r == null) continue;
                float[] fw = rot(r, 0f, 0f, 1f);
                float gy = (float) Math.atan2(fw[0], fw[2]);
                float[] best = null; float bd = cfg.cannonRange;
                for (float[] tg : targets) {
                    float dx = tg[0] - mz.x, dz = tg[2] - mz.z, d = (float) Math.hypot(dx, dz);
                    if (d > bd || d < 15f) continue;
                    if (Math.abs(wrap((float) Math.atan2(dx, dz) - gy)) > arc) continue;
                    bd = d; best = tg;
                }
                if (best == null) continue;
                float dx = best[0] - mz.x, dz = best[2] - mz.z, d = (float) Math.hypot(dx, dz), dy = best[1] - mz.y;
                float v = cfg.cannonMuzzleSpeed;
                // [ships 2026-11-01] the shot falls g * SFMass * t^2 (ShooterService, the native FUN_012f0620), i.e. twice the textbook
                // 0.5 g t^2: the range formula needs 2 g (the old 9.81 aimed every ball short into the sea)
                float s = (float) Math.min(1.0, 2f * 9.81f * d / (v * v));
                float pitch = 0.5f * (float) Math.asin(s) + (float) Math.atan2(dy, d);
                float spread = (float) Math.toRadians(cfg.cannonSpreadDeg);
                float yaw = (float) Math.atan2(dx, dz) + (rnd.nextFloat() - 0.5f) * 2f * spread;
                pitch += (rnd.nextFloat() - 0.5f) * spread;
                // [ships 2026-11-01] the hit's damage effect (9227, SFPerformAdvancedEffectFO) needs a CauseObject: the gun passes its user
                // (iG) or its last user (vr, xp/bm). An unmanned pirate gun had neither, so every hit was dropped ("CauseObject is null")
                // and pirate cannons never hurt a hull or a player. The cause is the captain while he lives, else the pirate hull.
                if (g.iG() == null) {
                    SFGUID cause = null;
                    try { if (p.captain != null && !p.captainDead) cause = p.captain.getGUID(); } catch (Throwable e) { }
                    if (cause == null) cause = p.hull.getGUID();
                    if (cause != null && !cause.equals(g.xp())) g.bm(cause);
                }
                jqs j = (jqs) g.getMessageDelegator().a(8452, g.getGUID(), g.getGUID());
                j.Position = mz.createCopy();
                j.Rotation = aim(yaw, pitch);
                g.receiveMessage(j);
                p.reload.put(g, t + cfg.cannonReload + rnd.nextFloat() * cfg.cannonReload * 0.5f);
                p.shots++; totalShots++;
                p.nextGun = t + cfg.cannonSalvoGap;
                if (p.shots <= 12 || p.shots % 50 == 0) log("ship " + p.id + ": cannon " + g.getGUID() + " fires at " + (int) d + " m (yaw " + (int) Math.toDegrees(yaw) + ", pitch " + f((float) Math.toDegrees(pitch)) + "), shot " + p.shots);
                if (cfg.cannonSalvoGap > 0f) break;
            } catch (Throwable e) {
                p.reload.put(g, t + 30);
                log("cannon fire failed: " + e);
            }
        }
    }

    /** the game's broken-cannon state: every cannon's health to 0 (mp.M(-1) = minus its whole maximum) */
    static void breakCannons(Pirate p) {
        if (p.cannonsBroken) return;
        p.cannonsBroken = true;
        int n = 0;
        for (Object o : cannonsOf(p.hull)) {
            try {
                java.lang.reflect.Method mm = mp.class.getDeclaredMethod("M", float.class);
                mm.setAccessible(true);
                mm.invoke(o, Float.valueOf(-1f));
                n++;
            } catch (Throwable e) { log("break cannon failed: " + e); }
        }
        log("ship " + p.id + ": " + n + " cannon(s) broken");
    }

    /** standard quaternion rotate */
    static float[] rot(jei q, float x, float y, float z) {
        float qx = q.x, qy = q.y, qz = q.z, qw = q.jxk;
        float tx = 2 * (qy * z - qz * y), ty = 2 * (qz * x - qx * z), tz = 2 * (qx * y - qy * x);
        return new float[] {x + qw * tx + (qy * tz - qz * ty), y + qw * ty + (qz * tx - qx * tz), z + qw * tz + (qx * ty - qy * tx)};
    }

    /** yaw (forward = (sin, cos)) then pitch up: qY(yaw) * qX(-pitch) */
    static jei aim(float yaw, float pitch) {
        float sy = (float) Math.sin(yaw / 2), cy = (float) Math.cos(yaw / 2), sx = (float) Math.sin(-pitch / 2), cx = (float) Math.cos(-pitch / 2);
        return new jei(cy * sx, cx * sy, -sy * sx, cy * cx);
    }

    // ------------------------------------------------------------------ players

    static void tell(Pirate p, float r, String text) {
        for (beo b : DfSkillExt.onlineBodies()) {
            try {
                SFVector3 q = b.bu().getPosition();
                if (q != null && Math.hypot(q.x - p.x, q.z - p.z) < r && b.Kw() != null) DfChatCommands.say(b.Kw(), text, false);
            } catch (Throwable e) { }
        }
    }

    static Pirate nearest(jis pso) {
        beo b = DfChatCommands.body(pso);
        SFVector3 q = b == null || b.bu() == null ? null : b.bu().getPosition();
        Pirate best = null;
        double bd = Double.MAX_VALUE;
        for (Pirate p : pirates) {
            double d = q == null ? 0 : Math.hypot(q.x - p.x, q.z - p.z);
            if (p.state >= SAILING && d < bd) { bd = d; best = p; }
        }
        return best;
    }

    /** GM test: kill sessions on the deck through the game's own below-minimum health path (bdp: health < 0 -> death) */
    static int killSessions(Pirate p, boolean captainToo) {
        int cap = hsj.bvJ().getType(cfg.captain), n = 0;
        for (kls s : sessions()) {
            drx mo = s.dfMonster();
            if (mo == null || mo.bu() == null || !alive(mo)) continue;
            if (!onDeck(p, mo.bu().getPosition(), 2f)) continue;
            boolean isCap = mo.br() == cap;
            if (isCap != captainToo && !(captainToo && isCrewType(mo.br()))) continue;
            if (!isCap && !isCrewType(mo.br())) continue;
            try { mo.aup().jt(352).cL(-1f); n++; } catch (Throwable e) { log("kill failed: " + e); }
        }
        return n;
    }

    static void command(DfChatCommands.Ctx c) {
        String sub = c.args.length > 0 ? c.args[0].toLowerCase(Locale.ROOT) : "status";
        if (sub.equals("reload")) { readConfig(true); DfChatCommands.say(c.pso, "pirates: " + cfgNote + " enabled=" + cfg.enabled, false); return; }
        if (sub.equals("spawn")) {
            if (!cfg.enabled) { DfChatCommands.say(c.pso, "pirates: the feature is off (enabled=false in " + FILE + ").", true); return; }
            beo b = DfChatCommands.body(c.pso);
            SFVector3 q = b == null || b.bu() == null ? null : b.bu().getPosition();
            if (q == null) { DfChatCommands.say(c.pso, "pirates: no position.", true); return; }
            Pirate p = new Pirate(nextId++);
            p.res = c.args.length > 2 ? c.args[2] : cfg.ships[rnd.nextInt(cfg.ships.length)];
            p.t0 = p.stateT = now();
            pirates.add(p);
            boolean here = c.args.length > 1 && c.args[1].equalsIgnoreCase("here");
            findSpawn(p, here ? new float[] {q.x, q.y, q.z} : new float[] {q.x, q.z});
            DfChatCommands.say(c.pso, "pirates: ship " + p.id + " (" + p.res + ") is being launched " + (here ? "at your position" : "on open water 200-900 m from you") + ".", false);
            return;
        }
        if (sub.equals("test")) { testCommand(c); return; }   // [GM test ship 2026-10-31]
        if (sub.equals("clear")) { int n = pirates.size(); clearAll("GM " + c.pso.kQ()); DfChatCommands.say(c.pso, "pirates: " + n + " ship(s) cleared.", false); return; }
        Pirate near = nearest(c.pso);
        if (sub.equals("boss")) { DfPirateBoss.command(c, near); return; }   // [pirate boss 2026-10-31]
        if (sub.equals("killcrew") || sub.equals("killcaptain")) {
            if (near == null) { DfChatCommands.say(c.pso, "pirates: no pirate ship.", true); return; }
            int n = killSessions(near, sub.equals("killcaptain"));
            DfChatCommands.say(c.pso, "pirates: ship " + near.id + ": " + n + " " + (sub.equals("killcaptain") ? "captain" : "crew") + " killed.", false);
            return;
        }
        if (sub.equals("disable") || sub.equals("sink") || sub.equals("board") || sub.equals("timeout")) {
            if (near == null) { DfChatCommands.say(c.pso, "pirates: no pirate ship.", true); return; }
            try {
                if (sub.equals("disable")) near.hull.aup().jt(352).cL(Math.max(1f, (cfg.disabledAtHull - 0.01f) * near.hull.aup().ps(352)));
                if (sub.equals("sink")) near.hull.aup().jt(352).cL(-1f);   // destroyed: the game sinks her -> wreck
                if (sub.equals("board")) near.boardedEver = true;
                if (sub.equals("timeout")) scuttle(near, now(), "GM timeout");
                DfChatCommands.say(c.pso, "pirates: ship " + near.id + ": " + sub + " done (" + line(near, c.pso) + ").", false);
            } catch (Throwable e) { DfChatCommands.say(c.pso, "pirates: " + e, true); }
            return;
        }
        if (sub.equals("hull")) {
            if (near == null || c.args.length < 2) { DfChatCommands.say(c.pso, "pirates: hull <percent> (nearest pirate ship).", true); return; }
            try {
                float pct = Float.parseFloat(c.args[1]) / 100f;
                near.hull.aup().jt(352).cL(Math.max(1f, pct * near.hull.aup().ps(352)));
                DfChatCommands.say(c.pso, "pirates: ship " + near.id + " hull at " + (int) (hullFraction(near.hull) * 100) + "%.", false);
            } catch (Throwable e) { DfChatCommands.say(c.pso, "pirates: " + e, true); }
            return;
        }
        DfChatCommands.say(c.pso, "pirates: " + (cfg.enabled ? "ON" : "OFF") + ", " + pirates.size() + "/" + cfg.maxShips + " ship(s), " + cfgNote, false);
        for (Pirate p : pirates) DfChatCommands.say(c.pso, line(p, c.pso), false);
    }

    static String line(Pirate p, jis pso) {
        beo b = pso == null ? null : DfChatCommands.body(pso);
        SFVector3 q = b == null || b.bu() == null ? null : b.bu().getPosition();
        String dist = q == null ? "" : ", " + (int) Math.hypot(q.x - p.x, q.z - p.z) + " m away";
        return "#" + p.id + " " + p.res + " " + STATE[p.state] + " at [" + (int) p.x + ", " + (int) p.z + "]" + dist + ", " + f(p.speed) + " m/s, crew "
                + p.crewAlive + "/" + p.crewSeen + ", hull " + (p.hull == null ? "-" : (int) (hullFraction(p.hull) * 100) + "%") + (p.disabled ? " DISABLED" : "")
                + ", shots " + p.shots + (p.target.length() > 0 ? ", engaging " + p.target : "") + (p.boardedEver ? ", boarded" : "") + (p.test ? ", GM TEST" : "");
    }

    public static String report() {
        StringBuilder s = new StringBuilder("pirates: " + (cfg.enabled ? "on" : "off") + " ships=" + pirates.size() + " spawned=" + spawned + " captainsKilled=" + killedCaptains
                + " removed=" + removed + " cvqs=" + cvqs + " shots=" + totalShots + " nonCannonEffectsDropped=" + droppedEffects + " frames=" + frames + (broken ? " BROKEN" : ""));
        for (Pirate p : pirates) s.append(" | ").append(line(p, null));
        return s.toString();
    }

    static String join(String[] a) { StringBuilder b = new StringBuilder(); for (String x : a) b.append(b.length() > 0 ? "," : "").append(x); return b.toString(); }
    static String f(float v) { return String.format(Locale.ROOT, "%.1f", v); }
    static void log(String s) { dfhost.HostBridge.hostLog("pirates: " + s); }
}
