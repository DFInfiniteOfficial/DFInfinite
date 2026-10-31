package dfhost.frontend;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [auto tool 2026-10-23, notes/auto_tool.md] Headless check of the server side of the New UI "F at a resource node
 * equips the tool from the backpack" change, on the private economy stack (Source/server_host/tools/econtest_stack.sh,
 * Frontend client port 21700; never the live stack). Test only; reuses EconomyTest's plumbing (same package).
 *
 * The New UI change (Source/override_ui/src/DfUiAutoTool.java) sends nothing new: only the client's own requests, in the
 * order this test sends them -
 *   1. the item use of the tool (7959 fdz -> the client inventory manager cnt turns it, ACTIVATABLE_ACTION_ATTACH, into
 *      7960 ctc {dZf the item's container, dZg the item, dZh the inventory, dZi the paperdoll container, GU -1});
 *   2. s_Unsheathe Object (4617, what R / the weapon chain sends);
 *   3. the left-mouse trigger, which the client turns into 4617 s_Logging / s_Mining with the crosshair target
 *      (ConfigType 0x0C, TargetObjectGUID RESERVED for a static node, IU, TargetResourceType, TargetPosition).
 * So this test proves what the server does with that sequence: tool equipped (and whatever was in the hands moved back
 * to the backpack, no copies), drawn, harvest succeeds, item counts conserved.
 *
 *   java ... dfhost.frontend.AutoToolTest [--port 21700] [--account NAME] [--scenario all|notool]
 */
public final class AutoToolTest {
    static final int PASS_NEEDED = 1;
    static final float[] TREE_TP = { 5386f, 217.3f, -2552f };          // Heart of Eanna tree (economy_test.md 6)
    static final float[] TREE = { 5387.26f, 217.24f, -2554.33f };
    static final float[] ROCK_TP = { 5362.5f, 216.5f, -2516f };       // rock (economy_test.md 6)
    static final float[] ROCK = { 5363.54f, 216.47f, -2517.89f };

    static int fails = 0, passes = 0;

    public static void main(String[] args) throws Exception {
        String account = "atool" + (System.currentTimeMillis() % 100000), scenario = "all";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--scenario")) scenario = args[++i];
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        if (!EconomyTest.enter(c)) { System.out.println("RESULT: login failed"); System.exit(2); }
        EconomyTest.skillAdd(c, "s_Logging,s_Mining", 100f);
        EconomyTest.hold(c, 2000);
        EconomyTest.skillSetAll(c, 100f);
        EconomyTest.hold(c, 2000);
        if (scenario.equals("notool")) {
            EconomyTest.equip(c, "r_Shortsword:1");
            EconomyTest.hold(c, 4000);
            EconomyTest.teleport(c, TREE_TP);
            noTool(c);
        } else {
            EconomyTest.equip(c, "r_Wood Axe:1;r_Pickaxe:1;r_Shortsword:1;r_Glaive:1");
            EconomyTest.hold(c, 4000);
            EconomyTest.printInv(c);
            EconomyTest.teleport(c, TREE_TP);
            Map<String, Integer> start = snapshot(c);
            // A. tool already in hand, drawn (unchanged behaviour): equip by hand first, then only the harvest
            log("===== A: wood axe in the hands, drawn -> F = the harvest only");
            equipByHand(c, "r_Wood Axe");
            check(c, "A", harvest(c, "s_Logging", "r_Logging Spawn Tree", TREE, 0x1001), "r_Wood Axe", null);
            // B. tool only in the backpack, hands empty
            log("===== B: wood axe only in the backpack, hands empty -> equip, draw, harvest");
            toBackpack(c, "r_Wood Axe");
            autoTool(c, "r_Wood Axe");
            check(c, "B", harvest(c, "s_Logging", "r_Logging Spawn Tree", TREE, 0x1002), "r_Wood Axe", null);
            // D. a one-handed sword drawn, axe in the backpack
            log("===== D: shortsword drawn, wood axe in the backpack -> swap, draw, harvest");
            toBackpack(c, "r_Wood Axe");
            equipByHand(c, "r_Shortsword");
            autoTool(c, "r_Wood Axe");
            check(c, "D", harvest(c, "s_Logging", "r_Logging Spawn Tree", TREE, 0x1003), "r_Wood Axe", "r_Shortsword");
            // E. a two-handed weapon drawn, axe in the backpack
            log("===== E: glaive (two-handed) drawn, wood axe in the backpack -> swap, draw, harvest");
            toBackpack(c, "r_Wood Axe");
            equipByHand(c, "r_Glaive");
            autoTool(c, "r_Wood Axe");
            check(c, "E", harvest(c, "s_Logging", "r_Logging Spawn Tree", TREE, 0x1004), "r_Wood Axe", "r_Glaive");
            // F. another tool in the hands (wood axe, drawn), pickaxe in the backpack, at a rock
            log("===== F: wood axe drawn, pickaxe in the backpack, at a rock -> swap tools, draw, mine");
            EconomyTest.teleport(c, ROCK_TP);
            autoTool(c, "r_Pickaxe");
            check(c, "F", harvest(c, "s_Mining", "r_Mining Spawn Rock", ROCK, 0x1005), "r_Pickaxe", "r_Wood Axe");
            Map<String, Integer> end = snapshot(c);
            log("CONSERVATION: tools / weapons start " + pick(start) + " end " + pick(end));
            boolean same = pick(start).equals(pick(end));
            mark(same, "tools and weapons counted once each before and after (no copy, no loss)");
            log("all own items start " + start);
            log("all own items end   " + end);
        }
        EconomyTest.printInv(c);
        System.out.println();
        System.out.println("RESULT: " + passes + " passed, " + fails + " failed");
        try { c.login.c.close(); } catch (Exception ignored) { }
        System.exit(fails == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ scenarios

    /** C: no tool at all (a sword only): F sends the stock request (s_Use Object on the tree) - nothing may happen. */
    static void noTool(EconomyTest.C c) throws Exception {
        log("===== C: no tool (shortsword only) -> stock F (s_Use Object on the tree): nothing happens");
        Map<String, Integer> before = snapshot(c);
        EconomyTest.useObject(c, -1L, Guid.make(c.node, 1, 0x1006), EconomyTest.res("r_Logging Spawn Tree"), TREE);
        EconomyTest.hold(c, 8000);
        Map<String, Integer> after = snapshot(c);
        log("C: items before " + before + " after " + after);
        mark(before.equals(after), "C: no tool -> inventory unchanged, nothing harvested");
    }

    /** What the New UI sends when the tool is not in the hands: item use (= ctc to the paperdoll, GU -1), draw. */
    static void autoTool(EconomyTest.C c, String tool) throws Exception {
        EconomyTest.Obj t = own(c, tool);
        if (t == null) { mark(false, "no " + tool + " in the inventory"); return; }
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        long backpack = EconomyTest.rootContainer(c, inv), paperdoll = paperdoll(c, inv);
        log("AUTO: hands before: " + hands(c));
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), t, backpack, paperdoll, inv.guid, -1);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000);
        EconomyTest.hold(c, 1500);
        log("AUTO: equip answer " + (hqm == null ? "NONE" : EconomyTest.msgs.describe(hqm)) + "; hands now " + hands(c));
        draw(c);
        log("AUTO: drawn; hands " + hands(c));
    }

    static void equipByHand(EconomyTest.C c, String item) throws Exception {
        EconomyTest.Obj t = own(c, item);
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), t, EconomyTest.rootContainer(c, inv), paperdoll(c, inv), inv.guid, -1);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000);
        EconomyTest.hold(c, 1500);
        log("BY HAND: equip " + item + ": " + (hqm == null ? "NONE" : EconomyTest.msgs.describe(hqm)));
        draw(c);
        log("BY HAND: hands " + hands(c));
    }

    /** Puts the item back into the backpack (sheathe first, as the player would), so the next scenario starts clean. */
    static void toBackpack(EconomyTest.C c, String item) throws Exception {
        EconomyTest.Obj t = own(c, item);
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        sheathe(c);
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), t, paperdoll(c, inv), EconomyTest.rootContainer(c, inv), inv.guid, 0);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000);
        EconomyTest.hold(c, 1500);
        log("RESET: " + item + " to the backpack: " + (hqm == null ? "NONE" : EconomyTest.msgs.describe(hqm)) + "; hands " + hands(c));
    }

    static void draw(EconomyTest.C c) throws Exception { skill(c, "s_Unsheathe Object"); EconomyTest.hold(c, 2500); }

    static void sheathe(EconomyTest.C c) throws Exception { skill(c, "s_Sheathe Object"); EconomyTest.hold(c, 2000); }

    static void skill(EconomyTest.C c, String name) throws Exception {
        int id = EconomyTest.skillIds.get(name);
        Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.send(c, cgs);
        log("SKILL: 4617 cgs{" + name + "}");
    }

    /** The trigger's harvest request (up to three swings, as the repeating harvest would); returns the items gained. */
    static int harvest(EconomyTest.C c, String skillName, String node, float[] pos, int key) throws Exception {
        int id = EconomyTest.skillIds.get(skillName);
        int total0 = totalQty(c);
        for (int i = 0; i < 3 && totalQty(c) == total0; i++) {
            Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(cgs, "ConfigType", 0x0C);
            EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
            EconomyTest.msgs.set(cgs, "SkillType", id);
            EconomyTest.msgs.set(cgs, "TargetObjectGUID", -1L);
            EconomyTest.msgs.set(cgs, "IU", Guid.make(c.node, 1, key));
            EconomyTest.msgs.set(cgs, "TargetResourceType", EconomyTest.res(node));
            EconomyTest.msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(pos[0], pos[1], pos[2]));
            EconomyTest.send(c, cgs);
            log("HARVEST: 4617 cgs{" + skillName + ", 0x0C, " + node + "} swing " + (i + 1));
            long until = System.currentTimeMillis() + 14000;
            while (System.currentTimeMillis() < until && totalQty(c) == total0) EconomyTest.hold(c, 500);
        }
        EconomyTest.hold(c, 1000);
        return totalQty(c) - total0;
    }

    static void check(EconomyTest.C c, String tag, int gained, String tool, String displaced) {
        String h = hands(c);
        mark(gained >= PASS_NEEDED, tag + ": harvested " + gained + " item(s)");
        mark(h.contains(tool), tag + ": " + tool + " in the paperdoll (" + h + ")");
        if (displaced != null) {
            EconomyTest.Obj d = own(c, displaced);
            boolean inPack = d != null && !inPaperdoll(c, d);
            mark(inPack, tag + ": " + displaced + " back in the backpack");
        }
        mark(count(c, tool) == 1, tag + ": exactly one " + tool + " (" + count(c, tool) + ")");
    }

    // ------------------------------------------------------------------ inventory helpers

    static long paperdoll(EconomyTest.C c, EconomyTest.Obj inv) {
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) {
                List<Long> g = EconomyTest.guidsIn(e.getValue());
                return Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
            }
        return 0;
    }

    static boolean inPaperdoll(EconomyTest.C c, EconomyTest.Obj o) {
        EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
        long pd = paperdoll(c, inv);
        String p = o.attrs.get("parent");
        if (p == null || pd == 0) return false;
        List<Long> g = EconomyTest.guidsIn(p);
        return !g.isEmpty() && EconomyTest.sameObj(g.get(0), pd);
    }

    static String hands(EconomyTest.C c) {
        StringBuilder sb = new StringBuilder("paperdoll[");
        for (EconomyTest.Obj o : c.objs.values())
            if (Guid.os(o.guid) == c.characterId && o.type == 30 && inPaperdoll(c, o)) sb.append(' ').append(EconomyTest.rn(o.res));
        return sb.append(" ]").toString();
    }

    static EconomyTest.Obj own(EconomyTest.C c, String name) {
        int r = EconomyTest.res(name);
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == r) return o;
        return null;
    }

    static int count(EconomyTest.C c, String name) {
        int r = EconomyTest.res(name), n = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == r) n++;
        return n;
    }

    static int totalQty(EconomyTest.C c) {
        int n = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30) n += Math.max(1, o.qty);
        return n;
    }

    static Map<String, Integer> snapshot(EconomyTest.C c) {
        Map<String, Integer> m = new TreeMap<String, Integer>();
        for (EconomyTest.Obj o : c.objs.values())
            if (Guid.os(o.guid) == c.characterId && o.type == 30) {
                String k = EconomyTest.resNames.get(o.res);
                Integer v = m.get(k);
                m.put(k, (v == null ? 0 : v) + Math.max(1, o.qty));
            }
        return m;
    }

    static Map<String, Integer> pick(Map<String, Integer> all) {
        Map<String, Integer> m = new TreeMap<String, Integer>();
        for (String k : new String[] { "r_Wood Axe", "r_Pickaxe", "r_Shortsword", "r_Glaive" }) m.put(k, all.containsKey(k) ? all.get(k) : 0);
        return m;
    }

    static void log(String s) { System.out.println(EconomyTest.ts() + " " + s); }

    static void mark(boolean ok, String what) {
        if (ok) passes++; else fails++;
        System.out.println(EconomyTest.ts() + " CHECK " + (ok ? "PASS" : "FAIL") + ": " + what);
    }

    private AutoToolTest() { }
}
