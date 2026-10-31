package dfhost.services;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] TEST ONLY: samples every live monster AI (lzi,
 * SFAICombatController) of every spawnpoint that got spawn positions, on the game thread (from NativeServices.handle),
 * at {@code dfhost.aiProbe.hz} (default 5). Off unless {@code -Ddfhost.aiProbe=true}. Only monsters within
 * {@code dfhost.aiProbe.radius} (default 150 m) of a player the monster knows (lzi.cth(): kfz in a character object
 * space) are logged, one line per monster and sample:
 * <pre>ai-probe: wall=MS m=GUID sp=NAME pos=x,y,z hp=F tgt=GUID|none tpos=x,y,z d=D near=x,y,z nd=D tactic=NAME
 *          action=ID path=STATE nosrc=B</pre>
 * {@code tools/aireview_summary.py} turns the lines into time-to-reach, attack share, stuck and target-loss numbers.
 */
final class AiProbe {
    static final boolean ON = Boolean.getBoolean("dfhost.aiProbe");
    static final long PERIOD_MS = (long) (1000.0 / Double.parseDouble(System.getProperty("dfhost.aiProbe.hz", "5")));
    static final float RADIUS = Float.parseFloat(System.getProperty("dfhost.aiProbe.radius", "150"));
    private static final Map<Long, SFGUID> spawnpoints = new LinkedHashMap<Long, SFGUID>();
    private static long next;
    private static int errors;

    private AiProbe() { }

    static synchronized void noteSpawnpoint(Object ada) {
        if (ON && ada instanceof SFGUID) spawnpoints.put(((SFGUID) ada).getGUID(), (SFGUID) ada);
    }

    /** Game thread (NativeServices.handle). */
    static void maybeSample() {
        if (!ON) return;
        long now = System.currentTimeMillis();
        if (now < next) return;
        next = now + PERIOD_MS;
        List<SFGUID> sps;
        synchronized (AiProbe.class) { sps = new ArrayList<SFGUID>(spawnpoints.values()); }
        for (SFGUID g : sps) {
            try {
                Object eal = spawnpoint(g);
                if (eal == null) continue;
                Map<?, ?> slots = (Map<?, ?>) Refl.getOr(eal, "fbN", null);
                if (slots == null || slots.isEmpty()) continue;
                String spName = String.valueOf(call(eal, "getName"));
                for (Object gyh : slots.values().toArray()) {
                    Object lzi = gyh == null ? null : call(gyh, "blM");
                    if (lzi == null || Boolean.TRUE.equals(call(lzi, "isTerminated"))) continue;
                    sample(now, spName, lzi);
                }
            } catch (Throwable t) {
                if (errors++ < 20) NativeServices.log("ai-probe: " + g + ": " + t);
            }
        }
    }

    private static void sample(long now, String sp, Object lzi) throws Exception {
        SFVector3 pos = (SFVector3) call(lzi, "getPosition");
        if (pos == null) return;
        // the nearest player the monster knows (its own view of him)
        Collection<?> known = (Collection<?>) call(lzi, "cth");
        SFVector3 near = null; double nd = Double.MAX_VALUE;
        if (known != null) for (Object k : known.toArray()) {
            SFGUID kg = (SFGUID) call(k, "cp");
            int os = kg == null ? 0 : kg.getObjectSpaceGUID();
            if (os < 50000 || os >= 1100000) continue;
            SFVector3 kp = (SFVector3) call(k, "getPosition");
            if (kp == null) continue;
            double d = dist(pos, kp);
            if (d < nd) { nd = d; near = kp; }
        }
        if (near == null || nd > RADIUS) return;
        Object xp = call(lzi, "ctl");
        Object tgt = xp == null ? null : call(xp, "py");
        StringBuilder sb = new StringBuilder(220);
        sb.append("ai-probe: wall=").append(now).append(" m=").append(call(lzi, "getGUID")).append(" sp=").append(sp)
          .append(" pos=").append(f(pos));
        Object own = call(lzi, "cts");
        if (own != null) sb.append(String.format(" hp=%.2f", ((Number) call(own, "bZF")).floatValue()));
        if (tgt != null) {
            SFVector3 tp = (SFVector3) call(tgt, "getPosition");
            sb.append(" tgt=").append(call(tgt, "cp")).append(" tpos=").append(f(tp)).append(String.format(" d=%.1f", tp == null ? -1 : dist(pos, tp)));
        } else sb.append(" tgt=none");
        sb.append(" near=").append(f(near)).append(String.format(" nd=%.1f", nd));
        Object tactic = null;
        try { Object g = Refl.getOr(lzi, "lEe", null); if (g != null) tactic = Refl.getOr(g, "hjO", null); } catch (Throwable ignored) { }
        if (tactic != null) sb.append(" tactic=").append(String.valueOf(call(tactic, "name")).replace(' ', '_')).append(" action=").append(Refl.getOr(tactic, "lrG", null));
        Object path = call(lzi, "ctq");
        if (path != null) sb.append(" path=").append(Refl.getOr(path, "gjJ", null)).append(call(path, "aRA"));
        sb.append(" nosrc=").append(Refl.getBool(lzi, "lDU"));
        Object ch = call(lzi, "ctj");
        NativeServices ns = NativeServices.instance();
        if (ch instanceof SFGUID && ns != null) sb.append(' ').append(ns.walk.describe(((SFGUID) ch).getObjectSpaceGUID()));
        try { Object mp = Refl.getOr(lzi, "lDf", null); if (mp != null) sb.append(" moving=").append(call(mp, "abG")).append(" stuckN=").append(String.format("%.2f", ((Number) Refl.getOr(tactic, "lrN", 0.0)).doubleValue())); } catch (Throwable ignored) { }
        NativeServices.log(sb.toString());
    }

    private static String f(SFVector3 v) { return v == null ? "-" : String.format("%.2f,%.2f,%.2f", v.x, v.y, v.z); }

    private static double dist(SFVector3 a, SFVector3 b) {
        double dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static Object spawnpoint(SFGUID g) throws Exception {
        Object osm = Class.forName("jej").getField("gcl").get(null);
        if (osm == null) return null;
        Object space = osm.getClass().getMethod("bx", SFGUID.class).invoke(osm, g);
        if (space == null) return null;
        Method br = find(space.getClass(), "br", SFGUID.class);
        return br.invoke(space, g);
    }

    private static final Map<String, Method> methods = new java.util.HashMap<String, Method>();

    static Object call(Object o, String m) throws Exception {
        String key = o.getClass().getName() + "." + m;
        Method mm = methods.get(key);
        if (mm == null) { mm = find(o.getClass(), m); methods.put(key, mm); }
        return mm.invoke(o);
    }

    private static Method find(Class<?> c, String name, Class<?>... types) throws NoSuchMethodException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { Method m = k.getDeclaredMethod(name, types); m.setAccessible(true); return m; } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }
}
