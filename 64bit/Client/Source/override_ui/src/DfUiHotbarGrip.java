// override_ui (stage 3, resize handle; Source/notes/ui_overhaul.md section 5): the grip at the bottom-right corner of
// the action bar. A child sprite that takes the mouse itself (not a background piece of the window): a press captures
// the mouse (eqi.aGy, the way the world map's pan drag hiq does it), every move while captured reports the dragged
// corner to the window (DfUiHotbar.gripTo), release / capture loss ends the drag. Hidden and inert while locked.
// Generalised 2026-10-21 (browser windows): the owner is any DfUiGripTarget; the reported corner is in the coordinates
// of the grip's parent (the hotbar's content panel, or the browser window itself).
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiHotbarGrip
extends att {
    static final lzk SPRITE = new lzk(12, 12, "gui/dfui/hud/grip.dds");
    private final DfUiGripTarget bar;
    private boolean dragging;
    private int offX;
    private int offY;

    public DfUiHotbarGrip(bcs bcs2, DfUiGripTarget bar) {
        super((hnf)bcs2, (String)null, SFPoint.ZERO, new SFSize(DfUiHotbarLayout.GRIP, DfUiHotbarLayout.GRIP), SPRITE);
        this.bar = bar;
    }

    public final boolean isDragging() {
        return this.dragging;
    }

    @Override
    protected void G() {
        super.G();
        if (this.bar.gripLocked() || this.dragging) {
            return;
        }
        // remember where in the grip it was taken, so the corner does not jump to the pointer
        SFPoint p = this.aFW();
        this.offX = this.getWidth() - p.X;
        this.offY = this.getHeight() - p.Y;
        this.dragging = true;
        this.aGy();
    }

    @Override
    protected void cI() {
        super.cI();
        if (this.dragging) {
            this.report();
        }
    }

    @Override
    protected void cJ() {
        super.cJ();
        if (this.dragging) {
            this.report();
            this.end();
        }
    }

    @Override
    protected void eG() {
        super.eG();
        if (this.dragging) {
            this.end();
        }
    }

    @Override
    protected gdn eF() {
        return this.bar.gripLocked() ? this.fvt.iqq : this.fvt.iqw;   // arrow when locked, else the NW-SE sizing cursor
    }

    private void report() {
        // the grip's own coordinates -> the content panel's: grip position + pointer + the offset taken at the press
        SFPoint p = this.aFW();
        SFPoint at = this.aFX();
        this.bar.gripTo(at.X + p.X + this.offX, at.Y + p.Y + this.offY);
    }

    private void end() {
        this.dragging = false;
        if (this.aGA()) {
            this.aGz();
        }
        this.bar.gripDone();
    }
}
