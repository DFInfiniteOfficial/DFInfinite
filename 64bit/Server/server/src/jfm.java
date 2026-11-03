/*
 * [2026-11-01 leftovers, audit A3] SERVER-SIDE override of jfm (SFStructure, abstract base of every structure). Source:
 * Research/Decompiles/java_1048debug/jfm.java. Two edits: a (lug) cast in handleBuildingCreateResponse (the decompile's call
 * was ambiguous; the bytecode calls fwj.c(lug)), and setActiveFlag (mU) names the structure through DfStructureActive when its
 * physical object has no attribute 1280. Everything else is the original code.
 */
/*
 * Decompiled with CFR 0.152.
 */
import java.util.Iterator;
import java.util.LinkedList;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes;
import spenefett.gamelogic.framework.object.city.SFCityStructureActionType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public abstract class jfm
extends esw
implements cuf,
lct,
lug {
    public static final float jxS = 15.0f;
    protected gcu acg = null;
    protected SFVector3 iMg = null;
    protected SFVector3 jxT = null;
    protected jei jxU = null;
    protected jlu fdD = null;
    protected bvi vM = null;
    protected boolean jxV = true;
    protected gfh jxW = null;
    protected kfi jxX = null;
    protected fwj jxY = null;
    protected boolean jxZ = false;
    protected static int ait = 1;
    protected static int jya = 2;
    protected static int jyb = 3;
    protected static int jyc = 4;
    protected static int jyd = 5;
    protected int dvo = -1;
    protected int jye = 0;
    protected LinkedList jyf = kvs.cgD();
    protected int jyg = -1;
    protected boolean iMh = false;
    protected boolean jyh = false;
    protected boolean jyi = false;
    protected int jyj = -1;
    protected ld vO = null;
    protected boolean Enabled = false;
    private int jyk = 0;
    private double jyl = 0.0;

    public void bIV() {
    }

    @Override
    public boolean a(SFMessageBase sFMessageBase, esw esw2) {
        return false;
    }

    @Override
    public void b(gcu gcu2) {
        if (gcu2 instanceof fwj && (fwj)gcu2 == this.jxY) {
            this.bPx();
            return;
        }
        assert (gcu2 == this.acg);
        assert (this.dvo >= 0);
        SFCityStructureActionType sFCityStructureActionType = this.jxX.a(this, this.dvo);
        switch (sFCityStructureActionType) {
            case DISABLE_BUILDING: {
                if (this.Enabled) {
                    this.disable();
                    break;
                }
                this.tz();
                break;
            }
            case DOWNGRADE_BUILDING: {
                this.EW(this.dvo - 1);
                break;
            }
            case DESTROY_BUILDING: {
                if (this.Enabled) {
                    this.disable();
                }
                this.lG();
                break;
            }
            case NO_ACTION: {
                dkh.c(4, "SFStructure", "handleDeadObject() Taking no action!");
                break;
            }
            default: {
                assert (false) : "Unknown operation";
                break;
            }
        }
    }

    public void bPl() {
        if (this.Enabled) {
            this.disable();
        }
        this.lG();
    }

    public float bcZ() {
        if (this.acg == null) {
            return 0.0f;
        }
        efr efr2 = this.acg.baZ().jt(352);
        return efr2.OX();
    }

    public float bPm() {
        if (this.acg == null) {
            return 0.0f;
        }
        return this.acg.baZ().ps(352);
    }

    @Override
    public boolean b(gcu gcu2, efr efr2) {
        if (gcu2 == this.jxY || this.dvo < 0) {
            return true;
        }
        if (!this.Enabled) {
            if (this.jxX.bYH()) {
                return true;
            }
            this.tz();
            return false;
        }
        return true;
    }

    @Override
    public void a(gcu gcu2, efr efr2) {
        if (gcu2 == this.jxY || this.dvo < 0) {
            return;
        }
        if (!this.Enabled) {
            if (!this.jxX.b(this)) {
                return;
            }
            this.enable();
            return;
        }
        if (this.jyi) {
            return;
        }
        if (efr2.getType() != 352) {
            return;
        }
        if (efr2.OX() <= 0.0f) {
            return;
        }
        gcu gcu3 = gcu2;
        if (gcu3 != this.acg) {
            return;
        }
        int n2 = this.j(efr2);
        if (n2 < 0) {
            return;
        }
        this.n(n2, jyb);
        this.jyi = true;
        this.a(this.acg, true);
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        if (this.vM != null) {
            this.vM.doTick(this.MessageDelegator.yx());
        }
        if (!this.jyf.isEmpty()) {
            Iterator iterator = this.jyf.iterator();
            while (iterator.hasNext()) {
                fwj fwj2 = (fwj)iterator.next();
                if (!fwj2.bu().isReadyToRun()) continue;
                this.e(fwj2);
                iterator.remove();
            }
        }
        if (this.jyh && this.Xw()) {
            this.jxV = false;
            assert (this.jyj >= 0);
            int n2 = this.jxW.vP(this.jyj);
            assert (n2 > 0);
            this.n(n2, jya);
            this.jyh = false;
            this.jxX.a(this, this.dvo, this.jyj);
            this.dvo = this.jyj;
            this.disable();
        }
        if (this.iMh && this.Xw()) {
            this.iMh = false;
            this.jxW.kc(false);
            this.enable();
            this.lC();
        }
        if (!this.jyh && !this.iMh && this.jxV && !this.jxW.bcX() && this.Jv() != null && !this.isEnabled() && this.jxX.b(this)) {
            this.enable();
        }
    }

    protected void lC() {
    }

    public int bPn() {
        if (this.dvo < 0) {
            return 0;
        }
        int n2 = this.jxW.vP(this.dvo);
        assert (n2 > 0);
        cex cex2 = (cex)hsj.bvJ().pi(n2);
        if (cex2 == null) {
            dkh.c(5, "SFStructure", "getCurrentPowerLevel() Could NOT get SFResourceListItem!");
            return 0;
        }
        return (int)cex2.acZ();
    }

    public void bPo() {
        this.dvo = -1;
        assert (this.jxW != null);
        if (this.jxW.bcR()) {
            this.bPw();
        }
    }

    public void lF() {
        assert (this.jxW != null);
        this.n(this.jxW.bcL(), jyc);
        this.jxV = false;
        this.dvo = 0;
        this.jxX.a(this, -1, 0);
        if (this.jxY != null) {
            this.jyf.add(this.jxY);
            this.jxY = null;
        }
    }

    public void bPp() {
        assert (this.jxW != null);
        if (this.jxW.bda() < 0) {
            this.bPo();
            return;
        }
        this.jyj = this.jxW.bda();
        int n2 = this.jxW.vP(this.jyj);
        assert (n2 > 0);
        this.n(n2, jyd);
        this.jxX.a(this, -1, this.jyj);
        this.dvo = this.jyj;
    }

    public void lG() {
        assert (this.jxV);
        if (this.acg == null) {
            dkh.c(5, "SFStructure", "destroyStructure() PhysicalObject == null");
            return;
        }
        if (!this.Xw()) {
            this.Xu();
        }
        this.a(this.acg);
        this.jxX.a(this, this.dvo, -1);
        this.dvo = -1;
        this.acg = null;
        this.jxX.d(this);
        if (this.jxW.bcR()) {
            this.bPw();
        }
    }

    public void EW(int n2) {
        assert (this.dvo >= 0);
        this.jyh = true;
        this.lE();
        this.jyj = n2;
    }

    public void bPq() {
        this.lG();
        if (this.jxY != null) {
            assert (this.jxY.bu().isReadyToRun());
            this.bPy();
        }
    }

    protected void a(gcu gcu2) {
    }

    protected void s(gcu gcu2) {
        float f2 = this.acg.aup().q(352);
        this.a(this.acg);
        this.acg = gcu2;
        this.acg.bu().setPosition(this.jxW.getPosition());
        this.acg.bu().setRotation(this.jxW.getRotation());
        this.MessageDelegator.a(this.acg);
        this.jyi = false;
        this.a(this.acg, false);
        this.acg.aup().l(352, f2);
    }

    protected void EX(int n2) {
        if (this.jxW.mN() == null) {
            return;
        }
        if (this.jxW.mN().equals("")) {
            return;
        }
        assert (this.acg != null);
        this.jxT = null;
        this.jxU = null;
        this.fdD = null;
        bdf bdf2 = this.acg.bu();
        if (bdf2 == null) {
            dkh.c(5, "SFStructure", "createVendor() MO == NULL");
            return;
        }
        Map map2 = ezk.iG(bdf2.getFileName());
        if (map2 == null) {
            dkh.c(5, "SFStructure", "createVendor() AttMap == null");
            return;
        }
        dqc dqc2 = (dqc)map2.get("AttachPoint_Structure Vendor 01");
        if (dqc2 == null) {
            dkh.c(5, "SFStructure", "createVendor() ATTACHPOINT_STRUCTURE_VENDOR_01 == null");
            assert (false);
            return;
        }
        this.jxU = new jei(dqc2.getRotation());
        this.jxU.P(this.jxW.getRotation());
        this.jxT = jei.a(this.jxW.getRotation(), dqc2.kD());
        this.jxT.add(this.jxW.getPosition());
        String string = this.jxW.mN();
        if (n2 > 0) {
            string = string + (n2 + 1);
        }
        string = string + ".xml";
        ++this.jyk;
        lnk lnk2 = (lnk)this.MessageDelegator.a(20225, this.getGUID(), bvd.cWF);
        lnk2.rR(string);
        lnk2.setPosition(this.jxT);
        lnk2.setRotation(this.jxU);
        lnk2.pa(false);
        lnk2.ep(true);
        lnk2.eu(this.getGUID());
        lnk2.j(this.jyk);
        this.MessageDelegator.w(lnk2);
    }

    private void b(ebp ebp2) {
        if (ebp2.azT() == null) {
            dkh.c(5, "SFStructure", "handleVendorCreateResponse() Vendor did NOT assemble!");
            return;
        }
        if (ebp2.ac() != this.jyk) {
            dkh.c(5, "SFStructure", "handleVendorCreateResponse() Vendor Already removed");
            this.c(ebp2.azT());
            return;
        }
        this.fdD = ebp2.azT();
    }

    private void c(jlu jlu2) {
        assert (jlu2 != null);
        bzv bzv2 = (bzv)this.MessageDelegator.a(20227, this.getGUID(), bvd.cWF);
        bzv2.dY(true);
        bzv2.dW(jlu2.getGUID());
        this.MessageDelegator.w(bzv2);
    }

    public int ho() {
        return this.jxW.bcL();
    }

    public String hp() {
        return this.jxW.bcM();
    }

    public gfh bPr() {
        return this.jxW;
    }

    public void d(gfh gfh2) {
        this.jxW = gfh2;
    }

    protected void bBT() {
        bdf bdf2 = this.acg.bu();
        if (bdf2 == null) {
            dkh.c(5, "SFStructure", "setupSpawnDelta() MO == NULL");
            this.iMg = new SFVector3();
            return;
        }
        Map map2 = ezk.iG(bdf2.getFileName());
        if (map2 == null) {
            assert (false);
            dkh.c(5, "SFStructure", "setupSpawnDelta() AttMap == null");
            this.iMg = new SFVector3();
            return;
        }
        dqc dqc2 = (dqc)map2.get("AttachPoint_Structure Spawn Delta");
        if (dqc2 == null) {
            assert (false);
            dkh.c(5, "SFStructure", "setupSpawnDelta() SpawnPoint == null");
            this.iMg = new SFVector3();
            return;
        }
        this.iMg = new SFVector3(dqc2.kD());
        this.iMg.z = 0.0f;
        this.iMg.x = 0.0f;
    }

    protected void bBS() {
        this.bBT();
        SFVector3 sFVector3 = this.jxW.getPosition();
        sFVector3.subtract(this.iMg);
        this.acg.bu().setPosition(sFVector3);
        this.acg.bu().setRotation(this.jxW.getRotation());
        this.MessageDelegator.a(this.acg);
        this.lD();
        this.iMh = true;
    }

    protected void bPs() {
        SFVector3 sFVector3 = this.jxW.getPosition();
        this.acg.bu().setPosition(sFVector3);
        this.acg.bu().setRotation(this.jxW.getRotation());
        this.MessageDelegator.a(this.acg);
        this.bBT();
    }

    protected void bPt() {
        if (this.jxW.isEnabled()) {
            this.Enabled = false;
            this.enable();
        } else {
            this.Enabled = true;
            this.disable();
        }
        this.acg.baZ().l(352, this.jxW.bcZ());
    }

    private void l(SFVector3 sFVector3, SFVector3 sFVector32) {
        assert (this.acg != null);
        bdf bdf2 = this.acg.bu();
        this.vM = new bvi();
        this.vM.setServerObject(true);
        this.vM.dM(false);
        this.vM.b(bdf2);
        this.vM.setMessageDelegator(this.MessageDelegator);
        this.vM.P(15.0);
        this.vM.Z(sFVector3);
        this.vM.p(this.jxW.getRotation());
        this.vM.aa(sFVector32);
        this.vM.q(this.jxW.getRotation());
        this.vM.setStartTime(this.MessageDelegator.yx().TotalTime);
        this.vM.initialize();
    }

    private void m(SFVector3 sFVector3, SFVector3 sFVector32) {
        tp tp2 = (tp)this.MessageDelegator.a(1038, this.acg.getGUID(), this.acg.getGUID());
        tp2.StartPosition = sFVector3;
        tp2.EndPosition = sFVector32;
        tp2.QX = this.jxW.getRotation();
        tp2.QY = this.jxW.getRotation();
        tp2.Duration = 15.0;
        tp2.StartTime = this.MessageDelegator.yx().TotalTime;
        cyc cyc2 = (cyc)this.MessageDelegator.a(11055, this.getGUID(), bvd.cVZ);
        cyc2.egE = (float)this.MessageDelegator.yx().TotalTime + 15.0f;
        cyc2.dzr = tp2;
        this.MessageDelegator.w(cyc2);
    }

    protected void lD() {
        assert (this.acg != null);
        assert (this.iMg != null);
        SFVector3 sFVector3 = this.jxW.getPosition();
        sFVector3.subtract(this.iMg);
        this.l(sFVector3, this.jxW.getPosition());
        this.m(sFVector3, this.jxW.getPosition());
    }

    protected void lE() {
        assert (this.acg != null);
        assert (this.iMg != null);
        SFVector3 sFVector3 = this.jxW.getPosition();
        sFVector3.subtract(this.iMg);
        this.l(this.jxW.getPosition(), sFVector3);
        this.m(this.jxW.getPosition(), sFVector3);
    }

    public boolean Xw() {
        if (this.vM == null) {
            return true;
        }
        return this.vM.Xw();
    }

    protected void Xu() {
    }

    public boolean bPu() {
        if (this.jxZ) {
            return false;
        }
        if (this.jxY != null && !this.jxY.bu().isReadyToRun()) {
            return false;
        }
        return this.jxV;
    }

    public kfi bPv() {
        return this.jxX;
    }

    public void b(kfi kfi2) {
        this.jxX = kfi2;
    }

    private void bPw() {
        assert (this.jxW.bcR());
        this.jxZ = true;
        hyl hyl2 = (hyl)this.MessageDelegator.a(19457, this.getGUID(), bvd.cWB);
        hyl2.S(this.jxW.bcS());
        hyl2.j(ait);
        hyl2.ep(true);
        hyl2.setPosition(this.jxW.getPosition());
        hyl2.setRotation(this.jxW.getRotation());
        hyl2.eu(this.getGUID());
        this.MessageDelegator.w(hyl2);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 19458: {
                this.a((hgk)sFMessageBase);
                break;
            }
            case 20226: {
                this.b((ebp)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    protected void a(hgk hgk2) {
        if (hgk2.ac() != ait) {
            super.receiveMessage(hgk2);
            return;
        }
        this.jxZ = false;
        this.jxY = hgk2.bpJ();
        if (this.jxY == null) {
            dkh.c(5, "SFStructure", "handleBuildingCreateResponse() Could not assemble rubble.");
            assert (false);
            return;
        }
        this.jxY.c((lug) this);
        this.MessageDelegator.a(this.jxY);
    }

    private void bPx() {
        this.bPy();
    }

    private void bPy() {
        if (this.jxY == null) {
            return;
        }
        this.e(this.jxY);
        this.jxY = null;
    }

    private void e(fwj fwj2) {
        cjx cjx2 = (cjx)this.MessageDelegator.a(19459, this.getGUID(), bvd.cWB);
        cjx2.aw(fwj2.getGUID());
        cjx2.ex(true);
        this.MessageDelegator.w(cjx2);
        this.MessageDelegator.bv(fwj2.getGUID());
    }

    protected void a(gcu gcu2, float f2, SFAttributeTypes$AttributeBlockingTypes sFAttributeTypes$AttributeBlockingTypes) {
        dkx dkx2 = new dkx();
        dkx2.setGUID(this.MessageDelegator.DT());
        dkx2.bm(f2);
        dkx2.Cb(1);
        dkx2.fU(352);
        dkx2.Cc(0);
        dkx2.jU(this.getGUID());
        dkx2.Cd(gcu2.br());
        dkx2.Ce(arc.aQQ);
        dkx2.ab(mk.uC);
        dkx2.lR(1);
        dkx2.a(sFAttributeTypes$AttributeBlockingTypes);
        gcu2.baZ().a((bxz)dkx2);
    }

    protected void a(gcu gcu2, boolean bl2) {
        bka bka2 = (bka)gcu2.aup().js(352);
        assert (bka2 != null);
        if (bl2) {
            bka2.a(SFAttributeTypes$AttributeBlockingTypes.BLOCK_ALL_CHANGES);
        } else {
            bka2.a(SFAttributeTypes$AttributeBlockingTypes.BLOCK_NOTHING);
        }
    }

    protected int i(efr efr2) {
        if (!this.jxW.bcW()) {
            return 0;
        }
        int n2 = this.jxW.vQ(this.dvo);
        if (n2 == 0) {
            return 0;
        }
        return 0;
    }

    protected int j(efr efr2) {
        assert (efr2.getType() == 352);
        if (!this.jxW.bcW()) {
            return -1;
        }
        assert (this.dvo >= 0);
        int n2 = this.jxW.vQ(this.dvo);
        if (n2 <= 0) {
            return -1;
        }
        ++n2;
        float f2 = efr2.OX();
        float f3 = efr2.aup().ps(352);
        assert (f3 > 0.0f);
        if (f2 > f3) {
            f2 = f3;
        } else if (f2 < 0.0f) {
            f2 = 0.0f;
        }
        float f4 = f2 / f3;
        f4 = 1.0f - f4;
        float f5 = n2;
        int n3 = (int)(f5 * f4);
        if (n3 > n2 - 1) {
            n3 = n2 - 1;
        }
        if (n3 < 0) {
            n3 = 0;
        }
        if (n3 == this.jye) {
            return -1;
        }
        this.jye = n3;
        return this.jxW.bh(n3, this.dvo);
    }

    public int bda() {
        return this.dvo;
    }

    public void vU(int n2) {
        this.dvo = n2;
    }

    protected void n(int n2, int n3) {
    }

    public ld jE() {
        return null;
    }

    protected void enable() {
        assert (!this.Enabled);
        this.Enabled = true;
        this.EX(this.dvo);
        ld ld2 = this.jE();
        if (ld2 == null) {
            dkh.c(5, "SFStructure", "enable() No structureinfo");
            return;
        }
        this.jxX.b(this, ld2.hw());
        this.bPA();
        this.bPz();
        this.hh(this.jxX.aiv());
        this.r(this.jxX.bZe());
        this.s(this.jxX.bZc());
        this.t(this.jxX.bZd());
        this.jxX.e(this);
        this.mU(true);
    }

    protected void mU(boolean bl2) {
        if (this.acg == null) {
            dkh.c(5, "SFStructure", "setActiveFlag() PhysicalObject == null");
            return;
        }
        exf exf2 = this.acg.aup().pq(1280);
        if (exf2 == null) {
            dkh.c(5, "SFStructure", "setActiveFlag() Could NOT get active attribute!");
            DfStructureActive.missing(this, this.acg);   // [2026-11-01 leftovers] name the structure (once per resource type)
            return;
        }
        exf2.hL(bl2);
    }

    protected void tz() {
        dsy dsy2 = this.acg.aup().js(352);
        if (dsy2 == null) {
            dkh.c(5, "SFStructure", "enableAttributeNotification() No Health Attribute!");
            return;
        }
        if (!(dsy2 instanceof cbw)) {
            dkh.c(5, "SFStructure", "enableAttributeNotification() Health NOT limited float attribute");
            return;
        }
        cbw cbw2 = (cbw)dsy2;
        cbw2.ef(true);
    }

    protected void disable() {
        assert (this.Enabled);
        this.Enabled = false;
        this.jxX.c(this);
        if (this.fdD != null) {
            this.c(this.fdD);
            this.fdD = null;
        }
        this.jxX.f(this);
        this.jyl = this.MessageDelegator.yx().TotalTime;
        this.mU(false);
        this.tz();
    }

    public gcu Jv() {
        return this.acg;
    }

    public void kI(SFGUID sFGUID) {
    }

    public void kJ(SFGUID sFGUID) {
    }

    public void r(Set set) {
    }

    public void bPz() {
    }

    public void kK(SFGUID sFGUID) {
    }

    public void kL(SFGUID sFGUID) {
    }

    public void kM(SFGUID sFGUID) {
    }

    public void kN(SFGUID sFGUID) {
    }

    public void bPA() {
    }

    public void s(Set set) {
    }

    public void t(Set set) {
    }

    public void hh(SFGUID sFGUID) {
    }

    public double bPB() {
        return this.jyl;
    }

    public void bx(double d2) {
        this.jyl = d2;
    }

    public boolean isEnabled() {
        return this.Enabled;
    }
}

