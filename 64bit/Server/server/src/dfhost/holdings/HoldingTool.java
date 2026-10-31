package dfhost.holdings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.List;

import dfhost.dbgate.ObjectStore;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [holdings 2026-10-21, notes/holdings_impl.md] Offline tool for the clan city / hamlet storage objects (persistence
 * category CITY = 53, class {@code fdt} SFCityStorable: kb city GUID, abX owner clan GUID, abW owner clan name, eyG mayor,
 * fXT {@code euw} = the city plan with one {@code cak} per element: dvj resource name, dvo built level (-1 = not built),
 * dvp enabled, dvn health).
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.holdings.HoldingTool dump  &lt;dbgate dir&gt; [cityName]   (reads a COPY of storage/objects.dat)
 * java -cp classes;test1048.jar dfhost.holdings.HoldingTool purge &lt;dbgate dir&gt;              (deletes every category-53 object;
 *      the gld then re-distributes all cities from xml-files/zones/cities.xml to the GameLogic nodes at its next start)
 * java ... HoldingTool rehome &lt;dbgate dir&gt; [300[,301..]] [force]  (delete only the cities stored on a non-GameLogic node,
 *      e.g. the 49 that sit on stats node 102 since the first start; owned ones are kept unless force)
 * java ... HoldingTool reset &lt;dbgate dir&gt; &lt;city&gt;              (delete one city: back to unowned + unbuilt at the next gld start)
 * java ... HoldingTool give  &lt;dbgate dir&gt; &lt;city&gt; &lt;clan&gt;       (set the owner clan, by name from sql/clan_names.tsv)
 * </pre>
 * {@code purge}, {@code rehome}, {@code reset} and {@code give} write the dbgate journal directly: run them only while that dbgate is
 * stopped (and restart stats, GL, gld afterwards).
 */
public final class HoldingTool {
    public static final int CATEGORY_CITY = 53;

    public static void main(String[] a) throws Exception {
        if (a.length < 2) {
            System.out.println("usage: HoldingTool dump|purge|rehome|reset|give <dbgate dir> [city] [clan]");
            return;
        }
        File dat = new File(a[1], "storage/objects.dat");
        if (a[0].equals("purge")) {
            ObjectStore st = new ObjectStore(dat);
            int n = 0;
            for (Long g : st.range(key(CATEGORY_CITY, 0, 0), key(CATEGORY_CITY, 0xfffffff, 0xfffff))) {
                st.delete(g);
                n++;
            }
            st.close();
            System.out.println("purged " + n + " city storage object(s) from " + dat);
            return;
        }
        if (a[0].equals("rehome")) {
            // delete only the cities whose live object sits on a node that is not a GameLogic node (default: keep 300);
            // owned or built ones are kept unless 'force' is given, so a claim made on a GL city is never lost
            java.util.Set<Integer> gls = new java.util.HashSet<Integer>();
            for (String s : (a.length > 2 ? a[2] : "300").split(",")) gls.add(Integer.parseInt(s.trim()));
            boolean force = a.length > 3 && a[3].equals("force");
            ObjectStore st = new ObjectStore(dat);
            ProxyCodec codec = new ProxyCodec(ProxyTable.loadDefault());
            int n = 0, kept = 0;
            for (Long k : st.range(key(CATEGORY_CITY, 0, 0), key(CATEGORY_CITY, 0xfffffff, 0xfffff))) {
                Object fdt = codec.decodeNested(st.get(k));
                Object kb = get(fdt, "kb"), owner = get(fdt, "abX");
                String name = String.valueOf(get(get(fdt, "fXT"), "fG"));
                int node = kb == null ? -1 : ((spenefett.util.SFGUID) kb).getNodeID();
                if (gls.contains(node)) continue;
                boolean owned = owner != null && ((spenefett.util.SFGUID) owner).getGUID() != 0;
                if (owned && !force) {
                    System.out.println("KEPT " + name + " on node " + node + ": owned by '" + get(fdt, "abW") + "' (use force to move it anyway)");
                    kept++;
                    continue;
                }
                st.delete(k);
                n++;
                System.out.println("rehome " + name + " (was on node " + node + ")");
            }
            st.close();
            System.out.println("deleted " + n + " city storage object(s) living outside GameLogic nodes " + gls + ", kept " + kept
                    + "; the gld re-creates them on a GameLogic node at its next start");
            return;
        }
        if (a[0].equals("reset") || a[0].equals("give")) {
            if (a.length < 3 || (a[0].equals("give") && a.length < 4)) {
                System.out.println("usage: HoldingTool reset <dbgate dir> <city> | give <dbgate dir> <city> <clan name>");
                return;
            }
            ObjectStore st = new ObjectStore(dat);
            ProxyCodec codec = new ProxyCodec(ProxyTable.loadDefault());
            Long found = null;
            Object fdt = null;
            for (Long k : st.range(key(CATEGORY_CITY, 0, 0), key(CATEGORY_CITY, 0xfffffff, 0xfffff))) {
                Object o = codec.decodeNested(st.get(k));
                if (String.valueOf(get(get(o, "fXT"), "fG")).equalsIgnoreCase(a[2])) { found = k; fdt = o; }
            }
            if (found == null) { System.out.println("no stored city named '" + a[2] + "'"); st.close(); return; }
            if (a[0].equals("reset")) {
                st.delete(found);
                System.out.println("deleted the storage object of " + a[2] + " " + str(found)
                        + ": the gld re-creates it from its plan (unowned, nothing built) at its next start");
            } else {
                long clan = clanGuid(new File(a[1], "sql/clan_names.tsv"), a[3]);
                if (clan == 0) { System.out.println("no clan named '" + a[3] + "' in clan_names"); st.close(); return; }
                set(fdt, "abX", new spenefett.util.SFGUID(clan));
                set(fdt, "abW", a[3]);
                st.put(found, codec.encodeNested(fdt));
                System.out.println(a[2] + " now belongs to '" + a[3] + "' " + new spenefett.util.SFGUID(clan)
                        + " (the GL hands it to the clan when it loads the city)");
            }
            st.close();
            return;
        }
        File tmp = File.createTempFile("holdingdump", ".dat");
        copy(dat, tmp);
        ObjectStore st = new ObjectStore(tmp);
        ProxyCodec codec = new ProxyCodec(ProxyTable.loadDefault());
        String only = a.length > 2 ? a[2] : null;
        List<Long> keys = st.range(key(CATEGORY_CITY, 0, 0), key(CATEGORY_CITY, 0xfffffff, 0xfffff));
        int[] perNode = new int[65536];
        int owned = 0;
        for (Long k : keys) {
            Object fdt = codec.decodeNested(st.get(k));
            Object plan = get(fdt, "fXT");
            String name = String.valueOf(get(plan, "fG"));
            Object kb = get(fdt, "kb");
            Object owner = get(fdt, "abX");
            int node = kb == null ? -1 : ((spenefett.util.SFGUID) kb).getNodeID();
            if (node >= 0) perNode[node]++;
            boolean hasOwner = owner != null && ((spenefett.util.SFGUID) owner).getGUID() != 0;
            if (hasOwner) owned++;
            Object els = get(plan, "fCt");
            int n = els == null ? 0 : Array.getLength(els), built = 0;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < n; i++) {
                Object e = Array.get(els, i);
                int lvl = (Integer) get(e, "dvo");
                if (lvl >= 0) {
                    built++;
                    if (only != null) sb.append("\n      built ").append(get(e, "dvj")).append(" level ").append(lvl).append(" enabled ").append(get(e, "dvp")).append(" health ").append(get(e, "dvn"));
                }
            }
            if (only != null && !name.equalsIgnoreCase(only)) continue;
            System.out.println(String.format("%-20s key %s city %s type %s power %s owner %s '%s' elements %d built %d%s", name, str(k), kb,
                    get(plan, "iF"), get(plan, "WH"), owner, get(fdt, "abW"), n, built, sb));
        }
        StringBuilder nodes = new StringBuilder();
        for (int i = 0; i < perNode.length; i++) if (perNode[i] > 0) nodes.append(" node ").append(i).append("=").append(perNode[i]);
        System.out.println(keys.size() + " city storage objects;" + nodes + "; owned " + owned);
        st.close();
        tmp.delete();
    }

    static long key(int node, int os, int obj) {
        return ((long) (node & 0xffff) << 48) | ((long) (os & 0xfffffff) << 20) | (obj & 0xfffffL);
    }

    static String str(long g) {
        return "(" + ((g >>> 48) & 0xffff) + "," + ((g >>> 20) & 0xfffffff) + "," + (g & 0xfffff) + ")";
    }

    static void copy(File a, File b) throws Exception {
        FileInputStream in = new FileInputStream(a);
        FileOutputStream out = new FileOutputStream(b);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
            out.close();
        }
    }

    /** ClanGUID of a clan name from the dbgate's clan_names table file (GameID, WorldID, ClanGUID, ClanName). */
    static long clanGuid(File tsv, String name) throws Exception {
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(tsv), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#")) continue;
                String[] f = line.split("\t");
                if (f.length >= 4 && f[3].equalsIgnoreCase(name)) return Long.parseLong(f[2]);
            }
        } finally {
            r.close();
        }
        return 0;
    }

    static void set(Object o, String name, Object v) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                f.set(o, v);
                return;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    static Object get(Object o, String name) {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (Exception ignored) {
            }
        }
        return null;
    }
}
