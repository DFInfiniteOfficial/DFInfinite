package dfhost.services;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * [figurine placement 2026-10-24, notes/figurine_placement.md] Where a mount / ship from a figurine appears.
 *
 * The 1048 game itself has no placement logic: the client sends s_Use Item with View_Data (Position = eye point,
 * Rotation = the camera's view, evf VIEW_DATA / kcf.Gz), SFUseItemSkill (ldl) passes both to SFUseObjectFunction (yr), and
 * yr hands the EYE POINT to the mount / boat manager as the spawn position - so the mount / ship appeared on top of the
 * player. There is no preview, no water check and no size data in the Java or the XML (watervesselinfolist.xml has no
 * size / draft; the native physics only dropped the object). This class adds the placement (yr calls it):
 *
 * mount: the first terrain / static hit along the view ray (water counts as a hit), at most MOUNT_MAX m away (clamped to
 *        the max when nothing is hit), pulled back 0.8 m from the hit, then stepped back towards the player 1 m at a time
 *        until the spot has ground under it, the eye can see it (no wall / hill between) and the water there is shallow.
 *        No spot found -> the old behaviour (yr keeps the eye point).
 * ship:  the aim point must be water (the ray hits a liquid surface first, or ends above one), within SHIP_MAX m. Then the
 *        hull footprint (each ship's real waterline outline + draft from its collision mesh, table below) plus MARGIN m on
 *        every side is sampled every <= 3 m: each sample must have a liquid surface at sea level (+-1 m), the sea floor
 *        lower than draft + 0.5 m under it, and no static geometry (docks, rocks, bridges) from 15 m above the water down
 *        to the keel. Bow = the view's horizontal direction. When the hull does not fit centred on the aim point it is
 *        slid out along the view (2 m steps) until its stern edge is at the aim point (first fit wins).
 */
public final class DeployProbe {
    private DeployProbe() { }

    public static final float SEA_LEVEL = 214.84f;
    public static final float MOUNT_MAX = prop("dfhost.deploy.mountMax", 18f);
    public static final float SHIP_MAX = prop("dfhost.deploy.shipMax", 150f);
    public static final float MARGIN = prop("dfhost.deploy.shipMargin", 4f);
    public static final String MSG_NOT_WATER = "Ships can only be launched in water - aim at the water.";
    public static final String MSG_SMALL = "Not enough open water here for this ship - aim at open water.";

    /** > 0: static rays wait up to this long for a level to load (self test); the game thread never waits (0). */
    static long staticWaitMs = 0L;

    static dfhost.terrain.StaticWorld.Hit staticRay(float ox, float oy, float oz, float dx, float dy, float dz, float len) {
        if (staticWaitMs > 0L) return Ground.staticRay(ox, oy, oz, dx, dy, dz, len, staticWaitMs);
        return Ground.staticRay(ox, oy, oz, dx, dy, dz, len, new boolean[1]);
    }

    private static float prop(String k, float d) {
        try { return Float.parseFloat(System.getProperty(k, Float.toString(d))); } catch (Throwable e) { return d; }
    }

    /** Hull outline at the waterline (model y <= 1 m, metres, model space: x = beam, z = bow +) and draft (-min y). */
    static final class Hull {
        final float x0, x1, z0, z1, draft; final String model;
        Hull(String model, float x0, float x1, float z0, float z1, float draft) { this.model = model; this.x0 = x0; this.x1 = x1; this.z0 = z0; this.z1 = z1; this.draft = draft; }
    }

    /** From data/dev/dfdata/collision/partial/<model>.sfm.static.sfaabbtreecollisionscheme.sfc (resourcetree.xml r_X -> prop xml). */
    static final Map<String, Hull> HULLS = new HashMap<String, Hull>();
    static {
        hull("r_Raft_01", "all_boat_playercontrolled_raft_01", -2.78f, 2.78f, -3.99f, 2.94f, 0.99f);
        hull("r_Small Ship_01", "boat_playercontrolled_small_01", -1.94f, 1.92f, -7.13f, 6.75f, 1.64f);
        hull("r_Ship_01", "all_boat_playercontrolled_03", -2.14f, 2.13f, -11.27f, 10.11f, 2.20f);
        hull("r_Ship_02", "all_boat_playercontrolled_02", -4.11f, 4.10f, -12.77f, 11.64f, 2.83f);
        hull("r_Ship_03", "all_boat_playercontrolled_04", -4.50f, 4.50f, -17.62f, 15.59f, 1.74f);
        hull("r_Ship_04", "all_boat_playercontrolled_01", -4.26f, 4.26f, -16.74f, 16.92f, 2.92f);
        hull("r_Ship_05", "all_boat_playercontrolled_raft_large_01", -9.37f, 9.40f, -41.25f, 24.79f, 4.52f);
        hull("r_Ship_06", "all_boat_playercontrolled_raft_large_02", -14.81f, 15.30f, -30.23f, 24.01f, 4.49f);
        hull("r_Ship_07", "all_boat_playercontrolled_raft_large_03", -12.41f, 12.69f, -29.52f, 27.48f, 4.89f);
        hull("r_Medium Ship_01", "all_boat_playercontrolled_medium_junk_01", -5.43f, 5.43f, -21.22f, 20.32f, 3.06f);
        hull("r_Warship_01", "all_boat_playercontrolled_medium_warship_02", -8.63f, 8.63f, -50.37f, 37.08f, 7.39f);
        hull("r_Warship_02", "all_boat_playercontrolled_medium_warship_01", -7.68f, 7.79f, -41.07f, 38.42f, 7.76f);
        hull("r_Warship_03", "all_boat_playercontrolled_medium_warship_03", -7.05f, 6.95f, -36.47f, 28.11f, 7.14f);
        hull("r_Warship_04", "all_boat_playercontrolled_warship_01", -9.05f, 9.05f, -47.98f, 45.11f, 9.85f);
    }
    private static void hull(String r, String m, float x0, float x1, float z0, float z1, float d) { HULLS.put(r.toLowerCase(Locale.ROOT), new Hull(m, x0, x1, z0, z1, d)); }
    static Hull hullOf(String res) {
        Hull h = res == null ? null : HULLS.get(res.toLowerCase(Locale.ROOT));
        return h != null ? h : new Hull("default", -6f, 6f, -20f, 20f, 3f);
    }

    /** [pirate ships 2026-10-28] hull footprint of a ship resource: {x0, x1, z0, z1, draft} (hull-local, bow = +z). */
    public static float[] hullBox(String res) {
        Hull h = hullOf(res);
        return new float[] {h.x0, h.x1, h.z0, h.z1, h.draft};
    }

    /** Answer: ok + spawn point, or a refusal text for the player; note = one log line. */
    public static final class Result {
        public boolean ok; public float x, y, z; public String refusal, note;
    }

    // ------------------------------------------------------------------ rays

    private static float firstSolid(float ox, float oy, float oz, float dx, float dy, float dz, float max, float[] staticNy) {
        float best = Float.NaN;
        try {
            float t = Ground.terrainRay(ox, oy, oz, dx, dy, dz, 0.05f, max, false, null);
            if (!Float.isNaN(t)) best = t;
        } catch (Throwable ignored) { }
        try {
            dfhost.terrain.StaticWorld.Hit h = staticRay(ox, oy, oz, dx, dy, dz, max);
            if (h != null && h.t >= 0f && (Float.isNaN(best) || h.t < best)) { best = h.t; if (staticNy != null) staticNy[0] = h.ny; }
        } catch (Throwable ignored) { }
        return best;
    }

    private static float firstLiquid(float ox, float oy, float oz, float dx, float dy, float dz, float max) {
        try { return Ground.terrainRay(ox, oy, oz, dx, dy, dz, 0.05f, max, true, null); } catch (Throwable e) { return Float.NaN; }
    }

    /** Line of sight eye -> point (terrain and static), true when nothing blocks it (0.3 m short of the end). */
    private static boolean clear(float ox, float oy, float oz, float px, float py, float pz) {
        float dx = px - ox, dy = py - oy, dz = pz - oz, len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.5f) return true;
        dx /= len; dy /= len; dz /= len;
        float t = firstSolid(ox, oy, oz, dx, dy, dz, len - 0.3f, null);
        return Float.isNaN(t);
    }

    private static float water(float x, float z) { return Ground.liquidHeight(x, z); }

    // ------------------------------------------------------------------ mount

    /** o = eye point, f = view direction (unit), yawF = horizontal forward (unit). */
    public static Result mount(float ox, float oy, float oz, float fx, float fy, float fz, float yfx, float yfz, float max) {
        Result r = new Result();
        float tS = firstSolid(ox, oy, oz, fx, fy, fz, max, null);
        float tL = firstLiquid(ox, oy, oz, fx, fy, fz, max);
        float t = max;
        String what = "max";
        if (!Float.isNaN(tS) && tS < t) { t = tS; what = "ground"; }
        if (!Float.isNaN(tL) && tL < t) { t = tL; what = "water"; }
        if (!"max".equals(what)) t = Math.max(0f, t - 0.8f);
        float hx = ox + fx * t - ox, hz = oz + fz * t - oz;
        float hDesired = (float) Math.sqrt(hx * hx + hz * hz);
        float rayY = oy + fy * t;
        hDesired = Math.max(2.5f, Math.min(max, hDesired));
        int[] out = new int[2];
        for (float h = hDesired; h >= 2.5f - 1e-3f; h -= 1f) {
            float x = ox + yfx * h, z = oz + yfz * h;
            // ray height at this horizontal distance (never far above the eye: aiming at the sky)
            float frac = hDesired > 0f ? h / hDesired : 1f;
            float yRef = Math.min(oy + (rayY - oy) * frac, oy + 1f);   // never on a roof / ledge above the eye
            float g = FallProbe.support(x, yRef, z, 0.5f, 60f, out);
            if (Float.isNaN(g)) continue;
            float w = water(x, z);
            if (!Float.isNaN(w) && w - g > 1.4f) continue;           // deep water: not here
            if (!clear(ox, oy, oz, x, g + 1.2f, z)) continue;          // a wall / hill between the eye and the spot
            if (SafeArrival.occupied(x, g, z, 1.5f, 0)) continue;      // [safe arrival 2026-11-01] another player / creature stands there
            r.ok = true; r.x = x; r.y = g + 0.05f; r.z = z;
            r.note = String.format(Locale.ROOT, "mount aim=%s t=%.1f -> h=%.1f (wanted %.1f) at (%.2f, %.2f, %.2f) src=%s", what, t, h, hDesired, r.x, r.y, r.z, FallProbe.sourceName(out[0]));
            return r;
        }
        r.note = String.format(Locale.ROOT, "mount aim=%s t=%.1f: no free spot in front, old position kept", what, t);
        return r;
    }

    // ------------------------------------------------------------------ ship

    public static Result ship(String res, float ox, float oy, float oz, float fx, float fy, float fz, float yfx, float yfz, float max) {
        Result r = new Result();
        float tS = firstSolid(ox, oy, oz, fx, fy, fz, max, null);
        float tL = firstLiquid(ox, oy, oz, fx, fy, fz, max);
        float px, pz, wl;
        String what;
        if (!Float.isNaN(tL) && (Float.isNaN(tS) || tL <= tS + 0.05f)) {
            px = ox + fx * tL; pz = oz + fz * tL; what = "water";
            wl = water(px, pz);
            if (Float.isNaN(wl)) wl = oy + fy * tL;
        } else if (!Float.isNaN(tS)) {
            r.refusal = MSG_NOT_WATER;
            r.note = String.format(Locale.ROOT, "ship %s refused: aim hits land/object at t=%.1f (%.1f, %.1f, %.1f)", res, tS, ox + fx * tS, oy + fy * tS, oz + fz * tS);
            return r;
        } else {
            px = ox + fx * max; pz = oz + fz * max; what = "max";
            wl = water(px, pz);
            float g = FallProbe.terrainTop(px, pz);
            if (Float.isNaN(wl) || (!Float.isNaN(g) && g >= wl)) {
                r.refusal = MSG_NOT_WATER;
                r.note = String.format(Locale.ROOT, "ship %s refused: no water under the aim end (%.1f, %.1f) liquid=%.2f terrain=%.2f", res, px, pz, wl, g);
                return r;
            }
        }
        Hull hull = hullOf(res);
        // the hull centred on the aim point first; then slid out along the view (2 m steps) until its stern edge
        // (stern + margin) sits at the aim point - a big ship aimed at water next to the shore lies in front of the aim
        String bad = null, first = null;
        float slide = 0f, slideMax = Math.max(0f, -hull.z0 + MARGIN);
        for (; ; slide += 2f) {
            if (slide > slideMax) slide = slideMax;
            float sx = px + yfx * slide, sz = pz + yfz * slide;
            float sw = slide == 0f ? wl : water(sx, sz);
            if (Float.isNaN(sw)) sw = wl;
            bad = footprint(hull, sx, sw, sz, yfx, yfz);
            if (first == null) first = bad;
            if (bad == null) { px = sx; pz = sz; wl = sw; break; }
            if (slide >= slideMax) break;
        }
        if (bad != null) {
            bad = first;
            r.refusal = MSG_SMALL;
            r.note = String.format(Locale.ROOT, "ship %s (%s) refused at (%.2f, %.2f, %.2f) aim=%s: %s", res, hull.model, px, wl, pz, what, bad);
            return r;
        }
        r.ok = true; r.x = px; r.y = wl; r.z = pz;
        r.note = String.format(Locale.ROOT, "ship %s (%s %.0fx%.0f m, draft %.1f) at (%.2f, %.2f, %.2f) aim=%s slid %.0f m", res, hull.model,
                hull.x1 - hull.x0, hull.z1 - hull.z0, hull.draft, px, wl, pz, what, slide);
        return r;
    }

    /** null = the hull + margin fits; else the first failing sample. Bow along (yfx, yfz), beam along (yfz, -yfx). */
    static String footprint(Hull h, float cx, float wl, float cz, float yfx, float yfz) {
        float rx = yfz, rz = -yfx;
        float x0 = h.x0 - MARGIN, x1 = h.x1 + MARGIN, z0 = h.z0 - MARGIN, z1 = h.z1 + MARGIN;
        int nx = Math.max(2, (int) Math.ceil((x1 - x0) / 3f) + 1), nz = Math.max(2, (int) Math.ceil((z1 - z0) / 3f) + 1);
        float keel = h.draft + 0.5f;
        int samples = 0;
        for (int i = 0; i < nx; i++) {
            float lx = x0 + (x1 - x0) * i / (nx - 1);
            for (int j = 0; j < nz; j++) {
                float lz = z0 + (z1 - z0) * j / (nz - 1);
                float x = cx + rx * lx + yfx * lz, z = cz + rz * lx + yfz * lz;
                samples++;
                float w = water(x, z);
                if (Float.isNaN(w)) return fmt("no water", x, z, lx, lz, w, Float.NaN, samples);
                if (Math.abs(w - SEA_LEVEL) > 1f) return fmt("liquid not at sea level (pond / lake)", x, z, lx, lz, w, Float.NaN, samples);
                float g = FallProbe.terrainTop(x, z);
                if (!Float.isNaN(g) && g > w - keel) return fmt("too shallow (needs " + String.format(Locale.ROOT, "%.1f", keel) + " m)", x, z, lx, lz, w, g, samples);
                float top = w + 15f;
                try {
                    dfhost.terrain.StaticWorld.Hit hit = staticRay(x, top, z, 0f, -1f, 0f, 15f + keel);
                    if (hit != null) return fmt("static object " + hit.object, x, z, lx, lz, w, g, samples);
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static String fmt(String why, float x, float z, float lx, float lz, float w, float g, int n) {
        return String.format(Locale.ROOT, "%s at (%.1f, %.1f) hull-local (%.1f, %.1f) liquid=%.2f floor=%.2f, sample %d", why, x, z, lx, lz, w, g, n);
    }

    // ------------------------------------------------------------------ helpers for yr

    /** q (x, y, z, w) applied to (0, 0, 1); null-safe: identity when q is unusable. */
    public static float[] forward(float qx, float qy, float qz, float qw) {
        float x = 0, y = 0, z = 1;
        float n = qx * qx + qy * qy + qz * qz + qw * qw;
        if (n > 1e-6f) {
            float s = (float) (1.0 / Math.sqrt(n));
            qx *= s; qy *= s; qz *= s; qw *= s;
            float cx = qy * z - qz * y, cy = qz * x - qx * z, cz = qx * y - qy * x;
            float dx = qy * cz - qz * cy, dy = qz * cx - qx * cz, dz = qx * cy - qy * cx;
            x = x + 2 * (qw * cx + dx); y = y + 2 * (qw * cy + dy); z = z + 2 * (qw * cz + dz);
        }
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return l < 1e-6f ? new float[] {0, 0, 1} : new float[] {x / l, y / l, z / l};
    }

    /** Self test on the local data: java -Ddfhost.staticWorld=1 -cp classes;test1048.jar dfhost.services.DeployProbe x y z yawDeg pitchDeg [ship res] */
    public static void main(String[] a) {
        float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]), z = Float.parseFloat(a[2]);
        double yaw = Math.toRadians(Double.parseDouble(a[3])), pitch = Math.toRadians(Double.parseDouble(a[4]));
        float fx = (float) (Math.sin(yaw) * Math.cos(pitch)), fy = (float) -Math.sin(pitch), fz = (float) (Math.cos(yaw) * Math.cos(pitch));
        float yfx = (float) Math.sin(yaw), yfz = (float) Math.cos(yaw);
        Ground.world();
        staticWaitMs = 5000L;
        Result r = a.length > 5 ? ship(a[5], x, y, z, fx, fy, fz, yfx, yfz, SHIP_MAX)
                                : mount(x, y, z, fx, fy, fz, yfx, yfz, MOUNT_MAX);
        System.out.println((r.ok ? "OK " : "REFUSED ") + r.note + (r.refusal != null ? " | " + r.refusal : ""));
    }
}
