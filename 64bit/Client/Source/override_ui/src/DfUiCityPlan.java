// override_ui (City Builder overhaul, 2026-10-22, Source/notes/ui_overhaul.md 5h): the holding's plan and its state, as
// plain data. No game classes, so the simulator (Source/tools/ui_sim/UiSim.java) tests it headless.
//
// Two sources:
//  * the plan file of the holding (data/dev/dfdata/xml-files/server/city/<name>.xml): every build spot (ElementInfo:
//    category, resource type name, position, prerequisites "PreReqList" of resource + level). Optional: without it the
//    window shows only what the server sends.
//  * the server's live list (gri.hBS, log[]: category ordinal, element id, resource type, current level -1..max, max
//    level, position). The server sends only the spots that are open to the clan (built or buildable); a plan spot that
//    is not in the live list is locked, and its prerequisites say why.
// Live entries are matched to plan spots by position (same structure name, within MATCH_M metres).
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class DfUiCityPlan {
    /** SFCityElementCategory, in ordinal order (the jar's enum) */
    public static final String[] CATS = {"NONE", "WALLS", "EXTRAS", "GUARD_TOWERS", "CANNONS", "RESOURCES", "HOUSING",
        "CRAFTING", "TRADE", "WONDERS", "TOWERS", "HARBOUR", "GUILDS", "KEEPS", "RELIGION", "PALISADES", "TRANSPORTATION"};
    public static final String[] CAT_NAMES = {"Clan stone", "Walls", "Extras", "Guard towers", "Cannons", "Resources",
        "Housing", "Crafting", "Trade", "Wonders", "Towers", "Harbour", "Guilds", "Keep", "Religion", "Palisades", "Transport"};
    /** order of the category list: defence first, then the town, wonders and extras last */
    public static final int[] CAT_ORDER = {13, 1, 15, 10, 3, 4, 6, 7, 8, 12, 14, 5, 11, 16, 9, 2};
    public static final int ST_LOCKED = 0, ST_READY = 1, ST_ORDERED = 2, ST_BUILDING = 3, ST_BUILT = 4;
    public static final String[] ST_NAMES = {"Locked", "Can build", "Ordered", "Building", "Built"};
    public static final float MATCH_M = 1.5f;
    static final String[] RACES = {"alfar", "human", "humans", "dwarf", "dwarven", "dwarves", "mirdain", "orc", "orcs",
        "orcish", "mahirim"};

    public static final class Spot {
        public int plan = -1;          // index in the plan file, -1 = only known from the server
        public int cat;                // category ordinal
        public String res = "";        // resource type name, lower case ("r_clan bank")
        public float x, y, z;          // world position
        public String[] preRes = new String[0];
        public int[] preLvl = new int[0];
        public int element = -1;       // server element id (-1 = not offered by the server = locked)
        public int type = -1;          // resource type id (from the server's list)
        public int level = -1;         // current level, -1 = not built
        public int max = 0;            // highest level
        public int state = ST_LOCKED;
        public boolean maxed;          // built and at its highest level (not in the server's buildable list)
        public boolean enabled = true; // false while rising (15 s) or disabled / damaged (18705 kbx.Enabled)
        public float health = -1f, healthMax = -1f;
        public String name = "";
        public int variant;
        public final List missing = new ArrayList();   // String[] {display name, level text} of unmet prerequisites

        public String title() {
            return this.variant > 0 ? this.name + " (" + this.variant + ")" : this.name;
        }
    }

    public String city = "";
    public float cx, cz, radius;
    public final List spots = new ArrayList();
    public boolean fromFile;

    // ---- names ---------------------------------------------------------------------------------------------------------

    /** "r_clan wall tower alfar_02" -> {"Wall tower", "2"}; "r_clan tower cannon alfar acid base" -> {"Acid cannon", "0"} */
    public static String[] display(String raw) {
        String s = raw == null ? "" : raw.toLowerCase().trim();
        if (s.startsWith("r_")) s = s.substring(2);
        int variant = 0;
        int n = s.length();
        if (n > 3 && s.charAt(n - 3) == '_' && Character.isDigit(s.charAt(n - 2)) && Character.isDigit(s.charAt(n - 1))) {
            variant = Integer.parseInt(s.substring(n - 2));
            s = s.substring(0, n - 3);
        }
        if (s.startsWith("clanstone")) return new String[]{"Clan stone", "0"};
        boolean wonder = s.startsWith("wonder ");
        if (wonder) s = s.substring(7);
        if (s.startsWith("clan ")) s = s.substring(5);
        String[] parts = s.split(" ");
        List words = new ArrayList();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() == 0 || isRace(parts[i])) continue;
            words.add(parts[i]);
        }
        String text;
        if (words.size() > 1 && "spawn".equals(words.get(0))) {
            String w = (String)words.get(1);
            text = "metal".equals(w) ? "Metal mine" : "stone".equals(w) ? "Quarry" : "timber".equals(w) ? "Lumber camp"
                    : "farm".equals(w) ? "Farm" : cap(w) + " node";
        } else if (words.size() >= 2 && "tower".equals(words.get(0)) && "cannon".equals(words.get(1))) {
            StringBuilder sb = new StringBuilder();
            for (int i = 2; i < words.size(); i++) {
                if ("base".equals(words.get(i))) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(words.get(i));
            }
            text = sb.length() == 0 ? "Cannon" : cap(sb.toString() + " cannon");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < words.size(); i++) {
                if (i > 0) sb.append(' ');
                sb.append(words.get(i));
            }
            text = wonder ? "Wonder: " + title(sb.toString()) : cap(sb.toString());
        }
        return new String[]{text, String.valueOf(variant)};
    }

    static boolean isRace(String w) {
        for (int i = 0; i < RACES.length; i++) if (RACES[i].equals(w)) return true;
        return false;
    }

    static String cap(String s) {
        return s.length() == 0 ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static String title(String s) {
        String[] p = s.split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < p.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(cap(p[i]));
        }
        return sb.toString();
    }

    public static String catName(int ordinal) {
        return ordinal >= 0 && ordinal < CAT_NAMES.length ? CAT_NAMES[ordinal] : "Other";
    }

    public static int catOrdinal(String xmlCategory) {
        String c = xmlCategory == null ? "" : xmlCategory.trim();
        if (c.startsWith("CATEGORY_")) c = c.substring(9);
        for (int i = 0; i < CATS.length; i++) if (CATS[i].equals(c)) return i;
        return 0;
    }

    // ---- the plan file -------------------------------------------------------------------------------------------------

    /** the plan of a holding by name: <dir>/<name lower case>.xml, else the file whose SFCity Name matches; null if none */
    public static DfUiCityPlan load(File dir, String city) {
        if (dir == null || city == null || !dir.isDirectory()) return null;
        try {
            File f = new File(dir, city.toLowerCase() + ".xml");
            if (f.isFile()) {
                DfUiCityPlan p = parse(f);
                if (p != null) return p;
            }
            File[] all = dir.listFiles();
            for (int i = 0; all != null && i < all.length; i++) {
                if (!all[i].getName().endsWith(".xml")) continue;
                DfUiCityPlan p = parse(all[i]);
                if (p != null && p.city.equalsIgnoreCase(city)) return p;
            }
        } catch (Throwable t) {
            // no plan: the window shows the server's list only
        }
        return null;
    }

    public static DfUiCityPlan parse(File f) {
        try {
            DocumentBuilderFactory fac = DocumentBuilderFactory.newInstance();
            Document doc = fac.newDocumentBuilder().parse(f);
            Element root = doc.getDocumentElement();
            DfUiCityPlan p = new DfUiCityPlan();
            p.fromFile = true;
            p.city = root.getAttribute("Name");
            p.radius = parseF(root.getAttribute("Radius"), 100f);
            Element pos = first(root, "SFPosition");
            Element v = pos == null ? null : first(pos, "SFVector3");
            if (v != null) {
                p.cx = parseF(v.getAttribute("X"), 0f);
                p.cz = parseF(v.getAttribute("Z"), 0f);
            }
            NodeList infos = root.getElementsByTagName("ElementInfo");
            for (int i = 0; i < infos.getLength(); i++) {
                Element e = (Element)infos.item(i);
                Spot s = new Spot();
                s.plan = i;
                s.cat = catOrdinal(e.getAttribute("Category"));
                s.res = e.getAttribute("ResourceTypeName").toLowerCase().trim();
                Element sp = first(e, "SFPosition");
                Element sv = sp == null ? null : first(sp, "SFVector3");
                if (sv != null) {
                    s.x = parseF(sv.getAttribute("X"), 0f);
                    s.y = parseF(sv.getAttribute("Y"), 0f);
                    s.z = parseF(sv.getAttribute("Z"), 0f);
                }
                NodeList pairs = e.getElementsByTagName("SFPair");
                s.preRes = new String[pairs.getLength()];
                s.preLvl = new int[pairs.getLength()];
                for (int k = 0; k < pairs.getLength(); k++) {
                    Element q = (Element)pairs.item(k);
                    s.preRes[k] = q.getAttribute("Resource").toLowerCase().trim();
                    s.preLvl[k] = (int)parseF(q.getAttribute("Level"), 0f);
                }
                String[] d = display(s.res);
                s.name = d[0];
                s.variant = Integer.parseInt(d[1]);
                p.spots.add(s);
            }
            return p;
        } catch (Throwable t) {
            return null;
        }
    }

    static Element first(Element parent, String tag) {
        NodeList l = parent.getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            if (l.item(i) instanceof Element && tag.equals(((Element)l.item(i)).getTagName())) return (Element)l.item(i);
        }
        return null;
    }

    static float parseF(String s, float def) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    // ---- live state ----------------------------------------------------------------------------------------------------

    /**
     * Merge the server's list (arrays of the same length; names = resource type names) into the plan: matched plan spots
     * get the live element / type / level / max; live entries without a plan spot are appended. Then evaluate().
     */
    public void merge(int[] cat, int[] element, int[] type, String[] names, int[] level, int[] max, float[] x, float[] z) {
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            s.element = -1;
            s.type = -1;
            s.level = -1;
            s.maxed = false;
            s.enabled = true;
            s.health = -1f;
            s.healthMax = -1f;
        }
        for (int n = this.spots.size() - 1; n >= 0; n--) {
            if (((Spot)this.spots.get(n)).plan < 0) this.spots.remove(n);
        }
        for (int i = 0; i < element.length; i++) {
            String nm = names[i] == null ? "" : names[i].toLowerCase().trim();
            Spot best = null;
            float bd = MATCH_M * MATCH_M;
            for (int k = 0; k < this.spots.size(); k++) {
                Spot s = (Spot)this.spots.get(k);
                if (s.element >= 0 || s.plan < 0) continue;
                if (nm.length() > 0 && s.res.length() > 0 && !nm.equals(s.res)) continue;
                float dx = s.x - x[i], dz = s.z - z[i];
                float d = dx * dx + dz * dz;
                if (d <= bd) {
                    bd = d;
                    best = s;
                }
            }
            if (best == null) {
                best = new Spot();
                best.cat = cat[i];
                best.res = nm;
                best.x = x[i];
                best.z = z[i];
                String[] d = display(nm);
                best.name = d[0];
                best.variant = Integer.parseInt(d[1]);
                this.spots.add(best);
            }
            best.element = element[i];
            best.type = type[i];
            best.level = level[i];
            best.max = Math.max(0, max[i]);
            if (cat[i] > 0) best.cat = cat[i];
        }
        this.evaluate();
    }

    /**
     * The city's built elements (18705 kdh: type name, level, category - no position or element id) onto the spots.
     * The 18694 list leaves out elements built AND at their highest level, so this is what marks those built.
     * Matching per entry (same structure name): 1. an offered spot at the same level (the 18694 list gave it), 2. a spot the
     * list does not offer (in plan order - built and maxed), 3. any remaining spot of that name. A spot only known from
     * this answer is at its highest level (max = level, "Built - max level").
     */
    public void applyBuilt(String[] names, int[] levels, int[] cats) {
        this.applyBuilt(names, levels, cats, null, null, null);
    }

    public void applyBuilt(String[] names, int[] levels, int[] cats, boolean[] enabled, float[] health, float[] healthMax) {
        boolean[] used = new boolean[this.spots.size()];
        for (int i = 0; i < names.length; i++) {
            String nm = names[i] == null ? "" : names[i].toLowerCase().trim();
            int best = -1;
            for (int pass = 0; pass < 3 && best < 0; pass++) {
                for (int k = 0; k < this.spots.size() && best < 0; k++) {
                    Spot s = (Spot)this.spots.get(k);
                    if (used[k] || !nm.equals(s.res)) continue;
                    if (pass == 0 && !(s.element >= 0 && s.level == levels[i])) continue;
                    if (pass == 1 && s.element >= 0) continue;
                    if (pass == 2 && s.element >= 0 && s.level < 0) continue;     // offered as unbuilt: never built
                    best = k;
                }
            }
            if (best < 0) continue;
            used[best] = true;
            Spot s = (Spot)this.spots.get(best);
            if (s.element < 0) {
                s.level = Math.max(0, levels[i]);
                s.max = s.level;
                s.maxed = true;
            } else {
                s.level = levels[i];
            }
            if (cats[i] > 0) s.cat = cats[i];
            if (enabled != null) s.enabled = enabled[i];
            if (health != null) s.health = health[i];
            if (healthMax != null) s.healthMax = healthMax[i];
        }
        this.evaluate();
    }

    /**
     * Without the built answer (kdh) yet: only a spot with no needs at all (the clan stone) is surely built when the
     * server does not offer it; everything else waits for the answer (no guessing chains).
     */
    public void inferMaxed() {
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            if (s.plan >= 0 && s.element < 0 && s.level < 0 && s.preRes.length == 0) {
                s.level = 0;
                s.max = 0;
                s.maxed = true;
            }
        }
        this.evaluate();
    }

    /** states and unmet prerequisites from the levels (the server's offer wins: an offered spot is never "locked") */
    public void evaluate() {
        Map built = new HashMap();
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            if (s.level < 0) continue;
            int lv = s.maxed ? 99 : s.level;                                // maxed: any level a need asks for
            Integer had = (Integer)built.get(s.res);
            if (had == null || had.intValue() < lv) built.put(s.res, new Integer(lv));
        }
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            s.missing.clear();
            for (int k = 0; k < s.preRes.length; k++) {
                Integer had = (Integer)built.get(s.preRes[k]);
                if (had == null || had.intValue() < s.preLvl[k]) {
                    String nm = display(s.preRes[k])[0];
                    String lv = s.preLvl[k] > 0 ? "level " + (s.preLvl[k] + 1) : "";
                    String now = had == null ? "not built" : "level " + (had.intValue() + 1);
                    s.missing.add(new String[]{nm, lv, now});
                }
            }
            if (s.level >= 0) s.state = ST_BUILT;
            else if (s.element >= 0) s.state = ST_READY;
            else s.state = ST_LOCKED;
        }
    }

    /** "Build the Wall entrance first." / "The Keep must reach level 3 (it is level 2)." - the first unmet need */
    public static String reason(Spot s) {
        if (s.missing.isEmpty()) {
            return s.state == ST_LOCKED ? "The server does not offer this spot yet." : "";
        }
        String[] m = (String[])s.missing.get(0);
        String r;
        if (m[1].length() == 0) {
            r = "Build the " + m[0] + " first.";
        } else if ("not built".equals(m[2])) {
            r = "Build the " + m[0] + " and raise it to " + m[1] + " first.";
        } else {
            r = "The " + m[0] + " must reach " + m[1] + " (it is " + m[2] + ").";
        }
        if (s.missing.size() > 1) r = r + " " + (s.missing.size() - 1) + " more need" + (s.missing.size() > 2 ? "s" : "") + " below.";
        return r;
    }

    /** spots of a category (-1 = all), in plan order */
    public List of(int cat) {
        List l = new ArrayList();
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            if (cat < 0 || s.cat == cat) l.add(s);
        }
        return l;
    }

    /** {count, built, ready} of a category (-1 = all) */
    public int[] counts(int cat) {
        int[] r = new int[3];
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            if (cat >= 0 && s.cat != cat) continue;
            r[0]++;
            if (s.state == ST_BUILT) r[1]++;
            if (s.state == ST_READY) r[2]++;
        }
        return r;
    }

    /** groups of one category (-1 = all) by display name: each a List of spots; categories in CAT_ORDER, then name */
    public List groups(int cat) {
        List keys = new ArrayList();
        Map g = new HashMap();
        for (int o = -1; o < CAT_ORDER.length; o++) {
            for (int i = 0; i < this.spots.size(); i++) {
                Spot s = (Spot)this.spots.get(i);
                boolean inOrder = false;
                for (int k = 0; k < CAT_ORDER.length; k++) if (CAT_ORDER[k] == s.cat) inOrder = true;
                if (o < 0 ? inOrder : s.cat != CAT_ORDER[o]) continue;
                if (cat >= 0 && s.cat != cat) continue;
                if (s.cat == 0) continue;                                 // the clan stone itself
                String key = s.cat + "|" + s.name;
                List l = (List)g.get(key);
                if (l == null) {
                    l = new ArrayList();
                    g.put(key, l);
                    keys.add(key);
                }
                l.add(s);
            }
        }
        List out = new ArrayList();
        for (int i = 0; i < keys.size(); i++) out.add(g.get(keys.get(i)));
        return out;
    }

    /** half-size in metres of the square the holding's picture covers (Source/tools/citybuilder_maps.py map_half) */
    public static int mapHalf(float extent) {
        return (int)Math.ceil(Math.max(20.0, extent) * 1.15 / 16.0) * 16;
    }

    /** the race templates ("ORK DEFAULT CITY") and "City Test" are plan files, not holdings in the world */
    public static boolean isTemplate(String city) {
        String n = city == null ? "" : city.trim().toLowerCase();
        return n.indexOf("default") >= 0 || n.equals("city test");
    }

    /** file name of the holding's picture: lower case, spaces -> "_" ("Mar Shral" -> "mar_shral") */
    public static String slug(String city) {
        return city == null ? "" : city.trim().toLowerCase().replaceAll("\\s+", "_");
    }

    /** the largest distance of a spot from the centre on x or z (map scale); at least 20 m */
    public float extent() {
        float m = 20f;
        for (int i = 0; i < this.spots.size(); i++) {
            Spot s = (Spot)this.spots.get(i);
            m = Math.max(m, Math.max(Math.abs(s.x - this.cx), Math.abs(s.z - this.cz)));
        }
        return m;
    }
}
