package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [chat commands 2026-10-23, notes/chat_commands.md] Transport-level client for the "!" chat commands on a private stack
 * (Source/server_host/tools/chatcmdtest_stack.sh, Frontend 22300). Built on EconomyTest / HoldingsTest (same package), like RecallTest.
 * Steps (comma separated; a ';' inside a step is sent as ','):
 *   say:TEXT         a chat line in the area channel (2316 cmt to the chat server (101,8,6)), e.g. say:!attributes 100 (waits 2.5 s for the answers)
 *   chan:NAME:TEXT   a chat line in another channel (NAME = SFChatConstants$ChatMessageTarget constant without the CHATTARGET_ prefix: GLOBAL,
 *                    TRADE, RACE, CLAN, PARTY, GM_HELP, GM_REPORT, ...), tell:NAME:TEXT a private message (CHATTARGET_USER, recipient NAME)
 *   wait:s           stream the position for s seconds (collects chat answers)
 *   expect:TEXT      PASS when a chat notification line containing TEXT (case-insensitive) arrived since the last say
 *   expectno:TEXT    PASS when NO such line arrived since the last say
 *   grab:REGEX       remembers group 1 of the first notification line matching REGEX since the previous expect (use $1 in later steps)
 *   gnw:FO;flag;text a raw GameMaster command message (16645 gnw, FO code, hwl flag 0/1, cV text) to the player object - what the game's chat
 *                    proxy hba sends for /gm_godmode, /gm_teleport_*, ...; the server's access gate decides (see the GL log lines [accessgate])
 *   lgn:CODE         a raw action command message (16641 lgn.mL = CODE; 10 = revive)
 *   quit | relog     close the connection / close, wait 70 s for the logout save, log in again as the same character
 *   echo:TEXT        print a note
 * java -cp ... dfhost.frontend.ChatCmdTest --port 22300 [--account A] [--character M] [--password-file F] --steps "..."
 */
public final class ChatCmdTest {
    static int fails = 0, mark = 0;
    static final java.util.List<String> lines = new java.util.ArrayList<String>();
    static String grabbed = "";

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    public static void main(String[] args) throws Exception {
        String account = "chat" + (System.currentTimeMillis() % 100000), steps = "say:!help";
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
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!HoldingsTest.enter(c)) { log("FAIL login"); System.exit(2); }
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        EconomyTest.LOGGED.add(4);   // 4 jaz: a chat line delivered to this client (other players' text)
        log("logged in as account " + account + " character M=" + c.characterId);
        for (String st : EconomyTest.splitSteps(steps)) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            arg = arg.replace(';', ',').replace("$1", grabbed);
            if (name.equals("say")) say(c, arg);
            else if (name.equals("second")) {
                EconomyTest.C n = new EconomyTest.C();
                n.account = c.account;
                n.lobbyM = Integer.parseInt(arg.trim());
                if (!HoldingsTest.enter(n)) { log("FAIL second login"); fails++; }
                else { other = n; log("second client: character M=" + n.characterId); hold(c, 3000); }
            }
            else if (name.equals("chan")) { int k = arg.indexOf(':'); chan(c, arg.substring(0, k), null, arg.substring(k + 1)); }
            else if (name.equals("tell")) { int k = arg.indexOf(':'); chan(c, "USER", arg.substring(0, k), arg.substring(k + 1)); }
            else if (name.equals("gnw")) gnw(c, arg);
            else if (name.equals("lgn")) lgn(c, arg);
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("expect")) expect(arg, true);
            else if (name.equals("expectno")) expect(arg, false);
            else if (name.equals("grab")) grab(arg);
            else if (name.equals("echo")) log("NOTE " + arg);
            else if (name.equals("quit")) { c.login.c.close(); c.closed = true; }
            else if (name.equals("relog")) {
                if (!c.closed) { c.login.c.close(); c.closed = true; }
                log("waiting 70 s for the logout save, then logging in again as M=" + c.characterId);
                Thread.sleep(70000);
                EconomyTest.C n = new EconomyTest.C(); n.account = c.account; n.lobbyM = c.characterId;
                c = n;
                if (!HoldingsTest.enter(c)) { log("FAIL relog"); System.exit(2); }
            } else { log("FAIL unknown step " + st); fails++; }
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    /** the second client of the "second" step (another character of the same account), or null */
    static EconomyTest.C other;
    static final java.util.Map<Object, Integer> seenOf = new java.util.IdentityHashMap<Object, Integer>();

    /** Holds while streaming the position; collects the chat notification lines and follows a server-side teleport/re-entry. */
    static void hold(EconomyTest.C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(c); if (other != null) EconomyTest.sendExx(other); }
            EconomyTest.drain(c, 10);
            if (other != null) EconomyTest.drain(other, 10);
            scan(c, "");
            if (other != null) scan(other, "B| ");
        }
    }

    static void scan(EconomyTest.C c, String tag) throws Exception {
        Integer sv = seenOf.get(c);
        int seen = sv == null ? c.answers.size() : sv.intValue();
        if (sv == null) seen = 0;
        for (; seen < c.answers.size(); seen++) {
            Object a = c.answers.get(seen);
            String cls = a.getClass().getName();
            if (cls.equals("ibs")) {
                spenefett.util.SFVector3 p = (spenefett.util.SFVector3) EconomyTest.msgs.get(a, "aCl");
                c.x = p.x; c.y = p.y; c.z = p.z;
                c.session = EconomyTest.msgs.headerGuid(a, 0);
                EconomyTest.send(c, EconomyTest.msgs.create(414, c.systemOs, c.session));
                log(tag + String.format("RE-ENTRY: 11035 ibs aCl [%.1f, %.1f, %.1f] -> 11036 sent", p.x, p.y, p.z));
                continue;
            }
            if (cls.equals("dfu")) {
                EconomyTest.send(c, EconomyTest.msgs.create(416, c.systemOs, EconomyTest.msgs.headerGuid(a, 0)));
                log(tag + "RE-ENTRY: 11027 dfu -> 11028 sent");
                continue;
            }
            if (cls.equals("jaz")) {
                // a chat line delivered to this client: [target sender] text
                Object tg = EconomyTest.msgs.get(a, "dNi"), tx = EconomyTest.msgs.get(a, "dNk"), fr = EconomyTest.msgs.get(a, "gcy");
                String l = tag + "[chat " + targetName(tg) + " from " + fr + "] " + tx;
                lines.add(l);
                log("CHAT " + l);
                continue;
            }
            if (!cls.equals("heu")) { if (Boolean.getBoolean("chat.dumpOthers")) log("  other " + cls); continue; }
            String d = EconomyTest.msgs.describe(a);
            // aKO=[lns@..: 'text', ...]: every single-quoted text of the notification
            int i = 0;
            boolean any = false;
            while ((i = d.indexOf("lns@", i)) >= 0) {
                int s = d.indexOf(": " + Q, i);
                int j = d.indexOf(Q + "]", s + 3);   // the text ends at the quote before the closing bracket (it may hold apostrophes)
                if (s < 0 || j < 0) break;
                String l = d.substring(s + 3, j);
                i = j;
                lines.add(tag + l);
                log("CHAT " + tag + l);
                any = true;
                i = j + 1;
            }
            if (!any) {
                // a notification with no text: its type name (aKM=NOTIFICATION_...)
                int k = d.lastIndexOf("aKM=");
                if (k >= 0) { String l = tag + "<" + d.substring(k + 4).trim() + ">"; lines.add(l); log("CHAT " + l); }
            }
        }
        seenOf.put(c, Integer.valueOf(seen));
    }

    static final String Q = "" + (char) 39;

    static Object[] targets() throws Exception {
        return Class.forName("spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatMessageTarget").getEnumConstants();
    }

    static String targetName(Object ord) {
        try {
            int i = ((Number) ord).intValue();
            Object[] t = targets();
            return i >= 0 && i < t.length ? t[i].toString().replace("CHATTARGET_", "") : "#" + i;
        } catch (Throwable e) {
            return "?" + ord;
        }
    }

    /** a line in another channel (or a private message when user != null: CHATTARGET_USER, dNj = the recipient) */
    static void chan(EconomyTest.C c, String name, String user, String text) throws Exception {
        int ord = -1;
        Object[] t = targets();
        for (int i = 0; i < t.length; i++) if (t[i].toString().equals("CHATTARGET_" + name)) ord = i;
        if (ord < 0) { log("FAIL unknown channel " + name); fails++; return; }
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", ord);
        if (user != null) EconomyTest.msgs.set(cmt, "dNj", user);
        EconomyTest.msgs.set(cmt, "dNk", text);
        mark = lines.size();
        EconomyTest.send(c, cmt);
        log("CHAN " + name + (user != null ? " to " + user : "") + " " + Q + text + Q + " -> 2316 cmt (target ordinal " + ord + ")");
        hold(c, 2500);
    }

    static void expect(String text, boolean want) {
        boolean ok = false;
        for (int i = mark; i < lines.size(); i++) if (lines.get(i).toLowerCase().contains(text.toLowerCase())) ok = true;
        boolean pass = ok == want;
        log((pass ? "PASS" : "FAIL") + (want ? " expected" : " expected NO") + " a chat line with " + Q + text + Q);
        if (!pass) fails++;
    }

    static void grab(String regex) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(regex);
        for (int i = mark; i < lines.size(); i++) {
            java.util.regex.Matcher m = p.matcher(lines.get(i));
            if (m.find()) { grabbed = m.group(1); log("GRABBED " + Q + grabbed + Q); return; }
        }
        log("FAIL grab: no line matches " + regex);
        fails++;
    }

    static void say(EconomyTest.C c, String text) throws Exception {
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", 1);   // CHATTARGET_AREA
        EconomyTest.msgs.set(cmt, "dNk", text);
        mark = lines.size();   // expect / expectno / grab look at the lines since the last say
        EconomyTest.send(c, cmt);
        log("SAY " + Q + text + Q + " -> 2316 cmt to the chat server (101,8,6)");
        hold(c, 2500);
    }

    static Object newOf(String cls) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName(cls).getDeclaredConstructor();
        k.setAccessible(true);
        return k.newInstance();
    }

    static void gnw(EconomyTest.C c, String arg) throws Exception {
        String[] w = arg.split(",", 3);
        Object m = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(newOf("gnw")).id, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(m, "FO", Integer.parseInt(w[0].trim()));
        EconomyTest.msgs.set(m, "hwl", w.length > 1 && w[1].trim().equals("1"));
        if (w.length > 2) EconomyTest.msgs.set(m, "cV", w[2]);
        EconomyTest.send(c, m);
        mark = lines.size();
        log("GNW FO " + w[0] + " flag " + (w.length > 1 ? w[1] : "0") + " text '" + (w.length > 2 ? w[2] : "") + "' -> 16645 gnw to the player object");
        hold(c, 2500);
    }

    static void lgn(EconomyTest.C c, String arg) throws Exception {
        Object m = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(newOf("lgn")).id, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(m, "mL", Integer.parseInt(arg.trim()));
        EconomyTest.send(c, m);
        mark = lines.size();
        log("LGN code " + arg + " -> 16641 lgn to the player object");
        hold(c, 2500);
    }

    static Object newCmt() throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        return k.newInstance();
    }
}
