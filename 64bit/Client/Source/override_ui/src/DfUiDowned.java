// override_ui (knocked-down prompt, 2026-10-22, Source/notes/gank_mode.md): while the player is knocked down ("gank
// mode") a three-line prompt sits over the knocked-down bar (bgs.crm, centre of the screen, 80 px up):
//     KNOCKED DOWN
//     Release in 2 s  |  you bleed out in 4:58                       (before the server's release time)
//     Press SPACE to release and respawn  |  you bleed out in 4:55   (after it; SPACE = the player's Jump binding)
//     Releasing = dying now: your corpse and everything you carry stay here.
// Release is the game's own "die" choice: the Jump key (a_Jump, child of a_Move_Up) in GANKMODE after hui sends 11042 ary
// (jhk.java:625-641, cgk.KI) - the same normal death as the timeout (corpse, full loot, respawn choice).
// [gank 2, 2026-10-23] Every SFControlButton (gh) binds Space to "press me" (gh.java:196). While knocked down a dialog is
// often open - "Do you accept revival by X?" (ACCEPT stands you up) or "forgive your killer?" - and Space pressed the
// focused button instead of releasing. kpx (that Space handler) now asks spaceOnButton() first: while knocked down Space
// never presses a button; after the release time it sends the release through the server's chat API instead
// ("!recall release" -> DfRecall -> DfGank.release = the normal death). Revive is accepted with the mouse.
// Data: hts case 3 (PROGRESS_RESPAWN bar: start, hui = release allowed, huh = automatic death; 0 = the bar is gone),
// shown / hidden from dpx (bgs's refresh callback), counted down every frame (JP.aun) while shown.
// The text functions are pure (no game classes), so the simulator tests them headless.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFSize;

public final class DfUiDowned {
    static double start, releaseAt, end;   // game time (s), as jhk.h set them; end 0 = not knocked down
    static boolean active;

    private static bgs layer;               // the HUD progress-bar layer the labels live in
    private static DfUiText title, line, note;
    private static boolean hooked;
    private static String key = "SPACE";
    private static String shown2;
    private static boolean shownWait;
    private static int shownA, shownB;
    private static double shownRel, shownEnd;
    private static String shownKey;
    private static final hcz FRAME = new hcz() {
        public void w() {
            DfUiDowned.frame();
        }
    };

    private DfUiDowned() {
    }

    // ---- data (hts) --------------------------------------------------------------------------------------------------

    /** hts case 3: the knocked-down bar; end == 0 = removed (released, died, ganked, revived) */
    public static void bar(double start0, double release0, double end0) {
        if (end0 == 0.0) {
            active = false;
            end = 0.0;
            return;
        }
        start = start0;
        end = end0;
        releaseAt = release0 > 0.0 && release0 <= end0 ? release0 : end0;
        active = true;
    }

    // ---- view (dpx) --------------------------------------------------------------------------------------------------

    /** dpx: the bar data changed; barShown = izs.jqY */
    public static void update(bgs bars, boolean barShown) {
        try {
            boolean on = barShown && active;
            if (on && layer != bars) build(bars);
            if (layer == null) return;
            title.ht(!on);
            line.ht(!on);
            note.ht(!on);
            if (on) {
                key = keyName(hlw.binding((bcs)bars.fvt, fti.gTi));
                frame();
            }
            hook(on);
        } catch (Throwable t) {
            dkh.c(4, "DfUiDowned", "update: " + t);
        }
    }

    private static void build(bgs bars) {
        // [audit3 L2-07] a new layer = the in-game GUI was re-created (level load): the FRAME hook sat on the old bcs (which
        // no longer ticks), so drop it there and let hook(on) register it on the new one - else the countdown froze
        if (hooked && layer != null && layer != bars) {
            try {
                ((bcs)layer.fvt).JP.aun().a(false, FRAME);
            } catch (Throwable t) {
                // the old GUI is gone
            }
            hooked = false;
            dkh.c(3, "DfUiDowned", "the in-game GUI was re-created: knocked-down prompt moved to the new GUI");
        }
        layer = bars;
        bcs ui = (bcs)bars.fvt;
        // 2026-10-23: dhe sizes are points (22 pt = 29 px): each line gets a box as tall as its text, same centres as before
        SFSize wide = new SFSize(760, 40), mid = new SFSize(760, 32), low = new SFSize(760, 24);
        title = new DfUiText(ui, bars.Se().getPointToCenter(wide).newTranslated(new SFSize(0, -170)), wide,
            DfAdminSkin.font(22, 700), DfUiTheme.DANGER, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        line = new DfUiText(ui, bars.Se().getPointToCenter(mid).newTranslated(new SFSize(0, -140)), mid,
            DfAdminSkin.font(17, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        note = new DfUiText(ui, bars.Se().getPointToCenter(low).newTranslated(new SFSize(0, -114)), low,
            DfAdminSkin.font(13, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        bars.c(title);
        bars.c(line);
        bars.c(note);
        title.D("KNOCKED DOWN");
        note.D(NOTE);
        shown2 = null;
    }

    private static void hook(boolean on) {
        if (on == hooked || layer == null) return;
        try {
            ((bcs)layer.fvt).JP.aun().a(on, FRAME);
            hooked = on;
        } catch (Throwable t) {
            dkh.c(4, "DfUiDowned", "frame hook: " + t);
        }
    }

    static void frame() {
        if (layer == null) return;
        if (!active) {
            hook(false);
            return;
        }
        double now = ((bcs)layer.fvt).JP.auk();
        // perf: lineText() depends on the clock only through these three values - build the String only when one changes
        boolean wait = now < releaseAt;
        int a = secs(releaseAt - now), b = secs(end - now);
        if (shown2 != null && wait == shownWait && a == shownA && b == shownB && key == shownKey
                && releaseAt == shownRel && end == shownEnd) return;
        String s = lineText(now, releaseAt, end, key);
        shownWait = wait;
        shownA = a;
        shownB = b;
        shownKey = key;
        shownRel = releaseAt;
        shownEnd = end;
        if (!s.equals(shown2)) {
            line.D(s);
            shown2 = s;
        }
    }

    // ---- text (pure) -------------------------------------------------------------------------------------------------

    static final String NOTE = "Releasing = dying now: your corpse and everything you carry stay here.";

    /** the middle line at game time now */
    public static String lineText(double now, double releaseAt0, double end0, String keyName) {
        String tail = "you bleed out in " + mmss(secs(end0 - now));
        if (now < releaseAt0) return "Release in " + secs(releaseAt0 - now) + " s  |  " + tail;
        return "Press " + keyName + " to release and respawn  |  " + tail;
    }

    /** 299 -> "4:59", 7 -> "0:07" */
    public static String mmss(int s) {
        if (s < 0) s = 0;
        int ss = s % 60;
        return (s / 60) + ":" + (ss < 10 ? "0" : "") + ss;
    }

    // ---- Space on a focused button while knocked down (kpx) -------------------------------------------------------------

    private static long lastSent;

    /** kpx.cO (a focused button's Space): true = Space is ours while knocked down (no button is pressed); after the
     * release time it sends the release (at most once every 2 s). */
    public static boolean spaceOnButton() {
        if (!active || layer == null) return false;
        try {
            double now = ((bcs)layer.fvt).JP.auk();
            if (now < releaseAt) return true;
            long t = System.currentTimeMillis();
            if (t - lastSent > 2000L) {
                lastSent = t;
                amh.aHw.d("say '" + RELEASE_LINE + "'", null, "");
                dkh.c(3, "DfUiDowned", "Space while knocked down (a button had the focus): " + RELEASE_LINE);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiDowned", "release: " + t);
        }
        return true;
    }

    /** the server's release request (DfRecall "release" -> DfGank.release) */
    public static final String RELEASE_LINE = "!recall release";

    /** whole seconds left, rounded up, never below 0 */
    public static int secs(double left) {
        if (left <= 0.0) return 0;
        return (int)Math.ceil(left - 1e-6);
    }

    /** the game's text of a binding ("Keyboard:SPACE", "LEFT_SHIFT+X", "Mouse:BUTTON_3", "") -> what the prompt shows */
    public static String keyName(String binding) {
        if (binding == null || binding.length() == 0) return "SPACE";
        String b = binding;
        if (b.startsWith("Mouse:") || b.indexOf("BUTTON_") >= 0) return DfUiKeys.label(b);
        b = b.replace("Keyboard:", "");
        return b.length() == 0 ? "SPACE" : b;
    }
}
