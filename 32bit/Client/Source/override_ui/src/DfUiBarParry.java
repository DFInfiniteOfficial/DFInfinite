// override_ui (2026-10-23, Source/notes/actionbar_pairs_parry.md): Parry Hold / Toggle (Action Bar Settings, Bar page).
//
// The game's parry is HOLD: a_Parry (default V) down -> jhk sends 4617 (skill request, s_Parry, config 12, the player as
// target, position); up -> 4618 (stop skill s_Parry). The server ends parry on its own too (e.g. stamina out: jzj ->
// atU().yS(s_Parry)); the client's copy of the skill (dll.aty().Gq(s_Parry), the player's SFSkillManager) follows.
//
// This class only decides WHEN jhk sends the game's own start / stop; jhk sends them exactly as before. Pure logic (no
// game types), checked headless by Source/tools/ui_sim/PairParryCheck.java.
//   Hold:   press -> START, release -> STOP (the game's behaviour, the default).
//   Toggle: press -> START if down, STOP if up; release -> nothing.
//   tick (every game-logic tick, toggle raised): dead or not in the normal state (knocked down, respawning, resting) ->
//   STOP and down; the client saw the skill active and now it is not (the game ended it: stamina, attack, sheathe...)
//   -> down, nothing sent; never active within CONFIRM_S although tracking works in this session (refused, e.g. no
//   weapon) -> down. So the next tap always raises parry. If the client never reports the skill active (tracking
//   unproven) the state is a plain flip.
// The action bar's parry slot (s_Parry on a slot) queues its press / release here (GUI side); jhk drains the queue on
// its own tick and treats them exactly like the key.
public final class DfUiBarParry {
    public static final int NONE = 0, START = 1, STOP = 2;
    public static final double CONFIRM_S = 1.0;

    private static boolean up;              // toggle: we raised parry and have not lowered it
    private static boolean seen;            // ...and the client has reported the skill active since
    private static double raisedAt;
    private static boolean upAuto;          // raised by a slot's AutoParry (RoA): kept up like Toggle, whatever the setting
    private static boolean tracking;        // the client reported s_Parry active at least once this session
    private static final java.util.LinkedList queue = new java.util.LinkedList();   // 1 press, 2 release, in order

    private DfUiBarParry() {
    }

    public static synchronized int press(boolean toggle, double now) {
        if (up && upAuto) {                 // the parry key while an AutoParry is up: lowers it (Toggle) / takes it over (Hold)
            up = false;
            upAuto = false;
            return toggle ? STOP : START;
        }
        if (!toggle) {
            up = false;
            return START;
        }
        if (up) {
            up = false;
            return STOP;
        }
        up = true;
        seen = false;
        raisedAt = now;
        return START;
    }

    public static synchronized int release(boolean toggle) {
        return toggle ? NONE : STOP;
    }

    /** every game-logic tick: alive, in the normal state, the client's s_Parry active */
    public static synchronized int tick(boolean toggle, double now, boolean alive, boolean normal, boolean active) {
        if (active) tracking = true;
        if (!up) return NONE;
        if (upAuto) toggle = true;          // an AutoParry stays up until the game ends it or the parry key lowers it
        if (!toggle) {                      // switched to Hold while raised: drop it like a release
            up = false;
            return STOP;
        }
        if (!alive || !normal) {
            up = false;
            return STOP;
        }
        if (active) {
            seen = true;
            return NONE;
        }
        if (seen) {                         // the game ended parry: forget it, the next tap raises it again
            up = false;
            return NONE;
        }
        if (tracking && now - raisedAt > CONFIRM_S) {   // never came up (refused)
            up = false;
            return NONE;
        }
        return NONE;
    }

    /** a slot's AutoParry (RoA): raise parry and keep it up; START if it was down, NONE if already up */
    public static synchronized int autoRaise(double now) {
        if (up) return NONE;
        up = true;
        upAuto = true;
        seen = false;
        raisedAt = now;
        return START;
    }

    public static synchronized boolean isUp() {
        return up;
    }

    /** a new character object (login / respawn): nothing raised */
    public static synchronized void reset() {
        up = false;
        upAuto = false;
        seen = false;
        queue.clear();
    }

    /** test hook: forget that tracking was proven */
    static synchronized void resetTracking() {
        tracking = false;
    }

    // ---- the action bar's parry slot (GUI side) -> jhk (game-logic side) ----

    public static synchronized void queuePress() {
        if (queue.size() < 32) queue.addLast(Integer.valueOf(1));
    }

    public static synchronized void queueRelease() {
        if (queue.size() < 32) queue.addLast(Integer.valueOf(2));
    }

    /** weapon pair held into a parry (DfUiSlotPairHold): always Hold semantics, whatever the Parry setting */
    public static synchronized void queueHoldPress() {
        if (queue.size() < 32) queue.addLast(Integer.valueOf(3));
    }

    public static synchronized void queueHoldRelease() {
        if (queue.size() < 32) queue.addLast(Integer.valueOf(4));
    }

    public static synchronized void queueAutoRaise() {
        if (queue.size() < 32) queue.addLast(Integer.valueOf(5));
    }

    /** next queued slot event in order: 1 press, 2 release, 3 hold-press, 4 hold-release (pair slots), 5 AutoParry, 0 none */
    public static synchronized int takeQueued() {
        return queue.isEmpty() ? 0 : ((Integer)queue.removeFirst()).intValue();
    }
}
