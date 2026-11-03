package dfhost.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * [ai review LOS 2026-10-23, notes/ai_review_2026-10-23.md section 8] 2823 gmb SFMultipleLineContainmentRequest answered
 * the way the native handler does it (sfmiddleware FUN_01330220 -> FUN_012ea330 -> FUN_012ea1d0):
 *
 * <ul>
 * <li>Flags (gmb.hsB, request +0x50): 0x2 set = every hit on the line, clear = only the closest one (local_68 = !(flags &amp; 2),
 *     the single best of all candidates pushed at the end of FUN_012ea330); 0x4 / 0x8 = front / back faces (local_c4; every
 *     Java sender sets both: fzn 13 and 0xD|16, eip 30 -&gt; two-sided); 0x10 widens the candidate exclusion mask from 4 to
 *     4|2|8 (local_6c = (flags &amp; 0x10) ? 14 : 4): liquids are not hit - fzn.h sets it for a monster that cannot swim
 *     (cts().bZy() false) so its ground probe finds the bottom, not the water surface. Flag 0x1 is not read.</li>
 * <li>Every line must be unit length (|d| within 0.001 of 1), else the native logs "This line is NOT unit" and skips it.</li>
 * <li>Candidates: every collidable scene node - the terrain, placed level geometry and the BODIES of characters and
 *     monsters - minus the nodes named by the ignore list gmb.hsD (resolved through the scene's GUID map; fzn sends
 *     {own body ctk(), target cp()}, its ground probe the monster's whole group cth(), eip none). Exact triangle tests,
 *     0 &lt;= t &lt; Length.</li>
 * <li>Answer per hit (dum): eGh = line index, lB = t, WorldPosition = start + t d, eGi = normal, bT / mF = the node's two
 *     GUIDs (+0x20 engine, +0x28 owner), ResourceType = node +0xdc. World geometry answers RESERVED_GUID and r_Terrain /
 *     the liquid type, as our shooter does for the missile timers (ddg tests IU == bvd.cVR).</li>
 * </ul>
 *
 * What the Java then does with it (fzn.a(kfz, dum[]), java_1048debug/fzn.java): a hit whose ResourceType descends from
 * r_Living Creatures is ignored, so is a ladder when the target is climbing and a liquid on the EYE_TO_EYE line; a target
 * is invisible only when all three lines (eye, pelvis, leg) are blocked. So bodies in between do NOT hide a target in the
 * original either - and because only the closest hit comes back, a body in front of a wall hides the wall.
 *
 * Bodies here are vertical cylinders from the sensor index (living creatures only; houses / props / items are not
 * collision-modelled), height from the creature model's eye attach point (lft.JJ, the same value the Java uses for its
 * eye lines) / 0.9, radius 0.5 m (kfz default) scaled with the height. Static and terrain hits are exact.
 * -Ddfhost.los.native=false restores the previous answer (closest static face + terrain sampled every 2 m, no bodies).
 */
final class LosService {
    static final boolean NATIVE = !"false".equalsIgnoreCase(System.getProperty("dfhost.los.native", "true"));
    static final int R_LIVING = 100292, R_TERRAIN = RequestService.GROUND_RESOURCE_TYPE, R_WATER = 101864;
    static final int MAX_ALL_HITS = 32;

    private final SensorService sensors;
    long hitsHull;
    long lines, nonUnit, hitsBody, hitsStatic, hitsTerrain, hitsLiquid, ignoredBodies, requests, allHitRequests, liquidOff, clearLines;

    LosService(SensorService sensors) { this.sensors = sensors; }

    static final class Hit {
        float t, x, y, z, nx, ny = 1f, nz;
        SFGUID engine = SFGUID.RESERVED_GUID, owner = SFGUID.RESERVED_GUID;
        int type;
        String kind;
        public String toString() { return kind + " t=" + t + " type=" + type + " " + owner; }
    }

    /** One line (unit d). flags = gmb.hsB. Returns the hits (closest only unless flags &amp; 2), sorted by t. */
    List<Hit> cast(float ox, float oy, float oz, float dx, float dy, float dz, float len, int flags, SFGUID[] ignore) {
        lines++;
        boolean all = (flags & 0x2) != 0, liquids = (flags & 0x10) == 0;
        if (!liquids) liquidOff++;
        List<Hit> out = new ArrayList<Hit>(all ? 4 : 1);
        float limit = len;
        // placed level geometry (exact, two-sided)
        if (Ground.STATIC) {
            float from = 0f;
            for (int k = 0; k < (all ? MAX_ALL_HITS : 1); k++) {
                float rest = limit - from;
                if (!(rest > 0f)) break;
                dfhost.terrain.StaticWorld.Hit w = Ground.staticRay(ox + dx * from, oy + dy * from, oz + dz * from, dx, dy, dz, rest, 0L);
                if (w == null) break;
                Hit h = world(from + w.t, ox, oy, oz, dx, dy, dz, w.nx, w.ny, w.nz, R_TERRAIN, "static " + w.object);
                out.add(h);
                if (!all) { limit = h.t; break; }
                from = h.t + 1e-3f;
            }
        }
        // [on-ship mobs 2026-11-01] a pirate hull's own collision (decks, walls, hull sides) blocks the line like placed geometry:
        // a monster no longer sees (and casts at) a player through the hull or the deck between two deck levels
        {
            float hh = PirateDecks.hullHit(ox, oy, oz, ox + dx * limit, oy + dy * limit, oz + dz * limit, 0.2f);
            if (!Float.isNaN(hh)) {
                out.add(world(hh, ox, oy, oz, dx, dy, dz, -dx, -dy, -dz, R_TERRAIN, "hull"));
                hitsHull++;
                if (!all) limit = hh;
            }
        }
        // terrain mesh + tile pieces, then liquids (exact)
        for (int pass = 0; pass < (liquids ? 2 : 1); pass++) {
            boolean liq = pass == 1;
            float from = 0f;
            float[] n = new float[3];
            for (int k = 0; k < (all ? MAX_ALL_HITS : 1); k++) {
                float t = Ground.terrainRay(ox, oy, oz, dx, dy, dz, from == 0f ? -1e-6f : from, limit, liq, n);
                if (Float.isNaN(t)) break;
                Hit h = world(t, ox, oy, oz, dx, dy, dz, n[0], n[1], n[2], liq ? R_WATER : R_TERRAIN, liq ? "liquid" : "terrain");
                out.add(h);
                if (!all) { limit = t; break; }
                from = t + 1e-3f;
            }
        }
        // bodies (characters, monsters) minus the ignore list
        float mx = ox + dx * limit * 0.5f, my = oy + dy * limit * 0.5f, mz = oz + dz * limit * 0.5f;
        for (SensorService.Obj ob : sensors.objectsWithin(mx, my, mz, limit * 0.5f + 6f)) {
            if (!isBody(ob.type)) continue;
            if (ignored(ignore, ob)) { ignoredBodies++; continue; }
            float[] dim = bodyDims(ob.type);
            float[] c = cylinder(ox, oy, oz, dx, dy, dz, limit, ob.x, ob.y, ob.z, dim[0], dim[1]);
            if (c == null) continue;
            Hit h = new Hit();
            h.t = c[0]; h.x = ox + dx * c[0]; h.y = oy + dy * c[0]; h.z = oz + dz * c[0];
            h.nx = c[1]; h.ny = c[2]; h.nz = c[3];
            h.engine = ob.engine; h.owner = ob.owner != null ? ob.owner : ob.engine; h.type = ob.type; h.kind = "body";
            out.add(h);
            if (!all) limit = h.t;
        }
        if (out.isEmpty()) { clearLines++; return out; }
        Collections.sort(out, BY_T);
        if (!all) out = new ArrayList<Hit>(out.subList(0, 1));
        for (Hit h : out) {
            if ("body".equals(h.kind)) hitsBody++;
            else if ("terrain".equals(h.kind)) hitsTerrain++;
            else if ("liquid".equals(h.kind)) hitsLiquid++;
            else hitsStatic++;
        }
        return out;
    }

    static final Comparator<Hit> BY_T = new Comparator<Hit>() { public int compare(Hit a, Hit b) { return Float.compare(a.t, b.t); } };

    private static Hit world(float t, float ox, float oy, float oz, float dx, float dy, float dz, float nx, float ny, float nz, int type, String kind) {
        Hit h = new Hit();
        h.t = t; h.x = ox + dx * t; h.y = oy + dy * t; h.z = oz + dz * t;
        h.nx = nx; h.ny = ny; h.nz = nz; h.type = type; h.kind = kind;
        return h;
    }

    static boolean ignored(SFGUID[] ignore, SensorService.Obj ob) {
        if (ignore == null) return false;
        for (SFGUID g : ignore) if (g != null && (RequestService.sameObject(g, ob.engine) || RequestService.sameObject(g, ob.owner))) return true;
        return false;
    }

    /** Living creatures (players, monsters, mounts); without a resource tree (headless tests) every typed object counts. */
    static boolean isBody(int type) {
        if (type <= 0) return false;
        Boolean b = BODY.get(type);
        if (b == null) {
            boolean tree = SensorService.typeName(type) != null;
            b = tree ? (type == R_LIVING || SensorService.isDescendant(type, R_LIVING)) : Boolean.TRUE;
            synchronized (BODY) { BODY.put(type, b); }
        }
        return b;
    }
    private static final Map<Integer, Boolean> BODY = java.util.Collections.synchronizedMap(new HashMap<Integer, Boolean>());
    private static final Map<Integer, float[]> DIMS = java.util.Collections.synchronizedMap(new HashMap<Integer, float[]>());

    /** {radius, height} of a creature's body: the model's eye attach point (lft.JJ, default 1.5) / 0.9; radius 0.5 m per 1.85 m. */
    static float[] bodyDims(int type) {
        float[] d = DIMS.get(type);
        if (d != null) return d;
        float eye = 1.65f;
        try {
            Class<?> lft = Refl.cls("lft");
            if (lft != null) {
                Object v = lft.getMethod("JJ", int.class).invoke(null, type);
                if (v instanceof Float && (Float) v > 0.2f && (Float) v < 10f) eye = (Float) v;
            }
        } catch (Throwable e) { /* model data not loaded (headless test): default */ }
        float h = eye / 0.9f;
        float r = Math.max(0.3f, Math.min(2.5f, 0.5f * h / 1.85f));
        d = new float[] { r, h };
        DIMS.put(type, d);
        return d;
    }

    /** Segment vs vertical cylinder (radius R, feet y .. y + H): {t, nx, ny, nz} of the entry (t = 0 when it starts inside), or null. */
    static float[] cylinder(float ox, float oy, float oz, float dx, float dy, float dz, float L, float cx, float cy, float cz, float R, float H) {
        float ylo = cy, yhi = cy + H;
        float ex = ox - cx, ez = oz - cz;
        float a = dx * dx + dz * dz, b = 2f * (ex * dx + ez * dz), c = ex * ex + ez * ez - R * R;
        float t0, t1;
        if (a < 1e-8f) {
            if (c > 0f) return null;
            t0 = 0f; t1 = L;
        } else {
            float disc = b * b - 4f * a * c;
            if (disc < 0f) return null;
            float sq = (float) Math.sqrt(disc);
            t0 = (-b - sq) / (2f * a); t1 = (-b + sq) / (2f * a);
            if (t1 < 0f || t0 >= L) return null;
            if (t0 < 0f) t0 = 0f;
            if (t1 > L) t1 = L;
        }
        // y range of the line inside the infinite cylinder: [t0, t1] clipped by the caps
        float ya = oy + dy * t0, yb = oy + dy * t1;
        if (Math.max(ya, yb) < ylo || Math.min(ya, yb) > yhi) return null;
        float te = t0;
        if (ya < ylo || ya > yhi) {
            if (Math.abs(dy) < 1e-9f) return null;
            float capY = ya > yhi ? yhi : ylo;
            te = (capY - oy) / dy;
            if (te < t0 || te > t1 || te >= L) return null;
            return new float[] { te, 0f, ya > yhi ? 1f : -1f, 0f };
        }
        float px = ox + dx * te - cx, pz = oz + dz * te - cz, n = (float) Math.sqrt(px * px + pz * pz);
        if (n < 1e-4f) return new float[] { te, -dx, -dy, -dz };
        return new float[] { te, px / n, 0f, pz / n };
    }

    /** The full 2823 answer: dum[] for the request's lines. */
    Object answer(Object req) {
        requests++;
        lastKinds.clear();
        Object linesArr = Refl.getOr(req, "hsC", null);
        int flags = Refl.getInt(req, "hsB");
        if ((flags & 2) != 0) allHitRequests++;
        Object ig = Refl.getOr(req, "hsD", null);
        SFGUID[] ignore = ig instanceof SFGUID[] ? (SFGUID[]) ig : null;
        List<Object> hits = new ArrayList<Object>();
        int count = linesArr == null ? 0 : java.lang.reflect.Array.getLength(linesArr);
        for (int i = 0; i < count; i++) {
            Object line = java.lang.reflect.Array.get(linesArr, i);
            if (line == null) continue;
            SFVector3 from = (SFVector3) Refl.getOr(line, "GS", null), dir = (SFVector3) Refl.getOr(line, "Direction", null);
            float length = Refl.getFloat(line, "Length");
            if (from == null || dir == null || !(length > 0f) || Float.isInfinite(length)) continue;
            float dl = (float) Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
            if (Math.abs(dl - 1f) > 0.001f) {   // native: "This line is NOT unit: %d" (SFContainmentRequestManager.cpp:1859), no test
                if (nonUnit++ < 5) NativeServices.log("services: 2823 line " + i + " is NOT unit (|d| = " + dl + "), skipped as the native does");
                continue;
            }
            for (Hit h : cast(from.x, from.y, from.z, dir.x, dir.y, dir.z, length, flags, ignore)) {
                Object d = Refl.newInstance("dum");
                Refl.set(d, "eGh", i); Refl.set(d, "bT", h.engine); Refl.set(d, "mF", h.owner);
                Refl.set(d, "lB", h.t); Refl.set(d, "WorldPosition", new SFVector3(h.x, h.y, h.z));
                Refl.set(d, "eGi", new SFVector3(h.nx, h.ny, h.nz)); Refl.set(d, "ResourceType", h.type);
                hits.add(d);
                lastKinds.add(h.kind);
            }
        }
        lastHits = hits;
        Object r = Refl.newInstance("cjl");
        Refl.set(r, "ada", Refl.getOr(req, "ada", null)); Refl.set(r, "pt", Refl.getOr(req, "GUID", null));
        Refl.set(r, "cW", NativeServices.SF_OK);
        Object array = java.lang.reflect.Array.newInstance(Refl.cls("dum"), hits.size());
        for (int i = 0; i < hits.size(); i++) java.lang.reflect.Array.set(array, i, hits.get(i));
        Refl.set(r, "dGO", array);
        return r;
    }
    /** Hits of the last answer (CombatTap, tests). */
    List<Object> lastHits = Collections.emptyList();
    final List<String> lastKinds = new ArrayList<String>();

    String report() {
        return "los(native=" + NATIVE + "): requests=" + requests + " (all-hits " + allHitRequests + ") lines=" + lines + " clear=" + clearLines
                + " hits body=" + hitsBody + " static=" + hitsStatic + " terrain=" + hitsTerrain + " liquid=" + hitsLiquid
                + " hull=" + hitsHull + " ignoredBodies=" + ignoredBodies + " liquidsOff=" + liquidOff + " nonUnit=" + nonUnit;
    }
}
