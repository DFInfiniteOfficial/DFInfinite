package dfhost.webgate;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.frontend.NodeLinks;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * The web server the Darkfall 1.0 clan window talks to (Source/notes/clans_impl.md).
 *
 * The client's "Clans" menu button (bcs.java:296) opens the game's embedded browser at
 * {@code BrowserUrlBase?CharacterKey=<session key>&RequestOwner=QETUO}. In production that URL was a Resin web
 * application that forwarded every HTTP request to the native WebGate module of node 105 as a 261 khw message carrying
 * an {@code <HTTPRequest>} XML, and rendered the XML answer with XSL. This class is that web application: plain
 * {@code com.sun.net.httpserver}, one node link to the WebGate host (node 105, {@code fin} SFWebGateModule at
 * (105,20,1)), HTML produced by {@link ClanHtml}.
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.webgate.ClanWebHost http=21080 webgate=127.0.0.1:31107 [node=106] [log=file] [raw=true]
 *      [accounts=..] [password=..] [dbgateDir=..] [statusFile=..] [patchRoot=..] [patchFilesRoot=..] [news=..] [motd=..]
 *      [version=..] [registration=true|false] [loginPerMinute=5] [registerPerMinute=5] [registerPerHour=60] [accountApi=true|false]
 * </pre>
 * [account system 2026-10-21] /api/*, /register, /account and /patch/* are answered by {@link AccountWeb} (launcher API,
 * registration and password pages, patch files; notes/account_system.md); every other path is the clan / journal gate as before.
 * Each account option may also be given as -Ddfhost.NAME.
 * [server browser 2026-10-22] {@code listing=<listing.properties> [listingSecret=<file>]}: public listing on the master server
 * list, opt-in (enabled=true in that file; missing file = off), see {@link MasterAnnouncer}. Needs https=.
 * [delivery 2026-10-22] {@code content=<folder> [contentCache=<file>] [contentScanSeconds=n]}: the server's own DATA overlay,
 * published automatically (start + RELOAD trigger file), plus the signed official files, see {@link ContentWeb}.
 *
 * Request XML (fin.a(khw), fin.java:56-112): HTTPRequest/RemoteHost, RequestID, RequestURI, Parameters/Parameter[Name,Value]
 * -- every element is read as (Name attribute or element name) -> Value attribute. Reply: RootNode/RequestID + either the
 * handler's elements or RootNode/Data = LZW token list of the real XML ({@link Lzw}).
 */
public final class ClanWebHost implements NodeLinks.Sink {

    static final int P_KHW = 434;          // 261 khw: krX String
    static final int WEBGATE_NODE = 105;
    static final int WEBGATE_OS = 20;      // bvd.cZp = (105,20,1) = fin

    private final Msgs msgs;
    private final NodeLinks links;
    private final int ownNode;
    private final AtomicInteger seq = new AtomicInteger(1);
    private final Map<Long, LinkedBlockingQueue<String>> pending = new ConcurrentHashMap<Long, LinkedBlockingQueue<String>>();
    private final PrintWriter log;
    private final boolean rawDefault;
    private final long replyTimeoutMs;
    private final File staticDir;
    private final File xmlDir;
    private long requests, answered, timeouts, doubles;
    // [audit3 2026-10-27, AUDIT3_REPORT L1-09 .. L1-11, L1-29, L1-36] web gate hardening
    /** Largest clan / journal POST body in bytes; a longer one is answered 413 (L1-10). */
    static final int MAX_CLAN_BODY = 64 * 1024;
    /** fin (fin.java:88-91) silently drops a second request of one RemoteHost inside gdC = 0.1 s (swept every 0.1 s of GAME
     *  time): asks of one address start at least this long after the previous one was sent AND answered (L1-11). */
    static final long ASK_GAP_MS = 250;
    /** The only CharacterKey shape taken from a URL, form or cookie; the game makes 32 of [a-z0-9] (L1-36). */
    static final Pattern KEY_SHAPE = Pattern.compile("[A-Za-z0-9]{1,64}");
    /** Elements of the request XML that fin reads before the parameters: never taken from the client (L1-09). */
    static final String[] RESERVED = {"RemoteHost", "RequestID", "RequestURI"};
    /** Request owners of SFWebGateRequestOwner: the only ones whose answers are kept by xmlDump (L1-29). */
    static final Pattern DUMP_OWNER = Pattern.compile("QETUO|WRYIP|EXTBRM");
    /** One clan page in flight per client address (L1-11): a second one is answered 429 at once. */
    private final ConcurrentHashMap<String, Boolean> inFlight = new ConcurrentHashMap<String, Boolean>();
    /** When the last ask of an address went to fin (spacing, see ASK_GAP_MS). */
    private final Map<String, Long> lastAsk = new ConcurrentHashMap<String, Long>();
    /** Clan pages answered at the same time, all addresses together (clanThreads=, default 12): the rest of both HTTP pools
     *  stays free for /api, /patch, /content and the account pages (L1-11). */
    private volatile Semaphore clanSlots = new Semaphore(12);
    private long busyIp, busyAll, stripped, tooLarge;
    /** The launcher API / account pages / patch files (null = off or failed to start). */
    private volatile AccountWeb accountWeb;
    /** [delivery 2026-10-22] /content/* (the server's own data overlay) + the signed official files; always on. */
    private volatile ContentWeb contentWeb;
    /** [city build rights 2026-10-23] the per-clan minimum build rank, shared with the GameLogic (page "City building", CityBuildPage). */
    volatile dfhost.holdings.CityBuildRanks cityRanks;

    public static void main(String[] args) throws Exception {
        Map<String, String> a = new LinkedHashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        httpTimeouts(a);   // before the first HttpServer: the JDK reads these once
        int http = Integer.parseInt(opt(a, "http", "21080"));
        // [audit3 L1-11] reply timeout 20 s -> 5 s: a request fin dropped or never answers holds a pool thread only that long
        final ClanWebHost h = new ClanWebHost(Integer.parseInt(opt(a, "node", "106")), opt(a, "webgate", "127.0.0.1:31107"),
                opt(a, "log", dfhost.Home.path("data/clanweb.log")), "true".equals(opt(a, "raw", "false")),
                Long.parseLong(opt(a, "replyTimeout", "5000")), opt(a, "static", dfhost.Home.path("Source/server_host/webgate_static")),
                opt(a, "xmlDump", dfhost.Home.path("data/webgate_xml")));
        h.clanSlots = new Semaphore(Math.max(1, Integer.parseInt(opt(a, "clanThreads", "12"))));
        h.log("clanweb: limits: clan pages " + opt(a, "clanThreads", "12") + " at a time, one per address, reply timeout "
                + opt(a, "replyTimeout", "5000") + " ms, POST body " + MAX_CLAN_BODY + " bytes, request time "
                + System.getProperty("sun.net.httpserver.maxReqTime") + " s, response time "
                + System.getProperty("sun.net.httpserver.maxRspTime") + " s");
        // [city build rights 2026-10-23] cityRights=<file>, default clan_build_ranks.properties next to the log (= data/, where the GL's
        // -Ddfhost.cityRights.file default ../clan_build_ranks.properties from data/dev points too)
        h.cityRanks = new dfhost.holdings.CityBuildRanks(new File(opt(a, "cityRights", new File(new File(opt(a, "log", dfhost.Home.path("data/clanweb.log")))
                .getAbsoluteFile().getParentFile(), "clan_build_ranks.properties").getPath())));
        h.log("clanweb: city building ranks in " + h.cityRanks.file().getAbsolutePath());
        // [release 2026-10-21] HTTPS for the launcher API and the account pages (passwords): https=<port> tlsKeystore=<PKCS12>
        // tlsPasswordFile=<file with the keystore password>. A broken TLS setup stops the process (better than silently
        // running without the secure port the launchers expect).
        int https = Integer.parseInt(opt(a, "https", "0"));
        javax.net.ssl.SSLContext tls = null;
        String tlsFp = null;
        if (https > 0) {
            String ks = opt(a, "tlsKeystore", null), kp = opt(a, "tlsPasswordFile", null);
            if (ks == null || kp == null) {
                throw new IllegalArgumentException("https= needs tlsKeystore= and tlsPasswordFile=");
            }
            StringBuilder fp = new StringBuilder();
            tls = loadTls(new File(ks), AccountWeb.Options.readSecret(new File(kp)).toCharArray(), fp);
            tlsFp = fp.toString();
        }
        if (!"false".equalsIgnoreCase(AccountWeb.Options.opt(a, "accountApi", "true"))) {
            try {
                AccountWeb.Options ao = AccountWeb.Options.from(a);
                ao.tlsFingerprint = tlsFp;
                h.accountWeb = new AccountWeb(ao, new AccountLog(h));
            } catch (Exception e) {
                h.log("clanweb: account API NOT started: " + e);
            }
        }
        // [delivery 2026-10-22] server content publishing: content=<folder> (missing folder = nothing published, only the
        // signed official files are passed through), contentCache=<file>, contentScanSeconds=<n> (0 = only start + RELOAD)
        String patchRootOpt = opt(a, "patchRoot", null);
        h.contentWeb = new ContentWeb(new File(opt(a, "content", dfhost.Home.path("Source/server_host/server_content"))),
                new File(opt(a, "contentCache", dfhost.Home.path("data/content_cache.tsv"))),
                patchRootOpt == null ? null : new File(patchRootOpt), Integer.parseInt(opt(a, "contentScanSeconds", "0")),
                new AccountLog(h));
        // [server identity 2026-10-23] this server's own signing key, made on the first start (signingKey=, default
        // <secrets>/server_signing_key.json next to the TLS password file); launchers trust it on first use
        String skf = opt(a, "signingKey", null);
        File keyFile = skf != null ? new File(skf) : (opt(a, "tlsPasswordFile", null) != null
                ? new File(new File(opt(a, "tlsPasswordFile", ".")).getAbsoluteFile().getParentFile(), "server_signing_key.json") : null);
        if (keyFile != null && !"none".equals(skf)) {
            try {
                ServerKey sk = ServerKey.loadOrCreate(keyFile);
                h.contentWeb.setKey(sk);
                h.log("clanweb: server signing key " + sk.publicHex().substring(0, 16) + "... (" + keyFile + ")");
            } catch (Exception e) {
                h.log("clanweb: server signing key NOT available (" + e + ") - content is published unsigned");
            }
        }
        h.contentWeb.start();
        HttpHandler handler = new HttpHandler() {
            public void handle(HttpExchange x) throws IOException {
                h.serve(x);
            }
        };
        // [df64 private 2026-10-28] bind=<address> (default: all interfaces, as before); the private x64 stack passes 127.0.0.1
        String bindAddr = opt(a, "bind", "");
        InetSocketAddress httpAddr = bindAddr.length() == 0 ? new InetSocketAddress(http) : new InetSocketAddress(bindAddr, http);
        HttpServer server = HttpServer.create(httpAddr, 256);   // [delivery v2] backlog 64 -> 256 (a burst of launcher connections)
        server.createContext("/", handler);
        server.setExecutor(Executors.newFixedThreadPool(32));   // 8 before the account API: patch downloads must not starve the clan pages
        server.start();
        h.log("clanweb: http on " + (bindAddr.length() == 0 ? "port " + http : String.valueOf(httpAddr)) + ", webgate node " + WEBGATE_NODE + " at " + opt(a, "webgate", "127.0.0.1:31107") + ", own node " + h.ownNode);
        HttpsServer secure = null;
        if (tls != null) {
            secure = HttpsServer.create(bindAddr.length() == 0 ? new InetSocketAddress(https) : new InetSocketAddress(bindAddr, https), 256);
            final javax.net.ssl.SSLContext ctx = tls;
            secure.setHttpsConfigurator(new HttpsConfigurator(ctx) {
                public void configure(HttpsParameters p) {
                    javax.net.ssl.SSLParameters sp = ctx.getDefaultSSLParameters();
                    sp.setProtocols(modernProtocols(ctx.getSupportedSSLParameters().getProtocols()));
                    sp.setNeedClientAuth(false);
                    p.setSSLParameters(sp);
                }
            });
            secure.createContext("/", handler);
            // [launcher 1.1.1] 64 (16 before): patch downloads (maxPatchDownloads, 48) must leave threads for logins / the API.
            // Keep-alive: com.sun.net.httpserver keeps HTTP/1.1 connections open between requests (Content-Length on every
            // answer); an idle connection holds no pool thread and is closed after sun.net.httpserver.idleInterval (30 s).
            secure.setExecutor(Executors.newFixedThreadPool(Integer.parseInt(opt(a, "httpsThreads", "64"))));
            secure.start();
            h.log("clanweb: https on port " + https + ", certificate SHA-256 " + tlsFp);
        }
        // [server browser 2026-10-22] public listing on the master server list (opt-in: listing.properties enabled=true)
        String listing = opt(a, "listing", "");
        if (listing.length() > 0) {
            if (h.accountWeb == null || secure == null) {
                h.log("clanweb: listing: needs the account API and https= - public listing NOT started");
            } else {
                String lsf = opt(a, "listingSecret", null);
                File secretFile = lsf != null ? new File(lsf) : new File(new File(opt(a, "tlsPasswordFile", ".")).getAbsoluteFile().getParentFile(),
                        "listing_secret.txt");
                MasterAnnouncer.start(new File(listing), secretFile, h.accountWeb, tlsFp, http, https, new AccountLog(h));
            }
        }
        long maxSec = Long.parseLong(opt(a, "maxSeconds", "0"));
        long end = maxSec > 0 ? System.currentTimeMillis() + maxSec * 1000 : Long.MAX_VALUE;
        while (System.currentTimeMillis() < end) {
            Thread.sleep(60000);
            h.log("clanweb report: requests=" + h.requests + " answered=" + h.answered + " timeouts=" + h.timeouts +  " doubles=" + h.doubles + " " + h.limitsReport() + " links=" + h.links.report()
                    + (h.accountWeb == null ? "" : "; " + h.accountWeb.report())
                    // [delivery v2] connections the JDK server tracks (must fall back to ~0 when idle: leak check)
                    + "; conns http=" + DownloadGate.trackedConnections(server) + (secure == null ? "" : " https=" + DownloadGate.trackedConnections(secure)));
        }
        server.stop(0);
        if (secure != null) {
            secure.stop(0);
        }
        h.links.close();
    }

    /**
     * [audit3 L1-11] JDK HTTP server request / response time bounds (seconds; maxReqTime= / maxRspTime=, or the -D system
     * properties themselves): a client that sends its request (headers + body) slower than maxReqTime is disconnected instead
     * of holding a pool thread; maxRspTime bounds handler + response, generous because it also covers patch downloads.
     */
    static void httpTimeouts(Map<String, String> a) {
        String[][] kv = {{"maxReqTime", "20"}, {"maxRspTime", "3600"}};
        for (String[] e : kv) {
            String p = "sun.net.httpserver." + e[0];
            if (System.getProperty(p) == null) {
                System.setProperty(p, opt(a, e[0], e[1]));
            }
        }
    }

    /** TLS 1.2 / 1.3 only (whatever of them this JVM has). */
    static String[] modernProtocols(String[] supported) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (String p : supported) {
            if (p.equals("TLSv1.2") || p.equals("TLSv1.3")) {
                out.add(p);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("this JVM supports neither TLSv1.2 nor TLSv1.3");
        }
        return out.toArray(new String[out.size()]);
    }

    /**
     * The server certificate + key from a PKCS12 keystore (one key entry; Source/server_host/tools/make_release_secrets.py makes it).
     * {@code fpOut} receives the certificate's SHA-256 fingerprint (upper hex, no separators) that launchers pin.
     */
    static javax.net.ssl.SSLContext loadTls(File keystore, char[] pw, StringBuilder fpOut) throws Exception {
        java.security.KeyStore ks = java.security.KeyStore.getInstance("PKCS12");
        InputStream in = new java.io.FileInputStream(keystore);
        try {
            ks.load(in, pw);
        } finally {
            in.close();
        }
        String alias = null;
        for (java.util.Enumeration<String> e = ks.aliases(); e.hasMoreElements();) {
            String al = e.nextElement();
            if (ks.isKeyEntry(al)) {
                alias = al;
                break;
            }
        }
        if (alias == null) {
            throw new IllegalArgumentException("no key entry in " + keystore);
        }
        java.security.cert.Certificate cert = ks.getCertificate(alias);
        fpOut.append(sha256Hex(cert.getEncoded()));
        javax.net.ssl.KeyManagerFactory kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);
        javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    static String sha256Hex(byte[] b) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder s = new StringBuilder();
        for (byte x : d) {
            s.append(String.format("%02X", x & 0xff));
        }
        return s.toString();
    }

    /** (named class: the account store and API log into clanweb.log) */
    static final class AccountLog implements dfhost.frontend.AccountStore.Log {
        private final ClanWebHost h;

        AccountLog(ClanWebHost h) {
            this.h = h;
        }

        public void log(String msg) {
            h.log("clanweb: " + msg);
        }
    }

    public AccountWeb accountWeb() {
        return accountWeb;
    }

    static String opt(Map<String, String> a, String k, String d) {
        return a.containsKey(k) ? a.get(k) : d;
    }

    public ClanWebHost(int ownNode, String webgateAddr, String logFile, boolean raw, long replyTimeoutMs) throws Exception {
        this(ownNode, webgateAddr, logFile, raw, replyTimeoutMs, null, null);
    }

    /**
     * @param staticDir served as /static/NAME.png (the brand art, converted from data/dev/dfdata/texture/dds/gui/dfui/brand)
     * @param xmlDump   when not empty, the decoded XML of every answered request is kept there as OWNER_REQUEST.xml (session key
     *                  masked), the input for {@link ClanSamples}
     */
    public ClanWebHost(int ownNode, String webgateAddr, String logFile, boolean raw, long replyTimeoutMs, String staticDir, String xmlDump) throws Exception {
        this.ownNode = ownNode;
        this.staticDir = staticDir == null || staticDir.length() == 0 ? null : new File(staticDir);
        this.xmlDir = xmlDump == null || xmlDump.length() == 0 ? null : new File(xmlDump);
        this.rawDefault = raw;
        this.replyTimeoutMs = replyTimeoutMs;
        File lf = new File(logFile);
        if (lf.getParentFile() != null) {
            lf.getParentFile().mkdirs();
        }
        log = new PrintWriter(new OutputStreamWriter(new FileOutputStream(lf, true), "UTF-8"), true);
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        links = new NodeLinks(ownNode, WEBGATE_NODE + "=" + webgateAddr, null, this);
    }

    // ------------------------------------------------------------------ node link side

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        if (f.proxyId != P_KHW) {
            log("clanweb: ignoring frame proxy " + f.proxyId + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
            return;
        }
        try {
            Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
            String xml = (String) msgs.get(m, "krX");
            LinkedBlockingQueue<String> q = pending.get(f.dst);
            if (q == null) {
                log("clanweb: 261 for unknown request " + Guid.str(f.dst) + " (" + (xml == null ? -1 : xml.length()) + " chars)");
                return;
            }
            q.offer(xml == null ? "" : xml);
        } catch (Exception e) {
            log("clanweb: cannot decode 261: " + e);
        }
    }

    public void log(String m) {
        log.println(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + m);
    }

    /** Sends one HTTPRequest XML to fin and waits for the 261 answer; null on timeout. */
    public String ask(String remoteHost, String requestUri, Map<String, String> params) throws Exception {
        spaceAsk(remoteHost);
        int id = seq.getAndIncrement();
        long src = Guid.make(ownNode, WEBGATE_OS, id);
        long dst = Guid.make(WEBGATE_NODE, WEBGATE_OS, 1);
        String xml = requestXml(remoteHost, id, requestUri, params);
        LinkedBlockingQueue<String> q = new LinkedBlockingQueue<String>();
        pending.put(src, q);
        try {
            Object m = msgs.create(P_KHW, src, dst);
            msgs.set(m, "krX", xml);
            NodeLink.Frame f = msgs.toFrame(m);
            if (!links.send(WEBGATE_NODE, f)) {
                log("clanweb: no link to the WebGate node");
                return null;
            }
            synchronized (this) {
                requests++;
            }
            String reply = q.poll(replyTimeoutMs, TimeUnit.MILLISECONDS);
            // some journal harvesters answer twice within a millisecond (a short message, then the page): a short first answer
            // waits briefly for a second one and the longer answer wins
            if (reply != null && reply.length() < 4000) {
                String more;
                while ((more = q.poll(200, TimeUnit.MILLISECONDS)) != null) {
                    synchronized (this) {
                        doubles++;
                    }
                    log("clanweb: request " + Guid.str(src) + " answered twice (" + reply.length() + " then " + more.length() + " chars), keeping the longer");
                    dumpXml(params, "_short", unwrap(reply.length() >= more.length() ? more : reply));
                    if (more.length() > reply.length()) {
                        reply = more;
                    }
                }
            }
            synchronized (this) {
                if (reply == null) {
                    timeouts++;
                } else {
                    answered++;
                }
            }
            return reply;
        } finally {
            pending.remove(src);
            if (remoteHost != null) {
                lastAsk.put(remoteHost, System.currentTimeMillis());   // the gap also counts from the answer (fin's game clock lags)
            }
        }
    }

    /**
     * [audit3 L1-11] fin drops (no answer) a request of a RemoteHost that comes within 0.1 s of its previous one: waits until
     * ASK_GAP_MS have passed since this address's last ask (one clan page per address is in flight, so at most a short sleep).
     */
    void spaceAsk(String remoteHost) throws InterruptedException {
        if (remoteHost == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastAsk.get(remoteHost);
        if (last != null && now - last < ASK_GAP_MS) {
            Thread.sleep(ASK_GAP_MS - (now - last));
            now = System.currentTimeMillis();
        }
        lastAsk.put(remoteHost, now);
        if (lastAsk.size() > 4096) {
            for (Map.Entry<String, Long> e : lastAsk.entrySet()) {
                if (now - e.getValue() > ASK_GAP_MS) {
                    lastAsk.remove(e.getKey());
                }
            }
        }
    }

    /** True for the parameter names fin would read as its own request elements (case ignored). */
    static boolean reserved(String name) {
        for (String r : RESERVED) {
            if (r.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** [audit3 L1-09] Removes RemoteHost / RequestID / RequestURI from client parameters; returns how many were removed. */
    static int stripReserved(Map<String, String> params) {
        int n = 0;
        for (java.util.Iterator<String> it = params.keySet().iterator(); it.hasNext();) {
            if (reserved(it.next())) {
                it.remove();
                n++;
            }
        }
        return n;
    }

    static String requestXml(String remoteHost, int id, String uri, Map<String, String> params) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<HTTPRequest>");
        sb.append("<RemoteHost Value=\"").append(esc(remoteHost)).append("\"/>");
        sb.append("<RequestID Value=\"").append(id).append("\"/>");
        sb.append("<RequestURI Value=\"").append(esc(uri)).append("\"/>");
        sb.append("<Parameters>");
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (reserved(e.getKey())) {
                continue;   // [audit3 L1-09] fin's map would let it overwrite the real element (every caller, CityBuildPage too)
            }
            sb.append("<Parameter Name=\"").append(esc(e.getKey())).append("\" Value=\"").append(esc(e.getValue())).append("\"/>");
        }
        sb.append("</Parameters></HTTPRequest>");
        return sb.toString();
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default:
                    if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                        sb.append(' ');
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    /** RootNode/Data (LZW token list) -> the real XML; anything else is returned as it is. */
    public static String unwrap(String reply) {
        if (reply == null) {
            return null;
        }
        Document d = parse(reply);
        if (d == null) {
            return reply;
        }
        Element root = d.getDocumentElement();
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && n.getNodeName().equals("Data")) {
                Element e = (Element) n;
                String enc = e.hasAttribute("Value") ? e.getAttribute("Value") : e.getTextContent();
                return Lzw.decode(enc);
            }
        }
        return reply;
    }

    public static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setValidating(false);
            // [audit3 L1-29] fin's answers never carry a DOCTYPE: refuse one (no entity expansion, no external entities)
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes("UTF-8")));
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ HTTP side

    void serve(HttpExchange x) throws IOException {
        long t0 = System.currentTimeMillis();
        String path = x.getRequestURI().getPath();
        if (ContentWeb.handles(path) && contentWeb != null) {
            try {
                contentWeb.serve(x);
            } finally {
                x.close();
            }
            return;
        }
        if (AccountWeb.handles(path)) {
            AccountWeb aw = accountWeb;
            if (aw == null) {
                x.sendResponseHeaders(503, -1);
                x.close();
                return;
            }
            try {
                aw.serve(x);
            } finally {
                x.close();
            }
            return;
        }
        Map<String, String> params = new LinkedHashMap<String, String>();
        parseQuery(x.getRequestURI().getRawQuery(), params);
        String remote = x.getRemoteAddress().getAddress().getHostAddress();
        if ("POST".equalsIgnoreCase(x.getRequestMethod())) {
            String body = readClanBody(x.getRequestBody());
            if (body == null) {
                synchronized (this) {
                    tooLarge++;
                }
                log("clanweb: " + remote + " POST " + path + ": body over " + MAX_CLAN_BODY + " bytes - 413");
                sendText(x, 413, "Request too large.");
                return;
            }
            parseQuery(body, params);
        }
        if (stripReserved(params) > 0) {
            synchronized (this) {
                stripped++;
            }
        }
        // [audit3 L1-36] a key of any other shape (';', CR/LF, ...) is not a key: never used, never echoed into Set-Cookie
        String pk = params.get("CharacterKey");
        if (pk != null && !KEY_SHAPE.matcher(pk).matches()) {
            params.remove("CharacterKey");
        }
        String cookieKey = cookie(x.getRequestHeaders().getFirst("Cookie"), "dfclankey");
        if (!params.containsKey("CharacterKey") && cookieKey != null && KEY_SHAPE.matcher(cookieKey).matches()) {
            params.put("CharacterKey", cookieKey);
        }
        boolean raw = "true".equals(params.remove("raw")) || rawDefault;
        String html;
        int status = 200;
        try {
            if (path.equals("/favicon.ico")) {
                x.sendResponseHeaders(404, -1);
                x.close();
                return;
            }
            if (path.equals("/style.css")) {
                // versioned by ClanHtml.CSS_VERSION in the page's link, so it may be cached for long
                sendBytes(x, ClanHtml.css().getBytes("UTF-8"), "text/css; charset=UTF-8", "public, max-age=31536000");
                return;
            }
            if (path.startsWith("/static/")) {
                String name = path.substring(8);
                File f = staticDir == null || !name.matches("[A-Za-z0-9_]+\\.png") ? null : new File(staticDir, name);
                if (f == null || !f.isFile()) {
                    x.sendResponseHeaders(404, -1);
                    x.close();
                    return;
                }
                sendBytes(x, readFile(f), "image/png", "public, max-age=86400");
                return;
            }
            if (path.equals("/help") || path.equals("/help/") || path.equals("/help/index.html")) {
                // [help window 2026-11-01] the in-game Help button: static text, no session key
                sendBytes(x, ClanHtml.helpPage().getBytes("UTF-8"), "text/html; charset=UTF-8", "no-cache");
                return;
            }
            int gate = params.containsKey("CharacterKey") ? enterClan(remote) : 0;
            if (!params.containsKey("CharacterKey")) {
                html = ClanHtml.noKeyPage();
            } else if (gate != 0) {
                // [audit3 L1-11] another clan page of this address is still running (429), or all clan slots are busy (503)
                html = ClanHtml.errorPage(gate == 429 ? "Your previous clan page is still loading. Wait a moment and try again."
                        : "The clan pages are busy right now. Try again in a few seconds.", params);
                status = gate;
            } else {
                try {
                if (!params.containsKey("RequestOwner")) {
                    params.put("RequestOwner", "QETUO");   // SFWebGateRequestOwner.CLAN.Value
                }
                if (!params.containsKey("WebGateRequest")) {
                    params.put("WebGateRequest", "1");    // StartPageHarvester
                }
                if (String.valueOf(CityBuildPage.REQ).equals(params.get("WebGateRequest")) && !ClanHtml.isJournal(params)) {
                    // [city build rights 2026-10-23] local page (no game handler): asks the game's members / overview / ranks handlers itself
                    html = CityBuildPage.render(this, cityRanks, remote, path, params);
                    log("clanweb: " + remote + " " + x.getRequestMethod() + " " + path + " " + ClanHtml.describe(params) + " -> city building page in "
                            + (System.currentTimeMillis() - t0) + " ms");
                } else {
                String reply = ask(remote, path, params);
                String xml = unwrap(reply);
                log("clanweb: " + remote + " " + x.getRequestMethod() + " " + path + " " + ClanHtml.describe(params) + " -> "
                        + (reply == null ? "TIMEOUT" : (xml.length() + " chars" + (reply.length() != xml.length() ? " (lzw " + reply.length() + ")" : "")))
                        + " in " + (System.currentTimeMillis() - t0) + " ms");
                if (reply == null) {
                    html = ClanHtml.errorPage("The clan server (WebGate node) did not answer within " + replyTimeoutMs / 1000 + " s.", params);
                    status = 504;
                } else {
                    dumpXml(params, "", xml);
                    html = ClanHtml.render(xml, params, raw);
                }
                }
                } finally {
                    leaveClan(remote);
                }
            }
        } catch (Exception e) {
            log("clanweb: error serving " + path + ": " + e);
            html = ClanHtml.errorPage("Error: " + e, params);
            status = 500;
        }
        byte[] body = html.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        x.getResponseHeaders().set("Cache-Control", "no-cache");
        if (params.containsKey("CharacterKey")) {
            // [audit3 L1-36] the key has KEY_SHAPE here (checked above); not readable by scripts, not sent cross-site
            x.getResponseHeaders().set("Set-Cookie", "dfclankey=" + params.get("CharacterKey") + "; Path=/; HttpOnly; SameSite=Strict");
        }
        x.sendResponseHeaders(status, body.length);
        OutputStream out = x.getResponseBody();
        out.write(body);
        out.close();
    }

    /** [audit3 L1-11] 0 = this address may ask now (a slot is held: call leaveClan), else the HTTP status to answer with. */
    int enterClan(String remote) {
        if (inFlight.putIfAbsent(remote, Boolean.TRUE) != null) {
            synchronized (this) {
                busyIp++;
            }
            return 429;
        }
        if (!clanSlots.tryAcquire()) {
            inFlight.remove(remote);
            synchronized (this) {
                busyAll++;
            }
            return 503;
        }
        return 0;
    }

    void leaveClan(String remote) {
        clanSlots.release();
        inFlight.remove(remote);
    }

    /** [audit3 L1-10] The clan POST body (UTF-8), or null when it is longer than MAX_CLAN_BODY (reading stops there). */
    static String readClanBody(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            if (bo.size() > MAX_CLAN_BODY) {
                return null;
            }
        }
        return new String(bo.toByteArray(), "UTF-8");
    }

    static void sendText(HttpExchange x, int status, String text) throws IOException {
        byte[] b = text.getBytes("UTF-8");
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        x.getResponseHeaders().set("Connection", "close");
        x.sendResponseHeaders(status, b.length);
        OutputStream out = x.getResponseBody();
        out.write(b);
        out.close();
    }

    /** Counters of the hardening above, for the minute report. */
    synchronized String limitsReport() {
        return "busyIp=" + busyIp + " busyAll=" + busyAll + " stripped=" + stripped + " tooLarge=" + tooLarge;
    }

    static void sendBytes(HttpExchange x, byte[] body, String type, String cache) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", cache);
        x.sendResponseHeaders(200, body.length);
        OutputStream out = x.getResponseBody();
        out.write(body);
        out.close();
    }

    static byte[] readFile(File f) throws IOException {
        InputStream in = new java.io.FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream((int) f.length());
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

    /** Keeps the decoded XML of a request (session key masked) as OWNER_REQUEST[suffix].xml, the request parameters in a comment. */
    void dumpXml(Map<String, String> params, String suffix, String xml) {
        if (xmlDir == null || xml == null) {
            return;
        }
        try {
            String key = params.get("CharacterKey");
            String body = xml;
            if (key != null && key.length() > 3) {
                body = body.replace(key, "MASKED");
            }
            Map<String, String> p = new LinkedHashMap<String, String>(params);
            p.remove("CharacterKey");
            StringBuilder q = new StringBuilder();
            for (Map.Entry<String, String> e : p.entrySet()) {
                q.append(q.length() == 0 ? "" : "&").append(e.getKey()).append('=').append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
            }
            int decl = body.startsWith("<?xml") ? body.indexOf("?>") + 2 : 0;
            body = body.substring(0, decl) + "\n<!-- params: " + q.toString().replace("--", "- -") + " -->\n" + body.substring(decl);
            // [audit3 L1-29] one file per known owner and numeric request id only (bounded: 3 x 1000 x 2), never a client-chosen name
            String owner = params.get("RequestOwner"), req = params.get("WebGateRequest");
            if (owner == null || req == null || !DUMP_OWNER.matcher(owner).matches() || !req.matches("[0-9]{1,3}")) {
                return;
            }
            xmlDir.mkdirs();
            String name = owner + "_" + req + suffix + ".xml";
            OutputStream out = new FileOutputStream(new File(xmlDir, name));
            try {
                out.write(body.getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (Exception e) {
            log("clanweb: cannot keep the XML: " + e);
        }
    }

    static void parseQuery(String q, Map<String, String> into) {
        if (q == null || q.length() == 0) {
            return;
        }
        for (String kv : q.split("&")) {
            if (kv.length() == 0) {
                continue;
            }
            int eq = kv.indexOf('=');
            try {
                String k = URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), "UTF-8");
                String v = eq < 0 ? "" : URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
                if (k.length() > 0 && !hasControl(k)) {   // [audit3 L1-36] a name with CR/LF/control chars is dropped (log lines)
                    into.put(k, v);
                }
            } catch (Exception e) {
                // skip a malformed pair
            }
        }
    }

    static boolean hasControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                return true;
            }
        }
        return false;
    }

    static String cookie(String header, String name) {
        if (header == null) {
            return null;
        }
        for (String c : header.split(";")) {
            c = c.trim();
            if (c.startsWith(name + "=")) {
                return c.substring(name.length() + 1);
            }
        }
        return null;
    }

    public NodeLinks links() {
        return links;
    }

    public List<Integer> connectedNodes() {
        return links.connectedNodes();
    }
}
