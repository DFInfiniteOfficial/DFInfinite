// override_ui (over-the-shoulder camera, 2026-10-23, Source/notes/third_person_aim.md section 9): the pure math of the
// shoulder offset, no game classes (Source/tools/aim_test/AimTest.java tests it on any JVM).
//
// The game's third-person controller (native SFThirdPersonCameraController, Java request 2052 hnx) places the camera
// at: character position + Offset (hnx.wq, WORLD space - the native adds it without rotating it, FUN_012d16f0)
// - the yaw/pitch-rotated arm (length hnx.itd, 3.5 m). So a shoulder shift is a world vector that has to follow the
// camera's yaw: Offset = base (0, eye height, 0) + right * side + up * lift, re-sent while the camera turns.
public final class DfShoulderMath {
    private DfShoulderMath() {
    }

    /** the offset amounts of the Options slider: Off / Small / Medium / Large (metres sideways) */
    public static final double[] AMOUNT_M = {0.0, 0.45, 0.65, 0.9};
    public static final String[] AMOUNT_NAME = {"Off", "Small", "Medium", "Large"};
    /** extra height and arm shortening at the full offset (scaled with the blend) */
    public static final double LIFT_M = 0.15;
    public static final double ARM_FULL = 3.5;        // lit.a(cqQ, 0.3, 0.5, 3.5): the game's third-person arm
    public static final double ARM_CLOSER = 0.6;      // the arm while aiming over the shoulder: 2.9 m
    /** keep the camera this far from a wall beside it */
    public static final double WALL_MARGIN = 0.35;
    /** blend time constant: ~95 % of the way in 3 tau = 0.2 s */
    public static final double TAU = 0.067;

    public static double amount(int index) {
        return AMOUNT_M[Math.max(0, Math.min(AMOUNT_M.length - 1, index))];
    }

    /** the camera's right vector on the ground plane for a forward vector (left-handed, +Y up: fwd +Z -> right +X) */
    public static double[] right(double[] fwd) {
        double x = fwd[2];
        double z = -fwd[0];
        double l = Math.sqrt(x * x + z * z);
        if (l < 1e-6) return new double[]{1, 0, 0};
        return new double[]{x / l, 0, z / l};
    }

    /**
     * the side offset to aim for: +amount (right shoulder) / -amount (left), limited by the wall clearance on that
     * side measured from the CURRENT camera (current + clearance - margin, never past the centre line)
     *
     * @param clearRight free distance to the right of the current camera (Double.POSITIVE_INFINITY = nothing seen)
     * @param clearLeft  free distance to the left of the current camera
     */
    public static double target(boolean active, boolean left, double amount, double current, double clearRight, double clearLeft) {
        if (!active || amount <= 0) return 0.0;
        if (!left) {
            double room = current + clearRight - WALL_MARGIN;
            return Math.max(0.0, Math.min(amount, room));
        }
        double room = -current + clearLeft - WALL_MARGIN;
        return -Math.max(0.0, Math.min(amount, room));
    }

    /** exponential blend towards the target, frame-rate independent */
    public static double blend(double current, double target, double dt) {
        if (dt <= 0) return current;
        double k = 1.0 - Math.exp(-dt / TAU);
        double v = current + (target - current) * k;
        if (Math.abs(target - v) < 0.002) v = target;
        return v;
    }

    /** 0..1: how far the shoulder view is blended in (lift / arm follow it) */
    public static double weight(double side, double amount) {
        if (amount <= 0) return 0;
        return Math.min(1.0, Math.abs(side) / amount);
    }

    /** the world offset to send (hnx.wq) */
    public static double[] offset(double[] base, double[] fwd, double side, double weight) {
        double[] r = right(fwd);
        return new double[]{base[0] + r[0] * side, base[1] + LIFT_M * weight, base[2] + r[2] * side};
    }

    /** the arm length to send (hnx.itd) */
    public static double arm(double weight) {
        return ARM_FULL - ARM_CLOSER * weight;
    }
}
