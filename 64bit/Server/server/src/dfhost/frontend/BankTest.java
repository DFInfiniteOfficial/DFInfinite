package dfhost.frontend;

import dfhost.frontend.EconomyTest.C;

/**
 * [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md] TEST ONLY. Transport-level simulated client for the bank tabs, bank sort
 * and vendor purchases paid from the bank (DfBank). Same login / options as {@link AuctionTest}; its steps work here too.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.BankTest --port 46000 --account df64dev2 --character M --password-file FILE --db DIR --steps "..."
 * </pre>
 * Steps (comma separated; ';' inside an argument stands for ','):
 *   bank:TEXT      say "!bank TEXT" (the bank tools window's request line); bankgm:TEXT = say "!bankgm TEXT"
 *   bankitem:RES   an own item of RES in the bank as $item (after bankopen)
 *   bankopen       open the personal bank (4873 hhj OPEN_PERSONAL_ACCOUNT at the player's position; stand next to a bank)
 *   bankput:RES    move the largest own backpack item of RES into the bank (the game's own 7960 move) and print the answer
 *   shop:RES       use the vendor (EconomyTest --vendor, default "Eanna the Merchant") and buy one RES
 *   + AuctionTest's / TesterTokenTest's steps (say, expect, expectno, wait, inv, tp, dbgold, dbitem, use, quit ...)
 */
public final class BankTest {
    public static void main(String[] args) throws Exception {
        AuctionTest.main(args);   // the AuctionTest driver; its step() asks BankTest.step first
    }

    static boolean step(C c, String name, String arg) throws Exception {
        if (name.equals("bank")) AuctionTest.say(c, "!bank " + arg);
        else if (name.equals("bankgm")) AuctionTest.say(c, "!bankgm " + arg);
        else if (name.equals("ahbuy")) {   // buy the cheapest Buy Now listing of another seller (twice: the first may move gold from other tabs)
            AuctionTest.say(c, "!ah list 0 price 0 1 " + (arg.length() > 0 ? arg : "5000") + " buy");
            String id = null, price = null;
            for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) {
                int k = l.indexOf("[ah] row ");
                if (k < 0) continue;
                String[] f = l.substring(k + 9).split("\\|");
                if (f.length > 11 && f[6].equals("B") && f[11].equals("0")) {
                    id = f[0];
                    price = f[7];
                    break;
                }
            }
            if (id == null) {
                AuctionTest.out.println(AuctionTest.ts() + " AHBUY: no Buy Now listing of another seller - FAIL");
                TesterTokenTest.fails++;
                return true;
            }
            AuctionTest.out.println(AuctionTest.ts() + " AHBUY listing " + id + " for " + price);
            AuctionTest.say(c, "!ah buy " + id + " " + price);
            TesterTokenTest.hold(c, 2000);
            AuctionTest.say(c, "!ah buy " + id + " " + price);
        } else if (name.equals("bankitem")) {   // an own item IN the bank as $item (after bankopen)
            int res = EconomyTest.res(arg);
            for (EconomyTest.Obj o : c.objs.values())
                if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId && c.bankItems.contains(o.guid)) AuctionTest.item = Guid.os(o.guid) + "." + Guid.obj(o.guid);
            AuctionTest.out.println(AuctionTest.ts() + " BANKITEM " + arg + " -> $item = " + AuctionTest.item);
        } else if (name.equals("bankopen")) {
            java.util.Set<Long> before = EconomyTest.ownItems(c);
            AutoAmmoTest.bankOpen(c);
            for (Long g : EconomyTest.ownItems(c)) if (!before.contains(g)) c.bankItems.add(g);   // what the bank sent are bank items
        } else if (name.equals("bankput")) {
            int res = EconomyTest.res(arg);
            EconomyTest.Obj item = null, bankInv = AutoAmmoTest.bankInv;
            for (EconomyTest.Obj o : c.objs.values())
                if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId && !c.bankItems.contains(o.guid)) item = o;
            if (item == null || bankInv == null) {
                AuctionTest.out.println(AuctionTest.ts() + " BANKPUT: no " + arg + " in the backpack / no bank open");
                TesterTokenTest.fails++;
                return true;
            }
            TesterTokenTest.lineMark = c.answers.size();
            EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, AutoAmmoTest.srcContainer(c, item), EconomyTest.rootContainer(c, bankInv), bankInv.guid, 0);
            Object hqm = EconomyTest.awaitAnswer(c, EconomyTest.P_HQM, 6000);
            TesterTokenTest.hold(c, 2500);
            boolean ok = hqm != null && Boolean.TRUE.equals(DeathMountTest.msgs.get(hqm, "eAN"));
            if (ok) c.bankItems.add(item.guid);
            AuctionTest.out.println(AuctionTest.ts() + " BANKPUT " + item.label() + " -> " + (ok ? "DEPOSITED" : "REFUSED " + (hqm == null ? "(no answer)" : DeathMountTest.msgs.describe(hqm))));
            for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) AuctionTest.out.println(AuctionTest.ts() + "   LINE " + (l.length() > 240 ? l.substring(0, 240) : l));
        } else if (name.equals("shop")) {
            TesterTokenTest.lineMark = c.answers.size();
            EconomyTest.shop(c, arg, "r_Dragon Scale");   // only the buy matters: the sell half finds no Dragon Scale and only prints that
            for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) AuctionTest.out.println(AuctionTest.ts() + "   LINE " + (l.length() > 240 ? l.substring(0, 240) : l));
        } else return false;
        return true;
    }
}
