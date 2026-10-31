package dfhost.net;

/**
 * [audit3 W1-E 2026-10-27, L1-14] Unit test of the port-21000 decisions on plain values (no sockets): the handshake deadlines
 * (ServerSideHandshake.deadlineProblem) and the pre-auth caps at accept (FrontendListener.capProblem).
 * <pre>java -cp "scratch;Source/server_host/classes;Build/All/test1048.jar" dfhost.net.PortGuardTest</pre>
 */
public final class PortGuardTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    public static void main(String[] args) {
        ServerSideHandshake.Phase W0 = ServerSideHandshake.Phase.WAIT_INITIALIZE, W1 = ServerSideHandshake.Phase.WAIT_SETUP_REQUEST,
                W2 = ServerSideHandshake.Phase.WAIT_AUTH_RESPONSE, SENT = ServerSideHandshake.Phase.SETUP_SENT, RUN = ServerSideHandshake.Phase.RUNNING;
        System.out.println("== handshake deadlines (15 s to the 2007, 30 s to the 2008)");
        check("silent peer at 14 s: still open", ServerSideHandshake.deadlineProblem(W0, false, 14000, 15000, 30000) == null);
        check("silent peer at 16 s: closed", ServerSideHandshake.deadlineProblem(W0, false, 16000, 15000, 30000) != null);
        check("pinging peer without a 2007 at 16 s: closed", ServerSideHandshake.deadlineProblem(W1, false, 16000, 15000, 30000) != null);
        check("2007 sent, waiting for the digest at 20 s: open", ServerSideHandshake.deadlineProblem(W2, true, 20000, 15000, 30000) == null);
        check("2007 sent, no digest at 31 s: closed", ServerSideHandshake.deadlineProblem(W2, true, 31000, 15000, 30000) != null);
        check("authenticated (2008 sent) at 1 h: never closed by the deadline", ServerSideHandshake.deadlineProblem(SENT, true, 3600000, 15000, 30000) == null
                && ServerSideHandshake.deadlineProblem(RUN, true, 3600000, 15000, 30000) == null);
        check("deadlines 0 = off", ServerSideHandshake.deadlineProblem(W0, false, 3600000, 0, 0) == null);

        System.out.println("== pre-auth caps at accept (8 per IP, 256 in all)");
        check("7 from this IP, 100 in all: accepted", FrontendListener.capProblem("198.51.100.7", 7, 100, 8, 256) == null);
        check("8 from this IP: refused", FrontendListener.capProblem("198.51.100.7", 8, 100, 8, 256) != null);
        check("256 in all: refused", FrontendListener.capProblem("198.51.100.7", 0, 256, 8, 256) != null);
        check("caps 0 = off", FrontendListener.capProblem("198.51.100.7", 5000, 5000, 0, 0) == null);
        System.out.println("PortGuardTest: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
