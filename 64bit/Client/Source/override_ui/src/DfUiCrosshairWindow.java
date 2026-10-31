// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md; owner: "new crosshair styles and settings so the
// player can change style, size and colour ... an entire UI for this ... smooth, intuitive, easy to understand, modern
// and versatile"). Opened from Options > Crosshair Options (drd) or the chat command /crosshair (amh -> DfCrosshair).
//
// The layout is DfCrosshairLayout (pure, also drawn headlessly by Source/tools/crosshair_render.py); this class turns its
// calls into New UI components in the /admin skin (DfAdminSkin). Sliders change the crosshair live while dragging (the
// value text, both preview scenes, the gallery tiles and the crosshair on screen follow at once, no rebuild); buttons,
// switches and swatches rebuild the window in place (the Action Bar Settings pattern). Everything is saved
// automatically 0.8 s after a change (DfCrosshair).
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiCrosshairWindow
extends eqn
implements DfCrosshairLayout.Sink {
    static final int KEY_ESC = 27, KEY_ENTER = 13;
    static final eig TGL_ON = new eig(40, 20, "gui/dfui/hud/tgl_on_normal.dds", "gui/dfui/hud/tgl_on_pressed.dds");
    static final eig TGL_OFF = new eig(40, 20, "gui/dfui/hud/tgl_off_normal.dds", "gui/dfui/hud/tgl_off_pressed.dds");

    private static DfUiCrosshairWindow instance;
    static final DfCrosshairLayout.State st = new DfCrosshairLayout.State();
    private static long resetArmedAt;

    private final DfAdminSkin sk;
    private final evp tMuted, tSmallCenter, tLabelMuted, tAccent, tAccentCenter, tOkWrap, tWarnWrap;
    private Win win;
    private hfa root;
    private boolean rebuilding;
    private final Map labels = new HashMap();      // value label id -> dck
    private final Map edits = new HashMap();       // edit id -> bpb
    private final Map views = new HashMap();       // view id -> DfCrosshairView
    private DfUiOverlay currentSwatch;
    private final List hints = new ArrayList();    // eqi, String[] pairs
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiCrosshairWindow.this.aGQ()) DfUiCrosshairWindow.this.hA(false);
            return true;
        }
    };

    private DfUiCrosshairWindow(bcs ud) {
        super(ud, null, "DFUI_CROSSHAIR", 276, null);
        this.sk = new DfAdminSkin(ud);
        this.tMuted = DfAdminSkin.text(13, 400, this.sk.textMuted, false);
        this.tSmallCenter = DfAdminSkin.text(12, 400, this.sk.textDim, true);
        this.tLabelMuted = DfAdminSkin.text(13, 600, this.sk.textMuted, false);
        this.tAccent = DfAdminSkin.text(13, 600, this.sk.accent, false);
        this.tAccentCenter = DfAdminSkin.text(12, 700, this.sk.accent, true);
        this.tOkWrap = new hbq(DfAdminSkin.font(13, 600), this.sk.ok, spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X.LEFT,
                spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y.TOP, true);
        this.tWarnWrap = new hbq(DfAdminSkin.font(13, 600), this.sk.warn, spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X.LEFT,
                spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y.TOP, true);
    }

    private static DfUiCrosshairWindow get(bcs ud) {
        if (instance == null || instance.Ud != ud) instance = new DfUiCrosshairWindow(ud);
        return instance;
    }

    // ---- opening -------------------------------------------------------------------------------------------------------

    static void toggle(bcs ud) {
        try {
            DfUiCrosshairWindow w = get(ud);
            if (w.aGQ()) {
                w.hA(false);
                return;
            }
            st.msg = "";
            w.hA(true);
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "window: " + t);
        }
    }

    /** open (or refresh) with a message */
    static void show(bcs ud, String msg, boolean warn) {
        try {
            DfUiCrosshairWindow w = get(ud);
            st.msg = msg;
            st.msgWarn = warn;
            if (w.aGQ()) w.rebuild();
            else w.hA(true);
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "window: " + t);
        }
    }

    static void showSlot(bcs ud, int slot, String msg) {
        st.slot = slot;
        show(ud, msg, false);
    }

    // ---- window ----------------------------------------------------------------------------------------------------------

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiCrosshairWindow.this.Ud, (String)null, pos, size, DfUiCrosshairWindow.this.sk.windowFrame);
        }

        @Override
        protected void B() {
            if (!DfUiCrosshairWindow.this.rebuilding) DfCrosshair.flush();
            super.B();
        }

        /** hover: the hint of the control under the pointer */
        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            List h = DfUiCrosshairWindow.this.hints;
            for (int i = 0; i + 1 < h.size(); i += 2) {
                eqi c = (eqi)h.get(i);
                boolean hit;
                try {
                    hit = c.isInitialized() && c.contains(c.b(this, p));
                } catch (Throwable t) {
                    hit = false;
                }
                if (hit) {
                    String[] lines = (String[])h.get(i + 1);
                    LinkedList l = new LinkedList();
                    for (int k = 0; k < lines.length; k++) l.add(new az(((bcs)this.fvt).dED, lines[k]));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    protected egc jT() {
        this.labels.clear();
        this.edits.clear();
        this.views.clear();
        this.hints.clear();
        this.currentSwatch = null;
        st.prefs = DfCrosshair.prefs;
        st.resetArmed = System.currentTimeMillis() - resetArmedAt < 5000L;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int W = Math.min(DfCrosshairLayout.W, Math.max(400, sw - 8));
        SFSize size = new SFSize(W, DfCrosshairLayout.clientHeight(sh, barH, e) + barH + e);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 200, barH, this.sk.title, "Crosshair");
        this.label(this.win, e + 120, 0, 300, barH, this.sk.small, "changes apply at once and are saved");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(DfCrosshairLayout.A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "Esc closes it too. Your crosshair is already saved."});
        bua reset = this.button0(this.win, W - e - 8 - 24 - 10 - 160, (barH - 30) / 2, 160, 30,
                st.resetArmed ? this.sk.btnDangerCard : this.sk.btnSecondaryCard, st.resetArmed ? "Click again" : "Reset to default",
                new Act(DfCrosshairLayout.A_RESET, 0));
        this.hint(reset, DfCrosshairLayout.H_RESET);
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        try {
            DfCrosshairLayout.build(this, st, client.W, client.H);
            this.refreshViews();
        } catch (Throwable t) {
            dkh.c(4, "DfCrosshair", "build: " + t);
            this.label(this.root, 16, 16, 600, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        this.rebuilding = true;
        try {
            SFPoint keep = this.win.aFX();
            this.hA(false);
            this.hA(true);
            if (this.win != null) this.win.x(keep);
        } finally {
            this.rebuilding = false;
        }
    }

    /** previews and tiles show the edited crosshair as it is now */
    private void refreshViews() {
        DfCrosshairProfile p = st.edited();
        double scale = DfCrosshairPrefs.resolutionScale(this.Ud.iqK.getHeight(), st.prefs.scaleRes);
        for (java.util.Iterator it = this.views.entrySet().iterator(); it.hasNext();) {
            Map.Entry en = (Map.Entry)it.next();
            int id = ((Integer)en.getKey()).intValue();
            DfCrosshairView v = (DfCrosshairView)en.getValue();
            try {
                if (id >= DfCrosshairLayout.V_TILE) v.show(DfCrosshairLayout.tileProfile(id - DfCrosshairLayout.V_TILE, p), 1.0, 0);
                else v.show(p, scale, 0);
            } catch (Throwable t) {
                dkh.c(4, "DfCrosshair", "preview: " + t);
            }
        }
        if (this.currentSwatch != null) this.currentSwatch.b(DfCrosshairView.colour(p.rgb, 100));
    }

    // ---- DfCrosshairLayout.Sink ---------------------------------------------------------------------------------------------

    public void panel(int x, int y, int w, int h, int style) {
        if (style == DfCrosshairLayout.P_HILITE) {
            this.root.c(new kkb(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.cardHiBorder));
            return;
        }
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style == DfCrosshairLayout.P_PANE ? this.sk.flatInput : this.sk.flatCard);
        c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), this.sk.cardBorder));
        this.root.c(c);
    }

    public void image(int x, int y, int w, int h, String texture) {
        lzk s = new lzk(DfCrosshairAtlas.SCENE_W, DfCrosshairAtlas.SCENE_H, texture, true, true);
        this.root.c(new DfUiOverlay(this.Ud, new SFPoint(x, y), new SFSize(w, h), s));
    }

    evp style(int t) {
        switch (t) {
            case DfCrosshairLayout.T_TITLE: return this.sk.title;
            case DfCrosshairLayout.T_SUB: return this.sk.subheading;
            case DfCrosshairLayout.T_BODY: return this.sk.body;
            case DfCrosshairLayout.T_BOLD: case DfCrosshairLayout.T_VALUE: return this.sk.bodyBold;
            case DfCrosshairLayout.T_LABEL: return this.sk.label;
            case DfCrosshairLayout.T_ACCENT: return this.tAccent;
            case DfCrosshairLayout.T_ACCENT_CENTER: return this.tAccentCenter;
            case DfCrosshairLayout.T_OK: return this.sk.okText;
            case DfCrosshairLayout.T_WARN: return this.sk.warnText;
            case DfCrosshairLayout.T_MUTED: return this.tMuted;
            case DfCrosshairLayout.T_SMALL_CENTER: return this.tSmallCenter;
            case DfCrosshairLayout.T_WRAP: return this.sk.smallWrap;
            case DfCrosshairLayout.T_LABEL_MUTED: return this.tLabelMuted;
            case DfCrosshairLayout.T_OK_WRAP: return this.tOkWrap;
            case DfCrosshairLayout.T_WARN_WRAP: return this.tWarnWrap;
            default: return this.sk.small;
        }
    }

    public void text(int x, int y, int w, int h, int style, String s, int id) {
        Txt t = new Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), this.style(style), s);
        this.root.c(t);
        if (id >= 0) this.labels.put(new Integer(id), t);
    }

    public void button(int x, int y, int w, int h, int style, String s, int act, int arg, String[] hint) {
        duq d = style == DfCrosshairLayout.B_PRIMARY ? this.sk.btnPrimaryCard : style == DfCrosshairLayout.B_DANGER ? this.sk.btnDangerCard
                : style == DfCrosshairLayout.B_PICK ? this.sk.btnPickCard : this.sk.btnSecondaryCard;
        bua b = this.button0(this.root, x, y, w, h, d, s, new Act(act, arg));
        if (hint != null) this.hint(b, hint);
    }

    public void toggle(int x, int y, boolean on, String label, int act, int arg, String[] hint) {
        jat b = this.icon(this.root, x, y + 4, on ? TGL_ON : TGL_OFF, new Act(act, arg));
        int tw = this.Ud.b(DfAdminSkin.font(14, 400), label).W;
        Txt t = new Txt(this.Ud, new SFPoint(x + 48, y), new SFSize(tw + 8, 28), this.sk.body, label);
        this.root.c(t);
        if (hint != null) {
            this.hint(b, hint);
            this.hint(t, hint);
        }
    }

    public void slider(int x, int y, int w, int h, int id, int min, int max, int step, int value, String[] hint) {
        dfq m = new dfq(new ksx(min, max, step), Math.max(min, Math.min(max, value)));
        gxf s = new gxf(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.Ud.baf, m, false);
        m.gO().a(true, new Slide(id, m));
        this.root.c(s);
        if (hint != null) this.hint(s, hint);
    }

    public void swatch(int x, int y, int w, int h, int rgb, boolean selected, int act, int arg, String[] hint) {
        if (act < 0) {                                   // the current colour: a plain square
            ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.flatInput);
            c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), this.sk.cardBorder));
            this.root.c(c);
            DfUiOverlay o = new DfUiOverlay(this.Ud, new SFPoint(x + 4, y + 4), new SFSize(w - 8, h - 8), DfCrosshairView.FLAT);
            o.b(DfCrosshairView.colour(rgb, 100));
            this.root.c(o);
            this.currentSwatch = o;
            return;
        }
        if (selected) this.root.c(new kkb(this.Ud, null, new SFPoint(x - 3, y - 3), new SFSize(w + 6, h + 6), this.sk.cardHiBorder));
        bua b = this.button0(this.root, x, y, w, h, this.sk.btnPickCard, "", new Act(act, arg));
        DfUiOverlay o = new DfUiOverlay(this.Ud, new SFPoint(x + 4, y + 4), new SFSize(w - 8, h - 8), DfCrosshairView.FLAT);
        o.b(DfCrosshairView.colour(rgb, 100));
        this.root.c(o);
        if (hint != null) this.hint(b, hint);
    }

    public void crosshair(int x, int y, int w, int h, int id) {
        DfCrosshairView v = new DfCrosshairView(this.Ud, new SFPoint(x, y), new SFSize(w, h));
        this.root.c(v);
        this.views.put(new Integer(id), v);
    }

    public void edit(int x, int y, int w, int h, int id, String text) {
        bpb b = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.editCard, id == DfCrosshairLayout.E_CODE ? 64 : 12);
        b.Uy().iJ(text);
        b.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        final int act = id == DfCrosshairLayout.E_CODE ? DfCrosshairLayout.A_USE : id == DfCrosshairLayout.E_HEX ? DfCrosshairLayout.A_HEX
                : DfCrosshairLayout.A_OUT_HEX;
        b.a(true, new kii() {                            // Enter = the button next to the field
            public boolean cO() {
                new Act(act, 0).w();
                return true;
            }
        }, KEY_ENTER, SFKeyModifier.SetOfNone);
        this.root.c(b);
        this.edits.put(new Integer(id), b);
        if (id == DfCrosshairLayout.E_CODE) this.hint(b, DfCrosshairLayout.H_CODE);
        else this.hint(b, DfCrosshairLayout.H_HEX);
    }

    private String editText(int id) {
        bpb b = (bpb)this.edits.get(new Integer(id));
        try {
            return b == null ? "" : b.Uy().Dq();
        } catch (Throwable t) {
            return "";
        }
    }

    private void setEdit(int id, String text) {
        bpb b = (bpb)this.edits.get(new Integer(id));
        try {
            if (b != null) b.Uy().iJ(text);
        } catch (Throwable t) {
            // the field is rebuilt on the next change
        }
    }

    // ---- live slider changes -----------------------------------------------------------------------------------------------

    final class Slide
    implements hcz {
        private final int id;
        private final dfq m;

        Slide(int id, dfq m) {
            this.id = id;
            this.m = m;
        }

        public void w() {
            try {
                DfCrosshairProfile p = st.edited();
                DfCrosshairLayout.sliderSet(this.id, this.m.getValue(), p);
                DfCrosshair.changed();
                dck l = (dck)DfUiCrosshairWindow.this.labels.get(new Integer(this.id + DfCrosshairLayout.VALUE));
                if (l != null) l.D(DfCrosshairLayout.valueText(this.id, p));
                if (this.id == DfCrosshairLayout.S_R || this.id == DfCrosshairLayout.S_G || this.id == DfCrosshairLayout.S_B) {
                    DfUiCrosshairWindow.this.setEdit(DfCrosshairLayout.E_HEX, DfCrosshairProfile.hex(p.rgb));
                }
                DfUiCrosshairWindow.this.setEdit(DfCrosshairLayout.E_CODE, p.encode());
                DfUiCrosshairWindow.this.refreshViews();
            } catch (Throwable t) {
                dkh.c(4, "DfCrosshair", "slider " + this.id + ": " + t);
            }
        }
    }

    // ---- actions ---------------------------------------------------------------------------------------------------------

    void act(int kind, int arg) {
        DfCrosshairPrefs prefs = DfCrosshair.prefs;
        st.prefs = prefs;
        DfCrosshairProfile p = st.edited();
        boolean change = true;
        if (kind != DfCrosshairLayout.A_RESET) resetArmedAt = 0L;
        switch (kind) {
            case DfCrosshairLayout.A_CLOSE:
                this.hA(false);
                return;
            case DfCrosshairLayout.A_STYLE:
                p.style = arg;
                if (arg == DfCrosshairProfile.RUNE && !p.dot) p.dot = true;
                st.msg = "";
                break;
            case DfCrosshairLayout.A_PERWEAPON:
                prefs.setPerWeapon(arg != 0);
                if (arg != 0 && st.slot < 1) st.slot = DfCrosshair.liveSlot;
                st.msg = arg != 0 ? "Each weapon has its own crosshair now - pick Melee, Bow or Magic to change it." : "One crosshair for all weapons.";
                st.msgWarn = false;
                break;
            case DfCrosshairLayout.A_SLOT: st.slot = arg; change = false; st.msg = ""; break;
            case DfCrosshairLayout.A_SCALERES: prefs.scaleRes = !prefs.scaleRes; break;
            case DfCrosshairLayout.A_DOT: p.dot = !p.dot; break;
            case DfCrosshairLayout.A_ROUND: p.roundDot = !p.roundDot; break;
            case DfCrosshairLayout.A_SPREAD: p.spread = !p.spread; break;
            case DfCrosshairLayout.A_OUTLINE: p.outline = !p.outline; break;
            case DfCrosshairLayout.A_PRESET: p.rgb = DfCrosshairProfile.PRESETS[arg]; break;
            case DfCrosshairLayout.A_OUT_PRESET: p.outlineRgb = DfCrosshairProfile.OUTLINE_PRESETS[arg]; if (!p.outline) p.outline = true; break;
            case DfCrosshairLayout.A_OUT_THICK: p.outlineThick = arg; if (!p.outline) p.outline = true; break;
            case DfCrosshairLayout.A_HEX:
            case DfCrosshairLayout.A_OUT_HEX: {
                int v = DfCrosshairProfile.parseHex(this.editText(kind == DfCrosshairLayout.A_HEX ? DfCrosshairLayout.E_HEX : DfCrosshairLayout.E_OUT_HEX));
                if (v < 0) {
                    st.msg = "Not a colour: type it like #3CFF5A or 3cf.";
                    st.msgWarn = true;
                    change = false;
                } else if (kind == DfCrosshairLayout.A_HEX) {
                    p.rgb = v;
                    st.msg = "";
                } else {
                    p.outlineRgb = v;
                    p.outline = true;
                    st.msg = "";
                }
                break;
            }
            case DfCrosshairLayout.A_COPY:
                change = false;
                if (DfCrosshair.copy(p.encode())) {
                    st.msg = "Copied - paste it in chat or send it to a friend.";
                    st.msgWarn = false;
                } else {
                    st.msg = "Could not reach the clipboard: select the code and copy it.";
                    st.msgWarn = true;
                }
                break;
            case DfCrosshairLayout.A_PASTE:
            case DfCrosshairLayout.A_USE: {
                String code = kind == DfCrosshairLayout.A_PASTE ? DfCrosshair.paste() : this.editText(DfCrosshairLayout.E_CODE);
                DfCrosshairProfile q = DfCrosshairProfile.decode(code);
                if (q == null) {
                    st.msg = code == null ? "The clipboard has no text." : "That is not a crosshair code (they start with DF1-).";
                    st.msgWarn = true;
                    change = false;
                } else {
                    p.set(q);
                    st.msg = "Code used: " + DfCrosshairProfile.NAME[q.style] + ".";
                    st.msgWarn = false;
                }
                break;
            }
            case DfCrosshairLayout.A_RESET:
                if (System.currentTimeMillis() - resetArmedAt < 5000L) {
                    resetArmedAt = 0L;
                    DfCrosshairPrefs fresh = new DfCrosshairPrefs();
                    prefs.set(fresh);
                    st.slot = DfCrosshairPrefs.ALL;
                    st.msg = "Back to the game's own crosshair for every weapon.";
                    st.msgWarn = false;
                } else {
                    resetArmedAt = System.currentTimeMillis();
                    st.msg = "Click Reset to default again within 5 seconds.";
                    st.msgWarn = true;
                    change = false;
                }
                break;
            case DfCrosshairLayout.A_TAB: st.tab = arg; change = false; break;
            default:
                return;
        }
        if (change) {
            p.clamp();
            DfCrosshair.changed();
        }
        this.rebuild();
    }

    final class Act
    implements hcz {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                DfUiCrosshairWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfCrosshair", "action " + this.kind + ": " + t);
            }
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------------

    /** a label that never takes the mouse (over tiles and switches) */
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

    private void hint(eqi c, String[] lines) {
        this.hints.add(c);
        this.hints.add(lines);
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private bua button0(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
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
}
