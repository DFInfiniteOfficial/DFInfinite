// override_ui: copied from Source/java_1048debug/yg.java (SFFirstPersonViewManager) 2026-10-22; edits marked
// "third-person aim": the first-person hands overlay (bow / magic / grenade hands, attached to the camera) is hidden
// while the camera is the third-person controller and shown again when it is first person.
/*
 * Decompiled with CFR 0.152.
 */
import java.util.Map;
import spenefett.gamelogic.framework.object.meshobject.SFMeshObjectConstants$MeshTypes;
import spenefett.gamelogic.framework.object.physicalobject.creature.player.SFFirstPersonViewManager$FirstPersonModes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class yg
extends aay {
    private static final boolean bX = false;
    private String XI = "human_f_hands.xml";
    public final int[] XJ = new int[]{0, 0, 130, 139, 148};
    public final int[] XK = new int[]{0, 0, 130, 139, 148};
    public final int[] XL = new int[]{0, 0, 131, 133, 150};
    public final int[] XM = new int[]{0, 0, 128, 137, 146};
    public final int[] XN = new int[]{0, 0, 129, 138, 147};
    public final int[] XO = new int[]{0, 0, 153, 152, 151};
    public final int[] XP = new int[]{0, 0, 127, 136, 145};
    private boolean XQ = false;
    private SFGUID XR;
    private SFGUID XS;
    private SFVector3 XT = new SFVector3(-0.015f, -0.28f, -0.06f);
    private SFVector3 XU = new SFVector3((double)-0.21f, 0.0, 0.0);
    private boolean XV = false;
    private boolean XW = false;
    private boolean XX = false;
    private boolean XY = false;
    private fiq XZ;
    private fiq Ya;
    private boolean Yb = false;
    private SFFirstPersonViewManager$FirstPersonModes Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_UNARMED;
    private double Yd = 0.0;
    private double Ye = 0.0;
    private double Yf = 0.0;
    private double Yg = 0.0;
    private final double Yh = 0.5;
    private boolean vJ = true;
    private int Yi = 10;
    private boolean Yj = false;
    private final boolean Yk = false;
    private Map Yl = null;
    igg Ym = null;
    private final double Yn = 60.0;
    private double Yo = 0.0;
    private double Yp;
    private boolean Yq;
    private int Yr;
    private int Ys;
    public static boolean Yt;
    private boolean Yu = false;
    private double Yv = 0.0;
    private double Yw = 1.0;
    private boolean Yx = false;
    private li ShaderMaterialRequest = null;

    @Override
    public void initialize() {
        this.Yv = this.MessageDelegator.yx().TotalTime;
        if (!this.Initialized) {
            super.initialize();
            this.Yl = ezk.iG("animations/" + this.XI);
            assert (this.Yl != null);
            this.Initialized = true;
        }
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        assert (this.Initialized);
        this.dfHandsTick();
        DfShoulderCam.tick();   // third-person aim: over-the-shoulder view while aiming (section 9)
        DfFov.tick();   // field of view (Source/notes/fov.md): re-sends the FOV after a new camera object
        if (this.Yu && sFGameTime.TotalTime > this.Yv + this.Yw) {
            dkh.c(0, "SFFirstPersonViewManager", "doTick() HandsMesh = " + this.XI);
            this.Yv = sFGameTime.TotalTime;
        }
        if (Yt) {
            Yt = false;
            if (this.Yb) {
                this.ql();
            }
        }
        if (this.vJ) {
            --this.Yi;
            if (this.Yi > 0) {
                return;
            }
            this.qq();
            this.vJ = false;
        } else {
            this.qk();
        }
        if (this.Yb && this.Yq) {
            if (this.Yo == 0.0) {
                this.Yo = 60.0 + 60.0 * Math.random();
            }
            if (sFGameTime.TotalTime > this.Yp + this.Yo) {
                this.Yp = sFGameTime.TotalTime;
            }
        }
        if (this.XW && this.b(this.XZ)) {
            this.XW = false;
        }
        if (this.XX && this.b(this.Ya)) {
            this.XX = false;
        }
        if (this.XY) {
            this.qo();
        }
        if (this.Yd != 0.0 && sFGameTime.TotalTime >= this.Yd) {
            this.Yd = 0.0;
            this.b(this.XZ);
        }
        if (this.Ym == null) {
            this.Ym = (igg)this.MessageDelegator.br(this.XR);
            if (this.Ym != null) {
                this.Ym.ma(false);
            }
        }
        if (this.Ye != 0.0 && this.Ye + this.Yf <= sFGameTime.TotalTime) {
            this.Ye = 0.0;
            switch (this.Yr) {
                case 2: 
                case 7: {
                    return;
                }
            }
            if (!this.XQ) {
                int n2;
                if (!this.Yj) {
                    this.cG(this.XK[this.Yc.ordinal()]);
                } else if (this.Ym != null && (n2 = this.XJ[this.Yc.ordinal()]) != 0) {
                    this.Ym.Ch(n2);
                }
            }
        }
        if (this.Yg != 0.0 && this.Yg <= sFGameTime.TotalTime) {
            this.qm();
            this.Yg = 0.0;
        }
    }

    private void qk() {
        if (this.Ym == null) {
            return;
        }
        if (this.Ym.Jr() == null) {
            return;
        }
        if (this.acE == null) {
            return;
        }
        if (this.acE.vK() == null) {
            return;
        }
        if (this.acE.vK().ED() == null) {
            return;
        }
        if (this.acE.vK().ED().bYk() == null) {
            return;
        }
        if (this.acE.vK().baY() == null) {
            return;
        }
        if (this.ShaderMaterialRequest == null) {
            this.ShaderMaterialRequest = (li)this.MessageDelegator.ef(3589);
        }
        float f2 = this.acE.vK().baY().q(352);
        float f3 = this.acE.vK().baY().ps(352);
        float f4 = f2 / f3;
        if ((f4 = 1.0f - f4) > 1.0f) {
            f4 = 1.0f;
        }
        if (f4 < 0.0f) {
            f4 = 0.0f;
        }
        SFColorRGBA sFColorRGBA = this.acE.vK().ED().bYk();
        this.ShaderMaterialRequest.i(this.getGUID());
        this.ShaderMaterialRequest.c(this.Ym.Jr());
        this.ShaderMaterialRequest.dK(0);
        this.ShaderMaterialRequest.aL(0);
        this.ShaderMaterialRequest.aK(40);
        lkp lkp2 = new lkp(sFColorRGBA.a, sFColorRGBA.r, sFColorRGBA.g, sFColorRGBA.b);
        lkp lkp3 = new lkp(f4, f4, 1.0f, 1.0f);
        this.ShaderMaterialRequest.b(lkp2);
        this.ShaderMaterialRequest.a(lkp3);
        this.MessageDelegator.a(this.ShaderMaterialRequest);
    }

    public void cD(int n2) {
        this.XI = lft.Jq(n2);
    }

    @Override
    public aay bF() {
        yg yg2 = new yg();
        yg2.XI = this.XI;
        return yg2;
    }

    @Override
    public void cleanUp() {
        this.Yg = 0.0;
        if (this.MessageDelegator != null) {
            if (this.XZ != null) {
                this.c(this.XZ);
                this.d(this.XZ);
                this.XZ = null;
            }
            if (this.Ya != null) {
                this.c(this.Ya);
                this.d(this.Ya);
                this.Ya = null;
            }
            if (this.XR != null) {
                this.MessageDelegator.bv(this.XR);
                if (this.XS != null) {
                    lln lln2 = (lln)this.MessageDelegator.ef(772);
                    lln2.i(this.GUID);
                    lln2.Lt(2);
                    lln2.setActive(false);
                    lln2.setDeltaPos(new SFVector3());
                    lln2.setDeltaRot(new jei());
                    lln2.bh(this.acF.getGUID());
                    lln2.bi(this.XR);
                    lln2.G(this.XS);
                    this.MessageDelegator.a(lln2);
                    this.XS = null;
                }
                this.XR = null;
            }
        }
        super.cleanUp();
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        int n2 = sFMessageBase.caC();
        switch (n2) {
            case 6146: {
                this.d((ejw)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void d(ejw ejw2) {
        gcu gcu2 = ejw2.aDe;
        this.MessageDelegator.a(gcu2);
        this.XZ.gS(gcu2.getGUID());
    }

    @Override
    public void ql() {
        this.Yb = false;
        this.Yg = this.MessageDelegator.yx().TotalTime + 0.5;
        this.qr();
        this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_UNARMED;
    }

    private void qm() {
        this.Yg = 0.0;
        if (this.MessageDelegator != null) {
            if (this.XZ != null) {
                this.c(this.XZ);
                this.d(this.XZ);
                this.XZ = null;
            }
            if (this.Ya != null) {
                this.c(this.Ya);
                this.d(this.Ya);
                this.Ya = null;
            }
            this.qp();
            this.qr();
            this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_UNARMED;
        }
    }

    @Override
    public void d(SFGUID sFGUID, int n2) {
        if (this.Yg != 0.0) {
            this.Yg = 0.0;
            this.qm();
        }
        cex cex2 = (cex)hsj.bvJ().pi(n2);
        String string = null;
        if (cex2 != null && this.acE != null && this.MessageDelegator != null) {
            string = cex2.bv();
            if (string != null) {
                imm imm2 = this.acE.vK().atA();
                switch (imm2.bGh()) {
                    case MAGIC_STAFF: {
                        if (this.XZ == null) {
                            dqc dqc2 = (dqc)this.Yl.get("AttachPoint FP Hands Hum_f Staff");
                            assert (dqc2 != null);
                            this.XZ = new fiq(this);
                            this.XZ.jb(dqc2.oo());
                            this.XZ.gS(this.MessageDelegator.DT());
                            this.XZ.jc(string);
                            this.XZ.bd(dqc2.getRotation());
                            this.XZ.be(dqc2.kD());
                            this.a(this.XZ);
                            this.XW = true;
                            this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_MAGIC;
                            break;
                        }
                        dkh.c(5, this.getClass().getSimpleName(), "notifyViewModeChanged() : Cannot double-attach!");
                        break;
                    }
                    case BOW: {
                        if (this.Ya != null) break;
                        dqc dqc3 = (dqc)this.Yl.get("AttachPoint FP Hands Hum_f Bow");
                        assert (dqc3 != null);
                        this.Ya = new fiq(this);
                        this.Ya.jb(dqc3.oo());
                        this.Ya.gS(this.MessageDelegator.DT());
                        this.Ya.jc(string);
                        this.Ya.bd(dqc3.getRotation());
                        this.Ya.be(dqc3.kD());
                        this.a(this.Ya);
                        this.XX = true;
                        this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_BOW;
                        this.qn();
                        this.a(this.XZ, false);
                        break;
                    }
                    case THROWABLE_WEAPON: {
                        if (this.XZ != null) break;
                        dqc dqc4 = (dqc)this.Yl.get("AttachPoint FP Hands Hum_f Grenade");
                        assert (dqc4 != null);
                        this.XZ = new fiq(this);
                        this.XZ.jb(dqc4.oo());
                        this.XZ.gS(this.MessageDelegator.DT());
                        this.XZ.jc(string);
                        this.XZ.bd(dqc4.getRotation());
                        this.XZ.be(dqc4.kD());
                        this.a(this.XZ);
                        this.XW = true;
                        this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_GRENADE;
                        break;
                    }
                    case NATURAL_BOW: {
                        this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_BOW;
                        break;
                    }
                    case NATURAL_MAGIC_STAFF: {
                        this.Yc = SFFirstPersonViewManager$FirstPersonModes.FP_MODE_MAGIC;
                        break;
                    }
                    case NATURAL_MELEE: {
                        return;
                    }
                    default: {
                        return;
                    }
                }
                this.qo();
                this.qs();
            } else {
                String string2 = "MeshDescriptionFilename is null!";
                dkh.c(5, this.getClass().getSimpleName(), "createNewMeshForResource() : " + string2);
                assert (false) : string2;
            }
        } else {
            String string3 = "ResourceListItem is null!";
            dkh.c(5, this.getClass().getSimpleName(), "createNewMeshForResource() : " + string3 + ", ItemGUID = " + sFGUID + ", ItemResourceType = " + n2);
        }
    }

    private void qn() {
        if (this.XZ != null) {
            return;
        }
        assert (this.XZ == null) : "Right Hand resource is not null!";
        int n2 = this.rr();
        cex cex2 = (cex)hsj.bvJ().pi(n2);
        if (cex2 != null) {
            String string = cex2.bv();
            if (string != null) {
                dqc dqc2 = (dqc)this.Yl.get("AttachPoint FP Hands Hum_f Arrow");
                assert (dqc2 != null);
                this.XZ = new fiq(this);
                this.XZ.jb(dqc2.oo());
                this.XZ.gS(this.MessageDelegator.DT());
                this.XZ.jc(string);
                this.XZ.bd(dqc2.getRotation());
                this.XZ.be(dqc2.kD());
                this.a(this.XZ);
            } else {
                dkh.c(5, this.getClass().getSimpleName(), "notifyItemUnsheathed() : AmmoMeshDescriptionFilename is null!");
            }
        } else {
            dkh.c(5, this.getClass().getSimpleName(), "notifyItemUnsheathed() : Ammo ResourceListItem  = null, for AmmotResourceType = " + n2);
        }
    }

    private void a(fiq fiq2) {
        bdf bdf2 = pj.a(SFMeshObjectConstants$MeshTypes.MESH_FOR_ITEM);
        bdf2.setGUID(fiq2.aPo());
        bdf2.setFileName(fiq2.aPs());
        this.MessageDelegator.a(bdf2);
        fiq.a(fiq2, bdf2);
    }

    @Override
    public void aq(boolean bl2) {
        if (bl2) {
            switch (this.Yc) {
                case FP_MODE_BOW: 
                case FP_MODE_GRENADE: 
                case FP_MODE_MAGIC: {
                    this.Yb = true;
                    break;
                }
                default: {
                    dkh.c(0, "SFFirstPersonViewManager", "notifyViewModeChanged() Not changinh to TRUE. FP Mode = " + (Object)((Object)this.Yc));
                    break;
                }
            }
        } else {
            this.Yb = false;
        }
    }

    private boolean b(fiq fiq2) {
        boolean bl2 = false;
        if (fiq2 != null && !fiq2.aPq()) {
            fiq2.iI(this.ay(fiq2.aPo()));
            if (!fiq2.aPq()) {
                return bl2;
            }
        }
        if (fiq2 != null && fiq2.aPo() != null && fiq2.aPp() == null) {
            fiq2.gT(this.MessageDelegator.DT());
            hgf hgf2 = (hgf)this.MessageDelegator.ef(775);
            hgf2.ey(true);
            hgf2.ze(1);
            hgf2.ac(false);
            SFVector3 sFVector3 = fiq2.aPt();
            if (sFVector3 == null) {
                sFVector3 = new SFVector3();
            }
            hgf2.bU(sFVector3);
            SFVector3 sFVector32 = fiq2.aPu();
            if (sFVector32 == null) {
                sFVector32 = new SFVector3();
            }
            hgf2.bT(sFVector32);
            hgf2.setScale(new SFVector3(1.0f, 1.0f, 1.0f));
            hgf2.bd(fiq2.aPr());
            hgf2.bh(this.XR);
            hgf2.bi(fiq2.aPo());
            hgf2.G(fiq2.aPp());
            hgf2.i(this.GUID);
            this.MessageDelegator.a(hgf2);
            bl2 = true;
        }
        return bl2;
    }

    private void c(fiq fiq2) {
        if (fiq2 != null && fiq2.aPo() != null && fiq2.aPp() != null) {
            if (fiq2.aPp() != null) {
                hgf hgf2 = (hgf)this.MessageDelegator.ef(775);
                hgf2.ze(2);
                hgf2.ac(false);
                hgf2.bU(new SFVector3());
                hgf2.bT(new SFVector3());
                hgf2.bd(fiq2.aPr());
                hgf2.bh(this.XR);
                hgf2.bi(fiq2.aPo());
                hgf2.G(fiq2.aPp());
                hgf2.i(this.GUID);
                hgf2.mP(true);
                this.MessageDelegator.a(hgf2);
                this.MessageDelegator.gA(fiq2.aPp());
                fiq2.gT(null);
            }
        } else {
            dkh.c(5, this.getClass().getSimpleName(), "unAttachItemFromHand() : Could not UnAttach. ResourceItemData = " + fiq2);
        }
    }

    private void a(fiq fiq2, boolean bl2) {
        this.dfItemSet(fiq2, bl2);   // third-person aim: remember what first person wants
        if (fiq2 != null && fiq2.aPo() != null && fiq2.aPp() != null && fiq2.aPp() != null) {
            bdf bdf2 = fiq.e(fiq2);
            bdf2.aK(bl2 && !this.dfThird);   // third-person aim: items stay hidden in third person
        }
    }

    private void d(fiq fiq2) {
        this.MessageDelegator.bv(fiq2.aPo());
    }

    private void qo() {
        if (!this.XV) {
            this.XV = this.ay(this.XR);
            if (!this.XV) {
                this.XY = true;
                return;
            }
            this.XY = false;
        }
        if (hip.bqz() || hip.bqA()) {
            if (this.acF != null && this.XR != null) {
                lln lln2 = (lln)this.MessageDelegator.ef(772);
                lln2.i(this.GUID);
                if (this.XS == null) {
                    lln2.Lt(1);
                    this.XS = this.MessageDelegator.DT();
                } else {
                    lln2.Lt(28);
                }
                lln2.setActive(true);
                lln2.setDeltaPos(this.XT);
                lln2.setDeltaRot(new jei(this.XU));
                lln2.bh(this.acF.getGUID());
                lln2.bi(this.XR);
                lln2.G(this.XS);
                this.MessageDelegator.a(lln2);
                this.ar(true);
            } else {
                dkh.c(4, this.getClass().getSimpleName(), "setupFirstPersonObjectsAndRelations() : CameraObject = " + this.acF + ", FirstPersonHandsAnimationGUID = " + this.XR);
            }
        } else {
            dkh.c(4, this.getClass().getSimpleName(), "setupFirstPersonObjectsAndRelations() : not Client Version");
        }
    }

    private void qp() {
        if (!this.Yb) {
            return;
        }
        if (this.XV && hip.bqz() || hip.bqA()) {
            if (this.XS != null && this.acF != null && this.XR != null) {
                lln lln2 = (lln)this.MessageDelegator.ef(772);
                lln2.i(this.GUID);
                lln2.Lt(16);
                lln2.setActive(false);
                lln2.setDeltaPos(new SFVector3());
                lln2.setDeltaRot(new jei());
                lln2.bh(this.acF.getGUID());
                lln2.bi(this.XR);
                lln2.G(this.XS);
                this.MessageDelegator.a(lln2);
                this.ar(false);
            } else {
                dkh.c(0, this.getClass().getSimpleName(), "removeFirstPersonObjectsAndRelations() : \nFirstPersonViewActive = " + this.Yb + "\n\n");
                dkh.c(4, this.getClass().getSimpleName(), "removeFirstPersonObjectsAndRelations() : CameraToObjectRelationGUID = " + this.XS + ", CameraObject = " + this.acF + ", FirstPersonHandsAnimationGUID = " + this.XR);
            }
        } else {
            dkh.c(4, this.getClass().getSimpleName(), "removeFirstPersonObjectsAndRelations() : not Client Version");
        }
    }

    private void ar(boolean bl2) {
        this.dfWant = bl2;
        this.dfWantKnown = true;
        boolean dfTp = DfAim.cameraThirdPerson();
        jjx jjx2 = (jjx)this.MessageDelegator.a(1029, this.GUID, this.XR);
        jjx2.Fs(2);
        jjx2.setVisible(bl2 && !dfTp);   // third-person aim: no first-person hands in third person
        this.MessageDelegator.w(jjx2);
        if (dfTp && bl2) {
            this.dfThird = true;
            this.dfApply(true, true);   // the relation was just (re)made at the camera: move it away again
        }
    }

    // third-person aim: the hands overlay (and the bow / staff / arrow meshes attached to it) hangs on the camera
    // through the relation XS. A visibility message alone did not hide it in the live client (2026-10-23, owner's
    // screenshots 44/45: hands + bow drawn over the third-person view), so while the camera is third person the
    // camera->hands relation is moved DF_AWAY metres from the camera (out of every view frustum) AND the meshes are
    // sent invisible straight to the renderer (bdf.aK -> 1028); both are re-asserted every DF_REASSERT ticks and
    // undone exactly (the game's own DeltaPos XT / DeltaRot XU, the visibility first person asked for) when the
    // camera is first person again.
    private static final SFVector3 DF_AWAY = new SFVector3(0.0f, -500.0f, -500.0f);
    private static final int DF_REASSERT = 15;
    private boolean dfWant = false;
    private boolean dfWantKnown = false;
    private boolean dfThird = false;
    private boolean dfMoved = false;
    private int dfTicks = 0;
    private int dfLogged = 0;
    private fiq dfRefXZ = null;
    private boolean dfWantXZ = true;
    private fiq dfRefYa = null;
    private boolean dfWantYa = true;

    private void dfHandsTick() {
        if (this.XR == null || this.MessageDelegator == null) {
            return;
        }
        boolean bl2 = DfAim.cameraThirdPerson();
        boolean changed = bl2 != this.dfThird;
        this.dfThird = bl2;
        if (bl2) {
            if (changed || ++this.dfTicks >= DF_REASSERT) {
                this.dfTicks = 0;
                this.dfApply(true, changed);
            }
        } else if (changed) {
            this.dfTicks = 0;
            this.dfApply(false, true);
        }
    }

    private void dfApply(boolean third, boolean log) {
        boolean relation = false;
        boolean hands = false;
        int items = 0;
        try {
            if (this.XS != null && this.acF != null && this.XV && (third || this.dfMoved)) {
                lln lln2 = (lln)this.MessageDelegator.ef(772);
                lln2.i(this.GUID);
                lln2.Lt(28);
                lln2.setActive(true);
                lln2.setDeltaPos(third ? DF_AWAY : this.XT);
                lln2.setDeltaRot(new jei(this.XU));
                lln2.bh(this.acF.getGUID());
                lln2.bi(this.XR);
                lln2.G(this.XS);
                this.MessageDelegator.a(lln2);
                this.dfMoved = third;
                relation = true;
            }
            bdf bdf2 = (bdf)this.MessageDelegator.br(this.XR);
            if (bdf2 != null && bdf2.isReadyToRun() && (third || this.dfWantKnown)) {
                bdf2.aK(third ? false : this.dfWant);
                hands = true;
            }
            items += this.dfItem(this.XZ, third);
            items += this.dfItem(this.Ya, third);
        } catch (Throwable throwable) {
            dkh.c(4, "DfAim", "first-person hands " + (third ? "hide" : "restore") + " failed: " + throwable);
        }
        if (log && this.dfLogged < 20) {
            ++this.dfLogged;
            dkh.c(4, "DfAim", "first-person hands " + (third ? "HIDDEN (third-person camera)" : "RESTORED (first-person camera)") + ": relation moved=" + relation + " (XS=" + this.XS + ", ready=" + this.XV + "), hands visibility sent=" + hands + ", item meshes=" + items + ", FP view active=" + this.Yb + ", mode=" + (Object)((Object)this.Yc));
        }
    }

    private int dfItem(fiq fiq2, boolean third) {
        if (fiq2 == null || fiq2.aPo() == null || fiq2.aPp() == null) {
            return 0;
        }
        bdf bdf2 = fiq.e(fiq2);
        if (bdf2 == null || !bdf2.isReadyToRun()) {
            return 0;
        }
        bdf2.aK(third ? false : this.dfItemWant(fiq2));
        return 1;
    }

    private boolean dfItemWant(fiq fiq2) {
        if (fiq2 == this.dfRefXZ) {
            return this.dfWantXZ;
        }
        if (fiq2 == this.dfRefYa) {
            return this.dfWantYa;
        }
        return true;
    }

    private void dfItemSet(fiq fiq2, boolean bl2) {
        if (fiq2 == null) {
            return;
        }
        if (fiq2 == this.XZ) {
            this.dfRefXZ = fiq2;
            this.dfWantXZ = bl2;
        } else if (fiq2 == this.Ya) {
            this.dfRefYa = fiq2;
            this.dfWantYa = bl2;
        }
    }

    /** third-person aim: mirror a first-person skill animation (bow_load / bow_fire / magic_*) onto the body */
    private void dfBody(int n2, float f2) {
        if (!this.dfThird || n2 == 0 || this.acE == null || this.MessageDelegator == null) {
            return;
        }
        try {
            knc dll2 = this.acE.vK();
            if (dll2 == null || dll2.bu() == null) {
                return;
            }
            jgp jgp2 = (jgp)this.MessageDelegator.a(7425, this.GUID, dll2.bu().getGUID());
            jgp2.jzv = n2;
            jgp2.abQ = f2;
            this.MessageDelegator.w(jgp2);
            if (this.dfLogged < 20) {
                ++this.dfLogged;
                dkh.c(4, "DfAim", "third-person body animation " + byg.ku(n2) + " (" + n2 + ")");
            }
        } catch (Throwable throwable) {
            dkh.c(4, "DfAim", "third-person body animation failed: " + throwable);
        }
    }

    private void dfBodyStop(int n2) {
        if (!this.dfThird || this.acE == null || this.MessageDelegator == null) {
            return;
        }
        try {
            knc dll2 = this.acE.vK();
            if (dll2 == null || dll2.bu() == null) {
                return;
            }
            glv glv2 = (glv)this.MessageDelegator.a(7426, this.GUID, dll2.bu().getGUID());
            glv2.hsu = n2;
            this.MessageDelegator.w(glv2);
        } catch (Throwable throwable) {
            dkh.c(4, "DfAim", "third-person body animation stop failed: " + throwable);
        }
    }

    private void qq() {
        this.XR = this.MessageDelegator.DT();
        iqx iqx2 = (iqx)this.MessageDelegator.a(11521, this.GUID, bvd.cUQ);
        iqx2.aL("xml-files/object/animation/" + this.XI);
        iqx2.aH(this.XR);
        iqx2.kr(true);
        iqx2.setServerObject(false);
        if (this.acF != null) {
            iqx2.setPosition(this.acF.getPosition());
        } else {
            dkh.c(4, "SFFirstPersonViewManager", "setupFirstPersonAnimations() No CameraObject Found!");
            iqx2.setPosition(new SFVector3());
        }
        iqx2.setRotation(new SFVector3());
        iqx2.d(SFMeshObjectConstants$MeshTypes.FIRST_PERSON_HANDS);
        this.MessageDelegator.w(iqx2);
    }

    @Override
    public void a(cyu cyu2, float f2) {
        this.Yq = false;
        if (!this.Yb) {
            return;
        }
        if (this.Yc == SFFirstPersonViewManager$FirstPersonModes.FP_MODE_UNARMED) {
            return;
        }
        switch (cyu2.oG()) {
            case 983046: 
            case 983047: 
            case 983049: 
            case 983050: 
            case 983051: 
            case 983053: 
            case 983072: 
            case 983076: {
                break;
            }
            case 0x10000E: 
            case 0x10000F: 
            case 0x100012: 
            case 1048616: 
            case 1048617: 
            case 1048620: {
                break;
            }
            case 65539: 
            case 65540: 
            case 65566: {
                break;
            }
            case 167772277: {
                if (this.XZ != null) {
                    this.XW = true;
                    this.a(this.XZ, true);
                }
                this.b(cyu2.oG(), f2);
                this.dfBody(cyu2.oG(), f2);   // third-person aim
                this.Yj = true;
                break;
            }
            case 0x2000072: {
                this.b(cyu2.oG(), f2);
                this.dfBody(cyu2.oG(), f2);   // third-person aim
                this.Yj = true;
                break;
            }
            case 0x3000077: {
                this.b(cyu2.oG(), f2);
                this.dfBody(cyu2.oG(), f2);   // third-person aim
                if (this.XZ != null) {
                    this.c(this.XZ);
                    if (this.XZ != null) {
                        this.a(this.XZ, false);
                    }
                }
                this.Yj = false;
                break;
            }
            case 33554547: 
            case 33554548: 
            case 33554638: 
            case 33554639: 
            case 0x20000D0: 
            case 33554783: 
            case 33554784: 
            case 33554785: {
                this.b(cyu2.oG(), f2);
                this.dfBody(cyu2.oG(), f2);   // third-person aim
                this.Yj = false;
                break;
            }
            case 149: {
                this.b(cyu2.oG(), f2);
                this.dfBody(cyu2.oG(), f2);   // third-person aim
                this.Yj = false;
                break;
            }
            default: {
                dkh.c(4, this.getClass().getSimpleName(), "startSkillAnimation() : Unknown State = " + cyu2.oG() + ", Name: " + cyu2.oI());
                if (!this.Yj) break;
                return;
            }
        }
    }

    @Override
    public void b(cyu cyu2) {
        switch (cyu2.oG()) {
            case 0x2000072: 
            case 167772277: {
                this.Yj = false;
                break;
            }
        }
        glv glv2 = (glv)this.MessageDelegator.a(7426, this.GUID, this.XR);
        glv2.hsu = cyu2.oG();
        this.MessageDelegator.x(glv2);
        this.dfBodyStop(cyu2.oG());   // third-person aim
    }

    @Override
    public void cE(int n2) {
        this.Ys = n2;
        switch (this.Yr) {
            case 2: 
            case 7: {
                return;
            }
        }
        this.Yq = false;
        int n3 = 0;
        if (this.Ys == 1) {
            this.Yp = this.MessageDelegator.yx().TotalTime;
            this.Yq = true;
            this.Yo = 0.0;
            this.XQ = false;
            this.Ye = this.Yp;
            if (this.Yj) {
                if (this.Ym != null) {
                    int n4 = this.XJ[this.Yc.ordinal()];
                    if (n4 != 0) {
                        this.Ym.Ch(n4);
                    }
                } else {
                    dkh.c(4, this.getClass().getSimpleName(), "startSkillAnimation() : HandsMesh is null!");
                }
            }
        } else if (this.Ys == 2) {
            if (this.Yj) {
                if (this.Ym != null) {
                    int n5 = this.XM[this.Yc.ordinal()];
                    if (n5 != 0) {
                        this.Ym.Ch(n5);
                    }
                } else {
                    dkh.c(4, this.getClass().getSimpleName(), "startSkillAnimation() : HandsMesh is null!");
                }
                return;
            }
            if (this.Ye == 0.0) {
                n3 = this.XM[this.Yc.ordinal()];
            }
            this.XQ = true;
        } else if (this.Ys == 3) {
            if (this.Yj) {
                if (this.Ym != null) {
                    int n6 = this.XN[this.Yc.ordinal()];
                    if (n6 != 0) {
                        this.Ym.Ch(n6);
                    }
                } else {
                    dkh.c(4, this.getClass().getSimpleName(), "startSkillAnimation() : HandsMesh is null!");
                }
                return;
            }
            if (this.Ye == 0.0) {
                n3 = this.XN[this.Yc.ordinal()];
            }
            this.XQ = true;
        } else if (this.Ys == 4) {
            if (this.Yj) {
                if (this.Ym != null) {
                    int n7 = this.XO[this.Yc.ordinal()];
                    if (n7 != 0) {
                        this.Ym.Ch(n7);
                    }
                } else {
                    dkh.c(4, this.getClass().getSimpleName(), "startSkillAnimation() : HandsMesh is null!");
                }
                return;
            }
            if (this.Ye == 0.0) {
                n3 = this.XO[this.Yc.ordinal()];
            }
            this.XQ = true;
        }
        if (n3 != 0 && !this.Yj && this.Yb) {
            this.cG(n3);
        }
    }

    @Override
    public void cF(int n2) {
        this.Yr = n2;
        switch (this.Yr) {
            case 2: 
            case 7: {
                int n3;
                if (!this.Yj) {
                    this.cG(this.XP[this.Yc.ordinal()]);
                    break;
                }
                if (this.Ym == null || (n3 = this.XP[this.Yc.ordinal()]) == 0) break;
                this.Ym.Ch(n3);
            }
        }
    }

    private void qr() {
        if (this.MessageDelegator != null) {
            int n2 = 0;
            switch (this.Yc) {
                case FP_MODE_INACTIVE: {
                    break;
                }
                case FP_MODE_BOW: {
                    n2 = 127;
                    break;
                }
                case FP_MODE_GRENADE: {
                    n2 = 145;
                    break;
                }
                case FP_MODE_MAGIC: {
                    n2 = 136;
                    break;
                }
                case FP_MODE_UNARMED: {
                    return;
                }
                default: {
                    assert (false);
                    break;
                }
            }
            this.cG(n2);
        }
    }

    private void qs() {
        if (this.MessageDelegator == null) {
            return;
        }
        int n2 = 0;
        n2 = !this.XQ ? this.XK[this.Yc.ordinal()] : this.qt();
        this.cG(n2);
    }

    private int qt() {
        switch (this.Yr) {
            case 2: 
            case 7: {
                return this.XP[this.Yc.ordinal()];
            }
        }
        switch (this.Ys) {
            case 1: {
                return this.XK[this.Yc.ordinal()];
            }
            case 2: {
                return this.XM[this.Yc.ordinal()];
            }
            case 3: 
            case 4: {
                return this.XN[this.Yc.ordinal()];
            }
        }
        dkh.c(5, this.getClass().getSimpleName(), "getStateForMovementMode() : Invalid ModementMode = " + this.Ys);
        return 0;
    }

    private void cG(int n2) {
        this.b(n2, 0.0f);
    }

    private void b(int n2, float f2) {
        if (n2 == 0) {
            return;
        }
        if (this.MessageDelegator != null) {
            jgp jgp2 = (jgp)this.MessageDelegator.a(7425, this.GUID, this.XR);
            jgp2.jzv = n2;
            jgp2.abQ = f2;
            this.MessageDelegator.x(jgp2);
        } else {
            dkh.c(5, "SFFirstPersonViewManager", "sendStartAnimationMessage() Cannot Start Animation. MessageDelegator is null!");
        }
    }

    private boolean ay(SFGUID sFGUID) {
        boolean bl2 = false;
        bdf bdf2 = (bdf)this.MessageDelegator.br(sFGUID);
        if (bdf2 != null && bdf2.isReadyToRun()) {
            bl2 = true;
        }
        return bl2;
    }

    @Override
    public void w(int n2) {
        switch (n2) {
            case 1: {
                this.aq(true);
                if (!this.Yx) break;
                this.qs();
                break;
            }
            case 2: {
                this.qr();
                this.aq(false);
                this.Yx = true;
                return;
            }
            case 3: {
                break;
            }
            case 4: {
                this.aq(true);
                break;
            }
            case 5: {
                break;
            }
            default: {
                return;
            }
        }
        this.Yx = false;
    }
}

