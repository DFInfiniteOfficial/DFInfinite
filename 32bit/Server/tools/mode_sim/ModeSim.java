import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Headless checks + window dump of the New UI game-mode windows (Source/notes/game_mode_protocol.md, client section), run on the
 * bundled JRE 1.6 against the built Source/override_ui by Source/tools/mode_sim.sh:
 *   1. every scenario below is fed to DfUiMode as the server's own [mode] lines (and, with a second argument, a file of chat
 *      lines captured from a real server: its [mode] lines are replayed), DfUiModeLayout lays the window out through a
 *      recording Sink;
 *   2. checks: every control inside the client area, no two buttons overlapping, no text overlapping a button, live labels present;
 *   3. dump: mode_sim.json (ops per window) for Source/tools/mode_render.py.
 * Exit 1 on any failure.   java ModeSim <out.json> [captured_lines.txt]
 */
public class ModeSim {
    static int fails, oks;
    static final long NOW = 5000000L;

    static void ok(boolean c, String what) {
        if (c) oks++;
        else {
            fails++;
            System.out.println("  FAIL " + what);
        }
    }

    static final class Rec implements DfUiModeLayout.Sink {
        final StringBuilder json = new StringBuilder();
        final List rects = new ArrayList();      // int[]{kind 0 panel 1 fill 2 text 3 button, x, y, w, h}
        final List liveIds = new ArrayList();
        int n;

        void sep() {
            if (n++ > 0) json.append(",\n");
        }

        static String q(String s) {
            StringBuilder b = new StringBuilder("\"");
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\\') b.append('\\');
                if (c < 32) b.append(' ');
                else b.append(c);
            }
            return b.append('"').toString();
        }

        public void panel(int x, int y, int w, int h, int style) {
            sep();
            json.append("{\"op\":\"panel\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + ",\"style\":" + style + "}");
            rects.add(new int[]{0, x, y, w, h});
        }

        public void fill(int x, int y, int w, int h, int rgb) {
            sep();
            json.append("{\"op\":\"fill\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + ",\"rgb\":" + rgb + "}");
            rects.add(new int[]{1, x, y, w, h});
        }

        public void text(int x, int y, int w, int h, int style, int rgb, String s, int id) {
            sep();
            json.append("{\"op\":\"text\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + ",\"style\":" + style + ",\"rgb\":" + rgb
                    + ",\"s\":" + q(s) + ",\"id\":" + id + "}");
            if (s.length() > 0) rects.add(new int[]{2, x, y, w, h});
            if (id >= 0) liveIds.add(new Integer(id));
        }

        public void button(int x, int y, int w, int h, int style, String s, int act, String arg) {
            sep();
            json.append("{\"op\":\"button\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + ",\"style\":" + style + ",\"s\":" + q(s)
                    + ",\"act\":" + act + ",\"arg\":" + q(arg) + "}");
            rects.add(new int[]{s.length() == 0 ? 6 : 3, x, y, w, h});   // 6 = an item tile (no text; icons / counts drawn over it)
        }

        public void icon(int x, int y, int size, String resource, String category, int id) {
            sep();
            json.append("{\"op\":\"icon\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + size + ",\"h\":" + size + ",\"res\":" + q(resource == null ? "" : resource)
                    + ",\"cat\":" + q(category) + ",\"id\":" + id + "}");
            rects.add(new int[]{4, x, y, size, size});
        }

        public void edit(int x, int y, int w, int h, int id, String text) {
            sep();
            json.append("{\"op\":\"edit\",\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + ",\"id\":" + id + ",\"s\":" + q(text == null ? "" : text) + "}");
            rects.add(new int[]{5, x, y, w, h});
        }
    }

    static boolean overlap(int[] a, int[] b) {
        return a[1] < b[1] + b[3] && b[1] < a[1] + a[3] && a[2] < b[2] + b[4] && b[2] < a[2] + a[4];
    }

    static final StringBuilder out = new StringBuilder();
    static int windows;

    static void feed(String[] lines) {
        DfUiMode.reset();
        for (int i = 0; i < lines.length; i++) DfUiMode.onLine(lines[i].replace('~', '|'), NOW);   // '~' = a '|' inside a line (label|hint)
    }

    /** lay out one window, check it, add it to the dump */
    static void window(String name, String what, String window, String arg) {
        window(name, what, window, arg, false);
    }

    /** the HUD as the player at (px, pz) sees it: hud / hud2 / hudp / warn / warnIn json fields */
    static float hudX = Float.NaN, hudZ = Float.NaN;

    static void window(String name, String what, String window, String arg, boolean compact) {
        Rec r = new Rec();
        int w = DfUiModeLayout.width(window);
        int h = DfUiModeLayout.build(r, window, arg, w, NOW, compact);
        // full layout fits 1920 x 1080 (client <= 1080 - 76), compact fits 1280 x 720 (client <= 720 - 76)
        ok(h <= (compact ? 644 : 1004), name + ": height " + h + (compact ? " fits 1280x720" : " fits 1920x1080"));
        int bad = 0;
        for (int i = 0; i < r.rects.size(); i++) {
            int[] a = (int[])r.rects.get(i);
            if (a[1] < 0 || a[2] < 0 || a[1] + a[3] > w || a[2] + a[4] > h) {
                bad++;
                System.out.println("  FAIL " + name + ": op " + i + " outside " + w + "x" + h + ": " + a[1] + "," + a[2] + " " + a[3] + "x" + a[4]);
            }
            for (int j = i + 1; j < r.rects.size(); j++) {
                int[] b = (int[])r.rects.get(j);
                boolean btn = ((a[0] == 3 || a[0] == 5) && (b[0] == 3 || b[0] == 2 || b[0] == 5 || b[0] == 6)) || ((b[0] == 3 || b[0] == 5) && (a[0] == 2 || a[0] == 6))
                        || (a[0] == 6 && b[0] == 6);
                if (btn && overlap(a, b)) {
                    bad++;
                    System.out.println("  FAIL " + name + ": op " + i + " and " + j + " overlap");
                }
            }
        }
        ok(bad == 0, name + ": layout");
        ok(window.equals(DfUiModeLayout.RESULT) || window.equals(DfUiModeLayout.LOADOUTS) || r.liveIds.contains(new Integer(DfUiModeLayout.ID_PHASE)), name + ": live phase label");
        if (windows++ > 0) out.append(",\n");
        out.append("{\"name\":" + Rec.q(name) + ",\"what\":" + Rec.q(what) + ",\"title\":" + Rec.q(DfUiModeLayout.title(window, arg))
                + ",\"subtitle\":" + Rec.q(DfUiModeLayout.subtitle()) + ",\"cw\":" + w + ",\"ch\":" + h
                + hudJson()
                + ",\"ops\":[\n" + r.json + "]}");
        System.out.println("  " + name + ": " + w + " x " + h + " client, " + r.n + " ops");
    }

    static String hudJson() {
        boolean pos = !Float.isNaN(hudX);
        Object[] c = DfUiModeHud.content(NOW, pos ? hudX : 0f, pos ? hudZ : 0f, pos);
        return ",\"hud\":" + Rec.q(c[0] == null ? "" : (String)c[0]) + ",\"hud2\":" + Rec.q(c[1] == null ? "" : (String)c[1])
                + ",\"hudp\":" + c[2] + ",\"warn\":" + Rec.q(c[3] == null ? "" : (String)c[3]) + ",\"warnIn\":" + c[4]
                + ",\"spec\":" + Rec.q(DfUiSpectate.on ? DfUiSpectate.hudText() : "");
    }

    static final String HELLO = "hello 1 arena The Black Ring";
    static final String TEAMS = "team red DC4A3C Red team|team blue 3B82F6 Blue team";
    static final String MAP = "zone ring circle 7680.0 -10752.0 46.0 218.0 236.0 sealed|map 7680.0 -10752.0 200.0|rule free_reagents off|rule free_ammo off";

    static String[] cat(String a, String b, String c, String d) {
        return (a + "|" + b + "|" + c + "|" + d).split("\\|");
    }

    static final String V11 = "type tvt Team vs Team~Red against Blue; a team is out when all its players are out"
            + "|type ffa Free-for-All~everybody against everybody, last one standing wins"
            + "|type champ Champion Spawn~all together against waves of monsters and their champion"
            + "|mod monsters Random monsters~monsters join the fight now and then"
            + "|mod spells Random area spells~a warned area spell hits a random spot now and then";

    /** protocol v1.1 (spec 9): parsing checks + the new window / HUD states */
    static void v11() {
        String base = HELLO + "|" + TEAMS + "|" + MAP + "|" + V11;
        // parsing
        feed(cat(base, "me team=red ready=1 vote=champ in=0 gm=0 mods=monsters bleed=-1 name=Ealna Wrothtorpe",
                "state phase=idle next=champ why=majority ok=1 type=none tvt=1 ffa=1 votes=tvt:1,ffa:1,champ:3 ready=3 members=5 red=3 blue=2 auto=35 left=0 last=tvt minffa=2 minteam=1 matches=4 mods=monsters bleed=30",
                "modstate monsters want=2 ready=3 on=1|modstate spells want=1 ready=3 on=0|roster red 1/1 Ealna Wrothtorpe:RC;Lee Lee:T;Grimbold Ashenhelm:RC|roster blue 1/1 Third One:RCF;Fourth Two:"));
        ok(DfUiMode.types.size() == 3 && "Champion Spawn".equals(DfUiMode.typeName("champ")) && DfUiMode.votes("champ") == 3 && DfUiMode.votes("tvt") == 1, "v1.1 types + votes");
        ok(DfUiMode.mods.size() == 2 && DfUiMode.myMod("monsters") && !DfUiMode.myMod("spells") && DfUiMode.modState("monsters")[2] == 1, "v1.1 modifiers + modstate + me mods");
        ok("Ealna Wrothtorpe".equals(DfUiMode.str(DfUiMode.me, "name", "")), "me name= with a space (last key): " + DfUiMode.me.get("name"));
        DfUiMode.mod("spells", true);
        DfUiMode.mod("spells", false);
        DfUiMode.vote("champ");
        DfUiMode.nextLine(NOW);                                    // the hello ack
        String l1 = DfUiMode.nextLine(NOW + 2000L), l2 = DfUiMode.nextLine(NOW + 4000L);
        ok("!mode mod spells off".equals(l1) && "!mode vote champ".equals(l2), "v1.1 requests: " + l1 + " | " + l2);
        window("v11_teamstone_vote", "v1.1: three match types (server labels + hints), combinable modifiers, own row", "teamstone", "red");
        window("v11_teamstone_vote_compact", "v1.1 compact (1280 x 720): 3 roster rows, no hints", "teamstone", "red", true);
        // knockdown fight
        feed(cat(base, "me team=red ready=0 vote=tvt in=1 gm=0 mods=- bleed=23 name=Lee Lee",
                "state phase=fight next=tvt why=majority ok=0 type=tvt votes=tvt:3,ffa:1,champ:0 ready=0 members=5 red=3 blue=2 auto=-1 left=372 last=ffa minffa=2 minteam=1 matches=5 mods=spells",
                "roster red 1/1 Ealna Wrothtorpe:TM;Lee Lee:TMDK;Grimbold Ashenhelm:FMDO|roster blue 1/1 Third One:TM;Fourth Two:TMDK"));
        ok(DfUiMode.downedCount("red") == 1 && DfUiMode.aliveCount("red") == 1 && DfUiMode.bleedSeconds(NOW) == 23, "knockdown counts + bleed");
        window("v11_teamstone_knockdown", "v1.1 fight: DOWN (revivable) / OUT tags, you are down", "teamstone", "red");
        // a warned area spell near / on the player
        DfUiMode.onLine("warn 7690.0 -10745.0 6.0 4 Fireball", NOW);
        hudX = 7700f;
        hudZ = -10730f;
        window("v11_hud_warn_near", "v1.1 HUD: a warned area spell 18 m away (amber)", "teampick", "", true);
        hudX = 7691f;
        hudZ = -10744f;
        String[] wt = DfUiMode.warnText(NOW, hudX, hudZ, true);
        ok(wt != null && "1".equals(wt[1]) && wt[0].startsWith("MOVE!"), "warn: standing in it -> MOVE!");
        window("v11_hud_warn_inside", "v1.1 HUD: standing in a warned area spell (red)", "teampick", "", true);
        hudX = hudZ = Float.NaN;
        // Champion Spawn
        feed(cat(base, "me team=blue ready=0 vote=champ in=1 gm=0 mods=monsters bleed=-1 name=Third One",
                "state phase=fight next=champ why=majority ok=0 type=champ votes=tvt:0,ffa:0,champ:4 ready=0 members=4 red=2 blue=2 auto=-1 left=0 last=tvt minffa=2 minteam=1 matches=6 mods=monsters",
                "champ phase=2 phases=4 kills=18 target=30 boss=0 bosshp=100 left=100|roster red 1/1 Ealna Wrothtorpe:CM;Lee Lee:CMDK|roster blue 1/1 Third One:CM;Fourth Two:CM"));
        ok(DfUiMode.champProgress() == 60, "champ progress kills/target");
        window("v11_champion_phase", "v1.1 Champion Spawn phase 2 of 4 (HUD bar = kills)", "teamstone", "blue", true);
        DfUiMode.onLine("champ phase=4 phases=4 kills=0 target=0 boss=1 bosshp=62 left=-1", NOW);
        ok(DfUiMode.champProgress() == 62 && DfUiMode.hudText(NOW).indexOf("62%") > 0, "champ boss health");
        window("v11_champion_boss", "v1.1 Champion Spawn: the champion at 62%", "teamstone", "blue", true);
        // results
        DfUiMode.windowOps.clear();
        DfUiMode.onLine("state phase=end next=tvt why=majority ok=0 type=champ votes=tvt:0,ffa:0,champ:4 ready=0 members=4 red=2 blue=2 auto=-1 left=8 last=champ", NOW);
        DfUiMode.onLine("score Ealna Wrothtorpe:red:7:2:W;Lee Lee:red:3:0:W;Third One:blue:9:1:W;Fourth Two:blue:1:0:OW", NOW);
        ok(DfUiMode.windowOps.size() == 1 && "result".equals(((String[])DfUiMode.windowOps.getFirst())[0]) && DfUiMode.resultTitle().startsWith("Victory"),
                "score -> result window, champ victory: " + DfUiMode.resultTitle());
        window("v11_result_champion", "v1.1 result: Champion Spawn victory", "result", "");
        feed(cat(base, "me team=red ready=0 vote=tvt in=0 gm=0 mods=- bleed=-1 name=Ealna Wrothtorpe",
                "state phase=end next=tvt why=majority ok=0 type=tvt votes=tvt:3,ffa:1,champ:0 ready=0 members=5 red=3 blue=2 auto=-1 left=8 last=tvt",
                "roster red 1/1 Ealna Wrothtorpe:TW;Lee Lee:TWO;Grimbold Ashenhelm:FW|roster blue 1/1 Third One:TO;Fourth Two:TO"));
        DfUiMode.onLine("score Ealna Wrothtorpe:red:4:2:W;Lee Lee:red:1:0:OW;Grimbold Ashenhelm:red:2:1:W;Third One:blue:3:1:O;Fourth Two:blue:0:0:O;"
                + "Maximilian Wolfenstein-Hargreave:blue:0:0:O", NOW);
        ok("Red team wins".equals(DfUiMode.resultTitle()), "tvt result: " + DfUiMode.resultTitle());
        window("v11_result_tvt", "v1.1 result: Red team wins (you marked)", "result", "");
        window("v11_teamstone_after", "v1.1 team stone after a match (Last result button)", "teamstone", "red");
        window("v11_teampick_compact", "compact lobby (1280 x 720)", "teampick", "", true);
    }

    /** spec 9.6: the Loadouts window from loadout_sample.txt (real game items, loadout_sample.py) */
    static void loadouts(String dir) throws Exception {
        final java.util.Map layers = new java.util.HashMap();
        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(new java.io.File(dir, "loadout_layers.txt")), "UTF-8"));
        String l;
        while ((l = br.readLine()) != null) {
            int t = l.indexOf('\t');
            if (t > 0) layers.put(l.substring(0, t), l.substring(t + 1));
        }
        br.close();
        DfUiLoadout.resolver = new DfUiLoadout.Resolver() {
            public String layer(String r) {
                return (String)layers.get(r);
            }
        };
        DfUiMode.reset();
        DfUiLoadout.reset();
        br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(new java.io.File(dir, "loadout_sample.txt")), "UTF-8"));
        while ((l = br.readLine()) != null) {
            String m = DfUiMode.machine(l);
            if (m != null) DfUiMode.onLine(m, NOW);
        }
        br.close();
        ok(DfUiLoadout.catalogComplete && DfUiLoadout.catalog.size() > 150 && DfUiLoadout.names[1] != null && DfUiLoadout.names[3] == null
                && DfUiLoadout.savedItems(2).size() == 7, "loadouts parsed: " + DfUiLoadout.catalog.size() + " catalog items");
        // the client-side search / filters
        int plate = DfUiLoadout.filter("plate torso", "all", "").size(), chest = DfUiLoadout.filter("", "armour", "chest").size();
        int swords = DfUiLoadout.filter("sword", "weapon", "").size(), none = DfUiLoadout.filter("zzzz", "all", "").size();
        ok(plate >= 2 && chest >= 5 && swords >= 1 && none == 0 && DfUiLoadout.filter("", "all", "").size() == DfUiLoadout.catalog.size(),
                "search: 'plate torso' " + plate + ", armour+chest " + chest + ", sword " + swords);
        ok(DfUiLoadout.slotsOf("armour").contains("chest") && DfUiLoadout.slotsOf("weapon").isEmpty(), "slot filter row: armour slots " + DfUiLoadout.slotsOf("armour"));
        window("loadouts_saved", "Loadouts: 3 saved (Equip / Edit / Rename / Delete), 2 empty slots", "loadouts", "red");
        window("loadouts_saved_compact", "Loadouts compact (1280 x 720)", "loadouts", "red", true);
        // builder: edit the Archer, then add things
        DfUiLoadout.loadSaved(2);
        ok(DfUiLoadout.tab == DfUiLoadout.TAB_BUILD && DfUiLoadout.worn.containsKey("chest") && DfUiLoadout.worn.containsKey("main") && DfUiLoadout.pack.size() == 3,
                "Edit loads the saved loadout: worn " + DfUiLoadout.worn.keySet() + ", pack " + DfUiLoadout.pack.size());
        DfUiLoadout.cat = "all";
        window("loadouts_builder_all", "Builder: All items, the Archer loaded (paperdoll + backpack)", "loadouts", "red");
        DfUiLoadout.cat = "armour";
        DfUiLoadout.slotFilter = "chest";
        DfUiLoadout.query = "plate";
        window("loadouts_builder_armour_chest", "Builder: Armour > Chest, search 'plate'", "loadouts", "red");
        DfUiLoadout.clearBuild();
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("Full Plate Armour Set", "set", "").get(0)).id);
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("", "weapon", "").get(3)).id);
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("", "shield", "").get(1)).id);
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("", "weapon", "").get(7)).id);   // a second weapon: backpack
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("", "potion", "").get(0)).id);
        DfUiLoadout.add(((DfUiLoadout.Item)DfUiLoadout.filter("", "jewel", "neck").get(0)).id);
        DfUiLoadout.cat = "weapon";
        DfUiLoadout.slotFilter = "";
        DfUiLoadout.query = "";
        DfUiLoadout.target = 3;
        DfUiLoadout.buildName = "Knight 2";
        ok(!DfUiLoadout.worn.containsKey("set") && DfUiLoadout.worn.containsKey("chest") && DfUiLoadout.worn.containsKey("head") && DfUiLoadout.worn.size() >= 9
                && DfUiLoadout.worn.containsKey("main") && DfUiLoadout.worn.containsKey("off") && DfUiLoadout.pack.size() == 2,
                "a set adds its PIECES to their slots (no set token): worn " + DfUiLoadout.worn.keySet() + "; second weapon + potions packed");
        java.util.List bl0 = DfUiLoadout.buildLines(3);
        ok(((String)bl0.get(0)).indexOf(" 1w") < 0 && ((String)bl0.get(0)).indexOf(",1w") < 0, "no set token in the build: " + bl0.get(0));
        // the server's explicit piece list wins over the name match
        DfUiLoadout.Item fp = (DfUiLoadout.Item)DfUiLoadout.filter("Full Plate Armour Set", "set", "").get(0);
        ok(DfUiLoadout.setPieces(fp).length >= 9, "Full Plate set -> " + DfUiLoadout.setPieces(fp).length + " pieces by name");
        window("loadouts_builder_weapons", "Builder: a Full Plate set, weapons tab, saving to empty slot 3", "loadouts", "red");
        window("loadouts_builder_compact", "Builder compact (1280 x 720)", "loadouts", "red", true);
        // the build lines: parts under 200 characters with "!mode "
        for (int i = 0; i < 60; i++) DfUiLoadout.addPack(((DfUiLoadout.Item)DfUiLoadout.catalog.get(100 + i)).id, 1 + i);
        java.util.List bl = DfUiLoadout.buildLines(3);
        boolean shortOk = true;
        for (int i = 0; i < bl.size(); i++) if (("!mode " + bl.get(i)).length() >= 200) shortOk = false;
        ok(bl.size() >= 2 && shortOk && ((String)bl.get(0)).startsWith("loadout build 3 1/" + bl.size() + " "), "build parts: " + bl.size() + " lines < 200 chars: " + bl.get(0));
        DfUiLoadout.reset();
        DfUiLoadout.tab = DfUiLoadout.TAB_BUILD;
        window("loadouts_builder_loading", "Builder before the catalog arrived", "loadouts", "red");
        DfUiMode.reset();
        DfUiLoadout.reset();
    }

    /** where the match strip sits by default at several screen sizes, next to the default layout (DfUiLayout.plan) */
    static final StringBuilder screensJson = new StringBuilder();

    static void screens() {
        int[][] sizes = {{668, 40}, {144, 64}, {264, 276}, {527, 170}, {488, 98}, {200, 100}};   // ui_sim 4i: menu, compass, minimap, chat, action bar, description
        String[] names = {"Menu bar", "Compass", "Minimap", "Chat", "Action bar", "Target"};
        int[][] scr = {{1280, 720}, {1920, 1080}, {2560, 1440}, {3440, 1440}, {1024, 768}};
        for (int k = 0; k < scr.length; k++) {
            int W = scr[k][0], H = scr[k][1];
            int[][] r = DfUiLayout.plan(W, H, sizes);
            int[] p = DfUiModeHud.defaultPos(W, H, r[DfUiLayout.COMPASS][1] + r[DfUiLayout.COMPASS][3]);
            int stripH = DfUiModeHud.H + DfUiModeHud.BAR_H + 6 + DfUiModeHud.GAP + DfUiModeHud.WARN_H;
            int[] strip = {0, p[0], p[1], DfUiModeHud.W, stripH};
            boolean clear = true;
            for (int i = 0; i < 6; i++) if (overlap(strip, new int[]{0, r[i][0], r[i][1], r[i][2], r[i][3]})) clear = false;
            ok(clear && p[1] > r[DfUiLayout.COMPASS][1], W + "x" + H + ": strip at " + p[0] + "," + p[1] + " clear of the default layout");
            // a saved position survives a resolution change (fraction), and a far-away one is clamped
            int[] q = DfUiModeHud.fromFraction(0.1f, 0.5f, W, H), z = DfUiModeHud.fromFraction(1f, 1f, W, H);
            ok(q[0] >= 0 && z[0] + DfUiModeHud.W <= W && z[1] + stripH <= H, W + "x" + H + ": saved position clamped");
            if (k > 0) screensJson.append(",\n");
            screensJson.append("{\"w\":" + W + ",\"h\":" + H + ",\"strip\":[" + p[0] + "," + p[1] + "],\"boxes\":[");
            for (int i = 0; i < 6; i++) screensJson.append((i > 0 ? "," : "") + "[" + Rec.q(names[i]) + "," + r[i][0] + "," + r[i][1] + "," + r[i][2] + "," + r[i][3] + "]");
            screensJson.append("]}");
        }
        float[] rt = DfUiModeHud.readPrefs(DfUiModeHud.writePrefs(0.25f, 0.6f));
        ok(rt != null && Math.abs(rt[0] - 0.25f) < 1e-4 && Math.abs(rt[1] - 0.6f) < 1e-4 && DfUiModeHud.readPrefs("junk") == null
                && DfUiModeHud.readPrefs("<dfmodehud version=\"1\" reset=\"1\"/>")[0] < 0f, "strip position file round trip / reset");
    }

    /** spec 9.7: spectate (the pure parts: parsing, the cylinder clamp, the action gate, texts, the Spectate button) */
    static void spectate() {
        feed(cat(HELLO + "|" + TEAMS + "|" + MAP, "me team=none ready=0 vote=none in=0 gm=0 name=Watcher One",
                "state phase=fight next=tvt why=majority ok=0 type=tvt votes=tvt:2,ffa:0,champ:0 ready=0 members=3 red=2 blue=1 left=402 spectators=3",
                "roster red 1/1 Ealna Wrothtorpe:TM;Lee Lee:TMDK|roster blue 1/1 Third One:TM"));
        ok(DfUiMode.statusLine(NOW).indexOf("standing") >= 0, "status line in a fight");
        window("v11_teampick_spectate", "Lobby bindstone without a team: the Spectate button (match running)", "teampick", "");
        DfUiMode.onLine("spectate on 7680.0 -10752.0 120.0 214.0 300.0", NOW);
        ok(DfUiSpectate.pending == 1 && DfUiSpectate.cr == 120f && DfUiSpectate.y1 == 300f, "spectate on: cylinder parsed");
        float[] in = DfUiSpectate.clamp(7700f, 230f, -10760f, 7680f, -10752f, 120f, 214f, 300f);
        float[] out = DfUiSpectate.clamp(7900f, 400f, -10752f, 7680f, -10752f, 120f, 214f, 300f);
        ok(in == null && out != null && Math.abs(out[0] - 7800f) < 0.01f && out[1] == 300f && Math.abs(out[2] + 10752f) < 0.01f, "camera clamp to the cylinder");
        DfUiSpectate.on = true;                                 // the action gate while spectating
        // (the action ids are the game's, loaded from its action tree at run time; the simulator uses ids that cannot be a_Use)
        int notUse = crm.dXo == -7 ? -8 : -7, notUse2 = crm.dXo == -9 ? -10 : -9;
        boolean move = !DfUiSpectate.blocks(notUse, true, true), skill = DfUiSpectate.blocks(notUse2, false, true),
                shot = crm.dWB == crm.dXo || !DfUiSpectate.blocks(crm.dWB, false, true);
        DfUiSpectate.on = true;
        window("v11_spectating_hud", "Spectating: the match strip + the spectate pill", "teampick", "", true);
        DfUiSpectate.on = false;
        ok(move && skill && shot && !DfUiSpectate.blocks(notUse2, false, true), "spectate gate: movement / look / screenshot pass, skills blocked, nothing blocked when off");
        DfUiMode.onLine("spectate off match-over", NOW);
        ok(DfUiSpectate.pending == -1 && "match-over".equals(DfUiSpectate.lastReason), "spectate off parsed");
        DfUiSpectate.pending = 0;
        DfUiMode.reset();
    }

    public static void main(String[] a) throws Exception {
        String base = HELLO + "|" + TEAMS + "|" + MAP;
        feed(cat(base, "me team=none ready=0 vote=none in=0 gm=0",
                "state phase=idle next=tvt why=default ok=0 type=none tvt=0 ffa=0 ready=0 members=0 red=0 blue=0 auto=-1 left=0 last=none minffa=2 minteam=1 matches=0",
                "roster red 1/1|roster blue 1/1"));
        window("teampick_empty", "Lobby bindstone, nobody on a team yet", "teampick", "");
        feed(cat(base, "me team=none ready=0 vote=none in=0 gm=0",
                "state phase=idle next=tvt why=majority ok=1 type=none tvt=2 ffa=1 ready=3 members=4 red=3 blue=1 auto=42 left=0 last=tvt minffa=2 minteam=1 matches=4",
                "roster red 1/1 Ealna Wrothtorpe:RT;Lee Lee:F;Grimbold Ashenhelm:T|roster blue 1/1 Third One:RT"));
        window("teampick_choose", "Lobby bindstone: choose Red or Blue, both rosters with READY", "teampick", "");
        feed(cat(base, "me team=red ready=1 vote=tvt in=1 gm=0",
                "state phase=countdown next=tvt why=majority ok=1 type=tvt tvt=2 ffa=1 ready=4 members=4 red=3 blue=1 auto=-1 left=7 last=tvt minffa=2 minteam=1 matches=4",
                "roster red 1/1 Ealna Wrothtorpe:RTM;Lee Lee:RFM;Grimbold Ashenhelm:RTM|roster blue 1/1 Third One:RTM"));
        window("teampick_member_countdown", "Lobby bindstone when already on Red, countdown running", "teampick", "");
        feed(cat(base, "me team=red ready=0 vote=none in=0 gm=0",
                "state phase=idle next=tvt why=default ok=0 type=none tvt=0 ffa=0 ready=0 members=3 red=2 blue=1 auto=-1 left=0 last=none minffa=2 minteam=1 matches=0",
                "roster red 1/1 Ealna Wrothtorpe:;Lee Lee:|roster blue 1/1 Third One:"));
        window("teamstone_not_ready", "Red stone: not ready, no votes, what is missing", "teamstone", "red");
        feed(cat(base, "me team=red ready=1 vote=tvt in=0 gm=0",
                "state phase=idle next=tvt why=majority ok=1 type=none tvt=2 ffa=1 ready=3 members=4 red=3 blue=1 auto=42 left=0 last=ffa minffa=2 minteam=1 matches=4",
                "roster red 1/2 Ealna Wrothtorpe:RT;Lee Lee:F|roster red 2/2 Grimbold Ashenhelm:RT|roster blue 1/1 Third One:R|notice The Red team is full for now (3 v 1) - join the other team."));
        window("teamstone_ready_vote", "Red stone: ready, voted Team vs Team, auto start in 42 s, a notice", "teamstone", "red");
        feed(cat(base, "me team=red ready=0 vote=tvt in=1 gm=0",
                "state phase=fight next=tvt why=majority ok=0 type=tvt tvt=2 ffa=1 ready=0 members=4 red=3 blue=1 auto=-1 left=572 last=tvt minffa=2 minteam=1 matches=5",
                "roster red 1/1 Ealna Wrothtorpe:TM;Lee Lee:FMD;Grimbold Ashenhelm:TM|roster blue 1/1 Third One:TM"));
        window("teamstone_fight", "Red stone during the fight (who is down), HUD strip", "teamstone", "red");
        feed(cat(base, "me team=red ready=0 vote=none in=0 gm=0",
                "state phase=idle next=ffa why=one-side ok=1 type=none tvt=1 ffa=0 ready=2 members=3 red=2 blue=1 auto=-1 left=0 last=tvt minffa=2 minteam=1 matches=2",
                "roster red 1/1 Ealna Wrothtorpe:RT;Lee Lee:R|roster blue 1/1 Third One:"));
        window("teamstone_other_team", "F on the Blue stone while on Red", "teamstone", "blue");
        String[] nm = {"Aldric Thornwood", "Bryn Coldhammer", "Cassia Duskwhisper", "Dorn Ironjaw", "Elowen Brightwater", "Fenric Stormborn",
            "Gwyneth Ravensong", "Hadrik Stonefist", "Isolde Nightbloom", "Jareth Emberfall", "Kaelen Frostmantle", "Lyra Moonshadow"};
        StringBuilder red = new StringBuilder(), blue = new StringBuilder();
        for (int i = 0; i < nm.length; i++) {
            StringBuilder t = i % 2 == 0 ? red : blue;
            if (t.length() > 0) t.append(';');
            t.append(nm[i]).append(i % 3 == 0 ? ":RT" : ":F");
        }
        feed(cat(base, "me team=none ready=0 vote=none in=0 gm=0",
                "state phase=end next=tvt why=tie-last ok=0 type=tvt tvt=4 ffa=4 ready=0 members=14 red=8 blue=6 auto=-1 left=8 last=tvt minffa=2 minteam=1 matches=9",
                "roster red 1/1 " + red + ";Maximilian Wolfenstein-Hargreave:RT;Ninth Of Red:T|roster blue 1/1 " + blue));
        window("teampick_crowded", "Lobby with 8 v 6 (long names, + more), match over", "teampick", "");
        v11();
        // spec 9.4: Champion Spawn needs one ready player
        DfUiMode.onLine("state phase=idle next=champ why=majority ok=0 type=none votes=tvt:0,ffa:0,champ:1 ready=0 members=1 red=1 blue=0 auto=-1 left=0", NOW);
        String sl = DfUiMode.startLine(NOW);
        ok(sl.indexOf("one ready player") > 0 && sl.indexOf("each side") < 0 && sl.indexOf("2 ready") < 0, "champ: no second player / team asked for: " + sl);
        DfUiMode.onLine("state phase=idle next=champ why=majority ok=1 type=none votes=tvt:0,ffa:0,champ:1 ready=1 members=1 red=1 blue=0 auto=-1 left=0", NOW);
        ok(DfUiMode.startLine(NOW).startsWith("Starts when everyone is ready"), "champ ok=1: " + DfUiMode.startLine(NOW));
        // spec 9.5: rule quiet_skill_added
        feed(cat(HELLO + "|" + TEAMS, "me team=none ready=0 vote=none in=0 gm=0 name=New One", "state phase=idle", "roster red 1/1|roster blue 1/1"));
        DfUiMode.quietCount = 0;
        ok(!DfUiMode.quietTake("NOTIFICATION_SKILL_ADDED", NOW), "quiet: off before the rule");
        DfUiMode.onLine("rule quiet_skill_added on", NOW);
        int took = 0;
        for (int i = 0; i < 370; i++) if (DfUiMode.quietTake(i % 37 == 0 ? "NOTIFICATION_SKILL_POWERGROUP_UP" : "NOTIFICATION_SKILL_ADDED", NOW + i)) took++;
        ok(took == 370 && !DfUiMode.quietTake("NOTIFICATION_GENERIC", NOW) && DfUiMode.quietSummary(NOW + 400) == null, "quiet: 370 swallowed, other notifications pass, no summary mid-burst");
        DfUiMode.onLine("rule quiet_skill_added off", NOW + 500);
        String sum = DfUiMode.quietSummary(NOW + 500);
        ok(sum != null && sum.indexOf("370 skills") > 0 && DfUiMode.quietSummary(NOW + 600) == null && !DfUiMode.quietTake("NOTIFICATION_SKILL_ADDED", NOW + 700),
                "quiet: one summary when the rule goes off, then normal: " + sum);
        DfUiMode.reset();
        ok(!DfUiMode.quietTake("NOTIFICATION_SKILL_ADDED", NOW), "quiet: a server without the rule shows every skill line");
        loadouts(a.length > 0 ? new java.io.File(a[0]).getParent() : ".");
        spectate();
        if (a.length > 1) {
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(a[1]), "UTF-8"));
            int got = 0;
            String l, lastOpen = null, lastArg = "";
            DfUiMode.reset();
            while ((l = br.readLine()) != null) {
                String m = DfUiMode.machine(l);
                if (m == null) continue;
                DfUiMode.onLine(m, NOW);
                got++;
                if (m.startsWith("open ")) {
                    String[] w = m.split("\\s+");
                    lastOpen = w[1];
                    lastArg = w.length > 2 ? w[2] : "";
                }
            }
            br.close();
            System.out.println("  captured: " + got + " [mode] lines, mode " + DfUiMode.modeId + " (" + DfUiMode.title + "), teams " + DfUiMode.teams.size()
                    + ", me " + DfUiMode.me + ", last open " + lastOpen + " " + lastArg);
            ok(DfUiMode.active && DfUiMode.teams.size() >= 2, "captured lines: an active mode with teams");
            if (DfUiMode.active && DfUiMode.teams.size() >= 1) {
                window("captured_teampick", "From the staging server's own lines: lobby bindstone", "teampick", "");
                String st = DfUiMode.myTeam().equals("none") ? ((DfUiMode.Team)DfUiMode.teams.get(0)).id : DfUiMode.myTeam();
                window("captured_teamstone", "From the staging server's own lines: team stone", "teamstone",
                        lastOpen != null && lastOpen.equals("teamstone") ? lastArg : st);
            }
        }
        Writer w = new OutputStreamWriter(new FileOutputStream(a.length > 0 ? a[0] : "mode_sim.json"), "UTF-8");
        screens();
        w.write("{\"screens\":[\n" + screensJson + "],\n\"windows\":[\n" + out + "]}\n");
        w.close();
        System.out.println("mode sim: " + oks + " ok, " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
