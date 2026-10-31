// override_ui (2026-10-24, the owner: "hold LMB and it makes its next swing / bow shot when it is ready - no machine-gunning";
// Source/notes/combat_fluidity.md section 9): hold the left mouse button to keep making the weapon's basic attack.
//
// The left mouse button is a_Trigger_Current_Item: jhk sends 12803 (coa, pressed / released) to the player, whose
// dll.a(coa) starts (press) or stops (release) the CURRENT skill through the client skill manager kcf.a(type, cgs/aow).
// That start is refused unless the skill is IDLE, enabled and not blocked (kcf.a: isEnabled, Gs, coi) - the very gate a
// click goes through. Hold-to-attack never bypasses it: while the button is held, jhk.dfHoldTick sends the SAME press
// (jhk.B, 12803) only at the moment that gate is open, i.e. at the first instant a perfect clicker's click would be
// accepted, and never more than one press per RETRY_MS. Melee (s_Swords ... Controller_Simple): press = swing, the
// release is ignored by the game, so a held button simply re-swings when the previous swing's attack timer has ended.
// Bow (s_Archery, SkillController_Charging, minimum charge 1.0, no auto fire): a press starts the draw; a release before
// full draw waits for full draw (AWAITING_CHARGINGTIMER_TIMEOUT) and then shoots - so the fastest clicker shoots exactly
// at full draw. Held, the draw reaches AWAITING_STOP_MESSAGE (full draw, waiting for the release) and we send the
// release then: the same moment (at most one frame later). Then the next draw starts when the bow is IDLE again.
// Only the weapons' basic attack skills (BASIC), only in game input (gze: DirectInput - no cursor, no text field), only
// alive / normal state / weapon drawn / not mounted, and only for the press that started it (a mode switch while held
// ends it: the release may never reach the action system). Options > Input "Hold to keep attacking" (default ON).
public final class DfHoldAttack {
    /** Options > Input "Hold to keep attacking" (DfAimEdit / DfUiLayout "HoldToAttack"); read by the game-logic side */
    public static volatile boolean on = true;
    public static final boolean DEF_ON = true;
    /** gze: the input router is in DirectInput (game mode: no cursor, no focused text field, window active) */
    static volatile boolean gameInput = true;
    /** gze: bumped on every acquisition-mode change; a hold belongs to the mode it was pressed in */
    static volatile int inputGen;
    /** at most one press / release from the hold per this many ms (a press that did not take is retried after it) */
    static final long RETRY_MS = 100L;

    static final int NONE = 0, PRESS = 1, RELEASE = 2;
    /** client skill names of the weapons' basic attacks (client/skill/*.xml SFSkillName); powers / spells are not here */
    static final String[] BASIC = {"s_Swords", "s_Greatswords", "s_Axes", "s_Greataxes", "s_Clubs and Maces",
            "s_Greatclubs", "s_Knives", "s_Polearms", "s_Sithras", "s_Archery"};

    private static boolean held;
    private static int heldGen;
    private static long lastSentMs = Long.MIN_VALUE / 2;

    private DfHoldAttack() {
    }

    /** gze: the router changed acquisition mode */
    static void inputMode(boolean direct) {
        inputGen++;
        gameInput = direct;
    }

    /** jhk: the left mouse button (a_Trigger_Current_Item) went down / up - the player's own press / release */
    static void button(boolean down, long nowMs) {
        held = down;
        heldGen = inputGen;
        if (down) lastSentMs = nowMs;   // the player's own press counts as the latest press
    }

    /** the button is held in the input mode it was pressed in */
    static boolean holding() {
        return held && heldGen == inputGen && gameInput;
    }

    static boolean isBasic(String skillName) {
        if (skillName == null) return false;
        for (int i = 0; i < BASIC.length; i++) if (BASIC[i].equals(skillName)) return true;
        return false;
    }

    /**
     * Pure decision. ready = alive, normal state, weapon drawn, not mounted. state = the current skill's client state
     * (SFActiveSkill$SkillStates name). gateOpen = the client skill manager would start it now (enabled, not blocked).
     */
    static int decide(boolean enabled, boolean holding, boolean basic, boolean ready, String state, boolean gateOpen,
            long nowMs, long lastMs) {
        if (!enabled || !holding || !basic || !ready || state == null) return NONE;
        if (nowMs - lastMs < RETRY_MS) return NONE;
        if ("AWAITING_STOP_MESSAGE".equals(state)) return RELEASE;   // bow at full draw, waiting for the release
        if ("IDLE".equals(state) && gateOpen) return PRESS;
        return NONE;                                                 // charging / swinging / post-attack: wait
    }

    /** jhk.doTick: what to send now (and remember it) */
    static int tick(boolean basic, boolean ready, String state, boolean gateOpen, long nowMs) {
        int d = decide(on, holding(), basic, ready, state, gateOpen, nowMs, lastSentMs);
        if (d != NONE) lastSentMs = nowMs;
        return d;
    }

    /** tests */
    static void reset() {
        held = false;
        heldGen = 0;
        inputGen = 0;
        gameInput = true;
        on = DEF_ON;
        lastSentMs = Long.MIN_VALUE / 2;
    }
}
