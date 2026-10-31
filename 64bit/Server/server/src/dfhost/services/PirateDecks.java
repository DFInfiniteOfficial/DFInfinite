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
        float cell = 1f;
        int nx, nz;
        float[][] surf;           // per cell: walkable heights with >= HEADROOM free above (ascending), or null
        float[] h;                // per cell: the highest walkable surface (top deck / castles), NaN = none
        float mainDeck;           // median of h (local)
        float hullMinY, hullMaxY;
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
        ByteBuffer b = ByteBuffer.allocate(4 * 15 + 12).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC).putInt(id).putInt(state).putInt(res).putInt(captainType);
        b.putFloat(x).putFloat(y).putFloat(z).putFloat(yaw).putFloat(vx).putFloat(vz).putFloat(yawRate);
        b.putFloat(helmX).putFloat(helmY).putFloat(helmZ);
        b.putLong(duel).putInt(bossPhase);
        return b.array();
    }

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

    /** Every up-facing collision surface per cell with HEADROOM free above it (any surface counts as a ceiling). */
    static void raster(Model m, dfhost.terrain.MeshFiles.Soup s) {
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 1; i < s.v.length; i += 3) { minY = Math.min(minY, s.v[i]); maxY = Math.max(maxY, s.v[i]); }
        m.hullMinY = minY; m.hullMaxY = maxY;
        float cap = Float.parseFloat(System.getProperty("dfhost.pirates.deckCap", "16"));   // m above the waterline: no roofs of tall castles
        List<List<float[]>> cells = new ArrayList<List<float[]>>(m.nx * m.nz);   // {height, walkable 0/1}
        for (int i = 0; i < m.nx * m.nz; i++) cells.add(null);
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
        float g = m.ground(nl[0], nl[1], l[1]);   // the surface of the walker's own deck in the next cell
        if (Float.isNaN(g)) { refusedEdge++; return REFUSE; }   // off the deck, into a wall / the hull side
        return new float[] {nx, p[1] + g, nz};
    }

    /** Deck navmesh "pirate_deck_<id>" at the current pose (rebuilt after 0.5 m / 1 deg of hull movement), or null. */
    static synchronized NavMesh mesh(String name) {
        int id = idOf(name);
        Deck d = deck(id);
        if (d == null) return null;
        float[] p = d.pose();
        if (d.mesh != null && Math.abs(p[0] - d.mx) < 0.5f && Math.abs(p[2] - d.mz) < 0.5f && Math.abs(p[3] - d.myaw) < 0.017f) return d.mesh;
        Model m = model(d);
        float cell = 2f;
        int nx = Math.max(2, (int) ((m.x1 - m.x0 - 2f) / cell)), nz = Math.max(2, (int) ((m.z1 - m.z0 - 4f) / cell));
        float ox = m.x0 + 1f, oz = m.z0 + 2f;
        int levels = Math.max(1, m.levels.length), per = (nx + 1) * (nz + 1);
        float[] v = new float[3 * per * levels];
        List<Integer> tri = new ArrayList<Integer>();
        for (int L = 0; L < levels; L++) {   // one grid per deck level; levels are not connected (each part of the crew fights on its deck)
            float ly = m.levels.length == 0 ? m.mainDeck : m.levels[L][2];
            for (int i = 0; i <= nx; i++) for (int k = 0; k <= nz; k++) {
                float[] w = toWorld(p[0], p[2], p[3], ox + i * cell, oz + k * cell);
                int o = 3 * (L * per + i * (nz + 1) + k);
                v[o] = w[0]; v[o + 1] = p[1] + ly; v[o + 2] = w[1];
            }
            for (int i = 0; i < nx; i++) for (int k = 0; k < nz; k++) {
                float g = m.ground(ox + (i + 0.5f) * cell, oz + (k + 0.5f) * cell, ly);
                if (Float.isNaN(g) || (m.levels.length > 0 && m.levelOf(g) != L)) continue;
                int a = L * per + i * (nz + 1) + k, b = L * per + (i + 1) * (nz + 1) + k, c = L * per + (i + 1) * (nz + 1) + k + 1, e = L * per + i * (nz + 1) + k + 1;
                tri.add(a); tri.add(b); tri.add(c); tri.add(a); tri.add(c); tri.add(e);
            }
        }
        if (tri.isEmpty()) return d.mesh;
        int[] idx = new int[tri.size()];
        for (int i = 0; i < idx.length; i++) idx[i] = tri.get(i);
        try {
            dfhost.terrain.NmFile nm = dfhost.terrain.NmFile.build(v, idx);
            d.mesh = NavMesh.fromBytes(name, nm.bytes()); d.mx = p[0]; d.mz = p[2]; d.myaw = p[3];
            meshBuilds++;
        } catch (Throwable e) {
            if (logged++ < 20) log("deck " + id + " navmesh build failed: " + e);
        }
        return d.mesh;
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
                float hy = m.hAt(d.helmX, d.helmZ);
                plan.add(new float[] {d.id, d.cx, d.cy, d.cz, d.cyaw, p[0], p[1], p[2], p[3], m.x0, m.x1, m.z0, m.z1, d.captainType,
                        d.state == SAILING ? 1f : 0f, d.helmX, Float.isNaN(hy) ? d.helmY : hy, d.helmZ});
                d.cx = p[0]; d.cy = p[1]; d.cz = p[2]; d.cyaw = p[3];
            }
        }
        return plan;
    }

    public static String report() {
        StringBuilder b = new StringBuilder("pirate decks: decks=" + decks.size() + " frames=" + framesIn + " carried=" + carried + " pinned=" + pinned
                + " edgeRefusals=" + refusedEdge + " meshBuilds=" + meshBuilds);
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
