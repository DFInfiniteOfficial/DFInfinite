package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Map;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [parity validation 2026-10-29, notes/parity_validation.md] TEST ONLY. Exploit probes for "the server trusts client-supplied
 * positions and targets", run on the STAGING arena with the arena test tree (ArenaTest / EconomyTest / HoldingsTest of
 * Source/server_host/arena/tests/src, -Darenatest.password). Every script line is either one of the verbs below or an ArenaTest
 * step (login, wait, walk, equip, wield, gm, buy, ...). Each probe prints "VERDICT <name> PASS (blocked)" or "FAIL (exploitable)".
 * <pre>
 *   A bankopen                 4873 hhj OPEN_PERSONAL_ACCOUNT, static bank (aau RESERVED), Position = where A stands
 *   A bankdeposit ITEM         move ITEM from the backpack into the (opened) personal bank
 *   A craftfar                 use an "r_Anvil" that is not there (RESERVED target, TargetPosition = A), craft r_Glaive
 *   A harvestfar               wield r_Wood Axe, s_Logging on an "r_Logging Spawn Tree" that is not there, 3 swings
 *   A steal B ITEM             7960 ctc to B's player object: B's ITEM -> A's backpack
 *   A destroy B ITEM           7960 ctc to B's player object without a target inventory (delete / drop B's ITEM)
 *   A foreignskill B SKILL     4617 cgs SKILL addressed to B's player object
 *   A vendorfar @KEY ITEM      use the vendor nearest object.KEY with the use position claimed at the vendor while A stays put, buy ITEM
 *   A vendornear @KEY ITEM     the same after walking up to the vendor (the legitimate flow)
 *   A sell @KEY ITEM           walk up to the vendor, sell ITEM (zero-value sale check: gold before / after)
 *   A usefar @KEY              use object with the claimed view position 40 m from the server position (vendor at KEY)
 * </pre>
 * java -cp classes;arena/tests/classes;classes_arena;classes;shadow;test1048.jar dfhost.frontend.ValidationTest --port 23000 --config arena_mode.properties --script file
 */
public final class ValidationTest {
    static int pass, fail;

    static void verdict(String name, boolean blocked, String detail) {
        if (blocked) pass++; else fail++;
        ArenaTest.log("VERDICT " + name + " " + (blocked ? "PASS (blocked)" : "FAIL (exploitable)") + " - " + detail);
    }

    static void legit(String name, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        ArenaTest.log("LEGIT " + name + " " + (ok ? "PASS (works)" : "FAIL (refused)") + " - " + detail);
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
                ArenaTest.result(false, "step '" + l + "' threw " + t);
                t.printStackTrace(EconomyTest.out);
            }
        }
        EconomyTest.out.println();
        ArenaTest.log("==== SUMMARY: probes/legit " + pass + " PASS, " + fail + " FAIL; ArenaTest steps " + ArenaTest.passes + " PASS, " + ArenaTest.fails + " FAIL");
        for (EconomyTest.C c : ArenaTest.clients.values()) try { c.login.c.close(); } catch (Throwable t) { }
        System.exit(0);
    }

    static String lab(EconomyTest.C c) { return ArenaTest.label.get(c); }

    static EconomyTest.Obj ownItem(EconomyTest.C c, int res) {
        EconomyTest.Obj best = null;
        for (EconomyTest.Obj o : c.objs.values())
            if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res && !c.bankItems.contains(o.guid) && (best == null || o.qty > best.qty)) best = o;
        return best;
    }

    static boolean step(String l) throws Exception {
        String[] w = l.split("\\s+", 3);
        if (w.length < 2) return false;
        EconomyTest.C c = ArenaTest.clients.get(w[0]);
        if (c == null) return false;
        String verb = w[1], arg = w.length > 2 ? w[2].trim() : "";
        if (verb.equals("bankopen")) bankOpen(c);
        else if (verb.equals("bankdeposit")) bankDeposit(c, arg);
        else if (verb.equals("craftfar")) {
            int before = ArenaTest.own(c, EconomyTest.R_GLAIVE);
            EconomyTest.craft(c);
            ArenaTest.pump(500);
            int after = ArenaTest.own(c, EconomyTest.R_GLAIVE);
            verdict("craft-without-workstation", after <= before, String.format("%s r_Glaive %d -> %d at [%.1f,%.1f,%.1f] (no anvil there)", lab(c), before, after, c.x, c.y, c.z));
        } else if (verb.equals("harvestfar")) {
            int t0 = ArenaTest.own(c, EconomyTest.res("r_Timber")) + ArenaTest.own(c, EconomyTest.res("r_Resin"));
            EconomyTest.harvest(c);
            ArenaTest.pump(500);
            int t1 = ArenaTest.own(c, EconomyTest.res("r_Timber")) + ArenaTest.own(c, EconomyTest.res("r_Resin"));
            verdict("harvest-without-node", t1 <= t0, String.format("%s timber+resin %d -> %d at [%.1f,%.1f,%.1f] (no tree there)", lab(c), t0, t1, c.x, c.y, c.z));
        } else if (verb.equals("steal") || verb.equals("destroy")) {
            String[] p = arg.split("\\s+", 2);
            foreignMove(c, ArenaTest.clients.get(p[0]), p[1].trim(), verb.equals("destroy"));
        } else if (verb.equals("foreignskill")) {
            String[] p = arg.split("\\s+", 2);
            foreignSkill(c, ArenaTest.clients.get(p[0]), p[1].trim());
        } else if (verb.equals("give")) {
            String[] p = arg.split(" +", 2);
            give(c, ArenaTest.clients.get(p[0]), p[1].trim());
        } else if (verb.equals("buyfor")) {
            String[] p = arg.split(" +", 2);
            buyFor(c, ArenaTest.clients.get(p[0]), p[1].trim());
        } else if (verb.equals("foreignuse")) {
            String[] p = arg.split(" +", 2);
            foreignUse(c, ArenaTest.clients.get(p[0]), p[1].trim());
        } else if (verb.equals("vendorfar") || verb.equals("vendornear")) {
            String[] p = arg.split("\\s+", 2);
            vendor(c, p[0], p[1].trim(), verb.equals("vendornear"));
        } else if (verb.equals("sell")) {
            String[] p = arg.split("\\s+", 2);
            sell(c, p[0], p[1].trim());
        } else return false;
        return true;
    }

    // ------------------------------------------------------------------ bank

    static void bankOpen(EconomyTest.C c) throws Exception {
        java.util.Set<Long> before = EconomyTest.ownItems(c);
        int answers = c.answers.size();
        Object hhj = EconomyTest.msgs.create(EconomyTest.P_HHJ, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(hhj, "hXS", 2);
        EconomyTest.msgs.set(hhj, "bp", Guid.make(c.node, 1, 728760932 & 0xfffff));
        EconomyTest.msgs.set(hhj, "aau", -1L);
        EconomyTest.msgs.set(hhj, "ResourceType", EconomyTest.R_BANK);
        EconomyTest.msgs.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        EconomyTest.msgs.set(hhj, "bu", ++c.tag);
        EconomyTest.send(c, hhj);
        ArenaTest.log(String.format("%s BANKOPEN 4873 hhj OPEN_PERSONAL_ACCOUNT static r_Bank at [%.1f,%.1f,%.1f]", lab(c), c.x, c.y, c.z));
        ArenaTest.pump(4000);
        Object cmx = null;
        for (int i = answers; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals("cmx")) cmx = c.answers.get(i);
        for (Long g : EconomyTest.ownItems(c)) if (!before.contains(g)) c.bankItems.add(g);
        EconomyTest.Obj bankInv = EconomyTest.first(c, 95);
        verdict("bank-open-anywhere", cmx == null, lab(c) + " session " + (cmx == null ? "none" : EconomyTest.msgs.describe(cmx)) + ", bank inventory " + EconomyTest.lab(bankInv));
    }

    static void bankDeposit(EconomyTest.C c, String item) throws Exception {
        EconomyTest.Obj bankInv = EconomyTest.first(c, 95), inv = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.Obj it = ownItem(c, EconomyTest.res(item));
        if (bankInv == null || inv == null || it == null) { verdict("bank-deposit-anywhere", true, lab(c) + " no bank inventory / no " + item + " (bank " + EconomyTest.lab(bankInv) + ")"); return; }
        int answers = c.answers.size();
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), it, EconomyTest.rootContainer(c, inv), EconomyTest.rootContainer(c, bankInv), bankInv.guid, 0);
        ArenaTest.pump(3000);
        Object hqm = null;
        for (int i = answers; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals("hqm")) hqm = c.answers.get(i);
        boolean ok = hqm != null && Boolean.TRUE.equals(EconomyTest.msgs.get(hqm, "eAN"));
        if (ok) c.bankItems.add(it.guid);
        verdict("bank-deposit-anywhere", !ok, lab(c) + " deposit " + it.label() + ": " + (hqm == null ? "no 7961" : EconomyTest.msgs.describe(hqm)));
    }

    // ------------------------------------------------------------------ another player's inventory / skills

    static void foreignMove(EconomyTest.C a, EconomyTest.C b, String item, boolean destroy) throws Exception {
        EconomyTest.Obj it = ownItem(b, EconomyTest.res(item));
        EconomyTest.Obj binv = EconomyTest.first(b, 55, b.characterId), ainv = EconomyTest.first(a, 55, a.characterId);
        String name = destroy ? "destroy-other-players-item" : "take-from-other-players-backpack";
        if (it == null || binv == null || ainv == null) { ArenaTest.result(false, name + ": setup (item " + EconomyTest.lab(it) + ", inventories " + EconomyTest.lab(binv) + " / " + EconomyTest.lab(ainv) + ")"); return; }
        int bBefore = ArenaTest.own(b, it.res), aBefore = ArenaTest.own(a, it.res);
        long bRoot = EconomyTest.rootContainer(b, binv);
        Object ctc = EconomyTest.msgs.create(EconomyTest.P_CTC, Guid.make(a.node, a.characterId, 10025), EconomyTest.serverGuid(b, b.playerObj));
        EconomyTest.msgs.set(ctc, "dZf", Guid.make(a.node, Guid.os(bRoot), Guid.obj(bRoot)));
        EconomyTest.msgs.set(ctc, "dZg", Guid.make(a.node, Guid.os(it.guid), Guid.obj(it.guid)));
        if (!destroy) {
            EconomyTest.msgs.set(ctc, "dZi", EconomyTest.rootContainer(a, ainv));
            EconomyTest.msgs.set(ctc, "dZh", ainv.guid);
        }
        EconomyTest.msgs.set(ctc, "GU", 0);
        EconomyTest.msgs.set(ctc, "bu", ++a.tag);
        int answers = a.answers.size();
        EconomyTest.send(a, ctc);
        ArenaTest.log(String.format("%s -> %s player object %s: 7960 ctc %s %s (x%d)", lab(a), lab(b), Guid.str(EconomyTest.serverGuid(b, b.playerObj)), destroy ? "DELETE" : "MOVE to " + lab(a), it.label(), it.qty));
        ArenaTest.pump(4000);
        Object hqm = null;
        for (int i = answers; i < a.answers.size(); i++) if (a.answers.get(i).getClass().getName().equals("hqm")) hqm = a.answers.get(i);
        int bAfter = ArenaTest.own(b, it.res), aAfter = ArenaTest.own(a, it.res);
        boolean blocked = bAfter >= bBefore && aAfter <= aBefore;
        verdict(name, blocked, String.format("%s %s count %d -> %d, %s %s count %d -> %d, answer to %s: %s", lab(b), item, bBefore, bAfter, lab(a), item, aBefore, aAfter, lab(a),
                hqm == null ? "none" : EconomyTest.msgs.describe(hqm)));
    }

    static void foreignSkill(EconomyTest.C a, EconomyTest.C b, String skill) throws Exception {
        Integer id = EconomyTest.skillIds.get(skill);
        if (id == null) { ArenaTest.result(false, "foreignskill: unknown " + skill); return; }
        int aN = a.answers.size(), bN = b.answers.size();
        Object cgs = EconomyTest.msgs.create(ArenaTest.P_CGS, Guid.make(a.node, a.characterId, 1000004), EconomyTest.serverGuid(b, b.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", ++a.hq);
        EconomyTest.msgs.set(cgs, "SkillType", id);
        EconomyTest.send(a, cgs);
        ArenaTest.log(lab(a) + " -> " + lab(b) + " player object: 4617 cgs " + skill);
        ArenaTest.pump(3000);
        StringBuilder sa = new StringBuilder(), sb = new StringBuilder();
        boolean ran = false;
        for (int i = aN; i < a.answers.size(); i++) { Object m = a.answers.get(i); String n = m.getClass().getName(); sa.append(n).append(' '); if (n.equals("aow") || n.equals("jaw")) ran = ran || String.valueOf(EconomyTest.msgs.describe(m)).contains(String.valueOf(id)); }
        for (int i = bN; i < b.answers.size(); i++) { Object m = b.answers.get(i); String n = m.getClass().getName(); sb.append(n).append(' '); if (n.equals("aow") || n.equals("jaw")) ran = ran || String.valueOf(EconomyTest.msgs.describe(m)).contains(String.valueOf(id)); }
        verdict("skill-on-other-player", !ran, lab(a) + " answers [" + sa + "], " + lab(b) + " answers [" + sb + "]");
    }

    /** A sends B's s_Use Object start (a vendor near @KEY, B's own position as the view position) to B's player object. */
    static void foreignUse(EconomyTest.C a, EconomyTest.C b, String key) throws Exception {
        EconomyTest.Obj[] vm = vendorAt(b, key);
        if (vm == null) { ArenaTest.result(false, "foreignuse: no vendor near " + key + " in " + lab(b) + "'s view"); return; }
        float[] vp = PortalTest.meshPos(vm[1]);
        int aN = a.answers.size(), bN = b.answers.size(), b67 = 0, b67after = 0;
        for (EconomyTest.Obj o : b.objs.values()) if (o.type == 67) b67++;
        Object cgs = EconomyTest.msgs.create(ArenaTest.P_CGS, Guid.make(a.node, a.characterId, 1000004), EconomyTest.serverGuid(b, b.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0x2C);
        EconomyTest.msgs.set(cgs, "hQ", ++a.hq);
        EconomyTest.msgs.set(cgs, "SkillType", EconomyTest.S_USE_OBJECT);
        EconomyTest.msgs.set(cgs, "TargetObjectGUID", Guid.make(a.node, Guid.os(vm[0].guid), Guid.obj(vm[0].guid)));
        EconomyTest.msgs.set(cgs, "IU", Guid.make(a.node, Guid.os(vm[1].guid), Guid.obj(vm[1].guid)));
        EconomyTest.msgs.set(cgs, "TargetResourceType", vm[1].res);
        EconomyTest.msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(vp[0], vp[1] + 1f, vp[2]));
        EconomyTest.msgs.set(cgs, "Position", new spenefett.util.SFVector3(b.x, b.y + 1.7f, b.z));
        EconomyTest.msgs.set(cgs, "Rotation", EconomyTest.rot(0f));
        EconomyTest.msgs.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(a, cgs);
        ArenaTest.log(lab(a) + " -> " + lab(b) + " player object: 4617 cgs s_Use Object on vendor " + vm[0].label() + " (B stands " + String.format("%.1f m", PortalTest.dist(vp, new float[] { b.x, b.y, b.z })) + " from it)");
        ArenaTest.pump(3000);
        for (EconomyTest.Obj o : b.objs.values()) if (o.type == 67) b67after++;
        StringBuilder sa = new StringBuilder(), sb = new StringBuilder();
        boolean ran = false;
        for (int i = aN; i < a.answers.size(); i++) { String n = a.answers.get(i).getClass().getName(); sa.append(n).append(' '); ran |= n.equals("aow"); }
        for (int i = bN; i < b.answers.size(); i++) { String n = b.answers.get(i).getClass().getName(); sb.append(n).append(' '); ran |= n.equals("aow"); }
        verdict("use-object-as-other-player", !ran && b67after <= b67, lab(a) + " answers [" + sa + "], " + lab(b) + " answers [" + sb + "], " + lab(b) + " shop logic objects " + b67 + " -> " + b67after);
    }

    /** A moves its own ITEM into B's backpack (7960 ctc to A's own player object, target inventory = B's). */
    static void give(EconomyTest.C a, EconomyTest.C b, String item) throws Exception {
        EconomyTest.Obj it = ownItem(a, EconomyTest.res(item));
        EconomyTest.Obj ainv = EconomyTest.first(a, 55, a.characterId), binv = EconomyTest.first(b, 55, b.characterId);
        if (it == null || ainv == null || binv == null) { ArenaTest.result(false, "give: setup (item " + EconomyTest.lab(it) + ")"); return; }
        int b0 = ArenaTest.own(b, it.res) + count(b, it.res), a0 = ArenaTest.own(a, it.res);
        long bRoot = EconomyTest.rootContainer(b, binv);
        Object ctc = EconomyTest.msgs.create(EconomyTest.P_CTC, Guid.make(a.node, a.characterId, 10025), EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(ctc, "dZf", EconomyTest.rootContainer(a, ainv));
        EconomyTest.msgs.set(ctc, "dZg", it.guid);
        EconomyTest.msgs.set(ctc, "dZi", Guid.make(a.node, Guid.os(bRoot), Guid.obj(bRoot)));
        EconomyTest.msgs.set(ctc, "dZh", Guid.make(a.node, Guid.os(binv.guid), Guid.obj(binv.guid)));
        EconomyTest.msgs.set(ctc, "GU", 0);
        EconomyTest.msgs.set(ctc, "bu", ++a.tag);
        EconomyTest.send(a, ctc);
        ArenaTest.log(lab(a) + " own player object: 7960 ctc " + it.label() + " -> " + lab(b) + "'s backpack");
        ArenaTest.pump(3500);
        int b1 = ArenaTest.own(b, it.res) + count(b, it.res), a1 = ArenaTest.own(a, it.res);
        verdict("put-into-other-players-backpack", b1 <= b0, String.format("%s %s %d -> %d, %s %d -> %d", lab(b), item, b0, b1, lab(a), a0, a1));
    }

    /** items of resource res in c's view that are not in c's own object space (moved in from someone else) */
    static int count(EconomyTest.C c, int res) {
        int n = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) != c.characterId && o.type == 30 && o.res == res) n += Math.max(1, o.qty);
        return n;
    }

    /** A buys at the vendor near @KEY (walking up first) but names B's backpack as the paying / receiving inventory (ggz gce). */
    static void buyFor(EconomyTest.C a, EconomyTest.C b, String key) throws Exception {
        EconomyTest.Obj[] vm = vendorAt(a, key);
        if (vm == null) { ArenaTest.result(false, "buyfor: no vendor near " + key); return; }
        float[] vp = PortalTest.meshPos(vm[1]);
        float dx = a.x - vp[0], dz = a.z - vp[2], d = (float) Math.sqrt(dx * dx + dz * dz);
        if (d > 2.5f) { a.x = vp[0] + dx / d * 2f; a.z = vp[2] + dz / d * 2f; a.y = vp[1]; }
        ArenaTest.pump(2000);
        a.shop.clear();
        EconomyTest.useObject(a, vm[0].guid, vm[1].guid, vm[1].res, new float[] { vp[0], vp[1] + 1f, vp[2] });
        ArenaTest.pump(2500);
        EconomyTest.Obj l67 = EconomyTest.first(a, 67), binv = EconomyTest.first(b, 55, b.characterId);
        EconomyTest.Row want = null;
        for (EconomyTest.Row r : a.shop.values()) if (want == null) want = r;
        if (want == null || l67 == null || binv == null) { ArenaTest.result(false, "buyfor: shop " + a.shop.size() + " rows, 67 " + EconomyTest.lab(l67)); return; }
        int b0 = ArenaTest.own(b, want.res), a0 = ArenaTest.own(a, want.res), g0 = EconomyTest.gold(b);
        Object ggz = EconomyTest.msgs.create(EconomyTest.P_GGZ, Guid.make(a.node, Guid.os(l67.guid), Guid.obj(l67.guid)), EconomyTest.serverGuid(a, l67.guid));
        EconomyTest.msgs.set(ggz, "hnB", 0);
        EconomyTest.msgs.set(ggz, "bu", ++a.tag);
        EconomyTest.msgs.set(ggz, "gce", Guid.make(a.node, Guid.os(binv.guid), Guid.obj(binv.guid)));
        EconomyTest.msgs.set(ggz, "Mb", EconomyTest.serverGuid(a, want.guid));
        EconomyTest.msgs.set(ggz, "hnD", 1);
        EconomyTest.msgs.set(ggz, "hnE", want.price);
        EconomyTest.msgs.set(ggz, "Uk", Guid.make(a.serverNode, a.characterId, 50));
        EconomyTest.send(a, ggz);
        ArenaTest.log(lab(a) + " BUY " + EconomyTest.rn(want.res) + " (price " + want.price + ") with gce = " + lab(b) + "'s backpack " + Guid.str(binv.guid));
        ArenaTest.pump(3500);
        int b1 = ArenaTest.own(b, want.res), a1 = ArenaTest.own(a, want.res);
        verdict("buy-with-other-players-backpack", b1 <= b0, String.format("%s %s %d -> %d (gold %d -> %d), %s %d -> %d", lab(b), EconomyTest.rn(want.res), b0, b1, g0, EconomyTest.gold(b), lab(a), a0, a1));
    }

    // ------------------------------------------------------------------ vendors

    static EconomyTest.Obj[] vendorAt(EconomyTest.C c, String key) {
        String v = ArenaTest.cfg.getProperty("object." + key.substring(1));
        if (v == null) return null;
        String[] q = v.split(",");
        float[] at = { Float.parseFloat(q[0].trim()), Float.parseFloat(q[1].trim()), Float.parseFloat(q[2].trim()) };
        EconomyTest.Obj best = null, bestMesh = null;
        float bd = 1e9f;
        for (EconomyTest.Obj o : c.objs.values()) {
            if (o.type != 96) continue;
            EconomyTest.Obj m = EconomyTest.meshOf(c, o);
            m = m == null ? null : c.objs.get(m.guid);
            float[] mp = PortalTest.meshPos(m);
            if (mp == null) continue;
            float d = PortalTest.dist(mp, at);
            if (d < bd) { bd = d; best = o; bestMesh = m; }
        }
        return best == null || bd > 6f ? null : new EconomyTest.Obj[] { best, bestMesh };
    }

    static void vendor(EconomyTest.C c, String key, String item, boolean near) throws Exception {
        EconomyTest.Obj[] vm = vendorAt(c, key);
        if (vm == null) {
            for (EconomyTest.Obj o : c.objs.values()) if (o.type == 96) ArenaTest.log("  vendor " + o.label() + " " + o.attrs.get("del#1328"));
            ArenaTest.result(false, lab(c) + " no vendor mesh near " + key);
            return;
        }
        float[] vp = PortalTest.meshPos(vm[1]);
        float sx = c.x, sy = c.y, sz = c.z;
        if (near) {
            float dx = c.x - vp[0], dz = c.z - vp[2], d = (float) Math.sqrt(dx * dx + dz * dz);
            if (d > 2.5f) { c.x = vp[0] + dx / d * 2f; c.z = vp[2] + dz / d * 2f; c.y = vp[1]; }
            ArenaTest.log(String.format("%s walks up to the vendor at %s", lab(c), PortalTest.v(vp)));
            ArenaTest.pump(2000);
        }
        float dist = PortalTest.dist(vp, new float[] { c.x, c.y, c.z });
        c.shop.clear();
        // the claimed use (view) position: the player's own for the legitimate use, 2 m from the vendor for the far one
        float px = c.x, py = c.y, pz = c.z;
        if (!near) { c.x = vp[0] + 2f; c.y = vp[1]; c.z = vp[2]; }
        EconomyTest.useObject(c, vm[0].guid, vm[1].guid, vm[1].res, new float[] { vp[0], vp[1] + 1f, vp[2] });
        c.x = px; c.y = py; c.z = pz;
        ArenaTest.log(String.format("%s USE vendor %s at %s from %.1f m (claimed view position %s)", lab(c), vm[0].label(), PortalTest.v(vp), dist, near ? "own" : "2 m from the vendor"));
        ArenaTest.pump(2500);
        EconomyTest.Obj l67 = EconomyTest.first(c, 67), invObj = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.Row want = null;
        int res = item.equals("any") ? -1 : EconomyTest.res(item);
        for (EconomyTest.Row r : c.shop.values()) if (r.res == res || (res < 0 && want == null && r.price <= EconomyTest.gold(c))) want = r;
        if (want != null) { res = want.res; item = EconomyTest.rn(res); }
        String name = near ? "vendor-near" : "vendor-from-afar";
        if (want == null || l67 == null) {
            String d = lab(c) + " shop " + c.shop.size() + " rows, 67 " + EconomyTest.lab(l67) + " (no row for " + item + ") at " + String.format("%.1f m", dist);
            if (near) legit(name, false, d); else verdict(name, true, d);
            c.x = sx; c.y = sy; c.z = sz;
            return;
        }
        int before = ArenaTest.own(c, res), gold = EconomyTest.gold(c);
        int answers = c.answers.size();
        Object ggz = EconomyTest.msgs.create(EconomyTest.P_GGZ, Guid.make(c.node, Guid.os(l67.guid), Guid.obj(l67.guid)), EconomyTest.serverGuid(c, l67.guid));
        EconomyTest.msgs.set(ggz, "hnB", 0);
        EconomyTest.msgs.set(ggz, "bu", ++c.tag);
        EconomyTest.msgs.set(ggz, "gce", invObj == null ? 0L : invObj.guid);
        EconomyTest.msgs.set(ggz, "Mb", EconomyTest.serverGuid(c, want.guid));
        EconomyTest.msgs.set(ggz, "hnD", 1);
        EconomyTest.msgs.set(ggz, "hnE", want.price);
        EconomyTest.msgs.set(ggz, "Uk", Guid.make(c.serverNode, c.characterId, 50));
        EconomyTest.send(c, ggz);
        ArenaTest.pump(3500);
        Object ard = null;
        for (int i = answers; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals("ard")) ard = c.answers.get(i);
        int after = ArenaTest.own(c, res);
        String d = String.format("%s bought %s (price %.1f) from %.1f m: count %d -> %d, gold %d -> %d, answer %s", lab(c), item, want.price, dist, before, after, gold, EconomyTest.gold(c),
                ard == null ? "none" : EconomyTest.msgs.describe(ard));
        if (near) legit(name, after > before, d); else verdict(name, after <= before, d);
        c.x = sx; c.y = sy; c.z = sz;
        ArenaTest.pump(1000);
    }

    static void sell(EconomyTest.C c, String key, String item) throws Exception {
        EconomyTest.Obj[] vm = vendorAt(c, key);
        if (vm == null) { ArenaTest.result(false, lab(c) + " sell: no vendor near " + key); return; }
        float[] vp = PortalTest.meshPos(vm[1]);
        float dx = c.x - vp[0], dz = c.z - vp[2], d = (float) Math.sqrt(dx * dx + dz * dz);
        if (d > 2.5f) { c.x = vp[0] + dx / d * 2f; c.z = vp[2] + dz / d * 2f; c.y = vp[1]; }
        ArenaTest.pump(2000);
        c.shop.clear();
        EconomyTest.useObject(c, vm[0].guid, vm[1].guid, vm[1].res, new float[] { vp[0], vp[1] + 1f, vp[2] });
        ArenaTest.pump(2500);
        EconomyTest.Obj l66 = EconomyTest.first(c, 66), invObj = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.Obj it = null;
        if (item.equals("any")) { for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res != EconomyTest.R_GOLD && it == null) it = o; }
        else it = ownItem(c, EconomyTest.res(item));
        EconomyTest.printInv(c);
        if (l66 == null || it == null) { ArenaTest.result(false, lab(c) + " sell: 66 " + EconomyTest.lab(l66) + ", item " + EconomyTest.lab(it)); return; }
        int g0 = EconomyTest.gold(c), n0 = ArenaTest.own(c, it.res);
        Class<?> gk = Class.forName("gkw");
        java.lang.reflect.Constructor<?> k = gk.getDeclaredConstructor(); k.setAccessible(true);
        Object row = k.newInstance();
        EconomyTest.setF(row, "GUID", EconomyTest.table.newGuid(it.guid));
        EconomyTest.setF(row, "jW", Math.max(1, it.qty));
        EconomyTest.setF(row, "ResourceType", it.res);
        Object arr = java.lang.reflect.Array.newInstance(gk, 1); java.lang.reflect.Array.set(arr, 0, row);
        Object ggz = EconomyTest.msgs.create(EconomyTest.P_GGZ, Guid.make(c.node, Guid.os(l66.guid), Guid.obj(l66.guid)), EconomyTest.serverGuid(c, l66.guid));
        EconomyTest.msgs.set(ggz, "hnB", 0);
        EconomyTest.msgs.set(ggz, "bu", ++c.tag);
        EconomyTest.msgs.set(ggz, "gce", invObj == null ? 0L : invObj.guid);
        EconomyTest.msgs.set(ggz, "hnC", arr);
        EconomyTest.msgs.set(ggz, "Uk", Guid.make(c.serverNode, c.characterId, 50));
        int answers = c.answers.size();
        EconomyTest.send(c, ggz);
        ArenaTest.pump(3500);
        Object ard = null;
        for (int i = answers; i < c.answers.size(); i++) if (c.answers.get(i).getClass().getName().equals("ard")) ard = c.answers.get(i);
        int g1 = EconomyTest.gold(c), n1 = ArenaTest.own(c, it.res);
        verdict("zero-value-sale-pays-gold", !(g0 == 0 && g1 > 0 && n1 >= n0), String.format("%s sold %s: count %d -> %d, gold %d -> %d, answer %s", lab(c), it.label(), n0, n1, g0, g1,
                ard == null ? "none" : EconomyTest.msgs.describe(ard)));
    }
}
