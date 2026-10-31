package dfhost.frontend;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Random;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [account system 2026-10-21] End-to-end on the private accttest2 stack (Source/server_host/tools/accttest2_stack.sh): a NEW
 * account registered over HTTP at the web gate logs into the game through a running Frontend (auto-create OFF, no shared
 * password) without restarting it, creates a character, and the web login then lists that character with its name from the
 * dbgate; a password change over HTTP is honoured by the same running Frontend. Ends with CHECK lines and "E2E: N passed, M failed".
 * <pre>
 * java -cp ... dfhost.frontend.AccountE2ETest --port 21900 --http http://127.0.0.1:48080 --dbgate Source/server_host/dbgate_accttest2
 * </pre>
 */
public final class AccountE2ETest {

    static int pass, fail;
    static long t0 = System.currentTimeMillis();

    static void check(boolean ok, String what) {
        System.out.println(String.format("[%6.1f] CHECK %s  %s", (System.currentTimeMillis() - t0) / 1000.0, ok ? "PASS" : "FAIL", what));
        if (ok) {
            pass++;
        } else {
            fail++;
        }
    }

    static void say(String s) {
        System.out.println(String.format("[%6.1f] %s", (System.currentTimeMillis() - t0) / 1000.0, s));
    }

    public static void main(String[] args) throws Exception {
        int port = 21900;
        String http = "http://127.0.0.1:48080";
        File db = new File(dfhost.Home.path("Source/server_host/dbgate_accttest2"));
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--http")) http = args[++i];
            else if (args[i].equals("--dbgate")) db = new File(args[++i]);
        }
        Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        String name = "E2e_" + (System.currentTimeMillis() % 1000000);
        String pw = "E2e pass " + rnd.nextInt(1000);

        // 0. the web gate answers and sees the Frontend's status file
        String st = "";
        for (int i = 0; i < 30 && !st.contains("\"frontend\":\"up\""); i++) {
            st = call("GET", http + "/api/status", null)[1];
            if (!st.contains("\"frontend\":\"up\"")) Thread.sleep(1000);
        }
        check(st.startsWith("{\"ok\":true") && st.contains("\"frontend\":\"up\"") && st.contains("\"online\":0"),
                "GET /api/status before login: " + st);

        // 1. unknown account cannot log into the game (auto-create is off on this Frontend)
        SelfTest.Login pre = SelfTest.login(port, name, pw, 0);
        check(pre.resp == null, "game login of the not-yet-registered '" + name + "' refused (fatal '" + pre.fatal + "')");
        closeQuietly(pre);

        // 2. register over HTTP
        String[] reg = call("POST", http + "/api/account/register",
                "{\"username\":\"" + name + "\",\"password\":\"" + pw + "\",\"email\":\"e2e@example.com\"}");
        check(reg[0].equals("200") && reg[1].equals("{\"ok\":true,\"account\":\"" + name + "\"}"), "POST /api/account/register -> " + reg[1]);

        // 3. game login with the new account, same running Frontend
        SelfTest.Login a = SelfTest.login(port, name, pw, 0);
        check(a.resp != null, "game login (transport handshake + 2008) with the just-registered account, Frontend NOT restarted"
                + (a.resp == null ? " (fatal '" + a.fatal + "')" : ": client node " + a.resp.clientNodeId + ", server node " + a.resp.value34));
        if (a.resp == null) {
            finish();
            return;
        }
        SelfTest.Login wrong = SelfTest.login(port, name.toLowerCase(), pw + "x", 0);
        check(wrong.resp == null, "wrong password refused by the handshake (fatal '" + wrong.fatal + "')");
        closeQuietly(wrong);

        // 4. online count from the Frontend's status file
        String st2 = "";
        for (int i = 0; i < 10 && !st2.contains("\"online\":1"); i++) {
            Thread.sleep(700);
            SelfTest.pump(a.c, 300);
            st2 = call("GET", http + "/api/status", null)[1];
        }
        check(st2.contains("\"online\":1"), "GET /api/status while logged in: " + st2);

        // 5. create a character (as GmSpawnTest: 264 bsu, bna, evo -> 263 akj)
        dfhost.net.SelfTest.SimClient sc = a.c;
        int node = a.resp.clientNodeId, s = a.resp.value34;
        long systemOs = Guid.make(node, 50 + Guid.osOffset(s), 0);
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(node, 14, 102), Guid.make(node, 1800, 2), 0, 0, systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(node, 50 + Guid.osOffset(s), 61), Guid.make(node, 1, 1));
        msgs.set(bna, "gQ", 0L);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        String first = SelfTest.randomName(rnd), last = SelfTest.randomName(rnd);
        Object evo = msgs.create(Msgs.P_EVO, Guid.make(node, 21, 3), Guid.make(node, 1, 1));
        msgs.set(evo, "dSl", SelfTest.characterSheet(first, last));
        sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
        Record ak = SelfTest.nextOfType(sc, Msgs.P_AKJ, 60000);
        int m = -1;
        if (ak != null) {
            m = Guid.os(msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ"));
        }
        check(ak != null && m > 0, "character '" + first + " " + last + "' created: M=" + m);
        sc.close();
        if (m <= 0) {
            finish();
            return;
        }

        // 6. wait until the dbgate has the login_characters row, then log in over HTTP once
        File tsv = new File(db, "sql/login_characters.tsv");
        boolean row = false;
        for (int i = 0; i < 60 && !row; i++) {
            row = tsv.isFile() && new String(readAll(tsv), "UTF-8").contains("\t" + m + "\t" + first + "\t" + last + "\t");
            if (!row) Thread.sleep(500);
        }
        check(row, "dbgate login_characters has M=" + m);
        String[] lg = call("POST", http + "/api/account/login", "{\"username\":\"" + name.toUpperCase() + "\",\"password\":\"" + pw + "\"}");
        check(lg[1].equals("{\"ok\":true,\"account\":\"" + name + "\",\"characters\":[{\"id\":" + m + ",\"name\":\"" + first + " " + last + "\"}],\"maxCharacters\":4,\"canCreate\":true}"),
                "POST /api/account/login lists the new character with its name: " + lg[1]);
        String[] bad = call("POST", http + "/api/account/login", "{\"username\":\"" + name + "\",\"password\":\"nope nope\"}");
        check(bad[1].equals("{\"ok\":false,\"error\":\"Wrong username or password.\"}"), "wrong web password -> generic error " + bad[1]);

        // 7. password change over HTTP, honoured by the running Frontend
        String pw2 = pw + "-2";
        String[] chg = call("POST", http + "/api/account/password",
                "{\"username\":\"" + name + "\",\"password\":\"" + pw + "\",\"newPassword\":\"" + pw2 + "\"}");
        check(chg[1].startsWith("{\"ok\":true"), "POST /api/account/password -> " + chg[1]);
        Thread.sleep(1500);   // the first session's close must reach the Frontend (one session per account)
        SelfTest.Login old = SelfTest.login(port, name, pw, m);
        check(old.resp == null, "old password refused by the game now (fatal '" + old.fatal + "')");
        closeQuietly(old);
        SelfTest.Login neu = null;
        for (int i = 0; i < 5; i++) {
            neu = SelfTest.login(port, name, pw2, m);
            if (neu.resp != null || neu.fatal == null || !neu.fatal.contains("already connected")) break;
            closeQuietly(neu);
            Thread.sleep(2000);
        }
        check(neu != null && neu.resp != null, "new password + character M=" + m + " accepted by the same Frontend"
                + (neu != null && neu.resp == null ? " (fatal '" + neu.fatal + "')" : ""));
        closeQuietly(neu);
        finish();
    }

    static void finish() {
        System.out.println("E2E: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static void closeQuietly(SelfTest.Login l) {
        try {
            if (l != null && l.c != null) l.c.close();
        } catch (Exception e) {
            // ignore
        }
    }

    static byte[] readAll(File f) throws Exception {
        return AccountStore.readFileBytes(f);
    }

    /** {code, body}. */
    static String[] call(String method, String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        if (json != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            OutputStream o = c.getOutputStream();
            o.write(json.getBytes("UTF-8"));
            o.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
        }
        return new String[] {String.valueOf(code), new String(bo.toByteArray(), "UTF-8")};
    }
}
