package dfhost.services;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.TreeMap;

import spenefett.util.SFVector3;

/**
 * [monster combat polish 2026-10-21, notes/monster_combat_polish.md] TEST ONLY diagnostic tap, off unless
 * {@code -Ddfhost.services.combatTap=true}. Sees every object the host's Java sends (HostBridge observer onSent) and
 * every object delivered from another host (onDelivered) and logs the monster-combat chain:
 * <ul>
 * <li>4617 cgs (skill start = the AI's "draw"), 4618 aow (skill stop = the "release"), 4619 kfh, 4620 es (skill state, with
 * the aim Position/Rotation when hS);</li>
 * <li>1039 bmi (SFObjectMovementMessage: the AI turning its mesh, map.ku -> ejg.a; yaw in degrees);</li>
 * <li>11033 brv attribute updates carrying 1488 (the positional-info attribute bkh: the GL character's mesh position and
 * rotation, which overwrite the AI's own kfz yaw kfz.kqa, kfz.java:842-845).</li>
 * </ul>
 * Counts per skill name are printed by {@link #report()} (in the services shutdown report). Nothing here changes behaviour.
 */
final class CombatTap {
    static final boolean ON = Boolean.getBoolean("dfhost.services.combatTap");
    static final int MAX_LINES = Integer.getInteger("dfhost.services.combatTapLines", 40000);
    private static int lines;
    private static final Map<String, Integer> counts = new TreeMap<String, Integer>();
    private static final Map<String, Long> lastUpd = new java.util.HashMap<String, Long>();
    private static long gapN, gapSum, gapMax, gapOver500;
    private static int cqaLogged;

    private CombatTap() { }

    static void sent(Object o) { if (ON) tap("out", o); }
    static void delivered(Object o) { if (ON) tap("in", o); }

    private static synchronized void count(String k) { Integer n = counts.get(k); counts.put(k, n == null ? 1 : n + 1); }

    private static synchronized void line(String s) {
        if (lines >= MAX_LINES) return;
        lines++;
        NativeServices.log("combat-tap: wall=" + System.currentTimeMillis() + " " + s);
    }

    /** A 2823 gmb answer (AI visibility / ground probes, fzn/eip): every line and whether our terrain test blocked it. */
    static void probe(Object lines, java.util.List<Object> hits, java.util.List<String> kinds) {
        // [ai review LOS 2026-10-23] kinds (LosService): what each hit was; a body hit is ignored by the Java (fzn: r_Living
        // Creatures), so the line counts as BLOCKED only for a world hit ("clear(body)" otherwise)
        int count = lines == null ? 0 : java.lang.reflect.Array.getLength(lines);
        for (int i = 0; i < count; i++) {
            Object l = java.lang.reflect.Array.get(lines, i);
            boolean hit = false;
            String what = null;
            for (int k = 0; k < hits.size(); k++) {
                if (Refl.getInt(hits.get(k), "eGh") != i) continue;
                String kd = kinds != null && k < kinds.size() ? kinds.get(k) : "world";
                if (what == null) what = kd;
                if (!"body".equals(kd)) hit = true;
            }
            SFVector3 d = (SFVector3) Refl.getOr(l, "Direction", null);
            String kind = d != null && d.y < -0.9f ? "down" : "los";
            count("gmb " + kind + (hit ? " blocked" : what != null ? " clear(body)" : " clear"));
            if (what != null) count("gmb " + kind + " first hit " + (what.startsWith("static") ? "static" : what));
            if (kind.equals("los")) line(String.format("gmb los from %s dir %s len %.1f -> %s", Refl.getOr(l, "GS", null), d, Refl.getFloat(l, "Length"), hit ? "BLOCKED" : what != null ? "clear(body)" : "clear")
                    + (what != null ? " first=" + what : ""));
        }
    }

    /** A sensor delta the services are about to report (SensorService.notify): logged when something LEFT (target loss). */
    static void sensor(String what, Object ada, Object guid, int entered, int left, Object leftOwners) {
        count("sensor " + what + (left > 0 ? " left" : " entered"));
        if (left > 0) line(String.format("sensor %s to %s from %s entered=%d left=%d leftOwners=%s", what, ada, guid, entered, left,
                leftOwners instanceof Object[] ? java.util.Arrays.toString((Object[]) leftOwners) : String.valueOf(leftOwners)));
    }

    static synchronized String report() {
        return ON ? "combat-tap: counts " + counts + String.format(" | 1488 update gaps: n=%d mean=%.0f ms max=%d ms over500=%d",
                gapN, gapN == 0 ? 0.0 : (double) gapSum / gapN, gapMax, gapOver500) : "";
    }

    private static void tap(String dir, Object o) {
        try {
            String c = o.getClass().getName();
            if (c.equals("cgs") || c.equals("aow") || c.equals("kfh")) {
                int st = Refl.getInt(o, "SkillType");
                String name = skillName(st);
                String what = c.equals("cgs") ? "START" : c.equals("aow") ? "STOP" : "CHANGE";
                count(dir + " " + what + " " + name);
                line(String.format("%s %s %s %s cfg=%d %s -> %s", dir, c, what, name, Refl.getInt(o, "ConfigType"),
                        src(o), dst(o)));
            } else if (c.equals("es")) {
                int st = Refl.getInt(o, "SkillType");
                String name = skillName(st);
                int state = Refl.getInt(o, "hR");
                count(dir + " es state" + state + " " + name);
                Object q = Refl.getOr(o, "Rotation", null);
                String aim = "";
                if (Refl.getBool(o, "hS") && q != null) {
                    float[] f = RequestService.rotate(new SFVector3(0, 0, 1), q);
                    Object p = Refl.getOr(o, "Position", null);
                    aim = String.format(" pos=%s aim(+Z)=[%.2f,%.2f,%.2f]", p, f[0], f[1], f[2]) + (p instanceof SFVector3 ? vsPlayers((SFVector3) p, f) : "");
                }
                line(String.format("%s es %s state=%d%s %s -> %s", dir, name, state, aim, src(o), dst(o)));
            } else if (c.equals("dc") || c.equals("jdj")) {
                // 2309 / 2308: a server missile asking for its projectile timer = an arrow / bolt actually leaving
                count(dir + " launch " + c);
                Object p = Refl.getOr(o, "Position", null), sd = Refl.getOr(o, "StartDirection", null);
                String vs = "";
                if (p instanceof SFVector3 && sd instanceof SFVector3) {
                    float[] f = RequestService.rotate((SFVector3) sd, Refl.getOr(o, "Rotation", null));
                    vs = String.format(" dir=[%.2f,%.2f,%.2f]", f[0], f[1], f[2]) + vsPlayers((SFVector3) p, f);
                }
                line(String.format("%s launch %s from %s%s %s", dir, c, p, vs, Refl.getOr(o, "ada", null)));
            } else if (c.equals("cqa")) {
                // 8195 attribute update; 1488 = position (+1.2 m on the AI's kfz, kfz/kgj); the AI's target velocity is
                // derived from consecutive ones (kfz.java:829-842, kew 15-sample mean, zero when the last is > 0.5 s old)
                Object a = Refl.getOr(o, "dF", null);
                if (a == null) return;
                int t = ((Integer) a.getClass().getMethod("getType").invoke(a)).intValue();
                if (t != 1488) return;
                Object v = a.getClass().getMethod("getValue").invoke(a);
                String key = dir + " cqa1488 " + dst(o);
                long now = System.currentTimeMillis();
                synchronized (CombatTap.class) {
                    Long prev = lastUpd.get(key);
                    lastUpd.put(key, now);
                    count(dir + " cqa1488");
                    if (prev != null) {
                        long gap = now - prev;
                        gapN++; gapSum += gap; if (gap > gapMax) gapMax = gap; if (gap > 500) gapOver500++;
                    }
                }
                Object rq = v == null ? null : Refl.getOr(v, "Rotation", null);
                cqaLogged++;
                line(String.format("%s cqa 1488 aGI=%d pos=%s yaw=%s %s -> %s", dir, Refl.getInt(o, "aGI"), v == null ? null : Refl.getOr(v, "Position", null),
                        rq == null ? "-" : String.format("%.1f", Math.toDegrees(yaw(rq))), src(o), dst(o)));
            } else if (c.equals("bmi")) {
                int kind = Refl.getInt(o, "aDQ");
                Object q = Refl.getOr(o, "Rotation", null);
                count(dir + " bmi" + kind);
                line(String.format("%s bmi kind=%d yaw=%s pos=%s %s -> %s", dir, kind, q == null ? "-" : String.format("%.1f", Math.toDegrees(yaw(q))),
                        Refl.getOr(o, "Position", null), src(o), dst(o)));
            } else if (c.equals("brv")) {
                Object li = Refl.getOr(o, "Li", null);
                if (!(li instanceof Object[])) return;
                for (Object e : (Object[]) li) {
                    if (e == null || Refl.getInt(e, "tj") != 1488) continue;
                    Object v = valueOf(e);
                    Object q = v == null ? null : Refl.getOr(v, "Rotation", null);
                    count(dir + " brv1488");
                    line(String.format("%s brv aGI=%d 1488 bT=%s pos=%s yaw=%s %s -> %s", dir, Refl.getInt(o, "aGI"), Refl.getOr(o, "bT", null),
                            v == null ? "?" : Refl.getOr(v, "Position", null), q == null ? "-" : String.format("%.1f", Math.toDegrees(yaw(q))), src(o), dst(o)));
                }
            }
        } catch (Throwable t) {
            line("tap error " + t);
        }
    }

    /**
     * Where the shot direction passes each indexed player body (resource 100132) within 150 m of the start point:
     * range, horizontal angle error (deg) and the horizontal / vertical miss at the player's range (chest = index y + 1.2).
     */
    private static String vsPlayers(SFVector3 from, float[] d) {
        NativeServices ns = NativeServices.instance();
        if (ns == null) return "";
        StringBuilder sb = new StringBuilder();
        for (SensorService.Obj ob : ns.sensors.objectsWithin(from.x, from.y, from.z, 150f)) {
            if (ob.type != 100132) continue;
            float vx = ob.x - from.x, vz = ob.z - from.z, vy = ob.y + 1.2f - from.y;
            float r = (float) Math.sqrt(vx * vx + vz * vz);
            if (r < 0.5f) continue;
            float hd = (float) Math.sqrt(d[0] * d[0] + d[2] * d[2]);
            if (hd < 1e-4f) continue;
            float cos = (vx * d[0] + vz * d[2]) / (r * hd);
            float ang = (float) Math.toDegrees(Math.acos(Math.max(-1f, Math.min(1f, cos))));
            float lateral = (float) (r * Math.sin(Math.toRadians(ang)));
            float yAt = d[1] / hd * r;   // straight-line height gain at the player's range (no drop)
            sb.append(String.format(" | player %s at %.1f m: yaw err %.1f deg, lateral miss %.2f m, aim height %+.2f m", ob.engine, r, ang, lateral, yAt - vy));
        }
        return sb.toString();
    }

    /** jei.bPc(): atan2(2(zx + wy), w^2 - x^2 - y^2 + z^2), the yaw kfz keeps (kfz.java:845). */
    static float yaw(Object q) {
        float x = Refl.getFloat(q, "x"), y = Refl.getFloat(q, "y"), z = Refl.getFloat(q, "z"), w = Refl.getFloat(q, "jxk");
        return (float) Math.atan2(2f * (z * x + w * y), w * w - x * x - y * y + z * z);
    }

    /** The value object of an attribute entry (any field that has Position and Rotation). */
    private static Object valueOf(Object entry) throws Exception {
        for (Class<?> k = entry.getClass(); k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                Object v = f.get(entry);
                if (v != null && Refl.has(v, "Position") && Refl.has(v, "Rotation")) return v;
            }
        }
        return null;
    }

    private static String src(Object o) {
        try { return String.valueOf(o.getClass().getMethod("cC").invoke(o)); } catch (Throwable t) { return "?"; }
    }

    private static String dst(Object o) {
        try { return String.valueOf(o.getClass().getMethod("alC").invoke(o)); } catch (Throwable t) { return "?"; }
    }

    private static final Map<Integer, String> names = new TreeMap<Integer, String>();

    private static synchronized String skillName(int type) {
        String n = names.get(type);
        if (n != null) return n;
        n = String.valueOf(type);
        try {
            Object tree = Refl.cls("hsj").getMethod("bvK").invoke(null);
            Object s = tree.getClass().getMethod("getName", int.class).invoke(tree, type);
            if (s != null) n = s.toString();
        } catch (Throwable ignored) { }
        names.put(type, n);
        return n;
    }
}
