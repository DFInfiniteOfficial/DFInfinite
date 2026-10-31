/*
 * Decompiled with CFR 0.152.
 *
 * [spawn health 2026-10-23, notes/spawn_health.md] SERVER-ONLY override of ipe (SFSystemObjectSpaceAI), identical to
 * Source/java_1048debug/ipe.java except:
 *  1. a(amd) (13320 spawn-sensor unregister from eal.azl): the original REMOVES the spawnpoint's record from jbe and then,
 *     when the GameLogic's AOI answer (11014 hju, which sets bvE) has not arrived yet, parks the request in bbq.bvG and
 *     returns. The later hju looks the record up in jbe (a(hju)), finds nothing and drops the answer, so the parked
 *     request is never completed: no 13321 dqp reaches the eal, which stays in sensor state WAITING_UNREG for good, and
 *     eal.azj() refuses to register a sensor in that state - the spawnpoint never sees a player again (and the GameLogic
 *     keeps the AOI). Linked-group members hit this on every hand-over that comes before the hju round trip (all of them
 *     in the first 45-75 s of game time, when eal.ayV releases a fresh member at once because ewU = T - fbP/2 < 0).
 *     Fix: the record stays in jbe until the unregister completes; a(hju) then finds it and finishes the parked request.
 *  2. the generic for-each over jbe.values() (line 180) casts explicitly (the decompiled form does not compile).
 * Never copy this class to Source/override (the client).
 */
import java.util.Map;
import spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType;
import spenefett.gamelogic.framework.object.ai.util.SFAIConstants$SFAIMonsterAttackSpeed;
import spenefett.gamelogic.framework.objectspace.SFSystemObjectSpace$States;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector3;

public class ipe
extends kjn {
    private final Map jbe = kvs.cgz();
    private final Map jbf = kvs.cgz();
    private final Map jbg = kvs.cgz();
    private boolean jbh = false;
    private int qD = 5;

    public ipe(isd isd2) {
        super(isd2);
    }

    public final Map bHY() {
        return this.jbg;
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        this.CurrentTime = sFGameTime;
        super.doTick(sFGameTime);
        if (hip.bqA() && this.kxp == SFSystemObjectSpace$States.STATE_IDLE && !this.jbh) {
            if (hip.iei && this.qD > 0) {
                --this.qD;
                return;
            }
            this.bHZ();
            this.jbh = true;
        }
    }

    @Override
    protected void a(cwg cwg2) {
        switch (cwg2.caC()) {
            case 12294: {
                this.handleObserverObserveStatusMessage((kae)cwg2);
                break;
            }
            default: {
                super.a(cwg2);
            }
        }
    }

    @Override
    protected void a(gry gry2) {
        Object object;
        assert (gry2 != null);
        gcu gcu2 = (gcu)this.gcl.br(gry2.egU);
        if (gcu2 == null) {
            dkh.c(5, "SFSystemObjectSpaceAI", "notifyCharacterAssembled() Could not find physicalobject " + gry2.egU);
            assert (false);
            return;
        }
        if (gcu2 instanceof cgv) {
            object = (cgv)this.gcl.br(gry2.egU);
            ((cgv)object).ex(gry2.dD);
        } else {
            object = (acd)this.gcl.br(gry2.egU);
            ((acd)object).aN(gry2.dD);
        }
        object = (dbo)this.a(13314, this.GUID, gry2.dD);
        if (gcu2 instanceof cyh) {
            ((dbo)object).emm = (cyh)((Object)gcu2);
        } else {
            ((dbo)object).emn = (acd)gcu2;
        }
        this.jbf.put(gry2.bp, object);
        this.sendAddStatusObserverMessage(gry2.bp);
        SFGUID sFGUID = gry2.egU.getOSGUID();
        if (this.jbg.containsKey(sFGUID)) {
            dkh.c(5, "SFSystemObjectSpaceAI", "notifyCharacterAssembled() COI for " + gry2.egU + " already exists");
        } else {
            this.jbg.put(sFGUID, gry2);
        }
    }

    @Override
    protected final void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11019: {
                this.a((bth)sFMessageBase);
                break;
            }
            case 11014: {
                this.a((hju)sFMessageBase);
                break;
            }
            case 11096: {
                this.a((kmh)sFMessageBase);
                break;
            }
            case 11015: {
                this.a((cvq)sFMessageBase);
                break;
            }
            case 11017: {
                this.a((fwh)sFMessageBase);
                break;
            }
            case 11027: {
                this.a((dfu)sFMessageBase);
                break;
            }
            case 11044: {
                this.a((iuv)sFMessageBase);
                break;
            }
            case 13318: {
                this.a((krs)sFMessageBase);
                break;
            }
            case 13330: {
                this.a((hwa)sFMessageBase);
                break;
            }
            case 13320: {
                this.a((amd)sFMessageBase);
                break;
            }
            case 13322: {
                this.a((ah)sFMessageBase);
                break;
            }
            case 13326: {
                this.a((cwq)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void ah(SFVector3 sFVector3) {
        assert (sFVector3 != null);
        gqz gqz2 = this.alm();
        gqz2.setGUID(bvd.cyr);
        gqz2.setPosition(sFVector3);
        gqz2.x(new SFVector3());
        this.a(gqz2);
        ezy ezy2 = this.cbW();
        ezy2.setGUID(bvd.cWZ);
        ezy2.setPosition(gqz2.getPosition());
        ezy2.setRotation(gqz2.getRotation());
        this.a(ezy2);
        this.dCK.bPY();
    }

    private void bHZ() {
        assert (hip.bqA()) : "Not standalone";
        cyr cyr2 = new cyr(SFPlayerAccessLevelType.PLAYER);
        cyr2.NodeID = 7000;
        cyr2.gP = 0;
        cyr2.M = 0;
        cyr2.gS = "AI";
        cyr2.OO = "";
        ljo ljo2 = (ljo)this.gcl.a(11059, this.GUID, bvd.cVV);
        ljo2.dMP = true;
        ljo2.llP = cyr2;
        this.gcl.d(ljo2);
    }

    private void a(bth bth2) {
        if (bth2.cPP) {
            Object object;
            this.kxp = SFSystemObjectSpace$States.STATE_SYNCHRONIZING;
            if (!this.jbe.isEmpty()) {
                for (Object jbeValue : this.jbe.values()) {
                    bbq bbq2 = (bbq)jbeValue;
                    this.a(bbq2.aHs, bbq2.Position, bbq2.bvF);
                }
            }
            if (hip.bqA() && !hip.ieh) {
                object = new SFVector3(0.0f, 0.0f, 0.0f);
                this.ah((SFVector3)object);
            }
            if (!hip.ieb) {
                object = (iqx)this.a(11521, this.GUID, bvd.cUQ);
                ((jjp)object).aL("xml-files/worlddata/" + hip.ieQ);
                ((iqx)object).mo(false);
                this.w((SFMessageBase)object);
            } else {
                object = (due)this.a(3845, this.GUID, bvd.cZo);
                this.w((SFMessageBase)object);
            }
        } else {
            this.kxr.aLX();
        }
    }

    private void a(ah ah2) {
        if (ah2.ConfigType <= 0) {
            return;
        }
        String string = null;
        switch (ah2.ConfigType) {
            case 36: {
                string = "ATTACK SPEED: VERY FAST";
                hpf.iul = SFAIConstants$SFAIMonsterAttackSpeed.VERY_FAST;
                break;
            }
            case 37: {
                string = "ATTACK SPEED: FAST";
                hpf.iul = SFAIConstants$SFAIMonsterAttackSpeed.FAST;
                break;
            }
            case 38: {
                string = "ATTACK SPEED: NORMAL";
                hpf.iul = SFAIConstants$SFAIMonsterAttackSpeed.NORMAL;
                break;
            }
            case 39: {
                string = "ATTACK SPEED: SLOW";
                hpf.iul = SFAIConstants$SFAIMonsterAttackSpeed.SLOW;
                break;
            }
            case 40: {
                string = "ATTACK SPEED: VERY SLOW";
                hpf.iul = SFAIConstants$SFAIMonsterAttackSpeed.VERY_SLOW;
                break;
            }
            case 33: {
                string = "ENABLE_IDLE";
                hpf.iuf = ah2.aS;
                break;
            }
            case 30: {
                string = "ENABLE_BATTLE_ROYAL";
                hpf.iuc = ah2.aS;
                break;
            }
            case 32: {
                string = "ENABLE_GLOBAL_SPAWNING";
                hpf.iue = ah2.aS;
                if (!hpf.iue) break;
                hpf.iud = false;
                break;
            }
            case 31: {
                string = "ENABLE_GLOBAL_DESPAWNING";
                hpf.iud = ah2.aS;
                if (!hpf.iud) break;
                hpf.iue = false;
                break;
            }
            case 34: {
                string = "ENABLE_MONSTERS_CHATTER";
                hpf.iug = ah2.aS;
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(cwq cwq2) {
        if (cwq2.efk <= 0) {
            return;
        }
        String string = null;
        switch (cwq2.efk) {
            case 1: {
                string = "AI_GLOBAL_RESPAWN_DELAY";
                hpf.itY = cwq2.efl;
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(krs krs2) {
        assert (this.kxp != SFSystemObjectSpace$States.STATE_IDLE);
        if (krs2.aHs == null) {
            return;
        }
        if (krs2.Position == null) {
            return;
        }
        bbq bbq2 = (bbq)this.jbe.get(krs2.aHs);
        if (bbq2 != null) {
            hca hca2 = (hca)this.a(13319, this.GUID, krs2.cC());
            hca2.hSR = false;
            this.w(hca2);
            return;
        }
        bbq2 = new bbq(this);
        bbq2.aHs = krs2.aHs;
        bbq2.Position = krs2.Position;
        bbq2.bvF = krs2.bvF;
        this.jbe.put(krs2.aHs, bbq2);
        this.a(bbq2.aHs, bbq2.Position, bbq2.bvF);
        hca hca3 = (hca)this.a(13319, this.GUID, krs2.cC());
        hca3.hSR = true;
        this.w(hca3);
    }

    private void a(hwa hwa2) {
        if (hwa2.aHs == null) {
            return;
        }
        if (hwa2.Position == null) {
            return;
        }
        this.b(hwa2.aHs, hwa2.Position, hwa2.bvF);
    }

    private void a(amd amd2) {
        assert (this.kxp != SFSystemObjectSpace$States.STATE_IDLE);
        if (amd2.aHs == null) {
            return;
        }
        bbq bbq2 = (bbq)this.jbe.get(amd2.aHs);
        if (bbq2 == null) {
            dqp dqp2 = (dqp)this.a(13321, this.GUID, amd2.cC());
            dqp2.eAc = false;
            this.w(dqp2);
            this.jbe.put(amd2.aHs, bbq2);
            return;
        }
        if (bbq2.bvE == null) {
            // [spawn health fix] keep the record in jbe: a(hju) finishes this parked request when the AOI answer arrives
            bbq2.bvG = amd2;
            return;
        }
        this.jbe.remove(amd2.aHs);
        this.kg(bbq2.bvE);
        dqp dqp3 = (dqp)this.a(13321, this.GUID, amd2.cC());
        dqp3.eAc = true;
        this.w(dqp3);
    }

    private void a(hju hju2) {
        if (hju2.bvE == null) {
            return;
        }
        if (hju2.aHs == null) {
            return;
        }
        bbq bbq2 = (bbq)this.jbe.get(hju2.aHs);
        if (bbq2 == null) {
            return;
        }
        bbq2.bvE = hju2.bvE;
        if (bbq2.bvG != null) {
            this.a(bbq2.bvG);
        }
    }

    private void a(kmh kmh2) {
    }

    private void a(cvq cvq2) {
        if (cvq2.dD == null) {
            return;
        }
        gry gry2 = new gry();
        gry2.dD = cvq2.dD;
        gry2.hCr = cvq2;
        this.b(gry2);
        hkb hkb2 = (hkb)this.a(11016, this.GUID, bvd.cVX);
        hkb2.ino = this.GUID;
        hkb2.dD = gry2.dD;
        hkb2.inn = lft.Ky(cvq2.ecW) ? 3 : 1;
        this.d(hkb2);
    }

    private void a(fwh fwh2) {
        gry gry2;
        if (fwh2.aEY) {
            assert (fwh2.acH != null);
            assert (fwh2.dD != null);
            gry2 = this.D(fwh2.dD, true);
            if (gry2 == null) {
                return;
            }
            if (gry2.hCr == null) {
                return;
            }
        } else {
            return;
        }
        gry2.acH = fwh2.acH;
        cvq cvq2 = gry2.hCr;
        cvq2.l(this.GUID);
        cvq2.hD(gry2.acH);
        this.w(cvq2);
        gry2.hCr = null;
    }

    private void handleObserverObserveStatusMessage(kae kae2) {
        if (kae2.jXC == null) {
            dkh.c(5, "SFSystemObjectSpaceAI", "handleObserverObserveStatusMessage() ObservedObjectGUID is null.");
            return;
        }
        dbo dbo2 = (dbo)this.jbf.remove(kae2.jXC);
        if (dbo2 == null) {
            dkh.c(5, "SFSystemObjectSpaceAI", "handleObserverObserveStatusMessage() No AIMessage mapped to GUID " + kae2.jXC);
            assert (false);
            return;
        }
        this.w(dbo2);
    }

    private void a(dfu dfu2) {
        switch (dfu2.iE) {
            case 1: {
                assert (dfu2.aZj > 0);
                assert (dfu2.epV != null);
                assert (dfu2.epW != null);
                assert (dfu2.epX != null);
                assert (dfu2.epY != null);
                assert (dfu2.eqa > 0);
                gry gry2 = this.D(dfu2.cC(), false);
                if (gry2 == null) {
                    dkh.c(5, "SFSystemObjectSpaceAI", "handleCharacterInfoNotificationMessage() Could not find a characterobjectinfo with SessionObjectGUID=" + dfu2.cC());
                    return;
                }
                gry2.egU = this.jh(dfu2.epV);
                gry2.bp = this.jh(dfu2.epW);
                gry2.hCs = this.jh(dfu2.epX);
                gry2.aNO = this.jh(dfu2.epY);
                gry2.eqa = dfu2.eqa;
                gry2.UG = gry2.egU.getOSGUID();
                gry2.hCt = false;
                gry2.hCu = false;
                gry2.eai = false;
                gry2.hCv = false;
                gry2.hCw = false;
                gry2.hCx = false;
                gry2.hCy = false;
                gry2.hCz = false;
                gry2.hCA = 0;
                lkc lkc2 = (lkc)this.a(13317, this.GUID, gry2.dD);
                lkc2.acH = gry2.acH;
                lkc2.mu = gry2.egU;
                lkc2.bp = gry2.bp;
                lkc2.aNO = gry2.aNO;
                lkc2.epW = dfu2.epW;
                this.w(lkc2);
                break;
            }
            case 4: {
                dkh.c(5, "SFSystemObjectSpaceAI", "handleCharacterInfoNotificationMessage() MonsterObject could not be created.");
                assert (false);
                return;
            }
            case 8: {
                assert (dfu2.aZj > 0);
                assert (dfu2.epV != null);
                assert (dfu2.epW != null);
                gry gry3 = this.D(dfu2.cC(), false);
                if (gry3 == null) {
                    dkh.c(5, "SFSystemObjectSpaceAI", "handleCharacterInfoNotificationMessage() Could not find a characterobjectinfo with SessionObjectGUID=" + dfu2.cC());
                    return;
                }
                gry3.egU = this.jh(dfu2.epV);
                gry3.bp = this.jh(dfu2.epW);
                gry3.UG = gry3.egU.getOSGUID();
                gry3.hCt = false;
                gry3.hCu = false;
                gry3.eai = false;
                gry3.hCv = true;
                gry3.hCw = true;
                gry3.hCx = false;
                gry3.hCy = true;
                gry3.hCz = true;
                gry3.hCA = 0;
                lkc lkc3 = (lkc)this.a(13317, this.GUID, gry3.dD);
                lkc3.acH = gry3.acH;
                lkc3.mu = gry3.egU;
                lkc3.bp = gry3.bp;
                lkc3.aNO = null;
                lkc3.epW = dfu2.epW;
                this.w(lkc3);
                break;
            }
            default: {
                dkh.c(5, "SFSystemObjectSpaceAI", "handleCharacterInfoNotificationMessage() InfoType is invalid: " + dfu2.iE);
                assert (false);
                return;
            }
        }
        this.lM(dfu2.cC());
    }

    private void a(iuv iuv2) {
        if (iuv2.bp == null) {
            return;
        }
        int n2 = bvd.cVV.getNodeID();
        ccg ccg2 = (ccg)this.a(11045, this.GUID, iuv2.cC());
        this.a(iuv2, ccg2);
        ccg2.bp = iuv2.bp;
        ccg2.lf = n2;
        this.w(ccg2);
    }

    private void sendAddStatusObserverMessage(SFGUID sFGUID) {
        assert (sFGUID != null);
        kz kz2 = (kz)this.a(12292, this.GUID, this.GUID);
        kz2.ri = 2;
        kz2.rj = sFGUID;
        this.a(kz2);
    }

    private void a(SFGUID sFGUID, SFVector3 sFVector3, float f2) {
        assert (sFGUID != null);
        assert (sFVector3 != null);
        fnx fnx2 = (fnx)this.a(11013, this.GUID, bvd.cVZ);
        fnx2.HV = this.GUID;
        fnx2.gjP = false;
        fnx2.aHs = sFGUID;
        fnx2.Position = sFVector3;
        fnx2.bvF = f2;
        this.d(fnx2);
    }

    private void b(SFGUID sFGUID, SFVector3 sFVector3, float f2) {
        assert (sFGUID != null);
        bbq bbq2 = (bbq)this.jbe.get(sFGUID);
        if (bbq2 == null) {
            dkh.c(5, "SFSystemObjectSpaceAI", "sendSystemUpdateAOIRequest(): Could not find SFSpawnPointInfo for " + sFGUID);
            return;
        }
        if (bbq2.bvE == null) {
            dkh.c(5, "SFSystemObjectSpaceAI", "sendSystemUpdateAOIRequest(): AOIGUID is null for " + sFGUID);
            return;
        }
        lvi lvi2 = (lvi)this.a(11095, this.GUID, bvd.cVZ);
        lvi2.HV = this.GUID;
        lvi2.bvE = bbq2.bvE;
        lvi2.Position = sFVector3;
        lvi2.bvF = f2;
        this.d(lvi2);
    }

    private void kg(SFGUID sFGUID) {
        assert (sFGUID != null);
        lzm lzm2 = (lzm)this.a(11046, this.GUID, bvd.cVZ);
        lzm2.HV = this.GUID;
        lzm2.bvE = sFGUID;
        this.d(lzm2);
    }
}

