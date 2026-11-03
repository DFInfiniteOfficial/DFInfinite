package dfhost.frontend;

import java.util.ArrayList;
import java.util.List;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [housing 2026-10-23, notes/housing_impl.md] Transport-level simulated client for player housing on the private stack
 * (Source/server_host/tools/housetest_stack.sh, Frontend 22600). Re-uses the login / receive loop of {@link DeathMountTest}
 * and the shop / inventory model of {@link EconomyTest}. Test only.
 *
 * <pre>
 * housetest_stack.sh client --account NAME [--character M] --steps "gm,tp:2271,231,-4336,buy:r_House Deed_01,tp:..,claim,..."
 * </pre>
 * Steps: {@code gm}, {@code equip:<list>}, {@code tp:x,y,z}, {@code wait:s}, {@code inv}, {@code houses} (house / plot
 * objects in view), {@code buy:<resource>} (Edwin the Merchant must be in view), {@code claim} (double-click the deed:
 * 4617 cgs s_Use Item on r_House Deed_01, facing the plot), {@code build:<item>} (use a buildable item near the own
 * house), {@code door} (s_Use Object on the house = toggle the front door), {@code safe[:deposit|check|take]} (open the
 * house safe through the context menu OPEN_LOCAL_SAFE, deposit / list / withdraw --safe-item), {@code say:<text>},
 * {@code relog[:s]}, {@code quit}, {@code expect:<text>} (PASS if a chat notification or [recall] line containing the text
 * arrived since the last expect), {@code expectno:<text>}, {@code doorstate} (prints the door state attribute changes).
 */
public final class HousingTest {
    static final float[] PLOT = { 2266.4316f, 236.95447f, -4962.3356f };   // the plot the claim / distance steps aim at (goplot changes it)
    static int doorType = -1;
    static final int P_LXL = 670, P_JXS = 671;
    static String safeItem = "r_Leafblade";
    static int seenEvents = 0;

    public static void main(String[] args) throws Exception {
        String account = "house" + (System.currentTimeMillis() % 100000), steps = "gm,houses";
        String equip = "r_Gold:20000;r_Leafblade:1;r_Wood Axe:1";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--equip")) equip = args[++i];
            else if (args[i].equals("--db")) DeathMountTest.dbDir = args[++i];
            else if (args[i].equals("--safe-item")) safeItem = args[++i];
            else if (args[i].equals("--password-file")) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(args[++i]));   // [house taxes 2026-11-01]
        }
        EconomyTest.loadResourceTree();
        ProxyTable table = ProxyTable.loadDefault();
        Msgs msgs = new Msgs(new ProxyCodec(table));
        DeathMountTest.table = table; DeathMountTest.msgs = msgs;
        EconomyTest.table = table; EconomyTest.msgs = msgs;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.vendorName = "Edwin the Merchant";
        EconomyTest.LOGGED.add(1479);   // jag 1045: the door's open / close state (jgo.rc -> 11055 cyc to the subscribers), jsl = closed
        C c = new C();
        c.account = account; c.lobbyM = character;
        boolean in = DeathMountTest.enter(c);
        for (int k = 0; !in && k < 3; k++) {   // a relog inside the logout save window (~70 s) is refused: retry
            out("world entry refused (logout save window?) - retrying in 30 s");
            try { if (c.login != null && c.login.c != null) c.login.c.close(); } catch (Exception ignored) { }
            Thread.sleep(30000L);
            c = new C(); c.account = account; c.lobbyM = character;
            in = DeathMountTest.enter(c);
        }
        if (!in) { out("could not enter the world - FAIL"); return; }
        for (String stp : EconomyTest.splitSteps(steps)) {
            System.out.println();
            out("===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            if (name.equals("gm")) { EconomyTest.skillSetAll(c, 100f); hold(c, 2000); EconomyTest.equip(c, equip); hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("equip")) { EconomyTest.equip(c, arg); hold(c, 4000); EconomyTest.printInv(c); }
            else if (name.equals("tp")) DeathMountTest.teleport(c, EconomyTest.vec(arg));
            else if (name.equals("wait")) hold(c, (long) (Float.parseFloat(arg) * 1000));
            else if (name.equals("inv")) EconomyTest.printInv(c);
            else if (name.equals("houses")) houses(c);
            else if (name.equals("buy")) EconomyTest.shop(c, arg, "r_Wood Axe");
            else if (name.equals("claim")) claim(c, arg.length() == 0 ? "r_House Deed_01" : arg);
            else if (name.equals("build")) useItem(c, arg, "BUILD");
            else if (name.equals("door")) { if (arg.length() > 0) doorType = EconomyTest.res(arg); door(c); }
            else if (name.equals("goplot")) {   // goplot:x/y/z/dist - aim at that plot and stand dist m south of its centre
                String[] q = arg.split("/");
                PLOT[0] = Float.parseFloat(q[0]); PLOT[1] = Float.parseFloat(q[1]); PLOT[2] = Float.parseFloat(q[2]);
                DeathMountTest.teleport(c, new float[] {PLOT[0], PLOT[1] + 3f, PLOT[2] + Float.parseFloat(q[3])});
            }
            else if (name.equals("safe")) safe(c, arg.length() == 0 ? "check" : arg);
            else if (name.equals("paytax")) payTax(c);   // [house taxes 2026-11-01] context PAY_HOUSE_TAXES on the house
            else if (name.equals("say")) DeathMountTest.say(c, arg);
            else if (name.equals("relog")) c = DeathMountTest.relog(c, arg.length() == 0 ? 70 : Integer.parseInt(arg), false);
            else if (name.equals("quit")) { out("closing the socket"); c.login.c.close(); c.closed = true; }
            else if (name.equals("expect")) expect(c, arg, true);
            else if (name.equals("expectno")) expect(c, arg, false);
            else if (name.equals("me")) out(String.format("position [%.1f,%.1f,%.1f] (%.1f m from the plot)", c.x, c.y, c.z, distPlot(c)));
            else out("unknown step " + stp);
        }
        hold(c, 1000);
        out("got " + c.got);
        if (!c.closed) c.login.c.close();
        System.exit(0);
    }

    static void out(String s) { System.out.println(EconomyTest.ts() + " " + s); }
    static void hold(C c, long ms) throws Exception { DeathMountTest.hold(c, ms); }
    static float distPlot(C c) { float dx = c.x - PLOT[0], dz = c.z - PLOT[2]; return (float) Math.sqrt(dx * dx + dz * dz); }

    static boolean isHouse(int res) { return res >= 103179 && res <= 103190 || res == 103493 || res == 103494 || res == 103376 || res == 103377; }

    static List<Obj> houses(C c) {
        List<Obj> r = new ArrayList<Obj>();
        for (Obj o : c.objs.values()) {
            boolean h = isHouse(o.res) || (o.res >= 103180 && o.res <= 103540);
            if (h) { r.add(o); out("HOUSE OBJ " + o.label() + " attrs " + o.attrs); }
        }
        if (r.isEmpty()) out("HOUSE OBJ: none in view");
        return r;
    }

    static Obj house(C c) {
        Obj best = null;
        for (Obj o : c.objs.values()) if (isHouse(o.res) && (best == null || o.type > best.type)) best = o;
        return best;
    }

    static Obj item(C c, String resName) {
        int res = EconomyTest.res(resName);
        for (Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.type == 30 && o.res == res) return o;
        return null;
    }

    /** The deed's "double-click": s_Use Item {TargetObjectGUID = deed, Position = eye, Rotation = facing the plot} ->
     *  ldl -> 9239 ghu -> yr r_Deeds branch -> icm.s -> 2818 line (20 m) -> nearest r_Player Houses -> 5635 / 5636 -> 23814 claim. */
    static void claim(C c, String deed) throws Exception {
        float yaw = (float) Math.atan2(PLOT[0] - c.x, PLOT[2] - c.z);
        c.yaw = yaw;
        useItem(c, deed, "CLAIM");
    }

    static void useItem(C c, String resName, String tag) throws Exception {
        Obj it = item(c, resName);
        if (it == null) { out(tag + ": no " + resName + " in the backpack - FAIL"); EconomyTest.printInv(c); return; }
        int id = EconomyTest.skillIds.get("s_Use Item");
        Object cgs = DeathMountTest.msgs.create(DeathMountTest.P_CGS, EconomyTest.src(c, id), EconomyTest.serverGuid(c, c.playerObj));
        Msgs m = DeathMountTest.msgs;
        m.set(cgs, "ConfigType", 4 | 0x20);
        m.set(cgs, "hQ", ++c.hq);
        m.set(cgs, "SkillType", id);
        m.set(cgs, "TargetObjectGUID", it.guid);
        m.set(cgs, "TargetResourceType", it.res);
        m.set(cgs, "Position", new spenefett.util.SFVector3(c.x, c.y + 1.7f, c.z));
        m.set(cgs, "Rotation", EconomyTest.rot(c.yaw));
        m.set(cgs, "hT", Double.valueOf(0.5));
        EconomyTest.send(c, cgs);
        out(String.format("%s: 4617 cgs{s_Use Item, target %s, yaw %.2f, %.1f m from the plot}", tag, it.label(), c.yaw, distPlot(c)));
        hold(c, 6000);
        houses(c);
        EconomyTest.printInv(c);
    }

    /** s_Use Object on the house: dgy nN (r_Player Houses) -> 23822 ekh to the user's PSO -> icm (owner / tenant only) -> the house toggles its door. */
    static void door(C c) throws Exception {
        Obj h = house(c);
        if (doorType > 0) for (Obj o : c.objs.values()) if (o.res == doorType) h = o;
        if (h == null) { out("DOOR: no house in view - FAIL"); return; }
        EconomyTest.useObject(c, h.guid, h.guid, h.res, PLOT);
        hold(c, 4000);
    }

    /** The safe: context menu OPEN_LOCAL_SAFE (4873 hhj{hXS, aau = safe, ResourceType r_Player House Safe}) -> aqr 25860 lkm
     *  to the house -> fxj owner check -> 25861 exh -> bank session PLAYER_HOUSE_BANK (4865 cmx). */
    static void safe(C c, String mode) throws Exception {
        Obj safe = null;
        int safeRes = EconomyTest.res("r_Player House Safe");
        for (Obj o : c.objs.values()) if (o.res == safeRes) safe = o;
        if (safe == null) { out("SAFE: no r_Player House Safe in view"); houses(c); return; }
        Msgs m = DeathMountTest.msgs;
        java.util.Set<Long> before = EconomyTest.ownItems(c);
        int ord = ctx("OPEN_LOCAL_SAFE");
        Object hhj = m.create(EconomyTest.P_HHJ, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        m.set(hhj, "hXS", ord);
        Obj mesh = EconomyTest.meshOf(c, safe);
        out("SAFE: object " + safe.label() + ", mesh " + EconomyTest.lab(mesh));
        m.set(hhj, "bp", mesh != null ? mesh.guid : safe.guid);
        m.set(hhj, "aau", EconomyTest.serverGuid(c, safe.guid));
        m.set(hhj, "ResourceType", safeRes);
        m.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        m.set(hhj, "bu", ++c.tag);
        EconomyTest.send(c, hhj);
        out("SAFE: 4873 hhj{OPEN_LOCAL_SAFE(" + ord + "), aau " + Guid.str(EconomyTest.serverGuid(c, safe.guid)) + "}");
        Object cmx = EconomyTest.awaitAnswer(c, EconomyTest.P_CMX, 8000);
        hold(c, 2500);
        out("SAFE: session " + (cmx == null ? "NONE" : m.describe(cmx)));
        Obj inv95 = null;
        for (Obj o : c.objs.values()) if (o.type == 95 && Guid.os(o.guid) == Guid.os(safe.guid)) inv95 = o;   // the safe's storage (115 r_Bank / 119 / 95) is subscribed in the house's object space
        java.util.Set<Long> inSafe = new java.util.TreeSet<Long>();
        for (Long g : EconomyTest.ownItems(c)) if (!before.contains(g)) inSafe.add(g);
        for (Obj o : c.objs.values()) if (o.type == 30 && Guid.os(o.guid) == Guid.os(safe.guid)) inSafe.add(o.guid);   // stored items live in the house's space
        out("SAFE: storage inventory " + EconomyTest.lab(inv95) + (inv95 == null ? "" : " attrs " + inv95.attrs) + ", items shown on open: " + inSafe.size());
        for (Long g : inSafe) out("   in safe: " + EconomyTest.lab(c.objs.get(g)));
        if (inv95 == null) { out("SAFE: no session -> " + ("deny".equals(mode) ? "PASS (refused)" : "FAIL")); return; }
        if ("deny".equals(mode)) { out("SAFE: a session opened for a non-owner -> FAIL"); return; }
        long safeRoot = EconomyTest.rootContainer(c, inv95);
        Obj inv = EconomyTest.first(c, 55, c.characterId);
        long invRoot = EconomyTest.rootContainer(c, inv);
        if (mode.equals("deposit")) {
            Obj it = item(c, safeItem);
            if (it == null) { out("SAFE: no " + safeItem + " to deposit - FAIL"); return; }
            EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), it, invRoot, safeRoot, inv95.guid, 0);
            Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 6000);
            hold(c, 1500);
            boolean ok = hqm != null && Boolean.TRUE.equals(m.get(hqm, "eAN"));
            out("SAFE DEPOSIT " + it.label() + ": " + (hqm == null ? "NO ANSWER" : m.describe(hqm)) + " -> " + (ok ? "PASS" : "FAIL"));
        } else if (mode.equals("check")) {
            int res = EconomyTest.res(safeItem);
            boolean found = false;
            for (Long g : inSafe) { Obj o = c.objs.get(g); if (o != null && o.res == res) found = true; }
            out("SAFE CHECK: " + safeItem + (found ? " is in the safe -> PASS" : " NOT in the safe -> FAIL"));
        }
        EconomyTest.printInv(c);
    }

    /** [house taxes 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] the house's context command PAY_HOUSE_TAXES
     *  (4873 hhj{hXS, aau = house}) -> aqr -> 23823 guu to the house -> lqn takes the owed gold from the payer (7981) -> 23824 bbc. */
    static void payTax(C c) throws Exception {
        Obj h = null;   // the built house (its name attribute 1328 "Home of ..."), not a neighbouring plot base
        for (Obj o : c.objs.values()) if (isHouse(o.res) && String.valueOf(o.attrs).contains("Home of")) h = o;
        if (h == null) h = house(c);
        if (h == null) { out("PAYTAX: no house in view - FAIL"); return; }
        Msgs m = DeathMountTest.msgs;
        int gold0 = EconomyTest.count(c, EconomyTest.res("r_Gold"));
        Object hhj = m.create(EconomyTest.P_HHJ, Guid.make(c.node, c.characterId, 1000004), EconomyTest.serverGuid(c, c.playerObj));
        m.set(hhj, "hXS", ctx("PAY_HOUSE_TAXES"));
        Obj mesh = EconomyTest.meshOf(c, h);
        m.set(hhj, "bp", mesh != null ? mesh.guid : h.guid);
        m.set(hhj, "aau", EconomyTest.serverGuid(c, h.guid));
        m.set(hhj, "ResourceType", h.res);
        m.set(hhj, "Position", new spenefett.util.SFVector3(c.x, c.y, c.z));
        m.set(hhj, "bu", ++c.tag);
        EconomyTest.send(c, hhj);
        out("PAYTAX: 4873 hhj{PAY_HOUSE_TAXES, aau " + h.label() + "}");
        hold(c, 6000);
        int gold1 = EconomyTest.count(c, EconomyTest.res("r_Gold"));
        out("PAYTAX: backpack gold " + gold0 + " -> " + gold1 + " (paid " + (gold0 - gold1) + ")");
    }

    static int ctx(String name) throws Exception {
        Object[] v = Class.forName("spenefett.gamelogic.framework.object.session.SFContextConstants$ContextCommandTypes").getEnumConstants();
        for (Object o : v) if (o.toString().equals(name)) return ((Enum<?>) o).ordinal();
        throw new IllegalArgumentException(name);
    }

    /** Looks for a chat notification (name of aKM / aXI) or any answer text containing text, among the answers since the last expect. */
    static void expect(C c, String text, boolean want) throws Exception {
        hold(c, 500);
        StringBuilder all = new StringBuilder();
        for (int i = seenEvents; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            all.append(DeathMountTest.msgs.describe(a));
            for (String f : new String[] { "aXI", "aKM" }) {
                try { int v = DeathMountTest.msgs.getInt(a, f); if (v >= 0) all.append(' ').append(EconomyTest.notif(v)); } catch (Exception ignored) { }
            }
            all.append(" | ");
        }
        seenEvents = c.answers.size();
        boolean hit = all.indexOf(text) >= 0;
        out("EXPECT" + (want ? " " : " NO ") + "'" + text + "' -> " + (hit == want ? "PASS" : "FAIL"));
        if (hit != want) out("   searched: " + all);
    }
}
