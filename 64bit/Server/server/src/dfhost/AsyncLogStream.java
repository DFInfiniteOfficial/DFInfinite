package dfhost;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * [performance 2026-10-24, Source/notes/performance.md] Log output without disk writes on the caller's thread.
 *
 * The hosts log with PrintStreams in autoflush mode: every println was one or two write() system calls on the thread that
 * logged, i.e. on the game tick thread (GL/AI/gld) and on every client reader thread of the Frontend, under a lock shared by
 * all of them. This stream collects the bytes of a line in a small buffer and hands the finished line (flush() = end of a
 * println with autoflush) to ONE background thread that writes it to the real file. Same bytes, same order, same file.
 * The line's text and timestamp are made by the caller exactly as before; only the write() moves to the writer thread.
 *
 * Safety:
 *  - bounded queue: if the disk cannot keep up the logging thread waits (= the old synchronous behaviour), nothing is dropped;
 *  - a JVM shutdown hook writes everything still queued (System.exit, SIGTERM, end of main) - max dfhost.log.drainMs (3000);
 *  - only a hard kill (SIGKILL / crash of the JVM itself) can lose the last few milliseconds of lines.
 * Switch: -Ddfhost.log.async=false restores the old synchronous streams everywhere ({@link #enabled()}).
 */
public final class AsyncLogStream extends OutputStream {
    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.log.async", "true"));
    private static final long DRAIN_MS = Long.getLong("dfhost.log.drainMs", 3000L);
    private static final int QUEUE_CHUNKS = Integer.getInteger("dfhost.log.queue", 16384);
    private static final List<AsyncLogStream> ALL = new ArrayList<AsyncLogStream>();
    private static boolean hookInstalled;

    private final OutputStream target;
    private final String name;
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<byte[]>(QUEUE_CHUNKS);
    private final Thread writer;
    private byte[] buf = new byte[512];
    private int len;
    private final AtomicInteger pending = new AtomicInteger();   // chunks queued or being written
    private volatile long written, chunks, waits;
    private volatile IOException lastError;

    public static boolean enabled() {
        return ENABLED;
    }

    /** A PrintStream (autoflush, given encoding) on {@code out}, asynchronous if enabled, else the plain old stream. */
    public static PrintStream printStream(OutputStream out, String name, String encoding) throws IOException {
        if (!ENABLED) return new PrintStream(out, true, encoding);
        return new PrintStream(new AsyncLogStream(out, name), true, encoding);
    }

    /** Same, platform encoding (as System.out / new PrintStream(stream, true)). */
    public static PrintStream printStream(OutputStream out, String name) {
        if (!ENABLED) return new PrintStream(out, true);
        return new PrintStream(new AsyncLogStream(out, name), true);
    }

    /**
     * Replaces System.out with an asynchronous stream on the same file descriptor (the console log the stack scripts redirect
     * stdout into). Game code that prints to System.out then no longer waits for the disk either. Idempotent; no-op when off.
     * -Ddfhost.log.asyncStdout=false keeps the JVM's own System.out.
     */
    public static synchronized void installStdout() {
        if (!ENABLED || "false".equalsIgnoreCase(System.getProperty("dfhost.log.asyncStdout", "true"))) return;
        if (System.out != null && System.out.getClass() == AsyncPrintStream.class) return;
        System.out.flush();
        String enc = System.getProperty("sun.stdout.encoding");
        PrintStream ps;
        try {
            ps = enc != null ? new AsyncPrintStream(new AsyncLogStream(new FileOutputStream(FileDescriptor.out), "stdout"), enc)
                    : new AsyncPrintStream(new AsyncLogStream(new FileOutputStream(FileDescriptor.out), "stdout"));
        } catch (java.io.UnsupportedEncodingException e) {
            ps = new AsyncPrintStream(new AsyncLogStream(new FileOutputStream(FileDescriptor.out), "stdout"));
        }
        System.setOut(ps);
    }

    /** Marker class so installStdout() is idempotent. */
    static final class AsyncPrintStream extends PrintStream {
        AsyncPrintStream(OutputStream o) { super(o, true); }
        AsyncPrintStream(OutputStream o, String enc) throws java.io.UnsupportedEncodingException { super(o, true, enc); }
    }

    public AsyncLogStream(OutputStream target, String name) {
        this.target = new java.io.BufferedOutputStream(target, 65536);   // the writer thread coalesces queued lines into few writes
        this.name = name;
        this.writer = new Thread("dfhost-log-" + name) {
            public void run() { writeLoop(); }
        };
        writer.setDaemon(true);
        writer.start();
        synchronized (AsyncLogStream.class) {
            ALL.add(this);
            if (!hookInstalled) {
                hookInstalled = true;
                Runtime.getRuntime().addShutdownHook(new Thread("dfhost-log-drain") {
                    public void run() { drainAll(DRAIN_MS); }
                });
            }
        }
    }

    // ------------------------------------------------------------------ caller side (any thread)

    public synchronized void write(int b) {
        if (len == buf.length) grow(1);
        buf[len++] = (byte) b;
    }

    public synchronized void write(byte[] b, int off, int n) {
        if (len + n > buf.length) grow(n);
        System.arraycopy(b, off, buf, len, n);
        len += n;
    }

    private void grow(int extra) {
        int cap = buf.length;
        while (cap < len + extra) cap *= 2;
        byte[] nb = new byte[cap];
        System.arraycopy(buf, 0, nb, 0, len);
        buf = nb;
    }

    /** End of a println (autoflush): the line goes to the writer thread. */
    public synchronized void flush() {
        if (len == 0) return;
        byte[] chunk = new byte[len];
        System.arraycopy(buf, 0, chunk, 0, len);
        len = 0;
        if (buf.length > 65536) buf = new byte[512];   // one huge stack trace must not pin a big buffer forever
        pending.incrementAndGet();
        if (!queue.offer(chunk)) {
            waits++;
            try {
                queue.put(chunk);   // disk behind: wait like the synchronous stream did; never drop a line
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                pending.decrementAndGet();
                writeDirect(chunk);
            }
        }
    }

    public void close() {
        flush();
        drain(DRAIN_MS);
    }

    private void writeDirect(byte[] chunk) {
        synchronized (target) {
            try { target.write(chunk); target.flush(); } catch (IOException e) { lastError = e; }
        }
    }

    // ------------------------------------------------------------------ writer thread

    private void writeLoop() {
        byte[][] batch = new byte[256][];
        while (true) {
            byte[] first;
            try {
                first = queue.take();
            } catch (InterruptedException e) {
                continue;
            }
            int n = 0;
            try {
                batch[n++] = first;
                byte[] c;
                while (n < batch.length && (c = queue.poll()) != null) batch[n++] = c;
                synchronized (target) {
                    for (int i = 0; i < n; i++) {
                        target.write(batch[i]);
                        written += batch[i].length;
                        batch[i] = null;
                    }
                    if (queue.isEmpty()) target.flush();
                }
                chunks += n;
            } catch (IOException e) {
                lastError = e;   // disk full / closed: keep consuming so loggers never block on a dead writer
            } catch (Throwable t) {
                // never let the writer die
            } finally {
                for (int i = 0; i < n; i++) batch[i] = null;
                pending.addAndGet(-n);
            }
        }
    }

    /** Waits (max ms) until everything queued so far is on disk. */
    public boolean drain(long ms) {
        flush();
        long end = System.currentTimeMillis() + ms;
        while (pending.get() > 0 && System.currentTimeMillis() < end) {
            try { Thread.sleep(2); } catch (InterruptedException e) { break; }
        }
        synchronized (target) {
            try { target.flush(); } catch (IOException ignored) { }
        }
        return pending.get() == 0;
    }

    public static void drainAll(long ms) {
        try { if (System.out != null) System.out.flush(); } catch (Throwable ignored) { }
        List<AsyncLogStream> copy;
        synchronized (AsyncLogStream.class) { copy = new ArrayList<AsyncLogStream>(ALL); }
        long end = System.currentTimeMillis() + ms;
        for (AsyncLogStream s : copy) s.drain(Math.max(1, end - System.currentTimeMillis()));
    }

    /** One line for reports: bytes written, lines, how often a logger had to wait for the disk. */
    public static String report() {
        StringBuilder sb = new StringBuilder("async log:");
        synchronized (AsyncLogStream.class) {
            if (ALL.isEmpty()) return "async log: off";
            for (AsyncLogStream s : ALL) {
                sb.append(' ').append(s.name).append(' ').append(s.written / 1024).append(" KB/").append(s.chunks)
                        .append(" lines q=").append(s.queue.size()).append(" waits=").append(s.waits);
                if (s.lastError != null) sb.append(" err=").append(s.lastError);
            }
        }
        return sb.toString();
    }
}
