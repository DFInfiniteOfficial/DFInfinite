package dfhost.cluster;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * One TCP link between two of our own node hosts. Framing is deliberately trivial (this is not the
 * client wire protocol): per record u16 proxyId, u8 flags, i64 src GUID, i64 dst GUID, u32 payloadLen,
 * payload. Payload bytes are produced by dfhost.proxy.ProxyCodec, so a record is a game message.
 * A link either listens (server side) or connects (client side); both ends are symmetric afterwards.
 */
public final class NodeLink implements Runnable {
    public static final class Frame {
        public final int proxyId; public final int flags; public final long src; public final long dst; public final byte[] payload;
        public Frame(int proxyId, int flags, long src, long dst, byte[] payload) { this.proxyId = proxyId; this.flags = flags; this.src = src; this.dst = dst; this.payload = payload; }
    }

    public interface Listener { void onFrame(NodeLink link, Frame f); void onState(NodeLink link, String state); }

    private final String name;
    private final int listenPort;        // >0: accept one peer on this port
    private final String connectHost;    // non-null: connect to this peer
    private final int connectPort;
    private final Listener listener;
    private final LinkedBlockingQueue<Frame> outbox = new LinkedBlockingQueue<Frame>();
    /**
     * [audit3 W1-E 2026-10-27, L1-40] The outbox was unbounded: a peer that stops reading (a hung GL) grew the sender's heap with
     * every frame. Now at most dfhost.nodeLink.maxQueueFrames (1,000,000) frames / dfhost.nodeLink.maxQueueBytes (256 MB) are
     * queued; beyond that the OLDEST frames are dropped and counted (a stale position is worth less than a fresh one), with a
     * log line at 10k / 100k / 1M queued frames and on every 10,000th drop. Links to the DB / storage gates (node103 / node104)
     * are never trimmed (saves must not vanish), only reported. 0 = no limit.
     */
    static final int MAX_FRAMES = Integer.getInteger("dfhost.nodeLink.maxQueueFrames", 1000000).intValue();
    static final long MAX_BYTES = Long.getLong("dfhost.nodeLink.maxQueueBytes", 256L << 20).longValue();
    private final java.util.concurrent.atomic.AtomicLong queuedBytes = new java.util.concurrent.atomic.AtomicLong();
    public volatile long framesDropped = 0;
    private volatile int warnedLevel = 0;
    private final boolean neverDrop;
    private volatile Socket socket;
    private volatile boolean closed = false;
    public volatile long framesIn = 0, framesOut = 0, bytesIn = 0, bytesOut = 0;

    public static NodeLink listen(String name, int port, Listener l) { return new NodeLink(name, port, null, 0, l); }
    public static NodeLink connect(String name, String host, int port, Listener l) { return new NodeLink(name, 0, host, port, l); }

    private NodeLink(String name, int listenPort, String connectHost, int connectPort, Listener l) {
        this.name = name; this.listenPort = listenPort; this.connectHost = connectHost; this.connectPort = connectPort; this.listener = l;
        this.neverDrop = "node103".equals(name) || "node104".equals(name);
        Thread t = new Thread(this, "nodelink-" + name); t.setDaemon(true); t.start();
    }

    /** -Ddfhost.bindAddress for every listening socket of this process; null = all interfaces ("0.0.0.0" or ""). */
    public static String bindAddress() {
        String b = System.getProperty("dfhost.bindAddress", "127.0.0.1").trim();
        return (b.length() == 0 || b.equals("0.0.0.0") || b.equals("*")) ? null : b;
    }

    public String name() { return name; }
    public boolean isConnected() { Socket s = socket; return s != null && s.isConnected() && !s.isClosed(); }
    public void send(Frame f) {
        outbox.offer(f);
        long bytes = queuedBytes.addAndGet(23 + f.payload.length);
        int n = outbox.size();
        if (n >= 10000 || (MAX_BYTES > 0 && bytes > MAX_BYTES) || (MAX_FRAMES > 0 && n > MAX_FRAMES)) bound(n, bytes);
    }

    /** Queued frames / bytes not yet written. */
    public int queued() { return outbox.size(); }
    public long queuedBytes() { return queuedBytes.get(); }

    /** [audit3 W1-E L1-40] warn at thresholds, drop the oldest over the caps (see MAX_FRAMES). */
    private void bound(int n, long bytes) {
        int level = n >= 1000000 ? 3 : n >= 100000 ? 2 : n >= 10000 || (MAX_BYTES > 0 && bytes > MAX_BYTES) || (MAX_FRAMES > 0 && n > MAX_FRAMES) ? 1 : 0;
        if (level > warnedLevel) {
            warnedLevel = level;
            listener.onState(this, "outbox backlog " + n + " frames / " + (bytes >> 20) + " MB (peer not reading?)"
                    + (neverDrop ? "; DB link, never trimmed" : ""));
        }
        if (neverDrop) return;
        long dropped = 0;
        while ((MAX_FRAMES > 0 && outbox.size() > MAX_FRAMES) || (MAX_BYTES > 0 && queuedBytes.get() > MAX_BYTES)) {
            Frame old = outbox.poll();
            if (old == null) break;
            queuedBytes.addAndGet(-(23 + old.payload.length));
            dropped++;
        }
        if (dropped > 0) {
            long before = framesDropped;
            framesDropped = before + dropped;
            if (before == 0 || before / 10000 != framesDropped / 10000) {
                listener.onState(this, "outbox full: dropped " + framesDropped + " oldest frame(s) so far (caps " + MAX_FRAMES + " frames / "
                        + (MAX_BYTES >> 20) + " MB, dfhost.nodeLink.maxQueue*)");
            }
        }
    }
    public void close() { closed = true; try { if (socket != null) socket.close(); } catch (IOException ignored) { } }

    public void run() {
        if (listenPort > 0) runListener(); else runConnector();
    }

    /** Outbound side: connect, serve until the socket fails, reconnect after a second (unchanged behaviour). */
    private void runConnector() {
        while (!closed) {
            try {
                listener.onState(this, "connecting to " + connectHost + ":" + connectPort);
                Socket s = new Socket(connectHost, connectPort);
                s.setTcpNoDelay(true);
                socket = s;
                listener.onState(this, "connected " + s.getRemoteSocketAddress());
                startWriter(s);
                readLoop(s);          // returns only by exception
            } catch (Exception e) {
                listener.onState(this, "link down: " + e);
                socket = null;
                if (!closed) { try { Thread.sleep(1000); } catch (InterruptedException ignored) { } }
            }
        }
    }

    /**
     * [positions pass 2, 2026-10-21] Inbound side: the ServerSocket stays open and keeps accepting. A peer that
     * reconnects replaces the previous connection (which is closed, ending its reader/writer threads). Before, the
     * ServerSocket was closed after one accept and only re-opened once the reader noticed the old socket was dead; a
     * half-open socket (peer reset under load, no FIN seen) never signals EOF, so the port stayed closed and the peer
     * looped on "Connection refused" (seen on the 34xxx test stack, notes/position_replication.md section 4.4).
     */
    private void runListener() {
        ServerSocket ss = null;
        while (!closed) {
            try {
                if (ss == null) {
                    // [ops baseline 2026-10-21] bind to -Ddfhost.bindAddress (default 127.0.0.1: node links are plaintext and
                    // all peers are local). "0.0.0.0" or "" = every interface, as before this change.
                    ss = new ServerSocket();
                    ss.bind(bindAddress() == null ? new java.net.InetSocketAddress(listenPort)
                            : new java.net.InetSocketAddress(bindAddress(), listenPort));
                    listener.onState(this, "listening on " + (bindAddress() == null ? "*" : bindAddress()) + ":" + listenPort);
                }
                final Socket s = ss.accept();
                s.setTcpNoDelay(true);
                Socket old = socket;
                socket = s;
                if (old != null) {
                    listener.onState(this, "peer reconnected on " + listenPort + " from " + s.getRemoteSocketAddress() + ": replacing the previous connection");
                    try { old.close(); } catch (IOException ignored) { }
                }
                listener.onState(this, "connected " + s.getRemoteSocketAddress());
                startWriter(s);
                Thread reader = new Thread(new Runnable() {
                    public void run() {
                        try { readLoop(s); }
                        catch (Exception e) {
                            if (socket == s) { socket = null; listener.onState(NodeLink.this, "link down: " + e); }
                        }
                    }
                }, "nodelink-" + name + "-reader");
                reader.setDaemon(true); reader.start();
            } catch (Exception e) {
                listener.onState(this, "listener error: " + e);
                try { if (ss != null) ss.close(); } catch (IOException ignored) { }
                ss = null;
                if (!closed) { try { Thread.sleep(1000); } catch (InterruptedException ignored) { } }
            }
        }
        try { if (ss != null) ss.close(); } catch (IOException ignored) { }
    }

    /** Writer thread for one socket: drains the shared outbox while that socket is the live one. */
    private void startWriter(final Socket s) throws IOException {
        final DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(s.getOutputStream(), 65536));
        Thread writer = new Thread(new Runnable() {
            public void run() {
                try {
                    while (!closed && socket == s && !s.isClosed()) {
                        Frame f = outbox.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (f == null) { out.flush(); continue; }
                        queuedBytes.addAndGet(-(23 + f.payload.length));
                        if (warnedLevel > 0 && outbox.size() < 1000) { warnedLevel = 0; listener.onState(NodeLink.this, "outbox backlog cleared"); }
                        out.writeShort(f.proxyId); out.writeByte(f.flags); out.writeLong(f.src); out.writeLong(f.dst);
                        out.writeInt(f.payload.length); out.write(f.payload);
                        framesOut++; bytesOut += 23 + f.payload.length;
                        if (outbox.isEmpty()) out.flush();
                    }
                } catch (Exception e) { if (socket == s) listener.onState(NodeLink.this, "writer stopped: " + e); }
            }
        }, "nodelink-" + name + "-writer");
        writer.setDaemon(true); writer.start();
    }

    /** Reads frames from one socket until it fails (exception) or the link is closed. */
    private void readLoop(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(s.getInputStream(), 65536));
        while (!closed && socket == s) {
            int proxyId = in.readUnsignedShort(); int flags = in.readUnsignedByte(); long src = in.readLong(); long dst = in.readLong();
            int len = in.readInt();
            if (len < 0 || len > 64 * 1024 * 1024) throw new IOException("bad frame length " + len);
            byte[] payload = new byte[len]; in.readFully(payload);
            framesIn++; bytesIn += 23 + len;
            listener.onFrame(this, new Frame(proxyId, flags, src, dst, payload));
        }
        if (socket != s) throw new IOException("replaced by a newer connection");
    }
}
