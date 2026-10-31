package dfhost.services;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * [archery faithful 2026-10-29, reports\ARCHERY_DEEP_RESEARCH_2026-10-29.md fixes B + C] TEST ONLY, headless (no sockets, no
 * client): missiles against the real shapes (actor_collision.bin bodies, the crouch scheme after a 3353 swap, the human clan
 * wall's and the warship's AABB-tree schemes, a dragon) through ShooterService exactly as a 2308 / 2309 request arrives, and the
 * auto-ammo flight-entry rule against the real missileinfolist.xml.
 * <pre>
 * java -Ddfhost.melee.faithful=true -Ddfhost.staticWorld=false -Ddfhost.disc.actorCollision=...\actor_collision.bin -cp classes;test1048.jar dfhost.services.ArcheryFaithfulTest
 * </pre>
 * Every check prints PASS / FAIL with the numbers; the exit code is the number of failures.
 */
public final class ArcheryFaithfulTest {
    static int checks, failed;
    static void check(boolean ok, String label) { checks++; if (!ok) failed++; System.out.println((ok ? "PASS " : "FAIL ") + label); }
    static final int HUMAN = 6912, DRAGON = 102715, WALL = 101446, SHIP = 990010;
    static NativeServices s; static ShooterService sh; static double T = 0; static int next = 30000, req = 7000;
    static final List<Object> responses = new ArrayList<Object>();
    static final SFGUID ARCHER = new SFGUID(300, 49990, 10024), MISSILE = new SFGUID(300, 49990, 15054);
    static String read(File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()]; java.io.FileInputStream in = new java.io.FileInputStream(f);
        try { int o = 0; while (o < b.length) { int r = in.read(b, o, b.length - o); if (r < 0) break; o += r; } } finally { in.close(); }
        return new String(b, "UTF-8");
    }
    static String f(float v) { return String.format(Locale.ROOT, "%.2f", v); }

    /** yaw quaternion of a body facing the world direction (dx, dz): bodies face local (0,0,-1). */
    static float[] facing(float dx, float dz) { float yaw = (float) Math.atan2(-dx, -dz); return new float[] {0, (float) Math.sin(yaw / 2), 0, (float) Math.cos(yaw / 2)}; }
    static SFGUID object(int type, String model, float x, float y, float z, float fdx, float fdz) {
        SFGUID g = new SFGUID(300, 50001 + next, 10024); next++;
        s.sensors.objectCreated(g, g, g, type, new SFVector3(x, y, z));
        if (model != null) s.sensors.objectModel(g, model);
        float[] q = facing(fdx, fdz); s.sensors.objectRotated(g, q[0], q[1], q[2], q[3]);
        return g;
    }

    /** One shot as yc builds it (exclusion list = the archer's body); ticks the shooter until its single result. */
    static Object fire(float x, float y, float z, float dx, float dy, float dz, boolean physics) {
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz); dx /= n; dy /= n; dz /= n;
        Object r = Refl.newInstance(physics ? "dc" : "jdj");
        Refl.set(r, "ada", MISSILE); Refl.set(r, "GUID", new SFGUID(0, 0, ++req)); Refl.set(r, "eQ", MISSILE);
        Refl.set(r, "V", Boolean.TRUE); Refl.set(r, "awP", Boolean.TRUE); Refl.set(r, "kre", Boolean.TRUE);
        Refl.set(r, "Position", new SFVector3(x, y, z)); Refl.set(r, "Rotation", Refl.newInstance("jei")); Refl.set(r, "StartDirection", new SFVector3(dx, dy, dz));
        Refl.set(r, "eR", Float.valueOf(300f)); Refl.set(r, "eS", Float.valueOf(1f)); Refl.set(r, "eT", Float.valueOf(0f));
        Refl.set(r, "eX", Boolean.TRUE); Refl.set(r, "eY", Boolean.FALSE);
        Refl.set(r, "fa", Boolean.TRUE); Refl.set(r, "fb", new SFGUID[] {ARCHER});
        Refl.set(r, "bT", SFGUID.RESERVED_GUID); Refl.set(r, "dt", SFGUID.RESERVED_GUID);
        if (physics) { Refl.set(r, "eU", Float.valueOf(1f)); Refl.set(r, "eV", Float.valueOf(100f)); Refl.set(r, "MaxVelocity", Float.valueOf(500f)); Refl.set(r, "eW", new SFVector3()); }
        else Refl.set(r, "jwz", Float.valueOf(100f));
        responses.clear();
        s.handle(r);
        for (int k = 0; k < 120; k++) {
            T += 0.05; sh.tick(T);
            for (Object o : responses) { String c = o.getClass().getName(); if (c.equals("anr") || c.equals("ecr")) return o; }
        }
        return null;
    }
    static boolean hit(Object res, SFGUID g) { return res != null && Boolean.TRUE.equals(Refl.getOr(res, "aKQ", null)) && g.equals(Refl.getOr(res, "bT", null)); }
    static SFVector3 pos(Object res) { return res == null ? null : (SFVector3) Refl.getOr(res, "Position", null); }
    static String what(Object res) {
        if (res == null) return "no result";
        if (Boolean.TRUE.equals(Refl.getOr(res, "aKR", null))) return "flew on (max distance)";
        SFVector3 p = pos(res); return "hit " + Refl.getOr(res, "bT", null) + " at " + (p == null ? "?" : "[" + f(p.x) + "," + f(p.y) + "," + f(p.z) + "]") + " location " + Refl.getInt(res, "aKP");
    }
    /** The old live volume (0.75 m x 2.6 m cylinder) for the same line. */
    static boolean cylinder(SFGUID g, float x, float y, float z, float dx, float dy, float dz, float len) {
        SensorService.Obj o = s.sensors.objectByEngine(g);
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        return ShooterService.capsule(x, y, z, dx / n, dy / n, dz / n, len, o) != null;
    }
    /** 3353 hal as gop.L sends it; returns the typed 5385 oc answer (IS), or null. */
    static Object swap(SFGUID engine, String scheme) {
        Object r = Refl.newInstance("hal");
        Refl.set(r, "ada", new SFGUID(engine.getNodeID(), engine.getObjectSpaceGUID(), 10145)); Refl.set(r, "GUID", new SFGUID(0, 0, ++req));
        Refl.set(r, "bT", engine); Refl.set(r, "hQn", scheme); Refl.set(r, "hQo", scheme.replace(".static.", ".dynamic.")); Refl.set(r, "hQp", "dummy.sfc");
        Refl.set(r, "hQm", Boolean.TRUE); Refl.set(r, "awP", Boolean.FALSE); Refl.set(r, "jse", Boolean.FALSE);
        responses.clear(); s.handle(r);
        for (Object o : responses) if (o.getClass().getName().equals("oc")) return o;
        return null;
    }

    public static void main(String[] args) throws Exception {
        s = new NativeServices(new NativeServices.Sink() { public void response(Object o) { responses.add(o); } public void resource(Object o) {} public void ai(Object o) {} }, NativeServices.DATA_ROOT, false);
        sh = s.shooter;
        check(RequestService.MELEE_FAITHFUL && s.requests.disc() != null, "switch: dfhost.melee.faithful=true gives the shooter the disc shapes");
        check(s.requests.disc().loaded() == 671, "actor_collision.bin: " + s.requests.disc().loaded() + " authored body schemes");
        float X = 30000f, Y = 5000f, Z = 30000f;   // far above any terrain / level geometry (the shooter clamps to +-32768)

        // ---------------- 1. a standing human (hum_m: spheres r 0.45 up to 1.73 m) facing the archer at -Z
        SFGUID t = object(HUMAN, "animations/hum_m.xml", X, Y, Z, 0, -1);
        Object chest = fire(X, Y + 1.2f, Z - 20, 0, 0, 1, false);
        SFVector3 cp = pos(chest);
        check(hit(chest, t) && cp != null && Z - cp.z > 0.40f && Z - cp.z < 0.47f && Refl.getInt(chest, "aKP") == 0,
            "shot at the body (chest 1.2 m) hits its surface " + (cp == null ? "-" : f(Z - cp.z)) + " m in front of the centre, FRONT: " + what(chest));
        Object head = fire(X, Y + 1.9f, Z - 20, 0, 0, 1, false);
        check(!hit(head, t) && cylinder(t, X, Y + 1.9f, Z - 20, 0, 0, 1, 40), "shot 0.17 m above the head (1.90 m) misses (the old 2.3 m cylinder hit it): " + what(head));
        Object side = fire(X + 0.6f, Y + 1.2f, Z - 20, 0, 0, 1, false);
        check(!hit(side, t) && cylinder(t, X + 0.6f, Y + 1.2f, Z - 20, 0, 0, 1, 40), "shot 0.6 m beside the axis misses (the old 0.75 m cylinder hit it): " + what(side));
        Object back = fire(X, Y + 1.2f, Z + 20, 0, 0, -1, false);
        check(hit(back, t) && Refl.getInt(back, "aKP") == 1, "shot into the back -> BACK (x1.4): " + what(back));
        // the real arrow (2309, 100 m/s, mass 1, g * t^2): from 30 m aimed 0.9 m high it drops onto the chest
        Object arrow = fire(X, Y + 1.5f, Z - 30, 0, 0.88f / 30f, 1, true);
        SFVector3 an = arrow == null ? null : (SFVector3) Refl.getOr(arrow, "feN", null);
        check(hit(arrow, t) && an != null && an.z < -0.5f, "physics arrow (2309) from 30 m hits, entry normal faces the archer " + (an == null ? "-" : "[" + f(an.x) + "," + f(an.y) + "," + f(an.z) + "]") + ": " + what(arrow));

        // ---------------- 2. crouch: 3353 swaps the body to hum_m_crouch (top 1.25 m); the shooter follows
        Object oc = swap(t, "hum_m_crouch.static.SFSPHERECOLLECTIONCOLLISIONSCHEME.sfc");
        check(oc != null && Boolean.TRUE.equals(Refl.getOr(oc, "IS", null)) && MISSILE != null, "3353 crouch scheme answered 5385 oc IS=true (" + (oc == null ? "none" : "ada " + Refl.getOr(oc, "ada", null)) + ")");
        Object low = fire(X, Y + 1.45f, Z - 20, 0, 0, 1, false);
        check(!hit(low, t), "crouching: shot at 1.45 m (chest height standing) passes over: " + what(low));
        Object crouchHit = fire(X, Y + 0.9f, Z - 20, 0, 0, 1, false);
        check(hit(crouchHit, t), "crouching: shot at 0.9 m hits: " + what(crouchHit));
        swap(t, "hum_m.static.SFSPHERECOLLECTIONCOLLISIONSCHEME.sfc");
        Object stand = fire(X, Y + 1.45f, Z - 20, 0, 0, 1, false);
        check(hit(stand, t), "standing again (3353 default scheme): shot at 1.45 m hits: " + what(stand));
        swap(t, "aaa_character_collscheme_dead.static.sfspherecollectioncollisionscheme.sfc");
        Object downed = fire(X, Y + 1.0f, Z - 20, 0, 0, 1, false), downedLow = fire(X, Y + 0.3f, Z - 20, 0, 0, 1, false);
        check(!hit(downed, t) && hit(downedLow, t), "downed (dead scheme, top 0.65 m): 1.0 m passes, 0.3 m hits: " + what(downedLow));
        swap(t, "hum_m.static.SFSPHERECOLLECTIONCOLLISIONSCHEME.sfc");
        s.sensors.objectRemoved(t);

        // ---------------- 3. a big monster (desert dragon) is hit at its authored surface, also off its centre line
        float dX = X + 200;
        SFGUID dragon = object(DRAGON, "animations/dragon_desert.xml", dX, Y, Z, 0, -1);
        Object d1 = fire(dX, Y + 4f, Z - 40, 0, 0, 1, false), d2 = fire(dX + 3f, Y + 4f, Z - 40, 0, 0, 1, false);
        SFVector3 dp = pos(d1);
        check(hit(d1, dragon) && dp != null && Z - dp.z > 2f, "dragon hit at its surface " + (dp == null ? "-" : f(Z - dp.z)) + " m before its centre: " + what(d1));
        check(hit(d2, dragon), "dragon hit 3 m off its centre line: " + what(d2));
        s.sensors.objectRemoved(dragon);

        // ---------------- 4. the human clan wall (local X -10.6..10.6): stops arrows across its full width
        float wX = X + 400;
        SFGUID wall = object(WALL, "building//all//clan_cities//human_clan_cities//clan_building_human_wall_01_a.xml", wX, Y, Z, 0, -1);
        int across = 0; StringBuilder wl = new StringBuilder();
        for (float ox : new float[] {-9f, -5f, 0f, 5f, 9f}) {
            Object w = fire(wX + ox, Y + 1.5f, Z + 20, 0, 0, -1, false); SFVector3 wp = pos(w);
            if (hit(w, wall)) across++;
            wl.append(' ').append(f(ox)).append(':').append(hit(w, wall) ? "hit z+" + f(wp.z - Z) : "MISS");
        }
        check(across == 5, "wall stops arrows across its width (" + across + "/5):" + wl);
        check(!cylinder(wall, wX + 5, Y + 1.5f, Z + 20, 0, 0, -1, 40), "(the old 0.75 m cylinder at the wall origin let the shot 5 m off the origin through)");
        Object beyond = fire(wX + 13f, Y + 1.5f, Z + 20, 0, 0, -1, false);
        check(!hit(beyond, wall), "shot 13 m along (past the wall's end) passes: " + what(beyond));
        SFGUID behind = object(HUMAN, "animations/hum_m.xml", wX + 5, Y, Z - 4, 0, 1);
        Object shield = fire(wX + 5, Y + 1.2f, Z + 20, 0, 0, -1, false);
        check(hit(shield, wall) && !hit(shield, behind), "a body behind the wall is shielded: " + what(shield));
        s.sensors.objectRemoved(behind); s.sensors.objectRemoved(wall);

        // ---------------- 5. a warship (LargeBoat, AABB-tree hull): hit along its length; the shooter's own ship never
        float sX = X + 800;
        String model = "prop//all//boats_playercontrolled//all_boat_playercontrolled_warship_01.xml";
        SFGUID ship = object(SHIP, model, sX, Y, Z, 0, -1);
        DiscService.Body hull = s.requests.disc().missileBody(s.sensors.objectByEngine(ship));
        check(hull != null && hull.box != null && hull.tris != null && (hull.physics & ShooterService.VEHICLE_BITS) != 0,
            "warship shape: " + (hull == null ? "none" : hull.kind + ", " + (hull.tris == null ? 0 : hull.tris.length / 9) + " triangles, physics " + hull.physics + String.format(Locale.ROOT, ", box [%.1f %.1f %.1f .. %.1f %.1f %.1f]", hull.box[0], hull.box[1], hull.box[2], hull.box[3], hull.box[4], hull.box[5])));
        int along = 0, tried = 0; StringBuilder sl = new StringBuilder();
        if (hull != null && hull.box != null) {
            float z0 = hull.box[2], z1 = hull.box[5], yMid = hull.box[1] + (Math.min(hull.box[4], 12f) - hull.box[1]) * 0.6f;
            for (int i = 1; i <= 6; i++) {
                float lz = z0 + (z1 - z0) * (0.08f + 0.12f * (i - 1)); tried++;   // stern to forward of midships (the bowsprit end is thin)
                Object h = null; float hy = 0;
                // facing(0, -1) is the identity: object-local = world axes
                for (float y = 2f; y < 13f; y += 1f) { h = fire(sX + 80, Y + y, Z + lz, -1, 0, 0, false); if (hit(h, ship)) { hy = y; break; } }   // above the waterline (origin), below the deck
                if (hit(h, ship)) along++;
                sl.append(' ').append(f(lz)).append(':').append(hit(h, ship) ? "hit x+" + f(pos(h).x - sX) + " at y+" + f(hy) : "MISS");
            }
            check(along == tried, "ship hull side hit above the waterline along its length (" + along + "/" + tried + "):" + sl + " (yMid " + f(yMid) + ")");
            check(!cylinder(ship, sX + 80, Y + 2, Z + (z0 + z1) * 0.5f + 20, -1, 0, 0, 100), "(the old cylinder at the ship origin missed a hull shot 20 m from it)");
            // the deck: straight down at the hull's centre line, a few points; pick the first one that lands low (not on a mast)
            float deckY = Float.NaN, deckZ = 0;
            for (float dz : new float[] {0.25f, 0.35f, 0.15f, 0.5f, 0.65f}) {
                float lz = z0 + (z1 - z0) * dz;
                Object dd = fire(sX, Y + 60, Z + lz, 0, -1, 0, false);
                if (hit(dd, ship) && pos(dd).y - Y < 15f) { deckY = pos(dd).y; deckZ = Z + lz; break; }
            }
            check(!Float.isNaN(deckY), "deck found " + (Float.isNaN(deckY) ? "-" : f(deckY - Y) + " m above the ship origin"));
            if (!Float.isNaN(deckY)) {
                float ay = deckY + 1.6f;
                // the line an archer on deck shoots over the side, steeply down: it meets his own hull
                float[] dir = {1f, -0.6f, 0f};
                SensorService.Obj so = s.sensors.objectByEngine(ship);
                float dn = (float) Math.sqrt(1 + 0.36f);
                float[] pl = DiscService.rotate(-so.qx, -so.qy, -so.qz, so.qw, sX - so.x, ay - so.y, deckZ - so.z);
                float[] own = ShooterService.meshHit(hull, pl, new float[] {dir[0] / dn, dir[1] / dn, 0f}, 60f);
                Object mine = fire(sX, ay, deckZ, dir[0], dir[1], dir[2], false);
                check(own != null && !hit(mine, ship), "archer on his own deck shooting over the side and down passes his hull (the line meets it at "
                    + (own == null ? "-" : f(own[0]) + " m") + "): " + what(mine));
                Object level = fire(sX, ay, deckZ, 1f, 0f, 0f, false);
                check(!hit(level, ship), "archer on his own deck shooting level over the rail: " + what(level));
                // a second ship alongside: hit from on deck
                SFGUID other = object(SHIP, model, sX + 70, Y, Z, 0, -1);
                Object at = fire(sX, ay, deckZ, 1f, -0.05f, 0f, false);
                check(hit(at, other), "archer on deck hits the other ship 70 m abeam: " + what(at));
                s.sensors.objectRemoved(other);
            }
        }
        s.sensors.objectRemoved(ship);
        System.out.println(sh.report());
        System.out.println(s.requests.disc().report());

        // ---------------- 6. auto ammo (fix C): only ammo with a flight entry (the real missileinfolist.xml)
        File data = new File(NativeServices.DATA_ROOT, "xml-files/gamelogicinfo");
        String tree = read(new File(data, "resourcetree.xml"));
        Map<String, Integer> ids = new HashMap<String, Integer>();
        Matcher m = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]+)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(\\d+)\"").matcher(tree);
        while (m.find()) ids.put(m.group(1), Integer.valueOf(m.group(2)));
        String mil = read(new File(data, "missileinfolist.xml"));
        Matcher mm = Pattern.compile("<SFResourceName>\\s*<SFString Value=\"([^\"]+)\"").matcher(mil);
        Constructor<?> htv = Class.forName("htv").getConstructor(int.class, int.class);
        Map<Object, Object> missiles = new HashMap<Object, Object>(); int k = 0;
        while (mm.find()) { Integer id = ids.get(mm.group(1)); if (id != null) missiles.put(htv.newInstance(++k, id), "m"); }
        Field ixC = Class.forName("hsj").getDeclaredField("ixC"); ixC.setAccessible(true); ixC.set(null, missiles);
        Method flies = Class.forName("DfAutoAmmo").getDeclaredMethod("flies", int.class); flies.setAccessible(true);
        Integer a1 = ids.get("r_Arrow_01"), a2 = ids.get("r_Arrow_02");
        boolean f1 = (Boolean) flies.invoke(null, a1), f2 = (Boolean) flies.invoke(null, a2);
        check(a1 != null && a2 != null && f1 && !f2, "auto ammo: r_Arrow_01 (" + a1 + ") has a flight entry -> loadable " + f1 + "; Sheath Arrow r_Arrow_02 (" + a2 + ") has none -> never auto-loaded " + !f2 + " (" + missiles.size() + " missile infos)");
        ixC.set(null, new HashMap<Object, Object>());
        check(!(Boolean) flies.invoke(null, a2), "auto ammo: the Sheath Arrow is refused even before the missile infos are loaded");

        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed);
    }
}
