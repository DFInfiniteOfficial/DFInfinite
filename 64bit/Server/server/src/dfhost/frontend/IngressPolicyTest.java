package dfhost.frontend;

import java.io.File;
import java.io.FileOutputStream;

/**
 * [audit3 W0-A 2026-10-27] Unit test of the ingress DECISION (IngressPolicy.rule, and check() for the mode / file reload handling)
 * on synthetic header values only: client node, src GUID, dst GUID, record type id, jep target. No sockets, no message payloads.
 * <pre>java -cp "scratch;Source/server_host/classes;Build/All/test1048.jar" dfhost.frontend.IngressPolicyTest</pre>
 */
public final class IngressPolicyTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    static final int C = 1024;
    static final long OWN_SRC = Guid.make(C, 15050, 0), GL_PSO = Guid.make(300, 50000, 50), CHAT = Guid.make(101, 8, 6);
    static long stamp = System.currentTimeMillis() - 3600000L;

    static void write(File f, String text) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(text.getBytes("UTF-8"));
        o.close();
        stamp += 10000;
        f.setLastModified(stamp);   // a new stamp for the reload check even within one second
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(System.getProperty("java.io.tmpdir"), "dfhost_ingress_policy_test");
        dir.mkdirs();
        File deny = new File(dir, "ingress_deny.txt"), allow = new File(dir, "ingress_allow.txt");
        deny.delete();
        allow.delete();
        System.setProperty("dfhost.ingress.denyFile", deny.getPath());
        System.setProperty("dfhost.ingress.allowFile", allow.getPath());
        IngressPolicy p = new IngressPolicy(null, 101);

        System.out.println("== defaults (no files: built-in list, mode enforce)");
        check("mode enforce by default", p.mode() == IngressPolicy.Mode.ENFORCE);
        check("built-in deny list has 34 types", IngressPolicy.DEFAULT_DENY.length == 34);
        int deniedOk = 0;
        for (Object[] e : IngressPolicy.DEFAULT_DENY) {
            int t = (Integer) e[0];
            if (p.rule(C, t, OWN_SRC, GL_PSO, 0) != null && p.rule(C, t, OWN_SRC, CHAT, 0) != null
                    && p.rule(C, t, OWN_SRC, Guid.make(C, 1, 1), 0) != null) deniedOk++;
        }
        check("every denied type is refused to the GL, the gld and the own node (" + deniedOk + "/" + IngressPolicy.DEFAULT_DENY.length + ")",
                deniedOk == IngressPolicy.DEFAULT_DENY.length);

        System.out.println("== record types real clients send stay open");
        int[][] open = { {799, 300}, {902, 300}, {1376, 300}, {471, 300}, {474, 300}, {38, 300}, {1352, 300}, {592, 300}, {710, 300},
                {46, 300}, {230, 101}, {640, 101}, {1366, 101}, {410, 102} };
        for (int[] o : open) {
            check("type " + o[0] + " to node" + o[1] + " allowed", p.rule(C, o[0], OWN_SRC, Guid.make(o[1], 8, 1), 0) == null);
        }
        check("262 evo / 264 bna / 266 bsu to the own node allowed", p.rule(C, 483, OWN_SRC, Guid.make(C, 1, 1), 0) == null
                && p.rule(C, 485, OWN_SRC, Guid.make(C, 1, 1), 0) == null && p.rule(C, 54, OWN_SRC, Guid.make(C, 1800, 2), 0) == null);

        System.out.println("== source and destination rules");
        check("src on another client node refused", p.rule(C, 230, Guid.make(1025, 21, 6), CHAT, 0) != null);
        check("src on a server node refused", p.rule(C, 230, Guid.make(300, 8, 1), CHAT, 0) != null);
        check("src 0 refused (default)", p.rule(C, 230, 0, CHAT, 0) != null);
        check("dst 65534 broadcast refused", p.rule(C, 799, OWN_SRC, Guid.make(65534, 8, 15), 0) != null);
        check("dst multicast group refused", p.rule(C, 799, OWN_SRC, Guid.make(65529, 100, 1), 0) != null);
        check("dst another client node refused", p.rule(C, 230, OWN_SRC, Guid.make(1025, 21, 6), 0) != null);
        int[] closed = {400, 103, 104, 105};
        for (int n : closed) check("dst node" + n + " refused", p.rule(C, 799, OWN_SRC, Guid.make(n, 8, 1), 0) != null);
        check("dst a second GameLogic node (301) allowed", p.rule(C, 799, OWN_SRC, Guid.make(301, 8, 1), 0) == null);

        System.out.println("== 11023 jep (logout) target");
        check("jep target on the own node allowed", p.rule(C, 46, OWN_SRC, Guid.make(300, 8, 1), Guid.make(C, 15050, 0)) == null);
        check("jep with no target allowed", p.rule(C, 46, OWN_SRC, Guid.make(300, 8, 1), 0) == null);
        check("jep target on another client node refused", p.rule(C, 46, OWN_SRC, Guid.make(300, 8, 1), Guid.make(1025, 15050, 0)) != null);

        System.out.println("== mode and deny file (re-read live)");
        write(deny, "# test\n66 cmq\n836\nmode=log\n");
        p.reloadNow();
        check("deny file loaded: the mode=log line wins over the property", p.mode() == IngressPolicy.Mode.LOG);
        check("the file list replaces the built-in one: 66 denied, 367 no longer", p.denies(66) && p.denies(836) && !p.denies(367));
        write(deny, "66\nmode=off\n");
        p.reloadNow();
        check("mode=off: check() forwards anything", p.mode() == IngressPolicy.Mode.OFF
                && p.check(C, 66, Guid.make(1025, 1, 1), Guid.make(65534, 1, 1), new byte[0]) == null);
        write(deny, "66\nmode=enforce\n");
        p.reloadNow();
        check("mode=enforce again: check() refuses", p.mode() == IngressPolicy.Mode.ENFORCE
                && p.check(C, 66, OWN_SRC, CHAT, new byte[0]) != null);
        deny.delete();
        p.reloadNow();
        check("deny file removed: built-in list back, property mode", p.denies(367) && p.mode() == IngressPolicy.Mode.ENFORCE);

        System.out.println("== stage B allow list");
        write(allow, "gl: 799, 902\n");
        p.reloadNow();
        check("allow list for gl: 799 allowed, 471 refused", p.rule(C, 799, OWN_SRC, GL_PSO, 0) == null && p.rule(C, 471, OWN_SRC, GL_PSO, 0) != null);
        check("a class without a line is unaffected (230 to the gld)", p.rule(C, 230, OWN_SRC, CHAT, 0) == null);
        write(allow, "# empty\n");
        p.reloadNow();
        check("empty allow file = stage A (471 to the GL allowed)", p.rule(C, 471, OWN_SRC, GL_PSO, 0) == null);

        System.out.println("== login back-off (LoginGuard: 10 failures per IP / 10 min, 30 per name / 15 min), no sockets");
        LoginGuard g = new LoginGuard();
        String ipA = "192.0.2.10", ipB = "192.0.2.11";
        for (int i = 0; i < 9; i++) g.failed(ipA, "Alice");
        check("9 failures from one IP: still allowed", g.beforeAuth(ipA, "Alice") == null && !g.ipBlocked(ipA));
        g.failed(ipA, "Alice");
        check("10th failure: that IP is refused before the password check and at accept", g.beforeAuth(ipA, "Bob") != null && g.ipBlocked(ipA));
        check("another IP is not affected", g.beforeAuth(ipB, "Bob") == null && !g.ipBlocked(ipB));
        for (int i = 0; i < 20; i++) g.failed("192.0.2." + (100 + i), "alice");
        check("30 failures for one name from many IPs: the name is refused (any case)", g.beforeAuth(ipB, "ALICE") != null);
        check("other names from that IP still allowed", g.beforeAuth(ipB, "Carol") == null);
        check("failure delay 1000 ms by default", g.failed(ipB, "Dave") == 1000L);

        System.out.println("IngressPolicyTest: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
