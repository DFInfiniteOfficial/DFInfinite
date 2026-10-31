/*
 * [slash commands 2026-10-23, notes/chat_commands.md "Command permission table"] The SERVER's per-command access gates, as the owner's tiers
 * (Support 1 / GM 15 / Admin 16 per command_levels.txt, DfCommandLevels). dfhost.tools.AccessGatePatch makes two methods of the game enum
 * SFPlayerAccessLevelType call these:
 *   hasCommandGameMasterAccess(gnw)  -> gnw(): every GameMaster command message (16645) carries an FO code; DfGnwCommands maps FO -> chat
 *                                       command(s); the table's tier for the command is the level needed. An FO whose command is not in
 *                                       the table needs the GM tier (15) (the game's stock was "isGM", level 2+). Kick and ban share FO 7:
 *                                       told apart by the message's flag.
 *   hasCommandActionAccess(lgn)      -> action(): ACTION_* commands stay Admin (16) except action_revive (lgn code 10) = its table tier.
 * Every other gate (payload table for attribute/skill messages = GM 15, equipment = GM 15, config / property / admin = Admin 16) is the game's own.
 * Denials are counted and the first ones logged. Never lowers anything to Player.
 */
public final class DfAccessGate {
    private DfAccessGate() {
    }

    static int checks = 0, denied = 0;

    /** the access level a gnw (GameMaster command) message needs */
    public static int needGnw(int fo, boolean flag) {
        String[] cmds = DfGnwCommands.commands(fo);
        if (fo == 7) cmds = new String[] {flag ? "gm_ban" : "gm_kick"};   // one FO: kick (flag false) and ban (flag true)
        int need = -1;
        for (int i = 0; i < cmds.length; i++) {
            int o = DfCommandLevels.override(cmds[i]);
            int n = o > 0 ? o : DfCommandLevels.GM;
            need = need < 0 ? n : Math.min(need, n);
        }
        return need < 0 ? DfCommandLevels.GM : need;
    }

    public static boolean gnw(Enum level, gnw m) {
        int lv = level.ordinal();
        int need = needGnw(m.FO, m.hwl);
        boolean ok = lv >= need;
        checks++;
        if (!ok) {
            denied++;
            if (denied <= 20) note("GameMaster command FO " + m.FO + (m.hwl ? "+" : "") + " " + java.util.Arrays.asList(DfGnwCommands.commands(m.FO)) + " refused at level " + lv + " (needs " + need + ")");
        }
        return ok;
    }

    /** lgn.mL == 10 is the revive action (beo.a(lgn)) */
    public static int needAction(int code) {
        return code == 10 ? DfCommandLevels.effective("action_revive", DfCommandLevels.ADMIN) : DfCommandLevels.ADMIN;
    }

    public static boolean action(Enum level, lgn m) {
        int lv = level.ordinal();
        int need = needAction(m.mL);
        boolean ok = lv >= need;
        checks++;
        if (!ok) {
            denied++;
            if (denied <= 20) note("action command " + m.mL + " refused at level " + lv + " (needs " + need + ")");
        }
        return ok;
    }

    static void note(String s) {
        try {
            dfhost.HostBridge.hostLog("[accessgate] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfAccessGate", s);
        }
    }

    public static String report() {
        return "accessgate: checks=" + checks + " denied=" + denied + " table=" + DfCommandLevels.source() + " (" + DfCommandLevels.size() + " commands)";
    }
}
