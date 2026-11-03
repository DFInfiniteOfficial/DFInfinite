package dfhost.frontend;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [holdings 2026-10-21, notes/holdings_impl.md] One transport-level simulated client that plays the clan holding flow on
 * the private holdings stack (Source/server_host/tools/holdtest_stack.sh, Frontend 21900, clan web 21901, ADMIN accounts):
 * create a clan through the clan web gate, use an r_Clan Shard at an unowned clan stone (claim), open the clan stone's
 * context menu, enter the build mode and build one structure, check what the client is shown. Built on EconomyTest's
 * plumbing (same package). Test only.
 *
 * <pre>
 * java -cp &lt;scratch&gt;;classes;shadow;test1048.jar dfhost.frontend.HoldingsTest --port 21900 --web http://127.0.0.1:21901
 *      [--account NAME] [--character M] --steps gm,tp:x,y,z,wait:130,clan:Iron Wolves,claim,context,build:CATEGORY_WALLS,quit
 * </pre>
 * Steps (comma separated): everything EconomyTest knows that this class re-implements ({@code gm}, {@code equip:list},
 * {@code tp:x,y,z}, {@code wait:s}, {@code inv}, {@code quit}, {@code relog}), plus {@code city:Name} (teleport to the
 * clan stone of a holding read from xml-files/server/city/*.xml), {@code clan:Name} (create a clan through the web
 * gate), {@code stones} (list the clan stones / clan structures the client was told about), {@code claim} (19975 erh
 * with an r_Clan Shard at the nearest clan stone), {@code context} (4874 lxl on the clan stone -> 4875 jxs menu),
 * {@code build[:index|:CATEGORY]} (4873 BUILD_CITY -> 18694 structure list -> 18714 epg build of one element -> 18695),
 * {@code list} (only the structure list), {@code expect-owned} / {@code expect-built} (PASS/FAIL checks after a relog).
 */
public final class HoldingsTest {
    static final int P_ERH = 1084, P_LXL = 703, P_JXS = 704, P_HHJ = 669, P_DTY = 1034, P_DKF = 1038, P_EPG = 1036, P_HEU = 356,
            P_FRE = 1032, P_BRI = 1081;
    static String web = "http://127.0.0.1:21901";
    static String sessionKey;
    static int fails = 0;
    static Object lastDty;
    static long cityGuid;
    static final Map<String, float[]> STONES = new TreeMap<String, float[]>(String.CASE_INSENSITIVE_ORDER);
    static String clanId;
    static String firstName, lastName;   // --name First_Last for a new character (city build rights test: promote by name)

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }
    static void check(String what, boolean ok) { log((ok ? "PASS " : "FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] args) throws Exception {
        String account = "hold" + (System.currentTimeMillis() % 100000), steps = "gm,inv";
        String equip = "r_Gold:60000;r_Clan Shard:3;r_Module Building:5000";
        int character = 0, relogWait = 70;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--web")) web = args[++i];
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--equip")) equip = args[++i];
            else if (args[i].equals("--relog-wait")) relogWait = Integer.parseInt(args[++i]);
            else if (args[i].equals("--password-file")) EconomyTest.password = readFile(new java.io.File(args[++i])).trim();   // [city conquest 2026-11-01] the stack's dev password, never printed
            else if (args[i].equals("--name")) { String[] nm = args[++i].split("[ _]", 2); firstName = nm[0]; lastName = nm.length > 1 ? nm[1] : "Tester"; }
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        for (int p : new int[] { 944 /* kdh */, 1087 /* tp timed move */, P_ERH, P_JXS, P_DTY, P_DKF, P_FRE, P_BRI, 1083 /* bjj */, 1041 /* kqb */ }) EconomyTest.LOGGED.add(p);
        loadStones();
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!enter(c)) { log("FAIL login"); System.exit(2); }
        for (String st : EconomyTest.splitSteps(steps)) {
            EconomyTest.out.println();
            log("===== step " + st);
            String arg = st.indexOf(':') > 0 ? st.substring(st.indexOf(':') + 1) : "";
            String name = st.indexOf(':') > 0 ? st.substring(0, st.indexOf(':')) : st;
            if (name.equals("gm")) { EconomyTest.equip(c, equip); EconomyTest.hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("equip")) { EconomyTest.equip(c, arg); EconomyTest.hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("tp")) EconomyTest.teleport(c, EconomyTest.vec(arg));
            else if (name.equals("city")) city(c, arg);
            else if (name.equals("wait")) EconomyTest.hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("inv")) EconomyTest.printInv(c);
            else if (name.equals("objs")) EconomyTest.dumpObjs(c, arg.length() == 0 ? -1 : Integer.parseInt(arg));
            else if (name.equals("stones")) stones(c);
            else if (name.equals("rubble")) rubbleCensus(c, arg);
            else if (name.equals("clan")) clan(c, arg);
            else if (name.equals("claim")) claim(c);
            else if (name.equals("context")) context(c);
            else if (name.equals("list")) structureList(c);
            else if (name.equals("build")) build(c, arg);
            else if (name.equals("expect-built")) expectBuilt(c, arg);
            else if (name.equals("built")) built(c, arg);
            // [city build rights 2026-10-23] clan members / ranks / the build permission (notes/holdings_impl.md 9)
            else if (name.equals("say")) { cityMark(c); RecallTest.say(c, arg); EconomyTest.hold(c, 1500); cityLines(c); }
            else if (name.equals("apply")) apply(c, arg);
            else if (name.equals("accept")) accept(c);
            else if (name.equals("promote")) promote(c, arg);
            else if (name.equals("cityweb")) cityWeb(c, arg);
            else if (name.equals("expect-menu")) expectMenu(c, arg);
            else if (name.equals("expect-build")) expectBuild(c, arg);
            else if (name.equals("expect-line")) expectLine(c, arg);
            else if (name.equals("myclan")) myClan(c);
            // [city conquest 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] war, clan vault, conquest notifications
            else if (name.equals("vaultgold")) vaultGold(c, arg);
            else if (name.equals("war")) war(c, arg);
            else if (name.equals("notes")) { EconomyTest.hold(c, 1000); cityLines(c); }
            else if (name.equals("mark")) { cityLines(c); noteMark = c.answers.size(); }
            else if (name.equals("expect-note")) expectNote(c, arg);
            else if (name.equals("expect-no-note")) expectNoNote(c, arg);
            else if (name.equals("expect-owner")) expectOwner(c, arg);
            else if (name.equals("hitstone")) hitStone(c, arg);
            // [city conquest 2026-11-01] use:r_Siege Bindstone Small Item - place a siege stone (s_Use Item, DeathMountTest.useItem)
            else if (name.equals("use")) { DeathMountTest.msgs = EconomyTest.msgs; DeathMountTest.table = EconomyTest.table; DeathMountTest.useItem(c, arg); cityLines(c); }
            else if (name.equals("quit")) { log("closing the socket (logout by disconnect)"); c.login.c.close(); c.closed = true; }
            else if (name.equals("relog")) {
                if (!c.closed) { c.login.c.close(); c.closed = true; }
                log("waiting " + relogWait + " s for the logout save, then logging in again as M=" + c.characterId);
                Thread.sleep(relogWait * 1000L);
                EconomyTest.C n = new EconomyTest.C(); n.account = c.account; n.lobbyM = c.characterId;
                c = n;
                if (!enter(c)) { log("FAIL relog"); System.exit(2); }
            } else log("unknown step " + st);
        }
        EconomyTest.out.println();
        log("===== end; received " + c.got);
        if (!c.closed) c.login.c.close();
        log(fails == 0 ? "ALL PASS" : fails + " FAILURE(S)");
        System.exit(fails == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ login (EconomyTest.enter + the session key)

    static boolean enter(EconomyTest.C c) throws Exception {
        Msgs msgs = EconomyTest.msgs;
        c.login = SelfTest.login(EconomyTest.port, c.account, EconomyTest.password, c.lobbyM);   // default "testpass"; --password-file sets it
        if (c.login.resp == null) { log(c.account + ": no 2008 (fatal " + c.login.fatal + ")"); return false; }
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
            msgs.set(evo, "dSl", SelfTest.characterSheet(firstName != null ? firstName : SelfTest.randomName(rnd), lastName != null ? lastName : SelfTest.randomName(rnd)));
            sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
            Record ak = EconomyTest.await(c, Msgs.P_AKJ, 90000);
            if (ak == null) { log(c.account + ": no 263 akj; got " + c.got); return false; }
            long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
            c.characterId = Guid.os(gq);
            log(c.account + ": character created, 263 akj gQ " + Guid.str(gq));
            Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
            msgs.set(bna2, "gQ", gq);
            sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
            Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
            msgs.set(khi, "M", c.characterId);
            sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        } else {
            c.characterId = c.lobbyM;
        }
        Record ibs = EconomyTest.await(c, EconomyTest.P_IBS, 90000);
        if (ibs == null) { log(c.account + ": no 11035 ibs; got " + c.got); return false; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        sessionKey = String.valueOf(msgs.get(ibsm, "OO"));
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = EconomyTest.await(c, 50, 30000);
        if (dfu == null) { log(c.account + ": no 11027 dfu; got " + c.got); return false; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        log(String.format("%s: node%d M=%d server node %d spawn [%.1f,%.1f,%.1f] session key %s", c.account, c.node, c.characterId, c.serverNode,
                aCl.x, aCl.y, aCl.z, sessionKey == null ? "-" : sessionKey.substring(0, Math.min(6, sessionKey.length())) + ".."));
        EconomyTest.hold(c, 4000);
        log("  player object " + Guid.str(c.playerObj) + ", " + c.objs.size() + " objects announced");
        return true;
    }

    // ------------------------------------------------------------------ holdings data

    /** Clan stone positions of every holding plan (xml-files/server/city/*.xml, the r_clanstone element). */
    static void loadStones() throws Exception {
        java.io.File dir = new java.io.File(dfhost.Home.path("data/dev/dfdata/xml-files/server/city"));
        java.util.regex.Pattern name = java.util.regex.Pattern.compile("<SFCity Name=\"([^\"]*)\"");
        java.util.regex.Pattern stone = java.util.regex.Pattern.compile(
                "ResourceTypeName=\"r_clanstone [a-z]*\">\\s*<SFPosition>\\s*<SFVector3 X=\"([-0-9.]+)\" Y=\"([-0-9.]+)\" Z=\"([-0-9.]+)\"");
        java.io.File[] files = dir.listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            String s = HoldingsTest.readFile(f);
            java.util.regex.Matcher n = name.matcher(s), m = stone.matcher(s);
            if (n.find() && m.find())
                STONES.put(n.group(1), new float[] { Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)) });
        }
    }

    static String readFile(java.io.File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try { int o = 0; while (o < b.length) { int n = in.read(b, o, b.length - o); if (n < 0) break; o += n; } } finally { in.close(); }
        return new String(b, "UTF-8");
    }

    static void city(EconomyTest.C c, String cityName) throws Exception {
        float[] p = STONES.get(cityName);
        if (p == null) { log("FAIL no holding plan named " + cityName); fails++; return; }
        // stand 4 m south of the stone, a little above the ground (the GM teleport clamps to the ground)
        EconomyTest.teleport(c, new float[] { p[0], p[1] + 1.0f, p[2] - 4.0f });
        EconomyTest.hold(c, 4000);
        stones(c);
    }

    static boolean isClanThing(String n) {
        String l = n.toLowerCase();
        return l.startsWith("r_clan") || l.contains("rubble") || l.contains("clanstone");
    }

    static void stones(EconomyTest.C c) {
        Map<String, Integer> byName = new TreeMap<String, Integer>();
        for (EconomyTest.Obj o : c.objs.values()) {
            String n = EconomyTest.resNames.get(o.res);
            if (n == null || !isClanThing(n)) continue;
            String k = n + " (type " + o.type + ")";
            Integer v = byName.get(k);
            byName.put(k, v == null ? 1 : v + 1);
        }
        log("clan objects the client was told about: " + (byName.isEmpty() ? "NONE" : byName.toString()));
    }

    /**
     * [rubble census 2026-10-23, notes/holdings_impl.md 10] rubble[:City|all|cities]: teleport to each holding's clan stone,
     * then to every rubble site farther than 90 m from the points already visited (the plan centre is no good: Aradoth's lies
     * 320 m under the ground), and count, by GUID, what the client is told: wall rubble per "<element> Rubble" name (expected = one per plan element whose rubble type
     * exists in the resource tree) and the clan stone. One machine line per holding:
     * {@code [rubble] city=<name> type=<1|2> expected=<n> present=<n> stone=<n> missing=<name x n;...>}.
     */
    static void rubbleCensus(EconomyTest.C c, String which) throws Exception {
        java.util.Set<String> rubbleNames = new java.util.HashSet<String>();
        for (String n : EconomyTest.resNames.values()) if (n.toLowerCase().endsWith(" rubble")) rubbleNames.add(n.toLowerCase());
        java.util.regex.Pattern head = java.util.regex.Pattern.compile("<SFCity Name=\"([^\"]*)\"[^>]*Type=\"(\\d)\">\\s*<VersionInformation[^>]*>\\s*<SFPosition>\\s*<SFVector3 X=\"([-0-9.E]+)\" Y=\"([-0-9.E]+)\" Z=\"([-0-9.E]+)\"");
        java.util.List<String> order = new java.util.ArrayList<String>();
        String list = HoldingsTest.readFile(new java.io.File(dfhost.Home.path("data/dev/dfdata/xml-files/zones/cities.xml")));
        java.util.regex.Matcher lm = java.util.regex.Pattern.compile("City Filename=\"([^\"]*)\"").matcher(list);
        while (lm.find()) order.add(lm.group(1));
        int totalE = 0, totalP = 0, incomplete = 0, noStone = 0;
        for (String file : order) {
            String s = HoldingsTest.readFile(new java.io.File(dfhost.Home.path("data/dev/dfdata/xml-files/server/city/") + file));
            java.util.regex.Matcher h = head.matcher(s);
            if (!h.find()) { log("[rubble] cannot parse " + file); continue; }
            String name = h.group(1), type = h.group(2);
            if (!(which.length() == 0 || which.equals("all") || (which.equals("cities") && type.equals("1")) || which.equalsIgnoreCase(name))) continue;
            Map<String, Integer> expected = new TreeMap<String, Integer>();
            // every element with its position: <ElementInfo ... ResourceTypeName="x"> <SFPosition><SFVector3 X Y Z>
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("ResourceTypeName=\"([^\"]*)\">\\s*<SFPosition>\\s*<SFVector3 X=\"([-0-9.E]+)\" Y=\"([-0-9.E]+)\" Z=\"([-0-9.E]+)\"").matcher(s);
            int exp = 0;
            java.util.List<float[]> todo = new java.util.ArrayList<float[]>();
            float[] stonePos = null;
            while (m.find()) {
                float[] pos = { Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)), Float.parseFloat(m.group(4)) };
                if (m.group(1).toLowerCase().startsWith("r_clanstone")) stonePos = pos;
                String r = (m.group(1) + " Rubble").toLowerCase();
                if (!rubbleNames.contains(r)) continue;
                Integer v = expected.get(r); expected.put(r, v == null ? 1 : v + 1); exp++;
                todo.add(pos);
            }
            // stand at the clan stone, then at every rubble site farther than 90 m from all points visited so far (union by GUID)
            Map<Long, String> union = new java.util.HashMap<Long, String>();
            java.util.List<float[]> visited = new java.util.ArrayList<float[]>();
            int stones = 0;
            if (stonePos != null) todo.add(0, stonePos);
            for (float[] pos : todo) {
                boolean near = false;
                for (float[] v : visited) if (Math.hypot(v[0] - pos[0], v[2] - pos[2]) < 90) near = true;
                if (near) continue;
                visited.add(pos);
                EconomyTest.teleport(c, new float[] { pos[0], pos[1] + 1.5f, pos[2] });
                EconomyTest.hold(c, visited.size() == 1 ? 5000 : 2500);
                for (EconomyTest.Obj o : c.objs.values()) {
                    String n = EconomyTest.resNames.get(o.res);
                    if (n == null) continue;
                    String l = n.toLowerCase();
                    if (l.startsWith("r_clanstone") || l.endsWith(" rubble")) union.put(o.guid, l);
                }
            }
            Map<String, Integer> seen = new TreeMap<String, Integer>();
            for (String l : union.values()) {
                if (l.startsWith("r_clanstone")) { stones++; continue; }
                Integer v = seen.get(l); seen.put(l, v == null ? 1 : v + 1);
            }
            int present = 0;
            StringBuilder miss = new StringBuilder();
            for (Map.Entry<String, Integer> e : expected.entrySet()) {
                Integer v = seen.get(e.getKey());
                int p = Math.min(v == null ? 0 : v, e.getValue());
                present += p;
                if (p < e.getValue()) miss.append(e.getKey()).append(" x").append(e.getValue() - p).append(';');
            }
            totalE += exp; totalP += present;
            if (present < exp) incomplete++;
            if (stones == 0) noStone++;
            log("[rubble] city=" + name + " type=" + type + " expected=" + exp + " present=" + present + " stone=" + stones + " missing=" + (miss.length() == 0 ? "-" : miss));
        }
        log("[rubble] total expected=" + totalE + " present=" + totalP + " incomplete=" + incomplete + " nostone=" + noStone);
    }

    static EconomyTest.Obj stone(EconomyTest.C c) {
        int city = EconomyTest.res("r_Clanstone City"), hamlet = EconomyTest.res("r_Clanstone Hamlet");
        EconomyTest.Obj best = null;
        for (EconomyTest.Obj o : c.objs.values()) if ((o.res == city || o.res == hamlet) && (best == null || o.type < best.type)) best = o;
        // the clan stone's physical object (not its mesh): ObjectType of the bindstone-like object; print what we pick
        for (EconomyTest.Obj o : c.objs.values()) if (o.res == city || o.res == hamlet) log("  clan stone candidate " + o.label() + " attrs " + o.attrs.keySet());
        return best;
    }

    // ------------------------------------------------------------------ clan creation through the web gate

    static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(5000);
        h.setReadTimeout(30000);
        int st = h.getResponseCode();
        InputStream in = st >= 400 ? h.getErrorStream() : h.getInputStream();
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        if (in != null) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); in.close(); }
        return st + " " + new String(b.toByteArray(), "UTF-8");
    }

    static String between(String s, String a, String b) {
        int i = s.indexOf(a);
        if (i < 0) return null;
        int j = s.indexOf(b, i + a.length());
        return j < 0 ? null : s.substring(i + a.length(), j);
    }

    static String text(String html) {
        return html.replaceAll("(?s)<style.*?</style>", "").replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
    }

    static void clan(EconomyTest.C c, String clanName) throws Exception {
        String base = web + "/?RequestOwner=QETUO&CharacterKey=" + URLEncoder.encode(sessionKey, "UTF-8");
        String p = get(base);
        log("clan start page: " + clip(text(p), 200));
        p = get(base + "&WebGateRequest=60&ClanName=" + URLEncoder.encode(clanName, "UTF-8"));
        EconomyTest.hold(c, 3000);
        String t = text(p);
        log("create clan '" + clanName + "': " + clip(t, 400));
        clanId = between(p, "name='ClanID' value='", "'");
        if (clanId == null) clanId = between(p, "ClanID=", "'");
        if (clanId == null || clanId.length() == 0) {
            p = get(base + "&WebGateRequest=1");
            clanId = between(p, "ClanID=", "'");
            if (clanId == null) clanId = between(p, "ClanID=", "&");
        }
        check("clan '" + clanName + "' created (ClanID " + clanId + ")", clanId != null && clanId.length() > 0);
        if (clanId != null) {
            p = get(base + "&WebGateRequest=37&ClanID=" + clanId);
            log("overview: " + clip(text(p), 300));
        }
        EconomyTest.hold(c, 2000);
    }

    // ------------------------------------------------------------------ claim: use an r_Clan Shard at the clan stone

    static void claim(EconomyTest.C c) throws Exception {
        EconomyTest.Obj st = stone(c);
        EconomyTest.Obj shard = null;
        int shardRes = EconomyTest.res("r_Clan Shard");
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == shardRes) shard = o;
        if (st == null || shard == null) { log("FAIL claim: clan stone " + EconomyTest.lab(st) + ", shard " + EconomyTest.lab(shard)); fails++; return; }
        // gay.t(buk): 19975 erh{aNd = the clan stone object, cJL = the shard item} from the client's clan stone manager to bvd.my = the PSO
        Object erh = EconomyTest.msgs.create(P_ERH, EconomyTest.proxyGuid(c), Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.msgs.set(erh, "aNd", st.guid);
        EconomyTest.msgs.set(erh, "cJL", shard.guid);
        EconomyTest.send(c, erh);
        log("CLAIM: 19975 erh{aNd " + st.label() + ", cJL " + shard.label() + "} -> PSO " + Guid.str(Guid.make(c.serverNode, c.characterId, 50)));
        EconomyTest.hold(c, 8000);
        int left = EconomyTest.count(c, shardRes);
        log("CLAIM: shards left " + left + " (one is consumed on success)");
        EconomyTest.printInv(c);
    }

    // ------------------------------------------------------------------ the clan stone context menu and the build mode

    static int ctx(String name) throws Exception {
        Class<?> e = Class.forName("spenefett.gamelogic.framework.object.session.SFContextConstants$ContextCommandTypes");
        for (Object v : e.getEnumConstants()) if (v.toString().equals(name)) return ((Enum<?>) v).ordinal();
        throw new IllegalArgumentException(name);
    }

    static String ctxName(int ord) {
        try {
            Object[] v = Class.forName("spenefett.gamelogic.framework.object.session.SFContextConstants$ContextCommandTypes").getEnumConstants();
            return ord >= 0 && ord < v.length ? v[ord].toString() : "#" + ord;
        } catch (Exception e) { return "#" + ord; }
    }

    /** The mesh the client would right-click: an object of the clan stone's resource whose type is not the physical one. */
    static long meshOf(EconomyTest.C c, EconomyTest.Obj st) {
        EconomyTest.Obj m = EconomyTest.meshOf(c, st);
        if (m != null) return m.guid;
        for (EconomyTest.Obj o : c.objs.values()) if (o != st && o.res == st.res && o.type == 13) return o.guid;
        return st.guid;
    }

    static int[] context(EconomyTest.C c) throws Exception {
        EconomyTest.Obj st = stone(c);
        if (st == null) { log("FAIL context: no clan stone in view"); fails++; return null; }
        Object lxl = EconomyTest.msgs.create(P_LXL, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(lxl, "bp", meshOf(c, st));
        EconomyTest.msgs.set(lxl, "aau", st.guid);
        EconomyTest.msgs.set(lxl, "ResourceType", st.res);
        EconomyTest.msgs.set(lxl, "bu", ++c.tag);
        EconomyTest.send(c, lxl);
        log("CONTEXT: 4874 lxl{bp mesh, aau " + st.label() + "} -> player object");
        Object jxs = EconomyTest.awaitAnswer(c, P_JXS, 6000);
        int[] menu = jxs == null ? null : (int[]) EconomyTest.msgs.get(jxs, "jTQ");
        StringBuilder sb = new StringBuilder();
        if (menu != null) for (int m : menu) sb.append(' ').append(ctxName(m));
        log("CONTEXT: menu " + (jxs == null ? "NO 4875 ANSWER" : "[" + sb.toString().trim() + "]"));
        return menu;
    }

    static void structureList(EconomyTest.C c) throws Exception {
        EconomyTest.Obj st = stone(c);
        if (st == null) { log("FAIL list: no clan stone in view"); fails++; return; }
        Object hhj = EconomyTest.msgs.create(P_HHJ, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(hhj, "hXS", ctx("BUILD_CITY"));
        EconomyTest.msgs.set(hhj, "bp", meshOf(c, st));
        EconomyTest.msgs.set(hhj, "aau", st.guid);
        EconomyTest.msgs.set(hhj, "ResourceType", st.res);
        EconomyTest.msgs.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        EconomyTest.msgs.set(hhj, "bu", ++c.tag);
        EconomyTest.send(c, hhj);
        log("BUILD MODE: 4873 hhj{BUILD_CITY, aau " + st.label() + "}");
        Object dty = EconomyTest.awaitAnswer(c, P_DTY, 8000);
        lastDty = dty;
        if (dty == null) { log("BUILD MODE: no 18694 structure list"); return; }
        Object[] rows = (Object[]) EconomyTest.msgs.get(dty, "etq");
        Object stoneRow = EconomyTest.msgs.get(dty, "etr");
        cityGuid = EconomyTest.msgs.headerGuid(dty, 0);
        log("BUILD MODE: 18694 dty from city " + Guid.str(cityGuid) + " '" + EconomyTest.msgs.get(dty, "fG") + "': " + (rows == null ? 0 : rows.length)
                + " buildable/built element(s); stone " + row(stoneRow));
        if (rows != null) for (int i = 0; i < rows.length && i < 40; i++) EconomyTest.out.println("      " + row(rows[i]));
    }

    static String row(Object log) {
        if (log == null) return "-";
        Object cat = EconomyTest.getF(log, "aF");
        String catName = String.valueOf(cat);
        try {
            Object[] v = Class.forName("spenefett.gamelogic.framework.object.city.SFCityElementCategory").getEnumConstants();
            catName = v[(Integer) cat].toString();
        } catch (Exception ignored) { }
        return "#" + EconomyTest.getF(log, "kIe") + " " + EconomyTest.rn((Integer) EconomyTest.getF(log, "ResourceType")) + " " + catName
                + " level " + EconomyTest.getF(log, "dvo") + "/" + EconomyTest.getF(log, "dvl") + " at " + EconomyTest.getF(log, "Position");
    }

    /** build[:N | :CATEGORY_x]: build element N (or the first unbuilt one of that category; default CATEGORY_WALLS). */
    static void build(EconomyTest.C c, String arg) throws Exception {
        structureList(c);
        if (lastDty == null) { log("FAIL build: no structure list (not the owner, or the build mode was refused)"); fails++; return; }
        Object[] rows = (Object[]) EconomyTest.msgs.get(lastDty, "etq");
        Object pick = null;
        String want = arg.length() == 0 ? "CATEGORY_WALLS" : arg;
        // [city conquest 2026-11-01] build:<what>@<level> = upgrade (op 1) to that level; <what> may also be part of the resource name
        int target = 0;
        if (want.indexOf('@') > 0) { target = Integer.parseInt(want.substring(want.indexOf('@') + 1)); want = want.substring(0, want.indexOf('@')); }
        for (Object r : rows) {
            int idx = (Integer) EconomyTest.getF(r, "kIe"), lvl = (Integer) EconomyTest.getF(r, "dvo");
            if (lvl != target - 1) continue;
            if (want.matches("\\d+") ? idx == Integer.parseInt(want) : row(r).contains(" " + want + " ") || row(r).toLowerCase().contains(want.toLowerCase())) { pick = r; break; }
        }
        if (pick == null && want.equals("any")) for (Object r : rows) if ((Integer) EconomyTest.getF(r, "dvo") < 0) { pick = r; break; }
        if (pick == null) { log("FAIL build: no unbuilt element matching " + want); fails++; return; }
        int idx = (Integer) EconomyTest.getF(pick, "kIe");
        int modules0 = EconomyTest.count(c, EconomyTest.res("r_Module Building"));
        Object epg = EconomyTest.msgs.create(P_EPG, Guid.make(c.node, c.characterId, 1000004), Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.msgs.set(epg, "kb", cityGuid);
        EconomyTest.msgs.set(epg, "fen", idx);
        EconomyTest.msgs.set(epg, "feo", target);
        EconomyTest.msgs.set(epg, "FO", target > 0 ? 1 : 4);
        EconomyTest.send(c, epg);
        log("BUILD: 18714 epg{city " + Guid.str(cityGuid) + ", element " + row(pick) + ", target level " + target + ", op " + (target > 0 ? "1 upgrade" : "4 build") + "} -> PSO");
        Object dkf = EconomyTest.awaitAnswer(c, P_DKF, 10000);
        int result = dkf == null ? -99 : (Integer) EconomyTest.msgs.get(dkf, "cW");
        log("BUILD: 18695 dkf " + (dkf == null ? "NONE" : "result " + result + " (0 = done)"));
        EconomyTest.hold(c, 20000);   // the structure rises out of the ground for 15 s (jfm.lD)
        int modules1 = EconomyTest.count(c, EconomyTest.res("r_Module Building"));
        log("BUILD: r_Module Building " + modules0 + " -> " + modules1);
        check("build of element #" + idx + " accepted (18695 result 0)", result == 0);
        stones(c);
        structureList(c);
    }

    /**
     * built[:node.os.obj]: 18704 kao to the city (default: the city of the last structure list) -> 18705 kdh{kkI kbx[]}, the
     * game's list of every BUILT element (kfi.cvX: elements with level >= 0, plus the stone), printed one per line.
     */
    static void built(EconomyTest.C c, String arg) throws Exception {
        long city = cityGuid;
        if (arg.length() > 0) { String[] p = arg.split("\\."); city = Guid.make(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])); }
        if (city == 0) { log("FAIL built: no city GUID (run list/build first or give node.os.obj)"); fails++; return; }
        Object kao = EconomyTest.msgs.create(940, Guid.make(c.node, c.characterId, 1000004), city);
        EconomyTest.msgs.set(kao, "bu", ++c.tag);
        long t0 = System.currentTimeMillis();
        EconomyTest.send(c, kao);
        log("BUILT: 18704 kao -> city " + Guid.str(city));
        Object kdh = EconomyTest.awaitAnswer(c, 944, 8000);
        if (kdh == null) { log("BUILT: no 18705 kdh"); check("18705 kdh answered", false); return; }
        long ms = System.currentTimeMillis() - t0;
        Object[] rows = (Object[]) EconomyTest.msgs.get(kdh, "kkI");
        Object[] cats = Class.forName("spenefett.gamelogic.framework.object.city.SFCityElementCategory").getEnumConstants();
        log("BUILT: 18705 kdh from " + Guid.str(EconomyTest.msgs.headerGuid(kdh, 0)) + " after " + ms + " ms, tag " + EconomyTest.msgs.get(kdh, "bu") + ", "
                + (rows == null ? 0 : rows.length) + " built element(s):");
        if (rows != null) for (Object r : rows) {
            int cat = (Integer) EconomyTest.getF(r, "aF");
            EconomyTest.out.println(String.format("      %-34s level %s  %-20s enabled %-5s power %-6s health %s/%s  dvl(field) %s dvm %s jYV %s jYU %s",
                    EconomyTest.rn((Integer) EconomyTest.getF(r, "ResourceType")), EconomyTest.getF(r, "dvo"), cat >= 0 && cat < cats.length ? cats[cat] : "cat " + cat,
                    EconomyTest.getF(r, "Enabled"), EconomyTest.getF(r, "WH"), EconomyTest.getF(r, "jYX"), EconomyTest.getF(r, "jYW"), EconomyTest.getF(r, "dvl"),
                    EconomyTest.getF(r, "dvm"), EconomyTest.getF(r, "jYV"), EconomyTest.getF(r, "jYU")));
        }
        check("18705 kdh lists the built elements", rows != null && rows.length > 0);
    }

    /** expect-built[:N]: the structure list (owner's build mode) shows element N (or any element) at level >= 0 besides the stone. */
    static void expectBuilt(EconomyTest.C c, String arg) throws Exception {
        structureList(c);
        boolean ok = false;
        if (arg.startsWith("r_")) {
            // a fully built element drops out of the structure list (kfi.bYO), so look for its object in the world instead,
            // and require the owner's build mode (the list only comes to the owning clan)
            int res = EconomyTest.res(arg);
            for (EconomyTest.Obj o : c.objs.values()) if (o.res == res) ok = true;
            check("after the restart the holding is still ours (build mode opens: " + (lastDty != null) + ") and " + arg + " stands (client was shown it: " + ok + ")", ok && lastDty != null);
            return;
        }
        if (lastDty != null) {
            Object[] rows = (Object[]) EconomyTest.msgs.get(lastDty, "etq");
            if (rows != null) for (Object r : rows) {
                int idx = (Integer) EconomyTest.getF(r, "kIe"), lvl = (Integer) EconomyTest.getF(r, "dvo");
                if (lvl >= 0 && (arg.length() == 0 || idx == Integer.parseInt(arg))) ok = true;
            }
        }
        check("after the restart the holding is still ours and element " + (arg.length() == 0 ? "(any)" : "#" + arg) + " is still built", ok);
    }

    // ------------------------------------------------------------------ [city build rights 2026-10-23] members, ranks, permission

    static int lineMark = 0;
    static final List<String> CITY_LINES = new ArrayList<String>();

    /** every "[citybuild] ..." notification received since the last look (heu 2305 lines in c.answers) */
    static void cityLines(EconomyTest.C c) {
        for (int i = lineMark; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            if (a == null || !a.getClass().getName().equals("heu")) continue;
            String d = EconomyTest.msgs.describe(a);
            int k = d.indexOf("[citybuild] ");
            if (k >= 0) {
                int e = d.indexOf('\'', k);
                String l = d.substring(k, e < 0 ? d.length() : e);
                CITY_LINES.add(l);
                log("CITYBUILD LINE " + l);
            } else {
                int j = d.indexOf(": '");
                log("NOTIFICATION " + noteType(a) + (j > 0 ? " " + d.substring(j + 2, Math.min(d.length(), j + 300)) : " " + clip(d, 300)));
            }
        }
        lineMark = c.answers.size();
    }

    static int checkedLines = 0;

    static void cityMark(EconomyTest.C c) {
        cityLines(c);
        checkedLines = CITY_LINES.size();
    }

    /** expect-line:TEXT - a [citybuild] line with TEXT arrived since the last say / expect-build step */
    static void expectLine(EconomyTest.C c, String text) {
        cityLines(c);
        boolean ok = false;
        for (int i = checkedLines; i < CITY_LINES.size(); i++) if (CITY_LINES.get(i).contains(text)) ok = true;
        check("a [citybuild] line containing '" + text + "'", ok);
    }

    static String webBase() throws Exception {
        return web + "/?RequestOwner=QETUO&CharacterKey=" + URLEncoder.encode(sessionKey, "UTF-8");
    }

    static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }

    /** the raw XML a clan page carries with raw=true (card "Raw XML") */
    static org.w3c.dom.Document rawXml(String url) throws Exception {
        Thread.sleep(300);   // fin drops a request within 0.1 s of the previous one from the same address
        String p = get(url + "&raw=true");
        String x = between(p, "<pre class='raw'>", "</pre>");
        if (x == null) { log("  no raw XML in " + clip(text(p), 200)); return null; }
        return dfhost.webgate.ClanWebHost.parse(unescape(x));
    }

    static List<org.w3c.dom.Element> elems(org.w3c.dom.Document d, String name) {
        List<org.w3c.dom.Element> out = new ArrayList<org.w3c.dom.Element>();
        if (d == null) return out;
        org.w3c.dom.NodeList l = d.getElementsByTagName(name);
        for (int i = 0; i < l.getLength(); i++) out.add((org.w3c.dom.Element) l.item(i));
        return out;
    }

    static String kid(org.w3c.dom.Element e, String name) {
        org.w3c.dom.NodeList l = e.getElementsByTagName(name);
        return l.getLength() == 0 ? null : l.item(0).getTextContent().trim();
    }

    /** myclan: the start page's ClanID of this character (sets clanId) */
    static void myClan(EconomyTest.C c) throws Exception {
        org.w3c.dom.Document d = rawXml(webBase() + "&WebGateRequest=1");
        List<org.w3c.dom.Element> l = elems(d, "ClanID");
        clanId = l.isEmpty() ? null : l.get(0).getTextContent().trim();
        log("MYCLAN: ClanID " + clanId);
    }

    /** apply:Clan Name - Browse clans (58) -> the clan's ClanID -> ApplyToClanAction (56) */
    static void apply(EconomyTest.C c, String clanName) throws Exception {
        org.w3c.dom.Document d = rawXml(webBase() + "&WebGateRequest=58");
        String id = null;
        for (org.w3c.dom.Element e : elems(d, "Clan")) if (clanName.equalsIgnoreCase(kid(e, "ClanName"))) id = kid(e, "ClanID");
        if (id == null) { check("clan '" + clanName + "' found on Browse clans", false); return; }
        Thread.sleep(300);
        String p = get(webBase() + "&WebGateRequest=56&ClanID=" + id);
        log("APPLY to '" + clanName + "' (ClanID " + id + "): " + clip(text(p), 300));
        EconomyTest.hold(c, 2000);
    }

    /** accept: Recruits (17) -> every applicant -> ApplicationsToClanManagementAction (18) ApplicationState=1 */
    static void accept(EconomyTest.C c) throws Exception {
        if (clanId == null) myClan(c);
        org.w3c.dom.Document d = rawXml(webBase() + "&WebGateRequest=17&ClanID=" + clanId);
        StringBuilder ids = new StringBuilder(), names = new StringBuilder();
        for (org.w3c.dom.Element e : elems(d, "Player")) {
            String id = kid(e, "CharacterID"), n = kid(e, "FullName");
            if (id == null || n == null) continue;
            ids.append(ids.length() > 0 ? ":" : "").append(id);
            names.append(names.length() > 0 ? ":" : "").append(n);
        }
        String states = ids.toString().replaceAll("[^:]+", "5");   // one ApplicationState per target (itu.bJK): SFClanMemberOperations 5 MemberJoin = accept
        log("ACCEPT: applicants " + names);
        if (ids.length() == 0) { check("there are applications to accept", false); return; }
        Thread.sleep(300);
        String p = get(webBase() + "&WebGateRequest=18&ClanID=" + clanId + "&ApplicationState=" + states + "&TargetsCharacterIDS=" + URLEncoder.encode(ids.toString(), "UTF-8")
                + "&TargetsCharacterNameS=" + URLEncoder.encode(names.toString(), "UTF-8"));
        log("ACCEPT: " + clip(text(p), 300));
        EconomyTest.hold(c, 3000);
    }

    /** promote:First Last=RANK - Ranks (15) -> RankManagementAction (16) */
    static void promote(EconomyTest.C c, String arg) throws Exception {
        if (clanId == null) myClan(c);
        String who = arg.substring(0, arg.indexOf('=')).trim();
        int to = dfhost.holdings.CityBuildRanks.parse(arg.substring(arg.indexOf('=') + 1));
        org.w3c.dom.Document d = rawXml(webBase() + "&WebGateRequest=15&ClanID=" + clanId);
        String id = null, cur = null;
        for (org.w3c.dom.Element e : elems(d, "Player")) {
            if (!who.equalsIgnoreCase(kid(e, "FullName"))) continue;
            id = kid(e, "CharacterID");
            cur = kid(e, "RankIndex");
            if (cur == null) cur = String.valueOf(dfhost.holdings.CityBuildRanks.parse(kid(e, "RankName")));
        }
        if (id == null) { check("member '" + who + "' found on the Ranks page", false); return; }
        Thread.sleep(300);
        String p = get(webBase() + "&WebGateRequest=16&ClanID=" + clanId + "&TargetsCharacterIDS=" + id + "&TargetsCharacterNameS=" + URLEncoder.encode(who, "UTF-8")
                + "&TargetsCurrentRanks=" + cur + "&TargetsNewRanks=" + to);
        log("PROMOTE " + who + " " + cur + " -> " + to + ": " + clip(text(p), 300));
        EconomyTest.hold(c, 3000);
    }

    /** cityweb[:RANK] - the clan page "City building" (901), optionally the leader's form with BuildRank=RANK */
    static void cityWeb(EconomyTest.C c, String arg) throws Exception {
        if (clanId == null) myClan(c);
        Thread.sleep(300);
        String p = get(webBase() + "&WebGateRequest=901&ClanID=" + clanId + (arg.length() > 0 ? "&BuildRank=" + URLEncoder.encode(arg, "UTF-8") : ""));
        String t = text(p);
        int i = t.indexOf("City building City building");
        log("CITYWEB" + (arg.length() > 0 ? " set " + arg : "") + ": " + clip(i >= 0 ? t.substring(i) : t, 1500));
        if (arg.length() > 0) {
            int r = dfhost.holdings.CityBuildRanks.parse(arg);
            boolean saved = p.contains("Saved: " + dfhost.holdings.CityBuildRanks.describe(r));
            boolean refused = p.contains("Only the clan leader");
            log("CITYWEB result: " + (saved ? "saved" : refused ? "refused (not the leader)" : "?"));
            CITYWEB_SAVED = saved;
        }
    }

    static boolean CITYWEB_SAVED;

    /** expect-menu:yes|no - the clan stone menu offers BUILD_CITY (open the City Builder) */
    static void expectMenu(EconomyTest.C c, String arg) throws Exception {
        int[] menu = context(c);
        boolean has = false;
        if (menu != null) for (int m : menu) if (ctxName(m).equals("BUILD_CITY")) has = true;
        check("stone menu " + (has ? "offers" : "does not offer") + " BUILD_CITY (want " + arg + ")", has == arg.startsWith("y"));
    }

    /** expect-build:ok|refused[:CATEGORY] - open the builder, try to build one element, check the result */
    static void expectBuild(EconomyTest.C c, String arg) throws Exception {
        String[] a = arg.split(":", 2);
        boolean wantOk = a[0].equals("ok");
        cityMark(c);
        structureList(c);
        EconomyTest.hold(c, 1500);
        cityLines(c);
        if (lastDty == null) { check("structure list (City Builder) opens", false); return; }
        Object[] rows = (Object[]) EconomyTest.msgs.get(lastDty, "etq");
        Object pick = null;
        String want = a.length > 1 ? a[1] : "any";
        if (rows != null) for (Object r : rows) {
            if ((Integer) EconomyTest.getF(r, "dvo") >= 0) continue;
            if (want.equals("any") || row(r).contains(" " + want + " ")) { pick = r; break; }
        }
        if (pick == null) { check("an unbuilt element (" + want + ") to try", false); return; }
        int idx = (Integer) EconomyTest.getF(pick, "kIe");
        int modules0 = EconomyTest.count(c, EconomyTest.res("r_Module Building"));
        Object epg = EconomyTest.msgs.create(P_EPG, Guid.make(c.node, c.characterId, 1000004), Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.msgs.set(epg, "kb", cityGuid);
        EconomyTest.msgs.set(epg, "fen", idx);
        EconomyTest.msgs.set(epg, "feo", 0);
        EconomyTest.msgs.set(epg, "FO", 4);
        EconomyTest.send(c, epg);
        log("BUILD: 18714 epg{element " + row(pick) + ", op 4 build} -> PSO");
        Object dkf = EconomyTest.awaitAnswer(c, P_DKF, 10000);
        int result = dkf == null ? -99 : (Integer) EconomyTest.msgs.get(dkf, "cW");
        EconomyTest.hold(c, wantOk ? 18000 : 2500);
        cityLines(c);
        int modules1 = EconomyTest.count(c, EconomyTest.res("r_Module Building"));
        log("BUILD: 18695 dkf result " + result + ", r_Module Building " + modules0 + " -> " + modules1);
        if (wantOk) check("build accepted (result 0, modules paid)", result == 0 && modules1 < modules0);
        else {
            boolean line = false;
            for (int i = checkedLines; i < CITY_LINES.size(); i++) if (CITY_LINES.get(i).startsWith("[citybuild] refused rank")) line = true;
            check("build refused (result 2, no modules taken, '[citybuild] refused rank' line)", result == 2 && modules1 == modules0 && line);
        }
    }

    // ------------------------------------------------------------------ [city conquest 2026-11-01] war, vault, notifications

    /** vaultgold:N - the original ADMIN /equip_clanvault (dra EQUIP_CLANVAULT = 16644 bid ConfigType 3): N r_Gold into the clan vault */
    static void vaultGold(EconomyTest.C c, String arg) throws Exception {
        Class<?> ftc = Class.forName("ft");
        Object arr = java.lang.reflect.Array.newInstance(ftc, 1);
        java.lang.reflect.Constructor<?> k = ftc.getDeclaredConstructor(); k.setAccessible(true);
        Object ft = k.newInstance();
        EconomyTest.setF(ft, "ResourceType", EconomyTest.res("r_Gold"));
        EconomyTest.setF(ft, "jW", Integer.parseInt(arg.trim()));
        java.lang.reflect.Array.set(arr, 0, ft);
        Object bid = EconomyTest.msgs.create(EconomyTest.P_BID, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(bid, "ConfigType", 3);
        EconomyTest.msgs.set(bid, "ctM", arr);
        EconomyTest.msgs.set(bid, "ctN", Boolean.FALSE);
        EconomyTest.msgs.set(bid, "ctO", Boolean.FALSE);
        EconomyTest.send(c, bid);
        log("GM /equip_clanvault \"r_Gold:" + arg + "\" -> 16644 bid ConfigType 3");
        EconomyTest.hold(c, 3000);
    }

    /** war:Clan Name[=Relation] - Politics (22) lists the clans, ClanPoliticsActionHandler (23) sets Enemy (= declare war: 2000 gold, 5 min timer) */
    static void war(EconomyTest.C c, String arg) throws Exception {
        if (clanId == null) myClan(c);
        String target = arg, rel = "0";
        if (arg.indexOf('=') > 0) { target = arg.substring(0, arg.indexOf('=')); rel = arg.substring(arg.indexOf('=') + 1); }
        org.w3c.dom.Document d = rawXml(webBase() + "&WebGateRequest=22&ClanID=" + clanId);
        String id = null;
        for (org.w3c.dom.Element e : elems(d, "Clan")) if (target.equalsIgnoreCase(kid(e, "ClanName"))) id = kid(e, "ClanID");
        if (id == null) { check("clan '" + target + "' listed on the Politics page", false); return; }
        Thread.sleep(300);
        String p = get(webBase() + "&WebGateRequest=23&ClanID=" + clanId + "&TargetClanID=" + id + "&ClanName=" + URLEncoder.encode(target, "UTF-8")
                + "&PoliticAffiliationType=" + rel);
        log("POLITICS " + target + " (ClanID " + id + ") -> " + rel + ": " + clip(text(p), 500));
        EconomyTest.hold(c, 3000);
        cityLines(c);
    }

    static int noteMark = 0;

    static boolean noteSince(EconomyTest.C c, String text) {
        for (int i = noteMark; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            if (a == null || !a.getClass().getName().equals("heu")) continue;
            String d = EconomyTest.msgs.describe(a) + " " + noteType(a);
            if (d.contains(text)) return true;
        }
        return false;
    }

    static String noteType(Object heu) {
        try { return String.valueOf(heu.getClass().getMethod("Ap").invoke(heu)); } catch (Exception e) { return "?"; }
    }

    /** expect-note:TEXT - a notification (2305 heu: its type name or text) containing TEXT arrived since the last mark step */
    static void expectNote(EconomyTest.C c, String text) throws Exception {
        EconomyTest.hold(c, 1500);
        cityLines(c);
        check("a notification containing '" + text + "'", noteSince(c, text));
    }

    static void expectNoNote(EconomyTest.C c, String text) throws Exception {
        EconomyTest.hold(c, 1500);
        cityLines(c);
        check("no notification containing '" + text + "'", !noteSince(c, text));
    }

    /** expect-owner:City[=yes|no] - the clan's Holdings page (38) lists that holding */
    static void expectOwner(EconomyTest.C c, String arg) throws Exception {
        if (clanId == null) myClan(c);
        String city = arg, want = "yes";
        if (arg.indexOf('=') > 0) { city = arg.substring(0, arg.indexOf('=')); want = arg.substring(arg.indexOf('=') + 1); }
        Thread.sleep(300);
        String t = text(get(webBase() + "&WebGateRequest=38&ClanID=" + clanId));
        boolean has = t.contains(city);
        log("HOLDINGS page: " + clip(t.substring(Math.max(0, t.indexOf("Holdings"))), 400));
        check("clan holdings list " + (has ? "shows" : "does not show") + " " + city + " (want " + want + ")", has == want.startsWith("y"));
    }

    static boolean wielded = false;

    /**
     * hitstone[:N[:resource]] - stand 1.8 m south of the clan stone (or the nearest object of that resource), face it (identity rotation: the disc test takes rotation*(0,0,1) = +Z),
     * wield + draw the r_Leafblade once (DeathMountTest), then N real melee swings (cgs + es, DeathMountTest.swing): the server's
     * disc fan (DiscService, r_Clanstones / r_Control Points are structure targets) decides what is hit.
     */
    static void hitStone(EconomyTest.C c, String arg) throws Exception {
        float[] at = null;   // hitstone:N:resource@x/y/z - an explicit position of the target
        if (arg.indexOf('@') > 0) {
            String[] q = arg.substring(arg.indexOf('@') + 1).split("/");
            at = new float[] { Float.parseFloat(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]) };
            arg = arg.substring(0, arg.indexOf('@'));
        }
        String[] a = arg.split(":", 2);
        int n = a[0].length() == 0 ? 6 : Integer.parseInt(a[0]);
        EconomyTest.Obj target = null;
        if (a.length > 1) {
            int res = EconomyTest.res(a[1]);
            for (EconomyTest.Obj o : c.objs.values()) if (o.res == res && (target == null || o.type > target.type)) target = o;
        } else target = stone(c);
        if (target == null && at == null) { log("FAIL hitstone: no target in view"); fails++; return; }
        float[] p = at != null ? at : posOf(c, target);
        if (p == null) { log("FAIL hitstone: no position for " + target.label()); fails++; return; }
        DeathMountTest.msgs = EconomyTest.msgs; DeathMountTest.table = EconomyTest.table;
        EconomyTest.teleport(c, new float[] { p[0], p[1] + 0.5f, p[2] - 1.8f });
        c.x = p[0]; c.z = p[2] - 1.8f;
        c.yaw = 0f;
        // swords target tg_Creatures only; structures (clan stones, control points, walls) take the siege hammer (s_Siege Hammer,
        // tg_Has Health), as in the original
        if (!wielded) { wieldItem(c, "r_Siege Hammer"); wielded = true; }
        log("HITSTONE: " + n + " swings at " + (target == null ? "position" : target.label()) + String.format(" [%.1f,%.1f,%.1f]", p[0], p[1], p[2]));
        for (int i = 0; i < n; i++) DeathMountTest.swing(c, "s_Siege Hammer");
        cityLines(c);
    }

    /** DeathMountTest.wield for any weapon: /equip it when missing, move it to the weapon hand, s_Unsheathe Object */
    static void wieldItem(EconomyTest.C c, String res) throws Exception {
        EconomyTest.skillAdd(c, "s_Siege Hammer", 100f);   // GM /skill_add: the hammer is only drawn with s_Siege Hammer
        EconomyTest.hold(c, 2000);
        int r = EconomyTest.res(res);
        EconomyTest.Obj item = null;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == r) item = o;
        if (item == null) { EconomyTest.equip(c, res + ":1"); EconomyTest.hold(c, 4000); }
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == r) item = o;
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        if (item == null || inv == null) { log("wield: no " + res + " / inventory"); return; }
        long paperdoll = 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) { List<Long> g = EconomyTest.guidsIn(e.getValue()); paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0))); }
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
        EconomyTest.hold(c, 2500);
        DeathMountTest.skill(c, "s_Unsheathe Object");
    }

    static float[] posOf(EconomyTest.C c, EconomyTest.Obj o) {
        float[] p = STONES.get(nearestCity(c));
        if (o.res == EconomyTest.res("r_Clanstone City") || o.res == EconomyTest.res("r_Clanstone Hamlet")) return p;
        Object v = o.attrs.get("pos");
        if (v instanceof String) {
            String[] q = ((String) v).replaceAll("[\\[\\]]", "").split(",");
            try { return new float[] { Float.parseFloat(q[0].trim()), Float.parseFloat(q[1].trim()), Float.parseFloat(q[2].trim()) }; } catch (Exception ignored) { }
        }
        return null;
    }

    static String nearestCity(EconomyTest.C c) {
        String best = null; double bd = Double.MAX_VALUE;
        for (Map.Entry<String, float[]> e : STONES.entrySet()) {
            double d = Math.hypot(e.getValue()[0] - c.x, e.getValue()[2] - c.z);
            if (d < bd) { bd = d; best = e.getKey(); }
        }
        return best;
    }

    static String clip(String s, int n) { return s == null ? "" : s.length() <= n ? s : s.substring(0, n) + ".."; }

    @SuppressWarnings("unused")
    private static List<String> unused() { return new ArrayList<String>(); }
}
