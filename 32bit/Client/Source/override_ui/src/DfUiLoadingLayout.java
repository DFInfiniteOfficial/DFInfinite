// override_ui loading screen (Source/notes/loading_screen.md): the pure geometry and motion of the screen that erm
// (SFLevelLoaderScreen) draws. No game classes are used here, so the mock-up renderer (Source/tools/make_loading_art.py
// --mockups) runs this very class through main() and composes its PNGs from the numbers it prints, and the simulator
// can test it headless.
//
// Coordinates are screen pixels, origin top-left. A 2D sprite atom is placed by its top-left corner (translation) and
// sized by a per-axis scale of its texture's pixel size (that is how the jar's erm centred ls_element: translation.x =
// (W - 1024 * scale) / 2). Every texture here is a power of two with mipmaps (like the game's own ls_*.dds); textures
// drawn at "k = 1.5" hold the design at 1.5x so they stay sharp on big screens and are drawn with scale s / 1.5.
public final class DfUiLoadingLayout {
    // ---- textures (sizes in pixels; everything under texture/dds/, see make_loading_art.py) ----
    public static final String DIR = "gui/dfui/loading/";
    public static final String ART_PREFIX = "gui/dfui/loading/art_";    // art_00.dds .. art_63.dds, counted at run time
    public static final String TIP_PREFIX = "gui/dfui/loading/tip_";    // tip_00.dds .. tip_63.dds, counted at run time
    public static final String STAGE_PREFIX = "gui/dfui/loading/stage_"; // stage_0.dds .. stage_3.dds
    public static final String WHITE = "gui/dfui/loading/white.dds";    // 8x8 white: base fill, bar track and segments (tinted)
    public static final String SHADE = "gui/dfui/loading/shade.dds";    // 512x512 vignette + bottom/top-left darkening
    public static final String BRAND = "gui/dfui/loading/brand.dds";    // 1024x256 wordmark + tagline (k = 1.5)
    public static final String GLOW = "gui/dfui/loading/glow.dds";      // 256x16 the moving light on the bar
    public static final String ANCHORS = "gui/dfui/loading/anchors.txt"; // optional per-picture crop anchors ("NN ax ay")
    public static final int MAX_FILES = 64;
    // loading music: audio/dfui/loading/music_NN.ogg (OGG Vorbis, streamed by the game's music player aih; the name the
    // player takes is relative to audio/, like its "ambience/<track>.ogg"), counted at run time like the pictures
    public static final String MUSIC_DIR = "audio/";
    public static final String MUSIC_PREFIX = "dfui/loading/music_";
    public static final double MUSIC_IN = 1.5;     // fade in (s)
    public static final double MUSIC_OUT = 1.2;    // fade out after the load (s); the zone music fades back in meanwhile

    public static final int ART_TW = 2048, ART_TH = 1024;   // texture size of an art file
    public static final int ART_W = 1536, ART_H = 1024;     // the picture it holds (3:2, stored stretched 4/3 in x)
    public static final int WHITE_T = 8;
    public static final int SHADE_T = 512;
    public static final int BRAND_TW = 1024, BRAND_TH = 256, BRAND_PAD = 16;  // content starts BRAND_PAD px in
    public static final int TIP_TW = 1024, TIP_TH = 128, TIP_PAD = 4, TIP_BOTTOM = 124; // text bottom-aligned at y 124
    public static final int STAGE_TW = 512, STAGE_TH = 32, STAGE_RIGHT = 504; // text right-aligned, ends at x 504
    public static final int GLOW_TW = 256, GLOW_TH = 16, GLOW_CORE0 = 6, GLOW_CORE1 = 10;  // rows 6..9 = the bar line
    public static final float K = 1.5f;                     // supersampling of brand / stage textures

    // ---- motion (seconds) ----
    public static final double FADE_IN = 0.45;     // overlays
    public static final double ART_FADE_IN = 0.9;  // art over the dark base
    public static final double FADE_OUT = 0.35;    // everything, after the game says the load is over
    public static final double TIP_EVERY = 9.0;    // tip change
    public static final double TIP_FADE = 0.6;
    public static final double SWEEP = 2.4;        // one pass of the light along the bar (or the current step)
    public static final int STEPS = 3;             // loading steps the bar shows (see erm: stage 1..3)

    // ---- input: crop anchor of the current picture (0..1; 0.5 = centred; ay 0.1 = keep the top, e.g. a moon) ----
    public float anchorX = 0.5f, anchorY = 0.5f;

    // ---- outputs of compute() ----
    public int w, h;
    public float s, margin, bottom;
    public float artX, artY, artSX, artSY;
    public float shadeSX, shadeSY;
    public float brandX, brandY, brandS;
    public float tipX, tipY, tipS;
    public float stageX, stageY, stageS;
    public float barX, barY, barW, barH;
    public final float[] segX = new float[STEPS];
    public final float[] segW = new float[STEPS];
    public float glowX, glowY, glowSX, glowSY, glowA;

    public static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** smoothstep 0..1 */
    public static float ease(double u) {
        float x = (float) (u < 0 ? 0 : (u > 1 ? 1 : u));
        return x * x * (3f - 2f * x);
    }

    /** UI scale: 1.0 = a 1600x1000 screen; the smaller axis decides, so 4:3 / 5:4 shrink with their width. */
    public static float scale(int W, int H) {
        return clamp(Math.min(W / 1600f, H / 1000f), 0.5f, 2.0f);
    }

    /**
     * W x H screen, t = seconds since the screen appeared, stage 0..3 (0 = no step confirmed yet, the light sweeps the
     * whole bar; n >= 1 = step n is running, steps before it are done).
     */
    public void compute(int W, int H, double t, int stage) {
        if (W < 64) W = 1024;
        if (H < 64) H = 768;
        w = W; h = H;
        s = scale(W, H);
        margin = Math.round(64f * s);
        bottom = Math.round(56f * s);

        // art: cover the screen (never stretched), slow push-in / drift inside the cropped excess
        float cover = Math.max(W / (float) ART_W, H / (float) ART_H);
        float z = 1.035f + 0.025f * (float) Math.sin(2.0 * Math.PI * t / 47.0);
        float dw = ART_W * cover * z, dh = ART_H * cover * z;
        // the drift swings around the anchor and never past the picture's edge (smaller swing near an edge anchor)
        float ax = clamp(anchorX, 0f, 1f), ay = clamp(anchorY, 0f, 1f);
        float px = ax + drift(ax) * (float) Math.sin(2.0 * Math.PI * t / 61.0);
        float py = ay + drift(ay) * (float) Math.sin(2.0 * Math.PI * t / 73.0 + 1.3);
        artX = -(dw - W) * px;
        artY = -(dh - H) * py;
        artSX = dw / ART_TW;
        artSY = dh / ART_TH;

        shadeSX = W / (float) SHADE_T;
        shadeSY = H / (float) SHADE_T;

        // wordmark top-left
        brandS = s / K;
        brandX = margin - BRAND_PAD * brandS;
        brandY = Math.round(52f * s) - BRAND_PAD * brandS;

        // bar along the bottom
        barH = Math.max(2f, Math.round(3f * s));
        barX = margin;
        barW = W - 2f * margin;
        barY = H - bottom - barH;
        float gap = Math.round(6f * s);
        float sw = (barW - gap * (STEPS - 1)) / STEPS;
        for (int i = 0; i < STEPS; i++) {
            segX[i] = barX + i * (sw + gap);
            segW[i] = sw;
        }

        // tip: bottom-left, its text ends 18 px (design) above the bar
        tipS = s;
        tipX = margin - TIP_PAD * tipS;
        tipY = barY - Math.round(18f * s) - TIP_BOTTOM * tipS;

        // step label: right-aligned over the bar's right end
        stageS = s / K;
        stageX = W - margin - STAGE_RIGHT * stageS;
        stageY = barY - Math.round(12f * s) - STAGE_TH * stageS;

        // the light: one pass every SWEEP s over the running step (stage 0: the whole bar), fading in and out at the ends
        float rx, rw;
        if (stage >= 1 && stage <= STEPS) {
            rx = segX[stage - 1];
            rw = segW[stage - 1];
        } else {
            rx = barX;
            rw = barW;
        }
        float gw = Math.min(240f * s, rw * 0.5f);
        double u = (t % SWEEP) / SWEEP;
        glowX = rx + (rw - gw) * ease(u);
        glowA = (float) Math.sin(Math.PI * u);
        glowSX = gw / GLOW_TW;
        glowSY = barH / (float) (GLOW_CORE1 - GLOW_CORE0);
        glowY = barY - GLOW_CORE0 * glowSY;
    }

    /** drift amplitude around an anchor: 0.35 at the centre, shrinking towards the edges so the drift stays in 0..1 */
    public static float drift(float a) {
        return 0.35f * Math.min(1f, 2f * Math.min(a, 1f - a) / 0.7f);
    }

    /** a 0..1 fade-in factor for the overlays at time t */
    public static float fadeIn(double t, double dur) {
        return ease(t / dur);
    }

    /** tip crossfade: alpha of the tip that started at tipStart (seconds), at time t */
    public static float tipAlpha(double t, double tipStart) {
        double a = t - tipStart;
        if (a < 0) return 0f;
        if (a < TIP_FADE) return ease(a / TIP_FADE);
        if (a < TIP_EVERY) return 1f;
        if (a < TIP_EVERY + TIP_FADE) return 1f - ease((a - TIP_EVERY) / TIP_FADE);
        return 0f;
    }

    /**
     * Mock-up / test entry: prints every layer as "name texture x y scaleX scaleY alpha" for W H t stage [anchorX anchorY]
     * (alpha before the global fades). Used by Source/tools/make_loading_art.py --mockups.
     */
    public static void main(String[] a) {
        int W = Integer.parseInt(a[0]), H = Integer.parseInt(a[1]);
        double t = Double.parseDouble(a[2]);
        int stage = Integer.parseInt(a[3]);
        DfUiLoadingLayout L = new DfUiLoadingLayout();
        if (a.length >= 6) {
            L.anchorX = Float.parseFloat(a[4]);
            L.anchorY = Float.parseFloat(a[5]);
        }
        L.compute(W, H, t, stage);
        StringBuffer b = new StringBuffer();
        line(b, "base", WHITE, 0, 0, W / (float) WHITE_T, H / (float) WHITE_T, 1f);
        line(b, "art", ART_PREFIX, L.artX, L.artY, L.artSX, L.artSY, 1f);
        line(b, "shade", SHADE, 0, 0, L.shadeSX, L.shadeSY, 1f);
        line(b, "brand", BRAND, L.brandX, L.brandY, L.brandS, L.brandS, 1f);
        line(b, "tip", TIP_PREFIX, L.tipX, L.tipY, L.tipS, L.tipS, 1f);
        for (int i = 0; i < STEPS; i++)
            line(b, "seg" + i, WHITE, L.segX[i], L.barY, L.segW[i] / WHITE_T, L.barH / WHITE_T, 1f);
        line(b, "glow", GLOW, L.glowX, L.glowY, L.glowSX, L.glowSY, L.glowA);
        line(b, "stage", STAGE_PREFIX, L.stageX, L.stageY, L.stageS, L.stageS, 1f);
        b.append("scale ").append(L.s).append('\n');
        System.out.print(b.toString());
    }

    private static void line(StringBuffer b, String n, String tex, float x, float y, float sx, float sy, float al) {
        b.append(n).append(' ').append(tex).append(' ').append(x).append(' ').append(y).append(' ')
         .append(sx).append(' ').append(sy).append(' ').append(al).append('\n');
    }
}
