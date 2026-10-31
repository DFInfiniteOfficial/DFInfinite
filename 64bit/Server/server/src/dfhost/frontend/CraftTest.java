package dfhost.frontend;

import dfhost.frontend.EconomyTest.C;

/**
 * [crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md] TEST ONLY. Transport-level steps for the crafting window's server
 * side (DfCraft / DfCraftPrepare) and the game's own crafting request; run through the AuctionTest driver (its step() asks
 * CraftTest.step), so AuctionTest's / BankTest's / TesterTokenTest's steps work too.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.AuctionTest --port 46000 --account df64dev2 --character M --password-file FILE --db DIR --steps "..."
 * </pre>
 * Steps ({r_Name} in an argument becomes that resource's id; ';' stands for ','):
 *   craft:TEXT         say "!craft TEXT"
 *   wskill:L           GM: s_Weaponsmithing at level L (the EconomyTest skill grant)
 *   station[:GUID]     use a workstation (default the anvil 729810870 at Sanguine [4580.1, 244.3, -2532.2]; tp there first) and wait
 *                      for the crafting session (4867 adp)
 *   make:RES:N         the game's crafting request (4617 cgs ConfigType 0x10, dBD RES, dBE N-1) as the crafting window sends it
 *   have:RES           print the backpack count of RES
 *   prep:RES:QTY:DEL   "!craft quote" s_Weaponsmithing RES QTY, read the quoted total, then "!craft prepare ... DEL total"
 */
public final class CraftTest {
    static final int S_WS = EconomyTest.S_WEAPONSMITHING;

    static String sub(String s) {
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            int a = s.indexOf('{', i);
            if (a < 0) {
                b.append(s.substring(i));
                break;
            }
            int e = s.indexOf('}', a);
            b.append(s.substring(i, a)).append(EconomyTest.res(s.substring(a + 1, e)));
            i = e + 1;
        }
        return b.toString().replace(';', ',');
    }

    static boolean step(C c, String name, String arg) throws Exception {
        arg = sub(arg);
        if (name.equals("craft")) AuctionTest.say(c, "!craft " + arg);
        else if (name.equals("wskill")) {
            EconomyTest.skillAdd(c, "s_Weaponsmithing", Float.parseFloat(arg));
            TesterTokenTest.hold(c, 3000);
        } else if (name.equals("station")) {
            EconomyTest.useObject(c, -1L, Guid.make(c.node, 1, (arg.length() > 0 ? Integer.parseInt(arg.trim()) : 729810870) & 0xfffff), EconomyTest.R_ANVIL, new float[]{c.x, c.y, c.z});
            Object adp = EconomyTest.awaitAnswer(c, EconomyTest.P_ADP, 6000);
            AuctionTest.out.println(AuctionTest.ts() + " STATION: session " + (adp == null ? "NONE (no 4867 adp)" : EconomyTest.msgs.describe(adp)));
            if (adp == null) TesterTokenTest.fails++;
        } else if (name.equals("make")) {
            String[] f = arg.split(":");
            int res = Integer.parseInt(f[0]), n = Integer.parseInt(f[1]);
            Long so = EconomyTest.skillObj(c, S_WS);
            long src = so != null ? so : Guid.make(c.node, c.characterId, 1000004);
            Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, src, EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(cgs, "ConfigType", 0x10);
            EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
            EconomyTest.msgs.set(cgs, "SkillType", S_WS);
            EconomyTest.msgs.set(cgs, "dBD", res);
            EconomyTest.msgs.set(cgs, "dBE", n - 1);
            EconomyTest.send(c, cgs);
            AuctionTest.out.println(AuctionTest.ts() + " MAKE: 4617 cgs{s_Weaponsmithing, 0x10, dBD " + res + ", dBE " + (n - 1) + "}");
        } else if (name.equals("have")) {
            int res = Integer.parseInt(arg);
            AuctionTest.out.println(AuctionTest.ts() + " COUNT " + EconomyTest.resNames.get(res) + " = " + AuctionTest.own(c, res) + " (gold " + AuctionTest.own(c, EconomyTest.R_GOLD) + ")");
        } else if (name.equals("prep")) {
            String[] f = arg.split(":");
            int mark = c.answers.size();
            AuctionTest.say(c, "!craft quote " + S_WS + " " + f[0] + " " + f[1]);
            long base = -1, del = 0;
            for (String l : TesterTokenTest.lines(c, mark)) {
                int k = l.indexOf("[craft] quote ");
                if (k < 0) continue;
                String[] q = l.substring(k + 14).split("\\|", -1);
                if (q.length >= 10) {
                    base = Long.parseLong(q[9].trim());
                    del = Long.parseLong(q[8].trim());
                }
            }
            boolean d = f.length > 2 && f[2].equals("1");
            long total = base + (d ? del : 0);
            if (f.length > 3) total = Long.parseLong(f[3]);   // a wrong total on purpose
            AuctionTest.say(c, "!craft prepare " + S_WS + " " + f[0] + " " + f[1] + " " + (d ? 1 : 0) + " " + total);
            TesterTokenTest.hold(c, 6000);
            for (String l : TesterTokenTest.lines(c, mark)) if (l.indexOf("[craft] done") >= 0) AuctionTest.out.println(AuctionTest.ts() + "   DONE " + l);
        } else return false;
        return true;
    }
}
