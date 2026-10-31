// override_ui (action bar): a dark rounded text badge (3-piece gui/dfui/hud/keybadge_l/m/r + shadowed text), the look
// of the key labels, used on slots for the stack count and the list pip. Not a component itself: it adds four
// click-through children to a parent and moves / sizes them together.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiBadge {
    static final lzk L = new lzk(4, 16, "gui/dfui/hud/keybadge_l.dds", false, true);
    static final lzk M = new lzk(4, 16, "gui/dfui/hud/keybadge_m.dds", true, true);
    static final lzk R = new lzk(4, 16, "gui/dfui/hud/keybadge_r.dds", false, true);

    private final bcs gui;
    private final DfUiOverlay l, m, r;
    private final DfUiText text;
    private final dhe font;
    public final int h;
    private String shown = "";
    private int w = 8;

    public DfUiBadge(bcs gui, alc parent, int pt) {
        this.gui = gui;
        this.font = DfUiTheme.font(pt, 700);
        this.h = pt + 5;
        this.l = new DfUiOverlay(gui, SFPoint.ZERO, new SFSize(4, this.h), L);
        this.m = new DfUiOverlay(gui, SFPoint.ZERO, new SFSize(1, this.h), M);
        this.r = new DfUiOverlay(gui, SFPoint.ZERO, new SFSize(4, this.h), R);
        this.text = new DfUiText(gui, SFPoint.ZERO, new SFSize(8, this.h), this.font, DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
        parent.c(this.l);
        parent.c(this.m);
        parent.c(this.r);
        parent.c(this.text);
        this.hide();
    }

    /** width the badge needs for this text */
    public int widthFor(String t) {
        if (t == null || t.length() == 0) return 0;
        return Math.max(this.h, this.gui.b(this.font, t).W + 6);
    }

    /** show text at (x, y) (top-left of the badge) in this colour */
    public void show(String t, int x, int y, SFColorRGBA colour) {
        int bw = this.widthFor(t);
        if (bw == 0) {
            this.hide();
            return;
        }
        this.w = bw;
        this.l.x(new SFPoint(x, y));
        this.m.x(new SFPoint(x + 4, y));
        this.m.e(new SFSize(Math.max(1, bw - 8), this.h));
        this.r.x(new SFPoint(x + bw - 4, y));
        this.text.x(new SFPoint(x, y));
        this.text.e(new SFSize(bw, this.h));
        if (!t.equals(this.shown)) {
            this.shown = t;
            this.text.D(t);
        }
        this.text.a(colour, DfUiText.SHADOW);
        this.l.ht(false); this.m.ht(false); this.r.ht(false); this.text.ht(false);
    }

    public void hide() {
        this.l.ht(true); this.m.ht(true); this.r.ht(true); this.text.ht(true);
    }

    public void remove() {
        this.l.remove(); this.m.remove(); this.r.remove(); this.text.remove();
    }
}
