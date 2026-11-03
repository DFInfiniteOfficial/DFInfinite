// override_ui: copied from Research/Decompiles/java_1048debug/lit.java (SFCameraManager) 2026-11-01; edits marked
// "camera lost after teleport": a new player object (login / zone / teleport, aa) removes the camera controller and the
// observe reply (kae) queues the new one - FIRST_PERSON whenever a weapon is drawn. The weapon-mode notification of the
// new object (maa: third person kept for melee / bow / magic) then called cmi(), which still saw the OLD third-person
// controller type in lkS and therefore CANCELLED the pending request (FO ^= 4) as "switching back to what we already
// have" - no controller was ever created again and the camera stayed at the arrival spot while the character walked away
// (live 2026-11-01, twice, both arrivals with the sword drawn). cmi() / cmh() now cancel a pending switch only while a
// controller is live (lkR != NOT_CREATED); with none live the pending request is replaced, so a controller is created.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes;
import spenefett.input.gamelogic.SFCameraManager$ControllerStates;
import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class lit
extends esw
implements lct {
    private static final boolean bX = false;
    private SFCameraManager$ControllerStates lkR = SFCameraManager$ControllerStates.NOT_CREATED;
    private final bhb lkS = new bhb();
    private final bhb lkT = new bhb();
    private gqz acF = null;
    private jhk aaM = null;
    private SFGUID lkU = null;
    private SFGUID lkV = null;
    private boolean lkW = false;
    private boolean lkX = false;
    private boolean lkY = true;
    private boolean lkZ = true;
    private boolean lla = false;
    private final ltp hBz = ltp.cqN();
    private hll llb = null;
    private SFVector3 llc = null;
    private jei lld = null;
    private static final float lle = 0.3f;
    private static final float llf = 0.5f;
    private static final float llg = 3.5f;

    public void a(jhk jhk2) {
        this.aaM = jhk2;
    }

    @Override
    public void cleanUp() {
        super.cleanUp();
        if (this.llb != null) {
            this.MessageDelegator.bv(this.llb.getGUID());
        }
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        if (this.lkT.FO == 0) {
            if (this.lla && this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {
                this.oR(true);
            }
            return;
        }
        if ((this.lkT.FO & 4) > 0) {
            assert (this.lkT.csm != null);
            if (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {
                this.cmo();
            }
            if (this.lkX) {
                this.cmq();
            }
            SFCameraManager$CameraControllerTypes sFCameraManager$CameraControllerTypes = this.lkS.csm;
            SFCameraManager$CameraControllerTypes sFCameraManager$CameraControllerTypes2 = this.lkT.csm;
            switch (sFCameraManager$CameraControllerTypes2) {
                case ANIMATED: 
                case CANNON: 
                case DEATH: 
                case GANKMODE: 
                case GUNTANK: 
                case GUNTANK_ALTERNATIVE_VIEW: 
                case SIMPLE_ANIMATED: {
                    dll dll2 = this.aaM.bPW().dy();
                    if (dll2.bu() == null) break;
                    jei jei2 = dll2.bu().getRotation();
                    this.X(jei2);
                    break;
                }
                case BARBER_CAM: {
                    dll dll2 = this.aaM.bPW().dy();
                    if (dll2.bu() == null || this.acF == null) break;
                    jei jei3 = this.acF.getRotation();
                    SFVector3 sFVector3 = jei3.bPb();
                    sFVector3.y += (float)Math.PI;
                    sFVector3.y = 0.0f;
                    jei3 = new jei(jei3);
                    SFVector3 sFVector32 = jei3.bPb();
                    this.X(jei3);
                    break;
                }
            }
            boolean bl2 = true;
            if (sFCameraManager$CameraControllerTypes != null) {
                switch (sFCameraManager$CameraControllerTypes) {
                    case BOAT: 
                    case FIRST_PERSON: 
                    case MOUNT: 
                    case THIRD_PERSON: {
                        bl2 = false;
                    }
                }
            }
            if (sFCameraManager$CameraControllerTypes2 == SFCameraManager$CameraControllerTypes.BARBER_CAM) {
                bl2 = false;
            }
            this.lkS.csm = this.lkT.csm;
            this.oP(bl2);
            if ((this.lkT.FO & 1) > 0) {
                this.oQ(true);
            }
            if ((this.lkT.FO & 2) > 0) {
                assert (this.lkT.fb != null);
                assert (this.lkT.fb.length == 1);
                this.mL(this.lkT.fb[0]);
            }
            if ((this.lkT.FO & 8) > 0) {
                this.oQ(false);
            }
            if ((this.lkT.FO & 0x20) > 0 && this.lkS.csm == SFCameraManager$CameraControllerTypes.FIRST_PERSON) {
                this.oR(this.lkT.csn);
            }
        } else if ((this.lkT.FO & 0x10) > 0) {
            if (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {
                this.cmo();
            }
            if (this.lkX) {
                this.cmq();
            }
            this.G(this.lkU, true);
        } else if ((this.lkT.FO & 0x20) > 0) {
            if (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {
                this.oR(this.lkT.csn);
            }
        } else {
            dkh.c(5, "SFCameraManager", "doTick() ManagerInfoNew.OperationType=" + this.lkT.FO);
            assert (false);
        }
        if (this.lkS.csm == SFCameraManager$CameraControllerTypes.FIRST_PERSON) {
            if ((this.lkT.FO & 0x20) > 0) {
                this.lla = this.lkT.csn;
            } else if (this.aaM.bPX().iVZ) {
                this.lla = true;
            }
        } else if (this.lkS.csm == SFCameraManager$CameraControllerTypes.THIRD_PERSON) {
            if ((this.lkT.FO & 0x20) > 0) {
                this.lla = this.lkT.csn;
            } else if (this.aaM.bPX().iVZ) {
                this.lla = true;
            }
        } else {
            this.lla = false;
        }
        this.lkT.reset();
    }

    public boolean cmf() {
        return this.lkS.csm == SFCameraManager$CameraControllerTypes.THIRD_PERSON;
    }

    public void bPY() {
        assert (this.acF == null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        this.acF = (gqz)this.MessageDelegator.br(bvd.cyr);
        if (this.acF == null) {
            dkh.c(5, "SFCameraManager", "notifyCameraObjectCreated() Could not find cameraobject.");
            assert (false);
            return;
        }
        this.llb = new hll();
        this.llb.setGUID(this.MessageDelegator.DT());
        this.llb.b(this.acF);
        this.MessageDelegator.a(this.llb);
        if (this.lkY) {
            this.a(SFCameraManager$CameraControllerTypes.THIRD_PERSON);
        } else {
            this.a(SFCameraManager$CameraControllerTypes.FIRST_PERSON);
        }
    }

    public void H(float f2, float f3) {
        if (this.acF == null) {
            return;
        }
        assert (f2 >= 0.0f);
        assert (f3 >= 0.0f);
        dcf dcf2 = (dcf)this.MessageDelegator.ef(2056);
        dcf2.nr(64);
        dcf2.i(this.GUID);
        dcf2.ba(this.acF.getGUID());
        dcf2.fg(bvd.cWY);
        dcf2.c(this.lkU);
        this.MessageDelegator.a(dcf2);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 12294: {
                this.a((kae)sFMessageBase);
                break;
            }
            case 2052: {
                this.a((ldd)sFMessageBase);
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
            case 768: {
                this.b((gbx)sFResponseBase);
                break;
            }
            default: {
                super.receiveResponse(sFResponseBase);
            }
        }
    }

    public void aa(SFGUID sFGUID, SFGUID sFGUID2) {
        assert (sFGUID != null);
        assert (!this.lkW);
        this.lkT.FO |= 0x10;
        this.lkU = sFGUID;
        this.lkV = sFGUID2;
        this.dY(this.lkU);
        this.lkW = true;
    }

    private void a(ldd ldd2) {
        switch (ldd2.ConfigType) {
            case 1: {
                if (ldd2.csm == null) {
                    return;
                }
                if (!ldd2.kVo) {
                    this.a(ldd2.csm);
                    break;
                }
                if (this.lkS.csm == ldd2.kVp) {
                    this.a(ldd2.csm);
                    break;
                }
                return;
            }
            case 2: {
                if (!ldd2.kVo) {
                    this.a(SFCameraManager$CameraControllerTypes.FIRST_PERSON);
                    break;
                }
                if (this.lkS.csm == ldd2.kVp) {
                    if (!this.lkY) {
                        this.a(SFCameraManager$CameraControllerTypes.FIRST_PERSON);
                        break;
                    }
                    this.a(SFCameraManager$CameraControllerTypes.THIRD_PERSON);
                    break;
                }
                return;
            }
            case 3: {
                this.bnE();
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(kae kae2) {
        if (kae2.jXC == null) {
            dkh.c(5, "SFCameraManager", "handleObserveStatusMessage() ObservedObjectGUID is null.");
            return;
        }
        if (this.lkU == null) {
            dkh.c(5, "SFCameraManager", "handleObserveStatusMessage() MeshObjectClientGUID is null.");
            return;
        }
        if (!this.lkU.equals(kae2.jXC)) {
            dkh.c(5, "SFCameraManager", "handleObserveStatusMessage() ObservedObjectGUID=" + kae2.jXC);
            dkh.c(5, "SFCameraManager", "handleObserveStatusMessage() MeshObjectClientGUID=" + this.lkU);
            return;
        }
        assert (this.lkW);
        if (this.lkY && this.aaM.bPW().LI().bYe()) {
            this.a(SFCameraManager$CameraControllerTypes.THIRD_PERSON);
        } else {
            this.a(SFCameraManager$CameraControllerTypes.FIRST_PERSON);
        }
        this.lkW = false;
    }

    private void b(gbx gbx2) {
        if (gbx2.getResult() != 0) {
            // empty if block
        }
    }

    private void dY(SFGUID sFGUID) {
        assert (sFGUID != null);
        kz kz2 = (kz)this.MessageDelegator.a(12292, this.GUID, bvd.cUM);
        kz2.ri = 1;
        kz2.rj = sFGUID;
        this.MessageDelegator.w(kz2);
    }

    private void G(SFGUID sFGUID, boolean bl2) {
        assert (sFGUID != null);
        this.lkZ = bl2;
        jjx jjx2 = (jjx)this.MessageDelegator.a(1029, this.GUID, sFGUID);
        jjx2.Fs(2);
        jjx2.setVisible(this.lkZ);
        this.MessageDelegator.w(jjx2);
    }

    public void bnE() {
        this.lkY = !this.lkY;
        boolean bl2 = this.aaM.bPW().LI().bYe();
        if ((this.lkT.FO & 4) > 0) {
            switch (this.lkT.csm) {
                case FIRST_PERSON: {
                    if (!this.lkY || !bl2) break;
                    this.cmi();
                    break;
                }
                case THIRD_PERSON: {
                    if (this.lkY || !bl2) break;
                    this.cmh();
                }
            }
            return;
        }
        switch (this.lkS.csm) {
            case FIRST_PERSON: {
                if (!this.lkY || !bl2) break;
                this.cmi();
                break;
            }
            case THIRD_PERSON: {
                if (this.lkY || !bl2) break;
                this.cmh();
            }
        }
    }

    public SFVector3 getCameraPosition() {
        assert (this.acF != null);
        return this.acF.getPosition();
    }

    public jei bgT() {
        assert (this.acF != null);
        return this.acF.getRotation();
    }

    public void X(jei jei2) {
        assert (this.acF != null);
        this.acF.J(jei2);
    }

    public void a(imb imb2) {
        assert (this.acF != null);
        assert (this.lkU != null);
        this.b(imb2);
    }

    public boolean cmg() {
        return this.lkX;
    }

    private void b(imb imb2) {
        SFVector3 sFVector3 = null;
        Object var3_3 = null;
        boolean bl2 = false;
        if (imb2.bGb()) {
            float f2 = ajr.aDu;
            if (imb2.bGc()) {
                if (imb2.iWd) {
                    f2 = ajr.aDv;
                } else {
                    assert (imb2.iWe);
                    f2 = ajr.aDt;
                }
            } else {
                f2 = ajr.aDu;
            }
            f2 *= (float)this.MessageDelegator.yx().FrameTime;
            sFVector3 = new SFVector3();
            if (imb2.aYJ[0]) {
                sFVector3.x += f2;
            }
            if (imb2.aYJ[1]) {
                sFVector3.x -= f2;
            }
            if (imb2.aYJ[2]) {
                sFVector3.y -= f2;
            }
            if (imb2.aYJ[3]) {
                sFVector3.y += f2;
            }
            if (imb2.aYJ[4]) {
                sFVector3.z += f2;
            }
            if (imb2.aYJ[5]) {
                sFVector3.z -= f2;
            }
            bl2 = true;
        }
        if (imb2.Rotation.x != 0.0f || imb2.Rotation.y != 0.0f || imb2.Rotation.z != 0.0f) {
            this.c(imb2);
        }
        if (bl2) {
            aka aka2 = (aka)this.MessageDelegator.a(2049, this.GUID, bvd.cyr);
            if (sFVector3 != null) {
                aka2.dZ(16);
                float f3 = sFVector3.x;
                float f4 = sFVector3.y;
                float f5 = sFVector3.z;
                sFVector3.x = f4;
                sFVector3.y = f5;
                sFVector3.z = f3;
                aka2.setPosition(sFVector3);
            }
            this.MessageDelegator.x(aka2);
        }
    }

    private void c(imb imb2) {
        SFVector3 sFVector3 = this.acF.getRotation().bPb();
        sFVector3.z = 0.0f;
        sFVector3.add(imb2.Rotation);
        this.acF.J(new jei(sFVector3));
        if (this.lkU != null) {
            jei jei2 = this.acF.getRotation();
            len.c(this.lkU, jei2);
        }
        imb2.Rotation = new SFVector3();
    }

    public void mK(SFGUID sFGUID) {
        assert (this.lkT.fb == null);
        this.lkT.FO |= 2;
        this.lkT.fb = new SFGUID[]{sFGUID};
    }

    public void a(SFCameraManager$CameraControllerTypes sFCameraManager$CameraControllerTypes) {
        assert (sFCameraManager$CameraControllerTypes != null);
        this.lkT.FO |= 4;
        this.lkT.csm = sFCameraManager$CameraControllerTypes;
    }

    public void cmh() {
        if (this.lkY && this.aaM.bPW().LI().bYe()) {
            this.cmi();
            return;
        }
        if (this.cmj() && this.lkT.csm != SFCameraManager$CameraControllerTypes.FIRST_PERSON) {
            if (this.lkT.csm == null) {
                return;
            }
            if (this.lkT.csm != SFCameraManager$CameraControllerTypes.FIRST_PERSON && this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {   // camera lost after teleport: cancel only with a live controller
                this.lkT.FO ^= 4;
                this.lkT.csm = null;
                return;
            }
        }
        this.lkT.FO |= 4;
        this.lkT.csm = SFCameraManager$CameraControllerTypes.FIRST_PERSON;
    }

    public void cmi() {
        if (this.cmk()) {
            if (this.lkT.csm == null) {
                return;
            }
            if (this.lkT.csm != SFCameraManager$CameraControllerTypes.THIRD_PERSON && this.lkR != SFCameraManager$ControllerStates.NOT_CREATED) {   // camera lost after teleport: cancel only with a live controller
                this.lkT.FO ^= 4;
                this.lkT.csm = null;
                return;
            }
        }
        this.lkT.FO |= 4;
        this.lkT.csm = SFCameraManager$CameraControllerTypes.THIRD_PERSON;
    }

    public boolean b(SFCameraManager$CameraControllerTypes sFCameraManager$CameraControllerTypes) {
        return this.lkS.csm == sFCameraManager$CameraControllerTypes;
    }

    public boolean cmj() {
        return this.b(SFCameraManager$CameraControllerTypes.FIRST_PERSON);
    }

    public boolean cmk() {
        return this.b(SFCameraManager$CameraControllerTypes.THIRD_PERSON);
    }

    public void oO(boolean bl2) {
        if (bl2 && this.lkT.csm != SFCameraManager$CameraControllerTypes.FIRST_PERSON && !this.cmj()) {
            return;
        }
        this.lkT.FO |= 0x20;
        this.lkT.csn = bl2;
    }

    public SFVector2 cml() {
        SFVector2 sFVector2 = new SFVector2();
        sFVector2.x = -1.5607964f;
        sFVector2.y = 1.5607964f;
        if (this.lkS == null || this.lkS.csm == null) {
            return sFVector2;
        }
        switch (this.lkS.csm) {
            case ANIMATED: 
            case SIMPLE_ANIMATED: {
                sFVector2.x = (float)(-Math.PI);
                sFVector2.y = (float)Math.PI;
                break;
            }
            case BOAT: {
                sFVector2.x = 0.0f;
                sFVector2.y = 1.5607964f;
                break;
            }
            case CANNON: 
            case DEATH: 
            case GANKMODE: 
            case GUNTANK: 
            case FIRST_PERSON: 
            case THIRD_PERSON: {
                break;
            }
            case GUNTANK_ALTERNATIVE_VIEW: 
            case MOUNT: {
                sFVector2.x = -0.7853982f;
                sFVector2.y = 1.4707963f;
            }
        }
        return sFVector2;
    }

    private void oP(boolean bl2) {
        assert (this.lkS != null);
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (!this.lkX);
        this.aaM.mY(false);
        switch (this.lkS.csm) {
            case ANIMATED: {
                this.aaM.mY(true);
                this.cmm();
                this.G(this.lkU, true);
                break;
            }
            case BOAT: {
                this.a(this.hBz.cqV(), this.hBz.cqU(), this.hBz.QD());
                this.G(this.lkU, true);
                break;
            }
            case CANNON: {
                this.cmp();
                this.G(this.lkU, false);
                break;
            }
            case DEATH: {
                this.a(this.hBz.cqQ(), 0.3f, 0.5f, 3.5f);
                this.oS(bl2);
                this.G(this.lkU, true);
                if (this.llb == null) break;
                this.llb.bsn();
                break;
            }
            case FIRST_PERSON: {
                this.r(this.hBz.cqQ(), this.hBz.cqR());
                this.oS(bl2);
                this.G(this.lkU, false);
                break;
            }
            case GANKMODE: {
                this.a(this.hBz.cqQ(), 0.3f, 0.5f, 3.5f);
                this.oS(bl2);
                this.G(this.lkU, true);
                break;
            }
            case GUNTANK: {
                this.cmp();
                this.G(this.lkU, false);
                break;
            }
            case GUNTANK_ALTERNATIVE_VIEW: {
                this.a(this.hBz.cqV(), this.hBz.QD(), this.hBz.cqU());
                this.G(this.lkU, true);
                break;
            }
            case MOUNT: {
                this.a(this.hBz.cqV(), this.hBz.cqU(), this.hBz.QD());
                this.G(this.lkU, true);
                break;
            }
            case SIMPLE_ANIMATED: {
                this.aaM.mY(true);
                this.cmn();
                this.G(this.lkU, true);
                break;
            }
            case THIRD_PERSON: {
                this.a(this.hBz.cqQ(), 0.3f, 0.5f, 3.5f);
                this.oS(bl2);
                this.G(this.lkU, true);
                break;
            }
            case BARBER_CAM: {
                SFVector3 sFVector3 = this.hBz.cqQ();
                float f2 = 0.1f;
                float f3 = 0.2f;
                float f4 = 1.3f;
                this.a(sFVector3, 0.1f, 0.2f, 1.3f);
                this.a(bl2, new SFVector3(0.0f, 0.0f, 0.0f), false);
                this.G(this.lkU, true);
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(SFVector3 sFVector3, float f2, float f3, float f4) {
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        hnx hnx2 = (hnx)this.MessageDelegator.ef(2052);
        hnx2.isX = 7195;
        hnx2.ada = this.GUID;
        hnx2.anu = this.acF.getGUID();
        hnx2.wp = bvd.cWY;
        hnx2.bT = this.lkU;
        hnx2.fe = 2040030;
        hnx2.vo = f2;
        hnx2.itc = f3;
        hnx2.itd = f4;
        if (hip.bqA()) {
            assert (this.lkV != null);
            hnx2.isX |= 0x80;
            SFGUID[] sFGUIDArray = new SFGUID[]{this.lkV};
            hnx2.fb = sFGUIDArray;
        }
        hnx2.isY = false;
        hnx2.Active = true;
        hnx2.wq = sFVector3;
        this.hBz.pq(true);
        this.hBz.pt(false);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        this.MessageDelegator.a(hnx2);
    }

    private void cmm() {
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        int[] nArray = new int[]{1};
        SFVector3[] sFVector3Array = new SFVector3[]{new SFVector3()};
        jei[] jeiArray = new jei[]{new jei(0.0f, 0.0f, 0.0f)};
        gup gup2 = (gup)this.MessageDelegator.ef(2053);
        gup2.xC(37);
        gup2.i(this.GUID);
        gup2.ba(this.acF.getGUID());
        gup2.fg(bvd.cWY);
        gup2.J(nArray);
        gup2.f(sFVector3Array);
        gup2.a(jeiArray);
        gup2.xD(nArray[0]);
        this.hBz.pq(true);
        this.hBz.pt(false);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        this.MessageDelegator.a(gup2);
    }

    private void a(SFVector3 sFVector3, float f2, SFGUID sFGUID) {
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        assert (sFGUID != null);
        if (this.lkS.csm != SFCameraManager$CameraControllerTypes.BOAT) {
            hnx hnx2 = (hnx)this.MessageDelegator.ef(2052);
            hnx2.isX = 7179;
            hnx2.ada = this.GUID;
            hnx2.anu = this.acF.getGUID();
            hnx2.wp = bvd.cWY;
            hnx2.bT = sFGUID;
            hnx2.fe = 2040030;
            if (hip.bqA()) {
                assert (this.lkV != null);
                SFGUID[] sFGUIDArray = new SFGUID[]{this.lkU, this.lkV, bvd.i(sFGUID, 3)};
                hnx2.isX |= 0x80;
                hnx2.fb = sFGUIDArray;
            } else {
                SFGUID[] sFGUIDArray = new SFGUID[]{this.lkU};
                hnx2.isX |= 0x80;
                hnx2.fb = sFGUIDArray;
            }
            hnx2.isY = false;
            hnx2.Active = true;
            hnx2.wq = sFVector3;
            hnx2.itc = 0.1f * f2;
            hnx2.itd = f2;
            this.hBz.pt(true);
            this.hBz.pq(false);
            this.lkR = SFCameraManager$ControllerStates.ACTIVE;
            this.MessageDelegator.a(hnx2);
        } else {
            float f3;
            float f4;
            ekt ekt2 = (ekt)this.MessageDelegator.ef(2055);
            ekt2.fqw = 735;
            ekt2.ada = this.GUID;
            ekt2.anu = this.acF.getGUID();
            ekt2.wp = bvd.cWY;
            ekt2.bT = sFGUID;
            ekt2.Active = true;
            ekt2.fe = 2040030;
            this.hBz.pt(true);
            this.hBz.pq(false);
            this.lkR = SFCameraManager$ControllerStates.ACTIVE;
            ekt2.wq = sFVector3;
            ekt2.ws = f4 = f2 * 2.0f;
            ekt2.wr = f3 = f4 * 0.7f;
            ekt2.wv = 1.5707964f;
            ekt2.wu = 0.0f;
            this.MessageDelegator.a(ekt2);
        }
    }

    private void r(SFVector3 sFVector3, SFVector3 sFVector32) {
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        assert (sFVector3 != null);
        assert (sFVector32 != null);
        dcf dcf2 = (dcf)this.MessageDelegator.ef(2056);
        dcf2.nr(2089349);
        dcf2.i(this.GUID);
        dcf2.ba(this.acF.getGUID());
        dcf2.fg(bvd.cWY);
        dcf2.c(this.lkU);
        dcf2.setActive(true);
        dcf2.au(sFVector3);
        dcf2.av(sFVector32);
        dcf2.ez(1.0f);
        dcf2.eA(50.0f);
        dcf2.eB(0.1f);
        dcf2.eC(1.0f);
        dcf2.eD(0.025f);
        dcf2.eE(0.2f);
        dcf2.eF(1.0f);
        dcf2.eG(5.0f);
        this.hBz.pq(true);
        this.hBz.pt(false);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        this.MessageDelegator.a(dcf2);
    }

    private void cmn() {
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        ion ion2 = (ion)this.MessageDelegator.ef(2058);
        ion2.jaJ = 511;
        ion2.ada = this.GUID;
        ion2.anu = this.acF.getGUID();
        ion2.wp = bvd.cWY;
        ion2.Position = this.acF.getPosition();
        ion2.Rotation = this.acF.getRotation();
        ion2.jaK = 0.0f;
        ion2.edO = 15.0f;
        ion2.Acceleration = 20.0f;
        ion2.jaL = false;
        ion2.jaM = 25.0f;
        ion2.jaN = 5.0f;
        ion2.fe = 2040030;
        this.hBz.pq(true);
        this.hBz.pt(false);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        this.MessageDelegator.a(ion2);
    }

    private void a(SFVector3 sFVector3, SFGUID sFGUID, float f2) {
        float f3;
        float f4;
        assert (this.lkS.csm != null);
        assert (this.lkR == SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        assert (sFVector3 != null);
        assert (sFGUID != null);
        ms ms2 = (ms)this.MessageDelegator.ef(2059);
        ms2.wo = 735;
        ms2.ada = this.GUID;
        ms2.anu = this.acF.getGUID();
        ms2.wp = bvd.cWY;
        ms2.bT = sFGUID;
        ms2.Active = true;
        ms2.fe = 2040030;
        this.hBz.pt(true);
        this.hBz.pq(false);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        ms2.wq = sFVector3;
        ms2.ws = f4 = f2;
        ms2.wr = f3 = f4 * 0.3f;
        ms2.wv = 1.5707964f;
        ms2.wu = 0.0f;
        this.hBz.pq(false);
        this.hBz.pt(true);
        this.lkR = SFCameraManager$ControllerStates.ACTIVE;
        this.MessageDelegator.a(ms2);
    }

    private void cmo() {
        assert (this.lkS.csm != null);
        assert (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        jwh jwh2 = (jwh)this.MessageDelegator.ef(2057);
        jwh2.FW(2);
        jwh2.i(this.GUID);
        jwh2.ba(this.acF.getGUID());
        jwh2.fg(bvd.cWY);
        this.MessageDelegator.a(jwh2);
        this.hBz.pq(false);
        this.hBz.pt(false);
        this.lkR = SFCameraManager$ControllerStates.NOT_CREATED;
    }

    private void oQ(boolean bl2) {
        assert (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED);
        this.hBz.pq(!bl2);
        this.hBz.pt(!bl2);
        switch (this.lkS.csm) {
            case CANNON: 
            case GUNTANK: 
            case GUNTANK_ALTERNATIVE_VIEW: 
            case BOAT: 
            case MOUNT: {
                this.hBz.pt(bl2);
                break;
            }
            default: {
                this.hBz.pq(bl2);
            }
        }
        hnx hnx2 = (hnx)this.MessageDelegator.ef(2052);
        hnx2.isX = 2;
        hnx2.ada = this.GUID;
        hnx2.anu = this.acF.getGUID();
        hnx2.wp = bvd.cWY;
        hnx2.Active = bl2;
        this.MessageDelegator.a(hnx2);
        this.lkR = bl2 ? SFCameraManager$ControllerStates.ACTIVE : SFCameraManager$ControllerStates.INACTIVE;
    }

    private void oR(boolean bl2) {
        assert (this.lkS.csm != null);
        assert (this.lkS.csm == SFCameraManager$CameraControllerTypes.FIRST_PERSON || this.lkS.csm == SFCameraManager$CameraControllerTypes.THIRD_PERSON);
        assert (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        dcf dcf2 = (dcf)this.MessageDelegator.ef(2056);
        dcf2.nr(8);
        dcf2.i(this.GUID);
        dcf2.ba(this.acF.getGUID());
        dcf2.fg(bvd.cWY);
        dcf2.fe(bl2);
        this.MessageDelegator.a(dcf2);
    }

    private void mL(SFGUID sFGUID) {
        assert (this.lkS.csm != null);
        assert (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED);
        assert (this.acF != null);
        assert (this.lkU != null);
        hnx hnx2 = (hnx)this.MessageDelegator.ef(2052);
        hnx2.isX = 128;
        hnx2.ada = this.GUID;
        hnx2.anu = this.acF.getGUID();
        hnx2.wp = bvd.cWY;
        hnx2.bT = this.lkU;
        hnx2.fb = new SFGUID[]{sFGUID};
        this.MessageDelegator.a(hnx2);
    }

    private void a(boolean bl2, SFVector3 sFVector3, boolean bl3) {
        assert (!this.lkX);
        assert (this.acF != null);
        assert (this.lkU != null);
        assert (bvd.CameraRelationGUID == null);
        bxk bxk2 = (bxk)this.MessageDelegator.ef(773);
        bxk2.awP = true;
        bxk2.deb = bl3 ? 1 | 0x40 : 1 | 0x80;
        bxk2.ada = this.GUID;
        bxk2.RelationGUID = this.MessageDelegator.DT();
        bxk2.amv = this.lkU;
        bxk2.amw = bvd.cyr;
        bxk2.DeltaPos = this.hBz.cqS();
        bxk2.dee = sFVector3;
        this.MessageDelegator.a(bxk2);
        this.lkX = true;
        this.hBz.pr(true);
        bvd.CameraRelationGUID = bxk2.jh();
        bdf bdf2 = (bdf)this.br(this.lkU);
        if (bdf2 == null) {
            return;
        }
        if (bl2) {
            SFVector3 sFVector32 = bdf2.getRotation().bPb();
            SFVector3 sFVector33 = new SFVector3(0.0f, (float)Math.PI, 0.0f);
            sFVector32.add(sFVector33);
            this.acF.J(new jei(sFVector32));
            len.c(this.aaM.bPW().dy().getGUID(), new jei(sFVector32));
        }
    }

    private void oS(boolean bl2) {
        this.a(bl2, new SFVector3(0.0f, (float)Math.PI, 0.0f), true);
    }

    private void cmp() {
        assert (this.acF != null);
        assert (!this.lkX);
        assert (this.lkU != null);
        assert (this.hBz.QD() != null);
        assert (bvd.CameraRelationGUID == null);
        bxk bxk2 = (bxk)this.MessageDelegator.ef(773);
        bxk2.awP = true;
        bxk2.deb = 1 | 0x100 | 8 | 0x10;
        bxk2.amv = this.hBz.QD();
        bxk2.amw = bvd.cyr;
        bxk2.ada = this.GUID;
        bxk2.RelationGUID = this.MessageDelegator.DT();
        bxk2.DeltaPos = this.hBz.cqV();
        bxk2.dee = this.hBz.cqT().bPb();
        this.MessageDelegator.a(bxk2);
        this.lkX = true;
        this.hBz.ps(true);
        bvd.CameraRelationGUID = bxk2.jh();
    }

    private void cmq() {
        assert (this.acF != null);
        assert (this.lkU != null);
        assert (this.lkX);
        assert (bvd.CameraRelationGUID != null);
        bxk bxk2 = (bxk)this.MessageDelegator.ef(773);
        bxk2.awP = true;
        bxk2.deb = 32;
        bxk2.ada = this.GUID;
        bxk2.amv = this.lkU;
        bxk2.amw = bvd.cyr;
        bxk2.RelationGUID = bvd.CameraRelationGUID;
        this.MessageDelegator.a(bxk2);
        this.lkX = false;
        this.hBz.pr(false);
        this.hBz.ps(false);
        bvd.CameraRelationGUID = null;
    }

    public void bnA() {
        if (this.lkX || this.llc == null) {
            return;
        }
        this.acF.i(this.llc, this.lld.bPb());
    }

    public void bnB() {
        if (this.lkX) {
            return;
        }
        this.llc = this.acF.getPosition();
        this.lld = this.acF.getRotation();
    }

    public void a(fdk fdk2) {
        assert (this.acF != null);
        assert (fdk2 != null);
        int n2 = fdk2.getType();
        if (n2 == crm.dXr) {
            this.a(new SFVector3(0.0f, 0.0f, 1.0f), -4.0f, 1.5f, new SFVector3(0.0f, (float)(-Math.PI), 0.0f));
        } else if (n2 == crm.dXs) {
            this.a(new SFVector3(0.0f, 0.0f, 1.0f), 4.0f, 1.5f, new SFVector3(0.0f, 0.0f, 0.0f));
        } else if (n2 == crm.dXt) {
            this.a(new SFVector3(1.0f, 0.0f, 0.0f), 4.0f, 1.5f, new SFVector3(0.0f, 1.5707964f, 0.0f));
        } else if (n2 == crm.dXu) {
            this.a(new SFVector3(1.0f, 0.0f, 0.0f), -4.0f, 1.5f, new SFVector3(0.0f, -1.5707964f, 0.0f));
        } else if (n2 == crm.dWH) {
            assert (this.acF != null);
            assert (this.lkU != null);
            if (this.lkR != SFCameraManager$ControllerStates.NOT_CREATED || this.lkX) {
                this.lkT.FO |= 0x10;
                hiv hiv2 = (hiv)this.MessageDelegator.br(bvd.cWV);
                hiv2.bqT();
            } else {
                assert (this.lkS.csm != null);
                this.a(this.lkS.csm);
                hiv hiv3 = (hiv)this.MessageDelegator.br(bvd.cWV);
                hiv3.bqQ();
            }
        } else {
            return;
        }
    }

    public void jW(float f2) {
        float f3 = ajr.aDu;
        f3 = f2 > 0.0f ? (f3 += ajr.aDq) : (f3 -= ajr.aDq);
        if (f3 > ajr.aDo) {
            f3 = ajr.aDo;
        } else if (f3 < 0.0f) {
            f3 = 1.0f;
        }
        ajr.aDu = f3;
    }

    private kof br(SFGUID sFGUID) {
        assert (sFGUID != null);
        return this.MessageDelegator.aKm().bkz().br(sFGUID);
    }

    private void o(SFVector3 sFVector3, jei jei2) {
        aka aka2 = (aka)this.MessageDelegator.a(2049, this.GUID, bvd.cyr);
        aka2.dZ(12);
        aka2.setPosition(sFVector3);
        aka2.setRotation(jei2);
        this.MessageDelegator.x(aka2);
    }

    private void a(SFVector3 sFVector3, float f2, float f3, SFVector3 sFVector32) {
        bdf bdf2 = (bdf)this.br(this.lkU);
        if (bdf2 == null) {
            return;
        }
        SFVector3 sFVector33 = bdf2.getPosition();
        jei jei2 = bdf2.getRotation();
        jei2.bOZ();
        eii eii2 = new eii(jei2);
        sFVector3 = eii2.aK(sFVector3);
        sFVector3.normalize();
        sFVector3.scale(f2);
        sFVector3.y = f3;
        sFVector33.add(sFVector3);
        SFVector3 sFVector34 = bdf2.getRotation().bPb();
        sFVector34.y += (float)Math.PI;
        sFVector34.add(sFVector32);
        this.o(sFVector33, new jei(sFVector34));
    }

    public void jX(float f2) {
        if (this.lkS == null) {
            return;
        }
        if (this.lkS.csm == null) {
            return;
        }
        switch (this.lkS.csm) {
            case BOAT: {
                ekt ekt2 = (ekt)this.MessageDelegator.ef(2055);
                ekt2.fqw = 1024;
                ekt2.ada = this.GUID;
                ekt2.anu = this.acF.getGUID();
                ekt2.wp = bvd.cWY;
                ekt2.wx += f2;
                this.MessageDelegator.a(ekt2);
                break;
            }
            case GUNTANK_ALTERNATIVE_VIEW: {
                ms ms2 = (ms)this.MessageDelegator.ef(2059);
                ms2.wo = 1024;
                ms2.ada = this.GUID;
                ms2.anu = this.acF.getGUID();
                ms2.wp = bvd.cWY;
                ms2.wx += f2;
                this.MessageDelegator.a(ms2);
                break;
            }
            case MOUNT: 
            case THIRD_PERSON: {
                hnx hnx2 = (hnx)this.MessageDelegator.ef(2052);
                hnx2.isX = 8192;
                hnx2.ada = this.GUID;
                hnx2.anu = this.acF.getGUID();
                hnx2.wp = bvd.cWY;
                hnx2.wx += f2;
                this.MessageDelegator.a(hnx2);
                break;
            }
        }
    }
}

