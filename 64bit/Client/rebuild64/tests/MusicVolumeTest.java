// Music switch check (no game start; Source/override_ui/src/DfMusic.java): with -Xverify:all the music player aih, the
// Options > Audio window kym, its panel hzn (with the "Music Enabled" row), DfMusicEdit and the chat router load, link and
// verify against test1048.jar; DfMusic.level() (what every music stream plays at) follows the Options music volume
// (fvx.gVR), the on / off switch and the live preview of an open Options window; "/music on|off" is handled on the client
// (DfUiChatRoute returns null, nothing goes to the server) and flips the switch.
public class MusicVolumeTest {
    static int failures;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) ++failures;
    }

    public static void main(String[] args) throws Exception {
        ClassLoader l = MusicVolumeTest.class.getClassLoader();
        for (String n : new String[]{"DfMusic", "DfMusicEdit", "aih", "hzn", "kym", "DfUiChatRoute"}) {
            Class<?> c = Class.forName(n, true, l);
            System.out.println("PASS loaded+verified " + n + " from " + c.getProtectionDomain().getCodeSource().getLocation());
        }
        Class.forName("hzn").getConstructor(bcs.class, String.class, spenefett.util.SFPoint.class, int.class, ghc.class, DfMusicEdit.class);
        Class.forName("hzn").getConstructor(bcs.class, String.class, spenefett.util.SFPoint.class, int.class, ghc.class);   // the jar's
        check(true, "hzn has the jar's constructors plus the one with DfMusicEdit");
        amh.class.getMethod("dfSaveManager");
        check(true, "amh.dfSaveManager()");

        // the pure combination
        check(DfMusic.levelOf(true, 20) == 20, "on, volume 20 -> 20");
        check(DfMusic.levelOf(true, 0) == 0, "on, volume 0 -> silent");
        check(DfMusic.levelOf(false, 100) == 0, "off, volume 100 -> silent");
        check(DfMusic.levelOf(true, 150) == 100 && DfMusic.levelOf(true, -5) == 0, "volume clamped 0..100");

        // level() against the game's own field and the preview
        DfMusic.enabled = true;
        DfMusic.endPreview();
        DfMusic.volumeApplied(35);
        check(fvx.gVR == 35 && DfMusic.level() == 35, "applied volume 35 is fvx.gVR and the level");
        DfMusic.enabled = false;
        check(DfMusic.level() == 0, "switch off -> level 0, volume kept (" + fvx.gVR + ")");
        DfMusic.preview(80, 1);
        check(DfMusic.level() == 80, "Options open: slider 80 + box ticked heard at once");
        DfMusic.preview(80, 0);
        check(DfMusic.level() == 0, "Options open: box unticked -> silent at once");
        DfMusic.endPreview();
        check(DfMusic.level() == 0 && fvx.gVR == 35, "window closed without Apply -> the saved values again");
        DfMusic.enabled = true;
        check(DfMusic.level() == 35, "switch on -> the volume again");

        // chat
        check(DfMusic.isCommand("music") && DfMusic.isCommand("Music Off") && !DfMusic.isCommand("musician") && !DfMusic.isCommand(null), "isCommand");
        check(Boolean.FALSE.equals(DfMusic.parse("music off", true)) && Boolean.TRUE.equals(DfMusic.parse("music on", false)), "parse on / off");
        check(Boolean.FALSE.equals(DfMusic.parse("music", true)) && Boolean.TRUE.equals(DfMusic.parse("music", false)), "bare /music toggles");
        check(DfMusic.parse("music loud", true) == null, "unknown argument not understood");
        String routed = DfUiChatRoute.route(null, "music off", null);
        check(routed == null && !DfMusic.enabled && DfMusic.level() == 0, "/music off: handled on the client, music silent");
        routed = DfUiChatRoute.route(null, "music on", null);
        check(routed == null && DfMusic.enabled && DfMusic.level() == 35, "/music on: handled on the client, music back at 35");

        System.out.println(failures == 0 ? "music volume test: all passed" : "music volume test: " + failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
