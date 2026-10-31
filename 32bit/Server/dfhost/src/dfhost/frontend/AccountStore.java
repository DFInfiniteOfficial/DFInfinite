package dfhost.frontend;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.CRC32;

/**
 * Minimal account/character store: a properties file (default
 * {@code Source/server_host/accounts/accounts.properties}) mapping an account name to its AccountID (gP)
 * and the CharacterIDs (M) it owns. Accounts are created on their first successful login (when the Frontend's
 * autoCreateAccounts is on) or by the web registration (dfhost.webgate.AccountWeb); characters are
 * added when the gld's 263 akj (character created) passes through the Frontend. The file is rewritten on
 * every change, so M and therefore the home node jE(M) stay the same across runs.
 *
 * <pre>
 * nextAccountId=2
 * account.tester.id=1
 * account.tester.characters=120000          (comma list, empty = no character yet)
 * account.tester.passwordHash=&lt;hex&gt;         (optional; SHA-256(salt || password), see below)
 * account.tester.salt=&lt;hex&gt;                 (16 random bytes, one per account)
 * account.tester.secret=&lt;40 hex&gt;            (the wire verifier HEX(SHA1(password)), see below)
 * account.tester.password=secret            (LEGACY plain text: converted to the three keys above on load and removed)
 * account.tester.accessLevel=0              (optional; SFPlayerAccessLevelType ordinal 0..16, 16 = ADMIN)
 * account.tester.boardPassword=secret       (optional; 258 cmq dMT, the forum password used at character creation)
 * account.tester.newbieProtection=3600      (optional; 258 cmq dMR, newbie-protection seconds started at login)
 * account.tester.email=a@b.c                (optional; web registration)
 * account.tester.created=2026-10-21 20:00   (optional; web registration)
 * account.tester.&lt;anything else&gt;=...        (kept as it is: unknown keys survive every rewrite)
 * </pre>
 *
 * <p><b>Passwords [ops baseline 2026-10-21].</b> Plain-text passwords are never kept. {@link #setPassword} stores
 * two things per account:
 * <ul>
 * <li>{@code passwordHash} + {@code salt}: hex SHA-256 over the 16 salt bytes followed by the UTF-8 password. This is the
 *     one-way verifier for anything that gets the password itself (the account tool, the web login):
 *     {@link Account#verifyPassword}.</li>
 * <li>{@code secret}: {@code Handshake.secretFromPassword} = 40 upper-case hex characters of SHA-1(password). The client
 *     never sends the password: its 2010 digest is SHA1(N | SECRET | N | NAME | N) and both session keys are derived
 *     from SECRET, so the Frontend must hold SECRET to authenticate anyone (transport_impl.md 3.3). SECRET is itself an
 *     unsalted hash, i.e. a password-equivalent for THIS protocol: whoever reads this file can log in as the account
 *     (but cannot recover the password except by brute force). Protect the file like a shadow file; the Frontend logs
 *     neither key.</li>
 * </ul>
 * A legacy {@code password=} key is migrated on load (both derived keys written, the plain text dropped, the file saved
 * at once), so an old accounts file keeps working with no manual step. An account with none of the keys falls back to
 * {@code -Ddfhost.password} in FrontendHost.secretsFor as before.
 *
 * <p><b>One file, several processes [account system 2026-10-21, notes/account_system.md].</b> The Frontend, the web gate
 * (registration / password change) and AccountTool all open the same file with this class. Every change runs as
 * <i>lock - re-read if the file changed - change - save - unlock</i>: the lock is an OS file lock on
 * {@code <file>.lock} (cross-process) plus a per-path monitor (same JVM). Readers ({@link #get}, {@link #ownerOf}, ...)
 * re-read the file when its mtime or length changed since this store last loaded or saved it (and, inside a 2 s window
 * after a change, when its CRC changed), so an account registered by the web gate can log into the game at once, without
 * a Frontend restart. A reload updates the existing {@link Account} objects in place (live sessions keep theirs). Nothing
 * in memory is lost: every change is saved under the lock right away; a change whose save failed stays "dirty" and is
 * merged back (characters united, unsaved accounts kept) and saved at the next reload. The file is replaced atomically
 * (temp file + {@code Files.move(ATOMIC_MOVE, REPLACE_EXISTING)} when the runtime has it), so a reader that does not lock
 * (the dbgate mirror) never sees a missing or half-written file.
 */
public final class AccountStore {

    /** Optional log sink (the Frontend passes its log). */
    public interface Log {
        void log(String msg);
    }

    public static final class Account {
        public final String name;
        public final int accountId;
        /** Wire verifier HEX(SHA1(password)) (null = no own password: FrontendHost falls back to -Ddfhost.password). */
        public volatile String secret;
        /** Hex SHA-256(salt bytes || UTF-8 password); null when the account has no own password. */
        public volatile String passwordHash;
        /** Hex of the 16 random salt bytes behind {@link #passwordHash}. */
        public volatile String salt;
        public volatile int accessLevel;
        /** cmq dMT (forum password used when a character is created; null = ""). */
        public volatile String boardPassword;
        /** cmq dMR (newbie-protection seconds started at login; 0 = none). */
        public volatile int newbieProtection;
        private final List<Integer> characters = new ArrayList<Integer>();
        /** Keys this class does not interpret (email, created, future keys): written back unchanged. */
        private final Map<String, String> extra = new TreeMap<String, String>();

        Account(String name, int accountId) {
            this.name = name;
            this.accountId = accountId;
        }

        public synchronized List<Integer> characters() {
            return new ArrayList<Integer>(characters);
        }

        public synchronized boolean owns(int characterId) {
            return characters.contains(characterId);
        }

        /** An uninterpreted key of this account (for example "email", "created"), or null. */
        public synchronized String extra(String key) {
            return extra.get(key);
        }

        synchronized void setExtra(String key, String value) {
            if (value == null) {
                extra.remove(key);
            } else {
                extra.put(key, value);
            }
        }

        synchronized Map<String, String> extras() {
            return new TreeMap<String, String>(extra);
        }

        /** True when the account has its own password (secret or hash present). */
        public boolean hasPassword() {
            return secret != null || passwordHash != null;
        }

        /**
         * Checks a plain-text password against the salted SHA-256 hash (constant-time compare). False when the account
         * has no hash (legacy secret-only entries cannot be verified this way; the wire handshake still works for them).
         */
        public boolean verifyPassword(String plain) {
            String h = passwordHash, s = salt;
            if (h == null || s == null || plain == null) {
                return false;
            }
            try {
                return constantTimeEquals(hexToBytes(h), hexToBytes(hashPassword(hexToBytes(s), plain)));
            } catch (NumberFormatException e) {
                return false;   // a hand-damaged hash or salt never verifies
            }
        }

        /**
         * What the game's handshake would accept: the salted hash when present, else the wire secret (a secret-only
         * entry), else - for an account without its own password - the shared password given (may be null = refuse).
         */
        public boolean verifyLogin(String plain, String sharedPassword) {
            if (plain == null) {
                return false;
            }
            if (passwordHash != null && salt != null) {
                return verifyPassword(plain);
            }
            String sec = secret;
            if (sec != null) {
                return constantTimeEquals(utf8(sec.toUpperCase(Locale.ROOT)), utf8(secretFromPassword(plain)));
            }
            return sharedPassword != null && constantTimeEquals(utf8(sharedPassword), utf8(plain));
        }

        /** Sets the derived keys from a plain-text password (the plain text is not kept). Does not save. */
        void setPasswordDerived(String plain) {
            byte[] saltBytes = new byte[16];
            RANDOM.nextBytes(saltBytes);
            this.salt = bytesToHex(saltBytes);
            this.passwordHash = hashPassword(saltBytes, plain);
            this.secret = secretFromPassword(plain);
        }

        /** Takes every stored value of {@code o} (same name and id; reload). */
        void copyFrom(Account o, boolean uniteCharacters) {
            secret = o.secret;
            passwordHash = o.passwordHash;
            salt = o.salt;
            accessLevel = o.accessLevel;
            boardPassword = o.boardPassword;
            newbieProtection = o.newbieProtection;
            List<Integer> theirs = o.characters();
            Map<String, String> ex = o.extras();
            synchronized (this) {
                if (uniteCharacters) {
                    for (Integer c : theirs) {
                        if (!characters.contains(c)) {
                            characters.add(c);
                        }
                    }
                } else {
                    characters.clear();
                    characters.addAll(theirs);
                }
                extra.clear();
                extra.putAll(ex);
            }
        }

        public String toString() {
            // never prints the keys
            return "account '" + name + "' id " + accountId + " characters " + characters() + " access " + accessLevel
                    + (hasPassword() ? " (own password)" : "");
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    /** One lock per accounts file and JVM (FileChannel.lock is per process; two stores in one JVM must queue here). */
    private static final Map<String, ReentrantLock> PATH_LOCKS = new ConcurrentHashMap<String, ReentrantLock>();

    private final File file;
    private final File lockFile;
    private final ReentrantLock pathLock;
    private final Map<String, Account> accounts = new LinkedHashMap<String, Account>();
    /** Top-level keys other than nextAccountId and account.* (kept). */
    private final Map<String, String> topExtra = new TreeMap<String, String>();
    private int nextAccountId = 1;
    private final int defaultAccessLevel;
    /** Number of legacy plain-text passwords converted by the last load (for the start-up log line). */
    private int migratedOnLoad = 0;
    /** mtime / length / CRC of the file as this store last read or wrote it (-1 = never). */
    private long stampTime = -1, stampLength = -1, stampCrc = -1;
    /** True when an in-memory change could not be saved (merged back at the next reload). */
    private boolean dirty;
    private int reloads;
    private volatile Log logSink;

    public AccountStore(File file, int defaultAccessLevel) throws IOException {
        this.file = file;
        this.lockFile = new File(file.getPath() + ".lock");
        this.defaultAccessLevel = defaultAccessLevel;
        this.pathLock = lockFor(file);
        synchronized (this) {
            FileLock fl = begin();
            try {
                if (file.isFile()) {
                    boolean migrate = loadInto(readFileBytes(file));
                    if (migrate) {
                        save0();   // plain-text passwords are gone from disk right after the first load
                    }
                }
            } finally {
                end(fl);
            }
        }
    }

    private static ReentrantLock lockFor(File f) {
        String key;
        try {
            key = f.getCanonicalPath().toLowerCase(Locale.ROOT);
        } catch (IOException e) {
            key = f.getAbsolutePath().toLowerCase(Locale.ROOT);
        }
        synchronized (PATH_LOCKS) {
            ReentrantLock m = PATH_LOCKS.get(key);
            if (m == null) {
                m = new ReentrantLock();
                PATH_LOCKS.put(key, m);
            }
            return m;
        }
    }

    public File file() {
        return file;
    }

    public void setLog(Log log) {
        this.logSink = log;
    }

    private void log(String msg) {
        Log l = logSink;
        if (l != null) {
            l.log(msg);
        }
    }

    /** How many plain-text passwords the constructor converted (0 after the first run). */
    public int migratedOnLoad() {
        return migratedOnLoad;
    }

    /** How many times the file was re-read after another process (or a hand edit) changed it. */
    public synchronized int reloads() {
        return reloads;
    }

    // ------------------------------------------------------------------ locking

    private FileLock lockFileOrNull() throws IOException {
        if (lockFile.getParentFile() != null) {
            lockFile.getParentFile().mkdirs();
        }
        RandomAccessFile raf = new RandomAccessFile(lockFile, "rw");
        try {
            FileChannel ch = raf.getChannel();
            return ch.lock();   // blocks until the other process is done (its critical section is a few ms)
        } catch (IOException e) {
            raf.close();
            throw e;
        } catch (RuntimeException e) {
            raf.close();
            throw e;
        }
    }

    private static void release(FileLock fl) {
        if (fl == null) {
            return;
        }
        try {
            fl.release();
        } catch (IOException e) {
            // closing the channel releases it anyway
        }
        try {
            fl.channel().close();
        } catch (IOException e) {
            // ignore
        }
    }

    /**
     * Takes the per-path lock and the OS file lock (caller holds {@code this}; pair with {@link #end}). No anonymous classes
     * here on purpose: a running Frontend with the previous AccountStore loads AccountStore$1 (its Properties subclass) lazily
     * on its first save, so $1 must stay that class when new classes are installed under a live host.
     */
    private FileLock begin() throws IOException {
        pathLock.lock();
        try {
            return lockFileOrNull();
        } catch (IOException e) {
            pathLock.unlock();
            throw e;
        } catch (RuntimeException e) {
            pathLock.unlock();
            throw e;
        }
    }

    private void end(FileLock fl) {
        try {
            release(fl);
        } finally {
            pathLock.unlock();
        }
    }

    // ------------------------------------------------------------------ load / reload

    /** True when the file on disk is not what this store last read or wrote. Two stats plus a CRC of the (small) file. */
    private boolean changedOnDisk() {
        if (!file.isFile()) {
            return false;   // a missing file is never "newer" (deleted by hand: keep what we have; the next save recreates it)
        }
        long t = file.lastModified(), n = file.length();
        if (t != stampTime || n != stampLength) {
            return true;
        }
        // [audit3 L1-35] same mtime and length: two writes inside one timestamp tick are possible (JDK 8 on Linux reports
        // whole seconds), and they stay indistinguishable by stat forever after, so always compare the content (a few KB)
        try {
            return crc(readFileBytes(file)) != stampCrc;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Re-reads the file if another process (web gate, AccountTool, a hand edit) changed it. Safe to call often. Returns true
     * when it reloaded. Errors are logged and the in-memory state is kept.
     */
    public synchronized boolean reloadIfChanged() {
        if (!dirty && !changedOnDisk()) {
            return false;
        }
        try {
            FileLock fl = begin();
            try {
                return reloadIfChangedLocked();
            } finally {
                end(fl);
            }
        } catch (IOException e) {
            log("accounts: reload of " + file + " failed, keeping the in-memory accounts: " + e);
            return false;
        }
    }

    /** Caller holds this + the file lock. */
    private boolean reloadIfChangedLocked() throws IOException {
        if (!changedOnDisk() && !dirty) {
            return false;
        }
        if (!file.isFile()) {
            if (dirty) {
                save0();
            }
            return false;
        }
        int before = accounts.size();
        boolean wasDirty = dirty;
        boolean migrate = loadInto(readFileBytes(file));
        reloads++;
        if (migrate || wasDirty) {
            save0();
        }
        log("accounts: re-read " + file.getName() + " (changed on disk): " + accounts.size() + " account(s), was " + before
                + (wasDirty ? "; merged unsaved in-memory changes back" : ""));
        return true;
    }

    /**
     * Parses the file bytes and merges them into the in-memory accounts (existing Account objects updated in place).
     * Returns true when a legacy plain-text password was converted and the file must be re-saved. Records the stamp.
     */
    private boolean loadInto(byte[] bytes) throws IOException {
        Properties p = new Properties();
        Reader r = new InputStreamReader(new ByteArrayInputStream(bytes), "UTF-8");
        try {
            p.load(r);
        } finally {
            r.close();
        }
        boolean migrate = false;
        migratedOnLoad = 0;
        int fileNext = parseInt(p.getProperty("nextAccountId"), 1);
        Map<String, Account> fresh = new LinkedHashMap<String, Account>();
        TreeSet<String> keys = new TreeSet<String>(p.stringPropertyNames());
        for (String k : keys) {
            if (!k.startsWith("account.") || !k.endsWith(".id")) {
                continue;
            }
            String name = k.substring("account.".length(), k.length() - ".id".length());
            int id = parseInt(p.getProperty(k), -1);
            if (id <= 0 || name.length() == 0) {
                log("accounts: ignoring bad entry " + k);
                continue;
            }
            Account a = new Account(name, id);
            String pre = "account." + name + ".";
            a.secret = trimToNull(p.getProperty(pre + "secret"));
            a.passwordHash = trimToNull(p.getProperty(pre + "passwordHash"));
            a.salt = trimToNull(p.getProperty(pre + "salt"));
            String plain = p.getProperty(pre + "password");
            if (plain != null) {
                // legacy plain text: derive the keys and drop it (the plain text is not logged anywhere)
                a.setPasswordDerived(plain);
                migratedOnLoad++;
                migrate = true;
            }
            a.accessLevel = parseInt(p.getProperty(pre + "accessLevel"), defaultAccessLevel);
            a.boardPassword = p.getProperty(pre + "boardPassword");
            a.newbieProtection = parseInt(p.getProperty(pre + "newbieProtection"), 0);
            String chars = p.getProperty(pre + "characters", "").trim();
            for (String c : chars.split(",")) {
                if (c.trim().length() > 0) {
                    try {
                        int m = Integer.parseInt(c.trim());
                        if (!a.characters.contains(m)) {
                            a.characters.add(m);
                        }
                    } catch (NumberFormatException e) {
                        log("accounts: ignoring bad character id '" + c.trim() + "' of " + name);
                    }
                }
            }
            fresh.put(name, a);
        }
        // uninterpreted keys: per account (longest matching name wins, so "a.b" is not taken for "a") and top level
        Map<String, String> top = new TreeMap<String, String>();
        List<String> names = new ArrayList<String>(fresh.keySet());
        Collections.sort(names, LONGEST_FIRST);
        for (String k : keys) {
            if (k.equals("nextAccountId")) {
                continue;
            }
            if (!k.startsWith("account.")) {
                top.put(k, p.getProperty(k));
                continue;
            }
            for (String n : names) {
                String pre = "account." + n + ".";
                if (k.startsWith(pre)) {
                    String field = k.substring(pre.length());
                    if (!KNOWN_FIELDS.contains(field)) {
                        fresh.get(n).extra.put(field, p.getProperty(k));
                    }
                    break;
                }
            }
        }
        // merge into the live map: same name + id -> update in place (sessions keep their object)
        Map<String, Account> merged = new LinkedHashMap<String, Account>();
        for (Account f : fresh.values()) {
            Account cur = accounts.get(f.name);
            if (cur != null && cur.accountId == f.accountId) {
                cur.copyFrom(f, dirty);
                merged.put(f.name, cur);
            } else {
                merged.put(f.name, f);
            }
        }
        if (dirty) {
            for (Account cur : accounts.values()) {
                if (!merged.containsKey(cur.name)) {
                    merged.put(cur.name, cur);   // created here, save failed: keep it
                }
            }
        }
        accounts.clear();
        accounts.putAll(merged);
        topExtra.clear();
        topExtra.putAll(top);
        int maxId = 0;
        for (Account a : accounts.values()) {
            maxId = Math.max(maxId, a.accountId);
        }
        // never hand out an id twice, not even one a hand edit removed
        nextAccountId = Math.max(Math.max(nextAccountId, fileNext), maxId + 1);
        stampTime = file.lastModified();
        stampLength = file.length();
        stampCrc = crc(bytes);
        return migrate;
    }

    /** (named, see {@link #begin}) */
    private static final class LongestFirst implements java.util.Comparator<String> {
        public int compare(String x, String y) {
            return y.length() - x.length();
        }
    }

    private static final LongestFirst LONGEST_FIRST = new LongestFirst();

    private static final java.util.Set<String> KNOWN_FIELDS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "id", "characters", "accessLevel", "secret", "passwordHash", "salt", "password", "boardPassword", "newbieProtection"));

    // ------------------------------------------------------------------ queries

    /** The account with exactly this name, else the one whose name matches ignoring case, else null. Re-reads a changed file. */
    public synchronized Account get(String name) {
        reloadIfChanged();
        return find(name);
    }

    private Account find(String name) {
        if (name == null) {
            return null;
        }
        Account a = accounts.get(name);
        return a != null ? a : findIgnoreCase(name);
    }

    private Account findIgnoreCase(String name) {
        for (Account a : accounts.values()) {
            if (a.name.equalsIgnoreCase(name)) {
                return a;
            }
        }
        return null;
    }

    /** Existing account (case-insensitive match), or (create = true) a new one with the next AccountID, saved at once. */
    public synchronized Account getOrCreate(final String name, boolean create) throws IOException {
        reloadIfChanged();
        Account a = find(name);
        if (a != null || !create) {
            return a;
        }
        FileLock fl = begin();
        try {
            reloadIfChangedLocked();
            Account x = find(name);
            if (x == null) {
                x = new Account(name, nextAccountId++);
                x.accessLevel = defaultAccessLevel;
                accounts.put(name, x);
                saveOrMarkDirty();
            }
            return x;
        } finally {
            end(fl);
        }
    }

    /**
     * Web registration: creates the account with its own password (hashed) and the given extra keys, unless a name that
     * matches ignoring case exists. Returns the new account, or null when the name is taken. Saves under the file lock.
     */
    public synchronized Account register(final String name, final String plain, final Map<String, String> extras)
            throws IOException {
        if (name == null || plain == null) {
            throw new IllegalArgumentException("name and password needed");
        }
        FileLock fl = begin();
        try {
            reloadIfChangedLocked();
            if (find(name) != null) {
                return null;
            }
            Account x = new Account(name, nextAccountId++);
            x.accessLevel = defaultAccessLevel;
            x.setPasswordDerived(plain);
            if (extras != null) {
                for (Map.Entry<String, String> e : extras.entrySet()) {
                    if (!KNOWN_FIELDS.contains(e.getKey()) && e.getValue() != null) {
                        x.setExtra(e.getKey(), e.getValue());
                    }
                }
            }
            accounts.put(name, x);
            try {
                save0();   // registration must be on disk before we say "ok"
            } catch (IOException e) {
                accounts.remove(name);
                throw e;
            }
            return x;
        } finally {
            end(fl);
        }
    }

    /** Sets (or with null: removes) the account's own password; stored hashed only. Saves. Returns false if unknown. */
    public synchronized boolean setPassword(final String name, final String plain) throws IOException {
        FileLock fl = begin();
        try {
            reloadIfChangedLocked();
            Account a = find(name);
            if (a == null) {
                return false;
            }
            String oldSecret = a.secret, oldHash = a.passwordHash, oldSalt = a.salt;
            if (plain == null) {
                a.secret = null;
                a.passwordHash = null;
                a.salt = null;
            } else {
                a.setPasswordDerived(plain);
            }
            try {
                save0();
            } catch (IOException e) {
                // not on disk: keep the old password everywhere (a reload would bring it back anyway)
                a.secret = oldSecret;
                a.passwordHash = oldHash;
                a.salt = oldSalt;
                throw e;
            }
            return true;
        } finally {
            end(fl);
        }
    }

    /**
     * Records a character for the account (no-op if known); returns true when it was new. [audit3 L1-01] Refuses (false, no
     * write) a character id another account already owns: a character is never moved between accounts by this call.
     */
    public synchronized boolean addCharacter(final String name, final int characterId) throws IOException {
        FileLock fl = begin();
        try {
            reloadIfChangedLocked();
            Account a = find(name);
            if (a == null || a.owns(characterId)) {
                return false;
            }
            for (Account o : accounts.values()) {
                if (o != a && o.owns(characterId)) {
                    log("accounts: REFUSED character " + characterId + " for '" + a.name + "': owned by '" + o.name + "' (id "
                            + o.accountId + ")");
                    return false;
                }
            }
            synchronized (a) {
                a.characters.add(characterId);
            }
            saveOrMarkDirty();
            return true;
        } finally {
            end(fl);
        }
    }

    /** Which account owns character M (null if none). */
    public synchronized Account ownerOf(int characterId) {
        reloadIfChanged();
        for (Account a : accounts.values()) {
            if (a.owns(characterId)) {
                return a;
            }
        }
        return null;
    }

    /** All accounts (copy), for tools. */
    public synchronized List<Account> all() {
        reloadIfChanged();
        return new ArrayList<Account>(accounts.values());
    }

    public synchronized int size() {
        return accounts.size();
    }

    // ------------------------------------------------------------------ save

    /** Saves under the file lock (re-reading a changed file first, so another process's change is merged, not overwritten). */
    public synchronized void save() throws IOException {
        FileLock fl = begin();
        try {
            reloadIfChangedLocked();
            save0();
        } finally {
            end(fl);
        }
    }

    /** save0, but a failure only marks the store dirty (merged and retried at the next reload) and is rethrown. */
    private void saveOrMarkDirty() throws IOException {
        try {
            save0();
        } catch (IOException e) {
            dirty = true;
            throw e;
        }
    }

    /** Caller holds this + the file lock. */
    private void save0() throws IOException {
        Properties p = new Properties() {
            private static final long serialVersionUID = 1L;

            // sorted output (JDK 8 Properties.store iterates keys())
            public synchronized Enumeration<Object> keys() {
                return Collections.enumeration(new TreeSet<Object>(super.keySet()));
            }
        };
        for (Map.Entry<String, String> e : topExtra.entrySet()) {
            p.setProperty(e.getKey(), e.getValue());
        }
        p.setProperty("nextAccountId", String.valueOf(nextAccountId));
        for (Account a : accounts.values()) {
            String k = "account." + a.name;
            for (Map.Entry<String, String> e : a.extras().entrySet()) {
                p.setProperty(k + "." + e.getKey(), e.getValue());
            }
            p.setProperty(k + ".id", String.valueOf(a.accountId));
            StringBuilder sb = new StringBuilder();
            for (Integer c : a.characters()) {
                sb.append(sb.length() == 0 ? "" : ",").append(c);
            }
            p.setProperty(k + ".characters", sb.toString());
            p.setProperty(k + ".accessLevel", String.valueOf(a.accessLevel));
            // never a plain-text password; only the derived keys
            if (a.secret != null) {
                p.setProperty(k + ".secret", a.secret);
            }
            if (a.passwordHash != null && a.salt != null) {
                p.setProperty(k + ".passwordHash", a.passwordHash);
                p.setProperty(k + ".salt", a.salt);
            }
            if (a.boardPassword != null) {
                p.setProperty(k + ".boardPassword", a.boardPassword);
            }
            if (a.newbieProtection != 0) {
                p.setProperty(k + ".newbieProtection", String.valueOf(a.newbieProtection));
            }
        }
        if (file.getParentFile() != null) {
            file.getParentFile().mkdirs();
        }
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        Writer w = new OutputStreamWriter(bo, "UTF-8");
        p.store(w, "dfhost accounts (account name -> AccountID gP, CharacterIDs M; passwords stored hashed:"
                + " passwordHash=SHA-256(salt||pw), secret=HEX(SHA1(pw)) wire verifier); shared by the Frontend, the web gate"
                + " and AccountTool under " + lockFile.getName());
        w.close();
        byte[] bytes = bo.toByteArray();
        File tmp = new File(file.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(bytes);
            out.getFD().sync();
        } finally {
            out.close();
        }
        replace(tmp, file);
        stampTime = file.lastModified();
        stampLength = file.length();
        stampCrc = crc(bytes);
        dirty = false;
    }

    /**
     * Atomic replace where the runtime allows (java.nio.file via reflection: the sources stay Java 6, the hosts run JDK 8),
     * else delete + rename. Retries for a second: on Windows a reader that has the file open makes the replace fail.
     */
    static void replace(File tmp, File target) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 40; attempt++) {
            try {
                if (atomicMove(tmp, target)) {
                    return;
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("cannot replace " + target);
                }
                if (!tmp.renameTo(target)) {
                    throw new IOException("cannot rename " + tmp + " to " + target);
                }
                return;
            } catch (IOException e) {
                last = e;
                try {
                    Thread.sleep(25);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last != null ? last : new IOException("cannot replace " + target);
    }

    private static volatile Boolean nioAvailable;
    private static Method toPath, move;
    private static Object copyOptions;

    /** Files.move(tmp, target, REPLACE_EXISTING, ATOMIC_MOVE); false when java.nio.file is missing (Java 6 runtime). */
    private static boolean atomicMove(File tmp, File target) throws IOException {
        if (nioAvailable == null) {
            try {
                toPath = File.class.getMethod("toPath");
                Class<?> pathC = Class.forName("java.nio.file.Path");
                Class<?> optC = Class.forName("java.nio.file.CopyOption");
                Class<?> stdC = Class.forName("java.nio.file.StandardCopyOption");
                Object opts = Array.newInstance(optC, 2);
                Array.set(opts, 0, stdC.getField("REPLACE_EXISTING").get(null));
                Array.set(opts, 1, stdC.getField("ATOMIC_MOVE").get(null));
                copyOptions = opts;
                move = Class.forName("java.nio.file.Files").getMethod("move", pathC, pathC, opts.getClass());
                nioAvailable = Boolean.TRUE;
            } catch (Exception e) {
                nioAvailable = Boolean.FALSE;
            }
        }
        if (!nioAvailable.booleanValue()) {
            return false;
        }
        try {
            move.invoke(null, toPath.invoke(tmp), toPath.invoke(target), copyOptions);
            return true;
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable c = e.getCause();
            throw c instanceof IOException ? (IOException) c : new IOException("move failed: " + c, c);
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ hashing helpers (no dependency on dfhost.net)

    // [multi-character 2026-10-23, notes/account_system.md 12] one limit for the Frontend, the web gate and the GL (kfm)

    /** Default of {@link #maxCharactersPerAccount()}. */
    public static final int DEFAULT_MAX_CHARACTERS = 4;

    /**
     * Characters one account may own: {@code -Ddfhost.maxCharactersPerAccount} (default 4; 0 or less = no limit). Read by the
     * Frontend (refuses creation logins and creates at the limit), the web gate (login answer maxCharacters / canCreate) and
     * the GameLogic's new-character worker (server override kfm). Give every host the same value (stack.sh COMMON).
     */
    public static int maxCharactersPerAccount() {
        Integer v = Integer.getInteger("dfhost.maxCharactersPerAccount");
        return v == null ? DEFAULT_MAX_CHARACTERS : (v.intValue() <= 0 ? 0 : v.intValue());
    }

    /** The refusal text for a creation at the limit (fits the client's 127-byte FatalError text). */
    public static String characterLimitMessage(int have, int max) {
        return "Character limit reached: this account has " + have + " of " + max
                + " characters. Choose one of them in the launcher.";
    }

    /** Hex SHA-256(salt || UTF-8 password). */
    public static String hashPassword(byte[] salt, String plain) {
        MessageDigest md = digest("SHA-256");
        md.update(salt);
        md.update(utf8(plain));
        return bytesToHex(md.digest());
    }

    /** The wire SECRET: 40 upper-case hex characters of SHA-1(password) (same value as Handshake.secretFromPassword). */
    public static String secretFromPassword(String plain) {
        return bytesToHex(digest("SHA-1").digest(utf8(plain))).toUpperCase();
    }

    static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }

    private static MessageDigest digest(String alg) {
        try {
            return MessageDigest.getInstance(alg);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(alg + " missing", e);
        }
    }

    private static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        s = s.trim();
        return s.length() == 0 ? null : s;
    }

    private static int parseInt(String s, int dflt) {
        if (s == null) {
            return dflt;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    private static long crc(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return c.getValue();
    }

    static byte[] readFileBytes(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream((int) Math.max(256, f.length()));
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

    static String bytesToHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (int i = 0; i < b.length; i++) {
            sb.append(Character.forDigit((b[i] >> 4) & 0xF, 16)).append(Character.forDigit(b[i] & 0xF, 16));
        }
        return sb.toString();
    }

    static byte[] hexToBytes(String hex) {
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
