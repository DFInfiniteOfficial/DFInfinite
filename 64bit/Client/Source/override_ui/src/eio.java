// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: eio = SFComponentInventory, the item area of every inventory
// window (backpack, bank, loot, containers). Source: Research/Decompiles/java_merged/eio.java (CFR 0.152). Changes:
//  - LIVE: the initialized item areas (A / B), for shift+click quick-move, Loot all and the bank tools window (DfUiQuick, DfUiBank);
//  - NO(): with a search on, the personal bank shows only the matching items of the shown tab - DfUiBank.shows;
//  - c(clk): an item's position comes from the tab's tidy layout when there is one (DfUiBank.place);
//  - dfRefresh / dfWidgets / dfMove: rebuild the item widgets, list them, place one (no game behaviour changed).
/*
 * Decompiled with CFR 0.152.
 */
import java.util.ArrayList;
import java.util.Collection;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.IPersistable;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class eio
extends ids
implements ajy,
djv,
lab {
    public static final java.util.List LIVE = new ArrayList();   // [bank tabs] initialized item areas
    private static final int fnk = 2000;
    private static final ezf fnl = new ezf(2000);
    public final eis fhC;
    private final auq fnm;
    private final hdz fnn;
    private final double fno = 1.0;
    private final hcz fnp = new geh(this);
    private final kii fnq = new ggk(this);
    private final hcz fnr = new ggf(this);
    private boolean Initialized;
    private boolean fns;
    private eis fnt;
    private fzj fnu;
    private SFPoint fnv;

    public eio(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, bsp bsp2, eis eis2, SFPoint sFPoint2) {
        super(bcs2, string, sFPoint, sFSize, bsp2);
        assert (eis2 != null);
        this.fhC = eis2;
        this.fnn = this.aDg();
        this.fnm = this.u(sFPoint2);
        this.fns = false;
    }

    public final eis aBg() {
        return this.fhC;
    }

    public final boolean c(clk clk2, SFPoint sFPoint) {
        assert (clk2 != null);
        assert (sFPoint != null);
        return this.a(clk2, sFPoint);
    }

    public final boolean a(fzj fzj2, boolean bl2, boolean bl3) {
        return this.a(fzj2, bl2, bl3, -1);
    }

    @Override
    public final void a(clk clk2, int n2, int n3, SFPoint sFPoint) {
        this.a(clk2, n2, n3, sFPoint, -1);
    }

    @Override
    public final boolean persistentPersist(SFPersistence sFPersistence) {
        assert (this.Initialized);
        return this.a(sFPersistence);
    }

    @Override
    public boolean a(eqi eqi2) {
        assert (this.Initialized);
        if (eqi2 instanceof fzj) {
            return true;
        }
        return eqi2 instanceof goa;
    }

    @Override
    public void qH() {
    }

    @Override
    public void qI() {
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.d(true);
        this.Initialized = true;
        if (this.fnm != null) {
            this.aFV().c(this.fnm);
            egc egc2 = (egc)this.aFV();
            iri iri2 = egc2.aBW().ggb.iWk.Tl;
            SFSize sFSize = new SFSize(iri2.bIu(), iri2.bIv());
            this.fnm.b(sFSize, 0.0f);
        }
        this.eu(false);
        if (!LIVE.contains(this)) LIVE.add(this);   // [bank tabs]
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        LIVE.remove(this);   // [bank tabs]
        this.d(false);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected void a(boolean bl2, eqi eqi2, int n2) {
        super.a(bl2, eqi2, n2);
    }

    @Override
    public String toString() {
        return null;
    }

    @Override
    protected void G() {
        assert (this.Initialized);
        this.fnu = null;
        SFPoint sFPoint = this.aFW();
        fzj fzj2 = (fzj)this.a(sFPoint, fzj.class);
        if (this.isFocusOwner()) {
            if (fzj2 == this.ym()) {
                this.fnu = fzj2;
                this.fnv = sFPoint;
            }
        } else {
            this.aGt();
        }
        super.G();
        this.i(fzj2);
        if (this.fhC.aDn() && this.fnn.isStarted()) {
            this.fnn.stop();
        }
    }

    @Override
    protected void cJ() {
        assert (this.Initialized);
        if (this.fhC.aDn() && !this.fvt.btn() && this.fnu != null && this.fnv.equals(this.aFW()) && this.fnu.agc().zv()) {
            this.fnn.aM(1.0);
        }
        super.cJ();
    }

    @Override
    protected void H() {
        assert (this.Initialized);
        super.H();
        if (!this.isFocusOwner()) {
            this.i((eqi)null);
        }
        if (this.fhC.aDn() && this.fnn.isStarted()) {
            this.fnn.stop();
        }
    }

    protected boolean a(SFPersistence sFPersistence) {
        return this.g(sFPersistence);
    }

    protected boolean g(SFPersistence sFPersistence) {
        Collection collection = eoq.a(this.yk(), fzj.class);
        for (Object dfO : collection) {   // [bank tabs] CFR generics: cast per element
            fzj fzj2 = (fzj)dfO;
            Object object;
            glt glt2 = fzj2.fgo.aDk();
            if (glt2.aqX()) {
                if (!sFPersistence.isReading() || !this.a((eqi)fzj2, (SFRectangle)(object = fzj2.aZs()), this.Se(), 0.0f)) continue;
                dkh.c(4, "SFComponentInventory", "onPersistItemPositions(): moveChildWithinRectangle returned true");
                continue;
            }
            if (fzj2.abG()) {
                fzj2.bp();
            }
            object = fzj2.aFX();
            fnl.put(fzj2.aZr(), object);
            String string = "item_" + glt2.aqY();
            object = (SFPoint)sFPersistence.persist(string, (IPersistable)object, SFPoint.Persistor);
            fzj2.x((SFPoint)object);
            if (!sFPersistence.isReading()) continue;
            SFRectangle sFRectangle = fzj2.aZs();
            this.a((eqi)fzj2, sFRectangle, this.Se(), 0.0f);
        }
        return sFPersistence.isReading();
    }

    protected boolean a(clk clk2, SFPoint sFPoint) {
        assert (clk2 != null);
        assert (sFPoint != null);
        fzj fzj2 = this.j(clk2);
        if (fzj2 == null) {
            return false;
        }
        fzj2.x(sFPoint);
        this.a((eqi)fzj2, 0.0f);
        return true;
    }

    protected boolean a(fzj fzj2, boolean bl2, boolean bl3, int n2) {
        alc alc2 = this.cM().bAE.acA();
        if (bl3 && !bl2) {
            fzj2.a(this, this.cM().aFW(), eab.eOL, true);
            return false;
        }
        if (alc2 == this) {
            if (!bl2) {
                fzj2.b(this);
                this.a((hgi)fzj2);
                if (n2 != fzj2.aZr().WS()) {
                    this.cN().a(fzj2.aZr(), this, fzj2.aFX(), n2);
                }
            }
        } else if (alc2 instanceof eio) {
            eis eis2 = ((eio)alc2).fhC;
            if (!fzj2.aZr().agc().a(eis2, this.fhC, false)) {
                return false;
            }
            if (!bl2) {
                fzj2.b(this);
                this.cN().a(fzj2.aZr(), this, fzj2.aFX(), n2);
                this.fvt.JP.a(this.fnp);
            }
        } else {
            if (alc2 instanceof lto) {
                return false;
            }
            assert (false);
            return false;
        }
        return true;
    }

    private boolean a(hgi hgi2) {
        assert (this.Initialized);
        SFRectangle sFRectangle = hgi2.hWb.kV();
        SFRectangle sFRectangle2 = hgi2.hWb.kW();
        sFRectangle2.X -= sFRectangle.X;
        sFRectangle2.Y -= sFRectangle.Y;
        sFRectangle2 = this.a((eqi)hgi2, sFRectangle2);
        SFSize sFSize = this.Se().calculateOffsetToFit(sFRectangle2);
        if (sFSize.W == 0 && sFSize.H == 0) {
            return false;
        }
        hgi2.b(sFSize, this.fvt.bta());
        return true;
    }

    protected SFPoint c(clk clk2) {
        SFPoint dfAt = DfUiBank.place(this, clk2);   // [bank tabs] the sorted layout of the tab
        if (dfAt != null) {
            return dfAt;
        }
        SFPoint sFPoint = (SFPoint)fnl.get(clk2);
        if (sFPoint != null) {
            return sFPoint;
        }
        SFSize sFSize = clk2.agc().kS().ang;
        return new SFPoint((int)(Math.random() * (double)(this.getWidth() - sFSize.W)), (int)(Math.random() * (double)(this.getHeight() - sFSize.H)));
    }

    protected void NN() {
        this.eu(this.fns);
        this.fns = true;
        if (this.cM().bAE.acF() && this.cM().bAE.acA() == this) {
            assert (false);
            this.cM().bAE.acx();
        }
    }

    protected Collection NO() {
        return DfUiBank.shows(this, this.fhC.arS());   // [bank tabs] the search filter of the bank
    }

    /** [bank tabs] rebuild the item widgets (after a tab switch / a new tab map) */
    public final void dfRefresh() {
        if (this.Initialized) {
            this.eu(false);
        }
    }

    /** [bank tabs] the item widgets shown now (fzj) */
    public final Collection dfWidgets() {
        return eoq.a(this.yk(), fzj.class);
    }

    /** [bank tabs] puts the widget of an item at a point (as a drop inside the window does) */
    public final boolean dfMove(clk clk2, SFPoint sFPoint) {
        return this.Initialized && this.a(clk2, sFPoint);
    }

    public final boolean dfInitialized() {
        return this.Initialized;
    }

    protected void a(clk clk2, int n2, int n3, SFPoint sFPoint, int n4) {
        this.cN().a(clk2, n2, this, n3, sFPoint, n4);
    }

    protected fzj i(clk clk2) {
        SFPoint sFPoint = this.c(clk2);
        fzj fzj2 = new fzj(this.cM(), null, sFPoint, null, clk2, clk2.agc(), false, true, true, false);
        this.c(fzj2);
        return fzj2;
    }

    protected void a(fzj fzj2) {
        fzj2.remove();
    }

    protected final fzj j(clk clk2) {
        assert (clk2 != null);
        for (Object dfO : eoq.a(this.yk(), fzj.class)) {   // [bank tabs] CFR generics: cast per element
            fzj fzj2 = (fzj)dfO;
            if (!fzj2.aZr().n(clk2)) continue;
            return fzj2;
        }
        return null;
    }

    protected final bcs cM() {
        return (bcs)this.fvt;
    }

    protected final amh cN() {
        return this.cM().cN();
    }

    protected void eu(boolean bl2) {
        assert (this.Initialized);
        ArrayList arrayList = new ArrayList(eoq.a(this.yk(), fzj.class));
        for (Object object : eoq.a(this.NO(), clk.class)) {
            if (!((lqj)object).isConstructed()) continue;
            fzj fzj2 = null;
            for (int i2 = 0; i2 < arrayList.size(); ++i2) {
                fzj fzj3 = (fzj)arrayList.get(i2);
                if (fzj3 == null || !((lqj)object).n(fzj3.aZr())) continue;
                fzj2 = fzj3;
                fzj3 = null;
                arrayList.set(i2, null);
                break;
            }
            if (fzj2 != null) continue;
            fzj fzj4 = this.i((clk)object);
            if (bl2) {
                this.fvt.d(fzj4, this.cM().byg.kcu);
            }
            this.a((eqi)fzj4, bl2 ? (float)this.fvt.bta() : 0.0f);
        }
        for (int i3 = 0; i3 < arrayList.size(); ++i3) {
            Object object;
            object = (fzj)arrayList.get(i3);
            if (object == null) continue;
            this.a((fzj)object);
            arrayList.set(i3, null);
        }
        if (this.fnm != null) {
            this.fnm.K(0.0f, this.fhC.fQ());
            this.fnm.aP(this.fhC.aDz());
            this.fnm.bN(this.fhC.aDz() > this.fhC.fQ());
        }
    }

    private void aDf() {
        if (this.fvt.btm()) {
            return;
        }
        eqi eqi2 = this.ym();
        if (eqi2 instanceof fzj) {
            fzj fzj2 = (fzj)eqi2;
            fzj2.aZt();
        }
    }

    private hdz aDg() {
        if (!this.fhC.aDn()) {
            return null;
        }
        return new hdz(this.cN().cvq, false);
    }

    private auq u(SFPoint sFPoint) {
        if (sFPoint == null) {
            return null;
        }
        auq auq2 = new auq(this.cM(), (String)null, sFPoint, this.cM().byg.kcS, this.cM().byo, 0.0f, 0.0f, 0.0f, eab.eRh);
        return auq2;
    }

    private void d(boolean bl2) {
        this.fhC.aDr().a(bl2, this.fnp);
        if (this.fhC.aDn()) {
            this.a(bl2, this.fnq, 8, SFKeyModifier.SetOfNone);
            this.fnn.bpa().a(bl2, this.fnr);
        }
    }

    static /* synthetic */ boolean a(eio eio2) {
        return eio2.Initialized;
    }

    static /* synthetic */ hcz b(eio eio2) {
        return eio2.fnp;
    }

    static /* synthetic */ void c(eio eio2) {
        eio2.aDf();
    }
}

