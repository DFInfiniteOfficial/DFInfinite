/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]:
 * le = SFInventoryStorageServer, the inventory of every storage object (personal bank, clan bank, trade window...). One change in
 * a(jnu): the transfer check (7988 acu) of a PERSONAL BANK answers "no" when the bank has no room left for the item and its contents
 * (DfBank.refuseDeposit: tabs x entriesPerTab places); every other inventory and message goes the game's way.
 */
import java.util.List;

public class le
extends gxu {
    public le() {
        this(72);
    }

    public le(int n2) {
        super(n2);
        this.setObjectType(95);
    }

    @Override
    protected void a(jnu jnu2) {
        switch (jnu2.caC()) {
            case 7973: {
                this.a((dao)jnu2);
                break;
            }
            case 7988: {   // [bank tabs] no room in a personal bank: the game's own "transfer check failed" answer
                acu acu2 = (acu)jnu2;
                if (acu2.Mc != null && DfBank.refuseDeposit(this, acu2.ahI) != null) {
                    ktk ktk2 = (ktk)this.MessageDelegator.a(7989, this.GUID, acu2.cC());
                    ktk2.kKo = false;
                    this.MessageDelegator.w(ktk2);
                    break;
                }
                super.a(jnu2);
                break;
            }
            default: {
                super.a(jnu2);
            }
        }
    }

    @Override
    protected void hE() {
        assert (this.fGQ != null);
        assert (this.fGQ.br() > 0);
        super.hE();
        this.ya(1);
        aji aji2 = this.kBf.api();
        this.kBf.reset();
        this.a(aji2, this.kBf.api());
    }

    private void a(aji aji2, aji aji3) {
        assert (aji2 != null);
        assert (aji3 != null);
        if (!aji2.xB()) {
            return;
        }
        List list = aji2.xz();
        int n2 = list.size();
        for (int i2 = 0; i2 < n2; ++i2) {
            aji aji4 = (aji)list.get(i2);
            if (aji4.xA() instanceof cip) continue;
            if (aji4.xA() instanceof buk) {
                buk buk2 = (buk)aji4.xA();
                this.a(buk2, aji3, false);
                if (!buk2.zv()) continue;
                aji aji5 = this.kBf.fp(buk2.getGUID());
                this.a(aji4, aji5);
                continue;
            }
            this.b(aji4.xA(), aji3);
        }
    }

    private void a(dao dao2) {
        assert (this.Initialized);
        boolean bl2 = true;
        if (dao2.dZf == null) {
            bl2 = false;
        } else if (dao2.dZi == null) {
            bl2 = false;
        } else if (dao2.Mb == null) {
            bl2 = false;
        } else if (!this.lZ(dao2.dZf)) {
            bl2 = false;
        } else if (!this.lZ(dao2.dZi)) {
            bl2 = false;
        } else if (!this.lZ(dao2.Mb)) {
            bl2 = false;
        }
        if (!bl2) {
            this.b(dao2.cC(), 12, false, dao2.ac());
            return;
        }
        aji aji2 = this.kBf.fp(dao2.dZf);
        assert (aji2 != null);
        aji aji3 = this.kBf.fp(dao2.dZi);
        assert (aji3 != null);
        buk buk2 = this.e(dao2.Mb);
        assert (buk2 != null);
        if (!buk2.bVU().xy().equals(aji2)) {
            this.b(dao2.cC(), 12, false, dao2.ac());
            return;
        }
        if (!aji2.equals(buk2.bVU().xy())) {
            this.b(dao2.cC(), 12, false, dao2.ac());
            return;
        }
        this.b(buk2, aji3);
        this.b(dao2.cC(), 12, true, dao2.ac());
    }
}

