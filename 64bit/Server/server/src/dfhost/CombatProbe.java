package dfhost;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * [monster combat polish 2026-10-21, notes/monster_combat_polish.md] TEST ONLY: samples a monster AI (lzi,
 * SFAICombatController) by reflection and logs what its ranged-attack gate sees. Off unless
 * {@code -Ddfhost.combatProbe=true}; called by DfGmSpawnpoint.doTick for the GM-spawned monster (every
 * {@code dfhost.combatProbeEvery} ticks, default 5 = 10 Hz).
 * Logged: own position and body yaw (lzi.bZC() = kfz.kqa), the current target (xp.py()) position / velocity / radius,
 * the facing error xp.a(own, yaw, target) and the gate tolerance atan(3 r / d) of xp.b (xp.java:421-433), the stored
 * aim (len.mB(character) rotated +Z) and the active tactic (lqx subclass, last action lrG, lrP/lrR).
 */
public final class CombatProbe {
    public static final boolean ON = Boolean.getBoolean("dfhost.combatProbe");
    static final int EVERY = Integer.getInteger("dfhost.combatProbeEvery", 5).intValue();
    private static int n;

    private CombatProbe() { }

    public static void sample(Object lzi, String label) {
        if (!ON || lzi == null) return;
        if ((n++ % EVERY) != 0) return;
        try {
            Object pos = call(lzi, "getPosition");
            float yaw = ((Number) call(lzi, "bZC")).floatValue();
            Object xp = call(lzi, "ctl");
            Object tgt = xp == null ? null : call(xp, "py");
            StringBuilder sb = new StringBuilder("combat-probe: wall=" + System.currentTimeMillis() + " " + label + " self=" + pos
                    + String.format(" yaw=%.1f", Math.toDegrees(yaw)));
            if (tgt != null && pos != null) {
                Object tp = call(tgt, "getPosition");
                Object tv = call(tgt, "getVelocity");
                float r = ((Number) call(tgt, "bZA")).floatValue();
                float ang = ((Number) Class.forName("xp").getMethod("a", spenefett.util.SFVector3.class, float.class, spenefett.util.SFVector3.class)
                        .invoke(null, pos, yaw, tp)).floatValue();
                spenefett.util.SFVector3 a = (spenefett.util.SFVector3) pos, b = (spenefett.util.SFVector3) tp;
                double d = Math.hypot(b.x - a.x, b.z - a.z);
                double tol = Math.atan(3.0 * r / Math.max(0.01, d));
                sb.append(" target=").append(call(tgt, "cp")).append(" at ").append(tp).append(" vel ").append(tv)
                        .append(String.format(" d=%.1f facingErr=%.1f tol=%.1f %s", d, Math.toDegrees(ang), Math.toDegrees(tol), ang <= tol ? "GATE-OPEN" : "gate-closed"));
            } else {
                sb.append(" target=none");
            }
            Object bmu = get(lzi, "bmu");
            Object q = Class.forName("len").getMethod("mB", spenefett.util.SFGUID.class).invoke(null, bmu);
            if (q != null) {
                Object f = q.getClass().getMethod("cx", spenefett.util.SFVector3.class).invoke(q, new spenefett.util.SFVector3(0, 0, 1));
                sb.append(" aim=").append(f);
            }
            Object tactic = findTactic(lzi);
            if (tactic != null) {
                sb.append(" tactic=").append(call(tactic, "name")).append(" action=").append(get(tactic, "lrG"))
                        .append(String.format(" lrP=%.1f lrR=%.1f", Math.toDegrees(((Number) get(tactic, "lrP")).floatValue()), ((Number) get(tactic, "lrR")).floatValue()));
            }
            HostBridge.hostLog(sb.toString());
        } catch (Throwable t) {
            if (n < 50) HostBridge.hostLog("combat-probe: " + t);
        }
    }

    /** lzi.lEe (ggh, the tactic switcher) .hjO = the active lqx tactic (ggh.java:9, :73). */
    private static Object findTactic(Object lzi) throws Exception {
        try { Object g = get(lzi, "lEe"); if (g != null) { Object t = get(g, "hjO"); if (t != null) return t; } } catch (Exception ignored) { }
        Class<?> lqx = Class.forName("lqx");
        for (Class<?> k = lzi.getClass(); k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                Object v = f.get(lzi);
                if (v != null && lqx.isInstance(v)) return v;
            }
        }
        return null;
    }

    static Object call(Object o, String m) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Method mm = k.getDeclaredMethod(m); mm.setAccessible(true); return mm.invoke(o); } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(m);
    }

    static Object get(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
}
