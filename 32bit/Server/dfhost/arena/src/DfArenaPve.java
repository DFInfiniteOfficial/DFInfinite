/*
 * [arena v1.1 2026-10-24, Source/notes/arena_server_vps.md 13] Monsters in the arena ring: the "Random monsters" match
 * modifier and the Champion Spawn match type. GameLogic only (default package: game classes).
 *
 * Spawning uses the game's own GM spawn path: an 11015 cvq to the AI node's system objectspace, exactly what the dcg override
 * sends for /spawn_monster; the AI host's GmSpawnRelay -> DfGmSpawn makes a one-shot spawnpoint (respawn 1e6 min) on the
 * nearest loaded navmesh. The x27-only arena loads one: the ring's spawnpoint x27_arena_ring (0 monsters of its own) with the
 * generated navmesh nm_x27_arena_ring (arena server overlay). Monsters are found on the GameLogic by scanning the object
 * spaces for creature bodies (no player session) of a type under r_Monsters inside the ring; a body that dies (life mode >= 3)
 * or vanishes counts as a kill. At the end every monster left in the ring gets the GM command ai_die's message (13316 ilj).
 *
 * Champion Spawn (config champ.*): phases 1..N-1 of waves (champ.phase<n> = resource names, champ.phase<n>.kills = kills to
 * advance, champ.phase<n>.seconds = timer, champ.alive = monsters alive at once + champ.alivePerPlayer), then the champion
 * (champ.champion, default r_Devil) with optional adds. Win = the champion dies; lose = nobody of the players stands, or the
 * time limit.
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

final class DfArenaPve {
    private DfArenaPve() {
    }

    static final Random rnd = new Random();

    static final class Mob {
        SFGUID guid;
        drx body;
        int type;
        String name;
        boolean dead, champion, removed;
        long diedAt;
        long lastSeen;
    }

    static final Map<SFGUID, Mob> mobs = new LinkedHashMap<SFGUID, Mob>();
    static int requested = 0, spawnedSeen = 0, killsTotal = 0, despawned = 0, corpses = 0;
    static long nextScan = 0;

    // ------------------------------------------------------------------ spawning (the GM spawn path)

    static int monstersRoot = -2;

    static boolean isMonster(int type) {
        if (monstersRoot == -2) monstersRoot = hsj.bvJ().getType("r_Monsters");
        return type > 0 && monstersRoot > 0 && hsj.bvJ().isDescendant(type, monstersRoot);
    }

    /** one monster at pos (11015 cvq to the AI node, as /spawn_monster does); false = not sent */
    static boolean spawn(String resource, SFVector3 pos) {
        try {
            int type = hsj.bvJ().getType(resource);
            if (!isMonster(type)) {
                DfArena.log("pve: '" + resource + "' is not a monster - skipped");
                return false;
            }
            esw src = DfArena.bindMgr();
            if (src == null) return false;
            int aiNode = Integer.getInteger("dfhost.gmSpawnNode", 400).intValue();
            exv md = src.getMessageDelegator();
            SFGUID to = bvd.f(bvd.cUM, aiNode, bvd.cUM.getObjectSpaceGUID());
            cvq c = (cvq) md.a(11015, src.getGUID(), to);
            c.ecV = false;
            c.dD = src.getGUID();
            c.ecW = type;
            c.rH = resource.replaceFirst("^r_", "");
            c.ecX = new SFVector3(pos);
            c.ecY = new jei();
            DfGmSpawn.stamp(c);   // [audit3 W0-C 2026-10-27] the AI node spawns only a stamped cvq (DfGmSpawn.stamped)
            md.w(c);
            requested++;
            return true;
        } catch (Throwable t) {
            DfArena.fail("pve spawn", null, t);
            return false;
        }
    }

    /**
     * Where a monster is asked for. [2026-10-24, AI evidence] The GM spawn path makes a spawnpoint AT this point with radius
     * R (dfhost.gmSpawnRadius, 100) and its monster gives up a target 0.70..0.85 R = 70-85 m from it (lzi.dh -> coward /
     * SEARCH -> IDLE; probe on staging: target dropped at d=80.1, re-engaged when the player came back). Spawned anywhere on
     * the ring, a monster on the east side ignored a player on the west side (80 m). Spawned within pve.spawnSpread (8 m)
     * of the centre, every point of the ring (radius 47.75) is inside its leash.
     */
    static SFVector3 spawnPoint() {
        return ringPoint(0, Math.max(0, Math.min(15, DfArena.d("pve.spawnSpread", 8))));
    }

    /** a random point on the ring floor, r_min..r_max metres from the centre */
    static SFVector3 ringPoint(double rMin, double rMax) {
        double a = rnd.nextDouble() * Math.PI * 2, r = rMin + rnd.nextDouble() * (rMax - rMin);
        return new SFVector3((float) (DfArena.cx + Math.cos(a) * r), (float) (DfArena.floorY + 0.6), (float) (DfArena.cz + Math.sin(a) * r));
    }

    // ------------------------------------------------------------------ the scan (GameLogic bodies in the ring)

    static java.lang.reflect.Field fSpaces;

    /** every 1 s while monsters matter: new bodies, deaths (returns the kills since the last scan), the champion */
    static int scan(long now) {
        if (now < nextScan) return 0;
        nextScan = now + 500;
        int kills = 0;
        try {
            if (fSpaces == null) {
                fSpaces = SFObjectSpaceManager.class.getDeclaredField("aFv");
                fSpaces.setAccessible(true);
            }
            Object[] spaces = ((Map) fSpaces.get(jej.gcl)).values().toArray();   // every object space (aFw lists only some)
            java.util.Set<SFGUID> seen = new java.util.HashSet<SFGUID>();
            String champ = champName();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                Object[] objs = ((guv) spaces[i]).bky().toArray();
                for (int k = 0; k < objs.length; k++) {
                    if (!(objs[k] instanceof drx)) continue;
                    drx b = (drx) objs[k];
                    if (b.Kw() != null) continue;                 // a player
                    int type = b.br();
                    if (!isMonster(type)) continue;
                    SFVector3 p;
                    try {
                        p = b.bu().getPosition();
                    } catch (Throwable t) {
                        continue;
                    }
                    if (p == null || DfArena.flat(p) > DfArena.sealR + 12 || Math.abs(p.y - DfArena.floorY) > 20) continue;
                    SFGUID g = b.getGUID();
                    seen.add(g);
                    Mob m = mobs.get(g);
                    if (m == null) {
                        m = new Mob();
                        m.guid = g;
                        m.body = b;
                        m.type = type;
                        m.name = hsj.bvJ().getName(type);
                        m.champion = champ != null && champ.equalsIgnoreCase(m.name);
                        mobs.put(g, m);
                        spawnedSeen++;
                        if (m.champion) DfArena.log("pve: the champion " + m.name + " is in the ring (" + g + ")");
                    }
                    m.lastSeen = now;
                    if (!m.dead && life(b) >= 3) {
                        m.dead = true;
                        m.diedAt = now;
                        kills++;
                    }
                    // [2026-10-24] no corpses in the arena (no loot): the body goes pve.corpseSeconds (1.5) after the death
                    if (m.dead && !m.removed && m.diedAt > 0 && now - m.diedAt >= (long) (1000 * DfArena.d("pve.corpseSeconds", 1.5))
                            && !"false".equalsIgnoreCase(DfArena.s("pve.removeCorpses", "true"))) {
                        m.removed = true;
                        try {
                            b.getMessageDelegator().bv(g);
                            corpses++;
                        } catch (Throwable t) {
                            DfArena.fail("pve corpse", null, t);
                        }
                    }
                }
            }
            for (Iterator<Mob> it = mobs.values().iterator(); it.hasNext();) {
                Mob m = it.next();
                if (seen.contains(m.guid)) continue;
                if (!m.dead) {             // gone without a seen death: dead and cleaned up (corpse removed) - a kill
                    m.dead = true;
                    kills++;
                }
                if (now - m.lastSeen > 30000) it.remove();
            }
        } catch (Throwable t) {
            DfArena.fail("pve scan", null, t);
        }
        killsTotal += kills;
        return kills;
    }

    /** GM !arena pve scan: what the GameLogic holds around the ring (diagnostics) */
    static String diag() {
        StringBuilder out = new StringBuilder();
        try {
            if (fSpaces == null) {
                fSpaces = SFObjectSpaceManager.class.getDeclaredField("aFv");
                fSpaces.setAccessible(true);
            }
            Object[] spaces = ((Map) fSpaces.get(jej.gcl)).values().toArray();   // every object space (aFw lists only some)
            int objs = 0, bodies = 0, npc = 0, near = 0;
            StringBuilder far = new StringBuilder();
            Map<String, Integer> classes = new java.util.TreeMap<String, Integer>();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                Object[] os = ((guv) spaces[i]).bky().toArray();
                for (Object o : os) {
                    objs++;
                    if (o instanceof drx && ((drx) o).Kw() == null && far.length() < 600) {
                        SFVector3 q = null;
                        try {
                            q = ((drx) o).bu() == null ? null : ((drx) o).bu().getPosition();
                        } catch (Throwable t) {
                        }
                        far.append(hsj.bvJ().getName(((drx) o).br())).append('@').append(DfArena.fmt(q)).append(' ');
                    }
                    if (!(o instanceof gcu)) continue;
                    SFVector3 p;
                    try {
                        p = ((gcu) o).bu().getPosition();
                    } catch (Throwable t) {
                        continue;
                    }
                    if (p == null || DfArena.flat(p) > DfArena.sealR + 30) continue;
                    near++;
                    String k = o.getClass().getName() + (o instanceof drx ? "(drx" + (((drx) o).Kw() == null ? ",npc" : ",player") + ",type " + hsj.bvJ().getName(((drx) o).br()) + ")" : "");
                    Integer n = classes.get(k);
                    classes.put(k, n == null ? 1 : n + 1);
                    if (o instanceof drx) {
                        bodies++;
                        if (((drx) o).Kw() == null) npc++;
                    }
                }
            }
            StringBuilder big = new StringBuilder();
            for (int i = 0; i < spaces.length && big.length() < 700; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                SFGUID sg = ((guv) spaces[i]).getGUID();
                if (sg == null || sg.getObjectSpaceGUID() < 1000000) continue;
                Map<String, Integer> cl = new java.util.TreeMap<String, Integer>();
                for (Object o : ((guv) spaces[i]).bky()) {
                    String k = o.getClass().getName();
                    if (o instanceof gcu) {
                        String pos = "?";
                        try {
                            pos = DfArena.fmt(((gcu) o).bu().getPosition());
                        } catch (Throwable x) {
                        }
                        k += "<" + hsj.bvJ().getName(((gcu) o).br()) + (o instanceof drx ? ",drx life " + life((drx) o) : "") + (o instanceof drx ? ",drx" : "") + " " + pos + " " + ((gcu) o).getGUID() + ">";
                    }
                    Integer n = cl.get(k);
                    cl.put(k, n == null ? 1 : n + 1);
                }
                big.append(sg).append(cl).append(' ');
            }
            out.append("big spaces: ").append(big).append(" | ");
            out.append(spaces.length).append(" spaces, ").append(objs).append(" objects, ").append(near).append(" near the ring (").append(bodies)
                    .append(" bodies, ").append(npc).append(" without a player): ").append(classes).append(" | creature bodies anywhere: ").append(far);
        } catch (Throwable t) {
            out.append("scan failed: ").append(t);
        }
        return out.toString();
    }

    static int life(drx b) {
        try {
            return b.iH().LI().bBF();
        } catch (Throwable t) {
            return 0;
        }
    }

    static int alive() {
        int n = 0;
        for (Mob m : mobs.values()) if (!m.dead) n++;
        return n;
    }

    static Mob champion() {
        for (Mob m : mobs.values()) if (m.champion && !m.dead) return m;
        return null;
    }

    static int championHpPct(Mob m) {
        try {
            efr h = m.body.aup().jt(352);
            float max = h instanceof cbw ? ((cbw) h).abn() : 0f;
            return max <= 0 ? 0 : Math.max(0, Math.min(100, Math.round(h.OX() * 100f / max)));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** every monster left in the ring: the GM command ai_die's message to its AI */
    static void despawnAll(String why) {
        scan(Long.MAX_VALUE / 2);
        int n = 0;
        for (Mob m : mobs.values()) {
            if (m.dead) continue;
            try {
                exv md = m.body.getMessageDelegator();
                ilj d = (ilj) md.a(13316, m.guid, m.guid);
                md.w(d);
                m.dead = true;
                n++;
            } catch (Throwable t) {
                DfArena.fail("pve despawn", null, t);
            }
        }
        despawned += n;
        if (n > 0) DfArena.log("pve: " + n + " monsters sent away (" + why + ")");
        nextScan = 0;
    }

    static void clear() {
        mobs.clear();
        nextScan = 0;
        spellNext = 0;
        spellSpot = null;
    }

    // ------------------------------------------------------------------ config helpers

    static String[] list(String key, String def) {
        String v = DfArena.s(key, def);
        List<String> out = new ArrayList<String>();
        for (String s : v.split("\\s*,\\s*")) if (s.trim().length() > 0) out.add(s.trim());
        return out.toArray(new String[out.size()]);
    }

    static String champName() {
        return DfArena.s("champ.champion", "r_Devil");
    }

    // ------------------------------------------------------------------ the "Random monsters" modifier

    static long modNext = 0;

    static void modTick(long now, int players) {
        if (modNext == 0) modNext = now + 1000L * (int) DfArena.d("mod.monsters.firstSeconds", 20);
        scan(now);
        if (now < modNext) return;
        modNext = now + 1000L * Math.max(10, (int) DfArena.d("mod.monsters.everySeconds", 30));
        int cap = (int) DfArena.d("mod.monsters.maxAlive", 8) + (int) DfArena.d("mod.monsters.maxAlivePerPlayer", 1) * Math.max(0, players - 2);
        int n = Math.min(cap - alive(), Math.max(2, players));
        String[] pool = list("mod.monsters.list", "r_Skeleton Warrior,r_Goblin Marauder,r_Zombie Warrior,r_Hobgoblin Grunt,r_Ghoul Devourer");
        for (int i = 0; i < n; i++) spawn(pool[rnd.nextInt(pool.length)], spawnPoint());
        if (n > 0) {
            DfArena.sayAll(n == 1 ? "A monster joins the fight!" : n + " monsters join the fight!");
            DfArena.log("pve: modifier monsters +" + n + " (alive " + alive() + ")");
        }
    }

    // ------------------------------------------------------------------ the "Random area spells" modifier
    // A spot of the ring is announced (the client's "warn" ring + the game's on-screen text), mod.spells.warnSeconds later
    // everybody standing in it loses mod.spells.damagePct % of his maximum health (the health attribute, the path the game's
    // own damage ends in; at 0 the game knocks him down). Affects everyone, players of both sides alike.

    static long spellNext = 0, spellAt = 0;
    static float[] spellSpot;
    static int spellsCast = 0, spellHits = 0;

    static void spellTick(long now, List<DfArena.Entry> ps) {
        if (spellNext == 0) spellNext = now + 1000L * (int) DfArena.d("mod.spells.firstSeconds", 15);
        if (spellSpot != null && now >= spellAt) {
            float r = spellSpot[2];
            int hit = 0;
            for (DfArena.Entry e : ps) {
                SFVector3 p = DfArena.pos(e);
                if (p == null || !DfArena.standing(e)) continue;
                double dx = p.x - spellSpot[0], dz = p.z - spellSpot[1];
                if (Math.sqrt(dx * dx + dz * dz) > r || Math.abs(p.y - DfArena.floorY) > 8) continue;
                try {
                    efr h = e.body.aup().jt(352);
                    float max = h instanceof cbw ? ((cbw) h).abn() : 0f;
                    float dmg = max * (float) DfArena.d("mod.spells.damagePct", 35) / 100f;
                    h.cL(Math.max(0f, h.OX() - dmg));
                    DfArena.screen(e, "You are hit!", Math.round(dmg) + " damage", false);
                    hit++;
                } catch (Throwable t) {
                    DfArena.fail("area spell", e, t);
                }
            }
            spellHits += hit;
            DfArena.log("pve: area spell at " + spellSpot[0] + "," + spellSpot[1] + " r " + r + ": " + hit + " hit");
            spellSpot = null;
        }
        if (spellSpot == null && now >= spellNext) {
            spellNext = now + 1000L * Math.max(5, (int) DfArena.d("mod.spells.everySeconds", 20));
            SFVector3 c = ringPoint(4, DfArena.sealR - 8);
            float r = (float) DfArena.d("mod.spells.radius", 7);
            int warn = Math.max(1, (int) DfArena.d("mod.spells.warnSeconds", 3));
            spellSpot = new float[]{c.x, c.z, r};
            spellAt = now + warn * 1000L;
            spellsCast++;
            String label = DfArena.s("mod.spells.label", "Meteor");
            String line = String.format(java.util.Locale.ROOT, "warn %.1f %.1f %.1f %d %s", c.x, c.z, r, warn, label);
            for (DfArena.Entry e : DfArena.players.values()) if (e.pso != null && e.placed) DfGameMode.line(e.pso, line);
            for (DfArena.Entry e : ps) DfArena.screen(e, label + " incoming!", "get out of the marked spot - " + warn + " s", false);
        }
    }

    // ------------------------------------------------------------------ Champion Spawn

    static int phase = 0, phaseKills = 0;
    static long phaseAt = 0, lastSpawn = 0;
    static boolean championSpawned = false, championDead = false;

    static int phases() {
        return Math.max(1, (int) DfArena.d("champ.phases", 3)) + 1;   // the waves + the champion phase
    }

    static int champPlayers = 1;

    static void champStart(long now, int players) {
        clear();
        champPlayers = Math.max(1, players);
        phase = 1;
        phaseKills = 0;
        phaseAt = now;
        lastSpawn = 0;
        championSpawned = false;
        championDead = false;
        DfArena.screenAll("Phase 1", "the first wave comes", true);
    }

    static String[] waveList(int p) {
        String[] def = {"", "r_Goblin Scout,r_Skeleton,r_Zombie,r_Goblin Fighter",
            "r_Goblin Marauder,r_Skeleton Warrior,r_Zombie Warrior,r_Hobgoblin Grunt,r_Skeleton Archer",
            "r_Hobgoblin Veteran,r_Goblin Warlord,r_Ghoul Devourer,r_Ghoul Fleshcrafter,r_Giant Skeleton"};
        return list("champ.phase" + p, p < def.length ? def[p] : def[def.length - 1]);
    }

    static int target(int p) {
        if (p >= phases()) return 0;   // solo baseline + per extra player (arena_mode.properties)
        return (int) DfArena.d("champ.phase" + p + ".kills", 15 + 10 * p) + (int) Math.round(DfArena.d("champ.killsPerExtraPlayer", 8) * (champPlayers - 1));
    }

    static long phaseSeconds(int p) {
        return p >= phases() ? -1 : (long) DfArena.d("champ.phase" + p + ".seconds", 180);
    }

    /** every tick of a Champion Spawn fight; true when something changed for the HUD */
    static boolean champTick(long now, int players) {
        int k = scan(now);
        boolean changed = k > 0;
        if (phase < phases()) {
            phaseKills += k;
            long secs = phaseSeconds(phase);
            boolean timeUp = secs > 0 && now - phaseAt > secs * 1000L;
            if (phaseKills >= target(phase) || timeUp) {
                phase++;
                phaseKills = 0;
                phaseAt = now;
                changed = true;
                if (phase < phases()) {
                    DfArena.screenAll("Phase " + phase, timeUp ? "time is up - the next wave comes" : "a stronger wave comes", true);
                    DfArena.sayAll("Champion Spawn: phase " + phase + " of " + phases() + ".");
                } else {
                    DfArena.screenAll(champTitle(), "the champion has come", true);
                    DfArena.sayAll("Champion Spawn: " + champTitle() + " has come!");
                }
            }
            int cap = (int) DfArena.d("champ.alive", 20) + (int) DfArena.d("champ.alivePerExtraPlayer", 6) * Math.max(0, champPlayers - 1);
            long every = (long) (1000 * DfArena.d("champ.spawnEverySeconds", 0.7));
            if (phase < phases() && alive() < cap && now - lastSpawn >= every) {
                String[] pool = waveList(phase);
                spawn(pool[rnd.nextInt(pool.length)], spawnPoint());
                lastSpawn = now;
            }
        }
        if (phase >= phases()) {
            if (!championSpawned) {
                championSpawned = spawn(champName(), new SFVector3((float) DfArena.cx, (float) (DfArena.floorY + 0.6), (float) DfArena.cz));
                int adds = (int) DfArena.d("champ.adds", 6) + (int) Math.round(DfArena.d("champ.addsPerExtraPlayer", 2) * (champPlayers - 1));
                String[] pool = waveList(phases() - 1);
                for (int i = 0; i < adds; i++) spawn(pool[rnd.nextInt(pool.length)], spawnPoint());
                changed = true;
            } else if (!championDead && champion() == null && spawnedChampionSeen()) {
                championDead = true;
                changed = true;
            }
        }
        return changed;
    }

    static boolean spawnedChampionSeen() {
        for (Mob m : mobs.values()) if (m.champion) return true;
        return false;
    }

    static String champTitle() {
        return DfArena.s("champ.title", "the Devil");
    }

    /** the HUD line: champ phase=<n> phases=<N> kills=<k> target=<t> boss=<0|1> bosshp=<pct> left=<s> */
    static String progress(long now) {
        Mob c = champion();
        long secs = phaseSeconds(phase);
        long left = secs > 0 ? Math.max(0, secs - (now - phaseAt) / 1000) : -1;
        return "champ phase=" + phase + " phases=" + phases() + " kills=" + phaseKills + " target=" + target(phase) + " boss=" + (c != null ? 1 : 0)
                + " bosshp=" + (c != null ? championHpPct(c) : championDead ? 0 : 100) + " left=" + left;
    }

    static String report() {
        return "pve: spells=" + spellsCast + "/" + spellHits + " requested=" + requested + " seen=" + spawnedSeen + " kills=" + killsTotal + " despawned=" + despawned + " corpses=" + corpses + " alive=" + alive()
                + (phase > 0 ? " phase=" + phase + "/" + phases() : "");
    }
}
