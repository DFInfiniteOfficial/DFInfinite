// override_ui: copied from Research/Decompiles/java_1048debug/hzn.java (the Options > Audio panel) 2026-10-31; edits marked
// "music switch": with a DfMusicEdit (kym) a "Music Enabled" checkbox row right under the music volume slider (the slider
// label is eab.eTC "Music Volume: %1"); the rows under it move down one row. Without one the panel is the jar's.
/*
 * Decompiled with CFR 0.152.
 */
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class hzn
extends hfa {
    private static final int dEy = 22;
    private static final int hpI = 8;
    private static final int hpJ = 30;
    private static final int hpK = 100;
    static final String MUSIC_ENABLED = "Music Enabled";   // music switch
    private final bcs aK;
    private final tu hpL;
    private ghc iHe = null;
    private final List hpP = kvs.cgy();

    public hzn(bcs bcs2, String string, SFPoint sFPoint, int n2, ghc ghc2) {
        this(bcs2, string, sFPoint, new SFSize(n2, 1000), bcs2.kEz, ghc2);
    }

    /** music switch: the panel with the "Music Enabled" row (kym) */
    public hzn(bcs bcs2, String string, SFPoint sFPoint, int n2, ghc ghc2, DfMusicEdit music) {
        this(bcs2, string, sFPoint, new SFSize(n2, 1000), bcs2.kEz, ghc2, music);
    }

    @Override
    protected void B() {
        for (Object o : this.hpP) {
            ((bqh)o).unregister();
        }
        this.hpP.clear();
        super.B();
    }

    public hzn(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, tu tu2, ghc ghc2) {
        this(bcs2, string, sFPoint, sFSize, tu2, ghc2, null);
    }

    private hzn(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, tu tu2, ghc ghc2, DfMusicEdit music) {
        super((hnf)bcs2, string, sFPoint, sFSize, tu2);
        this.iHe = ghc2;
        this.aK = bcs2;
        this.hpL = tu2;
        int n2 = tu2.Rc.Y;
        this.a("MEMBER_MAX_NUM_3D_SOUNDS", n2, ghc2.bec(), eab.eTB);
        this.a("MEMBER_AMBIENCE_VOLUME", n2 += 30, ghc2.bed(), eab.eTC);
        if (music != null) {
            this.a(n2 += 30, music.musicEdit, MUSIC_ENABLED);   // music switch
        }
        this.a("MEMBER_HITSOUND_ENABLED", n2 += 30, ghc2.bee(), eab.eTD);
        this.a("MEMBER_PRIVATE_MESSAGE_SOUND_ENABLED", n2 += 30, ghc2.bef(), eab.eTE);
        this.a("MEMBER_SOUND_VOLUME", n2 += 30, ghc2.beg(), eab.eTF);
        n2 += 30;
    }

    private int beR() {
        return this.getWidth() - (this.hpL.Rc.X * 2 + 100 + this.hpL.Rd.X);
    }

    private gxf a(String string, int n2, bk bk2, aky aky2) {
        gxf gxf2 = new gxf(this.fvt, null, new SFPoint(this.hpL.Rc.X, n2), new SFSize(100, 22), this.aK.baf, bk2, false);
        this.c(gxf2);
        int n3 = this.hpL.Rc.X + 100 + this.hpL.Rd.X;
        dck dck2 = new dck(this.fvt, null, new SFPoint(n3, n2), new SFSize(this.beR(), 22), this.aK.kDF, "");
        this.c(dck2);
        bqh bqh2 = new bqh(this, bk2, dck2, aky2);
        bqh2.w();
        this.hpP.add(bqh2);
        return gxf2;
    }

    private bfc a(String string, int n2, lqt lqt2, hbe hbe2) {
        return this.a(n2, lqt2, hbe2.h());
    }

    /** music switch: a checkbox row in the jar's checkbox geometry with a plain label */
    private bfc a(int n2, lqt lqt2, String label) {
        bfc bfc2 = new bfc(this.aK, null, new SFPoint(this.hpL.Rc.X + 100 - this.aK.gkd.ftk.ang.W, n2), new SFSize(this.aK.gkd.ftk.ang.W + this.aK.gkd.inz + this.beR(), 22), this.aK.gkd, lqt2, label);
        this.c(bfc2);
        return bfc2;
    }
}
