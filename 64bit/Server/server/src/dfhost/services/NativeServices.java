package dfhost.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dfhost.HostBridge;

/**
 * Native service emulation: answers the request objects the server-side Java sends to the native modules
 * (resource module, AI module, scene/physics request managers) with the typed responses the native layer
 * produced, so server objects finish assembling.
 *
 * Loaded by HostBridge from -Ddfhost.requestHandler=dfhost.services.NativeServices. HostBridge.send() calls
 * handle(o) for every object that is not a message; true = consumed. Responses go through
 * HostBridge.enqueueResourceResponse / enqueueAIResponse / enqueueResponse and are drained by the Java on its
 * next tick (SFObjectSpaceManager.yH / yR / yQ), then routed to the object whose GUID equals the response's
 * requesting-object GUID (ada).
 *
 * Request families (base class -> service):
 *   egv  SFResourceRequestBase  -> ResourceService (proxy ids 0xad.., resource module switch FUN_01234590)
 *   fue  SFAIRequestBase        -> AIService       (SFAIModule::handleAIRequests FUN_01246d50)
 *   jad  SFRequestBase          -> RequestService  (scene/object/physics/sensor/... request managers)
 * See Source/notes/native_services_impl.md for the inventory and the status-code evidence.
 *
 * Switches (system properties):
 *   dfhost.services.approxSpawnPoints=true  fallback only: spawn-point queries (AI 6) whose centre gives no navmesh
 *                                           point get points on a disc around the spawnpoint (not navmesh-accurate)
 *   dfhost.services.straightPaths=true      fallback only: a path query with no source triangle gets a straight
 *                                           2-point line (not navmesh-accurate); real queries: NavMesh / AIService
 *   dfhost.services.verbose=N               log the first N requests of every class (default 3)
 *   dfhost.services.testSyncAI=true         TEST ONLY, for a lone AI host (mode 11) without a GameLogic peer:
 *                                           on the first request, post the 11019 (bth, cPP=true) "subscription
 *                                           synchronized" message the GameLogic's SFSubscriberManager (cdc.i)
 *                                           would send to the AI system objectspace (ipe at bvd.cUN), so the AI
 *                                           node loads its spawnpoints and exercises the navmesh requests
 *   dfhost.services.testForceSpawn=true     TEST ONLY: also sets hpf.iue (the GM switch ENABLE_GLOBAL_SPAWNING,
 *                                           gmy/beo command 32) so spawnpoints spawn their monsters (lzi) without
 *                                           players in their sensor, which exercises the monster path requests
 *   dfhost.services.testPathProbe=N         TEST ONLY: after the spawn positions are answered, make hwl/bqq/gdi
 *                                           requests through N game spawnpoint objects (eal) - the entry points
 *                                           monster AI uses - and check eal consumed the answers (PathProbe)
 */
public final class NativeServices implements HostBridge.RequestHandler {
    static final String DATA_ROOT = System.getProperty("dfhost.dataRoot", dfhost.Home.win("data\\dev\\dfdata"));
    static final boolean APPROX_SPAWN_POINTS = Boolean.getBoolean("dfhost.services.approxSpawnPoints");
    static final boolean STRAIGHT_PATHS = Boolean.getBoolean("dfhost.services.straightPaths");
    static final int VERBOSE = Integer.getInteger("dfhost.services.verbose", 3);
    static final boolean TEST_SYNC_AI = Boolean.getBoolean("dfhost.services.testSyncAI");
    static final boolean TEST_FORCE_SPAWN = Boolean.getBoolean("dfhost.services.testForceSpawn");
    /** This host's node id (the GameLogic whose objects the index holds); the sendMCPosUpdates feed maps client-side copies back to it. */
    static final int OWN_NODE = Integer.getInteger("dfhost.nodeId", 300);
    private boolean syncSent = false;
    static final int MAX_UNKNOWN_LOGGED = 20;

    // result codes (cnw / SF_RESULT): native evidence in the note
    static final int SF_OK = 0, SF_ERROR = -1, SF_NOT_SUPPORTED = -3, SF_NOT_FOUND = -5;

    /** Per-class counters. */
    static final class Stat { int seen, answered, failed, ignored, unknown; }

    final DataFiles data;
    final ResourceService resource;
    final AIService ai;
    final RequestService requests;
    final SensorService sensors;
    final WalkService walk;
    /** [ranged 2026-10-21] family 2304 auto timers = projectiles (2308 jdj / 2309 dc / 2310 gxa -> 6144 om, 6145 anr, 6146 ecr); ticked by the sensor thread. */
    final ShooterService shooter;
    final AreaSensorService areaSensors;   // [area spells 2026-10-22] 543/544 positional-report sensors of the lasting area spells
    final RelationService relations;   // [relations 2026-10-21] native relation request manager stand-in (family 768)
    final PathProbe probe = new PathProbe(this);
    /** TEST ONLY (dfhost.services.testShooterProbe=true): fires three ddg server missiles on a lone GameLogic host. */
    final ShooterProbe shooterProbe = new ShooterProbe(this);
    private static volatile NativeServices instance;
    /** [gm-spawn 2026-10-21] the running services (null before construction); used by GmSpawnSupport. */
    static NativeServices instance() { return instance; }
    private final Map<String, Stat> stats = new TreeMap<String, Stat>();
    private int unknownLogged = 0;
    private long total = 0;
    private long lastPeriodicReport = System.currentTimeMillis();
    /** [ai review 2026-10-23, "AI start stall"] when the last request-driven report was logged (see startIdleReport). */
    private volatile long lastReportMs = System.currentTimeMillis();
    private Sink sink;

    /** Where responses go (HostBridge queues in the host, a list in the self test). */
    interface Sink {
        void resource(Object r);
        void ai(Object r);
        void response(Object r);
    }

    static final class HostSink implements Sink {
        public void resource(Object r) { HostBridge.enqueueResourceResponse((spenefett.resource.response.SFResourceResponseBase) r); }
        public void ai(Object r) { HostBridge.enqueueAIResponse((spenefett.airesponse.SFAIResponseBase) r); }
        public void response(Object r) { HostBridge.enqueueResponse((spenefett.response.SFResponseBase) r); }
    }

    public NativeServices() { this(new HostSink(), DATA_ROOT, true); }

    NativeServices(Sink sink, String dataRoot, boolean shutdownReport) {
        this.sink = sink;
        this.data = new DataFiles(dataRoot);
        this.resource = new ResourceService(this);
        this.ai = new AIService(this);
        this.requests = new RequestService(this);
        // the sensor evaluation thread only in the host (shutdownReport == true); the self test ticks by hand
        this.walk = new WalkService(this);
        this.shooter = new ShooterService(this);
        this.areaSensors = new AreaSensorService(this);
        this.relations = new RelationService(this);
        this.sensors = new SensorService(this, shutdownReport);
        this.sensors.relations = this.relations;
        instance = this;
        log("native services up: dataRoot=" + dataRoot + " approxSpawnPoints=" + APPROX_SPAWN_POINTS + " straightPaths=" + STRAIGHT_PATHS
                + " sensorHz=" + SensorService.SENSOR_HZ + " aoiInterval=" + SensorService.AOI_INTERVAL + "s");
        if (shutdownReport) {
            // position feed from HostBridge (messages delivered from other hosts = the client's 20483 exx, and the
            // sendMCPosUpdates native); see SensorService.observeMessage
            try {
                HostBridge.observer = new HostBridge.Observer() {
                    public void onDelivered(Object o) { sensors.observeMessage(o); CombatTap.delivered(o); }   // CombatTap: TEST ONLY, off by default
                    public void onSent(Object o) { sensors.observeSent(o); CombatTap.sent(o); }
                    public void onMCPosUpdate(long dest, int typeClass, float x, float y, float z) { sensors.observeMCPosUpdate(dest, typeClass, x, y, z); }
                    public void onRemoteMove(long engine, float x, float y, float z, float qx, float qy, float qz, float qw) { sensors.objectMovedRemote(engine, x, y, z, qx, qy, qz, qw); }
                    public void onRemoteState(long engine, byte[] payload) { sensors.objectStateRemote(engine, payload); }
                };
            } catch (Throwable e) {
                log("services: HostBridge.observer hook unavailable (" + e + "): player positions from 20483 exx will not reach the sensor index");
            }
            startIdleReport();
            StallDiag.start(this);  // TEST ONLY, no-op unless -Ddfhost.stallDiag=true
            shooterProbe.start();   // TEST ONLY, no-op unless -Ddfhost.services.testShooterProbe=true
            Ground.startAsync();    // [static occlusion 2 2026-10-22] static world up at host start (GL / AI), not at the first shot
            Runtime.getRuntime().addShutdownHook(new Thread("dfhost-services-report") {
                @Override public void run() { log(report()); }
            });
        }
    }

    // ------------------------------------------------------------------ dispatch
    public boolean handle(Object request) {
        if (request == null) return false;
        if (TEST_SYNC_AI && !syncSent) testSyncAI();
        int family = Refl.isA(request, "egv") ? 1 : Refl.isA(request, "fue") ? 2 : Refl.isA(request, "jad") ? 3 : 0;
        if (family == 0) {
            // not a native-module request (a response the Java sends on, a render request, ...): leave it to HostBridge
            String cn = request.getClass().getName();
            Integer n = passThrough.get(cn);
            passThrough.put(cn, n == null ? 1 : n + 1);
            if (n == null) log("services: passing through " + cn + " (not an egv/fue/jad request)");
            return false;
        }
        if (alreadyHandled(request)) { staleResends++; return true; }
        Stat st = stat(request.getClass().getName());
        st.seen++;
        total++;
        if (StallDiag.ON) StallDiag.lastRequestMs = System.currentTimeMillis();   // TEST ONLY diagnostic
        int verboseIdx = st.seen;
        boolean consumed;
        try {
            if (family == 1) consumed = resource.handle(request, st);
            else if (family == 2) consumed = ai.handle(request, st);
            else {
                int type = Refl.getInt(request, "jsf");
                if (AreaSensorService.handles(type) || (type == 535 && areaSensors.owns(request))) consumed = areaSensors.handle(request, st);   // [area spells 2026-10-22]
                else if ((type & 0xFF00) == 512) consumed = sensors.handle(request, st);          // sensor manager
                else if (type == 3333 || type == 3329 || type == 3350) consumed = walk.handle(request, st);   // 3350 byv = dragon (flight / swim path) controller
                else if ((type & 0xFF00) == 2304) consumed = shooter.handle(request, st);     // timer manager: projectiles (the base djr receipt alone left every missile unlaunched)
                else if ((type & 0xFF00) == 768) consumed = relations.handle(request, st);     // relation manager: mounts / attach points (receipt ckF = relation GUID, children follow)
                else {
                    if ((type & 0xFF00) == 1024) observeObjectRequest(request, type);     // object moves/removes feed the index
                    consumed = requests.handle(request, st);
                }
            }
        } catch (Throwable e) {
            st.failed++;
            log("services: handler threw on " + Refl.dump(request) + ": " + e);
            consumed = true;
        }
        if (verboseIdx <= VERBOSE) log("services: #" + verboseIdx + " " + Refl.dump(request));
        AiProbe.maybeSample();   // [ai review 2026-10-23] TEST ONLY, no-op unless -Ddfhost.aiProbe=true
        if (total % 5000 == 0) { lastReportMs = System.currentTimeMillis(); log("services: " + total + " requests so far\n" + report()); }
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastPeriodicReport > 60000L) { lastPeriodicReport = nowMs; lastReportMs = nowMs; log("services: periodic" + "\n" + report() + "\n   " + requests.typedReport() + "\n   " + Ground.report() + "\n   " + SafeArrival.report() + sensors.dump(12)
                + (RelationService.DIAG ? "\n" + RelationService.diagnose(3) : "")); }
        return consumed;
    }

    /**
     * The Java flushes its request pipes with SFJNStub.send(Object[] pipe, int count) (ljd.cmA): the pipe array
     * holds 5000 slots and is never cleared, only `count` entries are new. HostBridge.send(self, objs, flags)
     * walks the whole array, so every request still sitting in a slot beyond `count` is handed to us again on
     * every flush. The factories always build new request objects (gqy.xa, gvi.xG, cgb.lq: `new ...`), so a
     * request instance we have already answered is a stale re-send: drop it. The identity LRU only needs to
     * cover the pipe arrays (a few x 5000 entries), and stale entries are re-seen every tick, which keeps them
     * fresh in the LRU.
     */
    private boolean alreadyHandled(Object request) {
        IdentityKey k = new IdentityKey(request);
        if (handled.containsKey(k)) { handled.get(k); return true; }   // get() refreshes the access order
        handled.put(k, Boolean.TRUE);
        return false;
    }

    private long staleResends = 0;
    private final Map<String, Integer> passThrough = new TreeMap<String, Integer>();
    private final Map<IdentityKey, Boolean> handled = new java.util.LinkedHashMap<IdentityKey, Boolean>(1 << 16, 0.75f, true) {
        private static final long serialVersionUID = 1L;
        @Override protected boolean removeEldestEntry(Map.Entry<IdentityKey, Boolean> e) { return size() > 200000; }
    };

    static final class IdentityKey {
        final Object o;
        IdentityKey(Object o) { this.o = o; }
        @Override public int hashCode() { return System.identityHashCode(o); }
        @Override public boolean equals(Object other) { return other instanceof IdentityKey && ((IdentityKey) other).o == o; }
    }

    /** See dfhost.services.testSyncAI in the class comment. */
    private void testSyncAI() {
        syncSent = true;
        if (TEST_FORCE_SPAWN) {
            try {
                Class.forName("hpf").getField("iue").setBoolean(null, true);
                log("services: testForceSpawn: hpf.iue (ENABLE_GLOBAL_SPAWNING) = true");
            } catch (Throwable e) {
                log("services: testForceSpawn failed: " + e);
            }
        }
        try {
            spenefett.util.SFGUID ipe = (spenefett.util.SFGUID) Refl.getStatic("bvd", "cUN");
            if (ipe == null) { log("services: testSyncAI: bvd.cUN not set (not an AI node?)"); return; }
            Object m = Refl.newInstance("bth");
            Refl.set(m, "cPP", true);
            spenefett.gamelogic.message.SFMessageBase mb = (spenefett.gamelogic.message.SFMessageBase) m;
            mb.hD(ipe);
            mb.l(ipe);
            HostBridge.enqueueMessage(mb);
            log("services: testSyncAI: posted 11019 bth(cPP=true) to " + ipe);
        } catch (Throwable e) {
            log("services: testSyncAI failed: " + e);
        }
    }

    /**
     * Object family 1024 requests that carry a position for an engine object (bT): 1025 bog SFObjectMovementMessage
     * (cIB & 8 = position + rotation; 32 / 64 = rotation only), 1037 gng spawn move (Position), 1026 dyu remove.
     * The index only learns positions here; creation happens in ResourceService (adf / gws).
     */
    private void observeObjectRequest(Object req, int type) {
        spenefett.util.SFGUID bT = (spenefett.util.SFGUID) Refl.getOr(req, "bT", null);
        if (bT == null) return;
        switch (type) {
            case 1025: {
                int cIB = Refl.getInt(req, "cIB");
                if ((cIB & 8) != 0) sensors.objectMoved(bT, Refl.getFloat(req, "cIC"), Refl.getFloat(req, "cID"), Refl.getFloat(req, "cIE"),
                        Refl.getFloat(req, "cym"), Refl.getFloat(req, "cyn"), Refl.getFloat(req, "cyo"), Refl.getFloat(req, "cIF"));
                else if ((cIB & (32 | 64)) != 0) sensors.objectRotated(bT, Refl.getFloat(req, "cym"), Refl.getFloat(req, "cyn"), Refl.getFloat(req, "cyo"), Refl.getFloat(req, "cIF"));
                break;
            }
            case 1037: {
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) Refl.getOr(req, "Position", null);
                if (p != null) sensors.objectMoved(bT, p.x, p.y, p.z);
                break;
            }
            case 1026:
                sensors.objectRemoved(bT);
                break;
            default:
                break;
        }
    }

    /**
     * TEST ONLY (dfhost.services.testSensorObjects=N): when the first sphere sensor is created, put N synthetic
     * "player" engine objects (a resource type below lft.kYg "r_Player Races", found in the type tree) inside it,
     * spread over the inner half of its radius, so the headless run shows a sensor receiving contents and, on an AI
     * node, the spawnpoint (eal.a(kqf)) turning them into kfz targets.
     */
    void testSensorObjects(float x, float y, float z, float radius) {
        int type = findPlayerType();
        int n = SensorService.TEST_OBJECTS;
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n, d = radius * 0.5 * (0.3 + 0.7 * (i % 3) / 2.0);
            spenefett.util.SFGUID engine = new spenefett.util.SFGUID(9999, 0xFFFFFF0, 7000 + i);
            spenefett.util.SFGUID owner = new spenefett.util.SFGUID(9999, 50000 + i, 10400 + i);
            sensors.objectCreated(engine, owner, null, type, new spenefett.util.SFVector3((float) (x + Math.cos(a) * d), y, (float) (z + Math.sin(a) * d)));
            log("services: testSensorObjects: synthetic player " + owner + " (engine " + engine + ", type " + type + " " + SensorService.typeName(type)
                    + ") placed " + String.format("%.1f", d) + " m from sensor centre [" + x + "," + y + "," + z + "]");
        }
    }

    /**
     * A leaf resource type under lft.kYg ("r_Player Races"): eal.a(kqf) classifies a sensed object by the *ancestors*
     * of its type (hsj.bvJ().pi(type) then f() upwards), so the type itself must sit below the race node. Walks the
     * type tree's id map (dux.eHs) and takes the deepest descendant; falls back to kYg itself.
     */
    static int findPlayerType() {
        Object races = Refl.getStatic("lft", "kYg");
        int root = races instanceof Integer ? (Integer) races : 0;
        if (root <= 0) return 0;
        int best = root, bestDepth = 0;
        try {
            Object tree = Class.forName("hsj").getMethod("bvJ").invoke(null);
            Map<?, ?> byId = (Map<?, ?>) Refl.get(tree, "eHs");
            java.lang.reflect.Method parent = tree.getClass().getMethod("f", Class.forName("fcv"));
            for (Map.Entry<?, ?> e : byId.entrySet()) {
                int t = ((Number) e.getKey()).intValue();
                if (t == root || !SensorService.isDescendant(t, root)) continue;
                int depth = 0;
                for (Object n = e.getValue(); n != null && depth < 32; n = parent.invoke(tree, n)) depth++;
                if (depth > bestDepth) { bestDepth = depth; best = t; }
            }
        } catch (Throwable ex) {
            log("services: findPlayerType: " + ex);
        }
        return best;
    }

    /** Static entry for an external hook (router, tests): a message delivered to this host, see SensorService.observeMessage. */
    public static void observeMessage(Object msg) {
        NativeServices i = instance;
        if (i != null) i.sensors.observeMessage(msg);
    }

    /**
     * [ai review 2026-10-23, notes/ai_review_2026-10-23.md section 10] The request counters were only logged on every 5000th
     * request and at most once a minute WHEN a request arrived. An AI node with nobody online goes quiet once its start-up
     * burst is answered (~9,100 requests: navmesh loads hbt, spawn-position tables dki, NPC setup); when that burst ends
     * below 10,000 the newest report in the log is the one from request 5,000, written while the spawnpoints were still
     * asking (dki 241 of 2,195), and nothing newer appears until a player's arrival brings requests again. That was the
     * "stall until a client logs in": the counters had reached 2,195 at ~25 s (StallDiag). Now a quiet minute also gets
     * the report, from this thread.
     */
    private void startIdleReport() {
        Thread t = new Thread("dfhost-services-idle-report") {
            @Override public void run() {
                while (true) {
                    try { Thread.sleep(10000L); } catch (InterruptedException e) { return; }
                    long now = System.currentTimeMillis();
                    if (now - lastReportMs < 60000L) continue;
                    lastReportMs = now;
                    try { log("services: idle report (no request-driven report for 60 s)\n" + report()); } catch (Throwable e) { log("services: idle report failed: " + e); }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** [stall diag] the counter of a request class if seen, else null (no entry is created). */
    synchronized Stat statIfAny(String cls) { return stats.get(cls); }
    synchronized int totalSeen() { return (int) total; }

    synchronized Stat stat(String cls) {
        Stat s = stats.get(cls);
        if (s == null) { s = new Stat(); stats.put(cls, s); }
        return s;
    }

    /** First MAX_UNKNOWN_LOGGED unknown requests are logged with their fields, the rest only counted. */
    void unknown(Object request, String why) {
        if (unknownLogged < MAX_UNKNOWN_LOGGED) {
            unknownLogged++;
            log("services: UNKNOWN request #" + unknownLogged + " (" + why + "): " + Refl.dump(request));
        }
    }

    // ------------------------------------------------------------------ output
    void sendResource(Object r) { sink.resource(r); }
    void sendAI(Object r) { sink.ai(r); }
    void sendResponse(Object r) { sink.response(r); }

    /** [modern ocean round 2] the highest liquid surface at (x, z) for the ship pose check (DfOceanShips); NaN = none. */
    public static float liquidTop(float x, float z) { return Ground.liquidHeight(x, z); }

    static void log(String s) {
        try { HostBridge.hostLog(s); } catch (Throwable e) { System.out.println(s); }
    }

    public synchronized String report() {
        List<Map.Entry<String, Stat>> es = new ArrayList<Map.Entry<String, Stat>>(stats.entrySet());
        Collections.sort(es, new Comparator<Map.Entry<String, Stat>>() {
            public int compare(Map.Entry<String, Stat> a, Map.Entry<String, Stat> b) { return b.getValue().seen - a.getValue().seen; }
        });
        int seen = 0, answered = 0, failed = 0, ignored = 0, unknown = 0;
        StringBuilder rows = new StringBuilder();
        for (Map.Entry<String, Stat> e : es) {
            Stat s = e.getValue();
            seen += s.seen; answered += s.answered; failed += s.failed; ignored += s.ignored; unknown += s.unknown;
            rows.append(String.format("   %-6s seen=%-7d answered=%-7d nonOK=%-7d noResponse=%-7d unknown=%d%n",
                    e.getKey(), s.seen, s.answered, s.failed, s.ignored, s.unknown));
        }
        return String.format("native services report: requests seen=%d answered=%d (of which non-OK status=%d) consumed-without-response=%d unknown=%d classes=%d"
                + " | stale pipe re-sends dropped=%d | navmeshes loaded now=%d | assemble files resolved=%d unresolved=%d | receipts=%d%n",
                seen, answered, failed, ignored, unknown, es.size(), staleResends, ai.loadedCount(), resource.resolved, resource.unresolved, requests.receipts) + rows
                + "   " + ai.navStats() + "\n"
                + "   " + sensors.report() + "\n" + "   " + walk.report() + "\n" + "   " + shooter.report() + "\n" + "   " + areaSensors.report() + "\n" +"   " + relations.report() + "\n"
                + (CombatTap.ON ? "   " + CombatTap.report() + "\n" : "")
                + (passThrough.isEmpty() ? "" : "   passed through to HostBridge (not requests): " + passThrough + "\n");
    }
}
