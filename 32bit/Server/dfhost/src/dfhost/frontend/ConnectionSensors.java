package dfhost.frontend;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import dfhost.cluster.NodeLink;
import dfhost.net.ServerSideHandshake;

/**
 * The native connection-statistics service at {@code (N,1800,2)}: SFMiddlewareConnectionSensorRequest 266 bsu
 * {awN, NodeID, pt, ab, cOK} in, SFMiddlewareConnectionSensorResponse 267 fjm {pt, ab, fm} and periodic
 * SFMiddlewareConnectionSensorEvent 268 dgc out. Contract (notes/frontend_services_impl.md section 2), from
 * Net::ConnectionManager in sfmiddleware.dll:
 * <ul>
 * <li>FUN_00a7cbf0 dispatches on awN: 0 AddSensor (FUN_00a7cde0), 1 UpdateSensor (FUN_00a7d030), 2 DeleteSensor
 *     (FUN_00a7d370), else "Invalid SFMiddlewareConnectionSensorRequest Action".</li>
 * <li>Add: interval cOK &lt; 100 ms or no connection -&gt; fm = false, ab = 0. Otherwise a new sensor GUID ab, the
 *     notify target is the request's <b>from</b> GUID (not pt), first event at now + cOK. pt is only echoed.</li>
 * <li>Update: unknown ab -&gt; "Couldn't find a sensor with guid", fm = false; a different NodeID -&gt; "not
 *     supported"; cOK &lt; 100 -&gt; "Interval to low"; else the interval is changed, fm = true.</li>
 * <li>Delete: the sensor is removed; the response carries fm = false (the native never sets it there).</li>
 * <li>Every response goes to the request's from GUID, and only when that is not RESERVED (GL lfu.cleanUp sends
 *     its delete from RESERVED and gets no answer).</li>
 * <li>Event (FUN_00a7c190), every cOK ms to the sensor's target: eqm BPSIn and eqn BPSOut = bytes of the last
 *     1000 ms, eqq ImmediateFPS = the peer's ping/pong u32 @0x0d (connection +0x20), eqo ImmediateLatency =
 *     last round trip or the age of the outstanding ping, eqr MinimumLatency, eqp StabilizedLatency = mean of
 *     the last 180 round trips, ab = sensor GUID. A connection that is gone reports -1 in every counter.</li>
 * </ul>
 * Frontend choices [I]: a request at the client's own {@code (C,1800,2)} (client ddz, NodeID 0) is answered as the
 * client's own native would: from the client's side (In = bytes we sent it, FPS = our own @0x0d value, 0). A
 * request at {@code (65533,1800,2)} ("all Frontends") or {@code (1,1800,2)} from a node (GL lfu, NodeID = the
 * subscriber's client node) is answered from the Frontend's side of that client's connection (In = bytes the
 * client sent us, FPS = what the client reports). A NodeID that is a linked node uses the link's byte counters
 * (no latency on node links: 0).
 */
final class ConnectionSensors {

    /** Delivers a native-service output record (client socket or node link). */
    interface Out {
        boolean deliver(int proxyId, byte[] payload, long src, long dst, String what);

        void log(String msg);
    }

    static final int MIN_INTERVAL_MS = 100;
    static final int ACTION_ADD = 0, ACTION_UPDATE = 1, ACTION_DELETE = 2;

    static final class Sensor {
        final long guid;
        /** The request's from GUID: where responses and events go. */
        final long target;
        final long pt;
        /** NodeID as requested (0 = the requester's own connection). */
        final int requestedNode;
        /** Measured: a client node (session) or a linked node. */
        final int measuredNode;
        final boolean clientSide;
        /** Requester's client node, or -1 when a node asked. */
        final int requesterClient;
        final int requesterNode;
        /** Source GUID of our responses/events. */
        final long serviceGuid;
        volatile int intervalMs;
        volatile long nextDue;
        volatile long events;

        Sensor(long guid, long target, long pt, int requestedNode, int measuredNode, boolean clientSide, int requesterClient,
                int requesterNode, long serviceGuid, int intervalMs, long now) {
            this.guid = guid;
            this.target = target;
            this.pt = pt;
            this.requestedNode = requestedNode;
            this.measuredNode = measuredNode;
            this.clientSide = clientSide;
            this.requesterClient = requesterClient;
            this.requesterNode = requesterNode;
            this.serviceGuid = serviceGuid;
            this.intervalMs = intervalMs;
            this.nextDue = now + intervalMs;
        }

        public String toString() {
            return "sensor " + Guid.str(guid) + " of node" + measuredNode + (clientSide ? " (client side)" : "") + " every "
                    + intervalMs + " ms -> " + Guid.str(target);
        }
    }

    /** One measured connection's byte samples (time, in, out) of the last ~1.2 s. */
    static final class Window {
        final Deque<long[]> samples = new ArrayDeque<long[]>();

        synchronized void add(long now, long in, long out) {
            samples.addLast(new long[] {now, in, out});
            while (samples.size() > 2 && samples.peekFirst()[0] < now - 1200) {
                samples.removeFirst();
            }
        }

        /** {bytes in per second, bytes out per second} over the last 1000 ms. */
        synchronized long[] rates(long now, long in, long out) {
            long[] base = null;
            for (long[] s : samples) {
                if (s[0] >= now - 1000) {
                    base = s;
                    break;
                }
            }
            if (base == null || now - base[0] < 50) {
                return new long[] {0, 0};
            }
            long dt = Math.max(1, now - base[0]);
            // the native reports the bytes of the last second; scale a younger window up to one second
            return new long[] {(in - base[1]) * 1000 / dt, (out - base[2]) * 1000 / dt};
        }
    }

    private final FrontendHost host;
    private final Msgs msgs;
    private final Out out;
    private final int ownNode;
    private final Map<Long, Sensor> sensors = new ConcurrentHashMap<Long, Sensor>();
    private final Map<String, Window> windows = new ConcurrentHashMap<String, Window>();
    private final AtomicLong nextGuid = new AtomicLong(1);
    final AtomicLong requests = new AtomicLong(), responses = new AtomicLong(), events = new AtomicLong(),
            refused = new AtomicLong();
    private volatile boolean running;
    private Thread thread;

    ConnectionSensors(FrontendHost host, Msgs msgs, int ownNode, Out out) {
        this.host = host;
        this.msgs = msgs;
        this.ownNode = ownNode;
        this.out = out;
    }

    void start() {
        running = true;
        thread = new Thread("fe-connection-sensors") {
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(50);
                        tick(System.currentTimeMillis());
                    } catch (InterruptedException e) {
                        return;
                    } catch (Throwable t) {
                        out.log("connection sensors: " + t);
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    int size() {
        return sensors.size();
    }

    List<Sensor> list() {
        return new ArrayList<Sensor>(sensors.values());
    }

    // ------------------------------------------------------------------ requests

    /**
     * A 266 bsu addressed to one of our (N,1800,2) services. {@code requester} is the client session it came from
     * (null when a node sent it).
     */
    void onRequest(byte[] payload, long src, long dst, ClientSession requester) {
        requests.incrementAndGet();
        Object m;
        int action, nodeId, interval;
        long pt, ab;
        try {
            m = msgs.decode(Msgs.P_BSU, payload, src, dst);
            action = msgs.getInt(m, "awN");
            nodeId = msgs.getInt(m, "NodeID");
            interval = msgs.getInt(m, "cOK");
            pt = msgs.getGuid(m, "pt");
            ab = msgs.getGuid(m, "ab");
        } catch (Exception e) {
            out.log("266 bsu undecodable from " + Guid.str(src) + ": " + e);
            return;
        }
        long service = serviceGuid(dst);
        String who = requester != null ? "client node" + requester.nodeId : "node" + Guid.node(src);
        long now = System.currentTimeMillis();
        if (action == ACTION_ADD) {
            int measured;
            boolean clientSide;
            int reqNode = requester != null ? requester.nodeId : Guid.node(src);
            if (nodeId == 0 || (requester != null && nodeId == requester.nodeId)) {
                measured = reqNode;
                clientSide = requester != null;
            } else {
                measured = nodeId;
                clientSide = false;
            }
            boolean known = connectionExists(measured);
            boolean ok = interval >= MIN_INTERVAL_MS && known;
            long guid = 0;
            if (ok) {
                guid = newSensorGuid();
                Sensor s = new Sensor(guid, src, pt, nodeId, measured, clientSide, requester != null ? requester.nodeId : -1,
                        reqNode, service, interval, now);
                sensors.put(guid, s);
                sample(measured, now);
                out.log("266 AddSensor from " + who + " " + Guid.str(src) + " (NodeID " + nodeId + ", every " + interval
                        + " ms) -> " + s);
            } else {
                refused.incrementAndGet();
                out.log("266 AddSensor from " + who + " " + Guid.str(src) + " refused: " + (interval < MIN_INTERVAL_MS
                        ? "interval " + interval + " < " + MIN_INTERVAL_MS : "no connection for node" + measured));
            }
            respond(service, src, pt, guid, ok);
            return;
        }
        Sensor s = sensors.get(ab);
        if (action == ACTION_UPDATE) {
            boolean ok = false;
            if (s == null) {
                out.log("266 UpdateSensor from " + who + ": Couldn't find a sensor with guid " + Guid.str(ab));
            } else if (nodeId != s.requestedNode) {
                out.log("266 UpdateSensor " + Guid.str(ab) + ": old NodeID " + s.requestedNode + " new NodeID " + nodeId
                        + " - not supported");
            } else if (interval < MIN_INTERVAL_MS) {
                out.log("266 UpdateSensor " + Guid.str(ab) + ": Interval " + interval + " - Interval to low");
            } else {
                s.intervalMs = interval;
                s.nextDue = now + interval;
                ok = true;
                out.log("266 UpdateSensor " + s);
            }
            respond(service, src, pt, ab, ok);
            return;
        }
        if (action == ACTION_DELETE) {
            if (s == null) {
                out.log("266 DeleteSensor from " + who + ": Couldn't find a sensor with guid " + Guid.str(ab));
            } else {
                sensors.remove(ab);
                out.log("266 DeleteSensor " + s + " after " + s.events + " events");
            }
            respond(service, src, pt, ab, false);   // the native leaves fm false on delete
            return;
        }
        out.log("Invalid SFMiddlewareConnectionSensorRequest Action " + action + " from " + who);
    }

    private long serviceGuid(long dst) {
        int n = Guid.node(dst);
        if (Guid.isPseudoNode(n) || n == 0) {
            return Guid.make(ownNode, Guid.NATIVE_OS, 2);
        }
        return Guid.make(n, Guid.NATIVE_OS, 2);
    }

    /** Sensor GUIDs live on the Frontend's node so a node's delete to (ab.node,1800,2) comes back here [I]. */
    private long newSensorGuid() {
        long n = nextGuid.getAndIncrement();
        return Guid.make(ownNode, 1801, (int) (n & 0xfffff));
    }

    private void respond(long service, long to, long pt, long ab, boolean ok) {
        if (to == -1L || to == 0) {
            return;   // FUN_00a7cde0 & co.: no response to a RESERVED sender
        }
        try {
            Object r = msgs.create(Msgs.P_FJM, service, to);
            msgs.set(r, "pt", pt);
            msgs.set(r, "ab", ab);
            msgs.set(r, "fm", ok);
            NodeLink.Frame f = msgs.toFrame(r);
            if (out.deliver(f.proxyId, f.payload, f.src, f.dst, "267 fjm")) {
                responses.incrementAndGet();
            }
        } catch (Exception e) {
            out.log("267 fjm failed: " + e);
        }
    }

    // ------------------------------------------------------------------ events

    private boolean connectionExists(int node) {
        if (Guid.isClientNode(node)) {
            ClientSession s = host.session(node);
            return s != null && s.state != ClientSession.State.CLOSED;
        }
        return host.links() != null && host.links().isConnected(node);
    }

    /** Current cumulative {in, out} of a measured connection (Frontend side), or null if it is gone. */
    private long[] counters(int node) {
        if (Guid.isClientNode(node)) {
            ClientSession s = host.session(node);
            if (s == null || s.state == ClientSession.State.CLOSED) {
                return null;
            }
            ServerSideHandshake.Stats st = s.conn.stats();
            return new long[] {st.bytesIn, st.bytesOut};
        }
        NodeLink l = host.links() == null ? null : host.links().link(node);
        if (l == null || !l.isConnected()) {
            return null;
        }
        return new long[] {l.bytesIn, l.bytesOut};
    }

    private void sample(int node, long now) {
        long[] c = counters(node);
        if (c == null) {
            windows.remove(key(node));
            return;
        }
        Window w = windows.get(key(node));
        if (w == null) {
            w = new Window();
            windows.put(key(node), w);
        }
        w.add(now, c[0], c[1]);
    }

    private static String key(int node) {
        return "n" + node;
    }

    void tick(long now) {
        if (sensors.isEmpty()) {
            if (!windows.isEmpty()) {
                windows.clear();
            }
            return;
        }
        java.util.Set<Integer> measured = new java.util.HashSet<Integer>();
        for (Sensor s : sensors.values()) {
            measured.add(s.measuredNode);
        }
        for (Integer n : measured) {
            sample(n, now);
        }
        for (Sensor s : sensors.values()) {
            if (s.requesterClient < 0 && host.links() != null && !host.links().isConnected(s.requesterNode)) {
                sensors.remove(s.guid);
                out.log("connection sensor dropped, the link to its requester node" + s.requesterNode + " is down: " + s);
                continue;
            }
            if (now < s.nextDue) {
                continue;
            }
            s.nextDue += s.intervalMs;
            if (s.nextDue <= now) {
                s.nextDue = now + s.intervalMs;   // we fell behind: no burst of catch-up events
            }
            sendEvent(s, now);
        }
    }

    /** The values of one event: {eqm, eqn, eqq, eqo, eqr, eqp}; -1 everywhere when the connection is gone. */
    long[] values(Sensor s, long now) {
        long[] c = counters(s.measuredNode);
        if (c == null) {
            return new long[] {-1, -1, -1, -1, -1, -1};
        }
        Window w = windows.get(key(s.measuredNode));
        long[] r = w == null ? new long[] {0, 0} : w.rates(now, c[0], c[1]);
        long fps = 0, immediate = 0, min = 0, stabilized = 0;
        if (Guid.isClientNode(s.measuredNode)) {
            ClientSession cs = host.session(s.measuredNode);
            if (cs != null) {
                ServerSideHandshake.Stats st = cs.conn.stats();
                immediate = st.immediateRttMs(now);
                min = Math.max(0, st.minRttMs);
                stabilized = Math.max(0, st.stabilizedRttMs());
                fps = s.clientSide ? 0 : st.peerExtra;   // client side: the peer is us, and we report 0 [I]
            }
        }
        long in = s.clientSide ? r[1] : r[0], outRate = s.clientSide ? r[0] : r[1];
        return new long[] {in, outRate, fps, immediate, min, stabilized};
    }

    private void sendEvent(Sensor s, long now) {
        long[] v = values(s, now);
        try {
            Object e = msgs.create(Msgs.P_DGC, s.serviceGuid, s.target);
            msgs.set(e, "eqm", (int) v[0]);
            msgs.set(e, "eqn", (int) v[1]);
            msgs.set(e, "eqq", (int) v[2]);
            msgs.set(e, "eqo", (int) v[3]);
            msgs.set(e, "eqr", (int) v[4]);
            msgs.set(e, "ab", s.guid);
            msgs.set(e, "eqp", (int) v[5]);
            NodeLink.Frame f = msgs.toFrame(e);
            boolean sent = out.deliver(f.proxyId, f.payload, f.src, f.dst, "268 dgc");
            if (sent) {
                s.events++;
                long n = events.incrementAndGet();
                if (s.events <= 2 || s.events % 120 == 0) {
                    out.log("268 dgc #" + s.events + " " + s + ": " + msgs.describe(e) + (n == 1 ? " (first event)" : ""));
                }
            } else if (s.requesterClient >= 0) {
                sensors.remove(s.guid);   // the requesting client is gone
            }
        } catch (Exception ex) {
            out.log("268 dgc failed for " + s + ": " + ex);
        }
    }

    /** Drops the sensors a client asked for (its connection closed). */
    void onClientClosed(int clientNode) {
        for (Sensor s : sensors.values()) {
            if (s.requesterClient == clientNode) {
                sensors.remove(s.guid);
            }
        }
        windows.remove(key(clientNode));
    }

    String report() {
        return sensors.size() + " connection sensor(s), " + requests.get() + " requests, " + responses.get() + " 267, "
                + events.get() + " 268 events, " + refused.get() + " refused";
    }
}
