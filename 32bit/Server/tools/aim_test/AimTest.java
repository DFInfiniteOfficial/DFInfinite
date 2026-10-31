// Headless tests of third-person aiming (Source/notes/third_person_aim.md), 2026-10-22.
// Runs on the bundled JRE 1.6 with Source/override_ui + Build/All/test1048.jar on the class path:
//   bash Source/tools/aim_test.sh
// Part 1 checks the pure math (DfAimMath); part 2 checks it against the game's own quaternion class (jei: the
// Euler constructor, jei.cy, jei.cx) - the exact calls DfAim.aim makes; part 2b the over-the-shoulder camera (both
// shoulders, three offsets, FOV 60/90/120, near/mid/far/ground targets, walls, cover); part 3 the option logic.
// Exit 1 on any failure.
import spenefett.util.SFVector3;

public class AimTest {
    static int pass, fail;

    static void ok(boolean c, String what) {
        if (c) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL " + what);
        }
    }

    static double[] v(double x, double y, double z) {
        return new double[]{x, y, z};
    }

    /** a list of hit distances */
    static double[] h(double... d) {
        return d;
    }

    static double[] add(double[] a, double[] b, double s) {
        return v(a[0] + b[0] * s, a[1] + b[1] * s, a[2] + b[2] * s);
    }

    static double dist(double[] a, double[] b) {
        return DfAimMath.len(DfAimMath.sub(a, b));
    }

    /** distance from point p to the ray o + d t (t >= 0) */
    static double rayMiss(double[] o, double[] d, double[] p) {
        double[] n = DfAimMath.norm(d);
        double t = Math.max(0, DfAimMath.dot(DfAimMath.sub(p, o), n));
        return dist(add(o, n, t), p);
    }

    /** part 2b: the over-the-shoulder camera */
    static void shoulderTests() {
            // right vector: horizontal, perpendicular to forward, +X for forward +Z (left-handed D3D, +Y up)
            double[] r0 = DfShoulderMath.right(v(0, 0, 1));
            ok(Math.abs(r0[0] - 1) < 1e-9 && Math.abs(r0[2]) < 1e-9, "right of +Z is +X");
            for (double yaw = -3.0; yaw <= 3.0; yaw += 0.75) {
                jei q = new jei(-0.3f, (float) yaw, 0.0f);
                SFVector3 fq = q.cx(new SFVector3(0.0f, 0.0f, 1.0f));
                SFVector3 rq = q.cx(new SFVector3(1.0f, 0.0f, 0.0f));   // the camera's own local +X
                double[] r = DfShoulderMath.right(v(fq.x, fq.y, fq.z));
                double[] rqh = DfAimMath.norm(v(rq.x, 0, rq.z));
                ok(DfAimMath.angleDeg(r, rqh) < 0.05, "right() = the camera's local +X on the ground, yaw " + yaw);
            }
            // blend: ~0.2 s in at 60 fps, frame-rate independent
            double s = 0;
            for (int i = 0; i < 12; i++) s = DfShoulderMath.blend(s, 0.65, 1.0 / 60);
            ok(s > 0.65 * 0.94, "blend in: 95 % after 0.2 s at 60 fps (" + s + ")");
            double s2 = 0;
            for (int i = 0; i < 60; i++) s2 = DfShoulderMath.blend(s2, 0.65, 1.0 / 300);
            ok(Math.abs(s - s2) < 0.01, "blend is frame-rate independent (60 vs 300 fps)");
            double out = 0.65;
            for (int i = 0; i < 15; i++) out = DfShoulderMath.blend(out, 0, 1.0 / 60);
            ok(out < 0.65 * 0.03, "blend out in ~0.25 s");
            // walls: limited by the clearance on the chosen side, never past the centre
            ok(Math.abs(DfShoulderMath.target(true, false, 0.65, 0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY) - 0.65) < 1e-9, "no wall: full right offset");
            ok(Math.abs(DfShoulderMath.target(true, true, 0.65, 0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY) + 0.65) < 1e-9, "no wall: full left offset");
            ok(Math.abs(DfShoulderMath.target(true, false, 0.65, 0, 0.5, Double.POSITIVE_INFINITY) - 0.15) < 1e-9, "wall 0.5 m right of the centred camera: 0.15 m");
            ok(Math.abs(DfShoulderMath.target(true, false, 0.65, 0.65, 0.1, Double.POSITIVE_INFINITY) - 0.4) < 1e-9, "wall 0.1 m right of the shifted camera: pulled in to 0.4 m");
            ok(DfShoulderMath.target(true, false, 0.65, 0, 0.2, Double.POSITIVE_INFINITY) == 0.0, "wall hugging the right: stays centred");
            ok(Math.abs(DfShoulderMath.target(true, false, 0.65, 0, Double.POSITIVE_INFINITY, 0.1) - 0.65) < 1e-9, "a wall on the other side does not matter");
            ok(DfShoulderMath.target(false, false, 0.65, 0.65, 9, 9) == 0.0 && DfShoulderMath.target(true, false, 0.0, 0.3, 9, 9) == 0.0, "not aiming / offset Off: back to the centre");

            // full geometry: character at the origin, eye 1.7 m, camera = pivot - forward * arm, both shoulders,
            // the three offsets, FOV 60 / 90 / 120, targets near / mid / far, the head must not cover the crosshair
            double eye = 1.7;
            double[] base = v(0, eye, 0);
            double[] launch = v(0, eye - 0.05, 0);      // getTargetingPosition: about the eye
            double[] head = v(0, eye, 0);
            double[][] targets = {v(0.4, 1.2, 4), v(-1.5, 1.0, 20), v(6, 8, 120), v(0, 0, 9)};   // near, mid, far, ground
            int[] fovs = {60, 90, 120};
            for (int side = 0; side < 2; side++) {
                for (int amt = 1; amt <= 3; amt++) {
                    double sd = (side == 0 ? 1 : -1) * DfShoulderMath.amount(amt);
                    double w = DfShoulderMath.weight(sd, DfShoulderMath.amount(amt));
                    for (int ti = 0; ti < targets.length; ti++) {
                        double[] tgt = targets[ti];
                        // the camera turns until the crosshair is on the target: iterate (the pivot follows the yaw)
                        double[] fwd = DfAimMath.norm(DfAimMath.sub(tgt, v(0, eye, -3)));
                        double[] cam = null;
                        for (int it = 0; it < 30; it++) {
                            double[] off = DfShoulderMath.offset(base, fwd, sd, w);
                            cam = add(off, fwd, -DfShoulderMath.arm(w));
                            fwd = DfAimMath.norm(DfAimMath.sub(tgt, cam));
                        }
                        String tag = (side == 0 ? "right" : "left") + " " + DfShoulderMath.AMOUNT_NAME[amt] + " target " + ti;
                        // FOV does not move the crosshair: the screen centre of a perspective camera is its forward ray
                        for (int fv : fovs) {
                            double f = 1.0 / Math.tan(Math.toRadians(fv) / 2);
                            double[] rel = DfAimMath.sub(tgt, cam);
                            double[] rr = DfShoulderMath.right(fwd);
                            double[] up = v(rr[1] * fwd[2] - rr[2] * fwd[1], rr[2] * fwd[0] - rr[0] * fwd[2], rr[0] * fwd[1] - rr[1] * fwd[0]);
                            double z = DfAimMath.dot(rel, fwd);
                            double sx = f * DfAimMath.dot(rel, rr) / z, sy = f * DfAimMath.dot(rel, up) / z;
                            ok(Math.abs(sx) < 1e-6 && Math.abs(sy) < 1e-6, "crosshair on the target at FOV " + fv + ", " + tag);
                        }
                        double[] t = DfAimMath.target(cam, fwd, launch, h(dist(cam, tgt)));
                        double[] dir = DfAimMath.direction(launch, t, fwd);
                        ok(rayMiss(launch, dir, tgt) < 1e-6, "shot through the crosshair point, " + tag);
                        // the head (r 0.15 m) beside the crosshair ray: the ray passes at least 0.25 m from its centre
                        if (ti != 3) {
                            double miss = rayMiss(cam, fwd, head);
                            double behind = DfAimMath.dot(DfAimMath.sub(head, cam), fwd);
                            ok(behind < 0 || miss > 0.25, "head clear of the crosshair (" + Math.round(miss * 100) / 100.0 + " m), " + tag);
                        }
                    }
                }
            }
            // centred (original) camera for comparison: the head covers the crosshair (the owner's complaint)
            {
                double[] tgt = v(0, 1.6, 20);
                double[] cam = v(0, eye, -3.5);
                double[] fwd = DfAimMath.norm(DfAimMath.sub(tgt, cam));
                ok(rayMiss(cam, fwd, head) < 0.15, "without the offset the crosshair ray passes through the head");
            }
            // cover: the camera (right shoulder) sees a target past the edge of a wall, the character does not ->
            // the shot from the character hits the wall, as before (no shooting around corners)
            {
                double sd = DfShoulderMath.amount(2), w = 1.0;
                double wallZ = 3.0, wallMaxX = 0.25;               // wall plane z = 3 for x < 0.25 (to the left-front)
                double[] tgt = v(0.6, 1.6, 12);
                double[] fwd = DfAimMath.norm(DfAimMath.sub(tgt, v(0, eye, -3)));
                double[] cam = null;
                for (int it = 0; it < 30; it++) {
                    cam = add(DfShoulderMath.offset(base, fwd, sd, w), fwd, -DfShoulderMath.arm(w));
                    fwd = DfAimMath.norm(DfAimMath.sub(tgt, cam));
                }
                double kc = (wallZ - cam[2]) / fwd[2];
                double xCam = cam[0] + fwd[0] * kc;               // where the crosshair ray crosses the wall plane
                double[] t = DfAimMath.target(cam, fwd, launch, h(dist(cam, tgt)));
                double[] dir = DfAimMath.direction(launch, t, fwd);
                double kl = (wallZ - launch[2]) / dir[2];
                double xShot = launch[0] + dir[0] * kl;
                ok(xCam > wallMaxX, "cover: the camera sees past the wall edge (ray at x=" + Math.round(xCam * 100) / 100.0 + ")");
                ok(xShot < wallMaxX, "cover: the shot from the character hits the wall (x=" + Math.round(xShot * 100) / 100.0 + ")");
            }
        }

    public static void main(String[] a) {
        // ---- 1. pure math -------------------------------------------------------------------------------------
        // euler <-> forward round trip (the jei.cy convention: pitch -asin(y), yaw atan2(x, z))
        double[][] dirs = {v(0, 0, 1), v(1, 0, 0), v(0.24, 0.39, 0.89), v(-0.5, -0.3, -0.8), v(0.1, -0.99, 0.05), v(-1, 0.2, 0.01)};
        for (double[] d : dirs) {
            double[] e = DfAimMath.euler(d);
            double[] f = DfAimMath.forward(e[0], e[1]);
            ok(DfAimMath.angleDeg(f, d) < 1e-6, "euler round trip " + java.util.Arrays.toString(d));
        }

        // a typical third-person camera: 3.5 m behind, 0.5 m right of, 0.4 m above the character's launch point
        double[] launch = v(100, 52.6, 200);                   // character eye / launch point (getTargetingPosition)
        double[] monster = v(108, 52.0, 218);                  // the thing under the crosshair, ~20 m away
        double[] camPos = v(100 + 0.5, 53.0, 200 - 3.5);
        double[] fwd = DfAimMath.norm(DfAimMath.sub(monster, camPos));   // crosshair = screen centre = on the ray
        double hitD = dist(camPos, monster);
        double[] t = DfAimMath.target(camPos, fwd, launch, h(hitD, hitD + 40));
        ok(dist(t, monster) < 1e-6, "target = the crosshair hit");
        double[] dir = DfAimMath.direction(launch, t, fwd);
        ok(rayMiss(launch, dir, monster) < 1e-6, "shot from the character passes through the crosshair point");
        double parallelMiss = rayMiss(launch, fwd, monster);
        ok(parallelMiss > 0.3, "camera-parallel shot would miss by the shoulder offset (" + parallelMiss + " m)");
        System.out.println("  20 m target: corrected miss " + Math.round(rayMiss(launch, dir, monster) * 1e6) / 1e6
                + " m, camera-parallel miss " + Math.round(parallelMiss * 100) / 100.0 + " m, correction "
                + Math.round(DfAimMath.angleDeg(dir, fwd) * 100) / 100.0 + " deg");

        // a hit between the camera and the character (bush behind you) is skipped
        double tChar = DfAimMath.dot(DfAimMath.sub(launch, camPos), fwd);
        t = DfAimMath.target(camPos, fwd, launch, h(1.2, tChar + 0.2, hitD));
        ok(dist(t, monster) < 1e-6, "hits behind the character are skipped (tChar=" + Math.round(tChar * 100) / 100.0 + ")");
        // hits in any order, negatives / zero / infinity ignored
        t = DfAimMath.target(camPos, fwd, launch, h(hitD + 5, -1, 0, Double.POSITIVE_INFINITY, hitD));
        ok(dist(t, monster) < 1e-6, "nearest valid hit wins, junk ignored");

        // nothing under the crosshair (sky / beyond the sensor): the far point; nearly camera-parallel
        t = DfAimMath.target(camPos, fwd, launch, null);
        ok(Math.abs(dist(t, camPos) - DfAimMath.FAR) < 1e-6, "no hit -> far point");
        dir = DfAimMath.direction(launch, t, fwd);
        ok(DfAimMath.angleDeg(dir, fwd) < 0.2, "no hit -> within 0.2 deg of the camera forward");

        // a wall right at the character (target 0.6 m from the launch point) -> camera forward, not a wild angle
        double[] wall = add(launch, fwd, 0.6);
        dir = DfAimMath.direction(launch, wall, fwd);
        ok(DfAimMath.angleDeg(dir, fwd) < 1e-9, "target closer than 1 m -> camera forward");
        // a target behind the launch point -> camera forward (never shoots backwards)
        dir = DfAimMath.direction(launch, add(launch, fwd, -3), fwd);
        ok(DfAimMath.angleDeg(dir, fwd) < 1e-9, "target behind the character -> camera forward");

        // ground target (Fireball / Volcano at the floor): camera looks down at the ground 15 m ahead
        double groundY = 50.0;
        double[] ground = v(103, groundY, 214);
        double[] fwdG = DfAimMath.norm(DfAimMath.sub(ground, camPos));
        t = DfAimMath.target(camPos, fwdG, launch, h(dist(camPos, ground)));
        dir = DfAimMath.direction(launch, t, fwdG);
        double s = (groundY - launch[1]) / dir[1];                 // where the shot line meets the ground plane
        double[] land = add(launch, dir, s);
        ok(dist(land, ground) < 1e-6, "ground target: the line from the character meets the ground at the crosshair point");
        double sp = (groundY - launch[1]) / fwdG[1];
        double[] landParallel = add(launch, fwdG, sp);
        System.out.println("  ground 15 m: corrected lands " + Math.round(dist(land, ground) * 1e6) / 1e6
                + " m off, camera-parallel lands " + Math.round(dist(landParallel, ground) * 100) / 100.0 + " m off");
        ok(dist(landParallel, ground) > 0.5, "ground target: camera-parallel would land elsewhere");

        // long range: 120 m target, error of camera-parallel shrinks but corrected stays exact
        double[] far = v(130, 60, 310);
        double[] fwdF = DfAimMath.norm(DfAimMath.sub(far, camPos));
        dir = DfAimMath.direction(launch, DfAimMath.target(camPos, fwdF, launch, h(dist(camPos, far))), fwdF);
        ok(rayMiss(launch, dir, far) < 1e-6, "120 m target exact");

        // ---- 2. against the game's own quaternion (jei) ------------------------------------------------------
        for (double[] d : dirs) {
            double[] n = DfAimMath.norm(d);
            jei q = jei.cy(new SFVector3((float) n[0], (float) n[1], (float) n[2]));
            SFVector3 f = q.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            ok(DfAimMath.angleDeg(v(f.x, f.y, f.z), n) < 0.01, "jei.cy(dir) x (0,0,1) = dir for " + java.util.Arrays.toString(n));
        }
        // a camera rotation built the way the game does (Euler pitch/yaw) has forward = DfAimMath.forward
        double[][] pys = {{0, 0}, {0.3, 1.0}, {-0.6, -2.4}, {1.2, 3.0}, {-1.4, 0.2}};
        for (double[] py : pys) {
            jei cam = new jei((float) py[0], (float) py[1], 0.0f);
            SFVector3 f = cam.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            ok(DfAimMath.angleDeg(v(f.x, f.y, f.z), DfAimMath.forward(py[0], py[1])) < 0.01, "camera forward convention pitch=" + py[0] + " yaw=" + py[1]);
        }
        // the whole DfAim.aim pipeline on game types: camera rotation -> forward -> target -> jei.cy -> what the
        // server will rotate (0,0,1) by (ShooterService / harvesters) -> passes through the crosshair point
        {
            double[] e = DfAimMath.euler(fwd);
            jei cam = new jei((float) e[0], (float) e[1], 0.0f);
            SFVector3 fv = cam.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            double[] f = DfAimMath.norm(v(fv.x, fv.y, fv.z));
            double[] tt = DfAimMath.target(camPos, f, launch, h(hitD));
            double[] dd = DfAimMath.direction(launch, tt, f);
            jei sent = jei.cy(new SFVector3((float) dd[0], (float) dd[1], (float) dd[2]));
            SFVector3 srv = sent.cx(new SFVector3(0.0f, 0.0f, 1.0f));
            double miss = rayMiss(launch, v(srv.x, srv.y, srv.z), monster);
            ok(miss < 0.02, "game-type pipeline: the server's shot line passes within 2 cm of the crosshair point (" + miss + ")");
        }

        shoulderTests();

        // ---- 3. option logic --------------------------------------------------------------------------------
        DfAim.bow = false;
        DfAim.magic = false;
        ok(!DfAim.wantsThirdPerson(2, false) && !DfAim.wantsThirdPerson(3, false), "defaults OFF = original first person");
        DfAim.bow = true;
        ok(DfAim.wantsThirdPerson(2, false), "bow ON: combat mode with a ranged weapon stays third person");
        ok(!DfAim.wantsThirdPerson(2, true), "bow ON does not touch melee (already third person)");
        ok(!DfAim.wantsThirdPerson(3, false), "bow ON does not touch spells");
        DfAim.bow = false;
        DfAim.magic = true;
        ok(DfAim.wantsThirdPerson(3, false), "magic ON: spell mode stays third person");
        ok(!DfAim.wantsThirdPerson(2, false), "magic ON does not touch the bow");
        ok(!DfAim.wantsThirdPerson(1, false) && !DfAim.wantsThirdPerson(4, false), "unarmed / tool unaffected");
        DfAim.magic = false;
        ok(!DfAim.cameraThirdPerson(), "no camera bound headless -> not third person (aim leaves the rotation alone)");
        DfAim.bow = true;
        DfAim.magic = true;
        jei orig = new jei(0.1f, 0.2f, 0.0f);
        ok(DfAim.aim(new SFVector3(1.0f, 2.0f, 3.0f), orig) == orig, "aim() without a third-person camera returns the original rotation");
        DfAim.bow = false;
        DfAim.magic = false;
        ok(DfAim.aim(new SFVector3(1.0f, 2.0f, 3.0f), orig) == orig, "aim() with both options off returns the original rotation");

        System.out.println("AimTest: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
