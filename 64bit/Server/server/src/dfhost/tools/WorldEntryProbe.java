package dfhost.tools;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.frontend.NodeLinks;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * World-entry probe (notes/world_entry_fix.md): plays the Frontend (node 1) for an EXISTING character, the way
 * {@link dfhost.frontend.FrontendHost} does, then plays the client's Java past 11035:
 * <ol>
 * <li>waits for the gld persistence startup in the gld log;</li>
 * <li>269 gxb (M) -> lf (the server node the client would be started with), checks lf == jE(M);</li>
 * <li>258 cmq connect -> the gld sends 11059 to the GL, the GL creates the session and sends 11035 ibs;</li>
 * <li>decodes 11035: checks it is addressed to the client system OS the real client would own,
 *     (C, 50 + jF(lf), 0), and that hbt (zone) and aCl (position) are set;</li>
 * <li>answers 11036 fxc "level loaded" from that OS to ibs.acH, then 11028 ffx after 11027 dfu, and logs
 *     everything the GL sends to the client node for {@code drain} seconds (11033 brv, 11037 eac, ...).</li>
 * </ol>
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.tools.WorldEntryProbe gld=127.0.0.1:31251 listen=300@31201,102@31202
 *      account=1 name=tester character=50000 clientNode=1024 gldLog=64bit/Server/server/logs/dfhost_gld_wefix.log wait=300 drain=30
 * </pre>
 */
public final class WorldEntryProbe implements NodeLinks.Sink {

    private static final int P_IBS = 411, P_LPV = 410, P_FXC = 414, P_DFU = 50, P_FFX = 416, P_BRV = 368, P_EAC = 412;

    private final LinkedBlockingQueue<Object[]> inbox = new LinkedBlockingQueue<Object[]>();
    private Msgs msgs;
    private NodeLinks links;
    private long clientOs;
    private long sessionGuid;
    private int sessionNode;
    private boolean sentFfx;
    private final Map<String, Integer> counts = new HashMap<String, Integer>();

    public static void main(String[] args) throws Exception {
        Map<String, String> a = new HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        System.exit(new WorldEntryProbe().run(a));
    }

    private static String opt(Map<String, String> a, String k, String d) {
        return a.containsKey(k) ? a.get(k) : d;
    }

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        Integer n = links == null ? null : links.nodeOf(link);
        inbox.offer(new Object[] {n == null ? fromNode : n, f});
    }

    public void log(String m) {
        System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " probe: " + m);
        System.out.flush();
    }

    private int run(Map<String, String> a) throws Exception {
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int account = Integer.parseInt(opt(a, "account", "1"));
        String name = opt(a, "name", "tester");
        int character = Integer.parseInt(opt(a, "character", "50000"));
        int clientNode = Integer.parseInt(opt(a, "clientNode", "1024"));
        String gldLog = opt(a, "gldLog", dfhost.Home.path("data/dfhost_gld_wefix.log"));
        long waitSec = Long.parseLong(opt(a, "wait", "300"));
        long drainMs = Long.parseLong(opt(a, "drain", "30")) * 1000L;
        boolean answer = !"false".equals(opt(a, "answer", "true"));
        long gldGuid = Guid.make(101, 8, 8), feGuid = Guid.make(1, 1800, 1);

        // 1. gld persistence startup
        long end = System.currentTimeMillis() + waitSec * 1000L;
        boolean ready = false;
        while (System.currentTimeMillis() < end) {
            if (readAll(new File(gldLog)).contains("handleStartupWorkerCompleted: Startup worker completed")) {
                ready = true;
                break;
            }
            Thread.sleep(1000);
        }
        log(ready ? "gld log shows the persistence startup completed" : "gld startup NOT completed within " + waitSec + " s (continuing)");
        Thread.sleep(Long.parseLong(opt(a, "settle", "5")) * 1000L); // let the GL see 11090 and the bindstones arrive

        links = new NodeLinks(1, "101=" + opt(a, "gld", "127.0.0.1:31251"), opt(a, "listen", "300@31201"), this);
        if (!links.awaitConnected(101, 20000)) {
            log("no link to the gld");
            return 2;
        }
        Thread.sleep(1500); // GL nodes connect to our listen ports

        // 2. 269 gxb
        Object q = msgs.create(Msgs.P_GXB, feGuid, gldGuid);
        msgs.set(q, "gP", account);
        msgs.set(q, "M", character);
        msgs.set(q, "NodeID", clientNode);
        msgs.set(q, "lf", 0);
        send(101, q);
        Object ans = await(Msgs.P_GXB, 15000);
        int lf = ans == null ? -1 : msgs.getInt(ans, "lf");
        int home = Guid.homeNode(character);
        log("269 answer lf = " + lf + ", jE(" + character + ") = " + home + (lf == home ? "  OK" : "  MISMATCH: the client would be started with the wrong ServerNodeID"));
        clientOs = Guid.make(clientNode, 50 + Guid.osOffset(lf), 0);
        log("client system OS the real client would own (C, 50+jF(lf), 0) = " + Guid.str(clientOs));

        // 3. 258 cmq connect
        Object m = msgs.create(Msgs.P_CMQ, feGuid, gldGuid);
        msgs.set(m, "gP", account);
        msgs.set(m, "gS", name);
        msgs.set(m, "dMT", "");
        msgs.set(m, "dMS", false);
        msgs.set(m, "M", character);
        msgs.set(m, "OO", "");
        msgs.set(m, "dMP", true);
        msgs.set(m, "dMQ", 0);
        msgs.set(m, "NodeID", clientNode);
        msgs.set(m, "dMR", 0);
        send(101, m);

        // 4..5: 11035 then the client side of world entry
        long until = System.currentTimeMillis() + Long.parseLong(opt(a, "ibsWait", "60")) * 1000L;
        boolean gotIbs = false;
        while (System.currentTimeMillis() < until && !gotIbs) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) {
                gotIbs = handle(e, answer);
            }
        }
        if (!gotIbs) {
            log("NO 11035 ibs within the wait");
        }
        long dEnd = System.currentTimeMillis() + drainMs;
        while (System.currentTimeMillis() < dEnd) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) {
                handle(e, answer);
            }
        }
        log("frames seen by class: " + counts);
        log("links: " + links.report());
        // disconnect cleanly so the GL logs the character out (258 cmq dMP=false)
        Object d = msgs.create(Msgs.P_CMQ, feGuid, gldGuid);
        msgs.set(d, "gP", account);
        msgs.set(d, "gS", name);
        msgs.set(d, "dMT", "");
        msgs.set(d, "dMS", false);
        msgs.set(d, "M", character);
        msgs.set(d, "OO", "");
        msgs.set(d, "dMP", false);
        msgs.set(d, "dMQ", 0);
        msgs.set(d, "NodeID", clientNode);
        msgs.set(d, "dMR", 0);
        send(101, d);
        Thread.sleep(1000);
        links.close();
        return gotIbs ? 0 : 3;
    }

    /** Logs a frame, reacts to 11035 / 11027; returns true for 11035. */
    private boolean handle(Object[] e, boolean answer) throws Exception {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        Object o = show(e);
        String cls = msgs.name(f.proxyId);
        Integer c = counts.get(cls);
        counts.put(cls, c == null ? 1 : c + 1);
        if (o == null) {
            return false;
        }
        if (f.proxyId == P_IBS) {
            sessionGuid = msgs.getGuid(o, "acH");
            sessionNode = Guid.node(f.src);
            String hbt = (String) msgs.get(o, "hbt");
            Object pos = msgs.get(o, "aCl");
            log("11035 ibs decoded: iIT=" + msgs.get(o, "iIT") + " acH=" + Guid.str(sessionGuid) + " kT=" + Guid.str(msgs.getGuid(o, "kT")) + " M="
                    + msgs.get(o, "M") + " ehR='" + msgs.get(o, "ehR") + "' cV='" + msgs.get(o, "cV") + "' OO='" + msgs.get(o, "OO") + "'");
            log("11035 ibs decoded: hbt='" + hbt + "' aCl=" + vec(pos) + " iIU='" + msgs.get(o, "iIU") + "' iIV='" + msgs.get(o, "iIV") + "' iIW='"
                    + msgs.get(o, "iIW") + "' payload " + f.payload.length + " bytes");
            log("check: addressed to " + Guid.str(f.dst) + (f.dst == clientOs ? " == the client's system OS  OK" : " != the client's system OS " + Guid.str(clientOs) + "  -> the real client answers 410 'Receiving OS Not Found'"));
            log("check: hbt " + (hbt == null || hbt.trim().length() == 0 ? "EMPTY -> client returns early" : "set") + ", aCl " + (pos == null ? "NULL -> client returns early" : inAgon(pos)));
            if (answer) {
                Object fxc = msgs.create(P_FXC, f.dst, sessionGuid);
                msgs.set(fxc, "jse", true);
                send(sessionNode, fxc);
            }
            return true;
        }
        if (f.proxyId == P_DFU && answer && !sentFfx) {
            Object ffx = msgs.create(P_FFX, f.dst, sessionGuid != 0 ? sessionGuid : f.src);
            msgs.set(ffx, "jse", true);
            send(sessionNode != 0 ? sessionNode : Guid.node(f.src), ffx);
            sentFfx = true;
        }
        return false;
    }

    private static String vec(Object v) {
        if (v == null) {
            return "null";
        }
        try {
            return "(" + v.getClass().getField("x").get(v) + ", " + v.getClass().getField("y").get(v) + ", " + v.getClass().getField("z").get(v) + ")";
        } catch (Exception x) {
            return String.valueOf(v);
        }
    }

    private static String inAgon(Object v) {
        try {
            float x = v.getClass().getField("x").getFloat(v), y = v.getClass().getField("y").getFloat(v), z = v.getClass().getField("z").getFloat(v);
            if (x == 0f && y == 0f && z == 0f) {
                return "(0,0,0): the new-character default, NOT a resolved spawn point";
            }
            boolean in = Math.abs(x) <= 16384f && Math.abs(z) <= 16384f && y > -2000f && y < 2000f;
            return in ? "inside the full_agon bounds (|x|,|z| <= 16384)" : "OUTSIDE the full_agon bounds";
        } catch (Exception x) {
            return "?";
        }
    }

    private void send(int node, Object msg) throws Exception {
        NodeLink.Frame f = msgs.toFrame(msg);
        boolean ok = links.send(node, f);
        log(">> node" + node + (ok ? "" : " (NO LINK)") + " " + msgs.describe(msg) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
    }

    private Object await(int proxyId, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e == null) {
                continue;
            }
            Object o = show(e);
            if (((NodeLink.Frame) e[1]).proxyId == proxyId) {
                return o;
            }
        }
        return null;
    }

    private Object show(Object[] e) {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        Object o = null;
        String d;
        try {
            o = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
            d = msgs.describe(o);
        } catch (Exception x) {
            d = msgs.name(f.proxyId) + " (" + f.payload.length + " bytes, " + x + ")";
        }
        if (d.length() > 600) {
            d = d.substring(0, 600) + "..";
        }
        log("<< node" + e[0] + " " + msgs.name(f.proxyId) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst) + " " + d);
        return o;
    }

    private static String readAll(File f) {
        if (!f.isFile()) {
            return "";
        }
        try {
            InputStream in = new FileInputStream(f);
            try {
                byte[] b = new byte[(int) f.length()];
                int n = 0;
                while (n < b.length) {
                    int r = in.read(b, n, b.length - n);
                    if (r < 0) {
                        break;
                    }
                    n += r;
                }
                return new String(b, 0, n, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return "";
        }
    }
}
