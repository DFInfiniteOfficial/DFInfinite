// override_ui (dungeon portals 2026-10-23, Source/notes/dungeon_portals.md section 4): the centre-screen portal channel
// bar. F on a dungeon portal starts a 20 s channel on the server (DfPortal); its chat machine lines arrive through
// em.a -> DfUiRecall.fromChat -> onPortalLine -> here:
//     [portal] start <seconds> <name>     -> "Entering <name>" (or "Leaving <name>" inside a dungeon), the bar fills,
//                                            the seconds count down, a hint line says what interrupts it
//     [portal] cancel <reason>            -> "Interrupted: you moved / you were hit / ..." in red for 3 s, then hidden
//     [portal] done <name>                -> hidden (the loading screen follows)
// Lower middle of the screen (180 px under the centre, above the action bar), on the HUD progress-bar layer (bcs.bAH,
// the same layer as the knocked-down bar; reached through amh.aHw.cM() and reflection, no bcs change). Every element
// is click-through. Counted down every frame (JP.aun) while shown. Text and geometry functions are pure, so the simulator
// and Source/tools/portal_bar_check.py test them headless.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiPortalBar {
    // ---- geometry (designed pixels; portal_bar_check.py renders the same numbers) ------------------------------------
    public static final int W = 460, H = 84, PAD = 16, DROP = 180;
    public static final int TITLE_Y = 10, TITLE_H = 28, TITLE_PX = 20, SECS_W = 76;
    public static final int TRACK_Y = 44, TRACK_H = 12;
    public static final int HINT_Y = 60, HINT_H = 18, HINT_PX = 12;
    public static final long SHOW_INTERRUPT_MS = 3000L;

    static String name = "the portal";
    static boolean leaving;
    static int lengthS = 20;
    static long startMs, endMs;
    static String interrupted;     // reason words while the red line shows; null = channel / hidden
    static long interruptedUntil;
    static boolean active;

    private static bgs layer;
    private static DfUiOverlay bg, border, track, fill;
    private static DfUiText title, bad, secs, hint;
    private static boolean hooked;
    private static String shownSecs;
    private static int shownFill = -1;
    private static final hcz FRAME = new hcz() {
        public void w() {
            DfUiPortalBar.frame();
        }
    };

    private DfUiPortalBar() {
    }

    // ---- data (DfUiRecall.onPortalLine) -----------------------------------------------------------------------------

    public static void start(String portalName, int seconds, boolean inside, long now) {
        name = portalName == null || portalName.length() == 0 ? "the portal" : portalName;
        leaving = inside;
        lengthS = Math.max(1, seconds);
        startMs = now;
        endMs = now + lengthS * 1000L;
        interrupted = null;
        active = true;
        dkh.c(3, "DfUiPortalBar", "start: " + titleText(name, leaving) + ", " + lengthS + " s");
        show();
    }

    public static void cancel(String reasonCode, long now) {
        if (!active && interrupted == null) return;
        active = false;
        interrupted = reasonWords(reasonCode);
        interruptedUntil = now + SHOW_INTERRUPT_MS;
        dkh.c(3, "DfUiPortalBar", "interrupted: " + interrupted);
        show();
    }

    public static void done() {
        active = false;
        interrupted = null;
        dkh.c(3, "DfUiPortalBar", "done");
        show();
    }

    // ---- view --------------------------------------------------------------------------------------------------------

    private static void show() {
        try {
            if (layer != null && stale()) drop();               // [audit3 L2-07] the GUI was re-created (level load)
            if (layer == null && !build()) return;
            boolean on = active || interrupted != null;
            title.ht(!active);
            secs.ht(!active);
            fill.ht(!active);
            bad.ht(interrupted == null);
            bg.ht(!on);
            border.ht(!on);
            track.ht(!on);
            hint.ht(!on);
            if (active) title.D(titleText(name, leaving));
            if (interrupted != null) bad.D("Interrupted: " + interrupted);
            hint.D(active ? HINT_RUN : HINT_AGAIN);
            shownSecs = null;
            shownFill = -1;
            if (on) frame();
            hook(on);
        } catch (Throwable t) {
            dkh.c(4, "DfUiPortalBar", "show: " + t);
        }
    }

    /** [audit3 L2-07] true when the bar's layer belongs to a GUI that is gone (in-process GUI re-creation on a level load) */
    static boolean stale() {
        try {
            amh a = amh.aHw;
            return a == null || (bcs)layer.fvt != a.cM();
        } catch (Throwable t) {
            return true;
        }
    }

    /** forget the old GUI's elements and its frame hook; show() builds on the new GUI */
    private static void drop() {
        dkh.c(3, "DfUiPortalBar", "the in-game GUI was re-created: rebuilding the portal bar");
        if (hooked) {
            try {
                ((bcs)layer.fvt).JP.aun().a(false, FRAME);
            } catch (Throwable t) {
                // the old GUI is gone
            }
        }
        hooked = false;
        layer = null;
        bg = border = track = fill = null;
        title = bad = secs = hint = null;
        shownSecs = null;
        shownFill = -1;
    }

    /** the HUD progress-bar layer of the game GUI (bcs.bAH), and the bar's elements in it */
    private static boolean build() {
        try {
            if (amh.aHw == null) return false;
            bcs ui = amh.aHw.cM();
            if (ui == null) return false;
            java.lang.reflect.Field f = bcs.class.getDeclaredField("bAH");
            f.setAccessible(true);
            bgs bars = (bgs)f.get(ui);
            if (bars == null) return false;
            SFSize box = new SFSize(W, H);
            SFPoint o = bars.Se().getPointToCenter(box).newTranslated(new SFSize(0, DROP));
            border = new DfUiOverlay(ui, o.newTranslated(new SFSize(-1, -1)), new SFSize(W + 2, H + 2), DfUiCityBuilder.F_BORDER);
            bg = new DfUiOverlay(ui, o, box, DfUiCityBuilder.F_GROUND);
            track = new DfUiOverlay(ui, o.newTranslated(new SFSize(PAD, TRACK_Y)), new SFSize(W - 2 * PAD, TRACK_H), DfUiCityBuilder.F_TRACK);
            fill = new DfUiOverlay(ui, o.newTranslated(new SFSize(PAD, TRACK_Y)), new SFSize(2, TRACK_H), DfUiCityBuilder.F_ACCENT);
            title = new DfUiText(ui, o.newTranslated(new SFSize(PAD, TITLE_Y)), new SFSize(W - 2 * PAD - SECS_W, TITLE_H),
                DfAdminSkin.font(TITLE_PX, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            bad = new DfUiText(ui, o.newTranslated(new SFSize(PAD, TITLE_Y)), new SFSize(W - 2 * PAD, TITLE_H),
                DfAdminSkin.font(TITLE_PX, 700), DfUiTheme.DANGER, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            secs = new DfUiText(ui, o.newTranslated(new SFSize(W - PAD - SECS_W, TITLE_Y)), new SFSize(SECS_W, TITLE_H),
                DfAdminSkin.font(TITLE_PX, 700), DfUiTheme.ACCENT, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            hint = new DfUiText(ui, o.newTranslated(new SFSize(PAD, HINT_Y)), new SFSize(W - 2 * PAD, HINT_H),
                DfAdminSkin.font(HINT_PX, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
            bars.c(border);
            bars.c(bg);
            bars.c(track);
            bars.c(fill);
            bars.c(title);
            bars.c(bad);
            bars.c(secs);
            bars.c(hint);
            layer = bars;
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiPortalBar", "build: " + t);
            return false;
        }
    }

    private static void hook(boolean on) {
        if (on == hooked || layer == null) return;
        try {
            ((bcs)layer.fvt).JP.aun().a(on, FRAME);
            hooked = on;
        } catch (Throwable t) {
            dkh.c(4, "DfUiPortalBar", "frame hook: " + t);
        }
    }

    static void frame() {
        if (layer == null) return;
        long now = System.currentTimeMillis();
        if (!active) {
            if (interrupted != null && now >= interruptedUntil) {
                interrupted = null;
                show();
            }
            return;
        }
        String s = secsText(endMs - now);
        if (!s.equals(shownSecs)) {
            secs.D(s);
            shownSecs = s;
        }
        int w = fillWidth(now, startMs, endMs, W - 2 * PAD);
        if (w != shownFill) {
            fill.e(new SFSize(w, TRACK_H));
            shownFill = w;
        }
        if (now >= endMs + 4000L) done();   // the server's done / teleport never came: do not leave a full bar up
    }

    // ---- text and geometry (pure) ------------------------------------------------------------------------------------

    static final String HINT_RUN = "Stand still - moving, a hit or a drawn weapon interrupts.";
    static final String HINT_AGAIN = "Press F on the portal to try again.";

    public static String titleText(String portal, boolean inside) {
        return (inside ? "Leaving " : "Entering ") + portal;
    }

    /** whole seconds left, rounded up ("14 s"); 0 s at the end */
    public static String secsText(long leftMs) {
        long s = leftMs <= 0 ? 0 : (leftMs + 999L) / 1000L;
        return s + " s";
    }

    /** filled width of the track at now (2 px minimum so the bar is visible from the first frame) */
    public static int fillWidth(long now, long start, long end, int trackW) {
        if (end <= start) return trackW;
        double p = (double)(now - start) / (double)(end - start);
        if (p < 0) p = 0;
        if (p > 1) p = 1;
        return Math.max(2, (int)Math.round(trackW * p));
    }

    /** the server's reason code -> words after "Interrupted: " */
    public static String reasonWords(String code) {
        if (code == null) return "the channel stopped";
        if (code.equals("damage")) return "you were hit";
        if (code.equals("moved")) return "you moved";
        if (code.equals("armed")) return "you drew a weapon";
        if (code.equals("skill")) return "you used a skill";
        if (code.equals("dead")) return "you are down";
        if (code.equals("mounted")) return "dismount first";
        if (code.equals("swimming")) return "not while swimming";
        if (code.equals("gone")) return "you left the world";
        return "the channel stopped";
    }
}
