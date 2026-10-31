// Headless tests of the Field of View option (Source/notes/fov.md), 2026-10-23.
// Runs on the bundled JRE 1.6 with Source/override_ui + Build/All/test1048.jar on the class path:
//   bash Source/tools/fov_test.sh
// 1. conversion horizontal <-> vertical for 4:3 / 16:10 / 16:9 / 21:9 / 32:9 (the engine's projection is
//    D3DXMatrixPerspectiveFovLH(fovY, W/H)); 2. the projection: the horizontal edge angle lands on the screen edge;
// 3. the crosshair (screen centre) ray and the third-person aim (DfAimMath) are the same at 60 / 90 / 120;
// 4. slider / stored values; 5. the game's own classes: the camera-modify message (cxg 2054, flag 16), the camera
// object (gqz), the slider value (dfq / ksx); 6. DfFov with no camera (menus, loading) never throws or sends.
// Exit 1 on any failure.
public class FovTest {
    static int pass, fail;

    static void ok(boolean c, String what) {
        if (c) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL " + what);
        }
    }

    static boolean near(double a, double b, double eps) {
        return Math.abs(a - b) <= eps;
    }

    static double[] v(double x, double y, double z) {
        return new double[]{x, y, z};
    }

    /** a camera-space direction through NDC (x, y) - the inverse of the projection (what native picking does) */
    static double[] unproject(double nx, double ny, double vRad, double aspect) {
        double t = Math.tan(vRad / 2.0);
        return DfAimMath.norm(v(nx * t * aspect, ny * t, 1.0));
    }

    public static void main(String[] args) {
        double[] aspects = {4.0 / 3.0, 16.0 / 10.0, 16.0 / 9.0, 64.0 / 27.0, 32.0 / 9.0};
        String[] names = {"4:3", "16:10", "16:9", "21:9", "32:9"};

        // ---- 1. conversion ------------------------------------------------------------------------------------
        // the original 45 degrees vertical seen horizontally
        double[] origH = {57.82, 67.07, 72.73, 88.95, 111.65};
        for (int i = 0; i < aspects.length; i++) {
            double h = DfFovMath.originalHorizontal(aspects[i]);
            ok(near(h, origH[i], 0.01), "original horizontal at " + names[i] + " = " + h);
            ok(DfFovMath.aspectName(aspects[i]).equals(names[i]), "aspect name " + names[i] + " -> " + DfFovMath.aspectName(aspects[i]));
        }
        // 60 / 90 / 120 horizontal -> vertical at 16:9 (hand-computed 2 atan(tan(h/2) / (16/9)))
        double[][] expect169 = {{60, 35.98}, {90, 58.72}, {120, 88.51}};
        for (double[] e : expect169) {
            double vd = Math.toDegrees(DfFovMath.verticalRad(e[0], 16.0 / 9.0));
            ok(near(vd, e[1], 0.01), e[0] + " horizontal at 16:9 -> vertical " + vd);
        }
        // 16:10 and 21:9 at 90
        ok(near(Math.toDegrees(DfFovMath.verticalRad(90, 1.6)), 64.01, 0.01), "90 at 16:10 -> 64.01 vertical");
        ok(near(Math.toDegrees(DfFovMath.verticalRad(90, 64.0 / 27.0)), 45.75, 0.01), "90 at 21:9 -> 45.75 vertical");
        // round trips and Hor+ (the same horizontal on every screen shape)
        for (int i = 0; i < aspects.length; i++) {
            for (int h = 40; h <= 120; h += 5) {
                double vr = DfFovMath.verticalRad(h, aspects[i]);
                ok(near(DfFovMath.horizontalDeg(vr, aspects[i]), h, 1e-9), "round trip " + h + " at " + names[i]);
                ok(vr < Math.toRadians(150) && vr > Math.toRadians(10), "vertical in range " + h + " at " + names[i]);
            }
        }
        // a wider screen at the same horizontal = a smaller vertical
        ok(DfFovMath.verticalRad(90, 64.0 / 27.0) < DfFovMath.verticalRad(90, 16.0 / 9.0)
                && DfFovMath.verticalRad(90, 16.0 / 9.0) < DfFovMath.verticalRad(90, 1.6), "Hor+ ordering");
        // broken / portrait aspects are clamped, never NaN
        ok(near(Math.toDegrees(DfFovMath.verticalRad(120, 0.3)), 150.0, 1e-9), "portrait 120 clamps to 150 vertical");
        ok(!Double.isNaN(DfFovMath.verticalRad(90, 0)) && !Double.isNaN(DfFovMath.verticalRad(90, Double.NaN)), "zero/NaN aspect safe");
        ok(near(DfFovMath.aspect(0, 0), 16.0 / 9.0, 1e-12), "no viewport -> 16:9");

        // ---- 2. the projection: horizontal really is horizontal -------------------------------------------------
        for (int i = 0; i < aspects.length; i++) {
            for (int h = 60; h <= 120; h += 30) {
                double vr = DfFovMath.verticalRad(h, aspects[i]);
                double half = Math.toRadians(h) / 2.0;
                double[] edge = DfFovMath.project(v(Math.sin(half), 0, Math.cos(half)), vr, aspects[i]);
                ok(near(edge[0], 1.0, 1e-9) && near(edge[1], 0.0, 1e-12), h + " horizontal at " + names[i] + ": edge ray on the screen edge (x=" + edge[0] + ")");
                double vhalf = vr / 2.0;
                double[] top = DfFovMath.project(v(0, Math.sin(vhalf), Math.cos(vhalf)), vr, aspects[i]);
                ok(near(top[1], 1.0, 1e-9), h + " at " + names[i] + ": vertical edge on the top edge");
            }
        }
        // original: 45 vertical puts the 22.5 degree ray on the top edge (the game's own picture)
        double[] top45 = DfFovMath.project(v(0, Math.sin(Math.PI / 8), Math.cos(Math.PI / 8)), DfFovMath.ORIGINAL_VERTICAL, 16.0 / 9.0);
        ok(near(top45[1], 1.0, 1e-6), "original 45 vertical on the top edge");

        // ---- 3. crosshair and third-person aim at 60 / 90 / 120 -------------------------------------------------
        // the crosshair is the screen centre: the ray through NDC (0,0) is the camera forward at every FOV, so the
        // crosshair sensor (a line along the camera's forward) and DfAim's target do not depend on the FOV
        double[] launch = v(100, 52.6, 200);
        double[] camPos = v(100.5, 53.0, 196.5);
        double[] monster = v(108, 52.0, 218);
        double[] fwd = DfAimMath.norm(DfAimMath.sub(monster, camPos));
        double hitD = DfAimMath.len(DfAimMath.sub(monster, camPos));
        double[] dirRef = null;
        for (int h = 60; h <= 120; h += 30) {
            double vr = DfFovMath.verticalRad(h, 16.0 / 9.0);
            double[] centre = unproject(0, 0, vr, 16.0 / 9.0);
            ok(near(centre[0], 0, 1e-12) && near(centre[1], 0, 1e-12) && near(centre[2], 1, 1e-12), "centre ray = forward at " + h);
            double[] onScreen = DfFovMath.project(v(0, 0, 25), vr, 16.0 / 9.0);
            ok(near(onScreen[0], 0, 1e-12) && near(onScreen[1], 0, 1e-12), "a point on the forward ray is under the crosshair at " + h);
            double[] t = DfAimMath.target(camPos, fwd, launch, new double[]{hitD});
            double[] dir = DfAimMath.direction(launch, t, fwd);
            ok(DfAimMath.len(DfAimMath.sub(t, monster)) < 1e-6, "aim target = crosshair point at " + h);
            if (dirRef == null) dirRef = dir;
            ok(DfAimMath.angleDeg(dir, dirRef) < 1e-9, "aim direction identical at " + h);
            // picking an off-centre pixel and projecting it back lands on the same pixel (projection consistent)
            double[] d = unproject(0.4, -0.3, vr, 16.0 / 9.0);
            double[] back = DfFovMath.project(v(d[0] * 30, d[1] * 30, d[2] * 30), vr, 16.0 / 9.0);
            ok(near(back[0], 0.4, 1e-9) && near(back[1], -0.3, 1e-9), "unproject/project round trip at " + h);
        }

        // ---- 4. slider and stored values -----------------------------------------------------------------------
        double a169 = 16.0 / 9.0;
        ok(DfFovMath.originalSlider(a169) == 73, "original slider 16:9 = 73");
        ok(DfFovMath.sliderMin(a169) == 60 && DfFovMath.sliderMax(a169) == 100, "16:9 range 60..100");
        ok(DfFovMath.sliderMin(4.0 / 3.0) == 58 && DfFovMath.sliderMax(4.0 / 3.0) == 90, "4:3 range 58..90 (original on the slider; vertical cap 74)");
        // ---- 4b. vertical cap (narrow / square windows, notes/fov.md 7) --------------------------------------------
        double sq = 1297.0 / 1274.0;
        ok(DfFovMath.sliderMax(16.0 / 10.0) == 100, "16:10 keeps 100 (cap = 100 horizontal at 16:10)");
        ok(DfFovMath.sliderMax(5.0 / 4.0) == 86, "5:4 range tops at 86, got " + DfFovMath.sliderMax(5.0 / 4.0));
        ok(DfFovMath.sliderMax(sq) == 74 && DfFovMath.sliderMin(sq) == 46, "square 1297x1274: range 46..74, got "
                + DfFovMath.sliderMin(sq) + ".." + DfFovMath.sliderMax(sq));
        ok(near(Math.toDegrees(DfFovMath.verticalFor(100, sq)), 74.0, 1e-4), "square window, saved 100: vertical capped at 74 (was 99.3), got "
                + Math.toDegrees(DfFovMath.verticalFor(100, sq)));
        ok(near(Math.toDegrees(DfFovMath.verticalFor(100, a169)), 67.68, 0.01), "16:9 at 100 unchanged (67.68 vertical)");
        ok(near(Math.toDegrees(DfFovMath.verticalFor(100, 16.0 / 10.0)), 73.4, 0.05), "16:10 at 100 unchanged (73.4 vertical)");
        ok(DfFovMath.verticalFor(0, sq) == DfFovMath.ORIGINAL_VERTICAL, "square window, original: the game's own 45");
        ok(DfFovMath.toSlider(100, sq) == 74, "a saved 100 shows as 74 on a square window");
        for (int h = 40; h <= 131; h++) {
            for (int k = 0; k < 6; k++) {
                double asp = new double[]{1.0, 4.0 / 3.0, 16.0 / 10.0, 16.0 / 9.0, 64.0 / 27.0, 48.0 / 9.0}[k];
                ok(DfFovMath.verticalFor(h, asp) <= Math.toRadians(74.0) + 1e-6, "cap holds h=" + h + " aspect " + asp);
            }
        }
        ok(DfFovMath.sliderMin(48.0 / 9.0) == 60 && DfFovMath.sliderMax(48.0 / 9.0) == 131, "48:9 range 60..131");
        ok(DfFovMath.toSlider(0, a169) == 73 && DfFovMath.fromSlider(73, a169) == 0, "original <-> 73 at 16:9");
        ok(DfFovMath.toSlider(0, 4.0 / 3.0) == 58 && DfFovMath.fromSlider(58, 4.0 / 3.0) == 0, "original <-> 58 at 4:3");
        ok(DfFovMath.fromSlider(90, a169) == 90 && DfFovMath.toSlider(90, a169) == 90, "90 stays 90");
        ok(DfFovMath.fromSlider(100, a169) == 100, "100 stays 100");
        ok(DfFovMath.MAX_H == 100 && DfFovMath.sliderMax(64.0 / 27.0) == 100, "cap 100 (21:9 too)");
        ok(DfFovMath.sliderMax(32.0 / 9.0) == 112, "32:9 keeps its wider original (112) on the slider");
        ok(DfFovMath.toSlider(200, a169) == 100 && DfFovMath.toSlider(45, a169) == 60, "out of range clamps on the slider");
        ok(DfFovMath.sanitize(0) == 0 && DfFovMath.sanitize(90) == 90 && DfFovMath.sanitize(100) == 100
                && DfFovMath.sanitize(120) == 100 && DfFovMath.sanitize(500) == 100 && DfFovMath.sanitize(39) == 0 && DfFovMath.sanitize(-5) == 0, "sanitize");
        ok(DfFovMath.verticalFor(0, a169) == DfFovMath.ORIGINAL_VERTICAL, "original sends the game's exact float");
        ok(DfFovMath.ORIGINAL_VERTICAL == 0.7853982f, "original = kjn.alm's 0.7853982f");
        ok(DfFovMath.label(0, a169).equals("Field of View: 73 degrees (original)"), "label original: " + DfFovMath.label(0, a169));
        ok(DfFovMath.label(95, a169).equals("Field of View: 95 degrees"), "label 95: " + DfFovMath.label(95, a169));
        ok(DfFovMath.note(a169).equals("Horizontal, for your 16:9 screen. Original: 73."), "note: " + DfFovMath.note(a169));

        // ---- 5. the game's classes ------------------------------------------------------------------------------
        cxg m = new cxg();
        ok(m.getRequestType() == 2054, "cxg is request 2054 (SFCameraModifyRequest), got " + m.getRequestType());
        float v120 = DfFovMath.verticalFor(120, a169);
        m.mL(16);
        m.ct(v120);
        ok(m.alq() == 16 && m.Or() == v120, "cxg flag 16 + FieldOfView field (cvX) carry the value");
        gqz cam = new gqz();
        ok(cam.Or() == 0.7853982f, "gqz default FieldOfView = 0.7853982 (45 vertical)");
        cam.ct(v120);
        ok(cam.Or() == v120, "gqz.ct stores the FOV");
        cam.hY(2560);
        cam.hZ(1440);
        ok(cam.Op() == 2560 && cam.Oq() == 1440, "gqz viewport W = Op (hY), H = Oq (hZ) - DfFov's aspect");
        ksx range = new ksx(DfFovMath.sliderMin(a169), DfFovMath.sliderMax(a169), 1);
        dfq val = new dfq(range, DfFovMath.toSlider(0, a169));
        ok(val.getValue() == 73 && range.isValidValue(60) && range.isValidValue(100) && !range.isValidValue(101), "dfq/ksx slider value 60..100");
        val.l(95);
        ok(val.getValue() == 95, "dfq takes 95");

        // ---- 6. DfFov without a camera ----------------------------------------------------------------------------
        try {
            DfFov.set(95);
            ok(DfFov.hfov == 95 && DfFov.wanted() == 95, "set 95");
            DfFov.preview(85);
            ok(DfFov.wanted() == 85 && DfFov.hfov == 95, "preview 85 keeps the applied 95");
            DfFov.endPreview();
            ok(DfFov.wanted() == 95, "end preview -> 95");
            DfFov.loaded(500);
            ok(DfFov.hfov == 100, "a saved 500 (or 120) clamps to 100 on load");
            DfFov.loaded(0);
            DfFov.tick();
            ok(near(DfFov.aspect(), 16.0 / 9.0, 0.2) || DfFov.aspect() > 0, "aspect without a camera");
            ok(true, "no exception without a camera");
        } catch (Throwable t) {
            ok(false, "DfFov without a camera threw " + t);
        }

        System.out.println("FovTest: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
