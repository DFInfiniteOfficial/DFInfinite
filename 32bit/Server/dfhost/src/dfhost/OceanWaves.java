package dfhost;

/**
 * [modern ocean 2026-10-28, Research\Reports64\MODERN_OCEAN_2026-10-28.md] The server side of the modern ocean: the
 * setting, and the DF Ocean Wave Set v1 formula (the SAME formula as the 64-bit client's native physics / DX11 water
 * (rebuild64\dx11_dev\src\ocean_wave.hpp) and the Unity mirror player (DFOceanWaves.cs)). The server is authoritative: it
 * decides the mode, the seed, the amplitude scale and the UTC wave clock; every client computes the same surface from them.
 *
 * Setting (operator): -Ddfhost.ocean=normal|modern (default normal = today's flat water, nothing changes anywhere), plus
 * -Ddfhost.ocean.seed (u32, default 20261028), -Ddfhost.ocean.scale (0..4, default 1 = ~1.2 m significant waves; 2.5 = storm),
 * or the properties file -Ddfhost.ocean.file (default <dfhost.home>/data/ocean.properties; keys ocean=, seed=, scale=), re-read
 * every 10 s by DfOcean.tick (the file wins over the -D values which win over the defaults). The mode is meant to be fixed for a
 * server run: a 32-bit client already connected keeps flat water when the file flips to modern (it would have been refused at
 * login), the 64-bit clients re-ask every 60 s and follow.
 *
 * Formula (own code; Gerstner / trochoidal waves are textbook): 16 components from an xorshift32 stream seeded by `seed`:
 *   L0 = 6 * 15^(i/15) * (1 + 0.15 (u - 0.5)); omega = round(sqrt(g 2pi / L0) * 86400 / 2pi) * 2pi / 86400 (g 9.81; the field
 *   loops exactly once per UTC day); k = omega^2 / g; direction a = a0 + (u - 0.5) 70 deg (a0 = 360 u0); A = scale * 0.005 *
 *   L^0.85 * (0.75 + 0.5 u); chop 0.6 A; phase 2pi u. theta = k (D . P) + phase - omega t (omega t reduced mod 2pi in double);
 *   surface: y = sum A cos theta, horizontal displacement -sum chop D sin theta; the height in the column (x, z) uses 3
 *   fixed-point iterations. Wave time t = (utcMillis mod 86400000) / 1000. Only where the flat liquid level is the sea
 *   (SEA_LEVEL +- SEA_TOLERANCE): lakes, rivers, moats keep their flat surface.
 * Generation runs in double (Math.pow / sqrt / cos / sin) so the omega rounding never differs between ports; the per-sample sums
 * run in float like the C++ / C# / HLSL ports (differences ~1e-6 m).
 */
public final class OceanWaves {
    private OceanWaves() {
    }

    public static final int COMPONENTS = 16;
    public static final float SEA_LEVEL = 214.8376f;
    public static final float SEA_TOLERANCE = 0.75f;
    public static final double DAY_SECONDS = 86400.0;
    public static final double TWO_PI = 6.283185307179586;

    // ---- [storm swells 2026-10-28, reports\STORM_RAIN_UNDERWATER_2026-10-28.md] SEA STATE: the server decides the weather at sea
    // (storm intensity 0..1) and the wave scale follows it with a smoothstep ramp between quanta of 1/256 over `ramp` seconds,
    // stamped in server UTC: "[ocean] ... ramp=<r0 ms>,<r1 ms>,<q0>,<q1> storm=<i0 %>,<i1 %>". Every side evaluates rampQuantum at
    // the same UTC (ocean_wave.hpp rampQuantum) and builds the set with scale = q / 256, so heights stay identical during a ramp.
    //   scale       = the CALM scale (as before: the only scale when weather=calm)
    //   stormScale  = the scale in a full storm (default 3, 0..4; never below scale)
    //   ramp        = seconds of a change (default 45, 5..600)
    //   weather     = calm (default) | rain | storm | auto | <0..1>   (auto = the server's own sea weather: one draw per `cycle`
    //                 minutes (default 40) from the seed - half calm, a quarter rain, a quarter storm)
    // GM: "!ocean weather calm|rain|storm|auto|<0..1>" overrides the file until "!ocean weather file" (or the file's weather= changes).
    public static final int QUANTA = 256;
    private static float stormScale = 3f;
    private static int rampSeconds = 45;
    private static String weatherFile = "calm";
    private static String weatherOverride = null;
    private static int cycleMinutes = 40;
    private static int rq0 = QUANTA, rq1 = QUANTA, ri0 = 0, ri1 = 0;   // the current ramp (quanta, storm percent)
    private static long rr0 = 0, rr1 = 0;                               // its server UTC window (ms); r0 == r1 = constant
    private static volatile int targetQ = -1;
    private static int targetI = -1;
    private static volatile Runnable onChange;

    public static int rampQuantum(int q0, int q1, long r0, long r1, long utc) {
        if (q0 == q1 || r1 <= r0 || utc >= r1) return q1;
        if (utc <= r0) return q0;
        double p = (double) (utc - r0) / (double) (r1 - r0);
        double e = p * p * (3.0 - 2.0 * p);
        return q0 + (int) Math.floor((double) (q1 - q0) * e + 0.5);
    }

    public static synchronized int quantumAt(long utc) { return targetQ < 0 ? Math.round(scale * QUANTA) : rampQuantum(rq0, rq1, rr0, rr1, utc); }
    public static synchronized float stormAt(long utc) { return targetQ < 0 ? 0f : rampQuantum(ri0, ri1, rr0, rr1, utc) / 100f; }
    public static float scaleNow() { return quantumAt(System.currentTimeMillis()) / (float) QUANTA; }
    public static synchronized String weather() { return weatherOverride != null ? weatherOverride + " (GM)" : weatherFile; }
    public static void onChange(Runnable r) { onChange = r; }

    /** storm intensity 0..1 the weather setting asks for at utc (auto: the seeded cycle) */
    static float weatherTarget(String w, long utc) {
        if (w == null) return 0f;
        if (w.equals("calm") || w.equals("clear") || w.equals("off")) return 0f;
        if (w.equals("rain")) return 0.35f;
        if (w.equals("storm")) return 1f;
        if (w.equals("auto")) {
            long n = utc / (cycleMinutes * 60000L);   // utc > 0
            Rng r = new Rng(seed ^ (int) (n * 0x9E3779B1L) ^ (int) (n >>> 32));
            r.next();
            float u = r.next();
            return u < 0.5f ? 0f : u < 0.75f ? 0.35f : 1f;
        }
        try { float f = Float.parseFloat(w); return f >= 0f && f <= 1f ? f : 0f; } catch (NumberFormatException e) { return 0f; }
    }

    /** Every second (DfOcean.tick) and after a setting change: a new target starts a new ramp from the value now. true = changed. */
    public static boolean updateSeaState() {
        synchronized (OceanWaves.class) {
            long now = System.currentTimeMillis();
            float i = weatherTarget(weatherOverride != null ? weatherOverride : weatherFile, now);
            float sc = scale + (Math.max(stormScale, scale) - scale) * i;
            int tq = Math.max(0, Math.min(4 * QUANTA, Math.round(sc * QUANTA))), ti = Math.round(i * 100f);
            if (tq == targetQ && ti == targetI) return false;
            boolean first = targetQ < 0;
            if (first) { rq0 = rq1 = tq; ri0 = ri1 = ti; rr0 = rr1 = 0; }
            else {
                int qn = rampQuantum(rq0, rq1, rr0, rr1, now), in = rampQuantum(ri0, ri1, rr0, rr1, now);
                rq0 = qn; rq1 = tq; ri0 = in; ri1 = ti;
                rr0 = now + 2000L; rr1 = rr0 + rampSeconds * 1000L;   // 2 s lead: the push reaches the clients before the ramp moves
            }
            targetQ = tq; targetI = ti;
            HostBridge.hostLog("ocean: sea state " + weather() + " -> storm " + ti + "% scale " + String.format(java.util.Locale.ROOT, "%.3f", tq / (float) QUANTA)
                    + (first ? " (start)" : " (ramp " + rq0 + "->" + rq1 + "/256, storm " + ri0 + "->" + ri1 + "%, " + rampSeconds + " s from utc " + rr0 + ")"));
        }
        Runnable r = onChange;
        if (r != null && modern) { try { r.run(); } catch (Throwable e) { HostBridge.hostLog("ocean: push failed: " + e); } }
        return true;
    }

    /** GM: null / "file" = back to the file's weather. false = not a weather word / value. */
    public static boolean setWeatherOverride(String w) {
        synchronized (OceanWaves.class) {
            if (w == null || w.equalsIgnoreCase("file")) weatherOverride = null;
            else {
                String v = w.trim().toLowerCase(java.util.Locale.ROOT);
                if (!(v.equals("calm") || v.equals("rain") || v.equals("storm") || v.equals("auto"))) {
                    try { float f = Float.parseFloat(v); if (!(f >= 0f && f <= 1f)) return false; } catch (NumberFormatException e) { return false; }
                }
                weatherOverride = v;
            }
        }
        updateSeaState();
        return true;
    }

    // ---- setting
    private static volatile boolean modern = false;
    private static volatile int seed = 20261028;
    private static volatile float scale = 1f;
    private static volatile WaveSet set;
    private static final java.io.File FILE = new java.io.File(System.getProperty("dfhost.ocean.file", Home.path("data/ocean.properties")));
    private static long fileStamp = -2;
    private static boolean logged = false;

    static {
        readConfig();
    }

    public static boolean modern() { return modern; }
    public static int seed() { return seed; }
    public static float scale() { return scale; }   // the CALM scale of the setting; the scale now = scaleNow()
    public static String mode() { return modern ? "modern" : "normal"; }
    public static java.io.File file() { return FILE; }

    /** The current machine line for the clients: "[ocean] mode=modern seed=<u32> scale=<f> utc=<server utc ms>". */
    public static String line() {
        if (!modern) return "mode=normal";
        long now = System.currentTimeMillis();
        synchronized (OceanWaves.class) {
            if (targetQ < 0) return "mode=modern seed=" + (seed & 0xFFFFFFFFL) + " scale=" + String.format(java.util.Locale.ROOT, "%.3f", scale) + " utc=" + now;
            int q = rampQuantum(rq0, rq1, rr0, rr1, now);
            return "mode=modern seed=" + (seed & 0xFFFFFFFFL) + " scale=" + String.format(java.util.Locale.ROOT, "%.8f", q / (double) QUANTA) + " utc=" + now
                    + " ramp=" + rr0 + "," + rr1 + "," + rq0 + "," + rq1 + " storm=" + ri0 + "," + ri1;
        }
    }

    /** Re-reads the properties file when it changed (and the -D values on the first call). Returns true when something changed. */
    public static synchronized boolean readConfig() {
        try {
            long st = FILE.isFile() ? FILE.lastModified() : 0;
            if (st == fileStamp) return false;
            fileStamp = st;
            java.util.Properties p = new java.util.Properties();
            if (st != 0) {
                java.io.FileInputStream in = new java.io.FileInputStream(FILE);
                try { p.load(in); } finally { in.close(); }
            }
            String m = p.getProperty("ocean", System.getProperty("dfhost.ocean", "normal")).trim().toLowerCase(java.util.Locale.ROOT);
            long sd;
            try { sd = Long.parseLong(p.getProperty("seed", System.getProperty("dfhost.ocean.seed", "20261028")).trim()); } catch (NumberFormatException e) { sd = 20261028L; }
            float sc;
            try { sc = Float.parseFloat(p.getProperty("scale", System.getProperty("dfhost.ocean.scale", "1")).trim()); } catch (NumberFormatException e) { sc = 1f; }
            if (!(sc >= 0f && sc <= 4f)) sc = 1f;
            float ss;
            try { ss = Float.parseFloat(p.getProperty("stormScale", System.getProperty("dfhost.ocean.stormScale", "3")).trim()); } catch (NumberFormatException e) { ss = 3f; }
            if (!(ss >= 0f && ss <= 4f)) ss = 3f;
            int rs;
            try { rs = Integer.parseInt(p.getProperty("ramp", System.getProperty("dfhost.ocean.ramp", "45")).trim()); } catch (NumberFormatException e) { rs = 45; }
            rs = Math.max(5, Math.min(600, rs));
            int cy;
            try { cy = Integer.parseInt(p.getProperty("cycle", System.getProperty("dfhost.ocean.cycle", "40")).trim()); } catch (NumberFormatException e) { cy = 40; }
            cy = Math.max(2, Math.min(1440, cy));
            String wf = p.getProperty("weather", System.getProperty("dfhost.ocean.weather", "calm")).trim().toLowerCase(java.util.Locale.ROOT);
            if (!wf.equals(weatherFile)) weatherOverride = null;   // the operator changed the file: it wins again
            weatherFile = wf; stormScale = ss; rampSeconds = rs; cycleMinutes = cy;
            boolean mod = m.equals("modern");
            boolean changed = mod != modern || (int) sd != seed || sc != scale || set == null;
            modern = mod; seed = (int) sd; scale = sc;
            if (changed) { set = make(seed, scale); targetQ = -1; }   // a new seed / calm scale: the sea state starts again (no ramp)
            if (changed || !logged) {
                logged = true;
                HostBridge.hostLog("ocean: " + mode() + (mod ? " seed=" + (seed & 0xFFFFFFFFL) + " scale=" + sc + " (amplitude sum " + String.format(java.util.Locale.ROOT, "%.2f", set.amplitudeSum()) + " m) weather=" + wf + " stormScale=" + ss + " ramp=" + rs + " s cycle=" + cy + " min" : "")
                        + " from " + FILE.getAbsolutePath() + (st == 0 ? " (missing: -Ddfhost.ocean* / defaults)" : ""));
            }
            return changed;
        } catch (Throwable e) {
            HostBridge.hostLog("ocean: config read failed: " + e);
            return false;
        }
    }

    // ---- the formula
    public static final class Component {
        public float kdx, kdz, amp, chop, phase, omega, dx, dz, k;
        public double omegaD;   // the exact grid omega (phases)
    }

    public static final class WaveSet {
        public final Component[] c = new Component[COMPONENTS];
        public final int seed;
        public final float scale;
        WaveSet(int seed, float scale) { this.seed = seed; this.scale = scale; }
        public float amplitudeSum() { float s = 0; for (int i = 0; i < COMPONENTS; i++) s += c[i].amp; return s; }
    }

    /** xorshift32 as in ocean_wave.hpp Rng: [0,1) with 24 bits. */
    static final class Rng {
        int x;
        Rng(int seed) { x = seed ^ 0x9E3779B9; if (x == 0) x = 1; }
        float next() { x ^= x << 13; x ^= x >>> 17; x ^= x << 5; return (float) (x & 0xFFFFFF) / 16777216f; }
    }

    public static WaveSet make(int seed, float scale) {
        WaveSet s = new WaveSet(seed, scale);
        Rng r = new Rng(seed);
        float a0 = 360f * r.next();
        for (int i = 0; i < COMPONENTS; i++) {
            double u1 = r.next(), u2 = r.next(), u3 = r.next(), u4 = r.next();
            double L0 = 6.0 * Math.pow(15.0, i / 15.0) * (1.0 + 0.15 * (u1 - 0.5));
            double wRaw = Math.sqrt(9.81 * TWO_PI / L0);
            double w = Math.floor(wRaw * DAY_SECONDS / TWO_PI + 0.5) * TWO_PI / DAY_SECONDS;
            double kd = w * w / 9.81;
            double L = TWO_PI / kd;
            double a = ((double) a0 + (u2 - 0.5) * 70.0) * (3.141592653589793 / 180.0);
            Component c = new Component();
            c.omega = (float) w; c.omegaD = w; c.k = (float) kd;
            c.dx = (float) Math.cos(a); c.dz = (float) Math.sin(a);
            c.kdx = (float) (kd * (double) c.dx); c.kdz = (float) (kd * (double) c.dz);
            c.amp = (float) ((double) scale * 0.005 * Math.pow(L, 0.85) * (0.75 + 0.5 * u3));
            c.chop = 0.6f * c.amp;
            c.phase = (float) (TWO_PI * u4);
            s.c[i] = c;
        }
        return s;
    }

    public static double waveTime(long utcMillis) {
        long day = 86400000L; long m = utcMillis % day; if (m < 0) m += day; return m / 1000.0;
    }

    /** phase0_i = phase_i - (omega_i t mod 2pi), in double, as floats. */
    public static float[] phasesAt(WaveSet s, double t) {
        float[] p = new float[COMPONENTS];
        for (int i = 0; i < COMPONENTS; i++) {
            Component c = s.c[i];
            double wt = (c.omegaD * t) % TWO_PI;
            float v = (float) (c.phase - wt);
            if (v < 0) v += (float) TWO_PI;
            p[i] = v;
        }
        return p;
    }

    /** displacement {dx, dy, dz} of the surface point that started at (x, z) */
    public static float[] displace(WaveSet s, float[] ph, float x, float z) {
        float dx = 0, dy = 0, dz = 0;
        for (int i = 0; i < COMPONENTS; i++) {
            Component c = s.c[i];
            float th = c.kdx * x + c.kdz * z + ph[i];
            float sn = (float) Math.sin(th), cs = (float) Math.cos(th);
            dy += c.amp * cs; dx -= c.chop * c.dx * sn; dz -= c.chop * c.dz * sn;
        }
        return new float[] {dx, dy, dz};
    }

    /** Height of the displaced surface above the flat sea in the column (x, z): 3 fixed-point iterations. */
    public static float heightAt(WaveSet s, float[] ph, float x, float z) {
        float px = x, pz = z; float[] d = null;
        for (int it = 0; it < 3; it++) { d = displace(s, ph, px, pz); px = x - d[0]; pz = z - d[2]; }
        d = displace(s, ph, px, pz);
        return d[1];
    }

    public static float heightAt(WaveSet s, double t, float x, float z) { return heightAt(s, phasesAt(s, t), x, z); }

    /** The set of the sea state at utc (rebuilt when the ramp's quantum changed). */
    public static WaveSet setAt(long utc) {
        WaveSet s = set;
        if (s == null || targetQ < 0) return s;   // before the first sea-state update: the set of the setting, exactly as before
        float sc = quantumAt(utc) / (float) QUANTA;
        if (s.scale == sc) return s;
        synchronized (OceanWaves.class) {
            s = set;
            if (s != null && s.scale != sc) { s = make(seed, sc); set = s; }
            return s;
        }
    }

    /** Wave height now (m) at (x, z) on a modern server; 0 on a normal one. */
    public static float height(float x, float z) {
        WaveSet s = setAt(System.currentTimeMillis());
        if (!modern || s == null) return 0f;
        return heightAt(s, waveTime(System.currentTimeMillis()), x, z);
    }

    /** {dy/dx, dy/dz} of the height field now (central differences, 1 m). */
    public static float[] slope(float x, float z) {
        WaveSet s = setAt(System.currentTimeMillis());
        if (!modern || s == null) return new float[] {0f, 0f};
        float[] ph = phasesAt(s, waveTime(System.currentTimeMillis()));
        return new float[] {(heightAt(s, ph, x + 0.5f, z) - heightAt(s, ph, x - 0.5f, z)), (heightAt(s, ph, x, z + 0.5f) - heightAt(s, ph, x, z - 0.5f))};
    }

    public static boolean isSeaSurface(float flatY) { return Math.abs(flatY - SEA_LEVEL) <= SEA_TOLERANCE; }

    /** The real surface for a flat liquid level: flat + wave when that level is the sea (modern), else flat. */
    public static float surfaceFor(float flatY, float x, float z) {
        if (!modern || !isSeaSurface(flatY)) return flatY;
        return flatY + height(x, z);
    }

    public static WaveSet current() { return setAt(System.currentTimeMillis()); }

    /** Reference vectors (compare with the C++ dfocean_wave_tests / C# output): java -cp classes dfhost.OceanWaves */
    public static void main(String[] args) {
        WaveSet a = make(12345, 1f);
        System.out.println("REF seed=12345 scale=1");
        long[] refUtc = {1761609600000L, 1761650000123L, 1761695999999L};
        float[][] pts = {{0, 0}, {1000, -500}, {-2500.5f, 12000.25f}, {123.4f, 567.8f}, {9999, 9999}};
        for (long u : refUtc) {
            float[] ph = phasesAt(a, waveTime(u));
            for (float[] p : pts) System.out.println(String.format(java.util.Locale.ROOT, "REF %d %.3f %.3f %.5f", u, p[0], p[1], heightAt(a, ph, p[0], p[1])));
        }
        System.out.println("REF ramp " + rampQuantum(256, 768, 1761650000000L, 1761650045000L, 1761650011111L) + " " + rampQuantum(256, 768, 1761650000000L, 1761650045000L, 1761650022500L)
                + " " + rampQuantum(768, 300, 1761650000000L, 1761650045000L, 1761650033333L) + " " + rampQuantum(0, 100, 1761650000000L, 1761650045000L, 1761650001000L));
        Component c0 = a.c[0];
        System.out.println(String.format(java.util.Locale.ROOT, "REF comp0 k=%.7f omega=%.7f amp=%.6f phase=%.6f dx=%.6f dz=%.6f", c0.k, c0.omega, c0.amp, c0.phase, c0.dx, c0.dz));
    }
}
