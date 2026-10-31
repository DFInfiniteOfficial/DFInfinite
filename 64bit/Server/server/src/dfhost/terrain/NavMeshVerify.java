package dfhost.terrain;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Verification of generated navmesh files with the production reader (via {@link Official}) and the acceptance
 * comparison against the 76 shipped meshes.
 *
 * verify(): the file parses to its exact length with range checks, validate() reports nothing (adjacency symmetric
 * and edge-sharing, tree covers each triangle once, boxes nest, root box = vertex bounds), one connected component,
 * the spawnpoint lies inside the XZ bounds and locates within 15 m (mode 3, the path-source rule), randomPoints()
 * yields spawn positions that all lie on the mesh, paths spawnpoint -> spawn positions and random paths succeed and
 * stay over the mesh (checkPath).
 *
 * compare(): generated vs shipped mesh for the same spawnpoint: XZ coverage both ways on a 1 m sample grid, height
 * difference where both cover, and path success on the generated mesh between pairs of spawn positions drawn from
 * the shipped mesh.
 */
public final class NavMeshVerify {
    private NavMeshVerify() {}

    public static String verify(Official o, File f, Tiles.Spawnpoint sp, TerrainHeight th) {
        Object m;
        try { m = o.load(f); } catch (IOException e) { return "FAIL load: " + e.getMessage(); }
        List<String> errs = o.validate(m);
        if (!errs.isEmpty()) return "FAIL validate: " + errs;
        int[] comps = o.compSize(m);
        if (comps.length != 1) return "FAIL " + comps.length + " connected components";
        float[] b = o.bounds(m);
        // the 76 shipped meshes all hold their spawnpoint inside the XZ bounds; a spawnpoint placed in the rock of a cave
        // piece or on a tower may sit beside its mesh - the native path source rule reaches 15 m
        float outX = Math.max(0, Math.max(b[0] - sp.x, sp.x - b[3])), outZ = Math.max(0, Math.max(b[2] - sp.z, sp.z - b[5]));
        if (Math.sqrt(outX * outX + outZ * outZ) > 15.0) return String.format(Locale.ROOT, "FAIL spawnpoint %.1f m outside the XZ bounds", Math.sqrt(outX * outX + outZ * outZ));
        Random rnd = new Random(7);
        int near = o.locate(m, sp.x, sp.y, sp.z, 3);
        boolean ray = o.locate(m, sp.x, sp.y, sp.z, 0) >= 0;
        float[][] pts = o.randomPoints(m, sp.x, sp.y, sp.z, sp.radius, 100, rnd);
        if (pts.length == 0) return "FAIL no spawn positions";
        int off = 0;
        for (float[] q : pts) if (o.locate(m, q[0], q[1], q[2], 0) < 0) off++;
        if (off > 0) return "FAIL " + off + " spawn positions not on the mesh";
        int pathsOk = 0, pathsTried = 0, rpOk = 0;
        // path sources: the spawnpoint itself when it locates (15 m), else the first spawn position (a spawnpoint placed
        // more than 15 m above the ground - a tower top, a placed object we do not have - cannot be a path source natively either)
        float[] from = near >= 0 ? new float[] { sp.x, sp.y, sp.z } : pts[0];
        float meshBelow = o.surfaceAt(m, sp.x, sp.z);
        String warn = near >= 0 ? "" : String.format(Locale.ROOT, " WARN spawnpoint %.1f m above the mesh, not a path source;", Float.isNaN(meshBelow) ? sp.y - th.heightFor(sp, sp.x, sp.z) : sp.y - meshBelow);
        String pathErr = null;
        for (int i = 0; i < 8; i++) {
            pathsTried++;
            Official.Path p = o.path(m, from, pts[rnd.nextInt(pts.length)], false, rnd);
            if (p.ok) { pathsOk++; if (p.err != null && pathErr == null) pathErr = p.err; }
        }
        for (int i = 0; i < 3; i++) {
            Official.Path p = o.randomPath(m, from, i == 2, rnd);
            if (p.ok) { rpOk++; if (p.err != null && pathErr == null) pathErr = p.err; }
        }
        if (pathErr != null) return "FAIL path leaves the mesh: " + pathErr;
        if (pathsOk < pathsTried) return "FAIL paths " + pathsOk + "/" + pathsTried;
        if (rpOk < 3) return "FAIL random paths " + rpOk + "/3";
        float ground = th.heightFor(sp, sp.x, sp.z);
        return String.format(Locale.ROOT, "OK%s tris=%d verts=%d ray=%s spawnPts=%d paths %d/%d random %d/3 (spawn y - ground %.1f m)",
                warn, o.triCount(m), o.vertCount(m), ray, pts.length, pathsOk, pathsTried, rpOk, sp.y - ground);
    }

    /**
     * The _hmp height map the way eqw reads it: header fields consistent with the mesh grid (MJ = round(x - R),
     * MK = round(z - R), Ne = MZ^2, MW = cell), at least as many cells with a height as the mesh covers, every mesh
     * vertex within 1.5 cells of a cell whose height is within the quantisation step of the vertex (the map is the
     * highest hit, so a vertex may lie below it where something hangs over the ground).
     */
    public static String verifyHeightMap(File hmp, File mesh, Tiles.Spawnpoint sp, int gridSize) {
        try {
            float[][] hh = new float[1][];
            float[] h = NavMeshGen.readHeightMap(hmp, hh);
            int mj = (int) h[0], mk = (int) h[1], mz = (int) h[3];
            float mw = h[4];
            if (gridSize > 0 && mz != gridSize) return "FAIL hmp MZ " + mz + " != grid " + gridSize;
            NavMeshGen.Params p = NavMeshGen.params(sp.navMeshType);
            if (Math.abs(mw - p.cell) > 1e-4f) return "FAIL hmp MW " + mw + " != " + p.cell;
            int cells = 0;
            for (float v : hh[0]) if (!Float.isNaN(v)) cells++;
            NmFile nm = NmFile.read(mesh);
            int bad = 0;
            for (int i = 0; i < nm.v.length; i += 3) {
                int ci = Math.round((nm.v[i] - mj) / mw), cj = Math.round((nm.v[i + 2] - mk) / mw);
                boolean ok = false, any = false;
                for (int dj = -1; dj <= 1 && !ok; dj++) for (int di = -1; di <= 1 && !ok; di++) {
                    int a = ci + di, b = cj + dj;
                    if (a < 0 || b < 0 || a >= mz || b >= mz) continue;
                    float hv = hh[0][b * mz + a];
                    if (Float.isNaN(hv)) continue;
                    any = true;
                    if (hv >= nm.v[i + 1] - mw / 3f - 0.01f) ok = true;
                }
                // rim vertices (soft rim outside the sphere, which rr.mB does not record) have no cell at all: not an error
                if (any && !ok) bad++;
            }
            if (bad > nm.vertCount() / 100) return "FAIL hmp: " + bad + " of " + nm.vertCount() + " mesh vertices above the height map";
            return String.format(Locale.ROOT, "hmp OK (%d cells, MD %s, %.1f..%.1f m, %d vertices below the map)", cells, h[5] == Float.MAX_VALUE ? "none" : String.format(Locale.ROOT, "%.2f", h[5]), h[6], h[7], bad);
        } catch (IOException e) {
            return "FAIL hmp: " + e.getMessage();
        }
    }

    /** Comparison result of a generated mesh against the shipped one. */
    public static final class Cmp {
        public String name;
        public int shippedTris, ourTris;
        public int samplesShipped, samplesOurs, both, onlyShipped, onlyOurs;
        public float recall, precision;     // both / shipped, both / ours
        public float[] dAbs;                 // |ours - shipped| where both
        public int pathsTried, pathsOk, pathsOkShipped;
        public float[] terrErrShipped, terrErrOurs;   // |mesh surface - terrain| on the sample grid
        public String toString() {
            Arrays.sort(dAbs); Arrays.sort(terrErrShipped); Arrays.sort(terrErrOurs);
            int n = dAbs.length;
            return String.format(Locale.ROOT, "%-18s tris %6d vs %6d | coverage: recall %5.1f%% precision %5.1f%% | |dy| median %.2f p90 %.2f p99 %.2f (n=%d) | vs terrain median/p90: shipped %.2f/%.2f ours %.2f/%.2f | paths ours %d/%d shipped %d/%d",
                    name, ourTris, shippedTris, 100 * recall, 100 * precision, n == 0 ? 0 : dAbs[n / 2], n == 0 ? 0 : dAbs[9 * n / 10], n == 0 ? 0 : dAbs[99 * n / 100], n,
                    pct(terrErrShipped, 0.5), pct(terrErrShipped, 0.9), pct(terrErrOurs, 0.5), pct(terrErrOurs, 0.9),
                    pathsOk, pathsTried, pathsOkShipped, pathsTried);
        }
        static float pct(float[] a, double q) { return a.length == 0 ? Float.NaN : a[Math.min(a.length - 1, (int) (a.length * q))]; }
    }

    private static float closest(float[] a, int na, float[] b, int nb) {
        float best = Float.MAX_VALUE;
        for (int i = 0; i < na; i++) for (int j = 0; j < nb; j++) best = Math.min(best, Math.abs(a[i] - b[j]));
        return best;
    }

    public static Cmp compare(Official o, File ours, File shipped, Tiles.Spawnpoint sp, TerrainHeight th) throws IOException {
        Cmp c = new Cmp();
        c.name = sp.navMeshName;
        Object a = o.load(ours), s = o.load(shipped);
        NmFile na = NmFile.read(ours), ns = NmFile.read(shipped);
        c.ourTris = o.triCount(a); c.shippedTris = o.triCount(s);
        float[] bs = o.bounds(s), ba = o.bounds(a);
        float x0 = Math.min(bs[0], ba[0]), x1 = Math.max(bs[3], ba[3]), z0 = Math.min(bs[2], ba[2]), z1 = Math.max(bs[5], ba[5]);
        float step = Math.max(1f, (x1 - x0) / 400f);
        java.util.ArrayList<Float> d = new java.util.ArrayList<Float>(), es = new java.util.ArrayList<Float>(), ea = new java.util.ArrayList<Float>();
        float[] hS = new float[16], hA = new float[16], g = new float[16];
        for (float z = z0 + step / 2; z < z1; z += step) {
            for (float x = x0 + step / 2; x < x1; x += step) {
                // all layers of both meshes (caves under overhanging plateaus), matched by the closest pair
                int nS = ns.heightsAt(x, z, hS), nA = na.heightsAt(x, z, hA);
                boolean inS = nS > 0, inA = nA > 0;
                TerrainTile tile = th.tileAt(x, z);
                int nG = tile == null ? 0 : tile.solidSurfaces(x, z, g);
                if (nG > 0) {
                    if (inS) es.add(closest(hS, nS, g, nG));
                    if (inA) ea.add(closest(hA, nA, g, nG));
                }
                if (inS) c.samplesShipped++;
                if (inA) c.samplesOurs++;
                if (inS && inA) { c.both++; d.add(closest(hA, nA, hS, nS)); }
                else if (inS) c.onlyShipped++;
                else if (inA) c.onlyOurs++;
            }
        }
        c.recall = c.samplesShipped == 0 ? 0 : c.both / (float) c.samplesShipped;
        c.precision = c.samplesOurs == 0 ? 0 : c.both / (float) c.samplesOurs;
        c.dAbs = new float[d.size()];
        for (int i = 0; i < c.dAbs.length; i++) c.dAbs[i] = d.get(i);
        c.terrErrShipped = new float[es.size()];
        for (int i = 0; i < es.size(); i++) c.terrErrShipped[i] = es.get(i);
        c.terrErrOurs = new float[ea.size()];
        for (int i = 0; i < ea.size(); i++) c.terrErrOurs[i] = ea.get(i);
        // paths between spawn positions of the shipped mesh
        Random rnd = new Random(11);
        float[][] pts = o.randomPoints(s, sp.x, sp.y, sp.z, sp.radius, 60, rnd);
        for (int i = 0; i + 1 < pts.length && c.pathsTried < 30; i += 2) {
            c.pathsTried++;
            if (o.path(a, pts[i], pts[i + 1], false, rnd).ok) c.pathsOk++;
            if (o.path(s, pts[i], pts[i + 1], false, rnd).ok) c.pathsOkShipped++;
        }
        return c;
    }

    /**
     * How much of a mesh lies inside placed objects: samples on a 1 m grid over the mesh (every layer); a sample is
     * "blocked" when the ground model with placed geometry has a solid surface between 0.3 and 6 m above the mesh
     * surface there (a wall, a house, a rock the mesh runs through). Returns {samples, blocked}.
     */
    public static int[] obstacleSamples(NmFile nm, TerrainHeight th, Tiles.Spawnpoint sp) {
        float[] b = nm.bounds();
        float step = Math.max(1f, Math.max(b[3] - b[0], b[5] - b[2]) / 300f);
        float[] hs = new float[16], all = new float[48];
        int samples = 0, blocked = 0;
        boolean dungeon = th.isDungeon(sp);
        TerrainTile fixed = dungeon ? th.tile(th.levelOf(sp)) : null;
        for (float z = b[2] + step / 2; z < b[5]; z += step) {
            for (float x = b[0] + step / 2; x < b[3]; x += step) {
                int n = nm.heightsAt(x, z, hs);
                if (n == 0) continue;
                TerrainTile tile = fixed != null ? fixed : th.tileAt(x, z);
                int na = tile == null ? 0 : tile.allSurfaces(x, z, all);
                for (int k = 0; k < n; k++) {
                    samples++;
                    for (int a = 0; a < na; a++) if (all[a] > hs[k] + 0.3f && all[a] <= hs[k] + 6f) { blocked++; break; }
                }
            }
        }
        return new int[] { samples, blocked };
    }

    /**
     * -compare oldDir newDir [-list file]: for every mesh present in both folders, the obstacle fraction of the old
     * (terrain-only) and the new (terrain + placed) mesh, the triangle counts and a replace / keep decision:
     * replace when the old mesh runs through placed geometry (>= 2 % of its samples) and the new one does so at least
     * a third less, and the new mesh stays within the triangle budget: at most max(4 x old, 24,000) and 60,000
     * triangles, or 100,000 when the old mesh was mostly inside objects (>= 20 %, a town).
     */
    static void compareFolders(TerrainHeight th, Official o, File oldDir, File newDir, File list) throws Exception {
        java.util.Map<String, Tiles.Spawnpoint> byMesh = new java.util.HashMap<String, Tiles.Spawnpoint>();
        for (Tiles.Spawnpoint sp : th.tiles.spawnpoints()) byMesh.put(sp.navMeshName.toLowerCase(Locale.ROOT), sp);
        File[] files = newDir.listFiles();
        Arrays.sort(files);
        java.io.PrintStream out = list == null ? null : new java.io.PrintStream(new java.io.FileOutputStream(list), true, "UTF-8");
        int both = 0, replace = 0, onlyNew = 0;
        long oldTrisSum = 0, newTrisSum = 0, replTrisOld = 0, replTrisNew = 0;
        double oldBlockedSum = 0, newBlockedSum = 0;
        for (File nf : files) {
            String name = nf.getName();
            if (!name.startsWith("nm_") || name.endsWith("_hmp")) continue;
            Tiles.Spawnpoint sp = byMesh.get(name.toLowerCase(Locale.ROOT));
            if (sp == null) continue;
            File of = new File(oldDir, name);
            NmFile nn = NmFile.read(nf);
            if (!of.isFile()) { onlyNew++; System.out.println(String.format(Locale.ROOT, "%-28s NEW   tris %6d (no pass-1 mesh)", name, nn.triCount())); continue; }
            NmFile on = NmFile.read(of);
            int[] ob = obstacleSamples(on, th, sp), nb = obstacleSamples(nn, th, sp);
            double of1 = ob[0] == 0 ? 0 : 100.0 * ob[1] / ob[0], nf1 = nb[0] == 0 ? 0 : 100.0 * nb[1] / nb[0];
            both++;
            oldTrisSum += on.triCount(); newTrisSum += nn.triCount(); oldBlockedSum += of1; newBlockedSum += nf1;
            boolean budget = (nn.triCount() <= Math.max(4L * on.triCount(), 24000L) && nn.triCount() <= 60000) || (of1 >= 20.0 && nn.triCount() <= 100000);
            boolean better = of1 >= 2.0 && nf1 <= of1 * 0.67 && budget;
            if (better) { replace++; replTrisOld += on.triCount(); replTrisNew += nn.triCount(); }
            String line = String.format(Locale.ROOT, "%-28s %s tris %6d -> %6d | inside placed geometry %5.1f%% -> %5.1f%% (of %d / %d samples)", name, better ? "REPLACE" : "keep   ", on.triCount(), nn.triCount(), of1, nf1, ob[0], nb[0]);
            System.out.println(line);
            if (out != null && better) out.println(name);
        }
        if (out != null) out.close();
        System.out.println(String.format(Locale.ROOT, "COMPARE: %d meshes in both folders, %d new only; replace %d (their triangles %d -> %d); all: triangles %d -> %d, mean inside-placed %.2f%% -> %.2f%%",
                both, onlyNew, replace, replTrisOld, replTrisNew, oldTrisSum, newTrisSum, both == 0 ? 0 : oldBlockedSum / both, both == 0 ? 0 : newBlockedSum / both));
    }

    /**
     * java -cp classes;test1048.jar dfhost.terrain.NavMeshVerify [-root dfdata] [-gen dir] : verifies every nm_ file in
     * the generated folder with the production reader and compares those that also exist in pathgraphs/.
     * -compare oldDir newDir [-list file]: pass-1 vs pass-2 folders (see compareFolders).
     */
    public static void main(String[] args) throws Exception {
        String root = TerrainHeight.DEFAULT_ROOT;
        String gen = null, cmpOld = null, cmpNew = null, list = null;
        boolean heap = false;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("-root")) root = args[++i];
            else if (args[i].equals("-gen")) gen = args[++i];
            else if (args[i].equals("-heap")) heap = true;
            else if (args[i].equals("-compare")) { cmpOld = args[++i]; cmpNew = args[++i]; }
            else if (args[i].equals("-list")) list = args[++i];
        }
        File rootF = new File(root);
        if (cmpOld != null) {
            TerrainHeight th = new TerrainHeight(rootF, true, 12);
            th.placed = new LevelObjects(rootF);
            th.placedEverywhere = true;
            compareFolders(th, new Official(), new File(cmpOld), new File(cmpNew), list == null ? null : new File(list));
            return;
        }
        File genDir = gen != null ? new File(gen) : new File(rootF, "pathgraphs_generated");
        File shipped = new File(rootF, "pathgraphs");
        TerrainHeight th = new TerrainHeight(rootF, true, 24);
        Official o = new Official();
        java.util.Map<String, Tiles.Spawnpoint> byMesh = new java.util.HashMap<String, Tiles.Spawnpoint>();
        for (Tiles.Spawnpoint sp : th.tiles.spawnpoints()) byMesh.put(sp.navMeshName.toLowerCase(Locale.ROOT), sp);
        File[] files = genDir.listFiles();
        if (files == null) { System.out.println("no folder " + genDir); System.exit(2); }
        Arrays.sort(files);
        int n = 0, fail = 0, compared = 0;
        double recall = 0, precision = 0, pathsOk = 0, pathsTried = 0, pathsShipped = 0;
        java.util.ArrayList<Float> allD = new java.util.ArrayList<Float>();
        long tris = 0;
        int hmps = 0;
        List<Object> held = heap ? new java.util.ArrayList<Object>() : null;
        for (File f : files) {
            if (!f.getName().startsWith("nm_") || f.getName().indexOf('.') >= 0 || f.getName().endsWith("_hmp")) continue;
            Tiles.Spawnpoint sp = byMesh.get(f.getName().toLowerCase(Locale.ROOT));
            if (sp == null) { System.out.println(f.getName() + " FAIL no such spawnpoint"); fail++; continue; }
            n++;
            String v = verify(o, f, sp, th);
            File hf = new File(f.getPath() + "_hmp");
            if (hf.isFile()) {
                hmps++;
                String hv = verifyHeightMap(hf, f, sp, -1);
                v = hv.startsWith("FAIL") ? (v.startsWith("FAIL") ? v + "; " + hv : hv) : v + " " + hv;
            }
            if (v.startsWith("FAIL")) fail++;
            else {
                Object mesh = o.load(f);
                tris += o.triCount(mesh);
                if (held != null) held.add(mesh);
            }
            File sf = new File(shipped, f.getName());
            String cmp = "";
            if (sf.isFile()) {
                Cmp c = compare(o, f, sf, sp, th);
                compared++;
                recall += c.recall; precision += c.precision; pathsOk += c.pathsOk; pathsTried += c.pathsTried; pathsShipped += c.pathsOkShipped;
                for (float x : c.dAbs) allD.add(x);
                cmp = "\n    vs shipped: " + c;
            }
            System.out.println(f.getName() + " " + v + cmp);
        }
        String dstat = "";
        if (!allD.isEmpty()) {
            float[] d = new float[allD.size()];
            for (int i = 0; i < d.length; i++) d[i] = allD.get(i);
            Arrays.sort(d);
            int w05 = 0, w1 = 0, w2 = 0;
            for (float x : d) { if (x < 0.5f) w05++; if (x < 1f) w1++; if (x < 2f) w2++; }
            dstat = String.format(Locale.ROOT, "; |dy| where both cover: median %.2f p90 %.2f p99 %.2f, <0.5 m %.1f%%, <1 m %.1f%%, <2 m %.1f%% (n=%d)",
                    d[d.length / 2], d[9 * d.length / 10], d[99 * d.length / 100], 100.0 * w05 / d.length, 100.0 * w1 / d.length, 100.0 * w2 / d.length, d.length);
        }
        String heapStat = "";
        if (held != null) {
            // what the AI node would hold after loading every mesh of the folder with the production reader
            System.gc(); System.gc();
            Runtime rt = Runtime.getRuntime();
            heapStat = String.format(Locale.ROOT, "; heap used with all %d meshes loaded (production reader): %d MB of max %d MB", held.size(), (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20);
        }
        System.out.println(String.format(Locale.ROOT, "NAVMESH VERIFY %s: %d generated files (%d with _hmp), %d failed, %d triangles; compared with %d shipped meshes: mean coverage recall %.1f%%, precision %.1f%%, paths on ours %d/%d (shipped %d/%d)%s%s",
                fail == 0 ? "PASSED" : "FAILED", n, hmps, fail, tris, compared, compared == 0 ? 0 : 100 * recall / compared, compared == 0 ? 0 : 100 * precision / compared,
                (int) pathsOk, (int) pathsTried, (int) pathsShipped, (int) pathsTried, dstat, heapStat));
        System.exit(fail == 0 ? 0 : 1);
    }
}
