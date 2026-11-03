package dfhost.services;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/** Minimal kinematic walk controllers. fei/iun create kzf, attach igp, then supply direction and speed.
 * This does not implement rigid-body collision, jumping, swimming or animation root motion.
 * [ai review 2026-10-23, notes/ai_review_2026-10-23.md section 4, native port of SFWalkPhysicsController] The native
 * controller (ctor FUN_012d7410, kzf handler FUN_013339b0, igp handler FUN_01332c50, update FUN_012d7d00, drive
 * FUN_012d7800, snap FUN_012d8130) drives only while the Java keeps pushing a direction: avp.doTick sends kzf flag 8
 * (PushDir, sets "moving") every tick while the movement skill performs and stops sending when it ends; the native
 * accelerates over TimeFromZeroToMaxSpeed (0.3 s, flag 2048) and coasts to zero over TimeFromMaxToZeroSpeed (0.3 s,
 * flag 4096) along the last direction. Ours used to walk every attached controller at its speed forever: a monster whose
 * movement skill had stopped (Java action STOP / IDLE) kept walking forward into walls and off ledges (private stack:
 * 2,152 of 2,152 "moving=false" samples of one monster still advancing ~1.8 m/s, falling 14 m off the arrival ledge).
 * Speed is clamped to [0.1, 25] (FUN_01332c50, "MaxContactSpeed"); the direction is mesh-local, turned by the yaw only. */
final class WalkService {
    private final NativeServices services;
    private static final class Controller {
        SFGUID guid, engine;
        // [ai review 2026-10-23, native port] the native constructor (FUN_012d7410) defaults PushDir to (0,0,-1), mesh-local
        // forward (DAT_016a9694..9c); ours was (0,0,0), so the first ticks of a fresh monster's first walk moved nothing and
        // the Java (map.cuV) ran a STUCK manoeuvre before it ever moved (private stack: 8 of 8 new monsters).
        SFVector3 direction = new SFVector3(0f, 0f, -1f);
        float speed;
        boolean active;
        long lastPushNs;                 // last kzf flag 8 (PushDir): the native "moving" flag (+0x38)
        float ramp;                      // +0xb0, 0..1
        float tUp = 0.3f, tDown = 0.3f;  // +0x7c TimeFromZeroToMaxSpeed, +0x80 TimeFromMaxToZeroSpeed
        final float[] fall = new float[1];   // vertical speed while airborne (native: gravity in the dynamics step)
        long moves, refused;   // [ai review 2026-10-23] diagnostics (AiProbe)
        final java.util.Map<String, Integer> why = new java.util.TreeMap<String, Integer>();
        // [dragon flight 2026-11-01] 3350 byv = "Controller Dragon" (SFAnimationDragonPhysicsController, used by the flying
        // monsters' enj and the swimming monsters' alp). Ours had no handler: the create went unanswered, the attach (3329)
        // failed, the Java never sent its waypoints, so every dragon hung where it spawned.
        boolean dragon;          // a 3350 controller (else a 3333 walk controller)
        SFGUID javaOwner;        // ada of the create (the Java enj / alp): receiver of the 5383 waypoint events
        Object[] waypoints;      // ldt[] (kq, Position, Direction, Speed) from flag 8
        int wp = -1;             // index of the waypoint being flown to
        boolean reached;         // arrived at waypoints[wp]: flying on along its Direction
        double reachedAt, lastNear; float bestDist = Float.MAX_VALUE;
        float radius = 5f;       // dqr (flag 16; dragons 30, swimmers 5): turn radius, m
        float hx = 0f, hy = 0f, hz = -1f;   // flight heading (world, unit)
        boolean headingKnown;
        int family = -1;         // -1 unknown, 1 flier, 0 not a flier
        long events;
    }
    private final Map<Long, Controller> controllers = new HashMap<Long, Controller>();
    private final Map<Long, Controller> attached = new HashMap<Long, Controller>();
    private double lastTick = -1;
    long steps, pushes;
    static final long MOVING_WINDOW_NS = Long.getLong("dfhost.walk.movingWindowMs", 120L).longValue() * 1000000L;
    WalkService(NativeServices services) { this.services = services; }

    boolean handle(Object request, NativeServices.Stat stat) {
        Object response;
        synchronized (this) { response = apply(request, stat); }
        if (response != null) services.sendResponse(response);
        return true;
    }

    private Object apply(Object req, NativeServices.Stat stat) {
        SFGUID target = (SFGUID)Refl.getOr(req, "bT", null);
        int result = NativeServices.SF_OK;
        if (Refl.getInt(req, "jsf") == 3350) {
            // [dragon flight 2026-11-01] native handler FUN_0133af.. (strings "Unable to create AnimationDragonPhysicsController"):
            // 1 create, 2 delete, 4 Active, 8 waypoints (dqq), 16 dqr (+0x5c), other flags store tuning values we do not use
            int flags = Refl.getInt(req, "dqp");
            Controller c = target == null ? null : controllers.get(target.getGUID());
            if ((flags & 1) != 0 && target != null) {
                c = new Controller(); c.guid = target; c.dragon = true; c.active = Refl.getBool(req, "V");
                c.javaOwner = (SFGUID) Refl.getOr(req, "ada", null);
                controllers.put(target.getGUID(), c);
                dragonCreated++;
            }
            if (c == null) result = NativeServices.SF_NOT_FOUND;
            else if ((flags & 2) != 0) {
                controllers.remove(target.getGUID());
                if (c.engine != null) attached.remove(c.engine.getGUID());
            } else {
                if ((flags & 4) != 0) c.active = Refl.getBool(req, "Active");
                if ((flags & 16) != 0) { float v = Refl.getFloat(req, "dqr"); if (v > 0) c.radius = v; }
                if ((flags & 8) != 0) {
                    Object q = Refl.getOr(req, "dqq", null);
                    if (q instanceof Object[] && ((Object[]) q).length > 0) {
                        c.waypoints = (Object[]) q; c.wp = 0; c.reached = false; c.bestDist = Float.MAX_VALUE; c.lastNear = -1;
                        SFGUID a = (SFGUID) Refl.getOr(req, "ada", null);
                        if (a != null) c.javaOwner = a;
                        dragonPaths++;
                    }
                }
            }
        } else if (Refl.getInt(req, "jsf") == 3333) {
            int flags = Refl.getInt(req, "kQO");
            Controller c = target == null ? null : controllers.get(target.getGUID());
            if ((flags & 1) != 0 && target != null) {
                c = new Controller(); c.guid = target; c.active = Refl.getBool(req, "V");
                controllers.put(target.getGUID(), c);
            }
            if (c == null) result = NativeServices.SF_NOT_FOUND;
            else if ((flags & 2) != 0) {
                controllers.remove(target.getGUID());
                if (c.engine != null) attached.remove(c.engine.getGUID());
            } else {
                if ((flags & 4) != 0) c.active = Refl.getBool(req, "Active");
                if ((flags & 8) != 0) {
                    SFVector3 d = (SFVector3)Refl.getOr(req, "kQP", null);
                    if (d != null) c.direction = new SFVector3(d);
                    c.lastPushNs = System.nanoTime();   // [native port] PushDir sets "moving"
                    pushes++;
                }
                if ((flags & 2048) != 0) { float v = Refl.getFloat(req, "elR"); if (v > 0) c.tUp = v; }    // [native port] TimeFromZeroToMaxSpeed
                if ((flags & 4096) != 0) { float v = Refl.getFloat(req, "elS"); if (v > 0) c.tDown = v; }  // [native port] TimeFromMaxToZeroSpeed
            }
        } else {
            int flags = Refl.getInt(req, "iQR");
            Controller c = target == null ? null : attached.get(target.getGUID());
            if ((flags & 8) != 0) {
                SFGUID id = (SFGUID)Refl.getOr(req, "iQX", null);
                c = id == null ? null : controllers.get(id.getGUID());
                if (c == null || services.sensors.objectByEngine(target) == null) result = NativeServices.SF_NOT_FOUND;
                else {
                    if (c.engine != null) attached.remove(c.engine.getGUID());
                    c.engine = target; attached.put(target.getGUID(), c);
                }
            }
            if ((flags & 2) != 0) {
                if (c == null) result = NativeServices.SF_NOT_FOUND;
                else c.speed = Math.max(0.1f, Math.min(25f, Refl.getFloat(req, "iQS")));   // [native port] clamp [0.1, 25]
            }
        }
        if (!Refl.getBool(req, "awP") && !(Refl.getBool(req, "jse") && result != 0)) { stat.ignored++; return null; }
        Object response = Refl.newInstance("cdg");
        Refl.set(response, "ada", Refl.getOr(req, "ada", null));
        Refl.set(response, "pt", Refl.getOr(req, "GUID", null));
        Refl.set(response, "ckF", target); Refl.set(response, "cW", result);
        stat.answered++; if (result != 0) stat.failed++;
        return response;
    }

    void tick(double now) {
        java.util.List<Object> out = null;
        synchronized (this) {
            long t0 = System.nanoTime();
            try { tick0(now); } finally { if (!attached.isEmpty()) services.sensors.walkBodies.tickTime(System.nanoTime() - t0); }   // [monstercollision] cost
            if (!pendingEvents.isEmpty()) { out = new java.util.ArrayList<Object>(pendingEvents); pendingEvents.clear(); }
        }
        if (out != null) for (Object r : out) services.sendResponse(r);   // [dragon flight] 5383 events outside the lock
    }
    private final java.util.List<Object> pendingEvents = new java.util.ArrayList<Object>();

    private void tick0(double now) {
        double dt = lastTick < 0 ? 0 : Math.max(0, Math.min(0.1, now - lastTick));
        lastTick = now;
        services.sensors.walkTickBegin(System.currentTimeMillis(), !attached.isEmpty());   // [monstercollision 2026-10-29] switches, body grid, probe ([walk bodies 2026-10-30] no grid without walkers)
        for (Iterator<Controller> it = attached.values().iterator(); it.hasNext();) {
            Controller c = it.next();
            if (services.sensors.objectByEngine(c.engine) == null) { it.remove(); c.engine = null; continue; }
            if (!c.active || dt <= 0) continue;
            if (c.dragon) { flyStep(c, now, (float) dt); continue; }
            // [native port] FUN_012d7d00: ramp up while PushDir keeps arriving (one per Java tick; MOVING_WINDOW covers the
            // 25 Hz jitter between the AI tick and this thread), ramp down otherwise, coasting along the last direction
            boolean moving = (System.nanoTime() - c.lastPushNs) < MOVING_WINDOW_NS
                    && (c.direction.x != 0f || c.direction.z != 0f);
            c.ramp += (float) (moving ? dt / c.tUp : -dt / c.tDown);
            if (c.ramp > 1f) c.ramp = 1f; else if (c.ramp < 0f) c.ramp = 0f;
            if (c.ramp <= 0f && c.fall[0] == 0f) continue;
            if (services.sensors.walk(c.engine, c.direction, c.speed * c.ramp * (float)dt, c.fall, (float) dt)) { steps++; c.moves++; } else { c.refused++; String w = services.sensors.lastRefusal; Integer k = c.why.get(w); c.why.put(w, k == null ? 1 : k + 1); }
        }
    }

    // ------------------------------------------------------------------ [dragon flight 2026-11-01]
    static final boolean SWIM = Boolean.parseBoolean(System.getProperty("dfhost.dragon.swim", "false"));   // alp swimmers: off (untested)
    static final float FLY_MAX_SPEED = Float.parseFloat(System.getProperty("dfhost.dragon.maxSpeed", "40"));
    static final double CARRY_ON_SEC = 5.0;   // after a waypoint: fly on along its Direction this long, then hold
    long dragonCreated, dragonPaths, dragonSteps, dragonEvents, dragonLandings;
    private int flyingFamily = Integer.MIN_VALUE;

    private boolean isFlier(SensorService.Obj o) {
        if (flyingFamily == Integer.MIN_VALUE) {
            DataFiles.TreeEntry e = null;
            try { e = services.data.treeEntry("r_Flying Monsters"); } catch (Throwable ignored) { }
            flyingFamily = e == null ? -1 : e.type;
        }
        int f = flyingFamily;
        return f >= 0 && (o.type == f || SensorService.isDescendant(o.type, f) || services.data.treeDescends(o.type, f));
    }

    /**
     * Kinematic stand-in for SFAnimationDragonPhysicsController (FUN_012d9ec0 flies an animation-driven spline through the
     * waypoints; not ported). The Java (cco / kam -> 4617 s_Fly config 64 -> enj.a(ldt[]) -> 3350 flag 8) hands one waypoint
     * {Position, Direction, Speed}; the AI itself picks the next one once it is within 10 m (cco.ei), so the controller only
     * has to get there: fly towards Position at Speed, turning at most Speed / dqr rad/s (x3 when close, so a point inside
     * the turn circle is not orbited forever), never below the terrain / water surface; on arrival send 5383 ced
     * {dAk 1, dAl kq} (enj.a(ced)) and fly on along Direction for CARRY_ON_SEC, then hold. Speed 0 = hover.
     */
    private void flyStep(Controller c, double now, float dt) {
        SensorService.Obj o = services.sensors.objectByEngine(c.engine);
        if (o == null) return;
        if (c.family < 0) c.family = isFlier(o) ? 1 : 0;
        if (c.family == 0 && !SWIM) return;
        if (c.waypoints == null || c.wp < 0 || c.wp >= c.waypoints.length) return;
        Object w = c.waypoints[c.wp];
        SFVector3 p = (SFVector3) Refl.getOr(w, "Position", null);
        SFVector3 dir = (SFVector3) Refl.getOr(w, "Direction", null);
        float speed = Math.max(0f, Math.min(FLY_MAX_SPEED, Refl.getFloat(w, "Speed")));
        if (p == null || speed < 0.01f) return;
        if (!c.headingKnown) {
            double yaw = Math.atan2(2 * (o.qx * o.qz + o.qw * o.qy), 1 - 2 * (o.qx * o.qx + o.qy * o.qy));
            c.hx = (float) -Math.sin(yaw); c.hy = 0f; c.hz = (float) -Math.cos(yaw); c.headingKnown = true;
        }
        float dx = p.x - o.x, dy = p.y - o.y, dz = p.z - o.z;
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float step = speed * dt;
        if (!c.reached && dist <= Math.max(2f, 1.5f * step)) {
            c.reached = true; c.reachedAt = now;
            sendWaypointEvent(c, Refl.getInt(w, "kq"));
            for (int i = 0; i < c.waypoints.length; i++)   // enj.a(ced): the next one is kq + 1, when the Java sent several
                if (Refl.getInt(c.waypoints[i], "kq") == Refl.getInt(w, "kq") + 1) { c.wp = i; c.reached = false; c.bestDist = Float.MAX_VALUE; break; }
        }
        float tx, ty, tz;
        if (!c.reached) { tx = dx / Math.max(dist, 1e-4f); ty = dy / Math.max(dist, 1e-4f); tz = dz / Math.max(dist, 1e-4f); }
        else {
            if (now - c.reachedAt > CARRY_ON_SEC) return;   // hold until the Java sends the next waypoint
            float dl = dir == null ? 0f : (float) Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
            if (dl > 1e-4f) { tx = dir.x / dl; ty = dir.y / dl; tz = dir.z / dl; } else { tx = c.hx; ty = 0f; tz = c.hz; }
        }
        // turn the heading towards (tx, ty, tz) by at most omega * dt (slerp)
        float boost = !c.reached && dist < 2.5f * c.radius ? 3f : 1f;
        double maxTurn = speed / Math.max(1f, c.radius) * boost * dt;
        double cos = Math.max(-1.0, Math.min(1.0, c.hx * tx + c.hy * ty + c.hz * tz)), ang = Math.acos(cos);
        if (ang <= maxTurn || ang < 1e-4) { c.hx = tx; c.hy = ty; c.hz = tz; }
        else {
            double s = Math.sin(ang), a = Math.sin(ang - maxTurn) / s, b = Math.sin(maxTurn) / s;
            if (s < 1e-3) { a = 0; b = 1; }   // opposite: turn through the side
            float nx = (float) (a * c.hx + b * tx), ny = (float) (a * c.hy + b * ty), nz = (float) (a * c.hz + b * tz);
            if (s < 1e-3) { nx = c.hx * 0.7f - c.hz * 0.7f; nz = c.hz * 0.7f + c.hx * 0.7f; ny = c.hy; }
            float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l > 1e-5f) { c.hx = nx / l; c.hy = ny / l; c.hz = nz / l; }
        }
        float nx = o.x + c.hx * step, ny = o.y + c.hy * step, nz = o.z + c.hz * step;
        float floor = Ground.terrainHeight(nx, nz);
        float liq = Ground.liquidHeight(nx, nz);
        if (!Float.isNaN(liq) && (Float.isNaN(floor) || liq > floor)) floor = liq;
        if (!Float.isNaN(floor) && ny < floor) { ny = floor; if (o.y > floor + 0.05f) dragonLandings++; if (c.hy < 0) c.hy = 0f; }
        boolean turn = c.hx * c.hx + c.hz * c.hz > 0.0025f;
        if (services.sensors.flyMove(c.engine, nx, ny, nz, Math.atan2(-c.hx, -c.hz), turn)) { c.moves++; dragonSteps++; } else c.refused++;
    }

    private void sendWaypointEvent(Controller c, int kq) {
        if (c.javaOwner == null || Refl.cls("ced") == null) return;
        Object r = Refl.newInstance("ced");
        Refl.set(r, "ada", c.javaOwner);
        Refl.set(r, "ckF", c.guid);
        Refl.set(r, "cW", NativeServices.SF_OK);
        Refl.set(r, "dAk", 1);
        Refl.set(r, "dAl", kq);
        c.events++; dragonEvents++;
        pendingEvents.add(r);
    }

    /** [ai review 2026-10-23] TEST diagnostics: the walk controller of a monster session object space. */
    synchronized String describe(int objectSpace) {
        for (Controller c : controllers.values()) {
            if (c.guid == null || c.guid.getObjectSpaceGUID() != objectSpace) continue;
            return String.format(java.util.Locale.ROOT, "walk[active=%s speed=%.1f ramp=%.2f dir=%.2f,%.2f attached=%s moves=%d refused=%d why=%s]", c.active, c.speed, c.ramp,
                    c.direction.x, c.direction.z, c.engine != null, c.moves, c.refused, c.why.toString().replace(" ", ""));
        }
        return "walk[none]";
    }

    synchronized String report() { return "walk: controllers=" + controllers.size() + " attached=" + attached.size() + " steps=" + steps + " pushes=" + pushes
            + " | dragon: created=" + dragonCreated + " paths=" + dragonPaths + " steps=" + dragonSteps + " events=" + dragonEvents + " groundHits=" + dragonLandings
            + "\n   " + services.sensors.walkBodies.report(); }   // [monstercollision 2026-10-29]
}
