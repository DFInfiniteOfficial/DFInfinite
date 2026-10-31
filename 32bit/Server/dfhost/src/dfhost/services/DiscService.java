package dfhost.services;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/** Native 0132f570 / 012ea6a0 melee fan. Bodies use the authored StaticScheme,
 * compiled by compile_actor_collision.py, shared with the native client.
 * [faithful melee 2026-10-29, reports\MELEE_DEEP_RESEARCH_2026-10-29.md]
 *  - hit location = 012efac0 with the target's forward = local (0,0,-1) (the constant at 016a9694; bodies face -Z: xp.a /
 *    lzi.cud "yaw 0 = facing -Z"); the earlier +Z version reported every front hit as a back hit and vice versa;
 *  - the fan returns the first NODE on each ray like scene_query.hpp:112: dynamic structures (clan walls, gates, towers,
 *    cannons, stones ...) are tested against their own static AABB-tree scheme (object-local triangles, LevelObjects), or
 *    their bounding box when the scheme is missing, so monster swings ("tg_Creatures and Structures") and siege hammers
 *    ("tg_Has Health") still reach them, and they shield what stands behind them, as in the original;
 *  - a living body without an authored scheme gets a capsule from its eye height (LosService.bodyDims) instead of being
 *    unhittable; every such type is logged once and counted in report(). */
final class DiscService {
    static final class Body { final float[] spheres; final float radius; int physics; String kind = "scheme";
        float[] tris; float[] box; String name;   // [faithful melee] structures: object-local triangles (9 floats each) + bounds
        Body(float[] v, float r) { spheres = v; radius = r; } }
    static final class Hit { SFGUID engine, owner; SFVector3 position; int type, location = -1; float distance; String kind; }
    private final NativeServices s;
    private Map<String, Body> bodies;
    private final Map<Integer, String> models = new HashMap<Integer, String>();
    private final Set<Integer> missing = new HashSet<Integer>();
    private final Map<String, Body> structures = new HashMap<String, Body>();
    private final Map<Integer, Body> fallbacks = new HashMap<Integer, Body>();
    private final Map<Integer, Boolean> structureType = new HashMap<Integer, Boolean>();
    // [archery faithful 2026-10-29] the collision scheme the game swapped a body to (3353 hal SFSwapCollisionScheme: crouching,
    // resting, downed / dead; collisionschemeinfolist.xml), keyed by the engine object; read by the missile test (ShooterService).
    private final Map<Long, Body> postures = new java.util.LinkedHashMap<Long, Body>(256, .75f, true) {
        private static final long serialVersionUID = 1L;
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Body> e) { return size() > 20000; } };
    private final Map<String, Body> schemes = new HashMap<String, Body>();
    int postureSwaps = 0, postureCleared = 0;
    private dfhost.terrain.LevelObjects levelObjects;
    private boolean levelObjectsTried;
    int structureHits = 0, fallbackHits = 0, structureShapes = 0, structureBoxes = 0;
    /** [audit3 W2-D] the compiled actor body schemes (rebuild64 tools/compile_actor_collision.py); -Ddfhost.disc.actorCollision=<file>.
     *  [faithful melee 2026-10-29] default: <dfhost.home>/data/actor_collision.bin when dfhost.home is set, else <dataRoot>/../../
     *  actor_collision.bin (= <install root>/data/actor_collision.bin in the workspace's 32bit/Client/Game and the Linux /opt/dfi
     *  layout), else that 32bit/Client/Game path even when missing (workspace = first folder above the working folder or the
     *  classes holding dfi_layout.tsv). */
    static final String ACTOR_COLLISION = actorCollisionPath();
    static String actorCollisionPath() {
        String p = System.getProperty("dfhost.disc.actorCollision");
        if (p != null && p.trim().length() > 0) return p.trim();
        List<File> c = new ArrayList<File>();
        // (no dfhost.Home reference: the live servers may run a build without that class)
        String home = System.getProperty("dfhost.home");
        if (home != null && home.trim().length() > 0) c.add(new File(home.trim(), "data/actor_collision.bin"));
        File dev = new File(NativeServices.DATA_ROOT).getAbsoluteFile().getParentFile();
        if (dev != null && dev.getParentFile() != null) c.add(new File(dev.getParentFile(), "actor_collision.bin"));
        File ws = workspace();
        if (ws != null) c.add(new File(ws, "32bit/Client/Game/data/actor_collision.bin"));
        for (File f : c) if (f.isFile()) return f.getPath();
        return new File(ws != null ? new File(ws, "32bit/Client/Game") : new File("."), "data/actor_collision.bin").getPath();
    }
    /** the first folder holding dfi_layout.tsv above the working folder or the classes, else null (same search as dfhost.Home) */
    static File workspace() {
        List<File> starts = new ArrayList<File>();
        starts.add(new File(System.getProperty("user.dir", ".")));
        try {
            starts.add(new File(DiscService.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
        } catch (Throwable t) {
            // no code source: the working folder alone decides
        }
        for (File s : starts) for (File d = s.getAbsoluteFile(); d != null; d = d.getParentFile()) if (new File(d, "dfi_layout.tsv").isFile()) return d;
        return null;
    }
    /** 012efac0 thresholds: the disc (0132f480) passes 2.0944 / 2.0944, the line (0132ddc0) and sphere (0132d100) 1.3708 / 1.7708. */
    static final float DISC_FRONT = 2.0943952f, LINE_FRONT = 1.3707963f, LINE_BACK = 1.7707964f;
    /** physics bits of the bodies that get a hit location (012efac0 / 012efbe0: & 0xc00c0 = character, mount, biped, quadruped) */
    static final int LOCATED = 0xc00c0, BIPED = 1 << 18;
    /** resource groups a structure-like target lives under (targetgroups.xml: tg_Creatures and Structures, tg_Has Health, tg_Creatures) */
    static final String[] STRUCTURE_GROUPS = {"r_Structures", "r_Clanstones", "r_Dynamic Clan Bindstones", "r_Quest Target Props", "r_Teleporters",
        "r_Funhulks", "r_Artillery", "r_Clan Structures", "r_Control Points", "r_Player Houses", "r_Vehicles", "r_Destroyable Monster Structures"};
    DiscService(NativeServices services) { s = services; }
    static boolean finite(float v) { return !Float.isNaN(v) && !Float.isInfinite(v); }
    static String key(String name) {
        if (name == null) return "";
        String n = name.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (n.contains("..") || n.contains(":")) return "";
        return n.substring(n.lastIndexOf('/') + 1);
    }
    private static byte[] read(File f, int max) throws java.io.IOException {
        long size = f.length(); if (size <= 0 || size > max) throw new java.io.IOException("invalid size " + f);
        byte[] raw = new byte[(int)size]; FileInputStream in = new FileInputStream(f);
        try { int off = 0; while (off < raw.length) { int n = in.read(raw, off, raw.length - off); if (n < 0) throw new java.io.IOException("short read"); off += n; } }
        finally { in.close(); } return raw;
    }
    synchronized int loaded() { load(); return bodies.size(); }
    private void load() {
        if (bodies != null) return;
        Map<String, Body> result = new HashMap<String, Body>();
        try {
            ByteBuffer b = ByteBuffer.wrap(read(new File(ACTOR_COLLISION), 16777216)).order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt() != 0x4c434644 || b.getInt() != 1) throw new java.io.IOException("DFCL header");
            int count = b.getInt(); if (count < 0 || count > 8192) throw new java.io.IOException("DFCL count");
            for (int i = 0; i < count; i++) {
                int len = b.getInt(); if (len < 1 || len > 4096 || len > b.remaining()) throw new java.io.IOException("DFCL name");
                byte[] name = new byte[len]; b.get(name); String model = key(new String(name, "UTF-8"));
                b.getFloat(); b.getFloat(); b.getFloat(); float radius = b.getFloat(); int kind = b.getInt(), n = b.getInt();
                if (!finite(radius) || radius < 0 || n < 0 || n > 4096 || (kind != 0 && kind != 2 && kind != 11)) throw new java.io.IOException("DFCL shape");
                float[] spheres = new float[n * 4]; for (int j = 0; j < spheres.length; j++) { spheres[j] = b.getFloat(); if (!finite(spheres[j]) || (j % 4 == 3 && spheres[j] < 0)) throw new java.io.IOException("DFCL sphere"); }
                Body body = new Body(spheres, radius); body.physics = physics(model); body.name = model; result.put(model, body);
            }
            if (b.hasRemaining()) throw new java.io.IOException("DFCL trailing bytes");
            NativeServices.log("disc collision: loaded " + result.size() + " authored body schemes from " + ACTOR_COLLISION);
        } catch (Exception e) { result.clear(); NativeServices.log("disc collision unavailable (no fabricated body hits): " + ACTOR_COLLISION + ": " + e); }
        bodies = result;
    }
    /** PhysicsObjectType bit of an animation definition (xml/animations/<model>); 1 (static) when it says nothing. */
    private int physics(String model) throws java.io.IOException {
        File f = new File(s.data.root, "xml/animations/" + model);
        if (!f.isFile()) { File g = s.data.find("xml/animations/" + model); if (g != null) f = g; }
        return physicsOf(new String(read(f, 8388608), "UTF-8"), 1);
    }
    static int physicsOf(String xml, int dflt) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<PhysicsObjectType\\s+Value=\"([^\"]+)\"").matcher(xml);
        if (!m.find()) return dflt;
        String type = m.group(1).toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "");
        String[] names = {"static", "liquid", "waterfall", "river", "tombstone", "ladder", "character", "mount", "smallboat", "tank", "largeboat", "elevator", "spawnable", "wildlife", "repulsive", "mediumboat", "targetablenoncollider", "seamonster", "bipedmonster", "quadpedmonster", "flyingmonster"};
        for (int i = 0; i < names.length; i++) if (type.equals(names[i])) return 1 << i;
        return dflt;
    }
    /** The definition the object was assembled from (o.model), else its resource tree mesh. */
    private String treeModel(SensorService.Obj o) {
        String model = models.get(o.type);
        if (model == null) { DataFiles.TreeEntry entry = s.data.treeEntry(SensorService.typeName(o.type));
            model = entry == null || entry.mesh == null || "NULL".equalsIgnoreCase(entry.mesh) ? "" : entry.mesh; models.put(o.type, model); }
        return model;
    }
    synchronized Body body(SensorService.Obj o) {   // [archery faithful] synchronized: the shooter (sensor thread) asks too
        load(); Body b = bodies.get(key(o.model)); if (b != null) return b;
        String tree = treeModel(o);
        b = bodies.get(key(tree)); if (b != null) return b;
        // [faithful melee] a structure-like node with its own collision scheme (not under xml/animations)
        b = structure(o.model, o.type); if (b == null) b = structure(tree, o.type); if (b != null) return b;
        if (!LosService.isBody(o.type) || isStructureType(o.type)) return null;
        // [faithful melee] a living body with no authored scheme: capsule from the eye height, never unhittable
        b = fallbacks.get(o.type);
        if (b == null) {
            float[] d = LosService.bodyDims(o.type); b = capsule(d[0], d[1]);
            int ph = BIPED; String m = o.model != null && o.model.length() > 0 ? o.model : tree;
            try { File f = m.length() > 0 ? s.data.resource(m) : null; if (f != null) ph = physicsOf(new String(read(f, 8388608), "UTF-8"), BIPED); } catch (Exception ignored) { }
            if (ph == 1) ph = BIPED;
            b.physics = ph; b.kind = "fallback"; b.name = m; fallbacks.put(o.type, b);
            if (missing.add(o.type)) NativeServices.log(String.format(Locale.ROOT, "disc collision: fallback capsule for body type %d (%s) model %s tree %s: radius %.2f m, height %.2f m (fallback types so far: %d)",
                o.type, SensorService.typeName(o.type), o.model, tree, d[0], d[1], fallbacks.size()));
        }
        return b;
    }
    /** Spheres of radius r stacked from the feet to height h (a capsule). */
    static Body capsule(float r, float h) {
        r = Math.max(0.2f, r); h = Math.max(2 * r, h);
        int n = Math.max(2, (int) Math.ceil((h - 2 * r) / r) + 1); float[] v = new float[n * 4];
        for (int i = 0; i < n; i++) { v[4*i] = 0; v[4*i+1] = r + (h - 2 * r) * i / (n - 1); v[4*i+2] = 0; v[4*i+3] = r; }
        return new Body(v, h * .5f + r);
    }
    synchronized boolean isStructureType(int type) {
        Boolean v = structureType.get(type);
        if (v == null) {
            boolean in = false;
            for (String g : STRUCTURE_GROUPS) { DataFiles.TreeEntry e = s.data.treeEntry(g);
                if (e != null && (e.type == type || SensorService.isDescendant(type, e.type))) { in = true; break; } }
            structureType.put(type, v = in);
        }
        return v;
    }
    /** Collision shape of a non-actor definition (xml path below dfdata/xml), or null: AABB-tree triangles, else its bounding box. */
    private Body structure(String model, int type) {
        if (model == null || model.length() == 0) return null;
        String n = DataFiles.norm(model).toLowerCase(Locale.ROOT); if (n.startsWith("xml/")) n = n.substring(4);
        if (n.startsWith("animations/") || n.contains("..") || n.contains(":") || !n.endsWith(".xml")) return null;
        if (structures.containsKey(n)) return structures.get(n);
        Body b = null;
        // without a resource tree (headless) every definition outside animations/ may be a structure; with one, only the target groups
        if (SensorService.typeName(type) == null || isStructureType(type)) {
            try {
                File f = s.data.resource(n);
                dfhost.terrain.LevelObjects.XmlObject def = f == null ? null : dfhost.terrain.LevelObjects.parseDefinition(f, n);
                if (def != null && (def.schemeType == null || !def.schemeType.equalsIgnoreCase("SFDUMMYCOLLISIONSCHEME"))) {
                    String xml = new String(read(f, 8388608), "ISO-8859-1");
                    dfhost.terrain.MeshFiles.Soup soup = levelObjects() == null ? null : levelObjects.localCollision(def);
                    float[] box = def.bb;
                    if (soup != null && soup.idx.length >= 3) {
                        float[] t = new float[soup.idx.length * 3];
                        float[] bb = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
                        for (int i = 0; i < soup.idx.length; i++) for (int k = 0; k < 3; k++) { float c = soup.v[3 * soup.idx[i] + k]; t[3 * i + k] = c; bb[k] = Math.min(bb[k], c); bb[3 + k] = Math.max(bb[3 + k], c); }
                        b = new Body(new float[0], 0); b.tris = t; b.box = bb; b.kind = "structure"; structureShapes++;
                    } else if (box != null) {
                        b = new Body(new float[0], 0); b.box = box.clone(); b.kind = "structure-box"; structureBoxes++;
                    }
                    if (b != null) { b.physics = physicsOf(xml, 1); b.name = n;
                        NativeServices.log("disc collision: structure shape " + n + " (type " + type + "): " + b.kind + (b.tris != null ? " " + b.tris.length / 9 + " triangles" : "")
                            + String.format(Locale.ROOT, " box [%.1f %.1f %.1f .. %.1f %.1f %.1f]", b.box[0], b.box[1], b.box[2], b.box[3], b.box[4], b.box[5])); }
                }
            } catch (Exception e) { NativeServices.log("disc collision: structure " + n + " unreadable: " + e); b = null; }
        }
        structures.put(n, b);
        return b;
    }
    private dfhost.terrain.LevelObjects levelObjects() {
        if (levelObjects != null || levelObjectsTried) return levelObjects;
        levelObjectsTried = true;
        try { levelObjects = new dfhost.terrain.LevelObjects(s.data.root, false); levelObjects.collCacheLimit = 8000000L; }
        catch (Exception e) { NativeServices.log("disc collision: no collision schemes for structures (" + e + "), bounding boxes only"); }
        return levelObjects;
    }
    /** Quaternion vector rotation; the conjugate maps a world ray to the body scheme. */
    static float[] rotate(float x, float y, float z, float w, float vx, float vy, float vz) {
        float tx = 2 * (y * vz - z * vy), ty = 2 * (z * vx - x * vz), tz = 2 * (x * vy - y * vx);
        return new float[] {vx + w * tx + y * tz - z * ty, vy + w * ty + z * tx - x * tz, vz + w * tz + x * ty - y * tx};
    }
    static float bodyRay(Body b, SensorService.Obj o, SFVector3 start, float[] d, float limit) {
        float[] p = rotate(-o.qx, -o.qy, -o.qz, o.qw, start.x - o.x, start.y - o.y, start.z - o.z);
        float[] v = rotate(-o.qx, -o.qy, -o.qz, o.qw, d[0], d[1], d[2]); float best = Float.NaN;
        if (b.box != null) return meshRay(b, p, v, limit);
        for (int i = 0; i < b.spheres.length; i += 4) {
            float x = p[0] - b.spheres[i], y = p[1] - b.spheres[i+1], z = p[2] - b.spheres[i+2], r = b.spheres[i+3];
            float c = x*x + y*y + z*z - r*r, dot = x*v[0] + y*v[1] + z*v[2], disc = dot*dot - c;
            if (disc < 0) continue; float t = c <= 0 ? 0 : -dot - (float)Math.sqrt(disc);
            if (t >= 0 && t <= limit && (Float.isNaN(best) || t < best)) best = t;
        } return best;
    }
    /** Object-local ray vs the structure's triangles (both faces, as sceneLineNode with front and back) or its box. */
    static float meshRay(Body b, float[] p, float[] v, float limit) {
        float t0 = 0, t1 = limit; float[] bb = b.box;
        for (int k = 0; k < 3; k++) {
            float lo = bb[k] - .05f, hi = bb[3 + k] + .05f;
            if (Math.abs(v[k]) < 1e-9f) { if (p[k] < lo || p[k] > hi) return Float.NaN; continue; }
            float a = (lo - p[k]) / v[k], c = (hi - p[k]) / v[k]; if (a > c) { float x = a; a = c; c = x; }
            t0 = Math.max(t0, a); t1 = Math.min(t1, c); if (t0 > t1) return Float.NaN;
        }
        if (b.tris == null) return t0;   // bounding box only
        float best = Float.NaN; float[] t = b.tris;
        for (int i = 0; i < t.length; i += 9) {
            float e1x = t[i+3]-t[i], e1y = t[i+4]-t[i+1], e1z = t[i+5]-t[i+2], e2x = t[i+6]-t[i], e2y = t[i+7]-t[i+1], e2z = t[i+8]-t[i+2];
            float px = v[1]*e2z - v[2]*e2y, py = v[2]*e2x - v[0]*e2z, pz = v[0]*e2y - v[1]*e2x, det = e1x*px + e1y*py + e1z*pz;
            if (Math.abs(det) < 1e-8f) continue; float inv = 1 / det;
            float sx = p[0]-t[i], sy = p[1]-t[i+1], sz = p[2]-t[i+2], u = (sx*px + sy*py + sz*pz) * inv; if (u < 0 || u > 1) continue;
            float kx = sy*e1z - sz*e1y, ky = sz*e1x - sx*e1z, kz = sx*e1y - sy*e1x, w = (v[0]*kx + v[1]*ky + v[2]*kz) * inv; if (w < 0 || u + w > 1) continue;
            float d = (e2x*kx + e2y*ky + e2z*kz) * inv; if (d < 0 || d > limit) continue;
            if (Float.isNaN(best) || d < best) best = d;
        } return best;
    }
    static float[] fan(SFVector3 direction, SFVector3 normal, float angle) {
        float n = (float)Math.sqrt(normal.x*normal.x + normal.y*normal.y + normal.z*normal.z);
        float v = (float)Math.sqrt(direction.x*direction.x + direction.y*direction.y + direction.z*direction.z);
        if (!(n > 1e-8f) || !(v > 1e-8f)) return null;
        float sin = (float)Math.sin(angle*.5f) / n;
        return rotate(normal.x*sin, normal.y*sin, normal.z*sin, (float)Math.cos(angle*.5f), direction.x/v, direction.y/v, direction.z/v);
    }
    /** 012efac0: the bearing of point (px,py,pz) seen from the target, in the target's frame with y dropped, against the target's
     *  forward (0,0,-1): angle <= front -> 0 FRONT, angle >= back -> 1 BACK, otherwise -1 (the line / sphere side band). */
    static int location(float qx, float qy, float qz, float qw, float ox, float oy, float oz, float px, float py, float pz, float front, float back) {
        float[] l = rotate(-qx, -qy, -qz, qw, px - ox, py - oy, pz - oz);
        float n = (float) Math.sqrt(l[0] * l[0] + l[2] * l[2]); if (!(n > 1e-4f)) return -1;
        float a = (float) Math.acos(Math.max(-1f, Math.min(1f, -l[2] / n)));
        return a <= front ? 0 : a >= back ? 1 : -1;
    }
    /** 012efbe0 (missiles): angle between the shot and the target's forward (0,0,-1) in its frame >= 1.3708 -> 0 FRONT, else 1 BACK. */
    static int missileLocation(float qx, float qy, float qz, float qw, float dx, float dy, float dz) {
        float[] l = rotate(-qx, -qy, -qz, qw, dx, dy, dz);
        float n = (float) Math.sqrt(l[0] * l[0] + l[2] * l[2]); if (!(n > 1e-4f)) return -1;
        float a = (float) Math.acos(Math.max(-1f, Math.min(1f, -l[2] / n)));
        return a >= LINE_FRONT ? 0 : a <= LINE_BACK ? 1 : -1;
    }
    /** Does this node get a hit location (character / mount / biped / quadruped body)? */
    boolean located(SensorService.Obj o) { Body b = body(o); return b != null && b.box == null && (b.physics & LOCATED) != 0; }
    /** Line (2818) / sphere (2819) answers: 012efac0 with the 1.3708 / 1.7708 band, point = the hit point / the sphere centre. */
    int lineLocation(SensorService.Obj o, float px, float py, float pz) {
        if (!located(o)) return -1;
        return location(o.qx, o.qy, o.qz, o.qw, o.x, o.y, o.z, px, py, pz, LINE_FRONT, LINE_BACK);
    }
    String report() { return "disc collision: bodies " + (bodies == null ? "not loaded" : bodies.size()) + ", fallback body types " + fallbacks.size() + " " + fallbacks.keySet()
        + ", structure shapes " + structureShapes + " (+" + structureBoxes + " boxes), hits on structures " + structureHits + ", on fallback bodies " + fallbackHits
        + ", collision scheme swaps " + postureSwaps + " (default / unknown " + postureCleared + ", swapped now " + postures.size() + ")"; }
    // ------------------------------------------------------------------ [archery faithful 2026-10-29] swapped collision schemes
    static long objKey(SFGUID g) { return ((long) g.getObjectSpaceGUID() << 32) ^ (g.getObjectGUID() & 0xffffffffL); }
    /** The body a missile is tested against: the scheme the game swapped this object to (crouch, downed), else body(o). */
    synchronized Body missileBody(SensorService.Obj o) {
        Body p = postures.isEmpty() || o.engine == null ? null : postures.get(objKey(o.engine));
        return p != null ? p : body(o);
    }
    // ------------------------------------------------------------------ [walk bodies 2026-10-30] movement scheme + swim depth
    /** What a creature's animation definition (xml/animations/&lt;model&gt;) says about movement: the DynamicScheme body (the
     *  scheme the native walk step sweeps, FUN_012cbda0: a "character" mover always uses node+0x34 Dynamic, against walls and
     *  against other bodies' Dynamic) and WaterTransition/Surface (the depth at which the native water query 012e67c0 reports
     *  state 2 = swimming). */
    static final class Movement { Body dynamic; float swimDepth = Float.NaN; String model; }
    private final Map<String, Movement> movements = new HashMap<String, Movement>();
    private static final java.util.regex.Pattern DYN_SCHEME = java.util.regex.Pattern.compile(
            "<DynamicScheme>\\s*<Type\\s+Value=\"([^\"]*)\"\\s*/>\\s*<FileName\\s+Value=\"([^\"]+)\"", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern SWIM_SURFACE = java.util.regex.Pattern.compile(
            "<WaterTransition>.*?<Surface\\s+Value=\"([-0-9.eE+]+)\"", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
    int dynamicBodies, dynamicMissing;

    /** The movement facts of the object's model (its assemble XML, else its resource tree mesh); never null. */
    synchronized Movement movement(SensorService.Obj o) {
        load();
        String m = o.model != null && bodies.containsKey(key(o.model)) ? o.model : treeModel(o);
        String k = key(m);
        Movement mv = movements.get(k);
        if (mv != null) return mv;
        mv = new Movement(); mv.model = k;
        if (k.length() > 0) {
            try {
                File f = new File(s.data.root, "xml/animations/" + k);
                if (!f.isFile()) { File g = s.data.find("xml/animations/" + k); if (g != null) f = g; }
                if (f.isFile()) {
                    String xml = new String(read(f, 8388608), "UTF-8");
                    java.util.regex.Matcher d = DYN_SCHEME.matcher(xml);
                    Body own = bodies.get(k);
                    if (d.find() && own != null && own.box == null) {
                        Body sb = scheme(d.group(2));
                        if (sb != null) {
                            Body b = new Body(sb.spheres, sb.radius); b.physics = own.physics; b.kind = "dynamic"; b.name = k;
                            mv.dynamic = b; dynamicBodies++;
                        } else dynamicMissing++;
                    }
                    java.util.regex.Matcher w = SWIM_SURFACE.matcher(xml);
                    if (w.find()) { float v = Float.parseFloat(w.group(1)); if (finite(v) && v > 0f && v < 20f) mv.swimDepth = v; }
                }
            } catch (Exception e) { NativeServices.log("disc collision: movement facts of " + k + " unreadable: " + e); }
        }
        movements.put(k, mv);
        return mv;
    }

    /** The body a WALKER sweeps and is swept against: a swapped posture scheme (crouch / downed) when the game swapped one, else
     *  the model's DynamicScheme, else the hit body (missileBody). Structures and fallback capsules stay as they are. */
    synchronized Body moveBody(SensorService.Obj o) {
        Body p = postures.isEmpty() || o.engine == null ? null : postures.get(objKey(o.engine));
        if (p != null) return p;
        Body b = body(o);
        if (b == null || b.box != null || !"scheme".equals(b.kind)) return b;
        Movement mv = movement(o);
        return mv.dynamic != null ? mv.dynamic : b;
    }

    /** 3353 hal: the game swapped engine object `engine` to the static scheme `scheme` (a collision/partial file). A sphere scheme
     *  different from the object's own body is remembered for missiles; the default scheme or one we cannot read clears it. */
    synchronized void posture(SFGUID engine, String scheme, SensorService.Obj o) {
        if (engine == null) return;
        long k = objKey(engine);
        Body sb = scheme == null ? null : scheme(scheme);
        Body own = o == null ? null : body(o);
        if (sb == null || (own != null && own.box == null && java.util.Arrays.equals(own.spheres, sb.spheres))) { postures.remove(k); postureCleared++; return; }
        int ph = own != null && own.box == null ? own.physics : 1 << 6;   // the body's own type (character / biped ...), else character
        String ck = sb.name + "|" + ph; Body pb = schemes.get(ck);
        if (pb == null) { pb = new Body(sb.spheres, sb.radius); pb.physics = ph; pb.kind = "posture"; pb.name = sb.name; schemes.put(ck, pb); }
        postures.put(k, pb); postureSwaps++;
    }
    /** A sphere / sphere collection scheme file (collision/partial/<name>, the layouts of compile_actor_collision.py), or null. */
    private Body scheme(String name) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        if (n.length() == 0 || n.contains("/") || n.contains("\\") || n.contains(":") || n.startsWith(".")) return null;
        if (schemes.containsKey(n)) return schemes.get(n);
        Body b = null;
        try {
            File f = new File(s.data.root, "collision/partial/" + n);
            if (!f.isFile()) { File g = s.data.find("collision/partial/" + n); if (g != null) f = g; }
            if (f.isFile()) {
                ByteBuffer bb = ByteBuffer.wrap(read(f, 1 << 20)).order(ByteOrder.LITTLE_ENDIAN);
                int c0 = bb.get() & 0xff, kind = bb.get() & 0xff, c2 = bb.get() & 0xff, count = -1;
                if (c0 == 0xc5 && c2 == 0 && kind == 2 && bb.remaining() == 16) count = 1;
                else if (c0 == 0xc5 && c2 == 0 && kind == 0x0b && bb.remaining() >= 4) { count = bb.getInt(); if (count < 1 || count > 4096 || bb.remaining() != 16 * count) count = -1; }
                if (count > 0) {
                    float[] v = new float[count * 4]; float reach = 0;
                    for (int j = 0; j < v.length; j++) { v[j] = bb.getFloat(); if (!finite(v[j]) || (j % 4 == 3 && v[j] < 0)) throw new java.io.IOException("scheme sphere"); }
                    for (int j = 0; j < v.length; j += 4) reach = Math.max(reach, (float) Math.sqrt(v[j]*v[j] + v[j+1]*v[j+1] + v[j+2]*v[j+2]) + v[j+3]);
                    b = new Body(v, reach); b.kind = "posture"; b.name = n; b.physics = 1 << 6;
                    float top = -Float.MAX_VALUE; for (int j = 0; j < v.length; j += 4) top = Math.max(top, v[j+1] + v[j+3]);
                    NativeServices.log(String.format(Locale.ROOT, "disc collision: scheme %s: %d sphere(s), top %.2f m", n, count, top));
                }
            }
        } catch (Exception e) { NativeServices.log("disc collision: scheme " + n + " unreadable: " + e); b = null; }
        schemes.put(n, b);
        return b;
    }
    List<Hit> cast(Object request) {
        List<Hit> hits = new ArrayList<Hit>(); Object c = Refl.getOr(request, "lpx", null), d = Refl.getOr(request, "lpy", null), a = Refl.getOr(request, "dvV", null);
        float reach = Refl.getFloat(request, "dpc"), angle = Refl.getFloat(request, "liF"); int rays = Refl.getInt(request, "lpz"), mask = Refl.getInt(request, "glW");
        if (!(c instanceof SFVector3) || !(d instanceof SFVector3) || !(a instanceof SFVector3) || !finite(reach) || reach <= 0 || reach > 65536 || !finite(angle) || rays < 2 || rays > 4096) return hits;
        SFVector3 origin = (SFVector3)c, direction = (SFVector3)d, axis = (SFVector3)a;
        if (!finite(origin.x) || !finite(origin.y) || !finite(origin.z) || !finite(direction.x) || !finite(direction.y) || !finite(direction.z) || !finite(axis.x) || !finite(axis.y) || !finite(axis.z)) return hits;
        SFGUID[] ignore = (SFGUID[]) Refl.getOr(request, "eiK", null); SFGUID requester = (SFGUID) Refl.getOr(request, "ada", null);
        List<SensorService.Obj> candidates = s.sensors.objectsWithin(origin.x, origin.y, origin.z, reach + 64f);
        float half = Math.max(0, Math.min((float)Math.PI, angle*.5f)); Set<Long> seen = new HashSet<Long>();
        for (int i = 0; i < rays; i++) {
            float[] ray = fan(direction, axis, (i / (float)(rays - 1) - .5f) * 2 * half); if (ray == null) return hits;
            float limit = reach;
            if (Ground.STATIC && (mask & 1) == 0) {
                boolean[] incomplete = {false}; dfhost.terrain.StaticWorld.Hit wall = Ground.staticRay(origin.x, origin.y, origin.z, ray[0], ray[1], ray[2], reach, incomplete);
                // No damage through a level that is not resident yet; an empty successful reply releases the Java harvester.
                if (incomplete[0]) continue; if (wall != null) limit = Math.min(limit, wall.t);
            }
            if ((mask & 1) == 0) { float terrain = Ground.terrainRay(origin.x, origin.y, origin.z, ray[0], ray[1], ray[2], -1e-6f, limit, false, null); if (!Float.isNaN(terrain)) limit = terrain; }
            SensorService.Obj best = null; Body bestBody = null;
            for (SensorService.Obj o : candidates) {
                if (LosService.ignored(ignore, o)) continue;
                if (requester != null && o.owner != null && requester.getObjectSpaceGUID() == o.owner.getObjectSpaceGUID() && requester.getNodeID() == o.owner.getNodeID()) continue;
                Body b = body(o); if (b == null || (b.physics & mask) != 0) continue;
                float t = bodyRay(b, o, origin, ray, limit);
                if (!Float.isNaN(t) && (t < limit || (t == limit && best == null))) { limit = t; best = o; bestBody = b; }
            }
            if (best != null && seen.add(best.engine.getGUID())) {
                Hit h = new Hit(); h.engine = best.engine; h.owner = best.owner == null ? best.engine : best.owner; h.position = best.pos(); h.type = best.type; h.distance = limit; h.kind = bestBody.kind;
                // 012efac0 (0132f480 passes 2.0944 twice): attacker bearing within 120 degrees of the target's forward = FRONT, else BACK
                if (bestBody.box == null && (bestBody.physics & LOCATED) != 0)
                    h.location = location(best.qx, best.qy, best.qz, best.qw, best.x, best.y, best.z, origin.x, origin.y, origin.z, DISC_FRONT, DISC_FRONT);
                if (bestBody.box != null) structureHits++; else if ("fallback".equals(bestBody.kind)) fallbackHits++;
                hits.add(h);
            }
        } return hits;
    }
}
