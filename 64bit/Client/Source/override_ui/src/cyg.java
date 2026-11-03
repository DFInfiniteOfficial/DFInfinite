/*
 * Decompiled with CFR 0.152. Client override - [equip time 2026-11-01]: the armour / clothing equip and unequip timers of
 * the inventory constraint manager (client cxk: the progress bar, and no second attach / detach while one runs) are the
 * original values times SCALE (0.25) plus MARGIN_S (50 ms, so the client never sends a move the server - 64bit Server
 * src\cyg.java, -Ddfhost.equipTimeScale, default 0.25 - still counts as busy). Each time at least 0.1 s. Only items
 * under r_Armor / r_Clothing take this path (lft.Kw); weapons and shields never had an equip timer. Everything else is
 * the jar's class.
 */
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;

public abstract class cyg {
    static final double SCALE = 0.25;
    static final double MARGIN_S = 0.05;

    static double scaled(double original) {
        return Math.max(0.1, original * SCALE) + MARGIN_S;
    }

    protected final exn egI;
    protected exv MessageDelegator = null;
    protected double egJ = 0.0;
    protected double egK = 0.0;
    protected ctc egL = null;
    protected ctc egM = null;

    public cyg(exn exn2) {
        this.egI = exn2;
    }

    public final boolean b(buk buk2) {
        if (this.egI.aKg().KL()) {
            return true;
        }
        if (this.egL != null) {
            return false;
        }
        if (this.egM != null) {
            return false;
        }
        keb keb2 = ((knc)this.egI.aKg()).cdd().LI();
        if (!keb2.isAlive()) {
            return false;
        }
        double d2 = this.MessageDelegator.yx().TotalTime;
        return d2 >= this.egJ;
    }

    public final boolean c(buk buk2) {
        if (this.egI.aKg().KL()) {
            return true;
        }
        if (this.egL != null) {
            return false;
        }
        if (this.egM != null) {
            return false;
        }
        keb keb2 = ((knc)this.egI.aKg()).cdd().LI();
        if (!keb2.isAlive()) {
            return false;
        }
        double d2 = this.MessageDelegator.yx().TotalTime;
        return d2 >= this.egK;
    }

    public void cleanUp() {
    }

    public final void doTick(SFGameTime sFGameTime) {
        if (this.egJ > 0.0 && sFGameTime.TotalTime > this.egJ) {
            this.alv();
        }
        if (this.egK > 0.0 && sFGameTime.TotalTime > this.egK) {
            this.alx();
        }
    }

    public final void a(ctc ctc2, buk buk2) {
        assert (ctc2 != null);
        assert (buk2 != null);
        if (this.egL != null) {
            dkh.c(5, "SFInventoryConstraintManager", "handleDelayedAttachMessage() DelayedMessage is already set.");
            return;
        }
        this.egL = ctc2;
        this.egJ = this.MessageDelegator.yx().TotalTime + this.d(buk2);
        this.alu();
    }

    public final void b(ctc ctc2, buk buk2) {
        assert (ctc2 != null);
        assert (buk2 != null);
        if (this.egM != null) {
            dkh.c(5, "SFInventoryConstraintManager", "handleDelayedDetachMessage() DelayedMessage is already set.");
            return;
        }
        this.egM = ctc2;
        this.egK = this.MessageDelegator.yx().TotalTime + this.e(buk2);
        this.alw();
    }

    public void initialize() {
        this.MessageDelegator = this.egI.getMessageDelegator();
    }

    public final void eX(SFGUID sFGUID) {
        if (this.egL != null && this.egL.dZg.equalsWithoutNodeID(sFGUID)) {
            this.aly();
            return;
        }
        if (this.egM != null && this.egM.dZg.equalsWithoutNodeID(sFGUID)) {
            this.aly();
            return;
        }
    }

    public final void h(keb keb2) {
        if (this.egL == null && this.egM == null) {
            return;
        }
    }

    public final void c(loa loa2) {
        if (this.egL == null && this.egM == null) {
            return;
        }
        if (arc.fe(loa2.gQ())) {
            return;
        }
        this.aly();
    }

    protected abstract void alu();

    protected void alv() {
        this.egL = null;
        this.egJ = 0.0;
    }

    protected abstract void alw();

    protected void alx() {
        this.egM = null;
        this.egK = 0.0;
    }

    protected void aly() {
        this.egL = null;
        this.egJ = 0.0;
        this.egM = null;
        this.egK = 0.0;
    }

    // [equip time 2026-11-01] the original timers (seconds) times SCALE; the switch on the layer is written as ifs so javac
    // makes no cyg$1 switch-map class (the jar's cyg has none)
    private static double layer(buk buk2, double helm, double torso, double other) {
        SFPaperdollConstants$LayerTypes l = buk2.zr();
        if (l == SFPaperdollConstants$LayerTypes.LAYER_HELMET) return helm;
        if (l == SFPaperdollConstants$LayerTypes.LAYER_TORSO) return torso;
        return other;
    }

    /** attach (equip) time: armour helm 7.5 / torso 10 / other 3.5, robes 20, clothing 7.5 / 10 / 3.0, anything else 5.0 */
    private double d(buk buk2) {
        double t;
        if (hsj.bvJ().isDescendant(buk2.br(), lft.kZU)) {
            t = layer(buk2, 7.5, 10.0, 3.5);
        } else if (hsj.bvJ().isDescendant(buk2.br(), lft.kZV)) {
            t = 20.0;
        } else if (hsj.bvJ().isDescendant(buk2.br(), lft.lah)) {
            t = layer(buk2, 7.5, 10.0, 3.0);
        } else {
            t = 5.0;
        }
        return scaled(t);
    }

    /** detach (unequip) time: armour 7.5 / 10 / 3.5, robes 20, clothing 3.0, anything else 2.5 */
    private double e(buk buk2) {
        double t;
        if (hsj.bvJ().isDescendant(buk2.br(), lft.kZU)) {
            t = layer(buk2, 7.5, 10.0, 3.5);
        } else if (hsj.bvJ().isDescendant(buk2.br(), lft.kZV)) {
            t = 20.0;
        } else if (hsj.bvJ().isDescendant(buk2.br(), lft.lah)) {
            t = 3.0;
        } else {
            t = 2.5;
        }
        return scaled(t);
    }

    private boolean f(buk buk2) {
        if (this.egI.isServerObject()) {
            buk buk3 = ((jua)this.egI.rK()).c(buk2.zr());
            return buk3 != null;
        }
        buk buk4 = ((hxm)this.egI.rK()).c(buk2.zr());
        return buk4 != null;
    }
}

