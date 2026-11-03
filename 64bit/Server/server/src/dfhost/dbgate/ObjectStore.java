package dfhost.dbgate;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The storage node (103) back end: persistence GUID (u64) -> serialized storage object (the nested proxy
 * encoding of a {@code dox} subclass, produced by ProxyCodec.encodeNested, so the object comes back with
 * its runtime class). Kept in memory in GUID order (unsigned) and in an append-only journal
 * {@code objects.dat}: records {@code u8 op (1 put, 2 delete), u64 guid, i32 length, bytes}. The journal
 * is compacted on open when it holds more dead records than live ones. Thread-safe.
 *
 * [persistence audit 2026-10-22, notes/persistence_audit.md] Crash safety:
 * <ul>
 * <li>replay validates every record (op 1/2, sane length) and stops at the first bad or incomplete one; the file is then
 *     TRUNCATED to the last good record before new records are appended (before, a torn tail record from a kill / power cut
 *     stayed in the file and the records appended after it were mis-parsed at the next start). The cut-off bytes are kept in
 *     {@code objects.dat.torn-<ms>}.</li>
 * <li>compaction writes {@code objects.dat.tmp}, fsyncs it and moves it over the journal atomically (AtomicFiles); a leftover
 *     tmp is repaired at open. Compaction also runs while the gate is up (after a batch) once the journal is more than
 *     16 MB and more than 4x the live data, so a short save-all interval cannot grow the file without bound.</li>
 * <li>{@link #flush()} (after every 513 batch) pushes the journal to the OS, so a killed gate loses nothing it answered; a
 *     daemon thread fsyncs a dirty journal once a second (power cut / OS crash window about 1 s; dbgate.fsync=false = off).</li>
 * </ul>
 *
 * [audit-3 W1-A 2026-10-27, L1-07 / L1-17] Batches are all-or-nothing and a journal write error can no longer leave a partial
 * record in the middle of the file. The on-disk format is unchanged.
 * <ul>
 * <li>{@link #put} / {@link #delete} change the map and stage the record in memory (with an undo entry); {@link #flush()}
 *     COMMITS: one write of the staged bytes at the end of the last committed record. On an IOException (disk full, I/O
 *     error) the file is cut back to the last committed offset ({@code setLength}), the map changes of the batch are undone
 *     and the IOException goes to the caller (the gate answers the batch's writes with cW=1). A gate killed between put and
 *     flush loses only that unanswered batch (as before).</li>
 * <li>If the cut back fails the store LATCHES failed: every put / delete / flush throws (no change) until a later call heals it
 *     (the file is again cut to the committed offset and reopened). Nothing is ever appended after unknown bytes.</li>
 * <li>{@link #put} refuses a record over MAX_RECORD (replay would stop there and drop every later record).</li>
 * <li>online compaction never fails a batch: on failure the temp file is removed and compaction backs off until the journal
 *     has doubled or 10 minutes passed.</li>
 * <li>replay of a journal with a bad record in the MIDDLE (left by the pre-W1-A buffered writer after a disk-full: partial
 *     buffer copy, full copy, later records) re-synchronises: it looks for the first offset after the bad record from which
 *     whole valid records run exactly to the end of the file and keeps them; only the bytes between are set aside (torn file).
 *     A torn TAIL (kill / power cut) is cut off as before.</li>
 * </ul>
 */
public final class ObjectStore {

    private static final Comparator<Long> UNSIGNED = new Comparator<Long>() {
        public int compare(Long a, Long b) {
            long x = a ^ Long.MIN_VALUE, y = b ^ Long.MIN_VALUE;
            return x < y ? -1 : (x == y ? 0 : 1);
        }
    };

    static final int MAX_RECORD = 64 << 20;
    static final long ONLINE_COMPACT_MIN_BYTES = Long.getLong("dbgate.compactMinBytes", 16L << 20);
    /** [W1-A] after a failed online compaction: next try once the journal doubled, or after this many ms. */
    static final long COMPACT_BACKOFF_MS = Long.getLong("dbgate.compactBackoffMs", 10L * 60 * 1000);
    /** [W1-A] the mid-journal re-sync reads the rest of the file into memory; larger tails are only cut (as before). */
    private static final long RESYNC_MAX_BYTES = 512L << 20;

    /** Where the store reports what it repaired / why a batch failed (DbGateHost sets its own log). */
    public interface Log {
        void log(String line);
    }

    private final File file;
    private final TreeMap<Long, byte[]> map = new TreeMap<Long, byte[]>(UNSIGNED);
    private FileOutputStream journalFile;   // append-only, unbuffered: one write per committed batch
    private OutputStream journal;           // journalFile, or a fault-injection wrapper in tests
    private long records;
    private long fileBytes;                 // == committed journal length
    private boolean dirty;
    private final List<String> notes = new ArrayList<String>();
    public volatile long reads, writes, deletes, rangeQueries, compactions, syncs;
    /** [W1-A] commits that failed (batch rolled back), online compactions that failed, heals of a latched store. */
    public volatile long commitFailures, compactFailures, heals;

    // [W1-A] the open batch: staged journal bytes + undo log (guid, previous value or null)
    private final ByteArrayOutputStream staged = new ByteArrayOutputStream();
    private final DataOutputStream stagedOut = new DataOutputStream(staged);
    private final List<Long> undoGuid = new ArrayList<Long>();
    private final List<byte[]> undoValue = new ArrayList<byte[]>();
    /** non-null = latched failed (why); every write throws until {@link #heal()} succeeds. */
    private String failure;
    private boolean closed;
    private long compactRetryBytes = 0, compactRetryAt = 0;
    private volatile Log log;
    private long faultAfter = -1;   // tests: the journal write fails after this many more bytes (-1 = off)

    public ObjectStore(File file) throws IOException {
        this.file = file;
        if (file.getParentFile() != null) {
            file.getParentFile().mkdirs();
        }
        String r = AtomicFiles.recover(file);
        if (r != null) {
            note(r);
        }
        boolean resynced = false;
        if (file.isFile()) {
            resynced = replay();
        }
        if (resynced || (records > 64 && records > 2L * map.size())) {
            try {
                compact();
            } catch (IOException e) {
                // [W1-A] a failed open-time compaction no longer stops the gate: the journal is still valid as it is
                new File(file.getPath() + ".tmp").delete();
                note("compaction at open failed (" + e + "); the journal is used as it is");
            }
        }
        openJournal();
        if (AtomicFiles.FSYNC) {
            Thread t = new Thread(new Runnable() {
                public void run() {
                    while (true) {
                        try {
                            Thread.sleep(1000);
                            syncIfDirty();
                        } catch (InterruptedException e) {
                            return;
                        } catch (Throwable e) {
                            say("dbgate storage: sync: " + e);
                        }
                    }
                }
            }, "dbgate-storage-sync");
            t.setDaemon(true);
            t.start();
        }
    }

    public void setLog(Log l) {
        log = l;
    }

    private void say(String s) {
        Log l = log;
        if (l != null) {
            l.log(s);
        } else {
            System.err.println(s);
        }
    }

    private void note(String s) {
        notes.add(s);
        System.err.println("dbgate storage: " + s);
    }

    /** What the open repaired (empty when nothing); DbGateHost logs it. */
    public synchronized List<String> startupNotes() {
        return new ArrayList<String>(notes);
    }

    private void openJournal() throws IOException {
        journalFile = new FileOutputStream(file, true);
        journal = journalFile;
        fileBytes = file.length();
    }

    private void closeJournalQuietly() {
        if (journalFile != null) {
            try {
                journalFile.close();
            } catch (IOException ignored) {
                // closing after an error
            }
        }
        journalFile = null;
        journal = null;
    }

    private synchronized void syncIfDirty() throws IOException {
        if (!dirty || journalFile == null) {
            return;
        }
        journalFile.getFD().sync();
        dirty = false;
        syncs++;
    }

    /** @return true when a bad record in the middle was skipped (the journal then needs a rewrite). */
    private boolean replay() throws IOException {
        long total = file.length(), good = 0, lastStart = -1;
        String bad = null;
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 65536));
        try {
            while (good < total) {
                if (total - good < 13) {
                    bad = "incomplete record header";
                    break;
                }
                int op = in.readUnsignedByte();
                long g = in.readLong();
                int len = in.readInt();
                if ((op != 1 && op != 2) || len < -1 || len > MAX_RECORD || (op == 1 && len < 0)) {
                    bad = "invalid record (op " + op + ", length " + len + ")";
                    break;
                }
                byte[] b = null;
                if (len >= 0) {
                    if (total - good - 13 < len) {
                        bad = "incomplete record body (" + len + " bytes announced)";
                        break;
                    }
                    b = new byte[len];
                    in.readFully(b);
                }
                lastStart = good;
                good += 13 + Math.max(len, 0);
                records++;
                if (op == 1) {
                    map.put(g, b);
                } else {
                    map.remove(g);
                }
            }
        } catch (EOFException e) {
            bad = "unexpected end of file";
        } finally {
            in.close();
        }
        if (bad != null) {
            if (resync(lastStart >= 0 ? lastStart : good, good, total, bad)) {
                return true;
            }
            cutTail(good, total, bad);
        }
        return false;
    }

    /**
     * [W1-A L1-17] A bad record followed by more data: find the first offset after {@code from} (the start of the last record
     * that parsed - after a pre-W1-A disk-full that record is the one whose body ran from the partial buffer copy into the full
     * copy, so its good copy starts after it) from which whole valid records run exactly to the end of the file, apply them in
     * order (they overwrite what the parse before took from the damaged part), set the bytes in between aside. False = no such
     * chain (a torn tail: cut as before).
     */
    private boolean resync(long from, long good, long total, String why) throws IOException {
        long rest = total - from;
        if (total - good < 13 || rest > RESYNC_MAX_BYTES) {
            return false;
        }
        byte[] buf = new byte[(int) rest];
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            raf.seek(from);
            raf.readFully(buf);
        } finally {
            raf.close();
        }
        for (int off = 1; off + 13 <= buf.length; off++) {
            int op = buf[off] & 0xff;
            if (op != 1 && op != 2) {
                continue;
            }
            int n = chain(buf, off);
            if (n <= 0 || !plausible(buf, off, n)) {
                continue;
            }
            File torn = new File(file.getPath() + ".torn-" + System.currentTimeMillis());
            FileOutputStream out = new FileOutputStream(torn);
            try {
                out.write(buf, 0, off);
            } finally {
                out.close();
            }
            for (int p = off; p < buf.length;) {
                int o = buf[p] & 0xff;
                long g = getLong(buf, p + 1);
                int len = getInt(buf, p + 9);
                p += 13;
                if (o == 1) {
                    byte[] b = new byte[len];
                    System.arraycopy(buf, p, b, 0, len);
                    map.put(g, b);
                    p += len;
                } else {
                    map.remove(g);
                }
                records++;
            }
            note("journal " + file.getName() + ": " + why + " at byte " + good + " of " + total + "; " + n
                    + " later record(s) from byte " + (from + off) + " kept (re-synchronised), the " + off
                    + " bytes from byte " + from + " saved as " + torn.getName() + "; journal rewritten");
            return true;
        }
        return false;
    }

    /** Number of whole valid records from off that end exactly at the end of buf, or 0. */
    private static int chain(byte[] buf, int off) {
        int n = 0, p = off;
        while (p < buf.length) {
            if (buf.length - p < 13) {
                return 0;
            }
            int op = buf[p] & 0xff;
            int len = getInt(buf, p + 9);
            if ((op != 1 && op != 2) || len < -1 || len > MAX_RECORD || (op == 1 && len < 0) || (op == 2 && len != -1)) {
                return 0;
            }
            p += 13 + Math.max(len, 0);
            if (p > buf.length) {
                return 0;
            }
            n++;
        }
        return n;
    }

    /** A one-record chain could be chance: accept it only as an update of an object the good part already holds. */
    private boolean plausible(byte[] buf, int off, int n) {
        if (n >= 2) {
            return true;
        }
        return (buf[off] & 0xff) == 1 && getInt(buf, off + 9) >= 16 && map.containsKey(getLong(buf, off + 1));
    }

    private static int getInt(byte[] b, int p) {
        return ((b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff);
    }

    private static long getLong(byte[] b, int p) {
        return ((long) getInt(b, p) << 32) | (getInt(b, p + 4) & 0xffffffffL);
    }

    /** Keep the bytes after the last good record aside and truncate the journal there. */
    private void cutTail(long good, long total, String why) throws IOException {
        File torn = new File(file.getPath() + ".torn-" + System.currentTimeMillis());
        RandomAccessFile raf = new RandomAccessFile(file, "rw");
        try {
            FileOutputStream out = new FileOutputStream(torn);
            try {
                raf.seek(good);
                byte[] buf = new byte[65536];
                int n;
                while ((n = raf.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
            raf.setLength(good);
            raf.getFD().sync();
        } finally {
            raf.close();
        }
        note("journal " + file.getName() + ": " + why + " at byte " + good + " of " + total + "; truncated to the last good record ("
                + records + " records kept), cut bytes saved as " + torn.getName());
    }

    private void compact() throws IOException {
        File tmp = new File(file.getPath() + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(fos, 65536));
        try {
            for (Map.Entry<Long, byte[]> e : map.entrySet()) {
                write(out, 1, e.getKey(), e.getValue());
            }
            out.flush();
            AtomicFiles.sync(fos);
        } finally {
            out.close();
        }
        AtomicFiles.replace(tmp, file);
        records = map.size();
        compactions++;
    }

    /**
     * After a committed batch: compact a journal that is mostly dead records (journal closed, rewritten, reopened). Never
     * throws: [W1-A] a failure removes the temp file and backs off (the committed journal is untouched by a failed attempt).
     */
    private void maybeCompactOnline() {
        if (fileBytes < ONLINE_COMPACT_MIN_BYTES) {
            return;
        }
        if (compactRetryAt != 0 && fileBytes < compactRetryBytes && System.currentTimeMillis() < compactRetryAt) {
            return;
        }
        long live = 0;
        for (byte[] b : map.values()) {
            live += 13 + b.length;
        }
        if (fileBytes < 4L * Math.max(live, 1L)) {
            return;
        }
        long before = fileBytes;
        closeJournalQuietly();
        String err = null;
        try {
            compact();
            compactRetryAt = 0;
        } catch (Throwable e) {
            err = String.valueOf(e);
            compactFailures++;
            compactRetryBytes = before * 2;
            compactRetryAt = System.currentTimeMillis() + COMPACT_BACKOFF_MS;
            File tmp = new File(file.getPath() + ".tmp");
            if (!file.exists() && tmp.isFile()) {
                // the plain-rename fallback deleted the journal and could not rename: the complete tmp IS the journal now
                if (!tmp.renameTo(file)) {
                    failure = "online compaction lost " + file.getName() + " and could not rename " + tmp.getName() + " back: " + e;
                    say("dbgate storage: FAILED " + failure);
                    return;
                }
            } else {
                tmp.delete();
            }
        }
        if (!file.isFile()) {
            failure = "journal " + file.getName() + " missing after compaction";
            say("dbgate storage: FAILED " + failure);
            return;
        }
        fileBytes = file.length();   // the journal now on disk (compacted, or the old one) is the committed state
        try {
            openJournal();
        } catch (IOException e) {
            failure = "cannot reopen " + file.getName() + " after compaction: " + e;
            say("dbgate storage: FAILED " + failure);
            return;
        }
        dirty = false;
        if (err == null) {
            say("dbgate storage: compacted " + file.getName() + " " + before + " -> " + fileBytes + " bytes (" + records + " objects)");
        } else {
            say("dbgate storage: online compaction of " + file.getName() + " FAILED (" + err + "); temp file removed, journal kept ("
                    + fileBytes + " bytes); next try at " + compactRetryBytes + " bytes or in " + COMPACT_BACKOFF_MS / 1000 + " s");
        }
    }

    private static void write(DataOutputStream out, int op, long guid, byte[] b) throws IOException {
        out.writeByte(op);
        out.writeLong(guid);
        if (b == null) {
            out.writeInt(-1);
        } else {
            out.writeInt(b.length);
            out.write(b);
        }
    }

    public synchronized byte[] get(long guid) {
        reads++;
        return map.get(guid);
    }

    /** Stages a write (part of the open batch until {@link #flush()} commits it). */
    public synchronized void put(long guid, byte[] data) throws IOException {
        writable();
        if (data == null) {
            throw new IOException("put of guid " + guid + " without data");
        }
        if (data.length > MAX_RECORD) {
            throw new IOException("record for guid " + guid + " is " + data.length + " bytes, over the " + MAX_RECORD + " limit");
        }
        writes++;
        byte[] prev = map.put(guid, data);
        undoGuid.add(guid);
        undoValue.add(prev);
        write(stagedOut, 1, guid, data);
        records++;
    }

    /** @return true if the object existed. Staged like {@link #put}. */
    public synchronized boolean delete(long guid) throws IOException {
        writable();
        deletes++;
        byte[] prev = map.remove(guid);
        if (prev != null) {
            undoGuid.add(guid);
            undoValue.add(prev);
            write(stagedOut, 2, guid, null);
            records++;
        }
        return prev != null;
    }

    private void writable() throws IOException {
        if (closed) {
            throw new IOException("store " + file.getName() + " is closed");
        }
        if (failure != null && !heal()) {
            throw new IOException("store " + file.getName() + " failed: " + failure);
        }
    }

    /** Latched store: cut the journal back to the committed length and reopen it. */
    private boolean heal() {
        if (staged.size() > 0) {
            return false;   // cannot happen (a latched store stages nothing), but never cut under an open batch
        }
        if (!file.isFile() || file.length() < fileBytes) {
            return false;   // the journal is shorter than what was committed: someone else changed it, stay failed
        }
        try {
            closeJournalQuietly();
            truncate(fileBytes);
            openJournal();
        } catch (IOException e) {
            closeJournalQuietly();
            return false;
        }
        say("dbgate storage: recovered from \"" + failure + "\": journal cut to the committed " + fileBytes + " bytes and reopened");
        failure = null;
        heals++;
        return true;
    }

    private void truncate(long len) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(file, "rw");
        try {
            if (raf.length() != len) {
                raf.setLength(len);
            }
            if (AtomicFiles.FSYNC) {
                raf.getFD().sync();
            }
        } finally {
            raf.close();
        }
    }

    /** Stored GUIDs g with first &lt;= g &lt;= lastInclusive (unsigned order). */
    public synchronized List<Long> range(long first, long lastInclusive) {
        rangeQueries++;
        List<Long> out = new ArrayList<Long>();
        if (UNSIGNED.compare(first, lastInclusive) > 0) {
            return out;
        }
        SortedMap<Long, byte[]> sub = lastInclusive == -1L ? map.tailMap(first) : map.subMap(first, lastInclusive + 1);
        out.addAll(sub.keySet());
        return out;
    }

    public synchronized int size() {
        return map.size();
    }

    /** Null when healthy, else why the store refuses writes. */
    public synchronized String failure() {
        return failure;
    }

    /** Puts / deletes staged since the last commit. */
    public synchronized int stagedOps() {
        return undoGuid.size();
    }

    /**
     * After every 513 batch: COMMIT the staged records to the journal (to the OS; a killed gate keeps them), then compact if
     * mostly dead. On an IOException the batch is rolled back (map and file as before the batch) and the exception rethrown.
     */
    public synchronized void flush() throws IOException {
        if (closed) {
            if (staged.size() > 0) {
                rollback(new IOException("closed"));
                throw new IOException("store " + file.getName() + " is closed");
            }
            return;
        }
        if (failure != null && !heal()) {
            if (staged.size() > 0) {
                rollback(new IOException(failure));
            }
            throw new IOException("store " + file.getName() + " failed: " + failure);
        }
        if (staged.size() > 0) {
            byte[] b = staged.toByteArray();
            try {
                writeJournal(b);
            } catch (IOException e) {
                rollback(e);
                throw e;
            } catch (RuntimeException e) {
                rollback(new IOException(String.valueOf(e)));
                throw new IOException("journal write failed: " + e, e);
            }
            fileBytes += b.length;
            staged.reset();
            undoGuid.clear();
            undoValue.clear();
            dirty = true;
        }
        maybeCompactOnline();
    }

    private void writeJournal(byte[] b) throws IOException {
        if (journal == null) {
            throw new IOException("journal " + file.getName() + " is not open");
        }
        if (faultAfter >= 0) {
            int n = (int) Math.min(b.length, faultAfter);
            journal.write(b, 0, n);
            faultAfter -= n;
            if (n < b.length) {
                throw new IOException("No space left on device (injected after " + n + " of " + b.length + " bytes)");
            }
            return;
        }
        journal.write(b);
    }

    /**
     * [security pass 2 2026-11-01, SEC-07] Drops the open (not yet flushed) batch: the map changes are undone and nothing of it
     * reaches the journal. Used by DbGateHost for an all-or-nothing request with a failed op.
     */
    public synchronized void abort() {
        int n = undoGuid.size();
        for (int i = n - 1; i >= 0; i--) {
            byte[] prev = undoValue.get(i);
            if (prev == null) {
                map.remove(undoGuid.get(i));
            } else {
                map.put(undoGuid.get(i), prev);
            }
        }
        records -= n;
        staged.reset();
        undoGuid.clear();
        undoValue.clear();
    }

    /** Undo the open batch in memory and cut whatever reached the file; a failed cut latches the store. */
    private void rollback(IOException cause) {
        commitFailures++;
        int n = undoGuid.size();
        for (int i = n - 1; i >= 0; i--) {
            byte[] prev = undoValue.get(i);
            if (prev == null) {
                map.remove(undoGuid.get(i));
            } else {
                map.put(undoGuid.get(i), prev);
            }
        }
        records -= n;
        staged.reset();
        undoGuid.clear();
        undoValue.clear();
        if (closed) {
            return;
        }
        try {
            closeJournalQuietly();
            if (!file.isFile() || file.length() < fileBytes) {
                throw new IOException("journal shorter than the committed " + fileBytes + " bytes");
            }
            truncate(fileBytes);
            openJournal();
            say("dbgate storage: batch of " + n + " op(s) NOT stored (" + cause + "); rolled back, journal kept at " + fileBytes + " bytes");
        } catch (IOException e) {
            closeJournalQuietly();
            failure = "journal write failed (" + cause + ") and the cut back to " + fileBytes + " bytes failed (" + e + ")";
            say("dbgate storage: FAILED " + failure + " - writes refused until it heals");
        }
    }

    /** Tests: the next journal writes fail after {@code bytes} more bytes reached the file (-1 = off). */
    synchronized void injectFault(long bytes) {
        faultAfter = bytes;
    }

    /** Tests: committed journal length. */
    synchronized long committedBytes() {
        return fileBytes;
    }

    /** Commits what is staged, fsyncs and closes; later writes are refused. */
    public synchronized void close() throws IOException {
        if (closed) {
            return;
        }
        IOException err = null;
        try {
            if (staged.size() > 0 || failure != null) {
                flush();
            }
        } catch (IOException e) {
            err = e;
        }
        closed = true;
        if (journalFile != null) {
            try {
                if (dirty && AtomicFiles.FSYNC) {
                    journalFile.getFD().sync();
                    dirty = false;
                }
            } catch (IOException e) {
                if (err == null) {
                    err = e;
                }
            }
            closeJournalQuietly();
        }
        if (err != null) {
            throw err;
        }
    }
}
