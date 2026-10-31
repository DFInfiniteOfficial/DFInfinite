import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Names for the admin window's pickers, read from the game's own list-item trees at run time, always with the
 * tree's exact spelling (fcv.getName()):
 *  "monster"     -> LEAVES under r_Monsters in the resource tree (hsj.bvJ()); what spawn_monster/ay validates with
 *                   ResourceTree.getType(name) + isDescendant(type, lft.kYd)
 *  "monsternode" -> NODES (groups) under r_Monsters incl. r_Monsters itself; what spawn_monsters/az wants: it spawns
 *                   every monster that is a descendant of the given node
 *  "resource"    -> leaves (MODE_LEAVES), nodes (MODE_NODES) or both of the whole resource tree
 *  "skill"       -> leaves/nodes of the skill tree (hsj.bvK()); SFChatProxyForSkill validates with Xl.getType(name)
 * Unnamed package because dux/fcv/hsj/lft are unnamed-package classes.
 */
public final class DfAdminResources {
    public static final int MODE_LEAVES = 0;
    public static final int MODE_NODES = 1;
    public static final int MODE_BOTH = 2;

    private DfAdminResources() {}

    /** Sorted, case-insensitive substring filtered, at most max+1 entries (so the caller can tell there were more). */
    public static List names(String kind, int mode, String filter, int max) {
        List out = new ArrayList();
        try {
            dux tree = "skill".equals(kind) ? hsj.bvK() : hsj.bvJ();
            if (tree == null) {
                out.add("(tree not loaded)");
                return out;
            }
            boolean monsters = "monster".equals(kind) || "monsternode".equals(kind);
            fcv start = monsters ? tree.hv("r_Monsters") : tree.awh();
            if (start == null) {
                out.add(monsters ? "(no r_Monsters node in the resource tree)" : "(empty tree)");
                return out;
            }
            if ("monster".equals(kind)) mode = MODE_LEAVES;
            if ("monsternode".equals(kind)) mode = MODE_NODES;
            List names = new ArrayList();
            String f = filter == null ? "" : filter.trim().toLowerCase();
            if (mode != MODE_LEAVES && monsters && accept(start.getName(), f)) names.add(start.getName());
            collect(tree, start, mode, f, names);
            Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            for (int i = 0; i < names.size() && i <= max; i++) out.add(names.get(i));
            if (out.isEmpty()) out.add("(no match)");
        } catch (Throwable t) {
            out.clear();
            out.add("(error: " + t + ")");
            dfadmin.LogTap.note("resource picker failed: " + t);
        }
        return out;
    }

    private static boolean accept(String name, String filter) {
        return name != null && (filter.length() == 0 || name.toLowerCase().indexOf(filter) >= 0);
    }

    /** depth-first over the children of node: d() = first child, e() = next sibling, b() = is leaf. */
    private static void collect(dux tree, fcv node, int mode, String filter, List names) {
        for (fcv child = tree.d(node); child != null; child = tree.e(child)) {
            boolean leaf = tree.b(child);
            if ((leaf && mode != MODE_NODES) || (!leaf && mode != MODE_LEAVES)) {
                if (accept(child.getName(), filter)) names.add(child.getName());
            }
            if (!leaf) collect(tree, child, mode, filter, names);
        }
    }

    /** True when the name is a monster or monster group the spawn commands accept (same test as SFChatProxyForGamelogic.ay/az). */
    public static boolean isMonster(String name) {
        try {
            dux tree = hsj.bvJ();
            int type = tree.getType(name);
            return type > 0 && tree.isDescendant(type, lft.kYd);
        } catch (Throwable t) {
            return false;
        }
    }

    /** The tree's exact spelling for a name typed in any case, or null when unknown. */
    public static String exactName(String kind, String name) {
        try {
            dux tree = "skill".equals(kind) ? hsj.bvK() : hsj.bvJ();
            fcv n = tree.hv(name);
            return n == null ? null : n.getName();
        } catch (Throwable t) {
            return null;
        }
    }
}
