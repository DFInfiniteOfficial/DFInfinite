/*
 * [arena mode 2026-10-23, map lab notes, ARENA_MODE.md] SERVER-SIDE override of lvl (SFInteractionLogicSellToPlayerServer), from
 * Research/Decompiles/java_merged/lvl.java (CFR). One change in a(ggz): a row priced 0 (the arena stalls: sell adjust 0)
 * is handed out by DfArena.freeSale and answered as a successful sale; the game's transaction cannot carry a price of 0
 * (SFTransactionItemCurrency.validate: cost > 0, at least one gold item).
 */
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.util.SFGUID;

public class lvl
extends jpg {
    private Set duH = kvs.cgA();

    public lvl() {
        super(true);
    }

    @Override
    protected void a(ggz ggz2) {
        if (ggz2.gce == null) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() PlayerInventoryGUID is null.");
            return;
        }
        if (ggz2.Mb == null) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() ItemGUID is null.");
            return;
        }
        if (ggz2.hnD <= 0) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() ItemQuantity is invalid.");
            return;
        }
        cis cis2 = ((inn)this.fZT).Dy(ggz2.cC().getNodeID());
        if (cis2 == null) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() Could not find an InteractingClient with NodeID=" + ggz2.cC().getNodeID());
            return;
        }
        if (this.duH.contains(cis2.ano)) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() Logic on node " + cis2.ano + " already has a pending transaction.");
            this.mz(ggz2.cC());
            return;
        }
        int n2 = bvd.jE(ggz2.gce.getObjectSpaceGUID());
        ggz2.gce = bvd.i(ggz2.gce, n2);
        ggz2.Mb = bvd.i(ggz2.Mb, this.GUID.getNodeID());
        jzy jzy2 = this.fZT.ceg().jx(ggz2.Mb);
        if (jzy2 == null) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionRequest() ItemRep " + ggz2.Mb + " was not found.");
            return;
        }
        ggz2.ahJ = jzy2.br();
        if (jzy2.mV() <= 0.0f && DfArena.freeSale(ggz2.gce, jzy2.br(), ggz2.hnD)) {   // [arena mode] a free stall: the items are handed out directly, no gold transaction
            ard ard3 = (ard)this.MessageDelegator.a(11782, this.GUID, bvd.i(this.GUID, cis2.ano));
            ard3.j(cis2.ano);
            ard3.aXH = true;
            this.MessageDelegator.w(ard3);
            return;
        }
        assert ((double)jzy2.mV() > 0.0);
        ggz2.hnE = jzy2.mV();
        this.duH.add(cis2.ano);
        ggz2.j(cis2.ano);
        ggz2.hnB = 3;
        iop iop2 = ((inn)this.fZT).aLP();
        iop2.a(this.GUID, ggz2);
    }

    @Override
    protected void a(ard ard2) {
        cis cis2;
        if (ard2.ac() == -1) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionResponse() MessageTag is invalid.");
            return;
        }
        Integer n2 = new Integer(ard2.ac());
        if (!this.duH.contains(n2)) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionResponse() Transaction with messagetag " + ard2.ac() + " was not found.");
            return;
        }
        this.duH.remove(n2);
        if (ard2.aXH) {
            // empty if block
        }
        if ((cis2 = ((inn)this.fZT).Dy(ard2.ac())) == null) {
            dkh.c(5, "SFInteractionLogicSellToPlayerServer", "handleTransactionResponse() Could not find an InteractingClient with NodeID=" + ard2.ac());
            return;
        }
        ard2.l(this.GUID);
        ard2.hD(bvd.i(this.GUID, cis2.ano));
        this.MessageDelegator.w(ard2);
    }

    private void mz(SFGUID sFGUID) {
        assert (sFGUID != null);
        ard ard2 = (ard)this.MessageDelegator.a(11782, this.GUID, sFGUID);
        ard2.aXH = false;
        ard2.b(SFChatConstants$ChatNotificationType.NOTIFICATION_VENDOR_FOUND_PENDING_TRANSACTION);
        this.MessageDelegator.w(ard2);
    }
}

