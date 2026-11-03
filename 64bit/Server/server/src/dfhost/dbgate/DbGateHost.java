package dfhost.dbgate;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import dfhost.proxy.ProxyTable.ProxyClass;

/**
 * The DB gate (node 104, "Database" / dbserver.xml in the original cluster) and the storage node (103,
 * "StorageModule") as one small Java process WITHOUT game logic: it accepts the same {@link NodeLink}
 * TCP framing as {@link dfhost.cluster.Router} (u16 proxyId, u8 flags, i64 src, i64 dst, u32 len,
 * payload), any number of peers per listen port, decodes the requests with
 * {@link ProxyCodec} and the real game classes (test1048.jar) and answers on the same connection:
 *
 * <ul>
 * <li>259 bck (proxy 423) {bxM conn, bxN ctx, aeO sql} -> 260 ekn (433) {bxM, bxN, fqe hsy} via {@link SqlEngine};
 *     a READ the engine does not implement gets an empty result (ErrorCode 0) and is logged; [audit-3 W1-A L1-19] a WRITE
 *     (INSERT / REPLACE / UPDATE / DELETE / CALL) that cannot run, or whose table could not be saved, gets a non-zero
 *     ErrorCode (1064 unsupported, 1146 unknown table, 1305 unknown procedure, 1105 engine error, 1030 save failed).</li>
 * <li>515 lgj (496) {bxN, liq last, lip first} -> 516 ewn (497) {bxN, aCu SFGUID[], fFW done} via {@link ObjectStore}.</li>
 * <li>513 ckf (498) {bxN, dHo bro[] (FO 1 read / 2 write / 3 delete, bT guid, cNM dox), awP} -> 514 gks (499)
 *     {bxN, hqH isq[] (FO, bT, cW 0 ok / 1 failed / 2 not found, cNM)}. [audit-3 W1-A L1-07] The 514 is ALWAYS sent once the
 *     request decoded: an op that throws answers cW=1 alone; a failed journal commit rolls the batch back and answers every
 *     write / delete of it with cW=1 (the game then reports a failed save instead of waiting for ever).</li>
 * <li>278 jlr (436) audit log -> appended to events.log, no answer.</li>
 * </ul>
 * Replies go from the request's destination GUID (e.g. (104,1800,1)) back to its source.
 *
 * <p>Properties (-D or key=value arguments): dbgate.listen (ports, default 31104), dbgate.dir (data
 * directory, default Source/server_host/dbgate), dbgate.accounts (Frontend accounts.properties, mirrored
 * into login_accounts / User), dbgate.log (default data/dbgate.log), dbgate.maxSeconds (0 = run forever),
 * dbgate.verbose (log every statement, default true).
 */
public final class DbGateHost {

    static final int P_BCK = 423, P_EKN = 433, P_LPS = 424, P_CZN = 425, P_BAK = 426, P_CWA = 427, P_EDJ = 428, P_CSW = 429,
            P_KMB = 430, P_HIU = 431, P_HSY = 432, P_BRO = 493, P_ISQ = 494, P_LGJ = 496, P_EWN = 497, P_CKF = 498, P_GKS = 499,
            P_JLR = 436;

    private final Properties cfg;
    private final File dir;
    private final ProxyCodec codec;
    private final ProxyTable table;
    private final Msgs msgs;
    private final SqlEngine sql;
    private final ObjectStore store;
    private final PrintWriter log;
    private final PrintWriter events;
    private final boolean verbose;
    private final File accountsFile;
    private long accountsStamp = -1;
    private final Map<String, Integer> unsupported = new ConcurrentHashMap<String, Integer>();
    private final Map<String, Long> counters = new TreeMap<String, Long>();
    private final List<Conn> conns = new ArrayList<Conn>();

    public static void main(String[] args) throws Exception {
        Properties p = new Properties();
        for (String k : System.getProperties().stringPropertyNames()) {
            if (k.startsWith("dbgate.") || k.startsWith("dfhost.")) {
                p.setProperty(k, System.getProperty(k));
            }
        }
        for (String a : args) {
            int eq = a.indexOf('=');
            if (eq > 0) {
                String k = a.substring(0, eq).trim();
                p.setProperty(k.startsWith("dbgate.") ? k : "dbgate." + k, a.substring(eq + 1).trim());
            }
        }
        final DbGateHost h = new DbGateHost(p);
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                h.shutdown();
            }
        }));
        h.run();
    }

    public DbGateHost(Properties p) throws IOException {
        this.cfg = p;
        dir = new File(p.getProperty("dbgate.dir", dfhost.Home.path("Source/server_host/dbgate")));
        dir.mkdirs();
        File lf = new File(p.getProperty("dbgate.log", dfhost.Home.path("data/dbgate.log")));
        if (lf.getParentFile() != null) {
            lf.getParentFile().mkdirs();
        }
        log = new PrintWriter(new OutputStreamWriter(new FileOutputStream(lf, false), "UTF-8"), true);
        events = new PrintWriter(new OutputStreamWriter(new FileOutputStream(new File(dir, "events.log"), true), "UTF-8"), true);
        verbose = !"false".equalsIgnoreCase(p.getProperty("dbgate.verbose", "true"));
        accountsFile = new File(p.getProperty("dbgate.accounts", dfhost.Home.path("Source/server_host/accounts/accounts.properties")));
        codec = new ProxyCodec(ProxyTable.loadDefault());
        table = codec.table();
        msgs = new Msgs(codec);
        sql = new SqlEngine(new File(dir, "sql"));
        sql.loadSchemaFile(new File(dir, "schema.txt"));
        sql.setHook(new SqlEngine.TableHook() {
            public void beforeUse(SqlEngine e, String t) {
                if (t.equals("login_accounts") || t.equals("user")) {
                    syncAccounts();
                    fillOrphanAccounts();
                }
                StatsProcedures.beforeUse(e, t);   // [parity dbhandlers 2026-10-29] derived highscore tables
            }
        });
        sql.setLog(new SqlEngine.Log() {
            public void log(String line) {
                if (line != null && line.contains("SAVE FAILED")) {   // [parity savesafety] the engine also logs mode / info lines
                    count("sql save failed");
                }
                DbGateHost.this.log(line);
            }
        });
        log(sql.transactionMode());   // [parity savesafety 2026-10-29] -Ddfhost.sql.transactions
        registerProcedures();
        store = new ObjectStore(new File(dir, "storage/objects.dat"));
        store.setLog(new ObjectStore.Log() {
            public void log(String line) {
                DbGateHost.this.log(line);
            }
        });
        syncAccounts();
        log("dbgate: data dir " + dir.getAbsolutePath() + ", sql tables " + sql.tableNames() + ", storage objects " + store.size());
        for (String n : sql.recoveryNotes) log("dbgate: RECOVERY " + n);   // [persistence audit 2026-10-22]
        for (String n : store.startupNotes()) log("dbgate: RECOVERY storage " + n);
    }

    private void registerProcedures() {
        SqlEngine.Procedure empty = new SqlEngine.Procedure() {
            public SqlEngine.Result call(SqlEngine e, List<Object> args) {
                return new SqlEngine.Result();
            }
        };
        // jis.java:1986 (login), fnt.java:55 (PSO load: no row = defaults), ewj.java:611
        sql.register("characterLoggedIn", empty);
        PlayerPersistenceProcedures.register(sql);   // [persistence audit 2026-10-22] was empty: meditation + prayer timer never read back
        // [parity dbhandlers 2026-10-29, notes/parity_dbhandlers.md] GM ban (ewj.java:611): stored in bans.properties next to the
        // accounts file, refused at login by the Frontend (AccountBans.refusal); scanMeditationPollTable (mbw) and updatePlayerName
        // (ewj.java:564) live in PlayerPersistenceProcedures.
        AccountBans.register(sql, accountsFile, new AccountBans.Logger() {
            public void log(String line) {
                DbGateHost.this.log(line);
            }
        });
        // clan system: createClan, updateClanGUID, deleteClan, kill/gank/revive counters, vault log (notes/clans_impl.md)
        ClanProcedures.register(sql);
        // [economy test 2026-10-21] crafting statistics (jio.java:169 updateCraftingOverviewTable; notes/economy_test.md)
        CraftingProcedures.register(sql);
        // [parity dbhandlers 2026-10-29] statistics writers + derived highscores (PvP, PvE, gank/revive, destruction, enchanting)
        StatsProcedures.register(sql);
        // [audit-3 W1-A L1-19] the other procedures the game calls (JavaDump grep "Call ") and the gate does not implement. An
        // unknown CALL is now an ERROR (1305); these keep their previous answer, an empty result with ErrorCode 0, explicitly:
        // statistics / history tables the server does not keep, and the character expiry / restore / rename book-keeping whose
        // callers already worked with the empty answer (dms.java:221 checks the code, so it must stay 0).
        // [parity dbhandlers 2026-10-29] expireCharacter / restoreHistoricID stay empty on purpose: their workers (iuf / itt, every
        // 60 s) only run for login_characters.Enabled=2/5 rows, inactive accounts (User.lastactive, a column we do not keep) and
        // restore_requests rows, which nothing in this server writes. characterLoggedIn (jis.java:1986) is fire-and-forget.
        String[] noops = {
            "expireCharacter",                  // dms.java:221 (character expiry bookkeeping)
            "restoreHistoricID",                // daw.java:261 (historic character restore bookkeeping)
        };
        for (String n : noops) {
            if (!sql.hasProcedure(n)) {
                sql.register(n, empty);
            }
        }
    }

    /** Mirrors the Frontend's accounts.properties into login_accounts(AccountID, Username) and User(AccountID, login). */
    private void syncAccounts() {
        if (!accountsFile.isFile() || accountsFile.lastModified() + accountsFile.length() == accountsStamp) {
            return;
        }
        accountsStamp = accountsFile.lastModified() + accountsFile.length();
        Properties a = new Properties();
        try {
            InputStream in = new FileInputStream(accountsFile);
            try {
                a.load(in);
            } finally {
                in.close();
            }
        } catch (IOException e) {
            log("dbgate: cannot read " + accountsFile + ": " + e);
            return;
        }
        int n = 0;
        for (String k : a.stringPropertyNames()) {
            if (!k.startsWith("account.") || !k.endsWith(".id")) {
                continue;
            }
            String name = k.substring("account.".length(), k.length() - 3);
            long id;
            try {
                id = Long.parseLong(a.getProperty(k).trim());
            } catch (NumberFormatException e) {
                continue;
            }
            sql.upsertRow("login_accounts", new String[] {"AccountID", "Username"}, new Object[] {id, name}, new String[] {"AccountID"}, true);
            sql.upsertRow("User", new String[] {"AccountID", "login"}, new Object[] {id, name}, new String[] {"AccountID"}, true);
            n++;
        }
        log("dbgate: synced " + n + " account(s) from " + accountsFile);
    }

    /** For AccountSyncTest. */
    SqlEngine sqlEngine() {
        return sql;
    }

    private boolean inOrphanFill;

    /**
     * [new-account fix 2026-10-21] Safety net behind syncAccounts: every AccountID that owns a login_characters row but has no
     * login_accounts row (accounts file of another Frontend, file not yet visible, hand-made rows) gets a placeholder
     * login_accounts / User row with Username "account&lt;ID&gt;". Without a row the GL's kys lookup finds 0 rows and the
     * GameLogic node dies with an NPE (notes/spawning_and_gm_spawn.md 6.2). A real name from accounts.properties replaces it at
     * the next sync. Runs on every statement that touches login_accounts / User (cheap: a few hundred rows at most).
     */
    private void fillOrphanAccounts() {
        if (inOrphanFill) {
            return;
        }
        inOrphanFill = true;
        try {
            java.util.Set<Object> have = new java.util.HashSet<Object>();
            for (Object[] r : sql.execute("SELECT AccountID FROM login_accounts").rows) {
                have.add(r[0]);
            }
            for (Object[] r : sql.execute("SELECT AccountID FROM login_characters").rows) {
                Object id = r[0];
                if (id == null || have.contains(id)) {
                    continue;
                }
                have.add(id);
                String name = "account" + id;
                sql.upsertRow("login_accounts", new String[] {"AccountID", "Username"}, new Object[] {id, name}, new String[] {"AccountID"}, true);
                sql.upsertRow("User", new String[] {"AccountID", "login"}, new Object[] {id, name}, new String[] {"AccountID"}, true);
                log("dbgate: no login_accounts row for AccountID " + id + " (owns characters): created placeholder '" + name + "'");
            }
        } catch (RuntimeException e) {
            log("dbgate: fillOrphanAccounts failed: " + e);
        } finally {
            inOrphanFill = false;
        }
    }

    // ================================================================== network

    private void run() throws Exception {
        listen();
        loop();
    }

    /** Opens the listen ports (accept threads are daemons); CrashSafetyTest runs a gate in-process this way. */
    void listen() throws IOException {
        String listen = cfg.getProperty("dbgate.listen", "31104");
        for (String s : listen.split(",")) {
            s = s.trim();
            if (s.length() == 0) {
                continue;
            }
            final int port = Integer.parseInt(s.substring(s.indexOf('@') + 1).trim());
            // [ops baseline 2026-10-21] bind address: dfhost.bindAddress (key=value argument or -D; default 127.0.0.1,
            // "0.0.0.0" = every interface as before). The gate speaks plaintext SQL and storage frames.
            String bind = cfg.getProperty("dfhost.bindAddress", System.getProperty("dfhost.bindAddress", "127.0.0.1")).trim();
            boolean any = bind.length() == 0 || bind.equals("0.0.0.0") || bind.equals("*");
            final ServerSocket ss = new ServerSocket();
            ss.bind(any ? new java.net.InetSocketAddress(port) : new java.net.InetSocketAddress(bind, port));
            log("dbgate: listening on " + (any ? "*" : bind) + ":" + port + " (nodes 104 sql + 103 storage)");
            Thread t = new Thread(new Runnable() {
                public void run() {
                    while (true) {
                        try {
                            Socket so = ss.accept();
                            so.setTcpNoDelay(true);
                            Conn c = new Conn(so);
                            synchronized (conns) {
                                conns.add(c);
                            }
                            Thread ct = new Thread(c, "dbgate-conn-" + so.getRemoteSocketAddress());
                            ct.setDaemon(true);
                            ct.start();
                        } catch (IOException e) {
                            log("dbgate: accept on " + port + " failed: " + e);
                            return;
                        }
                    }
                }
            }, "dbgate-accept-" + port);
            t.setDaemon(true);
            t.start();
        }
    }

    private void loop() throws Exception {
        long maxSeconds = Long.parseLong(cfg.getProperty("dbgate.maxSeconds", "0"));
        long start = System.currentTimeMillis();
        long lastReport = start;
        long lastRetry = start;
        while (maxSeconds <= 0 || System.currentTimeMillis() - start < maxSeconds * 1000L) {
            Thread.sleep(500);
            if (System.currentTimeMillis() - lastRetry >= 5000) {
                lastRetry = System.currentTimeMillis();
                try {
                    sql.retryDirty();   // [audit-3 W1-A L1-18] tables whose memory is ahead of their file
                } catch (Throwable e) {
                    log("dbgate: table save retry failed: " + e);
                }
            }
            if (System.currentTimeMillis() - lastReport >= 60000) {
                lastReport = System.currentTimeMillis();
                log(report());
            }
        }
        log("dbgate: maxSeconds reached");
        System.exit(0);
    }

    private volatile boolean shutDown;

    private synchronized void shutdown() {
        if (shutDown) {
            return;
        }
        shutDown = true;
        try {
            int left = sql.retryDirty();
            if (left > 0) {
                log("dbgate: shutdown with " + left + " table(s) still NOT saved (see SAVE FAILED lines)");
            }
        } catch (Throwable e) {
            log("dbgate: shutdown table save failed: " + e);
        }
        try {
            store.close();   // [audit-3 W1-A] commit + fsync + close (was flush only: the last second could miss the disk)
        } catch (Throwable e) {
            log("dbgate: shutdown: storage close FAILED: " + e);
        }
        log(report());
        log("dbgate: shut down");
    }

    public String report() {
        StringBuilder sb = new StringBuilder("dbgate report: ");
        synchronized (counters) {
            sb.append(counters);
        }
        sb.append(" storage objects=").append(store.size()).append(" reads=").append(store.reads).append(" writes=").append(store.writes)
                .append(" deletes=").append(store.deletes).append(" ranges=").append(store.rangeQueries);
        // [audit-3 W1-A] failures are part of every report line (0 = healthy)
        sb.append(" commitFailures=").append(store.commitFailures).append(" compactFailures=").append(store.compactFailures)
                .append(" sqlSaveFailures=").append(sql.saveFailures).append(" dirtyTables=").append(sql.dirtyCount());
        sb.append(" txCommits=").append(sql.txCommits).append(" txRollbacks=").append(sql.txRollbacks)
                .append(" txGroupCommits=").append(sql.txGroupCommits);   // [parity savesafety 2026-10-29]
        String sf = store.failure();
        if (sf != null) {
            sb.append(" STORAGE FAILED: ").append(sf);
        }
        sb.append("\n   tables ").append(sql.tableNames());
        for (Map.Entry<String, Integer> e : unsupported.entrySet()) {
            sb.append("\n   unsupported x").append(e.getValue()).append("  ").append(e.getKey());
        }
        return sb.toString();
    }

    private void count(String k) {
        synchronized (counters) {
            Long v = counters.get(k);
            counters.put(k, v == null ? 1L : v + 1);
        }
    }

    /** One accepted peer link (a gld, GL, AI or WebGate host). */
    private final class Conn implements Runnable {
        final Socket so;
        final DataOutputStream out;
        int peerNode = -1;

        Conn(Socket so) throws IOException {
            this.so = so;
            out = new DataOutputStream(new BufferedOutputStream(so.getOutputStream(), 65536));
        }

        public void run() {
            log("dbgate: link up " + so.getRemoteSocketAddress());
            try {
                DataInputStream in = new DataInputStream(new BufferedInputStream(so.getInputStream(), 65536));
                while (true) {
                    int proxyId = in.readUnsignedShort();
                    int flags = in.readUnsignedByte();
                    long src = in.readLong();
                    long dst = in.readLong();
                    int len = in.readInt();
                    if (len < 0 || len > 64 * 1024 * 1024) {
                        throw new IOException("bad frame length " + len);
                    }
                    byte[] payload = new byte[len];
                    in.readFully(payload);
                    if (peerNode < 0 && !Guid.isClientNode(Guid.node(src)) && Guid.node(src) != 0) {
                        peerNode = Guid.node(src);
                        log("dbgate: link " + so.getRemoteSocketAddress() + " identified as node" + peerNode);
                    }
                    handle(this, new NodeLink.Frame(proxyId, flags, src, dst, payload));
                }
            } catch (IOException e) {
                log("dbgate: link down " + so.getRemoteSocketAddress() + " (node" + peerNode + "): " + e);
            } finally {
                synchronized (conns) {
                    conns.remove(this);
                }
                try {
                    so.close();
                } catch (IOException ignored) {
                    // closing
                }
            }
        }

        void send(Object msg) throws Exception {
            NodeLink.Frame f = msgs.toFrame(msg);
            synchronized (out) {
                out.writeShort(f.proxyId);
                out.writeByte(f.flags);
                out.writeLong(f.src);
                out.writeLong(f.dst);
                out.writeInt(f.payload.length);
                out.write(f.payload);
                out.flush();
            }
        }
    }

    // ================================================================== dispatch

    private void handle(Conn c, NodeLink.Frame f) {
        try {
            switch (f.proxyId) {
                case P_BCK:
                    onSql(c, f);
                    break;
                case P_LGJ:
                    onRange(c, f);
                    break;
                case P_CKF:
                    onOps(c, f);
                    break;
                case P_JLR: {
                    count("278 log");
                    Object m = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
                    events.println(stamp() + " " + Guid.str(f.src) + " " + msgs.describe(m));
                    break;
                }
                default: {
                    count("other proxy " + f.proxyId);
                    String desc;
                    try {
                        desc = msgs.describe(msgs.decode(f.proxyId, f.payload, f.src, f.dst));
                    } catch (Exception e) {
                        desc = msgs.name(f.proxyId) + " (" + f.payload.length + " bytes, undecodable: " + e + ")";
                    }
                    log("dbgate: unhandled " + desc + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst) + " (no answer)");
                }
            }
        } catch (Throwable e) {
            count("errors");
            log("dbgate: handling proxy " + f.proxyId + " from " + Guid.str(f.src) + " failed" + (f.proxyId == P_CKF || f.proxyId == P_BCK
                    ? " BEFORE A REPLY COULD BE BUILT (request undecodable or link down; the sender gets no answer)" : "") + ": " + e);
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; i < Math.min(6, st.length); i++) {
                log("      at " + st[i]);
            }
        }
    }

    // ------------------------------------------------------------------ 259 -> 260

    private void onSql(Conn c, NodeLink.Frame f) throws Exception {
        Object q = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
        String conn = (String) msgs.get(q, "bxM");
        int ctx = msgs.getInt(q, "bxN");
        String text = (String) msgs.get(q, "aeO");
        long t0 = System.nanoTime();
        SqlEngine.Result r;
        String note;
        try {
            r = sql.execute(text == null ? "" : text);
            note = r.summary + (r.errorCode != 0 ? " ERROR " + r.errorCode : "");
            count("259 sql");
            if (r.failure != null) {
                // [audit-3 W1-A L1-19] a write that did not happen: always logged, tallied with the unsupported statements
                note = "FAILED " + r.failure + " -> ERROR " + r.errorCode;
                count("259 sql failed write");
                String key = normalize(text) + "  [ERROR " + r.errorCode + ": " + clip(r.failure, 120) + "]";
                Integer n = unsupported.get(key);
                unsupported.put(key, n == null ? 1 : n + 1);
            }
        } catch (SqlEngine.Unsupported u) {
            r = new SqlEngine.Result();
            note = "UNSUPPORTED (" + u.getMessage() + ") -> empty result";
            String key = normalize(text) + "  [" + u.getMessage() + "]";
            Integer n = unsupported.get(key);
            unsupported.put(key, n == null ? 1 : n + 1);
            count("259 sql unsupported");
        } catch (RuntimeException e) {
            r = new SqlEngine.Result();
            note = "ENGINE ERROR " + e + " -> empty result";
            count("259 sql engine error");
        }
        Object hsy;
        try {
            hsy = buildResultSet(r);
        } catch (Exception e) {
            // [W1-A] a value the result classes cannot carry: answer an error instead of no answer at all
            SqlEngine.Result er = new SqlEngine.Result();
            er.errorCode = 1105;
            hsy = buildResultSet(er);
            note = "RESULT ENCODING FAILED " + e + " -> ERROR 1105";
            count("259 sql result encoding failed");
        }
        Object reply = msgs.create(P_EKN, f.dst, f.src);
        msgs.set(reply, "bxM", conn);
        msgs.set(reply, "bxN", ctx);
        msgs.set(reply, "fqe", hsy);
        c.send(reply);
        if (verbose || note.startsWith("UNSUPPORTED") || note.startsWith("ENGINE") || note.startsWith("FAILED") || note.startsWith("RESULT")) {
            log("sql " + Guid.str(f.src) + " [" + conn + " #" + ctx + "] " + clip(text, 400) + "  => " + note
                    + (r.rows.isEmpty() || r.rows.size() > 3 ? "" : " " + rowsText(r)) + String.format(Locale.ROOT, " (%.1f ms)", (System.nanoTime() - t0) / 1e6));
        }
    }

    private static String rowsText(SqlEngine.Result r) {
        StringBuilder sb = new StringBuilder();
        for (Object[] row : r.rows) {
            sb.append('[');
            for (int i = 0; i < row.length; i++) {
                sb.append(i == 0 ? "" : ", ").append(r.names[i]).append('=').append(row[i]);
            }
            sb.append(']');
        }
        return clip(sb.toString(), 300);
    }

    /** hsy {iyQ lps[], pq int, iyR hiu[], iyS int}; values cwa/kmb/edj/csw/bak with eiG = NULL flag. */
    private Object buildResultSet(SqlEngine.Result r) throws Exception {
        Object hsy = newObj(P_HSY);
        set(hsy, "pq", r.errorCode);
        set(hsy, "iyS", r.rowsAffected);
        Object cols = Array.newInstance(cls(P_LPS), r.names.length);
        for (int i = 0; i < r.names.length; i++) {
            Object l = newObj(P_LPS);
            set(l, "Type", r.types[i].code);
            set(l, "Name", r.names[i]);
            set(l, "lqH", r.types[i] == SqlEngine.Type.STRING ? 255 : 0);
            Array.set(cols, i, l);
        }
        set(hsy, "iyQ", cols);
        Object rows = Array.newInstance(cls(P_HIU), r.rows.size());
        for (int i = 0; i < r.rows.size(); i++) {
            Object[] row = r.rows.get(i);
            Object h = newObj(P_HIU);
            Object vals = Array.newInstance(cls(P_CZN), row.length);
            for (int c = 0; c < row.length; c++) {
                Array.set(vals, c, value(r.types[c], row[c]));
            }
            set(h, "ily", vals);
            Array.set(rows, i, h);
        }
        set(hsy, "iyR", rows);
        return hsy;
    }

    private Object value(SqlEngine.Type t, Object v) throws Exception {
        Object o;
        switch (t) {
            case INT:
                o = newObj(P_CWA);
                set(o, "Value", v == null ? 0 : (int) ((Number) SqlEngine.coerce(v, t)).longValue());
                break;
            case BIGINT:
                o = newObj(P_KMB);
                set(o, "hFI", v == null ? 0L : ((Number) SqlEngine.coerce(v, t)).longValue());
                break;
            case FLOAT:
                o = newObj(P_EDJ);
                set(o, "ake", v == null ? 0f : ((Number) SqlEngine.coerce(v, t)).floatValue());
                break;
            case DOUBLE:
                o = newObj(P_CSW);
                set(o, "iX", v == null ? 0d : ((Number) SqlEngine.coerce(v, t)).doubleValue());
                break;
            default:
                o = newObj(P_BAK);
                set(o, "Value", v == null ? null : SqlEngine.asString(v));
        }
        set(o, "eiG", v == null);
        return o;
    }

    // ------------------------------------------------------------------ 515 -> 516

    private void onRange(Conn c, NodeLink.Frame f) throws Exception {
        count("515 range");
        Object q = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
        int ctx = msgs.getInt(q, "bxN");
        long first = msgs.getGuid(q, "lip"), last = msgs.getGuid(q, "liq");
        List<Long> guids = store.range(first, last);
        final int chunk = 8192;
        int sent = 0;
        do {
            int n = Math.min(chunk, guids.size() - sent);
            Object arr = Array.newInstance(table.guidClass().javaClass(), n);
            for (int i = 0; i < n; i++) {
                Array.set(arr, i, table.newGuid(guids.get(sent + i)));
            }
            sent += n;
            Object reply = msgs.create(P_EWN, f.dst, f.src);
            msgs.set(reply, "bxN", ctx);
            msgs.set(reply, "aCu", arr);
            msgs.set(reply, "fFW", sent >= guids.size());
            c.send(reply);
        } while (sent < guids.size());
        if (verbose) {
            log("storage " + Guid.str(f.src) + " range #" + ctx + " " + Guid.str(first) + ".." + Guid.str(last) + " => " + guids.size() + " guid(s)");
        }
    }

    // ------------------------------------------------------------------ 513 -> 514

    /**
     * [audit-3 W1-A L1-07] Before: one Throwable inside the loop (codec, a journal IOException, a compaction failure inside
     * flush) unwound to handle(), which only logged - the ops before it were applied, NO 514 went out, the gld's save worker
     * never finished and every later save-all was refused "Save already in progress" until a restart. Now: the batch runs
     * under the store's lock (no other batch can interleave or be committed with it), each op has its own try/catch (cW=1
     * for that op), the commit is all-or-nothing (a failed journal write rolls the whole batch back: every write / delete of
     * it answers cW=1, reads keep their answer), and the reply is sent in every case once the request decoded.
     */
    private void onOps(Conn c, NodeLink.Frame f) throws Exception {
        count("513 ops");
        Object q = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
        int ctx = msgs.getInt(q, "bxN");
        Object ops = null;
        int n = 0;
        String fatal = null;
        try {
            ops = msgs.get(q, "dHo");
            n = ops == null ? 0 : Array.getLength(ops);
        } catch (Throwable e) {
            fatal = "ops array unreadable: " + e;
        }
        int[] type = new int[n];
        long[] guids = new long[n];
        int[] result = new int[n];
        Object[] outData = new Object[n];
        String[] dataClass = new String[n];
        int[] tally = new int[4];
        int failed = 0;
        String firstError = fatal;
        synchronized (store) {
            for (int i = 0; i < n; i++) {
                result[i] = 1;
                try {
                    Object op = Array.get(ops, i);
                    type[i] = (Integer) get(op, "FO");
                    guids[i] = table.guidValue(get(op, "bT"));
                    Object data = get(op, "cNM");
                    dataClass[i] = data != null ? data.getClass().getName() : null;
                    if (type[i] == 1) {
                        byte[] b = store.get(guids[i]);
                        if (b == null) {
                            result[i] = 2;
                        } else {
                            outData[i] = codec.decodeNested(b);
                            result[i] = 0;
                        }
                    } else if (type[i] == 2) {
                        if (data != null) {
                            store.put(guids[i], codec.encodeNested(data));
                            result[i] = 0;
                        }
                    } else if (type[i] == 3) {
                        result[i] = store.delete(guids[i]) ? 0 : 2;
                    }
                } catch (Throwable e) {
                    result[i] = 1;
                    outData[i] = null;
                    failed++;
                    count("513 op failed");
                    if (firstError == null) {
                        firstError = "op " + i + " (" + opName(type[i]) + Guid.str(guids[i]) + "): " + e;
                    }
                }
                if (type[i] >= 1 && type[i] <= 3) {
                    tally[type[i]]++;
                }
            }
            // [security pass 2 2026-11-01, SEC-07] a request that MIXES writes and deletes (only DfConsumeWrite builds one: a loaded
            // character written together with the pending records merged into it) is all-or-nothing: any failed op undoes the batch
            boolean undoAll = false;
            if (tally[2] > 0 && tally[3] > 0) {
                for (int i = 0; i < n && !undoAll; i++) {
                    if ((type[i] == 2 || type[i] == 3) && result[i] == 1) undoAll = true;
                }
                if (fatal != null) undoAll = true;
                if (undoAll) {
                    store.abort();
                    int undone = 0;
                    for (int i = 0; i < n; i++) {
                        if ((type[i] == 2 || type[i] == 3) && result[i] != 1) { result[i] = 1; undone++; }
                    }
                    failed += undone;
                    count("513 mixed batch undone");
                    log("dbgate: mixed write/delete ops #" + ctx + " from " + Guid.str(f.src) + " UNDONE (" + undone + " op(s) answered as failed, nothing of the batch stored): "
                            + firstError);
                }
            }
            try {
                store.flush();
            } catch (Throwable e) {
                // the store rolled the batch back: nothing of it is in memory or on disk
                count("513 commit failed");
                int undone = 0;
                for (int i = 0; i < n; i++) {
                    if ((type[i] == 2 || type[i] == 3) && result[i] == 0) {
                        result[i] = 1;
                        undone++;
                    }
                }
                failed += undone;
                if (firstError == null) {
                    firstError = "commit: " + e;
                }
                log("dbgate: STORAGE COMMIT FAILED for ops #" + ctx + " from " + Guid.str(f.src) + " (" + undone
                        + " write/delete op(s) answered as failed, nothing of the batch stored): " + e);
            }
        }
        Object results;
        try {
            results = Array.newInstance(cls(P_ISQ), n);
            for (int i = 0; i < n; i++) {
                Object res = newObj(P_ISQ);
                set(res, "FO", type[i]);
                set(res, "bT", table.newGuid(guids[i]));
                set(res, "cW", result[i]);
                set(res, "cNM", outData[i]);
                Array.set(results, i, res);
            }
        } catch (Throwable e) {
            // cannot build the answer objects (should not happen): an empty answer still ends the gld's wait
            log("dbgate: building the 514 for ops #" + ctx + " failed: " + e + " - answering with no results");
            results = Array.newInstance(cls(P_ISQ), 0);
            count("513 reply degraded");
        }
        Object reply = msgs.create(P_GKS, f.dst, f.src);
        msgs.set(reply, "bxN", ctx);
        msgs.set(reply, "hqH", results);
        c.send(reply);
        if (failed > 0) {
            log("dbgate: storage ops #" + ctx + " from " + Guid.str(f.src) + ": " + failed + " of " + n + " op(s) FAILED (cW=1); first: " + firstError);
        }
        if (verbose) {
            StringBuilder detail = new StringBuilder();
            for (int i = 0; i < Math.min(6, n); i++) {
                detail.append(i == 0 ? "" : ", ").append(opName(type[i])).append(Guid.str(guids[i]))
                        .append(dataClass[i] != null ? " " + dataClass[i] : outData[i] != null ? " " + outData[i].getClass().getName() : "")
                        .append(" -> ").append(result[i]);
            }
            log("storage " + Guid.str(f.src) + " ops #" + ctx + " read=" + tally[1] + " write=" + tally[2] + " delete=" + tally[3] + ": " + detail
                    + (n > 6 ? " ..." : ""));
        }
    }

    private static String opName(int type) {
        return type == 1 ? "read " : type == 2 ? "write " : type == 3 ? "delete " : "op" + type + " ";
    }

    /** Tests (CrashSafetyTest): the gate's storage, for fault injection. */
    ObjectStore objectStore() {
        return store;
    }

    // ================================================================== reflection helpers

    private Class<?> cls(int proxyId) throws Exception {
        ProxyClass pc = table.byId(proxyId);
        if (pc == null || pc.javaClass() == null) {
            throw new IllegalStateException("proxy " + proxyId + " has no Java class");
        }
        return pc.javaClass();
    }

    private Object newObj(int proxyId) throws Exception {
        return table.byId(proxyId).newInstance();
    }

    private static Field field(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                // superclass
            }
        }
        throw new IllegalArgumentException(c.getName() + " has no field " + name);
    }

    static void set(Object o, String name, Object v) throws Exception {
        field(o.getClass(), name).set(o, v);
    }

    static Object get(Object o, String name) throws Exception {
        return field(o.getClass(), name).get(o);
    }

    // ================================================================== logging

    private static String stamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date());
    }

    // [audit3 W2-E L4-09 2026-10-27] -Ddfhost.log.console=false: lines only in the log= file, not also on stdout (the private
    // stack redirected stdout to dbgate_console.log, a byte-identical second copy). Default true = unchanged.
    static final boolean LOG_CONSOLE = !"false".equalsIgnoreCase(System.getProperty("dfhost.log.console", "true"));

    synchronized void log(String s) {
        String line = stamp() + " " + s;
        log.println(line);
        if (LOG_CONSOLE) System.out.println(line);
    }

    static String clip(String s, int n) {
        if (s == null) {
            return "null";
        }
        s = s.replace('\n', ' ').replace('\r', ' ');
        return s.length() <= n ? s : s.substring(0, n) + "..(" + s.length() + ")";
    }

    /** SQL with literals replaced by '?' (key for the unsupported-statement tally). */
    static String normalize(String sql) {
        if (sql == null) {
            return "null";
        }
        String s = sql.replaceAll("'(?:[^'\\\\]|\\\\.)*'", "?").replaceAll("\"(?:[^\"\\\\]|\\\\.)*\"", "?").replaceAll("\\b\\d+(\\.\\d+)?\\b", "?");
        return clip(s.replaceAll("\\s+", " ").trim(), 300);
    }
}
