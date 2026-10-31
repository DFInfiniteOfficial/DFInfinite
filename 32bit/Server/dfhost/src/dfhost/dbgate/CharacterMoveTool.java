package dfhost.dbgate;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;

import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import spenefett.util.SFVector3;

/**
 * [fall rescue 2026-10-23, notes/fall_rescue.md 9] Owner tool: show / move the saved position of an OFFLINE character
 * (e.g. one saved below the world, whose client then hangs on "loading zone").
 *
 * The position vectors live in the character's storage objects (54,M,0) {@code gf} and (50,M,0) {@code kro} (the PSO, whose
 * spawn record {@code kpe} holds the bindstone spot and the "teleport/logout" spot). {@code show} prints every SFVector3
 * found in both records with its field path. {@code move} replaces every vector within 1 m of --from (default: every
 * vector below y --below, default -2700) by the target x,y,z - the bindstone spot is never touched unless it matches.
 * CAUTION (live 2026-10-23): the GameLogic keeps EVERY character's PSO in memory from its start and writes it back on a
 * save-all / at the next save, so a write made while the GL runs is overwritten. Use it with the GL group stopped (dbgate
 * up), or rely on DfFallRescue's login check, which fixes a below-the-world spawn in the GL's memory.
 * Writes go through the running dbgate (513 storage write, like the GameLogic) after InventoryWipeTool's offline check;
 * each old record is saved first as {@code <backup-dir>/move_<cat>_<M>_<time>.bin}.
 * <pre>
 * java ... dfhost.dbgate.CharacterMoveTool show &lt;M&gt; --gate 127.0.0.1:31104
 * java ... dfhost.dbgate.CharacterMoveTool move &lt;M&gt; x,y,z --gate 127.0.0.1:31104 --frontend-log &lt;log&gt; [--from x,y,z | --below y] [--dry-run] [--backup-dir d]
 * java ... dfhost.dbgate.CharacterMoveTool restore &lt;M&gt; &lt;backup .bin&gt; --gate ... --frontend-log ...
 * </pre>
 */
public final class CharacterMoveTool {
    static final int[] CATS = { 54, 50 };

    public static void main(String[] a) throws Exception {
        if (a.length < 2) { usage(); return; }
        String cmd = a[0];
        int m = Integer.parseInt(a[1]);
        String gate = null, dir = null, feLog = null, backupDir = null, restoreFile = null;
        float[] to = null, from = null;
        float below = -2700f;
        boolean dry = false;
        int i = 2;
        if (cmd.equals("move")) to = vec(a[i++]);
        if (cmd.equals("restore")) restoreFile = a[i++];
        for (; i < a.length; i++) {
            if (a[i].equals("--gate")) gate = a[++i];
            else if (a[i].equals("--dir")) dir = a[++i];
            else if (a[i].equals("--frontend-log")) feLog = a[++i];
            else if (a[i].equals("--backup-dir")) backupDir = a[++i];
            else if (a[i].equals("--from")) from = vec(a[++i]);
            else if (a[i].equals("--below")) below = Float.parseFloat(a[++i]);
            else if (a[i].equals("--dry-run")) dry = true;
            else throw new IllegalArgumentException("unknown option " + a[i]);
        }
        if ((gate == null) == (dir == null)) throw new IllegalArgumentException("give exactly one of --gate host:port or --dir <dbgate dir>");
        InventoryWipeTool.table = ProxyTable.loadDefault();
        InventoryWipeTool.codec = new ProxyCodec(InventoryWipeTool.table);
        InventoryWipeTool.msgs = new Msgs(InventoryWipeTool.codec);
        ProxyCodec codec = InventoryWipeTool.codec;
        InventoryWipeTool.Store st = gate != null ? new InventoryWipeTool.GateStore(gate) : new InventoryWipeTool.FileStore(new File(dir, "storage/objects.dat"));
        try {
            if (cmd.equals("restore")) {
                byte[] raw = InventoryWipeTool.readFile(new File(restoreFile));
                String n = new File(restoreFile).getName();   // move_<cat>_<M>_<time>.bin
                String[] p = n.split("_");
                int cat = Integer.parseInt(p[1]);
                if (Integer.parseInt(p[2]) != m) throw new IllegalStateException("backup is for character " + p[2]);
                codec.decodeNested(raw);
                refuseIfOnline(gate, feLog, m);
                st.write(Guid.make(cat, m, 0), raw);
                System.out.println("restored (" + cat + "," + m + ",0) from " + restoreFile);
                return;
            }
            if (!cmd.equals("show") && !cmd.equals("move")) { usage(); return; }
            boolean any = false;
            List<Object[]> pending = new ArrayList<Object[]>();   // {cat, raw, obj, count}
            for (int cat : CATS) {
                long key = Guid.make(cat, m, 0);
                byte[] raw = st.read(key);
                if (raw == null) { System.out.println("(" + cat + "," + m + ",0): not in the storage"); continue; }
                Object o = codec.decodeNested(raw);
                List<String> found = new ArrayList<String>();
                int changed = walk(o, "(" + cat + "," + m + ",0)", found, new IdentityHashMap<Object, Boolean>(), cmd.equals("move") ? to : null, from, below, 0);
                for (String s : found) System.out.println(s);
                if (changed > 0) { any = true; pending.add(new Object[] { Integer.valueOf(cat), raw, o, Integer.valueOf(changed) }); }
            }
            if (cmd.equals("show")) return;
            if (!any) { System.out.println("nothing matches - nothing written"); return; }
            if (dry) { System.out.println("dry run: nothing written"); return; }
            refuseIfOnline(gate, feLog, m);
            File bd = new File(backupDir != null ? backupDir : (dir != null ? dir : "."), "character_move_backups");
            bd.mkdirs();
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
            for (Object[] p : pending) {
                int cat = ((Integer) p[0]).intValue();
                File bk = new File(bd, "move_" + cat + "_" + m + "_" + stamp + ".bin");
                FileOutputStream fo = new FileOutputStream(bk);
                fo.write((byte[]) p[1]);
                fo.close();
                byte[] out = codec.encodeNested(p[2]);
                codec.decodeNested(out);
                st.write(Guid.make(cat, m, 0), out);
                System.out.println("written (" + cat + "," + m + ",0): " + p[3] + " vector(s) moved; backup " + bk.getAbsolutePath());
            }
            System.out.println("after:");
            for (int cat : CATS) {
                byte[] raw = st.read(Guid.make(cat, m, 0));
                if (raw == null) continue;
                List<String> found = new ArrayList<String>();
                walk(codec.decodeNested(raw), "(" + cat + "," + m + ",0)", found, new IdentityHashMap<Object, Boolean>(), null, null, below, 0);
                for (String s : found) System.out.println(s);
            }
        } finally {
            st.close();
        }
    }

    static void refuseIfOnline(String gate, String feLog, int m) throws Exception {
        if (gate == null) return;
        String why = InventoryWipeTool.offlineProblem(feLog, m);
        if (why != null) {
            System.out.println("REFUSED: " + why);
            System.exit(3);
        }
    }

    static float[] vec(String s) {
        String[] p = s.split(",");
        return new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) };
    }

    /** Lists every SFVector3 under o; with to != null replaces the matching ones. Returns the number replaced. */
    static int walk(Object o, String path, List<String> out, IdentityHashMap<Object, Boolean> seen, float[] to, float[] from, float below, int depth) throws Exception {
        if (o == null || depth > 12 || seen.containsKey(o)) return 0;
        Class<?> c = o.getClass();
        if (c.isPrimitive() || o instanceof String || o instanceof Number || o instanceof Boolean || o instanceof Enum) return 0;
        seen.put(o, Boolean.TRUE);
        int n = 0;
        if (c.isArray()) {
            if (c.getComponentType().isPrimitive()) return 0;
            for (int i = 0; i < Array.getLength(o); i++) n += walk(Array.get(o, i), path + "[" + i + "]", out, seen, to, from, below, depth + 1);
            return n;
        }
        if (c.getName().startsWith("java.")) return 0;
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(o);
                if (v instanceof SFVector3) {
                    SFVector3 p = (SFVector3) v;
                    boolean match = from != null ? Math.abs(p.x - from[0]) < 1 && Math.abs(p.y - from[1]) < 1 && Math.abs(p.z - from[2]) < 1 : p.y < below;
                    String line = String.format(java.util.Locale.ROOT, "   %s.%s (%s) = [%.2f, %.2f, %.2f]%s", path, f.getName(), k.getName(), p.x, p.y, p.z, match ? "  <- MATCH" : "");
                    if (to != null && match) {
                        f.set(o, new SFVector3(to[0], to[1], to[2]));
                        line += String.format(java.util.Locale.ROOT, " -> [%.2f, %.2f, %.2f]", to[0], to[1], to[2]);
                        n++;
                    }
                    out.add(line);
                } else if (v != null && !(v instanceof String) && !v.getClass().isPrimitive() && !(v instanceof Number) && !(v instanceof Boolean)) {
                    n += walk(v, path + "." + f.getName(), out, seen, to, from, below, depth + 1);
                }
            }
        }
        return n;
    }

    static void usage() {
        System.out.println("usage: CharacterMoveTool show <M> | move <M> x,y,z [--from x,y,z | --below y] [--dry-run] | restore <M> <file>"
                + "  (--gate host:port --frontend-log <file> | --dir <dbgate dir, dbgate STOPPED>) [--backup-dir d]");
    }
}
