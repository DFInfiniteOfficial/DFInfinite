// override_ui (portal network 2026-11-01, Research/Notes/PORTAL_NETWORK_DESIGN.md): the Portal Network window. Opened only by the
// server (F on a Portal Chamber: "[pnet] open" + the destination list), in UI mode like the Auction House (cursor on while it is open,
// mouse look back when it closes). Left: the destinations in two groups - RACIAL CITIES (by race, the capital first and marked) and
// WORLD PORTALS - each row with its region and distance. Right: the selected destination (kind, region, tile, distance, cost) and the
// Teleport button; while the 30 s channel runs, a progress bar with the seconds left and Cancel (the server interrupts it when the
// player moves, is hit or takes damage). Look: the premium 9-slice art of the creator / crafting window (gui/dfui/lobby/cc9) on the
// /admin skin.
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiPortalNetWindow
extends eqn {
    static final int KEY_ESC = 27, PAD = 16, ROW_H = 30, GROUP_H = 36, RACE_H = 26, BANNER = 64, BTN_H = 40, VP_CHROME = 34, TRACK_H = 14;
    static final int A_CLOSE = 0, A_ROW = 1, A_GO = 2, A_CANCEL = 3;
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    private static DfUiPortalNetWindow instance;

    private final DfAdminSkin sk;
    private duq go, iron;
    private evp h1, h2, groupText, raceText, body, bodyB, dim, small, accent, err, banner;
    private egc win;
    private hfa root;
    private cvv listView;
    private int listScroll = -1, builtVersion = -1, trackW;
    private final List hints = new ArrayList(), rowIds = new ArrayList();
    private DfUiOverlay fill;
    private dck secsText;
    private String shownSecs;
    private int shownFill = -1;
    private boolean builtChannel;

    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiPortalNetWindow.this.aGQ()) DfUiPortalNetWindow.this.hA(false);
            return true;
        }
    };

    private DfUiPortalNetWindow(bcs ud) {
        super(ud, null, "DFUI_PORTALNET", 277, null);
        this.sk = new DfAdminSkin(ud);
    }

    static boolean shown, guiByUs, closedByServer;

    static void open(bcs ud) {
        try {
            if (instance == null || instance.Ud != ud) instance = new DfUiPortalNetWindow(ud);
            if (instance.aGQ()) instance.rebuild();
            else instance.hA(true);
            shown = instance.aGQ();
            if (shown && !ud.IY()) {   // F happens in game mode (mouse look): cursor on while the window is open, as the Auction House
                ud.c(true, true);
                guiByUs = true;
            }
        } catch (Throwable t) {
            dkh.c(4, "DfPortalNet", "window: " + t);
        }
    }

    static void closeFromServer() {
        try {
            if (isOpen()) {
                closedByServer = true;
                instance.hA(false);
            }
        } catch (Throwable t) {
            dkh.c(4, "DfPortalNet", "close: " + t);
        }
    }

    static boolean isOpen() {
        return instance != null && instance.aGQ();
    }

    private static void closed() {
        if (!shown || isOpen()) return;
        shown = false;
        if (!closedByServer) DfUiPortalNet.send("!pnet bye");
        closedByServer = false;
        if (guiByUs) {
            guiByUs = false;
            try {
                if (instance != null && instance.Ud.IY()) instance.Ud.c(false, true);
            } catch (Throwable t) {
                dkh.c(4, "DfPortalNet", "gui mode: " + t);
            }
        }
    }

    /** every frame (DfUiPortalNet.frame) */
    static void poll() {
        closed();
        DfUiPortalNetWindow w = instance;
        if (w == null || !w.aGQ()) return;
        if (w.builtVersion != DfUiPortalNet.version || w.builtChannel != DfUiPortalNet.channelling) {
            w.rebuild();
            return;
        }
        w.restoreScroll();
        w.tickBar();
    }

    /** the channel bar: width and seconds follow the clock without a rebuild */
    private void tickBar() {
        if (!DfUiPortalNet.channelling || this.fill == null) return;
        long now = System.currentTimeMillis();
        int fw = Math.max(2, (int) (this.trackW * DfUiPortalNet.progress(now)));
        if (fw != this.shownFill) {
            try {
                this.fill.e(new SFSize(fw, TRACK_H));
            } catch (Throwable t) {
                // next frame
            }
            this.shownFill = fw;
        }
        long left = Math.max(0, (DfUiPortalNet.channelEnd - now + 999) / 1000);
        String s = left + " s";
        if (!s.equals(this.shownSecs) && this.secsText != null) {
            try {
                this.secsText.D(s);
            } catch (Throwable t) {
                // next frame
            }
            this.shownSecs = s;
        }
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiPortalNetWindow.this.Ud, (String) null, pos, size, DfUiPortalNetWindow.this.sk.windowFrame);
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiPortalNetWindow.this.hints;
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
                    while (l.size() < 2) l.add(new az(((bcs) this.fvt).dED, " "));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    private void skins() {
        if (this.go != null) return;
        SFColorRGBA white = new SFColorRGBA(1f, 1f, 1f, 1f);
        this.go = DfUiCraftWindow.nine(this.Ud, "go", 16, DfUiCraftWindow.centred(16, 700, white), 12, 4, 12, 4);
        this.iron = DfUiCraftWindow.nine(this.Ud, "iron", 16, DfUiCraftWindow.centred(14, 600, this.sk.text), 12, 4, 12, 4);
        this.banner = DfAdminSkin.text(24, 700, this.sk.text, true);
        this.h1 = DfAdminSkin.text(22, 700, this.sk.text, false);
        this.h2 = DfAdminSkin.text(15, 700, this.sk.text, false);
        this.groupText = DfAdminSkin.text(15, 700, this.sk.accent, false);
        this.raceText = DfAdminSkin.text(13, 700, this.sk.textDim, false);
        this.body = DfAdminSkin.text(14, 400, this.sk.text, false);
        this.bodyB = DfAdminSkin.text(14, 700, this.sk.text, false);
        this.dim = DfAdminSkin.text(13, 400, this.sk.textDim, false);
        this.small = DfAdminSkin.text(12, 400, this.sk.textDim, false);
        this.accent = DfAdminSkin.text(14, 700, this.sk.accent, false);
        this.err = DfAdminSkin.text(13, 600, this.sk.danger, false);
    }

    // ---- build -----------------------------------------------------------------------------------------------------------

    protected egc jT() {
        this.skins();
        this.hints.clear();
        this.rowIds.clear();
        this.fill = null;
        this.secsText = null;
        this.shownSecs = null;
        this.shownFill = -1;
        this.builtVersion = DfUiPortalNet.version;
        this.builtChannel = DfUiPortalNet.channelling;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int W = Math.max(860, Math.min(1000, sw - 40)), H = Math.max(560, Math.min(720, sh - 60));
        SFSize size = new SFSize(W, H);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 300, barH, this.sk.title, "Portal Network");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, null));
        this.hint(close, new String[]{"Close", "Esc closes it too. A running channel goes on."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int cw = client.W - 2 * PAD, ch = client.H;
        try {
            this.card(this.root, PAD, 8, cw, BANNER - 8, true);
            String here = DfUiPortalNet.hereName.length() > 0 ? DfUiPortalNet.hereName.toUpperCase() : "PORTAL NETWORK";
            this.text(this.root, PAD, 12, cw, 32, this.banner, "PORTAL CHAMBER OF " + here);
            this.text(this.root, PAD, 40, cw, 18, DfAdminSkin.text(12, 400, this.sk.textDim, true),
                    "Any chamber reaches any other. Stand still for " + DfUiPortalNet.channelSecs + " seconds after Teleport - moving, a hit or damage stops it.");
            int y0 = BANNER + 10, foot = 30, h = ch - y0 - foot;
            int LW = Math.max(400, cw * 56 / 100), RW = cw - LW - 14;
            this.list(PAD, y0, LW, h);
            this.detail(PAD + LW + 14, y0, RW, h);
            String n = DfUiPortalNet.notice;
            if (n.length() > 0 && System.currentTimeMillis() - DfUiPortalNet.noticeAt > 30000) n = "";
            if (n.length() == 0) n = "Pick a destination, then Teleport. Free of charge.";
            this.text(this.root, PAD + 4, ch - 26, cw, 22, DfUiPortalNet.noticeError ? this.err : this.small, DfUiAuctionWindowText.shorten(n, 160));
        } catch (Throwable t) {
            dkh.c(4, "DfPortalNet", "build: " + t);
            this.text(this.root, PAD, 70, cw, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    /** left: RACIAL CITIES by race (capital first, marked), then WORLD PORTALS */
    private void list(int x, int y, int w, int h) {
        int pw = w - VP_CHROME + 8;
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), this.sk.panelTransparent);
        int ry = 4;
        ry = this.group(panel, ry, pw, "RACIAL CITIES");
        for (int r = 0; r < DfUiPortalNet.RACES.length; r++) {
            List in = new ArrayList();
            for (int i = 0; i < DfUiPortalNet.dests.size(); i++) {
                DfUiPortalNet.Dest d = (DfUiPortalNet.Dest) DfUiPortalNet.dests.get(i);
                if (!d.world() && d.race.equalsIgnoreCase(DfUiPortalNet.RACES[r])) in.add(d);
            }
            if (in.isEmpty()) continue;
            this.text(panel, 12, ry + 4, pw - 24, 20, this.raceText, DfUiPortalNet.RACE_NAMES[r].toUpperCase());
            ry += RACE_H;
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < in.size(); i++) {
                    DfUiPortalNet.Dest d = (DfUiPortalNet.Dest) in.get(i);
                    if (d.capital == (pass == 0)) ry = this.row(panel, ry, pw, d);
                }
            }
        }
        ry += 6;
        ry = this.group(panel, ry, pw, "WORLD PORTALS");
        for (int i = 0; i < DfUiPortalNet.dests.size(); i++) {
            DfUiPortalNet.Dest d = (DfUiPortalNet.Dest) DfUiPortalNet.dests.get(i);
            if (d.world()) ry = this.row(panel, ry, pw, d);
        }
        if (DfUiPortalNet.dests.isEmpty()) this.text(panel, 12, ry + 6, pw - 24, 22, this.dim, "Loading the destinations...");
        panel.aJ(pw, Math.max(ry + 8, h - 16));
        this.listView = new cvv(this.Ud, null, new SFPoint(x - 4, y), new SFSize(w + 8, h), this.sk.viewport);
        this.listView.akR().bPe().a(panel);
        this.root.c(this.listView);
    }

    private int group(hfa panel, int y, int w, String name) {
        this.text(panel, 8, y + 8, w - 16, 22, this.groupText, name);
        this.rect(panel, 8, y + GROUP_H - 4, w - 16, 1, this.sk.textMuted);
        return y + GROUP_H;
    }

    private int row(hfa panel, int y, int w, DfUiPortalNet.Dest d) {
        boolean here = d.id.equals(DfUiPortalNet.hereId), sel = d.id.equals(DfUiPortalNet.selected);
        if (sel) this.rect(panel, 4, y + 1, w - 8, ROW_H - 2, this.sk.cardBg);
        this.text(panel, 24, y + 5, w - 250, 22, here ? this.dim : sel ? this.accent : d.capital ? this.bodyB : this.body,
                d.name + (here ? "  (you are here)" : ""));
        if (d.capital) this.text(panel, w - 226, y + 7, 70, 20, DfAdminSkin.text(11, 700, this.sk.accent, false), "CAPITAL");
        this.text(panel, w - 150, y + 7, 80, 20, this.small, d.tile);
        this.text(panel, w - 74, y + 7, 70, 20, this.dim, here ? "-" : DfUiPortalNet.km(d.metres));
        if (!here) {
            int k = this.rowIds.size();
            this.rowIds.add(d.id);
            this.hit(panel, 4, y, w - 8, ROW_H, new Act(A_ROW, d.id), new String[]{d.name, DfUiPortalNet.kindText(d) + (d.region.length() > 0 ? ", " + d.region : ""),
                "Click: select, then Teleport"});
        }
        return y + ROW_H;
    }

    /** right: the selected destination + Teleport, or the running channel + Cancel */
    private void detail(int x, int y, int w, int h) {
        this.card(this.root, x, y, w, h, false);
        int ix = x + 18, iw = w - 36, ty = y + 18;
        if (DfUiPortalNet.channelling) {
            this.text(this.root, ix, ty, iw, 18, this.raceText, "TRAVELLING TO");
            ty += 22;
            this.text(this.root, ix, ty, iw, 30, this.h1, DfUiPortalNet.channelTo);
            ty += 44;
            this.trackW = iw;
            this.rect(this.root, ix, ty, iw, TRACK_H, this.sk.inputBg);
            this.fill = this.rect(this.root, ix, ty, 2, TRACK_H, this.sk.accent);
            ty += TRACK_H + 10;
            this.secsText = this.text(this.root, ix, ty, iw, 24, this.accent, "");
            ty += 30;
            this.text(this.root, ix, ty, iw, 20, this.dim, "Stand still. Moving, a hit or damage interrupts the channel.");
            bua c = this.button(this.root, ix, y + h - 18 - BTN_H, iw, BTN_H, this.iron, "Cancel", new Act(A_CANCEL, null));
            this.hint(c, new String[]{"Cancel", "Stops the channel; you stay here."});
            this.tickBar();
            return;
        }
        DfUiPortalNet.Dest d = DfUiPortalNet.find(DfUiPortalNet.selected);
        if (d == null) {
            this.text(this.root, ix, ty, iw, 18, this.raceText, "DESTINATION");
            ty += 24;
            this.text(this.root, ix, ty, iw, 24, this.dim, "Select a destination on the left.");
            ty += 40;
            this.text(this.root, ix, ty, iw, 20, this.small, DfUiPortalNet.dests.size() + " chambers: every racial city and 8 world portals.");
            bua b = this.button(this.root, ix, y + h - 18 - BTN_H, iw, BTN_H, this.iron, "Teleport", null);
            this.hint(b, new String[]{"Teleport", "Select a destination first."});
            return;
        }
        this.text(this.root, ix, ty, iw, 18, this.raceText, "DESTINATION");
        ty += 22;
        this.text(this.root, ix, ty, iw, 30, this.h1, d.name);
        ty += 40;
        ty = this.fact(ix, ty, iw, "Kind", DfUiPortalNet.kindText(d));
        ty = this.fact(ix, ty, iw, "Region", d.region.length() > 0 ? d.region : "-");
        ty = this.fact(ix, ty, iw, "Tile", d.tile);
        ty = this.fact(ix, ty, iw, "Distance", DfUiPortalNet.km(d.metres));
        ty = this.fact(ix, ty, iw, "Cost", DfUiPortalNet.costText(d.cost));
        ty = this.fact(ix, ty, iw, "Channel", DfUiPortalNet.channelSecs + " s, standing still");
        bua b = this.button(this.root, ix, y + h - 18 - BTN_H - 6, iw, BTN_H + 6, this.go, "Teleport to " + d.name, new Act(A_GO, d.id));
        this.hint(b, new String[]{"Teleport", "Starts the " + DfUiPortalNet.channelSecs + " s channel. Stand still until it completes."});
    }

    private int fact(int x, int y, int w, String k, String v) {
        this.text(this.root, x, y, 100, 22, this.dim, k);
        this.text(this.root, x + 100, y, w - 100, 22, this.body, v);
        return y + 28;
    }

    private void restoreScroll() {
        try {
            if (this.listScroll > 0 && this.listView != null && this.listView.isInitialized()) {
                ((esa) this.listView.akR().bPe()).g(SFDimension.VERTICAL, this.listScroll);
                this.listScroll = -1;
            }
        } catch (Throwable t) {
            this.listScroll = -1;
        }
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        int ls = DfUiAuctionWindow.scroll(this.listView);
        SFPoint keep = this.win.aFX();
        this.hA(false);
        this.hA(true);
        if (this.win != null) this.win.x(keep);
        this.listScroll = ls;
    }

    void act(int kind, String arg) {
        switch (kind) {
            case A_CLOSE:
                this.hA(false);
                return;
            case A_ROW:
                DfUiPortalNet.selected = arg;
                break;
            case A_GO:
                DfUiPortalNet.go(arg);
                DfUiPortalNet.say("Opening the way...", false);
                break;
            case A_CANCEL:
                DfUiPortalNet.cancel();
                break;
            default:
                return;
        }
        this.rebuild();
    }

    final class Act
    implements hcz, kii {
        private final int kind;
        private final String arg;

        Act(int kind, String arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                DfUiPortalNetWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfPortalNet", "action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    // ---- building blocks (as DfUiAuctionWindow) ---------------------------------------------------------------------------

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

    private ids card(alc parent, int x, int y, int w, int h, boolean hi) {
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.flatCard);
        c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), hi ? this.sk.cardHiBorder : this.sk.cardBorder));
        parent.c(c);
        return c;
    }

    private DfUiOverlay rect(alc parent, int x, int y, int w, int h, SFColorRGBA c) {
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
            super(DfUiPortalNetWindow.this.Ud, null, pos, size, SFControlButton$Mode.Click, DfUiPortalNetWindow.this.sk.control);
        }
    }
}
