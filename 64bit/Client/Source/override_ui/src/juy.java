// override_ui: copied from Source/java_1048debug/juy.java (Options > Input window) 2026-10-22; edits marked "third-person
// aim": the panel is DfUiAimPanel (the mouse panel + Third-person bow / magic) and the buttons drive DfAimEdit.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class juy
extends eqn {
    public juy(bcs bcs2) {
        super(bcs2, null, "OPTIONS_INPUT", 286, null);
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byJ;
        kjb kjb2 = new kjb(this);
        SFSize sFSize = this.Ud.byg.kgV;
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgU, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new et(this.Ud.byg.kgW, this.Ud.byg.kgX), new kfn(eab.eSi), new coz(kjb2), new pi(true), new kwl(this.hasAttribute(256)));
        kzw kzw2 = new kzw((hnf)this.Ud, (String)null, SFPoint.ZERO, egc2.bWC(), this.Ud.kEA, true, true, true, true, (hcz)kjb2, eab.eVF.h());
        egc2.y(kzw2);
        hmy hmy2 = new hmy(kzw2, this.Ud.bAu, false);
        DfAimEdit dfAim = new DfAimEdit(hmy2, kzw2);   // third-person aim: mouse settings + the two switches
        kzw2.a(dfAim);
        String string = null;
        this.Ud.byg.getClass();
        bwl bwl2 = new DfUiAimPanel(this.Ud, string, SFPoint.ZERO, 396, (gyt)hmy2.bsD(), dfAim);
        kzw2.a(bwl2);
        return egc2;
    }
}

