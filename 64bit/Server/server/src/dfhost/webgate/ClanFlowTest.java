package dfhost.webgate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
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
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterSheet;

/**
 * Headless end-to-end driver for the clan system (Source/notes/clans_impl.md). It plays the Frontend (node 1) against
 * the test gld exactly like dfhost.dbgate.LoginProbe: 269 gxb, 258 cmq, 262 evo (or 258 with an existing CharacterID),
 * 7684 khi, then keeps the character logged in and reads the session key the GL sends the client in 11035 ibs.OO
 * (cgk.java:355 sets hip.OO from it). With that key it fetches the clan pages from {@link ClanWebHost} the way the
 * client's embedded browser does (bcs.java:296: ?CharacterKey=OO&RequestOwner=QETUO) and prints what came back.
 *
 * <pre>
 * java -Ddfhost.clantest=1 -cp classes;test1048.jar dfhost.webgate.ClanFlowTest gld=127.0.0.1:35101 listen=35051 http=http://127.0.0.1:21201
 *      [account=5] [name=probe] [clientNode=1024] [character=0] [clan=Iron Wolves] [gldLog=...] [hold=60]
 * </pre>
 */
public final class ClanFlowTest implements NodeLinks.Sink {

    private final LinkedBlockingQueue<Object[]> inbox = new LinkedBlockingQueue<Object[]>();
    private Msgs msgs;
    private int fails;

    public static void main(String[] args) throws Exception {
        java.util.Map<String, String> a = new java.util.HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        System.exit(new ClanFlowTest().run(a));
    }

    private static String opt(Map<String, String> a, String k, String d) {
        return a.containsKey(k) ? a.get(k) : d;
    }

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        inbox.offer(new Object[] {fromNode, f});
    }

    public void log(String m) {
        System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " flow: " + m);
    }

    private void check(String what, boolean ok) {
        log((ok ? "PASS " : "FAIL ") + what);
        if (!ok) {
            fails++;
        }
    }

    private int run(Map<String, String> a) throws Exception {
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int account = Integer.parseInt(opt(a, "account", "5"));
        String name = opt(a, "name", "probe");
        int clientNode = Integer.parseInt(opt(a, "clientNode", "1024"));
        String gldLog = opt(a, "gldLog", dfhost.Home.path("data/dfhost_gld_clantest.log"));
        String http = opt(a, "http", "http://127.0.0.1:21201");
        String clanName = opt(a, "clan", "Iron Wolves");
        long gldGuid = Guid.make(101, 8, 8), feGuid = Guid.make(1, 1800, 1), creator = Guid.make(clientNode, 21, 3);

        long end = System.currentTimeMillis() + Long.parseLong(opt(a, "wait", "240")) * 1000L;
        boolean ready = false;
        while (System.currentTimeMillis() < end) {
            if (readAll(new File(gldLog)).contains("handleStartupWorkerCompleted: Startup worker completed")) {
                ready = true;
                break;
            }
            Thread.sleep(1000);
        }
        log(ready ? "gld persistence startup completed" : "gld startup NOT completed (continuing)");

        NodeLinks links = new NodeLinks(1, "101=" + opt(a, "gld", "127.0.0.1:35101"), opt(a, "listen", "35051"), this);
        if (!links.awaitConnected(101, 20000)) {
            log("no link to the gld");
            return 2;
        }
        Thread.sleep(500);
        int existing = Integer.parseInt(opt(a, "character", "0"));

        Object q = msgs.create(Msgs.P_GXB, feGuid, gldGuid);
        msgs.set(q, "gP", account);
        msgs.set(q, "M", existing);
        msgs.set(q, "NodeID", clientNode);
        msgs.set(q, "lf", 0);
        send(links, q);
        Object ans = await(Msgs.P_GXB, 15000);
        log("269 answer lf = " + (ans == null ? -1 : msgs.getInt(ans, "lf")));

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

        int charId = existing;
        if (existing == 0) {
            String sheet = sheetXml(opt(a, "first", "Aldric"), opt(a, "last", "Venholm"), 3, 1, "");
            Object evo = msgs.create(Msgs.P_EVO, creator, gldGuid);
            msgs.set(evo, "gP", account);
            msgs.set(evo, "dSl", sheet);
            send(links, evo);
            Object akj = await(Msgs.P_AKJ, 60000);
            if (akj == null) {
                log("no 263 akj within 60 s");
                links.close();
                return 3;
            }
            charId = Guid.os(msgs.getGuid(akj, "gQ"));
            log("263 akj: CharacterID " + charId);
            Object khi = msgs.create(640, creator, msgs.headerGuid(akj, 0));
            msgs.set(khi, "M", charId);
            msgs.set(khi, "jse", false);
            send(links, khi);
        }

        // the session key: 11035 ibs (proxy 411) from the GL to the client, field OO
        Object ibs = await(411, 90000);
        String key = ibs == null ? null : (String) msgs.get(ibs, "OO");
        check("11035 ibs reached the client with a session key OO", key != null && key.length() > 0);
        if (key == null) {
            drain(5000);
            links.close();
            return 4;
        }
        log("session key OO = " + key);
        Thread.sleep(2000);
        drainQuiet(200);

        // The 2,000 gold the creation costs cannot be given headlessly: the client's chat line (/equip) is a local
        // message (2309 evi, no proxy) to the client-side chat proxy, whose forwarding to the GL was not traced
        // (note section 7). So with an empty backpack the create step below ends in MESSAGE_PLAYER_DOES_NOT_HAVE_ENOUGH_GOLD.

        // --- the pages, exactly what the client's browser asks for
        String base = http + "/?RequestOwner=QETUO&CharacterKey=" + URLEncoder.encode(key, "UTF-8");
        Page p = get(base);
        check("start page (WebGateRequest 1) answered 200 with HTML", p.status == 200 && p.body.contains("<html"));
        log("start page: " + p.summary());
        p = get(base + "&WebGateRequest=3");
        log("menu: " + p.summary());
        p = get(base + "&WebGateRequest=58");
        check("browse clans (58) answered", p.status == 200);
        log("browse: " + p.summary());
        p = get(base + "&WebGateRequest=59");
        check("create clan start page (59) shows the form", p.status == 200 && p.body.contains("name='ClanName'"));
        p = get(base + "&WebGateRequest=60&ClanName=" + URLEncoder.encode(clanName, "UTF-8"));
        check("create clan action (60) answered", p.status == 200);
        log("create: " + p.summary());
        drainQuiet(1500);
        String clanId = p.clanId();
        log("ClanID from the create page: " + clanId);
        p = get(base + "&WebGateRequest=1");
        log("start page after create: " + p.summary());
        if (clanId == null) {
            clanId = p.clanId();
        }
        if (clanId != null) {
            String c = "&ClanID=" + clanId;
            p = get(base + "&WebGateRequest=37" + c);
            check("overview (37) names the clan", p.status == 200 && p.body.contains(ClanHtml.h(clanName)));
            log("overview: " + p.summary());
            p = get(base + "&WebGateRequest=13" + c);
            check("members (13) lists the founder", p.status == 200 && p.body.contains("Venholm"));
            log("members: " + p.summary());
            p = get(base + "&WebGateRequest=15" + c);
            check("ranks (15) answered", p.status == 200);
            log("ranks: " + p.summary());
            p = get(base + "&WebGateRequest=3" + c);
            log("menu with clan: " + p.summary());
            p = get(base + "&WebGateRequest=58");
            check("browse clans (58) lists the new clan", p.status == 200 && p.body.contains(ClanHtml.h(clanName)));
            p = get(base + "&WebGateRequest=20" + c + "&Text=" + URLEncoder.encode("Death before dishonour", "UTF-8"));
            log("motto update: " + p.summary());
            p = get(base + "&WebGateRequest=19" + c);
            check("motto page shows the new motto", p.status == 200 && p.body.contains("Death before dishonour"));
            p = get(base + "&WebGateRequest=30" + c);
            log("charter: " + p.summary());
            p = get(base + "&WebGateRequest=17" + c);
            log("recruits: " + p.summary());
            p = get(base + "&WebGateRequest=21" + c);
            log("politics: " + p.summary());
            p = get(base + "&WebGateRequest=38" + c);
            log("holdings: " + p.summary());
            p = get(base + "&WebGateRequest=10" + c);
            log("vault: " + p.summary());
        }
        drain(Long.parseLong(opt(a, "hold", "10")) * 1000L);
        log("links: " + links.report());
        links.close();
        log(fails == 0 ? "ALL PASS" : fails + " FAILURE(S)");
        return fails == 0 ? 0 : 1;
    }

    // ------------------------------------------------------------------ http

    static final class Page {
        int status;
        String body = "";

        String summary() {
            String t = between(body, "<title>", "</title>");
            String msg = between(body, "<p class='msg'>", "</p>");
            String h2 = between(body, "<h2>", "</h2>");
            return status + " " + t + (h2 != null ? " [" + h2 + "]" : "") + (msg != null ? " msg='" + msg + "'" : "") + " (" + body.length() + " chars)";
        }

        String clanId() {
            String v = between(body, "name='ClanID' value='", "'");
            if (v == null) {
                v = between(body, "ClanID=", "'");
            }
            return v == null || v.length() == 0 ? null : v;
        }
    }

    static String between(String s, String a, String b) {
        int i = s.indexOf(a);
        if (i < 0) {
            return null;
        }
        int j = s.indexOf(b, i + a.length());
        return j < 0 ? null : s.substring(i + a.length(), j);
    }

    Page get(String url) throws Exception {
        Page p = new Page();
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(40000);
        p.status = c.getResponseCode();
        InputStream in = p.status >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            in.close();
            p.body = new String(bo.toByteArray(), "UTF-8");
        }
        return p;
    }

    // ------------------------------------------------------------------ link helpers (as LoginProbe)

    void send(NodeLinks links, Object msg) throws Exception {
        NodeLink.Frame f = msgs.toFrame(msg);
        links.send(101, f);
        log(">> " + clip(msgs.describe(msg), 200) + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst));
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
        if (!seen.isEmpty()) {
            log("frames in the last " + ms / 1000 + " s: " + seen);
        }
    }

    private void drainQuiet(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        int n = 0;
        while (System.currentTimeMillis() < end) {
            if (inbox.poll(100, TimeUnit.MILLISECONDS) != null) {
                n++;
            }
        }
        if (n > 0) {
            log("(" + n + " frames to the client dropped from the log)");
        }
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
        if (f.proxyId != 171 && f.proxyId != 267) {   // skip the connection-sensor stream
            log("<< node" + e[0] + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst) + " " + clip(d, 220));
        }
        return o;
    }

    static String clip(String s, int n) {
        return s == null ? "" : s.length() <= n ? s : s.substring(0, n) + "..";
    }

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
            Method mm = Class.forName("jcl").getMethod("a", SFCharacterSheet.class);
            return (String) mm.invoke(null, s);
        } catch (Throwable t) {
            return "<CharacterSheet><FirstName>" + first + "</FirstName><LastName>" + last + "</LastName><Race>" + race + "</Race><Gender>"
                    + gender + "</Gender><Features/><BindstoneName>" + bindstone + "</BindstoneName><SkinToneValue>0.0</SkinToneValue>"
                    + "<HairColorValue>0.0</HairColorValue></CharacterSheet>";
        }
    }

    static String readAll(File f) {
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
