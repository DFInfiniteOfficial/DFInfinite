// [arena mode 2026-10-23, map lab ARENA_MODE.md] Client half of the arena rule "no reagents, no arrows in the match".
// The game checks a skill's resource constraint (gty = SFResourceConstraint) on the client too and never sends the cast when
// it fails. The lab's gty.class (bytecode-patched by the map lab's server\patch\PatchArena.java "client", installed into this
// override folder by tools/ui/build_arena_ui.sh) calls prime(this) at the entry of o() / aLC() / P() / bjz(): while
// DfUiArena.in, the game's own "free resource" flags (hFU, hFV) are set for reagents / arrows / natural ammo (lft.Ku), so
// the check passes and the client does not take the item away. Weapon requirements, mana and stamina are untouched.
// The server is the authority (DfArenaRules does the same there, only for real participants).
public final class DfUiArenaRules {
    private DfUiArenaRules() {
    }

    private static java.lang.reflect.Field fU, fV;
    private static boolean broken = false;

    public static void prime(gty c) {
        if (broken || c == null) return;
        try {
            if (fU == null) {
                java.lang.reflect.Field u = gty.class.getDeclaredField("hFU"), v = gty.class.getDeclaredField("hFV");
                u.setAccessible(true);
                v.setAccessible(true);
                fV = v;
                fU = u;
            }
            boolean f = DfUiArena.in && lft.Ku(c.br());
            if (f) {
                fU.setBoolean(c, true);
                fV.setBoolean(c, true);
            } else if (fU.getBoolean(c) && lft.Ku(c.br()) && !monsterFlag(c)) {
                fU.setBoolean(c, false);   // the match is over: the normal rule again
                fV.setBoolean(c, false);
            }
        } catch (Throwable t) {
            broken = true;
        }
    }

    /** the client never runs monster skills; kept so a flag the game itself set is not cleared by mistake */
    static boolean monsterFlag(gty c) {
        return false;
    }
}
