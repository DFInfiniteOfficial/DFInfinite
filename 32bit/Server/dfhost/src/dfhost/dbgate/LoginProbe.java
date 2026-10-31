package dfhost.dbgate;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.frontend.NodeLinks;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet;

/**
 * Test driver for the DB gate: plays the Frontend (node 1) towards a running gld (and GL), the way
 * {@link dfhost.frontend.FrontendHost} does, without a game client:
 * waits until the gld log shows the persistence startup completed, then sends 269 gxb (M=0), 258 cmq
 * (connect, M=0), 262 evo (character sheet XML) from (C,21,3), waits for 263 akj, answers 7684 khi
 * (what the client's ewh does), and logs every frame the gld/GL send to the client node.
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.dbgate.LoginProbe gld=127.0.0.1:31151 listen=31051 account=5 name=probe
 *      clientNode=1024 gldLog=<game root>/data/dfhost_gld_db.log first=Aldric last=Venholm race=3 gender=1 wait=240
 * </pre>
 */
public final class LoginProbe implements NodeLinks.Sink {

    private final LinkedBlockingQueue<Object[]> inbox = new LinkedBlockingQueue<Object[]>();
    private Msgs msgs;

    public static void main(String[] args) throws Exception {
        java.util.Map<String, String> a = new java.util.HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        System.exit(new LoginProbe().run(a));
    }

    private static String opt(java.util.Map<String, String> a, String k, String d) {
        return a.containsKey(k) ? a.get(k) : d;
    }

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        inbox.offer(new Object[] {fromNode, f});
    }

    public void log(String m) {
        System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " probe: " + m);
    }

    private int run(java.util.Map<String, String> a) throws Exception {
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int account = Integer.parseInt(opt(a, "account", "5"));
        String name = opt(a, "name", "probe");
        int clientNode = Integer.parseInt(opt(a, "clientNode", "1024"));
        String gldLog = opt(a, "gldLog", dfhost.Home.path("data/dfhost_gld_db.log"));
        long waitSec = Long.parseLong(opt(a, "wait", "240"));
        long gldGuid = Guid.make(101, 8, 8), feGuid = Guid.make(1, 1800, 1), creator = Guid.make(clientNode, 21, 3);

        // 1. wait for the gld persistence startup
        long end = System.currentTimeMillis() + waitSec * 1000L;
        boolean ready = false;
        while (System.currentTimeMillis() < end) {
            String text = readAll(new File(gldLog));
            if (text.contains("handleStartupWorkerCompleted: Startup worker completed")) {
                ready = true;
                break;
            }
            Thread.sleep(1000);
        }
        log(ready ? "gld log shows the persistence startup completed" : "gld startup NOT completed within " + waitSec + " s (continuing anyway)");

        NodeLinks links = new NodeLinks(1, "101=" + opt(a, "gld", "127.0.0.1:31151"), opt(a, "listen", "31051"), this);
        if (!links.awaitConnected(101, 20000)) {
            log("no link to the gld");
            return 2;
        }
        Thread.sleep(500);

        // existing character (character=M): 269 + 258 with M, no creation (what the Frontend does for a known M)
        int existing = Integer.parseInt(opt(a, "character", "0"));

        // 2. 269 gxb -> lf
        Object q = msgs.create(Msgs.P_GXB, feGuid, gldGuid);
        msgs.set(q, "gP", account);
        msgs.set(q, "M", existing);
        msgs.set(q, "NodeID", clientNode);
        msgs.set(q, "lf", 0);
        send(links, q);
        Object ans = await(Msgs.P_GXB, 15000);
        int lf = ans == null ? -1 : msgs.getInt(ans, "lf");
        log("269 answer lf = " + lf);

        // 3. 258 cmq connect, M=0 (creation mode)
        Object m = msgs.create(Msgs.P_CMQ, feGuid, gldGuid);
        msgs.set(m, "gP", account);
        msgs.set(m, "gS", name);
        msgs.set(m, "dMT", "");
        msgs.set(m, "dMS", false);
        msgs.set(m, "M", existing);
        msgs.set(m, "OO", "");
        msgs.set(m, "dMP", true);
        msgs.set(m, "dMQ", 0);
        msgs.set(m, "NodeID", clientNode);
        msgs.set(m, "dMR", 0);
        send(links, m);
        Thread.sleep(500);
        if (existing != 0) {
            drain(Long.parseLong(opt(a, "drain", "20")) * 1000L);
            log("links: " + links.report());
            links.close();
            return 0;
        }

        // 4. 262 evo from (C,21,3) to the gld (the Frontend rewrites (C,1,1) -> (101,8,8) and stamps gP)
        String sheet = sheetXml(opt(a, "first", "Aldric"), opt(a, "last", "Venholm"), Integer.parseInt(opt(a, "race", "3")),
                Integer.parseInt(opt(a, "gender", "1")), opt(a, "bindstone", ""));
        log("character sheet XML: " + sheet.replace('\n', ' '));
        Object evo = msgs.create(Msgs.P_EVO, creator, gldGuid);
        msgs.set(evo, "gP", account);
        msgs.set(evo, "dSl", sheet);
        send(links, evo);

        // 5. 263 akj -> 7684 khi
        Object akj = await(Msgs.P_AKJ, 60000);
        if (akj == null) {
            log("no 263 akj within 60 s");
            drain(10000);
            links.close();
            return 3;
        }
        long gq = msgs.getGuid(akj, "gQ");
        int charId = Guid.os(gq);
        log("263 akj: character GUID " + Guid.str(gq) + " -> CharacterID " + charId + " (home node " + Guid.homeNode(charId) + ")");
        Object khi = msgs.create(640, creator, msgs.headerGuid(akj, 0));
        msgs.set(khi, "M", charId);
        msgs.set(khi, "jse", false);
        send(links, khi);

        // 6. everything the gld / GL send to the client for a while
        drain(Long.parseLong(opt(a, "drain", "20")) * 1000L);
        log("links: " + links.report());
        links.close();
        return 0;
    }

    private void send(NodeLinks links, Object msg) throws Exception {
        NodeLink.Frame f = msgs.toFrame(msg);
        links.send(101, f);
        log(">> " + msgs.describe(msg) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
    }

    /** Waits for a frame with this proxy id (logging every frame seen); returns it decoded, or null. */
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

    private void drain(long ms) throws Exception {
        List<String> seen = new ArrayList<String>();
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) {
                show(e);
                seen.add(msgs.name(((NodeLink.Frame) e[1]).proxyId));
            }
        }
        log("frames in the last " + ms / 1000 + " s: " + seen);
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
        log("<< node" + e[0] + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst) + " " + DbGateHost.clip(d, 300));
        return o;
    }

    /** SFCharacterSheet XML as the client's ewh builds it (jcl.a: XStream with the game's aliases). */
    private String sheetXml(String first, String last, int race, int gender, String bindstone) {
        SFCharacterSheet s = new SFCharacterSheet();
        s.setFirstName(first);
        s.setLastName(last);
        s.setRace(race);
        s.setGender(gender);
        s.setFeatures(new ArrayList<Object>());
        s.setBindstoneName(bindstone);
        s.setSkinToneValue(0f);
        s.setHairColorValue(0f);
        try {
            Method m = Class.forName("jcl").getMethod("a", SFCharacterSheet.class);
            return (String) m.invoke(null, s);
        } catch (Throwable t) {
            log("jcl.a failed (" + t + "), using a hand-written sheet");
            return "<CharacterSheet><FirstName>" + first + "</FirstName><LastName>" + last + "</LastName><Race>" + race + "</Race><Gender>"
                    + gender + "</Gender><Features/><BindstoneName>" + bindstone + "</BindstoneName><SkinToneValue>0.0</SkinToneValue>"
                    + "<HairColorValue>0.0</HairColorValue></CharacterSheet>";
        }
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
