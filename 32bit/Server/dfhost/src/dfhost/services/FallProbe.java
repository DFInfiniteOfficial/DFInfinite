package dfhost.services;

/**
 * [fall rescue 2026-10-23, notes/fall_rescue.md] Read-only ground queries for DfFallRescue (GameLogic node, game thread):
 * "is there anything a player could stand on under this point", "how high is the terrain here", "nearest navmesh point".
 * A thin public facade over {@link Ground} (package-private) and the services it already owns - the terrain height
 * service (shared tile cache, reached by reflection so Ground stays untouched), the static world BVH of placed level
 * geometry (roofs, bridges, dungeon floors) and the shipped navmeshes. Never loads files on the caller's thread except
 * a terrain tile on first touch (as Ground.heightAt does); a static level that is not loaded yet is queued and reported
 * as incomplete.
 */
public final class FallProbe {
    private FallProbe() { }

    public static final int SRC_NONE = 0, SRC_TERRAIN = 1, SRC_STATIC = 2, SRC_NAVMESH = 3;
    private static final String[] SRC = { "none", "terrain", "static", "navmesh" };

    public static String sourceName(int s) { return s >= 0 && s < SRC.length ? SRC[s] : "?"; }

    private static java.lang.reflect.Field terrainField;
    private static boolean terrainFieldFailed;

    /** Ground's own TerrainHeight instance (created on first use by Ground.terrainHeight), or null. */
    private static dfhost.terrain.TerrainHeight terrainSvc() {
        if (terrainFieldFailed) return null;
        try {
            if (terrainField == null) {
                Ground.terrainHeight(0f, 0f);   // creates the service if needed
                java.lang.reflect.Field f = Ground.class.getDeclaredField("terrainSvc");
                f.setAccessible(true);
                terrainField = f;
            }
            return (dfhost.terrain.TerrainHeight) terrainField.get(null);
        } catch (Throwable e) {
            terrainFieldFailed = true;
            NativeServices.log("fall probe: no terrain service: " + e);
            return null;
        }
    }

    /** Highest terrain surface at (x, z) (tile terrain + placed terrain pieces), NaN outside the terrain. */
    public static float terrainTop(float x, float z) { return Ground.terrainHeight(x, z); }

    /** Highest liquid surface at (x, z), NaN when none. */
    public static float liquidTop(float x, float z) {
        dfhost.terrain.TerrainHeight t = terrainSvc();
        if (t == null) return Float.NaN;
        try { return t.liquidAt(x, z); } catch (Throwable e) { return Float.NaN; }
    }

    /**
     * Highest up-facing surface a character could stand on at (x, z) between y - depth and y + above: every terrain
     * layer (cave floors under an overhang count, not only the top), static floors of placed level geometry (houses,
     * bridges, dungeon floors), shipped navmeshes. NaN when there is none. out[0] = source (SRC_*), out[1] = 1 when the
     * answer is incomplete (the static world is still starting or a level near the point is still loading; a NaN
     * then does NOT mean "nothing there").
     */
    public static float support(float x, float y, float z, float above, float depth, int[] out) {
        float top = y + above, bottom = y - depth;
        float best = Float.NaN;
        int src = SRC_NONE;
        boolean incomplete = false;
        // terrain layers
        dfhost.terrain.TerrainHeight t = terrainSvc();
        if (t != null) {
            try {
                dfhost.terrain.TerrainTile tile = t.tileAt(x, z);
                if (tile != null) {
                    float[] h = new float[32];
                    int n = tile.solidSurfaces(x, z, h);
                    for (int i = 0; i < n; i++) {
                        if (h[i] <= top && h[i] >= bottom) { best = h[i]; src = SRC_TERRAIN; break; }   // sorted descending
                    }
                }
            } catch (Throwable ignored) { }
        }
        // static level geometry (incl. dungeons ~2000 m below their entrances)
        if (Ground.STATIC) {
            dfhost.terrain.StaticWorld w = Ground.worldIfUp();
            if (w == null) { incomplete = true; Ground.startAsync(); }
            else {
                try {
                    if (!w.prefetchReady(x, y, z, 32f)) incomplete = true;
                    if (!w.prefetchReady(x, (top + bottom) / 2f, z, (top - bottom) / 2f + 1f)) incomplete = true;
                    float s = w.surfaceBelow(x, z, top, bottom, Ground.FLOOR_NY, 0L);
                    if (!Float.isNaN(s) && (Float.isNaN(best) || s > best)) { best = s; src = SRC_STATIC; }
                } catch (Throwable e) { incomplete = true; }
            }
        }
        // shipped navmeshes
        try {
            float nav = navBelow(x, top, z, top - bottom);
            if (!Float.isNaN(nav) && (Float.isNaN(best) || nav > best)) { best = nav; src = SRC_NAVMESH; }
        } catch (Throwable ignored) { }
        if (out != null && out.length >= 2) { out[0] = src; out[1] = incomplete ? 1 : 0; }
        return best;
    }

    private static java.lang.reflect.Method meshesMethod;

    @SuppressWarnings("unchecked")
    private static java.util.List<NavMesh> meshes() throws Exception {
        if (meshesMethod == null) {
            java.lang.reflect.Method m = Ground.class.getDeclaredMethod("meshes");
            m.setAccessible(true);
            meshesMethod = m;
        }
        return (java.util.List<NavMesh>) meshesMethod.invoke(null);
    }

    private static float navBelow(float x, float top, float z, float len) throws Exception {
        float best = Float.NaN;
        for (NavMesh m : meshes()) {
            if (x < m.bounds[0] || x > m.bounds[3] || z < m.bounds[2] || z > m.bounds[5]) continue;
            NavMesh.Hit h = m.rayDown(x, top, z, len);
            if (h != null && (Float.isNaN(best) || h.y > best)) best = h.y;
        }
        return best;
    }

    /** Closest point of a shipped navmesh to (x, y, z) within radius, as {x, y, z}, or null. */
    public static float[] nearestNav(float x, float y, float z, float radius) {
        try {
            float[] best = null;
            float bestD2 = radius * radius;
            for (NavMesh m : meshes()) {
                if (x < m.bounds[0] - radius || x > m.bounds[3] + radius || z < m.bounds[2] - radius || z > m.bounds[5] + radius
                        || y < m.bounds[1] - radius || y > m.bounds[4] + radius) continue;
                NavMesh.Hit h = m.nearest(x, y, z, radius);
                if (h == null) continue;
                float dx = h.x - x, dy = h.y - y, dz = h.z - z, d2 = dx * dx + dy * dy + dz * dz;
                if (d2 <= bestD2) { bestD2 = d2; best = new float[] { h.x, h.y, h.z }; }
            }
            return best;
        } catch (Throwable e) {
            return null;
        }
    }
}
