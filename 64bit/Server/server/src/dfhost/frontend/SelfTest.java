package dfhost.frontend;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

import dfhost.cluster.NodeLink;
import dfhost.net.Handshake;
import dfhost.net.QuickLZ;
import dfhost.net.Record;
import dfhost.net.TransportPackets;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * Loopback test of the Frontend host: a fake gld node host (NodeLink listener that answers 269 the way
 * ewj.a(gxb) does: same message back to the sender, from = (101,8,8), lf = chosen node) and the transport
 * SelfTest's simulated client logging in through {@link FrontendHost}.
 *
 * <pre>java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.frontend.SelfTest [-v]</pre>
 */
public final class SelfTest {
    static boolean verbose;
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
        }
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    /** Answer the fake gld gives a creation-mode (M = 0) client: a GL node id that is not a default anywhere. */
    static final int CREATION_NODE = 307;
    static final long GLD = Guid.make(101, 8, 8);

    // ================================================================== fake gld node host

    static final class FakeGld implements NodeLink.Listener {
        final Msgs msgs;
        final NodeLink link;
        final List<NodeLink.Frame> frames = new ArrayList<NodeLink.Frame>();
        volatile boolean silent;
        volatile boolean connected;

        FakeGld(Msgs msgs, int port) {
            this.msgs = msgs;
            this.link = NodeLink.listen("fake-gld", port, this);
        }

        public void onFrame(NodeLink l, NodeLink.Frame f) {
            synchronized (frames) {
                frames.add(f);
                frames.notifyAll();
            }
            if (f.proxyId == Msgs.P_GXB && !silent) {
                try {
                    // ewj.a(gxb): gxb2.hD(gxb2.cC()); gxb2.l(this.getGUID()); gxb2.lf = n3; send
                    Object q = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                    int m = msgs.getInt(q, "M");
                    msgs.setHeaderGuid(q, 1, f.src);
                    msgs.setHeaderGuid(q, 0, GLD);
                    msgs.set(q, "lf", m == 0 ? CREATION_NODE : Guid.homeNode(m));
                    link.send(msgs.toFrame(q));
                } catch (Exception e) {
                    System.out.println("fake gld: " + e);
                }
            }
        }

        public void onState(NodeLink l, String state) {
            connected = state.startsWith("connected");
            if (verbose) {
                System.out.println("fake gld link: " + state);
            }
        }

        /** Removes and returns the first frame of this proxy id, waiting up to timeoutMs. */
        NodeLink.Frame await(int proxyId, long timeoutMs) throws InterruptedException {
            long end = System.currentTimeMillis() + timeoutMs;
            synchronized (frames) {
                while (true) {
                    for (Iterator<NodeLink.Frame> it = frames.iterator(); it.hasNext();) {
                        NodeLink.Frame f = it.next();
                        if (f.proxyId == proxyId) {
                            it.remove();
                            return f;
                        }
                    }
                    long left = end - System.currentTimeMillis();
                    if (left <= 0) {
                        return null;
                    }
                    frames.wait(left);
                }
            }
        }

        void send(Object msg) throws Exception {
            link.send(msgs.toFrame(msg));
        }
    }

    // ================================================================== simulated client login

    static final class Login {
        dfhost.net.SelfTest.SimClient c;
        TransportPackets.ConnectionSetupResponse resp;
        String fatal;
        int fileKeys;
    }

    static Login login(int port, String name, String password, int lobbyM) throws Exception {
        Login l = new Login();
        dfhost.net.SelfTest.SimClient c = new dfhost.net.SelfTest.SimClient(port);
        l.c = c;
        c.send(new Record(TransportPackets.INITIALIZE, new TransportPackets.Initialize(3, 0x25, 0, 1, 1).toPayload()));
        c.expect(TransportPackets.INITIALIZE, 3000, null);
        c.send(new Record(TransportPackets.CONNECTION_SETUP_REQUEST,
                new TransportPackets.ConnectionSetupRequest(name, lobbyM, System.getProperty("dfhost.test.token", "TOKEN-A")).toPayload()));   // [security 2026-11-01] -Ddfhost.test.token=df64... on a modern-ocean server
        List<Record> early = new ArrayList<Record>();
        Record ar = c.expect(TransportPackets.AUTHENTICATION_REQUEST, 3000, early);
        if (ar == null) {
            return l;
        }
        for (Record e : early) {
            answerPing(c, e);   // the Frontend pings from the client's Initialize on, and waits for each pong
        }
        early.clear();
        String secret = Handshake.secretFromPassword(password);
        byte[] d = Handshake.authDigest(ar.payload, secret, name, Handshake.Order.OBSERVED);
        c.send(TransportPackets.authenticationResponse(d));
        Record r;
        try {
            while ((r = c.next(4000)) != null) {
                if (r.type == TransportPackets.FATAL_ERROR) {
                    l.fatal = TransportPackets.parseFatalError(r.payload);
                    return l;
                }
                if (r.type == TransportPackets.CONNECTION_SETUP_RESPONSE) {
                    l.resp = TransportPackets.ConnectionSetupResponse.parse(r.payload);
                    break;
                }
                if (r.type == TransportPackets.PING_PONG) {
                    early.add(r);   // answered once the ciphers are in (the Frontend switches when it sends 2008)
                }
            }
        } catch (EOFException e) {
            return l;
        }
        if (l.resp == null) {
            return l;
        }
        Handshake.SessionKeys k = Handshake.deriveKeys(l.resp.head16, name, secret, ar.payload, d, Handshake.Order.OBSERVED);
        c.send.install(new QuickLZ.Compressor(), Handshake.newCipher(false, k.clientSendKey));
        c.recv.install(new QuickLZ.Decompressor(), Handshake.newCipher(false, k.clientRecvKey));
        c.send(new TransportPackets.PingPong(true, 7, 100, 0).toRecord());
        for (Record e : early) {
            answerPing(c, e);
        }
        List<Record> other = new ArrayList<Record>();
        while (l.fileKeys < 4 && (r = c.next(3000)) != null) {
            if (r.type == TransportPackets.FILE_KEY) {
                l.fileKeys++;
            } else if (r.type != TransportPackets.PING_PONG) {
                other.add(r);
            } else {
                answerPing(c, r);
            }
        }
        c.inbox.addAll(0, other);
        return l;
    }

    /** Next non-transport record at the client (pings/pongs skipped). */
    static Record nextApp(dfhost.net.SelfTest.SimClient c, long timeoutMs) throws IOException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (true) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return null;
            }
            Record r = c.next(left);
            if (r == null || r.type < TransportPackets.INITIALIZE || r.type > TransportPackets.DELIVERY_ERROR) {
                return r;
            }
            answerPing(c, r);
        }
    }

    /** Answers a Frontend ping like the client does: same id/time, our "FPS" in @0x0d. */
    static void answerPing(dfhost.net.SelfTest.SimClient c, Record r) throws IOException {
        if (r.type == TransportPackets.PING_PONG && r.payload.length >= 17 && r.payload[0] != 0) {
            TransportPackets.PingPong p = TransportPackets.PingPong.parse(r.payload);
            c.send(new TransportPackets.PingPong(false, p.id, p.time, CLIENT_FPS).toRecord());
        }
    }

    /** What the simulated client reports in the u32 @0x0d of its pongs (the native's "ImmediateFPS"). */
    static final int CLIENT_FPS = 61;

    /** Next application record of this type at the client (others are skipped), or null. */
    static Record nextOfType(dfhost.net.SelfTest.SimClient c, int type, long timeoutMs) throws IOException {
        long end = System.currentTimeMillis() + timeoutMs;
        Record r;
        while ((r = nextApp(c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            if (r.type == type) {
                return r;
            }
            if (System.currentTimeMillis() >= end) {
                return null;
            }
        }
        return null;
    }

    /** Keeps answering the Frontend's pings for a while (no application record expected). */
    static void pump(dfhost.net.SelfTest.SimClient c, long ms) throws IOException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Record r = nextApp(c, Math.max(1, end - System.currentTimeMillis()));
            if (r != null) {
                c.inbox.addLast(r);
                return;
            }
        }
    }

    static NodeLink.Frame bsu(Msgs msgs, long src, long dst, int action, int nodeId, long pt, long ab, int interval)
            throws Exception {
        Object m = msgs.create(Msgs.P_BSU, src, dst);
        msgs.set(m, "awN", action);
        msgs.set(m, "NodeID", nodeId);
        msgs.set(m, "pt", pt);
        msgs.set(m, "ab", ab);
        msgs.set(m, "cOK", interval);
        return msgs.toFrame(m);
    }

    static Record toRecord(NodeLink.Frame f) {
        return new Record(f.proxyId, f.payload, f.src, f.dst);
    }

    static int freePort() throws IOException {
        ServerSocket s = new ServerSocket(0);
        int p = s.getLocalPort();
        s.close();
        return p;
    }

    // ================================================================== test

    /**
     * Live check against real node hosts (nothing is launched here; start the gld/GL hosts first):
     * {@code SelfTest --live [gldPort=31101] [listen=300@31001]}. Logs a simulated client in (M = 0), sends a 262
     * evo, prints every record that comes back, disconnects.
     */
    static void live(String[] args) throws Exception {
        int gldPort = args.length > 1 ? Integer.parseInt(args[1]) : 31101;
        String listen = args.length > 2 ? args[2] : "300@31001";
        File dir = new File(System.getProperty("java.io.tmpdir"), "dfhost_frontend_live");
        dir.mkdirs();
        FrontendHost.Config cfg = new FrontendHost.Config();
        cfg.clientPort = 0;
        cfg.bind = "127.0.0.1";
        cfg.peers = "101=127.0.0.1:" + gldPort;
        cfg.listen = listen;
        cfg.password = "testpass";
        cfg.accountsFile = new File(dir, "accounts.properties");
        cfg.gldTimeoutMs = 10000;
        cfg.logFile = dfhost.Home.path("data/frontend_host_live.log");
        cfg.decodeAll = true;
        cfg.fileKeyDelayMs = 2000;
        FrontendHost fe = new FrontendHost(cfg);
        fe.start();
        try {
            check("[live] node link to the gld comes up", fe.links().awaitConnected(101, 60000));
            Thread.sleep(3000);   // let the gld finish booting (koe, READY)
            String name = "live" + (System.currentTimeMillis() % 100000);
            Login a = login(fe.clientPort(), name, "testpass", 0);
            check("[live] 2008 from the real gld: " + (a.resp == null ? "none (fatal " + a.fatal + ")" : a.resp),
                    a.resp != null && a.resp.clientNodeId == 1024 && a.resp.value34 >= 300 && a.resp.value34 <= 399);
            if (a.resp != null) {
                Msgs msgs = fe.msgs();
                Object evo = msgs.create(Msgs.P_EVO, Guid.make(1024, 21, 3), Guid.make(1024, 1, 1));
                msgs.set(evo, "dSl", "<SFCharacterSheet/>");
                NodeLink.Frame ef = msgs.toFrame(evo);
                a.c.send(new Record(ef.proxyId, ef.payload, ef.src, ef.dst));
                long end = System.currentTimeMillis() + 8000;
                Record r;
                while ((r = nextApp(a.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
                    System.out.println("[live] client got " + msgs.name(r.type) + " " + Guid.str(r.src) + " -> " + Guid.str(r.dst));
                }
                a.c.close();
                Thread.sleep(2000);
            }
        } finally {
            fe.stop();
        }
        System.out.println("live: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    // ================================================================== live native-services check

    /** One simulated client going from login to "in the world" (character creation, 11035, 11036/11027/11028). */
    static final class LiveClient {
        final String name;
        Login login;
        int node;
        long systemOs, session;
        int characterId;
        final java.util.Map<String, Integer> got = new java.util.TreeMap<String, Integer>();
        int groupCopies;
        final List<Record> parked = new ArrayList<Record>();

        LiveClient(String name) {
            this.name = name;
        }

        void note(Msgs msgs, Record r) {
            String k = msgs.name(r.type);
            Integer n = got.get(k);
            got.put(k, n == null ? 1 : n + 1);
        }
    }

    /** Waits for a record type at a live client, counting (and printing) what else arrives. */
    static Record liveAwait(Msgs msgs, LiveClient lc, int type, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while ((r = nextApp(lc.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            lc.note(msgs, r);
            if (r.type == type) {
                return r;
            }
            if (System.currentTimeMillis() >= end) {
                break;
            }
        }
        return null;
    }

    static String characterSheet(String first, String last) {
        try {
            spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet s =
                    new spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet();
            s.setFirstName(first);
            s.setLastName(last);
            s.setRace(3);
            s.setGender(1);
            s.setFeatures(new ArrayList<Object>());
            s.setBindstoneName("");
            s.setSkinToneValue(0f);
            s.setHairColorValue(0f);
            return (String) Class.forName("jcl").getMethod("a", spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet.class)
                    .invoke(null, s);
        } catch (Throwable t) {
            throw new RuntimeException("jcl.a: " + t, t);
        }
    }

    static String randomName(Random rnd) {
        StringBuilder sb = new StringBuilder();
        sb.append((char) ('A' + rnd.nextInt(26)));
        for (int i = 0; i < 6; i++) {
            sb.append((char) ('a' + rnd.nextInt(26)));
        }
        return sb.toString();
    }

    /**
     * {@code SelfTest --services-live clientPort gldPort node@listenPort accountsFile logFile}: a Frontend in this JVM
     * against a real gld + GL (+ DB gate) started separately on test ports; two simulated clients create a character
     * each, log in and complete the spawn handshake, so the GL subscribes connection sensors (266), builds multicast
     * groups (281) and sends to them. Prints what each client received and the Frontend's service counters.
     */
    static void servicesLive(String[] args) throws Exception {
        FrontendHost.Config cfg = new FrontendHost.Config();
        cfg.clientPort = Integer.parseInt(args[1]);
        cfg.bind = "127.0.0.1";
        cfg.peers = "101=127.0.0.1:" + args[2];
        cfg.listen = args[3];
        cfg.password = "testpass";
        cfg.accountsFile = new File(args[4]);
        cfg.logFile = args[5];
        cfg.gldTimeoutMs = 15000;
        cfg.fileKeyDelayMs = 2000;
        cfg.echoToStdout = false;
        // a fresh client NodeID range per run: the GL keeps a closed client's subscriber for its 40 s logout
        cfg.clientNodeMin = 1024 + (int) (System.currentTimeMillis() / 1000 % 400) * 2;
        FrontendHost fe = new FrontendHost(cfg);
        fe.start();
        Msgs msgs = fe.msgs();
        Random rnd = new Random();
        List<LiveClient> clients = new ArrayList<LiveClient>();
        try {
            check("[services-live] node link to the gld comes up", fe.links().awaitConnected(101, 60000));
            Thread.sleep(2000);
            for (int i = 0; i < 2; i++) {
                LiveClient lc = new LiveClient("svc" + (char) ('a' + i) + (System.currentTimeMillis() % 100000));
                clients.add(lc);
                lc.login = login(fe.clientPort(), lc.name, "testpass", 0);
                check("[services-live] " + lc.name + " gets 2008" + (lc.login.resp == null ? " (fatal " + lc.login.fatal + ")"
                        : ": NodeID " + lc.login.resp.clientNodeId + ", server node " + lc.login.resp.value34),
                        lc.login.resp != null);
                if (lc.login.resp == null) {
                    return;
                }
                lc.node = lc.login.resp.clientNodeId;
                int s = lc.login.resp.value34;
                lc.systemOs = Guid.make(lc.node, 50 + Guid.osOffset(s), 0);
                dfhost.net.SelfTest.SimClient c = lc.login.c;
                long ddz = Guid.make(lc.node, 14, 102);
                // the client's first records: 266 (ddz.initialize), 264 bna (gQ 0), then 262 evo on "create"
                c.send(toRecord(bsu(msgs, ddz, Guid.make(lc.node, 1800, 2), 0, 0, Guid.make(lc.node, 50 + Guid.osOffset(s), 0),
                        -1L, 500)));
                Object bna = msgs.create(Msgs.P_BNA, Guid.make(lc.node, 50 + Guid.osOffset(s), 61), Guid.make(lc.node, 1, 1));
                msgs.set(bna, "gQ", 0L);
                c.send(toRecord(msgs.toFrame(bna)));
                Object evo = msgs.create(Msgs.P_EVO, Guid.make(lc.node, 21, 3), Guid.make(lc.node, 1, 1));
                msgs.set(evo, "dSl", characterSheet(randomName(rnd), randomName(rnd)));
                c.send(toRecord(msgs.toFrame(evo)));
                Record ak = liveAwait(msgs, lc, Msgs.P_AKJ, 60000);
                Object akm = dec(msgs, ak);
                check("[services-live] " + lc.name + " 263 akj" + show(msgs, akm), akm != null);
                if (akm == null) {
                    return;
                }
                long gq = msgs.getGuid(akm, "gQ");
                lc.characterId = Guid.os(gq);
                Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(lc.node, 50 + Guid.osOffset(s), 61), Guid.make(lc.node, 1, 1));
                msgs.set(bna2, "gQ", gq);
                c.send(toRecord(msgs.toFrame(bna2)));
                Object khi = msgs.create(640, Guid.make(lc.node, 21, 3), ak.src);
                msgs.set(khi, "M", lc.characterId);
                c.send(toRecord(msgs.toFrame(khi)));
                Record ibs = liveAwait(msgs, lc, 411, 60000);
                check("[services-live] " + lc.name + " 11035 ibs (login result) from " + (ibs == null ? "-" : Guid.str(ibs.src))
                        + " to " + (ibs == null ? "-" : Guid.str(ibs.dst)), ibs != null);
                if (ibs == null) {
                    return;
                }
                lc.systemOs = ibs.dst;
                lc.session = ibs.src;
                Object fxc = msgs.create(414, lc.systemOs, lc.session);
                c.send(toRecord(msgs.toFrame(fxc)));
                Record dfu = liveAwait(msgs, lc, 50, 30000);
                check("[services-live] " + lc.name + " 11027 dfu after 11036 fxc", dfu != null);
                if (dfu == null) {
                    return;
                }
                Object ffx = msgs.create(416, lc.systemOs, dfu.src);
                c.send(toRecord(msgs.toFrame(ffx)));
            }
            // both are in: watch for 20 s (answering pings), sort what arrives
            long end = System.currentTimeMillis() + 20000;
            while (System.currentTimeMillis() < end) {
                for (LiveClient lc : clients) {
                    Record r = nextApp(lc.login.c, 50);
                    if (r != null) {
                        lc.note(msgs, r);
                        if (r.dst != lc.systemOs && Guid.node(r.src) != lc.node && Guid.os(r.dst) != 14) {
                            lc.groupCopies++;   // addressed to a client-side object copy (multicast member) rather than cUM
                        }
                    }
                }
            }
            for (LiveClient lc : clients) {
                System.out.println("[services-live] " + lc.name + " node" + lc.node + " M=" + lc.characterId + " got " + lc.got
                        + "; records to object copies (not cUM): " + lc.groupCopies);
            }
            System.out.println(fe.report());
            check("[services-live] the client's 266 was answered (267) and sensor events (268) arrived",
                    clients.get(0).got.containsKey("fjm/267") && clients.get(0).got.containsKey("dgc/268"));
            check("[services-live] the GL's 266 to (65533,1800,2) was answered: " + fe.sensors().report(),
                    fe.sensors().responses.get() >= 4);
        } finally {
            for (LiveClient lc : clients) {
                if (lc.login != null) {
                    lc.login.c.close();
                }
            }
            Thread.sleep(2000);
            fe.stop();
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--services-live")) {
            verbose = true;
            try {
                servicesLive(args);
            } catch (Throwable t) {
                t.printStackTrace(System.out);
                failed++;
            }
            System.out.println("services-live: " + passed + " passed, " + failed + " failed");
            System.exit(failed == 0 ? 0 : 1);
        }
        if (args.length > 0 && args[0].equals("--live")) {
            verbose = true;
            live(args);
            return;
        }
        verbose = args.length > 0 && args[0].equals("-v");
        long t0 = System.currentTimeMillis();
        File dir = new File(System.getProperty("java.io.tmpdir"), "dfhost_frontend_selftest");
        dir.mkdirs();
        File accounts = new File(dir, "accounts.properties");
        accounts.delete();

        Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int gldPort = freePort();
        FakeGld gld = new FakeGld(msgs, gldPort);
        int glPort = freePort();
        FakeGld gl = new FakeGld(msgs, glPort);   // a second node (300) for the 65534 broadcast

        FrontendHost.Config cfg = new FrontendHost.Config();
        cfg.clientPort = 0;
        cfg.bind = "127.0.0.1";
        cfg.peers = "101=127.0.0.1:" + gldPort + ",300=127.0.0.1:" + glPort;
        cfg.password = "hunter2";
        cfg.accountsFile = accounts;
        cfg.gldTimeoutMs = 800;
        cfg.logFile = new File(dir, "frontend_host_selftest.log").getPath();
        cfg.echoToStdout = verbose;
        cfg.fileKeyDelayMs = 2000;
        cfg.decodeAll = verbose;
        FrontendHost fe = new FrontendHost(cfg);
        fe.start();
        int port = fe.clientPort();
        check("node link to the fake gld (node101) comes up", fe.links().awaitConnected(101, 5000)
                && fe.links().awaitConnected(300, 5000));

        try {
            // ---------------------------------------------------------- 1. first login: creation mode
            System.out.println("== first login (new account, M = 0)");
            Login a = login(port, "tester", "hunter2", 0);
            NodeLink.Frame q = gld.await(Msgs.P_GXB, 2000);
            Object qm = q == null ? null : msgs.decode(q.proxyId, q.payload, q.src, q.dst);
            check("gld got 269 gxb{NodeID=1024, gP=1, M=0} from (1,1800,1) to (101,8,8)" + (qm == null ? "" : ": " + msgs.describe(qm)),
                    qm != null && msgs.getInt(qm, "NodeID") == 1024 && msgs.getInt(qm, "gP") == 1 && msgs.getInt(qm, "M") == 0
                            && q.src == Guid.make(1, 1800, 1) && q.dst == GLD);
            check("client got 2008 with NodeID 1024, ServerNodeID @0x34 = " + CREATION_NODE + " (the fake gld's lf), access @0x38 = 0"
                    + (a.resp == null ? " (fatal: " + a.fatal + ")" : ": " + a.resp), a.resp != null && a.resp.clientNodeId == 1024
                    && a.resp.value34 == CREATION_NODE && a.resp.value38 == 0);
            check("encrypted session works: 4 FileKeys after the client's first encrypted ping", a.fileKeys == 4);
            NodeLink.Frame cq = gld.await(Msgs.P_CMQ, 2000);
            Object cm = cq == null ? null : msgs.decode(cq.proxyId, cq.payload, cq.src, cq.dst);
            check("gld got 258 cmq{dMP=true, NodeID=1024, gP=1, M=0, gS='tester'} to (101,8,8)" + (cm == null ? "" : ": " + msgs.describe(cm)),
                    cm != null && Boolean.TRUE.equals(msgs.get(cm, "dMP")) && msgs.getInt(cm, "NodeID") == 1024
                            && msgs.getInt(cm, "gP") == 1 && msgs.getInt(cm, "M") == 0 && "tester".equals(msgs.get(cm, "gS"))
                            && cq.dst == GLD);
            ClientSession s1 = fe.session(1024);
            check("session node1024: system OS GUID (1024, 50+jF(307), 0) = (1024,15750,0)",
                    s1 != null && s1.systemOsGuid() == Guid.make(1024, 15750, 0));

            // ---------------------------------------------------------- 2. node -> client
            Random rnd = new Random(5);
            byte[] p1 = new byte[300];
            rnd.nextBytes(p1);
            long toClient = Guid.make(1024, 15750, 0), fromGl = Guid.make(307, 8, 4);
            gld.link.send(new NodeLink.Frame(Msgs.P_BSU, 0, fromGl, toClient, p1));
            Record got = nextApp(a.c, 3000);
            check("a record the node sends to (1024,15750,0) arrives at the client unchanged (type, payload, src, dst)",
                    got != null && got.type == Msgs.P_BSU && Arrays.equals(got.payload, p1) && got.src == fromGl && got.dst == toClient);
            byte[] big = new byte[20000];
            rnd.nextBytes(big);
            gld.link.send(new NodeLink.Frame(Msgs.P_BSU, 0, fromGl, toClient, big));
            got = nextApp(a.c, 3000);
            check("a 20000-byte record reaches the client too", got != null && Arrays.equals(got.payload, big));

            // [positions 2026-10-21] a GameLogic's sendMCPosUpdates record (native PosData, transport type 1, 37 bytes)
            // addressed to the client's copy of a state object: the Frontend converts it to the client's proxy 404 jwu,
            // which the client-side ProxyCodec decodes and jwu.bVC() turns into the position mq. This is what reaches a
            // real client for a moving monster or a second player.
            byte[] pos = dfhost.cluster.PosData.encode(false, 4242, 2, (int) (123.5f * 65536), (int) (45.25f * 65536),
                    (int) (-678.75f * 65536), 0.1f, 0.2f, 0.3f, 0.4f);
            long moverCopy = Guid.make(1024, 1102096, 10003);   // the subscriber's client-side copy of the mover's mesh
            gld.link.send(new NodeLink.Frame(dfhost.cluster.PosData.TYPE, 0, fromGl, moverCopy, pos));
            Record jwu = nextApp(a.c, 3000);
            check("a PosData (type 1) record is delivered to the client as proxy 404 jwu" + (jwu == null ? " (none)" : " (type " + jwu.type + ")"),
                    jwu != null && jwu.type == dfhost.cluster.PosData.JWU && jwu.dst == moverCopy);
            if (jwu != null && jwu.type == dfhost.cluster.PosData.JWU) {
                Object jm = msgs.decode(jwu.type, jwu.payload, jwu.src, jwu.dst);
                Object mq = jm.getClass().getMethod("bVC").invoke(jm);   // jwu.bVC() -> ckd{dHj = mq}
                Object mqo = mq.getClass().getField("dHj").get(mq);
                java.lang.reflect.Method jH = mqo.getClass().getDeclaredMethod("jH"); jH.setAccessible(true);
                spenefett.util.SFVector3 v = (spenefett.util.SFVector3) jH.invoke(mqo);
                check("the client decodes the PosData position: [123.5, 45.25, -678.75]" + " got [" + v.x + "," + v.y + "," + v.z + "]",
                        Math.abs(v.x - 123.5f) < 0.01f && Math.abs(v.y - 45.25f) < 0.01f && Math.abs(v.z + 678.75f) < 0.01f);
                check("before the client's clock is known, foreign physics uptime is not forwarded", msgs.getInt(jm, "vS") == 0);
            }

            // Independent native client/server uptime must not become seconds of visual lag.
            Object ownMove = msgs.create(799, Guid.make(1024, 0, 10001), GLD);
            Object ownPose = msgs.create(125, 0, 0);
            msgs.set(ownPose, "vS", Integer.valueOf(1000)); msgs.set(ownMove, "aQa", ownPose);
            NodeLink.Frame ownFrame = msgs.toFrame(ownMove);
            a.c.send(new Record(ownFrame.proxyId, ownFrame.payload, ownFrame.src, ownFrame.dst));
            check("client physics clock sample forwarded to GL", gld.await(799, 2000) != null);
            gld.link.send(new NodeLink.Frame(dfhost.cluster.PosData.TYPE, 0, fromGl, moverCopy, pos));
            Record timed = nextApp(a.c, 3000);
            Object timedMessage = msgs.decode(timed.type, timed.payload, timed.src, timed.dst);
            int translated = msgs.getInt(timedMessage, "vS");
            check("live position uses receiving client clock instead of server step4242", translated >= 998 && translated < 1020);
            Object snapshot = msgs.create(368, fromGl, toClient);
            msgs.set(snapshot, "aGI", Integer.valueOf(1)); msgs.set(snapshot, "bT", Long.valueOf(moverCopy));
            Object property = msgs.create(231, 0, 0), oldPose = msgs.create(125, 0, 0);
            msgs.set(oldPose, "vS", Integer.valueOf(200)); msgs.set(property, "dHj", oldPose);
            msgs.set(property, "tj", Integer.valueOf(5));
            Object properties = java.lang.reflect.Array.newInstance(Class.forName("enm"), 1);
            java.lang.reflect.Array.set(properties, 0, property); msgs.set(snapshot, "Li", properties);
            NodeLink.Frame snapshotFrame = msgs.toFrame(snapshot); gld.link.send(snapshotFrame);
            Record snapshotRecord = nextApp(a.c, 3000);
            Object receivedSnapshot = msgs.decode(snapshotRecord.type, snapshotRecord.payload, snapshotRecord.src, snapshotRecord.dst);
            Object receivedPose = msgs.get(((Object[])msgs.get(receivedSnapshot, "Li"))[0], "dHj");
            int initialStep = msgs.getInt(receivedPose, "vS");
            check("cached initial position also uses current client clock", initialStep >= 998 && initialStep < 1020);
            check("multicast source payload retains original physics step", msgs.getInt(oldPose, "vS") == 200);

            // [arrow visuals 2026-10-21, notes/arrow_visuals.md] a missile state object create (brv aGI 1, ObjectType 70)
            // carries GlobalStartTime (property 4, fm) on the GameLogic's clock; the client must get it on its own clock.
            long missileCopy = Guid.make(1024, 15054, 10011);
            Object missile = msgs.create(368, fromGl, toClient);
            msgs.set(missile, "aGI", Integer.valueOf(1)); msgs.set(missile, "bT", Long.valueOf(missileCopy));
            msgs.set(missile, "ObjectType", Integer.valueOf(70)); msgs.set(missile, "aJE", Integer.valueOf(-1));
            Object mType = msgs.create(253, 0, 0), mStart = msgs.create(248, 0, 0), mDist = msgs.create(250, 0, 0);
            msgs.set(mType, "tj", Integer.valueOf(1)); msgs.set(mType, "Value", Integer.valueOf(1));
            msgs.set(mStart, "tj", Integer.valueOf(4)); msgs.set(mStart, "iX", Double.valueOf(15117.2));
            msgs.set(mDist, "tj", Integer.valueOf(6)); msgs.set(mDist, "ake", Float.valueOf(300f));
            Object mProps = java.lang.reflect.Array.newInstance(Class.forName("enm"), 3);
            java.lang.reflect.Array.set(mProps, 0, mType); java.lang.reflect.Array.set(mProps, 1, mStart);
            java.lang.reflect.Array.set(mProps, 2, mDist); msgs.set(missile, "Li", mProps);
            long before = fe.missileStartsRewritten.get();
            gld.link.send(msgs.toFrame(missile));
            Record mRec = nextApp(a.c, 3000);
            Object mGot = mRec == null ? null : msgs.decode(mRec.type, mRec.payload, mRec.src, mRec.dst);
            Object[] mGotProps = mGot == null ? null : (Object[])msgs.get(mGot, "Li");
            double gotStart = mGotProps == null ? -1 : ((Number)msgs.get(mGotProps[1], "iX")).doubleValue();
            check("missile create: GlobalStartTime 15117.2 (server clock) arrives on the client's connection clock (got "
                    + gotStart + " s)", gotStart >= 0 && gotStart < 600 && fe.missileStartsRewritten.get() == before + 1);
            check("missile create: the other properties and header are unchanged", mGot != null && mRec.type == 368
                    && msgs.getGuid(mGot, "bT") == missileCopy && msgs.getInt(mGot, "ObjectType") == 70
                    && msgs.getInt(mGotProps[0], "Value") == 1 && msgs.getInt(mGotProps[1], "tj") == 4
                    && ((Number)msgs.get(mGotProps[2], "ake")).floatValue() == 300f && mRec.src == fromGl && mRec.dst == toClient);
            check("missile create: the source frame object keeps the server value (per-recipient copy)",
                    ((Number)msgs.get(mStart, "iX")).doubleValue() == 15117.2);
            msgs.set(missile, "ObjectType", Integer.valueOf(102016));   // not a missile: property 4 means something else
            gld.link.send(msgs.toFrame(missile));
            Record oRec = nextApp(a.c, 3000);
            Object oGot = oRec == null ? null : msgs.decode(oRec.type, oRec.payload, oRec.src, oRec.dst);
            check("a non-missile create with an fm property 4 is not touched", oGot != null
                    && ((Number)msgs.get(((Object[])msgs.get(oGot, "Li"))[1], "iX")).doubleValue() == 15117.2
                    && fe.missileStartsRewritten.get() == before + 1);

            // [spell effects 2026-10-23, notes/spell_effects.md] 13062 ccc and lasting-effect state objects (ObjectType 73)
            // carry SFSpecialEffectConfig.StartTime on the GameLogic's clock; the client must get it on its own clock.
            spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig fx = new spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig();
            fx.SpecialEffectType = 1234567; fx.StartTime = 15200.5; fx.ConfigType = 0x18; fx.Power = 0.5f; fx.Duration = 1.5;
            fx.TargetPosition = new spenefett.util.SFVector3(10f, 20f, 30f);
            Object ccc = msgs.create(823, fromGl, toClient);
            msgs.set(ccc, "dxf", fx);
            long fxBefore = fe.effectStartsRewritten.get();
            gld.link.send(msgs.toFrame(ccc));
            Record cRec = nextApp(a.c, 3000);
            Object cGot = cRec == null ? null : msgs.decode(cRec.type, cRec.payload, cRec.src, cRec.dst);
            spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig cCfg = cGot == null ? null
                    : (spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig) msgs.get(cGot, "dxf");
            check("effect config (13062 ccc): StartTime 15200.5 (server clock) arrives on the client's connection clock (got "
                    + (cCfg == null ? "nothing" : String.valueOf(cCfg.StartTime)) + ")", cCfg != null && cCfg.StartTime >= 0.1
                    && cCfg.StartTime < 600 && fe.effectStartsRewritten.get() == fxBefore + 1);
            check("effect config: type, power, duration, position, header unchanged" + (cCfg == null ? "" : " (got type " + cCfg.SpecialEffectType + " cfg " + cCfg.ConfigType + " power " + cCfg.Power + " dur " + cCfg.Duration + " pos " + cCfg.TargetPosition + " src " + Guid.str(cRec.src) + " dst " + Guid.str(cRec.dst) + ")"), cCfg != null && cRec.type == 823
                    && cCfg.SpecialEffectType == 1234567 && cCfg.ConfigType == 0x18 && cCfg.Power == 0.5f && cCfg.Duration == 1.5
                    && cCfg.TargetPosition != null && cCfg.TargetPosition.z == 30f && cRec.src == fromGl && cRec.dst == toClient);
            check("effect config: the source object keeps the server value (per-recipient copy)", fx.StartTime == 15200.5);
            // a lasting effect that started 5 s before (on the server clock) keeps its age: start <= client now - ~5, >= 0.1
            spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig fx2 = new spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig();
            fx2.SpecialEffectType = 7654321; fx2.StartTime = 15200.5 - 5.0; fx2.ConfigType = 8; fx2.Duration = -2.0;   // Duration travels only with ConfigType bit 8
            fx2.TargetPosition = new spenefett.util.SFVector3(1f, 2f, 3f);
            Object st = msgs.create(368, fromGl, toClient);
            msgs.set(st, "aGI", Integer.valueOf(1)); msgs.set(st, "bT", Long.valueOf(Guid.make(1024, 15055, 77)));
            msgs.set(st, "ObjectType", Integer.valueOf(73)); msgs.set(st, "aJE", Integer.valueOf(-1));
            Object izl = msgs.create(307, 0, 0);
            msgs.set(izl, "tj", Integer.valueOf(1)); msgs.set(izl, "jqx", fx2);
            Object stProps = java.lang.reflect.Array.newInstance(Class.forName("enm"), 1);
            java.lang.reflect.Array.set(stProps, 0, izl); msgs.set(st, "Li", stProps);
            gld.link.send(msgs.toFrame(st));
            Record sRec = nextApp(a.c, 3000);
            Object sGot = sRec == null ? null : msgs.decode(sRec.type, sRec.payload, sRec.src, sRec.dst);
            Object[] sGotProps = sGot == null ? null : (Object[])msgs.get(sGot, "Li");
            spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig sCfg = sGotProps == null ? null
                    : (spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig) msgs.get(sGotProps[0], "jqx");
            double connNow = 0;
            for (ClientSession cs : fe.sessions()) connNow = Math.max(connNow, cs.conn.clockMillis() / 1000.0);
            check("lasting effect state object (ObjectType 73): StartTime on the client clock, aged ~5 s (got "
                    + (sCfg == null ? "nothing" : String.valueOf(sCfg.StartTime) + " type " + sCfg.SpecialEffectType + " dur " + sCfg.Duration) + ", client now " + connNow + ", rewritten " + (fe.effectStartsRewritten.get() - fxBefore) + ")",
                    sCfg != null && sCfg.StartTime >= 0.1 && sCfg.StartTime <= Math.max(0.1, connNow - 4.9) + 0.01
                    && sCfg.SpecialEffectType == 7654321 && sCfg.Duration == -2.0 && fe.effectStartsRewritten.get() == fxBefore + 2);

            // ---------------------------------------------------------- 3. client -> node (raw forwarding)
            byte[] p2 = new byte[77];
            rnd.nextBytes(p2);
            a.c.send(new Record(Msgs.P_BSU, p2, Guid.make(1024, 21, 3), GLD));
            NodeLink.Frame fw = gld.await(Msgs.P_BSU, 2000);
            check("a client record to (101,8,8) reaches the gld link unchanged", fw != null && Arrays.equals(fw.payload, p2)
                    && fw.src == Guid.make(1024, 21, 3) && fw.dst == GLD);

            // ---------------------------------------------------------- 4. native endpoint (C,1,1)
            Object bna = msgs.create(Msgs.P_BNA, Guid.make(1024, 15750, 61), Guid.make(1024, 1, 1));
            msgs.set(bna, "gQ", 0L);
            NodeLink.Frame bf = msgs.toFrame(bna);
            a.c.send(new Record(bf.proxyId, bf.payload, bf.src, bf.dst));
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(1024, 21, 3), Guid.make(1024, 1, 1));
            msgs.set(evo, "gP", 0);
            msgs.set(evo, "dSl", "<SFCharacterSheet race=\"1\"/>");
            NodeLink.Frame ef = msgs.toFrame(evo);
            a.c.send(new Record(ef.proxyId, ef.payload, ef.src, ef.dst));
            NodeLink.Frame ev = gld.await(Msgs.P_EVO, 2000);
            Object evm = ev == null ? null : msgs.decode(ev.proxyId, ev.payload, ev.src, ev.dst);
            check("262 evo to (C,1,1) is forwarded to (101,8,8), from (1024,21,3) kept, gP stamped = 1, sheet intact"
                            + (evm == null ? "" : ": " + msgs.describe(evm)),
                    evm != null && ev.dst == GLD && ev.src == Guid.make(1024, 21, 3) && msgs.getInt(evm, "gP") == 1
                            && "<SFCharacterSheet race=\"1\"/>".equals(msgs.get(evm, "dSl")));
            check("264 bna to (C,1,1) is consumed (never reaches a node)", gld.await(Msgs.P_BNA, 300) == null
                    && fe.session(1024) != null && fe.session(1024).bnaSeen);

            // ---------------------------------------------------------- 5. 263 akj -> account learns M
            Object akj = msgs.create(Msgs.P_AKJ, GLD, Guid.make(1024, 21, 3));
            msgs.set(akj, "gQ", Guid.make(0, 120000, 0));
            gld.send(akj);
            got = nextApp(a.c, 3000);
            check("263 akj reaches the client at (1024,21,3)", got != null && got.type == Msgs.P_AKJ && got.dst == Guid.make(1024, 21, 3));
            check("the account store recorded character 120000 for 'tester'", fe.accounts().get("tester").owns(120000));

            // ---------------------------------------------------------- 6. native services
            servicesTests(fe, msgs, gld, gl, a);
            gld.link.send(new NodeLink.Frame(423, 0, GLD, Guid.make(104, 1800, 1), new byte[] {1, 2, 3}));
            Thread.sleep(300);
            check("a frame to (104,1800,1) is counted as 'service not implemented'",
                    fe.countersStartingWith("service not implemented: native service (104,1800,1)") == 1);

            // ---------------------------------------------------------- 7. socket loss -> cmq disconnect
            a.c.close();
            NodeLink.Frame dq = gld.await(Msgs.P_CMQ, 3000);
            Object dm = dq == null ? null : msgs.decode(dq.proxyId, dq.payload, dq.src, dq.dst);
            check("socket loss -> 258 cmq{dMP=false, NodeID=1024, gP=1, M=120000}" + (dm == null ? "" : ": " + msgs.describe(dm)),
                    dm != null && Boolean.FALSE.equals(msgs.get(dm, "dMP")) && msgs.getInt(dm, "NodeID") == 1024
                            && msgs.getInt(dm, "gP") == 1 && msgs.getInt(dm, "M") == 120000);
            check("session node1024 removed", waitGone(fe, 1024));
            AccountStore reread = new AccountStore(accounts, 0);
            AccountStore.Account ta = reread.get("tester");
            check("accounts file re-read: tester gP 1, characters [120000]", ta != null && ta.accountId == 1
                    && ta.characters().equals(Arrays.asList(120000)));

            // ---------------------------------------------------------- 8. second login with the character
            System.out.println("== second login (M = 120000)");
            fe.accounts().get("tester").newbieProtection = 3600;   // account.tester.newbieProtection -> cmq dMR
            fe.accounts().get("tester").boardPassword = "forumpw";  // account.tester.boardPassword -> cmq dMT
            Login b = login(port, "tester", "hunter2", 120000);
            q = gld.await(Msgs.P_GXB, 2000);
            qm = q == null ? null : msgs.decode(q.proxyId, q.payload, q.src, q.dst);
            check("269 carries M=120000, gP=1, NodeID=1025 (next-fit allocation)", qm != null && msgs.getInt(qm, "M") == 120000
                    && msgs.getInt(qm, "gP") == 1 && msgs.getInt(qm, "NodeID") == 1025);
            check("2008: NodeID 1025, ServerNodeID 307 = jE(120000)" + (b.resp == null ? " (fatal: " + b.fatal + ")" : ""),
                    b.resp != null && b.resp.clientNodeId == 1025 && b.resp.value34 == 307);
            NodeLink.Frame cq2 = gld.await(Msgs.P_CMQ, 2000);
            Object cm2 = cq2 == null ? null : msgs.decode(cq2.proxyId, cq2.payload, cq2.src, cq2.dst);
            check("cmq carries the account's newbie protection dMR=3600 and forum password dMT='forumpw'"
                    + (cm2 == null ? "" : ": " + msgs.describe(cm2)), cm2 != null && msgs.getInt(cm2, "dMR") == 3600
                    && "forumpw".equals(msgs.get(cm2, "dMT")));
            Login dup = login(port, "tester", "hunter2", 120000);
            check("a second connection for the same account is refused: '" + dup.fatal + "'",
                    dup.resp == null && "Account is already connected.".equals(dup.fatal));
            dup.c.close();
            Login intr = login(port, "intruder", "hunter2", 120000);
            check("another account claiming character 120000 is refused: '" + intr.fatal + "'",
                    intr.resp == null && intr.fatal != null && intr.fatal.startsWith("Character 120000 is not on account intruder"));
            intr.c.close();
            Login wrong = login(port, "tester2", "nope", 0);
            check("wrong password -> FatalError 'Authentication failed'", wrong.resp == null
                    && "Authentication failed".equals(wrong.fatal));
            wrong.c.close();
            b.c.close();
            gld.await(Msgs.P_CMQ, 3000);
            waitGone(fe, 1025);

            // ---------------------------------------------------------- 9. gld does not answer
            System.out.println("== gld silent");
            gld.silent = true;
            long ts = System.currentTimeMillis();
            Login slow = login(port, "slowpoke", "hunter2", 0);
            long took = System.currentTimeMillis() - ts;
            check("no 269 answer -> FatalError 'Login service unavailable' after the 800 ms timeout (" + took + " ms)",
                    slow.resp == null && "Login service unavailable".equals(slow.fatal) && took >= 800 && took < 3000);
            check("no cmq is sent for a refused login", gld.await(Msgs.P_CMQ, 300) == null);
            check("its NodeID was released (no session left)", fe.sessions().isEmpty());
            slow.c.close();
            gld.silent = false;
        } finally {
            fe.stop();
            gld.link.close();
            gl.link.close();
        }
        if (verbose) {
            System.out.println(fe.report());
        }
        System.out.println();
        System.out.println("frontend SelfTest: " + passed + " passed, " + failed + " failed (" + (System.currentTimeMillis() - t0) + " ms)");
        System.exit(failed == 0 ? 0 : 1);
    }

    static Object htd(Msgs msgs, long from, int op, long group, long... members) throws Exception {
        Object m = msgs.create(Msgs.P_HTD, from, Guid.make(Guid.node(from), 1800, 6));
        Object arr = java.lang.reflect.Array.newInstance(msgs.codec().table().guidClass().javaClass(), members.length);
        for (int i = 0; i < members.length; i++) {
            java.lang.reflect.Array.set(arr, i, msgs.codec().table().newGuid(members[i]));
        }
        msgs.set(m, "aCu", arr);
        msgs.set(m, "izc", group);
        msgs.set(m, "gdp", op);
        return m;
    }

    static Object dec(Msgs msgs, Record r) throws Exception {
        return r == null ? null : msgs.decode(r.type, r.payload, r.src, r.dst);
    }

    static Object dec(Msgs msgs, NodeLink.Frame f) throws Exception {
        return f == null ? null : msgs.decode(f.proxyId, f.payload, f.src, f.dst);
    }

    static String show(Msgs msgs, Object m) {
        return m == null ? " (nothing)" : ": " + msgs.describe(m);
    }

    /** Connection sensors (266/267/268), multicast fan-out (281 + group GUIDs), 65534 broadcast, 270 bounces. */
    static void servicesTests(FrontendHost fe, Msgs msgs, FakeGld gld, FakeGld gl, Login a) throws Exception {
        System.out.println("== native services");
        dfhost.net.SelfTest.SimClient c = a.c;
        final long reserved = -1L;
        long ddz = Guid.make(1024, 14, 102), own = Guid.make(1024, 1800, 2), ptC = Guid.make(1024, 15750, 0);
        pump(c, 1500);   // a few ping round trips (the simulated client answers our pings)

        // ---- client's own connection sensor, as ddz.initialize sends it
        c.send(toRecord(bsu(msgs, ddz, own, 0, 0, ptC, reserved, 500)));
        Record r = nextOfType(c, Msgs.P_FJM, 2000);
        Object fm = dec(msgs, r);
        long ab = fm == null ? 0 : msgs.getGuid(fm, "ab");
        check("client 266 AddSensor{NodeID 0, every 500 ms} at (1024,1800,2) -> 267 fjm{pt echoed, ab on node1, fm=true} to "
                + "(1024,14,102) from (1024,1800,2)" + show(msgs, fm), fm != null && r.dst == ddz && r.src == own
                && msgs.getGuid(fm, "pt") == ptC && Guid.node(ab) == 1 && Boolean.TRUE.equals(msgs.get(fm, "fm")));
        Record e1 = nextOfType(c, Msgs.P_DGC, 1500);
        long t1 = System.currentTimeMillis();
        Record e2 = nextOfType(c, Msgs.P_DGC, 1500);
        long gap = System.currentTimeMillis() - t1;
        Object d2 = dec(msgs, e2);
        check("268 dgc events reach (1024,14,102) about every 500 ms (" + gap + " ms between two) with ab = the sensor"
                + show(msgs, d2), e1 != null && d2 != null && e2.dst == ddz && msgs.getGuid(d2, "ab") == ab && gap >= 300 && gap <= 800);
        check("client-side numbers are real: BPSIn (bytes we sent it) > 0, BPSOut > 0, latency >= 0, min <= stabilized, FPS 0",
                d2 != null && msgs.getInt(d2, "eqm") > 0 && msgs.getInt(d2, "eqn") > 0 && msgs.getInt(d2, "eqo") >= 0
                        && msgs.getInt(d2, "eqr") >= 0 && msgs.getInt(d2, "eqr") <= msgs.getInt(d2, "eqp") && msgs.getInt(d2, "eqq") == 0);

        // ---- a GameLogic lfu subscribing to the client's connection at "all Frontends"
        long lfu = Guid.make(101, 8, 10156);
        gld.link.send(bsu(msgs, lfu, Guid.make(65533, 1800, 2), 0, 1024, reserved, reserved, 200));
        Object gfm = dec(msgs, gld.await(Msgs.P_FJM, 2000));
        long ab2 = gfm == null ? 0 : msgs.getGuid(gfm, "ab");
        check("node 266 AddSensor{NodeID 1024} at (65533,1800,2) -> 267 fjm{fm=true} back to the node" + show(msgs, gfm),
                gfm != null && Boolean.TRUE.equals(msgs.get(gfm, "fm")) && ab2 != 0 && ab2 != ab);
        pump(c, 700);
        NodeLink.Frame gef = gld.await(Msgs.P_DGC, 2000);
        Object ge = dec(msgs, gef);
        check("268 dgc to the node's (101,8,10156) carries the client's reported FPS " + CLIENT_FPS + ", BPSIn > 0 (bytes the client "
                + "sent), latency >= 0" + show(msgs, ge), ge != null && gef.dst == lfu && msgs.getGuid(ge, "ab") == ab2
                && msgs.getInt(ge, "eqq") == CLIENT_FPS && msgs.getInt(ge, "eqm") > 0 && msgs.getInt(ge, "eqo") >= 0);
        gld.link.send(bsu(msgs, lfu, Guid.make(65533, 1800, 2), 1, 1024, reserved, ab2, 1000));
        Object u1 = dec(msgs, gld.await(Msgs.P_FJM, 2000));
        gld.link.send(bsu(msgs, lfu, Guid.make(65533, 1800, 2), 1, 1025, reserved, ab2, 1000));
        Object u2 = dec(msgs, gld.await(Msgs.P_FJM, 2000));
        gld.link.send(bsu(msgs, lfu, Guid.make(65533, 1800, 2), 1, 1024, reserved, ab2, 50));
        Object u3 = dec(msgs, gld.await(Msgs.P_FJM, 2000));
        check("UpdateSensor: new interval ok (fm=true); another NodeID refused; interval 50 refused",
                u1 != null && Boolean.TRUE.equals(msgs.get(u1, "fm")) && u2 != null && Boolean.FALSE.equals(msgs.get(u2, "fm"))
                        && u3 != null && Boolean.FALSE.equals(msgs.get(u3, "fm")));
        gld.link.send(bsu(msgs, lfu, Guid.make(65533, 1800, 2), 0, 1999, reserved, reserved, 5000));
        Object u4 = dec(msgs, gld.await(Msgs.P_FJM, 2000));
        check("AddSensor for a node with no connection (1999) -> fm=false, ab 0", u4 != null
                && Boolean.FALSE.equals(msgs.get(u4, "fm")) && msgs.getGuid(u4, "ab") == 0);
        int before = fe.sensors().size();
        gld.link.send(bsu(msgs, reserved, Guid.make(1, 1800, 2), 2, 1024, reserved, ab2, 5000));   // lfu.cleanUp
        Thread.sleep(300);
        check("DeleteSensor from RESERVED to (ab.node,1800,2) = (1,1800,2) removes it without an answer ("
                + before + " -> " + fe.sensors().size() + " sensors)", fe.sensors().size() == before - 1
                && gld.await(Msgs.P_FJM, 200) == null);
        c.send(toRecord(bsu(msgs, ddz, own, 2, 0, ptC, ab, 500)));
        Object del = dec(msgs, nextOfType(c, Msgs.P_FJM, 2000));
        c.send(toRecord(bsu(msgs, ddz, own, 0, 0, ptC, reserved, 50)));
        Object low = dec(msgs, nextOfType(c, Msgs.P_FJM, 2000));
        check("client DeleteSensor -> fjm{fm=false} (as the native), no sensors left; AddSensor every 50 ms -> fm=false, ab 0",
                del != null && msgs.getGuid(del, "ab") == ab && Boolean.FALSE.equals(msgs.get(del, "fm")) && fe.sensors().size() == 0
                        && low != null && Boolean.FALSE.equals(msgs.get(low, "fm")) && msgs.getGuid(low, "ab") == 0);
        synchronized (gld.frames) {
            gld.frames.clear();
        }

        // ---- multicast: 281 membership + fan-out of records addressed to the group GUID
        long glGuid = Guid.make(101, 8, 4);
        long group = 0xFFF9000000000000L | (101L << 38) | 1;
        long m1 = Guid.make(1024, 15750, 0), m2 = Guid.make(1024, 15050, 77), m3 = Guid.make(101, 8, 99);
        gld.send(htd(msgs, glGuid, 0, group, m1));
        gld.send(htd(msgs, glGuid, 2, group, m2, m3));
        Thread.sleep(300);
        check("281 htd create + add: group " + Guid.str(group) + " (node " + Guid.node(group) + ") has 3 members",
                fe.multicastGroupSize(group) == 3);
        byte[] p = new byte[120];
        new Random(9).nextBytes(p);
        gld.link.send(new NodeLink.Frame(423, 0, glGuid, group, p));
        Record c1 = nextOfType(c, 423, 2000), c2 = nextOfType(c, 423, 2000);
        NodeLink.Frame n3 = gld.await(423, 2000);
        check("a record to the group reaches every member: client copies to " + (c1 == null ? "-" : Guid.str(c1.dst)) + " and "
                + (c2 == null ? "-" : Guid.str(c2.dst)) + ", node101 copy to " + (n3 == null ? "-" : Guid.str(n3.dst))
                + "; src and payload unchanged", c1 != null && c2 != null && n3 != null && c1.dst == m1 && c2.dst == m2
                && n3.dst == m3 && c1.src == glGuid && Arrays.equals(c1.payload, p) && Arrays.equals(c2.payload, p)
                && Arrays.equals(n3.payload, p));
        gld.send(htd(msgs, glGuid, 3, group, m2));
        Thread.sleep(200);
        gld.link.send(new NodeLink.Frame(423, 0, glGuid, group, p));
        c1 = nextOfType(c, 423, 2000);
        c2 = nextOfType(c, 423, 400);
        check("281 remove: the next group record reaches only the remaining client member", c1 != null && c1.dst == m1 && c2 == null
                && fe.multicastGroupSize(group) == 2 && gld.await(423, 2000) != null);
        gld.send(htd(msgs, glGuid, 1, group));
        Thread.sleep(200);
        gld.link.send(new NodeLink.Frame(423, 0, glGuid, group, p));
        Object bounce = dec(msgs, gld.await(Msgs.P_DKY, 2000));
        check("281 delete: the group is gone, a record to it bounces with 270 dky{eub = sender, euc = group, eud 'bck', eue 423}"
                + show(msgs, bounce), fe.multicastGroupSize(group) == -1 && bounce != null
                && msgs.getGuid(bounce, "eub") == glGuid && msgs.getGuid(bounce, "euc") == group
                && "bck".equals(msgs.get(bounce, "eud")) && msgs.getInt(bounce, "eue") == 423
                && msgs.headerGuid(bounce, 1) == glGuid);

        // ---- pseudo-node 65534: every other GameLogic node
        long pso = Guid.make(101, 50000, 50);
        gld.link.send(new NodeLink.Frame(1233, 0, pso, Guid.make(65534, 8, 15), p));
        gld.link.send(new NodeLink.Frame(1233, 0, pso, Guid.make(65534, 55, 1), p));
        NodeLink.Frame b1 = gl.await(1233, 2000), b2 = gl.await(1233, 2000);
        check("65534 broadcast from node101 reaches node300 as " + (b1 == null ? "-" : Guid.str(b1.dst)) + " and "
                + (b2 == null ? "-" : Guid.str(b2.dst)) + " (system OS 55 moved by jF(300)), not the sender",
                b1 != null && b2 != null && b1.dst == Guid.make(300, 8, 15) && b2.dst == Guid.make(300, 15055, 1) && b1.src == pso
                        && Arrays.equals(b1.payload, p) && gld.await(1233, 300) == null);

        // ---- 270 bounces for undeliverable records
        gld.link.send(new NodeLink.Frame(423, 0, GLD, Guid.make(1500, 5, 5), new byte[] {9}));
        NodeLink.Frame bf = gld.await(Msgs.P_DKY, 2000);
        Object bm = dec(msgs, bf);
        check("node -> a client node that is not connected: 270 dky back to the sender" + show(msgs, bm), bm != null
                && bf.dst == GLD && bf.src == Guid.make(1500, 5, 5) && msgs.getGuid(bm, "euc") == Guid.make(1500, 5, 5));
        // [audit3 W0-A] a client record type (389 ctc): 423 bck (SQL) is on the ingress deny list now (IngressFilterTest)
        c.send(new Record(389, new byte[] {7}, Guid.make(1024, 21, 3), Guid.make(450, 8, 1)));
        Record cb = nextOfType(c, Msgs.P_DKY, 2000);
        Object cbm = dec(msgs, cb);
        check("client -> a node without a link: 270 dky to the client's sender object" + show(msgs, cbm), cbm != null
                && cb.dst == Guid.make(1024, 21, 3) && msgs.getGuid(cbm, "euc") == Guid.make(450, 8, 1));
        gld.link.send(new NodeLink.Frame(Msgs.P_DKY, 0, GLD, Guid.make(1500, 5, 5), bf == null ? new byte[0] : bf.payload));
        check("an undeliverable 270 is not bounced again", gld.await(Msgs.P_DKY, 400) == null);
    }

    static boolean waitGone(FrontendHost fe, int node) throws InterruptedException {
        for (int i = 0; i < 100 && fe.session(node) != null; i++) {
            Thread.sleep(20);
        }
        return fe.session(node) == null;
    }
}
