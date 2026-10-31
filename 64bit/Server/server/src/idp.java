/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [tradesave 2026-10-30, Source/notes/parity_tradesave.md]:
 * idp = SFStorageObjectTrading (player-to-player trade window). Changes: (1) a(kvq): when both item transfers of a completed trade
 * are confirmed, DfTradeSave asks for the game's own single-character save (7185, as at logout) of both characters, so a crash
 * after one party logs out can no longer duplicate / lose the traded gold or items; off: -Ddfhost.trade.saveBoth=false.
 * (2) a(jvk): explicit (ng[]) cast where CFR reused an Object[] variable (same bytecode semantics). Everything else = the jar.
 */
import java.util.Arrays;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public class idp
extends hty
implements gog {
    private evv iLB = null;
    private boolean iLC = false;
    private boolean iLD = false;
    private boolean iLE = false;
    private boolean iLF = false;
    private boolean iLG = false;
    private btn iLH = null;
    private btn iLI = null;
    private jua iLJ = null;
    private boolean iLK = false;
    private boolean iLL = false;
    private boolean iLM = false;

    public idp() {
        this.setObjectType(108);
    }

    public void a(evv evv2) {
        this.iLB = evv2;
    }

    public boolean bBH() {
        return this.iLC;
    }

    public void lR(boolean bl2) {
        this.iLD = bl2;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.eR().rK().nU(true);
        if (this.iLD) {
            assert (this.iLB != null);
            this.iLH = new btn(this.iLB.getGUID(), this.iLB.aJa());
            this.iLH.ib = false;
            this.iLI = new btn(this.iLB.aIX(), this.iLB.aJb());
            this.iLI.ib = false;
        }
    }

    public void bBI() {
        le le2 = (le)this.eR().rK();
        if (le2.ccW().isEmpty()) {
            return;
        }
        assert (this.iLB != null);
        this.iLK = true;
        ng[] ngArray = le2.blw();
        jua jua2 = (jua)this.iLB.aaZ().vK().eR().rK();
        int n2 = ngArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            SFGUID sFGUID = ngArray[i2].GT.getGUID();
            SFGUID sFGUID2 = jua2.iv(sFGUID);
            if (sFGUID2 == null) {
                sFGUID2 = jua2.ccW().api().xA().getGUID();
            } else if (!jua2.lZ(sFGUID2)) {
                sFGUID2 = jua2.ccW().api().xA().getGUID();
            }
            boolean bl2 = jua2.a(ngArray[i2], sFGUID2, true);
            if (bl2) continue;
        }
    }

    public void bBJ() {
        this.iLE = true;
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 7946: {
                this.a((kvq)sFMessageBase);
                break;
            }
            case 18440: {
                this.a((ew)sFMessageBase);
                break;
            }
            case 18442: {
                this.a((jvk)sFMessageBase);
                break;
            }
            case 18443: {
                this.a((fxz)sFMessageBase);
                break;
            }
            case 18444: {
                this.a((gxj)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    public void bBK() {
        if (!this.iLH.ib) {
            return;
        }
        gkw[] gkwArray = new gkw[this.iLH.ic.length];
        int n2 = gkwArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            gkwArray[i2] = this.iLH.ic[i2].bfn();
        }
        SFGUID sFGUID = this.iLI.cQe;
        ew ew2 = (ew)this.MessageDelegator.a(18440, sFGUID, this.GUID);
        ew2.ib = true;
        ew2.ic = new gkw[0];
        ew2.id = gkwArray;
        this.receiveMessage(ew2);
    }

    @Override
    public void setScheduledForRemoval() {
        this.bBI();
        super.setScheduledForRemoval();
    }

    private void bBL() {
        assert (this.iLC);
        assert (this.iLD);
        assert (this.iLF);
        if (this.iLB != null && !this.iLE) {
            this.iLB.nA();
        }
        this.MessageDelegator.bv(this.GUID);
    }

    private SFGUID gE(SFGUID sFGUID) {
        assert (sFGUID != null);
        int n2 = -1;
        int n3 = sFGUID.getObjectSpaceGUID();
        n2 = n3 < 50000 || n3 >= 0x100000 ? bvd.jC(n3) : bvd.jE(n3);
        return bvd.i(sFGUID, n2);
    }

    private boolean a(gkw[] gkwArray, gkw[] gkwArray2) {
        if (gkwArray.length != gkwArray2.length) {
            return false;
        }
        int n2 = gkwArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            if (gkwArray[i2].equals(gkwArray2[i2])) continue;
            return false;
        }
        return true;
    }

    private boolean bBM() {
        assert (this.iLH.ic != null);
        assert (this.iLH.id != null);
        assert (this.iLI.ic != null);
        assert (this.iLI.id != null);
        if (!this.a(this.iLH.ic, this.iLI.id)) {
            return false;
        }
        return this.a(this.iLH.id, this.iLI.ic);
    }

    private int c(ng[] ngArray) {
        int n2 = 0;
        int n3 = ngArray.length;
        for (int i2 = 0; i2 < n3; ++i2) {
            n2 += ngArray[i2].kB();
        }
        return n2;
    }

    private void b(ew ew2) {
        if (this.iLE) {
            return;
        }
        if (this.iLF) {
            return;
        }
        this.iLH.ib = ew2.ib;
        if (this.iLH.ib) {
            this.iLH.ic = ew2.ic;
            this.iLH.id = ew2.id;
            if (this.iLB.aIZ()) {
                SFGUID sFGUID = bvd.f(bvd.cXO, this.iLH.ano, this.iLH.cQe.getObjectSpaceGUID());
                this.jR(sFGUID);
                this.iLH.ib = false;
                this.v(this.iLH.cQe, this.iLH.ib);
                this.u(this.iLI.cQe, this.iLH.ib);
            } else if (this.iLI.ib) {
                if (this.bBM()) {
                    this.bBN();
                } else {
                    this.bBO();
                }
            } else {
                this.u(this.iLI.cQe, this.iLH.ib);
            }
        } else {
            this.iLH.Wf();
            this.u(this.iLI.cQe, this.iLH.ib);
        }
    }

    private void a(kvq kvq2) {
        assert (this.iLD);
        assert (kvq2.FO == 1);
        if (this.iLG) {
            this.iLG = false;
            this.iLL = false;
            if (this.iLE) {
                this.bBL();
            } else {
                this.bBO();
            }
            return;
        }
        assert (this.iLC);
        assert (this.iLF);
        if (hip.bqA()) {
            this.iLH.cQg = true;
            this.iLI.cQg = true;
            this.bBL();
            return;
        }
        if (kvq2.cC().equals(this.iLH.cQf)) {
            assert (!this.iLI.cQg);
            this.iLI.cQg = true;
            if (this.iLH.cQg) {
                this.tradeSaved();
                this.bBL();
            }
        } else if (kvq2.cC().equals(this.iLI.cQf)) {
            assert (!this.iLH.cQg);
            this.iLH.cQg = true;
            if (this.iLI.cQg) {
                this.tradeSaved();
                this.bBL();
            }
        }
    }

    private void c(ew ew2) {
        if (this.iLE) {
            return;
        }
        if (this.iLF) {
            return;
        }
        this.iLI.ib = ew2.ib;
        if (this.iLI.ib) {
            this.iLI.ic = ew2.ic;
            this.iLI.id = ew2.id;
            if (this.iLB.aIZ()) {
                SFGUID sFGUID = bvd.f(bvd.cXO, this.iLI.ano, this.iLI.cQe.getObjectSpaceGUID());
                this.jR(sFGUID);
                this.iLI.ib = false;
                this.v(this.iLI.cQe, this.iLI.ib);
                this.u(this.iLH.cQe, this.iLI.ib);
            } else if (this.iLH.ib) {
                if (this.bBM()) {
                    this.bBN();
                } else {
                    this.bBO();
                }
            } else {
                this.u(this.iLH.cQe, this.iLI.ib);
            }
        } else {
            this.iLI.Wf();
            this.u(this.iLH.cQe, this.iLI.ib);
        }
    }

    private void a(gxj gxj2) {
        assert (this.iLD);
        if (this.iLF) {
            return;
        }
        this.bBQ();
    }

    private void a(ew ew2) {
        assert (this.iLD);
        assert (this.iLH != null);
        assert (this.iLI != null);
        if (this.iLF) {
            return;
        }
        if (ew2.ib) {
            int n2;
            if (ew2.ic == null) {
                return;
            }
            if (ew2.id == null) {
                return;
            }
            gkw[] gkwArray = ew2.ic;
            int n3 = gkwArray.length;
            for (n2 = 0; n2 < n3; ++n2) {
                gkwArray[n2].GUID = bvd.d(0, gkwArray[n2].GUID);
            }
            gkwArray = ew2.id;
            n3 = gkwArray.length;
            for (n2 = 0; n2 < n3; ++n2) {
                gkwArray[n2].GUID = bvd.d(0, gkwArray[n2].GUID);
            }
            Arrays.sort(ew2.ic);
            Arrays.sort(ew2.id);
        }
        if (ew2.cC().equals(this.iLH.cQe)) {
            this.b(ew2);
        } else if (ew2.cC().equals(this.iLI.cQe)) {
            this.c(ew2);
        } else {
            return;
        }
    }

    private void a(jvk jvk2) {
        Object[] objectArray;
        assert (!this.iLC);
        assert (!this.iLD);
        assert (!this.iLF);
        jua jua2 = (jua)this.iLB.aaZ().vK().eR().rK();
        le le2 = (le)this.eR().rK();
        boolean bl2 = true;
        if (jvk2.lv == null) {
            bl2 = false;
        } else if (le2.ccX().bnq()) {
            bl2 = false;
        } else {
            objectArray = le2.ccW().apb();
            Arrays.sort(objectArray);
            if (!this.a((gkw[])objectArray, jvk2.lv)) {
                bl2 = false;
            } else if (!le2.ccX().la(true)) {
                bl2 = false;
            }
        }
        objectArray = null;
        if (bl2) {
            objectArray = le2.blw();
            int n2 = this.c((ng[])objectArray);
            if (n2 != jvk2.lv.length) {
                bl2 = false;
            }
            int n3 = objectArray.length;
            for (int i2 = 0; i2 < n3; ++i2) {
                jua2.iv(((ng)objectArray[i2]).GT.getGUID());
            }
        }
        le2.ccX().bnr();
        fxz fxz2 = (fxz)this.MessageDelegator.a(18443, this.GUID, jvk2.cC());
        fxz2.gZi = bl2;
        fxz2.gce = jua2.getGUID();
        fxz2.gZj = le2.getGUID();
        fxz2.gZk = (ng[])objectArray;
        this.MessageDelegator.w(fxz2);
    }

    /* [tradesave] both transfers of a completed trade are confirmed (7946 kvq from each inventory): save both characters
     * (DfTradeSave, -Ddfhost.trade.saveBoth). iLH.cQf = the host's inventory, iLI.cQf = the participant's (object space = M). */
    private void tradeSaved() {
        DfTradeSave.tradeCompleted(this.MessageDelegator, this.GUID, this.iLH.cQf, this.iLI.cQf);
    }

    private void a(fxz fxz2) {
        assert (this.iLC);
        assert (this.iLD);
        assert (this.iLF);
        assert (this.iLJ != null);
        if (fxz2.gZi) {
            if (fxz2.gce == null) {
                return;
            }
            if (fxz2.gZj == null) {
                return;
            }
            if (fxz2.gZk == null) {
                return;
            }
        } else {
            this.iLC = false;
            this.iLJ = null;
            this.eR().rK().ccX().bnr();
            this.bBO();
            return;
        }
        if (this.iLG) {
            this.a(fxz2.gZj, fxz2.gZk);
            this.iLC = false;
            this.iLJ = null;
            this.eR().rK().ccX().bnr();
            return;
        }
        this.iLH.cQf = this.iLJ.getGUID();
        this.iLI.cQf = fxz2.gce;
        this.iLM = true;
        if (this.iLH.ic.length > 0) {
            ng[] ngArray = ((le)this.eR().rK()).blw();
            int n2 = this.c(ngArray);
            if (n2 != this.iLH.ic.length) {
                return;
            }
            jua jua2 = (jua)this.iLB.aaZ().vK().eR().rK();
            int n3 = ngArray.length;
            for (int i2 = 0; i2 < n3; ++i2) {
                jua2.iv(ngArray[i2].GT.getGUID());
            }
            this.a(this.iLI.cQf, ngArray);
        } else {
            this.iLH.cQg = true;
        }
        if (fxz2.gZk.length > 0) {
            this.a(this.iLH.cQf, fxz2.gZk);
        } else {
            this.iLI.cQg = true;
        }
    }

    private void bBN() {
        assert (!this.iLF);
        assert (this.iLH.ic != null);
        assert (this.iLI.ic != null);
        assert (this.iLJ == null);
        Object[] objectArray = this.eR().rK().ccW().apb();
        Arrays.sort(objectArray);
        if (!this.a((gkw[])objectArray, this.iLH.ic)) {
            this.bBO();
            return;
        }
        if (!this.eR().rK().ccX().la(true)) {
            this.bBO();
            return;
        }
        this.iLC = true;
        this.iLF = true;
        this.iLI.bkS = this.iLB.bTf();
        this.iLJ = (jua)this.iLB.aaZ().vK().eR().rK();
        this.iLL = true;
        jvk jvk2 = (jvk)this.MessageDelegator.a(18442, this.GUID, this.iLI.bkS);
        jvk2.jse = true;
        jvk2.lv = this.iLI.ic;
        this.MessageDelegator.w(jvk2);
    }

    private void bBO() {
        assert (this.iLD);
        assert (this.iLH != null);
        assert (this.iLI != null);
        this.iLF = false;
        this.iLH.Wf();
        this.iLI.Wf();
        this.t(this.iLH.cQe, false);
        this.t(this.iLI.cQe, false);
    }

    private void jR(SFGUID sFGUID) {
        assert (sFGUID != null);
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.GUID, sFGUID);
        heu2.a(SFChatConstants$ChatNotificationType.NOTIFICATION_TRADING_DISTANCE_TOO_FAR);
        heu2.aKO = null;
        this.MessageDelegator.w(heu2);
    }

    private void a(SFGUID sFGUID, ng[] ngArray) {
        assert (sFGUID != null);
        assert (ngArray != null);
        ikh ikh2 = (ikh)this.MessageDelegator.a(7974, this.GUID, sFGUID);
        ikh2.Mc = sFGUID;
        ikh2.gZk = ngArray;
        this.MessageDelegator.w(ikh2);
    }

    private void bBP() {
        assert (!this.iLD);
        assert (this.iLB != null);
        SFGUID sFGUID = this.iLB.bTf();
        gxj gxj2 = (gxj)this.MessageDelegator.a(18444, this.GUID, sFGUID);
        this.MessageDelegator.w(gxj2);
    }

    private void t(SFGUID sFGUID, boolean bl2) {
        assert (sFGUID != null);
        ldf ldf2 = (ldf)this.MessageDelegator.a(18441, this.GUID, sFGUID);
        ldf2.RV = 1;
        ldf2.ib = bl2;
        this.MessageDelegator.w(ldf2);
    }

    private void u(SFGUID sFGUID, boolean bl2) {
        assert (sFGUID != null);
        ldf ldf2 = (ldf)this.MessageDelegator.a(18441, this.GUID, sFGUID);
        ldf2.RV = 2;
        ldf2.ib = bl2;
        this.MessageDelegator.w(ldf2);
    }

    private void v(SFGUID sFGUID, boolean bl2) {
        assert (sFGUID != null);
        ldf ldf2 = (ldf)this.MessageDelegator.a(18441, this.GUID, sFGUID);
        ldf2.RV = 3;
        ldf2.ib = bl2;
        this.MessageDelegator.w(ldf2);
    }

    @Override
    public final void a(gkw gkw2) {
        this.bBQ();
    }

    @Override
    public final void a(gkw gkw2, int n2) {
        this.bBQ();
    }

    @Override
    public final void b(gkw gkw2, int n2) {
        this.bBQ();
    }

    @Override
    public final void b(gkw gkw2) {
        if (this.iLK) {
            return;
        }
        jua jua2 = (jua)this.iLB.aaZ().vK().eR().rK();
        jua2.iv(gkw2.GUID);
        this.bBQ();
    }

    private void bBQ() {
        if (this.iLD) {
            if (this.iLM) {
                return;
            }
            if (this.iLF) {
                this.iLG = true;
                this.iLL = true;
                return;
            }
            if (this.iLL) {
                return;
            }
            this.bBO();
        } else {
            this.bBP();
        }
    }
}

