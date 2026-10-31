package dfhost.frontend;

import java.io.PrintStream;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import dfhost.cluster.PosData;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [gm-spawn 2026-10-21, notes/spawning_and_gm_spawn.md] Transport-level client for the GM spawn and real-spawning
 * tests: one simulated client logs in to a Frontend (account access ADMIN, see spawntest_stack.sh), creates a
 * character, completes the spawn handshake like {@link PosTest}, stands at {@code --at} streaming its own position
 * (20483 exx), and after {@code --after} seconds sends what the real client's chat proxy sends for
 * {@code /spawn_monster "<resource>"} (hba.ay -> hwv.a(Ix, msg)): an 11078 bc {bJ = 9237 jrk {bt = function id of
 * "f_Start Monster Session", ResourceType, DisplayName, SourceObjectGUID = the player object}} to the player object
 * on the GameLogic. It then records every 11033 brv create (ObjectType / resource) and every 404 jwu position update it
 * receives, and prints the ones whose resource is the spawned monster: a monster that is created AND moves is the pass
 * criterion for "the GM monster has a brain".
 *
 * <pre>
 * java -cp classes;...;test1048.jar dfhost.frontend.GmSpawnTest --port 21300 --at 5476,226,-3286 --after 20 --seconds 120
 *      [--resource "r_Goblin Scout"] [--type 102016] [--function 117] [--no-spawn] [--hz 10]
 * </pre>
 * Ids: 117 = f_Start Monster Session (xml-files/gamelogicinfo/functiontree.xml), 102016 = r_Goblin Scout
 * (resourcetree.xml). {@code --no-spawn} = only stand there (the real-spawning test: spawnpoints must spawn when the
 * player enters their sensor and not before).
 */
public final class GmSpawnTest {
    static final int P_BRV = 368, P_IBS = 411, P_EXX = 799, P_JRK = 582, P_BC = 1376;

    static final class State {
        String name;
        SelfTest.Login login;
        int node, serverNode, characterId;
        long systemOs, session, playerObj;
        float x, y, z;
        int step = 1;
        final Map<String, Integer> got = new TreeMap<String, Integer>();
        final Map<Long, String> labels = new TreeMap<Long, String>();   // brv bT -> "type/resource"
        final Map<Long, Integer> resOf = new TreeMap<Long, Integer>();
        final Map<Long, long[]> moves = new TreeMap<Long, long[]>();    // dest -> {count, distinct}
        final Map<Long, float[]> last = new TreeMap<Long, float[]>();
        long jwuTotal;
    }

    static String account;

    public static void main(String[] args) throws Exception {
        int port = 21300, seconds = 120, after = 20, hz = 10, type = 102016, function = 117;
        String resource = "r_Goblin Scout";
        boolean spawn = true;
        float[] at = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--seconds")) seconds = Integer.parseInt(args[++i]);
            else if (args[i].equals("--after")) after = Integer.parseInt(args[++i]);
            else if (args[i].equals("--hz")) hz = Integer.parseInt(args[++i]);
            else if (args[i].equals("--type")) type = Integer.parseInt(args[++i]);
            else if (args[i].equals("--function")) function = Integer.parseInt(args[++i]);
            else if (args[i].equals("--resource")) resource = args[++i];
            else if (args[i].equals("--no-spawn")) spawn = false;
            else if (args[i].equals("--account")) account = args[++i];   // [audit3 W0-C] e.g. a level-0 account
            else if (args[i].equals("--at")) { String[] p = args[++i].split(","); at = new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) }; }
        }
        PrintStream out = System.out;
        Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        long t0 = System.currentTimeMillis();
        State c = new State();
        c.name = account != null ? account : "gm" + (System.currentTimeMillis() % 100000);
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
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = await(msgs, c, 50, 30000);
        if (dfu == null) { out.println(c.name + ": no 11027 dfu; got " + c.got); return; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("[%6.1f] %s: node%d M=%d server node %d spawn aCl=[%.1f,%.1f,%.1f] -> standing at [%.1f,%.1f,%.1f]",
                (System.currentTimeMillis() - t0) / 1000.0, c.name, c.node, c.characterId, c.serverNode, aCl.x, aCl.y, aCl.z, c.x, c.y, c.z));
        pump(msgs, c, 2000);
        out.println("   player object " + Guid.str(c.playerObj) + ", " + c.labels.size() + " objects announced (brv), got " + c.got);
        if (c.playerObj == 0) { out.println("   no player object (brv ObjectType 114) seen - cannot send the spawn"); }

        long end = System.currentTimeMillis() + seconds * 1000L, nextSend = 0, nextReport = System.currentTimeMillis() + 5000;
        long spawnAt = System.currentTimeMillis() + after * 1000L;
        boolean sent = false;
        float ang = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= nextSend && c.playerObj != 0) {
                nextSend = now + 1000 / hz;
                ang += 2f * (float) Math.PI / (hz * 16);   // a slow 2 m circle, so the position stream is "live"
                sendExx(msgs, c, c.x + 2f * (float) Math.cos(ang), c.y, c.z + 2f * (float) Math.sin(ang), ang);
            }
            if (spawn && !sent && now >= spawnAt && c.playerObj != 0) {
                sent = true;
                sendSpawnMonster(msgs, c, function, type, resource);
                out.println(String.format("[%6.1f] sent /spawn_monster \"%s\" (11078 bc{9237 jrk bt=%d ResourceType=%d}) to %s",
                        (now - t0) / 1000.0, resource, function, type, Guid.str(serverGuid(c, c.playerObj))));
            }
            pump(msgs, c, 20);
            if (now >= nextReport) {
                nextReport = now + 5000;
                StringBuilder sb = new StringBuilder(String.format("[%6.1f] got %s | jwu total %d | objects of type %d: ", (now - t0) / 1000.0, c.got, c.jwuTotal, type));
                int n = 0;
                for (Map.Entry<Long, Integer> e : c.resOf.entrySet()) {
                    if (e.getValue().intValue() != type) continue;
                    long[] mv = c.moves.get(e.getKey());
                    float[] l = c.last.get(e.getKey());
                    sb.append(Guid.str(e.getKey())).append(mv == null ? " (no position updates yet)" : String.format(" (%d updates, %d distinct positions, last [%.1f,%.1f,%.1f])", mv[0], mv[1], l[0], l[1], l[2])).append("; ");
                    n++;
                }
                if (n == 0) sb.append("none");
                out.println(sb);
            }
        }
        out.println(c.name + " node" + c.node + " M=" + c.characterId + " received " + c.got);
        for (Map.Entry<Long, String> e : c.labels.entrySet()) {
            long[] mv = c.moves.get(e.getKey());
            float[] l = c.last.get(e.getKey());
            out.println(String.format("   object %s (%s)%s", Guid.str(e.getKey()), e.getValue(),
                    mv == null ? "" : String.format(": %d jwu, %d distinct positions, last [%.2f,%.2f,%.2f]", mv[0], mv[1], l[0], l[1], l[2])));
        }
        c.login.c.close();
    }

    static long serverGuid(State c, long clientSide) {
        return Guid.make(c.serverNode, Guid.os(clientSide), Guid.obj(clientSide));
    }

    /** hba.ay + hwv.a(Ix, msg): 11078 bc {bJ = 9237 jrk} from the chat proxy to the player object. */
    static void sendSpawnMonster(Msgs msgs, State c, int function, int type, String resource) throws Exception {
        long player = serverGuid(c, c.playerObj);
        long src = Guid.make(c.node, c.characterId, 1000004);
        Object jrk = msgs.create(P_JRK, src, Guid.make(c.serverNode, Guid.os(c.playerObj), 0));   // hba: dst = Ix.getOSGUID()
        msgs.set(jrk, "bt", function);
        msgs.set(jrk, "ResourceType", type);
        msgs.set(jrk, "DisplayName", resource);
        msgs.set(jrk, "SourceObjectGUID", player);
        msgs.set(jrk, "TargetObjectGUID", player);
        Object bc = msgs.create(P_BC, src, player);
        msgs.set(bc, "bJ", jrk);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(bc)));
    }

    /** The client's own movement: 20483 exx {aQa = mq} to the player object (as PosTest). */
    static void sendExx(Msgs msgs, State c, float x, float y, float z, float yaw) throws Exception {
        long dst = serverGuid(c, c.playerObj);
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

    static Record await(Msgs msgs, State c, int type, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while ((r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            note(msgs, c, r);
            if (r.type == type) return r;
            if (System.currentTimeMillis() >= end) break;
        }
        return null;
    }

    static void pump(Msgs msgs, State c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while (System.currentTimeMillis() < end && (r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            note(msgs, c, r);
        }
    }

    static void note(Msgs msgs, State c, Record r) {
        String k = msgs.name(r.type);
        Integer n = c.got.get(k);
        c.got.put(k, n == null ? 1 : n + 1);
        try {
            if (r.type == P_BRV) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int objectType = msgs.getInt(m, "ObjectType"), res = msgs.getInt(m, "aJE");
                long bT = msgs.getGuid(m, "bT");
                if (msgs.getInt(m, "aGI") == 1 && bT != 0) {
                    if (!c.labels.containsKey(bT)) System.out.println(String.format("   %s: brv create %s ObjectType %d resource %d", c.name, Guid.str(bT), objectType, res));
                    c.labels.put(bT, "ObjectType " + objectType + " res " + res);
                    c.resOf.put(bT, res);
                    if (objectType == 114 && Guid.os(bT) == c.characterId && c.playerObj == 0) c.playerObj = bT;
                }
            } else if (r.type == PosData.JWU) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Object ess = msgs.get(m, "jTC");
                float x = fieldInt(ess, "fAe") / 65536f, y = fieldInt(ess, "fAf") / 65536f, z = fieldInt(ess, "fAg") / 65536f;
                long[] mv = c.moves.get(r.dst);
                float[] l = c.last.get(r.dst);
                if (mv == null) { mv = new long[] { 0, 1 }; c.moves.put(r.dst, mv); l = new float[] { x, y, z }; c.last.put(r.dst, l); }
                else if (x != l[0] || y != l[1] || z != l[2]) mv[1]++;
                mv[0]++; l[0] = x; l[1] = y; l[2] = z;
                c.jwuTotal++;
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
