package dfhost.services;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import spenefett.airesponse.SFAIResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * TEST ONLY (dfhost.services.testPathProbe=N, for a lone AI host): drives the navmesh queries through the game's
 * own spawnpoint objects, the way the monster AI does.
 *
 * Monster AI (lzi) asks its spawnpoint for paths: eal.a(SFVector3 to, SFGUID requester, SFVector3 from, boolean)
 * sends bqq, eal.a(SFGUID requester, SFVector3 from, boolean) sends gdi, eal.d(SFGUID requester, SFVector3) sends hwl;
 * eal remembers request GUID -> requester in fbC and turns the answer into a bzm PATH_* / POINT_* message for the
 * requester. On a lone AI node no lzi ever becomes active: it needs the GameLogic to create its character (the
 * 11016 hkb messages to node 300 stay unanswered) and the sensor service to deliver its kfz target (lzi.ctZ()).
 * So this probe calls the same eal entry points with the spawnpoint itself as requester (eal.c(bzm) then hands the
 * bzm to eal.d(bzm), which ignores PATH_* types) and afterwards checks that eal consumed every answer (fbC empty).
 *
 * It also reports, from the Java objects, how many spawnpoints are in LOCK_AND_LOAD and the size of their spawn
 * position table (eal.fbq[fbz].jVw), i.e. what the gnc answers turned into on the Java side.
 *
 * Runs on the game thread outside any pipe flush: a {@link Tick} pseudo AI response addressed to a spawnpoint is
 * queued; SFObjectSpaceManager.yR routes it to eal.receiveAIResponse, whose switch calls apS(), where the probe runs
 * (apS() then returns -1, which eal hands to esw.receiveAIResponse, a no-op). The Tick re-queues itself every
 * tick until the probe is done, so the requests the probe makes go into the AI pipe like any other Java request.
 */
final class PathProbe {
    static final int N = Integer.getInteger("dfhost.services.testPathProbe", 0);
    static final long DELAY_MS = Long.getLong("dfhost.services.testPathProbeDelayMs", 3000L);

    private final NativeServices s;
    private boolean ticking = false;

    PathProbe(NativeServices s) { this.s = s; }

    /** Pseudo AI response whose apS() runs the probe on the game thread. */
    final class Tick extends SFAIResponseBase {
        private boolean fired = false;
        Tick(SFGUID target) { this.ada = target; this.cW = 0; }
        @Override public int apS() {
            if (!fired) {
                fired = true;
                try { onGameThread(ada); } catch (Throwable e) { NativeServices.log("services: testPathProbe threw " + e); }
            }
            return -1;
        }
    }

    private final Map<SFGUID, SFVector3[]> points = new LinkedHashMap<SFGUID, SFVector3[]>();
    private long lastPointsAt = 0;
    private int stage = 0;   // 0 waiting, 1 probed, 2 verified
    private long probedAt;
    private final List<Object> probed = new ArrayList<Object>();
    private int sent;

    synchronized void noteSpawnPoints(Object ada, SFVector3[] pts) {
        if (N <= 0 || !(ada instanceof SFGUID) || pts == null || pts.length < 2) return;
        points.put((SFGUID) ada, pts);
        lastPointsAt = System.currentTimeMillis();
        if (!ticking) { ticking = true; s.sendAI(new Tick((SFGUID) ada)); }
    }

    private void onGameThread(SFGUID target) {
        maybeRun();
        if (stage < 2) s.sendAI(new Tick(target));
    }

    /** Called on the game thread from Tick.apS(). */
    synchronized void maybeRun() {
        if (N <= 0 || points.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (stage == 0 && now - lastPointsAt >= DELAY_MS) { probe(); stage = 1; probedAt = now; }
        else if (stage == 1 && now - probedAt >= DELAY_MS) { verify(); stage = 2; }
    }

    private static Object spawnpoint(SFGUID g) throws Exception {
        Object osm = Class.forName("jej").getField("gcl").get(null);
        if (osm == null) return null;
        Method bx = osm.getClass().getMethod("bx", SFGUID.class);
        Object space = bx.invoke(osm, g);
        if (space == null) return null;
        Method br = find(space.getClass(), "br", SFGUID.class);
        return br.invoke(space, g);
    }

    private static Method find(Class<?> c, String name, Class<?>... types) throws NoSuchMethodException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Method m = k.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }

    private String state(Object eal) {
        Object st = Refl.getOr(eal, "fbx", null);
        Object[] q = (Object[]) Refl.getOr(eal, "fbq", null);
        int z = Refl.getInt(eal, "fbz");
        Object[] jVw = q == null ? null : (Object[]) Refl.getOr(q[z], "jVw", null);
        return st + ", spawn table " + (jVw == null ? "null" : jVw.length + " positions");
    }

    private void probe() {
        int lockAndLoad = 0, withTable = 0, total = 0;
        for (SFGUID g : points.keySet()) {
            try {
                Object eal = spawnpoint(g);
                if (eal == null || !"eal".equals(eal.getClass().getName())) continue;
                total++;
                Object st = Refl.getOr(eal, "fbx", null);
                if (st != null && "LOCK_AND_LOAD".equals(st.toString())) lockAndLoad++;
                Object[] q = (Object[]) Refl.getOr(eal, "fbq", null);
                Object[] jVw = q == null ? null : (Object[]) Refl.getOr(q[Refl.getInt(eal, "fbz")], "jVw", null);
                if (jVw != null && jVw.length > 0) withTable++;
            } catch (Throwable e) {
                NativeServices.log("services: testPathProbe: lookup of " + g + " failed: " + e);
            }
        }
        NativeServices.log("services: testPathProbe: Java side: " + total + " spawnpoints with navmesh answers found, " + lockAndLoad
                + " in LOCK_AND_LOAD, " + withTable + " with a non-empty spawn position table (eal.fbq[fbz].jVw)");
        int n = 0;
        for (Map.Entry<SFGUID, SFVector3[]> e : points.entrySet()) {
            if (n >= N) break;
            SFGUID g = e.getKey();
            SFVector3[] pts = e.getValue();
            try {
                Object eal = spawnpoint(g);
                if (eal == null) continue;
                SFVector3 a = pts[0], b = pts[pts.length - 1];
                boolean ok1 = (Boolean) find(eal.getClass(), "d", SFGUID.class, SFVector3.class).invoke(eal, g, a);
                boolean ok2 = (Boolean) find(eal.getClass(), "a", SFVector3.class, SFGUID.class, SFVector3.class, boolean.class).invoke(eal, b, g, a, false);
                boolean ok3 = (Boolean) find(eal.getClass(), "a", SFGUID.class, SFVector3.class, boolean.class).invoke(eal, g, a, (n % 2) == 1);
                Map<?, ?> fbC = (Map<?, ?>) Refl.getOr(eal, "fbC", null);
                if (ok1) sent++;
                if (ok2) sent++;
                if (ok3) sent++;
                probed.add(eal);
                NativeServices.log("services: testPathProbe: spawnpoint " + g + " (" + state(eal) + "): eal.d/hwl=" + ok1 + " eal.a/bqq=" + ok2
                        + " eal.a/gdi=" + ok3 + " pending in eal.fbC=" + (fbC == null ? "?" : String.valueOf(fbC.size())));
                n++;
            } catch (Throwable ex) {
                NativeServices.log("services: testPathProbe: " + g + " failed: " + ex);
            }
        }
    }

    private void verify() {
        int pending = 0;
        for (Object eal : probed) {
            Map<?, ?> fbC = (Map<?, ?>) Refl.getOr(eal, "fbC", null);
            if (fbC != null) pending += fbC.size();
        }
        NativeServices.log("services: testPathProbe: " + sent + " requests made through eal on " + probed.size() + " spawnpoints; requests still waiting for an answer in eal.fbC: "
                + pending + (pending == 0 ? " (every hns/dvg/cxz answer was received and consumed by eal.receiveAIResponse)" : ""));
    }
}
