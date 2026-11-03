package dfadmin;

import java.util.ArrayList;
import java.util.List;

/**
 * Admin window v5 (2026-10-23, admin_menu.md section 12): the buttons of the "Player actions" page - what can be done
 * to the selected player (or to yourself). Each: {id, group, label, minimum tier, for whom ("me", "other", "both"),
 * game commands sent (their own gates are the server's truth), hint}. Pure data; the simulator lists every action
 * whose tier is below the game's own gate of a command it sends (the server will refuse those until the tier's level
 * is raised or the gate changed - see admin_menu.md 12).
 */
public final class Actions {
    private Actions() {}

    public static final String[] GROUPS = {"Teleport", "Give", "Stats", "State", "Access", "Inventory"};

    public static final String[][] ALL = {
        {"tp_to", "Teleport", "Go to them", "1", "other", "gm_teleport_to_player", "You appear where they are."},
        {"tp_bring", "Teleport", "Bring them to me", "2", "other", "gm_recall_of_player", "They are pulled to where you stand."},
        {"tp_send", "Teleport", "Send to a saved spot", "2", "other", "gm_teleport_to_position gm_force_recall_of_player", "You go to the spot, then pull them to you there."},
        {"tp_spot", "Teleport", "Go to a saved spot", "1", "me", "gm_teleport_to_position", "Your saved spots (World and places has more)."},
        {"give_item", "Give", "Give item", "2", "me", "equip", "Into your own backpack."},
        {"give_gold", "Give", "Give gold", "2", "me", "equip", "Coins into your own backpack."},
        {"attr_value", "Stats", "Set all attributes", "2", "both", "", "All seven attributes to the value (clamped to each one's range)."},
        {"attr_max", "Stats", "All attributes to max", "2", "both", "", "Each attribute to its own maximum."},
        {"skills_all", "Stats", "All skills to 100", "2", "me", "skill_add_all skill_set_level_for_all", "Learns every skill you lack and sets all to 100."},
        {"skill_one", "Stats", "Set one skill", "2", "both", "skill_set_level", "Search a skill, set its level."},
        {"vitals", "Stats", "Fill health, mana, stamina", "2", "me", "attribute_set_vitalstats_max", "All three to their maximum."},
        {"god_on", "State", "God mode on", "2", "both", "gm_godmode", "Nothing can hurt them."},
        {"god_off", "State", "God mode off", "2", "both", "gm_godmode", ""},
        {"invis_on", "State", "Invisible", "2", "me", "gm_invisibility", "Players cannot see you."},
        {"invis_off", "State", "Visible", "2", "me", "gm_invisibility", ""},
        {"badge_off", "State", "Hide my badge", "2", "me", "", "Hides the staff shield badge over your head from everyone (kept after relog; /badge off)."},
        {"badge_on", "State", "Show my badge", "2", "me", "", "Shows your staff badge again (/badge on)."},
        {"revive", "State", "Revive me", "1", "me", "action_revive", "Brings you back to life."},
        {"revive_target", "State", "Revive my target", "1", "me", "action_revive", "The player or creature you have targeted in the world."},
        {"kill_target", "State", "Kill my target", "2", "me", "ai_die", "The monster you have targeted in the world."},
        {"kick", "State", "Kick", "2", "other", "gm_kick", "Removes them from the game (they can log in again)."},
        {"ban", "State", "Ban", "3", "other", "gm_ban", "Kicks and keeps them out for the ban length."},
        {"tier", "Access", "Set tier", "3", "other", "adm_set_player_access_level", "Support, GM, Admin or back to Player. Takes effect at their next login."},
        {"items_list", "Inventory", "List their items", "1", "other", "gm_inventory_list_player", "Everything they carry, into the replies."},
        {"clear_backpack", "Inventory", "Clear backpack", "2", "me", "inventory_backpack_clear", "Deletes everything in your backpack."},
        {"clear_inventory", "Inventory", "Clear everything I carry", "2", "me", "inventory_clear", "Deletes everything you carry."},
        {"clear_items", "Inventory", "Delete all their items", "2", "other", "gm_clearitems", "Deletes every item the character owns."},
    };

    public static String[] byId(String id) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i][0].equals(id)) return ALL[i];
        return null;
    }

    public static List inGroup(String group, boolean me) {
        List out = new ArrayList();
        for (int i = 0; i < ALL.length; i++) {
            String[] a = ALL[i];
            if (!a[1].equals(group)) continue;
            if (me && a[4].equals("other")) continue;
            if (!me && a[4].equals("me")) continue;
            out.add(a);
        }
        return out;
    }

    public static int tier(String[] a, boolean me) {
        int t = Integer.parseInt(a[3]);
        return t;
    }

    public static String[] commands(String[] a, boolean me) {
        if (!me && a[0].equals("skill_one")) return new String[]{"skill_set_level_for_player"};
        String g = a[5].trim();
        return g.length() == 0 ? new String[0] : g.split(" ");
    }
}
