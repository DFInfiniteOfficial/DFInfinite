// override_ui (stage 4): lobby GUI manager = the jar's fna with flat dfui art for its text field / buttons / rotate
// slider and the Darkfall Infinite wordmark on every lobby screen (Source/notes/ui_overhaul.md)
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.gamelogic.darkfall.charactercreator.SFStartingTownConfig;
import spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum;
import spenefett.gui.framework.components.SFComponentBorder$SelectorOfSection;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFCursor$TYPE;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class fna
extends kns {
    private boolean bX = false;
    public final evp ghV = new hbq(cvh.eaR, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
    public final iwf ghW;
    public final evp ghX;
    public final iwf ghY;
    public final iwf ghZ;
    public final evp gia;
    private boolean Initialized;
    public static final int gib = 40;
    public static final int gic = 314;
    public static final int gid = 36;
    public static final int gie = hip.idk;
    public static final int gif = hip.idl;
    public static final int gig = 6;
    public static final int gih = 4;
    public static final int gii = 20;
    private int gij;
    private int gik;
    public static lzk gil = new lzk(128, 64, "gui/dfui/lobby/button3p_middle.dds");
    public static lzk gim = new lzk(128, 32, "gui/dfui/lobby/select_middle.dds");
    public static lzk gin = new lzk(256, 45, "gui/dfui/lobby/textfield_middle.dds");
    public static lzk gio = new lzk(51, 45, "gui/dfui/lobby/textfield_left.dds");
    public static lzk gip = new lzk(51, 45, "gui/dfui/lobby/textfield_right.dds");
    private an giq;
    jyi esb;
    public final iwf gir;
    public final evp gis;
    public final fnr git;
    public final fnr giu;
    public final iio giv;
    private SFRectangle giw;
    private SFRectangle gix;
    public final koc giy;
    public final koc giz;
    public final duq giA;
    public final duq giB;
    public final evp giC;
    public final evp giD;
    public final evp giE;
    public final evp giF;
    public final evp giG;
    public final iwf giH;
    public final evp giI;
    public final evp giJ;
    public final evp giK;
    private kca giL;
    bjy giM;
    bua giN;
    bua giO;
    private jvn cwX;
    private final hcz giP;
    private final iri giQ;
    public static lzk giR = new lzk(76, 41, "gui/dfui/lobby/rotate_left.dds");
    public static lzk giS = new lzk(292, 41, "gui/dfui/lobby/rotate_middle.dds");
    public static lzk giT = new lzk(73, 41, "gui/dfui/lobby/rotate_right.dds");
    public static SFColorRGBA giU = new SFColorRGBA(1.0f, 1.0f, 1.0f, 1.0f);
    public static lzk giV = new lzk(17, 41, "gui/dfui/lobby/rotate_handle.dds");
    public static SFSize giW = new SFSize(320, 320);
    public final gyk giX;
    public final dnw giY;
    private final hcz giZ;
    private final hcz drd;
    private static final ljj drf = new ljj(eab.eRk);

    public fna(lww lww2, how how2, hcz hcz2, SFSize sFSize) {
        super(lww2, how2, sFSize);
        this.ghW = new iwf(this.ghV, this.kCZ.arO);
        this.ghX = new hbq(cvh.eaK, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
        this.ghY = new iwf(this.ghV, gil);
        this.ghZ = new iwf(this.ghX, gim);
        this.gia = new hbq(cvh.eaJ, cvh.eaI, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
        this.gij = 100;
        this.gik = 32;
        this.esb = null;
        this.gir = new iwf(this.ghV, gin);
        this.gis = new ilv(cvh.eaR, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        lzk lzk2 = this.kCZ.ask;
        lzk lzk3 = this.kCZ.aun;
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.git = new fnr(ggb.hjy, this.gia, lzk2, lzk3, 2, 2, this.kCZ.aqm, this.kCZ.asn);
        lzk lzk4 = this.kCZ.ask;
        lzk lzk5 = this.kCZ.aun;
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.giu = new fnr(ggb.hjy, this.gia, lzk4, lzk5, 2, 2, this.kCZ.aqm, this.kCZ.asn);
        this.giv = new iio(this.cvK, this.kDX, this.giu, this.Tm, this.kCZ.aug, this.kCZ.auf);
        this.giw = null;
        this.gix = null;
        this.giy = new koc(this.Tm, cvh.eaU, false);
        this.giz = new koc(this.Tm, cvh.eaT, false);
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.giA = new duq(this.giy, this.kDK, 8 + 22, 8, 8, 8, this.kCZ.aqU);
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.kCZ.getClass();
        this.giB = new duq(this.giz, this.kDK, 8, 8, 8 + 22, 8, this.kCZ.aqU);
        this.giC = new ilv(cvh.eaR, cvh.eaI, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        this.giD = new ilv(cvh.eaL, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        this.giE = new ilv(cvh.eaM, cvh.eaI, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        this.giF = new ilv(cvh.eaP, cvh.eaI, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        this.giG = new ilv(cvh.eaQ, cvh.eaI, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.TOP);
        this.giH = new iwf(this.gis, this.kCZ.arO);
        this.giI = new hbq(cvh.eaS, cvh.eaI, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
        this.giJ = new ilv(cvh.eaP, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        this.giK = new ilv(cvh.eaQ, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        this.giL = null;
        this.giM = null;
        this.cwX = new jvn();
        this.giQ = new iri(0, 0, 0, 0, 0, 440, 0, 0, new jjs[]{new jjs(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, ehd.flY, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_LEFT, ehd.fmq, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.EDGE_TOP, ehd.fmd, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT, ehd.fms, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, ehd.flZ, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_RIGHT_UPPER, ehd.fmp, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, ehd.fmc, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_RIGHT_LOWER, ehd.fmn, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, ehd.flX, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_RIGHT, ehd.fmg, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, ehd.fma, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_LEFT, ehd.fme, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, ehd.flW, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_LEFT_LOWER, ehd.fmj, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.EDGE_LEFT, ehd.fmb, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None), new jjs(SFComponentBorder$SelectorOfSection.SHOULDER_LEFT_UPPER, ehd.fml, null, SFComponentBorder$Section$STYLE$BehaviorEnum.None)});
        this.giX = new gyk(this.cvK, SFDimension.HORIZONTAL, giR, giS, giT, giU, giV, giW);
        this.giZ = new iwx(this);
        this.drd = new iwv(this);
        this.giP = hcz2;
        this.Initialized = true;
        this.giY = new DfCcDesktop(this, "desktop", false);   // [2026-10-31] the creator's wheel zoom (DfCcDesktop)
        this.iqK.c(this.giY);
        lww2.cN(true);
        lww2.cO(true);
    }

    private void tP(int n2) {
        if (n2 == 2564) {
            this.giO.pv(true);
            this.giN.pv(true);
        }
        bdg bdg2 = (bdg)this.fbb.fq.kyT.bR(14341);
        bdg2.he(n2);
        bdg2.a(null);
        bdg2.hD(bvd.cZq);
        this.fbb.fq.kyU.l(bdg2);
    }

    public void jj(String string) {
        this.giL = this.a(string, null, new ljj[]{drf}, null, drf, drf, this.drd);
    }

    public void a(hdp hdp2) {
        switch (hdp2.caC()) {
            case 14337: {
                this.aQY();
                this.aQX();
                this.brand();
                this.a(new Object[]{((fuh)hdp2).gUn}, 0);
                this.aQW();
                break;
            }
            case 14339: {
                this.a((cvs)hdp2);
                break;
            }
            case 14342: {
                this.a((aif)hdp2);
                break;
            }
            case 14345: {
                this.a((czx)hdp2);
                break;
            }
            default: {
                assert (false) : "Invalid Message Received: " + hdp2.getClass().getName();
                break;
            }
        }
    }

    private void aQW() {
        this.fbb.fq.kyU.l(fdi.k(this.fbb.fq.kyT, bvd.cZq));
    }

    private void a(czx czx2) {
        this.jj(czx2.eiW);
    }

    private void a(aif aif2) {
        switch (aif2.wK()) {
            case 1: {
                if (this.giq == null || !(this.giq instanceof kqk)) break;
                int n2 = aif2.wI();
                ((kqk)this.giq).a(aif2.wN());
                break;
            }
            case 2: {
                if (this.giq == null || !(this.giq instanceof dhx)) break;
                ((dhx)this.giq).gA(igs.Cy(aif2.wL()));
                int n3 = aif2.wL();
                if (n3 == 2) {
                    ((dhx)this.giq).fo(false);
                    break;
                }
                ((dhx)this.giq).fo(true);
                break;
            }
            case 3: {
                if (this.bX) {
                    // empty if block
                }
                this.giP.w();
                break;
            }
            case 6: {
                // [2026-10-31 name step] the inline answer of "Check name" (ewh: dS = SFNameCheckResult ordinal)
                if (this.giM != null) {
                    this.giM.status(aif2.wI());
                }
                break;
            }
            case 5: {
                this.c(new gdn(SFCursor$TYPE.ARROW));
                if (this.giq != null && this.giq instanceof kqk) {
                    ((kqk)this.giq).fn(true);
                } else if (this.giq != null && this.giq instanceof dhx) {
                    ((dhx)this.giq).fn(true);
                }
                if (this.esb == null) break;
                this.esb.fn(true);
                break;
            }
            default: {
                assert (false);
                break;
            }
        }
    }

    private void aQX() {
        // [2026-10-31] the developer QuickStart button stays off the creator screens of the line-up
        if (hip.iec && !DfCharCreate.active) {
            SFSize sFSize = this.iqK.getSize();
            ehp ehp2 = new ehp(this, 257);
            SFRectangle sFRectangle = new SFRectangle(100, sFSize.H - 36, this.gij, this.gik);
            bua bua2 = new bua(this, "", sFRectangle.getLocation(), sFRectangle.getSize(), SFControlButton$Mode.Click, this.giB, "QuickStart");
            bua2.eB().a(true, ehp2);
            this.giY.c(bua2);
        }
    }

    private void aQY() {
        SFPoint sFPoint = new SFPoint(0, 0);
        SFSize sFSize = this.iqK.getSize();
        kkb kkb2 = new kkb(this, "LOLBORDER!", sFPoint, sFSize, this.giQ);
        this.giY.c(kkb2);
    }

    public void a(cvs cvs2) {
        this.aQZ();
        this.aQY();
        this.aQX();
        this.brand();
        switch (cvs2.wJ()) {
            case 1: {
                this.aRc();
                return;
            }
            case 2: {
                this.a(cvs2.ake(), cvs2.akf());
                return;
            }
            case 3: {
                this.Z(cvs2.ake());
                return;
            }
            case 4: {
                this.b(cvs2.ake(), cvs2.akf());
                return;
            }
            case 5: {
                this.aa(cvs2.ake());
                return;
            }
            case 9: {
                this.ab(cvs2.ake());
                return;
            }
        }
        assert (false);
    }

    /** ui_overhaul: the Darkfall Infinite wordmark, top-left of every lobby screen (the desktop is rebuilt per screen, so it
     *  is added each time). [2026-10-31 owner] no tagline any more; in the character creator
     *  (the full 256x64 wordmark, att does not scale: a smaller box clipped it to "DARKFAI"), 20 px from the frame. */
    private void brand() {
        if (DfCharCreate.active) {
            this.giY.c(new att((hnf)this, (String)null, new SFPoint(20, 16), new SFSize(256, 64), new lzk(256, 64, DfUiTheme.BRAND_WORDMARK_256)));
            return;
        }
        att mark = new att((hnf)this, (String)null, new SFPoint(24, 16), new SFSize(256, 64), new lzk(256, 64, DfUiTheme.BRAND_WORDMARK_256));
        this.giY.c(mark);
    }

    private void aQZ() {
        int n2;
        int n3 = this.giY.yk().size();
        eqi[] eqiArray = new eqi[n3];
        for (n2 = 0; n2 < n3; ++n2) {
            eqiArray[n2] = (eqi)this.giY.yk().get(n2);
        }
        for (n2 = 0; n2 < eqiArray.length; ++n2) {
            eqiArray[n2].remove();
        }
    }

    public void aRa() {
        kzh kzh2 = new kzh(this, 1051);
        int n2 = 441;
        int n3 = this.iqK.getSize().H - 43;
        int n4 = (this.iqK.getSize().W - n2) / 2;
        if (this.iqK.getSize().W <= 800) {
            n4 = 50;
        }
        SFPoint sFPoint = new SFPoint(n4, n3);
        hka hka2 = new hka(this, null, sFPoint, new SFSize(441, 41), this.giX, 0.0, 1.0, false, 0.5, 0.1f, kzh2);
        this.giY.c(hka2);
        kzh2.d(hka2);
    }

    public SFSize aRb() {
        return this.iqK.getSize();
    }

    public jyi w(int n2, boolean bl2) {
        int n3 = this.iqK.getSize().H - 36;
        int n4 = this.iqK.getSize().W - 314;
        SFPoint sFPoint = new SFPoint(n4, n3);
        this.esb = new jyi(this, sFPoint, n2, bl2);
        return this.esb;
    }

    public void a(int n2, alc alc2, SFPoint sFPoint, boolean bl2) {
        SFPoint sFPoint2 = null;
        SFPoint sFPoint3 = null;
        if (sFPoint != null) {
            if (!bl2) {
                sFPoint2 = this.giw.getLocation().newAdded(sFPoint);
                sFPoint3 = this.gix.getLocation().newAdded(sFPoint);
            } else {
                sFPoint2 = sFPoint;
                sFPoint3 = new SFPoint(sFPoint.X + 122, sFPoint.Y);
            }
        } else {
            sFPoint2 = this.giw.getLocation();
            sFPoint3 = this.gix.getLocation();
        }
        ehp ehp2 = new ehp(this, n2 | 4);
        bua bua2 = new bua(this, "", sFPoint3, this.gix.getSize(), SFControlButton$Mode.Click, this.giB, imk.iWp.h());
        bua2.eB().a(true, ehp2);
        alc2.c(bua2);
        ehp2 = new ehp(this, n2 | 5);
        bua2 = new bua(this, "", sFPoint2, this.giw.getSize(), SFControlButton$Mode.Click, this.giA, imk.iWq.h());
        bua2.eB().a(true, ehp2);
        alc2.c(bua2);
    }

    public void aRc() {
        SFSize sFSize = this.iqK.getSize();
        ehp ehp2 = new ehp(this, 257);
        SFRectangle sFRectangle = new SFRectangle(sFSize.W - 6 - this.gij, sFSize.H - 4 - this.gik, this.gij, this.gik);
        bua bua2 = new bua(this, "", sFRectangle.getLocation(), sFRectangle.getSize(), SFControlButton$Mode.Click, this.giB, "Start");
        bua2.eB().a(true, ehp2);
        this.giY.c(bua2);
        String string = imk.iWt.h();
        SFRectangle sFRectangle2 = new SFRectangle(0, 20, 10, 10);
        fsg fsg2 = new fsg(this, sFRectangle2, string);
        this.giY.c(fsg2);
    }

    public void a(Object[] objectArray, int n2) {
        SFSize sFSize = this.iqK.getSize();
        this.giw = new SFRectangle(258, 465, 100, 32);
        this.gix = new SFRectangle(380, 465, 100, 32);
        assert (objectArray[0] instanceof gcz) : "Not SFCharacterCreatorRaceConfig. Class = " + objectArray[0].getClass().getSimpleName();
        gcz gcz2 = (gcz)objectArray[0];
        SFPoint sFPoint = new SFPoint(sFSize.W - cvh.ebc.ang.W, 0);
        kqk kqk2 = new kqk(this, sFPoint);
        this.giY.c(kqk2);
        if (n2 == 3) {
            kqk2.fn(false);
        }
        kqk2.a(gcz2);
        this.giq = kqk2;
    }

    public void Z(Object[] objectArray) {
        int n2 = (Integer)objectArray[0];
        int n3 = (Integer)objectArray[1];
        SFSize sFSize = this.iqK.getSize();
        SFPoint sFPoint = new SFPoint(sFSize.W - cvh.ebc.ang.W, 0);
        dhx dhx2 = new dhx(this, sFPoint);
        this.giY.c(dhx2);
        if (n2 == 2) {
            dhx2.fo(false);
        } else {
            dhx2.fo(true);
        }
        dhx2.gA(igs.Cy(n2));
        dhx2.fn(false);
        this.giq = dhx2;
    }

    public void b(Object[] objectArray, int n2) {
        SFSize sFSize = this.iqK.getSize();
        lzk lzk2 = null;
        if (objectArray.length <= 2) {
            lzk2 = cvh.ebi;
        } else if (objectArray.length == 3) {
            lzk2 = cvh.ebj;
        } else if (objectArray.length == 4) {
            lzk2 = cvh.ebk;
        } else if (objectArray.length == 5) {
            lzk2 = cvh.ebl;
        } else if (objectArray.length >= 6) {
            lzk2 = cvh.ebm;
        }
        assert (lzk2 != null);
        SFPoint sFPoint = new SFPoint(sFSize.W - lzk2.ang.W, 0);
        cwn cwn2 = new cwn(this, "", sFPoint, objectArray, lzk2);
        if (n2 != 5) {
            cwn2.eX(false);
        }
        this.giY.c(cwn2);
    }

    public void aa(Object[] objectArray) {
        Object object;
        String string = null;
        String string2 = null;
        int n2 = 0;
        int n3 = 0;
        if (objectArray != null) {
            n2 = (Integer)objectArray[2];
            n3 = (Integer)objectArray[3];
            for (int i2 = 0; i2 < objectArray.length; ++i2) {
                if (!(objectArray[i2] instanceof hcb)) continue;
                object = (hcb)objectArray[i2];
                assert (object != null);
                if (((hcb)object).bod().intValue() == dyd.eKy.intValue()) {
                    string = (String)((hcb)object).boc();
                    continue;
                }
                if (((hcb)object).bod().intValue() != dyd.eKz.intValue()) continue;
                string2 = (String)((hcb)object).boc();
            }
            assert (string != null && string2 != null);
        }
        SFSize sFSize = this.iqK.getSize();
        object = new SFPoint(sFSize.W - cvh.ebc.ang.W, 0);
        this.giM = new bjy(this, (SFPoint)object);
        this.giY.c(this.giM);
        if (string != null && string2 != null) {
            this.giM.dT(string);
            this.giM.dU(string2);
            this.giM.a(this.cwX);
            this.giM.ig(n2);
            this.giM.ih(n3);
        }
    }

    public void ab(Object[] objectArray) {
        SFStartingTownConfig sFStartingTownConfig = (SFStartingTownConfig)objectArray[0];
        Integer n2 = (Integer)objectArray[1];
        SFSize sFSize = this.iqK.getSize();
        SFPoint sFPoint = new SFPoint((sFSize.W - cvh.ebc.ang.W) / 2, 70);
        ggu ggu2 = new ggu(this, sFPoint, sFStartingTownConfig, n2);
        this.giq = ggu2;
        this.giY.c(this.giq);
        this.giq.aGt();
        ggu2.bdV();
    }

    public final iwf aRd() {
        assert (this.Initialized);
        return this.ghW;
    }

    @Override
    protected void ah() {
        assert (this.Initialized);
        super.ah();
        this.Initialized = false;
    }

    protected boolean aRe() {
        return true;
    }

    protected boolean aRf() {
        return true;
    }

    public hcz aRg() {
        return this.giZ;
    }

    @Override
    protected void Je() {
        this.cdi();
    }

    @Override
    protected void Jf() {
        cze.ams().shutdown();
    }

    public ehp tQ(int n2) {
        return new ehp(this, n2);
    }

    @Override
    protected zo Jh() {
        return this.giY;
    }

    static /* synthetic */ void a(fna fna2, int n2) {
        fna2.tP(n2);
    }

    static /* synthetic */ boolean a(fna fna2) {
        return fna2.Initialized;
    }

    static /* synthetic */ kca a(fna fna2, kca kca2) {
        fna2.giL = kca2;
        return fna2.giL;
    }

    static /* synthetic */ boolean b(fna fna2) {
        return fna2.bX;
    }
}

