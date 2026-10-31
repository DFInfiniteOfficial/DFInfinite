// override_ui (auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md): the Auction House sell box as a drop target. The
// game's item drag (fzj.b) only drops onto its own target classes; gmj (the crafting resource slot) is one of them, and on a real drop
// it calls S(resource type). Overriding S (without the slot's own bookkeeping) hands the dragged item to the sell box: the drag is still
// active inside the drop, so the dragged widget (ikl.acy) is the backpack item. gmj answers "no move" to the drag code, so the item
// snaps back into the backpack; only the server takes it when the listing is confirmed.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiAuctionDrop
extends gmj {
    DfUiAuctionDrop(bcs ud, SFPoint pos, SFSize size) {
        super(ud, null, pos, size, null);
    }

    @Override
    public void S(int type) {
        try {
            eqi d = ((bcs) this.fvt).bAE.acy();
            if (!(d instanceof hgi) || !(((hgi) d).fgo instanceof clk)) return;
            hgi w = (hgi) d;
            clk c = (clk) w.fgo;
            alc parent = w.aFV();
            amh a = amh.aHw;
            if (!(parent instanceof eio) || a == null || ((eio) parent).fhC != a.aHN.kNV) {
                DfUiAuction.say("Only items from your backpack can be sold (unequip it first).", true);
                return;
            }
            DfUiAuction.offer(c.abu.getObjectSpaceGUID(), c.abu.getObjectGUID(), c.hWb.Type, c.eo(), String.valueOf(c.agg()));
        } catch (Throwable t) {
            DfUiAuction.log("drop: " + t);
        }
    }
}
