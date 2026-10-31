/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [tradesave2 2026-10-30, Source/notes/parity_tradesave.md]:
 * k = transfer assembler of a 7969 split (FO 2) into an inventory. a(true): DfTradeSave.itemMoved (only acts when the split
 * crosses into / out of a player's corpse or a clan bank).
 * Everything else = the jar. Off: -Ddfhost.move.saveBoth=false.
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;

public class k
extends cb {
    private dnd t = null;

    @Override
    public SFMessageBase a(boolean bl2) {
        if (bl2 && this.t != null) {
            DfTradeSave.itemMoved(this.MessageDelegator, this.GUID, this.t.cRI, this.t.cRL);   // [tradesave2]
        }
        assert (this.df != null);
        assert (this.df.efv != null);
        jvs jvs2 = (jvs)this.MessageDelegator.a(7970, this.GUID, this.df.efv);
        jvs2.bu = this.df.bu;
        jvs2.FO = 2;
        jvs2.eAN = bl2;
        jvs2.dZf = this.t.cRJ;
        jvs2.dZg = this.t.ewM.GUID;
        jvs2.dZi = this.t.cRM;
        jvs2.jjm = this.t.ewN;
        if (!bl2) {
            if (this.bG == null) {
                jvs2.b(SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_OPERATION_FAILED);
            } else {
                jvs2.b(this.bG);
            }
        }
        return jvs2;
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
        if (this.dg) {
            if (this.t.ewM.rZ != null) {
                this.a(this.t.cRI, this.t.ewM);
            }
            if (this.t.ewP != null && this.t.ewP.rZ != null) {
                this.a(this.t.cRL, this.t.ewP);
            }
        }
    }

    @Override
    protected void handleSystemMessageSendingErrorMessage(lpv lpv2) {
        dkh.c(5, "SFSplitInfoAssembler", "handleSystemMessageSendingErrorMessage() " + lpv2);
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
        this.t = (dnd)this.df.efw;
        this.f(this.t.cRL);
    }

    private void a(gou gou2) {
        if (gou2.hxc == null) {
            dkh.c(5, "SFSplitInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerGUID is null.");
            return;
        }
        if (gou2.eIf <= 0) {
            dkh.c(5, "SFSplitInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerResourceType is invalid.");
            return;
        }
        this.t.hqy = gou2.eIf;
        this.a(this.t.cRI, this.t.ewM.GUID);
    }

    private void a(dxj dxj2) {
        Object object;
        if (dxj2.ie == null || dxj2.ie.length == 0) {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() ItemGUIDs array is null or empty.");
            return;
        }
        if (!dxj2.ie[0].equals(this.t.ewM.GUID)) {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() ItemGUID mismatch. Info.ItemGUID=" + this.t.ewM.GUID + " Array.ItemGUID=" + dxj2.ie[0]);
            return;
        }
        assert (dxj2.ie.length == 1);
        if (dxj2.eJx == null) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_ITEM_TO_SPLIT_COULD_NOT_BE_LOCKED;
            this.de.b(this);
            return;
        }
        assert (dxj2.eJx.length == 1);
        assert (dxj2.eJx[0] != null);
        this.t.ewM.rZ = dxj2.eJx[0];
        kna kna2 = this.de.bHW().rK();
        if (kna2 == null) {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() TransactionRequestor inventory is null.");
            this.de.b(this);
            return;
        }
        buk buk2 = (buk)kna2.fo(this.t.ewM.GUID);
        if (buk2 == null) {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() Item " + this.t.ewM.GUID + " was not found.");
            this.de.b(this);
            return;
        }
        float f2 = lft.yb(buk2.br());
        if (f2 < 0.0f) {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() UnitWeight was not found for resource '" + buk2.getResourceName() + "'");
            this.de.b(this);
            return;
        }
        float f3 = f2 * (float)this.t.ewM.eKO;
        this.t.ewM.cuJ = f2;
        if (this.t.bfh() == 11 && this.t.ewO) {
            object = kna2.ccY().v(this.t.cRM, buk2.br());
            if (object == null) {
                this.t.ewO = false;
            } else {
                ajo ajo2 = kna2.ccX().iA(((jyq)object).getGUID());
                if (ajo2 == null) {
                    dkh.c(5, "SFSplitInfoAssembler", "handleItemLockResponse() Could not lock matching item.");
                    this.t.ewO = false;
                } else {
                    this.t.ewP = new lm();
                    this.t.ewP.GUID = ((jyq)object).getGUID();
                    this.t.ewP.rZ = ajo2;
                }
            }
        }
        object = this.t.ewM;
        this.a(this.t.cRL, this.t.cRM, ((lrw)object).ahH, ((lrw)object).ahI, ((lrw)object).ahJ);
    }

    private void a(ktk ktk2) {
        if (ktk2.kKo) {
            this.de.a(this);
        } else {
            dkh.c(5, "SFSplitInfoAssembler", "handleItemTransferCheckResponse() TransferCheck was not completed.");
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_TRANSFER_CHECKS_NOT_COMPLETED;
            this.de.b(this);
        }
    }
}

