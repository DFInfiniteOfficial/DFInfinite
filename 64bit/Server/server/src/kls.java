/*
 * Decompiled with CFR 0.152.
 * [pirate ships 2026-10-28] server-only override of kls (SFSessionObjectMonster, GameLogic): the CFR source of the jar's kls with marked
 * edits for DfPirateShips: CJ() always asks for the corpse loot of a pirate captain (DfPirateShips.alwaysCorpse), a(cfm) adds the
 * captain's treasure (DfPirateShips.addLoot), dfMonster() exposes the monster (arw.aZn); CFR casts fixed. Otherwise unchanged.
 */
import java.util.ArrayList;
import java.util.List;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class kls
extends arw {
    private SFGUID dD = null;
    private float ecZ = 0.0f;
    private fjj kzL = null;
    private float aKX = 0.0f;
    private float aKY = 0.0f;

    public SFGUID bb() {
        return this.dD;
    }

    public void g(SFGUID sFGUID) {
        this.dD = sFGUID;
    }

    public float adT() {
        return this.ecZ;
    }

    /** [pirate ships] the monster of this session (DfPirateShips crew census) */
    public final drx dfMonster() {
        return this.aZn;
    }

    public fjj ccC() {
        return this.kzL;
    }

    public float ccD() {
        return this.aKX;
    }

    public float ccE() {
        return this.aKY;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.a(true, this.kP(), this.GUID.getOSGUID());
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11015: {
                this.a((cvq)sFMessageBase);
                break;
            }
            case 11038: {
                this.a((eyd)sFMessageBase);
                break;
            }
            case 11030: {
                this.ccF();
                break;
            }
            case 11028: {
                this.a((ffx)sFMessageBase);
                break;
            }
            case 13329: {
                this.a((ans)sFMessageBase);
                break;
            }
            case 6161: {
                this.a((cfm)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    protected void CH() {
        assert (this.aZn != null);
        assert (this.aZn.bu() != null);
        super.CH();
        this.aZn.bu().S(this.aZn.br());
        this.fC(1);
    }

    @Override
    protected void CJ() {
        efr efr2 = (efr)this.aZn.aup().js(10992);
        if (DfPirateShips.alwaysCorpse(this) || efr2 == null || Math.random() < (double)efr2.OX()) {   // [pirate ships] the captain always leaves his corpse
            awu awu2 = (awu)this.MessageDelegator.a(6160, this.GUID, bvd.cWq);
            awu2.bnj = this.Cz();
            awu2.bnk = this.MessageDelegator.aKo().getTimeInMillis();
            this.MessageDelegator.w(awu2);
        } else {
            assert (this.dD != null);
            super.CJ();
            this.ccF();
        }
    }

    private void a(cfm cfm2) {
        imr[] imrArray;
        assert (this.dD != null);
        super.CJ();
        SFVector3 sFVector3 = this.aZn.bu().getPosition();
        duc duc2 = this.bw(false);
        duc2.bu().setPosition(sFVector3);
        duc2.bu().setRotation(new jei((float)(Math.random() - 0.5) * 0.1f, (float)(Math.PI * 2 * Math.random()), (float)(Math.random() - 0.5) * 0.1f));
        Object object = ((gxu)this.aZn.eR().rK()).kV(true);
        Object object2 = this.a((ng[])object);
        Object object3 = kvs.cgy();
        if (cfm2 != null && (imrArray = cfm2.dCm) != null && imrArray.length != 0) {
            for (imr imr2 : imrArray) {
                aph.a(imr2, (List)object3);
            }
        }
        if (object2 != null) {
            for (int i2 = 0; i2 < ((ft[])object2).length; ++i2) {
                ft ft2 = ((ft[])object2)[i2];
                ((List)object3).add(ft2);
            }
        }
        DfPirateShips.addLoot(this, (List)object3);   // [pirate ships] the captain's treasure
        duc2.b((ft[])((List)object3).toArray(new ft[((List)object3).size()]));
        if (hip.bqA() && hip.iei) {
            object = new guv();
            ((guv)object).setActive(true);
            ((guv)object).xF(0);
            object2 = ((guv)this.MessageDelegator).bkz();
            object3 = lp.hR().hT();
            ((kof)object).setGUID(((fro)object3).DT());
            ((SFObjectSpaceManager)object2).a((guv)object);
            duc2.setGUID(((guv)object).DT());
            duc2.bu().setGUID(((guv)object).DT());
            duc2.eR().rK().setGUID(((guv)object).DT());
            ((guv)object).a(duc2);
        } else {
            this.MessageDelegator.a(duc2);
        }
        this.ccF();
    }

    @Override
    protected void handleSystemMessageSendingErrorMessage(lpv lpv2) {
        switch (lpv2.lqO) {
            case 13315: {
                break;
            }
            default: {
                super.handleSystemMessageSendingErrorMessage(lpv2);
            }
        }
    }

    private void a(ng ng2, List list) {
        if (ng2 == null) {
            return;
        }
        buk buk2 = (buk)ng2.GT;
        ft ft2 = new ft();
        ft2.ResourceType = buk2.br();
        ft2.jW = buk2.eo();
        dsy[] dsyArray = buk2.Xg();
        if (dsyArray != null && dsyArray.length > 0) {
            for (int i2 = 0; i2 < dsyArray.length; ++i2) {
                if (dsyArray[i2] == null || dsyArray[i2].getType() != 1232 || !(dsyArray[i2] instanceof efr)) continue;
                efr efr2 = (efr)dsyArray[i2];
                float f2 = lft.jU(efr2.OX());
                efr2.cL(f2);
            }
        }
        dsy[] dsyArray2 = null;
        if (dsyArray != null && dsyArray.length > 0) {
            dsyArray2 = new dsy[dsyArray.length];
            for (int i3 = 0; i3 < dsyArray.length; ++i3) {
                dsyArray2[i3] = dsyArray[i3];
            }
        }
        ft2.jZ = dsyArray2;
        list.add(ft2);
        if (ng2 instanceof fbe) {
            fbe fbe2 = (fbe)ng2;
            if (fbe2.fUk == null) {
                return;
            }
            int n2 = fbe2.fUk.length;
            for (int i4 = 0; i4 < n2; ++i4) {
                this.a(fbe2.fUk[i4], list);
            }
        }
    }

    private ft[] a(ng[] ngArray) {
        if (ngArray == null || ngArray.length == 0) {
            return null;
        }
        ArrayList arrayList = kvs.cgy();
        int n2 = ngArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            this.a(ngArray[i2], arrayList);
        }
        ft[] ftArray = new ft[arrayList.size()];
        return (ft[])arrayList.toArray(ftArray);
    }

    private void a(ans ans2) {
        efr efr2;
        if ((ans2.RV & 1) > 0) {
            if (ans2.aKX < 0.0f) {
                dkh.c(5, "SFSessionObjectMonster", "handleAISessionUpdateMessage() MonsterTimerCharging is invalid.");
                return;
            }
            this.aKX = ans2.aKX;
            if (this.aZn.isInitialized()) {
                efr2 = this.aZn.aup().jt(10512);
                if (efr2 == null) {
                    dkh.c(5, "SFSessionObjectMonster", "handleAISessionUpdateMessage() Monster '" + this.aZn.getResourceName() + "' is missing attribute 'Monster Timer Charging'");
                    return;
                }
                efr2.cL(this.aKX);
            }
        }
        if ((ans2.RV & 2) > 0) {
            if (ans2.aKY < 0.0f) {
                dkh.c(5, "SFSessionObjectMonster", "handleAISessionUpdateMessage() MonsterTimerCooldown is invalid.");
                return;
            }
            this.aKY = ans2.aKY;
            if (this.aZn.isInitialized()) {
                efr2 = this.aZn.aup().jt(10528);
                if (efr2 == null) {
                    dkh.c(5, "SFSessionObjectMonster", "handleAISessionUpdateMessage() Monster '" + this.aZn.getResourceName() + "' is missing attribute 'Monster Timer Cooldown'");
                    return;
                }
                efr2.cL(this.aKY);
            }
        }
        if ((ans2.RV & 4) > 0) {
            if (ans2.aKZ > 0.0f) {
                this.kzL = new fjj();
                this.kzL.duZ = lji.rL("tg_Creatures");
                this.kzL.Radius = ans2.aKZ;
                this.kzL.dzf = false;
            } else {
                this.kzL = null;
            }
        }
        if ((ans2.RV & 8) > 0) {
            int n2 = ans2.AttributeType;
            String string = ans2.aLa;
            int n3 = ans2.aLb;
            Object object = null;
            if (this.aZn.isInitialized()) {
                switch (n3) {
                    case 0: {
                        object = Boolean.valueOf(string);
                        break;
                    }
                    case 2: {
                        object = Float.valueOf(string);
                        break;
                    }
                    case 3: {
                        object = Integer.valueOf(string);
                        break;
                    }
                    case 6: {
                        object = SFVector3.fromString(string);
                        break;
                    }
                    case 7: {
                        object = string;
                        break;
                    }
                    default: {
                        dkh.c(5, "SFSessionObjectMonster", "handleAISessionUpdateMessage() Invalid attribute provided: '" + nc.bg(n2) + "'");
                        return;
                    }
                }
                dsy dsy2 = this.aZn.aup().js(n2);
                if (dsy2 == null) {
                    return;
                }
                dsy2.setValue(object);
                if (dsy2.getType() == 10960 && this.aZn.bu() != null) {
                    jjx jjx2 = (jjx)this.MessageDelegator.a(1029, this.getGUID(), this.aZn.bu().getGUID());
                    jjx2.Fs(4);
                    jjx2.setCollider(Boolean.valueOf(string));
                    this.aZn.bu().receiveMessage(jjx2);
                }
            }
        }
    }

    private void a(ffx ffx2) {
        isb isb2 = (isb)this.MessageDelegator.a(11031, this.GUID, bvd.cVX);
        isb2.RV = 1;
        isb2.jfo = false;
        isb2.jfp = true;
        isb2.HV = this.kP();
        this.MessageDelegator.w(isb2);
        this.MessageDelegator.a(this.aZn);
        this.e(this.aZn.bu().getGUID(), true);
        ft[] ftArray = aph.eJ(this.aZn.br());
        if (ftArray != null) {
            this.a(ftArray);
        }
    }

    private void a(cvq cvq2) {
        if (cvq2.ecW <= 0) {
            return;
        }
        if (cvq2.rH == null) {
            return;
        }
        if (cvq2.ecX == null) {
            return;
        }
        if (cvq2.ecY == null) {
            return;
        }
        if (!cvq2.cC().equals(this.kP())) {
            return;
        }
        this.fB(cvq2.ecW);
        this.L(cvq2.ecX);
        this.h(cvq2.ecY);
        this.ecZ = cvq2.ecZ;
        if (cvq2.aKZ > 0.0f) {
            this.kzL = new fjj();
            this.kzL.duZ = lji.rL("tg_Creatures");
            this.kzL.Radius = cvq2.aKZ;
            this.kzL.dzf = false;
        }
        this.CI();
    }

    private void a(eyd eyd2) {
        assert (this.aZn != null);
        if (eyd2.aKs() == null || eyd2.aKs().length == 0) {
            return;
        }
        int[] nArray = eyd2.aKs();
        ft[] ftArray = new ft[nArray.length];
        for (int i2 = 0; i2 < ftArray.length; ++i2) {
            ftArray[i2] = new ft();
            ftArray[i2].ResourceType = nArray[i2];
            ftArray[i2].jX = false;
        }
        this.a(ftArray);
    }

    private void ccF() {
        if (this.aZn != null) {
            this.MessageDelegator.bv(this.aZn.getGUID());
        }
        this.MessageDelegator.bv(this.GUID);
        this.ang();
        this.a(false, this.kP(), this.GUID.getOSGUID());
        isb isb2 = (isb)this.MessageDelegator.a(11031, this.GUID, bvd.cVX);
        isb2.RV = 2;
        isb2.jfo = false;
        isb2.jfp = true;
        isb2.HV = this.kP();
        this.MessageDelegator.w(isb2);
    }

    private void ang() {
        assert (this.dD != null);
        cvy cvy2 = (cvy)this.MessageDelegator.a(13315, this.GUID, this.dD);
        cvy2.jse = true;
        this.MessageDelegator.w(cvy2);
    }

    private void a(boolean bl2, SFGUID sFGUID, SFGUID sFGUID2) {
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        ine ine2 = (ine)this.MessageDelegator.a(11049, this.GUID, bvd.cWm);
        ine2.RV = bl2 ? 4 : 5;
        ine2.mv = sFGUID;
        ine2.cKV = sFGUID2;
        this.MessageDelegator.w(ine2);
    }
}

