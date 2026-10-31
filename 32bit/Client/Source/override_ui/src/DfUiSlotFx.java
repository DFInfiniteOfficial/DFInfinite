// override_ui (action bar step 1): what happens when a hotbar slot fires. The model's one firing point is lxf.cv(col,
// row) (keys 1..0, per-slot binds, clicks and the row wheel all end there, java_1048debug/lxf.java); our lxf calls
// fired() right after it hands the skill / item to kwk.m. The slot buttons (lto) read the time each frame and draw a
// short accent flash; fired() also plays the click.
//
// Sound: GUI sounds are switched off in this client build (grc.b(lex) -> bji.a(lex), whose body is empty), so the
// click uses the path the chat window uses for its private-message sound (em.z): an esw object registered on the
// shared message delegator (hw, like em's) sends message 13057 (play special effect) with the effect type of
// "se_pe_hitsound_implementation" (specialeffects.xml type 322, "EffectClass Single2D Audio": the 0.22 s
// df_playermisc_hitsound.wav tick; the game's own hit sound is off by default, so the tick reads as "slot fired").
// Any failure (no delegator yet, unknown effect) switches the sound off for the session, never the slot.
public final class DfUiSlotFx {
    public static final String CLICK_EFFECT = "se_pe_hitsound_implementation";
    public static final double FLASH_SECONDS = 0.22;
    private static final long CLICK_GAP_NS = 70L * 1000000L;

    private static final long[] FIRED = new long[100];
    private static boolean soundOn = true;
    private static boolean soundBroken = false;
    private static long lastClick = 0L;
    private static hw sender;
    private static int effectType = 0;

    private DfUiSlotFx() {
    }

    /** lxf.cv: slot (col = set, row = slot) fired */
    public static void fired(int col, int row) {
        if (col >= 0 && col < 10 && row >= 0 && row < 10) {
            FIRED[col * 10 + row] = System.nanoTime();
        }
        click();
    }

    /** seconds since that slot last fired (large if never) */
    public static double age(int col, int row) {
        if (col < 0 || col >= 10 || row < 0 || row >= 10) return 1.0e9;
        long t = FIRED[col * 10 + row];
        if (t == 0L) return 1.0e9;
        return (System.nanoTime() - t) / 1.0e9;
    }

    public static boolean isSoundOn() {
        return soundOn;
    }

    public static void setSoundOn(boolean on) {
        soundOn = on;
    }

    private static void click() {
        if (!soundOn || soundBroken) return;
        long now = System.nanoTime();
        if (now - lastClick < CLICK_GAP_NS) return;
        lastClick = now;
        try {
            if (effectType <= 0) {
                effectType = lut.Q(CLICK_EFFECT);
                if (effectType <= 0) {
                    soundBroken = true;
                    dkh.c(4, "DfUiSlotFx", "click effect " + CLICK_EFFECT + " not found; hotbar click sound off");
                    return;
                }
            }
            if (sender == null) {
                hw h = new hw(null);
                h.fA();
                sender = h;
            }
            gmp m = (gmp)sender.getMessageDelegator().a(13057, sender.getGUID(), bvd.cZb);
            m.SpecialEffectType = effectType;
            m.SourceObjectGUID = null;
            m.TargetObjectGUID = null;
            m.TargetPosition = spenefett.util.SFVector3.ZERO;
            sender.getMessageDelegator().w(m);
        } catch (Throwable t) {
            soundBroken = true;
            dkh.c(4, "DfUiSlotFx", "hotbar click sound off: " + t);
        }
    }
}
