/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [loot hide 2026-10-29, Source/notes/loot_hide.md]:
 * duc = SFStorageObjectCorpse (monster, wildlife, player corpses and the boat debris box). The only change is in initialize():
 * before the corpse creates its items (itz 9229 from eFT = ft[] loot / monster inventory, eFU = gkw[] of the player's pending
 * resources), every entry whose resource type the game's take path refuses is dropped. The take path is
 * fba.handleItemMoveRequest -> exn.gz(item) = !lft.Km(type) -> NOTIFICATION_INVENTORY_ITEM_NON_LOOTABLE (server fba.java:358-360,
 * client cnt.java:627-629), so such an item can never leave the corpse and only showed as an untakeable row (r_Arrow AntiTank of
 * bow monsters since the 2026-10-22 gxu clear patch: monster death calls gxu.kV(true)). Everything a player can take is unchanged.
 * Off switch: -Ddfhost.loot.hideProtected=false (the jar's behaviour).
 */
import java.util.ArrayList;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;

public class duc
extends hty
implements gog {
    public static final float eFL = 5.0f;
    public static final float eFM = 600.0f;
    public static final float eFN = 7200.0f;
    public static final float eFO = 15.0f;
    public static final boolean eFP = true;
    private int eFQ = 0;
    private boolean eFR = false;
    private boolean eFS = false;
    private ft[] eFT = null;
    private gkw[] eFU = null;
    private boolean eFV = false;
    private SFGUID dt = null;
    private double mN = 0.0;

    public duc() {
        this.setObjectType(117);
    }

    public int avI() {
        return this.eFQ;
    }

    public void oP(int n2) {
        this.eFQ = n2;
    }

    public void gn(boolean bl2) {
        this.eFR = bl2;
    }

    public boolean avJ() {
        return this.eFS;
    }

    public void go(boolean bl2) {
        this.eFS = bl2;
        if (this.Initialized && this.dt != null) {
            this.avK();
        }
    }

    public void b(ft[] ftArray) {
        this.eFT = ftArray;
    }

    public void a(gkw[] gkwArray) {
        this.eFU = gkwArray;
    }

    public void ad(double d2) {
        this.mN = d2;
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        if (this.eFV) {
            this.avL();
        }
    }

    public void c(ft[] ftArray) {
        int n2;
        if (this.eFT == null) {
            this.eFT = ftArray;
            return;
        }
        ft[] ftArray2 = new ft[this.eFT.length + ftArray.length];
        int n3 = 0;
        for (n2 = 0; n2 < ftArray.length; ++n2) {
            ftArray2[n3] = ftArray[n2];
            ++n3;
        }
        for (n2 = 0; n2 < this.eFT.length; ++n2) {
            ftArray2[n3] = this.eFT[n2];
            ++n3;
        }
        this.eFT = ftArray2;
    }

    // [loot hide 2026-10-29] on by default; -Ddfhost.loot.hideProtected=false restores the jar's behaviour
    private static final boolean HIDE_PROTECTED = !"false".equalsIgnoreCase(System.getProperty("dfhost.loot.hideProtected", "true"));
    private static int hiddenCorpses = 0;

    // [loot hide 2026-10-29] exactly the take path's refusal: exn.gz = !lft.Km(type)
    private static boolean lootHidden(int n2) {
        return HIDE_PROTECTED && n2 > 0 && lft.Km(n2);
    }

    // [loot hide 2026-10-29] drops the entries the take path refuses from eFT / eFU (null when nothing is left)
    private void lootHideProtected() {
        int n2 = 0;
        StringBuilder stringBuilder = null;
        if (this.eFT != null) {
            ArrayList arrayList = new ArrayList(this.eFT.length);
            for (ft ft2 : this.eFT) {
                if (ft2 != null && lootHidden(ft2.ResourceType)) {
                    ++n2;
                    if (stringBuilder == null) stringBuilder = new StringBuilder();
                    stringBuilder.append(' ').append(ft2.ResourceType).append('x').append(ft2.jW);
                    continue;
                }
                arrayList.add(ft2);
            }
            this.eFT = arrayList.isEmpty() ? null : (ft[])arrayList.toArray(new ft[arrayList.size()]);
        }
        if (this.eFU != null) {
            ArrayList arrayList = new ArrayList(this.eFU.length);
            for (gkw gkw2 : this.eFU) {
                if (gkw2 != null && lootHidden(gkw2.ResourceType)) {
                    ++n2;
                    if (stringBuilder == null) stringBuilder = new StringBuilder();
                    stringBuilder.append(' ').append(gkw2.ResourceType).append('x').append(gkw2.jW);
                    continue;
                }
                arrayList.add(gkw2);
            }
            this.eFU = arrayList.isEmpty() ? null : (gkw[])arrayList.toArray(new gkw[arrayList.size()]);
        }
        if (n2 > 0) {
            int n3 = ++hiddenCorpses;
            if (n3 <= 20 || n3 % 500 == 0) {
                dkh.c(4, "DfLootHide", "[loot hide] corpse " + this.GUID + " (type " + this.eFQ + "): " + n2 + " protected entr" + (n2 == 1 ? "y" : "ies") + " not placed (resource x qty):" + stringBuilder + " - corpses so far: " + n3);
            }
        }
    }

    @Override
    public void initialize() {
        assert (this.dt == null);
        assert (this.mN > 0.0);
        this.lootHideProtected();   // [loot hide 2026-10-29] before the empty-corpse decision below
        super.initialize();
        this.eR().rK().nU(true);
        boolean bl2 = true;
        if (this.eFR) {
            bl2 = false;
        } else if (!this.eR().rK().isEmpty()) {
            bl2 = false;
        } else if (this.eFT != null) {
            bl2 = false;
        } else if (this.eFU != null) {
            bl2 = false;
        }
        if (bl2) {
            this.H(5.0);
            this.avM();
        } else {
            this.H(this.mN);
            if (this.eFT != null && this.eFT.length > 0) {
                this.a(this.eFT);
            }
            if (this.eFU != null) {
                ft[] ftArray = new ft[this.eFU.length];
                int n2 = this.eFU.length;
                for (int i2 = 0; i2 < n2; ++i2) {
                    ftArray[i2] = new ft();
                    ftArray[i2].ResourceType = this.eFU[i2].ResourceType;
                    ftArray[i2].jW = this.eFU[i2].jW;
                }
                this.a(ftArray);
            }
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 4354: {
                this.a((dzr)sFMessageBase);
                break;
            }
            case 4357: {
                this.a((idt)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    protected void f(gcu gcu2) {
        super.f(gcu2);
        duc duc2 = (duc)gcu2;
        duc2.oP(this.eFQ);
        duc2.gn(this.eFR);
        duc2.ad(this.mN);
    }

    private void avK() {
        if (this.dt == null) {
            return;
        }
        if (this.eFR && !this.eFS) {
            return;
        }
        if (!this.eR().rK().isEmpty()) {
            return;
        }
        this.avN();
        this.H(5.0);
        this.avM();
    }

    private void avL() {
        assert (this.eR().rK() != null);
        if (this.eR().rK().ccX().bnt()) {
            return;
        }
        this.MessageDelegator.bv(this.eR().getGUID());
        this.MessageDelegator.bv(this.GUID);
    }

    private void a(dzr dzr2) {
        if (dzr2.dt == null) {
            dkh.c(5, "SFStorageObjectCorpse", "handleTimerCreateResponse() TimerGUID is null.");
            return;
        }
        this.dt = dzr2.dt;
    }

    private void a(idt idt2) {
        this.dt = null;
        if (this.eR() == null) {
            dkh.c(5, "SFStorageObjectCorpse", "handleTimerTimeoutMessage() InventoryManager is null.");
            return;
        }
        if (this.eR().rK() == null) {
            dkh.c(5, "SFStorageObjectCorpse", "handleTimerTimeoutMessage() Inventory is null.");
            return;
        }
        this.eFV = true;
        if (!this.vP) {
            this.avM();
        }
    }

    private void avM() {
        this.vP = true;
        this.eR().rK().ccX().bns();
        this.bxk();
    }

    private void a(ft[] ftArray) {
        assert (ftArray != null);
        assert (ftArray.length > 0);
        itz itz2 = (itz)this.MessageDelegator.a(9229, this.GUID, this.MessageDelegator.getGUID());
        itz2.bt = lmr.lnS;
        itz2.SourceObjectGUID = this.GUID;
        itz2.TargetObjectGUID = this.GUID;
        itz2.ctM = ftArray;
        itz2.ctN = false;
        itz2.jhq = true;
        this.MessageDelegator.w(itz2);
    }

    private void H(double d2) {
        assert (this.dt == null);
        assert (d2 > 0.0);
        bbw bbw2 = (bbw)this.MessageDelegator.a(4353, this.GUID, this.MessageDelegator.getGUID());
        bbw2.bwt = 1;
        bbw2.bT = this.GUID;
        bbw2.StartTime = 0.0;
        bbw2.mN = d2;
        this.MessageDelegator.w(bbw2);
    }

    private void avN() {
        assert (this.dt != null);
        cju cju2 = (cju)this.MessageDelegator.a(4355, this.GUID, this.MessageDelegator.getGUID());
        cju2.bwt = 1;
        cju2.dt = this.dt;
        cju2.dGW = false;
        this.MessageDelegator.w(cju2);
        this.dt = null;
    }

    @Override
    public final void a(gkw gkw2) {
        if (this.vP) {
            this.vP = false;
            this.avN();
            this.H(this.mN);
            this.eR().rK().ccX().bnr();
        }
    }

    @Override
    public final void a(gkw gkw2, int n2) {
    }

    @Override
    public final void b(gkw gkw2, int n2) {
    }

    @Override
    public final void b(gkw gkw2) {
        this.avK();
    }
}

