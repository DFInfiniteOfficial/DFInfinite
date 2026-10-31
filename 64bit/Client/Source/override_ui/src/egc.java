// override_ui: copied from Source/java_merged/egc.java (2026-10-21), edited for the UI overhaul (Source/notes/ui_overhaul.md)
/*
 * Decompiled with CFR 0.152.
 */
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class egc
extends ifx
implements fzu {
    public final fkr fjj;
    private final gh dBW;
    private final gh fjk;
    private final cdz fjl;
    private final gh fjm;
    private final gh fjn;
    private final aet fjo;
    private final dck fjp;
    private final hcz fjq;
    private final hcz fjr;
    private final hcz fjs = new ifn(this);
    private final hcz fjt = new ifg(this);
    private final hcz fju = new ifh(this);
    private final hcz fjv = new ifb(this);
    private final hcz fjw = new iff(this);
    private boolean Initialized;
    private hbe Ou;
    private boolean fjx = true;
    private ivp fjy;
    private float fjz = 1.0f;
    private boolean fjA = true;

    public egc(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, fkr fkr2, yh ... yhArray) {
        this(bcs2, string, sFPoint, sFSize, fkr2, true, egc.a(yhArray));
    }

    private egc(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, fkr fkr2, boolean bl2, List list) {
        this(bcs2, string, sFPoint, sFSize, fkr2, list);
        assert (kax.nt(bl2));
        assert (list.size() == 0);
    }

    protected egc(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, fkr fkr2, List list) {
        super((kns)bcs2, string, sFPoint, sFSize, fkr2.ggb, list);
        hbe hbe2 = null;
        hcz hcz2 = null;
        hcz hcz3 = null;
        boolean bl2 = false;
        boolean bl3 = false;
        Iterator iterator = list.iterator();
        while (iterator.hasNext()) {
            yh yh2 = (yh)iterator.next();
            if (yh2 instanceof kfn) {
                hbe2 = ((kfn)yh2).Ou;
            } else if (yh2 instanceof bno) {
                hcz2 = ((bno)yh2).buG;
            } else if (yh2 instanceof itv) {
                hcz3 = ((itv)yh2).buG;
            } else if (yh2 instanceof kwl) {
                bl2 = ((kwl)yh2).kOu;
            } else {
                if (!(yh2 instanceof pi)) continue;
                bl3 = ((pi)yh2).Kx;
            }
            iterator.remove();
        }
        this.fjj = fkr2;
        this.Ou = hbe2;
        this.fjq = hcz2;
        this.fjr = hcz3;
        if (hbe2 != null) {
            this.fjo = new aet(this.fvt, null, SFPoint.ZERO, SFSize.llm);
            this.c(this.fjo);
            this.fjp = new dck(this.fvt, null, SFPoint.ZERO, SFSize.llm, bcs2.kDG, this.Ou.h());
            this.fjo.c(this.fjp);
        } else {
            this.fjo = null;
            this.fjp = null;
        }
        if (this.hVJ != null) {
            this.dBW = new jat(this.fvt, null, SFPoint.ZERO, null, SFControlButton$Mode.Click, bcs2.Tm, bcs2.kCZ.att);
            this.dBW.eB().a(true, this.hVJ);
            this.c(this.dBW);
        } else {
            this.dBW = null;
        }
        if (bl2) {
            this.fjk = new eyj(this.fvt, (String)null, SFPoint.ZERO, bcs2.kEv.ksb.ang, bcs2.kEv);
            this.fjk.eB().a(true, this.fjt);
            this.c(this.fjk);
            this.fjk.p(this.fjx);
        } else {
            this.fjk = null;
        }
        if (bl3) {
            this.fjl = new cdz(this.fvt, null, SFPoint.ZERO, bcs2.kCZ.atx.ang, bcs2.kEx, bcs2.kCZ.atx, 0.3, 1.0, true, this.fjz, 0.01, this.fjs);
            this.c(this.fjl);
        } else {
            this.fjl = null;
        }
        if (this.fjq != null) {
            this.fjm = new jat(this.fvt, null, SFPoint.ZERO, null, SFControlButton$Mode.Click, bcs2.Tm, bcs2.kCZ.atF);
            this.fjm.eB().a(true, this.fjq);
            this.c(this.fjm);
        } else {
            this.fjm = null;
        }
        if (this.fjr != null) {
            this.fjn = new jat(this.fvt, null, SFPoint.ZERO, null, SFControlButton$Mode.Click, bcs2.Tm, bcs2.kCZ.atw);
            this.fjn.eB().a(true, this.fjr);
            this.c(this.fjn);
        } else {
            this.fjn = null;
        }
    }

    public void aBU() {
        this.fjk.aGf();
        this.fjl.aGf();
    }

    public final boolean aBV() {
        return this.fjx;
    }

    public final void g(boolean bl2, boolean bl3) {
        if (bl2 == this.fjx) {
            return;
        }
        this.fjx = bl2;
        if (this.Initialized) {
            this.gV(bl3);
        }
    }

    public final boolean e(hbe hbe2) {
        if (hbe2.k(this.Ou)) {
            return false;
        }
        this.Ou = hbe2;
        if (this.fjp != null) {
            this.fjp.D(this.Ou.h());
        }
        return true;
    }

    public final fkr aBW() {
        return this.fjj;
    }

    public final void h(boolean bl2, boolean bl3) {
        if (this.fjy == null) {
            assert (bl2);
            return;
        }
        this.fjy.a(bl2, bl3);
    }

    public final boolean aBX() {
        if (this.fjy == null) {
            return true;
        }
        return this.fjy.af();
    }

    public final float aBY() {
        return this.fjz;
    }

    public final boolean fx(float f2) {
        if (koz.E(f2, this.fjz)) {
            return false;
        }
        this.fjz = f2;
        this.aCd();
        return true;
    }

    public final boolean m(eqi eqi2) {
        if (eqi2 == null) {
            return false;
        }
        return eqi2 == this.dBW || eqi2 == this.fjk || eqi2 == this.fjl;
    }

    public final void aBZ() {
        this.cM().bAE.b(this, this.fvt.bsZ());
    }

    @Override
    public final void df() {
    }

    @Override
    public final void dg() {
    }

    @Override
    public final boolean a(alc alc2, boolean bl2) {
        assert (kax.bz(alc2));
        if (!bl2) {
            SFPoint sFPoint = this.cM().bAE.acC();
            this.x(sFPoint);
            zo zo2 = (zo)alc2;
            zo2.a(this);
        }
        return true;
    }

    @Override
    public final void dh() {
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.Initialized = true;
        this.d(true);
        this.gV(false);
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.g(true, false);
        this.d(false);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected SFColorRGBA J() {
        if (this.fjp != null && this.fjp.isInitialized()) {
            if (this.isFocusOwner()) {
                this.fjp.a(this.cM().kDH);
            } else {
                this.fjp.a(this.cM().kDG);
            }
        }
        return super.J();
    }

    @Override
    protected void aCa() {
        super.aCa();
        if (this.Ou != null) {
            SFRectangle sFRectangle = this.Se();
            sFRectangle = sFRectangle.newExpanded(-this.fjj.ggc.X, -this.fjj.ggc.Y);
            sFRectangle.H = 16;
            this.fjo.j(sFRectangle);
            sFRectangle = new SFRectangle(SFPoint.ZERO, sFRectangle.getSize());
            this.fjp.j(sFRectangle);
        }
        int n2 = this.getWidth();
        int n3 = 0;
        if (this.fjj.ggd != null) {
            n2 -= -this.fjj.ggd.X;
            n3 -= -this.fjj.ggd.Y;
        }
        if (this.fjA && this.dBW != null) {
            this.dBW.aI(n2 -= this.dBW.getWidth(), n3);
            n2 -= -this.fjj.gge;
        }
        if (this.fjA && this.fjk != null) {
            this.fjk.aI(n2 -= this.fjk.getWidth(), n3);
            n2 -= -this.fjj.gge;
        }
        if (this.fjA && this.fjm != null) {
            this.fjm.aI(n2 -= this.fjm.getWidth(), n3);
            n2 -= -this.fjj.gge;
        }
        if (this.fjA && this.fjn != null) {
            this.fjn.aI(n2 -= this.fjn.getWidth(), n3);
            n2 -= -this.fjj.gge;
        }
        if (this.fjA && this.fjl != null) {
            this.fjl.aI(n2 -= this.fjl.getWidth(), n3);
            n2 -= -this.fjj.gge;
        }
    }

    /** override_ui (2026-10-22): the width left for the title text, between its left inset and the leftmost frame control
     *  (same arithmetic as the controls' placement above) */
    public final int dfTitleRoom() {
        int n2 = this.getWidth();
        if (this.fjj.ggd != null) n2 += this.fjj.ggd.X;
        if (this.fjA && this.dBW != null) n2 = n2 - this.dBW.getWidth() + this.fjj.gge;
        if (this.fjA && this.fjk != null) n2 = n2 - this.fjk.getWidth() + this.fjj.gge;
        if (this.fjA && this.fjm != null) n2 = n2 - this.fjm.getWidth() + this.fjj.gge;
        if (this.fjA && this.fjn != null) n2 = n2 - this.fjn.getWidth() + this.fjj.gge;
        if (this.fjA && this.fjl != null) n2 = n2 - this.fjl.getWidth() + this.fjj.gge;
        return n2 - (this.fjj.ggc != null ? this.fjj.ggc.X : 0) - 6;
    }

    /** override_ui (2026-10-22): put the close button (the action bar parks its frame controls itself, gU(false)) */
    public final void dfPlaceClose(int n2, int n3) {
        if (this.dBW != null) {
            this.dBW.aI(n2, n3);
        }
    }

    /** override_ui (2026-10-22): hide the frame's transparency control (the main menu bar is always opaque) */
    public final void dfHideOpacityControl() {
        if (this.fjl != null) {
            this.fjl.ht(true);
        }
    }

    public void gU(boolean bl2) {
        this.fjA = bl2;
    }

    public void aE(int n2, int n3) {
        if (this.fjk != null) {
            this.fjk.aI(n2, n3);
        }
    }

    public void aF(int n2, int n3) {
        if (this.fjk != null) {
            this.fjl.aI(n2, n3);
        }
    }

    @Override
    protected void cK() {
        assert (this.Initialized);
        if (this.dBW != null && this.dBW.aGp()) {
            LinkedList<az> linkedList = new LinkedList<az>();
            linkedList.add(new az(this.cM().dED, eab.eUX.h()));
            this.fvt.a(null, linkedList);
            return;
        }
        if (this.fjk != null && this.fjk.aGp()) {
            LinkedList<az> linkedList = new LinkedList<az>();
            linkedList.add(new az(this.cM().dED, eab.eUY.h()));
            this.fvt.a(null, linkedList);
            return;
        }
        if (this.fjn != null && this.fjn.aGp()) {
            LinkedList<az> linkedList = new LinkedList<az>();
            linkedList.add(new az(this.cM().dED, eab.eUZ.h()));
            this.fvt.a(null, linkedList);
            return;
        }
        if (this.fjl != null && this.fjl.aGp()) {
            LinkedList<az> linkedList = new LinkedList<az>();
            linkedList.add(new az(this.cM().dED, eab.eVa.h()));
            this.fvt.a(null, linkedList);
            return;
        }
        super.cK();
    }

    @Override
    protected void a(boolean bl2, eqi eqi2, int n2) {
        super.a(bl2, eqi2, n2);
        if (this.fjy != null) {
            this.fjy.b(bl2, eqi2);
        }
    }

    @Override
    protected boolean I() {
        if (!super.I()) {
            return false;
        }
        if (!this.cM().bAE.acD()) {
            eqi eqi2 = this.cM().bAE.acy();
            return eqi2 == this;
        }
        return true;
    }

    @Override
    protected void aCb() {
        if (this.cM().bAE.acD()) {
            this.cM().bAE.b(this, this.fvt.bsZ());
        }
    }

    @Override
    protected float aCc() {
        return this.cM().d(this.fjx, this.bCN()) * this.fjz;
    }

    protected void gV(boolean bl2) {
        assert (this.Initialized);
        boolean bl3 = this.cM().IY();
        if (this.fjx) {
            if (this.fjy != null) {
                this.fjy.a(bl3 || this.fjx, false);
                this.fjy.dispose();
                this.fjy = null;
            }
        } else {
            if (this.fjy == null) {
                this.fjy = this.cM().b(this);
            }
            this.fjy.a(bl3 || this.fjx, bl2);
        }
        if (this.fjk != null) {
            this.fjk.p(this.fjx);
        }
        this.L();
    }

    protected void aCd() {
        if (this.fjl != null) {
            this.fjl.U(this.fjz);
        }
        this.L();
    }

    private bcs cM() {
        return (bcs)this.fvt;
    }

    protected static final List a(yh[] yhArray) {
        return new ArrayList<yh>(Arrays.asList(yhArray));
    }

    protected static final List a(List list, yh ... yhArray) {
        for (yh yh2 : yhArray) {
            list.add(yh2);
        }
        return list;
    }

    private void d(boolean bl2) {
        this.cM().bAJ.sA().gO().a(bl2, this.fjv);
        this.cM().bAJ.sH().gO().a(bl2, this.fjw);
        this.cM().bAJ.sI().gO().a(bl2, this.fjw);
        this.cM().IW().a(bl2, this.fju);
    }

    static /* synthetic */ cdz a(egc egc2) {
        return egc2.fjl;
    }

    static /* synthetic */ boolean b(egc egc2) {
        return egc2.fjx;
    }

    static /* synthetic */ boolean c(egc egc2) {
        return egc2.Initialized;
    }

    static /* synthetic */ void d(egc egc2) {
        egc2.L();
    }
}

