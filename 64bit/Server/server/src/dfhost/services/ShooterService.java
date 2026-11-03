package dfhost.services;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Projectile ("auto timer") emulation for SFRequestBase family 2304 = the native SFTimerRequestManager
 * (.\Scenegraph\Manager\RQManager\SFTimerRequestManager.cpp, dispatcher FUN_0131ece0 keyed by proxy id).
 *
 * The Java never integrates a projectile itself: SFMissileObject (yc, server subclass ddg = SFMissileObjectServer,
 * client subclass jfb) asks the native scene for an auto timer and waits for its single result:
 *
 *   2309 dc   SFCreatePhysicsVelocityAutoTimerRequest  (proxy 315, FUN_0131f840)  ballistic: StartDirection rotated by
 *             Rotation times eV (SFStartVelocity) plus eW, gravity scaled by eU (SFMass), MaxVelocity cap, eR
 *             (SFMaxDistanceTravel) horizontal, eS (SFLineLength) collision look-ahead, eX = use collision,
 *             fa/fb = exclusion list (the shooter's own engine GUIDs, bib.bQ), fe = collision mask, V = allocate a
 *             timer GUID (else dt is the timer GUID), kre = move the requesting object along, awP = send 6144.
 *             Result 6146 ecr  (proxy 314, built in FUN_0126b3c0)
 *   2308 jdj  SFCreateVelocityAutoTimerRequest         (proxy 170, FUN_0131f5d0)  straight line at jwz
 *             (SFUnitAdvancePerSecond) m/s, same eR/eS/fa/fb/fe/V/kre.      Result 6145 anr  (proxy 223, FUN_0126add0)
 *   2310 gxa  SFDeleteAutoTimerRequest                 (proxy 1332, FUN_0131fc80) stop; receipt only with awP
 *   6144 om   SFTimerResponse (proxy 222, FUN_0131ebe0): sent when awP is set (or jse and the create failed);
 *             ckF = the timer GUID, which yc stores (XE) and hands back in the cancel (gxa.dt).
 *
 * Per native frame (SFTimerManager FUN_0126ac60 -> type 0x43 / 0x41) the timer moved the projectile to its position
 * at (TotalTime - eT), tested the step as a line of length |step| + eS against every scene object of node type 0x27
 * whose flags do not meet the mask (fe) and that is not in the exclusion list (FUN_012f05e0), kept the nearest hit,
 * pulled the hit point back 0.01 m along the line, classified front/back from the target's facing (FUN_012efbe0:
 * angle >= 1.3708 rad = front), and answered ONCE: HasHit (aKQ) with bT = hit engine GUID, eQ = hit owner GUID,
 * ResourceType, aKP hit location, Position = hit point, SourcePosition = position at the end of the step, aKS =
 * distance from the start, Vt = velocity and feN = surface normal (ecr only) - or MaxDistanceTravelled (aKR) when
 * the horizontal distance exceeded eR (3D distance > 2000 for the physics timer), Position = current position,
 * aKS = FLT_MAX. The timer deleted itself after the answer (fc / fd, both true for every Java sender).
 *
 * Consumers: ddg.a(ecr) / a(anr): HasHit with eQ == SFGUID.RESERVED_GUID (bvd.cVR) = terrain -> missile notification
 * 14081 luz type 2 (hit, no target) to the spell container; HasHit with an object -> 5635 ggn to the owner GUID (jis
 * for players, gcu for monsters) and, on its 5636 apm, luz type 2 with the target -> damage; MaxDistanceTravelled ->
 * luz type 3; om with cW != 0 -> luz type 1 and self-destruct. hgr SFObjectShooter / god SFObjectBouncer (siege
 * stones, client decoration) read ecr.Position / SourcePosition / Vt / feN.
 *
 * What we simulate (20 Hz on the sensor thread): the same equations with the sensor index as the scene (bodies are
 * vertical capsules of BODY_RADIUS from BODY_LOW to BODY_HIGH around the indexed position) and Ground.heightAt as
 * the terrain (a hit when the step crosses from above to below the ground). [static occlusion 2026-10-21] Placed level
 * geometry (Ground.staticRay = dfhost.terrain.StaticWorld) stops a step at its first face, answered like a ground hit
 * with the face normal (notes/static_occlusion.md). Gravity: the native multiplied the scene gravity vector by SFMass and t^2
 * (FUN_012f0620: p = p0 + v0 t + g * mass * t^2, capped at MaxVelocity along g); the scene constant is not recovered,
 * GRAVITY is the assumed |g| (default 9.81).
 */
final class ShooterService {
    static final float GRAVITY = Float.parseFloat(System.getProperty("dfhost.shooter.gravity", "9.81"));
    static final float BODY_RADIUS = Float.parseFloat(System.getProperty("dfhost.shooter.bodyRadius", "0.75"));
    static final float BODY_LOW = Float.parseFloat(System.getProperty("dfhost.shooter.bodyLow", "-0.3"));
    static final float BODY_HIGH = Float.parseFloat(System.getProperty("dfhost.shooter.bodyHigh", "2.3"));
    static final boolean TERRAIN = !"false".equalsIgnoreCase(System.getProperty("dfhost.shooter.terrain", "true"));
    /** [static occlusion 2026-10-21] projectiles stop at placed level geometry (needs Ground.STATIC). */
    static final boolean STATIC = Ground.STATIC && !"false".equalsIgnoreCase(System.getProperty("dfhost.shooter.static", "true"));
    static final float MAX_LIFE = Float.parseFloat(System.getProperty("dfhost.shooter.maxLifeSec", "60"));
    static final int LOG_SHOTS = Integer.getInteger("dfhost.shooter.log", 60);
    /** Object space of the timer GUIDs we allocate (sensors use 0xFFFFFF1, engine objects 0xFFFFFF0). */
    static final int SHOOTER_SPACE = 0xFFFFFF2;
    static final float WORLD_LIMIT = 2000f;          // FUN_012f0240: 3D distance beyond which the physics timer ends
    static final float FRONT_COS = (float) Math.cos(1.3707963);   // FUN_012efbe0: angle >= 1.3708 rad = hit in the front
    static final float PULL_BACK = 0.01f;            // FUN_0126b3c0 / FUN_0126add0: hit point = line start + dir * (t - 0.01)
    /** [static occlusion 2 2026-10-22] longest time a shot waits in place for a level that is still loading (s). */
    static final float HOLD_MAX = Float.parseFloat(System.getProperty("dfhost.shooter.holdMaxSec", "1.5"));
    /** [static occlusion 2 2026-10-22] terrain sample spacing along a step (m). */
    static final float TERRAIN_STEP = Float.parseFloat(System.getProperty("dfhost.shooter.terrainStep", "1.0"));
    /** [static occlusion 2 2026-10-22] a shot starting deeper than this under the terrain surface is underground (dungeon, cave): no terrain test. */
    static final float UNDERGROUND = Float.parseFloat(System.getProperty("dfhost.shooter.undergroundDepth", "4.0"));
    /** [static occlusion 2 2026-10-22] slack below the start depth for a shot that starts inside a slope's ground sample. */
    static final float START_SLACK = 0.25f;

    private final NativeServices s;
    private final Map<Long, Shot> shots = new LinkedHashMap<Long, Shot>();
    private int seq = 0;
    private double lastTick = 0;
    private long lastTickNanos = System.nanoTime();
    private int logged = 0;
    long hitsOcean;   // [modern ocean] shots that met the wave surface
    long launched, launchedPhysics, launchedStraight, hitsObject, hitsGround, hitsStatic, expired, cancelled, cancelUnknown, errors, receipts, ticks;
    long holds, heldShots, holdGiveUps, underground;   // [static occlusion 2 2026-10-22]
    // [archery faithful 2026-10-29, reports\ARCHERY_DEEP_RESEARCH_2026-10-29.md fix B] with -Ddfhost.melee.faithful=true a missile line
    // is tested against the shapes the melee ray fan uses (DiscService): the authored body sphere stacks of actor_collision.bin
    // (about 0.45 m wide, 1.5-2.1 m tall; the crouch / downed scheme while the game has swapped it, 3353), large monsters at their
    // authored surface, structures and ships on their own AABB-tree triangles in their own frame (bounding box when the scheme is
    // missing) - instead of the 0.75 m x 2.6 m cylinder at the object's origin. An object without any shape keeps the cylinder.
    // The ship / vehicle the shooter stands on is never hit by his own shot (his body and mount are excluded by fb as before).
    // Front / back stays DiscService.missileLocation. Without the switch nothing here runs.
    static final float FAITHFUL_REACH = Float.parseFloat(System.getProperty("dfhost.shooter.faithfulReach", "128"));
    static final float PLATFORM_DEPTH = 6f;   // deck within this distance under the launch point = the shooter stands on that hull
    static final int VEHICLE_BITS = (1 << 8) | (1 << 9) | (1 << 10) | (1 << 15);   // SmallBoat, Tank, LargeBoat, MediumBoat (DiscService.physicsOf)
    long hitsShape, hitsStructure, hitsCylinder, platformShots;
    private final Map<Integer, Float> extents = new java.util.HashMap<Integer, Float>();   // reach of each type's shape from its origin
    // [ships 2026-11-01, Research/Notes/SHIPS_PASS_2026-11-01.md] hull shapes without the faithful switch: only r_Vehicles objects use them
    static final boolean HULL_SHAPES = !"false".equalsIgnoreCase(System.getProperty("dfhost.shooter.hullShapes", "true"));
    static final float HULL_REACH = 40f;   // the largest hull's reach from its origin (warships ~25 m)
    private DiscService hullDisc;
    private boolean hullDiscTried;
    private int vehiclesType = -2;
    private final Map<Integer, Boolean> hullTypes = new java.util.HashMap<Integer, Boolean>();
    long hullHits;
    // [sea fortress 2026-11-02, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md "Sea fortress capture"] the sea fortress elements (r_Fortress: base, main, invulnerable
    // shield, rubble, cannons) are hit on their own AABB-tree shapes too, like the hulls: all of them stand at the fortress origin, so the
    // 0.75 m cylinder of the base at the waterline hid the main - and the main itself (the dome 67-115 m above the origin) could not be
    // hit at all. Archery / missile spells target r_Structures (tg_Creatures and Structures), so this is how the main is shot down.
    static final float FORTRESS_REACH = 130f;   // the main dome reaches ~115 m above the origin, the base ~65 m to the side
    private int fortressType = -2;

    /** The shape source for ship hulls: the faithful mode's DiscService, else one of our own (created on the first shot). */
    private DiscService hullShapes() {
        if (!HULL_SHAPES) return null;
        DiscService d = s.requests == null ? null : s.requests.disc();
        if (d != null) return d;
        if (!hullDiscTried) {
            hullDiscTried = true;
            try { hullDisc = new DiscService(s); log("shooter: ship hulls are hit on their own shapes (dfhost.shooter.hullShapes=true)"); }
            catch (Throwable e) { log("shooter: no hull shapes (" + e + ") - hulls keep the cylinder"); }
        }
        return hullDisc;
    }

    /** r_Vehicles and below (ships, rafts, siege vehicles). */
    private boolean isHullType(int type) {
        if (type <= 0) return false;
        Boolean v = hullTypes.get(type);
        if (v == null) {
            if (vehiclesType == -2) { DataFiles.TreeEntry e = s.data.treeEntry("r_Vehicles"); vehiclesType = e == null ? -1 : e.type; }
            v = vehiclesType > 0 && (type == vehiclesType || SensorService.isDescendant(type, vehiclesType));
            if (!v) v = isFortressType(type);
            hullTypes.put(type, v);
        }
        return v;
    }

    /** r_Fortress and below (the sea fortress elements). */
    private boolean isFortressType(int type) {
        if (fortressType == -2) { DataFiles.TreeEntry e = s.data.treeEntry("r_Fortress"); fortressType = e == null ? -1 : e.type; }
        return fortressType > 0 && (type == fortressType || SensorService.isDescendant(type, fortressType));
    }

    static final class Shot {
        SFGUID timer, ada, request;
        boolean physics, awP;
        boolean useCollision;
        float sx, sy, sz;            // start position
        float dx, dy, dz;            // unit launch direction (StartDirection rotated by Rotation)
        float vx, vy, vz;            // initial velocity (physics) = dir * eV + eW
        float speed;                 // straight: jwz
        float maxDist, lineLength, mass, maxVel;
        float lx, ly, lz;            // position at the end of the previous step
        // [static occlusion 2 2026-10-22] terrain state: 0 = not known yet, 1 = tested, 2 = underground (no terrain test)
        int terrainMode;
        boolean above;               // has been above the terrain surface at some sample
        float allowance;             // depth under the surface that still counts as "not in the ground yet" (start inside a slope)
        float prevDepth = Float.NaN; // terrain height - y at the last sample
        double lastT = Double.NaN;   // sensor clock of the last step
        float held;                  // seconds held for loading levels
        double t0;
        SFGUID[] exclude;
        int mask;
        SFGUID[] platforms;          // [archery faithful] the ship / vehicle the shooter stands on (never hit by his own shot)
        boolean platformsChecked;
        List<Object[]> platformShapes;   // [ships 2026-11-01] {SensorService.Obj, DiscService.Body} of each platform: its parts are not hit either
        public String toString() { return (physics ? "physics" : "straight") + " shot " + timer + " of " + ada; }
    }

    ShooterService(NativeServices s) { this.s = s; }

    // ------------------------------------------------------------------ requests (game thread)
    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "jsf");
        switch (type) {
            case 2308: case 2309: return launch(req, st, type == 2309);
            case 2310: return cancel(req, st);
            default: return s.requests.handle(req, st);   // 2307 fpt (world mesh timers), 2311 dzt, ...: receipt only
        }
    }

    private boolean launch(Object req, NativeServices.Stat st, boolean physics) {
        SFGUID ada = (SFGUID) Refl.getOr(req, "ada", null);
        SFGUID request = (SFGUID) Refl.getOr(req, "GUID", null);
        SFGUID dt = (SFGUID) Refl.getOr(req, "dt", null);
        boolean awP = Refl.getBool(req, "awP"), jse = Refl.getBool(req, "jse"), allocate = Refl.getBool(req, "V");
        Object pos = Refl.getOr(req, "Position", null);
        Object startDir = Refl.getOr(req, "StartDirection", null);
        Object rot = Refl.getOr(req, "Rotation", null);
        float speed = physics ? Refl.getFloat(req, "eV") : Refl.getFloat(req, "jwz");
        int result = NativeServices.SF_OK;
        if (!(pos instanceof SFVector3)) result = NativeServices.SF_ERROR;
        if (speed <= 0f && result == NativeServices.SF_OK) result = NativeServices.SF_ERROR;
        Shot shot = null;
        Object om = null;
        synchronized (this) {
            if (result == NativeServices.SF_OK) {
                shot = new Shot();
                shot.physics = physics;
                shot.ada = ada; shot.request = request; shot.awP = awP;
                shot.timer = (!allocate && dt != null && !dt.equals(SFGUID.RESERVED_GUID)) ? dt : newGuid();
                SFVector3 p = (SFVector3) pos;
                shot.sx = p.x; shot.sy = p.y; shot.sz = p.z;
                shot.lx = p.x; shot.ly = p.y; shot.lz = p.z;
                SFVector3 sd = startDir instanceof SFVector3 ? (SFVector3) startDir : new SFVector3(0f, 0f, 1f);
                if (sd.x * sd.x + sd.y * sd.y + sd.z * sd.z < 1e-6f) sd = new SFVector3(0f, 1f, 0f);   // "Startdirection is NOT unit!" (SFTimerRequestManager.cpp:494): the native falls back to +Y; rotate() normalizes the rest
                float[] d = RequestService.rotate(sd, rot);
                shot.dx = d[0]; shot.dy = d[1]; shot.dz = d[2];
                shot.speed = speed;
                shot.maxDist = Refl.getFloat(req, "eR");
                shot.lineLength = Refl.getFloat(req, "eS");
                shot.useCollision = Refl.getBool(req, "eX");
                shot.mask = Refl.getInt(req, "fe");
                if (physics) {
                    shot.mass = Refl.getFloat(req, "eU");
                    shot.maxVel = Refl.getFloat(req, "MaxVelocity");
                    Object eW = Refl.getOr(req, "eW", null);
                    float wx = 0, wy = 0, wz = 0;
                    if (eW instanceof SFVector3) { wx = ((SFVector3) eW).x; wy = ((SFVector3) eW).y; wz = ((SFVector3) eW).z; }
                    shot.vx = d[0] * speed + wx; shot.vy = d[1] * speed + wy; shot.vz = d[2] * speed + wz;
                }
                Object fb = Refl.getOr(req, "fb", null);
                shot.exclude = Refl.getBool(req, "fa") && fb instanceof SFGUID[] ? (SFGUID[]) fb : new SFGUID[0];
                shot.t0 = lastTick + (System.nanoTime() - lastTickNanos) / 1e9;
                if (TERRAIN) terrainStart(shot, Ground.terrainHeight(p.x, p.z), p.y);   // [static occlusion 2 2026-10-22]
                shots.put(shot.timer.getGUID(), shot);
                launched++;
                if (physics) launchedPhysics++; else launchedStraight++;
            } else {
                errors++;
            }
            if (awP || (jse && result != NativeServices.SF_OK)) {
                om = Refl.newInstance("om");
                Refl.set(om, "ada", ada);
                Refl.set(om, "pt", request);
                Refl.set(om, "ckF", shot != null ? shot.timer : dt);
                Refl.set(om, "cW", Integer.valueOf(result));
                receipts++;
            }
        }
        if (shot != null && logged < LOG_SHOTS) {
            logged++;
            NativeServices.log("shooter: launched " + shot + " from [" + shot.sx + "," + shot.sy + "," + shot.sz + "] dir [" + f(shot.dx) + "," + f(shot.dy) + "," + f(shot.dz)
                    + "] speed=" + speed + (physics ? " mass=" + shot.mass + " maxVel=" + shot.maxVel : "") + " maxDist=" + shot.maxDist + " line=" + shot.lineLength
                    + " collision=" + shot.useCollision + " mask=" + shot.mask + " exclude=" + shot.exclude.length + (awP ? " -> 6144 om ckF=" + shot.timer : " (no receipt)"));
        } else if (shot == null) {
            NativeServices.log("shooter: rejected " + (physics ? "2309 dc" : "2308 jdj") + " from " + ada + " (position " + pos + ", speed " + speed + ") -> om cW=" + result);
        }
        st.answered++;
        if (om != null) s.sendResponse(om);
        if (shot != null && STATIC) {   // [static occlusion 2026-10-21] queue the levels around the shooter while the shot is young
            dfhost.terrain.StaticWorld w = Ground.world();
            if (w != null) w.prefetch(shot.sx, shot.sy, shot.sz, 64f);
        }
        return true;
    }

    private boolean cancel(Object req, NativeServices.Stat st) {
        SFGUID dt = (SFGUID) Refl.getOr(req, "dt", null);
        boolean found;
        synchronized (this) {
            found = dt != null && shots.remove(dt.getGUID()) != null;
            if (found) cancelled++; else cancelUnknown++;   // the Java also cancels after our own result (yc.qi after b(om)): native logged "Could not get the timerobject"
        }
        st.answered++;
        if (Refl.getBool(req, "awP")) {
            Object om = Refl.newInstance("om");
            Refl.set(om, "ada", Refl.getOr(req, "ada", null));
            Refl.set(om, "pt", Refl.getOr(req, "GUID", null));
            Refl.set(om, "ckF", dt);
            Refl.set(om, "cW", Integer.valueOf(found ? NativeServices.SF_OK : NativeServices.SF_NOT_FOUND));
            synchronized (this) { receipts++; }
            s.sendResponse(om);
        }
        return true;
    }

    private SFGUID newGuid() {
        seq = (seq + 1) & 0xFFFFF;
        if (seq == 0) seq = 1;
        return new SFGUID(NativeServices.OWN_NODE, SHOOTER_SPACE, seq);
    }

    // ------------------------------------------------------------------ simulation (sensor thread, or tests)
    /** Advance every shot to time {@code t} (seconds, the sensor thread's clock) and answer the finished ones. */
    void tick(double t) {
        List<Object> out = null;
        List<String> logs = null;
        synchronized (this) {
            lastTick = t;
            lastTickNanos = System.nanoTime();
            ticks++;
            if (shots.isEmpty()) return;
            for (Iterator<Shot> it = shots.values().iterator(); it.hasNext();) {
                Shot shot = it.next();
                double tau = t - shot.t0;
                if (tau <= 0) continue;
                Object r = null;
                try {
                    r = step(shot, tau, t);
                } catch (Throwable e) {
                    errors++;
                    if (logs == null) logs = new ArrayList<String>();
                    logs.add("shooter: step threw on " + shot + ": " + e);
                    r = finish(shot, false, true, shot.lx, shot.ly, shot.lz, null, 0, 1, 0, Float.MAX_VALUE);
                }
                if (r != null) {
                    it.remove();
                    if (out == null) out = new ArrayList<Object>();
                    out.add(r);
                }
            }
            if (lastLog != null) { if (logs == null) logs = new ArrayList<String>(); logs.addAll(lastLog); lastLog = null; }
        }
        if (logs != null) for (String l : logs) NativeServices.log(l);
        if (out != null) for (Object r : out) s.sendResponse(r);   // outside the lock: HostBridge.enqueueResponse is synchronized on HostBridge, whose send() is what calls handle()
    }

    private List<String> lastLog;
    private void log(String msg) {
        if (logged >= LOG_SHOTS) return;
        logged++;
        if (lastLog == null) lastLog = new ArrayList<String>();
        lastLog.add(msg);
    }

    /** One integration step to time tau; the finished response, or null while in flight. */
    private Object step(Shot shot, double tau, double now) {
        double dtStep = Double.isNaN(shot.lastT) ? tau : now - shot.lastT;
        shot.lastT = now;
        // position at tau (FUN_012f0620 / FUN_012ef800)
        float nx, ny, nz;
        boolean expiredNow = false;
        if (shot.physics) {
            float t = (float) tau;
            float g = GRAVITY * shot.mass;                 // native: scene gravity * SFMass
            float drop;
            if (g > 0f && shot.maxVel > 0f) {
                float t1 = shot.maxVel / (2f * g);         // velocity along gravity reaches MaxVelocity
                drop = t <= t1 ? g * t * t : g * t1 * t1 + shot.maxVel * (t - t1);
            } else drop = g * t * t;
            nx = shot.sx + shot.vx * t;
            ny = shot.sy + shot.vy * t - drop;
            nz = shot.sz + shot.vz * t;
            float hx = nx - shot.sx, hz = nz - shot.sz, hy = ny - shot.sy;
            float d3 = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
            if (d3 > WORLD_LIMIT || Math.sqrt(hx * hx + hz * hz) > shot.maxDist) expiredNow = true;
        } else {
            float len = shot.speed * (float) tau;
            if (len > shot.maxDist) { len = shot.maxDist; expiredNow = true; }
            nx = shot.sx + shot.dx * len; ny = shot.sy + shot.dy * len; nz = shot.sz + shot.dz * len;
        }
        if (tau > MAX_LIFE) expiredNow = true;
        nx = clamp(nx); ny = clamp(ny); nz = clamp(nz);

        // the step as a line: from the previous position through the new one, plus the look-ahead eS
        float ex = nx - shot.lx, ey = ny - shot.ly, ez = nz - shot.lz;
        float segLen = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
        float dx, dy, dz;
        if (segLen > 1e-6f) { dx = ex / segLen; dy = ey / segLen; dz = ez / segLen; }
        else { dx = shot.dx; dy = shot.dy; dz = shot.dz; }
        float probe = segLen + Math.max(0f, shot.lineLength);

        // nearest scene object along the line
        float bestT = Float.MAX_VALUE;
        SensorService.Obj best = null;
        float[] bestN = null;
        int bestKind = 0;
        DiscService disc = shot.useCollision && probe > 0f && RequestService.MELEE_FAITHFUL ? s.requests.disc() : null;
        if (disc != null) {   // [archery faithful 2026-10-29] the real body / structure / ship shapes
            float half = probe * 0.5f, mx = shot.lx + dx * half, my = shot.ly + dy * half, mz = shot.lz + dz * half;
            if (!shot.platformsChecked) { shot.platformsChecked = true; shot.platforms = platforms(disc, shot); }
            for (SensorService.Obj ob : s.sensors.objectsWithin(mx, my, mz, half + FAITHFUL_REACH)) {
                if (ob.remoteReplica) continue;
                if (excluded(shot, ob) || onPlatform(shot, ob)) continue;
                Float ext = extents.get(ob.type);
                if (ext != null) { float ox = ob.x - mx, oy = ob.y - my, oz = ob.z - mz, lim = half + ext.floatValue() + 1f; if (ox * ox + oy * oy + oz * oz > lim * lim) continue; }
                float[] hit = faithfulHit(disc, shot, ob, shot.lx, shot.ly, shot.lz, dx, dy, dz, probe);
                if (hit != null && hit[0] < bestT) { bestT = hit[0]; best = ob; bestN = new float[] {hit[1], hit[2], hit[3]}; bestKind = (int) hit[4]; }
            }
        } else if (shot.useCollision && probe > 0f) {
            float mx = shot.lx + dx * probe * 0.5f, my = shot.ly + dy * probe * 0.5f, mz = shot.lz + dz * probe * 0.5f;
            float r = probe * 0.5f + BODY_RADIUS + Math.max(Math.abs(BODY_LOW), Math.abs(BODY_HIGH)) + 0.5f + (SIZES ? 12f : 0f);   // + the largest creature
            DiscService hd = hullShapes();
            if (hd != null && !shot.platformsChecked) { shot.platformsChecked = true; shot.platforms = platforms(hd, shot); }
            for (SensorService.Obj ob : s.sensors.objectsWithin(mx, my, mz, r)) {
                if (ob.remoteReplica) continue;   // another host's object mirrored here (AI-node brains on the GL): the hittable body is this host's own record, and 5635 must reach a GL object
                if (excluded(shot, ob)) continue;
                if (hd != null && isHullType(ob.type)) continue;   // [ships 2026-11-01] tested on its own shape below
                if (hd != null && onPlatform(shot, ob)) continue;   // a part of the shooter's own ship
                float[] hit = capsule(shot.lx, shot.ly, shot.lz, dx, dy, dz, probe, ob);
                if (hit != null && hit[0] < bestT) { bestT = hit[0]; best = ob; bestN = new float[] {hit[1], hit[2], hit[3]}; }
            }
            // [ships 2026-11-01] ships / vehicles (r_Vehicles) on their own hull shape in their own frame, as the faithful mode does: the
            // person-sized cylinder at the hull origin (0.75 m wide, at the waterline) let every cannonball through the hull. The shooter's
            // own ship (the deck under the launch point) is never hit by his shot.
            if (hd != null) {
                for (SensorService.Obj ob : s.sensors.objectsWithin(mx, my, mz, probe * 0.5f + FORTRESS_REACH)) {
                    if (ob.remoteReplica || !isHullType(ob.type) || excluded(shot, ob) || onPlatform(shot, ob)) continue;
                    if (!isFortressType(ob.type)) { float ox = ob.x - mx, oy = ob.y - my, oz = ob.z - mz, lim = probe * 0.5f + HULL_REACH; if (ox * ox + oy * oy + oz * oz > lim * lim) continue; }
                    DiscService.Body b = hd.missileBody(ob);
                    if (b == null || b.box == null) continue;
                    float[] hit = faithfulHit(hd, shot, ob, shot.lx, shot.ly, shot.lz, dx, dy, dz, probe);
                    if (hit != null && hit[0] < bestT) { bestT = hit[0]; best = ob; bestN = new float[] {hit[1], hit[2], hit[3]}; bestKind = (int) hit[4]; hullHits++; }
                }
            }
        }
        // [static occlusion 2 2026-10-22] placed level geometry first: when a level on the segment is still loading the
        // answer would be "no wall" - the live GL let the owner's first spells through trees and walls that way. The shot
        // then waits in place (its clock is held, so it resumes exactly here) for up to HOLD_MAX seconds.
        float[] groundN = null;
        String staticName = null;
        dfhost.terrain.StaticWorld.Hit sh = null;
        if (STATIC && segLen > 1e-4f) {
            boolean[] incomplete = new boolean[1];
            sh = Ground.staticRay(shot.lx, shot.ly, shot.lz, dx, dy, dz, probe, incomplete);
            if (incomplete[0]) {
                if (shot.held + dtStep <= HOLD_MAX) {
                    if (shot.held == 0f) heldShots++;
                    shot.held += (float) dtStep;
                    shot.t0 += dtStep;
                    holds++;
                    return null;
                }
                holdGiveUps++;
                log("shooter: " + shot + " gave up waiting for the static world after " + f(shot.held) + " s (level still loading): this step is tested without it");
            }
        }
        // terrain [static occlusion 2 2026-10-22]: the raw terrain surface sampled every TERRAIN_STEP along the step (the
        // old test looked only at the end point, through a height window that ended 0.5 m above the shot - a step that
        // ended inside a hillside saw no ground there, and the shot flew through the hill). A hit is the first sample
        // under the surface after the shot has been above it; a shot that starts inside a slope's ground sample hits
        // once it is deeper than where it started (+0.25 m); a shot that starts deep underground (dungeon) is not tested.
        float groundT = Float.MAX_VALUE;
        if (TERRAIN && segLen > 1e-4f && shot.terrainMode != 2) {
            int n = Math.max(1, (int) Math.ceil(segLen / TERRAIN_STEP));
            float prevF = 0f;
            for (int k = 1; k <= n; k++) {
                float fr = (float) k / n;
                float px = shot.lx + ex * fr, py = shot.ly + ey * fr, pz = shot.lz + ez * fr;
                float g = Ground.terrainHeight(px, pz);
                if (Float.isNaN(g)) { prevF = fr; continue; }
                if (shot.terrainMode == 0) { terrainStart(shot, g, py); if (shot.terrainMode == 2) break; }
                float depth = g - py, limit = shot.above ? 0f : shot.allowance;
                if (depth > limit) {
                    float d0 = shot.prevDepth, frac = 1f;
                    if (!Float.isNaN(d0) && d0 <= limit && depth - d0 > 1e-6f) frac = (limit - d0) / (depth - d0);
                    groundT = (prevF + (fr - prevF) * frac) * segLen;
                    shot.prevDepth = depth;
                    break;
                }
                if (depth <= 0f) shot.above = true;
                shot.prevDepth = depth;
                prevF = fr;
            }
        }
        if (sh != null && sh.t < groundT) { groundT = sh.t; groundN = new float[] {sh.nx, sh.ny, sh.nz}; staticName = sh.object; }
        // [modern ocean 2026-10-28] the shot meets the WAVE surface of the sea (dfhost.OceanWaves): the first sample of the step
        // under the surface after one above it. Normal mode: untouched (shots fly through water as before).
        boolean oceanHit = false;
        if (dfhost.OceanWaves.modern() && segLen > 1e-4f) {
            float[] o = oceanHit(shot, ex, ey, ez, segLen);
            if (o != null && o[0] < groundT) { groundT = o[0]; groundN = new float[] {o[1], o[2], o[3]}; staticName = null; oceanHit = true; }
        }
        if (best != null || groundT < Float.MAX_VALUE) {
            boolean object = best != null && bestT <= groundT;
            float tHit = Math.max(0f, (object ? bestT : groundT) - PULL_BACK);
            float hx = shot.lx + dx * tHit, hy = shot.ly + dy * tHit, hz = shot.lz + dz * tHit;
            float from = (float) Math.sqrt((hx - shot.sx) * (hx - shot.sx) + (hy - shot.sy) * (hy - shot.sy) + (hz - shot.sz) * (hz - shot.sz));
            Object r;
            if (object) {
                int loc = hitLocation(best, dx, dy, dz);
                r = finish(shot, true, false, hx, hy, hz, best, bestN[0], bestN[1], bestN[2], from);
                Refl.set(r, "aKP", Integer.valueOf(loc));
                hitsObject++;
                if (disc != null) { if (bestKind == 1) hitsShape++; else if (bestKind == 2) hitsStructure++; else hitsCylinder++; }
                log("shooter: " + shot + " HIT " + best + " at [" + f(hx) + "," + f(hy) + "," + f(hz) + "] after " + f((float) tau) + " s, " + f(from) + " m, hit location "
                        + (loc == 0 ? "front" : loc == 1 ? "back" : "n/a") + " -> " + (shot.physics ? "6146 ecr" : "6145 anr")
                        + (disc != null ? " (faithful: " + (bestKind == 1 ? "body scheme" : bestKind == 2 ? "structure" : "cylinder, no shape") + ")" : ""));
            } else {
                r = groundN == null ? finish(shot, true, false, hx, hy, hz, null, 0f, 1f, 0f, from) : finish(shot, true, false, hx, hy, hz, null, groundN[0], groundN[1], groundN[2], from);
                if (oceanHit) hitsOcean++; else if (staticName != null) hitsStatic++; else hitsGround++;
                log("shooter: " + shot + " hit " + (oceanHit ? "the SEA surface (modern ocean)" : staticName != null ? "STATIC geometry " + staticName : "the GROUND") + " at [" + f(hx) + "," + f(hy) + "," + f(hz) + "] after " + f((float) tau) + " s, " + f(from) + " m -> " + (shot.physics ? "6146 ecr" : "6145 anr") + " (eQ = RESERVED_GUID)");
            }
            Refl.set(r, "SourcePosition", new SFVector3(nx, ny, nz));
            return r;
        }
        if (expiredNow) {
            expired++;
            log("shooter: " + shot + " reached its maximum distance at [" + f(nx) + "," + f(ny) + "," + f(nz) + "] after " + f((float) tau) + " s -> " + (shot.physics ? "6146 ecr" : "6145 anr") + " MaxDistanceTravelled");
            return finish(shot, false, true, nx, ny, nz, null, 0f, 1f, 0f, Float.MAX_VALUE);
        }
        shot.lx = nx; shot.ly = ny; shot.lz = nz;
        return null;
    }

    /**
     * [modern ocean 2026-10-28] {t along the step, nx, ny, nz} where the step crosses the wave surface of the sea downwards
     * (sampled every 0.5 m; the flat liquid under each sample must be the sea), or null. The height is dfhost.OceanWaves.height
     * (the shared formula at the server's UTC clock).
     */
    private static float[] oceanHit(Shot shot, float ex, float ey, float ez, float segLen) {
        float y0 = shot.ly, y1 = shot.ly + ey;
        if (Math.min(y0, y1) > dfhost.OceanWaves.SEA_LEVEL + 8f || Math.max(y0, y1) < dfhost.OceanWaves.SEA_LEVEL - 6f) return null;
        int n = Math.min(64, Math.max(1, (int) Math.ceil(segLen / 0.5f)));
        float prevD = Float.NaN, prevF = 0f;
        boolean above = false;
        for (int k = 0; k <= n; k++) {
            float fr = (float) k / n;
            float px = shot.lx + ex * fr, py = shot.ly + ey * fr, pz = shot.lz + ez * fr;
            float w = Ground.liquidHeight(px, pz);
            if (Float.isNaN(w) || !dfhost.OceanWaves.isSeaSurface(w)) { prevD = Float.NaN; above = false; prevF = fr; continue; }
            float d = py - (w + dfhost.OceanWaves.height(px, pz));
            if (d < 0f) {
                if (above && !Float.isNaN(prevD)) {
                    float f = prevD / (prevD - d);
                    float t = (prevF + (fr - prevF) * Math.max(0f, Math.min(1f, f))) * segLen;
                    float[] sl = dfhost.OceanWaves.slope(px, pz);
                    float nl = (float) Math.sqrt(sl[0] * sl[0] + 1f + sl[1] * sl[1]);
                    return new float[] {t, -sl[0] / nl, 1f / nl, -sl[1] / nl};
                }
            } else above = true;
            prevD = d; prevF = fr;
        }
        return null;
    }

    /** [modern ocean] the object's up axis tilted by more than ~1.5 deg (a hull pitched / rolled by the waves). */
    private static boolean tilted(SensorService.Obj ob) {
        float[] up = DiscService.rotate(ob.qx, ob.qy, ob.qz, ob.qw, 0f, 1f, 0f);
        return up[1] < 0.99966f;
    }

    // ------------------------------------------------------------------ [archery faithful 2026-10-29] real shapes
    /** {t, nx, ny, nz, kind} of the line against the object's own shape (kind 1 body spheres, 2 structure / ship), the old cylinder
     *  (kind 0) when it has none, or null. Same frame as DiscService.bodyRay: the line rotated into the object by the conjugate. */
    private float[] faithfulHit(DiscService disc, Shot shot, SensorService.Obj ob, float ox, float oy, float oz, float dx, float dy, float dz, float L) {
        DiscService.Body b = disc.missileBody(ob);
        if (b == null) {
            if (!extents.containsKey(ob.type)) { float[] sz = bodySize(ob.type); extents.put(ob.type, Float.valueOf(sz[0] + Math.max(Math.abs(sz[1]), Math.abs(sz[2])))); }
            float[] c = capsule(ox, oy, oz, dx, dy, dz, L, ob);
            return c == null ? null : new float[] {c[0], c[1], c[2], c[3], 0f};
        }
        Float known = extents.get(ob.type); float ext = Math.max(3f, reach(b));
        if (known == null || known.floatValue() < ext) extents.put(ob.type, Float.valueOf(ext));
        if ((b.physics & shot.mask) != 0) return null;   // fe: node types the request ignores
        float[] p = DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, ox - ob.x, oy - ob.y, oz - ob.z);
        float[] v = DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, dx, dy, dz);
        float[] h = b.box != null ? meshHit(b, p, v, L) : sphereHit(b, p, v, L);
        if (h == null) return null;
        float[] n = DiscService.rotate(ob.qx, ob.qy, ob.qz, ob.qw, h[1], h[2], h[3]);
        return new float[] {h[0], n[0], n[1], n[2], b.box != null ? 2f : 1f};
    }

    /** Largest distance of the shape from the object's origin. */
    static float reach(DiscService.Body b) {
        float r = 0f;
        if (b.box != null) { for (int i = 0; i < 8; i++) { float x = b.box[(i & 1) == 0 ? 0 : 3], y = b.box[(i & 2) == 0 ? 1 : 4], z = b.box[(i & 4) == 0 ? 2 : 5]; r = Math.max(r, (float) Math.sqrt(x * x + y * y + z * z)); } return r; }
        for (int i = 0; i < b.spheres.length; i += 4) r = Math.max(r, (float) Math.sqrt(b.spheres[i] * b.spheres[i] + b.spheres[i+1] * b.spheres[i+1] + b.spheres[i+2] * b.spheres[i+2]) + b.spheres[i+3]);
        return r;
    }

    /** Object-local line (p, unit v, length L) against the body's spheres: nearest entry {t, n} (n = outward sphere normal). */
    static float[] sphereHit(DiscService.Body b, float[] p, float[] v, float L) {
        float best = Float.NaN; int bi = -1; boolean inside = false;
        for (int i = 0; i < b.spheres.length; i += 4) {
            float x = p[0] - b.spheres[i], y = p[1] - b.spheres[i+1], z = p[2] - b.spheres[i+2], r = b.spheres[i+3];
            float c = x * x + y * y + z * z - r * r, dot = x * v[0] + y * v[1] + z * v[2], disc = dot * dot - c;
            if (disc < 0) continue;
            float t = c <= 0 ? 0 : -dot - (float) Math.sqrt(disc);
            if (t >= 0 && t <= L && (Float.isNaN(best) || t < best)) { best = t; bi = i; inside = c <= 0; }
        }
        if (bi < 0) return null;
        if (inside) return new float[] {0f, -v[0], -v[1], -v[2]};
        float r = b.spheres[bi+3];
        return new float[] {best, (p[0] + v[0] * best - b.spheres[bi]) / r, (p[1] + v[1] * best - b.spheres[bi+1]) / r, (p[2] + v[2] * best - b.spheres[bi+2]) / r};
    }

    /** Object-local line against a structure's triangles (both faces, as DiscService.meshRay) or, without them, its box: {t, n} with n
     *  facing the shot. A box-only shape whose box holds the line start (the shooter inside a tower's bounds) is not answered. */
    static float[] meshHit(DiscService.Body b, float[] p, float[] v, float L) {
        float t0 = 0, t1 = L; float[] bb = b.box; int axis = -1; boolean startInside = true;
        for (int k = 0; k < 3; k++) {
            float lo = bb[k] - .05f, hi = bb[3 + k] + .05f;
            if (p[k] < lo || p[k] > hi) startInside = false;
            if (Math.abs(v[k]) < 1e-9f) { if (p[k] < lo || p[k] > hi) return null; continue; }
            float a = (lo - p[k]) / v[k], c = (hi - p[k]) / v[k]; if (a > c) { float x = a; a = c; c = x; }
            if (a > t0) { t0 = a; axis = k; }
            t1 = Math.min(t1, c); if (t0 > t1) return null;
        }
        if (b.tris == null) {
            if (startInside || axis < 0) return null;
            float[] n = {0f, 0f, 0f}; n[axis] = v[axis] > 0 ? -1f : 1f;
            return new float[] {t0, n[0], n[1], n[2]};
        }
        float best = Float.NaN, nx = 0, ny = 0, nz = 0; float[] t = b.tris;
        for (int i = 0; i < t.length; i += 9) {
            float e1x = t[i+3]-t[i], e1y = t[i+4]-t[i+1], e1z = t[i+5]-t[i+2], e2x = t[i+6]-t[i], e2y = t[i+7]-t[i+1], e2z = t[i+8]-t[i+2];
            float px = v[1]*e2z - v[2]*e2y, py = v[2]*e2x - v[0]*e2z, pz = v[0]*e2y - v[1]*e2x, det = e1x*px + e1y*py + e1z*pz;
            if (Math.abs(det) < 1e-8f) continue; float inv = 1 / det;
            float sx = p[0]-t[i], sy = p[1]-t[i+1], sz = p[2]-t[i+2], u = (sx*px + sy*py + sz*pz) * inv; if (u < 0 || u > 1) continue;
            float kx = sy*e1z - sz*e1y, ky = sz*e1x - sx*e1z, kz = sx*e1y - sy*e1x, w = (v[0]*kx + v[1]*ky + v[2]*kz) * inv; if (w < 0 || u + w > 1) continue;
            float d = (e2x*kx + e2y*ky + e2z*kz) * inv; if (d < 0 || d > L) continue;
            if (Float.isNaN(best) || d < best) { best = d; nx = e1y*e2z - e1z*e2y; ny = e1z*e2x - e1x*e2z; nz = e1x*e2y - e1y*e2x; }
        }
        if (Float.isNaN(best)) return null;
        float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nl < 1e-12f) return new float[] {best, -v[0], -v[1], -v[2]};
        nx /= nl; ny /= nl; nz /= nl;
        if (nx * v[0] + ny * v[1] + nz * v[2] > 0) { nx = -nx; ny = -ny; nz = -nz; }
        return new float[] {best, nx, ny, nz};
    }

    /** The ships / vehicles under the launch point (a deck within PLATFORM_DEPTH below it, or inside a box-only hull): the shooter
     *  stands on them, so his own shot never hits them (the native excluded only fb; a deck archer could hit his own hull). */
    private SFGUID[] platforms(DiscService disc, Shot shot) {
        List<SFGUID> out = null;
        for (SensorService.Obj ob : s.sensors.objectsWithin(shot.sx, shot.sy, shot.sz, FAITHFUL_REACH)) {
            if (ob.remoteReplica || excluded(shot, ob)) continue;
            DiscService.Body b = disc.missileBody(ob);
            if (b == null || b.box == null || (b.physics & VEHICLE_BITS) == 0) continue;
            float[] p = DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, shot.sx - ob.x, shot.sy - ob.y, shot.sz - ob.z);
            boolean on;
            if (b.tris != null) on = !Float.isNaN(DiscService.meshRay(b, p, DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, 0f, -1f, 0f), PLATFORM_DEPTH));
            else on = p[0] >= b.box[0] && p[0] <= b.box[3] && p[1] >= b.box[1] && p[1] <= b.box[4] + PLATFORM_DEPTH && p[2] >= b.box[2] && p[2] <= b.box[5];
            if (on) { if (out == null) out = new ArrayList<SFGUID>(); out.add(ob.engine);
                if (shot.platformShapes == null) shot.platformShapes = new ArrayList<Object[]>(); shot.platformShapes.add(new Object[] {ob, b}); }
        }
        if (out == null) return null;
        platformShots++;
        log("shooter: " + shot + " launched from on board " + out + ": its own shot passes that hull");
        return out.toArray(new SFGUID[out.size()]);
    }

    private static boolean onPlatform(Shot shot, SensorService.Obj ob) {
        if (shot.platforms == null) return false;
        for (SFGUID g : shot.platforms) if (sameObject(g, ob.engine)) return true;
        // [ships 2026-11-01] a part of the shooter's own ship (its cannons, helm, net ladder, sails: objects inside the hull's box) - a
        // broadside hit its own neighbouring cannon 22 m along the deck
        if (shot.platformShapes != null && !LosService.isBody(ob.type)) for (Object[] ps : shot.platformShapes) {   // bodies (boarders) stay hittable
            SensorService.Obj h = (SensorService.Obj) ps[0]; DiscService.Body b = (DiscService.Body) ps[1];
            float[] q = DiscService.rotate(-h.qx, -h.qy, -h.qz, h.qw, ob.x - h.x, ob.y - h.y, ob.z - h.z);
            if (q[0] >= b.box[0] - 1f && q[0] <= b.box[3] + 1f && q[1] >= b.box[1] - 1f && q[1] <= b.box[4] + 3f && q[2] >= b.box[2] - 1f && q[2] <= b.box[5] + 1f) return true;
        }
        return false;
    }

    /** [static occlusion 2 2026-10-22] Terrain state of a shot from the surface height g at a point of height y (NaN = not known yet). */
    private void terrainStart(Shot shot, float g, float y) {
        if (Float.isNaN(g)) { shot.terrainMode = 0; return; }
        float depth = g - y;
        shot.prevDepth = depth;
        if (depth > UNDERGROUND) { shot.terrainMode = 2; underground++; return; }
        shot.terrainMode = 1;
        shot.above = depth <= 0f;
        shot.allowance = Math.max(0f, depth) + START_SLACK;
    }

    /** The one result response of a timer (ecr for physics, anr for straight), fields as FUN_0126b3c0 / FUN_0126add0 fill them. */
    private Object finish(Shot shot, boolean hit, boolean maxDistance, float x, float y, float z, SensorService.Obj ob, float nx, float ny, float nz, float travelled) {
        Object r = Refl.newInstance(shot.physics ? "ecr" : "anr");
        Refl.set(r, "ada", shot.ada);
        Refl.set(r, "pt", shot.request);
        Refl.set(r, "ckF", shot.timer);
        Refl.set(r, "cW", Integer.valueOf(NativeServices.SF_OK));
        Refl.set(r, "aKQ", Boolean.valueOf(hit));
        Refl.set(r, "aKR", Boolean.valueOf(maxDistance));
        Refl.set(r, "aKP", Integer.valueOf(-1));
        Refl.set(r, "aKS", Float.valueOf(travelled));
        Refl.set(r, "Position", new SFVector3(x, y, z));
        Refl.set(r, "SourcePosition", new SFVector3(x, y, z));
        if (ob != null) {
            Refl.set(r, "bT", ob.engine);
            Refl.set(r, "eQ", ob.owner != null ? ob.owner : ob.engine);
            Refl.set(r, "ResourceType", Integer.valueOf(ob.type));
        } else {
            // terrain / no object: the Java tests eQ against bvd.cVR == SFGUID.RESERVED_GUID (ddg.a: TargetObjectGUID = cZl "world")
            Refl.set(r, "bT", SFGUID.RESERVED_GUID);
            Refl.set(r, "eQ", SFGUID.RESERVED_GUID);
            // [area spells 2026-10-22] r_Terrain, not 0: bib.a(lrp[]) drops a hit with ResourceType <= 0 ("notifyTargetObjectsFound()
            // ResourceType 0 is invalid", 57 times in the live GL log), so a spell that hit the ground or a wall never started
            // its subskills - no explosion, no splash. The native filled it from the hit node (+0xdc); the terrain is r_Terrain.
            Refl.set(r, "ResourceType", Integer.valueOf(RequestService.GROUND_RESOURCE_TYPE));
        }
        if (shot.physics) {
            Refl.set(r, "Vt", velocityAt(shot, x, y, z));
            Refl.set(r, "feN", new SFVector3(nx, ny, nz));
        }
        return r;
    }

    private SFVector3 velocityAt(Shot shot, float x, float y, float z) {
        // velocity = initial velocity + gravity * elapsed, elapsed from the horizontal distance covered
        float hx = x - shot.sx, hz = z - shot.sz;
        float vh = (float) Math.sqrt(shot.vx * shot.vx + shot.vz * shot.vz);
        float t = vh > 1e-4f ? (float) Math.sqrt(hx * hx + hz * hz) / vh : 0f;
        float vy = shot.vy - 2f * GRAVITY * shot.mass * t;
        if (shot.maxVel > 0f && vy < -shot.maxVel) vy = -shot.maxVel;
        return new SFVector3(shot.vx, vy, shot.vz);
    }

    /** fb entries (engine GUIDs of the shooter's body, node id ignored: bib.bQ rewrites it), the requesting object and its owner. */
    private static boolean excluded(Shot shot, SensorService.Obj ob) {
        for (SFGUID g : shot.exclude) {
            if (g == null) continue;
            if (sameObject(g, ob.engine) || sameObject(g, ob.owner)) return true;
        }
        if (shot.ada != null && (sameObject(shot.ada, ob.engine) || sameObject(shot.ada, ob.owner))) return true;
        return false;
    }

    // ------------------------------------------------------------------ [hitboxes 2026-10-24] per-creature hit volume
    // The capsule was one size for everybody (r 0.75, y -0.3..2.3: a person), so shots at the upper body of a large creature
    // (giant skeleton 6 m, troll 3 m, gardoroc 22 m) flew through empty air "above" the capsule. Each resource type's mesh
    // (resourcetree SFMeshFileName -> xml/animations/<mesh> BoundingBox, the same box the client draws with) gives its size;
    // the default capsule is scaled by height / 2.55 m (the human mesh's box) and by its horizontal half-span / 1.28 m. Only
    // types larger than a person (ratio > 1.1) change, so players and smaller monsters keep exactly the old capsule.
    // -Ddfhost.shooter.bodySizes=false switches it off.
    static final boolean SIZES = !"false".equalsIgnoreCase(System.getProperty("dfhost.shooter.bodySizes", "true"));
    static final float HUMAN_H = 2.55f, HUMAN_HALF = 1.28f;
    private static Map<Integer, float[]> sizes;
    private static final float[] DEFAULT_SIZE = {BODY_RADIUS, BODY_LOW, BODY_HIGH};

    static float[] bodySize(int type) {
        if (!SIZES || type <= 0) return DEFAULT_SIZE;
        Map<Integer, float[]> m = sizes;
        if (m == null) m = loadSizes();
        float[] s = m.get(type);
        return s == null ? DEFAULT_SIZE : s;
    }

    private static synchronized Map<Integer, float[]> loadSizes() {
        if (sizes != null) return sizes;
        Map<Integer, float[]> out = new java.util.HashMap<Integer, float[]>();
        try {
            java.io.File root = new java.io.File(NativeServices.DATA_ROOT);
            String tree = read(new java.io.File(root, "xml-files/gamelogicinfo/resourcetree.xml"));
            java.util.regex.Matcher n = java.util.regex.Pattern.compile(
                    "<SFName>\\s*<SFString Value=\"([^\"]+)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(\\d+)\"").matcher(tree);
            java.util.regex.Pattern meshP = java.util.regex.Pattern.compile("<SFMeshFileName>\\s*<SFString Value=\"([^\"]*)\"");
            java.util.regex.Pattern boxP = java.util.regex.Pattern.compile("<BoundingBox>\\s*<Min>\\s*<SFVector3 X=\"([-\\d.eE]+)\" Y=\"([-\\d.eE]+)\" Z=\"([-\\d.eE]+)\"\\s*/>"
                    + "\\s*</Min>\\s*<Max>\\s*<SFVector3 X=\"([-\\d.eE]+)\" Y=\"([-\\d.eE]+)\" Z=\"([-\\d.eE]+)\"");
            Map<String, float[]> boxes = new java.util.HashMap<String, float[]>();
            int bigger = 0;
            while (n.find()) {
                int end = Math.min(tree.length(), n.end() + 1500);
                java.util.regex.Matcher mm = meshP.matcher(tree.substring(n.end(), end));
                if (!mm.find()) continue;
                String mesh = mm.group(1).trim().toLowerCase();
                if (mesh.length() == 0) continue;
                float[] box = boxes.get(mesh);
                if (box == null && !boxes.containsKey(mesh)) {
                    java.io.File f = new java.io.File(root, "xml/animations/" + mesh);
                    if (f.isFile()) {
                        java.util.regex.Matcher b2 = boxP.matcher(read(f));
                        if (b2.find()) {
                            box = new float[6];
                            for (int i = 0; i < 6; i++) box[i] = Float.parseFloat(b2.group(i + 1));
                        }
                    }
                    boxes.put(mesh, box);
                }
                if (box == null) continue;
                float h = box[4] - Math.max(0f, box[1]), half = Math.min(box[3] - box[0], box[5] - box[2]) / 2f;
                float sh = h / HUMAN_H, sr = half / HUMAN_HALF;
                if (sh <= 1.1f && sr <= 1.1f) continue;
                sh = Math.max(1f, sh);
                sr = Math.max(1f, sr);
                out.put(Integer.valueOf(n.group(2)), new float[]{BODY_RADIUS * sr, BODY_LOW * sh, BODY_HIGH * sh});
                bigger++;
            }
            NativeServices.log("shooter: body sizes of " + bigger + " creature types larger than a person (from their mesh boxes)");
        } catch (Throwable e) {
            NativeServices.log("shooter: body sizes not read (" + e + ") - the default capsule for all");
        }
        sizes = out;
        return out;
    }

    private static String read(java.io.File f) throws java.io.IOException {
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            int o = 0;
            while (o < b.length) {
                int r = in.read(b, o, b.length - o);
                if (r < 0) break;
                o += r;
            }
        } finally {
            in.close();
        }
        return new String(b, "UTF-8");
    }

    private static boolean sameObject(SFGUID a, SFGUID b) {
        return a != null && b != null && a.getObjectSpaceGUID() == b.getObjectSpaceGUID() && a.getObjectGUID() == b.getObjectGUID();
    }

    /**
     * Line (origin o, unit direction d, length L) against the vertical capsule-ish body of an indexed object:
     * a cylinder of BODY_RADIUS from y + BODY_LOW to y + BODY_HIGH, flat caps. Returns {t, nx, ny, nz} of the entry
     * point, or null.
     */
    static float[] capsule(float ox, float oy, float oz, float dx, float dy, float dz, float L, SensorService.Obj ob) {
        if (dfhost.OceanWaves.modern() && tilted(ob)) {
            // [modern ocean 2026-10-28] a hull pitched / rolled by the waves: the vertical capsule is tested in the object's own
            // frame (line rotated by the inverse quaternion about the object's origin), the entry normal rotated back to the world.
            float[] p = DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, ox - ob.x, oy - ob.y, oz - ob.z);
            float[] v = DiscService.rotate(-ob.qx, -ob.qy, -ob.qz, ob.qw, dx, dy, dz);
            float[] r = capsuleUpright(p[0] + ob.x, p[1] + ob.y, p[2] + ob.z, v[0], v[1], v[2], L, ob);
            if (r == null) return null;
            float[] nw = DiscService.rotate(ob.qx, ob.qy, ob.qz, ob.qw, r[1], r[2], r[3]);
            return new float[] {r[0], nw[0], nw[1], nw[2]};
        }
        return capsuleUpright(ox, oy, oz, dx, dy, dz, L, ob);
    }

    static float[] capsuleUpright(float ox, float oy, float oz, float dx, float dy, float dz, float L, SensorService.Obj ob) {
        float[] sz = bodySize(ob.type);   // [hitboxes 2026-10-24] the creature's own size (players / smaller ones: the default)
        float ylo = ob.y + sz[1], yhi = ob.y + sz[2], R = sz[0];
        float ex = ox - ob.x, ez = oz - ob.z;
        float a = dx * dx + dz * dz, b = 2f * (ex * dx + ez * dz), c = ex * ex + ez * ez - R * R;
        float t0, t1;
        if (a < 1e-8f) {
            if (c > 0f) return null;           // vertical line outside the circle
            t0 = 0f; t1 = L;
        } else {
            float disc = b * b - 4f * a * c;
            if (disc < 0f) return null;
            float sq = (float) Math.sqrt(disc);
            t0 = (-b - sq) / (2f * a); t1 = (-b + sq) / (2f * a);
            if (t1 < 0f || t0 > L) return null;
            if (t0 < 0f) t0 = 0f;
            if (t1 > L) t1 = L;
        }
        float y0 = oy + dy * t0;
        if (y0 >= ylo && y0 <= yhi) {
            // side entry (or the line starts inside the volume): horizontal normal from the axis
            float px = ox + dx * t0 - ob.x, pz = oz + dz * t0 - ob.z, n = (float) Math.sqrt(px * px + pz * pz);
            if (n < 1e-4f) return new float[] {t0, -dx, 0f, -dz};
            return new float[] {t0, px / n, 0f, pz / n};
        }
        if (Math.abs(dy) < 1e-6f) return null;
        // cap entry: where the line reaches the cap plane it is coming from, inside the circle span [t0, t1]
        float capY = y0 > yhi ? yhi : ylo;
        float tc = (capY - oy) / dy;
        if (tc < t0 || tc > t1 || tc < 0f || tc > L) return null;
        return new float[] {tc, 0f, y0 > yhi ? 1f : -1f, 0f};
    }

    /** FUN_012efbe0: -1 unless the target is a character; 0 (front) when the angle between the shot and the target's facing is >= 1.3708 rad, else 1 (back). */
    private static int hitLocation(SensorService.Obj ob, float dx, float dy, float dz) {
        if (ob.type == 0) return -1;
        // [faithful melee 2026-10-29] 012efbe0 compares the shot with the target's forward (0,0,-1) (bodies face -Z); the +Z test
        // below reports a shot into the face as a back hit. Only with -Ddfhost.melee.faithful=true (default: unchanged).
        if (RequestService.MELEE_FAITHFUL) return LosService.isBody(ob.type) ? DiscService.missileLocation(ob.qx, ob.qy, ob.qz, ob.qw, dx, dy, dz) : -1;
        float[] f = RequestService.rotate(new SFVector3(0f, 0f, 1f), quat(ob));
        float hn = (float) Math.sqrt(dx * dx + dz * dz), fn = (float) Math.sqrt(f[0] * f[0] + f[2] * f[2]);
        if (hn < 1e-4f || fn < 1e-4f) return -1;
        float dot = (dx * f[0] + dz * f[2]) / (hn * fn);
        return dot <= FRONT_COS ? 0 : 1;
    }

    private static Object quat(SensorService.Obj ob) {
        Object q = Refl.newInstance("jei");
        Refl.set(q, "x", Float.valueOf(ob.qx)); Refl.set(q, "y", Float.valueOf(ob.qy)); Refl.set(q, "z", Float.valueOf(ob.qz)); Refl.set(q, "jxk", Float.valueOf(ob.qw));
        return q;
    }

    private static float clamp(float v) { return v < -32768f ? -32768f : v > 32768f ? 32768f : v; }
    private static String f(float v) { return String.format("%.2f", v); }

    synchronized int active() { return shots.size(); }
    synchronized Shot shot(SFGUID timer) { return timer == null ? null : shots.get(timer.getGUID()); }

    synchronized String report() {
        return "shooter: active=" + shots.size() + " launched=" + launched + " (physics=" + launchedPhysics + " straight=" + launchedStraight + ") receipts(6144)=" + receipts
                + " hits: objects=" + hitsObject + " (hull shapes " + hullHits + ") ground=" + hitsGround + " static=" + hitsStatic + " ocean=" + hitsOcean + " maxDistance=" + expired + " cancelled=" + cancelled + " (unknown/after-result=" + cancelUnknown + ") errors=" + errors
                + " gravity=" + GRAVITY + " body r=" + BODY_RADIUS + " [" + BODY_LOW + "," + BODY_HIGH + "] terrain=" + TERRAIN
                + " | held for loading levels: shots=" + heldShots + " ticks=" + holds + " gave up=" + holdGiveUps + " underground=" + underground   // [static occlusion 2 2026-10-22]
                + (RequestService.MELEE_FAITHFUL ? " | faithful shapes: body=" + hitsShape + " structure=" + hitsStructure + " cylinder=" + hitsCylinder + " ownShipShots=" + platformShots : "");
    }
}
