package dfadmin;

import java.util.ArrayList;
import java.util.List;

/**
 * Presentation knowledge for the admin window: placeholders/examples per parameter (from how the proxies parse
 * them), which picker a field gets, how commands are grouped into sections, and the "Quick actions" list.
 */
public final class Hints {
    private Hints() {}

    /** Quick actions: {section title, word, word, ...}. Words missing from the table are skipped. */
    public static final String[][] QUICK = {
        {"Teleport", "gm_teleport_to_coord", "gm_teleport_to_position", "gm_teleport_to_tile", "gm_teleport_to_player",
                "gm_quick_teleport_to_player", "gm_quick_teleport_to_tile", "summon_player"},
        {"Spawn", "spawn_monster", "spawn_monsters", "spawn_corpse", "spawn_wildlife"},
        {"Items", "equip", "equip_bank", "equip_container", "inventory_backpack_clear"},
        {"Skills", "skill_set_level_for_all", "skill_add_all", "skill_add", "skill_set_level"},
        {"Player", "gm_godmode", "gm_invisibility", "adm_set_player_access_level", "adm_make_game_master",
                "action_revive", "action_perform_invulnerability_effect", "set_player_name"},
        {"Server", "config_print_values", "gm_list_players", "config_enable_global_regeneration"},
    };

    /** Placeholder / example for a parameter name (what the game's parser expects). */
    public static String hint(Command c, Param p) {
        String n = p.name.toLowerCase();
        if (n.equals("position")) return "[x, y, z]  e.g. [4000, 520, 3000]";
        if (n.equals("coordinate")) return "map coords  1'2W 3'4S";
        if (n.equals("tile_name")) return "tile letter(s)+number  e.g. H12, Ab7";
        if (n.equals("player_name")) return "character name  First Last";
        if (n.equals("access_level_name")) return "player | game_master_01..15 | admin | trainee | noob | experienced | shiftlead | lead | master";
        if (n.equals("equipment_list")) return "name:qty;name:qty  ('...' adds name:1 - spaces are fine, quoting is done for you)";
        if (n.equals("skill_level")) return "0 .. 100";
        if (n.equals("skill_name")) return "exact skill name  ('...' picks)";
        if (n.equals("duration")) return "seconds";
        if (n.equals("magnitude")) return "number";
        if (n.equals("send_to_self")) return "true = me, false = my target";
        if (n.equals("config_value")) return "on / off";
        if (n.equals("message")) return "free text";
        if (n.equals("effect_name")) return "effect resource name";
        if (n.equals("attribute_name")) return "attribute name, e.g. health";
        if (n.equals("attribute_value")) return "number";
        if (n.equals("city_name")) return "player city name";
        if (n.equals("interval")) return "minutes, -1 = default";
        if (n.indexOf("monster") >= 0 || n.equals("resource_name")) {
            if (c.word.equals("spawn_monsters")) return "monster GROUP node, e.g. r_Goblins  ('...' picks nodes)";
            if (c.word.indexOf("monster") >= 0) return "monster, e.g. r_Goblin Scout  ('...' picks)";
            return "exact resource tree name  ('...' picks)";
        }
        return p.desc == null ? "" : p.desc;
    }

    /** Picker kind for a field: "monster" (leaves under r_Monsters), "monsternode" (groups), "resource", "skill" or null. */
    public static String pickerKind(Command c, Param p) {
        String n = p.name.toLowerCase();
        if (p.isBoolean() || p.isNumeric()) return null;
        if (c.word.equals("spawn_monsters")) return "monsternode";
        if (c.word.indexOf("monster") >= 0 && (n.indexOf("resource") >= 0 || n.indexOf("monster") >= 0)) return "monster";
        if (n.indexOf("monster") >= 0) return "monster";
        if (n.equals("skill_name") || n.equals("skill")) return "skill";
        if (n.indexOf("resource") >= 0 || n.indexOf("item_name") >= 0 || n.equals("item") || n.indexOf("equipment") >= 0
                || n.equals("recipe_name")) return "resource";
        return null;
    }

    /** True when picking should append "name:1;" instead of replacing the field (equipment lists). */
    public static boolean pickerAppends(Param p) {
        return p.name.toLowerCase().indexOf("equipment") >= 0;
    }

    public static String appendPick(String existing, String name) {
        String e = existing == null ? "" : existing.trim();
        if (e.length() > 0 && !e.endsWith(";")) e = e + ";";
        return e + name + ":1";
    }

    /** Section title inside a tab. */
    public static String groupOf(Command c) {
        if (c.proxy.equals("hba")) {
            String w = c.word;
            if (w.startsWith("gm_quick_teleport") || w.startsWith("gm_teleport") || w.endsWith("_recall") || w.equals("stuck") || w.equals("summon_player")) return "Teleport";
            if (w.startsWith("spawn_")) return "Spawn";
            if (w.startsWith("config_")) return "Config switches";
            if (w.startsWith("camera_")) return "Camera";
            if (w.startsWith("specialeffect_")) return "Special effects";
            if (w.startsWith("action_")) return "Actions on me / my target";
            if (w.startsWith("adm_")) return "Access levels";
            if (w.startsWith("gm_clan") || w.startsWith("gm_inventory") || w.startsWith("gm_seafortress")) return "Clans and inventories (queries)";
            if (w.startsWith("gm_monitor") || w.startsWith("gm_notify") || w.startsWith("gm_player_monitor")) return "Monitoring";
            if (w.startsWith("gm_")) return "Game master";
            if (w.startsWith("xml_") || w.startsWith("transaction_")) return "Data / transactions";
            return "Other game logic";
        }
        return c.proxyName;
    }

    public static boolean matches(Command c, String query) {
        if (query == null) return true;
        String q = query.trim().toLowerCase();
        if (q.length() == 0) return true;
        String[] terms = q.split("\\s+");
        String hay = (c.word + " " + c.desc + " " + c.proxyName + " " + c.category + " " + paramNames(c)).toLowerCase();
        for (int i = 0; i < terms.length; i++) {
            if (hay.indexOf(terms[i]) < 0) return false;
        }
        return true;
    }

    public static String paramNames(Command c) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.params.length; i++) sb.append(c.params[i].name).append(' ');
        return sb.toString();
    }

    public static List search(String query) {
        List out = new ArrayList();
        List all = CommandTable.all();
        for (int i = 0; i < all.size(); i++) {
            Command c = (Command) all.get(i);
            if (matches(c, query)) out.add(c);
        }
        return out;
    }
}
