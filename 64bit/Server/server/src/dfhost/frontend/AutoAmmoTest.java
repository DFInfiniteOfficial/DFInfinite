package dfhost.frontend;

import java.io.PrintStream;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [auto ammo 2026-10-23, notes/auto_ammo.md] Transport-level simulated client for the server-side auto ammunition
 * (DfAutoAmmo + the patched jua) and its dupe audit, on a private stack (Source/server_host/tools/autoammo_stack.sh,
 * Frontend client port 22410, accounts at access level 16). Test only. Re-uses the login / inventory model of
 * {@link EconomyTest} and the death / respawn / corpse helpers of {@link DeathMountTest}.
 *
 * Every step ends with an ARROWS line: the arrows the client sees per place (ammo slot, backpack, bank, corpse) and the
 * total + fired; {@code check} compares with the expected total (start - fired - dropped) and prints PASS / FAIL.
 * Steps: {@code gm}, {@code equip:<list>}, {@code skilladd:<s>}, {@code tp:x,y,z}, {@code wait:s}, {@code inv},
 * {@code wearbow} (move r_Shortbow onto the paperdoll), {@code unbow} (bow back to the backpack), {@code draw}
 * (s_Unsheathe Object), {@code sheathe}, {@code fire:N} (N archery shots: 4617 cgs s_Archery + 4620 es PRE_ATTACK /
 * PERFORMING), {@code unammo} (slot stack -> backpack), {@code ammoslot:<res>} (backpack stack -> paperdoll, by hand),
 * {@code rapid:N} (N slot <-> backpack moves sent without waiting, with draws in between), {@code drawunammo} (draw and
 * unequip the ammo in the same burst), {@code split:N} (split N arrows off the slot stack into the backpack),
 * {@code drop:<res>} (drop one stack of <res> on the ground; counted as dropped), {@code bankopen}, {@code bankput:<res>}
 * (deposit the largest backpack stack of <res>), {@code bankget} (withdraw every bank arrow stack), {@code suicide},
 * {@code rapidquit:N} (burst of moves + draws, then disconnect at once), {@code release}, {@code respawn}, {@code corpse}, {@code loot}, {@code quit}, {@code relog[:s]}, {@code dbcount}
 * (arrows in the saved character record), {@code expect:N} (set the expected total), {@code check}.
 */
public final class AutoAmmoTest {
    static PrintStream out = System.out;
    static final int S_SHEATHE = 531406960, S_ARCHERY = 494653829;
    static int[] ARROWS;
    static int fired, dropped, expected = -1;
    static String dbDir = dfhost.Home.path("Source/server_host/dbgate_autoammo");
    static int fails;

    static String ts() { return EconomyTest.ts(); }

    public static void main(String[] args) throws Exception {
        String account = "ammo" + (System.currentTimeMillis() % 100000), steps = "gm,inv";
        String equip = "r_Shortbow:1;r_Arrow_01:40;r_Arrow_01:25;r_Arrow_02:30";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--equip")) equip = args[++i];
            else if (args[i].equals("--db")) dbDir = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));   // [sea fortress 2026-11-02] the stack's dev password, never printed
        }
        EconomyTest.loadResourceTree();
        DeathMountTest.table = ProxyTable.loadDefault();
        DeathMountTest.msgs = new Msgs(new ProxyCodec(DeathMountTest.table));
        DeathMountTest.dbDir = dbDir;
        EconomyTest.table = DeathMountTest.table;
        EconomyTest.msgs = DeathMountTest.msgs;   // [sea fortress 2026-11-02] RecallTest.say (step say:) sends through EconomyTest.msgs
        EconomyTest.msgs = DeathMountTest.msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(DeathMountTest.P_IKW);
        ARROWS = new int[] { EconomyTest.res("r_Arrow_01"), EconomyTest.res("r_Arrow_02"), EconomyTest.res("r_Arrow Antitank") };
        C c = new C();
        c.account = account; c.lobbyM = character;
        if (!DeathMountTest.enter(c)) { out.println("LOGIN FAILED"); return; }
        for (String stp : EconomyTest.splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            try {
                c = step(c, name, arg);
            } catch (Exception e) {
                out.println(ts() + " step " + stp + " threw " + e);
                e.printStackTrace(out);
            }
            if (!c.closed) arrowsLine(c, stp);
        }
        out.println();
        out.println(ts() + " ===== end: fired " + fired + ", dropped " + dropped + ", check failures " + fails);
        out.println(ts() + " RESULT " + (fails == 0 ? "PASS" : "FAIL (" + fails + ")"));
        if (!c.closed) c.login.c.close();
    }

    static C step(C c, String name, String arg) throws Exception {
        if (name.equals("gm")) { EconomyTest.skillSetAll(c, 100f); hold(c, 1500); EconomyTest.skillAdd(c, "s_Archery", 100f); hold(c, 1500); }
        else if (name.equals("equip")) { EconomyTest.equip(c, arg); hold(c, 4000); }
        else if (name.equals("skilladd")) { EconomyTest.skillAdd(c, arg, 100f); hold(c, 3000); }
        else if (name.equals("tp")) DeathMountTest.teleport(c, EconomyTest.vec(arg));
        else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
        else if (name.equals("inv")) EconomyTest.printInv(c);
        else if (name.equals("wearbow")) DeathMountTest.wear(c, "r_Shortbow");
        else if (name.equals("unbow")) { Obj bow = findRes(c, EconomyTest.res("r_Shortbow"), true); if (bow != null) moveToBackpack(c, bow, true); }
        else if (name.equals("draw")) { skill(c, EconomyTest.S_UNSHEATHE); hold(c, 2500); }
        else if (name.equals("sheathe")) { skill(c, S_SHEATHE); hold(c, 2500); }
        else if (name.equals("fire")) fire(c, arg.length() == 0 ? 1 : Integer.parseInt(arg));
        // [sea fortress 2026-11-02] yaw:<deg> (0 = +Z) for the next shots; say:<text> (chat / GM ! commands, RecallTest.say)
        else if (name.equals("yaw")) { c.yaw = (float) Math.toRadians(Float.parseFloat(arg)); out.println(ts() + " YAW " + arg); }
        else if (name.equals("say")) { RecallTest.say(c, arg); hold(c, 2000); }
        else if (name.equals("unammo")) { Obj a = slotItem(c); if (a == null) out.println(ts() + " UNAMMO: slot empty"); else moveToBackpack(c, a, true); }
        else if (name.equals("ammoslot")) { Obj a = largest(c, EconomyTest.res(arg), false); if (a == null) out.println(ts() + " AMMOSLOT: none"); else moveToPaperdoll(c, a, true); }
        else if (name.equals("rapid")) rapid(c, Integer.parseInt(arg));
        else if (name.equals("rapidquit")) {   // logout mid-move: a burst of moves and draws, then the socket closes at once
            for (int i = 0; i < Integer.parseInt(arg); i++) {
                Obj a = slotItem(c);
                if (a != null && i % 2 == 0) moveToBackpack(c, a, false);
                else { Obj b = largest(c, 0, false); if (b != null) moveToPaperdoll(c, b, false); }
                skill(c, i % 2 == 0 ? EconomyTest.S_UNSHEATHE : S_SHEATHE);
            }
            out.println(ts() + " closing the socket right after the burst");
            c.login.c.close(); c.closed = true;
        }
        else if (name.equals("drawunammo")) {
            Obj a = slotItem(c);
            if (a != null) moveToBackpack(c, a, false);
            skill(c, EconomyTest.S_UNSHEATHE);
            hold(c, 3000);
        }
        else if (name.equals("bankdraw")) {   // deposit the slot / largest stack and ready the bow in the same burst
            if (bankInv == null) bankOpen(c);
            Obj a = slotItem(c); if (a == null) a = largest(c, 0, false);
            if (a != null && bankInv != null) EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), a, srcContainer(c, a), EconomyTest.rootContainer(c, bankInv), bankInv.guid, 0);
            skill(c, EconomyTest.S_UNSHEATHE);
            Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000);
            hold(c, 2500);
            if (a != null && hqm != null && Boolean.TRUE.equals(DeathMountTest.msgs.get(hqm, "eAN"))) c.bankItems.add(a.guid);
            out.println(ts() + " BANKDRAW " + (a == null ? "-" : a.label()) + ": " + (hqm == null ? "no answer" : DeathMountTest.msgs.describe(hqm)));
        }
        else if (name.equals("burstdie")) {   // death mid-move: moves + draws, then suicide at once
            for (int i = 0; i < 6; i++) {
                Obj a = slotItem(c);
                if (a != null) moveToBackpack(c, a, false); else { Obj b = largest(c, 0, false); if (b != null) moveToPaperdoll(c, b, false); }
                skill(c, EconomyTest.S_UNSHEATHE);
            }
            DeathMountTest.action(c, 1);
            hold(c, 3000);
        }
        else if (name.equals("split")) split(c, Integer.parseInt(arg));
        else if (name.equals("drop")) drop(c, EconomyTest.res(arg));
        else if (name.equals("bankopen")) bankOpen(c);
        else if (name.equals("bankput")) bankPut(c, EconomyTest.res(arg));
        else if (name.equals("bankget")) bankGet(c);
        else if (name.equals("suicide")) { DeathMountTest.action(c, 1); hold(c, 3000); }
        else if (name.equals("release")) DeathMountTest.release(c, -1);
        else if (name.equals("respawn")) DeathMountTest.waitRespawn(c, 60);
        else if (name.equals("corpse")) DeathMountTest.openCorpse(c);
        else if (name.equals("loot")) DeathMountTest.loot(c);
        else if (name.equals("quit")) { out.println(ts() + " closing the socket (disconnect without logout)"); c.login.c.close(); c.closed = true; }
        else if (name.equals("relog")) { c = DeathMountTest.relog(c, arg.length() == 0 ? 70 : Integer.parseInt(arg), false); }
        else if (name.equals("dbcount")) dbCount(c);
        else if (name.equals("expect")) { expected = Integer.parseInt(arg); out.println(ts() + " EXPECT total " + expected); }
        else if (name.equals("check")) check(c, arg);
        else if (name.equals("bpclear")) { DeathMountTest.inventoryOp(c, 1); hold(c, 6000); }
        else out.println("unknown step " + name);
        return c;
    }

    static void hold(C c, long ms) throws Exception { DeathMountTest.hold(c, ms); }

    // ================================================================== actions

    static void skill(C c, int skill) throws Exception {
        Object cgs = DeathMountTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(c, skill), EconomyTest.serverGuid(c, c.playerObj));
        DeathMountTest.msgs.set(cgs, "ConfigType", 0);
        DeathMountTest.msgs.set(cgs, "hQ", ++c.hq);
        DeathMountTest.msgs.set(cgs, "SkillType", skill);
        EconomyTest.send(c, cgs);
        out.println(ts() + " SKILL 4617 cgs " + (skill == EconomyTest.S_UNSHEATHE ? "s_Unsheathe Object" : skill == S_SHEATHE ? "s_Sheathe Object" : String.valueOf(skill)));
    }

    /** One archery shot as the client does it (evf.a(cgs) start, then 4620 es PRE_ATTACK and PERFORMING with view data). */
    static void fire(C c, int n) throws Exception {
        for (int i = 0; i < n; i++) {
            int before = slotQty(c);
            int[] n0 = counts(c);
            int hq = ++c.hq;
            long src = EconomyTest.src(c, S_ARCHERY);
            Object cgs = DeathMountTest.msgs.create(EconomyTest.P_CGS, src, EconomyTest.serverGuid(c, c.playerObj));
            DeathMountTest.msgs.set(cgs, "ConfigType", 0);
            DeathMountTest.msgs.set(cgs, "hQ", hq);
            DeathMountTest.msgs.set(cgs, "SkillType", S_ARCHERY);
            EconomyTest.send(c, cgs);
            hold(c, Long.getLong("fire.drawMs", 1300L).longValue());   // [sea fortress 2026-11-02] -Dfire.drawMs: a full draw before the release (the server holds an early release)
            for (int state : new int[] { 4, 5 }) {
                Object es = DeathMountTest.msgs.create(EconomyTest.P_ES, src, EconomyTest.serverGuid(c, c.playerObj));
                DeathMountTest.msgs.set(es, "SkillType", S_ARCHERY);
                DeathMountTest.msgs.set(es, "hQ", hq);
                DeathMountTest.msgs.set(es, "hR", state);
                if (state == 5) {
                    DeathMountTest.msgs.set(es, "hS", Boolean.TRUE);
                    DeathMountTest.msgs.set(es, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.6f, c.z));
                    DeathMountTest.msgs.set(es, "Rotation", EconomyTest.rot(c.yaw));
                    DeathMountTest.msgs.set(es, "hT", Double.valueOf(1.0));
                }
                EconomyTest.send(c, es);
            }
            hold(c, 1500);
            int after = slotQty(c);
            int[] n1 = counts(c);
            int used = (n0[0] + n0[1]) - (n1[0] + n1[1]);   // arrows gone from slot + backpack = shot (nothing else moves here)
            boolean shot = used > 0;
            if (shot) fired += used;
            out.println(ts() + " FIRE " + (i + 1) + "/" + n + ": slot " + before + " -> " + after + (shot ? " (arrow used)" : " (no arrow used)"));
        }
    }

    static void rapid(C c, int n) throws Exception {
        for (int i = 0; i < n; i++) {
            Obj a = slotItem(c);
            if (a != null) moveToBackpack(c, a, false);
            else { Obj b = largest(c, 0, false); if (b != null) moveToPaperdoll(c, b, false); }
            if (i % 3 == 1) skill(c, EconomyTest.S_UNSHEATHE);
            if (i % 3 == 2) skill(c, S_SHEATHE);
            hold(c, 60);
        }
        hold(c, 4000);
    }

    static void split(C c, int q) throws Exception {
        Obj a = slotItem(c);
        if (a == null || a.qty <= q) { out.println(ts() + " SPLIT: slot " + (a == null ? "empty" : "x" + a.qty)); return; }
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        Object ivt = DeathMountTest.msgs.create(EconomyTest.P_IVT, Guid.make(c.node, c.characterId, 10025), EconomyTest.serverGuid(c, c.playerObj));
        DeathMountTest.msgs.set(ivt, "bu", ++c.tag);
        DeathMountTest.msgs.set(ivt, "FO", 2);
        DeathMountTest.msgs.set(ivt, "dZf", paperdoll(c));
        DeathMountTest.msgs.set(ivt, "dZg", a.guid);
        DeathMountTest.msgs.set(ivt, "jjl", a.qty - q);
        DeathMountTest.msgs.set(ivt, "eKO", q);
        DeathMountTest.msgs.set(ivt, "dZi", EconomyTest.rootContainer(c, inv));
        DeathMountTest.msgs.set(ivt, "dZh", inv.guid);
        EconomyTest.send(c, ivt);
        out.println(ts() + " SPLIT: 7969 ivt{FO 2, " + a.label() + " keep " + (a.qty - q) + " move " + q + " -> backpack}");
        hold(c, 3000);
    }

    /** ctc with no target inventory = drop on the ground (fba: dZh null -> lru remove). */
    static void drop(C c, int res) throws Exception {
        Obj a = largest(c, res, true);
        if (a == null) { out.println(ts() + " DROP: none"); return; }
        int q = a.qty;
        Object ctc = DeathMountTest.msgs.create(EconomyTest.P_CTC, Guid.make(c.node, c.characterId, 10025), EconomyTest.serverGuid(c, c.playerObj));
        DeathMountTest.msgs.set(ctc, "dZf", EconomyTest.parentOf(c, a) == 0 ? EconomyTest.rootContainer(c, EconomyTest.first(c, 55, c.characterId)) : DeathMountTest.clientGuid(c, EconomyTest.parentOf(c, a)));
        DeathMountTest.msgs.set(ctc, "dZg", a.guid);
        DeathMountTest.msgs.set(ctc, "bu", ++c.tag);
        EconomyTest.send(c, ctc);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000);
        hold(c, 1500);
        boolean ok = !c.objs.containsKey(a.guid);
        if (ok) dropped += q;
        out.println(ts() + " DROP " + a.label() + ": " + (hqm == null ? "no answer" : DeathMountTest.msgs.describe(hqm)) + " -> " + (ok ? "dropped x" + q : "still here"));
    }

    static Obj bankInv;

    static void bankOpen(C c) throws Exception {
        Object hhj = DeathMountTest.msgs.create(EconomyTest.P_HHJ, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        DeathMountTest.msgs.set(hhj, "hXS", 2);
        DeathMountTest.msgs.set(hhj, "bp", Guid.make(c.node, 1, 728760932 & 0xfffff));
        DeathMountTest.msgs.set(hhj, "aau", -1L);
        DeathMountTest.msgs.set(hhj, "ResourceType", EconomyTest.R_BANK);
        DeathMountTest.msgs.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        DeathMountTest.msgs.set(hhj, "bu", ++c.tag);
        EconomyTest.send(c, hhj);
        Object cmx = EconomyTest.awaitAnswer(c, EconomyTest.P_CMX, 8000);
        hold(c, 2500);
        bankInv = EconomyTest.first(c, 95);
        out.println(ts() + " BANK: session " + (cmx == null ? "NONE" : "open") + ", bank inventory " + EconomyTest.lab(bankInv));
        // items already in the bank: own-space items whose parent is the bank root
        if (bankInv != null) {
            long root = EconomyTest.rootContainer(c, bankInv);
            for (Obj o : c.objs.values()) if (o.type == 30 && isArrow(o.res) && parentIs(c, o, root)) c.bankItems.add(o.guid);
        }
    }

    static void bankPut(C c, int res) throws Exception {
        if (bankInv == null) bankOpen(c);
        Obj a = largest(c, res, false);
        if (a == null || bankInv == null) { out.println(ts() + " BANKPUT: nothing / no bank"); return; }
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), a, srcContainer(c, a), EconomyTest.rootContainer(c, bankInv), bankInv.guid, 0);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 6000);
        hold(c, 1500);
        boolean ok = hqm != null && Boolean.TRUE.equals(DeathMountTest.msgs.get(hqm, "eAN"));
        if (ok) c.bankItems.add(a.guid);
        out.println(ts() + " BANKPUT " + a.label() + " -> " + (ok ? "deposited" : "refused " + (hqm == null ? "" : DeathMountTest.msgs.describe(hqm))));
        if (inv == null) return;
    }

    static void bankGet(C c) throws Exception {
        if (bankInv == null) bankOpen(c);
        Obj bankObj = EconomyTest.first(c, 115);
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        for (Long g : new ArrayList<Long>(c.bankItems)) {
            Obj o = c.objs.get(g);
            if (o == null || !isArrow(o.res)) continue;
            EconomyTest.moveItem(c, EconomyTest.serverGuid(c, bankObj.guid), o, EconomyTest.rootContainer(c, bankInv), EconomyTest.rootContainer(c, inv), inv.guid, 0);
            Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 6000);
            hold(c, 1500);
            boolean ok = hqm != null && Boolean.TRUE.equals(DeathMountTest.msgs.get(hqm, "eAN"));
            if (ok) c.bankItems.remove(g);
            out.println(ts() + " BANKGET " + o.label() + " -> " + (ok ? "withdrawn" : "refused"));
        }
    }

    static void moveToBackpack(C c, Obj item, boolean wait) throws Exception {
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, srcContainer(c, item), EconomyTest.rootContainer(c, inv), inv.guid, 0);
        if (wait) { Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000); hold(c, 1500); out.println(ts() + " -> backpack: " + (hqm == null ? "no answer" : DeathMountTest.msgs.describe(hqm))); }
    }

    static void moveToPaperdoll(C c, Obj item, boolean wait) throws Exception {
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, srcContainer(c, item), paperdoll(c), inv.guid, 0);
        if (wait) { Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 5000); hold(c, 1500); out.println(ts() + " -> paperdoll: " + (hqm == null ? "no answer" : DeathMountTest.msgs.describe(hqm))); }
    }

    static long srcContainer(C c, Obj item) {
        long p = EconomyTest.parentOf(c, item);
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        if (p == 0 || (inv != null && EconomyTest.sameObj(p, inv.guid))) return EconomyTest.rootContainer(c, inv);
        return DeathMountTest.clientGuid(c, p);
    }

    // ================================================================== model

    static long paperdoll(C c) {
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        if (inv == null) return 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) {
                List<Long> g = EconomyTest.guidsIn(e.getValue());
                return Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
            }
        return 0;
    }

    static boolean parentIs(C c, Obj o, long container) {
        String p = o.attrs.get("parent");
        if (p == null || container == 0) return false;
        List<Long> g = EconomyTest.guidsIn(p);
        return !g.isEmpty() && EconomyTest.sameObj(g.get(0), container);
    }

    static boolean isArrow(int res) { for (int a : ARROWS) if (a == res) return true; return false; }

    static boolean own(C c, Obj o) { return o.type == 30 && Guid.os(o.guid) == c.characterId; }

    static Obj slotItem(C c) {
        long pd = paperdoll(c);
        for (Obj o : c.objs.values()) if (own(c, o) && isArrow(o.res) && parentIs(c, o, pd) && !c.bankItems.contains(o.guid)) return o;
        return null;
    }

    static int slotQty(C c) { Obj a = slotItem(c); return a == null ? -1 : a.qty; }

    static Obj findRes(C c, int res, boolean inPaperdoll) {
        long pd = paperdoll(c);
        for (Obj o : c.objs.values()) if (own(c, o) && o.res == res && parentIs(c, o, pd) == inPaperdoll) return o;
        return null;
    }

    /** Largest backpack arrow stack of res (0 = any arrow); includeSlot also looks at the slot stack. */
    static Obj largest(C c, int res, boolean includeSlot) {
        long pd = paperdoll(c);
        java.util.Set<Long> corpse = new java.util.HashSet<Long>();
        for (Obj o : DeathMountTest.corpseItems(c)) corpse.add(o.guid);
        Obj best = null;
        for (Obj o : c.objs.values()) {
            if (!own(c, o) || !isArrow(o.res) || (res != 0 && o.res != res) || c.bankItems.contains(o.guid) || corpse.contains(o.guid)) continue;
            if (!includeSlot && parentIs(c, o, pd)) continue;
            if (best == null || o.qty > best.qty) best = o;
        }
        return best;
    }

    static int[] lastCounts;

    /** slot / backpack / bank / corpse arrows the client sees. */
    static int[] counts(C c) {
        long pd = paperdoll(c);
        java.util.Set<Long> corpse = new java.util.HashSet<Long>();
        for (Obj o : DeathMountTest.corpseItems(c)) corpse.add(o.guid);
        int slot = 0, bag = 0, bank = 0, inCorpse = 0, slotStacks = 0;
        for (Obj o : c.objs.values()) {
            if (o.type != 30 || !isArrow(o.res)) continue;
            int q = Math.max(o.qty, 0);
            if (corpse.contains(o.guid)) inCorpse += q;
            else if (Guid.os(o.guid) != c.characterId) continue;
            else if (c.bankItems.contains(o.guid)) bank += q;
            else if (parentIs(c, o, pd)) { slot += q; slotStacks++; }
            else bag += q;
        }
        return new int[] { slot, bag, bank, inCorpse, slotStacks };
    }

    static void arrowsLine(C c, String why) {
        int[] n = counts(c);
        lastCounts = n;
        int total = n[0] + n[1] + n[2] + n[3];
        Obj s = slotItem(c);
        out.println(ts() + " ARROWS after " + why + ": slot " + n[0] + (s == null ? "" : " (" + EconomyTest.rn(s.res) + ", " + n[4] + " stack(s))") + ", backpack " + n[1]
                + ", bank " + n[2] + ", corpse " + n[3] + " = " + total + "; fired " + fired + ", dropped " + dropped + " -> accounted " + (total + fired + dropped)
                + (expected >= 0 ? " (expected " + expected + ")" : ""));
    }

    /** check[:slotRule] - total + fired + dropped == expected; slotRule: full (slot non-empty), empty, one (exactly one slot stack). */
    static void check(C c, String rule) {
        int[] n = counts(c);
        int total = n[0] + n[1] + n[2] + n[3];
        boolean ok = expected < 0 || total + fired + dropped == expected;
        String why = ok ? "" : " conservation broken: " + (total + fired + dropped) + " != " + expected;
        if (rule.equals("full") && n[0] == 0) { ok = false; why += " slot empty"; }
        if (rule.equals("empty") && n[0] != 0) { ok = false; why += " slot not empty"; }
        if (n[4] > 1) { ok = false; why += " " + n[4] + " stacks in the paperdoll ammo slot"; }
        if (!ok) fails++;
        out.println(ts() + " CHECK" + (rule.length() > 0 ? " " + rule : "") + ": " + (ok ? "PASS" : "FAIL" + why));
    }

    /** Arrows in the saved character record (54,M,0) of the private dbgate (inventory kA + bank kB). */
    static void dbCount(C c) throws Exception {
        java.io.File src = new java.io.File(dbDir, "storage/objects.dat");
        java.io.File tmp = java.io.File.createTempFile("ammodump", ".dat");
        java.io.FileInputStream fin = new java.io.FileInputStream(src);
        java.io.FileOutputStream fout = new java.io.FileOutputStream(tmp);
        try { byte[] buf = new byte[65536]; int k; while ((k = fin.read(buf)) > 0) fout.write(buf, 0, k); } finally { fin.close(); fout.close(); }
        dfhost.dbgate.ObjectStore st = new dfhost.dbgate.ObjectStore(tmp);
        byte[] b = st.get(Guid.make(54, c.characterId, 0));
        st.close();
        tmp.delete();
        if (b == null) { out.println(ts() + " DBCOUNT: no record"); return; }
        Object gf = DeathMountTest.msgs.codec().decodeNested(b);
        int[] sum = new int[3];
        walk(EconomyTest.getF(gf, "kA"), sum, 0, false);
        walk(EconomyTest.getF(gf, "kB"), sum, 1, false);
        out.println(ts() + " DBCOUNT (saved record): inventory arrows " + (sum[0] + sum[2]) + " (paperdoll ammo slot " + sum[2] + ", backpack " + sum[0]
                + "), bank arrows " + sum[1] + " = " + (sum[0] + sum[1] + sum[2]) + "; fired " + fired + ", dropped " + dropped
                + (expected >= 0 ? (sum[0] + sum[1] + sum[2] + fired + dropped == expected ? " -> PASS" : " -> FAIL") : ""));
        if (expected >= 0 && sum[0] + sum[1] + sum[2] + fired + dropped != expected) fails++;
    }

    static void walk(Object n, int[] sum, int i, boolean inPaperdoll) {
        if (n == null) return;
        Object t = EconomyTest.getF(n, "lzY"), q = EconomyTest.getF(n, "jW");
        String name = String.valueOf(t);
        boolean pd = inPaperdoll || name.equals("paperdoll_container");
        if (q instanceof Number && (name.equals("r_Arrow_01") || name.equals("r_Arrow_02") || name.equalsIgnoreCase("r_Arrow Antitank")))
            sum[pd && i == 0 ? 2 : i] += ((Number) q).intValue();
        Object ch = EconomyTest.getF(n, "lAa");
        if (ch != null) for (int k = 0; k < Array.getLength(ch); k++) walk(Array.get(ch, k), sum, i, pd);
    }

    static final Map<String, Integer> unused = new TreeMap<String, Integer>();
}
