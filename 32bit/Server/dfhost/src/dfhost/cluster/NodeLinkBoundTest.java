package dfhost.cluster;

import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

/**
 * [audit3 W1-E 2026-10-27, L1-40] The NodeLink outbox is bounded. A link whose peer is not there queues frames; over the cap the
 * oldest are dropped and counted; a DB link (node103 / node104) is never trimmed; when the peer comes up the newest frames arrive.
 * <pre>
 * java -Ddfhost.nodeLink.maxQueueFrames=5000 -Ddfhost.nodeLink.maxQueueBytes=0 -cp ... dfhost.cluster.NodeLinkBoundTest frames
 * java -Ddfhost.nodeLink.maxQueueFrames=0 -Ddfhost.nodeLink.maxQueueBytes=200000 -cp ... dfhost.cluster.NodeLinkBoundTest bytes
 * </pre>
 */
public final class NodeLinkBoundTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    static final class Sink implements NodeLink.Listener {
        final List<NodeLink.Frame> frames = new ArrayList<NodeLink.Frame>();
        final List<String> states = new ArrayList<String>();

        public synchronized void onFrame(NodeLink link, NodeLink.Frame f) {
            frames.add(f);
        }

        public synchronized void onState(NodeLink link, String state) {
            states.add(state);
        }

        synchronized int count() {
            return frames.size();
        }

        synchronized boolean saw(String part) {
            for (String s : states) if (s.contains(part)) return true;
            return false;
        }
    }

    static int freePort() throws Exception {
        ServerSocket s = new ServerSocket(0);
        int p = s.getLocalPort();
        s.close();
        return p;
    }

    public static void main(String[] args) throws Exception {
        boolean bytes = args.length > 0 && args[0].equals("bytes");
        int n = 20000;
        int port = freePort(), dbPort = freePort();
        Sink out = new Sink(), db = new Sink();
        NodeLink link = NodeLink.connect("node300", "127.0.0.1", port, out);   // nobody listens yet: the outbox fills
        NodeLink dbLink = NodeLink.connect("node104", "127.0.0.1", dbPort, db);
        for (int i = 0; i < n; i++) {
            link.send(new NodeLink.Frame(799, 0, i, 0, new byte[100]));
            dbLink.send(new NodeLink.Frame(799, 0, i, 0, new byte[100]));
        }
        long cap = bytes ? NodeLink.MAX_BYTES / 123 : NodeLink.MAX_FRAMES;
        System.out.println("== " + (bytes ? "byte cap " + NodeLink.MAX_BYTES : "frame cap " + NodeLink.MAX_FRAMES) + ", " + n + " frames of 123 bytes");
        check("queue held at the cap: " + link.queued() + " frames, " + link.queuedBytes() + " bytes", link.queued() <= cap + 1 && link.queued() >= cap - 1);
        check("the rest were dropped and counted: " + link.framesDropped, link.framesDropped == n - link.queued());
        check("queued bytes = queued frames x 123", link.queuedBytes() == 123L * link.queued());
        check("backlog warning and drop line logged", out.saw("outbox backlog") && out.saw("outbox full: dropped"));
        check("DB link (node104) never trimmed: " + dbLink.queued() + " queued, " + dbLink.framesDropped + " dropped",
                dbLink.queued() == n && dbLink.framesDropped == 0 && db.saw("never trimmed"));

        int kept = link.queued();
        Sink peer = new Sink();
        NodeLink in = NodeLink.listen("in", port, peer);   // the peer comes up; the connector retries every second
        long end = System.currentTimeMillis() + 15000;
        while (peer.count() < kept && System.currentTimeMillis() < end) Thread.sleep(100);
        check("the kept (newest) frames arrive when the peer comes up: " + peer.count() + " of " + kept, peer.count() == kept);
        synchronized (peer) {
            check("the oldest were the ones dropped: first arriving src " + (peer.frames.isEmpty() ? -1 : peer.frames.get(0).src)
                    + ", last " + (peer.frames.isEmpty() ? -1 : peer.frames.get(peer.frames.size() - 1).src),
                    !peer.frames.isEmpty() && peer.frames.get(0).src == n - kept && peer.frames.get(peer.frames.size() - 1).src == n - 1);
        }
        check("queue empty and byte count back to 0 after the drain", link.queued() == 0 && link.queuedBytes() == 0);
        link.close();
        dbLink.close();
        in.close();
        System.out.println("NodeLinkBoundTest " + (bytes ? "bytes" : "frames") + ": " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
