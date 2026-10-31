package dfhost.services;

import java.util.ArrayList;
import java.util.List;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * [faithful melee 2026-10-29] TEST ONLY, headless (no sockets, no client): the decisions of the faithful melee switch against
 * the real data (actor_collision.bin, the Alfar / troll / dragon schemes, the human clan wall's AABB-tree scheme).
 * <pre>
 * java -Ddfhost.melee.faithful=true -Ddfhost.staticWorld=false -Ddfhost.disc.actorCollision=...\actor_collision.bin -cp classes;test1048.jar dfhost.services.MeleeFaithfulTest
 * </pre>
 * Every check prints PASS / FAIL with the numbers; the exit code is the number of failures.
 */
public final class MeleeFaithfulTest {
    static int checks, failed;
    static void check(boolean ok, String label) { checks++; if (!ok) failed++; System.out.println((ok ? "PASS " : "FAIL ") + label); }
    static final int ALFAR = 6912, TROLL = 990001, DRAGON = 102715, WALL = 101446, BIG_UNKNOWN = 990002;
    static NativeServices s; static DiscService disc; static int next = 20000;
    static final List<Object> responses = new ArrayList<Object>();

    /** yaw (radians) of a body facing the world direction (dx, dz): bodies face local (0,0,-1). */
    static float[] facing(float dx, float dz) { float yaw = (float) Math.atan2(-dx, -dz); return new float[] {0, (float) Math.sin(yaw / 2), 0, (float) Math.cos(yaw / 2)}; }
    static SFGUID body(int type, String model, float x, float y, float z, float fdx, float fdz) {
        SFGUID g = new SFGUID(300, 50001 + next, 10024); next++;
        s.sensors.objectCreated(g, g, g, type, new SFVector3(x, y, z));
        if (model != null) s.sensors.objectModel(g, model);
        float[] q = facing(fdx, fdz); s.sensors.objectRotated(g, q[0], q[1], q[2], q[3]);
        return g;
    }
    static void remove(SFGUID g) { s.sensors.objectRemoved(g); }
    /** A disc request from an attacker whose eye is at (x, y, z), aiming along (dx, dy, dz); vertical = the T alternative attack. */
    static Object swing(float x, float y, float z, float dx, float dy, float dz, float reach, float arcDeg, boolean vertical) {
        Object r = Refl.newInstance("lou"); Refl.set(r, "ada", new SFGUID(300, 49999, 12000));
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz); dx /= n; dy /= n; dz /= n;
        // ksp.aEU: rot*(0,0,1) = aim, normal rot*(0,1,0) or rot*(1,0,0) with the alternative attack (jei.cy: pitch, yaw)
        float yaw = (float) Math.atan2(dx, dz), pitch = (float) -Math.asin(dy);
        SFVector3 up = new SFVector3((float) (Math.sin(pitch) * Math.sin(yaw)), (float) Math.cos(pitch), (float) (Math.sin(pitch) * Math.cos(yaw)));
        SFVector3 right = new SFVector3((float) Math.cos(yaw), 0, (float) -Math.sin(yaw));
        Refl.set(r, "lpx", new SFVector3(x, y, z)); Refl.set(r, "lpy", new SFVector3(dx, dy, dz)); Refl.set(r, "dvV", vertical ? right : up);
        Refl.set(r, "dpc", reach); Refl.set(r, "liF", (float) Math.toRadians(arcDeg)); Refl.set(r, "lpz", 10); Refl.set(r, "glW", 30);
        return r;
    }
    static List<DiscService.Hit> cast(Object r) { return disc.cast(r); }
    static DiscService.Hit hitOn(List<DiscService.Hit> hits, SFGUID g) { for (DiscService.Hit h : hits) if (h.engine.equals(g)) return h; return null; }
    static String f(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }

    public static void main(String[] args) throws Exception {
        s = new NativeServices(new NativeServices.Sink() { public void response(Object o) { responses.add(o); } public void resource(Object o) {} public void ai(Object o) {} }, NativeServices.DATA_ROOT, false);
        disc = new DiscService(s);
        check(RequestService.MELEE_FAITHFUL && RequestService.DISC_RAY_FAN, "switch: dfhost.melee.faithful=true implies the ray fan");
        int n = disc.loaded(); check(n == 671, "actor_collision.bin loaded " + n + " authored body schemes from " + DiscService.ACTOR_COLLISION);

        // ---------------- 1. hit-location decisions (pure functions)
        float[] q0 = facing(0, -1);   // facing world -Z (identity)
        check(DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, 0, 1.5f, -2, DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 0, "disc: attacker in front -> FRONT");
        check(DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, 0, 1.5f, 2, DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 1, "disc: attacker directly behind -> BACK");
        float a59 = (float) Math.toRadians(59), a61 = (float) Math.toRadians(61);
        check(DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, 2 * (float) Math.sin(a59), 0, 2 * (float) Math.cos(a59), DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 1, "disc: attacker 59 deg off directly behind -> BACK");
        check(DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, 2 * (float) Math.sin(a61), 0, 2 * (float) Math.cos(a61), DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 0, "disc: attacker 61 deg off directly behind -> FRONT");
        float[] q90 = facing(1, 0);   // facing +X
        check(DiscService.location(q90[0], q90[1], q90[2], q90[3], 5, 0, 5, 3, 0, 5, DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 1
            && DiscService.location(q90[0], q90[1], q90[2], q90[3], 5, 0, 5, 7, 0, 5, DiscService.DISC_FRONT, DiscService.DISC_FRONT) == 0, "disc: target turned to +X: attacker at -X BACK, at +X FRONT");
        float b78 = (float) Math.toRadians(180 - 78), b90 = (float) Math.toRadians(90), b102 = (float) Math.toRadians(180 - 102);
        check(DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, (float) Math.sin(b78), 0, (float) Math.cos(b78), DiscService.LINE_FRONT, DiscService.LINE_BACK) == 0
            && DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, (float) Math.sin(b90), 0, (float) Math.cos(b90), DiscService.LINE_FRONT, DiscService.LINE_BACK) == -1
            && DiscService.location(q0[0], q0[1], q0[2], q0[3], 0, 0, 0, (float) Math.sin(b102), 0, (float) Math.cos(b102), DiscService.LINE_FRONT, DiscService.LINE_BACK) == 1,
            "line/sphere rule: point 78 deg from forward FRONT, 90 deg none (side band), 102 deg BACK");
        check(DiscService.missileLocation(q0[0], q0[1], q0[2], q0[3], 0, 0, 1) == 0 && DiscService.missileLocation(q0[0], q0[1], q0[2], q0[3], 0, 0, -1) == 1,
            "missile rule: shot into the face FRONT, shot along the target's facing (from behind) BACK");

        // ---------------- 2. per-weapon reach / arc against an authored Alfar body (surface distance measured first)
        float gx = 90000f, gy = 100f, gz = 90000f;   // off the map: no terrain tile, so only bodies and structures stop the rays
        float ey = gy + 1.5f;
        SFGUID t = body(ALFAR, "animations/alfar_m.xml", gx, gy, gz, 1, 0);
        List<DiscService.Hit> dbg = cast(swing(gx, ey, gz + 6, 0, 0, -1, 20, 1, false));
        float surf = hitOn(dbg, t).distance;   // centre 6 m ahead
        float body = 6 - surf;   // horizontal depth of the surface in front of the centre (= sphere radius at eye height)
        check(body > 0.2f && body < 0.6f, "Alfar surface " + f(body) + " m in front of its centre at eye height");
        float[][] weapons = {{1.9f, 45}, {2.0742986f, 60}, {2.35f, 60}, {2.5f, 90}};
        String[] wn = {"axe 1.9/45", "sword 2.0+Alfar/60", "greataxe 2.35/60", "polearm 2.5/90"};
        float[] dists = {1.95f, 2.2f};   // 10 rays: the polearm's 90 deg fan has 10 deg gaps, so dead centre is never an exact ray
        boolean[][] expect = {{false, false}, {true, false}, {true, true}, {true, true}};
        for (int di = 0; di < dists.length; di++) for (int w = 0; w < 4; w++) {
            float c = dists[di] + body; boolean hit = hitOn(cast(swing(gx, ey, gz + c, 0, 0, -1, weapons[w][0], weapons[w][1], false)), t) != null;
            check(hit == expect[w][di], wn[w] + " vs body surface " + f(dists[di]) + " m straight ahead: " + (hit ? "hit" : "miss"));
        }
        // off-centre: target 1.6 m away at 50 deg from the aim: 60 deg arcs (half 30) miss, the polearm's 90 (half 45) hits
        float th = (float) Math.toRadians(50), r16 = 1.6f;
        float ax = gx - r16 * (float) Math.sin(th), az = gz + r16 * (float) Math.cos(th);
        boolean swordOff = hitOn(cast(swing(ax, ey, az, 0, 0, -1, 2.0742986f, 60, false)), t) != null, poleOff = hitOn(cast(swing(ax, ey, az, 0, 0, -1, 2.5f, 90, false)), t) != null;
        check(!swordOff && poleOff, "50 deg off the aim at 1.6 m: sword (60 deg fan) " + (swordOff ? "hit" : "miss") + ", polearm (90 deg fan) " + (poleOff ? "hit" : "miss") + " (the sector stand-in doubled both arcs and hit with either)");
        // the vertical swing (T) and looking down: a body 0.7 m lower (on a slope) is missed by a level horizontal fan
        float lowY = gy - 0.7f; SFGUID low = body(ALFAR, "animations/alfar_m.xml", gx + 30, lowY, gz, 1, 0);
        boolean level = hitOn(cast(swing(gx + 30, ey, gz + 1.6f, 0, 0, -1, 2.0742986f, 60, false)), low) != null;
        boolean vert = hitOn(cast(swing(gx + 30, ey, gz + 1.6f, 0, 0, -1, 2.0742986f, 60, true)), low) != null;
        boolean down = hitOn(cast(swing(gx + 30, ey, gz + 1.6f, 0, -0.45f, -1, 2.0742986f, 60, false)), low) != null;
        check(!level && vert && down, "body 0.7 m lower at 1.6 m: level swing " + (level ? "hit" : "miss") + ", vertical swing (T) " + (vert ? "hit" : "miss") + ", looking down " + (down ? "hit" : "miss"));
        remove(low);

        // ---------------- 3. front / back of the disc against the authored body (the target faces +X)
        DiscService.Hit front = hitOn(cast(swing(gx + 1.2f, ey, gz, -1, 0, 0, 2.0742986f, 60, false)), t);
        DiscService.Hit back = hitOn(cast(swing(gx - 1.2f, ey, gz, 1, 0, 0, 2.0742986f, 60, false)), t);
        check(front != null && front.location == 0, "swing from in front of the target -> FRONT (" + (front == null ? "miss" : front.location) + ")");
        check(back != null && back.location == 1, "swing from behind the target -> BACK (" + (back == null ? "miss" : back.location) + ") = x1.4, x1.35 through a parry (jzj)");
        remove(t);

        // ---------------- 4. bunched group: 12 bodies in a fan, nearer bodies shield the ones behind them, at most 10 targets
        List<SFGUID> group = new ArrayList<SFGUID>(); float bx = gx + 60;
        for (int i = 0; i < 12; i++) { float an = (float) Math.toRadians(-44 + 8 * i); group.add(body(ALFAR, "animations/alfar_m.xml", bx + 1.6f * (float) Math.sin(an), gy, gz - 1.6f * (float) Math.cos(an), 0, 1)); }
        List<DiscService.Hit> gh = cast(swing(bx, ey, gz, 0, 0, -1, 2.5f, 90, false));
        check(gh.size() >= 3 && gh.size() <= 10, "polearm swing into 12 bunched bodies (shoulder to shoulder at 1.6 m): " + gh.size() + " distinct targets (one body per ray, overlapping neighbours take the ray)");
        for (SFGUID g : group) remove(g); group.clear();
        // the 10-ray cap: 12 bodies 7 m out, 10 of them exactly on the 10 rays of a 90 deg fan, 2 between rays at the edges
        for (int i = 0; i < 12; i++) { float an = (float) Math.toRadians(i < 10 ? -45 + 10 * i : (i == 10 ? -49 : 49)); group.add(body(ALFAR, "animations/alfar_m.xml", bx + 7 * (float) Math.sin(an), gy, gz - 7 * (float) Math.cos(an), 0, 1)); }
        List<DiscService.Hit> cap = cast(swing(bx, ey, gz, 0, 0, -1, 8f, 90, false));
        check(cap.size() == 10, "12 bodies in reach of a 90 deg / 8 m fan: " + cap.size() + " targets (cap = 10 rays)");
        SFGUID shield = body(ALFAR, "animations/alfar_m.xml", bx + 30, gy, gz - 1.0f, 0, 1), behind = body(ALFAR, "animations/alfar_m.xml", bx + 30, gy, gz - 1.9f, 0, 1);
        List<DiscService.Hit> sh = cast(swing(bx + 30, ey, gz, 0, 0, -1, 2.5f, 60, false));
        check(hitOn(sh, shield) != null && hitOn(sh, behind) == null, "body directly behind a nearer body is shielded (" + sh.size() + " target)");
        for (SFGUID g : group) remove(g); remove(shield); remove(behind);

        // ---------------- 5. large monsters: authored dragon sphere (r 6 m) touched at its surface; unknown big body -> fallback capsule
        float dx0 = gx + 120;
        SFGUID dragon = body(DRAGON, "animations/dragon_desert.xml", dx0, gy, gz, 0, 1);
        DiscService.Hit dh = hitOn(cast(swing(dx0, gy + 1.5f, gz + 7.8f, 0, 0, -1, 2.0742986f, 60, false)), dragon);
        check(dh != null && "scheme".equals(dh.kind), "dragon (6 m sphere) hit by a sword from 7.8 m off its centre (the sector test needed <= 2.57 m to the centre): " + (dh == null ? "miss" : f(dh.distance) + " m"));
        remove(dragon);
        SFGUID unknown = body(BIG_UNKNOWN, "animations/no_such_monster.xml", dx0 + 20, gy, gz, 0, 1);
        DiscService.Hit uh = hitOn(cast(swing(dx0 + 20, ey, gz + 1.6f, 0, 0, -1, 2.0742986f, 60, false)), unknown);
        check(uh != null && "fallback".equals(uh.kind) && uh.location == 0, "body without an authored scheme: fallback capsule hit (" + (uh == null ? "miss" : uh.kind + ", location " + uh.location) + ")");
        remove(unknown);

        // ---------------- 6. structures: the human clan wall (AABB-tree scheme), its occlusion, and the monster target filter mask
        float wx = gx + 200;
        SFGUID wall = new SFGUID(300, 44000, 10001); s.sensors.objectCreated(wall, wall, wall, WALL, new SFVector3(wx, gy, gz));
        s.sensors.objectModel(wall, "building//all//clan_cities//human_clan_cities//clan_building_human_wall_01_a.xml");
        // the wall runs along local X (box -10.6..10.6 x -2.2..4.5): find its +Z face at monster chest height, then swing from 2 m
        DiscService.Hit probe = hitOn(cast(swing(wx + 3, gy + 1.2f, gz + 15, 0, 0, -1, 20f, 1, false)), wall);
        float face = probe == null ? 4.5f : 15 - probe.distance;
        check(probe != null, "wall face found " + f(face) + " m in front of the wall origin (" + (probe == null ? "-" : probe.kind) + ")");
        Object ms = swing(wx + 3, gy + 1.2f, gz + face + 2.0f, 0, 0, -1, 3.0f, 45, false);
        DiscService.Hit wh = hitOn(cast(ms), wall);
        check(wh != null && wh.kind.startsWith("structure") && wh.location == -1, "monster (Medium natural weapon 3.0 m / 45 deg) swing at a clan wall 2 m away: " + (wh == null ? "miss" : wh.kind + " at " + f(wh.distance) + " m, location none"));
        SFGUID inside = body(ALFAR, "animations/alfar_m.xml", wx + 3, gy, gz + face - 1.3f, 0, 1);   // a body behind the wall face
        List<DiscService.Hit> wb = cast(swing(wx + 3, gy + 1.5f, gz + face + 1.2f, 0, 0, -1, 4.0f, 30, false));
        check(hitOn(wb, wall) != null && hitOn(wb, inside) == null, "body behind the wall face is shielded by the wall (" + wb.size() + " target)");
        remove(inside);
        Refl.set(ms, "glW", -38849);
        check(hitOn(cast(ms), wall) == null, "with Enable Monster Target Filtering (glW -38849, statics masked) the wall is not a target, as native");
        float qy = (float) Math.sin(Math.PI / 4), qw = (float) Math.cos(Math.PI / 4); s.sensors.objectRotated(wall, 0, qy, 0, qw);   // wall turned 90 deg: now along world Z
        DiscService.Hit wr = hitOn(cast(swing(wx + face + 2.0f, gy + 1.2f, gz - 3, -1, 0, 0, 3.0f, 45, false)), wall);
        check(wr != null, "the same wall rotated 90 deg (spawn rotation) is hit from its new side: " + (wr == null ? "miss" : f(wr.distance) + " m"));

        // ---------------- 7. line (2818, power attacks) and sphere (2819, whirlwind / mount attack / splash) answers report BACK
        SFGUID v = body(ALFAR, "animations/alfar_m.xml", gx + 300, gy, gz, 1, 0);   // faces +X
        Object line = Refl.newInstance("dho"); Refl.set(line, "ada", new SFGUID(300, 49999, 12000));
        Refl.set(line, "GS", new SFVector3(gx + 300 - 1.5f, gy, gz)); Refl.set(line, "Direction", new SFVector3(1, 0, 0)); Refl.set(line, "Length", 2.5f);
        Refl.set(line, "erM", 2); Refl.set(line, "erN", 4);
        int lb = answer(line, 2818, v), lf;
        Refl.set(line, "GS", new SFVector3(gx + 300 + 1.5f, gy, gz)); Refl.set(line, "Direction", new SFVector3(-1, 0, 0));
        lf = answer(line, 2818, v);
        check(lb == 1 && lf == 0, "power attack line (2818) from behind -> " + lb + " (BACK), from the front -> " + lf + " (FRONT); live: always 0");
        Object sp = Refl.newInstance("czo"); Refl.set(sp, "ada", new SFGUID(300, 49999, 12000));
        Refl.set(sp, "eiH", new SFVector3(gx + 300 - 1.5f, gy + 1, gz)); Refl.set(sp, "SphereRadius", 2.5f);
        int sb = answer(sp, 2819, v);
        Refl.set(sp, "eiH", new SFVector3(gx + 300, gy + 1, gz + 1.5f));
        int ss = answer(sp, 2819, v);
        check(sb == 1 && ss == -1, "sphere (2819 whirlwind / splash) centred behind -> " + sb + " (BACK), at the side -> " + ss + " (none)");
        System.out.println(disc.report());
        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed);
    }
    /** Sends a 2818 / 2819 request through RequestService and returns the hit location the answer gives the body g (-9 = not in it). */
    static int answer(Object req, int type, SFGUID g) {
        try { Refl.set(req, "jsf", type); } catch (Throwable ignored) { }
        responses.clear(); s.requests.handle(req, new NativeServices.Stat());
        for (Object r : responses) {
            SFGUID[] eng = (SFGUID[]) Refl.getOr(r, "cKp", null); int[] hl = (int[]) Refl.getOr(r, "cKu", null);
            if (eng != null && hl != null) for (int i = 0; i < eng.length; i++) if (g.equals(eng[i])) return hl[i];
        }
        return -9;
    }
}
