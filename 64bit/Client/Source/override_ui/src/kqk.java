// override_ui [character creation rework 2026-10-31, Research/Notes/CHARACTER_CREATION_DESIGN.md step 1]: the race step of the
// character creator = the jar's kqk rebuilt as "Pick a race":
//   * the title and SIX RACE TABS in a row at the top on one translucent panel (Human, Dwarf, Alfar, Mahirim, Mirdain, Ork); the
//     selected tab in bright text with a gold underline, the others dimmed; a click picks that race (creator action 2|6..11)
//   * a description panel at the bottom (this panel): the race emblem on the left, the title, the lore, the allies / enemies
//     below it, the green "Choose <race>" button on the right (2|4: the chosen one walks forward)
//   * the six male models stand in a line behind it (ewh + DfCharCreate)
// Round 3 (owner: "the buttons and the cut-off text"): the panel is sized to the text of each race (the largest of 15 / 14 / 13 pt
// that fits, never clipped mid-line), allies / enemies always under the lore, tabs on a backing panel with a gold underline.
// The old arrow selector (jty + feo) and the Back / Next pair (jyi) are gone; the fields stay (the jar's other classes may
// reach them), unused. Without the line-up (DfCharCreate.active false) a race tab browses there with the old arrow action.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class kqk
extends gra {
    private static final int TAB_GAP = 8;
    private static final int TAB_H = 52;
    private static final int PAD = 28;
    private static final int EMBLEM = 98;   // the emblem art size (att does not scale)
    private static final int GO_W = 264, GO_H = 56;
    private dck erY;
    private dck erZ;
    private jty esa;
    private jyi esb;
    private boolean kHa = true;
    private att kHb;
    private dck kHc;
    private final fna owner;
    private final bua[] races = new bua[6];
    private final int[] tabX = new int[6];
    private int tabY;
    private int tabW;
    private att underline;
    private bua backing;
    private bua bg;
    private dck title;
    private bua choose;
    /** the race shown (1..6), 0 = none yet */
    int race = 0;

    public kqk(fna fna2, SFPoint sFPoint) {
        super(fna2, "", kqk.boxAt(fna2, 260), kqk.boxSize(fna2, 260), DfCcUi.panelBackground());
        this.owner = fna2;
        this.bg = DfCcUi.panel(fna2, 0, 0, kqk.boxSize(fna2, 260).W, 260);   // the 9-slice panel, below everything else
        this.c(this.bg);
        SFSize scr = fna2.iqK.getSize();
        SFColorRGBA c = DfUiTheme.TEXT;
        // title and race tabs on one translucent panel at the top of the desktop
        evp heading = new ilv(DfUiTheme.font(24, 700), c, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
        this.tabW = Math.max(110, Math.min(172, (scr.W - 120 - 5 * TAB_GAP) / 6));
        int total = 6 * this.tabW + 5 * TAB_GAP;
        int x0 = (scr.W - total) / 2;
        int top = x0 - 24 < 296 ? 96 : 20;   // clear of the 256 x 64 wordmark in the top-left corner
        int titleH = DfCcUi.textBox(fna2, 24, 700);
        this.backing = DfCcUi.panel(fna2, x0 - 24, top, total + 48, 20 + titleH + 6 + TAB_H + 20);
        fna2.giY.c(this.backing);
        this.title = new dck(fna2, "", new SFPoint(x0, top + 20), new SFSize(total, titleH), heading, "Pick a race");
        fna2.giY.c(this.title);
        this.tabY = top + 20 + titleH + 6;
        for (int i = 0; i < 6; i++) {
            this.tabX[i] = x0 + i * (this.tabW + TAB_GAP);
            bua b = DfCcUi.button(fna2, this.tabX[i], this.tabY, this.tabW, TAB_H, DfCcUi.tab(fna2), DfCharCreate.NAMES[i], new DfCcUi.Race(fna2, this, i));
            fna2.giY.c(b);
            this.races[i] = b;
        }
        this.underline = DfCcUi.underline(fna2);
        fna2.giY.c(this.underline);
        // the description panel (this): emblem | title, lore, allies / enemies | Choose
        evp nameStyle = new ilv(DfUiTheme.font(24, 700), c, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
        this.kHb = new att((hnf)fna2, (String)null, new SFPoint(PAD, PAD), new SFSize(EMBLEM, EMBLEM), cvh.ebb[1]);
        this.c(this.kHb);
        this.erY = new dck(fna2, "", new SFPoint(PAD, PAD), new SFSize(100, 34), nameStyle, "");
        this.c(this.erY);
        this.erZ = new dck(fna2, "", new SFPoint(PAD, PAD), new SFSize(100, 100), kqk.lore(15), "");
        this.c(this.erZ);
        this.kHc = new dck(fna2, "", new SFPoint(PAD, PAD), new SFSize(100, 40), kqk.allies(13), "");
        this.c(this.kHc);
        DfCcUi.Send go = new DfCcUi.Send(fna2, 2 << 8 | 4);
        this.choose = DfCcUi.button(fna2, PAD, PAD, GO_W, GO_H, DfCcUi.go(fna2), "Choose", go);
        this.c(this.choose);
        eqi[] all = new eqi[6 + 4];
        for (int i = 0; i < 6; i++) {
            all[i] = this.races[i];
        }
        all[6] = this.underline;
        all[7] = this.title;
        all[8] = this.backing;
        all[9] = this;
        go.hideFirst = all;
    }

    private static evp lore(int pt) {
        return new hbq(DfUiTheme.font(pt, 400), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
    }

    private static evp allies(int pt) {
        return new hbq(DfUiTheme.font(pt, 400), DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
    }

    private static SFSize boxSize(fna f, int h) {
        SFSize s = f.iqK.getSize();
        return new SFSize(Math.max(720, Math.min(1180, s.W - 80)), h);
    }

    private static SFPoint boxAt(fna f, int h) {
        SFSize s = f.iqK.getSize();
        SFSize b = kqk.boxSize(f, h);
        return new SFPoint((s.W - b.W) / 2, Math.max(160, s.H - h - 28));
    }

    private static lty OU() {
        return DfCcUi.panelBackground();
    }

    @Override
    protected void A() {
        super.A();
    }

    public void a(gcz gcz2) {
        int r = igs.nz(gcz2.bbu());
        this.race = r;
        if (r >= 0 && r < cvh.ebb.length) {
            this.kHb.b(cvh.ebb[r]);
        }
        this.erY.D(gcz2.bbX());
        this.erZ.D(gcz2.getDescription());
        this.kHc.D(gcz2.bbY());
        int sel = DfCharCreate.index(r);
        for (int i = 0; i < 6; i++) {
            this.races[i].s(i == sel ? DfCcUi.WHITE : DfUiTheme.TEXT_DIM);
        }
        if (sel >= 0) {
            this.underline.f(this.tabX[sel] + 14, this.tabY + TAB_H - 14, this.tabW - 28, 12);
        } else {
            this.underline.f(-8000, -8000, 1, 1);
        }
        this.choose.setText(sel >= 0 ? "Choose " + DfCharCreate.NAMES[sel] : "Choose");
        this.layout();
    }

    /** sizes the panel to this race's text: the largest lore size that fits in at most 40 % of the screen, never clipped */
    private void layout() {
        fna f = this.owner;
        SFSize scr = f.iqK.getSize();
        int w = kqk.boxSize(f, 0).W;
        int textX = PAD + EMBLEM + 28;
        int textW = w - textX - PAD - GO_W - 32;
        int maxH = Math.max(240, (int)(scr.H * 0.40));
        int[] sizes = {15, 14, 13};
        int nameH = DfCcUi.textBox(f, 24, 700);
        int loreY = PAD + nameH + 8, loreH = 0, allyY = 0, allyH = 0, h = 0;
        for (int k = 0; k < sizes.length; k++) {
            int pt = sizes[k];
            this.erZ.a(kqk.lore(pt));
            this.kHc.a(kqk.allies(pt - 2));
            this.erZ.f(textX, loreY, textW, 4000);
            this.kHc.f(textX, 0, textW, 4000);
            int lh = DfCcUi.lineHeight(f, pt, 400), ah = DfCcUi.lineHeight(f, pt - 2, 400);
            int ll = Math.max(this.erZ.getLineCount(), DfCcUi.lines(f, DfUiTheme.font(pt, 400), this.erZ.getText(), textW - 10));
            int al = Math.max(this.kHc.getLineCount(), DfCcUi.lines(f, DfUiTheme.font(pt - 2, 400), this.kHc.getText(), textW - 10));
            loreH = Math.max(1, ll) * lh + 4;
            allyH = Math.max(1, al) * ah + 4;
            allyY = loreY + loreH + 16;
            h = Math.max(PAD + EMBLEM + PAD + GO_H + 12, allyY + allyH + PAD);
            if (h <= maxH) break;
        }
        this.erY.f(textX, PAD - 4, textW + GO_W, nameH);
        this.erZ.f(textX, loreY, textW, loreH);
        this.kHc.f(textX, allyY, textW, allyH);
        this.kHb.f(PAD, PAD, EMBLEM, EMBLEM);
        this.choose.f(w - PAD - GO_W, h - PAD - GO_H, GO_W, GO_H);
        SFPoint at = kqk.boxAt(f, h);
        this.bg.f(0, 0, w, h);
        this.f(at.X, at.Y, w, h);
    }

    public void fn(boolean bl2) {
        this.kHa = true;   // the race screen stays usable while the camera glides (ewh ignores input during walks)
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
