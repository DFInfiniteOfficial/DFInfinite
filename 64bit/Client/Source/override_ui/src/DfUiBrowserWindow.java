// override_ui (2026-10-21, owner: "the Journal and Clans windows need a resize handle"; Source/notes/ui_overhaul.md
// section 6, "Browser windows"): the window of the embedded-browser windows. abv (JOURNAL, CLANS, HELP, BOARDS - the
// his entries of bcs) builds this instead of a plain egc. It is the jar's window plus:
//  * a 12 px corner grip (DfUiHotbarGrip, the action bar's) at the bottom-right corner, a direct child added LAST (in
//    A(), after kca has added the content), so alc.c's back-to-front hit test gives it the press over the frame's own
//    corner piece and over the content's 4 px margin; press = capture, every move -> gripTo(w, h) = the new window size.
//  * live resize: e(size) -> kca.cL -> content cnu.Gt -> scroll view -> bux.dfFit -> browserSetViewport. The native
//    browser takes a new viewport at any time (SFClient.dll FUN_00eb5dc0 writes it into the shared SFBrowserBuffer
//    header and marks the whole view dirty; the 5 MiB pixel area is never re-created), so nothing waits for release.
//  * limits: min 480 x 400; max = the client area (from the window's position) and the browser's pixel buffer
//    (1280 x 1024 viewport, MAX_W / MAX_H below); 8 px steps.
//  * persistence: new keys BrowserW / BrowserH in the window scope of gui_persistence.xml (the frame's own Size key,
//    eqn attribute 8, stays); on reading, the window's own size is re-applied after the frame's (fix pattern of the
//    hotbar, 2026-10-21 18:40), clamped to the limits and the client area.
import java.util.LinkedList;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiBrowserWindow
extends egc
implements djv, DfUiGripTarget {
    public static final int MIN_W = 480;
    public static final int MIN_H = 400;
    /** the browser's shared pixel buffer holds 1280 x 1024 (SFClient.dll FUN_00eb6040: mapping 0x500454 bytes, pixels
     *  0x144..0x50034c); window = viewport + frame insets (16 x 34) + cnu margins (8 x 8): 1304 x 1066 -> 8 px grid */
    public static final int MAX_W = 1304;
    public static final int MAX_H = 1064;
    public static final SFSize MIN = new SFSize(MIN_W, MIN_H);
    public static final SFSize MAX = new SFSize(MAX_W, MAX_H);
    private static final int GRIP = 12;
    private static final int STEP = 8;

    private final DfUiHotbarGrip grip;
    private boolean gripAdded;
    private boolean Initialized;

    public DfUiBrowserWindow(bcs bcs2, String name, SFPoint pos, SFSize size, fkr frame, yh ... attributes) {
        super(bcs2, name, pos, clampStatic(size), frame, attributes);
        this.grip = new DfUiHotbarGrip(bcs2, this);
    }

    private static SFSize clampStatic(SFSize s) {
        return new SFSize(Math.max(MIN_W, Math.min(MAX_W, s.W)), Math.max(MIN_H, Math.min(MAX_H, s.H)));
    }

    /** the largest size from the current position: the browser buffer limit and the client area (never below MIN) */
    private SFSize maxHere() {
        SFPoint at = this.aFX();
        int w = MAX_W;
        int h = MAX_H;
        if (this.fvt.iqK != null) {
            w = Math.min(w, this.fvt.iqK.getWidth() - Math.max(0, at.X));
            h = Math.min(h, this.fvt.iqK.getHeight() - Math.max(0, at.Y));
        }
        return new SFSize(Math.max(MIN_W, w), Math.max(MIN_H, h));
    }

    private SFSize clamp(int w, int h) {
        SFSize max = this.maxHere();
        w = Math.max(MIN_W, Math.min(max.W, w));
        h = Math.max(MIN_H, Math.min(max.H, h));
        return new SFSize(w, h);
    }

    private void applySize(SFSize s) {
        if (s.W != this.getWidth() || s.H != this.getHeight()) {
            this.e(s);
        }
        this.placeGrip();
    }

    private void placeGrip() {
        this.grip.x(new SFPoint(this.getWidth() - GRIP, this.getHeight() - GRIP));
    }

    // ---- DfUiGripTarget ----

    public final boolean gripLocked() {
        return false;
    }

    public final void gripTo(int w, int h) {
        // 8 px steps: every step is a relayout of the page in the browser helper, so do not send every pixel
        w = (w + STEP / 2) / STEP * STEP;
        h = (h + STEP / 2) / STEP * STEP;
        this.applySize(this.clamp(w, h));
    }

    public final void gripDone() {
        this.placeGrip();
    }

    // ---- component ----

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.Initialized = true;
        if (!this.gripAdded) {
            this.gripAdded = true;
            this.c(this.grip);                 // last child = on top of the frame piece and the content margin
        }
        this.placeGrip();
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected void cL() {
        super.cL();
        this.placeGrip();
    }

    @Override
    protected void cK() {
        SFPoint p = this.aFW();
        if (this.gripAdded && this.a((eqi)this.grip, p)) {
            LinkedList l = new LinkedList();
            l.add(new az(((bcs)this.fvt).dED, "Drag to resize (" + this.getWidth() + " x " + this.getHeight() + ")"));
            this.fvt.a(null, l);
            return;
        }
        super.cK();
    }

    // ---- persistence (window scope; eqn.j reads it after the frame's Size and Position) ----

    @Override
    public final boolean persistentPersist(SFPersistence p) {
        int w = p.persist("BrowserW", this.getWidth());
        int h = p.persist("BrowserH", this.getHeight());
        if (p.isReading()) {
            // always re-apply our own size: the frame's saved Size may be an older or smaller one
            if (w > 0 && h > 0) {
                this.applySize(this.clamp(w, h));
            } else {
                this.applySize(this.clamp(this.getWidth(), this.getHeight()));
            }
            return true;
        }
        return false;
    }
}
