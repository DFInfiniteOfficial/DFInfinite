// override_ui (stage 2): the main menu bar's frame. A plain egc (captionless HUD frame, transparency slider, sticky
// box) that parks its two controls at the right end of the bar after the toolkit's own layout has run - the same trick
// the jar's unused icon-bar window (eh) uses: gU(false) stops egc.aCa() from re-placing them, then aE/aF set them.
// 2026-10-22 (owner: "the top bar always at full opacity, never transparent"): the bar is drawn at 100 % whatever the
// window opacity options (active / inactive / sticky) or a saved "Opacity" say - aCc() is the window's alpha (egc:
// option factor x the frame's own opacity) - and its transparency control is hidden. The inactive-window tint (ifx.J:
// unfocused windows are drawn with agd.arp = TINT_DISABLED, grey at 75 %, which also dimmed every icon of the bar) is
// off: ahq(true) = "always active", as the action bar has. Mouselook / GUI mode, the global opacity options and a saved
// "Opacity" all go through aCc, which stays 1.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiMenuFrame
extends egc {
    private boolean placed;

    public DfUiMenuFrame(bcs bcs2, SFPoint pos, SFSize size, fkr frame, boolean sticky) {
        super(bcs2, (String)null, pos, size, frame, new pi(true), new kwl(sticky), new ahq(true));   // ahq(true): never the inactive tint
    }

    @Override
    protected void A() {
        super.A();
        if (!this.placed) {
            this.placed = true;
            this.aBU();
            this.gU(false);
            int right = this.getWidth();
            this.aE(right - 22, (bol.BAR_H - 11) / 2);   // sticky box 11x11
            this.aF(right - 40, (bol.BAR_H - 11) / 2);   // transparency control 11x11 (hidden below)
        }
        this.dfHideOpacityControl();
    }

    /** the window's alpha: always fully opaque (egc: options factor x saved opacity) */
    @Override
    protected float aCc() {
        return 1.0f;
    }
}
