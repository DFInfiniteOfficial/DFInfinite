import java.util.ArrayList;
import java.util.List;
import dfadmin.Command;
import dfadmin.CommandLine;
import dfadmin.CommandTable;
import dfadmin.FieldMemory;
import dfadmin.Hints;
import dfadmin.LogTap;
import dfadmin.Param;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

/**
 * The /admin window, v3 (2026-10-21): own skin (DfAdminSkin, art under texture/dds/gui/dfadmin), modern layout.
 *   title bar (part of the 9-slice frame, drag = move): search icon, title, wide search field, close button
 *   left rail: vertical pills (Quick actions, Recent, one per tab)
 *   content: scrollable cards (title, description, inline labelled fields, primary Run button); Quick actions = card grid
 *   bottom: free command line + collapsible response/log drawer (newest first, colour coded)
 *   keys: Esc closes, Enter in a field runs that card, Ctrl+F focuses the search field
 * Behaviour (table, pickers with exact tree spelling, quoting, recent commands, hints, access gating) is v2's.
 * Toolkit classes: eqn window controller, egc frame, hfa/ids panels, cvv viewport, bua/jat buttons, eyj check box,
 * bpb edit box, dck label, kkb 9-slice border.
 */
public final class DfAdminWindow extends eqn {
    static final int G = 8;               // the grid
    static final int RAIL_W = 232;
    static final int NAV_H = 38;
    static final int CARD_PAD = 16;
    static final int FIELD_H = 30;
    static final int LABEL_W = 112;
    static final int FIELD_W = 176;
    static final int PICK_W = 34;
    static final int RUN_W = 128;
    static final int RUN_H = 36;
    static final int DRAWER_HEADER_H = 40;
    static final int DRAWER_H = 280;
    static final int LOG_LINE_H = 20;
    static final int PICK_MAX = 200;
    static final int KEY_ESC = 27;
    static final int KEY_ENTER = 13;
    static final int KEY_F = 70;

    private final DfAdminSkin sk;
    private final hcz frameCb = new FrameCb();
    private final kii escCb = new EscCb();
    private final kii findCb = new FindCb();
    private boolean alive = true;

    private egc win;
    private hfa root;
    private cvv view;
    private SFPoint viewPos;
    private SFSize viewSize;
    private dck viewTitle;
    private dck viewInfo;
    private bua[] navButtons;
    private String[] navKeys;
    private bpb searchEdit;
    private bpb cmdEdit;
    private dck statusLabel;
    private dck drawerCount;
    private eyj allErrorsBox;
    private dck[] logLabels;
    private long shownGeneration = -1;
    private boolean shownAll;
    private boolean drawerOpen = true;
    private int width, height;

    private final List rows = new ArrayList();   // Row objects currently shown
    private Row pickerRow;
    private Field pickerField;
    private String pickerKind;
    private int pickerMode;
    private String pickerText = "";
    private bpb pickerFilter;

    public DfAdminWindow(bcs ud) {
        super(ud, null, "ADMIN_MENU", 276, null);
        sk = new DfAdminSkin(ud);
    }

    public boolean isAlive() {
        return alive;
    }

    // ---- eqn -------------------------------------------------------------------------------------------------------

    protected egc jT() {
        int sw = this.Ud.iqK.getWidth();
        int sh = this.Ud.iqK.getHeight();
        width = Math.min(1760, Math.max(1040, sw * 78 / 100));
        height = Math.min(1120, Math.max(680, sh * 84 / 100));
        width = Math.min(width, sw - 16);
        height = Math.min(height, sh - 32);
        SFSize size = new SFSize(width, height);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - width) / 2), Math.max(0, Math.min(24, sh - height))), size);
        win = new egc(this.Ud, (String) null, pos, size, sk.windowFrame);
        buildTitleBar();
        SFSize client = win.bWC();
        root = new hfa(this.Ud, null, SFPoint.ZERO, client, sk.panelWindow);
        win.y(root);
        rows.clear();
        buildBody(client);
        bindKeys(root, true);
        bindKeys(win, true);
        showView(FieldMemory.view());
        refreshLog(true);
        return win;
    }

    protected void aC(boolean open) {
        super.aC(open);
        try {
            this.Ud.JP.aun().a(open, frameCb);
        } catch (Throwable t) {
            dkh.c(4, "AdminMenu", "frame hook: " + t);
        }
        if (!open) {
            win = null;
            root = null;
            view = null;
            rows.clear();
        }
    }

    protected void ah() {
        alive = false;
        super.ah();
    }

    private void bindKeys(eqi target, boolean on) {
        target.a(on, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        target.a(on, findCb, KEY_F, SFKeyModifier.SetOfCtrl);
    }

    // ---- control factories -------------------------------------------------------------------------------------------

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
        jat b = new jat(this.Ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private bpb edit(alc parent, int x, int y, int w, int h, alj style, String text, int max, kii enter) {
        bpb e = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), style, max);
        e.Uy().iJ(text == null ? "" : text);
        if (enter != null) e.bTL().a(true, enter, KEY_ENTER, SFKeyModifier.SetOfNone);
        bindKeys(e, true);
        parent.c(e);
        return e;
    }

    private ids card(alc parent, int x, int y, int w, int h, boolean highlighted) {
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), sk.flatCard);
        kkb border = new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), highlighted ? sk.cardHiBorder : sk.cardBorder);
        c.c(border);
        parent.c(c);
        return c;
    }

    private static String text(bpb e) {
        if (e == null) return "";
        try {
            String s = e.Uy().Dq();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    // ---- chrome ------------------------------------------------------------------------------------------------------

    private void buildTitleBar() {
        int barH = DfAdminSkinData.TITLE_BAR_H;
        int e = DfAdminSkinData.WINDOW_EDGE;
        att search = new att(this.Ud, null, new SFPoint(e + G, (barH - 24) / 2), null, sk.iconSearch.qw(0));
        win.c(search);
        label(win, e + G + 32, 0, 180, barH, sk.title, "Admin menu");
        int sw = Math.min(640, width / 2);
        int sx = (width - sw) / 2;
        searchEdit = edit(win, sx, (barH - 30) / 2, sw, 30, sk.editBar, FieldMemory.search(), 100, new EnterCb(2));
        label(win, sx + sw + G, 0, 220, barH, sk.small, "Enter searches every tab   Ctrl+F");
        icon(win, width - e - G - 24, (barH - 24) / 2, sk.iconClose, new CloseCb());
    }

    private void buildBody(SFSize client) {
        int w = client.W;
        int h = client.H;
        // left rail
        ids rail = new ids(this.Ud, null, SFPoint.ZERO, new SFSize(RAIL_W, h), sk.flatRail);
        root.c(rail);
        String[] cats = CommandTable.CATEGORIES;
        navKeys = new String[cats.length + 2];
        navButtons = new bua[navKeys.length];
        navKeys[0] = FieldMemory.VIEW_QUICK;
        navKeys[1] = FieldMemory.VIEW_RECENT;
        for (int i = 0; i < cats.length; i++) navKeys[i + 2] = cats[i];
        int y = G * 2;
        label(rail, G * 2, y, RAIL_W - G * 4, 20, sk.small, "VIEWS");
        y += 24;
        for (int i = 0; i < navKeys.length; i++) {
            String key = navKeys[i];
            String title = key.equals(FieldMemory.VIEW_QUICK) ? "Quick actions"
                    : key.equals(FieldMemory.VIEW_RECENT) ? "Recent commands"
                    : key + "   " + CommandTable.forCategory(key).size();
            navButtons[i] = button(rail, G * 2, y, RAIL_W - G * 4, NAV_H - 2, sk.btnNav, title, new NavCb(key));
            y += NAV_H;
            if (i == 1) {
                y += G;
                label(rail, G * 2, y, RAIL_W - G * 4, 20, sk.small, "TABS");
                y += 24;
            }
        }
        y += G * 2;
        label(rail, G * 2, y, RAIL_W - G * 4, 20, sk.small, "ACCESS LEVEL");
        y += 22;
        label(rail, G * 2, y, RAIL_W - G * 4, 22, sk.bodyBold, currentLevelName());
        y += 26;
        dck note = new dck(this.Ud, null, new SFPoint(G * 2, y), new SFSize(RAIL_W - G * 4, 120), sk.smallWrap,
                "Greyed cards are gated above your level. ADMIN is 16; the GM ranks NOOB, TRAINEE, EXPERIENCED, SHIFTLEAD, LEAD, MASTER are 17-22 and gate teleports, godmode, kicks and skill/attribute edits.");
        rail.c(note);

        // main column
        int mx = RAIL_W + G * 2;
        int mw = w - mx - G * 2;
        int drawerH = drawerOpen ? DRAWER_H : 0;
        int drawerTop = h - G - DRAWER_HEADER_H - drawerH;
        int cmdTop = drawerTop - G - FIELD_H - 2;
        viewTitle = label(root, mx, G, mw - 400, 32, sk.heading, "");
        viewInfo = label(root, mx + mw - 400, G + 6, 400, 24, sk.small, "");
        viewPos = new SFPoint(mx, G + 40);
        viewSize = new SFSize(mw, cmdTop - G - viewPos.Y);

        // command line
        label(root, mx, cmdTop + 6, 90, 22, sk.label, "Command");
        int sendW = 100;
        cmdEdit = edit(root, mx + 96, cmdTop, mw - 96 - sendW - G, FIELD_H + 2, sk.editWin, "", 500, new EnterCb(0));
        button(root, mx + mw - sendW, cmdTop, sendW, FIELD_H + 2, sk.btnPrimaryWin, "Send", new SendCb());

        // drawer header (on a card-coloured strip) + optional log pane
        ids head = new ids(this.Ud, null, new SFPoint(mx, drawerTop), new SFSize(mw, DRAWER_HEADER_H), sk.flatCard);
        root.c(head);
        icon(head, G, (DRAWER_HEADER_H - 24) / 2, drawerOpen ? sk.iconDown : sk.iconUp, new DrawerCb());
        label(head, G + 32, 0, 260, DRAWER_HEADER_H, sk.bodyBold, "Responses and errors");
        drawerCount = label(head, G + 300, 0, 260, DRAWER_HEADER_H, sk.small, "");
        allErrorsBox = new eyj(this.Ud, null, new SFPoint(mw - 330, (DRAWER_HEADER_H - 20) / 2), null, sk.checkBox);
        allErrorsBox.p(FieldMemory.allErrors());
        allErrorsBox.eB().a(true, new AllErrorsCb());
        head.c(allErrorsBox);
        label(head, mw - 302, 0, 190, DRAWER_HEADER_H, sk.small, "all tags, not only chat");
        button(head, mw - 100 - G, (DRAWER_HEADER_H - 28) / 2, 100, 28, sk.btnSecondaryCard, "Clear", new ClearLogCb());
        statusLabel = label(root, mx, h - G - 22, mw, 22, sk.okText, "");
        if (drawerOpen) {
            int ly = drawerTop + DRAWER_HEADER_H + 4;
            int lines = Math.max(3, (drawerH - 4 - 24) / LOG_LINE_H);
            logLabels = new dck[lines];
            for (int i = 0; i < lines; i++) {
                logLabels[i] = label(root, mx + G, ly + i * LOG_LINE_H, mw - G * 2, LOG_LINE_H, sk.logText, "");
            }
            statusLabel.D("");
        } else {
            logLabels = null;
        }
    }

    private void setStatus(String text) {
        if (statusLabel != null) statusLabel.D(text);
        LogTap.note(text);
    }

    private String currentLevelName() {
        try {
            if (hip.acL == null) return "(not set yet)";
            return hip.acL.name() + "  (" + hip.acL.ordinal() + ")" + (hip.bqA() ? "  standalone" : "");
        } catch (Throwable t) {
            return "?";
        }
    }

    private boolean allowed(Command c) {
        try {
            if (hip.bqA()) return true;
            if (hip.acL == null) return true;
            return hip.acL.ordinal() >= c.levelOrdinal();   // what hwv.a() checks before registering
        } catch (Throwable t) {
            return true;
        }
    }

    // ---- views -------------------------------------------------------------------------------------------------------

    private void replaceView(hfa panel) {
        if (view != null) {
            view.remove();
            view = null;
        }
        view = new cvv(this.Ud, null, viewPos, viewSize, sk.viewport);
        view.akR().bPe().a(panel);
        root.c(view);
        bindKeys(panel, true);
    }

    private int panelWidth() {
        return viewSize.W - 16 - 18;   // border + scrollbar
    }

    private hfa newPanel(int width) {
        return new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(width, 10), sk.panelTransparent);
    }

    void showView(String key) {
        FieldMemory.setView(key);
        for (int i = 0; i < navButtons.length; i++) {
            navButtons[i].b(navKeys[i].equals(key) ? sk.navActiveText : sk.navText);
        }
        rows.clear();
        int width = panelWidth();
        if (FieldMemory.VIEW_QUICK.equals(key)) {
            setTitle("Quick actions", "the commands used most; fields remember their last values");
            replaceView(buildQuickPanel(width));
        } else if (FieldMemory.VIEW_RECENT.equals(key)) {
            setTitle("Recent commands", "newest first; Resend sends again, Edit copies into the command line");
            replaceView(buildRecentPanel(width));
        } else if (FieldMemory.VIEW_SEARCH.equals(key)) {
            replaceView(buildSearchPanel(width));
        } else {
            List cmds = CommandTable.forCategory(key);
            setTitle(key, cmds.size() + " commands in sections");
            replaceView(buildCategoryPanel(key, cmds, width));
        }
    }

    private void setTitle(String title, String info) {
        if (viewTitle != null) viewTitle.D(title);
        if (viewInfo != null) viewInfo.D(info);
    }

    void search() {
        String q = text(searchEdit);
        FieldMemory.setSearch(q);
        showView(FieldMemory.VIEW_SEARCH);
    }

    void focusSearch() {
        try {
            if (searchEdit != null) searchEdit.bTL().aGt();
        } catch (Throwable t) {
            // focus is best effort
        }
    }

    private int sectionHeading(hfa p, int y, int width, String text) {
        label(p, G, y, width - G * 2, 28, sk.subheading, text);
        return y + 28 + G;
    }

    private hfa buildQuickPanel(int width) {
        hfa p = newPanel(width);
        int y = G;
        int cols = width >= 1200 ? 3 : 2;
        int cardW = (width - G * 2 - (cols - 1) * G) / cols;
        for (int g = 0; g < Hints.QUICK.length; g++) {
            String[] group = Hints.QUICK[g];
            List cmds = new ArrayList();
            for (int i = 1; i < group.length; i++) {
                Command c = CommandTable.byWord(group[i]);
                if (c != null) cmds.add(c);
            }
            if (cmds.isEmpty()) continue;
            y = sectionHeading(p, y, width, group[0]);
            // card grid, row by row
            for (int i = 0; i < cmds.size(); i += cols) {
                int rowH = 0;
                for (int k = 0; k < cols && i + k < cmds.size(); k++) {
                    Command c = (Command) cmds.get(i + k);
                    int h = cardHeight(c, cardW, true);
                    if (h > rowH) rowH = h;
                }
                for (int k = 0; k < cols && i + k < cmds.size(); k++) {
                    Command c = (Command) cmds.get(i + k);
                    addCard(p, G + k * (cardW + G), y, cardW, rowH, c, true, true);
                }
                y += rowH + G;
            }
            y += G;
        }
        p.aJ(width, y + G);
        return p;
    }

    private hfa buildRecentPanel(int width) {
        hfa p = newPanel(width);
        int y = G;
        List recent = FieldMemory.recent();
        if (recent.isEmpty()) {
            label(p, G, y, width - G * 2, 24, sk.bodyDim, "Nothing sent yet in this session.");
            y += 32;
        } else {
            button(p, G, y, 140, 32, sk.btnSecondaryWin, "Clear list", new ClearRecentCb());
            y += 32 + G;
            for (int i = 0; i < recent.size(); i++) {
                String line = (String) recent.get(i);
                ids c = card(p, G, y, width - G * 2, 48, false);
                label(c, CARD_PAD, 0, width - G * 2 - CARD_PAD - 260, 48, sk.body, "/" + line);
                button(c, width - G * 2 - CARD_PAD - 236, 8, 110, 32, sk.btnPrimaryCard, "Resend", new ResendCb(line));
                button(c, width - G * 2 - CARD_PAD - 116, 8, 116, 32, sk.btnSecondaryCard, "Edit", new EditRecentCb(line));
                y += 48 + G;
            }
        }
        p.aJ(width, y + G);
        return p;
    }

    private hfa buildSearchPanel(int width) {
        hfa p = newPanel(width);
        int y = G;
        String q = FieldMemory.search();
        List found = Hints.search(q);
        setTitle("Search: " + q, found.size() + " command" + (found.size() == 1 ? "" : "s") + (q.trim().length() == 0 ? " (empty search lists everything)" : ""));
        String[] cats = CommandTable.CATEGORIES;
        for (int k = 0; k < cats.length; k++) {
            List in = new ArrayList();
            for (int i = 0; i < found.size(); i++) {
                Command c = (Command) found.get(i);
                if (c.category.equals(cats[k])) in.add(c);
            }
            if (in.isEmpty()) continue;
            y = sectionHeading(p, y, width, cats[k] + "   " + in.size());
            y = addCards(p, y, width, in);
        }
        p.aJ(width, y + G);
        return p;
    }

    private hfa buildCategoryPanel(String category, List cmds, int width) {
        hfa p = newPanel(width);
        int y = G;
        List groups = new ArrayList();
        for (int i = 0; i < cmds.size(); i++) {
            String g = Hints.groupOf((Command) cmds.get(i));
            if (!groups.contains(g)) groups.add(g);
        }
        for (int gi = 0; gi < groups.size(); gi++) {
            String g = (String) groups.get(gi);
            List in = new ArrayList();
            for (int i = 0; i < cmds.size(); i++) {
                Command c = (Command) cmds.get(i);
                if (Hints.groupOf(c).equals(g)) in.add(c);
            }
            y = sectionHeading(p, y, width, g + "   " + in.size());
            y = addCards(p, y, width, in);
        }
        p.aJ(width, y + G);
        return p;
    }

    private int addCards(hfa p, int y, int width, List cmds) {
        int cardW = width - G * 2;
        for (int i = 0; i < cmds.size(); i++) {
            Command c = (Command) cmds.get(i);
            int h = cardHeight(c, cardW, false);
            addCard(p, G, y, cardW, h, c, false, false);
            y += h + G;
        }
        return y + G;
    }

    // ---- cards -------------------------------------------------------------------------------------------------------

    private int fieldsPerLine(int cardW, boolean compact) {
        int avail = cardW - CARD_PAD * 2 - (compact ? 0 : RUN_W + G * 2);
        int slot = LABEL_W + FIELD_W + G * 2;
        return Math.max(1, avail / slot);
    }

    private boolean hasHints(Command c) {
        for (int i = 0; i < c.params.length; i++) {
            if (Hints.hint(c, c.params[i]).length() > 0) return true;
        }
        return false;
    }

    private int cardHeight(Command c, int cardW, boolean compact) {
        int perLine = fieldsPerLine(cardW, compact);
        int lines = (c.params.length + perLine - 1) / perLine;
        int h = CARD_PAD + 24 + 22;                       // title + description
        if (compact) h += RUN_H + G;                      // run button below the text in grid cards
        h += lines * (FIELD_H + G);
        if (hasHints(c)) h += 40;
        return h + CARD_PAD;
    }

    private void addCard(hfa p, int x, int y, int cardW, int cardH, Command c, boolean compact, boolean highlighted) {
        boolean ok = allowed(c);
        Row row = new Row(c);
        rows.add(row);
        ids card = card(p, x, y, cardW, cardH, highlighted);
        int innerW = cardW - CARD_PAD * 2;
        int ty = CARD_PAD;
        label(card, CARD_PAD, ty, innerW - (compact ? 0 : RUN_W + G), 24, ok ? sk.subheading : sk.errText, c.word);
        ty += 24;
        String desc = (c.desc == null || c.desc.length() == 0 ? "(no description)" : c.desc) + "   -  " + c.proxyName + ", " + c.level;
        if (!ok) desc = "NEEDS " + c.level + "  -  " + desc;
        label(card, CARD_PAD, ty, innerW - (compact ? 0 : RUN_W + G), 22, ok ? sk.small : sk.warnText, desc);
        ty += 22;
        bua run;
        if (compact) {
            run = button(card, CARD_PAD, ty + 2, RUN_W, RUN_H - 4, ok ? sk.btnPrimaryCard : sk.btnSecondaryCard, ok ? "Run" : "Gated", new RunCb(row));
            ty += RUN_H + G;
        } else {
            run = button(card, cardW - CARD_PAD - RUN_W, CARD_PAD + 2, RUN_W, RUN_H, ok ? sk.btnPrimaryCard : sk.btnSecondaryCard, ok ? "Run" : "Gated", new RunCb(row));
        }
        if (!ok) run.pv(true);
        row.button = run;
        int perLine = fieldsPerLine(cardW, compact);
        int slotW = LABEL_W + FIELD_W + G * 2;
        StringBuilder hints = new StringBuilder();
        for (int i = 0; i < c.params.length; i++) {
            Param prm = c.params[i];
            Field f = new Field(prm);
            row.fields[i] = f;
            int fx = CARD_PAD + (i % perLine) * slotW;
            int fy = ty + (i / perLine) * (FIELD_H + G);
            label(card, fx, fy, LABEL_W - G, FIELD_H, sk.label, prm.name + (prm.optional ? " (opt)" : ""));
            String hint = Hints.hint(c, prm);
            if (hint.length() > 0) {
                if (hints.length() > 0) hints.append("     ");
                hints.append(prm.name).append(": ").append(hint);
            }
            if (prm.isBoolean()) {
                eyj cb = new eyj(this.Ud, null, new SFPoint(fx + LABEL_W, fy + (FIELD_H - 20) / 2), null, sk.checkBox);
                cb.p("true".equalsIgnoreCase(FieldMemory.get(c, prm)));
                card.c(cb);
                f.check = cb;
                label(card, fx + LABEL_W + 28, fy, FIELD_W - 28, FIELD_H, sk.small, "on when checked");
            } else {
                String kind = Hints.pickerKind(c, prm);
                int fw = kind != null ? FIELD_W - PICK_W - G : FIELD_W;
                f.edit = edit(card, fx + LABEL_W, fy, fw, FIELD_H, sk.editCard, FieldMemory.get(c, prm), 400, new RowEnterCb(row));
                if (kind != null) {
                    button(card, fx + LABEL_W + fw + G, fy, PICK_W, FIELD_H, sk.btnPickCard, "...", new PickCb(row, f, kind));
                }
            }
        }
        int lines = (c.params.length + perLine - 1) / perLine;
        ty += lines * (FIELD_H + G);
        if (hints.length() > 0) {
            dck hl = new dck(this.Ud, null, new SFPoint(CARD_PAD, ty), new SFSize(innerW, 40), sk.smallWrap, hints.toString());
            card.c(hl);
        }
    }

    // ---- picker ------------------------------------------------------------------------------------------------------

    void showPicker(Row row, Field f, String kind) {
        pickerRow = row;
        pickerField = f;
        pickerKind = kind;
        pickerMode = "monsternode".equals(kind) ? DfAdminResources.MODE_NODES : DfAdminResources.MODE_LEAVES;
        rememberFields();
        String what = "monster".equals(kind) ? "a monster (leaf under r_Monsters)"
                : "monsternode".equals(kind) ? "a monster group (node under r_Monsters; spawn_monsters spawns everything below it)"
                : "skill".equals(kind) ? "a skill (skill tree)" : "a resource (resource tree)";
        setTitle("Pick " + what, "for " + row.command.word + " / " + f.param.name
                + (Hints.pickerAppends(f.param) ? "; each pick appends name:1" : "; the pick replaces the field") + ". Exact tree spelling is sent.");
        replaceView(buildPickerPanel(panelWidth()));
    }

    private hfa buildPickerPanel(int width) {
        hfa p = newPanel(width);
        int y = G;
        ids bar = card(p, G, y, width - G * 2, 56, false);
        label(bar, CARD_PAD, 0, 60, 56, sk.label, "Filter");
        pickerFilter = edit(bar, CARD_PAD + 64, 13, 320, FIELD_H, sk.editCard, pickerText, 100, new EnterCb(1));
        button(bar, CARD_PAD + 392, 12, 100, 32, sk.btnPrimaryCard, "Filter", new ApplyFilterCb());
        button(bar, CARD_PAD + 500, 12, 100, 32, sk.btnSecondaryCard, "Back", new BackCb());
        boolean fixed = "monster".equals(pickerKind) || "monsternode".equals(pickerKind);
        if (!fixed) {
            int mx = CARD_PAD + 640;
            label(bar, mx, 0, 50, 56, sk.label, "show");
            button(bar, mx + 50, 12, 90, 32, pickerMode == DfAdminResources.MODE_LEAVES ? sk.btnPrimaryCard : sk.btnSecondaryCard, "items", new ModeCb(DfAdminResources.MODE_LEAVES));
            button(bar, mx + 148, 12, 90, 32, pickerMode == DfAdminResources.MODE_NODES ? sk.btnPrimaryCard : sk.btnSecondaryCard, "groups", new ModeCb(DfAdminResources.MODE_NODES));
            button(bar, mx + 246, 12, 90, 32, pickerMode == DfAdminResources.MODE_BOTH ? sk.btnPrimaryCard : sk.btnSecondaryCard, "both", new ModeCb(DfAdminResources.MODE_BOTH));
        }
        y += 56 + G;
        List names = DfAdminResources.names(pickerKind, pickerMode, pickerText, PICK_MAX);
        int shown = Math.min(names.size(), PICK_MAX);
        int cols = width >= 1000 ? 3 : 2;
        int colW = (width - G * 2 - (cols - 1) * G) / cols;
        for (int i = 0; i < shown; i++) {
            String n = (String) names.get(i);
            int col = i % cols;
            button(p, G + col * (colW + G), y, colW, 32, sk.btnSecondaryWin, n, new ChooseCb(n));
            if (col == cols - 1 || i == shown - 1) y += 32 + 4;
        }
        if (names.size() > PICK_MAX) {
            label(p, G, y, width - G * 2, 24, sk.warnText, "more than " + PICK_MAX + " names - narrow the filter");
            y += 28;
        }
        p.aJ(width, y + G);
        return p;
    }

    void applyFilter() {
        if (pickerFilter != null) pickerText = text(pickerFilter);
        replaceView(buildPickerPanel(panelWidth()));
    }

    void setPickerMode(int mode) {
        if (pickerFilter != null) pickerText = text(pickerFilter);
        pickerMode = mode;
        replaceView(buildPickerPanel(panelWidth()));
    }

    void choose(String name) {
        if (pickerRow != null && pickerField != null && !name.startsWith("(")) {
            Command c = pickerRow.command;
            Param prm = pickerField.param;
            String value = Hints.pickerAppends(prm) ? Hints.appendPick(FieldMemory.get(c, prm), name) : name;
            FieldMemory.put(c, prm, value);
            setStatus(c.word + "  " + prm.name + " = " + value);
        }
        showView(FieldMemory.view());
    }

    // ---- running commands --------------------------------------------------------------------------------------------

    private void rememberFields() {
        for (int r = 0; r < rows.size(); r++) {
            Row row = (Row) rows.get(r);
            for (int i = 0; i < row.fields.length; i++) {
                Field f = row.fields[i];
                if (f != null) FieldMemory.put(row.command, f.param, f.value());
            }
        }
    }

    void run(Row row) {
        Command c = row.command;
        String[] values = new String[c.params.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = row.fields[i] == null ? "" : row.fields[i].value();
            FieldMemory.put(c, c.params[i], values[i]);
        }
        String missing = CommandLine.missing(c, values);
        if (missing.length() > 0) {
            setStatus(c.word + ": fill in " + missing);
            return;
        }
        for (int i = 0; i < values.length; i++) {
            String kind = Hints.pickerKind(c, c.params[i]);
            if (kind != null && values[i].length() > 0 && !Hints.pickerAppends(c.params[i])) {
                String exact = DfAdminResources.exactName(kind, values[i]);
                if (exact != null && !exact.equals(values[i])) {
                    values[i] = exact;
                    FieldMemory.put(c, c.params[i], exact);
                }
                if (("monster".equals(kind) || "monsternode".equals(kind)) && !DfAdminResources.isMonster(values[i])) {
                    LogTap.note("'" + values[i] + "' is not under r_Monsters in the resource tree - the game will reject it");
                }
            }
        }
        send(CommandLine.build(c, values));
    }

    private void send(String line) {
        FieldMemory.addRecent(line);
        DfAdminHook.send(line);
        if (statusLabel != null) statusLabel.D("Sent  /" + line);
    }

    void sendFree() {
        String t = text(cmdEdit).trim();
        if (t.startsWith("/")) t = t.substring(1).trim();
        if (t.length() == 0) return;
        send(t);
    }

    void editRecent(String line) {
        if (cmdEdit != null) cmdEdit.Uy().iJ(line);
        setStatus("Edit the command line, then Send.");
    }

    void toggleDrawer() {
        drawerOpen = !drawerOpen;
        rebuildBody();
    }

    /** Rebuild the body (rail, list, command line, drawer) in place: used when the drawer opens/closes. */
    private void rebuildBody() {
        if (root == null) return;
        rememberFields();
        List kids = new ArrayList(root.yk());
        for (int i = 0; i < kids.size(); i++) ((eqi) kids.get(i)).remove();
        view = null;
        rows.clear();
        buildBody(root.getSize());
        showView(FieldMemory.view());
        refreshLog(true);
    }

    // ---- log ---------------------------------------------------------------------------------------------------------

    void refreshLog(boolean force) {
        boolean all = FieldMemory.allErrors();
        long gen = LogTap.generation();
        if (!force && gen == shownGeneration && all == shownAll) return;
        shownGeneration = gen;
        shownAll = all;
        List lines = LogTap.snapshot(!all, logLabels == null ? 1 : logLabels.length);
        int errors = 0;
        List allLines = LogTap.snapshot(!all, 300);
        for (int i = 0; i < allLines.size(); i++) if (((LogTap.Entry) allLines.get(i)).level >= 5) errors++;
        if (drawerCount != null) drawerCount.D(allLines.size() + " lines, " + errors + " errors" + (drawerOpen ? "" : "  (collapsed)"));
        if (logLabels == null) return;
        int n = lines.size();
        for (int i = 0; i < logLabels.length; i++) {
            int idx = n - 1 - i;
            if (idx >= 0) {
                LogTap.Entry e = (LogTap.Entry) lines.get(idx);
                String text = stamp(e.millis) + "   " + e.tag + ":  " + e.message;
                if (text.length() > 150) text = text.substring(0, 147) + "...";
                logLabels[i].D(text);
                evp style = "AdminMenu".equals(e.tag) ? sk.okText : e.level >= 5 ? sk.errText : e.level == 4 ? sk.warnText : sk.logText;
                if (logLabels[i].isInitialized()) logLabels[i].a(style);
            } else {
                logLabels[i].D("");
            }
        }
    }

    private static String stamp(long millis) {
        long s = (millis / 1000) % 86400;
        int hh = (int) (s / 3600), mm = (int) ((s % 3600) / 60), ss = (int) (s % 60);
        return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm + ":" + (ss < 10 ? "0" : "") + ss;
    }

    // ---- holders and callbacks -------------------------------------------------------------------------------------

    static final class Field {
        final Param param;
        bpb edit;
        eyj check;

        Field(Param param) {
            this.param = param;
        }

        String value() {
            try {
                if (check != null) return check.eD() ? "true" : "false";
                if (edit != null) return text(edit);
            } catch (Throwable t) {
                // not initialised yet
            }
            return "";
        }
    }

    static final class Row {
        final Command command;
        final Field[] fields;
        bua button;

        Row(Command command) {
            this.command = command;
            this.fields = new Field[command.params.length];
        }
    }

    final class FrameCb implements hcz {
        public void w() {
            try {
                refreshLog(false);
            } catch (Throwable t) {
                // never let a GUI frame fail because of the log view
            }
        }
    }

    final class EscCb implements kii {
        public boolean cO() {
            if (aGQ()) hA(false);
            return true;
        }
    }

    final class FindCb implements kii {
        public boolean cO() {
            focusSearch();
            return true;
        }
    }

    final class CloseCb implements hcz {
        public void w() {
            if (aGQ()) hA(false);
        }
    }

    final class DrawerCb implements hcz {
        public void w() {
            toggleDrawer();
        }
    }

    final class NavCb implements hcz {
        private final String key;

        NavCb(String key) {
            this.key = key;
        }

        public void w() {
            rememberFields();
            showView(key);
        }
    }

    final class RunCb implements hcz {
        private final Row row;

        RunCb(Row row) {
            this.row = row;
        }

        public void w() {
            run(row);
        }
    }

    final class RowEnterCb implements kii {
        private final Row row;

        RowEnterCb(Row row) {
            this.row = row;
        }

        public boolean cO() {
            run(row);
            return true;
        }
    }

    final class PickCb implements hcz {
        private final Row row;
        private final Field field;
        private final String kind;

        PickCb(Row row, Field field, String kind) {
            this.row = row;
            this.field = field;
            this.kind = kind;
        }

        public void w() {
            showPicker(row, field, kind);
        }
    }

    final class ChooseCb implements hcz {
        private final String name;

        ChooseCb(String name) {
            this.name = name;
        }

        public void w() {
            choose(name);
        }
    }

    final class ModeCb implements hcz {
        private final int mode;

        ModeCb(int mode) {
            this.mode = mode;
        }

        public void w() {
            setPickerMode(mode);
        }
    }

    final class ApplyFilterCb implements hcz {
        public void w() {
            applyFilter();
        }
    }

    final class BackCb implements hcz {
        public void w() {
            showView(FieldMemory.view());
        }
    }

    final class SendCb implements hcz {
        public void w() {
            sendFree();
        }
    }

    final class ResendCb implements hcz {
        private final String line;

        ResendCb(String line) {
            this.line = line;
        }

        public void w() {
            send(line);
            showView(FieldMemory.VIEW_RECENT);
        }
    }

    final class EditRecentCb implements hcz {
        private final String line;

        EditRecentCb(String line) {
            this.line = line;
        }

        public void w() {
            editRecent(line);
        }
    }

    final class ClearRecentCb implements hcz {
        public void w() {
            FieldMemory.clearRecent();
            showView(FieldMemory.VIEW_RECENT);
        }
    }

    /** Enter in the free command line (0), the picker filter (1) or the search box (2). */
    final class EnterCb implements kii {
        private final int what;

        EnterCb(int what) {
            this.what = what;
        }

        public boolean cO() {
            if (what == 0) sendFree();
            else if (what == 1) applyFilter();
            else { rememberFields(); search(); }
            return true;
        }
    }

    final class AllErrorsCb implements hcz {
        public void w() {
            try {
                FieldMemory.setAllErrors(allErrorsBox.eD());
            } catch (Throwable t) {
                FieldMemory.setAllErrors(!FieldMemory.allErrors());
            }
            refreshLog(true);
        }
    }

    final class ClearLogCb implements hcz {
        public void w() {
            LogTap.clear();
            refreshLog(true);
        }
    }
}
