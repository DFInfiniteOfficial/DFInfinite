package dfhost.frontend;

import java.io.PrintStream;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [tester token 2026-10-24, notes/tester_token.md] Transport-level simulated client for the Tester's Token (DfTesterToken + the patched
 * yr) on a private stack (Source/server_host/tools/tokentest_stack.sh, Frontend client port 22520, accounts at access level 16). Test only.
 * Re-uses the login / inventory model of {@link EconomyTest}, the death helpers of {@link DeathMountTest}, the drop / bank helpers of
 * {@link AutoAmmoTest} and the chat-line parsing of {@link ChatCmdTest}.
 *
 * Steps (comma separated; ';' inside an argument stands for ','):
 *   tokens[:N]     the Tester's Tokens the client sees on the character (backpack / paperdoll, not bank / corpse); with N: PASS / FAIL
 *   use            double-click the token: 4617 cgs s_Use Item {TargetObjectGUID = token} (as the client's use of a deed / figurine)
 *   spam:N         N uses of the same token in one burst (no wait between them)
 *   spamslow:N     N uses of the same token 250 ms apart (each one reaches the server's use code while the first is in progress)
 *   reuse          one use of the LAST token used (its GUID), after it is gone
 *   drop           drop / destroy: 7960 ctc without a target inventory (the game's drop-to-ground / delete) -> PASS when refused
 *   bankput        open the bank (r_Bank session) and move the token into it -> PASS when refused
 *   sell           sell the token to Eanna the Merchant (the step teleports next to her first) -> PASS when the token stays
 *   suicide / release / respawn / corpse   death; "corpse" opens the corpse and PASSes when NO token is in it
 *   equip:<list>   GM /equip of items (e.g. r_Wood Axe:1) so a corpse has something lootable
 *   say:TEXT, expect:TEXT, expectno:TEXT, grab:REGEX ($1 in later steps), wait:s, inv, tp:x;y;z, relog[:s], quit
 *   db:GOLD:TOKENS the saved character record (private dbgate): r_Gold in the BANK (kB) and tokens in the inventory (kA); -1 = do not check
 */
public final class TesterTokenTest {
    static PrintStream out = System.out;
    static String dbDir = dfhost.Home.path("Source/server_host/dbgate_tokentest");
    static int fails, TOKEN;
    static int lineMark = 0;

    static String ts() { return EconomyTest.ts(); }

    public static void main(String[] args) throws Exception {
        String account = "tok" + (System.currentTimeMillis() % 100000), steps = "tokens:1";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--db")) dbDir = args[++i];
        }
        EconomyTest.loadResourceTree();
        DeathMountTest.table = ProxyTable.loadDefault();
        DeathMountTest.msgs = new Msgs(new ProxyCodec(DeathMountTest.table));
        DeathMountTest.dbDir = dbDir;
        EconomyTest.table = DeathMountTest.table;
        EconomyTest.msgs = DeathMountTest.msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(DeathMountTest.P_IKW);
        EconomyTest.LOGGED.add(EconomyTest.P_HEU);
        EconomyTest.LOGGED.add(EconomyTest.P_HQM);
        TOKEN = EconomyTest.res("r_Testers Token");
        AutoAmmoTest.ARROWS = new int[] { TOKEN };   // AutoAmmoTest's item filters (drop / bank) then see the token
        C c = new C();
        c.account = account; c.lobbyM = character;
        if (!DeathMountTest.enter(c)) { out.println("LOGIN FAILED"); System.exit(2); }
        out.println(ts() + " logged in as account " + account + " character M=" + c.characterId + ", token resource " + TOKEN);
        for (String stp : EconomyTest.splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            arg = arg.replace(';', ',').replace("$1", ChatCmdTest.grabbed);
            try {
                c = step(c, name, arg);
            } catch (Exception e) {
                out.println(ts() + " step " + stp + " threw " + e);
                e.printStackTrace(out);
                fails++;
            }
        }
        out.println();
        out.println(ts() + " ===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(fails == 0 ? 0 : 1);
    }

    static C step(C c, String name, String arg) throws Exception {
        if (name.equals("tokens")) tokens(c, arg.length() == 0 ? -1 : Integer.parseInt(arg));
        else if (name.equals("use")) { use(c, 1); hold(c, 6000); }
        else if (name.equals("spam")) { use(c, Integer.parseInt(arg)); hold(c, 6000); }
        else if (name.equals("spamslow")) { useSlow(c, Integer.parseInt(arg)); hold(c, 6000); }
        else if (name.equals("reuse")) { reuse(c); hold(c, 6000); }
        else if (name.equals("drop")) { int n = own(c).size(); AutoAmmoTest.drop(c, TOKEN); hold(c, 1500); verdict("drop refused", own(c).size() == n && n > 0); }
        else if (name.equals("bankput")) { int n = own(c).size(); AutoAmmoTest.bankPut(c, TOKEN); hold(c, 1500); verdict("bank deposit refused", own(c).size() == n && n > 0 && c.bankItems.isEmpty()); }
        else if (name.equals("sell")) sell(c);
        else if (name.equals("suicide")) { DeathMountTest.action(c, 1); hold(c, 3000); }
        else if (name.equals("release")) DeathMountTest.release(c, -1);
        else if (name.equals("respawn")) DeathMountTest.waitRespawn(c, 60);
        else if (name.equals("corpse")) corpse(c);
        else if (name.equals("say")) { lineMark = c.answers.size(); DeathMountTest.say(c, arg); hold(c, 2500); }
        else if (name.equals("expect")) expect(c, arg, true);
        else if (name.equals("expectno")) expect(c, arg, false);
        else if (name.equals("grab")) grab(c, arg);
        else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
        else if (name.equals("inv")) EconomyTest.printInv(c);
        else if (name.equals("equip")) { EconomyTest.equip(c, arg); hold(c, 4000); }
        else if (name.equals("tp")) { DeathMountTest.teleport(c, EconomyTest.vec(arg)); hold(c, 3000); }
        else if (name.equals("quit")) { c.login.c.close(); c.closed = true; }
        else if (name.equals("relog")) c = DeathMountTest.relog(c, arg.length() == 0 ? 70 : Integer.parseInt(arg), false);
        else if (name.equals("db")) db(c, arg);
        else { out.println(ts() + " FAIL unknown step " + name); fails++; }
        return c;
    }

    static void hold(C c, long ms) throws Exception { DeathMountTest.hold(c, ms); }

    static void verdict(String what, boolean ok) {
        if (!ok) fails++;
        out.println(ts() + " " + (ok ? "PASS " : "FAIL ") + what);
    }

    /** Own tokens the client sees outside bank and corpse. */
    static List<Obj> own(C c) {
        java.util.Set<Long> inCorpse = new java.util.HashSet<Long>();
        for (Obj o : DeathMountTest.corpseItems(c)) inCorpse.add(o.guid);
        List<Obj> r = new ArrayList<Obj>();
        for (Obj o : c.objs.values())
            if (o.type == 30 && o.res == TOKEN && Guid.os(o.guid) == c.characterId && !c.bankItems.contains(o.guid) && !inCorpse.contains(o.guid)) r.add(o);
        return r;
    }

    static void tokens(C c, int want) {
        List<Obj> l = own(c);
        StringBuilder b = new StringBuilder();
        for (Obj o : l) b.append(' ').append(o.label());
        out.println(ts() + " TOKENS: " + l.size() + b);
        if (want >= 0) verdict("token count " + l.size() + " == " + want, l.size() == want);
    }

    static void use(C c, int times) throws Exception {
        List<Obj> l = own(c);
        if (l.isEmpty()) { out.println(ts() + " USE: no token - FAIL"); fails++; return; }
        Obj it = l.get(0);
        last = it;
        lineMark = c.answers.size();
        int id = EconomyTest.skillIds.get("s_Use Item");
        Msgs m = DeathMountTest.msgs;
        for (int i = 0; i < times; i++) {
            Object cgs = m.create(DeathMountTest.P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
            m.set(cgs, "ConfigType", 4 | 0x20);
            m.set(cgs, "hQ", ++c.hq);
            m.set(cgs, "SkillType", id);
            m.set(cgs, "TargetObjectGUID", it.guid);
            m.set(cgs, "TargetResourceType", it.res);
            m.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
            m.set(cgs, "Rotation", EconomyTest.rot(c.yaw));
            m.set(cgs, "hT", Double.valueOf(0.5));
            EconomyTest.send(c, cgs);
            if (times > 1 && i % 5 == 4) DeathMountTest.drain(c, 5);
        }
        out.println(ts() + " USE: " + times + " x 4617 cgs{s_Use Item, target " + it.label() + "}");
    }

    static Obj last;

    static void useSlow(C c, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            if (own(c).isEmpty()) { out.println(ts() + " SPAMSLOW: the token is gone after " + i + " use(s)"); return; }
            int mark = c.answers.size();
            use(c, 1);
            if (i == 0) mark0 = mark;
            hold(c, 250);
        }
        lineMark = mark0;
    }

    static int mark0;

    static void reuse(C c) throws Exception {
        if (last == null) { out.println(ts() + " REUSE: no token was used yet - FAIL"); fails++; return; }
        lineMark = c.answers.size();
        int id = EconomyTest.skillIds.get("s_Use Item");
        Msgs m = DeathMountTest.msgs;
        Object cgs = m.create(DeathMountTest.P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        m.set(cgs, "ConfigType", 4 | 0x20);
        m.set(cgs, "hQ", ++c.hq);
        m.set(cgs, "SkillType", id);
        m.set(cgs, "TargetObjectGUID", last.guid);
        m.set(cgs, "TargetResourceType", last.res);
        m.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
        m.set(cgs, "Rotation", EconomyTest.rot(c.yaw));
        m.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        out.println(ts() + " REUSE: 4617 cgs{s_Use Item, target " + last.label() + " (already used)}");
    }

    static void sell(C c) throws Exception {
        int n = own(c).size();
        DeathMountTest.teleport(c, new float[] { 3515f, 226.5f, -2697f });
        hold(c, 4000);
        EconomyTest.shop(c, "r_Hammer", "r_Testers Token");
        hold(c, 1500);
        verdict("token not sold (" + own(c).size() + " left of " + n + ")", own(c).size() == n && n > 0);
    }

    static void corpse(C c) throws Exception {
        DeathMountTest.openCorpse(c);
        int inCorpse = 0;
        for (Obj o : DeathMountTest.corpseItems(c)) if (o.res == TOKEN) inCorpse++;
        out.println(ts() + " CORPSE tokens: " + inCorpse + "; on the body: " + own(c).size());
        verdict("no token in the corpse", inCorpse == 0);
    }

    // ------------------------------------------------------------------ chat lines (heu notifications)

    static List<String> lines(C c, int from) {
        List<String> r = new ArrayList<String>();
        String Q = "" + (char) 39;
        for (int k = from; k < c.answers.size(); k++) {
            Object a = c.answers.get(k);
            if (!a.getClass().getName().equals("heu")) continue;
            String d = EconomyTest.msgs.describe(a);
            int i = 0;
            while ((i = d.indexOf("lns@", i)) >= 0) {
                int s = d.indexOf(": " + Q, i);
                int j = d.indexOf(Q + "]", s + 3);
                if (s < 0 || j < 0) break;
                r.add(d.substring(s + 3, j));
                i = j + 1;
            }
            if (!d.contains("lns@")) r.add(d);   // a stock notification (no text): its enum name is in the description
        }
        return r;
    }

    static void expect(C c, String text, boolean want) {
        boolean ok = false;
        for (String l : lines(c, lineMark)) {
            out.println(ts() + "   CHAT " + (l.length() > 200 ? l.substring(0, 200) : l));
            if (l.toLowerCase().contains(text.toLowerCase())) ok = true;
        }
        verdict((want ? "expected" : "expected NO") + " a chat line with '" + text + "'", ok == want);
    }

    static void grab(C c, String regex) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(regex);
        for (String l : lines(c, lineMark)) {
            java.util.regex.Matcher mm = p.matcher(l);
            if (mm.find()) { ChatCmdTest.grabbed = mm.group(1); out.println(ts() + " GRABBED '" + ChatCmdTest.grabbed + "'"); return; }
        }
        out.println(ts() + " FAIL grab: no line matches " + regex);
        fails++;
    }

    // ------------------------------------------------------------------ saved record

    static void db(C c, String arg) throws Exception {
        String[] w = arg.split(",");
        int wantGold = w.length > 0 && w[0].length() > 0 ? Integer.parseInt(w[0].trim()) : -1;
        int wantTok = w.length > 1 ? Integer.parseInt(w[1].trim()) : -1;
        java.io.File src = new java.io.File(dbDir, "storage/objects.dat");
        java.io.File tmp = java.io.File.createTempFile("tokdump", ".dat");
        java.io.FileInputStream fin = new java.io.FileInputStream(src);
        java.io.FileOutputStream fout = new java.io.FileOutputStream(tmp);
        try { byte[] buf = new byte[65536]; int k; while ((k = fin.read(buf)) > 0) fout.write(buf, 0, k); } finally { fin.close(); fout.close(); }
        dfhost.dbgate.ObjectStore st = new dfhost.dbgate.ObjectStore(tmp);
        byte[] b = st.get(Guid.make(54, c.characterId, 0));
        st.close();
        tmp.delete();
        if (b == null) { out.println(ts() + " DB: no record - FAIL"); fails++; return; }
        Object gf = DeathMountTest.msgs.codec().decodeNested(b);
        long[] inv = new long[2], bank = new long[2];   // [gold, tokens]
        walk(EconomyTest.getF(gf, "kA"), inv);
        walk(EconomyTest.getF(gf, "kB"), bank);
        out.println(ts() + " DB (saved record M=" + c.characterId + "): inventory gold " + inv[0] + ", tokens " + inv[1] + "; BANK gold " + bank[0] + ", tokens " + bank[1]);
        if (wantGold >= 0) verdict("saved bank gold " + bank[0] + " == " + wantGold, bank[0] == wantGold);
        if (wantTok >= 0) verdict("saved tokens " + (inv[1] + bank[1]) + " == " + wantTok, inv[1] + bank[1] == wantTok);
    }

    static void walk(Object n, long[] sum) {
        if (n == null) return;
        String name = String.valueOf(EconomyTest.getF(n, "lzY"));
        Object q = EconomyTest.getF(n, "jW");
        if (q instanceof Number && name.equals("r_Gold")) sum[0] += ((Number) q).longValue();
        if (name.equals("r_Testers Token")) sum[1] += q instanceof Number ? Math.max(1, ((Number) q).intValue()) : 1;
        Object ch = EconomyTest.getF(n, "lAa");
        if (ch != null) for (int k = 0; k < Array.getLength(ch); k++) walk(Array.get(ch, k), sum);
    }
}
