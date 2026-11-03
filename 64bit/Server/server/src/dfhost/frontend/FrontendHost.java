package dfhost.frontend;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import dfhost.cluster.NodeLink;
import dfhost.net.FrontendListener;
import dfhost.net.Handshake;
import dfhost.net.Record;
import dfhost.net.ServerSideHandshake;
import dfhost.net.TransportPackets;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * The Frontend host: owns the client sockets (dfhost.net.FrontendListener, port 21000) and bridges them to
 * our node hosts over NodeLinks, doing the login steps of notes/login_sequence.md section 8. It runs no game
 * logic. See notes/frontend_host_impl.md.
 *
 * <pre>
 * java -cp "Source/server_host/classes;Build/All/test1048.jar" -Ddfhost.password=testpass
 *      -Ddfhost.peers=101=127.0.0.1:31101 -Ddfhost.listenPort=300@31001 dfhost.frontend.FrontendHost
 * </pre>
 * Every -Ddfhost.X=v may also be given as {@code --X v}. Properties: see {@link Config#fromSystemProperties()}.
 */
public final class FrontendHost implements ServerSideHandshake.SetupHook, FrontendListener.ApplicationHandler,
        FrontendListener.CloseHandler, NodeLinks.Sink {

    /** All settings; {@link #fromSystemProperties()} documents the property names and defaults. */
    public static final class Config {
        public int clientPort = 21000;
        public String bind = "0.0.0.0";
        /** Our own NodeID (frontend1.xml: 1); also the node of {@link #frontendGuid}. */
        public int nodeId = 1;
        public String peers = "";
        public String listen = "";
        /** Fixed password accepted for any account that has no password of its own (null = none). */
        public String password;
        public boolean allowEmptyPassword = false;
        public File accountsFile = new File(dfhost.Home.path("Source/server_host/accounts/accounts.properties"));
        public boolean autoCreateAccounts = true;
        /** Accept a lobby CharacterID the account does not own yet (and record it). */
        public boolean trustClientCharacter = false;
        /**
         * [launcher 1.1.9, Source/notes/launcher_redesign.md] client version check at login: launchers 1.1.9+ put
         * "dfi1:&lt;first 16 hex of the SHA-256 of the base manifest they synced&gt;" (or "dfi1:dev" for the owner's dev install)
         * into the lobby token. off = no check; warn (default) = log a mismatch, let it in; strict = refuse a client that is
         * not on exactly this server's base (a dev client only for staff accounts, accessLevel &gt;= 15).
         */
        public String clientCheck = "warn";
        /** The patch root whose manifest.json is this server's base (default dist/patchroot of the install root; in the workspace
         *  the 32-bit publish tree; the 64-bit stack sets no patch root). */
        public File patchRoot = new File(dfhost.Home.path("dist/patchroot"));
        /** Access level (SFPlayerAccessLevelType ordinal, 16 = ADMIN) for new accounts. */
        public int accessLevel = 0;
        public long gldGuid = Guid.make(101, 8, 8);
        /** Source GUID of the Frontend's own 269/258 messages; the gld answers 269 to it. [I] */
        public long frontendGuid = Guid.make(1, 1800, 1);
        public long gldTimeoutMs = 5000;
        /** On a gld timeout use jE(M) (or defaultServerNode for M = 0) instead of refusing the login. */
        public boolean gldFallback = false;
        public int defaultServerNode = 300;
        /** When 258 cmq{connect} is sent: "setup" (right after 2008) or "bna" (on the client's first 264). */
        public String cmqOn = "setup";
        public int clientNodeMin = 1024, clientNodeMax = 2047;
        public boolean rabbit = false;
        public String fileKeysXml = dfhost.Home.path("Build/All/Bin/standalone.xml");
        public String logFile = dfhost.Home.path("data/frontend_host.log");
        /** proxy_table.csv for the record codec's type set (null = permissive). */
        public String recordTypesCsv = dfhost.Home.path("Source/catalog/proxy_table.csv");
        public String setupText = "";
        /** Decode every forwarded record with ProxyCodec and log the fields (validation / debugging). */
        public boolean decodeAll = false;
        /** Log one line per node frame (client records are always logged by FrontendListener). */
        public boolean logFrames = false;    // [performance 2026-10-24] was true; follows dfhost.logRecords
        public boolean logRecords = false;   // [performance 2026-10-24] per-record client lines (FrontendListener), opt-in
        public boolean echoToStdout = true;
        public int dumpBytes = 32;
        public long fileKeyDelayMs = 300;
        public int maxSeconds = 0;
        /** Answer undeliverable records with 270 dky to their sender (notes/frontend_services_impl.md 5). */
        public boolean bounces = true;
        /** At most this many 270 bounces per second (the rest are counted). */
        public int bounceRate = 200;
        /**
         * Nodes that receive pseudo-node 65534 broadcasts ("every GameLogic node but the sender"); empty = every
         * connected node link except the gld (101) and the native gates 103/104/105.
         */
        public String broadcastNodes = "";
        /**
         * [account system 2026-10-21] Status file for the web gate's /api/status "online" count, rewritten every
         * {@link #statusIntervalMs} (null = none). Default from properties: data/frontend_status.properties for the live client
         * port 21000, data/frontend_status_PORT.properties for a test Frontend, so a test stack never overwrites the live one.
         */
        public File statusFile = null;
        public long statusIntervalMs = 10000;
        /**
         * [multi-character 2026-10-23, notes/account_system.md 12] characters per account (0 = no limit): a creation login
         * (M = 0) or a 262 evo at the limit is refused with a clear message. Default AccountStore.maxCharactersPerAccount().
         */
        public int maxCharactersPerAccount = AccountStore.maxCharactersPerAccount();
        /** A 262 evo with no 263 akj / 265 fjo back within this time is failed by the Frontend (0 = never). */
        public long createTimeoutMs = 60000;

        /**
         * <pre>
         * dfhost.clientPort (21000)  dfhost.bind (0.0.0.0)  dfhost.nodeId (1)
         * dfhost.peers ("")          e.g. 101=127.0.0.1:31101,300=127.0.0.1:31300 (we connect out)
         * dfhost.listenPort ("")     e.g. 31001 or 300@31001,400@31002 (each port accepts one node link)
         * dfhost.password            fixed password for any account without its own
         * dfhost.passwordFile        same, read from a file (first line); wins over dfhost.password; keeps it out of ps
         * dfhost.allowEmptyPassword (false)
         * dfhost.accounts            (Source/server_host/accounts/accounts.properties)
         * dfhost.autoCreateAccounts (true)   dfhost.trustClientCharacter (false)   dfhost.accessLevel (0)
         * dfhost.gldAddress (101,8,8)        dfhost.frontendGuid (1,1800,1)
         * dfhost.gldTimeoutMs (5000)         dfhost.gldFallback (false)   dfhost.defaultServerNode (300)
         * dfhost.cmqOn (setup | bna)         dfhost.clientNodeRange (1024-2047)
         * dfhost.cipher (rc4 | rabbit)       dfhost.filekeys (Build/All/Bin/standalone.xml)
         * dfhost.log (data/frontend_host.log)   dfhost.recordTypes (Source/catalog/proxy_table.csv, "" = permissive)
         * dfhost.setupText ("")  dfhost.decodeAll (false)  dfhost.logFrames (= dfhost.logRecords)  dfhost.dump (32)
         * [performance 2026-10-24, notes/performance.md] dfhost.logRecords (false): one line per client record in/out and per
         *                    node frame (the old default, ~1 GB per hour with a few players, written before each record was
         *                    handled); dfhost.log.console (true): echo every line to stdout (= the console log) as well
         * dfhost.filekeyDelay (300)  dfhost.maxSeconds (0 = until Ctrl+C)
         * dfhost.bounces (true)  dfhost.bounceRate (200 per second)  dfhost.broadcastNodes ("" = auto, e.g. 102,300)
         * dfhost.proxy.catalogDir (Source/catalog; read by ProxyTable.loadDefault)
         * dfhost.statusFile (data/frontend_status.properties on port 21000, data/frontend_status_PORT.properties otherwise;
         *                    "" = off)   dfhost.statusIntervalMs (10000)
         * dfhost.maxCharactersPerAccount (4, 0 = no limit)   dfhost.createTimeoutMs (60000, 0 = never)
         * </pre>
         */
        public static Config fromSystemProperties() {
            Config c = new Config();
            c.clientPort = Integer.getInteger("dfhost.clientPort", c.clientPort);
            c.bind = System.getProperty("dfhost.bind", c.bind);
            c.nodeId = Integer.getInteger("dfhost.nodeId", c.nodeId);
            c.peers = System.getProperty("dfhost.peers", c.peers);
            c.listen = System.getProperty("dfhost.listenPort", c.listen);
            c.password = System.getProperty("dfhost.password", c.password);
            // dfhost.passwordFile keeps the shared secret out of the process list (wins over dfhost.password; first line, BOM/CRLF tolerant)
            String pwFile = System.getProperty("dfhost.passwordFile");
            if (pwFile != null && pwFile.trim().length() > 0) {
                c.password = dfhost.webgate.AccountWeb.Options.readSecret(new File(pwFile.trim()));
            }
            c.allowEmptyPassword = bool("dfhost.allowEmptyPassword", c.allowEmptyPassword);
            c.accountsFile = new File(System.getProperty("dfhost.accounts", c.accountsFile.getPath()));
            c.autoCreateAccounts = bool("dfhost.autoCreateAccounts", c.autoCreateAccounts);
            c.trustClientCharacter = bool("dfhost.trustClientCharacter", c.trustClientCharacter);
            c.clientCheck = System.getProperty("dfhost.clientCheck", c.clientCheck).trim().toLowerCase(java.util.Locale.ROOT);
            c.patchRoot = new File(System.getProperty("dfhost.patchRoot", c.patchRoot.getPath()));
            c.accessLevel = Integer.getInteger("dfhost.accessLevel", c.accessLevel);
            c.gldGuid = Guid.parse(System.getProperty("dfhost.gldAddress", "101,8,8"));
            c.frontendGuid = Guid.parse(System.getProperty("dfhost.frontendGuid", c.nodeId + ",1800,1"));
            c.gldTimeoutMs = Long.getLong("dfhost.gldTimeoutMs", c.gldTimeoutMs);
            c.gldFallback = bool("dfhost.gldFallback", c.gldFallback);
            c.defaultServerNode = Integer.getInteger("dfhost.defaultServerNode", c.defaultServerNode);
            c.cmqOn = System.getProperty("dfhost.cmqOn", c.cmqOn);
            String range = System.getProperty("dfhost.clientNodeRange");
            if (range != null) {
                String[] r = range.split("-");
                c.clientNodeMin = Integer.parseInt(r[0].trim());
                c.clientNodeMax = Integer.parseInt(r[1].trim());
            }
            c.rabbit = "rabbit".equalsIgnoreCase(System.getProperty("dfhost.cipher", "rc4"));
            c.fileKeysXml = System.getProperty("dfhost.filekeys", c.fileKeysXml);
            c.logFile = System.getProperty("dfhost.log", c.logFile);
            c.recordTypesCsv = System.getProperty("dfhost.recordTypes", c.recordTypesCsv);
            if (c.recordTypesCsv != null && c.recordTypesCsv.length() == 0) {
                c.recordTypesCsv = null;
            }
            c.setupText = System.getProperty("dfhost.setupText", c.setupText);
            c.decodeAll = bool("dfhost.decodeAll", c.decodeAll);
            c.logRecords = bool("dfhost.logRecords", c.logRecords);
            c.logFrames = bool("dfhost.logFrames", c.logRecords);
            c.echoToStdout = bool("dfhost.log.console", c.echoToStdout);
            c.dumpBytes = Integer.getInteger("dfhost.dump", c.dumpBytes);
            c.fileKeyDelayMs = Long.getLong("dfhost.filekeyDelay", c.fileKeyDelayMs);
            c.maxSeconds = Integer.getInteger("dfhost.maxSeconds", c.maxSeconds);
            c.bounces = bool("dfhost.bounces", c.bounces);
            c.bounceRate = Integer.getInteger("dfhost.bounceRate", c.bounceRate);
            c.broadcastNodes = System.getProperty("dfhost.broadcastNodes", c.broadcastNodes);
            String sf = System.getProperty("dfhost.statusFile", dfhost.Home.path("data/frontend_status")
                    + (c.clientPort == 21000 ? "" : "_" + c.clientPort) + ".properties");
            c.statusFile = sf.length() == 0 ? null : new File(sf);
            c.statusIntervalMs = Math.max(1000L, Long.getLong("dfhost.statusIntervalMs", c.statusIntervalMs));
            c.createTimeoutMs = Math.max(0L, Long.getLong("dfhost.createTimeoutMs", c.createTimeoutMs));
            return c;
        }

        private static boolean bool(String k, boolean def) {
            String v = System.getProperty(k);
            return v == null ? def : v.length() == 0 || Boolean.parseBoolean(v);
        }
    }

    private final Config cfg;
    private final int gldNode;
    private FrontendListener listener;
    private NodeLinks links;
    private Msgs msgs;
    private AccountStore store;
    private final Map<Integer, ClientSession> sessions = new ConcurrentHashMap<Integer, ClientSession>();
    private final Map<ServerSideHandshake, ClientSession> byConn = new ConcurrentHashMap<ServerSideHandshake, ClientSession>();
    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<String, AtomicLong>();
    private final MulticastGroups multicast = new MulticastGroups();
    private ConnectionSensors sensors;
    private final AtomicLong bounceWindowStart = new AtomicLong(), bouncesInWindow = new AtomicLong();
    private int nodeCursor;
    private volatile boolean stopped;
    /** [audit3 W1-E L1-30] serialises the duplicate-login scan with sessions.put (beforeSetupResponse). */
    private final Object loginLock = new Object();
    /** [audit3 W1-E L1-14] auth-failure back-off per IP and per account name (port 21000). */
    private final LoginGuard authGuard = new LoginGuard();

    public FrontendHost(Config cfg) {
        this.cfg = cfg;
        this.gldNode = Guid.node(cfg.gldGuid);
        this.nodeCursor = cfg.clientNodeMin;
    }

    public Config config() {
        return cfg;
    }

    public AccountStore accounts() {
        return store;
    }

    public FrontendListener listener() {
        return listener;
    }

    public NodeLinks links() {
        return links;
    }

    public Msgs msgs() {
        return msgs;
    }

    public ClientSession session(int nodeId) {
        return sessions.get(nodeId);
    }

    public List<ClientSession> sessions() {
        return new ArrayList<ClientSession>(sessions.values());
    }

    // ------------------------------------------------------------------ lifecycle

    public synchronized void start() throws IOException {
        store = new AccountStore(cfg.accountsFile, cfg.accessLevel);
        store.setLog(new StoreLog());
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        ingress = new IngressPolicy(new Msgs(new ProxyCodec(msgs.codec().table())), gldNode);   // [audit3 W0-A] own codec instance
        FrontendListener.Options o = new FrontendListener.Options();
        o.port = cfg.clientPort;
        o.bind = cfg.bind;
        o.logFile = cfg.logFile;
        o.fileKeysXml = cfg.fileKeysXml;
        o.rabbit = cfg.rabbit;
        o.serverNodeId = cfg.nodeId;
        o.clientNodeIdBase = cfg.clientNodeMin;   // provisional label only; the setup hook assigns the real NodeID
        o.proxyTable = cfg.recordTypesCsv;
        o.dumpBytes = cfg.dumpBytes;
        o.fileKeyDelayMs = cfg.fileKeyDelayMs;
        o.setupText = cfg.setupText;
        o.echoToStdout = cfg.echoToStdout;
        o.logRecords = cfg.logRecords;
        o.secretProvider = new ServerSideHandshake.SecretProvider() {
            public List<String> secretsFor(String accountName) {
                return FrontendHost.this.secretsFor(accountName);
            }
        };
        o.setupHook = this;
        o.authGuard = authGuard;   // [audit3 W1-E L1-14] (deadlines and pre-auth caps: FrontendListener.Options defaults)
        listener = new FrontendListener(o);
        listener.setApplicationHandler(this);
        listener.setCloseHandler(this);
        log("Frontend host node" + cfg.nodeId + ": gld " + Guid.str(cfg.gldGuid) + ", own GUID " + Guid.str(cfg.frontendGuid)
                + ", " + store.size() + " accounts in " + store.file() + ", client nodes " + cfg.clientNodeMin + ".."
                + cfg.clientNodeMax + ", cmq on " + cfg.cmqOn + ", gld timeout " + cfg.gldTimeoutMs + " ms"
                + (cfg.gldFallback ? " (fallback jE(M))" : "") + ", auto-create accounts " + cfg.autoCreateAccounts
                + ", accounts re-read live when the file changes" + (cfg.statusFile == null ? "" : ", status file " + cfg.statusFile));
        if (clockModesSet()) log("clock modes: " + clockModes().replace('\n', ' '));   // [audit3 W2-B/L4-10; W2-D: only when one is on]
        sensors = new ConnectionSensors(this, msgs, cfg.nodeId, new SensorOut());
        links = new NodeLinks(cfg.nodeId, cfg.peers, cfg.listen, this);
        sensors.start();
        listener.start();
        if (cfg.statusFile != null) {
            Thread t = new StatusWriter();
            t.setDaemon(true);
            t.start();
        }
        if (cfg.createTimeoutMs > 0) {
            Thread w = new CreateWatchdog();
            w.setDaemon(true);
            w.start();
        }
        log("characters per account: " + (cfg.maxCharactersPerAccount > 0 ? "at most " + cfg.maxCharactersPerAccount
                : "no limit") + " (dfhost.maxCharactersPerAccount); creation answer timeout " + cfg.createTimeoutMs + " ms");
        log(ingress.describe());   // [audit3 W0-A]
        for (String m : ingress.drainMessages()) log(m);
        log(authGuard.describe());   // [audit3 W1-E]
    }

    /** (named, not anonymous: keeps FrontendHost$1/$2 stable) Account store messages (reloads) go to the Frontend log. */
    private final class StoreLog implements AccountStore.Log {
        public void log(String msg) {
            FrontendHost.this.log(msg);
        }
    }

    /**
     * [account system 2026-10-21] Writes the status file for the web gate (online count) every statusIntervalMs. Also
     * re-reads the accounts file when it changed, so a registration shows up in the log within one interval.
     */
    private final class StatusWriter extends Thread {
        StatusWriter() {
            super("frontend-status");
        }

        public void run() {
            while (!stopped) {
                try {
                    writeStatus(true);
                } catch (Exception e) {
                    log("status file " + cfg.statusFile + " not written: " + e);
                }
                try {
                    Thread.sleep(cfg.statusIntervalMs);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** Number of client sessions that are not closed (what /api/status reports as "online"). */
    public int onlineCount() {
        int n = 0;
        for (ClientSession s : sessions.values()) {
            if (s.state != ClientSession.State.CLOSED) {
                n++;
            }
        }
        return n;
    }

    /** [audit3 W2-B/L4-10 2026-10-27] the clock corrections this Frontend runs with (status file + startup log line) */
    /** [audit3 W2-D] a clock correction is on (both default off on the main / arena servers: no extra log or status lines there) */
    static boolean clockModesSet() {
        return Boolean.getBoolean("dfhost.movementClock.normalizeReceiverStep") || GankTimerClock.enabled();
    }

    static String clockModes() {
        return "movementClock.normalizeReceiverStep=" + Boolean.getBoolean("dfhost.movementClock.normalizeReceiverStep")
                + "\nmovementClock.receiverStepOffset=" + System.getProperty("dfhost.movementClock.receiverStepOffset", "100")
                + "\ngankTimers.clientClock=" + GankTimerClock.enabled()
                + "\ngankTimers.releaseSeconds=" + GankTimerClock.RELEASE_DELAY;
    }

    /** online=N, time=epoch ms, up=true|false, accounts=N, intervalMs=N (+ clock modes); replaced atomically. */
    void writeStatus(boolean up) throws IOException {
        if (cfg.statusFile == null) {
            return;
        }
        if (up) {
            store.reloadIfChanged();
        }
        String text = "# dfhost Frontend status for the web gate (dfhost.webgate.AccountWeb); rewritten every " + cfg.statusIntervalMs
                + " ms\n" + "online=" + (up ? onlineCount() : 0) + "\ntime=" + System.currentTimeMillis() + "\nup=" + up
                + "\naccounts=" + store.size() + "\nintervalMs=" + cfg.statusIntervalMs + "\nclientPort=" + cfg.clientPort + "\n"
                + (clockModesSet() ? clockModes() + "\n" : "");
        File f = cfg.statusFile;
        if (f.getParentFile() != null) {
            f.getParentFile().mkdirs();
        }
        File tmp = new File(f.getPath() + ".tmp");
        java.io.OutputStream out = new java.io.FileOutputStream(tmp);
        try {
            out.write(text.getBytes("UTF-8"));
        } finally {
            out.close();
        }
        AccountStore.replace(tmp, f);
    }

    /** The connection-sensor service (266/267/268). */
    ConnectionSensors sensors() {
        return sensors;
    }

    /** (named, not anonymous: keeps FrontendHost$1/$2 stable for a running host while classes are rebuilt) */
    private final class SensorOut implements ConnectionSensors.Out {
        public boolean deliver(int proxyId, byte[] payload, long src, long dst, String what) {
            return deliverOut(proxyId, payload, src, dst, what);
        }

        public void log(String msg) {
            FrontendHost.this.log(msg);
        }
    }

    public void stop() {
        synchronized (this) {
            if (stopped) {
                return;
            }
            stopped = true;
        }
        if (sensors != null) {
            sensors.stop();
        }
        if (listener != null) {
            listener.stop();   // closes every connection -> onClosed -> cmq{dMP=false}
        }
        try {
            Thread.sleep(200);   // let the NodeLink writers flush the disconnects
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log(report());
        try {
            writeStatus(false);
        } catch (Exception e) {
            // best effort: the web gate also treats a stale file as "down"
        }
        if (links != null) {
            links.close();
        }
    }

    public int clientPort() {
        return listener.localPort();
    }

    // ------------------------------------------------------------------ authentication

    List<String> secretsFor(String accountName) {
        List<String> l = new ArrayList<String>();
        AccountStore.Account a = store.get(accountName);
        if (a == null && !cfg.autoCreateAccounts) {
            return l;   // unknown account: no candidate -> "Authentication failed"
        }
        if (a != null && a.secret != null) {
            l.add(a.secret);   // an account's own password (stored hashed, AccountStore) replaces the fixed one
        } else if (cfg.password != null) {
            l.add(Handshake.secretFromPassword(cfg.password));
        }
        if (cfg.allowEmptyPassword) {
            l.add(Handshake.secretFromPassword(""));
        }
        return l;
    }

    // ------------------------------------------------------------------ [launcher 1.1.9] client version check

    private long baseStamp = Long.MIN_VALUE;
    private String baseId, baseVersion;

    /** {first 16 hex of SHA-256(manifest.json), its version} of this server's base, or null (no patch root). */
    synchronized String[] currentBase() {
        File mf = new File(cfg.patchRoot, "manifest.json");
        if (!mf.isFile()) {
            return null;
        }
        long st = mf.lastModified() * 31 + mf.length();
        if (st != baseStamp) {
            try {
                java.io.InputStream in = new java.io.FileInputStream(mf);
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                java.io.ByteArrayOutputStream tail = new java.io.ByteArrayOutputStream();
                try {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        md.update(buf, 0, n);
                        tail.write(buf, 0, n);
                        if (tail.size() > (1 << 20)) {            // keep only the end: the top-level "version" is the last key
                            byte[] t = tail.toByteArray();
                            tail.reset();
                            tail.write(t, t.length - 4096, 4096);
                        }
                    }
                } finally {
                    in.close();
                }
                StringBuilder sb = new StringBuilder();
                for (byte b : md.digest()) {
                    sb.append(String.format("%02x", b & 0xff));
                }
                java.util.regex.Matcher vm = java.util.regex.Pattern.compile("\"version\"\\s*:\\s*\"([^\"]{1,100})\"")
                        .matcher(new String(tail.toByteArray(), "UTF-8"));
                String v = null;
                while (vm.find()) {
                    v = vm.group(1);
                }
                baseId = sb.substring(0, 16);
                baseVersion = v == null ? "?" : v;
                baseStamp = st;
            } catch (Exception e) {
                log("client check: cannot read " + mf + ": " + e);
                return null;
            }
        }
        return new String[] {baseId, baseVersion};
    }

    /** null = the client may log in; else the refusal text (strict) - a mismatch is always logged. */
    String clientVersionProblem(String name, String token, AccountStore.Account a) {
        if ("off".equals(cfg.clientCheck)) {
            return null;
        }
        String[] base = currentBase();
        if (base == null) {
            return null;
        }
        String t = token == null ? "" : token.trim();
        String why;
        if (t.startsWith("dfi1:")) {
            String v = t.substring(5);
            if (v.equals(base[0])) {
                return null;
            }
            if (v.equals("dev")) {
                if (a.accessLevel >= 15) {
                    log("client check: '" + name + "' plays a DEV install (staff account) - allowed");
                    return null;
                }
                why = "a developer install";
            } else {
                why = "client " + v;
            }
        } else {
            why = "no client version (an older launcher, or started without the launcher)";
        }
        log("client check: '" + name + "' has " + why + ", this server runs " + base[1] + " (" + base[0] + ") - "
                + ("strict".equals(cfg.clientCheck) ? "REFUSED" : "allowed (dfhost.clientCheck=" + cfg.clientCheck + ")"));
        if (!"strict".equals(cfg.clientCheck)) {
            return null;
        }
        return "This server runs client " + base[1] + ". Start the game with the Darkfall Infinite launcher - it updates your game "
                + "files to exactly this version.";
    }

    // ------------------------------------------------------------------ SetupHook: 269 before 2008

    public ServerSideHandshake.SetupValues beforeSetupResponse(ServerSideHandshake c, String name) {
        TransportPackets.ConnectionSetupRequest req = c.setupRequest();
        int lobbyM = req == null ? 0 : req.lobbyId;
        AccountStore.Account a;
        try {
            a = store.getOrCreate(name, cfg.autoCreateAccounts);
        } catch (IOException e) {
            log("account store write failed: " + e);
            return ServerSideHandshake.SetupValues.refuse("Account database error");
        }
        if (a == null) {
            return ServerSideHandshake.SetupValues.refuse("Unknown account");
        }
        // [frontend ban 2026-10-30, notes/parity_dbhandlers.md] GM bans: /gm_ban -> call banuser -> dfhost.dbgate.AccountBans
        // (bans.properties next to this accounts file; the original login service refused banned accounts). Expired entries
        // do not refuse; the file is re-read when it changes.
        String banned = dfhost.dbgate.AccountBans.refusal(store.file(), a.accountId);
        if (banned != null) {
            log("login '" + name + "' refused: " + banned);
            count("login refused: account banned", null);
            return ServerSideHandshake.SetupValues.refuse(banned);
        }
        // [launcher 1.1.9] never a client on another base than this server's (cfg.clientCheck)
        String versionProblem = clientVersionProblem(name, req == null ? null : req.token, a);
        if (versionProblem != null) {
            return ServerSideHandshake.SetupValues.refuse(versionProblem);
        }
        // [modern ocean 2026-10-28] a server with -Ddfhost.ocean=modern (dfhost.OceanWaves) takes 64-bit clients only: their
        // launcher's lobby token starts with "df64" (rebuild64\tools\launch_client64.ps1); the 32-bit client (token "dfi1:..." or
        // none) cannot compute the waves and is refused with a clear text. Normal servers: nothing changes.
        dfhost.OceanWaves.readConfig();
        if (dfhost.OceanWaves.modern()) {
            String tok = req == null || req.token == null ? "" : req.token.trim();
            if (!tok.startsWith("df64")) {
                log("login '" + name + "' refused: this server uses the modern ocean and the client (token '" + tok + "') is not the 64-bit client");
                count("login refused: modern ocean needs the 64-bit client", null);
                return ServerSideHandshake.SetupValues.refuse("This server uses the modern ocean - use the 64-bit client.");
            }
        }
        // M is what the client was started with (lobby u32 @0x08 -> 2007 @0x40 -> charGuid (0,M,0)); it must agree
        int m = lobbyM;
        if (m != 0) {
            if (Guid.homeNode(m) < 0) {
                return ServerSideHandshake.SetupValues.refuse("Invalid character id " + m + " (use 0 to create a character)");
            }
            if (!a.owns(m)) {
                AccountStore.Account owner = store.ownerOf(m);
                if (owner != null || !cfg.trustClientCharacter) {
                    return ServerSideHandshake.SetupValues.refuse("Character " + m + " is not on account " + name
                            + " (characters " + a.characters() + "; 0 = create one)");
                }
                try {
                    store.addCharacter(name, m);
                    log("trustClientCharacter: character " + m + " recorded for account '" + name + "'");
                } catch (IOException e) {
                    log("account store write failed: " + e);
                }
            }
        }
        // [multi-character 2026-10-23, notes/account_system.md 12] M = 0 opens character creation: refuse it at the limit
        // here, with a clear text, instead of letting the GameLogic refuse the finished character sheet later.
        if (m == 0 && cfg.maxCharactersPerAccount > 0 && a.characters().size() >= cfg.maxCharactersPerAccount) {
            log("login '" + name + "' (character creation) refused: " + a.characters().size() + " character(s) "
                    + a.characters() + ", limit " + cfg.maxCharactersPerAccount);
            return ServerSideHandshake.SetupValues.refuse(
                    AccountStore.characterLimitMessage(a.characters().size(), cfg.maxCharactersPerAccount));
        }
        // [2026-10-21] SFPlayerAccessLevelType has 23 values: PLAYER 0, GAME_MASTER_01..15, ADMIN 16, TRAINEE 17, NOOB 18,
        // EXPERIENCED 19, SHIFTLEAD 20, LEAD 21, MASTER 22; chat commands register only when acL >= gate, and the gm_*
        // commands are gated at 17..22, so an owner account needs 22, not 16.
        // CORRECTION 00:27: TRAINEE..MASTER are alias fields of GAME_MASTER_xx, not enum constants: values() has 17 entries
        // and the client crashes at SFExecutionStub.initialize (ArrayIndexOutOfBounds 22) on anything above 16. ADMIN = 16 is the max.
        int access = Math.max(0, Math.min(16, a.accessLevel));
        int nodeId;
        ClientSession s;
        // [audit3 W1-E L1-30] the "already connected" scan and the sessions.put are one step: two simultaneous logins of one
        // account (each on its own connection thread) used to both pass the scan
        synchronized (loginLock) {
            for (ClientSession other : sessions.values()) {
                if (other.account.accountId == a.accountId && other.state != ClientSession.State.CLOSED) {
                    count("login refused: account already connected", null);
                    return ServerSideHandshake.SetupValues.refuse("Account is already connected.");
                }
            }
            nodeId = allocateNode();
            if (nodeId < 0) {
                return ServerSideHandshake.SetupValues.refuse("Server full");
            }
            s = new ClientSession(c, nodeId, a, m, access);
            sessions.put(nodeId, s);
            byConn.put(c, s);
        }
        log("login '" + name + "' (gP " + a.accountId + ", M " + m + (m == 0 ? " = character creation" : ", home node "
                + Guid.homeNode(m)) + ") -> client node" + nodeId + "; asking the gld for the server node");
        int lf = queryServerNode(s);
        if (lf <= 0) {
            sessions.remove(nodeId);
            byConn.remove(c);
            s.state = ClientSession.State.CLOSED;
            return ServerSideHandshake.SetupValues.refuse("Login service unavailable");
        }
        if (links.hasLink(lf) && !links.isConnected(lf)) {
            // [multi-character 2026-10-23] the GameLogic is down (2026-10-22 22:08-22:15 UTC on the VPS: a creation sent to
            // the dead GL never got an answer and the client sat on the creation screen). Say so instead of hanging.
            sessions.remove(nodeId);
            byConn.remove(c);
            s.state = ClientSession.State.CLOSED;
            log("login '" + name + "' refused: the link to server node " + lf + " is down (GameLogic not running)");
            return ServerSideHandshake.SetupValues.refuse("The game world is restarting. Try again in a minute.");
        }
        s.serverNode = lf;
        if (m != 0 && lf != Guid.homeNode(m)) {
            log("WARNING: gld answered server node " + lf + " but character " + m + " belongs to node " + Guid.homeNode(m)
                    + " (jE(M)); the GL will compute a different SystemOSGUID for this client (login_sequence 3.1)");
        }
        ServerSideHandshake.SetupValues v = new ServerSideHandshake.SetupValues();
        v.clientNodeId = nodeId;
        v.value34 = lf;
        v.value38 = access;
        v.text = cfg.setupText;
        return v;
    }

    public void afterSetupResponse(ServerSideHandshake c) {
        ClientSession s = byConn.get(c);
        if (s == null) {
            return;
        }
        s.state = ClientSession.State.SETUP_SENT;
        log(s + ": 2008 sent (NodeID " + s.nodeId + ", ServerNodeID " + s.serverNode + ", access " + s.accessLevel
                + "), client system OS " + Guid.str(s.systemOsGuid()));
        if ("setup".equalsIgnoreCase(cfg.cmqOn)) {
            sendCmq(s, true);
        }
    }

    private synchronized int allocateNode() {
        int span = cfg.clientNodeMax - cfg.clientNodeMin + 1;
        for (int i = 0; i < span; i++) {
            int n = nodeCursor;
            nodeCursor = nodeCursor >= cfg.clientNodeMax ? cfg.clientNodeMin : nodeCursor + 1;
            if (!sessions.containsKey(n)) {
                return n;   // next-fit: a freed NodeID is reused only after the cursor wrapped
            }
        }
        return -1;
    }

    /** 269 gxb to the gld and wait for its answer; returns lf, or -1. */
    private int queryServerNode(ClientSession s) {
        long t0 = System.currentTimeMillis();
        try {
            if (!links.hasLink(gldNode)) {
                log("no node link for the gld (node" + gldNode + "); configure -Ddfhost.peers=" + gldNode + "=host:port");
                return fallbackServerNode(s);
            }
            if (!links.awaitConnected(gldNode, cfg.gldTimeoutMs)) {
                log("node link to the gld (node" + gldNode + ") is not connected after " + cfg.gldTimeoutMs + " ms");
                return fallbackServerNode(s);
            }
            Object q = msgs.create(Msgs.P_GXB, cfg.frontendGuid, cfg.gldGuid);
            msgs.set(q, "gP", s.account.accountId);
            msgs.set(q, "M", s.characterId);
            msgs.set(q, "NodeID", s.nodeId);
            msgs.set(q, "lf", 0);
            NodeLink.Frame f = msgs.toFrame(q);
            links.send(gldNode, f);
            log(">> node" + gldNode + " " + msgs.describe(q) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
            long left = cfg.gldTimeoutMs - (System.currentTimeMillis() - t0);
            if (s.gldAnswer.await(Math.max(1, left), TimeUnit.MILLISECONDS)) {
                log("gld answered 269 for client node" + s.nodeId + ": lf = " + s.answeredServerNode + " after "
                        + (s.gldAnsweredAt - t0) + " ms");
                return s.answeredServerNode;
            }
            log("no 269 answer from the gld within " + cfg.gldTimeoutMs + " ms for client node" + s.nodeId);
            return fallbackServerNode(s);
        } catch (Exception e) {
            log("269 query failed: " + e);
            return fallbackServerNode(s);
        }
    }

    private int fallbackServerNode(ClientSession s) {
        if (!cfg.gldFallback) {
            return -1;
        }
        int n = s.characterId != 0 ? Guid.homeNode(s.characterId) : cfg.defaultServerNode;
        log("gldFallback: using server node " + n + " for client node" + s.nodeId);
        return n;
    }

    /** 258 cmq to the gld: connect (dMP=true) or disconnect, with the session's identity. */
    void sendCmq(ClientSession s, boolean connect) {
        try {
            Object m = msgs.create(Msgs.P_CMQ, cfg.frontendGuid, cfg.gldGuid);
            msgs.set(m, "gP", s.account.accountId);
            msgs.set(m, "gS", s.account.name);
            // dMT -> cyr.gR: the forum password; on character creation the gld's board manager runs
            // "Call CreateUser(M, name, .., salt, md5(md5(gR)+salt))" (ewj.java:786-789, jfu.java:88-117). It must
            // not be null (assert); "" is fine. Per account: account.<name>.boardPassword.
            msgs.set(m, "dMT", s.account.boardPassword == null ? "" : s.account.boardPassword);
            msgs.set(m, "dMS", s.accessLevel >= 16);          // isAdmin
            msgs.set(m, "M", s.characterId);
            msgs.set(m, "OO", "");                             // session key: the gld generates it
            msgs.set(m, "dMP", connect);
            msgs.set(m, "dMQ", Math.min(15, s.accessLevel));  // GM level 0..15
            msgs.set(m, "NodeID", s.nodeId);
            // dMR -> cyr.dMR: > 0 makes the GL start the PSO's newbie-protection timer jis.Z(dMR) seconds
            // (euz.java:279-281, jis.java:3163-3182 "Newbie protection set to N seconds"). Per account:
            // account.<name>.newbieProtection (default 0 = none).
            msgs.set(m, "dMR", s.account.newbieProtection);
            NodeLink.Frame f = msgs.toFrame(m);
            if (!links.send(gldNode, f)) {
                log("cannot send 258 cmq: no link to node" + gldNode);
                return;
            }
            if (connect) {
                s.cmqConnectSent = true;
                s.state = ClientSession.State.CONNECTED;
            } else {
                s.cmqDisconnectSent = true;
            }
            log(">> node" + gldNode + " " + msgs.describe(m) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
        } catch (Exception e) {
            log("258 cmq failed: " + e);
        }
    }

    // ------------------------------------------------------------------ client -> nodes

    public void onRecord(ServerSideHandshake c, Record r) {
        ClientSession s = byConn.get(c);
        if (s == null) {
            count("client record without session", "drop " + r.type);
            return;
        }
        s.recordsIn++;
        // [audit3 W0-A 2026-10-27] ingress filter, before anything is forwarded (IngressPolicy; L1-02, L1-05, L1-06)
        // [security pass 2026-11-01] + staff records checked against THIS account's level, server-only records, movement bound to the
        // session character (IngressPolicy.check(ClientSession, ...)); a staff record that passed goes on with ClientTrust.FLAG_STAFF_OK
        boolean[] staffOk = new boolean[1];
        String refused = ingress == null ? null : ingress.check(s, r.type, r.src, r.dst, r.payload, staffOk);
        if (refused != null && refuseIngress(s, r, refused)) return;
        if (ingress != null && ingress.allowLogOnly()) {
            String miss = ingress.allowMiss(s.nodeId, r.type, r.dst);
            if (miss != null) noteAllowMiss(s, r, miss);
        }
        int fwdFlags = staffOk[0] ? dfhost.ClientTrust.FLAG_STAFF_OK : 0;
        {   // [security pass 2026-11-01] log-only data for a later destination binding: records into ANOTHER character's object space
            int dnode = Guid.node(r.dst), dspace = Guid.os(r.dst);
            if (dnode >= 300 && dnode <= 399 && dspace >= 50000 && dspace < 0x100000 && s.characterId != 0 && dspace != s.characterId) {
                count("client -> another character's object space: " + msgs.name(r.type), null);
            }
        }
        if (r.type == P_JEP) logoutGuard(s);   // [revive fix 2026-10-23] a logout must always end on the client
        if (r.type == 799 && Guid.node(r.src) == s.nodeId && Guid.os(r.src) == s.characterId) {
            try {
                Object movement = msgs.get(msgs.decode(r.type, r.payload, r.src, r.dst), "aQa");
                if (movement != null) s.movementClock.observe(msgs.getInt(movement, "vS"), System.nanoTime());
            } catch (Exception e) { count("invalid client movement clock", null); }
        }
        int dn = Guid.node(r.dst), dos = Guid.os(r.dst), dob = Guid.obj(r.dst);
        if (Guid.node(r.src) != s.nodeId && r.src != 0) {
            count("client src node mismatch", "client node" + s.nodeId + " sent src " + Guid.str(r.src));   // (ingress mode off/log only)
        }
        if (dn == s.nodeId && dos == 1 && dob == 1) {
            nativeEndpoint(s, r);
            return;
        }
        if (dn == s.nodeId || dn == ALL_FRONTENDS) {
            // the client's own native services (C,1800,x), or "all Frontends" (65533,1800,x)
            if (dos == Guid.NATIVE_OS && dob == 2 && r.type == Msgs.P_BSU) {
                sensors.onRequest(r.payload, r.src, r.dst, s);
                return;
            }
            notImplemented("client native service " + Guid.str(Guid.make(dn == s.nodeId ? 0 : dn, dos, dob)) + " <- "
                    + msgs.name(r.type), r.type, r.src, r.dst);
            return;
        }
        if (dn == MulticastGroups.GROUP_NODE) {
            multicastSend("client node" + s.nodeId, r.type, r.payload, r.src, r.dst);
            return;
        }
        if (dn == BROADCAST_NODE) {
            broadcast("client node" + s.nodeId, -1, r.type, r.payload, r.src, r.dst);
            return;
        }
        if (Guid.isClientNode(dn)) {
            ClientSession t = sessions.get(dn);
            if (t == null || t.state == ClientSession.State.CLOSED) {
                count("no such client", "client node" + s.nodeId + " -> node" + dn + " " + msgs.name(r.type));
                bounce(r.type, r.src, r.dst, "client node" + dn + " not connected");
                return;
            }
            sendToClient(t, r.type, r.payload, r.src, r.dst);
            return;
        }
        if (dos == Guid.NATIVE_OS && !links.hasLink(dn)) {
            notImplemented("native service " + Guid.str(r.dst) + " <- " + msgs.name(r.type), r.type, r.src, r.dst);
            return;
        }
        if (links.send(dn, new NodeLink.Frame(r.type, fwdFlags, r.src, r.dst, r.payload))) {
            count("client -> node" + dn, null);
            if (cfg.decodeAll) {
                logDecoded("client node" + s.nodeId + " -> node" + dn, r.type, r.payload, r.src, r.dst);
            }
            return;
        }
        if (dn == 103 || dn == 104) {
            notImplemented("DB/storage node" + dn + " <- " + msgs.name(r.type), r.type, r.src, r.dst);
            return;
        }
        count("no node link", "client node" + s.nodeId + " -> node" + dn + " " + msgs.name(r.type) + " dropped");
        bounce(r.type, r.src, r.dst, "no link to node" + dn);
    }

    // ------------------------------------------------------------------ [audit3 W0-A 2026-10-27] ingress filter

    /** null until start(); see IngressPolicy. */
    private volatile IngressPolicy ingress;
    private final AtomicLong ingressLogWindow = new AtomicLong(), ingressLogsInWindow = new AtomicLong();

    public IngressPolicy ingress() {
        return ingress;
    }

    /**
     * A client record the ingress filter objects to: counted ("ingress refused"), logged (account, node, type, src, dst, reason;
     * the first 12 per session, then every 100th, at most 20 lines per second overall). Mode log: true = forwarded anyway (false
     * returned). Mode enforce: dropped (never bounced), and the session is closed after IngressPolicy.closeAfter refusals.
     */
    private boolean refuseIngress(ClientSession s, Record r, String reason) {
        boolean enforce = ingress.mode() == IngressPolicy.Mode.ENFORCE;
        // [security pass 2026-11-01] a refused position report (10 per second) never closes the session by itself
        boolean movement = reason.startsWith("movement");
        int n = movement ? ++s.movementRefused : ++s.ingressRefused;
        count(enforce ? "ingress refused" : "ingress would refuse (mode log)", null);
        count((enforce ? "ingress refused: " : "ingress would refuse: ") + msgs.name(r.type) + " -> " + ingress.destClass(s.nodeId, Guid.node(r.dst)), null);
        for (String m : ingress.drainMessages()) log(m);
        if (n <= 16 || n % 100 == 0) {   // [security 2026-11-01] 12 (was 5), [security pass 2] 16: every probe of SecurityTest is logged
            long now = System.currentTimeMillis(), ws = ingressLogWindow.get();
            if (now - ws >= 1000 && ingressLogWindow.compareAndSet(ws, now)) ingressLogsInWindow.set(0);
            if (ingressLogsInWindow.incrementAndGet() <= 20) {
                log("ingress " + (enforce ? "REFUSED" : "would refuse (mode log)") + " #" + n + " account '" + s.account.name + "' client node"
                        + s.nodeId + " M " + s.characterId + ": " + msgs.name(r.type) + " " + Guid.str(r.src) + " -> " + Guid.str(r.dst) + " ("
                        + reason + ")");
            }
        }
        if (!enforce) return false;
        if (!movement && ingress.closeAfter > 0 && n == ingress.closeAfter) {
            log("ingress: closing " + s + " after " + n + " refused records");
            count("ingress sessions closed", null);
            try {
                s.conn.send(dfhost.net.TransportPackets.fatalError("Disconnected: the client sent records the server does not accept."));
            } catch (Exception e) {
                // closing anyway
            }
            s.conn.close();
        }
        return true;
    }

    /** [security pass 2026-11-01] a client record type the allow list (log mode) does not list: counted, the first per type logged. */
    private final java.util.Set<String> allowMissLogged = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private void noteAllowMiss(ClientSession s, Record r, String miss) {
        String key = msgs.name(r.type) + " -> " + ingress.destClass(s.nodeId, Guid.node(r.dst));
        count("ingress allow list miss (log only): " + key, null);
        if (allowMissLogged.size() < 500 && allowMissLogged.add(key)) {
            log("ingress allow list miss (log only, forwarded): account '" + s.account.name + "' client node" + s.nodeId + " level " + s.accessLevel
                    + ": " + msgs.name(r.type) + " " + Guid.str(r.src) + " -> " + Guid.str(r.dst) + " (" + miss + ")");
        }
    }

    /** The client's native login endpoint (C,1,1): 264 consumed, 262 forwarded to the gld. */
    private void nativeEndpoint(ClientSession s, Record r) {
        try {
            if (r.type == Msgs.P_BNA) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                long gq = msgs.getGuid(m, "gQ");
                s.bnaSeen = true;
                log("client node" + s.nodeId + " 264 bna character select gQ=" + Guid.str(gq) + " consumed (session M "
                        + s.characterId + ")");
                // [audit3 W1-G / L1-01 follow-up] the client's 264 never makes an account adopt a character: the id is learned only
                // from the GameLogic's own 263 akj answer to this session's creation request (toClient). A returning character
                // is known from the account record at login (beforeSetupResponse).
                if (s.characterId == 0 && Guid.os(gq) != 0) {
                    log("client node" + s.nodeId + " 264 bna names character " + Guid.os(gq) + " in a session without a character: not adopted");
                    count("264 bna character not adopted", null);
                }
                if ("bna".equalsIgnoreCase(cfg.cmqOn) && !s.cmqConnectSent) {
                    sendCmq(s, true);
                }
                return;
            }
            if (r.type == Msgs.P_EVO) {
                // [multi-character 2026-10-23, notes/account_system.md 12] the limit and a dead GameLogic are answered here
                int have = s.account.characters().size();
                if (cfg.maxCharactersPerAccount > 0 && have >= cfg.maxCharactersPerAccount) {
                    failCreate(s, AccountStore.characterLimitMessage(have, cfg.maxCharactersPerAccount));
                    return;
                }
                if (s.serverNode > 0 && links.hasLink(s.serverNode) && !links.isConnected(s.serverNode)) {
                    failCreate(s, "The game world is restarting. Your character was not created - try again in a minute.");
                    return;
                }
                s.createSentAt = System.currentTimeMillis();
                s.createAnswered = false;
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                msgs.set(m, "gP", s.account.accountId);           // the client leaves gP empty; stamp the account
                msgs.setHeaderGuid(m, 1, cfg.gldGuid);           // (C,1,1) -> (101,8,8), from (C,21,3) kept
                NodeLink.Frame f = msgs.toFrame(m);
                boolean sent = links.send(gldNode, f);
                log("client node" + s.nodeId + " 262 evo character create (" + r.payload.length + " bytes) -> "
                        + (sent ? "forwarded to " + Guid.str(f.dst) + " from " + Guid.str(f.src) : "NOT forwarded (no gld link)"));
                return;
            }
            count("native endpoint (C,1,1)", "client node" + s.nodeId + " " + msgs.name(r.type) + " to (C,1,1) not handled");
        } catch (Exception e) {
            log("client node" + s.nodeId + " native endpoint: " + msgs.name(r.type) + " failed: " + e);
        }
    }

    // ------------------------------------------------------------------ close

    public void onClosed(ServerSideHandshake c, Throwable cause) {
        ClientSession s = byConn.remove(c);
        if (s == null) {
            return;
        }
        s.state = ClientSession.State.CLOSED;
        sessions.remove(s.nodeId);
        if (s.cmqConnectSent && !s.cmqDisconnectSent) {
            sendCmq(s, false);
        }
        if (sensors != null) {
            sensors.onClientClosed(s.nodeId);
        }
        int pruned = multicast.removeNode(s.nodeId);
        if (pruned > 0) {
            log(s + ": removed from " + pruned + " multicast group membership(s)");
        }
        log(s + " gone after " + (System.currentTimeMillis() - s.createdAt) + " ms (" + s.recordsIn + " records in, "
                + s.recordsOut + " out)");
    }

    // ------------------------------------------------------------------ nodes -> clients

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        int dn = Guid.node(f.dst), dos = Guid.os(f.dst), dob = Guid.obj(f.dst);
        String from = fromNode < 0 ? link.name() : "node" + fromNode;
        if (cfg.logFrames) {
            log("<< " + from + " " + msgs.name(f.proxyId) + " len " + f.payload.length + " " + Guid.str(f.src) + " -> "
                    + Guid.str(f.dst));
        }
        if (cfg.decodeAll) {
            logDecoded(from, f.proxyId, f.payload, f.src, f.dst);
        }
        if (dn == cfg.nodeId) {
            toFrontend(from, f);
            return;
        }
        if (Guid.isClientNode(dn)) {
            toClient(from, f);
            return;
        }
        if (dn == MulticastGroups.GROUP_NODE) {
            multicastSend(from, f.proxyId, f.payload, f.src, f.dst);
            return;
        }
        if (dn == ALL_FRONTENDS) {
            frontendService(from, f);
            return;
        }
        if (dn == BROADCAST_NODE) {
            broadcast(from, fromNode, f.proxyId, f.payload, f.src, f.dst);
            return;
        }
        if (dos == Guid.NATIVE_OS) {
            if (dob == 6 && f.proxyId == Msgs.P_HTD) {
                multicastOp(from, fromNode, f);
            } else if (dn != fromNode && links.hasLink(dn) && links.send(dn, f)) {
                count(from + " -> native service of node" + dn + " (relayed)", null);
            } else {
                notImplemented("native service " + Guid.str(f.dst) + " <- " + msgs.name(f.proxyId), f.proxyId, f.src, f.dst);
            }
            return;
        }
        if (Guid.isPseudoNode(dn)) {
            notImplemented("pseudo-node " + dn + " <- " + msgs.name(f.proxyId), f.proxyId, f.src, f.dst);
            return;
        }
        if (dn != fromNode && links.send(dn, f)) {
            count(from + " -> node" + dn + " (relayed)", null);
            return;
        }
        if (dn == 103 || dn == 104) {
            notImplemented("DB/storage node" + dn + " <- " + msgs.name(f.proxyId), f.proxyId, f.src, f.dst);
            return;
        }
        count("no node link", from + " -> node" + dn + " " + msgs.name(f.proxyId) + " dropped");
        bounce(f.proxyId, f.src, f.dst, "no link to node" + dn);
    }

    /** Pseudo-node 65533 ("all Frontends", bvd.cSm; gcy counts NodeType "Frontend" and waits for one 274 each). */
    static final int ALL_FRONTENDS = 65533;
    /** Pseudo-node 65534 ("every other GameLogic node", bvd.cSl: jis/cdc/beo/ihx send bvd.i(x, 65534)). */
    static final int BROADCAST_NODE = 65534;

    /** (65533,1800,x): our own native services, as the only Frontend. */
    private void frontendService(String from, NodeLink.Frame f) {
        int dos = Guid.os(f.dst), dob = Guid.obj(f.dst);
        if (dos == Guid.NATIVE_OS && dob == 2 && f.proxyId == Msgs.P_BSU) {
            sensors.onRequest(f.payload, f.src, f.dst, null);
            return;
        }
        if (dos == Guid.NATIVE_OS && f.proxyId == Msgs.P_DSW) {
            String cmd = "?";
            try {
                Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                cmd = msgs.get(m, "bmM") + " " + msgs.get(m, "ID") + " '" + msgs.get(m, "eyn") + "'";
            } catch (Exception e) {
                cmd = "undecodable: " + e;
            }
            notImplemented("admin command 273 dsw to all Frontends " + Guid.str(f.dst) + " (no 274 answer; " + cmd + ")",
                    f.proxyId, f.src, f.dst);
            return;
        }
        notImplemented("native service " + Guid.str(f.dst) + " <- " + msgs.name(f.proxyId), f.proxyId, f.src, f.dst);
    }

    /**
     * (65534,os,obj): one copy to every other GameLogic node, destination node replaced (and a system object
     * space moved by that node's offset, as bvd.i(x, node) does). Nothing comes back; the receivers (cdc
     * SubscriberManager at (N,8,15) for 11066/11067/11068) only update their tables.
     */
    private void broadcast(String from, int fromNode, int proxyId, byte[] payload, long src, long dst) {
        List<Integer> targets = broadcastTargets(fromNode, Guid.node(src));
        StringBuilder sb = new StringBuilder();
        for (int t : targets) {
            long d = retarget(dst, t);
            if (links.send(t, new NodeLink.Frame(proxyId, 0, src, d, payload))) {
                sb.append(sb.length() == 0 ? "" : " ").append("node").append(t);
            }
        }
        count("broadcast 65534 <- " + msgs.name(proxyId), from + " " + msgs.name(proxyId) + " " + Guid.str(src) + " -> "
                + Guid.str(dst) + ": broadcast to [" + sb + "]");
        count("broadcast 65534 copies", null, targets.size());
    }

    List<Integer> broadcastTargets(int fromNode, int srcNode) {
        List<Integer> l = new ArrayList<Integer>();
        if (cfg.broadcastNodes != null && cfg.broadcastNodes.trim().length() > 0) {
            for (String p : cfg.broadcastNodes.split(",")) {
                if (p.trim().length() > 0) {
                    int n = Integer.parseInt(p.trim());
                    if (n != fromNode && n != srcNode && links.hasLink(n)) {
                        l.add(n);
                    }
                }
            }
            return l;
        }
        for (int n : links.connectedNodes()) {
            if (n != fromNode && n != srcNode && n != gldNode && n != 103 && n != 104 && n != 105 && !Guid.isClientNode(n)) {
                l.add(n);
            }
        }
        return l;
    }

    private static long retarget(long g, int node) {
        int os = Guid.os(g), obj = Guid.obj(g);
        if (os >= 50 && os <= 99 && obj <= 300) {
            os += Guid.osOffset(node);   // bvd.i: system object spaces carry the node's jF offset
        }
        return Guid.make(node, os, obj);
    }

    /** A record addressed to a multicast group GUID (node 65529): one copy per member, destination = member. */
    private void multicastSend(String from, int proxyId, byte[] payload, long src, long group) {
        List<Long> members = multicast.membersForSend(group);
        if (members == null) {
            count("multicast to an unknown group", from + " " + msgs.name(proxyId) + " to unknown multicast group "
                    + Guid.str(group) + " dropped");
            bounce(proxyId, src, group, "unknown multicast group");
            return;
        }
        int sent = 0;
        for (long m : members) {
            if (deliverOut(proxyId, payload, src, m, null)) {
                sent++;
            } else {
                count("multicast member unreachable", from + " " + msgs.name(proxyId) + " group " + Guid.str(group)
                        + ": member " + Guid.str(m) + " unreachable");
                bounce(proxyId, src, m, "multicast member unreachable");
            }
        }
        count("multicast fan-out <- " + msgs.name(proxyId), from + " " + msgs.name(proxyId) + " " + Guid.str(src) + " -> group "
                + Guid.str(group) + ": " + sent + " of " + members.size() + " member copies delivered");
    }

    /**
     * Sends a record the Frontend produced or fans out: client node -> its socket, other node -> its link.
     * False when it cannot be delivered (client gone, no link).
     */
    boolean deliverOut(int proxyId, byte[] payload, long src, long dst, String what) {
        int n = Guid.node(dst);
        if (Guid.isClientNode(n)) {
            ClientSession t = sessions.get(n);
            if (t == null || t.state == ClientSession.State.CLOSED) {
                return false;
            }
            sendToClient(t, proxyId, payload, src, dst);
            return true;
        }
        if (n == cfg.nodeId || links == null) {
            return false;
        }
        return links.send(n, new NodeLink.Frame(proxyId, 0, src, dst, payload));
    }

    /**
     * 270 dky to the sender of an undeliverable record (SFOriginalMessageWrapperMessage: from = the dead
     * destination, to = the original sender, eud = class name, eub = original from, euc = original to, eue = type).
     * The Java receiver delivers it to the sender object, whose case 270 handles it (ewj/euz ignore it, czv/hot
     * drop the dead subscriber euc, beo inspects the original object, which a remote bounce cannot carry).
     * Never for a dky, a RESERVED/pseudo sender or a sender that is itself gone; at most cfg.bounceRate per second.
     */
    void bounce(int proxyId, long src, long dst, String reason) {
        if (!cfg.bounces || proxyId == Msgs.P_DKY || src == 0 || src == -1L) {
            return;
        }
        int sn = Guid.node(src);
        if (sn == 0 || sn == cfg.nodeId || Guid.isPseudoNode(sn)) {
            return;
        }
        long now = System.currentTimeMillis();
        long ws = bounceWindowStart.get();
        if (now - ws >= 1000 && bounceWindowStart.compareAndSet(ws, now)) {
            bouncesInWindow.set(0);
        }
        if (bouncesInWindow.incrementAndGet() > cfg.bounceRate) {
            count("270 dky bounces suppressed (rate limit)", "270 dky bounce rate limit " + cfg.bounceRate + "/s reached");
            return;
        }
        try {
            Object m = msgs.create(Msgs.P_DKY, dst, src);
            msgs.set(m, "eud", msgs.className(proxyId));
            msgs.set(m, "eub", src);
            msgs.set(m, "euc", dst);
            msgs.set(m, "eue", proxyId);
            NodeLink.Frame f = msgs.toFrame(m);
            if (deliverOut(f.proxyId, f.payload, f.src, f.dst, "270 dky")) {
                count("270 dky bounce: " + reason, "270 dky bounce to " + Guid.str(src) + ": " + msgs.name(proxyId) + " to "
                        + Guid.str(dst) + " undeliverable (" + reason + ")");
            } else {
                count("270 dky bounce undeliverable", null);
            }
        } catch (Exception e) {
            log("270 dky failed: " + e);
        }
    }

    /** Frames addressed to the Frontend itself: the gld's 269 answer, connection-sensor requests at (1,1800,2). */
    private void toFrontend(String from, NodeLink.Frame f) {
        if (f.proxyId == Msgs.P_BSU && Guid.os(f.dst) == Guid.NATIVE_OS && Guid.obj(f.dst) == 2) {
            sensors.onRequest(f.payload, f.src, f.dst, null);   // e.g. GL lfu.cleanUp: delete to (ab.node,1800,2)
            return;
        }
        if (f.proxyId == Msgs.P_GXB) {
            try {
                Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                int node = msgs.getInt(m, "NodeID");
                int lf = msgs.getInt(m, "lf");
                log("<< " + from + " " + msgs.describe(m) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
                ClientSession s = sessions.get(node);
                if (s == null || s.gldAnswer.getCount() == 0) {
                    log("269 answer for client node" + node + " that is not waiting; ignored");
                    return;
                }
                s.answeredServerNode = lf;
                s.gldAnsweredAt = System.currentTimeMillis();
                s.gldAnswer.countDown();
            } catch (Exception e) {
                log("269 answer undecodable: " + e);
            }
            return;
        }
        count("to the Frontend itself", from + " " + msgs.name(f.proxyId) + " to " + Guid.str(f.dst) + " not handled");
    }

    private void toClient(String from, NodeLink.Frame f) {
        int dn = Guid.node(f.dst);
        ClientSession s = sessions.get(dn);
        try {
            if (f.proxyId == Msgs.P_FJO) {
                if (s != null) {
                    s.createAnswered = true;
                }
                Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                log("client node" + dn + " is kicked by " + from + ": 265 fjo M=" + msgs.getInt(m, "M") + " '" + msgs.get(m, "ml")
                        + "' (forwarded; the client native shows it)");
                // [frontend ban 2026-10-30] 265 fjo to (C,1800,1) is the game's "login failed / kicked" (gm_kick / gm_ban ewj.java:922,
                // duplicate login ewj.java:1529-1560, euz.java:300). The original Frontend dropped the connection after it; ours only
                // forwarded it, so a kicked or banned player stayed in the world (staging 2026-10-30). Now: FatalError with the same
                // text + close KICK_CLOSE_MS later (the native shows the text first). -Ddfhost.kick.close=false = forward only.
                if (s != null && KICK_CLOSE && s.state != ClientSession.State.CLOSED) {
                    Object ml = msgs.get(m, "ml");
                    String why = dfhost.dbgate.AccountBans.refusal(store.file(), s.account.accountId);
                    Thread t = new KickCloser(s, why != null ? why : ml == null || String.valueOf(ml).length() == 0 ? "Disconnected by the server."
                            : String.valueOf(ml));
                    t.setDaemon(true);
                    t.start();
                }
            } else if (f.proxyId == Msgs.P_AKJ && s != null) {
                // [audit3 W1-G / L1-01 follow-up] adopt only the answer to a creation this session sent and has not had answered yet
                boolean expected = s.createSentAt > 0 && !s.createAnswered;
                s.createAnswered = true;
                Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                long gq = msgs.getGuid(m, "gQ");
                log("client node" + dn + " 263 akj character created gQ=" + Guid.str(gq));
                if (expected) learnCharacter(s, Guid.os(gq), "263 akj");
                else {
                    log("client node" + dn + " 263 akj without an open creation request: character " + Guid.os(gq) + " not adopted");
                    count("263 akj character not adopted", null);
                }
            }
        } catch (Exception e) {
            log("inspecting " + msgs.name(f.proxyId) + " for client node" + dn + " failed: " + e);
        }
        if (s == null || s.state == ClientSession.State.CLOSED) {
            count("client gone", from + " -> client node" + dn + " " + msgs.name(f.proxyId) + " dropped");
            bounce(f.proxyId, f.src, f.dst, "client node" + dn + " not connected");
            return;
        }
        sendToClient(s, f.proxyId, f.payload, f.src, f.dst);
    }

    /** [positions 2026-10-21] PosData records converted for clients, see sendToClient. */
    final java.util.concurrent.atomic.AtomicLong posDataToClients = new java.util.concurrent.atomic.AtomicLong();

    // [arrow visuals 2026-10-21, notes/arrow_visuals.md] BEGIN
    /** ObjectType of yc SFMissileObject (yc.java:29) = the brv/jgk ObjectType of its state object cqo (idd.java:465). */
    static final int MISSILE_OBJECT_TYPE = 70;
    /** cqo property 4 "GlobalStartTime" (cqo.java:84/131, an fm double) = the server missile's launch TotalTime. */
    static final int MISSILE_GLOBAL_START_TIME = 4;
    /** Missile creates whose GlobalStartTime was mapped onto the receiving client's clock. */
    final java.util.concurrent.atomic.AtomicLong missileStartsRewritten = new java.util.concurrent.atomic.AtomicLong();

    /**
     * The client's copy of a missile (jfb SFMissileObjectClient) runs its own native auto timer with eT = GlobalStartTime
     * (yc.java:237/295) and the native flight step computes t = TotalTime - eT, clamped to 0 when negative
     * (sfmiddleware FUN_012f0240). The GameLogic stamps GlobalStartTime with ITS TotalTime (hrd/bhl.java:126/95, GL uptime,
     * ~15,000 s) while the client's TotalTime is this connection's clock (~minutes): t stayed 0, so the arrow mesh, its
     * tracer and fly-loop audio (se_general_arrow_01) sat at the launch point until the server deleted the missile. The
     * original cluster shared one clock; here the create is sent within a GL tick of the launch, so the receiving
     * client's current clock is the launch time on its own time line. Only creates (brv aGI bit 1, or jgk) of
     * ObjectType 70 are touched; the source frame (multicast copies) is not modified (decoded per recipient).
     */
    /** [holdings 2026-10-21] proxy id of 1038 tp (timed move: StartTime, Duration, Start/EndPosition, QX/QY). */
    static final int TIMED_MOVE_PROXY = 1087;
    /** [housing 2026-10-23] proxy id of 1045 jag (house door state: jsl closed, StartTime), mapped like 1038 tp. */
    static final int HOUSE_DOOR_PROXY = 1479;

    private boolean missileStartToClientClock(ClientSession s, Object message, int type, Object[] properties)
            throws dfhost.proxy.ProxyCodecException {
        if (properties == null || msgs.getInt(message, "ObjectType") != MISSILE_OBJECT_TYPE) return false;
        if (type == 368 && (msgs.getInt(message, "aGI") & 1) == 0) return false;
        boolean changed = false;
        for (Object property : properties) {
            if (property == null || !property.getClass().getName().equals("fm")
                    || msgs.getInt(property, "tj") != MISSILE_GLOBAL_START_TIME) continue;
            Object serverStart = msgs.get(property, "iX");
            noteServerClock(s, serverStart);   // [spell effects 2026-10-23]
            double clientStart = s.conn.clockMillis() / 1000.0;
            msgs.set(property, "iX", Double.valueOf(clientStart));
            missileStartsRewritten.incrementAndGet();
            count("missile GlobalStartTime mapped to the client clock", "missile " + Guid.str(msgs.getGuid(message, "bT"))
                    + " to client node" + s.nodeId + ": GlobalStartTime " + serverStart + " (server clock) -> " + clientStart
                    + " (client clock)");
            changed = true;
        }
        return changed;
    }
    // [arrow visuals 2026-10-21] END

    // [spell effects 2026-10-23, notes/spell_effects.md] BEGIN
    /** proxy id of 13062 ccc (SFSpecialEffectConfig to a client's effect manager, from jnw for effects on an object and from
     *  kjm for positional / ground effects). */
    static final int EFFECT_CONFIG_PROXY = 823;
    /** ObjectType of hgz, the state object of a lasting (Duration -2) special effect (idd.java:22); property 0 = izl{jqx config}. */
    static final int EFFECT_STATE_OBJECT_TYPE = 73;
    final java.util.concurrent.atomic.AtomicLong effectStartsRewritten = new java.util.concurrent.atomic.AtomicLong();
    /** GameLogic TotalTime minus this host's wall clock (s), sampled from fresh server timestamps (ccc / missile creates). */
    private volatile double serverClockOffset = Double.NaN;

    private void noteServerClock(ClientSession s, Object serverStart) {
        if (serverStart instanceof Number) serverClockOffset = ((Number) serverStart).doubleValue() - System.currentTimeMillis() / 1000.0;
    }

    /**
     * Special-effect StartTime -> the receiving client's clock. ddd (SFSpecialEffectLifecycleManager) stamps every config with
     * the GameLogic's TotalTime (ddd.java:51, GL uptime). The client keeps that value for every effect whose definition has
     * OverWriteStartTimeWithCurrentTime FALSE (SFSpecialEffect.handleSpecialEffectConfig :439) and schedules it at that time on
     * ITS clock (hvt.c / X), which is this connection's clock (minutes): such an effect appeared (GL uptime - connection age)
     * seconds late - hours, i.e. never - and the ones with a fixed Duration were removed at StartTime + Duration of that
     * wrong time line. 401 effect definitions are FALSE, among them the streams of Dragonbreath, Insect Swarm, Pungent Mist /
     * Stamina Leech, Revive, the Beacon light and Acid Ward. A ccc is sent in the tick its effect starts, so its StartTime
     * becomes "now" on the client; an effect state object (lasting effect) can reach a player who walks up later, so it
     * keeps its age (GL now - StartTime, GL now from the last fresh sample). Effects with OverWrite TRUE ignore the field.
     */
    private boolean effectStartToClientClock(ClientSession s, Object config, boolean fresh) throws dfhost.proxy.ProxyCodecException {
        if (!(config instanceof spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig)) return false;
        spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig c =
                (spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig) config;
        double serverStart = c.StartTime;
        double clientNow = s.conn.clockMillis() / 1000.0;
        double age = 0;
        if (fresh) noteServerClock(s, Double.valueOf(serverStart));
        else if (!Double.isNaN(serverClockOffset)) age = Math.max(0, System.currentTimeMillis() / 1000.0 + serverClockOffset - serverStart);
        double clientStart = Math.max(0.1, clientNow - age);
        c.StartTime = clientStart;
        effectStartsRewritten.incrementAndGet();
        count(fresh ? "effect StartTime mapped to the client clock" : "lasting effect StartTime mapped to the client clock",
                "effect type " + c.SpecialEffectType + " to client node" + s.nodeId + ": StartTime " + serverStart + " (server clock) -> "
                + clientStart + " (client clock" + (age > 0 ? String.format(", age %.1f s", age) : "") + ")");
        return true;
    }

    /** brv create / jgk of an effect state object (ObjectType 73): property izl.jqx is the config. */
    private boolean effectStateStartToClientClock(ClientSession s, Object message, int type, Object[] properties)
            throws dfhost.proxy.ProxyCodecException {
        if (properties == null || msgs.getInt(message, "ObjectType") != EFFECT_STATE_OBJECT_TYPE) return false;
        if (type == 368 && (msgs.getInt(message, "aGI") & 1) == 0) return false;
        boolean changed = false;
        for (Object property : properties) {
            if (property == null || !property.getClass().getName().equals("izl")) continue;
            if (effectStartToClientClock(s, msgs.get(property, "jqx"), false)) changed = true;
        }
        return changed;
    }
    // [spell effects 2026-10-23] END

    // ---------------------------------------------------------------- [revive fix 2026-10-23, notes/revive_fix.md] logout guard
    static final int P_JEP = 46, P_WR = 47;
    /** dfhost.logoutFallbackMs (10000; 0 = off): the GameLogic answers 11023 jep at once with 11024 wr{Vv=true} (jis.bQF,
     *  jis.java:937); when no wr reached the client within this time (GameLogic down or stuck - 2026-10-23 00:07 the client of
     *  'Wee' waited forever on a dead GL and had to be killed), the Frontend sends it the wr itself, so the client logs out
     *  (cgk.a(wr): STATE_LOGGED_OUT, exit after 5 ticks). The server-side 40 s linger is the GameLogic's business as before. */
    static final long LOGOUT_FALLBACK_MS = Long.getLong("dfhost.logoutFallbackMs", 10000L);

    private void logoutGuard(final ClientSession s) {
        s.logoutAskedAt = System.currentTimeMillis();
        s.logoutAnswered = false;
        if (LOGOUT_FALLBACK_MS <= 0) return;
        final long asked = s.logoutAskedAt;
        Thread t = new Thread("logout-guard-node" + s.nodeId) {
            @Override public void run() {
                try { Thread.sleep(LOGOUT_FALLBACK_MS); } catch (InterruptedException e) { return; }
                if (s.logoutAnswered || s.state == ClientSession.State.CLOSED || s.logoutAskedAt != asked) return;
                try {
                    int sn = s.serverNode > 0 ? s.serverNode : 300;
                    Object m = msgs.create(P_WR, Guid.make(sn, s.characterId, 50), s.systemOsGuid());
                    msgs.set(m, "Vv", Boolean.TRUE);
                    NodeLink.Frame f = msgs.toFrame(m);
                    sendToClient(s, f.proxyId, f.payload, f.src, f.dst);
                    count("logout fallback 11024 wr", null);
                    log("logout guard: " + s + " asked to log out " + LOGOUT_FALLBACK_MS + " ms ago and got no 11024 wr from node" + sn
                            + " (GameLogic down or stuck) - sent 11024 wr{Vv=true} so the client closes");
                } catch (Exception e) {
                    log("logout guard: " + s + " fallback wr failed: " + e);
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    /** [df64 private 2026-10-28] 11035 ibs proxy id and the URL its iIU (BrowserUrlBase) is rewritten to ("" = forward unchanged). */
    static final int P_IBS = 411;
    static final String BROWSER_URL_BASE = System.getProperty("dfhost.browserUrlBase", "");

    private void sendToClient(ClientSession s, int type, byte[] payload, long src, long dst) {
        if (type == P_WR) s.logoutAnswered = true;   // [revive fix 2026-10-23] logout guard
        try {
            if (type == 418 && GankTimerClock.enabled()) {
                // 11041 gmw is freshly emitted only by hnd.D through hnd.e.
                // Its hui is GL TotalTime + release delay (patched hnd: dfhost.gank.releaseSeconds, default 3; jar hnd: 30),
                // unlike this connection's TotalTime. GankTimerClock reads the same delay (dfhost.gankTimers.releaseSeconds).
                // A failed translation forwards the original message unchanged (the legacy path), never drops it.
                final byte[] original = payload;
                try {
                    Object message=msgs.decode(type,payload,src,dst);
                    double expiry=((Number)msgs.get(message,"huh")).doubleValue();
                    double release=((Number)msgs.get(message,"hui")).doubleValue();
                    double now=s.conn.clockMillis()/1000.0;
                    double[] mapped=GankTimerClock.map(expiry,release,now);
                    if(mapped!=null){
                        msgs.set(message,"huh",Double.valueOf(mapped[0]));msgs.set(message,"hui",Double.valueOf(mapped[1]));
                        payload=msgs.toFrame(message).payload;
                        count("gank deadlines mapped to client clock","gmw client node"+s.nodeId+" release "+release+" -> "+mapped[1]+" expiry "+expiry+" -> "+mapped[0]+" clientNow "+now);
                    }
                } catch (Exception e) {
                    payload = original;
                    count("gank deadline translation failed, original forwarded", "gmw client node" + s.nodeId + ": " + e);
                }
            } else if (type == P_IBS && BROWSER_URL_BASE.length() > 0) {
                // [df64 private 2026-10-28] 11035 ibs (proxy 411) at world entry carries the GL's BrowserUrlBase (iIU, read from
                // the shared dfdata configuration_server_dfhost.xml = http://127.0.0.1:21080/, the 32-bit stack's clanweb). The
                // client's Journal / Clans windows open iIU?CharacterKey=..; this stack's clanweb listens elsewhere
                // (-Ddfhost.browserUrlBase, private_stack.ps1: http://127.0.0.1:<PortBase+80>/), so the Frontend rewrites the URL.
                final byte[] original = payload;
                try {
                    Object message = msgs.decode(type, payload, src, dst);
                    Object was = msgs.get(message, "iIU");
                    if (!BROWSER_URL_BASE.equals(was)) {
                        msgs.set(message, "iIU", BROWSER_URL_BASE);
                        payload = msgs.toFrame(message).payload;
                        count("browser url base rewritten", "ibs client node" + s.nodeId + " iIU '" + was + "' -> '" + BROWSER_URL_BASE + "'");
                    }
                } catch (Exception e) {
                    payload = original;
                    count("browser url base rewrite failed, original forwarded", "ibs client node" + s.nodeId + ": " + e);
                }
            } else if (type == dfhost.cluster.PosData.TYPE) {
                // [positions 2026-10-21, notes/position_replication.md] a GameLogic's sendMCPosUpdates record (native
                // PosData, 37 bytes). The real Frontend re-encoded it into the client's delta-compressed type-1 stream,
                // which the client's FUN_00a76a20/FUN_00a758e0 decodes into the Java message 11079 jwu (proxy 404) for the
                // destination object. We send that 404 record directly: same Java effect, exact quaternion, no per-client
                // delta state. Anything else of type 1 (wrong length) is dropped and counted.
                if (payload.length != dfhost.cluster.PosData.LENGTH) {
                    count("PosData of unexpected length", "PosData len " + payload.length + " to " + Guid.str(dst) + " dropped");
                    return;
                }
                dfhost.cluster.PosData.Entry entry = dfhost.cluster.PosData.decode(payload);
                entry.step = s.movementClock.live(dst, entry.step, System.nanoTime());
                payload = dfhost.cluster.PosData.toJwuPayload(entry);
                type = dfhost.cluster.PosData.JWU;
                posDataToClients.incrementAndGet();
            } else if (type == 368 || type == 758) {
                // brv/jgk snapshots seed the same native interpolation buffer as live jwu packets.
                Object message = msgs.decode(type, payload, src, dst);
                long object = msgs.getGuid(message, "bT");
                if (type == 368 && msgs.getInt(message, "aGI") == 2) s.movementClock.remove(object);
                Object[] properties = (Object[])msgs.get(message, "Li");
                boolean changed = false;
                if (properties != null) for (Object property : properties) {
                    if (property == null || !property.getClass().getName().equals("ckd")) continue;
                    Object movement = msgs.get(property, "dHj");
                    if (movement == null) continue;
                    msgs.set(movement, "vS", Integer.valueOf(s.movementClock.snapshot(object, System.nanoTime())));
                    changed = true;
                }
                if (missileStartToClientClock(s, message, type, properties)) changed = true;   // [arrow visuals 2026-10-21]
                if (effectStateStartToClientClock(s, message, type, properties)) changed = true;   // [spell effects 2026-10-23]
                if (changed) payload = msgs.toFrame(message).payload;
            } else if (type == TIMED_MOVE_PROXY || type == HOUSE_DOOR_PROXY) {
                // [housing 2026-10-23] also 1045 jag (proxy 1479): a player house door opening / closing (jgo.rc, StartTime =
                // the GL's TotalTime). The client's door (jgo.b) animates from StartTime and only lets the door be used
                // again 12 s after it: a GL-clock StartTime froze the door for as long as the GL had been up.
                // [holdings 2026-10-21, notes/holdings_impl.md] 1038 tp SFTimedMove (proxy 1087): a clan structure rising out
                // of the ground for 15 s after "Build" (jfm.m: StartTime = the GameLogic's TotalTime, forwarded to every
                // subscriber through 11055 cyc). The client interpolates on ITS clock (this connection's), so a server
                // StartTime (GL uptime, thousands of s) kept the building underground until the client clock caught up -
                // minutes after the click. Same cure as the missile GlobalStartTime: the move starts now on the client clock.
                Object message = msgs.decode(type, payload, src, dst);
                Object serverStart = msgs.get(message, "StartTime");
                double clientStart = s.conn.clockMillis() / 1000.0;
                msgs.set(message, "StartTime", Double.valueOf(clientStart));
                payload = msgs.toFrame(message).payload;
                count(type == HOUSE_DOOR_PROXY ? "house door StartTime mapped to the client clock" : "timed move StartTime mapped to the client clock", (type == HOUSE_DOOR_PROXY ? "jag to " : "tp to ") + Guid.str(dst) + " client node" + s.nodeId
                        + ": StartTime " + serverStart + " (server clock) -> " + clientStart + " (client clock)");
            } else if (type == EFFECT_CONFIG_PROXY) {
                // [spell effects 2026-10-23] 13062 ccc: the effect's StartTime onto this client's clock (see effectStartToClientClock)
                Object message = msgs.decode(type, payload, src, dst);
                if (effectStartToClientClock(s, msgs.get(message, "dxf"), true)) payload = msgs.toFrame(message).payload;
            } else if (type == dfhost.cluster.PosData.JWU) {
                Object message = msgs.decode(type, payload, src, dst);
                msgs.set(message, "vS", Integer.valueOf(s.movementClock.live(dst, msgs.getInt(message, "vS"), System.nanoTime())));
                payload = msgs.toFrame(message).payload;
            }
            s.conn.send(new Record(type, payload, src, dst));
            s.recordsOut++;
        } catch (Exception e) {
            count("client send failed", "client node" + s.nodeId + ": " + e);
        }
    }

    private void learnCharacter(ClientSession s, int m, String via) {
        if (Guid.homeNode(m) < 0) {
            log("character id " + m + " from " + via + " is outside 50000..0xFFFFF; not recorded");
            return;
        }
        // [audit3 L1-01] never adopt a character another account owns (a creation session's 264 bna names any M)
        AccountStore.Account owner = store.ownerOf(m);
        if (owner != null && owner.accountId != s.account.accountId) {
            count("character adoption refused", null);
            log(s + ": REFUSED character " + m + " from " + via + " owned by '" + owner.name + "' (account '" + s.account.name
                    + "'); closing the session");
            try {
                s.conn.send(dfhost.net.TransportPackets.fatalError("Character " + m + " is not on this account."));
            } catch (Exception e) {
                // closing anyway
            }
            s.conn.close();
            return;
        }
        s.characterId = m;
        try {
            if (store.addCharacter(s.account.name, m)) {
                log("account '" + s.account.name + "' now owns character " + m + " (from " + via + ", home node "
                        + Guid.homeNode(m) + ")");
            }
        } catch (IOException e) {
            log("account store write failed: " + e);
        }
        if (Guid.homeNode(m) != s.serverNode) {
            log("WARNING: new character " + m + " has home node " + Guid.homeNode(m) + " but the client was started with "
                    + "ServerNodeID " + s.serverNode + " (login_sequence 6: jE(M) must equal G)");
        }
    }

    // ------------------------------------------------------------------ [multi-character 2026-10-23] creation failures

    /**
     * Fails a character creation the Frontend will not (or could no longer) hand to the gld: 265 fjo with the reason, as the
     * gld does for its own refusals, then a FatalError with the same text and the connection closed 3 s later, so the client
     * leaves the creation screen with the reason instead of waiting for an answer that never comes.
     */
    void failCreate(ClientSession s, String why) {
        s.createAnswered = true;
        count("character creation failed by the Frontend", null);
        log(s + ": character creation failed: " + why);
        try {
            Object m = msgs.create(Msgs.P_FJO, cfg.gldGuid, Guid.make(s.nodeId, 1800, 1));
            msgs.set(m, "M", 0);
            msgs.set(m, "ml", why);
            NodeLink.Frame f = msgs.toFrame(m);
            sendToClient(s, f.proxyId, f.payload, f.src, f.dst);
        } catch (Exception e) {
            log(s + ": 265 fjo not sent: " + e);
        }
        Thread t = new CreateFailCloser(s, why);
        t.setDaemon(true);
        t.start();
    }

    /** [frontend ban 2026-10-30] close a session after a 265 fjo kick (switch -Ddfhost.kick.close, delay -Ddfhost.kick.closeMs). */
    static final boolean KICK_CLOSE = !"false".equalsIgnoreCase(System.getProperty("dfhost.kick.close", "true"));
    static final long KICK_CLOSE_MS = Long.getLong("dfhost.kick.closeMs", 3000L);

    /** [frontend ban 2026-10-30] (named) FatalError + close KICK_CLOSE_MS after a 265 fjo kick. */
    private final class KickCloser extends Thread {
        private final ClientSession s;
        private final String why;

        KickCloser(ClientSession s, String why) {
            super("kick-close-" + s.nodeId);
            this.s = s;
            this.why = why;
        }

        public void run() {
            try {
                Thread.sleep(KICK_CLOSE_MS);
                if (s.state == ClientSession.State.CLOSED) {
                    return;
                }
                s.conn.send(dfhost.net.TransportPackets.fatalError(why));
                Thread.sleep(300);
                log(s + ": closed after the kick (" + why + ")");
                count("session closed after a kick", null);
                s.conn.close();
            } catch (Exception e) {
                log(s + ": close after the kick: " + e);
            }
        }
    }

    /** (named, not anonymous: keeps FrontendHost$1/$2 stable) FatalError + close 3 s after a failed creation. */
    private final class CreateFailCloser extends Thread {
        private final ClientSession s;
        private final String why;

        CreateFailCloser(ClientSession s, String why) {
            super("create-fail-" + s.nodeId);
            this.s = s;
            this.why = why;
        }

        public void run() {
            try {
                Thread.sleep(3000);
                if (s.state == ClientSession.State.CLOSED || s.characterId != 0) {
                    return;
                }
                s.conn.send(dfhost.net.TransportPackets.fatalError(why));
                Thread.sleep(300);
                log(s + ": closed after the failed character creation");
                s.conn.close();
            } catch (Exception e) {
                log(s + ": close after the failed creation: " + e);
            }
        }
    }

    /** (named) Fails creations that got no 263 akj / 265 fjo within createTimeoutMs (a GL that died mid-creation). */
    private final class CreateWatchdog extends Thread {
        CreateWatchdog() {
            super("frontend-create-watchdog");
        }

        public void run() {
            while (!stopped) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                long now = System.currentTimeMillis();
                for (ClientSession s : sessions.values()) {
                    if (s.state != ClientSession.State.CLOSED && s.createSentAt > 0 && !s.createAnswered
                            && now - s.createSentAt > cfg.createTimeoutMs) {
                        failCreate(s, "The game server did not answer. Your character was not created - try again in a minute.");
                    }
                }
            }
        }
    }

    /** 281 htd at (G,1800,6): the MulticastManager's group table (create / delete / add / remove members). */
    private void multicastOp(String from, int fromNode, NodeLink.Frame f) {
        try {
            Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
            int op = msgs.getInt(m, "gdp");
            long group = msgs.getGuid(m, "izc");
            Object arr = msgs.get(m, "aCu");
            List<Long> members = new ArrayList<Long>();
            if (arr != null) {
                for (int i = 0; i < java.lang.reflect.Array.getLength(arr); i++) {
                    members.add(msgs.codec().table().guidValue(java.lang.reflect.Array.get(arr, i)));
                }
            }
            StringBuilder note = new StringBuilder();
            int size = multicast.apply(op, group, members, fromNode > 0 ? fromNode : Guid.node(f.src), note);
            long n = multicast.ops.get();
            if (n <= 200 || n % 500 == 0) {
                StringBuilder sb = new StringBuilder();
                for (Long g : members) {
                    sb.append(sb.length() == 0 ? "" : " ").append(Guid.str(g));
                }
                log("multicast #" + n + " " + from + " 281 htd " + MulticastGroups.opName(op) + " group " + Guid.str(group)
                        + " members [" + sb + "] -> " + (size < 0 ? "group gone" : "group size " + size) + note);
            }
        } catch (Exception e) {
            log("281 htd undecodable: " + e);
        }
    }

    // ------------------------------------------------------------------ logging / counters

    private void logDecoded(String where, int proxyId, byte[] payload, long src, long dst) {
        try {
            log("   " + where + " " + msgs.describe(msgs.decode(proxyId, payload, src, dst)));
        } catch (Exception e) {
            log("   " + where + " proxy " + proxyId + " undecodable: " + e);
        }
    }

    private void notImplemented(String what, int type, long src, long dst) {
        count("service not implemented: " + what, "service not implemented: " + what + " (" + Guid.str(src) + " -> "
                + Guid.str(dst) + ")");
    }

    /** Counts under {@code key}; logs {@code firstLine} the first time (null = never). */
    private void count(String key, String firstLine) {
        count(key, firstLine, 1);
    }

    private void count(String key, String firstLine, long by) {
        AtomicLong n = counters.get(key);
        if (n == null) {
            synchronized (counters) {
                n = counters.get(key);
                if (n == null) {
                    n = new AtomicLong();
                    counters.put(key, n);
                }
            }
        }
        if (n.getAndAdd(by) == 0 && firstLine != null) {
            log(firstLine + " (further ones counted)");
        }
    }

    public long counter(String key) {
        AtomicLong n = counters.get(key);
        return n == null ? 0 : n.get();
    }

    /** Sum of the counters whose key starts with {@code prefix}. */
    public long countersStartingWith(String prefix) {
        long sum = 0;
        for (Map.Entry<String, AtomicLong> e : counters.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                sum += e.getValue().get();
            }
        }
        return sum;
    }

    /** Members of a multicast group as tracked from 281 htd (-1 if unknown). */
    public int multicastGroupSize(long group) {
        return multicast.size(group);
    }

    public String report() {
        StringBuilder sb = new StringBuilder("frontend report: " + sessions.size() + " client(s), links: "
                + (links == null ? "-" : links.report()));
        sb.append("\n   services: ").append(sensors == null ? "-" : sensors.report()).append("; ").append(multicast.report())
                .append("; PosData->jwu to clients: ").append(posDataToClients.get())
                .append("; ").append(authGuard.report()).append(listener == null ? "" : "; " + listener.guardReport());   // [audit3 W1-E]
        for (Map.Entry<String, AtomicLong> e : new TreeMap<String, AtomicLong>(counters).entrySet()) {
            sb.append("\n   ").append(e.getValue().get()).append("  ").append(e.getKey());
        }
        return sb.toString();
    }

    public void log(String msg) {
        if (listener != null) {
            listener.log("[fe] " + msg);
        } else {
            System.out.println("[fe] " + msg);
        }
    }

    // ------------------------------------------------------------------ main

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--") && a.length() > 2) {
                String key = a.substring(2);
                String v = i + 1 < args.length && !args[i + 1].startsWith("--") ? args[++i] : "true";
                System.setProperty(key.startsWith("dfhost.") ? key : "dfhost." + key, v);
            } else {
                throw new IllegalArgumentException("unexpected argument " + a + " (use --name value or -Ddfhost.name=value)");
            }
        }
        final FrontendHost h = new FrontendHost(Config.fromSystemProperties());
        Runtime.getRuntime().addShutdownHook(new Thread("frontend-host-shutdown") {
            public void run() {
                h.stop();
            }
        });
        h.start();
        int max = h.cfg.maxSeconds;
        long end = max > 0 ? System.currentTimeMillis() + max * 1000L : Long.MAX_VALUE;
        long nextReport = System.currentTimeMillis() + 60000;
        // [df64 private 2026-10-28] -Ddfhost.stopFile=<file>: when the file appears the Frontend stops like on a console Ctrl+C
        // (stop(): every client connection is closed -> cmq{dMP=false} to the gld, so the characters get the game's 40 s logout
        // and its LOGOUT save). A hard kill (Stop-Process -Force) skips that: the characters stay "logged in" until the save-all,
        // which does not store their position (they respawn at the bindstone). private_stack.ps1 stop writes the file first.
        String stopFile = System.getProperty("dfhost.stopFile", "");
        java.io.File stopReq = stopFile.length() == 0 ? null : new java.io.File(stopFile);
        if (stopReq != null && stopReq.exists() && !stopReq.delete()) h.log("stop file " + stopReq + " exists and cannot be deleted");
        while (System.currentTimeMillis() < end) {
            Thread.sleep(200);
            if (stopReq != null && stopReq.exists()) {
                h.log("stop file " + stopReq + " found: closing every client connection (logout) and stopping");
                stopReq.delete();
                break;
            }
            if (System.currentTimeMillis() >= nextReport) {
                nextReport += 60000;
                h.log(h.report());
            }
        }
        h.stop();
        System.exit(0);
    }
}
