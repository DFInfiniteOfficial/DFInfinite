package dfhost.frontend;

import dfhost.cluster.PosData;
import dfhost.net.Record;
import dfhost.net.TransportPackets;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * [performance 2026-10-24, Source/notes/performance.md] TEST ONLY load generator + latency meter for a PRIVATE stack
 * (never the live servers). N transport-level clients (the {@link PosTest} login / world entry) stand together and stream
 * their own movement (20483 exx) at --hz; each client has its own reader thread. Measured:
 * <ul>
 * <li><b>move</b>: client A sends a position, client B receives the server's 404 jwu with exactly that position: the
 * time between = Frontend in + node link + GL tick wait + GL work + node link + Frontend out (the replication path a
 * player's movement takes to the other players). Matched on the exact 16.16 fixed-point x/z, which are unique per send.</li>
 * <li><b>ping</b>: the client pings the Frontend (2002 PingPong) every 500 ms and times the pong = the Frontend's own
 * per-record path (reader thread, record handling, logging, send) under the same load.</li>
 * </ul>
 * Output: per 10 s window and for the whole run, count / avg / p50 / p90 / p99 / max of both, plus the jwu rate.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.LoadTest --port 23100 --clients 30 --seconds 120 [--hz 10] [--radius 4]
 *      [--at x,y,z] [--warmup 20] [--tag name]
 * </pre>
 */
public final class LoadTest {
    static final int P_BRV = 368, P_IBS = 411, P_EXX = 799;

    static final class C {
        final String name;
        final int index;
        SelfTest.Login login;
        int node, serverNode, characterId;
        long systemOs, session, playerObj;
        float x, y, z;
        int step = 1;
        volatile boolean ready;
        final AtomicLong jwu = new AtomicLong();
        C(String name, int index) { this.name = name; this.index = index; }
    }

    /** Latency histogram in 0.1 ms buckets (0 .. 2 s, last bucket = longer). */
    static final class Hist {
        final long[] b = new long[20001];
        long n, sum, max;
        synchronized void add(long nanos) {
            int i = (int) Math.min(b.length - 1, Math.max(0, nanos / 100000L));
            b[i]++; n++; sum += nanos; if (nanos > max) max = nanos;
        }
        synchronized double pct(double q) {
            if (n == 0) return 0;
            long want = (long) Math.ceil(n * q), seen = 0;
            for (int i = 0; i < b.length; i++) { seen += b[i]; if (seen >= want) return i / 10.0; }
            return 2000;
        }
        synchronized String line() {
            if (n == 0) return "n=0";
            return String.format("n=%d avg %.2f p50 %.1f p90 %.1f p99 %.1f max %.1f ms", n, sum / 1e6 / n, pct(0.5), pct(0.9), pct(0.99), max / 1e6);
        }
        synchronized void reset() { Arrays.fill(b, 0); n = sum = max = 0; }
    }

    static final Hist moveWin = new Hist(), moveAll = new Hist(), pingWin = new Hist(), pingAll = new Hist();
    /** position key -> [sender index, send nanos] of positions not yet seen by every other client */
    static final ConcurrentHashMap<Long, long[]> sent = new ConcurrentHashMap<Long, long[]>();
    static final ConcurrentHashMap<Integer, Long> pings = new ConcurrentHashMap<Integer, Long>();
    static volatile boolean measuring;
    static volatile int inWorld;

    static long key(int fx, int fz) { return ((long) fx << 32) ^ (fz & 0xffffffffL); }

    public static void main(String[] args) throws Exception {
        int port = 23100, clients = 10, seconds = 60, hz = 10, warmup = 20;
        float radius = 4f;
        float[] at = null;
        String tag = "run";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--clients")) clients = Integer.parseInt(args[++i]);
            else if (args[i].equals("--seconds")) seconds = Integer.parseInt(args[++i]);
            else if (args[i].equals("--hz")) hz = Integer.parseInt(args[++i]);
            else if (args[i].equals("--warmup")) warmup = Integer.parseInt(args[++i]);
            else if (args[i].equals("--radius")) radius = Float.parseFloat(args[++i]);
            else if (args[i].equals("--tag")) tag = args[++i];
            else if (args[i].equals("--at")) { String[] p = args[++i].split(","); at = new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) }; }
        }
        final PrintStream out = System.out;
        final Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        final List<C> cs = new ArrayList<C>();
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < clients; i++) {
            C c = new C("ld" + (char) ('a' + (i % 26)) + i + "x" + (System.currentTimeMillis() % 100000), i);
            if (!enter(msgs, c, port, rnd, at, i, out)) { out.println(c.name + ": world entry failed, continuing with " + cs.size()); continue; }
            cs.add(c);
            inWorld = cs.size();
            final C fc = c;
            final Msgs own = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));   // decoding per reader thread: no shared codec state
            Thread t = new Thread("reader-" + c.name) {
                public void run() { readLoop(own, fc); }
            };
            t.setDaemon(true);
            t.start();
            out.println(String.format("[%6.1f] %s entered: node%d M=%d at [%.1f,%.1f,%.1f] player %s", (System.currentTimeMillis() - t0) / 1000.0,
                    c.name, c.node, c.characterId, c.x, c.y, c.z, dfhost.frontend.Guid.str(c.playerObj)));
        }
        out.println("clients in world: " + cs.size() + " of " + clients);
        if (cs.size() < 2) return;
        // main loop: movement at hz for every client (spread over the period), pings every 500 ms
        long start = System.nanoTime();
        long end = start + (warmup + seconds) * 1000000000L;
        long period = 1000000000L / hz, nextPing = start, nextReport = start + (warmup + 10) * 1000000000L;
        long measureFrom = start + warmup * 1000000000L;
        int pingId = 1;
        float ang = 0;
        long tick = start;
        while (System.nanoTime() < end) {
            long now = System.nanoTime();
            if (!measuring && now >= measureFrom) {
                measuring = true;
                moveWin.reset(); pingWin.reset();
                out.println("measuring from now (" + warmup + " s warm-up done)");
            }
            if (now >= tick) {
                tick += period;
                ang += 2f * (float) Math.PI / (hz * 8);
                for (C c : cs) {
                    float px = c.x + radius * (float) Math.cos(ang + c.index), pz = c.z + radius * (float) Math.sin(ang + c.index);
                    try { sendExx(msgs, c, px, c.y, pz, ang); } catch (Exception e) { out.println(c.name + ": send failed " + e); }
                }
            }
            if (now >= nextPing) {
                nextPing += 500000000L;
                for (C c : cs) {
                    int id = 100000 + (pingId++);
                    pings.put(id, System.nanoTime());
                    try { send(c, new TransportPackets.PingPong(true, id, (int) ((now - start) / 1000000L), 0).toRecord()); } catch (Exception e) { }
                }
            }
            if (now >= nextReport) {
                nextReport += 10000000000L;
                long j = 0;
                for (C c : cs) j += c.jwu.getAndSet(0);
                out.println(String.format("[%s %6.1f] move %s | ping %s | jwu %d/s | pending %d", tag, (now - start) / 1e9, moveWin.line(), pingWin.line(), j / 10, sent.size()));
                moveWin.reset(); pingWin.reset();
            }
            long sleep = Math.min(tick, nextPing) - System.nanoTime();
            if (sleep > 0) Thread.sleep(sleep / 1000000L, (int) (sleep % 1000000L));
        }
        out.println(String.format("RESULT %s clients=%d hz=%d seconds=%d | move %s | ping %s", tag, cs.size(), hz, seconds, moveAll.line(), pingAll.line()));
        for (C c : cs) { try { c.login.c.close(); } catch (Exception e) { } }
        System.exit(0);
    }

    static void send(C c, Record r) throws Exception {
        synchronized (c) { c.login.c.send(r); }   // the client cipher is a stream: one sender at a time
    }

    static void readLoop(Msgs msgs, C c) {
        try {
            while (true) {
                Record r = c.login.c.next(1000);
                if (r == null) continue;
                long now = System.nanoTime();
                if (r.type == TransportPackets.PING_PONG && r.payload.length >= 17) {
                    TransportPackets.PingPong p = TransportPackets.PingPong.parse(r.payload);
                    if (r.payload[0] != 0) {
                        send(c, new TransportPackets.PingPong(false, p.id, p.time, SelfTest.CLIENT_FPS).toRecord());
                    } else {
                        Long t = pings.remove(p.id);
                        if (t != null && measuring) { pingWin.add(now - t); pingAll.add(now - t); }
                    }
                    continue;
                }
                if (r.type == PosData.JWU) {
                    c.jwu.incrementAndGet();
                    Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                    Object ess = msgs.get(m, "jTC");
                    int fx = PosTest.fieldInt(ess, "fAe"), fz = PosTest.fieldInt(ess, "fAg");
                    long[] s = sent.get(key(fx, fz));
                    if (s != null && s[0] != c.index) {
                        if (measuring) { moveWin.add(now - s[1]); moveAll.add(now - s[1]); }
                        synchronized (s) { if (++s[2] >= inWorld - 1) sent.remove(key(fx, fz)); }
                    }
                }
            }
        } catch (Exception e) {
            System.out.println(c.name + ": reader ended: " + e);
        }
    }

    static void sendExx(Msgs msgs, C c, float x, float y, float z, float yaw) throws Exception {
        long dst = dfhost.frontend.Guid.make(c.serverNode, dfhost.frontend.Guid.os(c.playerObj), dfhost.frontend.Guid.obj(c.playerObj));
        long src = dfhost.frontend.Guid.make(c.node, c.characterId, 1000004);
        Object exx = msgs.create(P_EXX, src, dst);
        Class<?> mqClass = Class.forName("mq");
        java.lang.reflect.Constructor<?> ctor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class,
                float.class, float.class, float.class, float.class, boolean.class);
        ctor.setAccessible(true);
        float half = yaw / 2;
        int fx = (int) (x * 65536f), fy = (int) (y * 65536f), fz = (int) (z * 65536f);
        Object mq = ctor.newInstance(c.step++, fx, fy, fz, 0f, (float) Math.sin(half), 0f, (float) Math.cos(half), false);
        msgs.set(exx, "aQa", mq);
        Record r = SelfTest.toRecord(msgs.toFrame(exx));
        if (sent.size() < 200000) sent.put(key(fx, fz), new long[] { c.index, System.nanoTime(), 0 });
        send(c, r);
    }

    static Record awaitEither(Msgs msgs, PosTest.Client c, int a, int b, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while ((r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            PosTest.note(msgs, c, r);
            if (r.type == a || r.type == b) return r;
            if (System.currentTimeMillis() >= end) break;
        }
        return null;
    }

    /** Login, character creation, world entry exactly as PosTest; leaves the client standing at its spot. */
    static boolean enter(Msgs msgs, C c, int port, Random rnd, float[] at, int i, PrintStream out) throws Exception {
        PosTest.Client pc = new PosTest.Client(c.name);
        pc.login = SelfTest.login(port, c.name, "testpass", 0);
        c.login = pc.login;
        if (pc.login.resp == null) { out.println(c.name + ": no 2008 (fatal " + pc.login.fatal + ")"); return false; }
        pc.login.c.s.setTcpNoDelay(true);   // the measurement must not include Nagle on the test client's side
        c.node = pc.node = pc.login.resp.clientNodeId;
        c.serverNode = pc.serverNode = pc.login.resp.value34;
        int s = c.serverNode;
        c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
        dfhost.net.SelfTest.SimClient sc = pc.login.c;
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna, "gQ", 0L);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        Record ak = null;
        for (int attempt = 0; attempt < 3 && ak == null; attempt++) {   // a refused name (265 fjo) gets a new random name
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
            msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(rnd), SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            ak = awaitEither(msgs, pc, Msgs.P_AKJ, Msgs.P_FJO, 60000);
            if (ak != null && ak.type == Msgs.P_FJO) { out.println(c.name + ": 265 fjo after character create, retrying"); ak = null; }
        }
        if (ak == null) { out.println(c.name + ": no 263 akj; got " + pc.got); return false; }
        long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
        c.characterId = pc.characterId = Guid.os(gq);
        Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna2, "gQ", gq);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
        Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
        msgs.set(khi, "M", c.characterId);
        sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        Record ibs = PosTest.await(msgs, pc, P_IBS, 60000);
        if (ibs == null) { out.println(c.name + ": no 11035 ibs; got " + pc.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
        if (at != null) { c.x = at[0]; c.y = at[1]; c.z = at[2]; }
        c.x += (i % 8) * 2f;   // a small grid, 2 m apart: everybody inside everybody's AOI
        c.z += (i / 8) * 2f;
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = PosTest.await(msgs, pc, 50, 30000);
        if (dfu == null) { out.println(c.name + ": no 11027 dfu; got " + pc.got); return false; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        PosTest.pump(msgs, pc, 1500);
        c.playerObj = pc.playerObj;
        if (c.playerObj == 0) { out.println(c.name + ": player object not announced; got " + pc.got); return false; }
        return true;
    }
}
