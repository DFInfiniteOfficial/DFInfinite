/*
 * Decompiled with CFR 0.152 (64bit\Client\Build\All	est1048.jar), SERVER-SIDE override (persistence worker
 * SFPersistenceWorkerLoadOneCharacter).
 * [security pass 2 2026-11-01, SEC-07, Research/Notes/SECURITY_FIXES_2026-11-01_part2.md] Loading a character merges its pending
 * records (REIMBURSED rewards gdy / lwx, remote bank and backpack items) into the character, writes the character, then deletes the
 * pending records. The game did that as two storage requests (bqs PUT, then ajd DELETE after the PUT's reply); a stop or a failed
 * delete between them kept both, and the next load merged the same rewards again. Now ONE request (DfConsumeWrite): the deletes and
 * the write together, applied all-or-nothing by the DbGate. Only change; everything else is the game's code (the CFR "void var3_9"
 * local is written out as gdy).
 * -Ddfhost.persist.atomicConsume=false = the game's two requests.
 */
import java.util.ArrayList;
import java.util.Arrays;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceStorableCategory;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceWorkerType;
import spenefett.util.SFGUID;

public class gui
extends liu {
    private int M = 0;
    private boolean ba;
    private gf ewk;
    private iyj ewl;
    private ArrayList hGs;
    private man cwM;
    private man hGt;
    private man hGu;
    private fgr bnw;
    private fgr hGv;
    private bqs hGw;
    private ajd hGx;
    private DfConsumeWrite hGy;
    static final boolean ATOMIC = !"false".equalsIgnoreCase(System.getProperty("dfhost.persist.atomicConsume", "true"));

    public gui() {
        super(SFPersistenceWorkerType.LOAD_ONE_CHARACTER);
    }

    public void gW(int n2) {
        if (this.bTA()) {
            dkh.c(5, "SFPersistenceWorkerLoadOneCharacter", "setCharacterId: Can't set character ID while working");
            assert (false);
            return;
        }
        this.M = n2;
    }

    @Override
    public void initialize() {
        super.initialize();
        this.cwM = (man)this.c(new man());
        this.hGt = (man)this.c(new man());
        this.bnw = (fgr)this.c(new fgr());
        this.hGv = (fgr)this.c(new fgr());
        this.hGw = (bqs)this.c(new bqs());
        this.hGx = (ajd)this.c(new ajd());
        this.hGu = (man)this.c(new man());
        this.hGy = (DfConsumeWrite)this.c(new DfConsumeWrite());
    }

    @Override
    public void cleanUp() {
        this.b(this.cwM);
        this.b(this.hGt);
        this.b(this.bnw);
        this.b(this.hGv);
        this.b(this.hGw);
        this.b(this.hGx);
        this.b(this.hGu);
        this.b(this.hGy);
        super.cleanUp();
    }

    /*
     * WARNING - void declaration
     */
    @Override
    protected void a(jqk jqk2, boolean bl2) {
        if (bl2) {
            this.ba = true;
        }
        if (!this.ba) {
            if (jqk2 == this.cwM) {
                this.ewk = (gf)this.cwM.cuP();
                this.hGt.a(iyj.class, SFPersistenceStorableCategory.SKILL_EXTENSIONS.getPersistenceGUID(this.M));
                this.hGt.pS(true);
                this.d(this.hGt);
            } else if (jqk2 == this.hGt) {
                this.ewl = (iyj)this.hGt.cuP();
                if (this.ewl == null) {
                    this.ewl = new iyj();
                    this.ewl.jlY = new aww[0];
                }
                this.hGv.E(SFPersistenceStorableCategory.REMOTE_CHARACTER_BANK.getPersistenceGUIDRangeBegin(this.M), SFPersistenceStorableCategory.REMOTE_CHARACTER_BANK.getPersistenceGUIDRangeEnd(this.M));
                this.d(this.hGv);
                this.bnw.E(SFPersistenceStorableCategory.REMOTE_CHARACTER_BACKPACK.getPersistenceGUIDRangeBegin(this.M), SFPersistenceStorableCategory.REMOTE_CHARACTER_BACKPACK.getPersistenceGUIDRangeEnd(this.M));
                this.d(this.bnw);
                this.hGu.a(dox.class, SFPersistenceStorableCategory.REIMBURSED.getPersistenceGUID(this.M));
                this.hGu.pS(true);
                this.d(this.hGu);
            } else if (jqk2 == this.hGv || jqk2 == this.bnw || jqk2 == this.hGu) {
                if (this.hGv.bTB() && this.bnw.bTB() && this.hGu.bTB()) {
                    if (this.hGv.aOJ()) {
                        this.hGv.b(this.ewk.kB);
                        if (this.hGs == null) {
                            this.hGs = kvs.cgy();
                        }
                        this.hGs.ensureCapacity(this.hGs.size() + this.hGv.aOI().length);
                        for (SFGUID sFGUID : this.hGv.aOI()) {
                            this.hGs.add(sFGUID);
                        }
                    }
                    if (this.bnw.aOJ()) {
                        this.bnw.b(this.ewk.kA);
                        if (this.hGs == null) {
                            this.hGs = kvs.cgy();
                        }
                        this.hGs.ensureCapacity(this.hGs.size() + this.bnw.aOI().length);
                        for (SFGUID sFGUID : this.bnw.aOI()) {
                            this.hGs.add(sFGUID);
                        }
                    }
                    if (this.hGu.cuP() != null) {
                        gdy var3_9 = null;
                        if (this.hGu.cuP() instanceof gdy) {
                            var3_9 = (gdy)this.hGu.cuP();
                        } else if (this.hGu.cuP() instanceof lwx) {
                            var3_9 = new gdy();
                            var3_9.hgg = new lwx[]{(lwx)this.hGu.cuP()};
                        } else {
                            dkh.c(5, "SFPersistenceWorkerLoadOneCharacter", "childWorkerCompleted(): ReimbursedItems for " + this.M + " class " + this.hGu.cuP().getClass().getSimpleName() + " is unexpected");
                            this.ba = true;
                        }
                        if (var3_9 != null) {
                            lwx[] lwxArray = null;
                            if (this.ewk.kA.lAa == null) {
                                lwxArray = var3_9.hgg;
                            } else {
                                lwxArray = Arrays.copyOf(this.ewk.kA.lAa, this.ewk.kA.lAa.length + var3_9.hgg.length);
                                int n2 = this.ewk.kA.lAa.length;
                                for (int i2 = 0; i2 < var3_9.hgg.length; ++i2) {
                                    lwx lwx2;
                                    lwxArray[n2 + i2] = lwx2 = var3_9.hgg[i2];
                                }
                            }
                            this.ewk.kA.lAa = lwxArray;
                            if (this.hGs == null) {
                                this.hGs = kvs.cgy();
                            }
                            this.hGs.add(this.hGu.AV());
                        }
                    }
                    if (this.hGs != null) {
                        if (ATOMIC) {   // [SEC-07] deletes + write in one all-or-nothing request
                            this.hGy.set(this.ewk, new SFGUID(54, this.M, 0), this.hGs);
                            this.d(this.hGy);
                        } else {
                            this.hGw.a(this.ewk, new SFGUID(54, this.M, 0));
                            this.d(this.hGw);
                        }
                    }
                }
            } else if (jqk2 == this.hGw) {
                if (this.hGs == null) {
                    dkh.c(5, "SFPersistenceWorkerLoadOneCharacter", "childWorkerCompleted: Character saved, but no remote items for character " + this.M);
                    assert (false);
                } else {
                    this.hGx.c(this.hGs);
                    this.d(this.hGx);
                }
            } else if (jqk2 == this.hGy) {
                // [SEC-07] written and consumed together
            } else if (jqk2 == this.hGx) {
                // empty if block
            }
        }
        if (!this.cms()) {
            this.pI(this.ba ? "Child Error" : null);
        }
    }

    @Override
    protected void x() {
        this.ewk = null;
        this.ewl = null;
        this.ba = false;
        this.hGs = null;
    }

    @Override
    protected void y() {
        if (this.M <= 0) {
            this.pI("Invalid character ID " + this.M);
            return;
        }
        this.cwM.a(gf.class, SFPersistenceStorableCategory.CHARACTER.getPersistenceGUID(this.M));
        this.d(this.cwM);
    }

    public gf bjE() {
        return this.ewk;
    }

    public iyj bjF() {
        return this.ewl;
    }

    public int IB() {
        return this.M;
    }
}

