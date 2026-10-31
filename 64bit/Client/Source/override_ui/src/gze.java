// override_ui (2026-10-22, player report "Lee": a slot key does nothing while the cursor is out, only a click on the bar
// works): the jar's input router gze, unchanged except bmw(). In GUI mode (cursor shown, AcquisitionMode WinMsgQueue)
// a key reaches the action system only if it is bound to an action of the whitelist hPk (fti.gSU: window toggles, chat,
// zoom) or is one of the fixed scan codes hOT (F-keys, numpad); every other key goes to the GUI windows only - so the
// action bar's keys (row keys 1..0, a slot's own key Gui_Hotbar_Col_N_Row_M, Shift+1..0, set prev / next) were
// swallowed whenever the cursor was out, while a click on the slot still fired it. bmw() now also whitelists the action
// bar's actions (DfUiGuiModeKeys.actions()). Text input is unaffected: with a text field focused (cDK, Mixed mode) the
// whitelist is skipped as before (ym, c(ami)); the raw capture of the bind prompts (cDL) never reaches this path.
// Source/notes/ui_overhaul.md section 5i.
// 2026-10-23 (owner: a bound letter fired its action while typing in chat): "text field focused" is now cDK OR the GUI's
// live focus (DfTextFocus.active(), any focused text component), in c(ami) and ym(); and Mixed mode (typing with the cursor
// hidden) also switches off any extra DirectInput keyboard device, not only the first one. Source/notes/text_focus_keys.md.
// 2026-10-24 (hold to attack, combat_fluidity.md 9): every acquisition-mode change is reported to DfHoldAttack (a held
// left button only repeats in DirectInput = game mode, and only for the press made in that mode).
/*
 * Decompiled with CFR 0.152.
 */
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import spenefett.input.darkfall.SFInputRouterForDarkfall$AcquisitionMode;
import spenefett.input.darkfall.SFInputRouterForDarkfall$WindowState;
import spenefett.input.framework.action.SFModifierOfAction;
import spenefett.util.SFGUID;
import spenefett.util.SFPersistence;
import spenefett.util.SFPersistentStore$Direction;

public class gze
implements djv {
    protected static final hlf gJ = hlf.ioy;
    private static final int[] hOT = new int[]{59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 75, 76, 77, 79, 80, 81, 82, 87, 88, 100, 101, 102, 126, 141, 145, 146, 147, 149, 151, 153, 160, 161, 178, 183, 197, 219, 220, 221, 222, 223, 227, 229, 230, 231, 232, 233, 234, 235, 236, 237};
    private final kki fq;
    private final asp eBb;
    private final lzf hOU;
    private final gyt hOV = new gyt();
    private final ed fDQ;
    private final jls hOW;
    private final bld hOX;
    private final Set hOY = new HashSet();
    private final hcz hOZ = new bhv(this);
    private final hcz hPa = new bhj(this);
    private final aps hPb = new bhm(this);
    private final aps hPc = new bhg(this);
    private final aps hPd = new bhh(this);
    private final aps baI = new bhe(this);
    private final aps hPe = new bhf(this);
    private final fak hPf = new bhc(this);
    private final fak hPg = new bhd(this);
    private final hcz hPh = new fmp(this);
    private boolean Initialized;
    private boolean bBf;
    private boolean cDL;
    private boolean cDK;
    private boolean cDI;
    private SFInputRouterForDarkfall$WindowState eNy;
    private SFInputRouterForDarkfall$AcquisitionMode hPi;
    private final Set oG = EnumSet.noneOf(SFModifierOfAction.class);
    private boolean hPj;
    private Collection hPk;

    private static boolean yl(int n2) {
        for (int n3 : hOT) {
            if (n3 != n2) continue;
            return true;
        }
        return false;
    }

    public gze(dsu dsu2, asp asp2, kki kki2, ed ed2) {
        assert (kki2 != null);
        assert (asp2 != null);
        this.fq = kki2;
        this.eBb = asp2;
        this.fDQ = ed2;
        cxs cxs2 = new cxs(this.eBb.baK, fti.aWv());
        this.hOU = new lzf(cxs2);
        this.hOW = new jls(this.eBb.baK, this.hOU);
        this.hOW.jKf.a(true, this.fDQ.gM);
        this.hOX = new bld(dsu2, this.fq, this.fDQ.gN);
        this.bmv();
        this.k(true);
        this.fq.kyU.l(fwv.a(this.fq.kyT, bvd.cXH, this.eBb.baK, this.hOU.csw()));
        this.bmw();
        this.Initialized = true;
        this.a(SFPersistentStore$Direction.INPUT);
        this.Sl();
    }

    public final void cleanup() {
        assert (this.Initialized);
        this.k(false);
        this.a(SFPersistentStore$Direction.OUTPUT);
        this.hOX.dispose();
        this.Initialized = false;
    }

    public final void a(boolean bl2, boolean bl3, boolean bl4) {
        if (bl2 != this.bBf || bl3 != this.cDL || bl4 != this.cDK) {
            this.bBf = bl2;
            this.cDL = bl3;
            this.cDK = bl4;
            this.Sl();
        }
    }

    public final void kY(boolean bl2) {
        if (bl2 == this.cDI) {
            return;
        }
        this.cDI = bl2;
        this.bmp();
    }

    public final void a(SFInputRouterForDarkfall$WindowState sFInputRouterForDarkfall$WindowState) {
        if (sFInputRouterForDarkfall$WindowState == this.eNy) {
            return;
        }
        this.eNy = sFInputRouterForDarkfall$WindowState;
        this.bmq();
    }

    @Override
    public boolean persistentPersist(SFPersistence sFPersistence) {
        assert (this.Initialized);
        boolean bl2 = false;
        bl2 |= sFPersistence.persist("Bindings", this.hOU);
        bl2 |= sFPersistence.persist("Options", this.hOV);
        if (sFPersistence.isReading()) {
            for (fbs fbs2 : (Iterable<fbs>)(eoq.a(this.hOU.a((gq)null), fbs.class))) {
                this.fDQ.gN.a(true, fbs2, this.hPg);
            }
        }
        return bl2;
    }

    public final void finalize() {
        assert (!this.Initialized);
    }

    private void a(SFPersistentStore$Direction sFPersistentStore$Direction) {
        fbp.a(this, sFPersistentStore$Direction, this.bmo(), "InputPersistence", hip.icW);
    }

    private String bmo() {
        assert (this.Initialized);
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder.append("input_persistence.xml");
        return stringBuilder.toString();
    }

    private void Sl() {
        this.bmr();
    }

    private void bmp() {
        if (!this.cDI) {
            this.bmu();
        }
        this.bmr();
    }

    private void bmq() {
        this.bmr();
    }

    private void bmr() {
        SFInputRouterForDarkfall$AcquisitionMode sFInputRouterForDarkfall$AcquisitionMode = this.bms();
        this.a(sFInputRouterForDarkfall$AcquisitionMode);
    }

    private void a(SFInputRouterForDarkfall$AcquisitionMode sFInputRouterForDarkfall$AcquisitionMode) {
        if (sFInputRouterForDarkfall$AcquisitionMode == this.hPi) {
            return;
        }
        this.hPi = sFInputRouterForDarkfall$AcquisitionMode;
        DfHoldAttack.inputMode(sFInputRouterForDarkfall$AcquisitionMode == SFInputRouterForDarkfall$AcquisitionMode.DirectInput);   // hold to attack
        this.bmt();
    }

    private SFInputRouterForDarkfall$AcquisitionMode bms() {
        if (!this.cDI) {
            return SFInputRouterForDarkfall$AcquisitionMode.WinMsgQueue;
        }
        if (this.eNy == SFInputRouterForDarkfall$WindowState.Minimized) {
            return SFInputRouterForDarkfall$AcquisitionMode.WinMsgQueue;
        }
        if (this.cDL) {
            return SFInputRouterForDarkfall$AcquisitionMode.DirectInput;
        }
        if (this.bBf) {
            return SFInputRouterForDarkfall$AcquisitionMode.WinMsgQueue;
        }
        if (this.cDK) {
            return SFInputRouterForDarkfall$AcquisitionMode.Mixed;
        }
        return SFInputRouterForDarkfall$AcquisitionMode.DirectInput;
    }

    private void bmt() {
        switch (this.hPi) {
            case None: {
                this.eBb.baz.aWg();
                for (fsu fsu2 : (Iterable<fsu>)(this.eBb.bav)) {
                    fsu2.aWg();
                }
                break;
            }
            case DirectInput: {
                this.eBb.baz.aWg();
                for (fsu fsu3 : (Iterable<fsu>)(this.eBb.bav)) {
                    boolean bl2 = true;
                    fsu3.jd(bl2);
                }
                break;
            }
            case Mixed: {
                this.eBb.baz.jd(true);
                ljw ljw2 = this.eBb.baw;
                ljw2.aWg();
                for (fsu fsu4 : (Iterable<fsu>)(this.eBb.bav)) {
                    if (fsu4 == ljw2) continue;
                    if (gze.dfKeyboard(fsu4)) {     // [text focus] a second keyboard device would type into the game's actions
                        fsu4.aWg();
                        continue;
                    }
                    boolean bl3 = true;
                    fsu4.jd(bl3);
                }
                break;
            }
            case WinMsgQueue: {
                this.eBb.baz.jd(true);
                for (fsu fsu5 : (Iterable<fsu>)(this.eBb.bav)) {
                    fsu5.aWg();
                }
                break;
            }
            default: {
                assert (false) : this.hPi;
                break;
            }
        }
        this.hOW.reset();
        this.bmu();
    }

    private void bmu() {
        Set enumSet = new HashSet(this.oG);       // the jar: EnumSet.copyOf (the compile jar's enum has no type bound)
        this.oG.clear();
        block10: for (Object o : enumSet) {
            SFModifierOfAction sFModifierOfAction = (SFModifierOfAction)o;
            int n2;
            int n3;
            switch (sFModifierOfAction) {
                case LeftCtrl: {
                    n3 = 162;
                    n2 = 29;
                    break;
                }
                case RightCtrl: {
                    n3 = 163;
                    n2 = 157;
                    break;
                }
                case LeftAlt: {
                    n3 = 164;
                    n2 = 56;
                    break;
                }
                case RightAlt: {
                    n3 = 165;
                    n2 = 184;
                    break;
                }
                case LeftShift: {
                    n3 = 160;
                    n2 = 42;
                    break;
                }
                case RightShift: {
                    n3 = 161;
                    n2 = 54;
                    break;
                }
                case LeftWin: {
                    n3 = 91;
                    n2 = 219;
                    break;
                }
                case RightWin: {
                    n3 = 92;
                    n2 = 220;
                    break;
                }
                default: {
                    assert (false);
                    continue block10;
                }
            }
            this.b(n3, n2, false, false);
            this.a(sFModifierOfAction, false);
        }
    }

    private void bmv() {
        if (this.eBb.bax != null) {
            this.eBb.bax.c(this.hOV.blX().getValue(), this.hOV.blY().getValue());
            if (this.eBb.bax.bbl != null) {
                this.eBb.bax.bbl.m(this.hOV.blU().getValue());
            }
            if (this.eBb.bax.bbm != null) {
                this.eBb.bax.bbm.R(this.hOV.blW().getValue());
                this.eBb.bax.bbm.m(this.hOV.blV().getValue());
            }
        }
        if (this.eBb.bay != null) {
            if (this.eBb.bay.bbl != null) {
                this.eBb.bay.bbl.m(this.hOV.blZ().getValue());
            }
            if (this.eBb.bay.bbm != null) {
                this.eBb.bay.bbm.m(this.hOV.bma().getValue());
            }
            if (this.eBb.bay.bbn != null) {
                this.eBb.bay.bbn.m(this.hOV.bmb().getValue());
            }
        }
    }

    private boolean c(ami ami2) {
        switch (ami2.aIJ) {
            case 513: {
                if (this.bBf) {
                    return false;
                }
                return this.a(this.eBb.bax.cKM, true);
            }
            case 515: {
                if (this.bBf) {
                    return false;
                }
                return this.a(this.eBb.bax.cKM, true);
            }
            case 514: {
                if (this.bBf) {
                    return false;
                }
                return this.a(this.eBb.bax.cKM, false);
            }
            case 516: {
                return this.a(this.eBb.bax.cKN, true);
            }
            case 518: {
                return this.a(this.eBb.bax.cKN, true);
            }
            case 517: {
                return this.a(this.eBb.bax.cKN, false);
            }
            case 519: {
                return this.a(this.eBb.bax.cKO, true);
            }
            case 520: {
                return this.a(this.eBb.bax.cKO, false);
            }
            case 523: {
                return this.A(ami2.WParam, true);
            }
            case 524: {
                return this.A(ami2.WParam, false);
            }
            case 525: {
                return this.A(ami2.WParam, true);
            }
            case 256: 
            case 260: {
                boolean bl2;
                int n2 = ami2.WParam;
                boolean bl3 = (ami2.LParam & 0x1000000) != 0;
                int n3 = ami2.LParam & 0xFFFF;
                assert (kax.Gm(n3));
                int n4 = (ami2.LParam & 0xFF0000) >> 16;
                boolean bl4 = bl2 = (ami2.LParam & 0x40000000) != 0;
                if (this.a(n2, n4, bl3, true)) {
                    return true;
                }
                if (this.dfText()) {             // text focus: keys belong to the text field (DfTextFocus)
                    return false;
                }
                return this.a(n4, bl3, true, bl2);
            }
            case 257: 
            case 261: {
                int n5 = ami2.WParam;
                boolean bl5 = (ami2.LParam & 0x1000000) != 0;
                int n6 = (ami2.LParam & 0xFF0000) >> 16;
                if (this.a(n5, n6, bl5, false)) {
                    return true;
                }
                if (this.dfText()) {             // text focus: keys belong to the text field (DfTextFocus)
                    return false;
                }
                return this.a(n6, bl5, false, false);
            }
            case 258: {
                assert (kax.bz(ami2));
                break;
            }
            case 522: {
                assert (kax.bz(ami2));
                break;
            }
        }
        return false;
    }

    private boolean A(int n2, boolean bl2) {
        jea jea2;
        switch (n2 >> 16) {
            case 1: {
                jea2 = this.eBb.bax.cKP;
                break;
            }
            case 2: {
                jea2 = this.eBb.bax.cKQ;
                break;
            }
            default: {
                return false;
            }
        }
        return this.a(jea2, bl2);
    }

    private boolean a(int n2, int n3, boolean bl2, boolean bl3) {
        switch (n2) {
            case 16: {
                this.a(160, 42, false, bl3);
                this.a(161, 54, false, bl3);
                return true;
            }
            case 17: {
                this.a(162, 29, false, bl3);
                this.a(163, 157, false, bl3);
                return true;
            }
            case 18: {
                this.a(164, 56, false, bl3);
                this.a(165, 184, false, bl3);
                return true;
            }
        }
        SFModifierOfAction sFModifierOfAction = SFModifierOfAction.fromVirtualKey(n2);
        if (sFModifierOfAction == null) {
            return false;
        }
        if (bl3 != this.oG.contains((Object)sFModifierOfAction)) {
            this.a(this.oG, (Object)sFModifierOfAction, bl3);
            this.a(sFModifierOfAction, bl3);
            this.b(n2, n3, bl2, bl3);
        }
        return true;
    }

    private void b(int n2, int n3, boolean bl2, boolean bl3) {
        ami ami2 = new ami(bl3 ? 256 : 257, n2, n3 << 16 | (bl2 ? 0x1000000 : 0), 0, 0);
        this.fq.kyU.l(idy.a(this.fq.kyT, bvd.cXH, ami2));
    }

    private boolean a(int n2, boolean bl2, boolean bl3, boolean bl4) {
        if (bl2) {
            n2 += 128;
        }
        if (!this.ym(n2)) {
            return false;
        }
        avj avj2 = this.yn(n2);
        if (avj2 == null) {
            return false;
        }
        if (bl4) {
            return true;
        }
        this.a(avj2, bl3);
        return true;
    }

    private void a(Set set, Object object, boolean bl2) {
        if (bl2) {
            set.add(object);
        } else {
            set.remove(object);
        }
    }

    private boolean a(avj avj2, boolean bl2) {
        if (avj2 == null) {
            return false;
        }
        this.hOW.baI.l(new fef(avj2, bl2));
        return true;
    }

    private boolean ym(int n2) {
        if (!this.dfText()) {
            // x64 release compatibility (was rebuild64/tools/java_compat/gze.java): GUI mode otherwise excludes a_Jump.
            // Reuse the actual rebound key/modifiers and original action/timer path.
            if (DfUiDowned.active) {
                lmh releaseBinding = this.hOU.e(fti.gTi);
                if (releaseBinding != null && this.a(n2, releaseBinding)) return true;
            }
            for (lmh lmh2 : (Iterable<lmh>)(this.hPk)) {
                if (!this.a(n2, lmh2)) continue;
                return true;
            }
        }
        return gze.yl(n2);
    }

    /**
     * [text focus 2026-10-23] a text field has the keyboard: the router's flag (cDK, from the GUI by message) OR the GUI's live
     * focus (DfTextFocus) - the flag alone let a bound letter (e.g. T) fire its action while typing in the chat box.
     */
    private boolean dfText() {
        return this.cDK || DfTextFocus.active();
    }

    /** [text focus] a DirectInput keyboard (HID usage page 1 / usage 6, or device type 19) - in Mixed mode only the mouse may stay */
    private static boolean dfKeyboard(fsu fsu2) {
        return fsu2.gRk == 19 || fsu2.UsagePage == 1 && fsu2.Usage == 6;
    }

    private boolean a(int n2, lmh lmh2) {
        if (!(lmh2.lnA instanceof ox)) {
            return false;
        }
        ox ox2 = (ox)lmh2.lnA;
        if (n2 != ox2.lb) {
            return false;
        }
        return this.oG.containsAll(lmh2.oG);
    }

    private void a(SFModifierOfAction sFModifierOfAction, boolean bl2) {
        avj avj2 = this.yn(sFModifierOfAction.ScanCode);
        if (avj2 == null) {
            return;
        }
        this.hOW.baI.l(new fef(avj2, bl2));
    }

    private avj yn(int n2) {
        return (avj)this.eBb.baw.llU.get(new Integer(n2));
    }

    private void g(iya iya2) {
        if (this.hPj) {
            return;
        }
        for (SFGUID sFGUID : (Iterable<SFGUID>)(this.hOY)) {
            this.fq.kyU.l(jyd.a(this.fq.kyT, sFGUID, iya2));
        }
    }

    private void bmw() {
        ArrayList<lmh> arrayList = new ArrayList<lmh>();
        for (cef cef2 : (Iterable<cef>)(DfUiGuiModeKeys.actions())) {   // was fti.gSU only (see the header)
            lmh lmh2 = this.hOU.e(cef2);
            if (lmh2 == null) continue;
            arrayList.add(lmh2);
        }
        this.hPk = arrayList;
    }

    private void bmx() {
        this.fq.kyU.l(inc.n(this.fq.kyT, bvd.cXH));
        this.bmu();
        this.hOW.reset();
    }

    private void k(boolean bl2) {
        this.eBb.b(bl2, this.baI);
        this.eBb.c(bl2, this.hPe);
        this.eBb.Dp().a(bl2, this.hPh);
        this.hOV.gO().a(bl2, this.hOZ);
        this.hOU.gO().a(bl2, this.hPa);
        this.fDQ.gN.a(bl2, fti.gTc, this.hPf);
        this.fq.dIH.a(bl2, egr.class, this.hPb);
        this.fq.dIH.a(bl2, dku.class, this.hPc);
        this.fq.dIH.a(bl2, hea.class, this.hPd);
    }

    static /* synthetic */ void a(gze gze2) {
        gze2.bmv();
    }

    static /* synthetic */ gyt b(gze gze2) {
        return gze2.hOV;
    }

    static /* synthetic */ void a(gze gze2, iya iya2) {
        gze2.g(iya2);
    }

    static /* synthetic */ lzf c(gze gze2) {
        return gze2.hOU;
    }

    static /* synthetic */ void d(gze gze2) {
        gze2.bmw();
    }

    static /* synthetic */ Set e(gze gze2) {
        return gze2.hOY;
    }

    static /* synthetic */ kki f(gze gze2) {
        return gze2.fq;
    }

    static /* synthetic */ boolean a(gze gze2, boolean bl2) {
        gze2.hPj = bl2;
        return gze2.hPj;
    }

    static /* synthetic */ asp g(gze gze2) {
        return gze2.eBb;
    }

    static /* synthetic */ fak h(gze gze2) {
        return gze2.hPg;
    }

    static /* synthetic */ ed i(gze gze2) {
        return gze2.fDQ;
    }

    static /* synthetic */ boolean j(gze gze2) {
        return gze2.cDL;
    }

    static /* synthetic */ jls k(gze gze2) {
        return gze2.hOW;
    }

    static /* synthetic */ boolean a(gze gze2, ami ami2) {
        return gze2.c(ami2);
    }

    static /* synthetic */ void l(gze gze2) {
        gze2.bmx();
    }
}

