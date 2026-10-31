/*
 * [pirate ships 2026-10-28, Research\Reports64\PIRATE_SHIPS_2026-10-28.md] AI node: the spawnpoint of one crew member (or the
 * captain) of a pirate hull. DfPirateShips (GameLogic) asks for each one with a stamped 11015 cvq whose display name is
 * "pirate|<ship id>|<slot>" (slot -1 = the captain at the helm); DfGmSpawn hands those here. Like DfGmSpawnpoint it is a real eal
 * (SFAISpawnpoint) with one monster, so the monster is a normal lzi with the game's AI, combat, death and loot. Differences:
 *   - the navmesh is the hull's deck ("pirate_deck_<id>", dfhost.services.PirateDecks, built at the hull's current pose);
 *   - ayz() (the spawn spot) is the slot's spot on the deck at the current pose, the spawnpoint's own position and its spawn sensor
 *     follow the hull every tick (so the crew is never "out of the sensor area" while the ship sails);
 *   - when the GameLogic reports the ship GONE (despawned, sunk, restarted: no frame for 30 s) the monster is terminated and the
 *     spawnpoint retires; it also retires once its monster died (no respawn on the AI side: the GameLogic decides respawns).
 */
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import spenefett.gamelogic.framework.object.ai.util.SFAINavMeshGenerator$SFAINavMeshType;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class DfPirateSpawnpoint
extends eal {
    final int ship, slot;
    final String label;
    private boolean spawned = false, retired = false;
    private int ticks = 0;
    static int seq = 0, made = 0, retiredN = 0;
    static final int TIMEOUT_TICKS = 50 * 120;
    static java.lang.reflect.Field fbpField;
    static java.lang.reflect.Method gCMethod;
    static int aoiMoves = 0, aoiFail = 0;
    private float aoiX = Float.NaN, aoiZ = Float.NaN;
    private int aoiTick = 0;

    // [pirate boss 2026-10-31] an optional hull-local spot ("pirate|ship|slot|lx|ly|lz": the boss's raised drowned / boarders)
    float lx = Float.NaN, ly, lz;
    private long duelFed = 0;
    private int duelTicks = 0;
    static int duelFeeds = 0, duelMisses = 0;

    DfPirateSpawnpoint(int ship, int slot, String label) {
        this.ship = ship; this.slot = slot; this.label = label;
    }

    static String spawn(String display, String resource, SFVector3 pos) {
        String[] p = display.split("[|]");
        int ship, slot;
        try { ship = Integer.parseInt(p[1]); slot = Integer.parseInt(p[2]); } catch (Throwable e) { return "rejected: bad pirate display '" + display + "'"; }
        if (dfhost.services.PirateDecks.state(ship) == 0) return "rejected: pirate deck " + ship + " unknown on this AI node (no pose frame yet)";
        spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager osm = jej.gcl;
        guv os = osm == null ? null : osm.bx(bvd.cVt);
        fro guids = osm == null ? null : osm.bt(bvd.cVt);
        if (os == null || guids == null) return "rejected: no spawnpoint objectspace";
        int n = ++seq;
        String label = "pirate_dungeon_" + n + " ship " + ship + " slot " + slot + " '" + resource + "'";
        DfPirateSpawnpoint sp = new DfPirateSpawnpoint(ship, slot, label);
        if (p.length >= 6) {
            try { sp.lx = Float.parseFloat(p[3]); sp.ly = Float.parseFloat(p[4]); sp.lz = Float.parseFloat(p[5]); } catch (Throwable e) { sp.lx = Float.NaN; }
        }
        SFGUID guid = guids.DT();
        guids.ho(guid);
        sp.setGUID(guid);
        sp.setName("pirate_dungeon_" + n);   // "dungeon": no time-of-day gate (eal.fbR)
        sp.setObjectDescriptionFilename("pirate_spawn_" + n);
        float[] c = dfhost.services.PirateDecks.centre(ship);
        sp.setPosition(c == null ? pos.createCopy() : new SFVector3(c[0], c[1], c[2]));
        sp.setRadius(100f);
        sp.fr(1000000.0f);
        sp.fq(1000000.0f);
        sp.an(0.1);
        sp.pI(1);
        sp.pH(1);
        Map list = new HashMap();
        list.put(resource, new Integer(100));
        sp.k(list);
        sp.hI("pirate_deck_" + ship);
        sp.b(SFAINavMeshGenerator$SFAINavMeshType.NORMAL);
        os.a(sp);
        made++;
        return "pirate spawnpoint " + guid + " (" + label + ") on deck " + ship;
    }

    @Override
    public SFVector3 ayz() {
        float[] s = !Float.isNaN(this.lx) ? dfhost.services.PirateDecks.spotNear(this.ship, this.lx, this.ly, this.lz) : dfhost.services.PirateDecks.spot(this.ship, this.slot);
        return s == null ? super.ayz() : new SFVector3(s[0], s[1], s[2]);
    }

    @Override
    public void doTick(SFGameTime t) {
        if (this.retired) return;
        ++this.ticks;
        int st = dfhost.services.PirateDecks.state(this.ship);
        float[] c = dfhost.services.PirateDecks.centre(this.ship);
        if (c != null && st != dfhost.services.PirateDecks.GONE) {
            SFVector3 p = new SFVector3(c[0], c[1], c[2]);
            this.setPosition(p);
            dfhost.services.PirateDecks.moveSensors(this.GUID, c[0], c[1], c[2]);
            // the game's own "move the spawn area" (eal.gC, used by linked groups): 13330 hwa = the GameLogic's area of interest of
            // this spawnpoint (the AI node only sees the objects inside it - without this the crew lost its GameLogic side after
            // ~150 m of sailing) + 541 / 540 the native spawn sensor
            float dx = c[0] - this.aoiX, dz = c[2] - this.aoiZ;
            if (this.spawned && (Float.isNaN(dx) || dx * dx + dz * dz > 100f || this.ticks - this.aoiTick > 100)) {
                try {
                    if (gCMethod == null) { gCMethod = eal.class.getDeclaredMethod("gC", boolean.class); gCMethod.setAccessible(true); }
                    gCMethod.invoke(this, Boolean.FALSE);
                    this.aoiX = c[0]; this.aoiZ = c[2]; this.aoiTick = this.ticks;
                    aoiMoves++;
                } catch (Throwable e) {
                    if (aoiFail++ < 5) dkh.c(5, "DfPirateSpawnpoint", "[PIRATES] spawn area move failed: " + e);
                }
            }
        }
        // the crew lives while its ship sails, players near or not: the spawnpoint always counts as "a player was here just now"
        // (eal.ayV returns before the hpf.iue switch when it never saw a player: ewU < 0)
        try {
            if (fbpField == null) { fbpField = eal.class.getDeclaredField("fbp"); fbpField.setAccessible(true); }
            ((dnm) fbpField.get(this)).ewU = t.TotalTime;
        } catch (Throwable e) { }
        boolean prev = hpf.iue;
        if (!this.spawned) hpf.iue = true;   // spawn now (GM semantics), not when a player enters the sensor
        try {
            super.doTick(t);
        } finally {
            hpf.iue = prev;
        }
        boolean any = false;
        lzi mob = null;
        if (this.fbN != null) {
            Iterator it = this.fbN.values().iterator();
            while (it.hasNext()) {
                lzi l = ((gyh) it.next()).blM();
                if (l == null) continue;
                any = true;
                if (!l.isTerminated()) mob = l;
                if (!this.spawned) dkh.c(4, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": monster AI " + l.getGUID() + " created at " + this.ayz());
            }
        }
        if (any) this.spawned = true;
        if (this.slot < 0 && mob != null) this.feedDuel(mob, t);
        if (st == dfhost.services.PirateDecks.GONE) {
            if (mob != null) {
                try { mob.sr("pirate ship gone"); } catch (Throwable e) { }
            }
            dkh.c(4, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": ship gone, retiring");
            this.retire();
            return;
        }
        if (this.spawned && !any) {
            dkh.c(4, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": monster gone, retiring");
            this.retire();
            return;
        }
        if (!this.spawned && this.ticks > TIMEOUT_TICKS) {
            dkh.c(5, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": nothing spawned after " + this.ticks + " ticks, retiring");
            this.retire();
        }
    }

    /**
     * [pirate boss 2026-10-31] the captain's duelist phase: the GameLogic's top damage dealer (deck frame) becomes his remembered
     * attacker - the grounded target manager's own attacker memory (fzn.a(target, damage, time), which an ordinary hit feeds with the
     * damage it did), fed with a huge sample every 2 s so his normal target choice (fzn.pw) keeps going for that player.
     */
    private void feedDuel(lzi mob, SFGameTime t) {
        long g = dfhost.services.PirateDecks.duelTarget(this.ship);
        if (g == 0L) { this.duelFed = 0; return; }
        if (g == this.duelFed && ++this.duelTicks % 100 != 0) return;
        this.duelTicks = 0;
        try {
            fzn f = mob.ctm();
            if (f == null) return;
            SFGUID raw = new SFGUID(g);
            kfz k = this.fO(bvd.i(raw, hip.bqA() ? 1024 : mob.getGUID().getNodeID()));
            if (k == null) k = this.fO(raw);
            if (k == null) { if (duelMisses++ < 10) dkh.c(4, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": duelist target " + raw + " not among the captain's candidates (yet)"); return; }
            f.a(k, 1.0e6f, t);
            if (g != this.duelFed) dkh.c(4, "DfPirateSpawnpoint", "[PIRATES] " + this.label + ": duelist target " + raw + " fed as the captain's remembered attacker");
            this.duelFed = g;
            duelFeeds++;
        } catch (Throwable e) {
            if (duelMisses++ < 10) dkh.c(5, "DfPirateSpawnpoint", "[PIRATES] duelist feed failed: " + e);
        }
    }

    private void retire() {
        if (this.retired) return;
        this.retired = true;
        retiredN++;
        this.selfDestruct();
        this.MessageDelegator.gA(this.GUID);
    }

    public static String report() { return "pirate spawnpoints: made=" + made + " retired=" + retiredN + " areaMoves=" + aoiMoves + " duelFeeds=" + duelFeeds + " duelMisses=" + duelMisses; }
}
