package dfhost.services;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * [monstercollision 2026-10-29, notes/parity_monstercollision.md] TEST ONLY (offline, never on a game host): what the old
 * wall rays (Ground.walkStep, 0.4 m, rays at 0.5 / 1.4 m) and the body sweep (dfhost.terrain.BodySweep with the creature's
 * authored body from actor_collision.bin) let a creature do at a spot of the static world.
 * <pre>
 *   java -Ddfhost.dataRoot=... -Ddfhost.nodeId=400 -cp ... dfhost.services.WalkCollisionTest &lt;actor_collision.bin&gt; MODE ...
 *     walk x,y,z dirDeg len model[,model...]   walk len m from x,y,z (feet) in 0.1 m steps, no slide: where each walker stops and why
 *     fan x,y,z len model[,model...]           the same in 16 directions (a summary line per model)
 *     map x,y,z half cell model                top-down map: '#' = the body would overlap static geometry centred there, '.' free
 *     self                                     synthetic checks of BodySweep (post, wall, lintel, slide, overlap rules)
 * </pre>
 */
public final class WalkCollisionTest {
    static final Map<String, DiscService.Body> bodies = new LinkedHashMap<String, DiscService.Body>();
    static int pass, fail;
    static final boolean ARRIVE_BODY = "body".equals(System.getProperty("wct.arrive"));

    static void loadBodies(String file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        byte[] raw = new byte[(int) new File(file).length()];
        int off = 0; while (off < raw.length) { int n = in.read(raw, off, raw.length - off); if (n < 0) break; off += n; } in.close();
        ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        b.getInt(); b.getInt(); int count = b.getInt();
        for (int i = 0; i < count; i++) {
            byte[] nm = new byte[b.getInt()]; b.get(nm);
            String model = DiscService.key(new String(nm, "UTF-8"));
            b.getFloat(); b.getFloat(); b.getFloat(); float radius = b.getFloat(); b.getInt(); int n = b.getInt();
            float[] sp = new float[4 * n]; for (int j = 0; j < sp.length; j++) sp[j] = b.getFloat();
            DiscService.Body body = new DiscService.Body(sp, radius); body.name = model; body.physics = 1 << 6;
            bodies.put(model, body);
        }
    }

    static WalkBodies.Shape shape(String model) {
        if (model.startsWith("cyl:")) {   // cyl:radius:height = a plain cylinder (probes)
            String[] q = model.split(":");
            return new WalkBodies.Shape(new float[] { 0f, 0f, Float.parseFloat(q[1]), 0f, Float.parseFloat(q[2]) }, 1, model, 1 << 6);
        }
        String k = model.endsWith(".xml") ? model : model + ".xml";
        DiscService.Body b = bodies.get(k);
        if (b == null) throw new IllegalArgumentException("no body " + k);
        return WalkBodies.build(b);
    }

    /** yaw = heading of the walker (rad, 0 = facing -z): cylinders turned to world offsets */
    static int cyl(WalkBodies.Shape sh, double yaw, float[] out) {
        float cs = (float) Math.cos(yaw), sn = (float) Math.sin(yaw);
        for (int i = 0; i < sh.n; i++) {
            float lx = sh.cyl[5 * i], lz = sh.cyl[5 * i + 1];
            out[5 * i] = cs * lx + sn * lz; out[5 * i + 1] = -sn * lx + cs * lz;
            out[5 * i + 2] = sh.cyl[5 * i + 2]; out[5 * i + 3] = sh.cyl[5 * i + 3]; out[5 * i + 4] = sh.cyl[5 * i + 4];
        }
        return sh.n;
    }

    static float ground(float x, float z, float y) { float g = Ground.walkGround(x, z, y); return Float.isNaN(g) ? y : g; }

    /** walk straight (no slide) in direction (ux, uz); returns {distance old rays, distance body sweep} and fills why */
    static float[] walk(dfhost.terrain.BodySweep bs, WalkBodies.Shape sh, float x0, float y0, float z0, float ux, float uz, float len, String[] why) {
        float[] res = new float[2];
        // old rays
        float x = x0, y = y0, z = z0, d = 0f; why[0] = "free";
        while (d < len - 1e-4f) {
            float st = Math.min(0.1f, len - d);
            float[] f = Ground.walkStep(x, y, z, x + ux * st, z + uz * st);
            if (f == null || Math.abs(f[0] - (x + ux * st)) + Math.abs(f[1] - (z + uz * st)) > 1e-3f) { why[0] = "wall(" + (f == null ? "stop" : "slide") + ")"; break; }
            x = f[0]; z = f[1]; y = ground(x, z, y); d += st;
        }
        res[0] = d;
        // body sweep, facing the walk direction (forward = -z: yaw so that local -z maps to (ux, uz))
        double yaw = Math.atan2(-ux, -uz);
        float[] c = new float[5 * 16];
        int n = cyl(sh, yaw, c);
        x = x0; y = y0; z = z0; d = 0f; why[1] = "free";
        while (d < len - 1e-4f) {
            float st = Math.min(0.1f, len - d);
            if (bs.sweep(c, n, x, y, z, ux * st, uz * st, Ground.STEP_UP, Ground.WALL_NY)) {
                d += Math.max(0f, bs.toi * st - WalkBodies.SKIN);
                why[1] = String.format(Locale.ROOT, "%s n=%.2f,%.2f", bs.hitObject, bs.nx, bs.nz);
                break;
            }
            x += ux * st; z += uz * st; y = ground(x, z, y); d += st;
        }
        res[1] = d;
        return res;
    }

    public static void main(String[] a) throws Exception {
        loadBodies(a[0]);
        String mode = a[1];
        if (mode.equals("self")) { self(); return; }
        dfhost.terrain.StaticWorld w = Ground.world();
        if (mode.equals("routes")) { routes(w, new dfhost.terrain.BodySweep(w), a); return; }
        float[] p = vec(a[2]);
        for (int t = 0; w != null && !w.prefetchReady(p[0], p[1], p[2], 80f) && t < 600; t++) Thread.sleep(50);
        dfhost.terrain.BodySweep bs = new dfhost.terrain.BodySweep(w);
        if (mode.equals("walk")) {
            double dir = Math.toRadians(Float.parseFloat(a[3]));
            float len = Float.parseFloat(a[4]);
            float ux = (float) Math.sin(dir), uz = (float) Math.cos(dir);
            for (String m : a[5].split(",")) {
                WalkBodies.Shape sh = shape(m);
                String[] why = new String[2];
                float[] r = walk(bs, sh, p[0], p[1], p[2], ux, uz, len, why);
                System.out.println(String.format(Locale.ROOT, "WALK %s (r %.2f, top %.2f) from %.2f,%.2f,%.2f dir %.0f deg %.1f m: old rays %.2f m [%s] | body %.2f m [%s]",
                        m, sh.radius(), sh.top, p[0], p[1], p[2], Math.toDegrees(dir), len, r[0], why[0], r[1], why[1]));
            }
        } else if (mode.equals("bench")) {   // bench x,y,z radius N model: N random 0.2 m steps within radius: old rays vs body sweep, us/step
            float rad = Float.parseFloat(a[3]); int n = Integer.parseInt(a[4]);
            WalkBodies.Shape sh = shape(a[5]);
            java.util.Random rnd = new java.util.Random(5);
            float[] xs = new float[n], zs = new float[n], ys = new float[n], ds = new float[2 * n];
            for (int i = 0; i < n; i++) {
                xs[i] = p[0] + (rnd.nextFloat() * 2 - 1) * rad; zs[i] = p[2] + (rnd.nextFloat() * 2 - 1) * rad;
                ys[i] = ground(xs[i], zs[i], p[1] + 5f);
                double ang = rnd.nextDouble() * Math.PI * 2; ds[2 * i] = (float) Math.sin(ang) * 0.2f; ds[2 * i + 1] = (float) Math.cos(ang) * 0.2f;
            }
            float[] c = new float[80];
            int nc = cyl(sh, 0, c);
            for (int rep = 0; rep < 2; rep++) {   // second pass = warm
                long t0 = System.nanoTime(); int hitsOld = 0;
                for (int i = 0; i < n; i++) { float[] f = Ground.walkStep(xs[i], ys[i], zs[i], xs[i] + ds[2 * i], zs[i] + ds[2 * i + 1]); if (f == null || f[0] != xs[i] + ds[2 * i]) hitsOld++; }
                long t1 = System.nanoTime(); int hitsNew = 0;
                for (int i = 0; i < n; i++) if (bs.sweep(c, nc, xs[i], ys[i], zs[i], ds[2 * i], ds[2 * i + 1], Ground.STEP_UP, Ground.WALL_NY)) hitsNew++;
                long t2 = System.nanoTime();
                if (rep == 1) System.out.println(String.format(Locale.ROOT, "BENCH %s r %.2f, %d steps around %s (%.0f m): old rays %.2f us/step (%d blocked) | body sweep %.2f us/step (%d contacts)",
                        a[5], sh.radius(), n, a[2], rad, (t1 - t0) / 1e3 / n, hitsOld, (t2 - t1) / 1e3 / n, hitsNew));
            }
        } else if (mode.equals("heights")) {   // heights x,y,z dirDeg len radius: how far cylinders of rising height get (overhangs)
            double dir = Math.toRadians(Float.parseFloat(a[3]));
            float len = Float.parseFloat(a[4]);
            StringBuilder sb = new StringBuilder();
            for (float h = 1.0f; h <= 3.51f; h += 0.25f) {
                WalkBodies.Shape sh = shape("cyl:" + a[5] + ":" + h);
                String[] why = new String[2];
                float[] r = walk(bs, sh, p[0], p[1], p[2], (float) Math.sin(dir), (float) Math.cos(dir), len, why);
                sb.append(String.format(Locale.ROOT, " h%.2f:%.2f", h, r[1]));
                if (h < 1.01f) sb.insert(0, String.format(Locale.ROOT, "old rays %.2f |", r[0]));
            }
            System.out.println("HEIGHTS r " + a[5] + " from " + a[2] + " dir " + a[3] + ": " + sb);
        } else if (mode.equals("fan")) {
            float len = Float.parseFloat(a[3]);
            for (String m : a[4].split(",")) {
                WalkBodies.Shape sh = shape(m);
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < 16; k++) {
                    double dir = k * Math.PI / 8;
                    String[] why = new String[2];
                    float[] r = walk(bs, sh, p[0], p[1], p[2], (float) Math.sin(dir), (float) Math.cos(dir), len, why);
                    sb.append(String.format(Locale.ROOT, " %d:%.1f/%.1f", k * 22, r[0], r[1]));
                }
                System.out.println("FAN " + m + " old/body m:" + sb);
            }
        } else if (mode.equals("map")) {
            float half = Float.parseFloat(a[3]), cell = Float.parseFloat(a[4]);
            WalkBodies.Shape sh = shape(a[5]);
            float[] c = new float[5 * 16];
            int n = cyl(sh, 0, c);
            for (float z = p[2] - half; z <= p[2] + half + 1e-3f; z += cell) {
                StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%9.1f ", z));
                for (float x = p[0] - half; x <= p[0] + half + 1e-3f; x += cell) {
                    boolean blocked = false;
                    for (int k = 0; k < 4 && !blocked; k++) {   // overlap: a tiny step in 4 directions meets a face at t = 0
                        float ux = k == 0 ? 1 : k == 1 ? -1 : 0, uz = k == 2 ? 1 : k == 3 ? -1 : 0;
                        if (bs.sweep(c, n, x, p[1], z, ux * 0.01f, uz * 0.01f, Ground.STEP_UP, Ground.WALL_NY) && bs.toi <= 0.5f) blocked = true;
                    }
                    sb.append(blocked ? '#' : '.');
                }
                System.out.println(sb);
            }
            System.out.println(String.format(Locale.ROOT, "map %s r=%.2f centre %.1f,%.1f,%.1f cell %.2f, x left to right from %.1f", a[5], sh.radius(), p[0], p[1], p[2], cell, p[0] - half));
        }
        System.out.println(bs.report());
    }

    /**
     * routes &lt;meshNames|all&gt; &lt;pathsPerMesh&gt; &lt;models&gt; [seed]: navmesh paths (NavMesh.path from the spawnpoint and between random
     * spawn points, as the AI asks) followed by a steering walker (heads for the next waypoint, takes it within 0.6 m; 0.2 m steps)
     * with the old rays and with the body sweep (+ slide, as WalkBodies.step). A route fails when the walker makes no progress
     * toward its waypoint for 3 s. Per model: completed / failed, and where (object) it stuck.
     */
    static void routes(dfhost.terrain.StaticWorld w, dfhost.terrain.BodySweep bs, String[] a) throws Exception {
        File dir = new File(NativeServices.DATA_ROOT, "pathgraphs");
        java.util.List<File> files = new java.util.ArrayList<File>();
        if (a[2].equals("all")) { File[] fs = dir.listFiles(); java.util.Arrays.sort(fs); for (File f : fs) if (f.getName().startsWith("nm_") && !f.getName().endsWith("_hmp")) files.add(f); }
        else if (a[2].startsWith("type:")) {   // type:BIG,HUGE:N = the first N spawnpoints of each navmesh type (shipped mesh, else generated)
            String[] q = a[2].split(":");
            int max = Integer.parseInt(q[2]);
            File[] xs = new File(NativeServices.DATA_ROOT, "xml-files/object/spawnpoint").listFiles();
            java.util.Arrays.sort(xs);
            for (String ty : q[1].split(",")) {
                int c = 0;
                for (File x : xs) {
                    if (c >= max || !x.getName().endsWith(".xml") || !ty.equals(navType(x))) continue;
                    String nm = "nm_" + x.getName().substring(0, x.getName().length() - 4);
                    File f = new File(dir, nm); if (!f.isFile()) f = new File(new File(NativeServices.DATA_ROOT, "pathgraphs_generated"), nm);
                    if (f.isFile()) { files.add(f); c++; }
                }
            }
        }
        else for (String n : a[2].split(",")) { File f = new File(dir, n); if (!f.isFile()) f = new File(new File(NativeServices.DATA_ROOT, "pathgraphs_generated"), n); files.add(f); }
        int per = Integer.parseInt(a[3]);
        String[] models = a[4].split(",");
        java.util.Random rnd = new java.util.Random(a.length > 5 ? Long.parseLong(a[5]) : 11);
        java.util.Map<String, float[]> sps = NavMesh.spawnpoints(new File(NativeServices.DATA_ROOT, "xml-files/zones/dynamic_objects_spawnpoints.xml"));
        int[] okOld = new int[models.length], okBody = new int[models.length], tried = new int[models.length], bothFail = new int[models.length];
        java.util.Map<String, Integer> stuckAt = new java.util.TreeMap<String, Integer>();
        for (File f : files) {
            NavMesh m;
            try { m = NavMesh.load(f); } catch (Exception e) { System.out.println("skip " + f.getName() + ": " + e); continue; }
            String spName = f.getName().substring(3);
            float[] sp = sps.get(spName.toLowerCase(Locale.ROOT));
            String type = navType(new File(NativeServices.DATA_ROOT, "xml-files/object/spawnpoint/" + spName + ".xml"));
            if (sp == null) continue;
            for (int t = 0; w != null && !w.prefetchReady(sp[0], sp[1], sp[2], 200f) && t < 1200; t++) Thread.sleep(50);
            float[][] pts = m.randomPoints(sp[0], sp[1], sp[2], 100f, 40, rnd);
            if (pts.length < 2) continue;
            int mOld = 0, mBody = 0, mN = 0;
            StringBuilder fails = new StringBuilder();
            for (int i = 0; i < per; i++) {
                float[] from = i % 2 == 0 ? sp : pts[rnd.nextInt(pts.length)], to = pts[rnd.nextInt(pts.length)];
                NavMesh.PathResult r = m.path(from, to, false, rnd);
                if (r.points() < 2) continue;
                float y0 = Ground.walkGround(r.xz[0], r.xz[1], from[1] + 1f);
                if (Float.isNaN(y0)) continue;
                for (int k = 0; k < models.length; k++) {
                    WalkBodies.Shape sh = shape(models[k]);
                    tried[k]++; mN++;
                    String[] why = new String[1];
                    boolean o = follow(null, sh, r.xz, y0, why);
                    if (!o && k == 0 && fails.length() < 900) fails.append("\n      ").append(models[k]).append(" OLD stuck ").append(why[0]);
                    boolean b = follow(bs, sh, r.xz, y0, why);
                    if (o) okOld[k]++;
                    if (b) okBody[k]++;
                    if (!o && !b) bothFail[k]++;
                    if (o) mOld++;
                    if (b) mBody++;
                    if (o && !b) {
                        String key = models[k] + " @ " + why[0].replaceAll(" at .*", "");
                        Integer c = stuckAt.get(key); stuckAt.put(key, c == null ? 1 : c + 1);
                        if (fails.length() < 900) fails.append("\n      ").append(models[k]).append(" body stuck ").append(why[0]);
                    }
                }
            }
            System.out.println(String.format(Locale.ROOT, "MESH %-34s %-16s routes x bodies %d: old ok %d, body ok %d%s", spName, type, mN, mOld, mBody, fails));
        }
        for (int k = 0; k < models.length; k++)
            System.out.println(String.format(Locale.ROOT, "ROUTES %-12s tried %d: old rays completed %d (%.1f %%), body sweep completed %d (%.1f %%), both failed %d", models[k], tried[k],
                    okOld[k], 100.0 * okOld[k] / Math.max(1, tried[k]), okBody[k], 100.0 * okBody[k] / Math.max(1, tried[k]), bothFail[k]));
        for (java.util.Map.Entry<String, Integer> e : stuckAt.entrySet()) System.out.println("STUCK (body only) " + e.getValue() + " x " + e.getKey());
        System.out.println(bs.report());
    }

    static String navType(File f) {
        try {
            byte[] buf = new byte[(int) f.length()]; java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f)); try { in.readFully(buf); } finally { in.close(); } String x = new String(buf, "ISO-8859-1");
            java.util.regex.Matcher mm = java.util.regex.Pattern.compile("SpawnPointNavMeshType>\\s*<[^>]*?Value=\"([^\"]+)\"").matcher(x);
            return mm.find() ? mm.group(1) : "?";
        } catch (Exception e) { return "?"; }
    }

    /** Steering walker along xz waypoints; bs null = the old rays (Ground.walkStep). */
    static boolean follow(dfhost.terrain.BodySweep bs, WalkBodies.Shape sh, float[] xz, float y0, String[] why) {
        float x = xz[0], z = xz[1], y = y0;
        int wp = 1, n = xz.length / 2, noProgress = 0;
        float best = Float.MAX_VALUE;
        float[] c = new float[80];
        why[0] = "-";
        for (int step = 0; step < 20000; step++) {
            float tx = xz[2 * wp], tz = xz[2 * wp + 1], dx = tx - x, dz = tz - z, d = (float) Math.sqrt(dx * dx + dz * dz);
            // -Dwct.arrive=body: a waypoint counts as reached within 0.6 m + the body's radius (a corner waypoint 0.05 m from a wall is
            // out of a big body's reach); default 0.6 m for every body
            if (d < 0.6f + (ARRIVE_BODY && bs != null ? sh.radius() : ARRIVE_BODY ? 0.4f : 0f)) { wp++; best = Float.MAX_VALUE; noProgress = 0; if (wp >= n) { why[0] = "done"; return true; } continue; }
            float st = Math.min(0.2f, d), ux = dx / d, uz = dz / d;
            float nx2, nz2;
            if (bs == null) {
                float[] f = Ground.walkStep(x, y, z, x + ux * st, z + uz * st);
                if (f == null) { nx2 = x; nz2 = z; } else { nx2 = f[0]; nz2 = f[1]; }
            } else {
                int nc = cyl(sh, Math.atan2(-ux, -uz), c);
                float px = x, pz = z, mx = ux * st, mz = uz * st;
                for (int pass = 0; pass < WalkBodies.PASSES; pass++) {
                    float len = (float) Math.sqrt(mx * mx + mz * mz);
                    if (len < 1e-5f) break;
                    if (!bs.sweep(c, nc, px, y, pz, mx, mz, Ground.STEP_UP, Ground.WALL_NY)) { px += mx; pz += mz; break; }
                    why[0] = bs.hitObject;
                    float adv = Math.max(0f, bs.toi * len - WalkBodies.SKIN);
                    px += mx / len * adv; pz += mz / len * adv;
                    float rx = mx * (1f - bs.toi), rz = mz * (1f - bs.toi), dot = rx * bs.nx + rz * bs.nz;
                    if (dot < 0f) { rx -= dot * bs.nx; rz -= dot * bs.nz; }
                    mx = rx; mz = rz;
                }
                nx2 = px; nz2 = pz;
            }
            float g = Ground.walkGround(nx2, nz2, y);
            if (!Float.isNaN(g)) { x = nx2; z = nz2; y = g; } else if (bs == null) why[0] = "noground";
            float nd = (float) Math.hypot(tx - x, tz - z);
            if (nd < best - 0.02f) { best = nd; noProgress = 0; } else if (++noProgress > 75) {
                why[0] = String.format(Locale.ROOT, "%s at %.1f,%.1f,%.1f wp %d/%d next %.1f,%.1f", bs == null ? "rays/" + why[0] : why[0], x, y, z, wp, n, tx, tz);
                return false;
            }
        }
        why[0] = "timeout";
        return false;
    }

    static float[] vec(String s) { String[] q = s.split(","); return new float[] { Float.parseFloat(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]) }; }

    static void check(boolean ok, String what) { if (ok) pass++; else fail++; System.out.println((ok ? "PASS " : "FAIL ") + what); }

    /** Synthetic BodySweep checks on hand-built tiles (no data needed beyond the bodies file). */
    static void self() throws Exception {
        // geometry: a wall plane x = 2 (z -5..5, y 0..4); a post at (0, 6) 0.2 m wide; a lintel (underside) at y 1.8 over x -1..1, z 10..11
        java.util.List<Float> v = new java.util.ArrayList<Float>();
        quad(v, 2, 0, -5, 2, 0, 5, 2, 4, 5, 2, 4, -5);
        box(v, -0.1f, 0, 5.9f, 0.1f, 3, 6.1f);
        quad(v, -1, 1.8f, 10, 1, 1.8f, 10, 1, 1.8f, 11, -1, 1.8f, 11);   // facing down? winding decides: both tested below
        quad(v, -1, 1.8f, 11, 1, 1.8f, 11, 1, 1.8f, 10, -1, 1.8f, 10);
        float[] tris = new float[v.size()]; for (int i = 0; i < tris.length; i++) tris[i] = v.get(i);
        dfhost.terrain.BodySweep bs = dfhost.terrain.BodySweep.forTiles(dfhost.terrain.StaticWorld.tileOf("synthetic", tris, "test"));
        WalkBodies.Shape human = shape("alfar_m"), troll = shape("troll"), gorra = shape("gorra_dar"), bear = shape("bear_brown");
        float[] c = new float[80];
        int n = cyl(human, 0, c);
        check(bs.sweep(c, n, 0, 0, 0, 2f, 0, 0.6f, 0.7f) && Math.abs(bs.toi * 2f - (2f - 0.45f)) < 0.01f && bs.nx < -0.99f, String.format(Locale.ROOT, "human walking at a wall stops 0.45 m before it (toi %.3f, n %.2f,%.2f)", bs.toi, bs.nx, bs.nz));
        check(!bs.sweep(c, n, 0, 0, 0, 0, 2f, 0.6f, 0.7f), "human walking along the wall (parallel) is free");
        check(!bs.sweep(c, n, 1.56f, 0, 0, 0, 2f, 0.6f, 0.7f), "human 0.01 m off the wall walking along it is free");
        check(bs.sweep(c, n, 1.6f, 0, 0, 0.5f, 0, 0.6f, 0.7f) && bs.toi == 0f, "human already overlapping the wall cannot move deeper");
        check(!bs.sweep(c, n, 1.6f, 0, 0, -0.5f, 0, 0.6f, 0.7f), "human overlapping the wall may move away");
        check(!bs.sweep(c, n, 1.6f, 0, 0, 0, 0.5f, 0.6f, 0.7f), "human overlapping the wall may move along it");
        // thin post at (0, 6): walking +z from (0.3, 0) passes old rays? body hits it
        check(bs.sweep(c, n, 0.3f, 0, 3, 0, 4, 0.6f, 0.7f), "human 0.3 m off a 0.2 m post's centre line hits the post");
        check(!bs.sweep(c, n, 0.6f, 0, 3, 0, 4, 0.6f, 0.7f), "human 0.6 m off the post's centre line passes (0.45 + 0.1 < 0.6)");
        // lintel at 1.8 m: human (top 1.6) passes under, troll (top 2.15) does not
        check(!bs.sweep(c, n, 0, 0, 8, 0, 4, 0.6f, 0.7f), "human (1.60 m) passes under a 1.8 m lintel");
        int nt = cyl(troll, 0, c);
        check(bs.sweep(c, nt, 0, 0, 8, 0, 4, 0.6f, 0.7f), String.format(Locale.ROOT, "troll (%.2f m) stops at a 1.8 m lintel (toi %.2f)", troll.top, bs.toi));
        int ng = cyl(gorra, 0, c);
        check(bs.sweep(c, ng, 0, 0, 0, 1f, 0, 0.6f, 0.7f) && Math.abs(bs.toi * 1f - (2f - 1.5f)) < 0.02f, "gorra (r 1.5) stops 1.5 m before the wall");
        int nb = cyl(bear, Math.PI / 2, c);   // bear facing -x (yaw 90 deg): its long axis along x
        boolean hb = bs.sweep(c, nb, -2, 0, 0, 6f, 0, 0.6f, 0.7f);
        float stop = -2 + bs.toi * 6f;
        check(hb && (Math.abs(2f - stop - 1.4f) < 0.05f || Math.abs(2f - stop - 1.0f) < 0.05f), String.format(Locale.ROOT, "bear (2 spheres, long axis 2.4 m) walking head first stops with its front at the wall: centre %.2f m from it", 2f - stop));
        nb = cyl(bear, 0, c);
        hb = bs.sweep(c, nb, -2, 0, 0, 6f, 0, 0.6f, 0.7f);
        check(hb && Math.abs(2f - (-2 + bs.toi * 6f) - 1.0f) < 0.05f, String.format(Locale.ROOT, "bear walking sideways stops 1.0 m (its wide sphere) from the wall: %.2f", 2f - (-2 + bs.toi * 6f)));
        // a step of 0.5 m (below the step height) never blocks
        java.util.List<Float> v2 = new java.util.ArrayList<Float>();
        box(v2, 3, 0, -2, 4, 0.5f, 2);
        float[] t2 = new float[v2.size()]; for (int i = 0; i < t2.length; i++) t2[i] = v2.get(i);
        dfhost.terrain.BodySweep bs2 = dfhost.terrain.BodySweep.forTiles(dfhost.terrain.StaticWorld.tileOf("step", t2, "step"));
        n = cyl(human, 0, c);
        check(!bs2.sweep(c, n, 0, 0, 0, 4f, 0, 0.6f, 0.7f), "a 0.5 m step does not block (step height 0.6)");
        // [2026-10-30] dynamic structures (gate leaf) in their own frame: closed blocks, open (moved / turned aside) passes
        DiscService.Body leaf = new DiscService.Body(new float[0], 0); leaf.box = new float[] { -1f, 0f, -0.1f, 1f, 3f, 0.1f }; leaf.name = "gate_leaf"; leaf.physics = 1;
        WalkBodies.Shape ls = WalkBodies.structure(leaf);
        dfhost.terrain.BodySweep bsw = dfhost.terrain.BodySweep.forTiles();
        float[] lc = new float[80], vv = new float[3], out = new float[3];
        n = cyl(human, 0, c);
        boolean closed = WalkBodies.sweepStructure(bsw, ls, 0, 0, 0, 0, 0, 0, 1, c, n, 0, 0, -3, 0, 6, lc, vv, out);
        check(closed && Math.abs(-3 + out[0] * 6 - (-0.1f - 0.45f)) < 0.02f && out[2] < -0.99f, String.format(Locale.ROOT, "closed gate leaf (2 m x 3 m) stops a human 0.45 m before it (stop z %.2f, n %.2f,%.2f)", -3 + out[0] * 6, out[1], out[2]));
        float sy = (float) Math.sin(Math.PI / 4), cw = (float) Math.cos(Math.PI / 4);   // yaw 90 deg
        boolean open = WalkBodies.sweepStructure(bsw, ls, 1.1f, 0, 1.0f, 0, sy, 0, cw, c, n, 0, 0, -3, 0, 6, lc, vv, out);
        check(!open, "the same leaf swung open (turned 90 deg, moved to the side) lets the human through");
        boolean turned = WalkBodies.sweepStructure(bsw, ls, 5, 0, 5, 0, sy, 0, cw, c, n, 3, 0, 5, 3, 0, lc, vv, out);
        check(turned && Math.abs(3 + out[0] * 3 - (5 - 0.1f - 0.45f)) < 0.02f && out[1] < -0.99f, String.format(Locale.ROOT, "a leaf turned 90 deg (along z at x 5) stops a human walking +x at x %.2f (n %.2f,%.2f)", 3 + out[0] * 3, out[1], out[2]));
        n = cyl(gorra, 0, c);
        check(WalkBodies.sweepStructure(bsw, ls, 0, 0, 0, 0, 0, 0, 1, c, n, 0, 0, -5, 0, 10, lc, vv, out), "closed leaf stops a gorra too");
        System.out.println("==== SUMMARY: " + pass + " PASS, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }

    static void quad(java.util.List<Float> v, float... p) {
        float[][] q = { { p[0], p[1], p[2] }, { p[3], p[4], p[5] }, { p[6], p[7], p[8] }, { p[9], p[10], p[11] } };
        int[] idx = { 0, 1, 2, 0, 2, 3 };
        for (int i : idx) for (int k = 0; k < 3; k++) v.add(q[i][k]);
    }

    static void box(java.util.List<Float> v, float x0, float y0, float z0, float x1, float y1, float z1) {
        quad(v, x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1);
        quad(v, x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0);
        quad(v, x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0);
        quad(v, x0, y0, z1, x0, y1, z1, x1, y1, z1, x1, y0, z1);
        quad(v, x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1);
    }
}
