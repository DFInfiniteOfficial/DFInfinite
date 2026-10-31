// override_ui (2026-10-21): copied from Source/java_1048debug/cnu.java - the content of the browser windows (frame
// background, scroll view cvv, browser view bux). Change for the resizable browser windows
// (Source/notes/ui_overhaul.md 6): after every layout (Gt, on each window resize) and whenever the scroll viewport
// changes size (scrollbars shown / hidden: esa.aHN), the browser view is fitted to the viewport (bux.dfFit), which
// sends the new viewport to the native browser. The jar computed the viewport size here and dropped it.
/*
 * Decompiled with CFR 0.152.
 */
import java.util.Set;
import spenefett.gui.framework.SFScrollMode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFDimension;
import spenefett.util.SFDirection1D;
import spenefett.util.SFGUID;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class cnu
extends lvr
implements fxf {
    private static final boolean dQf = false;
    private static final SFSize boY = new SFSize(4, 4);
    private static final SFSize VW = new SFSize(90, 28);
    private static final int dQg = 400;
    private final lpu dQh;
    private final cvv dQi;
    public final bux dQj;
    private final bua dQk;
    private final bua dQl;
    private final bua dQm;
    private final bua dQn;
    private final lxj cRR;
    private final att cIJ;
    private final String dQo;
    private final hcz dQp = new ihm(this);
    private final hcz dQq = new ihl(this);
    private final hcz dQr = new ihp(this);
    private final hcz dQs = new iho(this);
    private final fvj dQt = new ihr(this);
    private final kii bjK = new ihq(this);
    private final kii dQu = new iht(this);
    private final kii dQv = new ihs(this);
    private final kii dQw = new ihu(this);
    private boolean Initialized;
    private final hcz dfViewportChanged = new hcz() {
        public void w() {
            cnu.this.dfFit();
        }
    };

    public cnu(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, lpu lpu2, lxj lxj2, SFGUID sFGUID, String string2) {
        super(bcs2, string, sFPoint, sFSize, lpu2.cvK);
        lxj2.a(this);
        this.dQh = lpu2;
        this.cRR = lxj2;
        this.dQo = string2;
        this.cRR.fu(this.dQo);
        this.cIJ = new att((hnf)bcs2, (String)null, SFPoint.ZERO, sFSize, lpu2.iuw.cOD);
        this.cIJ.b(lpu2.iuw.cOE);
        this.c(this.cIJ);
        int n2 = cnu.boY.W;
        int n3 = cnu.boY.H;
        this.dQn = null;
        this.dQm = null;
        this.dQl = null;
        this.dQk = null;
        this.dQi = new cvv(this.fvt, (String)null, new SFPoint(n2, n3), SFSize.llm, this.dQh.Tq);
        this.c(this.dQi);
        n3 += this.dQi.getHeight();
        n3 += cnu.boY.H;
        this.dQj = new bux(bcs2, null, SFPoint.ZERO, new SFSize(398, 398), lpu2.lqJ, lxj2, sFGUID);
        this.dQi.akR().bPe().a(this.dQj);
    }

    public final void fu(String string) {
        this.cRR.fu(string);
        for (SFDimension sFDimension : SFDimension.values()) {
            this.dQi.akR().bPe().a(sFDimension, SFScrollMode.END, SFDirection1D.BACKWARD, 1);
        }
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.Initialized = true;
        this.d(true);
        this.dQi.akR().bPe().aHN().a(true, this.dfViewportChanged);
        this.Gt();
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.d(false);
        this.dQi.akR().bPe().aHN().a(false, this.dfViewportChanged);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected void cL() {
        assert (this.Initialized);
        super.cL();
        this.Gt();
    }

    @Override
    protected boolean ar(int n2) {
        return this.dQi.rm(n2);
    }

    @Override
    protected boolean a(int n2, boolean bl2, Set set) {
        if (super.a(n2, bl2, set)) {
            return true;
        }
        return this.dQj.b(n2, bl2, set);
    }

    @Override
    protected boolean bL(int n2) {
        return this.dQj.rl(n2);
    }

    @Override
    protected void H() {
        assert (this.Initialized);
        super.H();
        boolean bl2 = this.isFocusOwner();
        this.fvt.a(bl2, this.dQt);
        this.dQj.dK(bl2);
    }

    private boolean Gt() {
        this.cIJ.aJ(this.getWidth(), this.getHeight());
        int n2 = this.getHeight() - cnu.boY.H * 2;
        this.dQi.aJ(this.getWidth() - cnu.boY.W * 2, n2);
        int n3 = this.dQi.akR().bPe().aHM().W;
        int n4 = this.dQi.akR().bPe().aHM().H;
        if (n3 < 400) {
            n3 = 400;
        }
        this.dfFit();
        return true;
    }

    /** the browser view is at least the scroll viewport (bux.dfFit -> browserSetViewport) */
    private void dfFit() {
        if (!this.Initialized) {
            return;
        }
        this.dQj.dfFit(this.dQi.akR().bPe().aHM());
    }

    private bcs cM() {
        return (bcs)this.fvt;
    }

    private void d(boolean bl2) {
        this.a(bl2, this.bjK, 27, SFKeyModifier.SetOfNone);
    }

    @Override
    public void lY(int n2) {
        SFDirection1D sFDirection1D = n2 > 0 ? SFDirection1D.BACKWARD : SFDirection1D.FORWARD;
        int n3 = Math.abs(n2) * this.fvt.Of();
        this.dQi.akR().bPe().a(SFDimension.VERTICAL, SFScrollMode.LINE, sFDirection1D, n3);
    }

    static /* synthetic */ String a(cnu cnu2) {
        return cnu2.dQo;
    }

    static /* synthetic */ bcs b(cnu cnu2) {
        return cnu2.cM();
    }

    static /* synthetic */ lxj c(cnu cnu2) {
        return cnu2.cRR;
    }
}

