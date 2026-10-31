// override_ui: compass window factory (Source/notes/ui_overhaul.md, stage 2) = the jar's xw with one change: the
// captionless HUD frame (byC, like the vital stats panel) instead of the titled fixed frame (byE), so the compass is a
// bare strip. Same persistence name "COMPASS", attributes 311, option binding and key.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class xw
extends eqn {
    private final hcz Xw = new dw(this);

    public xw(bcs bcs2) {
        super(bcs2, null, "COMPASS", 311, fti.gSM);
        this.k(true);
        this.qd();
    }

    @Override
    protected void ah() {
        super.ah();
        this.k(false);
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byC;
        SFSize sFSize = this.Ud.byg.keu.ang;
        sFSize = sFSize.h(fkr2.ggb.iWk.Tl.bIy());
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgu, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new pi(true), new ahq(true), new kwl(this.hasAttribute(256)));
        izq izq2 = new izq(this.Ud, (String)null, SFPoint.ZERO, this.Ud.byg.keu.ang);
        egc2.y(izq2);
        return egc2;
    }

    private void qd() {
        boolean bl2 = this.Ud.bAJ.sM().getValue();
        this.hA(bl2);
    }

    private void k(boolean bl2) {
        this.Ud.bAJ.sM().gO().a(bl2, this.Xw);
    }

    static /* synthetic */ void a(xw xw2) {
        xw2.qd();
    }
}
