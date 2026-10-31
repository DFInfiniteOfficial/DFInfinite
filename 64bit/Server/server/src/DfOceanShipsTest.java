/* [modern ocean round 2] decision-level test of DfOceanShips.check: java -cp <classes>;test1048.jar DfOceanShipsTest */
public final class DfOceanShipsTest {
    static int n = 0;
    static void check(boolean ok, String what) { n++; if (!ok) { System.out.println("FAIL " + what); System.exit(1); } }
    public static void main(String[] a) {
        float flat = 214.84f, wave = 0.4f, draft = 1.5f;
        float[] level = DfOceanShips.quat(0.7f, 0f, 0f);
        // an honest pose: at surface - draft, level on a flat slope -> unchanged
        float[] r = DfOceanShips.check(10, flat + wave - draft, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 0f && Math.abs(r[0] - (flat + wave - draft)) < 1e-4f, "honest pose kept");
        // within tolerance (0.5 m high) -> kept
        r = DfOceanShips.check(10, flat + wave - draft + 0.5f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 0f, "0.5 m latency slack kept");
        // forged: 3 m above the wave -> clamped to +0.6
        r = DfOceanShips.check(10, flat + wave - draft + 3f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 1f && Math.abs(r[0] - (flat + wave - draft + DfOceanShips.HEAVE_TOL)) < 1e-3f, "forged heave clamped to the tolerance edge");
        // forged: 4 m under -> clamped to -0.6
        r = DfOceanShips.check(10, flat + wave - draft - 4f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 1f && Math.abs(r[0] - (flat + wave - draft - DfOceanShips.HEAVE_TOL)) < 1e-3f, "forged dive clamped");
        // no draft learned yet: y never corrected
        r = DfOceanShips.check(10, flat + 9f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, Float.NaN);
        check(r[5] == 0f, "unknown draft: learning only");
        // forged tilt: 30 deg pitch on a flat sea -> clamped to 6 deg
        float[] tilted = DfOceanShips.quat(0.7f, (float) Math.toRadians(30), 0f);
        r = DfOceanShips.check(10, flat + wave - draft, 20, tilted[0], tilted[1], tilted[2], tilted[3], flat, wave, 0f, 0f, draft);
        float[] e = DfOceanShips.euler(r[1], r[2], r[3], r[4]);
        check(r[5] == 1f && Math.abs(Math.toDegrees(e[1])) < 6.01 && Math.abs(e[0] - 0.7f) < 1e-3f, "forged pitch clamped, yaw kept (" + Math.toDegrees(e[1]) + ")");
        // a real slope: 4 deg pitch on a 5 deg slope along the bow -> kept (either sign)
        float slope = (float) Math.tan(Math.toRadians(5));
        float yaw = 0f; float fx = (float) Math.sin(yaw), fz = (float) Math.cos(yaw);
        float[] honest = DfOceanShips.quat(yaw, (float) Math.toRadians(4), 0f);
        r = DfOceanShips.check(10, flat + wave - draft, 20, honest[0], honest[1], honest[2], honest[3], flat, wave, slope * fx, slope * fz, draft);
        check(r[5] == 0f, "pitch matching the slope kept");
        // euler / quat round trip
        float[] q = DfOceanShips.quat(1.1f, 0.2f, -0.15f); float[] e2 = DfOceanShips.euler(q[0], q[1], q[2], q[3]);
        check(Math.abs(e2[0] - 1.1f) < 1e-3f && Math.abs(e2[1] - 0.2f) < 1e-3f && Math.abs(e2[2] + 0.15f) < 1e-3f, "euler/quat round trip");
        // round 3: the tolerance is 1.0 m; +0.9 m latency slack is kept, a forged +3.5 m (> 3 x tolerance) is the "gross" band
        r = DfOceanShips.check(10, flat + wave - draft + 0.9f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 0f, "0.9 m slack kept (tolerance 1.0)");
        r = DfOceanShips.check(10, flat + wave - draft + 3.5f, 20, level[0], level[1], level[2], level[3], flat, wave, 0f, 0f, draft);
        check(r[5] == 1f && Math.abs(r[0] - (flat + wave - draft + 1.0f)) < 1e-3f && 3.5f > DfOceanShips.HEAVE_TOL * DfOceanShips.REJECT_FACTOR, "forged +3.5 m = off formula and in the reject band");
        check(DfOceanShips.MODE.equals("off"), "default mode off (round 7: the client streams the flat sailing frame; never rewrites a pilot pose)");
        System.out.println(n + " ocean ship pose checks passed");
    }
}
