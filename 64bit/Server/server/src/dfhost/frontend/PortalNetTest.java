package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [portal network 2026-11-01, Research/Notes/PORTAL_NETWORK_DESIGN.md] TEST ONLY. Transport-level simulated client for the Portal
 * Network (DfPortalNet) on a private stack. Built on PortalTest (teleport handling) and EconomyTest (login, objects).
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.PortalNetTest --port 46000 --account df64dev2 [--character M] --password-file FILE --steps "..."
 * </pre>
 * Steps (comma separated):
 *   tp:x,y,z       GM quick teleport          tpc:ID   "!portalgm tp ID" (system teleport to that chamber, waits for it)
 *   gm:TEXT        say "!portalgm TEXT"       say:TEXT any chat line
 *   use            F on the nearest "Portal Chamber of ..." vendor (s_Use Object) - the server answers with the list
 *   list:N         PASS when the last list ("[pnet] open" ... "end") had N destinations
 *   go:ID          say "!pnet go ID"          cancel   say "!pnet cancel"
 *   expect:TEXT    PASS when a [pnet] line containing TEXT arrived since the previous expect
 *   arrive:ID      PASS when the last teleport landed within 12 m of chamber ID (positions = DfPortalNet.DEFAULTS)
 *   noteleport     PASS when no teleport arrived since the last go
 *   step:dx        move dx m east          wait:s     hold   pos
 *   attacker:ACCOUNT[:M]  log in ACCOUNT (any level; character M), draw its sword; this GM character teleports 1.5 m north of it (in its swing);  hit  it swings
 */
public final class PortalNetTest {
    static int fails = 0, teleports = 0;
    static float[] lastTeleport;
    static final java.util.List<String> lines = new java.util.ArrayList<String>();
    static int mark = 0, processed = 0, listN = -1, building = 0;
    static EconomyTest.C attacker;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    static void verdict(String what, boolean ok) {
        log((ok ? "PASS " : "FAIL ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) throws Exception {
        String account = "df64dev2", steps = "use";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        DeathMountTest.table = EconomyTest.table;
        DeathMountTest.msgs = EconomyTest.msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        EconomyTest.LOGGED.add(DeathMountTest.P_EAC);
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(DeathMountTest.P_DFU);
        if (!HoldingsTest.enter(c)) { log("FAIL login"); System.exit(2); }
        processed = c.answers.size();
        log("logged in " + account + " M=" + c.characterId + String.format(" at [%.1f, %.1f, %.1f]", c.x, c.y, c.z));
        for (String st : EconomyTest.splitSteps(steps)) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            try {
                if (name.equals("tp")) { EconomyTest.teleport(c, EconomyTest.vec(arg)); hold(c, 5000); }
                else if (name.equals("tpc")) { lastTeleport = null; say(c, "!portalgm tp " + arg); waitTeleport(c, 15000); hold(c, 5000); }
                else if (name.equals("gm")) say(c, "!portalgm " + arg.replace(';', ','));
                else if (name.equals("say")) say(c, arg.replace(';', ','));
                else if (name.equals("use")) use(c);
                else if (name.equals("list")) verdict("destination list of " + listN + " (want " + arg + ")", listN == Integer.parseInt(arg));
                else if (name.equals("go")) { lastTeleport = null; teleports = 0; say(c, "!pnet go " + arg); }
                else if (name.equals("cancel")) say(c, "!pnet cancel");
                else if (name.equals("expect")) expect(arg);
                else if (name.equals("arrive")) arrive(arg);
                else if (name.equals("noteleport")) verdict("no teleport (got " + teleports + ")", teleports == 0);
                else if (name.equals("step")) { c.x += Float.parseFloat(arg); hold(c, 1500); }
                else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
                else if (name.equals("waittp")) { waitTeleport(c, (long) (Float.parseFloat(arg) * 1000)); hold(c, 4000); }
                else if (name.equals("pos")) log(String.format("client position [%.1f, %.1f, %.1f]", c.x, c.y, c.z));
                else if (name.equals("attacker")) attacker(c, arg);
                else if (name.equals("hit")) hit(c);
                else log("unknown step " + st);
            } catch (Exception e) {
                log("step " + st + " threw " + e);
                e.printStackTrace(EconomyTest.out);
                fails++;
            }
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        if (attacker != null && !attacker.closed) attacker.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    static void say(EconomyTest.C c, String text) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(k.newInstance()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", 1);
        EconomyTest.msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        log("SAY '" + text + "'");
        hold(c, 2500);
    }

    /** PortalTest.hold: position stream, teleports answered (11036 / 11028), [pnet] / [portal] lines collected */
    static void hold(EconomyTest.C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(c); if (attacker != null) EconomyTest.sendExx(attacker); }
            EconomyTest.drain(c, 10);
            if (attacker != null) EconomyTest.drain(attacker, 1);
            for (; processed < c.answers.size(); processed++) {
                Object a = c.answers.get(processed);
                String cn = a.getClass().getName();
                if (cn.equals("ibs")) {
                    spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                    c.x = p.x; c.y = p.y; c.z = p.z;
                    c.session = EconomyTest.msgs.headerGuid(a, 0);
                    EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                    lastTeleport = new float[] { p.x, p.y, p.z };
                    teleports++;
                    log(String.format("TELEPORTED: 11035 ibs [%.1f, %.1f, %.1f] -> 11036 sent", p.x, p.y, p.z));
                    continue;
                }
                if (cn.equals("dfu")) {
                    EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                    continue;
                }
                String d = EconomyTest.msgs.describe(a);
                int pi = d.indexOf("'[pnet] ");
                if (pi >= 0) {
                    String l = d.substring(pi + 8, d.indexOf('\'', pi + 1));
                    lines.add(l);
                    if (l.startsWith("open ")) building = 0;
                    else if (l.startsWith("dest ")) building++;
                    else if (l.equals("end")) listN = building;
                    if (!l.startsWith("dest ")) log("PNET " + l);
                    continue;
                }
                pi = d.indexOf("'[portal] ");
                if (pi >= 0) { log("BAR " + d.substring(pi + 10, d.indexOf('\'', pi + 1))); continue; }
                if (d.indexOf("NOTIFICATION") >= 0 || d.indexOf("aKO=[lns@") >= 0) log("CHAT " + d.substring(0, Math.min(d.length(), 260)));
            }
        }
    }

    static void waitTeleport(EconomyTest.C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (lastTeleport == null && System.currentTimeMillis() < end) hold(c, 250);
    }

    static void use(EconomyTest.C c) throws Exception {
        EconomyTest.Obj best = null;
        float bd = 1e9f;
        for (EconomyTest.Obj o : c.objs.values()) {
            if (o.type != 96 || !String.valueOf(o.attrs.get("del#1328")).contains("Portal Chamber of ")) continue;
            EconomyTest.Obj m = EconomyTest.meshOf(c, o);
            float[] p = PortalTest.meshPos(m);
            float d = p == null ? 1e8f : PortalTest.dist(p, new float[] { c.x, c.y, c.z });
            if (best == null || d < bd) { best = o; bd = d; }
        }
        if (best == null) { verdict("a Portal Chamber in view", false); return; }
        EconomyTest.Obj mesh = EconomyTest.meshOf(c, best);
        String body = EconomyTest.rn(best.res).replaceAll("\\(\\d+\\)$", "");
        log(String.format("USE %s %s body %s, %.1f m", best.label(), best.attrs.get("del#1328"), body, bd));
        listN = -1;
        EconomyTest.useObject(c, best.guid, mesh == null ? best.guid : mesh.guid, mesh == null ? best.res : mesh.res, new float[] { c.x, c.y + 1f, c.z });
        hold(c, 300);
        PortalTest.stopUse(c);   // F released: the real client ends its s_Use Object (4618 aow) - a use left running blocks the later teleport
        hold(c, 3700);
    }

    static void expect(String text) {
        boolean ok = false;
        for (int i = mark; i < lines.size(); i++) if (lines.get(i).contains(text)) ok = true;
        mark = lines.size();
        verdict("a [pnet] line with '" + text + "'", ok);
    }

    static void arrive(String id) throws Exception {
        java.lang.reflect.Field df = Class.forName("DfPortalNet").getDeclaredField("DEFAULTS");
        df.setAccessible(true);
        String[] d = (String[]) df.get(null);
        float[] at = null;
        for (String s : d) if (s.startsWith(id + "|")) { String[] f = s.split("\\|"); at = new float[] { Float.parseFloat(f[6]), Float.parseFloat(f[7]), Float.parseFloat(f[8]) }; }
        if (at == null || lastTeleport == null) { verdict("arrival at " + id + " (teleport " + (lastTeleport != null) + ")", false); return; }
        float dh = (float) Math.hypot(at[0] - lastTeleport[0], at[2] - lastTeleport[2]);
        verdict(String.format("arrival %s, %.1f m from the chamber centre %s (height %+.1f)", PortalTest.v(lastTeleport), dh, PortalTest.v(at), lastTeleport[1] - at[1]),
                dh <= 12f && Math.abs(lastTeleport[1] - at[1]) < 4f);
    }

    static void attacker(EconomyTest.C c, String account) throws Exception {
        EconomyTest.C a = new EconomyTest.C();
        a.account = account.indexOf(':') > 0 ? account.substring(0, account.indexOf(':')) : account;   // ACCOUNT[:M]
        if (account.indexOf(':') > 0) a.lobbyM = Integer.parseInt(account.substring(account.indexOf(':') + 1));
        if (!HoldingsTest.enter(a)) { verdict("attacker login " + account, false); return; }
        RecallTest.wield(a);
        a.yaw = 0f;
        attacker = a;
        // the attacker may not be staff: this (GM) character goes to it, 1.5 m north (+Z) of it, where its swing lands
        EconomyTest.teleport(c, new float[] { a.x, a.y + 0.3f, a.z + 1.5f });
        hold(c, 3000);
        log(String.format("attacker %s at [%.1f, %.1f, %.1f] facing the victim", a.account, a.x, a.y, a.z));
    }

    static void hit(EconomyTest.C c) throws Exception {
        if (attacker == null) { verdict("an attacker", false); return; }
        EconomyTest.C a = attacker;
        a.x = c.x; a.y = c.y; a.z = c.z - 1.5f;
        Integer skill = EconomyTest.skillIds.get("s_Swords");
        long src = EconomyTest.src(a, skill);
        int hq = ++a.hq;
        Object cgs = EconomyTest.msgs.create(PortalTest.P_CGS, src, EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", hq);
        EconomyTest.msgs.set(cgs, "SkillType", skill);
        EconomyTest.send(a, cgs);
        hold(c, 500);
        Object es = EconomyTest.msgs.create(474, src, EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(es, "hQ", hq);
        EconomyTest.msgs.set(es, "hR", 5);
        EconomyTest.msgs.set(es, "SkillType", skill);
        EconomyTest.msgs.set(es, "hS", Boolean.TRUE);
        EconomyTest.msgs.set(es, "Position", new spenefett.util.SFVector3(a.x, a.y + 1.0f, a.z));
        EconomyTest.msgs.set(es, "Rotation", EconomyTest.rot(a.yaw));
        EconomyTest.msgs.set(es, "hT", Double.valueOf(0.5));
        EconomyTest.send(a, es);
        log("HIT: the attacker swings s_Swords at this character");
        hold(c, 2500);
    }
}
