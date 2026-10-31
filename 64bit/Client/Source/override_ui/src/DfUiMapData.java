// override_ui (World Map points of interest + spawn markers, 2026-10-22, Source/notes/ui_overhaul.md 6g): what the world
// map marks, read from the client's own data folder (each server's data reaches its players through the patch, so a
// custom server's cities and spawns show as they are on that server):
//   clan city / hamlet   xml-files/zones/cities.xml -> xml-files/server/city/<file>: SFCity Type 1 = clan city, 2 = hamlet
//   racial capital       the race's greater bindstone at its capital (Source/notes/recalls.md 3; names as DfUiRecall)
//   racial city          every other greater bindstone (dynamic_objects_bindstones.xml "r_bindstone greater <race>"),
//                        named by the region the map shows there (the view asks the game: hsj.k(hip.bX(pos)))
//   dungeon entrance     dynamic_objects_portals.xml, the surface side (y >= 0) of each portal, by DisplayName
//   chaos bindstone      dynamic_objects_bindstones.xml "r_bindstone chaos" + SFName
//   spawn point          dynamic_objects_spawnpoints.xml (position + description file) -> object/spawnpoint/<file>:
//                        monsters with their chance, how many at a time, the respawn delay; surface only (y > -500)
// Parsing runs once on a background thread (DOM; ~2,200 points + their description files); load() returns at once and
// ready() turns true when done. Pure Java: the clustering / label rules are static so ui_sim tests them headless.
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public final class DfUiMapData {
    public static final int CAPITAL = 0, RACIAL = 1, CLAN = 2, HAMLET = 3, DUNGEON = 4, CHAOS = 5, SPAWNS = 6;
    /** ui_overhaul 6h: clan / party member dots (DfUiMapDots) and player housing (DfUiMapHouses) */
    public static final int MEMBERS = 7, HOUSES = 8;
    public static final int LAYERS = 9;
    public static final String[] LAYER_NAMES = {"Racial capitals", "Racial cities", "Clan cities", "Hamlets", "Dungeon entrances", "Chaos bindstones", "Monster spawns",
        "Clan & party", "Player houses"};
    public static final String[] KIND_NAMES = {"Racial capital", "Racial city", "Clan city", "Hamlet", "Dungeon entrance", "Chaos bindstone", "Spawn point",
        "Clan / party member", "House"};
    /** on by default: everything but the chaos bindstones */
    public static final int DEFAULT_LAYERS = (1 << CAPITAL) | (1 << RACIAL) | (1 << CLAN) | (1 << HAMLET) | (1 << DUNGEON) | (1 << SPAWNS)
        | (1 << MEMBERS) | (1 << HOUSES);
    /** the layers added after 6g: switched on once for layouts saved before them (DfUiLayout, key WorldMapLayersShare) */
    public static final int NEW_LAYERS_6H = (1 << MEMBERS) | (1 << HOUSES);
    public static final String[] RACES = {"human", "dwarf", "alfar", "mahirim", "mirdain", "ork"};
    public static final String[] RACE_NAMES = {"Human", "Dwarf", "Alfar", "Mahirim", "Mirdain", "Ork"};
    /** the capital's greater bindstone (Source/notes/recalls.md 3) */
    static final String[] CAPITAL_NAMES = {"Sanguine", "Ymir's Tear", "Shoal", "Red Moon", "Charybdis", "Flaming Skull"};
    static final float[][] CAPITAL_POS = {{4776.5f, -2635.5f}, {-515.6f, 7325.8f}, {-2546.9f, -6982.0f}, {-6393.5f, 4902.7f}, {-8473.9f, -1476.4f}, {5950.9f, 3636.0f}};
    /** monster families (spawn colours): the resource-tree groups under r_Grounded Monsters etc. */
    public static final String[] FAMILY_NAMES = {"Humanoids", "Undead", "Giants", "Beasts", "Constructs & elementals", "Sea & shore", "Plants", "Horrors & dragons"};
    static final String[][] FAMILY_GROUPS = {{"r_humanoids"}, {"r_undead"}, {"r_giants"}, {"r_vermins", "r_animals", "r_magical beasts"},
        {"r_constructs", "r_elementals"}, {"r_water dwellers", "r_aquatic monsters"}, {"r_plant monsters"},
        {"r_outerplanars", "r_aberrations", "r_flying monsters", "r_dragons"}};

    public static final class Poi {
        public int kind, race = -1;
        public String name = "";
        public float x, z;
        public float y = Float.NaN;                   // height where the data has one (admin teleports)
    }

    public static final class Spawn {
        public float x, z;
        public float y = Float.NaN;
        public String file = "";
        public String[] mobs = new String[0];        // resource names, lower case
        public int[] chance = new int[0];
        public int nMin = 1, nMax = 1;
        public float respawnMin, respawnMax;          // the description file's delay (minutes)
        public int family = -1;                       // set by the view from the game's resource tree
    }

    public final List pois = new ArrayList();         // Poi
    public final List spawns = new ArrayList();       // Spawn
    public String error = "";

    private static volatile DfUiMapData loaded;
    private static volatile boolean loading;

    /** the data once ready, else null (the first call starts the background parse) */
    public static DfUiMapData get() {
        if (loaded != null) return loaded;
        if (!loading) {
            loading = true;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    DfUiMapData d = new DfUiMapData();
                    try {
                        d.read(xmlDir());
                    } catch (Throwable e) {
                        d.error = String.valueOf(e);
                    }
                    loaded = d;
                }
            }, "DfUiMapData");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
        return null;
    }

    static File xmlDir() {
        String rel = "data/dev/dfdata/xml-files";
        String[] c = {rel, System.getProperty("user.dir", ".") + "/" + rel};
        for (int i = 0; i < c.length; i++) {
            File f = new File(c[i]);
            if (f.isDirectory()) return f;
        }
        File h = homeDir(rel);
        if (h != null) return h;
        if (System.getenv("SFBASE") != null) {
            File f = new File(System.getenv("SFBASE") + "/" + rel);
            if (f.isDirectory()) return f;
        }
        return new File(rel);
    }

    /** rel inside the game root this class was loaded from: walks up from the class folder (Source/override_ui ->
     *  Source -> the client root), so the 64-bit client reads its own data/ before any SFBASE (no machine path). */
    static File homeDir(String rel) {
        try {
            File d = new File(DfUiMapData.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (int i = 0; d != null && i < 6; i++, d = d.getParentFile()) {
                File f = new File(d, rel);
                if (f.isDirectory()) return f;
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /** everything from one xml-files folder (ui_sim calls this directly) */
    public void read(File xml) throws Exception {
        DocumentBuilder db = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        // clan cities and hamlets
        File cities = new File(xml, "zones/cities.xml");
        if (cities.isFile()) {
            NodeList l = db.parse(cities).getElementsByTagName("City");
            for (int i = 0; i < l.getLength(); i++) {
                File f = new File(xml, "server/city/" + ((Element)l.item(i)).getAttribute("Filename"));
                if (!f.isFile()) continue;
                try {
                    Element r = db.parse(f).getDocumentElement();
                    String n = r.getAttribute("Name");
                    String low = n.toLowerCase();
                    if (low.indexOf("default") >= 0 || low.equals("city test")) continue;   // race templates, the test city
                    Element v = vec(r, "SFPosition");
                    if (v == null) continue;
                    Poi p = new Poi();
                    p.kind = "1".equals(r.getAttribute("Type")) ? CLAN : HAMLET;
                    p.name = n;
                    p.x = f(v, "X");
                    p.y = f(v, "Y");
                    p.z = f(v, "Z");
                    this.pois.add(p);
                } catch (Exception e) {
                    // one broken plan file: skip it
                }
            }
        }
        // bindstones: greater = racial cities and capitals, chaos
        File bs = new File(xml, "zones/dynamic_objects_bindstones.xml");
        if (bs.isFile()) {
            NodeList l = db.parse(bs).getElementsByTagName("SFLevelObjectBindstone");
            for (int i = 0; i < l.getLength(); i++) {
                Element o = (Element)l.item(i);
                Element v = vec(o, "Position");
                String res = str(o, "SFResourceName").toLowerCase().trim();
                if (v == null) continue;
                Poi p = new Poi();
                p.x = f(v, "X");
                p.y = f(v, "Y");
                p.z = f(v, "Z");
                if (res.startsWith("r_bindstone greater ")) {
                    p.race = race(res.substring("r_bindstone greater ".length()).trim());
                    p.kind = RACIAL;
                    if (p.race >= 0 && Math.abs(CAPITAL_POS[p.race][0] - p.x) < 5f && Math.abs(CAPITAL_POS[p.race][1] - p.z) < 5f) {
                        p.kind = CAPITAL;
                        p.name = CAPITAL_NAMES[p.race];
                    }
                } else if (res.equals("r_bindstone chaos")) {
                    p.kind = CHAOS;
                    p.name = str(o, "SFName");
                    if (p.name.length() == 0) p.name = "Chaos bindstone";
                } else {
                    continue;
                }
                this.pois.add(p);
            }
        }
        // dungeon entrances: the surface side of each portal, one per name and 50 m
        File pf = new File(xml, "zones/dynamic_objects_portals.xml");
        if (pf.isFile()) {
            NodeList l = db.parse(pf).getElementsByTagName("SFLevelObjectPortal");
            Map seen = new HashMap();
            for (int i = 0; i < l.getLength(); i++) {
                Element o = (Element)l.item(i);
                Element v = vec(o, "Position");
                if (v == null) continue;
                float x = f(v, "X"), y = f(v, "Y"), z = f(v, "Z");
                if (y < 0f || (Math.abs(x) < 300f && Math.abs(z) < 300f)) continue;   // underground side; the test portals
                String n = str(o, "DisplayName");
                if (n.length() == 0) n = "Dungeon";
                String key = n + "|" + Math.round(x / 50f) + "|" + Math.round(z / 50f);
                if (seen.containsKey(key)) continue;
                seen.put(key, key);
                Poi p = new Poi();
                p.kind = DUNGEON;
                p.name = n;
                p.x = x;
                p.y = y;
                p.z = z;
                this.pois.add(p);
            }
        }
        // spawn points + their description files
        File sf = new File(xml, "zones/dynamic_objects_spawnpoints.xml");
        if (sf.isFile()) {
            NodeList l = db.parse(sf).getElementsByTagName("SFLevelObjectSpawnPoint");
            Map desc = new HashMap();
            for (int i = 0; i < l.getLength(); i++) {
                Element o = (Element)l.item(i);
                Element v = vec(o, "Position");
                if (v == null) continue;
                float y = f(v, "Y");
                if (y < -500f) continue;                                                  // dungeon floors
                String fn = str(o, "DescriptionFilename");
                Spawn d = (Spawn)desc.get(fn);
                if (d == null && !desc.containsKey(fn)) {
                    d = describe(db, new File(xml, "object/spawnpoint/" + fn));
                    desc.put(fn, d);
                }
                if (d == null) continue;
                Spawn s = new Spawn();
                s.x = f(v, "X");
                s.y = y;
                s.z = f(v, "Z");
                s.file = fn;
                s.mobs = d.mobs;
                s.chance = d.chance;
                s.nMin = d.nMin;
                s.nMax = d.nMax;
                s.respawnMin = d.respawnMin;
                s.respawnMax = d.respawnMax;
                this.spawns.add(s);
            }
        }
    }

    static Spawn describe(DocumentBuilder db, File f) {
        if (!f.isFile()) return null;
        try {
            Element r = db.parse(f).getDocumentElement();
            NodeList rs = r.getElementsByTagName("ResourceSpawn");
            Spawn s = new Spawn();
            s.mobs = new String[rs.getLength()];
            s.chance = new int[rs.getLength()];
            for (int i = 0; i < rs.getLength(); i++) {
                Element e = (Element)rs.item(i);
                s.mobs[i] = str(e, "SFResourceName").toLowerCase().trim();
                String c = val(e, "SpawnPointResourceSpawnProbability");
                s.chance[i] = c.length() == 0 ? 100 : (int)parse(c, 100f);
            }
            s.nMin = (int)parse(val(r, "SpawnPointMOBSNumberMin"), 1f);
            s.nMax = (int)parse(val(r, "SpawnPointMOBSNumberMax"), s.nMin);
            s.respawnMin = parse(val(r, "SpawnPointRespawnIndividualDelayMin"), 0f);
            s.respawnMax = parse(val(r, "SpawnPointRespawnIndividualDelayMax"), s.respawnMin);
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    static int race(String r) {
        for (int i = 0; i < RACES.length; i++) if (RACES[i].equals(r)) return i;
        return -1;
    }

    /** the family of a monster from its resource-tree path (lower-case names, root first) */
    public static int family(List path) {
        for (int f = 0; f < FAMILY_GROUPS.length; f++) {
            for (int g = 0; g < FAMILY_GROUPS[f].length; g++) if (path.contains(FAMILY_GROUPS[f][g])) return f;
        }
        return 0;
    }

    // ---- clustering + labels (screen space; static for ui_sim) -----------------------------------------------------------

    /** a grid cell becomes a count badge from this many points (fewer: each its own dot) */
    public static final int MIN_CLUSTER = 4;

    /** the cluster grid in screen pixels for a zoom (pixels per metre): coarse at the widest zooms */
    public static int grid(float pxPerM) {
        return pxPerM < 0.05f ? 72 : 40;
    }

    /** from this zoom on every spawn point is drawn on its own */
    public static boolean singles(float pxPerM) {
        return pxPerM >= 0.2f;
    }

    /** labels shown at a zoom: capitals always, racial / clan cities from 0.05 px / m, everything (not chaos) from 0.2 */
    public static boolean labelled(int kind, float pxPerM) {
        if (kind == CAPITAL) return true;
        if (kind == CHAOS) return false;
        if (kind == RACIAL || kind == CLAN) return pxPerM >= 0.05f;
        return pxPerM >= 0.2f;
    }

    /**
     * Spawn points (screen x, y) -> groups: one group per grid cell holding MIN_CLUSTER or more points (drawn as a count badge at
     * their mean), single points alone; with singles(zoom) every point is its own group. Returns int[] lists of indices.
     */
    public static List cluster(float[] sx, float[] sy, int n, int grid, boolean singles) {
        List out = new ArrayList();
        if (singles) {
            for (int i = 0; i < n; i++) out.add(new int[]{i});
            return out;
        }
        Map cells = new HashMap();
        List order = new ArrayList();
        for (int i = 0; i < n; i++) {
            long key = ((long)Math.floor(sx[i] / grid) << 32) ^ ((long)Math.floor(sy[i] / grid) & 0xffffffffL);
            Long k = new Long(key);
            List l = (List)cells.get(k);
            if (l == null) {
                l = new ArrayList();
                cells.put(k, l);
                order.add(k);
            }
            l.add(new Integer(i));
        }
        for (int c = 0; c < order.size(); c++) {
            List l = (List)cells.get(order.get(c));
            if (l.size() < MIN_CLUSTER) {                                   // two or three: their own dots read better
                for (int i = 0; i < l.size(); i++) out.add(new int[]{((Integer)l.get(i)).intValue()});
                continue;
            }
            int[] g = new int[l.size()];
            for (int i = 0; i < g.length; i++) g[i] = ((Integer)l.get(i)).intValue();
            out.add(g);
        }
        return out;
    }

    /** greedy label placement: a box is kept when it overlaps none kept before (callers go from the most important) */
    public static boolean free(List kept, int x, int y, int w, int h) {
        for (int i = 0; i < kept.size(); i++) {
            int[] b = (int[])kept.get(i);
            if (x < b[0] + b[2] && b[0] < x + w && y < b[1] + b[3] && b[1] < y + h) return false;
        }
        kept.add(new int[]{x, y, w, h});
        return true;
    }

    /** "4-8 min" / "2 min" from the description file's delay */
    public static String respawn(float a, float b) {
        int lo = Math.round(a), hi = Math.round(b);
        if (hi <= 0) return "";
        return (lo == hi ? String.valueOf(lo) : lo + "-" + hi) + " min";
    }

    // ---- xml helpers ------------------------------------------------------------------------------------------------------

    static Element child(Element e, String tag) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && ((Element)n).getTagName().equals(tag)) return (Element)n;
        }
        return null;
    }

    static Element vec(Element e, String tag) {
        Element p = child(e, tag);
        return p == null ? null : child(p, "SFVector3");
    }

    /** <tag><SFString Value=".."/></tag> */
    static String str(Element e, String tag) {
        Element p = child(e, tag);
        if (p == null) return "";
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) return ((Element)n).getAttribute("Value");
        }
        return "";
    }

    /** the Value of the first element inside the first <tag> anywhere under e */
    static String val(Element e, String tag) {
        NodeList l = e.getElementsByTagName(tag);
        if (l.getLength() == 0) return "";
        for (Node n = l.item(0).getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) return ((Element)n).getAttribute("Value");
        }
        return "";
    }

    static float f(Element v, String a) {
        return parse(v.getAttribute(a), 0f);
    }

    static float parse(String s, float def) {
        try {
            String t = s.trim();
            while (t.length() > 0 && "fFdD".indexOf(t.charAt(t.length() - 1)) >= 0) t = t.substring(0, t.length() - 1);
            return Float.parseFloat(t);
        } catch (Exception e) {
            return def;
        }
    }
}
