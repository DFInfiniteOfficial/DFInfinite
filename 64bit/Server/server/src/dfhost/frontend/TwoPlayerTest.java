package dfhost.frontend;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

import dfhost.cluster.PosData;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [two-player test 2026-10-21, notes/two_player_test.md] Two transport-level simulated clients on one Frontend prove that
 * players see, hear, hit and lose each other: both log in on fresh accounts, create a character each, complete the spawn
 * handshake (as {@link PosTest}), and stand a few metres apart, streaming their own movement (20483 exx). Client B walks a
 * path. Then: A says something in area chat (2316 cmt to the chat manager (101,8,6), as akg.a(CHATTARGET_AREA, text)
 * does), A performs a melee attack on B (skill start 4617 cgs + skill state change 4620 es, as the real client does for a
 * weapon swing), and finally B disconnects. Everything each client receives is recorded; the result lines say which of
 * the four checks passed.
 *
 * <pre>
 * java -cp classes;...;test1048.jar dfhost.frontend.TwoPlayerTest --port 21400 [--gap 3] [--walk 25] [--linger 90]
 *      [--skill 588369012] [--equip] [--no-melee]
 * full run (Source/server_host/tools/twotest_stack.sh): twotest_stack.sh client --walk 130 --equip --linger 75
 * </pre>
 * Ids: 588369012 = s_Greatswords (skilltree.xml), the skill the owner's swings used in the live log; with {@code --equip}
 * A equips its starting r_Leafblade (7960 ctc), unsheathes it (s_Unsheathe Object) and swings s_Swords (395485638).
 * A fresh character's health blocks negative changes for 120 s after its initial spawn (hnd INITIAL_SPAWN -> aV(120)), so
 * the swings must come later than that ({@code --walk 130}) for the victim to lose health; earlier swings only drain stamina.
 * The run ends with "CHECK 1..4" lines (PASS / FAIL).
 */
public final class TwoPlayerTest {
    static final int P_BRV = 368, P_IBS = 411, P_EXX = 799, P_CMT = 230, P_JAZ = 4, P_CGS = 471, P_ES = 474, P_KFH = 473,
            P_AOW = 472, P_LPV = 410;

    static final class P {
        final String tag, name;
        SelfTest.Login login;
        int node, serverNode, characterId;
        long systemOs, session, playerObj, meshObj;
        float x, y, z, yaw;            // own reported position
        float sx, sy, sz;              // spawn position from 11035
        int step = 1, session_id = 100;
        boolean closed;
        final Map<String, Integer> got = new TreeMap<String, Integer>();
        final Map<Long, int[]> objs = new TreeMap<Long, int[]>();        // brv bT -> {ObjectType, res}
        final Map<Integer, Long> skillObj = new TreeMap<Integer, Long>(); // res -> own object (skills etc.)
        final TreeSet<Long> removed = new TreeSet<Long>();
        final Map<Long, PosTest.Dest> dests = new TreeMap<Long, PosTest.Dest>();
        final List<String> chat = new ArrayList<String>();
        final List<String> events = new ArrayList<String>();
        final List<Integer> notifs = new ArrayList<Integer>();   // heu aKM (ChatNotificationType ordinals)
        final List<String> heuText = new ArrayList<String>();    // [area spells 2026-10-22] the same heu, described (SpellTest reads the damage type)
        final List<String> healthDrops = new ArrayList<String>();
        float health = -1;
        long firstSeenOther = 0;
        P(String tag, String name) { this.tag = tag; this.name = name; }
    }

    static PrintStream out = System.out;
    static long t0;
    static Msgs msgs;
    static final List<P> all = new ArrayList<P>();

    static String ts() { return String.format("[%6.1f]", (System.currentTimeMillis() - t0) / 1000.0); }

    public static void main(String[] args) throws Exception {
        int port = 21400, walk = 25, linger = 90, skill = 588369012;
        float gap = 3f;
        boolean melee = true, equip = false;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--gap")) gap = Float.parseFloat(args[++i]);
            else if (args[i].equals("--walk")) walk = Integer.parseInt(args[++i]);
            else if (args[i].equals("--linger")) linger = Integer.parseInt(args[++i]);
            else if (args[i].equals("--skill")) skill = Integer.parseInt(args[++i]);
            else if (args[i].equals("--no-melee")) melee = false;
            else if (args[i].equals("--equip")) equip = true;
        }
        portArg = port;
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        t0 = System.currentTimeMillis();
        long stamp = System.currentTimeMillis() % 100000;
        P a = new P("A", "twoa" + stamp), b = new P("B", "twob" + stamp);
        all.add(a); all.add(b);

        if (!enter(a, rnd, null)) return;
        if (!enter(b, rnd, a)) return;

        // ---- phase 1: both stand, B walks a path beside A; collect brv / jwu
        out.println(ts() + " phase 1: A stands at its spawn, B walks " + gap + ".." + (gap + 5) + " m east of A for " + walk + " s");
        long end = System.currentTimeMillis() + walk * 1000L, nextSend = 0, nextReport = System.currentTimeMillis() + 5000;
        float ph = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= nextSend) {
                nextSend = now + 100;
                ph += 0.1f;
                sendExx(a, a.x, a.y, a.z, 0f);
                float off = gap + 2.5f - 2.5f * (float) Math.cos(ph * 2 * Math.PI / 10.0);   // gap .. gap+5 m, 10 s period
                b.x = a.x + off; b.z = a.z + 1.5f * (float) Math.sin(ph * 2 * Math.PI / 10.0);
                sendExx(b, b.x, a.y, b.z, 0f);
            }
            pumpAll(10);
            if (now >= nextReport) { nextReport = now + 5000; report(); }
        }
        report();
        dumpOwn(a);
        positionCheck(a, b);
        positionCheck(b, a);

        // ---- phase 2: area chat A -> B (and B -> A)
        String textA = "hello from A " + stamp, textB = "hello from B " + stamp;
        sendSay(a, textA);
        out.println(ts() + " A says '" + textA + "' (2316 cmt CHATTARGET_AREA to (101,8,6))");
        holdStill(3000);
        sendSay(b, textB);
        out.println(ts() + " B says '" + textB + "'");
        holdStill(4000);

        // ---- phase 3: melee A -> B. The disc's forward is rotation*(0,0,1) (ksp.aEU), so with yaw 0 A faces +Z:
        // (a) B 1.5 m north (+Z) of A, A faces north; (b) B 1.5 m east (+X), A turned to face east (yaw +90 deg).
        if (melee) {
            float ax = a.x, az = a.z;
            b.x = ax; b.z = az + 1.5f;
            holdStill(3000);
            if (equip) { equipAndUnsheathe(a); if (skill == 588369012) skill = S_SWORDS; }
            for (int swing = 0; swing < 3; swing++) {
                if (swing == 2) {
                    a.yaw = (float) (Math.PI / 2);
                    b.x = ax + 1.5f; b.z = az;
                    out.println(ts() + " A turns to face east (yaw +90 deg), B steps 1.5 m east of A");
                    holdStill(1500);
                }
                swingAt(a, skill);
                holdStill(2500);
            }
            holdStill(3000);
            a.yaw = 0;
        }

        // ---- phase 4: B disconnects; A watches for the removal of B's objects
        out.println(ts() + " phase 4: B closes its socket (disconnect without logout); A keeps standing for " + linger + " s");
        b.login.c.close();
        b.closed = true;
        long lend = System.currentTimeMillis() + linger * 1000L;
        nextReport = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < lend) {
            long now = System.currentTimeMillis();
            if (now >= nextSend) { nextSend = now + 100; sendExx(a, a.x, a.y, a.z, 0f); }
            pumpAll(10);
            if (now >= nextReport) {
                nextReport = now + 10000;
                int bo = 0, br = 0;
                for (Long g : a.objs.keySet()) if (Guid.os(g) == b.characterId) { bo++; if (a.removed.contains(g)) br++; }
                out.println(ts() + " A: B's objects announced " + bo + ", removed " + br);
            }
        }

        // ---- summary
        out.println();
        out.println("==== SUMMARY ====");
        verdicts(a, b, textA, textB);
        for (P p : all) {
            P o = p == a ? b : a;
            out.println(p.tag + " " + p.name + " node" + p.node + " M=" + p.characterId + " player " + Guid.str(p.playerObj) + " mesh " + Guid.str(p.meshObj) + " received " + p.got);
            int seen = 0, rem = 0;
            for (Map.Entry<Long, int[]> e : p.objs.entrySet()) {
                if (Guid.os(e.getKey()) != o.characterId) continue;
                seen++;
                boolean r = p.removed.contains(e.getKey());
                if (r) rem++;
                PosTest.Dest d = p.dests.get(e.getKey());
                out.println(String.format("   %s's copy of %s object %s ObjectType %d res %d%s%s", p.tag, o.tag, Guid.str(e.getKey()), e.getValue()[0], e.getValue()[1],
                        d == null ? "" : String.format(": %d jwu, %d distinct, first [%.2f,%.2f,%.2f] last [%.2f,%.2f,%.2f]", d.count, d.distinct, d.fx, d.fy, d.fz, d.lx, d.ly, d.lz),
                        r ? " REMOVED" : ""));
            }
            out.println("   " + p.tag + " saw " + seen + " of " + o.tag + "'s objects, " + rem + " removed; chat received: " + p.chat);
            for (String ev : p.events) out.println("   event: " + ev);
        }
        a.login.c.close();
    }

    // ================================================================== login / world entry

    static boolean enter(P c, Random rnd, P near) throws Exception {
        c.login = SelfTest.login(portArg, c.name, "testpass", 0);
        if (c.login.resp == null) { out.println(c.tag + ": no 2008 (fatal " + c.login.fatal + ")"); return false; }
        c.login.c.s.setSoTimeout(5);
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
        Record ak = await(c, Msgs.P_AKJ, 90000);
        if (ak == null) { out.println(c.tag + ": no 263 akj; got " + c.got); return false; }
        long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
        c.characterId = Guid.os(gq);
        out.println(ts() + " " + c.tag + " " + c.name + ": character created, 263 akj gQ " + Guid.str(gq));
        Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna2, "gQ", gq);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
        Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
        msgs.set(khi, "M", c.characterId);
        sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        Record ibs = await(c, P_IBS, 90000);
        if (ibs == null) { out.println(c.tag + ": no 11035 ibs; got " + c.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.sx = aCl.x; c.sy = aCl.y; c.sz = aCl.z;
        if (near == null) { c.x = aCl.x; c.y = aCl.y; c.z = aCl.z; }
        else { c.x = near.x + 3f; c.y = near.y; c.z = near.z; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = await(c, 50, 30000);
        if (dfu == null) { out.println(c.tag + ": no 11027 dfu; got " + c.got); return false; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("%s %s %s: node%d M=%d server node %d spawn aCl=[%.1f,%.1f,%.1f] -> standing at [%.1f,%.1f,%.1f]",
                ts(), c.tag, c.name, c.node, c.characterId, c.serverNode, aCl.x, aCl.y, aCl.z, c.x, c.y, c.z));
        long until = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < until) {
            pumpAll(10);
            if (c.playerObj != 0) sendExx(c, c.x, c.y, c.z, 0f);
            for (P o : all) if (o != c && o.playerObj != 0 && !o.closed) sendExx(o, o.x, o.y, o.z, 0f);
            Thread.sleep(80);
        }
        out.println(ts() + "   " + c.tag + " player object " + Guid.str(c.playerObj) + ", mesh " + Guid.str(c.meshObj) + ", " + c.objs.size() + " objects announced, got " + c.got);
        StringBuilder own = new StringBuilder();
        for (Map.Entry<Long, int[]> e : c.objs.entrySet())
            if (Guid.os(e.getKey()) == c.characterId) own.append(Guid.obj(e.getKey())).append(':').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append(' ');
        out.println("   " + c.tag + " own objects (obj:ObjectType/res): " + own);
        return true;
    }

    static void dumpOwn(P c) {
        StringBuilder own = new StringBuilder();
        for (Map.Entry<Long, int[]> e : c.objs.entrySet())
            if (Guid.os(e.getKey()) == c.characterId) own.append(Guid.obj(e.getKey())).append(':').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append(' ');
        out.println(ts() + " " + c.tag + " own objects (obj:ObjectType/res): " + own);
    }

    static void verdicts(P a, P b, String textA, String textB) {
        for (P p : new P[] { a, b }) {
            P o = p == a ? b : a;
            int seen = 0; long j = 0, distinct = 0;
            for (Long g : p.objs.keySet()) if (Guid.os(g) == o.characterId) seen++;
            for (Map.Entry<Long, PosTest.Dest> e : p.dests.entrySet()) if (Guid.os(e.getKey()) == o.characterId) { j += e.getValue().count; distinct += e.getValue().distinct; }
            float[] er = errs.get(p.tag);
            out.println(String.format("CHECK 1 %s sees %s: %d objects created (11033 brv aGI 1), %d position updates (404 jwu) with %d distinct positions, mean diff %.2f m -> %s",
                    p.tag, o.tag, seen, j, distinct, er == null ? -1f : er[0] / er[1], seen > 0 && j > 0 ? "PASS" : "FAIL"));
        }
        boolean chatAB = false, chatBA = false;
        for (String s : b.chat) if (s.contains(textA)) chatAB = true;
        for (String s : a.chat) if (s.contains(textB)) chatBA = true;
        out.println("CHECK 2 chat: A->B " + (chatAB ? "PASS" : "FAIL") + ", B->A " + (chatBA ? "PASS" : "FAIL"));
        out.println("CHECK 3 PvP: A notifications " + a.notifs + ", B notifications " + b.notifs + "; B health drops " + b.healthDrops + " -> "
                + (b.notifs.contains(9) && !b.healthDrops.isEmpty() ? "PASS (9 = DAMAGE_RECEIVED_FROM_PLAYER)" : "FAIL"));
        boolean rem = false;
        for (Long g : a.removed) if (Guid.os(g) == b.characterId && Guid.obj(g) == Guid.obj(b.playerObj)) rem = true;
        out.println("CHECK 4 leave: A got 11033 brv aGI 2 for B's player object -> " + (rem ? "PASS" : "FAIL"));
    }

    static float fieldFloat(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.getFloat(o); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    static int portArg = 21400;
    static int portOf() { return portArg; }

    // ================================================================== actions

    /** 20483 exx {aQa = mq} to the player object on its home node (acd.java:91), as PosTest. */
    static void sendExx(P c, float x, float y, float z, float yaw) throws Exception {
        if (c.closed || c.playerObj == 0) return;
        c.x = x; c.y = y; c.z = z; c.yaw = yaw;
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

    /** akg.a(CHATTARGET_AREA, text): 2316 cmt from the client's chat proxy GUID (C,14,102) (= bvd.cXO) to bvd.cWb (101,8,6). */
    static void sendSay(P c, String text) throws Exception {
        Class<?> target = Class.forName("spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatMessageTarget");
        int area = ((Enum<?>) target.getField("CHATTARGET_AREA").get(null)).ordinal();
        Object cmt = msgs.create(P_CMT, Guid.make(c.node, 14, 102), Guid.make(101, 8, 6));
        msgs.set(cmt, "dNi", area);
        msgs.set(cmt, "dNk", text);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(cmt)));
    }

    static final int S_UNSHEATHE = 655643382, S_SWORDS = 395485638;
    static int reqCounter = 0;

    /**
     * Equip the starting weapon (the first own ObjectType 30 item, a fresh character's r_Leafblade) the way the client's
     * inventory window does (amh.a(clk, eio, SFPoint, n) -> 7960 ctc {dZf source container, dZg item, dZi = dZj target
     * container, dZh target inventory, GU slot, bu request counter}), as in the owner's first session (frontend_host_session1.log
     * 22:00:01: from the inventory root 10026 to container 10121 slot 0), then s_Unsheathe Object (cgs, as 22:00:20).
     */
    static void equipAndUnsheathe(P c) throws Exception {
        long item = 0;
        for (Map.Entry<Long, int[]> e : c.objs.entrySet())
            if (Guid.os(e.getKey()) == c.characterId && e.getValue()[0] == 30) { item = e.getKey(); break; }
        if (item == 0) { out.println(ts() + " " + c.tag + ": no item (ObjectType 30) seen - cannot equip"); return; }
        long root = Guid.make(c.node, c.characterId, Integer.getInteger("twotest.root", 10026));
        long target = Guid.make(c.node, c.characterId, Integer.getInteger("twotest.target", 10121));
        long inv = Guid.make(c.node, c.characterId, Integer.getInteger("twotest.inv", 10026));
        Object ctc = msgs.create(389, Guid.make(c.node, c.characterId, 10025), serverGuid(c, c.playerObj));
        msgs.set(ctc, "dZf", root);
        msgs.set(ctc, "dZg", item);
        msgs.set(ctc, "dZi", target);
        msgs.set(ctc, "dZj", target);
        msgs.set(ctc, "dZh", inv);
        msgs.set(ctc, "GU", Integer.getInteger("twotest.slot", 0));
        msgs.set(ctc, "bu", ++reqCounter);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(ctc)));
        out.println(ts() + " " + c.tag + " equip: 7960 ctc{dZf=" + Guid.str(root) + " dZg=" + Guid.str(item) + " dZi=" + Guid.str(target) + " dZh=" + Guid.str(inv) + "}");
        holdStill(2500);
        unsheathe(c);
    }

    /** s_Unsheathe Object (default skill): cgs ConfigType 0, like a key press (session1 22:00:20). */
    static void unsheathe(P c) throws Exception {
        int unsheathe = S_UNSHEATHE;
        Long obj = null;
        obj = c.skillObj.get(unsheathe);
        long src = obj != null ? obj.longValue() : Guid.make(c.node, c.characterId, 1000004);
        int hq = ++c.session_id;
        Object cgs = msgs.create(P_CGS, src, serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0);
        msgs.set(cgs, "hQ", hq);
        msgs.set(cgs, "SkillType", unsheathe);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(cgs)));
        out.println(ts() + " " + c.tag + " unsheathe: cgs{SkillType=" + unsheathe + " hQ=" + hq + "} from " + Guid.str(src));
        holdStill(2500);
    }

    /**
     * A weapon swing as the real client sent it (live frontend_host.log 09:31:43-46): 4617 cgs {ConfigType 0, hQ = new
     * session id, SkillType = the weapon skill} from the skill's client object to the player object, then ~0.5 s later
     * 4620 es {hQ, hR 5, SkillType, hS true, Position, Rotation, hT} (the release with the attacker's transform).
     */
    static void swingAt(P c, int skill) throws Exception {
        Long obj = c.skillObj.get(skill);
        long src = obj != null ? obj.longValue() : Guid.make(c.node, c.characterId, 1000004);
        int hq = ++c.session_id;
        Object cgs = msgs.create(P_CGS, src, serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0);
        msgs.set(cgs, "hQ", hq);
        msgs.set(cgs, "SkillType", skill);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(cgs)));
        holdStill(500);
        Object es = msgs.create(P_ES, src, serverGuid(c, c.playerObj));
        msgs.set(es, "hQ", hq);
        msgs.set(es, "hR", 5);
        msgs.set(es, "SkillType", skill);
        msgs.set(es, "hS", Boolean.TRUE);
        msgs.set(es, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.0f, c.z));
        Class<?> jei = Class.forName("jei");
        java.lang.reflect.Constructor<?> jc = jei.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        msgs.set(es, "Rotation", jc.newInstance(0f, (float) Math.sin(c.yaw / 2), 0f, (float) Math.cos(c.yaw / 2)));
        msgs.set(es, "hT", Double.valueOf(0.5));
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(es)));
        out.println(ts() + " " + c.tag + " swing: cgs + es{hR=5} SkillType=" + skill + " hQ=" + hq + " from " + Guid.str(src) + (obj == null ? " (skill object not seen, used the movement source)" : "")
                + String.format(" at [%.1f,%.1f,%.1f]", c.x, c.y, c.z));
    }

    static long serverGuid(P c, long clientSide) {
        return Guid.make(c.serverNode, Guid.os(clientSide), Guid.obj(clientSide));
    }

    /** Keeps both clients streaming their current position for ms while reading everything. */
    static void holdStill(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; for (P p : all) sendExx(p, p.x, p.y, p.z, p.yaw); }
            pumpAll(10);
        }
    }

    // ================================================================== receive

    static Record await(P c, int type, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Record r = SelfTest.nextApp(c.login.c, 20);
            if (r != null) {
                note(c, r);
                if (r.type == type) return r;
            }
            for (P o : all) if (o != c && o.login != null && !o.closed) drain(o, 2);
        }
        return null;
    }

    static void pumpAll(long ms) throws Exception {
        for (P p : all) if (p.login != null && !p.closed) drain(p, ms);
    }

    static void drain(P p, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        try {
            while ((r = SelfTest.nextApp(p.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
                note(p, r);
                if (System.currentTimeMillis() >= end) break;
            }
        } catch (java.io.EOFException e) {
            if (!p.closed) { out.println(ts() + " " + p.tag + ": server closed the connection"); p.closed = true; }
        }
    }

    static P other(P p) { return all.get(0) == p ? (all.size() > 1 ? all.get(1) : null) : all.get(0); }

    /** [spell effects 2026-10-23] TEST ONLY hook: SpellFxTest sees every record a simulated client receives. */
    interface Tap { void accept(P c, Record r) throws Exception; }
    static Tap tap = null;

    static void note(P c, Record r) {
        if (tap != null) { try { tap.accept(c, r); } catch (Exception e) { out.println("   " + c.tag + ": tap failed: " + e); } }
        String k = c.tag.equals("") ? "" : (r.type < 2048 ? msgs.name(r.type) : "t" + r.type);
        Integer n = c.got.get(k);
        c.got.put(k, n == null ? 1 : n + 1);
        P o = other(c);
        try {
            if (r.type == P_BRV) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int act = msgs.getInt(m, "aGI");
                int objectType = msgs.getInt(m, "ObjectType"), res = msgs.getInt(m, "aJE");
                long bT = msgs.getGuid(m, "bT");
                { String kk = "brv aGI=" + act + (o != null && Guid.os(bT) == o.characterId ? " other" : Guid.os(bT) == c.characterId ? " own" : ""); Integer nn = c.got.get(kk); c.got.put(kk, nn == null ? 1 : nn + 1); }
                if (bT == 0) return;
                boolean otherObj = o != null && o.characterId != 0 && Guid.os(bT) == o.characterId;
                if (act == 1) {
                    if (!c.objs.containsKey(bT)) {
                        c.objs.put(bT, new int[] { objectType, res });
                        if (Guid.os(bT) == c.characterId) {
                            if (DUMP_LI && c.tag.equals("A")) {
                                Object li = msgs.get(m, "Li");
                                int cnt = li == null ? 0 : java.lang.reflect.Array.getLength(li);
                                StringBuilder sb = new StringBuilder();
                                for (int i = 0; i < cnt; i++) { Object e = java.lang.reflect.Array.get(li, i); sb.append("\n        ").append(e == null ? "null" : e.getClass().getName() + " " + msgs.describe(e)); }
                                out.println("   A own create " + Guid.str(bT) + " ObjectType " + objectType + " res " + res + " Li " + cnt + sb);
                            }
                            if (objectType == 114 && c.playerObj == 0) c.playerObj = bT;
                            if (objectType == 13 && c.meshObj == 0) c.meshObj = bT;
                            if (!c.skillObj.containsKey(res)) c.skillObj.put(res, bT);
                        }
                        if (otherObj) {
                            if (c.firstSeenOther == 0) c.firstSeenOther = System.currentTimeMillis();
                            String ev = String.format("%s brv CREATE %s ObjectType %d res %d (src %s dst %s)", ts(), Guid.str(bT), objectType, res, Guid.str(r.src), Guid.str(r.dst));
                            c.events.add(ev);
                            out.println("   " + c.tag + ": " + ev);
                        }
                    }
                    c.removed.remove(bT);
                } else if (act == 2) {
                    if (otherObj || Guid.os(bT) == c.characterId) {
                        String ev = String.format("%s brv REMOVE (aGI 2) %s ObjectType %d res %d (src %s dst %s)", ts(), Guid.str(bT), objectType, res, Guid.str(r.src), Guid.str(r.dst));
                        c.events.add(ev);
                        out.println("   " + c.tag + ": " + ev);
                    }
                    c.removed.add(bT);
                } else if (act == 4 && (otherObj || Guid.os(bT) == c.characterId)) {
                    Object li = msgs.get(m, "Li");
                    int cnt = li == null ? 0 : java.lang.reflect.Array.getLength(li);
                    if (Guid.os(bT) == c.characterId && Guid.obj(bT) == Guid.obj(c.playerObj)) {
                        for (int i = 0; i < cnt; i++) {
                            Object e = java.lang.reflect.Array.get(li, i);
                            try {
                                if (e != null && PosTest.fieldInt(e, "tj") == 352) {
                                    float h = fieldFloat(e, "ake");
                                    if (c.health >= 0 && h < c.health - 0.1f) { String hd = String.format("%s own Health (attribute 352) %.1f -> %.1f", ts(), c.health, h); c.healthDrops.add(hd); out.println("   " + c.tag + ": " + hd); }
                                    c.health = h;
                                }
                            } catch (Exception ignored) { }
                        }
                    }
                    String ev = String.format("%s brv UPDATE (aGI 4) %s (%s) with %d attribute(s)%s", ts(), Guid.str(bT), Guid.os(bT) == c.characterId ? "own" : "other's", cnt, cnt > 0 ? ": " + describeLi(li) : "");
                    if (c.events.size() < 400) c.events.add(ev);
                    if (printedUpd++ < 100000) out.println("   " + c.tag + ": " + ev);
                }
            } else if (r.type == PosData.JWU) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                Object ess = msgs.get(m, "jTC");
                int step = msgs.getInt(m, "vS");
                float x = PosTest.fieldInt(ess, "fAe") / 65536f, y = PosTest.fieldInt(ess, "fAf") / 65536f, z = PosTest.fieldInt(ess, "fAg") / 65536f;
                PosTest.Dest d = c.dests.get(r.dst);
                long now = System.currentTimeMillis();
                if (d == null) {
                    d = new PosTest.Dest(); c.dests.put(r.dst, d);
                    d.fx = x; d.fy = y; d.fz = z; d.firstMs = now; d.distinct = 1;
                    out.println(String.format("   %s: first jwu for %s from %s: step %d at [%.2f,%.2f,%.2f]", c.tag, Guid.str(r.dst), Guid.str(r.src), step, x, y, z));
                } else if (x != d.lx || y != d.ly || z != d.lz) {
                    d.distinct++;
                }
                d.count++; d.lx = x; d.ly = y; d.lz = z; d.lastStep = step; d.lastMs = now;
                if (o != null && Guid.os(r.dst) == o.characterId) {
                    float dx = x - o.x, dz = z - o.z;
                    float err = (float) Math.sqrt(dx * dx + dz * dz);
                    if (d.count <= 3 || d.count % 50 == 0)
                        out.println(String.format("   %s: jwu #%d for %s's %s at [%.2f,%.2f,%.2f]; %s now reports [%.2f,%.2f,%.2f] (horizontal diff %.2f m)",
                                c.tag, d.count, o.tag, Guid.str(r.dst), x, y, z, o.tag, o.x, o.y, o.z, err));
                    float[] e = errs.get(c.tag);
                    if (e == null) { e = new float[3]; errs.put(c.tag, e); }
                    e[0] += err; e[1] += 1; if (err > e[2]) e[2] = err;
                }
            } else if (r.type == P_JAZ) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                String s = String.format("2315 jaz{dNi=%d, gcy='%s', dNk='%s'} %s -> %s", msgs.getInt(m, "dNi"), msgs.get(m, "gcy"), msgs.get(m, "dNk"), Guid.str(r.src), Guid.str(r.dst));
                c.chat.add(s);
                out.println(ts() + "   " + c.tag + ": CHAT " + s);
            } else if (r.type == 356) {   // heu 2305 chat notification
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                out.println(ts() + "   " + c.tag + ": 2305 heu " + msgs.describe(m));
                c.notifs.add(msgs.getInt(m, "aKM"));
                c.heuText.add(msgs.getInt(m, "aKM") + "|" + msgs.describe(m));
            } else if (r.type == P_LPV) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                String ev = ts() + " 11034 lpv " + msgs.describe(m);
                c.events.add(ev);
                out.println("   " + c.tag + ": " + ev);
            }
        } catch (Exception e) {
            out.println("   " + c.tag + ": could not inspect " + k + ": " + e);
        }
    }

    static final Map<String, float[]> errs = new TreeMap<String, float[]>();
    static final boolean DUMP_LI = Boolean.getBoolean("twotest.dumpLi");
    static int printedUpd = 0;

    static String describeLi(Object li) {
        StringBuilder sb = new StringBuilder();
        int n = java.lang.reflect.Array.getLength(li);
        for (int i = 0; i < n && i < 6; i++) {
            Object e = java.lang.reflect.Array.get(li, i);
            sb.append(e == null ? "null" : msgs.describe(e)).append(i + 1 < n ? "; " : "");
        }
        if (n > 6) sb.append(" ...");
        return sb.toString();
    }

    static void positionCheck(P viewer, P mover) {
        int n = 0;
        for (Map.Entry<Long, PosTest.Dest> e : viewer.dests.entrySet()) {
            if (Guid.os(e.getKey()) != mover.characterId) continue;
            PosTest.Dest d = e.getValue();
            out.println(String.format("%s CHECK positions: %s received %d jwu (%d distinct) for %s's %s, first [%.2f,%.2f,%.2f] last [%.2f,%.2f,%.2f]",
                    ts(), viewer.tag, d.count, d.distinct, mover.tag, Guid.str(e.getKey()), d.fx, d.fy, d.fz, d.lx, d.ly, d.lz));
            n++;
        }
        float[] er = errs.get(viewer.tag);
        if (er != null) out.println(String.format("   %s: mean horizontal diff to %s's latest reported position %.2f m, max %.2f m over %d samples", viewer.tag, mover.tag, er[0] / er[1], er[2], (int) er[1]));
        if (n == 0) out.println(ts() + " CHECK positions: " + viewer.tag + " received NO jwu for " + mover.tag);
    }

    static void report() {
        StringBuilder sb = new StringBuilder(ts());
        for (P p : all) {
            P o = other(p);
            int seen = 0;
            long j = 0;
            for (Long g : p.objs.keySet()) if (Guid.os(g) == o.characterId) seen++;
            for (Map.Entry<Long, PosTest.Dest> e : p.dests.entrySet()) if (Guid.os(e.getKey()) == o.characterId) j += e.getValue().count;
            sb.append(String.format(" %s: sees %d of %s's objects, %d jwu for them;", p.tag, seen, o.tag, j));
        }
        out.println(sb);
    }
}
