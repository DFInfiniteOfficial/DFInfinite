package dfhost.net;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Headless Frontend client listener (the cluster's ClientListener, 0.0.0.0:21000 in frontend1.xml).
 * One thread per connection runs a {@link ServerSideHandshake}; every record in and out is logged
 * (type, length, GUIDs, first 32 payload bytes) to stdout and to a log file.
 *
 * <pre>
 * java -cp Source/server_host/classes dfhost.net.FrontendListener [options]
 *   --port N              listen port (21000)
 *   --bind ADDR           bind address (0.0.0.0)
 *   --log FILE            log file (&lt;dfhost.home&gt;/data/frontend_net.log)
 *   --filekeys FILE       XML with &lt;FileKeys&gt;&lt;Key Index Value/&gt; (Build/All/Bin/standalone.xml)
 *   --cipher rc4|rabbit   cipher selected in ConnectionSetupResponse (rc4)
 *   --node N              our NodeID in Initialize (1, as frontend1.xml)
 *   --client-node-base N  first NodeID handed to clients (1024, frontend1.xml NodeIDRange)
 *   --password P          accepted lobby password (block C) for any account (repeatable)
 *   --secret HEX40        accepted SECRET = HEX(SHA1(password)) for any account (repeatable)
 *   --accounts FILE       lines "name=password" (or "name=#HEX40" for a SECRET)
 *   --no-empty-password   do not try the empty password
 *   --accept-unverified   continue even if the digest matches no known secret
 *   --key-order observed|swapped
 *   --filekey-delay MS    wait before FileKeys when the client sends nothing (300)
 *   --server-ping MS      also ping the client every MS (0 = off)
 *   --pong-extra N        u32 placed at @0xd of our pongs (0)
 *   --setup-text S / --setup-34 N / --setup-38 N   ConnectionSetupResponse fields ("", 0, 16)
 *   --proxy-table FILE    Source/catalog/proxy_table.csv: names proxy types and rejects unknown ids
 *   --dump N              payload bytes logged per record (32)
 *   --max-seconds N       stop after N seconds (0 = run until Ctrl+C)
 * </pre>
 */
public final class FrontendListener {

    /** Listener settings. */
    public static final class Options {
        public int port = 21000;
        public String bind = "0.0.0.0";
        public String logFile = dfhost.Home.path("data/frontend_net.log");
        public String fileKeysXml = dfhost.Home.path("Build/All/Bin/standalone.xml");
        public boolean rabbit = false;
        public int serverNodeId = 1;
        public int clientNodeIdBase = 1024;
        public List<String> passwords = new ArrayList<String>();
        public List<String> secrets = new ArrayList<String>();
        public String accountsFile;
        public boolean tryEmptyPassword = true;
        public boolean acceptUnverified = false;
        public Handshake.Order order = Handshake.Order.OBSERVED;
        public long fileKeyDelayMs = 300;
        public long serverPingMs = 200;   // the client's clock sync (and so its setup request) depends on OUR pings; frontend1.xml ClientInitPingInterval=200
        public int pongExtra = 0;
        public String setupText = "";
        public int setup34 = 0;
        public int setup38 = 0x10;
        public String proxyTable;
        public int dumpBytes = 32;
        public int maxSeconds = 0;
        public boolean echoToStdout = true;
        /** [performance 2026-10-24] one log line per client record in and out (hex dump); the FrontendHost turns it off by default */
        public boolean logRecords = true;
        /** [frontend addition] when set, replaces passwords/secrets/accountsFile/empty-password as the secret source. */
        public ServerSideHandshake.SecretProvider secretProvider;
        /** [frontend addition] passed to every connection's Config (see ServerSideHandshake.SetupHook). */
        public ServerSideHandshake.SetupHook setupHook;
        /**
         * [audit3 W1-E 2026-10-27, L1-14] port 21000 hardening. A connection still in the handshake (no 2008 yet) is "pre-auth":
         * at most preAuthPerIp of them per IP (dfhost.net.preAuthPerIp, 8) and preAuthTotal in all (dfhost.net.preAuthTotal, 256);
         * a connection over a cap, or from an IP the authGuard blocks, is closed at accept (no thread). Handshake deadlines:
         * dfhost.net.setupDeadlineMs (15000) to the 2007, dfhost.net.authDeadlineMs (30000) to the 2008 (0 = off).
         */
        public int preAuthPerIp = Integer.getInteger("dfhost.net.preAuthPerIp", 8).intValue();
        public int preAuthTotal = Integer.getInteger("dfhost.net.preAuthTotal", 256).intValue();
        public long setupDeadlineMs = Long.getLong("dfhost.net.setupDeadlineMs", 15000L).longValue();
        public long authDeadlineMs = Long.getLong("dfhost.net.authDeadlineMs", 30000L).longValue();
        public ServerSideHandshake.AuthGuard authGuard;
    }

    /** Receives application records (after the handshake). */
    public interface ApplicationHandler {
        void onRecord(ServerSideHandshake connection, Record record);
    }

    /** [frontend addition] Told when a connection is gone (socket loss, FatalError, stop()). */
    public interface CloseHandler {
        void onClosed(ServerSideHandshake connection, Throwable cause);
    }

    private final Options opt;
    private final RecordCodec codec;
    private final List<TransportPackets.FileKey> fileKeys;
    private final Map<String, List<String>> accountSecrets;
    private final List<ServerSideHandshake> connections = new CopyOnWriteArrayList<ServerSideHandshake>();
    private final PrintWriter logOut;
    private ServerSocket server;
    private Thread acceptThread;
    private volatile boolean stopping;
    private int nextClientNode;
    private volatile ApplicationHandler handler;
    private volatile CloseHandler closeHandler;   // [frontend addition]

    public FrontendListener(Options opt) throws IOException {
        this.opt = opt;
        this.codec = opt.proxyTable != null ? RecordCodec.strict(new File(opt.proxyTable)) : RecordCodec.permissive();
        this.fileKeys = opt.fileKeysXml == null || opt.fileKeysXml.length() == 0
                ? new ArrayList<TransportPackets.FileKey>() : loadFileKeys(new File(opt.fileKeysXml));
        this.accountSecrets = opt.accountsFile == null ? new LinkedHashMap<String, List<String>>()
                : loadAccounts(new File(opt.accountsFile));
        this.nextClientNode = opt.clientNodeIdBase;
        PrintWriter pw = null;
        if (opt.logFile != null && opt.logFile.length() > 0) {
            File f = new File(opt.logFile);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            // [performance 2026-10-24] the file write happens on a log thread (-Ddfhost.log.async=false = old synchronous writer)
            java.io.OutputStream fo = new FileOutputStream(f, true);
            if (dfhost.AsyncLogStream.enabled()) {
                fo = new dfhost.AsyncLogStream(fo, "frontend");
                dfhost.AsyncLogStream.installStdout();
            }
            pw = new PrintWriter(new OutputStreamWriter(fo, "UTF-8"), true);
        }
        this.logOut = pw;
    }

    public RecordCodec codec() {
        return codec;
    }

    public void setApplicationHandler(ApplicationHandler h) {
        this.handler = h;
    }

    /** [frontend addition] */
    public void setCloseHandler(CloseHandler h) {
        this.closeHandler = h;
    }

    public int localPort() {
        return server == null ? -1 : server.getLocalPort();
    }

    public List<ServerSideHandshake> connections() {
        return new ArrayList<ServerSideHandshake>(connections);
    }

    // ------------------------------------------------------------------ config loading

    /** Reads &lt;FileKeys&gt;&lt;Key Index="n" Value="..."/&gt; from a client/standalone/cluster XML. */
    public static List<TransportPackets.FileKey> loadFileKeys(File xml) throws IOException {
        String s = readText(xml);
        List<TransportPackets.FileKey> keys = new ArrayList<TransportPackets.FileKey>();
        Matcher block = Pattern.compile("<FileKeys>(.*?)</FileKeys>", Pattern.DOTALL).matcher(s);
        if (!block.find()) {
            throw new IOException("no <FileKeys> in " + xml);
        }
        Matcher m = Pattern.compile("<Key\\s+Index\\s*=\\s*[\"'](\\d+)[\"']\\s+Value\\s*=\\s*[\"']([^\"']*)[\"']")
                .matcher(block.group(1));
        while (m.find()) {
            keys.add(new TransportPackets.FileKey(Integer.parseInt(m.group(1)), m.group(2)));
        }
        return keys;
    }

    static Map<String, List<String>> loadAccounts(File f) throws IOException {
        Map<String, List<String>> map = new LinkedHashMap<String, List<String>>();
        for (String line : readText(f).split("\r?\n")) {
            line = line.trim();
            if (line.length() == 0 || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = line.substring(0, eq);
            String v = line.substring(eq + 1);
            String secret = v.startsWith("#") ? v.substring(1).toUpperCase() : Handshake.secretFromPassword(v);
            List<String> l = map.get(name);
            if (l == null) {
                l = new ArrayList<String>();
                map.put(name, l);
            }
            l.add(secret);
        }
        return map;
    }

    static String readText(File f) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            StringBuilder sb = new StringBuilder();
            char[] b = new char[8192];
            int n;
            while ((n = r.read(b)) > 0) {
                sb.append(b, 0, n);
            }
            return sb.toString();
        } finally {
            r.close();
        }
    }

    List<String> secretsFor(String account) {
        List<String> l = new ArrayList<String>();
        List<String> a = accountSecrets.get(account);
        if (a != null) {
            l.addAll(a);
        }
        for (String p : opt.passwords) {
            l.add(Handshake.secretFromPassword(p));
        }
        for (String s : opt.secrets) {
            l.add(s.toUpperCase());
        }
        if (opt.tryEmptyPassword) {
            l.add(Handshake.secretFromPassword(""));
        }
        return l;
    }

    // ------------------------------------------------------------------ lifecycle

    public synchronized void start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName(opt.bind), opt.port));
        log("listening on " + server.getLocalSocketAddress() + " (cipher " + (opt.rabbit ? "Rabbit" : "RC4") + ", node "
                + opt.serverNodeId + ", " + fileKeys.size() + " file keys from " + opt.fileKeysXml + ")");
        acceptThread = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "frontend-accept");
        acceptThread.start();
    }

    private void acceptLoop() {
        while (!stopping) {
            Socket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                if (!stopping) {
                    log("accept failed: " + e);
                }
                break;
            }
            String refuse = admit(s);   // [audit3 W1-E L1-14] pre-auth caps + auth back-off, before a thread is spent
            if (refuse != null) {
                long n = ++refusedAtAccept;
                if (n <= 20 || n % 1000 == 0) {
                    log("[" + s.getRemoteSocketAddress() + "] refused at accept (#" + n + "): " + refuse);
                }
                try {
                    s.close();
                } catch (IOException e) {
                    // ignore
                }
                continue;
            }
            final ServerSideHandshake c = new ServerSideHandshake(s, newConfig(), connectionListener);
            connections.add(c);
            log("[" + c.peer() + "] connected, client NodeID " + c.clientNodeId());
            Thread t = new Thread(c, "frontend-conn-" + c.clientNodeId());
            t.setDaemon(true);
            t.start();
        }
    }

    /** [audit3 W1-E] connections closed at accept (pre-auth caps, blocked IP). */
    private volatile long refusedAtAccept;

    /** [audit3 W1-E] null = accept the new socket; else why it is closed at once. Accept thread only. */
    private String admit(Socket s) {
        String ip = ServerSideHandshake.ipOf(s);
        if (opt.authGuard != null && opt.authGuard.ipBlocked(ip)) {
            return "too many failed logins from " + ip;
        }
        int total = 0, fromIp = 0;
        for (ServerSideHandshake c : connections) {
            if (!c.preAuth()) {
                continue;
            }
            total++;
            if (ip != null && ip.equals(c.peerIp())) {
                fromIp++;
            }
        }
        return capProblem(ip, fromIp, total, opt.preAuthPerIp, opt.preAuthTotal);
    }

    /** [audit3 W1-E] the pre-auth cap decision for a new connection (unit-tested). 0 = no cap. */
    static String capProblem(String ip, int fromIp, int total, int perIpCap, int totalCap) {
        if (perIpCap > 0 && fromIp >= perIpCap) {
            return fromIp + " connections from " + ip + " still in the handshake (dfhost.net.preAuthPerIp " + perIpCap + ")";
        }
        if (totalCap > 0 && total >= totalCap) {
            return total + " connections still in the handshake (dfhost.net.preAuthTotal " + totalCap + ")";
        }
        return null;
    }

    /** [audit3 W1-E] one line for the Frontend report. */
    public String guardReport() {
        int pre = 0;
        for (ServerSideHandshake c : connections) {
            if (c.preAuth()) {
                pre++;
            }
        }
        return "connections " + connections.size() + " (" + pre + " in the handshake), refused at accept " + refusedAtAccept;
    }

    private synchronized ServerSideHandshake.Config newConfig() {
        ServerSideHandshake.Config c = new ServerSideHandshake.Config();
        c.serverNodeId = opt.serverNodeId;
        c.rabbit = opt.rabbit;
        c.clientNodeId = nextClientNode++;
        c.setupText = opt.setupText;
        c.setupValue34 = opt.setup34;
        c.setupValue38 = opt.setup38;
        c.fileKeys = fileKeys;
        c.secrets = opt.secretProvider != null ? opt.secretProvider : new ServerSideHandshake.SecretProvider() {
            public List<String> secretsFor(String accountName) {
                return FrontendListener.this.secretsFor(accountName);
            }
        };
        c.setupHook = opt.setupHook;   // [frontend addition]
        c.acceptUnverified = opt.acceptUnverified;
        c.order = opt.order;
        c.fileKeyDelayMs = opt.fileKeyDelayMs;
        c.serverPingIntervalMs = opt.serverPingMs;
        c.pongExtra = opt.pongExtra;
        c.codec = codec;
        c.setupDeadlineMs = opt.setupDeadlineMs;   // [audit3 W1-E]
        c.authDeadlineMs = opt.authDeadlineMs;
        c.authGuard = opt.authGuard;
        return c;
    }

    public synchronized void stop() {
        if (stopping) {
            return;
        }
        stopping = true;
        try {
            if (server != null) {
                server.close();
            }
        } catch (IOException e) {
            // ignore
        }
        for (ServerSideHandshake c : connections) {
            c.close();
        }
        log("listener stopped");
    }

    // ------------------------------------------------------------------ sending

    /** Sends to one connection. */
    public void send(ServerSideHandshake c, Record r) throws IOException {
        c.send(r);
    }

    /** Sends to the most recent open connection; returns false when there is none. */
    public boolean send(Record r) throws IOException {
        for (int i = connections.size() - 1; i >= 0; i--) {
            ServerSideHandshake c = connections.get(i);
            if (!c.isClosed()) {
                c.send(r);
                return true;
            }
        }
        return false;
    }

    /** Sends to every open connection; returns how many were sent. */
    public int broadcast(Record r) {
        int n = 0;
        for (ServerSideHandshake c : connections) {
            if (!c.isClosed()) {
                try {
                    c.send(r);
                    n++;
                } catch (IOException e) {
                    log("[" + c.peer() + "] send failed: " + e);
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ logging

    private final ServerSideHandshake.Listener connectionListener = new ServerSideHandshake.Listener() {
        public void onRecordIn(ServerSideHandshake c, Record r) {
            if (opt.logRecords) logRecord(c, "<<", r);   // [performance 2026-10-24] runs BEFORE the record is handled: opt-in
        }

        public void onRecordOut(ServerSideHandshake c, Record r) {
            if (opt.logRecords) logRecord(c, ">>", r);
        }

        public void onApplicationRecord(ServerSideHandshake c, Record r) {
            ApplicationHandler h = handler;
            if (h != null) {
                h.onRecord(c, r);
            }
        }

        public void onEvent(ServerSideHandshake c, String message) {
            log("[" + c.peer() + "] " + message);
        }

        public void onClosed(ServerSideHandshake c, Throwable cause) {
            connections.remove(c);
            log("[" + c.peer() + "] closed" + (cause == null ? "" : ": " + cause));
            CloseHandler ch = closeHandler;   // [frontend addition]
            if (ch != null) {
                ch.onClosed(c, cause);
            }
        }
    };

    private void logRecord(ServerSideHandshake c, String dir, Record r) {
        String extra = TransportPackets.describePayload(r);
        log("[" + c.peer() + "] " + dir + " " + r.describe(codec, opt.dumpBytes) + (extra == null ? "" : "  " + extra));
    }

    private final SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");

    public synchronized void log(String msg) {
        String line = time.format(new Date()) + " " + msg;
        if (opt.echoToStdout) {
            System.out.println(line);
        }
        if (logOut != null) {
            logOut.println(line);
        }
    }

    // ------------------------------------------------------------------ main

    public static Options parseArgs(String[] args) {
        Options o = new Options();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("--port")) {
                o.port = Integer.parseInt(args[++i]);
            } else if (a.equals("--bind")) {
                o.bind = args[++i];
            } else if (a.equals("--log")) {
                o.logFile = args[++i];
            } else if (a.equals("--filekeys")) {
                o.fileKeysXml = args[++i];
            } else if (a.equals("--cipher")) {
                o.rabbit = args[++i].equalsIgnoreCase("rabbit");
            } else if (a.equals("--node")) {
                o.serverNodeId = Integer.parseInt(args[++i]);
            } else if (a.equals("--client-node-base")) {
                o.clientNodeIdBase = Integer.parseInt(args[++i]);
            } else if (a.equals("--password")) {
                o.passwords.add(args[++i]);
            } else if (a.equals("--secret")) {
                o.secrets.add(args[++i]);
            } else if (a.equals("--accounts")) {
                o.accountsFile = args[++i];
            } else if (a.equals("--no-empty-password")) {
                o.tryEmptyPassword = false;
            } else if (a.equals("--accept-unverified")) {
                o.acceptUnverified = true;
            } else if (a.equals("--key-order")) {
                o.order = args[++i].equalsIgnoreCase("swapped") ? Handshake.Order.SWAPPED : Handshake.Order.OBSERVED;
            } else if (a.equals("--filekey-delay")) {
                o.fileKeyDelayMs = Long.parseLong(args[++i]);
            } else if (a.equals("--server-ping")) {
                o.serverPingMs = Long.parseLong(args[++i]);
            } else if (a.equals("--pong-extra")) {
                o.pongExtra = Integer.parseInt(args[++i]);
            } else if (a.equals("--setup-text")) {
                o.setupText = args[++i];
            } else if (a.equals("--setup-34")) {
                o.setup34 = Integer.parseInt(args[++i]);
            } else if (a.equals("--setup-38")) {
                o.setup38 = Integer.parseInt(args[++i]);
            } else if (a.equals("--proxy-table")) {
                o.proxyTable = args[++i];
            } else if (a.equals("--dump")) {
                o.dumpBytes = Integer.parseInt(args[++i]);
            } else if (a.equals("--max-seconds")) {
                o.maxSeconds = Integer.parseInt(args[++i]);
            } else {
                throw new IllegalArgumentException("unknown option " + a + " (see the FrontendListener javadoc)");
            }
        }
        return o;
    }

    public static void main(String[] args) throws Exception {
        Options o = parseArgs(args);
        final FrontendListener l = new FrontendListener(o);
        l.setApplicationHandler(new ApplicationHandler() {
            public void onRecord(ServerSideHandshake c, Record r) {
                // logging already done by onRecordIn; no game logic attached yet
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread("frontend-shutdown") {
            public void run() {
                l.stop();
            }
        });
        l.start();
        if (o.maxSeconds > 0) {
            Thread.sleep(o.maxSeconds * 1000L);
            l.stop();
            System.exit(0);
        }
        l.acceptThread.join();
    }
}
