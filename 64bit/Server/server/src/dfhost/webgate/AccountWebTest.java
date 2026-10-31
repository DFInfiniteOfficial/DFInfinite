package dfhost.webgate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import dfhost.frontend.AccountStore;
import dfhost.net.Handshake;

/**
 * [account system 2026-10-21] Headless unit test of {@link AccountWeb}: input validation, hashing compatibility with the
 * Frontend's handshake, rate limits, characters from login_characters.tsv, status / news, patch path safety and Range, and the
 * HTTP layer on an ephemeral 127.0.0.1 port (no live file or port touched). Exit code 0 = all OK.
 * <pre>java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.webgate.AccountWebTest</pre>
 */
public final class AccountWebTest {

    private static int failures = 0, passes = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (ok) {
            passes++;
        } else {
            failures++;
        }
    }

    static void write(File f, String text) throws IOException {
        f.getParentFile().mkdirs();
        OutputStream o = new FileOutputStream(f);
        o.write(text.getBytes("UTF-8"));
        o.close();
    }

    public static void main(String[] args) throws Exception {
        // ---- validation
        check(AccountWeb.checkUsername("Coronn_7") == null, "username Coronn_7 ok");
        check(AccountWeb.checkUsername("ab") != null && AccountWeb.checkUsername("abcdefghijklmnopq") != null,
                "usernames of 2 and 17 characters refused");
        check(AccountWeb.checkUsername("bad name") != null && AccountWeb.checkUsername("b\u00e4d") != null
                && AccountWeb.checkUsername("a.b.c") != null && AccountWeb.checkUsername(null) != null,
                "space, non-ASCII, dot, null refused");
        check(AccountWeb.checkUsername("Admin") != null && AccountWeb.checkUsername("account12") != null,
                "reserved names (admin, dbgate placeholder account12) refused");
        check(AccountWeb.checkPassword("abcdefgh", "bob") == null && AccountWeb.checkPassword("abcdefg", "bob") != null,
                "password: 8 ok, 7 refused");
        check(AccountWeb.checkPassword("Pass word!#$%", "bob") == null, "spaces and symbols allowed");
        check(AccountWeb.checkPassword("p\u00e4sswort1", "bob") != null && AccountWeb.checkPassword("pass\tword1", "bob") != null,
                "non-ASCII and control characters refused");
        check(AccountWeb.checkPassword(repeat('x', 65), "bob") != null && AccountWeb.checkPassword("Bobbobbob", "bobbobbob") != null,
                "65 characters and password == username refused");
        check(AccountWeb.checkEmail("", false) == null && AccountWeb.checkEmail("", true) != null
                && AccountWeb.checkEmail("a@b.co", false) == null && AccountWeb.checkEmail("a@b", false) != null
                && AccountWeb.checkEmail("<x>@y.z", false) != null, "e-mail rules");

        // ---- JSON
        Object j = Json.parse(" {\"a\":\"x\\u00e9\\n\",\"n\":5,\"d\":1.5,\"t\":true,\"z\":null,\"l\":[1,\"2\",{}]} ");
        check(j instanceof Map && "x\u00e9\n".equals(((Map<?, ?>) j).get("a")) && Long.valueOf(5).equals(((Map<?, ?>) j).get("n"))
                && ((List<?>) ((Map<?, ?>) j).get("l")).size() == 3, "JSON parse");
        boolean bad = 0 == 0;
        for (String s : new String[] {"{", "{\"a\":}", "[1,]", "{\"a\":1}x", "\"\u0001\"", "{a:1}"}) {
            try {
                Json.parse(s);
                bad = false;
            } catch (IllegalArgumentException e) {
                // expected
            }
        }
        check(bad, "malformed JSON rejected");
        check(Json.write(Json.obj("s", "<b>\"q\"\\", "n", 3L)).equals("{\"s\":\"\\u003cb\\u003e\\\"q\\\"\\\\\",\"n\":3}"),
                "JSON write escapes quotes, backslash and < >");

        // ---- rate limiter (fake clock)
        AccountWeb.RateLimiter rl = new AccountWeb.RateLimiter(5, 60000);
        int okc = 0;
        for (int i = 0; i < 6; i++) {
            okc += rl.tryAcquire("1.2.3.4", 1000 + i) ? 1 : 0;
        }
        check(okc == 5, "5 per minute: the 6th is refused");
        check(rl.tryAcquire("5.6.7.8", 1010), "another IP is not affected");
        check(!rl.tryAcquire("1.2.3.4", 60999) && rl.tryAcquire("1.2.3.4", 61001), "the window slides: free again after 60 s");

        // ---- an AccountWeb on temp files
        File dir = new File(System.getProperty("java.io.tmpdir"), "accttest2_web_" + System.currentTimeMillis());
        File acc = new File(dir, "accounts.properties");
        write(acc, "nextAccountId=2\naccount.tester.id=1\naccount.tester.characters=50000\naccount.tester.accessLevel=16\n");
        write(new File(dir, "dbgate/sql/login_characters.tsv"), "#table\tlogin_characters\n#cols\tAccountID:INT\tGameID:INT\tWorldID:INT"
                + "\tCharacterID:INT\tFirstName:STRING\tLastName:STRING\tRace:INT\tGender:INT\tLastUpdate:STRING\tEnabled:INT\n"
                + "1\t0\t0\t50000\tCoronn\tFrostrow\t3\t1\t2026-10-20 21:26:13\t1\n"
                + "2\t0\t0\t50010\tNew\tHero\t1\t1\t\\N\t1\n"
                + "2\t0\t0\t50011\tGone\tAway\t1\t1\t\\N\t2\n");
        write(new File(dir, "news.json"), "{\"motd\":\"Welcome!\",\"items\":[{\"date\":\"2026-10-21\",\"title\":\"Hi\",\"body\":\"First\"},"
                + "{\"date\":20261022,\"title\":\"N\"},\"junk\"]}");
        File status = new File(dir, "frontend_status.properties");
        write(status, "online=3\ntime=" + System.currentTimeMillis() + "\nup=true\nintervalMs=10000\n");
        AccountWeb.Options o = new AccountWeb.Options();
        o.accounts = acc;
        o.dbgateDir = new File(dir, "dbgate");
        o.statusFile = status;
        o.newsFile = new File(dir, "news.json");
        o.patchRoot = new File(dir, "patch");
        o.sharedPassword = "testpass";
        o.version = null;
        write(new File(dir, "patch/manifest.json"), "{\"format\":1,\"version\":\"1048-test\",\"files\":{\"Build/All/blob.bin\":{\"size\":100000}}}");
        byte[] blob = new byte[100000];
        for (int i = 0; i < blob.length; i++) {
            blob[i] = (byte) (i * 7);
        }
        new File(dir, "patch/files/Build/All").mkdirs();
        FileOutputStream bo = new FileOutputStream(new File(dir, "patch/files/Build/All/blob.bin"));
        bo.write(blob);
        bo.close();
        write(new File(dir, "secret.txt"), "outside the patch root");
        final StringBuilder logged = new StringBuilder();
        AccountWeb w = new AccountWeb(o, new AccountStore.Log() {
            public void log(String msg) {
                synchronized (logged) {
                    logged.append(msg).append('\n');
                }
            }
        });
        AccountStore frontend = new AccountStore(acc, 0);   // what the Frontend holds

        AccountWeb.Result r = w.register("9.9.9.1", "NewHero", "Sup3r secret", "hero@example.com");
        check(r.ok() && "NewHero".equals(r.body.get("account")), "register NewHero");
        AccountStore.Account fa = frontend.get("NewHero");
        check(fa != null && fa.accountId == 2, "the Frontend's store sees NewHero (account 2) without a restart");
        check(fa != null && Handshake.secretFromPassword("Sup3r secret").equals(fa.secret),
                "registered secret == Handshake.secretFromPassword (the game handshake will accept the password)");
        check(fa != null && fa.verifyPassword("Sup3r secret") && fa.salt.length() == 32 && fa.passwordHash.length() == 64,
                "salted SHA-256 hash in AccountStore's format");
        check(fa != null && "hero@example.com".equals(fa.extra("email")) && fa.extra("created") != null, "e-mail and date kept");
        check(!w.register("9.9.9.1", "newhero", "Sup3r secret", "").ok(), "same name in another case refused");
        check(!w.register("9.9.9.1", "x", "Sup3r secret", "").ok(), "bad name refused");
        check(!w.register("9.9.9.1", "Shorty", "short", "").ok(), "short password refused");
        check(!w.register("9.9.9.1", "bad name!", "Sup3r secret", "").ok(), "name with a space refused");
        AccountWeb.Result lim = w.register("9.9.9.1", "Another1", "Sup3r secret", "");
        check(lim.limited && !lim.ok() && !w.store().all().toString().contains("Another1"),
                "6th registration from one IP in a minute: 429, nothing created");
        check(w.register("9.9.9.2", "Another1", "Sup3r secret", "").ok(), "another IP can still register");

        AccountWeb.Result l = w.login("8.8.8.1", "newhero", "Sup3r secret");
        check(l.ok() && "NewHero".equals(l.body.get("account")), "login (any case) returns the canonical account name");
        String chars = Json.write(l.body.get("characters"));
        check(chars.equals("[{\"id\":50010,\"name\":\"New Hero\"}]"), "characters from login_characters (deleted 50011 left out): " + chars);
        AccountWeb.Result lt = w.login("8.8.8.1", "tester", "testpass");
        check(lt.ok() && Json.write(lt.body.get("characters")).equals("[{\"id\":50000,\"name\":\"Coronn Frostrow\"}]"),
                "tester (no own password) logs in with the shared password; character name from the dbgate");
        // [multi-character 2026-10-23] the limit travels with the login answer
        check(Long.valueOf(4).equals(lt.body.get("maxCharacters")) && Boolean.TRUE.equals(lt.body.get("canCreate")),
                "login answer: maxCharacters 4 (default), canCreate true with 1 character");
        System.setProperty("dfhost.maxCharactersPerAccount", "1");
        AccountWeb.Result lt1 = w.login("8.8.8.9", "tester", "testpass");
        check(Long.valueOf(1).equals(lt1.body.get("maxCharacters")) && Boolean.FALSE.equals(lt1.body.get("canCreate")),
                "limit 1: canCreate false with 1 character");
        System.setProperty("dfhost.maxCharactersPerAccount", "0");
        AccountWeb.Result lt0 = w.login("8.8.8.9", "tester", "testpass");
        check(Long.valueOf(0).equals(lt0.body.get("maxCharacters")) && Boolean.TRUE.equals(lt0.body.get("canCreate")),
                "limit 0 = none: canCreate true");
        System.clearProperty("dfhost.maxCharactersPerAccount");
        AccountWeb.Result bad1 = w.login("8.8.8.1", "NewHero", "wrong pass");
        AccountWeb.Result bad2 = w.login("8.8.8.1", "nobody_here", "Sup3r secret");
        check(!bad1.ok() && !bad2.ok() && bad1.error().equals(bad2.error()) && bad1.error().equals(AccountWeb.GENERIC_LOGIN),
                "wrong password and unknown user give the same generic error");
        check(!w.login("8.8.8.1", "tester", "wrongwrong").ok(), "tester with a wrong shared password refused");
        AccountWeb.Result bad3 = w.login("8.8.8.1", "NewHero", "Sup3r secret");
        check(bad3.limited && !bad3.ok(), "6th login call from one IP in a minute: 429");
        synchronized (logged) {
            check(logged.indexOf("Sup3r") < 0 && logged.indexOf("testpass") < 0, "no password in the log");
        }

        // per-account failure lock: [audit3 L1-29] per (name, address); a much higher limit per name from all addresses
        for (int i = 0; i < 10; i++) {
            w.login("7.7.7." + i, "NewHero", "guess" + i + "xx");
        }
        check(w.login("7.7.8.1", "NewHero", "Sup3r secret").ok(),
                "10 failures for one name from 10 other addresses do not lock the owner out (audit3 L1-29)");
        long now29 = System.currentTimeMillis();
        for (int i = 0; i < 10; i++) {
            w.accountFail.record(AccountWeb.failKey("newhero", "7.7.9.1"), now29);   // 10 failures from ONE address
        }
        check(!w.login("7.7.9.1", "NewHero", "Sup3r secret").ok(), "10 failures from one address lock that address out of the name");
        check(w.login("7.7.9.2", "NewHero", "Sup3r secret").ok(), "... but not the owner on another address (audit3 L1-29)");
        check(w.login("7.7.9.3", "tester", "testpass").ok(), "other accounts are not affected");
        for (int i = 0; i < 50; i++) {
            w.accountFailAll.record("newhero", now29);
        }
        check(!w.login("7.7.9.4", "NewHero", "Sup3r secret").ok(), "50 failures of one name from all addresses lock it (any address)");
        // IPv6: one /64 is one limit key
        check(AccountWeb.limitKey("2001:db8:1:2:3:4:5:6").equals(AccountWeb.limitKey("2001:db8:1:2:ffff:0:0:1"))
                && !AccountWeb.limitKey("2001:db8:1:2::1").equals(AccountWeb.limitKey("2001:db8:1:3::1"))
                && AccountWeb.limitKey("9.9.9.1").equals("9.9.9.1") && !AccountWeb.limitKey("9.9.9.1").equals(AccountWeb.limitKey("9.9.9.2")),
                "limit keys: IPv6 by /64, IPv4 by address: " + AccountWeb.limitKey("2001:db8:1:2:3:4:5:6"));
        int v6ok = 0;
        for (int i = 1; i <= 7; i++) {
            v6ok += w.login("2001:db8:7:7::" + i, "nobody_here", "whatever1").limited ? 0 : 1;
        }
        check(v6ok == 5, "7 logins from 7 addresses of one IPv6 /64 in a minute: 5 answered, 2 rate-limited (" + v6ok + ")");
        // [audit3 L1-35] look-alike / non-ASCII names never authenticate (U+017F long s matches 's' in equalsIgnoreCase)
        check("te\u017fter".equalsIgnoreCase("tester") && !w.login("7.7.9.5", "te\u017fter", "testpass").ok(),
                "non-ASCII look-alike of tester refused on the web (audit3 L1-35)");
        // [audit3 L1-34] the shared password logs in an account without its own password, but never sets one
        AccountWeb.Result spc = w.changePassword("6.6.5.1", "tester", "testpass", "Mine now 123");
        check(!spc.ok() && AccountWeb.SHARED_NO_CHANGE.equals(spc.error()) && !frontend.get("tester").hasPassword(),
                "password change after a shared-password match refused; tester still has no own password (audit3 L1-34)");

        // password change -> the Frontend store has the new secret
        AccountWeb.Result pc = w.changePassword("6.6.6.1", "Another1", "Sup3r secret", "N3w password");
        AccountStore.Account an = frontend.get("Another1");
        check(pc.ok() && an != null && Handshake.secretFromPassword("N3w password").equals(an.secret) && an.verifyPassword("N3w password"),
                "password change reaches the Frontend's store (new wire secret)");
        check(!w.changePassword("6.6.6.1", "Another1", "Sup3r secret", "N3w password2").ok(), "old password no longer works");
        check(!w.changePassword("6.6.6.1", "Another1", "N3w password", "short").ok(), "new password is validated");

        // [audit3 L1-29] the global registration quota counts created accounts only (a taken name does not use it up)
        AccountWeb.Options oq = new AccountWeb.Options();
        oq.accounts = acc;
        oq.dbgateDir = o.dbgateDir;
        oq.statusFile = status;
        oq.newsFile = o.newsFile;
        oq.registerPerHour = 1;
        AccountWeb wq = new AccountWeb(oq, new AccountStore.Log() {
            public void log(String msg) {
            }
        });
        boolean taken = true;
        for (int i = 0; i < 3; i++) {
            AccountWeb.Result t = wq.register("9.8.7." + i, "NewHero", "Sup3r secret", "");
            taken &= !t.ok() && !t.limited && "That username is taken.".equals(t.error());
        }
        check(taken, "3 registrations of a taken name: 'taken' each time, never the quota");
        check(wq.register("9.8.8.1", "Quota1", "Sup3r secret", "").ok(), "quota 1/h: the first new account is still created");
        AccountWeb.Result q2 = wq.register("9.8.8.2", "Quota2", "Sup3r secret", "");
        check(!q2.ok() && q2.limited, "quota 1/h: the second new account hits the global limit");

        // ---- status / news / version
        Map<String, Object> st = w.status();
        check(Long.valueOf(3).equals(st.get("online")) && "up".equals(st.get("frontend")) && "Welcome!".equals(st.get("motd"))
                && "1048-test".equals(st.get("version")) && "Darkfall Infinite".equals(st.get("name")),
                "status: online 3 from a fresh status file, motd from news.json, version from the manifest: " + Json.write(st));
        write(status, "online=3\ntime=" + (System.currentTimeMillis() - 120000) + "\nup=true\nintervalMs=10000\n");
        st = w.status();
        check(Long.valueOf(0).equals(st.get("online")) && "down".equals(st.get("frontend")), "stale status file -> online 0, down");
        String news = Json.write(w.news().items);
        check(news.equals("[{\"date\":\"2026-10-21\",\"title\":\"Hi\",\"body\":\"First\"},{\"date\":\"20261022\",\"title\":\"N\",\"body\":\"\"}]"),
                "news items normalised: " + news);

        // ---- patch path safety and ranges
        File base = new File(dir, "patch/files");
        check(AccountWeb.safeResolve(base, "Build/All/blob.bin") != null, "safe path resolves");
        String[] evil = {"../secret.txt", "Build/../../secret.txt", "..", "a//b", "/etc/passwd", "C:/Windows/win.ini",
                "Build\\All\\blob.bin", "Build/./All/blob.bin", "Build/All/blob.bin.", "a\u0000b", ""};
        boolean allNull = true;
        for (String e : evil) {
            allNull &= AccountWeb.safeResolve(base, e) == null;
        }
        check(allNull, "traversal / absolute / backslash / drive / dot / NUL paths refused");
        long[] rg = AccountWeb.parseRange("bytes=10-19", 100);
        check(rg != null && rg[0] == 10 && rg[1] == 19, "range a-b");
        rg = AccountWeb.parseRange("bytes=-10", 100);
        check(rg != null && rg[0] == 90 && rg[1] == 99, "suffix range");
        rg = AccountWeb.parseRange("bytes=90-", 100);
        check(rg != null && rg[0] == 90 && rg[1] == 99, "open range");
        check(AccountWeb.parseRange("bytes=100-200", 100).length == 1 && AccountWeb.parseRange("bytes=x", 100).length == 1,
                "unsatisfiable / malformed range");
        check(AccountWeb.parseRange(null, 100) == null, "no Range header -> whole file");

        // ---- HTTP layer on an ephemeral port
        final AccountWeb fw = w;
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        srv.createContext("/", new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                try {
                    if (AccountWeb.handles(x.getRequestURI().getPath())) {
                        fw.serve(x);
                    } else {
                        x.sendResponseHeaders(404, -1);
                    }
                } finally {
                    x.close();
                }
            }
        });
        srv.start();
        String b = "http://127.0.0.1:" + srv.getAddress().getPort();
        Http h = get(b + "/api/status", null);
        check(h.code == 200 && h.body.startsWith("{\"ok\":true,\"name\":\"Darkfall Infinite\"") && h.type.startsWith("application/json"),
                "GET /api/status: " + h.body);
        h = get(b + "/api/news", null);
        check(h.code == 200 && h.body.contains("\"title\":\"Hi\""), "GET /api/news");
        h = post(b + "/api/account/register", "application/json", "{\"username\":\"HttpUser\",\"password\":\"httppass1\",\"email\":\"\"}");
        check(h.code == 200 && h.body.equals("{\"ok\":true,\"account\":\"HttpUser\"}"), "POST register over HTTP: " + h.body);
        h = post(b + "/api/account/login", "application/json", "{\"username\":\"HttpUser\",\"password\":\"httppass1\"}");
        check(h.code == 200 && h.body.equals("{\"ok\":true,\"account\":\"HttpUser\",\"characters\":[],\"maxCharacters\":4,\"canCreate\":true}"), "POST login over HTTP: " + h.body);
        h = post(b + "/api/account/login", "application/json", "{not json");
        check(h.code == 400 && h.body.contains("\"ok\":false"), "malformed JSON -> 400 with ok:false");
        h = get(b + "/api/account/login", null);
        check(h.code == 405, "GET on a POST call -> 405");
        h = post(b + "/api/account/login", "application/json", "{\"username\":\"" + repeat('a', 20000) + "\"}");
        check(h.code == 413, "body over 16 KB -> 413");
        h = get(b + "/register", null);
        check(h.code == 200 && h.type.startsWith("text/html") && h.body.contains("name='username'") && h.body.contains("/style.css?v=")
                && h.body.contains("DARKFALL"), "GET /register renders the themed form");
        h = post(b + "/register", "application/x-www-form-urlencoded", "username=FormUser&password=formpass1&confirm=formpass1&email=");
        check(h.code == 200 && h.body.contains("Account FormUser created"), "POST /register form creates the account");
        h = post(b + "/register", "application/x-www-form-urlencoded", "username=Form%3Cb%3E&password=formpass1&confirm=formpass1");
        check(h.body.contains("b-err") && !h.body.contains("Form<b>"), "invalid name: error banner, input escaped");
        h = post(b + "/account", "application/x-www-form-urlencoded", "username=FormUser&password=formpass1&newPassword=formpass2&confirm=formpass2");
        check(h.code == 200 && h.body.contains("Password changed for FormUser") && frontend.get("FormUser").verifyPassword("formpass2"),
                "POST /account changes the password");
        h = get(b + "/patch/manifest.json", null);
        check(h.code == 200 && h.body.contains("1048-test") && h.type.startsWith("application/json"), "GET /patch/manifest.json");
        Http part = get(b + "/patch/files/Build/All/blob.bin", "bytes=1000-1999");
        boolean same = part.code == 206 && part.raw.length == 1000 && "bytes 1000-1999/100000".equals(part.contentRange);
        for (int i = 0; same && i < 1000; i++) {
            same = part.raw[i] == blob[1000 + i];
        }
        check(same, "Range request -> 206 with the right 1000 bytes");
        Http whole = get(b + "/patch/files/Build/All/blob.bin", null);
        check(whole.code == 200 && whole.raw.length == 100000, "whole file -> 200, 100000 bytes");
        check(get(b + "/patch/files/Build/All/blob.bin", "bytes=200000-").code == 416, "range past the end -> 416");
        check(get(b + "/patch/files/../secret.txt", null).code == 404 && get(b + "/patch/files/%2e%2e/secret.txt", null).code == 404
                && get(b + "/patch/files/Build%5cAll%5cblob.bin", null).code == 404, "traversal over HTTP -> 404");
        check(get(b + "/patch/files/../../patch/manifest.json", null).code == 404, "traversal (2) over HTTP -> 404");
        new File(dir, "patch/files/Build/All/unlisted.txt").getParentFile().mkdirs();
        write(new File(dir, "patch/files/Build/All/unlisted.txt"), "not in the manifest");
        check(get(b + "/patch/files/Build/All/unlisted.txt", null).code == 404, "file under the files root but NOT in the manifest -> 404");
        srv.stop(0);

        // patch root not configured -> clean 404
        AccountWeb.Options o2 = new AccountWeb.Options();
        o2.accounts = acc;
        o2.statusFile = null;
        o2.newsFile = null;
        o2.patchRoot = null;
        final AccountWeb w2 = new AccountWeb(o2, null);
        HttpServer srv2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        srv2.createContext("/", new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                try {
                    w2.serve(x);
                } finally {
                    x.close();
                }
            }
        });
        srv2.start();
        String b2 = "http://127.0.0.1:" + srv2.getAddress().getPort();
        Http nf = get(b2 + "/patch/manifest.json", null);
        check(nf.code == 404 && nf.body.contains("not configured"), "no patch root -> 404 'not configured'");
        Http st2 = get(b2 + "/api/status", null);
        check(st2.body.contains("\"online\":0") && st2.body.contains("\"version\":\"1048\""), "no status file / manifest -> online 0, version 1048");
        srv2.stop(0);

        System.out.println(failures == 0 ? "ALL OK (" + passes + " checks)" : failures + " FAILED, " + passes + " passed");
        System.exit(failures == 0 ? 0 : 1);
    }

    static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            b.append(c);
        }
        return b.toString();
    }

    static final class Http {
        int code;
        String body = "", type = "", contentRange;
        byte[] raw = new byte[0];
    }

    static Http get(String url, String range) throws IOException {
        return call("GET", url, null, null, range);
    }

    static Http post(String url, String type, String body) throws IOException {
        return call("POST", url, type, body, null);
    }

    static Http call(String method, String url, String type, String body, String range) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(5000);
        c.setReadTimeout(10000);
        if (range != null) {
            c.setRequestProperty("Range", range);
        }
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", type);
            OutputStream o = c.getOutputStream();
            try {
                o.write(body.getBytes("UTF-8"));
            } catch (IOException e) {
                // the server may answer 413 before reading everything
            }
            try {
                o.close();
            } catch (IOException e) {
                // ignore
            }
        }
        Http h = new Http();
        h.code = c.getResponseCode();
        h.type = c.getContentType() == null ? "" : c.getContentType();
        h.contentRange = c.getHeaderField("Content-Range");
        InputStream in = h.code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
            h.raw = bo.toByteArray();
            h.body = new String(h.raw, "UTF-8");
        }
        return h;
    }
}
