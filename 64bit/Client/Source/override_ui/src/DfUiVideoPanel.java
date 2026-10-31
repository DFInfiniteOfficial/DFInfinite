// override_ui (field of view, 2026-10-23, Source/notes/fov.md): Options > Video = the game's video panel (gjk,
// unchanged, subclassed) with a Field of View row on top: a slider in the same column, size and style as the other
// video sliders (100 x 22, ui.baf), its label beside it in the same style (ui.kDF), and a dim one-line note under the
// label saying the degrees are horizontal for this screen and what the original game is. The game's own rows are
// moved down by BLOCK. Layout numbers are mirrored in Source/tools/fov_options_check.py (text measured against these
// boxes, exit 1 on clipping).
// Display mode (2026-10-30, DfDisplayMode): the game's Fullscreen check box (bfc on MEMBER_VIDEO_FULLSCREEN) is replaced in
// its row by a "Display mode" dropdown of the resolution dropdown's kind (eyp, ui.kER / ui.kEO), its label beside it
// (ui.kDF); the dropdown is as wide as its longest choice, the label moves right by the extra width.
import java.util.ArrayList;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiVideoPanel extends gjk {
    static final int CONTROL_W = 100;   // gjk's control column (hpK)
    static final int ROW_H = 22;        // gjk's row height (dEy)
    static final int NOTE_GAP = 1;
    static final int NOTE_H = 16;
    static final int NOTE_PX = 12;      // DfAdminSkin.font(12) = 9 pt
    static final int BLOCK = 50;        // the game's rows move down by this much (their own spacing is 30)

    public DfUiVideoPanel(bcs ui, String name, SFPoint at, int width, itp video, DfFovEdit fov) {
        super(ui, name, at, width, video);
        for (Object o : new ArrayList(this.yk())) {
            eqi c = (eqi) o;
            c.aI(c.aFY(), c.aFZ() + BLOCK);
        }
        tu in = ui.kEz;
        int y = in.Rc.Y;
        int lx = in.Rc.X + CONTROL_W + in.Rd.X;
        int lw = this.getWidth() - (in.Rc.X * 2 + CONTROL_W + in.Rd.X);   // gjk.beR()
        this.c(new gxf(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(CONTROL_W, ROW_H), ui.baf, fov.edit, false));
        dck label = new dck(this.fvt, null, new SFPoint(lx, y), new SFSize(lw, ROW_H), ui.kDF, fov.labelText());
        this.c(label);
        fov.label = label;
        y += ROW_H + NOTE_GAP;
        evp note = new ilv(DfAdminSkin.font(NOTE_PX, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.c(new dck(this.fvt, null, new SFPoint(lx, y), new SFSize(lw, NOTE_H), note, DfFovMath.note(fov.aspect)));
        this.aJ(this.getWidth(), this.getHeight() + BLOCK);
        this.displayModeRow(ui, video, fov);
    }

    private void displayModeRow(bcs ui, itp video, final DfFovEdit fov) {
        bfc box = null;
        for (Object o : this.yk()) {
            if (o instanceof bfc && ((bfc) o).com == video.bJD()) box = (bfc) o;
        }
        if (box == null) {
            dkh.c(4, "DfDisplayMode", "Fullscreen check box not found, Display mode dropdown not added");
            return;
        }
        int y = box.aFZ();
        this.a(box, true);
        tu in = ui.kEz;
        int w = Math.max(CONTROL_W, eyp.a(ui, ui.kER, ui.kEO, DfDisplayMode.NAMES).W);
        final eyp[] holder = new eyp[1];
        hcz picked = new hcz() {
            public void w() {
                eyp b = holder[0];
                if (b != null && b.aJK.aEY() >= 0) fov.modePicked(b.aJK.aEY());
            }
        };
        eyp mode = new eyp(ui, null, new SFPoint(in.Rc.X, y), new SFSize(w, ROW_H), ui.kER, ui.kEO, w, picked);
        for (int i = 0; i < DfDisplayMode.NAMES.length; i++) mode.fIx.aV(DfDisplayMode.NAMES[i]);
        mode.aJK.qR(fov.modePick);
        holder[0] = mode;
        fov.modeBox = mode;
        this.c(mode);
        int lx = in.Rc.X + w + in.Rd.X;
        this.c(new dck(this.fvt, null, new SFPoint(lx, y), new SFSize(this.getWidth() - lx - in.Rc.X, ROW_H), ui.kDF, DfDisplayMode.LABEL));
    }

    @Override
    protected void B() {
        DfFov.endPreview();   // closed without Apply: the camera goes back to the applied value
        super.B();
    }
}
