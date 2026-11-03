package dfhost.frontend;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import java.util.List;
import java.util.Map;

/**
 * [enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md] TEST ONLY. Transport-level steps for the game's enchanting
 * (the item and the ingredients into the enchanting slots with the game's own inventory moves, the game's s_Enchantment skill
 * request) and the window's server helper (DfEnchant, "!ench"); run through the AuctionTest driver (its step() asks
 * EnchantTest.step), so AuctionTest's / CraftTest's / BankTest's / TesterTokenTest's steps work too.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.AuctionTest --port 46000 --account df64dev2 --character M --password-file FILE --db DIR --steps "..."
 * </pre>
 * Steps ({r_Name} in an argument becomes that resource's id; ';' stands for ','):
 *   ench:TEXT          say "!ench TEXT"
 *   eskill:L           GM: s_Enchantment at level L (the EconomyTest skill grant)
 *   estation[:GUID]    use the static r_Enchantment Station of that .lvl guid (default m21 788531009 at [-3641.7, 305.4, -4513.0];
 *                      tp next to it first: the server checks a real station stands within 10 m) and print the session answer
 *   econt              print the player inventory's containers (cdp attributes)
 *   eput:RES:SLOT[:N]  the largest own backpack stack of RES into enchanting slot SLOT (EnchantmentSlotTypes ordinal: 0 item,
 *                      5-8 prefix rare / 1 / 2 / 3, 9-12 postfix rare / 1 / 2 / 3, 1-4 transmutation); N = split N off the stack
 *   enchant            the game's enchanting request (4617 cgs SkillType s_Enchantment) and wait for its end (13 s timer)
 *   ewear:RES          own RES onto the paperdoll        edraw = unsheathe (the game's s_Unsheathe)
 *   eprep:K:T:N        Prepare bag: "!ench quote K T N", then "!ench prepare K T N <quoted total>"
 *   eback:RES          own RES from the enchanting slots back to the backpack (eunwear:RES: from the paperdoll)   eskillset:L = GM: every skill at level L
 */
public final class EnchantTest {
    static int pDim = -1;

    static int skill() {
        Integer id = EconomyTest.skillIds.get("s_Enchantment");
        return id == null ? 0 : id.intValue();
    }

    static boolean step(C c, String name, String arg) throws Exception {
        arg = CraftTest.sub(arg);
        if (pDim < 0) {
            pDim = 0;
            for (int i = 1; i < 2048; i++) {
                try {
                    if ("dim".equals(EconomyTest.msgs.className(i))) pDim = i;
                } catch (Throwable t) {
                    // not a proxy
                }
            }
            if (pDim > 0) EconomyTest.LOGGED.add(Integer.valueOf(pDim));
        }
        if (name.equals("ench")) AuctionTest.say(c, "!ench " + arg);
        else if (name.equals("eskill")) {
            EconomyTest.skillAdd(c, "s_Enchantment", Float.parseFloat(arg));
            TesterTokenTest.hold(c, 3000);
        } else if (name.equals("estation")) {
            int mark = c.answers.size();
            EconomyTest.useObject(c, -1L, Guid.make(c.node, 1, (arg.length() > 0 ? Integer.parseInt(arg.trim()) : 788531009) & 0xfffff), EconomyTest.res("r_Enchantment Station"), new float[]{c.x, c.y, c.z});
            TesterTokenTest.hold(c, 4000);
            boolean got = false;
            for (int k = mark; k < c.answers.size(); k++) {
                Object a = c.answers.get(k);
                if (a.getClass().getName().equals("dim")) got = true;
            }
            AuctionTest.out.println(AuctionTest.ts() + " ESTATION: enchanting session " + (got ? "BEGUN (dim)" : "NOT SEEN (proxy dim id " + pDim + ")"));
            if (!got) TesterTokenTest.fails++;
        } else if (name.equals("econt")) {
            Obj inv = EconomyTest.first(c, 55, c.characterId);
            if (inv != null) for (Map.Entry<String, String> e : inv.attrs.entrySet()) if (e.getKey().startsWith("cdp#")) AuctionTest.out.println(AuctionTest.ts() + " CONTAINER " + e.getKey() + " = " + e.getValue());
        } else if (name.equals("eput")) {
            String[] f = arg.split(":");
            int res = EconomyTest.res(f[0]), slot = Integer.parseInt(f[1]), n = f.length > 2 ? Integer.parseInt(f[2]) : 0;
            Obj item = null;
            for (Obj o : c.objs.values())
                if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId && !EconomyTest.inBank(c, o) && (item == null || o.qty > item.qty)) item = o;
            if (item == null) {
                AuctionTest.out.println(AuctionTest.ts() + " EPUT: no " + f[0] + " in the backpack - FAIL");
                TesterTokenTest.fails++;
                return true;
            }
            Obj inv = EconomyTest.first(c, 55, c.characterId);
            long root = EconomyTest.rootContainer(c, inv), ench = container(c, inv);
            if (n > 0 && item.qty > n) {
                Object ivt = EconomyTest.msgs.create(EconomyTest.P_IVT, Guid.make(c.node, c.characterId, 10025), EconomyTest.serverGuid(c, c.playerObj));
                EconomyTest.msgs.set(ivt, "bu", ++c.tag);
                EconomyTest.msgs.set(ivt, "FO", 2);
                EconomyTest.msgs.set(ivt, "dZf", root);
                EconomyTest.msgs.set(ivt, "dZg", item.guid);
                EconomyTest.msgs.set(ivt, "jjl", item.qty - n);
                EconomyTest.msgs.set(ivt, "eKO", n);
                EconomyTest.msgs.set(ivt, "GU", slot);
                EconomyTest.msgs.set(ivt, "dZi", ench);
                EconomyTest.msgs.set(ivt, "dZh", inv.guid);
                EconomyTest.send(c, ivt);
                AuctionTest.out.println(AuctionTest.ts() + " EPUT: 7969 ivt split " + n + " of " + item.label() + " -> enchanting slot " + slot + " (container " + Guid.str(ench) + ")");
            } else {
                EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, root, ench, inv.guid, slot);
            }
            TesterTokenTest.hold(c, 1500);
        } else if (name.equals("enchant")) {
            int s = skill();
            int mark = c.answers.size();
            Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(c, s), EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(cgs, "ConfigType", 0);
            EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
            EconomyTest.msgs.set(cgs, "SkillType", s);
            EconomyTest.send(c, cgs);
            AuctionTest.out.println(AuctionTest.ts() + " ENCHANT: 4617 cgs{s_Enchantment " + s + "}");
            long until = System.currentTimeMillis() + 22000;
            boolean done = false;
            while (!done && System.currentTimeMillis() < until) {
                TesterTokenTest.hold(c, 1000);
                for (String l : TesterTokenTest.lines(c, mark)) if (l.contains("SKILL_SUCCESS") || l.contains("SKILL_FAILURE") || l.contains("NOTIFICATION_CONSTRAINT")) done = true;
            }
            TesterTokenTest.hold(c, 1500);
            for (String l : TesterTokenTest.lines(c, mark)) AuctionTest.out.println(AuctionTest.ts() + "   LINE " + (l.length() > 240 ? l.substring(0, 240) : l));
        } else if (name.equals("ewear")) {
            int res = EconomyTest.res(arg);
            Obj item = null;
            for (Obj o : c.objs.values()) if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId) item = o;
            Obj inv = EconomyTest.first(c, 55, c.characterId);
            long paperdoll = 0;
            for (Map.Entry<String, String> e : inv.attrs.entrySet())
                if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) {
                    List<Long> g = EconomyTest.guidsIn(e.getValue());
                    paperdoll = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
                }
            if (item == null) {
                AuctionTest.out.println(AuctionTest.ts() + " EWEAR: no " + arg + " - FAIL");
                TesterTokenTest.fails++;
            } else {
                EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, EconomyTest.rootContainer(c, inv), paperdoll, inv.guid, 0);
                TesterTokenTest.hold(c, 2500);
            }
        } else if (name.equals("eprep")) {   // eprep:KIND:TYPE:N  "!ench quote", read the total, "!ench prepare ... total"
            String[] f = arg.split(":");
            int mark = c.answers.size();
            AuctionTest.say(c, "!ench quote " + f[0] + " " + f[1] + " " + f[2]);
            long total = -1;
            for (String l : TesterTokenTest.lines(c, mark)) {
                int k = l.indexOf("[ench] quote ");
                if (k < 0) continue;
                String[] q = l.substring(k + 13).split("\\|", -1);
                if (q.length >= 10) total = Long.parseLong(q[9].trim());
            }
            AuctionTest.out.println(AuctionTest.ts() + " EPREP: quoted total " + total);
            mark = c.answers.size();
            AuctionTest.say(c, "!ench prepare " + f[0] + " " + f[1] + " " + f[2] + " " + total);
            TesterTokenTest.hold(c, 6000);
            for (String l : TesterTokenTest.lines(c, mark)) if (l.indexOf("[ench] done") >= 0) AuctionTest.out.println(AuctionTest.ts() + "   DONE " + l);
        } else if (name.equals("eskillset")) {
            EconomyTest.skillSetAll(c, Float.parseFloat(arg));
            TesterTokenTest.hold(c, 3000);
        } else if (name.equals("eback") || name.equals("eunwear")) {
            int res = EconomyTest.res(arg);
            Obj inv = EconomyTest.first(c, 55, c.characterId);
            long ench = name.equals("eback") ? container(c, inv) : paperdoll(c, inv);
            Obj item = null;
            for (Obj o : c.objs.values()) if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId) item = o;
            if (item == null) {
                AuctionTest.out.println(AuctionTest.ts() + " EBACK: no " + arg + " - FAIL");
                TesterTokenTest.fails++;
            } else {
                EconomyTest.moveItem(c, EconomyTest.serverGuid(c, c.playerObj), item, ench, EconomyTest.rootContainer(c, inv), inv.guid, -1);
                TesterTokenTest.hold(c, 2000);
            }
        } else if (name.equals("edraw")) {
            Object cgsU = EconomyTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(c, EconomyTest.S_UNSHEATHE), EconomyTest.serverGuid(c, c.playerObj));
            EconomyTest.msgs.set(cgsU, "ConfigType", 0);
            EconomyTest.msgs.set(cgsU, "hQ", ++c.hq);
            EconomyTest.msgs.set(cgsU, "SkillType", EconomyTest.S_UNSHEATHE);
            EconomyTest.send(c, cgsU);
            AuctionTest.out.println(AuctionTest.ts() + " EDRAW: s_Unsheathe");
            TesterTokenTest.hold(c, 3000);
        } else return false;
        return true;
    }

    static long paperdoll(C c, Obj inv) {
        for (Map.Entry<String, String> e : inv.attrs.entrySet())
            if (e.getKey().startsWith("cdp#") && e.getValue().contains("dzG=3,")) {
                List<Long> g = EconomyTest.guidsIn(e.getValue());
                return Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
            }
        return 0;
    }

    /** the enchanting container of the player inventory: the cdp entry whose dzG is -Dench.dzg (default: not 0 root / 3 paperdoll) */
    static long container(C c, Obj inv) {
        String want = System.getProperty("ench.dzg");
        long found = 0;
        for (Map.Entry<String, String> e : inv.attrs.entrySet()) {
            if (!e.getKey().startsWith("cdp#")) continue;
            String v = e.getValue();
            boolean hit = want != null ? v.contains("dzG=" + want + ",") : !v.contains("dzG=0,") && !v.contains("dzG=3,");
            if (!hit) continue;
            List<Long> g = EconomyTest.guidsIn(v);
            if (!g.isEmpty()) found = Guid.make(c.node, Guid.os(g.get(0)), Guid.obj(g.get(0)));
        }
        return found;
    }
}
