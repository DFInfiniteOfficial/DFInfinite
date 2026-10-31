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
import java.security.cert.X509Certificate;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/**
 * [release 2026-10-21] HTTPS-only passwords on the web gate: with https= set, the account API and the account pages refuse plain
 * HTTP without reading the body, while status / news / patch stay on HTTP; the same calls work over HTTPS; the certificate's
 * SHA-256 equals what {@link ClanWebHost#loadTls} reports (what launchers pin); passwordFile= is read.
 * Private temp files and ephemeral 127.0.0.1 ports only.
 * <pre>java -cp "classes;test1048.jar" dfhost.webgate.AccountTlsTest &lt;keystore.p12&gt; &lt;keystore password file&gt;</pre>
 * Without arguments only the plain-HTTP half runs.
 */
public final class AccountTlsTest {

    private static int failures = 0, passes = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (ok) {
            passes++;
        } else {
            failures++;
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = File.createTempFile("accttls", "");
        dir.delete();
        dir.mkdirs();
        File acc = new File(dir, "accounts.properties");
        File pwf = new File(dir, "shared.txt");
        write(pwf, "﻿sharedSecret123\r\nsecond line ignored\r\n");
        File pr = new File(dir, "patchroot");
        pr.mkdirs();
        write(new File(pr, "manifest.json"), "{\"format\":1,\"version\":\"t1\",\"files\":{}}");

        java.util.Map<String, String> a = new java.util.HashMap<String, String>();
        a.put("accounts", acc.getPath());
        a.put("passwordFile", pwf.getPath());
        a.put("statusFile", new File(dir, "nostatus").getPath());
        a.put("news", new File(dir, "nonews.json").getPath());
        a.put("patchRoot", pr.getPath());
        a.put("https", "1");      // only the number matters for the refusal; replaced below by the real port
        AccountWeb.Options o = AccountWeb.Options.from(a);
        check("sharedSecret123".equals(o.sharedPassword), "passwordFile= read (BOM, CRLF, first line only)");
        check(o.httpsPort == 1 && o.secureAccountsOnly, "https= sets the port, passwords https-only by default");

        String fp = null;
        SSLContext tls = null;
        if (args.length >= 2) {
            StringBuilder b = new StringBuilder();
            tls = ClanWebHost.loadTls(new File(args[0]), AccountWeb.Options.readSecret(new File(args[1])).toCharArray(), b);
            fp = b.toString();
            check(fp.matches("[0-9A-F]{64}"), "certificate fingerprint " + fp);
        }

        HttpServer plain = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        HttpsServer secure = null;
        int httpsPort = 0;
        if (tls != null) {
            secure = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
            final SSLContext ctx = tls;
            secure.setHttpsConfigurator(new HttpsConfigurator(ctx));
            httpsPort = secure.getAddress().getPort();
        }
        o.httpsPort = httpsPort > 0 ? httpsPort : 44443;
        o.tlsFingerprint = fp;
        final AccountWeb w = new AccountWeb(o, null);
        HttpHandler h = new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                if (AccountWeb.handles(x.getRequestURI().getPath())) {
                    w.serve(x);
                } else {
                    AccountWeb.plain(x, 200, "clan page");
                }
            }
        };
        plain.createContext("/", h);
        plain.start();
        if (secure != null) {
            secure.createContext("/", h);
            secure.start();
        }
        String base = "http://127.0.0.1:" + plain.getAddress().getPort();
        try {
            Resp r = call(base + "/api/account/register", "POST", "{\"username\":\"plainuser\",\"password\":\"password123\"}", "127.0.0.1:" + plain.getAddress().getPort());
            check(r.code == 403 && r.body.contains("\"ok\":false") && r.body.contains("\"https\":" + o.httpsPort), "register over HTTP -> 403 + https port");
            check(w.store().get("plainuser") == null, "nothing registered over HTTP");
            r = call(base + "/api/account/login", "POST", "{\"username\":\"x\",\"password\":\"password123\"}", null);
            check(r.code == 403, "login over HTTP -> 403");
            r = call(base + "/register", "GET", null, "play.example.org:21080");
            check(r.code == 200 && r.body.contains("https://play.example.org:" + o.httpsPort + "/register") && !r.body.contains("<form"),
                    "/register over HTTP -> link to https, no form");
            r = call(base + "/account", "POST", "username=a&password=password123&newPassword=password456&confirm=password456", "evil<script>:1");
            check(r.code == 403 && !r.body.contains("<script>") && !r.body.contains("<form"), "/account POST over HTTP refused, bad Host not echoed");
            r = call(base + "/api/status", "GET", null, null);
            check(r.code == 200 && r.body.contains("\"https\":" + o.httpsPort), "status over HTTP works and names the https port");
            r = call(base + "/patch/manifest.json", "GET", null, null);
            check(r.code == 200 && r.body.contains("\"t1\""), "patch manifest over HTTP still served");
            r = call(base + "/", "GET", null, null);
            check(r.code == 200 && r.body.contains("clan page"), "clan pages over HTTP untouched");

            if (secure != null) {
                String sb = "https://127.0.0.1:" + httpsPort;
                r = call(sb + "/api/account/register", "POST", "{\"username\":\"tlsuser\",\"password\":\"password123\"}", null);
                check(r.code == 200 && r.body.contains("\"ok\":true"), "register over HTTPS works");
                r = call(sb + "/api/account/login", "POST", "{\"username\":\"TLSUSER\",\"password\":\"password123\"}", null);
                check(r.code == 200 && r.body.contains("\"account\":\"tlsuser\""), "login over HTTPS works");
                r = call(sb + "/register", "GET", null, null);
                check(r.code == 200 && r.body.contains("<form"), "/register over HTTPS shows the form");
                r = call(sb + "/patch/manifest.json", "GET", null, null);
                check(r.code == 200 && r.body.contains("\"t1\""), "patch manifest over HTTPS");
                check(fp.equals(lastPeerFp), "peer certificate SHA-256 equals loadTls's fingerprint");
                // shared password account (no own password) logs in with the passwordFile secret
                w.store().getOrCreate("oldacct", true);
                r = call(sb + "/api/account/login", "POST", "{\"username\":\"oldacct\",\"password\":\"sharedSecret123\"}", null);
                check(r.code == 200 && r.body.contains("\"ok\":true"), "account without own password: shared secret from passwordFile works");
                r = call(sb + "/api/account/login", "POST", "{\"username\":\"oldacct\",\"password\":\"testpass\"}", null);
                check(r.body.contains("\"ok\":false"), "account without own password: old testpass refused");
            }
        } finally {
            plain.stop(0);
            if (secure != null) {
                secure.stop(0);
            }
        }
        System.out.println(failures == 0 ? "ALL OK (" + passes + " checks)" : failures + " FAILED, " + passes + " ok");
        System.exit(failures == 0 ? 0 : 1);
    }

    static String lastPeerFp;

    static final class Resp {
        int code;
        String body;
    }

    static Resp call(String url, String method, String body, String host) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection) {
            // the test trusts any certificate and records it; the launcher pins the fingerprint instead
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[] {new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] ch, String t) {
                }

                public void checkServerTrusted(X509Certificate[] ch, String t) {
                    try {
                        lastPeerFp = ClanWebHost.sha256Hex(ch[0].getEncoded());
                    } catch (Exception e) {
                        lastPeerFp = "error " + e;
                    }
                }

                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, null);
            ((HttpsURLConnection) c).setSSLSocketFactory(ctx.getSocketFactory());
            ((HttpsURLConnection) c).setHostnameVerifier(new javax.net.ssl.HostnameVerifier() {
                public boolean verify(String h, javax.net.ssl.SSLSession s) {
                    return true;
                }
            });
        }
        c.setRequestMethod(method);
        if (host != null) {
            c.setRequestProperty("Host", host);
        }
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", body.startsWith("{") ? "application/json" : "application/x-www-form-urlencoded");
            OutputStream out = c.getOutputStream();
            out.write(body.getBytes("UTF-8"));
            out.close();
        }
        Resp r = new Resp();
        r.code = c.getResponseCode();
        InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
        }
        r.body = new String(bo.toByteArray(), "UTF-8");
        return r;
    }

    static void write(File f, String s) throws IOException {
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }
}
