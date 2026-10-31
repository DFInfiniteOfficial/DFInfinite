/*
 * [quest chains 2026-10-22, notes/quest_chains_impl.md] SERVER-SIDE override of kjr (SFActiveQuestManager, one per
 * vendor quest server). Source: Source/java_1048debug/kjr.java (CFR 0.152), two kinds of change:
 *  1. R(SFGUID, int) "verifyQuestMessage" never compared the sub-quest type it is given with the current sub quest.
 *     kqj's kill / gather / create / use-skill handlers then cast the current sub quest to their own type, so a kill
 *     reported after a ChainQuest kill step had already advanced to its delivery step (two kills in one tick, an AoE,
 *     a kill in flight) threw "ClassCastException: jlw cannot be cast to ift" in kqj.a(ec) - and that kills the whole
 *     GameLogic host (reproduced on the chaintest stack with f18_an_ambitious_researcher). Now R answers false.
 *  2. six raw-type for-each loops of the decompiler output got casts so the file compiles; no behaviour change.
 * Installed in Source/server_host/classes only (default package, before the jar on the class path).
 */
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.object.interaction.quest.utils.QuestMarkerTypes;
import spenefett.gamelogic.framework.quest.definition.SFComplexQuestDefinitionNew;
import spenefett.gamelogic.framework.quest.definition.SFQuestDefinition$QuestTypes;
import spenefett.gamelogic.framework.quest.definition.SFSimpleQuestDefinitionNew;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public class kjr
extends esw {
    private final kqj kys;
    private Map dHs = null;
    private final Map kyt = kvs.cgJ();
    private ksq kyu = null;
    private efe kyv = null;
    private auc kyw = null;
    private final Map kyx = kvs.cgz();
    private final Map kyy = kvs.cgz();
    private int kyz = 0;
    private final Map kyA = kvs.cgz();

    public kjr(kqj kqj2) {
        this.kys = kqj2;
        DfQuestTargets.bootstrap();   // [quest targets 2026-10-23] places the quest skill-use targets once per GameLogic (DfQuestTargets.java)
    }

    public String a(fkx fkx2) {
        assert (fkx2 != null);
        if (fkx2 != null) {
            SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(fkx2.aQF());
            assert (sFComplexQuestDefinitionNew != null);
            if (sFComplexQuestDefinitionNew != null) {
                SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
                assert (sFSimpleQuestDefinitionNew != null);
                if (sFSimpleQuestDefinitionNew != null && sFSimpleQuestDefinitionNew.QuestEndNpcName != null) {
                    return sFSimpleQuestDefinitionNew.QuestEndNpcName;
                }
            }
        }
        return "";
    }

    public void a(fkx fkx2, SFGUID sFGUID, SFGUID sFGUID2, String string, boolean bl2, int n2) {
        if (this.S(fkx2.aQD(), fkx2.aQF())) {
            return;
        }
        gms gms2 = new gms(fkx2, sFGUID2);
        this.kyt.put(fkx2.aQA(), gms2);
        this.a(fkx2, sFGUID, string, n2);
        this.a(fkx2, bl2);
    }

    public boolean S(SFGUID sFGUID, SFGUID sFGUID2) {
        for (gms gms2 : (java.util.Collection<gms>) this.kyt.values()) {
            fkx fkx2 = (fkx)gms2.getFirst();
            SFGUID sFGUID3 = fkx2.aQF();
            SFGUID sFGUID4 = fkx2.aQD();
            if (!sFGUID3.equals(sFGUID2) || !sFGUID4.equals(sFGUID)) continue;
            return true;
        }
        return false;
    }

    private void a(fkx fkx2, boolean bl2) {
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Quest For Questnumber: " + fkx2.aQC() + " Is NULL!!");
            assert (false);
            return;
        }
        SFQuestDefinition$QuestTypes sFQuestDefinition$QuestTypes = SFQuestDefinition$QuestTypes.getValueByOrdinal(kss2.IF());
        SFGUID sFGUID = kss2.bCK();
        switch (sFQuestDefinition$QuestTypes) {
            case TALK_QUEST: {
                if (sFGUID == null) {
                    dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Target Vendor GUID is NULL for Quest :" + kss2.aQG());
                    assert (false);
                    return;
                }
                this.b(fkx2, sFGUID, false);
                kss2.of(true);
                List list = this.a(fkx2, QuestMarkerTypes.QuestTalkMarkerType.ordinal());
                if (list != null) {
                    this.a((fbw)list.get(0), fkx2);
                }
                fkx2.iP(false);
                return;
            }
            case DELIVERY_QUEST: {
                List list;
                if (sFGUID == null) {
                    dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Target Vendor GUID is NULL for Quest :" + kss2.aQG());
                    assert (false);
                    return;
                }
                this.b(fkx2, sFGUID, false);
                kss2.of(true);
                if (!fkx2.aQM()) {
                    this.b(fkx2);
                }
                if ((list = this.a(fkx2, QuestMarkerTypes.QuestDeliveryMarkerType.ordinal())) != null) {
                    this.a((fbw)list.get(0), fkx2);
                }
                fkx2.iP(false);
                return;
            }
            case CREATE_OBJECT_QUEST: {
                if (sFGUID == null) {
                    dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Target Vendor GUID is NULL for Quest :" + kss2.aQG());
                    assert (false);
                    return;
                }
                if (bl2) {
                    this.f(fkx2);
                } else {
                    this.b(fkx2, sFGUID, true);
                    kss2.of(true);
                }
                fkx2.iP(false);
                return;
            }
            case GATHER_QUEST: {
                assert (sFGUID != null);
                this.e(fkx2);
                List list = this.j(fkx2);
                if (list != null) {
                    for (int i2 = 0; i2 < list.size(); ++i2) {
                        this.a((fbw)list.get(i2), fkx2);
                    }
                }
                fkx2.iP(false);
                return;
            }
            case KILL_QUEST: {
                if (bl2) {
                    this.c(fkx2);
                    List list = this.j(fkx2);
                    if (list != null) {
                        for (int i3 = 0; i3 < list.size(); ++i3) {
                            this.a((fbw)list.get(i3), fkx2);
                        }
                    }
                } else {
                    if (sFGUID == null) {
                        dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Target Vendor GUID is NULL for Quest :" + kss2.aQG());
                        assert (false);
                        return;
                    }
                    this.b(fkx2, sFGUID, true);
                    kss2.of(true);
                }
                fkx2.iP(false);
                return;
            }
            case USE_SKILL_ON_OBJECT_QUEST: {
                if (bl2) {
                    this.d(fkx2);
                    List list = this.j(fkx2);
                    if (list != null) {
                        for (int i4 = 0; i4 < list.size(); ++i4) {
                            this.a((fbw)list.get(i4), fkx2);
                        }
                    }
                } else {
                    if (sFGUID == null) {
                        dkh.c(5, "SFActiveQuestManager", "sendQuestInfoToPO() Target Vendor GUID is NULL for Quest :" + kss2.aQG());
                        assert (false);
                        return;
                    }
                    this.b(fkx2, sFGUID, true);
                    kss2.of(true);
                }
                fkx2.iP(false);
                return;
            }
        }
        assert (false) : "Unknown questtype " + kss2.getClass().getName();
    }

    private void b(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "createDeliveryQuestItems() Complex Quest is NULL");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "createDeliveryQuestItems() CurrentSimpleQuest for Number " + fkx2.aQC() + " is NULL");
            assert (false);
            return;
        }
        if (kss2.IF() == SFQuestDefinition$QuestTypes.DELIVERY_QUEST.ordinal()) {
            SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(fkx2.aQF());
            if (sFComplexQuestDefinitionNew == null) {
                dkh.c(5, "SFActiveQuestManager", "createDeliveryQuestItems() Complex Quest Definition For GUID " + fkx2.aQF() + " is NULL!!");
                assert (false);
                return;
            }
            this.kyu.b(fkx2, sFComplexQuestDefinitionNew);
        }
    }

    private void c(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerKillQuestTargets() Complex Quest is NULL");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerKillQuestTargets() CurrentSimpleQuest for Number " + fkx2.aQC() + " is NULL");
            assert (false);
            return;
        }
        if (kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal()) {
            ift ift2 = (ift)kss2;
            Map map2 = ift2.bCH();
            Iterator iterator = map2.keySet().iterator();
            while (iterator.hasNext()) {
                int n2 = (Integer)iterator.next();
                bhn bhn2 = (bhn)this.MessageDelegator.a(10248, this.getGUID(), fkx2.aQD());
                bhn2.K(n2);
                bhn2.cP(fkx2.aQA());
                bhn2.cQ(fkx2.aQE());
                bhn2.hH(1);
                this.MessageDelegator.w(bhn2);
            }
        }
    }

    private void d(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerUseSkillOnObjectItems() Complex Quest is NULL");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerUseSkillOnObjectItems() CurrentSimpleQuest for Number " + fkx2.aQC() + " is NULL");
            assert (false);
            return;
        }
        if (kss2.IF() == SFQuestDefinition$QuestTypes.USE_SKILL_ON_OBJECT_QUEST.ordinal()) {
            fvy fvy2 = (fvy)kss2;
            int n2 = fvy2.getSkillResourceType();
            int n3 = fvy2.ir();
            assert (n2 > 0);
            assert (n3 > 0);
            kvo kvo2 = (kvo)this.MessageDelegator.a(10252, this.getGUID(), fkx2.aQD());
            kvo2.aR(n2);
            kvo2.aS(n3);
            kvo2.cQ(fkx2.aQE());
            kvo2.cP(fkx2.aQA());
            kvo2.hH(1);
            this.MessageDelegator.w(kvo2);
        }
    }

    private void e(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerGatheringObjects() Complex Quest is NULL");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerGatheringObjects() Complex Quest for Number " + fkx2.aQC() + " is NULL");
            assert (false);
            return;
        }
        if (kss2.IF() == SFQuestDefinition$QuestTypes.GATHER_QUEST.ordinal()) {
            fac fac2 = (fac)kss2;
            Iterator iterator = fac2.aLy().keySet().iterator();
            while (iterator.hasNext()) {
                int n2 = (Integer)iterator.next();
                assert (n2 != -1);
                laa laa2 = (laa)this.MessageDelegator.a(10254, this.getGUID(), fkx2.aQD());
                laa2.hH(1);
                laa2.ID(n2);
                laa2.cQ(fkx2.aQE());
                laa2.cP(fkx2.aQA());
                laa2.ox(fkx2.aQM());
                this.MessageDelegator.w(laa2);
            }
        }
    }

    private void f(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerObjectsForCreation() Complex Quest is NULL");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerObjectsForCreation() CurrentSimpleQuest for number " + fkx2.aQC() + " is NULL");
            assert (false);
            return;
        }
        if (kss2.IF() == SFQuestDefinition$QuestTypes.CREATE_OBJECT_QUEST.ordinal()) {
            ldc ldc2 = (ldc)kss2;
            Iterator iterator = ldc2.ckv().keySet().iterator();
            while (iterator.hasNext()) {
                int n2 = (Integer)iterator.next();
                assert (n2 > 0);
                csx csx2 = (csx)this.MessageDelegator.a(10256, this.getGUID(), fkx2.aQD());
                csx2.mm(n2);
                csx2.cQ(fkx2.aQE());
                csx2.cP(fkx2.aQA());
                csx2.hH(1);
                this.MessageDelegator.w(csx2);
            }
        }
    }

    public void b(fkx fkx2, SFGUID sFGUID, int[] nArray, int[] nArray2, csy csy2) {
        this.kyv.a(fkx2, sFGUID, nArray, nArray2, csy2);
    }

    public void c(fkx fkx2, SFGUID sFGUID, int[] nArray, int[] nArray2, csy csy2) {
        this.kyw.a(fkx2, sFGUID, nArray, nArray2, csy2);
    }

    public void lN(SFGUID sFGUID) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "setActiveQuestSolved() No active quest with guid " + sFGUID);
            assert (false);
            return;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "setActiveQuestSolved() Pair null for quest with guid " + sFGUID);
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "setActiveQuestSolved() No simple quest for quest guid " + sFGUID + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        kss2.oe(true);
    }

    public void T(SFGUID sFGUID, SFGUID sFGUID2) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            assert (false);
            return;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            assert (false);
            return;
        }
        this.kyu.e(fkx2, sFGUID2);
    }

    private void a(fkx fkx2, SFGUID sFGUID, String string, int n2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "sendSetQuestStateToActiveMessage() Complex Quest NULL.");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "sendSetQuestStateToActiveMessage() No simple quest for quest guid " + fkx2.aQF() + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        boolean bl2 = kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal() && kss2.avE();
        int n3 = fkx2.aQF().getObjectGUID();
        SFGUID sFGUID2 = fkx2.aQA();
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), fkx2.aQD());
        cuu2.gX(n3);
        cuu2.eQ(sFGUID2);
        cuu2.eR(sFGUID);
        cuu2.eS(bl2);
        cuu2.fM(string);
        cuu2.mv(0);
        cuu2.mw(n2);
        this.MessageDelegator.w(cuu2);
    }

    public void a(fkx fkx2, SFGUID sFGUID) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "moveQuestFromActiveToSolved() Complex Quest NULL.");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "moveQuestFromActiveToSolved() No simple quest for quest guid " + fkx2.aQF() + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        boolean bl2 = kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal() && kss2.avE();
        int n2 = fkx2.aQF().getObjectGUID();
        SFGUID sFGUID2 = fkx2.aQA();
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), fkx2.aQD());
        cuu2.gX(n2);
        cuu2.eR(sFGUID);
        cuu2.eQ(sFGUID2);
        cuu2.eS(bl2);
        cuu2.mv(1);
        this.MessageDelegator.w(cuu2);
    }

    public void b(fkx fkx2, SFGUID sFGUID) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "moveQuestFromActiveToFailed() Complex Quest NULL.");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "moveQuestFromActiveToFailed() No simple quest for quest guid " + fkx2.aQF() + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        boolean bl2 = kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal() && kss2.avE();
        int n2 = fkx2.aQF().getObjectGUID();
        SFGUID sFGUID2 = fkx2.aQA();
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), fkx2.aQD());
        cuu2.gX(n2);
        cuu2.eR(sFGUID);
        cuu2.eQ(sFGUID2);
        cuu2.eS(bl2);
        cuu2.mv(2);
        this.MessageDelegator.w(cuu2);
    }

    public void c(fkx fkx2, SFGUID sFGUID) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeActiveQuest() Complex Quest NULL.");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeActiveQuest() No simple quest for quest guid " + fkx2.aQF() + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        boolean bl2 = kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal() && kss2.avE();
        int n2 = fkx2.aQF().getObjectGUID();
        SFGUID sFGUID2 = fkx2.aQA();
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), fkx2.aQD());
        cuu2.gX(n2);
        cuu2.eR(sFGUID);
        cuu2.eQ(sFGUID2);
        cuu2.eS(bl2);
        cuu2.mv(4);
        this.MessageDelegator.w(cuu2);
    }

    public void m(int n2, SFGUID sFGUID, SFGUID sFGUID2) {
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), sFGUID2);
        cuu2.gX(n2);
        cuu2.eR(sFGUID);
        cuu2.mv(5);
        this.MessageDelegator.w(cuu2);
    }

    public void n(int n2, SFGUID sFGUID, SFGUID sFGUID2) {
        cuu cuu2 = (cuu)this.MessageDelegator.a(10244, this.getGUID(), sFGUID2);
        cuu2.gX(n2);
        cuu2.eR(sFGUID);
        cuu2.mv(6);
        this.MessageDelegator.w(cuu2);
    }

    public void a(fkx fkx2, SFGUID sFGUID, String string, SFGUID sFGUID2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "sendSetComplexQuestActiveIndexMessage() Complex Quest NULL.");
            assert (false);
            return;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "sendSetComplexQuestActiveIndexMessage() No simple quest for quest guid " + fkx2.aQF() + " with index :" + fkx2.aQC());
            assert (false);
            return;
        }
        boolean bl2 = kss2.IF() == SFQuestDefinition$QuestTypes.KILL_QUEST.ordinal() && kss2.avE();
        huc huc2 = (huc)this.MessageDelegator.a(10260, this.getGUID(), sFGUID2);
        huc2.edd = fkx2.aQF().getObjectGUID();
        huc2.eav = fkx2.aQC();
        huc2.ph = string;
        huc2.izU = bl2;
        huc2.eau = sFGUID;
        huc2.ComplexQuestGUID = fkx2.aQA();
        this.MessageDelegator.w(huc2);
    }

    public void g(fkx fkx2) {
        this.a(fkx2, true);
    }

    public void U(SFGUID sFGUID, SFGUID sFGUID2) {
        gms gms2 = (gms)this.kyt.remove(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "deregisterComplexQuest() There is no entry in Active Map For ComplexQuestGUID " + sFGUID + " For PlayerGUID " + sFGUID2);
            return;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "deregisterComplexQuest() ERROR Quest for ComplexQuestGUID " + sFGUID + " for PlayerGUID " + sFGUID2 + " is NULL");
            return;
        }
    }

    public void lO(SFGUID sFGUID) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeCurrentSubQuestAnnotations() There is no Active Quest With GUID " + sFGUID);
            return;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeCurrentSubQuestAnnotations() Active Quest With GUID " + sFGUID + " is NULL!!!");
            return;
        }
        this.i(fkx2);
    }

    private void a(fbw fbw2, fkx fkx2) {
        if (!fbw2.Visible) {
            return;
        }
        SFGUID sFGUID = fkx2.aQF();
        SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(sFGUID);
        SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
        assert (fbw2.Caption != null);
        assert (fbw2.Position != null);
        if (fbw2.Caption != null && fbw2.Position != null && fbw2.Type != -1 && fbw2.Type != 0) {
            cfw cfw2 = (cfw)this.MessageDelegator.a(22785, this.getGUID(), fkx2.aQD());
            cfw2.Position = fbw2.Position;
            cfw2.ResourceType = lft.Ju(fbw2.Type);
            cfw2.bD = fbw2.Caption;
            cfw2.dCB = false;
            cfw2.bu = this.kyz;
            this.MessageDelegator.w(cfw2);
            this.kyy.put(this.kyz, new gms(sFSimpleQuestDefinitionNew.ID, fkx2.aQF().getObjectGUID()));
            ++this.kyz;
        }
    }

    private void h(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeTargetRewardSubQuestAnnotation() Complex Quest NULL.");
            assert (false);
            return;
        }
        SFGUID sFGUID = fkx2.aQF();
        SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(sFGUID);
        if (sFComplexQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "removeTargetRewardSubQuestAnnotation() ComplexQuestDef NULL.");
            assert (false);
            return;
        }
        SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
        if (sFComplexQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "removeTargetRewardSubQuestAnnotation() SimpleDef NULL.");
            assert (false);
            return;
        }
        if (!this.kyx.isEmpty()) {
            for (SFGUID sFGUID2 : (java.util.Set<SFGUID>) this.kyx.keySet()) {
                Map map2 = (Map)this.kyx.get(sFGUID2);
                if (map2 == null || map2.isEmpty()) continue;
                for (Integer n2 : (java.util.Set<Integer>) map2.keySet()) {
                    hir hir2 = (hir)map2.get(n2);
                    int n3 = (Integer)hir2.getFirst();
                    int n4 = (Integer)hir2.bqK();
                    int n5 = (Integer)hir2.bfS();
                    QuestMarkerTypes questMarkerTypes = lft.JD(n5);
                    if (!sFGUID2.equals(fkx2.aQD()) || n3 != sFSimpleQuestDefinitionNew.ID || n4 != fkx2.aQF().getObjectGUID() || questMarkerTypes != QuestMarkerTypes.RewardMarkerType) continue;
                    this.b(n2, n3, n4, sFGUID2);
                    return;
                }
            }
        }
    }

    private void b(int n2, int n3, int n4, SFGUID sFGUID) {
        fky fky2 = (fky)this.MessageDelegator.a(22786, this.getGUID(), sFGUID);
        fky2.ggu = n2;
        fky2.bu = this.kyz;
        this.MessageDelegator.w(fky2);
        this.kyy.put(this.kyz, new gms(n3, n4));
        ++this.kyz;
    }

    private void i(fkx fkx2) {
        if (this.kyx.isEmpty()) {
            return;
        }
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeAnnotationsFromMap() Complex Quest NULL.");
            assert (false);
            return;
        }
        SFGUID sFGUID = fkx2.aQF();
        SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(sFGUID);
        if (sFComplexQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "removeAnnotationsFromMap() ComplexQuestDef For ComplexQDefGUID " + sFGUID + " is NULL!!!");
            return;
        }
        SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
        if (sFSimpleQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "removeAnnotationsFromMap() SimpleDef For Number " + fkx2.aQC() + " And for ComplexQDefGUID " + sFGUID + " is NULL!!!");
            return;
        }
        for (Map.Entry entry : (java.util.Set<Map.Entry>) this.kyx.entrySet()) {
            SFGUID sFGUID2 = (SFGUID)entry.getKey();
            Map map2 = (Map)entry.getValue();
            for (Map.Entry entry2 : (java.util.Set<Map.Entry>) map2.entrySet()) {
                boolean bl2;
                Integer n2 = (Integer)entry2.getKey();
                hir hir2 = (hir)entry2.getValue();
                int n3 = (Integer)hir2.getFirst();
                int n4 = (Integer)hir2.bqK();
                int n5 = (Integer)hir2.bfS();
                QuestMarkerTypes questMarkerTypes = lft.JD(n5);
                boolean bl3 = questMarkerTypes == QuestMarkerTypes.RewardMarkerType;
                boolean bl4 = n4 == fkx2.aQF().getObjectGUID();
                boolean bl5 = bl2 = n3 == sFSimpleQuestDefinitionNew.ID;
                boolean bl6 = sFGUID2.equals(fkx2.aQD());
                if (!bl6 || !bl2 || !bl4 || bl3) continue;
                this.b(n2, n3, n4, sFGUID2);
            }
        }
    }

    private void a(fnn fnn2) {
        SFGUID sFGUID = fnn2.cC();
        int n2 = fnn2.TQ;
        int n3 = fnn2.bu;
        if (!this.kyy.containsKey(n3)) {
            dkh.c(5, "SFActiveQuestManager", "handleAnnotationResponseMessage MessageTag [" + n3 + "] Unknown");
            return;
        }
        gms gms2 = (gms)this.kyy.remove(n3);
        int n4 = (Integer)gms2.fGI;
        int n5 = (Integer)gms2.fGJ;
        switch (n2) {
            case 2: {
                if (this.kyx.containsKey(sFGUID)) {
                    ((Map)this.kyx.get(sFGUID)).put(fnn2.gjr[0].ID, new hir(n4, fnn2.gjr[0].ResourceType, n5));
                } else {
                    Map map2 = kvs.cgz();
                    map2.put(fnn2.gjr[0].ID, new hir(n4, fnn2.gjr[0].ResourceType, n5));
                    this.kyx.put(fnn2.cC(), map2);
                }
                return;
            }
            case 4: {
                dkh.c(5, "SFActiveQuestManager", "handleAnnotationResponseMessage Add Annotation [" + n3 + "] Failed");
                return;
            }
            case 3: {
                if (!this.kyx.isEmpty()) {
                    Map map3 = (Map)this.kyx.get(sFGUID);
                    map3.remove(fnn2.gjr[0].ID);
                    if (map3.isEmpty()) {
                        this.kyx.remove(sFGUID);
                    }
                }
                return;
            }
            case 5: {
                if (n2 == 5) {
                    dkh.c(5, "SFActiveQuestManager", "handleAnnotationResponseMessage Remove Annotation [" + n3 + "] Failed");
                    return;
                }
                return;
            }
        }
        dkh.c(5, "SFActiveQuestManager", "handleAnnotationResponseMessage Unknown Response Type [" + n2 + "]");
        assert (false) : "Unknown Response Type [" + n2 + "]";
    }

    private List a(fkx fkx2, int n2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "findAppropriateMarker() Complex Quest NULL.");
            assert (false);
            return null;
        }
        if (!QuestMarkerTypes.isValidOrdinal(n2)) {
            dkh.c(5, "SFActiveQuestManager", "findAppropriateMarker Invalid Marker Type [" + n2 + "]");
            return null;
        }
        SFGUID sFGUID = fkx2.aQF();
        SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(sFGUID);
        SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
        return sFSimpleQuestDefinitionNew.getMarkers(n2);
    }

    private List j(fkx fkx2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "findMarkers() Complex Quest NULL.");
            assert (false);
            return null;
        }
        SFGUID sFGUID = fkx2.aQF();
        SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = (SFComplexQuestDefinitionNew)this.dHs.get(sFGUID);
        if (sFComplexQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "findMarkers() ComplexQuestDef NULL.");
            assert (false);
            return null;
        }
        SFSimpleQuestDefinitionNew sFSimpleQuestDefinitionNew = sFComplexQuestDefinitionNew.getQuestDefinition(fkx2.aQC());
        if (sFSimpleQuestDefinitionNew == null) {
            dkh.c(5, "SFActiveQuestManager", "findMarkers() SimpleDef NULL.");
            assert (false);
            return null;
        }
        return sFSimpleQuestDefinitionNew.getNonTargetVendorMarkers();
    }

    public boolean a(csy csy2) {
        SFGUID sFGUID = csy2.ajv();
        SFGUID sFGUID2 = csy2.Mh();
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        if (this.kyA.containsKey(sFGUID2)) {
            return false;
        }
        gms gms2 = (gms)this.kyt.get(sFGUID2);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Quest :" + sFGUID2 + " For target vendor : " + sFGUID + " Its not an ACTIVE QUEST!!!");
            assert (false);
            return false;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() COULD NOT FIND QUEST IN THE ACTIVE QUESTS. CAN NOT HAPPEN");
            assert (false);
            return false;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Quest For Number " + fkx2.aQC() + " is NULL!!!!");
            assert (false);
            return false;
        }
        if (kss2.cfV()) {
            dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() This Quest is already solved!");
            return false;
        }
        SFGUID sFGUID3 = kss2.bCK();
        if (sFGUID3 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() TargetQuestVendorGUID " + sFGUID3 + " is NULL!!!");
            assert (false);
            return false;
        }
        if (!sFGUID3.equals(sFGUID)) {
            return false;
        }
        assert (SFQuestDefinition$QuestTypes.isValidOrdinal(kss2.IF())) : "Can not happen.Update Code";
        SFQuestDefinition$QuestTypes sFQuestDefinition$QuestTypes = SFQuestDefinition$QuestTypes.getValueByOrdinal(kss2.IF());
        switch (sFQuestDefinition$QuestTypes) {
            case TALK_QUEST: 
            case DELIVERY_QUEST: {
                return true;
            }
            case KILL_QUEST: {
                ift ift2 = (ift)kss2;
                if (!ift2.bCJ()) {
                    dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Got a target verify for kill, but it wasn't finished");
                    return false;
                }
                return true;
            }
            case USE_SKILL_ON_OBJECT_QUEST: {
                fvy fvy2 = (fvy)kss2;
                if (!fvy2.aWZ()) {
                    dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Got a Use Object Verify Message, but it wasn't finished");
                    return false;
                }
                return true;
            }
            case GATHER_QUEST: {
                fac fac2 = (fac)kss2;
                if (!fac2.aLx()) {
                    dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Got a Gather Object Verify Message, but it wasn't finished");
                    return false;
                }
                return true;
            }
            case CREATE_OBJECT_QUEST: {
                ldc ldc2 = (ldc)kss2;
                if (!ldc2.aLx()) {
                    dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Got a Create Object Verify Message, but it wasn't finished");
                    return false;
                }
                return true;
            }
        }
        dkh.c(5, "SFActiveQuestManager", "verifyTargetQuestMessage() Unknown quest type! UPDATE CODE");
        assert (false);
        return true;
    }

    public void V(SFGUID sFGUID, SFGUID sFGUID2) {
        this.kyA.put(sFGUID, sFGUID2);
    }

    public void lP(SFGUID sFGUID) {
        SFGUID sFGUID2 = (SFGUID)this.kyA.remove(sFGUID);
        if (sFGUID2 == null) {
            dkh.c(5, "SFActiveQuestManager", "removeQuestFromVerificationProcess QuestGUID : " + sFGUID + " was not in verification process list");
        }
    }

    public boolean R(SFGUID sFGUID, int n2) {
        assert (sFGUID != null);
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyQuestMessage() No Entry For QuestGUID [" + sFGUID + "]");
            assert (false);
            return false;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyQuestMessage() COULD NOT FIND QUEST IN THE ACTIVE QUESTS. CAN NOT HAPPEN");
            assert (false);
            return false;
        }
        kss kss2 = fkx2.tG(fkx2.aQC());
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "verifyQuestMessage() QuestNumber [" + fkx2.aQC() + "] In Complex Quest [" + fkx2.aQG() + "] Doesn't Exist");
            assert (false);
            return false;
        }
        if (kss2.cfV()) {
            dkh.c(5, "SFActiveQuestManager", "verifyQuestMessage() This Quest is already solved!");
            return false;
        }
        if (kss2.IF() != n2) {   // [quest chains 2026-10-22] the message is for another step type: ignore it (see the header)
            dkh.c(5, "SFActiveQuestManager", "verifyQuestMessage() Message for quest type " + n2 + " but sub quest " + fkx2.aQC() + " of [" + fkx2.aQG() + "] is of type " + kss2.IF() + ": ignored");
            return false;
        }
        return true;
    }

    public boolean lQ(SFGUID sFGUID) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "isLastQuest() COULD NOT FIND QUEST IN THE ACTIVE QUESTS. CAN NOT HAPPEN");
            assert (false);
            return true;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "isLastQuest() Complex Quest NULL.");
            assert (false);
            return false;
        }
        int n2 = fkx2.aQC();
        return ++n2 >= fkx2.aQz();
    }

    public boolean lR(SFGUID sFGUID) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "advanceQuest() COULD NOT FIND QUEST IN THE ACTIVE QUESTS. CAN NOT HAPPEN");
            assert (false);
            return true;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "advanceQuest() COULD NOT FIND QUEST IN THE ACTIVE QUESTS. CAN NOT HAPPEN");
            assert (false);
            return false;
        }
        int n2 = fkx2.aQC();
        if (++n2 >= fkx2.aQz()) {
            return false;
        }
        fkx2.tF(n2);
        return true;
    }

    public fkx lS(SFGUID sFGUID) {
        gms gms2 = (gms)this.kyt.get(sFGUID);
        if (gms2 == null) {
            dkh.c(5, "SFActiveQuestManager", "getComplexQuest() No Entry For QuestGUID " + sFGUID);
            assert (false);
            return null;
        }
        fkx fkx2 = (fkx)gms2.getFirst();
        return fkx2;
    }

    public void b(fkx fkx2, SFGUID sFGUID, boolean bl2) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "registerTheTargetVendor() ComplexQuest is NULL");
            assert (false);
            return;
        }
        SFGUID sFGUID2 = fkx2.aQE();
        kqp kqp2 = (kqp)this.MessageDelegator.a(10243, this.getGUID(), fkx2.aQD());
        kqp2.cQ(sFGUID2);
        kqp2.cP(fkx2.aQA());
        kqp2.eP(sFGUID);
        kqp2.hH(1);
        this.MessageDelegator.w(kqp2);
        if (bl2) {
            List list = this.a(fkx2, QuestMarkerTypes.RewardMarkerType.ordinal());
            if (list == null) {
                dkh.c(5, "SFActiveQuestManager", "registerTheTargetVendor() Target Reward Marker Doesn't EXIST!!!!!");
                return;
            }
            if (list.isEmpty()) {
                dkh.c(5, "SFActiveQuestManager", "registerTheTargetVendor() Target Reward Marker Doesn't EXIST. List is empty");
                return;
            }
            this.a((fbw)list.get(0), fkx2);
        }
    }

    public void d(fkx fkx2, SFGUID sFGUID) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "unregisterTheTargetVendor() ComplexQuest is NULL");
            assert (false);
            return;
        }
        SFGUID sFGUID2 = fkx2.aQE();
        kqp kqp2 = (kqp)this.MessageDelegator.a(10243, this.getGUID(), fkx2.aQD());
        kqp2.cQ(sFGUID2);
        kqp2.cP(fkx2.aQA());
        kqp2.eP(sFGUID);
        kqp2.hH(2);
        this.MessageDelegator.w(kqp2);
        this.h(fkx2);
    }

    public void a(kss kss2, fkx fkx2, SFGUID sFGUID) {
        if (fkx2 == null) {
            dkh.c(5, "SFActiveQuestManager", "cleanComplexQuestInfoFromSystem() ComplexQuest is NULL");
            assert (false);
            return;
        }
        if (kss2 == null) {
            dkh.c(5, "SFActiveQuestManager", "cleanComplexQuestInfoFromSystem() CurrentActiveQuest is NULL");
            assert (false);
            return;
        }
        SFGUID sFGUID2 = fkx2.aQA();
        SFGUID sFGUID3 = fkx2.aQD();
        if (kss2.IF() == SFQuestDefinition$QuestTypes.DELIVERY_QUEST.ordinal()) {
            this.T(sFGUID2, sFGUID);
        }
        if (kss2.cfW()) {
            this.d(fkx2, kss2.bCK());
        }
        this.lO(sFGUID2);
        this.U(sFGUID2, sFGUID3);
        this.lP(sFGUID2);
    }

    public void lT(SFGUID sFGUID) {
        Map map2 = (Map)this.kyx.remove(sFGUID);
        if (map2 == null) {
            return;
        }
        ArrayList arrayList = kvs.cgy();
        for (Integer n2 : (java.util.Set<Integer>) map2.keySet()) {
            hir hir2 = (hir)map2.get(n2);
            if (arrayList.contains(hir2.fGI)) continue;
            int n3 = (Integer)hir2.fGK;
            SFComplexQuestDefinitionNew sFComplexQuestDefinitionNew = hsj.bwE().ql(n3);
            if (sFComplexQuestDefinitionNew == null) continue;
            SFGUID sFGUID2 = sFComplexQuestDefinitionNew.getQuestDefinitionGuid();
            Iterator iterator = this.kyt.values().iterator();
            boolean bl2 = false;
            block9: while (iterator.hasNext() && !bl2) {
                gms gms2 = (gms)iterator.next();
                fkx fkx2 = (fkx)gms2.fGI;
                if (!fkx2.aQF().equals(sFGUID2) || !sFGUID.equals(fkx2.aQD())) continue;
                arrayList.add(hir2.fGI);
                bl2 = true;
                List list = null;
                kss kss2 = fkx2.tG(fkx2.aQC());
                int n4 = kss2.IF();
                assert (SFQuestDefinition$QuestTypes.isValidOrdinal(n4));
                switch (SFQuestDefinition$QuestTypes.getValueByOrdinal(n4)) {
                    case TALK_QUEST: {
                        list = this.a(fkx2, QuestMarkerTypes.QuestTalkMarkerType.ordinal());
                        if (list == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                    case DELIVERY_QUEST: {
                        list = this.a(fkx2, QuestMarkerTypes.QuestDeliveryMarkerType.ordinal());
                        if (list == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                    case KILL_QUEST: {
                        int n5;
                        if (!kss2.cfW()) {
                            list = this.j(fkx2);
                            if (list == null) break;
                            for (n5 = 0; n5 < list.size(); ++n5) {
                                this.a((fbw)list.get(n5), fkx2);
                            }
                            continue block9;
                        }
                        list = this.a(fkx2, QuestMarkerTypes.RewardMarkerType.ordinal());
                        if (list == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                    case USE_SKILL_ON_OBJECT_QUEST: {
                        int n5;
                        if (!kss2.cfW()) {
                            list = this.j(fkx2);
                            if (list == null) break;
                            for (n5 = 0; n5 < list.size(); ++n5) {
                                this.a((fbw)list.get(n5), fkx2);
                            }
                            continue block9;
                        }
                        list = this.a(fkx2, QuestMarkerTypes.RewardMarkerType.ordinal());
                        if (list == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                    case GATHER_QUEST: {
                        int n5;
                        if (!kss2.cfW()) {
                            list = this.j(fkx2);
                            if (list == null) break;
                            for (n5 = 0; n5 < list.size(); ++n5) {
                                this.a((fbw)list.get(n5), fkx2);
                            }
                            continue block9;
                        }
                        list = this.a(fkx2, QuestMarkerTypes.RewardMarkerType.ordinal());
                        if (list == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                    case CREATE_OBJECT_QUEST: {
                        if (!kss2.cfW() || (list = this.a(fkx2, QuestMarkerTypes.RewardMarkerType.ordinal())) == null) break;
                        this.a((fbw)list.get(0), fkx2);
                        break;
                    }
                }
            }
        }
    }

    @Override
    public void initialize() {
        if (!this.Initialized) {
            super.initialize();
            this.kyv = new efe(this, this.kys);
            this.kyw = new auc(this, this.kys);
            this.kyu = new ksq(this);
            this.kyv.setGUID(this.MessageDelegator.DT());
            this.kyu.setGUID(this.MessageDelegator.DT());
            this.kyw.setGUID(this.MessageDelegator.DT());
            this.MessageDelegator.a(this.kyu);
            this.MessageDelegator.a(this.kyv);
            this.MessageDelegator.a(this.kyw);
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 22788: {
                this.a((fnn)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public void cleanUp() {
        super.cleanUp();
    }

    public Map ccf() {
        return this.kyt;
    }

    public void g(Map map2) {
        this.dHs = map2;
    }

    @Override
    public void setScheduledForRemoval() {
        this.MessageDelegator.bv(this.kyu.getGUID());
        this.MessageDelegator.bv(this.kyv.getGUID());
        this.MessageDelegator.bv(this.kyw.getGUID());
    }
}

