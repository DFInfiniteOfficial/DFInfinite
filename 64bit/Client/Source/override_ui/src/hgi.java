// override_ui (auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md): hgi = the game's item widget base (inventory /
// bank / loot slots; fzj extends it). Source: Research/Decompiles/java_1048debug/hgi.java (CFR 0.152). One change in G() (the click
// handler): a DOUBLE-click on a backpack item while the Auction House window's Sell tab is open puts the item into the sell box
// (DfUiAuction.takeDoubleClick) instead of using it. [bank tabs 2026-10-31] SHIFT+click moves the item to the other open inventory
// (DfUiQuick.shiftClick) and a double-click in a loot window loots it into the backpack (DfUiQuick.lootDoubleClick). Everything else is the game's.
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class hgi
extends heo {
    public final lqj fgo;
    public final boolean hWV;
    private final hcz hWW = new byo(this);
    private final hcz cDn = new byp(this);
    private boolean Initialized;

    protected hgi(bcs bcs2, String string, SFPoint sFPoint, SFSize sFSize, lqj lqj2, inm inm2, boolean bl2, boolean bl3, boolean bl4) {
        super(bcs2, string, sFPoint, sFSize, inm2, bl2, bl3);
        assert (lqj2 == null || lqj2.hWb.d(inm2));
        this.fgo = lqj2;
        this.hWV = bl4;
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        this.Initialized = true;
        super.A();
        this.d(true);
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.d(false);
        super.B();
        this.Initialized = false;
    }

    @Override
    protected void G() {
        assert (this.Initialized);
        super.G();
        if (this.fgo != null && DfUiQuick.shiftClick(this)) return;   // [bank tabs] shift+click: quick-move to the other open inventory
        if (this.fvt.btn() && this.fgo != null) {
            if (DfUiEnchant.takeDoubleClick(this)) return;   // [enchanting window] onto the enchanting window's list
            if (DfUiAuction.takeDoubleClick(this)) return;   // [auction house] into the sell box
            if (DfUiQuick.lootDoubleClick(this)) return;     // [bank tabs] double-click in a loot window: into the backpack
            if (this.hWb.kT()) {
                this.cN().aHN.m(this.fgo);
            } else {
                this.fvt.a(this.cM().kCZ.arm);
            }
        }
    }

    @Override
    protected void d(List list) {
        this.cM().a(this.fgo, this.hWb, list);
    }

    @Override
    public String toString() {
        return null;
    }

    protected void bpI() {
        assert (this.Initialized);
        ikl ikl2 = this.cM().bAE;
        if (ikl2.acF() && ikl2.acy() == this) {
            ikl2.acx();
        }
        if (this.hWV) {
            this.remove();
        }
    }

    protected void acU() {
        assert (this.Initialized);
        this.L();
        this.layout();
    }

    private void d(boolean bl2) {
        if (this.fgo != null) {
            this.fgo.aDt().a(bl2, this.hWW);
            this.fgo.gO().a(bl2, this.cDn);
        }
    }

    static /* synthetic */ boolean b(hgi hgi2) {
        return hgi2.Initialized;
    }
}
