/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [tradesave2 2026-10-30, Source/notes/parity_tradesave.md]:
 * arw = player / monster session object base. bw(true) (a player's corpse at death, hnd.CJ) tells DfTradeSave which character
 * the corpse belongs to (corpse -> victim M), so a loot from it can save the victim too.
 * Everything else = the jar. Off: -Ddfhost.move.saveBoth=false.
 */
import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$InventoryType;
import spenefett.gamelogic.framework.object.meshobject.SFMeshObjectConstants$MeshTypes;
import spenefett.gamelogic.framework.object.objectstate.SFObjectStateConstants$EventTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class arw
extends esw {
    public static final int aYX = 1;
    public static final int aYY = 2;
    public static final int aYZ = 3;
    public static final String aZa = "Character";
    public static final String aZb = "prop\\all\\pc_dead\\player_character_tomb_stone_01.xml";
    public static final String aZc = "special\\tombstone_player_characters_01.xml";
    public static final String aZd = "special\\tombstone_monsters_01.xml";
    public static final String aZe = "special\\tombstone_dragon_01.xml";
    public static final String aZf = "special\\tombstone_dragon_ice_01.xml";
    protected static final double aZg = 30.0;
    private int aZh = 0;
    private int aZi = 0;
    private SFGUID HV = null;
    private SFGUID acJ = null;
    private int aZj = 0;
    private String aZk = null;
    private SFVector3 aZl = null;
    private jei aZm = null;
    private String aJG = null;
    private boolean aJD = false;
    protected drx aZn;
    private static dux ResourceTree = hsj.bvJ();

    public void fz(int n2) {
        this.aZh = n2;
    }

    public void fA(int n2) {
        this.aZi = n2;
    }

    public SFGUID kP() {
        return this.HV;
    }

    public void V(SFGUID sFGUID) {
        this.HV = sFGUID;
    }

    public SFGUID rB() {
        return this.acJ;
    }

    public void aG(SFGUID sFGUID) {
        this.acJ = sFGUID;
    }

    public int Cy() {
        if (!hip.bqA()) {
            return this.aZj;
        }
        if (this.aZj == 0 && this.aZn != null) {
            return this.aZn.br();
        }
        return this.aZj;
    }

    public void fB(int n2) {
        this.aZj = n2;
    }

    public String Cz() {
        if (this.aZn == null || !this.aZn.isInitialized()) {
            return this.aZk;
        }
        eme eme2 = (eme)this.aZn.aup().js(1328);
        if (eme2 == null) {
            return this.aZk;
        }
        return eme2.getStringValue();
    }

    public SFVector3 CA() {
        return this.aZl;
    }

    public void L(SFVector3 sFVector3) {
        this.aZl = sFVector3;
    }

    public jei CB() {
        return this.aZm;
    }

    public void h(jei jei2) {
        this.aZm = jei2;
    }

    public String getDirectoryName() {
        return this.aJG;
    }

    public void setDirectoryName(String string) {
        this.aJG = string;
    }

    public boolean Ad() {
        return this.aJD;
    }

    public void bm(boolean bl2) {
        this.aJD = bl2;
    }

    public final SFGUID CC() {
        if (this.aZn == null) {
            return null;
        }
        return this.aZn.getGUID();
    }

    public final void CD() {
        assert (this.aZn.iH().LI().bBF() == 4);
        this.CJ();
    }

    public final void bv(boolean bl2) {
        assert (this.aZn.iH().LI().bBF() == 3);
        this.bx(bl2);
    }

    public final void C(double d2) {
        assert (this.aZn.iH().LI().bBF() == 2);
        this.D(d2);
    }

    public final void CE() {
        assert (this.aZn.iH().LI().isAlive());
        this.CK();
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 6146: {
                this.a((ejw)sFMessageBase);
                break;
            }
            case 11527: {
                this.a((fmo)sFMessageBase);
                break;
            }
            case 11530: {
                this.a((hfj)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    protected void handleSystemMessageSendingErrorMessage(lpv lpv2) {
        switch (lpv2.lqO) {
            case 11027: {
                break;
            }
            default: {
                super.handleSystemMessageSendingErrorMessage(lpv2);
            }
        }
    }

    private void a(biw biw2) {
        assert (this.aZn != null);
        if (biw2 == null) {
            this.CL();
            return;
        }
        ljh ljh2 = this.aZn.baX();
        biw2.setGUID(ljh2.getGUID());
        this.aZn.b(biw2);
        this.CH();
    }

    private void a(fmo fmo2) {
        assert (fmo2.ghI != null);
        switch (fmo2.bu) {
            case 2: {
                this.b((drx)fmo2.ghI);
                break;
            }
            case 3: {
                this.a((biw)fmo2.ghI);
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(ejw ejw2) {
        if (ejw2.aDe == null) {
            dkh.c(5, "SFSessionObject", "handleResourceCreateResponse() Resource could not be created. MessageTag=" + ejw2.ac());
            this.CL();
            return;
        }
        switch (ejw2.ac()) {
            case 1: {
                this.a((hty)ejw2.aDe);
                break;
            }
            case 2: {
                this.b((drx)ejw2.aDe);
                break;
            }
            default: {
                dkh.c(5, "SFSessionObject", "handleResourceCreateResponse() Unhandled messagetag received: " + ejw2.ac());
                assert (false);
                return;
            }
        }
    }

    protected void a(hty hty2) {
    }

    private void b(drx drx2) {
        assert (this.aZn == null);
        assert (drx2 != null);
        this.aZn = drx2;
        ljh ljh2 = this.aZn.baX();
        assert (ljh2.Jq() != null);
        if (gxq.b(ljh2.Jq())) {
            if (this.aZn.bu() == null) {
                this.cD(ljh2.getFileName());
            } else {
                if (this.aZn.bu() == null) {
                    this.CL();
                    return;
                }
                this.CH();
            }
        } else {
            bdf bdf2 = jqf.a(ljh2.Jq());
            bdf2.setGUID(ljh2.getGUID());
            bdf2.setFileName(ljh2.getFileName());
            this.aZn.b(bdf2);
            this.CH();
        }
    }

    private void cD(String string) {
        anh anh2 = (anh)this.MessageDelegator.a(11526, this.GUID, bvd.cUQ);
        anh2.setObjectType(13);
        anh2.setServerObject(true);
        anh2.setDirectoryName(null);
        anh2.aL(string);
        anh2.mo(true);
        anh2.kh(this.GUID);
        anh2.j(3);
        this.MessageDelegator.d(anh2);
    }

    private void CF() {
        assert (this.aZn == null);
        this.fD(this.aZj);
    }

    private void CG() {
        assert (this.aZn == null);
        assert (this.aJG != null);
        anh anh2 = (anh)this.MessageDelegator.a(11526, this.GUID, bvd.cUQ);
        anh2.kh(this.GUID);
        anh2.setObjectType(62);
        anh2.bm(false);
        anh2.setDirectoryName(this.aJG);
        anh2.aL(aZa);
        anh2.mo(true);
        anh2.j(2);
        this.MessageDelegator.w(anh2);
    }

    public final duc bw(boolean bl2) {
        assert (this.aZn != null);
        duc duc2 = arw.a(bl2, this.MessageDelegator, this.Cz(), this.aZn.br());
        duc2.oP(this.aZn.br());
        if (bl2) {
            DfTradeSave.corpseCreated(duc2, this.aZn.getGUID().getObjectSpaceGUID());   // [tradesave2]
        }
        return duc2;
    }

    public static final duc a(boolean bl2, exv exv2, String string, int n2) {
        assert (exv2 != null);
        duc duc2 = new duc();
        duc2.setGUID(exv2.bk(bvd.cVs));
        if (knm.kCj) {
            duc2.ad(15.0);
        } else if (bl2) {
            duc2.ad(7200.0);
        } else {
            duc2.ad(600.0);
        }
        if (bl2) {
            duc2.S(lft.kYf);
            duc2.gn(false);
        } else {
            duc2.S(lft.kYc);
            duc2.gn(true);
        }
        eme eme2 = new eme();
        eme2.setType(1328);
        eme2.ib("Here '" + string + "' rests in peace");
        duc2.aup().d(eme2);
        kbz kbz2 = (kbz)jqf.a(SFMeshObjectConstants$MeshTypes.MESH_FOR_CORPSE);
        kbz2.setGUID(exv2.bk(duc2.getGUID()));
        if (bl2) {
            kbz2.setFileName(aZc);
        } else if (n2 == lft.kYx) {
            kbz2.setFileName(aZe);
        } else if (n2 == lft.kYw) {
            kbz2.setFileName(aZf);
        } else {
            kbz2.setFileName(aZd);
        }
        kbz2.nw(true);
        duc2.b(kbz2);
        le le2 = new le();
        le2.setGUID(exv2.bk(duc2.getGUID()));
        le2.ya(1);
        if (bl2) {
            le2.d(SFInventoryConstants$InventoryType.INVENTORY_LOOT_PLAYER);
        } else {
            le2.d(SFInventoryConstants$InventoryType.INVENTORY_LOOT_MONSTER);
        }
        duc2.eR().setGUID(exv2.bk(duc2.getGUID()));
        duc2.eR().a(le2);
        duc2.eR().rK().setObjectType(95);
        return duc2;
    }

    protected void CH() {
        assert (this.aZn != null);
        assert (this.aZn.bu() != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        this.aZn.a(this);
        SFGUID sFGUID = bvd.f(this.aZn.getGUID(), this.kP().getNodeID(), this.aZn.getGUID().getObjectSpaceGUID());
        this.aZn.atU().iJ(sFGUID);
        biw biw2 = (biw)this.aZn.bu();
        biw2.setPosition(this.aZl);
        biw2.setRotation(this.aZm);
        biw2.S(this.aZn.br());
        if (this.aZn.bbg()) {
            this.aZn.aup().az(10944, this.aZn.br());
        }
        this.aZn.eR().rK().setObjectType(55);
        ((gxu)this.aZn.eR().rK()).ya(this.aZh);
        ljh ljh2 = this.aZn.baX();
        ljh2.setPosition(biw2.getPosition());
        ljh2.setRotation(biw2.getRotation());
    }

    protected final void CI() {
        if (this.aJD) {
            this.CF();
        } else {
            this.CG();
        }
    }

    protected void CJ() {
        assert (this.aZn != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        assert (this.aZn.bu() != null);
        ((jua)this.aZn.eR().rK()).no(true);
    }

    protected void bx(boolean bl2) {
        assert (this.aZn != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        assert (this.aZn.bu() != null);
        if (bl2) {
            this.aZn.eR().rK().ccX().bns();
        } else {
            this.aZn.bu().S(this.aZn.br());
            if (this.aZn.bbg()) {
                this.aZn.aup().az(10944, this.aZn.br());
            }
        }
    }

    protected void D(double d2) {
        assert (this.aZn != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        assert (this.aZn.bu() != null);
        assert (d2 > 0.0);
        this.aZn.eR().rK().ccX().bns();
        this.aZn.bu().S(lft.kXY);
        this.aZn.aup().az(10944, lft.kXY);
    }

    protected void CK() {
        assert (this.aZn != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        assert (this.aZn.bu() != null);
        this.aZn.eR().rK().ccX().bnr();
        this.aZn.bu().S(this.aZn.br());
        this.aZn.aup().az(10944, this.aZn.br());
    }

    protected void a(hfj hfj2) {
    }

    protected void CL() {
    }

    protected final void CM() {
        assert (this.aZn != null);
        assert (this.aZn.eR() != null);
        assert (this.aZn.eR().rK() != null);
        assert (this.aZn.bu() != null);
        this.aZn.iH().a(SFObjectStateConstants$EventTypes.EVENT_OBJECT_ENTERED_LIMBO);
        ((jua)this.aZn.eR().rK()).no(false);
        this.aZn.eR().rK().ccX().bns();
    }

    protected void fC(int n2) {
        assert (this.HV != null);
        assert (n2 > 0);
        dfu dfu2 = (dfu)this.MessageDelegator.a(11027, this.GUID, this.HV);
        dfu2.jse = true;
        dfu2.iE = n2;
        switch (n2) {
            case 1: {
                assert (this.aZn != null);
                assert (this.aZn.bu() != null);
                dfu2.aZj = this.aZn.br();
                dfu2.epV = this.aZn.getGUID();
                dfu2.epW = this.aZn.bu().getGUID();
                dfu2.epX = this.aZn.eR().getGUID();
                dfu2.epY = this.aZn.eR().rK().getGUID();
                if (this instanceof hnd) {
                    hnd hnd2 = (hnd)this;
                    dfu2.epZ = hnd2.bsI().eR().rK().getGUID();
                }
                dfu2.eqa = this.aZn.aty().bWP().size();
                break;
            }
            case 4: {
                break;
            }
            default: {
                return;
            }
        }
        this.MessageDelegator.d(dfu2);
    }

    public final void a(ft[] ftArray) {
        this.a(lmr.lnS, ftArray, false);
    }

    protected final void a(int n2, ft[] ftArray, boolean bl2) {
        boolean bl3;
        assert (this.aZn != null);
        assert (ftArray != null);
        assert (ftArray.length > 0);
        itz itz2 = (itz)this.MessageDelegator.a(9229, this.GUID, this.MessageDelegator.getGUID());
        itz2.bt = n2;
        itz2.TargetObjectGUID = itz2.SourceObjectGUID = this.aZn.getGUID();
        itz2.ctM = ftArray;
        itz2.ctN = bl3 = ftArray[0].jY != 0;
        if (bl2) {
            itz2.aYS = 8;
        }
        this.MessageDelegator.w(itz2);
    }

    protected final void c(int n2, SFGUID sFGUID, SFGUID sFGUID2) {
        das das2 = (das)this.MessageDelegator.a(769, this.GUID, this.MessageDelegator.getGUID());
        das2.RelationType = n2;
        das2.wc = sFGUID;
        das2.wd = sFGUID2;
        this.MessageDelegator.w(das2);
    }

    protected final void fD(int n2) {
        assert (n2 > 0);
        gzg gzg2 = (gzg)this.MessageDelegator.a(6145, this.GUID, bvd.cXv);
        gzg2.bu = 2;
        gzg2.ResourceType = n2;
        gzg2.aJF = 1;
        gzg2.UG = this.GUID;
        this.MessageDelegator.y(gzg2);
    }

    protected final void e(SFGUID sFGUID, boolean bl2) {
        assert (sFGUID != null);
        int[] nArray = new int[]{5, 7};
        inw inw2 = (inw)this.MessageDelegator.a(21765, this.GUID, bvd.cVZ);
        inw2.mv = this.HV;
        inw2.bT = sFGUID;
        inw2.iZM = nArray;
        inw2.RV = bl2 ? 1 : 2;
        this.MessageDelegator.w(inw2);
    }

    public void cE(String string) {
        this.aZk = string;
    }
}

