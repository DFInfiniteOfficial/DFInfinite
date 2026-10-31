// override_ui: main menu window factory (Source/notes/ui_overhaul.md, stage 2). Same persistence name "MAIN_MENU" and
// attributes (277) as the jar's kks; the frame is now the captionless HUD frame (byC) around the icon strip (bol), with
// the sticky box and transparency slider parked at the right end of the bar instead of a title bar.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class kks
extends eqn {
    private static final boolean kzg = false;

    public kks(bcs bcs2) {
        super(bcs2, null, "MAIN_MENU", 277, null);
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byC;
        bol bol2 = new bol(this.Ud, null, SFPoint.ZERO);
        SFSize sFSize = bol2.getSize().h(fkr2.ggb.iWk.Tl.bIy());
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgf, sFSize);
        egc egc2 = new DfUiMenuFrame(this.Ud, sFPoint, sFSize, fkr2, this.hasAttribute(256));
        egc2.y(bol2);
        return egc2;
    }
}
