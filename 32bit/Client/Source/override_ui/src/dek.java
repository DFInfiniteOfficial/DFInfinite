// override_ui (stage 3): the HOTBAR window factory = the jar's dek, opening the new action bar (DfUiHotbar) instead of
// the collapsible grid (kvy). Same persistence name "HOTBAR", attributes 15 and key binding.
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class dek
extends eqn {
    public dek(bcs bcs2) {
        super(bcs2, null, "HOTBAR", 15, fti.gSD);
    }

    @Override
    public boolean a(SFPersistence sFPersistence) {
        boolean bl2 = false;
        return bl2 |= super.a(sFPersistence);
    }

    @Override
    protected egc jT() {
        DfUiHotbar bar = new DfUiHotbar(this.Ud, (String)null, SFPoint.ZERO, new kjb(this));
        SFSize sFSize = bar.getSize();
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgl, sFSize);
        bar.x(sFPoint);
        return bar;
    }
}
