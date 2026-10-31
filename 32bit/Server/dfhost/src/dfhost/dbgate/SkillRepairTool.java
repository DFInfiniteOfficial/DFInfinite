package dfhost.dbgate;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [tester token client crash 2026-10-24, notes/tester_token.md 8] Owner tool: remove from an OFFLINE character every skill the CLIENT has
 * no definition for (xml-files/client/skill/<lower-case name>.xml), except the skills the character already had in a baseline record
 * (e.g. the DB backup taken before the max-out). The real client shuts down when it is told about a skill it has no file for.
 *
 * The skills live in the character record (54,M,0) {@code gf}: {@code kz} = ajb {aCq int[] skill types, aCr float[] levels}
 * (flp.e loads them at login). Same storage access and offline check as {@link InventoryWipeTool} (through the running dbgate).
 * <pre>
 * java -cp classes:jar dfhost.dbgate.SkillRepairTool &lt;M&gt; --gate 127.0.0.1:31104 --frontend-log &lt;frontend_host.log&gt;
 *      --skilltree &lt;xml-files/gamelogicinfo/skilltree.xml&gt; --client-skills &lt;xml-files/client/skill&gt;
 *      [--baseline &lt;objects.dat of a backup&gt;] [--dry-run] [--backup-dir d]
 * </pre>
 */
public final class SkillRepairTool {
    public static void main(String[] a) throws Exception {
        int m = Integer.parseInt(a[0]);
        String gate = null, fe = null, treeFile = null, clientDir = null, baseline = null, backupDir = ".";
        boolean dry = false;
        for (int i = 1; i < a.length; i++) {
            if (a[i].equals("--gate")) gate = a[++i];
            else if (a[i].equals("--frontend-log")) fe = a[++i];
            else if (a[i].equals("--skilltree")) treeFile = a[++i];
            else if (a[i].equals("--client-skills")) clientDir = a[++i];
            else if (a[i].equals("--baseline")) baseline = a[++i];
            else if (a[i].equals("--backup-dir")) backupDir = a[++i];
            else if (a[i].equals("--dry-run")) dry = true;
            else throw new IllegalArgumentException("unknown option " + a[i]);
        }
        InventoryWipeTool.table = ProxyTable.loadDefault();
        InventoryWipeTool.codec = new ProxyCodec(InventoryWipeTool.table);
        InventoryWipeTool.msgs = new Msgs(InventoryWipeTool.codec);
        ProxyCodec codec = InventoryWipeTool.codec;
        // skill type -> name
        Map<Integer, String> names = new HashMap<Integer, String>();
        String t = new String(InventoryWipeTool.readFile(new File(treeFile)), "UTF-8");
        Matcher mt = Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]+)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(t);
        while (mt.find()) names.put(Integer.parseInt(mt.group(2)), mt.group(1));
        Set<String> client = new HashSet<String>();
        File[] fs = new File(clientDir).listFiles();
        if (fs == null || fs.length < 100) throw new IllegalStateException("too few client skill files in " + clientDir);
        for (File f : fs) if (f.getName().toLowerCase().endsWith(".xml")) client.add(f.getName().substring(0, f.getName().length() - 4).toLowerCase());
        Set<Integer> base = new HashSet<Integer>();
        if (baseline != null) {
            ObjectStore bs = new ObjectStore(new File(baseline));
            byte[] b = bs.get(Guid.make(54, m, 0));
            bs.close();
            if (b == null) throw new IllegalStateException("no (54," + m + ",0) in the baseline " + baseline);
            Object bgf = codec.decodeNested(b);
            Object bk = InventoryWipeTool.get(bgf, "kz");
            int[] bt = bk == null ? new int[0] : (int[]) InventoryWipeTool.get(bk, "aCq");
            for (int x : bt) if (x != 0) base.add(x);
            System.out.println("baseline: " + base.size() + " skills in " + baseline);
        }
        InventoryWipeTool.Store st = new InventoryWipeTool.GateStore(gate);
        long key = Guid.make(54, m, 0);
        try {
            byte[] raw = st.read(key);
            if (raw == null) throw new IllegalStateException("no character (54," + m + ",0)");
            Object gf = codec.decodeNested(raw);
            Object kz = InventoryWipeTool.get(gf, "kz");
            int[] types = (int[]) InventoryWipeTool.get(kz, "aCq");
            float[] levels = (float[]) InventoryWipeTool.get(kz, "aCr");
            List<Integer> kt = new ArrayList<Integer>();
            List<Float> kl = new ArrayList<Float>();
            List<String> removed = new ArrayList<String>();
            int total = 0;
            for (int i = 0; i < types.length && types[i] != 0; i++) {
                total++;
                String n = names.get(types[i]);
                boolean ok = base.contains(types[i]) || (n != null && !n.toLowerCase().contains("test") && client.contains(n.toLowerCase()));
                if (ok) {
                    kt.add(types[i]);
                    kl.add(levels[i]);
                } else removed.add(n == null ? String.valueOf(types[i]) : n);
            }
            System.out.println("character " + m + ": " + total + " skills, keeping " + kt.size() + ", removing " + removed.size());
            StringBuilder sb = new StringBuilder();
            for (String s : removed) sb.append(sb.length() > 0 ? ", " : "").append(s);
            System.out.println("removing: " + sb);
            if (removed.isEmpty() || dry) {
                System.out.println(dry ? "dry run: nothing written" : "nothing to do");
                return;
            }
            String why = InventoryWipeTool.offlineProblem(fe, m);
            if (why != null) {
                System.out.println("REFUSED: " + why);
                System.exit(3);
            }
            int[] nt = new int[kt.size()];
            float[] nl = new float[kl.size()];
            for (int i = 0; i < nt.length; i++) {
                nt[i] = kt.get(i);
                nl[i] = kl.get(i);
            }
            InventoryWipeTool.set(kz, "aCq", nt);
            InventoryWipeTool.set(kz, "aCr", nl);
            byte[] out = codec.encodeNested(gf);
            codec.decodeNested(out);
            File bd = new File(backupDir, "skill_repair_backups");
            bd.mkdirs();
            File bk = new File(bd, "gf_" + m + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".bin");
            FileOutputStream fo = new FileOutputStream(bk);
            fo.write(raw);
            fo.close();
            System.out.println("backup of the old record: " + bk.getAbsolutePath() + " (" + raw.length + " bytes; InventoryWipeTool restore puts it back)");
            st.write(key, out);
            Object after = codec.decodeNested(st.read(key));
            int[] at = (int[]) InventoryWipeTool.get(InventoryWipeTool.get(after, "kz"), "aCq");
            System.out.println("written: the record now holds " + at.length + " skills; inventory / bank unchanged");
        } finally {
            st.close();
        }
    }
}
