package dfhost.frontend;

import java.io.File;
import java.io.FileInputStream;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.cluster.PosData;
import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [economy test 2026-10-21, notes/economy_test.md] One transport-level simulated client that exercises the economy on a
 * private stack (Source/server_host/tools/econtest_stack.sh, Frontend client port 21700, accounts at access level 16):
 * GM item / skill grants, an NPC shop (use the vendor, buy for gold, sell back), the personal bank (deposit / withdraw,
 * persistence over a logout), crafting at an anvil and harvesting a tree. Test only; no shared class is edited.
 *
 * <pre>
 * java -cp &lt;scratch&gt;;classes;shadow;test1048.jar dfhost.frontend.EconomyTest --port 21700 [--account NAME] [--character M]
 *      --steps gm,tp:3515,226.5,-2697,shop,bank,quit,relog,bankcheck,craft,harvest  [--buy "r_Hammer"] [--sell "r_Wood Axe"]
 * java ... dfhost.frontend.EconomyTest --dump &lt;dbgate dir&gt; &lt;M&gt;     (prints the character storage object (54,M,0): inventory + bank)
 * </pre>
 * Steps (comma separated, executed in order): {@code gm} (/skill_set_level_for_all 100 + /equip of the --equip list),
 * {@code equip:<list>}, {@code tp:x,y,z} (GM quick teleport 16645 gnw FO 6, then the client streams the new position),
 * {@code walk:x,y,z} (only the client position stream), {@code wait:s}, {@code inv} (print the backpack), {@code shop},
 * {@code bank}, {@code bankcheck}, {@code craft}, {@code harvest}, {@code quit} (close the socket; the GL saves after its
 * 40 s logout timer), {@code relog} (wait --relog-wait s, then log in again with the same character).
 */
public final class EconomyTest {
    // proxy ids (Source/catalog/proxy_table.csv)
    static final int P_BRV = 368, P_IBS = 411, P_EXX = 799, P_CGS = 471, P_ES = 474, P_BID = 929, P_GNW = 1352, P_BC = 1376,
            P_HHH = 641, P_GGZ = 15, P_ARD = 569, P_HHJ = 669, P_CMX = 675, P_CTC = 389, P_HQM = 388, P_IVT = 561, P_JVS = 562,
            P_ADP = 649, P_IXW = 653, P_ADY = 654, P_JEQ = 680, P_HEU = 356, P_JAW = 1481;
    // skill / resource ids (gamelogicinfo/skilltree.xml, resourcetree.xml)
    static final int S_USE_OBJECT = 203527855, S_WEAPONSMITHING = 44902916, S_LOGGING = 459640524, S_UNSHEATHE = 655643382;
    static final int R_GOLD = 6919, R_BANK = 101397, R_ANVIL = 100298, R_GLAIVE = 103162, R_TREE = 101522;

    static PrintStream out = System.out;
    static long t0;
    static Msgs msgs;
    static ProxyTable table;
    static int port = 21700;
    static String vendorName = "Eanna the Merchant", bankItem = "r_Leafblade";
    static final Map<String, Integer> resIds = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
    static final Map<Integer, String> resNames = new TreeMap<Integer, String>();
    static final Map<String, Integer> skillIds = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);

    /** One object the client was told about (11033 brv aGI 1), with its latest attributes. */
    static final class Obj {
        long guid; int type, res;
        final Map<String, String> attrs = new TreeMap<String, String>();   // "tj" -> description
        final List<Object> rawLi = new ArrayList<Object>();
        int qty = -1;
        Obj(long g, int t, int r) { guid = g; type = t; res = r; }
        String label() { return Guid.str(guid) + " type " + type + " " + rn(res) + (qty >= 0 ? " x" + qty : ""); }
    }

    /** A shop row of a vendor inventory (63): jf {aGI, GUID, ResourceType, jW, oM, oN} (hzz.java:443-500). */
    static final class Row { long guid; int res, qty; float price; }

    static final class C {
        String account; int lobbyM;
        SelfTest.Login login;
        int node, serverNode, characterId;
        long systemOs, session, playerObj, meshObj;
        float x, y, z, yaw;
        int step = 1, hq = 100, tag = 1;
        boolean closed;
        final Map<Long, Obj> objs = new LinkedHashMap<Long, Obj>();
        final Map<Long, Row> shop = new LinkedHashMap<Long, Row>();
        final java.util.Set<Long> bankItems = new java.util.TreeSet<Long>();
        final List<Object> answers = new ArrayList<Object>();      // decoded answers of interest, in order
        final Map<String, Integer> got = new TreeMap<String, Integer>();
    }

    static String ts() { return String.format("[%6.1f]", (System.currentTimeMillis() - t0) / 1000.0); }
    static String rn(int res) { String n = resNames.get(res); return n == null ? "res " + res : n + "(" + res + ")"; }

    public static void main(String[] args) throws Exception {
        if (args.length >= 3 && args[0].equals("--dump")) { dump(args[1], Integer.parseInt(args[2])); return; }
        if (args.length >= 2 && args[0].equals("--notif")) { for (int i = 1; i < args.length; i++) out.println(args[i] + " = " + notif(Integer.parseInt(args[i]))); return; }
        String account = "econ" + (System.currentTimeMillis() % 100000), steps = "gm,inv";
        String equip = "r_Gold:500;r_Iron Ingot:10;r_Wood:10;r_Wood Axe:1";
        String buy = "r_Hammer", sell = "r_Wood Axe", skills = "s_Weaponsmithing,s_Logging";
        int character = 0, relogWait = 70;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--equip")) equip = args[++i];
            else if (args[i].equals("--buy")) buy = args[++i];
            else if (args[i].equals("--skills")) skills = args[++i];
            else if (args[i].equals("--sell")) sell = args[++i];
            else if (args[i].equals("--vendor")) vendorName = args[++i];
            else if (args[i].equals("--bank-item")) bankItem = args[++i];
            else if (args[i].equals("--relog-wait")) relogWait = Integer.parseInt(args[++i]);
        }
        loadResourceTree();
        table = ProxyTable.loadDefault();
        msgs = new Msgs(new ProxyCodec(table));
        t0 = System.currentTimeMillis();
        C c = new C();
        c.account = account; c.lobbyM = character;
        if (!enter(c)) return;
        for (String st : splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            if (name.equals("gm")) { skillAdd(c, skills, 100f); hold(c, 2000); skillSetAll(c, 100f); hold(c, 2000); equip(c, equip); hold(c, 4000); printInv(c); printSkills(c, skills); }
            else if (name.equals("skills")) printSkills(c, skills);
            else if (name.equals("equip")) { equip(c, arg); hold(c, 4000); printInv(c); }
            else if (name.equals("tp")) { float[] p = vec(arg); teleport(c, p); }
            else if (name.equals("walk")) { float[] p = vec(arg); c.x = p[0]; c.y = p[1]; c.z = p[2]; hold(c, 3000); }
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("inv")) printInv(c);
            else if (name.equals("objs")) dumpObjs(c, arg.length() == 0 ? -1 : Integer.parseInt(arg));
            else if (name.equals("shop")) shop(c, buy, sell);
            else if (name.equals("bank")) bank(c, true);
            else if (name.equals("bankcheck")) bank(c, false);
            else if (name.equals("craft")) craft(c);
            else if (name.equals("harvest")) harvest(c);
            else if (name.equals("quit")) { out.println(ts() + " closing the socket (logout by disconnect)"); c.login.c.close(); c.closed = true; }
            else if (name.equals("relog")) {
                if (!c.closed) { c.login.c.close(); c.closed = true; }
                out.println(ts() + " waiting " + relogWait + " s for the logout save, then logging in again as M=" + c.characterId);
                Thread.sleep(relogWait * 1000L);
                C n = new C(); n.account = c.account; n.lobbyM = c.characterId;
                c = n;
                if (!enter(c)) return;
            } else out.println("unknown step " + st);
        }
        out.println();
        out.println(ts() + " ===== end; received " + c.got);
        if (!c.closed) c.login.c.close();
    }

    static List<String> splitSteps(String s) {
        // steps are comma separated, but tp:/walk: carry x,y,z: re-join the coordinates
        List<String> r = new ArrayList<String>();
        String[] p = s.split(",");
        for (int i = 0; i < p.length; i++) {
            if ((p[i].startsWith("tp:") || p[i].startsWith("walk:")) && i + 2 < p.length) { r.add(p[i] + "," + p[i + 1] + "," + p[i + 2]); i += 2; }
            else r.add(p[i]);
        }
        return r;
    }

    static float[] vec(String s) {
        String[] p = s.split(",");
        return new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) };
    }

    static void loadResourceTree() throws Exception {
        File f = new File(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml"));
        byte[] b = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } } finally { in.close(); }
        String s = new String(b, "UTF-8");
        Matcher m;
        m = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(s);
        while (m.find()) { int id = Integer.parseInt(m.group(2)); resIds.put(m.group(1), id); resNames.put(id, m.group(1)); }
        f = new File(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/skilltree.xml"));
        b = new byte[(int) f.length()];
        in = new FileInputStream(f);
        try { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } } finally { in.close(); }
        m = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(new String(b, "UTF-8"));
        while (m.find()) skillIds.put(m.group(1), Integer.parseInt(m.group(2)));
    }

    static int res(String name) {
        Integer i = resIds.get(name);
        if (i == null) throw new IllegalArgumentException("resource not in the tree: " + name);
        return i;
    }

    // ================================================================== login / world entry

    static String password = "testpass", newFirst, newLast;   // [auction house 2026-10-30] AuctionTest: the stack's dev password, the name of a new character

    static boolean enter(C c) throws Exception {
        c.login = SelfTest.login(port, c.account, password, c.lobbyM);
        if (c.login.resp == null) { out.println(c.account + ": no 2008 (fatal " + c.login.fatal + ")"); return false; }
        c.login.c.s.setSoTimeout(5);
        c.node = c.login.resp.clientNodeId;
        c.serverNode = c.login.resp.value34;
        int s = c.serverNode;
        c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
        dfhost.net.SelfTest.SimClient sc = c.login.c;
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna, "gQ", c.lobbyM == 0 ? 0L : Guid.make(0, c.lobbyM, 0));
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        if (c.lobbyM == 0) {
            Random rnd = new Random();
            Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
            msgs.set(evo, "dSl", SelfTest.characterSheet(newFirst != null ? newFirst : SelfTest.randomName(rnd), newLast != null ? newLast : SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            Record ak = await(c, Msgs.P_AKJ, 90000);
            if (ak == null) { out.println(c.account + ": no 263 akj; got " + c.got); return false; }
            long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
            c.characterId = Guid.os(gq);
            out.println(ts() + " " + c.account + ": character created, 263 akj gQ " + Guid.str(gq));
            Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna2, "gQ", gq);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
            Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
            msgs.set(khi, "M", c.characterId);
            sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        } else {
            c.characterId = c.lobbyM;
        }
        Record ibs = await(c, P_IBS, 90000);
        if (ibs == null) { out.println(c.account + ": no 11035 ibs; got " + c.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = await(c, 50, 30000);
        if (dfu == null) { out.println(c.account + ": no 11027 dfu; got " + c.got); return false; }
        out.println(ts() + " 11027 dfu " + msgs.describe(msgs.decode(dfu.type, dfu.payload, dfu.src, dfu.dst)));
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("%s %s: node%d M=%d server node %d spawn [%.1f,%.1f,%.1f]", ts(), c.account, c.node, c.characterId, c.serverNode, aCl.x, aCl.y, aCl.z));
        hold(c, 4000);
        out.println(ts() + "   player object " + Guid.str(c.playerObj) + ", mesh " + Guid.str(c.meshObj) + ", " + c.objs.size() + " objects announced");
        return true;
    }

    // ================================================================== GM commands (as the chat proxies send them)

    /** /skill_set_level_for_all L: hlg.bt (hlg.java:521-534) -> 11078 bc{bJ = 4624 hhh{ConfigType 9, SkillLevel}} to Ix. */
    static void skillSetAll(C c, float level) throws Exception {
        Object hhh = msgs.create(P_HHH, proxyGuid(c), serverGuid(c, c.playerObj));
        msgs.set(hhh, "ConfigType", 9);
        msgs.set(hhh, "SkillLevel", level);
        Object bc = msgs.create(P_BC, proxyGuid(c), serverGuid(c, c.playerObj));
        msgs.set(bc, "bJ", hhh);
        send(c, bc);
        out.println(ts() + " GM /skill_set_level_for_all " + level + " -> 11078 bc{4624 hhh ConfigType 9}");
    }

    /**
     * /skill_add &lt;name&gt; 100 for each listed skill: hlg.bk (hlg.java:300-329) -> 11078 bc{bJ = 9235 afn{bt 134 f_Create
     * Skill, SourceObjectGUID = TargetObjectGUID = Ix, apl amg[]{SkillType, SkillLevel}, apm true}} (afn to Ix.getOSGUID()).
     */
    static void skillAdd(C c, String names, float level) throws Exception {
        String[] parts = names.split(",");
        Class<?> amgc = Class.forName("amg");
        Object arr = Array.newInstance(amgc, parts.length);
        for (int i = 0; i < parts.length; i++) {
            Integer id = skillIds.get(parts[i].trim());
            if (id == null) throw new IllegalArgumentException("skill not in skilltree.xml: " + parts[i]);
            Constructor<?> k = amgc.getDeclaredConstructor(); k.setAccessible(true);
            Object a = k.newInstance();
            setF(a, "SkillType", id);
            setF(a, "SkillLevel", level);
            Array.set(arr, i, a);
        }
        Object afn = msgs.create(706, proxyGuid(c), Guid.make(c.serverNode, c.characterId, 0));
        msgs.set(afn, "bt", 134);
        msgs.set(afn, "SourceObjectGUID", serverGuid(c, c.playerObj));
        msgs.set(afn, "TargetObjectGUID", serverGuid(c, c.playerObj));
        msgs.set(afn, "apl", arr);
        msgs.set(afn, "apm", Boolean.TRUE);
        Object bc = msgs.create(P_BC, proxyGuid(c), serverGuid(c, c.playerObj));
        msgs.set(bc, "bJ", afn);
        send(c, bc);
        out.println(ts() + " GM /skill_add " + names + " " + level + " -> 11078 bc{9235 afn f_Create Skill}");
    }

    /** /equip "name:qty;...": dra.a(1,false,..) (dra.java:315-327) -> 16644 bid{ConfigType 1, ctM ft[], ctN false, ctO false} to Ix. */
    static void equip(C c, String list) throws Exception {
        String[] parts = list.split(";");
        Class<?> ftc = Class.forName("ft");
        Object arr = Array.newInstance(ftc, parts.length);
        for (int i = 0; i < parts.length; i++) {
            String[] p = parts[i].split(":");
            Constructor<?> k = ftc.getDeclaredConstructor(); k.setAccessible(true);
            Object ft = k.newInstance();
            setF(ft, "ResourceType", res(p[0].trim()));
            setF(ft, "jW", p.length > 1 ? Integer.parseInt(p[1].trim()) : 1);
            Array.set(arr, i, ft);
        }
        Object bid = msgs.create(P_BID, proxyGuid(c), serverGuid(c, c.playerObj));
        msgs.set(bid, "ConfigType", 1);
        msgs.set(bid, "ctM", arr);
        msgs.set(bid, "ctN", Boolean.FALSE);
        msgs.set(bid, "ctO", Boolean.FALSE);
        send(c, bid);
        out.println(ts() + " GM /equip \"" + list + "\" -> 16644 bid");
    }

    /** /gm_quick_teleport_to_position: hba.e (hba.java:1448-1459) -> 16645 gnw{FO 6, hwl quick, Position} to Ix. */
    static void teleport(C c, float[] p) throws Exception {
        Object gnw = msgs.create(P_GNW, proxyGuid(c), serverGuid(c, c.playerObj));
        msgs.set(gnw, "FO", 6);
        msgs.set(gnw, "hwl", Boolean.TRUE);
        msgs.set(gnw, "Position", new spenefett.util.SFVector3(p[0], p[1], p[2]));
        send(c, gnw);
        out.println(ts() + String.format(" GM /gm_quick_teleport_to_position \"[%.1f, %.1f, %.1f]\" -> 16645 gnw FO 6", p[0], p[1], p[2]));
        c.x = p[0]; c.y = p[1]; c.z = p[2];
        hold(c, 4000);
    }

    // ================================================================== shop

    static void shop(C c, String buyName, String sellName) throws Exception {
        int goldBefore = gold(c);
        Obj vendor = null;
        for (Obj o : c.objs.values()) if (o.type == 96 && String.valueOf(o.attrs.get("del#1328")).contains("'" + vendorName + "'")) vendor = o;
        if (vendor == null) { out.println(ts() + " SHOP: no vendor object (ObjectType 96) in view - FAIL"); return; }
        Obj mesh = meshOf(c, vendor);
        out.println(ts() + " SHOP: vendor " + vendor.label() + " mesh " + (mesh == null ? "?" : mesh.label()) + " attrs " + vendor.attrs);
        useObject(c, vendor.guid, mesh == null ? vendor.guid : mesh.guid, mesh == null ? vendor.res : mesh.res, new float[] { c.x, c.y, c.z });
        hold(c, 4000);
        Obj inv63 = first(c, 63), l66 = first(c, 66), l67 = first(c, 67), m65 = first(c, 65);
        out.println(ts() + " SHOP: after use: 65 " + lab(m65) + ", 63 " + lab(inv63) + ", 66 " + lab(l66) + ", 67 " + lab(l67) + ", shop rows " + c.shop.size());
        if (l67 == null || c.shop.isEmpty()) {
            out.println(ts() + " SHOP: the vendor's shop objects did not arrive; trying the direct 11777 jeq to the vendor (the GL's own use-chain end)");
            Object jeq = msgs.create(P_JEQ, Guid.make(c.node, c.characterId, 1000004), serverGuid(c, vendor.guid));
            msgs.set(jeq, "ano", c.node);
            send(c, jeq);
            hold(c, 4000);
            inv63 = first(c, 63); l66 = first(c, 66); l67 = first(c, 67);
            out.println(ts() + " SHOP: after jeq: 63 " + lab(inv63) + ", 66 " + lab(l66) + ", 67 " + lab(l67) + ", shop rows " + c.shop.size());
        }
        for (Row r : c.shop.values()) out.println(String.format("   row %s %s qty %d price %.1f", Guid.str(r.guid), rn(r.res), r.qty, r.price));
        Obj invObj = first(c, 55, c.characterId);
        // ---- buy
        Row want = null;
        int buyRes = res(buyName);
        for (Row r : c.shop.values()) if (r.res == buyRes) want = r;
        if (want == null || l67 == null) out.println(ts() + " BUY: no row for " + buyName + " or no 67 logic - FAIL");
        else {
            int before = count(c, buyRes);
            Object ggz = msgs.create(P_GGZ, Guid.make(c.node, Guid.os(l67.guid), Guid.obj(l67.guid)), serverGuid(c, l67.guid));
            msgs.set(ggz, "hnB", 0);
            msgs.set(ggz, "bu", ++c.tag);
            msgs.set(ggz, "gce", invObj == null ? 0L : invObj.guid);
            msgs.set(ggz, "Mb", serverGuid(c, want.guid));
            msgs.set(ggz, "hnD", 1);
            msgs.set(ggz, "hnE", want.price);
            msgs.set(ggz, "Uk", Guid.make(c.serverNode, c.characterId, 50));
            send(c, ggz);
            out.println(ts() + " BUY: 11781 ggz{hnB 0, Mb " + Guid.str(serverGuid(c, want.guid)) + " " + rn(want.res) + ", qty 1, price " + want.price + ", gce " + (invObj == null ? "?" : Guid.str(invObj.guid)) + "} -> " + Guid.str(serverGuid(c, l67.guid)));
            Object ard = awaitAnswer(c, P_ARD, 8000);
            hold(c, 2000);
            int goldAfter = gold(c);
            out.println(ts() + " BUY: answer " + (ard == null ? "NONE" : msgs.describe(ard)) + "; gold " + goldBefore + " -> " + goldAfter + ", " + buyName + " count " + before + " -> " + count(c, buyRes)
                    + " -> " + (ard != null && Boolean.TRUE.equals(msgs.get(ard, "aXH")) && count(c, buyRes) > before ? "PASS" : "FAIL"));
        }
        // ---- sell
        int sellRes = res(sellName);
        Obj item = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == sellRes) item = o;
        if (item == null || l66 == null) out.println(ts() + " SELL: no " + sellName + " in the backpack or no 66 logic - FAIL");
        else {
            int g0 = gold(c), n0 = count(c, sellRes);
            Class<?> gk = Class.forName("gkw");
            Constructor<?> k = gk.getDeclaredConstructor(); k.setAccessible(true);
            Object it = k.newInstance();
            setF(it, "GUID", table.newGuid(item.guid));
            setF(it, "jW", Math.max(1, item.qty));
            setF(it, "ResourceType", sellRes);
            Object arr = Array.newInstance(gk, 1); Array.set(arr, 0, it);
            Object ggz = msgs.create(P_GGZ, Guid.make(c.node, Guid.os(l66.guid), Guid.obj(l66.guid)), serverGuid(c, l66.guid));
            msgs.set(ggz, "hnB", 0);
            msgs.set(ggz, "bu", ++c.tag);
            msgs.set(ggz, "gce", invObj == null ? 0L : invObj.guid);
            msgs.set(ggz, "hnC", arr);
            msgs.set(ggz, "Uk", Guid.make(c.serverNode, c.characterId, 50));
            send(c, ggz);
            out.println(ts() + " SELL: 11781 ggz{hnC [" + Guid.str(item.guid) + " " + rn(sellRes) + "]} -> " + Guid.str(serverGuid(c, l66.guid)));
            Object ard = awaitAnswer(c, P_ARD, 8000);
            hold(c, 2000);
            out.println(ts() + " SELL: answer " + (ard == null ? "NONE" : msgs.describe(ard)) + "; gold " + g0 + " -> " + gold(c) + ", " + sellName + " count " + n0 + " -> " + count(c, sellRes)
                    + " -> " + (ard != null && Boolean.TRUE.equals(msgs.get(ard, "aXH")) && gold(c) > g0 ? "PASS" : "FAIL"));
        }
        printInv(c);
    }

    /**
     * The client's "use" of an object: 4617 cgs s_Use Object with ConfigType 0x2C (hiv.iY -> evf.a: 4 TargetObjectGUID,
     * 8 IU + TargetResourceType + TargetPosition, 0x20 view Position / Rotation / hT) from the skill's client object to the
     * player object (kcn SFUseObjectSkill on the GL).
     */
    static void useObject(C c, long target, long iu, int targetRes, float[] targetPos) throws Exception {
        Long so = skillObj(c, S_USE_OBJECT);
        long src = so != null ? so : Guid.make(c.node, c.characterId, 1000004);
        int hq = ++c.hq;
        Object cgs = msgs.create(P_CGS, src, serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0x2C);
        msgs.set(cgs, "hQ", hq);
        msgs.set(cgs, "SkillType", S_USE_OBJECT);
        msgs.set(cgs, "TargetObjectGUID", target);
        msgs.set(cgs, "IU", iu);
        msgs.set(cgs, "TargetResourceType", targetRes);
        msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(targetPos[0], targetPos[1], targetPos[2]));
        msgs.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
        msgs.set(cgs, "Rotation", rot(c.yaw));
        msgs.set(cgs, "hT", Double.valueOf(0.5));
        send(c, cgs);
        out.println(ts() + " USE: 4617 cgs{s_Use Object, ConfigType 0x2C, hQ " + hq + ", target " + Guid.str(target) + ", IU " + Guid.str(iu) + ", " + rn(targetRes) + "} from " + Guid.str(src) + (so == null ? " (use-skill object not seen)" : ""));
    }

    // ================================================================== bank

    static final float[] BANK_T19 = { 3569.05f, 226.77f, -2664.04f };

    /** Root container GUID (cdp with dzG 0) listed in an inventory object's attributes (55 player, 95 bank), client node. */
    static long rootContainer(C c, Obj inv) {
        if (inv == null) return 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=0,")) {
                List<Long> g = guidsIn(e.getValue());
                if (!g.isEmpty()) return Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
            }
        return inv.guid;
    }

    static java.util.Set<Long> ownItems(C c) {
        java.util.Set<Long> r = new java.util.TreeSet<Long>();
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30) r.add(o.guid);
        return r;
    }

    /**
     * Personal bank: 4873 hhj{hXS 2 OPEN_PERSONAL_ACCOUNT, bp mesh, aau RESERVED, ResourceType r_Bank, Position} to the
     * player object (agq.java:312-320, aqr.java:843-883) -> 4865 cmx + subscription of the bank objects 115/119/95.
     * deposit=true: move --bank-item (default r_Leafblade) and split 100 gold into the bank. deposit=false (after a
     * relog): list the bank and withdraw everything back into the backpack.
     */
    static void bank(C c, boolean deposit) throws Exception {
        java.util.Set<Long> before = ownItems(c);
        Object hhj = msgs.create(P_HHJ, Guid.make(c.node, c.characterId, 1000004), serverGuid(c, c.playerObj));
        msgs.set(hhj, "hXS", 2);
        msgs.set(hhj, "bp", Guid.make(c.node, 1, 728760932 & 0xfffff));
        msgs.set(hhj, "aau", -1L);
        msgs.set(hhj, "ResourceType", R_BANK);
        msgs.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        msgs.set(hhj, "bu", ++c.tag);
        send(c, hhj);
        out.println(ts() + " BANK: 4873 hhj{OPEN_PERSONAL_ACCOUNT, r_Bank} -> " + Guid.str(serverGuid(c, c.playerObj)));
        Object cmx = awaitAnswer(c, P_CMX, 8000);
        hold(c, 2500);
        out.println(ts() + " BANK: session " + (cmx == null ? "NONE" : msgs.describe(cmx)));
        Obj bankObj = first(c, 115), bankInv = first(c, 95);
        out.println(ts() + " BANK: objects 115 " + lab(bankObj) + ", 119 " + lab(first(c, 119)) + ", 95 " + lab(bankInv) + (bankInv == null ? "" : " attrs " + bankInv.attrs));
        for (Long g : ownItems(c)) if (!before.contains(g)) c.bankItems.add(g);
        printBank(c);
        if (cmx == null || bankInv == null) { out.println(ts() + " BANK: no session / bank inventory - FAIL"); return; }
        long bankRoot = rootContainer(c, bankInv);
        Obj inv = first(c, 55, c.characterId);
        long invRoot = rootContainer(c, inv);
        if (deposit) {
            Obj item = null;
            int itemRes = res(bankItem);
            for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == itemRes && !c.bankItems.contains(o.guid)) item = o;
            if (item != null) {
                java.util.Set<Long> b0 = ownItems(c);
                moveItem(c, serverGuid(c, c.playerObj), item, invRoot, bankRoot, bankInv.guid, 0);
                Object hqm = awaitAnswer(c, P_HQM, 6000);
                hold(c, 1500);
                boolean ok = hqm != null && Boolean.TRUE.equals(msgs.get(hqm, "eAN"));
                for (Long g : ownItems(c)) if (!b0.contains(g)) c.bankItems.add(g);
                if (ok && c.objs.containsKey(item.guid)) c.bankItems.add(item.guid);   // moved in place (same GUID)
                out.println(ts() + " DEPOSIT " + item.label() + ": " + (hqm == null ? "NO 7961 ANSWER" : msgs.describe(hqm)) + " -> " + (ok ? "PASS" : "FAIL"));
            } else out.println(ts() + " DEPOSIT: no " + bankItem + " in the backpack");
            Obj goldObj = goldStack(c);
            if (goldObj != null && goldObj.qty > 100) {
                java.util.Set<Long> b0 = ownItems(c);
                Object ivt = msgs.create(P_IVT, Guid.make(c.node, c.characterId, 10025), serverGuid(c, c.playerObj));
                msgs.set(ivt, "bu", ++c.tag);
                msgs.set(ivt, "FO", 2);
                msgs.set(ivt, "dZf", invRoot);
                msgs.set(ivt, "dZg", goldObj.guid);
                msgs.set(ivt, "jjl", goldObj.qty - 100);
                msgs.set(ivt, "eKO", 100);
                msgs.set(ivt, "dZi", bankRoot);
                msgs.set(ivt, "dZh", bankInv.guid);
                send(c, ivt);
                out.println(ts() + " DEPOSIT gold: 7969 ivt{FO 2 split, dZg " + Guid.str(goldObj.guid) + " x" + goldObj.qty + ", keep " + (goldObj.qty - 100) + ", move 100, dZi " + Guid.str(bankRoot) + ", dZh " + Guid.str(bankInv.guid) + "}");
                Object jvs = awaitAnswer(c, P_JVS, 6000);
                hold(c, 2000);
                for (Long g : ownItems(c)) if (!b0.contains(g)) c.bankItems.add(g);
                out.println(ts() + " DEPOSIT gold: " + (jvs == null ? "no 7970 jvs (sent only on failure)" : msgs.describe(jvs)) + "; backpack gold now " + gold(c));
            }
        } else {
            for (Long g : new ArrayList<Long>(c.bankItems)) {
                Obj o = c.objs.get(g);
                if (o == null) continue;
                moveItem(c, serverGuid(c, bankObj.guid), o, bankRoot, invRoot, inv.guid, 0);
                Object hqm = awaitAnswer(c, P_HQM, 6000);
                hold(c, 1500);
                boolean ok = hqm != null && Boolean.TRUE.equals(msgs.get(hqm, "eAN"));
                if (ok) c.bankItems.remove(g);
                out.println(ts() + " WITHDRAW " + o.label() + ": " + (hqm == null ? "NO 7961 ANSWER" : msgs.describe(hqm)) + " -> " + (ok ? "PASS" : "FAIL"));
            }
        }
        printBank(c);
        printInv(c);
    }

    static void moveItem(C c, long dst, Obj item, long srcContainer, long dstContainer, long dstInventory, int slot) throws Exception {
        Object ctc = msgs.create(P_CTC, Guid.make(c.node, c.characterId, 10025), dst);
        msgs.set(ctc, "dZf", srcContainer);
        msgs.set(ctc, "dZg", item.guid);
        msgs.set(ctc, "dZi", dstContainer);
        msgs.set(ctc, "dZh", dstInventory);
        msgs.set(ctc, "GU", slot);
        msgs.set(ctc, "bu", ++c.tag);
        send(c, ctc);
        out.println(ts() + " MOVE: 7960 ctc -> " + Guid.str(dst) + " {dZf " + Guid.str(srcContainer) + ", dZg " + Guid.str(item.guid) + ", dZi " + Guid.str(dstContainer) + ", dZh " + Guid.str(dstInventory) + ", GU " + slot + "}");
    }

    // ================================================================== crafting / harvesting

    static void craft(C c) throws Exception {
        int before = count(c, R_GLAIVE), g0 = gold(c);
        useObject(c, -1L, Guid.make(c.node, 1, 730857595 & 0xfffff), R_ANVIL, new float[] { c.x, c.y, c.z });
        Object adp = awaitAnswer(c, P_ADP, 6000);
        out.println(ts() + " CRAFT: session " + (adp == null ? "NONE (no 4867 adp)" : msgs.describe(adp)));
        Long so = skillObj(c, S_WEAPONSMITHING);
        long src = so != null ? so : Guid.make(c.node, c.characterId, 1000004);
        Object cgs = msgs.create(P_CGS, src, serverGuid(c, c.playerObj));
        msgs.set(cgs, "ConfigType", 0x10);
        msgs.set(cgs, "hQ", ++c.hq);
        msgs.set(cgs, "SkillType", S_WEAPONSMITHING);
        msgs.set(cgs, "dBD", R_GLAIVE);
        msgs.set(cgs, "dBE", 0);
        send(c, cgs);
        out.println(ts() + " CRAFT: 4617 cgs{s_Weaponsmithing, ConfigType 0x10, dBD r_Glaive} from " + Guid.str(src) + (so == null ? " (skill object not seen)" : ""));
        // s_Weaponsmithing: SFDurationTimerBase 20 s (server/skill/s_weaponsmithing.xml); stand still until the product shows
        long until = System.currentTimeMillis() + 50000;
        while (System.currentTimeMillis() < until && count(c, R_GLAIVE) <= before) hold(c, 1000);
        hold(c, 2000);
        out.println(ts() + " CRAFT: r_Glaive " + before + " -> " + count(c, R_GLAIVE) + ", gold " + g0 + " -> " + gold(c) + ", iron ingot " + count(c, res("r_Iron Ingot")) + ", wood " + count(c, res("r_Wood"))
                + " -> " + (count(c, R_GLAIVE) > before ? "PASS" : "FAIL"));
        printInv(c);
    }

    static void harvest(C c) throws Exception {
        Obj axe = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res("r_Wood Axe")) axe = o;
        if (axe == null) { out.println(ts() + " HARVEST: no r_Wood Axe in the inventory - FAIL"); return; }
        Obj inv = first(c, 55, c.characterId);
        long paperdoll = 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet()) if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { List<Long> g = guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        moveItem(c, serverGuid(c, c.playerObj), axe, rootContainer(c, inv), paperdoll, inv.guid, 0);
        Object hqm = awaitAnswer(c, P_HQM, 5000);
        out.println(ts() + " HARVEST: equip answer " + (hqm == null ? "NONE" : msgs.describe(hqm)));
        Object cgsU = msgs.create(P_CGS, src(c, S_UNSHEATHE), serverGuid(c, c.playerObj));
        msgs.set(cgsU, "ConfigType", 0); msgs.set(cgsU, "hQ", ++c.hq); msgs.set(cgsU, "SkillType", S_UNSHEATHE);
        send(c, cgsU);
        hold(c, 3000);
        int timber0 = count(c, res("r_Timber")), resin0 = count(c, res("r_Resin"));
        for (int i = 0; i < 3; i++) {
            Object cgs = msgs.create(P_CGS, src(c, S_LOGGING), serverGuid(c, c.playerObj));
            msgs.set(cgs, "ConfigType", 0x0C);
            msgs.set(cgs, "hQ", ++c.hq);
            msgs.set(cgs, "SkillType", S_LOGGING);
            msgs.set(cgs, "TargetObjectGUID", -1L);
            msgs.set(cgs, "IU", Guid.make(c.node, 1, 728762791 & 0xfffff));
            msgs.set(cgs, "TargetResourceType", R_TREE);
            msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(c.x + 1.5f, c.y, c.z));
            send(c, cgs);
            out.println(ts() + " HARVEST: 4617 cgs{s_Logging, ConfigType 0x0C, target RESERVED, IU tree, r_Logging Spawn Tree}");
            hold(c, 10000);
        }
        out.println(ts() + " HARVEST: r_Timber " + timber0 + " -> " + count(c, res("r_Timber")) + ", r_Resin " + resin0 + " -> " + count(c, res("r_Resin"))
                + " -> " + (count(c, res("r_Timber")) + count(c, res("r_Resin")) > timber0 + resin0 ? "PASS" : "FAIL"));
        printInv(c);
    }

    static long src(C c, int skill) { Long so = skillObj(c, skill); return so != null ? so : Guid.make(c.node, c.characterId, 1000004); }

    // ================================================================== inventory model

    static Long skillObj(C c, int res) {
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.res == res && o.type != 30) return o.guid;
        return null;
    }

    static Obj first(C c, int type) { for (Obj o : c.objs.values()) if (o.type == type) return o; return null; }
    static Obj first(C c, int type, int os) { for (Obj o : c.objs.values()) if (o.type == type && Guid.os(o.guid) == os) return o; return null; }
    static String lab(Obj o) { return o == null ? "-" : o.label(); }

    static Obj nearest(C c, int type) {
        for (Obj o : c.objs.values()) if (o.type == type) return o;
        return null;
    }

    /**
     * The mesh a vendor relation 1027 (ObjectType 37, lxk tj 1 = vendor, tj 2 = mesh, server-side GUIDs) links to the object;
     * a placeholder Obj (type 13, the vendor's resource) when the mesh itself was not announced.
     */
    static Obj meshOf(C c, Obj o) {
        for (Obj r : c.objs.values()) {
            if (r.type != 37 || r.res != 1027) continue;
            String a = r.attrs.get("lxk#1"), b = r.attrs.get("lxk#2");
            if (a == null || b == null) continue;
            List<Long> ga = guidsIn(a), gb = guidsIn(b);
            if (ga.isEmpty() || gb.isEmpty() || !sameObj(ga.get(0), o.guid)) continue;
            long mesh = Guid.make(c.node, Guid.os(gb.get(0)), Guid.obj(gb.get(0)));
            Obj m = c.objs.get(mesh);
            return m != null ? m : new Obj(mesh, 13, o.res);
        }
        return null;
    }

    static boolean sameObj(long a, long b) { return Guid.os(a) == Guid.os(b) && Guid.obj(a) == Guid.obj(b); }

    static List<Long> guidsIn(String s) {
        List<Long> r = new ArrayList<Long>();
        Matcher m;
        m = Pattern.compile("\\((\\d+),(\\d+),(\\d+)\\)").matcher(s);
        while (m.find()) r.add(Guid.make(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
        return r;
    }

    /** Parent container of an item: the GUID in its attributes that is an own container (best effort, see dumpObjs). */
    static long parentOf(C c, Obj o) {
        String p = o.attrs.get("parent");
        if (p != null) { List<Long> g = guidsIn(p); if (!g.isEmpty()) return g.get(0); }
        Obj inv = first(c, 55, c.characterId);
        return inv == null ? 0 : inv.guid;
    }

    static int count(C c, int res) {
        int n = 0;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res && !inBank(c, o)) n += Math.max(1, o.qty);
        return n;
    }

    static int gold(C c) { return count(c, R_GOLD); }

    static Obj goldStack(C c) {
        Obj best = null;
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == R_GOLD && !inBank(c, o) && (best == null || o.qty > best.qty)) best = o;
        return best;
    }

    static boolean inBank(C c, Obj o) { return c.bankItems.contains(o.guid); }

    static void printInv(C c) {
        StringBuilder sb = new StringBuilder(ts() + " INVENTORY (backpack items):");
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && !inBank(c, o)) sb.append("\n     ").append(o.label()).append(" parent ").append(o.attrs.get("parent"));
        out.println(sb);
    }

    static void printBank(C c) {
        StringBuilder sb = new StringBuilder(ts() + " BANK items:");
        for (Obj o : c.objs.values()) if (o.type == 30 && inBank(c, o)) sb.append("\n     ").append(o.label());
        out.println(sb);
    }

    /** Own skill objects (ObjectType 56, res = skill id, fmq tj 1 = level). */
    static void printSkills(C c, String names) {
        StringBuilder sb = new StringBuilder(ts() + " SKILLS:");
        for (String n : names.split(",")) {
            Integer id = skillIds.get(n.trim());
            Obj so = null;
            for (Obj o : c.objs.values()) if (o.type == 56 && Guid.os(o.guid) == c.characterId && id != null && o.res == id) so = o;
            sb.append(" ").append(n.trim()).append("=").append(so == null ? "MISSING" : String.valueOf(so.attrs.get("fmq#1")));
        }
        out.println(sb);
    }

    static void dumpObjs(C c, int type) {
        for (Obj o : c.objs.values()) if (type < 0 || o.type == type) out.println("   OBJ " + o.label() + " attrs " + o.attrs);
    }

    // ================================================================== plumbing

    static long proxyGuid(C c) { return Guid.make(c.node, c.characterId, 1000004); }
    static long serverGuid(C c, long g) { return Guid.make(c.serverNode, Guid.os(g), Guid.obj(g)); }

    static Object rot(float yaw) throws Exception {
        Class<?> jei = Class.forName("jei");
        Constructor<?> jc = jei.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        return jc.newInstance(0f, (float) Math.sin(yaw / 2), 0f, (float) Math.cos(yaw / 2));
    }

    static void setF(Object o, String name, Object v) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); f.set(o, v); return; } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }

    static Object getF(Object o, String name) {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (Exception ignored) { }
        }
        return null;
    }

    static void send(C c, Object msg) throws Exception {
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(msg)));
    }

    static void sendExx(C c) throws Exception {
        if (c.closed || c.playerObj == 0) return;
        long dst = serverGuid(c, c.playerObj);
        long src = Guid.make(c.node, c.characterId, 1000004);
        Object exx = msgs.create(P_EXX, src, dst);
        Class<?> mqClass = Class.forName("mq");
        Constructor<?> ctor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class, float.class, float.class, float.class, float.class, boolean.class);
        ctor.setAccessible(true);
        float half = c.yaw / 2;
        Object mq = ctor.newInstance(c.step++, (int) (c.x * 65536f), (int) (c.y * 65536f), (int) (c.z * 65536f), 0f, (float) Math.sin(half), 0f, (float) Math.cos(half), false);
        msgs.set(exx, "aQa", mq);
        send(c, exx);
    }

    static void hold(C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; sendExx(c); }
            drain(c, 10);
        }
    }

    static Record await(C c, int type, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            Record r = SelfTest.nextApp(c.login.c, 20);
            if (r != null) { note(c, r); if (r.type == type) return r; }
        }
        return null;
    }

    /** Waits for the next decoded answer of a proxy id that arrives after this call. */
    static Object awaitAnswer(C c, int proxyId, long ms) throws Exception {
        int start = c.answers.size();
        long end = System.currentTimeMillis() + ms, next = 0;
        while (System.currentTimeMillis() < end) {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; sendExx(c); }
            drain(c, 10);
            for (int i = start; i < c.answers.size(); i++) {
                Object a = c.answers.get(i);
                try { if (msgs.codec().classOf(a).id == proxyId) return a; } catch (Exception ignored) { }
            }
        }
        return null;
    }

    static void drain(C c, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        try {
            while ((r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
                note(c, r);
                if (System.currentTimeMillis() >= end) break;
            }
        } catch (java.io.EOFException e) {
            if (!c.closed) { out.println(ts() + " server closed the connection"); c.closed = true; }
        }
    }

    static final java.util.Set<Integer> LOGGED = new java.util.HashSet<Integer>(java.util.Arrays.asList(
            P_ARD, P_CMX, P_HQM, P_JVS, P_ADP, P_IXW, P_HEU, P_JAW, 472 /* aow */, 1110 /* hmh? */));

    static void note(C c, Record r) {
        String k = r.type < 2048 ? msgs.name(r.type) : "t" + r.type;
        Integer n = c.got.get(k);
        c.got.put(k, n == null ? 1 : n + 1);
        try {
            if (r.type == P_BRV) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                int act = msgs.getInt(m, "aGI");
                long bT = msgs.getGuid(m, "bT");
                if (bT == 0) return;
                if (act != 1 && !c.objs.containsKey(bT) && Guid.node(bT) != c.node) bT = Guid.make(c.node, Guid.os(bT), Guid.obj(bT));   // updates name the server copy; the client routes by dst
                { Obj k0 = c.objs.get(bT); String kk = "brv aGI" + act + " type " + (k0 != null ? k0.type : msgs.getInt(m, "ObjectType")) + (Guid.os(bT) == c.characterId ? " own" : ""); Integer nn = c.got.get(kk); c.got.put(kk, nn == null ? 1 : nn + 1); }
                Obj o = c.objs.get(bT);
                if (act == 1 && o == null) {
                    o = new Obj(bT, msgs.getInt(m, "ObjectType"), msgs.getInt(m, "aJE"));
                    c.objs.put(bT, o);
                    if (Guid.os(bT) == c.characterId && o.type == 114 && c.playerObj == 0) c.playerObj = bT;
                    if (Guid.os(bT) == c.characterId && o.type == 13 && c.meshObj == 0) c.meshObj = bT;
                }
                if (act == 2) { if (o != null) { if (VERBOSE || o.type == 30) out.println(ts() + "   REMOVE " + o.label()); c.objs.remove(bT); } return; }
                if (o == null) {
                    if (VERBOSE_UPD) out.println(ts() + "   brv aGI " + act + " for an object never created here: " + Guid.str(bT) + " (src " + Guid.str(r.src) + " dst " + Guid.str(r.dst) + ") Li " + describeLi(msgs.get(m, "Li")));
                    return;
                }
                Object li = msgs.get(m, "Li");
                int cnt = li == null ? 0 : Array.getLength(li);
                for (int i = 0; i < cnt; i++) {
                    Object e = Array.get(li, i);
                    if (e == null) continue;
                    absorb(c, o, e);
                }
                if (act == 1 && (VERBOSE || o.type == 30 || (o.type >= 55 && o.type <= 68) || o.type == 95 || o.type == 96 || o.type == 115 || o.type == 119 || o.type == 97))
                    out.println(ts() + "   CREATE " + o.label() + (VERBOSE_LI ? " Li " + describeLi(li) : ""));
                else if (act == 4 && (o.type == 30 || o.type == 55 || o.type == 95 || o.type == 97) && VERBOSE_UPD)
                    out.println(ts() + "   UPDATE " + o.label() + " Li " + describeLi(li));
            } else if (LOGGED.contains(r.type)) {
                Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                c.answers.add(m);
                String extra = "";
                for (String f : new String[] { "aXI", "aKM" }) { try { int v = msgs.getInt(m, f); if (v >= 0) extra += " " + f + "=" + notif(v); } catch (Exception ignored) { } }
                out.println(ts() + "   << " + msgs.name(r.type) + " " + Guid.str(r.src) + " -> " + Guid.str(r.dst) + " " + msgs.describe(m) + extra);
            } else if (r.type != PosData.JWU && LOG_ALL) {
                out.println(ts() + "   << " + msgs.name(r.type) + " " + Guid.str(r.src) + " -> " + Guid.str(r.dst));
            }
        } catch (Exception e) {
            out.println("   could not inspect " + k + ": " + e);
        }
    }

    /** Folds one Li attribute into the object: shop rows (jf), quantity, parent; everything else by tj. */
    static void absorb(C c, Obj o, Object e) throws Exception {
        String cls = e.getClass().getName();
        Object tjv = getF(e, "tj");
        int tj = tjv instanceof Integer ? (Integer) tjv : -1;
        String d = msgs.describe(e);
        if (cls.equals("jf") && o.type == 63) {
            int aGI = (Integer) getF(e, "aGI");
            long g = table.guidValue(getF(e, "GUID"));
            if ((aGI & 4) != 0) { c.shop.remove(g); return; }
            Row row = c.shop.get(g);
            if (row == null) { row = new Row(); row.guid = g; c.shop.put(g, row); }
            if ((aGI & 1) != 0 || (aGI & 0x80) != 0) row.qty = (Integer) getF(e, "jW");
            if ((aGI & 1) != 0 || (aGI & 0x10) != 0) row.price = (Float) getF(e, "oM");
            if ((aGI & 1) != 0) row.res = (Integer) getF(e, "ResourceType");
            return;
        }
        o.attrs.put(cls + "#" + tj, d);
        if (cls.equals("gpo")) {
            // inventory rows on the inventory object (55 player, 95 bank): {aGI, GUID item, Mc container, jW quantity, ResourceType}
            long g = table.guidValue(getF(e, "GUID"));
            long item = Guid.make(c.node, Guid.os(g), Guid.obj(g));
            Obj it = c.objs.get(item);
            int q = ((Number) getF(e, "jW")).intValue();
            Object fl = getF(e, "aGI");   // [auto ammo 2026-10-23] jW is valid only with the create (1) or quantity (0x80) bit; moves carry 0
            if (it != null && fl instanceof Integer && ((Integer) fl & 0x81) == 0) q = it.qty;
            if (it != null) {
                if (it.qty != q && VERBOSE_UPD) out.println(ts() + "   QTY " + it.label() + " -> " + q + " (gpo on " + Guid.str(o.guid) + " aGI " + getF(e, "aGI") + ")");
                it.qty = q;
                Object mc = getF(e, "Mc");
                if (mc != null) it.attrs.put("parent", Guid.str(table.guidValue(mc)));
            }
        }
        // quantity / parent heuristics are refined from the first exploratory runs (notes/economy_test.md)
        if (o.type == 30 && cls.equals("kyx") && tj == 2) {
            int q = ((Number) getF(e, "Value")).intValue();
            if (o.qty >= 0 && o.qty != q) out.println(ts() + "   QTY " + o.label() + " -> " + q);
            o.qty = q;
        }   // kyx tj 2 = stack quantity (run 1)
        if (PARENT_TJ >= 0 && tj == PARENT_TJ) o.attrs.put("parent", d);
    }

    static Object firstNumber(Object e) {
        for (Class<?> k = e.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getName().equals("tj") || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() == int.class || f.getType() == float.class || f.getType() == long.class) {
                    try { f.setAccessible(true); return f.get(e); } catch (Exception ignored) { }
                }
            }
        }
        return null;
    }

    static final boolean VERBOSE = Boolean.getBoolean("econ.verbose"), VERBOSE_LI = Boolean.getBoolean("econ.li"),
            VERBOSE_UPD = Boolean.getBoolean("econ.upd"), LOG_ALL = Boolean.getBoolean("econ.all");
    static final int QTY_TJ = Integer.getInteger("econ.qtyTj", -1), PARENT_TJ = Integer.getInteger("econ.parentTj", -1);

    /** SFChatConstants$ChatNotificationType name of an ordinal (aXI / aKM fields). */
    static String notif(int n) {
        try {
            Object[] v = Class.forName("spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType").getEnumConstants();
            return n >= 0 && n < v.length ? v[n].toString() : "(none)";
        } catch (Exception e) { return "?" + e; }
    }

    static String describeLi(Object li) {
        if (li == null) return "[]";
        StringBuilder sb = new StringBuilder("[");
        int n = Array.getLength(li);
        for (int i = 0; i < n; i++) { Object e = Array.get(li, i); sb.append(i == 0 ? "" : "; ").append(e == null ? "null" : e.getClass().getName() + " " + msgs.describe(e)); }
        return sb.append(']').toString();
    }

    // ================================================================== storage dump

    /** Prints the character storage object (54,M,0) gf from a COPY of the dbgate's storage journal: inventory kA, bank kB. */
    static void dump(String dbDir, int m) throws Exception {
        File src = new File(dbDir, "storage/objects.dat");
        File tmp = File.createTempFile("econdump", ".dat");
        FileInputStream fin = new FileInputStream(src);
        java.io.FileOutputStream fout = new java.io.FileOutputStream(tmp);
        try { byte[] buf = new byte[65536]; int n; while ((n = fin.read(buf)) > 0) fout.write(buf, 0, n); } finally { fin.close(); fout.close(); }
        dfhost.dbgate.ObjectStore st = new dfhost.dbgate.ObjectStore(tmp);
        table = ProxyTable.loadDefault();
        ProxyCodec codec = new ProxyCodec(table);
        msgs = new Msgs(codec);
        loadResourceTree();
        byte[] b = st.get(Guid.make(54, m, 0));
        if (b == null) { out.println("no (54," + m + ",0) in " + src); return; }
        Object gf = codec.decodeNested(b);
        out.println("(54," + m + ",0) " + gf.getClass().getName() + " " + gf);
        out.println("inventory kA:");
        tree(getF(gf, "kA"), "  ");
        out.println("bank kB:");
        tree(getF(gf, "kB"), "  ");
        st.close();
        tmp.delete();
    }

    static void tree(Object lwx, String ind) {
        if (lwx == null) { out.println(ind + "(null)"); return; }
        out.println(ind + getF(lwx, "lzY") + " x" + getF(lwx, "jW") + " id " + getF(lwx, "ka") + " guid " + (getF(lwx, "Mb") == null ? "-" : getF(lwx, "Mb")));
        Object ch = getF(lwx, "lAa");
        if (ch != null) for (int i = 0; i < Array.getLength(ch); i++) tree(Array.get(ch, i), ind + "  ");
    }
}
