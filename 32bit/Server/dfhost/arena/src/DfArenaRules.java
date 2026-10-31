/*
 * [arena mode 2026-10-23, map lab notes, ARENA_MODE.md] Arena rules called from three bytecode-patched game classes
 * (arena/src/PatchArena.java, built from the ORIGINAL jar classes / the auto-ammo jua):
 *   gty.o() / gty.aLC() / gty.P() / gty.bjz()  (SFResourceConstraint: the reagent / arrow requirement of a skill)
 *       -> free(gty): true = the requirement counts as met and nothing is consumed
 *   jua.h(buk, Z)  (unsheatheInventoryItem: a bow needs an item in the ammunition slot)
 *       -> ammo(slotItem, jua): a stand-in "item" for an empty slot, so the bow can be drawn
 *   bib.Nk()  (findMissileResourceType: which missile flies, from the arrow item)
 *       -> missile(bib): r_Arrow_01 when nothing is in the slot
 * Each answers "original behaviour" unless the game mode switched the rule on for the owner (DfGameMode.ruleOn: free_reagents /
 * free_ammo; DfArena turns both on for the participants of the running match).
 * Only reagents / arrows / natural ammo (lft.Ku) are free; weapon requirements, mana and stamina are unchanged.
 */
public final class DfArenaRules {
    private DfArenaRules() {
    }

    public static volatile long freeUses = 0;
    private static final java.util.Map<String, Long> noted = new java.util.HashMap<String, Long>();

    /** one log line per player and rule every 30 s (the GL log shows the rules at work without flooding) */
    static void note(int m, int what, String text) {
        String k = m + ":" + what;
        long now = System.currentTimeMillis();
        Long t = noted.get(k);
        if (t != null && now - t < 30000) return;
        noted.put(k, now);
        DfArena.log("rules: M=" + m + " " + text);
    }
    private static int arrow01 = -2;

    static int ownerM(kcf mgr) {
        try {
            drx d = mgr == null ? null : mgr.bWI();
            if (!(d instanceof beo)) return -1;
            jis p = ((beo) d).Kw();
            return p == null ? -1 : p.getGUID().getObjectSpaceGUID();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static boolean free(gty c) {
        try {
            if (c == null || !lft.Ku(c.br())) return false;
            loa skill = c.ckV();
            int m = ownerM(skill.aty());
            // [game mode protocol 2026-10-24] the same switches the client was told about (DfGameMode "rule ...")
            if (skill == null || !DfGameMode.ruleOn(m, arrow(c.br()) ? "free_ammo" : "free_reagents")) return false;
            freeUses++;
            note(m, c.br(), "free " + hsj.bvJ().getName(c.br()) + " for " + skill.getName());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** an arrow / ammunition resource (r_Arrows, r_Arrow_01 ...) rather than a reagent: the free_ammo rule */
    static boolean arrow(int type) {
        try {
            String n = hsj.bvJ().getName(type);
            return n != null && n.toLowerCase().startsWith("r_arrow");
        } catch (Throwable t) {
            return false;
        }
    }

    private static java.lang.reflect.Field fU, fV;

    /**
     * Entry hook of gty.o() / aLC() / P() / bjz(): for a PLAYER's skill the game's own "free resource" flags (hFU = check
     * passes, hFV = nothing consumed; set by the game only for monsters, gty.bjx()) follow the arena rule on every call.
     * Monster skills are never touched. No branch is added to the patched methods (the flags do the work).
     */
    public static void prime(gty c) {
        try {
            loa skill = c.ckV();
            if (skill == null) return;
            kcf mgr = skill.aty();
            drx d = mgr == null ? null : mgr.bWI();
            if (!(d instanceof beo)) return;
            if (fU == null) {
                java.lang.reflect.Field u = gty.class.getDeclaredField("hFU"), v = gty.class.getDeclaredField("hFV");
                u.setAccessible(true);
                v.setAccessible(true);
                fV = v;
                fU = u;
            }
            boolean f = free(c);
            fU.setBoolean(c, f);
            fV.setBoolean(c, f);
        } catch (Throwable t) {
            // original behaviour
        }
    }

    public static Object ammo(Object slotItem, jua inv) {
        if (slotItem != null) return slotItem;
        try {
            czu owner = inv.fGQ;
            if (owner instanceof beo && ((beo) owner).Kw() != null && DfGameMode.ruleOn(((beo) owner).Kw().getGUID().getObjectSpaceGUID(), "free_ammo")) {
                freeUses++;
                note(((beo) owner).Kw().getGUID().getObjectSpaceGUID(), -1, "bow drawn with an empty ammunition slot");
                return inv;   // any non-null: the bow may be drawn with an empty ammunition slot
            }
        } catch (Throwable t) {
            // original rule
        }
        return null;
    }

    public static int missile(bib skill) {
        try {
            if (skill != null && DfGameMode.ruleOn(ownerM(skill.aty()), "free_ammo")) {
                if (arrow01 == -2) arrow01 = hsj.bvJ().getType("r_Arrow_01");
                note(ownerM(skill.aty()), -2, "missile r_Arrow_01 without an arrow item");
                return arrow01 > 0 ? arrow01 : -1;
            }
        } catch (Throwable t) {
            // original
        }
        return -1;
    }
}
