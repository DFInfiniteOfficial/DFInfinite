package dfhost.webgate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;

import dfhost.frontend.AccountStore;

/**
 * [account system 2026-10-21, notes/account_system.md] The launcher API, the registration / password pages and the patch
 * files, served by the clan web gate (ClanWebHost, HTTP 21080, the only HTTP port players can reach). All JSON is UTF-8.
 *
 * <pre>
 * GET  /api/status            {"ok":true,"name":..,"version":..,"online":N,"motd":..,"frontend":"up"|"down"}
 * GET  /api/news              {"ok":true,"items":[{"date","title","body"}]}         (news.json, edited by the owner)
 * POST /api/account/register  {"username","password","email"} -> {"ok":true,"account":..} | {"ok":false,"error":..}
 * POST /api/account/login     {"username","password"} -> {"ok":true,"account":..,"characters":[{"id","name"}],
 *                             "maxCharacters":N (0 = no limit),"canCreate":true|false} | error
 * POST /api/account/password  {"username","password","newPassword"} -> {"ok":true} | error
 * GET  /register, /account    HTML pages (POST to themselves, no JavaScript)
 * GET|HEAD /patch/manifest.json, /patch/serverlist.json, /patch/files/&lt;path&gt;   (serve_patches.py layout, one Range)
 * </pre>
 *
 * Accounts are the Frontend's own accounts.properties, opened with the same {@link AccountStore} class (same hashing, same
 * file lock); the Frontend re-reads the file when it changes, so a registered account can log into the game at once.
 * Character names come read-only from the dbgate's login_characters.tsv. The online count comes from the status file the
 * Frontend rewrites every 10 s. Passwords are never logged; login errors are generic; register / login / password change
 * are rate limited per IP (sliding 60 s window) and failed logins per account name.
 */
public final class AccountWeb {

    // ------------------------------------------------------------------ options

    public static final class Options {
        public File accounts = new File(dfhost.Home.path("Source/server_host/accounts/accounts.properties"));
        /** For accounts without their own password: the Frontend's -Ddfhost.password (null = such accounts cannot log in here). */
        public String sharedPassword;
        public File dbgateDir = new File(dfhost.Home.path("Source/server_host/dbgate"));
        public File statusFile = new File(dfhost.Home.path("data/frontend_status.properties"));
        public File patchRoot;
        public File patchFilesRoot;
        public File newsFile = new File(dfhost.Home.path("Source/server_host/news.json"));
        public String motd;
        public String serverName = "Darkfall Infinite";
        public String version;
        public boolean registration = true;
        public boolean requireEmail = false;
        public int loginPerMinute = 5;
        public int registerPerMinute = 5;
        public int registerPerHour = 60;
        public int accountFailures = 10;
        public int maxPatchDownloads = 48;     // [1.1.1] 16 before: launchers now download with 8 keep-alive connections each
        /** [delivery v2] downloads one client address may run at once (a launcher uses 8 workers; 12 leaves room for two). */
        public int maxPatchDownloadsPerIp = 12;
        /** [delivery v2] a download that moved no byte for this long is closed (its slot and pool thread come back). */
        public int downloadStallSeconds = 120;
        /**
         * [delivery v2] the official client base this server needs when it has NO patch root (else the patch root's signed
         * manifest decides): "1048p-2026.10.23.10" (launchers fetch it from the official history), null = not announced.
         */
        public String clientBase;
        /**
         * [launcher 1.2, 2026-10-30] the 64-bit client variants this server allows (clients64=modern | classic | modern,classic):
         * only used when the patch root holds a 64-bit package (manifest "client_type":"x64"). Default modern only.
         */
        public String clients64 = "modern";
        /** [launcher 1.1.9] the kind of server shown in the launcher's server card: MMO (default), Arena, ... (gameMode=). */
        public String gameMode = "MMO";
        /**
         * [release 2026-10-21] The HTTPS port of the same gate (0 = no HTTPS). When it is set and {@link #secureAccountsOnly}
         * is on, every call that carries a password (account API, /register, /account) is refused on plain HTTP without
         * reading its body; plain HTTP keeps the clan / journal pages, status, news and patch files.
         */
        public int httpsPort;
        public boolean secureAccountsOnly = true;
        /** SHA-256 fingerprint of the HTTPS certificate (upper hex, for /api/status; launchers pin it). */
        public String tlsFingerprint;

        /** Each option from {@code args} (key=value of the ClanWebHost command line) or else -Ddfhost.KEY. */
        public static Options from(Map<String, String> args) {
            Options o = new Options();
            o.accounts = file(args, "accounts", o.accounts);
            o.sharedPassword = opt(args, "password", null);
            // passwordFile= keeps the shared secret off the command line (first line of the file, trimmed)
            String pf = opt(args, "passwordFile", null);
            if (pf != null && pf.trim().length() > 0) {
                o.sharedPassword = readSecret(new File(pf.trim()));
            }
            o.httpsPort = num(args, "https", 0);
            o.secureAccountsOnly = !"false".equalsIgnoreCase(opt(args, "secureAccountsOnly", "true"));
            o.dbgateDir = file(args, "dbgateDir", o.dbgateDir);
            o.statusFile = file(args, "statusFile", o.statusFile);
            o.patchRoot = file(args, "patchRoot", null);
            o.patchFilesRoot = file(args, "patchFilesRoot", null);
            o.newsFile = file(args, "news", o.newsFile);
            o.motd = opt(args, "motd", null);
            o.serverName = opt(args, "serverName", o.serverName);
            o.version = opt(args, "version", null);
            o.registration = !"false".equalsIgnoreCase(opt(args, "registration", "true"));
            o.requireEmail = "true".equalsIgnoreCase(opt(args, "requireEmail", "false"));
            o.loginPerMinute = num(args, "loginPerMinute", o.loginPerMinute);
            o.registerPerMinute = num(args, "registerPerMinute", o.registerPerMinute);
            o.registerPerHour = num(args, "registerPerHour", o.registerPerHour);
            o.accountFailures = num(args, "accountFailures", o.accountFailures);
            o.maxPatchDownloads = num(args, "maxPatchDownloads", o.maxPatchDownloads);
            o.maxPatchDownloadsPerIp = num(args, "maxPatchDownloadsPerIp", o.maxPatchDownloadsPerIp);
            o.downloadStallSeconds = num(args, "downloadStallSeconds", o.downloadStallSeconds);
            o.clientBase = opt(args, "clientBase", null);
            o.clients64 = opt(args, "clients64", o.clients64).trim().toLowerCase(Locale.ROOT);
            o.gameMode = clip(opt(args, "gameMode", o.gameMode).trim(), 24);
            return o;
        }

        /** First line of a secret file, trimmed; an unreadable or empty file is an error (never fall back to "no password"). */
        public static String readSecret(File f) {
            try {
                String s = new String(readAll(f), "UTF-8");
                int nl = s.indexOf('\n');
                s = (nl >= 0 ? s.substring(0, nl) : s).trim();
                if (s.length() > 0 && s.charAt(0) == '﻿') {
                    s = s.substring(1).trim();
                }
                if (s.length() == 0) {
                    throw new IllegalArgumentException("secret file is empty: " + f);
                }
                return s;
            } catch (IOException e) {
                throw new IllegalArgumentException("cannot read secret file " + f + ": " + e);
            }
        }

        static String opt(Map<String, String> args, String k, String d) {
            if (args != null && args.containsKey(k)) {
                return args.get(k);
            }
            String v = System.getProperty("dfhost." + k);
            return v != null ? v : d;
        }

        static File file(Map<String, String> args, String k, File d) {
            String v = opt(args, k, null);
            if (v == null) {
                return d;
            }
            return v.trim().length() == 0 ? null : new File(v.trim());
        }

        static int num(Map<String, String> args, String k, int d) {
            try {
                return Integer.parseInt(opt(args, k, String.valueOf(d)).trim());
            } catch (NumberFormatException e) {
                return d;
            }
        }
    }

    // ------------------------------------------------------------------ rate limiter

    /** Sliding-window limiter: at most {@code max} events per key within {@code windowMs}. Thread-safe; clock passed in. */
    public static final class RateLimiter {
        private final int max;
        private final long windowMs;
        private final Map<String, ArrayDeque<Long>> hits = new HashMap<String, ArrayDeque<Long>>();
        private long lastSweep;

        public RateLimiter(int max, long windowMs) {
            this.max = max;
            this.windowMs = windowMs;
        }

        /** Counts one event for {@code key} at {@code now} if allowed; false (nothing counted) when the key is over its limit. */
        public synchronized boolean tryAcquire(String key, long now) {
            if (max <= 0) {
                return true;   // 0 = no limit
            }
            sweep(now);
            ArrayDeque<Long> q = hits.get(key);
            if (q == null) {
                q = new ArrayDeque<Long>();
                hits.put(key, q);
            }
            while (!q.isEmpty() && q.peekFirst() <= now - windowMs) {
                q.pollFirst();
            }
            if (q.size() >= max) {
                return false;
            }
            q.addLast(now);
            return true;
        }

        /** True when the key is at its limit (no event counted). */
        public synchronized boolean blocked(String key, long now) {
            if (max <= 0) {
                return false;
            }
            ArrayDeque<Long> q = hits.get(key);
            if (q == null) {
                return false;
            }
            while (!q.isEmpty() && q.peekFirst() <= now - windowMs) {
                q.pollFirst();
            }
            return q.size() >= max;
        }

        /** Counts an event without checking (failed logins). */
        public synchronized void record(String key, long now) {
            sweep(now);   // [audit3 L1-29] failure-only limiters never call tryAcquire: drop stale keys here too
            ArrayDeque<Long> q = hits.get(key);
            if (q == null) {
                q = new ArrayDeque<Long>();
                hits.put(key, q);
            }
            q.addLast(now);
            while (q.size() > Math.max(1, max) * 2) {
                q.pollFirst();
            }
        }

        public synchronized int keys() {
            return hits.size();
        }

        private void sweep(long now) {
            if (now - lastSweep < windowMs && hits.size() < 10000) {
                return;
            }
            lastSweep = now;
            Iterator<Map.Entry<String, ArrayDeque<Long>>> it = hits.entrySet().iterator();
            while (it.hasNext()) {
                ArrayDeque<Long> q = it.next().getValue();
                while (!q.isEmpty() && q.peekFirst() <= now - windowMs) {
                    q.pollFirst();
                }
                if (q.isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    // ------------------------------------------------------------------ validation (public for the tests and the docs)

    static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    static final Pattern EMAIL = Pattern.compile("[^@\\s<>\"]{1,64}@[^@\\s<>\"]+\\.[^@\\s<>\"]+");
    static final Set<String> RESERVED = new LinkedHashSet<String>(java.util.Arrays.asList("admin", "administrator", "gm",
            "gamemaster", "root", "system", "server", "support", "moderator", "mod", "darkfall", "aventurine", "null", "guest"));
    public static final int PASSWORD_MIN = 8, PASSWORD_MAX = 64;

    /** null when the user name is acceptable for a NEW account, else the message. */
    public static String checkUsername(String u) {
        if (u == null || u.length() == 0) {
            return "Choose a username.";
        }
        if (!USERNAME.matcher(u).matches()) {
            return "Usernames are 3 to 16 characters: letters, digits and underscore.";
        }
        String l = u.toLowerCase(Locale.ROOT);
        if (RESERVED.contains(l) || l.matches("account[0-9]+")) {
            return "That username is reserved. Choose another.";
        }
        return null;
    }

    /**
     * null when the password is acceptable, else the message. Printable ASCII only: the game client hashes the password
     * bytes it was started with (SHA-1 for the wire secret) and the launcher hands them over as single bytes, so anything
     * beyond ASCII could hash differently on the two sides.
     */
    public static String checkPassword(String p, String username) {
        if (p == null || p.length() < PASSWORD_MIN) {
            return "Passwords need at least " + PASSWORD_MIN + " characters.";
        }
        if (p.length() > PASSWORD_MAX) {
            return "Passwords can have at most " + PASSWORD_MAX + " characters.";
        }
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                return "Passwords may use letters, digits, spaces and the symbols on a US keyboard only.";
            }
        }
        if (username != null && p.equalsIgnoreCase(username)) {
            return "The password must not be the username.";
        }
        return null;
    }

    /** null when the e-mail is acceptable (empty is fine unless required), else the message. */
    public static String checkEmail(String e, boolean required) {
        if (e == null || e.length() == 0) {
            return required ? "Enter an e-mail address." : null;
        }
        if (e.length() > 254 || !EMAIL.matcher(e).matches()) {
            return "That e-mail address does not look right.";
        }
        return null;
    }

    // ------------------------------------------------------------------ state

    private final Options o;
    private final AccountStore store;
    private final AccountStore.Log log;
    final RateLimiter loginIp, registerIp, registerGlobal, accountFail;
    /** [audit3 L1-29] failures of one name from ALL addresses together (5 x accountFailures per 15 min): the distributed guess
     *  limit that keeps the per-(name, address) lock from being a free pass for many addresses. */
    final RateLimiter accountFailAll;
    /** [delivery v2] every patch / content / launcher download goes through this gate (limits, streaming, leak fix). */
    static volatile DownloadGate gate;
    private final DownloadGate downloads;
    final AtomicLong registered = new AtomicLong(), logins = new AtomicLong(), loginFailures = new AtomicLong(),
            limited = new AtomicLong(), patchFiles = new AtomicLong(), passwordChanges = new AtomicLong();

    public AccountWeb(Options o, AccountStore.Log log) throws IOException {
        this.o = o;
        this.log = log;
        this.store = new AccountStore(o.accounts, 0);
        this.store.setLog(log);
        this.loginIp = new RateLimiter(o.loginPerMinute, 60000L);
        this.registerIp = new RateLimiter(o.registerPerMinute, 60000L);
        this.registerGlobal = new RateLimiter(o.registerPerHour, 3600000L);
        this.accountFail = new RateLimiter(o.accountFailures, 15 * 60000L);
        this.accountFailAll = new RateLimiter(o.accountFailures <= 0 ? 0 : o.accountFailures * 5, 15 * 60000L);
        this.downloads = new DownloadGate(o.maxPatchDownloads, o.maxPatchDownloadsPerIp, o.downloadStallSeconds, log);
        gate = this.downloads;
        log("accounts: web API on, accounts " + o.accounts + " (" + store.size() + "), registration "
                + (o.registration ? "open" : "closed") + ", limits login " + o.loginPerMinute + "/min/IP, register "
                + o.registerPerMinute + "/min/IP + " + o.registerPerHour + "/h, patch root "
                + (o.patchRoot == null ? "none" : o.patchRoot.getPath()) + ", news " + o.newsFile
                + ", shared password " + (o.sharedPassword == null ? "none" : "set")
                + (o.httpsPort > 0 ? ", https " + o.httpsPort + (o.secureAccountsOnly ? " (passwords https only)" : " (passwords also on http)") : ", no https"));
    }

    public AccountStore store() {
        return store;
    }

    void log(String m) {
        if (log != null) {
            log.log(m);
        }
    }

    public String report() {
        return "accounts: registered=" + registered + " logins=" + logins + " loginFailures=" + loginFailures
                + " passwordChanges=" + passwordChanges + " rateLimited=" + limited + " patchFiles=" + patchFiles + "; " + downloads.report();
    }

    /** True for every path this class answers (all others stay with the clan / journal pages). */
    public static boolean handles(String path) {
        return path.startsWith("/api/") || path.startsWith("/patch/") || path.equals("/register") || path.equals("/account")
                || path.equals("/register/") || path.equals("/account/");
    }

    // ------------------------------------------------------------------ dispatch

    public void serve(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        String method = x.getRequestMethod().toUpperCase(Locale.ROOT);
        String ip = x.getRemoteAddress().getAddress().getHostAddress();
        try {
            if (needsSecure(x, path)) {
                refuseInsecure(x, path, method);
                return;
            }
            if (path.startsWith("/patch/")) {
                servePatch(x, path.substring("/patch/".length()), method, ip);
                return;
            }
            if (path.equals("/register") || path.equals("/register/")) {
                servePage(x, method, ip, true);
                return;
            }
            if (path.equals("/account") || path.equals("/account/")) {
                servePage(x, method, ip, false);
                return;
            }
            if (path.equals("/api/status")) {
                if (!method.equals("GET") && !method.equals("HEAD")) {
                    json(x, 405, err("Use GET."));
                    return;
                }
                json(x, 200, status());
                return;
            }
            if (path.equals("/api/news")) {
                if (!method.equals("GET") && !method.equals("HEAD")) {
                    json(x, 405, err("Use GET."));
                    return;
                }
                json(x, 200, Json.obj("ok", Boolean.TRUE, "items", news().items));
                return;
            }
            if (path.equals("/api/account/register") || path.equals("/api/account/login") || path.equals("/api/account/password")) {
                if (!method.equals("POST")) {
                    json(x, 405, err("Use POST."));
                    return;
                }
                Map<String, String> in;
                try {
                    in = readInput(x);
                } catch (IllegalArgumentException e) {
                    json(x, 400, err("Send a JSON object."));
                    return;
                }
                Result r;
                if (path.endsWith("/register")) {
                    r = register(ip, in.get("username"), in.get("password"), in.get("email"));
                } else if (path.endsWith("/login")) {
                    r = login(ip, in.get("username"), in.get("password"));
                } else {
                    r = changePassword(ip, in.get("username"), in.get("password"), in.get("newPassword"));
                }
                json(x, r.limited ? 429 : 200, r.body);
                return;
            }
            json(x, 404, err("Unknown API call."));
        } catch (BodyTooLarge e) {
            json(x, 413, err("Request too large."));
        } catch (IOException e) {
            log("accounts: error serving " + path + ": " + e);
            throw e;
        } catch (RuntimeException e) {
            log("accounts: error serving " + path + ": " + e);
            json(x, 500, err("Server error."));
        }
    }

    static Map<String, Object> err(String msg) {
        return Json.obj("ok", Boolean.FALSE, "error", msg);
    }

    // ------------------------------------------------------------------ HTTPS only for passwords [release 2026-10-21]

    static boolean isPasswordPath(String path) {
        return path.startsWith("/api/account/") || path.equals("/register") || path.equals("/register/")
                || path.equals("/account") || path.equals("/account/");
    }

    /** True when this request carries (or would carry) a password over plain HTTP while HTTPS is available. */
    boolean needsSecure(HttpExchange x, String path) {
        return o.httpsPort > 0 && o.secureAccountsOnly && !(x instanceof com.sun.net.httpserver.HttpsExchange) && isPasswordPath(path);
    }

    static final Pattern HOST_HEADER = Pattern.compile("^[A-Za-z0-9.-]{1,253}$");

    /** The host part of the Host header when it is a plain name / IPv4 (else null; never echoed unchecked). */
    static String requestHost(HttpExchange x) {
        String h = x.getRequestHeaders().getFirst("Host");
        if (h == null) {
            return null;
        }
        h = h.trim();
        int c = h.lastIndexOf(':');
        if (c > 0 && h.indexOf(']') < 0) {
            h = h.substring(0, c);
        }
        return HOST_HEADER.matcher(h).matches() ? h : null;
    }

    String secureUrl(HttpExchange x, String path) {
        String host = requestHost(x);
        return "https://" + (host == null ? "<server>" : host) + ":" + o.httpsPort + path;
    }

    /** Plain-HTTP answer for a password path: the body is NOT read, nothing is processed, the client is sent to HTTPS. */
    void refuseInsecure(HttpExchange x, String path, String method) throws IOException {
        String url = secureUrl(x, path.endsWith("/") ? path.substring(0, path.length() - 1) : path);
        if (path.startsWith("/api/")) {
            json(x, 403, Json.obj("ok", Boolean.FALSE, "error", "Account calls need the secure address (HTTPS port " + o.httpsPort
                    + "). Update your launcher.", "https", Long.valueOf(o.httpsPort)));
            return;
        }
        String page = path.startsWith("/register") ? "Create account" : "Change password";
        String html = frame(page, ClanHtml.banner("warn", "This page only works over a secure connection.")
                + ClanHtml.card(page, "<p>Use the " + ClanHtml.h(o.serverName) + " launcher (it uses the secure address by itself), or open "
                + "<b>" + ClanHtml.h(url) + "</b> in your browser. The server uses its own certificate, so the browser asks you to "
                + "confirm it once.</p>" + (o.tlsFingerprint == null ? "" : "<p class='hint'>Certificate SHA-256: "
                + ClanHtml.h(o.tlsFingerprint) + "</p>"), null));
        byte[] body = html.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        securityHeaders(x);
        boolean head = method.equals("HEAD");
        x.sendResponseHeaders(method.equals("POST") ? 403 : 200, head ? -1 : body.length);
        if (head) {
            x.close();
            return;
        }
        OutputStream out = x.getResponseBody();
        out.write(body);
        out.close();
    }

    /** Outcome of an account call: the JSON body and whether a rate limit refused it (HTTP 429). */
    static final class Result {
        final Map<String, Object> body;
        final boolean limited;

        Result(Map<String, Object> body, boolean limited) {
            this.body = body;
            this.limited = limited;
        }

        boolean ok() {
            return Boolean.TRUE.equals(body.get("ok"));
        }

        String error() {
            Object e = body.get("error");
            return e == null ? null : e.toString();
        }
    }

    static final String GENERIC_LOGIN = "Wrong username or password.";
    static final String SHARED_NO_CHANGE = "This account has no password of its own yet. Ask the server staff to set one.";

    /**
     * [audit3 L1-29] The key the rate limits count an address under: the IPv4 address itself, an IPv6 address by its /64
     * (one customer prefix holds 2^64 addresses). Never a DNS lookup (literal addresses only); anything else as it is.
     */
    static String limitKey(String ip) {
        if (ip == null || ip.indexOf(':') < 0) {
            return ip;
        }
        try {
            String lit = ip.indexOf('%') >= 0 ? ip.substring(0, ip.indexOf('%')) : ip;
            byte[] b = java.net.InetAddress.getByName(lit).getAddress();
            if (b.length != 16) {
                return ip;
            }
            StringBuilder sb = new StringBuilder(24);
            for (int i = 0; i < 8; i += 2) {
                sb.append(Integer.toHexString(((b[i] & 0xff) << 8) | (b[i + 1] & 0xff))).append(':');
            }
            return sb.append(":/64").toString();
        } catch (Exception e) {
            return ip;
        }
    }

    /** [audit3 L1-29] The failed-login lock key: name + address (/64), so guesses from one address lock only that address. */
    static String failKey(String name, String ip) {
        return name + "|" + limitKey(ip);
    }

    /** [audit3 L1-35] Account names on the web are printable ASCII only (look-alikes such as U+017F / U+0131 match ASCII
     *  names in equalsIgnoreCase but get their own lower-case failure counter). */
    static boolean asciiName(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x21 || c > 0x7e) {
                return false;
            }
        }
        return true;
    }
    static final String TOO_MANY = "Too many attempts. Wait a minute and try again.";

    // ------------------------------------------------------------------ account operations (also used by the pages)

    Result register(String ip, String username, String password, String email) throws IOException {
        long now = System.currentTimeMillis();
        if (!o.registration) {
            return new Result(err("Registration is closed on this server."), false);
        }
        if (!registerIp.tryAcquire(limitKey(ip), now)) {
            limited.incrementAndGet();
            log("accounts: register rate limit for " + ip);
            return new Result(err(TOO_MANY), true);
        }
        username = username == null ? null : username.trim();
        email = email == null ? null : email.trim();
        String bad = checkUsername(username);
        if (bad == null) {
            bad = checkPassword(password, username);
        }
        if (bad == null) {
            bad = checkEmail(email, o.requireEmail);
        }
        if (bad != null) {
            return new Result(err(bad), false);
        }
        // [audit3 L1-29] the global quota is checked here but only counted for an account really created (a taken name or a
        // failed write does not use it up)
        if (registerGlobal.blocked("all", now)) {
            limited.incrementAndGet();
            log("accounts: global registration limit reached (" + o.registerPerHour + "/h), refused " + ip);
            return new Result(err("Too many new accounts right now. Try again later."), true);
        }
        Map<String, String> extras = new LinkedHashMap<String, String>();
        if (email != null && email.length() > 0) {
            extras.put("email", email);
        }
        extras.put("created", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()));
        extras.put("createdBy", "web " + ip);
        AccountStore.Account a = store.register(username, password, extras);
        if (a == null) {
            return new Result(err("That username is taken."), false);
        }
        registerGlobal.record("all", now);
        registered.incrementAndGet();
        log("accounts: registered '" + a.name + "' (id " + a.accountId + ") from " + ip);
        return new Result(Json.obj("ok", Boolean.TRUE, "account", a.name), false);
    }

    /**
     * Checks name + password; null = refused (the caller answers with the generic message). Counts failures per name and
     * address ([audit3 L1-29]: 10 guesses from one address lock that address out of that name, not the owner elsewhere) and per
     * name from all addresses (5x as many).
     */
    private AccountStore.Account authenticate(String ip, String username, String password, long now) {
        String name = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (username == null || password == null || username.length() > 64 || password.length() > 256 || !asciiName(username.trim())) {
            return null;
        }
        String key = failKey(name, ip);
        if (accountFail.blocked(key, now) || accountFailAll.blocked(name, now)) {
            return null;   // too many failures for this name: refuse even a right password for a while (same message)
        }
        AccountStore.Account a = store.get(username.trim());
        boolean ok;
        if (a == null) {
            AccountStore.hashPassword(new byte[16], password);   // same work as a real check
            ok = false;
        } else {
            ok = a.verifyLogin(password, o.sharedPassword);
        }
        if (!ok) {
            accountFail.record(key, now);
            accountFailAll.record(name, now);
            return null;
        }
        return a;
    }

    Result login(String ip, String username, String password) {
        long now = System.currentTimeMillis();
        if (!loginIp.tryAcquire(limitKey(ip), now)) {
            limited.incrementAndGet();
            log("accounts: login rate limit for " + ip);
            return new Result(err(TOO_MANY), true);
        }
        AccountStore.Account a = authenticate(ip, username, password, now);
        if (a == null) {
            loginFailures.incrementAndGet();
            log("accounts: failed web login from " + ip);
            return new Result(err(GENERIC_LOGIN), false);
        }
        logins.incrementAndGet();
        log("accounts: web login '" + a.name + "' from " + ip);
        // [multi-character 2026-10-23, notes/account_system.md 12] the launcher offers "Create a new character" only while
        // canCreate; the Frontend enforces the same limit (accounts file list) at the game login.
        int max = AccountStore.maxCharactersPerAccount();
        boolean canCreate = max <= 0 || a.characters().size() < max;
        return new Result(Json.obj("ok", Boolean.TRUE, "account", a.name, "characters", characters(a),
                "maxCharacters", Long.valueOf(max), "canCreate", Boolean.valueOf(canCreate)), false);
    }

    Result changePassword(String ip, String username, String password, String newPassword) throws IOException {
        long now = System.currentTimeMillis();
        if (!loginIp.tryAcquire(limitKey(ip), now)) {
            limited.incrementAndGet();
            log("accounts: password-change rate limit for " + ip);
            return new Result(err(TOO_MANY), true);
        }
        AccountStore.Account a = authenticate(ip, username, password, now);
        if (a == null) {
            loginFailures.incrementAndGet();
            log("accounts: failed password change from " + ip);
            return new Result(err(GENERIC_LOGIN), false);
        }
        if (!a.hasPassword()) {
            // [audit3 L1-34] matched only the server's shared password: that must not let anyone claim the account for good
            log("accounts: password change for '" + a.name + "' from " + ip + " refused (shared password, no own password)");
            return new Result(err(SHARED_NO_CHANGE), false);
        }
        String bad = checkPassword(newPassword, a.name);
        if (bad != null) {
            return new Result(err(bad), false);
        }
        store.setPassword(a.name, newPassword);
        passwordChanges.incrementAndGet();
        log("accounts: password changed for '" + a.name + "' from " + ip);
        return new Result(Json.obj("ok", Boolean.TRUE, "account", a.name), false);
    }

    // ------------------------------------------------------------------ characters (accounts file + dbgate names)

    /** The account's characters: the accounts file's list plus enabled login_characters rows of its AccountID, with names. */
    List<Object> characters(AccountStore.Account a) {
        Map<Integer, CharRow> rows = charTable.rows(new File(o.dbgateDir, "sql/login_characters.tsv"));
        Map<Integer, String> out = new LinkedHashMap<Integer, String>();
        for (Integer m : a.characters()) {
            CharRow r = rows.get(m);
            if (r != null && r.enabled != 1) {
                continue;   // deleted / expired in the game database
            }
            out.put(m, r == null ? "" : r.name);
        }
        for (CharRow r : rows.values()) {
            if (r.accountId == a.accountId && r.enabled == 1 && !out.containsKey(r.characterId)) {
                out.put(r.characterId, r.name);
            }
        }
        List<Object> l = new ArrayList<Object>();
        for (Map.Entry<Integer, String> e : out.entrySet()) {
            l.add(Json.obj("id", Long.valueOf(e.getKey()), "name", e.getValue()));
        }
        return l;
    }

    static final class CharRow {
        int accountId, characterId, enabled;
        String name;
    }

    /** login_characters.tsv reader (read-only, cached by mtime + length; the dbgate replaces the file atomically-ish). */
    static final class CharTable {
        private long stamp = Long.MIN_VALUE;
        private Map<Integer, CharRow> rows = new HashMap<Integer, CharRow>();

        synchronized Map<Integer, CharRow> rows(File f) {
            if (!f.isFile()) {
                return rows;
            }
            long s = f.lastModified() * 31 + f.length();
            if (s == stamp) {
                return rows;
            }
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    rows = parse(new String(readAll(f), "UTF-8"));
                    stamp = s;
                    break;
                } catch (IOException e) {
                    try {
                        Thread.sleep(30);   // the dbgate was replacing it
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            return rows;
        }

        static Map<Integer, CharRow> parse(String text) {
            Map<Integer, CharRow> out = new LinkedHashMap<Integer, CharRow>();
            int cAcc = -1, cChar = -1, cFirst = -1, cLast = -1, cEn = -1;
            for (String line : text.split("\n")) {
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                if (line.length() == 0) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                if (line.startsWith("#cols")) {
                    for (int i = 1; i < f.length; i++) {
                        String n = f[i].indexOf(':') >= 0 ? f[i].substring(0, f[i].indexOf(':')) : f[i];
                        n = n.toLowerCase(Locale.ROOT);
                        int c = i - 1;
                        if (n.equals("accountid")) cAcc = c;
                        else if (n.equals("characterid")) cChar = c;
                        else if (n.equals("firstname")) cFirst = c;
                        else if (n.equals("lastname")) cLast = c;
                        else if (n.equals("enabled")) cEn = c;
                    }
                    continue;
                }
                if (line.startsWith("#") || cChar < 0) {
                    continue;
                }
                try {
                    CharRow r = new CharRow();
                    r.characterId = Integer.parseInt(unescape(f[cChar]));
                    r.accountId = cAcc >= 0 && cAcc < f.length ? parseIntOr(unescape(f[cAcc]), -1) : -1;
                    r.enabled = cEn >= 0 && cEn < f.length ? parseIntOr(unescape(f[cEn]), 1) : 1;
                    String first = cFirst >= 0 && cFirst < f.length ? nz(unescape(f[cFirst])) : "";
                    String last = cLast >= 0 && cLast < f.length ? nz(unescape(f[cLast])) : "";
                    r.name = (first + " " + last).trim();
                    out.put(r.characterId, r);
                } catch (RuntimeException e) {
                    // a malformed row is skipped
                }
            }
            return out;
        }

        static int parseIntOr(String s, int d) {
            try {
                return s == null ? d : Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                return d;
            }
        }

        static String nz(String s) {
            return s == null ? "" : s;
        }

        /** dbgate TSV cell: \N = NULL, \t \n \r \\ escaped. */
        static String unescape(String s) {
            if (s.equals("\\N")) {
                return null;
            }
            if (s.indexOf('\\') < 0) {
                return s;
            }
            StringBuilder b = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length()) {
                    char n = s.charAt(++i);
                    b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n == 'r' ? '\r' : n);
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }
    }

    private final CharTable charTable = new CharTable();

    /** [server browser 2026-10-22] sha256("dfi-listing:" + secret) while public listing is on (MasterAnnouncer), else null. */
    private volatile String listingKey;

    void setListingKey(String key) {
        listingKey = key;
    }

    // ------------------------------------------------------------------ status / news / version

    Map<String, Object> status() {
        int online = 0;
        boolean up = false;
        File f = o.statusFile;
        if (f != null && f.isFile()) {
            try {
                Properties p = new Properties();
                InputStream in = new FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
                long t = Long.parseLong(p.getProperty("time", "0").trim());
                long iv = Long.parseLong(p.getProperty("intervalMs", "10000").trim());
                up = "true".equals(p.getProperty("up", "false").trim()) && System.currentTimeMillis() - t <= 3 * iv + 5000;
                if (up) {
                    online = Integer.parseInt(p.getProperty("online", "0").trim());
                }
            } catch (Exception e) {
                up = false;   // being replaced or damaged: report down for this one answer
            }
        }
        News n = news();
        String motd = o.motd != null ? o.motd : n.motd;
        Map<String, Object> r = Json.obj("ok", Boolean.TRUE, "name", o.serverName, "version", version(), "online", Long.valueOf(online),
                "motd", motd == null ? "" : motd, "frontend", up ? "up" : "down");
        if (o.httpsPort > 0) {
            r.put("https", Long.valueOf(o.httpsPort));
        }
        r.put("mode", o.gameMode);          // [launcher 1.1.9] MMO / Arena / ...
        Map<String, Object> client = clientRequirement();
        if (client != null) {
            r.put("client", client);    // [delivery v2] the official client this server needs (launcher 1.1.7 checks it before LOGIN)
        }
        String lk = listingKey;
        if (lk != null) {
            r.put("listing", lk);       // [server browser] the master list's verify-back looks for this (MasterAnnouncer)
        }
        return r;
    }

    private long manifestStamp = Long.MIN_VALUE;
    private String manifestVersion;
    private String manifestSha;
    /** [launcher 1.2] "x64" when the patch root holds the 64-bit client package, else null (the 32-bit base). */
    private String manifestClientType;
    private long manifestProtocol;
    private List<String> manifestVariants = new ArrayList<String>();
    /** [release 2026-10-21] the manifest's file paths: /patch/files/ serves ONLY these (the files root may be the whole install). */
    private Set<String> manifestFiles = new java.util.HashSet<String>();

    /** Re-reads manifest.json when it changed (version + file list). Caller holds the lock. */
    private void refreshManifest() {
        if (o.patchRoot == null) {
            return;
        }
        File m = new File(o.patchRoot, "manifest.json");
        if (!m.isFile()) {
            manifestStamp = Long.MIN_VALUE;
            manifestVersion = null;
            manifestFiles = new java.util.HashSet<String>();
            return;
        }
        long s = m.lastModified() * 31 + m.length();
        if (s == manifestStamp) {
            return;
        }
        manifestStamp = s;
        manifestVersion = null;
        manifestSha = null;
        manifestClientType = null;
        manifestProtocol = 0;
        manifestVariants = new ArrayList<String>();
        Set<String> files = new java.util.HashSet<String>();
        try {
            byte[] raw = readAll(m);
            manifestSha = ClanWebHost.sha256Hex(raw).toLowerCase(Locale.ROOT);
            String text = new String(raw, "UTF-8");
            raw = null;
            Object j = Json.parse(text);
            text = null;
            if (j instanceof Map && ((Map<?, ?>) j).get("version") != null) {
                manifestVersion = String.valueOf(((Map<?, ?>) j).get("version"));
            }
            if (j instanceof Map && "x64".equals(((Map<?, ?>) j).get("client_type"))) {
                // [launcher 1.2] the 64-bit package: its type, protocol and the variants it carries (launch.variants)
                Map<?, ?> jm = (Map<?, ?>) j;
                manifestClientType = "x64";
                Object pr = jm.get("protocol");
                manifestProtocol = pr instanceof Number ? ((Number) pr).longValue() : 64048L;
                Object la = jm.get("launch");
                Object vs = la instanceof Map ? ((Map<?, ?>) la).get("variants") : null;
                if (vs instanceof Map) {
                    for (Object k : ((Map<?, ?>) vs).keySet()) {
                        manifestVariants.add(String.valueOf(k));
                    }
                }
            }
            Object fl = j instanceof Map ? ((Map<?, ?>) j).get("files") : null;
            if (fl instanceof Map) {
                for (Object k : ((Map<?, ?>) fl).keySet()) {
                    files.add(String.valueOf(k));
                }
            }
            log("accounts: patch manifest " + manifestVersion + " with " + files.size() + " file(s)");
        } catch (Exception e) {
            log("accounts: cannot read the patch manifest " + m + ": " + e);
        }
        manifestFiles = files;
    }

    /** True when {@code rel} is a file the current manifest lists (exact path, forward slashes). */
    synchronized boolean inManifest(String rel) {
        refreshManifest();
        return manifestFiles.contains(rel);
    }

    /** [delivery v2] game protocol of the official 1048 client line (a launcher that knows another one refuses the server). */
    public static final int CLIENT_PROTOCOL = 1048;
    /** [delivery v2] version of the delivery rules (2 = version matching + per-server base file lists). */
    public static final int DELIVERY = 2;

    /**
     * [delivery v2] {"protocol":1048,"delivery":2,"base":"1048p-...","base_sha256":"..."} - the signed official base this
     * server runs (its patch root's manifest.json: version + SHA-256 of the exact bytes), or the clientBase= option for a server
     * without a patch root (version only). null when neither is known (the launcher then behaves as before).
     */
    synchronized Map<String, Object> clientRequirement() {
        refreshManifest();
        String v = manifestVersion != null ? manifestVersion : o.clientBase;
        if (v == null) {
            return null;
        }
        Map<String, Object> c = Json.obj("protocol", Long.valueOf(CLIENT_PROTOCOL), "delivery", Long.valueOf(DELIVERY), "base", v);
        if (manifestVersion != null && manifestSha != null) {
            c.put("base_sha256", manifestSha);
        }
        if ("x64".equals(manifestClientType) && manifestVersion != null) {
            // [launcher 1.2] a 64-bit server: another protocol number (older launchers refuse it cleanly, nothing is sent),
            // "type" + the variants both the package carries and this server allows (clients64=)
            c.put("protocol", Long.valueOf(manifestProtocol));
            c.put("type", "x64");
            List<Object> allowed = new ArrayList<Object>();
            for (String name : new String[] {"modern", "classic"}) {
                if (manifestVariants.contains(name) && java.util.Arrays.asList(o.clients64.split("[,; ]+")).contains(name)) {
                    allowed.add(name);
                }
            }
            c.put("clients", allowed);
        }
        return c;
    }

    synchronized String version() {
        if (o.version != null) {
            return o.version;
        }
        refreshManifest();
        return manifestVersion != null ? manifestVersion : "1048";
    }

    static final class News {
        final List<Object> items;
        final String motd;

        News(List<Object> items, String motd) {
            this.items = items;
            this.motd = motd;
        }
    }

    private long newsStamp = Long.MIN_VALUE;
    private News newsCache = new News(new ArrayList<Object>(), null);

    /** news.json: {"motd":"..","items":[{"date","title","body"}]} or just the items list. Re-read when the file changes. */
    synchronized News news() {
        File f = o.newsFile;
        if (f == null || !f.isFile()) {
            return newsCache = new News(new ArrayList<Object>(), null);
        }
        long s = f.lastModified() * 31 + f.length();
        if (s == newsStamp) {
            return newsCache;
        }
        newsStamp = s;
        try {
            newsCache = parseNews(new String(readAll(f), "UTF-8"));
        } catch (Exception e) {
            log("accounts: news file " + f + " not valid JSON, serving no news until it is fixed: " + e.getMessage());
            newsCache = new News(new ArrayList<Object>(), null);
        }
        return newsCache;
    }

    static News parseNews(String text) {
        Object j = Json.parse(text);
        Object list = j;
        String motd = null;
        if (j instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) j;
            list = m.get("items");
            if (m.get("motd") != null) {
                motd = clip(String.valueOf(m.get("motd")), 1000);
            }
        }
        List<Object> items = new ArrayList<Object>();
        if (list instanceof List) {
            for (Object it : (List<?>) list) {
                if (!(it instanceof Map) || items.size() >= 50) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) it;
                items.add(Json.obj("date", str(m.get("date"), 40), "title", str(m.get("title"), 200), "body", str(m.get("body"), 8000)));
            }
        }
        return new News(items, motd);
    }

    static String str(Object v, int max) {
        return v == null ? "" : clip(String.valueOf(v), max);
    }

    static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    // ------------------------------------------------------------------ patch files (serve_patches.py layout)

    static final java.util.regex.Pattern PACK_NAME = java.util.regex.Pattern.compile("packs/([0-9a-f]{64}\\.pack|index-[0-9a-f]{64}\\.json)");

    void servePatch(HttpExchange x, String rel, String method, String ip) throws IOException {
        if (!method.equals("GET") && !method.equals("HEAD")) {
            plain(x, 405, "use GET or HEAD");
            return;
        }
        if (o.patchRoot == null || !o.patchRoot.isDirectory()) {
            plain(x, 404, "no patches on this server (patch root not configured)");
            return;
        }
        File f;
        boolean json = false;
        if (rel.equals("manifest.json") || rel.equals("serverlist.json")) {
            f = new File(o.patchRoot, rel);
            json = true;
        } else if (PACK_NAME.matcher(rel).matches()) {
            // [launcher 1.1.1] packs/<sha256>.pack + packs/index-<sha256>.json: content-addressed bundles of the small files,
            // named by the signed manifest (the launcher checks every member against it); only these two name shapes
            f = new File(new File(o.patchRoot, "packs"), rel.substring("packs/".length()));
        } else if (rel.startsWith("files/")) {
            File base = o.patchFilesRoot != null ? o.patchFilesRoot : new File(o.patchRoot, "files");
            String fr = rel.substring("files/".length());
            // only what the manifest lists: the files root can be the whole install (accounts, secrets, database next to it)
            f = inManifest(fr) ? safeResolve(base, fr) : null;
        } else {
            f = null;
        }
        if (f == null || !f.isFile()) {
            plain(x, 404, "not found");
            return;
        }
        if (method.equals("HEAD") || rel.equals("serverlist.json")) {
            sendFile(x, f, json, method.equals("HEAD"));          // no body / tiny: no download slot
            return;
        }
        DownloadGate.Ticket t = downloads.acquire(ip, x);
        if (t == null) {
            DownloadGate.busy(x);
            return;
        }
        try {
            sendFile(x, f, json, false, t);
            patchFiles.incrementAndGet();
        } finally {
            t.release();
        }
    }

    /**
     * The file under {@code base} named by the URL path {@code rel}, or null when the path is unsafe (empty, absolute,
     * backslash, drive, '.', '..', control characters) or resolves outside {@code base}.
     */
    static File safeResolve(File base, String rel) {
        if (base == null || rel == null || rel.length() == 0 || rel.length() > 1024 || rel.startsWith("/")) {
            return null;
        }
        for (int i = 0; i < rel.length(); i++) {
            char c = rel.charAt(i);
            if (c < 0x20 || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                return null;
            }
        }
        for (String part : rel.split("/", -1)) {
            if (part.length() == 0 || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")) {
                return null;
            }
        }
        try {
            File b = base.getCanonicalFile();
            File f = new File(b, rel.replace('/', File.separatorChar)).getCanonicalFile();
            if (!f.getPath().startsWith(b.getPath() + File.separator)) {
                return null;
            }
            return f;
        } catch (IOException e) {
            return null;
        }
    }

    /** Parsed single range [start, end] (inclusive) of a file of {@code size} bytes; null = whole file; {-1} = unsatisfiable. */
    static long[] parseRange(String header, long size) {
        if (header == null || !header.startsWith("bytes=")) {
            return null;
        }
        String spec = header.substring(6).split(",")[0].trim();
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return new long[] {-1};
        }
        try {
            String a = spec.substring(0, dash).trim(), b = spec.substring(dash + 1).trim();
            long start, end;
            if (a.length() == 0) {
                long n = Long.parseLong(b);   // suffix: the last n bytes
                if (n <= 0) {
                    return new long[] {-1};
                }
                start = Math.max(0, size - n);
                end = size - 1;
            } else {
                start = Long.parseLong(a);
                end = b.length() == 0 ? size - 1 : Long.parseLong(b);
            }
            if (start < 0 || start >= size || end < start) {
                return new long[] {-1};
            }
            return new long[] {start, Math.min(end, size - 1)};
        } catch (NumberFormatException e) {
            return new long[] {-1};
        }
    }

    static void sendFile(HttpExchange x, File f, boolean json, boolean head) throws IOException {
        sendFile(x, f, json, head, null);
    }

    /**
     * [delivery v2] One file (or one Range of it), streamed by {@link DownloadGate#stream} in 64 KB pieces; a client that goes
     * away mid-file ends its connection for good (the JDK 8 leak, see DownloadGate). {@code t} = the download slot (stall watch).
     */
    static void sendFile(HttpExchange x, File f, boolean json, boolean head, DownloadGate.Ticket t) throws IOException {
        long size = f.length();
        long[] r = parseRange(x.getRequestHeaders().getFirst("Range"), size);
        if (r != null && r.length == 1) {
            x.getResponseHeaders().set("Content-Range", "bytes */" + size);
            x.sendResponseHeaders(416, -1);
            x.close();
            return;
        }
        long start = r == null ? 0 : r[0];
        long len = r == null ? size : r[1] - r[0] + 1;
        x.getResponseHeaders().set("Content-Type", json ? "application/json" : "application/octet-stream");
        x.getResponseHeaders().set("Accept-Ranges", "bytes");
        x.getResponseHeaders().set("Last-Modified", httpDate(f.lastModified()));
        if (json) {
            x.getResponseHeaders().set("Cache-Control", "no-cache");
        }
        if (r != null) {
            x.getResponseHeaders().set("Content-Range", "bytes " + r[0] + "-" + r[1] + "/" + size);
        }
        int code = r == null ? 200 : 206;
        if (head || len == 0) {
            x.getResponseHeaders().set("Content-Length", String.valueOf(len));
            x.sendResponseHeaders(code, -1);
            x.close();
            return;
        }
        x.sendResponseHeaders(code, len);
        DownloadGate g = gate;
        if (g == null) {
            g = fallbackGate();
        }
        g.stream(x, f, start, len, t);
    }

    private static DownloadGate fallback;

    private static synchronized DownloadGate fallbackGate() {
        if (fallback == null) {
            fallback = new DownloadGate(48, 12, 120, null);
        }
        return fallback;
    }

    static String httpDate(long t) {
        SimpleDateFormat f = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
        return f.format(new Date(t));
    }

    // ------------------------------------------------------------------ HTML pages

    void servePage(HttpExchange x, String method, String ip, boolean registerPage) throws IOException {
        String banner = null, tone = null;
        Map<String, String> form = new HashMap<String, String>();
        boolean done = false;
        String doneName = null;
        int code = 200;
        if (method.equals("POST")) {
            try {
                form = readInput(x);
            } catch (IllegalArgumentException e) {
                form = new HashMap<String, String>();
            }
            Result r;
            if (registerPage) {
                String pw = form.get("password"), pw2 = form.get("confirm");
                if (pw != null && pw2 != null && !pw.equals(pw2)) {
                    r = new Result(err("The two passwords differ."), false);
                } else {
                    r = register(ip, form.get("username"), pw, form.get("email"));
                }
            } else {
                String np = form.get("newPassword"), np2 = form.get("confirm");
                if (np != null && np2 != null && !np.equals(np2)) {
                    r = new Result(err("The two new passwords differ."), false);
                } else {
                    r = changePassword(ip, form.get("username"), form.get("password"), np);
                }
            }
            if (r.ok()) {
                done = true;
                doneName = String.valueOf(r.body.get("account"));
            } else {
                banner = r.error();
                tone = "err";
                code = r.limited ? 429 : 200;
            }
        } else if (!method.equals("GET") && !method.equals("HEAD")) {
            plain(x, 405, "use GET or POST");
            return;
        }
        String html = registerPage ? registerHtml(form, banner, tone, done, doneName) : accountHtml(form, banner, tone, done, doneName);
        byte[] body = html.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        securityHeaders(x);
        x.sendResponseHeaders(code, method.equals("HEAD") ? -1 : body.length);
        if (!method.equals("HEAD")) {
            OutputStream out = x.getResponseBody();
            out.write(body);
            out.close();
        } else {
            x.close();
        }
    }

    static void securityHeaders(HttpExchange x) {
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("X-Frame-Options", "DENY");
        x.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        x.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self';"
                + " form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
    }

    /** Extra layout for the account pages (modern browsers; the clan CSS underneath targets the game's old embedded browser). */
    static final String PAGE_CSS = "<style>"
            + "body{min-height:100vh;}"
            + "#main{max-width:440px;margin:0 auto;padding:18px 16px 30px 16px;}"
            + ".card{border-radius:8px;box-shadow:0 4px 14px rgba(0,0,0,0.35);margin-bottom:14px;}"
            + ".in{border-radius:4px;padding:8px 9px;font-size:14px;}"
            + "input.btn{padding:8px 18px;font-size:13px;border-radius:5px;cursor:pointer;}"
            + ".banner{border-radius:6px;}"
            + ".hero img{max-width:80%;height:auto;}"
            + ".links{text-align:center;color:#6b7483;font-size:12px;margin-top:6px;}.links a{color:#9cc3ff;}"
            + ".rules{margin:0 0 10px 18px;padding:0;color:#9aa4b1;font-size:12px;}"
            + "</style>";

    String frame(String title, String inner) {
        StringBuilder b = new StringBuilder();
        b.append(ClanHtml.head(o.serverName + " - " + title, null)).append(PAGE_CSS).append(ClanHtml.header("ACCOUNT"));
        b.append("<div id='main'><div class='hero'><img src='/static/wordmark_512.png' width='256' height='64' alt='")
                .append(ClanHtml.h(o.serverName)).append("'/></div>");
        b.append(inner);
        b.append("<div class='links'><a href='/register'>Create an account</a> &middot; <a href='/account'>Change password</a></div>");
        b.append("</div>").append(ClanHtml.foot());
        return b.toString();
    }

    static String input(String type, String name, String value, String extra) {
        return "<input class='in w100' type='" + type + "' name='" + name + "' id='" + name + "'"
                + (value == null ? "" : " value='" + ClanHtml.h(value) + "'") + (extra == null ? "" : " " + extra) + "/>";
    }

    String registerHtml(Map<String, String> form, String banner, String tone, boolean done, String name) {
        if (done) {
            return frame("Account created", ClanHtml.banner("ok", "Account " + name + " created.")
                    + ClanHtml.card("Next steps", "<p>Start the " + ClanHtml.h(o.serverName) + " launcher and log in with <b>"
                    + ClanHtml.h(name) + "</b> and the password you chose. Your first login takes you to character creation.</p>"
                    + "<p class='hint'>Keep your password to yourself: staff will never ask for it.</p>", null));
        }
        if (!o.registration) {
            return frame("Registration closed", ClanHtml.banner("warn", "Registration is closed on this server right now."));
        }
        StringBuilder f = new StringBuilder();
        if (banner != null) {
            f.append(ClanHtml.banner(tone, banner));
        }
        StringBuilder c = new StringBuilder();
        c.append("<form method='post' action='/register' autocomplete='on'>");
        c.append(ClanHtml.field("Username", input("text", "username", form.get("username"),
                "maxlength='16' pattern='[A-Za-z0-9_]{3,16}' required autocomplete='username' autofocus")));
        c.append(ClanHtml.field("Password", input("password", "password", null,
                "minlength='" + PASSWORD_MIN + "' maxlength='" + PASSWORD_MAX + "' required autocomplete='new-password'")));
        c.append(ClanHtml.field("Repeat password", input("password", "confirm", null,
                "minlength='" + PASSWORD_MIN + "' maxlength='" + PASSWORD_MAX + "' required autocomplete='new-password'")));
        c.append(ClanHtml.field("E-mail" + (o.requireEmail ? "" : " (optional)"), input("email", "email", form.get("email"),
                "maxlength='254' autocomplete='email'" + (o.requireEmail ? " required" : ""))));
        c.append("<ul class='rules'><li>Username: 3 to 16 letters, digits or _ (not case sensitive).</li><li>Password: "
                + PASSWORD_MIN + " to " + PASSWORD_MAX + " characters, US keyboard characters only.</li></ul>");
        c.append("<div class='fa'><input class='btn' type='submit' value='Create account'/></div></form>");
        f.append(ClanHtml.card("Create your account", c.toString(), null));
        return frame("Create account", f.toString());
    }

    String accountHtml(Map<String, String> form, String banner, String tone, boolean done, String name) {
        if (done) {
            return frame("Password changed", ClanHtml.banner("ok", "Password changed for " + name + ".")
                    + ClanHtml.card("Done", "<p>Use the new password from your next login on. A game session that is already "
                    + "running stays connected.</p>", null));
        }
        StringBuilder f = new StringBuilder();
        if (banner != null) {
            f.append(ClanHtml.banner(tone, banner));
        }
        StringBuilder c = new StringBuilder();
        c.append("<form method='post' action='/account' autocomplete='on'>");
        c.append(ClanHtml.field("Username", input("text", "username", form.get("username"),
                "maxlength='64' required autocomplete='username' autofocus")));
        c.append(ClanHtml.field("Current password", input("password", "password", null, "maxlength='256' required autocomplete='current-password'")));
        c.append(ClanHtml.field("New password", input("password", "newPassword", null,
                "minlength='" + PASSWORD_MIN + "' maxlength='" + PASSWORD_MAX + "' required autocomplete='new-password'")));
        c.append(ClanHtml.field("Repeat new password", input("password", "confirm", null,
                "minlength='" + PASSWORD_MIN + "' maxlength='" + PASSWORD_MAX + "' required autocomplete='new-password'")));
        c.append("<div class='fa'><input class='btn' type='submit' value='Change password'/></div></form>");
        f.append(ClanHtml.card("Change your password", c.toString(), null));
        return frame("Change password", f.toString());
    }

    // ------------------------------------------------------------------ HTTP helpers

    static final int MAX_BODY = 16 * 1024;

    static final class BodyTooLarge extends IOException {
        private static final long serialVersionUID = 1L;
    }

    /** The request body as string fields: a JSON object (string / number / boolean values) or a urlencoded form. */
    static Map<String, String> readInput(HttpExchange x) throws IOException {
        String body = readBody(x.getRequestBody());
        String ct = x.getRequestHeaders().getFirst("Content-Type");
        return parseInput(body, ct);
    }

    static Map<String, String> parseInput(String body, String contentType) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.startsWith("application/x-www-form-urlencoded")) {
            for (String kv : body.split("&")) {
                if (kv.length() == 0) {
                    continue;
                }
                int eq = kv.indexOf('=');
                try {
                    String k = URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), "UTF-8");
                    String v = eq < 0 ? "" : URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                    if (!out.containsKey(k)) {
                        out.put(k, v);
                    }
                } catch (Exception e) {
                    // malformed pair skipped
                }
            }
            return out;
        }
        Object j = Json.parse(body);
        if (!(j instanceof Map)) {
            throw new IllegalArgumentException("object expected");
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) j).entrySet()) {
            Object v = e.getValue();
            if (v instanceof String || v instanceof Number || v instanceof Boolean) {
                out.put(String.valueOf(e.getKey()), String.valueOf(v));
            }
        }
        return out;
    }

    static String readBody(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > MAX_BODY) {
                throw new BodyTooLarge();
            }
        }
        return new String(bo.toByteArray(), "UTF-8");
    }

    static void json(HttpExchange x, int code, Object body) throws IOException {
        byte[] b = Json.write(body).getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if ("HEAD".equalsIgnoreCase(x.getRequestMethod())) {
            x.getResponseHeaders().set("Content-Length", String.valueOf(b.length));
            x.sendResponseHeaders(code, -1);
            x.close();
            return;
        }
        x.sendResponseHeaders(code, b.length);
        OutputStream out = x.getResponseBody();
        out.write(b);
        out.close();
    }

    static void plain(HttpExchange x, int code, String text) throws IOException {
        byte[] b = (text + "\n").getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if ("HEAD".equalsIgnoreCase(x.getRequestMethod())) {
            x.sendResponseHeaders(code, -1);
            x.close();
            return;
        }
        x.sendResponseHeaders(code, b.length);
        OutputStream out = x.getResponseBody();
        out.write(b);
        out.close();
    }

    static byte[] readAll(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(256, Math.min(f.length(), 1 << 24)));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            in.close();
        }
    }
}
