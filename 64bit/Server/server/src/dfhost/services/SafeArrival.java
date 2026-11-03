package dfhost.services;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * [safe arrival 2026-11-01] The ONE server rule for every spot where the server puts a player: never inside another player /
 * creature or inside objects. Callers (default package, through DfSafeArrival): bindstone respawn and a new character's first
 * spawn (kpe.cdV), login at an occupied saved position, recalls (DfRecall), dungeon portals (DfPortal, dgy), GM teleport to a
 * player (exr), the fall rescue; DeployProbe.mount uses {@link #occupied} as a check only.
 *
 * <p>find(target, rMin, rMax): candidates on rings around the target (radius rMin..rMax, 1 m apart, ~1.25 m between the points
 * of a ring, a random start angle so repeated arrivals differ), each snapped to the ground (FallProbe.support: terrain layers,
 * static floors, navmeshes); the first candidate that is VALID wins:
 * <ul>
 * <li>ground under it (and, in bind mode, not more than 1.5 m above the terrain: next to a stone, not on top of it);</li>
 * <li>no static level geometry and no dynamic structure (houses, clan walls, gates, ships, the bindstone itself when it has a
 *     collision) inside the body capsule (radius {@code dfhost.arrival.bodyRadius} 0.45 m, height 1.8 m): 8 horizontal rays at
 *     0.7 / 1.2 / 1.7 m and one vertical ray from the feet to the head;</li>
 * <li>no terrain step higher than 1 m within the body radius (no cliff face / steep hill inside the body);</li>
 * <li>no other player or creature closer than {@code dfhost.arrival.clearance} (1.2 m; big creatures: their own extent + the
 *     body radius) - the sensor index of the node (SensorService) with the walk body shapes (WalkBodies);</li>
 * <li>no water deeper than wading ({@code dfhost.arrival.wadeDepth} 1.0 m) unless the target itself is in such water;</li>
 * <li>a clear line from the target to the spot at 1.2 m (terrain, static geometry, structures other than the one the target
 *     stands on): no arrival behind a wall.</li>
 * </ul>
 * keepTarget = true (teleports, login): the target itself is kept when it is free (bodies + a 0.3 m capsule) - the original
 * behaviour exactly; only an occupied target looks for a ring spot. Nothing valid: the original point (logged at a low rate).
 *
 * <p>GameLogic node only (the static world and the player / creature index live there). Game thread; the static levels around
 * the target are waited for once (at most {@code dfhost.arrival.loadWaitMs}, 2.5 s: a level loads in 0.7-2 s; once per cold area) when they are not loaded yet.
 * {@code -Ddfhost.arrival=false} switches the whole rule off.
 */
public final class SafeArrival {
    private SafeArrival() { }

    public static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.arrival", "true").trim());
    public static final float BODY_R = prop("dfhost.arrival.bodyRadius", 0.45f);
    public static final float KEEP_R = prop("dfhost.arrival.keepRadius", 0.3f);
    public static final float HEIGHT = prop("dfhost.arrival.height", 1.8f);
    public static final float CLEAR = prop("dfhost.arrival.clearance", 1.2f);
    public static final float WADE = prop("dfhost.arrival.wadeDepth", 1.0f);
    static final long WAIT_MS = Long.getLong("dfhost.arrival.loadWaitMs", 2500L).longValue();
    static final float[] RAY_H = { 0.7f, 1.2f, 1.7f };
    static final float LOS_H = 1.2f;
    static final float RING_STEP = 1.0f, POINT_GAP = 1.25f;
    /** structures / bodies are collected once per query within the search radius plus this (a house is ~15 m across) */
    static final float GATHER_EXTRA = 30f;
    static final long LOOKUP_BUDGET_NS = 150L * 1000000L;
    private static final Random RND = new Random();
    public static volatile long queries, kept, moved, fallbacks, unavailable;
    static final int[] reject = new int[9];
    static final String[] REJECT = { "ground", "on-object", "water", "static", "structure", "slope", "body", "line", "unloaded" };

    private static float prop(String k, float d) {
        try { return Float.parseFloat(System.getProperty(k, Float.toString(d))); } catch (Throwable e) { return d; }
    }

    /** Answer of {@link #find}: the spot (the target when nothing better), found = a valid spot (kept or moved). */
    public static final class Result {
        public float x, y, z;
        public boolean found, moved;
        public int tried;
        public String note;
    }

    /** True on a GameLogic host with the services up (the rule is meaningful there only). */
    public static boolean available() {
        return ON && NativeServices.instance() != null && NativeServices.OWN_NODE >= 300 && NativeServices.OWN_NODE < 400;
    }

    // ------------------------------------------------------------------ bodies + structures around the query

    private static final class Body { float x, y, z, r; String what; }
    private static final class Struct { WalkBodies.Shape sh; float x, y, z, qx, qy, qz, qw; boolean underTarget; }
    private static final class Scene { final List<Body> bodies = new ArrayList<Body>(); final List<Struct> structs = new ArrayList<Struct>(); boolean incomplete; }

    private static Scene gather(float tx, float ty, float tz, float radius, int selfSpace) {
        Scene sc = new Scene();
        NativeServices s = NativeServices.instance();
        if (s == null || s.sensors == null) return sc;
        SensorService ss = s.sensors;
        long t0 = System.nanoTime();
        synchronized (ss) {   // WalkBodies.shapeOf is used under the SensorService lock (its scratch / caches)
            List<SensorService.Obj> l = ss.objectsWithin(tx, ty, tz, radius);
            for (SensorService.Obj o : l) {
                int os = o.engine == null ? 0 : o.engine.getObjectSpaceGUID();
                int ow = o.owner == null ? os : o.owner.getObjectSpaceGUID();
                if (selfSpace > 0 && (os == selfSpace || ow == selfSpace)) continue;
                boolean playerSpace = (os >= 50000 && os < 1100000) || (ow >= 50000 && ow < 1100000);
                WalkBodies.Shape sh = null;
                if (o.walkShape != null || System.nanoTime() - t0 < LOOKUP_BUDGET_NS) {
                    try { sh = ss.walkBodies.shapeOf(o); } catch (Throwable ignored) { }
                } else sc.incomplete = true;
                if (sh != null && sh.tile != null) {
                    Struct st = new Struct();
                    st.sh = sh; st.x = o.x; st.y = o.y; st.z = o.z; st.qx = o.qx; st.qy = o.qy; st.qz = o.qz; st.qw = o.qw;
                    sc.structs.add(st);
                } else if (sh != null || playerSpace) {
                    Body b = new Body();
                    b.x = o.x; b.y = o.y; b.z = o.z;
                    b.r = sh == null ? CLEAR : Math.max(CLEAR, sh.extent + BODY_R);
                    b.what = sh == null ? "player object " + os : sh.name;
                    sc.bodies.add(b);
                }
            }
        }
        return sc;
    }

    private static final float[] V = new float[3];

    /** First hit of a structure's tile along a world ray, or NaN. */
    private static float structRay(Struct s, float ox, float oy, float oz, float dx, float dy, float dz, float len) {
        float reach = s.sh.reach + len + 1f;
        float hx = ox - s.x, hz = oz - s.z;
        if (hx * hx + hz * hz > reach * reach) return Float.NaN;
        synchronized (V) {
            WalkBodies.rot(-s.qx, -s.qy, -s.qz, s.qw, ox - s.x, oy - s.y, oz - s.z, V);
            float lx = V[0], ly = V[1], lz = V[2];
            WalkBodies.rot(-s.qx, -s.qy, -s.qz, s.qw, dx, dy, dz, V);
            return dfhost.terrain.StaticWorld.rayTile(s.sh.tile, lx, ly, lz, V[0], V[1], V[2], len);
        }
    }

    // ------------------------------------------------------------------ rays

    /** static ray, never blocks; inc[0] = true when a level on it was not loaded */
    private static boolean staticHit(float ox, float oy, float oz, float dx, float dy, float dz, float len, boolean[] inc) {
        dfhost.terrain.StaticWorld.Hit h = Ground.staticRay(ox, oy, oz, dx, dy, dz, len, inc);
        return h != null;
    }

    private static boolean anyStructHit(Scene sc, float ox, float oy, float oz, float dx, float dy, float dz, float len, boolean skipUnder) {
        for (Struct s : sc.structs) {
            if (skipUnder && s.underTarget) continue;
            if (!Float.isNaN(structRay(s, ox, oy, oz, dx, dy, dz, len))) return true;
        }
        return false;
    }

    private static final float[][] DIRS = new float[8][];
    static {
        for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4; DIRS[i] = new float[] { (float) Math.cos(a), (float) Math.sin(a) }; }
    }

    /** 0 = the capsule (feet at y) is free of static geometry / structures / terrain steps; else the REJECT index. */
    private static int capsule(Scene sc, float x, float y, float z, float r, boolean[] inc) {
        for (float h : RAY_H) {
            for (float[] d : DIRS) if (staticHit(x, y + h, z, d[0], 0f, d[1], r, inc)) return 3;
        }
        if (staticHit(x, y + 0.25f, z, 0f, 1f, 0f, HEIGHT - 0.25f, inc)) return 3;
        if (inc[0]) return 8;
        for (Struct s : sc.structs) {
            for (float h : RAY_H) for (float[] d : DIRS) if (!Float.isNaN(structRay(s, x, y + h, z, d[0], 0f, d[1], r))) return 4;
            if (!Float.isNaN(structRay(s, x, y + HEIGHT, z, 0f, -1f, 0f, HEIGHT - 0.1f))) return 4;
        }
        for (float[] d : DIRS) {
            float t = FallProbe.terrainTop(x + d[0] * r, z + d[1] * r);
            if (!Float.isNaN(t) && t > y + 1.0f && t < y + HEIGHT + 2f) return 5;
        }
        return 0;
    }

    private static Body bodyAt(Scene sc, float x, float y, float z, float scale) {
        for (Body b : sc.bodies) {
            float dx = b.x - x, dz = b.z - z, dy = b.y - y;
            float r = b.r * scale;
            if (dy > -2.5f && dy < 2.5f && dx * dx + dz * dz < r * r) return b;
        }
        return null;
    }

    private static boolean lineClear(Scene sc, float ax, float ay, float az, float bx, float by, float bz, boolean[] inc) {
        float dx = bx - ax, dy = by - ay, dz = bz - az, len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.3f) return true;
        float ux = dx / len, uy = dy / len, uz = dz / len, l = len - 0.2f;
        if (staticHit(ax, ay, az, ux, uy, uz, l, inc)) return false;
        try { if (!Float.isNaN(Ground.terrainRay(ax, ay, az, ux, uy, uz, 0.05f, l, false, null))) return false; } catch (Throwable ignored) { }
        return !anyStructHit(sc, ax, ay, az, ux, uy, uz, l, true);
    }

    private static float water(float x, float z) {
        try { return FallProbe.liquidTop(x, z); } catch (Throwable e) { return Float.NaN; }
    }

    // ------------------------------------------------------------------ the query

    /**
     * The arrival spot near (tx, ty, tz). rMin..rMax = ring radii (m); keepTarget = the target itself when it is free; bindMode =
     * never above an object standing on the terrain (bindstones); selfSpace = the arriving character's object space (its own
     * objects never count), 0 = none. Never throws; Result.found false = nothing valid, the target returned.
     */
    public static Result find(float tx, float ty, float tz, float rMin, float rMax, boolean keepTarget, boolean bindMode, int selfSpace) {
        Result r = new Result();
        r.x = tx; r.y = ty; r.z = tz;
        queries++;
        if (!available()) { unavailable++; r.note = "unavailable on this host"; return r; }
        if (Float.isNaN(tx + ty + tz) || Float.isInfinite(tx + ty + tz)) { r.note = "target not finite"; return r; }
        try {
            return find0(r, tx, ty, tz, rMin, rMax, keepTarget, bindMode, selfSpace);
        } catch (Throwable e) {
            fallbacks++;
            r.note = "failed: " + e;
            return r;
        }
    }

    private static Result find0(Result r, float tx, float ty, float tz, float rMin, float rMax, boolean keepTarget, boolean bindMode, int selfSpace) {
        long t0 = System.nanoTime();
        // the static levels around the target: queue them, wait once (bounded) when they are not loaded yet
        dfhost.terrain.StaticWorld w = Ground.STATIC ? Ground.world() : null;
        float area = rMax + 4f;
        if (w != null && !w.prefetchReady(tx, ty, tz, area)) {
            try { w.raycast(tx - area, ty + 3f, tz - area, 2 * area, -12f, 2 * area, (float) Math.sqrt(8 * area * area + 144f), -1f, 1f, WAIT_MS); } catch (Throwable ignored) { }
        }
        Scene sc = gather(tx, ty + 0.9f, tz, rMax + GATHER_EXTRA, selfSpace);
        // the structure the target stands on / in (the bindstone, a ship deck) does not block the line of sight
        for (Struct s : sc.structs) if (!Float.isNaN(structRay(s, tx, ty + HEIGHT + 3f, tz, 0f, -1f, 0f, HEIGHT + 6f))) s.underTarget = true;
        float wt = water(tx, tz);
        boolean targetWet = !Float.isNaN(wt) && wt - ty > WADE;
        boolean[] inc = new boolean[1];
        if (keepTarget) {
            Body b = bodyAt(sc, tx, ty, tz, 1f);
            int cap = capsule(sc, tx, ty, tz, KEEP_R, inc);
            if (b == null && (cap == 0 || cap == 8)) {   // an unloaded level is no reason to move a player off the original spot
                kept++;
                r.found = true;
                r.note = "target free";
                return r;
            }
            r.note = b != null ? "target occupied by " + b.what : "target inside " + REJECT[cap];
            inc[0] = false;
        }
        int[] out = new int[2];
        int[] why = new int[REJECT.length];
        float ay = ty + LOS_H;
        float start = Math.max(rMin, keepTarget ? 1f : 0.5f);
        for (float rad = start; rad <= rMax + 1e-3f; rad += RING_STEP) {
            int n = Math.max(6, (int) Math.ceil(2 * Math.PI * rad / POINT_GAP));
            double a0 = RND.nextDouble() * 2 * Math.PI;
            for (int i = 0; i < n; i++) {
                double a = a0 + i * 2 * Math.PI / n;
                float rr = rad + (float) (RND.nextDouble() - 0.5) * 0.4f;
                float x = tx + (float) Math.cos(a) * rr, z = tz + (float) Math.sin(a) * rr;
                r.tried++;
                float g = FallProbe.support(x, ty, z, Math.min(2.5f, 0.6f + 0.4f * rr), 3f + rr, out);
                if (Float.isNaN(g)) { why[out[1] == 1 ? 8 : 0]++; continue; }
                if (bindMode) {
                    float t = FallProbe.terrainTop(x, z);
                    if (!Float.isNaN(t) && g > t + 1.5f) { why[1]++; continue; }
                }
                if (!targetWet) {
                    float wl = water(x, z);
                    if (!Float.isNaN(wl) && wl - g > WADE) { why[2]++; continue; }
                }
                if (bodyAt(sc, x, g, z, 1f) != null) { why[6]++; continue; }
                inc[0] = false;
                int cap = capsule(sc, x, g, z, BODY_R, inc);
                if (cap != 0) { why[cap]++; continue; }
                inc[0] = false;
                if (!lineClear(sc, tx, ay, tz, x, g + LOS_H, z, inc) || inc[0]) { why[inc[0] ? 8 : 7]++; continue; }
                r.x = x; r.y = g + 0.05f; r.z = z;
                r.found = true; r.moved = true;
                moved++;
                r.note = String.format(Locale.ROOT, "%s -> %.1f m away (%s ground), %d candidates, %d bodies / %d structures near, %.1f ms%s",
                        r.note == null ? "ring" : r.note, Math.sqrt((x - tx) * (x - tx) + (z - tz) * (z - tz)), FallProbe.sourceName(out[0]),
                        r.tried, sc.bodies.size(), sc.structs.size(), (System.nanoTime() - t0) / 1e6, rejects(why));
                for (int k = 0; k < why.length; k++) reject[k] += why[k];
                return r;
            }
        }
        fallbacks++;
        for (int k = 0; k < why.length; k++) reject[k] += why[k];
        r.note = String.format(Locale.ROOT, "%sNO valid spot in %.1f..%.1f m: %d candidates, %d bodies / %d structures near, %.1f ms%s",
                r.note == null ? "" : r.note + "; ", rMin, rMax, r.tried, sc.bodies.size(), sc.structs.size(), (System.nanoTime() - t0) / 1e6, rejects(why));
        return r;
    }

    private static String rejects(int[] why) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < why.length; k++) if (why[k] > 0) b.append(b.length() == 0 ? "; rejected " : ", ").append(REJECT[k]).append('=').append(why[k]);
        return b.toString();
    }

    /**
     * Check only (mount spawns): another player / creature body within radius of (x, y, z) - its own clearance or radius, whichever
     * is bigger. selfSpace = objects to ignore (0 = none). False when the index is not available.
     */
    public static boolean occupied(float x, float y, float z, float radius, int selfSpace) {
        if (!available()) return false;
        try {
            Scene sc = gather(x, y + 0.9f, z, radius + 8f, selfSpace);
            return bodyAt(sc, x, y, z, Math.max(1f, radius / CLEAR)) != null;
        } catch (Throwable e) {
            return false;
        }
    }

    public static String report() {
        return "safe arrival: queries=" + queries + " kept=" + kept + " moved=" + moved + " fallbacks=" + fallbacks + " unavailable=" + unavailable
                + rejects(reject);
    }
}
