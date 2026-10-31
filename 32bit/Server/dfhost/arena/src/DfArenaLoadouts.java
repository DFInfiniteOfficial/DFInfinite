/*
 * [arena loadouts 2026-10-24, Source/notes/game_mode_protocol.md 9.6] Named gear sets per character (up to loadout.max = 5),
 * kept in <config dir>/arena_loadouts.properties. GameLogic only (default package: game classes).
 *
 *   save  = what the character wears (every paperdoll layer, jua.c(layer)) + carries (backpack items of the catalog's kinds)
 *   equip = the character's catalog-kind items are removed (the game's own decreaseItemQuantity, gxu.A), the loadout's items
 *           are created in the backpack (the GM create path, as the free stalls do), and 2 s later the worn ones are put on
 *           (7960 ctc to the inventory manager, the message a double-click "activate" sends: SFInventoryManagerClient.a(buk))
 *   build = a loadout from catalog ids (the builder of the New UI)
 * The catalog = every row of the arena's stall inventories (xml-files/server/resourcecontainers/shop inventory/inv_arena_*.xml)
 * plus the full-set tokens, numbered in a stable order, with a category from the resource tree.
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;
import spenefett.util.SFGUID;

final class DfArenaLoadouts {
    private DfArenaLoadouts() {
    }

    static final class Item {
        int id, type;
        String name, cat, label;
    }

    static List<Item> catalog;
    static final Map<Integer, Item> byType = new HashMap<Integer, Item>();
    static Properties store;
    static int saves = 0, equips = 0;

    static int max() {
        return Math.max(1, Math.min(9, (int) DfArena.d("loadout.max", 5)));
    }

    // ------------------------------------------------------------------ the catalog

    static String category(int type, String name) {
        if (name.startsWith("r_Full Set ")) return "set";
        dux tree = hsj.bvJ();
        String[][] kinds = {{"potion", "r_Potions"}, {"food", "r_Food"}, {"shield", "r_Shields"}, {"bow", "r_Bows"}, {"staff", "r_Staffs"},
            {"jewel", "r_Jewelry"}, {"jewel", "r_Jewellery"}, {"jewel", "r_Rings"}, {"jewel", "r_Necklaces"}, {"jewel", "r_Earrings"},
            {"armour", "r_Armor"}, {"armour", "r_Armors"}, {"weapon", "r_Weapons"}, {"ammo", "r_Arrows"}};
        for (String[] k : kinds) {
            int root = tree.getType(k[1]);
            if (root > 0 && tree.isDescendant(type, root)) return k[0];
        }
        String n = name.toLowerCase();
        if (n.indexOf("armor") >= 0) return "armour";
        if (n.indexOf("bow") >= 0) return "bow";
        if (n.indexOf("shield") >= 0) return "shield";
        if (n.indexOf("staff") >= 0) return "staff";
        if (n.indexOf("ring") >= 0 || n.indexOf("necklace") >= 0 || n.indexOf("earring") >= 0) return "jewel";
        return "other";
    }

    static synchronized List<Item> catalog() {
        if (catalog != null) return catalog;
        List<Item> l = new ArrayList<Item>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        dux tree = hsj.bvJ();
        File dir = new File(System.getProperty("dfhost.dataRoot", "dfdata"), "xml-files/server/resourcecontainers/shop inventory");
        String[] files = {"inv_arena_armourer.xml", "inv_arena_bladesmith.xml", "inv_arena_weaponsmith.xml", "inv_arena_bowyer.xml", "inv_arena_jeweller.xml",
            "inv_arena_provisioner.xml"};
        Pattern p = Pattern.compile("<SFResourceName>\\s*<SFString Value=\"([^\"]+)\"");
        for (String f : files) {
            try {
                File ff = new File(dir, f);
                if (!ff.isFile()) continue;
                byte[] b = new byte[(int) ff.length()];
                FileInputStream in = new FileInputStream(ff);
                try {
                    int o = 0;
                    while (o < b.length) {
                        int r = in.read(b, o, b.length - o);
                        if (r < 0) break;
                        o += r;
                    }
                } finally {
                    in.close();
                }
                Matcher m = p.matcher(new String(b, "UTF-8"));
                while (m.find()) {
                    String n = m.group(1);
                    if (!seen.add(n)) continue;
                    int t = tree.getType(n);
                    if (t <= 0) continue;
                    Item it = new Item();
                    it.type = t;
                    it.name = n;
                    it.cat = category(t, n);
                    it.label = n.replaceFirst("^r_", "").replace(';', ',').replace(':', ' ');
                    l.add(it);
                }
            } catch (Throwable x) {
                DfArena.log("loadouts: catalog " + f + ": " + x);
            }
        }
        for (int i = 0; i < l.size(); i++) {
            l.get(i).id = i + 1;
            byType.put(l.get(i).type, l.get(i));
        }
        catalog = l;
        DfArena.log("loadouts: catalog of " + l.size() + " items from the arena stalls");
        return l;
    }

    static Item byId(int id) {
        List<Item> c = catalog();
        return id >= 1 && id <= c.size() ? c.get(id - 1) : null;
    }

    // ------------------------------------------------------------------ the store (arena_loadouts.properties)

    static File file() {
        return new File(DfArena.FILE.getAbsoluteFile().getParentFile(), "arena_loadouts.properties");
    }

    static synchronized Properties store() {
        if (store != null) return store;
        store = new Properties();
        try {
            if (file().isFile()) {
                FileInputStream in = new FileInputStream(file());
                try {
                    store.load(in);
                } finally {
                    in.close();
                }
            }
        } catch (Throwable t) {
            DfArena.log("loadouts: read " + file() + ": " + t);
        }
        return store;
    }

    static synchronized void flush() {
        try {
            File tmp = new File(file().getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                store().store(out, "[arena loadouts] <character M>.<slot>.name / .items (type*qty*w|b;...) - written by DfArena");
            } finally {
                out.close();
            }
            if (!tmp.renameTo(file())) {
                file().delete();
                tmp.renameTo(file());
            }
        } catch (Throwable t) {
            DfArena.log("loadouts: write " + file() + ": " + t);
        }
    }

    /** slot -> {name, items} of a character */
    static Map<Integer, String[]> of(int m) {
        Map<Integer, String[]> r = new LinkedHashMap<Integer, String[]>();
        Properties s = store();
        for (int i = 1; i <= max(); i++) {
            String n = s.getProperty(m + "." + i + ".name"), it = s.getProperty(m + "." + i + ".items");
            if (n != null && it != null) r.put(i, new String[]{n, it});
        }
        return r;
    }

    // ------------------------------------------------------------------ what a character has

    /** {type, qty, worn} of every catalog-kind item of the character */
    static List<int[]> gear(DfArena.Entry e) {
        List<int[]> out = new ArrayList<int[]>();
        jua inv = (jua) e.body.eR().rK();
        java.util.Set<SFGUID> worn = new java.util.HashSet<SFGUID>();
        for (SFPaperdollConstants$LayerTypes l : SFPaperdollConstants$LayerTypes.values()) {
            try {
                buk b = inv.c(l);
                if (b != null) worn.add(b.getGUID());
            } catch (Throwable t) {
                // a layer the inventory does not know
            }
        }
        catalog();
        for (buk b : wornItems(inv)) if (byType.containsKey(b.br())) out.add(new int[]{b.br(), Math.max(1, b.eo()), 1});
        for (Object o : inv.ccW().aoX().values()) {
            Object x = ((aji) o).xA();
            if (!(x instanceof buk)) continue;
            buk b = (buk) x;
            if (worn.contains(b.getGUID()) || !byType.containsKey(b.br())) continue;
            out.add(new int[]{b.br(), Math.max(1, b.eo()), 0});
        }
        return out;
    }

    static List<buk> wornItems(jua inv) {
        List<buk> l = new ArrayList<buk>();
        java.util.Set<SFGUID> g = new java.util.HashSet<SFGUID>();
        for (SFPaperdollConstants$LayerTypes x : SFPaperdollConstants$LayerTypes.values()) {
            try {
                buk b = inv.c(x);
                if (b != null && g.add(b.getGUID())) l.add(b);
            } catch (Throwable t) {
                // not a layer of this inventory
            }
        }
        return l;
    }

    /** [2026-10-24] a full-set token (the Armourer's "X Armour - full set") never goes into a loadout: its pieces do */
    static List<int[]> expand(List<int[]> items) {
        List<int[]> out = new ArrayList<int[]>();
        for (int[] i : items) {
            int[] pieces = DfArena.sets.get(i[0]);
            if (pieces == null) {
                out.add(i);
                continue;
            }
            for (int k = 0; k < Math.max(1, i[1]); k++) for (int pc : pieces) out.add(new int[]{pc, 1, i[2]});
        }
        return out;
    }

    static String encode(List<int[]> items) {
        StringBuilder b = new StringBuilder();
        for (int[] i : items) b.append(b.length() > 0 ? ";" : "").append(hsj.bvJ().getName(i[0])).append('*').append(i[1]).append('*').append(i[2] == 1 ? 'w' : 'b');
        return b.toString();
    }

    static List<int[]> decode(String s) {
        List<int[]> out = new ArrayList<int[]>();
        for (String part : s.split(";")) {
            String[] f = part.split("\\*");
            if (f.length < 3) continue;
            int t = hsj.bvJ().getType(f[0]);
            if (t <= 0) continue;
            try {
                out.add(new int[]{t, Math.max(1, Math.min(100, Integer.parseInt(f[1]))), f[2].startsWith("w") ? 1 : 0});
            } catch (NumberFormatException x) {
                // skip
            }
        }
        return out;
    }

    static String summary(List<int[]> items) {
        StringBuilder b = new StringBuilder();
        int potions = 0, food = 0, armour = 0;
        String set = null;
        for (int[] i : items) {
            Item it = byType.get(i[0]);
            String c = it == null ? "other" : it.cat;
            if (c.equals("potion")) potions += i[1];
            else if (c.equals("food")) food += i[1];
            else if (c.equals("armour")) {
                armour++;
                if (set == null) {
                    String n = hsj.bvJ().getName(i[0]).replaceFirst("^r_Armor ", "");
                    set = n.indexOf(' ') > 0 ? n.substring(0, n.lastIndexOf(' ')) : n;
                }
            } else if (!c.equals("ammo")) b.append(b.length() > 0 ? ", " : "").append(it == null ? hsj.bvJ().getName(i[0]) : it.label);
        }
        String a = armour > 0 ? set + " armour (" + armour + ")" : "";
        String r = (a.length() > 0 ? a + (b.length() > 0 ? ", " : "") : "") + b;
        if (potions > 0) r += (r.length() > 0 ? ", " : "") + potions + " potions";
        if (food > 0) r += (r.length() > 0 ? ", " : "") + food + " food";
        r = r.replace('|', '/');
        return r.length() > 150 ? r.substring(0, 147) + "..." : r.length() == 0 ? "empty" : r;
    }

    // ------------------------------------------------------------------ protocol lines

    static void list(DfArena.Entry e) {
        if (e.pso == null) return;
        Map<Integer, String[]> mine = of(e.m);
        DfGameMode.line(e.pso, "loadouts max=" + max() + " count=" + mine.size());
        for (Map.Entry<Integer, String[]> en : mine.entrySet()) {
            List<int[]> items = decode(en.getValue()[1]);
            DfGameMode.line(e.pso, "loadout " + en.getKey() + " " + DfGameMode.clean(en.getValue()[0]).replace('|', '/') + "|" + summary(items));
            List<String> parts = new ArrayList<String>();
            StringBuilder b = new StringBuilder();
            for (int[] i : items) {
                Item it = byType.get(i[0]);
                if (it == null) continue;
                String s = it.id + ":" + i[1] + ":" + (i[2] == 1 ? "w" : "b");
                if (b.length() + s.length() > 1500) {
                    parts.add(b.toString());
                    b.setLength(0);
                }
                b.append(b.length() > 0 ? "," : "").append(s);
            }
            parts.add(b.toString());
            for (int p = 0; p < parts.size(); p++) DfGameMode.line(e.pso, "loadoutitems " + en.getKey() + " " + (p + 1) + "/" + parts.size() + (parts.get(p).length() > 0 ? " " + parts.get(p) : ""));
        }
    }

    static void sendCatalog(DfArena.Entry e) {
        if (e.pso == null) return;
        List<Item> c = catalog();
        List<String> parts = new ArrayList<String>();
        StringBuilder b = new StringBuilder();
        for (Item it : c) {
            String s = it.id + ":" + it.cat + ":" + it.label + ":" + (it.cat.equals("set") ? "-" : it.name);   // 4th field: the resource (icons, paperdoll)
            if (b.length() + s.length() > 1700) {
                parts.add(b.toString());
                b.setLength(0);
            }
            b.append(b.length() > 0 ? ";" : "").append(s);
        }
        parts.add(b.toString());
        for (int p = 0; p < parts.size(); p++) DfGameMode.line(e.pso, "catalog " + (p + 1) + "/" + parts.size() + " " + parts.get(p));
    }

    static void notice(DfArena.Entry e, String text) {
        DfArena.say(e, text);
        if (e.pso != null && DfGameMode.acked(e.pso)) DfGameMode.notice(e.pso, text);
    }

    // ------------------------------------------------------------------ actions

    static int slot(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            return n >= 1 && n <= max() ? n : -1;
        } catch (Exception x) {
            return -1;
        }
    }

    static void save(DfArena.Entry e, int slot, String name, List<int[]> items) {
        if (items.isEmpty()) {
            notice(e, "Nothing to save: no arena gear on you.");
            return;
        }
        items = expand(items);
        Properties s = store();
        s.setProperty(e.m + "." + slot + ".name", name.length() == 0 ? "Loadout " + slot : name.length() > 32 ? name.substring(0, 32) : name);
        s.setProperty(e.m + "." + slot + ".items", encode(items));
        flush();
        saves++;
        notice(e, "Loadout " + slot + " '" + s.getProperty(e.m + "." + slot + ".name") + "' saved: " + items.size() + " items.");
        list(e);
    }

    static final Map<Integer, StringBuilder> building = new HashMap<Integer, StringBuilder>();

    /** "loadouts", "catalog", "loadout <verb> <slot> ..." (the window) and "!arena loadout ..." (chat) */
    static void action(DfArena.Entry e, String verb, String[] a) {
        if (e.body == null) return;
        if (verb.equals("loadouts") || verb.equals("list")) {
            list(e);
            return;
        }
        if (verb.equals("catalog")) {
            sendCatalog(e);
            return;
        }
        String sub = a.length > 0 ? a[0].toLowerCase() : "";
        int slot = a.length > 1 ? slot(a[1]) : -1;
        String rest = "";
        for (int i = 2; i < a.length; i++) rest += (rest.length() > 0 ? " " : "") + a[i];
        if (sub.equals("list") || sub.equals("")) {
            list(e);
            if (!DfGameMode.acked(e.pso)) for (Map.Entry<Integer, String[]> en : of(e.m).entrySet())
                DfArena.say(e, "Loadout " + en.getKey() + ": " + en.getValue()[0] + " - " + summary(decode(en.getValue()[1])));
            return;
        }
        if (slot < 0) {
            notice(e, "Loadout slot 1.." + max() + " needed: !arena loadout save|equip|delete|name <slot> ...");
            return;
        }
        if (sub.equals("save")) save(e, slot, rest.replace('|', '/'), gear(e));
        else if (sub.equals("delete")) {
            store().remove(e.m + "." + slot + ".name");
            store().remove(e.m + "." + slot + ".items");
            flush();
            notice(e, "Loadout " + slot + " deleted.");
            list(e);
        } else if (sub.equals("name")) {
            if (store().getProperty(e.m + "." + slot + ".items") == null) {
                notice(e, "Loadout " + slot + " is empty.");
                return;
            }
            store().setProperty(e.m + "." + slot + ".name", rest.length() == 0 ? "Loadout " + slot : rest.length() > 32 ? rest.substring(0, 32) : rest);
            flush();
            list(e);
        } else if (sub.equals("equip")) equip(e, slot);
        else if (sub.equals("build")) {
            // build <slot> <part>/<parts> <id>[x<qty>][w],...
            String part = a.length > 2 ? a[2] : "1/1";
            String ids = a.length > 3 ? a[3] : "";
            for (int i = 4; i < a.length; i++) ids += a[i];
            int sl = part.indexOf('/');
            int p = 1, n = 1;
            try {
                p = Integer.parseInt(part.substring(0, sl));
                n = Integer.parseInt(part.substring(sl + 1));
            } catch (Exception x) {
                notice(e, "build: part/parts expected");
                return;
            }
            int key = e.m * 10 + slot;
            if (p == 1) building.put(key, new StringBuilder());
            StringBuilder b = building.get(key);
            if (b == null) {
                notice(e, "build: part 1 missing");
                return;
            }
            b.append(b.length() > 0 && ids.length() > 0 ? "," : "").append(ids);
            if (p < n) return;
            building.remove(key);
            List<int[]> items = new ArrayList<int[]>();
            int bad = 0;
            for (String tok : b.toString().split(",")) {
                tok = tok.trim();
                if (tok.length() == 0) continue;
                boolean worn = tok.endsWith("w");
                if (worn) tok = tok.substring(0, tok.length() - 1);
                int qty = 1, x = tok.indexOf('x');
                try {
                    if (x > 0) {
                        qty = Integer.parseInt(tok.substring(x + 1));
                        tok = tok.substring(0, x);
                    }
                    Item it = byId(Integer.parseInt(tok));
                    if (it == null) {
                        bad++;
                        continue;
                    }
                    items.add(new int[]{it.type, Math.max(1, Math.min(100, qty)), worn ? 1 : 0});
                } catch (NumberFormatException ex) {
                    bad++;
                }
            }
            String nm = store().getProperty(e.m + "." + slot + ".name", "Loadout " + slot);
            save(e, slot, nm, items);
            if (bad > 0) notice(e, bad + " unknown items were left out.");
        } else notice(e, "Unknown loadout action: " + sub);
    }

    // ------------------------------------------------------------------ equip

    static final Map<Integer, Object[]> pendingWear = new HashMap<Integer, Object[]>();   // M -> {due ms, List<int[]>}

    static void equip(DfArena.Entry e, int slot) {
        String raw = store().getProperty(e.m + "." + slot + ".items");
        if (raw == null) {
            notice(e, "Loadout " + slot + " is empty.");
            return;
        }
        if (e.participant && DfArena.state == DfArena.FIGHT) {
            notice(e, "Not during your match.");
            return;
        }
        List<int[]> items = expand(decode(raw));   // older loadouts may still hold a set token
        try {
            jua inv = (jua) e.body.eR().rK();
            catalog();
            // 1. the current arena gear goes (worn and carried; the set tokens too)
            List<buk> drop = new ArrayList<buk>();
            java.util.Set<SFGUID> dg = new java.util.HashSet<SFGUID>();
            for (buk b : wornItems(inv)) if (byType.containsKey(b.br()) && dg.add(b.getGUID())) drop.add(b);
            for (Object o : inv.ccW().aoX().values()) {
                Object x = ((aji) o).xA();
                if (x instanceof buk && byType.containsKey(((buk) x).br()) && dg.add(((buk) x).getGUID())) drop.add((buk) x);
            }
            int removed = 0;
            for (buk b : drop) if (inv.it(b.getGUID())) removed++;   // removeInventoryItem: the whole item / stack, detached first if worn
            // 2. the loadout's items into the backpack (the free stalls' path)
            fve expander = new fve();
            List list = new ArrayList();
            for (int[] i : items) expander.a(i[0], i[1], false, list);
            ft[] arr = new ft[list.size()];
            list.toArray(arr);
            java.lang.reflect.Method m = DfStaffCommands.createMethod(e.body);
            m.setAccessible(true);
            m.invoke(e.body, new Object[]{e.body.getGUID(), arr, Boolean.FALSE, Boolean.FALSE});
            // 3. the worn ones are put on once the items exist
            // [2026-10-24, owner] for now everything goes into the backpack (no automatic putting on); loadout.wear=true brings
            // the put-on step back
            List<int[]> wear = new ArrayList<int[]>();
            if ("true".equalsIgnoreCase(DfArena.s("loadout.wear", "false"))) for (int[] i : items) if (i[2] == 1) wear.add(i);
            if (!wear.isEmpty())
                pendingWear.put(e.m, new Object[]{Long.valueOf(System.currentTimeMillis() + 2000), wear, store().getProperty(e.m + "." + slot + ".name")});
            else notice(e, "Loadout '" + store().getProperty(e.m + "." + slot + ".name") + "' is in your backpack (" + arr.length + " items).");
            equips++;
            DfArena.log("loadouts: " + e.name + " equips slot " + slot + ": removed " + removed + "/" + drop.size() + ", created " + arr.length + ", to wear " + wear.size());
        } catch (Throwable t) {
            DfArena.fail("loadout equip", e, t);
            notice(e, "Could not equip the loadout (see the server log).");
        }
    }

    /** every tick: put on the worn items of a pending equip */
    static void tick(long now) {
        if (pendingWear.isEmpty()) return;
        for (java.util.Iterator<Map.Entry<Integer, Object[]>> it = pendingWear.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Integer, Object[]> en = it.next();
            if (now < ((Long) en.getValue()[0]).longValue()) continue;
            it.remove();
            DfArena.Entry e = DfArena.players.get(en.getKey());
            if (e == null || e.body == null) continue;
            List<int[]> wear = (List<int[]>) en.getValue()[1];
            int on = 0;
            try {
                jua inv = (jua) e.body.eR().rK();
                exn mgr = e.body.eR();
                exv md = e.body.getMessageDelegator();
                java.util.Set<SFGUID> used = new java.util.HashSet<SFGUID>();
                for (int[] w : wear) {
                    buk pick = null;
                    for (Object o : inv.ccW().aoX().values()) {
                        Object x = ((aji) o).xA();
                        if (x instanceof buk && ((buk) x).br() == w[0] && !used.contains(((buk) x).getGUID())) {
                            pick = (buk) x;
                            break;
                        }
                    }
                    if (pick == null) continue;
                    used.add(pick.getGUID());
                    ctc c = (ctc) md.a(7960, mgr.getGUID(), mgr.getGUID());
                    c.dZf = pick.rL();
                    c.dZg = pick.getGUID();
                    c.dZh = inv.getGUID();
                    if (pick.Xa()) {
                        SFGUID t = pick.aek();
                        c.dZi = t != null && inv.lZ(t) ? t : inv.getGUID();
                    } else {
                        c.dZi = inv.ccW().apg().getGUID();
                        c.GU = -1;
                    }
                    md.w(c);
                    on++;
                }
            } catch (Throwable t) {
                DfArena.fail("loadout wear", e, t);
            }
            notice(e, "Equipped '" + en.getValue()[2] + "' (" + on + " items put on).");
        }
    }

    static String report() {
        return "loadouts: saves=" + saves + " equips=" + equips + " catalog=" + (catalog == null ? 0 : catalog.size());
    }
}
