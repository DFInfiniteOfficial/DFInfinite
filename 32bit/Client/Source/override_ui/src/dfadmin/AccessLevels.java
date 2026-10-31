package dfadmin;

/**
 * SFPlayerAccessLevelType (javap of Build/All/test1048.jar, re-checked 2026-10-23): 17 constants PLAYER (0),
 * GAME_MASTER_01..15 (1..15), ADMIN (16), and six ALIASES that are static fields pointing at existing constants:
 * TRAINEE = GAME_MASTER_02 (2), NOOB = GAME_MASTER_04 (4), EXPERIENCED = GAME_MASTER_06 (6), SHIFTLEAD = GAME_MASTER_08 (8),
 * LEAD = GAME_MASTER_10 (10), MASTER = GAME_MASTER_15 (15). A chat proxy registers a command when hip.acL.ordinal() >=
 * gate.ordinal(); ADMIN (16) passes every gate. (v3/v4 had the aliases as ordinals 17..22, so an ADMIN saw "Needs
 * TRAINEE" - fixed.) getAccessLevelType(name) only knows the 17 constant names (adm_set_player_access_level wants them).
 */
public final class AccessLevels {
    public static final String[] NAMES = {
        "PLAYER", "GAME_MASTER_01", "GAME_MASTER_02", "GAME_MASTER_03", "GAME_MASTER_04", "GAME_MASTER_05",
        "GAME_MASTER_06", "GAME_MASTER_07", "GAME_MASTER_08", "GAME_MASTER_09", "GAME_MASTER_10", "GAME_MASTER_11",
        "GAME_MASTER_12", "GAME_MASTER_13", "GAME_MASTER_14", "GAME_MASTER_15", "ADMIN"
    };
    /** the game's alias names and the constant they point at */
    public static final String[][] ALIASES = {{"TRAINEE", "2"}, {"NOOB", "4"}, {"EXPERIENCED", "6"}, {"SHIFTLEAD", "8"}, {"LEAD", "10"}, {"MASTER", "15"}};

    private AccessLevels() {}

    public static int ordinal(String name) {
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(name)) return i;
        }
        for (int i = 0; i < ALIASES.length; i++) {
            if (ALIASES[i][0].equals(name)) return Integer.parseInt(ALIASES[i][1]);
        }
        return Integer.MAX_VALUE;
    }

    public static String name(int ordinal) {
        return ordinal >= 0 && ordinal < NAMES.length ? NAMES[ordinal] : ("#" + ordinal);
    }
}
