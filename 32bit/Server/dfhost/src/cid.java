/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [tradesave2 2026-10-30, Source/notes/parity_tradesave.md]:
 * cid = transfer assembler of a 7960 move into ANOTHER inventory. a(true) (the move completed): DfTradeSave.itemMoved
 * (corpse loot -> save victim + looter; clan bank -> save character + clan).
 * Everything else = the jar. Off: -Ddfhost.move.saveBoth=false.
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;

public class cid
extends cb {
    private jpl cDW = null;

    @Override
    public SFMessageBase a(boolean bl2) {
        if (bl2 && this.cDW != null) {
            DfTradeSave.itemMoved(this.MessageDelegator, this.GUID, this.cDW.cRI, this.cDW.cRL);   // [tradesave2]
        }
        assert (this.df != null);
        assert (this.df.efv != null);
        hqm hqm2 = (hqm)this.MessageDelegator.a(7961, this.GUID, this.df.efv);
        hqm2.bu = this.df.bu;
        hqm2.eAN = bl2;
        hqm2.dZf = this.cDW.cRJ;
        hqm2.dZg = this.cDW.jNl.GUID;
        hqm2.dZi = this.cDW.cRM;
        if (!bl2) {
            if (this.bG == null) {
                hqm2.b(SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_OPERATION_FAILED);
            } else {
                hqm2.b(this.bG);
            }
        }
        return hqm2;
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 7951: {
                this.a((dxj)sFMessageBase);
                break;
            }
            case 7972: {
                this.a((gou)sFMessageBase);
                break;
            }
            case 7989: {
                this.a((ktk)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public void setScheduledForRemoval() {
        super.setScheduledForRemoval();
        if (this.dg && this.cDW.jNl.rZ != null) {
            this.a(this.cDW.cRI, this.cDW.jNl);
        }
    }

    @Override
    protected void handleSystemMessageSendingErrorMessage(lpv lpv2) {
        dkh.c(5, "SFTransferInfoAssembler", "handleSystemMessageSendingErrorMessage() " + lpv2);
        switch (lpv2.lqO) {
            case 7949: 
            case 7971: 
            case 7988: {
                this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_OWNER_NOT_FOUND;
                this.de.b(this);
                break;
            }
            default: {
                super.handleSystemMessageSendingErrorMessage(lpv2);
            }
        }
    }

    @Override
    protected void f() {
        this.cDW = (jpl)this.df.efw;
        this.f(this.cDW.cRL);
    }

    private void a(gou gou2) {
        if (gou2.hxc == null) {
            dkh.c(5, "SFTransferInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerGUID is null.");
            return;
        }
        if (gou2.eIf <= 0) {
            dkh.c(5, "SFTransferInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerResourceType is invalid.");
            return;
        }
        this.cDW.hqy = gou2.eIf;
        this.a(this.cDW.cRI, this.cDW.jNl.GUID);
    }

    private void a(dxj dxj2) {
        if (dxj2.ie == null || dxj2.ie.length == 0) {
            dkh.c(5, "SFTransferInfoAssembler", "handleItemLockResponse() ItemGUIDs array is null or empty.");
            return;
        }
        if (!dxj2.ie[0].equals(this.cDW.jNl.GUID)) {
            dkh.c(5, "SFTransferInfoAssembler", "handleItemLockResponse() ItemGUID mismatch. Info.ItemGUID=" + this.cDW.jNl.GUID + " Array.ItemGUID=" + dxj2.ie[0]);
            return;
        }
        assert (dxj2.ie.length == 1);
        if (dxj2.eJx == null) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_ITEM_TO_TRANSFER_COULD_NOT_BE_LOCKED;
            this.de.b(this);
            return;
        }
        assert (dxj2.eJx.length == 1);
        assert (dxj2.eJx[0] != null);
        this.cDW.jNl.rZ = dxj2.eJx[0];
        kna kna2 = this.de.bHW().rK();
        if (kna2 == null) {
            dkh.c(5, "SFTransferInfoAssembler", "handleItemLockResponse() TransactionRequestor inventory is null.");
            this.de.b(this);
            return;
        }
        buk buk2 = (buk)kna2.fo(this.cDW.jNl.GUID);
        if (buk2 == null) {
            dkh.c(5, "SFTransferInfoAssembler", "handleItemLockResponse() Item " + this.cDW.jNl.GUID + " was not found.");
            this.de.b(this);
            return;
        }
        hnk hnk2 = this.cDW.jNl;
        this.a(this.cDW.cRL, this.cDW.cRM, hnk2.ahH, hnk2.ahI, hnk2.ahJ);
    }

    private void a(ktk ktk2) {
        if (ktk2.kKo) {
            this.de.a(this);
        } else {
            dkh.c(5, "SFTransferInfoAssembler", "handleItemTransferCheckResponse() TransferCheck was not completed.");
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_TRANSFER_CHECKS_NOT_COMPLETED;
            this.de.b(this);
        }
    }
}

