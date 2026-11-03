/*
 * [modern ocean round 2 2026-10-28, Research\Reports64\MODERN_OCEAN_2026-10-28.md] Server check of the ship wave poses.
 * The pilot's 64-bit client streams the hull pose (message 20482 gbk, one mq per physics step) including the heave / pitch / roll
 * its physics computed from the server's wave set. On a modern server every gbk is checked here on the router thread (the
 * ChatCommandRelay.offer hook, never consumed) against the server's own formula (dfhost.OceanWaves at the server clock):
 *   heave: the hull's draft (surface - origin) is learned per ship as a running median of (flat + wave - y) over the accepted
 *          samples; a reported y further than HEAVE_TOL (0.6 m: ~2 physics ticks of latency at the steepest swell) from
 *          (flat + wave - draft) is CORRECTED to the edge of the tolerance;
 *   tilt:  pitch / roll beyond the formula's slope at the hull (atan of the gradient) +- TILT_TOL (6 deg) are clamped;
 *   a corrected message replaces its mq (the original fields are final) and is logged (rate-limited). Off on a normal server.
 * Idle ships (no gbk for IDLE_SECONDS): on the game thread (DfOcean.tick -> tick) every feg (SFBoatServer) of the node's object
 * spaces that has a placement gets the flat base pose it was last seen at plus the formula's heave / tilt, through the game's own
 * placement setter (mp.k(SFVector3, jei)) and the relation push (feg.j(mq)); -Ddfhost.ocean.idleShips=false switches it off.
 * Pure decision functions (check) are static for the test (DfOceanShipsTest).
 */
import java.util.HashMap;
import java.util.Map;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfOceanShips {
    private DfOceanShips() {
    }

    static final float HEAVE_TOL = Float.parseFloat(System.getProperty("dfhost.ocean.heaveTol", "1.0"));
    /** [round 3] log (default) = count + log deviations, never touch the pose; reject = DROP grossly wrong messages (REJECT_FACTOR x
     *  the tolerance: the ship simply does not move that step on the server); correct = rewrite (NOT recommended: the server pose
     *  is streamed back to the pilot's own client and fights its physics - the round-3 vibration). */
    static final String MODE = System.getProperty("dfhost.ocean.shipCheck", "off").trim().toLowerCase(java.util.Locale.ROOT);   // [round 7] OFF by default: the 64-bit client streams the flat SAILING FRAME (the wave is drawn, never streamed), so a formula comparison is noise; log / reject / correct stay available
    static final float REJECT_FACTOR = 3f;
    static final long LEARN_AFTER_MS = 8000;   // a freshly launched hull settles first (it is spawned AT the surface)
    static final float TILT_TOL = (float) Math.toRadians(Double.parseDouble(System.getProperty("dfhost.ocean.tiltTolDeg", "6")));
    static final boolean IDLE = "true".equalsIgnoreCase(System.getProperty("dfhost.ocean.idleShips", "false"));   // [round 3c] OFF by default: moving an unpiloted hull server-side is the suspect for "cannot re-board the helm"
    static final long IDLE_MS = 2000;
    static int checked = 0, corrected = 0, idleMoves = 0, logged = 0;

    /** per ship: learned draft samples + last pilot message time */
    static final class Ship {
        final float[] drafts = new float[9]; int n = 0; float draft = Float.NaN;
        long lastPilotMs = 0, firstSeenMs = 0; float flatY = Float.NaN, baseYaw = Float.NaN, lastY = Float.NaN; boolean idleApplied = false; int deviations = 0, rejected = 0;
        void learn(float d) { drafts[n % drafts.length] = d; n++; float[] c = new float[Math.min(n, drafts.length)]; System.arraycopy(drafts, 0, c, 0, c.length); java.util.Arrays.sort(c); draft = c[c.length / 2]; }
    }
    static final Map<Long, Ship> ships = new HashMap<Long, Ship>();

    /** The checked / corrected pose: {y, qx, qy, qz, qw, corrected 0|1}. flat = the flat sea level under the hull, wave = formula height,
     *  slopeX / slopeZ = dy/dx, dy/dz, draft = learned draft (NaN = not learned yet: y is only learned, never corrected). */
    public static float[] check(float x, float y, float z, float qx, float qy, float qz, float qw, float flat, float wave, float slopeX, float slopeZ, float draft) {
        boolean fixed = false;
        float surface = flat + wave;
        if (!Float.isNaN(draft)) {
            float expect = surface - draft;
            if (y > expect + HEAVE_TOL) { y = expect + HEAVE_TOL; fixed = true; }
            else if (y < expect - HEAVE_TOL) { y = expect - HEAVE_TOL; fixed = true; }
        }
        // tilt: the hull's forward axis (yaw) decides which slope is pitch and which is roll
        float[] e = euler(qx, qy, qz, qw);   // yaw, pitch, roll
        float fx = (float) Math.sin(e[0]), fz = (float) Math.cos(e[0]);
        float pitchExp = (float) Math.atan(slopeX * fx + slopeZ * fz), rollExp = (float) Math.atan(slopeX * fz - slopeZ * fx);
        float pitch = e[1], roll = e[2];
        if (Math.abs(pitch - pitchExp) > TILT_TOL || Math.abs(roll - pitchExp * 0 - rollExp) > TILT_TOL) {
            float p2 = clamp(pitch, pitchExp - TILT_TOL, pitchExp + TILT_TOL), r2 = clamp(roll, rollExp - TILT_TOL, rollExp + TILT_TOL);
            // the sign convention of the pilot's pitch / roll is the engine's; both signs are allowed within the tolerance band
            float p3 = clamp(pitch, -pitchExp - TILT_TOL, -pitchExp + TILT_TOL), r3 = clamp(roll, -rollExp - TILT_TOL, -rollExp + TILT_TOL);
            boolean okA = p2 == pitch && r2 == roll, okB = p3 == pitch && r3 == roll;
            if (!okA && !okB) {
                if (Math.abs(p2 - pitch) + Math.abs(r2 - roll) <= Math.abs(p3 - pitch) + Math.abs(r3 - roll)) { pitch = p2; roll = r2; } else { pitch = p3; roll = r3; }
                float[] q = quat(e[0], pitch, roll);
                qx = q[0]; qy = q[1]; qz = q[2]; qw = q[3]; fixed = true;
            }
        }
        return new float[] {y, qx, qy, qz, qw, fixed ? 1f : 0f};
    }

    static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    /** yaw / pitch / roll of a quaternion (the engine's convention, as rebuild64 swim_physics.hpp eulerOf). */
    public static float[] euler(float x, float y, float z, float w) {
        double roll = Math.atan2(2.0 * (x * y + z * w), w * w - x * x + y * y - z * z);
        double yaw = Math.atan2(2.0 * (x * z + y * w), w * w - x * x - y * y + z * z);
        float s = (z * y - x * w) * -2f;
        double pitch = s < -1 ? -Math.PI / 2 : s > 1 ? Math.PI / 2 : Math.asin(s);
        return new float[] {(float) yaw, (float) pitch, (float) roll};
    }

    /** quaternion of yaw / pitch / roll (rebuild64 swim_physics.hpp qypr). */
    public static float[] quat(float yaw, float pitch, float roll) {
        float sy = (float) Math.sin(yaw * 0.5), cy = (float) Math.cos(yaw * 0.5), sp = (float) Math.sin(pitch * 0.5), cp = (float) Math.cos(pitch * 0.5), sr = (float) Math.sin(roll * 0.5), cr = (float) Math.cos(roll * 0.5);
        return new float[] {cy * sp * cr + sy * cp * sr, sy * cp * cr - cy * sp * sr, cy * cp * sr - sy * sp * cr, cy * cp * cr + sy * sp * sr};
    }

    // ------------------------------------------------------------------ router thread: every gbk of a client (never consumed)

    public static void offer(Object o, int runMode) {
        if (MODE.equals("off") || runMode != 9 || !dfhost.OceanWaves.modern() || o == null || !o.getClass().getName().equals("gbk")) return;
        try {
            gbk g = (gbk) o;
            mq m = g.aQa;
            if (m == null) return;
            SFGUID src = g.cC();
            long key = src == null ? 0 : src.getGUID();
            SFVector3 p = m.jH();
            float flat = dfhost.services.NativeServices.liquidTop(p.x, p.z);
            if (Float.isNaN(flat) || !dfhost.OceanWaves.isSeaSurface(flat)) return;
            float wave = dfhost.OceanWaves.height(p.x, p.z);
            float[] sl = dfhost.OceanWaves.slope(p.x, p.z);
            Ship s;
            synchronized (ships) { s = ships.get(Long.valueOf(key)); if (s == null) { s = new Ship(); ships.put(Long.valueOf(key), s); } }
            long now = System.currentTimeMillis();
            if (s.firstSeenMs == 0) s.firstSeenMs = now;
            s.lastPilotMs = now; s.idleApplied = false;
            checked++;
            float[] r = check(p.x, p.y, p.z, m.vX, m.vY, m.vZ, m.wa, flat, wave, sl[0], sl[1], s.draft);
            float draftSample = flat + wave - p.y;
            // learn the draft only from settled samples: 8 s after the first message, moving < 0.3 m per message vertically
            boolean settled = now - s.firstSeenMs > LEARN_AFTER_MS && !Float.isNaN(s.lastY) && Math.abs(p.y - s.lastY) < 0.3f;
            if (settled && (r[5] == 0f || Float.isNaN(s.draft))) s.learn(draftSample);
            s.lastY = p.y; s.flatY = flat; s.baseYaw = euler(m.vX, m.vY, m.vZ, m.wa)[0];
            if (r[5] != 0f) {
                corrected++; s.deviations++;
                boolean gross = !Float.isNaN(s.draft) && Math.abs(p.y - (flat + wave - s.draft)) > HEAVE_TOL * REJECT_FACTOR;
                if (MODE.equals("correct")) g.aQa = new mq(m.vS, m.vU, (int) (r[0] * 65536f), m.vW, r[1], r[2], r[3], r[4], m.vT);
                else if (MODE.equals("reject") && gross) { g.aQa = null; s.rejected++; }   // feg ignores a gbk without a movement
                if (logged++ < 200 || logged % 100 == 0) log("ship " + key + " pose off the formula (" + MODE + (MODE.equals("reject") && gross ? ": DROPPED" : "") + "): y " + f(p.y) + " formula " + f(r[0]) + " (surface " + f(flat + wave) + ", draft " + f(s.draft) + "), tilt " + (r[1] != m.vX ? "beyond" : "within") + " slope +-" + (int) Math.toDegrees(TILT_TOL) + " deg; deviations " + s.deviations + " rejected " + s.rejected);
            }
        } catch (Throwable e) {
            if (logged++ < 20) log("offer failed: " + e);
        }
    }

    // ------------------------------------------------------------------ game thread: idle ships bob on the formula

    static long nextIdle = 0;
    static boolean scanBroken = false;

    public static void tick() {
        if (!IDLE || scanBroken || !dfhost.OceanWaves.modern()) return;
        long now = System.currentTimeMillis();
        if (now < nextIdle) return;
        nextIdle = now + 100;
        try {
            for (Object boat : boats()) {
                feg b = (feg) boat;
                SFGUID g = b.getGUID();
                long key = g == null ? 0 : g.getGUID();
                Ship s;
                synchronized (ships) { s = ships.get(Long.valueOf(key)); if (s == null) { s = new Ship(); ships.put(Long.valueOf(key), s); } }
                if (now - s.lastPilotMs < IDLE_MS) continue;
                Object placement = b.bu();
                if (placement == null) continue;
                SFVector3 pos = (SFVector3) placement.getClass().getMethod("iV").invoke(placement);
                Object rot = placement.getClass().getMethod("getRotation").invoke(placement);
                if (pos == null || rot == null) continue;
                float flat = dfhost.services.NativeServices.liquidTop(pos.x, pos.z);
                if (Float.isNaN(flat) || !dfhost.OceanWaves.isSeaSurface(flat)) continue;
                if (!s.idleApplied) {   // the first idle tick: the current server pose is the flat base
                    s.flatY = pos.y; jei q = (jei) rot; s.baseYaw = euler(q.x, q.y, q.z, q.jxk)[0]; s.idleApplied = true;
                    if (Float.isNaN(s.draft)) s.draft = flat - pos.y;
                }
                float wave = dfhost.OceanWaves.height(pos.x, pos.z);
                float[] sl = dfhost.OceanWaves.slope(pos.x, pos.z);
                float fx = (float) Math.sin(s.baseYaw), fz = (float) Math.cos(s.baseYaw);
                float pitch = (float) Math.atan(sl[0] * fx + sl[1] * fz), roll = (float) Math.atan(sl[0] * fz - sl[1] * fx);
                float[] q2 = quat(s.baseYaw, pitch, roll);
                SFVector3 np = new SFVector3(pos.x, s.flatY + wave, pos.z);
                jei nq = new jei(q2[0], q2[1], q2[2], q2[3]);
                placement.getClass().getMethod("k", SFVector3.class, jei.class).invoke(placement, np, nq);
                try {
                    java.lang.reflect.Method j = feg.class.getDeclaredMethod("j", mq.class); j.setAccessible(true);
                    j.invoke(b, new mq(0, (int) (np.x * 65536f), (int) (np.y * 65536f), (int) (np.z * 65536f), nq.x, nq.y, nq.z, nq.jxk, false));
                } catch (Throwable ignored) { }
                idleMoves++;
                if (logged++ < 50) log("idle ship " + key + " bobs: y " + f(np.y) + " (flat " + f(s.flatY) + " wave " + f(wave) + ") pitch " + f((float) Math.toDegrees(pitch)) + " roll " + f((float) Math.toDegrees(roll)));
            }
        } catch (Throwable e) {
            scanBroken = true;
            log("idle ships stopped: " + e);
        }
    }

    /** every feg (SFBoatServer) in the node's object spaces (reflection on guv.hJn, the objects of a space) */
    static java.util.List<Object> boats() throws Exception {
        java.util.List<Object> l = new java.util.ArrayList<Object>();
        if (jej.gcl == null) return l;
        java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        Object[] spaces = ((java.util.List) f.get(jej.gcl)).toArray();
        java.lang.reflect.Field objs = guv.class.getDeclaredField("hJn");
        objs.setAccessible(true);
        for (int i = 0; i < spaces.length; i++) {
            if (!(spaces[i] instanceof guv)) continue;
            Object[] vals;
            synchronized (spaces[i]) { vals = ((Map) objs.get(spaces[i])).values().toArray(); }
            for (int k = 0; k < vals.length; k++) if (vals[k] instanceof feg) l.add(vals[k]);
        }
        return l;
    }

    /** [round 6] GM cleanup of test ships: every feg within `radius` m of the player is put on the boat manager's removal
     *  queue (dog.exJ) with its removal time (feg.fYE) set to now, so dog.arH() removes it the way the game removes a ship
     *  whose timer ran out (figurine returned at the hull, 6159 message, relations cleaned). Returns the count. */
    public static int clearShips(jis pso, float radius) {
        int n = 0;
        try {
            SFVector3 me = pso.bQR() == null ? null : ((beo) pso.bQR()).bu() == null ? null : ((beo) pso.bQR()).bu().getPosition();
            if (me == null) { log("clearships: no player position"); return 0; }
            // [round 7] the boat manager (dog) is a LOGIC MODULE registered with the object space manager under bvd.cWt (SFObjectLogicModuleManager.b:
            // var1.a(dog)), not an object of a world space: look it up by its GUID first, scan the spaces only as a fallback
            Object mgr = null;
            try { Object m = jej.gcl.br(bvd.cWt); if (m instanceof dog) mgr = m; } catch (Throwable e) { log("clearships: module lookup failed: " + e); }
            java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((java.util.List) f.get(jej.gcl)).toArray();
            java.lang.reflect.Field objs = guv.class.getDeclaredField("hJn");
            objs.setAccessible(true);
            java.util.List<Object> boats = new java.util.ArrayList<Object>();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                Object[] vals;
                synchronized (spaces[i]) { vals = ((Map) objs.get(spaces[i])).values().toArray(); }
                for (int k = 0; k < vals.length; k++) { if (mgr == null && vals[k] instanceof dog) mgr = vals[k]; if (vals[k] instanceof feg) boats.add(vals[k]); }
            }
            if (mgr == null) { log("clearships: no boat manager on this node (jej.gcl.br(bvd.cWt) = " + (jej.gcl == null ? "no space manager" : String.valueOf(jej.gcl.br(bvd.cWt))) + ")"); return 0; }
            // [ships 2026-11-01] the figurine ships are not objects of a guv world space (the scan found 0 of them, "0 ship(s)"): the boat
            // manager keeps them in its own map (dog.exz, as DfPirateShips.hulls reads it) - take them from there too
            try {
                java.lang.reflect.Field hf = dog.class.getDeclaredField("exz"); hf.setAccessible(true);
                Object hm = hf.get(mgr);
                if (hm instanceof Map) for (Object o : ((Map) hm).values().toArray()) if (o instanceof feg && !boats.contains(o)) boats.add(o);
            } catch (Throwable e) { log("clearships: boat map unreadable: " + e); }
            log("clearships: " + boats.size() + " ship(s) known to the boat manager, radius " + (int) radius + " m");
            java.lang.reflect.Field queue = dog.class.getDeclaredField("exJ"); queue.setAccessible(true);
            java.lang.reflect.Field due = feg.class.getDeclaredField("fYE"); due.setAccessible(true);
            java.util.LinkedList q = (java.util.LinkedList) queue.get(mgr);
            double now = ((dog) mgr).getMessageDelegator().yx().TotalTime;
            for (Object o : boats) {
                feg b = (feg) o;
                Object placement = b.bu();
                if (placement == null) continue;
                SFVector3 p = (SFVector3) placement.getClass().getMethod("getPosition").invoke(placement);
                if (p == null) continue;
                float dx = p.x - me.x, dz = p.z - me.z;
                if (dx * dx + dz * dz > radius * radius) continue;
                if (q.contains(b)) continue;
                due.setFloat(b, (float) now);
                q.add(b);
                n++;
                log("clearships: queued " + b.getGUID() + " (" + b.getResourceName() + ") at " + f(p.x) + "," + f(p.z));
            }
        } catch (Throwable e) {
            log("clearships failed: " + e);
        }
        return n;
    }

    /** [ships 2026-11-01] GM test: the nearest ship of the boat manager (dog.exz) within radius sinks through the game's own destruction
     *  (hull Health 352 to -1, as DfPirateShips.scuttle does). Returns the text for the GM. */
    public static String sinkNearest(jis pso, float radius) { return sinkNearest(pso, radius, -1f); }

    /** [ships 2026-11-01] GM test: the nearest ship's hull Health 352 to health (-1 = sink now; e.g. 120 = a few cannon hits from sinking). */
    public static String sinkNearest(jis pso, float radius, float health) {
        try {
            SFVector3 me = pso.bQR() == null ? null : ((beo) pso.bQR()).bu() == null ? null : ((beo) pso.bQR()).bu().getPosition();
            if (me == null) return "no player position";
            Object mgr = jej.gcl.br(bvd.cWt);
            if (!(mgr instanceof dog)) return "no boat manager on this node";
            java.lang.reflect.Field hf = dog.class.getDeclaredField("exz"); hf.setAccessible(true);
            feg best = null; float bd = radius * radius;
            for (Object o : ((Map) hf.get(mgr)).values().toArray()) {
                if (!(o instanceof feg) || ((feg) o).bu() == null) continue;
                SFVector3 p = ((feg) o).bu().getPosition();
                if (p == null) continue;
                float d = (p.x - me.x) * (p.x - me.x) + (p.z - me.z) * (p.z - me.z);
                if (d <= bd) { bd = d; best = (feg) o; }
            }
            if (best == null) return "no ship within " + (int) radius + " m";
            best.aup().jt(352).cL(health);
            if (health > 0f) {
                log("hullhp: " + best.getGUID() + " (" + best.getResourceName() + ") hull health set to " + health + " by a GM, " + (int) Math.sqrt(bd) + " m away");
                return best.getResourceName() + " " + (int) Math.sqrt(bd) + " m away: hull health " + (int) health;
            }
            log("sinkship: " + best.getGUID() + " (" + best.getResourceName() + ") sunk by a GM, " + (int) Math.sqrt(bd) + " m away");
            return best.getResourceName() + " " + (int) Math.sqrt(bd) + " m away is sinking";
        } catch (Throwable e) {
            log("sinkship failed: " + e);
            return "failed: " + e;
        }
    }

    public static String report() {
        return "oceanShips(" + MODE + "): checked=" + checked + " offFormula=" + corrected + " idleMoves=" + idleMoves + " ships=" + ships.size() + (scanBroken ? " (idle scan BROKEN)" : "");
    }

    static String f(float v) { return String.format(java.util.Locale.ROOT, "%.2f", v); }
    static void log(String s) { dfhost.HostBridge.hostLog("ocean: " + s); }
}
