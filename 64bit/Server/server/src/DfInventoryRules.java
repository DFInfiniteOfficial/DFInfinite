/*
 * [inventory clear 2026-10-22, notes/inventory_clear_fix.md] SERVER-SIDE helper for the patched gxu (SFInventoryServer).
 *
 * The original gxu.kU(boolean) (/inventory_backpack_clear) and gxu.kV(boolean) (/inventory_clear, /gm_clearitems and - with
 * false - the corpse at death, blw()) skip every item for which lft.Km(type) is true: starting gear (r_Default ... weapons),
 * natural weapons / ammo, quest items, trade-route items, r_Clan Shard Active and the developer arrow r_Arrow AntiTank
 * (lft.kZY). A GM `/equip "r_Arrows:1000"` gives 1000 stacks of that developer arrow, which then can never be removed:
 * the clear commands skip them, the corpse does not take them, and they cannot be moved out of the backpack (exn).
 *
 * Source/tools/classpatch/PatchGxuClear.java rewrites the three lft.Km(I)Z calls in gxu.kU / gxu.kV into
 * DfInventoryRules.keep(type, <the method's boolean argument>). The argument is true only for the GM clear commands
 * (kna.a(wf) FO 1 / FO 2, beo.b(15) of gm_clearitems sends wf FO 2), false for the death path blw() = kV(false),
 * so the corpse keeps the original rule (non-lootable stays non-lootable) and only the GM clears also take the
 * developer-only items. -Ddfhost.gmClearDevItems=false restores the original behaviour without a redeploy of gxu.
 */
public final class DfInventoryRules {
    private static final boolean CLEAR_DEV_ITEMS = !"false".equalsIgnoreCase(System.getProperty("dfhost.gmClearDevItems", "true"));

    private DfInventoryRules() {
    }

    /** true = keep the item (the caller skips it). gmClear = the boolean argument of gxu.kU / gxu.kV. */
    public static boolean keep(int resourceType, boolean gmClear) {
        if (!lft.Km(resourceType)) {
            return false;
        }
        if (!gmClear || !CLEAR_DEV_ITEMS) {
            return true;
        }
        return !isDevItem(resourceType);
    }

    /** Developer / GM-only items a GM clear may remove although lft.Km protects them: r_Arrow AntiTank and below. */
    public static boolean isDevItem(int resourceType) {
        int antiTank = lft.kZY;
        if (antiTank <= 0 || resourceType <= 0) {
            return false;
        }
        return resourceType == antiTank || hsj.bvJ().isDescendant(resourceType, antiTank);
    }
}
