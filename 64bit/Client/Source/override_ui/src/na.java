// override_ui: copied from Source/java_merged/na.java (Options > Video window) 2026-10-23; edits marked "field of
// view": the panel is DfUiVideoPanel (the video panel + a Field of View slider on top) and the buttons drive DfFovEdit.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class na
extends eqn {
    public final bcs aK;

    public na(bcs bcs2) {
        super(bcs2, null, "OPTIONS_VIDEO", 286, null);
        this.aK = bcs2;
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byJ;
        kjb kjb2 = new kjb(this);
        SFSize sFSize = this.Ud.byg.khk;
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.khj, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new et(this.Ud.byg.khl, this.Ud.byg.khm), new kfn(eab.eSk), new coz(kjb2), new pi(true), new kwl(this.hasAttribute(256)));
        kzw kzw2 = new kzw((hnf)this.Ud, (String)null, SFPoint.ZERO, egc2.bWC(), this.Ud.kEA, true, true, true, true, (hcz)kjb2, eab.eVM.h());
        egc2.y(kzw2);
        hmy hmy2 = new hmy(kzw2, ((amh)this.aK.fbb).aHW.kry, false);
        DfFovEdit dfFov = new DfFovEdit(hmy2, kzw2);   // field of view: video settings + the FOV slider
        kzw2.a(dfFov);
        String string = null;
        this.Ud.byg.getClass();
        gjk gjk2 = new DfUiVideoPanel(this.Ud, string, SFPoint.ZERO, 464, (itp)hmy2.bsD(), dfFov);   // field of view
        kzw2.a(gjk2);
        return egc2;
    }
}

