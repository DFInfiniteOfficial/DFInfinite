package dfhost.frontend;

/**
 * Translate freshly published hnd.D gank deadlines onto the receiver's connection clock.
 *
 * [audit3 W2-B 2026-10-27] The release delay is no longer a fixed 30 s. The GameLogic publishes
 * hui = TotalTime + releaseDelay (patched hnd.D -> DfGank.releaseAt: DfGank.releaseDelay(dfhost.gank.releaseSeconds, duration),
 * default 3 s; the original jar hnd.D: 30 s). The Frontend runs in another JVM, so it must be told the same value:
 *   -Ddfhost.gankTimers.releaseSeconds=N   (preferred; private_stack.ps1 passes the same number it gives the GL)
 *   -Ddfhost.gank.releaseSeconds=N         (fallback: the GL's own property name)
 *   absent                                 3.0 = DfGank.RELEASE_SECONDS default (the patched hnd.class is installed)
 * Use 30 only with the original jar hnd (no GankPatch hnd.class on the GL classpath).
 */
final class GankTimerClock {
    static final String PROPERTY = "dfhost.gankTimers.clientClock";
    static final String RELEASE_PROPERTY = "dfhost.gankTimers.releaseSeconds";
    static final String GL_RELEASE_PROPERTY = "dfhost.gank.releaseSeconds";
    static final double DEFAULT_RELEASE_SECONDS = 3.0;   // = DfGank.RELEASE_SECONDS default
    static final double RELEASE_DELAY = releaseSecondsFromProperties();
    static boolean enabled() { return Boolean.getBoolean(PROPERTY); }

    /** the configured release delay (same clamp range as DfGank: 0..3600) */
    static double releaseSecondsFromProperties() {
        String v = System.getProperty(RELEASE_PROPERTY);
        if (v == null || v.trim().length() == 0) v = System.getProperty(GL_RELEASE_PROPERTY);
        double d = DEFAULT_RELEASE_SECONDS;
        if (v != null && v.trim().length() > 0) {
            try { d = Double.parseDouble(v.trim()); } catch (NumberFormatException e) { d = DEFAULT_RELEASE_SECONDS; }
        }
        if (Double.isNaN(d) || d < 0.0) d = 0.0;
        if (d > 3600.0) d = 3600.0;
        return d;
    }

    /**
     * The delay the GL actually used (DfGank.releaseDelay(wanted, duration)): wanted, floored at 0.1 s, unless the knockdown
     * is so short that it was clamped below the automatic death. Only the gap expiry - release is known here:
     * unclamped => gap = duration - delay >= 0.5; clamped => delay = duration / 2 = gap (duration <= 1 s).
     */
    static double publishedDelay(double wanted, double gap) {
        double d = wanted < 0.1 ? 0.1 : wanted;
        if (gap < 0.5) d = Math.max(gap, 0.1);
        return d;
    }

    static double[] map(double expiry, double release, double clientNow) { return map(expiry, release, clientNow, RELEASE_DELAY); }

    static double[] map(double expiry, double release, double clientNow, double releaseSeconds) {
        if (!finite(expiry) || !finite(release) || !finite(clientNow) || !finite(releaseSeconds)
                || expiry <= 0 || release <= 0 || clientNow < 0) return null;
        double delay = publishedDelay(releaseSeconds, expiry - release);
        double publishedAt = release - delay;
        double duration = expiry - publishedAt;
        // hnd.D publishes hui = GL.TotalTime + delay with TotalTime >= 0, so a fresh publication always has
        // publishedAt >= 0. A smaller hui did not come from that rule (inactive/foreign value) and is forwarded untouched.
        if (publishedAt < 0 || duration <= 0 || expiry <= release) return null;
        return new double[] {clientNow + duration, clientNow + delay};
    }
    private static boolean finite(double value) { return !Double.isNaN(value) && !Double.isInfinite(value); }
}
