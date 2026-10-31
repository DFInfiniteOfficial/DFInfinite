// Settings persistence tests (Source/notes/settings_persistence.md): DfPrefsIO / DfPrefsSave / fbp / enq headless, with
// the native config store replaced by a folder that behaves like the native writer (fopen "wb" = truncate in place).
//   bash Source/tools/prefs_test.sh [classes dir]      (default: the installed Source/override_ui)
// Reads copies of real settings files when present (%APPDATA%\Darkfall\Character\1\50000), never writes there.
import java.io.*;
import java.util.*;

public class PrefsTest {
    static int fails, checks;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) fails++;
        System.out.println((ok ? "  ok    " : "  FAIL  ") + what);
    }

    /** the native writer's behaviour: name with backslashes under root, "wb" truncate in place, empty -> null */
    static class DirStore implements DfPrefsIO.Store {
        final File root;
        final int chunk;
        final int sleepMs;
        int writes;

        DirStore(File root, int chunk, int sleepMs) {
            this.root = root;
            this.chunk = chunk;
            this.sleepMs = sleepMs;
        }

        File f(String name) {
            return new File(root, name.replace('\\', File.separatorChar));
        }

        public byte[] read(String name) {
            byte[] b = DfPrefsIO.readAll(f(name));
            return b == null || b.length == 0 ? null : b;
        }

        public boolean write(String name, byte[] data) {
            writes++;
            File t = f(name);
            t.getParentFile().mkdirs();
            try {
                FileOutputStream o = new FileOutputStream(t);   // truncates, like fopen "wb"
                try {
                    for (int i = 0; i < data.length; i += chunk) {
                        o.write(data, i, Math.min(chunk, data.length - i));
                        if (sleepMs > 0) {
                            o.flush();
                            Thread.sleep(sleepMs);
                        }
                    }
                } finally {
                    o.close();
                }
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    static final DfPrefsIO.Parser ENQ = new DfPrefsIO.Parser() {
        public Object parse(byte[] data) throws Exception {
            lkq t = new lkq();
            new enq().a(data, rootOf(data), t);
            return t;
        }
    };

    static String rootOf(byte[] data) {
        String s = new String(data, 0, Math.min(400, data.length));
        int i = s.indexOf("?>");
        int a = s.indexOf('<', i < 0 ? 0 : i + 2);
        int b = a < 0 ? -1 : s.indexOf('>', a);
        return a < 0 || b < 0 ? "X" : s.substring(a + 1, b).trim();
    }

    static byte[] doc(String root, String body) {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n<" + root + ">\n  <VersionInformation Incremental=\"0\" Major=\"0\" Minor=\"1\"/>\n"
            + body + "</" + root + ">\n").getBytes();
    }

    static byte[] v(int n) {
        StringBuffer b = new StringBuffer();
        b.append("  <Bars Value=\"" + n + "\"/>\n");
        for (int i = 0; i < 300; i++) b.append("  <Slot" + i + " Value=\"spell_" + (i * 7 + n) + "\"/>\n");
        return doc("GuiPersistence", b.toString());
    }

    static String bars(Object tree) {
        for (Object o : (List)tree) {
            lkq k = (lkq)o;
            if ("Bars".equals(k.bD)) return ((lkq)k.get(0)).bD;
        }
        return null;
    }

    static File fresh(String name) {
        File d = new File(System.getProperty("java.io.tmpdir"), "prefs_test_" + name);
        rm(d);
        d.mkdirs();
        return d;
    }

    static void rm(File f) {
        File[] l = f.listFiles();
        if (l != null) for (int i = 0; i < l.length; i++) rm(l[i]);
        f.delete();
    }

    static void use(DirStore s, String ns) throws Exception {
        DfPrefsIO.store = s;
        java.lang.reflect.Field f = DfPrefsIO.class.getDeclaredField("ns");
        f.setAccessible(true);
        f.set(null, ns);
    }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("child")) {
            child(a);
            return;
        }
        DfPrefsIO.buildId = "build-A";
        String N = "gui_persistence.xml";

        System.out.println("T1 write rotates the previous good file to .bak");
        DirStore s = new DirStore(fresh("t1"), 1 << 20, 0);
        use(s, "");
        check(DfPrefsIO.write(N, v(1)), "write v1");
        check(DfPrefsIO.write(N, v(2)), "write v2");
        check(Arrays.equals(s.read(N), v(2)) && Arrays.equals(s.read(N + ".bak"), v(1)), "main = v2, .bak = v1");
        int w = s.writes;
        check(DfPrefsIO.write(N, v(2)) && s.writes == w, "same content again: nothing written");
        DfPrefsIO.Loaded l = DfPrefsIO.load(N, ENQ);
        check(l != null && "2".equals(bars(l.tree)) && l.from.equals(N), "load = v2 from the main file");

        DfPrefsIO.write("dfother.txt", "a=1".getBytes());
        DfPrefsIO.write("dfother.txt", "a=2".getBytes());
        check("a=1".equals(new String(s.read("dfother.txt.bak"))), "a non-XML file is rotated to .bak as well");

        System.out.println("T2 a torn main file (crash mid-write): load uses .bak, keeps the torn file, writes nothing over it");
        byte[] torn = Arrays.copyOf(v(3), v(3).length / 2);
        s.write(N, torn);
        w = s.writes;
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "1".equals(bars(l.tree)) && l.from.equals(N + ".bak"), "load = v1 from .bak (" + (l == null ? null : l.from) + ")");
        check(Arrays.equals(s.read(N), torn), "the torn main file is untouched (the jar wrote an empty file here)");
        check(Arrays.equals(s.read(N + ".corrupt"), torn) && s.writes == w + 1, "kept as .corrupt (the only write)");
        check(DfPrefsIO.write(N, v(4)), "next save v4");
        check(Arrays.equals(s.read(N), v(4)) && Arrays.equals(s.read(N + ".bak"), v(1)), "main = v4, .bak still v1 (a torn file is never rotated)");

        System.out.println("T3 an empty stub main file (what the jar left after a failed load): the backup with content wins");
        s.write(N, doc("GuiPersistence", ""));
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "1".equals(bars(l.tree)), "load = v1 from .bak, not the stub");
        s.write(N + ".bak", doc("GuiPersistence", ""));
        s.write(N + ".pre-update.bak", doc("GuiPersistence", ""));
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && ((List)l.tree).isEmpty(), "only stubs: the stub is used (a genuinely empty file)");
        s.write(N, new byte[0]);
        new File(s.root, N + ".bak").delete();
        new File(s.root, N + ".pre-update.bak").delete();
        check(DfPrefsIO.load(N, ENQ) == null, "nothing readable: null (fbp then starts from the defaults, as the jar did)");

        System.out.println("T4 the action bar's _backup.xml is the last fallback");
        s.write("gui_persistence_backup.xml", v(9));
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "9".equals(bars(l.tree)), "load = gui_persistence_backup.xml");

        System.out.println("T5 per server: two servers' character 50000 no longer share one file");
        check(DfPrefsIO.namespaceFor(null, "C:\\Users\\p\\AppData\\Local\\DarkfallInfinite\\Library\\servers\\203.0.113.10_21000\\game")
            .equals("srv-203.0.113.10_21000\\"), "play folder -> srv-203.0.113.10_21000\\");
        check(DfPrefsIO.namespaceFor(null, "D:\\ProjectDFInfinite\\32bit\\Client\\Game").equals(""), "dev tree / zip install -> no sub folder");
        check(DfPrefsIO.namespaceFor("My Server:1", "x").equals("srv-my_server_1\\"), "-Ddfi.prefsNamespace is sanitised");
        s = new DirStore(fresh("t5"), 1 << 20, 0);
        use(s, "");
        s.write(N, v(10));                                   // settings from before this version (shared)
        use(s, "srv-a\\");
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "10".equals(bars(l.tree)) && l.from.equals(N), "server A, first visit: the shared file");
        check(DfPrefsIO.write(N, v(11)), "server A saves v11");
        check(Arrays.equals(s.read("srv-a\\" + N), v(11)) && Arrays.equals(s.read(N), v(11)), "srv-a\\ and the shared copy = v11");
        use(s, "srv-b\\");
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "11".equals(bars(l.tree)), "server B, first visit: seeded from the shared copy");
        check(DfPrefsIO.write(N, v(20)), "server B saves its own v20");
        use(s, "srv-a\\");
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "11".equals(bars(l.tree)) && l.from.equals("srv-a\\" + N), "server A again: its own v11, not B's v20");

        System.out.println("T6 the first save by a new client build keeps the old file as .pre-update.bak");
        s = new DirStore(fresh("t6"), 1 << 20, 0);
        use(s, "");
        DfPrefsIO.buildId = "build-A";
        DfPrefsIO.load(N, ENQ);
        DfPrefsIO.write(N, v(30));
        DfPrefsIO.write(N, v(31));
        check(s.read(N + ".pre-update.bak") == null, "no previous file: no copy");
        DfPrefsIO.load(N, ENQ);
        DfPrefsIO.write(N, v(32));
        check(s.read(N + ".pre-update.bak") == null, "same build next session: no copy");
        DfPrefsIO.buildId = "build-B";
        DfPrefsIO.load(N, ENQ);
        DfPrefsIO.write(N, v(33));
        DfPrefsIO.write(N, v(34));
        check(Arrays.equals(s.read(N + ".pre-update.bak"), v(32)), "new build: v32 (as the old build left it) kept");
        s.write(N, Arrays.copyOf(v(34), 100));
        new File(s.root, N + ".bak").delete();
        l = DfPrefsIO.load(N, ENQ);
        check(l != null && "32".equals(bars(l.tree)), "torn main + no .bak: the pre-update copy is used");
        DfPrefsIO.buildId = "build-A";

        System.out.println("T7 a real process killed while saving (the native writer's truncate-in-place, slowed down)");
        realKill();

        System.out.println("T8 the game's own trees: enq <-> fbp writer round trip, the autosave hash");
        roundTrip();

        System.out.println("T9 plain files: writeFile (temp + rename, .bak) / readFile");
        File d = fresh("t9");
        File pf = new File(d, "dfadmin_prefs.txt");
        check(DfPrefsIO.writeFile(pf, "one".getBytes()) && DfPrefsIO.writeFile(pf, "two".getBytes()), "two writes");
        check("two".equals(new String(DfPrefsIO.readFile(pf))) && "one".equals(new String(DfPrefsIO.readAll(new File(d, "dfadmin_prefs.txt.bak")))), "file = two, .bak = one");
        pf.delete();
        check("one".equals(new String(DfPrefsIO.readFile(pf))), "file missing (crash between the renames): .bak read");

        System.out.println(fails == 0 ? "ALL " + checks + " CHECKS PASSED" : fails + " of " + checks + " CHECKS FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------------------------------- T7
    static void child(String[] a) throws Exception {
        DirStore s = new DirStore(new File(a[1]), 256, 1);
        use(s, a[2]);
        DfPrefsIO.buildId = "build-A";
        System.out.println("ready");
        System.out.flush();
        for (int i = 0; ; i++) DfPrefsIO.write("gui_persistence.xml", v(100 + i));
    }

    static void realKill() throws Exception {
        File dir = fresh("t7");
        DirStore seed = new DirStore(dir, 1 << 20, 0);       // an existing player: complete files from an earlier session
        seed.write("gui_persistence.xml", v(100));
        seed.write("srv-x\\gui_persistence.xml", v(100));
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        String cp = System.getProperty("java.class.path");
        Random r = new Random(7);
        int runs = 25, ok = 0, fromBak = 0, tornSeen = 0;
        for (int run = 0; run < runs; run++) {
            Process p = new ProcessBuilder(new String[] {java, "-cp", cp, "PrefsTest", "child", dir.getPath(), run % 2 == 0 ? "" : "srv-x\\"})
                .redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            br.readLine();
            Thread.sleep(150 + r.nextInt(900));
            p.destroy();                                      // TerminateProcess on Windows: no shutdown, no finally
            p.waitFor();
            DirStore s = new DirStore(dir, 1 << 20, 0);
            use(s, run % 2 == 0 ? "" : "srv-x\\");
            String main = (run % 2 == 0 ? "" : "srv-x\\") + "gui_persistence.xml";
            byte[] m = s.read(main);
            if (m != null && !DfPrefsIO.wellFormed(m)) tornSeen++;
            DfPrefsIO.Loaded l = DfPrefsIO.load("gui_persistence.xml", ENQ);
            if (l != null && bars(l.tree) != null && Integer.parseInt(bars(l.tree)) >= 100) ok++;
            if (l != null && !l.from.equals(main)) fromBak++;
        }
        check(ok == runs, "every kill: a complete file loaded (" + ok + "/" + runs + "; main torn " + tornSeen + "x, loaded from a backup " + fromBak + "x)");
        check(tornSeen > 0, "the kills did hit mid-write (the case the jar lost every setting in)");
    }

    // ------------------------------------------------------------------------------------------- T8
    static void roundTrip() throws Exception {
        File real = new File(System.getenv("APPDATA"), "Darkfall\\Character\\1\\50000");
        String[][] files = {{"gui_persistence.xml", "GuiPersistence"}, {"gui_manager_persistence.xml", "GuiManagerPersistence"},
            {"input_persistence.xml", "InputPersistence"}};
        DirStore s = new DirStore(fresh("t8"), 1 << 20, 0);
        use(s, "");
        int done = 0;
        for (int i = 0; i < files.length; i++) {
            byte[] b = DfPrefsIO.readAll(new File(real, files[i][0]));
            if (b == null) continue;
            s.write(files[i][0], b);                         // a COPY in the test folder
            DfPrefsIO.Loaded l = DfPrefsIO.load(files[i][0], ENQ);
            check(l != null && !((List)l.tree).isEmpty(), files[i][0] + ": enq parses the real file (" + b.length + " bytes)");
            long h = DfPrefsSave.hash((lkq)l.tree);
            long t0 = System.nanoTime();
            for (int k = 0; k < 20; k++) DfPrefsSave.hash((lkq)l.tree);
            long t1 = System.nanoTime();
            for (int k = 0; k < 5; k++) fbp.dfWrite((lkq)l.tree, files[i][0], files[i][1]);
            long t2 = System.nanoTime();
            System.out.println("  info  " + files[i][0] + ": autosave hash " + (t1 - t0) / 20000 + " us, unchanged save (serialise + compare) "
                + (t2 - t1) / 5000 + " us");
            check(fbp.dfWrite((lkq)l.tree, files[i][0], files[i][1]), files[i][0] + ": the fbp writer saves it through DfPrefsIO");
            DfPrefsIO.Loaded l2 = DfPrefsIO.load(files[i][0], ENQ);
            check(l2 != null && DfPrefsSave.hash((lkq)l2.tree) == h, files[i][0] + ": re-read tree identical (hash), " + s.read(files[i][0]).length + " bytes");
            check(Arrays.equals(s.read(files[i][0]), b), files[i][0] + ": the writer's bytes equal the client's own file (nothing rewritten)");
            lkq changed = (lkq)DfPrefsIO.load(files[i][0], ENQ).tree;
            lkq probe = new lkq("DfProbe");
            probe.add(new lkq("1"));
            changed.add(probe);
            check(fbp.dfWrite(changed, files[i][0], files[i][1]) && Arrays.equals(s.read(files[i][0] + ".bak"), b),
                files[i][0] + ": a changed tree is written, the previous file is in .bak");
            byte[] t = Arrays.copyOf(b, b.length * 2 / 3);
            check(!DfPrefsIO.wellFormed(t), files[i][0] + ": a 2/3 truncated copy is detected as torn");
            done++;
            if (i == 0) {
                lkq tree = (lkq)l.tree;
                lkq hist = find(find(tree, "Chat"), "History");
                if (hist != null) {
                    hist.add(new lkq("Line9999"));
                    check(DfPrefsSave.hash(tree) == h, "gui_persistence: a new chat line does not change the autosave hash");
                }
                lkq dl = find(tree, "DfLayout");
                if (dl != null) {
                    dl.add(new lkq("Probe"));
                    check(DfPrefsSave.hash(tree) != h, "gui_persistence: a settings change does");
                }
            }
        }
        if (done == 0) System.out.println("  (no real settings files on this machine: T8 skipped)");
    }

    static lkq find(lkq t, String name) {
        if (t == null) return null;
        for (Object o : t) if (name.equals(((lkq)o).bD)) return (lkq)o;
        return null;
    }
}
