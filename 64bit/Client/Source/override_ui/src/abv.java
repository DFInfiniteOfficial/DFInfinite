// override_ui (2026-10-21): copied from Source/java_1048debug/abv.java; the browser window (JOURNAL, CLANS, HELP, BOARDS)
// is a DfUiBrowserWindow (corner resize grip, live viewport, own size persisted) with the limits 480x400 .. 1304x1064
// instead of the jar's kcc.kbd / kbc (250x64 .. 1200x1200). Source/notes/ui_overhaul.md section 6.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class abv
extends eqn {
    private final his aep;
    private final cnq aeq;
    private final kjb aer = new kjb(this);
    private final hcz aes = new bmp(this);
    private final hcz aet = new bmr(this);

    private void rW() {
        this.aB(this.Ud.cN().aHE.ceH().getValue());
    }

    private void aB(boolean bl2) {
        if (this.aeq.isOpen() == bl2) {
            return;
        }
        this.aeq.setOpen(bl2);
        assert (this.aeq.isOpen() == bl2);
        if (bl2) {
            this.aeq.fu(this.aep.dQo);
        }
    }

    public abv(bcs bcs2, his his2) {
        super(bcs2, his2.bup, his2.buq, 284, his2.buw);
        this.aep = his2;
        this.aeq = new cnq(bcs2);
        this.rW();
        this.aD(true);
    }

    @Override
    protected egc jT() {
        this.aB(true);
        fkr fkr2 = this.Ud.byJ;
        SFSize sFSize = this.aep.bus;
        SFPoint sFPoint = this.Ud.e(this.aep.bur, sFSize);
        egc egc2 = new DfUiBrowserWindow(this.Ud, (String)null, sFPoint, sFSize, fkr2, new et(DfUiBrowserWindow.MIN, DfUiBrowserWindow.MAX), new kfn(this.aep.but), new coz(this.aer), new pi(true), new kwl(this.hasAttribute(256)));
        egc2.bWA().a(true, this.aes);
        cnu cnu2 = new cnu(this.Ud, null, SFPoint.ZERO, this.aep.bus.i(fkr2.ggb.iWk.Tl.bIy()), this.Ud.bzl, this.aeq, this.aeq.Fd(), this.aep.dQo);
        egc2.y(cnu2);
        return egc2;
    }

    @Override
    protected void aC(boolean bl2) {
        if (!bl2) {
            this.aGP().bWA().a(false, this.aes);
        }
        super.aC(bl2);
        if (!bl2) {
            this.rW();
        }
    }

    @Override
    protected void ah() {
        if (this.aeq.isOpen()) {
            this.aeq.setOpen(false);
        }
        assert (!this.aeq.isOpen());
        this.aD(false);
        super.ah();
    }

    private final void rX() {
        egc egc2 = this.aGP();
        cnu cnu2 = (cnu)egc2.bTL();
        bux bux2 = cnu2.dQj;
        boolean bl2 = egc2.abX();
        bux2.dJ(bl2);
    }

    private void aD(boolean bl2) {
        this.Ud.cN().aHE.ceH().gO().a(bl2, this.aet);
    }

    static /* synthetic */ void a(abv abv2) {
        abv2.rX();
    }

    static /* synthetic */ void b(abv abv2) {
        abv2.rW();
    }
}

