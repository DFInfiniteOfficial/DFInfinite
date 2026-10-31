package dfhost.services;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

/**
 * AI module (SFAIModule) emulation. Requests extend fue (SFAIRequestBase: GUID = request GUID, ada = requesting
 * object, ia = type, factory gvi.xG); responses extend SFAIResponseBase (pt = request GUID, ada = requesting
 * object, cW = result, TQ = type, receivers switch on apS()). Native dispatcher: FUN_01246d50 (switch on the
 * proxy class id), "SFAIModule::handleAIRequests: Unknown AI request ClassID=%d GUID=%s" for anything else.
 *
 *  ia request (proxy id)              -> response (TQ, proxy id)  native handler  meaning
 *   1 hwl  (0x474)                    -> hns (4, 0x475)          FUN_01247ad0    is point in navmesh
 *   2 kh   (0x4a6)                    -> gnp (0, 0x472)          FUN_01247520    generate navmesh (runtime)
 *   3 hel  (0x46f)                    -> gnp (0, 0x472)          FUN_012472e0    generate navmesh from geometry
 *   4 bqq  (0x466)                    -> dvg (1, 0x473)          FUN_01247830    nav path A -> B
 *   5 gdi  (0x48a)                    -> cxz (2, 0x48b)          FUN_01247980    random path from A
 *   6 dki  (0x514)                    -> gnc (3, 0x515)          FUN_012471a0    random points in radius (spawn positions)
 *   7 hbt  (0x470)                    -> cso (5, 0x471)          FUN_01247690    load navmesh pathgraphs/<FileName>
 *   8 gqj  (0x494)                    -> hei (6, 0x5a6)          FUN_01247790    unload navmesh
 *   9 ewp  (0x5c1)                    -> (none)                  FUN_01246f70    write navmesh sizes file
 * Query handlers answer cW = -5 (0xfffffffb, SF_NOT_FOUND) when the navmesh handle is not loaded, else 0.
 * The queries run on the parsed navmesh ({@link NavMesh}); see Source/notes/navmesh_impl.md.
 */
final class AIService {
    private final NativeServices s;
    /** handle -> parsed navmesh; the native counter starts at 1 and every load gets a new handle (FUN_012be340). */
    private final Map<Integer, NavMesh> loaded = new HashMap<Integer, NavMesh>();
    /** parsed meshes by file path, shared by all handles (the spawnpoint re-loads after unload). */
    private final Map<String, NavMesh> cache = new HashMap<String, NavMesh>();
    private int nextHandle = 0;
    private final Random rnd = new Random(1048);

    /** Query counters for the report. */
    int nPointsReq, nPointsEmpty, nPointsTotal, nInside, nOutside, nPathReady, nPathNoSource, nPathNoDest, nPathNoConn, nRandReady, nRandFail;
    private int logPoints, logPaths, logInside;
    static final int LOG_POINTS = Integer.getInteger("dfhost.services.logNavPoints", 200);
    static final int LOG_PATHS = Integer.getInteger("dfhost.services.logNavPaths", 60);

    AIService(NativeServices s) { this.s = s; }

    synchronized int loadedCount() { return loaded.size(); }

    /**
     * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] Name (AI-module FileName) of the parsed navmesh that
     * covers (x, y, z): a vertical ray hit or a mesh point within 15 m (NavMesh.locate mode 3), the closest such hit
     * winning; else the mesh whose bounding box is nearest, if within maxDist metres; else null.
     */
    synchronized String navMeshNameAt(float x, float y, float z, float maxDist) {
        String best = null;
        float bestD2 = Float.MAX_VALUE;
        for (NavMesh m : cache.values()) {
            if (m == null) continue;
            NavMesh.Hit h = m.locate(x, y, z, 3);
            if (h == null) continue;
            float dx = h.x - x, dy = h.y - y, dz = h.z - z, d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; best = m.name; }
        }
        if (best != null) return best;
        bestD2 = maxDist * maxDist;
        for (NavMesh m : cache.values()) {
            if (m == null) continue;
            float dx = Math.max(0, Math.max(m.bounds[0] - x, x - m.bounds[3]));
            float dy = Math.max(0, Math.max(m.bounds[1] - y, y - m.bounds[4]));
            float dz = Math.max(0, Math.max(m.bounds[2] - z, z - m.bounds[5]));
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < bestD2) { bestD2 = d2; best = m.name; }
        }
        return best;
    }

    synchronized String navStats() {
        return String.format("navmesh queries: spawn-point requests=%d (empty=%d, points=%d) | inside=%d outside=%d"
                + " | nav paths ready=%d noSource=%d noDest=%d noConnection=%d | random paths ready=%d failed=%d | meshes parsed=%d"
                + " | native path shape=%s",   // [ai review 2026-10-23]
                nPointsReq, nPointsEmpty, nPointsTotal, nInside, nOutside, nPathReady, nPathNoSource, nPathNoDest, nPathNoConn,
                nRandReady, nRandFail, cache.size(), NavMesh.NATIVE_SHAPE);
    }

    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "ia");
        switch (type) {
            case 7: loadNavMesh(req, st); return true;
            case 8: unloadNavMesh(req, st); return true;
            case 6: randomPoints(req, st); return true;
            case 4: navPath(req, st, false); return true;
            case 5: navPath(req, st, true); return true;
            case 1: pointInNavMesh(req, st); return true;
            case 2: case 3: generate(req, st); return true;
            case 9: st.ignored++; return true;   // native writes a text file and answers nothing
            default:
                st.unknown++;
                s.unknown(req, "SFAIModule::handleAIRequests: Unknown AI request type " + type);
                return true;
        }
    }

    private Object response(String cls, Object req) {
        Object r = Refl.newInstance(cls);
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
        return r;
    }

    private void send(Object r, NativeServices.Stat st) {
        if (Refl.getInt(r, "cW") != NativeServices.SF_OK) st.failed++;
        st.answered++;
        s.sendAI(r);
    }

    private synchronized NavMesh mesh(int handle) {
        NavMesh m = loaded.get(handle);
        if (m != null && m.name.startsWith("pirate_deck_")) {   // [pirate ships 2026-10-28] a moving deck: the mesh at the hull's current pose
            NavMesh c = PirateDecks.mesh(m.name);
            if (c != null) return c;
        }
        return m;
    }

    private synchronized NavMesh parse(File f) {
        String key = f.getAbsolutePath();
        if (cache.containsKey(key)) return cache.get(key);
        NavMesh m = null;
        try {
            long t0 = System.nanoTime();
            m = NavMesh.load(f);
            NativeServices.log(String.format("services: navmesh %s parsed: %d triangles, %d vertices, %d tree nodes, %d component(s), bbox x %.1f..%.1f y %.1f..%.1f z %.1f..%.1f (%.1f ms)",
                    f.getName(), m.triCount, m.vertCount, m.nodeCount, m.compSize.length, m.bounds[0], m.bounds[3], m.bounds[1], m.bounds[4],
                    m.bounds[2], m.bounds[5], (System.nanoTime() - t0) / 1e6));
        } catch (IOException e) {
            NativeServices.log("services: navmesh " + f + " rejected: " + e.getMessage());
        }
        cache.put(key, m);
        return m;
    }

    private static String fmt(SFVector3 p) {
        return p == null ? "null" : String.format("(%.1f, %.1f, %.1f)", p.x, p.y, p.z);
    }

    private static float[] arr(SFVector3 p) { return new float[] { p.x, p.y, p.z }; }

    // ---------------------------------------------------------------- 7 load -> cso
    /**
     * FUN_01247690: copies ada/GUID, FileName; cLE = handle (>= 1) and cW = 0 when "dfdata\\pathgraphs\\<FileName>"
     * loads (version 1, magic 0xC5, structures parse), else cW = -5 and cLE = -1. dYQ = navmesh memory size (we
     * report the file size). With hRB the module also returns the geometry: dYP = triangle vertex indices,
     * dYR = vertices. The spawnpoint (eal.a(cso)) turns cW < 0 into NOT_AVAILABLE -> self-destruct.
     */
    private void loadNavMesh(Object req, NativeServices.Stat st) {
        String name = Refl.getStr(req, "FileName");
        boolean deck = name != null && name.startsWith("pirate_deck_");   // [pirate ships 2026-10-28] synthetic deck mesh (PirateDecks)
        File f = deck ? null : s.data.navMesh(name);
        NavMesh m = deck ? PirateDecks.mesh(name) : f == null ? null : parse(f);
        Object r = response("cso", req);
        Refl.set(r, "FileName", name);
        if (m != null) {
            int h;
            synchronized (this) { h = ++nextHandle; loaded.put(h, m); }
            Refl.set(r, "cW", NativeServices.SF_OK);
            Refl.set(r, "cLE", h);
            Refl.set(r, "dYQ", f == null ? 4096 : (int) Math.min(Integer.MAX_VALUE, f.length()));
            if (Refl.getBool(req, "hRB")) {
                SFVector3[] vs = new SFVector3[m.vertCount];
                for (int i = 0; i < vs.length; i++) vs[i] = new SFVector3(m.v[3 * i], m.v[3 * i + 1], m.v[3 * i + 2]);
                Refl.set(r, "dYP", m.idx.clone());
                Refl.set(r, "dYR", vs);
            }
        } else {
            Refl.set(r, "cW", NativeServices.SF_NOT_FOUND);
            Refl.set(r, "cLE", -1);
            Refl.set(r, "dYQ", 0);
        }
        send(r, st);
    }

    // ---------------------------------------------------------------- 8 unload -> hei
    /** FUN_01247790: copies ada/GUID and cLE, cW = 0, fm = handle was loaded (FUN_012be4d0). */
    private void unloadNavMesh(Object req, NativeServices.Stat st) {
        int h = Refl.getInt(req, "cLE");
        boolean removed;
        synchronized (this) { removed = loaded.remove(h) != null; }
        Object r = response("hei", req);
        Refl.set(r, "cLE", h);
        Refl.set(r, "fm", removed);
        Refl.set(r, "cW", NativeServices.SF_OK);
        send(r, st);
    }

    // ---------------------------------------------------------------- 6 random points -> gnc
    /**
     * FUN_012471a0 -> FUN_012be780: cW = -5 when handle etE is not loaded, else 0 with up to etD navmesh points near
     * Position (centroids of interior triangles, within Radius/3 first, then Radius/3 .. Radius/sqrt(3)), see
     * NavMesh.randomPoints. The receivers iterate hup unconditionally, so it is never null. eal.a(gnc) stores
     * them as the spawn positions and moves the spawnpoint to LOCK_AND_LOAD. approxSpawnPoints only applies when
     * the mesh gives no point at all (centre far from the mesh).
     */
    private void randomPoints(Object req, NativeServices.Stat st) {
        int h = Refl.getInt(req, "etE");
        NavMesh m = mesh(h);
        Object r = response("gnc", req);
        SFVector3[] pts = new SFVector3[0];
        SFVector3 c = (SFVector3) Refl.getOr(req, "Position", null);
        int n = Math.min(Math.max(Refl.getInt(req, "etD"), 0), 400);
        float radius = Refl.getFloat(req, "Radius");
        if (m == null) {
            Refl.set(r, "cW", NativeServices.SF_NOT_FOUND);
        } else {
            Refl.set(r, "cW", NativeServices.SF_OK);
            if (c != null) {
                float[][] q;
                synchronized (this) { q = m.randomPoints(c.x, c.y, c.z, radius, n, rnd); }
                pts = new SFVector3[q.length];
                for (int i = 0; i < q.length; i++) pts[i] = new SFVector3(q[i][0], q[i][1], q[i][2]);
                if (pts.length == 0 && NativeServices.APPROX_SPAWN_POINTS && n > 0 && radius > 0) {
                    pts = new SFVector3[n];
                    for (int i = 0; i < n; i++) {
                        double a = rnd.nextDouble() * Math.PI * 2, d = Math.sqrt(rnd.nextDouble()) * radius;
                        pts[i] = new SFVector3((float) (c.x + Math.cos(a) * d), c.y, (float) (c.z + Math.sin(a) * d));
                    }
                }
            }
            synchronized (this) {
                nPointsReq++;
                nPointsTotal += pts.length;
                if (pts.length == 0) nPointsEmpty++;
                if (logPoints++ < LOG_POINTS) {
                    float maxD = 0;
                    for (SFVector3 p : pts) maxD = Math.max(maxD, (float) Math.hypot(p.x - c.x, p.z - c.z));
                    NativeServices.log(String.format("services: navmesh spawn points %s handle=%d for %s centre=%s radius=%.0f count=%d -> %d points (max %.1f m from centre)%s",
                            m.name, h, Refl.getOr(req, "ada", null), fmt(c), radius, n, pts.length, maxD,
                            pts.length > 0 ? ", first " + fmt(pts[0]) : ""));
                }
            }
        }
        Refl.set(r, "hup", pts);
        if (m != null) s.probe.noteSpawnPoints(Refl.getOr(req, "ada", null), pts);
        if (m != null) AiProbe.noteSpawnpoint(Refl.getOr(req, "ada", null));   // [ai review 2026-10-23] TEST ONLY
        send(r, st);
    }

    // ---------------------------------------------------------------- 4/5 paths -> dvg/cxz
    /**
     * FUN_01247830 (bqq: cLC from, cLF to, cLB jitter a missed destination, cLE handle; cLD is not read by the
     * native handler) / FUN_01247980 (gdi: cLC from, hfF prefer high targets, cLE handle). egy = egz = -1 first;
     * cW = -5 when cLE is not loaded; otherwise cW = 0, egz = source triangle, egy = destination triangle and
     * egA = waypoints as SFVector2(x, z) starting at the source point (lzi.j(SFVector2) maps (x, y) to world
     * (x, z)). The receiver (eal.a(SFGUID,int,int,int,SFVector2[])) maps cW < 0 to PATH_NO_NAVMESH,
     * egz < 0 to PATH_NO_SOURCE, egy < 0 to PATH_NO_DESTINATION, an empty egA to PATH_NO_CONNECTION, else PATH_READY.
     */
    private void navPath(Object req, NativeServices.Stat st, boolean random) {
        int h = Refl.getInt(req, "cLE");
        NavMesh m = mesh(h);
        Object r = response(random ? "cxz" : "dvg", req);
        Refl.set(r, "egy", -1);
        Refl.set(r, "egz", -1);
        Refl.set(r, "egA", new SFVector2[0]);
        if (m == null) {
            Refl.set(r, "cW", NativeServices.SF_NOT_FOUND);
            send(r, st);
            return;
        }
        Refl.set(r, "cW", NativeServices.SF_OK);
        SFVector3 from = (SFVector3) Refl.getOr(req, "cLC", null);
        SFVector3 to = random ? null : (SFVector3) Refl.getOr(req, "cLF", null);
        NavMesh.PathResult p = null;
        long t0 = System.nanoTime();
        if (from != null && (random || to != null)) {
            synchronized (this) {
                p = random ? m.randomPath(arr(from), Refl.getBool(req, "hfF"), rnd)
                           : m.path(arr(from), arr(to), Refl.getBool(req, "cLB"), rnd);
            }
        }
        if (p != null) {
            Refl.set(r, "egz", p.src);
            Refl.set(r, "egy", p.dst);
            SFVector2[] way = new SFVector2[p.points()];
            for (int i = 0; i < way.length; i++) way[i] = new SFVector2(p.xz[2 * i], p.xz[2 * i + 1]);
            Refl.set(r, "egA", way);
        }
        if ((p == null || p.src < 0) && NativeServices.STRAIGHT_PATHS && from != null) {
            SFVector3 tgt = to != null ? to : randomNear(from, 20f);
            Refl.set(r, "egz", 0);
            Refl.set(r, "egy", 0);
            Refl.set(r, "egA", new SFVector2[] { new SFVector2(from.x, from.z), new SFVector2(tgt.x, tgt.z) });
        }
        SFVector2[] way = (SFVector2[]) Refl.get(r, "egA");
        int egz = Refl.getInt(r, "egz"), egy = Refl.getInt(r, "egy");
        String outcome = egz < 0 ? "PATH_NO_SOURCE" : egy < 0 ? "PATH_NO_DESTINATION" : way.length == 0 ? "PATH_NO_CONNECTION" : "PATH_READY";
        synchronized (this) {
            if (random) { if (way.length > 0) nRandReady++; else nRandFail++; }
            else if (egz < 0) nPathNoSource++;
            else if (egy < 0) nPathNoDest++;
            else if (way.length == 0) nPathNoConn++;
            else nPathReady++;
            if (logPaths++ < LOG_PATHS) {
                float len = 0;
                for (int i = 1; i < way.length; i++) len += (float) Math.hypot(way[i].x - way[i - 1].x, way[i].y - way[i - 1].y);
                NativeServices.log(String.format("services: navmesh %s %s handle=%d for %s from %s %s -> egz=%d egy=%d %d waypoints (%.1f m%s) %s (%.2f ms)",
                        random ? "random path" : "path", m.name, h, Refl.getOr(req, "ada", null), fmt(from),
                        random ? "preferHigh=" + Refl.getBool(req, "hfF") : "to " + fmt(to), egz, egy, way.length, len,
                        p != null && p.triangles > 0 ? ", " + p.triangles + " triangles" : "", outcome, (System.nanoTime() - t0) / 1e6));
            }
        }
        send(r, st);
    }

    private SFVector3 randomNear(SFVector3 c, float radius) {
        double a = rnd.nextDouble() * Math.PI * 2, d = (0.3 + 0.7 * rnd.nextDouble()) * radius;
        return new SFVector3((float) (c.x + Math.cos(a) * d), c.y, (float) (c.z + Math.sin(a) * d));
    }

    // ---------------------------------------------------------------- 1 point in navmesh -> hns
    /**
     * FUN_01247ad0 -> FUN_012bec10 mode 0: copies dxd (the point), cW = -5 when handle cLE is not loaded, else 0
     * with irU = a vertical ray from dxd + 2 m to dxd - 2 m hits the mesh, etE = that triangle. On a miss the
     * native code reports etE = (uint) -1 / 3 = 0x55555555; we answer -1 (the receivers only read cW and irU).
     */
    private void pointInNavMesh(Object req, NativeServices.Stat st) {
        int h = Refl.getInt(req, "cLE");
        NavMesh m = mesh(h);
        Object r = response("hns", req);
        SFVector3 p = (SFVector3) Refl.getOr(req, "dxd", null);
        Refl.set(r, "dxd", p);
        Refl.set(r, "etE", -1);
        Refl.set(r, "irU", false);
        if (m == null) {
            Refl.set(r, "cW", NativeServices.SF_NOT_FOUND);
        } else {
            Refl.set(r, "cW", NativeServices.SF_OK);
            NavMesh.Hit hit = p == null ? null : m.locate(p.x, p.y, p.z, 0);
            if (hit != null) { Refl.set(r, "irU", true); Refl.set(r, "etE", hit.tri); }
            synchronized (this) {
                if (hit != null) nInside++; else nOutside++;
                if (logInside++ < LOG_PATHS)
                    NativeServices.log("services: navmesh point " + m.name + " handle=" + h + " " + fmt(p) + " -> "
                            + (hit != null ? "inside, triangle " + hit.tri + String.format(" (mesh y %.2f)", hit.y) : "outside"));
            }
        }
        send(r, st);
    }

    // ---------------------------------------------------------------- 2/3 generate -> gnp
    /**
     * FUN_01247520 / FUN_012472e0: cW = 0 always, hvj = progress ratio (1.0 when done), fm = generation succeeded.
     * We cannot generate navmeshes. Careful: the generator object (rr.receiveAIResponse) DELETES
     * pathgraphs/<FileName> when fm is false, so fm reports true when that file already exists (nothing is lost)
     * and false otherwise (the delete is then a no-op).
     */
    private void generate(Object req, NativeServices.Stat st) {
        String name = Refl.getStr(req, "FileName");
        boolean exists = s.data.navMesh(name) != null;
        Object r = response("gnp", req);
        Refl.set(r, "cW", NativeServices.SF_OK);
        Refl.set(r, "hvj", 1.0f);
        Refl.set(r, "fm", exists);
        if (!exists) NativeServices.log("services: AI navmesh generation requested for '" + name + "' - not emulated, answered fm=false");
        send(r, st);
    }

}
