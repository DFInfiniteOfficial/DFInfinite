package dfhost.frontend;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import dfhost.net.Record;

/**
 * [fresh wipe 2026-10-24, Source/notes/fresh_wipe_2026-10-24.md] Headless check that a freshly wiped server works for a new
 * player: register over the launcher API, create a character, enter the world; optionally (--gm, the test account is raised
 * to access level 16 in the accounts file before the game login) buy / sell at a vendor and visit a field spawn and a
 * dungeon spawn so the AI host spawns monsters. Test tool only (its own class folder; nothing of the live classes changes).
 *
 * <pre>
 * java -cp &lt;wipe classes&gt;:&lt;live classes&gt;:&lt;xstream shadow&gt;:test1048.jar -Ddfhost.proxy.catalogDir=&lt;Source/catalog&gt;
 *      dfhost.frontend.WipeVerifyTest --port 21000 --api https://127.0.0.1:21443 --dfdata &lt;data/dev/dfdata&gt;
 *      [--name wipecheck1] [--gm &lt;accounts.properties&gt;] [--vendor-pos x,y,z] [--field-pos x,y,z] [--dungeon-pos x,y,z]
 * java ... dfhost.frontend.WipeVerifyTest --set-access &lt;accounts.properties&gt; &lt;account&gt; &lt;level&gt;
 * java ... dfhost.frontend.WipeVerifyTest --list &lt;accounts.properties&gt;
 * </pre>
 * The password of the test account is random and never printed. Output ends with "WIPEVERIFY: N passed, M failed".
 */
public final class WipeVerifyTest {

    static int pass, fail;

    static void check(boolean ok, String what) {
        System.out.println(String.format("%s CHECK %s  %s", EconomyTest.ts(), ok ? "PASS" : "FAIL", what));
        if (ok) pass++;
        else fail++;
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 4 && args[0].equals("--set-access")) { setAccess(new File(args[1]), args[2], Integer.parseInt(args[3])); return; }
        if (args.length >= 2 && args[0].equals("--list")) { list(new File(args[1])); return; }
        if (args.length >= 2 && args[0].equals("--census")) { census(new File(args[1])); return; }
        int port = 21000;
        String api = "https://127.0.0.1:21443", name = "wipecheck" + (System.currentTimeMillis() % 100000), dfdata = null;
        File gm = null;
        long holdMs = 2000;
        float[] vendor = {3515f, 226.5f, -2697f};          // Eanna the Merchant (EconomyTest default)
        float[] field = {3313.5f, 232f, -2824f};            // t19_spawns_01
        float[] dungeon = {-15854.8f, -1983f, 9749f};       // a07_dungeon1_spawns_01
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--api")) api = args[++i];
            else if (args[i].equals("--name")) name = args[++i];
            else if (args[i].equals("--dfdata")) dfdata = args[++i];
            else if (args[i].equals("--gm")) gm = new File(args[++i]);
            else if (args[i].equals("--vendor")) EconomyTest.vendorName = args[++i];
            else if (args[i].equals("--vendor-pos")) vendor = EconomyTest.vec(args[++i]);
            else if (args[i].equals("--field-pos")) field = EconomyTest.vec(args[++i]);
            else if (args[i].equals("--dungeon-pos")) dungeon = EconomyTest.vec(args[++i]);
            else if (args[i].equals("--hold")) holdMs = (long) (Float.parseFloat(args[++i]) * 1000);   // stay in the world N s at the end
        }
        if (dfdata == null) throw new IllegalArgumentException("--dfdata <data/dev/dfdata> is required");
        trustLoopback();
        EconomyTest.port = port;
        loadTrees(new File(dfdata));
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();

        String st = "";
        for (int i = 0; i < 60 && !st.contains("\"frontend\":\"up\""); i++) {
            try { st = call("GET", api + "/api/status", null)[1]; } catch (Exception e) { st = ""; }
            if (!st.contains("\"frontend\":\"up\"")) Thread.sleep(1000);
        }
        check(st.contains("\"frontend\":\"up\""), "status " + st);

        String pw = randomPassword();
        String[] r = call("POST", api + "/api/account/register", "{\"username\":\"" + name + "\",\"password\":\"" + pw + "\"}");
        check(r[1].startsWith("{\"ok\":true"), "register " + name + " -> HTTP " + r[0] + " " + r[1]);
        r = call("POST", api + "/api/account/login", "{\"username\":\"" + name + "\",\"password\":\"" + pw + "\"}");
        check(r[1].startsWith("{\"ok\":true") && r[1].contains("\"characters\":[]") && r[1].contains("\"canCreate\":true"),
                "web login of the new account: no characters, may create -> " + r[1]);
        if (gm != null) {
            setAccess(gm, name, 16);
            Thread.sleep(2500);   // the Frontend re-reads the accounts file when it changes
        }

        EconomyTest.C c = enter(name, pw, 0);
        check(c != null && c.characterId > 0, "new character created and in the world (M=" + (c == null ? -1 : c.characterId) + ")");
        if (c == null) { done(); return; }
        check(c.objs.size() > 0, "world objects announced around the spawn point: " + c.objs.size() + " " + histogram(c));
        if (gm != null) {
            EconomyTest.equip(c, "r_Gold:500;r_Wood Axe:1");
            EconomyTest.hold(c, 4000);
            EconomyTest.teleport(c, vendor);
            EconomyTest.hold(c, 6000);
            ByteArrayOutputStream cap = new ByteArrayOutputStream();
            PrintStream old = EconomyTest.out;
            EconomyTest.out = new PrintStream(new Tee(cap, old), true);
            try { EconomyTest.shop(c, "r_Hammer", "r_Wood Axe"); } finally { EconomyTest.out.flush(); EconomyTest.out = old; }
            String shop = cap.toString("UTF-8");
            check(shop.contains("shop rows") && !shop.contains("no vendor object"), "vendor '" + EconomyTest.vendorName + "' opens its shop");
            check(Pattern.compile("BUY: answer .*PASS").matcher(shop).find(), "buy r_Hammer for gold");
            check(Pattern.compile("SELL: answer .*PASS").matcher(shop).find(), "sell r_Wood Axe for gold");
            int before = c.objs.size();
            EconomyTest.teleport(c, field);
            EconomyTest.hold(c, 25000);
            System.out.println(EconomyTest.ts() + " field spawn: " + (c.objs.size() - before) + " new objects, " + histogram(c));
            before = c.objs.size();
            EconomyTest.teleport(c, dungeon);
            EconomyTest.hold(c, 25000);
            System.out.println(EconomyTest.ts() + " dungeon spawn: " + (c.objs.size() - before) + " new objects, " + histogram(c));
            check(!c.closed, "still connected after the vendor, field and dungeon visits (monsters: see the AI host's spawnhealth line)");
        }
        EconomyTest.hold(c, holdMs);
        check(!c.closed, "still connected after " + holdMs / 1000 + " s in the world at [" + c.x + ", " + c.y + ", " + c.z + "]");
        c.login.c.close();
        c.closed = true;
        done();
    }

    static void done() {
        System.out.println("WIPEVERIFY: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static String histogram(EconomyTest.C c) {
        Map<Integer, Integer> h = new TreeMap<Integer, Integer>();
        for (EconomyTest.Obj o : c.objs.values()) { Integer n = h.get(o.type); h.put(o.type, n == null ? 1 : n + 1); }
        return "types " + h;
    }

    /** EconomyTest.enter with the account's own password (EconomyTest logs in with the test stacks' shared one). */
    static EconomyTest.C enter(String account, String pw, int lobbyM) throws Exception {
        for (int t = 0; t < 20; t++) {
            EconomyTest.C c = new EconomyTest.C();
            c.account = account;
            c.lobbyM = lobbyM;
            if (enter0(c, pw)) return c;
            if (c.login != null && c.login.c != null) c.login.c.close();
            String f = c.login == null ? null : c.login.fatal;
            if (f != null && !f.contains("already connected")) { System.out.println("login refused: " + f); return null; }
            Thread.sleep(5000);
        }
        return null;
    }

    static boolean enter0(EconomyTest.C c, String pw) throws Exception {
        Msgs msgs = EconomyTest.msgs;
        PrintStream out = System.out;
        c.login = SelfTest.login(EconomyTest.port, c.account, pw, c.lobbyM);
        if (c.login.resp == null) { out.println(c.account + ": no 2008 (fatal " + c.login.fatal + ")"); return false; }
        c.login.c.s.setSoTimeout(5);
        c.node = c.login.resp.clientNodeId;
        c.serverNode = c.login.resp.value34;
        int s = c.serverNode;
        c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
        dfhost.net.SelfTest.SimClient sc = c.login.c;
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna, "gQ", c.lobbyM == 0 ? 0L : Guid.make(0, c.lobbyM, 0));
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        if (c.lobbyM == 0) {
            Random rnd = new Random();
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
            msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(rnd), SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            Record ak = EconomyTest.await(c, Msgs.P_AKJ, 90000);
            if (ak == null) { out.println(c.account + ": no 263 akj; got " + c.got); return false; }
            long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
            c.characterId = Guid.os(gq);
            out.println(EconomyTest.ts() + " " + c.account + ": character created, 263 akj gQ " + Guid.str(gq));
            Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna2, "gQ", gq);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
            Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
            msgs.set(khi, "M", c.characterId);
            sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        } else {
            c.characterId = c.lobbyM;
        }
        Record ibs = EconomyTest.await(c, EconomyTest.P_IBS, 90000);
        if (ibs == null) { out.println(c.account + ": no 11035 ibs; got " + c.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = EconomyTest.await(c, 50, 30000);
        if (dfu == null) { out.println(c.account + ": no 11027 dfu; got " + c.got); return false; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("%s %s: node%d M=%d server node %d spawn [%.1f,%.1f,%.1f]", EconomyTest.ts(), c.account, c.node, c.characterId, c.serverNode, aCl.x, aCl.y, aCl.z));
        EconomyTest.hold(c, 4000);
        out.println(EconomyTest.ts() + "   player object " + Guid.str(c.playerObj) + ", " + c.objs.size() + " objects announced");
        return true;
    }

    // ------------------------------------------------------------------ accounts file

    static void setAccess(File f, String name, int level) throws Exception {
        AccountStore st = new AccountStore(f, 0);
        AccountStore.Account a = st.get(name);
        if (a == null) { System.out.println("no such account: " + name); System.exit(1); }
        int old = a.accessLevel;
        a.accessLevel = level;
        st.save();
        System.out.println("access level of " + name + ": " + old + " -> " + new AccountStore(f, 0).get(name).accessLevel + " (" + f + ")");
    }

    static void list(File f) throws Exception {
        AccountStore st = new AccountStore(f, 0);
        for (AccountStore.Account a : st.all()) System.out.println(a.name + " id=" + a.accountId + " access=" + a.accessLevel + " characters=" + a.characters());
        System.out.println(st.size() + " account(s)");
    }

    /**
     * Storage objects per persistence category (the key's top 16 bits: 50 PSO, 51/52 clan, 53 city, 54 character, 58 spawnable,
     * 60 titles, 61 skill extensions, 64 local storage / house safe, 66 player village) of a COPY of storage/objects.dat, plus the
     * row count of every sql/*.tsv table. Read-only.
     */
    static void census(File dbgate) throws Exception {
        File dat = new File(dbgate, "storage/objects.dat");
        Map<Integer, Integer> cat = new TreeMap<Integer, Integer>();
        int total = 0;
        if (dat.isFile()) {
            File tmp = File.createTempFile("wipecensus", ".dat");
            tmp.deleteOnExit();
            java.io.FileOutputStream o = new java.io.FileOutputStream(tmp);
            FileInputStream in = new FileInputStream(dat);
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            in.close();
            o.close();
            dfhost.dbgate.ObjectStore st = new dfhost.dbgate.ObjectStore(tmp);
            for (Long k : st.range(0L, -1L)) { int c = Guid.node(k); Integer v = cat.get(c); cat.put(c, v == null ? 1 : v + 1); total++; }
            st.close();
            tmp.delete();
        }
        System.out.println("census storage: " + total + " object(s), by category " + cat + (dat.isFile() ? "" : " (no objects.dat)"));
        File[] tsv = new File(dbgate, "sql").listFiles();
        StringBuilder sb = new StringBuilder();
        if (tsv != null) {
            java.util.Arrays.sort(tsv);
            for (File f : tsv) {
                if (!f.getName().endsWith(".tsv")) continue;
                int rows = 0;
                for (String l : read(f).split("\n")) if (l.length() > 0 && !l.startsWith("#")) rows++;
                sb.append(' ').append(f.getName().replace(".tsv", "")).append('=').append(rows);
            }
        }
        System.out.println("census sql rows:" + (sb.length() == 0 ? " (no tables)" : sb.toString()));
    }

    // ------------------------------------------------------------------ helpers

    static void loadTrees(File dfdata) throws Exception {
        Pattern p = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"");
        Matcher m = p.matcher(read(new File(dfdata, "xml-files/gamelogicinfo/resourcetree.xml")));
        while (m.find()) { int id = Integer.parseInt(m.group(2)); EconomyTest.resIds.put(m.group(1), id); EconomyTest.resNames.put(id, m.group(1)); }
        m = p.matcher(read(new File(dfdata, "xml-files/gamelogicinfo/skilltree.xml")));
        while (m.find()) EconomyTest.skillIds.put(m.group(1), Integer.parseInt(m.group(2)));
    }

    static String read(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } } finally { in.close(); }
        return new String(b, "UTF-8");
    }

    static String randomPassword() {
        SecureRandom r = new SecureRandom();
        String a = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20; i++) sb.append(a.charAt(r.nextInt(a.length())));
        return sb.toString();
    }

    /** The servers' certificates are self-signed; this tool only ever talks to the loopback address. */
    static void trustLoopback() throws Exception {
        TrustManager[] tm = {new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String a) { }
            public void checkServerTrusted(X509Certificate[] c, String a) { }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tm, new SecureRandom());
        HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());
        HttpsURLConnection.setDefaultHostnameVerifier(new HostnameVerifier() {
            public boolean verify(String h, SSLSession s) { return "127.0.0.1".equals(h) || "localhost".equals(h); }
        });
    }

    static String[] call(String method, String url, String json) throws Exception {
        String host = new URL(url).getHost();
        if (!host.equals("127.0.0.1") && !host.equals("localhost")) throw new IllegalArgumentException("loopback only: " + url);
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

    static final class Tee extends OutputStream {
        final OutputStream a, b;
        Tee(OutputStream a, OutputStream b) { this.a = a; this.b = b; }
        public void write(int x) throws java.io.IOException { a.write(x); b.write(x); }
        public void write(byte[] x, int o, int n) throws java.io.IOException { a.write(x, o, n); b.write(x, o, n); }
        public void flush() throws java.io.IOException { a.flush(); b.flush(); }
    }
}
