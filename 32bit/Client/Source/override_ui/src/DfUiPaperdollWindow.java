// override_ui (paperdoll protections / penalties, 2026-10-22, Source/notes/ui_overhaul.md 6e): the Paperdoll window =
// the jar's window (eex.jT: frame, title, close, transparency, sticky) plus DfUiArmorPanel at its bottom, added in A()
// after the content (so it is drawn and hit on top). The window grows by the panel's height; the content (cif, the
// slots) keeps its place at the top (kca lays the content out to the client area: the slots are placed absolutely).
import java.util.LinkedList;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiPaperdollWindow
extends egc {
    private final SFSize base;          // the jar's window size (without the panel)
    private DfUiArmorPanel panel;
    private boolean added;

    public DfUiPaperdollWindow(bcs ud, SFPoint pos, SFSize size, fkr frame, hbe title, hcz close, boolean sticky) {
        super(ud, (String)null, pos, new SFSize(size.W, size.H + DfUiArmorPanel.height()), frame, new kfn(title), new coz(close), new pi(true), new kwl(sticky));
        this.base = size;
    }

    @Override
    protected void A() {
        super.A();
        if (!this.added) {
            this.added = true;
            int cx = this.getClientX(), cy = this.getClientY();
            int baseClientH = this.bWC().H - DfUiArmorPanel.height();
            this.panel = new DfUiArmorPanel((bcs)this.fvt, this, new SFPoint(cx, cy + baseClientH), this.bWC().W);
            this.c(this.panel);
        }
    }

    /** the panel opened / closed: the window follows */
    final void dfPanelResized() {
        this.e(new SFSize(this.base.W, this.base.H + DfUiArmorPanel.height()));
    }

    @Override
    protected void cK() {
        String[] lines = this.panel == null ? null : this.panel.hintAt(this, this.aFW());
        if (lines != null) {
            LinkedList l = new LinkedList();
            for (int i = 0; i < lines.length; i++) if (lines[i].length() > 0) l.add(new az(((bcs)this.fvt).dED, lines[i]));
            this.fvt.a(null, l);
            return;
        }
        super.cK();
    }
}
