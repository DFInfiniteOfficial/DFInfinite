package dfhost.services;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * [walk bodies 2026-10-30, notes/parity_monstercollision.md section 8] TEST ONLY (offline, never on a game host): crowds of real
 * monster types driven through the REAL AI-node walker (SensorService.walk + WalkBodies + BodySweep + StaticWorld + terrain, the
 * game's own data) with a simple chase steering (face the goal, push mesh-forward at the creature's speed every 0.04 s tick, like
 * the Java's avp.doTick PushDir). Each scenario runs once with the switches as given and prints overlaps, positions and the
 * walk-tick cost.
 * <pre>
 *   java -Ddfhost.dataRoot=... -Ddfhost.nodeId=400 -Ddfhost.disc.actorCollision=... [-Ddfhost.collisionOverlay=...]
 *        -cp classes;tests;test1048.jar dfhost.services.WalkCrowdTest MODE [on|off]
 *     doorhold   a player holds the doorway hobgoblin_wall_entrance_01 (3404.4, -1309.6); 10 melee monsters charge him from the south
 *     gap        no player; goblin, hobgoblin, troll, troll lord, bear, gorra each try to walk north through that doorway
 *     open       a player in the open (S18 Monkfield area), 12 monsters + big ones charge him from all sides
 *     water X Z DIR   goblin, troll, bear (land) + a matayin (water dweller) walk 60 m from (X, Z) toward DIR (deg, 0 = +z)
 *     cost N     N monsters (mixed types) chase random goals in a 120 m square around Monkfield for 40 s: walk tick ms
 * </pre>
 * "off" = separation, bodySweep and waterWall off (the walker before 2026-10-30), "on" = all three on (the defaults now).
 */
public final class WalkCrowdTest {
    static NativeServices s;
    static SensorService ss;
    static final List<SensorService.Obj> mons = new ArrayList<SensorService.Obj>();
    static final List<float[]> goals = new ArrayList<float[]>();
    static final List<Float> speeds = new ArrayList<Float>();
    static SensorService.Obj player;
    static final java.util.Map<SensorService.Obj, String> names = new java.util.HashMap<SensorService.Obj, String>();
    static int nextOs = 3000000;
    static double now = 0;
    static long tickNs, tickMax, ticks;
    static final long[] hist = new long[200];

    static int type(String name) {
        DataFiles.TreeEntry e = s.data.treeEntry(name);
        if (e == null) throw new IllegalArgumentException("no resource " + name);
        return e.type;
    }

    static float ground(float x, float z, float yHint) {
        float g = Ground.walkGround(x, z, yHint);
        if (Float.isNaN(g)) g = Ground.terrainHeight(x, z);
        return Float.isNaN(g) ? yHint : g;
    }

    static SensorService.Obj spawn(String res, float x, float z, float yHint, boolean isPlayer) {
        int os = isPlayer ? 60000 + (nextOs++ % 1000) : nextOs++;
        SFGUID engine = new SFGUID(400, os, 10003);
        SFGUID owner = new SFGUID(400, os, 1);
        float y = ground(x, z, yHint);
        ss.objectCreated(engine, owner, owner, type(res), new SFVector3(x, y, z));
        DataFiles.TreeEntry e = s.data.treeEntry(res);
        if (e != null && e.mesh != null && !"NULL".equalsIgnoreCase(e.mesh)) ss.objectModel(engine, e.mesh);   // the AI node knows it from the assemble
        SensorService.Obj o = ss.objectByEngine(engine);
        return o;
    }

    static void face(SensorService.Obj o, float ux, float uz) {
        double a = Math.atan2(-ux, -uz);
        ss.objectRotated(o.engine, 0f, (float) Math.sin(a / 2), 0f, (float) Math.cos(a / 2));
    }

    /** one 0.04 s walk tick: grid, then every monster faces its goal and walks */
    static void tick(boolean stopAtPlayer) {
        float dt = 0.04f;
        now += dt;
        long t0 = System.nanoTime();
        ss.walkTickBegin((long) (now * 1000), true);
        for (int i = 0; i < mons.size(); i++) {
            SensorService.Obj o = mons.get(i);
            float[] g = goals.get(i);
            float gx = g[0], gz = g[1];
            if (player != null && g.length > 2) { gx = player.x; gz = player.z; }
            float dx = gx - o.x, dz = gz - o.z, d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d < 0.3f) continue;
            if (stopAtPlayer && player != null && d < 1.2f) continue;
            face(o, dx / d, dz / d);
            ss.walk(o.engine, new SFVector3(0f, 0f, -1f), speeds.get(i) * dt, new float[1], dt);
        }
        long ns = System.nanoTime() - t0;
        tickNs += ns; ticks++; if (ns > tickMax) tickMax = ns;
        hist[(int) Math.min(hist.length - 1, ns / 50000L)]++;
    }

    static String tickLine() {
        long cum = 0; int p50 = -1, p99 = hist.length - 1;
        for (int i = 0; i < hist.length; i++) { cum += hist[i]; if (p50 < 0 && cum * 2 >= ticks) p50 = i; if (cum * 100 >= ticks * 99) { p99 = i; break; } }
        return String.format(Locale.ROOT, "walk tick (%d walkers): %d ticks avg %.3f ms p50 <%.2f p99 <%.2f max %.2f ms", mons.size(), ticks, tickNs / 1e6 / Math.max(1, ticks),
                (p50 + 1) * 0.05, (p99 + 1) * 0.05, tickMax / 1e6);
    }

    static WalkBodies.Shape shape(SensorService.Obj o) { return ss.walkBodies.shapeOf(o); }

    /** deepest overlap between any two bodies (cylinders with overlapping heights), the pairs over 5 cm, min centre distance to the player */
    static String overlaps() {
        List<SensorService.Obj> all = new ArrayList<SensorService.Obj>(mons);
        if (player != null) all.add(player);
        float max = 0f; int pairs = 0, withPlayer = 0; float minP = Float.MAX_VALUE, minGapP = Float.MAX_VALUE;
        for (int i = 0; i < all.size(); i++) for (int j = i + 1; j < all.size(); j++) {
            SensorService.Obj a = all.get(i), b = all.get(j);
            float dep = depth(a, b);
            if (dep > 0.05f) { pairs++; if (b == player) withPlayer++; }
            if (dep > max) max = dep;
        }
        if (player != null) for (SensorService.Obj m : mons) {
            float d = (float) Math.hypot(m.x - player.x, m.z - player.z);
            minP = Math.min(minP, d);
            minGapP = Math.min(minGapP, -depth(m, player));
        }
        return String.format(Locale.ROOT, "overlapping pairs (>5 cm) %d (with the player %d), deepest %.2f m%s", pairs, withPlayer, max,
                player == null ? "" : String.format(Locale.ROOT, ", nearest monster centre to the player %.2f m, nearest body gap %.2f m", minP, minGapP));
    }

    static float depth(SensorService.Obj a, SensorService.Obj b) {
        WalkBodies.Shape sa = shape(a), sb = shape(b);
        if (sa == null || sb == null) return 0f;
        double ya = WalkBodies.yaw(a), yb = WalkBodies.yaw(b);
        float ca = (float) Math.cos(ya), na = (float) Math.sin(ya), cb = (float) Math.cos(yb), nb = (float) Math.sin(yb);
        float best = -Float.MAX_VALUE;
        for (int i = 0; i < sa.n; i++) for (int k = 0; k < sb.n; k++) {
            float ay0 = a.y + sa.c(i, 3), ay1 = a.y + sa.c(i, 4), by0 = b.y + sb.c(k, 3), by1 = b.y + sb.c(k, 4);
            if (by1 <= ay0 || by0 >= ay1) continue;
            float ax = a.x + ca * sa.c(i, 0) + na * sa.c(i, 1), az = a.z - na * sa.c(i, 0) + ca * sa.c(i, 1);
            float bx = b.x + cb * sb.c(k, 0) + nb * sb.c(k, 1), bz = b.z - nb * sb.c(k, 0) + cb * sb.c(k, 1);
            best = Math.max(best, sa.c(i, 2) + sb.c(k, 2) - (float) Math.hypot(ax - bx, az - bz));
        }
        return best == -Float.MAX_VALUE ? -99f : best;
    }

    static void add(String res, float x, float z, float y, float[] goal, float speed) {
        SensorService.Obj o = spawn(res, x, z, y, false);
        names.put(o, res);
        mons.add(o); goals.add(goal); speeds.add(speed);
    }

    static void waitWorld(float x, float y, float z) throws Exception {
        dfhost.terrain.StaticWorld w = Ground.world();
        for (int t = 0; w != null && !w.prefetchReady(x, y, z, 120f) && t < 1200; t++) Thread.sleep(50);
        System.out.println("static world ready around " + x + "," + z + ": " + (w != null && w.prefetchReady(x, y, z, 120f)));
    }

    // ---- the synthetic doorway: two real clan wall pieces (a structure the walker sweeps in its own frame)
    static final int WALL_TYPE = 101446;
    static final String WALL_MODEL = "building//all//clan_cities//human_clan_cities//clan_building_human_wall_01_a.xml";
    static final List<SensorService.Obj> walls = new ArrayList<SensorService.Obj>();
    static DiscService ds;

    static SensorService.Obj placeWall(float x, float y, float z) {
        SFGUID g = new SFGUID(400, 44000 + walls.size(), 10001);
        ss.objectCreated(g, g, g, WALL_TYPE, new SFVector3(x, y, z));
        ss.objectModel(g, WALL_MODEL);
        SensorService.Obj o = ss.objectByEngine(g);
        walls.add(o);
        return o;
    }

    /** half the wall's length along its local x, from its collision triangles at chest height (0.3 .. 2.5 m) */
    static float wallHalf(float x, float y, float z) {
        SensorService.Obj w = placeWall(x, y, z);
        if (ds == null) ds = new DiscService(s);
        DiscService.Body b = ds.body(w);
        float m = 0f;
        float[] lo = { 1e9f, 1e9f, 1e9f }, hi = { -1e9f, -1e9f, -1e9f };
        if (b != null && b.tris != null) for (int i = 0; i < b.tris.length; i += 3) {
            for (int k = 0; k < 3; k++) { lo[k] = Math.min(lo[k], b.tris[i + k]); hi[k] = Math.max(hi[k], b.tris[i + k]); }
            if (b.tris[i + 1] > 0.3f && b.tris[i + 1] < 2.5f) m = Math.max(m, Math.abs(b.tris[i]));
        }
        System.out.println(String.format(Locale.ROOT, "wall triangles local bounds x %.2f..%.2f y %.2f..%.2f z %.2f..%.2f; box %s", lo[0], hi[0], lo[1], hi[1], lo[2], hi[2],
                b == null || b.box == null ? "-" : java.util.Arrays.toString(b.box)));
        if (Boolean.getBoolean("wct.dumpWall") && b != null && b.tris != null) {
            java.util.TreeSet<String> v = new java.util.TreeSet<String>();
            for (int i = 0; i < b.tris.length; i += 3) if (b.tris[i] > 9f) v.add(String.format(Locale.ROOT, "(%.2f %.2f %.2f)", b.tris[i], b.tris[i + 1], b.tris[i + 2]));
            System.out.println("wall end vertices x>9: " + v);
        }
        if (m == 0f && b != null && b.box != null) m = Math.max(Math.abs(b.box[0]), Math.abs(b.box[3]));
        System.out.println("wall piece: " + (b == null ? "NO BODY" : b.kind + " " + b.name + (b.tris == null ? " (box)" : " " + b.tris.length / 9 + " triangles")) + ", half length at chest height " + m);
        ss.objectRemoved(w.engine); walls.remove(w);
        return m;
    }

    /** free width between the two wall pieces at chest height and the doorway's z extent (faces[0] = far end, faces[1] = near end) */
    static float measureGap(float cx, float cy, float cz, float[] faces) {
        SensorService.Obj wa = walls.get(0), wb = walls.get(1);
        DiscService.Body b = ds.body(wa);
        float maxA = -1e9f, minB = 1e9f, z0 = 1e9f, z1 = -1e9f;
        for (int i = 0; i < b.tris.length; i += 3) {
            float lx = b.tris[i], ly = b.tris[i + 1], lz = b.tris[i + 2];
            maxA = Math.max(maxA, wa.x + lx); minB = Math.min(minB, wb.x + lx);
            if (Math.abs(lx) > 10.55f && ly < 5f) { z0 = Math.min(z0, cz + lz); z1 = Math.max(z1, cz + lz); }   // the end face at body height
        }
        faces[0] = z0; faces[1] = z1;
        return minB - maxA;
    }

    static void describe(String label) {
        System.out.println("---- " + label);
        for (SensorService.Obj m : mons) {
            WalkBodies.Shape sh = shape(m);
            System.out.println(String.format(Locale.ROOT, "  %-22s r %.2f top %.2f at %.2f, %.2f, %.2f", names.get(m), sh == null ? -1f : sh.radius(), sh == null ? -1f : sh.top, m.x, m.y, m.z));
        }
        System.out.println("  " + overlaps());
    }

    public static void main(String[] a) throws Exception {
        String mode = a[0];
        boolean on = a.length < 2 || !a[a.length - 1].equals("off");
        s = new NativeServices(new NativeServices.Sink() { public void response(Object o) {} public void resource(Object o) {} public void ai(Object o) {} }, NativeServices.DATA_ROOT, false);
        ss = s.sensors;
        try { System.out.println("game resource tree (hsj.bvJ): " + Class.forName("hsj").getMethod("bvJ").invoke(null)); } catch (Throwable t) { System.out.println("game resource tree unavailable: " + t); }
        ss.walkBodies.separation = on; ss.walkBodies.sweep = on; ss.walkBodies.waterWall = on;
        if (Boolean.getBoolean("wct.tree")) {
            int mt = type("r_Matayin"), wd = type("r_Water Dwellers"), gm = type("r_Grounded Monsters");
            System.out.println("tree check: r_Matayin " + mt + " r_Water Dwellers " + wd + " isDescendant " + SensorService.isDescendant(mt, wd) + " grounded " + SensorService.isDescendant(mt, gm)
                    + " name(mt) " + SensorService.typeName(mt) + " name(wd) " + SensorService.typeName(wd));
        }
        System.out.println("MODE " + mode + " switches " + (on ? "ON (separation, bodySweep, waterWall)" : "OFF (old walker)"));
        if (mode.equals("doorhold") || mode.equals("gap")) {
            // A doorway of known width made of two real human clan wall pieces (clan_building_human_wall_01_a: dynamic structures,
            // swept in their own frame by WalkBodies.structures) on open ground: monsters come from +z, the doorway runs along z.
            float gapW = a.length > 2 && !a[1].equals("on") && !a[1].equals("off") ? Float.parseFloat(a[1]) : 1.6f;
            float cx = 3800f, cz = -2700f, cy = ground(cx, cz, 400f);
            waitWorld(cx, cy, cz);
            float half = wallHalf(cx, cy, cz);
            float[] faces = new float[2];
            placeWall(cx - gapW / 2f - half, cy, cz); placeWall(cx + gapW / 2f + half, cy, cz);
            float inner = measureGap(cx, cy, cz, faces);
            System.out.println(String.format(Locale.ROOT, "doorway: clan walls with %.2f m between their boxes, measured free width %.2f m (doorway runs z %.2f .. %.2f), ground %.2f",
                    gapW, inner, faces[0], faces[1], cy));
            float outside = faces[1] + 1.0f;
            if (mode.equals("doorhold")) {
                player = spawn("r_Human Male", cx, faces[1] - 0.6f, cy + 1f, true);   // stands in the doorway, at its outer mouth
                String[] pack = { "r_Goblin Marauder", "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Hobgoblin Grunt", "r_Zombie Warrior", "r_Goblin Marauder",
                        "r_Hobgoblin Grunt", "r_Zombie Warrior", "r_Troll", "r_Goblin Marauder", "r_Skeleton Warrior", "r_Troll Lord" };
                for (int i = 0; i < pack.length; i++) add(pack[i], cx - 4.5f + (i % 4) * 3f, outside + 8f + (i / 4) * 3f, cy + 2f, new float[] { 0, 0, 1 }, 5.0f);
                describe("start (player at the doorway mouth " + String.format(Locale.ROOT, "%.2f, %.2f", player.x, player.z) + ")");
                for (int t = 0; t < 500; t++) tick(false);   // 20 s of pushing toward the player
                describe("after 20 s");
                int past = 0; for (SensorService.Obj m : mons) if (m.z < player.z - 0.3f) past++;
                int packed = 0; for (SensorService.Obj m : mons) if (Math.hypot(m.x - player.x, m.z - player.z) < 4f) packed++;
                System.out.println("DOORHOLD monsters past the player (into the doorway behind him): " + past + " of " + mons.size() + ", within 4 m of him: " + packed + " | " + tickLine());
            } else {
                String[] kinds = { "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Troll", "r_Troll Lord", "r_Bear Brown", "r_Gorra Dar" };
                for (int i = 0; i < kinds.length; i++) { mons.clear(); goals.clear(); speeds.clear();
                    add(kinds[i], cx, outside + 5f, cy + 2f, new float[] { cx, faces[0] - 6f }, 4.0f);
                    for (int t = 0; t < 400; t++) tick(false);
                    SensorService.Obj m = mons.get(0); WalkBodies.Shape sh = shape(m);
                    System.out.println(String.format(Locale.ROOT, "GAP %.2f m %-18s r %.2f (needs %.2f) top %.2f: ended at z %.2f (doorway z %.2f .. %.2f) -> %s  last refusal %s", inner, kinds[i],
                            sh == null ? -1f : sh.radius(), sh == null ? -1f : 2 * sh.radius(), sh == null ? -1f : sh.top, m.z, faces[0], faces[1], m.z < faces[0] - 0.5f ? "THROUGH" : "STOPPED", ss.lastRefusal));
                    ss.objectRemoved(m.engine);
                }
                System.out.println(tickLine());
            }
        } else if (mode.equals("open")) {
            float px = 3800f, pz = -2700f;   // overland near Monkfield
            float py = ground(px, pz, 400f);
            waitWorld(px, py, pz);
            player = spawn("r_Human Male", px, pz, py + 1f, true);
            String[] pack = { "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Zombie Warrior", "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Zombie Warrior",
                    "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Troll", "r_Troll Lord", "r_Bear Brown", "r_Gorra Dar" };
            for (int i = 0; i < pack.length; i++) { double ang = i * Math.PI * 2 / pack.length; add(pack[i], px + 9f * (float) Math.sin(ang), pz + 9f * (float) Math.cos(ang), py + 2f, new float[] { 0, 0, 1 }, 5.0f); }
            describe("start");
            for (int t = 0; t < 500; t++) tick(false);
            describe("after 20 s");
            System.out.println("OPEN " + tickLine());
        } else if (mode.equals("stack")) {   // 10 monsters spawned on ONE point (as GM spawns did) chase a player 14 m away
            float px = 3800f, pz = -2700f;
            float py = ground(px, pz, 400f);
            waitWorld(px, py, pz);
            player = spawn("r_Human Male", px, pz, py + 1f, true);
            String[] pack = { "r_Goblin Marauder", "r_Goblin Marauder", "r_Goblin Marauder", "r_Goblin Marauder", "r_Goblin Marauder", "r_Goblin Marauder",
                    "r_Hobgoblin Grunt", "r_Hobgoblin Grunt", "r_Troll", "r_Troll Lord" };
            for (int i = 0; i < pack.length; i++) add(pack[i], px + 14f, pz, py + 2f, new float[] { 0, 0, 1 }, i < 6 ? 5.0f : 4.0f + 0.2f * i);
            describe("start (all on one point)");
            for (int t = 0; t < 500; t++) tick(false);
            describe("after 20 s");
            System.out.println("STACK " + tickLine());
        } else if (mode.equals("water")) {
            float x0 = Float.parseFloat(a[1]), z0 = Float.parseFloat(a[2]);
            double dir = Math.toRadians(Float.parseFloat(a[3]));
            float ux = (float) Math.sin(dir), uz = (float) Math.cos(dir);
            float y0 = ground(x0, z0, 400f);
            waitWorld(x0, y0, z0);
            for (int k = 0; k <= 60; k += 5) {
                float x = x0 + ux * k, z = z0 + uz * k, g = ground(x, z, y0 + 2f), l = Ground.liquidHeight(x, z);
                System.out.println(String.format(Locale.ROOT, "  profile %2d m: ground %.2f liquid %s depth %s", k, g, Float.isNaN(l) ? "-" : String.format(Locale.ROOT, "%.2f", l), Float.isNaN(l) ? "-" : String.format(Locale.ROOT, "%.2f", l - g)));
            }
            String[] kinds = { "r_Goblin Marauder", "r_Troll", "r_Bear Brown", "r_Matayin" };
            for (String k : kinds) {
                mons.clear(); goals.clear(); speeds.clear();
                add(k, x0, z0, y0 + 2f, new float[] { x0 + ux * 60f, z0 + uz * 60f }, 4.0f);
                for (int t = 0; t < 600; t++) tick(false);
                SensorService.Obj m = mons.get(0);
                float l = Ground.liquidHeight(m.x, m.z);
                System.out.println(String.format(Locale.ROOT, "WATER %-18s limit %s: walked %.1f m, stands at ground %.2f, water depth there %s, last refusal %s", k,
                        Float.isNaN(ss.walkBodies.waterLimit(m)) ? "none (swimmer)" : String.format(Locale.ROOT, "%.2f m", ss.walkBodies.waterLimit(m)),
                        (float) Math.hypot(m.x - x0, m.z - z0), m.y, Float.isNaN(l) ? "dry" : String.format(Locale.ROOT, "%.2f m", l - m.y), ss.lastRefusal));
                ss.objectRemoved(m.engine);
            }
        } else if (mode.equals("cost")) {
            int n = Integer.parseInt(a[1]);
            float cx = 3800f, cz = -2700f, cy = ground(cx, cz, 400f);
            waitWorld(cx, cy, cz);
            String[] kinds = { "r_Goblin Marauder", "r_Hobgoblin Grunt", "r_Zombie Warrior", "r_Troll", "r_Skeleton Warrior", "r_Bear Brown" };
            java.util.Random r = new java.util.Random(7);
            // a few players among them (bodies the walkers must avoid)
            for (int i = 0; i < 5; i++) spawn("r_Human Male", cx + (r.nextFloat() - .5f) * 100f, cz + (r.nextFloat() - .5f) * 100f, cy + 5f, true);
            // filler: indexed objects that are not bodies (dropped items, gear), as on a busy node (private AI node: ~4,500 indexed)
            int filler = a.length > 2 && !a[2].equals("on") && !a[2].equals("off") ? Integer.parseInt(a[2]) : 20000;
            int item = type("r_Troll Tooth");
            // offline the game's tree (hsj) is empty and LosService.isBody would call every type a body; on a host an item is not one
            java.lang.reflect.Field bf = LosService.class.getDeclaredField("BODY"); bf.setAccessible(true);
            @SuppressWarnings("unchecked") java.util.Map<Integer, Boolean> bm = (java.util.Map<Integer, Boolean>) bf.get(null); bm.put(item, Boolean.FALSE);
            for (int i = 0; i < filler; i++) { SFGUID g = new SFGUID(400, 5000000 + i, 10003);
                ss.objectCreated(g, g, g, item, new SFVector3(cx + (r.nextFloat() - .5f) * 2000f, cy, cz + (r.nextFloat() - .5f) * 2000f)); }
            for (int i = 0; i < n; i++) add(kinds[i % kinds.length], cx + (r.nextFloat() - .5f) * 120f, cz + (r.nextFloat() - .5f) * 120f, cy + 5f,
                    new float[] { cx + (r.nextFloat() - .5f) * 120f, cz + (r.nextFloat() - .5f) * 120f }, 3f + r.nextFloat() * 2f);
            for (int t = 0; t < 100; t++) tick(false);   // warm-up 4 s (shape lookups, JIT)
            tickNs = 0; tickMax = 0; ticks = 0; java.util.Arrays.fill(hist, 0L);
            for (int t = 0; t < 1000; t++) {
                if (t % 125 == 0) for (int i = 0; i < goals.size(); i++) goals.set(i, new float[] { cx + (r.nextFloat() - .5f) * 120f, cz + (r.nextFloat() - .5f) * 120f });
                tick(false);
            }
            System.out.println("COST " + tickLine() + " | indexed objects " + ss.objectCount());
            System.out.println(ss.walkBodies.report());
        }
        System.out.println(ss.walkBodies.report());
        System.exit(0);
    }
}
