package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [equip time 2026-11-01, cyg.java] TEST ONLY. Transport-level client (no game window): measures how long the server takes to
 * equip and unequip armour pieces (the armour timer of the inventory constraint manager dln, -Ddfhost.equipTimeScale). For each
 * item: GM /equip into the backpack, then the client's own 7960 ctc move backpack -> paperdoll (slot -1) and back (slot 0);
 * the time is from the send to the 7961 hqm answer. Never the owner's account df64dev.
 *
 *   java ... dfhost.frontend.EquipTimeTest --port 46000 --account df64dev2 --character M --password-file FILE
 *        [--items "r_Armor Plate Helmet,r_Armor Plate Torso,r_Armor Plate Legs"]
 */
public final class EquipTimeTest {
    public static void main(String[] args) throws Exception {
        String account = "df64dev2", pw = null, items = "r_Armor Plate Helmet,r_Armor Plate Torso,r_Armor Plate Legs";
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--password-file")) pw = args[++i];
            else if (args[i].equals("--items")) items = args[++i];
        }
        if (account.equals("df64dev")) throw new IllegalArgumentException("never the owner's account df64dev");
        if (pw != null) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(pw));
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(EconomyTest.P_HQM);
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        if (!EconomyTest.enter(c)) { System.out.println("RESULT: login failed"); System.exit(2); }
        String[] list = items.split(",");
        StringBuilder eq = new StringBuilder();
        for (String it : list) eq.append(eq.length() == 0 ? "" : ";").append(it.trim()).append(":1");
        EconomyTest.equip(c, eq.toString());
        EconomyTest.hold(c, 4000);
        StringBuilder sum = new StringBuilder();
        for (String it : list) {
            it = it.trim();
            EconomyTest.Obj o = AutoToolTest.own(c, it);
            if (o == null) { sum.append(it).append(": not in the inventory\n"); continue; }
            EconomyTest.Obj inv = EconomyTest.first(c, 55, c.characterId);
            long pack = EconomyTest.rootContainer(c, inv), doll = AutoToolTest.paperdoll(c, inv);
            if (AutoToolTest.inPaperdoll(c, o)) {   // left on from an earlier run: take it off first
                EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), o, doll, pack, inv.guid, 0);
                EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 30000);
                EconomyTest.hold(c, 1500);
            }
            long on = time(c, o, pack, doll, inv.guid, -1);
            EconomyTest.hold(c, 1500);
            boolean worn = AutoToolTest.inPaperdoll(c, o);
            long off = time(c, o, doll, pack, inv.guid, 0);
            EconomyTest.hold(c, 1500);
            String line = String.format("%-24s equip %6d ms (worn after: %s)   unequip %6d ms (back in pack: %s)", it, on, worn, off,
                    !AutoToolTest.inPaperdoll(c, o));
            System.out.println(EconomyTest.ts() + " TIMING " + line);
            sum.append(line).append('\n');
        }
        System.out.println();
        System.out.println("==== SUMMARY ====");
        System.out.print(sum);
        try { c.login.c.close(); } catch (Exception ignored) { }
        System.exit(0);
    }

    /** ms from the 7960 ctc send to the 7961 hqm answer; negative = refused (hqm eAN false), -999999 = no answer in 30 s. */
    static long time(EconomyTest.C c, EconomyTest.Obj o, long from, long to, long inv, int slot) throws Exception {
        long t = System.nanoTime();
        EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), o, from, to, inv, slot);
        Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 30000);
        long ms = (System.nanoTime() - t) / 1000000L;
        if (hqm == null) return -999999;
        Object ok = EconomyTest.getF(hqm, "eAN");
        return Boolean.TRUE.equals(ok) ? ms : -ms;
    }

    private EquipTimeTest() { }
}
