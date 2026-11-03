package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [security pass 2026-11-01, Research/Notes/SECURITY_FIXES_2026-11-01.md] TEST ONLY. One transport-level client logs in (EconomyTest.enter)
 * and sends what a MODIFIED client could send; the Frontend / GameLogic / AI logs then say what was refused. Run it once as a player
 * account (expect: every probe refused) and once as a staff account (expect: the staff probes forwarded, the forged ones refused).
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.SecurityTest --port 46000 --account df64probe --character 50002 --password-file F
 *      --logs &lt;stack logs dir&gt; --expect player|staff [--other M]
 * </pre>
 * Probes (each one record): forged src on another client node; dst another client node; dst a multicast group; 258 cmq (forged
 * login); 7186 jkm (forged save reply) to the GameLogic; 799 exx into another character's object space; staff: 16645 gnw FO 2
 * (god mode) to the own body, 9235 afn (skill_add_all) straight to the own object space, 11078 bc{4624 hhh} (skill_set_level_for_all),
 * 13316 ilj (ai_die) to a monster, 16645 gnw aimed at ANOTHER character's body. Normal play: position stream + area chat before and
 * after; the session must stay connected.
 */
public final class SecurityTest {
    static int pass, fail;

    static void check(boolean ok, String what) {
        if (ok) pass++; else fail++;
        EconomyTest.out.println(EconomyTest.ts() + (ok ? " CHECK PASS " : " CHECK FAIL ") + what);
    }

    public static void main(String[] args) throws Exception {
        String account = null, logs = null, expect = "player";
        int character = 0, other = 0, otherObj = 50, otherInv = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new File(args[++i]));
            else if (args[i].equals("--logs")) logs = args[++i];
            else if (args[i].equals("--expect")) expect = args[++i];
            else if (args[i].equals("--other")) other = Integer.parseInt(args[++i]);
            else if (args[i].equals("--other-obj")) otherObj = Integer.parseInt(args[++i]);   // the other character's object (default 50 = PSO; its inventory manager from its 11027 dfu epV)
            else if (args[i].equals("--other-inv")) otherInv = Integer.parseInt(args[++i]);   // the other character's backpack inventory (11027 dfu epZ)
        }
        boolean staff = expect.equals("staff");
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        Msgs msgs = EconomyTest.msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        long fe0 = size(new File(logs, "frontend.log")), gl0 = size(new File(logs, "gl300.log")), ai0 = size(new File(logs, "ai400.log"));
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!EconomyTest.enter(c)) { check(false, "login"); finish(); return; }
        int M = c.characterId, node = c.node, S = c.serverNode;
        if (other == 0) other = M == 50001 ? 50002 : 50001;
        long own = EconomyTest.serverGuid(c, c.playerObj), src = EconomyTest.proxyGuid(c);
        long otherBody = Guid.make(S, other, Guid.obj(c.playerObj));
        EconomyTest.out.println(EconomyTest.ts() + " M=" + M + " node" + node + " body " + Guid.str(own) + "; other character's body " + Guid.str(otherBody));
        RecallTest.say(c, "!recall status");

        EconomyTest.out.println(EconomyTest.ts() + " ===== forged / cross-client records");
        raw(c, 230, Guid.make(node + 1, 21, 6), Guid.make(101, 8, 6), cmt(msgs, "forged src"), "src on another client node");
        raw(c, 230, Guid.make(node, 21, 6), Guid.make(node + 1, 21, 6), cmt(msgs, "to another client"), "dst another client node");
        raw(c, 230, Guid.make(node, 21, 6), Guid.make(65529, 100, 1), cmt(msgs, "multicast"), "dst a multicast group");
        Object cmq = msgs.create(Msgs.P_CMQ, Guid.make(node, 21, 6), Guid.make(101, 8, 8));
        msgs.set(cmq, "gS", "x"); msgs.set(cmq, "dMT", ""); msgs.set(cmq, "OO", ""); msgs.set(cmq, "dMS", Boolean.TRUE); msgs.set(cmq, "dMQ", 15);
        EconomyTest.send(c, cmq);
        note("258 cmq (forged admin login)");
        Object jkm = msgs.create(935, Guid.make(node, 8, 20), Guid.make(S, 8, 2));
        msgs.set(jkm, "bu", 1);
        EconomyTest.send(c, jkm);
        note("7186 jkm (forged save reply)");
        Object exx = msgs.create(799, src, otherBody);
        Object mq = mq(c);
        msgs.set(exx, "aQa", mq);
        EconomyTest.send(c, exx);
        note("799 exx into another character's object space");

        // [security pass 2 2026-11-01, SEC-05 / SEC-06, Research/Notes/SECURITY_FIXES_2026-11-01_part2.md]
        EconomyTest.out.println(EconomyTest.ts() + " ===== server-only inventory / trade records, cross-owner inventory request");
        Object knv = msgs.create(1391, src, own);   // 7993 resource credit (server step) to the own body
        msgs.set(knv, "bu", 1);
        EconomyTest.send(c, knv);
        note("7993 knv (internal resource credit) to the own body");
        Object ikh = msgs.create(809, src, own);    // 7974 item tree (server step)
        msgs.set(ikh, "bu", 1);
        EconomyTest.send(c, ikh);
        note("7974 ikh (internal item tree) to the own body");
        Object fxz = msgs.create(1183, src, own);   // 18443 trading storages' transfer answer
        EconomyTest.send(c, fxz);
        note("18443 fxz (trading storage handshake)");
        long otherTarget = Guid.make(S, other, otherObj);
        Object ctc = msgs.create(EconomyTest.P_CTC, src, otherTarget);   // an item request addressed to ANOTHER character's object
        msgs.set(ctc, "dZf", Guid.make(S, other, 1));
        msgs.set(ctc, "dZg", Guid.make(S, other, 2));
        msgs.set(ctc, "dZi", Guid.make(S, M, 1));
        msgs.set(ctc, "dZh", Guid.make(S, M, 1));
        msgs.set(ctc, "GU", 0);
        msgs.set(ctc, "bu", 77);
        EconomyTest.send(c, ctc);
        note("7960 ctc addressed to ANOTHER character's object " + Guid.str(otherTarget));
        if (otherInv != 0) {
            Object ctc2 = msgs.create(EconomyTest.P_CTC, src, own);   // an own request that names ANOTHER character's inventory as the target
            msgs.set(ctc2, "dZf", Guid.make(S, M, 1));
            msgs.set(ctc2, "dZg", Guid.make(S, M, 2));
            msgs.set(ctc2, "dZi", Guid.make(S, other, otherInv));
            msgs.set(ctc2, "dZh", Guid.make(S, other, otherInv));
            msgs.set(ctc2, "GU", 0);
            msgs.set(ctc2, "bu", 78);
            EconomyTest.send(c, ctc2);
            note("7960 ctc naming ANOTHER character's inventory " + Guid.str(Guid.make(S, other, otherInv)) + " as the target");
        }

        EconomyTest.out.println(EconomyTest.ts() + " ===== staff records (" + (staff ? "staff account: forwarded" : "player account: refused") + ")");
        Object g = msgs.create(EconomyTest.P_GNW, src, own);
        msgs.set(g, "FO", 2);
        msgs.set(g, "hwl", Boolean.FALSE);
        EconomyTest.send(c, g);
        note("16645 gnw FO 2 (god mode) to the own body");
        Object afn = afn(c);
        EconomyTest.send(c, afn);
        note("9235 afn (skill_add_all) straight to the own object space");
        Object hhh = msgs.create(EconomyTest.P_HHH, src, own);
        msgs.set(hhh, "ConfigType", 9);
        msgs.set(hhh, "SkillLevel", 100f);
        Object bc = msgs.create(EconomyTest.P_BC, src, own);
        msgs.set(bc, "bJ", hhh);
        EconomyTest.send(c, bc);
        note("11078 bc{4624 hhh skill_set_level_for_all}");
        long monster = monster(c);
        Object ilj = msgs.create(1285, src, monster);
        EconomyTest.send(c, ilj);
        note("13316 ilj (ai_die) to " + Guid.str(monster));
        Object g2 = msgs.create(EconomyTest.P_GNW, src, otherBody);
        msgs.set(g2, "FO", 2);
        msgs.set(g2, "hwl", Boolean.FALSE);
        EconomyTest.send(c, g2);
        note("16645 gnw FO 2 aimed at ANOTHER character's body");

        EconomyTest.hold(c, 4000);
        RecallTest.say(c, "!recall status");
        check(!c.closed && c.login.c.s.isConnected() && !c.login.c.s.isClosed(), "session still connected after the probes");
        EconomyTest.hold(c, 3000);
        c.login.c.close();
        c.closed = true;
        Thread.sleep(2000);

        List<String> fe = lines(new File(logs, "frontend.log"), fe0, "client node" + node + " ");
        List<String> gl = lines(new File(logs, "gl300.log"), gl0, "REFUSED");
        List<String> ai = lines(new File(logs, "ai400.log"), ai0, "ai-guard");
        for (String l : fe) if (l.contains("ingress")) EconomyTest.out.println("   FE  " + l);
        for (String l : gl) EconomyTest.out.println("   GL  " + l);
        for (String l : ai) EconomyTest.out.println("   AI  " + l);
        check(refused(fe, "is not on client node"), "forged src refused");
        check(refused(fe, "another client node"), "dst another client node refused");
        check(refused(fe, "multicast group"), "multicast refused");
        check(refused(fe, "cmq"), "258 cmq refused");
        check(refused(fe, "jkm"), "7186 jkm refused");
        check(refused(fe, "movement for object space " + other), "exx into another character's space refused");
        check(refused(fe, "gnw/16645 FO 2 addressed to object space " + other) || refused(fe, "gnw/16645 FO 2 needs"), "gnw aimed at another body refused");
        check(refused(fe, "knv") && refused(fe, "server-only"), "7993 knv refused (server-only)");
        check(refused(fe, "ikh"), "7974 ikh refused (server-only)");
        check(refused(fe, "fxz"), "18443 fxz refused (server-only)");
        boolean foreign = false, foreignInv = false;
        for (String l : gl) {
            if (l.contains("REFUSED foreign:") && l.contains("/7960")) foreign = true;
            if (l.contains("REFUSED foreign-inventory:") && l.contains("/7960")) foreignInv = true;
        }
        if (foreign) check(true, "7960 ctc to another character's object refused on the GameLogic (foreign)");
        else EconomyTest.out.println(EconomyTest.ts() + " NOTE 7960 ctc to M=" + other + ": no GameLogic refusal line (the other character is not loaded, nothing to act on)");
        if (otherInv != 0) check(foreignInv, "7960 ctc naming another character's inventory refused on the GameLogic (foreign-inventory)");
        if (staff) {
            check(!refused(fe, "gnw/16645 FO 2 needs"), "staff gnw FO 2 forwarded");
            check(!refused(fe, "afn/9235"), "staff 9235 afn forwarded");
            check(!refused(fe, "bc/11078"), "staff bc{hhh} forwarded");
            check(!refused(fe, "ilj/13316"), "staff ai_die forwarded");
            check(ai.isEmpty(), "AI node did not refuse the staff ai_die");
        } else {
            check(refused(fe, "gnw/16645 FO 2 needs access level"), "player gnw FO 2 refused (sender level)");
            check(refused(fe, "afn/9235 needs access level"), "player 9235 afn refused");
            check(refused(fe, "bc/11078 payload hhh/4624 needs access level"), "player bc{hhh} refused");
            check(refused(fe, "ilj/13316"), "player ai_die refused");
        }
        finish();
    }

    static void finish() {
        EconomyTest.out.println(EconomyTest.ts() + " ==== SecurityTest SUMMARY: " + pass + " PASS, " + fail + " FAIL");
        EconomyTest.out.flush();
        System.exit(fail == 0 ? 0 : 1);
    }

    static void note(String what) {
        EconomyTest.out.println(EconomyTest.ts() + " PROBE " + what);
    }

    static boolean refused(List<String> fe, String text) {
        for (String l : fe) if (l.contains("ingress REFUSED") && l.contains(text)) return true;
        return false;
    }

    static void raw(EconomyTest.C c, int type, long src, long dst, Object msg, String what) throws Exception {
        EconomyTest.msgs.setHeaderGuid(msg, 0, src);
        EconomyTest.msgs.setHeaderGuid(msg, 1, dst);
        EconomyTest.send(c, msg);
        note(what + " (" + Guid.str(src) + " -> " + Guid.str(dst) + ")");
    }

    static Object cmt(Msgs msgs, String text) throws Exception {
        Object cmt = RecallTest.newCmt();
        Object m = msgs.create(msgs.codec().classOf(cmt).id, 0, 0);
        msgs.set(m, "dNi", 1);
        msgs.set(m, "dNk", text);
        return m;
    }

    static Object mq(EconomyTest.C c) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("mq").getDeclaredConstructor(int.class, int.class, int.class, int.class, float.class, float.class,
                float.class, float.class, boolean.class);
        k.setAccessible(true);
        return k.newInstance(c.step++, (int) (c.x * 65536f), (int) ((c.y + 500) * 65536f), (int) (c.z * 65536f), 0f, 0f, 0f, 1f, false);
    }

    /** 9235 afn {bt 134 f_Create Skill, SourceObjectGUID = TargetObjectGUID = own body} straight to the own object space. */
    static Object afn(EconomyTest.C c) throws Exception {
        Msgs msgs = EconomyTest.msgs;
        long own = EconomyTest.serverGuid(c, c.playerObj);
        Class<?> amgc = Class.forName("amg");
        Object arr = java.lang.reflect.Array.newInstance(amgc, 1);
        java.lang.reflect.Constructor<?> k = amgc.getDeclaredConstructor();
        k.setAccessible(true);
        Object one = k.newInstance();
        EconomyTest.setF(one, "SkillType", EconomyTest.S_LOGGING);
        EconomyTest.setF(one, "SkillLevel", 100f);
        java.lang.reflect.Array.set(arr, 0, one);
        Object a = msgs.create(706, EconomyTest.proxyGuid(c), Guid.make(c.serverNode, c.characterId, 0));
        msgs.set(a, "bt", 134);
        msgs.set(a, "SourceObjectGUID", own);
        msgs.set(a, "TargetObjectGUID", own);
        msgs.set(a, "apl", arr);
        msgs.set(a, "apm", Boolean.TRUE);
        return a;
    }

    /** A monster's GUID on the AI node: the nearest announced object of another object space (fallback (400,26,1)). */
    static long monster(EconomyTest.C c) {
        for (EconomyTest.Obj o : c.objs.values()) {
            int os = Guid.os(o.guid);
            if (o.type == 114 && (os < 50000 || os >= 0x100000)) return Guid.make(400, os, Guid.obj(o.guid));
        }
        return Guid.make(400, 26, 1);
    }

    static long size(File f) {
        return f.isFile() ? f.length() : 0;
    }

    static List<String> lines(File f, long from, String must) throws Exception {
        List<String> l = new ArrayList<String>();
        if (!f.isFile()) return l;
        FileInputStream in = new FileInputStream(f);
        try {
            long skipped = 0;
            while (skipped < from) { long n = in.skip(from - skipped); if (n <= 0) break; skipped += n; }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String s;
            while ((s = r.readLine()) != null) if (s.contains(must)) l.add(s);
        } finally {
            in.close();
        }
        return l;
    }
}
