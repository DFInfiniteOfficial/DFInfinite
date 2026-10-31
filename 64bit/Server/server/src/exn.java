/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md]:
 * aKk() (the paperdoll lock: no second equip / unequip move within 0.5 s of the previous one, checked by the server
 * inventory manager fba for item moves to / from the paperdoll and slot changes) uses DfCombatTuning.PAPERDOLL_LOCK_S
 * (-Ddfhost.combat.paperdollLockMs, default 100 ms) instead of 0.5 s. The delete lock (aKi, 0.5 s) and the general
 * inventory lock (aKj, 0.1 s) are unchanged.
 */
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public abstract class exn
extends esw {
    protected czu fGQ;
    protected cyg fGR = null;
    protected boolean fGS = true;
    protected boolean bro = true;
    protected double fGT = 0.0;
    protected double fGU = 0.0;
    protected double fGV = 0.0;

    public final czu aKg() {
        return this.fGQ;
    }

    public final cyg aKh() {
        return this.fGR;
    }

    public final void a(czu czu2) {
        this.fGQ = czu2;
        this.fGS = this.fGQ instanceof drx;
        if (this.rK() != null) {
            this.rK().a(this.fGQ);
        }
        if (this.fGQ != null && this.fGQ instanceof dll) {
            this.fGR = new cxk(this);
            this.fGR.initialize();
        }
    }

    public final void hM(boolean bl2) {
        this.bro = bl2;
    }

    public abstract kna rK();

    public abstract void a(kna var1);

    @Override
    public final void addRelation(abg abg2) {
        if (abg2 == null) {
            dkh.c(5, "SFInventoryManager", "addRelation() NewRelation is null.");
            return;
        }
        if (abg2.rG().equals(this.GUID) && abg2.rH().equals(this.GUID)) {
            dkh.c(5, "SFInventoryManager", "addRelation() Both relation startpoint and endpoint equals GUID: " + this.GUID);
            return;
        }
        switch (abg2.getRelationType()) {
            case 1031: {
                kna kna2 = (kna)this.MessageDelegator.br(abg2.rH());
                if (kna2 == null) {
                    dkh.c(5, "SFInventoryManager", "addRelation() Inventory " + abg2.rH() + " was not found.");
                    return;
                }
                if (this.rK() == null) {
                    this.a(kna2);
                    this.rK().a(this.fGQ);
                    break;
                }
                if (this.rK().getGUID().equals(kna2.getGUID())) {
                    dkh.c(5, "SFInventoryManager", "addRelation() Object already contains inventory " + kna2.getGUID());
                    break;
                }
                this.a(kna2);
                this.rK().a(this.fGQ);
                break;
            }
            default: {
                super.addRelation(abg2);
            }
        }
    }

    @Override
    public void cleanUp() {
        if (this.fGR != null) {
            this.fGR.cleanUp();
        }
    }

    public abstract buk e(SFGUID var1);

    @Override
    public void initialize() {
        super.initialize();
        if (this.fGQ != null && this.fGQ instanceof beo) {
            this.fGR = new dln(this);
            this.fGR.initialize();
        }
    }

    public abstract boolean isServerObject();

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caF()) {
            case 7936: {
                this.a((jnu)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public final void removeRelation(abg abg2) {
        if (abg2 == null) {
            dkh.c(5, "SFInventoryManager", "removeRelation() Relation is null.");
            return;
        }
        if (abg2.rG().equals(this.GUID) && abg2.rH().equals(this.GUID)) {
            dkh.c(5, "SFInventoryManager", "removeRelation() Both relation startpoint and endpoint equals GUID: " + this.GUID);
            return;
        }
        switch (abg2.getRelationType()) {
            case 1031: {
                if (this.rK() == null) {
                    dkh.c(5, "SFInventoryManager", "removeRelation() Inventory is null for object " + this.GUID);
                    return;
                }
                if (!this.rK().getGUID().equals(abg2.rH())) {
                    dkh.c(5, "SFInventoryManager", "removeRelation() " + this.GUID + " is not connected to inventory " + abg2.rH() + " but to " + this.rK().getGUID());
                    return;
                }
                this.rK().a((czu)null);
                this.a((kna)null);
                break;
            }
            default: {
                super.removeRelation(abg2);
            }
        }
    }

    protected final boolean gz(SFGUID sFGUID) {
        assert (sFGUID != null);
        buk buk2 = this.e(sFGUID);
        if (buk2 == null) {
            dkh.c(5, "SFInventoryManager", "canMoveItemFromBackpack() Could not find item " + sFGUID);
            return false;
        }
        return !lft.Km(buk2.br());
    }

    protected void a(jnu jnu2) {
        switch (jnu2.caC()) {
            default: 
        }
        this.rK().receiveMessage(jnu2);
    }

    protected final boolean aKi() {
        double d2 = this.MessageDelegator.yx().TotalTime;
        return d2 < this.fGT + 0.5;
    }

    protected final boolean aKj() {
        if (this.fGQ.KL()) {
            return false;
        }
        double d2 = this.MessageDelegator.yx().TotalTime;
        return d2 < this.fGU + 0.1;
    }

    protected final boolean aKk() {
        if (this.fGQ.KL()) {
            return false;
        }
        double d2 = this.MessageDelegator.yx().TotalTime;
        return d2 < this.fGV + DfCombatTuning.PAPERDOLL_LOCK_S;
    }

    protected final boolean D(SFGUID sFGUID, SFGUID sFGUID2) {
        ewq ewq2 = this.rK().ccW().apg();
        if (ewq2 != null) {
            if (sFGUID.equals(ewq2.getGUID())) {
                return true;
            }
            if (sFGUID2.equals(ewq2.getGUID())) {
                return true;
            }
        }
        return false;
    }
}

