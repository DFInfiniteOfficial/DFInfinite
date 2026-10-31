package dfhost.dbgate;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A minimal MySQL-dialect SQL engine for the DB gate (node 104). It covers the statement shapes the
 * game Java sends (see Source/notes/dbgate_impl.md): single and multi-table SELECT (comma joins,
 * [INNER|LEFT] JOIN .. ON), WHERE / GROUP BY / HAVING / ORDER BY / LIMIT, the aggregates COUNT SUM MIN
 * MAX AVG GROUP_CONCAT, the common scalar functions, INSERT [IGNORE] .. VALUES (multi-row, ON DUPLICATE
 * KEY UPDATE), REPLACE, UPDATE, DELETE, CALL (registered procedures, otherwise an empty result) and a
 * few no-op statements. Anything else (sub-queries, INTERVAL arithmetic, SHOW, ...) throws
 * {@link Unsupported}; the caller answers those with an empty result set and logs them.
 *
 * <p>Semantics follow MySQL where it matters to the callers: case-insensitive table/column names and
 * string comparison, string/number coercion, COUNT -> BIGINT, MAX/MIN -> the column type, aggregates over
 * no rows -> one row of NULLs, RowsAffected for INSERT/UPDATE/DELETE, LAST_INSERT_ID().
 *
 * <p>Storage: one tab-separated file per table in the data directory (rewritten after every change),
 * plus an optional schema file declaring column types, keys and auto-increment columns. Thread-safe
 * (every public entry point is synchronized). Java 6 source level.
 */
public final class SqlEngine {

    // ================================================================== types and results

    /** Column/value type. {@code code} is the czn.Type / lps.Type code of the game's result classes. */
    public enum Type {
        INT(0), BIGINT(2), FLOAT(4), DOUBLE(5), STRING(6);
        public final int code;

        Type(int c) {
            code = c;
        }

        boolean integral() {
            return this == INT || this == BIGINT;
        }

        static Type parse(String s) {
            String u = s.trim().toUpperCase(Locale.ROOT);
            int p = u.indexOf('(');
            if (p >= 0) {
                u = u.substring(0, p).trim();
            }
            if (u.equals("INT") || u.equals("INTEGER") || u.equals("SMALLINT") || u.equals("TINYINT") || u.equals("MEDIUMINT")
                    || u.equals("BOOL") || u.equals("BOOLEAN") || u.equals("BIT") || u.equals("SIGNED") || u.equals("YEAR")) {
                return INT;
            }
            if (u.equals("BIGINT") || u.equals("UNSIGNED") || u.equals("LONG")) {
                return BIGINT;
            }
            if (u.equals("FLOAT") || u.equals("REAL")) {
                return FLOAT;
            }
            if (u.equals("DOUBLE") || u.equals("DECIMAL") || u.equals("NUMERIC") || u.equals("DEC")) {
                return DOUBLE;
            }
            return STRING;   // CHAR VARCHAR TEXT DATETIME TIMESTAMP DATE TIME BLOB ...
        }
    }

    /** A statement the engine does not implement (answered as an empty result by the gate). */
    public static final class Unsupported extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Unsupported(String m) {
            super(m);
        }
    }

    /** Result of one statement. Values are Long, Double, String or null. */
    public static final class Result {
        public String[] names = new String[0];
        public Type[] types = new Type[0];
        public List<Object[]> rows = new ArrayList<Object[]>();
        public int errorCode;
        public int rowsAffected;
        /** short description for the log ("select 1 row", "insert 1", ...). */
        public String summary = "";
        /** [audit-3 W1-A] why a statement failed (non-zero errorCode the gate must log loudly), null = ok / ordinary error. */
        public String failure;
    }

    static final class Column {
        final String name;
        Type type;

        Column(String n, Type t) {
            name = n;
            type = t;
        }
    }

    static final class Table {
        final String name;
        final List<Column> cols = new ArrayList<Column>();
        final List<Object[]> rows = new ArrayList<Object[]>();
        String[] key;          // unique key columns (ON DUPLICATE KEY / REPLACE / IGNORE), null = none
        String autoCol;        // AUTO_INCREMENT column, null = none
        long nextAuto = 1;
        boolean virtualOnly;   // never written to disk (e.g. a table the gate fills itself)

        Table(String n) {
            name = n;
        }

        int col(String n) {
            for (int i = 0; i < cols.size(); i++) {
                if (cols.get(i).name.equalsIgnoreCase(n)) {
                    return i;
                }
            }
            return -1;
        }

        int ensureColumn(String n, Type t) {
            int c = col(n);
            if (c >= 0) {
                return c;
            }
            cols.add(new Column(n, t == null ? heuristicType(n) : t));
            for (int i = 0; i < rows.size(); i++) {
                rows.set(i, Arrays.copyOf(rows.get(i), cols.size()));
            }
            return cols.size() - 1;
        }
    }

    /** A stored procedure (CALL name(args)). */
    public interface Procedure {
        Result call(SqlEngine engine, List<Object> args);
    }

    // ================================================================== state

    private final File dir;
    /** [persistence audit 2026-10-22] repairs done at load (DbGateHost logs them). */
    public final List<String> recoveryNotes = new ArrayList<String>();
    private final Map<String, Table> tables = new TreeMap<String, Table>();   // lower-case name -> table
    private final Map<String, Procedure> procedures = new HashMap<String, Procedure>();
    private long lastInsertId = 0;
    /** Hook run before a statement touches a table (lower-case name); used to refresh virtual tables. */
    private TableHook hook;
    /**
     * [audit-3 W1-A L1-18] tables whose memory is ahead of their file (a failed save of a seeding upsert, or a table file
     * missing after a failed replace); retried by {@link #retryDirty()} (start of every statement, and the gate's timer).
     */
    private final Set<String> dirtyTables = new java.util.LinkedHashSet<String>();
    /** [W1-A] failed table saves (each answered with error 1030 or queued for retry) / save retries that succeeded. */
    public volatile long saveFailures, saveRetriesOk;
    private String lastSaveError = "";
    private int depth;   // execute() nesting (procedures run statements); only the outermost turns exceptions into errors
    /**
     * [savesafety 2026-10-29, notes/parity_savesafety.md] {@code -Ddfhost.sql.transactions=true}: request-scoped transactions.
     * A CALL (every write of the procedure) and an explicit BEGIN / START TRANSACTION .. COMMIT inside one request are
     * all-or-nothing, in memory and on disk (several table files: written as {@code <table>.tsv.txn}, then the commit marker
     * {@code _txn.commit}, then moved into place; a crash before the marker keeps every old file, after it the next start rolls
     * forward). ROLLBACK restores the tables. Isolation needs no extra lock: every request runs under the engine's monitor, and a
     * transaction never outlives its request (a BEGIN without COMMIT is committed at the request's end, a failed request rolls
     * back). LOCK / UNLOCK TABLES stay no-ops for the same reason. Off (the default) = the old autocommit behaviour, statement by
     * statement. The start-up recovery of {@code _txn.commit} / {@code *.tsv.txn} runs either way.
     */
    volatile boolean transactions = Boolean.getBoolean("dfhost.sql.transactions");
    /** The open transaction of the request being executed, null = autocommit. */
    private Tx tx;
    /** [savesafety] committed transactions / rolled back transactions / commits that spanned several table files. */
    public volatile long txCommits, txRollbacks, txGroupCommits;
    static final String TXN_MARK = "_txn.commit";
    /** Tests: 1 = die after the .txn files are written (before the commit marker), 2 = die after the marker and one move. */
    int crashTxAt;

    /** Thrown by the crash simulation of the tests (an Error, so no catch of the engine turns it into a result). */
    static final class SimulatedCrash extends Error {
        private static final long serialVersionUID = 1L;

        SimulatedCrash(String m) {
            super(m);
        }
    }

    public synchronized boolean transactionsEnabled() {
        return transactions;
    }
    private volatile Log log;

    /** Where the engine reports failed saves loudly (DbGateHost sets its log; default stderr). */
    public interface Log {
        void log(String line);
    }

    /**
     * The gate's log. [savesafety] DbGateHost counts EVERY line given here as "sql save failed", so only real failures go
     * through it; the mode line goes to stderr (dbgate_console.log.err) and rollbacks are reported in the request's summary.
     */
    public void setLog(Log l) {
        log = l;
    }

    /** [savesafety] one-line mode description (for the gate's start-up log). */
    public String transactionMode() {
        return "dbgate sql: transactions " + (transactions ? "ON (-Ddfhost.sql.transactions=true: CALL and BEGIN..COMMIT are all-or-nothing)"
                : "off (autocommit per statement; -Ddfhost.sql.transactions=true turns them on)");
    }

    private void say(String s) {
        Log l = log;
        if (l != null) {
            l.log(s);
        } else {
            System.err.println(s);
        }
    }

    public interface TableHook {
        void beforeUse(SqlEngine engine, String lowerName);
    }

    public SqlEngine(File dir) throws IOException {
        this.dir = dir;
        if (dir != null) {
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("cannot create " + dir);
            }
            loadAll();
            System.err.println(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " "
                    + transactionMode() + " [" + dir + "]");
        }
    }

    public synchronized void setHook(TableHook h) {
        hook = h;
    }

    public synchronized void register(String procName, Procedure p) {
        procedures.put(procName.toLowerCase(Locale.ROOT), p);
    }

    public synchronized boolean hasProcedure(String procName) {
        return procedures.containsKey(procName.toLowerCase(Locale.ROOT));
    }

    public synchronized List<String> tableNames() {
        List<String> l = new ArrayList<String>();
        for (Table t : tables.values()) {
            l.add(t.name + "(" + t.rows.size() + ")");
        }
        return l;
    }

    public synchronized int rowCount(String table) {
        Table t = tables.get(table.toLowerCase(Locale.ROOT));
        return t == null ? -1 : t.rows.size();
    }

    // ================================================================== schema

    /**
     * Declares a table: {@code "login_characters AccountID:INT CharacterID:INT FirstName:VARCHAR key=GameID,WorldID,CharacterID auto=NoteID"}.
     * Declared types win over stored/inferred ones; the table is created (empty) if missing.
     */
    public synchronized void declare(String line) {
        String[] p = line.trim().split("\\s+");
        if (p.length == 0 || p[0].length() == 0) {
            return;
        }
        Table t = table(p[0], true);
        List<String> order = new ArrayList<String>();
        for (int i = 1; i < p.length; i++) {
            String s = p[i];
            if (!s.startsWith("key=") && !s.startsWith("auto=") && !s.equals("virtual")) {
                int c = s.indexOf(':');
                order.add(c < 0 ? s : s.substring(0, c));
            }
            if (s.startsWith("key=")) {
                t.key = s.substring(4).split(",");
            } else if (s.startsWith("auto=")) {
                t.autoCol = s.substring(5);
                t.ensureColumn(t.autoCol, Type.INT);
            } else if (s.equals("virtual")) {
                t.virtualOnly = true;
            } else {
                int c = s.indexOf(':');
                String name = c < 0 ? s : s.substring(0, c);
                Type ty = c < 0 ? null : Type.parse(s.substring(c + 1));
                int idx = t.ensureColumn(name, ty);
                if (ty != null && t.cols.get(idx).type != ty) {
                    t.cols.get(idx).type = ty;
                    for (Object[] r : t.rows) {
                        r[idx] = coerce(r[idx], ty);
                    }
                }
            }
        }
        if (t.autoCol != null) {
            int ac = t.col(t.autoCol);
            for (Object[] r : t.rows) {
                if (r[ac] instanceof Long && (Long) r[ac] >= t.nextAuto) {
                    t.nextAuto = (Long) r[ac] + 1;
                }
            }
        }
        // [audit-3 W1-A] an EMPTY table takes the declared column order (an INSERT without a column list fills the columns in
        // table order; a schema line that gained columns must not leave the new ones behind the old last column). Tables with
        // rows keep their stored order (their file is the truth).
        if (t.rows.isEmpty()) {
            List<Column> sorted = new ArrayList<Column>();
            for (String n : order) {
                int c = t.col(n);
                if (c >= 0 && !sorted.contains(t.cols.get(c))) {
                    sorted.add(t.cols.get(c));
                }
            }
            for (Column c : t.cols) {
                if (!sorted.contains(c)) {
                    sorted.add(c);
                }
            }
            t.cols.clear();
            t.cols.addAll(sorted);
        }
    }

    public synchronized void loadSchemaFile(File f) throws IOException {
        if (!f.isFile()) {
            return;
        }
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0 || line.startsWith("#")) {
                    continue;
                }
                declare(line);
            }
        } finally {
            r.close();
        }
    }

    /** Inserts a row unless a row with the same values in {@code matchCols} exists (used for seeding). */
    public synchronized boolean upsertRow(String table, String[] cols, Object[] vals, String[] matchCols, boolean persist) {
        boolean existed = tables.containsKey(table.toLowerCase(Locale.ROOT));
        Table t = table(table, true);
        // [savesafety] inside a transaction (a procedure seeding a row) the change joins it: undone by a rollback, stored by the commit
        Snap snap = tx != null && persist ? new Snap(t, !existed) : null;
        int[] idx = new int[cols.length];
        for (int i = 0; i < cols.length; i++) {
            idx[i] = t.ensureColumn(cols[i], vals[i] instanceof String ? Type.STRING : null);
        }
        for (int ri = 0; ri < t.rows.size(); ri++) {
            Object[] r = t.rows.get(ri);
            boolean same = true;
            for (String m : matchCols) {
                int c = t.col(m);
                int vi = indexOfIgnoreCase(cols, m);
                if (c < 0 || vi < 0 || compare(r[c], vals[vi]) != 0) {
                    same = false;
                    break;
                }
            }
            if (same) {
                boolean changed = false;
                Object[] nr = r.clone();   // [savesafety] copy-on-write: snapshots share the row arrays, never change one in place
                for (int i = 0; i < cols.length; i++) {
                    Object v = coerce(vals[i], t.cols.get(idx[i]).type);
                    if (compare(nr[idx[i]], v) != 0 || (nr[idx[i]] == null) != (v == null)) {
                        nr[idx[i]] = v;
                        changed = true;
                    }
                }
                if (changed) {
                    t.rows.set(ri, nr);
                }
                if (changed && snap != null) {
                    tx.touch(t, snap);
                } else if (changed && persist && !save(t)) {
                    dirtyTables.add(t.name.toLowerCase(Locale.ROOT));   // [W1-A] seeding row stays in memory, saved by the retry
                }
                return false;
            }
        }
        Object[] row = new Object[t.cols.size()];
        for (int i = 0; i < cols.length; i++) {
            row[idx[i]] = coerce(vals[i], t.cols.get(idx[i]).type);
        }
        t.rows.add(row);
        if (snap != null) {
            tx.touch(t, snap);
        } else if (persist && !save(t)) {
            dirtyTables.add(t.name.toLowerCase(Locale.ROOT));
        }
        return true;
    }

    private static int indexOfIgnoreCase(String[] a, String s) {
        for (int i = 0; i < a.length; i++) {
            if (a[i].equalsIgnoreCase(s)) {
                return i;
            }
        }
        return -1;
    }

    private Table table(String name, boolean create) {
        String k = name.toLowerCase(Locale.ROOT);
        Table t = tables.get(k);
        if (t == null && create) {
            t = new Table(name);
            tables.put(k, t);
        }
        return t;
    }

    // ================================================================== execution

    /** Executes one SQL text (several statements separated by ';' run in order; the last result is returned). */
    public synchronized Result execute(String sql) {
        List<Tok> toks = lex(sql);
        List<List<Tok>> stmts = new ArrayList<List<Tok>>();
        List<Tok> cur = new ArrayList<Tok>();
        for (Tok t : toks) {
            if (t.k == T_OP && t.s.equals(";")) {
                if (!cur.isEmpty()) {
                    stmts.add(cur);
                }
                cur = new ArrayList<Tok>();
            } else if (t.k != T_EOF) {
                cur.add(t);
            }
        }
        if (!cur.isEmpty()) {
            stmts.add(cur);
        }
        Result last = new Result();
        last.summary = "empty statement";
        if (depth == 0 && !dirtyTables.isEmpty()) {
            retryDirty();
        }
        long rolledBefore = txRollbacks;
        depth++;
        try {
            for (int si = 0; si < stmts.size(); si++) {
                List<Tok> s = stmts.get(si);
                boolean write = isWrite(s);
                s.add(new Tok(T_EOF, "", false));
                if (depth > 1) {
                    last = executeOne(new P(s));   // inside a procedure: exceptions abort the procedure (the CALL answers them)
                } else if (!write && stmts.size() == 1) {
                    last = executeOne(new P(s));   // a lone read: the gate answers Unsupported with an empty result, as before
                } else {
                    // [audit-3 W1-A L1-19 / L1-20] a write that cannot run is an ERROR, not an empty success
                    try {
                        last = executeOne(new P(s));
                    } catch (Unsupported u) {
                        String m = String.valueOf(u.getMessage());
                        last = error(m.startsWith("procedure ") ? 1305 : m.indexOf("unknown table") >= 0 ? 1146 : 1064,
                                "UNSUPPORTED (" + m + ")");
                    } catch (RuntimeException e) {
                        last = error(1105, "ENGINE ERROR " + e);
                    }
                }
                if (last.errorCode != 0 && stmts.size() > 1) {
                    // [W1-A L1-20] stop at the first failing statement (MySQL multi-statement semantics: the earlier ones stay
                    // applied, the error is returned) instead of running on and answering the last statement's 0
                    last.summary = "statement " + (si + 1) + " of " + stmts.size() + ": " + last.summary;
                    if (last.failure == null) {
                        last.failure = last.summary;
                    }
                    break;
                }
            }
            if (depth == 1 && tx != null) {
                // [savesafety] a transaction never outlives its request: a failed request rolls back, a BEGIN without COMMIT is
                // committed here (what autocommit did before; the game never sends either). Reported in the request's summary
                // (the gate logs it), not through the Log (the gate counts every Log line as a failed save).
                if (last.errorCode != 0) {
                    rollbackTx();
                } else if (commitTx(last)) {
                    last.summary = last.summary + "; BEGIN without COMMIT: committed at the end of the request (transactions are request-scoped)";
                }
            }
            if (depth == 1 && txRollbacks != rolledBefore && last.summary.indexOf("rolled back") < 0) {
                last.summary = last.summary + "; transaction rolled back";
            }
        } finally {
            depth--;
            if (depth == 0 && tx != null) {
                rollbackTx();   // an exception left the outermost request: undo its open transaction
            }
        }
        return last;
    }

    private static boolean isWrite(List<Tok> s) {
        if (s.isEmpty() || s.get(0).k != T_ID) {
            return false;
        }
        String k = s.get(0).s.toUpperCase(Locale.ROOT);
        return k.equals("INSERT") || k.equals("REPLACE") || k.equals("UPDATE") || k.equals("DELETE") || k.equals("CALL");
    }

    private static Result error(int code, String why) {
        Result r = new Result();
        r.errorCode = code;
        r.failure = why;
        r.summary = why;
        return r;
    }

    /** [W1-A L1-18] saves the tables whose memory is ahead of their file; returns how many are still dirty. */
    public synchronized int retryDirty() {
        if (dirtyTables.isEmpty()) {
            return 0;
        }
        for (java.util.Iterator<String> it = dirtyTables.iterator(); it.hasNext();) {
            Table t = tables.get(it.next());
            if (t == null || save(t)) {
                it.remove();
                if (t != null) {
                    saveRetriesOk++;
                    say("dbgate sql: retried save of " + t.name + " OK");
                }
            }
        }
        return dirtyTables.size();
    }

    public synchronized int dirtyCount() {
        return dirtyTables.size();
    }

    /** [W1-A] undo of one changing statement (rows are never changed in place, so a shallow copy of the lists is enough). */
    private final class Snap {
        final Table t;
        final boolean created;
        final List<Column> cols;
        final List<Object[]> rows;
        final long nextAuto, lastId;

        Snap(Table t, boolean created) {
            this.t = t;
            this.created = created;
            cols = new ArrayList<Column>(t.cols);
            rows = new ArrayList<Object[]>(t.rows);
            nextAuto = t.nextAuto;
            lastId = lastInsertId;
        }

        void restore() {
            t.cols.clear();
            t.cols.addAll(cols);
            t.rows.clear();
            t.rows.addAll(rows);
            t.nextAuto = nextAuto;
            lastInsertId = lastId;
            if (created) {
                tables.remove(t.name.toLowerCase(Locale.ROOT));
            }
        }
    }

    /**
     * [savesafety] An open transaction: the state of every table it changed, as it was before its first change (the first
     * statement's own Snap - taken before that statement touched the table). Rows are never changed in place by a statement,
     * so restoring the row lists undoes everything.
     */
    private final class Tx {
        final boolean implicit;   // opened by a CALL (BEGIN / COMMIT inside the procedure join it)
        final Map<String, Snap> snaps = new LinkedHashMap<String, Snap>();

        Tx(boolean implicit) {
            this.implicit = implicit;
        }

        void touch(Table t, Snap s) {
            String k = t.name.toLowerCase(Locale.ROOT);
            if (!snaps.containsKey(k)) {
                snaps.put(k, s);
            }
        }

        void restore() {
            List<Snap> l = new ArrayList<Snap>(snaps.values());
            for (int i = l.size() - 1; i >= 0; i--) {
                l.get(i).restore();   // newest first: lastInsertId ends as it was before the transaction
            }
        }
    }

    /** Undoes the open transaction in memory (nothing of it is on disk); returns how many tables it had changed. */
    private int rollbackTx() {
        Tx x = tx;
        tx = null;
        if (x == null) {
            return 0;
        }
        x.restore();
        txRollbacks++;
        return x.snaps.size();
    }

    /**
     * Stores the open transaction: one changed table = the ordinary save (already atomic), several = {@link #groupSave}. On a
     * failure before the commit point the transaction is rolled back and r becomes error 1030; nothing of it is on disk.
     */
    private boolean commitTx(Result r) {
        Tx x = tx;
        tx = null;
        if (x == null) {
            return true;
        }
        List<Table> out = new ArrayList<Table>();
        for (Map.Entry<String, Snap> en : x.snaps.entrySet()) {
            Table t = tables.get(en.getKey());
            if (t != null && t == en.getValue().t && !t.virtualOnly) {
                out.add(t);
            }
        }
        if (dir == null || out.isEmpty() || (out.size() == 1 ? save(out.get(0)) : groupSave(out))) {
            txCommits++;
            return true;
        }
        x.restore();
        txRollbacks++;
        for (Table t : out) {
            Snap s = x.snaps.get(t.name.toLowerCase(Locale.ROOT));
            if (s != null && !s.created && !fileOf(t).isFile()) {
                dirtyTables.add(t.name.toLowerCase(Locale.ROOT));   // as commit(): file gone after a failed replace
            }
        }
        r.errorCode = 1030;
        r.rowsAffected = 0;
        r.rows.clear();
        r.failure = "transaction: save of " + out.size() + " table(s) failed (" + lastSaveError + "); rolled back";
        r.summary = r.failure;
        return false;
    }

    /**
     * [savesafety] Crash-atomic save of several tables: (1) every table to {@code <table>.tsv.txn} (fsync), (2) the commit marker
     * {@code _txn.commit} listing them (tmp, fsync, atomic move) = the commit point, (3) each .txn moved over its table file,
     * (4) the marker removed. A crash before (2) leaves every old table file (the .txn files are dropped at the next start), a
     * crash after it is rolled forward at the next start ({@link #recoverTransactions}). Returns false only before the commit
     * point (nothing changed on disk); a move that fails after it leaves that table dirty (rewritten from memory by retryDirty).
     */
    private boolean groupSave(List<Table> ts) {
        List<File> txn = new ArrayList<File>();
        File mark = new File(dir, TXN_MARK), markTmp = new File(dir, TXN_MARK + ".tmp");
        try {
            for (Table t : ts) {
                File f = new File(dir, fileOf(t).getName() + ".txn");
                txn.add(f);
                writeTable(t, f);
            }
            if (crashTxAt == 1) {
                throw new SimulatedCrash("crash after the .txn files, before the commit marker");
            }
            FileOutputStream fos = new FileOutputStream(markTmp);
            Writer w = new OutputStreamWriter(fos, "UTF-8");
            try {
                for (Table t : ts) {
                    w.write(fileOf(t).getName() + "\n");
                }
                w.flush();
                AtomicFiles.sync(fos);
            } finally {
                w.close();
            }
            AtomicFiles.replace(markTmp, mark);   // the commit point
        } catch (IOException e) {
            saveFailures++;
            lastSaveError = String.valueOf(e);
            for (File f : txn) {
                f.delete();
            }
            markTmp.delete();
            say("dbgate sql: SAVE FAILED for a transaction over " + ts.size() + " tables: " + e + " (failure #" + saveFailures
                    + "); nothing stored");
            return false;
        }
        for (int i = 0; i < ts.size(); i++) {
            if (crashTxAt == 2 && i == 1) {
                throw new SimulatedCrash("crash after the commit marker and the first move");
            }
            Table t = ts.get(i);
            try {
                moveWithRetry(txn.get(i), fileOf(t));
            } catch (IOException e) {
                saveFailures++;
                lastSaveError = String.valueOf(e);
                dirtyTables.add(t.name.toLowerCase(Locale.ROOT));   // memory holds the committed state; retryDirty writes it
                txn.get(i).delete();   // never roll an older copy forward over a later save
                say("dbgate sql: SAVE FAILED moving " + txn.get(i).getName() + " after the commit point: " + e
                        + " - table queued for retry (failure #" + saveFailures + ")");
            }
        }
        if (!mark.delete() && mark.exists()) {
            say("dbgate sql: could not remove " + mark + " (the next start rolls forward nothing: every .txn is gone)");
        }
        AtomicFiles.syncDir(dir);
        txGroupCommits++;
        return true;
    }

    /**
     * [savesafety] Start-up repair of a crash during {@link #groupSave}: with the marker, every listed {@code .txn} still there is
     * moved into place (roll forward); without it, leftover {@code .txn} files are dropped (the old tables are intact).
     */
    private void recoverTransactions() {
        File mark = new File(dir, TXN_MARK);
        new File(dir, TXN_MARK + ".tmp").delete();
        if (mark.isFile()) {
            int n = 0;
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(mark), "UTF-8"));
                try {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = line.trim();
                        if (line.endsWith(".tsv") && line.indexOf('/') < 0 && line.indexOf('\\') < 0) {
                            File txn = new File(dir, line + ".txn");
                            if (txn.isFile()) {
                                AtomicFiles.replace(txn, new File(dir, line));
                                n++;
                            }
                        }
                    }
                } finally {
                    r.close();
                }
                note("rolled forward a committed transaction interrupted by a crash: " + n + " table file(s) moved into place");
                mark.delete();
            } catch (IOException e) {
                note("could not roll forward " + mark + ": " + e + " (left in place)");
            }
        }
        File[] files = dir.listFiles();
        if (files != null && !mark.exists()) {
            for (File f : files) {
                if (f.getName().endsWith(".tsv.txn") && f.delete()) {
                    note("dropped " + f.getName() + " of a transaction that never reached its commit point (the table is unchanged)");
                }
            }
        }
    }

    private void note(String s) {
        System.err.println("dbgate sql: " + s);
        recoveryNotes.add(s);
    }

    /** Saves a changed table; on failure undoes the statement and turns r into error 1030 (ER_GET_ERRNO). */
    private boolean commit(Table t, Snap snap, Result r) {
        if (tx != null) {
            tx.touch(t, snap);   // [savesafety] stored by commitTx at the end of the transaction
            return true;
        }
        if (save(t)) {
            return true;
        }
        snap.restore();
        if (!snap.created && !fileOf(t).isFile()) {
            dirtyTables.add(t.name.toLowerCase(Locale.ROOT));   // file gone after a failed replace: rewrite memory's state later
        }
        r.errorCode = 1030;
        r.rowsAffected = 0;
        r.failure = "save of table " + t.name + " failed (" + lastSaveError + "); statement undone";
        r.summary = r.failure;
        return false;
    }

    private Result executeOne(P p) {
        if (p.kw("SELECT")) {
            p.next();
            return selectStatement(p);
        }
        if (p.kw("INSERT") || p.kw("REPLACE")) {
            return insert(p);
        }
        if (p.kw("UPDATE")) {
            p.next();
            return update(p);
        }
        if (p.kw("DELETE")) {
            p.next();
            return delete(p);
        }
        if (p.kw("CALL")) {
            p.next();
            return call(p);
        }
        if (transactions && (p.kw("START") || p.kw("BEGIN") || p.kw("COMMIT") || p.kw("ROLLBACK"))) {
            return txStatement(p);
        }
        if (p.kw("SET") || p.kw("START") || p.kw("BEGIN") || p.kw("COMMIT") || p.kw("ROLLBACK") || p.kw("LOCK") || p.kw("UNLOCK")
                || p.kw("USE") || p.kw("FLUSH")) {
            Result r = new Result();
            r.summary = "no-op " + p.peek().s.toUpperCase(Locale.ROOT);
            return r;
        }
        throw new Unsupported("statement " + p.peek().s);
    }

    /** [savesafety] START TRANSACTION / BEGIN [WORK] / COMMIT [WORK] / ROLLBACK [WORK] with transactions on. */
    private Result txStatement(P p) {
        String k = p.next().s.toUpperCase(Locale.ROOT);
        if (k.equals("START")) {
            p.expectKw("TRANSACTION");
        } else if (k.equals("ROLLBACK") && p.kw("TO")) {
            throw new Unsupported("ROLLBACK TO SAVEPOINT");
        }
        while (p.peek().k != T_EOF) {
            p.next();   // WORK, AND [NO] CHAIN, [NO] RELEASE, WITH CONSISTENT SNAPSHOT, READ ONLY / WRITE: no effect here
        }
        Result r = new Result();
        if (k.equals("START") || k.equals("BEGIN")) {
            if (tx != null && tx.implicit) {
                r.summary = "begin: joined the CALL's transaction";
                return r;
            }
            if (tx != null && !commitTx(r)) {
                return r;   // MySQL: BEGIN commits the open transaction first
            }
            tx = new Tx(false);
            r.summary = "begin transaction";
        } else if (k.equals("COMMIT")) {
            if (tx == null) {
                r.summary = "commit: no transaction";
            } else if (tx.implicit) {
                r.summary = "commit: deferred to the end of the CALL";
            } else {
                int n = tx.snaps.size();
                if (commitTx(r)) {
                    r.summary = "commit " + n + " table(s)";
                }
            }
        } else {
            r.summary = "rollback " + rollbackTx() + " table(s)";
        }
        return r;
    }

    // ------------------------------------------------------------------ SELECT

    private static final class SelItem {
        Expr expr;          // null for * / t.*
        String star;        // "" for *, alias for t.*
        String label;
    }

    private static final class FromItem {
        Table table;
        String alias;
        int join;           // 0 = comma/cross, 1 = inner, 2 = left
        Expr on;
    }

    private static final class OrderItem {
        Expr expr;
        boolean desc;
    }

    /** A top-level SELECT, possibly a UNION [ALL] of several. */
    private Result selectStatement(P p) {
        Result first = select(p, null);
        boolean union = false;
        while (p.acceptKw("UNION")) {
            union = true;
            boolean all = p.acceptKw("ALL");
            p.acceptKw("DISTINCT");
            p.expectKw("SELECT");
            Result next = select(p, null);
            if (next.names.length != first.names.length) {
                throw new Unsupported("UNION column count mismatch");
            }
            for (Object[] r : next.rows) {
                Object[] row = new Object[first.names.length];
                for (int c = 0; c < row.length; c++) {
                    row[c] = coerce(r[c], first.types[c]);
                }
                first.rows.add(row);
            }
            if (!all) {
                Set<String> seen = new HashSet<String>();
                for (int i = 0; i < first.rows.size(); i++) {
                    StringBuilder k = new StringBuilder();
                    for (Object v : first.rows.get(i)) {
                        k.append(v == null ? "\u0000N" : groupKey(v)).append('\u0001');
                    }
                    if (!seen.add(k.toString())) {
                        first.rows.remove(i--);
                    }
                }
            }
        }
        p.expectEnd();
        if (union) {
            first.summary = "select union " + first.rows.size() + " row(s) x " + first.names.length + " col(s)";
        }
        return first;
    }

    /** One SELECT ... [LIMIT]; stops at EOF, ')' or UNION. outer = enclosing row context for sub-queries. */
    private Result select(P p, Ctx outer) {
        boolean distinct = false;
        if (p.acceptKw("DISTINCT") || p.acceptKw("DISTINCTROW")) {
            distinct = true;
        } else {
            p.acceptKw("ALL");
        }
        while (p.acceptKw("SQL_CALC_FOUND_ROWS") || p.acceptKw("SQL_NO_CACHE") || p.acceptKw("SQL_CACHE") || p.acceptKw("HIGH_PRIORITY")
                || p.acceptKw("STRAIGHT_JOIN")) {
            // ignored modifiers
        }
        List<SelItem> items = new ArrayList<SelItem>();
        do {
            SelItem it = new SelItem();
            if (p.peekOp("*")) {
                p.next();
                it.star = "";
            } else if (p.peek().k == T_ID && p.peekAt(1).k == T_OP && p.peekAt(1).s.equals(".") && p.peekAt(2).k == T_OP
                    && p.peekAt(2).s.equals("*")) {
                it.star = p.next().s;
                p.next();
                p.next();
            } else {
                int start = p.i;
                it.expr = expr(p);
                if (p.acceptKw("AS")) {
                    it.label = p.identOrString();
                } else if ((p.peek().k == T_ID && !isReserved(p.peek())) || p.peek().k == T_STR) {
                    it.label = p.identOrString();
                } else if (it.expr instanceof Col) {
                    // [savesafety 2026-10-29] MySQL names an unaliased column reference by the column alone ("t.TileID" ->
                    // "TileID"). The qualified label made a derived table's column "t.TileID", so an outer "Alias.TileID" read
                    // NULL and the journal's crafting / enchanting / destruction history joins (dnp, lhg, acl) returned 0 rows.
                    it.label = ((Col) it.expr).name;
                } else {
                    it.label = p.text(start, p.i);
                }
            }
            items.add(it);
        } while (p.acceptOp(","));

        List<FromItem> from = new ArrayList<FromItem>();
        if (p.acceptKw("FROM")) {
            from.add(fromItem(p, 0));
            while (true) {
                if (p.acceptOp(",")) {
                    from.add(fromItem(p, 0));
                    continue;
                }
                int join = -1;
                if (p.kw("JOIN") || p.kw("INNER") || p.kw("CROSS")) {
                    p.acceptKw("INNER");
                    p.acceptKw("CROSS");
                    join = 1;
                } else if (p.kw("LEFT")) {
                    p.next();
                    p.acceptKw("OUTER");
                    join = 2;
                } else if (p.kw("RIGHT") || p.kw("NATURAL") || p.kw("FULL")) {
                    throw new Unsupported(p.peek().s + " JOIN");
                }
                if (join < 0) {
                    break;
                }
                p.expectKw("JOIN");
                FromItem fi = fromItem(p, join);
                if (p.acceptKw("ON")) {
                    fi.on = expr(p);
                } else if (p.kw("USING")) {
                    throw new Unsupported("JOIN USING");
                }
                from.add(fi);
            }
        }
        Expr where = p.acceptKw("WHERE") ? expr(p) : null;
        List<Expr> groupBy = new ArrayList<Expr>();
        if (p.acceptKw("GROUP")) {
            p.expectKw("BY");
            do {
                groupBy.add(expr(p));
                p.acceptKw("ASC");
                p.acceptKw("DESC");
            } while (p.acceptOp(","));
        }
        Expr having = p.acceptKw("HAVING") ? expr(p) : null;
        List<OrderItem> order = orderBy(p);
        long[] limit = limit(p);
        if (p.kw("FOR") || p.kw("LOCK")) {
            while (p.peek().k != T_EOF && !p.kw("UNION")) {
                p.next();   // FOR UPDATE / LOCK IN SHARE MODE
            }
        }
        if (p.peek().k != T_EOF && !p.kw("UNION")) {
            throw new Unsupported("unexpected '" + p.peek().s + "'");
        }

        // ---- sources and joined rows
        Src[] srcs = new Src[from.size()];
        for (int i = 0; i < srcs.length; i++) {
            srcs[i] = new Src(from.get(i).alias, from.get(i).table);
        }
        Ctx ctx = new Ctx(this, srcs);
        ctx.outer = outer;
        List<Object[][]> joined = new ArrayList<Object[][]>();
        joined.add(new Object[srcs.length][]);
        for (int s = 0; s < srcs.length; s++) {
            FromItem fi = from.get(s);
            List<Object[][]> next = new ArrayList<Object[][]>();
            for (Object[][] partial : joined) {
                boolean matched = false;
                for (Object[] r : fi.table.rows) {
                    Object[][] cand = partial.clone();
                    cand[s] = r;
                    if (fi.on != null) {
                        ctx.cur = cand;
                        if (!truth(fi.on.eval(ctx))) {
                            continue;
                        }
                    }
                    matched = true;
                    next.add(cand);
                }
                if (!matched && fi.join == 2) {
                    Object[][] cand = partial.clone();
                    cand[s] = null;   // NULL row of the left-joined table
                    next.add(cand);
                }
            }
            joined = next;
        }
        if (where != null) {
            List<Object[][]> kept = new ArrayList<Object[][]>();
            for (Object[][] r : joined) {
                ctx.cur = r;
                if (truth(where.eval(ctx))) {
                    kept.add(r);
                }
            }
            joined = kept;
        }

        // ---- expand * and determine result columns
        List<Expr> outExpr = new ArrayList<Expr>();
        List<String> outName = new ArrayList<String>();
        for (SelItem it : items) {
            if (it.star != null) {
                for (int s = 0; s < srcs.length; s++) {
                    if (it.star.length() > 0 && !srcs[s].matches(it.star)) {
                        continue;
                    }
                    for (Column c : srcs[s].table.cols) {
                        outExpr.add(new Col(srcs[s].alias, c.name));
                        outName.add(c.name);
                    }
                }
            } else {
                outExpr.add(it.expr);
                outName.add(it.label);
            }
        }
        boolean aggregate = !groupBy.isEmpty() || having != null && having.hasAgg();
        for (Expr e : outExpr) {
            aggregate |= e.hasAgg();
        }
        for (OrderItem o : order) {
            aggregate |= o.expr.hasAgg() && !groupBy.isEmpty();
        }

        // ---- groups
        List<List<Object[][]>> groups = new ArrayList<List<Object[][]>>();
        if (aggregate) {
            if (groupBy.isEmpty()) {
                groups.add(joined);   // one group, even when there are no rows
            } else {
                Map<String, List<Object[][]>> byKey = new LinkedHashMap<String, List<Object[][]>>();
                for (Object[][] r : joined) {
                    ctx.cur = r;
                    StringBuilder k = new StringBuilder();
                    for (Expr g : groupBy) {
                        Object v = g.eval(ctx);
                        k.append(v == null ? "\u0000N" : groupKey(v)).append('\u0001');
                    }
                    List<Object[][]> l = byKey.get(k.toString());
                    if (l == null) {
                        l = new ArrayList<Object[][]>();
                        byKey.put(k.toString(), l);
                    }
                    l.add(r);
                }
                groups.addAll(byKey.values());
            }
        } else {
            for (Object[][] r : joined) {
                groups.add(Collections.singletonList(r));
            }
        }

        // ---- project
        final List<Object[]> out = new ArrayList<Object[]>();
        final List<Object[]> sortKeys = new ArrayList<Object[]>();
        Object[][] nullRow = new Object[srcs.length][];
        for (List<Object[][]> g : groups) {
            ctx.group = aggregate ? g : null;
            ctx.cur = g.isEmpty() ? nullRow : g.get(0);
            if (having != null && !truth(having.eval(ctx))) {
                continue;
            }
            Object[] row = new Object[outExpr.size()];
            for (int c = 0; c < row.length; c++) {
                row[c] = outExpr.get(c).eval(ctx);
            }
            Object[] sk = new Object[order.size()];
            for (int o = 0; o < sk.length; o++) {
                Expr oe = order.get(o).expr;
                int pos = -1;
                if (oe instanceof Lit && ((Lit) oe).v instanceof Long) {
                    pos = (int) (((Long) ((Lit) oe).v) - 1);
                } else if (oe instanceof Col && ((Col) oe).table == null) {
                    for (int c = 0; c < outName.size(); c++) {
                        if (outName.get(c).equalsIgnoreCase(((Col) oe).name) && !(outExpr.get(c) instanceof Col)) {
                            pos = c;
                            break;
                        }
                    }
                }
                sk[o] = pos >= 0 && pos < row.length ? row[pos] : oe.eval(ctx);
            }
            out.add(row);
            sortKeys.add(sk);
        }
        ctx.group = null;
        if (distinct) {
            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < out.size(); i++) {
                StringBuilder k = new StringBuilder();
                for (Object v : out.get(i)) {
                    k.append(v == null ? "\u0000N" : groupKey(v)).append('\u0001');
                }
                if (!seen.add(k.toString())) {
                    out.remove(i);
                    sortKeys.remove(i);
                    i--;
                }
            }
        }
        if (!order.isEmpty()) {
            Integer[] perm = new Integer[out.size()];
            for (int i = 0; i < perm.length; i++) {
                perm[i] = i;
            }
            final List<OrderItem> ord = order;
            Arrays.sort(perm, new Comparator<Integer>() {
                public int compare(Integer a, Integer b) {
                    Object[] ka = sortKeys.get(a), kb = sortKeys.get(b);
                    for (int o = 0; o < ka.length; o++) {
                        int c = compareNullsFirst(ka[o], kb[o]);
                        if (c != 0) {
                            return ord.get(o).desc ? -c : c;
                        }
                    }
                    return a - b;
                }
            });
            List<Object[]> sorted = new ArrayList<Object[]>();
            for (Integer i : perm) {
                sorted.add(out.get(i));
            }
            out.clear();
            out.addAll(sorted);
        }
        Result res = new Result();
        int from0 = (int) Math.min(out.size(), limit[1]);
        int to = (int) Math.min(out.size(), limit[0] < 0 ? Long.MAX_VALUE : from0 + limit[0]);
        res.rows = new ArrayList<Object[]>(out.subList(from0, to));
        res.names = outName.toArray(new String[outName.size()]);
        res.types = new Type[res.names.length];
        for (int c = 0; c < res.types.length; c++) {
            Type t = outExpr.get(c).type(ctx);
            if (t == null) {
                for (Object[] r : res.rows) {
                    if (r[c] != null) {
                        t = typeOfValue(r[c]);
                        break;
                    }
                }
            }
            if (t == null) {
                t = heuristicType(res.names[c]);
            }
            res.types[c] = t;
            for (Object[] r : res.rows) {
                r[c] = coerce(r[c], t);
            }
        }
        res.summary = "select " + res.rows.size() + " row(s) x " + res.names.length + " col(s)";
        return res;
    }

    private FromItem fromItem(P p, int join) {
        if (p.peekOp("(")) {
            p.next();
            if (!p.kw("SELECT")) {
                throw new Unsupported("parenthesised table reference");
            }
            // derived table: run the inner SELECT now and wrap its rows as a temporary table
            Result inner = select(new P(subQueryTokens(p)), null);
            p.acceptKw("AS");
            String alias = p.ident();
            Table t = new Table(alias);
            t.virtualOnly = true;
            for (int c = 0; c < inner.names.length; c++) {
                t.cols.add(new Column(inner.names[c], inner.types[c]));
            }
            t.rows.addAll(inner.rows);
            FromItem fi = new FromItem();
            fi.table = t;
            fi.alias = alias;
            fi.join = join;
            return fi;
        }
        FromItem fi = new FromItem();
        String name = p.ident();
        if (p.acceptOp(".")) {
            name = p.ident();   // db.table: ignore the database name
        }
        if (hook != null) {
            hook.beforeUse(this, name.toLowerCase(Locale.ROOT));
        }
        Table t = table(name, false);
        fi.table = t != null ? t : new Table(name);   // unknown table: empty, no columns
        fi.alias = name;
        if (p.acceptKw("AS")) {
            fi.alias = p.ident();
        } else if (p.peek().k == T_ID && !isReserved(p.peek())) {
            fi.alias = p.ident();
        }
        fi.join = join;
        return fi;
    }

    private List<OrderItem> orderBy(P p) {
        List<OrderItem> order = new ArrayList<OrderItem>();
        if (p.acceptKw("ORDER")) {
            p.expectKw("BY");
            do {
                OrderItem o = new OrderItem();
                o.expr = expr(p);
                if (p.acceptKw("DESC")) {
                    o.desc = true;
                } else {
                    p.acceptKw("ASC");
                }
                order.add(o);
            } while (p.acceptOp(","));
        }
        return order;
    }

    /** {count (-1 = all), offset}. */
    private long[] limit(P p) {
        long[] l = {-1, 0};
        if (p.acceptKw("LIMIT")) {
            long a = p.number();
            if (p.acceptOp(",")) {
                l[1] = a;
                l[0] = p.number();
            } else {
                l[0] = a;
                if (p.acceptKw("OFFSET")) {
                    l[1] = p.number();
                }
            }
        }
        return l;
    }

    // ------------------------------------------------------------------ INSERT / REPLACE

    private Result insert(P p) {
        boolean replace = p.next().s.equalsIgnoreCase("REPLACE");
        boolean ignore = false;
        while (p.acceptKw("LOW_PRIORITY") || p.acceptKw("DELAYED") || p.acceptKw("HIGH_PRIORITY")) {
            // ignored
        }
        if (p.acceptKw("IGNORE")) {
            ignore = true;
        }
        p.acceptKw("INTO");
        String name = p.ident();
        if (p.acceptOp(".")) {
            name = p.ident();
        }
        if (hook != null) {
            hook.beforeUse(this, name.toLowerCase(Locale.ROOT));
        }
        List<String> cols = null;
        List<List<Expr>> values = new ArrayList<List<Expr>>();
        if (p.peekOp("(") && !(p.peekAt(1).k == T_ID && p.peekAt(1).s.equalsIgnoreCase("SELECT"))) {
            p.next();
            cols = new ArrayList<String>();
            do {
                cols.add(p.ident());
            } while (p.acceptOp(","));
            p.expectOp(")");
        }
        if (p.acceptKw("VALUES") || p.acceptKw("VALUE")) {
            do {
                p.expectOp("(");
                List<Expr> row = new ArrayList<Expr>();
                if (!p.peekOp(")")) {
                    do {
                        row.add(expr(p));
                    } while (p.acceptOp(","));
                }
                p.expectOp(")");
                values.add(row);
            } while (p.acceptOp(","));
        } else if (p.acceptKw("SET")) {
            cols = new ArrayList<String>();
            List<Expr> row = new ArrayList<Expr>();
            do {
                cols.add(p.ident());
                p.expectOp("=");
                row.add(expr(p));
            } while (p.acceptOp(","));
            values.add(row);
        } else {
            throw new Unsupported("INSERT ... SELECT");
        }
        List<String> updCols = new ArrayList<String>();
        List<Expr> updExprs = new ArrayList<Expr>();
        if (p.acceptKw("ON")) {
            p.expectKw("DUPLICATE");
            p.expectKw("KEY");
            p.expectKw("UPDATE");
            do {
                String c = p.ident();
                if (p.acceptOp(".")) {
                    c = p.ident();
                }
                updCols.add(c);
                p.expectOp("=");
                updExprs.add(expr(p));
            } while (p.acceptOp(","));
        }
        p.expectEnd();

        Table t = table(name, false);
        Ctx ctx = new Ctx(this, new Src[0]);
        boolean created = false;
        if (t == null) {
            if (cols == null) {
                throw new Unsupported("INSERT without column list into unknown table " + name);
            }
            t = table(name, true);
            created = true;
        }
        Snap snap = new Snap(t, created);   // [audit-3 W1-A L1-20] a statement that fails part-way changes nothing
        try {
            return insertRows(t, snap, cols, values, updCols, updExprs, ctx, replace, ignore);
        } catch (RuntimeException e) {
            snap.restore();
            throw e;
        }
    }

    private Result insertRows(Table t, Snap snap, List<String> cols, List<List<Expr>> values, List<String> updCols, List<Expr> updExprs,
            Ctx ctx, boolean replace, boolean ignore) {
        if (cols == null) {
            cols = new ArrayList<String>();
            for (Column c : t.cols) {
                cols.add(c.name);
            }
        }
        int affected = 0;
        for (List<Expr> vr : values) {
            if (vr.size() != cols.size()) {
                snap.restore();   // [W1-A] earlier rows of a multi-row INSERT were added (unsaved): undo them
                Result r = new Result();
                r.errorCode = 1136;   // ER_WRONG_VALUE_COUNT_ON_ROW
                r.summary = "insert: column count mismatch (" + vr.size() + " values, " + cols.size() + " columns in " + t.name + ")";
                r.failure = r.summary;
                return r;
            }
            Object[] vals = new Object[cols.size()];
            for (int i = 0; i < vals.length; i++) {
                vals[i] = vr.get(i).eval(ctx);
            }
            int[] idx = new int[cols.size()];
            for (int i = 0; i < idx.length; i++) {
                idx[i] = t.ensureColumn(cols.get(i), vals[i] == null ? null : typeOfValue(vals[i]));
            }
            Object[] row = new Object[t.cols.size()];
            for (int i = 0; i < idx.length; i++) {
                row[idx[i]] = coerce(vals[i], t.cols.get(idx[i]).type);
            }
            if (t.autoCol != null) {
                int ac = t.col(t.autoCol);
                if (row[ac] == null || (row[ac] instanceof Long && (Long) row[ac] == 0)) {
                    row[ac] = coerce(t.nextAuto, t.cols.get(ac).type);
                }
                long v = row[ac] instanceof Long ? (Long) row[ac] : 0;
                if (v >= t.nextAuto) {
                    t.nextAuto = v + 1;
                }
                lastInsertId = v;
            }
            int dup = findDuplicate(t, row);
            if (dup >= 0) {
                if (replace) {
                    t.rows.remove(dup);
                    t.rows.add(row);
                    affected += 2;
                } else if (!updCols.isEmpty()) {
                    Object[] old = t.rows.get(dup);
                    Ctx uc = new Ctx(this, new Src[] {new Src(t.name, t)});
                    uc.cur = new Object[][] {old};
                    uc.insertTable = t;
                    uc.insertRow = row;
                    Object[] upd = old.clone();
                    for (int u = 0; u < updCols.size(); u++) {
                        int c = t.ensureColumn(updCols.get(u), null);
                        if (c >= upd.length) {
                            upd = Arrays.copyOf(upd, t.cols.size());
                        }
                        upd[c] = coerce(updExprs.get(u).eval(uc), t.cols.get(c).type);
                    }
                    t.rows.set(dup, upd);
                    affected += 2;
                } else if (ignore) {
                    continue;
                } else {
                    // [W1-A] the whole statement fails (InnoDB statement rollback): rows added before the duplicate are undone
                    snap.restore();
                    Result r = new Result();
                    r.errorCode = 1062;   // ER_DUP_ENTRY
                    r.summary = "insert: duplicate key in " + t.name;
                    return r;
                }
            } else {
                t.rows.add(row);
                affected++;
            }
        }
        Result r = new Result();
        r.rowsAffected = affected;
        r.summary = (replace ? "replace " : "insert ") + affected + " into " + t.name;
        if (affected > 0 || snap.created || t.cols.size() != snap.cols.size() || t.nextAuto != snap.nextAuto) {
            commit(t, snap, r);   // (an INSERT IGNORE that changed nothing does not rewrite the table)
        }
        return r;
    }

    private int findDuplicate(Table t, Object[] row) {
        if (t.key == null) {
            return -1;
        }
        int[] kc = new int[t.key.length];
        for (int i = 0; i < kc.length; i++) {
            kc[i] = t.col(t.key[i]);
            if (kc[i] < 0) {
                return -1;
            }
        }
        for (int r = 0; r < t.rows.size(); r++) {
            Object[] o = t.rows.get(r);
            boolean same = true;
            for (int c : kc) {
                Object a = c < o.length ? o[c] : null, b = c < row.length ? row[c] : null;
                if (a == null || b == null || compare(a, b) != 0) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return r;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ UPDATE / DELETE

    private Result update(P p) {
        p.acceptKw("LOW_PRIORITY");
        p.acceptKw("IGNORE");
        String name = p.ident();
        if (p.acceptOp(".")) {
            name = p.ident();
        }
        String alias = name;
        if (p.peek().k == T_ID && !p.kw("SET")) {
            p.acceptKw("AS");
            alias = p.ident();
        }
        if (p.peekOp(",") || p.kw("JOIN") || p.kw("LEFT") || p.kw("INNER")) {
            throw new Unsupported("multi-table UPDATE");
        }
        if (hook != null) {
            hook.beforeUse(this, name.toLowerCase(Locale.ROOT));
        }
        p.expectKw("SET");
        List<String> cols = new ArrayList<String>();
        List<Expr> exprs = new ArrayList<Expr>();
        do {
            String c = p.ident();
            if (p.acceptOp(".")) {
                c = p.ident();
            }
            cols.add(c);
            p.expectOp("=");
            exprs.add(expr(p));
        } while (p.acceptOp(","));
        Expr where = p.acceptKw("WHERE") ? expr(p) : null;
        orderBy(p);
        long[] limit = limit(p);
        p.expectEnd();
        Table t = table(name, false);
        Result r = new Result();
        if (t == null) {
            r.summary = "update: no table " + name + " (0 rows)";
            return r;
        }
        Snap snap = new Snap(t, false);
        // [audit-3 W1-A L1-20] phase 1 evaluates WHERE and every new value for every row WITHOUT changing anything (an
        // exception part-way left the earlier rows changed in memory and unsaved); phase 2 swaps in the new rows.
        List<Integer> at = new ArrayList<Integer>();
        List<Object[]> nrows = new ArrayList<Object[]>();
        try {
            int[] idx = new int[cols.size()];
            for (int i = 0; i < idx.length; i++) {
                idx[i] = t.ensureColumn(cols.get(i), null);
            }
            Ctx ctx = new Ctx(this, new Src[] {new Src(alias, t)});
            for (int i = 0; i < t.rows.size(); i++) {
                if (limit[0] >= 0 && at.size() >= limit[0]) {
                    break;
                }
                Object[] row = t.rows.get(i);
                ctx.cur = new Object[][] {row};
                if (where != null && !truth(where.eval(ctx))) {
                    continue;
                }
                Object[] nr = row.clone();
                for (int c = 0; c < idx.length; c++) {
                    nr[idx[c]] = coerce(exprs.get(c).eval(ctx), t.cols.get(idx[c]).type);
                }
                at.add(i);
                nrows.add(nr);
            }
        } catch (RuntimeException e) {
            snap.restore();
            throw e;
        }
        for (int k = 0; k < at.size(); k++) {
            t.rows.set(at.get(k), nrows.get(k));
        }
        int n = at.size();
        r.rowsAffected = n;
        r.summary = "update " + n + " in " + t.name;
        if (n > 0) {
            commit(t, snap, r);
        } else if (t.cols.size() != snap.cols.size()) {
            snap.restore();   // nothing matched: do not keep a column the UPDATE added only in memory
        }
        return r;
    }

    private Result delete(P p) {
        p.acceptKw("LOW_PRIORITY");
        p.acceptKw("QUICK");
        p.acceptKw("IGNORE");
        p.expectKw("FROM");
        String name = p.ident();
        if (p.acceptOp(".")) {
            name = p.ident();
        }
        if (p.peekOp(",") || p.kw("USING") || p.kw("JOIN")) {
            throw new Unsupported("multi-table DELETE");
        }
        if (hook != null) {
            hook.beforeUse(this, name.toLowerCase(Locale.ROOT));
        }
        Expr where = p.acceptKw("WHERE") ? expr(p) : null;
        orderBy(p);
        long[] limit = limit(p);
        p.expectEnd();
        Table t = table(name, false);
        Result r = new Result();
        if (t == null) {
            r.summary = "delete: no table " + name + " (0 rows)";
            return r;
        }
        Snap snap = new Snap(t, false);
        Ctx ctx = new Ctx(this, new Src[] {new Src(name, t)});
        // [audit-3 W1-A L1-20] decide every row first (an exception in WHERE removes nothing), then remove
        List<Object[]> keep = new ArrayList<Object[]>(t.rows.size());
        int n = 0;
        for (int i = 0; i < t.rows.size(); i++) {
            Object[] row = t.rows.get(i);
            if (limit[0] >= 0 && n >= limit[0]) {
                keep.add(row);
                continue;
            }
            ctx.cur = new Object[][] {row};
            if (where != null && !truth(where.eval(ctx))) {
                keep.add(row);
                continue;
            }
            n++;
        }
        r.rowsAffected = n;
        r.summary = "delete " + n + " from " + t.name;
        if (n > 0) {
            t.rows.clear();
            t.rows.addAll(keep);
            commit(t, snap, r);
        }
        return r;
    }

    // ------------------------------------------------------------------ CALL

    private Result call(P p) {
        String name = p.ident();
        if (p.acceptOp(".")) {
            name = p.ident();
        }
        List<Object> args = new ArrayList<Object>();
        Ctx ctx = new Ctx(this, new Src[0]);
        if (p.acceptOp("(")) {
            if (!p.peekOp(")")) {
                do {
                    args.add(expr(p).eval(ctx));
                } while (p.acceptOp(","));
            }
            p.expectOp(")");
        }
        p.expectEnd();
        Procedure pr = procedures.get(name.toLowerCase(Locale.ROOT));
        if (pr == null) {
            throw new Unsupported("procedure " + name);
        }
        long failsBefore = saveFailures;
        // [savesafety] with transactions on, a CALL is all-or-nothing: every write of the procedure, or none of them
        Tx mine = null;
        if (transactions && tx == null) {
            mine = tx = new Tx(true);
        }
        Result r;
        try {
            r = pr.call(this, args);
        } catch (RuntimeException e) {
            if (mine != null && tx == mine) {
                rollbackTx();
            }
            throw e;
        }
        if (r.summary.length() == 0) {
            r.summary = "call " + name + " -> " + r.rows.size() + " row(s)";
        }
        if (mine != null && tx == mine) {
            if (r.errorCode != 0) {
                r.summary = r.summary + " (transaction rolled back: " + rollbackTx() + " table(s))";
            } else {
                commitTx(r);
            }
        }
        if (saveFailures != failsBefore && r.errorCode == 0) {
            r.errorCode = 1030;   // [audit-3 W1-A L1-18] a statement of the procedure could not be stored
            r.failure = "call " + name + ": a table save failed (" + lastSaveError + ")";
        }
        return r;
    }

    // ================================================================== expressions

    static final class Src {
        final String alias;
        final Table table;

        Src(String alias, Table table) {
            this.alias = alias;
            this.table = table;
        }

        boolean matches(String q) {
            return alias.equalsIgnoreCase(q) || table.name.equalsIgnoreCase(q);
        }
    }

    static final class Ctx {
        final SqlEngine engine;
        final Src[] srcs;
        Object[][] cur;
        List<Object[][]> group;
        Table insertTable;
        Object[] insertRow;
        /** Enclosing query's context for correlated sub-queries (null at the top level). */
        Ctx outer;

        Ctx(SqlEngine e, Src[] s) {
            engine = e;
            srcs = s;
            cur = new Object[s.length][];
        }
    }

    /**
     * A parenthesised SELECT inside an expression: scalar (first column of the first row, NULL when empty) or, as the
     * right side of IN, the list of first-column values. The sub-query's tokens are kept and run per evaluation with
     * the current row as the outer context, so correlated columns ({@code outer.ClanGUID}) resolve.
     */
    static final class SubQuery extends Expr {
        final List<Tok> toks;

        SubQuery(List<Tok> toks) {
            this.toks = toks;
        }

        Result run(Ctx c) {
            return c.engine.select(c.engine.new P(new ArrayList<Tok>(toks)), c);
        }

        Object eval(Ctx c) {
            Result r = run(c);
            return r.rows.isEmpty() || r.rows.get(0).length == 0 ? null : r.rows.get(0)[0];
        }

        List<Object> values(Ctx c) {
            Result r = run(c);
            List<Object> l = new ArrayList<Object>(r.rows.size());
            for (Object[] row : r.rows) {
                l.add(row.length == 0 ? null : row[0]);
            }
            return l;
        }

        Type type(Ctx c) {
            Result r = run(c);
            return r.types.length == 0 ? null : r.types[0];
        }
    }

    abstract static class Expr {
        abstract Object eval(Ctx c);

        /** Static result type, or null when unknown (decided from the values). */
        abstract Type type(Ctx c);

        boolean hasAgg() {
            return false;
        }
    }

    static final class Lit extends Expr {
        final Object v;

        Lit(Object v) {
            this.v = v;
        }

        Object eval(Ctx c) {
            return v;
        }

        Type type(Ctx c) {
            if (v instanceof Long) {
                long l = (Long) v;
                return l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE ? Type.INT : Type.BIGINT;
            }
            return v == null ? null : typeOfValue(v);
        }
    }

    static final class Col extends Expr {
        final String table, name;

        Col(String t, String n) {
            table = t;
            name = n;
        }

        private int[] resolve(Ctx c) {
            for (int s = 0; s < c.srcs.length; s++) {
                if (table != null && !c.srcs[s].matches(table)) {
                    continue;
                }
                int ci = c.srcs[s].table.col(name);
                if (ci >= 0) {
                    return new int[] {s, ci};
                }
            }
            return null;
        }

        Object eval(Ctx c) {
            int[] r = resolve(c);
            if (r == null) {
                if (c.outer != null) {
                    return eval(c.outer);   // correlated column of the enclosing query
                }
                return null;   // unknown column (or column of an unknown/empty table): NULL
            }
            Object[] row = c.cur == null ? null : c.cur[r[0]];
            return row == null || r[1] >= row.length ? null : row[r[1]];
        }

        Type type(Ctx c) {
            int[] r = resolve(c);
            if (r == null && c.outer != null) {
                return type(c.outer);
            }
            return r == null ? heuristicType(name) : c.srcs[r[0]].table.cols.get(r[1]).type;
        }
    }

    static final class Un extends Expr {
        final String op;
        final Expr a;

        Un(String op, Expr a) {
            this.op = op;
            this.a = a;
        }

        Object eval(Ctx c) {
            Object v = a.eval(c);
            if (op.equals("NOT")) {
                return v == null ? null : (truth(v) ? 0L : 1L);
            }
            if (v == null) {
                return null;
            }
            Number n = toNumber(v);
            return n instanceof Long ? (Object) (-(Long) n) : (Object) (-n.doubleValue());
        }

        Type type(Ctx c) {
            if (op.equals("NOT")) {
                return Type.INT;
            }
            Type t = a.type(c);
            return t == Type.STRING ? Type.DOUBLE : t;
        }

        boolean hasAgg() {
            return a.hasAgg();
        }
    }

    static final class Bin extends Expr {
        final String op;
        final Expr a, b;

        Bin(String op, Expr a, Expr b) {
            this.op = op;
            this.a = a;
            this.b = b;
        }

        Object eval(Ctx c) {
            if (op.equals("AND")) {
                Object x = a.eval(c);
                if (x != null && !truth(x)) {
                    return 0L;
                }
                Object y = b.eval(c);
                if (y != null && !truth(y)) {
                    return 0L;
                }
                return x == null || y == null ? null : 1L;
            }
            if (op.equals("OR")) {
                Object x = a.eval(c);
                if (x != null && truth(x)) {
                    return 1L;
                }
                Object y = b.eval(c);
                if (y != null && truth(y)) {
                    return 1L;
                }
                return x == null || y == null ? null : 0L;
            }
            Object x = a.eval(c), y = b.eval(c);
            if (op.equals("<=>")) {
                return (x == null && y == null) || (x != null && y != null && compare(x, y) == 0) ? 1L : 0L;
            }
            if (x == null || y == null) {
                return null;
            }
            if (op.equals("=")) {
                return compare(x, y) == 0 ? 1L : 0L;
            }
            if (op.equals("<>") || op.equals("!=")) {
                return compare(x, y) != 0 ? 1L : 0L;
            }
            if (op.equals("<")) {
                return compare(x, y) < 0 ? 1L : 0L;
            }
            if (op.equals(">")) {
                return compare(x, y) > 0 ? 1L : 0L;
            }
            if (op.equals("<=")) {
                return compare(x, y) <= 0 ? 1L : 0L;
            }
            if (op.equals(">=")) {
                return compare(x, y) >= 0 ? 1L : 0L;
            }
            if (y instanceof IntervalVal && (op.equals("+") || op.equals("-"))) {
                return ((IntervalVal) y).apply(x, op.equals("-"));
            }
            if (x instanceof IntervalVal && op.equals("+")) {
                return ((IntervalVal) x).apply(y, false);
            }
            Number m = toNumber(x), n = toNumber(y);
            if (op.equals("&")) {
                return m.longValue() & n.longValue();
            }
            if (op.equals("|")) {
                return m.longValue() | n.longValue();
            }
            boolean integral = m instanceof Long && n instanceof Long;
            if (op.equals("+")) {
                return integral ? (Object) (m.longValue() + n.longValue()) : (Object) (m.doubleValue() + n.doubleValue());
            }
            if (op.equals("-")) {
                return integral ? (Object) (m.longValue() - n.longValue()) : (Object) (m.doubleValue() - n.doubleValue());
            }
            if (op.equals("*")) {
                return integral ? (Object) (m.longValue() * n.longValue()) : (Object) (m.doubleValue() * n.doubleValue());
            }
            if (op.equals("/")) {
                return n.doubleValue() == 0 ? null : (Object) (m.doubleValue() / n.doubleValue());
            }
            if (op.equals("DIV")) {
                return n.longValue() == 0 ? null : (Object) (m.longValue() / n.longValue());
            }
            if (op.equals("%") || op.equals("MOD")) {
                if (integral) {
                    return n.longValue() == 0 ? null : (Object) (m.longValue() % n.longValue());
                }
                return n.doubleValue() == 0 ? null : (Object) (m.doubleValue() % n.doubleValue());
            }
            throw new Unsupported("operator " + op);
        }

        Type type(Ctx c) {
            if ((op.equals("+") || op.equals("-")) && (a instanceof Interval || b instanceof Interval)) {
                return Type.STRING;
            }
            if (op.equals("+") || op.equals("-") || op.equals("*") || op.equals("%") || op.equals("MOD")) {
                Type x = a.type(c), y = b.type(c);
                return x != null && y != null && x.integral() && y.integral() ? Type.BIGINT : Type.DOUBLE;
            }
            if (op.equals("/")) {
                return Type.DOUBLE;
            }
            if (op.equals("DIV") || op.equals("&") || op.equals("|")) {
                return Type.BIGINT;
            }
            return Type.INT;
        }

        boolean hasAgg() {
            return a.hasAgg() || b.hasAgg();
        }
    }

    static final class Pred extends Expr {
        final String kind;      // ISNULL IN LIKE BETWEEN
        final boolean not;
        final Expr a;
        final List<Expr> args;

        Pred(String kind, boolean not, Expr a, List<Expr> args) {
            this.kind = kind;
            this.not = not;
            this.a = a;
            this.args = args;
        }

        Object eval(Ctx c) {
            Object v = a.eval(c);
            Boolean r;
            if (kind.equals("ISNULL")) {
                r = v == null;
            } else if (v == null) {
                return null;
            } else if (kind.equals("IN")) {
                r = false;
                if (args.size() == 1 && args.get(0) instanceof SubQuery) {
                    for (Object w : ((SubQuery) args.get(0)).values(c)) {
                        if (w != null && compare(v, w) == 0) {
                            r = true;
                            break;
                        }
                    }
                } else {
                    for (Expr e : args) {
                        Object w = e.eval(c);
                        if (w != null && compare(v, w) == 0) {
                            r = true;
                            break;
                        }
                    }
                }
            } else if (kind.equals("LIKE")) {
                Object pat = args.get(0).eval(c);
                if (pat == null) {
                    return null;
                }
                r = like(asString(v), asString(pat));
            } else {
                Object lo = args.get(0).eval(c), hi = args.get(1).eval(c);
                if (lo == null || hi == null) {
                    return null;
                }
                r = compare(v, lo) >= 0 && compare(v, hi) <= 0;
            }
            return r != not ? 1L : 0L;
        }

        Type type(Ctx c) {
            return Type.INT;
        }

        boolean hasAgg() {
            if (a.hasAgg()) {
                return true;
            }
            if (args != null) {
                for (Expr e : args) {
                    if (e.hasAgg()) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    static final class Case extends Expr {
        Expr subject;
        final List<Expr> whens = new ArrayList<Expr>(), thens = new ArrayList<Expr>();
        Expr otherwise;

        Object eval(Ctx c) {
            Object s = subject == null ? null : subject.eval(c);
            for (int i = 0; i < whens.size(); i++) {
                Object w = whens.get(i).eval(c);
                boolean hit = subject == null ? truth(w) : (s != null && w != null && compare(s, w) == 0);
                if (hit) {
                    return thens.get(i).eval(c);
                }
            }
            return otherwise == null ? null : otherwise.eval(c);
        }

        Type type(Ctx c) {
            return thens.isEmpty() ? null : thens.get(0).type(c);
        }

        boolean hasAgg() {
            for (Expr e : thens) {
                if (e.hasAgg()) {
                    return true;
                }
            }
            return (subject != null && subject.hasAgg()) || (otherwise != null && otherwise.hasAgg());
        }
    }

    /** Value of an INTERVAL n UNIT expression (only meaningful in date arithmetic). */
    static final class IntervalVal {
        final long amount;
        final String unit;

        IntervalVal(long amount, String unit) {
            this.amount = amount;
            this.unit = unit;
        }

        /** datetime +/- this interval; MONTH/YEAR use the calendar, the rest fixed seconds. */
        Object apply(Object dateValue, boolean subtract) {
            if (dateValue == null) {
                return null;
            }
            long ms = dateValue instanceof Number ? ((Number) dateValue).longValue() * 1000L : parseDateTime(asString(dateValue));
            if (ms < 0) {
                return null;
            }
            long n = subtract ? -amount : amount;
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(ms);
            if (unit.startsWith("YEAR")) {
                c.add(java.util.Calendar.YEAR, (int) n);
            } else if (unit.startsWith("MONTH")) {
                c.add(java.util.Calendar.MONTH, (int) n);
            } else if (unit.startsWith("WEEK")) {
                c.add(java.util.Calendar.DAY_OF_MONTH, (int) (7 * n));
            } else if (unit.startsWith("DAY")) {
                c.add(java.util.Calendar.DAY_OF_MONTH, (int) n);
            } else if (unit.startsWith("HOUR")) {
                c.add(java.util.Calendar.HOUR_OF_DAY, (int) n);
            } else if (unit.startsWith("MINUTE")) {
                c.add(java.util.Calendar.MINUTE, (int) n);
            } else if (unit.startsWith("SECOND")) {
                c.add(java.util.Calendar.SECOND, (int) n);
            } else {
                throw new Unsupported("INTERVAL unit " + unit);
            }
            return formatDateTime(c.getTimeInMillis());
        }
    }

    static final class Interval extends Expr {
        final Expr amount;
        final String unit;

        Interval(Expr amount, String unit) {
            this.amount = amount;
            this.unit = unit;
        }

        Object eval(Ctx c) {
            Object v = amount.eval(c);
            return v == null ? null : new IntervalVal(toNumber(v).longValue(), unit);
        }

        Type type(Ctx c) {
            return Type.STRING;
        }
    }

    static final class Cast extends Expr {
        final Expr a;
        final Type t;

        Cast(Expr a, Type t) {
            this.a = a;
            this.t = t;
        }

        Object eval(Ctx c) {
            return coerce(a.eval(c), t);
        }

        Type type(Ctx c) {
            return t;
        }

        boolean hasAgg() {
            return a.hasAgg();
        }
    }

    private static final Set<String> AGGS = new HashSet<String>(Arrays.asList("COUNT", "SUM", "MIN", "MAX", "AVG", "GROUP_CONCAT"));

    static final class Func extends Expr {
        final String name;     // upper case
        final List<Expr> args;
        final boolean star, distinct;
        String separator = ",";

        Func(String name, List<Expr> args, boolean star, boolean distinct) {
            this.name = name;
            this.args = args;
            this.star = star;
            this.distinct = distinct;
        }

        boolean isAgg() {
            return AGGS.contains(name);
        }

        boolean hasAgg() {
            if (isAgg()) {
                return true;
            }
            for (Expr e : args) {
                if (e.hasAgg()) {
                    return true;
                }
            }
            return false;
        }

        Object eval(Ctx c) {
            if (isAgg()) {
                return aggregate(c);
            }
            List<Object> v = new ArrayList<Object>();
            if (!name.equals("IF") && !name.equals("IFNULL") && !name.equals("COALESCE") && !name.equals("VALUES")) {
                for (Expr e : args) {
                    v.add(e.eval(c));
                }
            }
            if (name.equals("NOW") || name.equals("CURRENT_TIMESTAMP") || name.equals("SYSDATE") || name.equals("LOCALTIMESTAMP")
                    || name.equals("UTC_TIMESTAMP")) {
                return formatDateTime(System.currentTimeMillis());
            }
            if (name.equals("CURDATE") || name.equals("CURRENT_DATE")) {
                return formatDateTime(System.currentTimeMillis()).substring(0, 10);
            }
            if (name.equals("UNIX_TIMESTAMP")) {
                if (v.isEmpty()) {
                    return System.currentTimeMillis() / 1000L;
                }
                Object x = v.get(0);
                if (x == null) {
                    return null;
                }
                if (x instanceof Number) {
                    return ((Number) x).longValue();
                }
                long ms = parseDateTime(asString(x));
                return ms < 0 ? (Object) 0L : (Object) (ms / 1000L);
            }
            if (name.equals("DATE_SUB") || name.equals("DATE_ADD") || name.equals("SUBDATE") || name.equals("ADDDATE")) {
                Object iv = v.get(1);
                if (!(iv instanceof IntervalVal)) {
                    iv = new IntervalVal(toNumber(iv).longValue(), "DAY");
                }
                return ((IntervalVal) iv).apply(v.get(0), name.equals("DATE_SUB") || name.equals("SUBDATE"));
            }
            if (name.equals("FROM_UNIXTIME")) {
                return v.get(0) == null ? null : formatDateTime(toNumber(v.get(0)).longValue() * 1000L);
            }
            if (name.equals("DATE")) {
                String s = v.get(0) == null ? null : asString(v.get(0));
                return s == null ? null : (s.length() >= 10 ? s.substring(0, 10) : s);
            }
            if (name.equals("LAST_INSERT_ID")) {
                return c.engine.lastInsertId;
            }
            if (name.equals("VALUES")) {
                if (c.insertRow == null || !(args.get(0) instanceof Col)) {
                    return null;
                }
                int ci = c.insertTable.col(((Col) args.get(0)).name);
                return ci < 0 || ci >= c.insertRow.length ? null : c.insertRow[ci];
            }
            if (name.equals("IF")) {
                return truth(args.get(0).eval(c)) ? args.get(1).eval(c) : args.get(2).eval(c);
            }
            if (name.equals("IFNULL") || name.equals("COALESCE")) {
                for (Expr e : args) {
                    Object x = e.eval(c);
                    if (x != null) {
                        return x;
                    }
                }
                return null;
            }
            if (name.equals("NULLIF")) {
                return v.get(0) != null && v.get(1) != null && compare(v.get(0), v.get(1)) == 0 ? null : v.get(0);
            }
            if (name.equals("CONCAT")) {
                StringBuilder sb = new StringBuilder();
                for (Object x : v) {
                    if (x == null) {
                        return null;
                    }
                    sb.append(asString(x));
                }
                return sb.toString();
            }
            if (name.equals("CONCAT_WS")) {
                if (v.get(0) == null) {
                    return null;
                }
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < v.size(); i++) {
                    if (v.get(i) == null) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append(asString(v.get(0)));
                    }
                    sb.append(asString(v.get(i)));
                }
                return sb.toString();
            }
            for (Object x : v) {
                if (x == null && !name.equals("GREATEST") && !name.equals("LEAST")) {
                    return null;
                }
            }
            if (name.equals("LOWER") || name.equals("LCASE")) {
                return asString(v.get(0)).toLowerCase(Locale.ROOT);
            }
            if (name.equals("UPPER") || name.equals("UCASE")) {
                return asString(v.get(0)).toUpperCase(Locale.ROOT);
            }
            if (name.equals("LENGTH") || name.equals("CHAR_LENGTH") || name.equals("CHARACTER_LENGTH")) {
                return (long) asString(v.get(0)).length();
            }
            if (name.equals("TRIM")) {
                return asString(v.get(0)).trim();
            }
            if (name.equals("SUBSTRING") || name.equals("SUBSTR") || name.equals("MID")) {
                String s = asString(v.get(0));
                int pos = toNumber(v.get(1)).intValue();
                int start = pos > 0 ? pos - 1 : Math.max(0, s.length() + pos);
                if (start > s.length()) {
                    return "";
                }
                int len = v.size() > 2 ? toNumber(v.get(2)).intValue() : s.length();
                return s.substring(start, Math.min(s.length(), start + Math.max(0, len)));
            }
            if (name.equals("LEFT")) {
                String s = asString(v.get(0));
                return s.substring(0, Math.max(0, Math.min(s.length(), toNumber(v.get(1)).intValue())));
            }
            if (name.equals("RIGHT")) {
                String s = asString(v.get(0));
                int n = Math.max(0, Math.min(s.length(), toNumber(v.get(1)).intValue()));
                return s.substring(s.length() - n);
            }
            if (name.equals("REPLACE")) {
                return asString(v.get(0)).replace(asString(v.get(1)), asString(v.get(2)));
            }
            if (name.equals("ABS")) {
                Number n = toNumber(v.get(0));
                return n instanceof Long ? (Object) Math.abs((Long) n) : (Object) Math.abs(n.doubleValue());
            }
            if (name.equals("ROUND")) {
                double d = toNumber(v.get(0)).doubleValue();
                int places = v.size() > 1 ? toNumber(v.get(1)).intValue() : 0;
                if (places == 0) {
                    return Math.round(d);
                }
                double f = Math.pow(10, places);
                return Math.round(d * f) / f;
            }
            if (name.equals("FLOOR")) {
                return (long) Math.floor(toNumber(v.get(0)).doubleValue());
            }
            if (name.equals("CEIL") || name.equals("CEILING")) {
                return (long) Math.ceil(toNumber(v.get(0)).doubleValue());
            }
            if (name.equals("GREATEST") || name.equals("LEAST")) {
                Object best = null;
                for (Object x : v) {
                    if (x == null) {
                        return null;
                    }
                    if (best == null || (name.equals("GREATEST") ? compare(x, best) > 0 : compare(x, best) < 0)) {
                        best = x;
                    }
                }
                return best;
            }
            if (name.equals("MOD")) {
                Number m = toNumber(v.get(0)), n = toNumber(v.get(1));
                return n.longValue() == 0 ? null : (Object) (m.longValue() % n.longValue());
            }
            throw new Unsupported("function " + name);
        }

        private Object aggregate(Ctx c) {
            List<Object[][]> g = c.group;
            if (g == null) {
                g = Collections.singletonList(c.cur);   // aggregate used outside a grouped query
            }
            Object[][] saved = c.cur;
            List<Object> vals = new ArrayList<Object>();
            Set<String> seen = distinct ? new HashSet<String>() : null;
            for (Object[][] r : g) {
                c.cur = r;
                Object x = star ? (Object) 1L : args.get(0).eval(c);
                if (x == null) {
                    continue;
                }
                if (seen != null && !seen.add(groupKey(x))) {
                    continue;
                }
                vals.add(x);
            }
            c.cur = saved;
            if (name.equals("COUNT")) {
                return (long) vals.size();
            }
            if (vals.isEmpty()) {
                return null;
            }
            if (name.equals("MIN") || name.equals("MAX")) {
                Object best = vals.get(0);
                for (Object x : vals) {
                    int cmp = compare(x, best);
                    if (name.equals("MAX") ? cmp > 0 : cmp < 0) {
                        best = x;
                    }
                }
                return best;
            }
            if (name.equals("GROUP_CONCAT")) {
                StringBuilder sb = new StringBuilder();
                for (Object x : vals) {
                    if (sb.length() > 0) {
                        sb.append(separator);
                    }
                    sb.append(asString(x));
                }
                return sb.toString();
            }
            boolean integral = true;
            double ds = 0;
            long ls = 0;
            for (Object x : vals) {
                Number n = toNumber(x);
                if (!(n instanceof Long)) {
                    integral = false;
                }
                ds += n.doubleValue();
                ls += n.longValue();
            }
            if (name.equals("AVG")) {
                return ds / vals.size();
            }
            return integral ? (Object) ls : (Object) ds;
        }

        Type type(Ctx c) {
            if (name.equals("COUNT") || name.equals("UNIX_TIMESTAMP") || name.equals("LAST_INSERT_ID") || name.equals("LENGTH")
                    || name.equals("CHAR_LENGTH") || name.equals("CHARACTER_LENGTH") || name.equals("FLOOR") || name.equals("CEIL")
                    || name.equals("CEILING")) {
                return Type.BIGINT;
            }
            if (name.equals("SUM")) {
                Type t = args.get(0).type(c);
                return t != null && t.integral() ? Type.BIGINT : Type.DOUBLE;
            }
            if (name.equals("AVG")) {
                return Type.DOUBLE;
            }
            if (name.equals("MIN") || name.equals("MAX") || name.equals("IFNULL") || name.equals("COALESCE") || name.equals("NULLIF")
                    || name.equals("GREATEST") || name.equals("LEAST") || name.equals("ABS")) {
                return args.isEmpty() ? null : args.get(0).type(c);
            }
            if (name.equals("IF")) {
                return args.get(1).type(c);
            }
            if (name.equals("VALUES")) {
                return null;
            }
            if (name.equals("ROUND")) {
                return args.size() > 1 ? Type.DOUBLE : Type.BIGINT;
            }
            if (name.equals("MOD")) {
                return Type.BIGINT;
            }
            return Type.STRING;
        }
    }

    // ================================================================== parser

    private static final Set<String> RESERVED = new HashSet<String>(Arrays.asList("FROM", "WHERE", "GROUP", "ORDER", "HAVING",
            "LIMIT", "JOIN", "INNER", "LEFT", "RIGHT", "CROSS", "NATURAL", "FULL", "ON", "USING", "SET", "VALUES", "VALUE", "AND",
            "OR", "NOT", "AS", "UNION", "FOR", "LOCK", "INTO", "SELECT", "OFFSET", "ASC", "DESC", "IS", "IN", "LIKE", "BETWEEN",
            "WHEN", "THEN", "ELSE", "END", "DUPLICATE", "OUTER", "DIV", "MOD", "XOR", "SEPARATOR"));

    static boolean isReserved(Tok t) {
        return t.k == T_ID && !t.quoted && RESERVED.contains(t.s.toUpperCase(Locale.ROOT));
    }

    private Expr expr(P p) {
        Expr a = andExpr(p);
        while (p.acceptKw("OR") || p.acceptOp("||")) {
            a = new Bin("OR", a, andExpr(p));
        }
        if (p.kw("XOR")) {
            throw new Unsupported("XOR");
        }
        return a;
    }

    private Expr andExpr(P p) {
        Expr a = notExpr(p);
        while (p.acceptKw("AND") || p.acceptOp("&&")) {
            a = new Bin("AND", a, notExpr(p));
        }
        return a;
    }

    private Expr notExpr(P p) {
        if (p.acceptKw("NOT") || p.acceptOp("!")) {
            return new Un("NOT", notExpr(p));
        }
        return predicate(p);
    }

    private Expr predicate(P p) {
        Expr a = bitOr(p);
        while (true) {
            Tok t = p.peek();
            if (t.k == T_OP && (t.s.equals("=") || t.s.equals("<>") || t.s.equals("!=") || t.s.equals("<") || t.s.equals(">")
                    || t.s.equals("<=") || t.s.equals(">=") || t.s.equals("<=>"))) {
                p.next();
                if (p.kw("ANY") || p.kw("ALL") || p.kw("SOME")) {
                    throw new Unsupported("quantified comparison");
                }
                a = new Bin(t.s, a, bitOr(p));
                continue;
            }
            if (p.acceptKw("IS")) {
                boolean not = p.acceptKw("NOT");
                if (p.acceptKw("NULL")) {
                    a = new Pred("ISNULL", not, a, null);
                } else if (p.acceptKw("TRUE")) {
                    a = new Bin(not ? "<>" : "=", a, new Lit(1L));
                } else if (p.acceptKw("FALSE")) {
                    a = new Bin(not ? "<>" : "=", a, new Lit(0L));
                } else {
                    throw new Unsupported("IS " + p.peek().s);
                }
                continue;
            }
            boolean not = false;
            if (p.kw("NOT") && (p.peekAt(1).s.equalsIgnoreCase("IN") || p.peekAt(1).s.equalsIgnoreCase("LIKE")
                    || p.peekAt(1).s.equalsIgnoreCase("BETWEEN"))) {
                p.next();
                not = true;
            }
            if (p.acceptKw("IN")) {
                p.expectOp("(");
                if (p.kw("SELECT")) {
                    List<Expr> l = new ArrayList<Expr>();
                    l.add(new SubQuery(subQueryTokens(p)));
                    a = new Pred("IN", not, a, l);
                    continue;
                }
                List<Expr> l = new ArrayList<Expr>();
                do {
                    l.add(expr(p));
                } while (p.acceptOp(","));
                p.expectOp(")");
                a = new Pred("IN", not, a, l);
                continue;
            }
            if (p.acceptKw("LIKE")) {
                List<Expr> l = new ArrayList<Expr>();
                l.add(bitOr(p));
                if (p.acceptKw("ESCAPE")) {
                    bitOr(p);
                }
                a = new Pred("LIKE", not, a, l);
                continue;
            }
            if (p.acceptKw("BETWEEN")) {
                List<Expr> l = new ArrayList<Expr>();
                l.add(bitOr(p));
                p.expectKw("AND");
                l.add(bitOr(p));
                a = new Pred("BETWEEN", not, a, l);
                continue;
            }
            if (not) {
                throw new Unsupported("NOT " + p.peek().s);
            }
            if (p.kw("REGEXP") || p.kw("RLIKE") || p.kw("SOUNDS")) {
                throw new Unsupported(p.peek().s);
            }
            return a;
        }
    }

    private Expr bitOr(P p) {
        Expr a = bitAnd(p);
        while (p.acceptOp("|")) {
            a = new Bin("|", a, bitAnd(p));
        }
        return a;
    }

    private Expr bitAnd(P p) {
        Expr a = addExpr(p);
        while (p.acceptOp("&")) {
            a = new Bin("&", a, addExpr(p));
        }
        return a;
    }

    private Expr addExpr(P p) {
        Expr a = mulExpr(p);
        while (true) {
            if (p.acceptOp("+")) {
                a = new Bin("+", a, mulExpr(p));
            } else if (p.acceptOp("-")) {
                a = new Bin("-", a, mulExpr(p));
            } else {
                return a;
            }
        }
    }

    private Expr mulExpr(P p) {
        Expr a = unary(p);
        while (true) {
            if (p.acceptOp("*")) {
                a = new Bin("*", a, unary(p));
            } else if (p.acceptOp("/")) {
                a = new Bin("/", a, unary(p));
            } else if (p.acceptOp("%")) {
                a = new Bin("%", a, unary(p));
            } else if (p.acceptKw("DIV")) {
                a = new Bin("DIV", a, unary(p));
            } else if (p.acceptKw("MOD")) {
                a = new Bin("MOD", a, unary(p));
            } else {
                return a;
            }
        }
    }

    private Expr unary(P p) {
        if (p.acceptOp("-")) {
            Expr e = unary(p);
            if (e instanceof Lit && ((Lit) e).v instanceof Long) {
                return new Lit(-(Long) ((Lit) e).v);
            }
            if (e instanceof Lit && ((Lit) e).v instanceof Double) {
                return new Lit(-(Double) ((Lit) e).v);
            }
            return new Un("-", e);
        }
        if (p.acceptOp("+")) {
            return unary(p);
        }
        if (p.acceptKw("BINARY")) {
            return unary(p);
        }
        return primary(p);
    }

    /**
     * p stands on the SELECT that follows an opening parenthesis (already consumed). Returns the tokens up to the
     * matching ')' (plus an EOF) and leaves p after that ')'.
     */
    private List<Tok> subQueryTokens(P p) {
        p.expectKw("SELECT");   // select() expects the keyword consumed
        List<Tok> sub = new ArrayList<Tok>();
        int depth = 0;
        while (true) {
            Tok x = p.peek();
            if (x.k == T_EOF) {
                throw new Unsupported("unterminated sub-query");
            }
            if (x.k == T_OP && x.s.equals("(")) {
                depth++;
            } else if (x.k == T_OP && x.s.equals(")")) {
                if (depth == 0) {
                    p.next();
                    break;
                }
                depth--;
            }
            sub.add(p.next());
        }
        sub.add(new Tok(T_EOF, "", false));
        return sub;
    }

    private Expr primary(P p) {
        Tok t = p.next();
        if (t.k == T_NUM) {
            if (t.s.indexOf('.') >= 0 || t.s.indexOf('e') >= 0 || t.s.indexOf('E') >= 0) {
                return new Lit(Double.valueOf(t.s));
            }
            try {
                return new Lit(Long.valueOf(t.s));
            } catch (NumberFormatException e) {
                return new Lit(Double.valueOf(t.s));
            }
        }
        if (t.k == T_STR) {
            return new Lit(t.s);
        }
        if (t.k == T_OP && t.s.equals("(")) {
            if (p.kw("SELECT")) {
                return new SubQuery(subQueryTokens(p));
            }
            Expr e = expr(p);
            if (p.peekOp(",")) {
                throw new Unsupported("row constructor");
            }
            p.expectOp(")");
            return e;
        }
        if (t.k != T_ID) {
            throw new Unsupported("unexpected '" + t.s + "'");
        }
        String u = t.s.toUpperCase(Locale.ROOT);
        if (!t.quoted) {
            if (u.equals("NULL")) {
                return new Lit(null);
            }
            if (u.equals("TRUE")) {
                return new Lit(1L);
            }
            if (u.equals("FALSE")) {
                return new Lit(0L);
            }
            if (u.equals("INTERVAL")) {
                Expr amount = bitOr(p);
                String unit = p.ident().toUpperCase(Locale.ROOT);
                return new Interval(amount, unit);
            }
            if (u.equals("EXISTS")) {
                throw new Unsupported(u);
            }
            if (u.equals("CASE")) {
                Case c = new Case();
                if (!p.kw("WHEN")) {
                    c.subject = expr(p);
                }
                while (p.acceptKw("WHEN")) {
                    c.whens.add(expr(p));
                    p.expectKw("THEN");
                    c.thens.add(expr(p));
                }
                if (p.acceptKw("ELSE")) {
                    c.otherwise = expr(p);
                }
                p.expectKw("END");
                return c;
            }
            if ((u.equals("CURRENT_TIMESTAMP") || u.equals("CURRENT_DATE") || u.equals("LOCALTIMESTAMP")) && !p.peekOp("(")) {
                return new Func(u, new ArrayList<Expr>(), false, false);
            }
            if (p.peekOp("(")) {
                p.next();
                if (u.equals("CAST") || u.equals("CONVERT")) {
                    Expr a = expr(p);
                    Type ty;
                    if (u.equals("CAST") ? p.acceptKw("AS") : p.acceptOp(",")) {
                        StringBuilder tn = new StringBuilder(p.next().s);
                        if (tn.toString().equalsIgnoreCase("UNSIGNED") || tn.toString().equalsIgnoreCase("SIGNED")) {
                            p.acceptKw("INTEGER");
                            p.acceptKw("INT");
                        }
                        if (p.acceptOp("(")) {
                            while (!p.acceptOp(")")) {
                                p.next();
                            }
                        }
                        ty = Type.parse(tn.toString());
                    } else {
                        throw new Unsupported("CONVERT USING");
                    }
                    p.expectOp(")");
                    return new Cast(a, ty);
                }
                boolean distinct = false, star = false;
                List<Expr> args = new ArrayList<Expr>();
                String sep = ",";
                if (AGGS.contains(u)) {
                    distinct = p.acceptKw("DISTINCT");
                    p.acceptKw("ALL");
                }
                if (p.peekOp("*")) {
                    p.next();
                    star = true;
                } else if (!p.peekOp(")")) {
                    do {
                        args.add(expr(p));
                    } while (p.acceptOp(","));
                }
                if (u.equals("GROUP_CONCAT")) {
                    if (p.kw("ORDER")) {
                        throw new Unsupported("GROUP_CONCAT ORDER BY");
                    }
                    if (p.acceptKw("SEPARATOR")) {
                        sep = asString(((Lit) primary(p)).v);
                    }
                }
                p.expectOp(")");
                Func f = new Func(u, args, star, distinct);
                f.separator = sep;
                if (f.isAgg() && !star && args.size() != 1 && !u.equals("GROUP_CONCAT")) {
                    throw new Unsupported(u + " with " + args.size() + " args");
                }
                return f;
            }
        }
        if (p.acceptOp(".")) {
            Tok c = p.next();
            if (c.k != T_ID) {
                throw new Unsupported("bad column after " + t.s + ".");
            }
            if (p.acceptOp(".")) {   // db.table.column
                return new Col(c.s, p.ident());
            }
            return new Col(t.s, c.s);
        }
        return new Col(null, t.s);
    }

    // ================================================================== lexer

    static final int T_ID = 1, T_NUM = 2, T_STR = 3, T_OP = 4, T_EOF = 5;

    static final class Tok {
        final int k;
        final String s;
        final boolean quoted;
        int pos;

        Tok(int k, String s, boolean q) {
            this.k = k;
            this.s = s;
            this.quoted = q;
        }

        public String toString() {
            return s;
        }
    }

    static List<Tok> lex(String sql) {
        List<Tok> out = new ArrayList<Tok>();
        int n = sql.length(), i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-' && (i + 2 >= n || Character.isWhitespace(sql.charAt(i + 2)))) {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (c == '#') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int e = sql.indexOf("*/", i + 2);
                i = e < 0 ? n : e + 2;
                continue;
            }
            int start = i;
            Tok t;
            if (Character.isLetter(c) || c == '_' || c == '$' || c == '@') {
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_' || sql.charAt(i) == '$'
                        || sql.charAt(i) == '@')) {
                    i++;
                }
                t = new Tok(T_ID, sql.substring(start, i), false);
            } else if (c == '`') {
                int e = sql.indexOf('`', i + 1);
                if (e < 0) {
                    e = n;
                }
                t = new Tok(T_ID, sql.substring(i + 1, e), true);
                i = Math.min(n, e + 1);
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(sql.charAt(i + 1))
                    && (out.isEmpty() || out.get(out.size() - 1).k == T_OP && !out.get(out.size() - 1).s.equals(")")))) {
                while (i < n && (Character.isDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
                    i++;
                }
                if (i < n && (sql.charAt(i) == 'e' || sql.charAt(i) == 'E') && i + 1 < n
                        && (Character.isDigit(sql.charAt(i + 1)) || ((sql.charAt(i + 1) == '-' || sql.charAt(i + 1) == '+') && i + 2 < n
                        && Character.isDigit(sql.charAt(i + 2))))) {
                    i += 2;
                    while (i < n && Character.isDigit(sql.charAt(i))) {
                        i++;
                    }
                }
                if (i < n && (Character.isLetter(sql.charAt(i)) || sql.charAt(i) == '_')) {
                    // identifier starting with digits (e.g. 1abc): treat as identifier
                    while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_')) {
                        i++;
                    }
                    t = new Tok(T_ID, sql.substring(start, i), false);
                } else {
                    t = new Tok(T_NUM, sql.substring(start, i), false);
                }
            } else if (c == '\'' || c == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < n) {
                    char d = sql.charAt(i);
                    if (d == '\\' && i + 1 < n) {
                        char e = sql.charAt(i + 1);
                        switch (e) {
                            case 'n':
                                sb.append('\n');
                                break;
                            case 't':
                                sb.append('\t');
                                break;
                            case 'r':
                                sb.append('\r');
                                break;
                            case '0':
                                sb.append('\0');
                                break;
                            case 'Z':
                                sb.append('\u001a');
                                break;
                            case 'b':
                                sb.append('\b');
                                break;
                            default:
                                sb.append(e);
                        }
                        i += 2;
                        continue;
                    }
                    if (d == c) {
                        if (i + 1 < n && sql.charAt(i + 1) == c) {
                            sb.append(c);
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    sb.append(d);
                    i++;
                }
                t = new Tok(T_STR, sb.toString(), false);
            } else {
                String op = null;
                if (i + 2 < n && sql.substring(i, i + 3).equals("<=>")) {
                    op = "<=>";
                } else if (i + 1 < n) {
                    String two = sql.substring(i, i + 2);
                    if (two.equals("<=") || two.equals(">=") || two.equals("<>") || two.equals("!=") || two.equals("||")
                            || two.equals("&&") || two.equals(":=")) {
                        op = two;
                    }
                }
                if (op == null) {
                    op = String.valueOf(c);
                }
                i += op.length();
                t = new Tok(T_OP, op, false);
            }
            t.pos = start;
            out.add(t);
        }
        Tok eof = new Tok(T_EOF, "", false);
        eof.pos = n;
        out.add(eof);
        return out;
    }

    /** Token cursor. */
    final class P {
        final List<Tok> t;
        int i;

        P(List<Tok> t) {
            this.t = t;
        }

        Tok peek() {
            return t.get(Math.min(i, t.size() - 1));
        }

        Tok peekAt(int k) {
            return t.get(Math.min(i + k, t.size() - 1));
        }

        Tok next() {
            Tok x = peek();
            if (i < t.size() - 1) {
                i++;
            }
            return x;
        }

        boolean kw(String w) {
            Tok x = peek();
            return x.k == T_ID && !x.quoted && x.s.equalsIgnoreCase(w);
        }

        boolean acceptKw(String w) {
            if (kw(w)) {
                next();
                return true;
            }
            return false;
        }

        void expectKw(String w) {
            if (!acceptKw(w)) {
                throw new Unsupported("expected " + w + " at '" + peek().s + "'");
            }
        }

        boolean peekOp(String o) {
            Tok x = peek();
            return x.k == T_OP && x.s.equals(o);
        }

        boolean acceptOp(String o) {
            if (peekOp(o)) {
                next();
                return true;
            }
            return false;
        }

        void expectOp(String o) {
            if (!acceptOp(o)) {
                throw new Unsupported("expected '" + o + "' at '" + peek().s + "'");
            }
        }

        void expectEnd() {
            if (peek().k != T_EOF) {
                throw new Unsupported("unexpected '" + peek().s + "'");
            }
        }

        String ident() {
            Tok x = next();
            if (x.k != T_ID) {
                throw new Unsupported("expected identifier at '" + x.s + "'");
            }
            return x.s;
        }

        String identOrString() {
            Tok x = next();
            if (x.k != T_ID && x.k != T_STR) {
                throw new Unsupported("expected alias at '" + x.s + "'");
            }
            return x.s;
        }

        long number() {
            Tok x = next();
            if (x.k != T_NUM) {
                throw new Unsupported("expected number at '" + x.s + "'");
            }
            return Long.parseLong(x.s);
        }

        /** Source-ish text of tokens [a, b) (used as the default column label). */
        String text(int a, int b) {
            StringBuilder sb = new StringBuilder();
            for (int k = a; k < b; k++) {
                Tok x = t.get(k);
                if (sb.length() > 0 && x.k != T_OP && t.get(k - 1).k != T_OP) {
                    sb.append(' ');
                }
                sb.append(x.k == T_STR ? "'" + x.s + "'" : x.s);
            }
            return sb.toString();
        }
    }

    // ================================================================== values

    static Type typeOfValue(Object v) {
        if (v instanceof Long) {
            long l = (Long) v;
            return l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE ? Type.INT : Type.BIGINT;
        }
        if (v instanceof Double) {
            return Type.DOUBLE;
        }
        return Type.STRING;
    }

    /** Type guess for a column nobody declared and no value tells: *GUID -> BIGINT, *ID / Count* -> INT, else STRING. */
    static Type heuristicType(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        if (dot >= 0) {
            n = n.substring(dot + 1);
        }
        if (n.endsWith("guid")) {
            return Type.BIGINT;
        }
        if (n.startsWith("count(") || n.startsWith("sum(")) {
            return Type.BIGINT;
        }
        if (n.endsWith("id") || n.startsWith("max(") || n.startsWith("min(") || n.equals("race") || n.equals("gender")
                || n.equals("enabled") || n.endsWith("count") || n.endsWith("level") || n.equals("state")) {
            return Type.INT;
        }
        return Type.STRING;
    }

    static Object coerce(Object v, Type t) {
        if (v == null || t == null) {
            return v;
        }
        switch (t) {
            case INT:
            case BIGINT: {
                if (v instanceof Long) {
                    return v;
                }
                Number n = toNumber(v);
                return n instanceof Long ? n : (Object) Math.round(n.doubleValue());
            }
            case FLOAT:
            case DOUBLE:
                return v instanceof Double ? v : (Object) toNumber(v).doubleValue();
            default:
                return asString(v);
        }
    }

    static String asString(Object v) {
        if (v instanceof Double) {
            double d = (Double) v;
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                return String.valueOf((long) d);
            }
        }
        return String.valueOf(v);
    }

    /** MySQL-style number from a value: Long, Double; non-numeric strings -> leading numeric prefix or 0. */
    static Number toNumber(Object v) {
        if (v instanceof Long || v instanceof Double) {
            return (Number) v;
        }
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        String s = String.valueOf(v).trim();
        int e = 0;
        boolean dot = false, digits = false;
        if (e < s.length() && (s.charAt(e) == '-' || s.charAt(e) == '+')) {
            e++;
        }
        while (e < s.length()) {
            char c = s.charAt(e);
            if (Character.isDigit(c)) {
                digits = true;
            } else if (c == '.' && !dot) {
                dot = true;
            } else {
                break;
            }
            e++;
        }
        if (!digits) {
            return 0L;
        }
        String num = s.substring(0, e);
        try {
            return dot ? (Number) Double.valueOf(num) : (Number) Long.valueOf(num);
        } catch (NumberFormatException x) {
            return Double.valueOf(num);
        }
    }

    static boolean truth(Object v) {
        if (v == null) {
            return false;
        }
        return toNumber(v).doubleValue() != 0;
    }

    static boolean isNumeric(Object v) {
        return v instanceof Long || v instanceof Double;
    }

    /** MySQL comparison: numbers numerically, number vs string numerically, strings case-insensitively. */
    static int compare(Object a, Object b) {
        if (a == null || b == null) {
            return a == b ? 0 : (a == null ? -1 : 1);
        }
        if (isNumeric(a) || isNumeric(b)) {
            Number x = toNumber(a), y = toNumber(b);
            if (x instanceof Long && y instanceof Long) {
                long l = (Long) x, m = (Long) y;
                return l < m ? -1 : (l == m ? 0 : 1);
            }
            return Double.compare(x.doubleValue(), y.doubleValue());
        }
        return asString(a).compareToIgnoreCase(asString(b));
    }

    static int compareNullsFirst(Object a, Object b) {
        if (a == null || b == null) {
            return a == b ? 0 : (a == null ? -1 : 1);
        }
        return compare(a, b);
    }

    static String groupKey(Object v) {
        if (isNumeric(v)) {
            Number n = (Number) v;
            return n instanceof Long ? "n" + n : "n" + (n.doubleValue() == Math.rint(n.doubleValue()) ? String.valueOf((long) n.doubleValue()) : String.valueOf(n));
        }
        return "s" + asString(v).toLowerCase(Locale.ROOT);
    }

    static boolean like(String s, String pat) {
        return likeAt(s.toLowerCase(Locale.ROOT), 0, pat.toLowerCase(Locale.ROOT), 0);
    }

    private static boolean likeAt(String s, int si, String p, int pi) {
        while (pi < p.length()) {
            char c = p.charAt(pi);
            if (c == '%') {
                while (pi < p.length() && p.charAt(pi) == '%') {
                    pi++;
                }
                if (pi == p.length()) {
                    return true;
                }
                for (int k = si; k <= s.length(); k++) {
                    if (likeAt(s, k, p, pi)) {
                        return true;
                    }
                }
                return false;
            }
            if (si >= s.length()) {
                return false;
            }
            if (c == '\\' && pi + 1 < p.length()) {
                pi++;
                c = p.charAt(pi);
                if (s.charAt(si) != c) {
                    return false;
                }
            } else if (c != '_' && s.charAt(si) != c) {
                return false;
            }
            si++;
            pi++;
        }
        return si == s.length();
    }

    static String formatDateTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        return f.format(new Date(ms));
    }

    static long parseDateTime(String s) {
        String[] fmts = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"};
        for (String fm : fmts) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(fm, Locale.ROOT);
                f.setLenient(false);
                return f.parse(s.trim()).getTime();
            } catch (Exception ignored) {
                // next format
            }
        }
        return -1;
    }

    // ================================================================== persistence

    private File fileOf(Table t) {
        return new File(dir, t.name.toLowerCase(Locale.ROOT) + ".tsv");
    }

    /**
     * Rewrites a table file (temp file, fsync, atomic move). [audit-3 W1-A L1-18] Returns false on failure (was: printed and
     * ignored, the game was told error 0 and memory / disk diverged until the next successful write of that table). The move is
     * retried a few times (a reader holding the file on Windows makes the replace fail for a moment).
     */
    private boolean save(Table t) {
        if (dir == null || t.virtualOnly) {
            return true;
        }
        File f = fileOf(t), tmp = new File(dir, f.getName() + ".tmp");
        try {
            writeTable(t, tmp);
            moveWithRetry(tmp, f);
            return true;
        } catch (IOException e) {
            saveFailures++;
            lastSaveError = String.valueOf(e);
            if (f.isFile()) {
                tmp.delete();   // the old table file is intact; a complete tmp is kept only when the table file is gone
            }
            say("dbgate sql: SAVE FAILED for table " + t.name + ": " + e + " (failure #" + saveFailures + ")");
            return false;
        }
    }

    /** Writes a table's full content to {@code out} and fsyncs it (a test fault fails it after the write, as a full disk). */
    private void writeTable(Table t, File out) throws IOException {
        FileOutputStream fos = new FileOutputStream(out);
        Writer w = new OutputStreamWriter(fos, "UTF-8");
        try {
            StringBuilder h = new StringBuilder("#table\t").append(t.name);
            if (t.key != null) {
                h.append("\tkey=").append(join(t.key));
            }
            if (t.autoCol != null) {
                h.append("\tauto=").append(t.autoCol).append("\tnext=").append(t.nextAuto);
            }
            w.write(h.append('\n').toString());
            StringBuilder c = new StringBuilder("#cols");
            for (Column col : t.cols) {
                c.append('\t').append(col.name).append(':').append(col.type.name());
            }
            w.write(c.append('\n').toString());
            for (Object[] r : t.rows) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < t.cols.size(); i++) {
                    if (i > 0) {
                        sb.append('\t');
                    }
                    Object v = i < r.length ? r[i] : null;
                    sb.append(v == null ? "\\N" : escape(asString(v)));
                }
                w.write(sb.append('\n').toString());
            }
            w.flush();
            AtomicFiles.sync(fos);   // [persistence audit 2026-10-22] complete on disk before it replaces the table
        } finally {
            w.close();
        }
        if (faultSaves > 0) {
            faultSaves--;
            throw new IOException("No space left on device (injected)");
        }
    }

    /** Moves a finished file over the table file; retried a few times (a reader holding the file on Windows). */
    private static void moveWithRetry(File tmp, File f) throws IOException {
        IOException moveErr = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                AtomicFiles.replace(tmp, f);   // [persistence audit] atomic move; was delete + rename (a crash between = table gone)
                return;
            } catch (IOException e) {
                moveErr = e;
                if (!tmp.isFile()) {
                    break;
                }
                try {
                    Thread.sleep(10L << attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw moveErr;
    }

    /** Tests: the next n table saves fail as if the disk were full. */
    int faultSaves;

    private void loadAll() throws IOException {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        recoverTransactions();   // [savesafety] before the .tmp repair: a committed transaction's .txn files are moved in first
        files = dir.listFiles();
        // [persistence audit 2026-10-22] repair <table>.tsv / <table>.tsv.tmp left by a crash during a table rewrite
        for (File f : files) {
            if (f.getName().endsWith(".tsv.tmp")) {
                String n = f.getName();
                String r = AtomicFiles.recover(new File(dir, n.substring(0, n.length() - 4)));
                if (r != null) {
                    System.err.println("dbgate sql: " + r);
                    recoveryNotes.add(r);
                }
            }
        }
        files = dir.listFiles();
        for (File f : files) {
            if (f.getName().endsWith(".tsv")) {
                load(f);
            }
        }
    }

    private void load(File f) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line = r.readLine();
            if (line == null || !line.startsWith("#table\t")) {
                return;
            }
            String[] h = line.split("\t");
            Table t = table(h[1], true);
            for (int i = 2; i < h.length; i++) {
                if (h[i].startsWith("key=")) {
                    t.key = h[i].substring(4).split(",");
                } else if (h[i].startsWith("auto=")) {
                    t.autoCol = h[i].substring(5);
                } else if (h[i].startsWith("next=")) {
                    t.nextAuto = Long.parseLong(h[i].substring(5));
                }
            }
            line = r.readLine();
            if (line == null || !line.startsWith("#cols")) {
                return;
            }
            String[] cs = line.split("\t", -1);
            for (int i = 1; i < cs.length; i++) {
                int c = cs[i].lastIndexOf(':');
                t.ensureColumn(cs[i].substring(0, c), Type.valueOf(cs[i].substring(c + 1)));
            }
            while ((line = r.readLine()) != null) {
                if (line.length() == 0 && t.cols.size() > 1) {
                    continue;
                }
                String[] v = line.split("\t", -1);
                Object[] row = new Object[t.cols.size()];
                for (int i = 0; i < row.length && i < v.length; i++) {
                    row[i] = v[i].equals("\\N") ? null : coerce(unescape(v[i]), t.cols.get(i).type);
                }
                t.rows.add(row);
            }
        } finally {
            r.close();
        }
    }

    private static String join(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (String s : a) {
            sb.append(sb.length() == 0 ? "" : ",").append(s);
        }
        return sb.toString();
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                sb.append(e == 't' ? '\t' : e == 'n' ? '\n' : e == 'r' ? '\r' : e);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
