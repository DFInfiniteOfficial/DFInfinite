package dfhost.quests;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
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
 * Quest / journal probe (notes/journal_quests_impl.md section 6). Plays the Frontend (node 1) and the client's Java
 * for an existing character, like dfhost.tools.WorldEntryProbe, then drives the quest messages the real client sends:
 * <ol>
 * <li>269 gxb / 258 cmq login, 11035 ibs, 11036 fxc, 11028 ffx (world entry);</li>
 * <li>collects the 11788 bif quest offers that vendors in the area of interest send on their own
 *     (kw.a -> jnw.e -> 11787 ipz -> SFInteractionLogicQuestServer -> 11788 bif);</li>
 * <li>sends the journal / GM-command queries 10264 dlt (quest info request: 2 active, 1 solved, 3 vendors,
 *     9/8 faction counters, 7 diary details) to the PSO and logs every 10265 lhi answer;</li>
 * <li>with accept=true: answers the first offered quest with 11785 ho exactly as the client's
 *     SFInteractionLogicQuestClient (lmy.c) does, waits for 11786 ivx / chat / markers, and asks for the active
 *     list again.</li>
 * </ol>
 * <pre>
 * java -cp classes;test1048.jar dfhost.quests.QuestProbe gld=127.0.0.1:36101 listen=300@36001,102@36002
 *      account=1 name=tester character=50000 clientNode=1024 gldLog=64bit/Server/server/logs/dfhost_gld_questtest.log
 *      wait=300 drain=20 after=15 accept=true
 * </pre>
 */
public final class QuestProbe implements NodeLinks.Sink {

    static final int P_IBS = 411, P_FXC = 414, P_DFU = 50, P_FFX = 416, P_DLT = 894, P_LHI = 895, P_BIF = 480, P_HO = 482;
    static final int P_BRV = 368, P_EAC = 412, P_EXX = 799, P_MQ = 125;
    private long charObj;   // the character's engine/state object (dfu.epV), the destination of the client's position stream

    private final LinkedBlockingQueue<Object[]> inbox = new LinkedBlockingQueue<Object[]>();
    private Msgs msgs;
    private NodeLinks links;
    private long clientOs;
    private long sessionGuid;
    private long psoGuid;
    private int sessionNode;
    private boolean sentFfx;
    private int tag = 100;
    private final Map<String, Integer> counts = new HashMap<String, Integer>();
    /** 11788 offers seen: {frame, decoded bif}. */
    private final List<Object[]> offers = new ArrayList<Object[]>();
    /** [relations 2026-10-21] vendor objects (11033 brv ObjectType 96 = jlu SFVendorObjectServer) seen, for use=true. */
    private final java.util.LinkedHashSet<Long> vendorObjects = new java.util.LinkedHashSet<Long>();
    static final int P_JEQ = 680;

    public static void main(String[] args) throws Exception {
        Map<String, String> a = new HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        System.exit(new QuestProbe().run(a));
    }

    private static String opt(Map<String, String> a, String k, String d) {
        return a.containsKey(k) ? a.get(k) : d;
    }

    public void onNodeFrame(int fromNode, NodeLink link, NodeLink.Frame f) {
        Integer n = links == null ? null : links.nodeOf(link);
        inbox.offer(new Object[] {n == null ? fromNode : n, f});
    }

    public void log(String m) {
        System.out.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " quest-probe: " + m);
        System.out.flush();
    }

    private int run(Map<String, String> a) throws Exception {
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        int account = Integer.parseInt(opt(a, "account", "1"));
        String name = opt(a, "name", "tester");
        int character = Integer.parseInt(opt(a, "character", "50000"));
        int clientNode = Integer.parseInt(opt(a, "clientNode", "1024"));
        String gldLog = opt(a, "gldLog", dfhost.Home.path("data/dfhost_gld_questtest.log"));
        long waitSec = Long.parseLong(opt(a, "wait", "300"));
        long drainMs = Long.parseLong(opt(a, "drain", "20")) * 1000L;
        long afterMs = Long.parseLong(opt(a, "after", "15")) * 1000L;
        boolean accept = !"false".equals(opt(a, "accept", "true"));
        long gldGuid = Guid.make(101, 8, 8), feGuid = Guid.make(1, 1800, 1);

        long end = System.currentTimeMillis() + waitSec * 1000L;
        boolean ready = false;
        while (System.currentTimeMillis() < end) {
            if (readAll(new File(gldLog)).contains("Load Completed: true")) {
                ready = true;
                break;
            }
            Thread.sleep(1000);
        }
        log(ready ? "gld log shows Load Completed: true" : "gld load NOT completed within " + waitSec + " s (continuing)");
        Thread.sleep(Long.parseLong(opt(a, "settle", "3")) * 1000L);

        links = new NodeLinks(1, "101=" + opt(a, "gld", "127.0.0.1:36101"), opt(a, "listen", "300@36001,102@36002"), this);
        if (!links.awaitConnected(101, 20000)) {
            log("no link to the gld");
            return 2;
        }
        Thread.sleep(2500); // GL / stats nodes connect to our listen ports

        // 269 gxb
        Object q = msgs.create(Msgs.P_GXB, feGuid, gldGuid);
        msgs.set(q, "gP", account);
        msgs.set(q, "M", character);
        msgs.set(q, "NodeID", clientNode);
        msgs.set(q, "lf", 0);
        send(101, q);
        Object ans = await(Msgs.P_GXB, 15000);
        int lf = ans == null ? -1 : msgs.getInt(ans, "lf");
        log("269 answer lf = " + lf + " (jE(" + character + ") = " + Guid.homeNode(character) + ")");
        if (lf <= 0) {
            lf = Guid.homeNode(character);
        }
        clientOs = Guid.make(clientNode, 50 + Guid.osOffset(lf), 0);

        // 258 cmq connect
        send(101, cmq(feGuid, gldGuid, account, name, character, clientNode, true));

        long until = System.currentTimeMillis() + Long.parseLong(opt(a, "ibsWait", "60")) * 1000L;
        boolean gotIbs = false;
        while (System.currentTimeMillis() < until && !gotIbs) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) {
                gotIbs = handle(e);
            }
        }
        if (!gotIbs) {
            log("NO 11035 ibs within the wait: cannot continue");
            links.close();
            return 3;
        }
        log("world entry done: PSO " + Guid.str(psoGuid) + ", session " + Guid.str(sessionGuid) + " on node " + sessionNode
                + "; draining " + drainMs / 1000 + " s for object creates and 11788 quest offers");
        drain(drainMs);
        log("offers after world entry: " + offers.size() + " x 11788 bif");

        // moveTo=x,y,z: play the client's position stream (20483 exx {aQa: mq}) so the GL's sensor index puts the
        // character next to a quest vendor; the AOI sensor then reports the vendor, the subscription manager creates
        // the subscription and (kw.a, object type 68) asks the vendor's quest server for the offers -> 11788 bif.
        String moveTo = opt(a, "moveTo", null);
        if (moveTo != null) {
            String[] p = moveTo.split(",");
            float mx = Float.parseFloat(p[0]), my = Float.parseFloat(p[1]), mz = Float.parseFloat(p[2]);
            long dst = charObj != 0 ? charObj : Guid.make(sessionNode, character, 10023);
            for (int i = 0; i < 3; i++) {
                Object mq = msgs.codec().table().byId(P_MQ).newInstance();
                msgs.set(mq, "vT", Boolean.valueOf(i == 2));
                msgs.set(mq, "vS", Integer.valueOf(i + 1));
                msgs.set(mq, "vU", Integer.valueOf((int) (mx * 65536f)));
                msgs.set(mq, "vV", Integer.valueOf((int) (my * 65536f)));
                msgs.set(mq, "vW", Integer.valueOf((int) (mz * 65536f)));
                msgs.set(mq, "vX", Float.valueOf(0f));
                msgs.set(mq, "vY", Float.valueOf(0f));
                msgs.set(mq, "vZ", Float.valueOf(0f));
                msgs.set(mq, "wa", Float.valueOf(1f));
                Object exx = msgs.create(P_EXX, clientOs, dst);
                msgs.set(exx, "jse", Boolean.FALSE);
                msgs.set(exx, "aQa", mq);
                send(sessionNode, exx);
                Thread.sleep(400);
            }
            long moveDrain = Long.parseLong(opt(a, "moveDrain", "20")) * 1000L;
            log("moved the character to [" + mx + "," + my + "," + mz + "]; draining " + moveDrain / 1000 + " s for the new area of interest");
            drain(moveDrain);
            log("offers after the move: " + offers.size() + " x 11788 bif");
        }
        // [relations 2026-10-21] use=true: "use" every vendor seen, the way the GL's own use chain ends - kcn
        // (SFUseObjectSkill) -> 9240 lco -> dgy (SFUseObjectFO) -> 4872 leg -> css (SFSessionHandler on the
        // character) -> 11777 jeq{ano = client node} to the vendor object (css.java:64-99, dgy.java:297-304).
        // jlu forwards it to its interaction manager (jlu.java:36-39); inn.a(jeq) (inn.java:247-262) explicitly
        // subscribes the client's system OS (bvd.f(cUM, ano, sender OS)) to the inn (65) and its relations, so the
        // 65 / 68 creates and, through kw.a -> jnw.e, the 11787 ipz -> 11788 bif offers follow. Interaction_Manager
        // and Interaction_Logic are "Explicit" in stateobjectdefinitions.xml: AOI alone never sends them.
        if ("true".equals(opt(a, "use", "false"))) {
            List<Long> vs;
            synchronized (vendorObjects) { vs = new ArrayList<Long>(vendorObjects); }
            int max = Integer.parseInt(opt(a, "useMax", "12"));
            long from = sessionGuid != 0 ? sessionGuid : Guid.make(sessionNode, character, 51);
            log("USE: " + vs.size() + " vendor object(s) (ObjectType 96) seen; sending 11777 jeq{ano=" + clientNode + "} from " + Guid.str(from) + " to up to " + max);
            int n = 0;
            for (Long v : vs) {
                if (n++ >= max) break;
                // bT is in the client's numbering (bvd.f: node replaced, OS 15000-49999 kept): the server object is (session node, os, obj)
                long vendor = Guid.make(sessionNode, Guid.os(v.longValue()), Guid.obj(v.longValue()));
                Object jeq = msgs.create(P_JEQ, from, vendor);
                msgs.set(jeq, "jse", Boolean.FALSE);
                msgs.set(jeq, "ano", Integer.valueOf(clientNode));
                log(">> 11777 jeq use vendor " + Guid.str(vendor));
                send(sessionNode, jeq);
            }
            long useDrain = Long.parseLong(opt(a, "useDrain", "15")) * 1000L;
            drain(useDrain);
            log("offers after use: " + offers.size() + " x 11788 bif");
        }
        if ("false".equals(opt(a, "reqs", "true"))) {
            questInfo(6, "false", "quest_set_quest_reqs_check false (SFQuestVerifier.dHr, requirement checks off)");
        }

        // the journal / GM command queries
        questInfo(2, null, "active quests (quest_list_active, journal QuestsDiary)");
        questInfo(1, null, "solved quests (quest_list_solved)");
        questInfo(3, null, "vendors with active quests (quest_list_vendors)");
        questInfo(9, null, "faction counters of solved quests (webgate QuestsDiaryHarvester, filter != Active)");
        questInfo(8, null, "faction counters of active quests (webgate QuestsDiaryHarvester, filter Active)");
        questInfo(7, null, "active quest diary details (webgate QuestsDiaryDetailsHarvester)");

        int rc = 0;
        if (accept) {
            Object[] pick = pickOffer();
            if (pick == null) {
                log("ACCEPT: no vendor in the area of interest offered a quest (no 11788 bif with entries) -> nothing to accept");
                rc = 4;
            } else {
                NodeLink.Frame bf = (NodeLink.Frame) pick[0];
                Object bif = pick[1];
                Object entry = pick[2];
                long questGuid = guidOf(entry);
                String qname = str(call(entry, "aOu"));
                log("ACCEPT: quest '" + qname + "' def " + Guid.str(questGuid) + " offered by quest server " + Guid.str(bf.src)
                        + " (vendor), PSO in offer " + Guid.str(msgs.getGuid(bif, "mu")));
                // lmy.c(ho): from = client interaction logic object, to = the vendor's SFInteractionLogicQuestServer,
                // mu = PSO, mv = the client's system OS (bvd.i(cUM, node)), mt = quest definition GUID (0,0,ID)
                // [relations 2026-10-21] the bif is relayed by the subscription manager (src (300,8,15)) to the client copy of the
                // quest server (dst = (client node, vendor OS, kqj)); lmy.c sends ho to the quest server itself: dst on the GL's node
                long questServer = Guid.os(bf.dst) >= 15000 && Guid.os(bf.dst) < 50000 ? Guid.make(Guid.node(bf.src), Guid.os(bf.dst), Guid.obj(bf.dst)) : bf.src;
                log("ACCEPT: 11785 ho to the quest server " + Guid.str(questServer));
                Object ho = msgs.create(P_HO, Guid.make(clientNode, Guid.os(clientOs), 9), questServer);
                msgs.set(ho, "mt", Long.valueOf(questGuid));
                msgs.set(ho, "mu", Long.valueOf(msgs.getGuid(bif, "mu")));
                msgs.set(ho, "mv", Long.valueOf(clientOs));
                msgs.set(ho, "mw", Boolean.FALSE);
                msgs.set(ho, "mx", Boolean.FALSE);
                msgs.set(ho, "mz", Integer.valueOf(-1));
                send(Guid.node(bf.src), ho);
                log("waiting " + afterMs / 1000 + " s for 11786 ivx (verify result), 2305 heu (chat), 22785 cfw (markers)...");
                drain(afterMs);
                questInfo(2, null, "active quests after the accept");
                questInfo(3, null, "vendors after the accept");
                questInfo(7, null, "diary details after the accept");
                questInfo(5, qname, "quest details by name (quest_list_quest_details)");
            }
        }
        log("frames seen by class: " + counts);
        log("links: " + links.report());
        send(101, cmq(feGuid, gldGuid, account, name, character, clientNode, false));
        Thread.sleep(1500);
        links.close();
        return rc;
    }

    private Object cmq(long from, long to, int account, String name, int character, int clientNode, boolean connect) throws Exception {
        Object m = msgs.create(Msgs.P_CMQ, from, to);
        msgs.set(m, "gP", Integer.valueOf(account));
        msgs.set(m, "gS", name);
        msgs.set(m, "dMT", "");
        msgs.set(m, "dMS", Boolean.FALSE);
        msgs.set(m, "M", Integer.valueOf(character));
        msgs.set(m, "OO", "");
        msgs.set(m, "dMP", Boolean.valueOf(connect));
        msgs.set(m, "dMQ", Integer.valueOf(0));
        msgs.set(m, "NodeID", Integer.valueOf(clientNode));
        msgs.set(m, "dMR", Integer.valueOf(0));
        return m;
    }

    /** 10264 dlt {evw = method, bu = tag, evx = name} to the PSO, then the 10265 lhi with the same tag. */
    private void questInfo(int method, String arg, String what) throws Exception {
        int t = tag++;
        Object d = msgs.create(P_DLT, Guid.make(Guid.node(clientOs), Guid.os(clientOs), 7), psoGuid);
        msgs.set(d, "evw", Integer.valueOf(method));
        msgs.set(d, "bu", Integer.valueOf(t));
        msgs.set(d, "evx", arg == null ? "" : arg);
        log("QUERY evw=" + method + " tag=" + t + ": " + what);
        send(sessionNode, d);
        long end = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < end) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e == null) {
                continue;
            }
            Object o = handleQuiet(e);
            NodeLink.Frame f = (NodeLink.Frame) e[1];
            if (f.proxyId == P_LHI && o != null && msgs.getInt(o, "bu") == t) {
                log("ANSWER evw=" + method + ": " + msgs.describe(o));
                return;
            }
        }
        log("ANSWER evw=" + method + ": NONE within 8 s");
    }

    private Object[] pickOffer() throws Exception {
        for (Object[] of : offers) {
            Object bif = of[1];
            Object arr = msgs.get(bif, "ctV");
            if (arr == null) {
                continue;
            }
            Object[] entries = (Object[]) arr;
            for (Object en : entries) {
                if (en != null && ((Number) call(en, "getType")).intValue() == 1) {
                    return new Object[] {of[0], bif, en};
                }
            }
        }
        return null;
    }

    private void drain(long ms) throws Exception {
        long dEnd = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < dEnd) {
            Object[] e = inbox.poll(200, TimeUnit.MILLISECONDS);
            if (e != null) {
                handle(e);
            }
        }
    }

    /** Logs the frame, reacts to 11035 / 11027; true for 11035. */
    private boolean handle(Object[] e) throws Exception {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        Object o = handleQuiet(e);
        if (o == null) {
            return false;
        }
        if (f.proxyId == P_IBS) {
            sessionGuid = msgs.getGuid(o, "acH");
            psoGuid = msgs.getGuid(o, "kT");
            sessionNode = Guid.node(f.src);
            log("11035 ibs: hbt='" + msgs.get(o, "hbt") + "' iIU(BrowserUrlBase)='" + msgs.get(o, "iIU") + "' OO(CharacterKey)='" + msgs.get(o, "OO")
                    + "' kT(PSO)=" + Guid.str(psoGuid) + " to " + Guid.str(f.dst)
                    + (f.dst == clientOs ? " (= client system OS)" : " (client OS expected " + Guid.str(clientOs) + ")"));
            Object fxc = msgs.create(P_FXC, f.dst, sessionGuid);
            msgs.set(fxc, "jse", Boolean.TRUE);
            send(sessionNode, fxc);
            return true;
        }
        if (f.proxyId == P_DFU && !sentFfx) {
            try {
                charObj = msgs.getGuid(o, "epV");
                log("character object (dfu.epV) = " + Guid.str(charObj));
            } catch (Exception x) {
                log("dfu without epV: " + x);
            }
            Object ffx = msgs.create(P_FFX, f.dst, sessionGuid != 0 ? sessionGuid : f.src);
            msgs.set(ffx, "jse", Boolean.TRUE);
            send(sessionNode != 0 ? sessionNode : Guid.node(f.src), ffx);
            sentFfx = true;
        }
        return false;
    }

    /** Decodes and logs one frame (object creates / state updates only once); records 11788 offers. */
    private Object handleQuiet(Object[] e) {
        NodeLink.Frame f = (NodeLink.Frame) e[1];
        String cls = msgs.name(f.proxyId);
        Integer c = counts.get(cls);
        counts.put(cls, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
        Object o = null;
        String d;
        try {
            o = msgs.decode(f.proxyId, f.payload, f.src, f.dst);
            d = msgs.describe(o);
        } catch (Exception x) {
            d = cls + " (" + f.payload.length + " bytes, " + x + ")";
        }
        if (f.proxyId == P_BIF && o != null) {
            offers.add(new Object[] {f, o});
            try {
                Object arr = msgs.get(o, "ctV");
                int n = arr == null ? 0 : ((Object[]) arr).length;
                StringBuilder sb = new StringBuilder();
                if (arr != null) {
                    Object[] entries = (Object[]) arr;
                    for (int i = 0; i < entries.length; i++) {
                        Object en = entries[i];
                        sb.append("\n      offer: type=").append(call(en, "getType")).append(" def=").append(Guid.str(guidOf(en)))
                          .append(" name='").append(str(call(en, "aOu"))).append("' text='").append(cut(str(call(en, "aOv")), 80))
                          .append("' faction=").append(call(en, "aOz")).append(" rewards=").append(ints(call(en, "aOA")))
                          .append(" x ").append(ints(call(en, "aOB")));
                    }
                }
                log("<< 11788 bif QUEST OFFER from " + Guid.str(f.src) + " to " + Guid.str(f.dst) + ": " + n + " acceptable, ctT(quest ids)="
                        + ints(msgs.get(o, "ctT")) + " ctU(verify results)=" + ints(msgs.get(o, "ctU")) + " mu(PSO)=" + Guid.str(msgs.getGuid(o, "mu")) + sb);
            } catch (Exception x) {
                log("<< 11788 bif (cannot read entries: " + x + ") " + d);
            }
            return o;
        }
        if (f.proxyId == P_BRV && o != null) {
            try {
                int ot = msgs.getInt(o, "ObjectType");
                long bt = msgs.getGuid(o, "bT");
                String k = "brv ObjectType " + ot;
                Integer bc = counts.get(k);
                counts.put(k, Integer.valueOf(bc == null ? 1 : bc.intValue() + 1));
                if (ot == 96) synchronized (vendorObjects) {
                    // the frame src is the subscription manager; the object is bT, in the client's numbering (node = client node)
                    if (vendorObjects.add(Long.valueOf(bt))) log("<< 11033 brv vendor object (96): bT=" + Guid.str(bt) + " resType=" + msgs.getInt(o, "aJE") + " from " + Guid.str(f.src));
                }
                if (ot == 68 || ot == 65 || ot == 62 || ot == 63 || Guid.os(f.src) != Guid.os(psoGuid) && Guid.os(f.src) >= 15000 && Guid.os(f.src) < 16000) {
                    log("<< 11033 brv create: ObjectType=" + ot + " object " + Guid.str(f.src) + " engine bT=" + Guid.str(bt) + " -> " + Guid.str(f.dst));
                }
            } catch (Exception x) {
                log("brv without ObjectType: " + x);
            }
        }
        boolean bulk = f.proxyId == P_BRV || f.proxyId == P_EAC || f.proxyId == 1;
        if (!bulk || c == null) {
            if (d.length() > 500) {
                d = d.substring(0, 500) + "..";
            }
            log("<< node" + e[0] + " " + cls + " " + Guid.str(f.src) + " -> " + Guid.str(f.dst) + " " + d);
        }
        return o;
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
            Object o = handleQuiet(e);
            if (((NodeLink.Frame) e[1]).proxyId == proxyId) {
                return o;
            }
        }
        return null;
    }

    private long guidOf(Object entry) throws Exception {
        return msgs.codec().table().guidValue(call(entry, "getGUID"));
    }

    private static Object call(Object o, String m) throws Exception {
        Method me = o.getClass().getMethod(m, new Class[0]);
        me.setAccessible(true);
        return me.invoke(o, new Object[0]);
    }

    private static String str(Object o) {
        return o == null ? "null" : String.valueOf(o);
    }

    private static String cut(String s, int n) {
        return s == null ? "null" : s.length() > n ? s.substring(0, n) + ".." : s;
    }

    private static String ints(Object o) {
        if (o == null) {
            return "null";
        }
        int[] a = (int[]) o;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            sb.append(i == 0 ? "" : ",").append(a[i]);
        }
        return sb.append(']').toString();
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
