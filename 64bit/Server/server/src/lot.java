/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]:
 * lot = SFSellToPlayerInfoAssembler (buying from an NPC vendor). One change in a(gou), right before the game's own "enough gold?"
 * query of the buyer's inventory: DfBank.vendorTopUp moves the shortfall from the buyer's bank into his backpack (nothing when the
 * backpack holds enough, or when backpack + bank do not); lvl hands the final answer to DfBank.vendorDone (refund on failure).
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;

public class lot
extends cb {
    private igz cJq = null;

    @Override
    public SFMessageBase a(boolean bl2) {
        assert (this.df != null);
        assert (this.df.efv != null);
        ard ard2 = (ard)this.MessageDelegator.a(11782, this.GUID, this.df.efv);
        ard2.j(this.df.bu);
        ard2.aXH = bl2;
        if (!bl2) {
            if (this.bG == null) {
                ard2.b(SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_OPERATION_FAILED);
            } else {
                ard2.b(this.bG);
            }
        }
        return ard2;
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 7951: {
                this.a((dxj)sFMessageBase);
                break;
            }
            case 7965: {
                this.a((csc)sFMessageBase);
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
            if (this.cJq.iSb.rZ != null) {
                this.a(this.cJq.cRI, this.cJq.iSb);
            }
            if (this.cJq.iSc.rZ != null) {
                this.a(this.cJq.cRI, this.cJq.iSc);
            }
            if (this.cJq.iSd != null) {
                int n2 = this.cJq.iSd.length;
                for (int i2 = 0; i2 < n2; ++i2) {
                    this.a(this.cJq.cRL, this.cJq.iSd[i2]);
                }
            }
        }
    }

    @Override
    protected void handleSystemMessageSendingErrorMessage(lpv lpv2) {
        dkh.c(5, "SFSellToPlayerInfoAssembler", "handleSystemMessageSendingErrorMessage() " + lpv2);
        switch (lpv2.lqO) {
            case 7949: 
            case 7964: 
            case 7971: 
            case 7989: {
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
        this.cJq = (igz)this.df.efw;
        this.f(this.cJq.cRL);
    }

    private void a(gou gou2) {
        if (gou2.hxc == null) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerGUID is null.");
            return;
        }
        if (gou2.eIf <= 0) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleInventoryOwnerInfoResponse() InventoryOwnerResourceType is invalid.");
            return;
        }
        this.cJq.hqy = gou2.eIf;
        DfBank.vendorTopUp(this.cJq.cRL, (long)this.cJq.iSb.oM, this.df.bu);   // [bank tabs] the rest of the price from the bank
        this.a(this.cJq.cRL, new int[]{lft.las}, new int[]{(int)this.cJq.iSb.oM}, true);
    }

    private void a(dxj dxj2) {
        if (dxj2.ie == null || dxj2.ie.length == 0) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() ItemGUIDs array is null or empty.");
            return;
        }
        assert (dxj2.ie.length == 1);
        if (dxj2.cC().equals(this.cJq.cRI) && this.cJq.iSb.rZ == null) {
            if (!dxj2.ie[0].equals(this.cJq.iSb.GUID)) {
                dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() ItemGUID mismatch. Info.ObjectAItemGUID=" + this.cJq.iSb.GUID + " Array.ItemGUID=" + dxj2.ie[0]);
                return;
            }
            if (dxj2.eJx == null) {
                this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_ITEM_TO_SELL_COULD_NOT_BE_LOCKED;
                this.de.b(this);
                return;
            }
            assert (dxj2.eJx.length == 1);
            assert (dxj2.eJx[0] != null);
            this.cJq.iSb.rZ = dxj2.eJx[0];
            this.a(this.cJq.cRI, this.cJq.iSc.GUID);
        } else if (dxj2.cC().equals(this.cJq.cRI) && this.cJq.iSc.rZ == null) {
            if (!dxj2.ie[0].equals(this.cJq.iSc.GUID)) {
                dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() ItemGUID mismatch. Info.ObjectACurrencyItemGUID=" + this.cJq.iSc.GUID + " Array.ItemGUID=" + dxj2.ie[0]);
                return;
            }
            if (dxj2.eJx == null) {
                this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_CURRENCY_ITEM_COULD_NOT_BE_LOCKED;
                this.de.b(this);
                return;
            }
            assert (dxj2.eJx.length == 1);
            assert (dxj2.eJx[0] != null);
            this.cJq.iSc.rZ = dxj2.eJx[0];
            kna kna2 = this.de.bHW().rK();
            if (kna2 == null) {
                dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() TransactionRequestor inventory is null.");
                this.de.b(this);
                return;
            }
            jzy jzy2 = (jzy)kna2.fo(this.cJq.iSb.GUID);
            if (jzy2 == null) {
                dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() Item " + this.cJq.iSb.GUID + " was not found.");
                this.de.b(this);
                return;
            }
            float f2 = lft.yb(jzy2.br());
            if (f2 < 0.0f) {
                dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() UnitWeight was not found for resource '" + jzy2.getResourceName() + "'");
                this.de.b(this);
                return;
            }
            this.cJq.iSb.cuJ = f2;
            if (this.cJq.iSb.jW > 1) {
                bio bio2 = this.cJq.iSb;
                int n2 = bio2.jW;
                if (lft.Kr(bio2.ResourceType)) {
                    n2 = 1;
                }
                this.a(this.cJq.cRL, this.cJq.cRM, 1, n2, bio2.ResourceType);
            } else {
                this.de.a(this);
            }
        } else {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() Received message from unknown inventory: " + dxj2.cC());
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemLockResponse() ObjectAInventoryGUID=" + this.cJq.cRI + " ObjectBInventoryGUID=" + this.cJq.cRL);
            this.de.b(this);
        }
    }

    private void a(ktk ktk2) {
        if (ktk2.kKo) {
            this.de.a(this);
        } else {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleItemTransferCheckResponse() TransferCheck was not completed.");
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_TRANSFER_CHECKS_NOT_COMPLETED;
            this.de.b(this);
        }
    }

    private void a(csc csc2) {
        if (csc2.ResourceTypes == null) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleQueryInfoResponse() ResourceTypes array is null.");
            return;
        }
        if (csc2.aMt == null) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleQueryInfoResponse() Quantities array is null.");
            return;
        }
        if (csc2.dYw) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_NOT_ENOUGH_GOLD;
            this.de.b(this);
            return;
        }
        if (csc2.dYx == null) {
            dkh.c(5, "SFSellToPlayerInfoAssembler", "handleQueryInfoResponse() ResourceQueryInfos array is null.");
            return;
        }
        assert (csc2.dYx.length == 1);
        iup iup2 = csc2.dYx[0];
        if (iup2 == null) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_INVENTORY_NOT_ENOUGH_GOLD;
            this.de.b(this);
            return;
        }
        assert (iup2.apb() != null);
        assert (iup2.apb().length > 0);
        assert (iup2.bKv() != null);
        assert (iup2.apb().length == iup2.bKv().length);
        int n2 = iup2.eo();
        gkw[] gkwArray = iup2.apb();
        ajo[] ajoArray = iup2.bKv();
        ban[] banArray = new ban[iup2.apb().length];
        int n3 = iup2.apb().length;
        for (int i2 = 0; i2 < n3; ++i2) {
            banArray[i2] = new ban();
            banArray[i2].GUID = gkwArray[i2].GUID;
            banArray[i2].rZ = ajoArray[i2];
            banArray[i2].jW = n2 >= gkwArray[i2].jW ? gkwArray[i2].jW : n2;
            n2 -= banArray[i2].jW;
        }
        assert (n2 == 0);
        this.cJq.iSd = banArray;
        this.a(this.cJq.cRI, this.cJq.iSb.GUID);
    }
}

