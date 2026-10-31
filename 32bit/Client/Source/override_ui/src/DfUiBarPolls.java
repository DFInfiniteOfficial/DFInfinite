import spenefett.util.SFGameTime;

// override_ui (audit3 L2-05, 2026-10-27): the three global action-bar polls (weapon chain timeouts / draw fallback, cast
// types, auto tool) run once per game tick from jhk.doTick (the player's action handler, next to dfParryTick /
// dfHoldTick) instead of once per non-empty hotbar slot from lto.tick. Before, with the hotbar window hidden or every
// visible slot empty, nothing polled: F at a resource node was taken over by DfUiAutoTool.want() and then never ran
// (swallowed), and a cast / weapon chain started by a per-slot bind never timed out.
// alive() lets DfUiAutoTool.want() hand F back to the game's own code when no poll has run lately (no ticker).
public final class DfUiBarPolls {
    static final long ALIVE_NS = 1000L * 1000000L;
    private static volatile long lastNs;
    private static int lastTick = Integer.MIN_VALUE;

    private DfUiBarPolls() {
    }

    /** jhk.doTick; a second call in the same game tick (another handler instance) is ignored */
    public static void tick(SFGameTime t) {
        if (t != null) {
            if (t.TickCount == lastTick) return;
            lastTick = t.TickCount;
        }
        lastNs = System.nanoTime();
        try {
            DfUiWeaponChain.poll();
        } catch (Throwable e) {
            dkh.c(4, "DfUiBarPolls", "weapon chain: " + e);
        }
        try {
            DfUiCast.poll();
        } catch (Throwable e) {
            dkh.c(4, "DfUiBarPolls", "cast: " + e);
        }
        DfUiAutoTool.poll();                    // catches its own errors
    }

    /** true when the polls ran within the last second (a ticker is alive) */
    public static boolean alive() {
        long l = lastNs;
        return l != 0L && System.nanoTime() - l < ALIVE_NS;
    }
}
