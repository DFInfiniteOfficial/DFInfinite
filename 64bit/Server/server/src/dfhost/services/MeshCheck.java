package dfhost.services;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [ai review 2026-10-23, notes/ai_review_2026-10-23.md] TEST ONLY: for every "navmesh (random )path nm_X ... from (x, y, z)
 * ... PATH_NO_SOURCE|PATH_NO_DESTINATION" line of an AI log, where the point is relative to its spawnpoint's mesh: mesh
 * height straight below/above within 40 m (dy) and the 3D distance to the nearest mesh point within 60 m.
 *   java -cp ... dfhost.services.MeshCheck <log> [filter] [max]     (cwd data/dev)
 */
public final class MeshCheck {
    /** -stats PREFIX x,y,z: every spawnpoint of the table whose name starts with PREFIX - mesh triangles, walkable XZ area,
     *  bounds, and a path from the spawnpoint to the point x,y,z (the arrival) through its own mesh. */
    static void stats(String prefix, float[] arrival) throws Exception {
        DataFiles df = new DataFiles(NativeServices.DATA_ROOT);
        Map<String, float[]> sps = NavMesh.spawnpoints(new File(NativeServices.DATA_ROOT, "xml-files/zones/dynamic_objects_spawnpoints.xml"));
        for (Map.Entry<String, float[]> e : new java.util.TreeMap<String, float[]>(sps).entrySet()) {
            if (!e.getKey().startsWith(prefix)) continue;
            String dir = System.getProperty("meshDir");
            File f = dir != null && new File(dir, "nm_" + e.getKey()).isFile() ? new File(dir, "nm_" + e.getKey()) : df.navMesh("nm_" + e.getKey());
            if (f == null) { System.out.println(e.getKey() + ": NO MESH"); continue; }
            NavMesh nm = NavMesh.load(f);
            double area = 0;
            for (int t = 0; t < nm.triCount; t++)
                area += Math.abs((nm.vx(t, 1) - nm.vx(t, 0)) * (nm.vz(t, 2) - nm.vz(t, 0)) - (nm.vz(t, 1) - nm.vz(t, 0)) * (nm.vx(t, 2) - nm.vx(t, 0))) / 2;
            float[] p = e.getValue();
            NavMesh.PathResult r = nm.path(p, arrival, false, new java.util.Random(1));
            double len = 0;
            for (int i = 2; i < r.xz.length; i += 2) len += Math.hypot(r.xz[i] - r.xz[i - 2], r.xz[i + 1] - r.xz[i - 1]);
            System.out.println(String.format("%s at (%.1f, %.1f, %.1f): %d tris, area %.0f m2, x %.0f..%.0f y %.1f..%.1f z %.0f..%.0f, to arrival: %s",
                    e.getKey(), p[0], p[1], p[2], nm.triCount, area, nm.bounds[0], nm.bounds[3], nm.bounds[1], nm.bounds[4], nm.bounds[2], nm.bounds[5],
                    r.src < 0 ? "NO SOURCE" : r.dst < 0 ? "arrival not on mesh" : r.xz.length == 0 ? "no connection" : String.format("path %.0f m (straight %.0f m)", len, Math.hypot(p[0] - arrival[0], p[2] - arrival[2]))));
        }
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("-stats")) {
            String[] q = a[2].split(",");
            stats(a[1], new float[] { Float.parseFloat(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]) });
            System.exit(0);
        }
        String filter = a.length > 1 ? a[1] : "";
        int max = a.length > 2 ? Integer.parseInt(a[2]) : 40;
        Pattern P = Pattern.compile("navmesh (random path|path) (nm_\\S+) handle=\\d+ for \\S+ from \\(([-\\d.]+), ([-\\d.]+), ([-\\d.]+)\\)(?: to \\(([-\\d.]+), ([-\\d.]+), ([-\\d.]+)\\))?.*(PATH_NO_SOURCE|PATH_NO_DESTINATION)");
        DataFiles df = new DataFiles(NativeServices.DATA_ROOT);
        Map<String, NavMesh> meshes = new HashMap<String, NavMesh>();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(a[0])), "UTF-8"));
        String line; int n = 0;
        while ((line = r.readLine()) != null) {
            Matcher m = P.matcher(line);
            if (!m.find() || !m.group(2).contains(filter)) continue;
            NavMesh nm = meshes.get(m.group(2));
            if (nm == null) { nm = NavMesh.load(df.navMesh(m.group(2))); meshes.put(m.group(2), nm); }
            boolean src = m.group(9).equals("PATH_NO_SOURCE");
            float x = Float.parseFloat(src ? m.group(3) : m.group(6)), y = Float.parseFloat(src ? m.group(4) : m.group(7)), z = Float.parseFloat(src ? m.group(5) : m.group(8));
            NavMesh.Hit up = nm.rayDown(x, y + 40, z, 40), dn = nm.rayDown(x, y, z, 40), ne = nm.nearest(x, y, z, 60);
            if (n++ < max) System.out.println(String.format("%s %s %s point (%.1f, %.1f, %.1f): mesh above %s below %s nearest %s",
                    m.group(2), m.group(1), m.group(9), x, y, z,
                    up == null ? "-" : String.format("+%.1f", up.y - y), dn == null ? "-" : String.format("%.1f", dn.y - y),
                    ne == null ? "> 60 m" : String.format("%.1f m at (%.1f, %.1f, %.1f)", Math.sqrt((ne.x - x) * (ne.x - x) + (ne.y - y) * (ne.y - y) + (ne.z - z) * (ne.z - z)), ne.x, ne.y, ne.z)));
        }
        for (Map.Entry<String, NavMesh> e : meshes.entrySet()) {
            NavMesh nm = e.getValue();
            System.out.println(e.getKey() + " bounds " + java.util.Arrays.toString(nm.bounds));
        }
        System.exit(0);
    }
}
