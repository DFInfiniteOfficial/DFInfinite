package dfhost.frontend;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import dfhost.cluster.PosData;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * Transport-level client simulator for the position replication (notes/position_replication.md): N simulated
 * clients log in to a running Frontend, create a character each, complete the spawn handshake (as
 * {@link SelfTest#servicesLive}), then stand at a chosen position and stream their own movement (20483 exx, like
 * the real client's acd/isz) while recording every position update the server replicates to them (proxy 404 jwu,
 * the client form of the GameLogic's sendMCPosUpdates records).
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.PosTest --port 21100 --clients 2 --seconds 60 [--at x,y,z] [--radius 4] [--hz 10]
 * </pre>
 * {@code --at} overrides the spawn position the server sent (11035 ibs.aCl): the clients report themselves there,
 * so their AOI covers that area (e.g. a monster cluster). Output: one line per second per client with the jwu
 * rate, and per destination object the first/last position and the number of distinct positions seen.
 */
public final class PosTest {
    static final int P_BRV = 368, P_IBS = 411, P_EXX = 799;

    static final class Client {
        final String name;
        SelfTest.Login login;
        int node, serverNode, characterId;
        long systemOs, session, playerObj;      // playerObj = client-side GUID of the player object (brv ObjectType 114)
        float x, y, z;                          // own reported position
        int step = 1;
        final Map<Long, Dest> dests = new TreeMap<Long, Dest>();
        final Map<String, Integer> got = new TreeMap<String, Integer>();
        final Map<Long, String> labels = new TreeMap<Long, String>();   // brv bT -> "type/resource"
        long jwuTotal, jwuSecond;

        Client(String name) { this.name = name; }
    }

    /** One destination (client-side copy of a state object) that received position updates. */
    static final class Dest {
        long count, distinct;
        float fx, fy, fz, lx, ly, lz;
        int lastStep;
        long firstMs, lastMs;
    }

    public static void main(String[] args) throws Exception {
        int port = 21100, clients = 2, seconds = 60, hz = 10;
        float radius = 4f;
        float[] at = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--clients")) clients = Integer.parseInt(args[++i]);
            else if (args[i].equals("--seconds")) seconds = Integer.parseInt(args[++i]);
            else if (args[i].equals("--hz")) hz = Integer.parseInt(args[++i]);
            else if (args[i].equals("--radius")) radius = Float.parseFloat(args[++i]);
            else if (args[i].equals("--at")) { String[] p = args[++i].split(","); at = new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) }; }
        }
        PrintStream out = System.out;
        Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        List<Client> cs = new ArrayList<Client>();
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < clients; i++) {
            Client c = new Client("pos" + (char) ('a' + i) + (System.currentTimeMillis() % 100000));
            cs.add(c);
            c.login = SelfTest.login(port, c.name, "testpass", 0);
            if (c.login.resp == null) { out.println(c.name + ": no 2008 (fatal " + c.login.fatal + ")"); return; }
            c.node = c.login.resp.clientNodeId;
            c.serverNode = c.login.resp.value34;
            int s = c.serverNode;
            c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
            dfhost.net.SelfTest.SimClient sc = c.login.c;
            sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
            Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna, "gQ", 0L);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
            msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(rnd), SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            Record ak = await(msgs, c, Msgs.P_AKJ, 60000);
            if (ak == null) { out.println(c.name + ": no 263 akj; got " + c.got); return; }
            long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
            c.characterId = Guid.os(gq);
            Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna2, "gQ", gq);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
            Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
            msgs.set(khi, "M", c.characterId);
            sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
            Record ibs = await(msgs, c, P_IBS, 60000);
            if (ibs == null) { out.println(c.name + ": no 11035 ibs; got " + c.got); return; }
            Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
            spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
            c.systemOs = ibs.dst;
            c.session = ibs.src;
            c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
            if (at != null) { c.x = at[0]; c.y = at[1]; c.z = at[2]; }
            c.x += i * 2f;   // stand two metres apart
            sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
            Record dfu = await(msgs, c, 50, 30000);
            if (dfu == null) { out.println(c.name + ": no 11027 dfu; got " + c.got); return; }
            sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
            out.println(String.format("[%6.1f] %s: node%d M=%d server node %d spawn aCl=[%.1f,%.1f,%.1f] -> standing at [%.1f,%.1f,%.1f]",
                    (System.currentTimeMillis() - t0) / 1000.0, c.name, c.node, c.characterId, c.serverNode, aCl.x, aCl.y, aCl.z, c.x, c.y, c.z));
            // let the 11033 creates arrive so we learn the player object's id
            pump(msgs, c, 1500);
            out.println("   " + c.name + " player object " + Guid.str(c.playerObj) + ", " + c.labels.size() + " objects announced (brv), got " + c.got);
        }
        // main loop: stream own positions, collect jwu
        long end = System.currentTimeMillis() + seconds * 1000L, nextSend = 0, nextReport = System.currentTimeMillis() + 1000;
        float ang = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= nextSend) {
                nextSend = now + 1000 / hz;
                ang += 2f * (float) Math.PI / (hz * 8);   // one circle every 8 s
                for (Client c : cs) {
                    if (c.playerObj == 0) continue;
                    float px = c.x + radius * (float) Math.cos(ang), pz = c.z + radius * (float) Math.sin(ang);
                    sendExx(msgs, c, px, c.y, pz, ang);
                }
            }
            for (Client c : cs) pump(msgs, c, 20);
            if (now >= nextReport) {
                nextReport = now + 1000;
                StringBuilder sb = new StringBuilder(String.format("[%6.1f]", (now - t0) / 1000.0));
                for (Client c : cs) {
                    sb.append(String.format(" %s: jwu %d/s (total %d, %d dests)", c.name, c.jwuSecond, c.jwuTotal, c.dests.size()));
                    c.jwuSecond = 0;
                }
                out.println(sb);
            }
        }
        for (Client c : cs) {
            out.println(c.name + " node" + c.node + " M=" + c.characterId + " received " + c.got);
            for (Map.Entry<Long, Dest> e : c.dests.entrySet()) {
                Dest d = e.getValue();
                String label = c.labels.get(e.getKey());
                out.println(String.format("   jwu -> %s%s: %d updates over %.1f s, %d distinct positions, first [%.2f,%.2f,%.2f] last [%.2f,%.2f,%.2f] step %d",
                        Guid.str(e.getKey()), label == null ? "" : " (" + label + ")", d.count, (d.lastMs - d.firstMs) / 1000.0, d.distinct,
                        d.fx, d.fy, d.fz, d.lx, d.ly, d.lz, d.lastStep));
            }
            c.login.c.close();
        }
    }

    /** The client's own movement: 20483 exx {aQa = mq} to the player object on its home node (acd.java:91, aeA = bvd.j(GUID, lf)). */
    static void sendExx(Msgs msgs, Client c, float x, float y, float z, float yaw) throws Exception {
        long dst = Guid.make(c.serverNode, Guid.os(c.playerObj), Guid.obj(c.playerObj));
        long src = Guid.make(c.node, c.characterId, 1000004);
        Object exx = msgs.create(P_EXX, src, dst);
        Class<?> mqClass = Class.forName("mq");
        java.lang.reflect.Constructor<?> ctor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class,
                float.class, float.class, float.class, float.class, boolean.class);
        ctor.setAccessible(true);
        float half = yaw / 2;
        Object mq = ctor.newInstance(c.step++, (int) (x * 65536f), (int) (y * 65536f), (int) (z * 65536f),
                0f, (float) Math.sin(half), 0f, (float) Math.cos(half), false);
        msgs.set(exx, "aQa", mq);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(exx)));
    }

    static Record await(Msgs msgs, Client c, int type, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while ((r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            note(msgs, c, r);
            if (r.type == type) return r;
            if (System.currentTimeMillis() >= end) break;
        }
        return null;
    }

    /** Reads everything that arrives within ms, recording it. */
    static void pump(Msgs msgs, Client c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while (System.currentTimeMillis() < end && (r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            note(msgs, c, r);
        }
    }

    static void note(Msgs msgs, Client c, Record r) {
        String k = msgs.name(r.type);
        Integer n = c.got.get(k);
        c.got.put(k, n == null ? 1 : n + 1);
        try {
            if (r.type == P_BRV) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int objectType = msgs.getInt(m, "ObjectType"), res = msgs.getInt(m, "aJE");
                long bT = msgs.getGuid(m, "bT");
                if (msgs.getInt(m, "aGI") == 1 && bT != 0) {
                    c.labels.put(bT, "ObjectType " + objectType + " res " + res);
                    if (objectType == 114 && Guid.os(bT) == c.characterId && c.playerObj == 0) c.playerObj = bT;
                }
            } else if (r.type == PosData.JWU) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Object ess = msgs.get(m, "jTC");
                int step = msgs.getInt(m, "vS");
                float x = fieldInt(ess, "fAe") / 65536f, y = fieldInt(ess, "fAf") / 65536f, z = fieldInt(ess, "fAg") / 65536f;
                Dest d = c.dests.get(r.dst);
                long now = System.currentTimeMillis();
                if (d == null) {
                    d = new Dest(); c.dests.put(r.dst, d);
                    d.fx = x; d.fy = y; d.fz = z; d.firstMs = now; d.distinct = 1;
                    System.out.println(String.format("   %s: first jwu for %s%s from %s: step %d at [%.2f,%.2f,%.2f]", c.name, Guid.str(r.dst),
                            c.labels.containsKey(r.dst) ? " (" + c.labels.get(r.dst) + ")" : "", Guid.str(r.src), step, x, y, z));
                } else if (x != d.lx || y != d.ly || z != d.lz) {
                    d.distinct++;
                }
                d.count++; d.lx = x; d.ly = y; d.lz = z; d.lastStep = step; d.lastMs = now;
                c.jwuTotal++; c.jwuSecond++;
            }
        } catch (Exception e) {
            System.out.println("   " + c.name + ": could not inspect " + k + ": " + e);
        }
    }

    static int fieldInt(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.getInt(o); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
}
