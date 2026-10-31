// override_ui: copied from Source/java_1048debug/maa.java (SFPlayerMovementHandler) 2026-10-22; edits marked
// "third-person aim": the camera choice for a readied bow (combat mode, non-melee weapon) and spell mode honours
// DfAim.bow / DfAim.magic (Options > Input). Off = byte-for-byte the original choice.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes;
import spenefett.input.gamelogic.SFGamelogicActionHandler$States;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class maa
extends esw
implements dy {
    public static final int lEw = 1;
    public static final int lEx = 2;
    public static final int lEy = 3;
    public static final int lEz = 4;
    private final lit jzP;
    private final jhk dCK;
    private dll iL = null;
    private final imb jzT;
    private final dux Xl = hsj.bvK();

    public maa(jhk jhk2, lit lit2) {
        this.jzP = lit2;
        this.dCK = jhk2;
        this.jzT = new imb(this.dCK);
        DfAim.bind(this, lit2);   // third-person aim
    }

    public final dll dy() {
        return this.iL;
    }

    public final void a(dll dll2) {
        this.iL = dll2;
    }

    public final imb bPX() {
        return this.jzT;
    }

    public final SFGUID QC() {
        return ((ltk)this.iL.atF()).QC();
    }

    public final int bgQ() {
        return ((ltk)this.iL.atF()).bgQ();
    }

    public final keb LI() {
        if (this.iL == null) {
            return null;
        }
        return this.iL.cdd().LI();
    }

    public final void cuz() {
        float f2;
        SFVector3 sFVector3 = null;
        if (this.jzT.bGb()) {
            f2 = ajr.aDu;
            if (this.jzT.bGc()) {
                if (this.jzT.iWd) {
                    f2 = ajr.aDv;
                } else {
                    assert (this.jzT.iWe);
                    f2 = ajr.aDt;
                }
            } else {
                f2 = ajr.aDu;
            }
            f2 *= (float)this.MessageDelegator.yx().FrameTime;
            sFVector3 = new SFVector3();
            if (this.jzT.aYJ[0]) {
                sFVector3.x += f2;
            }
            if (this.jzT.aYJ[1]) {
                sFVector3.x -= f2;
            }
            if (this.jzT.aYJ[2]) {
                sFVector3.y -= f2;
            }
            if (this.jzT.aYJ[3]) {
                sFVector3.y += f2;
            }
            if (this.jzT.aYJ[4]) {
                sFVector3.z += f2;
            }
            if (this.jzT.aYJ[5]) {
                sFVector3.z -= f2;
            }
        }
        if (sFVector3 != null) {
            f2 = sFVector3.x;
            float f3 = sFVector3.y;
            float f4 = sFVector3.z;
            sFVector3.x = -f3;
            sFVector3.y = f4;
            sFVector3.z = -f2;
        } else {
            sFVector3 = SFVector3.ZERO;
        }
        if (this.iL.bu() != null && !this.iL.aqN()) {
            SFVector3 sFVector32 = this.iL.bu().getRotation().cx(sFVector3);
            SFVector3 sFVector33 = this.iL.bu().getPosition();
            sFVector33.add(sFVector32);
            this.iL.bu().setPosition(sFVector33);
        }
    }

    public final void cuA() {
        boolean[] blArray = new boolean[6];
        System.arraycopy(this.jzT.aYJ, 0, blArray, 0, blArray.length);
        if (this.jzT.iVZ) {
            blArray[5] = true;
        }
        if (this.jzT.iWb) {
            // empty if block
        }
        if (this.jzT.iWa && !this.jzT.iWh.v(this.MessageDelegator.yx().TotalTime) && !this.jzT.iWg.aI(this.MessageDelegator.yx().TotalTime)) {
            blArray[0] = true;
        }
        if (blArray[0] && blArray[1]) {
            blArray[0] = false;
            blArray[1] = false;
        }
        if (blArray[2] && blArray[3]) {
            blArray[2] = false;
            blArray[3] = false;
        }
        if (blArray[4] && blArray[5]) {
            blArray[4] = false;
            blArray[5] = false;
        }
        int n2 = this.bgQ();
        keb keb2 = this.LI();
        if (this.aiQ()) {
            this.jzT.iWh.aaN = false;
        } else if (keb2.Xa() && n2 != 1 && n2 != 5) {
            this.jzT.iWh.aaN = false;
        } else if (keb2.Hi()) {
            this.l(blArray);
            this.jzT.iWh.aaN = false;
        } else {
            this.k(blArray);
            int n3 = this.jzT.iWh.qN();
            if (n3 >= 0 && this.jzT.iWh.aaN) {
                this.dCK.bQc();
                this.jzT.iWh.aaN = false;
                this.iL.oC(n3);
            }
            if (this.jzT.iWg.aaN) {
                this.dCK.atJ();
                this.jzT.iWg.aaN = false;
                this.iL.atJ();
            }
        }
        this.jzT.iVX = this.jzT.iVV;
        this.jzT.iVY = this.jzT.iVW;
        this.jzT.iWb = false;
    }

    private boolean b(boolean[] blArray, int n2) {
        for (int i2 = 0; i2 < n2; ++i2) {
            if (!blArray[i2]) continue;
            return true;
        }
        return false;
    }

    private int cuB() {
        if (this.LI().bXY()) {
            return arc.aQV;
        }
        return arc.aQQ;
    }

    private int Mm(int n2) {
        keb keb2 = this.LI();
        assert (!keb2.Hi());
        switch (keb2.aYH()) {
            case 1: {
                int n3 = this.bgQ();
                if (n3 == 1) {
                    return arc.aRa;
                }
                if (n3 == 5) {
                    return arc.aRf;
                }
                return -1;
            }
            case 2: {
                return arc.aQN;
            }
            case 3: {
                return arc.aQO;
            }
            case 4: {
                switch (n2) {
                    case 2: {
                        return arc.aQY;
                    }
                    case 3: 
                    case 4: {
                        if (this.iL.atx()) {
                            return arc.aQY;
                        }
                        return arc.aQW;
                    }
                }
                return -1;
            }
            case 6: {
                switch (n2) {
                    case 2: {
                        return arc.aRe;
                    }
                    case 3: {
                        return arc.aQZ;
                    }
                    case 4: {
                        return arc.aQZ;
                    }
                }
                return -1;
            }
        }
        return -1;
    }

    private int Mn(int n2) {
        keb keb2 = this.LI();
        assert (keb2.Hi());
        switch (keb2.aYH()) {
            case 1: {
                int n3 = this.bgQ();
                if (n3 == 1) {
                    return arc.aRa;
                }
                return -1;
            }
            case 2: {
                return arc.aQN;
            }
            case 4: {
                switch (n2) {
                    case 2: 
                    case 3: 
                    case 4: {
                        return arc.aQR;
                    }
                }
                return -1;
            }
            case 7: {
                switch (n2) {
                    case 2: 
                    case 3: 
                    case 4: {
                        return arc.aRc;
                    }
                }
                return -1;
            }
        }
        return -1;
    }

    private void k(boolean[] blArray) {
        assert (blArray != null);
        boolean bl2 = false;
        if (this.b(blArray, 6)) {
            boolean bl3;
            boolean bl4;
            if (blArray[5]) {
                this.jzT.iVV = 2;
            } else if (blArray[1]) {
                this.jzT.iVV = 2;
            } else if (blArray[2] || blArray[3]) {
                this.jzT.iVV = this.jzT.iWe ? 2 : 3;
            } else if (this.jzT.bGc()) {
                assert (this.jzT.iWd != this.jzT.iWe);
                this.jzT.iVV = this.jzT.iWd ? 4 : 2;
            } else {
                this.jzT.iVV = 3;
            }
            boolean bl5 = true;
            if (this.jzT.iWb) {
                bl5 = true;
            } else if (!this.jzT.iWf) {
                bl5 = true;
            } else if (this.jzT.iVV == this.jzT.iVX) {
                bl5 = false;
            } else {
                bl4 = this.jzT.iVX == 4 || this.jzT.iVX == 3;
                bl3 = this.jzT.iVV == 4 || this.jzT.iVV == 3;
                bl5 = !bl4 || !bl3;
            }
            this.jzT.iVW = this.Mm(this.jzT.iVV);
            boolean bl6 = bl4 = this.jzT.iVV == 4;
            if (this.jzT.iVW == arc.aQW) {
                bl4 = true;
            }
            bl3 = this.c(blArray, 4);
            boolean bl7 = this.c(blArray, 5);
            if (bl5) {
                if (!bl3 && !bl7) {
                    this.a(this.jzT.iVW, blArray, bl4);
                }
            } else {
                this.b(this.jzT.iVW, blArray, bl4);
            }
            keb keb2 = this.LI();
            if (this.jzT.aYJ[4]) {
                if (keb2.aYH() == 2) {
                    this.a(this.jzT.iVW, blArray, bl4);
                } else {
                    int n2 = this.cuB();
                    this.Ff(n2);
                }
                this.jzT.aYJ[4] = false;
                bl2 = true;
            } else if (this.jzT.aYJ[5]) {
                if (!this.jzT.csn && !keb2.bXY()) {
                    this.cuD();
                }
            } else {
                bl2 = true;
            }
            this.jzT.iWf = !bl7;
        } else if (this.jzT.iWf) {
            bl2 = true;
            this.Fg(this.jzT.iVY);
            this.jzT.iWf = false;
            this.jzT.iVV = 1;
            this.jzT.iVW = 0;
        } else {
            bl2 = true;
        }
        if (bl2 && this.jzT.csn && !this.jzT.iVZ) {
            this.cuE();
        }
    }

    private void l(boolean[] blArray) {
        assert (blArray != null);
        if (this.b(blArray, 6)) {
            this.jzT.iVV = blArray[4] || blArray[5] ? 3 : (blArray[2] || blArray[3] ? 3 : (blArray[1] ? 3 : (this.jzT.iWd ? 4 : 3)));
            boolean bl2 = !this.jzT.iWf;
            this.jzT.iVW = this.Mn(this.jzT.iVV);
            if (this.jzT.iVW >= 0) {
                boolean bl3;
                boolean bl4 = bl3 = this.jzT.iVV == 4;
                if (bl2) {
                    this.a(this.jzT.iVW, blArray, bl3);
                } else {
                    this.b(this.jzT.iVW, blArray, bl3);
                }
                this.jzT.iWf = true;
            }
        } else if (this.jzT.iWf) {
            this.Fg(this.jzT.iVY);
            this.jzT.iWf = false;
            this.jzT.iVV = 1;
            this.jzT.iVW = 0;
        }
    }

    private boolean aiQ() {
        if (this.iL == null) {
            return true;
        }
        return this.iL.aqK().aiQ();
    }

    private boolean cuC() {
        keb keb2 = this.iL.cdd().LI();
        switch (keb2.bXK()) {
            case 1: {
                return true;
            }
            case 3: {
                return !DfAim.magic;   // third-person aim: spell mode keeps third person when the option is on
            }
            case 2: {
                return !this.bgP() && !DfAim.bow;   // third-person aim: a ranged weapon keeps third person
            }
            case 4: {
                return false;
            }
        }
        dkh.c(5, "SFPlayerMovementHandler", "isCreateFirstPersonCameraController() Unhandled weaponmode provided: '" + keb2.bXS() + "'");
        return false;
    }

    private boolean bgP() {
        return this.iL.atA().bGl();
    }

    private boolean c(boolean[] blArray, int n2) {
        for (int i2 = 0; i2 < 6; ++i2) {
            if (!(i2 == n2 ? !blArray[i2] : blArray[i2])) continue;
            return false;
        }
        return true;
    }

    private void a(boolean bl2, boolean[] blArray, int n2) {
        StringBuilder stringBuilder = new StringBuilder();
        if (bl2) {
            stringBuilder.append("Start [");
        } else {
            stringBuilder.append("Update [");
        }
        if (blArray[0]) {
            stringBuilder.append(" Forward");
        }
        if (blArray[1]) {
            stringBuilder.append(" Backward");
        }
        if (blArray[2]) {
            stringBuilder.append(" Left");
        }
        if (blArray[3]) {
            stringBuilder.append(" Right");
        }
        switch (n2) {
            case 2: {
                stringBuilder.append(" ] Slow");
                break;
            }
            case 3: {
                stringBuilder.append(" ] Normal");
                break;
            }
            case 4: {
                stringBuilder.append(" ] Fast");
                break;
            }
            default: {
                return;
            }
        }
    }

    private void h(SFGUID sFGUID, int n2, int n3) {
        assert (sFGUID != null);
        assert (n2 > 0);
        assert (n3 > 0);
        eit eit2 = (eit)this.MessageDelegator.a(2822, this.GUID, sFGUID);
        eit2.JK = n2;
        eit2.NF = n3;
        this.MessageDelegator.w(eit2);
    }

    private void Ff(int n2) {
        assert (n2 > 0);
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.iL.getGUID());
        cgs2.SkillType = n2;
        this.MessageDelegator.w(cgs2);
    }

    private void Fg(int n2) {
        assert (n2 > 0);
        aow aow2 = (aow)this.MessageDelegator.a(4618, this.GUID, this.iL.getGUID());
        aow2.SkillType = n2;
        aow2.aNl = false;
        aow2.aNm = false;
        this.MessageDelegator.w(aow2);
    }

    private void cuD() {
        assert (!this.jzT.csn);
        this.h(this.iL.getGUID(), 5, 3);
        this.jzT.csn = true;
    }

    private void a(int n2, boolean[] blArray, boolean bl2) {
        assert (blArray != null);
        if (n2 <= 0) {
            return;
        }
        cgs cgs2 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.iL.getGUID());
        cgs2.SkillType = n2;
        cgs2.ConfigType = 3;
        cgs2.aYJ = blArray;
        cgs2.dDN = bl2;
        this.MessageDelegator.w(cgs2);
    }

    private void cuE() {
        assert (this.jzT.csn);
        this.h(this.iL.getGUID(), 5, 6);
        this.jzT.csn = false;
    }

    private void cuF() {
        assert (this.jzT.iWf);
        assert (this.jzT.iVY > 0);
        this.Fg(this.jzT.iVY);
        this.jzT.iWf = false;
        this.jzT.iVV = 1;
        this.jzT.iVW = 0;
    }

    private void b(int n2, boolean[] blArray, boolean bl2) {
        assert (blArray != null);
        if (n2 <= 0) {
            dkh.c(5, "SFPlayerMovementHandler", "updateMovementSkill() SkillType is invalid.");
            return;
        }
        kfh kfh2 = (kfh)this.MessageDelegator.a(4619, this.GUID, this.iL.getGUID());
        kfh2.SkillType = n2;
        kfh2.ConfigType = 3;
        kfh2.aYJ = blArray;
        kfh2.dDN = bl2;
        this.MessageDelegator.w(kfh2);
    }

    @Override
    public void cx() {
        this.jzT.iWb = true;
    }

    @Override
    public final void H(int n2) {
        switch (n2) {
            case 1: 
            case 2: {
                break;
            }
            case 3: {
                if (this.jzP == null) break;
                this.jzP.H(0.0f, 0.0f);
                break;
            }
            case 4: 
            case 5: {
                break;
            }
            default: {
                dkh.c(5, "SFPlayerMovementHandler", "notifyFlyingModeChanged() Unhandled flyingmode provided: '" + bwm.jM(n2) + "'");
                return;
            }
        }
    }

    @Override
    public final void w(int n2) {
        switch (n2) {
            case 1: {
                this.dCK.mZ(this.cuC());
                break;
            }
            case 2: {
                break;
            }
            case 3: {
                this.jzP.a(SFCameraManager$CameraControllerTypes.DEATH);
                break;
            }
            case 4: {
                break;
            }
            case 5: {
                break;
            }
            default: {
                dkh.c(5, "SFPlayerMovementHandler", "notifyLifeModeChanged() Unhandled lifemode provided: '" + bwm.jO(n2) + "'");
                return;
            }
        }
    }

    @Override
    public final void a(int n2, int n3, SFGUID sFGUID, int n4) {
        keb keb2 = this.LI();
        if (keb2 == null) {
            dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged() ObjectState is null.");
            return;
        }
        if (this.jzT.iWf) {
            this.cuF();
        }
        block0 : switch (n3) {
            case 1: {
                if (sFGUID == null) {
                    dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged(ATTACHED) ExternalObjectGUID is null.");
                    return;
                }
                switch (n4) {
                    case 1: {
                        this.jzP.a(SFCameraManager$CameraControllerTypes.BOAT);
                        this.jzP.mK(sFGUID);
                        break block0;
                    }
                    case 3: {
                        this.jzP.a(SFCameraManager$CameraControllerTypes.CANNON);
                        break block0;
                    }
                    case 5: {
                        this.jzP.a(SFCameraManager$CameraControllerTypes.GUNTANK_ALTERNATIVE_VIEW);
                        break block0;
                    }
                }
                dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged(ATTACHED) Invalid ExternalObjectType provided: " + n4);
                assert (false);
                return;
            }
            case 2: {
                break;
            }
            case 3: {
                this.jzP.oO(true);
                break;
            }
            case 4: {
                if (sFGUID == null) {
                    dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged(MOUNTED) ExternalObjectGUID is null.");
                    return;
                }
                switch (n4) {
                    case 4: {
                        this.jzP.a(SFCameraManager$CameraControllerTypes.MOUNT);
                        break;
                    }
                    default: {
                        dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged(MOUNTED) Invalid ExternalObjectType provided: " + n4);
                        assert (false);
                        return;
                    }
                }
                this.jzP.mK(sFGUID);
                break;
            }
            case 5: {
                this.dCK.a(SFGamelogicActionHandler$States.RESTING);
                this.jzP.a(SFCameraManager$CameraControllerTypes.GANKMODE);
                break;
            }
            case 6: {
                if (keb2.Xa()) {
                    assert (sFGUID != null);
                    n4 = 0;
                    sFGUID = null;
                } else if (keb2.bXY()) {
                    assert (sFGUID != null);
                    n4 = 0;
                    sFGUID = null;
                } else if (n2 == 5) {
                    this.dCK.a(SFGamelogicActionHandler$States.NORMAL);
                }
                boolean bl2 = this.cuC();
                if (bl2) {
                    this.jzP.cmh();
                    break;
                }
                this.jzP.cmi();
                break;
            }
            case 7: {
                if (n2 != 4) break;
                boolean bl3 = this.cuC();
                if (bl3) {
                    this.jzP.cmh();
                    break;
                }
                this.jzP.cmi();
                break;
            }
            default: {
                dkh.c(5, "SFPlayerMovementHandler", "notifyPostureModeChanged() Unhandled posturemode provided: '" + bwm.jQ(n3) + "'");
                return;
            }
        }
        if (n2 == 3) {
            this.jzP.oO(false);
        }
    }

    @Override
    public final void c(int n2, int n3) {
        keb keb2 = this.LI();
        if (keb2 == null) {
            return;
        }
        boolean bl2 = false;
        boolean bl3 = false;
        switch (n2) {
            case 3: 
            case 4: {
                bl3 = true;
            }
        }
        switch (n3) {
            case 1: {
                if (!bl3) break;
                bl2 = true;
                break;
            }
            case 2: {
                if (!bl3) break;
                bl2 = true;
                break;
            }
            case 3: {
                if (bl3) break;
                bl2 = true;
                break;
            }
            case 4: {
                if (bl3) break;
                bl2 = true;
                break;
            }
            default: {
                dkh.c(5, "SFPlayerMovementHandler", "notifyWaterContactModeChanged() Unhandled watercontactmode provided: '" + bwm.jR(n3) + "'");
                return;
            }
        }
        if (bl2 && this.jzT.iWf) {
            assert (this.jzT.iVY > 0);
            this.Fg(this.jzT.iVY);
            this.jzT.iWf = false;
            this.jzT.iVV = 1;
            this.jzT.iVW = 0;
        }
    }

    @Override
    public final void I(int n2) {
        keb keb2 = this.LI();
        if (!keb2.isAlive()) {
            return;
        }
        if (this.dCK.bPU() == SFGamelogicActionHandler$States.GANKMODE) {
            return;
        }
        boolean dfTp = n2 == 3 && DfAim.magic;   // third-person aim: Third-person magic keeps the camera
        block0 : switch (n2) {
            case 1: 
            case 3: {
                switch (keb2.aYH()) {
                    case 2: 
                    case 6: {
                        if (dfTp) {
                            this.jzP.cmi();
                            break block0;
                        }
                        this.jzP.cmh();
                        break block0;
                    }
                    case 3: {
                        if (dfTp) {
                            this.jzP.cmi();
                            break block0;
                        }
                        this.jzP.cmh();
                        this.jzP.oO(true);
                        break block0;
                    }
                    case 4: {
                        break block0;
                    }
                    case 7: {
                        if (dfTp) {
                            this.jzP.cmi();
                            break block0;
                        }
                        this.jzP.cmh();
                        break block0;
                    }
                }
                dkh.c(5, "SFPlayerMovementHandler", "notifyWeaponModeChanged() Unhandled posturemode provided in spell mode: " + keb2.bXQ());
                return;
            }
            case 2: {
                switch (keb2.aYH()) {
                    case 2: 
                    case 3: 
                    case 6: {
                        if (this.bgP() || DfAim.bow) {   // third-person aim: Third-person bow keeps the camera
                            this.jzP.cmi();
                            break block0;
                        }
                        this.jzP.cmh();
                        break block0;
                    }
                    case 4: {
                        break block0;
                    }
                    case 7: {
                        if (this.bgP() || DfAim.bow) {
                            this.jzP.cmi();
                            break block0;
                        }
                        this.jzP.cmh();
                        break block0;
                    }
                }
                dkh.c(5, "SFPlayerMovementHandler", "notifyWeaponModeChanged() Unhandled posturemode provided in combat mode: " + keb2.bXQ());
                return;
            }
            case 4: {
                switch (keb2.aYH()) {
                    case 3: 
                    case 6: {
                        this.jzP.cmi();
                        break block0;
                    }
                    case 4: {
                        break block0;
                    }
                    case 7: {
                        this.jzP.cmi();
                        break block0;
                    }
                }
                dkh.c(5, "SFPlayerMovementHandler", "notifyWeaponModeChanged() Unhandled posturemode provided in tool mode: " + keb2.bXQ());
                return;
            }
            default: {
                dkh.c(5, "SFPlayerMovementHandler", "notifyWeaponModeChanged() Unhandled weaponmode provided: '" + bwm.jU(n2) + "'");
                return;
            }
        }
    }

    private jei kS(SFGUID sFGUID) {
        kof kof2 = this.MessageDelegator.aKm().bkz().br(sFGUID);
        if (kof2 == null) {
            return null;
        }
        return ((gcu)kof2).bu().getRotation();
    }
}

