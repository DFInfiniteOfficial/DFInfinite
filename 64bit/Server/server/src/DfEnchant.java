/*
 * [enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md] The server side of the new enchanting window (GameLogic,
 * default package, game classes). Enchanting itself is unchanged: the window puts the item and the ingredients into the game's
 * enchanting slots with the game's own inventory moves (as a drag would) and starts the game's own enchanting skill
 * (s_Enchantment, SFEnchantingSkill kxz); the game checks the station, the slots, the recipe, the ingredient quality, the gold, the
 * prefix / postfix rules and rolls the strength exactly as before. This class only answers what the client cannot know:
 *   !ench open                                  prepare settings, enchanting skill level, Wisdom, the session, bank counts of every
 *                                               enchanting ingredient type (all tabs);
 *   !ench quote <E|T> <recipe type> <n>         Prepare bag: what it would pack for n enchants (DfCraftPrepare, prefix "ench");
 *   !ench prepare <E|T> <recipe type> <n> <total>   Prepare bag: build it in the bank (never delivered in the same step);
 *   !ench deliver                               the bag prepared last into the backpack (the window's follow-up question);
 *   !ench item <res>                            the enchantments of the character's items of that type (diagnostics / tests);
 *   !ench stats                                 the character's attributes that enchantments change (diagnostics / tests).
 * Ingredient choice for Prepare bag: per recipe ingredient (a skin group such as r_Skin Lifeforce) the loose bank type under it
 * with the HIGHEST quality the character's enchanting skill may use (the game's own check hwh.t) that the bank holds enough of;
 * else the usable one the bank holds most of (the quote then names the shortfall). Rare ingredient: the recipe's exact type.
 * Answers are "[ench] ..." machine lines (NOTIFICATION_GENERIC; the client's em hides them):
 *   [ench] open <prepare 0|1>|<fee>|<delivery fee>|<at station 0|1>|<skill level>|<wisdom>|<max ingredient quality>
 *   [ench] bank <res>:<qty>,...   [ench] bankend <n>     [ench] notice <text>
 *   [ench] quote ... / done ... / delivered ...   (DfCraftPrepare, see DfCraftPrepare.send / done / deliver)
 *   [ench] item <res>|<guid>|<where>|<slot:name:strength;..>|<Weapon Basic Damage>      [ench] stats <name>=<value>;...
 * Config: the crafting window's craft.properties (prepare.enabled / fee / deliveryFee): one Prepare bag service.
 */
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoCreatureAlteration;
import spenefett.gamelogic.framework.object.resource.SFRecipeEnchantment;
import spenefett.gamelogic.framework.object.resource.SFRecipeTransmutation;
import spenefett.gamelogic.framework.object.session.SFSessionConstants$SessionTypes;

public final class DfEnchant {
    private DfEnchant() {
    }

    static final String[] DETAILS = {
        "Enchanting window helper (the enchanting window of an enchanting station uses it): bank counts and Prepare bag:",
        "!ench quote <E|T> <recipe> <n> / !ench prepare <E|T> <recipe> <n> <total> / !ench deliver.",
        "Enchanting itself is the game's: the item, the ingredients and the gold must be in your backpack. !ench item <res> / !ench stats: what your enchantments do."};

    static boolean registered;
    static int opens, quotes, prepares;

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("ench", "[open | quote <E|T> <recipe> <n> | prepare <E|T> <recipe> <n> <total> | deliver | item <res> | stats]",
                "enchanting window helper (bank counts, Prepare bag, what your enchantments do)", DETAILS, DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
    }

    static void command(DfChatCommands.Ctx c) throws Exception {
        beo body = DfChatCommands.body(c.pso);
        if (body == null) {
            c.error("Enchanting: your character is not in the world.");
            return;
        }
        String sub = c.args.length == 0 ? "" : c.args[0].toLowerCase();
        if (sub.equals("open")) {
            opens++;
            open(c.pso, body);
        } else if (sub.equals("quote") && c.args.length >= 4) {
            quotes++;
            DfCraftPrepare.quote(c.pso, body, kit(body, c.args[1], DfCraft.ip(c.args[2]), DfCraft.ip(c.args[3])));
        } else if (sub.equals("prepare") && c.args.length >= 5) {
            prepares++;
            DfCraftPrepare.prepare(c.pso, body, kit(body, c.args[1], DfCraft.ip(c.args[2]), DfCraft.ip(c.args[3])), false, DfCraft.lp(c.args[4]));
        } else if (sub.equals("deliver")) {
            DfCraftPrepare.deliver(c.pso, body, "ench");
        } else if (sub.equals("item") && c.args.length >= 2) {
            item(c.pso, body, c.rest(1));
        } else if (sub.equals("stats")) {
            stats(c.pso, body);
        } else {
            c.error("Usage: !ench open | quote <E|T> <recipe> <n> | prepare <E|T> <recipe> <n> <total> | deliver | item <res> | stats");
        }
    }

    // ------------------------------------------------------------------ the game's enchanting data

    static int skillType() {
        return hsj.bvK().getType("s_Enchantment");
    }

    /** the character's enchanting skill level (0 = he does not have the skill) */
    static float skill(beo body) {
        try {
            int t = skillType();
            kor k = t > 0 ? body.aty().jm(t) : null;
            return k == null ? 0f : k.cdw();
        } catch (Throwable e) {
            return 0f;
        }
    }

    /** the highest ingredient quality a skill level may use (the game's hwh.hF: <25 = 1, <50 = 2, <75 = 3, <100 = 4, 100 = 5) */
    static int maxQuality(float s) {
        return s < 1f ? 0 : s < 25f ? 1 : s < 50f ? 2 : s < 75f ? 3 : s < 100f ? 4 : 5;
    }

    static float quality(int type) {
        try {
            dsy a = lft.cf(type, 1088);
            return a instanceof efr ? ((efr) a).OX() : 0f;
        } catch (Throwable e) {
            return 0f;
        }
    }

    static kop recipe(String kind, int type) {
        Object r = "T".equalsIgnoreCase(kind) ? hsj.bvQ().get(Integer.valueOf(type)) : hsj.bvP().get(Integer.valueOf(type));
        return r instanceof kop ? (kop) r : null;
    }

    static boolean atStation(beo body) {
        try {
            return body.Kv().c(SFSessionConstants$SessionTypes.SESSION_ENCHANTING) != null;
        } catch (Throwable e) {
            return false;
        }
    }

    static Set<Integer> ingredients;

    /** every concrete enchanting ingredient type (under r_Skin Regular and r_Skin Rare) */
    static Set<Integer> ingredientTypes() {
        if (ingredients != null) return ingredients;
        Set<Integer> r = new HashSet<Integer>();
        try {
            dux t = hsj.bvJ();
            String[] roots = {"r_Skin Regular", "r_Skin Rare"};
            for (String root : roots) {
                fcv at = t.hv(root);
                if (at == null) continue;
                Map<String, Integer> m = new TreeMap<String, Integer>();
                DfCraftPrepare.walk(t, at, m, 0);
                r.addAll(m.values());
            }
        } catch (Throwable e) {
            log("ingredient types: " + e);
        }
        ingredients = r;
        return r;
    }

    // ------------------------------------------------------------------ open

    static void open(jis pso, beo body) {
        float s = skill(body);
        float wis = 0f;
        try {
            wis = body.aup().q(240);
        } catch (Throwable e) {
            // unknown
        }
        machine(pso, "open " + (DfCraft.prepareOn ? 1 : 0) + "|" + DfCraft.fee + "|" + DfCraft.deliveryFee + "|" + (atStation(body) ? 1 : 0) + "|" + s + "|" + wis + "|"
                + maxQuality(s));
        recipes(pso);
        Map<Integer, Integer> have = DfCraft.bankCounts(body, ingredientTypes());
        StringBuilder line = new StringBuilder();
        int n = 0;
        for (Map.Entry<Integer, Integer> e : have.entrySet()) {
            if (e.getValue().intValue() <= 0) continue;
            n++;
            String one = e.getKey() + ":" + e.getValue();
            if (line.length() + one.length() > 1400) {
                machine(pso, "bank " + line);
                line.setLength(0);
            }
            line.append(line.length() > 0 ? "," : "").append(one);
        }
        if (line.length() > 0) machine(pso, "bank " + line);
        machine(pso, "bankend " + n);
    }

    /** every enchanting / transmutation recipe (the client does not load the recipe files; it knows the enchantment infos):
     *  [ench] rec <E|T>|<type>|<recipe>|<resource group>|<ing,ing,ing>|<rare>|<title>|<prefix>|<postfix>|<C|B|I|A|T>|<attribute>|<magnitude>|<extra> */
    static void recipes(jis pso) {
        int n = 0;
        StringBuilder b = new StringBuilder();
        for (int pass = 0; pass < 2; pass++) {
            Map m = pass == 0 ? hsj.bvP() : hsj.bvQ();
            for (Object o : m.values()) {
                if (!(o instanceof kop)) continue;
                kop r = (kop) o;
                String one = recLine(pass == 0 ? "E" : "T", r);
                if (one == null) continue;
                n++;
                if (b.length() + one.length() > 1300) {
                    machine(pso, "rec " + b);
                    b.setLength(0);
                }
                b.append(b.length() > 0 ? "~" : "").append(one);
            }
        }
        if (b.length() > 0) machine(pso, "rec " + b);
        java.util.Set<String> groups = new java.util.TreeSet<String>();
        for (int pass = 0; pass < 2; pass++) for (Object o : (pass == 0 ? hsj.bvP() : hsj.bvQ()).values()) if (o instanceof kop && ((kop) o).ResourceGroupName != null) groups.add(((kop) o).ResourceGroupName.toLowerCase());
        for (String g : groups) {
            spenefett.gamelogic.framework.object.resource.SFResourceGroup rg = lji.rJ(g);
            StringBuilder t = new StringBuilder();
            if (rg != null && rg.ResourceTypes != null) for (int x : rg.ResourceTypes) t.append(t.length() > 0 ? "," : "").append(x);
            machine(pso, "grp " + clean(g) + "|" + t);
        }
        machine(pso, "recend " + n);
    }

    static String clean(String s) {
        return s == null ? "" : s.replace('|', ' ').replace('~', ' ');
    }

    static String recLine(String kind, kop r) {
        if (r.Ingredients == null || r.RareIngredient == null) return null;
        StringBuilder ing = new StringBuilder();
        for (hou h : r.Ingredients) if (h != null) ing.append(ing.length() > 0 ? "," : "").append(h.ResourceType);
        String title = "", pre = "", post = "", cls = "?", attr = "", extra = "";
        float mag = 0f;
        if (r instanceof SFRecipeTransmutation) {
            int t = ((SFRecipeTransmutation) r).TargetResourceType;
            title = DfAuction.name(t);
            cls = "T";
            extra = String.valueOf(t);
        } else if (r instanceof SFRecipeEnchantment) {
            hek e = ((SFRecipeEnchantment) r).getEnchantmentInfo();
            if (e == null) return null;
            title = e.Name;
            pre = e.PrefixName;
            post = e.PostfixName;
            mag = e.getEnchantmentMagnitude();
            extra = String.valueOf(e.Type);
            if (e instanceof SFEnchantmentInfoCreatureAlteration) {
                cls = "C";
                attr = nc.bg(((SFEnchantmentInfoCreatureAlteration) e).AttributeType);
            } else if (e instanceof spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoBaneful) {
                cls = "B";
                StringBuilder t = new StringBuilder();
                int[] ts = ((spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoBaneful) e).ResourceTypes;
                if (ts != null) for (int x : ts) t.append(t.length() > 0 ? "," : "").append(DfAuction.name(x));
                attr = t.toString();
            } else if (e instanceof spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoItemAlteration) {
                cls = "I";
                attr = nc.bg(((spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoItemAlteration) e).AttributeType);
            } else if (e instanceof spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoAddEffect) {
                cls = "A";
                attr = ((spenefett.gamelogic.framework.enchantment.SFEnchantmentInfoAddEffect) e).EffectName;
            }
        } else return null;
        return kind + "|" + r.Type + "|" + clean(r.Name) + "|" + clean(r.ResourceGroupName) + "|" + ing + "|" + r.RareIngredient.ResourceType + "|" + clean(title) + "|" + clean(pre) + "|"
                + clean(post) + "|" + cls + "|" + clean(attr) + "|" + mag + "|" + extra;
    }

    // ------------------------------------------------------------------ Prepare bag kit

    /** n enchants of one recipe: per enchant 5 of each of the 3 ingredients (the game's slot quantity) and 1 rare ingredient */
    static DfCraftPrepare.Kit kit(beo body, String kind, int type, int units) {
        kop r = recipe(kind, type);
        String key = ("T".equalsIgnoreCase(kind) ? "T" : "E") + type;
        DfCraftPrepare.Kit k = new DfCraftPrepare.Kit("ench", key, r == null ? "enchantment" : label(r), units);
        k.guard = new DfCraftPrepare.Guard() {
            public String why(beo b) {
                return atStation(b) ? null : "Prepare bag works at an enchanting station: use the station first.";
            }
        };
        if (r == null || r.Ingredients == null || r.RareIngredient == null) {
            k.why = "There is no such enchanting recipe.";
            return k;
        }
        float s = skill(body);
        if (s < 1f) {
            k.why = "You do not have the Enchantment skill.";
            return k;
        }
        int each = 5, need = each * Math.max(1, k.asked);
        Map<Integer, Integer> bank = DfCraft.bankCounts(body, ingredientTypes());
        for (hou h : r.Ingredients) {
            if (h == null) continue;
            int best = 0, bestQty = -1;
            float bestQ = -1f;
            boolean enough = false;
            for (Map.Entry<Integer, Integer> e : bank.entrySet()) {
                int t = e.getKey().intValue(), q = e.getValue().intValue();
                if (q <= 0 || !DfCraft.counts(t, h.ResourceType) || !hwh.t(t, Math.max(1f, Math.min(100f, s)))) continue;
                float ql = quality(t);
                boolean en = q >= need;
                if (best == 0 || (en && !enough) || (en == enough && (en ? ql > bestQ : q > bestQty))) {
                    best = t;
                    bestQty = q;
                    bestQ = ql;
                    enough = en;
                }
            }
            k.add(best > 0 ? best : h.ResourceType, each);
        }
        k.add(r.RareIngredient.ResourceType, 1);
        return k;
    }

    static String label(kop r) {
        if (r instanceof SFRecipeEnchantment) {
            hek e = ((SFRecipeEnchantment) r).getEnchantmentInfo();
            return e != null ? e.Name + " enchantment" : r.Name;
        }
        if (r instanceof SFRecipeTransmutation) return "transmutation into " + DfAuction.name(((SFRecipeTransmutation) r).TargetResourceType);
        return r.Name;
    }

    // ------------------------------------------------------------------ diagnostics: items, stats

    static final int[] SLOTS = {1600, 1584, 1616, 1568, 1440, 1456};
    static final String[] SLOT_NAMES = {"prefix", "postfix", "transmutation", "inherent", "crafting1", "crafting2"};

    static void item(jis pso, beo body, String what) {
        int res = DfCraft.ip(what);
        if (res <= 0) res = hsj.bvJ().getType(what.startsWith("r_") ? what : "r_" + what);
        gxu pack = DfAuction.pack(body);
        int n = 0;
        if (pack != null && res > 0) {
            for (Object o : pack.ccW().aoX().values()) {
                Object x = ((aji) o).xA();
                if (!(x instanceof buk) || ((buk) x).br() != res) continue;
                buk b = (buk) x;
                StringBuilder e = new StringBuilder();
                for (int i = 0; i < SLOTS.length; i++) {
                    dsy a = b.js(SLOTS[i]);
                    if (!(a instanceof bee)) continue;
                    hek info = ((bee) a).getEnchantmentInfo();
                    e.append(e.length() > 0 ? ";" : "").append(SLOT_NAMES[i]).append(':').append(info == null ? "?" : info.Name).append(':').append(((bee) a).Kf());
                }
                float wbd = 0f;
                try {
                    wbd = b.q(640);
                } catch (Throwable t) {
                    // not a weapon
                }
                String where = b.Xa() ? "paperdoll" : b.Xb() ? "enchanting slot " + b.WR() : "backpack";
                machine(pso, "item " + res + "|" + b.getGUID() + "|" + where + "|" + e + "|" + wbd);
                n++;
            }
        }
        if (n == 0) machine(pso, "item " + res + "|none|||");
    }

    static void stats(jis pso, beo body) {
        Set<Integer> types = new java.util.LinkedHashSet<Integer>();
        int[] base = {208, 160, 176, 192, 224, 240};
        for (int t : base) types.add(Integer.valueOf(t));
        for (Object o : hsj.bvR().values()) if (o instanceof SFEnchantmentInfoCreatureAlteration) types.add(Integer.valueOf(((SFEnchantmentInfoCreatureAlteration) o).AttributeType));
        StringBuilder b = new StringBuilder();
        for (Integer t : types) {
            float v;
            try {
                v = body.aup().q(t.intValue());
            } catch (Throwable e) {
                continue;
            }
            b.append(b.length() > 0 ? ";" : "").append(nc.bg(t.intValue())).append('=').append(v);
        }
        try {   // the drawn weapon's cache (the game's imm: baneful race list + prefix / postfix magnitude, Weapon Basic Damage)
            Object who = body;   // beo extends knc extends drx: the creature whose weapon cache (imm) the enchantments feed
            if (who instanceof drx) {
                imm w = ((drx) who).atA();
                StringBuilder r = new StringBuilder();
                if (w != null && w.ResourceTypes != null) for (int x : w.ResourceTypes) r.append(r.length() > 0 ? "," : "").append(DfAuction.name(x));
                if (w != null) b.append(";weapon=").append(w.ahJ > 0 ? DfAuction.name(w.ahJ) : "none").append(" baneful[").append(r).append("] prefix=").append(w.iXn).append(" postfix=").append(w.iXm)
                        .append(" basicDamage=").append(w.iXh);
            }
        } catch (Throwable e) {
            b.append(";weapon=? ").append(e);
        }
        machine(pso, "stats " + b);
    }

    // ------------------------------------------------------------------ lines, log

    static void machine(jis pso, String m) {
        DfCraft.machine(pso, "ench", m);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[ench] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfEnchant", s);
        }
    }

    static String status() {
        return "ench: opens=" + opens + " quotes=" + quotes + " prepares=" + prepares;
    }
}
