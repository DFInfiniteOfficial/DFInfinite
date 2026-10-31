// override_ui (skill extensions window 2026-10-24, Source/notes/skill_extensions.md "Picking extensions"): ONE window, opened from
// anywhere with the rebindable key "Skill Extensions" (default K, Options > Input), Options > Skill Extensions or /ext. Tabs
// Melee / Archery / Thrown / Spells (only what the character has). Weapon tabs: per group a "pick one" list (None + the
// options, a toggle each, the name, the max-mana cost, one plain line of what it does, a red warning on the four picks that
// lock Air, Arcane, Earth, Fire, Water and Necromancy magic). Spells tab: one row per spell with None / Jump / Damage /
// Velocity / Distance chips, pages. [2026-10-28] every choice is a toggle: a click on the lit one switches it off (None), a
// click on another switches to it, and the change is sent to the server at once; a choice the server refused (weapon out)
// stays marked until Apply sends it again or Undo drops it. The server checks and applies everything (DfSkillExt "!ext") and
// answers with a fresh list; the window rebuilds itself when it arrives.
// Built in the /admin skin like the voice and crosshair windows; positions from DfUiSkillExtLayout (the simulator checks them).
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiSkillExtWindow
extends eqn {
    static final int KEY_ESC = 27;
    static final int A_CLOSE = 0, A_TAB = 1, A_PICK = 2, A_APPLY = 3, A_UNDO = 4, A_PAGE = 5, A_REFRESH = 6;
    private static DfUiSkillExtWindow instance;
    private final DfAdminSkin sk;
    private egc win;
    private hfa root;
    private int tab = -1, page = 0, builtVersion = -1;
    private boolean rebuilding;
    private final List hints = new ArrayList();
    private final List picks = new ArrayList();   // [skill, group, ord] per A_PICK arg
    private final kii escCb = new kii() {
        public boolean cO() {
            if (DfUiSkillExtWindow.this.aGQ()) DfUiSkillExtWindow.this.hA(false);
            return true;
        }
    };

    private DfUiSkillExtWindow(bcs ud) {
        super(ud, null, "DFUI_SKILLEXT", 276, null);
        this.sk = new DfAdminSkin(ud);
    }

    static void toggle(bcs ud) {
        try {
            if (instance == null || instance.Ud != ud) instance = new DfUiSkillExtWindow(ud);
            boolean open = !instance.aGQ();
            if (open) DfUiSkillExt.requestList();
            instance.hA(open);
        } catch (Throwable t) {
            dkh.c(4, "DfSkillExt", "window: " + t);
        }
    }

    /** every frame (DfUiSkillExt.frame): a new server list / notice rebuilds the open window */
    static void poll() {
        DfUiSkillExtWindow w = instance;
        try {
            if (w != null && w.aGQ() && w.builtVersion != DfUiSkillExt.version) w.rebuild();
        } catch (Throwable t) {
            DfAdminSafe.log("skillext poll", t);
        }
    }

    final class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfUiSkillExtWindow.this.Ud, (String) null, pos, size, DfUiSkillExtWindow.this.sk.windowFrame);
        }

        @Override
        protected void cK() {
            try {
                this.hover();
            } catch (Throwable t) {
                DfAdminSafe.log("skillext hover", t);
            }
        }

        private void hover() {
            SFPoint p = this.aFW();
            List h = DfUiSkillExtWindow.this.hints;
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
                    for (int k = 0; k < lines.length; k++) if (lines[k] != null && lines[k].length() > 0) l.add(new az(((bcs) this.fvt).dED, lines[k]));
                    if (l.isEmpty()) return;
                    while (l.size() < 2) l.add(new az(((bcs) this.fvt).dED, " "));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    static String costText(DfUiSkillExt.Opt o) {
        String m = o.mana > 0 ? "-" + o.mana + "% max mana" : "no mana cost";
        return DfUiSkillExt.priceOn && o.price > 0 ? m + ", " + o.price + " gold" : m;
    }

    static String statusText() {
        if (!DfUiSkillExt.loaded) return "Loading your skill extensions...";
        String p = DfUiSkillExt.priceOn ? "Prices as at the old vendors" : "Free";
        String c = DfUiSkillExt.cooldown > 0 ? ", " + DfUiSkillExt.cooldown + " s between changes" : ", change any time";
        return p + c + ". Key: " + DfUiSkillExt.keyLabel() + "." + (DfUiSkillExt.lockout ? "  Your picks lock destruction magic." : "");
    }

    protected egc jT() {
        this.hints.clear();
        this.picks.clear();
        this.builtVersion = DfUiSkillExt.version;
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        int clientH = DfUiSkillExtLayout.clientH(sh);
        int W = DfUiSkillExtLayout.W;
        SFSize size = new SFSize(W, clientH + barH + e);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        this.win = new Win(pos, size);
        this.label(this.win, e + 8, 0, 220, barH, this.sk.title, "Skill Extensions");
        this.label(this.win, e + 190, 0, 360, barH, this.sk.small, "upgrades for your weapon skills and spells");
        jat close = this.icon(this.win, W - e - 8 - 24, (barH - 24) / 2, this.sk.iconClose, new Act(A_CLOSE, 0));
        this.hint(close, new String[]{"Close", "Esc closes it too. Choices you did not apply are kept until you log out."});
        SFSize client = this.win.bWC();
        this.root = new hfa(this.Ud, null, SFPoint.ZERO, client, this.sk.panelWindow);
        this.win.y(this.root);
        int x = DfUiSkillExtLayout.PAD, cw = client.W - 2 * x;
        try {
            this.text(x, 10, cw - 110, 22, DfUiSkillExt.lockout ? this.sk.warnText : this.sk.label, statusText());
            bua rf = this.button(x + cw - 100, 6, 100, 28, this.sk.btnSecondaryCard, "Refresh", new Act(A_REFRESH, 0));
            this.hint(rf, new String[]{"Refresh", "Ask the server for your skill extensions again."});
            int[] tabs = DfUiSkillExtLayout.tabs();
            if (DfUiSkillExt.loaded && tabs.length == 0) {
                this.text(x, DfUiSkillExtLayout.HEAD, cw, 22, this.sk.body, "None of your skills has extensions yet. Learn Melee, Archery, Thrown or spell skills first.");
            }
            if (tabs.length > 0) {
                boolean ok = false;
                for (int i = 0; i < tabs.length; i++) if (tabs[i] == this.tab) ok = true;
                if (!ok) this.tab = tabs[0];
                for (int i = 0; i < tabs.length; i++) {
                    int t = tabs[i];
                    String kind = DfUiSkillExtLayout.TABS[t];
                    String lbl = DfUiSkillExtLayout.TAB_LABELS[t] + (kind.equals("spell") ? " (" + DfUiSkillExt.of(kind).size() + ")" : "") + (pendingIn(kind) ? " *" : "");
                    this.button(x + i * (DfUiSkillExtLayout.TAB_W + 6), 42, DfUiSkillExtLayout.TAB_W, DfUiSkillExtLayout.TAB_H,
                            t == this.tab ? this.sk.btnNavActive : this.sk.btnNav, lbl, new Act(A_TAB, t));
                }
                String kind = DfUiSkillExtLayout.TABS[this.tab];
                if (kind.equals("spell")) this.spells(clientH, cw);
                else this.weapon(kind, clientH, cw);
            }
            this.footer(clientH, cw);
        } catch (Throwable t) {
            dkh.c(4, "DfSkillExt", "build: " + t);
            this.text(16, 16, W - 60, 22, this.sk.errText, "Could not build this window: " + t);
        }
        this.win.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        this.root.a(true, this.escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        return this.win;
    }

    static boolean pendingIn(String kind) {
        List l = DfUiSkillExt.of(kind);
        for (int i = 0; i < l.size(); i++) {
            DfUiSkillExt.Skill s = (DfUiSkillExt.Skill) l.get(i);
            int[] g = s.groups();
            for (int k = 0; k < g.length; k++) if (DfUiSkillExt.changed(s, g[k])) return true;
        }
        return false;
    }

    private void weapon(String kind, int clientH, int cw) {
        List skills = DfUiSkillExt.of(kind);
        boolean compact = DfUiSkillExtLayout.compact(skills, clientH);
        List rows = DfUiSkillExtLayout.weaponRows(skills, clientH);
        int x = DfUiSkillExtLayout.PAD;
        for (int i = 0; i < rows.size(); i++) {
            DfUiSkillExtLayout.Row r = (DfUiSkillExtLayout.Row) rows.get(i);
            DfUiSkillExt.Skill s = r.skill;
            if (r.type == DfUiSkillExtLayout.Row.GROUP) {
                String t = DfUiSkillExt.groupTitle(s.kind, r.group, s.groups().length);
                this.text(x, r.y + 4, 300, 22, this.sk.subheading, t);
                if (DfUiSkillExt.changed(s, r.group)) this.text(x + 300, r.y + 6, cw - 300, 20, this.sk.accentText, "waiting for the server");
                continue;
            }
            int shown = DfUiSkillExt.shown(s, r.group);
            boolean on = r.type == DfUiSkillExtLayout.Row.NONE ? shown < 0 : shown == r.ord;
            int arg = this.pick(s, r.group, r.type == DfUiSkillExtLayout.Row.NONE ? -1 : r.ord);
            jat b = this.icon(this.root, x, r.y + 4, on ? DfUiCrosshairWindow.TGL_ON : DfUiCrosshairWindow.TGL_OFF, new Act(A_PICK, arg));
            if (r.type == DfUiSkillExtLayout.Row.NONE) {
                this.text(x + 52, r.y + 3, 300, 22, on ? this.sk.bodyBold : this.sk.body, "None");
                this.hit(x + 52, r.y + 2, cw - 52 - 200, r.h - 4, arg, null);   // [2026-10-28] the word "None" picks it too
                continue;
            }
            DfUiSkillExt.Opt o = s.opt(r.ord);
            String name = DfUiSkillExt.name(r.ord);
            String desc = DfUiSkillExt.describe(r.ord, false);
            String[] hint = o.lock ? new String[]{name, desc, costText(o), DfUiSkillExt.LOCK_TEXT + "."} : new String[]{name, desc, costText(o)};
            this.hint(b, hint);
            this.hint(this.text(x + 52, r.y + 3, 200, 22, on ? this.sk.bodyBold : this.sk.body, name), hint);
            this.text(x + cw - 200, r.y + 3, 200, 22, this.sk.label, costText(o));
            int y2 = r.y + 3 + 22;
            if (!compact) {
                this.text(x + 52, y2 - 2, cw - 52, 20, this.sk.bodyDim, desc);
                y2 += 18;
            } else {
                this.text(x + 230, r.y + 4, cw - 230 - 200, 20, this.sk.small, shorten(desc, 60));
            }
            if (o.lock) this.text(x + 52, y2 - 2, cw - 52, 18, this.sk.errText, "Warning: " + DfUiSkillExt.LOCK_TEXT);
            this.hit(x + 52, r.y + 2, cw - 52 - 200, r.h - 4, arg, hint);   // [2026-10-28] the name / description pick it too
        }
    }

    /** [2026-10-28] an invisible click area over a row's label (the toggle icon alone was the only click target) */
    private void hit(int x, int y, int w, int h, int pickArg, String[] hint) {
        if (w <= 0 || h <= 0) return;
        Hit a = new Hit(new SFPoint(x, y), new SFSize(w, h));
        a.eB().a(true, new Act(A_PICK, pickArg));
        this.root.c(a);
        if (hint != null) this.hint(a, hint);
    }

    /** a button without any picture: only its rectangle takes the click (the label text under it stays visible) */
    final class Hit
    extends gh {
        Hit(SFPoint pos, SFSize size) {
            super(DfUiSkillExtWindow.this.Ud, null, pos, size, SFControlButton$Mode.Click, DfUiSkillExtWindow.this.sk.control);
        }
    }

    static String shorten(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 3) + "...";
    }

    private void spells(int clientH, int cw) {
        List spells = DfUiSkillExt.of("spell");
        int x = DfUiSkillExtLayout.PAD, top = DfUiSkillExtLayout.HEAD;
        this.text(x, top, cw, 20, this.sk.small, "One pick per spell, no mana cost. Jump = start the spell in mid-air, Damage = +10% damage,");
        this.text(x, top + 18, cw, 20, this.sk.small, "Velocity = the missile flies 40% faster, Distance = the missile flies twice as far. Hover a choice for details.");
        int pages = DfUiSkillExtLayout.pages(spells.size(), clientH);
        if (this.page >= pages) this.page = pages - 1;
        if (this.page < 0) this.page = 0;
        List rows = DfUiSkillExtLayout.spellRows(spells, this.page, clientH);
        for (int i = 0; i < rows.size(); i++) {
            DfUiSkillExtLayout.Row r = (DfUiSkillExtLayout.Row) rows.get(i);
            DfUiSkillExt.Skill s = r.skill;
            boolean ch = DfUiSkillExt.changed(s, r.group);
            this.text(x, r.y + 6, DfUiSkillExtLayout.LABEL_W, 22, ch ? this.sk.accentText : this.sk.body, (ch ? "* " : "") + s.label);
            int shown = DfUiSkillExt.shown(s, r.group);
            this.chip(DfUiSkillExtLayout.chipX(0), r.y + 2, DfUiSkillExtLayout.chipW(0), "None", shown < 0, this.pick(s, r.group, -1),
                    new String[]{s.label + ": no extension"});
            List o = s.opts(r.group);
            for (int k = 0; k < o.size(); k++) {
                DfUiSkillExt.Opt op = (DfUiSkillExt.Opt) o.get(k);
                this.chip(DfUiSkillExtLayout.chipX(k + 1), r.y + 2, DfUiSkillExtLayout.chipW(k + 1), DfUiSkillExtLayout.chip(op.ord), shown == op.ord,
                        this.pick(s, r.group, op.ord), new String[]{s.label + ": " + DfUiSkillExt.name(op.ord), DfUiSkillExt.describe(op.ord, true), costText(op)});
            }
        }
        if (pages > 1) {
            int fy = clientH - DfUiSkillExtLayout.FOOT + 14;
            this.button(x, fy, 70, 30, this.sk.btnSecondaryCard, "< Prev", new Act(A_PAGE, -1));
            this.text(x + 78, fy + 5, 90, 22, this.sk.label, "Page " + (this.page + 1) + " / " + pages);
            this.button(x + 170, fy, 70, 30, this.sk.btnSecondaryCard, "Next >", new Act(A_PAGE, 1));
        }
    }

    private void chip(int x, int y, int w, String text, boolean on, int arg, String[] hint) {
        bua b = this.button(x, y, w, 28, on ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, text, new Act(A_PICK, arg));
        this.hint(b, hint);
    }

    private void footer(int clientH, int cw) {
        int x = DfUiSkillExtLayout.PAD, fy = clientH - DfUiSkillExtLayout.FOOT + 14;
        String tab = this.tab >= 0 ? DfUiSkillExtLayout.TABS[this.tab] : "";
        int left = tab.equals("spell") && DfUiSkillExtLayout.pages(DfUiSkillExt.of("spell").size(), clientH) > 1 ? 250 : 0;
        int n = DfUiSkillExt.changes();
        String note = DfUiSkillExt.notice;
        if (note.length() == 0 && n > 0) {
            int cost = DfUiSkillExt.cost();
            note = n + (n == 1 ? " change" : " changes") + " the server has not taken yet" + (cost > 0 ? " - " + cost + " gold" : "") + " - Apply sends again.";
        }
        if (note.length() == 0) note = "Click a choice to switch it on or off - sent to the server at once (sheathe your weapon first).";
        boolean warnLock = n > 0 && DfUiSkillExt.wouldLock();
        if (warnLock) note = "Once the server takes it: " + DfUiSkillExt.LOCK_TEXT + ".";
        this.text(x + left, fy - 12, cw - left - 250, 20, warnLock || note.startsWith("Skill extensions not") ? this.sk.errText : this.sk.small, shorten(note, 90));
        bua undo = this.button(x + cw - 240, fy, 110, 32, this.sk.btnSecondaryCard, "Undo", new Act(A_UNDO, 0));
        this.hint(undo, new String[]{"Undo", "Forget the choices the server has not taken."});
        bua ap = this.button(x + cw - 120, fy, 120, 32, n > 0 ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, n > 0 ? "Apply (" + n + ")" : "Apply", new Act(A_APPLY, 0));
        this.hint(ap, new String[]{"Apply", "Send again the choices the server refused (sheathe your weapon first).", "Every click is sent by itself already."});
    }

    private int pick(DfUiSkillExt.Skill s, int group, int ord) {
        this.picks.add(new Object[]{s, Integer.valueOf(group), Integer.valueOf(ord)});
        return this.picks.size() - 1;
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

    void act(int kind, int arg) {
        switch (kind) {
            case A_CLOSE:
                this.hA(false);
                return;
            case A_TAB:
                this.tab = arg;
                this.page = 0;
                break;
            case A_PICK: {
                if (arg < 0 || arg >= this.picks.size()) return;
                Object[] p = (Object[]) this.picks.get(arg);
                DfUiSkillExt.Skill ps = (DfUiSkillExt.Skill) p[0];
                int pord = ((Integer) p[2]).intValue();
                // [2026-10-28] toggles: the lit choice goes off, another goes on, and the change is sent at once
                DfUiSkillExt.notice = DfUiSkillExt.toggle(ps, ((Integer) p[1]).intValue(), pord);
                DfUiSkillExt.noticeAt = System.currentTimeMillis();
                break;
            }
            case A_APPLY:
                DfUiSkillExt.apply();
                break;
            case A_UNDO:
                DfUiSkillExt.undo();
                DfUiSkillExt.notice = "";
                break;
            case A_PAGE:
                this.page += arg;
                break;
            case A_REFRESH:
                DfUiSkillExt.requestList();
                DfUiSkillExt.notice = "Asking the server...";
                break;
            default:
                return;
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
                DfUiSkillExtWindow.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                DfAdminSafe.log("skillext action " + this.kind, t);
            }
        }
    }

    // ---- building blocks (the voice window's) --------------------------------------------------------------------------

    private dck text(int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), style, s);
        this.root.c(t);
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
