/*
 * [crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md "Prepare bag" (the owner's final design)] PREPARE BAG, at a
 * crafting station (the character's crafting session must be open and offer the skill): the server builds a bag IN THE BANK with
 * the tool and the materials of the chosen recipe x amount, taken from the bank. Every rule is decided here:
 *   - materials: the recipe's ingredients (the game's euj.n: same types and amounts the crafting skill takes per item); only
 *     COMPLETE crafts are packed: when the bank is short, as many complete crafts as it holds, and the quote names what is missing;
 *   - tool: the skill's tool type (euj.n's first entry). Not packed when the backpack already carries one; else the bank's tool
 *     with the most durability left (Xh) at no charge; else the cheapest tool of that type an NPC shop sells, bought at the vendor
 *     price (base cost x prepare.vendorPriceFactor, as the game's vendors with InteractionSellAdjustValue 1.0);
 *   - only items lying loose in a bank tab are used; bags in the bank (earlier prepared bags too) are left whole;
 *   - bag: an EMPTY container at the top level of the shown bank tab, at no charge; else a new prepare.bagType bought at the vendor
 *     price;
 *   - fee prepare.fee; optional delivery prepare.deliveryFee: the bag moves into the backpack, refused WITHOUT charge when the
 *     backpack would be over its weight limit (the game's kna.cda) - the bag then stays in the bank;
 *   - payment: backpack gold first, then the bank (as the vendors, DfBank.vendorTopUp);
 *   - the client's confirmed total must equal the server's (prices or bank changed in between: nothing is done, a new quote is sent).
 * Atomic: everything happens in ONE game-thread step in ONE storage object (backpack + bank are the character's gf, saved together
 * by the game's single-character save requested at the end, DfBank.saveSoon). Items stored in other bank tabs are first brought
 * into the shown tab with DfBank.fetch (crash safe by itself). Any failure undoes the moves done so far (created items removed,
 * moved items back to the bank's top level) and refunds the gold. The gold is taken before anything is packed, so gold packed as a
 * material is never taken as payment. Stored items are fetched one per tick (DfBank.fetch saves each), nothing is charged until
 * the final packing step. Every prepare is in audit.log.
 * Bank moves use DfBank's API for other features (find / fetch / moveInto / splitInto / saveSoon, record / place / removeTree).
 */
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DfCraftPrepare {
    private DfCraftPrepare() {
    }

    /** one ingredient of the plan */
    static final class Need {
        int type, perCraft, inBank, take;
        final List<DfBank.Hit> from = new ArrayList<DfBank.Hit>();
    }

    static final class Plan {
        int skill, res, asked, crafts;
        aax recipe;
        final List<Need> needs = new ArrayList<Need>();
        int toolType, toolBuy;
        String toolSource = "none";   // carried | bank | buy | none
        DfBank.Hit toolHit;
        long toolPrice;
        buk bag;
        int bagBuy;
        long bagPrice;
        long packGold, bankGold;
        String why;

        long total(boolean deliver) {
            return DfCraft.fee + toolPrice + bagPrice + (deliver ? DfCraft.deliveryFee : 0);
        }
    }

    // ------------------------------------------------------------------ shop catalogue (what NPC shops sell)

    static Set<Integer> sold;

    /** every item type listed in an NPC shop inventory (xml-files/server/resourcecontainers/shop inventory) */
    static Set<Integer> sold() {
        if (sold != null) return sold;
        Set<Integer> r = new HashSet<Integer>();
        Map<String, Integer> lower = new HashMap<String, Integer>();
        try {
            dux t = hsj.bvJ();
            fcv items = t.hv("r_Items");
            if (items != null) walk(t, items, lower, 0);
            File d = new File(System.getProperty("dfhost.dataRoot", "."), "xml-files/server/resourcecontainers/shop inventory");
            File[] fs = d.listFiles();
            Pattern p = Pattern.compile("<SFResourceName>\\s*<SFString Value=\"([^\"]+)\"");
            if (fs != null) for (File f : fs) {
                if (!f.getName().toLowerCase().endsWith(".xml")) continue;
                byte[] b = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                try {
                    int o = 0;
                    while (o < b.length) {
                        int k = in.read(b, o, b.length - o);
                        if (k < 0) break;
                        o += k;
                    }
                } finally {
                    in.close();
                }
                Matcher m = p.matcher(new String(b, "UTF-8"));
                while (m.find()) {
                    Integer ty = lower.get(m.group(1).trim().toLowerCase());
                    if (ty != null) r.add(ty);
                }
            }
            DfCraft.log("shop catalogue: " + r.size() + " item types sold by NPC shops (" + (fs == null ? 0 : fs.length) + " files in " + d + ")");
        } catch (Throwable e) {
            DfCraft.log("shop catalogue: " + e);
        }
        sold = r;
        return r;
    }

    static void walk(dux t, fcv at, Map<String, Integer> out, int depth) {
        if (depth > 24) return;
        for (fcv c = t.d(at); c != null; c = t.e(c)) {
            if (c.getName() != null) out.put(c.getName().toLowerCase(), Integer.valueOf(c.getType()));
            walk(t, c, out, depth + 1);
        }
    }

    static long vendorPrice(int type) {
        try {
            Object f = hsj.bvJ().pi(type);
            double base = f instanceof cex ? ((cex) f).acZ() : 0;
            if (base <= 0) return -1;
            return Math.max(1, Math.round(base * DfCraft.vendorFactor));
        } catch (Throwable e) {
            return -1;
        }
    }

    /** the cheapest type an NPC shop sells that is the wanted type or under it; 0 when none */
    static int cheapestSold(int want) {
        int best = 0;
        long bp = Long.MAX_VALUE;
        dux t = hsj.bvJ();
        for (Integer ty : sold()) {
            int x = ty.intValue();
            if (x != want && !t.isDescendant(x, want)) continue;
            long p = vendorPrice(x);
            if (p > 0 && p < bp) {
                bp = p;
                best = x;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ the plan

    static Plan plan(beo body, int skill, int res, int qty) {
        Plan p = new Plan();
        p.skill = skill;
        p.res = res;
        p.asked = Math.max(0, Math.min(1000, qty));
        if (!DfCraft.prepareOn) return refuse(p, "Prepare bag is switched off on this server.");
        if (p.asked <= 0) return refuse(p, "Choose how many to craft first.");
        int[] offered = DfCraft.stationSkills(body);
        boolean ok = false;
        if (offered != null) for (int s : offered) if (s == skill) ok = true;
        if (!ok) return refuse(p, "Prepare bag works at a crafting station: use the station first.");
        kor k = body.aty().jm(skill);
        if (!(k instanceof loa)) return refuse(p, "You do not have that crafting skill.");
        p.recipe = euj.aN(skill, res);
        if (p.recipe == null) return refuse(p, "There is no such recipe for this skill.");
        hou[] all = euj.n(k, p.recipe);
        if (all == null || all.length < 2) return refuse(p, "That recipe has no materials.");
        gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
        if (pack == null || bank == null) return refuse(p, "Your bank is not loaded yet - try again in a moment.");
        p.packGold = pack.ccY().sN(DfAuction.gold());
        p.bankGold = bank.ccY().sN(DfAuction.gold());
        List<DfBank.Hit> hits = DfBank.find(body, 0);
        // materials
        int crafts = p.asked;
        for (int i = 1; i < all.length; i++) {
            if (all[i] == null || all[i].ResourceType <= 0 || all[i].jW <= 0) continue;
            Need n = null;
            for (Need x : p.needs) if (x.type == all[i].ResourceType) n = x;
            if (n == null) {
                n = new Need();
                n.type = all[i].ResourceType;
                p.needs.add(n);
                for (DfBank.Hit h : hits) if (h.res > 0 && DfCraft.counts(h.res, n.type) && DfCraft.loose(bank, h)) {
                    n.from.add(h);
                    n.inBank += h.qty;
                }
            }
            n.perCraft += all[i].jW;
        }
        for (Need n : p.needs) crafts = Math.min(crafts, n.inBank / n.perCraft);
        p.crafts = Math.max(0, crafts);
        for (Need n : p.needs) n.take = n.perCraft * p.crafts;
        // tool
        p.toolType = all[0] != null ? all[0].ResourceType : 0;
        if (p.toolType > 0) {
            if (pack.ccY().u(p.toolType, true) > 0) p.toolSource = "carried";
            else {
                DfBank.Hit best = null;
                float bd = -1f;
                for (DfBank.Hit h : hits) {
                    if (h.res <= 0 || !DfCraft.counts(h.res, p.toolType) || !DfCraft.loose(bank, h)) continue;
                    float d = h.live && h.item != null ? h.item.Xh() : 0f;   // stored tools: durability unknown, used after live ones
                    if (best == null || d > bd) {
                        best = h;
                        bd = d;
                    }
                }
                if (best != null) {
                    p.toolSource = "bank";
                    p.toolHit = best;
                } else {
                    p.toolBuy = cheapestSold(p.toolType);
                    if (p.toolBuy <= 0) return refuse(p, "No shop sells a " + DfAuction.name(p.toolType) + " and you have none: get one first.");
                    p.toolSource = "buy";
                    p.toolPrice = vendorPrice(p.toolBuy);
                }
            }
        }
        // bag: an empty container at the top level of the shown tab
        aji root = bank.ccW().api();
        if (root != null && root.xB()) {
            for (Object o : root.xz()) {
                aji n = (aji) o;
                if (n.xA() instanceof buk && ((buk) n.xA()).zv() && !n.xB() && bank.ccX().ix(((buk) n.xA()).getGUID())) {
                    p.bag = (buk) n.xA();
                    break;
                }
            }
        }
        if (p.bag == null) {
            p.bagBuy = hsj.bvJ().getType(DfCraft.bagType);
            p.bagPrice = p.bagBuy > 0 ? vendorPrice(p.bagBuy) : -1;
            if (p.bagBuy <= 0 || p.bagPrice <= 0) return refuse(p, "No bag to use (prepare.bagType " + DfCraft.bagType + " is not an item with a price).");
        }
        if (p.crafts <= 0) p.why = "Your bank does not hold the materials for even one " + DfAuction.name(res) + ".";
        return p;
    }

    static Plan refuse(Plan p, String why) {
        p.why = why;
        return p;
    }

    // ------------------------------------------------------------------ !craft quote

    static void quote(jis pso, beo body, int skill, int res, int qty) {
        Plan p = plan(body, skill, res, qty);
        send(pso, p);
    }

    /** [craft] quote <res>|<asked>|<crafts>|<fee>|<bag price>|<bag: bank|buy:type>|<tool price>|<tool: carried|bank:tab|buy:type|none>|
     *  <delivery fee>|<total without delivery>|<backpack gold>|<bank gold>|<type:qty;..packed>|<type:missing;..>|<why> */
    static void send(jis pso, Plan p) {
        StringBuilder items = new StringBuilder(), miss = new StringBuilder();
        for (Need n : p.needs) {
            items.append(items.length() > 0 ? ";" : "").append(n.type).append(':').append(n.take);
            int want = n.perCraft * p.asked;
            if (n.inBank < want) miss.append(miss.length() > 0 ? ";" : "").append(n.type).append(':').append(want - n.inBank);
        }
        String bag = p.bag != null ? "bank" : p.bagBuy > 0 ? "buy:" + p.bagBuy : "none";
        String tool = p.toolSource.equals("buy") ? "buy:" + p.toolBuy : p.toolSource.equals("bank") && p.toolHit != null ? "bank:" + p.toolHit.tab : p.toolSource;
        DfCraft.machine(pso, "quote " + p.res + "|" + p.asked + "|" + p.crafts + "|" + DfCraft.fee + "|" + Math.max(0, p.bagPrice) + "|" + bag + "|"
                + Math.max(0, p.toolPrice) + "|" + tool + "|" + DfCraft.deliveryFee + "|" + p.total(false) + "|" + p.packGold + "|" + p.bankGold + "|"
                + items + "|" + miss + "|" + (p.why == null ? "" : p.why.replace('|', ' ')));
    }

    // ------------------------------------------------------------------ !craft prepare

    /** a confirmed prepare waiting for stored bank items to come into the shown tab (DfBank.fetch: one at a time, each saves) */
    static final class Job {
        int m, skill, res, qty;
        boolean deliver;
        long expected, until;
    }

    static final Map<Integer, Job> jobs = new HashMap<Integer, Job>();

    static void prepare(jis pso, beo body, int skill, int res, int qty, boolean deliver, long expected) {
        Job j = new Job();
        j.m = body.getGUID().getObjectSpaceGUID();
        j.skill = skill;
        j.res = res;
        j.qty = qty;
        j.deliver = deliver;
        j.expected = expected;
        j.until = System.currentTimeMillis() + 30000L;
        jobs.put(Integer.valueOf(j.m), j);
        step(j, body, pso);
    }

    /** DfCraft.tick: the waiting jobs */
    static void tick() {
        if (jobs.isEmpty()) return;
        for (Job j : new ArrayList<Job>(jobs.values())) {
            beo body = DfAuction.bodyOf(j.m);
            jis pso = body == null ? null : DfAuction.pso(body);
            if (body == null || pso == null) {
                jobs.remove(Integer.valueOf(j.m));
                DfCraft.log("prepare of M=" + j.m + " dropped (logged out before it started; nothing charged)");
                continue;
            }
            step(j, body, pso);
        }
    }

    /** one step: check the plan and the price; bring ONE stored item into the shown tab; when every item is live, pack */
    static void step(Job j, beo body, jis pso) {
        Plan p = plan(body, j.skill, j.res, j.qty);
        if (p.why != null) {
            finishRefused(j, pso, p, p.why, true);
            return;
        }
        long total = p.total(j.deliver);
        if (j.expected != total) {
            finishRefused(j, pso, p, "The price changed to " + DfBank.fmt(total) + " gold. Nothing was charged - check the new price and confirm again.", true);
            return;
        }
        long goldMat = 0;
        for (Need n : p.needs) if (n.type == DfAuction.gold()) goldMat += n.take;
        if (p.packGold + p.bankGold - goldMat < total) {
            finishRefused(j, pso, p, "Not enough gold: this costs " + DfBank.fmt(total) + ", you carry " + DfBank.fmt(p.packGold) + " and your bank holds "
                    + DfBank.fmt(p.bankGold) + (goldMat > 0 ? " (" + DfBank.fmt(goldMat) + " of it goes into the bag as material)" : "") + ". Nothing was charged.", false);
            return;
        }
        // stored items still needed: fetch one (a fetch while another change is saving returns null: try again next tick)
        DfBank.Hit stored = null;
        for (Need n : p.needs) {
            int left = n.take;
            for (DfBank.Hit h : n.from) {
                if (left <= 0) break;
                if (!h.live && stored == null) stored = h;
                left -= h.qty;
            }
        }
        if (stored == null && p.toolSource.equals("bank") && !p.toolHit.live) stored = p.toolHit;
        if (stored != null) {
            if (System.currentTimeMillis() > j.until) {
                finishRefused(j, pso, p, "Your stored bank tabs are busy saving - try again in a moment. Nothing was charged.", false);
                return;
            }
            buk got = DfBank.fetch(body, stored.stashId);
            if (got != null) DfCraft.log("prepare " + DfCraft.who(body) + ": brought " + stored.name + " from bank tab " + stored.tab + " into the shown tab");
            return;   // next tick: plan again with it live
        }
        jobs.remove(Integer.valueOf(j.m));
        pack(pso, body, p, j.deliver, total, goldMat);
    }

    static void finishRefused(Job j, jis pso, Plan p, String why, boolean quote) {
        jobs.remove(Integer.valueOf(j.m));
        DfCraft.refused++;
        if (quote) send(pso, p);
        done(pso, p, 0, false, why);
    }

    /** every item is live in the shown tab: pay, build the bag, pack; any failure undoes everything (ONE game-thread step) */
    static void pack(jis pso, beo body, Plan p, boolean deliver, long total, long goldMat) {
        gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
        List<buk> created = new ArrayList<buk>(), moved = new ArrayList<buk>();
        String fail = null;
        buk bag = p.bag;
        long[] paid = null;
        try {
            List<Object[]> takes = new ArrayList<Object[]>();   // {buk, Integer qty}
            for (Need n : p.needs) {
                int left = n.take;
                for (DfBank.Hit h : n.from) {
                    if (left <= 0) break;
                    if (!h.live || h.item == null) continue;
                    int t = Math.min(left, h.item.eo());
                    takes.add(new Object[]{h.item, Integer.valueOf(t)});
                    left -= t;
                }
                if (left > 0) {
                    fail = "Your bank holds less " + DfAuction.name(n.type) + " than a moment ago.";
                    break;
                }
            }
            buk tool = p.toolSource.equals("bank") ? p.toolHit.item : null;
            // the gold first, before anything is packed (gold packed as a material is never taken as payment)
            if (fail == null) {
                paid = pay(pack, bank, total);
                if (paid == null) fail = "The gold could not be taken.";
            }
            if (fail == null && bag == null) {
                bag = DfBank.place(record(p.bagBuy), bank, null);
                created.add(bag);
            }
            aji bagNode = fail == null ? bank.ccW().fp(bag.getGUID()) : null;
            if (fail == null && bagNode == null) fail = "The bag could not be made.";
            if (fail == null && tool != null) {
                if (DfBank.moveInto(body, tool, bag)) moved.add(tool);
                else fail = "Your " + DfAuction.name(tool.br()) + " is in use and cannot be packed.";
            } else if (fail == null && p.toolSource.equals("buy")) {
                created.add(DfBank.place(record(p.toolBuy), bank, bagNode));
            }
            for (int i = 0; fail == null && i < takes.size(); i++) {
                buk b = (buk) takes.get(i)[0];
                int t = ((Integer) takes.get(i)[1]).intValue();
                buk got = t >= b.eo() ? (DfBank.moveInto(body, b, bag) ? b : null) : DfBank.splitInto(body, b, t, bag);
                if (got == null) fail = "Your " + DfAuction.name(b.br()) + " is in use and cannot be packed.";
                else moved.add(got);
            }
        } catch (Throwable e) {
            fail = "Something went wrong (" + e + ").";
            DfCraft.log("prepare " + DfCraft.who(body) + ": " + e);
        }
        if (fail != null) {
            undo(bank, created, moved);
            if (paid != null) refund(pack, bank, paid[0], paid[1]);
            DfCraft.refused++;
            DfCraft.audit("PREPARE REFUSED " + DfCraft.who(body) + " " + DfAuction.name(p.res) + " x" + p.crafts + ": " + fail + " (moves undone"
                    + (paid != null ? ", " + total + " gold refunded" : "") + ")");
            done(pso, p, 0, false, fail + " Nothing was charged.");
            return;
        }
        long charged = total;
        // delivery: only when it does not put the backpack over its weight limit; else refunded and the bag stays in the bank
        boolean delivered = false;
        String note = "";
        if (deliver) {
            try {
                aji node = bank.ccW().fp(bag.getGUID());
                buk inPack = DfBank.place(DfBank.record(bag, node), pack, null);
                aji packNode = pack.ccW().fp(inPack.getGUID());
                if (pack.cda()) {
                    DfBank.removeTree(pack, packNode);
                    note = " Delivery refused: the bag would put you over your weight limit, so the delivery fee was not charged - take the bag from your bank.";
                } else {
                    DfBank.removeTree(bank, node);
                    bag = inPack;
                    delivered = true;
                }
            } catch (Throwable e) {
                DfCraft.log("deliver " + DfCraft.who(body) + ": " + e);
                note = " Delivery failed, so it was not charged; the bag is in your bank.";
            }
            if (!delivered) {
                long fromBank = Math.min(paid[1], DfCraft.deliveryFee);
                refund(pack, bank, DfCraft.deliveryFee - fromBank, fromBank);
                charged -= DfCraft.deliveryFee;
            }
        }
        DfBank.saveSoon(body);
        DfCraft.prepared++;
        StringBuilder what = new StringBuilder();
        for (Need n : p.needs) what.append(what.length() > 0 ? ", " : "").append(n.take).append(' ').append(DfAuction.name(n.type));
        DfCraft.audit("PREPARE " + DfCraft.who(body) + " " + DfAuction.name(p.res) + " x" + p.crafts + " (asked " + p.asked + "): " + what + "; tool " + p.toolSource
                + (p.toolBuy > 0 ? " " + DfAuction.name(p.toolBuy) + " " + p.toolPrice : "") + "; bag " + (p.bag != null ? "from bank" : "bought " + p.bagPrice)
                + "; fee " + DfCraft.fee + (delivered ? "; delivered " + DfCraft.deliveryFee : deliver ? "; delivery refused (refunded)" : "") + "; charged " + charged
                + " (paid backpack " + paid[0] + " / bank " + paid[1] + "; before: backpack " + p.packGold + " / bank " + p.bankGold + ")");
        String text = "Prepared a bag for " + p.crafts + " x " + DfAuction.name(p.res) + (delivered ? " - it is in your backpack." : " - it is in your bank.")
                + " Charged " + DfBank.fmt(charged) + " gold." + note;
        done(pso, p, charged, delivered, text);
    }

    /** gold from the backpack first, then the bank; all or nothing; returns {from backpack, from bank} or null */
    static long[] pay(gxu pack, gxu bank, long amount) {
        if (amount <= 0) return new long[]{0, 0};
        int g = DfAuction.gold();
        long inPack = pack.ccY().sN(g), inBank = bank.ccY().sN(g);
        if (inPack + inBank < amount) return null;
        long a = Math.min(inPack, amount), b = amount - a;
        if (a > 0 && !pack.ccY().aU(g, (int) a)) return null;
        if (b > 0 && !bank.ccY().aU(g, (int) b)) {
            refund(pack, bank, a, 0);
            return null;
        }
        return new long[]{a, b};
    }

    /** gold back where it was taken from */
    static void refund(gxu pack, gxu bank, long toPack, long toBank) {
        try {
            if (toPack > 0) DfAuction.materialize(DfAuction.goldRecord(toPack), pack);
        } catch (Throwable e) {
            DfCraft.audit("REFUND FAILED " + toPack + " gold to a backpack: " + e);
        }
        try {
            if (toBank > 0) DfAuction.materialize(DfAuction.goldRecord(toBank), bank);
        } catch (Throwable e) {
            DfCraft.audit("REFUND FAILED " + toBank + " gold to a bank: " + e);
        }
    }

    /** moved items back to the bank's top level, created items removed */
    static void undo(gxu bank, List<buk> created, List<buk> moved) {
        try {
            aji root = bank.ccW().api();
            for (buk b : moved) {
                aji n = bank.ccW().fp(b.getGUID());
                if (n != null && root != null && n.xy() != root) bank.b(b, root);
            }
            for (int i = created.size() - 1; i >= 0; i--) {
                aji n = bank.ccW().fp(created.get(i).getGUID());
                if (n != null) DfBank.removeTree(bank, n);
            }
        } catch (Throwable e) {
            DfCraft.log("undo: " + e);
        }
    }

    /** a new item record (one piece, default attributes) */
    static lwx record(int type) {
        lwx x = new lwx();
        x.lzY = hsj.bvJ().getName(type);
        x.jW = 1;
        x.jZ = new dsy[0];
        x.cRu = true;
        return x;
    }

    /** [craft] done <res>|<crafts>|<charged>|<delivered 0|1>|<text> */
    static void done(jis pso, Plan p, long charged, boolean delivered, String text) {
        DfCraft.machine(pso, "done " + p.res + "|" + (charged > 0 ? p.crafts : 0) + "|" + charged + "|" + (delivered ? 1 : 0) + "|" + text.replace('|', ' '));
    }
}
