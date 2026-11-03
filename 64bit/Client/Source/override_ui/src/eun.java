// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: eun = the personal bank window. Source:
// Research/Decompiles/java_merged/eun.java (CFR 0.152) + eex.jT (the inventory window base), copied so the window gets a TAB BAR
// above the item area and can be resized:
//   row 1: tab buttons 1..N (the shown one marked; click = show it; drag a bank item onto one = move it there; with a search on,
//          the number of matches in each tab), "+" (buy the next tab: a confirm row with the price), places used and the gold of
//          the shown tab, the bank's total gold (every tab);
//   row 2: search box (Enter / Find: matches of every tab; the bank shows the matches of the shown tab), Sort (this tab), Sort all.
// Look: the game's own widgets - buttons in the game's button style (bcs.kDZ), the game's text input (bcs.kEo), the bar on the item
// area's own background (bcs.bzA), every button sized to its text (the game's font metrics, bcs.b(font, text)).
// Size: twice the old bank size by default, resizable with the game's resizable frame (bcs.byJ, the frame of the Options window:
// corner / edge grips) between MIN and the screen; the item grid reflows to the new width; the size is kept in
// %LOCALAPPDATA%\DFInfinite64\bank_window.txt (this client). Buttons only send "!bank ..." lines (DfUiBank).
import java.io.File;
import java.util.Iterator;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public final class eun
extends eex {
    static eun LIVE;
    static final int ROW = 30, GAP = 4, BAR = 4 + ROW + GAP + ROW + 6, MIN_W = 460, MIN_H = 260, KEY_ENTER = 13;
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    static String dfSearchText = "";
    static boolean dfAskBuy;
    private DfAdminSkin dfSk;
    private hfa dfRoot;
    private ids dfBar;
    private eio dfArea;
    private bpb dfSearch;
    private int dfBuilt = -1, dfW, dfH;
    private long dfSaveAt;
    private final hcz dfResized = new hcz() {
        public void w() {
            try {
                eun.this.dfLayout();
            } catch (Throwable t) {
                dkh.c(4, "DfBank", "bank window resize: " + t);
            }
        }
    };

    public eun(bcs bcs2) {
        super(bcs2, null, "INVENTORY_BANK", bcs2.byg.jZP, bcs2.byU, false, false, true, true, null);
        this.b(this.Ud.cN().aHN.kNY);
        LIVE = this;
    }

    @Override
    protected eio SZ() {
        SFSize c = this.dfContent();
        eio eio2 = new eio(this.Ud, null, new SFPoint(0, BAR), new SFSize(c.W, c.H - BAR), this.Ud.bzA, this.aBg(), null);
        return eio2;
    }

    /** the client area: the saved size, else twice the old bank (+ the bar), always on the screen */
    private SFSize dfContent() {
        SFSize scr = this.Ud.iqK.getSize();
        int w = this.bus.W * 2, h = this.bus.H * 2 + BAR;
        int[] saved = dfLoadSize();
        if (saved != null) {
            w = saved[0];
            h = saved[1];
        }
        w = Math.max(MIN_W, Math.min(w, scr.W - 60));
        h = Math.max(MIN_H, Math.min(h, scr.H - 80));
        return new SFSize(w, h);
    }

    @Override
    protected egc jT() {
        fkr frame = this.Ud.byJ;   // the game's resizable frame (corner / edge grips)
        SFSize inset = frame.ggb.iWk.Tl.bIy();
        SFSize content = this.dfContent();
        this.dfArea = this.SZ();
        SFSize sFSize = content.h(inset);
        SFSize scr = this.Ud.iqK.getSize();
        SFSize min = new SFSize(MIN_W, MIN_H).h(inset);
        SFSize max = new SFSize(Math.max(sFSize.W, scr.W), Math.max(sFSize.H, scr.H));
        SFRectangle r = new SFRectangle(SFPoint.ZERO, scr);
        r = r.newExpanded(-(r.W / 3), -(r.H / 3));
        SFPoint p = r.newRandomPoint(this.Ud.cN().aHG);
        SFPoint sFPoint = new SFPoint(Math.max(0, Math.min(p.X - sFSize.W / 2, scr.W - sFSize.W)), Math.max(0, Math.min(p.Y - sFSize.H / 2, scr.H - sFSize.H)));
        egc egc2 = new egc(this.Ud, (String)null, sFPoint, sFSize, frame, new et(min, max), new kfn(this.aBg().aDl()), new coz(this.cQu), new pi(true), new kwl(this.hasAttribute(256)));
        if (this.dfSk == null) this.dfSk = new DfAdminSkin(this.Ud);
        this.dfW = content.W;
        this.dfH = content.H;
        this.dfRoot = new hfa(this.Ud, null, SFPoint.ZERO, content, this.dfSk.panelTransparent);
        egc2.y(this.dfRoot);
        this.dfRoot.c(this.dfArea);
        this.dfRoot.aFQ().a(true, this.dfResized);   // the frame's grips resize the client area (kca.aCa -> j(rect))
        this.dfBar = null;
        this.dfSearch = null;
        this.dfBuildBar();
        return egc2;
    }

    /** the client area got a new size: the item area and the bar follow, the items reflow, the size is kept */
    void dfLayout() {
        if (this.dfRoot == null) return;
        int w = this.dfRoot.getWidth(), h = this.dfRoot.getHeight();
        if (w <= 0 || h <= 0 || (w == this.dfW && h == this.dfH)) return;
        this.dfW = w;
        this.dfH = h;
        if (this.dfArea != null) this.dfArea.j(new SFRectangle(0, BAR, w, Math.max(10, h - BAR)));
        this.dfBuildBar();
        DfUiBank.reflow();
        this.dfSaveAt = System.currentTimeMillis() + 1500;
    }

    /** every frame (DfUiBank.frame): a server answer rebuilds the bar; a finished resize is saved */
    static void dfPoll() {
        eun e = LIVE;
        if (e == null || e.dfRoot == null || !e.dfRoot.isInitialized()) return;
        if (e.dfRoot.getWidth() != e.dfW || e.dfRoot.getHeight() != e.dfH) e.dfLayout();
        if (e.dfBuilt != DfUiBank.version) e.dfBuildBar();
        if (e.dfSaveAt > 0 && System.currentTimeMillis() > e.dfSaveAt) {
            e.dfSaveAt = 0;
            dfSaveSize(e.dfW, e.dfH);
        }
    }

    // ---- the tab bar --------------------------------------------------------------------------------------------------------

    private int tw(String t) {
        try {
            return t == null || t.length() == 0 ? 0 : this.Ud.b(DfAdminSkin.font(14, 700), t).W;
        } catch (Throwable e) {
            return t.length() * 9;
        }
    }

    /** a button's width for its text with padding */
    private int bw(String t, int min) {
        return Math.max(min, this.tw(t) + 28);
    }

    private void dfBuildBar() {
        try {
            if (this.dfSearch != null) dfSearchText = DfAdminWindow.text(this.dfSearch);
            if (this.dfBar != null) this.dfBar.remove();
            this.dfSearch = null;
            this.dfBuilt = DfUiBank.version;
            int w = this.dfW;
            this.dfBar = new ids(this.Ud, null, SFPoint.ZERO, new SFSize(w, BAR), this.Ud.bzA);   // the item area's own background
            this.dfRoot.c(this.dfBar);
            this.rect(this.dfBar, 4, BAR - 3, w - 8, 1, this.dfSk.cardBg);
            boolean searching = DfUiBank.search.length() > 0;
            // row 1: tabs, +, places used
            String used = DfUiBank.used(DfUiBank.view) + " / " + DfUiBank.perTab + " places   " + DfUiBank.gold(DfUiBank.goldOf(DfUiBank.view)) + " gold here   (bank "
                    + DfUiBank.gold(DfUiBank.bankGold) + ")" + (DfUiBank.busy ? " ..." : "");   // [rev 3] each tab's own gold + the bank total
            int usedW = this.tw(used) + 8;
            int x = 4, y = 4;
            for (int t = 1; t <= DfUiBank.tabs; t++) {
                boolean sel = t == DfUiBank.view;
                String label = searching && DfUiBank.matches[t] > 0 ? t + " (" + DfUiBank.matches[t] + ")" : String.valueOf(t);
                int bw = this.bw(label, 38);
                bua face = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(bw, ROW), SFControlButton$Mode.Click, this.Ud.kDZ, label);
                this.dfBar.c(face);
                if (sel) this.rect(this.dfBar, x + 4, y + ROW - 4, bw - 8, 3, new SFColorRGBA(1.0f, 0.82f, 0.35f, 1.0f));   // the shown tab
                this.dfBar.c(new DfUiBankDrop(this.Ud, new SFPoint(x, y), new SFSize(bw, ROW), t));   // on top: clicks and drops
                x += bw + GAP;
            }
            if (DfUiBank.tabs < DfUiBank.maxTabs) {
                int pw = this.bw("+", 38);
                this.button(this.dfBar, x, y, pw, "+", new Act(1));
                x += pw + GAP;
            }
            this.label(this.dfBar, Math.max(x + 4, w - usedW - 4), y + 6, usedW, used);
            // row 2: the confirm row of a purchase, or search + sort
            y = 4 + ROW + GAP;
            if (dfAskBuy && DfUiBank.tabs < DfUiBank.maxTabs) {
                String q = "Buy tab " + (DfUiBank.tabs + 1) + " for " + DfUiBank.gold(DfUiBank.nextPrice) + " gold from your bank (" + DfUiBank.gold(DfUiBank.bankGold) + ")?";
                int b1 = this.bw("Buy", 70), b2 = this.bw("Cancel", 70);
                this.label(this.dfBar, 6, y + 6, w - b1 - b2 - 20, q);
                this.button(this.dfBar, w - b1 - b2 - 8, y, b1, "Buy", new Act(2));
                this.button(this.dfBar, w - b2 - 4, y, b2, "Cancel", new Act(3));
                return;
            }
            String findText = searching ? "Clear" : "Find";
            int fw = this.bw(findText, 60), sw = this.bw("Sort", 60), aw = this.bw("Sort all", 80);
            int ew = Math.max(80, w - 8 - fw - sw - aw - 3 * GAP);
            this.dfSearch = new bpb(this.Ud, null, new SFPoint(4, y), new SFSize(ew, ROW), this.Ud.kEo, 40);   // the game's text input
            this.dfSearch.Uy().iJ(dfSearchText);
            this.dfSearch.bTL().a(true, new Act(4), KEY_ENTER, SFKeyModifier.SetOfNone);
            this.dfBar.c(this.dfSearch);
            x = 4 + ew + GAP;
            this.button(this.dfBar, x, y, fw, findText, new Act(searching ? 5 : 4));
            x += fw + GAP;
            this.button(this.dfBar, x, y, sw, "Sort", new Act(6));
            x += sw + GAP;
            this.button(this.dfBar, x, y, aw, "Sort all", new Act(7));
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "tab bar: " + t);
        }
    }

    void dfAct(int kind) {
        if (this.dfSearch != null) dfSearchText = DfAdminWindow.text(this.dfSearch);
        switch (kind) {
            case 1:
                dfAskBuy = true;
                break;
            case 2:
                dfAskBuy = false;
                DfUiBank.send("!bank buy " + DfUiBank.nextPrice);
                break;
            case 3:
                dfAskBuy = false;
                break;
            case 4:
                DfUiBank.setSearch(dfSearchText);
                break;
            case 5:
                dfSearchText = "";
                DfUiBank.setSearch("");
                break;
            case 6:
                DfUiBank.send("!bank sort");
                break;
            case 7:
                DfUiBank.send("!bank sortall");
                break;
            default:
                return;
        }
        DfUiBank.version++;
    }

    final class Act
    implements hcz, kii {
        private final int kind;

        Act(int kind) {
            this.kind = kind;
        }

        public void w() {
            try {
                eun.this.dfAct(this.kind);
            } catch (Throwable t) {
                dkh.c(4, "DfBank", "tab bar action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    private void label(alc parent, int x, int y, int w, String s) {
        parent.c(new DfUiCrosshairWindow.Txt(this.Ud, new SFPoint(x, y), new SFSize(Math.max(1, w), 20), DfAdminSkin.text(14, 600, this.dfSk.text, false), s));
    }

    private void button(alc parent, int x, int y, int w, String text, hcz cb) {
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, ROW), SFControlButton$Mode.Click, this.Ud.kDZ, text);   // the game's button
        b.eB().a(true, cb);
        parent.c(b);
    }

    private void rect(alc parent, int x, int y, int w, int h, SFColorRGBA c) {
        DfUiOverlay r = new DfUiOverlay(this.Ud, new SFPoint(x, y), new SFSize(Math.max(1, w), Math.max(1, h)), FLAT);
        r.b(c);
        parent.c(r);
    }

    // ---- the remembered size (this client) -------------------------------------------------------------------------------------

    static File dfSizeFile() {
        String base = System.getenv("LOCALAPPDATA");
        if (base == null || base.length() == 0) base = System.getProperty("user.home") + File.separator + "AppData" + File.separator + "Local";
        return new File(base + File.separator + "DFInfinite64", "bank_window.txt");
    }

    static int[] dfLoadSize() {
        try {
            byte[] b = DfPrefsIO.readFile(dfSizeFile());
            if (b == null) return null;
            String s = new String(b, "UTF-8").trim();
            int x = s.indexOf('x');
            return x <= 0 ? null : new int[]{Integer.parseInt(s.substring(0, x).trim()), Integer.parseInt(s.substring(x + 1).trim())};
        } catch (Throwable t) {
            return null;
        }
    }

    static void dfSaveSize(int w, int h) {
        try {
            File f = dfSizeFile();
            f.getParentFile().mkdirs();
            DfPrefsIO.writeFile(f, (w + "x" + h + "\n").getBytes("UTF-8"));
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "bank window size: " + t);
        }
    }
}
