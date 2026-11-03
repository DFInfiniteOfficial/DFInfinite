// override_ui [character creation rework 2026-10-31, round 2, Research/Notes/CHARACTER_CREATION_DESIGN.md step 5]: the appearance
// step of the character creator = the jar's cwn (Research/Decompiles/java_merged/cwn.java) restyled like the new race and gender
// screens: one options panel on the RIGHT (the character stands large on the left half: DfCharCreate's body camera):
//   * "Customize appearance" and the race; Body / Face view buttons (creator actions 4|40 / 4|41: the camera glides to the whole
//     body or closes on the face) and Random (a random choice for every feature, sent like the arrows do)
//   * Hair colour and Skin tone sliders (the game's colour sliders, bpa 1054 / 1053), then one row per feature of this race and
//     gender (the game's "n of m" selector hbu with its ktb arrows, 4|26); a face / hair edit glides the camera to the face,
//     the skin tone back to the body (ewh)
//   * Back (4|5: the character walks back to the gender step) and the green Next (4|4: the name step)
//   * the rotate slider under the character stays (fna.aRa)
// Round 3: the creator panel art (DfCcUi.PANEL) like the race and gender screens.
// The behaviour of every control is the original's; only the layout and the look are new. Members of the jar's cwn are kept.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class cwn
extends gra {
    private static final int PANEL_W = 470, PAD = 28, TOP = 160;
    /** (non-constant: gives the class the static initializer the jar's cwn has) */
    private static final long BUILT = System.currentTimeMillis();
    private boolean Initialized;
    private boolean efd = true;
    private Object[] efe;
    private SFSize cwU = new SFSize(240, 60);
    private SFSize cwV = new SFSize(0, 52);
    private SFSize os = new SFSize(24, 15);
    private final int eff;
    /** the feature selectors and their features (Random) */
    final java.util.List pickers = new java.util.ArrayList();
    final java.util.List features = new java.util.ArrayList();

    public cwn(fna fna2, String string, SFPoint sFPoint, Object[] objectArray, lzk lzk2) {
        super(fna2, string, cwn.at(fna2), cwn.size(fna2), DfCcUi.panelBackground());
        this.efe = objectArray;
        this.eff = (Integer)this.efe[0];
    }

    private static SFSize size(fna f) {
        SFSize s = f.iqK.getSize();
        return new SFSize(PANEL_W, Math.max(420, s.H - 40 - 80));
    }

    private static SFPoint at(fna f) {
        SFSize s = f.iqK.getSize();
        return new SFPoint(Math.max(0, s.W - PANEL_W - 40), 40);
    }

    @Override
    protected void A() {
        super.A();
        this.Initialized = true;
        this.gt();
    }

    private void gt() {
        fna f = this.OV();
        SFSize box = cwn.size(f);
        this.c(DfCcUi.panel(f, 0, 0, box.W, box.H));   // the 9-slice panel, below everything else
        SFColorRGBA c = DfUiTheme.TEXT;
        evp titleStyle = new ilv(DfUiTheme.font(22, 700), c, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        evp subStyle = new ilv(DfUiTheme.font(14, 600), DfUiTheme.TEXT_ACCENT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        int tH = DfCcUi.textBox(f, 22, 700), sH = DfCcUi.textBox(f, 14, 600);
        this.c(new dck(f, "", new SFPoint(PAD, 20), new SFSize(box.W - 2 * PAD, tH), titleStyle, "Customize appearance"));
        int ri = DfCharCreate.index(this.eff);
        this.c(new dck(f, "", new SFPoint(PAD, 20 + tH), new SFSize(box.W - 2 * PAD, sH), subStyle, ri >= 0 ? DfCharCreate.NAMES[ri] : ""));
        int bw = (box.W - 2 * PAD - 2 * 12) / 3;
        this.c(DfCcUi.button(f, PAD, 28 + tH + sH, bw, 44, DfCcUi.small(f), "Body", new DfCcUi.Send(f, 4 << 8 | 40)));
        this.c(DfCcUi.button(f, PAD + bw + 12, 28 + tH + sH, bw, 44, DfCcUi.small(f), "Face", new DfCcUi.Send(f, 4 << 8 | 41)));
        this.c(DfCcUi.button(f, PAD + 2 * (bw + 12), 28 + tH + sH, bw, 44, DfCcUi.small(f), "Random", new DfCcUi.Randomize(this)));
        int rows = 2;
        for (int i = 0; i < this.efe.length; i++) {
            if (this.efe[i] instanceof ach) rows++;
        }
        int bottom = box.H - PAD - 56 - 16;
        int rowH = Math.max(40, Math.min(54, (bottom - TOP) / Math.max(1, rows)));
        int labelW = 168, ctrlX = PAD + labelW, ctrlW = box.W - ctrlX - PAD;
        evp labelStyle = new ilv(DfUiTheme.font(15, 600), c, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        int y = Math.max(TOP, 28 + tH + sH + 44 + 20);
        this.a(PAD, y, ctrlW, rowH, "Hair colour", new bpa(this, 1054), igs.iRV[this.eff], cvh.eba[this.eff]);
        y += rowH;
        this.a(PAD, y, ctrlW, rowH, "Skin tone", new bpa(this, 1053), igs.iRU[this.eff], cvh.eaZ[this.eff]);
        y += rowH;
        for (int i = 0; i < this.efe.length; i++) {
            if (!(this.efe[i] instanceof ach)) continue;
            ach a = (ach)this.efe[i];
            this.c(new dck(f, "", new SFPoint(PAD, y), new SFSize(labelW, rowH), labelStyle, a.getDisplayName().trim()));
            ktb prev = new ktb(this, a.sc(), false, a.sf());
            ktb next = new ktb(this, a.sd(), true, a.sf());
            int n7 = a.getSelectionCount();
            int n8 = a.se();
            int ch = Math.min(36, rowH - 8);
            hbu sel = new hbu(f, new SFRectangle(ctrlX, y + (rowH - ch) / 2, ctrlW, ch), prev, next, this.f(n8, n7), false);
            prev.a(sel);
            next.a(sel);
            sel.yD(n8);
            sel.yE(n7);
            this.c(sel);
            this.pickers.add(sel);
            this.features.add(a);
            y += rowH;
        }
        if (this.features.isEmpty()) {
            this.c(new dck(f, "", new SFPoint(PAD, y), new SFSize(box.W - 2 * PAD, 40), labelStyle, imk.iWx.h()));
        }
        DfCcUi.Send back = new DfCcUi.Send(f, 4 << 8 | 5);
        back.hideFirst = new eqi[]{this};
        this.c(DfCcUi.button(f, PAD, box.H - PAD - 56, 150, 56, DfCcUi.glass(f), "Back", back));
        this.c(DfCcUi.button(f, box.W - PAD - 220, box.H - PAD - 56, 220, 56, DfCcUi.go(f), "Next", new DfCcUi.Send(f, 4 << 8 | 4)));
        // [2026-10-31] drag the character to spin it, wheel to zoom (DfCcPad / DfCcDesktop); the rotate slider is gone
        SFSize scr = f.iqK.getSize();
        SFPoint at = cwn.at(f);
        int padW = Math.max(200, at.X - 24), hintH = DfCcUi.textBox(f, 13, 600);
        f.giY.c(new DfCcPad(f, 0, 120, padW, Math.max(200, scr.H - 120 - 40 - hintH)));
        evp hintStyle = new ilv(DfUiTheme.font(13, 600), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        f.giY.c(new dck(f, "", new SFPoint(0, scr.H - 32 - hintH), new SFSize(padW, hintH), hintStyle, "Drag to turn   |   Mouse wheel to zoom"));
    }

    private String f(int n2, int n3) {
        return "" + (n2 + 1) + " " + imk.iXe.h() + " " + (n3 + 1);
    }

    /** a colour slider row: label + the game's colour slider (n4 = control width, n5 = row height) */
    private void a(int n2, int n3, int n4, int n5, String string, bpa bpa2, String string2, lzk lzk2) {
        fna f = this.OV();
        evp labelStyle = new ilv(DfUiTheme.font(15, 600), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.c(new dck(f, "", new SFPoint(n2, n3), new SFSize(168, n5), labelStyle, string));
        kxs k = new kxs(new gyk(f.cvK, SFDimension.HORIZONTAL, f.kCZ.aqV, lzk2, f.kCZ.aqX, SFColorRGBA.COLORSHIFT_NEUTRAL, f.kCZ.aqZ, f.kCZ.ara), kns.pl(string2));
        hrr slider = new hrr(f, "", new SFPoint(n2 + 168, n3 + (n5 - 16) / 2), new SFSize(n4, 16), k, new SFColorRGBA(0.5f, 0.5f, 0.5f, 1.0f), bpa2);
        bpa2.a(slider);
        this.c(slider);
    }

    /** Random: a random choice for every feature selector, sent as the arrows send it (ktb: 4|26) */
    void randomize() {
        fna f = this.OV();
        java.util.Random rnd = new java.util.Random();
        for (int i = 0; i < this.pickers.size(); i++) {
            hbu sel = (hbu)this.pickers.get(i);
            ach a = (ach)this.features.get(i);
            int max = sel.bnQ();
            int idx = max <= 0 ? 0 : rnd.nextInt(max + 1);
            sel.yD(idx);
            sel.id(this.f(idx, max));
            bdg m = (bdg)f.fbb.fq.kyT.bR(14341);
            m.he(1050);
            hcb h = new hcb();
            h.h(idx);
            h.ai(a.sf());
            m.a(new hcb[]{h});
            m.hD(bvd.cZq);
            f.fbb.fq.kyU.l(m);
        }
    }

    protected final fna OV() {
        return (fna)this.fvt;
    }

    @Override
    protected void B() {
        super.B();
        this.Initialized = false;
    }

    private fna OT() {
        return (fna)this.fvt;
    }

    private static lty d(lzk lzk2) {
        return new lty(lzk2, SFColorRGBA.COLORSHIFT_NEUTRAL);
    }

    public boolean akX() {
        return this.efd;
    }

    public void eX(boolean bl2) {
        this.efd = bl2;
    }

    static /* synthetic */ String a(cwn cwn2, int n2, int n3) {
        return cwn2.f(n2, n3);
    }

    static /* synthetic */ fna a(cwn cwn2) {
        return cwn2.OT();
    }
}
