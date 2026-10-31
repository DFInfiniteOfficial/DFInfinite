/*
 * OVERRIDE COPY of Source/java_merged/amh.java (SFGuiDarkfall main object) for the admin menu, 2026-10-20:
 * one edit in d(String,String,String): DfUiChatRoute.route() runs first (the New UI's chat commands; the /admin window only in
 * the admin build, plugged in by the admin dkh). [2026-10-24] No admin reference any more, so the player patch ships it too.
 */
/*
 * Decompiled with CFR 0.152.
 */
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import spenefett.gui.darkfall.SFGuiManagerDarkfall$OBSERVER_SOURCE;
import spenefett.util.SFGUID;
import spenefett.util.SFPersistence;
import spenefett.util.SFPersistentStore$Direction;
import spenefett.util.SFPoint;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class amh
extends bji
implements djv {
    public static amh aHw;
    private static final int aHx = 100;
    private static final String aHy = "xml-files/client/gui/gui_config.xml";
    private final how aHz;
    private final eys aHA = new eys();
    private final eys aHB = new eys();
    private final eys aHC = new eys();
    private final Map aHD = new HashMap();
    public final kqn aHE = new kqn();
    private final String[] aHF;
    public final Random aHG = new Random();
    public final ig aHH;
    public final hts aHI;
    public final bcc aHJ;
    public final bne aHK;
    public final ibo aHL;
    public final dxc aHM;
    public final gwx nk;
    public final kwk aHN;
    public final fta aHO;
    public final lxf aHP;
    public final jrv aHQ;
    public final dhn aHR;
    public final di aHS;
    public final ewy aHT;
    public final juc aHU;
    public final aua aHV;
    public final khf aHW;
    public final ctg aHX;
    public final dqw aHY;
    public final aep aHZ;
    public final ezv aIa;
    public final cxs aIb;
    private final hcz hz = new ihk(this);
    private final hcz aIc = new ihi(this);
    private final hcz aId = new ihh(this);
    private final hcz aIe = new ihg(this);
    private final aps aIf = new iha(this);
    private final aps aIg = new ihb(this);
    private final aps aIh = new ihd(this);
    private final aps aIi = new ihf(this);
    private final aps aIj = new igy(this);
    private final aps aIk = new etc(this);
    private final aps aIl = new esz(this);
    private final aps aIm = new etg(this);
    private final aps aIn = new etf(this);
    private final aps aIo = new esu(this);
    private final aps aIp = new esr(this);
    private final aps aIq = new esy(this);
    private final aps aIr = new esv(this);
    private final aps aIs = new esp(this);
    private final aps aIt = new eso(this);
    private final aps aIu = new esi(this);
    private final fak aIv = new esg(this);
    public final lrc aIw = new esf(this);
    private final hcz aIx = new ese(this);
    public final lrc aIy = new esc(this);
    private xe aIz;
    private hdz aIA;
    private boolean aIB;
    private int aIC;
    private kns aID;
    private cbc aIE;
    private String aIF;
    private aps aIG;
    private aps aIH;
    private int aII;

    public amh(SFGUID sFGUID, aup aup2, dsu dsu2, jav jav2, cxs cxs2, blq blq2, esj esj2, kki kki2, kki kki3, how how2, SFGUID sFGUID2, int n2, SFGUID sFGUID3, SFGUID sFGUID4, SFGUID sFGUID5, SFGUID sFGUID6, String[] stringArray) {
        super(sFGUID, aup2, dsu2, jav2, blq2, esj2, kki2, kki3);
        aHw = this;
        this.aHz = how2;
        this.aHz.check();
        this.aHF = stringArray;
        this.aIb = cxs2;
        this.aHE.ceB().pi(hip.icW);
        this.nk = new gwx(kki2, aup2, sFGUID3, sFGUID6, dsu2);
        this.aHN = new kwk(kki2, this.nk, aup2, sFGUID2, n2, sFGUID3, sFGUID4, sFGUID5, sFGUID6);
        this.aHO = new fta(kki2);
        this.aHH = new ig(kki2, this.nk);
        this.aHI = new hts(kki2, this.nk.hLI);
        this.aHJ = new bcc(kki2, this.aHN, this.aHI);
        this.aHK = new bne(kki2, this.aHN, this.aHI);
        this.aHL = new ibo(kki2);
        this.aHM = new dxc(kki2, this.nk, this.aHN);
        this.aHP = new lxf(this.aHN, this.gN);
        this.aHQ = new jrv(kki2, this.aHN);
        this.aHR = new dhn(kki2, this.aHN);
        this.aHS = new di(kki2);
        this.aHT = new ewy(kki2, this.aHN);
        this.aHU = new juc(kki2, this.aHN);
        this.aHV = new aua(kki2);
        this.aHW = new khf(kki2);
        this.aHX = new ctg(kki2);
        this.aHY = new dqw(this, sFGUID2);
        this.aHZ = new aep(this, kki2);
        this.aIa = new ezv(this);
        this.aIA = new hdz(this.cvq, true);
        this.aIA.aM(1.0);
        this.d(true);
        fhu fhu2 = (bou)this.fq.kyT.bR(2575);
        fhu2.l(bvd.cXH);
        fhu2.hD(bvd.cXo);
        ((bou)fhu2).cJj = null;
        ((bou)fhu2).cJk = false;
        this.fq.kyU.l(fhu2);
        fhu2 = (ljs)this.fq.kyT.bR(2576);
        fhu2.l(bvd.cXH);
        fhu2.hD(bvd.cXp);
        ((ljs)fhu2).llS = null;
        ((ljs)fhu2).cJk = false;
        this.fq.kyU.l(fhu2);
        this.a(SFPersistentStore$Direction.INPUT);
        this.zI();
        assert (this.aID != null);
    }

    public final String zx() {
        assert (this.isConstructed());
        assert (this.aIF != null);
        return this.aIF;
    }

    public final void zy() {
    }

    public final void zz() {
    }

    public final void zA() {
        SFVector3 sFVector3 = this.aHN.getPosition();
        sFVector3.x += this.bq(20.0f);
        sFVector3.y += this.bq(20.0f);
        sFVector3.z += this.bq(20.0f);
        this.fq.kyU.l(jly.a(this.fq.kyT, this.abu, this.cvr.EQ(), new lns("Test"), new lzk(16, 16, "gui/button/tree_expand_normal.dds"), sFVector3, 0.0f, new SFVector2(1.0f, 1.0f)));
    }

    private float bq(float f2) {
        return this.aHG.nextFloat() % (f2 * 2.0f) - f2;
    }

    public final kns zB() {
        return this.aID;
    }

    public final bcs cM() {
        return (bcs)this.aID;
    }

    public final gve zC() {
        return this.aHA;
    }

    public final gve zD() {
        return this.aHB;
    }

    public final gve zE() {
        assert (this.isConstructed());
        return this.aHC;
    }

    public final void a(boolean bl2, cbc cbc2) {
        assert (this.isConstructed());
        if (bl2) {
            assert (this.aIE == null);
            this.aIE = cbc2;
        } else {
            assert (this.aIE == cbc2);
            this.aIE = null;
        }
    }

    public final void a(hbe hbe2, String string) {
        assert (this.isConstructed());
        heu heu2 = (heu)this.fq.kyT.bR(2305);
        heu2.hD(bvd.cXO);
        heu2.aKO = new hbe[]{hbe2};
        heu2.bmb = string;
        this.fq.kyU.l(heu2);
    }

    public final void d(String string, String string2, String string3) {
        string = DfUiChatRoute.route(this, string, string3);   // New UI chat commands (/crosshair, /resetui, our ! commands; /admin in the admin build)
        if (string == null) {
            return;
        }
        assert (this.isConstructed());
        this.fq.kyU.l(khd.a(this.fq.kyT, bvd.cXN, string, string2, string3));
    }

    public final String[] zF() {
        assert (this.isConstructed());
        String[] stringArray = new String[this.aHF.length];
        System.arraycopy(this.aHF, 0, stringArray, 0, stringArray.length);
        return stringArray;
    }

    public final void zG() {
        assert (this.isConstructed());
        this.fq.kyU.l(jep.q(this.fq.kyT, bvd.cUM));
    }

    public final void u(int n2, int n3) {
        assert (this.isConstructed());
        this.fq.kyU.l(jgn.c(this.fq.kyT, bvd.cXO, n2, n3));
    }

    public final boolean zH() {
        assert (this.isConstructed());
        return this.aHE.ceC().getValue();
    }

    public final void a(boolean bl2, xe xe2) {
        assert (this.isConstructed());
        if (bl2) {
            assert (this.aIz == null) : this.aIz;
            this.aIz = xe2;
        } else {
            assert (this.aIz == xe2) : this.aIz;
            this.aIz = null;
        }
    }

    public final void a(clk clk2) {
        this.fq.kyU.l(ctc.a(this.fq.kyT, clk2.age(), clk2.agd(), clk2.abu, null, null, -1, -1));
    }

    public final void a(clk clk2, eio eio2, SFPoint sFPoint, int n2) {
        int n3;
        if (sFPoint == null) {
            n3 = -1;
        } else {
            n3 = ++this.aII;
            dul dul2 = new dul(eio2, n3, sFPoint);
            this.aHD.put(new Integer(n3), dul2);
        }
        this.fq.kyU.l(ctc.a(this.fq.kyT, clk2.age(), clk2.agd(), clk2.abu, eio2.fhC.KN.abu, eio2.fhC.fnQ.KN.abu, n2, n3));
    }

    public final void a(clk clk2, clk clk3) {
        this.fq.kyU.l(ctc.a(this.fq.kyT, clk2.age(), clk2.agd(), clk2.abu, clk3.abu, clk3.age(), -1, -1));
    }

    public final void a(clk clk2, int n2, eio eio2, int n3, SFPoint sFPoint, int n4) {
        int n5;
        if (n2 == 0) {
            this.a(clk2, eio2, sFPoint, n4);
            return;
        }
        if (sFPoint == null) {
            n5 = -1;
        }
        n5 = ++this.aII;
        dul dul2 = new dul(eio2, n5, sFPoint);
        this.aHD.put(new Integer(n5), dul2);
        this.fq.kyU.l(ivt.a(this.fq.kyT, clk2.age(), 2, clk2.agd(), clk2.abu, n2, n3, n4, eio2.fhC.fnQ.KN.abu, eio2.fhC.KN.abu, null, n5));
    }

    public final void a(clk clk2, int n2, int n3) {
        if (n2 == 0) {
            this.a(clk2);
            return;
        }
        this.fq.kyU.l(ivt.a(this.fq.kyT, clk2.age(), 4, clk2.agd(), clk2.abu, n2, n3, -1, null, null, null, -1));
    }

    public final void b(clk clk2, clk clk3) {
        this.fq.kyU.l(ivt.a(this.fq.kyT, clk2.age(), 1, clk2.agd(), clk2.abu, 0, 0, -1, clk3.age(), clk3.agd(), clk3.abu, -1));
    }

    public final void a(clk clk2, int n2, clk clk3, int n3) {
        if (n2 == 0) {
            this.b(clk2, clk3);
            return;
        }
        this.fq.kyU.l(ivt.a(this.fq.kyT, clk2.age(), 8, clk2.agd(), clk2.abu, n2, n3, -1, clk3.age(), clk3.agd(), clk3.abu, -1));
    }

    public final void c(iya iya2) {
        this.fq.kyU.l(dku.a(this.fq.kyT, iya2));
    }

    public final void a(kns kns2) {
        assert (this.isConstructed());
        assert (this.aID == null);
        assert (kns2 != null);
        this.aID = kns2;
        this.aID.a(SFPersistentStore$Direction.INPUT);
    }

    private void zI() {
        bcs bcs2 = new bcs(this, this.aHz);
        this.a(bcs2);
        bcs2.Ja();
    }

    public final void zJ() {
        assert (this.aID != null);
        this.aID.a(SFPersistentStore$Direction.OUTPUT);
        this.aID.dispose();
        this.aID = null;
    }

    public final String cq(String string) {
        assert (this.isConstructed());
        return string + ".xml";
    }

    @Override
    public final boolean persistentPersist(SFPersistence sFPersistence) {
        boolean bl2 = false;
        bl2 |= sFPersistence.persist("Hotbar", this.aHP);
        bl2 |= sFPersistence.persist("DebugOptions", this.aHE);
        bl2 |= sFPersistence.persist("EngineOptions", this.aHW);
        bl2 |= sFPersistence.persist("AudioOptions", this.aHX);
        // [music switch 2026-10-31] the music on / off switch (scope DfAudio, absent = on) and, on load, the saved music
        // volume straight into fvx.gVR (the game's own route ctg -> ibg -> ias is kept; this only makes the start-up value sure)
        DfMusic.persist(sFPersistence.newScope("DfAudio"));
        if (sFPersistence.isReading()) DfMusic.volumeApplied(this.aHX.dZL.bed().getValue());
        return bl2;
    }

    /** [music switch 2026-10-31] write gui_manager_persistence.xml now (Options > Audio Apply, /music on|off) */
    public final void dfSaveManager() {
        this.a(SFPersistentStore$Direction.OUTPUT);
    }

    protected void a(SFGuiManagerDarkfall$OBSERVER_SOURCE sFGuiManagerDarkfall$OBSERVER_SOURCE, SFGUID sFGUID) {
        switch (sFGuiManagerDarkfall$OBSERVER_SOURCE) {
            case INVALID: {
                assert (false);
                return;
            }
            case PLAYER_SKILL_EXTENSIONS_UPDATE: {
                this.aHN.chK();
                return;
            }
            case PLAYER_SKILLS_UPDATE: {
                this.aHN.chL();
                return;
            }
            case PLAYER_MODIFIERS_UPDATE: {
                this.aHN.chM();
                return;
            }
            case CURRENT_ITEM_UPDATE: {
                this.aHN.chI();
                return;
            }
            case PLAYER_STATS_UPDATE: {
                this.aHN.chJ();
                return;
            }
            case CHAT_LOG_UPDATED: {
                this.aHB.aKM();
                return;
            }
            case INTERACTION_QUEST_DEFS_UPDATE: {
                this.aHM.awZ();
                return;
            }
            case INVENTORY_UPDATE: 
            case INVENTORY_VW_UPDATE: {
                this.fq.kyU.l(cnm.g(this.fq.kyT, sFGUID));
                return;
            }
            case TRADING_SESSION_STATE_UPDATE: {
                if (this.aHH.fJ()) {
                    this.aHH.fT();
                }
                return;
            }
        }
        assert (false) : sFGuiManagerDarkfall$OBSERVER_SOURCE;
    }

    @Override
    protected void ah() {
        this.a(SFPersistentStore$Direction.OUTPUT);
        this.zJ();
        assert (this.aID == null);
        this.d(false);
        this.aIa.dispose();
        this.aHU.dispose();
        this.aHT.dispose();
        this.aHS.dispose();
        this.aHR.dispose();
        this.aHQ.dispose();
        this.aHP.dispose();
        this.aHM.dispose();
        this.aHL.dispose();
        this.aHK.dispose();
        this.aHJ.dispose();
        this.aHI.dispose();
        this.aHH.dispose();
        this.aHO.dispose();
        this.aHN.dispose();
        this.nk.dispose();
        this.aHV.dispose();
        this.aHW.dispose();
        this.aHX.dispose();
        this.aHY.dispose();
        this.aHZ.dispose();
        this.aIA.stop();
        this.aIA = null;
        assert (this.aHA.isEmpty());
        assert (this.aHB.isEmpty());
        assert (this.aHC.isEmpty());
        super.ah();
        aHw = null;
    }

    private void a(SFPersistentStore$Direction sFPersistentStore$Direction) {
        String string = this.cq("gui_manager_persistence");
        fbp.a(this, sFPersistentStore$Direction, string, "GuiManagerPersistence", hip.icW);
    }

    private void zK() {
        hvg hvg2 = this.aID.btl();
        kns kns2 = this.aID;
        this.zJ();
        this.a(kns2);
        this.aID.c(hvg2);
    }

    private final void a(SFGUID sFGUID, SFGUID sFGUID2, SFVector3 sFVector3) {
        this.aIa.c(sFGUID, sFGUID2, sFVector3);
    }

    private void a(boolean bl2, int n2, int n3, jnu jnu2, SFGUID sFGUID, SFGUID sFGUID2, SFGUID sFGUID3, SFGUID sFGUID4) {
        dul dul2;
        eis eis2;
        eis eis3;
        if (sFGUID2 == null) {
            eis3 = null;
        } else {
            eis3 = this.nk.I(jnu2.cC(), sFGUID2);
            if (eis3 == null) {
                return;
            }
        }
        if (sFGUID4 == null) {
            eis2 = null;
        } else {
            eis2 = this.nk.I(jnu2.cC(), sFGUID4);
            if (eis2 == null) {
                return;
            }
        }
        if (n3 == -1) {
            dul2 = null;
        } else {
            dul2 = (dul)this.aHD.remove(new Integer(n3));
            assert (dul2 != null);
        }
        if (!bl2) {
            if (eis3 != null) {
                eis3.aDx();
            }
            if (eis2 != null) {
                eis2.aDx();
            }
        } else {
            switch (n2) {
                case -1: {
                    break;
                }
                case 2: {
                    assert (n3 != -1);
                    break;
                }
                case 8: {
                    assert (n3 == -1);
                    break;
                }
                default: {
                    assert (n3 == -1);
                    break;
                }
            }
            if (dul2 != null) {
                SFGUID sFGUID5 = sFGUID3 == null ? sFGUID : sFGUID3;
                clk clk2 = this.nk.hLI.fz(sFGUID5);
                if (!(clk2 == null || dul2.eGd.fhC.isConstructed() && dul2.eGd.fhC.d(clk2))) {
                    clk2 = null;
                }
                if (clk2 == null) {
                    if (dul2.eGg < 100) {
                        ++dul2.eGg;
                        jnu2.l(this.abu);
                        this.fq.kyU.l(jnu2);
                        this.aHD.put(new Integer(n3), dul2);
                    } else {
                        if (eis3 != null) {
                            eis3.aDx();
                        }
                        if (eis2 != null) {
                            eis2.aDx();
                        }
                    }
                    return;
                }
                dul2.eGd.c(clk2, dul2.eGf);
            }
        }
    }

    private final inm a(fbg fbg2) {
        int n2 = fbg2.aLV().getType();
        if (fbg2 instanceof hkl) {
            return new aur(n2);
        }
        if (fbg2 instanceof iur) {
            return new bie(n2);
        }
        return null;
    }

    private void d(boolean bl2) {
        eoq.a(bl2, this.fq, bvd.cXO, 1, SFGuiManagerDarkfall$OBSERVER_SOURCE.CHAT_LOG_UPDATED.ordinal());
        this.gN.a(bl2, fti.gSn, this.aIv);
        this.JP.aun().a(bl2, this.hz);
        this.cvs.Sj().a(bl2, this.aIx);
        this.aIA.bpa().a(bl2, this.aIc);
        this.aHE.ceB().gO().a(bl2, this.aId);
        this.aHE.ceG().gO().a(bl2, this.aIe);
        this.fq.dIH.a(bl2, jyd.class, this.aIn);
        this.fq.dIH.a(bl2, ghz.class, this.aIf);
        this.fq.dIH.a(bl2, fyg.class, this.aIg);
        this.fq.dIH.a(bl2, ivz.class, this.aIi);
        this.fq.dIH.a(bl2, hsq.class, this.aIj);
        this.fq.dIH.a(bl2, co.class, this.aIk);
        this.fq.dIH.a(bl2, jbs.class, this.aIl);
        this.fq.dIH.a(bl2, jvs.class, this.aIm);
        this.fq.dIH.a(bl2, hta.class, this.aIo);
        this.fq.dIH.a(bl2, ekr.class, this.aIp);
        this.fq.dIH.a(bl2, ant.class, this.aIq);
        this.fq.dIH.a(bl2, inc.class, this.aIr);
        this.fq.dIH.a(bl2, ixw.class, this.aIh);
        this.fq.dIH.a(bl2, hqm.class, this.aIs);
        this.fq.dIH.a(bl2, jem.class, this.aIt);
        this.fq.dIH.a(bl2, rm.class, this.aIu);
        this.fq.kyU.l(bic.b(this.fq.kyT, this.abu, bl2));
    }

    static /* synthetic */ boolean a(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean b(amh amh2) {
        return amh2.aIB;
    }

    static /* synthetic */ void c(amh amh2) {
        amh2.zK();
    }

    static /* synthetic */ boolean a(amh amh2, boolean bl2) {
        amh2.aIB = bl2;
        return amh2.aIB;
    }

    static /* synthetic */ boolean d(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ kns e(amh amh2) {
        return amh2.aID;
    }

    static /* synthetic */ int f(amh amh2) {
        return amh2.aIC;
    }

    static /* synthetic */ boolean g(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean h(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ how i(amh amh2) {
        return amh2.aHz;
    }

    static /* synthetic */ boolean j(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean k(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ xe l(amh amh2) {
        return amh2.aIz;
    }

    static /* synthetic */ boolean m(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean n(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ inm a(amh amh2, fbg fbg2) {
        return amh2.a(fbg2);
    }

    static /* synthetic */ boolean o(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ String a(amh amh2, String string) {
        amh2.aIF = string;
        return amh2.aIF;
    }

    static /* synthetic */ eys p(amh amh2) {
        return amh2.aHC;
    }

    static /* synthetic */ boolean q(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ cbc r(amh amh2) {
        return amh2.aIE;
    }

    static /* synthetic */ boolean s(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ void a(amh amh2, boolean bl2, int n2, int n3, jnu jnu2, SFGUID sFGUID, SFGUID sFGUID2, SFGUID sFGUID3, SFGUID sFGUID4) {
        amh2.a(bl2, n2, n3, jnu2, sFGUID, sFGUID2, sFGUID3, sFGUID4);
    }

    static /* synthetic */ boolean t(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ aps u(amh amh2) {
        return amh2.aIH;
    }

    static /* synthetic */ aps v(amh amh2) {
        return amh2.aIG;
    }

    static /* synthetic */ void a(amh amh2, SFPersistentStore$Direction sFPersistentStore$Direction) {
        amh2.a(sFPersistentStore$Direction);
    }

    static /* synthetic */ boolean w(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean x(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ boolean y(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ void a(amh amh2, SFGUID sFGUID, SFGUID sFGUID2, SFVector3 sFVector3) {
        amh2.a(sFGUID, sFGUID2, sFVector3);
    }

    static /* synthetic */ boolean z(amh amh2) {
        return amh2.isConstructed();
    }

    static /* synthetic */ eys A(amh amh2) {
        return amh2.aHA;
    }

    static /* synthetic */ aps a(amh amh2, aps aps2) {
        amh2.aIH = aps2;
        return amh2.aIH;
    }

    static /* synthetic */ aps b(amh amh2, aps aps2) {
        amh2.aIG = aps2;
        return amh2.aIG;
    }
}

