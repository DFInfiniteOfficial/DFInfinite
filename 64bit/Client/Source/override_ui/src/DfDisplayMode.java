// override_ui (display mode, 2026-10-30): Options > Video "Display mode" dropdown (Windowed / Fullscreen (exclusive) /
// Borderless windowed) in place of the game's Fullscreen check box (DfUiVideoPanel). The mode changes only from this
// dropdown; the resolution dropdown only changes sizes (owner: a resolution picked while borderless dropped him into a
// window). The 64-bit native publishes the window's mode as the Java System property df64.display_mode (windowed |
// resizable | borderless | fullscreen; a maximized window is resizable) and switches with GameWindow::videoDisplay
// (fip.df64Display -> dur mask 32 with eHf = 0x44460000 | pick). It saves userdata\display.properties itself, so the
// launcher's resizable / maximized styles stay: they show as Windowed and come back when Windowed is picked again.
// MEMBER_VIDEO_FULLSCREEN (the game's own persisted check box value) follows the pick: true only for Fullscreen.
// Without the property (an older native) the dropdown still works for Windowed / Fullscreen through the game's own path.
public final class DfDisplayMode {
    static final int WINDOWED = 0, FULLSCREEN = 1, BORDERLESS = 2;
    static final String[] NAMES = {"Windowed", "Fullscreen (exclusive)", "Borderless windowed"};
    static final String LABEL = "Display mode.";

    private DfDisplayMode() {
    }

    /** the window's mode as the 64-bit native publishes it; null = a native without the dropdown support */
    static String nativeMode() {
        try {
            return System.getProperty("df64.display_mode");
        } catch (Throwable t) {
            return null;
        }
    }

    static int of(String mode) {
        if ("fullscreen".equals(mode)) return FULLSCREEN;
        if ("borderless".equals(mode)) return BORDERLESS;
        return WINDOWED;   // windowed, resizable, maximized
    }

    /** what the dropdown shows when the window opens */
    static int current(boolean fullscreenMember) {
        String m = nativeMode();
        if (m == null) return fullscreenMember ? FULLSCREEN : WINDOWED;
        return of(m);
    }

    /**
     * Apply / OK with a changed mode, before the video settings are applied (so fip.a finds nothing left to send).
     * resolution = the resolution shown in the dropdown. Returns false when the game's own path has to do it (older
     * native: Windowed / Fullscreen through MEMBER_VIDEO_FULLSCREEN; Borderless is then not available).
     */
    static boolean apply(int pick, String resolution) {
        fip f = fip.df64Instance;
        if (f == null || nativeMode() == null || resolution == null) return false;
        try {
            boolean sizePicked = f.df64SizeChanged(resolution);
            f.df64Display(pick, resolution, sizePicked);
            dkh.c(4, "DfDisplayMode", "display mode " + NAMES[pick] + " at " + resolution + (sizePicked ? " (resolution picked)" : "")
                    + ", window was " + nativeMode());
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfDisplayMode", "display mode not applied: " + t);
            return false;
        }
    }
}
