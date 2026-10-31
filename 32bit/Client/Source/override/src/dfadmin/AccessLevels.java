package dfadmin;

/**
 * Mirror of spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType's constant order, so the window
 * can compare a command's gate with hip.acL (the player's level, set from the server's access field) without
 * depending on that class here. The order was taken with javap from Build/All/test1048.jar on 2026-10-20.
 * NOTE: ADMIN is ordinal 16 and the GM ranks TRAINEE..MASTER come AFTER it (17..22); a chat proxy registers a
 * command only when hip.acL.ordinal() >= gate.ordinal(), so an ADMIN account does not get TRAINEE+ commands.
 */
public final class AccessLevels {
    public static final String[] NAMES = {
        "PLAYER", "GAME_MASTER_01", "GAME_MASTER_02", "GAME_MASTER_03", "GAME_MASTER_04", "GAME_MASTER_05",
        "GAME_MASTER_06", "GAME_MASTER_07", "GAME_MASTER_08", "GAME_MASTER_09", "GAME_MASTER_10", "GAME_MASTER_11",
        "GAME_MASTER_12", "GAME_MASTER_13", "GAME_MASTER_14", "GAME_MASTER_15", "ADMIN", "TRAINEE", "NOOB",
        "EXPERIENCED", "SHIFTLEAD", "LEAD", "MASTER"
    };

    private AccessLevels() {}

    public static int ordinal(String name) {
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(name)) return i;
        }
        return Integer.MAX_VALUE;
    }

    public static String name(int ordinal) {
        return ordinal >= 0 && ordinal < NAMES.length ? NAMES[ordinal] : ("#" + ordinal);
    }
}
