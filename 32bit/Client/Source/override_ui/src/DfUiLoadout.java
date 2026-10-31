// override_ui (arena loadouts, 2026-10-24, Source/notes/game_mode_protocol.md 9.6): the client model of the Loadouts window -
// the player's saved loadouts, the builder catalog, the search / filter over it and the loadout being built. Pure (no game
// classes): DfUiMode hands the server's lines here, DfUiLoadoutLayout draws from it, Source/tools/mode_sim tests it.
//   server: loadouts max= count= / loadout <slot> <name>|<summary> / loadoutitems <slot> p/n id:qty:w|b,... /
//           catalog p/n id:category:label[:resource[:layer]];...   (resource + layer are an optional extension, see the notes)
//   client: !mode loadouts / catalog / loadout save|equip|delete <slot> [name] / loadout name <slot> <name> /
//           loadout build <slot> p/n <id>[x<qty>][w],...   (parts under ~200 characters)
// Icons and the paperdoll slot of an item come from its resource name (Resolver: in the game the resource tree, aur.zr();
// headless the parsed resourcetree.xml); without a resource name an item gets its category's tile and goes to the backpack
// unless its category says where it goes (weapon / bow / staff = main hand, shield = off hand, set = every armour slot).
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DfUiLoadout {
    private DfUiLoadout() {
    }

    // ---- paperdoll slots of the builder (game layer names) ------------------------------------------------------------------
    public static final String[] SLOTS = {"head", "shoulders", "chest", "arms", "elbows", "hands", "belt", "leggings", "greaves", "feet",
        "cape", "robe", "neck", "ring", "ear", "main", "off"};
    public static final String[] SLOT_NAMES = {"Head", "Shoulders", "Chest", "Arms", "Elbows", "Hands", "Belt", "Leggings", "Greaves", "Feet",
        "Cape", "Robe", "Neck", "Ring", "Earring", "Main hand", "Off hand"};
    static final String[] LAYERS = {"LAYER_HELMET", "LAYER_SHOULDERS", "LAYER_TORSO", "LAYER_ARMS", "LAYER_ELBOW", "LAYER_GLOVES", "LAYER_GIRDLE",
        "LAYER_PANTSARMOR", "LAYER_GREAVES", "LAYER_SHOES", "LAYER_CAPE", "LAYER_ROBE", "LAYER_NECK", "LAYER_RINGS", "LAYER_RIGHT_EAR",
        "LAYER_WEAPON", "LAYER_SHIELD"};
    /** the armour slots a "set" covers */
    public static final int ARMOUR_SLOTS = 10;
    public static final String[] CATS = {"all", "set", "armour", "weapon", "shield", "bow", "staff", "jewel", "potion", "food", "other"};
    public static final String[] CAT_NAMES = {"All", "Sets", "Armour", "Weapons", "Shields", "Bows", "Staffs", "Jewellery", "Potions", "Food", "Other"};

    public static String slotName(String key) {
        for (int i = 0; i < SLOTS.length; i++) if (SLOTS[i].equals(key)) return SLOT_NAMES[i];
        return key;
    }

    public static String catName(String c) {
        for (int i = 0; i < CATS.length; i++) if (CATS[i].equals(c)) return CAT_NAMES[i];
        return c;
    }

    /** resource name -> game layer name (LAYER_TORSO ...), or null; set by the game glue / the simulator */
    public interface Resolver {
        String layer(String resource);
    }

    public static Resolver resolver;

    public static final class Item {
        public final int id;
        public final String cat, label, res, layer;
        /** a set's pieces (catalog ids; from the server's 5th field "9+10+11", else found by the set's material) */
        int[] pieces;

        Item(int id, String cat, String label, String res, String layer) {
            this.id = id;
            this.cat = cat;
            this.label = label;
            this.res = res;
            this.layer = layer;
        }

        /** the builder slot key this item is worn in, or null (backpack only) */
        public String slot() {
            if (this.cat.equals("potion") || this.cat.equals("food") || this.cat.equals("other") || this.cat.equals("set")) return null;
            String l = this.layer;
            if ((l == null || l.length() == 0) && this.res != null && resolver != null) {
                try {
                    l = resolver.layer(this.res);
                } catch (Throwable t) {
                    l = null;
                }
            }
            if (l != null) {
                for (int i = 0; i < LAYERS.length; i++) if (LAYERS[i].equals(l)) return SLOTS[i];
            }
            if (this.cat.equals("weapon") || this.cat.equals("bow") || this.cat.equals("staff")) return "main";
            if (this.cat.equals("shield")) return "off";
            return null;
        }
    }

    // ---- server state -----------------------------------------------------------------------------------------------------
    public static int max = 5, count;
    public static final String[] names = new String[10], summaries = new String[10];
    public static final Map items = new HashMap();             // Integer slot -> List of int[]{id, qty, worn}
    static final Map itemsPart = new HashMap();
    public static final List catalog = new ArrayList();        // Item
    public static final Map byId = new HashMap();              // Integer -> Item
    static List catalogPart;
    public static boolean catalogComplete;
    public static int changes;

    public static void reset() {
        max = 5;
        count = 0;
        for (int i = 0; i < names.length; i++) names[i] = summaries[i] = null;
        items.clear();
        itemsPart.clear();
        catalog.clear();
        byId.clear();
        catalogPart = null;
        catalogComplete = false;
        clearBuild();
        tab = TAB_SAVED;
        query = "";
        cat = "all";
        slotFilter = "";
        page = 0;
        changes++;
    }

    /** a "[mode] loadout..." / "catalog" line (verb + the rest); true = it was one of ours */
    public static boolean onLine(String verb, String t, String[] w) {
        if (verb.equals("loadouts")) {
            for (int i = 1; i < w.length; i++) {
                if (w[i].startsWith("max=")) max = Math.max(1, Math.min(9, DfUiMode.parseInt(w[i].substring(4), 5)));
                if (w[i].startsWith("count=")) count = DfUiMode.parseInt(w[i].substring(6), 0);
            }
            for (int i = 0; i < names.length; i++) names[i] = summaries[i] = null;   // the slot lines follow (empty slots are not sent)
            items.clear();
            changes++;
            return true;
        }
        if (verb.equals("loadout") && w.length >= 2) {
            int s = DfUiMode.parseInt(w[1], 0);
            if (s < 1 || s >= names.length) return true;
            String r = DfUiMode.rest(t, 2);
            int bar = r.indexOf('|');
            names[s] = bar >= 0 ? r.substring(0, bar).trim() : r.trim();
            summaries[s] = bar >= 0 ? r.substring(bar + 1).trim() : "";
            changes++;
            return true;
        }
        if (verb.equals("loadoutitems") && w.length >= 3) {
            int s = DfUiMode.parseInt(w[1], 0);
            int[] pp = parts(w[2]);
            Integer key = new Integer(s);
            List l = pp[0] <= 1 ? new ArrayList() : (List)itemsPart.get(key);
            if (l == null) return true;
            String[] e = DfUiMode.rest(t, 3).split(",");
            for (int i = 0; i < e.length; i++) {
                String[] f = e[i].trim().split(":");
                if (f.length >= 1 && f[0].length() > 0) {
                    l.add(new int[]{DfUiMode.parseInt(f[0], -1), f.length > 1 ? Math.max(1, DfUiMode.parseInt(f[1], 1)) : 1, f.length > 2 && f[2].equals("w") ? 1 : 0});
                }
            }
            if (pp[0] >= pp[1]) {
                items.put(key, l);
                itemsPart.remove(key);
            } else {
                itemsPart.put(key, l);
            }
            changes++;
            return true;
        }
        if (verb.equals("catalog") && w.length >= 2) {
            int[] pp = parts(w[1]);
            if (pp[0] <= 1) catalogPart = new ArrayList();
            if (catalogPart == null) return true;
            String[] e = DfUiMode.rest(t, 2).split(";");
            for (int i = 0; i < e.length; i++) {
                String[] f = e[i].trim().split(":");
                if (f.length >= 3) {
                    boolean set = f[1].equals("set");
                    String f4 = f.length > 4 && !f[4].equals("-") ? f[4] : null;
                    Item it = new Item(DfUiMode.parseInt(f[0], -1), f[1], f[2], f.length > 3 && f[3].length() > 0 && !f[3].equals("-") ? f[3] : null,
                            set ? null : f4);
                    if (set && f4 != null && f4.matches("[0-9+]+")) {          // a set's pieces: "9+10+11+..."
                        String[] ps = f4.split("\\+");
                        it.pieces = new int[ps.length];
                        for (int k = 0; k < ps.length; k++) it.pieces[k] = DfUiMode.parseInt(ps[k], -1);
                    }
                    catalogPart.add(it);
                }
            }
            if (pp[0] >= pp[1]) {
                catalog.clear();
                byId.clear();
                catalog.addAll(catalogPart);
                for (int i = 0; i < catalog.size(); i++) byId.put(new Integer(((Item)catalog.get(i)).id), catalog.get(i));
                catalogPart = null;
                catalogComplete = true;
            }
            changes++;
            return true;
        }
        return false;
    }

    static int[] parts(String s) {
        int sl = s.indexOf('/');
        return new int[]{DfUiMode.parseInt(sl > 0 ? s.substring(0, sl) : s, 1), DfUiMode.parseInt(sl > 0 ? s.substring(sl + 1) : "1", 1)};
    }

    public static Item item(int id) {
        return (Item)byId.get(new Integer(id));
    }

    public static List savedItems(int slot) {
        List l = (List)items.get(new Integer(slot));
        return l == null ? new ArrayList() : l;
    }

    // ---- the window's own state (client only) -------------------------------------------------------------------------------
    public static final int TAB_SAVED = 0, TAB_BUILD = 1;
    public static int tab = TAB_SAVED, page;
    public static String query = "", cat = "all", slotFilter = "";
    /** the loadout being built: slot key -> catalog id (worn), backpack id -> qty (display order) */
    public static final Map worn = new HashMap();
    public static final LinkedHashMap pack = new LinkedHashMap();
    public static int target = 1;
    public static String buildName = "";
    public static int deleteArmed;
    public static long deleteArmedAt;

    public static void clearBuild() {
        worn.clear();
        pack.clear();
        buildName = "";
        changes++;
    }

    /** categories present in the catalog (plus All), in the fixed order */
    public static List cats() {
        List l = new ArrayList();
        l.add("all");
        for (int i = 1; i < CATS.length; i++) {
            for (int k = 0; k < catalog.size(); k++) {
                if (((Item)catalog.get(k)).cat.equals(CATS[i])) {
                    l.add(CATS[i]);
                    break;
                }
            }
        }
        return l;
    }

    /** the slots items of the current category can go to (for the slot filter row); empty = no slot filter */
    public static List slotsOf(String c) {
        List l = new ArrayList();
        if (!c.equals("armour") && !c.equals("jewel")) return l;
        for (int i = 0; i < SLOTS.length; i++) {
            for (int k = 0; k < catalog.size(); k++) {
                Item it = (Item)catalog.get(k);
                if (it.cat.equals(c) && SLOTS[i].equals(it.slot())) {
                    l.add(SLOTS[i]);
                    break;
                }
            }
        }
        return l;
    }

    /** the client-side search: every word of the query in the label, category or slot name; category and slot filters */
    public static List filter(String q, String c, String slot) {
        String[] words = q == null ? new String[0] : q.toLowerCase().trim().split("\\s+");
        List out = new ArrayList();
        for (int k = 0; k < catalog.size(); k++) {
            Item it = (Item)catalog.get(k);
            if (!c.equals("all") && !it.cat.equals(c)) continue;
            String sl = it.slot();
            if (slot.length() > 0 && !slot.equals(sl)) continue;
            String hay = (it.label + " " + catName(it.cat) + " " + (sl != null ? slotName(sl) : "")).toLowerCase();
            boolean all = true;
            for (int i = 0; i < words.length && all; i++) if (words[i].length() > 0 && hay.indexOf(words[i]) < 0) all = false;
            if (all) out.add(it);
        }
        return out;
    }

    /** is this catalog id part of the build (worn or in the pack; a set: all its pieces worn) */
    public static boolean inBuild(int id) {
        Item it = item(id);
        if (it != null && it.cat.equals("set")) {
            int[] ps = setPieces(it);
            if (ps.length == 0) return false;
            for (int i = 0; i < ps.length; i++) if (!worn.containsValue(new Integer(ps[i]))) return false;
            return true;
        }
        return worn.containsValue(new Integer(id)) || pack.containsKey(new Integer(id));
    }

    /** the pieces of a set: the server's list, else every armour item whose name starts with the set's material
     *  ("Full Plate Armour Set" -> "Full Plate ..."; one per slot) */
    public static int[] setPieces(Item set) {
        if (set.pieces != null) return set.pieces;
        String m = set.label;
        int a = m.indexOf(" Armour");
        if (a < 0) a = m.indexOf(" Armor");
        if (a < 0) a = m.lastIndexOf(" Set");
        if (a > 0) m = m.substring(0, a);
        int[] got = piecesFor(m + " ");
        if (got.length == 0 && m.indexOf(' ') > 0) got = piecesFor(m.substring(0, m.indexOf(' ')) + " ");   // "Studded Leather" -> "Studded"
        return got;
    }

    static int[] piecesFor(String prefix) {
        List ids = new ArrayList();
        List slots = new ArrayList();
        for (int k = 0; k < catalog.size(); k++) {
            Item it = (Item)catalog.get(k);
            if (!it.cat.equals("armour") || !it.label.startsWith(prefix)) continue;
            String s = it.slot();
            if (s == null || slots.contains(s)) continue;
            slots.add(s);
            ids.add(new Integer(it.id));
        }
        int[] r = new int[ids.size()];
        for (int i = 0; i < r.length; i++) r[i] = ((Integer)ids.get(i)).intValue();
        return r;
    }

    /** add an item: worn in its slot (a previous one there goes to the backpack for weapons, is replaced for armour), else +1 in the pack */
    public static void add(int id) {
        Item it = item(id);
        if (it == null) return;
        Integer key = new Integer(id);
        if (it.cat.equals("set")) {                             // a set = its pieces, each in its own slot (no set token)
            int[] ps = setPieces(it);
            if (ps.length > 0) {
                worn.remove("set");
                for (int i = 0; i < ps.length; i++) {
                    Item p = item(ps[i]);
                    String s = p != null ? p.slot() : null;
                    if (s != null) worn.put(s, new Integer(ps[i]));
                }
            }
        } else {
            String s = it.slot();
            if (s != null && !worn.containsValue(key)) {
                Integer old = (Integer)worn.get(s);
                if (old != null && (s.equals("main") || s.equals("off"))) addPack(old.intValue(), 1);   // a second weapon: carried
                worn.put(s, key);
                if (isArmourSlot(s)) worn.remove("set");
            } else {
                addPack(id, it.cat.equals("potion") || it.cat.equals("food") ? 5 : 1);
            }
        }
        changes++;
    }

    static boolean isArmourSlot(String s) {
        for (int i = 0; i < ARMOUR_SLOTS; i++) if (SLOTS[i].equals(s)) return true;
        return false;
    }

    static void addPack(int id, int n) {
        Integer key = new Integer(id);
        Integer q = (Integer)pack.get(key);
        pack.put(key, new Integer(Math.min(999, (q == null ? 0 : q.intValue()) + n)));
    }

    /** remove a worn slot ("set" too) */
    public static void unwear(String slot) {
        worn.remove(slot);
        changes++;
    }

    /** take a catalog item out of the build wherever it is (worn slot, a set's pieces, or the whole pack entry) */
    public static void remove(int id) {
        Integer key = new Integer(id);
        Item it0 = item(id);
        if (it0 != null && it0.cat.equals("set")) {
            int[] ps = setPieces(it0);
            for (int i = 0; i < ps.length; i++) worn.values().remove(new Integer(ps[i]));
            changes++;
            return;
        }
        for (java.util.Iterator i = worn.entrySet().iterator(); i.hasNext();) {
            Map.Entry e = (Map.Entry)i.next();
            if (key.equals(e.getValue())) {
                i.remove();
                changes++;
                return;
            }
        }
        if (pack.remove(key) != null) changes++;
    }

    /** one less in the pack (5 for potions / food) */
    public static void unpack(int id) {
        Integer key = new Integer(id);
        Integer q = (Integer)pack.get(key);
        if (q == null) return;
        Item it = item(id);
        int n = it != null && (it.cat.equals("potion") || it.cat.equals("food")) ? 5 : 1;
        if (q.intValue() <= n) pack.remove(key);
        else pack.put(key, new Integer(q.intValue() - n));
        changes++;
    }

    /** the build from a saved loadout (Edit) */
    public static void loadSaved(int slot) {
        clearBuild();
        List l = savedItems(slot);
        for (int i = 0; i < l.size(); i++) {
            int[] e = (int[])l.get(i);
            Item it = item(e[0]);
            if (it == null) continue;
            if (it.cat.equals("set")) {                         // an older loadout with a set token: its pieces
                add(e[0]);
                continue;
            }
            String s = it.slot();
            if (e[2] == 1 && s != null && !worn.containsKey(s)) worn.put(s, new Integer(e[0]));
            else addPack(e[0], e[1]);
        }
        target = slot;
        buildName = names[slot] != null ? names[slot] : "";
        tab = TAB_BUILD;
        changes++;
    }

    public static int buildSize() {
        int n = worn.size();
        for (java.util.Iterator i = pack.values().iterator(); i.hasNext();) n += ((Integer)i.next()).intValue() > 0 ? 1 : 0;
        return n;
    }

    /** the first free slot (1..max), or 1 */
    public static int freeSlot() {
        for (int s = 1; s <= max; s++) if (names[s] == null) return s;
        return 1;
    }

    // ---- requests (lines without "!mode ") --------------------------------------------------------------------------------------
    public static final int PART_CHARS = 160;

    /** the "loadout build" parts for the current build into slot s (each under ~200 characters with "!mode ") */
    public static List buildLines(int s) {
        List entries = new ArrayList();
        for (int i = 0; i < SLOTS.length; i++) {
            Integer id = (Integer)worn.get(SLOTS[i]);
            if (id != null) entries.add(id + "w");
        }
        Integer setId = (Integer)worn.get("set");
        if (setId != null) entries.add(0, setId + "w");
        for (java.util.Iterator it = pack.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry)it.next();
            int q = ((Integer)e.getValue()).intValue();
            entries.add(e.getKey() + (q > 1 ? "x" + q : ""));
        }
        List chunks = new ArrayList();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            String en = (String)entries.get(i);
            if (b.length() > 0 && b.length() + 1 + en.length() > PART_CHARS) {
                chunks.add(b.toString());
                b.setLength(0);
            }
            if (b.length() > 0) b.append(',');
            b.append(en);
        }
        if (b.length() > 0 || chunks.isEmpty()) chunks.add(b.toString());
        List out = new ArrayList();
        for (int i = 0; i < chunks.size(); i++) out.add("loadout build " + s + " " + (i + 1) + "/" + chunks.size() + " " + chunks.get(i));
        return out;
    }

    /** a name a chat line can carry (no quotes / bars / control characters, at most 24 characters) */
    public static String cleanName(String n) {
        if (n == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length() && b.length() < 24; i++) {
            char c = n.charAt(i);
            if (c >= 32 && c != '\'' && c != '"' && c != '|' && c != ';' && c != ':' && c != ',') b.append(c);
        }
        return b.toString().trim();
    }

    public static void requestList() {
        DfUiMode.request("loadouts");
    }

    public static void requestCatalog() {
        DfUiMode.request("catalog");
    }

    public static void save(int s, String name) {
        String n = cleanName(name);
        DfUiMode.request("loadout save " + s + " " + (n.length() > 0 ? n : "Loadout " + s));
    }

    public static void equip(int s) {
        DfUiMode.request("loadout equip " + s);
    }

    public static void delete(int s) {
        DfUiMode.request("loadout delete " + s);
    }

    public static void rename(int s, String name) {
        String n = cleanName(name);
        if (n.length() > 0) DfUiMode.request("loadout name " + s + " " + n);
    }

    /** save the build into slot s (parts, then the name), and equip it when asked */
    public static void saveBuild(int s, boolean andEquip) {
        List l = buildLines(s);
        for (int i = 0; i < l.size(); i++) DfUiMode.request((String)l.get(i));
        String n = cleanName(buildName);
        DfUiMode.request("loadout name " + s + " " + (n.length() > 0 ? n : "Loadout " + s));
        if (andEquip) DfUiMode.request("loadout equip " + s);
    }
}
