// [arena mode 2026-10-23, ARENA_MODE.md (old map lab, not in the workspace)] Client half of the arena rule "no reagents, no arrows in the match".
// The game checks a skill's resource constraint (gty = SFResourceConstraint) on the client too and never sends the cast when
// it fails. The gty.class of this override folder (bytecode-patched by Source/server_host/arena/src/PatchArena.java "client", run
// by Source/tools/build_ui.sh after every build) calls prime(this) at the entry of o() / aLC() / P() / bjz(): while
// DfUiArena.in, the game's own "free resource" flags (hFU, hFV) are set for reagents / arrows / natural ammo (lft.Ku), so
// the check passes and the client does not take the item away. Weapon requirements, mana and stamina are untouched.
// The server is the authority (DfArenaRules does the same there, only for real participants).
// [game mode protocol v1, 2026-10-24] Driven by the generic rules a server announces (DfUiMode: "rule free_reagents on|off|zone:<id>",
// "rule free_ammo ..."); still inert on a server that announced no mode and never sent an [arena] line.
public final class DfUiArenaRules {
    private DfUiArenaRules() {
    }

    private static java.lang.reflect.Field fU, fV;
    private static boolean broken = false;

    public static void prime(gty c) {
        if (broken || c == null || (!DfUiArena.seen && !DfUiMode.active)) return;   // no game mode announced (main server): the game's own rule, untouched
        try {
            if (fU == null) {
                java.lang.reflect.Field u = gty.class.getDeclaredField("hFU"), v = gty.class.getDeclaredField("hFV");
                u.setAccessible(true);
                v.setAccessible(true);
                fV = v;
                fU = u;
            }
            int rt = c.br();
            boolean free = false;
            if (lft.Ku(rt)) {
                // game_mode_protocol.md 3: rule free_reagents (lft.Kv = a reagent) / free_ammo (arrows, natural ammo);
                // the legacy "[arena] in" line (servers before protocol v1) lifts both
                boolean ammo = !lft.Kv(rt);
                free = DfUiArena.in || DfUiMode.ruleOnHere(ammo ? "free_ammo" : "free_reagents");
            }
            boolean f = free;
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
