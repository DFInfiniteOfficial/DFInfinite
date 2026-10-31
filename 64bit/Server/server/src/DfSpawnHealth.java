/*
 * [spawn health 2026-10-23, notes/spawn_health.md] Self-check of every spawnpoint on an AI node (mode 11).
 *
 * Every 2 s (game thread, between ticks, called by dfhost.HostBridge) it reads each SFAISpawnpoint (eal) of the spawnpoint
 * objectspace bvd.cVt and the player bodies of the sensor index, and gives each spawnpoint a state:
 *   dead:no-navmesh / loading:<navmesh state>       the AI navmesh is not LOCK_AND_LOAD
 *   idle:linked / waiting:linked                     EXCLUSIVE linked-group member that is not the group's active one
 *   idle:sensor-<state> / waiting:sensor-<state>      spawn sensor not REGISTERED
 *   idle                                             operative, no player in its sensor (radius x 1.35)
 *   waiting:sensor-no-player                         a player body is inside the sensor sphere but the sensor reports none
 *   active a/n | spawning | cooldown <s> | blocked:time-of-day | blocked:cap | blocked:navgen-queue | blocked:gm-switch
 * ("waiting" = a player is inside the sensor sphere; "idle" = nobody there). A spawnpoint that has had a player inside its
 * sensor sphere for dfhost.spawnHealth.graceSec (default 180 s: covers the linked-group hand-over, sensor registration and the
 * first spawn) without one live monster, one creation or a respawn timer is FAILED, with the cause of its current state.
 * Output: one "spawnhealth:" line every dfhost.spawnHealth.reportSec (60 s) in the host log, a "spawnhealth: FAIL" line when a
 * failure starts, and a TSV snapshot of all spawnpoints every 10 s (dfhost.spawnHealth.file, default
 * ../spawnhealth_ai<node>.tsv from the host's cwd data/dev) that the GameLogic's /spawninfo and the sweep test read.
 * Read only: it never changes a spawnpoint. -Ddfhost.spawnHealth=false disables it.
 */
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import spenefett.gamelogic.framework.object.ai.spawnpoint.SFAISpawnpoint$NavMeshState;
import spenefett.gamelogic.framework.object.ai.spawnpoint.SFAISpawnpoint$SFAISpawnSensor;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public final class DfSpawnHealth {
    private DfSpawnHealth() { }

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.spawnHealth", "true"));
    static final long SAMPLE_MS = Long.getLong("dfhost.spawnHealth.sampleMs", 2000L).longValue();
    static final long REPORT_MS = Long.getLong("dfhost.spawnHealth.reportSec", 60L).longValue() * 1000L;
    static final long FILE_MS = Long.getLong("dfhost.spawnHealth.fileSec", 10L).longValue() * 1000L;
    static final long GRACE_MS = Long.getLong("dfhost.spawnHealth.graceSec", 180L).longValue() * 1000L;
    static final int PLAYER_RACES = 59904;   // r_Player Races (resourcetree.xml): every player body type is below it

    /** Per-spawnpoint memory across samples. */
    static final class Rec {
        String name;
        float x, y, z, radius;
        String state = "", detail = "", cause = "";
        boolean present, wanted, failing;
        long wantSinceMs = -1, lastGoodMs = -1, failSinceMs = -1;
        int created, alive, slots, pending, failures;
        float nearest = Float.MAX_VALUE;
        String group = "", activeMember = "";
        final IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<Object, Boolean>();
    }

    static final Map<String, Rec> recs = new TreeMap<String, Rec>();
    static final Map<String, Integer> failureEpisodes = new TreeMap<String, Integer>();
    static final Map<Integer, Boolean> playerType = new HashMap<Integer, Boolean>();
    static final IdentityHashMap<Object, Integer> groupIds = new IdentityHashMap<Object, Integer>();
    static long lastSample, lastReport, lastFile, startMs;
    static int errors, totalCreated;
    static boolean broken;
    static String lastSummary = "spawnhealth: no sample yet";
    static int players;

    static final int TRACE = Integer.getInteger("dfhost.spawnHealth.trace", 0).intValue();
    static int traced;
    static final Map<String, String> lastTrace = new HashMap<String, String>();
    /**
     * Linked groups follow the players (owner rule 2026-10-23, notes/spawn_health.md section 4): the original hand-over (eal.ayV:
     * each idle member grabs the free group with 10 % per tick, never the last active one; the active one lets go after
     * fbP/2..fbP = 45-150 s without a player) is random, so a player standing at one member can wait several cycles or for
     * ever (another player at the active member). With this on (default), every 2 s: when the active member has no player in
     * its sensor sphere and another member has one (and a free sensor), the active member is released through the original
     * eal.a(NOPLAYERS) path and the member with the player takes the group through the original qk.b(); a free group goes to
     * the member with a player first. When players stand at two members, the second one runs beside the active one (owner rule).
     * -Ddfhost.spawn.linkedFollowPlayers=false = the original random hand-over only.
     */
    static final boolean FOLLOW = !"false".equalsIgnoreCase(System.getProperty("dfhost.spawn.linkedFollowPlayers", "true"));
    static final Map<Object, List<Object[]>> groupMembers = new IdentityHashMap<Object, List<Object[]>>();
    static int handovers, grabs, extras;
    static java.lang.reflect.Method mInoperative;
    static Field fFbr, fFbp, fFbq, fFbz, fFbt, fFbx, fFbG, fFbB, fFbK, fFbw, fQkLs;

    static Field field(Class<?> c, String n) throws Exception {
        Field f = c.getDeclaredField(n);
        f.setAccessible(true);
        return f;
    }

    static void resolve() throws Exception {
        if (fFbr != null) return;
        fFbr = field(eal.class, "fbr"); fFbp = field(eal.class, "fbp"); fFbq = field(eal.class, "fbq"); fFbz = field(eal.class, "fbz");
        fFbt = field(eal.class, "fbt"); fFbx = field(eal.class, "fbx"); fFbG = field(eal.class, "fbG"); fFbB = field(eal.class, "fbB");
        fFbK = field(eal.class, "fbK"); fFbw = field(eal.class, "fbw"); fQkLs = field(qk.class, "Ls");
    }

    /** Game thread, every tick of an AI node (cheap unless a sample is due). */
    public static void tick() {
        if (!ENABLED || broken) return;
        long now = System.currentTimeMillis();
        if (startMs == 0) startMs = now;
        if (now - lastSample < SAMPLE_MS) return;
        lastSample = now;
        try {
            resolve();
            sample(now);
            if (now - lastReport >= REPORT_MS) { lastReport = now; dfhost.HostBridge.hostLog(summary(now)); }
            if (now - lastFile >= FILE_MS) { lastFile = now; writeFile(now); }
        } catch (Throwable e) {
            if (++errors >= 20) broken = true;
            dfhost.HostBridge.hostLog("spawnhealth: sample failed (" + errors + (broken ? ", disabled" : "") + "): " + e);
        }
    }

    static boolean isPlayerType(int t) {
        Boolean b = playerType.get(t);
        if (b == null) {
            boolean v = false;
            try { v = t > 0 && hsj.bvJ().isDescendant(t, PLAYER_RACES); } catch (Throwable e) { }
            playerType.put(t, b = Boolean.valueOf(v));
        }
        return b.booleanValue();
    }

    static List<float[]> playerBodies() {
        List<float[]> out = new ArrayList<float[]>();
        float[] all = dfhost.services.GmSpawnSupport.objectPositions();
        if (all == null) return out;
        for (int i = 0; i + 3 < all.length; i += 4) if (isPlayerType((int) all[i])) out.add(new float[]{all[i + 1], all[i + 2], all[i + 3]});
        return out;
    }

    static List<eal> spawnpoints() {
        List<eal> out = new ArrayList<eal>();
        if (jej.gcl == null) return out;
        guv os = jej.gcl.bx(bvd.cVt);
        if (os == null) return out;
        for (Object o : os.bky().toArray()) if (o instanceof eal && !(o instanceof DfGmSpawnpoint)) out.add((eal) o);
        return out;
    }

    static void sample(long now) throws Exception {
        List<float[]> bodies = playerBodies();
        players = bodies.size();
        for (Rec r : recs.values()) r.present = false;
        groupMembers.clear();
        for (eal sp : spawnpoints()) {
            dpo cfg = (dpo) fFbr.get(sp);
            String name = cfg.Name;
            Rec r = recs.get(name);
            if (r != null && r.present) { name = name + "#2"; r = recs.get(name); }   // the table names a07_dungeon1_spawns_01 twice
            if (r == null) { r = new Rec(); r.name = name; recs.put(name, r); }
            r.present = true;
            SFVector3 p = cfg.Position;
            if (p != null) { r.x = p.x; r.y = p.y; r.z = p.z; }
            r.radius = cfg.Radius;
            float sensor = cfg.Radius * 1.35f;
            r.nearest = Float.MAX_VALUE;
            for (float[] b : bodies) {
                float dx = b[0] - r.x, dy = b[1] - r.y, dz = b[2] - r.z;
                float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (d < r.nearest) r.nearest = d;
            }
            boolean near = r.nearest <= sensor;
            classify(sp, cfg, r, near, now);
            Object grp = fFbt.get(sp);
            if (grp != null) {
                List<Object[]> l = groupMembers.get(grp);
                if (l == null) { l = new ArrayList<Object[]>(); groupMembers.put(grp, l); }
                l.add(new Object[]{sp, r, Boolean.valueOf(near)});
            }
            // a player inside the sensor sphere is a demand; the failure clock runs while nothing answers it
            if (near || r.state.startsWith("active") || r.state.startsWith("spawning") || r.state.startsWith("cooldown")) {
                if (!r.wanted) { r.wanted = true; r.wantSinceMs = now; }
            } else {
                r.wanted = false; r.wantSinceMs = -1;
            }
            boolean good = r.alive > 0 || r.pending > 0 && r.state.startsWith("spawning") || r.state.startsWith("cooldown");
            if (good) r.lastGoodMs = now;
            boolean fail = r.wanted && !good && now - r.wantSinceMs >= GRACE_MS && now - Math.max(r.lastGoodMs, r.wantSinceMs) >= GRACE_MS;
            if (fail && !r.failing) {
                r.failing = true; r.failSinceMs = now; r.failures++;
                r.cause = causeOf(r);
                Integer n = failureEpisodes.get(r.cause);
                failureEpisodes.put(r.cause, n == null ? 1 : n + 1);
                dfhost.HostBridge.hostLog("spawnhealth: FAIL " + r.name + " cause=" + r.cause + " state=" + r.state + " " + r.detail
                        + " player " + (r.nearest == Float.MAX_VALUE ? "-" : Math.round(r.nearest) + " m") + " for " + (now - r.wantSinceMs) / 1000 + " s"
                        + " at (" + Math.round(r.x) + ", " + Math.round(r.y) + ", " + Math.round(r.z) + ") r=" + Math.round(r.radius));
            } else if (!fail && r.failing) {
                r.failing = false;
                dfhost.HostBridge.hostLog("spawnhealth: recovered " + r.name + " state=" + r.state + " after " + (now - r.failSinceMs) / 1000 + " s");
            }
            if (r.failing) r.cause = causeOf(r);
        }
        if (FOLLOW) follow();
        for (Rec r : recs.values()) if (!r.present) { r.state = "gone"; r.detail = "spawnpoint object removed (self-destruct)"; r.wanted = false; r.failing = false; }
    }

    static void follow() throws Exception {
        if (mInoperative == null) {
            mInoperative = eal.class.getDeclaredMethod("a", spenefett.gamelogic.framework.object.ai.spawnpoint.SFAILinkedSpawnpointsGroup$InoperativeReason.class);
            mInoperative.setAccessible(true);
        }
        for (Map.Entry<Object, List<Object[]>> e : groupMembers.entrySet()) {
            qk g = (qk) e.getKey();
            Object act = fQkLs.get(g);
            eal active = act instanceof eal && fFbB.getBoolean(act) ? (eal) act : null;
            eal want = null;
            for (Object[] m : e.getValue()) {
                eal sp = (eal) m[0];
                if (sp == active || !((Boolean) m[2]).booleanValue()) continue;
                if (fFbx.get(sp) != SFAISpawnpoint$NavMeshState.LOCK_AND_LOAD) continue;
                if (fFbG.get(sp) != SFAISpawnpoint$SFAISpawnSensor.UNREGISTERED) continue;   // its last sensor is still being removed: next sample
                if (want == null || ((Rec) m[1]).nearest < recs.get(want.getName()).nearest) want = sp;
            }
            if (want == null) continue;
            if (active != null) {
                Rec ar = recs.get(active.getName());
                boolean occupied = ar != null && (ar.nearest <= active.getRadius() * 1.35f || ar.detail.startsWith("players"));
                if (occupied) {
                    // players at two members: the owner's rule (a player in range sees its monsters) beats EXCLUSIVE. The member
                    // runs beside the group's active one through the original eal.a(qk, true) (fbB = true + sensor); it lets go
                    // with its own original NOPLAYERS hold, and qk ignores a give-back from a member that is not its active one.
                    want.a(g, true);
                    extras++;
                    if (handovers + grabs + extras <= 300) dfhost.HostBridge.hostLog("spawnhealth: linked " + want.getName() + " runs beside the active "
                            + active.getName() + " (players at both)");
                    continue;
                }
                Object sensor = fFbG.get(active);
                if (sensor == SFAISpawnpoint$SFAISpawnSensor.WAITING_REG) continue;   // let its registration finish first
                mInoperative.invoke(active, spenefett.gamelogic.framework.object.ai.spawnpoint.SFAILinkedSpawnpointsGroup$InoperativeReason.NOPLAYERS);
                handovers++;
            }
            if (fQkLs.get(g) == null) {
                g.b(want);
                grabs++;
                if (handovers + grabs <= 200) dfhost.HostBridge.hostLog("spawnhealth: linked group of " + want.getName() + " handed to it (player "
                        + Math.round(recs.get(want.getName()).nearest) + " m)" + (active != null ? ", released " + active.getName() : ""));
            }
        }
    }

    static String causeOf(Rec r) {
        String s = r.state;
        if (s.startsWith("waiting:linked")) return "linked-rotation";
        if (s.startsWith("waiting:sensor-no-player")) return "sensor-no-player";
        if (s.startsWith("waiting:sensor")) return "sensor-not-registered";
        if (s.startsWith("blocked:")) return s.substring(8);
        if (s.startsWith("loading") || s.startsWith("dead")) return "navmesh";
        if (s.startsWith("spawning") && r.pending > 0) return "body-not-created";
        if (r.created > 0) return "created-then-lost";
        return "no-create";
    }

    @SuppressWarnings("rawtypes")
    static void classify(eal sp, dpo cfg, Rec r, boolean near, long now) throws Exception {
        SFAISpawnpoint$NavMeshState nav = (SFAISpawnpoint$NavMeshState) fFbx.get(sp);
        SFAISpawnpoint$SFAISpawnSensor sensor = (SFAISpawnpoint$SFAISpawnSensor) fFbG.get(sp);
        boolean operative = fFbB.getBoolean(sp);
        qk group = (qk) fFbt.get(sp);
        Map slots = sp.fbN;
        SFGameTime gt = sp.fbO;
        double T = gt == null ? 0 : gt.TotalTime;
        // monsters of the slots
        int alive = 0, pending = 0, timers = 0, n = 0;
        double nextTimer = Double.MAX_VALUE;
        if (slots != null) {
            for (Object v : slots.values().toArray()) {
                gyh g = (gyh) v;
                n++;
                lzi m = g.blM();
                if (m != null) {
                    if (!r.seen.containsKey(m)) { r.seen.put(m, Boolean.TRUE); r.created++; totalCreated++; r.lastGoodMs = now; }
                    if (m.isTerminated()) continue;
                    if (g.blO()) alive++; else pending++;
                } else if (g.blN() > T) { timers++; nextTimer = Math.min(nextTimer, g.blN() - T); }
            }
            if (r.seen.size() > 64) {   // forget terminated monsters
                for (Iterator<Object> it = r.seen.keySet().iterator(); it.hasNext(); ) if (((lzi) it.next()).isTerminated()) it.remove();
            }
        }
        r.alive = alive; r.pending = pending; r.slots = Math.max(n, cfg.eze);
        r.group = ""; r.activeMember = "";
        if (group != null) {
            Integer id = groupIds.get(group);
            if (id == null) { id = groupIds.size() + 1; groupIds.put(group, id); }
            r.group = "g" + id;
            Object act = fQkLs.get(group);
            r.activeMember = act instanceof eal ? ((eal) act).getName() : "";
        }
        if (TRACE > 0 && group != null && traced < TRACE) {
            String now2 = "op=" + operative + " sensor=" + sensor + " nav=" + nav + " ewU=" + Math.round(((dnm) fFbp.get(sp)).ewU) + " active=" + r.activeMember;
            String was = lastTrace.put(r.name, now2);
            if (!now2.equals(was)) { traced++; dfhost.HostBridge.hostLog("spawnhealth: trace T=" + Math.round(T) + " " + r.name + " " + now2); }
        }
        String w = near ? "waiting:" : "idle:";
        if (cfg.eze <= 0 || r.slots <= 0) { r.state = "disabled:no-monsters"; r.detail = "description file asks for 0 monsters"; return; }
        if (nav != SFAISpawnpoint$NavMeshState.LOCK_AND_LOAD) {
            r.state = nav == SFAISpawnpoint$NavMeshState.NOT_AVAILABLE ? "dead:no-navmesh" : "loading:" + nav;
            r.detail = "";
            return;
        }
        if (group != null && !operative) {
            r.state = w + "linked";
            r.detail = "sensor " + sensor + ", active member " + (r.activeMember.length() == 0 ? "none (hand-over)" : r.activeMember + activeDistance(r.activeMember));
            return;
        }
        if (sensor != SFAISpawnpoint$SFAISpawnSensor.REGISTERED) {
            r.state = w + "sensor-" + sensor;
            r.detail = "";
            return;
        }
        int inside = 0;
        Map sensed = (Map) fFbK.get(sp);
        if (sensed != null) for (Object k : sensed.values().toArray()) if (k instanceof kfz && ((kfz) k).bbg()) inside++;
        if (inside == 0) {
            r.state = near ? "waiting:sensor-no-player" : "idle";
            r.detail = alive > 0 ? "monsters " + alive + "/" + r.slots + " (going)" : "";
            return;
        }
        r.detail = "players " + inside + ", monsters " + alive + "/" + r.slots + (pending > 0 ? " (+" + pending + " pending)" : "");
        if (alive > 0) { r.state = "active " + alive + "/" + r.slots; return; }
        if (pending > 0) { r.state = "spawning"; return; }
        if (hpf.iud) { r.state = "blocked:gm-switch"; return; }
        if (lwc.lzA) { r.state = "blocked:navgen-queue"; return; }
        if (glo.wx(cfg.eze)) { r.state = "blocked:cap"; r.detail += ", world cap " + glo.hsr; return; }
        if (timers > 0 && timers + alive + pending >= n) { r.state = "cooldown " + Math.round(nextTimer) + " s"; return; }
        if (!sp.getName().contains("dungeon") && gt != null && dayBlocked(sp, gt)) { r.state = "blocked:time-of-day"; r.detail += ", " + gt.getDayPeriod(); return; }
        r.state = "spawning";
    }

    static String activeDistance(String member) {
        Rec a = recs.get(member);
        return a == null || a.nearest == Float.MAX_VALUE ? "" : " (nearest player " + Math.round(a.nearest) + " m)";
    }

    @SuppressWarnings("rawtypes")
    static boolean dayBlocked(eal sp, SFGameTime gt) throws Exception {
        Map list = (Map) fFbw.get(sp);
        if (list == null || list.isEmpty()) return false;
        for (Object k : list.keySet().toArray()) {
            int t = hsj.bvJ().getType((String) k);
            auo info = (auo) hsj.bwl().get(t);
            if (info == null || info.b(gt.getDayPeriod())) return false;
        }
        return true;
    }

    static String key(String state) {
        int sp = state.indexOf(' ');
        return sp > 0 ? state.substring(0, sp) : state;
    }

    static String summary(long now) {
        Map<String, Integer> byState = new TreeMap<String, Integer>();
        Map<String, Integer> failingNow = new TreeMap<String, Integer>();
        int alive = 0, pending = 0, total = 0;
        for (Rec r : recs.values()) {
            total++;
            String k = key(r.state);
            Integer v = byState.get(k);
            byState.put(k, v == null ? 1 : v + 1);
            alive += r.alive; pending += r.pending;
            if (r.failing) { Integer f = failingNow.get(r.cause); failingNow.put(r.cause, f == null ? 1 : f + 1); }
        }
        int groupsActive = 0;
        for (Object g : groupIds.keySet()) { try { if (fQkLs.get(g) != null) groupsActive++; } catch (Throwable e) { } }
        int glob = -1;
        try { Field f = glo.class.getDeclaredField("bxF"); f.setAccessible(true); glob = f.getInt(null); } catch (Throwable e) { }
        lastSummary = "spawnhealth: spawnpoints=" + total + " players=" + players + " " + byState
                + " | failing now=" + sum(failingNow) + " " + failingNow + " | failure episodes since start=" + sum(failureEpisodes) + " " + failureEpisodes
                + " | monsters alive=" + alive + " pending=" + pending + " created=" + totalCreated + " | cap counter " + glob + "/" + glo.hsr
                + " | groups " + groupsActive + "/" + groupIds.size() + " with an active member | linked follow-players=" + FOLLOW + " hand-overs=" + handovers + " grabs=" + grabs + " beside=" + extras + " | switches globalSpawning=" + hpf.iue + " stopAll=" + hpf.iud + " navgenQueue=" + lwc.lzA;
        return lastSummary;
    }

    static int sum(Map<String, Integer> m) {
        int s = 0;
        for (Integer v : m.values()) s += v;
        return s;
    }

    public static String file() {
        String f = System.getProperty("dfhost.spawnHealth.file");
        return f != null ? f : "../spawnhealth_ai" + Integer.getInteger("dfhost.nodeId", 400) + ".tsv";
    }

    static void writeFile(long now) throws Exception {
        File out = new File(file());
        File tmp = new File(out.getPath() + ".tmp");
        PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"));
        try {
            w.println("#spawnhealth\t" + now + "\t" + lastSummary.replace('\t', ' '));
            w.println("name\tx\ty\tz\tradius\tstate\tdetail\tnearest\talive\tslots\tcreated\tgroup\tactive_member\tfailing\tcause\twant_s\tfailures");
            for (Rec r : recs.values()) {
                w.println(r.name + "\t" + r.x + "\t" + r.y + "\t" + r.z + "\t" + r.radius + "\t" + r.state + "\t" + r.detail + "\t"
                        + (r.nearest == Float.MAX_VALUE ? -1 : Math.round(r.nearest)) + "\t" + r.alive + "\t" + r.slots + "\t" + r.created + "\t" + r.group + "\t"
                        + r.activeMember + "\t" + r.failing + "\t" + (r.failing ? r.cause : "") + "\t" + (r.wantSinceMs < 0 ? -1 : (now - r.wantSinceMs) / 1000) + "\t" + r.failures);
            }
        } finally {
            w.close();
        }
        if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out); }
    }

    public static String report() {
        return lastSummary;
    }
}
