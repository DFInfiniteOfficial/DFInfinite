package dfhost.cluster;

import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

/**
 * [positions pass 2] Loopback test of NodeLink's inbound re-accept: a listening link accepts a peer, the peer's socket
 * dies without a FIN reaching the reader (simulated by a second connect while the first is still "up"), and the new
 * connection must be accepted and carry frames; a third connect after the second one closes must be accepted too.
 * <pre>java -cp classes dfhost.cluster.NodeLinkTest</pre>
 */
public final class NodeLinkTest {
    private static int passed, failed;
    private static void check(String what, boolean ok) { if (ok) passed++; else { failed++; System.out.println("  FAIL " + what); } }

    static final class Sink implements NodeLink.Listener {
        final List<NodeLink.Frame> frames = new ArrayList<NodeLink.Frame>();
        final List<String> states = new ArrayList<String>();
        public void onFrame(NodeLink link, NodeLink.Frame f) { synchronized (frames) { frames.add(f); frames.notifyAll(); } }
        public void onState(NodeLink link, String state) { synchronized (states) { states.add(link.name() + ": " + state); } }
        int await(int n, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            synchronized (frames) { while (frames.size() < n && System.currentTimeMillis() < end) frames.wait(50); return frames.size(); }
        }
    }

    static int freePort() throws Exception { ServerSocket s = new ServerSocket(0); int p = s.getLocalPort(); s.close(); return p; }

    public static void main(String[] args) throws Exception {
        int port = freePort();
        Sink server = new Sink();
        NodeLink in = NodeLink.listen("in", port, server);
        Thread.sleep(300);
        Sink c1 = new Sink();
        NodeLink out1 = NodeLink.connect("out1", "127.0.0.1", port, c1);
        Thread.sleep(400);
        check("first peer connected", in.isConnected() && out1.isConnected());
        out1.send(new NodeLink.Frame(7, 0, 1L, 2L, new byte[] { 1 }));
        check("frame from the first peer arrives", server.await(1, 2000) == 1);
        // a second peer connects while the first is still up: the listener must accept it and replace the old socket
        Sink c2 = new Sink();
        NodeLink out2 = NodeLink.connect("out2", "127.0.0.1", port, c2);
        Thread.sleep(600);
        check("second peer accepted while the first was still open (re-accept)", out2.isConnected() && in.isConnected());
        out2.send(new NodeLink.Frame(8, 0, 3L, 4L, new byte[] { 2, 2 }));
        check("frame from the second peer arrives", server.await(2, 2000) == 2 && server.frames.get(1).proxyId == 8);
        boolean replaced = false;
        synchronized (server.states) { for (String s : server.states) if (s.contains("replacing the previous connection")) replaced = true; }
        check("listener reported the replacement", replaced);
        // the first peer's socket was closed by the listener: its link goes down and reconnects (becoming the live one again)
        Thread.sleep(1800);
        boolean out1Down = false;
        synchronized (c1.states) { for (String s : c1.states) if (s.contains("link down")) out1Down = true; }
        check("first peer saw its socket closed", out1Down);
        // server -> client direction on whichever is current
        in.send(new NodeLink.Frame(9, 0, 5L, 6L, new byte[0]));
        int got = c1.await(1, 2000) + c2.await(1, 500);
        check("a frame from the listener reaches the current peer", got >= 1);
        out1.close(); out2.close();
        Thread.sleep(500);
        // a fresh connect after everything closed is still accepted
        Sink c3 = new Sink();
        NodeLink out3 = NodeLink.connect("out3", "127.0.0.1", port, c3);
        Thread.sleep(600);
        out3.send(new NodeLink.Frame(10, 0, 7L, 8L, new byte[] { 3 }));
        check("third peer accepted after the others closed", server.await(3, 2000) >= 3);
        out3.close(); in.close();
        System.out.println("NodeLink re-accept test: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
