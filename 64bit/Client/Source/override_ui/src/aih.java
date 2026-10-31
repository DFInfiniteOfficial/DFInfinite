// override_ui (Source/notes/loading_screen.md): the jar's streamed music/ambience player (java_merged copy) + a gain
// multiplier for the loading-screen music. erm plays its loading track through its own aih (dfDuckable = false, gain
// ramped by erm) and sets dfDuck = true while the loading screen is up, so the zone music player (bg's aih, GUID cYX)
// fades out under it with its own fade time and comes back after the load. Volume stays the game's music volume
// (fvx.gVR / 100) times the gain; the window-inactive mute (bd) is unchanged.
// [music switch 2026-10-31] the music level is DfMusic.level() (fvx.gVR, 0 while Options > Audio "Music Enabled" / "/music
// off" is off, the Options slider's live value while that window is open) instead of fvx.gVR itself; a change of it is
// sent with a short native fade (DF_USER_FADE) so the slider and the switch are heard at once.
/*
 * Decompiled with CFR 0.152.
 */
import spenefett.util.SFGUID;
import spenefett.util.SFGameTime;

public class aih
extends esw
implements lct {
    public static final float aAy = 3.0f;
    private final boolean bX = false;
    public static final int aAz = 1;
    public static final int aAA = 2;
    public static final int aAB = 3;
    private int ge;
    private String aAC;
    private static final float aAD = 1.0f;
    private float aAE = 3.0f;
    private final float aAF = 2.0f;
    private boolean aAG;
    private SFGUID aAH;
    private int aAI = DfMusic.level();
    private String aAJ;
    private irf aAK;
    private boolean aAL;
    // ---- override_ui ----
    public static volatile boolean dfDuck = false;   // erm: the loading screen is up (zone music fades out)
    public boolean dfDuckable = true;                // false for erm's own loading track
    private float dfGain = 1.0f;
    private float dfSent = 1.0f;
    static final float DF_USER_FADE = 0.4f;          // music switch: native fade for a music volume / on-off change
    private boolean dfUserChange;

    public aih() {
        this.ObjectType = 126;
        this.aAC = "ambience/adagio fairissisimo.ogg";
    }

    @Override
    public void initialize() {
    }

    /** loading track gain 0..1 (erm ramps it); sent as a volume change when it moved by more than 1 % */
    public void dfSetGain(float f2) {
        this.dfGain = f2 < 0.0f ? 0.0f : (f2 > 1.0f ? 1.0f : f2);
    }

    private float dfFactor() {
        return this.dfGain * (this.dfDuckable && dfDuck ? 0.0f : 1.0f);
    }

    /** stop and remove the native stream (the jar does this only when the track changes) */
    public void dfRelease() {
        this.wQ();
    }

    @Override
    public void doTick(SFGameTime sFGameTime) {
        float dfF = this.dfFactor();
        if (this.aAH != null && (Math.abs(dfF - this.dfSent) > 0.01f || (dfF == 0.0f) != (this.dfSent == 0.0f))) {
            this.ge |= 8;
        }
        if (this.aAK != null && this.aAK.bs(sFGameTime.TotalTime)) {
            this.aAK = null;
            this.ce(this.aAJ);
            this.aAJ = null;
            this.setStarted(true);
            this.wO();
            return;
        }
        int dfLevel = DfMusic.level();
        if (this.aAK == null && this.aAI != dfLevel) {
            this.ge |= 8;
            this.aAI = dfLevel;
            this.dfUserChange = true;
        }
        if (this.ge != 0) {
            this.wO();
        }
    }

    private void wO() {
        ifu ifu2 = (ifu)this.MessageDelegator.ef(1282);
        ifu2.i(this.GUID);
        if (this.aAH == null) {
            if (!this.aAG) {
                return;
            }
            this.wP();
            return;
        }
        if ((this.ge & 2) != 0) {
            this.wQ();
            this.wP();
            this.ge = 0;
            return;
        }
        float f2 = 1.0f * ((float)DfMusic.level() / 100.0f);
        this.dfSent = this.dfFactor();
        f2 *= this.dfSent;
        if (this.aAL) {
            f2 = 0.0f;
        }
        f2 = izc.r(f2, 0.0f, 1.0f);
        int n2 = 0;
        if ((this.ge & 4) != 0) {
            if (this.aAG) {
                n2 |= 2;
            } else {
                n2 |= 4;
                f2 = 0.0f;
            }
        }
        if ((this.ge & 8) != 0) {
            n2 |= 8;
        }
        ifu2.gH(this.aAH);
        ifu2.iOs = n2;
        ifu2.ResourceName = this.aAC;
        ifu2.iOt = f2;
        ifu2.aAE = this.dfUserChange && n2 == 8 ? Math.min(this.aAE, DF_USER_FADE) : this.aAE;   // music switch
        this.dfUserChange = false;
        this.MessageDelegator.a(ifu2);
        this.ge = 0;
    }

    private void wP() {
        if (this.aAH != null) {
            return;
        }
        this.aAH = this.MessageDelegator.DT();
        ifu ifu2 = (ifu)this.MessageDelegator.ef(1282);
        ifu2.i(this.GUID);
        ifu2.gH(this.aAH);
        ifu2.iOs = 3;
        ifu2.ResourceName = this.aAC;
        this.dfSent = this.dfFactor();
        ifu2.iOt = this.aAL ? 0.0f : 1.0f * ((float)DfMusic.level() / 100.0f) * this.dfSent;
        ifu2.aAE = this.aAE;
        this.MessageDelegator.a(ifu2);
    }

    private void wQ() {
        if (this.aAH == null) {
            return;
        }
        awh awh2 = (awh)this.MessageDelegator.ef(1287);
        awh2.i(this.GUID);
        awh2.gH(this.aAH);
        awh2.gj(1);
        this.MessageDelegator.a(awh2);
        this.aAH = null;
    }

    public String wR() {
        return this.aAC;
    }

    public void ce(String string) {
        this.aAC = string;
        this.ge |= 2;
    }

    public void cf(String string) {
        if (string == null) {
            return;
        }
        if (!string.startsWith("ambience/")) {
            string = "ambience/" + string;
        }
        if (this.aAK != null) {
            this.aAJ = string;
            return;
        }
        this.aAJ = string;
        this.setStarted(false);
        double d2 = this.aAE + 2.0f;
        this.aAK = new irf(this.MessageDelegator.yx().TotalTime, d2);
    }

    public void setStarted(boolean bl2) {
        this.aAG = bl2;
        this.ge |= 4;
    }

    public boolean isStarted() {
        return this.aAG;
    }

    public void aS(float f2) {
        this.aAE = f2;
    }

    public boolean wS() {
        return this.aAL;
    }

    public void bd(boolean bl2) {
        if (bl2 == this.aAL) {
            return;
        }
        this.aAL = bl2;
        this.ge |= 8;
    }
}

