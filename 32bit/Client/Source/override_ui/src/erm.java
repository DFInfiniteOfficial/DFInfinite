// override_ui: the loading screen (SFLevelLoaderScreen), redesigned for Darkfall Infinite. Source/notes/loading_screen.md.
// Copy of java_merged/erm.java (CFR) with the drawing replaced; the class surface the jar uses is unchanged:
//   public static boolean fyj (UseLoadingScreen, set by fvk), erm(), initialize(), doTick(), receiveMessage() with
//   message 11072 (ebo.fdC true = enable / false = disable), receiveResponse(), cleanUp(), enable(), disable(),
//   isEnabled() (lob toggles and polls it); cze.ams().setLoadScreenVisible(...) is still called exactly where the
//   jar called it. The jar's private fields and helpers are kept (unused) so the binary check passes.
// Layers (bottom to top), all SFSpecialEffectRenderEffect2DAtom (AtomFactory type 15), geometry in DfUiLoadingLayout:
//   dark base fill, one random art picture (cover-cropped, slow push-in/drift), shade (vignette + darkened bottom and
//   top-left), wordmark + tagline, a gameplay tip (changes every 9 s, crossfade), a 3-step bar with a moving light,
//   the step label. On disable everything fades out in 0.35 s.
// Art and tips are counted at run time (texture/dds/gui/dfui/loading/art_NN.dds, tip_NN.dds through the game's own
// file system, kqo.qG), so adding pictures or tips needs only Source/tools/make_loading_art.py, no Java rebuild.
// Progress: lob (the zone loader, also overridden) reports real milestones through dfStage(): 1 = the zone's level
// files were requested, 2 = the level reported loaded, 3 = the area sensor around the player reported in (lob.coy).
// There is no count or percentage anywhere on the Java side, so the bar shows those steps, never a percentage.
// Music: one random loading track (audio/dfui/loading/music_NN.ogg, counted at run time) through its own aih (the
// game's streamed music player, overridden for a gain + duck), fading in over 1.5 s and out over 1.2 s after the load,
// at the game's music volume (fvx.gVR); the zone music player is ducked (aih.dfDuck) while the screen is up.
import spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectAtomFactory;
import spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectRenderEffect2DAtom;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.response.SFResponseBase;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFGameTime;
import spenefett.util.SFVector2;

public class erm
extends esw
implements lct {
    public static boolean fyj = true;
    private SFSpecialEffectAtomFactory AtomFactory = new SFSpecialEffectAtomFactory();
    // ---- the jar's fields (kept for the binary check; the old layers are not drawn any more) ----
    private SFSpecialEffectRenderEffect2DAtom fyk = null;
    private SFSpecialEffectRenderEffect2DAtom fyl = null;
    private SFSpecialEffectRenderEffect2DAtom fym = null;
    private SFSpecialEffectRenderEffect2DAtom fyn = null;
    private SFSpecialEffectRenderEffect2DAtom fyo = null;
    private String fyp = "ls_backdrop.dds";
    private int fyq = 1024;
    private int fyr = 1024;
    private String fys = "ls_vortex_01.dds";
    private int fyt = 512;
    private int fyu = 512;
    private String fyv = "ls_vortex_02.dds";
    private int fyw = 512;
    private int fyx = 512;
    private String fyy = "ls_frame.dds";
    private int fyz = 1024;
    private int fyA = 1024;
    private String[] fyB = new String[]{"ls_element_01.dds", "ls_element_02.dds", "ls_element_03.dds", "ls_element_04.dds", "ls_element_05.dds", "ls_element_06.dds", "ls_element_07.dds"};
    private int fyC = 1024;
    private int fyD = 1024;
    private float fyE = Math.abs(0.01f);
    private boolean Enabled = false;
    private float fyF = 0.001f;
    private float fyG = 0.0023f;
    private float fyH = -0.0037f;
    private float fyI = 0.3f;
    private float fyJ = 0.3f;
    private float fyK = 0.9f;
    private float fyL = 0.9f;
    private boolean fyM = true;
    private boolean fyN = false;
    private boolean fyO = true;
    private boolean fyP = false;
    private float fyQ = 0.05f;
    private float fyR = 0.01f;

    // ---- Darkfall Infinite loading screen ----
    private static final float Z_BASE = 0.010f, Z_ART = 0.020f, Z_SHADE = 0.030f, Z_BRAND = 0.040f, Z_TIP = 0.050f,
            Z_TIP_OLD = 0.048f, Z_SEG = 0.060f, Z_GLOW = 0.070f, Z_STAGE = 0.080f;
    private static final float[] BASE_RGB = {0.043f, 0.055f, 0.075f};     // #0b0e13
    private static final float[] ACCENT_RGB = {0.231f, 0.510f, 0.965f};   // #3b82f6 (DfUiTheme.ACCENT)
    private static final float[] GLOW_RGB = {0.576f, 0.773f, 0.992f};     // #93c5fd
    private static final double APPLY_EVERY = 1.0 / 90.0;                 // update rate of the moving layers

    private static int dfArtCount = -1;     // probed once per process (texture files only change with a patch)
    private static int dfTipCount = -1;
    private static float[][] dfAnchors = null;
    private static int dfMusicCount = -1;
    private static int dfLastMusic = -1;   // per picture {ax, ay}, from anchors.txt (optional)
    private static int dfLastArt = -1;
    private static int dfTipNext = -1;
    private static volatile int dfStageNow = 0;   // set by lob through dfStage(); 0 = no step confirmed yet
    // world entry: the game ends the load (11072 false) when the character is assembled, but the player only stands in
    // the world when the in-game GUI (amh) is built, often 20-30 s later. amh.aHw is the jar's own static "current
    // in-game GUI" (set in amh's constructor, cleared in amh.ah() on dispose), so this works with the jar's amh too
    // (the player package ships override_ui without amh).
    private static boolean dfGuiLast = false;
    private static volatile boolean dfEntry = false;    // a character is entering the world (11072 true from outside)
    public static final double WAIT_MAX = 120.0;        // safety: never wait longer than this for the GUI (s)
    private boolean dfWaiting = false;                  // level loaded, screen kept up until the GUI is there
    private long dfWaitStart = 0L;
    private long dfLoadStart = 0L;

    private final DfUiLoadingLayout dfL = new DfUiLoadingLayout();
    private boolean dfShown = false;        // atoms exist
    private boolean dfFading = false;       // fading out after disable()
    private long dfT0 = 0L;
    private double dfFadeStart = 0.0;
    private double dfLastApply = -1.0;
    private SFSpecialEffectRenderEffect2DAtom dfBase, dfArt, dfShade, dfBrand, dfTip, dfTipOld, dfGlow, dfStageAtom;
    private final SFSpecialEffectRenderEffect2DAtom[] dfSeg = new SFSpecialEffectRenderEffect2DAtom[DfUiLoadingLayout.STEPS];
    private double dfTipStart = 0.0, dfTipOldStart = 0.0, dfStageStart = 0.0;
    private int dfStageShown = -1;
    // loading music (its own aih stream; outlives the visual fade-out by its longer fade)
    private aih dfMusic = null;
    private float dfMusicLevel = 0.0f;      // 0..1 linear ramp; the gain sent is level^2 (smoother at the quiet end)
    private boolean dfMusicOut = false;
    private long dfMusicLast = 0L;

    public erm() {
        this.GUID = bvd.cVW;
    }

    /** Called by lob at real zone-loading milestones (1..3). Monotonic within one load; reset when the screen goes. */
    public static void dfStage(int n) {
        if (n > dfStageNow && n <= DfUiLoadingLayout.STEPS) {
            dfStageNow = n;
            dkh.c(0, "SFLevelLoaderScreen", "step " + n + " (" + (n == 1 ? "level requested" : n == 2 ? "level loaded" : "area around the player ready") + ")");
        }
    }

    /** the in-game GUI exists (eaf built amh: GAME mode = the character in the world with its HUD) */
    private static boolean dfGuiUp() {
        boolean up = amh.aHw != null;
        if (up != dfGuiLast) {
            dfGuiLast = up;
            dkh.c(0, "SFLevelLoaderScreen", up ? "in-game GUI up" : "in-game GUI gone");
        }
        return up;
    }

    private static String dfSecs(long since) {
        long ms = (System.nanoTime() - since) / 1000000L;
        return (ms / 1000L) + "." + (ms % 1000L / 100L) + " s";
    }

    @Override
    public void initialize() {
        if (hip.bqz() || hip.bqA()) {
            this.enable();
        }
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        if (this.dfMusic != null) {
            try {
                this.dfMusicTick();
            }
            catch (Throwable throwable) {
                dkh.c(4, "SFLevelLoaderScreen", "music update failed, stopping it: " + throwable);
                this.dfMusicRelease();
            }
        }
        if (this.dfWaiting) {
            if (dfGuiUp()) {
                dkh.c(0, "SFLevelLoaderScreen", "player in the world (in-game GUI up) " + dfSecs(this.dfWaitStart) + " after the level loaded, " + dfSecs(this.dfLoadStart) + " after the screen appeared: hiding");
                this.dfHide();
            } else if ((System.nanoTime() - this.dfWaitStart) / 1.0e9 > WAIT_MAX) {
                dkh.c(4, "SFLevelLoaderScreen", "no in-game GUI " + (int)WAIT_MAX + " s after the level loaded: hiding the loading screen anyway (safety timeout)");
                dfEntry = false;
                this.dfHide();
            }
        }
        if (!this.dfShown || hip.bqD() || hip.bqE()) {
            return;
        }
        double t = this.now();
        if (t - this.dfLastApply < APPLY_EVERY) {
            return;
        }
        this.dfLastApply = t;
        try {
            this.dfUpdate(t);
        }
        catch (Throwable throwable) {
            dkh.c(4, "SFLevelLoaderScreen", "update failed, removing the screen: " + throwable);
            this.dfRemoveAll();
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 11072: {
                this.a((ebo)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void a(ebo ebo2) {
        if (ebo2.fdC) {
            // 11072 true is sent only when a character enters the world (ewh: character selected / created); zone
            // loads call enable() directly (lob) and the start-up screen comes from initialize()
            if (!dfGuiUp()) {
                dfEntry = true;
                dkh.c(0, "SFLevelLoaderScreen", "world entry: the screen stays until the in-game GUI is built");
            }
            this.enable();
        } else {
            this.disable();
        }
    }

    @Override
    public void receiveResponse(SFResponseBase sFResponseBase) {
        super.receiveResponse(sFResponseBase);
    }

    @Override
    public void cleanUp() {
        this.dfMusicRelease();
        aih.dfDuck = false;                   // [audit3 L2-19] never leave the zone music ducked once the loader is gone (was only when !Enabled)
        this.dfRemoveAll();
        super.cleanUp();
    }

    public void enable() {
        dkh.c(0, "SFLevelLoaderScreen", "enable() ENABLING ?");
        if (this.Enabled || hip.bqD() || hip.bqE()) {
            return;
        }
        cze.ams().setLoadScreenVisible(true);
        if (!fyj) {
            return;
        }
        dkh.c(0, "SFLevelLoaderScreen", "enable() ENABLING yes");
        if (this.dfWaiting && this.dfShown) {
            // another load while we still wait for the GUI (e.g. lob loading the zone): keep the same screen and track
            this.dfWaiting = false;
            this.Enabled = true;
            dkh.c(0, "SFLevelLoaderScreen", "enable() while waiting for the in-game GUI: same screen continues");
            return;
        }
        this.dfWaiting = false;
        this.dfLoadStart = System.nanoTime();
        this.dfRemoveAll();   // a fade-out still running from the previous load
        dfStageNow = 0;       // a new load: no step confirmed yet (lob reports after its own enable() call)
        try {
            this.dfMusicStart();
        }
        catch (Throwable throwable) {
            dkh.c(4, "SFLevelLoaderScreen", "could not start the loading music: " + throwable);
            this.dfMusicRelease();
        }
        try {
            this.dfBuild();
        }
        catch (Throwable throwable) {
            dkh.c(4, "SFLevelLoaderScreen", "could not build the loading screen: " + throwable);
            this.dfRemoveAll();
        }
        this.Enabled = true;
    }

    public void disable() {
        dkh.c(0, "SFLevelLoaderScreen", "disable() DISABLING ?");
        cze.ams().setLoadScreenVisible(false);
        if (!fyj) {
            return;
        }
        if (!this.Enabled || hip.bqD() || hip.bqE()) {
            return;
        }
        dkh.c(0, "SFLevelLoaderScreen", "disable() DISABLING yes");
        this.Enabled = false;
        if (dfEntry && !dfGuiUp() && (this.dfShown || this.dfMusic != null)) {
            // the level is loaded but the player is not in the world yet: last step, keep screen and music
            this.dfWaiting = true;
            this.dfWaitStart = System.nanoTime();
            dfStageNow = DfUiLoadingLayout.STEPS;
            dkh.c(0, "SFLevelLoaderScreen", "level loaded " + dfSecs(this.dfLoadStart) + " after the screen appeared; waiting for the in-game GUI (max " + (int)WAIT_MAX + " s)");
            return;
        }
        dkh.c(0, "SFLevelLoaderScreen", "load over after " + dfSecs(this.dfLoadStart) + ": hiding");
        this.dfHide();
    }

    /** fade the screen and the music out (the native flag was already cleared where the jar cleared it) */
    private void dfHide() {
        this.dfWaiting = false;
        if (dfGuiUp()) {
            dfEntry = false;
        }
        dfStageNow = 0;
        if (this.dfMusic != null) {
            this.dfMusicOut = true;   // fade out over MUSIC_OUT
        }
        aih.dfDuck = false;           // the zone music fades back in under it
        if (this.dfShown) {
            this.dfFading = true;
            this.dfFadeStart = this.now();
        }
    }

    // the jar's alpha pulse helper (unused there as well), kept for the binary check
    private boolean a(SFSpecialEffectRenderEffect2DAtom sFSpecialEffectRenderEffect2DAtom, boolean bl2, SFGameTime sFGameTime, float f2, float f3, float f4) {
        SFColorRGBA sFColorRGBA = sFSpecialEffectRenderEffect2DAtom.getColor();
        if (bl2) {
            float f5 = sFColorRGBA.a + f4;
            if (f5 > f2) {
                f5 = f2;
                bl2 = false;
            }
            sFColorRGBA = new SFColorRGBA(sFColorRGBA.r, sFColorRGBA.g, sFColorRGBA.b, f5, true);
            sFSpecialEffectRenderEffect2DAtom.setColor(sFColorRGBA);
        } else {
            float f6 = sFColorRGBA.a - f4;
            if (f6 <= f3) {
                f6 = f3;
                bl2 = true;
            }
            sFColorRGBA = new SFColorRGBA(sFColorRGBA.r, sFColorRGBA.g, sFColorRGBA.b, f6, true);
            sFSpecialEffectRenderEffect2DAtom.setColor(sFColorRGBA);
        }
        return bl2;
    }

    public boolean isEnabled() {
        return this.Enabled;
    }

    // ================================================================================================================
    private double now() {
        return (System.nanoTime() - this.dfT0) / 1.0e9;
    }

    private static int dfCount(String prefix) {
        return dfCount("texture/dds/", prefix, ".dds");
    }

    private static int dfCount(String root, String prefix, String ext) {
        int n = 0;
        try {
            while (n < DfUiLoadingLayout.MAX_FILES) {
                String name = root + prefix + (n < 10 ? "0" : "") + n + ext;
                if (!kqo.qG(name)) {
                    break;
                }
                ++n;
            }
        }
        catch (Throwable throwable) {
            dkh.c(4, "SFLevelLoaderScreen", "could not count " + root + prefix + "*" + ext + ": " + throwable);
            return -1;
        }
        return n;
    }

    /** anchors.txt (written by make_loading_art.py): lines "NN ax ay" = crop anchor of art_NN; missing = centred */
    private static float[][] dfReadAnchors() {
        float[][] out = new float[DfUiLoadingLayout.MAX_FILES][];
        try {
            String name = "texture/dds/" + DfUiLoadingLayout.ANCHORS;
            if (!kqo.qG(name)) {
                return out;
            }
            String[] lines = kqo.qF(name).split("\n");   // lines are trimmed below (CR)
            for (int i = 0; i < lines.length; ++i) {
                String ln = lines[i].trim();
                if (ln.length() == 0 || ln.charAt(0) == '#') {
                    continue;
                }
                String[] p = ln.split("[ \t]+");
                if (p.length < 3) {
                    continue;
                }
                int n = Integer.parseInt(p[0]);
                if (n >= 0 && n < out.length) {
                    out[n] = new float[]{Float.parseFloat(p[1]), Float.parseFloat(p[2])};
                }
            }
        }
        catch (Throwable throwable) {
            dkh.c(4, "SFLevelLoaderScreen", "could not read " + DfUiLoadingLayout.ANCHORS + ": " + throwable);
        }
        return out;
    }

    // ---- loading music ----------------------------------------------------------------------------------------------
    private void dfMusicStart() {
        if (this.dfMusic != null) {           // still fading out from the last load: bring the same track back up
            this.dfMusicOut = false;
            aih.dfDuck = true;
            return;
        }
        if (dfMusicCount < 0) {
            dfMusicCount = dfCount(DfUiLoadingLayout.MUSIC_DIR, DfUiLoadingLayout.MUSIC_PREFIX, ".ogg");
            dkh.c(0, "SFLevelLoaderScreen", "loading music: " + dfMusicCount + " tracks");
        }
        if (dfMusicCount <= 0) {
            return;                           // no tracks: the zone music is left alone
        }
        int n = (int)(Math.random() * (double)dfMusicCount);
        if (n < 0 || n >= dfMusicCount) {
            n = dfMusicCount - 1;
        }
        if (n == dfLastMusic && dfMusicCount > 1) {
            n = (n + 1) % dfMusicCount;       // never the same track twice in a row
        }
        dfLastMusic = n;
        aih music = new aih();
        music.dfDuckable = false;
        music.setGUID(this.MessageDelegator.DT());
        this.MessageDelegator.a(music);
        music.aS(0.1f);                       // native fade per volume step; erm does the real ramp
        music.dfSetGain(0.0f);
        music.ce(DfUiLoadingLayout.MUSIC_PREFIX + (n < 10 ? "0" : "") + n + ".ogg");
        music.setStarted(true);
        this.dfMusic = music;
        this.dfMusicLevel = 0.0f;
        this.dfMusicOut = false;
        this.dfMusicLast = System.nanoTime();
        aih.dfDuck = true;                    // the zone music fades out under the loading track
    }

    private void dfMusicTick() {
        long t = System.nanoTime();
        double dt = (t - this.dfMusicLast) / 1.0e9;
        if (dt < 1.0 / 60.0) {
            return;
        }
        this.dfMusicLast = t;
        if (dt > 0.25) {
            dt = 0.25;                        // a long stall must not jump the fade
        }
        if (this.dfMusicOut) {
            this.dfMusicLevel -= (float)(dt / DfUiLoadingLayout.MUSIC_OUT);   // full level -> 0 in MUSIC_OUT s
            if (this.dfMusicLevel <= 0.0f) {
                this.dfMusicRelease();
                return;
            }
        } else if (this.dfMusicLevel < 1.0f) {
            this.dfMusicLevel = Math.min(1.0f, this.dfMusicLevel + (float)(dt / DfUiLoadingLayout.MUSIC_IN));
        }
        this.dfMusic.dfSetGain(this.dfMusicLevel * this.dfMusicLevel);
        this.dfMusic.bd(!hip.icR);            // muted while the window is inactive, like the zone music
    }

    private void dfMusicRelease() {
        if (this.dfMusic == null) {
            return;
        }
        aih music = this.dfMusic;
        this.dfMusic = null;
        if (!this.Enabled) {
            aih.dfDuck = false;
        }
        try {
            music.dfRelease();
        }
        finally {
            this.MessageDelegator.bv(music.getGUID());
        }
    }

    private static String dfName(String prefix, int i) {
        return prefix + (i < 10 ? "0" : "") + i + ".dds";
    }

    private void dfBuild() {
        if (dfArtCount < 0) {
            dfArtCount = dfCount(DfUiLoadingLayout.ART_PREFIX);
        }
        if (dfTipCount < 0) {
            dfTipCount = dfCount(DfUiLoadingLayout.TIP_PREFIX);
        }
        if (dfAnchors == null) {
            dfAnchors = dfReadAnchors();
        }
        dkh.c(0, "SFLevelLoaderScreen", "Darkfall Infinite loading screen: " + dfArtCount + " pictures, " + dfTipCount + " tips");
        this.dfT0 = System.nanoTime();
        this.dfFading = false;
        this.dfLastApply = -1.0;
        this.dfStageShown = -1;
        this.dfBase = this.dfSprite(DfUiLoadingLayout.WHITE, Z_BASE, BASE_RGB[0], BASE_RGB[1], BASE_RGB[2], 1.0f);
        if (dfArtCount > 0) {
            int n = (int)(Math.random() * (double)dfArtCount);
            if (n < 0 || n >= dfArtCount) {
                n = dfArtCount - 1;
            }
            if (n == dfLastArt && dfArtCount > 1) {
                n = (n + 1) % dfArtCount;   // never the same picture twice in a row
            }
            dfLastArt = n;
            this.dfL.anchorX = 0.5f;
            this.dfL.anchorY = 0.5f;
            if (dfAnchors != null && n < dfAnchors.length && dfAnchors[n] != null) {
                this.dfL.anchorX = dfAnchors[n][0];
                this.dfL.anchorY = dfAnchors[n][1];
            }
            this.dfArt = this.dfSprite(dfName(DfUiLoadingLayout.ART_PREFIX, n), Z_ART, 0.0f);
        }
        this.dfShade = this.dfSprite(DfUiLoadingLayout.SHADE, Z_SHADE, 0.0f);
        this.dfBrand = this.dfSprite(DfUiLoadingLayout.BRAND, Z_BRAND, 0.0f);
        for (int i = 0; i < this.dfSeg.length; ++i) {
            this.dfSeg[i] = this.dfSprite(DfUiLoadingLayout.WHITE, Z_SEG, 0.0f);
        }
        this.dfGlow = this.dfSprite(DfUiLoadingLayout.GLOW, Z_GLOW, 0.0f);
        if (dfTipCount > 0) {
            if (dfTipNext < 0) {
                dfTipNext = (int)(Math.random() * (double)dfTipCount);
            }
            this.dfTipStart = 0.25;
            this.dfTip = this.dfNextTip(Z_TIP);
        }
        this.dfShown = true;
        this.dfUpdate(0.0);
    }

    private SFSpecialEffectRenderEffect2DAtom dfNextTip(float z) {
        int n = dfTipNext % dfTipCount;
        dfTipNext = (n + 1) % dfTipCount;
        return this.dfSprite(dfName(DfUiLoadingLayout.TIP_PREFIX, n), z, 0.0f);
    }

    private SFSpecialEffectRenderEffect2DAtom dfSprite(String texture, float z, float alpha) {
        return this.dfSprite(texture, z, 1.0f, 1.0f, 1.0f, alpha);
    }

    private SFSpecialEffectRenderEffect2DAtom dfSprite(String texture, float z, float r, float g, float b, float alpha) {
        SFSpecialEffectRenderEffect2DAtom atom = (SFSpecialEffectRenderEffect2DAtom)this.AtomFactory.createSpecialEffectAtom(15);
        atom.setTextureName(texture);
        atom.setVisible(true);
        atom.setUseClipping(false);
        atom.setUseRotation(false);
        atom.setUseScaling(true);
        atom.setTranslation(new SFVector2(0.0f, 0.0f));
        if (z == Z_BASE) {   // the base fill covers the screen from its first frame
            int W = hip.idk > 0 ? hip.idk : 4096;
            int H = hip.idl > 0 ? hip.idl : 4096;
            atom.setScaling(new SFVector2(W / (float)DfUiLoadingLayout.WHITE_T, H / (float)DfUiLoadingLayout.WHITE_T));
        } else {
            atom.setScaling(new SFVector2(1.0f, 1.0f));
        }
        atom.setColor(new SFColorRGBA(r, g, b, alpha, true));   // first frame: no flash before the fade-in
        atom.setGUID(this.MessageDelegator.DT());
        atom.setZ(z);
        this.MessageDelegator.a(atom);
        return atom;
    }

    private void dfRemove(SFSpecialEffectRenderEffect2DAtom atom) {
        if (atom != null && atom.getGUID() != null) {
            this.MessageDelegator.bv(atom.getGUID());
        }
    }

    private void dfRemoveAll() {
        if (!this.dfShown) {
            return;
        }
        this.dfShown = false;
        this.dfFading = false;
        this.dfRemove(this.dfBase);
        this.dfRemove(this.dfArt);
        this.dfRemove(this.dfShade);
        this.dfRemove(this.dfBrand);
        this.dfRemove(this.dfTip);
        this.dfRemove(this.dfTipOld);
        this.dfRemove(this.dfGlow);
        this.dfRemove(this.dfStageAtom);
        for (int i = 0; i < this.dfSeg.length; ++i) {
            this.dfRemove(this.dfSeg[i]);
            this.dfSeg[i] = null;
        }
        this.dfBase = this.dfArt = this.dfShade = this.dfBrand = this.dfTip = this.dfTipOld = this.dfGlow = this.dfStageAtom = null;
    }

    private static void dfPlace(SFSpecialEffectRenderEffect2DAtom atom, float x, float y, float sx, float sy) {
        if (atom == null) {
            return;
        }
        atom.setTranslation(new SFVector2((float)Math.floor(x + 0.5f), (float)Math.floor(y + 0.5f)));
        atom.setScaling(new SFVector2(sx, sy));
    }

    private static void dfTint(SFSpecialEffectRenderEffect2DAtom atom, float r, float g, float b, float a) {
        if (atom == null) {
            return;
        }
        a = DfUiLoadingLayout.clamp(a, 0.0f, 1.0f);
        SFColorRGBA c = atom.getColor();
        if (c != null && Math.abs(c.a - a) < 0.004f && Math.abs(c.r - r) < 0.004f && Math.abs(c.g - g) < 0.004f && Math.abs(c.b - b) < 0.004f) {
            return;
        }
        atom.setColor(new SFColorRGBA(r, g, b, a, true));
    }

    private void dfUpdate(double t) {
        int W = hip.idk;
        int H = hip.idl;
        int stage = dfStageNow;
        if (this.dfFading) {
            stage = DfUiLoadingLayout.STEPS + 1;   // the game says the load is over: every step done
        }
        DfUiLoadingLayout L = this.dfL;
        L.compute(W, H, t, stage);
        float out = 1.0f;
        if (this.dfFading) {
            double f = (t - this.dfFadeStart) / DfUiLoadingLayout.FADE_OUT;
            if (f >= 1.0) {
                this.dfRemoveAll();
                return;
            }
            out = 1.0f - DfUiLoadingLayout.ease(f);
        }
        float in = DfUiLoadingLayout.fadeIn(t, DfUiLoadingLayout.FADE_IN) * out;

        dfPlace(this.dfBase, 0.0f, 0.0f, L.w / (float)DfUiLoadingLayout.WHITE_T, L.h / (float)DfUiLoadingLayout.WHITE_T);
        dfTint(this.dfBase, BASE_RGB[0], BASE_RGB[1], BASE_RGB[2], out);
        dfPlace(this.dfArt, L.artX, L.artY, L.artSX, L.artSY);
        dfTint(this.dfArt, 1.0f, 1.0f, 1.0f, DfUiLoadingLayout.fadeIn(t, DfUiLoadingLayout.ART_FADE_IN) * out);
        dfPlace(this.dfShade, 0.0f, 0.0f, L.shadeSX, L.shadeSY);
        dfTint(this.dfShade, 1.0f, 1.0f, 1.0f, DfUiLoadingLayout.fadeIn(t, 0.2) * out);
        dfPlace(this.dfBrand, L.brandX, L.brandY, L.brandS, L.brandS);
        dfTint(this.dfBrand, 1.0f, 1.0f, 1.0f, in);

        // tips: the current one fades in, after TIP_EVERY s the next one takes over and the old one fades out
        if (this.dfTip != null) {
            if (t - this.dfTipStart >= DfUiLoadingLayout.TIP_EVERY && dfTipCount > 1 && !this.dfFading) {
                this.dfRemove(this.dfTipOld);
                this.dfTipOld = this.dfTip;
                this.dfTipOldStart = this.dfTipStart;
                this.dfTipStart = this.dfTipStart + DfUiLoadingLayout.TIP_EVERY;
                this.dfTip = this.dfNextTip(Z_TIP);
                this.dfTipOld.setZ(Z_TIP_OLD);
            }
            if (this.dfTipOld != null && t - this.dfTipOldStart >= DfUiLoadingLayout.TIP_EVERY + DfUiLoadingLayout.TIP_FADE) {
                this.dfRemove(this.dfTipOld);
                this.dfTipOld = null;
            }
            float ta = dfTipCount > 1 ? DfUiLoadingLayout.tipAlpha(t, this.dfTipStart) : DfUiLoadingLayout.fadeIn(t - this.dfTipStart, DfUiLoadingLayout.TIP_FADE);
            dfPlace(this.dfTip, L.tipX, L.tipY, L.tipS, L.tipS);
            dfTint(this.dfTip, 1.0f, 1.0f, 1.0f, ta * out);
            if (this.dfTipOld != null) {
                dfPlace(this.dfTipOld, L.tipX, L.tipY, L.tipS, L.tipS);
                dfTint(this.dfTipOld, 1.0f, 1.0f, 1.0f, DfUiLoadingLayout.tipAlpha(t, this.dfTipOldStart) * out);
            }
        }

        // the bar: done steps in the accent colour, the others a faint track; the light runs over the current step
        int done = stage <= 0 ? 0 : stage - 1;
        for (int i = 0; i < this.dfSeg.length; ++i) {
            dfPlace(this.dfSeg[i], L.segX[i], L.barY, L.segW[i] / DfUiLoadingLayout.WHITE_T, L.barH / DfUiLoadingLayout.WHITE_T);
            if (i < done) {
                dfTint(this.dfSeg[i], ACCENT_RGB[0], ACCENT_RGB[1], ACCENT_RGB[2], 0.95f * in);
            } else {
                dfTint(this.dfSeg[i], 1.0f, 1.0f, 1.0f, 0.16f * in);
            }
        }
        dfPlace(this.dfGlow, L.glowX, L.glowY, L.glowSX, L.glowSY);
        dfTint(this.dfGlow, GLOW_RGB[0], GLOW_RGB[1], GLOW_RGB[2], stage > DfUiLoadingLayout.STEPS ? 0.0f : L.glowA * in);

        // step label (stage_0 .. stage_3); a new label fades in over TIP_FADE
        int label = stage > DfUiLoadingLayout.STEPS ? this.dfStageShown : stage;
        if (label < 0) {
            label = 0;
        }
        if (label != this.dfStageShown) {
            this.dfRemove(this.dfStageAtom);
            this.dfStageAtom = this.dfSprite(DfUiLoadingLayout.STAGE_PREFIX + label + ".dds", Z_STAGE, 0.0f);
            this.dfStageShown = label;
            this.dfStageStart = t;
        }
        dfPlace(this.dfStageAtom, L.stageX, L.stageY, L.stageS, L.stageS);
        dfTint(this.dfStageAtom, 1.0f, 1.0f, 1.0f, DfUiLoadingLayout.fadeIn(t - this.dfStageStart, 0.3) * in);
    }
}
