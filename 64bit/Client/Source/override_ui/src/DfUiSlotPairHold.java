// override_ui (2026-10-23, owner: "the hotkey for pulling out the sword/shield should also be the same as my parry";
// Source/notes/actionbar_pairs_parry.md section 9): a weapon pair slot (fic.MODE_PAIR, option "Hold the key to parry",
// on by default) - TAP = weapon + off-hand out and drawn (DfUiWeaponChain.usePair); HOLD = the same, then parry while the
// key stays down, key up = parry drops. Always Hold semantics on the pair key, whatever the Parry Hold / Toggle setting
// (that setting is for the parry key itself).
// 2026-10-24 (tester's exact request): with the weapon and shield ALREADY out and drawn, every press of the pair key
// parries at once for as long as it is held (no re-equip, no sheathe, no tap delay); release = parry stops.
// Rules (weapons not out yet): the key counts as held after HOLD_MS (a tap never parries); parry starts only once the chain reports both out
// and drawn (the server's s_Parry needs WeaponMode Combat) - if the chain takes longer than HOLD_MS, right after it;
// releasing before that cancels it. A mouse click on the slot is press + release = a tap. Pure logic (times in ms),
// checked headless by Source/tools/ui_sim/PairParryCheck.java section 7; lxf drives it and queues the parry start /
// stop into DfUiBarParry (hold-press / hold-release), which jhk sends as the game's own 4617 / 4618.
public final class DfUiSlotPairHold {
    public static final long HOLD_MS = 250L;

    private static int col = -1, row = -1;
    private static long downAt;
    private static boolean ready, parrying;

    private DfUiSlotPairHold() {
    }

    /** the pair slot's key went down (lxf.cv) */
    public static synchronized void pressed(int c, int r, long nowMs, boolean alreadyOut) {
        col = c;
        row = r;
        downAt = alreadyOut ? nowMs - HOLD_MS : nowMs;   // already out and drawn: parry right away
        ready = alreadyOut;
        parrying = false;
    }

    /** the chain finished (both out and drawn, or nothing was needed) */
    public static synchronized void chainDone(int c, int r) {
        if (c == col && r == row) ready = true;
    }

    /** every frame: true = start the parry now (key still down, past HOLD_MS, both out) */
    public static synchronized boolean tick(long nowMs) {
        if (col < 0 || parrying || !ready) return false;
        if (nowMs - downAt >= HOLD_MS) {
            parrying = true;
            return true;
        }
        return false;
    }

    /** the key went up: true = a parry was started by this hold, stop it */
    public static synchronized boolean released(int c, int r) {
        if (col < 0 || c != col || r != row) return false;
        boolean p = parrying;
        col = row = -1;
        ready = parrying = false;
        return p;
    }

    public static synchronized boolean isParrying() {
        return parrying;
    }
}
