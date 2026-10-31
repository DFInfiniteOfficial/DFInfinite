package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [recalls 2026-10-22, notes/recalls.md] Transport-level client for the player recalls on a private stack (the holdings
 * stack Source/server_host/tools/holdtest_stack.sh, Frontend 21900). Built on EconomyTest / HoldingsTest (same package).
 * Steps (comma separated): everything HoldingsTest's login gives plus
 *   say:TEXT           a chat line in the area channel (2316 cmt to the chat server (101,8,6)), e.g. say:!recall status
 *   code:NAME          4617 cgs with the recall request code to the PSO (bind | house | capital | status | cancel) - the UI path
 *   tp:x,y,z wait:s walk:x,y,z (the client position stream only) gm equip:list quit relog
 *   expect:TEXT        PASS when a "[recall] ..." line containing TEXT arrived since the previous expect
 * java -cp ... dfhost.frontend.RecallTest --port 21900 [--account A] [--character M] --steps "..."
 */
public final class RecallTest {
    static final int P_CMT = 0, P_CGS = 471;
    static int fails = 0, mark = 0;
    static final java.util.List<String> lines = new java.util.ArrayList<String>();

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    public static void main(String[] args) throws Exception {
        String account = "rec" + (System.currentTimeMillis() % 100000), steps = "say:!recall status";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!HoldingsTest.enter(c)) { log("FAIL login"); System.exit(2); }
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        for (String st : EconomyTest.splitSteps(steps)) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            if (name.equals("say")) say(c, arg);
            else if (name.equals("code")) code(c, arg);
            else if (name.equals("tp")) EconomyTest.teleport(c, EconomyTest.vec(arg));
            else if (name.equals("walk")) { float[] p = EconomyTest.vec(arg); c.x = p[0]; c.y = p[1]; c.z = p[2]; hold(c, 1500); }
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("gm")) { EconomyTest.equip(c, "r_Gold:100"); hold(c, 3000); }
            else if (name.equals("expect")) expect(arg);
            else if (name.equals("skill")) skill(c, arg);
            else if (name.equals("wield")) wield(c);
            else if (name.equals("pos")) log(String.format("client position [%.1f, %.1f, %.1f]", c.x, c.y, c.z));
            else if (name.equals("quit")) { c.login.c.close(); c.closed = true; }
            else if (name.equals("relog")) {
                if (!c.closed) { c.login.c.close(); c.closed = true; }
                log("waiting 70 s for the logout save, then logging in again as M=" + c.characterId);
                Thread.sleep(70000);
                EconomyTest.C n = new EconomyTest.C(); n.account = c.account; n.lobbyM = c.characterId;
                c = n;
                if (!HoldingsTest.enter(c)) { log("FAIL relog"); System.exit(2); }
            } else log("unknown step " + st);
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Holds while streaming the position, collects the "[recall] ..." chat lines and follows a server-side teleport. */
    static void hold(EconomyTest.C c, long ms) throws Exception {
        int seen = c.answers.size();
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(c); }
            EconomyTest.drain(c, 10);
            for (; seen < c.answers.size(); seen++) {
                Object a = c.answers.get(seen);
                if (a.getClass().getName().equals("ibs")) {
                    // a system teleport re-enters the world like a login: new position in aCl, ack with 11036 fxc
                    spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                    c.x = p.x; c.y = p.y; c.z = p.z;
                    c.session = EconomyTest.msgs.headerGuid(a, 0);
                    EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                    log(String.format("TELEPORTED: 11035 ibs aCl [%.1f, %.1f, %.1f] zone %s -> 11036 sent", p.x, p.y, p.z, EconomyTest.msgs.get(a, "hbt")));
                    continue;
                }
                if (a.getClass().getName().equals("dfu")) {
                    EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                    log("TELEPORTED: 11027 dfu -> 11028 sent");
                    continue;
                }
                String d = EconomyTest.msgs.describe(a);
                int i = d.indexOf("'[recall] ");
                if (i >= 0) { String l = d.substring(i + 1, d.indexOf('\'', i + 1)); lines.add(l); log("RECALL LINE " + l); }
                else if (d.indexOf("aKO=[lns@") >= 0 && d.indexOf("NOTIFICATION") < 0) { int j = d.indexOf(": '"); if (j > 0) log("CHAT " + d.substring(j + 2, Math.min(d.length(), j + 140))); }
            }
        }
    }

    static void expect(String text) {
        boolean ok = false;
        for (int i = mark; i < lines.size(); i++) if (lines.get(i).contains(text)) ok = true;
        mark = lines.size();
        log((ok ? "PASS" : "FAIL") + " expected a line with '" + text + "'");
        if (!ok) fails++;
    }

    static void say(EconomyTest.C c, String text) throws Exception {
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", 1);   // CHATTARGET_AREA
        EconomyTest.msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        log("SAY '" + text + "' -> 2316 cmt to the chat server (101,8,6)");
        hold(c, 2500);
    }

    static Object newCmt() throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        return k.newInstance();
    }

    /** 4617 cgs of a named skill from the client's skill object to the player object (what an attack / unsheathe looks like). */
    static void skill(EconomyTest.C c, String name) throws Exception {
        Integer id = EconomyTest.skillIds.get(name);
        if (id == null) { log("unknown skill " + name); fails++; return; }
        Object cgs = EconomyTest.msgs.create(P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.send(c, cgs);
        log("SKILL " + name + " -> 4617 cgs to the player object");
        hold(c, 2500);
    }

    /** Puts the backpack r_Leafblade into the paperdoll and unsheathes it (EconomyTest.harvest's way). */
    static void wield(EconomyTest.C c) throws Exception {
        EconomyTest.Obj blade = null;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == EconomyTest.res("r_Leafblade")) blade = o;
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        if (blade == null || inv == null) { log("wield: no r_Leafblade / inventory"); fails++; return; }
        long paperdoll = 0;
        for (java.util.Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { java.util.List<Long> g = EconomyTest.guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), blade, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
        hold(c, 2000);
        skill(c, "s_Unsheathe Object");
        hold(c, 2000);
    }

    static void code(EconomyTest.C c, String what) throws Exception {
        int code;
        if (what.equals("bind")) code = Class.forName("arc").getField("aQB").getInt(null);
        else if (what.equals("house")) code = Class.forName("arc").getField("aQE").getInt(null);
        else if (what.equals("capital")) code = -0x52430003;
        else if (what.equals("cancel")) code = -0x52430002;
        else code = -0x52430001;
        Object cgs = EconomyTest.msgs.create(P_CGS, EconomyTest.proxyGuid(c), Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.msgs.set(cgs, "SkillType", code);
        EconomyTest.send(c, cgs);
        log("CODE " + what + " -> 4617 cgs{SkillType " + code + "} to the PSO " + Guid.str(Guid.make(c.serverNode, c.characterId, 50)));
        hold(c, 2500);
    }
}
