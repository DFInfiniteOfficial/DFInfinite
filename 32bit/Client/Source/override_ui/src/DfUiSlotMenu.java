// override_ui (2026-10-24, Source/notes/actionbar_pairs_parry.md section 13): Ctrl+click on a slot of the bar opens this
// small list of everything on that slot - every entry of a list slot (Normal / Cycle / Priority), or the weapon and the
// off-hand of a weapon pair. Click an entry: it is the one the slot uses next. x on an entry takes only that one off and
// keeps the rest (x on a pair half splits the pair; x on the last entry clears the slot). "Slot settings..." opens Action
// Bar Settings on this slot. Opens at the pointer; Esc or x closes it. Built in the /admin skin like the voice window.
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiSlotMenu
extends eqn {
    static final int KEY_ESC = 27;
    static final int W = 320;
    static final int ROW = 32;
    static final int A_CLOSE = 0, A_PICK = 1, A_REMOVE = 2, A_SETTINGS = 3;
    private static DfUiSlotMenu instance;
    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private int row, col;                    // the slot: row = slot in the set, col = set
    private SFPoint at;                      // where it opens (the pointer at Ctrl+click)
    private String note = "";
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiSlotMenu.this.aGQ()) DfUiSlotMenu.this.hA(false);
            return true;
        }
    };

    private DfUiSlotMenu(bcs ud) {
        super(ud, null, "DFUI_SLOT_MENU", 276, null);
        this.sk = new DfAdminSkin(ud);
    }

    /** Ctrl+click on a bar slot */
    static void open(bcs ud, int row, int col) {
        try {
            if (instance == null || instance.Ud != ud) instance = new DfUiSlotMenu(ud);
            DfUiSlotMenu s = instance;
            fic f = ud.cN().aHP.dfSlot(row, col);
            if (f.dfList().isEmpty()) {
                DfUiHotbar.sayActive("Set " + (col + 1) + ", slot " + ((row + 1) % 10) + " is empty", false);
                if (s.aGQ()) s.hA(false);
                return;
            }
            s.row = row;
            s.col = col;
            s.note = "";
            try {
                s.at = ud.aFW();
            } catch (Throwable t) {
                s.at = null;
            }
            if (s.aGQ()) s.hA(false);
            s.hA(true);
        } catch (Throwable t) {
            dkh.c(4, "DfUiSlotMenu", "open: " + t);
        }
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiSlotMenu.this.Ud, (String) null, pos, size, DfUiSlotMenu.this.sk.windowFrame);
        }
    }

    private lxf model() {
        return this.Ud.cN().aHP;
    }

    protected egc jT() {
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        fic f = this.model().dfSlot(this.row, this.col);
        List l = f.dfList();
        boolean pair = f.dfIsPair();
        int clientH = 12 + l.size() * ROW + 8 + 40 + 22 + 44;
        SFSize size = new SFSize(W, clientH + barH + e);
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        SFPoint want = this.at != null ? new SFPoint(this.at.X - W / 2, this.at.Y - size.H - 12) : new SFPoint((sw - W) / 2, (sh - size.H) / 2);
        want = new SFPoint(Math.max(0, Math.min(sw - W, want.X)), Math.max(8, Math.min(sh - size.H, want.Y)));
        this.win = new Win(this.Ud.e(want, size), size);
        String title = "Set " + (this.col + 1) + ", slot " + ((this.row + 1) % 10)
                + (pair ? "  weapon pair" : l.size() > 1 ? "  " + DfUiSlotList.modeName(f.dfMode()) + ", " + l.size() + " entries" : "");
        this.label(this.win, e + 8, 0, W - 2 * e - 48, barH, this.sk.title, this.fit(title, W - 2 * e - 52, 14, 700));
        this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int x = 12, cw = client.W - 24, y = 12;
        try {
            for (int i = 0; i < l.size(); i++) {
                boolean cur = !pair && l.size() > 1 && i == f.dfCurrent();
                String name = DfUiSlotList.name(l.get(i));
                if (pair) name = (i == 0 ? "Weapon: " : "Off-hand: ") + name;
                int nw = cw - 34;
                this.button(x, y, nw, ROW - 4, cur ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, this.fit(name, nw - 16, 13, 400), new Act(A_PICK, i));
                this.button(x + nw + 6, y + 1, 26, 26, this.sk.btnDangerCard, "x", new Act(A_REMOVE, i));
                y += ROW;
            }
            y += 8;
            String help = pair ? "x takes that half off; the other stays on the slot." : l.size() > 1 ? "Click one to use it next. x takes only that one off." : "x clears the slot.";
            this.label(this.root, x, y, cw, 20, this.sk.small, help);
            y += 22;
            if (this.note.length() > 0) this.label(this.root, x, y, cw, 20, this.sk.accentText, this.fit(this.note, cw, 12, 400));
            y += 22;
            this.button(x, y, 150, 30, this.sk.btnSecondaryCard, "Slot settings...", new Act(A_SETTINGS, 0));
        } catch (Throwable t) {
            dkh.c(4, "DfUiSlotMenu", "build: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    private void rebuild() {
        if (!this.aGQ()) return;
        SFPoint keep = this.win.aFX();
        this.hA(false);
        this.hA(true);
        if (this.win != null) this.win.x(keep);
    }

    void act(int kind, int arg) {
        lxf m = this.model();
        fic f = m.dfSlot(this.row, this.col);
        List l = f.dfList();
        switch (kind) {
            case A_CLOSE:
                this.hA(false);
                return;
            case A_SETTINGS:
                this.hA(false);
                DfUiBarSettings.openSlot(this.Ud, this.row, this.col);
                return;
            case A_PICK:
                if (f.dfIsPair() || l.size() < 2) {
                    this.note = "";
                    break;
                }
                f.dfSelect(m, arg);
                m.dfChanged(this.row, this.col);
                this.note = DfUiSlotList.name(l.get(arg)) + " is used next.";
                break;
            case A_REMOVE: {
                if (arg < 0 || arg >= l.size()) return;
                String gone = DfUiSlotList.name(l.get(arg));
                if (l.size() <= 1) {
                    m.cs(this.row, this.col);
                    DfUiHotbar.sayActive(gone + " taken off set " + (this.col + 1) + ", slot " + ((this.row + 1) % 10) + " (now empty)", false);
                    this.hA(false);
                    return;
                }
                boolean pair = f.dfIsPair();
                if (!f.dfRemove(arg, m)) return;
                m.dfChanged(this.row, this.col);
                this.note = pair ? "Pair split: " + gone + " off, " + DfUiSlotList.name(f.aOX()) + " stays." : gone + " taken off; the rest stay.";
                break;
            }
            default:
                return;
        }
        DfUiBarSave.request();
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
                DfUiSlotMenu.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfUiSlotMenu", "action " + this.kind + ": " + t);
            }
        }
    }

    // ---- building blocks (the voice window's) -------------------------------------------------------------------------

    private String fit(String t, int w, int size, int weight) {
        try {
            if (this.Ud.b(DfAdminSkin.font(size, weight), t).W <= w) return t;
            String s = t;
            while (s.length() > 1 && this.Ud.b(DfAdminSkin.font(size, weight), s + "...").W > w) s = s.substring(0, s.length() - 1);
            return s + "...";
        } catch (Throwable x) {
            return t;
        }
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    private bua button(int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        this.root.c(b);
        return b;
    }

    private jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }
}
