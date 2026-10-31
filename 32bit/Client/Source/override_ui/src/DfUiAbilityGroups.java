// override_ui (2026-10-22, owner: "Skills and spells in the Action Bar Settings should be collapsible and expandable by
// type and by magic school, so I don't have to navigate through so many pages"; Source/notes/ui_overhaul.md 5i).
// Pure Java (no game classes): the grouping of the "Spells & skills" list of DfUiBarSettings, its collapsible layout
// and the remembered open groups. The simulator (Source/tools/ui_sim/UiSim.java) runs every skill of the game's skill
// tree (data/dev/dfdata/xml-files/gamelogicinfo/skilltree.xml) through group() and checks the layout headless.
//
// Groups come from the game's own skill tree (the same tree the Spells / Skills windows are built from):
//   spells - the magic school: the child of s_Spells ("s_Air Magic_Spells" -> "Air Magic"); Air, Arcane, Divine, Earth,
//            Fire, Greater, Lesser, Necromancy, Ritual, Spell Chanting, Water, Wild, Witchcraft.
//   skills - the child of s_Skills / s_Other Skills ("Combat Skills", "Crafting Skills", "General Skills", "Magic Skills",
//            "Stealth Skills", "Basic Movement Skills", "Positioning Skills", "Manipulate Skills", "Special Skills"),
//            refined where the tree has a finer type: the weapon types of the game's Skills window
//            (client/gui/skilllayouttree.xml: "Axe Skills" .. "Sword Skills", "Archery Skills"), "Thrown Weapons",
//            "Melee Skills" / "Ranged Skills" / "Natural Attacks" under Weapon Skills, and "Harvesting Skills" under
//            Crafting (owner's list: weapon, archery, crafting, harvesting, movement).
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class DfUiAbilityGroups {
    private DfUiAbilityGroups() {
    }

    /** tree nodes that name a finer skill type than the child of s_Skills; the nearest one above a skill wins */
    public static final String[] REFINE = {
        "s_Axe Skills", "s_Club and Mace Skills", "s_Greataxe Skills", "s_Greatclub Skills", "s_Greatsword Skills",
        "s_Knife Skills", "s_Polearm Skills", "s_Sithra Skills", "s_Sword Skills", "s_Archery Skills", "s_Thrown Weapons",
        "s_Melee Skills", "s_Ranged Skills", "s_Natural Attacks", "s_Harvesting Skills"};
    /** the weapon types of the game's Skills window (client/gui/skilllayouttree.xml, under s_Weapon Skills) */
    public static final String[] LAYOUT_WEAPONS = {
        "s_Axe Skills", "s_Club and Mace Skills", "s_Greataxe Skills", "s_Greatclub Skills", "s_Greatsword Skills",
        "s_Knife Skills", "s_Polearm Skills", "s_Sithra Skills", "s_Sword Skills", "s_Archery Skills"};

    /** kinds of display row */
    public static final int ROW_HEAD = 0, ROW_ITEM = 1;

    /**
     * The group of a skill / spell from its names in the skill tree, the item first, then its parent, ... up to the
     * root ("Skill"). spell = the item is under s_Spells (the window decides that with the tree too).
     */
    public static String group(String[] up, boolean spell) {
        if (up != null) {
            for (int i = 1; i < up.length; i++) {
                String n = up[i];
                if (n == null) break;
                if (n.equals("s_Spells")) {
                    return i >= 2 ? clean(up[i - 1]) : "Spells";
                }
                if (n.equals("s_Skills") || n.equals("s_Other Skills")) {
                    for (int j = 1; j < i; j++) {                 // nearest first: "Sword Skills" before "Melee Skills"
                        if (isRefine(up[j])) return clean(up[j]);
                    }
                    return i >= 2 ? clean(up[i - 1]) : (spell ? "Spells" : "Skills");
                }
                if (n.equals("Skill")) break;
            }
        }
        return spell ? "Spells" : "Other skills";
    }

    static boolean isRefine(String n) {
        if (n == null) return false;
        for (int i = 0; i < REFINE.length; i++) if (REFINE[i].equals(n)) return true;
        return false;
    }

    /** "s_Air Magic_Spells" -> "Air Magic", "s_Combat Skills" -> "Combat Skills" */
    public static String clean(String n) {
        if (n == null) return "Other";
        String s = n.startsWith("s_") ? n.substring(2) : n;
        if (s.endsWith("_Spells")) s = s.substring(0, s.length() - 7);
        if (s.endsWith("_Skills")) s = s.substring(0, s.length() - 7);
        return s.replace('_', ' ').trim();
    }

    /** the key a group is remembered by: kind + name ("S:Air Magic", "K:Sword Skills") */
    public static String key(String group, boolean spell) {
        return (spell ? "S:" : "K:") + group;
    }

    // ---- remembered open groups (gui_persistence.xml, key AbOpen in the action bar's scope) --------------------------

    public static String encode(Collection open) {
        StringBuilder sb = new StringBuilder();
        for (Iterator it = new TreeSet(open).iterator(); it.hasNext();) {
            String k = (String)it.next();
            if (k.length() == 0 || k.indexOf('|') >= 0) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(k);
        }
        return sb.toString();
    }

    public static void decode(String s, Set into) {
        into.clear();
        if (s == null) return;
        int i = 0;
        while (i <= s.length()) {
            int j = s.indexOf('|', i);
            if (j < 0) j = s.length();
            String k = s.substring(i, j).trim();
            if (k.length() > 0) into.add(k);
            i = j + 1;
        }
    }

    // ---- layout ------------------------------------------------------------------------------------------------------

    /**
     * Rows of the collapsible list. keys = each item's group key, in list order (items of a group are contiguous).
     * A group is shown open if open.contains(key) - or, while searching, unless hidden.contains(key).
     * Returns int[] rows {kind, index, column, y}: a header (index = its first item, column = its item count) or an item
     * (index = item, column 0..cols-1); the last element is {-1, 0, 0, total height}.
     */
    public static List layout(String[] keys, Set open, boolean searching, Set hidden, int cols, int headH, int rowH, int gap) {
        List out = new ArrayList();
        int y = 0;
        int i = 0;
        while (i < keys.length) {
            int end = i;
            while (end < keys.length && keys[end].equals(keys[i])) end++;
            out.add(new int[]{ROW_HEAD, i, end - i, y});
            y += headH;
            boolean show = searching ? !hidden.contains(keys[i]) : open.contains(keys[i]);
            if (show) {
                y += 4;
                for (int k = i; k < end; k++) {
                    int c = (k - i) % cols;
                    if (c == 0 && k > i) y += rowH;
                    out.add(new int[]{ROW_ITEM, k, c, y});
                }
                y += rowH;
            }
            y += gap;
            i = end;
        }
        out.add(new int[]{-1, 0, 0, y});
        return out;
    }

    /** the count on a group's header: "1 spell", "12 skills" */
    public static String countText(int n, boolean spell) {
        return n + (spell ? (n == 1 ? " spell" : " spells") : (n == 1 ? " skill" : " skills"));
    }

    /** is the group of the header row at item index first shown open */
    public static boolean shownOpen(String key, Set open, boolean searching, Set hidden) {
        return searching ? !hidden.contains(key) : open.contains(key);
    }
}
