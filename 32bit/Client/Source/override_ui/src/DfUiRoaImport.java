// override_ui (2026-10-24, HANDOFF_2026-10-24 item 9, Source/notes/actionbar_pairs_parry.md section 12): import a Rise of
// Agon character's action bar and key binds into ours. Action Bar Settings > "Rise of Agon" page: pick a character found
// under %APPDATA%\DarkfallRoA\Character\<account>\<character>\, read the preview, Import (or Undo import).
//
// RoA's files are read-only plaintext XML in the same format as ours (the same engine): gui_manager_persistence.xml
// (Hotbar = 10 sets x 10 rows of entries, WeaponBar = 6 entries), input_persistence.xml (Bindings: Name + Binding).
//  * Hotbar: our model (lxf / fic) reads RoA's rows itself (Mode, CyclingMode, ItemCount, ClassOfItemN, CurrentIndex,
//    AutoParry - the same key names); Store below feeds it the RoA DOM and on the way: drops item / skill ids that
//    Darkfall 1.0 does not have (RoA kept 1.0's ids for everything 1.0 has; RoA-only things have new ids - skipped, each
//    listed), maps AutoCast -> our cast type Auto, TriggerOnRelease -> Release, ColumnSwitch1 -> our "After use, switch
//    to set". The whole bar (all 10 sets) is replaced.
//  * WeaponBar entries (RoA's separate 6-slot bar) -> our set 10, slots 1..6 when that slot is empty in the RoA hotbar
//    (two items forming weapon + shield become a weapon pair); their keys Gui_WeaponBar_N -> that slot's own key.
//  * Binds: every RoA binding with a key whose action exists here (same names: a_*, Gui_*) is applied through the live
//    binding table (the Options window's / bind mode's path - saved to input_persistence.xml by the game). RoA's empty
//    binds never clear ours; protected actions (GUI mode, chat, attack, movement, jump) are left alone; mouse-wheel keys
//    on slots are skipped (an axis cannot fire a slot here).
//  * gui_persistence.xml (window layout) is not imported: RoA's windows are not ours.
// Before applying: the current bar and binds are saved (files dfui_import_undo_*, kept across restarts) for Undo import. Saved through DfUiBarSave (DfPrefsSave). Nothing is ever written to the RoA folder.
// Pure parts (characters, plan, Store, Mem) are checked headless on copies of real RoA files (PairParryCheck section 9).
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import spenefett.util.SFPersistence;

public final class DfUiRoaImport {
    public static final int WEAPON_SET = 9;          // set 10 holds RoA's weapon bar
    public static final int WEAPON_ENTRIES = 6;

    /** what exists in Darkfall 1.0 here (the game's trees at run time; the test passes sets read from the XML trees) */
    public interface Known {
        boolean resource(int type);
        boolean skill(int type);
        boolean action(String name);
        String name(int encoded);
    }

    public static final class Char {
        public String account, id, hint = "";
        public File dir;
        public long modified;
        public int filled;
    }

    public static final class Plan {
        public Char who;
        public Element hotbar;                       // <Hotbar>
        public Element[] weapon = new Element[WEAPON_ENTRIES];   // RoA WeaponBar rows going to set 10 (null = none)
        public int slots, entries, weaponSlots;
        public final List binds = new ArrayList();   // String[]{action, key}
        public final List skipped = new ArrayList(); // one line each
    }

    private DfUiRoaImport() {
    }

    public static File defaultRoot() {
        String app = System.getenv("APPDATA");
        return app == null ? null : new File(app, "DarkfallRoA" + File.separator + "Character");
    }

    // ---- reading ------------------------------------------------------------------------------------------------------

    static Element load(File f) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        Document d = dbf.newDocumentBuilder().parse(f);
        return d.getDocumentElement();
    }

    static Element child(Element e, String name) {
        if (e == null) return null;
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && name.equals(n.getNodeName())) return (Element)n;
        }
        return null;
    }

    static String value(Element e, String name) {
        Element c = child(e, name);
        return c == null || !c.hasAttribute("Value") ? null : c.getAttribute("Value");
    }

    static int intValue(Element e, String name, int def) {
        try {
            String v = value(e, name);
            return v == null ? def : Integer.parseInt(v.trim());
        } catch (NumberFormatException x) {
            return def;
        }
    }

    /** the entries' encoded types of a row (ClassOfItem1..ItemCount) */
    static List types(Element row) {
        List out = new ArrayList();
        int n = Math.max(0, Math.min(10, intValue(row, "ItemCount", 0)));
        for (int i = 1; i <= n; i++) {
            Element c = child(row, "ClassOfItem" + i);
            if (c == null) continue;
            int t = intValue(c, "Type", -1);
            if (t != -1) out.add(Integer.valueOf(t));
        }
        return out;
    }

    static boolean known(Known k, int encoded) {
        if (encoded == -1) return false;
        return encoded < -1 ? k.skill(-encoded - 1) : k.resource(encoded);
    }

    /** RoA characters under root (account / character folders with a gui_manager_persistence.xml), newest first */
    public static List characters(File root, Known k) {
        List out = new ArrayList();
        File[] accts = root == null ? null : root.listFiles();
        if (accts == null) return out;
        for (int a = 0; a < accts.length; a++) {
            File[] chars = accts[a].listFiles();
            if (chars == null) continue;
            for (int c = 0; c < chars.length; c++) {
                File gm = new File(chars[c], "gui_manager_persistence.xml");
                if (!gm.isFile()) continue;
                Char ch = new Char();
                ch.account = accts[a].getName();
                ch.id = chars[c].getName();
                ch.dir = chars[c];
                ch.modified = gm.lastModified();
                try {
                    Element hb = child(load(gm), "Hotbar");
                    Element items = child(hb, "Items");
                    List names = new ArrayList();
                    for (int col = 1; col <= 10; col++) {
                        for (int row = 1; row <= 10; row++) {
                            List t = types(child(child(items, "Col" + col), "Row" + row));
                            if (t.isEmpty()) continue;
                            ch.filled++;
                            int first = ((Integer)t.get(0)).intValue();
                            if (names.size() < 3 && known(k, first)) {
                                String n = k.name(first);
                                if (n != null && !names.contains(n)) names.add(n);
                            }
                        }
                    }
                    for (int i = 0; i < names.size(); i++) ch.hint += (i > 0 ? ", " : "e.g. ") + names.get(i);
                } catch (Throwable t) {
                    ch.hint = "cannot read: " + t.getMessage();
                }
                out.add(ch);
            }
        }
        Collections.sort(out, new java.util.Comparator() {
            public int compare(Object x, Object y) {
                long d = ((Char)y).modified - ((Char)x).modified;
                return d > 0 ? 1 : d < 0 ? -1 : 0;
            }
        });
        return out;
    }

    /** what an import of this character would do (nothing is changed) */
    public static Plan plan(Char who, Known k) throws Exception {
        Plan p = new Plan();
        p.who = who;
        Element gm = load(new File(who.dir, "gui_manager_persistence.xml"));
        p.hotbar = child(gm, "Hotbar");
        Element items = child(p.hotbar, "Items");
        for (int col = 1; col <= 10; col++) {
            for (int row = 1; row <= 10; row++) {
                List t = types(child(child(items, "Col" + col), "Row" + row));
                int ok = 0;
                for (int i = 0; i < t.size(); i++) {
                    int v = ((Integer)t.get(i)).intValue();
                    if (known(k, v)) ok++;
                    else p.skipped.add("Set " + col + ", slot " + (row % 10) + ": " + kind(v) + " id " + v + " is not in Darkfall 1.0");
                }
                if (ok > 0) {
                    p.slots++;
                    p.entries += ok;
                }
            }
        }
        // the weapon bar -> set 10 slots 1..6
        Element wb = child(child(gm, "WeaponBar"), "Items");
        for (int i = 0; i < WEAPON_ENTRIES; i++) {
            Element row = child(child(wb, "Col" + (i + 1)), "Row1");
            List t = types(row);
            if (t.isEmpty()) continue;
            if (!types(child(child(items, "Col" + (WEAPON_SET + 1)), "Row" + (i + 1))).isEmpty()) {
                p.skipped.add("Weapon bar " + (i + 1) + ": set 10, slot " + ((i + 1) % 10) + " is already used by the imported bar");
                continue;
            }
            int ok = 0;
            for (int j = 0; j < t.size(); j++) {
                int v = ((Integer)t.get(j)).intValue();
                if (known(k, v)) ok++;
                else p.skipped.add("Weapon bar " + (i + 1) + ": " + kind(v) + " id " + v + " is not in Darkfall 1.0");
            }
            if (ok > 0) {
                p.weapon[i] = row;
                p.weaponSlots++;
            }
        }
        // binds
        File inp = new File(who.dir, "input_persistence.xml");
        if (inp.isFile()) {
            Element b = child(load(inp), "Bindings");
            for (Node n = b == null ? null : b.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element) || !n.getNodeName().startsWith("binding")) continue;
                String name = value((Element)n, "Name"), key = value((Element)n, "Binding");
                if (name == null || key == null || key.trim().length() == 0) continue;       // RoA unbound: ours stays
                if (name.startsWith("Gui_WeaponBar_")) {
                    int e = parseIndex(name.substring("Gui_WeaponBar_".length())) - 1;
                    if (e < 0 || e >= WEAPON_ENTRIES || p.weapon[e] == null) {
                        p.skipped.add("Key " + key + " (" + name + "): that weapon bar entry is not imported");
                        continue;
                    }
                    name = "Gui_Hotbar_Col_" + WEAPON_SET + "_Row_" + e;
                }
                if (key.indexOf("WHEEL") >= 0 && name.startsWith("Gui_Hotbar_Col_") && name.indexOf("_Row_") > 0) {
                    p.skipped.add("Key " + key + " (" + name + "): the mouse wheel cannot fire a slot here");
                    continue;
                }
                if (!k.action(name)) {
                    p.skipped.add("Key " + key + ": action " + name + " does not exist in Darkfall 1.0");
                    continue;
                }
                if (DfUiBindMode.isProtected(name)) {
                    p.skipped.add("Key " + key + " (" + name + "): kept yours (change it in Options)");
                    continue;
                }
                p.binds.add(new String[]{name, key});
            }
        }
        return p;
    }

    static int parseIndex(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException x) {
            return -1;
        }
    }

    static String kind(int encoded) {
        return encoded < -1 ? "skill / spell" : "item";
    }

    public static String summary(Plan p) {
        return p.slots + " slots (" + p.entries + " entries), " + p.weaponSlots + " weapon bar entries -> set 10, " + p.binds.size()
                + " key binds; " + p.skipped.size() + " skipped";
    }

    // ---- the RoA DOM as a SFPersistence (read only), as our loader expects it --------------------------------------------

    /** reads RoA's tree: unknown ids read as "none", AutoCast / TriggerOnRelease / ColumnSwitch1 become our keys */
    public static final class Store extends SFPersistence {
        final Element el;
        final Known k;

        public Store(Element el, Known k) {
            this.el = el;
            this.k = k;
        }

        public Object onPersistObject(String name, Object def, Class c) {
            String v = value(this.el, name);
            if (v == null) {
                if ("CastType".equals(name)) {
                    if ("true".equalsIgnoreCase(value(this.el, "AutoCast"))) return Integer.valueOf(fic.CAST_AUTO);
                    if ("true".equalsIgnoreCase(value(this.el, "TriggerOnRelease"))) return Integer.valueOf(fic.CAST_RELEASE);
                } else if ("SwitchSet".equals(name) && intValue(this.el, "ColumnSwitchCount", 0) > 0) {
                    int col = intValue(child(this.el, "ColumnSwitch1"), "Column", -1);
                    if (col >= 0 && col <= 9) return Integer.valueOf(col);
                }
                return def;
            }
            try {
                if (c == Integer.class || def instanceof Integer) {
                    int i = Integer.parseInt(v.trim());
                    if ("Type".equals(name) && !known(this.k, i)) return Integer.valueOf(-1);   // not in 1.0: no entry
                    return Integer.valueOf(i);
                }
                if (c == Boolean.class || def instanceof Boolean) return Boolean.valueOf(v.trim());
                if (c == Float.class || def instanceof Float) return Float.valueOf(v.trim());
                if (c == Double.class || def instanceof Double) return Double.valueOf(v.trim());
                if (c == Long.class || def instanceof Long) return Long.valueOf(v.trim());
                if (c == String.class || def instanceof String || def == null) return v;
            } catch (NumberFormatException x) {
                return def;
            }
            return def;
        }

        public SFPersistence onNewScope(String name) {
            return new Store(child(this.el, name), this.k);
        }

        public boolean onIsReading() {
            return true;
        }
    }

    /** an in-memory tree (write, then read back): the Undo copy of the bar */
    public static final class Mem extends SFPersistence {
        final Map values = new HashMap();
        final Map scopes = new HashMap();
        boolean reading;

        public Object onPersistObject(String name, Object v, Class c) {
            if (!this.reading) {
                this.values.put(name, v);
                return v;
            }
            return this.values.containsKey(name) ? this.values.get(name) : v;
        }

        public SFPersistence onNewScope(String name) {
            Mem s = (Mem)this.scopes.get(name);
            if (s == null) {
                s = new Mem();
                this.scopes.put(name, s);
            }
            s.reading = this.reading;
            return s;
        }

        public boolean onIsReading() {
            return this.reading;
        }

        public void setReading(boolean r) {
            this.reading = r;
            for (Object o : this.scopes.values()) ((Mem)o).setReading(r);
        }
    }

    // ---- applying (game side) --------------------------------------------------------------------------------------------

    // Undo (2026-10-24, notes section 13): right before the first import the current bar (lxf) and key binds (lzf) are
    // collected with the game's own writer (fbp.dfCollect -> lkq trees, the same trees an exit save writes) and saved as
    // two files in the character's settings folder (per server, DfPrefsIO), plus a state file "pending". Undo reads them
    // back through the game's reader (aqe) - also after a client restart - and marks the state "done". A second import
    // before Undo keeps the first snapshot: Undo always returns the bar and keys from before the importer was used.
    static final String UNDO_BAR = "dfui_import_undo_bar.xml", UNDO_KEYS = "dfui_import_undo_keys.xml", UNDO_STATE = "dfui_import_undo.txt";
    static final String ROOT_BAR = "DfImportUndoBar", ROOT_KEYS = "DfImportUndoKeys";
    private static lkq undoBar, undoKeys;          // this session's copy (also on disk)
    private static String stateNs;                 // namespace + login key the cached state belongs to (cacheKey())
    private static Boolean pending;                // cached state file: true = an import can be undone

    static byte[] readFile(String name) {
        try {
            return DfPrefsIO.store.read(DfPrefsIO.namespace() + name);
        } catch (Throwable t) {
            return null;
        }
    }

    static lkq readTree(String name, String root) {
        byte[] b = readFile(name);
        if (b == null || b.length == 0) return null;
        try {
            lkq t = new lkq();
            new enq().a(b, root, t);
            return t;
        } catch (Throwable t) {
            dkh.c(4, "DfUiRoaImport", "undo copy " + name + " unreadable: " + t);
            return null;
        }
    }

    static void setState(boolean p) {
        pending = Boolean.valueOf(p);
        stateNs = cacheKey();
        try {
            DfPrefsIO.write(UNDO_STATE, (p ? "pending " : "done ").concat(String.valueOf(System.currentTimeMillis())).getBytes("UTF-8"));
        } catch (Throwable t) {
            dkh.c(4, "DfUiRoaImport", "undo state not written: " + t);
        }
    }

    /** [audit3 L2-01] the cache belongs to one server AND one login: DfPrefsIO.namespace() is per server only, so a second
     *  character in the same process would have got the first one's Undo copy. hip.OO (the per-login key every sibling
     *  class uses) stays the same across a zone load (the in-game GUI re-creation), so Undo keeps working there. */
    static String cacheKey() {
        return DfPrefsIO.namespace() + "|" + (hip.OO == null ? "" : hip.OO);
    }

    public static boolean canUndo() {
        String ns = cacheKey();
        if (pending == null || !ns.equals(stateNs)) {
            byte[] b = readFile(UNDO_STATE);
            String st = "";
            try {
                st = b == null ? "" : new String(b, "UTF-8");
            } catch (Throwable t) {
                st = "";
            }
            pending = Boolean.valueOf(st.startsWith("pending"));
            stateNs = ns;
            undoBar = null;
            undoKeys = null;
        }
        return pending.booleanValue();
    }

    /** before an import: keep the current bar and keys (only if no undo is pending already) */
    static void snapshot(lxf m, lzf table) {
        if (canUndo() && (undoBar != null || readFile(UNDO_BAR) != null)) return;
        undoBar = fbp.dfCollect(m, false);
        undoKeys = fbp.dfCollect(table, false);
        boolean ok = fbp.dfWrite(undoBar, UNDO_BAR, ROOT_BAR);
        ok &= fbp.dfWrite(undoKeys, UNDO_KEYS, ROOT_KEYS);
        if (!ok) dkh.c(4, "DfUiRoaImport", "undo copy not fully written: Undo works until the client closes");
        setState(true);
    }

    /** the game's trees and binding table */
    public static Known live(final lzf table) {
        return new Known() {
            public boolean resource(int t) {
                try {
                    return t > 0 && hsj.bvJ().pi(t) != null;
                } catch (Throwable x) {
                    return false;
                }
            }

            public boolean skill(int t) {
                try {
                    return t > 0 && hsj.bvK().pi(t) != null;
                } catch (Throwable x) {
                    return false;
                }
            }

            public boolean action(String n) {
                try {
                    return table != null && table.sq(n) != null;
                } catch (Throwable x) {
                    return false;
                }
            }

            public String name(int e) {
                try {
                    String n = e < -1 ? hsj.bvK().getName(-e - 1) : hsj.bvJ().getName(e);
                    return n == null ? null : n.startsWith("s_") || n.startsWith("r_") ? n.substring(2) : n;
                } catch (Throwable x) {
                    return null;
                }
            }
        };
    }

    /** apply the plan: keep Undo copies, replace the bar, fill set 10 from the weapon bar, apply the binds, save */
    public static String apply(lxf m, lzf table, jav keys, Plan p) {
        Known k = live(table);
        snapshot(m, table);
        m.dfClearAll();
        m.persistentPersist(new Store(p.hotbar, k));
        int pairs = 0;
        for (int i = 0; i < WEAPON_ENTRIES; i++) {
            if (p.weapon[i] == null) continue;
            fic f = m.dfSlot(i, WEAPON_SET);
            f.persistentPersist(new Store(p.weapon[i], k));
            List l = f.dfList();
            if (l.size() == 2 && !f.dfIsPair()) {
                int a = fic.pairRole((inm)l.get(0)), b = fic.pairRole((inm)l.get(1));
                int plan = fic.pairPlan(a, b);
                if (plan != 0 && f.dfMakePair(m, (inm)l.get(plan == 1 ? 0 : 1), (inm)l.get(plan == 1 ? 1 : 0))) pairs++;
            }
            m.dfChanged(i, WEAPON_SET);
        }
        int bound = 0;
        for (int i = 0; i < p.binds.size(); i++) {
            String[] b = (String[])p.binds.get(i);
            try {
                bet action = table.sq(b[0]);
                if (action == null) continue;
                table.a(action, lmh.a(b[1], keys));
                bound++;
            } catch (Throwable t) {
                p.skipped.add("Key " + b[1] + " (" + b[0] + "): not a key this client knows");
            }
        }
        for (int i = 0; i < p.skipped.size(); i++) dkh.c(3, "DfUiRoaImport", "skipped: " + p.skipped.get(i));
        DfUiBarSave.request();
        String r = "Imported character " + p.who.id + ": " + p.slots + " slots, " + p.weaponSlots + " weapon bar entries (set 10"
                + (pairs > 0 ? ", " + pairs + " weapon pair" + (pairs > 1 ? "s" : "") : "") + "), " + bound + " key binds; " + p.skipped.size()
                + " skipped. Undo import puts your old bar and keys back.";
        dkh.c(3, "DfUiRoaImport", r);
        return r;
    }

    public static String undo(lxf m, lzf table) {
        if (!canUndo()) return "Nothing to undo";
        lkq bar = undoBar != null ? undoBar : readTree(UNDO_BAR, ROOT_BAR);
        lkq keys = undoKeys != null ? undoKeys : readTree(UNDO_KEYS, ROOT_KEYS);
        if (bar == null && keys == null) {
            setState(false);
            return "The copy from before the import is missing - nothing was changed";
        }
        if (bar != null) {
            m.dfClearAll();
            m.persistentPersist(new aqe(bar));
        }
        if (keys != null) {
            lzf back = new lzf(table);
            back.persistentPersist(new aqe(keys));
            table.b(back);
        }
        undoBar = null;
        undoKeys = null;
        setState(false);
        DfUiBarSave.request();
        dkh.c(3, "DfUiRoaImport", "import undone (bar " + (bar != null) + ", keys " + (keys != null) + ")");
        return bar != null && keys != null ? "Import undone: your previous bar and key binds are back."
                : bar != null ? "Import undone: your previous bar is back (the key copy was missing)." : "Import undone: your previous key binds are back (the bar copy was missing).";
    }
}
