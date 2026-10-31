// override_ui (third-person aim, 2026-10-22, Source/notes/third_person_aim.md): the pure math of third-person
// aiming, no game classes, so Source/tools/aim_test/AimTest.java can test it on any JVM.
//
// The crosshair sits at the screen centre = on the camera's forward ray. The game already runs a line-sweep sensor
// along that ray (hiv / atl, the "what is under the crosshair" sensor, 100+ m, attached to the camera, the player's
// own body excluded); its hits are distances along the ray from the camera. The aim point is the first hit that lies
// beyond the character (anything between the camera and the character - a bush behind you, a wall the camera
// backed into - is skipped); no hit = a far point on the ray. The shot then leaves from the character's own launch
// point (the game's SFSkillManager.getTargetingPosition) towards that point, so it converges on the crosshair
// whatever the camera's distance and shoulder offset.
public final class DfAimMath {
    private DfAimMath() {
    }

    /** hits closer than (character's distance along the ray + this) are between the camera and the character */
    public static final double BEHIND_MARGIN = 0.5;
    /** aim distance when the ray hits nothing (sky, beyond the sensor's 100+ m) */
    public static final double FAR = 500.0;
    /** a target closer than this to the launch point gives no usable direction: keep the camera's forward */
    public static final double MIN_DIST = 1.0;

    public static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    public static double[] sub(double[] a, double[] b) {
        return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    public static double len(double[] a) {
        return Math.sqrt(dot(a, a));
    }

    public static double[] norm(double[] a) {
        double l = len(a);
        if (l < 1e-9) return new double[]{0, 0, 1};
        return new double[]{a[0] / l, a[1] / l, a[2] / l};
    }

    /** distance along the camera ray of the first hit beyond the character, or -1 */
    public static double pickHit(double[] cam, double[] fwd, double[] launch, double[] hitDist) {
        double tChar = dot(sub(launch, cam), fwd);
        double best = -1;
        if (hitDist == null) return -1;
        for (int i = 0; i < hitDist.length; i++) {
            double d = hitDist[i];
            if (!(d > 0) || Double.isInfinite(d)) continue;
            if (d <= tChar + BEHIND_MARGIN) continue;
            if (best < 0 || d < best) best = d;
        }
        return best;
    }

    /** the world point under the crosshair (camera position + forward x distance) */
    public static double[] target(double[] cam, double[] fwd, double[] launch, double[] hitDist) {
        double[] f = norm(fwd);
        double t = pickHit(cam, f, launch, hitDist);
        if (t < 0) t = FAR;
        return new double[]{cam[0] + f[0] * t, cam[1] + f[1] * t, cam[2] + f[2] * t};
    }

    /**
     * unit direction from the launch point to the target; the camera's forward when the target is too close or
     * not in front (dot with forward <= 0), so a shot never goes backwards or sideways off a wall you hug
     */
    public static double[] direction(double[] launch, double[] target, double[] fwd) {
        double[] v = sub(target, launch);
        double l = len(v);
        double[] f = norm(fwd);
        if (l < MIN_DIST || dot(v, f) <= 0) return f;
        return new double[]{v[0] / l, v[1] / l, v[2] / l};
    }

    /** the game's jei.cy convention: pitch = -asin(y), yaw = atan2(x, z), roll 0 (rot x (0,0,1) = dir) */
    public static double[] euler(double[] dir) {
        double[] d = norm(dir);
        double y = Math.max(-1.0, Math.min(1.0, d[1]));
        return new double[]{-Math.asin(y), Math.atan2(d[0], d[2]), 0.0};
    }

    /** forward of an Euler (pitch, yaw, 0) in that convention - the inverse of euler(), for tests */
    public static double[] forward(double pitch, double yaw) {
        return new double[]{Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch)};
    }

    /** angle in degrees between two directions */
    public static double angleDeg(double[] a, double[] b) {
        double c = dot(norm(a), norm(b));
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, c))));
    }
}
