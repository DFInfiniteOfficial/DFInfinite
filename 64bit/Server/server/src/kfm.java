/*
 * [multi-character 2026-10-23, notes/account_system.md 12] SERVER-SIDE override of kfm (SFPersistenceWorkerNewCharacter, the
 * GameLogic's new-character worker). Source: Source/java_1048debug/kfm.java (CFR 0.152). Installed in Source/server_host/classes
 * only (the client never runs it). Never copy it to a client override tree.
 *
 * Why: the original refuses a second character for every PLAYER account: it counts the account's enabled login_characters rows
 * before the insert ("n > 0" -> "Too many characters") and after it ("n > 1" -> roll back); game masters / admins were not
 * limited. Darkfall Infinite lets an account own up to dfhost.maxCharactersPerAccount characters (default 4, 0 = no limit),
 * for every access level, the same number the Frontend and the web gate use (dfhost.frontend.AccountStore).
 *
 * Changes (otherwise as the original):
 *  1. first count: refused when count >= limit; second count (after the insert): rolled back when count > limit.
 *  2. the refusal text names the limit (it reaches the client as the 265 fjo text through the gld).
 *  3. the stage switch is an if-chain (no synthetic kfm$1 switch-map class).
 *  4. [2026-10-31 character creation rework] DfCharCreateRules.check() before the parser (race 1..6, gender 1..2, appearance
 *     features from that race/gender's cc_feature_set); jcl.pk exceptions refuse instead of escaping; the start bindstone may
 *     be forced by -Ddfhost.starterBindstone (default off).
 *  5. [2026-10-31] the start bindstone is the race's capital (DfCharCreateRules.bindstone(race, sheet)), not the client's pick.
 */
import spenefett.gamelogic.darkfall.charactercreator.SFCharacterCreatorUtility$SFNameCheckResult;
import spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceStorableCategory;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceWorkerType;
import spenefett.gamelogic.framework.clientcontrol.persist.workers.combined.SFPersistenceWorkerNewCharacter$NewCharacterStage;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class kfm
extends liu {
    private String koO = null;
    private int gP = -1;
    private int O = -1;
    private int dXV = -1;
    private int M = -1;
    private ee koP;
    private SFPersistenceWorkerNewCharacter$NewCharacterStage koQ = null;
    private jis gT;
    private jrr koR;
    private kbw elk;
    private kta koS;
    private kqx koT;
    private kqx koU;
    private ajd ewh;
    private String koV;

    public kfm() {
        super(SFPersistenceWorkerType.CREATE_NEW_CHARACTER);
    }

    public int IB() {
        return this.M;
    }

    public void a(int n2, int n3, int n4, int n5, String string) {
        if (this.bTA()) {
            dkh.c(5, "SFPersistenceWorkerNewCharacter", "setupWorker(): Can't setup worker while working");
            assert (false);
            return;
        }
        this.dXV = n2;
        this.gP = n3;
        this.O = n4;
        this.M = n5;
        this.koO = string;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.koT = (kqx)this.c(new kqx());
        this.koR = (jrr)this.c(new jrr());
        this.elk = (kbw)this.c(new kbw());
        this.koS = (kta)this.c(new kta());
    }

    @Override
    public void cleanUp() {
        this.b(this.koT);
        this.b(this.koR);
        this.b(this.elk);
        this.b(this.koS);
        this.b(this.koU);
        this.b(this.ewh);
        super.cleanUp();
    }

    @Override
    protected void a(jqk jqk2, boolean bl2) {
        SFPersistenceWorkerNewCharacter$NewCharacterStage st = this.koQ;
        if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_COUNT_CHARACTERS_FIRST) {
            this.bZh();
        } else if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_CHARACTER_IN_DB) {
            this.anl();
        } else if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_COUNT_CHARACTERS_SECOND) {
            this.bZj();
        } else if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_PERSISTENT_OBJECTS) {
            this.bZl();
        } else if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_LOAD_PSO) {
            this.anr();
        } else if (st == SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CLEANUP) {
            this.f(jqk2);
        }
    }

    /** dfhost.maxCharactersPerAccount (default 4; 0 or less = no limit), as dfhost.frontend.AccountStore.maxCharactersPerAccount. */
    static int maxCharacters() {
        Integer v = Integer.getInteger("dfhost.maxCharactersPerAccount");
        return v == null ? 4 : (v.intValue() <= 0 ? 0 : v.intValue());
    }

    @Override
    protected void x() {
        this.koP = null;
        this.koQ = null;
        this.koV = null;
        this.gT = null;
    }

    @Override
    protected void y() {
        if (this.koO == null) {
            this.pI("CharacterXML is null");
            return;
        }
        if (this.gP <= 0) {
            this.pI("AccountID is invalid");
            return;
        }
        if (this.O < 0 || this.O > SFPlayerAccessLevelType.ADMIN.ordinal()) {
            this.pI("AccessLevel is invalid");
            return;
        }
        int n2 = 50000 + this.dXV * 10000;
        int n3 = n2 + 10000;
        if (this.M < n2 || this.M >= n3) {
            this.pI("CharacterID is invalid");
            return;
        }
        // [character creation rework 2026-10-31] race 1..6, gender 1..2, features from that race/gender's feature set
        String bad = DfCharCreateRules.check(this.koO);
        if (bad != null) {
            dkh.c(4, "SFPersistenceWorkerNewCharacter", "Account " + this.gP + ": character sheet refused: " + bad);
            this.pI("Invalid character data");
            return;
        }
        try {
            this.koP = jcl.pk(this.koO);
        } catch (RuntimeException e) {
            this.koP = null;
        }
        if (this.koP == null) {
            this.pI("Invalid character data XML");
            return;
        }
        SFCharacterCreatorUtility$SFNameCheckResult sFCharacterCreatorUtility$SFNameCheckResult = ehz.a(this.koP.cE().us(), this.koP.cE().ut(), SFPlayerAccessLevelType.Values[this.O], null);
        if (sFCharacterCreatorUtility$SFNameCheckResult != SFCharacterCreatorUtility$SFNameCheckResult.NameOK) {
            this.pI("Invalid character name");
            return;
        }
        this.koP.m(new SFGUID(this.getGUID().getNodeID(), this.M, 50));
        this.bZg();
    }

    private final void bZg() {
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_COUNT_CHARACTERS_FIRST;
        this.koT.a(false, false, "SELECT COUNT(*) FROM login_characters where GameID=" + hip.bba + " AND WorldID=" + hip.bbb + " AND AccountID=" + this.gP + " AND Enabled=1");
        this.d(this.koT);
    }

    private final void bZh() {
        if (this.koT.bTC()) {
            this.koV = "DB Error stage " + this.koQ.ordinal();
            this.pI("Child error");
            return;
        }
        if (this.koT.ceJ().getErrorCode() != 0) {
            this.koV = "DB Error stage " + this.koQ.ordinal();
            this.pI("Child error");
            return;
        }
        int n2 = (int)((kmb)this.koT.ceJ().bxb()[0].bqM()[0]).getValue();
        int max = maxCharacters();
        if (max > 0 && n2 >= max) {
            this.koV = "Too many characters: this account has " + n2 + " of " + max + ".";
            dkh.c(4, "SFPersistenceWorkerNewCharacter", "Account " + this.gP + " has " + n2 + " character(s), limit " + max + ": creation refused");
            this.pI(null);
            return;
        }
        this.ank();
    }

    private final void ank() {
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_CHARACTER_IN_DB;
        this.koR.a(this.gP, this.M, this.koP.cE().us(), this.koP.cE().ut(), this.koP.cE().uw(), this.koP.cE().uy());
        this.d(this.koR);
    }

    private final void anl() {
        if (this.koR.bTC()) {
            this.koV = "Could not create character in database";
            this.anu();
            return;
        }
        this.bZi();
    }

    private final void bZi() {
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_COUNT_CHARACTERS_SECOND;
        this.koT.a(false, false, "SELECT COUNT(*) FROM login_characters where GameID=" + hip.bba + " AND WorldID=" + hip.bbb + " AND AccountID=" + this.gP + " AND Enabled=1");
        this.d(this.koT);
    }

    private final void bZj() {
        if (this.koT.bTC()) {
            this.koV = "DB Error stage " + this.koQ.ordinal();
            this.anu();
            return;
        }
        if (this.koT.ceJ().getErrorCode() != 0) {
            this.koV = "DB Error stage " + this.koQ.ordinal();
            this.anu();
            return;
        }
        int n2 = (int)((kmb)this.koT.ceJ().bxb()[0].bqM()[0]).getValue();
        int max = maxCharacters();
        if (max > 0 && n2 > max) {
            this.koV = "Too many characters: this account has " + (n2 - 1) + " of " + max + ".";
            this.anu();
            return;
        }
        this.bZk();
    }

    private final void bZk() {
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_PERSISTENT_OBJECTS;
        jis jis2 = this.koP.cE();
        int n2 = igs.bD(jis2.uw(), jis2.uy());
        jis2.Fm(n2);
        jis2.du(0);
        kpe kpe2 = new kpe(jis2);
        String start = DfCharCreateRules.bindstone(jis2.uw(), this.koP.getBindstoneName());   // starter island > race capital > sheet
        dkh.c(3, "SFPersistenceWorkerNewCharacter", "Character " + this.M + " race " + jis2.uw() + " starts at bindstone '" + start + "'");
        kpe2.ca(start);
        kpe2.dP(1);
        kpe2.aR(new SFVector3());
        jis2.a(kpe2);
        jis2.a(new euk(jis2));
        kro kro2 = new kro();
        kro2.e(jis2);
        jgq jgq2 = new jgq();
        jgq2.e(jis2);
        gf gf2 = jis2.bRt();
        iyj iyj2 = new iyj();
        iyj2.jlY = new aww[0];
        SFGUID[] sFGUIDArray = new SFGUID[]{SFPersistenceStorableCategory.PERSISTENT_SESSION_OBJECT.getPersistenceGUID(this.M), SFPersistenceStorableCategory.TITLES.getPersistenceGUID(this.M), SFPersistenceStorableCategory.CHARACTER.getPersistenceGUID(this.M), SFPersistenceStorableCategory.SKILL_EXTENSIONS.getPersistenceGUID(this.M)};
        dox[] doxArray = new dox[]{kro2, jgq2, gf2, iyj2};
        this.elk.a(doxArray, sFGUIDArray);
        this.d(this.elk);
    }

    private final void bZl() {
        if (this.elk.bTC()) {
            this.koV = "Could not store persistent objects";
            this.anu();
            return;
        }
        this.anq();
    }

    private final void anq() {
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_LOAD_PSO;
        this.koS.gW(this.M);
        this.d(this.koS);
    }

    private final void anr() {
        if (this.koS.bTC()) {
            this.koV = "Could not load PSO";
            this.anu();
            return;
        }
        this.gT = this.koS.cga();
        this.pI(null);
    }

    private final void anu() {
        int n2 = this.koQ.ordinal();
        this.koQ = SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CLEANUP;
        if (n2 >= SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_CHARACTER_IN_DB.ordinal()) {
            this.koU = (kqx)this.c(new kqx());
            this.koU.a(false, true, "DELETE FROM login_characters WHERE GameID=" + hip.bba + " AND WorldID=" + hip.bbb + " AND CharacterID=" + this.M + " LIMIT 1");
            this.d(this.koU);
        }
        if (n2 >= SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_CREATE_PERSISTENT_OBJECTS.ordinal()) {
            this.ewh = (ajd)this.c(new ajd());
            this.ewh.c(new SFGUID[]{SFPersistenceStorableCategory.PERSISTENT_SESSION_OBJECT.getPersistenceGUID(this.M), SFPersistenceStorableCategory.TITLES.getPersistenceGUID(this.M), SFPersistenceStorableCategory.CHARACTER.getPersistenceGUID(this.M), SFPersistenceStorableCategory.SKILL_EXTENSIONS.getPersistenceGUID(this.M)});
            this.d(this.ewh);
        }
        if (n2 >= SFPersistenceWorkerNewCharacter$NewCharacterStage.STAGE_LOAD_PSO.ordinal()) {
            SFGUID sFGUID = bvd.jH(this.M);
            if (this.MessageDelegator.aKm().bkz().br(sFGUID) != null) {
                this.MessageDelegator.aKm().bkz().bv(sFGUID);
                this.MessageDelegator.aKm().bkz().bw(sFGUID.getOSGUID());
            }
        }
        if (!this.cms()) {
            this.pI(null);
        }
    }

    private final void f(jqk jqk2) {
        if (!this.cms()) {
            this.pI(null);
        }
    }

    public String bZm() {
        return this.koV;
    }

    public ee bZn() {
        return this.koP;
    }

    public jis cE() {
        return this.gT;
    }

    public int cB() {
        return this.gP;
    }
}

