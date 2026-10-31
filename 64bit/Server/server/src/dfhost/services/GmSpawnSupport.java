package dfhost.services;

/**
 * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] Public entry for the default-package DfGmSpawn: which loaded
 * navmesh covers a world position. A GM spawnpoint needs a navmesh name for its hbt load request (eal.aze/hJ), and the
 * monster paths on it (bqq/gdi); without one the eal self-destructs (eal.a(cso) -> NOT_AVAILABLE).
 */
public final class GmSpawnSupport {
    private GmSpawnSupport() { }

    /**
     * Name of the navmesh (as the AI module's FileName, e.g. "nm_v20_spawns_01") that contains (x, y, z) - vertical
     * ray hit or within 15 m of the mesh - or, failing that, the nearest loaded mesh whose bounding box is within
     * maxDist metres. null when none qualifies or the services are not up.
     */
    public static String navMeshAt(float x, float y, float z, float maxDist) {
        NativeServices s = NativeServices.instance();
        if (s == null) return null;
        return s.ai.navMeshNameAt(x, y, z, maxDist);
    }

    /** [spawn health 2026-10-23] SensorService.typedPositions of this node (type, x, y, z per object), or null before the services run. */
    public static float[] objectPositions() {
        NativeServices s = NativeServices.instance();
        return s == null || s.sensors == null ? null : s.sensors.typedPositions();
    }
}
