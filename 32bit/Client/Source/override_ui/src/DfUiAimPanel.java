// override_ui (third-person aim, 2026-10-22, Source/notes/third_person_aim.md): Options > Input = the game's mouse
// panel (bwl, unchanged) plus a "Third-person aiming" block under it: two checkboxes in the same column and style as
// "Invert Mouse Y Axis in Game Mode", two sliders in the mouse sliders' column and style (2026-10-23: Shoulder
// Right / Left, Shoulder offset Off / Small / Medium / Large - the over-the-shoulder view while aiming, DfShoulderCam)
// with their value in the label, and a one-line explanation. Layout numbers are mirrored in
// Source/tools/aim_options_check.py (text measured against these boxes, exit 1 on clipping). 2026-10-24: a "Combat" block
// under the note with one checkbox, "Hold to keep attacking" (DfHoldAttack, combat_fluidity.md 9).
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiAimPanel extends bwl {
    static final int ROW = 20;          // bwl's row height (n3)
    static final int GAP = 10;          // bwl's row gap (n4)
    static final int LEFT_COL = 140;    // bwl's slider column (n5)
    static final int SECTION_GAP = 16;  // space above the block's title
    static final int NOTE_H = 18;
    static final int TITLE_PX = 13;     // DfAdminSkin.font(13) = 10 pt
    static final int NOTE_PX = 13;
    static final String TITLE = "Third-person aiming";
    static final String BOW = "Third-person bow (archery)";
    static final String MAGIC = "Third-person magic (spellcasting)";
    static final String COMBAT = "Combat";                                    // hold to attack (combat_fluidity.md 9)
    static final String HOLD = "Hold to keep attacking";
    static final String NOTE = "The camera stays behind you; shots fly to the crosshair.";   // 2026-10-23: the old line was 407 px in a 364 px row in the game's real font (dhe = points)

    public DfUiAimPanel(bcs ui, String name, SFPoint at, int width, gyt mouse, DfAimEdit edit) {
        super(ui, name, at, width, mouse);
        tu in = ui.kEz;
        hkf box = ui.gkd;
        int inner = this.getWidth() - in.Rc.X * 2;
        int textW = this.getWidth() - (in.Rc.X * 2 + LEFT_COL + in.Rd.X);   // bwl's n6
        int y = this.getHeight() - in.Rc.Y + SECTION_GAP;                  // bwl ends at last row + ROW + Rc.Y
        evp title = new ilv(DfAdminSkin.font(TITLE_PX, 700), DfUiTheme.TEXT_ACCENT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.c(new dck(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(inner, ROW), title, TITLE));
        y += ROW + GAP;
        int bx = in.Rc.X + LEFT_COL - box.ftk.ang.W;
        SFSize bs = new SFSize(box.ftk.ang.W + box.inz + textW, ROW);
        this.c(new bfc(this.fvt, null, new SFPoint(bx, y), bs, box, edit.bowEdit, BOW));
        y += ROW + GAP;
        this.c(new bfc(this.fvt, null, new SFPoint(bx, y), bs, box, edit.magicEdit, MAGIC));
        y += ROW + GAP;
        int lx = in.Rc.X + LEFT_COL + in.Rd.X;
        this.c(new gxf(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(LEFT_COL, ROW), ui.baf, edit.shoulderEdit, false));
        edit.shoulderLabel = new dck(this.fvt, null, new SFPoint(lx, y), new SFSize(textW, ROW), ui.kDF, edit.shoulderLabelText());
        this.c(edit.shoulderLabel);
        y += ROW + GAP;
        this.c(new gxf(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(LEFT_COL, ROW), ui.baf, edit.amountEdit, false));
        edit.amountLabel = new dck(this.fvt, null, new SFPoint(lx, y), new SFSize(textW, ROW), ui.kDF, edit.amountLabelText());
        this.c(edit.amountLabel);
        y += ROW + GAP - 2;
        evp note = new ilv(DfAdminSkin.font(NOTE_PX, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.c(new dck(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(inner, NOTE_H), note, NOTE));
        y += NOTE_H;
        // hold to attack: the left mouse button held repeats the weapon's basic attack at the click pace
        y += SECTION_GAP;
        this.c(new dck(this.fvt, null, new SFPoint(in.Rc.X, y), new SFSize(inner, ROW), title, COMBAT));
        y += ROW + GAP;
        this.c(new bfc(this.fvt, null, new SFPoint(bx, y), bs, box, edit.holdEdit, HOLD));
        y += ROW;
        this.aJ(width, y + in.Rc.Y);
    }
}
