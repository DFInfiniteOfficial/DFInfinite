/**
 * The PLAYER patch's New UI class set (Source/override_ui minus build_player_package.OVERRIDE_UI_DROP; mode_player_set.py) on
 * the game's Java 6 with -Xverify:all, in front of the jar (run by Source/tools/mode_sim.sh):
 *   - amh (now shipped), em, gty, DfUiChatRoute, DfUiMode*, DfUiArenaRules load and verify without any admin class;
 *   - the admin window is really absent (DfAdminHook / DfAdminWindow / dkh override not on the path; DfUiChatRoute.admin null);
 *   - the chat routing works for players: /partykick, /unstuck become hidden "say '!...'" lines; /give (GM) and /admin are left to
 *     the stock command manager ("unknown command"); a normal chat command passes untouched;
 *   - no game mode before a [mode] hello (nothing switched on).
 */
public class PlayerPatchCheck {
    static int bad;

    static void check(boolean c, String what) {
        System.out.println((c ? "  ok   " : "  FAIL ") + what);
        if (!c) bad++;
    }

    public static void main(String[] a) throws Exception {
        ClassLoader cl = PlayerPatchCheck.class.getClassLoader();
        String[] load = {"amh", "em", "gty", "DfUiChatRoute", "DfUiSlash", "DfUiMode", "DfUiModeLayout", "DfUiModeWindow", "DfUiModeHud",
            "DfUiArenaRules", "bfg", "DfUiWorldMapView"};
        for (int i = 0; i < load.length; i++) {
            try {
                Class c = Class.forName(load[i], true, cl);   // initialised = linked and verified (-Xverify:all)
                c.getDeclaredMethods();                       // links (verifies) the class
                check(c.getProtectionDomain().getCodeSource().getLocation().toString().indexOf("test1048.jar") < 0, load[i] + " comes from the player set (not the jar)");
            } catch (Throwable t) {
                check(false, load[i] + ": " + t);
            }
        }
        String[] gone = {"DfAdminHook", "DfAdminWindow", "DfAdminChatHook", "dfadmin.LogTap"};
        for (int i = 0; i < gone.length; i++) {
            boolean found;
            try {
                Class.forName(gone[i], false, cl);
                found = true;
            } catch (Throwable t) {
                found = false;
            }
            check(!found, gone[i] + " is not in the player set");
        }
        Class dk = Class.forName("dkh", true, cl);
        check(dk.getProtectionDomain().getCodeSource().getLocation().toString().indexOf("test1048.jar") >= 0, "dkh is the jar's own (no admin log tap)");
        check(DfUiChatRoute.admin == null, "no admin hook plugged into the chat routing");
        String r1 = DfUiChatRoute.route(null, "partykick Bob Smith", "");
        String r2 = DfUiChatRoute.route(null, "unstuck", "");
        String r3 = DfUiChatRoute.route(null, "give Foo 1", "");
        String r4 = DfUiChatRoute.route(null, "admin", "");
        String r5 = DfUiChatRoute.route(null, "emote wave", "");
        String r6 = DfUiChatRoute.route(null, "arena join red", "");
        check("say '!partykick Bob Smith'".equals(r1) && "say '!unstuck'".equals(r2), "player / commands -> hidden ! lines: " + r1 + " | " + r2);
        check("give Foo 1".equals(r3) && "admin".equals(r4) && "emote wave".equals(r5) && "arena join red".equals(r6),
                "/give (GM only), /admin, game commands, /arena on a normal server -> the stock command manager: " + r3 + " | " + r4 + " | " + r5 + " | " + r6);
        check(!DfUiMode.active && !DfUiMode.mapOn && !DfUiModeHud.wanted(), "no game mode before a [mode] hello");
        System.out.println(bad == 0 ? "PLAYER PATCH CHECK OK" : "PLAYER PATCH CHECK: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }
}
