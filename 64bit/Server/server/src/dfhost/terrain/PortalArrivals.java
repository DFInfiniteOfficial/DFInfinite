package dfhost.terrain;

import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [dungeon portals 2026-10-23, Source/notes/dungeon_portals.md section 7] Checks every portal arrival spot
 * (zones/dynamic_objects_portals.xml, Targets) against the floors of its level (TerrainHeight: tile terrain + placed
 * level objects; a dungeon target uses its dungeon level) and writes the corrected spots as Java source for DfPortal.
 *
 * Live finding 2026-10-23: the Ahu Ishtra entrance targets lie 3.5-6.5 m UNDER the dungeon floor (its spawnpoints and
 * props stand at -1985 .. -1987, the targets at -1990.9 .. -1993.9); the player arrived under the floor and fell out of
 * the world. Rules (per target, at its x/z unless said otherwise):
 *   OK      a walkable surface 0 .. 3 m below the target: kept as it is
 *   RAISE   no such surface, but one up to 8 m ABOVE the target (the target is under a floor): y = surface + 0.5
 *   MOVE    no surface within -8 .. +8 m here: the nearest x/z (rings of 1 m, up to 40 m) that has a surface within
 *           -8 .. +8 m of the target height: that spot, surface + 0.5
 *   Applied only to DUNGEON targets (y < -1000) that end up at least 1 m HIGHER and at most 25 m away (otherwise NOTE).
 *   KEEP    the target is in the air (nearest surface below > 3 m) or nothing was found: kept (on the surface this is a
 *           structure our extraction lacks - e.g. a dungeon entrance building - which the client has)
 * java -cp classes;test1048.jar dfhost.terrain.PortalArrivals [out.java [arrival_floors.tsv]]     (cwd: data/dev; prints a report)
 */
public final class PortalArrivals {
    public static void main(String[] args) throws Exception {
        File root = new File(TerrainHeight.DEFAULT_ROOT);
        TerrainHeight th = new TerrainHeight(root, true, 64);
        th.placed = new LevelObjects(root);
        File pf = new File(root, "xml-files/zones/dynamic_objects_portals.xml");
        byte[] buf = new byte[(int) pf.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(pf));
        try { in.readFully(buf); } finally { in.close(); }
        String s = new String(buf, "UTF-8");
        Matcher m = Pattern.compile("<SFLevelObjectPortal>(.*?)</SFLevelObjectPortal>", Pattern.DOTALL).matcher(s);
        Pattern vec = Pattern.compile("<SFVector3 X=\"([-0-9.eE]+)\" Y=\"([-0-9.eE]+)\" Z=\"([-0-9.eE]+)\"");
        List<String> rows = new ArrayList<String>();
        int ok = 0, raised = 0, moved = 0, kept = 0;
        while (m.find()) {
            String body = m.group(1);
            Matcher dn = Pattern.compile("<DisplayName>\\s*<SFString Value=\"([^\"]*)\"").matcher(body);
            String name = dn.find() ? dn.group(1) : "?";
            int tgt = body.indexOf("<Targets>");
            Matcher v = vec.matcher(body);
            while (v.find()) {
                if (v.start() < tgt) continue;
                String xs = v.group(1), ys = v.group(2), zs = v.group(3);
                float x = Float.parseFloat(xs), y = Float.parseFloat(ys), z = Float.parseFloat(zs);
                TerrainTile t = tileFor(th, x, y, z);
                if (t == null) { kept++; System.out.println(String.format(Locale.ROOT, "KEEP   %-22s [%.1f, %.1f, %.1f] no level", name, x, y, z)); continue; }
                float below = surface(t, x, z, y, 0f, 3f);
                if (!Float.isNaN(below)) { ok++; continue; }
                float above = surface(t, x, z, y, -8f, 0f);
                float nx = x, ny = Float.NaN, nz = z;
                String what;
                if (!Float.isNaN(above)) { ny = above + 0.5f; what = "RAISE"; raised++; }
                else if (Float.isNaN(surface(t, x, z, y, -8f, 8f))) {
                    float best = Float.NaN;
                    search:
                    for (int r = 1; r <= 40; r++) {
                        for (int k = 0; k < 8 * r; k++) {
                            double a = 2 * Math.PI * k / (8 * r);
                            float px = x + (float) (r * Math.cos(a)), pz = z + (float) (r * Math.sin(a));
                            TerrainTile pt = tileFor(th, px, y, pz);
                            if (pt == null) continue;
                            float f = surface(pt, px, pz, y, -8f, 8f);
                            if (!Float.isNaN(f)) { best = f; nx = px; nz = pz; break search; }
                        }
                    }
                    if (Float.isNaN(best)) { kept++; System.out.println(String.format(Locale.ROOT, "KEEP   %-22s [%.1f, %.1f, %.1f] no floor within 40 m", name, x, y, z)); continue; }
                    ny = best + 0.5f; what = "MOVE"; moved++;
                } else { kept++; System.out.println(String.format(Locale.ROOT, "KEEP   %-22s [%.1f, %.1f, %.1f] in the air (floor > 3 m below)", name, x, y, z)); continue; }
                float d = (float) Math.sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y) + (nz - z) * (nz - z));
                if (y > -1000f || ny < y + 1.0f || d > 25f) {
                    // only dungeon targets clearly UNDER a floor are changed: on the surface the client has structures our
                    // extraction lacks, a found floor at about the same height or lower is a gap in our data (the target
                    // stands on geometry we do not have), and more than 25 m away may be another room
                    System.out.println(String.format(Locale.ROOT, "NOTE   %-22s [%.1f, %.1f, %.1f] candidate %s [%.1f, %.1f, %.1f] (%.1f m) not applied", name, x, y, z, what, nx, ny, nz, d));
                    if (what.equals("RAISE")) raised--; else moved--;
                    kept++;
                    continue;
                }
                System.out.println(String.format(Locale.ROOT, "%-6s %-22s [%.1f, %.1f, %.1f] -> [%.1f, %.1f, %.1f] (%.1f m)", what, name, x, y, z, nx, ny, nz, d));
                rows.add(String.format(Locale.ROOT, "        {%sf, %sf, %sf, %.2ff, %.2ff, %.2ff},   // %s %s %.1f m", xs, ys, zs, nx, ny, nz, what, name, d));
            }
        }
        System.out.println(String.format("targets: ok %d, raised %d, moved %d, kept %d", ok, raised, moved, kept));
        // [2026-11-01] arrival_floors.tsv (dfhost.terrain.DungeonArrivalFloors): dungeon spots with no floor at all, moved onto a real one
        if (args.length > 1) {
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(args[1]), "UTF-8"));
            String ln;
            int extra = 0, replaced = 0;
            List<String> first = new ArrayList<String>();
            while ((ln = br.readLine()) != null) {
                String[] c = ln.split("	");
                if (c.length < 7) continue;
                // [2026-11-01 leftovers] a tsv row overrides PortalArrivals' own RAISE / MOVE row for the same data target
                // (DfPortal takes the first match): drop the own row, put the tsv rows first
                float kx = Float.parseFloat(c[0]), ky = Float.parseFloat(c[1]), kz = Float.parseFloat(c[2]);
                for (java.util.Iterator<String> it = rows.iterator(); it.hasNext(); ) {
                    String[] n = it.next().replace("{", "").replace("f", "").trim().split(",");
                    if (Math.abs(Float.parseFloat(n[0].trim()) - kx) < 0.05f && Math.abs(Float.parseFloat(n[1].trim()) - ky) < 0.05f && Math.abs(Float.parseFloat(n[2].trim()) - kz) < 0.05f) { it.remove(); replaced++; }
                }
                first.add(String.format(Locale.ROOT, "        {%sf, %sf, %sf, %sf, %sf, %sf},   // %s", c[0], c[1], c[2], c[3], c[4], c[5], c[6]));
                extra++;
            }
            rows.addAll(0, first);
            System.out.println("arrival_floors rows replacing own rows: " + replaced);
            br.close();
            System.out.println("arrival_floors rows: " + extra);
        }
        if (args.length > 0) {
            PrintStream ps = new PrintStream(new java.io.FileOutputStream(args[0]), false, "UTF-8");
            ps.println("/*");
            ps.println(" * GENERATED by dfhost.terrain.PortalArrivals (Source/notes/dungeon_portals.md section 7) - do not edit by hand.");
            ps.println(" * Portal arrival spots of zones/dynamic_objects_portals.xml that lie under a floor or in a void, with the floor");
            ps.println(" * spot DfPortal uses instead: {data x, y, z, new x, y, z}.");
            ps.println(" */");
            ps.println("final class DfPortalArrivals {");
            ps.println("    private DfPortalArrivals() {");
            ps.println("    }");
            ps.println();
            ps.println("    static final float[][] FIX = {");
            for (String r : rows) ps.println(r);
            ps.println("    };");
            ps.println("}");
            ps.close();
        }
    }

    /** The level a point belongs to: the smallest level (dungeon) whose box holds it, else the surface tile. */
    static TerrainTile tileFor(TerrainHeight th, float x, float y, float z) {
        Tiles.Level best = null;
        for (Tiles.Level l : th.tiles.levels)
            if (l.contains(x, z) && y >= l.minY - 5 && y <= l.maxY + 5 && (best == null || (l.maxY - l.minY) < (best.maxY - best.minY))) best = l;
        if (best == null) for (Tiles.Level l : th.tiles.levels) if (l.contains(x, z) && !l.name.contains("dungeon")) { best = l; break; }
        return best == null ? null : th.tile(best);
    }

    /** The walkable surface at (x, z) with y - surface in [minDrop, maxDrop] closest to y, or NaN. */
    static float surface(TerrainTile t, float x, float z, float y, float minDrop, float maxDrop) {
        float[] tmp = new float[64];
        int n = t.solidSurfaces(x, z, tmp);
        float best = Float.NaN;
        for (int i = 0; i < n; i++) {
            float d = y - tmp[i];
            if (d < minDrop || d > maxDrop) continue;
            if (Float.isNaN(best) || Math.abs(d) < Math.abs(y - best)) best = tmp[i];
        }
        return best;
    }
}
