// override_ui (options audit, 2026-11-01): copied from Research/Decompiles/java_1048debug/bwx.java (Options > GUI
// window). Edit marked "save on apply": the window's buttons get the GUI options' hmy wrapped in DfSaveOnApply, so
// Apply / OK writes gui_persistence.xml within ~1.5 s (DfPrefsSave.request) instead of at the next 60 s check / exit.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class bwx
extends eqn {
    public bwx(bcs bcs2) {
        super(bcs2, null, "OPTIONS_GUI", 286, null);
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byJ;
        kjb kjb2 = new kjb(this);
        SFSize sFSize = this.Ud.byg.kha;
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kgZ, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new et(this.Ud.byg.khb, this.Ud.byg.khc), new kfn(eab.eSm), new coz(kjb2), new pi(true), new kwl(this.hasAttribute(256)));
        kzw kzw2 = new kzw((hnf)this.Ud, (String)null, SFPoint.ZERO, egc2.bWC(), this.Ud.kEA, true, true, false, true, (hcz)kjb2, eab.eVH.h());
        egc2.y(kzw2);
        hmy hmy2 = new hmy(kzw2, this.Ud.bAJ, true);
        kzw2.a((aiw)new DfSaveOnApply(hmy2));   // save on apply
        String string = null;
        this.Ud.byg.getClass();
        dqu dqu2 = new dqu(this.Ud, string, SFPoint.ZERO, 364, (acs)hmy2.bsD());
        kzw2.a(dqu2);
        return egc2;
    }
}
