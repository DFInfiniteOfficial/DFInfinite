package dfhost.services;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * [pirate ships 2026-10-28, Research\Reports64\PIRATE_SHIPS_2026-10-28.md] AI-node side of the pirate ships (the GameLogic
 * side is the default-package DfPirateShips). The GameLogic moves the hull; this class keeps the crew ON it:
 *  - pose: the GameLogic streams every pirate hull's flat sailing pose (x, y, z, yaw + velocity / yaw rate, state) as a host-only
 *    node-link frame TYPE 0x7F03 (dfhost.cluster.Router -> onFrame) about 10 times a second; between frames the pose is
 *    extrapolated with that velocity, so the deck moves smoothly under the crew;
 *  - deck: each warship's walkable deck is a height field (1 m cells, hull-local) built once from the hull's own static collision
 *    scheme (collision/partial/model*.static.sfaabbtreecollisionscheme.sfc, the triangles facing up), with the footprint of
 *    DeployProbe.HULLS;
 *  - carry (SensorService.tick -> tick): every AI-owned object standing inside a hull footprint is moved and turned with the hull
 *    (the server-side twin of the 64-bit client's deck carry);
 *  - walking (SensorService.walk -> step): a walker on a deck stands on the height field and cannot step off the deck
 *    (the crew never falls into the sea, so "all the crew dead" is a clean condition on the GameLogic);
 *  - helm: while the ship sails (state SAILING) the captain (resource type of the frame) is held at the helm spot;
 *  - navmesh: "pirate_deck_<id>" (AIService) is a grid mesh over the deck at the current pose, rebuilt when the hull moved
 *    more than 0.5 m, so the crew paths on the deck wherever the ship is;
 *  - spawnpoints (DfPirateSpawnpoint, default package): spawn spot on the deck, and their spawn sensor follows the hull.
 * Nothing here runs unless frames arrive (the GameLogic sends them only with pirate ships enabled).
 */
public final class PirateDecks {
    private PirateDecks() { }

    public static final int TYPE = 0x7F03;
    public static final int MAGIC = 0x50495231;   // "PIR1"
    public static final int SAILING = 1, FIGHT = 2, LOOTED = 3, GONE = 4, BOARDED = 0x100;
    static final long STALE_NS = 30L * 1000000000L;   // no frame for 30 s (GameLogic restarted / link lost) = gone

    /** Hull-local decks of one warship model: every walkable surface with head room per 1 m cell, grouped into deck levels. */
    public static final class Model {
        String res, model;
        float x0, x1, z0, z1;     // footprint (DeployProbe.HULLS)
        float cell = CELL;
        // [on-ship mobs 2026-11-01] the hull's own collision triangles (hull-local, 9 floats each), walkable flag, per-cell index
        float[] tri = new float[0];
        boolean[] walkTri = new boolean[0];
        int[][] cellTris;
        int[] stamp = new int[0]; int stampN;
        int nx, nz;
        float[][] surf;           // per cell: walkable heights with >= HEADROOM free above (ascending), or null
        float[] h;                // per cell: the highest walkable surface (top deck / castles), NaN = none
        float mainDeck;           // median of h (local)
        float hullMinY, hullMaxY, deckCap = 16f;
        float[][] levels = new float[0][];   // deck levels {min, max, mean height, cells}
        final List<float[]> cand = new ArrayList<float[]>();   // spawn candidates {lx, h, lz, level}
        float hAt(float lx, float lz) {
            int i = (int) Math.floor((lx - x0) / cell), k = (int) Math.floor((lz - z0) / cell);
            if (i < 0 || k < 0 || i >= nx || k >= nz) return Float.NaN;
            return h[i * nz + k];
        }
        /** the walkable surface of the cell under (lx, lz) a walker at local height y stands on: 1.6 m below .. 1.3 m above */
        float ground(float lx, float lz, float y) {
            int i = (int) Math.floor((lx - x0) / cell), k = (int) Math.floor((lz - z0) / cell);
            if (i < 0 || k < 0 || i >= nx || k >= nz) return Float.NaN;
            float[] l = surf[i * nz + k];
            if (l == null) return Float.NaN;
            float best = Float.NaN, bd = 1e9f;
            for (float v : l) { if (v > y + 1.3f || v < y - 1.6f) continue; float dd = Math.abs(v - y); if (dd < bd) { bd = dd; best = v; } }
            return best;
        }
        int levelOf(float y) { for (int i = 0; i < levels.length; i++) if (y >= levels[i][0] - 0.3f && y <= levels[i][1] + 0.3f) return i; return -1; }
        int cellIndex(float lx, float lz) {
            int i = (int) Math.floor((lx - x0) / cell), k = (int) Math.floor((lz - z0) / cell);
            return i < 0 || k < 0 || i >= nx || k >= nz ? -1 : i * nz + k;
        }
        /** [on-ship mobs] the exact walkable surface under (lx, lz) nearest to a walker at local height y, from `up` above to `down`
         *  below (the hull's own up-facing triangles at that point, not the cell centre); NaN = none (off the deck, a hatch, a drop) */
        float exactGround(float lx, float lz, float y, float up, float down) {
            int o = cellIndex(lx, lz);
            if (o < 0) return Float.NaN;
            float best = Float.NaN, bd = Float.MAX_VALUE;
            int[] ts = cellTris == null ? null : cellTris[o];
            if (ts != null) for (int t : ts) {
                if (!walkTri[t]) continue;
                float h = triHeight(t, lx, lz);
                if (Float.isNaN(h) || h > y + up || h < y - down || h > deckCap || h < -4f) continue;
                if (blockedAbove(ts, lx, lz, h)) continue;   // a surface under another one: no head room
                float dd = Math.abs(h - y);
                if (dd < bd) { bd = dd; best = h; }
            }
            if (Float.isNaN(best)) {   // no triangle exactly at the point (a seam): the cell's sampled surface
                float[] l = surf[o];
                if (l != null) for (float v : l) { if (v > y + up || v < y - down) continue; float dd = Math.abs(v - y); if (dd < bd) { bd = dd; best = v; } }
            }
            return best;
        }
        private boolean blockedAbove(int[] ts, float lx, float lz, float h) {
            for (int t : ts) { float c = triHeight(t, lx, lz); if (!Float.isNaN(c) && c > h + 0.3f && c < h + 1.7f) return true; }
            return false;
        }
        /** height of triangle t at (lx, lz) or NaN outside it */
        float triHeight(int t, float px, float pz) {
            int a = 9 * t;
            float ax = tri[a], ay = tri[a + 1], az = tri[a + 2], bx = tri[a + 3], by = tri[a + 4], bz = tri[a + 5], cx = tri[a + 6], cy = tri[a + 7], cz = tri[a + 8];
            float det = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz);
            if (Math.abs(det) < 1e-9f) return Float.NaN;
            float l1 = ((bz - cz) * (px - cx) + (cx - bx) * (pz - cz)) / det, l2 = ((cz - az) * (px - cx) + (ax - cx) * (pz - cz)) / det, l3 = 1f - l1 - l2;
            if (l1 < -0.01f || l2 < -0.01f || l3 < -0.01f) return Float.NaN;
            return l1 * ay + l2 * by + l3 * cy;
        }
        /** segment (hull-local) vs the hull triangles: the first hit as a fraction 0..1 of the segment, NaN = clear.
         *  wallsOnly = only the non-walkable faces (walls, bulkheads, rails, hull sides); else every face (decks too). */
        synchronized float segment(float ax, float ay, float az, float bx, float by, float bz, boolean wallsOnly) {
            if (cellTris == null || tri.length == 0) return Float.NaN;
            float dx = bx - ax, dy = by - ay, dz = bz - az;
            float hl = (float) Math.sqrt(dx * dx + dz * dz);
            int n = Math.max(1, (int) Math.ceil(hl / (cell * 0.5f)));
            if (++stampN == Integer.MAX_VALUE) { Arrays.fill(stamp, 0); stampN = 1; }
            float best = Float.NaN;
            for (int q = 0; q <= n; q++) {
                float f = q / (float) n;
                int o = cellIndex(ax + dx * f, az + dz * f);
                if (o < 0 || cellTris[o] == null) continue;
                for (int t : cellTris[o]) {
                    if (stamp[t] == stampN) continue;
                    stamp[t] = stampN;
                    if (wallsOnly && walkTri[t]) continue;
                    float h = rayTri(t, ax, ay, az, dx, dy, dz);
                    if (!Float.isNaN(h) && (Float.isNaN(best) || h < best)) best = h;
                }
            }
            return best;
        }
        private float rayTri(int t, float ox, float oy, float oz, float dx, float dy, float dz) {
            int i = 9 * t;
            float e1x = tri[i+3]-tri[i], e1y = tri[i+4]-tri[i+1], e1z = tri[i+5]-tri[i+2], e2x = tri[i+6]-tri[i], e2y = tri[i+7]-tri[i+1], e2z = tri[i+8]-tri[i+2];
            float px = dy*e2z - dz*e2y, py = dz*e2x - dx*e2z, pz = dx*e2y - dy*e2x, det = e1x*px + e1y*py + e1z*pz;
            if (Math.abs(det) < 1e-9f) return Float.NaN;
            float inv = 1f / det, sx = ox-tri[i], sy = oy-tri[i+1], sz = oz-tri[i+2], u = (sx*px + sy*py + sz*pz) * inv;
            if (u < 0f || u > 1f) return Float.NaN;
            float kx = sy*e1z - sz*e1y, ky = sz*e1x - sx*e1z, kz = sx*e1y - sy*e1x, w = (dx*kx + dy*ky + dz*kz) * inv;
            if (w < 0f || u + w > 1f) return Float.NaN;
            float d = (e2x*kx + e2y*ky + e2z*kz) * inv;
            return d < 0f || d > 1f ? Float.NaN : d;
        }
        public String toString() {
            int n = 0; for (float v : h) if (!Float.isNaN(v)) n++;
            StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "%s (%s) %.0fx%.0f m, top-deck cells %d/%d, main deck %.2f m, hull y %.1f..%.1f, %d deck level(s):",
                    res, model, x1 - x0, z1 - z0, n, h.length, mainDeck, hullMinY, hullMaxY, levels.length));
            for (int i = 0; i < levels.length; i++) b.append(String.format(Locale.ROOT, " [%d] y %.1f (%.1f..%.1f) %d cells", i, levels[i][2], levels[i][0], levels[i][1], (int) levels[i][3]));
            b.append(", spawn candidates ").append(cand.size());
            return b.toString();
        }
    }

    public static final class Deck {
        final int id;
        int state, res, captainType;
        String resName;
        Model model;
        float x, y, z, yaw, vx, vz, yawRate;
        float helmX, helmY, helmZ;     // hull-local helm (captain) spot
        long duel;                     // [pirate boss 2026-10-31] the captain's duelist target (GameLogic guid of a player body), 0 = none
        int bossPhase;
        long recvNs;
        // pose last applied to the carried objects
        float cx = Float.NaN, cy, cz, cyaw;
        // navmesh
        float mx = Float.NaN, mz, myaw;
        NavMesh mesh;
        int frames;
        final List<float[]> spots = new ArrayList<float[]>();
        // [on-ship mobs 2026-11-01] keep-out boxes of the ship's parts (helm, masts, cannons: GameLogic objects that are not in the
        // hull's own collision), hull-local {x0, x1, z0, z1, y0, y1}, from the frames; version bumps when they change
        float[][] keep = new float[0][];
        int keepVer;
        float pinX = Float.NaN, pinY, pinZ; int pinVer = -1;     // the captain's helm spot outside the keep-outs
        float[] navV; int[] navIdx; int navVer = -1;             // hull-local navmesh (built once per keep-out version)
        Deck(int id) { this.id = id; }

        /** extrapolated pose {x, y, z, yaw} now */
        float[] pose() {
            float dt = Math.max(0f, Math.min(1.0f, (System.nanoTime() - recvNs) / 1e9f));
            if (state != SAILING) dt = 0f;
            return new float[] {x + vx * dt, y, z + vz * dt, yaw + yawRate * dt};
        }
    }

    static final Map<Integer, Deck> decks = new HashMap<Integer, Deck>();
    static final Map<String, Model> models = new HashMap<String, Model>();
    static long framesIn, carried, pinned, refusedEdge, meshBuilds, nextCarryLog;
    static int logged;

    // ------------------------------------------------------------------ hull-local <-> world (yaw only; bow = +z local)

    /** local (lx, lz) -> world {x, z} for a hull at (px, pz) with yaw (forward = (sin yaw, cos yaw), right = (cos yaw, -sin yaw)). */
    public static float[] toWorld(float px, float pz, float yaw, float lx, float lz) {
        float s = (float) Math.sin(yaw), c = (float) Math.cos(yaw);
        return new float[] {px + c * lx + s * lz, pz - s * lx + c * lz};
    }

    public static float[] toLocal(float px, float pz, float yaw, float wx, float wz) {
        float s = (float) Math.sin(yaw), c = (float) Math.cos(yaw);
        float dx = wx - px, dz = wz - pz;
        return new float[] {c * dx - s * dz, s * dx + c * dz};
    }

    // ------------------------------------------------------------------ frames (router thread)

    public static byte[] encode(int id, int state, int res, int captainType, float x, float y, float z, float yaw, float vx, float vz, float yawRate,
                                float helmX, float helmY, float helmZ) {
        return encode(id, state, res, captainType, x, y, z, yaw, vx, vz, yawRate, helmX, helmY, helmZ, 0L, 0);
    }

    /** [pirate boss 2026-10-31] + 12 bytes: the boss's duelist target guid (long) and phase (int); older readers stop at 60 bytes */
    public static byte[] encode(int id, int state, int res, int captainType, float x, float y, float z, float yaw, float vx, float vz, float yawRate,
                                float helmX, float helmY, float helmZ, long duel, int bossPhase) {
        return encode(id, state, res, captainType, x, y, z, yaw, vx, vz, yawRate, helmX, helmY, helmZ, duel, bossPhase, null);
    }

    /** [on-ship mobs 2026-11-01] + int n and n keep-out boxes (6 floats, hull-local) of the ship's parts; older readers stop at 72 bytes */
    public static byte[] encode(int id, int state, int res, int captainType, float x, float y, float z, float yaw, float vx, float vz, float yawRate,
                                float helmX, float helmY, float helmZ, long duel, int bossPhase, float[][] keep) {
        int n = keep == null ? -1 : Math.min(MAX_KEEP, keep.length);
        ByteBuffer b = ByteBuffer.allocate(4 * 15 + 12 + (n < 0 ? 0 : 4 + 24 * n)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC).putInt(id).putInt(state).putInt(res).putInt(captainType);
        b.putFloat(x).putFloat(y).putFloat(z).putFloat(yaw).putFloat(vx).putFloat(vz).putFloat(yawRate);
        b.putFloat(helmX).putFloat(helmY).putFloat(helmZ);
        b.putLong(duel).putInt(bossPhase);
        if (n >= 0) { b.putInt(n); for (int i = 0; i < n; i++) for (int k = 0; k < 6; k++) b.putFloat(keep[i][k]); }
        return b.array();
    }
    static final int MAX_KEEP = 96;

    /** [pirate boss 2026-10-31] the captain's duelist target of a deck (0 = none) */
    public static long duelTarget(int id) { Deck d = deck(id); return d == null ? 0L : d.duel; }

    public static void onFrame(byte[] p) {
        if (p == null || p.length < 60) return;
        ByteBuffer b = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != MAGIC) return;
        int id = b.getInt(), state = b.getInt(), res = b.getInt(), cap = b.getInt();
        state &= 0xFF;
        float x = b.getFloat(), y = b.getFloat(), z = b.getFloat(), yaw = b.getFloat(), vx = b.getFloat(), vz = b.getFloat(), yr = b.getFloat();
        float hx = b.getFloat(), hy = b.getFloat(), hz = b.getFloat();
        long duel = p.length >= 72 ? b.getLong() : 0L;
        int bossPhase = p.length >= 72 ? b.getInt() : 0;
        float[][] keep = null;
        if (p.length >= 76) {
            int n = b.getInt();
            if (n >= 0 && n <= MAX_KEEP && b.remaining() >= 24 * n) { keep = new float[n][6]; for (int i = 0; i < n; i++) for (int k = 0; k < 6; k++) keep[i][k] = b.getFloat(); }
        }
        synchronized (decks) {
            framesIn++;
            Deck d = decks.get(id);
            if (state == GONE) {
                if (d != null) { d.state = GONE; d.recvNs = System.nanoTime(); }
                return;
            }
            if (d == null) {
                d = new Deck(id);
                decks.put(id, d);
                log("deck " + id + " registered: res " + res + " at " + f(x) + "," + f(y) + "," + f(z) + " yaw " + f((float) Math.toDegrees(yaw)));
            }
            if (d.state != state && d.frames > 0) log("deck " + id + " state " + d.state + " -> " + state);
            d.state = state; d.res = res; d.captainType = cap;
            d.x = x; d.y = y; d.z = z; d.yaw = yaw; d.vx = vx; d.vz = vz; d.yawRate = yr;
            d.helmX = hx; d.helmY = hy; d.helmZ = hz;
            d.duel = duel; d.bossPhase = bossPhase;
            if (keep != null && !sameBoxes(keep, d.keep)) { d.keep = keep; d.keepVer++; log("deck " + id + ": " + keep.length + " keep-out box(es) of the ship's parts (helm, masts, cannons)"); }
            d.recvNs = System.nanoTime();
            d.frames++;
        }
    }

    static Model model(Deck d) {
        if (d.model != null) return d.model;
        String name = d.resName;
        if (name == null) {
            try { name = hsjName(d.res); } catch (Throwable e) { name = null; }
            d.resName = name;
        }
        d.model = modelOf(name);
        return d.model;
    }

    static String hsjName(int res) throws Exception {
        Object tree = Class.forName("hsj").getMethod("bvJ").invoke(null);
        return (String) tree.getClass().getMethod("getName", int.class).invoke(tree, Integer.valueOf(res));
    }

    /** The deck of a ship resource (r_Warship_01 ..): footprint from DeployProbe, heights from the hull collision. Cached. */
    public static Model modelOf(String res) {
      synchronized (models) {   // own lock: called under the decks lock (deckAt / carryPlan)
        String key = res == null ? "default" : res.toLowerCase(Locale.ROOT);
        Model m = models.get(key);
        if (m != null) return m;
        DeployProbe.Hull hull = DeployProbe.hullOf(res);
        m = new Model();
        m.res = res; m.model = hull.model;
        m.x0 = hull.x0; m.x1 = hull.x1; m.z0 = hull.z0; m.z1 = hull.z1;
        m.nx = Math.max(1, (int) Math.ceil((m.x1 - m.x0) / m.cell));
        m.nz = Math.max(1, (int) Math.ceil((m.z1 - m.z0) / m.cell));
        m.h = new float[m.nx * m.nz];
        Arrays.fill(m.h, Float.NaN);
        m.surf = new float[m.nx * m.nz][];
        try {
            dfhost.terrain.MeshFiles.Soup s = hullSoup(hull.model);
            if (s != null) raster(m, s);
        } catch (Throwable e) {
            log("deck of " + res + ": collision unreadable (" + e + "), flat deck used");
        }
        int n = 0;
        for (float v : m.h) if (!Float.isNaN(v)) n++;
        if (n < m.h.length / 10) {   // no usable collision: a flat deck 2/3 of the draft above the water, 1 m inside the rails
            for (int i = 0; i < m.nx; i++) for (int k = 0; k < m.nz; k++) {
                float lx = m.x0 + (i + 0.5f) * m.cell, lz = m.z0 + (k + 0.5f) * m.cell;
                if (lx > m.x0 + 1 && lx < m.x1 - 1 && lz > m.z0 + 2 && lz < m.z1 - 2) { float y = Math.max(1.5f, hull.draft * 0.6f); m.h[i * m.nz + k] = y; m.surf[i * m.nz + k] = new float[] {y}; }
            }
        }
        float[] c = new float[m.h.length];
        int p = 0;
        for (float v : m.h) if (!Float.isNaN(v)) c[p++] = v;
        Arrays.sort(c, 0, p);
        m.mainDeck = p == 0 ? 2f : c[p / 2];
        levels(m);
        candidates(m);
        models.put(key, m);
        log("deck model " + m);
        return m;
      }
    }

    static String dataRoot() {
        return System.getProperty("dfhost.dataRoot", dfhost.terrain.TerrainHeight.DEFAULT_ROOT);
    }

    static dfhost.terrain.MeshFiles.Soup hullSoup(String model) throws Exception {
        File part = new File(dataRoot(), "collision/partial");
        File[] fs = part.listFiles();
        if (fs == null) return null;
        File coll = null;
        String pre = model.toLowerCase(Locale.ROOT) + ".";
        for (File f : fs) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.startsWith(pre) && n.contains("static") && n.contains("sfaabbtreecollisionscheme")) { coll = f; break; }
        }
        if (coll == null) return null;
        dfhost.terrain.MeshFiles.Collision c = dfhost.terrain.MeshFiles.readCollision(coll);
        if (c.own != null) return c.own;
        File mf = new File(dataRoot(), "mesh/" + model + ".sfm");
        if (!mf.isFile()) return null;
        dfhost.terrain.MeshFiles.Soup m = dfhost.terrain.MeshFiles.readSfm(mf);
        dfhost.terrain.MeshFiles.Soup s = new dfhost.terrain.MeshFiles.Soup();
        s.v = m.v;
        int[] idx = new int[3 * c.items.length];
        int q = 0;
        for (int t : c.items) {
            if (3 * t + 2 >= m.idx.length) continue;
            idx[q++] = m.idx[3 * t]; idx[q++] = m.idx[3 * t + 1]; idx[q++] = m.idx[3 * t + 2];
        }
        s.idx = q == idx.length ? idx : Arrays.copyOf(idx, q);
        return s;
    }

    static final float HEADROOM = 2.0f;
    /** [on-ship mobs 2026-11-01] 0.5 m cells (was 1 m): ship stairs are steep, 1 m cells skipped whole flights between two samples */
    static final float CELL = Float.parseFloat(System.getProperty("dfhost.pirates.deckCell", "0.5"));

    /** Every up-facing collision surface per cell with HEADROOM free above it (any surface counts as a ceiling). */
    static void raster(Model m, dfhost.terrain.MeshFiles.Soup s) {
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 1; i < s.v.length; i += 3) { minY = Math.min(minY, s.v[i]); maxY = Math.max(maxY, s.v[i]); }
        m.hullMinY = minY; m.hullMaxY = maxY;
        float cap = Float.parseFloat(System.getProperty("dfhost.pirates.deckCap", "16"));   // m above the waterline: no roofs of tall castles
        m.deckCap = cap;
        List<List<float[]>> cells = new ArrayList<List<float[]>>(m.nx * m.nz);   // {height, walkable 0/1}
        for (int i = 0; i < m.nx * m.nz; i++) cells.add(null);
        // [on-ship mobs] keep the triangles and a per-cell index for exact ground, walls and line of sight
        int nt = s.idx.length / 3;
        m.tri = new float[9 * nt]; m.walkTri = new boolean[nt]; m.stamp = new int[nt];
        List<List<Integer>> idx = new ArrayList<List<Integer>>(m.nx * m.nz);
        for (int i = 0; i < m.nx * m.nz; i++) idx.add(null);
        for (int t = 0; t + 2 < s.idx.length; t += 3) {
            int a = 3 * s.idx[t], b = 3 * s.idx[t + 1], c = 3 * s.idx[t + 2];
            float ax = s.v[a], ay = s.v[a + 1], az = s.v[a + 2], bx = s.v[b], by = s.v[b + 1], bz = s.v[b + 2], cx = s.v[c], cy = s.v[c + 1], cz = s.v[c + 2];
            float ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len < 1e-6f) continue;
            boolean walk = ny / len > 0.75f;   // up-facing, < ~40 deg
            float x0 = Math.min(ax, Math.min(bx, cx)), x1 = Math.max(ax, Math.max(bx, cx)), z0 = Math.min(az, Math.min(bz, cz)), z1 = Math.max(az, Math.max(bz, cz));
            int i0 = Math.max(0, (int) Math.floor((x0 - m.x0) / m.cell)), i1 = Math.min(m.nx - 1, (int) Math.floor((x1 - m.x0) / m.cell));
            int k0 = Math.max(0, (int) Math.floor((z0 - m.z0) / m.cell)), k1 = Math.min(m.nz - 1, (int) Math.floor((z1 - m.z0) / m.cell));
            {   // [on-ship mobs] the triangle and the cells its box touches
                int ti = t / 3;
                m.tri[9 * ti] = ax; m.tri[9 * ti + 1] = ay; m.tri[9 * ti + 2] = az; m.tri[9 * ti + 3] = bx; m.tri[9 * ti + 4] = by; m.tri[9 * ti + 5] = bz;
                m.tri[9 * ti + 6] = cx; m.tri[9 * ti + 7] = cy; m.tri[9 * ti + 8] = cz;
                m.walkTri[ti] = walk;
                int j0 = Math.max(0, (int) Math.floor((x0 - 0.02f - m.x0) / m.cell)), j1 = Math.min(m.nx - 1, (int) Math.floor((x1 + 0.02f - m.x0) / m.cell));
                int q0 = Math.max(0, (int) Math.floor((z0 - 0.02f - m.z0) / m.cell)), q1 = Math.min(m.nz - 1, (int) Math.floor((z1 + 0.02f - m.z0) / m.cell));
                for (int i = j0; i <= j1; i++) for (int k = q0; k <= q1; k++) { List<Integer> li = idx.get(i * m.nz + k); if (li == null) { li = new ArrayList<Integer>(6); idx.set(i * m.nz + k, li); } li.add(ti); }
            }
            float det = (bz - cz) * (ax - cx) + (cx - bx) * (az - cz);
            if (Math.abs(det) < 1e-9f) continue;
            for (int i = i0; i <= i1; i++) for (int k = k0; k <= k1; k++) {
                float px = m.x0 + (i + 0.5f) * m.cell, pz = m.z0 + (k + 0.5f) * m.cell;
                float l1 = ((bz - cz) * (px - cx) + (cx - bx) * (pz - cz)) / det;
                float l2 = ((cz - az) * (px - cx) + (ax - cx) * (pz - cz)) / det;
                float l3 = 1f - l1 - l2;
                if (l1 < -0.02f || l2 < -0.02f || l3 < -0.02f) continue;
                float y = l1 * ay + l2 * by + l3 * cy;
                int o = i * m.nz + k;
                List<float[]> l = cells.get(o);
                if (l == null) { l = new ArrayList<float[]>(4); cells.set(o, l); }
                l.add(new float[] {y, walk ? 1f : 0f});
            }
        }
        m.cellTris = new int[m.nx * m.nz][];
        for (int o = 0; o < idx.size(); o++) { List<Integer> li = idx.get(o); if (li == null) continue; int[] a = new int[li.size()]; for (int i = 0; i < a.length; i++) a[i] = li.get(i); m.cellTris[o] = a; }
        for (int o = 0; o < cells.size(); o++) {
            List<float[]> l = cells.get(o);
            if (l == null) continue;
            List<Float> ok = new ArrayList<Float>();
            for (float[] e : l) {
                if (e[1] == 0f || e[0] > cap || e[0] < -4f) continue;
                boolean room = true;
                for (float[] f : l) if (f[0] > e[0] + 0.3f && f[0] < e[0] + HEADROOM) { room = false; break; }
                if (!room) continue;
                boolean dup = false;
                for (Float q : ok) if (Math.abs(q - e[0]) < 0.3f) { dup = true; break; }
                if (!dup) ok.add(e[0]);
            }
            if (ok.isEmpty()) continue;
            float[] a = new float[ok.size()];
            for (int i = 0; i < a.length; i++) a[i] = ok.get(i);
            Arrays.sort(a);
            m.surf[o] = a;
            m.h[o] = a[a.length - 1];
        }
    }

    /** deck levels: 0.5 m height bins of all walkable cells, bins with >= 4 % of them (adjacent bins merged) */
    static void levels(Model m) {
        int[] bin = new int[200];
        int total = 0;
        for (float[] l : m.surf) if (l != null) for (float v : l) { int b = (int) Math.floor((v + 10f) * 2f); if (b >= 0 && b < bin.length) { bin[b]++; total++; } }
        List<float[]> lv = new ArrayList<float[]>();
        float[] cur = null;
        for (int b = 0; b < bin.length; b++) {
            if (bin[b] < Math.max(20, total * 0.04f)) continue;
            float lo = b / 2f - 10f, hi = lo + 0.5f;
            if (cur != null && lo - cur[1] < 0.6f) { cur[1] = hi; cur[2] += (lo + 0.25f) * bin[b]; cur[3] += bin[b]; }
            else { cur = new float[] {lo, hi, (lo + 0.25f) * bin[b], bin[b]}; lv.add(cur); }
        }
        for (float[] l : lv) l[2] /= l[3];
        m.levels = lv.toArray(new float[lv.size()][]);
    }

    /** spawn candidates on every level: a walkable cell with head room and 1.5 m of the same deck around it */
    static void candidates(Model m) {
        for (int i = 0; i < m.nx; i++) for (int k = 0; k < m.nz; k++) {
            float[] l = m.surf[i * m.nz + k];
            if (l == null) continue;
            float lx = m.x0 + (i + 0.5f) * m.cell, lz = m.z0 + (k + 0.5f) * m.cell;
            if (lx < m.x0 + 1.5f || lx > m.x1 - 1.5f || lz < m.z0 + 3f || lz > m.z1 - 3f) continue;
            for (float v : l) {
                int lev = m.levelOf(v);
                if (lev < 0) continue;
                boolean ok = true;
                for (int a = 0; a < 8 && ok; a++) { float g = m.ground(lx + 1.5f * (float) Math.cos(a * 0.785), lz + 1.5f * (float) Math.sin(a * 0.785), v); ok = !Float.isNaN(g) && Math.abs(g - v) < 0.6f; }
                if (ok) m.cand.add(new float[] {lx, v, lz, lev});
            }
        }
    }

    // ------------------------------------------------------------------ queries (AI game thread / sensor thread)

    static Deck deck(int id) { synchronized (decks) { return decks.get(id); } }

    /** Deck id from a navmesh / spawnpoint name "pirate_deck_<id>", or -1. */
    public static int idOf(String name) {
        if (name == null || !name.startsWith("pirate_deck_")) return -1;
        try { return Integer.parseInt(name.substring(12)); } catch (NumberFormatException e) { return -1; }
    }

    /** State of a deck (0 = never seen, GONE when gone or stale). */
    public static int state(int id) {
        Deck d = deck(id);
        if (d == null) return 0;
        if (d.state != GONE && System.nanoTime() - d.recvNs > STALE_NS) { d.state = GONE; log("deck " + id + ": no frame for 30 s, gone"); }
        return d.state;
    }

    /** World position of the deck's centre (for the spawnpoint and its sensor), or null. */
    public static float[] centre(int id) {
        Deck d = deck(id);
        if (d == null) return null;
        float[] p = d.pose();
        Model m = model(d);
        float[] w = toWorld(p[0], p[2], p[3], (m.x0 + m.x1) / 2f, (m.z0 + m.z1) / 2f);
        return new float[] {w[0], p[1] + m.mainDeck, w[1]};
    }

    /**
     * World spawn spot number `slot` on the hull (slot < 0 = the helm spot): candidates of every deck level (Model.cand), in a fixed
     * random order per ship, at least 2.5 m apart, so a big crew spreads over all decks in proportion to their walkable area.
     */
    public static synchronized float[] spot(int id, int slot) {
        Deck d = deck(id);
        if (d == null) return null;
        Model m = model(d);
        float[] p = d.pose();
        float lx, lz, ly;
        if (slot < 0) {
            lx = d.helmX; lz = d.helmZ;
            ly = m.ground(lx, lz, d.helmY);
            if (Float.isNaN(ly)) ly = m.hAt(lx, lz);
            if (Float.isNaN(ly)) ly = d.helmY;
        } else {
            if (d.spots.isEmpty()) d.spots.addAll(spread(m, d, id));
            float[] s = d.spots.isEmpty() ? new float[] {(m.x0 + m.x1) / 2f, m.mainDeck, (m.z0 + m.z1) / 2f} : d.spots.get(slot % d.spots.size());
            for (int i = 1; i < d.spots.size() && keepDepth(d, s[0], s[1], s[2], BODY_R) > 0f; i++) s = d.spots.get((slot + i) % d.spots.size());   // [on-ship mobs] not inside a part
            lx = s[0]; ly = s[1]; lz = s[2];
        }
        float[] w = toWorld(p[0], p[2], p[3], lx, lz);
        return new float[] {w[0], p[1] + ly + 0.05f, w[1]};
    }

    /**
     * [pirate boss 2026-10-31] World spawn spot near the hull-local point (lx, ly, lz): the walkable spawn candidate nearest to it
     * (horizontal distance + 2 x height difference, so the same deck level wins), or slot 0's spot when the model has none.
     */
    public static synchronized float[] spotNear(int id, float lx, float ly, float lz) {
        Deck d = deck(id);
        if (d == null) return null;
        Model m = model(d);
        float[] p = d.pose();
        float[] best = null;
        float bd = Float.MAX_VALUE;
        for (float[] c : m.cand) {
            if (keepDepth(d, c[0], c[1], c[2], BODY_R) > 0f) continue;   // [on-ship mobs] not inside a part (helm, mast, cannon)
            float dd = (float) Math.hypot(c[0] - lx, c[2] - lz) + 2f * Math.abs(c[1] - ly);
            if (dd < bd) { bd = dd; best = c; }
        }
        if (best == null) return spot(id, 0);
        float[] w = toWorld(p[0], p[2], p[3], best[0], best[2]);
        return new float[] {w[0], p[1] + best[1] + 0.05f, w[1]};
    }

    /** splitmix64 */
    static long mix(long z) { z += 0x9E3779B97F4A7C15L; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }

    static List<float[]> spread(Model m, Deck d, int id) {
        List<float[]> c = new ArrayList<float[]>(m.cand);
        java.util.Collections.shuffle(c, new Random(mix(1048L * (id + 1))));
        List<float[]> out = new ArrayList<float[]>();
        for (float[] s : c) {
            if (Math.hypot(s[0] - d.helmX, s[2] - d.helmZ) < 3f && Math.abs(s[1] - d.helmY) < 2.5f) continue;
            boolean far = true;
            for (float[] o : out) if (Math.abs(o[1] - s[1]) < 1.5f && Math.hypot(o[0] - s[0], o[2] - s[2]) < 2.5f) { far = false; break; }
            if (far) out.add(s);
            if (out.size() >= 64) break;
        }
        return out;
    }

    /** spots per deck level of the first n slots of a deck (report / tests) */
    public static int[] perLevel(int id, int n) {
        Deck d = deck(id);
        if (d == null) return new int[0];
        Model m = model(d);
        int[] c = new int[m.levels.length];
        for (int i = 0; i < n; i++) { float[] s = spot(id, i); float[] l = new float[3]; if (deckAt(s[0], s[1], s[2], l) == d) { int lev = m.levelOf(l[1]); if (lev >= 0) c[lev]++; } }
        return c;
    }

    static boolean sameBoxes(float[][] a, float[][] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) for (int k = 0; k < 6; k++) if (Math.abs(a[i][k] - b[i][k]) > 0.05f) return false;
        return true;
    }

    /** [on-ship mobs] how deep the body (feet at local ly, radius margin) is inside a keep-out box (0 = outside) */
    static float keepDepth(Deck d, float lx, float ly, float lz, float margin) {
        float worst = 0f;
        for (float[] k : d.keep) {
            if (ly + 1.8f < k[4] || ly + 0.2f > k[5]) continue;   // the part is above the head / below the feet
            float in = Math.min(Math.min(lx - (k[0] - margin), (k[1] + margin) - lx), Math.min(lz - (k[2] - margin), (k[3] + margin) - lz));
            if (in > worst) worst = in;
        }
        return worst;
    }

    /** [on-ship mobs] a wall of the hull (non-walkable face) between two hull-local foot points, at knee and chest height above the
     *  higher foot, the far end pushed out by `ahead` metres (the body's front) */
    static boolean wallBetween(Model m, float ax, float ay, float az, float bx, float by, float bz, float ahead) {
        float hx = bx - ax, hz = bz - az, hl = (float) Math.sqrt(hx * hx + hz * hz);
        if (hl < 1e-4f) return false;
        float ex = bx + hx / hl * ahead, ez = bz + hz / hl * ahead, base = Math.max(ay, by);
        if (!Float.isNaN(m.segment(ax, base + KNEE, az, ex, base + KNEE, ez, true))) return true;
        return !Float.isNaN(m.segment(ax, base + CHEST, az, ex, base + CHEST, ez, true));
    }

    /** The deck whose footprint (+0.5 m) holds the world point at a height inside the hull band, or null. Local coords in out[0..2]. */
    static Deck deckAt(float x, float y, float z, float[] out) {
        synchronized (decks) {
            for (Deck d : decks.values()) {
                if (d.state == GONE || d.frames == 0) continue;
                Model m = model(d);
                float[] p = Float.isNaN(d.cx) ? d.pose() : new float[] {d.cx, d.cy, d.cz, d.cyaw};
                if (y < p[1] - 8f || y > p[1] + 30f) continue;
                float[] l = toLocal(p[0], p[2], p[3], x, z);
                if (l[0] < m.x0 - 0.5f || l[0] > m.x1 + 0.5f || l[1] < m.z0 - 0.5f || l[1] > m.z1 + 0.5f) continue;
                if (out != null) { out[0] = l[0]; out[1] = y - p[1]; out[2] = l[1]; }
                return d;
            }
        }
        return null;
    }

    static final float[] REFUSE = new float[0];
    /** [on-ship mobs 2026-11-01] walker limits on a deck: the highest step up / down per step (stairs; no climbing onto crates or
     *  rails, no falling through a hatch), the body's radius against walls and keep-out boxes, knee / chest heights of the wall test */
    static final float STEP_UP = 0.65f, STEP_DOWN = 0.75f, BODY_R = 0.35f, WALL_R = 0.2f, KNEE = 0.6f, CHEST = 1.4f;
    static long refusedWall, refusedKeep, refusedStep;

    /**
     * SensorService.walk: null = the walker is not on a pirate deck (normal ground rules); REFUSE = the step would leave the deck
     * (or the walker is the captain held at the helm); else {x, y, z} on the deck surface.
     */
    static float[] step(int type, float ox, float oy, float oz, float nx, float nz) {
        float[] l = new float[3];
        Deck d = deckAt(ox, oy, oz, l);
        if (d == null) return null;
        if (d.state == SAILING && type != 0 && type == d.captainType) { pinned++; return REFUSE; }   // the captain keeps the helm
        Model m = model(d);
        float[] p = Float.isNaN(d.cx) ? d.pose() : new float[] {d.cx, d.cy, d.cz, d.cyaw};
        float[] nl = toLocal(p[0], p[2], p[3], nx, nz);
        // [on-ship mobs 2026-11-01] the exact surface of the hull under the next point within one stair step of the feet (was: the
        // sampled surface of a 1 m cell from 1.6 m below to 1.3 m above - crates, rails and helm stands were "deck", hatches a fall)
        float g = m.exactGround(nl[0], nl[1], l[1], STEP_UP, STEP_DOWN);
        if (Float.isNaN(g)) {
            // a walker that is not standing on a surface now (just spawned / carried over a seam) keeps the old wide window
            if (Float.isNaN(m.exactGround(l[0], l[2], l[1], 0.3f, 0.3f))) g = m.ground(nl[0], nl[1], l[1]);
            if (Float.isNaN(g)) { refusedStep++; refusedEdge++; return REFUSE; }   // off the deck, a hatch, a step too high
        }
        // walls, bulkheads, rails, the hull side: never through them
        if (wallBetween(m, l[0], l[1], l[2], nl[0], g, nl[1], WALL_R)) { refusedWall++; return REFUSE; }
        // the ship's parts (helm, masts, cannons): never into them; a walker already inside may only step out
        float kin = keepDepth(d, nl[0], g, nl[1], BODY_R);
        if (kin > 0f && kin >= keepDepth(d, l[0], l[1], l[2], BODY_R) - 1e-4f) { refusedKeep++; return REFUSE; }
        return new float[] {nx, p[1] + g, nz};
    }

    /** Deck navmesh "pirate_deck_<id>" at the current pose (rebuilt after 0.5 m / 1 deg of hull movement), or null.
     *  [on-ship mobs 2026-11-01] ONE connected mesh over every deck: a quad per walkable surface of each 0.5 m cell, joined to its
     *  neighbour when the step between them is a stair step (STEP_UP) and no wall of the hull stands between them, so the crew and the
     *  captain path between decks by the real stairs; cells inside a part's keep-out box or against a wall are left out. Was: one flat
     *  grid per deck level at the level's mean height, the levels not connected (the captain stood at the helm while his target was on
     *  another deck). */
    static synchronized NavMesh mesh(String name) {
        int id = idOf(name);
        Deck d = deck(id);
        if (d == null) return null;
        float[] p = d.pose();
        if (d.mesh != null && d.navVer == d.keepVer && Math.abs(p[0] - d.mx) < 0.5f && Math.abs(p[2] - d.mz) < 0.5f && Math.abs(p[3] - d.myaw) < 0.017f) return d.mesh;
        Model m = model(d);
        if (d.navV == null || d.navVer != d.keepVer) { buildNav(d, m); d.navVer = d.keepVer; }
        if (d.navIdx == null || d.navIdx.length == 0) return d.mesh;
        float[] v = new float[d.navV.length];
        for (int i = 0; i < v.length; i += 3) {
            float[] w = toWorld(p[0], p[2], p[3], d.navV[i], d.navV[i + 2]);
            v[i] = w[0]; v[i + 1] = p[1] + d.navV[i + 1]; v[i + 2] = w[1];
        }
        try {
            dfhost.terrain.NmFile nm = dfhost.terrain.NmFile.build(v, d.navIdx);
            d.mesh = NavMesh.fromBytes(name, nm.bytes()); d.mx = p[0]; d.mz = p[2]; d.myaw = p[3];
            meshBuilds++;
        } catch (Throwable e) {
            if (logged++ < 20) log("deck " + id + " navmesh build failed: " + e);
        }
        return d.mesh;
    }

    static int ufFind(int[] u, int a) { while (u[a] != a) { u[a] = u[u[a]]; a = u[a]; } return a; }

    /** the hull-local navmesh of a deck (see mesh) */
    static void buildNav(Deck d, Model m) {
        long t0 = System.nanoTime();
        int[][] nodeOf = new int[m.nx * m.nz][];
        List<float[]> nodes = new ArrayList<float[]>();   // {lx, h, lz, i, k}
        int dropKeep = 0, dropWall = 0;
        for (int i = 0; i < m.nx; i++) for (int k = 0; k < m.nz; k++) {
            float[] l = m.surf[i * m.nz + k];
            if (l == null) continue;
            float lx = m.x0 + (i + 0.5f) * m.cell, lz = m.z0 + (k + 0.5f) * m.cell;
            int[] ids = new int[l.length];
            Arrays.fill(ids, -1);
            for (int j = 0; j < l.length; j++) {
                float h = l[j];
                if (keepDepth(d, lx, h, lz, BODY_R * 0.5f) > 0f) { dropKeep++; continue; }
                // against a wall: the body would not fit (erosion by WALL_R in the four directions)
                boolean wall = false;
                for (int a = 0; a < 4 && !wall; a++) {
                    float ex = a == 0 ? WALL_R : a == 1 ? -WALL_R : 0f, ez = a == 2 ? WALL_R : a == 3 ? -WALL_R : 0f;
                    wall = !Float.isNaN(m.segment(lx, h + KNEE, lz, lx + ex, h + KNEE, lz + ez, true));
                }
                if (wall) { dropWall++; continue; }
                ids[j] = nodes.size();
                nodes.add(new float[] {lx, h, lz, i, k});
            }
            nodeOf[i * m.nz + k] = ids;
        }
        int n = nodes.size();
        int[] u = new int[4 * n];
        for (int i = 0; i < u.length; i++) u[i] = i;
        int links = 0, stairLinks = 0;
        for (int a = 0; a < n; a++) {
            float[] A = nodes.get(a);
            int i = (int) A[3], k = (int) A[4];
            for (int dir = 0; dir < 2; dir++) {   // 0 = +x neighbour, 1 = +z neighbour
                int ni = dir == 0 ? i + 1 : i, nk = dir == 0 ? k : k + 1;
                if (ni >= m.nx || nk >= m.nz) continue;
                int[] ids = nodeOf[ni * m.nz + nk];
                if (ids == null) continue;
                for (int bId : ids) {
                    if (bId < 0) continue;
                    float[] B = nodes.get(bId);
                    if (Math.abs(B[1] - A[1]) > STEP_UP) continue;
                    if (wallBetween(m, A[0], A[1], A[2], B[0], B[1], B[2], 0f)) continue;
                    // corners 0 (-x,-z) 1 (+x,-z) 2 (+x,+z) 3 (-x,+z)
                    if (dir == 0) { union(u, 4 * a + 1, 4 * bId); union(u, 4 * a + 2, 4 * bId + 3); }
                    else { union(u, 4 * a + 3, 4 * bId); union(u, 4 * a + 2, 4 * bId + 1); }
                    links++;
                    if (Math.abs(B[1] - A[1]) > 0.12f) stairLinks++;
                }
            }
        }
        int[] vid = new int[4 * n];
        Arrays.fill(vid, -1);
        float[] acc = new float[4 * 4 * n];   // per root: x, y sum, z, count
        int nv = 0;
        int[] rootV = new int[4 * n];
        Arrays.fill(rootV, -1);
        float hc = m.cell * 0.5f;
        for (int a = 0; a < n; a++) {
            float[] A = nodes.get(a);
            for (int c = 0; c < 4; c++) {
                int r = ufFind(u, 4 * a + c);
                if (rootV[r] < 0) {
                    rootV[r] = nv++;
                    acc[4 * rootV[r]] = A[0] + (c == 1 || c == 2 ? hc : -hc);
                    acc[4 * rootV[r] + 2] = A[2] + (c >= 2 ? hc : -hc);
                }
                acc[4 * rootV[r] + 1] += A[1]; acc[4 * rootV[r] + 3] += 1f;
                vid[4 * a + c] = rootV[r];
            }
        }
        float[] v = new float[3 * nv];
        for (int i = 0; i < nv; i++) { v[3 * i] = acc[4 * i]; v[3 * i + 1] = acc[4 * i + 1] / Math.max(1f, acc[4 * i + 3]); v[3 * i + 2] = acc[4 * i + 2]; }
        int[] idx = new int[6 * n];
        for (int a = 0; a < n; a++) {
            idx[6 * a] = vid[4 * a]; idx[6 * a + 1] = vid[4 * a + 1]; idx[6 * a + 2] = vid[4 * a + 2];
            idx[6 * a + 3] = vid[4 * a]; idx[6 * a + 4] = vid[4 * a + 2]; idx[6 * a + 5] = vid[4 * a + 3];
        }
        d.navV = v; d.navIdx = idx;
        log(String.format(Locale.ROOT, "deck %d navmesh (hull-local): %d quads on %s, %d links (%d stair steps), %d vertices; left out %d in part keep-outs, %d against walls; %.0f ms",
                d.id, n, m.res, links, stairLinks, nv, dropKeep, dropWall, (System.nanoTime() - t0) / 1e6));
    }

    static void union(int[] u, int a, int b) { a = ufFind(u, a); b = ufFind(u, b); if (a != b) u[a] = b; }

    /** [on-ship mobs] the captain's helm spot: the deck surface at the helm (not the highest surface there), moved out of any part's
     *  keep-out box (the wheel itself) to the nearest free spot within 3 m */
    static void pin(Deck d, Model m) {
        if (d.pinVer == d.keepVer && !Float.isNaN(d.pinX)) return;
        float g = m.exactGround(d.helmX, d.helmZ, d.helmY, 1.0f, 2.0f);
        if (Float.isNaN(g)) g = m.ground(d.helmX, d.helmZ, d.helmY);
        if (Float.isNaN(g)) g = m.hAt(d.helmX, d.helmZ);
        if (Float.isNaN(g)) g = d.helmY;
        float px = d.helmX, pz = d.helmZ, py = g;
        if (keepDepth(d, px, py, pz, BODY_R) > 0f) {
            boolean found = false;
            for (float r = 0.5f; r <= 3.01f && !found; r += 0.25f) for (int a = 0; a < 24 && !found; a++) {
                float qx = d.helmX + r * (float) Math.cos(a * Math.PI / 12), qz = d.helmZ + r * (float) Math.sin(a * Math.PI / 12);
                float q = m.exactGround(qx, qz, g, 0.4f, 0.4f);
                if (Float.isNaN(q) || keepDepth(d, qx, q, qz, BODY_R) > 0f || wallBetween(m, d.helmX, g, d.helmZ, qx, q, qz, 0f)) continue;
                px = qx; py = q; pz = qz; found = true;
            }
            log("deck " + d.id + ": the helm spot " + f(d.helmX) + "," + f(g) + "," + f(d.helmZ) + " is inside a part's keep-out box; the captain stands at "
                    + (found ? f(px) + "," + f(py) + "," + f(pz) : "the helm spot (no free spot within 3 m)"));
        }
        d.pinX = px; d.pinY = py; d.pinZ = pz; d.pinVer = d.keepVer;
    }

    /** The deck spawnpoint's sensor (spawn area) follows the hull: SensorService moves every static sphere sensor of that spawnpoint. */
    public static void moveSensors(spenefett.util.SFGUID spawnpoint, float x, float y, float z) {
        NativeServices s = NativeServices.instance();
        if (s != null && s.sensors != null) s.sensors.moveSensorsOf(spawnpoint, x, y, z);
    }

    /**
     * Sensor thread (SensorService.tick): the new pose of every deck; returns the decks with {old pose, new pose} for the carry.
     * Called with the SensorService lock NOT held; SensorService.carryDecks applies it under its lock.
     */
    static List<float[]> carryPlan() {
        List<float[]> plan = new ArrayList<float[]>();
        synchronized (decks) {
            for (java.util.Iterator<Deck> it = decks.values().iterator(); it.hasNext();) {
                Deck d = it.next();
                if (d.state == GONE) {
                    if (System.nanoTime() - d.recvNs > 120L * 1000000000L) it.remove();   // spawnpoints had 2 min to retire
                    continue;
                }
                if (d.frames == 0) continue;
                Model m = model(d);
                float[] p = d.pose();
                if (Float.isNaN(d.cx)) { d.cx = p[0]; d.cy = p[1]; d.cz = p[2]; d.cyaw = p[3]; }
                // {id, oldX, oldY, oldZ, oldYaw, newX, newY, newZ, newYaw, x0, x1, z0, z1, captainType, pin, helmX, helmY, helmZ}
                pin(d, m);   // [on-ship mobs] the deck surface at the helm, outside the wheel (was the highest surface there)
                plan.add(new float[] {d.id, d.cx, d.cy, d.cz, d.cyaw, p[0], p[1], p[2], p[3], m.x0, m.x1, m.z0, m.z1, d.captainType,
                        d.state == SAILING ? 1f : 0f, d.pinX, d.pinY, d.pinZ});
                d.cx = p[0]; d.cy = p[1]; d.cz = p[2]; d.cyaw = p[3];
            }
        }
        return plan;
    }

    // ------------------------------------------------------------------ [on-ship mobs 2026-11-01] line of sight through the hulls
    // A pirate hull's own collision (decks, walls, hull sides) blocks lines: the AI's eye lines (LosService), the GameLogic's target
    // lines (RequestService 2818), area / melee reach (2819 / 2821) and the boss's specials (DfPirateBoss). On the AI node the hull
    // poses come from the frames (decks); on the GameLogic DfPirateShips registers them here (hullPose / hullGone).
    static final Map<Integer, Object[]> glHulls = new HashMap<Integer, Object[]>();   // id -> {res, float[] {x, y, z, yaw}}
    static final Map<Integer, float[][]> glParts = new HashMap<Integer, float[][]>();
    static long losChecks, losBlocked;

    public static void hullPose(int id, String res, float x, float y, float z, float yaw) {
        synchronized (glHulls) { Object[] o = glHulls.get(id); if (o == null || !res.equals(o[0])) glHulls.put(id, new Object[] {res, new float[] {x, y, z, yaw}}); else { float[] q = (float[]) o[1]; q[0] = x; q[1] = y; q[2] = z; q[3] = yaw; } }
    }
    public static void hullGone(int id) { synchronized (glHulls) { glHulls.remove(id); glParts.remove(id); } }

    /** every live hull: {Model, float[] {x, y, z, yaw}} */
    static List<Object[]> hulls() {
        List<Object[]> l = new ArrayList<Object[]>();
        synchronized (glHulls) { for (Object[] o : glHulls.values()) l.add(new Object[] {modelOf((String) o[0]), ((float[]) o[1]).clone()}); }
        synchronized (decks) {
            for (Deck d : decks.values()) {
                if (d.state == GONE || d.frames == 0) continue;
                l.add(new Object[] {model(d), Float.isNaN(d.cx) ? d.pose() : new float[] {d.cx, d.cy, d.cz, d.cyaw}});
            }
        }
        return l;
    }

    /** The first hit of a pirate hull's collision on the segment a -> b as metres from a, or NaN; `skip` metres at both ends are not
     *  tested (the deck under a caster's feet / a target's own spot). */
    public static float hullHit(float ax, float ay, float az, float bx, float by, float bz, float skip) {
        if (glHulls.isEmpty() && decks.isEmpty()) return Float.NaN;
        float len = (float) Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az));
        if (len < 2f * skip + 0.05f) return Float.NaN;
        float best = Float.NaN;
        for (Object[] h : hulls()) {
            Model m = (Model) h[0];
            float[] p = (float[]) h[1];
            if (m.tri.length == 0) continue;
            float reach = Math.max(Math.max(-m.x0, m.x1), Math.max(-m.z0, m.z1)) + 2f;
            // quick reject: the segment's closest approach to the hull origin (horizontal)
            float sx = bx - ax, sz = bz - az, sl = sx * sx + sz * sz;
            float tt = sl < 1e-6f ? 0f : Math.max(0f, Math.min(1f, ((p[0] - ax) * sx + (p[2] - az) * sz) / sl));
            float cx = ax + sx * tt - p[0], cz = az + sz * tt - p[2];
            if (cx * cx + cz * cz > reach * reach) continue;
            if (Math.max(ay, by) < p[1] + m.hullMinY - 1f || Math.min(ay, by) > p[1] + m.hullMaxY + 1f) continue;
            float[] la = toLocal(p[0], p[2], p[3], ax, az), lb = toLocal(p[0], p[2], p[3], bx, bz);
            float f0 = skip / len, f1 = 1f - skip / len;
            float[] A = {la[0] + (lb[0] - la[0]) * f0, ay - p[1] + (by - ay) * f0, la[1] + (lb[1] - la[1]) * f0};
            float[] B = {la[0] + (lb[0] - la[0]) * f1, ay - p[1] + (by - ay) * f1, la[1] + (lb[1] - la[1]) * f1};
            float f = m.segment(A[0], A[1], A[2], B[0], B[1], B[2], false);
            if (Float.isNaN(f)) continue;
            float t = skip + f * (len - 2f * skip);
            if (Float.isNaN(best) || t < best) best = t;
        }
        return best;
    }

    /** The deck surface under a world point that stands on / above a pirate deck (within `below` m), world y; NaN = not on a deck. */
    public static float deckUnder(float x, float y, float z, float below) {
        for (Object[] h : hulls()) {
            Model m = (Model) h[0];
            float[] p = (float[]) h[1];
            float[] l = toLocal(p[0], p[2], p[3], x, z);
            if (l[0] < m.x0 || l[0] > m.x1 || l[1] < m.z0 || l[1] > m.z1) continue;
            float g = m.exactGround(l[0], l[1], y - p[1], 0.25f, below);
            if (!Float.isNaN(g)) return p[1] + g;
        }
        return Float.NaN;
    }

    /** Two bodies (positions = feet or a point up to 2.5 m above them) see each other past the pirate hulls: chest to chest, each end
     *  snapped to the deck under it when it stands on one. true = a hull's deck / wall is in between. */
    public static boolean bodiesBlocked(float ax, float ay, float az, float bx, float by, float bz) {
        if (glHulls.isEmpty() && decks.isEmpty()) return false;
        losChecks++;
        float ga = deckUnder(ax, ay + 0.2f, az, 2.7f), gb = deckUnder(bx, by + 0.2f, bz, 2.7f);
        float ya = Float.isNaN(ga) ? ay + 1.2f : ga + 1.2f, yb = Float.isNaN(gb) ? by + 1.2f : gb + 1.2f;
        boolean blocked = !Float.isNaN(hullHit(ax, ya, az, bx, yb, bz, 0.3f));
        if (blocked) losBlocked++;
        return blocked;
    }

    /** [GameLogic] the keep-out boxes (hull-local {x0, x1, z0, z1, y0, y1}) of the ship's parts around a hull: every non-body object
     *  of this host's sensor index inside the footprint, on its own collision shape (DiscService), smaller than 8 m across (helm,
     *  masts, cannons, capstans; not the hull, not the sails' spans) */
    public static float[][] partBoxes(int id, String res, float px, float py, float pz, float yaw) {
        List<float[]> out = new ArrayList<float[]>();
        StringBuilder names = new StringBuilder();
        int seen = 0, noShape = 0, tooBig = 0;
        try {
            NativeServices ns = NativeServices.instance();
            if (ns == null || ns.sensors == null) return null;
            DiscService disc = ns.requests == null ? null : ns.requests.disc();
            if (disc == null) { if (partDisc == null) partDisc = new DiscService(ns); disc = partDisc; }
            Model m = modelOf(res);
            float reach = Math.max(Math.max(-m.x0, m.x1), Math.max(-m.z0, m.z1)) + 2f;
            for (SensorService.Obj ob : ns.sensors.objectsWithin(px, py + 8f, pz, reach + 10f)) {
                if (ob.removed || ob.remoteReplica || LosService.isBody(ob.type)) continue;
                float[] lo = toLocal(px, pz, yaw, ob.x, ob.z);
                if (lo[0] < m.x0 || lo[0] > m.x1 || lo[1] < m.z0 || lo[1] > m.z1 || ob.y < py + m.hullMinY - 2f || ob.y > py + m.hullMaxY + 2f) continue;
                seen++;
                DiscService.Body b = disc.body(ob);
                float[] bb = b == null ? null : b.box;
                if (b == null) {   // a part without its own collision shape (the helm wheel, masts): a 1 m wide post from its foot, 2.4 m tall
                    noShape++;
                    bb = new float[] {-0.5f, -0.2f, -0.5f, 0.5f, 2.2f, 0.5f};
                } else if (bb == null) {
                    if (b.spheres.length == 0) continue;
                    bb = new float[] {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
                    for (int i = 0; i < b.spheres.length; i += 4) for (int k = 0; k < 3; k++) { bb[k] = Math.min(bb[k], b.spheres[i + k] - b.spheres[i + 3]); bb[3 + k] = Math.max(bb[3 + k], b.spheres[i + k] + b.spheres[i + 3]); }
                }
                float[] r = {Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE};
                for (int c = 0; c < 8; c++) {
                    float[] w = DiscService.rotate(ob.qx, ob.qy, ob.qz, ob.qw, (c & 1) == 0 ? bb[0] : bb[3], (c & 2) == 0 ? bb[1] : bb[4], (c & 4) == 0 ? bb[2] : bb[5]);
                    float[] l = toLocal(px, pz, yaw, ob.x + w[0], ob.z + w[2]);
                    float ly = ob.y + w[1] - py;
                    r[0] = Math.min(r[0], l[0]); r[1] = Math.max(r[1], l[0]); r[2] = Math.min(r[2], l[1]); r[3] = Math.max(r[3], l[1]); r[4] = Math.min(r[4], ly); r[5] = Math.max(r[5], ly);
                }
                float sx = r[1] - r[0], sz = r[3] - r[2];
                if (sx > 8f || sz > 8f || (sx < 0.15f && sz < 0.15f) || r[5] - r[4] < 0.3f) { tooBig++; continue; }
                out.add(new float[] {r[0], r[1], r[2], r[3], r[4], r[5]});
                if (names.length() < 600) names.append(names.length() > 0 ? "; " : "").append(SensorService.typeName(ob.type)).append(String.format(Locale.ROOT, " x %.1f..%.1f z %.1f..%.1f y %.1f..%.1f", r[0], r[1], r[2], r[3], r[4], r[5]));
                if (out.size() >= MAX_KEEP) break;
            }
        } catch (Throwable e) {
            if (logged++ < 20) log("part boxes of ship " + id + ": " + e);
            return null;
        }
        float[][] a = out.toArray(new float[out.size()][]);
        synchronized (glHulls) {
            float[][] old = glParts.get(id);
            if (old == null || !sameBoxes(a, old)) log("ship " + id + ": " + a.length + " part keep-out box(es) for the crew (helm, masts, cannons) of " + seen + " non-body object(s) on the hull (no shape " + noShape + ", too big / flat " + tooBig + "): " + names);
            glParts.put(id, a);
        }
        return a;
    }
    static DiscService partDisc;

    /** [GM test] a spawn candidate of the hull near the world point (x, z): on a deck level at least 2 m BELOW y (below = true), else
     *  on the same level (height within 0.6 m) 5-8 m away; world {x, y, z} or null */
    public static float[] spotOnLevel(String res, float px, float py, float pz, float yaw, float x, float y, float z, boolean below) {
        Model m = modelOf(res);
        float[] l = toLocal(px, pz, yaw, x, z);
        float ly = y - py, bd = Float.MAX_VALUE;
        float[] best = null;
        for (float[] c : m.cand) {
            float h = (float) Math.hypot(c[0] - l[0], c[2] - l[1]);
            if (below ? c[1] > ly - 2f : (Math.abs(c[1] - ly) > 0.6f || h < 5f || h > 8f)) continue;
            if (h < bd) { bd = h; best = c; }
        }
        if (best == null) return null;
        float[] w = toWorld(px, pz, yaw, best[0], best[2]);
        return new float[] {w[0], py + best[1] + 0.05f, w[1]};
    }

    public static String report() {
        StringBuilder b = new StringBuilder("pirate decks: decks=" + decks.size() + " frames=" + framesIn + " carried=" + carried + " pinned=" + pinned
                + " edgeRefusals=" + refusedEdge + " (step " + refusedStep + ") wallRefusals=" + refusedWall + " keepOutRefusals=" + refusedKeep + " meshBuilds=" + meshBuilds
                + " losChecks=" + losChecks + " losBlocked=" + losBlocked);
        synchronized (decks) {
            for (Deck d : decks.values()) b.append(" | #").append(d.id).append(" state ").append(d.state).append(" at ").append(f(d.x)).append(",").append(f(d.z));
        }
        return b.toString();
    }

    static String f(float v) { return String.format(Locale.ROOT, "%.1f", v); }
    static void log(String s) { NativeServices.log("pirates: " + s); }

    /** Self test of the deck models on the local data: java -cp classes;test1048.jar -Ddfhost.dataRoot=... dfhost.services.PirateDecks */
    public static void main(String[] a) {
        String[] ships = a.length > 0 ? a : new String[] {"r_Warship_01", "r_Warship_02", "r_Warship_03", "r_Warship_04"};
        for (String s : ships) {
            Model m = modelOf(s);
            System.out.println(m);
            StringBuilder row = new StringBuilder();
            for (int k = m.nz - 1; k >= 0; k -= 3) {
                row.setLength(0);
                for (int i = 0; i < m.nx; i++) { float h = m.h[i * m.nz + k]; row.append(Float.isNaN(h) ? ' ' : h < m.mainDeck - 1.5f ? '_' : h > m.mainDeck + 1.5f ? '^' : '='); }
                System.out.println("  " + row);
            }
        }
    }
}
