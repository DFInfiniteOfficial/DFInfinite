package dfhost.frontend;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import dfhost.net.Record;
import dfhost.net.TransportPackets;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [multi-character 2026-10-23, notes/account_system.md 12] Several characters on one account, headless, on the private
 * multichar stack (Source/server_host/tools/multichar_stack.sh: Frontend client 21960, web gate HTTP 39080). Phases:
 * <pre>
 * --phase create   (stack started with MULTICHAR_MAX=3)  PLAYER-level account registered over HTTP creates 3 characters
 *                  (the GL's original "one character per PLAYER account" rule is gone), the 4th creation login is refused
 *                  with the limit text, the web login lists all 3 with maxCharacters 3 / canCreate false; then (as GM) each
 *                  character is moved / given a different item, logged out, and logged in again: own position and items
 *                  only; a single-character account is unaffected. Writes multichar_test.properties into the dbgate dir.
 * --phase verify   (after a full stack restart) every character comes back with its own position and items; the GL's own
 *                  limit (stack with MULTICHAR_MAX=3 MULTICHAR_FE_MAX=0: Frontend unlimited) refuses a 4th character.
 * --phase gldown   two creation sessions open; the script kills the GL (flag file gl_killed), creation 1 gets the
 *                  Frontend's "restarting" 265 fjo + FatalError; then the gld (flag gld_killed): creation 2 gets the
 *                  watchdog's "did not answer" (Frontend -Ddfhost.createTimeoutMs=15000); a new creation login is refused.
 * </pre>
 * Ends with CHECK lines and "E2E: N passed, M failed".
 */
public final class MultiCharTest {

    static int pass, fail;
    static int port = 21960;
    static String http = "http://127.0.0.1:39080";
    static File db = new File(dfhost.Home.path("Source/server_host/dbgate_multichar"));
    static Msgs msgs;
    static final String PW = "testpass";   // EconomyTest.enter logs in with it

    static void check(boolean ok, String what) {
        System.out.println(String.format("%s CHECK %s  %s", EconomyTest.ts(), ok ? "PASS" : "FAIL", what));
        if (ok) pass++;
        else fail++;
    }

    static void say(String s) {
        System.out.println(EconomyTest.ts() + " " + s);
    }

    public static void main(String[] args) throws Exception {
        String phase = "create";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--http")) http = args[++i];
            else if (args[i].equals("--dbgate")) db = new File(args[++i]);
            else if (args[i].equals("--phase")) phase = args[++i];
        }
        EconomyTest.port = port;
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        waitFrontendUp();
        if (phase.equals("create")) create();
        else if (phase.equals("verify")) verify();
        else if (phase.equals("gldown")) glDown();
        System.out.println("E2E: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static void waitFrontendUp() throws Exception {
        String st = "";
        for (int i = 0; i < 60 && !st.contains("\"frontend\":\"up\""); i++) {
            try {
                st = AccountE2ETest.call("GET", http + "/api/status", null)[1];
            } catch (Exception e) {
                st = "";
            }
            if (!st.contains("\"frontend\":\"up\"")) Thread.sleep(1000);
        }
        say("status " + st);
    }

    static String register(String name) throws Exception {
        String[] r = AccountE2ETest.call("POST", http + "/api/account/register", "{\"username\":\"" + name + "\",\"password\":\"" + PW + "\"}");
        check(r[1].startsWith("{\"ok\":true"), "register " + name + " -> " + r[1]);
        return name;
    }

    static String webLogin(String name) throws Exception {
        return AccountE2ETest.call("POST", http + "/api/account/login", "{\"username\":\"" + name + "\",\"password\":\"" + PW + "\"}")[1];
    }

    /** Log in (M = lobbyM, 0 = create), retrying while the previous session of the account is still closing. */
    static EconomyTest.C enter(String account, int lobbyM) throws Exception {
        for (int t = 0; t < 30; t++) {
            EconomyTest.C c = new EconomyTest.C();
            c.account = account;
            c.lobbyM = lobbyM;
            if (EconomyTest.enter(c)) return c;
            if (c.login != null && c.login.c != null) c.login.c.close();
            String f = c.login == null ? null : c.login.fatal;
            if (f != null && !f.contains("already connected")) {
                say("login " + account + " M=" + lobbyM + " refused: " + f);
                return null;
            }
            Thread.sleep(5000);
        }
        return null;
    }

    static void quit(EconomyTest.C c) throws Exception {
        EconomyTest.hold(c, 2000);   // last position stream
        c.login.c.close();
        c.closed = true;
    }

    static int hammer() { return EconomyTest.res("r_Iron Ingot"); }   // character 1 gets 7 (not starter gear)

    static int blade() { return EconomyTest.res("r_Wood"); }          // character 2 gets 5

    static void appendAccountKey(String key, String value) throws Exception {
        FileWriter w = new FileWriter(new File(db, "accounts.properties"), true);
        w.write(key + "=" + value + "\n");
        w.close();
        Thread.sleep(1500);   // the Frontend re-reads the file when it changes
    }

    // ================================================================== phase create

    static void create() throws Exception {
        String acc = register("Multi_" + (System.currentTimeMillis() % 100000));
        List<Integer> ms = new ArrayList<Integer>();
        for (int i = 1; i <= 3; i++) {
            EconomyTest.C c = enter(acc, 0);
            check(c != null && c.characterId > 0 && !ms.contains(c.characterId),
                    "PLAYER account " + acc + ": character " + i + " created and in the world (M=" + (c == null ? -1 : c.characterId) + ")");
            if (c == null) return;
            ms.add(c.characterId);
            quit(c);
        }
        Thread.sleep(2000);
        SelfTest.Login four = SelfTest.login(port, acc, PW, 0);
        check(four.resp == null && four.fatal != null && four.fatal.startsWith("Character limit reached: this account has 3 of 3"),
                "4th creation login refused with the limit text: '" + four.fatal + "'");
        if (four.c != null) four.c.close();
        String wl = webLogin(acc);
        check(wl.contains("{\"id\":" + ms.get(0) + ",") && wl.contains("{\"id\":" + ms.get(1) + ",") && wl.contains("{\"id\":" + ms.get(2) + ",")
                && wl.contains("\"maxCharacters\":3,\"canCreate\":false"), "web login lists all 3 characters, canCreate false: " + wl);
        AccountStore st = new AccountStore(new File(db, "accounts.properties"), 0);
        check(st.get(acc).characters().equals(ms), "accounts.properties: account." + acc + ".characters = " + st.get(acc).characters());

        // distinct characters: as GM move char 1 and 2 to different places and give them different items
        appendAccountKey("account." + acc + ".accessLevel", "16");
        float[][] pos = new float[3][];
        for (int i = 0; i < 2; i++) {
            EconomyTest.C c = enter(acc, ms.get(i));
            check(c != null, "log in character " + ms.get(i) + " by id");
            if (c == null) return;
            float[] p = {c.x + (i == 0 ? 25f : -25f), c.y + 2f, c.z + (i == 0 ? 25f : -25f)};
            EconomyTest.teleport(c, p);
            EconomyTest.equip(c, i == 0 ? "r_Iron Ingot:7" : "r_Wood:5");
            EconomyTest.hold(c, 4000);
            check(EconomyTest.count(c, i == 0 ? hammer() : blade()) >= 1, "character " + ms.get(i) + " got its item");
            pos[i] = new float[] {c.x, c.y, c.z};
            quit(c);
        }
        EconomyTest.C c3 = enter(acc, ms.get(2));
        check(c3 != null && EconomyTest.count(c3, hammer()) == 0 && EconomyTest.count(c3, blade()) == 0,
                "character 3 (" + ms.get(2) + ") is in the world without the others' items");
        if (c3 != null) {
            pos[2] = new float[] {c3.x, c3.y, c3.z};
            quit(c3);
        }
        say("waiting 75 s for the logout saves");
        Thread.sleep(75000);
        Properties p = new Properties();
        p.setProperty("account", acc);
        for (int i = 0; i < 3; i++) {
            p.setProperty("m" + i, String.valueOf(ms.get(i)));
            if (pos[i] != null) p.setProperty("pos" + i, pos[i][0] + "," + pos[i][1] + "," + pos[i][2]);
        }
        checkDistinct(acc, ms, pos, "after logout");

        // single-character account unaffected
        String one = register("Single_" + (System.currentTimeMillis() % 100000));
        EconomyTest.C s = enter(one, 0);
        check(s != null && s.characterId > 0, "single-character account: creation works (M=" + (s == null ? -1 : s.characterId) + ")");
        if (s != null) {
            int m = s.characterId;
            quit(s);
            Thread.sleep(3000);
            String w = webLogin(one);
            check(w.contains("{\"id\":" + m + ",") && w.contains("\"maxCharacters\":3,\"canCreate\":true"), "single account web login: " + w);
            p.setProperty("single", one);
            p.setProperty("singleM", String.valueOf(m));
        }
        FileOutputStream o = new FileOutputStream(new File(db, "multichar_test.properties"));
        p.store(o, "MultiCharTest create");
        o.close();
    }

    /** Each character logs in again: its own position (within 6 m) and only its own items. */
    static void checkDistinct(String acc, List<Integer> ms, float[][] pos, String when) throws Exception {
        for (int i = 0; i < 3; i++) {
            EconomyTest.C c = enter(acc, ms.get(i));
            check(c != null && c.characterId == ms.get(i), when + ": character " + ms.get(i) + " logs in");
            if (c == null) continue;
            EconomyTest.hold(c, 3000);
            int h = EconomyTest.count(c, hammer()), b = EconomyTest.count(c, blade());
            float d = pos[i] == null ? -1 : (float) Math.sqrt(sq(c.x - pos[i][0]) + sq(c.z - pos[i][2]));
            boolean items = i == 0 ? (h == 7 && b == 0) : i == 1 ? (h == 0 && b == 5) : (h == 0 && b == 0);
            check(items, when + ": character " + ms.get(i) + " items iron ingot=" + h + " wood=" + b + " (expected " + (i == 0 ? "7/0" : i == 1 ? "0/5" : "0/0") + ")");
            check(pos[i] != null && d >= 0 && d < 6f, String.format("%s: character %d at [%.1f,%.1f,%.1f], saved [%s], %.1f m apart",
                    when, ms.get(i), c.x, c.y, c.z, pos[i] == null ? "-" : pos[i][0] + "," + pos[i][1] + "," + pos[i][2], d));
            quit(c);
        }
    }

    static float sq(float f) { return f * f; }

    // ================================================================== phase verify (after a restart)

    static void verify() throws Exception {
        Properties p = new Properties();
        FileInputStream in = new FileInputStream(new File(db, "multichar_test.properties"));
        p.load(in);
        in.close();
        String acc = p.getProperty("account");
        List<Integer> ms = new ArrayList<Integer>();
        float[][] pos = new float[3][];
        for (int i = 0; i < 3; i++) {
            ms.add(Integer.parseInt(p.getProperty("m" + i)));
            String s = p.getProperty("pos" + i);
            if (s != null) {
                String[] v = s.split(",");
                pos[i] = new float[] {Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])};
            }
        }
        String wl = webLogin(acc);
        check(wl.contains("{\"id\":" + ms.get(0) + ",") && wl.contains("{\"id\":" + ms.get(1) + ",") && wl.contains("{\"id\":" + ms.get(2) + ","),
                "after the restart the web login still lists all 3: " + wl);
        checkDistinct(acc, ms, pos, "after the restart");
        String one = p.getProperty("single");
        if (one != null) {
            EconomyTest.C s = enter(one, Integer.parseInt(p.getProperty("singleM")));
            check(s != null, "single-character account logs in after the restart");
            if (s != null) quit(s);
        }
        // the GL's own limit (this stack: Frontend unlimited, GL 3): a 4th creation is refused by kfm
        Thread.sleep(3000);
        EconomyTest.C c = new EconomyTest.C();
        c.account = acc;
        SelfTest.Login l = null;
        for (int t = 0; t < 10; t++) {
            l = SelfTest.login(port, acc, PW, 0);
            if (l.resp != null || l.fatal == null || !l.fatal.contains("already connected")) break;
            Thread.sleep(3000);
        }
        check(l != null && l.resp != null, "creation login accepted by a Frontend without a limit" + (l != null && l.resp == null ? " (fatal '" + l.fatal + "')" : ""));
        if (l == null || l.resp == null) return;
        String fjo = createAndWaitFjo(l, 60000);
        check(fjo != null && fjo.startsWith("Too many characters: this account has 3 of 3"), "the GL refuses the 4th character: 265 fjo '" + fjo + "'");
        l.c.close();
    }

    /** Sends bsu, bna 0 and evo on a creation session; returns the 265 fjo text (or "AKJ" / null). */
    static String createAndWaitFjo(SelfTest.Login l, long ms) throws Exception {
        sendCreate(l);
        return awaitFjo(l, ms);
    }

    static void sendCreate(SelfTest.Login l) throws Exception {
        int node = l.resp.clientNodeId, s = l.resp.value34;
        dfhost.net.SelfTest.SimClient sc = l.c;
        Object evo = msgs.create(Msgs.P_EVO, Guid.make(node, 21, 3), Guid.make(node, 1, 1));
        msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(new java.util.Random()), SelfTest.randomName(new java.util.Random())));
        sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
    }

    static void openCreate(SelfTest.Login l) throws Exception {
        int node = l.resp.clientNodeId, s = l.resp.value34;
        dfhost.net.SelfTest.SimClient sc = l.c;
        long systemOs = Guid.make(node, 50 + Guid.osOffset(s), 0);
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(node, 14, 102), Guid.make(node, 1800, 2), 0, 0, systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(node, 50 + Guid.osOffset(s), 61), Guid.make(node, 1, 1));
        msgs.set(bna, "gQ", 0L);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
    }

    /** Waits for 265 fjo (returns its text), 263 akj ("AKJ"), or a FatalError ("FATAL:" + text) / close (null). */
    static String awaitFjo(SelfTest.Login l, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        try {
            while (System.currentTimeMillis() < end) {
                Record r = l.c.next(Math.max(1, end - System.currentTimeMillis()));
                if (r == null) return null;
                if (r.type == TransportPackets.FATAL_ERROR) return "FATAL:" + TransportPackets.parseFatalError(r.payload);
                if (r.type == TransportPackets.PING_PONG) {
                    SelfTest.answerPing(l.c, r);
                    continue;
                }
                if (r.type == Msgs.P_AKJ) return "AKJ";
                if (r.type == Msgs.P_FJO) return String.valueOf(msgs.get(msgs.decode(r.type, r.payload, r.src, r.dst), "ml"));
            }
        } catch (java.io.IOException e) {
            return null;
        }
        return null;
    }

    // ================================================================== phase gldown

    static void glDown() throws Exception {
        String u1 = register("Down1_" + (System.currentTimeMillis() % 100000));
        String u2 = register("Down2_" + (System.currentTimeMillis() % 100000));
        String u3 = register("Down3_" + (System.currentTimeMillis() % 100000));
        SelfTest.Login a = SelfTest.login(port, u1, PW, 0), b = SelfTest.login(port, u2, PW, 0);
        check(a.resp != null && b.resp != null, "two creation sessions open while the GL runs");
        if (a.resp == null || b.resp == null) return;
        openCreate(a);
        openCreate(b);
        File glFlag = new File(db, "gl_killed"), gldFlag = new File(db, "gld_killed");
        // 1. the gld dies (GL link still up): the creation is forwarded but never answered -> the Frontend's watchdog
        new FileOutputStream(new File(db, "kill_gld_now")).close();
        say("waiting for the script to kill the gld (" + gldFlag + ")");
        for (long dl = System.currentTimeMillis() + 180000; System.currentTimeMillis() < dl && !gldFlag.isFile(); ) {
            SelfTest.pump(a.c, 100);
            SelfTest.pump(b.c, 100);
        }
        Thread.sleep(2000);
        long t = System.currentTimeMillis();
        sendCreate(b);
        String r2 = awaitFjo(b, 40000);
        long dt = System.currentTimeMillis() - t;
        check(r2 != null && r2.startsWith("The game server did not answer") && dt >= 14000,
                "gld down: unanswered creation failed by the watchdog: 265 fjo '" + r2 + "' after " + dt + " ms (timeout 15000)");
        String f2 = awaitFjo(b, 10000);
        check(f2 != null && f2.startsWith("FATAL:The game server did not answer"), "then FatalError + close: '" + f2 + "'");
        b.c.close();
        // 2. the GL dies too: the Frontend answers a creation at once
        new FileOutputStream(new File(db, "kill_gl_now")).close();
        say("waiting for the script to kill the GL (" + glFlag + ")");
        for (long dl = System.currentTimeMillis() + 180000; System.currentTimeMillis() < dl && !glFlag.isFile(); ) SelfTest.pump(a.c, 100);
        Thread.sleep(3000);   // the Frontend sees the GL link drop
        t = System.currentTimeMillis();
        sendCreate(a);
        String r1 = awaitFjo(a, 10000);
        check(r1 != null && r1.startsWith("The game world is restarting"), "GL down: creation answered at once by the Frontend: 265 fjo '" + r1 + "' after "
                + (System.currentTimeMillis() - t) + " ms");
        String f1 = awaitFjo(a, 10000);
        check(f1 != null && f1.startsWith("FATAL:The game world is restarting"), "then FatalError + close: '" + f1 + "'");
        a.c.close();
        SelfTest.Login c = SelfTest.login(port, u3, PW, 0);
        // (the Frontend refuses with "Login service unavailable" after its 5 s gld timeout; SelfTest.login stops waiting at 4 s)
        check(c.resp == null, "new creation login while the cluster is down gets no 2008 (fatal '" + c.fatal + "')");
        if (c.c != null) c.c.close();
    }
}
