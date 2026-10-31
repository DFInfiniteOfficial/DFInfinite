// override_ui (field of view, 2026-10-23, Source/notes/fov.md): the pure math of the Field of View option, no game
// classes, so Source/tools/fov_test/FovTest.java can test it on any JVM.
//
// The engine's projection is D3DXMatrixPerspectiveFovLH(fovY, aspect = viewport W / H) (SF3DEngine camera
// FUN_103c2be0): the camera's FieldOfView is the VERTICAL angle in radians, and the game creates the player camera with
// 0.7853982 (45 degrees vertical; kjn.alm / cgk.ah). Players think in HORIZONTAL degrees, so the option stores the
// horizontal angle and converts it with the camera's own aspect ("Hor+": wider screens see more at the same setting):
//   vertical = 2 atan(tan(horizontal / 2) / aspect)      horizontal = 2 atan(tan(vertical / 2) * aspect)
// 0 = "original": the game's 45 degrees vertical untouched (73 horizontal at 16:9, 67 at 16:10, 58 at 4:3, 89 at 21:9).
// Vertical cap (2026-10-23, friend's report: first-person hands huge and cut off at 100 in a nearly square 1297x1274
// window): Hor+ made the VERTICAL angle explode on narrow windows (100 horizontal = 99 vertical at 1.02:1, 84 at 4:3);
// the first-person hands are drawn with the same projection and a wider vertical angle brings the arm / fist close to
// the camera into view. A custom value never exceeds V_CAP_DEG vertical (74 = 100 horizontal on a 16:10 screen), so
// 16:10 and wider are unchanged; narrower windows top out lower (4:3 at 90, 5:4 at 86, square at 74) and their slider
// stops there. notes/fov.md 7.
public final class DfFovMath {
    private DfFovMath() {
    }

    /** the game's own camera FieldOfView (vertical, radians): kjn.alm / cxf.alm / gqz default */
    public static final float ORIGINAL_VERTICAL = 0.7853982f;
    /** the slider's normal range (horizontal degrees) */
    public static final int MIN_H = 60;
    public static final int MAX_H = 100;   // owner 2026-10-23: "120 is too much - cap it at 100"
    /** stored values below STORE_MIN read as original; above MAX_H clamp to MAX_H (a file saved when the cap was 120) */
    public static final int STORE_MIN = 40;
    /** never send a vertical angle outside this (portrait or broken aspect) */
    public static final double V_MIN_DEG = 10.0;
    public static final double V_MAX_DEG = 150.0;
    /** a custom setting never sends more than this vertical (degrees): 100 horizontal at 16:10 */
    public static final double V_CAP_DEG = 74.0;

    public static double aspect(int w, int h) {
        if (w <= 0 || h <= 0) return 16.0 / 9.0;
        return (double) w / (double) h;
    }

    /** horizontal degrees -> vertical radians for the engine */
    public static double verticalRad(double hDeg, double aspect) {
        if (!(aspect > 0)) aspect = 16.0 / 9.0;
        double v = 2.0 * Math.atan(Math.tan(Math.toRadians(hDeg) / 2.0) / aspect);
        double lo = Math.toRadians(V_MIN_DEG), hi = Math.toRadians(V_MAX_DEG);
        return v < lo ? lo : v > hi ? hi : v;
    }

    /** vertical radians -> horizontal degrees */
    public static double horizontalDeg(double vRad, double aspect) {
        if (!(aspect > 0)) aspect = 16.0 / 9.0;
        return Math.toDegrees(2.0 * Math.atan(Math.tan(vRad / 2.0) * aspect));
    }

    /** the original game's horizontal angle at this aspect (72.7 at 16:9) */
    public static double originalHorizontal(double aspect) {
        return horizontalDeg(ORIGINAL_VERTICAL, aspect);
    }

    public static int originalSlider(double aspect) {
        return (int) Math.round(originalHorizontal(aspect));
    }

    /** slider bounds: 60..100, widened so the original value is always on the slider (4:3 = 58; 32:9 = 112, 48:9 = 131: the original game is already wider there) */
    public static int sliderMin(double aspect) {
        return Math.min(MIN_H, originalSlider(aspect));
    }

    public static int sliderMax(double aspect) {
        return Math.max(Math.min(MAX_H, (int) Math.floor(cappedHorizontal(aspect) + 1e-9)), originalSlider(aspect));
    }

    /** the widest horizontal angle a custom setting reaches at this aspect (the vertical cap V_CAP_DEG) */
    public static double cappedHorizontal(double aspect) {
        return horizontalDeg(Math.toRadians(V_CAP_DEG), aspect);
    }

    /** a stored setting (0 = original, else horizontal degrees) -> slider position */
    public static int toSlider(int stored, double aspect) {
        int s = stored == 0 ? originalSlider(aspect) : stored;
        int lo = sliderMin(aspect), hi = sliderMax(aspect);
        return s < lo ? lo : s > hi ? hi : s;
    }

    /** slider position -> stored setting: the original's own position means "original" (byte-for-byte the game) */
    public static int fromSlider(int slider, double aspect) {
        return slider == originalSlider(aspect) ? 0 : slider;
    }

    /** a value read from the persistence file */
    public static int sanitize(int stored) {
        if (stored > MAX_H) return MAX_H;
        return stored >= STORE_MIN ? stored : 0;
    }

    /** the vertical radians to send for a stored setting */
    public static float verticalFor(int stored, double aspect) {
        if (stored == 0) return ORIGINAL_VERTICAL;
        return (float) Math.min(verticalRad(stored, aspect), Math.toRadians(V_CAP_DEG));
    }

    /** the option's label */
    public static String label(int stored, double aspect) {
        int s = toSlider(stored, aspect);
        return "Field of View: " + s + " degrees" + (stored == 0 ? " (original)" : "");
    }

    /** the note under the label */
    public static String note(double aspect) {
        return "Horizontal, for your " + aspectName(aspect) + " screen. Original: " + originalSlider(aspect) + ".";
    }

    /** "16:9"-style name of an aspect for the note line */
    public static String aspectName(double aspect) {
        // {w, h, name}: 2560x1080 = 64:27 and 3440x1440 = 43:18 are sold as "21:9"
        String[] names = {"4:3", "5:4", "16:10", "16:9", "21:9", "21:9", "21:9", "32:9", "48:9"};
        double[] ratios = {4.0 / 3, 5.0 / 4, 16.0 / 10, 16.0 / 9, 21.0 / 9, 64.0 / 27, 43.0 / 18, 32.0 / 9, 48.0 / 9};
        for (int i = 0; i < ratios.length; i++) {
            if (Math.abs(aspect - ratios[i]) < 0.01) return names[i];
        }
        return String.valueOf(Math.round(aspect * 100) / 100.0) + ":1";
    }

    /**
     * where a point (camera space, z forward, +y up, +x right) lands on screen, in normalised device coordinates
     * (-1..1), for a vertical FOV and aspect - the same projection D3DXMatrixPerspectiveFovLH builds. Used by the tests
     * to show the crosshair (screen centre) ray does not depend on the FOV.
     */
    public static double[] project(double[] p, double vRad, double aspect) {
        double yScale = 1.0 / Math.tan(vRad / 2.0);
        double xScale = yScale / aspect;
        return new double[]{p[0] * xScale / p[2], p[1] * yScale / p[2]};
    }
}
