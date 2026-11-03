// override_ui [character creation rework 2026-10-31, Research/Notes/CHARACTER_CREATION_DESIGN.md step 3]: the gender step of the
// character creator = the jar's dhx (Research/Decompiles/java_merged/dhx.java) rebuilt:
//   * "Choose a gender" at the top on a translucent panel; a "Male" tab above the male model and a "Female" tab above the female,
//     each on its own small panel, placed by projecting a point over each model's head through the creator camera
//     (DfCharCreate.project); the selected one bright with the gold underline (as the race tabs); a click picks it (3|6 / 3|7)
//   * a bar at the bottom (this panel) with Back (3|5: back to the race line) and the green "Choose selected gender" (3|4: the
//     chosen one walks to the camera, then the appearance screen opens)
// Round 4: Male / Female on one line (the taller head + a margin); "Choose Male" / "Choose Female" sized to its text; Back and the
// primary the same height, centred in the bar.
// The arrow selector (jty), Back / Next pair (jyi), gender picture and rotate slider of the original are gone; the fields stay.
// fna drives it as before: gA(name) and fo(male?) after every gender change, fn(enabled) around camera glides.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class dhx
extends gra {
    private static final int BW = 168, BH = 52, BAR_H = 56;
    private dck erY;
    private dck erZ;
    private jty esa;
    private jyi esb;
    private boolean esc = true;
    private att esd;
    private final bua[] pick = new bua[2];
    private final bua[] backs = new bua[2];
    private bua ring;
    private bua choose;
    private final int[] px = new int[2], py = new int[2];
    /** the gender shown: 1 male, 2 female */
    int gender = 1;

    public dhx(fna fna2, SFPoint sFPoint) {
        super(fna2, "", dhx.boxAt(fna2), dhx.boxSize(), DfCcUi.panelBackground());
        SFSize scr = fna2.iqK.getSize();
        SFSize box = dhx.boxSize();
        this.c(DfCcUi.panel(fna2, 0, 0, box.W, box.H));   // the 9-slice bar, below its buttons
        evp heading = new ilv(DfUiTheme.font(24, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        int titleBoxH = DfCcUi.textBox(fna2, 24, 700) + 24;
        bua titleBack = DfCcUi.panel(fna2, (scr.W - 420) / 2, 20, 420, titleBoxH);
        fna2.giY.c(titleBack);
        this.erY = new dck(fna2, "", new SFPoint((scr.W - 420) / 2, 20), new SFSize(420, titleBoxH), heading, "Choose a gender");
        fna2.giY.c(this.erY);
        String[] label = {"Male", "Female"};
        DfCharCreate cc = DfCharCreate.current;
        // both tabs on ONE line: centred over each model's x, at the height of the taller head plus a margin
        int[][] at = new int[2][];
        for (int i = 0; i < 2; i++) {
            if (cc != null) {
                at[i] = cc.project(cc.gender(0), cc.genderHead(i + 1), scr.W, scr.H);
            }
            if (at[i] == null) {
                at[i] = new int[]{scr.W / 2 + (i == 0 ? -1 : 1) * (int)(scr.W * 0.12), (int)(scr.H * 0.2)};
            }
        }
        int rowY = Math.max(20 + titleBoxH + 16, Math.min(scr.H / 2, Math.min(at[0][1], at[1][1]) - BH));
        for (int i = 0; i < 2; i++) {
            int x = Math.max(16, Math.min(scr.W - BW - 16, at[i][0] - BW / 2));
            int y = rowY;
            this.px[i] = x;
            this.py[i] = y;
            this.backs[i] = DfCcUi.panel(fna2, x - 6, y - 4, BW + 12, BH + 8);
            fna2.giY.c(this.backs[i]);
            bua b = DfCcUi.button(fna2, x, y, BW, BH, DfCcUi.tab(fna2), label[i], new DfCcUi.Gender(fna2, this, i + 1));
            fna2.giY.c(b);
            this.pick[i] = b;
        }
        this.ring = DfCcUi.ringButton(fna2);
        fna2.giY.c(this.ring);
        this.esd = DfCcUi.underline(fna2);
        fna2.giY.c(this.esd);
        // the bottom bar: Back left, the primary right, both BAR_H tall and centred (drop-in safe for the premium button art)
        DfCcUi.Send back = new DfCcUi.Send(fna2, 3 << 8 | 5);
        bua bb = DfCcUi.button(fna2, 24, (box.H - BAR_H) / 2, 170, BAR_H, DfCcUi.glass(fna2), "Back", back);
        this.c(bb);
        DfCcUi.Send go = new DfCcUi.Send(fna2, 3 << 8 | 4);
        int goW = Math.max(240, DfCcUi.textWidth(fna2, 17, 700, "Choose Female") + 72);   // sized to its longest text
        this.choose = DfCcUi.button(fna2, box.W - 24 - goW, (box.H - BAR_H) / 2, goW, BAR_H, DfCcUi.go(fna2), "Choose Male", go);
        this.c(this.choose);
        eqi[] all = {this.pick[0], this.pick[1], this.backs[0], this.backs[1], this.ring, this.esd, this.erY, titleBack, this};
        back.hideFirst = all;
        go.hideFirst = all;
        this.mark();
    }

    private static SFSize boxSize() {
        return new SFSize(680, 96);
    }

    private static SFPoint boxAt(fna f) {
        SFSize s = f.iqK.getSize();
        SFSize b = dhx.boxSize();
        return new SFPoint((s.W - b.W) / 2, Math.max(200, s.H - b.H - 28));
    }

    private static lty OU() {
        return DfCcUi.panelBackground();
    }

    private void mark() {
        int i = this.gender == 2 ? 1 : 0;
        this.pick[i].s(DfCcUi.WHITE);
        this.pick[1 - i].s(DfUiTheme.TEXT_DIM);
        this.ring.f(this.px[i] - 4, this.py[i] - 3, BW + 8, BH + 6);
        this.esd.f(this.px[i] + 14, this.py[i] + BH - 14, BW - 28, 12);
        this.choose.setText(this.gender == 2 ? "Choose Female" : "Choose Male");
    }

    @Override
    protected void A() {
        super.A();
    }

    @Override
    protected void B() {
        super.B();
    }

    public void fn(boolean bl2) {
        // stays usable: ewh ignores input while a walk runs
    }

    public void gA(String string) {
        // the gender name; the tabs already say it
    }

    public void fo(boolean bl2) {
        this.esc = bl2;
        this.gender = bl2 ? 1 : 2;
        this.mark();
    }

    protected final fna OV() {
        return (fna)this.fvt;
    }
}
