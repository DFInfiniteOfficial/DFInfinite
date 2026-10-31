package dfhost.dbgate;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Method;

/**
 * [persistence audit 2026-10-22, notes/persistence_audit.md] Crash-safe file replacement for the DB gate.
 *
 * Before: table files and the compacted storage journal were replaced with {@code target.delete(); tmp.renameTo(target)}.
 * A kill or power cut between the two calls left NO {@code <table>.tsv} (the table then reads as empty at the next start -
 * for login_characters that orphans every character) or no {@code objects.dat} (= an empty world). A backup taken in that
 * instant missed the file too.
 *
 * Now: the temp file is fsynced, then moved over the target in one step ({@code Files.move(ATOMIC_MOVE, REPLACE_EXISTING)}
 * through reflection, because the host compiles against the Java 6 rt.jar and runs on Java 8; the plain fallback is the old
 * delete + rename). {@link #recover} repairs the one state the fallback can still leave: target missing, complete temp file
 * present (the temp file is always closed and synced before the target is touched), and drops a stale temp file next to an
 * existing target (a crash while the temp file was being written; the target is the valid copy).
 *
 * {@code -Ddbgate.fsync=false} turns every fsync off (tests on slow disks); default on.
 */
public final class AtomicFiles {
    private AtomicFiles() { }

    public static final boolean FSYNC = !"false".equalsIgnoreCase(System.getProperty("dbgate.fsync", "true"));

    /** fsync a stream's file before it is closed (no-op when dbgate.fsync=false). */
    public static void sync(FileOutputStream out) {
        if (!FSYNC) return;
        try { out.getFD().sync(); } catch (IOException e) { System.err.println("dbgate: fsync failed: " + e); }
    }

    /** Move a finished (closed) temp file over the target, atomically when the runtime can. */
    public static void replace(File tmp, File target) throws IOException {
        if (!atomicMove(tmp, target)) {
            if (target.exists() && !target.delete()) throw new IOException("cannot replace " + target);
            if (!tmp.renameTo(target)) throw new IOException("cannot rename " + tmp + " -> " + target);
        }
        syncDir(target.getAbsoluteFile().getParentFile());
    }

    private static volatile boolean dirSyncUnsupported = false;

    /**
     * [audit-3 W1-A] fsync the directory after a move, so the rename itself survives a power cut (Linux/ext4: without it the
     * directory entry can still point at the old inode after a crash). Java has no API for it except opening the directory as a
     * FileChannel (works on Linux; Windows refuses to open a directory - there NTFS journals the rename, nothing to do). Through
     * reflection: the host compiles against the Java 6 rt.jar.
     */
    public static void syncDir(File dir) {
        if (!FSYNC || dirSyncUnsupported || dir == null) return;
        if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")) {
            dirSyncUnsupported = true;
            return;
        }
        Object ch = null;
        try {
            Class<?> path = Class.forName("java.nio.file.Path");
            Class<?> openOpt = Class.forName("java.nio.file.OpenOption");
            Class<?> std = Class.forName("java.nio.file.StandardOpenOption");
            Class<?> fc = Class.forName("java.nio.channels.FileChannel");
            Object opts = Array.newInstance(openOpt, 1);
            Array.set(opts, 0, std.getField("READ").get(null));
            ch = fc.getMethod("open", path, opts.getClass()).invoke(null, File.class.getMethod("toPath").invoke(dir), opts);
            fc.getMethod("force", boolean.class).invoke(ch, true);
        } catch (ClassNotFoundException e) {
            dirSyncUnsupported = true;
        } catch (NoSuchMethodException e) {
            dirSyncUnsupported = true;
        } catch (Exception e) {
            // some file systems refuse fsync on a directory; the move itself succeeded
        } finally {
            if (ch != null) {
                try { ((java.io.Closeable) ch).close(); } catch (IOException ignored) { }
            }
        }
    }

    /**
     * Start-up repair of {@code target} / {@code target.tmp}. Returns a log line when something was done, else null.
     */
    public static String recover(File target) {
        File tmp = new File(target.getPath() + ".tmp");
        if (!tmp.isFile()) return null;
        if (!target.exists()) {
            if (tmp.renameTo(target)) { syncDir(target.getAbsoluteFile().getParentFile()); return "recovered " + target.getName() + " from its complete .tmp (crash between delete and rename)"; }
            return "could not recover " + target.getName() + " from " + tmp.getName();
        }
        File keep = new File(target.getPath() + ".tmp.stale-" + System.currentTimeMillis());
        if (tmp.renameTo(keep)) return "set aside a stale " + tmp.getName() + " (crash while it was written; " + target.getName() + " is the valid copy) -> " + keep.getName();
        return null;
    }

    private static volatile boolean nioMissing = false;

    private static boolean atomicMove(File tmp, File target) {
        if (nioMissing) return false;
        try {
            Class<?> files = Class.forName("java.nio.file.Files");
            Class<?> path = Class.forName("java.nio.file.Path");
            Class<?> copyOpt = Class.forName("java.nio.file.CopyOption");
            Class<?> std = Class.forName("java.nio.file.StandardCopyOption");
            Method toPath = File.class.getMethod("toPath");
            Object opts = Array.newInstance(copyOpt, 2);
            Array.set(opts, 0, std.getField("REPLACE_EXISTING").get(null));
            Array.set(opts, 1, std.getField("ATOMIC_MOVE").get(null));
            Method move = files.getMethod("move", path, path, opts.getClass());
            move.invoke(null, toPath.invoke(tmp), toPath.invoke(target), opts);
            return true;
        } catch (ClassNotFoundException e) {
            nioMissing = true;
            return false;
        } catch (NoSuchMethodException e) {
            nioMissing = true;
            return false;
        } catch (Exception e) {
            // e.g. AtomicMoveNotSupportedException on an odd file system: fall back to delete + rename
            System.err.println("dbgate: atomic move " + tmp + " -> " + target + " failed (" + e + "), plain rename");
            return false;
        }
    }
}
