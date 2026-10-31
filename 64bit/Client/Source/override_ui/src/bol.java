// override_ui: rewritten main menu content (Source/notes/ui_overhaul.md, stage 2). The jar's bol is a two-column grid of
// text buttons on the parchment; this one is a flat icon strip: brand mark, one 32x32 icon per entry (the game's own
// main-menu icons), tooltips with the entry names, drag anywhere on the bar. Same 15 entries, same handlers, same
// constructor and cM() (the jar's callback classes cae/cal use them).
import java.util.ArrayList;
import java.util.LinkedList;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class bol
extends alc {
    public static final int BAR_H = 40;
    public static final int ICON = 32;
    public static final int GAP = 6;
    public static final int PAD = 8;
    /** room at the right end for the frame's sticky box and transparency slider (DfUiMenuFrame places them there) */
    public static final int RESERVED = 44;

    private final hcz cIH = new cae(this);
    private final hcz cII = new cal(this);
    private final att cIJ;
    private final att barMid;
    private final att barRight;
    private final att mark;
    private final ArrayList names = new ArrayList();
    private final ArrayList buttons = new ArrayList();

    public bol(bcs bcs2, String string, SFPoint sFPoint) {
        super(bcs2, string, sFPoint, SFSize.llm);
        amh amh2 = bcs2.cN();
        kcc k = bcs2.byg;
        ArrayList handlers = new ArrayList();
        ArrayList icons = new ArrayList();
        add(handlers, icons, eab.eVk, amh2.aHN.kNW.aEF, k.jZz);   // paperdoll
        add(handlers, icons, eab.eVq, amh2.aHN.kNV.aEF, k.jZq);   // backpack
        add(handlers, icons, eab.eVs, bcs2.bAd.fwf, k.jZC);       // skills
        add(handlers, icons, eab.eVu, bcs2.bAe.fwf, k.jZD);       // spells
        add(handlers, icons, eab.eVw, bcs2.bzR.fwf, k.jZw);       // journal
        add(handlers, icons, eab.eVy, bcs2.bzJ.fwf, k.jZt);       // clans
        add(handlers, icons, eab.eVm, bcs2.bAj.fwf, k.jZF);       // world map
        add(handlers, icons, eab.eVo, bcs2.bzT.fwf, k.jZx);       // minimap
        add(handlers, icons, eab.eVA, bcs2.bAo.fwf, k.jZA);       // player stats
        add(handlers, icons, eab.eVn, bcs2.bAh.fwf, k.jZE);       // vital stats
        add(handlers, icons, eab.eVp, bcs2.bAB.aEF, k.jZs);       // chat
        add(handlers, icons, eab.eVt, bcs2.bzP.fwf, k.jZv);       // hotbar
        add(handlers, icons, eab.eVx, bcs2.bzU.fwf, k.jZy);       // options
        add(handlers, icons, eab.eVr, bcs2.bzK.fwf, k.jZu);       // help
        add(handlers, icons, eab.eVz, this.cII, k.jZB);           // quit
        int n = this.names.size();
        int w = PAD + ICON + PAD + n * (ICON + GAP) - GAP + RESERVED;
        this.aJ(w, BAR_H);
        this.cIJ = new att((hnf)bcs2, (String)null, SFPoint.ZERO, new SFSize(8, BAR_H), new lzk(8, 40, "gui/dfui/hud/menubar_l.dds"));
        this.c(this.cIJ);
        this.barMid = new att((hnf)bcs2, (String)null, new SFPoint(8, 0), new SFSize(w - 16, BAR_H), new lzk(4, 40, "gui/dfui/hud/menubar_m.dds", true, true));
        this.c(this.barMid);
        this.barRight = new att((hnf)bcs2, (String)null, new SFPoint(w - 8, 0), new SFSize(8, BAR_H), new lzk(8, 40, "gui/dfui/hud/menubar_r.dds"));
        this.c(this.barRight);
        this.mark = new att((hnf)bcs2, (String)null, new SFPoint(PAD, (BAR_H - 32) / 2), new SFSize(32, 32), new lzk(32, 32, DfUiTheme.BRAND_MARK_32));
        this.c(this.mark);
        int x = PAD + ICON + PAD;
        for (int i = 0; i < n; i++) {
            jat b = new jat(this.fvt, null, new SFPoint(x, (BAR_H - ICON) / 2), new SFSize(ICON, ICON), SFControlButton$Mode.Click, bcs2.Tm, (eig)icons.get(i));
            b.eB().a(true, (hcz)handlers.get(i));
            this.c(b);
            this.buttons.add(b);
            x += ICON + GAP;
        }
    }

    private void add(ArrayList handlers, ArrayList icons, hbe name, hcz handler, eig icon) {
        this.names.add(name);
        handlers.add(handler);
        icons.add(icon);
    }

    protected final bcs cM() {
        return (bcs)this.fvt;
    }

    /**
     * Mouse routing. alc.eF() hands the mouse to the child under the pointer; the first version returned the drag
     * handler unconditionally, which swallowed every click on the icons (owner, 2026-10-21 18:10: "none of the buttons
     * work"). Buttons under the pointer get the mouse; the bar background (brand mark, gaps, ends) drags the window.
     */
    @Override
    protected gdn eF() {
        eqi child = this.a(this.aFW(), eqi.class);
        if (child instanceof jat) {
            return child.aGj();
        }
        return this.fvt.iqD;
    }

    /**
     * Press handler. [fix 2026-10-21 18:40] A press on an icon goes to the button (super.G() dispatches to the child);
     * only a press on the bar background starts the window drag. The first version always dragged, so no icon
     * ever received its click (owner: "clicking any of these buttons still does nothing").
     */
    @Override
    protected void G() {
        eqi child = this.a(this.aFW(), eqi.class);
        if (child instanceof jat) {
            super.G();
            return;
        }
        eqi parent = this.aFV();
        if (parent instanceof egc) {
            ((egc)parent).aBZ();
        } else {
            super.G();
        }
    }

    /** tooltip = the entry's name (what the old text buttons showed) */
    @Override
    protected void cK() {
        SFPoint p = this.aFW();
        for (int i = 0; i < this.buttons.size(); i++) {
            jat b = (jat)this.buttons.get(i);
            if (!this.a((eqi)b, p)) continue;
            LinkedList l = new LinkedList();
            l.add(new az(this.cM().dED, ((hbe)this.names.get(i)).h()));
            this.fvt.a(null, l);
            return;
        }
        super.cK();
    }
}
