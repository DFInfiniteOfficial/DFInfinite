package dfhost.frontend;

import java.io.File;
import java.util.Random;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [faithful melee 2026-10-29] TEST ONLY transport-level clients for the faithful melee switch (-Ddfhost.melee.faithful=true) on
 * a PRIVATE instance. Uses the {@link TwoPlayerTest} machinery (health tracking from 352 updates, swings as the real client).
 * A and B are fresh characters (auto-created accounts), C an existing GM account (--gm-account, --gm-character) that spawns a
 * monster next to A. B faces +X (bodies face local -Z, so B's body yaw is -90 deg).
 * <ol>
 * <li>wait out the 120 s spawn protection, A and B draw their starting swords;</li>
 * <li>A swings at B from in FRONT (B + 1.4 m X, aiming -X) and from BEHIND (B - 1.4 m X, aiming +X), {@code --swings} each;</li>
 * <li>B starts s_Parry (cgs ConfigType 12) and holds it; A swings from the front and from behind again;</li>
 * <li>C GM-spawns {@code --monster} 5 m from A; A swings at it; the monster fights back (AI node discs).</li>
 * </ol>
 * The host logs (-Ddfhost.disc.log) carry the FRONT/BACK of every disc; this client prints B's health drop per swing.
 * <pre>
 * java -Dtwotest.passwordFile=&lt;instance&gt;\local_secrets\dev_password.txt ... dfhost.frontend.MeleeFaithfulE2E --port 49000
 *      --gm-account df64dev2 --gm-character 50001 [--monster "r_Troll"] [--swings 3]
 * </pre>
 */
public final class MeleeFaithfulE2E {
    static final int S_PARRY = 622370453, P_AOW = 472, P_JRK = 582, P_BC = 1376;

    public static void main(String[] args) throws Exception {
        int port = 49000, swings = 3, gmChar = 0, monsterType = 100974;
        String gmAccount = null, monster = "r_Troll";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--swings")) swings = Integer.parseInt(args[++i]);
            else if (args[i].equals("--gm-account")) gmAccount = args[++i];
            else if (args[i].equals("--gm-character")) gmChar = Integer.parseInt(args[++i]);
            else if (args[i].equals("--monster")) monster = args[++i];
            else if (args[i].equals("--monster-type")) monsterType = Integer.parseInt(args[++i]);
        }
        String pwFile = System.getProperty("twotest.passwordFile");
        String password = pwFile == null ? "testpass" : dfhost.webgate.AccountWeb.Options.readSecret(new File(pwFile));
        TwoPlayerTest.portArg = port;
        TwoPlayerTest.msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        TwoPlayerTest.t0 = System.currentTimeMillis();
        java.io.PrintStream out = TwoPlayerTest.out;
        Random rnd = new Random();
        long stamp = System.currentTimeMillis() % 100000;
        TwoPlayerTest.P a = new TwoPlayerTest.P("A", "mfa" + stamp), b = new TwoPlayerTest.P("B", "mfb" + stamp);
        TwoPlayerTest.all.add(a); TwoPlayerTest.all.add(b);
        if (!enter(a, password, 0, rnd, null)) return;
        if (!enter(b, password, 0, rnd, a)) return;
        TwoPlayerTest.P c = null;
        if (gmAccount != null) { c = new TwoPlayerTest.P("C", gmAccount); TwoPlayerTest.all.add(c); if (!enter(c, password, gmChar, rnd, a)) c = null; }

        out.println(TwoPlayerTest.ts() + " RESULT phase 0: waiting 125 s (spawn protection), A and B draw their swords");
        float bx = a.x + 3f, by = a.y, bz = a.z;
        b.x = bx; b.y = by; b.z = bz; b.yaw = (float) (-Math.PI / 2);   // B faces +X
        TwoPlayerTest.holdStill(20000);
        TwoPlayerTest.equipAndUnsheathe(a);
        TwoPlayerTest.equipAndUnsheathe(b);
        b.yaw = (float) (-Math.PI / 2);
        TwoPlayerTest.holdStill(100000);

        String[] labels = {"FRONT (A at B+1.4X aiming -X)", "BACK (A at B-1.4X aiming +X)"};
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) { out.println(TwoPlayerTest.ts() + " RESULT resting 45 s (A's stamina)"); TwoPlayerTest.holdStill(45000); parry(b, true); }
            for (int side = 0; side < 2; side++) {
                a.x = side == 0 ? bx + 1.4f : bx - 1.4f; a.z = bz; a.yaw = (float) (side == 0 ? -Math.PI / 2 : Math.PI / 2);
                TwoPlayerTest.holdStill(1500);
                for (int k = 0; k < swings; k++) {
                    float before = b.health;
                    TwoPlayerTest.swingAt(a, TwoPlayerTest.S_SWORDS);
                    TwoPlayerTest.holdStill(2200);
                    out.println(String.format("%s RESULT swing %s%s #%d: B health %.1f -> %.1f (drop %.1f)", TwoPlayerTest.ts(), labels[side], pass == 1 ? " B PARRYING" : "", k + 1, before, b.health, before - b.health));
                }
            }
            if (pass == 1) parry(b, false);
        }

        if (c != null) {
            // the monster: C GM-spawns it 5 m north of A, A turns to it and swings, the monster fights back (AI node discs)
            a.x = bx + 20; a.z = bz; a.yaw = 0; c.x = a.x; c.z = a.z + 4; b.x = bx - 20;
            TwoPlayerTest.holdStill(45000);
            spawnMonster(c, monsterType, monster);
            out.println(TwoPlayerTest.ts() + " RESULT C sent /spawn_monster \"" + monster + "\" (" + monsterType + ")");
            TwoPlayerTest.holdStill(8000);
            for (int k = 0; k < 6; k++) { TwoPlayerTest.swingAt(a, TwoPlayerTest.S_SWORDS); TwoPlayerTest.holdStill(2000); }
            out.println(String.format("%s RESULT A's health after the monster fight: %.1f (drops: %d)", TwoPlayerTest.ts(), a.health, a.healthDrops.size()));
        }
        out.println(TwoPlayerTest.ts() + " RESULT B health drops " + b.healthDrops);
        for (TwoPlayerTest.P p : TwoPlayerTest.all) if (p.login != null) p.login.c.close();
    }

    /** s_Parry start / stop as ParryTest sends them (cgs ConfigType 12 targeting oneself, then 4618 aow). */
    static int parryHq;
    static void parry(TwoPlayerTest.P c, boolean start) throws Exception {
        Msgs msgs = TwoPlayerTest.msgs;
        Long so = c.skillObj.get(S_PARRY);
        long src = so != null ? so.longValue() : Guid.make(c.node, c.characterId, 1000004), dst = TwoPlayerTest.serverGuid(c, c.playerObj);
        if (start) {
            parryHq = ++c.session_id;
            Object cgs = msgs.create(TwoPlayerTest.P_CGS, src, dst);
            msgs.set(cgs, "ConfigType", 12); msgs.set(cgs, "hQ", parryHq); msgs.set(cgs, "SkillType", S_PARRY);
            msgs.set(cgs, "TargetObjectGUID", dst); msgs.set(cgs, "IU", dst);
            int[] own = c.objs.get(c.playerObj); msgs.set(cgs, "TargetResourceType", own == null ? 0 : own[1]);
            msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(c.x, c.y, c.z));
            c.login.c.send(SelfTest.toRecord(msgs.toFrame(cgs)));
            TwoPlayerTest.out.println(TwoPlayerTest.ts() + " RESULT B parry start (s_Parry cgs ConfigType 12, hQ " + parryHq + ")");
            TwoPlayerTest.holdStill(1500);
        } else {
            Object aow = msgs.create(P_AOW, src, dst);
            msgs.set(aow, "SkillType", S_PARRY); msgs.set(aow, "hQ", parryHq); msgs.set(aow, "aNl", Boolean.FALSE); msgs.set(aow, "aNm", Boolean.FALSE);
            c.login.c.send(SelfTest.toRecord(msgs.toFrame(aow)));
            TwoPlayerTest.out.println(TwoPlayerTest.ts() + " RESULT B parry stop");
        }
    }

    /** /spawn_monster as GmSpawnTest.sendSpawnMonster: 11078 bc{9237 jrk f_Start Monster Session 117}. */
    static void spawnMonster(TwoPlayerTest.P c, int type, String resource) throws Exception {
        Msgs msgs = TwoPlayerTest.msgs;
        long player = TwoPlayerTest.serverGuid(c, c.playerObj), src = Guid.make(c.node, c.characterId, 1000004);
        Object jrk = msgs.create(P_JRK, src, Guid.make(c.serverNode, Guid.os(c.playerObj), 0));
        msgs.set(jrk, "bt", 117); msgs.set(jrk, "ResourceType", type); msgs.set(jrk, "DisplayName", resource);
        msgs.set(jrk, "SourceObjectGUID", player); msgs.set(jrk, "TargetObjectGUID", player);
        Object bc = msgs.create(P_BC, src, player); msgs.set(bc, "bJ", jrk);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(bc)));
    }

    /** TwoPlayerTest.enter with a password and an existing character (lobbyM != 0: no creation, as EconomyTest.enter). */
    static boolean enter(TwoPlayerTest.P c, String password, int lobbyM, Random rnd, TwoPlayerTest.P near) throws Exception {
        Msgs msgs = TwoPlayerTest.msgs; java.io.PrintStream out = TwoPlayerTest.out;
        c.login = SelfTest.login(TwoPlayerTest.portArg, c.name, password, lobbyM);
        if (c.login.resp == null) { out.println(c.tag + ": no 2008 (fatal " + c.login.fatal + ")"); return false; }
        c.login.c.s.setSoTimeout(5);
        c.node = c.login.resp.clientNodeId; c.serverNode = c.login.resp.value34;
        int s = c.serverNode;
        c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
        dfhost.net.SelfTest.SimClient sc = c.login.c;
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna, "gQ", lobbyM == 0 ? 0L : Guid.make(0, lobbyM, 0));
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        if (lobbyM == 0) {
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
            msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(rnd), SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            Record ak = TwoPlayerTest.await(c, Msgs.P_AKJ, 90000);
            if (ak == null) { out.println(c.tag + ": no 263 akj; got " + c.got); return false; }
            long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
            c.characterId = Guid.os(gq);
            Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna2, "gQ", gq);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
            Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
            msgs.set(khi, "M", c.characterId);
            sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        } else c.characterId = lobbyM;
        Record ibs = TwoPlayerTest.await(c, TwoPlayerTest.P_IBS, 90000);
        if (ibs == null) { out.println(c.tag + ": no 11035 ibs; got " + c.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst; c.session = ibs.src;
        if (near == null) { c.x = aCl.x; c.y = aCl.y; c.z = aCl.z; } else { c.x = near.x + 3f; c.y = near.y; c.z = near.z; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = TwoPlayerTest.await(c, 50, 30000);
        if (dfu == null) { out.println(c.tag + ": no 11027 dfu; got " + c.got); return false; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("%s RESULT %s %s: M=%d spawn [%.1f,%.1f,%.1f] standing at [%.1f,%.1f,%.1f]", TwoPlayerTest.ts(), c.tag, c.name, c.characterId, aCl.x, aCl.y, aCl.z, c.x, c.y, c.z));
        long until = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < until) {
            TwoPlayerTest.pumpAll(10);
            for (TwoPlayerTest.P o : TwoPlayerTest.all) if (o.playerObj != 0 && !o.closed) TwoPlayerTest.sendExx(o, o.x, o.y, o.z, o.yaw);
            Thread.sleep(80);
        }
        return true;
    }
}
