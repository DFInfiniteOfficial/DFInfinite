package dfhost.webgate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import dfhost.frontend.AccountStore;

/**
 * [server browser 2026-10-22] PUBLIC LISTING: announces this server to the Darkfall Infinite master server list
 * (Source/master_list/master_list.py) so launchers see it in their "Server Browser" tab. OFF unless the operator turns it on.
 *
 * Started by {@link ClanWebHost} when its command line has {@code listing=<listing.properties>} (stack.ps1 / linux/stack.sh pass
 * {@code Source/server_host/listing.properties}; a missing file = off). The file is re-read every few seconds, so switching
 * listing on/off or changing the description needs no restart. Keys (Source/server_host/listing.properties.example):
 * <pre>
 *   enabled=false                     true = list this server publicly
 *   master=https://@DFI_VPS_HOST@:21900/   the master list (HTTPS only)
 *   masterPin=&lt;SHA-256 of the master's certificate&gt;   empty = normal CA check (a master with a domain + public certificate)
 *   name=, description=, region=, maxPlayers=, website=, discord=     what players see
 *   publicHost=                       the name/IPv4 players connect to; empty = the address the master sees us come from
 *   gamePort= webPort= httpsPort=     what players use (defaults: https - 443, this gate's http, this gate's https)
 * </pre>
 * How it proves itself: a random secret (64 hex, {@code listingSecret=} file, default {@code secrets/listing_secret.txt},
 * created on first use, never logged) goes only to the master; {@code /api/status} publishes
 * {@code "listing": sha256("dfi-listing:" + secret)} while listing is on. The master connects back to the announced address,
 * pins the announced certificate (this gate's own) and lists the server only if that key is there - nobody else can list
 * this server, and this server cannot list a foreign address. Heartbeats every ~60 s (the master's "interval"); switching
 * listing off (or a clean stop) removes the entry, otherwise it expires about 3 minutes after the last heartbeat.
 */
public final class MasterAnnouncer implements Runnable {

    static final int MIN_INTERVAL = 5, MAX_INTERVAL = 600;

    private final File configFile;
    private final File secretFile;
    private final AccountWeb web;
    private final String fingerprint;
    private final int ownHttp, ownHttps;
    private final AccountStore.Log log;
    private volatile boolean stop;

    private long configStamp = Long.MIN_VALUE;
    private Config config;
    private String configProblem;
    private String secret;
    private String listedId;          // id the master gave us (null = not listed)
    private Config listedWith;        // config of the last successful heartbeat (for the removal)
    private String lastError;
    private int failures;

    MasterAnnouncer(File configFile, File secretFile, AccountWeb web, String fingerprint, int ownHttp, int ownHttps, AccountStore.Log log) {
        this.configFile = configFile;
        this.secretFile = secretFile;
        this.web = web;
        this.fingerprint = fingerprint;
        this.ownHttp = ownHttp;
        this.ownHttps = ownHttps;
        this.log = log;
    }

    /** Starts the announcer thread (daemon) and a shutdown hook that removes the entry on a clean stop. */
    public static MasterAnnouncer start(File configFile, File secretFile, AccountWeb web, String fingerprint, int ownHttp, int ownHttps,
                                        AccountStore.Log log) {
        final MasterAnnouncer a = new MasterAnnouncer(configFile, secretFile, web, fingerprint, ownHttp, ownHttps, log);
        Thread t = new Thread(a, "listing-announcer");
        t.setDaemon(true);
        t.start();
        Runtime.getRuntime().addShutdownHook(new Thread("listing-remove") {
            public void run() {
                a.stop = true;
                a.removeQuietly();
            }
        });
        log.log("listing: announcer watching " + configFile + (configFile.isFile() ? "" : " (file missing = public listing off)"));
        return a;
    }

    // ------------------------------------------------------------------ config

    static final class Config {
        boolean enabled;
        String master, masterPin, name, description, region, publicHost, website, discord;
        int maxPlayers, gamePort, webPort, httpsPort, interval;
    }

    /** null = missing / unreadable (= off). Problems are kept in configProblem (logged once). */
    Config readConfig() {
        if (!configFile.isFile()) {
            configProblem = null;
            return null;
        }
        long stamp = configFile.lastModified() ^ configFile.length();
        if (stamp == configStamp && config != null) {
            return config;
        }
        configStamp = stamp;
        Properties p = new Properties();
        try {
            InputStream in = new FileInputStream(configFile);
            try {
                p.load(new InputStreamReader(in, "UTF-8"));
            } finally {
                in.close();
            }
        } catch (IOException e) {
            note("cannot read " + configFile + ": " + e);
            return config = null;
        }
        Config c = new Config();
        c.enabled = "true".equalsIgnoreCase(p.getProperty("enabled", "false").trim());
        c.master = p.getProperty("master", "").trim();
        c.masterPin = p.getProperty("masterPin", "").replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.ROOT);
        c.name = p.getProperty("name", "").trim();
        c.description = p.getProperty("description", "").trim();
        c.region = p.getProperty("region", "").trim();
        c.publicHost = p.getProperty("publicHost", "").trim();
        c.website = p.getProperty("website", "").trim();
        c.discord = p.getProperty("discord", "").trim();
        c.maxPlayers = intOpt(p, "maxPlayers", 200);
        c.httpsPort = intOpt(p, "httpsPort", ownHttps);
        c.webPort = intOpt(p, "webPort", ownHttp);
        c.gamePort = intOpt(p, "gamePort", ownHttps > 443 ? ownHttps - 443 : 21000);
        c.interval = intOpt(p, "interval", 0);
        String problem = null;
        if (c.enabled) {
            if (!c.master.startsWith("https://")) {
                problem = "master must be an https:// URL";
            } else if (c.masterPin.length() != 0 && c.masterPin.length() != 64) {
                problem = "masterPin must be the 64 hex characters of the master's SHA-256 (or empty for a CA certificate)";
            } else if (c.name.length() < 3 || c.name.length() > 40) {
                problem = "name must be 3-40 characters";
            }
        }
        if (problem != null) {
            note("listing.properties: " + problem + " - public listing stays off");
            c.enabled = false;
        } else {
            configProblem = null;
        }
        if (!c.master.endsWith("/")) {
            c.master = c.master + "/";
        }
        return config = c;
    }

    private static int intOpt(Properties p, String k, int d) {
        String v = p.getProperty(k, "").trim();
        try {
            return v.length() == 0 ? d : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return d;
        }
    }

    private void note(String problem) {
        if (!problem.equals(configProblem)) {
            log.log("listing: " + problem);
        }
        configProblem = problem;
    }

    // ------------------------------------------------------------------ secret / key

    /** The listing secret (64 hex), created on first use with owner-only permissions. Never logged. */
    String secret() throws IOException {
        if (secret != null) {
            return secret;
        }
        if (secretFile.isFile()) {
            String s = new String(AccountWeb.readAll(secretFile), "UTF-8").trim();
            if (s.matches("[0-9a-f]{64}")) {
                return secret = s;
            }
            log.log("listing: " + secretFile + " is not a listing secret - making a new one");
        }
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        File dir = secretFile.getAbsoluteFile().getParentFile();
        if (dir != null) {
            dir.mkdirs();
        }
        File tmp = new File(secretFile.getPath() + ".tmp");
        OutputStream out = new FileOutputStream(tmp);
        try {
            out.write((sb.toString() + "\n").getBytes("UTF-8"));
        } finally {
            out.close();
        }
        tmp.setReadable(false, false);
        tmp.setReadable(true, true);
        tmp.setWritable(false, false);
        tmp.setWritable(true, true);
        secretFile.delete();
        if (!tmp.renameTo(secretFile)) {
            throw new IOException("cannot create " + secretFile);
        }
        log.log("listing: created a new listing secret in " + secretFile + " (keep it with the other secrets)");
        return secret = sb.toString();
    }

    static String listingKey(String secret) throws Exception {
        return ClanWebHost.sha256Hex(("dfi-listing:" + secret).getBytes("US-ASCII")).toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ loop

    public void run() {
        boolean wasOn = false;
        while (!stop) {
            long waitMs;
            Config c = readConfig();
            if (c == null || !c.enabled) {
                if (wasOn || listedId != null) {
                    removeQuietly();
                    web.setListingKey(null);
                    log.log("listing: public listing switched OFF");
                }
                wasOn = false;
                waitMs = 15000;
            } else {
                if (!wasOn) {
                    log.log("listing: public listing ON - announcing \"" + c.name + "\" to " + c.master);
                }
                wasOn = true;
                waitMs = beat(c);
            }
            pause(waitMs);
        }
    }

    /** Sleeps up to ms, waking early when the config file changes or on stop. */
    private void pause(long ms) {
        long stamp0 = configFile.lastModified() ^ configFile.length();
        long end = System.currentTimeMillis() + ms;
        while (!stop && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            if ((configFile.lastModified() ^ configFile.length()) != stamp0) {
                return;
            }
        }
    }

    /** One heartbeat; returns the wait until the next one (ms). */
    long beat(Config c) {
        int interval = 60;
        try {
            String s = secret();
            web.setListingKey(listingKey(s));     // must be published BEFORE the master connects back
            Map<String, Object> st = web.status();
            Object online = st.get("online");
            Map<String, Object> body = Json.obj("secret", s, "name", c.name, "description", c.description, "region", c.region,
                    "max_players", Long.valueOf(c.maxPlayers), "online", online instanceof Number ? online : Long.valueOf(0),
                    "version", String.valueOf(st.get("version")), "host", c.publicHost, "game_port", Long.valueOf(c.gamePort),
                    "web_port", Long.valueOf(c.webPort), "https_port", Long.valueOf(c.httpsPort), "fingerprint", fingerprint,
                    "website", c.website, "discord", c.discord);
            // [launcher 1.2] which client this server needs (x86 = the 32-bit client, x64 = the 64-bit package); the master
            // shows it in the server list (an older master ignores the field)
            Object cl = st.get("client");
            body.put("client", cl instanceof Map && "x64".equals(((Map<?, ?>) cl).get("type")) ? "x64" : "x86");
            Object[] r = post(c, "api/heartbeat", body);
            int code = ((Integer) r[0]).intValue();
            Map<?, ?> ans = r[1] instanceof Map ? (Map<?, ?>) r[1] : null;
            if (code == 200 && ans != null && Boolean.TRUE.equals(ans.get("ok"))) {
                String id = String.valueOf(ans.get("id"));
                if (!id.equals(listedId)) {
                    log.log("listing: listed as " + id + " on " + c.master);
                }
                listedId = id;
                listedWith = c;
                lastError = null;
                failures = 0;
                if (ans.get("interval") instanceof Number) {
                    interval = ((Number) ans.get("interval")).intValue();
                }
            } else {
                String err = "master answered HTTP " + code + (ans != null && ans.get("error") != null ? ": " + ans.get("error") : "");
                fail(err);
                listedId = null;
                interval = backoff();
            }
        } catch (Exception e) {
            fail("heartbeat to " + c.master + " failed: " + e);
            interval = backoff();
        }
        if (c.interval > 0) {
            interval = c.interval;              // test / operator override
        }
        return Math.max(MIN_INTERVAL, Math.min(MAX_INTERVAL, interval)) * 1000L;
    }

    private int backoff() {
        failures++;
        return Math.min(MAX_INTERVAL, 60 << Math.min(4, failures - 1));
    }

    private void fail(String err) {
        if (!err.equals(lastError)) {
            log.log("listing: " + err);
        }
        lastError = err;
    }

    /** Removes our entry from the master (switch-off / clean stop). */
    void removeQuietly() {
        Config c = listedWith;
        if (c == null || secret == null) {
            return;
        }
        try {
            Object[] r = post(c, "api/remove", Json.obj("secret", secret, "host", c.publicHost, "game_port", Long.valueOf(c.gamePort)));
            log.log("listing: removed from " + c.master + " (HTTP " + r[0] + ")");
        } catch (Exception e) {
            log.log("listing: removal failed (" + e + "); the entry expires by itself in about 3 minutes");
        }
        listedId = null;
        listedWith = null;
    }

    // ------------------------------------------------------------------ HTTPS with the master's certificate pinned

    /** POST JSON; returns {Integer status, parsed JSON answer or null}. */
    Object[] post(Config c, String path, Map<String, Object> body) throws Exception {
        URL u = new URL(c.master + path);
        if (!"https".equals(u.getProtocol())) {
            throw new IOException("the master must be https");
        }
        HttpsURLConnection con = (HttpsURLConnection) u.openConnection(Proxy.NO_PROXY);
        if (c.masterPin.length() == 64) {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[] {new PinTrust(c.masterPin)}, new SecureRandom());
            con.setSSLSocketFactory(ctx.getSocketFactory());
            con.setHostnameVerifier(PINNED);    // identity = the pinned certificate (works for a plain IP)
        }
        byte[] data = Json.write(body).getBytes("UTF-8");
        con.setConnectTimeout(10000);
        con.setReadTimeout(30000);              // the master verifies us back before it answers
        con.setInstanceFollowRedirects(false);
        con.setUseCaches(false);
        con.setDoOutput(true);
        con.setRequestMethod("POST");
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        con.setRequestProperty("User-Agent", "DFI-Gate-Listing/1");
        con.setFixedLengthStreamingMode(data.length);
        try {
            OutputStream out = con.getOutputStream();
            try {
                out.write(data);
            } finally {
                out.close();
            }
            int code = con.getResponseCode();
            InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
            Object ans = null;
            if (in != null) {
                try {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0 && b.size() < 65536) {
                        b.write(buf, 0, n);
                    }
                    ans = Json.parse(new String(b.toByteArray(), "UTF-8"));
                } catch (IllegalArgumentException e) {
                    ans = null;
                } finally {
                    in.close();
                }
            }
            return new Object[] {Integer.valueOf(code), ans};
        } finally {
            con.disconnect();
        }
    }

    static final HostnameVerifier PINNED = new HostnameVerifier() {
        public boolean verify(String host, SSLSession s) {
            return true;
        }
    };

    /** Trusts exactly one certificate: the one whose DER SHA-256 is the pin (no CA, no name, no expiry check). */
    static final class PinTrust implements X509TrustManager {
        private final String pin;

        PinTrust(String pin) {
            this.pin = pin;
        }

        public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            if (chain == null || chain.length == 0) {
                throw new CertificateException("the master sent no certificate");
            }
            String fp;
            try {
                fp = ClanWebHost.sha256Hex(chain[0].getEncoded());
            } catch (Exception e) {
                throw new CertificateException(e.toString());
            }
            if (!fp.equals(pin)) {
                throw new CertificateException("the master's certificate " + fp.substring(0, 16) + "... is not the pinned "
                        + pin.substring(0, 16) + "...");
            }
        }

        public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            throw new CertificateException("not a server");
        }

        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
