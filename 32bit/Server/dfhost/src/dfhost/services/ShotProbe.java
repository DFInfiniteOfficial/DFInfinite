package dfhost.services;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * TEST ONLY - [static occlusion 2 2026-10-22] do spells and arrows stop at walls, trees and hills? Headless, real level
 * data, the real ShooterService path (2308 jdj straight = most spells, 2309 dc physics = arrows), on a FRESH services
 * instance: every shot is fired at t = 0, before any level is loaded (the situation of a player who arrives and shoots),
 * then the same shots again 12 s later ("warm", levels loaded). The ticks run in real time at 25 Hz like the sensor thread.
 *
 * Targets: the keep wall of the starting city (v19, notes/static_occlusion.md 5), and from the owner's VPS session of
 * 2026-10-22 on o23 (alfar keep area): the shots that the live GL stopped at tree_alfar_large_04 (25.2 m), a lightpole
 * (14.4 m) and alfar_wall_big_03 (67.8 m); terrain targets found by a deterministic search near that spot: a horizontal
 * shot into a rising hillside, the same shot fired 0.3 m below the ground sample (a shooter standing in a slope), and a
 * shot aimed 20 degrees down at the ground in front.
 *
 * The expected impact comes from a reference computed afterwards with its own synchronous StaticWorld + TerrainHeight,
 * stepping the same trajectory equations in 0.1 m steps. Verdicts: STOPS (server impact within 1.5 m of the reference),
 * THROUGH (no hit, or the impact more than 1.5 m beyond the reference: the shot passed the obstacle), SHORT.
 *
 *   java -Xmx6g -cp classes;test1048.jar dfhost.services.ShotProbe        (cwd data\dev; -Ddfhost.staticWorld.types=none = no type table)
 */
public final class ShotProbe {
    private ShotProbe() {}

    static final class Case {
        String name; boolean physics; float[] o; float[] d; float speed, maxDist, line, mass, maxVel;
        SFGUID req; Object result; float expect = Float.NaN; String expectWhat = "";
        Case(String name, boolean physics, float[] o, float[] d) {
            this.name = name; this.physics = physics; this.o = o; this.d = OcclusionTest.norm(d[0], d[1], d[2]);
            if (physics) { speed = 100f; maxDist = 300f; line = 1f; mass = 1f; maxVel = 500f; }   // m_Archery_Arrow_01
            else { speed = 40f; maxDist = 150f; line = 1f; }                                      // the VPS spells: 40 m/s, 150 m, line 1
        }
    }

    static int seq = 100;

    public static void main(String[] args) throws Exception {
        if (System.getProperty("dfhost.log") == null) System.setProperty("dfhost.log", dfhost.Home.path("data/dfhost_shotprobe.log"));
        final List<Object> responses = new ArrayList<Object>();
        NativeServices.Sink sink = new NativeServices.Sink() {
            public void resource(Object r) { }
            public void ai(Object r) { }
            public void response(Object r) { synchronized (responses) { responses.add(r); } }
        };
        File root = new File(NativeServices.DATA_ROOT);
        dfhost.terrain.TerrainHeight terrain = new dfhost.terrain.TerrainHeight(root, true, 64);

        List<Case> cases = new ArrayList<Case>();
        for (int k = 0; k < 2; k++) {
            boolean ph = k == 1;
            String p = ph ? "arrow " : "spell ";
            cases.add(new Case(p + "v19 keep wall (13.0 m)", ph, new float[] {OcclusionTest.OX, OcclusionTest.OY, OcclusionTest.OZ}, OcclusionTest.DIR));
            cases.add(new Case(p + "o23 tree_alfar_large_04 (25.2 m)", ph, new float[] {-1477.9547f, 262.5286f, -6362.5396f}, new float[] {-0.13f, 0.00f, 0.99f}));
            cases.add(new Case(p + "o23 lightpole (14.4 m)", ph, new float[] {-1477.493f, 262.68765f, -6357.8164f}, new float[] {-0.88f, -0.01f, -0.47f}));
            cases.add(new Case(p + "o23 alfar_wall_big_03 (67.8 m)", ph, new float[] {-1458.3975f, 262.75882f, -6344.8154f}, new float[] {0.39f, 0.21f, -0.90f}));
        }
        // terrain targets near the owner's spot (deterministic search on TerrainHeight only - no static world touched)
        float[][] hills = findHills(terrain, -1470f, -6350f, 2);
        for (int k = 0; k < 2; k++) {
            boolean ph = k == 1;
            String p = ph ? "arrow " : "spell ";
            for (int i = 0; i < hills.length; i++) {
                float[] hl = hills[i];
                cases.add(new Case(p + "hillside #" + (i + 1) + " (horizontal, 1.6 m above the ground)", ph, new float[] {hl[0], hl[1] + 1.6f, hl[2]}, new float[] {hl[3], 0f, hl[4]}));
                cases.add(new Case(p + "hillside #" + (i + 1) + " fired 0.3 m BELOW the ground sample", ph, new float[] {hl[0], hl[1] - 0.3f, hl[2]}, new float[] {hl[3], 0f, hl[4]}));
            }
            float g = terrain.heightAt(-1470f, -6350f);
            cases.add(new Case(p + "ground 20 deg down in front", ph, new float[] {-1470f, g + 1.6f, -6350f}, new float[] {0.94f, -0.342f, 0f}));
        }

        NativeServices s = new NativeServices(sink, NativeServices.DATA_ROOT, false);
        SFGUID archer = new SFGUID(300, 50000, 29024), missile = new SFGUID(300, 15054, 29001);
        long t0 = System.nanoTime();
        double now = 0;
        s.sensors.tick(0.0);
        String[] rounds = {"FRESH (fired at t=0, nothing loaded)", "WARM (fired again 12 s later)"};
        Map<String, Object[]> table = new LinkedHashMap<String, Object[]>();
        for (int round = 0; round < 2; round++) {
            if (round == 1) { while ((now = (System.nanoTime() - t0) / 1e9) < 12.0) { s.sensors.tick(now); Thread.sleep(40); } }
            Map<Long, Case> byReq = new LinkedHashMap<Long, Case>();
            for (Case c : cases) {
                c.result = null;
                c.req = new SFGUID(0, 0, seq++);
                Object r = SelfTest.timer(c.physics ? "dc" : "jdj", missile, c.req, new SFVector3(c.o[0], c.o[1], c.o[2]), new SFVector3(c.d[0], c.d[1], c.d[2]), c.maxDist, c.line, archer);
                if (c.physics) {
                    Refl.set(r, "eV", Float.valueOf(c.speed)); Refl.set(r, "eU", Float.valueOf(c.mass)); Refl.set(r, "MaxVelocity", Float.valueOf(c.maxVel));
                    Refl.set(r, "eW", new SFVector3(0f, 0f, 0f));
                } else Refl.set(r, "jwz", Float.valueOf(c.speed));
                s.handle(r);
                byReq.put(c.req.getGUID(), c);
            }
            double start = (System.nanoTime() - t0) / 1e9;
            int open = cases.size();
            while (open > 0 && (now = (System.nanoTime() - t0) / 1e9) < start + 10.0) {
                s.sensors.tick(now);
                synchronized (responses) {
                    for (Object r : responses) {
                        String cn = r.getClass().getName();
                        if (!cn.equals("anr") && !cn.equals("ecr")) continue;
                        SFGUID pt = (SFGUID) Refl.getOr(r, "pt", null);
                        Case c = pt == null ? null : byReq.get(pt.getGUID());
                        if (c != null && c.result == null) { c.result = r; open--; }
                    }
                    responses.clear();
                }
                Thread.sleep(40);
            }
            for (Case c : cases) table.put(round + "|" + c.name, new Object[] {c.result});
        }
        System.out.println(Ground.report());
        System.out.println(s.shooter.report());

        // reference: own synchronous static world (the same data, everything loaded inline)
        dfhost.terrain.StaticWorld ref = new dfhost.terrain.StaticWorld(root, dfhost.terrain.StaticWorld.defaultTypeTable(root), 2048L << 20, false);
        for (Case c : cases) reference(c, ref, terrain);

        int[][] score = new int[2][3];
        for (int round = 0; round < 2; round++) {
            System.out.println();
            System.out.println("=== " + rounds[round]);
            for (Case c : cases) {
                Object r = table.get(round + "|" + c.name)[0];
                String got; float dist = Float.NaN; String verdict;
                if (r == null) { got = "no result"; verdict = "THROUGH"; }
                else {
                    boolean hit = Boolean.TRUE.equals(Refl.get(r, "aKQ"));
                    SFVector3 p = (SFVector3) Refl.get(r, "Position");
                    dist = (float) Math.sqrt(sq(p.x - c.o[0]) + sq(p.y - c.o[1]) + sq(p.z - c.o[2]));
                    got = hit ? String.format(Locale.ROOT, "hit at %.2f m", dist) : String.format(Locale.ROOT, "NO HIT (max distance, %.0f m)", dist);
                    if (!hit) verdict = "THROUGH";
                    else if (Float.isNaN(c.expect)) verdict = "UNKNOWN";
                    else if (Math.abs(dist - c.expect) <= 1.5f) verdict = "STOPS";
                    else verdict = dist > c.expect ? "THROUGH" : "SHORT";
                }
                score[round][verdict.equals("STOPS") ? 0 : verdict.equals("THROUGH") ? 1 : 2]++;
                System.out.println(String.format(Locale.ROOT, "%-8s %-62s expected %s, server %s", verdict, c.name, Float.isNaN(c.expect) ? "none" : String.format(Locale.ROOT, "%.2f m (%s)", c.expect, c.expectWhat), got));
            }
        }
        System.out.println();
        for (int round = 0; round < 2; round++)
            System.out.println(String.format(Locale.ROOT, "SUMMARY %s: %d/%d stop at the obstacle, %d pass through, %d other", rounds[round].substring(0, 5), score[round][0], cases.size(), score[round][1], score[round][2]));
        System.exit(0);
    }

    static float sq(float v) { return v * v; }

    /** Hill spots: {x, groundY, z, dirX, dirZ}: a horizontal shot from 1.6 m above the ground meets terrain rising >= 4 m within 8-40 m, and stays inside it for 10 m. */
    static float[][] findHills(dfhost.terrain.TerrainHeight t, float cx, float cz, int want) {
        Random rnd = new Random(20261022L);
        List<float[]> out = new ArrayList<float[]>();
        for (int tries = 0; tries < 20000 && out.size() < want; tries++) {
            float x = cx + (rnd.nextFloat() * 2 - 1) * 250f, z = cz + (rnd.nextFloat() * 2 - 1) * 250f;
            float g = t.heightAt(x, z);
            if (Float.isNaN(g)) continue;
            double a = rnd.nextDouble() * Math.PI * 2;
            float dx = (float) Math.cos(a), dz = (float) Math.sin(a), y = g + 1.6f;
            float enter = -1;
            boolean ok = true;
            for (float s = 0.5f; s <= 40f; s += 0.25f) {
                float h = t.heightAt(x + dx * s, z + dz * s);
                if (Float.isNaN(h)) { ok = false; break; }
                if (h > y) { enter = s; break; }
            }
            if (!ok || enter < 8f) continue;
            boolean inside = true;
            for (float s = enter + 0.5f; s <= enter + 10f; s += 0.5f) { float h = t.heightAt(x + dx * s, z + dz * s); if (Float.isNaN(h) || h < y + 0.3f) { inside = false; break; } }
            float h6 = t.heightAt(x + dx * (enter + 6f), z + dz * (enter + 6f));
            if (!inside || Float.isNaN(h6) || h6 < y + 4f) continue;
            out.add(new float[] {x, g, z, dx, dz});
            System.out.println(String.format(Locale.ROOT, "hill #%d: from [%.2f, %.2f, %.2f] dir [%.3f, 0, %.3f]: terrain rises above the shot at %.2f m (%.1f m higher 6 m further)", out.size(), x, g + 1.6f, z, dx, dz, enter, h6 - y));
        }
        return out.toArray(new float[0][]);
    }

    /** Reference impact (straight-line distance from the start) by stepping the trajectory in 0.1 m steps against a synchronous world. */
    static void reference(Case c, dfhost.terrain.StaticWorld w, dfhost.terrain.TerrainHeight t) {
        float px = c.o[0], py = c.o[1], pz = c.o[2];
        float startDepth = t.heightAt(px, pz) - py;           // > 0: the shot starts below the ground sample
        boolean above = startDepth <= 0f;
        float dtau = 0.1f / c.speed;
        for (float tau = dtau; tau < 10f; tau += dtau) {
            float nx, ny, nz;
            if (c.physics) {
                float g = ShooterService.GRAVITY * c.mass, t1 = c.maxVel / (2f * g);
                float drop = tau <= t1 ? g * tau * tau : g * t1 * t1 + c.maxVel * (tau - t1);
                nx = c.o[0] + c.d[0] * c.speed * tau; ny = c.o[1] + c.d[1] * c.speed * tau - drop; nz = c.o[2] + c.d[2] * c.speed * tau;
                if (Math.hypot(nx - c.o[0], nz - c.o[2]) > c.maxDist) break;
            } else {
                float len = c.speed * tau;
                if (len > c.maxDist) break;
                nx = c.o[0] + c.d[0] * len; ny = c.o[1] + c.d[1] * len; nz = c.o[2] + c.d[2] * len;
            }
            float ex = nx - px, ey = ny - py, ez = nz - pz, sl = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
            dfhost.terrain.StaticWorld.Hit h = w.raycast(px, py, pz, ex, ey, ez, sl, -1f, 1f, 0L);
            if (h != null) { set(c, h.x, h.y, h.z, "static " + h.object); return; }
            float tg = t.heightAt(nx, nz);
            if (!Float.isNaN(tg)) {
                if (ny >= tg) above = true;
                else if (above || tg - ny > startDepth + 0.25f) { set(c, nx, ny, nz, above ? "terrain" : "terrain (deeper than the start)"); return; }
            }
            px = nx; py = ny; pz = nz;
        }
    }

    static void set(Case c, float x, float y, float z, String what) {
        c.expect = (float) Math.sqrt(sq(x - c.o[0]) + sq(y - c.o[1]) + sq(z - c.o[2]));
        c.expectWhat = what;
    }
}
