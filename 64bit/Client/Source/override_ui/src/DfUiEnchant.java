// override_ui (enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md): the model of the new enchanting window (btk).
// Every rule stays the game's: the window only puts the item and the chosen ingredients into the game's enchanting slots with the
// game's own inventory moves (amh.a: the same 7960 ctc / 7969 ivt a drag or a split sends, slot = EnchantmentSlotTypes ordinal) and
// starts the game's own enchanting skill (bne.a(skill): 4617 cgs SkillType s_Enchantment). The server's SFEnchantingSkill checks the
// station, the recipe, the ingredient quality, the gold, the prefix / postfix rules and rolls the strength exactly as before.
// What the window shows is the game's data: the recipes (sent by the server, "[ench] rec": the client does not load the recipe
// files), the enchantment infos, the slot types per item (hwh.Bg), the quality limit per skill level (hwh.hF), the item's
// enchantments (clk.lG 1600 / 1584 / 1616). Server helper "!ench" (DfEnchant): recipes, bank counts, Prepare bag (DfCraftPrepare).
// Several items: the list is enchanted one after the other (a queue, one game request at a time).
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentConstants$EnchantmentSlotTypes;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentConstants$EnchantmentType;
import spenefett.util.SFGUID;

final class DfUiEnchant {
    private DfUiEnchant() {
    }

    static final int PREFIX = 1600, POSTFIX = 1584, TRANSMUTATION = 1616, PER_INGREDIENT = 5, GOLD_BASE = 50, GOLD_PER = 50;

    // ---- server data ----------------------------------------------------------------------------------------------------
    static boolean prepareOn, atStation, bankLoaded, recipesLoaded;
    static long fee = 1000, deliveryFee = 2000;
    static float skill = 0f, wisdom = 0f;
    static int maxQ = 0;
    static final Map bank = new HashMap(), bankBuilding = new HashMap();   // Integer res -> Integer qty
    static final List recipes = new ArrayList(), recBuilding = new ArrayList();   // Rec
    static final Map groups = new HashMap(), groupsBuilding = new HashMap();      // String lower name -> int[]
    static String[] quote;            // the last "[ench] quote" fields
    static boolean quoteWanted, deliverOffer;
    static String notice = "";
    static boolean noticeError;
    static long noticeAt;
    static volatile int version = 0;

    static final class Rec {
        boolean trans;
        int type, rare, info;
        String name, group, title, prefix, postfix, cls, attr;
        int[] ing;
        float mag;
        int target;   // transmutation: the new item type
    }

    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) {
            try {
                onLine(m);
            } catch (Throwable t) {
                log("line '" + m + "': " + t);
            }
        }
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[ench] ");
        return k < 0 ? null : s.substring(k + 7).trim();
    }

    static float f(String s) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Throwable t) {
            return 0f;
        }
    }

    public static void onLine(String l) {
        if (l.startsWith("open ")) {
            String[] f = DfUiCraft.split(l.substring(5), '|');
            prepareOn = f.length > 0 && f[0].equals("1");
            if (f.length > 1) fee = DfUiCraft.l(f[1]);
            if (f.length > 2) deliveryFee = DfUiCraft.l(f[2]);
            atStation = f.length > 3 && f[3].equals("1");
            if (f.length > 4) skill = f(f[4]);
            if (f.length > 5) wisdom = f(f[5]);
            if (f.length > 6) maxQ = (int) DfUiCraft.l(f[6]);
            bankBuilding.clear();
            recBuilding.clear();
            groupsBuilding.clear();
        } else if (l.startsWith("rec ")) {
            String[] all = DfUiCraft.split(l.substring(4), '~');
            for (int i = 0; i < all.length; i++) {
                String[] f = DfUiCraft.split(all[i], '|');
                if (f.length < 13) continue;
                Rec r = new Rec();
                r.trans = f[0].equals("T");
                r.type = (int) DfUiCraft.l(f[1]);
                r.name = f[2];
                r.group = f[3].toLowerCase();
                String[] g = DfUiCraft.split(f[4], ',');
                r.ing = new int[g.length];
                for (int k = 0; k < g.length; k++) r.ing[k] = (int) DfUiCraft.l(g[k]);
                r.rare = (int) DfUiCraft.l(f[5]);
                r.title = f[6];
                r.prefix = f[7];
                r.postfix = f[8];
                r.cls = f[9];
                r.attr = f[10];
                r.mag = f(f[11]);
                if (r.trans) r.target = (int) DfUiCraft.l(f[12]);
                else r.info = (int) DfUiCraft.l(f[12]);
                recBuilding.add(r);
            }
            return;
        } else if (l.startsWith("grp ")) {
            String[] f = DfUiCraft.split(l.substring(4), '|');
            if (f.length >= 2) {
                String[] t = DfUiCraft.split(f[1], ',');
                List v = new ArrayList();
                for (int i = 0; i < t.length; i++) if (DfUiCraft.l(t[i]) > 0) v.add(new Integer((int) DfUiCraft.l(t[i])));
                int[] a = new int[v.size()];
                for (int i = 0; i < a.length; i++) a[i] = ((Integer) v.get(i)).intValue();
                groupsBuilding.put(f[0].toLowerCase(), a);
            }
            return;
        } else if (l.startsWith("recend")) {
            recipes.clear();
            recipes.addAll(recBuilding);
            groups.clear();
            groups.putAll(groupsBuilding);
            recipesLoaded = true;
        } else if (l.startsWith("bank ")) {
            String[] f = DfUiCraft.split(l.substring(5), ',');
            for (int i = 0; i < f.length; i++) {
                int c = f[i].indexOf(':');
                if (c > 0) bankBuilding.put(new Integer((int) DfUiCraft.l(f[i].substring(0, c))), new Integer((int) DfUiCraft.l(f[i].substring(c + 1))));
            }
            return;
        } else if (l.startsWith("bankend")) {
            bank.clear();
            bank.putAll(bankBuilding);
            bankLoaded = true;
        } else if (l.startsWith("quote ")) {
            quote = DfUiCraft.split(l.substring(6), '|');
        } else if (l.startsWith("done ")) {
            String[] f = DfUiCraft.split(l.substring(5), '|');
            boolean ok = f.length > 2 && DfUiCraft.l(f[2]) > 0;
            say(f.length > 4 ? f[4] : l, !ok);
            if (ok) {
                quoteWanted = false;
                quote = null;
                deliverOffer = f.length > 5 ? f[5].equals("1") : true;
                requestOpen();
            }
        } else if (l.startsWith("delivered ")) {
            String[] f = DfUiCraft.split(l.substring(10), '|');
            boolean ok = f.length > 0 && f[0].equals("1");
            say(f.length > 2 ? f[2] : l, !ok);
            deliverOffer = false;
        } else if (l.startsWith("notice ")) {
            say(l.substring(7), true);
        } else return;
        version++;
    }

    static void say(String s, boolean error) {
        notice = s;
        noticeError = error;
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- requests -------------------------------------------------------------------------------------------------------
    static final LinkedList out = new LinkedList();
    static long lastSent = 0;

    static void send(String line) {
        if (line.length() > 195) line = line.substring(0, 195);
        String kind = line.indexOf(' ', 6) > 0 ? line.substring(0, line.indexOf(' ', 6)) : line;
        if (kind.equals("!ench open") || kind.equals("!ench quote")) {
            for (int k = out.size() - 1; k >= 0; k--) if (((String) out.get(k)).startsWith(kind)) out.remove(k);
        }
        out.add(line);
    }

    static void requestOpen() {
        send("!ench open");
    }

    // ---- the game ---------------------------------------------------------------------------------------------------------

    static amh game() {
        return amh.aHw;
    }

    static bie skillBie(bcs ud) {
        try {
            return ud.bAy.aJO();
        } catch (Throwable t) {
            return null;
        }
    }

    /** the enchanting skill level the client knows (the server's "open" value until the skill is known here) */
    static float skillLevel(bcs ud) {
        try {
            bie b = skillBie(ud);
            gft g = b == null ? null : game().aHN.d(b);
            if (g != null) return g.getLevel();
        } catch (Throwable t) {
            // below
        }
        return skill;
    }

    /** the highest ingredient quality a skill level may use (the game's hwh.hF) */
    static int maxQuality(float s) {
        return s < 1f ? 0 : s < 25f ? 1 : s < 50f ? 2 : s < 75f ? 3 : s < 100f ? 4 : 5;
    }

    /** every item of the character the client knows (backpack, bags, paperdoll, enchanting slots: the store kNU) */
    static List items() {
        List r = new ArrayList();
        try {
            java.util.Collection c = game().aHN.kNU.arS();
            for (java.util.Iterator i = c.iterator(); i.hasNext();) {
                Object o = i.next();
                if (o instanceof clk) r.add(o);
            }
        } catch (Throwable t) {
            // none
        }
        return r;
    }

    /** what lies in the game's enchanting slots */
    static List slotItems() {
        List r = new ArrayList();
        try {
            java.util.Collection c = game().aHN.kNX.arS();
            for (java.util.Iterator i = c.iterator(); i.hasNext();) {
                Object o = i.next();
                if (o instanceof clk && ((clk) o).agf() != null) r.add(o);
            }
        } catch (Throwable t) {
            // none
        }
        return r;
    }

    static clk inSlot(int ordinal) {
        List s = slotItems();
        for (int i = 0; i < s.size(); i++) if (((clk) s.get(i)).agf().ordinal() == ordinal) return (clk) s.get(i);
        return null;
    }

    static clk byGuid(SFGUID g) {
        if (g == null) return null;
        List s = items();
        for (int i = 0; i < s.size(); i++) if (g.equals(((clk) s.get(i)).abu)) return (clk) s.get(i);
        s = slotItems();
        for (int i = 0; i < s.size(); i++) if (g.equals(((clk) s.get(i)).abu)) return (clk) s.get(i);
        return null;
    }

    static int type(clk c) {
        return c == null ? 0 : c.hWb.Type;
    }

    static boolean enchantable(clk c) {
        try {
            return c != null && lft.Jf(type(c));
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean isDesc(int t, int of) {
        try {
            return t == of || hsj.bvJ().isDescendant(t, of);
        } catch (Throwable e) {
            return false;
        }
    }

    static String name(clk c) {
        try {
            String s = c.aDl().h();
            if (s != null && s.length() > 0) return s;
        } catch (Throwable t) {
            // below
        }
        return DfUiCraft.resName(type(c));
    }

    static float quality(int type) {
        try {
            dsy a = lft.cf(type, 1088);
            return a instanceof efr ? ((efr) a).OX() : 0f;
        } catch (Throwable e) {
            return 0f;
        }
    }

    static boolean rareType(int type) {
        try {
            return isDesc(type, lft.laH);
        } catch (Throwable t) {
            return false;
        }
    }

    /** the slots the game offers for this item (hwh.Bg: armor / jewellery / shields postfix only, weapons, bows, staffs all three) */
    static SFEnchantmentConstants$EnchantmentType[] slotTypes(clk c) {
        try {
            return c == null ? new SFEnchantmentConstants$EnchantmentType[0] : hwh.Bg(type(c));
        } catch (Throwable t) {
            return new SFEnchantmentConstants$EnchantmentType[0];
        }
    }

    static boolean offers(clk c, int attr) {
        SFEnchantmentConstants$EnchantmentType[] t = slotTypes(c);
        for (int i = 0; i < t.length; i++) if (t[i].AttributeType == attr) return true;
        return false;
    }

    static bee existing(clk c, int attr) {
        try {
            return c == null ? null : c.lG(attr);
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean inGroup(Rec r, int t) {
        int[] g = (int[]) groups.get(r.group);
        if (g == null) return false;
        for (int i = 0; i < g.length; i++) if (isDesc(t, g[i])) return true;
        return false;
    }

    // ---- the options for an item ---------------------------------------------------------------------------------------

    static final class Option {
        Rec r;
        boolean pre, post, trans;   // where it can go now
        String why;                 // null = possible; else why not (slot taken, already on the item, not for this item type)
        boolean listed = true;      // false = not shown at all (not for this item type)
    }

    /** every recipe for this item: what can be added where, and what conflicts (the game's rules: one prefix, one postfix, one
     *  transmutation; the same enchantment never twice on one item; the recipe's resource group must hold the item) */
    static List options(clk c) {
        List r = new ArrayList();
        if (c == null) return r;
        int t = type(c);
        bee pre = existing(c, PREFIX), post = existing(c, POSTFIX), tr = existing(c, TRANSMUTATION);
        int preInfo = info(pre), postInfo = info(post);
        boolean canPre = offers(c, PREFIX), canPost = offers(c, POSTFIX), canTr = offers(c, TRANSMUTATION);
        for (int i = 0; i < recipes.size(); i++) {
            Rec x = (Rec) recipes.get(i);
            Option o = new Option();
            o.r = x;
            if (!inGroup(x, t)) {
                o.listed = false;
                o.why = "not for this item type";
            } else if (x.trans) {
                boolean fits = false;
                try {
                    fits = hsj.bvJ().isDescendant(x.target, hsj.bvJ().ph(t));
                } catch (Throwable e) {
                    fits = false;
                }
                if (!canTr || !fits) {
                    o.listed = false;
                    o.why = "this item cannot become a " + DfUiCraft.resName(x.target);
                } else if (tr != null) o.why = "the item is already transmuted";
                else o.trans = true;
            } else {
                if (!canPre && !canPost) {
                    o.listed = false;
                    o.why = "no enchantment slot on this item type";
                } else if (x.info == preInfo || x.info == postInfo) o.why = "already on this item (the game never puts one enchantment on twice)";
                else {
                    boolean hasPre = x.prefix.length() > 0, hasPost = x.postfix.length() > 0;   // the game's names: an enchantment without a prefix name is a postfix one
                    o.pre = canPre && pre == null && hasPre;
                    o.post = canPost && post == null && hasPost;
                    if (!o.pre && !o.post) {
                        if (canPre && !hasPre && post != null) o.why = "only as a postfix, and the postfix slot is taken";
                        else if (!canPre || !hasPre) o.why = "the postfix slot is taken";
                        else o.why = "both enchantment slots are taken";
                    }
                }
            }
            r.add(o);
        }
        return r;
    }

    static int info(bee b) {
        try {
            hek h = b == null ? null : b.getEnchantmentInfo();
            return h == null ? -1 : h.Type;
        } catch (Throwable t) {
            return -1;
        }
    }

    static String enchName(bee b) {
        try {
            hek h = b.getEnchantmentInfo();
            return h == null ? "?" : h.Name;
        } catch (Throwable t) {
            return "?";
        }
    }

    static float strength(bee b) {
        try {
            return b.Kf();
        } catch (Throwable t) {
            return 0f;
        }
    }

    // ---- ingredients -----------------------------------------------------------------------------------------------------

    static final class Pick {
        int group;       // the recipe's ingredient (a skin group) or the rare type
        clk stack;       // the backpack stack used (null = none usable)
        int have;        // usable in the backpack (quality allowed)
        int tooHigh;     // in the backpack but above the skill's quality limit
        int bank;        // usable types under it in the bank (all tabs, loose)
        int need;
        float q;         // quality of the chosen stack
    }

    /** per ingredient: the backpack stack with the HIGHEST quality the skill allows that holds the slot quantity (5; rare 1) */
    static Pick[] picks(Rec r, float skillLevel) {
        int mq = maxQuality(skillLevel);
        Pick[] p = new Pick[r.ing.length + 1];
        List all = items();
        for (int k = 0; k < p.length; k++) {
            Pick x = new Pick();
            boolean rare = k == r.ing.length;
            x.group = rare ? r.rare : r.ing[k];
            x.need = rare ? 1 : PER_INGREDIENT;
            for (int i = 0; i < all.size(); i++) {
                clk c = (clk) all.get(i);
                if (c.agf() != null || c.Xa()) continue;   // already in a slot / worn
                int t = type(c);
                if (rare ? t != x.group : !isDesc(t, x.group)) continue;
                float q = rare ? 5f : quality(t);
                if (!rare && q > mq) {
                    x.tooHigh += c.eo();
                    continue;
                }
                x.have += c.eo();
                if (c.eo() >= x.need && (x.stack == null || q > x.q || (q == x.q && c.eo() > x.stack.eo()))) {
                    x.stack = c;
                    x.q = q;
                }
            }
            for (java.util.Iterator i = bank.entrySet().iterator(); i.hasNext();) {
                Map.Entry e = (Map.Entry) i.next();
                int t = ((Integer) e.getKey()).intValue();
                if ((rare ? t == x.group : isDesc(t, x.group)) && (rare || quality(t) <= mq)) x.bank += ((Integer) e.getValue()).intValue();
            }
            p[k] = x;
        }
        return p;
    }

    static boolean ready(Pick[] p) {
        for (int i = 0; i < p.length; i++) if (p[i].stack == null) return false;
        return true;
    }

    /** the strength the game would roll (kxz.F): (1.2 Q + 10 r (Wisdom - 20) / 80) x Magnitude / 85, Q = 5 x (q1 + q2 + q3), r in [0,1) */
    static float[] strengthRange(Rec r, Pick[] p) {
        float sum = 0f;
        for (int i = 0; i < r.ing.length && i < p.length; i++) sum += p[i].q;
        float Q = sum * 5f, w = 10f * (wisdom - 20f) / 80f;
        float a = 1.2f * Q * r.mag / 85f, b = (1.2f * Q + w) * r.mag / 85f;
        return new float[]{Math.min(a, b), Math.max(a, b)};
    }

    static int gold() {
        int n = 0;
        try {
            java.util.Collection c = game().aHN.kNV.arS();
            for (java.util.Iterator i = c.iterator(); i.hasNext();) {
                Object o = i.next();
                if (o instanceof clk && type((clk) o) == lft.las) n += ((clk) o).eo();
            }
        } catch (Throwable t) {
            // 0
        }
        return n;
    }

    // ---- the item list (several items) --------------------------------------------------------------------------------------

    static final List list = new ArrayList();   // SFGUID of the items to enchant, in order
    static SFGUID selected;

    static void add(clk c) {
        if (c == null || !enchantable(c)) return;
        for (int i = 0; i < list.size(); i++) if (list.get(i).equals(c.abu)) {
            selected = c.abu;
            version++;
            return;
        }
        list.add(c.abu);
        selected = c.abu;
        version++;
    }

    /** the item into the game's item slot (the game's own move, as a drag onto the slot); another item there goes back first */
    static void place(clk c) {
        try {
            if (c == null || busy() || (c.agf() != null && c.agf().ordinal() == 0)) return;
            amh a = game();
            eio drop = DfUiEnchantWindow.dropPanel(), pack = DfUiEnchantWindow.packRef(DfUiEnchantWindow.ud());
            if (a == null || drop == null || pack == null) return;
            clk old = inSlot(0);
            if (old != null) a.a(old, pack, null, -1);
            a.a(c, drop, null, 0);
        } catch (Throwable t) {
            log("place: " + t);
        }
    }

    static void remove(SFGUID g) {
        list.remove(g);
        if (g != null && g.equals(selected)) selected = list.isEmpty() ? null : (SFGUID) list.get(0);
        version++;
    }

    /** the items of the list the client still knows (an item that was sold, dropped or transmuted away leaves the list) */
    static void prune() {
        for (int i = list.size() - 1; i >= 0; i--) if (byGuid((SFGUID) list.get(i)) == null) list.remove(i);
        clk inItem = inSlot(0);
        if (inItem != null && !list.contains(inItem.abu)) {
            list.add(0, inItem.abu);
            if (selected == null) selected = inItem.abu;
        }
        if (selected != null && !list.contains(selected)) selected = list.isEmpty() ? null : (SFGUID) list.get(0);
    }

    /** a double-click on a backpack item while the enchanting window is open: onto the list (and into the item slot when idle) */
    static boolean takeDoubleClick(hgi w) {
        try {
            if (!DfUiEnchantWindow.isOpen() || w == null || !(w.fgo instanceof clk)) return false;
            alc parent = w.aFV();
            amh a = game();
            if (!(parent instanceof eio) || a == null || ((eio) parent).fhC == a.aHN.kNX) return false;
            clk c = (clk) w.fgo;
            if (!enchantable(c)) {
                say(name(c) + " cannot be enchanted.", true);
                return true;
            }
            add(c);
            place(c);
            return true;
        } catch (Throwable t) {
            log("double-click: " + t);
            return false;
        }
    }

    // ---- the enchant job (the game's moves and request, one step per frame) ------------------------------------------------------

    static final class Job {
        SFGUID item;
        Rec r;
        int where;          // PREFIX / POSTFIX / TRANSMUTATION
        int phase;
        long at, until;
        String before;      // the item's enchantments before (to tell the result)
        int rareSlot;
    }

    static final List jobs = new ArrayList();   // Job
    static Job running;

    static void enqueue(SFGUID item, Rec r, int where) {
        Job j = new Job();
        j.item = item;
        j.r = r;
        j.where = where;
        jobs.add(j);
        version++;
    }

    static void cancelAll() {
        jobs.clear();
        if (running != null && running.phase < 3) running = null;
        version++;
    }

    static boolean busy() {
        return running != null || !jobs.isEmpty();
    }

    /** the rare-ingredient slot ordinal of a slot group (EnchantmentSlotTypes: transmutation 1-4, prefix 5-8, postfix 9-12) */
    static int rareSlot(int where) {
        return where == TRANSMUTATION ? 1 : where == PREFIX ? 5 : 9;
    }

    static String summary(clk c) {
        if (c == null) return "";
        StringBuilder b = new StringBuilder();
        bee p = existing(c, PREFIX), q = existing(c, POSTFIX), t = existing(c, TRANSMUTATION);
        if (p != null) b.append("prefix ").append(enchName(p)).append(' ').append(DfUiCraft.fmt(strength(p)));
        if (q != null) b.append(b.length() > 0 ? ", " : "").append("postfix ").append(enchName(q)).append(' ').append(DfUiCraft.fmt(strength(q)));
        if (t != null) b.append(b.length() > 0 ? ", " : "").append("transmuted");
        return b.toString();
    }

    static void runJobs(bcs ud, long now) {
        if (running == null) {
            if (jobs.isEmpty()) return;
            running = (Job) jobs.remove(0);
            running.phase = 0;
            running.at = now;
            running.until = now + 8000;
            clk c = byGuid(running.item);
            running.before = summary(c);
            version++;
        }
        Job j = running;
        if (now < j.at) return;
        amh a = game();
        eio drop = DfUiEnchantWindow.dropPanel(), pack = DfUiEnchantWindow.packRef(ud);
        if (a == null || drop == null || pack == null) {
            fail("The enchanting window is not open.");
            return;
        }
        clk item = byGuid(j.item);
        switch (j.phase) {
            case 0: {   // the item into the item slot; anything else in the slots back to the backpack
                if (item == null) {
                    fail("The item is gone.");
                    return;
                }
                boolean moved = false;
                List s = slotItems();
                for (int i = 0; i < s.size(); i++) {
                    clk c = (clk) s.get(i);
                    if (c.abu.equals(j.item) && c.agf().ordinal() == 0) continue;
                    a.a(c, pack, null, -1);
                    moved = true;
                }
                if (item.agf() == null || item.agf().ordinal() != 0) {
                    a.a(item, drop, null, 0);
                    moved = true;
                }
                j.phase = 1;
                j.at = now + (moved ? 400 : 0);
                j.until = now + 8000;
                return;
            }
            case 1: {   // wait: the item alone in the item slot
                List s = slotItems();
                boolean ok = item != null && item.agf() != null && item.agf().ordinal() == 0 && s.size() == 1;
                if (!ok) {
                    if (now > j.until) fail("The item did not go into the enchanting slot (is it locked or worn?).");
                    else j.at = now + 200;
                    return;
                }
                Pick[] p = picks(j.r, skillLevel(ud));
                if (!ready(p)) {
                    fail("Missing ingredients for " + j.r.title + " on " + name(item) + ".");
                    return;
                }
                if (gold() < GOLD_BASE + GOLD_PER) {
                    fail("Enchanting costs " + (GOLD_BASE + GOLD_PER) + " gold from your backpack.");
                    return;
                }
                int rs = rareSlot(j.where);
                j.rareSlot = rs;
                for (int k = 0; k < p.length; k++) {
                    int slot = k == p.length - 1 ? rs : rs + 1 + k;
                    clk st = p[k].stack;
                    if (st.eo() == p[k].need) a.a(st, drop, null, slot);
                    else a.a(st, st.eo() - p[k].need, drop, p[k].need, spenefett.util.SFPoint.ZERO, slot);   // a split needs a drop point (the receipt places the new stack; the drop panel ignores it)
                }
                j.phase = 2;
                j.at = now + 400;
                j.until = now + 8000;
                return;
            }
            case 2: {   // wait: all four ingredient slots filled, then the game's enchanting request
                boolean all = true;
                for (int k = 0; k < 4; k++) if (inSlot(j.rareSlot + k) == null) all = false;
                if (!all) {
                    if (now > j.until) fail("The ingredients did not go into the enchanting slots.");
                    else j.at = now + 200;
                    return;
                }
                bie b = skillBie(ud);
                if (b == null) {
                    fail("You do not have the Enchantment skill.");
                    return;
                }
                a.aHK.a(b);
                j.phase = 3;
                j.at = now + 1500;
                j.until = now + 17000;   // the game's sf_Enchantment Timer is 13 s; a refused start keeps the slots as they were
                version++;
                return;
            }
            case 3: {   // the game's 13 s timer: done when the ingredient slots are empty (consumed) or the item changed
                boolean left = false;
                for (int k = 0; k < 4; k++) if (inSlot(j.rareSlot + k) != null) left = true;
                clk now0 = inSlot(0);
                boolean changed = now0 == null || !now0.abu.equals(j.item) || !summary(now0).equals(j.before);
                if (!changed && left && now < j.until) {
                    j.at = now + 300;
                    return;
                }
                if (changed) {
                    if (now0 != null && !now0.abu.equals(j.item)) {   // transmuted: a new item
                        int at = list.indexOf(j.item);
                        if (at >= 0) list.set(at, now0.abu);
                        if (j.item.equals(selected)) selected = now0.abu;
                    }
                    say("Done: " + (now0 == null ? j.r.title : name(now0) + " - " + summary(now0)) + ".", false);
                } else if (!left) {
                    say("The enchantment did not take (the game's message says why); the ingredients were used up.", true);
                } else {
                    say("The enchantment did not take (the game's message says why). What is left goes back to your backpack.", true);
                }
                // leftovers back to the backpack (a failed attempt can keep some ingredients)
                List s = slotItems();
                for (int i = 0; i < s.size(); i++) {
                    clk c = (clk) s.get(i);
                    if (c.agf().ordinal() != 0) a.a(c, pack, null, -1);
                }
                running = null;
                version++;
                return;
            }
            default:
                running = null;
        }
    }

    static void fail(String why) {
        say(why, true);
        running = null;
        jobs.clear();
        version++;
    }

    // ---- frame --------------------------------------------------------------------------------------------------------------

    static void frame(bcs ud) {
        long now = System.currentTimeMillis();
        if (DfUiEnchantWindow.isOpen()) {
            try {
                runJobs(ud, now);
            } catch (Throwable t) {
                log("job: " + t);
                running = null;
            }
        } else if (busy()) {
            jobs.clear();
            running = null;
        }
        if (!out.isEmpty() && now - lastSent > 600L) {
            try {
                amh a = amh.aHw;
                if (a != null) {
                    String l = (String) out.removeFirst();
                    a.d("say '" + l + "'", null, "");
                    lastSent = now;
                }
            } catch (Throwable t) {
                log("send: " + t);
            }
        }
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfEnchant", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
