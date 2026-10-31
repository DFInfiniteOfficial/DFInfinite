package dfhost.services;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * TEST ONLY - static occlusion through the real request paths (notes/static_occlusion.md), headless, real level data:
 * the keep wall human_keep_new_wall_01 of the starting city (v19, object at [5343.3, 220.2, -2599.3]; a ray from
 * [5328.3, 223.6, -2597.9] along [1, 0, -0.1] meets its face at t = 13.01), the roof of human_house_hovel_low_004
 * (227.12 at [5347.46, -2568.79]) and the deck of all_bridge_v1_premade_03 (220.73 at [5428.3, -2677.3], terrain 205.06).
 *
 *   java -Xmx4g -cp classes;test1048.jar dfhost.services.OcclusionTest      (cwd data\dev)
 */
public final class OcclusionTest {
    private OcclusionTest() {}

    static final float OX = 5328.3f, OY = 223.6f, OZ = -2597.9f;
    static final float[] DIR = norm(1f, 0f, -0.1f);
    static final float WALL_T = 13.01f;

    public static void main(String[] args) {
        if (System.getProperty("dfhost.log") == null) System.setProperty("dfhost.log", dfhost.Home.path("data/dfhost_occlusion_test.log"));
        final List<Object> responses = SelfTest.responses;
        NativeServices.Sink sink = new NativeServices.Sink() {
            public void resource(Object r) { }
            public void ai(Object r) { }
            public void response(Object r) { responses.add(r); }
        };
        NativeServices s = new NativeServices(sink, NativeServices.DATA_ROOT, false);
        try {
            run(s);
        } catch (Throwable e) {
            SelfTest.failures++;
            System.out.println("FAIL: test threw " + e);
            e.printStackTrace(System.out);
        }
        System.out.println(Ground.report());
        System.out.println(s.shooter.report());
        System.out.println(s.requests.typedReport());
        System.out.println((SelfTest.failures == 0 ? "OCCLUSION TEST PASSED" : "OCCLUSION TEST FAILED") + ": " + SelfTest.checks + " checks, " + SelfTest.failures + " failures");
        System.exit(SelfTest.failures == 0 ? 0 : 1);
    }

    static float[] norm(float x, float y, float z) { float n = (float) Math.sqrt(x * x + y * y + z * z); return new float[] {x / n, y / n, z / n}; }
    static SFVector3 along(float t, float dy) { return new SFVector3(OX + DIR[0] * t, OY + DIR[1] * t + dy, OZ + DIR[2] * t); }

    static void run(NativeServices s) {
        List<Object> responses = SelfTest.responses;
        dfhost.terrain.StaticWorld w = Ground.world();
        SelfTest.check("static world is up (" + (w == null ? "null" : w.typeSource) + ")", w != null);
        if (w == null) return;
        long t0 = System.currentTimeMillis();
        SelfTest.check("v19 loads through the background loader", w.tile("v19", 60000) != null);
        System.out.println("     v19 ready after " + (System.currentTimeMillis() - t0) + " ms");

        // ---- 1. the bare ray
        dfhost.terrain.StaticWorld.Hit h = Ground.staticRay(OX, OY, OZ, DIR[0], DIR[1], DIR[2], 30f, 0L);
        SelfTest.check("Ground.staticRay meets the keep wall at t=13.01 (" + h + ")", h != null && Math.abs(h.t - WALL_T) < 0.05f && h.object.startsWith("human_keep_new_wall_01"));

        // ---- 2. a straight shot (2308 jdj) at a monster BEHIND the wall stops at the wall
        SensorService ss = s.sensors;
        ShooterService sh = s.shooter;
        SFGUID missile = new SFGUID(300, 15054, 20001), archer = new SFGUID(300, 50000, 20024);
        SFGUID behind = new SFGUID(300, 1102200, 10003), front = new SFGUID(300, 1102201, 10003);
        ss.objectCreated(archer, archer, null, 100132, new SFVector3(OX, OY - 1.5f, OZ));
        ss.objectCreated(behind, behind, null, 102016, along(20f, -1.5f));
        sh.tick(0.0);
        responses.clear();
        Object jdj = SelfTest.timer("jdj", missile, new SFGUID(0, 0, 2001), new SFVector3(OX, OY, OZ), new SFVector3(DIR[0], DIR[1], DIR[2]), 200f, 1f, archer);
        Refl.set(jdj, "jwz", Float.valueOf(50f));
        SelfTest.take(s, jdj, true);
        SelfTest.one(responses, "jdj launch (6144 om)");
        for (int i = 1; i <= 20 && responses.isEmpty(); i++) sh.tick(0.05 * i);
        Object anr = SelfTest.one(responses, "jdj result");
        if (anr != null) {
            SFVector3 p = (SFVector3) Refl.get(anr, "Position");
            float t = (p.x - OX) * DIR[0] + (p.y - OY) * DIR[1] + (p.z - OZ) * DIR[2];
            SelfTest.eq("shot through the wall: HasHit", Boolean.TRUE, Refl.get(anr, "aKQ"));
            SelfTest.eq("shot through the wall: eQ = RESERVED_GUID (world hit, not the monster behind)", SFGUID.RESERVED_GUID, Refl.get(anr, "eQ"));
            SelfTest.check(String.format(Locale.ROOT, "shot through the wall: impact at the wall face, %.2f m along the line (wall 13.01)", t), Math.abs(t - (WALL_T - 0.01f)) < 0.05f);
        }
        // control: a monster IN FRONT of the wall is still hit
        ss.objectCreated(front, front, null, 102016, along(8f, -1.5f));
        Object jdj2 = SelfTest.timer("jdj", missile, new SFGUID(0, 0, 2002), new SFVector3(OX, OY, OZ), new SFVector3(DIR[0], DIR[1], DIR[2]), 200f, 1f, archer);
        Refl.set(jdj2, "jwz", Float.valueOf(50f));
        double base = 2.0;
        sh.tick(base);
        SelfTest.take(s, jdj2, true);
        SelfTest.one(responses, "jdj2 launch");
        for (int i = 1; i <= 20 && responses.isEmpty(); i++) sh.tick(base + 0.05 * i);
        Object anr2 = SelfTest.one(responses, "jdj2 result");
        if (anr2 != null) SelfTest.eq("control: a monster in front of the wall is hit (eQ = its owner)", front, Refl.get(anr2, "eQ"));

        // ---- 3. 2818 erM=2 line query: the object behind the wall is not returned, the one in front is
        Object dho = Refl.newInstance("dho");
        Refl.set(dho, "ada", archer); Refl.set(dho, "GUID", new SFGUID(0, 0, 2003));
        Refl.set(dho, "erM", Integer.valueOf(2));
        Refl.set(dho, "GS", new SFVector3(OX, OY - 1.5f, OZ));   // the character position (feet); LINE_EYE lifts the wall test
        Refl.set(dho, "Direction", new SFVector3(DIR[0], DIR[1], DIR[2]));
        Refl.set(dho, "Length", Float.valueOf(30f));
        // the line query compares object centres with the line at feet height: put both targets on it
        ss.objectMoved(behind, OX + DIR[0] * 20f, OY - 1.5f, OZ + DIR[2] * 20f, 0, 0, 0, 1);
        ss.objectMoved(front, OX + DIR[0] * 8f, OY - 1.5f, OZ + DIR[2] * 8f, 0, 0, 0, 1);
        responses.clear();
        SelfTest.take(s, dho, true);
        Object bpi = SelfTest.one(responses, "2818 line query");
        if (bpi != null) {
            SFGUID[] eng = (SFGUID[]) Refl.get(bpi, "cKp");
            boolean hasFront = false, hasBehind = false;
            for (SFGUID g : eng) { if (front.equals(g)) hasFront = true; if (behind.equals(g)) hasBehind = true; }
            SelfTest.check("2818 line query: object in front returned (" + java.util.Arrays.toString(eng) + ")", hasFront);
            SelfTest.check("2818 line query: object behind the wall NOT returned", !hasBehind);
        }

        // ---- 3b. [audit 3 W1-G / L2-13] an object with an invalid resource type (< 0; the house door of the client log) is never answered
        SFGUID door = new SFGUID(300, 1102202, 10003);
        ss.objectCreated(door, door, null, -1, new SFVector3(OX + DIR[0] * 5f, OY - 1.5f, OZ + DIR[2] * 5f));
        SelfTest.check("invalid-type object counted by the sensor index", ss.testInvalidTypeObjects() == 1);
        responses.clear();
        Object dho2 = Refl.newInstance("dho");
        Refl.set(dho2, "ada", archer); Refl.set(dho2, "GUID", new SFGUID(0, 0, 2004));
        Refl.set(dho2, "erM", Integer.valueOf(2));
        Refl.set(dho2, "GS", new SFVector3(OX, OY - 1.5f, OZ));
        Refl.set(dho2, "Direction", new SFVector3(DIR[0], DIR[1], DIR[2]));
        Refl.set(dho2, "Length", Float.valueOf(30f));
        SelfTest.take(s, dho2, true);
        Object bpi2 = SelfTest.one(responses, "2818 line query with a type -1 object on the line");
        if (bpi2 != null) {
            SFGUID[] eng = (SFGUID[]) Refl.get(bpi2, "cKp");
            int[] rts = (int[]) Refl.get(bpi2, "ResourceTypes");
            boolean hasDoor = false, hasFront = false, anyNeg = false;
            for (SFGUID g : eng) { if (door.equals(g)) hasDoor = true; if (front.equals(g)) hasFront = true; }
            for (int t : rts) if (t < 0) anyNeg = true;
            SelfTest.check("2818 line query: the type -1 object is NOT returned (" + java.util.Arrays.toString(eng) + ")", !hasDoor);
            SelfTest.check("2818 line query: no hit with ResourceType < 0 (" + java.util.Arrays.toString(rts) + ")", !anyNeg);
            SelfTest.check("2818 line query: the valid object in front is still returned", hasFront);
        }
        // the same object created again with its real type (r_House Door 103186) is a normal hit
        ss.objectCreated(door, door, null, 103186, new SFVector3(OX + DIR[0] * 5f, OY - 1.5f, OZ + DIR[2] * 5f));
        responses.clear();
        Object dho3 = Refl.newInstance("dho");   // a request instance already answered is dropped as a stale re-send
        Refl.set(dho3, "ada", archer); Refl.set(dho3, "GUID", new SFGUID(0, 0, 2005));
        Refl.set(dho3, "erM", Integer.valueOf(2));
        Refl.set(dho3, "GS", new SFVector3(OX, OY - 1.5f, OZ));
        Refl.set(dho3, "Direction", new SFVector3(DIR[0], DIR[1], DIR[2]));
        Refl.set(dho3, "Length", Float.valueOf(30f));
        SelfTest.take(s, dho3, true);
        Object bpi3 = SelfTest.one(responses, "2818 line query, door with its real type");
        if (bpi3 != null) {
            SFGUID[] eng = (SFGUID[]) Refl.get(bpi3, "cKp");
            int[] rts = (int[]) Refl.get(bpi3, "ResourceTypes");
            int at = -1;
            for (int i = 0; i < eng.length; i++) if (door.equals(eng[i])) at = i;
            SelfTest.check("2818 line query: the door with type 103186 is returned with that type", at >= 0 && rts[at] == 103186);
        }
        ss.objectRemoved(door);   // the later sections run without it

        // ---- 4. 2818 erM=1 ground probe onto the roof of the hovel (teleport landing)
        Object probe = Refl.newInstance("dho");
        Refl.set(probe, "ada", archer); Refl.set(probe, "GUID", new SFGUID(0, 0, 2004));
        Refl.set(probe, "erM", Integer.valueOf(1));
        Refl.set(probe, "GS", new SFVector3(5347.46f, 750f, -2568.79f));
        Refl.set(probe, "Direction", new SFVector3(0f, -1f, 0f));
        Refl.set(probe, "Length", Float.valueOf(1000f));
        responses.clear();
        SelfTest.take(s, probe, true);
        Object roof = SelfTest.one(responses, "2818 ground probe");
        if (roof != null) {
            SFVector3[] ks = (SFVector3[]) Refl.get(roof, "cKs");
            SelfTest.check("2818 ground probe lands on the roof (227.12; terrain 216.90): " + (ks == null || ks.length == 0 ? "none" : ks[0].toString()), ks != null && ks.length == 1 && Math.abs(ks[0].y - 227.12f) < 0.05f);
        }

        // ---- 5. 2823 line of sight through the wall: a hit at the wall
        Object line = Refl.newInstance("hud");
        Refl.set(line, "GS", new SFVector3(OX, OY, OZ)); Refl.set(line, "Direction", new SFVector3(DIR[0], DIR[1], DIR[2])); Refl.set(line, "Length", Float.valueOf(25f));
        Object lines = Array.newInstance(Refl.cls("hud"), 1);
        Array.set(lines, 0, line);
        Object gmb = Refl.newInstance("gmb");
        Refl.set(gmb, "ada", archer); Refl.set(gmb, "GUID", new SFGUID(0, 0, 2005));
        Refl.set(gmb, "hsC", lines);
        Refl.set(gmb, "hsD", new SFGUID[] { archer, front });   // [ai review LOS] as fzn.s sends {own body, target}: natively the looker's body is a hit at t=0, the monster at 8 m the closest hit otherwise
        responses.clear();
        SelfTest.take(s, gmb, true);
        Object cjl = SelfTest.one(responses, "2823 line of sight");
        if (cjl != null) {
            Object arr = Refl.get(cjl, "dGO");
            int n = arr == null ? 0 : Array.getLength(arr);
            float lb = n > 0 ? Refl.getFloat(Array.get(arr, 0), "lB") : -1;
            SelfTest.check("2823 line of sight: blocked at the wall (" + n + " hit, lB=" + lb + ")", n == 1 && Math.abs(lb - WALL_T) < 0.05f);
        }

        // ---- 5b. [ai review LOS 2026-10-23] the native line rules (LosService, notes/ai_review_2026-10-23.md section 8)
        if (LosService.NATIVE) losNative(s, archer, front);

        // ---- 6. walker: straight into the wall stops before it; at an angle it slides along it; never through
        SFGUID walker = new SFGUID(400, 1102300, 10003);
        float fy = Ground.heightAt(OX + DIR[0] * 10f, OZ + DIR[2] * 10f, 260f, 100f);
        ss.objectCreated(walker, walker, null, 102016, new SFVector3(OX + DIR[0] * 10f, fy, OZ + DIR[2] * 10f));
        ss.objectRotated(walker, 0, 0, 0, 1);
        SensorService.Obj o = ss.objectByEngine(walker);
        System.out.println(String.format(Locale.ROOT, "     walker starts at [%.2f, %.2f, %.2f], 3 m before the wall face", o.x, o.y, o.z));
        for (int i = 0; i < 40; i++) ss.walk(walker, new SFVector3(DIR[0], 0f, DIR[2]), 0.3f);
        float along = (o.x - OX) * DIR[0] + (o.z - OZ) * DIR[2];
        SelfTest.check(String.format(Locale.ROOT, "walker straight at the wall stops in front of it (%.2f m along the line, face at 13.01, radius %.1f)", along, Ground.WALK_RADIUS), along < WALL_T && along > WALL_T - 1.5f);
        float sx = o.x, sz = o.z;
        float[] slant = norm(DIR[0], 0f, DIR[2] + 0.8f);
        for (int i = 0; i < 40; i++) ss.walk(walker, new SFVector3(slant[0], 0f, slant[2]), 0.3f);
        float along2 = (o.x - OX) * DIR[0] + (o.z - OZ) * DIR[2];
        float moved = (float) Math.hypot(o.x - sx, o.z - sz);
        dfhost.terrain.StaticWorld.Hit back = Ground.staticRay(OX, o.y + 1f, OZ, o.x - OX, 0f, o.z - OZ, (float) Math.hypot(o.x - OX, o.z - OZ), 0L);
        SelfTest.check(String.format(Locale.ROOT, "walker at an angle slides along the wall (moved %.2f m, still %.2f m along the normal line; %s)", moved, along2, back == null ? "no wall between start and walker" : "a wall between: " + back.object),
                moved > 2f && along2 < WALL_T + 0.5f);

        // ---- 7. walker on the bridge deck stays on the deck (the terrain is 15 m below, outside the 8 m ground window)
        SFGUID bw = new SFGUID(400, 1102301, 10003);
        ss.objectCreated(bw, bw, null, 102016, new SFVector3(5428.3f, 220.73f, -2677.3f));
        ss.objectRotated(bw, 0, 0, 0, 1);
        SensorService.Obj b = ss.objectByEngine(bw);
        int movedOk = 0;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        float[][] dirs = { {1, 0}, {-1, 0}, {0, 1}, {0, -1} };
        for (float[] d : dirs) {
            if (ss.walk(bw, new SFVector3(d[0], 0f, d[1]), 0.5f)) movedOk++;
            minY = Math.min(minY, b.y); maxY = Math.max(maxY, b.y);
        }
        SelfTest.check(String.format(Locale.ROOT, "walker on the bridge deck moves (%d/4 steps) and stays on it (y %.2f..%.2f, deck 220.73)", movedOk, minY, maxY), movedOk >= 2 && minY > 219.5f && maxY < 222f);

        // ---- 8. cost of the walker step in the town (2 wall rays + static floor + terrain)
        int n = 50000;
        long ns0 = System.nanoTime();
        int blocked = 0;
        java.util.Random rnd = new java.util.Random(7);
        for (int i = 0; i < n; i++) {
            float x = 5300 + rnd.nextFloat() * 150, z = -2650 + rnd.nextFloat() * 150;
            double a = rnd.nextDouble() * Math.PI * 2;
            float[] st = Ground.walkStep(x, 217f, z, x + 0.3f * (float) Math.cos(a), z + 0.3f * (float) Math.sin(a));
            if (st == null) blocked++;
            Ground.heightAt(st == null ? x : st[0], st == null ? z : st[1], 219f, 8f, 217.6f);
        }
        long ns = System.nanoTime() - ns0;
        System.out.println(String.format(Locale.ROOT, "PERF walker step (walkStep + ground with static floors) in the v19 town: %.2f us/step (%d steps, %d fully blocked)", ns / 1000.0 / n, n, blocked));
    }

    // ------------------------------------------------------------------ [ai review LOS 2026-10-23]
    static Object gmb(SFGUID ada, int id, int flags, SFGUID[] ignore, float[]... lines) {
        Object arr = Array.newInstance(Refl.cls("hud"), lines.length);
        for (int i = 0; i < lines.length; i++) {
            float[] l = lines[i];
            Object line = Refl.newInstance("hud");
            Refl.set(line, "GS", new SFVector3(l[0], l[1], l[2])); Refl.set(line, "Direction", new SFVector3(l[3], l[4], l[5])); Refl.set(line, "Length", Float.valueOf(l[6]));
            Array.set(arr, i, line);
        }
        Object g = Refl.newInstance("gmb");
        Refl.set(g, "ada", ada); Refl.set(g, "GUID", new SFGUID(0, 0, id));
        Refl.set(g, "hsC", arr); Refl.set(g, "hsB", Integer.valueOf(flags));
        if (ignore != null) Refl.set(g, "hsD", ignore);
        return g;
    }

    static Object[] ask(NativeServices s, Object g, String what) {
        List<Object> responses = SelfTest.responses;
        responses.clear();
        SelfTest.take(s, g, true);
        Object cjl = SelfTest.one(responses, what);
        if (cjl == null) return new Object[0];
        Object arr = Refl.get(cjl, "dGO");
        int n = arr == null ? 0 : Array.getLength(arr);
        Object[] out = new Object[n];
        for (int i = 0; i < n; i++) out[i] = Array.get(arr, i);
        return out;
    }

    static String desc(Object[] hits) {
        StringBuilder b = new StringBuilder();
        for (Object h : hits) b.append(String.format(Locale.ROOT, " [line %d t=%.2f type=%d mF=%s]", Refl.getInt(h, "eGh"), Refl.getFloat(h, "lB"), Refl.getInt(h, "ResourceType"), Refl.get(h, "mF")));
        return hits.length + " hit(s)" + b;
    }

    static void losNative(NativeServices s, SFGUID archer, SFGUID front) {
        float[] wallLine = { OX, OY, OZ, DIR[0], DIR[1], DIR[2], 25f };
        // the monster `front` stands 8 m along the line (feet OY-1.5, body 1.83 m: the line at OY crosses it)
        s.sensors.objectMoved(front, OX + DIR[0] * 8f, OY - 1.5f, OZ + DIR[2] * 8f, 0, 0, 0, 1);
        Object[] h = ask(s, gmb(archer, 3001, 13, new SFGUID[] { archer, new SFGUID(300, 1, 1) }, wallLine), "2823 body in front of the wall");
        SelfTest.check("2823 flags 13: only the CLOSEST hit, the body in front (not the wall behind it): " + desc(h),
                h.length == 1 && front.equals(Refl.get(h[0], "mF")) && Refl.getFloat(h[0], "lB") < 8f && Refl.getInt(h[0], "ResourceType") == 102016);
        h = ask(s, gmb(archer, 3002, 13, new SFGUID[] { archer, front }, wallLine), "2823 body ignored");
        SelfTest.check("2823 ignore list hsD honoured: the ignored body is skipped, the wall is the hit (13.01, RESERVED_GUID, r_Terrain): " + desc(h),
                h.length == 1 && Math.abs(Refl.getFloat(h[0], "lB") - WALL_T) < 0.05f && SFGUID.RESERVED_GUID.equals(Refl.get(h[0], "mF")) && Refl.getInt(h[0], "ResourceType") == 103404);
        h = ask(s, gmb(archer, 3003, 30, new SFGUID[0], wallLine), "2823 all hits");
        boolean body = false, wall = false;
        for (Object x : h) { if (front.equals(Refl.get(x, "mF"))) body = true; if (Math.abs(Refl.getFloat(x, "lB") - WALL_T) < 0.05f) wall = true; }
        SelfTest.check("2823 flags 30 (0x2 all hits): body AND wall face (and the faces behind) come back: " + desc(h), h.length >= 2 && body && wall);
        h = ask(s, gmb(archer, 3004, 13, null, new float[] { OX, OY, OZ, DIR[0] * 2f, DIR[1] * 2f, DIR[2] * 2f, 25f }), "2823 non-unit line");
        SelfTest.check("2823 a line that is NOT unit is skipped (native: no test, no hit): " + desc(h), h.length == 0);
        h = ask(s, gmb(archer, 3005, 13, new SFGUID[] { archer, front }, wallLine, new float[] { OX, OY, OZ, DIR[0], DIR[1], DIR[2], 5f }), "2823 two lines");
        SelfTest.check("2823 two lines: eGh is the line index (line 0 at the wall, line 1 clear): " + desc(h), h.length == 1 && Refl.getInt(h[0], "eGh") == 0);
        s.sensors.objectMoved(front, OX + DIR[0] * 40f, OY - 1.5f, OZ + DIR[2] * 40f, 0, 0, 0, 1);   // out of the way again

        // exact terrain: a slanted line into open ground, against a 0.01 m reference march of the terrain height
        float[] spot = null;
        float[] d = norm(0.9f, -0.3f, 0f);
        for (float x = 5380f; x <= 5560f && spot == null; x += 12f) {
            for (float z = -3360f; z <= -3200f && spot == null; z += 12f) {
                float g = Ground.terrainHeight(x, z);
                if (Float.isNaN(g)) continue;
                if (Ground.staticRay(x, g + 6f, z, d[0], d[1], d[2], 80f, 3000L) != null) continue;   // no placed geometry on the way
                spot = new float[] { x, g + 6f, z };
            }
        }
        SelfTest.check("found an open slope spot for the exact terrain check", spot != null);
        if (spot != null) {
            float ref = -1f;
            for (float t = 0f; t < 80f; t += 0.01f) {
                float g = Ground.terrainHeight(spot[0] + d[0] * t, spot[2] + d[2] * t);
                if (!Float.isNaN(g) && spot[1] + d[1] * t <= g) { ref = t; break; }
            }
            h = ask(s, gmb(archer, 3006, 13 | 16, null, new float[] { spot[0], spot[1], spot[2], d[0], d[1], d[2], 80f }), "2823 terrain");
            float t = h.length > 0 ? Refl.getFloat(h[0], "lB") : -1f;
            SelfTest.check(String.format(Locale.ROOT, "2823 exact terrain: the line meets the ground at t=%.2f (reference march %.2f) from [%.1f,%.1f,%.1f], RESERVED_GUID / r_Terrain", t, ref, spot[0], spot[1], spot[2]),
                    h.length == 1 && ref > 0f && Math.abs(t - ref) < 0.05f && SFGUID.RESERVED_GUID.equals(Refl.get(h[0], "bT")) && Refl.getInt(h[0], "ResourceType") == 103404);
        }
        // liquids: hit unless 0x10
        float[] wet = null;
        for (float x = 5000f; x <= 6000f && wet == null; x += 16f) {
            for (float z = -3600f; z <= -2200f && wet == null; z += 16f) {
                float w = Ground.liquidHeight(x, z), g = Ground.terrainHeight(x, z);
                if (!Float.isNaN(w) && !Float.isNaN(g) && w > g + 1f && Ground.staticRay(x, w + 5f, z, 0f, -1f, 0f, 20f, 3000L) == null) wet = new float[] { x, w, z, g };
            }
        }
        if (wet == null) { System.out.println("     (no liquid surface found around v19/v20: liquid check skipped)"); return; }
        h = ask(s, gmb(archer, 3007, 13, null, new float[] { wet[0], wet[1] + 5f, wet[2], 0f, -1f, 0f, 40f }), "2823 liquid");
        SelfTest.check(String.format(Locale.ROOT, "2823 without 0x10: a down line stops on the liquid surface (%.2f, r_Water): %s", wet[1], desc(h)),
                h.length == 1 && Math.abs(Refl.getFloat(h[0], "lB") - 5f) < 0.05f && Refl.getInt(h[0], "ResourceType") == 101864);
        h = ask(s, gmb(archer, 3008, 13 | 16, null, new float[] { wet[0], wet[1] + 5f, wet[2], 0f, -1f, 0f, 40f }), "2823 liquid off");
        SelfTest.check(String.format(Locale.ROOT, "2823 with 0x10 (fzn.h, monster cannot swim): the line goes through the water to the bottom (%.2f): %s", wet[3], desc(h)),
                h.length == 1 && Math.abs(Refl.getFloat(h[0], "lB") - (wet[1] + 5f - wet[3])) < 0.05f && Refl.getInt(h[0], "ResourceType") == 103404);
    }
}
