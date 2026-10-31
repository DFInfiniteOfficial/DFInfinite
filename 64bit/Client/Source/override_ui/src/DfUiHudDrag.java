// override_ui (2026-10-24): the background of the game-mode match strip (DfUiModeHud), and its drag handle: in GUI (cursor)
// mode a press on the strip captures the mouse (eqi.aGy, like DfUiHotbarGrip), every move reports the new top-left in screen
// pixels, the release saves it (per character). In mouse-look there is no cursor, so nothing changes during a fight.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiHudDrag
extends att {
    private boolean dragging;
    private int offX, offY;

    public DfUiHudDrag(bcs ud, SFPoint pos, SFSize size, lzk sprite) {
        super((hnf)ud, (String)null, pos, size, sprite);
    }

    @Override
    protected void G() {
        super.G();
        if (this.dragging) return;
        SFPoint p = this.aFW();                    // where in the strip it was taken, so it does not jump to the pointer
        this.offX = p.X;
        this.offY = p.Y;
        this.dragging = true;
        this.aGy();
    }

    @Override
    protected void cI() {
        super.cI();
        if (this.dragging) this.report();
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
        if (this.dragging) this.end();
    }

    private void report() {
        int[] a = DfUiModeHud.abs(this);
        SFPoint p = this.aFW();
        DfUiModeHud.dragTo(a[0] + p.X - this.offX, a[1] + p.Y - this.offY);
    }

    private void end() {
        this.dragging = false;
        if (this.aGA()) this.aGz();
        DfUiModeHud.dragDone();
    }
}
