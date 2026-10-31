/*
 * Decompiled with CFR 0.152.
 *
 * override_ui [vanilla party markers 2026-10-23, Source/notes/map_sharing.md 7]: SFPartyClient, the jar's code except that
 * the game's own map marker of a party member ("r_Marker Party Player", minimap / world map) follows the "Share my
 * position" toggle like the New UI's dots: it is drawn only while DfUiMapDots.vanillaMarker allows it (both sides share =
 * the server lists that member in the [mapdots] feed; a member whose position never arrived is never drawn at 0,0). The
 * server withholds the position itself too (ggl override); this hides the marker that would stay at its last spot.
 * The party frames (names, health) are unchanged.
 */
import java.awt.Color;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.gamelogic.message.gui.SFGuiMarkerRequestMessage$OPERATION;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class cfu
extends aga
implements lct {
    private Map dCs = kvs.cgz();
    private int lf = 0;
    private SFVector3 dCt = null;
    private SFGUID dCu = null;
    private boolean dCv = false;
    private boolean dCw = false;
    public boolean dCx = false;
    private boolean dCy = false;
    private List dCz = kvs.cgy();
    /** [vanilla party markers] members (TZ) whose position arrived at least once; when the gate was last checked */
    private java.util.Set dfKnown = new java.util.HashSet();
    private long dfNextCheck = 0L;

    @Override
    public final void cleanUp() {
        Object object2;
        assert (bvd.cZf != null);
        super.cleanUp();
        if (this.dCt != null) {
            this.adm();
        }
        if (!this.dCw) {
            return;
        }
        if (this.dCy) {
            this.adl();
        }
        for (Object dfO : this.dCs.values()) {
            if (((ale)dfO).aFn.baX == null) continue;
            this.a(((ale)dfO).aFn);
        }
        hwb hwb2 = (hwb)this.MessageDelegator.a(17943, this.GUID, bvd.cXH);
        this.MessageDelegator.w(hwb2);
        object2 = (ezc)this.MessageDelegator.a(17950, this.GUID, bvd.cXq);
        ((ezc)object2).aeo = false;
        ((ezc)object2).fJr = true;
        ((ezc)object2).OB = null;
        this.MessageDelegator.w((SFMessageBase)object2);
        bvd.cZf = null;
    }

    @Override
    public final void doTick(SFGameTime sFGameTime) {
        if (!this.dCw) {
            return;
        }
        long dfNow = System.currentTimeMillis();
        if (!this.dCv && dfNow >= this.dfNextCheck) {
            this.dfNextCheck = dfNow + 1000L;
            if (this.dfGateChanged(dfNow)) {
                this.dCv = true;
            }
        }
        if (this.dCv) {
            this.adi();
            this.dCv = false;
            this.dCx = false;
        }
        if (this.dCt != null && !this.dCy) {
            this.adj();
        }
    }

    @Override
    public final void initialize() {
        assert (bvd.cZf == null);
        super.initialize();
        has has2 = (has)this.MessageDelegator.a(17946, this.GUID, bvd.cUM);
        this.MessageDelegator.w(has2);
    }

    @Override
    public final void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11009: {
                this.a((qb)sFMessageBase);
                break;
            }
            case 11033: {
                this.a((brv)sFMessageBase);
                break;
            }
            case 17945: {
                this.a((dov)sFMessageBase);
                break;
            }
            case 17947: {
                this.a((kri)sFMessageBase);
                break;
            }
            case 2574: {
                this.b((cxh)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void b(cxh cxh2) {
        if (this.dCw == cxh2.dCw) {
            dkh.c(5, "SFPartyClient", "handleGuiStateChangedMessage() GuiCreated has not changed.");
            return;
        }
        this.dCw = cxh2.dCw;
        if (this.dCw) {
            vh vh2 = (vh)this.MessageDelegator.a(17942, this.GUID, bvd.cXH);
            this.MessageDelegator.w(vh2);
            this.dCv = true;
            this.dCx = true;
            this.dCy = false;
        }
    }

    private void a(kri kri2) {
        this.dCw = kri2.dCw;
        if (!this.dCw) {
            return;
        }
        vh vh2 = (vh)this.MessageDelegator.a(17942, this.GUID, bvd.cXH);
        this.MessageDelegator.w(vh2);
    }

    private void a(dov dov2) {
        if (dov2.eya) {
            SFVector3 sFVector3;
            jhk jhk2 = (jhk)this.MessageDelegator.aKm().bkz().br(bvd.cWW);
            if (jhk2 == null) {
                dkh.c(5, "SFPartyClient", "handlePartyWaypointMessage: ActionHandler is null");
                this.MessageDelegator.y(dov2);
                return;
            }
            if (jhk2.bPW() == null) {
                dkh.c(5, "SFPartyClient", "handlePartyWaypointMessage: PlayerMovementHandler is null");
                this.MessageDelegator.y(dov2);
                return;
            }
            if (jhk2.bPW().dy() == null) {
                dkh.c(5, "SFPartyClient", "handlePartyWaypointMessage: PlayerObject is null");
                this.MessageDelegator.y(dov2);
                return;
            }
            if (jhk2.bPW().dy().bu() == null) {
                dkh.c(5, "SFPartyClient", "handlePartyWaypointMessage: getMeshObject is null");
                this.MessageDelegator.y(dov2);
                return;
            }
            if (jhk2.bPW().dy().bu().getPosition() == null) {
                dkh.c(5, "SFPartyClient", "handlePartyWaypointMessage: getMeshObject Position is null");
                this.MessageDelegator.y(dov2);
                return;
            }
            dov2.dCt = sFVector3 = jhk2.bPW().dy().bu().getPosition();
        }
        dov2.l(this.GUID);
        dov2.hD(bvd.d(this.lf, this.GUID));
        this.MessageDelegator.w(dov2);
    }

    private void adi() {
        assert (this.dCw);
        this.dCz.clear();
        for (Object object : this.dCs.values()) {
            if (!((ale)object).jE) {
                if (!((ale)object).ys()) continue;
                ((ale)object).jE = true;
            }
            this.dCz.add(((ale)object).yt());
            if (this.dfAllowed((ale)object, System.currentTimeMillis())) {
                this.b(((ale)object).aFn);
            } else if (((ale)object).aFn.baX != null) {
                this.a(((ale)object).aFn);
            }
        }
        if (!this.dCz.isEmpty()) {
            Object object;
            bqy[] bqyArray = (bqy[])this.dCz.toArray(new bqy[this.dCz.size()]);
            object = (huh)this.MessageDelegator.a(17944, this.GUID, bvd.cXH);
            ((huh)object).izZ = bqyArray;
            this.MessageDelegator.w((SFMessageBase)object);
        }
    }

    private void b(int n2, SFGUID sFGUID, int n3, int n4) {
        assert (n2 > 0);
        assert (sFGUID != null);
        assert (n4 > 0);
        if (this.dCs.containsKey(n2)) {
            dkh.c(5, "SFPartyClient", "createPartyMember() MemberInfo for member " + n2 + " already exists.");
            return;
        }
        ass ass2 = new ass();
        ass2.baX = null;
        ass2.Position = new SFVector3(0.0f, 0.0f, 0.0f);
        ass2.hO = new lzk(16, 16, "gui/targeticons/take.dds");
        ass2.baY = null;
        cex cex2 = (cex)hsj.bvJ().pi(n4);
        lzk lzk2 = new lzk(64, 64, cex2.Km());
        ale ale2 = new ale();
        ale2.TZ = n2;
        ale2.OB = bvd.i(sFGUID, this.GUID.getNodeID());
        ale2.ResourceType = n4;
        ale2.aFm = lzk2;
        ale2.Color = new SFColorRGBA(Color.pink);
        ale2.kS = n3;
        ale2.aFn = ass2;
        ale2.jE = false;
        this.dCs.put(ale2.TZ, ale2);
        this.dCv = true;
        ezc ezc2 = (ezc)this.MessageDelegator.a(17950, this.GUID, bvd.cXq);
        ezc2.aeo = true;
        ezc2.OB = ale2.OB;
        this.MessageDelegator.w(ezc2);
    }

    private void adj() {
        assert (this.dCw);
        assert (!this.dCy);
        assert (this.dCt != null);
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.CREATE;
        jly2.abu = this.GUID;
        jly2.Ou = new lns("Waypoint");
        jly2.hO = new lzk(16, 16, "gui/targeticons/take.dds");
        jly2.ResourceType = lft.lbM;
        jly2.egB = this.dCt;
        jly2.Rotation = 0.0f;
        jly2.auR = new SFVector2(1.0f, 1.0f);
        this.MessageDelegator.w(jly2);
        this.dCy = true;
    }

    private void adk() {
        assert (this.dCt != null);
        assert (this.dCu == null);
        this.dCu = this.MessageDelegator.bk(bvd.cZb);
        gmp gmp2 = (gmp)this.MessageDelegator.a(13057, this.GUID, bvd.cZb);
        gmp2.SpecialEffectType = lut.lxL;
        gmp2.kl = this.dCu;
        gmp2.TargetPosition = this.dCt;
        this.MessageDelegator.w(gmp2);
    }

    private void a(ass ass2) {
        assert (this.dCw);
        assert (ass2 != null);
        assert (ass2.baX != null);
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.DELETE;
        jly2.abu = ass2.baX;
        this.MessageDelegator.w(jly2);
        this.MessageDelegator.gA(ass2.baX);
        ass2.baX = null;
    }

    private void lo(int n2) {
        assert (n2 > 0);
        ale ale2 = (ale)this.dCs.remove(n2);
        this.dfKnown.remove(new Integer(n2));
        if (ale2 == null) {
            dkh.c(5, "SFPartyClient", "removePartyMemberInfo() Could not find memberinfo for member " + n2);
            return;
        }
        if (ale2.jE && ale2.aFn.baX != null && this.dCw) {
            this.a(ale2.aFn);
        }
        this.dCv = true;
        ezc ezc2 = (ezc)this.MessageDelegator.a(17950, this.GUID, bvd.cXq);
        ezc2.aeo = false;
        ezc2.OB = ale2.OB;
        this.MessageDelegator.w(ezc2);
    }

    private void adl() {
        if (!this.dCy) {
            return;
        }
        assert (this.dCw);
        assert (this.dCy);
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.DELETE;
        jly2.abu = this.GUID;
        this.MessageDelegator.w(jly2);
    }

    private void adm() {
        if (this.dCu == null) {
            return;
        }
        assert (this.dCu != null);
        cvu cvu2 = (cvu)this.MessageDelegator.a(13058, this.GUID, bvd.cZb);
        cvu2.eer = 1;
        cvu2.kl = this.dCu;
        this.MessageDelegator.w(cvu2);
        this.dCu = null;
    }

    private void b(ass ass2) {
        assert (this.dCw);
        assert (ass2 != null);
        assert (ass2.baY != null);
        jly jly2 = (jly)this.MessageDelegator.a(2571, this.GUID, bvd.cXH);
        if (ass2.baX == null) {
            jly2.jKl = SFGuiMarkerRequestMessage$OPERATION.CREATE;
            ass2.baX = this.MessageDelegator.DT();
        } else {
            jly2.jKl = this.dCx ? SFGuiMarkerRequestMessage$OPERATION.CREATE : SFGuiMarkerRequestMessage$OPERATION.MODIFY;
        }
        jly2.abu = ass2.baX;
        jly2.Ou = ass2.baY;
        jly2.hO = ass2.hO;
        jly2.ResourceType = lft.lbL;
        jly2.egB = ass2.Position;
        jly2.Rotation = ass2.Rotation;
        jly2.auR = ass2.auR;
        this.MessageDelegator.w(jly2);
    }

    private void ad(int n2, int n3) {
        assert (this.dCw);
        assert (n2 > 0);
        ale ale2 = (ale)this.dCs.get(n2);
        if (ale2 == null) {
            dkh.c(5, "SFPartyClient", "updatePartyMemberInfo() Could not find memberinfo for member " + n2);
            return;
        }
        ale2.kS = n3;
        this.dCv = true;
    }

    private void a(dng dng2) {
        assert (dng2 != null);
        assert (dng2.tj > 0);
        assert (dng2.aGI > 0);
        if ((dng2.aGI & 1) > 0) {
            this.b(dng2.TZ, dng2.OB, dng2.kS, dng2.ResourceType);
        }
        if ((dng2.aGI & 2) > 0 && !this.dCs.containsKey(dng2.TZ)) {
            this.b(dng2.TZ, dng2.OB, dng2.kS, dng2.ResourceType);
        }
        if ((dng2.aGI & 8) > 0) {
            this.ad(dng2.TZ, dng2.kS);
        }
        if ((dng2.aGI & 4) > 0) {
            this.lo(dng2.TZ);
        }
    }

    private void a(qb qb2) {
        assert (this.Initialized);
        if (qb2.Lh <= 0) {
            dkh.c(5, "SFPartyClient", "handleSystemCompositeUpdateMessage() StateObjectID is invalid.");
            return;
        }
        if (qb2.Li == null) {
            dkh.c(5, "SFPartyClient", "handleSystemCompositeUpdateMessage() PropertyUpdates array is null.");
            return;
        }
        ale ale2 = (ale)this.dCs.get(qb2.Lh);
        if (ale2 == null) {
            dkh.c(5, "SFPartyClient", "handleSystemCompositeUpdateMessage() Could not find memberinfo for member " + qb2.Lh);
            return;
        }
        ass ass2 = ale2.aFn;
        assert (ass2 != null);
        boolean bl2 = false;
        block8: for (enm enm2 : qb2.Li) {
            switch (enm2.tj) {
                case 5: {
                    SFVector3 sFVector3;
                    Object object = ((ckd)enm2).dHj;
                    if (object == null) {
                        dkh.c(5, "SFPartyClient", "handleSystemCompositeUpdateMessage() DataArray is null.");
                        continue block8;
                    }
                    ass2.Position = sFVector3 = ((mq)object).jH();
                    this.dfKnown.add(new Integer(ale2.TZ));
                    continue block8;
                }
                case 1: {
                    ale2.FirstName = ((cho)enm2).Value;
                    bl2 = true;
                    continue block8;
                }
                case 2: {
                    ale2.LastName = ((cho)enm2).Value;
                    bl2 = true;
                    continue block8;
                }
                case 3: {
                    ale2.K = ((cho)enm2).Value;
                    continue block8;
                }
                case 4: {
                    ale2.aFl = ((cho)enm2).Value;
                    continue block8;
                }
                case 352: {
                    Object object = (adn)enm2;
                    ale2.Ld = ((adn)object).ake;
                    ale2.Le = ((adn)object).akd;
                    continue block8;
                }
                default: {
                    dkh.c(5, "SFPartyClient", "handleSystemCompositeUpdateMessage() Unhandled propertyupdate received: " + enm2);
                    assert (false);
                    return;
                }
            }
        }
        if (bl2) {
            ass2.baY = new lns(ale2.FirstName + " " + ale2.LastName);
        }
        this.dCv = true;
    }

    private void a(brv brv2) {
        if (brv2.Li == null) {
            dkh.c(5, "SFPartyClient", "handleSystemSubscriptionEventMessage() PropertyUpdates array is null.");
            return;
        }
        if (!this.Initialized) {
            this.lf = brv2.cC().getNodeID();
        }
        enm[] enmArray = brv2.Li;
        int n2 = enmArray.length;
        for (int i2 = 0; i2 < n2; ++i2) {
            if (enmArray[i2].tj == 1) {
                if (this.dCt != null) {
                    if (this.dCw) {
                        this.adl();
                    }
                    this.dCy = false;
                    this.adm();
                }
                this.dCt = ((gne)enmArray[i2]).blw;
                if (this.dCt == null) continue;
                this.adk();
                continue;
            }
            if (enmArray[i2] instanceof dng) {
                this.a((dng)enmArray[i2]);
                continue;
            }
            dkh.c(5, "SFPartyClient", "handleSystemSubscriptionEventMessage() Unhandled propertyupdate received: " + enmArray[i2].getClass().getName());
            dkh.c(5, "SFPartyClient", "handleSystemSubscriptionEventMessage() PropertyID=" + enmArray[i2].tj);
        }
    }

    /** [vanilla party markers] may this member's marker be drawn now */
    private boolean dfAllowed(ale ale2, long l2) {
        if (ale2.OB == null) {
            return false;
        }
        return DfUiMapDots.vanillaMarker(ale2.OB.getObjectSpaceGUID(), this.dfKnown.contains(new Integer(ale2.TZ)), l2);
    }

    /** [vanilla party markers] true when a member's marker should appear or go (the share state or the feed changed) */
    private boolean dfGateChanged(long l2) {
        for (Object object : this.dCs.values()) {
            ale ale2 = (ale)object;
            if (!ale2.jE) continue;
            boolean bl2 = ale2.aFn.baX != null;
            if (bl2 != this.dfAllowed(ale2, l2)) {
                return true;
            }
        }
        return false;
    }
}
