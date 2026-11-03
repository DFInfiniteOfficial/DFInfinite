/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md]:
 * erz = Enchanting_Ingredient_Constraint of s_Enchantment (SFEnchantingSkill kxz). Original bug: when the check failed after the
 * item / ingredients had been locked (prefix or postfix slot already taken, an ingredient locked, no gold for the fee), o() dropped
 * the slot records (fzA / fzB = null) WITHOUT releasing their inventory locks, so reset() could not release them either: the item
 * and the ingredients stayed locked in the enchanting slots ("item to transfer is locked") until the character logged out.
 * Fix: release exactly the locks this check took (the same har.a(guid, lock) calls reset() makes) before the records are
 * dropped (o(), and a group that fails half way in aHH()). Every check, message and rule is the jar's class unchanged.
 * [security pass 2 2026-11-01, Research/Notes/SECURITY_FIXES_2026-11-01_part2.md] + the item type's enchant groups enforced on the server
 * (dfGroupNotAllowed: hwh.Bg, the client window's rule): a prefix / transmutation on an item type that takes a postfix only is refused
 * (ENCHANTING_NOT_ALLOWED), with the item lock released as above.
 */
import spenefett.gamelogic.framework.constraint.SFConstraintConstants$ConstraintTypes;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentConstants$EnchantmentSlotTypes;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentConstants$EnchantmentType;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$ItemStateTypes;
import spenefett.util.SFGUID;

public class erz
extends lfn {
    private boolean fzz = false;
    private dix fzA = null;
    private cxx[] fzB = null;
    private iup fzC = null;

    public erz() {
        this.kXG = SFConstraintConstants$ConstraintTypes.ENCHANTING_INGREDIENT_CONSTRAINT;
    }

    public final dix aHE() {
        return this.fzA;
    }

    public final cxx[] aHF() {
        return this.fzB;
    }

    public final void aHG() {
        assert (this.fzC != null);
        assert (this.fzC.apb() != null);
        assert (this.fzC.bKv() != null);
        assert (this.fzC.apb().length == this.fzC.bKv().length);
        gxu gxu2 = (gxu)this.ezX.aty().bWI().eR().rK();
        if (gxu2 == null) {
            return;
        }
        gxu2.c(this.fzC);
    }

    @Override
    public final void reset() {
        super.reset();
        har har2 = this.ezX.aty().bWI().eR().rK().ccX();
        if (this.fzA != null && this.fzA.esC != null) {
            dvo dvo2 = this.fzA.esC;
            assert (dvo2.Mb != null);
            assert (dvo2.ahZ != null);
            if (!har2.a(dvo2.Mb, dvo2.ahZ)) {
                // empty if block
            }
            this.fzA.esC = null;
        }
        if (this.fzB != null) {
            for (cxx object : this.fzB) {
                if (object == null) continue;
                for (dix dix2 : object.egt) {
                    if (dix2.esC == null) continue;
                    dvo dvo2 = dix2.esC;
                    assert (dvo2.Mb != null);
                    assert (dvo2.ahZ != null);
                    if (!har2.a(dvo2.Mb, dvo2.ahZ)) {
                        // empty if block
                    }
                    dix2.esC = null;
                }
            }
        }
        if (this.fzC != null && this.fzC.bKv() != null) {
            assert (this.fzC.apb() != null);
            assert (this.fzC.apb().length > 0);
            assert (this.fzC.bKv().length > 0);
            assert (this.fzC.apb().length == this.fzC.bKv().length);
            int n2 = this.fzC.apb().length;
            for (int i2 = 0; i2 < n2; ++i2) {
                SFGUID sFGUID = this.fzC.apb()[i2].GUID;
                ajo ajo2 = this.fzC.bKv()[i2];
                if (har2.a(sFGUID, ajo2)) continue;
            }
        }
        this.fzz = false;
        this.fzA = null;
        this.fzB = null;
        this.fzC = null;
    }

    /** [enchanting window 2026-11-01] release every lock this check holds (item, ingredient groups, the gold), as reset() does */
    private void dfUnlock() {
        har har2;
        try {
            har2 = this.ezX.aty().bWI().eR().rK().ccX();
        } catch (Throwable t) {
            return;
        }
        if (this.fzA != null && this.fzA.esC != null) {
            har2.a(this.fzA.esC.Mb, this.fzA.esC.ahZ);
            this.fzA.esC = null;
        }
        if (this.fzB != null) {
            for (cxx g : this.fzB) {
                if (g != null) this.dfUnlock(g);
            }
        }
        if (this.fzC != null && this.fzC.bKv() != null && this.fzC.apb() != null) {
            int n2 = Math.min(this.fzC.apb().length, this.fzC.bKv().length);
            for (int i2 = 0; i2 < n2; ++i2) {
                har2.a(this.fzC.apb()[i2].GUID, this.fzC.bKv()[i2]);
            }
        }
    }

    private void dfUnlock(cxx g) {
        if (g == null) return;
        har har2;
        try {
            har2 = this.ezX.aty().bWI().eR().rK().ccX();
        } catch (Throwable t) {
            return;
        }
        for (dix d : g.egt) {
            if (d == null || d.esC == null) continue;
            har2.a(d.esC.Mb, d.esC.ahZ);
            d.esC = null;
        }
    }

    @Override
    protected final boolean o() {
        if (!this.fzz) {
            this.bG = null;
            this.bH = null;
            if (this.aHH()) {
                this.fzz = true;
            } else {
                this.dfUnlock();   // [enchanting window 2026-11-01] release the locks the failed check took
                this.fzA = null;
                this.fzB = null;
                this.fzC = null;
            }
        }
        return this.fzz;
    }

    private boolean a(dix dix2, kna kna2, boolean bl2) {
        assert (dix2 != null);
        assert (kna2 != null);
        float f2 = this.ezX.cdw();
        ba ba2 = dix2.eS(f2);
        if (!ba2.bF) {
            this.bG = ba2.bG;
            this.bH = ba2.bH;
            return false;
        }
        if (!bl2) {
            return true;
        }
        ajo ajo2 = kna2.ccX().iA(dix2.esB.getGUID());
        if (ajo2 == null) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_ITEM_IS_LOCKED;
            this.bH = new hbe[]{lft.Jo(dix2.esB.br())};
            return false;
        }
        dix2.esC = new dvo(dix2.esB.getGUID(), ajo2);
        return true;
    }

    private boolean a(cxx cxx2, kna kna2, boolean bl2) {
        assert (cxx2 != null);
        assert (kna2 != null);
        float f2 = this.ezX.cdw();
        ba ba2 = cxx2.eo(f2);
        if (!ba2.bF) {
            this.bG = ba2.bG;
            this.bH = ba2.bH;
            return false;
        }
        if (!bl2) {
            return true;
        }
        har har2 = kna2.ccX();
        for (dix dix2 : cxx2.egt) {
            ajo ajo2 = har2.iA(dix2.esB.getGUID());
            if (ajo2 == null) {
                this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_INGREDIENT_IS_LOCKED;
                this.bH = new hbe[]{lft.Jo(dix2.esB.br())};
                return false;
            }
            dix2.esC = new dvo(dix2.esB.getGUID(), ajo2);
        }
        return true;
    }

    private boolean aHH() {
        int n2;
        assert (!this.fzz);
        assert (this.fzA == null);
        assert (this.fzB == null);
        assert (this.fzC == null);
        kna kna2 = this.ezX.aty().bWI().eR().rK();
        if (kna2 == null) {
            return false;
        }
        boolean bl2 = this.ezX.cdE();
        bp bp2 = (bp)((Object)kna2);
        this.fzA = bp2.a(SFEnchantmentConstants$EnchantmentSlotTypes.ITEM);
        if (!this.a(this.fzA, kna2, bl2)) {
            return false;
        }
        this.fzB = new cxx[3];
        this.fzB[0] = bp2.a((SFEnchantmentConstants$EnchantmentSlotTypes)SFEnchantmentConstants$EnchantmentSlotTypes.TRANSMUTATION_RARE_INGREDIENT).esA;
        this.fzB[1] = bp2.a((SFEnchantmentConstants$EnchantmentSlotTypes)SFEnchantmentConstants$EnchantmentSlotTypes.PREFIX_RARE_INGREDIENT).esA;
        this.fzB[2] = bp2.a((SFEnchantmentConstants$EnchantmentSlotTypes)SFEnchantmentConstants$EnchantmentSlotTypes.POSTFIX_RARE_INGREDIENT).esA;
        // [security pass 2 2026-11-01] the item type's enchant groups (hwh.Bg, the game's own rule, until now only applied by the client's
        // window): armor / rings / necklaces / shields take a postfix only, Sithras no transmutation. A filled group the item type does not
        // allow refuses the start; o() then releases the item lock this check took (dfUnlock), the groups are not locked yet.
        String dfNo = this.dfGroupNotAllowed();
        if (dfNo != null) {
            dkh.c(4, "DfEnchantRules", "[security] enchant refused: " + dfNo);
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_ENCHANTING_NOT_ALLOWED;
            this.bH = new hbe[]{lft.Jo(this.fzA.esB.br())};
            return false;
        }
        boolean bl3 = false;
        int n3 = this.fzB.length;
        for (n2 = 0; n2 < n3; ++n2) {
            if (n2 == 1) {
                if (this.fzA.esB.jr(1600) && this.fzB[n2].alF()) {
                    this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_ENCHANTMENT_PREFIX_ALREADY_FOUND;
                    this.bH = new hbe[]{lft.Jo(this.fzA.esB.br())};
                    return false;
                }
            } else if (n2 == 2 && this.fzA.esB.jr(1584) && this.fzB[n2].alF()) {
                this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_ENCHANTMENT_POSTFIX_ALREADY_FOUND;
                this.bH = new hbe[]{lft.Jo(this.fzA.esB.br())};
                return false;
            }
            if (this.a(this.fzB[n2], kna2, bl2)) {
                bl3 = true;
                continue;
            }
            this.dfUnlock(this.fzB[n2]);   // [enchanting window 2026-11-01] a group that failed half way: its locks back
            this.fzB[n2] = null;
        }
        if (!bl3) {
            return false;
        }
        n2 = 50;
        int n4 = this.fzB.length;
        for (n3 = 0; n3 < n4; ++n3) {
            if (this.fzB[n3] == null) continue;
            n2 += 50;
        }
        this.fzC = this.a(kna2, n2);
        if (this.fzC == null) {
            this.bG = SFChatConstants$ChatNotificationType.NOTIFICATION_CONSTRAINT_ENCHANTING_GOLD_NOT_FOUND;
            this.bH = new hbe[]{new r(n2)};
            return false;
        }
        return true;
    }

    /** [security pass 2 2026-11-01] null = every filled group (0 transmutation, 1 prefix, 2 postfix) is one the item type takes. */
    private String dfGroupNotAllowed() {
        if (this.fzA == null || this.fzA.esB == null || this.fzB == null) return null;
        int res = this.fzA.esB.br();
        SFEnchantmentConstants$EnchantmentType[] ok;
        try {
            ok = hwh.Bg(res);
        } catch (Throwable t) {
            return "no enchant groups known for resource " + res + " (" + t + ")";
        }
        SFEnchantmentConstants$EnchantmentType[] want = {SFEnchantmentConstants$EnchantmentType.TRANSMUTATION,
                SFEnchantmentConstants$EnchantmentType.PREFIX, SFEnchantmentConstants$EnchantmentType.POSTFIX};
        for (int i = 0; i < 3; i++) {
            if (this.fzB[i] == null || !this.fzB[i].alF()) continue;
            boolean allowed = false;
            for (SFEnchantmentConstants$EnchantmentType t : ok) if (t == want[i]) allowed = true;
            if (!allowed) return want[i] + " on " + lft.Jo(res) + " (resource " + res + ") of " + this.fzA.esB.getGUID() + ", allowed " + java.util.Arrays.toString(ok);
        }
        return null;
    }

    private iup a(kna kna2, int n2) {
        assert (kna2 != null);
        assert (n2 > 0);
        fec fec2 = this.ezX.aty().bWI().eR().rK().ccY();
        if (fec2 == null) {
            return null;
        }
        boolean bl2 = this.ezX.cdE();
        return fec2.a(lft.las, n2, SFInventoryConstants$ItemStateTypes.ITEM_DETACHED, bl2);
    }
}

