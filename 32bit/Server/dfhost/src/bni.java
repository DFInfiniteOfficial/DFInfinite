/*
 * Decompiled with CFR 0.152.
 * [pirate ships 2026-10-29] server-only override of bni (the server ship base of feg): CFR source of the jar's bni plus receiveMessage,
 * which lets DfPirateShips drop every non-cannon effect record (spells, arrows, melee) aimed at a PIRATE hull - only cannons hurt it.
 * Every other ship is untouched (filterHullEffects returns false at once for a hull that is not a pirate's).
 */
import spenefett.gamelogic.message.SFMessageBase;
public abstract class bni
extends mp {
    protected ekc cFz = null;
    protected ijq cFA = null;

    public bni(boolean bl2) {
        super(bl2);
        this.ObjectType = 84;
        this.cFz = bl2 ? new hmk(this) : new lqy(this);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        if (DfPirateShips.filterHullEffects(this, sFMessageBase)) {   // [pirate ships] consumed: no cannon effect left for this hull
            return;
        }
        super.receiveMessage(sFMessageBase);
    }

    public final ekc Tb() {
        return this.cFz;
    }

    @Override
    public final bga iH() {
        return this.cFz;
    }

    public void b(keb keb2, boolean bl2) {
    }

    @Override
    public void initialize() {
        super.initialize();
        this.cFz.setGUID(this.MessageDelegator.DT());
        this.MessageDelegator.a(this.cFz);
    }

    @Override
    public void setScheduledForRemoval() {
        super.setScheduledForRemoval();
        this.cFz.setActive(false);
        this.MessageDelegator.bv(this.cFz.getGUID());
    }

    @Override
    protected void f(gcu gcu2) {
        super.f(gcu2);
        bni bni2 = (bni)gcu2;
        if (this.cFz != null) {
            this.cFz.b(bni2.Tb());
        }
    }

    public ijq Tc() {
        return this.cFA;
    }

    public void a(ijq ijq2) {
        this.cFA = ijq2;
    }
}

