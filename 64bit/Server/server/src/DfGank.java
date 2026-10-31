/*
 * [gank timer 2026-10-22, notes/gank_mode.md] Server-side knobs of the knocked-down state ("gank mode", LifeMode 2).
 *
 * The game hard-codes both timers (decompiled Source/java_1048debug):
 *   duration  gdt.bci() = 120 s (gdt.bcj() = 15 s with /config_use_short_gankmode_timer or <UseShortGankModeTimer>);
 *             beo.KE() -> arw.C(d) -> hnd.D(d): after d seconds the downed player dies (corpse, loot, respawn).
 *   release   hnd.D(): hui = now + 30.0, sent in 11041 gmw; the client lets the downed player press the jump key
 *             ("die" choice, jhk.java:635) only after hui, then sends 11042 ary = the normal death.
 * Overrides: gdt (source, Source/server_host/src/gdt.java) asks durationSeconds(); hnd is not recompilable (a member
 * literally named "if"), so dfhost.tools.GankPatch rewrites the 4 bytes "ldc2_w 30.0; dadd" in hnd.D(D)V into
 * "dload_1; invokestatic DfGank.releaseAt(DD)D" (same stack effect) and writes classes/hnd.class.
 *
 * Properties (GameLogic host; stack.ps1 / linux/stack.sh pass them):
 *   dfhost.gank.seconds         knocked-down time before the automatic death (default 300 = time for a revive; game: 120)
 *   dfhost.gank.shortSeconds    the same with the short-timer switch on (default 15; game: 15)
 *   dfhost.gank.releaseSeconds  delay before the downed player may release (default 3; game: 30); clamped below the
 *                               duration so the release always comes before the automatic death
 * Installed in Source/server_host/classes only (never in a client override tree).
 */
public final class DfGank {
    public static final double SECONDS = dbl("dfhost.gank.seconds", 300.0, 1.0, 3600.0);
    public static final double SHORT_SECONDS = dbl("dfhost.gank.shortSeconds", 15.0, 1.0, 3600.0);
    public static final double RELEASE_SECONDS = dbl("dfhost.gank.releaseSeconds", 3.0, 0.0, 3600.0);
    private static boolean announced;
    public static int released, refused;

    private DfGank() {
    }

    /** gdt.bci() / gdt.bcj(): how long a downed player stays down */
    public static float durationSeconds(boolean shortTimer) {
        announce();
        return (float)(shortTimer ? SHORT_SECONDS : SECONDS);
    }

    /** hnd.D(d): game time at which the downed player may release (= hui of 11041 gmw); now + the release delay */
    public static double releaseAt(double now, double duration) {
        return now + releaseDelay(RELEASE_SECONDS, duration);
    }

    /** the release delay, clamped to (0, duration): > 0 (the client asserts hui > 0, the progress bar needs
     * TimeRequired >= TimeStart) and before the automatic death (the client drops the bar if TimeRequired > TimeEnd) */
    public static double releaseDelay(double wanted, double duration) {
        double d = wanted;
        if (duration > 0.0 && d > duration - 0.5) d = Math.max(duration * 0.5, duration - 0.5);
        if (d < 0.1) d = 0.1;
        return d;
    }

    /**
     * [gank 2, 2026-10-23] "!recall release" (DfRecall CODE_RELEASE, game thread): a knocked-down player dies now - the same
     * death as the game's own release 11042 (beo.KI: cancel the gank timer, EVENT_OBJECT_DYING -> corpse with the loot,
     * respawn choice). beo.KI does nothing while the gank timer's GUID (beo.aEO) is not known yet; then the plain
     * EVENT_OBJECT_DYING is raised (the timer, if it comes, finds the player no longer in gank mode).
     */
    public static String release(beo p) {
        try {
            bga s = p.iH();
            int mode = s == null || s.LI() == null ? -1 : s.LI().bBF();
            jis pso = p.Kw();
            if (mode != 2) {
                refused++;
                if (pso != null) pso.g(spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC,
                        new hbe[]{new lns("You are not knocked down - nothing to release.")});
                return "gank: release refused for " + p.getGUID() + " (LifeMode " + mode + ")";
            }
            boolean timer = field(p, "aEO") != null;
            if (timer) p.KI();
            if (s.LI().bBF() == 2) s.a(spenefett.gamelogic.framework.object.objectstate.SFObjectStateConstants$EventTypes.EVENT_OBJECT_DYING);
            released++;
            return "gank: released " + p.getGUID() + (timer ? " (beo.KI)" : " (no gank timer yet: EVENT_OBJECT_DYING)") + " -> LifeMode " + s.LI().bBF();
        } catch (Throwable t) {
            return "gank: release of " + p.getGUID() + " failed: " + t;
        }
    }

    static Object field(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try {
                java.lang.reflect.Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) {
                // next superclass
            }
        }
        return null;
    }

    private static void announce() {
        if (announced) return;
        announced = true;
        try {
            dkh.c(3, "DfGank", "gank mode: down " + SECONDS + " s (short timer " + SHORT_SECONDS + " s), release after "
                + RELEASE_SECONDS + " s (dfhost.gank.*)");
        } catch (Throwable t) {
            // logging only
        }
    }

    static double dbl(String key, double def, double min, double max) {
        String v = System.getProperty(key);
        if (v == null || v.trim().length() == 0) return def;
        try {
            double d = Double.parseDouble(v.trim());
            if (d != d || d < min || d > max) return def;
            return d;
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
