import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Headless check of the UI-overhaul override tree (Source/override_ui) against the REAL jar, on the bundled JRE 1.6:
 *   java -cp "<override_ui>;Build/All/test1048.jar;<Bin jars>;<tools>/ui_sim" UiSim     (from 32bit/Client/Game, see ui_sim.sh)
 *
 * 1. links every installed class (Class.forName without initialisation + reflection over all members): every type in a
 *    field/method signature resolves against the real jar, and the class really comes from Source/override_ui;
 * 2. instantiates the toolkit theme agd (pure data: sprites, fonts, colours) and checks that EVERY sprite it declares
 *    (lzk / eig / lpy fields, also the inherited ones of kcc) exists under data/dev/dfdata/texture/dds with a DDS
 *    file at least as large as the declared sub-rectangle;
 * 3. scans the constant pools of the installed game classes (kns, bcs, egc, ... cannot be instantiated without the
 *    native GUI) for every "gui/..." string and checks the file exists (".dds" is appended for border sections);
 * 4. checks the generated DfUiTheme table against the files: every gui/dfui texture is DXT5, a multiple of 4, and at
 *    least the declared extent; and that the frame insets the toolkit computes from the pieces (iri.bIu..bIx) are
 *    unchanged for the standard frames (frame_fixed 8/20/8/14, captionless 8/10/8/10, narrow 4/16/4/4, control 2/2/2/2);
 * 5. fonts: every dhe the theme creates names the theme font; the game name constant is the rebrand.
 * Exit code 1 on any failure.
 */
public class UiSim {
    static int failures;
    static final String WS = workspaceRoot();
    static final String ROOT = WS + "/32bit/Client/Game";                 // game install root (data, Build)
    static final String UI = WS + "/32bit/Client/Source/override_ui";     // old Source/override_ui
    static final String TOOLS = WS + "/32bit/Server/tools";               // old Source/tools
    /** Workspace root: -Ddfi.root=<dir>, else the first folder at or above the working folder that holds dfi_layout.tsv. */
    static String workspaceRoot() {
        String p = System.getProperty("dfi.root");
        if (p != null && p.length() > 0) return p.replace('\\', '/');
        for (java.io.File d = new java.io.File("").getAbsoluteFile(); d != null; d = d.getParentFile())
            if (new java.io.File(d, "dfi_layout.tsv").isFile()) return d.getPath().replace('\\', '/');
        throw new IllegalStateException("workspace root not found (no dfi_layout.tsv at or above " + new java.io.File("").getAbsolutePath()
            + "): run inside the workspace or pass -Ddfi.root=<dir>");
    }
    static final String TEX = ROOT + "/data/dev/dfdata/texture/dds/";

    static void ok(String what) { System.out.println("  ok   " + what); }
    static void fail(String what) { failures++; System.out.println("  FAIL " + what); }

    /** [width, height, dxt5?1:0] or null */
    static int[] dds(File f) {
        try {
            DataInputStream in = new DataInputStream(new FileInputStream(f));
            byte[] h = new byte[128]; in.readFully(h); in.close();
            if (h[0] != 'D' || h[1] != 'D' || h[2] != 'S') return null;
            int height = (h[12] & 255) | (h[13] & 255) << 8; int width = (h[16] & 255) | (h[17] & 255) << 8;
            boolean dxt5 = h[84] == 'D' && h[85] == 'X' && h[86] == 'T' && h[87] == '5';
            return new int[]{width, height, dxt5 ? 1 : 0};
        } catch (Exception e) { return null; }
    }

    static void collect(File dir, String prefix, List<String> out) {
        File[] k = dir.listFiles();
        if (k == null) return;
        for (File f : k) {
            if (f.isDirectory()) { if (!f.getName().equals("src")) collect(f, prefix + f.getName() + ".", out); }
            else if (f.getName().endsWith(".class")) out.add(prefix + f.getName().substring(0, f.getName().length() - 6));
        }
    }

    /** UTF8 constant-pool strings of a class file */
    static List<String> poolStrings(File f) throws Exception {
        DataInputStream in = new DataInputStream(new FileInputStream(f));
        List<String> out = new ArrayList<String>();
        in.readInt(); in.readUnsignedShort(); in.readUnsignedShort();
        int n = in.readUnsignedShort();
        for (int i = 1; i < n; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1: out.add(in.readUTF()); break;
                case 3: case 4: in.readInt(); break;
                case 5: case 6: in.readLong(); i++; break;
                case 7: case 8: case 16: in.readUnsignedShort(); break;
                case 9: case 10: case 11: case 12: case 18: in.readInt(); break;
                case 15: in.readUnsignedByte(); in.readUnsignedShort(); break;
                default: throw new IllegalStateException("cp tag " + tag + " in " + f);
            }
        }
        in.close();
        return out;
    }

    static int warnings;
    static void warn(String what) { warnings++; System.out.println("  warn " + what); }

    /** gui/dfui textures (ours) must exist at the declared extent; for the game's own art a mismatch is only a warning
     *  (the original data has several: vendor_box_top 512x64 declared 460x80, minimap_blackness 4x4 stretched to 512,
     *  progressbar middles tiled - the sampler wraps/stretches, so they are not errors). */
    static boolean checkSprite(String where, String name, int x, int y, int w, int h) {
        if (name == null || name.length() == 0) return true;
        boolean ours = name.startsWith("gui/dfui/");
        File f = new File(TEX + name);
        if (!f.exists()) { if (ours) fail(where + ": missing texture " + name); else warn(where + ": original art missing from the loose tree: " + name); return false; }
        int[] d = dds(f);
        if (d == null) { if (ours) fail(where + ": not a DDS " + name); else warn(where + ": not a DDS " + name); return false; }
        if (d[0] < x + w || d[1] < y + h) {
            String msg = where + ": " + name + " is " + d[0] + "x" + d[1] + " but " + (x + w) + "x" + (y + h) + " is declared";
            if (ours) fail(msg); else warn(msg + " (original art, tiled/stretched)");
            return false;
        }
        return true;
    }

    public static void main(String[] args) throws Exception {
        ClassLoader cl = UiSim.class.getClassLoader();
        File ovr = new File(UI + "");
        System.out.println("1. link check");
        List<String> names = new ArrayList<String>();
        collect(ovr, "", names);
        java.util.Collections.sort(names);
        int linked = 0;
        for (String name : names) {
            try {
                Class<?> c = Class.forName(name, false, cl);
                String from = c.getProtectionDomain().getCodeSource() == null ? "?" : c.getProtectionDomain().getCodeSource().getLocation().toString();
                for (Method m : c.getDeclaredMethods()) { m.getParameterTypes(); m.getReturnType(); m.getExceptionTypes(); }
                for (Field f : c.getDeclaredFields()) { f.getType(); }
                for (Constructor<?> k : c.getDeclaredConstructors()) { k.getParameterTypes(); }
                c.getSuperclass(); c.getInterfaces();
                if (!from.contains("override_ui")) fail(name + " loaded from " + from + " (expected Source/override_ui)");
                else linked++;
            } catch (Throwable t) { fail(name + ": " + t); }
        }
        ok(linked + " of " + names.size() + " installed classes link against the real jar from Source/override_ui");

        System.out.println("2. toolkit theme agd / kcc: every declared sprite exists at the declared size");
        Class<?> lzkC = Class.forName("lzk", false, cl), eigC = Class.forName("eig", false, cl), lpyC = Class.forName("lpy", false, cl), dheC = Class.forName("dhe", false, cl);
        Field lzkName = lzkC.getField("Name"), lzkPt = lzkC.getField("anf"), lzkSz = lzkC.getField("ang");
        Class<?> ptC = lzkPt.getType(), szC = lzkSz.getType();
        Field ptX = ptC.getField("X"), ptY = ptC.getField("Y"), szW = szC.getField("W"), szH = szC.getField("H");
        Field eigA = null, eigB = null;
        for (Field f : eigC.getDeclaredFields()) if (f.getType() == lzkC) { if (eigA == null) eigA = f; else eigB = f; }
        eigA.setAccessible(true); eigB.setAccessible(true);
        String themeFont = (String) Class.forName("DfUiTheme", true, cl).getField("FONT").get(null);
        for (String themeName : new String[]{"agd", "kcc"}) {
            Object theme;
            try { theme = Class.forName(themeName, true, cl).newInstance(); }
            catch (Throwable t) { fail("cannot instantiate " + themeName + ": " + t); continue; }
            int sprites = 0, bad = 0, fonts = 0, oldFont = 0, dfui = 0;
            Set<String> seen = new TreeSet<String>();
            for (Class<?> c = theme.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    f.setAccessible(true);
                    Object v = Modifier.isStatic(f.getModifiers()) ? f.get(null) : f.get(theme);
                    List<Object> sp = new ArrayList<Object>();
                    if (v == null) continue;
                    if (lzkC.isInstance(v)) sp.add(v);
                    else if (eigC.isInstance(v)) { sp.add(eigA.get(v)); sp.add(eigB.get(v)); }
                    else if (lpyC.isInstance(v)) { for (Field g : lpyC.getDeclaredFields()) if (g.getType() == String.class) { g.setAccessible(true); Object s = g.get(v); if (s != null) checkSprite(themeName + "." + f.getName(), (String) s, 0, 0, 0, 0); } }
                    else if (dheC.isInstance(v)) { fonts++; String fam = (String) dheC.getField("era").get(v); if (!fam.equals(themeFont)) { oldFont++; if (themeName.equals("agd")) fail(themeName + "." + f.getName() + " font " + fam + " (theme font is " + themeFont + ")"); } }
                    for (Object s : sp) {
                        String nm = (String) lzkName.get(s);
                        if (nm.length() == 0) continue;
                        if (nm.startsWith("gui/dfui/")) dfui++;
                        Object pt = lzkPt.get(s), sz = lzkSz.get(s);
                        sprites++;
                        if (seen.add(nm + "@" + f.getName()) && !checkSprite(themeName + "." + f.getName(), nm, ptX.getInt(pt), ptY.getInt(pt), szW.getInt(sz), szH.getInt(sz))) bad++;
                    }
                }
            }
            ok(themeName + ": " + sprites + " sprites checked (" + dfui + " under gui/dfui), " + bad + " bad; " + fonts + " fonts, " + oldFont + " not in the theme font");
        }

        System.out.println("3. constant pools of the installed game classes: every gui/ string names an existing file");
        Map<String, String> where = new HashMap<String, String>();
        List<String> files = new ArrayList<String>();
        collectFiles(ovr, files);
        int strings = 0, missing = 0;
        for (String p : files) {
            File f = new File(p);
            String cls = f.getName();
            for (String s : poolStrings(f)) {
                if (!s.startsWith("gui/") || s.endsWith("/") || s.endsWith("_")) continue;   // prefixes are built at run time
                strings++;
                String path = s.endsWith(".dds") || s.endsWith(".bmp") || s.endsWith(".txt") ? s : s + ".dds";
                if (!new File(TEX + path).exists()) {
                    missing++;
                    if (path.startsWith("gui/dfui/")) fail(cls + ": " + s + " -> no file " + path);
                    else warn(cls + ": original art not in the loose tree: " + path + (path.endsWith(".bmp") ? " (hit mask / bitmap, optional)" : ""));
                }
                where.put(path, cls);
            }
        }
        ok(strings + " gui/ strings in " + files.size() + " class files, " + missing + " missing");

        System.out.println("4. DfUiTheme table vs files, 9-slice insets");
        Class<?> theme = Class.forName("DfUiTheme", true, cl);
        String[] tex = (String[]) theme.getField("TEXTURES").get(null);
        int[] tw = (int[]) theme.getField("DECLARED_W").get(null), th = (int[]) theme.getField("DECLARED_H").get(null);
        int bad = 0;
        for (int i = 0; i < tex.length; i++) {
            int[] d = dds(new File(TEX + tex[i]));
            if (d == null || d[2] != 1 || d[0] % 4 != 0 || d[1] % 4 != 0 || d[0] < tw[i] || d[1] < th[i]) { bad++; fail(tex[i] + ": " + (d == null ? "unreadable" : d[0] + "x" + d[1] + " dxt5=" + d[2]) + " vs declared " + tw[i] + "x" + th[i]); }
            boolean dynamic = tex[i].startsWith("gui/dfui/hud/sweep_");     // built at run time by lto.sweep()
            if (!dynamic && !where.containsKey(tex[i])) fail(tex[i] + " is in the table but no installed class references it");
        }
        ok(tex.length + " gui/dfui textures in the table, " + bad + " bad");
        String[][] frames = {{"frame_fixed", "nw", "sw", "8/20/8/14"}, {"frame_captionless", "nw", "sw", "8/10/8/10"}, {"frame_narrow", "nw", "sw", "4/16/4/4"}, {"control", "corner_top_left", "corner_bottom_left", "2/2/2/2"}};
        for (String[] fr : frames) {
            int[] a = dds(new File(TEX + "gui/dfui/border/" + fr[0] + "/" + fr[1] + ".dds")), b = dds(new File(TEX + "gui/dfui/border/" + fr[0] + "/" + fr[2] + ".dds"));
            int ti = idx(tex, "gui/dfui/border/" + fr[0] + "/" + fr[1] + ".dds"), bi = idx(tex, "gui/dfui/border/" + fr[0] + "/" + fr[2] + ".dds");
            if (a == null || b == null || ti < 0 || bi < 0) { fail(fr[0] + ": pieces missing"); continue; }
            String insets = tw[ti] + "/" + th[ti] + "/" + tw[ti] + "/" + th[bi];
            if (insets.equals(fr[3])) ok(fr[0] + " insets left/top/right/bottom = " + insets + " (unchanged)"); else fail(fr[0] + " insets " + insets + " != " + fr[3]);
        }
        // the toolkit's own iri computes the same insets from the declared piece sizes
        try {
            Class<?> jjsC = Class.forName("jjs", true, cl), iriC = Class.forName("iri", true, cl);
            Class<?> selC = Class.forName("spenefett.gui.framework.components.SFComponentBorder$SelectorOfSection", true, cl);
            Class<?> behC = Class.forName("spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum", true, cl);
            Object none = Enum.valueOf((Class) behC, "None");
            String[] sel = {"CORNER_TOP_LEFT", "EDGE_TOP", "CORNER_TOP_RIGHT", "EDGE_RIGHT", "CORNER_BOTTOM_RIGHT", "EDGE_BOTTOM", "CORNER_BOTTOM_LEFT", "EDGE_LEFT"};
            String[] piece = {"nw", "n", "ne", "e", "se", "s", "sw", "w"};
            Object arr = java.lang.reflect.Array.newInstance(jjsC, 8);
            Constructor<?> jjsK = jjsC.getConstructor(selC, lzkC, Class.forName("ebl", true, cl), behC);
            Constructor<?> lzkK = lzkC.getConstructor(int.class, int.class, String.class);
            for (int i = 0; i < 8; i++) {
                String path = "gui/dfui/border/frame_fixed/" + piece[i] + ".dds";
                int k = idx(tex, path);
                java.lang.reflect.Array.set(arr, i, jjsK.newInstance(Enum.valueOf((Class) selC, sel[i]), lzkK.newInstance(tw[k], th[k], path), null, none));
            }
            Object iri = iriC.getConstructor(int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, arr.getClass()).newInstance(0, 0, 0, 0, 0, 0, 0, 0, arr);
            int l = (Integer) iriC.getMethod("bIu").invoke(iri), t = (Integer) iriC.getMethod("bIv").invoke(iri), r = (Integer) iriC.getMethod("bIw").invoke(iri), b = (Integer) iriC.getMethod("bIx").invoke(iri);
            if (l == 8 && t == 20 && r == 8 && b == 14) ok("toolkit iri over the dfui frame_fixed pieces: insets 8/20/8/14"); else fail("toolkit iri insets " + l + "/" + t + "/" + r + "/" + b);
        } catch (Throwable e) { fail("iri check: " + e); }

        System.out.println("4b. action bar steps 1-2: key labels, bind conflict rules, sweep frames, seconds format");
        {
            String[][] cases = {{"Q", "Q"}, {"LEFT_SHIFT+Q", "S+Q"}, {"LEFT_ALT+LEFT_SHIFT+F1", "AS+F1"}, {"LEFT_CTRL+3", "C+3"},
                {"BUTTON_0", "LMB"}, {"BUTTON_1", "RMB"}, {"BUTTON_3", "M4"}, {"Mouse:BUTTON_4", "M5"}, {"Keyboard:F1", "F1"},
                {"CAPITAL", "Caps"}, {"GRAVE", "`"}, {"NUMPAD7", "N7"}, {"LEFT_SHIFT+AXIS_Z_0", "S+Whl"}, {"TAB", "Tab"},
                {"RIGHT_ALT+NUMPADENTER", "A+NEn"}, {"", ""}};
            int bad4 = 0; bad = 0;
            for (String[] c : cases) {
                String got = DfUiKeys.label(c[0]);
                if (!got.equals(c[1])) { bad++; fail("DfUiKeys.label(" + c[0] + ") = " + got + ", expected " + c[1]); }
            }
            if (!DfUiKeys.compact("S+Q").equals("SQ")) { bad++; fail("compact(S+Q) = " + DfUiKeys.compact("S+Q")); }
            if (bad == 0) ok(cases.length + " key labels as expected (S+Q, AS+F1, RMB, M4, Caps, N7 ...)");
            String[][] rules = {{null, "Gui_Hotbar_Col_1_Row_1", "new"}, {"Gui_Hotbar_Col_1_Row_1", "Gui_Hotbar_Col_1_Row_1", "same"},
                {"Gui_Hotbar_Row_5", "Gui_Hotbar_Col_2_Row_5", "moved"}, {"a_Parry", "Gui_Hotbar_Col_2_Row_5", "moved"},
                {"Gui_GuiMode_Toggle", "Gui_Hotbar_Col_1_Row_1", "refuse"}, {"a_Trigger_Current_Item", "Gui_Hotbar_Col_1_Row_1", "refuse"},
                {"a_Run_Forward", "Gui_Hotbar_Col_1_Row_1", "refuse"}, {"Gui_ChatMode_Toggle", "Gui_Hotbar_Col_1_Row_1", "refuse"}};
            bad = 0;
            for (String[] r : rules) {
                String got = DfUiBindMode.decide(r[0], r[1]);
                if (!got.equals(r[2])) { bad++; fail("DfUiBindMode.decide(" + r[0] + ", " + r[1] + ") = " + got + ", expected " + r[2]); }
            }
            if (bad == 0) ok(rules.length + " bind conflict rules: free key -> bound, other action -> moved, GUI mode / chat / trigger / movement -> refused");
            // every hotbar slot action exists in the game's table (fti.gSw[set][slot]) with the name bind mode writes
            Class<?> fti = Class.forName("fti", true, cl);
            Object[][] gsw = (Object[][]) fti.getField("gSw").get(null);
            Object[] gsv = (Object[]) fti.getField("gSv").get(null);
            Field nameF = Class.forName("bet", false, cl).getField("Name");
            bad = 0;
            for (int c = 0; c < 10; c++) for (int r = 0; r < 10; r++) {
                String want = "Gui_Hotbar_Col_" + ((c + 1) % 10) + "_Row_" + ((r + 1) % 10);
                String got = (String) nameF.get(gsw[c][r]);
                if (!want.equals(got)) { bad++; if (bad < 5) fail("fti.gSw[" + c + "][" + r + "] = " + got + ", expected " + want); }
            }
            for (int r = 0; r < 10; r++) if (!("Gui_Hotbar_Row_" + ((r + 1) % 10)).equals(nameF.get(gsv[r]))) { bad++; fail("fti.gSv[" + r + "] = " + nameF.get(gsv[r])); }
            if (bad == 0) ok("fti.gSw[set][slot] = Gui_Hotbar_Col_<set>_Row_<slot> for all 100 slots, gSv[slot] = Gui_Hotbar_Row_<slot> (the bindings bind mode writes)");
            missing = 0;
            for (int i = 0; i < 24; i++) {
                int[] d = dds(new File(TEX + "gui/dfui/hud/sweep_" + (i < 10 ? "0" : "") + i + ".dds"));
                if (d == null || d[0] != 64 || d[1] != 64 || d[2] != 1) { missing++; fail("sweep frame " + i + " missing or not 64x64 DXT5"); }
            }
            if (missing == 0) ok("24 cooldown sweep frames gui/dfui/hud/sweep_00..23 (64x64 DXT5)");
            Method sec = Class.forName("lto", false, cl).getDeclaredMethod("seconds", double.class);
            sec.setAccessible(true);
            double[] in = {75.0, 12.3, 4.2, 2.41, 0.05};
            String[] out = {"2m", "13", "5", "2.5", "0.1"};
            bad = 0;
            for (int i = 0; i < in.length; i++) {
                String got = (String) sec.invoke(null, in[i]);
                if (!got.equals(out[i])) { bad++; fail("lto.seconds(" + in[i] + ") = " + got + ", expected " + out[i]); }
            }
            if (bad == 0) ok("cooldown text: 75 s -> 2m, 12.3 -> 13, 4.2 -> 5, 2.41 -> 2.5, 0.05 -> 0.1");
            // the hook in the model: lxf.cv calls DfUiSlotFx.fired (constant pool of the installed lxf)
            boolean hooked = false;
            for (String str : poolStrings(new File(UI + "/lxf.class"))) if (str.equals("DfUiSlotFx")) hooked = true;
            if (hooked) ok("lxf (hotbar model) calls DfUiSlotFx when a slot fires"); else fail("lxf does not reference DfUiSlotFx");
        }

        System.out.println("4c. action bar step 4: multi-item slots (fic list logic on fabricated entries)");
        try {
            Field uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            Object unsafe = uf.get(null);
            Method alloc = unsafe.getClass().getMethod("allocateInstance", Class.class);
            Class<?> bie = Class.forName("bie", false, cl), inmC = Class.forName("inm", false, cl), ficC = Class.forName("fic", true, cl);
            Field typeF = inmC.getDeclaredField("Type");
            typeF.setAccessible(true);
            Object[] e = new Object[12];
            for (int i = 0; i < e.length; i++) { e[i] = alloc.invoke(unsafe, bie); typeF.setInt(e[i], 100000 + i); }
            Object f = ficC.getConstructor(Class.forName("lxf", false, cl), int.class, int.class).newInstance(null, 0, 0);
            Field gcT = ficC.getDeclaredField("gcT");
            gcT.setAccessible(true);
            Method append = ficC.getMethod("dfAppend", inmC), count = ficC.getMethod("dfCount"), mode = ficC.getMethod("dfMode"),
                   isList = ficC.getMethod("dfIsList"), move = ficC.getMethod("dfMove", int.class, int.class), list = ficC.getMethod("dfList"),
                   setMode = ficC.getMethod("dfSetMode", int.class), clear = ficC.getMethod("aOV"), cur = ficC.getMethod("dfCurrent");
            bad = 0;
            if ((Boolean) append.invoke(f, e[1])) { bad++; fail("an empty slot accepted an appended entry"); }
            gcT.set(f, e[0]);
            if ((Integer) count.invoke(f) != 1 || (Boolean) isList.invoke(f)) { bad++; fail("a plain slot is not 1 entry / not a list"); }
            for (int i = 1; i < 10; i++) if (!(Boolean) append.invoke(f, e[i])) { bad++; fail("append " + i + " refused"); }
            if ((Integer) count.invoke(f) != 10) { bad++; fail("10 entries expected, got " + count.invoke(f)); }
            if ((Boolean) append.invoke(f, e[10])) { bad++; fail("an 11th entry was accepted"); }
            if ((Boolean) append.invoke(f, e[3])) { bad++; fail("a duplicate entry was accepted"); }
            if ((Integer) mode.invoke(f) != 1) { bad++; fail("appending to a plain slot should make it CYCLE, mode " + mode.invoke(f)); }
            move.invoke(f, 0, 1);
            java.util.List l = (java.util.List) list.invoke(f);
            if (l.get(0) != e[1] || l.get(1) != e[0] || (Integer) cur.invoke(f) != 1) { bad++; fail("dfMove(0, +1) did not swap entries 0 and 1 and keep the current one current"); }
            if (!(Boolean) setMode.invoke(f, 2) || (Integer) mode.invoke(f) != 2) { bad++; fail("set mode priority failed"); }
            clear.invoke(f);
            if ((Integer) count.invoke(f) != 0 || (Integer) mode.invoke(f) != 0 || (Boolean) isList.invoke(f)) { bad++; fail("clearing the slot did not reset the list"); }
            // swap (drag a slot onto another) carries the list and options
            Object g = ficC.getConstructor(Class.forName("lxf", false, cl), int.class, int.class).newInstance(null, 1, 0);
            gcT.set(f, e[5]); append.invoke(f, e[6]); append.invoke(f, e[7]);
            gcT.set(g, e[8]);
            ficC.getMethod("a", ficC).invoke(g, f);
            if ((Integer) count.invoke(g) != 3 || (Integer) count.invoke(f) != 1 || gcT.get(f) != e[8]) { bad++; fail("swapping slots did not carry the list"); }
            Method setCast = ficC.getMethod("dfSetCast", int.class), setSw = ficC.getMethod("dfSetSwitchSet", int.class);
            if (!(Boolean) setCast.invoke(g, 3) || (Boolean) setCast.invoke(g, 7) || !(Boolean) setSw.invoke(g, 4) || (Boolean) setSw.invoke(g, 12)) { bad++; fail("cast type / switch set validation"); }
            if (bad == 0) ok("fic: plain slot = 1 entry; 10 entries max, no duplicates; append makes CYCLE; move keeps the current; priority mode; clear resets; swap carries the list; option ranges checked");
        } catch (Throwable t) {
            fail("fic list test: " + t);
        }

        System.out.println("4d. weapon slots: in the hands and drawn in one press");
        {
            bad = 0;
            int[][] cases = {{0, 0, 2}, {0, 1, 2}, {1, 0, 1}, {1, 1, 0}};   // {this weapon in hand, drawn, expected plan}
            String[] what = {"nothing in hand / sheathed other -> equip then draw", "another weapon drawn -> equip (swap) then draw",
                             "this weapon sheathed -> draw only", "this weapon drawn -> nothing"};
            for (int i = 0; i < cases.length; i++) {
                int got = DfUiWeaponChain.plan(cases[i][0] == 1, cases[i][1] == 1);
                if (got != cases[i][2]) { bad++; fail("weapon plan: " + what[i] + " gave " + got); }
            }
            if (bad == 0) ok("weapon slot plan: equip+draw / swap+draw / draw only / nothing (R stays the toggle)");
            // regression (owner session 2026-10-21 22:07): two different weapons of the same player share clk.age()
            // (the owner / container GUID); same() must tell them apart by the item's own GUID (abu)
            try {
                Field uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
                uf.setAccessible(true);
                Object unsafe = uf.get(null);
                Method alloc = unsafe.getClass().getMethod("allocateInstance", Class.class);
                Class<?> clkC = Class.forName("clk", false, cl), guidC = Class.forName("spenefett.util.SFGUID", false, cl);
                Object owner = alloc.invoke(unsafe, guidC), g1 = guidC.getConstructor(int.class, int.class, int.class).newInstance(1028, 50000, 1),
                       g2 = guidC.getConstructor(int.class, int.class, int.class).newInstance(1028, 50000, 2);
                Object sword = alloc.invoke(unsafe, clkC), bow = alloc.invoke(unsafe, clkC), sword2 = alloc.invoke(unsafe, clkC);
                Field dJg = clkC.getDeclaredField("dJg"); dJg.setAccessible(true);
                Field abu = Class.forName("lqj", false, cl).getDeclaredField("abu"); abu.setAccessible(true);
                dJg.set(sword, owner); dJg.set(bow, owner); dJg.set(sword2, owner);
                abu.set(sword, g1); abu.set(bow, g2); abu.set(sword2, g1);
                Method same = Class.forName("DfUiWeaponChain", true, cl).getDeclaredMethod("same", clkC, clkC);
                same.setAccessible(true);
                boolean diff = (Boolean) same.invoke(null, sword, bow), eq = (Boolean) same.invoke(null, sword, sword2);
                if (!diff && eq) ok("weapon chain compares items by their own GUID: sword vs bow of the same player -> different, same GUID -> same");
                else fail("weapon chain item comparison: sword vs bow = " + diff + " (want false), same GUID = " + eq + " (want true)");
            } catch (Throwable t) { fail("weapon comparison test: " + t); }
            try {
                Field biP = Class.forName("aur", true, cl).getField("biP");
                Field aQJ = Class.forName("arc", false, cl).getField("aQJ");
                Method b = Class.forName("hng", false, cl).getMethod("b", Class.forName("sf", false, cl), Class.forName("spenefett.util.SFGUID", false, cl), int.class, int.class);
                ok("the chain's game members exist: aur.biP (weapon class), arc.aQJ (s_Unsheathe Object), hng.b (skill request 12809)");
            } catch (Throwable t) { fail("weapon chain members: " + t); }
        }

        System.out.println("4e. step 6: cast types, row-key release, set switch, slot options window");
        {
            java.util.List<String> pool = poolStrings(new File(UI + "/lxf.class"));
            String[] need = {"DfUiRowKey", "DfUiCast", "dfSwitchSet", "dfReleased"};
            int miss = 0;
            for (String n : need) if (!pool.contains(n)) { miss++; fail("lxf does not reference " + n); }
            if (miss == 0) ok("lxf: row keys via DfUiRowKey (press + release), cast types via DfUiCast, switch set after use");
            java.util.List<String> fp = poolStrings(new File(UI + "/fic.class"));
            String[] keys = {"Mode", "CyclingMode", "ItemCount", "ClassOfItem", "CurrentIndex", "CastType", "SwitchSet", "WeaponLink", "ForceWeapon", "DrawWeapon"};
            miss = 0;
            for (String k : keys) if (!fp.contains(k)) { miss++; fail("fic does not persist " + k); }
            if (miss == 0) ok("fic persists Mode, CyclingMode, ItemCount, ClassOfItemN, CurrentIndex, CastType, SwitchSet, WeaponLink, ForceWeapon, DrawWeapon");
            java.util.List<String> cp = poolStrings(new File(UI + "/DfUiCast.class"));
            if (cp.contains("coa")) ok("DfUiCast sends the trigger message class coa (12803)"); else fail("DfUiCast does not use coa");
            if (pool.contains("DfUiSkillAfterWeapon") && pool.contains("DfUiWeaponChain")) ok("step 7: lxf runs the weapon chain before a skill with a linked weapon (DfUiSkillAfterWeapon follow-up)");
            else fail("step 7 wiring missing in lxf");
        }

        System.out.println("4f. Action Bar Settings window (gear, pages, hints, prefs, bind target)");
        {
            String O = UI + "/";
            if (new File(O + "DfUiBarSettings.class").isFile() && !new File(O + "DfUiSlotOptions.class").isFile()) ok("DfUiBarSettings installed; the old slot options window is folded into it (no DfUiSlotOptions)");
            else fail("DfUiBarSettings missing or DfUiSlotOptions still installed");
            java.util.List<String> lp = poolStrings(new File(O + "lto.class"));
            if (lp.contains("DfUiBarSettings") && lp.contains("openSlot") && !lp.contains("DfUiSlotOptions")) ok("Shift+click on a slot opens Action Bar Settings on that slot (lto -> DfUiBarSettings.openSlot)");
            else fail("lto does not open DfUiBarSettings.openSlot");
            // 2026-10-24: Ctrl+click lists a slot's entries (remove one, keep the rest); import Undo survives a restart
            if (lp.contains("DfUiSlotMenu") && new File(O + "DfUiSlotMenu.class").isFile()) ok("Ctrl+click on a slot opens its entry list (lto -> DfUiSlotMenu.open)");
            else fail("lto does not open DfUiSlotMenu");
            java.util.List<String> ip = poolStrings(new File(O + "DfUiRoaImport.class"));
            if (ip.contains("dfui_import_undo_bar.xml") && ip.contains("dfui_import_undo_keys.xml") && ip.contains("aqe") && ip.contains("dfCollect"))
                ok("Bind Importer: the bar + binds before an import are saved to files (game writer) and Undo reads them back (aqe)");
            else fail("DfUiRoaImport does not keep a persistent Undo copy");
            java.util.List<String> hp = new java.util.ArrayList<String>();
            for (File cf : new File(O).listFiles()) if (cf.getName().startsWith("DfUiHotbar") && cf.getName().endsWith(".class") && !cf.getName().startsWith("DfUiHotbarL")) hp.addAll(poolStrings(cf));
            String[] hk = {"KeyLabels", "CdSeconds", "WeaponDraw", "DfUiBarSettings", "gui/dfui/hud/hb_gear_normal.dds"};
            int miss = 0;
            for (String k : hk) if (!hp.contains(k)) { miss++; fail("DfUiHotbar lacks " + k); }
            if (miss == 0) ok("bar: gear button opens the settings; persists KeyLabels, CdSeconds, WeaponDraw");
            int buttons = Class.forName("DfUiHotbarLayout", true, cl).getField("BUTTONS").getInt(null);
            if (buttons == 5) ok("strip: 5 buttons (prev, next, lock, key, gear)"); else fail("strip has " + buttons + " buttons");
            String[][] uses = {{"hlw", "key labels"}, {"lto", "cooldown seconds"}, {"lxf", "weapon draw"}};
            miss = 0;
            for (String[] u : uses) if (!poolStrings(new File(O + u[0] + ".class")).contains("DfUiBarPrefs")) { miss++; fail(u[0] + " ignores DfUiBarPrefs (" + u[1] + ")"); }
            if (miss == 0) ok("switches take effect: hlw (key labels), lto (cooldown seconds), lxf (weapon draw)");
            Class<?> pr = Class.forName("DfUiBarPrefs", true, cl);
            boolean d = pr.getField("keyLabels").getBoolean(null) && pr.getField("cdSeconds").getBoolean(null) && pr.getField("weaponDraw").getBoolean(null);
            pr.getField("keyLabels").setBoolean(null, false);
            pr.getField("weaponDraw").setBoolean(null, false);
            pr.getMethod("reset").invoke(null);
            boolean r = pr.getField("keyLabels").getBoolean(null) && pr.getField("weaponDraw").getBoolean(null);
            if (d && r) ok("defaults on (key labels, seconds, weapon draw); reset restores them"); else fail("DfUiBarPrefs defaults/reset wrong");
            Class<?> bt = Class.forName("DfUiBindTarget", true, cl);
            Class<?> bs = Class.forName("DfUiBarSettings", false, cl);
            Class<?> hb = Class.forName("DfUiHotbar", false, cl);
            boolean owned = false;
            try { Class.forName("DfUiBindMode", false, cl).getMethod("ownedBy", Object.class); owned = true; } catch (NoSuchMethodException e) { }
            if (bt.isAssignableFrom(bs) && bt.isAssignableFrom(hb) && owned) ok("bind capture has one owner at a time: the bar (hover) or the settings window (Set key...)");
            else fail("DfUiBindTarget wiring");
            int hints = 0, examples = 0, long_ = 0;
            String[] needEg = {"H_BARS", "H_SHAPE", "H_SETS", "H_SECS", "H_WEAPON", "H_OWNKEY", "H_ENTRIES", "H_MODE", "H_EQUIP", "H_AFTER"};
            for (Field f : bs.getDeclaredFields()) {
                if (!f.getName().startsWith("H_") || f.getType() != String[].class) continue;
                f.setAccessible(true);
                String[] lines = (String[]) f.get(null);
                hints++;
                boolean eg = false;
                for (int i = 0; i < lines.length; i++) {
                    if (lines[i].length() > 62) { long_++; fail(f.getName() + " line " + i + " is " + lines[i].length() + " chars (tooltips stay narrow)"); }
                    if (lines[i].indexOf("e.g.") >= 0) eg = true;
                }
                if (lines.length < 2) fail(f.getName() + " has no text under its title");
                if (eg) examples++;
                else for (String n : needEg) if (n.equals(f.getName())) fail(f.getName() + " has no example");
            }
            if (hints >= 15 && long_ == 0) ok(hints + " hints, " + examples + " with an example, every line <= 62 chars");
            // drag and drop + Spells & skills page (2026-10-22)
            boolean pick = Class.forName("DfUiSlotPick", false, cl).isAssignableFrom(bs);
            boolean field = false;
            try { field = Class.forName("hlw", false, cl).getField("dfPick").getType().getName().equals("DfUiSlotPick"); } catch (NoSuchFieldException e) { }
            java.util.List<String> ltoPool = poolStrings(new File(O + "lto.class"));
            java.util.List<String> bsPool = poolStrings(new File(O + "DfUiBarSettings.class"));
            if (pick && field && ltoPool.contains("dfPick") && bsPool.contains("hlw"))
                ok("slot pictures are real bar grids (hlw): the game's drags drop there; a click selects (hlw.dfPick, lto.eK)");
            else fail("slot picture wiring: pick " + pick + " field " + field);
            Field pf = bs.getDeclaredField("PAGES"); pf.setAccessible(true);
            String[] pages = (String[]) pf.get(null);
            boolean icon = Class.forName("cew", false, cl).isAssignableFrom(Class.forName("DfUiAbilityIcon", false, cl));
            java.lang.reflect.Method cg = bs.getDeclaredMethod("cleanGroup", String.class); cg.setAccessible(true);
            String g1 = (String) cg.invoke(null, "s_Air Magic_Spells"), g2 = (String) cg.invoke(null, "s_Combat Skills");
            if (pages.length >= 4 && pages[3].equals("Spells & skills") && (pages.length == 4 || pages[4].equals("Bind Importer")) && icon && g1.equals("Air Magic") && g2.equals("Combat Skills"))
                ok("page \"Spells & skills\": the game's draggable skill icon (cew), schools \"" + g1 + "\", \"" + g2 + "\"");
            else fail("abilities page: pages " + pages.length + " icon " + icon + " groups " + g1 + " / " + g2);
        }

        abilityGroups(cl);
        hotbarFixes(cl);
        adminWindow(cl);
        adminTiers(cl);

        System.out.println("4g. City Builder (plan files, names, live merge, wiring, messages unchanged)");
        {
            String[][] cbNames = {{"r_clan wall tower alfar_02", "Wall tower", "2"}, {"r_clan tower cannon alfar acid base", "Acid cannon", "0"},
                {"r_clan bank", "Bank", "0"}, {"r_clanstone city", "Clan stone", "0"}, {"r_clan spawn metal_03", "Metal mine", "3"},
                {"r_wonder nightveil", "Wonder: Nightveil", "0"}, {"r_clan keep alfar", "Keep", "0"}, {"r_clan tower cannon alfar base", "Cannon", "0"},
                {"r_Clan General Store", "General store", "0"}};
            int cbBad = 0;
            for (String[] c : cbNames) {
                String[] d = DfUiCityPlan.display(c[0]);
                if (!d[0].equals(c[1]) || !d[1].equals(c[2])) { cbBad++; fail("display(" + c[0] + ") = " + d[0] + " / " + d[1] + ", expected " + c[1] + " / " + c[2]); }
            }
            if (cbBad == 0) ok(cbNames.length + " structure names in plain words (Wall tower (2), Acid cannon, Metal mine, Wonder: Nightveil ...)");
            File dir = new File(ROOT + "/data/dev/dfdata/xml-files/server/city");
            int cbFiles = 0, parsed = 0, spots = 0;
            for (File f : dir.listFiles()) {
                if (!f.getName().endsWith(".xml")) continue;
                cbFiles++;
                DfUiCityPlan p = DfUiCityPlan.parse(f);
                if (p != null && p.spots.size() > 0 && p.city.length() > 0) { parsed++; spots += p.spots.size(); }
                else fail("plan file " + f.getName() + " did not parse");
            }
            if (cbFiles > 0 && parsed == cbFiles) ok(parsed + " holding plans parse (" + spots + " build spots)");
            DfUiCityPlan m = DfUiCityPlan.load(dir, "Mar Shral");
            if (m == null || m.spots.size() != 86) fail("Mar Shral plan: " + (m == null ? "missing" : m.spots.size() + " spots"));
            else {
                // the server's first list in the owner's session: workbench, general store, bank (all unbuilt) + the clan stone built
                String[] want = {"r_clanstone city", "r_clan bank", "r_clan general store", "r_clan workbench"};
                int[] lv = {0, 0, -1, -1};
                int n = want.length;
                int[] cat = new int[n], el = new int[n], ty = new int[n], mx = new int[n];
                float[] x = new float[n], z = new float[n];
                String[] nm = new String[n];
                for (int i = 0; i < n; i++) {
                    for (Object o : m.spots) {
                        DfUiCityPlan.Spot s = (DfUiCityPlan.Spot) o;
                        if (s.res.equals(want[i])) { x[i] = s.x + 0.3f; z[i] = s.z - 0.2f; cat[i] = s.cat; break; }
                    }
                    el[i] = 70 + i; ty[i] = 1000 + i; nm[i] = want[i].replace("r_clan", "r_Clan"); mx[i] = 0;
                }
                m.merge(cat, el, ty, nm, lv, mx, x, z);
                DfUiCityPlan.Spot bank = null, work = null, wall = null;
                for (Object o : m.spots) {
                    DfUiCityPlan.Spot s = (DfUiCityPlan.Spot) o;
                    if (s.res.equals("r_clan bank")) bank = s;
                    if (s.res.equals("r_clan workbench")) work = s;
                    if (s.res.equals("r_clan wall alfar_03") && wall == null) wall = s;
                }
                int[] all = m.counts(-1);
                boolean good = bank != null && bank.state == DfUiCityPlan.ST_BUILT && bank.element == 71
                    && work != null && work.state == DfUiCityPlan.ST_READY && work.element == 73
                    && wall != null && wall.state == DfUiCityPlan.ST_LOCKED && DfUiCityPlan.reason(wall).startsWith("Build the Wall entrance")
                    && all[0] == 86 && all[1] == 2 && all[2] == 2 && m.spots.size() == 86;
                if (good) ok("live list merged by position: Bank built, Workbench can build, Wall (3) locked: \"" + DfUiCityPlan.reason(wall) + "\"; 2/86 built, 2 can build");
                else fail("merge: counts " + all[0] + "/" + all[1] + "/" + all[2] + " bank " + (bank == null ? "-" : bank.state + "") + " work " + (work == null ? "-" : work.state + "") + " wall " + (wall == null ? "-" : DfUiCityPlan.reason(wall)));
                // built AND maxed elements are not in the 18694 list: the 18705 answer (kdh) marks them
                DfUiCityPlan m2 = DfUiCityPlan.load(dir, "Mar Shral");
                String[] lw = {"r_clan workbench"};
                int[] lc = new int[1], le = {75}, lt = {1}, ll = {-1}, lm = {0};
                float[] lx = new float[1], lz = new float[1];
                for (Object o : m2.spots) { DfUiCityPlan.Spot s = (DfUiCityPlan.Spot) o; if (s.res.equals("r_clan workbench")) { lx[0] = s.x; lz[0] = s.z; lc[0] = s.cat; } }
                m2.merge(lc, le, lt, lw, ll, lm, lx, lz);
                m2.applyBuilt(new String[]{"r_Clanstone City", "r_Clan Bank", "r_Clan Keep Alfar", "r_Clan General Store", "r_Clan Wall Alfar_03", "r_Clan Wall Alfar_03"},
                        new int[]{0, 0, 2, 0, 0, 0}, new int[]{0, 8, 13, 8, 1, 1});
                int[] c2 = m2.counts(-1);
                DfUiCityPlan.Spot keep = null, entrance = null;
                for (Object o : m2.spots) { DfUiCityPlan.Spot s = (DfUiCityPlan.Spot) o; if (s.res.equals("r_clan keep alfar")) keep = s; if (s.res.equals("r_clan wall entrance alfar") && entrance == null) entrance = s; }
                boolean built = c2[1] == 6 && keep != null && keep.maxed && keep.level == 2 && keep.state == DfUiCityPlan.ST_BUILT
                        && entrance != null && entrance.missing.isEmpty();
                if (built) ok("built answer (18705): 6 built incl. 2 of the same wall piece, the Keep 'Built - max level' (level 3), its needs met for the Wall entrance");
                else fail("applyBuilt: built " + c2[1] + " keep " + (keep == null ? "-" : keep.level + "/" + keep.maxed));
                DfUiCityPlan m3 = DfUiCityPlan.load(dir, "Mar Shral");
                m3.merge(lc, le, lt, lw, ll, lm, lx, lz);
                m3.inferMaxed();
                if (m3.counts(-1)[1] == 1) ok("without the answer: not offered + needs met = built (the clan stone), nothing else guessed");
                else fail("inferMaxed: " + m3.counts(-1)[1] + " built");
                // live update while the window stays open (same plan object, as refreshData does on every new answer):
                // 1. the entrance is offered, the wall piece behind it is locked; 2. the entrance gets built (dkf's new list
                // offers the wall piece, the 18705 answer lists the entrance) -> the wall piece can be built, no reopening
                DfUiCityPlan m4 = DfUiCityPlan.load(dir, "Mar Shral");
                DfUiCityPlan.Spot ent = null, w3 = null, wb = null;
                for (Object o : m4.spots) {
                    DfUiCityPlan.Spot s = (DfUiCityPlan.Spot) o;
                    if (s.res.equals("r_clan wall entrance alfar") && ent == null) ent = s;
                    if (s.res.equals("r_clan wall alfar_03") && w3 == null) w3 = s;
                    if (s.res.equals("r_clan workbench")) wb = s;
                }
                if (ent == null || w3 == null || wb == null) fail("live update: plan spots missing");
                else {
                    m4.merge(new int[]{wb.cat, ent.cat}, new int[]{75, 76}, new int[]{1, 2}, new String[]{"r_clan workbench", "r_Clan Wall Entrance Alfar"},
                            new int[]{-1, -1}, new int[]{0, 0}, new float[]{wb.x, ent.x}, new float[]{wb.z, ent.z});
                    m4.applyBuilt(new String[]{"r_Clanstone City"}, new int[]{0}, new int[]{0});
                    int before = w3.state;
                    String why = DfUiCityPlan.reason(w3);
                    m4.merge(new int[]{wb.cat, w3.cat}, new int[]{75, 77}, new int[]{1, 3}, new String[]{"r_clan workbench", "r_Clan Wall Alfar_03"},
                            new int[]{-1, -1}, new int[]{0, 0}, new float[]{wb.x, w3.x}, new float[]{wb.z, w3.z});
                    m4.applyBuilt(new String[]{"r_Clanstone City", "r_Clan Wall Entrance Alfar"}, new int[]{0, 0}, new int[]{0, 1});
                    boolean live = before == DfUiCityPlan.ST_LOCKED && w3.state == DfUiCityPlan.ST_READY && w3.missing.isEmpty()
                            && ent.state == DfUiCityPlan.ST_BUILT && ent.maxed;
                    if (live) ok("prerequisite built -> dependent unlocks without reopening: Wall (3) locked (\"" + why + "\") -> Can build, the entrance 'Built - max level'");
                    else fail("live update: wall " + before + " -> " + w3.state + " missing " + w3.missing.size() + ", entrance " + ent.state + "/" + ent.maxed);
                }
                boolean s1 = !DfUiCityBuilder.staleBuilt(0L, 0L, 1000L), s2 = !DfUiCityBuilder.staleBuilt(11000L, 10500L, 1000L),
                        s3 = DfUiCityBuilder.staleBuilt(21000L, 0L, 1000L), s4 = !DfUiCityBuilder.staleBuilt(21000L, 20990L, 1000L);
                if (s1 && s2 && s3 && s4) ok("built list refresh: \"couldn't refresh\" only after two questions without an answer");
                else fail("staleBuilt " + s1 + s2 + s3 + s4);
                int groups = m.groups(-1).size();
                if (groups >= 20) ok("list view: " + groups + " types instead of 85 rows"); else fail("only " + groups + " groups");
            }
            String O = UI + "/";
            java.util.List<String> ip = poolStrings(new File(O + "iet.class"));
            if (ip.contains("DfUiCityBuilder")) ok("iet (CITYBUILDING window) builds the new City Builder"); else fail("iet does not build DfUiCityBuilder");
            java.util.List<String> cp = new java.util.ArrayList<String>();
            for (File cf : new File(O).listFiles()) if (cf.getName().startsWith("DfUiCity") && cf.getName().endsWith(".class")) cp.addAll(poolStrings(cf));
            String[] msgs = {"cet", "dsg", "bqr", "epg", "khh", "diw", "jfn", "eja", "lhu"};
            cbBad = 0;
            for (String c : msgs) if (cp.contains(c)) { cbBad++; fail("City Builder builds message class " + c + " itself (must go through juc)"); }
            if (cbBad == 0 && cp.contains("juc")) ok("no message built by the new window: every action goes through juc like the old panels (22020 / 22022 unchanged)");
            // aerial pictures (Source/tools/citybuilder_maps.py): one per plan file, 256 x 256 DXT5, same half-size as Java
            File maps = new File(TEX + "gui/dfui/citybuilder/maps.txt");
            if (!maps.isFile()) fail("no gui/dfui/citybuilder/maps.txt - run Source/tools/citybuilder_maps.py");
            else {
                java.util.Map<String, Integer> half = new java.util.HashMap<String, Integer>();
                java.io.BufferedReader rd = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(maps), "UTF-8"));
                for (String line = rd.readLine(); line != null; line = rd.readLine()) {
                    if (line.startsWith("#") || line.trim().length() == 0) continue;
                    String[] p = line.split("\t");
                    half.put(p[0], Integer.valueOf(p[1].trim()));
                }
                rd.close();
                int pics = 0, mis = 0;
                for (File f : dir.listFiles()) {
                    if (!f.getName().endsWith(".xml")) continue;
                    DfUiCityPlan p = DfUiCityPlan.parse(f);
                    if (p == null || DfUiCityPlan.isTemplate(p.city)) continue;
                    String sl = DfUiCityPlan.slug(p.city);
                    int[] d = dds(new File(TEX + "gui/dfui/citybuilder/" + sl + ".dds"));
                    Integer h = half.get(sl);
                    if (d == null || d[0] != 256 || d[1] != 256 || d[2] != 1 || h == null || h.intValue() != DfUiCityPlan.mapHalf(p.extent())) {
                        mis++;
                        if (mis < 6) fail("aerial " + sl + ": " + (d == null ? "missing" : d[0] + "x" + d[1]) + ", half " + h + " vs Java " + DfUiCityPlan.mapHalf(p.extent()));
                    } else pics++;
                }
                if (mis == 0) ok(pics + " holding pictures (game world map, 2 m/px): 256 x 256 DXT5, square = Java's map scale");
            }
            java.util.List<String> gp = poolStrings(new File(O + "gri.class"));
            if (gp.contains("dfCamFactor") && gp.contains("dfResultSeq")) ok("gri: camera height factor + server reply counter"); else fail("gri additions missing");
            int minH = Class.forName("DfUiCityWindow", false, cl).getField("MIN_H").getInt(null);
            // details card: header 98 + level 40 + cost 88 + needs 34 + 22/need + reason 70 + progress/button/fly 128 -> 1 need = 480
            int client = minH - 48 - 12, det = client - 40 - 12 - 100 - 24;
            if (det >= 440) ok("smallest window (" + minH + " px high): details card " + det + " px >= 440 (no overlap)"); else fail("details card only " + det + " px at the smallest window");
        }

        System.out.println("4h. one chat window (System as a tab, FPS / Ping in the chat title) + opaque menu bar");
        {
            String O = UI + "/";
            Class<?> em = Class.forName("em", false, cl);
            java.lang.reflect.Method dw = em.getDeclaredMethod("dfWin", String.class); dw.setAccessible(true);
            String a = (String) dw.invoke(null, "System"), b = (String) dw.invoke(null, "system"), c = (String) dw.invoke(null, "Chat"), d2 = (String) dw.invoke(null, "Custom1");
            java.util.List<String> ep = poolStrings(new File(O + "em.class"));
            if ("Chat".equals(a) && "Chat".equals(b) && "Chat".equals(c) && "Custom1".equals(d2) && ep.contains("DfFpsOn") && ep.contains("chat"))
                ok("window \"system\" resolves to the chat window (other windows untouched); FPS switched on once (marker DfFpsOn)");
            else fail("chat merge: dfWin " + a + "/" + b + "/" + c + "/" + d2 + ", DfFpsOn " + ep.contains("DfFpsOn"));
            Class<?> mf = Class.forName("DfUiMenuFrame", false, cl);
            boolean opaque = false;
            try { opaque = mf.getDeclaredMethod("aCc").getReturnType() == float.class; } catch (NoSuchMethodException e) { }
            java.util.List<String> mp = poolStrings(new File(O + "DfUiMenuFrame.class"));
            if (opaque && mp.contains("dfHideOpacityControl") && mp.contains("ahq")) ok("main menu bar: window alpha pinned to 1 (aCc), never the inactive tint (ahq), transparency control hidden");
            else fail("menu bar opacity: aCc " + opaque);
        }

        System.out.println("4i. default layout (DfUiLayout.plan at 20 screen sizes, hooks)");
        {
            String O = UI + "/";
            int[][] sizes = {{668, 40}, {144, 64}, {264, 276}, {527, 170}, {488, 98}, {200, 100}};
            int[][] screens = {{1024, 600}, {1024, 768}, {1152, 864}, {1280, 720}, {1280, 800}, {1280, 1024}, {1366, 768}, {1440, 900},
                {1600, 900}, {1680, 1050}, {1911, 1218}, {1920, 1080}, {1920, 1200}, {2560, 1080}, {2560, 1440}, {3440, 1440},
                {3840, 1600}, {3840, 2160}, {5120, 1440}, {1176, 664}};
            int lyBad = 0;
            for (int[] sc : screens) {
                int[][] r = DfUiLayout.plan(sc[0], sc[1], sizes);
                for (int i = 0; i < 6; i++) {
                    if (r[i][0] < 0 || r[i][1] < 0 || r[i][0] + r[i][2] > sc[0] || r[i][1] + r[i][3] > sc[1]) { lyBad++; fail(sc[0] + "x" + sc[1] + ": window " + i + " off screen"); }
                    for (int j = i + 1; j < 6; j++) {
                        boolean o = r[i][0] < r[j][0] + r[j][2] && r[j][0] < r[i][0] + r[i][2] && r[i][1] < r[j][1] + r[j][3] && r[j][1] < r[i][1] + r[i][3];
                        if (o) { lyBad++; fail(sc[0] + "x" + sc[1] + ": windows " + i + " and " + j + " overlap"); }
                    }
                }
                if (!DfUiLayout.isCentred(r[DfUiLayout.MENU][0], r[DfUiLayout.MENU][2], sc[0]) || !DfUiLayout.isCentred(r[DfUiLayout.HOTBAR][0], r[DfUiLayout.HOTBAR][2], sc[0])) { lyBad++; fail(sc[0] + "x" + sc[1] + ": menu / action bar not centred"); }
            }
            if (lyBad == 0) ok(screens.length + " screen sizes (1024x600 .. 5120x1440): menu, compass, minimap, chat, action bar, description on screen, no overlap, centred ones centred");
            java.util.List<String> bp = poolStrings(new File(O + "bcs.class")), ap = poolStrings(new File(O + "DfUiChatRoute.class"));   // [2026-10-24] amh routes chat commands through DfUiChatRoute
            if (bp.contains("DfUiLayout") && bp.contains("DfLayout") && bp.contains("dfFactories") && ap.contains("isResetCommand") && DfUiLayout.isResetCommand("resetui"))
                ok("first login without a saved layout -> default layout (bcs.b); /resetui; centred windows remembered (DfLayout) and kept centred on a resolution change");
            else fail("layout hooks missing");
        }

        System.out.println("4j. paperdoll protections / penalties panel");
        {
            String O = UI + "/";
            // every line is one of the game's own stat descriptors (kwk avl, tracked "Specially" = server-computed), and all are shown
            Class<?> kwk = Class.forName("kwk", true, cl);
            java.util.Set<String> special = new java.util.TreeSet<String>();
            for (Field f : kwk.getFields()) {
                if (!f.getType().getName().equals("avl") || !java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                Object a = f.get(null);
                String way = String.valueOf(a.getClass().getField("bkM").get(a));
                if (way.equals("Specially")) special.add((String) a.getClass().getField("Name").get(a));
            }
            java.util.Set<String> shown = new java.util.TreeSet<String>();
            for (String[] r : DfUiArmorPanel.LEFT) if (!r[0].startsWith("#")) shown.add(r[0]);
            for (String[] r : DfUiArmorPanel.RIGHT) if (!r[0].startsWith("#")) shown.add(r[0]);
            if (!special.isEmpty() && special.equals(shown)) ok("panel lines = the game's server-computed stats (" + shown.size() + ": " + shown + ")");
            else fail("panel lines " + shown + " vs the game's " + special);
            // change since the last swap: one swap = changes within 0.8 s; a later change starts a new swap
            DfUiArmorPanel.record("Slashing", 10f, 1000L); DfUiArmorPanel.record("Magic", 5f, 1000L);
            DfUiArmorPanel.record("Slashing", 13f, 5000L); DfUiArmorPanel.record("Magic", 9f, 5200L);
            boolean s1 = Math.abs(DfUiArmorPanel.changeOf("Slashing") - 3f) < 0.01f && Math.abs(DfUiArmorPanel.changeOf("Magic") - 4f) < 0.01f;
            DfUiArmorPanel.record("Slashing", 11f, 9000L);
            boolean s2 = Math.abs(DfUiArmorPanel.changeOf("Slashing") + 2f) < 0.01f && DfUiArmorPanel.changeOf("Magic") == 0f;
            boolean worse = DfUiArmorPanel.worseWhenHigher("Magic") && DfUiArmorPanel.worseWhenHigher("Encumbrance") && !DfUiArmorPanel.worseWhenHigher("Slashing");
            if (s1 && s2 && worse) ok("change since the last swap: +3 / +4 within one swap, the next swap starts over (-2, old ones cleared); penalties: higher = worse");
            else fail("delta bookkeeping s1 " + s1 + " s2 " + s2 + " worse " + worse);
            java.util.List<String> bp = poolStrings(new File(O + "bng.class"));
            if (bp.contains("DfUiPaperdollWindow")) ok("Paperdoll factory (bng) builds the window with the panel; expanded state in DfLayout");
            else fail("bng does not build DfUiPaperdollWindow");
        }

        System.out.println("4k. recall buttons (API of Source/notes/recalls.md)");
        {
            String O = UI + "/";
            int rcBad = 0;
            if (!"status bind=0".equals(DfUiRecall.machine("[recall] status bind=0")) || DfUiRecall.machine("You recall to your bindstone.") != null) { rcBad++; fail("machine line detection"); }
            long t0 = 1000000L;
            DfUiRecall.onLine("status bind=596 house=-1 capital=3579 channel=none cd=600,600,3600", t0);
            if (DfUiRecall.left(0, t0) != 596 || DfUiRecall.available(1) || DfUiRecall.left(2, t0 + 79000L) != 3500 || DfUiRecall.full[2] != 3600) { rcBad++; fail("status parse: bind " + DfUiRecall.left(0, t0) + " house " + DfUiRecall.available(1)); }
            DfUiRecall.onLine("start capital 10", t0);
            if (DfUiRecall.channel != 2 || DfUiRecall.channelLeft(t0 + 3000L) != 7) { rcBad++; fail("start parse"); }
            DfUiRecall.onLine("cancel capital moved", t0 + 4000L);
            if (DfUiRecall.channel != -1 || !DfUiRecall.note[2].equals("Cancelled: you moved")) { rcBad++; fail("cancel parse: " + DfUiRecall.note[2]); }
            DfUiRecall.onLine("done capital 3600", t0 + 20000L);
            if (DfUiRecall.left(2, t0 + 20000L) != 3600 || DfUiRecall.note[2] != null) { rcBad++; fail("done parse"); }
            DfUiRecall.onLine("refused bind combat 12", t0);
            if (!DfUiRecall.note[0].startsWith("In combat - wait 12 s")) { rcBad++; fail("refused parse: " + DfUiRecall.note[0]); }
            DfUiRecall.onLine("status bind=0 house=0 capital=0 channel=bind:7 cd=600,600,3600", t0);
            if (!DfUiRecall.available(1) || DfUiRecall.channel != 0 || DfUiRecall.channelLeft(t0) != 7) { rcBad++; fail("status with a channel"); }
            if (!DfUiRecall.clock(210).equals("3:30") || !DfUiRecall.clock(2530).equals("42:10") || !DfUiRecall.clock(3600).equals("1:00:00") || !DfUiRecall.clock(45).equals("45")) { rcBad++; fail("clock format"); }
            String[] caps = {"Shoal", "Ymir's Tear", "Sanguine", "Red Moon", "Charybdis", "Flaming Skull"};   // igs.Cv 1..6: Alfar, Dwarf, Human, Mahirim, Mirdain, Ork
            for (int r = 1; r <= 6; r++) if (!caps[r - 1].equals(DfUiRecall.capitalName(r))) { rcBad++; fail("capital of race " + r + " = " + DfUiRecall.capitalName(r)); }
            if (DfUiRecall.capitalName(0) != null) { rcBad++; fail("unknown race must give no capital"); }
            java.util.List<String> rp = poolStrings(new File(UI + "/DfUiRecall.class"));
            if (!rp.contains("ltp") || !rp.contains("igs")) { rcBad++; fail("race lookup (ltp.cqN().bQU() -> igs.Cv) missing"); }
            if (rcBad == 0) ok("machine lines: status / start / cancel / done / refused parsed; no house = unavailable; times 3:30, 42:10, 1:00:00; capital by race (ltp -> igs.Cv): Human Sanguine ... Ork Flaming Skull");
            java.util.List<String> ap = poolStrings(new File(O + "azm.class")), emp = poolStrings(new File(O + "em.class"));
            if (ap.contains("DfUiMinimapWindow") && emp.contains("DfUiRecall")) ok("minimap factory (azm) builds the window with the recall strip; em hides [recall] lines from the chat");
            else fail("recall wiring missing");
        }

        System.out.println("4s. slash commands (notes/chat_commands.md): our / commands become hidden ! chat lines");
        {
            int sb = 0;
            if (!"!attributes 100".equals(DfUiSlash.bang("attributes 100", 16)) || !"!attributes 80 Jane Doe".equals(DfUiSlash.bang("Attributes 80 Jane Doe", 15))) { sb++; fail("attributes for a GM"); }
            if (DfUiSlash.bang("attributes 100", 0) != null || DfUiSlash.bang("attributes 5", 14) != null || DfUiSlash.bang("gmcitybuild rank 5 clan X", 9) != null) { sb++; fail("non-GM must not be intercepted (stock unknown command)"); }
            if (!"!gmhelp".equals(DfUiSlash.bang("gmhelp", 1)) || !"!gmcitybuild rank 5 clan X".equals(DfUiSlash.bang("gmcitybuild rank 5 clan X", 15))) { sb++; fail("gmhelp"); }
            if (!"!unstuck".equals(DfUiSlash.bang("unstuck", 0)) || !"!citybuild rank Sergeant".equals(DfUiSlash.bang("citybuild rank Sergeant", 0))) { sb++; fail("player commands"); }
            if (DfUiSlash.bang("stuck", 16) != null || DfUiSlash.bang("attribute_set Strength 100", 16) != null || DfUiSlash.bang("say 'hi'", 16) != null || DfUiSlash.bang("!attributes 1", 16) != null || DfUiSlash.bang("", 16) != null) { sb++; fail("the game's own commands must pass untouched"); }
            java.util.List<String> ap2 = poolStrings(new File(UI + "/amh.class"));
            java.util.List<String> rp2 = poolStrings(new File(UI + "/DfUiChatRoute.class"));
            if (!ap2.contains("DfUiChatRoute") || !rp2.contains("DfUiSlash") || !rp2.contains("DfCrosshair")) { sb++; fail("amh.d does not route through DfUiChatRoute -> DfUiSlash / DfCrosshair"); }
            // [2026-10-24] the player patch ships amh + DfUiChatRoute: neither may name an admin class (only the admin dkh plugs /admin in)
            for (String clN : new String[]{"amh", "DfUiChatRoute"}) {
                for (String c : poolStrings(new File(UI + "/" + clN + ".class"))) {
                    if (c.startsWith("DfAdmin") && !c.startsWith("DfAdminSkin") || c.startsWith("dfadmin/")) { sb++; fail(clN + ".class references " + c + " (it ships in the player patch)"); }
                }
            }
            if (!poolStrings(new File(UI + "/dkh.class")).contains("DfAdminChatHook")) { sb++; fail("the admin dkh does not plug /admin into DfUiChatRoute"); }
            if (sb == 0) ok("tiers: /gmhelp Support+, /attributes and /gmcitybuild GM+ (below that the stock jmd rejects them); /unstuck /citybuild for everyone; /stuck and game commands untouched; amh.d -> DfUiChatRoute -> DfUiSlash / DfCrosshair, no admin class in amh / DfUiChatRoute (player patch), /admin plugged in by the admin dkh");
        }

        System.out.println("4a. arena hooks (Source/notes/arena_server_vps.md 7): inert on a server that never sent an [arena] line");
        {
            int ar = 0;
            if (DfUiArena.seen || DfUiArena.in) { ar++; fail("arena state set without any server line"); }
            if (DfUiSlash.bang("arena join blue", 16) != null || DfUiSlash.bang("ready", 0) != null) { ar++; fail("/arena or /ready intercepted on a non-arena server"); }
            java.util.List<String> gp = poolStrings(new File(UI + "/gty.class"));
            if (!gp.contains("DfUiArenaRules")) { ar++; fail("gty.class does not carry the DfUiArenaRules.prime hook (build_ui.sh PatchArena step)"); }
            java.util.List<String> ep = poolStrings(new File(UI + "/em.class"));
            if (!ep.contains("DfUiArena")) { ar++; fail("em does not hand machine lines to DfUiArena"); }
            DfUiArena.onLine("out");      // an arena server's first line
            if (!DfUiArena.seen || DfUiArena.in || !"!arena join blue".equals(DfUiSlash.bang("arena join blue", 0)) || !"!ready".equals(DfUiSlash.bang("ready", 0))) { ar++; fail("arena server: /arena and /ready must become ! lines"); }
            DfUiArena.onLine("in");
            boolean in1 = DfUiArena.in;
            DfUiArena.onLine("out");
            if (!in1 || DfUiArena.in) { ar++; fail("[arena] in / out"); }
            DfUiArena.seen = false;       // back to a normal server for the rest of the simulation
            if (ar == 0) ok("before any [arena] line: no state, /arena and /ready not intercepted (stock unknown command), reagent hook inert; after one: /arena, /ready, in/out work");
        }

        System.out.println("4b. game mode registry (Source/notes/game_mode_protocol.md): nothing on a server that never sent [mode] hello");
        {
            int gm = 0;
            long t0 = 1000000L;
            if (DfUiMode.active || DfUiMode.mapOn || !DfUiMode.teams.isEmpty() || !DfUiMode.windowOps.isEmpty() || DfUiMode.nextLine(t0) != null) { gm++; fail("mode state without any [mode] line"); }
            if (DfUiModeHud.wanted() || DfUiMode.ruleOn("free_reagents", 0f, 0f, 0f, true)) { gm++; fail("HUD / rule on a normal server"); }
            if (DfUiSlash.bang("arena join red", 0) != null) { gm++; fail("/arena intercepted on a normal server"); }
            if (!poolStrings(new File(UI + "/em.class")).contains("DfUiMode")) { gm++; fail("em does not hand [mode] lines to DfUiMode"); }
            if (!poolStrings(new File(UI + "/bfg.class")).contains("DfUiMode") || !poolStrings(new File(UI + "/DfUiArenaRules.class")).contains("DfUiMode")) { gm++; fail("map view / reagent hook not on DfUiMode"); }
            if (!"hello 1 arena The Black Ring".equals(DfUiMode.machine("x [mode] hello 1 arena The Black Ring")) || DfUiMode.machine("[recall] status") != null) { gm++; fail("machine line detection"); }
            DfUiMode.onLine("rule free_reagents on", t0);              // a stray line before hello: ignored
            DfUiMode.onLine("open teampick", t0);
            if (DfUiMode.active || DfUiMode.ruleOn("free_reagents", 0f, 0f, 0f, true) || !DfUiMode.windowOps.isEmpty()) { gm++; fail("a line before hello switched something on"); }
            String[] snap = {"hello 1 arena The Black Ring", "team red DC4A3C Red team", "team blue 3B82F6 Blue team",
                "zone ring circle 7680.0 -10752.0 46.0 218.0 236.0 sealed", "map 7680.0 -10752.0 200.0",
                "rule free_reagents zone:ring", "rule free_ammo off", "me team=red ready=1 vote=tvt in=0 gm=0 future=7",
                "state phase=idle next=tvt why=majority ok=1 type=none tvt=2 ffa=1 ready=2 members=3 red=2 blue=1 auto=42 left=0 last=tvt minffa=2 minteam=1 matches=4",
                "roster red 1/2 Ealna Wrothtorpe:RT", "roster red 2/2 Lee Lee:F", "roster blue 1/1 Third One:RTX", "frobnicate 1 2", "open teamstone red"};
            for (String l : snap) DfUiMode.onLine(l, t0);
            String ack = DfUiMode.nextLine(t0);
            if (!DfUiMode.active || !"arena".equals(DfUiMode.modeId) || !"The Black Ring".equals(DfUiMode.title) || !"!mode hello 1".equals(ack)) { gm++; fail("hello: " + DfUiMode.modeId + " / " + DfUiMode.title + " / ack " + ack); }
            if (DfUiMode.teams.size() != 2 || DfUiMode.team("red").rgb != 0xDC4A3C || !"Blue team".equals(DfUiMode.team("blue").label)) { gm++; fail("teams"); }
            if (!DfUiMode.ruleOn("free_reagents", 7690f, 225f, -10750f, true) || DfUiMode.ruleOn("free_reagents", 7690f, 225f, -10650f, true) || DfUiMode.ruleOn("free_ammo", 7690f, 225f, -10750f, true)) { gm++; fail("zone rule"); }
            if (!DfUiMode.mapOn || DfUiMode.mapR != 200f) { gm++; fail("map"); }
            if (DfUiMode.roster("red").size() != 2 || DfUiMode.readyCount("red") != 1 || DfUiMode.roster("blue").size() != 1 || !"red".equals(DfUiMode.myTeam()) || !DfUiMode.meReady()) { gm++; fail("roster / me"); }
            if (DfUiMode.windowOps.size() != 1 || !"teamstone".equals(((String[])DfUiMode.windowOps.getFirst())[1])) { gm++; fail("open window"); }
            if (!"!arena join red".equals(DfUiSlash.bang("arena join red", 0))) { gm++; fail("/arena on an arena-mode server"); }
            if (!DfUiMode.startLine(t0 + 2000L).contains("in 40 s")) { gm++; fail("auto start countdown: " + DfUiMode.startLine(t0 + 2000L)); }
            DfUiMode.ready(false);
            DfUiMode.ready(true);                                     // the last click wins
            if (DfUiMode.nextLine(t0 + 100L) != null || !"!mode ready on".equals(DfUiMode.nextLine(t0 + 1300L))) { gm++; fail("send queue spacing / last click wins"); }
            DfUiMode.onLine("bye", t0);
            if (DfUiMode.active || DfUiMode.mapOn || !DfUiMode.teams.isEmpty() || DfUiSlash.bang("arena join red", 0) != null) { gm++; fail("bye must drop everything"); }
            DfUiMode.reset();
            DfUiMode.windowOps.clear();
            if (gm == 0) ok("before [mode] hello: nothing on (no rule, map, HUD, window, /arena); stray lines ignored; hello -> ack, teams, zone rule in/out, map, rosters in parts, me, open; unknown verbs / keys ignored; send queue 1.2 s, last click wins; bye -> normal again");
        }

        System.out.println("4n. city build rights: read-only City Builder (ui_overhaul 5j, API notes/holdings_impl.md 9)");
        {
            int cb = 0;
            if (DfUiCityRights.viewOnly()) { cb++; fail("unknown state must not be view only"); }
            if (!"status clan=1".equals(DfUiCityRights.machine("[citybuild] status clan=1")) || DfUiCityRights.machine("City building in X") != null) { cb++; fail("machine line detection"); }
            DfUiCityRights.onLine("status clan=1 rank=1 min=5 can=0 leader=0 mayor=0 default=1 name=Builders Guild");
            if (!DfUiCityRights.viewOnly() || DfUiCityRights.rank != 1 || DfUiCityRights.min != 5 || !"Builders Guild".equals(DfUiCityRights.clan)) { cb++; fail("status parse: rank " + DfUiCityRights.rank + " clan " + DfUiCityRights.clan); }
            if (!DfUiCityRights.why().equals("Your rank (Recruit) can only look: in Builders Guild Lieutenant and above can build. Ask your clan leader.")) { cb++; fail("why: " + DfUiCityRights.why()); }
            DfUiCityRights.onLine("status clan=1 rank=5 min=4 can=1 leader=0 mayor=0 default=0 name=Builders Guild");
            if (DfUiCityRights.viewOnly()) { cb++; fail("can=1 must clear view only"); }
            DfUiCityRights.onLine("refused rank min=10 rank=9");
            if (!DfUiCityRights.viewOnly() || !DfUiCityRights.rule().equals("only the clan leader")) { cb++; fail("refusal parse: " + DfUiCityRights.rule()); }
            java.util.List<String> emp2 = poolStrings(new File(UI + "/em.class")), cbp = poolStrings(new File(UI + "/DfUiCityBuilder.class"));
            if (!emp2.contains("DfUiCityRights") || !cbp.contains("DfUiCityRights")) { cb++; fail("wiring: em hides [citybuild] lines / DfUiCityBuilder reads DfUiCityRights"); }
            if (cb == 0) ok("[citybuild] status / refused parsed; can=0 -> view only (no Build button, rule in words), can=1 clears it; em + City Builder wired");
        }

        System.out.println("4l. world map: points of interest + spawn markers (ui_overhaul 6g)");
        {
            DfUiMapData wm = new DfUiMapData();
            long w0 = System.currentTimeMillis();
            try {
                wm.read(new File(ROOT + "/data/dev/dfdata/xml-files"));
            } catch (Exception e) {
                fail("DfUiMapData.read: " + e);
            }
            long wms = System.currentTimeMillis() - w0;
            int[] kc = new int[DfUiMapData.LAYERS];
            for (Object o : wm.pois) kc[((DfUiMapData.Poi) o).kind]++;
            boolean caps = kc[DfUiMapData.CAPITAL] == 6;
            for (Object o : wm.pois) {
                DfUiMapData.Poi q = (DfUiMapData.Poi) o;
                if (q.kind == DfUiMapData.CAPITAL && (q.race < 0 || q.name.length() == 0)) caps = false;
            }
            if (caps && kc[DfUiMapData.RACIAL] >= 30 && kc[DfUiMapData.CLAN] >= 40 && kc[DfUiMapData.HAMLET] >= 50 && kc[DfUiMapData.DUNGEON] >= 25 && kc[DfUiMapData.CHAOS] >= 60)
                ok("data: " + kc[0] + " capitals, " + kc[1] + " racial cities, " + kc[2] + " clan cities, " + kc[3] + " hamlets, " + kc[4] + " dungeon entrances, " + kc[5] + " chaos bindstones (" + wms + " ms with the spawns)");
            else fail("POI counts " + java.util.Arrays.toString(kc));
            int noMobs = 0, under = 0;
            for (Object o : wm.spawns) {
                DfUiMapData.Spawn q = (DfUiMapData.Spawn) o;
                if (q.mobs.length == 0) noMobs++;
            }
            if (wm.spawns.size() >= 1500 && noMobs == 0) ok("spawns: " + wm.spawns.size() + " surface spawn points, every one with its monsters, how many and the respawn delay");
            else fail("spawns " + wm.spawns.size() + ", without monsters " + noMobs);
            // clustering: four points in one 40 px cell -> one badge; three -> three dots; zoomed in -> all singles
            float[] cx = {5, 10, 15, 20, 100, 105, 110, 300}, cy = {5, 10, 15, 20, 100, 105, 110, 300};
            java.util.List g1 = DfUiMapData.cluster(cx, cy, 8, 40, false), g2 = DfUiMapData.cluster(cx, cy, 8, 40, true);
            int big = 0;
            for (Object o : g1) if (((int[]) o).length > 1) big++;
            if (g1.size() == 5 && big == 1 && g2.size() == 8) ok("clusters: 4 in a cell = one count badge, 3 = their own dots, zoomed in = every point");
            else fail("cluster: " + g1.size() + " groups, " + big + " badges, singles " + g2.size());
            boolean lab = DfUiMapData.labelled(DfUiMapData.CAPITAL, 0.01f) && !DfUiMapData.labelled(DfUiMapData.CLAN, 0.03f) && DfUiMapData.labelled(DfUiMapData.CLAN, 0.06f)
                    && !DfUiMapData.labelled(DfUiMapData.HAMLET, 0.1f) && DfUiMapData.labelled(DfUiMapData.HAMLET, 0.25f) && !DfUiMapData.labelled(DfUiMapData.CHAOS, 1f);
            java.util.List kept = new java.util.ArrayList();
            boolean dec = DfUiMapData.free(kept, 0, 0, 50, 16) && !DfUiMapData.free(kept, 40, 10, 50, 16) && DfUiMapData.free(kept, 0, 16, 50, 16);
            if (lab && dec && "4-8 min".equals(DfUiMapData.respawn(4f, 8f)) && "2 min".equals(DfUiMapData.respawn(2f, 2f)))
                ok("labels: capitals always, cities from 0.05 px/m, the rest from 0.2, never two over each other; respawn \"4-8 min\"");
            else fail("labels " + lab + " declutter " + dec + " respawn " + DfUiMapData.respawn(4f, 8f));
            java.util.List path = java.util.Arrays.asList(new String[]{"resource", "r_fauna", "r_monsters", "r_grounded monsters", "r_undead", "r_ghosts", "r_elfshade"});
            if (DfUiMapData.family(path) == 1) ok("families: the resource-tree group decides the colour (r_Undead -> Undead)"); else fail("family " + DfUiMapData.family(path));
            String O2 = UI + "/";
            java.util.List<String> bp = poolStrings(new File(O2 + "bfg.class"));
            if (bp.contains("DfUiWorldMapView") && bp.contains("DfUiMapLegend")) ok("bfg (the world map) builds DfUiWorldMapView and the legend");
            else fail("bfg does not build the new world map view");
        }
        System.out.println("4m. knocked-down prompt (notes/gank_mode.md)");
        {
            // hts gives start 100, release 103, end 400 (DfGank defaults: down 300 s, release after 3 s)
            String a = DfUiDowned.lineText(100.0, 103.0, 400.0, "SPACE");
            String b = DfUiDowned.lineText(101.2, 103.0, 400.0, "SPACE");
            String c = DfUiDowned.lineText(103.0, 103.0, 400.0, "SPACE");
            String d = DfUiDowned.lineText(399.9, 103.0, 400.0, "F");
            String e = DfUiDowned.lineText(440.0, 103.0, 400.0, "SPACE");
            boolean texts = a.equals("Release in 3 s  |  you bleed out in 5:00") && b.equals("Release in 2 s  |  you bleed out in 4:59")
                && c.equals("Press SPACE to release and respawn  |  you bleed out in 4:57") && d.equals("Press F to release and respawn  |  you bleed out in 0:01")
                && e.equals("Press SPACE to release and respawn  |  you bleed out in 0:00");
            if (texts) ok("lines: \"" + a + "\" -> \"" + c + "\" -> ... 0:00");
            else fail("downed lines: [" + a + "] [" + b + "] [" + c + "] [" + d + "] [" + e + "]");
            if (!DfUiDowned.spaceOnButton()) ok("Space on a focused button is left alone while not knocked down (kpx presses the button)");
            else fail("spaceOnButton() takes Space while not knocked down");
            if (poolStrings(new File(UI + "/kpx.class")).contains("DfUiDowned") && "!recall release".equals(DfUiDowned.RELEASE_LINE))
                ok("kpx (a focused button's Space) asks DfUiDowned first; the release request is \"!recall release\"");
            else fail("kpx does not ask DfUiDowned / wrong release line");
            boolean keys = "SPACE".equals(DfUiDowned.keyName("Keyboard:SPACE")) && "SPACE".equals(DfUiDowned.keyName(""))
                && "SPACE".equals(DfUiDowned.keyName(null)) && "LEFT_SHIFT+X".equals(DfUiDowned.keyName("Keyboard:LEFT_SHIFT+Keyboard:X"))
                && "M4".equals(DfUiDowned.keyName("Mouse:BUTTON_3"));
            if (keys) ok("key name from the Jump binding: Keyboard:SPACE -> SPACE, unbound -> SPACE, Mouse:BUTTON_3 -> M4");
            else fail("downed key names: " + DfUiDowned.keyName("Keyboard:SPACE") + " " + DfUiDowned.keyName("Keyboard:LEFT_SHIFT+Keyboard:X") + " " + DfUiDowned.keyName("Mouse:BUTTON_3"));
            DfUiDowned.bar(100.0, 103.0, 130.0);
            boolean on = DfUiDowned.active && DfUiDowned.releaseAt == 103.0;
            DfUiDowned.bar(100.0, 160.0, 130.0);      // an old server: release after the end -> the prompt counts to the end
            boolean clamp = DfUiDowned.releaseAt == 130.0;
            DfUiDowned.bar(0.0, 0.0, 0.0);
            boolean off = !DfUiDowned.active;
            if (on && clamp && off) ok("bar data: on with the release time, release after the end clamped, end 0 = off");
            else fail("downed bar: on " + on + " clamp " + clamp + " off " + off);
            String O3 = UI + "/";
            if (poolStrings(new File(O3 + "hts.class")).contains("DfUiDowned") && poolStrings(new File(O3 + "dpx.class")).contains("DfUiDowned"))
                ok("hts (case 3 = knocked-down bar) feeds DfUiDowned, dpx (bgs refresh) shows / hides it");
            else fail("hts / dpx do not call DfUiDowned");
        }
        System.out.println("5. rebrand");
        for (Field f : theme.getFields()) {
            if (f.getName().startsWith("BRAND_") && f.getType() == String.class) {
                String path = (String) f.get(null);
                int[] d = dds(new File(TEX + path));
                int bw = theme.getField(f.getName() + "_W").getInt(null), bh = theme.getField(f.getName() + "_H").getInt(null);
                if (d != null && d[0] == bw && d[1] == bh && d[2] == 1) ok(f.getName() + " " + path + " " + bw + "x" + bh); else fail(f.getName() + " " + path + ": " + (d == null ? "missing" : d[0] + "x" + d[1]));
            }
        }
        String game = (String) theme.getField("GAME_NAME").get(null);
        Object eNS = Class.forName("eab", true, cl).getField("eNS").get(null);
        String shown = (String) eNS.getClass().getMethod("h").invoke(eNS);
        if (shown.equals(game) && game.equals("Darkfall Infinite")) ok("eab.eNS (window title / login) = " + shown); else fail("eab.eNS = " + shown);

        hotbarLayout();
        loadingScreen();
        skillExt();

        System.out.println((failures == 0 ? "ALL OK" : failures + " FAILURES") + ", " + warnings + " warnings about the game's own art");
        System.exit(failures == 0 ? 0 : 1);
    }

    /**
     * 7. loading screen (erm + DfUiLoadingLayout, Source/notes/loading_screen.md): the textures erm names exist as DXT5
     * powers of two with mipmaps (art_00 / tip_00 at least: erm counts them at run time), and for 30 screen sizes from
     * 1024x600 to 3840x2160 x 4 stages x 40 moments the layout keeps every overlay on screen, the tip clear of the step
     * label and of the wordmark, the light on the bar inside the running step, and the art covering the whole screen
     * at its own 3:2 aspect (never stretched).
     */
    /**
     * 4n + 4o (2026-10-22, ui_overhaul.md 5i). The Spells & skills list of Action Bar Settings: every skill of the game's skill
     * tree runs through DfUiAbilityGroups.group(); the collapsible layout, the remembered open groups and the window's
     * wiring. Then the two action bar fixes of the same day: bar 1 follows the active set (Shift+1..0) and the bar's keys
     * reach the action system while the cursor is out (gze whitelist).
     */
    static void abilityGroups(ClassLoader cl) {
        System.out.println("4n. Spells & skills list: groups from the skill tree, collapsible layout, remembered groups");
        try {
            org.w3c.dom.Document doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(new File(ROOT + "/data/dev/dfdata/xml-files/gamelogicinfo/skilltree.xml"));
            List<String[]> leaves = new ArrayList<String[]>();
            walkTree(doc.getDocumentElement(), new ArrayList<String>(), leaves);
            Map<String, Integer> spellG = new java.util.TreeMap<String, Integer>(), skillG = new java.util.TreeMap<String, Integer>();
            Set<String> schools = new TreeSet<String>();
            int bad = 0, n = 0;
            for (String[] up : leaves) {
                int sp = indexOf(up, "s_Spells"), sk = Math.max(indexOf(up, "s_Skills"), indexOf(up, "s_Other Skills"));
                if (sp < 0 && sk < 0 || sp == 1) continue;   // s_Test / the root; sp == 1: an empty school node (Divine, Ritual)
                boolean spell = sp >= 0;
                String g = DfUiAbilityGroups.group(up, spell);
                n++;
                Map<String, Integer> m = spell ? spellG : skillG;
                m.put(g, m.containsKey(g) ? m.get(g) + 1 : 1);
                if (spell && sp >= 2) schools.add(DfUiAbilityGroups.clean(up[sp - 1]));
                if (g.equals("Other skills") || g.equals("Skills") || g.equals("Spells") || g.length() == 0) { bad++; if (bad < 5) fail("no group for " + up[0] + " (" + g + ")"); }
            }
            if (bad == 0 && spellG.keySet().equals(schools))
                ok(n + " skills / spells of skilltree.xml grouped; spells by the " + schools.size() + " schools under s_Spells: " + spellG.keySet());
            else fail("spell groups " + spellG.keySet() + " vs schools " + schools + ", " + bad + " ungrouped");
            System.out.println("       skill types (" + skillG.size() + "): " + skillG.keySet());
            String[][] expect = {{"s_Fireball", "Fire Magic"}, {"s_Stamina to Health", "Lesser Magic"}, {"s_Defensive Stance", "Melee Skills"},
                {"s_Jump", "General Skills"}, {"s_Walk", "Basic Movement Skills"}, {"s_Stealth", "Stealth Skills"}, {"s_Crouch", "Positioning Skills"},
                {"s_Throwing", "Thrown Weapons"}, {"s_Bindstone Recall", "Magic Skills"}};
            int eb = 0;
            for (String[] e : expect) {
                String got = null;
                for (String[] up : leaves) if (indexOf(up, e[0]) >= 0) { got = DfUiAbilityGroups.group(up, indexOf(up, "s_Spells") >= 0); break; }
                if (!e[1].equals(got)) { eb++; fail(e[0] + " -> " + got + ", expected " + e[1]); }
            }
            // whole subtrees: every leaf under a weapon type / archery / harvesting lands in that type
            String[][] sub = {{"s_Sword Skills", "Sword Skills"}, {"s_Archery Skills", "Archery Skills"}, {"s_Harvesting Skills", "Harvesting Skills"},
                {"s_Club and Mace Skills", "Club and Mace Skills"}, {"s_Manufacturing Skills", "Crafting Skills"}};
            for (String[] e : sub) {
                int cnt = 0;
                for (String[] up : leaves) if (indexOf(up, e[0]) > 0) { cnt++; if (!e[1].equals(DfUiAbilityGroups.group(up, false))) { eb++; fail(up[0] + " under " + e[0] + " -> " + DfUiAbilityGroups.group(up, false)); break; } }
                if (cnt == 0) { eb++; fail(e[0] + " not in the tree"); }
            }
            if (eb == 0) ok("types: Fireball -> Fire Magic, Defensive Stance -> Melee Skills, Walk -> Basic Movement Skills, every Sword / Archery / Harvesting / Club and Mace leaf in its type, Manufacturing -> Crafting Skills");
            // the refinement names exist in the tree; the weapon types are the game's Skills window ones
            Set<String> treeNames = new java.util.HashSet<String>();
            for (String[] up : leaves) for (String s : up) treeNames.add(s);
            String layout = readText(new File(ROOT + "/data/dev/dfdata/xml-files/client/gui/skilllayouttree.xml"));
            int miss = 0;
            for (String r : DfUiAbilityGroups.REFINE) if (!treeNames.contains(r)) { miss++; fail("REFINE " + r + " is not a node of skilltree.xml"); }
            for (String r : DfUiAbilityGroups.LAYOUT_WEAPONS) if (layout.indexOf("\"" + r + "\"") < 0) { miss++; fail(r + " is not in skilllayouttree.xml"); }
            if (miss == 0) ok(DfUiAbilityGroups.REFINE.length + " finer skill types are tree nodes; the " + DfUiAbilityGroups.LAYOUT_WEAPONS.length + " weapon types are the game's Skills window ones (skilllayouttree.xml)");
        } catch (Throwable t) { fail("skill tree grouping: " + t); }

        // layout: 3 groups of 5, 2, 7 items, 3 columns, header 30, row 40, gap 6
        try {
            String[] keys = {"S:A", "S:A", "S:A", "S:A", "S:A", "S:B", "S:B", "K:C", "K:C", "K:C", "K:C", "K:C", "K:C", "K:C"};
            Set<String> open = new java.util.HashSet<String>(), hidden = new java.util.HashSet<String>();
            List<?> r0 = DfUiAbilityGroups.layout(keys, open, false, hidden, 3, 30, 40, 6);
            int h0 = ((int[]) r0.get(r0.size() - 1))[3];
            boolean closed = r0.size() == 4 && h0 == 3 * 36 && ((int[]) r0.get(0))[2] == 5 && ((int[]) r0.get(2))[2] == 7;
            open.add("S:A");
            List<?> r1 = DfUiAbilityGroups.layout(keys, open, false, hidden, 3, 30, 40, 6);
            int h1 = ((int[]) r1.get(r1.size() - 1))[3];
            int[] last = (int[]) r1.get(5);                      // 5th item of A: second row, column 1
            boolean one = r1.size() == 4 + 5 && h1 == 3 * 36 + 4 + 2 * 40 && last[0] == 1 && last[2] == 1 && last[3] == 30 + 4 + 40;
            List<?> r2 = DfUiAbilityGroups.layout(keys, open, true, hidden, 3, 30, 40, 6);   // searching: all open
            hidden.add("S:B");
            List<?> r3 = DfUiAbilityGroups.layout(keys, open, true, hidden, 3, 30, 40, 6);   // B closed for this search
            boolean search = r2.size() == 4 + 14 && r3.size() == 4 + 12;
            if (closed && one && search) ok("layout: closed = one 30 px header per group with its count; an open group adds its rows (3 columns, 40 px); a search opens every group except those closed for it");
            else fail("layout closed " + closed + " (" + r0.size() + ", " + h0 + ") one " + one + " (" + r1.size() + ", " + h1 + ") search " + search);
            Set<String> back = new java.util.HashSet<String>();
            String enc = DfUiAbilityGroups.encode(java.util.Arrays.asList("S:Air Magic", "K:Club and Mace Skills", "bad|key"));
            DfUiAbilityGroups.decode(enc, back);
            if (back.size() == 2 && back.contains("S:Air Magic") && back.contains("K:Club and Mace Skills") && "1 spell".equals(DfUiAbilityGroups.countText(1, true)) && "12 skills".equals(DfUiAbilityGroups.countText(12, false)))
                ok("open groups round-trip through the saved text \"" + enc + "\"; header counts \"1 spell\", \"12 skills\"");
            else fail("encode/decode: " + enc + " -> " + back);
        } catch (Throwable t) { fail("layout: " + t); }

        // the window: viewport list, no pager, Expand / Collapse all, the groups persisted by the bar
        try {
            String O = UI + "/";
            List<String> bs = new ArrayList<String>();
            for (File cf : new File(O).listFiles()) if (cf.getName().startsWith("DfUiBarSettings") && cf.getName().endsWith(".class")) bs.addAll(poolStrings(cf));
            List<String> hb = poolStrings(new File(O + "DfUiHotbar.class"));
            boolean wiring = bs.contains("cvv") && bs.contains("esa") && bs.contains("DfUiAbilityGroups") && bs.contains("Expand all") && bs.contains("Collapse all")
                    && !bs.contains("abPage") && hb.contains("AbOpen") && hb.contains("AbFilter") && hb.contains("restoreState");
            Class<?> s = Class.forName("DfUiBarSettings", false, cl);
            int head = s.getDeclaredField("AB_HEAD").getInt(null), row = s.getDeclaredField("AB_ROW").getInt(null);
            if (wiring && head == 30 && row == 40) ok("window: the list is a scrolling viewport (cvv, wheel / scrollbar, offset kept via esa), no pages; Expand all / Collapse all; AbOpen + AbFilter saved with the bar");
            else fail("window wiring " + wiring + " head " + head + " row " + row);
        } catch (Throwable t) { fail("window wiring: " + t); }
    }

    static void hotbarFixes(ClassLoader cl) {
        System.out.println("4o. Action bar fixes 2026-10-22 (player report): Shift+1..0 redraws bar 1; slot keys work with the cursor out");
        try {
            String O = UI + "/";
            // BUG 2: Lee's case. Set 1 uses the row keys 1..0; set 2 has its own keys Q 2 F E R Z on slots 1-6.
            String[] rowKeys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
            String[][] own = new String[10][10];
            for (String[] c : own) java.util.Arrays.fill(c, "");
            String[] set2 = {"Q", "2", "F", "E", "R", "Z"};
            for (int r = 0; r < set2.length; r++) own[1][r] = set2[r];
            int active = 1;                                         // Shift+2
            String before = badges(own, rowKeys, 0, active);         // the old grid kept showing set 1
            int shown = DfUiHotbar.followsActive(0, active);
            String after = badges(own, rowKeys, shown, active);
            String arrows = badges(own, rowKeys, 1, 1);              // what the < > arrows showed
            if (before.replace(",", "").length() == 0 && shown == 1 && after.equals(arrows) && after.startsWith("Q,2,F,E,R,Z"))
                ok("Shift+2 reproduced: the old grid drew set 1 with no labels \"" + before + "\"; now bar 1 follows -> set 2 \"" + after + "\" = what the arrows showed");
            else fail("set follow: before \"" + before + "\" shown " + shown + " after \"" + after + "\" arrows \"" + arrows + "\"");
            List<String> hb = new ArrayList<String>();
            for (File cf : new File(O).listFiles()) if (cf.getName().startsWith("DfUiHotbar") && !cf.getName().startsWith("DfUiHotbarL") && cf.getName().endsWith(".class")) hb.addAll(poolStrings(cf));
            List<String> lto = poolStrings(new File(O + "lto.class"));
            if (hb.contains("setChanged") && hb.contains("followActiveSet") && hb.contains("aun") && lto.contains("cv") && !lto.contains("cw"))
                ok("bar: the active-set event rebuilds bar 1 on the next frame (setChanged -> followActiveSet); a click fires its slot (lxf.cv) without switching the active set");
            else fail("set-follow wiring: setChanged " + hb.contains("setChanged") + " follow " + hb.contains("followActiveSet") + " lto cv " + lto.contains("cv") + " cw " + lto.contains("cw"));
            // BUG 1: the GUI-mode whitelist of the input router
            List<?> acts = DfUiGuiModeKeys.actions();
            Class<?> fti = Class.forName("fti", true, cl);
            List<?> gsu = (List<?>) fti.getField("gSU").get(null);
            Object[] rows = (Object[]) fti.getField("gSv").get(null), cols = (Object[]) fti.getField("gSu").get(null);
            Object[][] slots = (Object[][]) fti.getField("gSw").get(null);
            int has = 0;
            for (Object o : rows) if (acts.contains(o)) has++;
            for (Object o : cols) if (acts.contains(o)) has++;
            for (Object[] c : slots) for (Object o : c) if (acts.contains(o)) has++;
            boolean nav = acts.contains(fti.getField("gSq").get(null)) && acts.contains(fti.getField("gSt").get(null));
            List<String> gz = poolStrings(new File(O + "gze.class"));
            if (acts.containsAll(gsu) && has == 120 && nav && gz.contains("DfUiGuiModeKeys") && new File(O + "gze.class").isFile())
                ok("cursor out (GUI mode): gze lets " + acts.size() + " actions' keys through = the game's " + gsu.size() + " + row keys 1..0, 100 slot keys, Shift+1..0, prev / next");
            else fail("GUI-mode keys: " + acts.size() + " actions, hotbar " + has + "/120, nav " + nav + ", gze uses list " + gz.contains("DfUiGuiModeKeys"));
        } catch (Throwable t) { fail("hotbar fixes: " + t); }
    }

    static String badges(String[][] own, String[] rowKeys, int col, int active) {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < 10; r++) sb.append(r > 0 ? "," : "").append(DfUiKeys.badge(own[col][r], rowKeys[r], col, active));
        return sb.toString();
    }

    static void walkTree(org.w3c.dom.Element e, List<String> path, List<String[]> leaves) {
        String name = null;
        List<org.w3c.dom.Element> kids = new ArrayList<org.w3c.dom.Element>();
        for (org.w3c.dom.Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (!(c instanceof org.w3c.dom.Element)) continue;
            org.w3c.dom.Element ce = (org.w3c.dom.Element) c;
            if (ce.getTagName().equals("SFName")) {
                for (org.w3c.dom.Node v = ce.getFirstChild(); v != null; v = v.getNextSibling())
                    if (v instanceof org.w3c.dom.Element) name = ((org.w3c.dom.Element) v).getAttribute("Value");
            } else if (ce.getTagName().equals("SFListItem")) kids.add(ce);
        }
        List<String> p = path;
        if (name != null) { p = new ArrayList<String>(path); p.add(0, name); }
        if (kids.isEmpty() && name != null) { leaves.add(p.toArray(new String[p.size()])); return; }
        for (org.w3c.dom.Element k : kids) walkTree(k, p, leaves);
    }

    static int indexOf(String[] a, String s) {
        for (int i = 0; i < a.length; i++) if (s.equals(a[i])) return i;
        return -1;
    }

    static String readText(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        DataInputStream in = new DataInputStream(new FileInputStream(f));
        try { in.readFully(b); } finally { in.close(); }
        return new String(b, "UTF-8");
    }

    /** 4p (2026-10-23, admin_menu.md 11): the admin window v4 - tasks, command lines, prefs, replies tap, player package */
    static void adminWindow(ClassLoader cl) {
        System.out.println("4p. Admin window v4 (tasks, lines, prefs, server replies; never in the player package)");
        try {
            int bad = 0, gates = 0;
            Set<String> views = new TreeSet<String>();
            for (String[] t : dfadmin.Tasks.TASKS) {
                views.add(t[1]);
                for (String w : dfadmin.Tasks.gates(t)) {
                    gates++;
                    if (dfadmin.CommandTable.byWord(w) == null) { bad++; fail("task " + t[0] + " gates on unknown command " + w); }
                }
            }
            int empty = 0;
            for (String[] v : dfadmin.Tasks.VIEWS) if (!v[0].equals("actions") && !v[0].equals("all") && dfadmin.Tasks.forView(v[0]).isEmpty()) { empty++; fail("view " + v[0] + " has no task"); }
            if (bad == 0 && empty == 0) ok(dfadmin.Tasks.TASKS.length + " task cards in " + views.size() + " topics; their " + gates + " gate commands all exist in the command table");
        } catch (Throwable t) { fail("tasks: " + t); }
        try {
            String[][] expect = {
                {dfadmin.TaskLines.giveItem("r_Long Sword", 1), "equip \"r_Long Sword:1\""},
                {dfadmin.TaskLines.teleport(4776.5f, 233f, -2633f), "gm_teleport_to_position [4776.5, 233.0, -2633.0]"},
                {dfadmin.TaskLines.bang("attributes 100"), "say '!attributes 100'"},
                {dfadmin.TaskLines.chat("it's"), "say 'it\\'s'"},
                {dfadmin.TaskLines.access("Player Two", dfadmin.Tiers.levelFor(dfadmin.Tiers.GM)), "adm_set_player_access_level \"Player Two\" GAME_MASTER_15"},
                {dfadmin.ServerCommands.line("!attributes", "100 Jane Doe"), "say '!attributes 100 Jane Doe'"},
                {dfadmin.ServerCommands.line("/attributes", "max"), "attributes max"},
                {String.valueOf(dfadmin.TaskLines.spawn("r_Goblin Scout", 3, false)), "[spawn_monster \"r_Goblin Scout\", spawn_monster \"r_Goblin Scout\", spawn_monster \"r_Goblin Scout\"]"},
                {String.valueOf(dfadmin.TaskLines.spawn("r_Goblins", 3, true)), "[spawn_monsters r_Goblins]"},
                {String.valueOf(dfadmin.TaskLines.skills(100)), "[skill_add_all 100, skill_set_level_for_all 100]"},
                {String.valueOf(dfadmin.TaskLines.count("5000", 1, dfadmin.TaskLines.MAX_QTY)), "1000"},
                {String.valueOf(dfadmin.TaskLines.destructive("clear_inventory") && dfadmin.TaskLines.destructive("tier") && dfadmin.TaskLines.destructive("ban") && !dfadmin.TaskLines.destructive("give_item")), "true"},
            };
            int bad = 0;
            for (String[] e : expect) if (!e[0].equals(e[1])) { bad++; fail("line " + e[0] + " expected " + e[1]); }
            // every built line parses with the game's own tokenizer the way CommandLine round-trips (spawn name with a space)
            if (bad == 0) ok("task lines: equip \"name:qty\" (qty capped at 1000), teleport [x, y, z], !attributes as a chat line, quoted names, spawn x N / group once, destructive set");
        } catch (Throwable t) { fail("task lines: " + t); }
        try {
            dfadmin.AdminPrefs.PINS.clear();
            dfadmin.AdminPrefs.SPOTS.clear();
            dfadmin.FieldMemory.clearRecent();
            dfadmin.AdminPrefs.parse("pin\ttask:give\npin\tcmd:spawn_monster\nspot\tGoblin camp\t1.5\t200.0\t-3.0\nrecent\tequip \"r_Gold:10\"\nrecent\tgm_godmode true\nbogus\nspot\tbad\tx\ty\tz\n");
            String f = dfadmin.AdminPrefs.format();
            boolean ok = dfadmin.AdminPrefs.PINS.size() == 2 && dfadmin.AdminPrefs.SPOTS.size() == 1 && dfadmin.FieldMemory.recent().size() == 2
                    && dfadmin.FieldMemory.recent().get(0).equals("equip \"r_Gold:10\"") && f.indexOf("spot\tGoblin camp\t1.5\t200.0\t-3.0") >= 0;
            dfadmin.AdminPrefs.PINS.clear();
            dfadmin.AdminPrefs.SPOTS.clear();
            dfadmin.FieldMemory.clearRecent();
            dfadmin.AdminPrefs.parse(f);
            ok &= dfadmin.AdminPrefs.PINS.size() == 2 && dfadmin.AdminPrefs.SPOTS.size() == 1 && dfadmin.FieldMemory.recent().size() == 2;
            if (ok) ok("prefs file: pins, spots and recent lines round-trip; bad lines are skipped");
            else fail("prefs: " + f);
            dfadmin.AdminPrefs.PINS.clear();
            dfadmin.AdminPrefs.SPOTS.clear();
            dfadmin.FieldMemory.clearRecent();
        } catch (Throwable t) { fail("prefs: " + t); }
        try {
            DfUiChatTap.clear();
            DfUiChatTap.offer("Players found: Player Two", true, false);
            DfUiChatTap.offer("hello", false, false);
            DfUiChatTap.offer("old line", true, true);
            java.util.List<?> s = DfUiChatTap.snapshot(true, 10);
            String O = UI + "/";
            java.util.List<String> em = poolStrings(new File(O + "em.class"));
            java.util.List<String> tap = poolStrings(new File(O + "DfUiChatTap.class"));
            boolean clean = true;
            for (String x : tap) if (x.indexOf("dfadmin") >= 0 || x.indexOf("DfAdmin") >= 0) clean = false;
            if (s.size() == 1 && em.contains("DfUiChatTap") && clean) ok("server replies: em offers every incoming line to DfUiChatTap (server lines kept, history skipped); the tap names no admin class, so it may ship");
            else fail("chat tap: " + s.size() + " em " + em.contains("DfUiChatTap") + " clean " + clean);
            DfUiChatTap.clear();
            java.util.List<String> w = new ArrayList<String>();
            for (File cf : new File(O).listFiles()) if (cf.getName().startsWith("DfAdminWindow") && cf.getName().endsWith(".class")) w.addAll(poolStrings(cf));
            String[] need = {"DfUiChatTap", "dfadmin/AdminPrefs", "dfadmin/Tasks", "dfadmin/TaskLines", "dfadmin/Actions", "dfadmin/Tiers", "dfadmin/ServerCommands",
                "DfUiMapData", "esa", "cvv", "Click again to confirm", "? How it works", "gm_list_players ", "Player actions"};
            int miss = 0;
            for (String n : need) if (!w.contains(n)) { miss++; fail("DfAdminWindow lacks " + n); }
            if (miss == 0) ok("window: task cards, scrolling list, confirm-twice buttons, How it works, replies pane, map places / spawn spots");
        } catch (Throwable t) { fail("chat tap / window: " + t); }
    }

    /** 4q (2026-10-23, admin_menu.md 12): access levels, the owner's staff tiers, the player-first actions, players untouched */
    static void adminTiers(ClassLoader cl) {
        System.out.println("4t. command permission table (command_levels.txt -> hwv registration levels)");
        {
            int bad = 0, player = 0, support = 0, gmOnly = 0, listed = 0, usable0 = 0, usable1 = 0, usable15 = 0, usable16 = 0;
            java.util.Set seen = new java.util.HashSet();
            for (Object o : dfadmin.CommandTable.all()) {
                dfadmin.Command cmd = (dfadmin.Command) o;
                int stock = cmd.levelOrdinal(), eff = DfCommandLevels.effective(cmd.word, stock), ov = DfCommandLevels.override(cmd.word);
                if (ov > 0) { listed++; seen.add(cmd.word); if (eff != ov) { bad++; fail("override not applied: " + cmd.word); } }
                else if (eff != stock) { bad++; fail("unlisted command changed: " + cmd.word); }
                if (stock == 0) { player++; if (eff != 0) { bad++; fail("player command changed: " + cmd.word); } }
                else if (eff < 1) { bad++; fail("staff command lowered to Player: " + cmd.word); }
                if (eff == 1) support++;
                if (eff == 15 && stock >= 16) gmOnly++;
                if (eff <= 0) usable0++;
                if (eff <= 1) usable1++;
                if (eff <= 15) usable15++;
                if (eff <= 16) usable16++;
            }
            if (listed != DfCommandLevels.size()) { bad++; fail("table names a command the game does not have: listed " + listed + " of " + DfCommandLevels.size()); }
            if (player != 57 || usable0 != 57) { bad++; fail("a level-0 account must keep exactly the 57 player commands, has " + usable0 + " (player " + player + ")"); }
            if (usable1 != 57 + support) { bad++; fail("support count " + usable1); }
            if (DfCommandLevels.effective("spawn_monster", 16) != 15 || DfCommandLevels.effective("gm_ban", 6) != 16 || DfCommandLevels.effective("adm_set_player_access_level", 16) != 16 || DfCommandLevels.effective("action_revive", 16) != 1) { bad++; fail("spot checks"); }
            if (bad == 0) ok("level 0 keeps exactly the 57 player commands; Support (1) gets " + support + " teleport / lookup / revive commands; GM (15) gets " + gmOnly + " more that the game keeps ADMIN-only (spawn, vitals, skills, ai_die, area message); bans, access changes, config_* stay Admin; " + listed + " table entries all name real commands; usable by level: 0 -> " + usable0 + ", 1 -> " + usable1 + ", 15 -> " + usable15 + ", 16 -> " + usable16);
        }

        System.out.println("4q. Access levels and staff tiers (Admin 16 / GM 15 / Support 1 / Player 0); player commands untouched");
        try {
            boolean al = dfadmin.AccessLevels.ordinal("TRAINEE") == 2 && dfadmin.AccessLevels.ordinal("NOOB") == 4 && dfadmin.AccessLevels.ordinal("EXPERIENCED") == 6
                    && dfadmin.AccessLevels.ordinal("SHIFTLEAD") == 8 && dfadmin.AccessLevels.ordinal("LEAD") == 10 && dfadmin.AccessLevels.ordinal("MASTER") == 15
                    && dfadmin.AccessLevels.ordinal("ADMIN") == 16 && dfadmin.AccessLevels.ordinal("GAME_MASTER_15") == 15;
            // against the real enum: every alias is the same object as its GAME_MASTER_xx constant
            Class<?> en = Class.forName("spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType", true, cl);
            boolean real = true;
            for (String[] a : dfadmin.AccessLevels.ALIASES) real &= ((Enum<?>) en.getField(a[0]).get(null)).ordinal() == Integer.parseInt(a[1]);
            for (int i = 0; i < dfadmin.AccessLevels.NAMES.length; i++) real &= ((Enum<?>) en.getField(dfadmin.AccessLevels.NAMES[i]).get(null)).ordinal() == i;
            int above = 0;
            for (Object o : dfadmin.CommandTable.all()) if (((dfadmin.Command) o).levelOrdinal() > 16) above++;
            if (al && real && above == 0) ok("level ordinals = the jar's enum (TRAINEE 2, NOOB 4, EXPERIENCED 6, SHIFTLEAD 8, LEAD 10, MASTER 15, ADMIN 16): an Admin passes all " + dfadmin.CommandTable.all().size() + " command gates");
            else fail("access levels: aliases " + al + " enum " + real + ", " + above + " gates above ADMIN");
        } catch (Throwable t) { fail("access levels: " + t); }
        try {
            boolean t = dfadmin.Tiers.of(16) == dfadmin.Tiers.ADMIN && dfadmin.Tiers.of(15) == dfadmin.Tiers.GM && dfadmin.Tiers.of(1) == dfadmin.Tiers.SUPPORT
                    && dfadmin.Tiers.of(0) == dfadmin.Tiers.PLAYER && dfadmin.Tiers.lock(dfadmin.Tiers.GM).equals("GM and above") && dfadmin.Tiers.lock(dfadmin.Tiers.ADMIN).equals("Admin only");
            for (int i = 0; i < dfadmin.Tiers.LEVELS.length; i++) t &= dfadmin.AccessLevels.ordinal(dfadmin.Tiers.LEVELS[i]) == dfadmin.Tiers.LEVEL_ORDINALS[i]
                    && dfadmin.Tiers.of(dfadmin.Tiers.LEVEL_ORDINALS[i]) == i;
            if (t) ok("tiers: Admin 16, GM 15, Support 1, Player 0 - each tier's level maps back to it; locks read \"GM and above\" / \"Admin only\"");
            else fail("tiers table");
            // the actions: commands exist; where the game's own gate is above the tier's level the server refuses (listed)
            int bad = 0;
            List<String> refuse = new ArrayList<String>();
            for (String[] a : dfadmin.Actions.ALL) {
                for (int m = 0; m < 2; m++) {
                    boolean me = m == 0;
                    if (me && a[4].equals("other") || !me && a[4].equals("me")) continue;
                    int tier = dfadmin.Actions.tier(a, me);
                    for (String w : dfadmin.Actions.commands(a, me)) {
                        dfadmin.Command c = dfadmin.CommandTable.byWord(w);
                        if (c == null) { bad++; fail("action " + a[0] + " sends unknown " + w); continue; }
                        if (c.levelOrdinal() > dfadmin.Tiers.LEVEL_ORDINALS[tier]) refuse.add(a[0] + (me ? "" : "(other)") + ": " + dfadmin.Tiers.name(tier) + " < game gate " + c.level + " of " + w);
                    }
                }
            }
            for (String[] tk : dfadmin.Tasks.TASKS) for (String w : dfadmin.Tasks.gates(tk)) {
                dfadmin.Command c = dfadmin.CommandTable.byWord(w);
                if (c != null && c.levelOrdinal() > dfadmin.Tiers.LEVEL_ORDINALS[dfadmin.Tasks.tier(tk)]) refuse.add(tk[0] + ": " + dfadmin.Tiers.name(dfadmin.Tasks.tier(tk)) + " < game gate " + c.level + " of " + w);
            }
            if (bad == 0) ok(dfadmin.Actions.ALL.length + " player actions + " + dfadmin.Tasks.TASKS.length + " cards send known commands; " + refuse.size() + " places where the server's own gate is stricter than the tier (listed):");
            for (String r : refuse) System.out.println("       server refuses: " + r);
        } catch (Throwable t) { fail("tiers / actions: " + t); }
        try {
            // a level-0 account: /admin is the only word the hook takes; every PLAYER command goes on to the game
            int players = 0, eaten = 0;
            for (Object o : dfadmin.CommandTable.all()) {
                dfadmin.Command c = (dfadmin.Command) o;
                if (!"PLAYER".equals(c.level)) continue;
                players++;
                if (DfAdminHook.intercept(null, c.word, "") || DfAdminHook.intercept(null, c.word + " x", "")) { eaten++; fail("the hook would swallow /" + c.word); }
            }
            if (eaten == 0 && players > 0) ok(players + " PLAYER-level commands (stuck, msg, emotes, waypoints, annotations, ...) pass the /admin hook untouched; the window opens for staff only (Tiers.PLAYER -> a note)");
            java.util.List<?> names = (java.util.List<?>) Class.forName("DfAdminWindow", true, cl).getDeclaredMethod("namesIn", String.class).invoke(null, "Players found: Player Two, Owner Character (2)");
            if (names.size() == 2 && names.get(0).equals("Player Two")) ok("player search: names are read from the server's reply (\"Player Two\", \"Owner Character\")");
            else fail("namesIn: " + names);
        } catch (Throwable t) { fail("player commands / names: " + t); }
    }

    static void loadingScreen() {
        System.out.println("4r. map sharing: clan / party dots, own marker, houses, share switch, bigger world map (ui_overhaul 6h)");
        try {
            int ms = 0;
            long t0 = 1000000L;
            DfUiMapDots.dots.clear();
            DfUiMapDots.onLine("full share=1 n=2 | c 50004 3696.5 -2687.6 Lea Leader | p 50005 100.0 -20.5 Bob Two Words", t0);
            if (DfUiMapDots.dots.size() != 2 || DfUiMapDots.share != 1) { ms++; fail("full line: " + DfUiMapDots.dots.size() + " dots share " + DfUiMapDots.share); }
            DfUiMapDots.Dot b = (DfUiMapDots.Dot) DfUiMapDots.dots.get(Integer.valueOf(50005));
            if (b == null || b.kind != 'p' || !"Bob Two Words".equals(b.name) || Math.abs(b.z + 20.5f) > 0.01f) { ms++; fail("party entry parsed wrong"); }
            DfUiMapDots.onLine("more | c 50006 1.0 2.0 Cy", t0);
            DfUiMapDots.onLine("delta | c 50004 3700.0 -2680.0 Lea Leader | - 50005", t0 + 2500);
            DfUiMapDots.Dot l = (DfUiMapDots.Dot) DfUiMapDots.dots.get(Integer.valueOf(50004));
            if (DfUiMapDots.dots.size() != 2 || l == null || Math.abs(l.x - 3700f) > 0.01f || DfUiMapDots.dots.containsKey(Integer.valueOf(50005))) { ms++; fail("more / delta / removal"); }
            DfUiMapDots.onLine("delta | p 50005 5.0 5.0 Bob Two Words", t0 + 2600);
            java.util.List vis = DfUiMapDots.visible(t0 + 3000);
            if (vis.size() != 3 || ((DfUiMapDots.Dot) vis.get(2)).kind != 'p') { ms++; fail("visible(): party dots last (on top): " + vis.size()); }
            vis = DfUiMapDots.visible(t0 + 2600 + DfUiMapDots.STALE_MS + 1);
            if (vis.size() != 0) { ms++; fail("stale entries are dropped after " + DfUiMapDots.STALE_MS + " ms: " + vis.size() + " left"); }
            DfUiMapDots.onLine("full share=1 n=1 | c 7 0.0 0.0 A", t0);
            DfUiMapDots.onLine("off", t0);
            if (DfUiMapDots.share != 0 || !DfUiMapDots.dots.isEmpty() || DfUiMapDots.sharing()) { ms++; fail("off clears and shows the switch off"); }
            DfUiMapDots.onLine("share=1", t0);
            if (!DfUiMapDots.sharing()) { ms++; fail("share=1 turns the switch on"); }
            DfUiMapDots.share = -1;
            if (!DfUiMapDots.sharing()) { ms++; fail("unknown state shows ON (the server default)"); }
            DfUiMapDots.Dot h = new DfUiMapDots.Dot(); h.name = "Lea"; h.kind = 'c'; h.x = 1500f; h.z = 0f;
            String[] ht = DfUiMapDots.hover(h, 0f, 0f);
            if (!"Lea".equals(ht[0]) || !ht[1].equals("Clan member - 1.5 km away")) { ms++; fail("hover: " + java.util.Arrays.toString(ht)); }
            if (!"[mapdots] off".endsWith(DfUiMapDots.machine("x [mapdots] off")) || DfUiMapDots.machine("[recall] status") != null) { ms++; fail("machine()"); }
            DfUiMapDots.dots.clear();
            DfUiMapDots.share = -1;
            // houses hook
            DfUiMapHouses.onLine("full | plot 10 20 Plot 7 | owned 30 40 | mine 50 60 Aldric's house");
            if (DfUiMapHouses.all().size() != 3 || DfUiMapHouses.count(DfUiMapHouses.MINE) != 1 || !DfUiMapHouses.hover((DfUiMapHouses.House) DfUiMapHouses.all().get(2))[1].equals("Your house")) { ms++; fail("houses line"); }
            DfUiMapHouses.onLine("clear");
            if (!DfUiMapHouses.all().isEmpty()) { ms++; fail("houses clear"); }
            // a big list over several lines (housing feed: 492 plots): "full" starts the set, "more" lines append, "clear" resets
            StringBuilder hl = new StringBuilder("full | mine 1 1 My house");
            for (int i = 0; i < 39; i++) hl.append(" | plot ").append(i).append(" 5 Plot ").append(i);
            DfUiMapHouses.onLine(hl.toString());
            for (int c = 0; c < 12; c++) {
                StringBuilder ml = new StringBuilder("more");
                for (int i = 0; i < 40 && 40 + c * 40 + i < 492; i++) ml.append(" | plot ").append(100 + c * 40 + i).append(" 6 Plot");
                DfUiMapHouses.onLine(ml.toString());
            }
            int hn = DfUiMapHouses.all().size(), hm = DfUiMapHouses.count(DfUiMapHouses.MINE);
            DfUiMapHouses.onLine("full | owned 2 2 Other");
            int hn2 = DfUiMapHouses.all().size();
            DfUiMapHouses.onLine("clear");
            DfUiMapHouses.onLine("more | plot 3 3 Stray");
            if (hn != 492 || hm != 1 || hn2 != 1 || !DfUiMapHouses.all().isEmpty()) { ms++; fail("houses full + more: " + hn + " / mine " + hm + ", new full " + hn2 + ", more after clear " + DfUiMapHouses.all().size()); }
            // own marker: 16 frames, pulse
            if (DfUiWorldMapView.meFrame(0, -10) != 0 || DfUiWorldMapView.meFrame(10, 0) != 4 || DfUiWorldMapView.meFrame(0, 10) != 8 || DfUiWorldMapView.meFrame(-10, 0) != 12
                    || DfUiWorldMapView.meFrame(7, -7) != 2 || DfUiWorldMapView.ME.length != 16) { ms++; fail("arrow frames"); }
            if (DfUiWorldMapView.ringSize(0f) != DfUiWorldMapView.RING_MIN || DfUiWorldMapView.ringSize(0.999f) > DfUiWorldMapView.RING_MAX
                    || DfUiWorldMapView.ringAlpha(0f) > 0.81f || DfUiWorldMapView.ringAlpha(0.99f) > 0.01f) { ms++; fail("pulse ring size / alpha"); }
            // own arrow heading (owner 2026-10-23: "facing backwards"): the character's facing for the stored yaw is (-sin, -cos);
            // frames must equal the jar minimap's rotation yaw + PI, and the 8 compass headings must give N 0, NE 2 ... NW 14
            String[] cmp = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
            for (int i = 0; i < 8; i++) {
                double ang = Math.toRadians(45.0 * i);                       // the character faces this way (0 = +z north, clockwise)
                float yaw = (float)Math.atan2(-Math.sin(ang), -Math.cos(ang)); // the stored yaw for it (facing = (-sin, -cos))
                float[] fdir = DfUiWorldMapView.facing(yaw);
                int fr = DfUiWorldMapView.meFrameForYaw(yaw);
                int jar = (int)Math.round((((Math.toDegrees(yaw) + 180.0) % 360.0 + 360.0) % 360.0) / 22.5) % 16;
                boolean dirOk = Math.abs(fdir[0] - Math.sin(ang)) < 1e-4 && Math.abs(fdir[1] - Math.cos(ang)) < 1e-4;
                if (fr != 2 * i || jar != 2 * i || !dirOk) { ms++; fail("heading " + cmp[i] + ": frame " + fr + " jar minimap " + jar + " want " + (2 * i)); }
            }
            // minimap: dots outside the map sit on its edge, along the line from the centre
            int[] c1 = DfUiMinimapBody.clampToEdge(50, 60, 100, 100, 9, 9, 191, 191), c2 = DfUiMinimapBody.clampToEdge(1100, 100, 100, 100, 9, 9, 191, 191),
                    c3 = DfUiMinimapBody.clampToEdge(100, -900, 100, 100, 9, 9, 191, 191), c4 = DfUiMinimapBody.clampToEdge(-900, -900, 100, 100, 9, 9, 191, 191);
            if (c1[2] != 0 || c2[0] != 191 || c2[1] != 100 || c2[2] != 1 || c3[1] != 9 || c3[0] != 100 || c4[0] != 9 || c4[1] != 9) { ms++; fail("clampToEdge " + java.util.Arrays.toString(c2) + java.util.Arrays.toString(c3)); }
            // world map shape: free between 1:2 and 12:5, never grows a side
            spenefett.util.SFSize s1 = bfg.dfShape(new spenefett.util.SFSize(1880, 1000)), s2 = bfg.dfShape(new spenefett.util.SFSize(3000, 1000)), s3 = bfg.dfShape(new spenefett.util.SFSize(400, 1000));
            if (s1.W != 1880 || s1.H != 1000 || s2.W != 2400 || s2.H != 1000 || s3.W != 400 || s3.H != 800) { ms++; fail("bfg.dfShape " + s1 + " " + s2 + " " + s3); }
            // layers: two new bits on by default, switched on once for older saves
            if ((DfUiMapData.DEFAULT_LAYERS & DfUiMapData.NEW_LAYERS_6H) != DfUiMapData.NEW_LAYERS_6H || DfUiMapData.LAYER_NAMES.length != DfUiMapData.LAYERS) { ms++; fail("layers"); }
            String O3 = UI + "/";
            java.util.List<String> emp3 = poolStrings(new File(O3 + "em.class")), bfp = poolStrings(new File(O3 + "bfg.class")), kdp = poolStrings(new File(O3 + "kdr.class")),
                    mbp = poolStrings(new File(O3 + "DfUiMinimapBody.class")), kcp = poolStrings(new File(O3 + "kcc.class"));
            if (!emp3.contains("DfUiMapDots") || !emp3.contains("DfUiMapHouses")) { ms++; fail("em does not hide [mapdots] / [houses] lines"); }
            if (!bfp.contains("DfUiShareToggle")) { ms++; fail("bfg does not build the share switch"); }
            if (!kdp.contains("cuv") || !kdp.contains("WORLDMAP")) { ms++; fail("kdr override"); }
            if (!mbp.contains("DfUiMapDots")) { ms++; fail("minimap body does not draw the dots"); }
            if (!kcp.contains("gui/dfui/hud/map_me_mini.dds")) { ms++; fail("kcc: minimap arrow"); }
            if (ms == 0) ok("[mapdots] full / more / delta / off / share parsed, stale dots dropped, party on top, hover \"1.5 km away\"; houses hook (full + more = 492, clear); own arrow faces N/NE/E/SE/S/SW/W/NW = jar minimap (yaw + PI); 16 arrow frames + pulse; minimap edge clamp; free map shape 1:2..12:5; wiring em / bfg / kdr / minimap / kcc");
        } catch (Exception e) {
            fail("4r: " + e);
        }
        System.out.println("7. loading screen (textures + layout at 30 screen sizes)");
        String[] fixed = {"white.dds", "shade.dds", "brand.dds", "glow.dds", "stage_0.dds", "stage_1.dds", "stage_2.dds",
                          "stage_3.dds", "art_00.dds", "tip_00.dds"};
        int arts = 0, tips = 0;
        while (new File(TEX + DfUiLoadingLayout.ART_PREFIX + (arts < 10 ? "0" : "") + arts + ".dds").isFile()) arts++;
        while (new File(TEX + DfUiLoadingLayout.TIP_PREFIX + (tips < 10 ? "0" : "") + tips + ".dds").isFile()) tips++;
        int bad = 0;
        for (String f : fixed) {
            File file = new File(TEX + DfUiLoadingLayout.DIR + f);
            int[] d = dds(file);
            int mips = -1;
            try {
                DataInputStream in = new DataInputStream(new FileInputStream(file));
                byte[] h = new byte[32]; in.readFully(h); in.close();
                mips = (h[28] & 255) | (h[29] & 255) << 8;
            } catch (Exception e) { }
            if (d == null || d[2] != 1 || Integer.bitCount(d[0]) != 1 || Integer.bitCount(d[1]) != 1 || mips < 2) {
                fail("loading texture " + DfUiLoadingLayout.DIR + f + ": " + (d == null ? "missing" : d[0] + "x" + d[1] + " dxt5=" + d[2] + " mips=" + mips));
                bad++;
            }
        }
        if (bad == 0) ok("loading textures: " + fixed.length + " checked (DXT5, power of two, mipmaps); " + arts + " pictures, " + tips + " tips");
        int tracks = 0, badMusic = 0;
        String audio = ROOT + "/data/dev/dfdata/" + DfUiLoadingLayout.MUSIC_DIR;
        while (true) {
            File f = new File(audio + DfUiLoadingLayout.MUSIC_PREFIX + (tracks < 10 ? "0" : "") + tracks + ".ogg");
            if (!f.isFile()) break;
            try {
                DataInputStream in = new DataInputStream(new FileInputStream(f));
                byte[] h = new byte[64]; in.readFully(h); in.close();
                String hs = new String(h, "ISO-8859-1");
                if (!hs.startsWith("OggS") || hs.indexOf("vorbis") < 0) { fail("loading music " + f + ": not OGG Vorbis"); badMusic++; }
            } catch (Exception e) { fail("loading music " + f + ": " + e); badMusic++; }
            tracks++;
        }
        if (tracks == 0) warn("no loading music (" + audio + DfUiLoadingLayout.MUSIC_PREFIX + "00.ogg): the screen stays silent");
        else if (badMusic == 0) ok("loading music: " + tracks + " OGG Vorbis tracks");
        int[][] sizes = {{1024, 600}, {1024, 768}, {1152, 864}, {1280, 720}, {1280, 768}, {1280, 800}, {1280, 960}, {1280, 1024},
                {1360, 768}, {1366, 768}, {1400, 1050}, {1440, 900}, {1600, 900}, {1600, 1200}, {1680, 1050}, {1920, 1080},
                {1920, 1200}, {2048, 1152}, {2560, 1080}, {2560, 1440}, {2560, 1600}, {3440, 1440}, {3840, 1600}, {3840, 2160},
                {800, 600}, {1176, 664}, {1536, 864}, {1600, 1024}, {1728, 1080}, {5120, 1440}};
        DfUiLoadingLayout L = new DfUiLoadingLayout();
        int checks = 0, lerr = 0;
        for (int[] wh : sizes) {
            int W = wh[0], H = wh[1];
            for (int stage = 0; stage <= 3; stage++) {
                for (int k = 0; k < 40; k++) {
                    double t = k * 3.7;
                    float[] anc = {0f, 0.1f, 0.5f, 0.85f, 1f};
                    L.anchorX = anc[k % 5];
                    L.anchorY = anc[(k / 5) % 5];
                    L.compute(W, H, t, stage);
                    checks++;
                    String e = null;
                    float artW = DfUiLoadingLayout.ART_TW * L.artSX, artH = DfUiLoadingLayout.ART_TH * L.artSY;
                    float aspect = artW / artH;
                    if (L.artX > 0.5f || L.artY > 0.5f || L.artX + artW < W - 0.5f || L.artY + artH < H - 0.5f) e = "art does not cover the screen";
                    else if (Math.abs(aspect - 1.5f) > 0.001f) e = "art aspect " + aspect + " (stretched)";
                    float tipRight = L.tipX + (DfUiLoadingLayout.TIP_TW - DfUiLoadingLayout.TIP_PAD) * L.tipS;
                    float tipTop = L.tipY + 20 * L.tipS;   // the label sits at least ~20 px into the texture
                    float stageTextLeft = W - L.margin - 300f * L.s;   // longest label is ~300 design px wide
                    float brandBottom = L.brandY + (DfUiLoadingLayout.BRAND_TH - DfUiLoadingLayout.BRAND_PAD) * L.brandS;
                    if (e == null && (L.barX < 0 || L.barX + L.barW > W || L.barY + L.barH > H || L.barY < H / 2)) e = "bar off screen";
                    if (e == null && (L.tipX < 0 || L.tipY < 0 || L.brandX < 0 || L.brandY < 0 || L.stageX + DfUiLoadingLayout.STAGE_TW * L.stageS > W)) e = "overlay off screen";
                    if (e == null && L.tipX + (DfUiLoadingLayout.TIP_TW - 24) * L.tipS > stageTextLeft && L.stageY < L.tipY + DfUiLoadingLayout.TIP_TH * L.tipS
                            && L.stageY + DfUiLoadingLayout.STAGE_TH * L.stageS > tipTop) e = "tip text may run under the step label";
                    if (e == null && brandBottom > tipTop) e = "wordmark reaches the tip";
                    int run = stage >= 1 ? stage - 1 : -1;
                    float lo = run >= 0 ? L.segX[run] : L.barX, hi = run >= 0 ? L.segX[run] + L.segW[run] : L.barX + L.barW;
                    float gw = DfUiLoadingLayout.GLOW_TW * L.glowSX;
                    if (e == null && (L.glowX < lo - 0.01f || L.glowX + gw > hi + 0.01f || L.glowA < -0.001f || L.glowA > 1.001f)) e = "light outside the running step";
                    if (e != null) {
                        if (lerr < 8) fail("loading layout " + W + "x" + H + " stage " + stage + " t=" + t + ": " + e);
                        lerr++;
                    }
                }
            }
        }
        if (lerr == 0) ok("loading layout: " + checks + " cases (" + sizes.length + " screen sizes x 4 stages x 40 moments, crop anchors 0..1) on screen, no overlap, art 3:2 covering");
    }

    /**
     * 6. action bar geometry (DfUiHotbarLayout = what hlw.p() resolves every drop through): for 1-3 bars x every wrap x
     * every slot size, every pixel of the grid (plus a 3 px border) maps to exactly the slot whose rectangle holds it
     * (each slot s*s pixels, gaps / margins / empty cells -1); slots lie inside the grid and never overlap; the strip
     * buttons fit the content, do not overlap each other, keep off the frame controls and sit above the grid; the
     * grip sits in the corner without covering a slot; choose() maps every layout's own window size back to it.
     */
    static void hotbarLayout() {
        System.out.println("6. action bar layout (pixel -> slot for every wrap)");
        int layouts = 0, pixels = 0, bad = 0;
        for (int bars = 1; bars <= 3; bars++) {
            for (int wi = 0; wi < DfUiHotbarLayout.WRAPS.length; wi++) {
                int p = DfUiHotbarLayout.WRAPS[wi];
                for (int s = DfUiHotbarLayout.MIN_SLOT; s <= DfUiHotbarLayout.MAX_SLOT; s += DfUiHotbarLayout.STEP) {
                    layouts++;
                    String tag = bars + " bar(s) " + DfUiHotbarLayout.name(p) + " @" + s;
                    int gw = DfUiHotbarLayout.gridW(bars, p, s), gh = DfUiHotbarLayout.gridH(bars, p, s);
                    int n = bars * DfUiHotbarLayout.SLOTS;
                    int[] sx = new int[n], sy = new int[n], count = new int[n];
                    for (int b = 0; b < bars; b++) for (int i = 0; i < DfUiHotbarLayout.SLOTS; i++) {
                        int k = b * DfUiHotbarLayout.SLOTS + i;
                        sx[k] = DfUiHotbarLayout.slotX(p, s, b, i); sy[k] = DfUiHotbarLayout.slotY(p, s, b, i);
                        if (sx[k] < 0 || sy[k] < 0 || sx[k] + s > gw || sy[k] + s > gh) { bad++; fail(tag + ": slot " + k + " outside the grid"); }
                    }
                    for (int y = -3; y < gh + 3; y++) for (int x = -3; x < gw + 3; x++) {
                        int want = -1;
                        for (int k = 0; k < n; k++) if (x >= sx[k] && x < sx[k] + s && y >= sy[k] && y < sy[k] + s) { if (want != -1) { bad++; fail(tag + ": slots " + want + " and " + k + " overlap at " + x + "," + y); } want = k; }
                        int got = DfUiHotbarLayout.hit(bars, p, s, x, y);
                        pixels++;
                        if (got != want) { if (bad++ < 20) fail(tag + ": pixel " + x + "," + y + " -> " + got + ", expected " + want); }
                        if (got >= 0) count[got]++;
                    }
                    for (int k = 0; k < n; k++) if (count[k] != s * s) { bad++; fail(tag + ": slot " + k + " has " + count[k] + " pixels, expected " + (s * s)); }
                    int cw = DfUiHotbarLayout.contentW(bars, p, s), ch = DfUiHotbarLayout.contentH(bars, p, s);
                    int gl = DfUiHotbarLayout.gridLeft(bars, p, s), gt = DfUiHotbarLayout.gridTop(bars, p, s);
                    int[] st = DfUiHotbarLayout.strip(cw);
                    if (gl < 0 || gl + gw > cw || gt + gh > ch - DfUiHotbarLayout.GRIP) { bad++; fail(tag + ": grid " + gl + "," + gt + " " + gw + "x" + gh + " vs content " + cw + "x" + ch + " (grip row)"); }
                    if (st[0] + st[1] > cw - DfUiHotbarLayout.FRAME_CTRL) { bad++; fail(tag + ": set label runs into the frame controls"); }
                    for (int i = 0; i < DfUiHotbarLayout.BUTTONS; i++) {
                        int bx = st[2 + 2 * i], by = st[3 + 2 * i];
                        if (bx < 0 || bx + 16 > cw || by + 16 > st[DfUiHotbarLayout.SH] || by + 16 > gt) { bad++; fail(tag + ": strip button " + i + " at " + bx + "," + by + " outside the strip (w " + cw + ")"); }
                        if (by == 0 && bx + 16 > cw - DfUiHotbarLayout.FRAME_CTRL) { bad++; fail(tag + ": strip button " + i + " under the frame controls"); }
                        if (by == 0 && bx < st[0] + st[1]) { bad++; fail(tag + ": strip button " + i + " over the set label"); }
                        for (int j = 0; j < i; j++) if (by == st[3 + 2 * j] && Math.abs(bx - st[2 + 2 * j]) < 16) { bad++; fail(tag + ": strip buttons " + j + " and " + i + " overlap"); }
                    }
                    int gx = cw - DfUiHotbarLayout.GRIP, gy = ch - DfUiHotbarLayout.GRIP;
                    for (int k = 0; k < n; k++) if (gl + sx[k] < gx + DfUiHotbarLayout.GRIP && gl + sx[k] + s > gx && gt + sy[k] < gy + DfUiHotbarLayout.GRIP && gt + sy[k] + s > gy) { bad++; fail(tag + ": the grip covers slot " + k); }
                    int[] c = DfUiHotbarLayout.choose(bars, cw, ch);
                    if (c[0] != p || c[1] != s) {
                        boolean same = DfUiHotbarLayout.contentW(bars, c[0], c[1]) == cw && DfUiHotbarLayout.contentH(bars, c[0], c[1]) == ch;
                        if (!same) { bad++; fail(tag + ": choose(" + cw + "x" + ch + ") -> " + DfUiHotbarLayout.name(c[0]) + " @" + c[1]); }
                    }
                }
            }
        }
        // a few drags the owner would make from the default 10x1 @32 (content 356 x 62)
        String[][] drags = {{"1", "356", "62", "10", "32"}, {"1", "190", "100", "5", "32"}, {"1", "150", "130", "4", "32"},
                            {"1", "80", "190", "2", "32"}, {"1", "80", "380", "1", "32"}, {"1", "700", "100", "10", "64"},
                            {"3", "356", "130", "10", "32"}, {"3", "240", "200", "2", "32"}, {"3", "240", "300", "5", "40"}};   // strip = label row + right-aligned button row (2026-10-22): 32 px high
        for (int i = 0; i < drags.length; i++) {
            int bars = Integer.parseInt(drags[i][0]), w = Integer.parseInt(drags[i][1]), h = Integer.parseInt(drags[i][2]);
            int[] c = DfUiHotbarLayout.choose(bars, w, h);
            String got = DfUiHotbarLayout.name(c[0]) + " @" + c[1];
            String want = DfUiHotbarLayout.name(Integer.parseInt(drags[i][3])) + " @" + drags[i][4];
            System.out.println("       drag " + bars + " bar(s) to " + w + "x" + h + " -> " + got);
            if (!got.equals(want)) { bad++; fail("drag " + bars + " bar(s) to " + w + "x" + h + " -> " + got + ", expected " + want); }
        }
        if (DfUiHotbarLayout.snapSlot(40) != 40 || DfUiHotbarLayout.snapSlot(48) != 48 || DfUiHotbarLayout.snapSlot(10) != 32 || DfUiHotbarLayout.snapSlot(99) != 64 || DfUiHotbarLayout.wrap(3) != 10 || DfUiHotbarLayout.wrap(4) != 4) { bad++; fail("snapSlot / wrap of persisted values"); }
        if (bad == 0) ok(layouts + " layouts (1-3 bars x 5 wraps x 9 sizes), " + pixels + " pixels: every pixel -> the right slot or none, strip / grip / choose consistent");
    }

    /** [skill extensions 2026-10-24] DfUiSkillExt model (a real staging snapshot, skillext_sample.txt) + DfUiSkillExtLayout at several screens */
    static void skillExt() throws Exception {
        System.out.println("8. skill extensions window (model + layout)");
        int bad = 0;
        DfUiSkillExt.reset();
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(TOOLS + "/ui_sim/skillext_sample.txt"), "UTF-8"));
        for (String l; (l = r.readLine()) != null;) if (l.startsWith("[ext] ")) DfUiSkillExt.onLine(l.substring(6));
        r.close();
        List spells = DfUiSkillExt.of("spell");
        DfUiSkillExt.Skill melee = DfUiSkillExt.of("melee").isEmpty() ? null : (DfUiSkillExt.Skill) DfUiSkillExt.of("melee").get(0);
        DfUiSkillExt.Skill arch = DfUiSkillExt.of("archery").isEmpty() ? null : (DfUiSkillExt.Skill) DfUiSkillExt.of("archery").get(0);
        if (DfUiSkillExt.loaded && DfUiSkillExt.skills.size() == 59 && melee != null && arch != null && !DfUiSkillExt.of("thrown").isEmpty() && spells.size() == 56
                && melee.groups().length == 2 && melee.opts(1).size() == 4 && melee.opts(2).size() == 2 && melee.picked(2) == 7 && melee.picked(1) == -1)
            ok("snapshot: 59 skills (melee, archery, thrown, 56 spells); melee groups 4 + 2, Double Jump picked");
        else { bad++; fail("snapshot parse: " + DfUiSkillExt.skills.size() + " skills, " + spells.size() + " spells, melee " + melee); return; }
        int locks = 0;
        for (int i = 0; i < DfUiSkillExt.skills.size(); i++) { DfUiSkillExt.Skill s = (DfUiSkillExt.Skill) DfUiSkillExt.skills.get(i); for (int k = 0; k < s.opts.size(); k++) if (((DfUiSkillExt.Opt) s.opts.get(k)).lock) locks++; }
        if (locks == 4 && melee.opt(6).lock && melee.opt(9).lock && arch.opt(10).lock && arch.opt(11).lock && melee.opt(6).mana == 5 && melee.opt(8).mana == 10)
            ok("lockout flags exactly on Destroyer, Indestructible, Mage Hunter, Mage Killer; mana 5 / 10 %");
        else { bad++; fail("lockout flags: " + locks); }
        DfUiSkillExt.choose(melee, 1, 6);
        DfUiSkillExt.choose(melee, 2, 7);   // = the server's pick: no change
        DfUiSkillExt.choose(arch, 2, 12);
        for (int i = 0; i < spells.size(); i++) {
            DfUiSkillExt.Skill sp = (DfUiSkillExt.Skill) spells.get(i);
            DfUiSkillExt.choose(sp, 1, ((DfUiSkillExt.Opt) sp.opts(1).get(0)).ord);
        }
        List lines = DfUiSkillExt.applyLines();
        int entries = 0, longest = 0;
        for (int i = 0; i < lines.size(); i++) {
            String l = (String) lines.get(i);
            longest = Math.max(longest, l.length());
            if (!l.startsWith("!ext apply ")) bad++;
            entries += l.substring(11).split(",").length;
        }
        if (DfUiSkillExt.changes() == 58 && entries == 58 && longest < 200 && DfUiSkillExt.shown(melee, 1) == 6 && DfUiSkillExt.changed(melee, 1) && !DfUiSkillExt.changed(melee, 2) && DfUiSkillExt.wouldLock())
            ok("58 pending picks -> " + lines.size() + " apply lines (longest " + longest + " < 200 characters); re-picking the server's choice is no change; Destroyer -> lock warning");
        else { bad++; fail("pending: " + DfUiSkillExt.changes() + " changes, " + entries + " entries, longest " + longest); }
        DfUiSkillExt.choose(melee, 1, -1);
        if (DfUiSkillExt.changes() == 57 && !DfUiSkillExt.wouldLock()) ok("None again = back to the server's pick; no lock warning"); else { bad++; fail("choose none: " + DfUiSkillExt.changes()); }
        DfUiSkillExt.onLine("notice Skill extensions changed: Melee: Destroyer.");
        if (DfUiSkillExt.notice.startsWith("Skill extensions changed")) ok("notice line"); else { bad++; fail("notice"); }
        DfUiSkillExt.undo();
        StringBuilder all = new StringBuilder(DfUiSkillExt.LOCK_TEXT);
        for (int o = 0; o < 16; o++) all.append('|').append(DfUiSkillExt.name(o)).append('|').append(DfUiSkillExt.describe(o, true)).append('|').append(DfUiSkillExt.describe(o, false)).append('|').append(DfUiSkillExtLayout.chip(o));
        all.append(DfUiSkillExt.groupTitle("melee", 1, 2)).append(DfUiSkillExt.groupTitle("archery", 2, 2));
        String t = " " + all.toString().replace('|', ' ') + " ";
        if (t.indexOf("Rise of Agon") < 0 && t.indexOf(" RoA ") < 0 && t.indexOf("RoA") < 0 && DfUiSkillExt.LOCK_TEXT.equals("Locks Air, Arcane, Earth, Fire, Water and Necromancy magic"))
            ok("texts: no other-game name; lockout warning text exact");
        else { bad++; fail("texts"); }
        int[] heights = {600, 720, 768, 900, 1080, 1440};
        int cwAll = DfUiSkillExtLayout.clientW();
        for (int hi = 0; hi < heights.length; hi++) {
            int ch = DfUiSkillExtLayout.clientH(heights[hi]);
            int winH = ch + DfAdminSkinData.TITLE_BAR_H + DfAdminSkinData.WINDOW_EDGE;
            if (winH > heights[hi]) { bad++; fail("window " + winH + " px high on a " + heights[hi] + " px screen"); }
            String[] kinds = {"melee", "archery", "thrown"};
            for (int k = 0; k < kinds.length; k++) {
                List rows = DfUiSkillExtLayout.weaponRows(DfUiSkillExt.of(kinds[k]), ch);
                int y = DfUiSkillExtLayout.bodyTop();
                for (int i = 0; i < rows.size(); i++) {
                    DfUiSkillExtLayout.Row w = (DfUiSkillExtLayout.Row) rows.get(i);
                    if (w.y < y || w.y + w.h > DfUiSkillExtLayout.bodyBottom(ch)) { bad++; fail(kinds[k] + " @" + heights[hi] + ": row " + i + " y " + w.y + "+" + w.h + " (body to " + DfUiSkillExtLayout.bodyBottom(ch) + ")"); }
                    y = w.y + w.h;
                }
            }
            List seenSpells = new ArrayList();
            int pages = DfUiSkillExtLayout.pages(spells.size(), ch);
            for (int p = 0; p < pages; p++) {
                List rows = DfUiSkillExtLayout.spellRows(spells, p, ch);
                for (int i = 0; i < rows.size(); i++) {
                    DfUiSkillExtLayout.Row w = (DfUiSkillExtLayout.Row) rows.get(i);
                    seenSpells.add(w.skill);
                    if (w.y < DfUiSkillExtLayout.bodyTop() + DfUiSkillExtLayout.LEGEND_H || w.y + w.h > DfUiSkillExtLayout.bodyBottom(ch)) { bad++; fail("spells @" + heights[hi] + " page " + p + " row " + i + " outside the body"); }
                    int n = w.skill.opts(w.group).size();
                    int right = DfUiSkillExtLayout.chipX(n) + DfUiSkillExtLayout.chipW(n);
                    if (right > cwAll - DfUiSkillExtLayout.PAD) { bad++; fail("spells: " + n + " chips run past the window (" + right + " > " + (cwAll - DfUiSkillExtLayout.PAD) + ")"); }
                }
            }
            if (seenSpells.size() != spells.size() || new java.util.HashSet(seenSpells).size() != spells.size()) { bad++; fail("spell pages @" + heights[hi] + " list " + seenSpells.size() + " of " + spells.size()); }
            System.out.println("       screen height " + heights[hi] + ": client " + ch + " px, weapon tabs " + (DfUiSkillExtLayout.compact(DfUiSkillExt.of("melee"), ch) ? "compact" : "full")
                    + ", " + DfUiSkillExtLayout.spellsPerPage(ch) + " spells a page (" + pages + " pages)");
        }
        int tabsW = DfUiSkillExtLayout.TABS.length * (DfUiSkillExtLayout.TAB_W + 6);
        if (tabsW > cwAll - 2 * DfUiSkillExtLayout.PAD) { bad++; fail("tabs " + tabsW + " px wider than the window"); }
        if (DfUiSkillExtLayout.LABEL_W + DfUiSkillExtLayout.PAD > DfUiSkillExtLayout.chipX(0)) { bad++; fail("spell label runs into the None chip"); }
        if (bad == 0) ok("layouts at 6 screen heights: every weapon row inside the body in order, every spell exactly once on the pages, chips / tabs inside the window");
        DfUiSkillExt.reset();
    }

    static int idx(String[] a, String s) { for (int i = 0; i < a.length; i++) if (a[i].equals(s)) return i; return -1; }

    static void collectFiles(File dir, List<String> out) {
        File[] k = dir.listFiles();
        if (k == null) return;
        for (File f : k) {
            if (f.isDirectory()) { if (!f.getName().equals("src")) collectFiles(f, out); }
            else if (f.getName().endsWith(".class")) out.add(f.getPath());
        }
    }
}
