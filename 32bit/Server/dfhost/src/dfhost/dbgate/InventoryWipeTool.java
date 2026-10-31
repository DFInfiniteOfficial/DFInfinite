package dfhost.dbgate;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.cluster.NodeLink;
import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [inventory clear 2026-10-22, notes/inventory_clear_fix.md] Owner tool: list / wipe the inventory of an OFFLINE character.
 *
 * A character's items live in ONE storage object, (54,M,0) {@code gf}: {@code kA} = the inventory tree (root_container ->
 * enchantment_container, paperdoll_container (equipped items), then the backpack items), {@code kB} = the bank tree. The
 * GameLogic reads it at login (gui, LOAD_SINGLE_OBJECT) and writes it only while the character is logged in or logging out
 * (jsf), so an offline character's {@code gf} in the storage is the truth and can be edited.
 *
 * <pre>
 * java -cp classes:xstream:test1048.jar dfhost.dbgate.InventoryWipeTool list &lt;M&gt; --gate 127.0.0.1:31104
 * java ... InventoryWipeTool wipe &lt;M&gt; backpack|all|under:&lt;resource&gt; --gate 127.0.0.1:31104 --frontend-log &lt;frontend_host.log&gt;
 *          [--keep-starting-gear yes|no] [--bank] [--dry-run] [--backup-dir &lt;dir&gt;]
 * java ... InventoryWipeTool restore &lt;M&gt; &lt;backup .bin&gt; --gate ... --frontend-log ...
 * (instead of --gate: --dir &lt;dbgate dir&gt; edits storage/objects.dat directly - ONLY while that dbgate is stopped)
 * </pre>
 * <ul>
 * <li>{@code --gate}: through the running dbgate, with the same 513 storage read / write a GameLogic sends (the gate journals
 *     and flushes it, single writer, nothing is touched by hand).</li>
 * <li>Offline check (gate mode, not skippable): the Frontend log must be live (a "frontend report" line under 3 minutes old),
 *     the character must have no open session there (its last "client nodeN (... M=&lt;M&gt; ...) SETUP_SENT" is followed by a
 *     "gone after" line) and that session must have ended at least 90 s ago (the GameLogic keeps a dropped character 40 s and
 *     then writes its logout save), and the Frontend must have been up for 90 s.</li>
 * <li>{@code backpack}: every item at the top of the backpack (and what is inside containers there). {@code all}: backpack +
 *     equipped items (paperdoll container) [+ bank with {@code --bank}]. {@code under:<resource>}: every item, anywhere in the
 *     inventory [and bank with --bank], whose resource is &lt;resource&gt; or below it in the resource tree (e.g. under:r_Arrows).</li>
 * <li>{@code --keep-starting-gear yes} (default) keeps what the in-game GM clear keeps: r_Default* weapons, natural weapons /
 *     ammo, quest items, trade-route items, r_Clan Shard Active. Developer items (r_Arrow AntiTank) are always removable.</li>
 * <li>Before writing, the original record is saved as {@code <backup-dir>/gf_<M>_<time>.bin} ({@code restore} puts it back).</li>
 * </ul>
 */
public final class InventoryWipeTool {
    static final int P_BRO = 493, P_ISQ = 494, P_CKF = 498, P_GKS = 499;
    static final long TOOL_SRC = Guid.make(990, 8, 1), STORAGE = Guid.make(103, 1800, 1);
    static final String[] KEEP_ROOTS = { "r_Default Axes", "r_Default Bows", "r_Default Clubs", "r_Default Greataxes", "r_Default Greatclubs",
        "r_Default Greatswords", "r_Default Knives Parent", "r_Default Magic Staffs", "r_Default Polearms", "r_Default Swords",
        "r_Natural Weapons", "r_Natural Ammo", "r_Quest Items", "r_Traderoute Items", "r_Clan Shard Active" };

    static ProxyTable table;
    static ProxyCodec codec;
    static Msgs msgs;
    static final Map<String, Integer> ids = new HashMap<String, Integer>();
    static final Map<Integer, Integer> parent = new HashMap<Integer, Integer>();

    public static void main(String[] a) throws Exception {
        if (a.length < 2) {
            usage();
            return;
        }
        String cmd = a[0];
        int m = Integer.parseInt(a[1]);
        String what = null, gate = null, dir = null, feLog = null, tree = null, backupDir = null, restoreFile = null;
        boolean keepStart = true, bank = false, dry = false;
        int i = 2;
        if (cmd.equals("wipe")) what = a[i++];
        if (cmd.equals("restore")) restoreFile = a[i++];
        for (; i < a.length; i++) {
            if (a[i].equals("--gate")) gate = a[++i];
            else if (a[i].equals("--dir")) dir = a[++i];
            else if (a[i].equals("--frontend-log")) feLog = a[++i];
            else if (a[i].equals("--tree")) tree = a[++i];
            else if (a[i].equals("--backup-dir")) backupDir = a[++i];
            else if (a[i].equals("--keep-starting-gear")) keepStart = !a[++i].equalsIgnoreCase("no");
            else if (a[i].equals("--bank")) bank = true;
            else if (a[i].equals("--dry-run")) dry = true;
            else throw new IllegalArgumentException("unknown option " + a[i]);
        }
        if ((gate == null) == (dir == null)) throw new IllegalArgumentException("give exactly one of --gate host:port or --dir <dbgate dir>");
        table = ProxyTable.loadDefault();
        codec = new ProxyCodec(table);
        msgs = new Msgs(codec);
        Store st = gate != null ? new GateStore(gate) : new FileStore(new File(dir, "storage/objects.dat"));
        long key = Guid.make(54, m, 0);
        try {
            byte[] raw = st.read(key);
            if (raw == null) {
                System.out.println("no character object (54," + m + ",0) in the storage");
                return;
            }
            Object gf = codec.decodeNested(raw);
            if (cmd.equals("list")) {
                System.out.println("(54," + m + ",0) " + gf);
                summary("inventory", get(gf, "kA"));
                summary("bank", get(gf, "kB"));
                return;
            }
            boolean write = cmd.equals("wipe") || cmd.equals("restore");
            if (!write) {
                usage();
                return;
            }
            if (!dry) {
                if (gate != null) {
                    String why = offlineProblem(feLog, m);
                    if (why != null) {
                        System.out.println("REFUSED: " + why);
                        System.exit(3);
                    }
                }
            }
            byte[] out;
            if (cmd.equals("restore")) {
                out = readFile(new File(restoreFile));
                Object back = codec.decodeNested(out);
                if (((Number) get(back, "M")).intValue() != m) throw new IllegalStateException("backup is for character " + get(back, "M"));
                System.out.println("restoring " + restoreFile + ": " + back);
            } else {
                loadTree(tree);
                Rule r = new Rule(what, keepStart);
                List<String> removed = new ArrayList<String>();
                Object kA = get(gf, "kA");
                if (kA != null) prune(kA, r, removed, 0);
                if (bank && get(gf, "kB") != null) prune(get(gf, "kB"), r.forBank(), removed, 0);
                Map<String, int[]> n = new TreeMap<String, int[]>();
                for (String s : removed) {
                    int[] v = n.get(s);
                    if (v == null) n.put(s, v = new int[1]);
                    v[0]++;
                }
                System.out.println("character " + m + ": " + removed.size() + " item(s) to remove (" + what + (bank ? " + bank" : "")
                        + ", keep starting gear " + keepStart + "):");
                for (Map.Entry<String, int[]> e : n.entrySet()) System.out.println("   " + e.getKey() + ": " + e.getValue()[0]);
                if (removed.isEmpty()) {
                    System.out.println("nothing to do");
                    return;
                }
                out = codec.encodeNested(gf);
                codec.decodeNested(out); // must decode again
                if (dry) {
                    System.out.println("dry run: nothing written (" + raw.length + " -> " + out.length + " bytes)");
                    return;
                }
            }
            File bd = new File(backupDir != null ? backupDir : (dir != null ? dir : "."), "inventory_wipe_backups");
            bd.mkdirs();
            File bk = new File(bd, "gf_" + m + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".bin");
            FileOutputStream fo = new FileOutputStream(bk);
            fo.write(raw);
            fo.close();
            System.out.println("backup of the old record: " + bk.getAbsolutePath() + " (" + raw.length + " bytes)");
            st.write(key, out);
            byte[] check = st.read(key);
            Object after = codec.decodeNested(check);
            System.out.println("written (54," + m + ",0): " + after);
            summary("inventory now", get(after, "kA"));
        } finally {
            st.close();
        }
    }

    static void usage() {
        System.out.println("usage: InventoryWipeTool list <M> | wipe <M> backpack|all|under:<resource> | restore <M> <file>"
                + "  (--gate host:port --frontend-log <file> | --dir <dbgate dir, dbgate STOPPED>) [--keep-starting-gear yes|no] [--bank] [--dry-run] [--backup-dir d]");
    }

    // ------------------------------------------------------------------ the rule

    static final class Rule {
        final String mode;
        final int under;
        final boolean keepStart;
        final boolean bankTree;

        Rule(String what, boolean keepStart) {
            this(what, keepStart, false);
        }

        private Rule(String what, boolean keepStart, boolean bankTree) {
            this.keepStart = keepStart;
            this.bankTree = bankTree;
            if (what.startsWith("under:")) {
                mode = "under";
                Integer id = ids.get(what.substring(6).trim().toLowerCase());
                if (id == null) throw new IllegalArgumentException("resource not in the resource tree: " + what.substring(6));
                under = id;
            } else if (what.equals("backpack") || what.equals("all")) {
                mode = what;
                under = 0;
            } else {
                throw new IllegalArgumentException("wipe what? backpack | all | under:<resource>");
            }
        }

        Rule forBank() {
            return new Rule(mode.equals("under") ? "under:" + nameOf(under) : "all", keepStart, true);
        }

        /** depth 0 = root container; its children are the containers and the top backpack items. */
        boolean remove(String name, int depth, String topContainer) {
            Integer id = name == null ? null : ids.get(name.toLowerCase());
            if (keepStart && id != null && kept(id)) return false;
            if (mode.equals("under")) return id != null && below(id, under);
            if (bankTree) return true;
            if ("enchantment_container".equals(topContainer)) return false;
            if ("paperdoll_container".equals(topContainer)) return mode.equals("all");
            return true;
        }
    }

    static boolean kept(int id) {
        for (String k : KEEP_ROOTS) {
            Integer r = ids.get(k.toLowerCase());
            if (r != null && below(id, r)) return true;
        }
        return false;
    }

    static boolean below(int id, int root) {
        for (Integer x = id; x != null; x = parent.get(x)) if (x == root) return true;
        return false;
    }

    static String nameOf(int id) {
        for (Map.Entry<String, Integer> e : ids.entrySet()) if (e.getValue() == id) return e.getKey();
        return String.valueOf(id);
    }

    /** Removes matching items below node (a container). Returns nothing; collects the names of removed items (and their contents). */
    static void prune(Object node, Rule r, List<String> removed, int depth) throws Exception {
        prune(node, r, removed, depth, null);
    }

    static void prune(Object node, Rule r, List<String> removed, int depth, String top) throws Exception {
        Object ch = get(node, "lAa");
        if (ch == null) return;
        int n = Array.getLength(ch);
        List<Object> keep = new ArrayList<Object>();
        for (int i = 0; i < n; i++) {
            Object c = Array.get(ch, i);
            if (c == null) continue;
            String name = (String) get(c, "lzY");
            boolean isTopContainer = depth == 0 && ("enchantment_container".equals(name) || "paperdoll_container".equals(name));
            if (isTopContainer) {
                prune(c, r, removed, depth + 1, name);
                keep.add(c);
                continue;
            }
            if (r.remove(name, depth, top)) {
                count(c, removed);
            } else {
                prune(c, r, removed, depth + 1, top);
                keep.add(c);
            }
        }
        if (keep.size() != n) {
            Object arr = Array.newInstance(ch.getClass().getComponentType(), keep.size());
            for (int i = 0; i < keep.size(); i++) Array.set(arr, i, keep.get(i));
            set(node, "lAa", arr);
        }
    }

    static void count(Object node, List<String> removed) throws Exception {
        removed.add(String.valueOf(get(node, "lzY")));
        Object ch = get(node, "lAa");
        if (ch != null) for (int i = 0; i < Array.getLength(ch); i++) if (Array.get(ch, i) != null) count(Array.get(ch, i), removed);
    }

    static void summary(String what, Object root) throws Exception {
        if (root == null) {
            System.out.println(what + ": (none)");
            return;
        }
        Map<String, long[]> n = new TreeMap<String, long[]>();
        walk(root, "", n);
        System.out.println(what + ":");
        for (Map.Entry<String, long[]> e : n.entrySet())
            System.out.println("   " + e.getKey() + ": " + e.getValue()[0] + " item(s), quantity " + e.getValue()[1]);
    }

    static void walk(Object node, String where, Map<String, long[]> n) throws Exception {
        Object ch = get(node, "lAa");
        if (ch == null) return;
        for (int i = 0; i < Array.getLength(ch); i++) {
            Object c = Array.get(ch, i);
            if (c == null) continue;
            String name = String.valueOf(get(c, "lzY"));
            if (name.endsWith("_container") && where.length() == 0) {
                walk(c, "[" + name.replace("_container", "") + "] ", n);
                continue;
            }
            String k = where + name;
            long[] v = n.get(k);
            if (v == null) n.put(k, v = new long[2]);
            v[0]++;
            v[1] += ((Number) get(c, "jW")).longValue();
            walk(c, where, n);
        }
    }

    // ------------------------------------------------------------------ the offline check

    static final Pattern SETUP = Pattern.compile("client node(\\d+) \\('[^']*' gP=\\d+ M=(\\d+) S=\\d+ SETUP_SENT\\)");
    static final Pattern GONE = Pattern.compile("client node(\\d+) \\('[^']*' gP=\\d+ M=(\\d+) S=\\d+ \\w+\\) gone after");

    static String offlineProblem(String feLog, int m) throws Exception {
        if (feLog == null) return "gate mode needs --frontend-log <the live Frontend log> to prove the character is offline";
        File f = new File(feLog);
        if (!f.isFile()) return "no Frontend log " + feLog;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS");
        long now = System.currentTimeMillis(), first = -1, lastReport = -1, lastGone = -1;
        Map<Integer, Boolean> open = new HashMap<Integer, Boolean>();
        BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "ISO-8859-1"));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.length() < 23 || line.charAt(4) != '-') continue;
                long t;
                try {
                    t = fmt.parse(line.substring(0, 23)).getTime();
                } catch (Exception e) {
                    continue;
                }
                if (first < 0) first = t;
                if (line.contains("[fe] frontend report:")) lastReport = t;
                if (!line.contains("[fe] client node")) continue;
                Matcher s = SETUP.matcher(line);
                if (s.find() && Integer.parseInt(s.group(2)) == m) open.put(Integer.parseInt(s.group(1)), Boolean.TRUE);
                Matcher g = GONE.matcher(line);
                if (g.find() && Integer.parseInt(g.group(2)) == m) {
                    open.remove(Integer.parseInt(g.group(1)));
                    lastGone = t;
                }
            }
        } finally {
            in.close();
        }
        if (lastReport < 0 || now - lastReport > 180000) return "the Frontend log has no 'frontend report' line in the last 3 minutes - is it the live log of a running Frontend?";
        if (now - first < 90000) return "the Frontend started less than 90 s ago - wait";
        if (!open.isEmpty()) return "character " + m + " has an open session on the Frontend (client node(s) " + open.keySet() + ") - it is online";
        if (lastGone > 0 && now - lastGone < 90000) return "character " + m + " left " + (now - lastGone) / 1000 + " s ago - wait 90 s for the logout save";
        return null;
    }

    // ------------------------------------------------------------------ resource tree

    static void loadTree(String path) throws Exception {
        File f = null;
        List<String> tries = new ArrayList<String>();
        if (path != null) tries.add(path);
        String root = System.getProperty("dfhost.dataRoot");
        if (root != null) tries.add(root + "/xml-files/gamelogicinfo/resourcetree.xml");
        tries.add("/opt/dfi/data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml");
        tries.add(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml"));
        for (String t : tries) if (new File(t).isFile()) { f = new File(t); break; }
        if (f == null) throw new IllegalStateException("resourcetree.xml not found (use --tree)");
        String s = new String(readFile(f), "UTF-8");
        Matcher mt = Pattern.compile("<SFListItem>|</SFListItem>|<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(s);
        List<Integer> stack = new ArrayList<Integer>();
        boolean named = false;
        while (mt.find()) {
            String t = mt.group();
            if (t.equals("<SFListItem>")) {
                stack.add(null);
            } else if (t.equals("</SFListItem>")) {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1);
            } else if (!stack.isEmpty() && stack.get(stack.size() - 1) == null) {
                int id = Integer.parseInt(mt.group(2));
                stack.set(stack.size() - 1, id);
                ids.put(mt.group(1).toLowerCase(), id);
                for (int k = stack.size() - 2; k >= 0; k--) if (stack.get(k) != null) { parent.put(id, stack.get(k)); break; }
                named = true;
            }
        }
        if (!named) throw new IllegalStateException("no resources read from " + f);
    }

    // ------------------------------------------------------------------ storage access

    interface Store {
        byte[] read(long key) throws Exception;
        void write(long key, byte[] data) throws Exception;
        void close() throws Exception;
    }

    /** Edits the journal directly: only while that dbgate is not running (single writer). */
    static final class FileStore implements Store {
        final ObjectStore st;

        FileStore(File dat) throws Exception {
            if (!dat.isFile()) throw new IllegalArgumentException("no " + dat);
            System.out.println("direct journal mode on " + dat + " - the dbgate using it MUST be stopped");
            st = new ObjectStore(dat);
        }

        public byte[] read(long key) { return st.get(key); }
        public void write(long key, byte[] data) throws Exception { st.put(key, data); st.flush(); }
        public void close() throws Exception { st.close(); }
    }

    /** The running dbgate, through the 513 ckf / 514 gks storage ops a GameLogic uses (dbgate_impl.md 2). */
    static final class GateStore implements Store {
        final Socket so;
        final DataOutputStream out;
        final DataInputStream in;
        int ctx = 1;

        GateStore(String hostPort) throws Exception {
            int c = hostPort.lastIndexOf(':');
            so = new Socket();
            so.connect(new InetSocketAddress(hostPort.substring(0, c), Integer.parseInt(hostPort.substring(c + 1))), 5000);
            so.setSoTimeout(30000);
            out = new DataOutputStream(new BufferedOutputStream(so.getOutputStream(), 65536));
            in = new DataInputStream(new BufferedInputStream(so.getInputStream(), 65536));
        }

        Object op(long key, int type, byte[] data) throws Exception {
            Object bro = table.byId(P_BRO).newInstance();
            msgs.set(bro, "FO", type);
            msgs.set(bro, "bT", table.newGuid(key));
            if (data != null) msgs.set(bro, "cNM", codec.decodeNested(data));
            Object arr = Array.newInstance(bro.getClass(), 1);
            Array.set(arr, 0, bro);
            Object q = msgs.create(P_CKF, TOOL_SRC, STORAGE);
            int my = ctx++;
            msgs.set(q, "bxN", my);
            msgs.set(q, "dHo", arr);
            msgs.set(q, "awP", Boolean.TRUE);
            NodeLink.Frame f = msgs.toFrame(q);
            out.writeShort(f.proxyId);
            out.writeByte(f.flags);
            out.writeLong(f.src);
            out.writeLong(f.dst);
            out.writeInt(f.payload.length);
            out.write(f.payload);
            out.flush();
            while (true) {
                int pid = in.readUnsignedShort();
                in.readUnsignedByte();
                long src = in.readLong(), dst = in.readLong();
                int len = in.readInt();
                byte[] p = new byte[len];
                in.readFully(p);
                if (pid != P_GKS) continue;
                Object r = msgs.decode(pid, p, src, dst);
                if (msgs.getInt(r, "bxN") != my) continue;
                Object res = Array.get(msgs.get(r, "hqH"), 0);
                return res;
            }
        }

        public byte[] read(long key) throws Exception {
            Object res = op(key, 1, null);
            int cw = msgs.getInt(res, "cW");
            if (cw == 2) return null;
            if (cw != 0) throw new IllegalStateException("storage read failed, result " + cw);
            return codec.encodeNested(msgs.get(res, "cNM"));
        }

        public void write(long key, byte[] data) throws Exception {
            Object res = op(key, 2, data);
            int cw = msgs.getInt(res, "cW");
            if (cw != 0) throw new IllegalStateException("storage write failed, result " + cw);
        }

        public void close() throws Exception { so.close(); }
    }

    // ------------------------------------------------------------------ helpers

    static byte[] readFile(File f) throws Exception {
        RandomAccessFile r = new RandomAccessFile(f, "r");
        try {
            byte[] b = new byte[(int) r.length()];
            r.readFully(b);
            return b;
        } finally {
            r.close();
        }
    }

    static Field field(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                // superclass
            }
        }
        throw new IllegalArgumentException("no field " + name + " in " + c.getName());
    }

    static Object get(Object o, String name) throws Exception {
        return field(o.getClass(), name).get(o);
    }

    static void set(Object o, String name, Object v) throws Exception {
        field(o.getClass(), name).set(o, v);
    }
}
