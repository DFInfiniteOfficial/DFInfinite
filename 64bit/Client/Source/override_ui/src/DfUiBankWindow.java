// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: the bank tools window. It opens by itself next to the game's
// bank window while the bank is open and closes with it. Built in the /admin skin like the Auction House window.
//  - tab buttons 1..N (the selected one lit, places used underneath): click = show that tab in the bank window; drag a bank item onto
//    a tab = move it there. "+" buys the next tab (a confirm row with the price; the gold comes from the bank).
//  - search: matching items of EVERY tab, with the tab they are in (click a result = go to that tab); while a search is on, the bank
//    window shows only the matches of the selected tab.
//  - Sort this tab: partial stacks merged, items in category / type / value order. Sort all tabs: every category on its own tab(s)
//    when there are enough tabs, else in category order. The server does the stacking and the tab changes.
// Every button only sends a request line; the server answers and the window rebuilds itself (DfUiBank.version).
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;

public final class DfUiBankWindow
extends eqn {
    static final int KEY_ESC = 27, KEY_ENTER = 13, FIELD_H = 30, PAD = 12, W = 320, H = 520, ROW_H = 24, VP_CHROME = 34;
    static final int A_CLOSE = 0, A_PLUS = 1, A_BUY = 2, A_NOBUY = 3, A_FIND = 4, A_CLEAR = 5, A_SORT = 6, A_SORTALL = 7, A_ROW = 8;
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    private static DfUiBankWindow instance;
    static boolean askBuy, closedByUser;
    static String searchText = "";

    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private int builtVersion = -1;
    private final List hints = new ArrayList();
    private final List rowTabs = new ArrayList();
    private bpb searchEdit;
    private cvv listView;
    private SFPoint anchor;

    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiBankWindow.this.aGQ()) {
                closedByUser = true;
                DfUiBankWindow.this.hA(false);
            }
            return true;
        }
    };

    private DfUiBankWindow(bcs ud) {
        super(ud, null, "DFUI_BANKTABS", 277, null);
        this.sk = new DfAdminSkin(ud);
    }

    /** every frame (DfUiBank.frame): open next to the bank window while it is open, follow it, rebuild on news */
    static void poll(bcs ud, eio bank) {
        try {
            if (bank == null) {
                closedByUser = false;
                askBuy = false;
                if (instance != null && instance.aGQ()) instance.hA(false);
                return;
            }
            if (ud == null) return;
            if (instance == null || instance.Ud != ud) instance = new DfUiBankWindow(ud);
            SFPoint at = place(ud, bank);
            if (!instance.aGQ()) {
                if (closedByUser) return;
                instance.anchor = at;
                instance.hA(true);
                return;
            }
            if (at != null && instance.win != null && (instance.anchor == null || !at.equals(instance.anchor))) {
                instance.anchor = at;
                instance.win.x(at);
            }
            if (instance.builtVersion != DfUiBank.version) instance.rebuild();
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "window: " + t);
        }
    }

    /** right of the bank window (left of it when there is no room) */
    static SFPoint place(bcs ud, eio bank) {
        eqi w = bank;
        for (int i = 0; i < 12 && w != null && !(w instanceof egc); i++) w = w.aFV();
        if (!(w instanceof egc)) return null;
        SFPoint p = w.aFX();
        int sw = ud.iqK.getWidth();
        int x = p.X + w.getWidth() + 4;
        if (x + W > sw) x = Math.max(0, p.X - W - 4);
        return new SFPoint(x, Math.max(0, p.Y));
    }

    static void tabClicked(int tab) {
        askBuy = false;
        DfUiBank.switchTab(tab);
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiBankWindow.this.Ud, (String) null, pos, size, DfUiBankWindow.this.sk.windowFrame);
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiBankWindow.this.hints;
            for (int i = 0; i + 1 < h.size(); i += 2) {
                eqi c = (eqi) h.get(i);
                boolean hit;
                try {
                    hit = c.isInitialized() && c.contains(c.b(this, p));
                } catch (Throwable t) {
                    hit = false;
                }
                if (hit) {
                    String[] lines = (String[]) h.get(i + 1);
                    LinkedList l = new LinkedList();
                    for (int k = 0; k < lines.length; k++) l.add(new az(((bcs) this.fvt).dED, lines[k]));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    // ---- build -----------------------------------------------------------------------------------------------------------

    protected egc jT() {
        this.hints.clear();
        this.rowTabs.clear();
        this.builtVersion = DfUiBank.version;
        this.searchEdit = null;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        SFSize size = new SFSize(W, H);
        SFPoint pos = this.anchor != null ? this.anchor : new SFPoint(40, 80);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 200, barH, this.sk.title, "Bank tabs");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "It opens again with the bank."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int cw = client.W - 2 * PAD, ch = client.H;
        try {
            this.build(cw, ch);
        } catch (Throwable t) {
            dkh.c(4, "DfBank", "build: " + t);
            this.text(this.root, PAD, 10, cw, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private void build(int cw, int ch) {
        int y = 8;
        List res = DfUiBank.results();
        boolean searching = DfUiBank.search.length() > 0;
        int[] hits = DfUiBank.matchCounts(res);
        // tab buttons: 5 per row
        int bw = (cw - 4 * 6) / 5, bh = 44;
        int n = DfUiBank.tabs + (DfUiBank.tabs < DfUiBank.maxTabs ? 1 : 0);
        for (int i = 0; i < n; i++) {
            int x = PAD + (i % 5) * (bw + 6), yy = y + (i / 5) * (bh + 6);
            int tab = i + 1;
            if (tab > DfUiBank.tabs) {
                bua plus = this.button(this.root, x, yy, bw, bh, this.sk.btnSecondaryCard, "+", new Act(A_PLUS, 0));
                this.hint(plus, new String[]{"Buy tab " + tab, DfUiBank.gold(DfUiBank.nextPrice) + " gold from your bank", "Every tab is a full bank page (" + DfUiBank.perTab + " places)."});
                continue;
            }
            boolean sel = tab == DfUiBank.view;
            this.card(this.root, x, yy, bw, bh, sel);
            if (sel) this.rect(this.root, x + 2, yy + 2, bw - 4, bh - 4, this.sk.cardBg);
            this.text(this.root, x, yy + 3, bw, 20, sel ? this.centered(18) : this.centered(16), String.valueOf(tab));
            String sub = searching ? (hits[tab] > 0 ? hits[tab] + " found" : "-") : DfUiBank.used(tab) + "/" + DfUiBank.perTab;
            this.text(this.root, x, yy + 23, bw, 18, searching && hits[tab] > 0 ? this.small(true) : this.small(false), sub);
            DfUiBankDrop d = new DfUiBankDrop(this.Ud, new SFPoint(x, yy), new SFSize(bw, bh), tab);
            this.root.c(d);
            this.hint(d, new String[]{"Tab " + tab + (sel ? " (shown)" : ""), DfUiBank.used(tab) + " of " + DfUiBank.perTab + " places used",
                "Click: show this tab. Drag a bank item here: move it to this tab."});
        }
        y += ((n + 4) / 5) * (bh + 6) + 2;
        if (askBuy && DfUiBank.tabs < DfUiBank.maxTabs) {
            this.card(this.root, PAD, y, cw, 70, true);
            this.text(this.root, PAD + 8, y + 6, cw - 16, 22, this.sk.body, "Buy tab " + (DfUiBank.tabs + 1) + " for " + DfUiBank.gold(DfUiBank.nextPrice) + " gold?");
            this.text(this.root, PAD + 8, y + 24, cw - 16, 20, this.sk.small, "From your bank (it holds " + DfUiBank.gold(DfUiBank.bankGold) + ").");
            this.button(this.root, PAD + cw - 180, y + 36, 84, 28, this.sk.btnPrimaryCard, "Buy", new Act(A_BUY, 0));
            this.button(this.root, PAD + cw - 90, y + 36, 84, 28, this.sk.btnSecondaryCard, "Cancel", new Act(A_NOBUY, 0));
            y += 78;
        } else {
            this.text(this.root, PAD, y, cw, 22, this.sk.label, "Tab " + DfUiBank.view + ": " + DfUiBank.used(DfUiBank.view) + " of " + DfUiBank.perTab + " places  |  bank "
                    + DfUiBank.gold(DfUiBank.bankGold) + " gold");
            y += 26;
        }
        // search
        this.searchEdit = this.edit(this.root, PAD, y, cw - 120, this.sk.editCard, searchText, new Act(A_FIND, 0));
        bua find = this.button(this.root, PAD + cw - 114, y, 56, FIELD_H, this.sk.btnSecondaryCard, "Find", new Act(A_FIND, 0));
        this.hint(find, new String[]{"Search every tab", "Part of an item name, then Enter or Find."});
        this.button(this.root, PAD + cw - 54, y, 54, FIELD_H, this.sk.btnSecondaryCard, "Clear", new Act(A_CLEAR, 0));
        y += FIELD_H + 6;
        int foot = 30, sortH = 34;
        int lh = ch - y - foot - sortH - 8;
        this.rows(PAD, y, cw, lh, res, searching);
        y += lh + 6;
        bua s1 = this.button(this.root, PAD, y, cw / 2 - 3, 30, this.sk.btnSecondaryCard, "Sort this tab", new Act(A_SORT, 0));
        this.hint(s1, new String[]{"Sort this tab", "Merges partial stacks, then orders by category,", "type and value."});
        bua s2 = this.button(this.root, PAD + cw / 2 + 3, y, cw / 2 - 3, 30, this.sk.btnSecondaryCard, "Sort all tabs", new Act(A_SORTALL, 0));
        this.hint(s2, new String[]{"Sort all tabs by category", "Weapons, armor, materials, consumables, ammo, tools, misc:", "each on its own tab when you have enough tabs."});
        y += 34;
        String nt = DfUiBank.notice;
        if (nt.length() > 0 && System.currentTimeMillis() - DfUiBank.noticeAt > 30000) nt = "";
        if (nt.length() == 0) nt = "Shift+click moves items between backpack and bank.";
        dck note = this.text(this.root, PAD, y, cw, 22, DfUiBank.noticeError ? this.sk.errText : this.sk.small, DfUiAuctionWindowText.shorten(nt, 52));
        if (nt.length() > 52) this.hint(note, new String[]{nt});
    }

    private void rows(int x, int y, int w, int h, List res, boolean searching) {
        int pw = w - VP_CHROME;
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), this.sk.panelTransparent);
        int ry = 2;
        if (!searching) {
            this.text(panel, 6, ry + 4, pw - 12, 22, this.sk.small, "Search to find an item in any tab.");
            ry += 26;
            this.text(panel, 6, ry, pw - 12, 22, this.sk.small, "Drag a bank item onto a tab to move it.");
            ry += 26;
        } else if (res.isEmpty()) {
            this.text(panel, 6, ry + 4, pw - 12, 22, this.sk.small, "Nothing in your bank matches.");
            ry += 26;
        }
        for (int i = 0; i < res.size() && i < 200; i++) {
            Object[] r = (Object[]) res.get(i);
            int tab = ((Integer) r[2]).intValue(), qty = ((Integer) r[1]).intValue(), type = ((Integer) r[3]).intValue();
            if (tab == DfUiBank.view) this.rect(panel, 0, ry, pw, ROW_H - 2, this.sk.cardBg);
            this.icon(panel, 2, ry + 1, ROW_H - 4, type);
            this.text(panel, ROW_H + 2, ry + 1, pw - ROW_H - 64, 22, this.sk.body, DfUiAuctionWindowText.shorten((String) r[0], 24) + (qty > 1 ? " x" + qty : ""));
            this.text(panel, pw - 58, ry + 1, 56, 22, tab == DfUiBank.view ? this.sk.okText : this.sk.accentText, "tab " + tab);
            this.rowTabs.add(new Integer(tab));
            this.hit(panel, 0, ry, pw, ROW_H - 2, new Act(A_ROW, this.rowTabs.size() - 1), new String[]{(String) r[0] + (qty > 1 ? " x" + qty : ""), "In tab " + tab + ". Click: show that tab."});
            ry += ROW_H;
        }
        panel.aJ(pw, Math.max(ry + 4, h - 16));
        this.listView = new cvv(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.viewport);
        this.listView.akR().bPe().a(panel);
        this.root.c(this.listView);
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        if (this.searchEdit != null) searchText = DfAdminWindow.text(this.searchEdit);
        SFPoint keep = this.win != null ? this.win.aFX() : null;
        this.hA(false);
        this.hA(true);
        if (this.win != null && keep != null) this.win.x(keep);
    }

    void act(int kind, int arg) {
        if (this.searchEdit != null) searchText = DfAdminWindow.text(this.searchEdit);
        switch (kind) {
            case A_CLOSE:
                closedByUser = true;
                this.hA(false);
                return;
            case A_PLUS:
                askBuy = true;
                break;
            case A_NOBUY:
                askBuy = false;
                break;
            case A_BUY:
                askBuy = false;
                DfUiBank.send("!bank buy " + DfUiBank.nextPrice);
                DfUiBank.say("Buying tab " + (DfUiBank.tabs + 1) + "...", false);
                break;
            case A_FIND:
                DfUiBank.setSearch(searchText);
                break;
            case A_CLEAR:
                searchText = "";
                DfUiBank.setSearch("");
                break;
            case A_SORT:
                DfUiBank.remember();
                DfUiBank.send("!bank sort " + DfUiBank.view);
                DfUiBank.say("Sorting tab " + DfUiBank.view + "...", false);
                break;
            case A_SORTALL:
                DfUiBank.remember();
                DfUiBank.send("!bank sortall");
                DfUiBank.say("Sorting all tabs...", false);
                break;
            case A_ROW:
                if (arg >= 0 && arg < this.rowTabs.size()) DfUiBank.switchTab(((Integer) this.rowTabs.get(arg)).intValue());
                break;
            default:
                return;
        }
        this.rebuild();
    }

    final class Act
    implements hcz, kii {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                DfUiBankWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfBank", "action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    // ---- building blocks (as the Auction House window) --------------------------------------------------------------------

    private evp centered(int size) {
        return DfAdminSkin.text(size, 700, this.sk.text, true);
    }

    private evp small(boolean accent) {
        return accent ? this.sk.accentText : this.sk.small;
    }

    private dck text(alc parent, int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(this.Ud, new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, s);
        parent.c(t);
        return t;
    }

    private void hint(eqi c, String[] lines) {
        this.hints.add(c);
        this.hints.add(lines);
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private bua button(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private void icon(alc parent, int x, int y, int s, int res) {
        try {
            aur a = res > 0 ? aur.gb(res) : null;
            lzk l = a == null ? null : a.kS();
            if (l == null) return;
            DfUiOverlay o = new DfUiOverlay(this.Ud, new SFPoint(x, y), new SFSize(s, s), l);
            o.a(new SFVector2((float) s / (float) l.ang.W, (float) s / (float) l.ang.H));
            parent.c(o);
        } catch (Throwable t) {
            // no icon for this type
        }
    }

    private bpb edit(alc parent, int x, int y, int w, alj style, String text, kii enter) {
        bpb e = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, FIELD_H), style, 40);
        e.Uy().iJ(text == null ? "" : text);
        if (enter != null) e.bTL().a(true, enter, KEY_ENTER, SFKeyModifier.SetOfNone);
        e.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        parent.c(e);
        return e;
    }

    private ids card(alc parent, int x, int y, int w, int h, boolean hi) {
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.flatCard);
        c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), hi ? this.sk.cardHiBorder : this.sk.cardBorder));
        parent.c(c);
        return c;
    }

    private att rect(alc parent, int x, int y, int w, int h, SFColorRGBA c) {
        DfUiOverlay r = new DfUiOverlay(this.Ud, new SFPoint(x, y), new SFSize(Math.max(1, w), Math.max(1, h)), FLAT);
        r.b(c);
        parent.c(r);
        return r;
    }

    private void hit(alc parent, int x, int y, int w, int h, hcz cb, String[] hint) {
        if (w <= 0 || h <= 0) return;
        Hit a = new Hit(new SFPoint(x, y), new SFSize(w, h));
        a.eB().a(true, cb);
        parent.c(a);
        if (hint != null) this.hint(a, hint);
    }

    final class Hit
    extends gh {
        Hit(SFPoint pos, SFSize size) {
            super(DfUiBankWindow.this.Ud, null, pos, size, SFControlButton$Mode.Click, DfUiBankWindow.this.sk.control);
        }
    }
}
