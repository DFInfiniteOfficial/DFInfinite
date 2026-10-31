// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): copied from Source/java_1048debug/fdb.java (the HUD
// layer with the crosshair and the target info). Edits marked "crosshair": the game's crosshair sprite fWY stays (hidden;
// shown again only if the New UI crosshair fails) and DfCrosshairHud draws the player's chosen crosshair in its place,
// shown / hidden with the game's own switch (aNg: game mode vs GUI mode).
/*
 * Decompiled with CFR 0.152.
 */
import java.text.DecimalFormat;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFVector3;

public class fdb
extends lf
implements xe {
    private static final DecimalFormat fWW = kax.pY("#####0.0");
    private static final DecimalFormat fWX = kax.pY("0.000");
    private final att fWY;
    private final fow[] fWZ = new fow[4];
    private final ibz fXa;
    private final hcz fXb = new jgx(this);
    private final hcz fXc = new jgv(this);
    private final hcz fXd = new jgt(this);
    private final hcz fju = new jhc(this);
    private boolean Initialized;
    private fow fXe;
    private fow fXf;
    private boolean fXg;
    private DfCrosshairHud dfCrosshair;   // crosshair: the New UI crosshair (null = the game's own)

    private void aNd() {
        assert (this.fXe != null);
        kwk kwk2 = this.cN().aHN;
        SFVector3 sFVector3 = kwk2.getPosition();
        SFVector3 sFVector32 = kwk2.getRotation();
        o o2 = hip.bX(sFVector3);
        String string = hip.i(o2);
        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder.append("Position: [");
        stringBuilder.append(fWW.format(sFVector3.x));
        stringBuilder.append(", ");
        stringBuilder.append(fWW.format(sFVector3.y));
        stringBuilder.append(", ");
        stringBuilder.append(fWW.format(sFVector3.z));
        stringBuilder.append("]");
        stringBuilder.append("    Rotation: ");
        stringBuilder.append(fWX.format(sFVector32.getY()));
        stringBuilder.append("    Tile=" + o2 + "   (" + string + ")");
        if (ade.ajg != null) {
            stringBuilder.append("    Camera: [");
            stringBuilder.append(fWW.format(ade.ajg.x));
            stringBuilder.append(", ");
            stringBuilder.append(fWW.format(ade.ajg.y));
            stringBuilder.append(", ");
            stringBuilder.append(fWW.format(ade.ajg.z));
            stringBuilder.append("]");
        }
        this.fXe.D(stringBuilder.toString());
    }

    public fdb(bcs bcs2, String string) {
        super(bcs2, string);
        SFRectangle sFRectangle = this.Se();
        this.fWY = new att((hnf)bcs2, (String)null, sFRectangle.getPointToCenter(bcs2.byg.kbI.ang), null, bcs2.byg.kbI);
        this.c(this.fWY);
        try {   // crosshair: ours on top of the game's sprite, centred on the same point (the layer's centre)
            this.dfCrosshair = new DfCrosshairHud(bcs2, new SFPoint(sFRectangle.W / 2, sFRectangle.H / 2), this.fWY);
            this.c(this.dfCrosshair);
        }
        catch (Throwable throwable) {
            this.dfCrosshair = null;
            dkh.c(4, "DfCrosshair", "the New UI crosshair could not be created, the game's own is used: " + throwable);
        }
        try {   // voice chat (voice_chat.md): the mic / speaker indicator at the layer's left edge, below the middle
            this.c(new DfUiVoiceHud(bcs2, new SFPoint(12, sFRectangle.H / 2 + 70)));
        }
        catch (Throwable throwable) {
            dkh.c(4, "DfVoice", "the voice indicator could not be created: " + throwable);
        }
        SFPoint sFPoint = sFRectangle.getPointToCenter(bcs2.byg.kbX);
        sFPoint = sFPoint.newTranslated(bcs2.byg.kbY);
        this.fXa = new ibz(bcs2, (String)null, sFPoint, bcs2.byg.kbX);
        this.c(this.fXa);
    }

    @Override
    public void bj(String string) {
        assert (this.Initialized);
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.d(true);
        this.aNf();
        this.Initialized = true;
        this.aNg();   // crosshair: start in the game's current mode (ours or the original, never both)
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.d(false);
        super.B();
        this.Initialized = false;
    }

    private void aNe() {
    }

    private void aNf() {
        boolean bl2 = this.cN().zH();
        if (bl2 != this.fXg) {
            this.fXg = bl2;
            this.aNe();
        }
    }

    private void aNg() {
        boolean bl2 = this.cM().IY();
        if (this.dfCrosshair != null) {
            this.dfCrosshair.gameMode(bl2);   // crosshair: shows ours, keeps the game's sprite hidden
            return;
        }
        this.fWY.ht(bl2);
    }

    private void d(boolean bl2) {
        this.cN().aHN.chy().a(bl2, this.fXb);
        this.cN().aHE.gO().a(bl2, this.fXd);
        this.cN().JP.aun().a(bl2, this.fXc);
        this.cM().IW().a(bl2, this.fju);
    }

    static /* synthetic */ boolean a(fdb fdb2) {
        return fdb2.Initialized;
    }

    static /* synthetic */ void b(fdb fdb2) {
        fdb2.aNf();
    }

    static /* synthetic */ void c(fdb fdb2) {
        fdb2.aNg();
    }
}

