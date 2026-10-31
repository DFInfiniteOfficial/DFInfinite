package dfadmin;

/**
 * The owner's staff tiers (final decision 2026-10-23, Source/notes/admin_menu.md section 12; docs/DEVELOPER_GUIDE.md
 * "Access tiers"). Defined ONCE here; the window never shows the game's raw level names (TRAINEE, NOOB, MASTER ...).
 *   Admin    game level 16 (ADMIN)            everything
 *   GM       game level 15 (GAME_MASTER_15 = the game's MASTER)   all GM work: teleport self / others, god mode,
 *                                              invisible, revive, kill, kick, give items / gold, stats / skills,
 *                                              inventory tools, clan / city GM fixes - NOT access levels, server
 *                                              switches / config, bans, or the game's ADMIN-only commands
 *   Support  game level 1 (GAME_MASTER_01)    helping players: teleport self to players / places, revive, look up
 *                                              players / items / clans; no giving, no killing, no stats
 *   Player   game level 0                      no staff commands; the admin window does not open
 * Levels 2..14 (none are handed out) count as Support. Pure Java (the simulator checks it).
 */
public final class Tiers {
    private Tiers() {}

    public static final int PLAYER = 0, SUPPORT = 1, GM = 2, ADMIN = 3;
    public static final String[] NAMES = {"Player", "Support", "GM", "Admin"};
    /** the game level a tier is set to (adm_set_player_access_level <name> <level>) */
    public static final String[] LEVELS = {"PLAYER", "GAME_MASTER_01", "GAME_MASTER_15", "ADMIN"};
    public static final int[] LEVEL_ORDINALS = {0, 1, 15, 16};
    public static final String[] WHAT = {
        "No staff commands, no admin window.",
        "Helps players: teleport to players and places, revive, look players, items and clans up.",
        "All GM work: teleport anyone, god mode, give items, stats, kick, inventory and clan fixes.",
        "Everything, incl. access levels, server switches and bans."};

    /** the tier of a game access level ordinal */
    public static int of(int ordinal) {
        if (ordinal >= 16) return ADMIN;
        if (ordinal >= 15) return GM;
        if (ordinal >= 1) return SUPPORT;
        return PLAYER;
    }

    public static String name(int tier) {
        return tier >= 0 && tier < NAMES.length ? NAMES[tier] : "?";
    }

    /** "GM and above" / "Admin only" */
    public static String lock(int tier) {
        return tier >= ADMIN ? "Admin only" : name(tier) + " and above";
    }

    public static String levelFor(int tier) {
        return LEVELS[Math.max(0, Math.min(ADMIN, tier))];
    }
}
