// override_ui: copied from Source/java_1048debug/jhk.java (SFGamelogicActionHandler) 2026-10-23; edits marked
// "sprint toggle": Shift (a_Sprint, a child of a_Move_Faster) toggles sprint on each press instead of sprinting while
// held; the release is ignored. A new character object (login / respawn) starts with sprint off.
// "parry hold / toggle" (2026-10-23, Source/notes/actionbar_pairs_parry.md): a_Parry (crm.dXm) asks DfUiBarParry whether
// to send the game's own parry start (4617 s_Parry, config 12) or stop (4618) - Hold = the original (press starts,
// release stops), Toggle = tap starts / tap stops; doTick drops a toggled parry the game has ended (death, state change,
// the client's s_Parry no longer active) and runs the action bar's parry slot (queued by lxf) through the same path.
// "hold to attack" (2026-10-24, Source/notes/combat_fluidity.md 9): the left mouse button (a_Trigger_Current_Item, crm.dWO)
// is noted in DfHoldAttack; while it stays held doTick re-sends the same press when the weapon's basic attack is IDLE and
// unblocked (the gate a click passes), and the release when a bow is at full draw (AWAITING_STOP_MESSAGE).
// "audit3 L2-05" (2026-10-27): doTick also runs the action bar's global polls (DfUiBarPolls: weapon chain, cast types,
// auto tool) once per tick - before, only non-empty hotbar slots ran them (lto.tick), so F at a node could be swallowed.
/*
 * Decompiled with CFR 0.152.
 */
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes;
import spenefett.input.gamelogic.SFGamelogicActionHandler$States;
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class jhk
extends esw
implements lct {
    public static final float jzJ = 0.001f;
    public static final float jzK = (float)Math.PI * 2;
    private double jzL = 0.0;
    private static final double jzM = 1.0;
    private SFGamelogicActionHandler$States jzN = SFGamelogicActionHandler$States.INACTIVE;
    private lxs jzO = null;
    private lit jzP = null;
    private icj jzQ = null;
    private maa jzR = null;
    private cge jzS = null;
    private kjn aEA = null;
    private hiv inL = null;
    private imb jzT = null;
    private SFGUID OB = null;
    private float jzU = 0.0f;
    private double huh = 0.0;
    private double hui = 0.0;
    private boolean jzV = false;
    private final int jzW = 50;
    private final List jzX = kvs.Il(10);
    private final dux dXA = hsj.bvF();
    private Map jzY = kvs.cgJ();
    private Map jzZ = kvs.cgJ();
    private List jAa = kvs.cgD();
    private Thread lFX = null;

    /** the live action handler (arena spectate drives its camera flags; DfUiSpectate) */
    static jhk dfLast;

    public jhk() {
        dfLast = this;
        this.jzO = new lxs(this);
        this.jzP = new lit();
        for (int i2 = 0; i2 < 50; ++i2) {
            this.jzX.add(new SFVector3(0.0f, 0.0f, 0.01f));
        }
    }

    public final SFGamelogicActionHandler$States bPU() {
        return this.jzN;
    }

    public final lit bPV() {
        return this.jzP;
    }

    public final maa bPW() {
        return this.jzR;
    }

    public void a(hiv hiv2) {
        this.inL = hiv2;
    }

    public final imb bPX() {
        return this.jzT;
    }

    public void mY(boolean bl2) {
        this.jzV = bl2;
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        this.bQb();
        this.dfParryTick();
        DfWeaponSkill.check(this.jzR == null ? null : this.jzR.dy(), false);   // drawn weapon after a load / teleport: select its skill
        this.dfHoldTick();
        DfUiBarPolls.tick(sFGameTime);          // [audit3 L2-05] weapon chain / cast types / auto tool, every tick (was per hotbar slot)
        this.jzO.af(sFGameTime);
        if (this.jzN == SFGamelogicActionHandler$States.GANKMODE && this.huh > 0.0 && sFGameTime.TotalTime > this.huh) {
            this.jzR.dy().aqJ().YF();
            this.huh = 0.0;
            this.hui = 0.0;
        }
    }

    public final void h(double d2, double d3) {
        assert (d2 > 0.0);
        assert (d3 > 0.0);
        this.a(SFGamelogicActionHandler$States.GANKMODE);
        this.jzP.a(SFCameraManager$CameraControllerTypes.GANKMODE);
        this.huh = d2;
        this.hui = d3;
        dkh.c(0, "SFGamelogicActionHandler", "enterGankMode() GankModeTimerTimeoutTime=" + this.huh);
        dkh.c(0, "SFGamelogicActionHandler", "enterGankMode() StopSuppressGankModeTapOutTime=" + this.hui);
        bxn bxn2 = this.jzR.dy().aqJ();
        bxn2.b(this.MessageDelegator.yx().TotalTime, this.hui, this.huh);
    }

    @Override
    public void initialize() {
        this.jzP = new lit();
        this.jzP.setGUID(bvd.cWX);
        this.jzP.a(this);
        this.MessageDelegator.a(this.jzP);
        this.jzR = new maa(this, this.jzP);
        this.jzR.setGUID(this.MessageDelegator.DT());
        this.MessageDelegator.a(this.jzR);
        if (hip.ikb) {
            this.jzQ = new icj();
            this.jzQ.setGUID(this.MessageDelegator.DT());
            this.MessageDelegator.a(this.jzQ);
        }
        this.jzS = new cge(this);
        this.jzS.setGUID(this.MessageDelegator.DT());
        this.MessageDelegator.a(this.jzS);
        this.aEA = (kjn)this.MessageDelegator;
        this.jzT = this.jzR.bPX();
        if (hip.bqA() && !hip.ieh) {
            this.jzT.iWc = true;
        }
    }

    public final void mZ(boolean bl2) {
        if (this.huh == 0.0 || this.hui == 0.0) {
            dkh.c(5, "SFGamelogicActionHandler", "leaveGankMode() GankModeTimer is not running.");
            return;
        }
        this.a(SFGamelogicActionHandler$States.NORMAL);
        if (bl2) {
            this.jzP.cmh();
        } else {
            this.jzP.cmi();
        }
        this.huh = 0.0;
        this.hui = 0.0;
        this.jzR.dy().aqJ().YF();
        dkh.c(0, "SFGamelogicActionHandler", "leaveGankMode() Removed gankmode timer and progressbar.");
    }

    public void bPY() {
        if (!hip.ieh) {
            return;
        }
        this.jzP.bPY();
        lgb lgb2 = this.aEA.cca();
        if (hip.bqA()) {
            this.jzP.aa(lgb2.lig, lgb2.epW);
        } else {
            this.jzP.aa(lgb2.lig, null);
        }
        len.c(lgb2.lif, this.jzP.bgT());
    }

    public void b(dll dll2) {
        this.OB = dll2.getGUID();
        this.jzR.a(dll2);
        if (hip.ikb) {
            this.jzQ.ar(this.OB);
        }
        this.a(SFGamelogicActionHandler$States.NORMAL);
    }

    public void c(dll dll2) {
        this.OB = dll2.getGUID();
        this.jzR.a(dll2);
        if (hip.ikb) {
            this.jzQ.ar(this.OB);
        }
        this.a(SFGamelogicActionHandler$States.NORMAL);
        lgb lgb2 = this.aEA.cca();
        if (hip.bqA()) {
            this.jzP.aa(lgb2.lig, lgb2.epW);
        } else {
            this.jzP.aa(lgb2.lig, null);
        }
        this.jzR.bPX().iVZ = false;
        this.jzT.aYJ[5] = false;
        this.jzT.iWd = false;   // sprint toggle: start walking/running, not sprinting
        DfUiBarParry.reset();   // parry toggle: a new character object has nothing raised
    }

    public final void bPZ() {
        this.a(SFGamelogicActionHandler$States.RESPAWNING);
    }

    public final void bQa() {
        this.a(SFGamelogicActionHandler$States.ZOONING);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        if (this.jzV) {
            return;
        }
        if (this.jzN == SFGamelogicActionHandler$States.INACTIVE) {
            return;
        }
        if (hip.ikb && this.jzQ.I(sFMessageBase)) {
            return;
        }
        switch (sFMessageBase.caC()) {
            case 2818: {
                lae lae2 = (lae)sFMessageBase;
                this.J(lae2.mL, lae2.kSO);
                break;
            }
            case 2817: {
                pw pw2 = (pw)sFMessageBase;
                this.v(pw2.mL, pw2.KQ);
                break;
            }
            case 2820: {
                this.bQd();
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public void receiveResponse(SFResponseBase sFResponseBase) {
        switch (sFResponseBase.azW()) {
            case 4869: {
                this.a((dap)sFResponseBase);
                break;
            }
            default: {
                super.receiveResponse(sFResponseBase);
            }
        }
    }

    private jei kS(SFGUID sFGUID) {
        kof kof2 = ((guv)this.MessageDelegator).bkz().br(sFGUID);
        if (kof2 == null) {
            return null;
        }
        if (kof2 instanceof bdf) {
            return ((bdf)kof2).getRotation();
        }
        return ((gcu)kof2).bu().getRotation();
    }

    private void na(boolean bl2) {
        if (this.jzT.Rotation.x != 0.0f || this.jzT.Rotation.y != 0.0f || this.jzT.Rotation.z != 0.0f) {
            Object object;
            SFVector3 sFVector3 = this.jzP.bgT().bPb();
            sFVector3.z = 0.0f;
            sFVector3.add(this.jzT.Rotation);
            SFVector2 sFVector2 = this.jzP.cml();
            sFVector3.x = izc.r(sFVector3.x, sFVector2.x, sFVector2.y);
            keb keb2 = this.jzR.LI();
            if (keb2.aYH() != 1) {
                this.jzP.X(new jei(sFVector3));
            } else if (ltp.cqN().bgQ() == 1) {
                this.jzP.X(new jei(sFVector3));
            } else if (ltp.cqN().bgQ() == 4 && this.jzP.b(SFCameraManager$CameraControllerTypes.GUNTANK_ALTERNATIVE_VIEW)) {
                this.jzP.X(new jei(sFVector3));
            }
            if (this.OB != null) {
                object = this.jzP.bgT();
                len.c(this.OB, (jei)object);
            }
            if (bl2) {
                this.jzT.Rotation = new SFVector3();
                return;
            }
            object = new SFVector3(0.0f, this.jzT.Rotation.y, 0.0f);
            this.jzU += this.jzT.Rotation.x;
            if (this.jzU <= 0.0f) {
                this.jzU = 0.001f;
            } else if (this.jzU >= (float)Math.PI * 2) {
                this.jzU = 6.2821856f;
            }
            gqz gqz2 = (gqz)this.MessageDelegator.br(bvd.cyr);
            assert (gqz2 != null);
            SFVector3 sFVector32 = new SFVector3(this.jzT.Rotation.x, this.jzT.Rotation.y, this.jzT.Rotation.z);
            this.a(this.OB, (SFVector3)object, sFVector32, gqz2.getRotation().bPb());
            this.jzT.Rotation = new SFVector3();
        }
    }

    private void a(dap dap2) {
        if (dap2.cKp == null) {
            dkh.c(5, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() ObjectGUIDs array is null.");
            return;
        }
        if (dap2.cKq == null) {
            dkh.c(5, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() OwnerObjectGUIDs array is null.");
            return;
        }
        if (dap2.ResourceTypes == null) {
            dkh.c(5, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() ResourceTypes array is null.");
            return;
        }
        if (dap2.ekL == null) {
            dkh.c(5, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() XMLFiles array is null.");
            return;
        }
        SFGUID[] sFGUIDArray = dap2.cKp;
        SFGUID[] sFGUIDArray2 = dap2.cKq;
        int[] nArray = dap2.ResourceTypes;
        String[] stringArray = dap2.ekL;
        assert (sFGUIDArray.length == sFGUIDArray2.length);
        assert (sFGUIDArray2.length == nArray.length);
        assert (nArray.length == stringArray.length);
        dkh.c(3, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() Printing GUIDContainmentResponse data:");
        dux dux2 = hsj.bvJ();
        StringBuilder stringBuilder = new StringBuilder();
        int n2 = sFGUIDArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            stringBuilder.append("[");
            stringBuilder.append(i2);
            stringBuilder.append("] ObjectGUID=");
            stringBuilder.append(sFGUIDArray[i2]);
            stringBuilder.append(" OwnerObjectGUID=");
            stringBuilder.append(sFGUIDArray2[i2]);
            stringBuilder.append(" ResourceType='");
            stringBuilder.append(dux2.getName(nArray[i2]));
            stringBuilder.append("' XMLFile='");
            stringBuilder.append(stringArray[i2]);
            stringBuilder.append("'\n");
            dkh.c(0, "", " " + stringBuilder.toString());
            stringBuilder.delete(0, stringBuilder.length());
        }
        dkh.c(0, "SFGamelogicActionHandler", "handleGUIDContainmentResponse() " + stringBuilder.toString());
    }

    public void h(fdk fdk2, boolean bl2) {
        if (DfUiSpectate.on && DfUiSpectate.blocks(fdk2.getType(), this.dXA.isDescendant(fdk2.getType(), crm.dWx)
                || this.dXA.isDescendant(fdk2.getType(), crm.dWy), bl2)) {
            return;                                    // arena spectate (DfUiSpectate): only camera flying / looking; F ends it
        }
        if (this.dXA.isDescendant(fdk2.getType(), crm.dWw)) {
            this.i(fdk2, bl2);
        } else if (this.dXA.isDescendant(fdk2.getType(), crm.dWx)) {
            this.j(fdk2, bl2);
        } else if (this.dXA.isDescendant(fdk2.getType(), crm.dWy)) {
            this.v(fdk2.getType(), fdk2.aNl());
        } else if (this.dXA.isDescendant(fdk2.getType(), crm.dWz)) {
            this.jzS.a(fdk2, bl2);
        } else {
            this.k(fdk2, bl2);
        }
    }

    private void v(int n2, float f2) {
        if (n2 == crm.dXd) {
            this.jzT.Rotation.y += f2;
        } else if (n2 == crm.dXe) {
            this.jzT.Rotation.x += f2;
        } else if (n2 != crm.dXf) {
            if (n2 == crm.dXg || n2 == crm.dXh) {
                this.jzT.Rotation.x = f2;
            } else if (n2 == crm.dXi || n2 == crm.dXj) {
                this.jzT.Rotation.y = f2;
            } else if (n2 == crm.dWG) {
                this.jzP.jW(f2);
                this.jzP.jX(-f2 / 1000.0f);
            } else {
                dkh.c(5, "SFGamelogicActionHandler", "checkAxisAction() Unhandled action provided: '" + this.dXA.getName(n2) + "' AxisValue=" + f2);
                assert (false);
            }
        }
    }

    /*
     * Enabled aggressive block sorting
     */
    private void J(int n2, boolean bl2) {
        fdk fdk2;
        block16: {
            fdk2 = this.Fd(n2);
            if (fdk2 == null) {
                dkh.c(5, "SFGamelogicActionHandler", "checkBooleanAction() No ActionListItem mapped to ActionType " + n2);
                return;
            }
            if (fdk2.aNq()) {
                if (fdk2.aNo() > 0.0) {
                    if (bl2) {
                        assert (fdk2.aNm());
                        if (this.jzO.LZ(n2)) {
                            return;
                        }
                        this.jzO.a(n2, fdk2.aNo(), fdk2.aNp());
                        break block16;
                    } else {
                        if (fdk2.aNp()) {
                            this.jzO.Mb(n2);
                        }
                        return;
                    }
                }
                if (!(fdk2.aNo() < 0.0)) {
                    dkh.c(5, "SFGamelogicActionHandler", "checkBooleanAction() Action '" + fdk2.getName() + "' has invalid timerlength.");
                    return;
                }
                if (bl2) {
                    this.jzO.a(n2, fdk2.aNo(), fdk2.aNp());
                    if (!fdk2.aNm()) {
                        return;
                    }
                } else {
                    this.jzO.Ma(n2);
                    if (!fdk2.aNn()) {
                        return;
                    }
                }
            } else if (!fdk2.aNm() || !fdk2.aNn()) {
                dkh.c(5, "SFGamelogicActionHandler", "checkBooleanAction() Action '" + fdk2.getName() + "' should be triggered on both action start and stop.");
                assert (false);
                return;
            }
        }
        this.h(fdk2, bl2);
    }

    private fdk Fd(int n2) {
        return (fdk)this.dXA.pi(n2);
    }

    private void i(fdk fdk2, boolean bl2) {
        int n2 = fdk2.getType();
        if (n2 == crm.dWA) {
            ibq ibq2 = (ibq)this.MessageDelegator.ef(2822);
            ibq2.i(this.GUID);
            ibq2.ey(true);
            ibq2.iIP = 3;
            ibq2.iIQ = false;
            ibq2.UG = null;
            this.MessageDelegator.a(ibq2);
        } else if (n2 == crm.dWB) {
            dkh.c(0, "SFGamelogicActionHandler", "triggerCoordinatorAction() Taking screenshot.");
            if (this.jzL + 1.0 > this.MessageDelegator.yx().TotalTime) {
                return;
            }
            this.jzL = this.MessageDelegator.yx().TotalTime;
            amn amn2 = new amn();
            amn2.y(SFGUID.DUMMY_GUID);
            amn2.i(SFGUID.DUMMY_GUID);
            amn2.setType(2);
            amn2.setPrefix("Darkfall_");
            amn2.setDirectory("");
            this.MessageDelegator.a(amn2);
        } else if (n2 == crm.dWC) {
            hng hng2 = (hng)this.MessageDelegator.a(12809, this.GUID, this.OB);
            hng2.iqZ = 1;
            this.MessageDelegator.w(hng2);
        } else if (n2 == crm.dWD) {
            hng hng3 = (hng)this.MessageDelegator.a(12809, this.GUID, this.OB);
            hng3.iqZ = 3;
            hng3.SkillType = arc.aRm;
            this.MessageDelegator.w(hng3);
        } else if (n2 == crm.dWE) {
            hng hng4 = (hng)this.MessageDelegator.a(12809, this.GUID, this.OB);
            hng4.iqZ = 2;
            this.MessageDelegator.w(hng4);
        } else if (n2 == crm.dWF) {
            hng hng5 = (hng)this.MessageDelegator.a(12809, this.GUID, this.OB);
            hng5.iqZ = 3;
            hng5.SkillType = arc.aSV;
            this.MessageDelegator.w(hng5);
        } else if (n2 == crm.dWH) {
            if (!hip.bqA()) {
                if (hip.acL.canPerformCameraHack()) {
                    this.jzP.a(fdk2);
                }
            } else {
                this.jzP.a(fdk2);
            }
        } else if (n2 == crm.dWI) {
            if (this.jzR.dy() == null) {
                return;
            }
            if (this.jzR.dy().cde().QL()) {
                boolean bl3 = this.jzP.b(SFCameraManager$CameraControllerTypes.GUNTANK);
                if (bl3) {
                    this.jzP.a(SFCameraManager$CameraControllerTypes.GUNTANK_ALTERNATIVE_VIEW);
                } else {
                    this.jzP.a(SFCameraManager$CameraControllerTypes.GUNTANK);
                }
                fth fth2 = (fth)this.jzR.dy().cde().QG();
                fth2.je(!bl3);
            } else if (this.bPW().LI().bYe() && !this.bPW().LI().QI()) {
                this.jzP.bnE();
            }
        } else if (n2 == crm.dWJ) {
            this.Fe(1);
        } else if (n2 == crm.dWL) {
            if (!hip.bqA()) {
                if (hip.acL.canPerformCameraHack()) {
                    this.jzT.iWc = !this.jzT.iWc;
                }
            } else {
                this.jzT.iWc = !this.jzT.iWc;
            }
        } else if (n2 == crm.dWM) {
            if (!hip.bqA()) {
                if (hip.acL.canPerformCameraHack()) {
                    if (this.jzP.cmk()) {
                        this.jzP.cmh();
                    } else {
                        this.jzP.cmi();
                    }
                }
            } else if (this.jzP.cmk()) {
                this.jzP.cmh();
            } else {
                this.jzP.cmi();
            }
        } else if (n2 == crm.dWN) {
            if (bl2) {
                if (this.jzR.LI().bYe()) {
                    this.Ff(arc.aQJ);
                } else {
                    this.Ff(arc.aQG);
                }
            }
        } else if (n2 == crm.dWO) {
            DfHoldAttack.button(bl2, this.dfNowMs());   // hold to attack: the player's own press / release
            if (bl2 && this.jzR != null) {
                DfWeaponSkill.check(this.jzR.dy(), true);   // the swing needs the drawn weapon's selected skill (DfWeaponSkill)
            }
            this.B(this.OB, bl2);
        } else if (n2 == crm.dWP) {
            if (bl2 && this.jzR.LI().bYe()) {
                this.Ff(arc.aQJ);
            }
        } else {
            dkh.c(5, "SFGamelogicActionHandler", "triggerCoordinatorAction() Unhandled action provided: '" + fdk2.getName() + "'");
        }
    }

    private void j(fdk fdk2, boolean bl2) {
        int n2;
        fcv fcv2 = this.dXA.f(fdk2);
        int n3 = fdk2.getType();
        int n4 = n2 = fcv2.getType();
        if (n3 == crm.dWZ || n3 == crm.dXa || n3 == crm.dXb || n3 == crm.dXc) {
            n4 = n3;
        }
        if (!fdk2.aNn() || !fdk2.aNm()) {
            lue lue2 = new lue(null);
            lue2.luF = n4;
            lue2.kSO = bl2;
            this.jAa.add(lue2);
        } else {
            this.jzY.put(n4, bl2);
        }
        this.bQb();
    }

    private void bQb() {
        if (this.jzT.iWh.v(this.MessageDelegator.yx().TotalTime)) {
            return;
        }
        if (this.jzT.iWg.aI(this.MessageDelegator.yx().TotalTime)) {
            return;
        }
        for (Object object : this.jAa) {
            this.K(((lue)object).luF, ((lue)object).kSO);
        }
        this.jAa.clear();
        for (Object object : this.jzY.keySet()) {
            Boolean bl2 = (Boolean)this.jzY.get(object);
            Boolean bl3 = (Boolean)this.jzZ.get(object);
            if (bl3 == null) {
                bl3 = Boolean.FALSE;
            }
            if (bl2.booleanValue() == bl3.booleanValue()) continue;
            this.K((Integer)object, bl2);
            this.jzZ.put(object, bl2);
        }
    }

    public void bQc() {
        for (Integer n2 : (Iterable<Integer>)(this.jzZ.keySet())) {
            if (!((Boolean)this.jzZ.get(n2)).booleanValue()) continue;
            this.K(n2, false);
        }
        this.jzZ.clear();
    }

    public void atJ() {
        for (Integer n2 : (Iterable<Integer>)(this.jzZ.keySet())) {
            if (!((Boolean)this.jzZ.get(n2)).booleanValue()) continue;
            this.K(n2, false);
        }
        this.jzZ.clear();
    }

    private void K(int n2, boolean bl2) {
        if (n2 == crm.dWR) {
            if (this.jzN == SFGamelogicActionHandler$States.RESTING && bl2) {
                this.bQf();
                return;
            }
            this.jzT.aYJ[0] = bl2;
            if (bl2) {
                this.jzT.c(0, this.MessageDelegator.yx().TotalTime);
            }
        } else if (n2 == crm.dWS) {
            if (this.jzN == SFGamelogicActionHandler$States.RESTING && bl2) {
                this.bQf();
                return;
            }
            this.jzT.aYJ[1] = bl2;
            if (bl2) {
                this.jzT.c(1, this.MessageDelegator.yx().TotalTime);
            }
            if (this.jzT.iWa && bl2) {
                this.jzT.iWa = false;
            }
        } else if (n2 == crm.dWT) {
            if (this.jzN == SFGamelogicActionHandler$States.RESTING && bl2) {
                this.bQf();
                return;
            }
            this.jzT.aYJ[2] = bl2;
            if (bl2) {
                this.jzT.c(2, this.MessageDelegator.yx().TotalTime);
            }
        } else if (n2 == crm.dWU) {
            if (this.jzN == SFGamelogicActionHandler$States.RESTING && bl2) {
                this.bQf();
                return;
            }
            this.jzT.aYJ[3] = bl2;
            if (bl2) {
                this.jzT.c(3, this.MessageDelegator.yx().TotalTime);
            }
        } else if (n2 == crm.dWV) {
            if (this.jzT.iVZ && bl2) {
                this.jzT.iVZ = false;
                this.jzT.aYJ[5] = false;
            }
            if (this.bQe()) {
                this.jzT.aYJ[4] = bl2;
                if (bl2 && this.jzR.dy().cdd().LI().bXX()) {
                    this.jzT.c(4, this.MessageDelegator.yx().TotalTime);
                }
            } else if (this.jzN == SFGamelogicActionHandler$States.GANKMODE) {
                if (bl2 && this.hui > 0.0 && this.MessageDelegator.yx().TotalTime >= this.hui) {
                    ((cgk)this.aEA).KI();
                    this.jzR.dy().aqJ().YF();
                    this.huh = 0.0;
                    this.hui = 0.0;
                }
            } else if (this.jzN == SFGamelogicActionHandler$States.RESTING && bl2) {
                this.bQf();
            }
        } else if (n2 == crm.dWW) {
            this.jzT.aYJ[5] = bl2;
        } else if (n2 == crm.dWX) {
            if (bl2) {
                this.jzT.iWd = !this.jzT.iWd;   // sprint toggle: each press flips sprint, the release does nothing
            }
        } else if (n2 == crm.dWY) {
            this.jzT.iWe = bl2;
        } else if (n2 == crm.dWZ) {
            this.jzT.aYJ[5] = this.jzT.iVZ = !this.jzT.iVZ;
        } else if (n2 == crm.dXa) {
            this.jzT.iWa = !this.jzT.iWa;
        } else if (n2 == crm.dXb) {
            if (this.jzR.LI().bXY() && bl2) {
                this.h(this.OB, 2, 1);
            }
        } else if (n2 == crm.dXc && this.jzR.LI().bXY() && bl2) {
            this.h(this.OB, 2, 2);
        }
    }

    private void k(fdk fdk2, boolean bl2) {
        int n2 = fdk2.getType();
        if (n2 == crm.dXl) {
            if (bl2) {
                this.Ff(arc.aRm);
            } else {
                this.Fg(arc.aRm);
            }
        } else if (n2 == crm.dXn) {
            if (bl2) {
                this.Ff(arc.aSV);
            } else {
                this.Fg(arc.aSV);
            }
        } else if (n2 == crm.dXo) {
            keb keb2 = this.jzR.LI();
            if (keb2.Xa() || keb2.bXY()) {
                if (bl2) {
                    this.q(arc.aQL, this.jzR.QC());
                } else {
                    this.Fg(arc.aQL);
                }
            } else if (bl2) {
                this.inL.iY(this.OB);
            } else {
                this.Fg(arc.aQL);
            }
        } else if (n2 == crm.dXk) {
            if (bl2) {
                this.inL.iX(this.OB);
            }
        } else if (n2 == crm.dXm) {
            this.dfParryKey(bl2, false);
        } else if (n2 == crm.lFH) {
            if (this.jzN != SFGamelogicActionHandler$States.INACTIVE && this.jzN != SFGamelogicActionHandler$States.NORMAL) {
                return;
            }
            keb keb4 = this.jzR.LI();
            if (keb4.bYb() || keb4.Xa() || keb4.bXU() || keb4.QI() || keb4.bXV() || keb4.bXW() || keb4.Hi() || keb4.bXX() || keb4.bXY() || keb4.abG() || keb4.bYc()) {
                return;
            }
            if (bl2) {
                if (!this.jzR.LI().bYe()) {
                    this.Ff(arc.aQG);
                    lch lch2 = new lch(this);
                    if (this.lFX == null) {
                        this.lFX = new Thread(lch2);
                        this.lFX.start();
                    }
                } else {
                    this.Ff(arc.aQT);
                    hng hng2 = (hng)this.MessageDelegator.a(12809, this.GUID, this.OB);
                    hng2.SkillType = arc.aQT;
                    hng2.iqZ = 3;
                    this.MessageDelegator.w(hng2);
                }
            }
        } else {
            dkh.c(5, "SFGamelogicActionHandler", "triggerSkillAction() Unhandled action provided: '" + fdk2.getName() + "'");
            return;
        }
    }

    private long dfNowMs() {
        return (long)(this.MessageDelegator.yx().TotalTime * 1000.0);
    }

    private int[] dfBasicTypes;

    /** hold to attack (DfHoldAttack): the weapon's basic attack again, only when a click would be accepted now */
    private void dfHoldTick() {
        if (!DfHoldAttack.on || !DfHoldAttack.holding()) {
            return;
        }
        try {
            if (this.jzR == null || this.OB == null) {
                return;
            }
            dll dll2 = this.jzR.dy();
            if (dll2 == null || dll2.aqL() == null || dll2.HM == null) {
                return;
            }
            evf evf2 = dll2.aqL().aKG();
            if (evf2 == null) {
                return;
            }
            int n2 = evf2.gQ();
            if (this.dfBasicTypes == null) {
                dux dux2 = hsj.bvK();
                int[] nArray = new int[DfHoldAttack.BASIC.length];
                for (int i2 = 0; i2 < nArray.length; ++i2) {
                    nArray[i2] = dux2.getType(DfHoldAttack.BASIC[i2]);
                }
                this.dfBasicTypes = nArray;
            }
            boolean basic = false;
            for (int i3 = 0; i3 < this.dfBasicTypes.length; ++i3) {
                if (this.dfBasicTypes[i3] > 0 && this.dfBasicTypes[i3] == n2) {
                    basic = true;
                }
            }
            keb keb2 = this.jzR.LI();
            boolean ready = keb2 != null && keb2.isAlive() && this.jzN == SFGamelogicActionHandler$States.NORMAL
                    && keb2.bXK() == DfAim.WM_COMBAT && !keb2.bXY();
            loa loa2 = dll2.HM.Go(n2);
            if (loa2 == null) {
                return;
            }
            String state = loa2.cnO() == null ? null : loa2.cnO().name();
            boolean gate = basic && ready && loa2.coi() && loa2.isEnabled() && !dll2.HM.Gs(n2);
            int d = DfHoldAttack.tick(basic, ready, state, gate, this.dfNowMs());
            if (d == DfHoldAttack.PRESS) {
                this.B(this.OB, true);
            } else if (d == DfHoldAttack.RELEASE) {
                this.B(this.OB, false);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfHoldAttack", "hold tick failed: " + t);
            DfHoldAttack.button(false, 0L);
        }
    }

    /** parry hold / toggle: the a_Parry key (and the bar's parry slot) - the original guards, then start / stop as decided */
    private void dfParryKey(boolean bl2, boolean forceHold) {
        keb keb3 = this.jzR.LI();
        if (!keb3.isAlive()) {
            return;
        }
        if (this.jzR == null) {
            return;
        }
        if (this.jzR.dy() == null) {
            return;
        }
        if (this.jzR.dy().bu() == null) {
            return;
        }
        boolean toggle = DfUiBarPrefs.parryToggle && !forceHold;
        int what = bl2 ? DfUiBarParry.press(toggle, this.MessageDelegator.yx().TotalTime) : DfUiBarParry.release(toggle);
        if (what == DfUiBarParry.START) {
            lgb lgb2 = this.aEA.cca();
            SFVector3 sFVector3 = this.jzR.dy().bu().getPosition();
            this.a(arc.aST, this.OB, lgb2.lig, lgb2.ecW, sFVector3);
        } else if (what == DfUiBarParry.STOP) {
            this.Fg(arc.aST);
        }
    }

    /** RoA AutoParry: the original guards, then the game's own parry start if parry is not up already */
    private void dfParryAuto() {
        if (this.jzR == null || this.jzR.dy() == null || this.jzR.dy().bu() == null || !this.jzR.LI().isAlive()) {
            return;
        }
        if (DfUiBarParry.autoRaise(this.MessageDelegator.yx().TotalTime) == DfUiBarParry.START) {
            lgb lgb2 = this.aEA.cca();
            SFVector3 sFVector3 = this.jzR.dy().bu().getPosition();
            this.a(arc.aST, this.OB, lgb2.lig, lgb2.ecW, sFVector3);
        }
    }

    private boolean dfParryTrace = true;

    /** every tick: the bar's queued parry slot presses, then drop a toggled parry the game has ended */
    private void dfParryTick() {
        if (this.OB == null || this.jzR == null || this.jzN == SFGamelogicActionHandler$States.INACTIVE) {
            return;
        }
        try {
            int q;
            while ((q = DfUiBarParry.takeQueued()) != 0) {
                if (q == 5) {
                    this.dfParryAuto();                         // a slot's AutoParry (RoA): raise, kept up like Toggle
                } else {
                    this.dfParryKey(q == 1 || q == 3, q >= 3);  // 3 / 4: a weapon pair slot held = Hold, whatever the setting
                }
            }
            if (!DfUiBarParry.isUp()) {
                return;
            }
            boolean alive = this.jzR.LI().isAlive();
            boolean active = false;
            try {
                active = this.jzR.dy().aty().Gq(arc.aST);
            } catch (Throwable t) {
                // no skill manager on this object: tracking stays unproven, toggle = plain flip
            }
            int what = DfUiBarParry.tick(DfUiBarPrefs.parryToggle, this.MessageDelegator.yx().TotalTime, alive, this.bQe(), active);
            if (what == DfUiBarParry.STOP) {
                this.Fg(arc.aST);
            }
            if (!DfUiBarParry.isUp() && this.dfParryTrace) {
                dkh.c(3, "SFGamelogicActionHandler", "parry toggle: dropped (" + (what == DfUiBarParry.STOP ? "stop sent: dead / state " + this.jzN : "the game ended parry") + ")");
            }
        } catch (Throwable t) {
            if (this.dfParryTrace) {
                this.dfParryTrace = false;
                dkh.c(4, "SFGamelogicActionHandler", "parry toggle tick: " + t);
            }
        }
    }

    private void bQd() {
        if (this.jzT.iWc) {
            if (this.jzP.cmg()) {
                if (this.bQe()) {
                    this.na(false);
                    this.jzR.cuz();
                } else {
                    this.na(true);
                }
            } else {
                this.jzP.a(this.jzT);
            }
        } else if (this.bQe()) {
            this.na(false);
            this.jzR.cuA();
        } else {
            this.na(true);
        }
    }

    private float D(float f2, float f3) {
        float f4 = (f3 - f2) / f3;
        f4 = (float)((double)f4 + 1.0);
        return f4;
    }

    public final void a(SFGamelogicActionHandler$States sFGamelogicActionHandler$States) {
        assert (sFGamelogicActionHandler$States != null);
        block0 : switch (this.jzN) {
            case INACTIVE: {
                switch (sFGamelogicActionHandler$States) {
                    case NORMAL: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            case NORMAL: {
                switch (sFGamelogicActionHandler$States) {
                    case GANKMODE: 
                    case RESPAWNING: 
                    case RESTING: 
                    case ZOONING: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            case GANKMODE: {
                switch (sFGamelogicActionHandler$States) {
                    case NORMAL: 
                    case RESPAWNING: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            case RESPAWNING: {
                switch (sFGamelogicActionHandler$States) {
                    case NORMAL: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            case RESTING: {
                switch (sFGamelogicActionHandler$States) {
                    case NORMAL: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            case ZOONING: {
                switch (sFGamelogicActionHandler$States) {
                    case NORMAL: 
                    case GANKMODE: {
                        this.b(sFGamelogicActionHandler$States);
                        break block0;
                    }
                }
                this.a(this.jzN, sFGamelogicActionHandler$States);
                break;
            }
            default: {
                dkh.c(5, "SFGamelogicActionHandler", "enterState() Invalid state provided: " + (Object)((Object)this.jzN));
                assert (false);
                return;
            }
        }
    }

    private void a(SFGamelogicActionHandler$States sFGamelogicActionHandler$States, SFGamelogicActionHandler$States sFGamelogicActionHandler$States2) {
        assert (sFGamelogicActionHandler$States != null);
        assert (sFGamelogicActionHandler$States2 != null);
        dkh.c(5, "SFGamelogicActionHandler", "handleInvalidTransition() Transition from '" + (Object)((Object)sFGamelogicActionHandler$States) + "' to '" + (Object)((Object)sFGamelogicActionHandler$States2) + "' is invalid.");
    }

    private boolean bQe() {
        return this.jzN == SFGamelogicActionHandler$States.NORMAL;
    }

    private void b(SFGamelogicActionHandler$States sFGamelogicActionHandler$States) {
        assert (sFGamelogicActionHandler$States != null);
        assert (this.jzN != sFGamelogicActionHandler$States);
        this.jzN = sFGamelogicActionHandler$States;
    }

    private void B(SFGUID sFGUID, boolean bl2) {
        coa coa2 = (coa)this.MessageDelegator.a(12803, this.GUID, sFGUID);
        coa2.dQW = bl2;
        this.MessageDelegator.d(coa2);
    }

    private void Fe(int n2) {
        asm asm2 = (asm)this.MessageDelegator.a(23553, this.GUID, this.OB);
        asm2.bak = n2;
        this.MessageDelegator.d(asm2);
    }

    private void a(SFGUID sFGUID, SFVector3 sFVector3, SFVector3 sFVector32, SFVector3 sFVector33) {
        fsc fsc2 = (fsc)this.MessageDelegator.a(2823, this.GUID, this.OB);
        fsc2.br(sFVector3);
        fsc2.setDeltaRotation(sFVector32);
        fsc2.bs(sFVector33);
        this.MessageDelegator.d(fsc2);
    }

    private void h(SFGUID sFGUID, int n2, int n3) {
        assert (sFGUID != null);
        assert (n2 > 0);
        assert (n3 > 0);
        eit eit2 = (eit)this.MessageDelegator.a(2822, this.GUID, sFGUID);
        eit2.JK = n2;
        eit2.NF = n3;
        dkh.c(0, "SFGamelogicActionHandler", "sendObjectStateChangedMessage() Sending message to " + eit2.alC());
        dkh.c(0, "SFGamelogicActionHandler", "sendObjectStateChangedMessage() ModeValue='" + bwm.N(n2, n3) + "'");
        this.MessageDelegator.w(eit2);
    }

    private void bQf() {
        aeh aeh2 = (aeh)this.MessageDelegator.a(4627, this.GUID, this.OB);
        aeh2.SkillType = arc.aQT;
        this.MessageDelegator.w(aeh2);
    }

    private void Ff(int n2) {
        assert (n2 > 0);
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.OB);
        cgs2.SkillType = n2;
        this.MessageDelegator.w(cgs2);
    }

    private void q(int n2, SFGUID sFGUID) {
        assert (n2 > 0);
        assert (sFGUID != null);
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.OB);
        cgs2.SkillType = n2;
        cgs2.ConfigType = 4;
        cgs2.TargetObjectGUID = sFGUID;
        this.MessageDelegator.w(cgs2);
    }

    private void a(int n2, SFGUID sFGUID, SFGUID sFGUID2, int n3, SFVector3 sFVector3) {
        assert (n2 > 0);
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        assert (n3 > 0);
        assert (sFVector3 != null);
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.OB);
        cgs2.SkillType = n2;
        cgs2.ConfigType = 12;
        cgs2.TargetObjectGUID = sFGUID;
        cgs2.IU = sFGUID2;
        cgs2.TargetResourceType = n3;
        cgs2.TargetPosition = sFVector3;
        this.MessageDelegator.w(cgs2);
    }

    private void Fg(int n2) {
        assert (n2 > 0);
        aow aow2 = (aow)this.MessageDelegator.a(4618, this.GUID, this.OB);
        aow2.SkillType = n2;
        aow2.aNl = false;
        aow2.aNm = false;
        this.MessageDelegator.w(aow2);
    }

    static /* synthetic */ maa b(jhk jhk2) {
        return jhk2.jzR;
    }

    static /* synthetic */ void a(jhk jhk2, int n2) {
        jhk2.Ff(n2);
    }

    static /* synthetic */ SFGUID c(jhk jhk2) {
        return jhk2.GUID;
    }

    static /* synthetic */ SFGUID d(jhk jhk2) {
        return jhk2.OB;
    }

    static /* synthetic */ exv e(jhk jhk2) {
        return jhk2.MessageDelegator;
    }

    static /* synthetic */ exv f(jhk jhk2) {
        return jhk2.MessageDelegator;
    }

    static /* synthetic */ Thread a(jhk jhk2, Thread thread) {
        jhk2.lFX = thread;
        return jhk2.lFX;
    }
}

