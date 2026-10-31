package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * [party 2026-10-23, notes/party_impl.md] Transport-level multi-client test of the party system on a private stack
 * (Source/server_host/tools/partytest_stack.sh, Frontend 22500). Several clients (A, B, C, ...) in one process, pumped
 * round-robin. Each client sends exactly what the real client's party chat proxy (lod = SFChatProxyForParty) and the
 * confirmation dialog would send. Steps (comma separated, X = client letter):
 *   X:login[=M]          log in a new character (or character M) for X
 *   X:create             /partycreate   -> 17921 gin to X's PSO
 *   X:invite:Y           /invite First Last of Y -> 17949 ixl to X's PSO
 *   X:accept|decline|ignore   answers the last party invitation dialog (18179 giv) X got -> 18180 hzt
 *   X:leave              /partyleave    -> 17938 fga to X's PSO
 *   X:kick:Y | X:leader:Y   our chat commands (!partykick / !partyleader), sent as an area chat line
 *   X:say:TEXT / X:psay:TEXT   area chat / party chat (2316 cmt, CHATTARGET_AREA / CHATTARGET_PARTY)
 *   X:chat:TARGET:TEXT   2316 cmt with dNi = TARGET (ordinal) - clan 4, user 3 (whisper: "First Last text")
 *   X:waypoint / X:waypointremove   17945 dov to the party (as the client's SFPartyClient forwards it)
 *   wait:s               pump all clients s seconds
 *   X:expect:REGEX / X:expectno:REGEX   PASS when a logged line of X since X's mark matches (case-insensitive)
 *   (in expect, @Y = Y's character id, e.g. A:expect:\[mapdots\].* p @B )
 *   X:mark               resets X's mark (expect looks at lines since the mark; every action step sets it too)
 *   X:quit / X:relog     close X / close, wait 70 s, log X in again as the same character
 *   echo:TEXT
 * java -cp ... dfhost.frontend.PartyTest --port 22500 --steps "..."
 */
public final class PartyTest {
    static int fails = 0;
    static final Map<String, P> players = new LinkedHashMap<String, P>();
    static final Random rnd = new Random();
    static final PrintStream REAL = System.out;

    /** One simulated player. */
    static final class P {
        final String id;
        EconomyTest.C c;
        String first, last, account;
        int lobbyM;
        final List<String> lines = new ArrayList<String>();
        int mark;
        Object lastInvite;      // last 18179 giv
        long partyGuid;         // last party GUID seen (17930 dgs UY / 17922 gwm UY)
        P(String id) { this.id = id; }
        long pso() { return Guid.make(c.serverNode, c.characterId, 50); }
        long proxy() { return Guid.make(c.node, 14, 120); }   // stands in for the client's ChatProxyForParty
        String name() { return first + " " + last; }
    }

    static void log(String s) { REAL.println(EconomyTest.ts() + " " + s); }

    // party proxy ids (catalog/proxy_table.csv): 17921..17951, 18179/18180, 20993/20996 and the chat lines
    static final int[] PARTY_IDS = { 727, 728, 729, 730, 731, 732, 733, 734, 735, 736, 737, 738, 739, 740, 741, 742, 743, 744,
            855, 856, 893, 1243, 1405, 1174, 1177, 804 /* qb party member update */, 704 /* jxs context menu */, 4 /* jaz chat line */, 356 /* heu notification */ };

    public static void main(String[] args) throws Exception {
        String steps = "";
        // before EconomyTest initialises: log the party object's Li on create / update (its VERBOSE_* flags are static final)
        if (System.getProperty("econ.li") == null) System.setProperty("econ.li", "true");
        if (System.getProperty("econ.upd") == null) System.setProperty("econ.upd", "true");
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        for (int id : PARTY_IDS) EconomyTest.LOGGED.add(id);
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        for (String st : EconomyTest.splitSteps(steps)) {
            REAL.println();
            log("===== step " + st);
            try { step(st); } catch (Exception e) { log("FAIL step " + st + " threw " + e); e.printStackTrace(REAL); fails++; }
        }
        REAL.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        for (P p : players.values()) if (p.c != null && !p.c.closed) p.c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    static P p(String id) {
        P p = players.get(id);
        if (p == null) { p = new P(id); players.put(id, p); }
        return p;
    }

    static void step(String st) throws Exception {
        String[] a = st.split(":", 3);
        if (a[0].equals("wait")) { pump((long) (Float.parseFloat(a[1]) * 1000)); return; }
        if (a[0].equals("echo")) { log("NOTE " + st.substring(5)); return; }
        P p = p(a[0]);
        String cmd = a.length > 1 ? a[1] : "";
        String arg = a.length > 2 ? a[2].replace(';', ',') : "";
        Msgs m = EconomyTest.msgs;
        if (cmd.startsWith("login")) {
            if (cmd.contains("=")) p.lobbyM = Integer.parseInt(cmd.substring(cmd.indexOf('=') + 1));
            login(p);
            return;
        }
        if (cmd.equals("expect") || cmd.equals("expectno")) {
            for (P q : players.values()) if (q.c != null) { arg = arg.replace("@" + q.id, String.valueOf(q.c.characterId)); arg = arg.replace("%" + q.id, q.name()); }   // @B = B's character id, %B = B's name
            expect(p, arg, cmd.equals("expect"));
            return;
        }
        if (cmd.equals("mark")) { p.mark = p.lines.size(); return; }
        p.mark = p.lines.size();
        if (cmd.equals("create")) {
            Object g = m.create(727, p.proxy(), p.pso());
            m.set(g, "jse", true);
            m.set(g, "gQ", p.pso());
            m.set(g, "dCC", p.pso());
            send(p, g, "17921 gin (/partycreate)");
        } else if (cmd.equals("invite")) {
            P t = p(arg);
            Object g = m.create(1405, p.proxy(), p.pso());
            m.set(g, "FirstName", t.first);
            m.set(g, "LastName", t.last);
            send(p, g, "17949 ixl (/invite " + t.name() + ")");
        } else if (cmd.equals("accept") || cmd.equals("decline") || cmd.equals("ignore")) {
            answer(p, cmd);
        } else if (cmd.equals("leave")) {
            send(p, m.create(742, p.proxy(), p.pso()), "17938 fga (/partyleave)");
        } else if (cmd.equals("kick") || cmd.equals("leader")) {
            chat(p, 2, "!party" + cmd + " " + p(arg).name());
        } else if (cmd.equals("say")) {
            chat(p, 2, arg);
        } else if (cmd.equals("psay")) {
            chat(p, 6, arg);
        } else if (cmd.equals("menu") || cmd.equals("ctxinvite")) {
            // right-click on another player: 4874 lxl (menu) / 4873 hhj INVITE_TO_PARTY to the own player object (aqr, SFPlayerSessionManagerServer)
            P t = p(arg);
            EconomyTest.Obj pl = null, mesh = null;
            for (EconomyTest.Obj o : p.c.objs.values()) {
                if (Guid.os(o.guid) != t.c.characterId) continue;
                if (o.type == 114) pl = o;
                if (o.type == 13) mesh = o;
            }
            if (pl == null || mesh == null) { log("FAIL " + p.id + " does not see " + t.id + "'s player/mesh object"); fails++; return; }
            boolean menu = cmd.equals("menu");
            Object x = m.create(menu ? 703 : 669, Guid.make(p.c.node, p.c.characterId, 1000004), EconomyTest.serverGuid(p.c, p.c.playerObj));
            m.set(x, "bp", EconomyTest.serverGuid(p.c, mesh.guid));
            m.set(x, "aau", EconomyTest.serverGuid(p.c, pl.guid));
            m.set(x, "ResourceType", pl.res);
            m.set(x, "bu", ++p.c.tag);
            if (!menu) {
                m.set(x, "hXS", 4);   // SFContextConstants.ContextCommandTypes.INVITE_TO_PARTY
                m.set(x, "Position", new spenefett.util.SFVector3(p.c.x, p.c.y, p.c.z));
            }
            send(p, x, menu ? "4874 lxl (context menu on " + t.id + ")" : "4873 hhj INVITE_TO_PARTY on " + t.id);
        } else if (cmd.equals("tell")) {
            int i = arg.indexOf(':');
            Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(ChatCmdTest.newCmt()).id, Guid.make(p.c.node, 21, 6), Guid.make(101, 8, 6));
            EconomyTest.msgs.set(cmt, "dNi", 3);   // CHATTARGET_USER (akg.b: dNj = target name)
            EconomyTest.msgs.set(cmt, "dNj", p(arg.substring(0, i)).name());
            EconomyTest.msgs.set(cmt, "dNk", arg.substring(i + 1));
            send(p, cmt, "2316 cmt tell " + p(arg.substring(0, i)).name() + " '" + arg.substring(i + 1) + "'");
        } else if (cmd.equals("chat")) {
            int i = arg.indexOf(':');
            String text = arg.substring(i + 1);
            for (P q : players.values()) if (q.first != null) text = text.replace("@" + q.id, q.name());
            chat(p, Integer.parseInt(arg.substring(0, i)), text);
        } else if (cmd.equals("waypoint") || cmd.equals("waypointremove")) {
            // the client's SFPartyClient (cfu) sends it to its party object's server copy: bvd.d(lf = server node, own GUID)
            for (EconomyTest.Obj o : p.c.objs.values()) if (o.type == 97) p.partyGuid = Guid.make(p.c.serverNode, Guid.os(o.guid), Guid.obj(o.guid));
            if (p.partyGuid == 0) { log("FAIL " + p.id + " knows no party GUID for the waypoint"); fails++; return; }
            Object d = m.create(893, Guid.make(p.c.node, 55, 2), p.partyGuid);
            boolean set = cmd.equals("waypoint");
            m.set(d, "eya", set);
            if (set) m.set(d, "dCt", new spenefett.util.SFVector3(p.c.x + 10, p.c.y, p.c.z + 10));
            send(p, d, "17945 dov (/" + cmd + ") to the party " + Guid.str(p.partyGuid));
        } else if (cmd.equals("quit")) {
            p.c.login.c.close(); p.c.closed = true; log(p.id + " closed its connection");
        } else if (cmd.equals("relog")) {
            if (!p.c.closed) { p.c.login.c.close(); p.c.closed = true; }
            log(p.id + " closed; waiting 70 s for the logout save");
            pump(70000);
            p.lobbyM = p.c.characterId;
            login(p);
            return;
        } else { log("FAIL unknown step " + st); fails++; return; }
        pump(2500);
    }

    static void login(P p) throws Exception {
        if (p.lobbyM == 0) {
            p.account = "pty" + p.id.toLowerCase() + (System.currentTimeMillis() % 100000);
            p.first = SelfTest.randomName(rnd);
            p.last = SelfTest.randomName(rnd);
            HoldingsTest.firstName = p.first;
            HoldingsTest.lastName = p.last;
        }
        EconomyTest.C c = new EconomyTest.C();
        c.account = p.account;
        c.lobbyM = p.lobbyM;
        p.c = c;
        PrintStream old = EconomyTest.out;
        EconomyTest.out = prefixed(p);
        boolean ok = HoldingsTest.enter(c);
        EconomyTest.out = old;
        if (!ok) { log("FAIL login " + p.id); fails++; return; }
        log(p.id + " = " + p.name() + " account " + p.account + " node " + c.node + " M=" + c.characterId + " PSO " + Guid.str(p.pso()));
    }

    /** A PrintStream that tags every line with the client letter and keeps it for expect. */
    static PrintStream prefixed(final P p) {
        return new PrintStream(new OutputStream() {
            final StringBuilder sb = new StringBuilder();
            public void write(int b) {
                if (b == '\n') { String l = sb.toString(); sb.setLength(0); if (l.trim().length() == 0) return; p.lines.add(l); REAL.println(p.id + " " + l); }
                else if (b != '\r') sb.append((char) b);
            }
        }, true);
    }

    static void send(P p, Object msg, String what) throws Exception {
        EconomyTest.send(p.c, msg);
        log(p.id + " >> " + what + " " + Guid.str(EconomyTest.msgs.headerGuid(msg, 0)) + " -> " + Guid.str(EconomyTest.msgs.headerGuid(msg, 1)));
    }

    static void chat(P p, int target, String text) throws Exception {
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(ChatCmdTest.newCmt()).id, Guid.make(p.c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", target);
        EconomyTest.msgs.set(cmt, "dNk", text);
        send(p, cmt, "2316 cmt target " + target + " '" + text + "'");
    }

    /** Answers the last invitation dialog like the client's confirmation server: 18180 hzt{dAn = dyz{eKV button, NS dialog}}. */
    static void answer(P p, String what) throws Exception {
        if (p.lastInvite == null) { log("FAIL " + p.id + " has no invitation dialog to " + what); fails++; return; }
        Msgs m = EconomyTest.msgs;
        Object dlg = m.get(p.lastInvite, "hpu");
        String[] buttons = (String[]) EconomyTest.getF(dlg, "bng");
        int idx = -1;
        for (int i = 0; buttons != null && i < buttons.length; i++) if (buttons[i] != null && buttons[i].toLowerCase().contains(what)) idx = i;
        if (idx < 0) { log("FAIL no '" + what + "' button in " + java.util.Arrays.toString(buttons)); fails++; return; }
        java.lang.reflect.Constructor<?> k = Class.forName("dyz").getDeclaredConstructor();
        k.setAccessible(true);
        Object dyz = k.newInstance();
        EconomyTest.setF(dyz, "eKV", idx);
        EconomyTest.setF(dyz, "NS", EconomyTest.getF(dlg, "abu"));
        Object h = m.create(749, m.headerGuid(p.lastInvite, 1), m.headerGuid(p.lastInvite, 0));
        m.set(h, "dAn", dyz);
        p.lastInvite = null;
        send(p, h, "18180 hzt button " + idx + " (" + buttons[idx] + ")");
    }

    /** Pumps every open client round-robin for ms, streaming positions; notes invitations and party GUIDs. */
    static void pump(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        Map<P, Integer> seen = new java.util.HashMap<P, Integer>();
        for (P p : players.values()) if (p.c != null) seen.put(p, p.c.answers.size());
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            boolean tick = now >= next;
            if (tick) next = now + 100;
            for (P p : players.values()) {
                if (p.c == null || p.c.closed) continue;
                if (tick) EconomyTest.sendExx(p.c);
                PrintStream old = EconomyTest.out;
                EconomyTest.out = prefixed(p);
                EconomyTest.drain(p.c, 5);
                EconomyTest.out = old;
                Integer s = seen.get(p);
                int i = s == null ? 0 : s;
                for (; i < p.c.answers.size(); i++) inspect(p, p.c.answers.get(i));
                seen.put(p, i);
            }
        }
    }

    static void inspect(P p, Object a) {
        String cls = a.getClass().getName();
        Msgs m = EconomyTest.msgs;
        try {
            if (cls.equals("giv")) p.lastInvite = a;
            if (cls.equals("dgs") || cls.equals("gwm")) {
                long g = m.getGuid(a, "UY");
                if (g != 0 && Guid.os(g) != 0) p.partyGuid = g;
            }
            if (cls.equals("ibs")) {   // server-side re-entry
                spenefett.util.SFVector3 v = (spenefett.util.SFVector3) m.get(a, "aCl");
                p.c.x = v.x; p.c.y = v.y; p.c.z = v.z;
                p.c.session = m.headerGuid(a, 0);
                EconomyTest.send(p.c, m.create(414, p.c.systemOs, p.c.session));
            }
            if (cls.equals("qb")) {   // party member state (cfu.a(qb)): tj 1/2 names, 5 position, 352 health
                Object li = m.get(a, "Li");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; li != null && i < java.lang.reflect.Array.getLength(li); i++) {
                    Object e = java.lang.reflect.Array.get(li, i);
                    if (e == null) continue;
                    Object tj = EconomyTest.getF(e, "tj");
                    String c2 = e.getClass().getName();
                    if (c2.equals("cho")) sb.append(" tj").append(tj).append("='").append(EconomyTest.getF(e, "Value")).append("'");
                    else if (c2.equals("adn")) sb.append(" tj").append(tj).append(" health=").append(EconomyTest.getF(e, "ake")).append("/").append(EconomyTest.getF(e, "akd"));
                    else if (c2.equals("ckd")) sb.append(" tj").append(tj).append(" pos");
                    else sb.append(" ").append(c2);
                }
                String l = "MEMBER Lh=" + m.getInt(a, "Lh") + sb;
                p.lines.add(l);
                REAL.println(p.id + " " + EconomyTest.ts() + "   " + l);
            }
            if (cls.equals("dfu")) EconomyTest.send(p.c, m.create(416, p.c.systemOs, m.headerGuid(a, 0)));
        } catch (Exception e) {
            log(p.id + " inspect " + cls + ": " + e);
        }
    }

    static void expect(P p, String regex, boolean want) {
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE);
        boolean ok = false;
        for (int i = p.mark; i < p.lines.size(); i++) if (pat.matcher(p.lines.get(i)).find()) ok = true;
        boolean pass = ok == want;
        log((pass ? "PASS " : "FAIL ") + p.id + (want ? " expected " : " expected NO ") + "/" + regex + "/");
        if (!pass) fails++;
    }
}
