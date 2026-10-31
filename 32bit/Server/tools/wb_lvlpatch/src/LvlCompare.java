import dfhost.terrain.LevelObjects;
import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Compare two compiled levels with the reader the server uses (dfhost.terrain.LevelObjects.readLvl):
 * object counts, records only in one file, records whose transform / type / flags / tree box differ.
 *
 *   java -cp Source\tools\wb_lvlpatch\classes;Source\server_host\classes LvlCompare <original.lvl> <rebuilt.lvl> [guid...]
 *
 * Extra guid arguments (full .lvl guid or low 20 bits) are printed in full from both files. Exit code = number of
 * changed + removed records (added records do not count). See Source/notes/worldbuilder.md section 9.
 */
public class LvlCompare {
    public static void main(String[] args) throws Exception {
        LevelObjects.Lvl a = LevelObjects.readLvl(new File(args[0]));
        LevelObjects.Lvl b = LevelObjects.readLvl(new File(args[1]));
        System.out.println(String.format(Locale.ROOT, "original %s: %d objects, centre %.2f %.2f %.2f radius %.2f", args[0], a.objects.size(), a.cx, a.cy, a.cz, a.radius));
        System.out.println(String.format(Locale.ROOT, "rebuilt  %s: %d objects, centre %.2f %.2f %.2f radius %.2f", args[1], b.objects.size(), b.cx, b.cy, b.cz, b.radius));
        Map<Integer, LevelObjects.Placed> ma = index(a), mb = index(b);
        int same = 0, changed = 0, removed = 0, added = 0, boxed = 0, noBoxA = 0;
        for (LevelObjects.Placed p : a.objects) {
            if (p.box == null) noBoxA++;
            LevelObjects.Placed q = mb.get(p.guid);
            if (q == null) { removed++; if (removed <= 20) System.out.println("removed " + describe(p)); continue; }
            boolean t = p.x != q.x || p.y != q.y || p.z != q.z || p.rx != q.rx || p.ry != q.ry || p.rz != q.rz || p.typeId != q.typeId || p.flags != q.flags;
            boolean bx = !boxEq(p.box, q.box);
            if (t) { changed++; System.out.println("changed " + describe(p) + "\n     -> " + describe(q)); }
            else if (bx) { boxed++; if (boxed <= 20) System.out.println("box only " + describe(p) + "\n     -> " + describe(q)); }
            else same++;
        }
        for (LevelObjects.Placed q : b.objects) {
            if (!ma.containsKey(q.guid)) { added++; System.out.println("added   " + describe(q)); }
        }
        System.out.println(String.format(Locale.ROOT, "identical %d, changed %d, box-only %d, removed %d, added %d (original records without a tree box: %d)", same, changed, boxed, removed, added, noBoxA));
        for (int i = 2; i < args.length; i++) {
            int g = Integer.parseInt(args[i]);
            for (LevelObjects.Lvl l : new LevelObjects.Lvl[] { a, b })
                for (LevelObjects.Placed p : l.objects)
                    if (p.guid == g || (p.guid & 0xFFFFF) == g) System.out.println((l == a ? "orig    " : "rebuilt ") + describe(p));
        }
        System.exit(changed + removed);
    }

    static Map<Integer, LevelObjects.Placed> index(LevelObjects.Lvl l) {
        Map<Integer, LevelObjects.Placed> m = new HashMap<Integer, LevelObjects.Placed>();
        for (LevelObjects.Placed p : l.objects) m.put(p.guid, p);
        return m;
    }

    static boolean boxEq(float[] x, float[] y) {
        if (x == null || y == null) return x == y;
        for (int i = 0; i < 6; i++) if (Math.abs(x[i] - y[i]) > 1e-3f) return false;
        return true;
    }

    static String describe(LevelObjects.Placed p) {
        String box = p.box == null ? "no box" : String.format(Locale.ROOT, "box %.2f %.2f %.2f .. %.2f %.2f %.2f%s", p.box[0], p.box[1], p.box[2], p.box[3], p.box[4], p.box[5], p.single ? "" : " (shared leaf)");
        return String.format(Locale.ROOT, "guid %d (low %d) type %d flags %d pos %.3f %.3f %.3f rot %.4f %.4f %.4f %s", p.guid, p.guid & 0xFFFFF, p.typeId, p.flags, p.x, p.y, p.z, p.rx, p.ry, p.rz, box);
    }
}
