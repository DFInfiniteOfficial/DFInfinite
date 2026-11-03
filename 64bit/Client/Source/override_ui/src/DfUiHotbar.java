// override_ui (stage 3, Source/notes/ui_overhaul.md): the action bar window. Replaces the jar's kvy (collapsible 10x10
// grid with dongles) as the window the HOTBAR factory (dek) opens. Content: a 16 px strip (set number, previous/next
// set, lock, bars 1-3, slot size 32/40/48; drag the strip to move the window) over 1-3 bars of 10 slots (hlw). The
// model, keys and drag/drop are the game's (lxf, lto, hgi); the settings are persisted in the window's scope of
// gui_persistence.xml as new keys (Bars, Set1..Set3, SlotSize, Locked, Wrap).
// Resize handle (2026-10-21): a grip at the bottom-right corner (DfUiHotbarGrip) - dragging it picks the slot size
// (32..64 px, 4 px steps) and the wrap (10x1, 5x2, 4x3, 2x5, 1x10) whose window is nearest to the dragged rectangle
// (DfUiHotbarLayout.choose); the window re-lays itself out at each snapped step. Hidden and inert while locked.
// Action bar steps 1-2 (2026-10-22, Source/notes/actionbar_roa_comparison.md): a key button starts hover-to-bind
// (DfUiBindMode: point at a slot, press a key / mouse button; Esc ends, Backspace / Delete clear), the strip label shows
// what happened; a sound button switches the slot click on/off (persisted key Sound).
// Action Bar Settings (2026-10-22, ui_overhaul.md 5g): the strip is prev / next / lock / key / gear; the gear opens
// DfUiBarSettings (bars, shape, size, sets, lock, sound, key labels, cooldown seconds, weapon draw, keys, every slot),
// which drives this window through the setters below. Bars / size / sound left the strip for that window. New keys:
// KeyLabels, CdSeconds, WeaponDraw, ParryToggle (DfUiBarPrefs); AbOpen, AbFilter, HelpSeen (the settings window's list and help card).
// Hotbar Autocollapse (2026-11-01): the Options checkbox "Hotbar Autocollapse" (acs HotbarAutocollapse, bAJ.sO(); the jar's
// kvy.chc collapsed its grid in game mode) drives this bar again: with it on, game mode (mouse-look, !bcs.IY()) shows bar 1
// only and UI mode shows every bar. A bar in the lower half of the screen keeps its bottom edge (it grows upwards); the
// shift is saved as CollapseShift so the saved position is turned back into the full bar's position on the next load.
import java.util.LinkedList;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiHotbar
extends egc
implements djv, DfUiGripTarget, DfUiBindTarget {
    public static final int STRIP_H = 16;
    /** the label's box on the frame controls' row: y 1..14, centred on the 11 px controls at y 2 */
    static final int LABEL_H = 13;
    public static final int MAX_BARS = 3;
    static final eig ICO_PREV = new eig(16, 16, "gui/dfui/hud/hb_prev_normal.dds", "gui/dfui/hud/hb_prev_pressed.dds");
    static final eig ICO_NEXT = new eig(16, 16, "gui/dfui/hud/hb_next_normal.dds", "gui/dfui/hud/hb_next_pressed.dds");
    static final eig ICO_LOCK = new eig(16, 16, "gui/dfui/hud/hb_lock_normal.dds", "gui/dfui/hud/hb_lock_pressed.dds");
    static final eig ICO_UNLOCK = new eig(16, 16, "gui/dfui/hud/hb_unlock_normal.dds", "gui/dfui/hud/hb_unlock_pressed.dds");
    static final eig ICO_BARS = new eig(16, 16, "gui/dfui/hud/hb_bars_normal.dds", "gui/dfui/hud/hb_bars_pressed.dds");
    static final eig ICO_SIZE = new eig(16, 16, "gui/dfui/hud/hb_size_normal.dds", "gui/dfui/hud/hb_size_pressed.dds");
    static final eig ICO_BIND = new eig(16, 16, "gui/dfui/hud/hb_bind_normal.dds", "gui/dfui/hud/hb_bind_pressed.dds");
    static final eig ICO_BIND_ON = new eig(16, 16, "gui/dfui/hud/hb_bindon_normal.dds", "gui/dfui/hud/hb_bindon_pressed.dds");
    static final eig ICO_GEAR = new eig(16, 16, "gui/dfui/hud/hb_gear_normal.dds", "gui/dfui/hud/hb_gear_pressed.dds");
    static final eig ICO_SOUND_ON = new eig(16, 16, "gui/dfui/hud/hb_soundon_normal.dds", "gui/dfui/hud/hb_soundon_pressed.dds");
    static final eig ICO_SOUND_OFF = new eig(16, 16, "gui/dfui/hud/hb_soundoff_normal.dds", "gui/dfui/hud/hb_soundoff_pressed.dds");
    static final lzk BG_L = new lzk(8, 40, "gui/dfui/hud/menubar_l.dds", false, true);
    static final lzk BG_M = new lzk(4, 40, "gui/dfui/hud/menubar_m.dds", true, true);
    static final lzk BG_R = new lzk(8, 40, "gui/dfui/hud/menubar_r.dds", false, true);

    private int bars = 1;
    private final int[] cols = {0, 1, 2};
    private int slotSize = 32;
    private int wrap = 10;
    private boolean locked = false;

    private final alc hc;
    private final att bgL;
    private final att bgM;
    private final att bgR;
    private final dck setLabel;
    private final jat btnPrev;
    private final jat btnNext;
    private final jat btnLock;
    private final jat btnBind;
    private final jat btnGear;
    private final evp statusStyle;
    private final evp warnStyle;
    private String statusText = null;
    private long statusUntil = 0L;
    private final hcz statusTick = new DfUiHotbarTick(this);
    private boolean statusTicking = false;
    private final DfUiHotbarGrip grip;
    private hlw grid;
    private boolean Initialized;
    private final evp stripStyle;
    private final hcz onPrev = new hcz() { public void w() { DfUiHotbar.this.step(-1); } };
    private final hcz onNext = new hcz() { public void w() { DfUiHotbar.this.step(1); } };
    private final hcz onLock = new hcz() { public void w() { DfUiHotbar.this.locked = !DfUiHotbar.this.locked; DfUiHotbar.this.rebuild(); DfUiBarSave.request(); } };
    private final hcz onSetChanged = new hcz() { public void w() { DfUiHotbar.this.setChanged(); } };
    private final hcz followTick = new hcz() { public void w() { DfUiHotbar.this.followActiveSet(); } };
    private boolean followPending;
    private final hcz onBind = new hcz() { public void w() { DfUiHotbar.this.toggleBind(); } };
    private final hcz onGear = new hcz() { public void w() { DfUiBarSettings.open(DfUiHotbar.this.cM(), -1); } };
    private final hcz onCollapse = new hcz() { public void w() { DfUiHotbar.this.applyCollapse(); } };
    /** [autocollapse] the last layout showed bar 1 only; px the window was moved down for it (bottom-anchored) */
    private boolean laidCollapsed;
    private int collapseShift;

    public DfUiHotbar(bcs bcs2, String name, SFPoint pos, hcz close) {
        super(bcs2, name, pos, frameSize(bcs2.byC, 1, 10, 32), bcs2.byC, new coz(close), new pi(true), new ahq(true), new kwl(true));
        this.stripStyle = new ilv(DfUiTheme.font(10, 700), DfUiTheme.TEXT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        SFSize content = contentSize(1, 10, 32);
        this.hc = new alc(bcs2, null, SFPoint.ZERO, content);
        this.y(this.hc);
        this.bgL = new att((hnf)bcs2, (String)null, SFPoint.ZERO, new SFSize(8, content.H), BG_L);
        this.hc.c(this.bgL);
        this.bgM = new att((hnf)bcs2, (String)null, new SFPoint(8, 0), new SFSize(content.W - 16, content.H), BG_M);
        this.hc.c(this.bgM);
        this.bgR = new att((hnf)bcs2, (String)null, new SFPoint(content.W - 8, 0), new SFSize(8, content.H), BG_R);
        this.hc.c(this.bgR);
        // the label sits on the frame controls' row (a child of the window, window coordinates; 2026-10-22 compact frame)
        this.setLabel = new dck(bcs2, null, new SFPoint(16, 1), new SFSize(44, LABEL_H), this.stripStyle, "Set 1");
        this.c(this.setLabel);
        this.btnPrev = button(bcs2, ICO_PREV, this.onPrev);
        this.btnNext = button(bcs2, ICO_NEXT, this.onNext);
        this.btnLock = button(bcs2, ICO_UNLOCK, this.onLock);
        this.btnBind = button(bcs2, ICO_BIND, this.onBind);
        this.btnGear = button(bcs2, ICO_GEAR, this.onGear);
        this.statusStyle = new ilv(DfUiTheme.font(10, 600), DfUiTheme.TEXT_ACCENT, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.warnStyle = new ilv(DfUiTheme.font(10, 600), DfUiTheme.WARN, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
        this.grip = new DfUiHotbarGrip(bcs2, this);
        this.hc.c(this.grip);
        this.grid = null;
        this.layout();
    }

    private jat button(bcs bcs2, eig icon, hcz handler) {
        jat b = new jat(bcs2, null, SFPoint.ZERO, new SFSize(16, 16), SFControlButton$Mode.Click, bcs2.Tm, icon);
        b.eB().a(true, handler);
        this.hc.c(b);
        return b;
    }

    static SFSize contentSize(int bars, int wrap, int slotSize) {
        return new SFSize(DfUiHotbarLayout.contentW(bars, wrap, slotSize), DfUiHotbarLayout.contentH(bars, wrap, slotSize));
    }

    static SFSize frameSize(fkr frame, int bars, int wrap, int slotSize) {
        return contentSize(bars, wrap, slotSize).h(frame.ggb.iWk.Tl.bIy());
    }

    final boolean isLockedBar() {
        return this.locked;
    }

    public final boolean gripLocked() {
        return this.locked;
    }

    /** the grip is dragged: (w, h) = where the content panel's bottom-right corner should be; re-layout on a new step */
    public final void gripTo(int w, int h) {
        if (this.locked) return;
        int[] c = DfUiHotbarLayout.choose(this.bars, w, h);
        if (c[0] != this.wrap || c[1] != this.slotSize) {
            this.wrap = c[0];
            this.slotSize = c[1];
            this.rebuild();
        }
    }

    public final void gripDone() {
        this.refreshStrip();
        DfUiBarSave.request();      // the new shape / size is on disk within ~1.5 s
    }

    /** place the strip controls, the background and the grid for the current settings */
    private void layout() {
        this.laidCollapsed = this.collapsedNow();
        int nBars = this.shownBars();
        SFSize content = contentSize(nBars, this.wrap, this.slotSize);
        this.hc.e(content);
        this.bgL.e(new SFSize(8, content.H));
        this.bgM.e(new SFSize(content.W - 16, content.H));
        this.bgR.x(new SFPoint(content.W - 8, 0));
        this.bgR.e(new SFSize(8, content.H));
        // the strip: one row from 196 px on (44 px at the right of the first row are the frame's sticky box and
        // transparency control); narrow wraps flow the buttons onto further rows (DfUiHotbarLayout.strip)
        int[] st = DfUiHotbarLayout.strip(content.W);
        this.setLabel.x(new SFPoint(8 + st[0], 1));                   // window coordinates: frame inset 8 + content x
        this.setLabel.e(new SFSize(st[1], LABEL_H));
        this.btnPrev.x(new SFPoint(st[2], st[3]));
        this.btnNext.x(new SFPoint(st[4], st[5]));
        this.btnLock.x(new SFPoint(st[6], st[7]));
        this.btnBind.x(new SFPoint(st[8], st[9]));
        this.btnGear.x(new SFPoint(st[10], st[11]));
        if (this.grid != null) {
            this.grid.remove();
        }
        int[] shown = new int[nBars];
        for (int i = 0; i < nBars; i++) shown[i] = this.cols[i];
        this.grid = new hlw(this.cM(), null, new SFPoint(DfUiHotbarLayout.gridLeft(nBars, this.wrap, this.slotSize),
                DfUiHotbarLayout.gridTop(nBars, this.wrap, this.slotSize)), shown, this.slotSize, this.wrap, this.locked);
        this.hc.c(this.grid);
        this.grip.x(new SFPoint(content.W - DfUiHotbarLayout.GRIP, content.H - DfUiHotbarLayout.GRIP));
        this.grip.ht(this.locked);
        this.btnLock.a(this.locked ? ICO_LOCK : ICO_UNLOCK);
        this.e(content.h(this.fjj.ggb.iWk.Tl.bIy()));
        this.refreshStrip();
    }

    // ---- Hotbar Autocollapse ----------------------------------------------------------------------------------------

    /** the Options checkbox is on and the game is in game mode (mouse-look): bar 1 only */
    private boolean collapsedNow() {
        try {
            return this.bars > 1 && !this.cM().IY() && this.cM().bAJ.sO().getValue();
        } catch (Throwable t) {
            return false;
        }
    }

    private int shownBars() {
        return this.laidCollapsed ? 1 : this.bars;
    }

    /** game / UI mode or the checkbox changed: re-lay the bar out if what it shows changes */
    final void applyCollapse() {
        if (!this.Initialized || this.collapsedNow() == this.laidCollapsed) return;
        int oldH = this.getHeight();
        this.rebuild();
        this.anchor(oldH);
    }

    /** after a collapse / expand from height oldH: a bar in the lower half of the screen keeps its bottom edge */
    private void anchor(int oldH) {
        int d = oldH - this.getHeight();
        if (d == 0) {
            if (!this.laidCollapsed) this.collapseShift = 0;
            return;
        }
        boolean bottom = false;
        try {
            bottom = this.aFX().Y + oldH / 2 > this.cM().iqK.getHeight() / 2;
        } catch (Throwable t) {
        }
        if (bottom) {
            this.x(new SFPoint(this.aFX().X, Math.max(0, this.aFX().Y + d)));
            this.collapseShift = this.laidCollapsed ? this.collapseShift + d : 0;
        } else {
            this.collapseShift = 0;
        }
    }

    private void rebuild() {
        this.layout();
        this.aBU();
        this.gU(false);
        int w = this.getWidth();
        // the frame's controls at the right end of the first strip row: close rightmost, sticky, transparency
        // (owner 2026-10-22: the X belongs with the other corner buttons; all of them anchored to the right edge)
        this.dfPlaceClose(w - DfUiHotbarLayout.CLOSE_FROM_RIGHT, 2);
        this.aE(w - DfUiHotbarLayout.STICKY_FROM_RIGHT, 2);
        this.aF(w - DfUiHotbarLayout.SLIDER_FROM_RIGHT, 2);
        this.L();
    }

    /**
     * The model's active set changed (Shift+1..0, Shift+wheel, Gui_Hotbar_Col_Prev / Next, a slot's "after use" switch).
     * Bar 1 always shows the active set, so it follows - like the strip arrows (step). Fix 2026-10-22 (player report:
     * after Shift+2 the strip said "Set 2" but the slots still showed set 1, without key labels): this listener only
     * refreshed the label, so the grid kept cols[0] = the old set, and hlw.bsu then drew no row-key badges because
     * that set was no longer the active one. The grid is rebuilt on the next frame: we are inside the selector's change
     * event, which the old grid listens to as well (removing it from inside that dispatch is avoided).
     */
    final void setChanged() {
        this.refreshStrip();
        if (!this.Initialized || this.followPending) return;
        if (followsActive(this.cols[0], this.cN().aHP.lAA.getValue()) == this.cols[0]) return;
        this.followPending = true;
        this.fvt.JP.aun().a(true, this.followTick);
    }

    final void followActiveSet() {
        if (this.followPending) {
            this.followPending = false;
            this.fvt.JP.aun().a(false, this.followTick);
        }
        if (!this.Initialized) return;
        int a = followsActive(this.cols[0], this.cN().aHP.lAA.getValue());
        if (a != this.cols[0]) {
            this.cols[0] = a;
            this.rebuild();
        }
    }

    /** the set bar 1 shows after the active set changed: the active one (pure; the simulator checks it) */
    static int followsActive(int shown, int active) {
        return active >= 0 && active < lxf.lAu.W ? active : shown;
    }

    private void refreshStrip() {
        if (this.statusText != null) {
            this.setLabel.D(this.fit(this.statusText, this.setLabel.getWidth()));
            return;
        }
        int active = this.cN().aHP.lAA.getValue();
        this.setLabel.a(this.stripStyle);
        String set = "Set " + (active + 1);
        this.setLabel.D(this.fvt.b(DfUiTheme.font(10, 700), set).W <= this.setLabel.getWidth() ? set : String.valueOf(active + 1));
    }

    /** cut a message to the label width (the full text is also shown as a tooltip) */
    private String fit(String text, int w) {
        dhe f = DfUiTheme.font(10, 600);
        if (this.fvt.b(f, text).W <= w) return text;
        String t = text;
        while (t.length() > 1 && this.fvt.b(f, t + "...").W > w) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    /** show a message in the strip label (accent; warn = amber) for 4 s, or while bind mode lasts; also as a tooltip */
    final void status(String text, boolean warn) {
        if (!this.Initialized) return;          // [audit3 L2-21] no tick to clear it on a bar that is not up: the text would stick
        this.statusText = text;
        this.statusUntil = System.currentTimeMillis() + 4000L;
        this.setLabel.a(warn ? this.warnStyle : this.statusStyle);
        this.refreshStrip();
        if (!this.statusTicking && this.Initialized) {
            this.statusTicking = true;
            this.fvt.JP.aun().a(true, this.statusTick);
        }
        LinkedList l = new LinkedList();
        l.add(new az(this.cM().dED, text));
        this.fvt.a(null, l);
    }

    private static DfUiHotbar active;

    /** show a message on the open action bar (if any) */
    static void sayActive(String text, boolean warn) {
        if (active != null && active.Initialized) active.status(text, warn);
    }

    /** show a message on the action bar that contains this component (slots, the grid); silently nothing otherwise */
    static void say(eqi from, String text, boolean warn) {
        for (eqi e = from; e != null; e = e.aFV()) {
            if (e instanceof DfUiHotbar) {
                ((DfUiHotbar)e).status(text, warn);
                return;
            }
            if (e instanceof hlw && ((hlw)e).dfPick != null) {          // the slot picture of Action Bar Settings
                ((hlw)e).dfPick.gridSays(text, warn);
                return;
            }
        }
    }

    /** frame tick while a message is up: back to "Set n" after 4 s (in bind mode back to the bind hint) */
    final void statusTick() {
        if (this.statusText == null || System.currentTimeMillis() < this.statusUntil) return;
        if (DfUiBindMode.ownedBy(this)) {
            this.statusText = "Bind: point at a slot, press a key (Esc ends)";
            this.statusUntil = Long.MAX_VALUE;
            this.setLabel.a(this.statusStyle);
            this.refreshStrip();
            return;
        }
        this.statusText = null;
        if (this.statusTicking) {
            this.statusTicking = false;
            this.fvt.JP.aun().a(false, this.statusTick);
        }
        this.refreshStrip();
    }

    private void toggleBind() {
        if (DfUiBindMode.ownedBy(this)) {
            DfUiBindMode.exit();
            return;
        }
        if (DfUiBindMode.enter(this, this.cN(), "Bind: point at a slot, press a key")) {
            this.btnBind.a(ICO_BIND_ON);
            this.statusUntil = System.currentTimeMillis() + 4000L;
        }
    }

    /** DfUiBindMode: a key (or null = clear) was pressed; bind it to the slot under the pointer */
    final void bindHovered(lmh key) {
        SFPoint m = this.grid == null ? null : this.grid.p(this.grid.aFW());
        if (m == null) {
            this.status("Point at a slot, then press the key", true);
            return;
        }
        String msg = DfUiBindMode.apply(this.cM().bAv, m.X, m.Y, key);
        this.status(msg, msg.indexOf("Options") >= 0 || msg.indexOf("no key") >= 0);
    }

    /** DfUiBindMode left (Esc, the key button, or the window closed) */
    final void bindModeEnded() {
        this.btnBind.a(ICO_BIND);
        this.status("Bind mode off", false);
    }

    public final void bindStatus(String text, boolean warn) {
        this.status(text, warn);
    }

    public final void bindKey(lmh key) {
        this.bindHovered(key);
    }

    public final void bindEnded() {
        this.bindModeEnded();
    }

    // ---- Action Bar Settings (DfUiBarSettings drives the bar through these) ----------------------------------------

    /** the open action bar, or null */
    static DfUiHotbar activeBar() {
        return active != null && active.Initialized ? active : null;
    }

    final int bars() { return this.bars; }
    final int wrapPerRow() { return this.wrap; }
    final int slotPx() { return this.slotSize; }
    final boolean lockedBar() { return this.locked; }
    /** the set bar i (0..2) shows; bar 0 follows the active set */
    final int barSet(int i) { return i == 0 ? this.cN().aHP.lAA.getValue() : this.cols[i]; }

    final void setBars(int n) {
        this.bars = Math.max(1, Math.min(MAX_BARS, n));
        this.rebuild();
    }

    final void setWrap(int perRow) {
        this.wrap = DfUiHotbarLayout.wrap(perRow);
        this.rebuild();
    }

    final void setSlotPx(int s) {
        this.slotSize = DfUiHotbarLayout.snapSlot(s);
        this.rebuild();
    }

    final void setLocked(boolean on) {
        this.locked = on;
        this.rebuild();
    }

    /** bar i shows set col (bar 0: the active set itself changes, like the arrows) */
    final void setBarSet(int i, int col) {
        col = (col % lxf.lAu.W + lxf.lAu.W) % lxf.lAu.W;
        if (i == 0) {
            this.cN().aHP.lAA.l(col);
            this.cols[0] = col;
        } else if (i < this.cols.length) {
            this.cols[i] = col;
        }
        this.rebuild();
    }

    /** key labels / cooldown seconds switched: rebuild the grid so the badges follow */
    final void prefsChanged() {
        this.rebuild();
    }

    /** "Reset to defaults" of the Bar page = a new character's bar: one bar of 10 at 32 px, sets 1-3, unlocked, sound,
     *  key labels, seconds, weapon draw on */
    final void resetDefaults() {
        this.bars = 1;
        this.wrap = 10;
        this.slotSize = 32;
        this.locked = false;
        this.cols[1] = 1;
        this.cols[2] = 2;
        DfUiSlotFx.setSoundOn(true);
        DfUiBarPrefs.reset();
        this.rebuild();
    }

    /** the default layout's bar (DfUiLayout): one bar of 10, 10 x 1, 44 px, set 1 active; switches and slots kept */
    final void layoutDefaults() {
        this.bars = 1;
        this.wrap = 10;
        this.slotSize = 44;
        this.cN().aHP.lAA.l(0);
        this.cols[0] = 0;
        this.rebuild();
    }

    /** previous / next set (= the model's column selector, what Shift+1..0 and the wheel change too) */
    private void step(int dir) {
        int n = this.cN().aHP.lAA.getValue() + dir;
        if (n < 0) n = lxf.lAu.W - 1;
        if (n >= lxf.lAu.W) n = 0;
        this.cN().aHP.lAA.l(n);
        // the first bar follows the active set; the other bars keep their sets
        this.cols[0] = n;
        this.rebuild();
    }

    @Override
    public final boolean persistentPersist(SFPersistence p) {
        int bars0 = this.bars, size0 = this.slotSize, wrap0 = this.wrap; boolean locked0 = this.locked;
        int c0 = this.cols[0], c1 = this.cols[1], c2 = this.cols[2];
        this.bars = p.persist("Bars", this.bars);
        this.cols[0] = p.persist("Set1", this.cols[0]);
        this.cols[1] = p.persist("Set2", this.cols[1]);
        this.cols[2] = p.persist("Set3", this.cols[2]);
        this.slotSize = p.persist("SlotSize", this.slotSize);
        this.locked = p.persist("Locked", this.locked);
        this.wrap = p.persist("Wrap", this.wrap);          // new key (resize handle); files without it read 10 = one row
        boolean sound = p.persist("Sound", DfUiSlotFx.isSoundOn());   // new key (step 1); files without it read true
        boolean keyLabels = p.persist("KeyLabels", DfUiBarPrefs.keyLabels);    // new keys (Action Bar Settings)
        boolean cdSeconds = p.persist("CdSeconds", DfUiBarPrefs.cdSeconds);
        boolean weaponDraw = p.persist("WeaponDraw", DfUiBarPrefs.weaponDraw);
        boolean parryToggle = p.persist("ParryToggle", DfUiBarPrefs.parryToggle);   // 2026-10-23: Parry Hold (false) / Toggle; absent = Hold
        int shift = p.persist("CollapseShift", this.collapseShift);   // [autocollapse] px the saved position is moved down
        // Action Bar Settings, Spells & skills list (ui_overhaul.md 5i): open groups and the All / Spells / Skills filter
        // ("" = every group closed; guarded so the bar's own keys are never lost over it)
        try {
            String abOpen = p.persist("AbOpen", DfUiBarSettings.openState());
            int abFilter = p.persist("AbFilter", DfUiBarSettings.filterState());
            boolean helpSeen = p.persist("HelpSeen", DfUiBarSettings.helpSeen);   // the settings' "How it works", once
            if (p.isReading()) {
                DfUiBarSettings.restoreState(abOpen, abFilter);
                DfUiBarSettings.helpSeen = helpSeen;
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiHotbar", "AbOpen / AbFilter: " + t);
        }
        if (p.isReading()) {
            DfUiSlotFx.setSoundOn(sound);
            DfUiBarPrefs.keyLabels = keyLabels;
            DfUiBarPrefs.cdSeconds = cdSeconds;
            DfUiBarPrefs.weaponDraw = weaponDraw;
            DfUiBarPrefs.parryToggle = parryToggle;
        }
        if (p.isReading()) {
            this.bars = Math.max(1, Math.min(MAX_BARS, this.bars));
            for (int i = 0; i < this.cols.length; i++) this.cols[i] = Math.max(0, Math.min(lxf.lAu.W - 1, this.cols[i]));
            this.slotSize = DfUiHotbarLayout.snapSlot(this.slotSize);   // 32..64 in 4 px steps (old files: 32/40/48)
            this.wrap = DfUiHotbarLayout.wrap(this.wrap);
            boolean changed = bars0 != this.bars || size0 != this.slotSize || wrap0 != this.wrap || locked0 != this.locked || c0 != this.cols[0] || c1 != this.cols[1] || c2 != this.cols[2];
            // [autocollapse] the saved position belongs to a collapsed, bottom-anchored bar: back to the full bar's spot,
            // then collapse again from there if the game is in game mode now
            if (shift != 0) {
                try {
                    this.x(new SFPoint(this.aFX().X, Math.max(0, this.aFX().Y - shift)));
                } catch (Throwable t) {
                }
            }
            this.collapseShift = 0;
            int fullH = contentSize(this.bars, this.wrap, this.slotSize).h(this.fjj.ggb.iWk.Tl.bIy()).H;
            // [fix 2026-10-21 18:40] always re-apply our own size: the frame's saved Size (read before this inner
            // scope) still holds the OLD vertical hotbar's 80x445, which clipped the new bar to one slot.
            if (this.Initialized) {
                this.rebuild();
            } else {
                this.layout();
            }
            if (this.laidCollapsed) this.anchor(fullH);
            return changed;
        }
        return false;
    }

    @Override
    protected void A() {
        assert (!this.Initialized);
        super.A();
        this.Initialized = true;
        active = this;
        this.cN().aHP.lAA.gO().a(true, this.onSetChanged);
        try {
            this.cM().IW().a(true, this.onCollapse);              // [autocollapse] game / UI mode switches
            this.cM().bAJ.sO().gO().a(true, this.onCollapse);     // the Options checkbox
        } catch (Throwable t) {
            dkh.c(4, "DfUiHotbar", "autocollapse listeners: " + t);
        }
        this.cols[0] = this.cN().aHP.lAA.getValue();
        boolean wasCollapsed = this.laidCollapsed;
        int oldH = this.getHeight();
        this.rebuild();
        if (wasCollapsed != this.laidCollapsed) this.anchor(oldH);
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        if (DfUiBindMode.ownedBy(this)) {
            DfUiBindMode.exit();
        }
        if (active == this) active = null;
        if (this.statusTicking) {
            this.statusTicking = false;
            this.fvt.JP.aun().a(false, this.statusTick);
        }
        this.cN().aHP.lAA.gO().a(false, this.onSetChanged);
        try {
            this.cM().IW().a(false, this.onCollapse);
            this.cM().bAJ.sO().gO().a(false, this.onCollapse);
        } catch (Throwable t) {
        }
        if (this.followPending) {
            this.followPending = false;
            this.fvt.JP.aun().a(false, this.followTick);
        }
        super.B();
        this.Initialized = false;
    }

    /**
     * The component under the pointer, looked up the way the press will be dispatched: alc.a(point, class) returns only
     * a DIRECT child (alc.c, java_1048debug/alc.java:407-418), and the content panel hc is the window's direct child
     * (kca.java:157), so the lookup descends into hc and then into the grid. Returns null for background: the window
     * body, hc, the bar pieces bgL/bgM/bgR, the set label, and inside the grid everything that is not a slot button
     * (tiles of empty slots, gaps, active-set markers).
     */
    private eqi under() {
        eqi e = this.a(this.aFW(), eqi.class);
        if (e == this.hc) {
            e = this.hc.a(this.hc.aFW(), eqi.class);
        }
        if (e != null && e == this.grid) {
            eqi s = this.grid.a(this.grid.aFW(), eqi.class);     // hlw.c hands badge presses to the slot under them
            e = s instanceof lto ? this.grid : null;
        }
        if (e == null || e == this || e == this.hc || e == this.bgL || e == this.bgM || e == this.bgR || e == this.setLabel) {
            return null;
        }
        if (e == this.grip && this.locked) {
            return null;                                             // hidden grip: the corner is background
        }
        return e;
    }

    /**
     * Mouse routing (fix 2026-10-21 18:15, same bug as the menu bar; descent into hc added with the resize handle):
     * slots, buttons and the grip under the pointer get the mouse; only background gives the window's drag handler.
     */
    @Override
    protected gdn eF() {
        eqi e = this.under();
        if (e != null) {
            return super.eF();                                       // alc.eF hands it down to the child
        }
        return this.fvt.iqD;
    }

    /** a press on the strip / background moves the window; the slots, buttons and the grip take their own presses */
    @Override
    protected void G() {
        if (this.under() != null) {
            super.G();
            return;
        }
        this.aBZ();
    }

    @Override
    protected void cK() {
        SFPoint p = this.aFW();
        String tip = null;
        if (this.a((eqi)this.btnPrev, p)) tip = "Previous set (Shift+wheel, or bind Gui_Hotbar_Col_Prev)";
        else if (this.a((eqi)this.btnNext, p)) tip = "Next set (Shift+1..0 picks a set directly)";
        else if (this.a((eqi)this.btnLock, p)) tip = this.locked ? "Unlock: allow dragging slots" : "Lock: slots cannot be dragged away";
        else if (this.a((eqi)this.btnGear, p)) tip = "Action Bar Settings: layout, size, keys and what every slot does (Shift+click a slot opens it on that slot)";
        else if (this.a((eqi)this.btnBind, p)) tip = DfUiBindMode.ownedBy(this) ? "Bind mode on: point at a slot and press a key or mouse button (Shift / Ctrl / Alt combos too). Backspace / Delete clear the slot's key, Esc or this button ends." : "Bind keys: point at a slot and press any key or mouse button to make it that slot's key (saved per character like the Options key bindings)";
        else if (this.statusText != null && this.a((eqi)this.setLabel, p)) tip = this.statusText;
        else if (!this.locked && this.under() == this.grip) tip = "Drag to resize: " + DfUiHotbarLayout.name(this.wrap) + ", " + this.slotSize + " px (narrower wraps the bars into rows)";
        if (tip != null) {
            LinkedList l = new LinkedList();
            l.add(new az(this.cM().dED, tip));
            this.fvt.a(null, l);
            return;
        }
        super.cK();
    }

    protected final bcs cM() {
        return (bcs)this.fvt;
    }

    protected final amh cN() {
        return this.cM().cN();
    }
}
