// override_ui: copied from Research/Decompiles/java_1048debug/kym.java (Options > Audio window) 2026-10-31; edits marked
// "music switch": the buttons drive DfMusicEdit (the audio settings + "Music Enabled") and the panel gets that checkbox.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class kym
extends eqn {
    public final bcs aK;

    public kym(bcs bcs2) {
        super(bcs2, null, "OPTIONS_AUDIO", 286, null);
        this.aK = bcs2;
    }

    @Override
    protected egc jT() {
        fkr fkr2 = this.Ud.byJ;
        kjb kjb2 = new kjb(this);
        SFSize sFSize = this.Ud.byg.khp;
        SFPoint sFPoint = this.Ud.e(this.Ud.byg.kho, sFSize);
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, fkr2, new et(this.Ud.byg.khq, this.Ud.byg.khr), new kfn(eab.eSl), new coz(kjb2), new pi(true), new kwl(this.hasAttribute(256)));
        kzw kzw2 = new kzw((hnf)this.Ud, (String)null, SFPoint.ZERO, egc2.bWC(), this.Ud.kEA, true, true, false, true, (hcz)kjb2, eab.eVN.h());
        egc2.y(kzw2);
        hmy hmy2 = new hmy(kzw2, ((amh)this.aK.fbb).aHX.dZL, false);
        DfMusicEdit dfMusic = new DfMusicEdit(hmy2, kzw2);   // music switch: audio settings + "Music Enabled", heard at once
        kzw2.a(dfMusic);
        String string = null;
        this.Ud.byg.getClass();
        hzn hzn2 = new hzn(this.Ud, string, SFPoint.ZERO, 464, (ghc)hmy2.bsD(), dfMusic);
        kzw2.a(hzn2);
        return egc2;
    }
}
