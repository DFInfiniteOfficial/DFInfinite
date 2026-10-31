package dfadmin;

import java.util.ArrayList;
import java.util.List;

/**
 * Admin window v4 (2026-10-23, Source/notes/admin_menu.md section 11): the command lines the task forms send. Pure
 * Java (the simulator checks every builder). Every line is a slash-less chat command line, handed to the game exactly
 * like the chat input does (DfAdminHook.send); nothing here talks to the server itself.
 */
public final class TaskLines {
    private TaskLines() {}

    /** the most items one Give may create in one go (equip makes one row per item; the r_Arrows:1000 lesson) */
    public static final int MAX_QTY = 1000;
    /** spawn_monster repeated at most this often per click */
    public static final int MAX_SPAWN = 10;

    /** tasks that change or remove things for good: their button asks for a second click */
    public static final String[] DESTRUCTIVE = {"clear_backpack", "clear_inventory", "clear_items", "kill_target", "kick", "ban", "tier",
            "spawn_group", "clan_rank", "give_cat"};

    public static boolean destructive(String id) {
        for (int i = 0; i < DESTRUCTIVE.length; i++) if (DESTRUCTIVE[i].equals(id)) return true;
        return false;
    }

    /** "12", " 7 " -> 12 / 7; anything else -> def; clamped to 1..max */
    public static int count(String s, int def, int max) {
        int n;
        try {
            n = Integer.parseInt(s == null ? "" : s.trim());
        } catch (NumberFormatException e) {
            n = def;
        }
        return Math.max(1, Math.min(max, n));
    }

    public static float number(String s, float def) {
        try {
            return Float.parseFloat(s == null ? "" : s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** equip "name:qty" (the whole list quoted, as frd.jv splits it on ; and :) */
    public static String giveItem(String name, int qty) {
        return "equip " + CommandLine.quote(name.trim() + ":" + qty);
    }

    /** one spawn_monster per monster (the command spawns one); a group node goes to spawn_monsters once */
    public static List spawn(String name, int count, boolean group) {
        List out = new ArrayList();
        String n = arg(name);
        if (group) {
            out.add("spawn_monsters " + n);
        } else {
            for (int i = 0; i < count; i++) out.add("spawn_monster " + n);
        }
        return out;
    }

    /** "[4776.5, 233.0, -2633.0]" - the format SFVector3.fromString reads */
    public static String pos(float x, float y, float z) {
        return "[" + one(x) + ", " + one(y) + ", " + one(z) + "]";
    }

    static String one(float v) {
        long t = Math.round(v * 10.0);
        String s = (t < 0 ? "-" : "") + Math.abs(t) / 10 + "." + Math.abs(t) % 10;
        return s;
    }

    public static String teleport(float x, float y, float z) {
        return "gm_teleport_to_position " + pos(x, y, z);       // SINGLE_STRING: the rest of the line, unquoted
    }

    /** every skill the character lacks, then every skill to that level */
    public static List skills(int level) {
        List out = new ArrayList();
        out.add("skill_add_all " + level);
        out.add("skill_set_level_for_all " + level);
        return out;
    }

    /** a plain chat line, as the chat input sends text without a slash: say '<text>' (ivk.b escaping of ' and \) */
    public static String chat(String text) {
        StringBuilder sb = new StringBuilder("say '");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\'' || c == '\\') sb.append('\\');
            sb.append(c);
        }
        return sb.append('\'').toString();
    }

    /** the server's own chat command (the !commands of this server), e.g. !attributes 100, !help */
    public static String bang(String text) {
        String t = text.trim();
        return chat(t.startsWith("!") ? t : "!" + t);
    }

    /** level = one of the game's 17 constant names (Tiers.levelFor); getAccessLevelType ignores case */
    public static String access(String player, String level) {
        return "adm_set_player_access_level " + arg(player) + " " + level.trim().toUpperCase();
    }

    /** a STRING parameter: quoted when it has a space (character names "First Last") */
    public static String arg(String v) {
        String t = v == null ? "" : v.trim();
        return CommandLine.needsQuotes(t) ? CommandLine.quote(t) : t;
    }

    /** a world position from a saved-spot / place line "x, y, z" (or "[x, y, z]"); null if it does not read */
    public static float[] parsePos(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.startsWith("[")) t = t.substring(1);
        if (t.endsWith("]")) t = t.substring(0, t.length() - 1);
        String[] p = t.split("[,\\s]+");
        List v = new ArrayList();
        for (int i = 0; i < p.length; i++) if (p[i].length() > 0) v.add(p[i]);
        if (v.size() != 3) return null;
        try {
            return new float[]{Float.parseFloat((String) v.get(0)), Float.parseFloat((String) v.get(1)), Float.parseFloat((String) v.get(2))};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
