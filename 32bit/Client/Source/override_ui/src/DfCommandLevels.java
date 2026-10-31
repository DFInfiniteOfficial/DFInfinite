// override_ui + server (2026-10-23, Source/notes/chat_commands.md "Command permission table"): the owner's command-permission override
// table. ONE master file (Source/override_ui/command_levels.txt, "<command> = Support|GM|Admin"), read by the New UI client (hwv: which
// game commands are registered at your level) and by the server (SFPlayerAccessLevelType gates). The built-in DEFAULT below is the master
// file at build time (bash Source/tools/gen_command_levels.sh); a file named by -Ddfhost.commandLevels (or ./command_levels.txt) replaces it.
// Pure Java (no game classes), so the simulator and the headless tests use it as is. Never grants a command to Player (level 0).
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public final class DfCommandLevels {
    public static final int SUPPORT = 1, GM = 15, ADMIN = 16;
    //GENERATED-BEGIN
    static final String DEFAULT = ""
        + "gm_teleport_to_player = Support\n"
        + "gm_teleport_to_position = Support\n"
        + "gm_teleport_to_coord = Support\n"
        + "gm_teleport_to_tile = Support\n"
        + "gm_teleport_to_city = Support\n"
        + "gm_quick_teleport_to_player = Support\n"
        + "gm_quick_teleport_to_position = Support\n"
        + "gm_quick_teleport_to_coord = Support\n"
        + "gm_quick_teleport_to_tile = Support\n"
        + "gm_quick_teleport_to_city = Support\n"
        + "gm_jump = Support\n"
        + "gm_list_players = Support\n"
        + "gm_player_bindstone = Support\n"
        + "gm_player_item_list = Support\n"
        + "gm_inventory_query_player = Support\n"
        + "gm_inventory_list_player = Support\n"
        + "gm_inventory_query_clan = Support\n"
        + "gm_inventory_list_clan = Support\n"
        + "gm_clan_info = Support\n"
        + "gm_clan_members = Support\n"
        + "gm_clan_relations = Support\n"
        + "gm_clan_holdings = Support\n"
        + "gm_clancity_owner = Support\n"
        + "gm_clancity_history = Support\n"
        + "gm_clancity_bindstone = Support\n"
        + "gm_seafortress_info = Support\n"
        + "action_revive = Support\n"
        + "spawn_monster = GM\n"
        + "spawn_monsters = GM\n"
        + "spawn_wildlife = GM\n"
        + "gm_godmode = GM\n"
        + "gm_invisibility = GM\n"
        + "spawn_resource = GM\n"
        + "spawn_resource_mesh = GM\n"
        + "spawn_corpse = GM\n"
        + "skill_add_all = GM\n"
        + "skill_set_level_for_all = GM\n"
        + "attribute_set_vitalstats = GM\n"
        + "attribute_set_vitalstats_max = GM\n"
        + "ai_die = GM\n"
        + "gm_area_message = GM\n"
        + "gm_ban = Admin\n"
        ;
    //GENERATED-END

    private static Map table;
    private static String source = "built-in";

    private DfCommandLevels() {
    }

    public static int tierLevel(String tier) {
        String t = tier == null ? "" : tier.trim().toLowerCase();
        if (t.equals("support")) return SUPPORT;
        if (t.equals("gm")) return GM;
        if (t.equals("admin")) return ADMIN;
        return -1;
    }

    static Map parse(BufferedReader r) throws java.io.IOException {
        Map m = new HashMap();
        String line;
        while ((line = r.readLine()) != null) {
            int h = line.indexOf('#');
            if (h >= 0) line = line.substring(0, h);
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            int lv = tierLevel(line.substring(eq + 1));
            String name = line.substring(0, eq).trim().toLowerCase();
            if (lv > 0 && name.length() > 0) m.put(name, new Integer(lv));
        }
        return m;
    }

    private static synchronized Map table() {
        if (table != null) return table;
        Map m = null;
        String path = System.getProperty("dfhost.commandLevels", "command_levels.txt");
        File f = new File(path);
        if (f.isFile()) {
            try {
                BufferedReader r = new BufferedReader(new FileReader(f));
                try {
                    m = parse(r);
                    source = f.getPath();
                } finally {
                    r.close();
                }
            } catch (Exception e) {
                m = null;
            }
        }
        if (m == null) {
            try {
                m = parse(new BufferedReader(new StringReader(DEFAULT)));
            } catch (Exception e) {
                m = new HashMap();
            }
        }
        table = m;
        return m;
    }

    /** where the table came from ("built-in" or the file) */
    public static String source() {
        table();
        return source;
    }

    /** the override level of a command (SUPPORT / GM / ADMIN) or -1 when the game's own level stays */
    public static int override(String command) {
        if (command == null) return -1;
        Integer v = (Integer) table().get(command.toLowerCase());
        return v == null ? -1 : v.intValue();
    }

    /** the level a command needs: the table's, else the stock level; a stock Player command (0) is never touched */
    public static int effective(String command, int stockLevel) {
        if (stockLevel <= 0) return stockLevel;
        int o = override(command);
        return o > 0 ? o : stockLevel;
    }

    public static int size() {
        return table().size();
    }
}
