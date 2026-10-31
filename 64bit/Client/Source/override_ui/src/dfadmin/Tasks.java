package dfadmin;

import java.util.ArrayList;
import java.util.List;

/**
 * Admin window v4 (2026-10-23, Source/notes/admin_menu.md section 11): the task cards - the GM actions people actually
 * use, each a small form - and the left navigation. Pure data (the simulator checks that every command a task sends
 * exists in CommandTable and that every view has tasks); DfAdminWindow builds each card's fields by its id.
 */
public final class Tasks {
    private Tasks() {}

    /** pages under the player list: {key, title, subtitle} */
    public static final String[][] VIEWS = {
        {"actions", "Player actions", "for the selected player"},
        {"explore", "Explore (GM)", "fly, speed, time of day, weather"},   // [admin tools 2026-10-27] DfAdminWindow.explorePage
        {"world", "World & places", "teleport yourself, spawn"},
        {"clans", "Clan tools (GM)", "inspect or fix any clan"},
        {"server", "Server", "messages, server commands"},
        {"all", "All commands", "every chat command"},
    };

    /** {id, view, title, one-line help, game commands sent, minimum tier (Tiers)} */
    public static final String[][] TASKS = {
        {"here", "world", "Where am I", "Your position; save it as a named spot.", "", "1"},
        {"spots", "world", "Saved spots", "Your own spots, kept between sessions.", "gm_teleport_to_position", "1"},
        {"places", "world", "Places", "Capitals, cities, hamlets, dungeon entrances, chaos stones - from the world map data.", "gm_teleport_to_position", "1"},
        {"monster_spots", "world", "Monster spots", "Where a monster spawns (the world map's spawn points).", "gm_teleport_to_position", "1"},
        {"exact", "world", "Exact position or tile", "x, y, z in metres, or a map tile like H12.", "gm_teleport_to_position gm_teleport_to_tile", "1"},
        {"spawn", "world", "Spawn monsters", "Search monsters and monster groups; a group spawns every monster under it.", "spawn_monster spawn_monsters", "2"},
        {"spawn_other", "world", "Spawn wildlife or a resource", "An exact resource tree name.", "spawn_wildlife spawn_resource", "2"},
        {"switches", "world", "Server switches", "Test switches of the game logic, on or off.", "config_use_short_corpse_timer", "3"},
        {"clan_lookup", "clans", "Clan lookup", "GM tool for any clan - your own clan rank does not matter here.", "gm_clan_info gm_clan_members", "1"},
        {"city_lookup", "clans", "City lookup", "GM tool: who owns a clan city, its history, or go there.", "gm_clancity_owner gm_teleport_to_city", "1"},
        {"clan_rank", "clans", "Fix a clan rank", "GM tool: sets a member's rank in any clan.", "gm_clan_set_player_rank", "2"},
        {"server_values", "server", "Server values", "Prints the game logic's config values into the replies.", "config_print_values", "3"},
        {"area_message", "server", "Message to the area", "A system message to every player around you.", "gm_area_message", "2"},
        {"bang", "server", "Server commands", "This server's own commands: the list, or type one.", "", "1"},
    };

    public static String[] byId(String id) {
        for (int i = 0; i < TASKS.length; i++) if (TASKS[i][0].equals(id)) return TASKS[i];
        return null;
    }

    public static List forView(String view) {
        List out = new ArrayList();
        for (int i = 0; i < TASKS.length; i++) if (TASKS[i][1].equals(view)) out.add(TASKS[i]);
        return out;
    }

    /** the game commands a task sends (their own level gates are the server's truth) */
    public static String[] gates(String[] task) {
        String g = task[4].trim();
        if (g.length() == 0) return new String[0];
        return g.split(" ");
    }

    public static int tier(String[] task) {
        return Integer.parseInt(task[5]);
    }

    public static boolean matches(String[] task, String query) {
        String q = query == null ? "" : query.trim().toLowerCase();
        if (q.length() == 0) return false;
        String hay = (task[2] + " " + task[3] + " " + task[4] + " " + task[1]).toLowerCase();
        String[] terms = q.split("\\s+");
        for (int i = 0; i < terms.length; i++) if (hay.indexOf(terms[i]) < 0) return false;
        return true;
    }

    public static String viewTitle(String key) {
        for (int i = 0; i < VIEWS.length; i++) if (VIEWS[i][0].equals(key)) return VIEWS[i][1];
        return key.equals("search") ? "Search" : key;
    }
}
