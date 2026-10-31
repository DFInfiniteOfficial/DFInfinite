package dfhost.webgate;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;

import dfhost.frontend.AccountStore;

/**
 * [delivery v2 2026-10-23, Source/notes/delivery_v2.md "Streaming"] The download gate of the web gate: every patch / content /
 * launcher file goes through here.
 *
 * <ul>
 * <li><b>Streaming</b>: a file (or one Range of it) is copied in 64 KB pieces straight from disk to the socket; nothing of a
 * file is ever held in memory (the old code did that too - the 2026-10-23 OOM was a connection LEAK, see below).</li>
 * <li><b>The leak (root cause of the 512m OutOfMemoryError, 2026-10-23 21:0x on the main gate)</b>: when a downloader goes away
 * in the middle of a fixed-length answer (a cancelled install, a launcher worker that drops its connection, a resumed pack),
 * JDK 8's com.sun.net.httpserver closes nothing: FixedLengthOutputStream.close() calls ExchangeImpl.close(), which returns at
 * once because the exchange is already marked closed, so the HttpConnection (socket + SSLEngine + its ~70 KB of TLS buffers)
 * stays in the server's allConnections / rspConnections sets FOREVER. Measured locally at -Xmx512m: 10 aborting downloaders
 * for 90 s left 3,935 such connections = 279 MB of live byte[]. Fix: {@link #abort} closes the socket AND removes the
 * connection from the server's sets (ServerImpl.closeConnection, by reflection; JDK 8 has no public way).</li>
 * <li><b>Limits</b>: at most {@code maxTotal} downloads at once (others: 503 + Retry-After, launchers wait and retry) and at
 * most {@code maxPerIp} per client address, so one install (8 workers) or one household cannot take every slot and the
 * HTTPS pool keeps threads for logins / the API.</li>
 * <li><b>Stalls</b>: a download that moved no byte for {@code stallSeconds} (a client that stopped reading but keeps the TCP
 * connection) is aborted by a sweeper thread, so it gives back its slot and pool thread.</li>
 * </ul>
 */
final class DownloadGate {

    static final int CHUNK = 64 * 1024;

    final int maxTotal, maxPerIp;
    final long stallMillis;
    private final Map<String, Integer> perIp = new HashMap<String, Integer>();
    private final List<Ticket> active = new ArrayList<Ticket>();
    private int total;
    final AtomicLong served = new AtomicLong(), busyTotal = new AtomicLong(), busyIp = new AtomicLong(),
            aborted = new AtomicLong(), stalled = new AtomicLong(), bytes = new AtomicLong();
    private final AccountStore.Log log;

    DownloadGate(int maxTotal, int maxPerIp, int stallSeconds, AccountStore.Log log) {
        this.maxTotal = Math.max(1, maxTotal);
        this.maxPerIp = Math.max(1, Math.min(maxPerIp, this.maxTotal));
        this.stallMillis = Math.max(10, stallSeconds) * 1000L;
        this.log = log;
        Thread t = new Thread(new Runnable() {
            public void run() {
                sweep();
            }
        }, "download-sweeper");
        t.setDaemon(true);
        t.start();
    }

    /** One running download. */
    final class Ticket {
        final String ip;
        final HttpExchange x;
        volatile long last = System.currentTimeMillis();
        volatile boolean done;

        Ticket(String ip, HttpExchange x) {
            this.ip = ip;
            this.x = x;
        }

        void release() {
            synchronized (DownloadGate.this) {
                if (done) {
                    return;
                }
                done = true;
                total--;
                Integer n = perIp.get(ip);
                if (n == null || n <= 1) {
                    perIp.remove(ip);
                } else {
                    perIp.put(ip, n - 1);
                }
                active.remove(this);
            }
        }
    }

    /** A slot for a download from {@code ip}, or null (answer 503 + Retry-After). */
    synchronized Ticket acquire(String ip, HttpExchange x) {
        if (total >= maxTotal) {
            busyTotal.incrementAndGet();
            return null;
        }
        Integer n = perIp.get(ip);
        if (n != null && n >= maxPerIp) {
            busyIp.incrementAndGet();
            return null;
        }
        total++;
        perIp.put(ip, n == null ? 1 : n + 1);
        Ticket t = new Ticket(ip, x);
        active.add(t);
        return t;
    }

    synchronized int running() {
        return total;
    }

    synchronized int clients() {
        return perIp.size();
    }

    String report() {
        return "downloads: running=" + running() + "/" + maxTotal + " clients=" + clients() + " perIp=" + maxPerIp + " served="
                + served + " busyTotal=" + busyTotal + " busyIp=" + busyIp + " aborted=" + aborted + " stalled=" + stalled
                + " MB=" + (bytes.get() >> 20);
    }

    /** 503 for a full gate (the launcher waits Retry-After seconds and asks again). */
    static void busy(HttpExchange x) throws IOException {
        byte[] b = "busy, retry".getBytes("UTF-8");
        x.getResponseHeaders().set("Retry-After", "3");
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        x.sendResponseHeaders(503, b.length);
        OutputStream o = x.getResponseBody();
        o.write(b);
        o.close();
    }

    /**
     * Streams {@code len} bytes of {@code f} from {@code start} (the headers are already sent). A failed write (the client went
     * away) or a stall abort ends the connection cleanly ({@link #abort}). Returns true when every byte went out.
     */
    boolean stream(HttpExchange x, File f, long start, long len, Ticket t) {
        OutputStream out = x.getResponseBody();
        RandomAccessFile raf = null;
        boolean ok = false;
        try {
            raf = new RandomAccessFile(f, "r");
            raf.seek(start);
            byte[] buf = new byte[CHUNK];
            long left = len;
            while (left > 0) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) {
                    break;            // the file shrank under us: the client sees a short answer and retries
                }
                out.write(buf, 0, n);
                left -= n;
                bytes.addAndGet(n);
                if (t != null) {
                    t.last = System.currentTimeMillis();
                }
            }
            ok = left == 0;
            if (ok) {
                out.close();      // normal end: the server may keep the connection for the next request (keep-alive)
                served.incrementAndGet();
            }
        } catch (IOException e) {
            ok = false;
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
        if (!ok) {
            aborted.incrementAndGet();
            abort(x);
        }
        return ok;
    }

    private void sweep() {
        while (true) {
            try {
                Thread.sleep(Math.min(15000L, stallMillis / 2));
            } catch (InterruptedException e) {
                return;
            }
            long now = System.currentTimeMillis();
            List<Ticket> stuck = new ArrayList<Ticket>();
            synchronized (this) {
                for (Ticket t : active) {
                    if (!t.done && now - t.last > stallMillis) {
                        stuck.add(t);
                    }
                }
            }
            for (Ticket t : stuck) {
                stalled.incrementAndGet();
                if (log != null) {
                    log.log("downloads: " + t.ip + " moved no byte for " + ((now - t.last) / 1000) + " s - connection closed");
                }
                abort(t.x);      // the blocked write fails, stream() returns, the slot is released by the caller
            }
        }
    }

    // ------------------------------------------------------------------ the JDK 8 connection leak

    private static volatile boolean reflectionBroken;

    /**
     * Ends the connection of {@code x} for good: closes its socket and removes it from the JDK server's connection sets
     * (ServerImpl.closeConnection). Without the second part the connection object, its SSLEngine and buffers stay referenced
     * forever. Falls back to closing the socket only when the JDK internals differ (another Java version).
     */
    static void abort(HttpExchange x) {
        Object impl = field(x, "impl");                       // HttpExchangeImpl / HttpsExchangeImpl -> ExchangeImpl
        Object conn = impl == null ? null : field(impl, "connection");
        Object server = null;
        if (impl != null) {
            try {
                Method m = impl.getClass().getDeclaredMethod("getServerImpl");
                m.setAccessible(true);
                server = m.invoke(impl);
            } catch (Throwable e) {
                server = null;
            }
        }
        boolean done = false;
        if (server != null && conn != null && !reflectionBroken) {
            try {
                Method cc = server.getClass().getDeclaredMethod("closeConnection", conn.getClass());
                cc.setAccessible(true);
                cc.invoke(server, conn);
                done = true;
            } catch (Throwable e) {
                reflectionBroken = true;
            }
        }
        if (!done) {
            try {
                if (conn != null) {
                    Method c = conn.getClass().getDeclaredMethod("close");
                    c.setAccessible(true);
                    c.invoke(conn);
                }
            } catch (Throwable e) {
                // nothing more we can do
            }
            try {
                x.close();
            } catch (Throwable e) {
                // ignore
            }
        }
    }

    static Object field(Object o, String name) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // try the superclass
            } catch (Throwable e) {
                return null;
            }
        }
        return null;
    }

    /** For the gate report: connections the JDK server still tracks (leak check), or -1 when unknown. */
    static int trackedConnections(Object httpServer) {
        Object srv = field(httpServer, "server");
        Object all = srv == null ? null : field(srv, "allConnections");
        return all instanceof java.util.Collection ? ((java.util.Collection<?>) all).size() : -1;
    }
}
