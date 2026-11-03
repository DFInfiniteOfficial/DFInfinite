package dfhost.frontend;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.frontend.EconomyTest.C;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [pirate boss 2026-10-31, Research/Notes/PIRATE_BOSS_ABILITIES.md] TEST ONLY. Transport-level simulated client for the pirate
 * captain boss (DfPirateBoss) on a PRIVATE stack instance, built on the AuctionTest / TesterTokenTest login and chat helpers.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.PirateBossTest --port 54000 --account NAME --password-file FILE --steps "..."
 * </pre>
 * Every received "[pb] ..." line and every force impulse (4623 kzk) is stamped with its receive time (50 ms resolution).
 * Steps (comma separated; ';' inside an argument stands for ','):
 *   pb:TEXT          say "!pirates TEXT" (GM), print the answers
 *   boss             "!pirates boss" status: remembers the captain position ($cap) and the server's view of my health (myhp)
 *   pbtest:ARGS:S    "!pirates test ARGS" (GM test ship): PASS when the server's "on her deck [x, y, z]" teleport line comes within S s
 *   tpspot:M         teleport to the deck point M metres from the captain ("!pirates boss spot M")
 *   mark             remember now: lines / impulses / server health from here on are "since mark" (also does "boss")
 *   waitpb:REGEX:S   wait up to S seconds for a [pb] line since mark matching REGEX: PASS when it came
 *   nopb:REGEX:S     wait S seconds: PASS when NO [pb] line since mark matches REGEX
 *   gap:R1:R2:LO:HI  the receive times of the first [pb] lines since mark matching R1 and R2 are LO..HI ms apart: PASS
 *   lost:LO:HI       server health lost since mark ("boss" again) in LO..HI: PASS
 *   kzk:LO:HI        force impulses since mark in LO..HI: PASS; prints each vector and its length
 *   kzkdir:away|toward  the last impulse points away from / toward the captain ($cap at mark) horizontally: PASS
 *   kzkmin:L         the last impulse is at least L long: PASS
 *   + TesterTokenTest's: say, expect, expectno, grab, wait, tp, quit
 */
public final class PirateBossTest {
    static PrintStream out = System.out;
    static int kzkId = -1;
    static final List<long[]> stamps = new ArrayList<long[]>();   // {answer index, ms}
    static final List<String> pbLines = new ArrayList<String>();
    static final List<Long> pbTimes = new ArrayList<Long>();
    static final List<float[]> kzks = new ArrayList<float[]>();
    static final List<Long> kzkTimes = new ArrayList<Long>();
    static int seen = 0, markPb = 0, markKzk = 0;
    static float[] cap = null, markCap = null, me = null;
    static float myhp = Float.NaN, markHp = Float.NaN;

    public static void main(String[] args) throws Exception {
        String account = "df64dev2", steps = "", pw = null;
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--password-file")) pw = args[++i];
        }
        if (pw != null) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(pw));
        EconomyTest.loadResourceTree();
        DeathMountTest.table = ProxyTable.loadDefault();
        DeathMountTest.msgs = new Msgs(new ProxyCodec(DeathMountTest.table));
        EconomyTest.table = DeathMountTest.table;
        EconomyTest.msgs = DeathMountTest.msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        for (int i = 0; i < 2048; i++) { try { String nm = EconomyTest.msgs.name(i); if (nm.equals("kzk") || nm.startsWith("kzk/")) kzkId = i; } catch (Throwable e) { } }
        out.println(ts() + " kzk proxy id " + kzkId);
        if (kzkId > 0) EconomyTest.LOGGED.add(kzkId);
        EconomyTest.LOGGED.add(DeathMountTest.P_IKW);
        EconomyTest.LOGGED.add(EconomyTest.P_HEU);
        C c = new C();
        c.account = account;
        c.lobbyM = character;
        if (!DeathMountTest.enter(c)) { out.println("LOGIN FAILED"); System.exit(2); }
        out.println(ts() + " logged in as account " + account + " character M=" + c.characterId);
        for (String stp : EconomyTest.splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            arg = arg.replace(';', ',').replace("$1", ChatCmdTest.grabbed);
            try {
                step(c, name, arg);
            } catch (Exception e) {
                out.println(ts() + " step " + stp + " threw " + e);
                e.printStackTrace(out);
                TesterTokenTest.fails++;
            }
        }
        out.println();
        int f = TesterTokenTest.fails;
        out.println(ts() + " ===== end; " + (f == 0 ? "ALL PASS" : f + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(f == 0 ? 0 : 1);
    }

    static String ts() { return EconomyTest.ts(); }
    static long now() { return System.currentTimeMillis(); }

    static void step(C c, String name, String arg) throws Exception {
        if (name.equals("pb")) say(c, "!pirates " + arg, 2500);
        else if (name.equals("pbq")) sayNow(c, "!pirates " + arg);
        else if (name.equals("boss")) boss(c);
        else if (name.equals("tpspot") || name.equals("spot")) {
            say(c, "!pirates boss spot " + arg, 1200);
            float[] p = null;
            for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) { Matcher m = Pattern.compile("spot (-?[\\d.]+),(-?[\\d.]+),(-?[\\d.]+)").matcher(l); if (m.find()) p = new float[] {Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))}; }
            if (p == null) { verdict(name + ": no spot answer", false); return; }
            saved = p;
            if (name.equals("tpspot")) { quickTp(c, p); hold(c, 1000); }
        }
        else if (name.equals("pbtest")) {   // [GM test ship 2026-10-31] "!pirates test ARGS", wait up to S s for the server's deck teleport
            String[] w = split2(arg);
            say(c, ("!pirates test " + w[0]).trim(), 1500);
            int from = TesterTokenTest.lineMark;
            float[] p = null;
            long until = now() + (long) (Float.parseFloat(w[1]) * 1000);
            while (p == null && now() < until) {
                hold(c, 500);
                for (String l : TesterTokenTest.lines(c, from)) {
                    Matcher m = Pattern.compile("on her deck .*\\[(-?[\\d.]+), (-?[\\d.]+), (-?[\\d.]+)\\]").matcher(l);
                    if (m.find()) { p = new float[] {Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))}; out.println(ts() + "   LINE " + l); }
                }
            }
            if (p != null) { c.x = p[0]; c.y = p[1]; c.z = p[2]; me = p; out.println(ts() + " SERVER TP " + v(p)); hold(c, 1000); }   // the client follows the server's teleport
            verdict("!pirates test put me on the deck within " + w[1] + " s", p != null);
        }
        else if (name.equals("bosstp")) {   // [on-ship mobs 2026-11-01] "!pirates boss tpbelow|tpsame": onto the deck level under / beside the captain
            say(c, "!pirates boss tp" + arg, 1200);
            float[] p = null;
            for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) { Matcher m = Pattern.compile("teleported to \\[(-?[\\d.]+), (-?[\\d.]+), (-?[\\d.]+)\\]").matcher(l); if (m.find()) p = new float[] {Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))}; }
            if (p == null) { verdict(name + ": no deck spot", false); return; }
            quickTp(c, p); hold(c, 1000);
        }
        else if (name.equals("tpsaved")) quickTp(c, saved);
        else if (name.equals("mark")) { hold(c, 300); boss(c); markPb = pbLines.size(); markKzk = kzks.size(); markHp = myhp; markCap = cap; out.println(ts() + " MARK hp " + markHp + " cap " + v(markCap)); }
        else if (name.equals("waitpb")) { String[] w = split2(arg); verdict("[pb] line /" + w[0] + "/ within " + w[1] + " s", waitPb(c, w[0], Float.parseFloat(w[1])) != null); }
        else if (name.equals("nopb")) { String[] w = split2(arg); hold(c, (long) (Float.parseFloat(w[1]) * 1000)); verdict("NO [pb] line /" + w[0] + "/", findPb(w[0]) < 0); }
        else if (name.equals("gap")) {
            String[] w = arg.split(":");
            int a = findPb(w[0]), b = findPb(w[1]);
            if (a < 0 || b < 0) { verdict("gap: lines missing (" + a + ", " + b + ")", false); return; }
            long d = Math.round((tOf(pbLines.get(b)) - tOf(pbLines.get(a))) * 1000);   // the server's own clock (t=)
            verdict("gap /" + w[0] + "/ -> /" + w[1] + "/ = " + d + " ms on the server clock (want " + w[2] + ".." + w[3] + "; received " + (pbTimes.get(b) - pbTimes.get(a)) + " ms apart)",
                    d >= Long.parseLong(w[2]) && d <= Long.parseLong(w[3]));
        }
        else if (name.equals("lost")) {
            boss(c);
            String[] w = arg.split(":");
            float lost = markHp - myhp;
            verdict("server health lost " + lost + " (" + markHp + " -> " + myhp + "), want " + w[0] + ".." + w[1], lost >= Float.parseFloat(w[0]) && lost <= Float.parseFloat(w[1]));
        }
        else if (name.equals("kzk")) {
            hold(c, 200);
            String[] w = arg.split(":");
            int n = kzks.size() - markKzk;
            for (int i = markKzk; i < kzks.size(); i++) out.println(ts() + "   IMPULSE " + v(kzks.get(i)) + " |" + String.format("%.1f", len(kzks.get(i))) + "| at +" + (kzkTimes.get(i) - EconomyTest.t0) + " ms");
            verdict("force impulses since mark " + n + " (want " + w[0] + ".." + w[1] + ")", n >= Integer.parseInt(w[0]) && n <= Integer.parseInt(w[1]));
        }
        else if (name.equals("kzkdir")) {
            if (kzks.size() <= markKzk || markCap == null || me == null) { verdict("kzkdir: no impulse / no positions", false); return; }
            float[] k = kzks.get(kzks.size() - 1);
            float dx = me[0] - markCap[0], dz = me[2] - markCap[2];
            float dot = k[0] * dx + k[2] * dz;
            verdict("impulse " + v(k) + " points " + (dot > 0 ? "away from" : "toward") + " the captain (want " + arg + ")", arg.equals("away") ? dot > 0 : dot < 0);
        }
        else if (name.equals("kzkmin")) {
            if (kzks.size() <= markKzk) { verdict("kzkmin: no impulse", false); return; }
            float l = len(kzks.get(kzks.size() - 1));
            verdict("last impulse |" + l + "| >= " + arg, l >= Float.parseFloat(arg));
        }
        else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
        else if (name.equals("tp")) { quickTp(c, EconomyTest.vec(arg)); hold(c, 1500); }
        else if (name.equals("say")) say(c, arg, 2500);
        else TesterTokenTest.step(c, name, arg);
    }

    static float[] saved = null;

    /** DeathMountTest.teleport without its 4 s hold (16645 gnw FO 6 = /gm_quick_teleport_to_position) */
    static void quickTp(C c, float[] p) throws Exception {
        Object gnw = EconomyTest.msgs.create(1352, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(gnw, "FO", 6);
        EconomyTest.msgs.set(gnw, "hwl", Boolean.TRUE);
        EconomyTest.msgs.set(gnw, "Position", new spenefett.util.SFVector3(p[0], p[1], p[2]));
        EconomyTest.send(c, gnw);
        c.x = p[0]; c.y = p[1]; c.z = p[2];
        me = p;
        out.println(ts() + " TP " + v(p));
    }

    static String[] split2(String a) { int i = a.lastIndexOf(':'); return new String[] {a.substring(0, i), a.substring(i + 1)}; }

    static void verdict(String what, boolean ok) { TesterTokenTest.verdict(what, ok); }

    static void say(C c, String text, long ms) throws Exception {
        TesterTokenTest.lineMark = c.answers.size();
        DeathMountTest.say(c, text);
        hold(c, ms);
        for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) if (!l.startsWith("[pb] ") && !l.startsWith("[houses]") && !l.startsWith("[mapdots]")) out.println(ts() + "   LINE " + (l.length() > 300 ? l.substring(0, 300) : l));
    }

    /** DeathMountTest.say without its holds: the chat line goes out now (2316 cmt to the chat server (101,8,6)) */
    static void sayNow(C c, String text) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("cmt").getDeclaredConstructor();
        k.setAccessible(true);
        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(k.newInstance()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
        EconomyTest.msgs.set(cmt, "dNi", 1);
        EconomyTest.msgs.set(cmt, "dNk", text);
        EconomyTest.send(c, cmt);
        out.println(ts() + " SAY-NOW '" + text + "'");
        hold(c, 100);
    }

    static void boss(C c) throws Exception {
        say(c, "!pirates boss", 1200);
        for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) {
            Matcher m = Pattern.compile(" at (-?[\\d.]+),(-?[\\d.]+),(-?[\\d.]+) local").matcher(l);
            if (m.find()) cap = new float[] {Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))};
            m = Pattern.compile("myhp (-?\\d+)").matcher(l);
            if (m.find()) myhp = Float.parseFloat(m.group(1));
        }
    }

    /** holds in 50 ms slices, stamping every new [pb] line and force impulse */
    static void hold(C c, long ms) throws Exception {
        long end = now() + ms;
        do {
            DeathMountTest.hold(c, 50);
            scan(c);
        } while (now() < end && !c.closed);
    }

    static void scan(C c) {
        long t = now();
        for (; seen < c.answers.size(); seen++) {
            Object a = c.answers.get(seen);
            String cls = a.getClass().getName();
            if (cls.equals("kzk")) {
                float[] k = vecOf(EconomyTest.getF(a, "kQW"));
                kzks.add(k); kzkTimes.add(t);
                out.println(ts() + "   KZK " + v(k));
            } else if (cls.equals("heu")) {
                String d = EconomyTest.msgs.describe(a);
                String Q = "" + (char) 39;
                int i = 0;
                while ((i = d.indexOf("lns@", i)) >= 0) {
                    int s = d.indexOf(": " + Q, i);
                    int j = d.indexOf(Q + "]", s + 3);
                    if (s < 0 || j < 0) break;
                    String l = d.substring(s + 3, j);
                    if (l.startsWith("[pb] ")) { pbLines.add(l); pbTimes.add(t); out.println(ts() + "   PB " + l); }
                    i = j + 1;
                }
            }
        }
    }

    static float[] vecOf(Object o) {
        if (o == null) return new float[3];
        try {
            Object x = EconomyTest.getF(o, "x"), y = EconomyTest.getF(o, "y"), z = EconomyTest.getF(o, "z");
            return new float[] {((Number) x).floatValue(), ((Number) y).floatValue(), ((Number) z).floatValue()};
        } catch (Throwable e) {
            Matcher m = Pattern.compile("(-?[\\d.]+(?:E-?\\d+)?)[ ,]+(-?[\\d.]+(?:E-?\\d+)?)[ ,]+(-?[\\d.]+(?:E-?\\d+)?)").matcher(String.valueOf(o));
            return m.find() ? new float[] {Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))} : new float[3];
        }
    }

    static String waitPb(C c, String regex, float s) throws Exception {
        long end = now() + (long) (s * 1000);
        while (true) {
            int i = findPb(regex);
            if (i >= 0) return pbLines.get(i);
            if (now() > end || c.closed) return null;
            hold(c, 100);
        }
    }

    static int findPb(String regex) {
        Pattern p = Pattern.compile(regex);
        for (int i = markPb; i < pbLines.size(); i++) if (p.matcher(pbLines.get(i)).find()) return i;
        return -1;
    }

    static double tOf(String l) { Matcher m = Pattern.compile(" t=(\\d+\\.\\d+)").matcher(l); return m.find() ? Double.parseDouble(m.group(1)) : Double.NaN; }

    static float len(float[] k) { return (float) Math.sqrt(k[0] * k[0] + k[1] * k[1] + k[2] * k[2]); }
    static String v(float[] p) { return p == null ? "-" : String.format("%.2f,%.2f,%.2f", p[0], p[1], p[2]); }
}
