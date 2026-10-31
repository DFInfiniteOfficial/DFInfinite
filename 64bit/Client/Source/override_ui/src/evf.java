// override_ui: copied from Source/java_1048debug/evf.java (SFClientSkill) 2026-10-22; one edit marked "third-person
// aim": with Third-person bow / magic on and the camera in third person, the view rotation sent with the skill
// (4620 es, PERFORMING) points from the launch position to the point under the crosshair (DfAim.aim).
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.gamelogic.framework.constraint.SFConstraintConstants$ConstraintTypes;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.objectstate.SFObjectStateConstants$EventTypes;
import spenefett.gamelogic.framework.object.physicalobject.SFPhysicalObject$Aspects;
import spenefett.gamelogic.framework.object.skill.SFActiveSkill$SkillStates;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$ClientParamTypes;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$SkillPartTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFVector3;

public class evf
extends loa {
    private static final double fDk = 3.01;
    private SFSkillConstants$ClientParamTypes fDl = null;
    private enh fDm = null;
    private static double fDn = 0.0;

    public final SFSkillConstants$ClientParamTypes aIE() {
        return this.fDl;
    }

    public final void a(SFSkillConstants$ClientParamTypes sFSkillConstants$ClientParamTypes) {
        this.fDl = sFSkillConstants$ClientParamTypes;
    }

    public final enh aIF() {
        return this.fDm;
    }

    public final void a(enh enh2) {
        this.fDm = enh2;
        if (this.fDm != null) {
            jwr[] jwrArray = this.fDm.ftl;
            int n2 = jwrArray.length;
            for (int i2 = 0; i2 < n2; ++i2) {
                if (!(jwrArray[i2] instanceof nl) || !(((nl)jwrArray[i2]).kI() instanceof kbu)) continue;
                ((kbu)((nl)jwrArray[i2]).kI()).bn(this);
            }
        }
    }

    @Override
    public final boolean aIG() {
        assert (this.cnO() != null);
        switch (this.cnO()) {
            case PERFORMING: 
            case POST_ATTACK: {
                return true;
            }
        }
        return false;
    }

    public final car aIH() {
        if (this.dMO != null) {
            int n2 = this.dMO.length;
            for (int i2 = 0; i2 < n2; ++i2) {
                if (this.dMO[i2].ckS() != SFConstraintConstants$ConstraintTypes.TARGETING_CONSTRAINT) continue;
                return (car)this.dMO[i2];
            }
        }
        return null;
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11033: {
                brv brv2 = (brv)sFMessageBase;
                enm[] enmArray = brv2.Li;
                this.a(enmArray);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public final void a(aow aow2) {
        assert (this.Initialized);
        assert (this.cnO() != SFActiveSkill$SkillStates.IDLE);
        if (aow2 != null && aow2.aNl) {
            if (aow2.cC().getObjectSpaceGUID() != this.GUID.getObjectSpaceGUID() || aow2.cC().getObjectGUID() != this.GUID.getObjectGUID()) {
                dkh.c(5, "SFClientSkill", "stopSkill() Message is not from serverskill.");
                dkh.c(5, "SFClientSkill", "stopSkill() GUID=" + this.GUID + " Message.FromGUID=" + aow2.cC());
                return;
            }
            if (aow2.aNn) {
                this.aNn = true;
            }
            this.col();
        } else if (this.cnO() == SFActiveSkill$SkillStates.PERFORMING && this.cor()) {
            if (this.aIN()) {
                super.a(aow2);
            } else {
                this.aIP();
                this.loP = true;
            }
        } else {
            super.a(aow2);
        }
    }

    @Override
    protected final boolean a(SFActiveSkill$SkillStates sFActiveSkill$SkillStates, SFActiveSkill$SkillStates sFActiveSkill$SkillStates2) {
        if (sFActiveSkill$SkillStates == SFActiveSkill$SkillStates.IDLE) {
            return false;
        }
        if (sFActiveSkill$SkillStates == SFActiveSkill$SkillStates.PERFORMING) {
            if (this.aIN()) {
                return false;
            }
            if (this.SkillType == arc.aQI) {
                return false;
            }
            if (this.cor()) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected final void hG(boolean bl2) {
        super.hG(bl2);
        jvp jvp2 = (jvp)this.loL;
        if (bl2 && jvp2.jSN) {
            this.aIP();
        }
    }

    @Override
    protected final void aII() {
        super.aII();
        if (this.fDm != null) {
            this.atT().cjF().uf(this.SkillType);
        }
    }

    @Override
    protected final void aIJ() {
        super.aIJ();
        if (this.fDm != null) {
            this.atT().cjF().uf(this.SkillType);
        }
        this.aIP();
    }

    @Override
    protected final boolean aIK() {
        if (this.fDm != null) {
            int n2 = this.fDm.ftl.length;
            for (int i2 = 0; i2 < n2; ++i2) {
                if (!(this.fDm.ftl[i2] instanceof arq)) continue;
                return true;
            }
        }
        return false;
    }

    @Override
    protected void a(kor kor2) {
        super.a(kor2);
        evf evf2 = (evf)kor2;
        evf2.a(this.fDl);
        if (this.fDm != null) {
            evf2.a(this.fDm.aEV());
        }
    }

    @Override
    protected final void aIL() {
        this.aIP();
    }

    @Override
    protected void a(cgs cgs2) {
        super.a(cgs2);
        cgs cgs3 = null;
        if (cgs2 == null) {
            cgs3 = (cgs)this.MessageDelegator.a(4617, this.GUID, this.atT().cjD());
            cgs3.SkillType = this.SkillType;
            cgs3.hQ = this.hQ;
        } else {
            cgs3 = (cgs)cgs2.clone();
            cgs3.l(this.GUID);
            cgs3.hD(this.atT().cjD());
            cgs3.hQ = this.hQ;
        }
        switch (this.fDl) {
            case NO_PARAMS: {
                break;
            }
            case GUN_POSITIONAL_INFO: {
                assert (this.SkillType == arc.aUa);
                ltk ltk2 = (ltk)this.HM.bWI().eQ();
                if (!ltk2.QK() && !ltk2.QL()) {
                    dkh.c(5, "SFClientSkill", "handleSkillStarted() SkillOwner is not controlling a gun or a guntank.");
                    return;
                }
                assert (ltk2.QG() != null);
                cgs3.ConfigType |= 0x20;
                cgs3.hT = this.MessageDelegator.yx().TotalTime;
                if (ltk2.QG() instanceof lem) {
                    lem lem2 = (lem)ltk2.QG();
                    cgs3.Position = lem2.ji();
                    cgs3.Rotation = lem2.jj();
                    break;
                }
                if (ltk2.QG() instanceof fth) {
                    fth fth2 = (fth)ltk2.QG();
                    if (fth2.aWs() == null) break;
                    cgs3.Position = fth2.aWs().ji();
                    cgs3.Rotation = fth2.aWs().jj();
                    break;
                }
                assert (false);
                break;
            }
            case TARGETING_CONSTRAINT_DATA: {
                assert (!this.j(SFSkillConstants$SkillPartTypes.SKILLPART_CHARGING));
                assert (!this.j(SFSkillConstants$SkillPartTypes.SKILLPART_ATTACK));
                car car2 = this.aIH();
                if (car2 == null) {
                    dkh.c(5, "SFClientSkill", "handleSkillStarted() Could not find a targetingconstraint in skill '" + this.getName() + "'");
                    return;
                }
                atl atl2 = car2.aaR();
                cgs3.ConfigType |= 0xC;
                cgs3.TargetObjectGUID = atl2.DI();
                cgs3.IU = atl2.cp();
                cgs3.TargetResourceType = atl2.br();
                cgs3.TargetPosition = atl2.getPosition();
                break;
            }
            case VIEW_DATA: {
                if (this.j(SFSkillConstants$SkillPartTypes.SKILLPART_CHARGING) || this.j(SFSkillConstants$SkillPartTypes.SKILLPART_ATTACK)) break;
                SFVector3 sFVector3 = this.HM.Gz(this.SkillType);
                assert (sFVector3 != null);
                jei jei2 = len.mB(this.HM.bWI().getGUID());
                if (jei2 == null) {
                    dkh.c(5, "SFClientSkill", "handleSkillStarted() CameraRotation is not set. Skill='" + this.getName() + "'");
                    dkh.c(5, "SFClientSkill", "handleSkillStarted() GUID=" + this.HM.bWI().getGUID());
                    dkh.c(5, "SFClientSkill", "handleSkillStarted() Resource='" + this.HM.bWI().getResourceName() + "'");
                    assert (false);
                    jei2 = new jei();
                }
                cgs3.ConfigType |= 0x20;
                cgs3.Position = sFVector3;
                cgs3.Rotation = jei2;
                cgs3.hT = this.MessageDelegator.yx().TotalTime;
                break;
            }
            default: {
                dkh.c(5, "SFClientSkill", "handleSkillStarted() Invalid clientparamtype provided: " + (Object)((Object)this.fDl));
                return;
            }
        }
        this.MessageDelegator.d(cgs3);
    }

    @Override
    protected void aIM() {
        bga bga2;
        if (this.aIN()) {
            this.aIP();
        }
        if (Xl.isDescendant(this.SkillType, arc.aRQ) && (bga2 = this.HM.bWI().iH()).LI().bXY()) {
            bga2.a(SFObjectStateConstants$EventTypes.EVENT_OBJECT_STRAIGHTENED);
        }
    }

    @Override
    protected final void a(kfh kfh2) {
        kfh kfh3 = (kfh)kfh2.clone();
        kfh3.l(this.GUID);
        kfh3.hD(this.atT().cjD());
        kfh3.hQ = this.hQ;
        this.MessageDelegator.d(kfh3);
    }

    @Override
    protected void b(SFActiveSkill$SkillStates sFActiveSkill$SkillStates, SFActiveSkill$SkillStates sFActiveSkill$SkillStates2) {
        if (sFActiveSkill$SkillStates == SFActiveSkill$SkillStates.IDLE) {
            return;
        }
        if (sFActiveSkill$SkillStates2 == SFActiveSkill$SkillStates.PRE_ATTACK || sFActiveSkill$SkillStates2 == SFActiveSkill$SkillStates.PERFORMING) {
            this.a(sFActiveSkill$SkillStates2);
        } else if (sFActiveSkill$SkillStates2 == SFActiveSkill$SkillStates.POST_ATTACK && this.cop() && this.aIN()) {
            this.a(sFActiveSkill$SkillStates2);
        }
    }

    protected final boolean aIN() {
        if (this instanceof avp) {
            return true;
        }
        return this instanceof elx;
    }

    @Override
    protected void ce() {
        super.ce();
        if (this.fDm != null && this.atT().cjF().aSU()) {
            this.atT().cjF().uf(this.SkillType);
        }
    }

    private boolean aIO() {
        if (this.MessageDelegator.yx().TotalTime > fDn + 3.01) {
            fDn = this.MessageDelegator.yx().TotalTime;
            return true;
        }
        return false;
    }

    private void b(enm enm2) {
        switch (enm2.tj) {
            case 1: {
                float f2 = this.NM();
                float f3 = ((fmq)enm2).ake;
                this.cq(f3);
                if (!this.Initialized || this.HM == null) break;
                this.HM.a(SFPhysicalObject$Aspects.ASPECT_SKILLS);
                ((lai)this.HM).br(this);
                fsj fsj2 = new fsj(this.cdz());
                if (hhi.he(f3)) {
                    this.d(SFChatConstants$ChatNotificationType.NOTIFICATION_SKILL_POWERGROUP_MAX, fsj2);
                    break;
                }
                if (hhi.t(f2, f3)) {
                    this.d(SFChatConstants$ChatNotificationType.NOTIFICATION_SKILL_POWERGROUP_UP, fsj2);
                    break;
                }
                if (!hhi.u(f2, f3)) break;
                this.d(SFChatConstants$ChatNotificationType.NOTIFICATION_SKILL_POINT_UP, fsj2);
                break;
            }
            default: {
                dkh.c(5, "SFClientSkill", "handlePropertyUpdate() Invalid PropertyID provided: " + enm2.tj);
                return;
            }
        }
    }

    private void a(enm[] enmArray) {
        int n2 = enmArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            if (enmArray[i2] != null) {
                this.b(enmArray[i2]);
                continue;
            }
            dkh.c(5, "SFClientSkill", "handleSubscriptionEvent() GUID=" + this.GUID + " PropertyUpdate " + i2 + " is null.");
            assert (false);
        }
    }

    private void a(SFActiveSkill$SkillStates sFActiveSkill$SkillStates) {
        switch (sFActiveSkill$SkillStates) {
            case PERFORMING: 
            case POST_ATTACK: 
            case PRE_ATTACK: {
                break;
            }
            default: {
                dkh.c(5, "SFClientSkill", "sendSkillStateChangeMessage() Message sent while in unhandled state: " + (Object)((Object)sFActiveSkill$SkillStates));
                assert (false);
                break;
            }
        }
        es es2 = (es)this.MessageDelegator.a(4620, this.GUID, this.atT().cjD());
        es2.SkillType = this.SkillType;
        es2.hQ = this.hQ;
        es2.hR = sFActiveSkill$SkillStates.ordinal();
        if (this.fDl == SFSkillConstants$ClientParamTypes.VIEW_DATA && sFActiveSkill$SkillStates == SFActiveSkill$SkillStates.PERFORMING) {
            SFVector3 sFVector3 = null;
            jei jei2 = null;
            if (this.HM.bWI().iH().LI().bXY()) {
                dhv dhv2 = (dhv)((Object)this.HM.bWI().eQ());
                assert (dhv2.QG() != null);
                sFVector3 = dhv2.QG().bu().getPosition();
                assert (sFVector3 != null);
                sFVector3.add(new SFVector3(0.0f, 0.5f, 0.0f));
                jei2 = this.HM.bWI().bu().getRotation();
                assert (jei2 != null);
            } else {
                sFVector3 = this.HM.Gz(this.SkillType);
                jei2 = len.mB(this.HM.bWI().getGUID());
                assert (jei2 != null);
                jei2 = DfAim.aim(sFVector3, jei2);   // third-person aim: launch point -> crosshair point
            }
            es2.hS = true;
            es2.Position = sFVector3;
            es2.Rotation = jei2;
            es2.hT = this.MessageDelegator.yx().TotalTime;
        }
        this.MessageDelegator.d(es2);
    }

    private void aIP() {
        aow aow2 = (aow)this.MessageDelegator.a(4618, this.GUID, this.atT().cjD());
        aow2.SkillType = this.SkillType;
        aow2.hQ = this.hQ;
        aow2.aNm = true;
        aow2.aNl = false;
        this.MessageDelegator.d(aow2);
    }

    private void cT(int n2) {
        assert (n2 > 0);
        gmp gmp2 = (gmp)this.MessageDelegator.a(13057, this.GUID, bvd.cZb);
        gmp2.setSpecialEffectType(n2);
        gmp2.setTargetObjectGUID(this.HM.bWI().bu().getGUID());
        gmp2.setTargetPosition(this.HM.bWI().bu().getPosition());
        this.MessageDelegator.d(gmp2);
    }
}

