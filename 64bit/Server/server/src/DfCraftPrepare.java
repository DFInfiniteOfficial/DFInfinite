/*
 * [crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md "Prepare bag" (the owner's final design) + "Prepare bag API"]
 * PREPARE BAG: the server builds a bag IN THE BANK with a tool and the materials for N units of something, taken from the bank.
 * The crafting window uses it for recipes (recipeKit: the station session must offer the skill); other features (the enchanting
 * window) build their own Kit. Every rule is decided here:
 *   - materials: the Kit's per-unit list (recipes: the game's euj.n, the same types and amounts the crafting skill takes); only
 *     COMPLETE units are packed: when the bank is short, as many complete units as it holds, and the quote names what is missing;
 *   - only items lying loose in a bank tab are used; bags in the bank (earlier prepared bags too) are left whole;
 *   - tool: the Kit's tool type. Not packed when the backpack already carries one; else the loose bank tool with the most
 *     durability left (Xh) at no charge; else the cheapest tool of that type an NPC shop sells, bought at the vendor price
 *     (base cost x prepare.vendorPriceFactor, as the game's vendors with InteractionSellAdjustValue 1.0);
 *   - bag: an EMPTY container at the top level of the shown bank tab, at no charge; else a new prepare.bagType at the vendor price;
 *   - fee prepare.fee; delivery prepare.deliveryFee: the bag moves into the backpack, refused WITHOUT charge when the backpack would
 *     be over its weight limit (the game's kna.cda) - the bag then stays in the bank. Delivery is either part of the prepare
 *     (deliver = true) or asked right after it (deliver(): the bag prepared last, within 15 minutes);
 *   - payment: backpack gold first, then the bank (as the vendors, DfBank.vendorTopUp), taken from gold stacks OUTSIDE the bag
 *     (gold packed as a material is never taken as payment);
 *   - the client's confirmed total must equal the server's (prices or bank changed in between: nothing is done, a new quote is sent).
 * Atomic: the packing happens in ONE game-thread step in ONE storage object (backpack + bank are the character's gf, saved together
 * by the game's single-character save requested at the end, DfBank.saveSoon). Items stored in other bank tabs are first brought
 * into the shown tab with DfBank.fetch, one per tick (each fetch saves; nothing is charged until the packing step). Any failure undoes
 * the moves (created items removed, moved items back to the bank's top level) and refunds the gold. Every prepare is in audit.log.
 * Bank moves use DfBank's API for other features (find / fetch / moveInto / splitInto / saveSoon, record / place / removeTree).
 *
 * API (game thread; see CRAFTING_UI_DESIGN.md "Prepare bag API"):
 *   Kit k = new Kit(prefix, key, label, units); k.add(type, perUnit); k.toolType = t; k.guard = ...;   or recipeKit(body, skill, res, n)
 *   quote(pso, body, kit)                     -> "[prefix] quote ..."
 *   prepare(pso, body, kit, deliver, total)   -> "[prefix] done ..." (after any stored-tab fetches, a few ticks)
 *   deliver(pso, body, prefix)                -> "[prefix] delivered ..."  (the bag prepared last)
 *   tick()                                    every GameLogic tick (DfCraft.tick calls it)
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
import spenefett.util.SFGUID;

public final class DfCraftPrepare {
    private DfCraftPrepare() {
    }

    /** re-checked at every step of a prepare: null = allowed, else why not (e.g. "use the station first") */
    public interface Guard {
        String why(beo body);
    }

    /** what to pack: units x the per-unit materials, plus one tool */
    public static final class Kit {
        public final String prefix, key, label;   // machine line prefix ("craft" -> "[craft] ..."), the id echoed in the lines, a name for texts
        public final int asked;
        public final List<int[]> perUnit = new ArrayList<int[]>();   // {type, qty per unit}
        public int toolType;                       // 0 = no tool
        public Guard guard;
        public String why;                         // set when the kit itself cannot be built

        public Kit(String prefix, String key, String label, int units) {
            this.prefix = prefix;
            this.key = key;
            this.label = label;
            this.asked = Math.max(0, Math.min(1000, units));
        }

        public Kit add(int type, int qty) {
            if (type > 0 && qty > 0) perUnit.add(new int[]{type, qty});
            return this;
        }
    }

    /** one material of the plan */
    static final class Need {
        int type, perUnit, inBank, take;
        final List<DfBank.Hit> from = new ArrayList<DfBank.Hit>();
    }

    public static final class Plan {
        Kit kit;
        public int units;
        final List<Need> needs = new ArrayList<Need>();
        int toolBuy;
        String toolSource = "none";   // carried | bank | buy | none
        DfBank.Hit toolHit;
        long toolPrice;
        buk bag;
        int bagBuy;
        long bagPrice;
        long packGold, bankGold;
        public String why;

        public long total(boolean deliver) {
            return DfCraft.fee + toolPrice + bagPrice + (deliver ? DfCraft.deliveryFee : 0);
        }
    }

    // ------------------------------------------------------------------ the crafting recipe kit

    /** a recipe x qty at the crafting station: the game's ingredients (euj.n: [0] the skill's tool), the station re-checked */
    public static Kit recipeKit(beo body, final int skill, int res, int qty) {
        Kit k = new Kit("craft", String.valueOf(res), DfAuction.name(res), qty);
        k.guard = new Guard() {
            public String why(beo b) {
                int[] offered = DfCraft.stationSkills(b);
                if (offered != null) for (int s : offered) if (s == skill) return null;
                return "Prepare bag works at a crafting station: use the station first.";
            }
        };
        kor sk = body.aty().jm(skill);
        aax r = sk instanceof loa ? euj.aN(skill, res) : null;
        hou[] all = r == null ? null : euj.n(sk, r);
        if (!(sk instanceof loa)) k.why = "You do not have that crafting skill.";
        else if (r == null) k.why = "There is no such recipe for this skill.";
        else if (all == null || all.length < 2) k.why = "That recipe has no materials.";
        else {
            k.toolType = all[0] != null ? all[0].ResourceType : 0;
            for (int i = 1; i < all.length; i++) if (all[i] != null) k.add(all[i].ResourceType, all[i].jW);
        }
        return k;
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

    public static Plan plan(beo body, Kit kit) {
        Plan p = new Plan();
        p.kit = kit;
        if (!DfCraft.prepareOn) return refuse(p, "Prepare bag is switched off on this server.");
        if (kit.why != null) return refuse(p, kit.why);
        if (kit.asked <= 0) return refuse(p, "Choose how many first.");
        String g = kit.guard == null ? null : kit.guard.why(body);
        if (g != null) return refuse(p, g);
        if (kit.perUnit.isEmpty()) return refuse(p, "There is nothing to pack.");
        gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
        if (pack == null || bank == null) return refuse(p, "Your bank is not loaded yet - try again in a moment.");
        p.packGold = gold(pack, null);
        p.bankGold = gold(bank, null) + DfBank.storedGold(DfBank.acc(body.getGUID().getObjectSpaceGUID()));   // [bank tabs rev 3] every tab
        List<DfBank.Hit> hits = DfBank.find(body, 0);
        for (int[] u : kit.perUnit) {
            Need n = null;
            for (Need x : p.needs) if (x.type == u[0]) n = x;
            if (n == null) {
                n = new Need();
                n.type = u[0];
                p.needs.add(n);
                for (DfBank.Hit h : hits) if (h.res > 0 && DfCraft.counts(h.res, n.type) && DfCraft.loose(bank, h)) {
                    n.from.add(h);
                    n.inBank += h.qty;
                }
            }
            n.perUnit += u[1];
        }
        int units = kit.asked;
        for (Need n : p.needs) units = Math.min(units, n.inBank / n.perUnit);
        p.units = Math.max(0, units);
        for (Need n : p.needs) n.take = n.perUnit * p.units;
        if (kit.toolType > 0) {
            if (pack.ccY().u(kit.toolType, true) > 0) p.toolSource = "carried";
            else {
                DfBank.Hit best = null;
                float bd = -1f;
                for (DfBank.Hit h : hits) {
                    if (h.res <= 0 || !DfCraft.counts(h.res, kit.toolType) || !DfCraft.loose(bank, h)) continue;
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
                    p.toolBuy = cheapestSold(kit.toolType);
                    if (p.toolBuy <= 0) return refuse(p, "No shop sells a " + DfAuction.name(kit.toolType) + " and you have none: get one first.");
                    p.toolSource = "buy";
                    p.toolPrice = vendorPrice(p.toolBuy);
                }
            }
        }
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
        if (p.units <= 0) p.why = "Your bank does not hold the materials for even one " + kit.label + ".";
        return p;
    }

    static Plan refuse(Plan p, String why) {
        p.why = why;
        return p;
    }

    // ------------------------------------------------------------------ quote

    public static void quote(jis pso, beo body, Kit kit) {
        send(pso, plan(body, kit));
    }

    /** [p] quote <key>|<asked>|<units>|<fee>|<bag price>|<bag: bank|buy:type>|<tool price>|<tool: carried|bank:tab|buy:type|none>|
     *  <delivery fee>|<total without delivery>|<backpack gold>|<bank gold>|<type:qty;..packed>|<type:missing;..>|<why> */
    static void send(jis pso, Plan p) {
        StringBuilder items = new StringBuilder(), miss = new StringBuilder();
        for (Need n : p.needs) {
            items.append(items.length() > 0 ? ";" : "").append(n.type).append(':').append(n.take);
            int want = n.perUnit * p.kit.asked;
            if (n.inBank < want) miss.append(miss.length() > 0 ? ";" : "").append(n.type).append(':').append(want - n.inBank);
        }
        String bag = p.bag != null ? "bank" : p.bagBuy > 0 ? "buy:" + p.bagBuy : "none";
        String tool = p.toolSource.equals("buy") ? "buy:" + p.toolBuy : p.toolSource.equals("bank") && p.toolHit != null ? "bank:" + p.toolHit.tab : p.toolSource;
        line(pso, p.kit.prefix, "quote " + p.kit.key + "|" + p.kit.asked + "|" + p.units + "|" + DfCraft.fee + "|" + Math.max(0, p.bagPrice) + "|" + bag + "|"
                + Math.max(0, p.toolPrice) + "|" + tool + "|" + DfCraft.deliveryFee + "|" + p.total(false) + "|" + p.packGold + "|" + p.bankGold + "|"
                + items + "|" + miss + "|" + (p.why == null ? "" : p.why.replace('|', ' ')));
    }

    // ------------------------------------------------------------------ prepare

    /** a confirmed prepare waiting for stored bank items to come into the shown tab */
    static final class Job {
        int m;
        Kit kit;
        boolean deliver;
        long expected, until;
    }

    static final Map<Integer, Job> jobs = new HashMap<Integer, Job>();
    /** the bag prepared last per character, for deliver(): {bag guid, time} */
    static final Map<Integer, Object[]> lastBag = new HashMap<Integer, Object[]>();
    static final long DELIVER_WINDOW = 15 * 60 * 1000L;

    public static void prepare(jis pso, beo body, Kit kit, boolean deliver, long expected) {
        Job j = new Job();
        j.m = body.getGUID().getObjectSpaceGUID();
        j.kit = kit;
        j.deliver = deliver;
        j.expected = expected;
        j.until = System.currentTimeMillis() + 30000L;
        jobs.put(Integer.valueOf(j.m), j);
        step(j, body, pso);
    }

    /** every GameLogic tick: the waiting jobs */
    public static void tick() {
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
        Plan p = plan(body, j.kit);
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
            buk got = DfBank.fetch(body, stored.stashId);   // null while another change saves: try again next tick
            if (got != null) DfCraft.log("prepare " + DfCraft.who(body) + ": brought " + stored.name + " from bank tab " + stored.tab + " into the shown tab");
            return;
        }
        long shortLive = total + goldMat - p.packGold - gold(DfAuction.bank(body), null);
        if (shortLive > 0) {   // [bank tabs rev 3] gold of other tabs into the shown tab first (a crash-safe swap); pack on a later tick
            if (System.currentTimeMillis() > j.until || !DfBank.ensureLiveGold(body, gold(DfAuction.bank(body), null) + shortLive, false)) {
                if (System.currentTimeMillis() > j.until) finishRefused(j, pso, p, "Your stored bank tabs are busy saving - try again in a moment. Nothing was charged.", false);
            }
            return;
        }
        jobs.remove(Integer.valueOf(j.m));
        pack(pso, body, p, j.deliver, total);
    }

    static void finishRefused(Job j, jis pso, Plan p, String why, boolean quote) {
        jobs.remove(Integer.valueOf(j.m));
        DfCraft.refused++;
        if (quote) send(pso, p);
        done(pso, p, 0, false, why, false);
    }

    /** every item is live in the shown tab: pay, build the bag, pack; any failure undoes everything (ONE game-thread step) */
    static void pack(jis pso, beo body, Plan p, boolean deliver, long total) {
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
            if (fail == null) {
                paid = pay(pack, bank, total, null);   // before anything is packed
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
            DfCraft.audit("PREPARE REFUSED " + DfCraft.who(body) + " " + p.kit.label + " x" + p.units + ": " + fail + " (moves undone"
                    + (paid != null ? ", " + total + " gold refunded" : "") + ")");
            done(pso, p, 0, false, fail + " Nothing was charged.", false);
            return;
        }
        long charged = total;
        String note = "";
        boolean delivered = false;
        if (deliver) {
            // paid already: on a refusal the delivery fee goes back where it came from (bank part first)
            String why = moveToPack(body, pack, bank, bag);
            if (why == null) delivered = true;
            else {
                long fromBank = Math.min(paid[1], DfCraft.deliveryFee);
                refund(pack, bank, DfCraft.deliveryFee - fromBank, fromBank);
                charged -= DfCraft.deliveryFee;
                note = " " + why + " The delivery fee was not charged; the bag is in your bank.";
            }
        }
        int m = body.getGUID().getObjectSpaceGUID();
        if (!delivered) lastBag.put(Integer.valueOf(m), new Object[]{bag.getGUID(), Long.valueOf(System.currentTimeMillis())});
        else lastBag.remove(Integer.valueOf(m));
        DfBank.saveSoon(body);
        DfCraft.prepared++;
        StringBuilder what = new StringBuilder();
        for (Need n : p.needs) what.append(what.length() > 0 ? ", " : "").append(n.take).append(' ').append(DfAuction.name(n.type));
        DfCraft.audit("PREPARE " + DfCraft.who(body) + " " + p.kit.label + " x" + p.units + " (asked " + p.kit.asked + "): " + what + "; tool " + p.toolSource
                + (p.toolBuy > 0 ? " " + DfAuction.name(p.toolBuy) + " " + p.toolPrice : "") + "; bag " + (p.bag != null ? "from bank" : "bought " + p.bagPrice)
                + "; fee " + DfCraft.fee + (delivered ? "; delivered " + DfCraft.deliveryFee : deliver ? "; delivery refused (refunded)" : "") + "; charged " + charged
                + " (paid backpack " + paid[0] + " / bank " + paid[1] + "; before: backpack " + p.packGold + " / bank " + p.bankGold + ")");
        String text = "Prepared a bag for " + p.units + " x " + p.kit.label + (delivered ? " - it is in your backpack." : " - it is in your bank.")
                + " Charged " + DfBank.fmt(charged) + " gold." + note;
        done(pso, p, charged, delivered, text, !delivered);
    }

    // ------------------------------------------------------------------ deliver (the follow-up question)

    /** the bag prepared last (within 15 minutes, still in the bank) into the backpack for prepare.deliveryFee; refused without
     *  charge when it would put the backpack over its weight limit. Answer: [prefix] delivered <0|1>|<charged>|<text> */
    public static void deliver(jis pso, beo body, String prefix) {
        int m = body.getGUID().getObjectSpaceGUID();
        Object[] last = lastBag.get(Integer.valueOf(m));
        gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
        aji node = last == null || bank == null ? null : bank.ccW().fp((SFGUID) last[0]);
        if (node == null || System.currentTimeMillis() - ((Long) last[1]).longValue() > DELIVER_WINDOW || !(node.xA() instanceof buk)) {
            lastBag.remove(Integer.valueOf(m));
            line(pso, prefix, "delivered 0|0|There is no prepared bag waiting in your bank to deliver. Nothing was charged.");
            return;
        }
        buk bag = (buk) node.xA();
        long fee = DfCraft.deliveryFee;
        long liveShort = fee - gold(pack, null) - gold(bank, node);
        if (liveShort > 0 && DfBank.storedGold(DfBank.acc(m)) >= liveShort) DfBank.ensureLiveGold(body, gold(bank, null) + liveShort, false);   // [bank tabs rev 3]
        if (gold(pack, null) + gold(bank, node) < fee) {
            line(pso, prefix, "delivered 0|0|Not enough gold for the delivery (" + DfBank.fmt(fee) + "). The bag stays in your bank; nothing was charged.");
            return;
        }
        long[] paid = pay(pack, bank, fee, node);   // never the gold packed in the bag
        if (paid == null) {
            line(pso, prefix, "delivered 0|0|The gold could not be taken. The bag stays in your bank; nothing was charged.");
            return;
        }
        String why = moveToPack(body, pack, bank, bag);
        if (why != null) {
            refund(pack, bank, paid[0], paid[1]);
            DfCraft.audit("DELIVER REFUSED " + DfCraft.who(body) + ": " + why + " (refunded " + fee + ")");
            line(pso, prefix, "delivered 0|0|" + why + " The bag stays in your bank; nothing was charged.");
            return;
        }
        lastBag.remove(Integer.valueOf(m));
        DfBank.saveSoon(body);
        DfCraft.audit("DELIVER " + DfCraft.who(body) + ": prepared bag to the backpack; charged " + fee + " (backpack " + paid[0] + " / bank " + paid[1] + ")");
        line(pso, prefix, "delivered 1|" + fee + "|The bag is in your backpack. Charged " + DfBank.fmt(fee) + " gold.");
    }

    /** the bag (with its contents) from the bank into the backpack; null = done, else why not (weight: nothing moved) */
    static String moveToPack(beo body, gxu pack, gxu bank, buk bag) {
        try {
            aji node = bank.ccW().fp(bag.getGUID());
            if (node == null) return "The bag is no longer in your bank.";
            if (!DfBank.free(bank, node)) return "The bag is in use.";
            buk inPack = DfBank.place(DfBank.record(bag, node), pack, null);
            aji packNode = pack.ccW().fp(inPack.getGUID());
            if (pack.cda()) {
                DfBank.removeTree(pack, packNode);
                return "Delivery refused: the bag would put you over your weight limit.";
            }
            DfBank.removeTree(bank, node);
            return null;
        } catch (Throwable e) {
            DfCraft.log("deliver " + DfCraft.who(body) + ": " + e);
            return "Delivery failed.";
        }
    }

    // ------------------------------------------------------------------ gold

    /** free gold stacks of an inventory, outside the excluded subtree */
    static List<buk> goldStacks(gxu inv, aji exclude) {
        List<buk> r = new ArrayList<buk>();
        int g = DfAuction.gold();
        for (Object o : inv.ccW().aoX().values()) {
            aji n = (aji) o;
            if (!(n.xA() instanceof buk) || ((buk) n.xA()).br() != g) continue;
            boolean inside = false;
            for (aji a = n; a != null && exclude != null; a = a.xy()) if (a == exclude) inside = true;
            if (!inside && inv.ccX().ix(((buk) n.xA()).getGUID())) r.add((buk) n.xA());
        }
        return r;
    }

    static long gold(gxu inv, aji exclude) {
        long s = 0;
        for (buk b : goldStacks(inv, exclude)) s += b.eo();
        return s;
    }

    /** takes gold from those stacks (the game's remove / decreaseItemQuantity); returns how much */
    static long take(gxu inv, long amount, aji exclude) {
        long left = amount;
        for (buk b : goldStacks(inv, exclude)) {
            if (left <= 0) break;
            int t = (int) Math.min(left, b.eo());
            boolean ok = t >= b.eo() ? inv.it(b.getGUID()) : inv.A(b.getGUID(), t);
            if (ok) left -= t;
        }
        return amount - left;
    }

    /** gold from the backpack first, then the bank (outside exclude); all or nothing; {from backpack, from bank} or null */
    static long[] pay(gxu pack, gxu bank, long amount, aji excludeInBank) {
        if (amount <= 0) return new long[]{0, 0};
        long inPack = gold(pack, null), inBank = gold(bank, excludeInBank);
        if (inPack + inBank < amount) return null;
        long a = take(pack, Math.min(inPack, amount), null);
        long b = take(bank, amount - a, excludeInBank);
        if (a + b < amount) {
            refund(pack, bank, a, b);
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

    // ------------------------------------------------------------------ helpers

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

    static void line(jis pso, String prefix, String m) {
        DfCraft.machine(pso, prefix, m);
    }

    /** [p] done <key>|<units>|<charged>|<delivered 0|1>|<text>|<bag waiting in the bank for delivery 0|1> */
    static void done(jis pso, Plan p, long charged, boolean delivered, String text, boolean waiting) {
        line(pso, p.kit.prefix, "done " + p.kit.key + "|" + (charged > 0 ? p.units : 0) + "|" + charged + "|" + (delivered ? 1 : 0) + "|" + text.replace('|', ' ')
                + "|" + (waiting ? 1 : 0));
    }
}
