// override_ui (game mode protocol v1, 2026-10-24, Source/notes/game_mode_protocol.md 5): the game-mode window (teampick /
// teamstone <team>), opened ONLY by the server's "[mode] open <window> [arg]" line (F on the lobby bindstone / a team stone)
// and closed by "[mode] close <window>", Esc or the close button. The layout is DfUiModeLayout (pure; drawn headless by
// Source/tools/mode_render.py); this class turns its calls into New UI components in the /admin skin (DfAdminSkin), like
// DfUiCrosshairWindow. While open it rebuilds in place whenever the server's broadcast changed something (DfUiMode.changes,
// at most 4 times a second) and counts the phase / auto-start seconds down every half second without a rebuild.
// Buttons queue "!mode join|leave|ready|vote ..." (DfUiMode.request); the server answers with a fresh broadcast.
// Unknown window names are ignored (forward compatibility). Never opened on a server without a game mode.
// v1.1: modifier buttons ("!mode mod <id> on|off"), any vote type; a second instance shows the RESULT board when "score"
// arrives - in game mode (mid-fight) it is shown sticky without the cursor and without taking the keyboard, and closes by itself
// after 30 s; "Last result" on the team stone opens it again. Small screens get the compact layout (DfUiModeLayout compact).
import java.util.HashMap;
import java.util.Map;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiModeWindow
extends eqn
implements DfUiModeLayout.Sink {
    static final int KEY_ESC = 27;
    private static DfUiModeWindow instance, result;
    String window = "", arg = "";
    private int builtChanges = -1, builtLoad = -1;
    private long lastBuild, lastLive, closeAt;
    private boolean guiByUs;
    private final boolean isResult;

    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private final Map live = new HashMap();         // id -> dck
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiModeWindow.this.aGQ()) DfUiModeWindow.this.hideWin();
            return true;
        }
    };

    private DfUiModeWindow(bcs ud, boolean isResult) {
        super(ud, null, isResult ? "DFUI_MODE_RESULT" : "DFUI_MODE", isResult ? 276 | 512 : 276, null);   // 512: the result never takes the keyboard focus
        this.sk = new DfAdminSkin(ud);
        this.isResult = isResult;
        if (isResult) this.window = DfUiModeLayout.RESULT;
    }

    private static DfUiModeWindow get() {
        if (amh.aHw == null) return null;
        bcs ud = amh.aHw.cM();
        if (ud == null) return null;
        if (instance == null || instance.Ud != ud) instance = new DfUiModeWindow(ud, false);
        return instance;
    }

    private static DfUiModeWindow getResult() {
        if (amh.aHw == null) return null;
        bcs ud = amh.aHw.cM();
        if (ud == null) return null;
        if (result == null || result.Ud != ud) result = new DfUiModeWindow(ud, true);
        return result;
    }

    /** the end-of-match board (a "score" line, or the Last result button) */
    static void openResult(boolean byServer) {
        if (!DfUiMode.active || DfUiMode.score.isEmpty()) return;
        try {
            DfUiModeWindow x = getResult();
            if (x == null) return;
            if (x.aGQ()) x.rebuild();
            else x.hA(true);
            x.closeAt = byServer ? System.currentTimeMillis() + 30000L : 0L;
            x.sticky();
            dkh.c(3, "DfUiMode", "window result: " + DfUiMode.resultTitle() + ", " + DfUiMode.score.size() + " players, guiMode=" + x.Ud.IY());
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "result: " + t);
        }
    }

    /** in game mode (no cursor) the game shows only sticky windows: the result board is made sticky there */
    private void sticky() {
        if (this.isResult && this.aGQ() && !this.Ud.IY()) this.aGP().g(true, true);
    }

    static boolean known(String w) {
        return w.equals(DfUiModeLayout.TEAMPICK) || w.equals(DfUiModeLayout.TEAMSTONE) || w.equals(DfUiModeLayout.LOADOUTS);
    }

    // ---- server requests (DfUiMode.frame) --------------------------------------------------------------------------------

    static void open(String w, String a) {
        if (!DfUiMode.active || !known(w)) return;
        try {
            DfUiModeWindow x = get();
            if (x == null) return;
            x.window = w;
            x.arg = a == null ? "" : a;
            if (w.equals(DfUiModeLayout.LOADOUTS) && !DfUiLoadout.catalogComplete) DfUiLoadout.requestCatalog();   // spec 9.6: the builder's catalog
            if (x.aGQ()) x.rebuild();
            else x.hA(true);
            // [2026-10-24 fix] F on a stone happens in game mode (mouse look): a window opened there exists but the game shows
            // non-sticky windows only in GUI mode (bcs.IY) - switch the cursor / GUI mode on, as the game's own interaction
            // windows do, and switch it off again when the server or the player closes this window
            if (!x.Ud.IY()) {
                x.Ud.c(true, true);
                x.guiByUs = true;
            }
            egc g = x.aGQ() ? x.aGP() : null;
            dkh.c(3, "DfUiMode", "window " + w + (x.arg.length() > 0 ? " " + x.arg : "") + ": open=" + x.aGQ()
                    + (g != null ? " at " + g.aFX() + " size " + g.getWidth() + "x" + g.getHeight() + " shown=" + g.aGd() : "")
                    + " guiMode=" + x.Ud.IY() + " screen " + x.Ud.iqK.getWidth() + "x" + x.Ud.iqK.getHeight());
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "open " + w + ": " + t);
        }
    }

    /** close the window if it shows w ("*" = whatever it shows) */
    static void close(String w) {
        try {
            if (instance != null && instance.aGQ() && (w.equals("*") || w.equals(instance.window))) instance.hideWin();
            if (result != null && result.aGQ() && (w.equals("*") || w.equals(DfUiModeLayout.RESULT))) result.hideWin();
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "close " + w + ": " + t);
        }
    }

    /** every frame while a mode is on: rebuild after a broadcast, count the seconds down */
    static void frame(long now) {
        if (instance != null) instance.tick(now);
        if (result != null) result.tick(now);
    }

    private void tick(long now) {
        DfUiModeWindow x = this;
        if (!x.aGQ()) return;
        if (x.closeAt > 0L && now >= x.closeAt) {
            x.closeAt = 0L;
            x.hideWin();
            return;
        }
        if (!DfUiMode.active) {
            x.hideWin();
            return;
        }
        if (x.isResult) return;                                   // the board changes only with a new "score" line
        boolean load = x.window.equals(DfUiModeLayout.LOADOUTS);   // the loadouts window rebuilds only for its own data (typing stays undisturbed)
        if ((load ? DfUiLoadout.changes != x.builtLoad : DfUiMode.changes != x.builtChanges) && now - x.lastBuild >= 250L) {
            x.rebuild();
            return;
        }
        if (now - x.lastLive >= 500L) {
            x.lastLive = now;
            x.setLive(DfUiModeLayout.ID_PHASE, DfUiMode.phaseTitle(now));
            x.setLive(DfUiModeLayout.ID_STATUS, DfUiMode.statusLine(now));
            x.setLive(DfUiModeLayout.ID_START, DfUiMode.startLine(now));
            x.setLive(DfUiModeLayout.ID_NOTICE, DfUiMode.noticeText(now));
            x.pollSearch(now);
        }
    }

    /** close; if opening switched GUI mode on, back to game mode (mouse look) as before the F */
    void hideWin() {
        this.hA(false);
        if (this.guiByUs) {
            this.guiByUs = false;
            try {
                if (this.Ud.IY()) this.Ud.c(false, true);
            } catch (Throwable t) {
                dkh.c(4, "DfUiMode", "gui mode: " + t);
            }
        }
    }

    private void setLive(int id, String s) {
        dck l = (dck)this.live.get(new Integer(id));
        try {
            if (l != null) l.D(s);
        } catch (Throwable t) {
            // rebuilt on the next change
        }
    }

    // ---- window ----------------------------------------------------------------------------------------------------------

    protected egc jT() {
        long now = System.currentTimeMillis();
        this.live.clear();
        if (this.edits != null) {
            this.readEdits();
            this.edits.clear();
        }
        this.builtChanges = DfUiMode.changes;
        this.builtLoad = DfUiLoadout.changes;
        this.lastBuild = now;
        this.lastLive = now;
        String window = this.window, arg = this.arg;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int cw = Math.min(DfUiModeLayout.width(window), Math.max(400, sw - 2 * e - 8));
        // measure first (a recording pass), then size the window to fit
        int avail = Math.max(200, sh - barH - e - 16);
        int chNeed = DfUiModeLayout.build(new Measure(), window, arg, cw, now, false);
        boolean compact = chNeed > avail;                       // small screen: fewer roster rows, no hint lines
        if (compact) chNeed = DfUiModeLayout.build(new Measure(), window, arg, cw, now, true);
        this.compact = compact;
        int ch = Math.min(chNeed, avail);
        SFSize size = new SFSize(cw + 2 * e, ch + barH + e);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - size.W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new egc(this.Ud, (String)null, pos, size, this.sk.windowFrame);
        String title = DfUiModeLayout.title(window, arg);
        int tw = this.Ud.b(DfAdminSkin.font(18, 700), title).W + 16;
        this.label(this.win, e + 8, 0, tw, barH, this.sk.title, title);
        this.label(this.win, e + 8 + tw + 4, 0, Math.max(40, size.W - 2 * e - tw - 60), barH, this.sk.small, DfUiModeLayout.subtitle());
        this.icon(this.win, size.W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(DfUiModeLayout.A_CLOSE, ""));
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        try {
            DfUiModeLayout.build(this, window, arg, client.W, now, this.compact);
        } catch (Throwable t) {
            dkh.c(4, "DfUiMode", "build: " + t);
            this.label(this.root, 16, 16, 600, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private boolean compact;

    private void rebuild() {
        if (!this.aGQ()) return;
        SFPoint keep = this.win != null ? this.win.aFX() : null;
        this.hA(false);
        this.hA(true);
        if (keep != null && this.win != null) this.win.x(keep);
        this.sticky();
    }

    /** a Sink that only lets build() compute the height */
    static final class Measure
    implements DfUiModeLayout.Sink {
        public void panel(int x, int y, int w, int h, int style) {
        }

        public void fill(int x, int y, int w, int h, int rgb) {
        }

        public void text(int x, int y, int w, int h, int style, int rgb, String s, int id) {
        }

        public void button(int x, int y, int w, int h, int style, String s, int act, String arg) {
        }

        public void icon(int x, int y, int size, String resource, String category, int id) {
        }

        public void edit(int x, int y, int w, int h, int id, String text) {
        }
    }

    // ---- DfUiModeLayout.Sink ------------------------------------------------------------------------------------------------

    public void panel(int x, int y, int w, int h, int style) {
        if (style == DfUiModeLayout.P_HILITE) {
            this.root.c(new kkb(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.cardHiBorder));
            return;
        }
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style == DfUiModeLayout.P_PANE ? this.sk.flatInput : this.sk.flatCard);
        if (style == DfUiModeLayout.P_CARD) c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), this.sk.cardBorder));
        this.root.c(c);
    }

    public void fill(int x, int y, int w, int h, int rgb) {
        DfUiOverlay o = new DfUiOverlay(this.Ud, new SFPoint(x, y), new SFSize(w, h), DfCrosshairView.FLAT);
        o.b(colour(rgb));
        this.root.c(o);
    }

    static SFColorRGBA colour(int rgb) {
        return new SFColorRGBA(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, 1f);
    }

    evp style(int t, int rgb) {
        if (rgb >= 0) {
            SFColorRGBA c = colour(rgb);
            switch (t) {
                case DfUiModeLayout.T_TEAM: return DfAdminSkin.text(16, 700, c, false);
                case DfUiModeLayout.T_TAG: return DfAdminSkin.text(11, 700, c, true);
                case DfUiModeLayout.T_LABEL: return DfAdminSkin.text(13, 600, c, false);
                default: return DfAdminSkin.text(14, 400, c, false);
            }
        }
        switch (t) {
            case DfUiModeLayout.T_TITLE: return this.sk.title;
            case DfUiModeLayout.T_SUB: return this.sk.subheading;
            case DfUiModeLayout.T_BOLD: return this.sk.bodyBold;
            case DfUiModeLayout.T_SMALL: return this.sk.small;
            case DfUiModeLayout.T_LABEL: return this.sk.label;
            case DfUiModeLayout.T_OK: return this.sk.okText;
            case DfUiModeLayout.T_WARN: return this.sk.warnText;
            case DfUiModeLayout.T_MUTED: return DfAdminSkin.text(13, 400, this.sk.textMuted, false);
            case DfUiModeLayout.T_WRAP: return this.sk.smallWrap;
            case DfUiModeLayout.T_TAG: return DfAdminSkin.text(11, 700, this.sk.text, true);
            case DfUiModeLayout.T_CAPTION: return DfAdminSkin.text(12, 400, this.sk.textDim, true);
            default: return this.sk.body;
        }
    }

    public void text(int x, int y, int w, int h, int style, int rgb, String s, int id) {
        Txt t = new Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), this.style(style, rgb), s);
        this.root.c(t);
        if (id >= 0) this.live.put(new Integer(id), t);
    }

    public void button(int x, int y, int w, int h, int style, String s, int act, String a) {
        duq d = style == DfUiModeLayout.B_PRIMARY ? this.sk.btnPrimaryCard : style == DfUiModeLayout.B_DANGER ? this.sk.btnDangerCard
                : style < 0 ? this.sk.btnPickCard : this.sk.btnSecondaryCard;          // item tiles (TILE / TILE_ON): the plain pick card
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, d, s);
        b.eB().a(true, new Act(act, a));
        this.root.c(b);
    }

    /** an item icon: the game's own item art (resource tree -> aur sprite, fitted like the action bar does), else a category tile */
    public void icon(int x, int y, int size, String resource, String category, int id) {
        SFSize sz = new SFSize(size, size);
        if (resource != null) {
            try {
                int type = hsj.bvJ().getType(resource);
                if (type > 0) {
                    aur a = aur.gb(type);
                    // the jar's own item fit (er.a: shrink to the box, centred) positions the sprite INSIDE its parent, so the
                    // sprite sits in a click-through box of the icon's size (fitting a sprite placed in the window moved it to
                    // the window's corner - the "garbled icons" of the first builder)
                    DfUiIconBox box = new DfUiIconBox(this.Ud, new SFPoint(x, y), sz);
                    DfUiOverlay o = new DfUiOverlay(this.Ud, SFPoint.ZERO, sz, a.kS());
                    er.a(o, a.kV(), sz);
                    box.c(o);
                    this.root.c(box);
                    return;
                }
            } catch (Throwable t) {
                // unknown resource: the category tile below
            }
        }
        this.fill(x, y, size, size, DfUiLoadoutLayout.catColour(category));
        this.text(x, y, size, size, DfUiModeLayout.T_TAG, 0xFFFFFF, DfUiLoadoutLayout.catLetter(category), -1);
    }

    private final Map edits = new HashMap();        // edit id -> bpb

    public void edit(int x, int y, int w, int h, int id, String text) {
        bpb b = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.editCard, 24);
        b.Uy().iJ(text == null ? "" : text);
        b.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        final int eid = id;
        b.a(true, new kii() {                            // Enter: the search applies at once; in a name field it is kept
            public boolean cO() {
                DfUiModeWindow.this.act(eid == DfUiLoadoutLayout.E_SEARCH ? DfUiLoadoutLayout.A_SEARCH : -1, "");
                return true;
            }
        }, 13, SFKeyModifier.SetOfNone);
        this.root.c(b);
        this.edits.put(new Integer(id), b);
    }

    String editText(int id) {
        bpb b = (bpb)this.edits.get(new Integer(id));
        try {
            return b == null ? null : b.Uy().Dq();
        } catch (Throwable t) {
            return null;
        }
    }

    /** the name / search fields into the model (before every action and rebuild, so nothing typed is lost) */
    void readEdits() {
        String n = this.editText(DfUiLoadoutLayout.E_NAME);
        if (n == null) n = this.editText(DfUiLoadoutLayout.E_BNAME);
        if (n != null) DfUiLoadout.buildName = n;
        String q = this.editText(DfUiLoadoutLayout.E_SEARCH);
        if (q != null && !q.equals(DfUiLoadout.query)) {
            DfUiLoadout.query = q;
            DfUiLoadout.page = 0;
        }
    }

    private long lastSearchPoll;
    private String polledQuery = "";

    /** live search: the text in the search box is applied 0.4 s after the last key (the box keeps the focus) */
    void pollSearch(long now) {
        if (!this.window.equals(DfUiModeLayout.LOADOUTS) || DfUiLoadout.tab != DfUiLoadout.TAB_BUILD || now - this.lastSearchPoll < 400L) return;
        this.lastSearchPoll = now;
        String q = this.editText(DfUiLoadoutLayout.E_SEARCH);
        if (q == null) return;
        if (!q.equals(this.polledQuery)) {                     // still typing
            this.polledQuery = q;
            return;
        }
        if (!q.equals(DfUiLoadout.query)) {
            DfUiLoadout.query = q;
            DfUiLoadout.page = 0;
            this.rebuild();
            this.focusSearch();
        }
    }

    void focusSearch() {
        bpb b = (bpb)this.edits.get(new Integer(DfUiLoadoutLayout.E_SEARCH));
        try {
            if (b != null) b.aGt();
        } catch (Throwable t) {
            // no focus: Enter or the Search button still apply
        }
    }

    // ---- actions ---------------------------------------------------------------------------------------------------------

    void act(int kind, String a) {
        if (kind >= DfUiLoadoutLayout.A_TAB) {
            this.readEdits();
            if (DfUiLoadoutLayout.act(kind, a, System.currentTimeMillis())) this.rebuild();
            if (kind == DfUiLoadoutLayout.A_SEARCH) this.focusSearch();
            dkh.c(3, "DfUiMode", "loadout button " + kind + " " + a);
            return;
        }
        switch (kind) {
            case DfUiModeLayout.A_CLOSE:
                this.hideWin();
                return;
            case DfUiModeLayout.A_JOIN: DfUiMode.join(a); break;
            case DfUiModeLayout.A_LEAVE: DfUiMode.leave(); break;
            case DfUiModeLayout.A_READY: DfUiMode.ready(a.equals("on")); break;
            case DfUiModeLayout.A_VOTE: DfUiMode.vote(a); break;
            case DfUiModeLayout.A_MOD: {
                int sp = a.lastIndexOf(' ');
                if (sp > 0) DfUiMode.mod(a.substring(0, sp), a.substring(sp + 1).equals("on"));
                break;
            }
            case DfUiModeLayout.A_RESULT: openResult(false); return;
            case DfUiModeLayout.A_SPECTATE: DfUiMode.request("spectate on"); break;
            default: return;
        }
        dkh.c(3, "DfUiMode", "button " + kind + " " + a);
    }

    final class Act
    implements hcz {
        private final int kind;
        private final String a;

        Act(int kind, String a) {
            this.kind = kind;
            this.a = a;
        }

        public void w() {
            try {
                DfUiModeWindow.this.act(this.kind, this.a);
            } catch (Throwable t) {
                dkh.c(4, "DfUiMode", "action " + this.kind + ": " + t);
            }
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------------

    static final class Txt
    extends dck {
        Txt(bcs ud, SFPoint pos, SFSize size, evp style, String text) {
            super(ud, null, pos, size, style, text == null ? "" : text);
        }

        @Override
        protected boolean e(int x, int y) {
            return false;
        }
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }
}
