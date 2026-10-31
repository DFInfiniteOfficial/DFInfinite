// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: a tab button of the bank window's tab bar (eun). It is a drop target
// like the Auction House sell box (gmj, the crafting resource slot, is one of the game's drop target classes; on a real drop it calls
// S(type) while the drag is still active, so the dragged widget is ikl.acy): a bank item dropped on it moves to that tab (the item
// snaps back in the window and the server changes only its tab). A click (alc.G) selects the tab.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiBankDrop
extends gmj {
    final int tab;

    DfUiBankDrop(bcs ud, SFPoint pos, SFSize size, int tab) {
        super(ud, null, pos, size, null);
        this.tab = tab;
    }

    @Override
    public void S(int type) {
        try {
            eqi d = ((bcs) this.fvt).bAE.acy();
            if (!(d instanceof hgi) || !(((hgi) d).fgo instanceof clk)) return;
            hgi w = (hgi) d;
            alc parent = w.aFV();
            DfUiBank.dropOnTab(this.tab, (clk) w.fgo, parent instanceof eio && DfUiQuick.isBank((eio) parent));
        } catch (Throwable t) {
            DfUiBank.log("tab drop: " + t);
        }
    }

    @Override
    protected void G() {
        super.G();
        try {
            DfUiBank.switchTab(this.tab);
        } catch (Throwable t) {
            DfUiBank.log("tab click: " + t);
        }
    }
}
