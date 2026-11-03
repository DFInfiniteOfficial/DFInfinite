// override_ui [character creation 2026-10-31, owner: "rotatable with the mouse"]: the invisible drag pad over the character in the
// appearance step (cwn puts it on the lobby desktop, left of the options panel). A press captures the mouse (aGy, as the game's
// sliders do), every move while captured spins the model by the horizontal distance (DfCharCreate.spinBy; ewh eases the model
// towards it every tick), the release frees the mouse. It is a text-less button with a transparent skin, so it receives the
// mouse like any lobby button; it has no click action. The wheel is handled by the desktop (DfCcDesktop).
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfCcPad extends bua {
    private boolean dragging = false;
    private int lastX = 0;

    public DfCcPad(fna f, int x, int y, int w, int h) {
        super(f, "", new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, DfCcUi.tab(f), "");
    }

    @Override
    protected void G() {
        super.G();
        try {
            this.aGy();
            this.dragging = true;
            this.lastX = this.aFW().X;
        } catch (Throwable t) {
            this.dragging = false;
        }
    }

    @Override
    protected void cJ() {
        try {
            if (this.aGA()) {
                this.aGz();
            }
        } catch (Throwable t) {
            // the capture is gone already
        }
        this.dragging = false;
        super.cJ();
    }

    @Override
    protected void di() {
        super.di();
        this.moved();
    }

    @Override
    protected void cI() {
        super.cI();
        this.moved();
    }

    @Override
    protected void dj() {
        super.dj();
        this.moved();
    }

    private void moved() {
        if (!this.dragging) return;
        try {
            int x = this.aFW().X;
            int dx = x - this.lastX;
            this.lastX = x;
            DfCharCreate cc = DfCharCreate.current;
            if (cc != null && dx != 0) cc.spinBy(dx);
        } catch (Throwable t) {
            // no pointer position this frame
        }
    }
}
