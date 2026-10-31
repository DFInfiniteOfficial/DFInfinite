// override_ui (recall buttons, 2026-10-22, Source/notes/ui_overhaul.md 6f): the minimap window = the jar's kji (frame,
// zoom options, close, transparency, sticky) with DfUiMinimapBody as its content (the map + the recall strip + the
// channel band, laid out by the body itself). Size limits: the jar's 160..400 for the MAP, plus the strip's height
// (b(): the strip never squeezes the map below the jar's minimum, the buttons are never clipped). A size saved before the
// strip existed grows once until the map is about square again (DfLayout/MinimapStrip2).
import java.util.LinkedList;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiMinimapWindow
extends kji {
    private int sizedFrames = -1;
    /** the jar's title ("Minimap (300%)"); shown shorter when the window is too narrow for it (fitTitle) */
    private String full;
    private final hcz onFrame = new hcz() {
        public void w() {
            DfUiMinimapWindow.this.sizeOnce();
        }
    };

    public DfUiMinimapWindow(bcs ud, String name, SFPoint pos, SFSize size, hcz close, boolean sticky, hcz options, hbe title) {
        super(ud, name, pos, size, close, sticky, options, title);
        this.full = title == null ? null : title.h();
    }

    /** azm.bZ: the zoom changed - the new full title, fitted */
    static void title(egc w, hbe t) {
        if (w instanceof DfUiMinimapWindow) {
            ((DfUiMinimapWindow)w).full = t.h();
            ((DfUiMinimapWindow)w).fitTitle();
        } else {
            w.e(t);
        }
    }

    /** the full title, else "Map 300%", else "Map", else nothing - never under the frame controls (owner check 2026-10-22) */
    void fitTitle() {
        if (this.full == null) return;
        int room = this.dfTitleRoom();
        String zoom = "";
        int a = this.full.indexOf('('), b = this.full.lastIndexOf(')');
        if (a >= 0 && b > a) zoom = this.full.substring(a + 1, b);
        String[] c = {this.full, zoom.length() > 0 ? "Map " + zoom : "Map", "Map", ""};
        dhe f = ((bcs)this.fvt).kCZ.aqM;
        String pick = "";
        for (int i = 0; i < c.length; i++) {
            if (this.fvt.b(f, c[i]).W <= room) {
                pick = c[i];
                break;
            }
        }
        this.e(new lns(pick));
    }

    @Override
    protected void cL() {
        super.cL();
        this.fitTitle();
    }

    /** the map under the strip (azm.bZ: zoom) */
    static hiq map(egc w) {
        eqi c = w.bTL();
        return c instanceof DfUiMinimapBody ? ((DfUiMinimapBody)c).map : (hiq)c;
    }

    DfUiRecallBar bar() {
        eqi c = this.bTL();
        return c instanceof DfUiMinimapBody ? ((DfUiMinimapBody)c).bar : null;
    }

    /** the jar's size limits apply to the map; the strip is added on top */
    @Override
    protected SFSize b(SFSize s) {
        SFSize t = super.b(new SFSize(s.W, s.H - DfUiRecallBar.BAR_H));
        return new SFSize(t.W, t.H + DfUiRecallBar.BAR_H);
    }

    @Override
    protected void A() {
        super.A();
        ((bcs)this.fvt).JP.aun().a(true, this.onFrame);
        this.sizedFrames = 0;
        this.fitTitle();
    }

    @Override
    protected void B() {
        if (this.sizedFrames >= 0) {
            ((bcs)this.fvt).JP.aun().a(false, this.onFrame);
            this.sizedFrames = -1;
        }
        super.B();
    }

    /** a few frames after opening (the saved Size is applied by then): grow a size saved before the strip, once */
    private void sizeOnce() {
        if (++this.sizedFrames < 3) return;
        ((bcs)this.fvt).JP.aun().a(false, this.onFrame);
        this.sizedFrames = -1;
        if (!DfUiLayout.minimapStrip) {
            // once per character: a size saved before the strip (or by the first strip build, whose strip ate the map)
            // grows until the map above the strip is about square again (the jar's map is 256 x 256); b() caps it
            DfUiLayout.minimapStrip = true;
            eqi c = this.bTL();
            int mapW = c.getWidth(), mapH = c.getHeight() - DfUiRecallBar.BAR_H;
            if (mapH < mapW - 24) this.e(new SFSize(this.getWidth(), this.getHeight() + (mapW - mapH)));
        }
    }

    @Override
    protected void cK() {
        DfUiRecallBar bar = this.bar();
        String[] lines = bar == null ? null : bar.hintAt(this, this.aFW());
        if (lines != null) {
            LinkedList l = new LinkedList();
            for (int i = 0; i < lines.length; i++) if (lines[i].length() > 0) l.add(new az(((bcs)this.fvt).dED, lines[i]));
            this.fvt.a(null, l);
            return;
        }
        super.cK();
    }
}
