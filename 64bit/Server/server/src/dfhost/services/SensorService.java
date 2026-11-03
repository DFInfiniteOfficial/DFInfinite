package dfhost.services;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Emulation of the native Engine's sensor manager (SFSensorManager.cpp / SFSensorRequestManager.cpp in
 * sfmiddleware.dll) for the SFRequestBase family 512 (jad.jsf high byte 0x200, "Unknown Sensor Request: " at
 * FUN_0130b960, dispatch on the proxy id of the request object).
 *
 * In the real cluster ten native Engine nodes held the scene graph; a GameLogic / AI node sent its sensor
 * requests there and received typed SFResponseBase objects back through SFJNStub.recvResponses(). Our host has no
 * Engine, so this class keeps its own spatial index of the engine objects it learns about and produces the same
 * responses:
 *
 *   request                                  response(s)                        Java consumers
 *   534 fkv  static sphere sensor (ggh, wC)  512 fwe receipt (ckF = sensor GUID) eal SFAISpawnpoint, ahv SFAIGuardTower, ibv
 *   533 elo  sphere attached to object dzd   then 532 kqf entered/left deltas    emw SFWildlifeProximitySensor, kcp
 *   532 geb  static area-of-interest sensor  512 fwe receipt, 530 fif (outer     idi SFEngineAOI (hsl static, icr attached) ->
 *   531 eij  AOI attached to object dzd      radius deltas), 531 joe (inner)     lfu SFAreaOfInterestNew; jvv; eka
 *   535 agc  delete sensor (ab)              512 fwe receipt; 535 cxy with the   idi, eal, ahv, emw, kcp, eka, cdd, fob
 *                                            lost contents when aqi is set
 *   540 hqy  modify radii (ab)               512 fwe receipt                     idi.hL/hM, eal
 *   541 jlc  move static sensor (ab, gmY)    512 fwe receipt                     hsl.ci, eal
 *   other 512.x (kef 517 positional report, diu 519, mt 521, ela 522, fai 523, pd 524 area load, ...)
 *            -> RequestService generic receipt (no scene model behind them yet; counted in the report)
 *
 * Receipt rule (FUN_0130b860, the common tail of every sensor handler): Receipt (awP) set -> always a fwe
 * (proxy 0xd0) with ada = request.ada, pt = request.GUID, ckF = the sensor GUID the handler produced
 * (manager+0x28), cW = handler result; ConditionalReceipt (jse) only -> fwe only when the result is not 0;
 * neither -> nothing. Sensor GUID: the request's ab, unless it is the placeholder the Java uses when it wants
 * the engine to assign one (SFGUID.DUMMY_GUID (1,1,1) by ahv/eka, bvd.cUz (100,666,666) by idi, null/0), in
 * which case a fresh GUID is assigned and handed back in the receipt's ckF (eal/ahv/idi/emw read it there).
 *
 * The index is fed by {@link NativeServices} from everything that crosses to native with a position: resource
 * assemble requests (adf / gws: engine GUID bT, owner ada / eQ, ObjectType, Position), object family 1024
 * (bog 1025 moves with cIB & 8, gng 1037 spawn moves, dyu 1026 removes), the client position stream
 * (20483 exx, see {@link #observeMessage}) and, when wired, the sendMCPosUpdates native. See
 * Source/notes/sensor_service_impl.md for the evidence and the gaps.
 *
 * Threading: the request handlers run on the game thread (inside SFJNStub.send, which holds the HostBridge class
 * lock). Sensor evaluation runs on a daemon thread at dfhost.services.sensorHz (default 20). Lock order: the
 * HostBridge lock is never taken while this object's lock is held - responses and log lines produced under the lock
 * go into an outbox that handle() / tick() flush after releasing it (the first version deadlocked the game thread:
 * sensor thread holding this lock -> enqueueResponse wants HostBridge; game thread holding HostBridge -> handle()
 * wants this lock).
 */
public final class SensorService {
    /**
     * Evaluation rate of the sensor thread (report sensors, walk controllers, sphere/AOI minimum). [smoothness 2026-10-21]
     * 25 Hz = the game's physics step clock (dgt.ab: (int)(TotalTime * 25)), so a positional report, hence the AI node's
     * exx and the GameLogic's multicast, lands in every 40 ms step; scheduled on fixed deadlines (FixedRate), not
     * sleep-then-work, which gave ~16 Hz (62 ms, steps advancing by 1 or 2) on the live AI node.
     */
    static final int SENSOR_HZ = Integer.getInteger("dfhost.services.sensorHz", 25);

    /** Fixed-rate deadline scheduler: awaitNext() sleeps until the next period boundary; far behind -> resync, no burst. */
    static final class FixedRate {
        final long periodNs;
        long next;
        long resyncs, late;
        FixedRate(int hz) { periodNs = 1000000000L / Math.max(1, hz); next = System.nanoTime() + periodNs; }
        /** Blocks until the next deadline; returns how late (ns, >= 0) the deadline was met. */
        long awaitNext() throws InterruptedException {
            long now = System.nanoTime();
            long wait = next - now;
            if (wait > 0) {
                Thread.sleep(wait / 1000000L, (int) (wait % 1000000L));
                now = System.nanoTime();
            } else if (-wait > 2 * periodNs) {
                resyncs++;                // the thread stalled (GC, lock): continue from now instead of a burst of catch-up ticks
                next = now;
            }
            long lateness = Math.max(0L, now - next);
            if (lateness > periodNs / 2) late++;
            next += periodNs;
            return lateness;
        }
    }
    private long schedTicks, schedTickNs, schedLateNs, schedReportTicks, schedReportNs = -1;
    private FixedRate sched;
    /** AOI sensors (geb/eij) carry no interval: the native manager checked them every run; we use this period. */
    static final double AOI_INTERVAL = Double.parseDouble(System.getProperty("dfhost.services.aoiIntervalSec", "0.2"));
    /** Metres an object must be beyond a radius before it is reported as left (avoids flicker on the border). */
    static final float HYSTERESIS = Float.parseFloat(System.getProperty("dfhost.services.sensorHysteresis", "2.0"));
    /** Native behaviour for an attached sensor whose object is unknown: SF_NOT_FOUND and no sensor. Default: create it dormant. */
    static final boolean STRICT_ATTACH = Boolean.getBoolean("dfhost.services.sensorStrictAttach");
    static final boolean LOG_AOI = Boolean.getBoolean("dfhost.services.logAoi");   // [performance 2026-10-24]
    static final int LOG_SENSORS = Integer.getInteger("dfhost.services.logSensors", 40);
    static final int LOG_DELTAS = Integer.getInteger("dfhost.services.logSensorDeltas", 60);
    /** TEST ONLY: after the first sphere sensor is created, drop N synthetic player objects inside it (see NativeServices). */
    static final int TEST_OBJECTS = Integer.getInteger("dfhost.services.testSensorObjects", 0);

    static final float CELL = 128f;
    static final int SENSOR_SPACE = 0xFFFFFF1;   // object space id of engine-assigned sensor GUIDs (ResourceService uses 0xFFFFFF0 for objects)

    // ------------------------------------------------------------------ index
    /** One engine object (scene-graph node) the Java has told the native side about. */
    static final class Obj {
        final SFGUID engine;        // bT / ckF: the engine GUID
        SFGUID owner;               // ada (requesting object) or eQ (OwnerGUID) of the create request: what the Java consumers key on
        SFGUID requester;
        boolean remoteReplica;
        boolean remoteDriven;      // local Java subscriber/GL copy, not the authority for outgoing engine moves
        long remoteSeenNs;
        String model;               // authored assemble XML (retained for collision queries)
        int type;                   // ObjectType / ResourceType (resource tree id, hsj)
        float x, y, z;
        float qx, qy, qz, qw = 1f;  // [pass 2] rotation quaternion (bog cym/cyn/cyo/cIF, exx/mcpos vX/vY/vZ/wa); identity until known
        long cell;
        boolean removed;
        boolean feedPending;        // [pass 2] a local move not yet forwarded to the other node hosts
        long feedNs;                // when the last ObjectMove for this object was sent
        float fx, fy, fz, fqx, fqy, fqz, fqw = 1f;   // what was sent last
        long[] spaceKeys = new long[0];   // bySpace keys this object is filed under (owner's space and the requester's space)
        Object walkShape; long walkShapeNs;   // [monstercollision 2026-10-29] WalkBodies' cached body cylinders
        // [security 2026-11-01, SEC-03] client position check: distance budget (m), when it was last topped up, the last server-side move
        // (bog / gng / follow / remote host: resets the budget), the last client report (resync after a teleport the index never saw)
        double moveBudget = -1; long budgetNs, serverMoveNs, refusedSinceNs, clientNs; float cx, cy, cz;
        Obj(SFGUID engine) { this.engine = engine; }
        SFVector3 pos() { return new SFVector3(x, y, z); }
        public String toString() { return "obj{engine=" + engine + " owner=" + owner + " type=" + type + " pos=[" + x + "," + y + "," + z + "]}"; }
    }

    private final Map<Long, Obj> byEngine = new HashMap<Long, Obj>();
    private final Map<Long, Obj> byOwner = new HashMap<Long, Obj>();
    /** (node, objectSpace) -> objects whose owner lives in that object space (a character's objects share its space M). */
    private final Map<Long, List<Obj>> bySpace = new HashMap<Long, List<Obj>>();
    private final Map<Long, List<Obj>> cells = new HashMap<Long, List<Obj>>();
    int aoiLogged = 0;
    long created, moved, removed, movesUnknown, removesUnknown, posMessages, posMessagesUnknown, mcUpdates;
    // [pass 2] cross-host move feed and positional report sensors
    long feedSent, feedFrames, feedSkippedRate, remoteMovesApplied, remoteMovesUnknown, remoteMovesRefused, reports;
    private final java.util.LinkedHashSet<Obj> pendingFeed = new java.util.LinkedHashSet<Obj>();
    private final List<Long> deletedFeed = new ArrayList<Long>();
    private long lastSnapshotNs;
    /** ObjectMove frames per object per second to the other node hosts (0 = feed off). */
    static final int FEED_HZ = Integer.getInteger("dfhost.services.moveFeedHz", 10);
    /** TEST ONLY: every second, move every object that has a positional report sensor by this many metres (+x), as if physics walked it. */
    static final float TEST_NUDGE = Float.parseFloat(System.getProperty("dfhost.services.testNudge", "0"));
    private double lastNudge = -1;
    private int nudgesLogged = 0;

    static long cellKey(float x, float z) {
        long cx = (long) Math.floor(x / CELL), cz = (long) Math.floor(z / CELL);
        return cellKey(cx, cz);
    }

    /**
     * [performance 2026-10-24, notes/performance.md] The cell key (cx << 32) ^ cz, multiplied by an odd constant: a bijection
     * on 64 bits, so every cell still has its own key, but Long.hashCode (high ^ low word) no longer collides for all
     * cells with the same cx ^ cz. Before, the cell map's buckets turned into red-black trees (HashMap$TreeNode.find was
     * the top frame of the live GL's sensor thread) and every lookup - 45,000 AOI sensors x 9 cells x 5 Hz - compared
     * Longs down a tree. Nothing iterates the cell map, so only the lookup cost changes.
     */
    static long cellKey(long cx, long cz) {
        return ((cx << 32) ^ (cz & 0xFFFFFFFFL)) * 0x9E3779B97F4A7C15L;
    }

    static long spaceKey(SFGUID g) { return ((long) g.getNodeID() << 32) | (g.getObjectSpaceGUID() & 0xFFFFFFFFL); }

    private void cellAdd(Obj o) {
        o.cell = cellKey(o.x, o.z);
        List<Obj> l = cells.get(o.cell);
        if (l == null) { l = new ArrayList<Obj>(4); cells.put(o.cell, l); }
        l.add(o);
    }

    private void cellRemove(Obj o) {
        List<Obj> l = cells.get(o.cell);
        if (l != null) { l.remove(o); if (l.isEmpty()) cells.remove(o.cell); }
    }

    /** [combat 2026-10-20] every indexed, live object within r (3D) of (x, y, z); used by the disc containment query. */
    synchronized List<Obj> objectsWithin(float x, float y, float z, float r) {
        List<Obj> out = new ArrayList<Obj>();
        long cx0 = (long) Math.floor((x - r) / CELL), cx1 = (long) Math.floor((x + r) / CELL);
        long cz0 = (long) Math.floor((z - r) / CELL), cz1 = (long) Math.floor((z + r) / CELL);
        float r2 = r * r;
        for (long cx = cx0; cx <= cx1; cx++) {
            for (long cz = cz0; cz <= cz1; cz++) {
                List<Obj> l = cells.get(cellKey(cx, cz));
                if (l == null) continue;
                for (Obj o : l) {
                    if (o.removed) continue;
                    // [audit 3 W1-G / L2-13, 2026-10-27] an object without a valid resource type (< 0) is never an answer to a line / disc /
                    // sphere query: the client's targeting (hiv.a(bxg)) rejects such a hit and spams its log ~270 lines/s
                    if (o.type < 0) continue;
                    float dx = o.x - x, dy = o.y - y, dz = o.z - z;
                    if (dx * dx + dy * dy + dz * dz <= r2) out.add(o);
                }
            }
        }
        return out;
    }

    /** [area spells 2026-10-22] The indexed record of an engine object or of an owner (physical object) GUID, or null. */
    synchronized Obj objectByEngineOrOwner(SFGUID g) {
        if (g == null) return null;
        Obj o = byEngine.get(g.getGUID());
        if (o == null) o = byOwner.get(g.getGUID());
        return o == null || o.removed ? null : o;
    }

    /** The indexed record of an engine object, or null. */
    synchronized Obj objectByEngine(SFGUID engine) {
        if (engine == null) return null;
        Obj o = byEngine.get(engine.getGUID());
        return o == null || o.removed ? null : o;
    }

    synchronized void objectModel(SFGUID engine, String model) {
        Obj o = objectByEngine(engine);
        if (o != null && model != null && model.length() > 0) o.model = model;
    }

    /** An engine object was created (resource assemble) at a position. A second create for the same engine GUID updates it. */
    public synchronized void objectCreated(SFGUID engine, SFGUID owner, SFGUID ownerGuid2, int type, SFVector3 pos) {
        if (engine == null) return;
        List<SFGUID> shadows = new ArrayList<SFGUID>();
        for (Obj candidate : byEngine.values()) if (candidate.remoteReplica && !candidate.engine.equals(engine)
                && candidate.engine.getObjectSpaceGUID() == engine.getObjectSpaceGUID()
                && candidate.engine.getObjectGUID() == engine.getObjectGUID()) shadows.add(candidate.engine);
        for (SFGUID shadow : shadows) objectRemoved(shadow);
        Obj o = byEngine.get(engine.getGUID());
        if (o == null) {
            o = new Obj(engine);
            byEngine.put(engine.getGUID(), o);
            created++;
        } else {
            cellRemove(o);
            if (o.owner != null) byOwner.remove(o.owner.getGUID());
            spaceRemove(o);
        }
        o.owner = ownerGuid2 != null && ownerGuid2.getGUID() != 0 ? ownerGuid2 : owner;
        o.requester = owner;
        o.remoteReplica = false;
        o.type = type;
        if (type < 0) {   // [audit 3 W1-G / L2-13] kept out of every query answer (objectsWithin); named once so the source object can be found
            invalidTypeObjects++;
            if (invalidTypeLogged.add(engine.getGUID()) && invalidTypeLogged.size() <= 200)
                log("sensors: object " + engine + " (owner " + o.owner + ") created with resource type " + type + " at " + pos + ": never answered in a line / disc / sphere query");
        }
        if (pos != null) { o.x = pos.x; o.y = pos.y; o.z = pos.z; }
        o.removed = false;
        if (o.owner != null) byOwner.put(o.owner.getGUID(), o);
        // [2026-10-20] file the object under the owner's object space AND the requester's (ada) object space: the client
        // position stream (20483 exx) is addressed to the character's space, which is the requester's space for the
        // player's engine objects; before, a differing OwnerGUID left every player position update "unknown"
        java.util.LinkedHashSet<Long> keys = new java.util.LinkedHashSet<Long>();
        if (o.owner != null) keys.add(spaceKey(o.owner));
        if (owner != null) keys.add(spaceKey(owner));
        o.spaceKeys = new long[keys.size()];
        int ki = 0;
        for (Long k : keys) {
            o.spaceKeys[ki++] = k;
            List<Obj> l = bySpace.get(k);
            if (l == null) { l = new ArrayList<Obj>(2); bySpace.put(k, l); }
            l.add(o);
        }
        cellAdd(o);
    }

    private void spaceRemove(Obj o) {
        for (long k : o.spaceKeys) {
            List<Obj> l = bySpace.get(k);
            if (l != null) { l.remove(o); if (l.isEmpty()) bySpace.remove(k); }
        }
        o.spaceKeys = new long[0];
    }

    /** bog 1025 with the position flag, gng 1037, teleports: move an engine object. Unknown engine GUIDs are counted, not created. */
    public synchronized boolean objectMoved(SFGUID engine, float x, float y, float z) {
        if (engine == null) return false;
        Obj o = byEngine.get(engine.getGUID());
        if (o == null) { movesUnknown++; return false; }
        move(o, x, y, z);
        moved++;
        return true;
    }

    private void move(Obj o, float x, float y, float z) { move(o, x, y, z, true); }

    /** @param local the move originated on this host (Java bog/gng, client exx, position multicast): forward it to the other node hosts */
    private void move(Obj o, float x, float y, float z, boolean local) {
        if (!clientMoving) o.serverMoveNs = System.nanoTime();   // [security 2026-11-01] every non-client move is server-authorised
        long c = cellKey(x, z);
        if (c != o.cell) { cellRemove(o); o.x = x; o.y = y; o.z = z; cellAdd(o); }
        else { o.x = x; o.y = y; o.z = z; }
        if (local && !o.remoteDriven && !o.remoteReplica && FEED_HZ > 0) { o.feedPending = true; pendingFeed.add(o); }
        if (relations != null) relations.parentMoved(o.engine);   // [relations 2026-10-21] attached children (mount riders, ...) follow
    }

    private void rotate(Obj o, float qx, float qy, float qz, float qw, boolean local) {
        o.qx = qx; o.qy = qy; o.qz = qz; o.qw = qw;
        if (local && !o.remoteDriven && !o.remoteReplica && FEED_HZ > 0) { o.feedPending = true; pendingFeed.add(o); }
        if (relations != null) relations.parentMoved(o.engine);
    }

    /** [relations 2026-10-21] the relation table (RelationService) that keeps attached children at parent (+) delta; set by NativeServices. */
    volatile RelationService relations;

    /** bog 1025 with position and rotation (cIB & 8). */
    public synchronized boolean objectMoved(SFGUID engine, float x, float y, float z, float qx, float qy, float qz, float qw) {
        if (engine == null) return false;
        Obj o = byEngine.get(engine.getGUID());
        if (o == null) { movesUnknown++; return false; }
        move(o, x, y, z, true);
        rotate(o, qx, qy, qz, qw, true);
        moved++;
        return true;
    }

    /** [dragon flight 2026-11-01] one step of the dragon flight controller (WalkService, 3350 byv): position and yaw (Y-axis quaternion). */
    synchronized boolean flyMove(SFGUID engine, float x, float y, float z, double yaw, boolean turn) {
        Obj o = objectByEngine(engine);
        if (o == null || o.remoteReplica) return false;
        move(o, x, y, z, true);
        if (turn) rotate(o, 0f, (float) Math.sin(yaw / 2), 0f, (float) Math.cos(yaw / 2), true);
        moved++;
        return true;
    }

    /** bog 1025 with a rotation only (cIB & 32 / 64). */
    public synchronized boolean objectRotated(SFGUID engine, float qx, float qy, float qz, float qw) {
        if (engine == null) return false;
        Obj o = byEngine.get(engine.getGUID());
        if (o == null) return false;
        rotate(o, qx, qy, qz, qw, true);
        return true;
    }

    /** Walk-controller direction is in mesh-local coordinates (forward is -Z, fei.oC).
     * Use the actual quaternion, preserving speed and refusing unknown ground rather than falling through it. */
    /** [ai review 2026-10-23] why the last walk() returned false (diagnostics: WalkService / AiProbe). */
    volatile String lastRefusal = "";

    // [monstercollision 2026-10-29, notes/parity_monstercollision.md] body collision of the walker (WalkBodies): switches
    // -Ddfhost.walk.separation (monsters vs other monsters / players) and -Ddfhost.walk.bodySweep (the creature's own body vs
    // walls instead of two 0.4 m rays); both off = the old walker exactly.
    final WalkBodies walkBodies;

    /** Once per walk tick (WalkService.tick): test switch file, the body grid (separation / probe), the probe. */
    synchronized void walkTickBegin(long nowMs) { walkTickBegin(nowMs, true); }

    /** walkers = false: no walk controller is attached this tick, so no grid is needed (only the switch file is polled). */
    synchronized void walkTickBegin(long nowMs, boolean walkers) {
        WalkBodies wb = walkBodies;
        wb.pollSwitches(nowMs);
        // [walk bodies 2026-10-30] the grid also carries the dynamic structures the body sweep needs (gates, clan walls): build it
        // when either switch is on, and only on ticks that walk something
        if (!walkers || (!wb.separation && !wb.sweep && !wb.probe)) return;
        wb.gridClear();
        for (Obj o : byEngine.values()) wb.gridAdd(o);
        wb.maybeProbe(nowMs);
    }

    /** The free end of a walker's step: the old wall rays (Ground.walkStep) or WalkBodies (body vs bodies / walls). */
    private float[] freeStep(Obj o, float x1, float z1) {
        WalkBodies wb = walkBodies;
        if (!wb.active()) return Ground.walkStep(o.x, o.y, o.z, x1, z1);
        float[] f = wb.step(o, x1, z1);
        if (f == null && "body".equals(wb.lastHit)) wb.refusedBody++;
        return f;
    }

    synchronized boolean walk(SFGUID engine, SFVector3 direction, float distance) {
        return walk(engine, direction, distance, null, 0f);
    }

    /**
     * One walk-controller step. [ai review 2026-10-23, native port of SFWalkPhysicsController, notes/ai_review_2026-10-23.md 4]
     * <ul>
     * <li>direction: mesh-local, turned by the object's yaw only (FUN_012d7730: atan2 of the quaternion's forward; pitch and
     *     roll ignored);</li>
     * <li>walls: Ground.walkStep (two rays, slide) stands in for the native swept-shape response (FUN_0133d380);</li>
     * <li>slopes: speed x 1.0 up to 0.3 x the max slope, then down to x 0.7 at it uphill, mirrored up to x 1.3 downhill
     *     (FUN_013d4e40; max slope MAX_SLOPE_DEG, the body's value is not recovered, 60 deg = the NORMAL navmesh slope);</li>
     * <li>ground: snapped when within SNAP_DOWN (0.5 m, FUN_012d8130 sweeps 0.5 m down) below the feet or up to a step above;
     *     further down the walker is airborne and falls under gravity (fall[0] = vertical speed) with the horizontal fall
     *     steering capped at 2.0 m/s (FUN_012d7a80, FallSteeringMaxVelocity) until it lands. The old kinematic walker
     *     snapped up to 6 m down in one step.</li>
     * </ul>
     * fall == null keeps the old instant snap (tests).
     */
    synchronized boolean walk(SFGUID engine, SFVector3 direction, float distance, float[] fall, float dt) {
        Obj o = objectByEngine(engine);
        if (o == null || o.remoteReplica) { lastRefusal = "noobject"; return false; }
        boolean airborne = fall != null && fall[0] != 0f;
        float len = (float)Math.sqrt(direction.x * direction.x + direction.z * direction.z);
        if (!airborne && (len < 0.000001f || Float.isNaN(distance) || Float.isInfinite(distance))) { lastRefusal = "nodirection"; return false; }
        float dx = len < 1e-6f ? 0f : direction.x / Math.max(1f, len), dz = len < 1e-6f ? 0f : direction.z / Math.max(1f, len);
        double yaw = Math.atan2(2 * (o.qx * o.qz + o.qw * o.qy), 1 - 2 * (o.qx * o.qx + o.qy * o.qy));
        float cs = (float) Math.cos(yaw), sn = (float) Math.sin(yaw);
        float wx = cs * dx + sn * dz, wz = -sn * dx + cs * dz;
        if (airborne) distance = Math.min(Float.isNaN(distance) ? 0f : distance, FALL_STEER * dt);
        float x = o.x + wx * distance, z = o.z + wz * distance;
        // [pirate ships 2026-10-28] a walker on a pirate hull's deck walks on the deck (PirateDecks) and never steps off it
        if (!PirateDecks.decks.isEmpty()) {
            float[] dk = PirateDecks.step(o.type, o.x, o.y, o.z, x, z);
            if (dk != null) {
                if (fall != null) fall[0] = 0f;
                if (dk.length == 0) { lastRefusal = "deck"; return false; }
                move(o, dk[0], dk[1], dk[2], true); moved++;
                return true;
            }
        }
        // [static occlusion 2026-10-21] a wall of placed level geometry stops the step or slides it along the wall
        // (Ground.walkStep); static floors up to a step height above the feet (stairs, bridge decks) count as ground
        float[] free = distance > 0f ? freeStep(o, x, z) : null;
        if (distance > 0f && free == null) { lastRefusal = walkBodies.active() && "body".equals(walkBodies.lastHit) ? "body" : "wall"; if (!airborne) return false; }
        if (free != null) { x = free[0]; z = free[1]; } else { x = o.x; z = o.z; }
        float y = Ground.walkGround(x, z, o.y);   // [ai review 2026-10-23] steep faces / kit cracks count as ground
        if (Float.isNaN(y)) { lastRefusal = "noground"; return false; }
        // [walk bodies 2026-10-30] a land walker never steps into water deeper than its own swim depth (WalkBodies.waterLimit:
        // the original navmesh never led a land monster there and it had no swim mode); walking out of deep water stays allowed
        if (!airborne && distance > 0f && tooDeep(o, x, z, y)) { walkBodies.refusedWater++; lastRefusal = "water"; return false; }
        if (fall != null) {
            if (airborne || o.y - y > SNAP_DOWN) {
                // [native port] airborne: gravity until the ground is reached
                fall[0] -= GRAVITY * dt;
                float ny = o.y + fall[0] * dt;
                if (ny <= y) { ny = y; fall[0] = 0f; landings++; } else if (!airborne) falls++;
                move(o, x, ny, z, true); moved++;
                return true;
            }
            // [native port] slope speed factor (FUN_013d4e40) over the step
            float h = (float) Math.hypot(x - o.x, z - o.z);
            if (h > 1e-4f) {
                double pitch = Math.atan2(y - o.y, Math.max(h, 0.25f)), max = Math.toRadians(MAX_SLOPE_DEG), a = Math.abs(pitch);
                float f = 1f;
                if (a > 0.3 * max) f = (float) (1.0 - 0.3 * Math.min(1.0, (a - 0.3 * max) / (0.7 * max)));
                if (pitch < 0) f = 2f - f;
                if (f != 1f) {
                    float sx = o.x + (x - o.x) * f, sz = o.z + (z - o.z) * f;
                    float[] free2 = freeStep(o, sx, sz);
                    float y2 = free2 == null ? Float.NaN : Ground.walkGround(free2[0], free2[1], o.y);
                    if (!Float.isNaN(y2) && o.y - y2 <= SNAP_DOWN && !tooDeep(o, free2[0], free2[1], y2)) { x = free2[0]; z = free2[1]; y = y2; }
                }
            }
        }
        // [ai review 2026-10-23] optional (off by default since the native port): refuse steps off a ledge
        if (Ground.MAX_DROP > 0f && o.y - y > Ground.MAX_DROP) {
            float here = Ground.walkGround(o.x, o.z, o.y);
            if (!Float.isNaN(here) && o.y - here <= Ground.MAX_DROP && here - y > Ground.MAX_DROP) { Ground.walkLedge++; lastRefusal = "ledge"; return false; }
        }
        move(o, x, y, z, true); moved++;
        return true;
    }

    /** [walk bodies 2026-10-30] would a land walker stand in water deeper than its swim depth at (x, y = ground, z), deeper than
     *  where it stands now? (WalkBodies.waterLimit; NaN limit = a swimmer / floater / flier: never.) */
    private boolean tooDeep(Obj o, float x, float z, float y) {
        if (!walkBodies.waterWall) return false;
        float lim = walkBodies.waterLimit(o);
        if (Float.isNaN(lim)) return false;
        float wl = Ground.liquidHeight(x, z);
        if (Float.isNaN(wl) || wl - y <= lim) return false;
        float hl = Ground.liquidHeight(o.x, o.z);
        float here = Float.isNaN(hl) ? 0f : hl - o.y;
        return wl - y > here + 0.01f;
    }

    /** [pirate ships 2026-10-28] every AI-owned object inside a pirate hull's footprint moves and turns with the hull; the captain is held at the helm while the ship sails. */
    void carryDecks() {
        List<float[]> plan = PirateDecks.carryPlan();
        if (plan.isEmpty()) return;
        synchronized (this) {
            for (float[] c : plan) {
                float dyaw = c[8] - c[4];
                boolean moved = c[1] != c[5] || c[3] != c[7] || dyaw != 0f || c[2] != c[6];
                int inside = 0, remote = 0; String sample = "";
                for (Obj o : new ArrayList<Obj>(byEngine.values())) {
                    if (o.removed) continue;
                    if (o.y < c[2] - 8f || o.y > c[2] + 30f) continue;
                    float[] l = PirateDecks.toLocal(c[1], c[3], c[4], o.x, o.z);
                    if (l[0] < c[9] - 0.5f || l[0] > c[10] + 0.5f || l[1] < c[11] - 0.5f || l[1] > c[12] + 0.5f) continue;
                    if (o.remoteReplica || o.remoteDriven) { remote++; continue; }
                    inside++;
                    if (sample.length() == 0) sample = o.engine + " type " + o.type + " local " + PirateDecks.f(l[0]) + "," + PirateDecks.f(o.y - c[2]) + "," + PirateDecks.f(l[1]);
                    boolean pin = c[14] > 0f && o.type != 0 && o.type == (int) c[13];
                    if (!moved && !pin) continue;
                    float lx = pin ? c[15] : l[0], lz = pin ? c[17] : l[1], ly = pin ? c[16] + 0.05f : o.y - c[2];
                    float[] w = PirateDecks.toWorld(c[5], c[7], c[8], lx, lz);
                    float ny = c[6] + ly;
                    if (pin && !moved && Math.abs(w[0] - o.x) < 0.05f && Math.abs(w[1] - o.z) < 0.05f && Math.abs(ny - o.y) < 0.05f) continue;
                    move(o, w[0], ny, w[1], true);
                    if (pin) {   // face the bow
                        rotate(o, 0f, (float) Math.sin(c[8] / 2f), 0f, (float) Math.cos(c[8] / 2f), true);
                    } else if (dyaw != 0f) {
                        float sy = (float) Math.sin(dyaw / 2f), cw = (float) Math.cos(dyaw / 2f);
                        // (0, sy, 0, cw) * q
                        float nx = cw * o.qx + sy * o.qz, nyq = cw * o.qy + sy * o.qw, nz = cw * o.qz - sy * o.qx, nw = cw * o.qw - sy * o.qy;
                        rotate(o, nx, nyq, nz, nw, true);
                    }
                    PirateDecks.carried++;
                }
                long now = System.nanoTime();
                if (now > PirateDecks.nextCarryLog) {
                    PirateDecks.nextCarryLog = now + 10000000000L;
                    PirateDecks.log("carry deck " + (int) c[0] + ": pose " + PirateDecks.f(c[5]) + "," + PirateDecks.f(c[7]) + " yaw " + PirateDecks.f((float) Math.toDegrees(c[8]))
                            + ", on deck " + inside + " local + " + remote + " remote objects; e.g. " + sample + "; carried total " + PirateDecks.carried);
                }
            }
        }
    }

    /** [pirate ships 2026-10-28] the static sphere sensors (spawn areas) of one spawnpoint move to (x, y, z). */
    synchronized void moveSensorsOf(SFGUID ada, float x, float y, float z) {
        if (ada == null) return;
        for (Sensor s : sensors.values()) {
            if (s.ada == null || s.attached != null || s.attachedGuid != null || s.kind != SPHERE || !s.ada.equals(ada)) continue;
            s.x = x; s.y = y; s.z = z;
        }
    }

    /** [ai review 2026-10-23, native port] walker constants (see walk). */
    static final float SNAP_DOWN = Float.parseFloat(System.getProperty("dfhost.walk.snapDown", "0.5"));
    static final float GRAVITY = 9.81f, FALL_STEER = 2.0f;
    static final float MAX_SLOPE_DEG = Float.parseFloat(System.getProperty("dfhost.walk.maxSlopeDeg", "60"));
    long falls, landings;

    /**
     * [pass 2] A move another node host applied to one of its engine objects (ObjectMove frame). The engine GUID is
     * looked up as sent, then with our own node id (a monster's mesh is (400,os,10003) on the AI node and (300,os,10003)
     * here). Not forwarded again (no ping-pong).
     */
    public synchronized void objectMovedRemote(long engineGuid, float x, float y, float z, float qx, float qy, float qz, float qw) {
        Obj o = byEngine.get(engineGuid);
        if (o == null) {
            SFGUID g = new SFGUID(engineGuid);
            o = byEngine.get(new SFGUID(NativeServices.OWN_NODE, g.getObjectSpaceGUID(), g.getObjectGUID()).getGUID());
        }
        if (o == null) { remoteMovesUnknown++; return; }
        int sourceNode = new SFGUID(engineGuid).getNodeID();
        // GL echoes the AI's exx into its own mesh through bog. Never let that delayed copy rewind an AI-owned mesh.
        // [monster combat polish 2026-10-21] ...but a PLAYER's objects (character object space 50000..1099999) are never
        // AI-owned: the AI's locally assembled subscriber copy of a player's mesh has no other position source here (the
        // 11079 jwu stream only marks it remote-driven), so refusing the GL's moves froze every player where the AI first
        // saw him (measured: AI index 37-72 m off a player who stood 20 m from the archer; notes/monster_combat_polish.md).
        int os = o.engine == null ? 0 : o.engine.getObjectSpaceGUID();
        boolean playerSpace = os >= 50000 && os < 1100000;
        if (!o.remoteReplica && !playerSpace && NativeServices.OWN_NODE >= 400 && NativeServices.OWN_NODE < 500
                && sourceNode >= 300 && sourceNode < 400) { remoteMovesRefused++; return; }
        if (o.remoteReplica) o.remoteSeenNs = System.nanoTime();
        o.remoteDriven = true; pendingFeed.remove(o); o.feedPending = false;
        if (o.x != x || o.y != y || o.z != z) move(o, x, y, z, false);
        rotate(o, qx, qy, qz, qw, false);
        remoteMovesApplied++; moved++;
    }

    /** Metadata introduces players to AI sensors. Snapshots never overwrite a locally assembled mesh. */
    public synchronized void objectStateRemote(long engineGuid, byte[] payload) {
        Obj exact = byEngine.get(engineGuid);
        if (payload.length == 0) {
            if (exact != null && exact.remoteReplica) objectRemoved(exact.engine);
            return;
        }
        float[] f = dfhost.cluster.ObjectState.transform(payload);
        SFGUID g = new SFGUID(engineGuid);
        Obj local = byEngine.get(new SFGUID(NativeServices.OWN_NODE, g.getObjectSpaceGUID(), g.getObjectGUID()).getGUID());
        if ((exact != null && !exact.remoteReplica) || (local != null && !local.remoteReplica)) {
            // The AI owns simulated monster transforms. Recover their latest pose after a missed move or late assembly.
            if (g.getNodeID() >= 400 && g.getNodeID() < 500 && NativeServices.OWN_NODE >= 300 && NativeServices.OWN_NODE < 400)
                objectMovedRemote(engineGuid, f[0], f[1], f[2], f[3], f[4], f[5], f[6]);
            return;
        }
        if (exact == null) {
            objectCreated(g, new SFGUID(dfhost.cluster.ObjectState.getLong(payload, 8)),
                    new SFGUID(dfhost.cluster.ObjectState.getLong(payload, 0)), dfhost.cluster.ObjectState.resourceType(payload),
                    new SFVector3(f[0], f[1], f[2]));
            exact = byEngine.get(engineGuid);
            exact.remoteReplica = true;
        }
        move(exact, f[0], f[1], f[2], false);
        rotate(exact, f[3], f[4], f[5], f[6], false);
        exact.remoteSeenNs = System.nanoTime();
    }

    /** Periodic full metadata refresh also repairs late joins/reconnects; replicas are never reflected back. */
    synchronized List<Object[]> snapshotFeed(long ns) {
        List<Object[]> out = new ArrayList<Object[]>();
        for (Long g : deletedFeed) out.add(new Object[] {g, new byte[0]});
        deletedFeed.clear();
        if (ns - lastSnapshotNs < 2000000000L) return out;
        lastSnapshotNs = ns;
        for (Obj o : byEngine.values()) if (!o.remoteReplica && !o.remoteDriven && !o.removed) {
            out.add(new Object[] {Long.valueOf(o.engine.getGUID()), dfhost.cluster.ObjectState.encode(
                    ownerOf(o).getGUID(), o.requester == null ? ownerOf(o).getGUID() : o.requester.getGUID(), o.type,
                    new float[] {o.x, o.y, o.z, o.qx, o.qy, o.qz, o.qw})});
        }
        return out;
    }

    /** [pass 2] Under the lock: the ObjectMove frames due now (rate-limited per object, unchanged transforms skipped). */
    private synchronized List<Object[]> drainFeed(long nowNs) {
        if (pendingFeed.isEmpty()) return null;
        List<Object[]> out = new ArrayList<Object[]>();
        long minGap = 1000000000L / Math.max(1, FEED_HZ);
        for (Iterator<Obj> it = pendingFeed.iterator(); it.hasNext();) {
            Obj o = it.next();
            if (o.removed) { it.remove(); o.feedPending = false; continue; }
            if (nowNs != Long.MAX_VALUE && nowNs - o.feedNs < minGap) { feedSkippedRate++; continue; }
            it.remove(); o.feedPending = false;
            if (o.x == o.fx && o.y == o.fy && o.z == o.fz && o.qx == o.fqx && o.qy == o.fqy && o.qz == o.fqz && o.qw == o.fqw) continue;
            o.feedNs = nowNs == Long.MAX_VALUE ? 0 : nowNs; o.fx = o.x; o.fy = o.y; o.fz = o.z; o.fqx = o.qx; o.fqy = o.qy; o.fqz = o.qz; o.fqw = o.qw;
            out.add(new Object[] { Long.valueOf(o.engine.getGUID()), dfhost.cluster.ObjectMove.encode(o.x, o.y, o.z, o.qx, o.qy, o.qz, o.qw) });
        }
        return out;
    }

    /** [pass 2] Outside the lock (the Router may log through HostBridge): send the due ObjectMove frames to every feed node. */
    private void flushFeed() {
        if (FEED_HZ <= 0) return;
        dfhost.cluster.Router r = dfhost.HostBridge.routerIfAny();
        if (r == null) return;
        List<Integer> nodes = r.feedNodes();
        if (nodes.isEmpty()) return;
        for (Object[] f : snapshotFeed(System.nanoTime())) for (Integer n : nodes)
            r.sendFrame(dfhost.cluster.ObjectState.TYPE, ((Long)f[0]).longValue(), new SFGUID(n.intValue(), 0, 0).getGUID(), (byte[])f[1]);
        List<Object[]> due = drainFeed(System.nanoTime());
        if (due == null || due.isEmpty()) return;
        int sent = 0;
        for (Object[] f : due) {
            long engine = ((Long) f[0]).longValue();
            for (Integer n : nodes) {
                if (r.sendFrame(dfhost.cluster.ObjectMove.TYPE, engine, new SFGUID(n.intValue(), 0, 0).getGUID(), (byte[]) f[1])) sent++;
            }
        }
        synchronized (this) { feedFrames += due.size(); feedSent += sent; }
    }

    synchronized int testPendingFeed() { return pendingFeed.size(); }

    /** For tests: the ObjectMove payloads due now (rate limit ignored), without sending them. */
    List<Object[]> testDrainFeed() { return drainFeed(Long.MAX_VALUE); }

    /** Position of every engine object owned from object space (node, os): the client's 20483 exx stream is addressed per character. */
    public synchronized int objectsMovedInSpace(int node, int objectSpace, float x, float y, float z) {
        List<Obj> l = bySpace.get(((long) node << 32) | (objectSpace & 0xFFFFFFFFL));
        if (l == null) return 0;
        for (Obj o : l) move(o, x, y, z);
        moved += l.size();
        return l.size();
    }

    /** dyu 1026: the engine object is gone; sensors attached to it stop, sensors containing it report it as left. */
    public synchronized void objectRemoved(SFGUID engine) {
        if (engine == null) return;
        Obj o = byEngine.remove(engine.getGUID());
        if (o == null) { removesUnknown++; return; }
        o.removed = true;
        pendingFeed.remove(o);
        if (!o.remoteReplica) deletedFeed.add(Long.valueOf(engine.getGUID()));
        cellRemove(o);
        if (o.owner != null) byOwner.remove(o.owner.getGUID());
        spaceRemove(o);
        removed++;
        for (Sensor s : sensors.values()) if (s.attached == o) { s.attached = null; s.detached = true; }
    }

    public synchronized int objectCount() { return byEngine.size(); }
    public synchronized Obj find(SFGUID engine) { return engine == null ? null : byEngine.get(engine.getGUID()); }

    /** All live objects within radius of (x,y,z), excluding {@code self}. */
    private List<Obj> query(float x, float y, float z, float radius, Obj self, List<Obj> out) {
        out.clear();
        int cx0 = (int) Math.floor((x - radius) / CELL), cx1 = (int) Math.floor((x + radius) / CELL);
        int cz0 = (int) Math.floor((z - radius) / CELL), cz1 = (int) Math.floor((z + radius) / CELL);
        float r2 = radius * radius;
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                List<Obj> l = cells.get(cellKey((long) cx, (long) cz));
                if (l == null) continue;
                for (int i = 0; i < l.size(); i++) {
                    Obj o = l.get(i);
                    if (o == self || o.removed) continue;
                    float dx = o.x - x, dy = o.y - y, dz = o.z - z;
                    if (dx * dx + dy * dy + dz * dz <= r2) out.add(o);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ sensors
    static final int SPHERE = 1, AOI = 2, REPORT = 3;

    static final class Sensor {
        final SFGUID guid;          // what the Java knows the sensor as (ab, or engine-assigned)
        final int kind;             // SPHERE (fkv/elo -> kqf) or AOI (geb/eij -> fif/joe)
        final int requestType;      // jsf of the creating request
        final SFGUID ada;           // requesting object: every notification is routed to it
        final SFGUID createRequest; // pt of every notification
        float x, y, z;              // centre (static) or last known centre (attached)
        Obj attached;               // elo / eij: the engine object the sensor follows
        SFGUID attachedGuid;
        boolean detached;           // attached object removed: sensor dormant
        float radius;               // sphere: wC
        float inner, outer;         // AOI: InnerRadius / OuterRadius
        int maskInner, maskOuter;   // AOI: hKE / hKF (object category masks; recorded, not applied)
        int[] typeFilter;           // wI: resource types (or descendants) to report; empty = everything
        int maxObjects;             // wG: -1 = unlimited (reading inferred)
        boolean reportEnter, reportLeave;   // wD / wE (reading inferred)
        double interval, next;
        final Map<Long, Obj> inside = new LinkedHashMap<Long, Obj>();      // sphere contents / AOI outer set
        final Map<Long, Obj> insideInner = new LinkedHashMap<Long, Obj>(); // AOI inner set
        int notifications, enteredTotal, leftTotal;
        boolean initialReported;
        // [pass 2] positional report sensor (517 kef -> 516 dit): izh / bds / fir on an engine object
        float posDelta;             // hBu: report when the object moved further than this (0 = any change)
        float timeDelta;            // hBv: also report when this many seconds passed since the last report (0 = never by time)
        int window;                 // aJg: outstanding (unacknowledged) reports allowed; the Java acks each with kmQ & 4
        int counter;                // outstanding reports (dit.Vs = value after the report)
        int reportFlags;            // kmR: 1 position, 2 rotation
        int kmT; float kmU;         // recorded, meaning unknown
        float rx, ry, rz, rqx, rqy, rqz, rqw = 1f;   // last reported transform
        double lastReport = -1;
        int reports;

        Sensor(SFGUID guid, int kind, int requestType, SFGUID ada, SFGUID createRequest) {
            this.guid = guid; this.kind = kind; this.requestType = requestType; this.ada = ada; this.createRequest = createRequest;
        }

        boolean centre(float[] out) {
            if (attached != null) { if (attached.removed) return false; x = attached.x; y = attached.y; z = attached.z; }
            else if (attachedGuid != null) return false;   // attached sensor whose object we have not seen yet
            out[0] = x; out[1] = y; out[2] = z;
            return true;
        }

        public String toString() {
            if (kind == REPORT) return "report{" + guid + " ada=" + ada + " attached=" + attachedGuid + (attached == null ? " DORMANT" : "") + " posDelta=" + posDelta
                    + " timeDelta=" + timeDelta + " window=" + window + " outstanding=" + counter + " flags=" + reportFlags + " reports=" + reports + "}";
            return (kind == SPHERE ? "sphere" : "aoi") + "{" + guid + " req=" + requestType + " ada=" + ada
                    + (attachedGuid != null ? " attached=" + attachedGuid : " at=[" + x + "," + y + "," + z + "]")
                    + (kind == SPHERE ? " r=" + radius : " inner=" + inner + " outer=" + outer) + " every=" + interval + "s"
                    + (typeFilter != null && typeFilter.length > 0 ? " types=" + java.util.Arrays.toString(typeFilter) : "") + "}";
        }
    }

    private final Map<Long, Sensor> sensors = new LinkedHashMap<Long, Sensor>();
    /** Produced under the lock, emitted by flush() outside it (see the class comment on lock order). */
    private final List<Object> outbox = new ArrayList<Object>();
    private final List<String> logbox = new ArrayList<String>();
    private float[] pendingTest;
    private double testVerifyAt = -1, firstSensorAt = -1;
    private final NativeServices s;
    private int guidCounter = 0;
    int createdSensors, deletedSensors, modified, notFound, notifications, receipts, deferredToGeneric;
    private int loggedSensors, loggedDeltas;
    private double now;
    private final float[] c = new float[3];
    private final List<Obj> scratch = new ArrayList<Obj>(64);
    private Thread thread;
    private boolean testObjectsDropped;

    SensorService(NativeServices s, boolean startThread) {
        this.s = s;
        this.walkBodies = new WalkBodies(s);
        if (startThread) {
            thread = new Thread("dfhost-sensors") {
                @Override public void run() {
                    long t0 = System.nanoTime();
                    FixedRate rate = new FixedRate(SENSOR_HZ);
                    synchronized (SensorService.this) { sched = rate; }
                    while (true) {
                        long lateness;
                        try { lateness = rate.awaitNext(); } catch (InterruptedException e) { return; }
                        long start = System.nanoTime();
                        try { tick((start - t0) / 1e9); } catch (Throwable e) { NativeServices.log("sensors: tick threw " + e); }
                        synchronized (SensorService.this) { schedTicks++; schedTickNs += System.nanoTime() - start; schedLateNs += lateness; }
                    }
                }
            };
            thread.setDaemon(true);
            thread.start();
        }
    }

    /** True for the request types this class answers itself; the rest of family 512 gets the generic receipt. */
    static boolean handles(int jsf) {
        switch (jsf) { case 517: case 527: case 531: case 532: case 533: case 534: case 535: case 540: case 541: return true; default: return false; }
    }

    /** Entry point from NativeServices for every SFRequestBase of family 512. Returns true when consumed. */
    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "jsf");
        if (!handles(type)) {
            synchronized (this) { deferredToGeneric++; }
            return s.requests.handle(req, st);
        }
        boolean consumed;
        synchronized (this) { consumed = handleLocked(req, st, type); }
        flush();
        return consumed;
    }

    /**
     * TEST ONLY: 3 s after the first sensor appeared (the spawnpoints without a navmesh have self-destructed by then),
     * choose a live sphere sensor - a spawnpoint's (eal) if there is one, else the first - as the place where
     * testSensorObjects drops the synthetic players.
     */
    private void pickTestSensor() {
        testObjectsDropped = true;
        Sensor pick = null;
        for (Sensor sensor : sensors.values()) {
            if (sensor.kind != SPHERE || (sensor.attachedGuid != null && sensor.attached == null)) continue;
            if (pick == null) pick = sensor;
            try { Object o = lookup(sensor.ada); if (o != null && Refl.isA(o, "eal")) { pick = sensor; break; } } catch (Throwable ignored) { }
        }
        if (pick == null) { log("sensors: testSensorObjects: no live sphere sensor to drop the objects into"); return; }
        log("sensors: testSensorObjects: dropping into " + pick + " (requester class " + requesterClass(pick.ada) + ", " + sensors.size() + " sensors live)");
        pendingTest = new float[] { pick.x, pick.y, pick.z, pick.radius };
    }

    /** Emit what the locked code produced: responses to the sink, lines to the log, the test objects. Never under the lock. */
    private void flush() {
        List<Object> out;
        List<String> logs;
        float[] test;
        synchronized (this) {
            if (outbox.isEmpty() && logbox.isEmpty() && pendingTest == null) return;
            out = new ArrayList<Object>(outbox); outbox.clear();
            logs = new ArrayList<String>(logbox); logbox.clear();
            test = pendingTest; pendingTest = null;
        }
        for (String l : logs) NativeServices.log(l);
        for (Object r : out) s.sendResponse(r);
        if (test != null) { s.testSensorObjects(test[0], test[1], test[2], test[3]); synchronized (this) { testVerifyAt = now + 4.0; } }
    }

    private void log(String line) { logbox.add(line); }
    /** [audit 3 W1-G] objects created with a resource type < 0 (counter, and the engine GUIDs already logged). */
    long invalidTypeObjects;
    private final java.util.Set<Long> invalidTypeLogged = new java.util.HashSet<Long>();
    synchronized long testInvalidTypeObjects() { return invalidTypeObjects; }

    private boolean handleLocked(Object req, NativeServices.Stat st, int type) {
        SFGUID ada = (SFGUID) Refl.getOr(req, "ada", null);
        SFGUID reqGuid = (SFGUID) Refl.getOr(req, "GUID", null);
        SFGUID ab = (SFGUID) Refl.getOr(req, "ab", null);
        int result = NativeServices.SF_OK;
        SFGUID sensorGuid = null;
        Sensor sensor;
        switch (type) {
            case 534:   // fkv: static sphere sensor (FUN_0130c800 -> FUN_01274cd0 SFSphereSensor)
            case 533: { // elo: sphere sensor attached to engine object dzd (FUN_0130c4d0)
                sensorGuid = sensorGuid(ab, ada);
                sensor = new Sensor(sensorGuid, SPHERE, type, ada, reqGuid);
                sensor.radius = Refl.getFloat(req, "wC");
                sensor.interval = Math.max(Refl.getFloat(req, "wB"), 1.0 / SENSOR_HZ);
                sensor.typeFilter = (int[]) Refl.getOr(req, "wI", null);
                sensor.maxObjects = Refl.getInt(req, "wG");
                sensor.reportEnter = Refl.getBool(req, "wD");
                sensor.reportLeave = Refl.getBool(req, "wE");
                SFVector3 off = (SFVector3) Refl.getOr(req, "wH", null);
                if (type == 534) {
                    SFVector3 p = (SFVector3) Refl.getOr(req, "ggh", null);
                    if (p != null) { sensor.x = p.x; sensor.y = p.y; sensor.z = p.z; }
                    if (off != null) { sensor.x += off.x; sensor.y += off.y; sensor.z += off.z; }
                } else {
                    result = attach(sensor, (SFGUID) Refl.getOr(req, "dzd", null), "sphere");
                }
                if (result == NativeServices.SF_OK) register(sensor, st);
                break;
            }
            case 532:   // geb: static area-of-interest sensor (FUN_0130c380 -> FUN_012754c0)
            case 531: { // eij: AOI attached to engine object dzd (FUN_0130c120, "processCreateObjectAttachedAreaOfInterestSensorRequest")
                sensorGuid = sensorGuid(ab, ada);
                sensor = new Sensor(sensorGuid, AOI, type, ada, reqGuid);
                sensor.inner = Refl.getFloat(req, "InnerRadius");
                sensor.outer = Refl.getFloat(req, "OuterRadius");
                if (sensor.outer < sensor.inner) sensor.inner = sensor.outer;   // FUN_0130c380 / FUN_0130c120 first statement
                sensor.maskInner = Refl.getInt(req, "hKE");
                sensor.maskOuter = Refl.getInt(req, "hKF");
                sensor.typeFilter = (int[]) Refl.getOr(req, "wI", null);
                sensor.reportEnter = sensor.reportLeave = true;
                sensor.interval = AOI_INTERVAL;
                if (type == 532) {
                    SFVector3 p = (SFVector3) Refl.getOr(req, "ggh", null);
                    if (p != null) { sensor.x = p.x; sensor.y = p.y; sensor.z = p.z; }
                } else {
                    result = attach(sensor, (SFGUID) Refl.getOr(req, "dzd", null), "area of interest");
                }
                if (result == NativeServices.SF_OK) {
                    register(sensor, st);
                    boolean dormant = sensor.attached == null && sensor.attachedGuid != null;
                    // [performance 2026-10-24] the normal case (~35 lines/s on an idle live GL: every monster AOI) only with
                    // -Ddfhost.services.logAoi=true; a DORMANT registration (object not indexed yet) is always logged
                    if (dormant || LOG_AOI) log("sensors: AOI registered " + sensor + (dormant ? " DORMANT (object not indexed yet)" : " attached record " + sensor.attached));
                }
                break;
            }
            case 527: { // ijh -> bcq. blg.a(bcq) -> gte.d(mq) -> mp/ltk -> exx -> GL streaming state.
                int action = Refl.getInt(req, "iTW");
                if ((action & 1) != 0) {
                    sensor = new Sensor(new SFGUID(ada.getNodeID(), SENSOR_SPACE, (++guidCounter) & SFGUID.BITFILTER_OBJECT_ID), REPORT, 527, ada, reqGuid);
                    sensor.interval = 1.0 / SENSOR_HZ;
                    result = attach(sensor, (SFGUID)Refl.getOr(req, "dzd", null), "physics movement");
                    if (result == NativeServices.SF_OK) { sensorGuid = sensor.guid; register(sensor, st); }
                } else {
                    sensor = ab == null ? null : sensors.get(ab.getGUID());
                    if (sensor == null || sensor.requestType != 527) { result = NativeServices.SF_NOT_FOUND; st.failed++; }
                    else {
                        sensorGuid = sensor.guid; st.answered++;
                        if ((action & 2) != 0) { sensors.remove(sensor.guid.getGUID()); deletedSensors++; }
                    }
                }
                break;
            }
            case 517: { // kef: positional report sensor (FUN_0130da10; notes/position_replication.md section 7)
                int action = Refl.getInt(req, "kmQ");
                if ((action & 1) != 0) {
                    int attachment = Refl.getInt(req, "kmS");
                    if (attachment != 1) {   // 2 camera / 4 microphone: client-only attachments ("Unknown attachmenttype" otherwise)
                        result = NativeServices.SF_ERROR; st.failed++;
                        if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: kef create with attachment type " + attachment + " from " + ada + " not supported -> SF_ERROR"); }
                        break;
                    }
                    sensor = new Sensor(new SFGUID(ada != null ? ada.getNodeID() : 0, SENSOR_SPACE, (++guidCounter) & SFGUID.BITFILTER_OBJECT_ID), REPORT, 517, ada, reqGuid);
                    sensor.posDelta = Refl.getFloat(req, "hBu");
                    sensor.timeDelta = Refl.getFloat(req, "hBv");
                    sensor.window = Refl.getInt(req, "aJg");
                    sensor.reportFlags = Refl.getInt(req, "kmR");
                    sensor.kmT = Refl.getInt(req, "kmT");
                    sensor.kmU = Refl.getFloat(req, "kmU");
                    sensor.interval = 1.0 / SENSOR_HZ;
                    result = attach(sensor, (SFGUID) Refl.getOr(req, "dzd", null), "positional report");
                    if (result == NativeServices.SF_OK) { sensorGuid = sensor.guid; register(sensor, st); }
                    else st.failed++;
                    break;
                }
                sensor = ab == null ? null : sensors.get(ab.getGUID());
                if (sensor == null) {
                    result = NativeServices.SF_NOT_FOUND; notFound++; st.failed++;   // "Could not find the positionalreportsensor"
                    if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: kef action " + action + " on unknown sensor " + ab + " from " + ada + " -> SF_NOT_FOUND"); }
                } else if (sensor.kind != REPORT) {
                    result = NativeServices.SF_ERROR; st.failed++;                   // "WRONG kind of sensortype in positionalreportsensor"
                } else {
                    sensorGuid = sensor.guid;
                    st.answered++;
                    if ((action & 2) != 0) {
                        sensors.remove(sensor.guid.getGUID());
                        deletedSensors++;
                        if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: deleted " + sensor); }
                    } else {
                        if ((action & 0x20) != 0) sensor.kmT = Refl.getInt(req, "kmT");
                        if ((action & 0x40) != 0) sensor.posDelta = Refl.getFloat(req, "hBu");
                        if ((action & 0x80) != 0) sensor.timeDelta = Refl.getFloat(req, "hBv");
                        if ((action & 0x100) != 0) sensor.kmU = Refl.getFloat(req, "kmU");
                        if ((action & 8) != 0) sensor.counter++;
                        if ((action & 4) != 0 && sensor.counter > 0) sensor.counter--;   // the Java acknowledged one report
                        if ((action & 0x10) != 0) sensor.counter = 0;
                        if ((action & 0x1e0) != 0) modified++;
                    }
                }
                break;
            }
            case 535: { // agc: delete sensor (FUN_01310b30 "processDeleteSensorRequest", -5 when unknown)
                sensor = ab == null ? null : sensors.remove(ab.getGUID());
                if (sensor == null) {
                    result = NativeServices.SF_NOT_FOUND;
                    notFound++;
                    st.failed++;
                    if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: delete of unknown sensor " + ab + " from " + ada + " -> SF_NOT_FOUND"); }
                } else {
                    sensorGuid = sensor.guid;
                    deletedSensors++;
                    st.answered++;
                    if (Refl.getBool(req, "aqi")) lostContents(sensor);   // ReportLostStuffWhenDeletingSensor
                    if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: deleted " + sensor + " (" + sensor.notifications + " notifications, " + sensor.inside.size() + " inside)"); }
                }
                break;
            }
            case 540: { // hqy: modify radii (FUN_013117d0; the native supports two sensor kinds, else "Modifying radius is unsupported")
                sensor = ab == null ? null : sensors.get(ab.getGUID());
                if (sensor == null) { result = NativeServices.SF_NOT_FOUND; notFound++; st.failed++; }
                else {
                    sensorGuid = sensor.guid;
                    float in = Refl.getFloat(req, "InnerRadius"), out = Refl.getFloat(req, "OuterRadius");
                    if (out < in) in = out;
                    if (sensor.kind == AOI) { sensor.inner = in; sensor.outer = out; sensor.maskInner = Refl.getInt(req, "hKE"); sensor.maskOuter = Refl.getInt(req, "hKF"); }
                    else sensor.radius = out;
                    modified++;
                    st.answered++;
                }
                break;
            }
            case 541: { // jlc: move a static sensor (FUN_01310df0 "processMoveStaticPositionSensorRequest")
                sensor = ab == null ? null : sensors.get(ab.getGUID());
                SFVector3 p = (SFVector3) Refl.getOr(req, "gmY", null);
                if (sensor == null) { result = NativeServices.SF_NOT_FOUND; notFound++; st.failed++; }
                else if (sensor.attachedGuid != null) { result = NativeServices.SF_NOT_FOUND; st.failed++; }   // "Moving is unsupported for sensor"
                else {
                    sensorGuid = sensor.guid;
                    if (p != null) { sensor.x = p.x; sensor.y = p.y; sensor.z = p.z; }
                    modified++;
                    st.answered++;
                }
                break;
            }
            default:
                return s.requests.handle(req, st);
        }
        receipt(req, ada, reqGuid, sensorGuid, result);
        return true;
    }

    private int attach(Sensor sensor, SFGUID dzd, String what) {
        sensor.attachedGuid = dzd;
        Obj o = dzd == null ? null : byEngine.get(dzd.getGUID());
        if (o != null) { sensor.attached = o; sensor.x = o.x; sensor.y = o.y; sensor.z = o.z; return NativeServices.SF_OK; }
        if (STRICT_ATTACH || dzd == null) {
            log("sensors: could not find the object to attach the " + what + " sensor to: " + dzd + " (requester " + sensor.ada + ") -> SF_NOT_FOUND");
            return NativeServices.SF_NOT_FOUND;
        }
        // lenient: the object may be created on another host (or later); the sensor stays dormant until it shows up
        if (loggedSensors < LOG_SENSORS) log("sensors: " + what + " sensor attached to unknown engine object " + dzd + " (requester " + sensor.ada + "): created dormant");
        return NativeServices.SF_OK;
    }

    private void register(Sensor sensor, NativeServices.Stat st) {
        sensor.next = now + Math.random() * sensor.interval * 0.5;   // native: first check at now - rand()*3e-5 (randomised phase)
        Sensor old = sensors.put(sensor.guid.getGUID(), sensor);
        if (old != null) log("sensors: sensor GUID " + sensor.guid + " re-used by " + sensor.ada + " (old sensor from " + old.ada + " replaced)");
        createdSensors++;
        st.answered++;
        if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: created " + sensor + " (requester class " + requesterClass(sensor.ada) + ")"); }
        if (TEST_OBJECTS > 0 && firstSensorAt < 0) firstSensorAt = now;
    }

    private static String requesterClass(SFGUID ada) {
        try {
            Object o = lookup(ada);
            return o == null ? "?" : o.getClass().getName();
        } catch (Throwable e) { return "?"; }
    }

    /** jej.gcl -> bx(guid) -> br(guid): the live Java object behind a GUID (null when not on this host). */
    static Object lookup(SFGUID g) throws Exception {
        if (g == null) return null;
        Object osm = Class.forName("jej").getField("gcl").get(null);
        if (osm == null) return null;
        Method bx = osm.getClass().getMethod("bx", SFGUID.class);
        Object space = bx.invoke(osm, g);
        if (space == null) return null;
        for (Class<?> k = space.getClass(); k != null; k = k.getSuperclass()) {
            try { Method br = k.getDeclaredMethod("br", SFGUID.class); br.setAccessible(true); return br.invoke(space, g); }
            catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    private SFGUID sensorGuid(SFGUID ab, SFGUID ada) {
        if (ab != null && ab.getGUID() != 0 && ab.getGUID() != -1L && !ab.equals(SFGUID.DUMMY_GUID) && !(ab.getNodeID() == 100 && ab.getObjectSpaceGUID() == 666 && ab.getObjectGUID() == 666))
            return ab;
        int node = ada != null ? ada.getNodeID() : 0;
        return new SFGUID(node, SENSOR_SPACE, (++guidCounter) & SFGUID.BITFILTER_OBJECT_ID);
    }

    private void receipt(Object req, SFGUID ada, SFGUID reqGuid, SFGUID sensorGuid, int result) {
        boolean awP = Refl.getBool(req, "awP"), jse = Refl.getBool(req, "jse");
        if (!awP && !(jse && result != NativeServices.SF_OK)) return;
        Object r = Refl.newInstance("fwe");
        Refl.set(r, "ada", ada);
        Refl.set(r, "pt", reqGuid);
        Refl.set(r, "ckF", sensorGuid);
        Refl.set(r, "cW", result);
        receipts++;
        outbox.add(r);
    }

    // ------------------------------------------------------------------ evaluation
    /** Evaluate every due sensor at time {@code t} (seconds). Called by the sensor thread, or directly by tests. */
    public void tick(double t) {
        if (Ground.STATIC && t >= nextStaticPrefetch) { nextStaticPrefetch = t + STATIC_PREFETCH_SEC; prefetchAroundPlayers(); }   // [static occlusion 2 2026-10-22]
        s.walk.tick(t);
        if (!PirateDecks.decks.isEmpty()) carryDecks();   // [pirate ships 2026-10-28] the crew rides the moving hulls
        if (s.areaSensors != null) s.areaSensors.tick(t);   // [area spells 2026-10-22] lasting area spells (543/544 positional-report sensors)
        s.shooter.tick(t);   // [ranged 2026-10-21] projectiles advance on this thread; their results are sent after the shooter lock is released
        evaluate(t);
        flush();
        flushFeed();
        if (testVerifyAt > 0 && t > testVerifyAt) { testVerifyAt = -1; testVerify(); }
    }

    // [static occlusion 2 2026-10-22] keep the static level geometry around every player loaded, so a shot, a line query
    // or a line of sight there never meets a level that is still loading (the live GL loaded a level only when the first
    // shot asked for it, and that shot flew through the trees). Every STATIC_PREFETCH_SEC: the player AOI sensors (531).
    static final double STATIC_PREFETCH_SEC = Double.parseDouble(System.getProperty("dfhost.staticWorld.prefetchSec", "1.0"));
    static final float STATIC_PREFETCH_RADIUS = Float.parseFloat(System.getProperty("dfhost.staticWorld.prefetchRadius", "300"));
    private double nextStaticPrefetch = 0;
    long staticPrefetches;

    private void prefetchAroundPlayers() {
        dfhost.terrain.StaticWorld w = Ground.worldIfUp();
        if (w == null) { Ground.startAsync(); return; }
        float[] pts;
        int n = 0;
        synchronized (this) {
            pts = new float[sensors.size() * 3];
            for (Sensor x : sensors.values()) {
                if (x.kind != AOI || x.requestType != 531) continue;
                pts[n++] = x.x; pts[n++] = x.y; pts[n++] = x.z;
            }
        }
        for (int i = 0; i < n; i += 3) {
            if (Float.isNaN(pts[i] + pts[i + 1] + pts[i + 2])) continue;
            try { w.prefetchReady(pts[i], pts[i + 1], pts[i + 2], STATIC_PREFETCH_RADIUS); staticPrefetches++; } catch (Throwable ignored) { }
        }
    }

    /**
     * TEST ONLY (with testSensorObjects): a few seconds after the synthetic players were dropped, read back from the
     * Java what the kqf notifications turned into: for every sphere sensor owned by a spawnpoint (eal), the size of its
     * target table eal.fbK (kfz per sensed object), its spawn-sensor state fbG and its navmesh state fbx; for a guard
     * tower (ahv) the size of its target map ayi. Read-only reflection off the game thread, errors are logged, not thrown.
     */
    private void testVerify() {
        List<Sensor> snap = sensorsSnapshot();
        int eals = 0, withTargets = 0, targets = 0, towers = 0, towerTargets = 0;
        StringBuilder sb = new StringBuilder();
        for (Sensor sensor : snap) {
            if (sensor.kind != SPHERE) continue;
            try {
                Object o = lookup(sensor.ada);
                if (o == null) continue;
                if (Refl.isA(o, "eal")) {
                    Map<?, ?> fbK = (Map<?, ?>) Refl.getOr(o, "fbK", null);
                    int n = fbK == null ? 0 : fbK.size();
                    eals++;
                    if (n > 0) { withTargets++; targets += n; }
                    if (sb.length() < 1500 && (n > 0 || sensor.notifications > 0))
                        sb.append("\n      spawnpoint ").append(sensor.ada).append(": sensor ").append(sensor.guid).append(" notifications=").append(sensor.notifications)
                          .append(" entered=").append(sensor.enteredTotal).append(" -> eal.fbK targets=").append(n).append(" fbG=").append(Refl.getOr(o, "fbG", null)).append(" fbx=").append(Refl.getOr(o, "fbx", null));
                } else if (Refl.isA(o, "ahv")) {
                    Map<?, ?> ayi = (Map<?, ?>) Refl.getOr(o, "ayi", null);
                    towers++;
                    towerTargets += ayi == null ? 0 : ayi.size();
                }
            } catch (Throwable e) {
                NativeServices.log("sensors: testVerify " + sensor.ada + ": " + e);
            }
        }
        NativeServices.log("sensors: testVerify: " + eals + " spawnpoint (eal) sphere sensors, " + withTargets + " spawnpoints now hold " + targets
                + " kfz targets in eal.fbK; " + towers + " guard towers (ahv) hold " + towerTargets + " targets in ahv.ayi" + sb);
    }

    private synchronized void evaluate(double t) {
        now = t;
        List<SFGUID> expired = new ArrayList<SFGUID>();
        long nowNs = System.nanoTime();   // [performance 2026-10-24] once per evaluation instead of once per indexed replica
        for (Obj o : byEngine.values()) if (o.remoteReplica && nowNs - o.remoteSeenNs > 10000000000L) expired.add(o.engine);
        for (SFGUID g : expired) objectRemoved(g);
        if (TEST_OBJECTS > 0 && !testObjectsDropped && firstSensorAt >= 0 && t > firstSensorAt + 3.0) pickTestSensor();
        if (TEST_NUDGE > 0 && t - lastNudge >= 1.0) { lastNudge = t; testNudge(); }
        for (Sensor sensor : sensors.values()) {
            if (sensor.next > t) continue;
            sensor.next = t + sensor.interval;
            if (sensor.detached) { if (!sensor.inside.isEmpty() || !sensor.insideInner.isEmpty()) reportAllLeft(sensor); continue; }
            if (sensor.attached == null && sensor.attachedGuid != null) {       // dormant: the object may have been indexed since
                Obj o = byEngine.get(sensor.attachedGuid.getGUID());
                if (o == null) continue;
                sensor.attached = o;
                if (loggedSensors < LOG_SENSORS) { loggedSensors++; log("sensors: dormant sensor woke up: " + sensor); }
            }
            if (sensor.kind == REPORT) { if (sensor.requestType == 527) evalMovement(sensor); else evalReport(sensor); continue; }
            if (!sensor.centre(c)) continue;
            if (sensor.kind == SPHERE) evalSphere(sensor);
            else evalAoi(sensor);
        }
    }

    /**
     * [pass 2] Positional report sensor: a 516 dit {Position, Rotation, Vs} to the requesting object whenever the
     * attached engine object moved further than posDelta (or at all when posDelta is 0) or rotated (flag 2), or
     * timeDelta seconds passed; at most one per evaluation (SENSOR_HZ) and never more than {@code window} outstanding
     * reports - the Java acknowledges each with a kef kmQ=4 (izh.a(dit), bds.b(dit)). The first evaluation reports
     * once unconditionally so the Java object learns the engine position.
     */
    private void evalReport(Sensor sensor) {
        Obj o = sensor.attached;
        if (o == null) return;
        if (o.removed) { sensor.detached = true; sensor.attached = null; return; }
        if (sensor.window > 0 && sensor.counter >= sensor.window) return;
        boolean due;
        if (!sensor.initialReported) due = true;
        else {
            float dx = o.x - sensor.rx, dy = o.y - sensor.ry, dz = o.z - sensor.rz;
            float d2 = dx * dx + dy * dy + dz * dz;
            due = sensor.posDelta > 0 ? d2 > sensor.posDelta * sensor.posDelta : d2 > 0;
            if (!due && (sensor.reportFlags & 2) != 0 && (o.qx != sensor.rqx || o.qy != sensor.rqy || o.qz != sensor.rqz || o.qw != sensor.rqw)) due = true;
            if (!due && sensor.timeDelta > 0 && now - sensor.lastReport >= sensor.timeDelta) due = true;
        }
        if (!due) return;
        sensor.initialReported = true;
        sensor.rx = o.x; sensor.ry = o.y; sensor.rz = o.z; sensor.rqx = o.qx; sensor.rqy = o.qy; sensor.rqz = o.qz; sensor.rqw = o.qw;
        sensor.lastReport = now;
        sensor.counter++;
        Object r = Refl.newInstance("dit");
        fillBase(r, sensor);
        Refl.set(r, "Position", new SFVector3(o.x, o.y, o.z));
        Refl.set(r, "Rotation", Refl.newInstance("jei", new Class<?>[] { float.class, float.class, float.class, float.class },
                new Object[] { Float.valueOf(o.qx), Float.valueOf(o.qy), Float.valueOf(o.qz), Float.valueOf(o.qw) }));
        Refl.set(r, "Vs", Integer.valueOf(sensor.counter));
        sensor.reports++; reports++;
        if (loggedDeltas < LOG_DELTAS) { loggedDeltas++; log("sensors: dit to " + sensor.ada + " from report sensor " + sensor.guid + ": " + o.engine + " at [" + o.x + "," + o.y + "," + o.z + "] outstanding=" + sensor.counter); }
        outbox.add(r);
    }

    private void evalMovement(Sensor sensor) {
        Obj o = sensor.attached;
        if (o == null || o.removed) return;
        boolean stopped = sensor.initialReported && o.x == sensor.rx && o.y == sensor.ry && o.z == sensor.rz
                && o.qx == sensor.rqx && o.qy == sensor.rqy && o.qz == sensor.rqz && o.qw == sensor.rqw;
        sensor.initialReported = true;
        sensor.rx = o.x; sensor.ry = o.y; sensor.rz = o.z;
        sensor.rqx = o.qx; sensor.rqy = o.qy; sensor.rqz = o.qz; sensor.rqw = o.qw;
        Object r = Refl.newInstance("bcq"); fillBase(r, sensor);
        Refl.set(r, "apG", Refl.newInstance("eog", new Class<?>[] { SFVector3.class }, new Object[] {o.pos()}));
        Refl.set(r, "Rotation", Refl.newInstance("jei", new Class<?>[] {float.class, float.class, float.class, float.class},
                new Object[] {o.qx, o.qy, o.qz, o.qw}));
        sensor.counter = Math.max(sensor.counter + 1, (int)(now * 25.0)); // dgt.ab: native physics steps at 25 Hz
        Refl.set(r, "vS", Integer.valueOf(sensor.counter)); Refl.set(r, "vT", Boolean.valueOf(stopped));
        sensor.reports++; reports++; outbox.add(r);
    }

    /** TEST ONLY (dfhost.services.testNudge): walk every report-sensed object +nudge metres in x, as a physics stand-in would. */
    private void testNudge() {
        int n = 0;
        for (Sensor sensor : sensors.values()) {
            if (sensor.kind != REPORT || sensor.attached == null || sensor.attached.removed) continue;
            Obj o = sensor.attached;
            move(o, o.x + TEST_NUDGE, o.y, o.z, true);
            moved++; n++;
        }
        if (n > 0 && nudgesLogged++ < 5) log("sensors: testNudge moved " + n + " report-sensed object(s) by " + TEST_NUDGE + " m");
    }

    private boolean passes(Sensor sensor, Obj o) {
        int[] f = sensor.typeFilter;
        if (f == null || f.length == 0) return true;
        for (int t : f) if (t == o.type || isDescendant(o.type, t)) return true;
        return false;
    }

    private void evalSphere(Sensor sensor) {
        List<Obj> in = query(c[0], c[1], c[2], sensor.radius, sensor.attached, scratch);
        List<Obj> entered = null, left = null;
        for (Obj o : in) {
            if (!passes(sensor, o)) continue;
            if (sensor.inside.containsKey(o.engine.getGUID())) continue;
            if (sensor.maxObjects > 0 && sensor.inside.size() >= sensor.maxObjects) break;
            sensor.inside.put(o.engine.getGUID(), o);
            if (entered == null) entered = new ArrayList<Obj>();
            entered.add(o);
        }
        float leaveR = sensor.radius + HYSTERESIS, leaveR2 = leaveR * leaveR;
        for (Iterator<Obj> it = sensor.inside.values().iterator(); it.hasNext();) {
            Obj o = it.next();
            float dx = o.x - c[0], dy = o.y - c[1], dz = o.z - c[2];
            if (!o.removed && dx * dx + dy * dy + dz * dz <= leaveR2) continue;
            it.remove();
            if (left == null) left = new ArrayList<Obj>();
            left.add(o);
        }
        if (entered == null && left == null) return;
        if (!sensor.reportEnter) entered = null;
        if (!sensor.reportLeave) left = null;
        if (entered == null && left == null) return;
        sendKqf(sensor, entered, left);
    }

    /** 532 kqf: kGB engine GUIDs / kGC owner GUIDs / egv types / kGD positions of the objects that entered, kGE owners that left. */
    private void sendKqf(Sensor sensor, List<Obj> entered, List<Obj> left) {
        Object r = Refl.newInstance("kqf");
        fillBase(r, sensor);
        int n = entered == null ? 0 : entered.size();
        SFGUID[] kGB = new SFGUID[n], kGC = new SFGUID[n];
        int[] egv = new int[n];
        SFVector3[] kGD = new SFVector3[n];
        for (int i = 0; i < n; i++) { Obj o = entered.get(i); kGB[i] = o.engine; kGC[i] = ownerOf(o); egv[i] = o.type; kGD[i] = o.pos(); }
        Refl.set(r, "kGB", kGB);
        Refl.set(r, "kGC", kGC);
        Refl.set(r, "egv", egv);
        Refl.set(r, "kGD", kGD);
        Refl.set(r, "kGE", owners(left));
        notify(sensor, r, n, left == null ? 0 : left.size(), "kqf");
    }

    private void evalAoi(Sensor sensor) {
        List<Obj> in = query(c[0], c[1], c[2], Math.max(sensor.outer, sensor.inner), sensor.attached, scratch);
        List<Obj> entered = null, left = null, enteredInner = null, leftInner = null;
        float in2 = sensor.inner * sensor.inner;
        for (Obj o : in) {
            if (!passes(sensor, o)) continue;
            float dx = o.x - c[0], dy = o.y - c[1], dz = o.z - c[2];
            float d2 = dx * dx + dy * dy + dz * dz;
            if (!sensor.inside.containsKey(o.engine.getGUID())) {
                sensor.inside.put(o.engine.getGUID(), o);
                if (entered == null) entered = new ArrayList<Obj>();
                entered.add(o);
            }
            if (d2 <= in2 && !sensor.insideInner.containsKey(o.engine.getGUID())) {
                sensor.insideInner.put(o.engine.getGUID(), o);
                if (enteredInner == null) enteredInner = new ArrayList<Obj>();
                enteredInner.add(o);
            }
        }
        left = sweep(sensor.inside, sensor.outer + HYSTERESIS);
        leftInner = sweep(sensor.insideInner, sensor.inner + HYSTERESIS);
        if (entered != null || left != null) {
            // 530 fif: egu owners entered + egv their types, egx owners left
            Object r = Refl.newInstance("fif");
            fillBase(r, sensor);
            int n = entered == null ? 0 : entered.size();
            SFGUID[] egu = new SFGUID[n];
            int[] egv = new int[n];
            for (int i = 0; i < n; i++) { egu[i] = ownerOf(entered.get(i)); egv[i] = entered.get(i).type; }
            Refl.set(r, "egu", egu);
            Refl.set(r, "egv", egv);
            Refl.set(r, "egx", owners(left));
            notify(sensor, r, n, left == null ? 0 : left.size(), "fif");
            if (aoiLogged < 300) { aoiLogged++; log("sensors: AOI " + sensor.guid + " (req " + sensor.ada + ") at [" + c[0] + "," + c[1] + "," + c[2] + "] fif entered=" + n + " left=" + (left == null ? 0 : left.size()) + (n > 0 ? " first owner " + ownerOf(entered.get(0)) + " type " + entered.get(0).type : "")); }
        }
        if (enteredInner != null || leftInner != null) {
            // 531 joe: jMN owners entered the inner radius, jMO owners left it
            Object r = Refl.newInstance("joe");
            fillBase(r, sensor);
            Refl.set(r, "jMN", owners(enteredInner));
            Refl.set(r, "jMO", owners(leftInner));
            notify(sensor, r, enteredInner == null ? 0 : enteredInner.size(), leftInner == null ? 0 : leftInner.size(), "joe");
        }
    }

    private List<Obj> sweep(Map<Long, Obj> set, float leaveR) {
        List<Obj> left = null;
        float leaveR2 = leaveR * leaveR;
        for (Iterator<Obj> it = set.values().iterator(); it.hasNext();) {
            Obj o = it.next();
            float dx = o.x - c[0], dy = o.y - c[1], dz = o.z - c[2];
            if (!o.removed && dx * dx + dy * dy + dz * dz <= leaveR2) continue;
            it.remove();
            if (left == null) left = new ArrayList<Obj>();
            left.add(o);
        }
        return left;
    }

    private void reportAllLeft(Sensor sensor) {
        List<Obj> left = new ArrayList<Obj>(sensor.inside.values());
        sensor.inside.clear();
        List<Obj> leftInner = new ArrayList<Obj>(sensor.insideInner.values());
        sensor.insideInner.clear();
        if (sensor.kind == SPHERE) { if (sensor.reportLeave) sendKqf(sensor, null, left); }
        else {
            Object r = Refl.newInstance("fif");
            fillBase(r, sensor);
            Refl.set(r, "egu", new SFGUID[0]);
            Refl.set(r, "egv", new int[0]);
            Refl.set(r, "egx", owners(left));
            notify(sensor, r, 0, left.size(), "fif");
            if (!leftInner.isEmpty()) {
                Object j = Refl.newInstance("joe");
                fillBase(j, sensor);
                Refl.set(j, "jMN", new SFGUID[0]);
                Refl.set(j, "jMO", owners(leftInner));
                notify(sensor, j, 0, leftInner.size(), "joe");
            }
        }
    }

    /** 535 cxy on delete with ReportLostStuffWhenDeletingSensor: the contents at deletion time (egu owners, egv types, egw positions, egx owners lost). */
    private void lostContents(Sensor sensor) {
        List<Obj> lost = new ArrayList<Obj>(sensor.inside.values());
        Object r = Refl.newInstance("cxy");
        fillBase(r, sensor);
        int n = lost.size();
        SFGUID[] egu = new SFGUID[n];
        int[] egv = new int[n];
        SFVector3[] egw = new SFVector3[n];
        for (int i = 0; i < n; i++) { egu[i] = ownerOf(lost.get(i)); egv[i] = lost.get(i).type; egw[i] = lost.get(i).pos(); }
        Refl.set(r, "egu", egu);
        Refl.set(r, "egv", egv);
        Refl.set(r, "egw", egw);
        Refl.set(r, "egx", owners(lost));
        notify(sensor, r, 0, n, "cxy");
    }

    private void fillBase(Object r, Sensor sensor) {
        Refl.set(r, "ada", sensor.ada);
        Refl.set(r, "pt", sensor.createRequest);
        Refl.set(r, "ckF", sensor.guid);
        Refl.set(r, "cW", NativeServices.SF_OK);
    }

    private void notify(Sensor sensor, Object r, int entered, int left, String what) {
        sensor.notifications++;
        sensor.enteredTotal += entered;
        sensor.leftTotal += left;
        notifications++;
        if (CombatTap.ON) CombatTap.sensor(what, sensor.ada, sensor.guid, entered, left, Refl.getOr(r, "kGE", null));   // TEST ONLY diagnostic
        if (loggedDeltas < LOG_DELTAS) {
            loggedDeltas++;
            log("sensors: " + what + " to " + sensor.ada + " from sensor " + sensor.guid + ": entered=" + entered + " left=" + left
                    + (entered > 0 && what.equals("kqf") ? " first=" + Refl.dump(r).replaceAll("^.*?\\{", "{") : ""));
        }
        outbox.add(r);
    }

    private static SFGUID ownerOf(Obj o) { return o.owner != null ? o.owner : o.engine; }

    private static SFGUID[] owners(List<Obj> l) {
        if (l == null) return new SFGUID[0];
        SFGUID[] a = new SFGUID[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = ownerOf(l.get(i));
        return a;
    }

    // ------------------------------------------------------------------ resource type tree (hsj.bvJ(): dux)
    private static Object tree;
    private static Method isDescendant, typeName;
    private static boolean treeTried;

    private static synchronized void tree() {
        if (treeTried) return;
        treeTried = true;
        try {
            tree = Class.forName("hsj").getMethod("bvJ").invoke(null);
            if (tree != null) {
                isDescendant = tree.getClass().getMethod("isDescendant", int.class, int.class);
                typeName = tree.getClass().getMethod("getName", int.class);
            }
        } catch (Throwable e) { tree = null; }
    }

    static boolean isDescendant(int type, int ancestor) {
        tree();
        if (tree == null) return false;
        try { return (Boolean) isDescendant.invoke(tree, type, ancestor); } catch (Throwable e) { return false; }
    }

    static String typeName(int type) {
        tree();
        if (tree == null) return null;
        try { return (String) typeName.invoke(tree, type); } catch (Throwable e) { return null; }
    }

    // ------------------------------------------------------------------ feeds
    /**
     * The client's movement reaches the GameLogic as Java message 20483 (exx, payload mq: 16.16 fixed-point position
     * vU/vV/vW and a quaternion), addressed to the player's object on its home node: (serverNode, M, object) with
     * M = the character id = the object space all of that character's objects live in (acd.aeA = bvd.j(GUID, lf)).
     * The GL's player object never pushes that position natively (in the cluster the Engine nodes got the native
     * PosData stream from the Frontend), so this is where our index learns where players are. Hook: HostBridge
     * hands every delivered message to NativeServices.observeMessage (see the note).
     */
    public synchronized void observeMessage(Object msg) {
        if (msg == null) return;
        try {
            if ("jwu".equals(msg.getClass().getName())) {
                SFGUID destination = ((spenefett.gamelogic.message.SFMessageBase)msg).alC();
                List<Obj> copies = destination == null ? null : bySpace.get(spaceKey(destination));
                if (copies != null) for (Obj o : copies) { o.remoteDriven = true; pendingFeed.remove(o); o.feedPending = false; }
                return;
            }
            if (!"exx".equals(msg.getClass().getName())) return;
            Object mq = Refl.getOr(msg, "aQa", null);
            SFGUID to = ((spenefett.gamelogic.message.SFMessageBase) msg).alC();
            if (mq == null || to == null) return;
            posMessages++;
            SFGUID from = ((spenefett.gamelogic.message.SFMessageBase)msg).cC();
            if (from != null && dfhost.ClientTrust.isClientNode(from.getNodeID())) {
                // [security 2026-11-01, SEC-03] a CLIENT's position report is checked BEFORE it touches the index
                String why = clientMoveProblem(from, to, mq);
                if (why != null) {
                    clientMovesRefused++;
                    if (clientMovesRefused <= 20 || clientMovesRefused % 500 == 0) log("sensors: client position REFUSED (" + why + ") " + from + " -> " + to + " (#" + clientMovesRefused + ")");
                    return;
                }
                clientMoving = true;
            }
            List<Obj> indexed = bySpace.get(spaceKey(to));
            if (indexed != null && from != null) for (Obj o : indexed) {
                o.remoteDriven = from.getNodeID() >= 400 && from.getNodeID() < 500;
                if (o.remoteDriven) { pendingFeed.remove(o); o.feedPending = false; }
            }
            float x = Refl.getInt(mq, "vU") / 65536f, y = Refl.getInt(mq, "vV") / 65536f, z = Refl.getInt(mq, "vW") / 65536f;
            if (objectsMovedInSpace(to.getNodeID(), to.getObjectSpaceGUID(), x, y, z) == 0) posMessagesUnknown++;
            List<Obj> movers = bySpace.get(spaceKey(to));
            float[] q = normQuat(Refl.getFloat(mq, "vX"), Refl.getFloat(mq, "vY"), Refl.getFloat(mq, "vZ"), Refl.getFloat(mq, "wa"));
            if (movers != null && q != null) for (Obj o : movers) rotate(o, q[0], q[1], q[2], q[3], true);
        } catch (Throwable e) {
            if (posMessagesUnknown++ < 3) log("sensors: observeMessage threw " + e);
        } finally {
            clientMoving = false;
        }
    }

    // ------------------------------------------------------------------ [security pass 2026-11-01, SEC-03] client position check

    /** -Ddfhost.sensors.clientMaxSpeed (m/s, sustained; 0 = no speed check), clientMoveBurst (m), clientResyncMs (refused this long
     *  while the client's own reports are consistent = accept: a teleport the index never saw). */
    static final double CLIENT_MAX_SPEED = Double.parseDouble(System.getProperty("dfhost.sensors.clientMaxSpeed", "50"));
    static final double CLIENT_BURST = Double.parseDouble(System.getProperty("dfhost.sensors.clientMoveBurst", "60"));
    static final long CLIENT_RESYNC_NS = Long.getLong("dfhost.sensors.clientResyncMs", 5000L).longValue() * 1000000L;
    long clientMovesRefused, clientMovesResynced;
    private boolean clientMoving;

    /** Null = the report may move the index. Binding (the sender's own object space), finite values, then the distance budget. */
    String clientMoveProblem(SFGUID from, SFGUID to, Object mq) {
        if (from.getObjectSpaceGUID() != to.getObjectSpaceGUID()) return "object space " + to.getObjectSpaceGUID() + " is not the sender's " + from.getObjectSpaceGUID();
        float x = Refl.getInt(mq, "vU") / 65536f, y = Refl.getInt(mq, "vV") / 65536f, z = Refl.getInt(mq, "vW") / 65536f;
        float qx = Refl.getFloat(mq, "vX"), qy = Refl.getFloat(mq, "vY"), qz = Refl.getFloat(mq, "vZ"), qw = Refl.getFloat(mq, "wa");
        if (!finite(qx) || !finite(qy) || !finite(qz) || !finite(qw)) return "rotation not finite";
        if (CLIENT_MAX_SPEED <= 0) return null;
        List<Obj> l = bySpace.get(spaceKey(to));
        if (l == null) return null;
        Obj o = null;
        for (Obj c : l) if (!c.removed) { o = c; break; }
        if (o == null) return null;
        long now = System.nanoTime();
        double full = CLIENT_BURST;
        if (o.moveBudget < 0 || o.serverMoveNs > o.budgetNs) { o.moveBudget = full; o.budgetNs = now; }   // first report / after a server move
        else {
            o.moveBudget = Math.min(full + CLIENT_MAX_SPEED, o.moveBudget + CLIENT_MAX_SPEED * (now - o.budgetNs) / 1e9);
            o.budgetNs = now;
        }
        double dx = x - o.x, dy = y - o.y, dz = z - o.z, d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        boolean consistent = o.clientNs != 0 && dist(x, y, z, o.cx, o.cy, o.cz) <= CLIENT_BURST + CLIENT_MAX_SPEED * (now - o.clientNs) / 1e9;
        o.cx = x; o.cy = y; o.cz = z;
        o.clientNs = now;
        if (d <= o.moveBudget) {
            o.moveBudget -= d;
            o.refusedSinceNs = 0;
            return null;
        }
        if (!consistent || o.refusedSinceNs == 0) o.refusedSinceNs = now;
        if (CLIENT_RESYNC_NS > 0 && now - o.refusedSinceNs >= CLIENT_RESYNC_NS) {
            clientMovesResynced++;
            o.refusedSinceNs = 0;
            o.moveBudget = full;
            log("sensors: client position RESYNC for " + to + ": " + Math.round(d) + " m from the index position after " + (CLIENT_RESYNC_NS / 1000000L)
                    + " ms of consistent reports (a teleport the index did not see; #" + clientMovesResynced + ")");
            return null;
        }
        return Math.round(d) + " m jump, budget " + Math.round(o.moveBudget) + " m";
    }

    private static boolean finite(float f) {
        return !Float.isNaN(f) && !Float.isInfinite(f);
    }

    private static double dist(float x, float y, float z, float a, float b, float c) {
        double dx = x - a, dy = y - b, dz = z - c;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Unit quaternion, or null when it is not finite / (near) zero. */
    static float[] normQuat(float x, float y, float z, float w) {
        if (!finite(x) || !finite(y) || !finite(z) || !finite(w)) return null;
        double n = Math.sqrt((double) x * x + (double) y * y + (double) z * z + (double) w * w);
        if (n < 1e-3) return null;
        if (Math.abs(n - 1.0) < 1e-3) return new float[]{x, y, z, w};
        return new float[]{(float) (x / n), (float) (y / n), (float) (z / n), (float) (w / n)};
    }

    // ------------------------------------------------------------------ [positions 2026-10-21] sendMCPosUpdates feed
    /**
     * Multicast groups the GameLogic creates with 281 htd to (G,1800,6) (jnw.java:118-205: gdp 0 create with aCu,
     * 1 delete, 2 add, 3 remove; izc = group GUID on pseudo-node 65529). Every member is the client-side copy of the
     * same state object for one subscriber (jnw.b(fxk) = bvd.f(objectGUID, clientNode, clientOS)), so any member maps
     * the group back to the mover. Fed by HostBridge.Observer.onSent (every object the Java sends).
     */
    private final Map<Long, List<Long>> groupMembers = new HashMap<Long, List<Long>>();
    long mcGroupsCreated, mcGroupsDeleted, mcUpdatesApplied, mcUpdatesBySpace, mcUpdatesUnknown, mcUpdatesGroupUnknown;
    private int mcLogged = 0;
    static final int LOG_MCPOS = Integer.getInteger("dfhost.services.logMcPos", 12);

    /** Tracks the GameLogic's 281 htd group operations (called with every sent object; everything but htd is ignored). */
    public synchronized void observeSent(Object msg) {
        if (msg == null || !"htd".equals(msg.getClass().getName())) return;
        try {
            int op = Refl.getInt(msg, "gdp");
            SFGUID group = (SFGUID) Refl.getOr(msg, "izc", null);
            if (group == null) return;
            Object arr = Refl.getOr(msg, "aCu", null);
            List<Long> members = new ArrayList<Long>();
            if (arr instanceof SFGUID[]) for (SFGUID g : (SFGUID[]) arr) if (g != null) members.add(g.getGUID());
            long key = group.getGUID();
            switch (op) {
                case 0: groupMembers.put(key, members); mcGroupsCreated++; break;
                case 1: groupMembers.remove(key); mcGroupsDeleted++; break;
                case 2: { List<Long> l = groupMembers.get(key); if (l == null) { l = new ArrayList<Long>(); groupMembers.put(key, l); } l.addAll(members); break; }
                case 3: { List<Long> l = groupMembers.get(key); if (l != null) l.removeAll(members); break; }
                default: break;
            }
        } catch (Throwable e) {
            if (mcUpdatesUnknown++ < 3) log("sensors: observeSent(htd) threw " + e);
        }
    }

    /**
     * One entry of SFJNStub.sendMCPosUpdates (jnw.bSL): the GameLogic replicated the position of a state object to a
     * subscriber. The mover is identified by the destination GUID: the subscriber's client-side copy of the state
     * object, bvd.f(objectGUID, C, os) (node replaced by the client's, object space and object id kept except for the
     * system spaces 50..99, which get the client's server offset - identical to ours when the subscriber's server is
     * this node), or a multicast group whose members are such copies. So the mover on this node is (ownNode, os, obj).
     * The index keys engine objects by their owner (eQ/ada); the state object of a mesh carries the mesh game object's
     * GUID, which is the engine object's owner, so byOwner finds it directly; otherwise every engine object owned from
     * that object space moves (a monster's or character's objects share one object space).
     */
    public synchronized void observeMCPosUpdate(long dest, int typeClass, float x, float y, float z) {
        mcUpdates++;
        SFGUID d = new SFGUID(dest);
        if (d.getNodeID() == 65529) {
            List<Long> members = groupMembers.get(dest);
            if (members == null || members.isEmpty()) { mcUpdatesGroupUnknown++; return; }
            d = new SFGUID(members.get(0).longValue());
        }
        int node = NativeServices.OWN_NODE, os = d.getObjectSpaceGUID(), obj = d.getObjectGUID();
        Obj o = byOwner.get(new SFGUID(node, os, obj).getGUID());
        if (o == null && os >= 15000 && os <= 49999) {
            // a system-space object whose owner was recorded with a different node offset (subscriber served by another GL)
            int base = os - 15000; base = base % 100 + 15000;   // keep the 50..99 base, our own node's offset
            o = byOwner.get(new SFGUID(node, base + (node >= 300 && node <= 399 ? (node - 300) * 100 : 0), obj).getGUID());
        }
        if (o != null) {
            // Replication is output from the simulation, not a new authoritative engine move.
            if (o.x != x || o.y != y || o.z != z) move(o, x, y, z, false);
            mcUpdatesApplied++; moved++;
            if (mcLogged < LOG_MCPOS) { mcLogged++; log("sensors: mcpos -> " + d + " moves " + o); }
            return;
        }
        int n = 0;
        List<Obj> replicated = bySpace.get(((long)node << 32) | (os & 0xFFFFFFFFL));
        if (replicated != null) for (Obj entry : replicated) { move(entry, x, y, z, false); n++; }
        if (n > 0) {
            mcUpdatesBySpace++;
            if (mcLogged < LOG_MCPOS) { mcLogged++; log("sensors: mcpos -> " + d + " moves " + n + " object(s) of space (" + node + "," + os + ") to [" + x + "," + y + "," + z + "]"); }
        } else {
            mcUpdatesUnknown++;
            if (mcLogged < LOG_MCPOS) { mcLogged++; log("sensors: mcpos -> " + d + " type " + typeClass + ": no indexed object for (" + node + "," + os + "," + obj + ")"); }
        }
    }

    /** For tests. */
    public synchronized int groupCount() { return groupMembers.size(); }

    /**
     * [spawn health 2026-10-23, notes/spawn_health.md] Every indexed (not removed) object as type, x, y, z (flat array, 4 floats per
     * object) - DfSpawnHealth picks the player bodies (resource types under r_Player Races) to say which spawnpoints a player is near.
     */
    public synchronized float[] typedPositions() {
        float[] out = new float[byEngine.size() * 4];
        int n = 0;
        for (Obj o : byEngine.values()) {
            if (o.removed) continue;
            out[n++] = o.type; out[n++] = o.x; out[n++] = o.y; out[n++] = o.z;
        }
        return n == out.length ? out : java.util.Arrays.copyOf(out, n);
    }

    /** Diagnostic: indexed objects whose owner lives in a high object space (monsters: 1,100,000+), and every AOI sensor. */
    public synchronized String dump(int max) {
        StringBuilder sb = new StringBuilder();
        int k = 0;
        for (Obj o : byEngine.values()) {
            if (o.removed || o.owner == null || o.owner.getObjectSpaceGUID() < 1000000) continue;
            if (k++ < max) sb.append("\n   monster-ish ").append(o);
        }
        sb.append("\n   monster-ish objects indexed: ").append(k);
        for (Sensor x : sensors.values()) {
            if (x.kind != AOI || x.requestType != 531) continue;
            sb.append("\n   player AOI ").append(x.guid).append(" at [").append(x.x).append(",").append(x.y).append(",").append(x.z).append("] inside=").append(x.inside.size()).append(" attached=").append(x.attached);
        }
        return sb.toString();
    }

    public synchronized String report() {
        int sphere = 0, aoi = 0, positional = 0, physics = 0, replicas = 0, dormant = 0, inside = 0;
        for (Obj o : byEngine.values()) if (o.remoteReplica) replicas++;
        for (Sensor x : sensors.values()) { if (x.kind == SPHERE) sphere++; else if (x.kind == AOI) aoi++; else if (x.requestType == 527) physics++; else positional++; if (x.detached || (x.attachedGuid != null && x.attached == null)) dormant++; inside += x.inside.size(); }
        long nowNs = System.nanoTime();
        String tickLine;
        if (schedReportNs < 0) tickLine = "tick: " + SENSOR_HZ + " Hz target";
        else {
            long dt = schedTicks - schedReportTicks; double secs = (nowNs - schedReportNs) / 1e9;
            tickLine = String.format("tick: %.1f Hz measured (target %d, %d ticks in %.0f s, work %.1f ms/tick, mean lateness %.1f ms, late %d, resyncs %d)",
                    secs > 0 ? dt / secs : 0.0, SENSOR_HZ, dt, secs, schedTicks > 0 ? schedTickNs / 1e6 / schedTicks : 0.0,
                    schedTicks > 0 ? schedLateNs / 1e6 / schedTicks : 0.0, sched == null ? 0 : sched.late, sched == null ? 0 : sched.resyncs);
        }
        schedReportTicks = schedTicks; schedReportNs = nowNs;
        return "sensors: objects indexed=" + byEngine.size() + " (created=" + created + " moved=" + moved + " removed=" + removed
                + " unknownMoves=" + movesUnknown + " unknownRemoves=" + removesUnknown + " posMsgs=" + posMessages + "/" + posMessagesUnknown + " clientPosRefused=" + clientMovesRefused + " resynced=" + clientMovesResynced + " mcPos=" + mcUpdates + " applied=" + mcUpdatesApplied + " bySpace=" + mcUpdatesBySpace + " unknown=" + mcUpdatesUnknown + " groups=" + groupMembers.size() + "/" + mcGroupsCreated + " groupUnknown=" + mcUpdatesGroupUnknown + ")"
                + " | sensors live=" + sensors.size() + " (sphere=" + sphere + " aoi=" + aoi + " positional=" + positional + " physics=" + physics + " replicas=" + replicas + " dormant=" + dormant + ", " + inside + " objects inside)"
                + " created=" + createdSensors + " deleted=" + deletedSensors + " modified=" + modified + " notFound=" + notFound
                + " | notifications=" + notifications + " receipts=" + receipts + " other-512-types-to-generic-receipt=" + deferredToGeneric
                + " | reports(dit)=" + reports + " | feed: objects=" + feedFrames + " frames=" + feedSent + " rateSkips=" + feedSkippedRate + " remoteIn applied=" + remoteMovesApplied + " unknown=" + remoteMovesUnknown + " refused(AI-owned)=" + remoteMovesRefused + "\n   " + tickLine;
    }

    /** For tests: the live sensor by GUID. */
    synchronized Sensor sensor(SFGUID g) { return g == null ? null : sensors.get(g.getGUID()); }
    synchronized int sensorCount() { return sensors.size(); }
    synchronized List<Sensor> sensorsSnapshot() { return new ArrayList<Sensor>(sensors.values()); }
}
