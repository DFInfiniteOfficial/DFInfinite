import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Headless check of the admin-menu override classes against the REAL jar (no GUI, no natives):
 *   java -cp "<override>;Build/All/test1048.jar;<Bin jars>;<tools>/admin_sim" AdminSim     (from 32bit/Client/Game; override =
 *   32bit/Client/Source/override, tools = 32bit/Server/tools)
 *
 * 1. links every new/edited class (Class.forName without initialisation + reflection over all members, which makes
 *    the JVM resolve every type in field/method signatures against the real jar, not the compile-only jar);
 * 2. runs the pure dfadmin classes: CommandTable (all 440 commands), CommandLine quoting;
 * 3. feeds the real logger (the overridden dkh.c) and checks dfadmin.LogTap received the line;
 * 4. parses CommandLine output with the game's OWN parser (jmd.pA, private, via reflection on a bare jmd instance),
 *    so the quoting rules match what the chat command manager does with typed text;
 * 5. checks the enum command words against the jar's SFChatProxyFor*$CommandTypes enums (every enum-based word
 *    extracted from the source must exist in the jar's enum).
 * Exit code 1 on any failure.
 */
public class AdminSim {
    static int failures;
    /** Workspace root: -Ddfi.root=<dir>, else the first folder at or above the working folder that holds dfi_layout.tsv. */
    static String workspaceRoot() {
        String p = System.getProperty("dfi.root");
        if (p != null && p.length() > 0) return p.replace('\\', '/');
        for (java.io.File d = new java.io.File("").getAbsoluteFile(); d != null; d = d.getParentFile())
            if (new java.io.File(d, "dfi_layout.tsv").isFile()) return d.getPath().replace('\\', '/');
        throw new IllegalStateException("workspace root not found (no dfi_layout.tsv at or above " + new java.io.File("").getAbsolutePath()
            + "): run inside the workspace or pass -Ddfi.root=<dir>");
    }

    static int[] ddsDims(java.io.File f) {
        try {
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
            byte[] h = new byte[128]; in.readFully(h); in.close();
            if (h[0] != 'D' || h[1] != 'D' || h[2] != 'S') return null;
            int height = (h[12] & 255) | (h[13] & 255) << 8; int width = (h[16] & 255) | (h[17] & 255) << 8;
            boolean dxt5 = h[84] == 'D' && h[85] == 'X' && h[86] == 'T' && h[87] == '5';
            return new int[]{width, height, dxt5 ? 1 : 0};
        } catch (Exception e) { return null; }
    }

    static void ok(String what) { System.out.println("  ok   " + what); }
    static void fail(String what) { failures++; System.out.println("  FAIL " + what); }

    public static void main(String[] args) throws Exception {
        ClassLoader cl = AdminSim.class.getClassLoader();
        System.out.println("1. link check");
        // every class installed in Source/override except the earlier pipeline proof euz
        java.util.List<String> names = new java.util.ArrayList<String>();
        java.io.File ovr = new java.io.File(workspaceRoot() + "/32bit/Client/Source/override");
        for (java.io.File f : ovr.listFiles()) if (f.getName().endsWith(".class") && !f.getName().startsWith("euz")) names.add(f.getName().replace(".class", ""));
        for (java.io.File f : new java.io.File(ovr, "dfadmin").listFiles()) if (f.getName().endsWith(".class")) names.add("dfadmin." + f.getName().replace(".class", ""));
        java.util.Collections.sort(names);
        String[] classes = names.toArray(new String[0]);
        for (String name : classes) {
            try {
                Class<?> c = Class.forName(name, false, cl);
                String from = c.getProtectionDomain().getCodeSource() == null ? "?" : c.getProtectionDomain().getCodeSource().getLocation().toString();
                for (Method m : c.getDeclaredMethods()) { m.getParameterTypes(); m.getReturnType(); m.getExceptionTypes(); }
                for (Field f : c.getDeclaredFields()) { f.getType(); }
                for (Constructor<?> k : c.getDeclaredConstructors()) { k.getParameterTypes(); }
                c.getSuperclass(); c.getInterfaces();
                if (!from.contains("override")) fail(name + " loaded from " + from + " (expected Source/override)");
                else ok(name + " links (" + c.getDeclaredMethods().length + " methods)");
            } catch (Throwable t) {
                fail(name + ": " + t);
            }
        }
        // the amh/dkh edits really are in the installed classes
        try {
            Class<?> amh = Class.forName("amh", false, cl);
            Method d = amh.getMethod("d", String.class, String.class, String.class);
            ok("amh.d(String,String,String) present: " + d);
        } catch (Throwable t) { fail("amh.d: " + t); }

        System.out.println("2. command table");
        List all = dfadmin.CommandTable.all();
        if (all.size() < 400) fail("only " + all.size() + " commands"); else ok(all.size() + " commands");
        int perCat = 0;
        for (String cat : dfadmin.CommandTable.CATEGORIES) perCat += dfadmin.CommandTable.forCategory(cat).size();
        if (perCat != all.size()) fail("categories cover " + perCat + " of " + all.size()); else ok("every command has a tab");
        dfadmin.Command sm = dfadmin.CommandTable.byWord("spawn_monster");
        if (sm == null || sm.params.length != 1 || !sm.params[0].type.equals("STRING")) fail("spawn_monster table entry"); else ok("spawn_monster(resource_name STRING)");
        dfadmin.Command god = dfadmin.CommandTable.byWord("gm_godmode");
        if (god == null || !god.params[0].isBoolean() || god.levelOrdinal() != 17) fail("gm_godmode table entry"); else ok("gm_godmode(godmode BOOLEAN, player_name? STRING) gate TRAINEE=17");

        System.out.println("3. command line building");
        String l1 = dfadmin.CommandLine.build(sm, new String[]{"r_Goblin Scout"});
        if (!l1.equals("spawn_monster \"r_Goblin Scout\"")) fail("quoting: " + l1); else ok(l1);
        String l2 = dfadmin.CommandLine.build(god, new String[]{"true", ""});
        if (!l2.equals("gm_godmode true")) fail("trailing optional omitted: " + l2); else ok(l2);
        String l3 = dfadmin.CommandLine.build(god, new String[]{"false", "Some Player"});
        if (!l3.equals("gm_godmode false \"Some Player\"")) fail("optional given: " + l3); else ok(l3);
        dfadmin.Command kick = dfadmin.CommandTable.byWord("gm_kick");
        String l4 = dfadmin.CommandLine.build(kick, new String[]{"Bob", "go away now"});
        if (!l4.equals("gm_kick Bob go away now")) fail("SINGLE_STRING raw: " + l4); else ok(l4);
        String miss = dfadmin.CommandLine.missing(sm, new String[]{""});
        if (!miss.equals("resource_name")) fail("missing detection: " + miss); else ok("missing required -> " + miss);

        System.out.println("4. logger tap through the real dkh.c");
        long g0 = dfadmin.LogTap.generation();
        try {
            dkh.c(5, "SFChatProxyForGamelogic", "spawnMonster() ResourceName='r_nothing' is invalid.");
        } catch (Throwable t) {
            System.out.println("  note: dkh.c threw after the tap (headless, expected): " + t);
        }
        if (dfadmin.LogTap.generation() == g0) fail("LogTap did not receive the dkh.c line");
        else {
            List snap = dfadmin.LogTap.snapshot(true, 5);
            dfadmin.LogTap.Entry e = (dfadmin.LogTap.Entry) snap.get(snap.size() - 1);
            if (!e.tag.equals("SFChatProxyForGamelogic") || !e.isChatRelated()) fail("tap entry: " + e.tag);
            else ok("LogTap got: " + e.levelName() + " " + e.tag + ": " + e.message);
        }

        System.out.println("5. the game's own parser (jmd.pA) on our lines");
        try {
            Class<?> jmd = Class.forName("jmd", true, cl);
            Object inst = jmd.getConstructor().newInstance();
            Method pA = jmd.getDeclaredMethod("pA", String.class);
            pA.setAccessible(true);
            List t1 = (List) pA.invoke(inst, l1);
            if (t1.size() != 2 || !t1.get(0).equals("spawn_monster") || !t1.get(1).equals("r_Goblin Scout")) fail("jmd.pA(" + l1 + ") = " + t1);
            else ok("jmd.pA(" + l1 + ") = " + t1);
            String tricky = dfadmin.CommandLine.build(sm, new String[]{"a \"quoted\" back\\slash"});
            List t2 = (List) pA.invoke(inst, tricky);
            if (t2.size() != 2 || !t2.get(1).equals("a \"quoted\" back\\slash")) fail("jmd.pA(" + tricky + ") = " + t2);
            else ok("jmd.pA(" + tricky + ") round-trips");
            List t3 = (List) pA.invoke(inst, l3);
            if (t3.size() != 3 || !t3.get(2).equals("Some Player")) fail("jmd.pA(" + l3 + ") = " + t3); else ok("jmd.pA(" + l3 + ") = " + t3);
        } catch (Throwable t) {
            fail("jmd parser check: " + t);
        }

        System.out.println("6. enum command words exist in the jar");
        String[][] enums = {
            {"hba", "spenefett.gamelogic.framework.object.chat.SFChatProxyForGamelogic$CommandTypes", ""},
            {"dra", "spenefett.gamelogic.framework.object.chat.SFChatProxyForInventory$CommandTypes", ""},
            {"hlg", "spenefett.gamelogic.framework.object.chat.SFChatProxyForSkill$CommandTypes", ""},
            {"cnr", "spenefett.gamelogic.framework.object.chat.SFChatProxyForAttribute$CommandTypes", ""},
            {"kq", "spenefett.gamelogic.framework.object.chat.SFChatProxyForAlignment$CommandTypes", ""},
            {"lod", "spenefett.gamelogic.framework.object.chat.SFChatProxyForParty$CommandTypes", ""},
            {"dhh", "spenefett.gamelogic.framework.object.chat.SFChatProxyForSubscription$CommandTypes", ""},
            {"qc", "spenefett.gamelogic.framework.object.chat.SFChatProxyForMiddleware$CommandTypes", "mw_"},
        };
        for (String[] e : enums) {
            try {
                Class<?> en = Class.forName(e[1], true, cl);
                Object[] consts = en.getEnumConstants();
                java.util.Set<String> enumWords = new java.util.HashSet<String>();
                for (Object o : consts) enumWords.add(e[2] + ((Enum<?>) o).name().toLowerCase());
                int n = 0, bad = 0;
                for (Object o : all) {
                    dfadmin.Command c = (dfadmin.Command) o;
                    if (!c.proxy.equals(e[0])) continue;
                    n++;
                    if (!enumWords.contains(c.word)) { bad++; System.out.println("    not in enum: " + c.word); }
                }
                if (bad > 0) fail(e[0] + ": " + bad + " of " + n + " words not in " + e[1]);
                else ok(e[0] + ": " + n + " words all in " + e[1].substring(e[1].lastIndexOf('.') + 1) + " (" + consts.length + " constants)");
            } catch (Throwable t) {
                fail(e[0] + ": " + t);
            }
        }
        System.out.println("7. v2: hints, quick actions, search, recent, picker modes");
        for (String[] group : dfadmin.Hints.QUICK) {
            int found = 0;
            for (int i = 1; i < group.length; i++) if (dfadmin.CommandTable.byWord(group[i]) != null) found++; else System.out.println("    (no such command, skipped in the window: " + group[i] + ")");
            if (found == 0) fail("quick group " + group[0] + " has no commands"); else ok("quick group " + group[0] + ": " + found + " commands");
        }
        for (Object o : all) {
            dfadmin.Command c = (dfadmin.Command) o;
            if (dfadmin.Hints.groupOf(c) == null || dfadmin.Hints.groupOf(c).length() == 0) fail("no group for " + c.word);
            for (dfadmin.Param p : c.params) { dfadmin.Hints.hint(c, p); dfadmin.Hints.pickerKind(c, p); }
        }
        ok("every command has a section and every parameter a hint");
        dfadmin.Command sms = dfadmin.CommandTable.byWord("spawn_monsters");
        if (!"monsternode".equals(dfadmin.Hints.pickerKind(sms, sms.params[0]))) fail("spawn_monsters picker kind: " + dfadmin.Hints.pickerKind(sms, sms.params[0])); else ok("spawn_monsters -> group (node) picker");
        if (!"monster".equals(dfadmin.Hints.pickerKind(sm, sm.params[0]))) fail("spawn_monster picker kind"); else ok("spawn_monster -> monster (leaf) picker");
        dfadmin.Command eq = dfadmin.CommandTable.byWord("equip");
        if (!"resource".equals(dfadmin.Hints.pickerKind(eq, eq.params[0])) || !dfadmin.Hints.pickerAppends(eq.params[0])) fail("equip picker"); else ok("equip -> resource picker, appending");
        String ap = dfadmin.Hints.appendPick(dfadmin.Hints.appendPick("", "r_Goblin Scout"), "r_Sword");
        if (!ap.equals("r_Goblin Scout:1;r_Sword:1")) fail("appendPick: " + ap); else ok("appendPick -> " + ap);
        String eqLine = dfadmin.CommandLine.build(eq, new String[]{ap});
        if (!eqLine.equals("equip \"r_Goblin Scout:1;r_Sword:1\"")) fail("equip line: " + eqLine); else ok(eqLine);
        List hits = dfadmin.Hints.search("teleport tile");
        boolean hasTile = false; for (Object o : hits) if (((dfadmin.Command) o).word.equals("gm_teleport_to_tile")) hasTile = true;
        if (!hasTile) fail("search 'teleport tile' misses gm_teleport_to_tile"); else ok("search 'teleport tile' -> " + hits.size() + " hits incl. gm_teleport_to_tile");
        dfadmin.FieldMemory.addRecent("a"); dfadmin.FieldMemory.addRecent("b"); dfadmin.FieldMemory.addRecent("a");
        if (!dfadmin.FieldMemory.recent().get(0).equals("a") || dfadmin.FieldMemory.recent().size() != 2) fail("recent list: " + dfadmin.FieldMemory.recent()); else ok("recent list dedups and keeps newest first");
        // the picker's tree walk on a real dux built from resourcetree.xml? dux needs the game's file manager; check the walk against a tiny tree instead
        try {
            Class<?> res = Class.forName("DfAdminResources", true, cl);
            Method m = res.getMethod("names", String.class, int.class, String.class, int.class);
            List r = (List) m.invoke(null, "monster", 0, "goblin", 50);
            System.out.println("  note: DfAdminResources.names without the game's trees -> " + r.get(0));
        } catch (Throwable t) { System.out.println("  note: DfAdminResources headless: " + t); }
        System.out.println("8. v3 skin: textures on disk match DfAdminSkinData and the manifest; style objects build");
        java.io.File texDir = new java.io.File(workspaceRoot() + "/32bit/Client/Game/data/dev/dfdata/texture/dds/gui/dfadmin");
        int texBad = 0;
        for (int i = 0; i < DfAdminSkinData.NAMES.length; i++) {
            java.io.File f = new java.io.File(texDir, DfAdminSkinData.NAMES[i] + ".dds");
            int[] dims = ddsDims(f);
            if (dims == null || dims[0] != DfAdminSkinData.WIDTHS[i] || dims[1] != DfAdminSkinData.HEIGHTS[i] || dims[2] != 1) {
                texBad++; System.out.println("    bad texture: " + f + " " + (dims == null ? "missing/not DDS" : dims[0] + "x" + dims[1] + " dxt5=" + dims[2]));
            }
        }
        if (texBad > 0) fail(texBad + " textures wrong"); else ok(DfAdminSkinData.NAMES.length + " textures exist, are DXT5 and match the declared sizes");
        // manifest vs data class
        java.util.Set<String> manifestNames = new java.util.HashSet<String>();
        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(new java.io.File(texDir, "manifest.txt")));
        String ln; int manBad = 0;
        while ((ln = br.readLine()) != null) {
            if (ln.startsWith("#") || ln.trim().length() == 0) continue;
            String[] parts = ln.split("	");
            manifestNames.add(parts[0]);
            int idx = -1; for (int i = 0; i < DfAdminSkinData.NAMES.length; i++) if (DfAdminSkinData.NAMES[i].equals(parts[0])) idx = i;
            if (idx < 0 || DfAdminSkinData.WIDTHS[idx] != Integer.parseInt(parts[1]) || DfAdminSkinData.HEIGHTS[idx] != Integer.parseInt(parts[2])) manBad++;
        }
        br.close();
        if (manBad > 0 || manifestNames.size() != DfAdminSkinData.NAMES.length) fail("manifest/data class mismatch"); else ok("manifest.txt matches DfAdminSkinData (" + manifestNames.size() + " entries)");
        // every 9-slice / two-state name the skin class uses resolves (the same toolkit objects the window builds)
        try {
            String[] frames = {"win_", "card_", "cardhi_", "vp_", "edit_card_", "edit_bar_", "edit_win_"};
            for (String pf : frames) { Object o = DfAdminSkin.frame(pf, spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum.None); if (o == null) fail("frame " + pf); }
            String[] btn = {"primary_card", "primary_win", "secondary_card", "secondary_win", "secondary_bar", "nav_rail", "navactive_rail", "danger_card"};
            String[] pieces = {"tl", "t", "tr", "l", "m", "r", "bl", "b", "br"};
            for (String b : btn) for (String pc : pieces) DfAdminSkin.piece(b, pc);
            String[] twos = {"chk_off", "chk_on", "icon_close", "icon_up", "icon_down", "icon_search", "sb_arrow_left", "sb_arrow_right", "sb_arrow_up", "sb_arrow_down",
                    "sb_hshaft", "sb_vshaft", "sb_hthumb_left", "sb_hthumb_mid", "sb_hthumb_right", "sb_vthumb_top", "sb_vthumb_mid", "sb_vthumb_bottom"};
            for (String t : twos) DfAdminSkin.two(t);
            DfAdminSkin.sprite("sb_corner"); DfAdminSkin.sprite("caret"); DfAdminSkin.stretch("flat"); DfAdminSkin.stretch("selection"); DfAdminSkin.stretch("overlay");
            // the window frame's insets come from the corner sprites: 12 left/right, 48 top (title bar), 12 bottom
            iri wf = DfAdminSkin.frame("win_", spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum.Move);
            if (wf.bIu() != 12 || wf.bIv() != 48 || wf.bIw() != 12 || wf.bIx() != 12) fail("window frame insets " + wf.bIu() + "/" + wf.bIv() + "/" + wf.bIw() + "/" + wf.bIx());
            else ok("every sprite/9-slice/button skin name the window uses resolves; window frame insets 12/48/12/12");
        } catch (Throwable t) { fail("skin objects: " + t); }
        System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " FAILURE(S)");
        System.exit(failures == 0 ? 0 : 1);
    }
}
