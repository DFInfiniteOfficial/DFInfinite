// override_ui (City Builder overhaul, 2026-10-22, Source/notes/ui_overhaul.md 5h): the window of the city build mode.
// iet (the jar's CITYBUILDING window factory) builds this instead of its plain egc + category / item list panels.
//  * resizable with the corner grip of the action bar / browser windows (DfUiHotbarGrip), 16 px steps; min 880 x 600,
//    max = the client area; the content (DfUiCityBuilder) is laid out again for every size;
//  * size persisted in the window scope of gui_persistence.xml (new keys CityW / CityH), like the browser windows;
//  * hover hints: the builder answers for the "?" buttons, the map spots and its controls (cK);
//  * a frame tick while open (progress bars, the order queue, the server's replies) - DfUiCityBuilder.tick.
import java.util.LinkedList;
import java.util.List;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiCityWindow
extends egc
implements djv, DfUiGripTarget {
    public static final int MIN_W = 920;
    public static final int MIN_H = 680;
    public static final int DEF_W = 1120;
    public static final int DEF_H = 760;
    private static final int GRIP = 12;
    private static final int STEP = 16;

    final DfUiCityBuilder builder;
    private final DfUiHotbarGrip grip;
    private boolean gripAdded;
    private boolean Initialized;
    private boolean ticking;
    private final hcz onFrame = new hcz() {
        public void w() {
            DfUiCityWindow.this.frame();
        }
    };

    public DfUiCityWindow(bcs ud, SFPoint pos, SFSize size, fkr frame, DfUiCityBuilder builder) {
        super(ud, (String)null, pos, size, frame);
        this.builder = builder;
        this.grip = new DfUiHotbarGrip(ud, this);
    }

    /** the largest size from the current position (the client area), never below MIN */
    SFSize maxHere() {
        SFPoint at = this.aFX();
        int w = 4096, h = 4096;
        if (this.fvt.iqK != null) {
            w = this.fvt.iqK.getWidth() - Math.max(0, at.X);
            h = this.fvt.iqK.getHeight() - Math.max(0, at.Y);
        }
        return new SFSize(Math.max(MIN_W, w), Math.max(MIN_H, h));
    }

    SFSize clamp(int w, int h) {
        SFSize max = this.maxHere();
        return new SFSize(Math.max(MIN_W, Math.min(max.W, w)), Math.max(MIN_H, Math.min(max.H, h)));
    }

    private void applySize(SFSize s) {
        boolean changed = s.W != this.getWidth() || s.H != this.getHeight();
        if (changed) this.e(s);
        this.placeGrip();
        if (changed && this.Initialized) this.builder.relayout();
    }

    private void placeGrip() {
        this.grip.x(new SFPoint(this.getWidth() - GRIP, this.getHeight() - GRIP));
    }

    // ---- DfUiGripTarget ----

    public final boolean gripLocked() {
        return false;
    }

    public final void gripTo(int w, int h) {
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
        super.A();
        this.Initialized = true;
        if (!this.gripAdded) {
            this.gripAdded = true;
            this.c(this.grip);
        }
        this.placeGrip();
        if (!this.ticking) {
            this.ticking = true;
            this.fvt.JP.aun().a(true, this.onFrame);
        }
        this.builder.opened();
    }

    @Override
    protected void B() {
        if (this.ticking) {
            this.ticking = false;
            this.fvt.JP.aun().a(false, this.onFrame);
        }
        this.builder.closed();
        super.B();
        this.Initialized = false;
    }

    private void frame() {
        try {
            this.builder.tick();
        } catch (Throwable t) {
            dkh.c(4, "DfUiCityBuilder", "tick: " + t);
        }
    }

    /** the mouse is pressed on the content: the builder may take it (the map) */
    final SFPoint mouse() {
        return this.aFW();
    }

    @Override
    protected void cK() {
        SFPoint p = this.aFW();
        if (this.gripAdded && this.a((eqi)this.grip, p)) {
            this.tip(new String[]{"Drag to resize (" + this.getWidth() + " x " + this.getHeight() + ")"});
            return;
        }
        String[] lines = null;
        try {
            lines = this.builder.hintAt(this, p);
        } catch (Throwable t) {
            lines = null;
        }
        if (lines != null) {
            this.tip(lines);
            return;
        }
        super.cK();
    }

    final void tip(String[] lines) {
        LinkedList l = new LinkedList();
        for (int i = 0; i < lines.length; i++) l.add(new az(((bcs)this.fvt).dED, lines[i]));
        this.fvt.a(null, l);
    }

    // ---- persistence (window scope) ----

    @Override
    public final boolean persistentPersist(SFPersistence p) {
        int w = p.persist("CityW", this.getWidth());
        int h = p.persist("CityH", this.getHeight());
        int cam = p.persist("CityCam", DfUiCityBuilder.camIndex());
        if (p.isReading()) {
            DfUiCityBuilder.setCam(cam);
            if (w > 0 && h > 0) {
                this.applySize(this.clamp(w, h));
            } else {
                this.applySize(this.clamp(DEF_W, DEF_H));
            }
            return true;
        }
        return false;
    }
}
