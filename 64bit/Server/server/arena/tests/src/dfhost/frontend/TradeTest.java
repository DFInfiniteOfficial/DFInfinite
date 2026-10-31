package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [tradesave 2026-10-30, notes/parity_tradesave.md] TEST ONLY. A player-to-player trade between two transport-level clients on the
 * STAGING arena, driven like the server's trade window (idp / evv): A opens the trade (4873 hhj START_PLAYER_TRADE on B's player),
 * B accepts the dialog (18180 hzt ACCEPT), each puts its offer into its own trade storage (7960 ctc / 7969 ivt split), each
 * confirms (18440 ew{ib, ic = own offer, id = other's offer}), the server swaps. Other lines are ArenaTest steps.
 * <pre>
 *   A trade B ITEM GOLD       A offers one ITEM, B offers GOLD gold
 *   A count ITEM [N]          A's own count of ITEM (backpack, own containers); with N: PASS when equal
 *   A quit                    close A's socket (the GL logs A out and saves after its 40 s timer)
 *   A loot                    [tradesave2] use the newest player corpse A sees ("... rests in peace") and take every item (7960 ctc)
 *   marker TEXT               "MARKER TEXT" line (the runner waits for it, e.g. to kill -9 the GL)
 * </pre>
 * java -cp tradetest:arena/tests/classes:classes_arena:classes:shadow:test1048.jar dfhost.frontend.TradeTest --port 23000 --config arena_mode.properties --script file
 */
public final class TradeTest {
    static final int P_HHJ = 669, P_GIV = 738, P_HZT = 749, P_CJS = 651, P_LDF = 801, P_EW = 802, P_IXW = 653, P_CTC = 389, P_IVT = 561, P_HQM = 388, P_JVS = 562;
    static final int START_PLAYER_TRADE = 5;
    static int pass, fail;

    static void check(boolean ok, String what) {
        if (ok) pass++; else fail++;
        ArenaTest.log((ok ? "CHECK PASS " : "CHECK FAIL ") + what);
    }

    public static void main(String[] args) throws Exception {
        String script = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--script")) script = args[++i];
            else if (args[i].equals("--config")) {
                ArenaTest.cfgPath = args[++i];
                ArenaTest.cfg.load(new java.io.FileInputStream(ArenaTest.cfgPath));
            }
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        for (int p : new int[] { P_GIV, P_CJS, P_LDF, P_EW, P_IXW, P_HQM, P_JVS }) EconomyTest.LOGGED.add(p);
        try {
            java.lang.reflect.Constructor<?> k = Class.forName("ahl").getDeclaredConstructor();
            k.setAccessible(true);
            ArenaTest.ahlId = EconomyTest.msgs.codec().classOf(k.newInstance()).id;
            EconomyTest.LOGGED.add(ArenaTest.ahlId);
        } catch (Throwable t) {
            ArenaTest.log("no ahl proxy id: " + t);
        }
        BufferedReader r = new BufferedReader(new FileReader(script));
        String l;
        while ((l = r.readLine()) != null) {
            l = l.trim();
            if (l.length() == 0 || l.startsWith("#")) continue;
            EconomyTest.out.println();
            ArenaTest.log("===== " + l);
            try {
                if (!step(l)) ArenaTest.step(l);
            } catch (Throwable t) {
                check(false, "step '" + l + "' threw " + t);
                t.printStackTrace(EconomyTest.out);
            }
            EconomyTest.out.flush();
        }
        EconomyTest.out.println();
        ArenaTest.log("==== SUMMARY: checks " + pass + " PASS, " + fail + " FAIL; ArenaTest steps " + ArenaTest.passes + " PASS, " + ArenaTest.fails + " FAIL");
        for (EconomyTest.C c : ArenaTest.clients.values()) try { c.login.c.close(); } catch (Throwable t) { }
        EconomyTest.out.flush();
        System.exit(0);
    }

    static String lab(EconomyTest.C c) { return ArenaTest.label.get(c); }

    static boolean step(String l) throws Exception {
        String[] w = l.split("\\s+", 3);
        if (w[0].equals("marker")) { ArenaTest.log("MARKER " + l.substring(7).trim()); EconomyTest.out.flush(); return true; }
        if (w.length < 2) return false;
        EconomyTest.C c = ArenaTest.clients.get(w[0]);
        if (c == null) return false;
        String verb = w[1], arg = w.length > 2 ? w[2].trim() : "";
        if (verb.equals("trade")) {
            String[] p = arg.split("\\s+");
            String item = arg.substring(arg.indexOf(' ') + 1, arg.lastIndexOf(' ')).trim();
            trade(c, ArenaTest.clients.get(p[0]), item, Integer.parseInt(p[p.length - 1]));
        } else if (verb.equals("count")) {
            int sp = arg.lastIndexOf(' ');
            String item = arg;
            Integer want = null;
            if (sp > 0) { try { want = Integer.valueOf(arg.substring(sp + 1).trim()); item = arg.substring(0, sp).trim(); } catch (NumberFormatException e) { item = arg; } }
            int n = count(c, EconomyTest.res(item));
            if (want == null) ArenaTest.log(lab(c) + " COUNT " + item + " = " + n);
            else check(n == want.intValue(), lab(c) + " COUNT " + item + " = " + n + " (want " + want + ")");
            dumpInv(c);
        } else if (verb.equals("cfg")) {     // GM /config_* (16648 fff): 20 skip spawn protection, 11 enter gank mode (as DeathMountTest)
            String[] q = arg.split(" +");
            Object fff = EconomyTest.msgs.create(579, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(fff, "ConfigType", Integer.parseInt(q[0]));
            EconomyTest.msgs.set(fff, "aS", Boolean.valueOf(q[1]));
            EconomyTest.send(c, fff);
            ArenaTest.log(lab(c) + " GM /config " + q[0] + " = " + q[1]);
            ArenaTest.pump(1500);
        } else if (verb.equals("loot")) {
            loot(c);
        } else if (verb.equals("quit")) {
            c.login.c.close();
            c.closed = true;
            ArenaTest.log(lab(c) + " QUIT (socket closed; the GL saves after its logout timer)");
        } else return false;
        return true;
    }

    // ------------------------------------------------------------------ inventory view

    /** Containers that belong to c: every object of c's object space that is not an item, plus c's own inventories. */
    static boolean ownContainer(EconomyTest.C c, long g) {
        return Guid.os(g) == c.characterId;
    }

    /** Items whose parent is one of c's own containers (or without a parent attribute: own object space), not in the bank, not in a trade window. */
    static int count(EconomyTest.C c, int res) {
        int n = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (o.type == 30 && o.res == res && inOwnBackpack(c, o)) n += Math.max(1, o.qty);
        return n;
    }

    static java.util.Set<Long> windowRoots = new java.util.HashSet<Long>();
    static java.util.Set<Long> inWindow = new java.util.HashSet<Long>();            // obj*1000003+os of items in a trade window
    static java.util.Map<EconomyTest.C, java.util.Set<Long>> received = new java.util.HashMap<EconomyTest.C, java.util.Set<Long>>();

    static boolean inOwnBackpack(EconomyTest.C c, EconomyTest.Obj o) {
        String p = o.attrs.get("parent");
        if (c.bankItems.contains(o.guid)) return false;
        long key = Guid.obj(o.guid) * 1000003L + Guid.os(o.guid);
        if (inWindow.contains(key)) return false;
        java.util.Set<Long> rc = received.get(c);
        if (rc != null && rc.contains(key)) return true;
        if (p == null) return Guid.os(o.guid) == c.characterId;
        List<Long> g = EconomyTest.guidsIn(p);
        if (g.isEmpty()) return Guid.os(o.guid) == c.characterId;
        long pg = g.get(0);
        for (Long w : windowRoots) if (EconomyTest.sameObj(w, pg)) return false;
        return ownContainer(c, pg);
    }

    static void dumpInv(EconomyTest.C c) {
        StringBuilder b = new StringBuilder();
        for (EconomyTest.Obj o : c.objs.values()) if (o.type == 30 && inOwnBackpack(c, o)) b.append("\n     ").append(o.label()).append(" parent ").append(o.attrs.get("parent"));
        ArenaTest.log(lab(c) + " M=" + c.characterId + " backpack:" + b);
    }

    // ------------------------------------------------------------------ [tradesave2] corpse loot (as DeathMountTest openCorpse / loot)

    static void loot(EconomyTest.C c) throws Exception {
        EconomyTest.Obj corpse = null;
        for (EconomyTest.Obj o : c.objs.values()) for (String v : o.attrs.values()) if (v.contains("rests in peace")) { if (corpse == null || o.guid > corpse.guid) corpse = o; break; }
        if (corpse == null) { check(false, lab(c) + " LOOT: no player corpse in view"); return; }
        EconomyTest.Obj mesh = EconomyTest.meshOf(c, corpse);
        if (mesh == null) for (EconomyTest.Obj o : c.objs.values()) if (o.type == 13 && Guid.os(o.guid) == Guid.os(corpse.guid) && o != corpse) mesh = o;
        int a0 = c.answers.size();
        EconomyTest.useObject(c, corpse.guid, mesh == null ? corpse.guid : mesh.guid, corpse.res, new float[] { c.x, c.y, c.z });
        ArenaTest.pump(4000);
        ArenaTest.log(lab(c) + " LOOT: corpse " + corpse.label() + " " + corpse.attrs.get("del#1328") + ", session " + lastAnswer(c, "cmx", a0));
        int cos = Guid.os(corpse.guid);
        EconomyTest.Obj cinv = null;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == cos && o.type == 95) cinv = o;
        if (cinv == null) { check(false, lab(c) + " LOOT: no corpse inventory"); return; }
        long croot = EconomyTest.rootContainer(c, cinv);
        java.util.Set<Long> listed = new java.util.HashSet<Long>();
        for (Map.Entry<String, String> e : cinv.attrs.entrySet()) {
            if (!e.getKey().startsWith("gpo#")) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("GUID=\\((\\d+),(\\d+),(\\d+)\\)").matcher(e.getValue());
            if (m.find()) listed.add(Guid.make(c.node, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
        }
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        long invRoot = EconomyTest.rootContainer(c, inv);
        int ok = 0, tried = 0;
        for (EconomyTest.Obj o : new ArrayList<EconomyTest.Obj>(c.objs.values())) {
            if (o.type != 30 || !listed.contains(o.guid)) continue;
            tried++;
            int b0 = c.answers.size();
            EconomyTest.moveItem(c, EconomyTest.serverGuid(c, corpse.guid), o, croot, invRoot, inv.guid, 0);
            Object hqm = waitAnswer(c, "hqm", b0, 5000);
            boolean good = hqm != null && Boolean.TRUE.equals(EconomyTest.msgs.get(hqm, "eAN"));
            if (good) { ok++; java.util.Set<Long> rc = received.get(c); if (rc == null) received.put(c, rc = new java.util.HashSet<Long>()); rc.add(Guid.obj(o.guid) * 1000003L + Guid.os(o.guid)); }
            ArenaTest.log(lab(c) + " LOOT " + o.label() + ": " + (hqm == null ? "no 7961" : EconomyTest.msgs.describe(hqm)));
        }
        check(tried > 0 && ok == tried, lab(c) + " LOOT: " + ok + "/" + tried + " items taken from " + corpse.label());
        dumpInv(c);
    }

    // ------------------------------------------------------------------ the trade

    static Object lastAnswer(EconomyTest.C c, String cls, int from) {
        Object r = null;
        for (int i = from; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals(cls)) r = c.answers.get(i);
        return r;
    }

    static Object waitAnswer(EconomyTest.C c, String cls, int from, long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Object r;
        while ((r = lastAnswer(c, cls, from)) == null && System.currentTimeMillis() < end) ArenaTest.pump(200);
        return r;
    }

    static EconomyTest.Obj ownItem(EconomyTest.C c, int res) {
        EconomyTest.Obj best = null;
        for (EconomyTest.Obj o : c.objs.values()) if (o.type == 30 && o.res == res && inOwnBackpack(c, o) && (best == null || o.qty > best.qty)) best = o;
        return best;
    }

    /** The trade storage's inventory object (an object with a root container cdp#..dzG=0) in the object space of storage s. */
    static EconomyTest.Obj windowInventory(EconomyTest.C c, long storage, java.util.Set<Long> before) {
        EconomyTest.Obj best = null;
        for (EconomyTest.Obj o : c.objs.values()) {
            if (before.contains(o.guid)) continue;
            boolean root = false;
            for (Map.Entry<String, String> e : o.attrs.entrySet()) if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=0,")) root = true;
            if (!root) continue;
            if (Guid.os(o.guid) == Guid.os(storage) && Guid.obj(o.guid) == Guid.obj(storage)) return o;
            if (best == null && Guid.os(o.guid) == Guid.os(storage)) best = o;
        }
        return best;
    }

    static Object gkw(EconomyTest.Obj o) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName("gkw").getDeclaredConstructor();
        k.setAccessible(true);
        Object g = k.newInstance();
        EconomyTest.setF(g, "GUID", new spenefett.util.SFGUID(0, Guid.os(o.guid), Guid.obj(o.guid)));
        EconomyTest.setF(g, "ResourceType", o.res);
        EconomyTest.setF(g, "jW", Math.max(1, o.qty));
        return g;
    }

    static Object gkwArray(List<EconomyTest.Obj> items) throws Exception {
        Class<?> k = Class.forName("gkw");
        Object a = java.lang.reflect.Array.newInstance(k, items.size());
        List<Object> l = new ArrayList<Object>();
        for (EconomyTest.Obj o : items) l.add(gkw(o));
        java.util.Collections.sort(l, new java.util.Comparator<Object>() {
            public int compare(Object x, Object y) { return ((Comparable) EconomyTest.getF(x, "GUID")).compareTo(EconomyTest.getF(y, "GUID")); }
        });
        for (int i = 0; i < l.size(); i++) java.lang.reflect.Array.set(a, i, l.get(i));
        return a;
    }

    /** Items the client sees inside the trade window whose inventory is inv (parent = its root container). */
    static List<EconomyTest.Obj> windowItems(EconomyTest.C c, EconomyTest.Obj inv) {
        List<EconomyTest.Obj> r = new ArrayList<EconomyTest.Obj>();
        if (inv == null) return r;
        long root = EconomyTest.rootContainer(c, inv);
        for (EconomyTest.Obj o : c.objs.values()) {
            if (o.type != 30) continue;
            String p = o.attrs.get("parent");
            if (p == null) continue;
            List<Long> g = EconomyTest.guidsIn(p);
            if (!g.isEmpty() && (EconomyTest.sameObj(g.get(0), root) || EconomyTest.sameObj(g.get(0), inv.guid))) r.add(o);
        }
        return r;
    }

    static void trade(EconomyTest.C a, EconomyTest.C b, String item, int gold) throws Exception {
        int aItem0 = count(a, EconomyTest.res(item)), aGold0 = count(a, EconomyTest.R_GOLD), bItem0 = count(b, EconomyTest.res(item)), bGold0 = count(b, EconomyTest.R_GOLD);
        ArenaTest.log(String.format("TRADE before: %s %s=%d gold=%d | %s %s=%d gold=%d", lab(a), item, aItem0, aGold0, lab(b), item, bItem0, bGold0));
        java.util.Set<Long> beforeA = new java.util.HashSet<Long>(a.objs.keySet()), beforeB = new java.util.HashSet<Long>(b.objs.keySet());
        int a0 = a.answers.size(), b0 = b.answers.size();
        // 1. A: context command "Start trade" on B's player (agq START_PLAYER_TRADE -> aqr.a(hhj) -> aqr.y -> evv.C)
        EconomyTest.Obj bPlayer = b.objs.get(b.playerObj);
        Object hhj = EconomyTest.msgs.create(P_HHJ, Guid.make(a.node, a.characterId, 1000004), EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(hhj, "hXS", START_PLAYER_TRADE);
        EconomyTest.msgs.set(hhj, "bp", Guid.make(a.node, Guid.os(b.meshObj), Guid.obj(b.meshObj)));
        EconomyTest.msgs.set(hhj, "aau", Guid.make(a.node, Guid.os(b.playerObj), Guid.obj(b.playerObj)));
        EconomyTest.msgs.set(hhj, "ResourceType", bPlayer == null ? 1 : bPlayer.res);
        EconomyTest.msgs.set(hhj, "Position", new spenefett.util.SFVector3(b.x, b.y, b.z));
        EconomyTest.msgs.set(hhj, "bu", ++a.tag);
        EconomyTest.send(a, hhj);
        ArenaTest.log(lab(a) + " 4873 hhj START_PLAYER_TRADE -> " + lab(b) + " player " + Guid.str(b.playerObj) + " mesh " + Guid.str(b.meshObj) + " res " + (bPlayer == null ? "?" : bPlayer.res));
        // 2. B: the invitation dialog (18179 giv) -> ACCEPT (18180 hzt dyz eKV 0)
        Object giv = waitAnswer(b, "giv", b0, 8000);
        if (giv == null) { check(false, "trade: " + lab(b) + " got no 18179 giv invitation"); return; }
        Object dlg = EconomyTest.msgs.get(giv, "hpu");
        Object dyz = Class.forName("dyz").getConstructor(spenefett.util.SFGUID.class, int.class).newInstance(EconomyTest.getF(dlg, "abu"), 0);
        Object hzt = EconomyTest.msgs.create(P_HZT, EconomyTest.msgs.headerGuid(giv, 1), EconomyTest.msgs.headerGuid(giv, 0));
        EconomyTest.msgs.set(hzt, "dAn", dyz);
        EconomyTest.send(b, hzt);
        ArenaTest.log(lab(b) + " 18180 hzt ACCEPT (" + EconomyTest.msgs.describe(giv) + ")");
        // 3. both: 4871 cjs (dGT own trade storage, dGU the other's)
        Object cjsA = waitAnswer(a, "cjs", a0, 8000), cjsB = waitAnswer(b, "cjs", b0, 8000);
        if (cjsA == null || cjsB == null) { check(false, "trade: session not set up (cjs " + lab(a) + " " + cjsA + ", " + lab(b) + " " + cjsB + ")"); return; }
        ArenaTest.pump(2500);
        ArenaTest.log(lab(a) + " cjs " + EconomyTest.msgs.describe(cjsA) + " src " + Guid.str(EconomyTest.msgs.headerGuid(cjsA, 0)) + " dst " + Guid.str(EconomyTest.msgs.headerGuid(cjsA, 1)));
        ArenaTest.log(lab(b) + " cjs " + EconomyTest.msgs.describe(cjsB) + " src " + Guid.str(EconomyTest.msgs.headerGuid(cjsB, 0)) + " dst " + Guid.str(EconomyTest.msgs.headerGuid(cjsB, 1)));
        long aOwnSt = EconomyTest.msgs.getGuid(cjsA, "dGT"), aOtherSt = EconomyTest.msgs.getGuid(cjsA, "dGU");
        long bOwnSt = EconomyTest.msgs.getGuid(cjsB, "dGT"), bOtherSt = EconomyTest.msgs.getGuid(cjsB, "dGU");
        for (EconomyTest.C c : new EconomyTest.C[] { a, b })
            for (EconomyTest.Obj o : c.objs.values()) if (!(c == a ? beforeA : beforeB).contains(o.guid)) ArenaTest.log("  " + lab(c) + " new object " + o.label() + " " + o.attrs);
        EconomyTest.Obj aWin = windowInventory(a, aOwnSt, beforeA), bWin = windowInventory(b, bOwnSt, beforeB);
        EconomyTest.Obj aSeesB = windowInventory(a, aOtherSt, beforeA), bSeesA = windowInventory(b, bOtherSt, beforeB);
        ArenaTest.log("windows: " + lab(a) + " own " + EconomyTest.lab(aWin) + " other " + EconomyTest.lab(aSeesB) + " | " + lab(b) + " own " + EconomyTest.lab(bWin) + " other " + EconomyTest.lab(bSeesA));
        if (aWin == null || bWin == null) { check(false, "trade: trade window inventories not found"); return; }
        for (EconomyTest.Obj w : new EconomyTest.Obj[] { aWin, bWin, aSeesB, bSeesA }) if (w != null) { windowRoots.add(EconomyTest.rootContainer(w == aWin || w == aSeesB ? a : b, w)); windowRoots.add(w.guid); }
        // 4. offers: A moves one ITEM into its window, B splits GOLD gold into its window
        EconomyTest.Obj it = ownItem(a, EconomyTest.res(item));
        if (it == null) { check(false, "trade: " + lab(a) + " has no " + item); return; }
        EconomyTest.Obj ainv = EconomyTest.first(a, 55, a.characterId), binv = EconomyTest.first(b, 55, b.characterId);
        EconomyTest.moveItem(a, EconomyTest.serverGuid(a, a.playerObj), it, EconomyTest.rootContainer(a, ainv), EconomyTest.rootContainer(a, aWin), aWin.guid, 0);
        EconomyTest.Obj g = ownItem(b, EconomyTest.R_GOLD);
        if (g == null || g.qty < gold) { check(false, "trade: " + lab(b) + " has not " + gold + " gold (" + EconomyTest.lab(g) + ")"); return; }
        final boolean whole = g.qty == gold;
        if (whole) EconomyTest.moveItem(b, EconomyTest.serverGuid(b, b.playerObj), g, EconomyTest.rootContainer(b, binv), EconomyTest.rootContainer(b, bWin), bWin.guid, 0);
        else {
            Object ivt = EconomyTest.msgs.create(P_IVT, Guid.make(b.node, b.characterId, 10025), EconomyTest.serverGuid(b, b.playerObj));
            EconomyTest.msgs.set(ivt, "bu", ++b.tag);
            EconomyTest.msgs.set(ivt, "FO", 2);
            EconomyTest.msgs.set(ivt, "dZf", EconomyTest.rootContainer(b, binv));
            EconomyTest.msgs.set(ivt, "dZg", g.guid);
            EconomyTest.msgs.set(ivt, "jjl", g.qty - gold);
            EconomyTest.msgs.set(ivt, "eKO", gold);
            EconomyTest.msgs.set(ivt, "dZi", EconomyTest.rootContainer(b, bWin));
            EconomyTest.msgs.set(ivt, "dZh", bWin.guid);
            EconomyTest.send(b, ivt);
            ArenaTest.log(lab(b) + " 7969 ivt split " + gold + " of " + g.label() + " into the trade window");
        }
        ArenaTest.pump(3000);
        // the offers, from the move answers: the moved item keeps its GUID (7961 hqm dZg), the split gold is new (7970 jvs jjm)
        Object hqm = lastAnswer(a, "hqm", a0), jvs = whole ? lastAnswer(b, "hqm", b0) : lastAnswer(b, "jvs", b0);
        List<EconomyTest.Obj> aOffer = new ArrayList<EconomyTest.Obj>(), bOffer = new ArrayList<EconomyTest.Obj>();
        if (hqm != null && Boolean.TRUE.equals(EconomyTest.msgs.get(hqm, "eAN"))) aOffer.add(new EconomyTest.Obj(EconomyTest.msgs.getGuid(hqm, "dZg"), 30, it.res));
        if (jvs != null && Boolean.TRUE.equals(EconomyTest.msgs.get(jvs, "eAN"))) bOffer.add(new EconomyTest.Obj(EconomyTest.msgs.getGuid(jvs, whole ? "dZg" : "jjm"), 30, EconomyTest.R_GOLD));
        for (EconomyTest.Obj o : aOffer) o.qty = 1;
        for (EconomyTest.Obj o : bOffer) o.qty = gold;
        for (EconomyTest.Obj o : aOffer) inWindow.add(Guid.obj(o.guid) * 1000003L + Guid.os(o.guid));
        for (EconomyTest.Obj o : bOffer) inWindow.add(Guid.obj(o.guid) * 1000003L + Guid.os(o.guid));
        ArenaTest.log("offers: " + lab(a) + " " + labels(aOffer) + " | " + lab(b) + " " + labels(bOffer));
        if (aOffer.isEmpty() || bOffer.isEmpty()) { check(false, "trade: offers not in the windows"); return; }
        // 5. both confirm: 18440 ew{ib true, ic = own offer, id = the other's offer} to the own trading session handler (cjs src)
        int a1 = a.answers.size(), b1 = b.answers.size();
        sendEw(a, cjsA, aOffer, bOffer);
        sendEw(b, cjsB, bOffer, aOffer);
        long end = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < end && (lastAnswer(a, "ixw", a1) == null || lastAnswer(b, "ixw", b1) == null)) ArenaTest.pump(250);
        ArenaTest.pump(2500);
        for (EconomyTest.C c : new EconomyTest.C[] { a, b })
            for (int i = (c == a ? a1 : b1); i < c.answers.size(); i++) {
                String cls = c.answers.get(i).getClass().getName();
                if (cls.equals("ldf") || cls.equals("ixw") || cls.equals("ew")) ArenaTest.log("  " + lab(c) + " << " + cls + " " + EconomyTest.msgs.describe(c.answers.get(i)));
            }
        windowRoots.clear();
        inWindow.clear();
        // what each side now holds of the other's offer (still announced to it after the windows closed = in its inventory)
        for (EconomyTest.C c : new EconomyTest.C[] { a, b }) {
            java.util.Set<Long> rc = new java.util.HashSet<Long>();
            for (EconomyTest.Obj o : (c == a ? bOffer : aOffer)) {
                long key = Guid.obj(o.guid) * 1000003L + Guid.os(o.guid);
                for (EconomyTest.Obj k : c.objs.values()) if (Guid.obj(k.guid) * 1000003L + Guid.os(k.guid) == key) rc.add(key);
            }
            received.put(c, rc);
            ArenaTest.log(lab(c) + " still sees " + rc.size() + " of the other's offered objects; own offered objects still in view: " + stillSees(c, c == a ? aOffer : bOffer));
        }
        int aItem1 = count(a, EconomyTest.res(item)), aGold1 = count(a, EconomyTest.R_GOLD), bItem1 = count(b, EconomyTest.res(item)), bGold1 = count(b, EconomyTest.R_GOLD);
        ArenaTest.log(String.format("TRADE after: %s %s=%d gold=%d | %s %s=%d gold=%d", lab(a), item, aItem1, aGold1, lab(b), item, bItem1, bGold1));
        check(aItem1 == aItem0 - 1 && bItem1 == bItem0 + 1 && aGold1 == aGold0 + gold && bGold1 == bGold0 - gold,
                String.format("trade swapped: %s %s %d->%d gold %d->%d, %s %s %d->%d gold %d->%d", lab(a), item, aItem0, aItem1, aGold0, aGold1, lab(b), item, bItem0, bItem1, bGold0, bGold1));
        dumpInv(a);
        dumpInv(b);
    }

    static int stillSees(EconomyTest.C c, List<EconomyTest.Obj> l) {
        int n = 0;
        for (EconomyTest.Obj o : l) for (EconomyTest.Obj k : c.objs.values()) if (Guid.obj(k.guid) == Guid.obj(o.guid) && Guid.os(k.guid) == Guid.os(o.guid)) n++;
        return n;
    }

    static String labels(List<EconomyTest.Obj> l) {
        StringBuilder s = new StringBuilder("[");
        for (EconomyTest.Obj o : l) s.append(s.length() > 1 ? ", " : "").append(o.label());
        return s.append("]").toString();
    }

    static void sendEw(EconomyTest.C c, Object cjs, List<EconomyTest.Obj> own, List<EconomyTest.Obj> other) throws Exception {
        long h = EconomyTest.msgs.headerGuid(cjs, 0);   // the server's trading session handler (evv); the client's twin = same id on the client node (evv.aba())
        Object ew = EconomyTest.msgs.create(P_EW, Guid.make(c.node, Guid.os(h), Guid.obj(h)), h);
        EconomyTest.msgs.set(ew, "ib", Boolean.TRUE);
        EconomyTest.msgs.set(ew, "ic", gkwArray(own));
        EconomyTest.msgs.set(ew, "id", gkwArray(other));
        EconomyTest.send(c, ew);
        ArenaTest.log(lab(c) + " 18440 ew ACCEPT ic " + labels(own) + " id " + labels(other) + " -> " + Guid.str(EconomyTest.msgs.headerGuid(cjs, 0)));
    }
}
