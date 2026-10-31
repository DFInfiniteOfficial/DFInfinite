// override_ui (stage 4b): character creation, "Choose your character's race" step = the jar's kqk with a clean layout:
// one full-height panel, 32 px side margins, Segoe UI text at a readable size, an 8 px grid, the race selector directly
// under the text block (Source/notes/ui_overhaul.md). Behaviour (race cycling via feo, Next via fna) is unchanged.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class kqk
extends gra {
    private static final int PANEL_W = 512;
    private static final int MARGIN = 32;
    private static final int CONTENT_W = PANEL_W - 2 * MARGIN;
    private static final int[] TIERS = new int[]{14, 13, 12, 11, 10};
    private dck erY;
    private dck erZ;
    private jty esa;
    private jyi esb;
    private boolean kHa = true;
    private att kHb;
    private dck kHc;
    private dck title;
    private dck hint;
    private att rule;
    private final int panelH;
    private final int tier;
    private int lineH;
    private int reserveDesc = 11;
    private int reserveAlly = 4;

    public kqk(fna fna2, SFPoint sFPoint) {
        super(fna2, "", sFPoint, new SFSize(cvh.ebc.ang.W, fna2.iqK.getSize().H - 40), kqk.OU());
        this.panelH = fna2.iqK.getSize().H - 40;
        int pick = TIERS[TIERS.length - 1];
        for (int i2 = 0; i2 < TIERS.length; ++i2) {
            int lh = fna2.b(DfUiTheme.font(TIERS[i2], 400), "Gg").H;
            if (kqk.total(lh, 11, 4) + 32 > this.panelH) continue;
            pick = TIERS[i2];
            break;
        }
        this.tier = pick;
        this.lineH = fna2.b(DfUiTheme.font(this.tier, 400), "Gg").H;
        SFColorRGBA c = DfUiTheme.TEXT;
        evp titleStyle = new ilv(DfUiTheme.font(18, 700), c, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        evp subStyle = new ilv(DfUiTheme.font(13, 600), DfUiTheme.TEXT_ACCENT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        evp bodyStyle = new hbq(DfUiTheme.font(this.tier, 400), c, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
        evp allyStyle = new hbq(DfUiTheme.font(this.tier, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
        evp hintStyle = new ilv(DfUiTheme.font(11, 400), DfUiTheme.TEXT_MUTED, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        this.title = new dck(fna2, "", new SFPoint(MARGIN, 32), new SFSize(CONTENT_W, 32), titleStyle, "Choose your character's race");
        this.c(this.title);
        this.erY = new dck(fna2, "", new SFPoint(MARGIN, 64), new SFSize(CONTENT_W, 24), subStyle, "no racename");
        this.c(this.erY);
        this.kHb = new att((hnf)fna2, (String)null, new SFPoint(207, 104), new SFSize(98, 98), cvh.ebb[1]);
        this.c(this.kHb);
        this.erZ = new dck(fna2, "", new SFPoint(MARGIN, 224), new SFSize(CONTENT_W, 200), bodyStyle, "no description");
        this.c(this.erZ);
        this.rule = new att((hnf)fna2, (String)null, new SFPoint(MARGIN, 440), new SFSize(CONTENT_W, 1), new lzk(512, 512, "gui/dfui/overlay_bright.dds", true, true));
        this.rule.b(new SFColorRGBA(1.0f, 1.0f, 1.0f, 0.25f));
        this.c(this.rule);
        this.kHc = new dck(fna2, "", new SFPoint(MARGIN, 460), new SFSize(CONTENT_W, 96), allyStyle, "no faction description");
        this.c(this.kHc);
        feo feo2 = new feo(this, 515);
        feo feo3 = new feo(this, 514);
        SFRectangle sFRectangle = new SFRectangle(new SFPoint((PANEL_W - 256) / 2, 600), 256, 64);
        this.esa = new jty(fna2, sFRectangle, (hcz)feo2, (hcz)feo3, "", false);
        this.c(this.esa);
        this.hint = new dck(fna2, "", new SFPoint(MARGIN, 680), new SFSize(CONTENT_W, 24), hintStyle, "Use the arrows to browse the races, then press Next.");
        this.c(this.hint);
        this.layout();
        this.esb = fna2.w(2, true);
        this.esb.nr(false);
        this.OV().giY.c(this.esb);
        this.esb.fn(this.kHa);
    }

    private static int snap8(int v) {
        return (v + 7) / 8 * 8;
    }

    /** total height of the stack for a line height and the reserved line counts (8 px grid, gaps 16 / 24 / 32) */
    private static int total(int lh, int descLines, int allyLines) {
        return 194 + kqk.snap8(descLines * lh) + 16 + 1 + 16 + kqk.snap8(allyLines * lh) + 32 + 64 + 16 + 24;
    }

    /** places the stack: balanced against the panel height, selector directly under the text block. The text block
     *  reserves the longest description seen so far, so the selector does not jump while the races are cycled. */
    private void layout() {
        int descH = kqk.snap8(this.reserveDesc * this.lineH);
        int allyH = kqk.snap8(this.reserveAlly * this.lineH);
        int tot = kqk.total(this.lineH, this.reserveDesc, this.reserveAlly);
        int y0 = Math.max(16, kqk.snap8((this.panelH - tot) / 3));
        this.title.f(MARGIN, y0, CONTENT_W, 32);
        this.erY.f(MARGIN, y0 + 32, CONTENT_W, 24);
        this.kHb.f((PANEL_W - 98) / 2, y0 + 72, 98, 98);
        int y = y0 + 194;
        this.erZ.f(MARGIN, y, CONTENT_W, descH);
        y += descH + 16;
        this.rule.f(MARGIN, y, CONTENT_W, 1);
        y += 17;
        this.kHc.f(MARGIN, y, CONTENT_W, allyH);
        y += allyH + 32;
        int selY = Math.min(y, this.panelH - 64 - 40);
        this.esa.f((PANEL_W - 256) / 2, selY, 256, 64);
        this.hint.f(MARGIN, selY + 80, CONTENT_W, 24);
    }

    private static lty OU() {
        return new lty(cvh.ebc, SFColorRGBA.COLORSHIFT_NEUTRAL);
    }

    @Override
    protected void A() {
        super.A();
    }

    public void a(gcz gcz2) {
        this.kHb.b(cvh.ebb[igs.nz(gcz2.bbu())]);
        this.esa.id(gcz2.bbu());
        this.erY.D(gcz2.bbX());
        this.erZ.D(gcz2.getDescription());
        this.kHc.D(gcz2.bbY());
        int dl = this.erZ.getLineCount();
        int al = this.kHc.getLineCount();
        if (dl > this.reserveDesc || al > this.reserveAlly) {
            this.reserveDesc = Math.max(this.reserveDesc, dl);
            this.reserveAlly = Math.max(this.reserveAlly, al);
            this.layout();
        }
    }

    public void fn(boolean bl2) {
        this.kHa = true;
        this.esa.fn(bl2);
        this.esb.fn(bl2);
    }

    protected final fna OV() {
        return (fna)this.fvt;
    }

    static /* synthetic */ boolean a(kqk kqk2) {
        return kqk2.kHa;
    }

    static /* synthetic */ boolean a(kqk kqk2, boolean bl2) {
        kqk2.kHa = bl2;
        return kqk2.kHa;
    }
}
