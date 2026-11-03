// override_ui (auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md): the Auction House window. Opened only by the server
// (an "Auctioneer of <capital>" NPC: "[ah] open ..."; "/ah" asks the server, which opens it only next to an auctioneer).
// Owner's layout: banner with the city ("SHOAL MARKET"); left column = search box + every tradeable item of the game in collapsible
// categories / sub-categories (the game's resource tree under r_Items); right top = the selected item's icon + a 7-day sale-price
// chart (Expand makes it taller and adds every recent sale); right list = item | seller | time left | price | average price (7 d),
// most recent listings first until an item / category is picked. Added (design note): a type column (Buy Now / Auction), Buy Now
// and Bid on the selected row, a Sell tab (sell box: drag an item from the backpack or double-click it there; type, price, buyout,
// duration, fee) and a My listings tab (listings, bids, deliveries waiting). Every button only sends a request line; the server
// answers and the window rebuilds itself (DfUiAuction.version). Built in the /admin skin like the Skill Extensions window.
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

public final class DfUiAuctionWindow
extends eqn {
    static final int KEY_ESC = 27, KEY_ENTER = 13, FIELD_H = 30, PAD = 14, LW = 280, ROW_H = 26, TREE_ROW = 24, BANNER = 54, VP_CHROME = 34;
    static final int TAB_MARKET = 0, TAB_SELL = 1, TAB_MINE = 2;
    static final int A_CLOSE = 0, A_TAB = 1, A_NODE = 2, A_TOGGLE = 3, A_ROW = 4, A_SORT = 5, A_PAGE = 6, A_BUY = 7, A_BID = 8, A_CANCEL = 9,
            A_FIND = 10, A_KIND = 11, A_EXPAND = 12, A_SELL_KIND = 13, A_HOURS = 14, A_LIST = 15, A_CLEAR = 16, A_REFRESH = 17, A_ALL = 18,
            A_CANCEL_MINE = 19;
    static final String[] SORT_KEYS = {"name", "seller", "time", "price"};
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    private static DfUiAuctionWindow instance;
    static int tab = TAB_MARKET;

    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private int builtVersion = -1;
    private final List hints = new ArrayList();
    private final List treeRows = new ArrayList();   // DfUiAuction.Node per A_NODE / A_TOGGLE arg
    private final List mineIds = new ArrayList();
    private cvv treeView, listView;
    private int treeScroll = -1, listScroll = -1;
    private bpb searchEdit, minEdit, maxEdit, bidEdit, priceEdit, buyoutEdit;

    // view state kept over rebuilds
    static long selected = -1;
    static boolean chartBig;
    static char sellKind = 'B';
    static int sellHours = 0;
    static String priceText = "", buyoutText = "", bidText = "", minText = "", maxText = "", searchText = "";

    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiAuctionWindow.this.aGQ()) DfUiAuctionWindow.this.hA(false);
            return true;
        }
    };

    private DfUiAuctionWindow(bcs ud) {
        super(ud, null, "DFUI_AUCTION", 277, null);
        this.sk = new DfAdminSkin(ud);
    }

    /** the server said "[ah] open": show the window (rebuilt with the new city) */
    static void open(bcs ud) {
        try {
            if (instance == null || instance.Ud != ud) instance = new DfUiAuctionWindow(ud);
            if (sellHours <= 0 && DfUiAuction.hours.length > 0) sellHours = DfUiAuction.hours[0];
            if (instance.aGQ()) instance.rebuild();
            else instance.hA(true);
            shown = instance.aGQ();
            // [2026-10-31] as the bank: F on the auctioneer (or /ah) happens in game mode (mouse look) - switch the cursor / GUI
            // mode on (bcs.c, as DfUiModeWindow), and back to mouse look when the window closes (poll -> closed)
            if (shown && !ud.IY()) {
                ud.c(true, true);
                guiByUs = true;
            }
        } catch (Throwable t) {
            dkh.c(4, "DfAuction", "window: " + t);
        }
    }

    static boolean shown, guiByUs, closedByServer;

    /** "[ah] close": the server says the player is not within range of an auctioneer (walked away / refused) */
    static void closeFromServer() {
        try {
            if (isOpen()) {
                closedByServer = true;
                instance.hA(false);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfAuction", "close: " + t);
        }
    }

    /** every frame: the window went away (Esc, X, the server) - mouse look back if we switched it off, tell the server */
    private static void closed() {
        if (!shown || isOpen()) return;
        shown = false;
        if (!closedByServer) DfUiAuction.send("!ah bye");
        closedByServer = false;
        if (guiByUs) {
            guiByUs = false;
            try {
                if (instance != null && instance.Ud.IY()) instance.Ud.c(false, true);
            } catch (Throwable t) {
                dkh.c(4, "DfAuction", "gui mode: " + t);
            }
        }
    }

    static boolean isOpen() {
        return instance != null && instance.aGQ();
    }

    static boolean sellOpen() {
        return isOpen() && tab == TAB_SELL;
    }

    /** every frame (DfUiAuction.frame via DfUiVoiceHud): a new server answer rebuilds the open window */
    static void poll() {
        closed();
        DfUiAuctionWindow w = instance;
        if (w == null || !w.aGQ()) return;
        if (w.builtVersion != DfUiAuction.version) {
            w.rebuild();
            return;
        }
        w.restoreScroll();
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiAuctionWindow.this.Ud, (String) null, pos, size, DfUiAuctionWindow.this.sk.windowFrame);
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiAuctionWindow.this.hints;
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
        this.treeRows.clear();
        this.mineIds.clear();
        this.builtVersion = DfUiAuction.version;
        this.searchEdit = this.minEdit = this.maxEdit = this.bidEdit = this.priceEdit = this.buyoutEdit = null;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int W = Math.max(900, Math.min(1180, sw - 40)), H = Math.max(620, Math.min(800, sh - 60));
        SFSize size = new SFSize(W, H);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 300, barH, this.sk.title, "Auction House");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "Esc closes it too."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int cw = client.W - 2 * PAD, ch = client.H;
        try {
            this.banner(cw);
            String[] tabs = {"Market", "Sell", "My listings"};
            for (int i = 0; i < tabs.length; i++) {
                this.button(this.root, PAD + i * 150, BANNER + 10, 140, 30, i == tab ? this.sk.btnNavActive : this.sk.btnNav, tabs[i], new Act(A_TAB, i));
            }
            int y0 = BANNER + 50, foot = 34;
            if (tab == TAB_MARKET) this.market(y0, cw, ch - y0 - foot);
            else if (tab == TAB_SELL) this.sell(y0, cw, ch - y0 - foot);
            else this.mine(y0, cw, ch - y0 - foot);
            this.footer(ch - foot + 6, cw);
        } catch (Throwable t) {
            dkh.c(4, "DfAuction", "build: " + t);
            this.text(this.root, PAD, 70, cw, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private void banner(int cw) {
        this.card(this.root, PAD, 6, cw, BANNER - 8, true);
        String city = DfUiAuction.cityName == null || DfUiAuction.cityName.length() == 0 ? "Auction House" : DfUiAuction.cityName;
        this.text(this.root, PAD, 10, cw, 36, this.centered(), (city.equals("Auction House") ? "AUCTION HOUSE" : city.toUpperCase() + " MARKET"));
        this.text(this.root, PAD + cw - 260, 18, 250, 22, this.sk.accentText, "Bank: " + DfUiAuction.gold(DfUiAuction.bankGold) + " gold");
        this.text(this.root, PAD + 12, 18, 300, 22, this.sk.small, "One market for the whole world");
    }

    private evp centered() {
        return DfAdminSkin.text(24, 700, this.sk.text, true);
    }

    // ---- Market tab -------------------------------------------------------------------------------------------------------

    private void market(int y0, int cw, int h) {
        // left column: search + category tree
        this.searchEdit = this.edit(this.root, PAD, y0, LW - 70, this.sk.editCard, searchText, new Act(A_FIND, 0));
        bua find = this.button(this.root, PAD + LW - 64, y0, 64, FIELD_H, this.sk.btnSecondaryCard, "Find", new Act(A_FIND, 0));
        this.hint(find, new String[]{"Search", "Type part of an item name and press Enter or Find.", "Empty = the category tree."});
        int ty = y0 + FIELD_H + 8, th = h - FIELD_H - 8;
        this.tree(PAD, ty, LW, th);
        // right side
        int rx = PAD + LW + 12, rw = cw - LW - 12;
        int top = chartBig ? 300 : 150;
        this.itemBox(rx, y0, 140, top);
        this.chart(rx + 150, y0, rw - 150, top);
        int fy = y0 + top + 8;
        this.text(this.root, rx, fy + 5, 40, 22, this.sk.label, "Price");
        this.minEdit = this.edit(this.root, rx + 44, fy, 90, this.sk.editCard, minText, new Act(A_FIND, 0));
        this.text(this.root, rx + 138, fy + 5, 20, 22, this.sk.label, "to");
        this.maxEdit = this.edit(this.root, rx + 160, fy, 90, this.sk.editCard, maxText, new Act(A_FIND, 0));
        String[] kinds = {"all", "buy", "auction"};
        String[] kl = {"All", "Buy Now", "Auction"};
        for (int i = 0; i < kinds.length; i++) {
            this.button(this.root, rx + 262 + i * 92, fy, 86, FIELD_H, kinds[i].equals(DfUiAuction.kindFilter) ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, kl[i], new Act(A_KIND, i));
        }
        this.text(this.root, rx + 545, fy + 5, rw - 545, 22, this.sk.label, "Showing: " + DfUiAuction.nodeName(DfUiAuction.node) + " (" + DfUiAuction.total + ")");
        // column headers (click = sort)
        int hy = fy + FIELD_H + 6;
        int[] cx = cols(rw);
        String[] names = {"Item", "Seller", "Time left", "Price", "Avg price (7 d)", "Type"};
        for (int i = 0; i < names.length; i++) {
            String key = i == 0 ? "name" : i == 1 ? "seller" : i == 2 ? "time" : i == 3 ? "price" : null;
            String mark = key == null ? "" : DfUiAuction.sort.equals(key) ? " ^" : DfUiAuction.sort.equals("-" + key) ? " v" : "";
            dck t = this.text(this.root, rx + cx[i], hy, cx[i + 1] - cx[i] - 4, 22, this.sk.label, names[i] + mark);
            if (key != null) {
                this.hit(this.root, rx + cx[i], hy, cx[i + 1] - cx[i] - 4, 22, new Act(A_SORT, i), new String[]{"Sort by " + names[i].toLowerCase(), "Click again to reverse."});
            } else this.hint(t, i == 4 ? new String[]{"Average price per unit of the sales of the last 7 days"} : new String[]{"Buy Now or Auction"});
        }
        int ly = hy + 24, actH = 44, lh = y0 + h - ly - actH;
        this.rows(rx, ly, rw, lh, cx);
        this.actions(rx, y0 + h - actH + 6, rw);
    }

    static int[] cols(int rw) {
        return new int[]{8, (int) (rw * 0.34), (int) (rw * 0.52), (int) (rw * 0.63), (int) (rw * 0.77), (int) (rw * 0.90), rw};
    }

    private void tree(int x, int y, int w, int h) {
        int pw = w - VP_CHROME;
        List vis = DfUiAuction.visible();
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), this.sk.panelTransparent);
        int ry = 4;
        boolean searching = DfUiAuction.search.trim().length() > 0;
        this.treeRow(panel, ry, pw, null, "All items" + (DfUiAuction.node == 0 ? "  <" : ""), DfUiAuction.node == 0, 0);
        ry += TREE_ROW;
        if (searching && vis.isEmpty()) {
            this.text(panel, 8, ry + 2, pw - 16, 22, this.sk.small, "No item name contains '" + DfUiAuction.search.trim() + "'.");
            ry += TREE_ROW;
        }
        for (int i = 0; i < vis.size(); i++) {
            DfUiAuction.Node n = (DfUiAuction.Node) vis.get(i);
            String sign = n.leaf ? "   " : DfUiAuction.expanded(n) ? "-  " : "+  ";
            String label = (searching ? "" : indent(n.depth)) + sign + n.name;
            this.treeRow(panel, ry, pw, n, label, n.type == DfUiAuction.node, searching ? 0 : n.depth);
            ry += TREE_ROW;
        }
        panel.aJ(pw, Math.max(ry + 8, h - 16));
        this.treeView = new cvv(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.viewport);
        this.treeView.akR().bPe().a(panel);
        this.root.c(this.treeView);
    }

    static String indent(int d) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d; i++) b.append("    ");
        return b.toString();
    }

    private void treeRow(hfa panel, int y, int w, DfUiAuction.Node n, String label, boolean sel, int depth) {
        if (sel) this.rect(panel, 2, y, w - 4, TREE_ROW - 2, this.sk.cardBg);
        this.treeRows.add(n);
        int arg = this.treeRows.size() - 1;
        this.text(panel, 8, y + 2, w - 12, 22, sel ? this.sk.accentText : n == null || !n.leaf ? this.sk.bodyBold : this.sk.body, label);
        this.hit(panel, 2, y, w - 4, TREE_ROW - 2, new Act(A_NODE, arg), n == null ? new String[]{"Every listing, newest first"}
                : n.leaf ? new String[]{n.name, "Show its listings and its price chart"} : new String[]{n.name, "Click: open / close this category and show its listings"});
    }

    private void itemBox(int x, int y, int w, int h) {
        this.card(this.root, x, y, w, h, false);
        DfUiAuction.Row r = selectedRow();
        int res = r != null ? r.res : DfUiAuction.histRes;
        if (res > 0) {
            int s = Math.min(w - 24, Math.min(h - 50, 96));
            this.icon(this.root, x + (w - s) / 2, y + 10, s, res);
            String nm = r != null ? r.name : DfUiAuction.nodeName(res);
            this.text(this.root, x + 6, y + h - 36, w - 12, 18, this.sk.small, DfUiAuctionWindowText.shorten(nm, 22));
            if (r != null) this.text(this.root, x + 6, y + h - 20, w - 12, 18, this.sk.small, "x" + r.qty);
        } else {
            this.text(this.root, x + 8, y + h / 2 - 20, w - 16, 20, this.sk.small, "Pick an item on the");
            this.text(this.root, x + 8, y + h / 2, w - 16, 20, this.sk.small, "left or in the list");
        }
    }

    /** the 7-day chart: one bar per day (average unit price), a thin line for the day's lowest to highest sale; expanded: every sale */
    private void chart(int x, int y, int w, int h) {
        this.card(this.root, x, y, w, h, false);
        int res = DfUiAuction.histRes;
        String title = res > 0 ? "Sale prices of " + DfUiAuction.nodeName(res) + ", last 7 days (per unit)" : "Sale prices, last 7 days";
        this.text(this.root, x + 10, y + 6, w - 120, 20, this.sk.label, title);
        bua ex = this.button(this.root, x + w - 104, y + 4, 96, 26, this.sk.btnSecondaryCard, chartBig ? "Collapse" : "Expand", new Act(A_EXPAND, 0));
        this.hint(ex, new String[]{chartBig ? "Make the chart smaller" : "A bigger chart with every sale of the last 7 days"});
        int n = DfUiAuction.dayAvg.length;
        long max = 0;
        boolean any = false;
        for (int k = 0; k < n; k++) {
            if (DfUiAuction.dayN[k] > 0) any = true;
            max = Math.max(max, Math.max(DfUiAuction.dayMax[k], DfUiAuction.dayAvg[k]));
        }
        if (res <= 0 || !any || max <= 0) {
            this.text(this.root, x + 10, y + h / 2 - 10, w - 20, 22, this.sk.small, res <= 0 ? "Pick an item to see what it sold for." : "No sales of this item in the last 7 days.");
            return;
        }
        if (chartBig) for (int k = 0; k < DfUiAuction.recent.length; k++) max = Math.max(max, DfUiAuction.recent[k][1]);
        int px = x + 60, py = y + 34, pw = w - 80, ph = h - 62;
        this.text(this.root, x + 4, py - 6, 54, 18, this.sk.small, DfUiAuction.gold(max));
        this.text(this.root, x + 4, py + ph - 14, 54, 18, this.sk.small, "0");
        this.rect(this.root, px, py + ph, pw, 1, this.sk.textMuted);
        int bw = pw / Math.max(1, n);
        for (int k = 0; k < n; k++) {
            int bx = px + k * bw;
            String day = k == n - 1 ? "today" : (n - 1 - k) + "d ago";
            this.text(this.root, bx, py + ph + 4, bw, 18, this.sk.small, day);
            if (DfUiAuction.dayN[k] <= 0) continue;
            int ah = (int) (ph * DfUiAuction.dayAvg[k] / (double) max);
            SFColorRGBA c = new SFColorRGBA(this.sk.accent.r, this.sk.accent.g, this.sk.accent.b, 0.75f);
            att bar = this.rect(this.root, bx + bw / 4, py + ph - ah, bw / 2, Math.max(2, ah), c);
            int lo = (int) (ph * DfUiAuction.dayMin[k] / (double) max), hi = (int) (ph * DfUiAuction.dayMax[k] / (double) max);
            this.rect(this.root, bx + bw / 2 - 1, py + ph - hi, 2, Math.max(2, hi - lo), this.sk.text);
            this.hint(bar, new String[]{day, "Average " + DfUiAuction.gold(DfUiAuction.dayAvg[k]) + " gold per unit",
                "Lowest " + DfUiAuction.gold(DfUiAuction.dayMin[k]) + ", highest " + DfUiAuction.gold(DfUiAuction.dayMax[k]), DfUiAuction.dayN[k] + " sale(s)"});
        }
        if (chartBig) {
            long span = 7L * 86400L;
            for (int k = 0; k < DfUiAuction.recent.length; k++) {
                long ago = DfUiAuction.recent[k][0], price = DfUiAuction.recent[k][1];
                int dx = px + (int) (pw * (1.0 - Math.min(1.0, ago / (double) span)));
                int dy = py + ph - (int) (ph * price / (double) max);
                att dot = this.rect(this.root, Math.min(px + pw - 5, dx - 2), dy - 2, 5, 5, this.sk.warn);
                this.hint(dot, new String[]{DfUiAuction.gold(price) + " gold per unit", DfUiAuction.left(ago) + " ago"});
            }
        }
        this.text(this.root, x + w - 260, y + h - 22, 250, 18, this.sk.small, "7-day average: " + DfUiAuction.gold(DfUiAuction.histAvg) + " gold");
    }

    static DfUiAuction.Row selectedRow() {
        for (int i = 0; i < DfUiAuction.rows.size(); i++) {
            DfUiAuction.Row r = (DfUiAuction.Row) DfUiAuction.rows.get(i);
            if (r.id == selected) return r;
        }
        return null;
    }

    private void rows(int x, int y, int w, int h, int[] cx) {
        int pw = w - VP_CHROME;
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), this.sk.panelTransparent);
        int ry = 2;
        if (!DfUiAuction.listLoaded) this.text(panel, 8, ry + 4, pw - 16, 22, this.sk.small, "Loading the listings...");
        else if (DfUiAuction.rows.isEmpty()) this.text(panel, 8, ry + 4, pw - 16, 22, this.sk.small, "Nothing for sale here right now.");
        int[] c = cols(pw);
        for (int i = 0; i < DfUiAuction.rows.size(); i++) {
            DfUiAuction.Row r = (DfUiAuction.Row) DfUiAuction.rows.get(i);
            boolean sel = r.id == selected;
            if (sel) this.rect(panel, 0, ry, pw, ROW_H - 2, this.sk.cardBg);
            this.icon(panel, c[0], ry + 1, ROW_H - 4, r.res);
            evp st = sel ? this.sk.bodyBold : this.sk.body;
            this.text(panel, c[0] + ROW_H, ry + 2, c[1] - c[0] - ROW_H - 4, 22, st, DfUiAuctionWindowText.shorten(r.name, 30) + (r.qty > 1 ? " x" + r.qty : ""));
            this.text(panel, c[1], ry + 2, c[2] - c[1] - 4, 22, r.mine ? this.sk.accentText : this.sk.body, r.mine ? "you" : DfUiAuctionWindowText.shorten(r.seller, 20));
            this.text(panel, c[2], ry + 2, c[3] - c[2] - 4, 22, r.secsLeft() < 3600 ? this.sk.warnText : this.sk.body, DfUiAuction.left(r.secsLeft()));
            String price = r.kind == 'A' ? DfUiAuction.gold(r.cur) + (r.bids > 0 ? " bid" : " start") : DfUiAuction.gold(r.buyout);
            this.text(panel, c[3], ry + 2, c[4] - c[3] - 4, 22, r.high ? this.sk.okText : this.sk.body, price);
            this.text(panel, c[4], ry + 2, c[5] - c[4] - 4, 22, this.sk.bodyDim, r.avg < 0 ? "-" : DfUiAuction.gold(r.avg * Math.max(1, r.qty)));
            this.text(panel, c[5], ry + 2, c[6] - c[5], 22, this.sk.bodyDim, r.kind == 'A' ? (r.buyout > 0 ? "Auction+BN" : "Auction") : "Buy Now");
            String[] tip = r.kind == 'A'
                    ? new String[]{r.name + (r.qty > 1 ? " x" + r.qty : ""), "Auction: " + (r.bids > 0 ? r.bids + " bid(s), highest " + DfUiAuction.gold(r.cur) : "start bid " + DfUiAuction.gold(r.cur)),
                        r.buyout > 0 ? "Buy Now for " + DfUiAuction.gold(r.buyout) : "no Buy Now price", r.high ? "You are the highest bidder." : "Lowest next bid " + DfUiAuction.gold(r.next)}
                    : new String[]{r.name + (r.qty > 1 ? " x" + r.qty : ""), "Buy Now for " + DfUiAuction.gold(r.buyout) + " gold", "Seller: " + r.seller};
            this.hit(panel, 0, ry, pw, ROW_H - 2, new Act(A_ROW, i), tip);
            ry += ROW_H;
        }
        panel.aJ(pw, Math.max(ry + 4, h - 16));
        this.listView = new cvv(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.viewport);
        this.listView.akR().bPe().a(panel);
        this.root.c(this.listView);
    }

    private void actions(int x, int y, int w) {
        this.button(this.root, x, y, 70, 30, this.sk.btnSecondaryCard, "< Prev", new Act(A_PAGE, -1));
        this.text(this.root, x + 78, y + 5, 110, 22, this.sk.label, "Page " + (DfUiAuction.page + 1) + " / " + DfUiAuction.pages);
        this.button(this.root, x + 180, y, 70, 30, this.sk.btnSecondaryCard, "Next >", new Act(A_PAGE, 1));
        DfUiAuction.Row r = selectedRow();
        int ax = x + 270;
        if (r == null) {
            this.text(this.root, ax, y + 5, w - 270, 22, this.sk.small, "Click a listing to buy it or bid on it. Gold comes from your bank.");
            return;
        }
        if (r.mine) {
            if (r.bids == 0) this.button(this.root, x + w - 170, y, 170, 30, this.sk.btnDangerCard, "Cancel my listing", new Act(A_CANCEL, 0));
            else this.text(this.root, ax, y + 5, w - 270, 22, this.sk.small, "Your auction has bids - it can no longer be cancelled.");
            return;
        }
        if (r.kind == 'A') {
            if (bidText.length() == 0 || DfUiAuction.l(bidText) < r.next) bidText = Long.toString(r.next);
            this.bidEdit = this.edit(this.root, ax, y, 120, this.sk.editCard, bidText, new Act(A_BID, 0));
            bua b = this.button(this.root, ax + 126, y, 90, 30, this.sk.btnPrimaryCard, "Bid", new Act(A_BID, 0));
            this.hint(b, new String[]{"Bid", "The gold is held from your bank until you are outbid (refunded at once) or win.", "Lowest bid now: " + DfUiAuction.gold(r.next)});
        }
        if (r.buyout > 0) {
            bua b = this.button(this.root, x + w - 220, y, 220, 30, this.sk.btnPrimaryCard, "Buy Now for " + DfUiAuction.gold(r.buyout), new Act(A_BUY, 0));
            this.hint(b, new String[]{"Buy Now", "Gold from your bank; the item goes into your backpack (your bank when the backpack is full)."});
        }
    }

    // ---- Sell tab -------------------------------------------------------------------------------------------------------

    private void sell(int y0, int cw, int h) {
        int bw = 330;
        this.card(this.root, PAD, y0, bw, h, false);
        this.text(this.root, PAD + 12, y0 + 10, bw - 24, 22, this.sk.subheading, "Sell box");
        int box = 112, bx = PAD + (bw - box) / 2, by = y0 + 44;
        this.card(this.root, bx, by, box, box, true);
        if (DfUiAuction.sellRes > 0) this.icon(this.root, bx + 8, by + 8, box - 16, DfUiAuction.sellRes);
        DfUiAuctionDrop drop = new DfUiAuctionDrop(this.Ud, new SFPoint(bx, by), new SFSize(box, box));
        this.root.c(drop);
        this.hint(drop, new String[]{"Sell box", "Drag an item from your backpack here, or double-click it in your backpack.", "Equipped items: unequip them first."});
        int ty = by + box + 12;
        if (DfUiAuction.sellGuid.length() == 0) {
            this.text(this.root, PAD + 12, ty, bw - 24, 20, this.sk.body, "Drag an item from your backpack here,");
            this.text(this.root, PAD + 12, ty + 20, bw - 24, 20, this.sk.body, "or double-click it in your backpack.");
            this.text(this.root, PAD + 12, ty + 50, bw - 24, 20, this.sk.small, "Quest items, GM items and items bound to you");
            this.text(this.root, PAD + 12, ty + 68, bw - 24, 20, this.sk.small, "cannot be sold.");
        } else {
            this.text(this.root, PAD + 12, ty, bw - 24, 22, this.sk.bodyBold, DfUiAuctionWindowText.shorten(DfUiAuction.sellName, 30) + (DfUiAuction.sellQty > 1 ? " x" + DfUiAuction.sellQty : ""));
            if (DfUiAuction.sellOk) {
                this.text(this.root, PAD + 12, ty + 24, bw - 24, 20, this.sk.okText, "Can be sold.");
                this.text(this.root, PAD + 12, ty + 46, bw - 24, 20, this.sk.small, "7-day average: " + (DfUiAuction.sellAvg < 0 ? "no sales yet" : DfUiAuction.gold(DfUiAuction.sellAvg) + " gold per unit"));
            } else this.text(this.root, PAD + 12, ty + 24, bw - 24, 40, this.sk.errText, DfUiAuctionWindowText.shorten(DfUiAuction.sellReason, 44));
            this.button(this.root, PAD + 12, y0 + h - 44, 120, 30, this.sk.btnSecondaryCard, "Clear", new Act(A_CLEAR, 0));
        }
        // the form
        int fx = PAD + bw + 16, fw = cw - bw - 16;
        this.card(this.root, fx, y0, fw, h, false);
        int x = fx + 16, y = y0 + 12;
        this.text(this.root, x, y, 300, 22, this.sk.subheading, "Listing");
        y += 34;
        this.text(this.root, x, y + 5, 150, 22, this.sk.label, "Type");
        bua bn = this.button(this.root, x + 150, y, 130, 30, sellKind == 'B' ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "Buy Now", new Act(A_SELL_KIND, 'B'));
        bua au = this.button(this.root, x + 286, y, 130, 30, sellKind == 'A' ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "Auction", new Act(A_SELL_KIND, 'A'));
        this.hint(bn, new String[]{"Buy Now", "A fixed price: the first buyer gets it."});
        this.hint(au, new String[]{"Auction", "Players bid; the highest bid wins when the time runs out.", "An optional Buy Now price ends it at once."});
        y += 42;
        this.text(this.root, x, y + 5, 150, 22, this.sk.label, sellKind == 'B' ? "Price (gold)" : "Start bid (gold)");
        this.priceEdit = this.edit(this.root, x + 150, y, 180, this.sk.editCard, priceText, null);
        y += 42;
        if (sellKind == 'A') {
            this.text(this.root, x, y + 5, 150, 22, this.sk.label, "Buy Now (optional)");
            this.buyoutEdit = this.edit(this.root, x + 150, y, 180, this.sk.editCard, buyoutText, null);
            this.text(this.root, x + 340, y + 5, fw - 360, 22, this.sk.small, "empty = no Buy Now price");
            y += 42;
        }
        this.text(this.root, x, y + 5, 150, 22, this.sk.label, "Duration");
        for (int i = 0; i < DfUiAuction.hours.length; i++) {
            int hh = DfUiAuction.hours[i];
            this.button(this.root, x + 150 + i * 96, y, 90, 30, hh == sellHours ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, hh + " h", new Act(A_HOURS, hh));
        }
        y += 52;
        long p1 = DfUiAuction.l(priceText), p2 = DfUiAuction.l(buyoutText);
        long base = sellKind == 'B' ? p1 : Math.max(p1, p2);
        long fee = DfUiAuction.fee(base);
        long top = sellKind == 'B' ? p1 : Math.max(p1, p2);
        long cut = (long) Math.floor(top * DfUiAuction.cutPct / 100.0);
        this.text(this.root, x, y, fw - 32, 22, this.sk.body, "Listing fee: " + DfUiAuction.gold(fee) + " gold (" + fmt(DfUiAuction.feePct) + "%, from your bank, kept if it does not sell)");
        y += 24;
        this.text(this.root, x, y, fw - 32, 22, this.sk.body, (sellKind == 'B' ? "You receive: " : "At this price you receive: ") + DfUiAuction.gold(Math.max(0, top - cut))
                + " gold (" + fmt(DfUiAuction.cutPct) + "% house cut), into your bank");
        y += 24;
        this.text(this.root, x, y, fw - 32, 22, this.sk.small, "Your listings: " + DfUiAuction.myCount + " / " + DfUiAuction.maxListings + ".  Bank: " + DfUiAuction.gold(DfUiAuction.bankGold) + " gold.");
        y += 22;
        this.text(this.root, x, y, fw - 32, 22, this.sk.small, "Unsold or cancelled items go back to your bank. Payment arrives in your bank (at your next login when offline).");
        boolean ready = DfUiAuction.sellOk && p1 > 0 && sellHours > 0;
        bua go = this.button(this.root, x, y0 + h - 50, 200, 34, ready ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "List item", new Act(A_LIST, 0));
        this.hint(go, new String[]{"List item", ready ? "Put it on the market now." : "Put an item in the sell box and set a price first."});
    }

    static String fmt(double d) {
        return d == Math.floor(d) ? Long.toString((long) d) : Double.toString(d);
    }

    // ---- My listings tab -------------------------------------------------------------------------------------------------

    private void mine(int y0, int cw, int h) {
        this.button(this.root, PAD + cw - 110, BANNER + 10, 110, 30, this.sk.btnSecondaryCard, "Refresh", new Act(A_REFRESH, 0));
        int pw = cw - VP_CHROME;
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), this.sk.panelTransparent);
        int y = 4;
        if (!DfUiAuction.mineLoaded) {
            this.text(panel, 8, y, pw, 22, this.sk.small, "Loading...");
            y += 26;
        }
        String[] sections = {"L", "B", "D"};
        String[] titles = {"Your listings", "Your bids", "Waiting for delivery to your bank"};
        for (int s = 0; s < 3; s++) {
            this.text(panel, 8, y, pw - 16, 24, this.sk.subheading, titles[s]);
            y += 30;
            int n = 0;
            for (int i = 0; i < DfUiAuction.mine.size(); i++) {
                String[] f = (String[]) DfUiAuction.mine.get(i);
                if (!f[0].equals(sections[s])) continue;
                n++;
                y = this.mineRow(panel, y, pw, f);
            }
            if (n == 0) {
                this.text(panel, 16, y, pw, 22, this.sk.small, s == 0 ? "None. Use the Sell tab." : s == 1 ? "None." : "Nothing waiting - everything has arrived.");
                y += 26;
            }
            y += 10;
        }
        panel.aJ(pw, Math.max(y + 8, h - 16));
        this.listView = new cvv(this.Ud, null, new SFPoint(PAD, y0), new SFSize(cw, h), this.sk.viewport);
        this.listView.akR().bPe().a(panel);
        this.root.c(this.listView);
    }

    private int mineRow(hfa p, int y, int w, String[] f) {
        long now = System.currentTimeMillis();
        if (f[0].equals("L") && f.length >= 13) {
            // L|id|res|name|qty|state|secs|kind|price|bid|bids|sold|buyer
            String st = f[5];
            String state = st.equals("A") ? "Active, " + DfUiAuction.left(DfUiAuction.l(f[6])) + " left" : st.equals("P") ? "Being saved" : st.equals("S") ? "Sold for "
                    + DfUiAuction.gold(DfUiAuction.l(f[11])) + (f[12].length() > 0 ? " to " + f[12] : "") : st.equals("E") ? "Expired - back to your bank" : st.equals("C") ? "Cancelled - back to your bank" : st;
            this.icon(p, 8, y + 1, ROW_H - 4, DfUiAuction.i(f[2]));
            this.text(p, 8 + ROW_H, y + 2, 300, 22, this.sk.body, DfUiAuctionWindowText.shorten(f[3], 30) + (DfUiAuction.l(f[4]) > 1 ? " x" + f[4] : ""));
            this.text(p, 340, y + 2, 280, 22, st.equals("S") ? this.sk.okText : this.sk.bodyDim, state);
            String price = f[7].equals("A") ? "Auction: " + (DfUiAuction.l(f[10]) > 0 ? f[10] + " bid(s), " + DfUiAuction.gold(DfUiAuction.l(f[9])) : "start " + DfUiAuction.gold(DfUiAuction.l(f[9])))
                    + (DfUiAuction.l(f[8]) > 0 ? ", BN " + DfUiAuction.gold(DfUiAuction.l(f[8])) : "") : "Buy Now " + DfUiAuction.gold(DfUiAuction.l(f[8]));
            this.text(p, 630, y + 2, w - 800, 22, this.sk.bodyDim, price);
            if (st.equals("A") && DfUiAuction.l(f[10]) == 0) {
                this.mineIds.add(new Long(DfUiAuction.l(f[1])));
                this.button(p, w - 120, y, 110, ROW_H - 2, this.sk.btnDangerCard, "Cancel", new Act(A_CANCEL_MINE, this.mineIds.size() - 1));
            }
        } else if (f[0].equals("B") && f.length >= 10) {
            // B|bidId|lid|res|name|amount|state|secs|winning|high
            String st = f[6];
            String state = st.equals("H") ? (f[8].equals("1") ? "Highest bid, " + DfUiAuction.left(DfUiAuction.l(f[7])) + " left" : "Outbid") : st.equals("R") ? "Outbid - refunded to your bank"
                    : st.equals("W") ? "Won - the item goes to your bank" : st.equals("P") ? "Being saved" : st;
            this.icon(p, 8, y + 1, ROW_H - 4, DfUiAuction.i(f[3]));
            this.text(p, 8 + ROW_H, y + 2, 300, 22, this.sk.body, DfUiAuctionWindowText.shorten(f[4], 30));
            this.text(p, 340, y + 2, 280, 22, st.equals("W") || f[8].equals("1") ? this.sk.okText : this.sk.bodyDim, state);
            this.text(p, 630, y + 2, w - 640, 22, this.sk.bodyDim, "Your bid " + DfUiAuction.gold(DfUiAuction.l(f[5])));
        } else if (f[0].equals("D") && f.length >= 6) {
            // D|id|kind|what|state|why
            this.text(p, 16, y + 2, 320, 22, this.sk.body, f[3]);
            this.text(p, 340, y + 2, w - 350, 22, this.sk.bodyDim, (f[4].equals("I") ? "Arriving now - " : "At your next visit - ") + f[5]);
        } else return y;
        return y + ROW_H;
    }

    // ---- footer ---------------------------------------------------------------------------------------------------------

    private void footer(int y, int cw) {
        String n = DfUiAuction.notice;
        if (n.length() > 0 && System.currentTimeMillis() - DfUiAuction.noticeAt > 30000) n = "";
        if (n.length() == 0) n = tab == TAB_SELL ? "Drag or double-click an item from your backpack into the sell box." : "Buying and bidding take gold from your bank. Everything you get goes to your backpack or bank.";
        this.text(this.root, PAD, y, cw, 22, DfUiAuction.noticeError ? this.sk.errText : this.sk.small, DfUiAuctionWindowText.shorten(n, 150));
    }

    // ---- actions --------------------------------------------------------------------------------------------------------

    private void collect() {
        if (this.searchEdit != null) searchText = DfAdminWindow.text(this.searchEdit);
        if (this.minEdit != null) minText = DfAdminWindow.text(this.minEdit);
        if (this.maxEdit != null) maxText = DfAdminWindow.text(this.maxEdit);
        if (this.bidEdit != null) bidText = DfAdminWindow.text(this.bidEdit);
        if (this.priceEdit != null) priceText = DfAdminWindow.text(this.priceEdit);
        if (this.buyoutEdit != null) buyoutText = DfAdminWindow.text(this.buyoutEdit);
        this.treeScroll = scroll(this.treeView);
        this.listScroll = scroll(this.listView);
    }

    static int scroll(cvv v) {
        try {
            if (v != null && v.isInitialized()) return ((esa) v.akR().bPe()).i(SFDimension.VERTICAL);
        } catch (Throwable t) {
            // none
        }
        return -1;
    }

    private void restoreScroll() {
        try {
            if (this.treeScroll > 0 && this.treeView != null && this.treeView.isInitialized()) {
                ((esa) this.treeView.akR().bPe()).g(SFDimension.VERTICAL, this.treeScroll);
                this.treeScroll = -1;
            }
            if (this.listScroll > 0 && this.listView != null && this.listView.isInitialized()) {
                ((esa) this.listView.akR().bPe()).g(SFDimension.VERTICAL, this.listScroll);
                this.listScroll = -1;
            }
        } catch (Throwable t) {
            this.treeScroll = this.listScroll = -1;
        }
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        this.collect();
        int ts = this.treeScroll, ls = this.listScroll;
        SFPoint keep = this.win.aFX();
        this.hA(false);
        this.hA(true);
        if (this.win != null) this.win.x(keep);
        this.treeScroll = ts;
        this.listScroll = ls;
    }

    void act(int kind, int arg) {
        this.collect();
        switch (kind) {
            case A_CLOSE:
                this.hA(false);
                return;
            case A_TAB:
                tab = arg;
                this.listScroll = -1;
                if (tab == TAB_MINE) DfUiAuction.requestMine();
                if (tab == TAB_MARKET) DfUiAuction.requestList(DfUiAuction.page);
                break;
            case A_NODE: {
                DfUiAuction.Node n = arg >= 0 && arg < this.treeRows.size() ? (DfUiAuction.Node) this.treeRows.get(arg) : null;
                if (n != null && !n.leaf && DfUiAuction.search.trim().length() == 0) DfUiAuction.toggle(n);
                DfUiAuction.node = n == null ? 0 : n.type;
                selected = -1;
                this.listScroll = -1;
                DfUiAuction.requestList(0);
                if (n != null && n.leaf) DfUiAuction.requestHist(n.type);
                break;
            }
            case A_ROW: {
                if (arg < 0 || arg >= DfUiAuction.rows.size()) return;
                DfUiAuction.Row r = (DfUiAuction.Row) DfUiAuction.rows.get(arg);
                selected = r.id;
                bidText = Long.toString(r.next);
                if (r.res != DfUiAuction.histRes) DfUiAuction.requestHist(r.res);
                break;
            }
            case A_SORT: {
                String key = SORT_KEYS[arg];
                DfUiAuction.sort = DfUiAuction.sort.equals(key) ? "-" + key : key;
                if (DfUiAuction.sort.equals("-name") || DfUiAuction.sort.equals("-seller") || DfUiAuction.sort.equals("-time")) DfUiAuction.sort = "new";
                DfUiAuction.requestList(0);
                break;
            }
            case A_PAGE: {
                int p = DfUiAuction.page + arg;
                if (p < 0 || p >= DfUiAuction.pages) return;
                this.listScroll = -1;
                DfUiAuction.requestList(p);
                break;
            }
            case A_FIND:
                DfUiAuction.search = searchText.trim();
                DfUiAuction.minPrice = Math.max(0, DfUiAuction.l(minText));
                DfUiAuction.maxPrice = Math.max(0, DfUiAuction.l(maxText));
                this.treeScroll = -1;
                DfUiAuction.requestList(0);
                break;
            case A_KIND:
                DfUiAuction.kindFilter = arg == 1 ? "buy" : arg == 2 ? "auction" : "all";
                DfUiAuction.requestList(0);
                break;
            case A_EXPAND:
                chartBig = !chartBig;
                break;
            case A_BUY: {
                DfUiAuction.Row r = selectedRow();
                if (r != null) DfUiAuction.send("!ah buy " + r.id + " " + r.buyout);
                DfUiAuction.say("Buying...", false);
                break;
            }
            case A_BID: {
                DfUiAuction.Row r = selectedRow();
                long amt = DfUiAuction.l(bidText);
                if (r == null || amt <= 0) return;
                DfUiAuction.send("!ah bid " + r.id + " " + amt);
                DfUiAuction.say("Bidding " + DfUiAuction.gold(amt) + "...", false);
                break;
            }
            case A_CANCEL: {
                DfUiAuction.Row r = selectedRow();
                if (r != null) DfUiAuction.send("!ah cancel " + r.id);
                break;
            }
            case A_CANCEL_MINE:
                if (arg >= 0 && arg < this.mineIds.size()) DfUiAuction.send("!ah cancel " + this.mineIds.get(arg));
                break;
            case A_SELL_KIND:
                sellKind = (char) arg;
                break;
            case A_HOURS:
                sellHours = arg;
                break;
            case A_CLEAR:
                DfUiAuction.clearSell();
                break;
            case A_LIST: {
                long p1 = DfUiAuction.l(priceText), p2 = sellKind == 'A' ? DfUiAuction.l(buyoutText) : 0;
                if (!DfUiAuction.sellOk) {
                    DfUiAuction.say("Put an item from your backpack in the sell box first.", true);
                    break;
                }
                if (p1 <= 0) {
                    DfUiAuction.say("Set a price.", true);
                    break;
                }
                DfUiAuction.send("!ah sell " + DfUiAuction.sellGuid + " " + sellKind + " " + p1 + " " + Math.max(0, p2) + " " + sellHours);
                DfUiAuction.say("Listing...", false);
                DfUiAuction.clearSell();
                priceText = "";
                buyoutText = "";
                break;
            }
            case A_REFRESH:
                DfUiAuction.requestMine();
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
                DfUiAuctionWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfAuction", "action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    // ---- building blocks ------------------------------------------------------------------------------------------------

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

    /** an item's inventory icon (aur.gb(type).kS(), as the game's own item slots), scaled into a square; never takes the mouse */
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
        bpb e = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, FIELD_H), style, 60);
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

    /** an invisible click area (row / tree line): the text under it stays visible */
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
            super(DfUiAuctionWindow.this.Ud, null, pos, size, SFControlButton$Mode.Click, DfUiAuctionWindow.this.sk.control);
        }
    }
}

final class DfUiAuctionWindowText {
    private DfUiAuctionWindowText() {
    }

    static String shorten(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, Math.max(1, n - 3)) + "...";
    }
}
