// override_ui (action bar step 6): cast types of a skill / spell slot, built only from the game's own requests.
//   Normal  - the game's way: the key readies the spell (kwk.m -> 12809), the player aims with the crosshair and clicks.
//             The bar outlines the readied slot (lto) - that is the "aim" indicator; the crosshair is the game's.
//   Quick   - key down readies it and presses the trigger as soon as it is ready; key up releases the trigger
//             (hold to aim / charge, let go to fire).
//   Auto    - key down readies it and fires it as soon as it is ready (trigger press + release).
//   Release - key down readies it; key up fires it (press + release once ready).
// "Ready" = the client's current skill is this slot's skill (kwk.bFC(), change event kwk.chw()); a skill that is already
// readied is not requested again (a second request could un-ready it). The trigger is the left-mouse action
// a_Trigger_Current_Item: the game-logic handler sends message 12803 (coa, pressed / released) to the player object
// (jhk.B); we send the same message through the GUI's pipe. A press that is never released is released after 3 s.
public final class DfUiCast {
    static final long TIMEOUT_NS = 3000L * 1000000L;
    static final long HOLD_NS = 15000L * 1000000L;      // Quick: the key may be held to aim / charge

    private static kwk player;
    private static gft skill;
    private static int col = -1, row = -1;
    private static int type = fic.CAST_NORMAL;
    private static boolean wantPress, wantRelease, pressed, keyUp;
    private static long since;
    private static boolean listening;
    private static final hcz ON_READY = new hcz() {
        public void w() {
            DfUiCast.advance();
        }
    };

    private DfUiCast() {
    }

    /** lxf.cv: a skill slot with a cast type other than Normal is about to fire. Returns true if it requested the skill itself. */
    static boolean press(kwk k, gft g, int castType, int c, int r) {
        listen(k);
        abort();
        player = k;
        skill = g;
        col = c;
        row = r;
        type = castType;
        pressed = false;
        keyUp = false;
        wantPress = castType == fic.CAST_QUICK || castType == fic.CAST_AUTO;
        wantRelease = castType == fic.CAST_AUTO;
        since = System.nanoTime();
        boolean ready = k.bFC() == g;
        if (!ready) {
            k.m(g);                                  // ready it (the hotbar's own request)
        }
        advance();
        return true;
    }

    /** lxf.dfReleased: the slot's key went up */
    static void release(int c, int r) {
        if (skill == null || c != col || r != row) return;
        keyUp = true;
        if (type == fic.CAST_QUICK) {
            wantRelease = true;
        } else if (type == fic.CAST_RELEASE) {
            wantPress = true;
            wantRelease = true;
        }
        advance();
    }

    /** the current skill changed, a key went up, or a frame passed */
    static void advance() {
        if (skill == null || player == null) return;
        boolean ready = player.bFC() == skill;
        if (ready && wantPress && !pressed) {
            trigger(true);
            pressed = true;
        }
        if (pressed && wantRelease) {
            trigger(false);
            done();
            return;
        }
        if (type == fic.CAST_RELEASE && keyUp && !ready && System.nanoTime() - since > TIMEOUT_NS) {
            done();
        }
    }

    /** frame poll (from the bar's slots): timeouts, never leave the trigger held */
    public static void poll() {
        if (skill == null) return;
        advance();
        long limit = type == fic.CAST_QUICK && !keyUp ? HOLD_NS : TIMEOUT_NS;
        if (skill != null && System.nanoTime() - since > limit) {
            abort();
        }
    }

    /** the slot whose skill is readied right now (for the bar's outline), or null */
    public static boolean isReadied(kwk k, lqj l) {
        return l instanceof gft && k != null && k.bFC() == l;
    }

    private static void abort() {
        if (pressed && skill != null) trigger(false);   // never leave the trigger held
        done();
    }

    private static void done() {
        skill = null;
        col = row = -1;
        pressed = wantPress = wantRelease = keyUp = false;
    }

    private static void listen(kwk k) {
        if (listening && player == k) return;
        try {
            k.chw().a(true, ON_READY);
            listening = true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiCast", "cannot watch the current skill: " + t);
        }
    }

    /** the left-mouse trigger, as the game-logic action handler sends it (jhk.B: 12803 to the player object) */
    static void trigger(boolean down) {
        try {
            kki pipe = amh.aHw.fq;
            coa m = (coa)pipe.kyT.bR(12803);
            m.dQW = down;
            m.hD(player.gQ);
            pipe.kyU.l(m);
        } catch (Throwable t) {
            dkh.c(4, "DfUiCast", "trigger request failed: " + t);
        }
    }
}
