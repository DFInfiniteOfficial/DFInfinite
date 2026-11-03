import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import dfadmin.AccessLevels;
import dfadmin.Actions;
import dfadmin.AdminPrefs;
import dfadmin.Command;
import dfadmin.CommandLine;
import dfadmin.CommandTable;
import dfadmin.FieldMemory;
import dfadmin.Hints;
import dfadmin.LogTap;
import dfadmin.Param;
import dfadmin.ServerCommands;
import dfadmin.TaskLines;
import dfadmin.Tasks;
import dfadmin.Tiers;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector3;

/**
 * The /admin window, v5 (2026-10-23, Source/notes/admin_menu.md section 12; owner: "select a player and give an item,
 * teleport him, or modify his stats ... an easy-to-see player list, so I can click a player name and then press action
 * buttons for that player"). PLAYER FIRST: the left column is the player list (Me pinned on top, players found with the
 * game's gm_list_players or added by name, remembered); a click selects; "Player actions" shows big grouped buttons
 * (Teleport, Give, Stats, State, Access, Inventory) for that player. Access is by the owner's staff tiers (dfadmin.Tiers:
 * Admin 16, GM 15, Support 1); the game's raw level names are never shown. v4's parts below still apply:
 *   title bar   "Admin", your access level, a search over tasks and all commands, "? How it works", close
 *   left rail   Home (pinned + recent), Players, Items & Gear, Skills & Attributes, Teleport, World & Spawns,
 *               Clans & Cities, Server & Debug, All commands
 *   centre      task cards (dfadmin.Tasks): small forms with pickers that say what a name is (an item or a CATEGORY of
 *               n items - the r_Arrows:1000 lesson), saved teleport spots, the world map's places and monster spots;
 *               destructive buttons ask for a second click; every card can be pinned to Home. "All commands" = the 440
 *               chat commands in collapsible groups, each with labelled fields, help, Run and Copy.
 *               At the bottom a command line for anything typed by hand.
 *   right       "Server replies": what the server answered (DfUiChatTap: server notification lines), the lines this
 *               window sent, and the client's warnings / errors for chat commands (LogTap), newest first, wrapped.
 * Every action builds the same slash-less chat line a GM would type and hands it to DfAdminHook.send (= the chat input's
 * own path), so parsing, access-level gating and replies stay the game's. Pinned cards, saved spots and the recent lines
 * are kept in dfadmin_prefs.txt next to the client (AdminPrefs). Text sizes are designed pixels (DfAdminSkin.font).
 * [admin tools 2026-10-27, rebuild64\java_ui_patches\admin_tools1] the wheel scrolls the list under the pointer (Win.ar; the game
 * routes it along the focus), the player list and the replies scroll, buttons / pickers fit narrow cards, and the Explore (GM)
 * page: fly, speed, time of day, weather (DfAdminEnv's local control file) + quick GM tools.
 */
public final class DfAdminWindow extends eqn {
    static final int G = 8;
    static final int RAIL_W = 212;
    static final int REPLY_W = 320;
    static final int NAV_H = 48;
    static final int FIELD_H = 30;
    static final int LABEL_H = 18;
    static final int BTN_H = 30;
    static final int PAD = 16;
    static final int VP_CHROME = 34;
    static final int KEY_ESC = 27;
    static final int KEY_ENTER = 13;
    static final int KEY_F = 70;
    static final long ARM_MS = 5000L;
    static final lzk CHEV_CLOSED = DfAdminSkin.sprite("sb_arrow_right_normal");
    static final lzk CHEV_OPEN = DfAdminSkin.sprite("sb_arrow_down_normal");
    static final String[] HELP = {
        "Click a player on the left (or Me) - the buttons in the middle act on that player.",
        "Find lists online players whose name contains the text; Add puts a name you type on the list.",
        "Item and monster pickers search the game's own lists; a CATEGORY makes every item under it.",
        "Red buttons change things for good: click, then click again to confirm.",
        "The right column shows what the server replied, newest on top.",
        "World & places, Clan tools, Server and All commands are under the list; the line at the bottom takes any command."};

    // ---- state kept between openings ---------------------------------------------------------------------------------
    private static String view = "actions";
    private static String selected = "";                    // "" = me, else "First Last"
    private static long findAt;                             // a player search was sent: read names from the replies
    private static long findChat;                           // the chat generation when it was sent
    private static String search = "";
    private static String cmdLine = "";
    private static final Map VALS = new HashMap();          // field key -> text
    private static final Set OPEN_GROUPS = new HashSet();   // All commands: open categories
    private static String expanded = "";                    // All commands: the command shown as a form
    private static String armed = "";                       // destructive button waiting for its second click
    private static long armedAt;
    private static boolean helpOpen;
    private static boolean helpSeen;
    private static boolean allLog;
    private static final Map SCROLL = new HashMap();        // view -> scroll offset
    private static int placeLayer = DfUiMapData.CAPITAL;

    private final DfAdminSkin sk;
    private final hcz frameCb = new FrameCb();
    private final kii escCb = new EscCb();
    private final kii findCb = new FindCb();
    private boolean alive = true;
    private Win win;
    private hfa root;
    private int width, height, clientW, clientH;
    private int cx, cw, cy0, ch;                          // centre column (the viewport) in client coordinates
    private cvv content;
    private int pendingScroll = -1;
    private int lastScroll = -1;           // last offset seen while the list was laid out
    private boolean refillPending;
    private ids replies;
    private long shownLog = -1, shownChat = -1;
    private bpb searchEdit, cmdEdit;
    private final Map fields = new HashMap();              // key -> bpb (current build)
    private final List hints = new ArrayList();            // {eqi, String[]} pairs: chrome
    private final List listHints = new ArrayList();        // pairs inside the scrolling content
    private boolean dataWaiting;                           // places / monster spots: the map data is still loading
    // [admin tools] the player list and the replies scroll too (before: rows past the space were dropped)
    private cvv plist, replyList;
    private final List railHints = new ArrayList();        // pairs inside the scrolling player list
    private static int railScroll, replyScroll;
    private int pendingRail = -1, pendingReply = -1;
    private long shownEnv = -1;

    public DfAdminWindow(bcs ud) {
        super(ud, null, "ADMIN_MENU", 276, null);
        sk = new DfAdminSkin(ud);
        AdminPrefs.load();
    }

    public boolean isAlive() {
        return alive;
    }

    // ---- eqn ---------------------------------------------------------------------------------------------------------

    protected egc jT() {
        int sw = this.Ud.iqK.getWidth(), sh = this.Ud.iqK.getHeight();
        width = Math.min(Math.min(1400, Math.max(1200, sw * 70 / 100)), sw - 16);
        height = Math.min(Math.min(900, Math.max(680, sh * 80 / 100)), sh - 32);
        SFSize size = new SFSize(width, height);
        SFPoint pos = this.Ud.e(new SFPoint(Math.max(0, (sw - width) / 2), Math.max(0, Math.min(40, sh - height))), size);
        win = new Win(pos, size);
        hints.clear();
        listHints.clear();
        railHints.clear();
        fields.clear();
        if (!helpSeen) {
            helpSeen = true;
            helpOpen = AdminPrefs.PLAYERS.isEmpty() && FieldMemory.recent().isEmpty();   // first time: the six things to know
        }
        buildTitleBar();
        SFSize client = win.bWC();
        clientW = client.W;
        clientH = client.H;
        root = new hfa(this.Ud, null, SFPoint.ZERO, client, sk.panelWindow);
        win.y(root);
        buildPlayers();
        buildCentre();
        buildReplies();
        bindKeys(win, true);
        bindKeys(root, true);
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
            rememberScroll();
            collect();
            win = null;
            root = null;
            content = null;
            replies = null;
            plist = null;
            replyList = null;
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

    /** close + open at the same place (rail / help / view changes) */
    private void rebuild() {
        if (win == null) return;
        collect();
        rememberScroll();
        lastScroll = -1;
        pendingScroll = -1;
        SFPoint keep = win.aFX();
        hA(false);
        hA(true);
        if (win != null) win.x(keep);
    }

    /**
     * The scrolling content panel. The game's hfa does two things that scroll the list by themselves: on init it gives the
     * keyboard focus to its first child, and every time the focus moves to one of its (direct) children (hfa.G on a mouse
     * press focuses the control under the pointer; eqi.aGt walks up the parents -> alc.i -> hfa.yr) it sets the card's
     * rectangle as the viewport's visible rectangle (ggb.l -> esa.k), which scrolls so the whole CARD is in view - for a
     * card taller than the viewport that is a jump to the card's top at the moment of the click. The admin list is only
     * scrolled by the wheel / scrollbar / our own restore, so neither is wanted here.
     */
    final class Panel extends hfa {
        Panel(SFSize size) {
            super(DfAdminWindow.this.Ud, null, SFPoint.ZERO, size, DfAdminWindow.this.sk.panelTransparent);
            bpq();                      // no focus grab of the first child when the (re)built list is initialised
        }

        protected void yr() {
            // focus moved inside the list: do not scroll the viewport to the focused card
        }
    }

    final class Win extends egc {
        Win(SFPoint pos, SFSize size) {
            super(DfAdminWindow.this.Ud, (String) null, pos, size, DfAdminWindow.this.sk.windowFrame);
        }

        /** hover: the hint of the control under the pointer (list hints only inside the visible part of the list) */
        /**
         * [admin tools] the mouse wheel scrolls the list UNDER THE POINTER. The game routes the wheel along the keyboard
         * focus (alc.ar -> the focused child), so before this the centre list only scrolled while it had the focus, and
         * an edit box in it (itself a viewport, bpb extends cvv) swallowed the wheel once clicked; the search box or the
         * command line having the focus meant no list scrolled at all.
         */
        protected boolean ar(int d) {
            try {
                SFPoint p = this.aFW();
                if (wheel(content, this, p, d) || wheel(plist, this, p, d) || wheel(replyList, this, p, d)) return true;
            } catch (Throwable t) {
                // fall back to the game's routing
            }
            return super.ar(d);
        }

        protected void cK() {
            try {
                hover();
            } catch (Throwable t) {
                DfAdminSafe.log("hover", t);
            }
        }

        private void hover() {
            SFPoint p = this.aFW();
            List h = new ArrayList(hints);
            if (inContent(this, p)) h.addAll(0, listHints);
            if (inView(plist, this, p)) h.addAll(0, railHints);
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
                    while (l.size() < 2) l.add(new az(((bcs) this.fvt).dED, " "));      // the tooltip reads a title and a body line
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    boolean inContent(eqi w, SFPoint p) {
        return inView(content, w, p);
    }

    static boolean inView(cvv v, eqi w, SFPoint p) {
        if (v == null) return false;
        try {
            return v.isInitialized() && v.contains(v.b(w, p));
        } catch (Throwable t) {
            return false;
        }
    }

    static final int WHEEL_PX = 64;

    /** scroll v by d wheel notches (d > 0 = up) when p is over it; esa.g clamps to the panel */
    static boolean wheel(cvv v, eqi w, SFPoint p, int d) {
        if (d == 0 || !inView(v, w, p)) return false;
        esa ap = (esa) v.akR().bPe();
        ap.g(SFDimension.VERTICAL, Math.max(0, ap.i(SFDimension.VERTICAL) - d * WHEEL_PX));
        return true;
    }

    static int offset(cvv v) {
        if (v == null) return -1;
        try {
            if (v.isInitialized()) return ((esa) v.akR().bPe()).i(SFDimension.VERTICAL);
        } catch (Throwable t) {
            // no offset
        }
        return -1;
    }

    static void scrollTo(cvv v, int y) {
        try {
            if (v != null && v.isInitialized() && y > 0) ((esa) v.akR().bPe()).g(SFDimension.VERTICAL, y);
        } catch (Throwable t) {
            // stays at the top
        }
    }

    // ---- small factories ---------------------------------------------------------------------------------------------

    int tw(String t, int px, int weight) {
        return t == null || t.length() == 0 ? 0 : this.Ud.b(DfAdminSkin.font(px, weight), t).W;
    }

    /** a button's width for its text: the text in the skin's 14 px bold + 2 x 16 px padding, at least min */
    int bw(String t, int min) {
        return Math.max(min, tw(t, 14, 700) + 32);
    }

    String fit(String t, int w, int px, int weight) {
        if (tw(t, px, weight) <= w) return t;
        String s = t;
        while (s.length() > 1 && tw(s + "...", px, weight) > w) s = s.substring(0, s.length() - 1);
        return s + "...";
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new Txt(this.Ud, new SFPoint(x, y), new SFSize(w, h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    /** a one-line text cut to its width with "..." (the full text as its hint) */
    private dck line(alc parent, int x, int y, int w, int h, int px, int weight, evp style, String text, List hintList) {
        String f = fit(text, w - 2, px, weight);
        dck l = label(parent, x, y, w, h, style, f);
        if (!f.equals(text) && hintList != null) {
            hintList.add(l);
            hintList.add(new String[]{text});
        }
        return l;
    }

    /** word-wrapped text measured with the game's font: returns the height used */
    private int wrap(alc parent, int x, int y, int w, int px, int weight, evp style, String text) {
        List lines = wrapLines(text, w, px, weight);
        int lh = px + 6;
        for (int i = 0; i < lines.size(); i++) label(parent, x, y + i * lh, w, lh, style, (String) lines.get(i));
        return lines.size() * lh;
    }

    List wrapLines(String text, int w, int px, int weight) {
        List out = new ArrayList();
        String[] words = (text == null ? "" : text).split(" ");
        String cur = "";
        for (int i = 0; i < words.length; i++) {
            String cand = cur.length() == 0 ? words[i] : cur + " " + words[i];
            if (cur.length() > 0 && tw(cand, px, weight) > w) {
                out.add(cur);
                cur = words[i];
            } else {
                cur = cand;
            }
            while (tw(cur, px, weight) > w && cur.length() > 1) {        // one very long word (a GUID, a path)
                int k = cur.length() - 1;
                while (k > 1 && tw(cur.substring(0, k), px, weight) > w) k--;
                out.add(cur.substring(0, k));
                cur = cur.substring(k);
            }
        }
        if (cur.length() > 0 || out.isEmpty()) out.add(cur);
        return out;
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

    private bpb edit(alc parent, int x, int y, int w, alj style, String text, kii enter) {
        bpb e = new bpb(this.Ud, null, new SFPoint(x, y), new SFSize(w, FIELD_H), style, 400);
        e.Uy().iJ(text == null ? "" : text);
        if (enter != null) e.bTL().a(true, enter, KEY_ENTER, SFKeyModifier.SetOfNone);
        bindKeys(e, true);
        parent.c(e);
        return e;
    }

    private ids card(alc parent, int x, int y, int w, int h, boolean hi) {
        ids c = new ids(this.Ud, null, new SFPoint(x, y), new SFSize(w, h), sk.flatCard);
        c.c(new kkb(this.Ud, null, SFPoint.ZERO, new SFSize(w, h), hi ? sk.cardHiBorder : sk.cardBorder));
        parent.c(c);
        return c;
    }

    private void hint(List to, eqi c, String[] lines) {
        to.add(c);
        to.add(lines);
    }

    static String text(bpb e) {
        if (e == null) return "";
        try {
            String s = e.Uy().Dq();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** a click-through label */
    static final class Txt extends dck {
        Txt(bcs ud, SFPoint pos, SFSize size, evp style, String text) {
            super(ud, null, pos, size, style, text);
        }

        protected boolean e(int x, int y) {
            return false;
        }
    }

    // ---- fields (values survive rebuilds and reopenings) ---------------------------------------------------------------

    String val(String key, String def) {
        bpb e = (bpb) fields.get(key);
        if (e != null) return text(e);
        Object v = VALS.get(key);
        return v != null ? (String) v : def;
    }

    void set(String key, String value) {
        VALS.put(key, value);
        bpb e = (bpb) fields.get(key);
        if (e != null) e.Uy().iJ(value);
    }

    void collect() {
        for (java.util.Iterator it = fields.entrySet().iterator(); it.hasNext();) {
            Map.Entry en = (Map.Entry) it.next();
            VALS.put(en.getKey(), text((bpb) en.getValue()));
        }
        if (searchEdit != null) search = text(searchEdit);
        if (cmdEdit != null) cmdLine = text(cmdEdit);
    }

    // ---- chrome ------------------------------------------------------------------------------------------------------

    private void buildTitleBar() {
        int barH = DfAdminSkinData.TITLE_BAR_H, e = DfAdminSkinData.WINDOW_EDGE;
        label(win, e + G, 0, 90, barH, sk.title, "Admin");
        String lvl = Tiers.name(myTier());
        dck lv = label(win, e + G + 90, 0, 220, barH, sk.small, "you are " + lvl);
        hint(hints, lv, new String[]{"You are " + lvl, Tiers.WHAT[myTier()], "Buttons above your tier are greyed with the tier they need."});
        int sw = Math.min(420, width / 3), sx = (width - sw) / 2;
        att mag = new att(this.Ud, null, new SFPoint(sx - 30, (barH - 24) / 2), null, sk.iconSearch.qw(0));
        win.c(mag);
        searchEdit = edit(win, sx, (barH - FIELD_H) / 2, sw, sk.editBar, search, new EnterAct("search", ""));
        hint(hints, searchEdit, new String[]{"Search", "Type and press Enter: matching task cards and chat commands.", "Ctrl+F jumps here."});
        jat close = icon(win, width - e - G - 24, (barH - 24) / 2, sk.iconClose, new Act("close", ""));
        hint(hints, close, new String[]{"Close", "Esc or /admin closes it too."});
        int hw = bw("? How it works", 140);
        bua help = button(win, width - e - G - 24 - G - hw, (barH - 28) / 2, hw, 28, helpOpen ? sk.btnPrimaryCard : sk.btnSecondaryCard, "? How it works", new Act("help", ""));
        hint(hints, help, new String[]{"How it works", "The six things to know about this window."});
    }

    static final int ROW_H = 34;

    /** the left column: the player list (Me first), Find / Add, then the pages */
    private void buildPlayers() {
        ids rail = new ids(this.Ud, null, SFPoint.ZERO, new SFSize(RAIL_W, clientH), sk.flatRail);
        root.c(rail);
        int y = G * 2;
        label(rail, G * 2, y, RAIL_W - G * 4, 24, sk.subheading, "Players");
        y += 28;
        int iw = RAIL_W - G * 4;
        bpb q = edit(rail, G * 2, y, iw, sk.editCard, val("pl.q", ""), new EnterAct("find_players", ""));
        fields.put("pl.q", q);
        hint(hints, q, new String[]{"Find or add a player", "Find: online players whose name contains the text.", "Add: puts the full name you typed on the list."});
        y += FIELD_H + 6;
        int fw = (iw - G) / 2;
        bua find = button(rail, G * 2, y, fw, 28, sk.btnSecondaryCard, "Find", new Act("find_players", ""));
        bua add = button(rail, G * 2 + fw + G, y, iw - fw - G, 28, sk.btnSecondaryCard, "Add", new Act("add_player", ""));
        hint(hints, find, new String[]{"Find", "Asks the server for up to 10 online players whose name contains the text."});
        hint(hints, add, new String[]{"Add", "Adds the name exactly as typed (First Last) and selects it."});
        y += 28 + G;
        int navTop = clientH - G * 2 - Tasks.VIEWS.length * (NAV_H - 8 + 4);
        // Me, then the remembered / found players
        List rows = new ArrayList();
        rows.add(new String[]{"", String.valueOf(myTier())});
        for (int i = 0; i < AdminPrefs.PLAYERS.size(); i++) rows.add(AdminPrefs.PLAYERS.get(i));
        // [admin tools] every row; when they do not fit above the pages they go into a scrolling list (before: cut off)
        int avail = navTop - G - y;
        boolean scroll = rows.size() * (ROW_H + 2) > avail;
        alc host = rail;
        List rh = hints;
        int rx = G, rw = RAIL_W - G * 2, ry = y;
        hfa panel = null;
        if (scroll) {
            int vh = Math.max(ROW_H + 18, avail);
            panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(RAIL_W - 4 - VP_CHROME, 10), sk.panelTransparent);
            host = panel;
            rh = railHints;
            rx = 2;
            rw = RAIL_W - 4 - VP_CHROME - 4;
            ry = 2;
            avail = vh;
        }
        for (int i = 0; i < rows.size(); i++) {
            String[] pl = (String[]) rows.get(i);
            boolean me = pl[0].length() == 0;
            boolean on = me ? selected.length() == 0 : pl[0].equalsIgnoreCase(selected);
            bua b = button(host, rx, ry, rw, ROW_H, on ? sk.btnNavActive : sk.btnNav, "", new Act("select", pl[0]));
            String tier = pl[1].length() == 0 ? "" : Tiers.name(Integer.parseInt(pl[1]));
            int tw0 = tier.length() == 0 ? 0 : tw(tier, 12, 600) + 6;
            String name = me ? "Me" : pl[0];
            label(host, rx + 12, ry, rw - 24 - tw0, ROW_H, on ? sk.navActiveText : sk.navText, fit(name, rw - 28 - tw0, 15, 700));
            if (tw0 > 0) label(host, rx + rw - 10 - tw0, ry, tw0, ROW_H, DfAdminSkin.text(12, 600, DfUiTheme.TEXT_DIM, false), tier);
            hint(rh, b, me ? new String[]{"Me", "The actions apply to yourself."}
                    : new String[]{pl[0], tier.length() == 0 ? "Click to select; the actions apply to this player." : tier + ". Click to select."});
            ry += ROW_H + 2;
        }
        if (scroll) {
            panel.aJ(RAIL_W - 4 - VP_CHROME, ry + 2);
            plist = new cvv(this.Ud, null, new SFPoint(2, y), new SFSize(RAIL_W - 4, avail), sk.viewport);
            plist.akR().bPe().a(panel);
            rail.c(plist);
            pendingRail = Math.max(0, Math.min(railScroll, ry + 2 - avail + 16));
            y += avail;
        } else {
            plist = null;
            y = ry;
        }
        if (rows.size() == 1) {
            y += 4;
            wrap(rail, G * 2, y, RAIL_W - G * 4, 12, 400, sk.small, "Find online players, or type a name and press Add.");
        }
        // pages
        int ny = navTop;
        for (int i = 0; i < Tasks.VIEWS.length; i++) {
            String[] v = Tasks.VIEWS[i];
            boolean on = v[0].equals(view);
            bua b = button(rail, G, ny, RAIL_W - G * 2, NAV_H - 8, on ? sk.btnNavActive : sk.btnNav, "", new Act("view", v[0]));
            label(rail, G + 12, ny, RAIL_W - G * 2 - 20, NAV_H - 8, on ? sk.navActiveText : sk.navText, fit(v[1], RAIL_W - G * 2 - 24, 15, 700));
            hint(hints, b, new String[]{v[1], v[0].equals("all") ? CommandTable.all().size() + " chat commands" : v[2]});
            ny += NAV_H - 8 + 4;
        }
    }

    int myTier() {
        try {
            if (hip.bqA()) return Tiers.ADMIN;
            if (hip.acL == null) return Tiers.ADMIN;          // not known yet: the server still gates every command
            return Tiers.of(hip.acL.ordinal());
        } catch (Throwable t) {
            return Tiers.ADMIN;
        }
    }

    private void buildCentre() {
        cx = RAIL_W + G * 2;
        cw = clientW - cx - G * 2 - REPLY_W - G * 2;
        int y = G * 2;
        String title = view.equals("search") ? "Search: " + search : view.equals("actions") ? "Player actions" : Tasks.viewTitle(view);
        line(root, cx, y, cw, 30, 20, 700, sk.heading, title, hints);
        String sub = subtitle();
        line(root, cx, y + 30, cw, 20, 12, 400, sk.small, sub, hints);
        cy0 = y + 58;
        int cmdTop = clientH - G * 2 - FIELD_H;
        ch = cmdTop - G * 2 - cy0;
        // the command line for anything typed by hand
        label(root, cx, cmdTop, 20, FIELD_H, sk.subheading, "/");
        int sendW = bw("Send", 88);
        cmdEdit = edit(root, cx + 20, cmdTop, cw - 20 - G - sendW, sk.editWin, cmdLine, new EnterAct("send", ""));
        hint(hints, cmdEdit, new String[]{"Command line", "Any chat command, as you would type it after the slash.", "Enter or Send sends it; Copy on a command puts it here."});
        bua send = button(root, cx + cw - sendW, cmdTop, sendW, FIELD_H, sk.btnPrimaryWin, "Send", new Act("send", ""));
        hint(hints, send, new String[]{"Send", "Sends the command line through the chat, as if typed."});
        fillContent();
    }

    String subtitle() {
        if (view.equals("actions")) return selected.length() == 0 ? "Selected: you (Me)" : "Selected: " + selected;
        if (view.equals("all")) return "Every chat command of this client, in groups. Click one to fill in its fields.";
        if (view.equals("search")) return "Task cards and chat commands that match";
        if (view.equals("explore")) return "Your own client only (visual testing) - GM and Admin characters";
        return Tasks.forView(view).size() + " tasks";
    }

    // ---- the scrolling centre -----------------------------------------------------------------------------------------

    void rememberScroll() {
        int s = scrollNow();
        if (s >= 0) SCROLL.put(view, new Integer(s));
        int r = offset(plist);
        if (r >= 0) railScroll = r;
        int q = offset(replyList);
        if (q >= 0) replyScroll = q;
    }

    int scrollNow() {
        cvv v = content;
        if (v == null) return -1;
        try {
            if (v.isInitialized()) return ((esa) v.akR().bPe()).i(SFDimension.VERTICAL);
        } catch (Throwable t) {
            // no offset
        }
        return -1;
    }

    /** (re)build the content panel in place; the scroll position is kept */
    void fillContent() {
        shownEnv = DfAdminEnv.version;
        int keep = scrollNow();
        if (keep < 0 && pendingScroll >= 0) keep = pendingScroll;   // new content not laid out yet: keep the wanted offset
        if (keep < 0 && lastScroll >= 0) keep = lastScroll;
        if (keep < 0) {
            Integer s = (Integer) SCROLL.get(view);
            keep = s == null ? 0 : s.intValue();
        }
        if (content != null) {
            collect();
            try {
                content.remove();
            } catch (Throwable t) {
                // gone
            }
            content = null;
        }
        fields.remove("dummy");
        listHints.clear();
        int pw = cw - VP_CHROME;
        hfa panel = new Panel(new SFSize(pw, 10));
        int y;
        try {
            y = buildView(panel, pw);
        } catch (Throwable t) {
            dkh.c(4, "AdminMenu", "view " + view + ": " + t);
            y = G + wrap(panel, G, G, pw - G * 2, 13, 600, sk.errText, "Could not build this view: " + t);
        }
        int h = Math.max(y + G, ch - 16);
        panel.aJ(pw, h);
        content = new cvv(this.Ud, null, new SFPoint(cx, cy0), new SFSize(cw, ch), sk.viewport);
        content.akR().bPe().a(panel);
        root.c(content);
        pendingScroll = Math.max(0, Math.min(keep, h - ch + 16));
    }

    void refillSoon() {
        refillPending = true;
    }

    int buildView(hfa p, int pw) {
        int y = G;
        if (helpOpen) y = helpCard(p, pw, y) + G;
        if (view.equals("actions")) return actionsPage(p, pw, y);
        if (view.equals("explore")) return explorePage(p, pw, y);
        if (view.equals("all")) return allCommands(p, pw, y, null);
        if (view.equals("search")) {
            List found = new ArrayList();
            for (int i = 0; i < Tasks.TASKS.length; i++) if (Tasks.matches(Tasks.TASKS[i], search)) found.add(Tasks.TASKS[i]);
            for (int i = 0; i < found.size(); i++) y = taskCard(p, pw, y, (String[]) found.get(i)) + G;
            y = allCommands(p, pw, y + (found.isEmpty() ? 0 : G), search);
            return y;
        }
        List tasks = Tasks.forView(view);
        for (int i = 0; i < tasks.size(); i++) y = taskCard(p, pw, y, (String[]) tasks.get(i)) + G;
        return y;
    }

    // ---- Player actions ------------------------------------------------------------------------------------------------

    /** the six groups for the selected player in two columns (each card goes into the shorter column) */
    int actionsPage(hfa p, int pw, int y0) {
        boolean me = selected.length() == 0;
        int colW = (pw - 8 - G) / 2;
        int[] col = {y0, y0};
        for (int g = 0; g < Actions.GROUPS.length; g++) {
            String grp = Actions.GROUPS[g];
            List acts = Actions.inGroup(grp, me);
            boolean giveNote = grp.equals("Give") && !me;
            if (acts.isEmpty() && !giveNote) continue;
            int c = col[0] <= col[1] ? 0 : 1;
            int h = groupCard(p, 4 + c * (colW + G), col[c], colW, grp, acts, me);
            col[c] += h + G;
        }
        return Math.max(col[0], col[1]);
    }

    int groupCard(hfa p, int x, int y, int w, String grp, List acts, boolean me) {
        ids c = card(p, x, y, w, 10, false);
        Form f = new Form(c, "grp:" + grp, w, PAD);
        label(c, PAD, f.y, w - PAD * 2, 24, sk.subheading, grp);
        f.y += 30;
        int t = myTier();
        String who = me ? "you" : selected;
        if (grp.equals("Teleport")) {
            List spots = new ArrayList(AdminPrefs.SPOTS);
            for (int i = 0; i < acts.size(); i++) {
                String[] a = (String[]) acts.get(i);
                if (a[0].equals("tp_send") || a[0].equals("tp_spot")) {
                    if (spots.isEmpty()) {
                        f.note((a[0].equals("tp_send") ? "Send to a saved spot" : "Saved spots") + ": none yet - World & places > Where am I > Save.", sk.small);
                        continue;
                    }
                    f.note(a[0].equals("tp_send") ? "Send " + who + " to:" : "Go to:", sk.small);
                    String[][] bs = new String[Math.min(6, spots.size())][];
                    for (int k = 0; k < bs.length; k++) bs[k] = new String[]{"pa:" + a[0], String.valueOf(k), fit(((String[]) spots.get(k))[0], 200, 14, 700), a[6]};
                    actionButtons(f, bs, Actions.tier(a, me), t, false);
                } else {
                    actionButtons(f, new String[][]{{"pa:" + a[0], "", a[2], a[6]}}, Actions.tier(a, me), t, true);
                }
            }
        } else if (grp.equals("Give")) {
            if (!me) {
                f.note("The game can only create items in your own backpack. Select Me to give, then trade them over.", sk.small);
            } else {
                String[] gi = Actions.byId("give_item");
                boolean ok = t >= Actions.tier(gi, true);
                if (ok) picker(f, "give", "item", "r_Items", true, true, "Search items", "e.g. sword, arrow, potion");
                if (ok) f.field("give.qty", "How many", 100, "1", new String[]{"How many", "1 .. " + TaskLines.MAX_QTY + " (each one is its own item)."});
                String sel = val("give.item", "");
                int n = sel.length() == 0 || !ok ? 0 : DfAdminResources.leafCount(sel);
                if (n > 0) {
                    f.note(sel + " is a CATEGORY of " + n + " items: it makes every one of them. Pick a single item unless that is what you want.", sk.warnText);
                    actionButtons(f, new String[][]{{"give_cat", "", "Give all " + n, "Every item of the category."}}, Actions.tier(gi, true), t, true);
                } else {
                    actionButtons(f, new String[][]{{"pa:give_item", "", sel.length() == 0 ? "Give item" : "Give " + fit(sel, 200, 14, 700), gi[6]}}, Actions.tier(gi, true), t, true);
                }
                String[] gg = Actions.byId("give_gold");
                f.row();
                if (t >= Actions.tier(gg, true)) f.field("gold.n", "Gold", 120, "1000", new String[]{"Gold", "Coins into your backpack."});
                actionButtons(f, new String[][]{{"pa:give_gold", "", "Give gold", gg[6]}}, Actions.tier(gg, true), t, true);
            }
        } else if (grp.equals("Stats")) {
            String[] av = Actions.byId("attr_value");
            if (t >= Actions.tier(av, me)) f.field("attr.value", "Attribute value", 120, "100", new String[]{"Attribute value", "All seven attributes to this (each clamped to its own range)."});
            for (int i = 0; i < acts.size(); i++) {
                String[] a = (String[]) acts.get(i);
                if (a[0].equals("skill_one")) {
                    if (t >= Actions.tier(a, me)) {
                        picker(f, "skill", "skill", null, true, false, "Search skills", "e.g. fireball, archery");
                        f.field("skill.level", "Level", 100, "100", new String[]{"Level", "0 .. 100"});
                    }
                }
                actionButtons(f, new String[][]{{"pa:" + a[0], "", a[2], a[6]}}, Actions.tier(a, me), t, true);
            }
        } else if (grp.equals("State")) {
            boolean kick = false;
            List bs = new ArrayList();
            for (int i = 0; i < acts.size(); i++) {
                String[] a = (String[]) acts.get(i);
                if (a[0].equals("kick") || a[0].equals("ban")) kick = true;
            }
            if (kick && t >= Tiers.GM) {
                f.field("kick.reason", "Reason (they see it)", Math.min(240, f.inner()), "", null);
                f.field("kick.time", "Ban length", 100, "1d", new String[]{"Ban length", "e.g. 30m, 12h, 7d."});
            }
            for (int i = 0; i < acts.size(); i++) {
                String[] a = (String[]) acts.get(i);
                actionButtons(f, new String[][]{{"pa:" + a[0], "", a[2], a[6]}}, Actions.tier(a, me), t, false);
            }
            f.row();
        } else if (grp.equals("Access")) {
            String[] a = (String[]) acts.get(0);
            f.note("Tier of " + who + " (from their next login):", sk.small);
            String[][] bs = new String[Tiers.NAMES.length][];
            for (int k = 0; k < Tiers.NAMES.length; k++) {
                int tt = Tiers.NAMES.length - 1 - k;                       // Admin, GM, Support, Player
                bs[k] = new String[]{"tier", String.valueOf(tt), Tiers.NAMES[tt], Tiers.WHAT[tt]};
            }
            actionButtons(f, bs, Actions.tier(a, me), t, false);
        } else {
            for (int i = 0; i < acts.size(); i++) {
                String[] a = (String[]) acts.get(i);
                actionButtons(f, new String[][]{{"pa:" + a[0], "", a[2], a[6]}}, Actions.tier(a, me), t, false);
            }
        }
        f.row();
        if (!f.locks.isEmpty()) {
            StringBuilder sb = new StringBuilder("Greyed: ");
            for (int i = 0; i < f.locks.size(); i++) sb.append(i > 0 ? ", " : "").append(f.locks.get(i));
            f.note(sb.toString(), DfAdminSkin.text(12, 600, DfUiTheme.TEXT_MUTED, false));
        }
        int h = f.y + PAD - G;
        resize(c, w, h);
        return h;
    }

    /** buttons that flow in the card; locked (tier) ones are greyed with "GM and above"; destructive ones arm first */
    void actionButtons(Form f, String[][] bs, int need, int have, boolean newRow) {
        if (newRow) f.row();
        boolean ok = have >= need;
        for (int i = 0; i < bs.length; i++) {
            String act = bs[i][0], arg = bs[i][1], lab = bs[i][2];
            String id = act.startsWith("pa:") ? act.substring(3) : act;
            boolean danger = TaskLines.destructive(id);
            boolean isArmed = danger && (act + "|" + arg).equals(armed) && System.currentTimeMillis() - armedAt < ARM_MS;
            String t = isArmed ? "Click again to confirm" : lab;
            int bwid = Math.min(f.inner(), bw(t, 96));
            t = fit(t, bwid - 32, 14, 700);                         // [admin tools] never wider than its button (full text in the hint)
            if (f.x + bwid > f.w - PAD && f.x > PAD) f.row();
            if (f.rowH == 0) f.rowH = BTN_H;
            duq style = !ok ? sk.btnSecondaryCard : isArmed ? sk.btnDangerCard : danger ? sk.btnSecondaryCard : sk.btnPrimaryCard;
            bua b = button(f.c, f.x, f.y, bwid, BTN_H, style, t, new Act(act, arg));
            if (!ok) b.pv(true);
            String tip = bs[i].length > 3 ? bs[i][3] : "";
            hint(listHints, b, new String[]{lab, tip, !ok ? Tiers.lock(need) + "." : danger ? "Changes things for good: click twice." : ""});
            f.x += bwid + G;
        }
        if (!ok && !f.locks.contains(Tiers.lock(need))) f.locks.add(Tiers.lock(need));
    }

    void resize(ids c, int w, int h) {
        c.e(new SFSize(w, h));
        List kids = new ArrayList(c.yk());
        for (int i = 0; i < kids.size(); i++) if (kids.get(i) instanceof kkb) ((kkb) kids.get(i)).e(new SFSize(w, h));
    }

    // ---- Explore (admin tools 2026-10-27): fly, speed, time of day, weather -> DfAdminEnv's control file ------------------

    static final int STEP_H = 22;
    static final String[][] HOUR_PRESETS = {{"Dawn", "6"}, {"Noon", "12"}, {"Dusk", "19"}, {"Midnight", "0"}};

    int explorePage(hfa p, int pw, int y) {
        boolean ok = DfAdminEnv.allowed();
        int w = pw - 8;
        String why = ok ? "" : levelKnown() ? "Your character is " + Tiers.name(myTier()) + ": these controls work for GM and Admin characters only."
                : "Your access level is not known yet - enter the world first.";
        // movement
        Form f = exploreCard(p, w, y, "Movement", why);
        f.note("Fly is " + (DfAdminEnv.fly ? "ON" : "off") + ". The key " + DfAdminEnv.keyLabel()
                + " toggles it anywhere (Options > Input: Admin Fly Toggle). Land = fly off, you drop to the ground (no fall damage for staff).", sk.small);
        choiceRow(f, new String[][]{{"fly|1", "Fly on"}, {"fly|0", "Fly off"}, {"land|", "Land"}},
                DfAdminEnv.fly ? "fly|1" : "fly|0", ok, new String[]{"Fly", "Free flight on your client (the engine side moves you); speed below."});
        valueRow(f, "Speed", DfAdminEnv.speed + "x");
        String[] tips = new String[10];
        for (int i = 0; i < 10; i++) tips[i] = (i + 1) + "x";
        steps(f, 10, DfAdminEnv.speed - 1, "speed|", 1, 1f, tips, ok);
        scale(f, 10, new int[]{0, 9}, new String[]{"1x", "10x"});
        choiceRow(f, new String[][]{{"speed|1", "1x"}, {"speed|2", "2x"}, {"speed|4", "4x"}, {"speed|8", "8x"}}, "speed|" + DfAdminEnv.speed, ok,
                new String[]{"Speed", "Movement speed multiplier (walking, running and flying)."});
        y += finish(f, w) + G;
        // time of day
        f = exploreCard(p, w, y, "Time of day", why);
        valueRow(f, "Time", DfAdminEnv.hourText(DfAdminEnv.hour));
        String[] ht = new String[24];
        for (int i = 0; i < 24; i++) ht[i] = DfAdminEnv.hourText(i);
        steps(f, 24, DfAdminEnv.hour < 0f ? -1 : (int) Math.floor(DfAdminEnv.hour), "hour|", 0, 1f, ht, ok);
        scale(f, 24, new int[]{0, 6, 12, 18, 23}, new String[]{"0:00", "6:00", "12:00", "18:00", "23:00"});
        String hsel = DfAdminEnv.hour < 0f ? "hour|off" : "hour|" + DfAdminEnv.fmt(DfAdminEnv.hour);
        String[][] hp = new String[HOUR_PRESETS.length + 3][];
        for (int i = 0; i < HOUR_PRESETS.length; i++) hp[i] = new String[]{"hour|" + HOUR_PRESETS[i][1], HOUR_PRESETS[i][0]};
        hp[HOUR_PRESETS.length] = new String[]{"hourd|-0.5", "- 30 min"};
        hp[HOUR_PRESETS.length + 1] = new String[]{"hourd|0.5", "+ 30 min"};
        hp[HOUR_PRESETS.length + 2] = new String[]{"hour|off", "Real"};
        choiceRow(f, hp, hsel, ok, new String[]{"Time of day", "Only your client's sky and light; Real = the server's time again."});
        y += finish(f, w) + G;
        // weather
        f = exploreCard(p, w, y, "Weather", why);
        String wsel = "weather|" + DfAdminEnv.weather;
        String[][] wb = new String[DfAdminEnv.WEATHERS.length + 1][];
        for (int i = 0; i < DfAdminEnv.WEATHERS.length; i++) wb[i] = new String[]{"weather|" + DfAdminEnv.WEATHERS[i], DfAdminEnv.WEATHER_NAMES[i]};
        wb[DfAdminEnv.WEATHERS.length] = new String[]{"weather|off", "Real"};
        choiceRow(f, wb, wsel, ok, new String[]{"Weather", "Only your client; Real = the server's weather again."});
        valueRow(f, "Intensity", Math.round(DfAdminEnv.intensity * 100f) + "%");
        String[] it = new String[11];
        for (int i = 0; i <= 10; i++) it[i] = (i * 10) + "%";
        steps(f, 11, Math.round(DfAdminEnv.intensity * 10f), "inten|", 0, 0.1f, it, ok);
        scale(f, 11, new int[]{0, 5, 10}, new String[]{"0%", "50%", "100%"});
        y += finish(f, w) + G;
        // quick GM tools (these go to the server, as chat commands)
        f = exploreCard(p, w, y, "GM quick tools", "");
        float[] me = myPos();
        String pos = me == null ? "" : TaskLines.pos(me[0], me[1], me[2]);
        f.note(me == null ? "Your position is not known yet." : "You are at " + pos, sk.bodyDim);
        f.buttons(new String[][]{{"cmd", "gm_godmode true", "God mode on"}, {"cmd", "gm_godmode false", "God mode off"},
            {"cmd", "gm_invisibility true", "Invisible"}, {"cmd", "gm_invisibility false", "Visible"}});
        f.buttons(new String[][]{{"cmd", ServerCommands.line(ServerCommands.BADGE, "off"), "Hide my badge", "The staff shield badge over your head: hidden from everyone, kept after relog."},
            {"cmd", ServerCommands.line(ServerCommands.BADGE, "on"), "Show my badge", "Shows your staff badge again."},
            {"cmd", ServerCommands.line(ServerCommands.BADGE, ""), "Badge state?", "The server answers whether your badge is shown or hidden."}});
        f.buttons(new String[][]{{"cmd", "gm_jump 50", "Jump ahead 50 m", "gm_jump: forward along your view (max 1000 m)."},
            {"cmd", "gm_jump 250", "Jump ahead 250 m", "gm_jump: forward along your view (max 1000 m)."},
            {"cmd", "gm_jump 1000", "Jump ahead 1000 m", "gm_jump: forward along your view (max 1000 m)."},
            {"copy_pos", pos, "Copy position", "Puts [x, y, z] on the clipboard and a teleport line in the command line."}});
        y += finish(f, w) + G;
        // where the values go
        f = exploreCard(p, w, y, "Control file", "");
        f.note(DfAdminEnv.path() + "   (seq " + DfAdminEnv.seq + ")", sk.small);
        if (DfAdminEnv.lastError.length() > 0) f.note(DfAdminEnv.lastError, sk.warnText);
        f.note("hour=" + (DfAdminEnv.hour < 0f ? "off" : DfAdminEnv.fmt(DfAdminEnv.hour)) + "  weather=" + DfAdminEnv.weather + "  intensity="
                + DfAdminEnv.fmt(DfAdminEnv.intensity) + "  fly=" + (DfAdminEnv.fly ? 1 : 0) + "  speed=" + DfAdminEnv.speed, sk.bodyDim);
        y += finish(f, w);
        return y;
    }

    boolean levelKnown() {
        try {
            return hip.bqA() || hip.acL != null;
        } catch (Throwable t) {
            return false;
        }
    }

    Form exploreCard(hfa p, int w, int y, String title, String why) {
        ids c = card(p, 4, y, w, 10, false);
        Form f = new Form(c, "explore." + title, w, PAD);
        line(c, PAD, f.y, f.inner(), 24, 16, 700, sk.subheading, title, listHints);
        f.y += 30;
        if (why.length() > 0) f.note(why, DfAdminSkin.text(12, 600, DfUiTheme.TEXT_MUTED, false));
        return f;
    }

    int finish(Form f, int w) {
        f.row();
        int h = f.y + PAD - G;
        resize(f.c, w, h);
        return h;
    }

    /** "Speed   4x" */
    void valueRow(Form f, String name, String value) {
        f.row();
        int nw = tw(name, 13, 600) + 12;
        label(f.c, PAD, f.y, nw, 22, sk.label, name);
        label(f.c, PAD + nw, f.y, f.inner() - nw, 22, sk.accentText, fit(value, f.inner() - nw - 2, 14, 700));
        f.y += 24;
    }

    /** a row of buttons; the one whose action equals sel is filled; flows onto more rows when the card is narrow */
    void choiceRow(Form f, String[][] bs, String sel, boolean ok, String[] tip) {
        f.row();
        int bx = PAD;
        for (int i = 0; i < bs.length; i++) {
            String t = bs[i][1];
            int bwid = Math.min(f.inner(), bw(t, 72));
            if (bx + bwid > f.w - PAD && bx > PAD) {
                f.y += BTN_H + G;
                bx = PAD;
            }
            boolean on = bs[i][0].equals(sel);
            bua b = button(f.c, bx, f.y, bwid, BTN_H, on && ok ? sk.btnPrimaryCard : sk.btnSecondaryCard, fit(t, bwid - 32, 14, 700), new Act("env", bs[i][0]));
            if (!ok) b.pv(true);
            hint(listHints, b, new String[]{t, tip[1], ok ? "" : "GM and Admin characters only."});
            bx += bwid + G;
        }
        f.y += BTN_H + G;
    }

    /** a step slider: n thin buttons; 0..on filled; a click sets base + i * step (the hint names the value) */
    void steps(Form f, int n, int on, String act, int base, float step, String[] tips, boolean ok) {
        f.row();
        int gap = 2;
        for (int i = 0; i < n; i++) {
            int x0 = PAD + i * (f.inner() + gap) / n, sw = PAD + (i + 1) * (f.inner() + gap) / n - gap - x0;   // the row fills the card exactly
            float v = base + i * step;
            String arg = act + (step == 1f ? String.valueOf((int) v) : DfAdminEnv.fmt(v));
            bua b = button(f.c, x0, f.y, sw, STEP_H, i <= on && ok ? sk.btnPrimaryCard : sk.btnSecondaryCard, "", new Act("env", arg));
            if (!ok) b.pv(true);
            hint(listHints, b, new String[]{tips[i], "Click to set."});
        }
        f.y += STEP_H + 2;
    }

    /** the tick labels under a step slider (index -> text, centred under its step, kept inside the card) */
    void scale(Form f, int n, int[] at, String[] text) {
        int gap = 2;
        evp st = DfAdminSkin.text(11, 400, DfUiTheme.TEXT_DIM, false);
        for (int i = 0; i < at.length; i++) {
            int lw = tw(text[i], 11, 400) + 4;
            int x0 = PAD + at[i] * (f.inner() + gap) / n, x1 = PAD + (at[i] + 1) * (f.inner() + gap) / n - gap;
            int x = (x0 + x1) / 2 - lw / 2;
            x = Math.max(PAD, Math.min(PAD + f.inner() - lw, x));
            label(f.c, x, f.y, lw, 16, st, text[i]);
        }
        f.y += 18 + G;
    }

    void envAction(String arg) {
        int k = arg.indexOf('|');
        String what = arg.substring(0, k), v = arg.substring(k + 1);
        if (!DfAdminEnv.allowed()) {
            say("Explore: GM and Admin characters only");
            return;
        }
        if (what.equals("fly")) DfAdminEnv.setFly(v.equals("1"));
        else if (what.equals("land")) {
            DfAdminEnv.setFly(false);
            say("landing: fly off");
        } else if (what.equals("speed")) DfAdminEnv.setSpeed(Integer.parseInt(v));
        else if (what.equals("hour")) DfAdminEnv.setHour(v.equals("off") ? -1f : Float.parseFloat(v));
        else if (what.equals("hourd")) {
            float h = DfAdminEnv.hour < 0f ? 12f : DfAdminEnv.hour;
            h += Float.parseFloat(v);
            if (h < 0f) h += 24f;
            DfAdminEnv.setHour(h);
        } else if (what.equals("weather")) DfAdminEnv.setWeather(v);
        else if (what.equals("inten")) DfAdminEnv.setIntensity(Float.parseFloat(v));
        if (DfAdminEnv.lastError.length() > 0) say("admin_env.txt: " + DfAdminEnv.lastError);
    }

    // ---- task cards -----------------------------------------------------------------------------------------------------

    /** a card being built: fields flow left to right in rows; y is the cursor inside the card */
    final class Form {
        final ids c;
        final String id;
        final int w;
        int y, x, rowH;
        boolean allowed = true;
        String needs = "";
        final List locks = new ArrayList();      // tiers of greyed buttons, said once at the end of the card

        Form(ids c, String id, int w, int y) {
            this.c = c;
            this.id = id;
            this.w = w;
            this.y = y;
            this.x = PAD;
        }

        int inner() {
            return w - PAD * 2;
        }

        /** a labelled edit field of width fw in the current row */
        bpb field(String key, String label, int fw, String def, String[] tip) {
            if (x + fw > w - PAD && x > PAD) row();
            dck l = DfAdminWindow.this.label(c, x, y, fw, LABEL_H, sk.label, fit(label, fw, 13, 600));
            bpb e = edit(c, x, y + LABEL_H + 2, fw, sk.editCard, val(key, def), new EnterAct("task", id));
            fields.put(key, e);
            if (tip != null) {
                hint(listHints, e, tip);
                hint(listHints, l, tip);
            }
            x += fw + G * 2;
            rowH = Math.max(rowH, LABEL_H + 2 + FIELD_H);
            return e;
        }

        void row() {
            if (rowH > 0) y += rowH + G;
            x = PAD;
            rowH = 0;
        }

        /** a row of buttons sized to their text; destructive ones arm first; gated ones are greyed */
        void buttons(String[][] bs) {
            row();
            int bx = PAD;
            for (int i = 0; i < bs.length; i++) {
                String act = bs[i][0], arg = bs[i][1], label = bs[i][2];
                String key = act + "|" + arg;
                boolean danger = TaskLines.destructive(act);
                boolean isArmed = danger && key.equals(armed) && System.currentTimeMillis() - armedAt < ARM_MS;
                String t = isArmed ? "Click again to confirm" : label;
                int bwid = Math.min(inner(), bw(t, 96));
                t = fit(t, bwid - 32, 14, 700);                     // [admin tools] never wider than the card
                if (bx + bwid > w - PAD && bx > PAD) {
                    y += BTN_H + G;
                    bx = PAD;
                }
                duq style = !allowed ? sk.btnSecondaryCard : isArmed ? sk.btnDangerCard : i == 0 ? sk.btnPrimaryCard : sk.btnSecondaryCard;
                bua b = button(c, bx, y, bwid, BTN_H, style, t, new Act(act, arg));
                if (!allowed) b.pv(true);
                String[] tip = bs[i].length > 3 ? new String[]{label, bs[i][3], danger ? "Changes things for good: click twice." : ""}
                        : new String[]{label, danger ? "Changes things for good: click twice." : ""};
                hint(listHints, b, tip);
                bx += bwid + G;
            }
            y += BTN_H + G;
        }

        int note(String text, evp style) {
            row();
            int h = wrap(c, PAD, y, inner(), 12, 400, style, text);
            y += h + 4;
            return h;
        }
    }

    /** the game's own gate of a command (corrected alias ordinals: ADMIN 16 passes every gate) */
    boolean allowedWord(String word) {
        Command c = CommandTable.byWord(word);
        if (c == null) return true;              // not a registered command here: the game will say so
        try {
            if (hip.bqA()) return true;
            if (hip.acL == null) return true;
            return hip.acL.ordinal() >= c.levelOrdinal();
        } catch (Throwable t) {
            return true;
        }
    }

    /** the staff tier the game's own gate of a command corresponds to */
    static int cmdTier(Command c) {
        int o = c.levelOrdinal();
        return o == Integer.MAX_VALUE ? Tiers.ADMIN : Tiers.of(o);
    }

    String levelName() {
        try {
            if (hip.acL == null) return "(level not known yet)";
            return hip.acL.name() + (hip.bqA() ? " (standalone)" : "");
        } catch (Throwable t) {
            return "?";
        }
    }

    int taskCard(hfa p, int pw, int y, String[] t) {
        ids c = card(p, 4, y, pw - 8, 10, false);
        Form f = new Form(c, t[0], pw - 8, PAD);
        line(c, PAD, f.y, f.w - PAD * 2, 24, 16, 700, sk.subheading, t[2], listHints);
        f.y += 28;
        f.y += wrap(c, PAD, f.y, f.inner(), 12, 400, sk.small, t[3]) + G;
        if (myTier() < Tasks.tier(t)) {
            f.allowed = false;
            f.note(Tiers.lock(Tasks.tier(t)) + ".", DfAdminSkin.text(12, 600, DfUiTheme.TEXT_MUTED, false));
        }
        body(f, t[0]);
        f.row();
        int h = f.y + PAD - G;
        resize(c, pw - 8, h);
        return y + h;
    }

    /** the fields and buttons of one task card */
    void body(Form f, String id) {
        String[] who = {"Character name", "First Last, as the game shows it."};
        if (id.equals("here")) {
            float[] me = myPos();
            f.note(me == null ? "Your position is not known yet." : "You are at " + TaskLines.pos(me[0], me[1], me[2]), sk.bodyDim);
            f.field("spot.name", "Save as", 220, "", new String[]{"Save as", "A name for this spot (e.g. Goblin camp)."});
            f.buttons(new String[][]{{"save_spot", "", "Save this spot"}, {"copy", me == null ? "" : TaskLines.pos(me[0], me[1], me[2]), "Copy position"}});
        } else if (id.equals("spots")) {
            spots(f);
        } else if (id.equals("places")) {
            places(f);
        } else if (id.equals("monster_spots")) {
            monsterSpots(f);
        } else if (id.equals("exact")) {
            f.field("pos.x", "x", 100, "", null);
            f.field("pos.y", "y (height)", 100, "", null);
            f.field("pos.z", "z", 100, "", null);
            f.field("pos.tile", "or tile", 90, "", new String[]{"Map tile", "Letter(s) + number, e.g. H12 or Ab7."});
            f.buttons(new String[][]{{"tp_pos", "", "Go to x, y, z"}, {"tp_tile", "", "Go to tile"}});
        } else if (id.equals("spawn")) {
            picker(f, "mob", "monster", "r_Monsters", true, true, "Search monsters", "e.g. goblin, skeleton");
            f.field("mob.n", "How many", 100, "1", new String[]{"How many", "1 .. " + TaskLines.MAX_SPAWN + " (spawn_monster once each)."});
            String sel = val("mob.item", "");
            int n = sel.length() == 0 ? 0 : DfAdminResources.leafCount(sel);
            if (n > 0) {
                f.note(sel + " is a GROUP of " + n + " monsters: spawn_monsters makes every one of them at once.", sk.warnText);
                f.buttons(new String[][]{{"spawn_group", "", "Spawn the whole group"}});
            } else {
                f.buttons(new String[][]{{"spawn", "", sel.length() == 0 ? "Spawn" : "Spawn " + fit(sel, 220, 14, 700)}});
            }
        } else if (id.equals("spawn_other")) {
            f.field("res.name", "Resource name", 260, "", new String[]{"Resource name", "The exact resource tree name (r_...)."});
            f.buttons(new String[][]{{"res", "spawn_wildlife", "Spawn wildlife"}, {"res", "spawn_resource", "Spawn resource"}});
        } else if (id.equals("switches")) {
            String[][] sw = {{"config_use_short_corpse_timer", "Short corpse timer"}, {"config_override_teleport_timers", "No teleport timers"},
                {"config_override_recall_timers", "No recall timers"}, {"config_skip_invulnerability_after_spawning", "No spawn invulnerability"},
                {"config_autostack_new_items", "Stack new items"}};
            for (int i = 0; i < sw.length; i++) {
                f.row();
                label(f.c, PAD, f.y, f.inner() - 180, BTN_H, sk.body, fit(sw[i][1], f.inner() - 190, 14, 400));
                bua on = button(f.c, f.w - PAD - 172, f.y, 84, BTN_H, sk.btnSecondaryCard, "On", new Act("cmd", sw[i][0] + " true"));
                bua off = button(f.c, f.w - PAD - 84, f.y, 84, BTN_H, sk.btnSecondaryCard, "Off", new Act("cmd", sw[i][0] + " false"));
                hint(listHints, on, new String[]{sw[i][1], "/" + sw[i][0] + " true"});
                hint(listHints, off, new String[]{sw[i][1], "/" + sw[i][0] + " false"});
                f.y += BTN_H + 4;
            }
        } else if (id.equals("clan_lookup")) {
            f.field("clan.name", "Clan name", 260, "", null);
            f.buttons(new String[][]{{"clan", "gm_clan_info", "Overview"}, {"clan", "gm_clan_members", "Members"}, {"clan", "gm_clan_holdings", "Holdings"},
                {"clan", "gm_clan_relations", "Relations"}});
        } else if (id.equals("city_lookup")) {
            f.field("city.name", "City name", 260, "", null);
            f.buttons(new String[][]{{"city", "gm_clancity_owner", "Owner"}, {"city", "gm_clancity_history", "History"}, {"city", "gm_teleport_to_city", "Go there"}});
        } else if (id.equals("clan_rank")) {
            f.field("rank.clan", "Clan", 180, "", null);
            f.field("rank.first", "First name", 140, "", null);
            f.field("rank.last", "Last name", 140, "", null);
            f.field("rank.rank", "Rank", 140, "", new String[]{"Rank", "The clan rank name, as the clan window shows it."});
            f.buttons(new String[][]{{"clan_rank", "", "Set rank"}});
        } else if (id.equals("server_values")) {
            f.buttons(new String[][]{{"cmd", "config_print_values", "Print values"}});
        } else if (id.equals("area_message")) {
            f.field("area.msg", "Message", 300, "", null);
            f.field("area.r", "Radius (m)", 100, "100", null);
            f.buttons(new String[][]{{"area", "", "Send to the area"}});
        } else if (id.equals("bang")) {
            f.buttons(new String[][]{{"server_help", "", "List the server's commands"}});
        }
    }

    /**
     * An inline picker: search field + Find, then the matches as buttons, each marked "item" or "CATEGORY - n items";
     * a click puts the name into <prefix>.item. kind "item" / "monster" = resource tree under root, "skill" = skill tree.
     */
    void picker(Form f, String prefix, String kind, String root, boolean items, boolean groups, String label, String example) {
        int fw = bw("Find", 80);
        int qw = Math.max(100, Math.min(220, f.inner() - fw - G));   // [admin tools] field + Find inside the card (narrow group cards)
        f.row();
        f.field(prefix + ".q", label, qw, "", new String[]{label, example + " - then Enter or Find."});
        f.row();
        f.y -= FIELD_H + G;                                  // the Find button sits beside the field
        button(f.c, PAD + qw + G, f.y, fw, FIELD_H, sk.btnSecondaryCard, "Find", new Act("find_names", prefix));
        f.y += FIELD_H + G;
        String q = val(prefix + ".q", "");
        String sel = val(prefix + ".item", "");
        if (q.trim().length() > 0) {
            List found = DfAdminResources.entries("skill".equals(kind) ? "skill" : "resource", root, q, items, groups, 24);
            if (found.isEmpty()) f.note("Nothing matches \"" + q + "\".", sk.bodyDim);
            int cols = (f.inner() - G) / 2 >= 230 ? 2 : 1;          // [admin tools] narrow card: one column (names were cut to nothing)
            int col = 0, colW = cols == 2 ? (f.inner() - G) / 2 : f.inner();
            for (int i = 0; i < found.size() && i < 24; i++) {
                String[] e = (String[]) found.get(i);
                int n = Integer.parseInt(e[1]);
                String tag = n == 0 ? (kind.equals("skill") ? "skill" : "item") : (kind.equals("monster") ? "GROUP - " : "CATEGORY - ") + n;
                int bx = PAD + col * (colW + G);
                bua b = button(f.c, bx, f.y, colW, 28, e[0].equals(sel) ? sk.btnPrimaryCard : sk.btnSecondaryCard, "", new Act("pick", prefix + "|" + e[0]));
                int tagW = tw(tag, 11, 700) + 8;
                label(f.c, bx + 10, f.y, colW - tagW - 20, 28, sk.body, fit(e[0], colW - tagW - 24, 14, 400));
                label(f.c, bx + colW - tagW - 6, f.y, tagW, 28, n == 0 ? DfAdminSkin.text(11, 700, DfUiTheme.TEXT_MUTED, false)
                        : DfAdminSkin.text(11, 700, DfUiTheme.WARN, false), tag);
                hint(listHints, b, n == 0 ? new String[]{e[0], "Click to use it."}
                        : new String[]{e[0] + " is a " + (kind.equals("monster") ? "group" : "category"), n + " " + (kind.equals("monster") ? "monsters" : "items") + " below it - it stands for all of them."});
                if (++col == cols) {
                    col = 0;
                    f.y += 32;
                }
            }
            if (col != 0) f.y += 32;
            if (found.size() > 24) f.note("More than 24 matches - type more of the name.", sk.bodyDim);
        }
        f.row();
        label(f.c, PAD, f.y, 80, 24, sk.label, "Chosen");
        label(f.c, PAD + 80, f.y, f.inner() - 80, 24, sel.length() == 0 ? sk.bodyDim : sk.accentText, sel.length() == 0 ? "nothing yet" : fit(sel, f.inner() - 84, 14, 700));
        f.y += 28;
    }

    float[] myPos() {
        try {
            SFVector3 v = this.Ud.cN().aHN.getPosition();
            return v == null ? null : new float[]{v.x, v.y, v.z};
        } catch (Throwable t) {
            return null;
        }
    }

    void spots(Form f) {
        List s = new ArrayList(AdminPrefs.SPOTS);
        if (s.isEmpty()) f.note("No saved spots yet - use Where am I > Save this spot.", sk.bodyDim);
        int gw = bw("Go", 64), dw = bw("Delete", 84);
        for (int i = 0; i < s.size(); i++) {
            String[] e = (String[]) s.get(i);
            f.row();
            int lw = f.inner() - gw - dw - G * 2;
            line(f.c, PAD, f.y, lw / 2, BTN_H, 14, 700, sk.bodyBold, e[0], listHints);
            line(f.c, PAD + lw / 2, f.y, lw - lw / 2, BTN_H, 12, 400, sk.small, "[" + e[1] + ", " + e[2] + ", " + e[3] + "]", null);
            button(f.c, PAD + lw + G, f.y, gw, BTN_H, sk.btnPrimaryCard, "Go", new Act("tp_xyz", e[1] + "," + e[2] + "," + e[3]));
            button(f.c, PAD + lw + G + gw + G, f.y, dw, BTN_H, sk.btnSecondaryCard, "Delete", new Act("del_spot", String.valueOf(i)));
            f.y += BTN_H + 4;
        }
    }

    void places(Form f) {
        String[] kinds = {"Capitals", "Racial cities", "Clan cities", "Hamlets", "Dungeons", "Chaos stones"};
        int bx = PAD;
        for (int i = 0; i < kinds.length; i++) {
            int w = bw(kinds[i], 72);
            if (bx + w > f.w - PAD) {
                f.y += 32;
                bx = PAD;
            }
            button(f.c, bx, f.y, w, 28, placeLayer == i ? sk.btnPrimaryCard : sk.btnSecondaryCard, kinds[i], new Act("layer", String.valueOf(i)));
            bx += w + 4;
        }
        f.y += 28 + G;
        f.field("place.q", "Filter by name", 220, "", null);
        f.row();
        DfUiMapData d = DfUiMapData.get();
        if (d == null) {
            dataWaiting = true;
            f.note("Reading the world map data...", sk.bodyDim);
            return;
        }
        String q = val("place.q", "").trim().toLowerCase();
        int shown = 0, gw = bw("Go", 64);
        for (int i = 0; i < d.pois.size() && shown < 30; i++) {
            DfUiMapData.Poi p = (DfUiMapData.Poi) d.pois.get(i);
            if (p.kind != placeLayer) continue;
            String name = p.name.length() > 0 ? p.name : DfUiMapData.KIND_NAMES[p.kind] + (p.race >= 0 ? " (" + DfUiMapData.RACE_NAMES[p.race] + ")" : "");
            if (q.length() > 0 && name.toLowerCase().indexOf(q) < 0) continue;
            float y = Float.isNaN(p.y) || p.y == 0f ? Float.NaN : p.y + 3f;
            placeRow(f, name, p.x, y, p.z, gw);
            shown++;
        }
        if (shown == 0) f.note("Nothing here" + (q.length() > 0 ? " matches \"" + q + "\"" : "") + ".", sk.bodyDim);
        if (shown == 30) f.note("The first 30 - filter by name for the rest.", sk.bodyDim);
    }

    void placeRow(Form f, String name, float x, float y, float z, int gw) {
        int lw = f.inner() - gw - G;
        line(f.c, PAD, f.y, lw * 3 / 5, BTN_H, 14, 400, sk.body, name, listHints);
        line(f.c, PAD + lw * 3 / 5, f.y, lw - lw * 3 / 5, BTN_H, 12, 400, sk.small,
                Float.isNaN(y) ? "x " + Math.round(x) + ", z " + Math.round(z) + " (height unknown)" : "[" + Math.round(x) + ", " + Math.round(y) + ", " + Math.round(z) + "]", null);
        bua b = button(f.c, PAD + lw + G, f.y, gw, BTN_H, sk.btnPrimaryCard, "Go", new Act("tp_xyz", x + "," + (Float.isNaN(y) ? "NaN" : String.valueOf(y)) + "," + z));
        hint(listHints, b, Float.isNaN(y) ? new String[]{"Go to " + name, "Its height is not in the data: you arrive high up -", "turn God mode on first."}
                : new String[]{"Go to " + name});
        f.y += BTN_H + 4;
    }

    void monsterSpots(Form f) {
        f.field("ms.q", "Monster name", 220, "", new String[]{"Monster name", "Part of it, e.g. goblin, then Enter."});
        f.row();
        String q = val("ms.q", "").trim().toLowerCase();
        if (q.length() == 0) {
            f.note("Type a monster name to list where it spawns.", sk.bodyDim);
            return;
        }
        DfUiMapData d = DfUiMapData.get();
        if (d == null) {
            dataWaiting = true;
            f.note("Reading the world map data...", sk.bodyDim);
            return;
        }
        int shown = 0, gw = bw("Go", 64);
        for (int i = 0; i < d.spawns.size() && shown < 30; i++) {
            DfUiMapData.Spawn s = (DfUiMapData.Spawn) d.spawns.get(i);
            String hit = null;
            for (int k = 0; k < s.mobs.length; k++) if (s.mobs[k].indexOf(q) >= 0) hit = s.mobs[k];
            if (hit == null) continue;
            String name = hit.startsWith("r_") ? hit.substring(2) : hit;
            name = name + (s.mobs.length > 1 ? " +" + (s.mobs.length - 1) : "") + "  (" + s.nMin + (s.nMax > s.nMin ? "-" + s.nMax : "") + ")";
            placeRow(f, name, s.x, Float.isNaN(s.y) ? Float.NaN : s.y + 3f, s.z, gw);
            shown++;
        }
        if (shown == 0) f.note("No spawn point has \"" + q + "\".", sk.bodyDim);
        if (shown == 30) f.note("The first 30 spawn points.", sk.bodyDim);
    }

    // ---- All commands ----------------------------------------------------------------------------------------------------

    int allCommands(hfa p, int pw, int y, String query) {
        String[] cats = CommandTable.CATEGORIES;
        boolean searching = query != null;
        for (int k = 0; k < cats.length; k++) {
            List in = new ArrayList();
            List cs = CommandTable.forCategory(cats[k]);
            for (int i = 0; i < cs.size(); i++) {
                Command c = (Command) cs.get(i);
                if (!searching || Hints.matches(c, query)) in.add(c);
            }
            if (in.isEmpty()) continue;
            boolean open = searching || OPEN_GROUPS.contains(cats[k]);
            bua head = button(p, 4, y, pw - 8, 30, sk.btnSecondaryCard, "", new Act("group", cats[k]));
            p.c(new DfUiOverlay(this.Ud, new SFPoint(12, y + 7), new SFSize(16, 16), open ? CHEV_OPEN : CHEV_CLOSED));
            label(p, 36, y, pw - 160, 30, DfAdminSkin.text(13, 700, DfUiTheme.TEXT_ACCENT, false), cats[k]);
            String cnt = in.size() + (in.size() == 1 ? " command" : " commands");
            int cwid = tw(cnt, 12, 600) + 6;
            label(p, pw - 4 - 12 - cwid, y, cwid, 30, DfAdminSkin.text(12, 600, DfUiTheme.TEXT_DIM, false), cnt);
            hint(listHints, head, new String[]{cats[k], "Click to open or close."});
            y += 34;
            if (!open) continue;
            for (int i = 0; i < in.size(); i++) {
                Command c = (Command) in.get(i);
                if (c.word.equals(expanded)) {
                    y = commandForm(p, pw, y, c) + 4;
                    continue;
                }
                boolean ok = allowedWord(c.word);
                bua row = button(p, 4, y, pw - 8, 30, sk.btnPickCard, "", new Act("expand", c.word));
                int ww = Math.min(300, tw(c.word, 13, 700) + 8);
                label(p, 16, y, ww, 30, ok ? sk.bodyBold : DfAdminSkin.text(13, 700, DfUiTheme.TEXT_MUTED, false), fit(c.word, ww, 13, 700));
                line(p, 16 + ww + G, y, pw - 8 - 16 - ww - G - 16, 30, 12, 400, sk.small,
                        (ok ? "" : Tiers.lock(cmdTier(c)) + " - ") + (c.desc == null || c.desc.length() == 0 ? "(no description)" : c.desc), null);
                hint(listHints, row, new String[]{c.word, c.desc, Tiers.lock(cmdTier(c)) + ". Click to fill in its fields."});
                y += 32;
            }
            y += 4;
        }
        if (searching && y < 40) y += wrap(p, G, y, pw - G * 2, 13, 400, sk.bodyDim, "Nothing matches \"" + query + "\".");
        return y;
    }

    /** one chat command as a form: labelled fields (with the example under each), Run, Copy, Pin */
    int commandForm(hfa p, int pw, int y, Command c) {
        ids card = card(p, 4, y, pw - 8, 10, true);
        Form f = new Form(card, "cmd:" + c.word, pw - 8, PAD);
        int clW = bw("Close", 80);
        line(card, PAD, f.y, f.w - PAD * 2 - clW - G, 24, 16, 700, sk.subheading, "/" + c.word, listHints);
        button(card, f.w - PAD - clW, f.y - 2, clW, 28, sk.btnSecondaryCard, "Close", new Act("expand", ""));
        f.y += 28;
        f.y += wrap(card, PAD, f.y, f.inner(), 12, 400, sk.small, (c.desc == null || c.desc.length() == 0 ? "(no description)" : c.desc)
                + "  -  " + Tiers.lock(cmdTier(c)) + ", " + c.proxyName) + G;
        f.allowed = allowedWord(c.word);
        if (!f.allowed) f.note(Tiers.lock(cmdTier(c)) + " - the game does not give you this command.", DfAdminSkin.text(12, 600, DfUiTheme.TEXT_MUTED, false));
        for (int i = 0; i < c.params.length; i++) {
            Param pr = c.params[i];
            String key = "c." + c.word + "." + pr.name;
            String ex = Hints.hint(c, pr);
            String lab = pr.name.replace('_', ' ') + (pr.optional ? " (optional)" : "") + (pr.isBoolean() ? " (true / false)" : "");
            f.field(key, lab, Math.min(f.inner(), 260), val(key, FieldMemory.get(c, pr)), new String[]{pr.name, ex, pr.isBoolean() ? "true or false" : ""});
        }
        if (c.params.length > 0) {
            f.row();
            StringBuilder ex = new StringBuilder();
            for (int i = 0; i < c.params.length; i++) {
                String h = Hints.hint(c, c.params[i]);
                if (h.length() == 0) continue;
                if (ex.length() > 0) ex.append("   ");
                ex.append(c.params[i].name).append(": ").append(h);
            }
            if (ex.length() > 0) f.note(ex.toString(), sk.small);
        }
        f.buttons(new String[][]{{"run", c.word, "Run"}, {"copy_cmd", c.word, "Copy to command line"}});
        f.row();
        int h = f.y + PAD - G;
        resize(card, pw - 8, h);
        return y + h;
    }

    String[] values(Command c) {
        String[] v = new String[c.params.length];
        for (int i = 0; i < v.length; i++) {
            v[i] = val("c." + c.word + "." + c.params[i].name, FieldMemory.get(c, c.params[i]));
            FieldMemory.put(c, c.params[i], v[i]);
        }
        return v;
    }

    // ---- replies -------------------------------------------------------------------------------------------------------

    void buildReplies() {
        int x = clientW - G * 2 - REPLY_W, y = G * 2, h = clientH - G * 4;
        int keepR = offset(replyList);
        if (keepR >= 0) replyScroll = keepR;
        if (replies != null) {
            try {
                replies.remove();
            } catch (Throwable t) {
                // gone
            }
        }
        replies = card(root, x, y, REPLY_W, h, false);
        int clw = bw("Clear", 72);
        int lgw = bw(allLog ? "All" : "Chat", 64);
        label(replies, PAD, 10, REPLY_W - PAD * 2 - clw - lgw - G * 2, 24, sk.subheading, "Server replies");
        bua clr = button(replies, REPLY_W - PAD - clw, 8, clw, 28, sk.btnSecondaryCard, "Clear", new Act("clear_log", ""));
        hint(hints, clr, new String[]{"Clear", "Empties this list (the chat keeps its lines)."});
        bua lg = button(replies, REPLY_W - PAD - clw - G - lgw, 8, lgw, 28, allLog ? sk.btnPrimaryCard : sk.btnSecondaryCard, allLog ? "All" : "Chat", new Act("all_log", ""));
        hint(hints, lg, new String[]{"Which client log lines", "Chat: warnings / errors of chat commands.", "All: every warning and error of the client."});
        // merged, newest first: own sent lines (green), server lines (white), log warnings (amber) / errors (red)
        List items = new ArrayList();            // Object[] {Long millis, String text, evp style}
        List log = LogTap.snapshot(!allLog, 120);
        for (int i = 0; i < log.size(); i++) {
            LogTap.Entry e = (LogTap.Entry) log.get(i);
            boolean mine = "AdminMenu".equals(e.tag);
            String t = mine ? e.message : e.tag + ": " + e.message;
            items.add(new Object[]{new Long(e.millis), t, mine ? sk.okText : e.level >= 5 ? sk.errText : sk.warnText});
        }
        List chat = DfUiChatTap.snapshot(true, 120);
        for (int i = 0; i < chat.size(); i++) {
            DfUiChatTap.Line l = (DfUiChatTap.Line) chat.get(i);
            items.add(new Object[]{new Long(l.millis), l.text, sk.logText});
        }
        java.util.Collections.sort(items, new java.util.Comparator() {
            public int compare(Object a, Object b) {
                return ((Long) ((Object[]) b)[0]).compareTo((Long) ((Object[]) a)[0]);
            }
        });
        int ly = 46, lw = REPLY_W - PAD * 2;
        if (items.isEmpty()) {
            replyList = null;
            wrap(replies, PAD, ly, lw, 12, 400, sk.small, "What the server answers to your commands shows here, newest on top.");
            return;
        }
        // [admin tools] a scrolling list (wheel / scrollbar): every kept line, not only the ones that fit (before: cut at the card's end)
        int keep = replyScroll;
        int vw = REPLY_W - 8, vh = h - 44 - 8, pw = vw - VP_CHROME;
        lw = pw - 8;
        hfa panel = new hfa(this.Ud, null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int py = 4;
        for (int i = 0; i < items.size(); i++) {
            Object[] it = (Object[]) items.get(i);
            String t = stamp(((Long) it[0]).longValue()) + "  " + it[1];
            List ls = wrapLines(t, lw, 12, 400);
            for (int k = 0; k < ls.size(); k++) {
                label(panel, 4, py, lw, 18, (evp) it[2], (String) ls.get(k));
                py += 18;
            }
            py += 4;
        }
        panel.aJ(pw, Math.max(py + 4, vh - 16));
        replyList = new cvv(this.Ud, null, new SFPoint(4, 44), new SFSize(vw, vh), sk.viewport);
        replyList.akR().bPe().a(panel);
        replies.c(replyList);
        pendingReply = Math.max(0, Math.min(keep, py + 4 - vh + 16));
    }

    static String stamp(long millis) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(millis);
        int hh = c.get(java.util.Calendar.HOUR_OF_DAY), mm = c.get(java.util.Calendar.MINUTE), ss = c.get(java.util.Calendar.SECOND);
        return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm + ":" + (ss < 10 ? "0" : "") + ss;
    }

    // ---- help ------------------------------------------------------------------------------------------------------------

    /** the "How it works" card, first in the list (shown once, then from the title bar button) */
    int helpCard(hfa p, int pw, int y0) {
        int w = pw - 8, lw = w - 54;
        int lines = 0;
        for (int i = 0; i < HELP.length; i++) lines += wrapLines(HELP[i], lw, 13, 400).size();
        int h = 48 + lines * 20 + HELP.length * 4 + 50;
        ids c = card(p, 4, y0, w, h, true);
        label(c, PAD, 10, w - PAD * 2, 26, sk.subheading, "How the admin window works");
        int y = 46;
        for (int i = 0; i < HELP.length; i++) {
            label(c, PAD, y, 20, 20, sk.accentText, String.valueOf(i + 1));
            List ls = wrapLines(HELP[i], lw, 13, 400);
            for (int k = 0; k < ls.size(); k++) {
                label(c, 38, y, lw, 20, sk.bodyDim, (String) ls.get(k));
                y += 20;
            }
            y += 4;
        }
        int gw = bw("Got it", 96);
        button(c, w - PAD - gw, h - 40, gw, 30, sk.btnPrimaryCard, "Got it", new Act("help", ""));
        return y0 + h;
    }

    // ---- actions ---------------------------------------------------------------------------------------------------------

    void send(String line) {
        try {
            line = safeLine(line);
            FieldMemory.addRecent(line);
            DfAdminHook.send(line);
            AdminPrefs.save();
        } catch (Throwable t) {
            DfAdminSafe.log("send " + line, t);
            say("That command failed on this client (see df64_admin_errors.log).");
        }
    }

    /**
     * Lines the game's own chat proxies cannot take. SFChatProxyForAttribute (cnr.A) handles attribute_set_vitalstats_max
     * with "if (args.length == 1) args[1]" - any argument throws ArrayIndexOutOfBoundsException: 1 in the Java tick, which
     * shuts the client down. Without an argument it fills your own (or the selected target's, per the game) vitals.
     */
    static String safeLine(String line) {
        if (line == null) return null;
        String l = line.trim();
        if (l.startsWith("/")) l = l.substring(1).trim();
        String low = l.toLowerCase();
        if (low.equals("attribute_set_vitalstats_max") || low.startsWith("attribute_set_vitalstats_max ")) return "attribute_set_vitalstats_max";
        return line;
    }

    void sendAll(List lines) {
        for (int i = 0; i < lines.size(); i++) send((String) lines.get(i));
    }

    void say(String text) {
        LogTap.note(text);
    }

    /** destructive buttons: the first click arms (5 s), the second runs; true = run now */
    boolean confirm(String act, String arg) {
        String key = act + "|" + arg;
        if (key.equals(armed) && System.currentTimeMillis() - armedAt < ARM_MS) {
            armed = "";
            return true;
        }
        armed = key;
        armedAt = System.currentTimeMillis();
        return false;
    }

    void act(String a, String arg) {
        collect();
        String did = a.startsWith("pa:") ? a.substring(3) : a;
        if (TaskLines.destructive(did) && !confirm(a, arg)) {
            refillSoon();
            return;
        }
        if (a.equals("close")) {
            if (aGQ()) hA(false);
            return;
        }
        if (a.equals("select")) {
            selected = arg;
            if (arg.length() > 0) AdminPrefs.notePlayer(arg, "");
            view = "actions";
            rebuild();
            return;
        }
        if (a.equals("find_players")) {
            String q = val("pl.q", "").trim();
            if (q.length() == 0) {
                say("Type part of a name, then Find.");
                buildReplies();
                return;
            }
            findAt = System.currentTimeMillis();
            findChat = DfUiChatTap.generation();
            send("gm_list_players " + q);
            buildReplies();
            return;
        }
        if (a.equals("add_player")) {
            String q = val("pl.q", "").trim();
            if (q.indexOf(' ') < 0) {
                say("Type the full name (First Last), then Add.");
                buildReplies();
                return;
            }
            AdminPrefs.notePlayer(q, "");
            selected = q;
            set("pl.q", "");
            view = "actions";
            rebuild();
            return;
        }
        if (a.equals("server_help")) {
            send(ServerCommands.line(ServerCommands.HELP, ""));
            buildReplies();
            return;
        }
        if (a.equals("view")) {
            rememberScroll();
            view = arg;
            rebuild();
            return;
        }
        if (a.equals("help")) {
            helpOpen = !helpOpen;
            rebuild();
            return;
        }
        if (a.equals("search")) {
            if (search.trim().length() == 0) return;
            rememberScroll();
            view = "search";
            SCROLL.remove("search");
            rebuild();
            return;
        }
        if (a.equals("send")) {
            String t = cmdLine.trim();
            if (t.startsWith("/")) t = t.substring(1).trim();
            if (t.length() > 0) send(t);
            return;
        }
        if (a.equals("clear_log")) {
            LogTap.clear();
            DfUiChatTap.clear();
            buildReplies();
            return;
        }
        if (a.equals("all_log")) {
            allLog = !allLog;
            buildReplies();
            return;
        }
        if (a.equals("pin")) {
            AdminPrefs.togglePin(arg);
            refillSoon();
            return;
        }
        if (a.equals("clear_recent")) {
            FieldMemory.clearRecent();
            AdminPrefs.save();
            refillSoon();
            return;
        }
        if (a.equals("resend")) {
            send(arg);
            refillSoon();
            return;
        }
        if (a.equals("edit") || a.equals("copy")) {
            cmdLine = a.equals("copy") && arg.startsWith("[") ? "gm_teleport_to_position " + arg : arg;
            if (cmdEdit != null) cmdEdit.Uy().iJ(cmdLine);
            copyToClipboard("/" + cmdLine);
            say("in the command line: /" + cmdLine);
            return;
        }
        if (a.equals("group")) {
            if (!OPEN_GROUPS.remove(arg)) OPEN_GROUPS.add(arg);
            refillSoon();
            return;
        }
        if (a.equals("expand")) {
            expanded = arg;
            refillSoon();
            return;
        }
        if (a.equals("run") || a.equals("copy_cmd")) {
            Command c = CommandTable.byWord(arg);
            if (c == null) return;
            String[] v = values(c);
            String miss = CommandLine.missing(c, v);
            if (miss.length() > 0 && a.equals("run")) {
                say(c.word + ": fill in " + miss);
                buildReplies();
                return;
            }
            String line = CommandLine.build(c, v);
            if (a.equals("run")) send(line);
            else act("edit", line);
            return;
        }
        if (a.equals("env")) {                                   // [admin tools] Explore page: the local control file
            envAction(arg);
            buildReplies();
            refillSoon();
            return;
        }
        if (a.equals("copy_pos")) {
            if (arg.length() == 0) say("Your position is not known yet.");
            else {
                copyToClipboard(arg);
                cmdLine = "gm_teleport_to_position " + arg;
                if (cmdEdit != null) cmdEdit.Uy().iJ(cmdLine);
                say("copied " + arg + " (and a teleport line in the command line)");
            }
            buildReplies();
            return;
        }
        if (a.equals("find_names") || a.equals("pick") || a.equals("layer") || a.equals("acc_level") || a.equals("task")) {
            if (a.equals("pick")) {
                int k = arg.indexOf('|');
                set(arg.substring(0, k) + ".item", arg.substring(k + 1));
            } else if (a.equals("layer")) {
                placeLayer = Integer.parseInt(arg);
            } else if (a.equals("acc_level")) {
                set("acc.level", arg);
            }
            refillSoon();
            return;
        }
        if (a.startsWith("pa:") || a.equals("tier") || a.equals("give_cat")) {
            try {
                playerAction(a.startsWith("pa:") ? a.substring(3) : a, arg);
            } catch (Throwable t) {
                say(a + " failed: " + t);
            }
            buildReplies();
            refillSoon();
            return;
        }
        try {
            runTask(a, arg);
        } catch (Throwable t) {
            say(a + " failed: " + t);
        }
        buildReplies();
        if (a.equals("save_spot") || a.equals("del_spot") || a.equals("give") || a.equals("spawn")) refillSoon();
    }

    /** one button of the Player actions page, for the selected player ("" = me) */
    void playerAction(String id, String arg) {
        boolean me = selected.length() == 0;
        String who = TaskLines.arg(selected);
        String[] act = Actions.byId(id);
        int need = id.equals("tier") ? Tiers.ADMIN : id.equals("give_cat") ? Tiers.GM : act == null ? Tiers.ADMIN : Actions.tier(act, me);
        if (myTier() < need) {
            say(Tiers.lock(need) + ".");
            return;
        }
        if (id.equals("tp_to")) send("gm_teleport_to_player " + selected);
        else if (id.equals("tp_bring")) send("gm_recall_of_player " + selected);
        else if (id.equals("tp_spot") || id.equals("tp_send")) {
            int k = Integer.parseInt(arg);
            if (k < 0 || k >= AdminPrefs.SPOTS.size()) return;
            String[] sp = (String[]) AdminPrefs.SPOTS.get(k);
            float[] pos = TaskLines.parsePos(sp[1] + "," + sp[2] + "," + sp[3]);
            send(TaskLines.teleport(pos[0], pos[1], pos[2]));
            if (id.equals("tp_send")) {
                pendingRecall = selected;
                pendingRecallAt = System.currentTimeMillis() + 3000L;     // pull them once you have arrived
                say("going to " + sp[0] + "; " + selected + " is pulled there in 3 s");
            }
        } else if (id.equals("give_item") || id.equals("give_cat")) {
            String it = val("give.item", "").trim();
            if (it.length() == 0) say("Search for an item and click it first.");
            else send(TaskLines.giveItem(it, TaskLines.count(val("give.qty", "1"), 1, TaskLines.MAX_QTY)));
        } else if (id.equals("give_gold")) {
            send(TaskLines.giveItem("r_Gold", TaskLines.count(val("gold.n", "1000"), 1000, 1000000)));
        } else if (id.equals("attr_value") || id.equals("attr_max")) {
            String v = id.equals("attr_max") ? "max" : val("attr.value", "100").trim();
            send(ServerCommands.line(ServerCommands.ATTRIBUTES, v + (me ? "" : " " + selected)));
        } else if (id.equals("skills_all")) {
            sendAll(TaskLines.skills(100));
        } else if (id.equals("skill_one")) {
            String sk1 = val("skill.item", "").trim();
            String lv = String.valueOf(TaskLines.count(val("skill.level", "100"), 100, 100));
            if (sk1.length() == 0) say("Search for a skill and click it first.");
            else if (me) send("skill_set_level " + TaskLines.arg(sk1) + " " + lv);
            else send("skill_set_level_for_player " + TaskLines.arg(sk1) + " " + lv + " " + selected);
        } else if (id.equals("vitals")) send("attribute_set_vitalstats_max");     // no argument: the game's cnr.A reads args[1] when given one
        else if (id.equals("god_on") || id.equals("god_off")) send("gm_godmode " + (id.equals("god_on") ? "true" : "false") + (me ? "" : " " + who));
        else if (id.equals("invis_on") || id.equals("invis_off")) send("gm_invisibility " + (id.equals("invis_on") ? "true" : "false"));
        else if (id.equals("badge_on") || id.equals("badge_off")) send(ServerCommands.line(ServerCommands.BADGE, id.equals("badge_on") ? "on" : "off"));
        else if (id.equals("revive")) send("action_revive true");
        else if (id.equals("revive_target")) send("action_revive false");
        else if (id.equals("kill_target")) send("ai_die");
        else if (id.equals("kick")) {
            String r = val("kick.reason", "").trim();
            send("gm_kick " + who + " " + (r.length() == 0 ? "Kicked by a game master" : r));
        } else if (id.equals("ban")) {
            String r = val("kick.reason", "").trim();
            send("gm_ban " + who + " " + TaskLines.arg(val("kick.time", "1d")) + " " + CommandLine.quote(r.length() == 0 ? "Banned by a game master" : r));
        } else if (id.equals("tier")) {
            int tt = Integer.parseInt(arg);
            send(TaskLines.access(selected, Tiers.levelFor(tt)));
            AdminPrefs.notePlayer(selected, String.valueOf(tt));
        } else if (id.equals("items_list")) send("gm_inventory_list_player " + who);
        else if (id.equals("clear_backpack")) send("inventory_backpack_clear");
        else if (id.equals("clear_inventory")) send("inventory_clear");
        else if (id.equals("clear_items")) {
            int sp = selected.indexOf(' ');
            send("gm_clearitems " + TaskLines.arg(selected.substring(0, sp)) + " " + TaskLines.arg(selected.substring(sp + 1)));
        }
    }

    private static String pendingRecall = "";
    private static long pendingRecallAt;

    /** names in a server reply to gm_list_players ("First Last" pairs, any order of words around them) */
    static List namesIn(String text) {
        List out = new ArrayList();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b([A-Z][a-z']{1,20}) ([A-Z][a-z']{1,20})\\b").matcher(text == null ? "" : text);
        while (m.find()) {
            String n = m.group(1) + " " + m.group(2);
            if (!out.contains(n)) out.add(n);
        }
        return out;
    }

    void runTask(String a, String arg) {
        if (a.equals("cmd")) {
            send(arg);
        } else if (a.equals("kill_target")) {
            send("ai_die");
        } else if (a.equals("find")) {
            String n = val("find.name", "").trim();
            if (n.length() == 0) say("Type part of a name first.");
            else send("gm_list_players " + n);
        } else if (a.equals("ptp")) {
            String n = val("ptp.name", "").trim();
            if (n.length() == 0) say("Type the character's name first.");
            else send((arg.equals("to") ? "gm_teleport_to_player " : "gm_recall_of_player ") + n);
        } else if (a.equals("kick") || a.equals("ban")) {
            String n = val("kick.name", "").trim(), r = val("kick.reason", "").trim();
            if (n.length() == 0) say("Type the character's name first.");
            else if (a.equals("kick")) send("gm_kick " + TaskLines.arg(n) + " " + (r.length() == 0 ? "Kicked by a game master" : r));
            else send("gm_ban " + TaskLines.arg(n) + " " + TaskLines.arg(val("kick.time", "1d")) + " " + CommandLine.quote(r.length() == 0 ? "Banned by a game master" : r));
        } else if (a.equals("access")) {
            String n = val("acc.name", "").trim();
            if (n.length() == 0) say("Type the character's name first.");
            else send(TaskLines.access(n, val("acc.level", "master")));
        } else if (a.equals("make_gm")) {
            String n = val("acc.name", "").trim();
            if (n.length() == 0) say("Type the character's name first.");
            else send("adm_make_game_master " + TaskLines.arg(n));
        } else if (a.equals("give") || a.equals("give_cat")) {
            String it = val("give.item", "").trim();
            if (it.length() == 0) {
                say("Search for an item and click it first.");
                return;
            }
            int n = TaskLines.count(val("give.qty", "1"), 1, TaskLines.MAX_QTY);
            send(TaskLines.giveItem(it, n));
        } else if (a.equals("gold") || a.equals("gold_q")) {
            int n = TaskLines.count(a.equals("gold") ? val("gold.n", "1000") : arg, 1000, 1000000);
            send(TaskLines.giveItem("r_Gold", n));
        } else if (a.equals("pitems")) {
            String n = val("pit.name", "").trim();
            if (n.length() == 0) say("Type the character's name first.");
            else send("gm_inventory_list_player " + TaskLines.arg(n));
        } else if (a.equals("clear_backpack")) {
            send("inventory_backpack_clear");
        } else if (a.equals("clear_inventory")) {
            send("inventory_clear");
        } else if (a.equals("skills_all")) {
            sendAll(TaskLines.skills(TaskLines.count(val("sk.level", "100"), 100, 100)));
        } else if (a.equals("attributes")) {
            send(TaskLines.bang("!attributes " + val("attr.value", "100").trim()));
        } else if (a.equals("bang")) {
            send(TaskLines.bang(arg));
        } else if (a.equals("bang_field")) {
            String t = val("bang.text", "").trim();
            if (t.length() > 0) send(TaskLines.bang(t));
        } else if (a.equals("skill_set") || a.equals("skill_add")) {
            String s = val("skill.item", "").trim();
            if (s.length() == 0) {
                say("Search for a skill and click it first.");
                return;
            }
            String lv = String.valueOf(TaskLines.count(val("skill.level", "100"), 100, 100));
            send((a.equals("skill_set") ? "skill_set_level " : "skill_add ") + TaskLines.arg(s) + " " + lv);
        } else if (a.equals("save_spot")) {
            float[] me = myPos();
            if (me == null) say("Your position is not known yet.");
            else {
                AdminPrefs.addSpot(val("spot.name", ""), me[0], me[1], me[2]);
                set("spot.name", "");
                say("spot saved: " + TaskLines.pos(me[0], me[1], me[2]));
            }
        } else if (a.equals("del_spot")) {
            AdminPrefs.removeSpot(Integer.parseInt(arg));
        } else if (a.equals("tp_xyz")) {
            String[] p = arg.split(",");
            float x = Float.parseFloat(p[0]), z = Float.parseFloat(p[2]);
            float y = p[1].equals("NaN") ? 800f : Float.parseFloat(p[1]);       // height unknown: arrive high, fall (god mode)
            if (p[1].equals("NaN")) say("height unknown - arriving at 800 m; God mode keeps you alive on landing");
            send(TaskLines.teleport(x, y, z));
        } else if (a.equals("tp_pos")) {
            float[] p = TaskLines.parsePos(val("pos.x", "") + "," + val("pos.y", "") + "," + val("pos.z", ""));
            if (p == null) say("x, y and z must be numbers.");
            else send(TaskLines.teleport(p[0], p[1], p[2]));
        } else if (a.equals("tp_tile")) {
            String t = val("pos.tile", "").trim();
            if (t.length() > 0) send("gm_teleport_to_tile " + t);
        } else if (a.equals("spawn") || a.equals("spawn_group")) {
            String m = val("mob.item", "").trim();
            if (m.length() == 0) {
                say("Search for a monster and click it first.");
                return;
            }
            sendAll(TaskLines.spawn(m, TaskLines.count(val("mob.n", "1"), 1, TaskLines.MAX_SPAWN), a.equals("spawn_group")));
        } else if (a.equals("res")) {
            String r = val("res.name", "").trim();
            if (r.length() > 0) send(arg + " " + TaskLines.arg(r));
        } else if (a.equals("clan")) {
            String n = val("clan.name", "").trim();
            if (n.length() > 0) send(arg + " " + (arg.equals("gm_clan_info") ? n : TaskLines.arg(n)));
        } else if (a.equals("city")) {
            String n = val("city.name", "").trim();
            if (n.length() > 0) send(arg + " " + (arg.equals("gm_teleport_to_city") ? n : TaskLines.arg(n)));
        } else if (a.equals("clan_rank")) {
            send("gm_clan_set_player_rank " + TaskLines.arg(val("rank.clan", "")) + " " + TaskLines.arg(val("rank.first", "")) + " "
                    + TaskLines.arg(val("rank.last", "")) + " " + TaskLines.arg(val("rank.rank", "")));
        } else if (a.equals("area")) {
            float[] me = myPos();
            String m = val("area.msg", "").trim();
            if (me == null || m.length() == 0) say("Type a message (and be in the world).");
            else send("gm_area_message " + CommandLine.quote(TaskLines.pos(me[0], me[1], me[2])) + " " + TaskLines.arg(val("area.r", "100")) + " " + m);
        }
    }

    void copyToClipboard(String t) {
        try {
            java.awt.datatransfer.StringSelection s = new java.awt.datatransfer.StringSelection(t);
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(s, null);
        } catch (Throwable e) {
            // no clipboard in this JVM: the command line has it
        }
    }

    void frame() {
        if (win == null) return;
        if (pendingRecall.length() > 0 && System.currentTimeMillis() >= pendingRecallAt) {
            String n = pendingRecall;
            pendingRecall = "";
            send("gm_force_recall_of_player " + n);
            buildReplies();
        }
        if (findAt > 0 && DfUiChatTap.generation() != findChat) {
            findChat = DfUiChatTap.generation();
            if (System.currentTimeMillis() - findAt > 8000L) {
                findAt = 0;
            } else {
                List lines = DfUiChatTap.snapshot(true, 20);
                boolean added = false;
                for (int i = 0; i < lines.size(); i++) {
                    DfUiChatTap.Line l = (DfUiChatTap.Line) lines.get(i);
                    if (l.millis < findAt) continue;
                    List ns = namesIn(l.text);
                    for (int k = 0; k < ns.size(); k++) {
                        AdminPrefs.notePlayer((String) ns.get(k), "");
                        added = true;
                    }
                }
                if (added) {
                    rebuild();
                    return;
                }
            }
        }
        if (refillPending) {
            refillPending = false;
            fillContent();
            return;
        }
        if (pendingScroll >= 0) {
            int sc = pendingScroll;
            try {
                if (content != null && content.isInitialized()) {
                    pendingScroll = -1;
                    if (sc > 0) ((esa) content.akR().bPe()).g(SFDimension.VERTICAL, sc);
                    lastScroll = sc;
                }
            } catch (Throwable t) {
                pendingScroll = -1;
            }
        } else {
            int now = scrollNow();
            if (now >= 0) lastScroll = now;
        }
        if (pendingRail >= 0) {
            int sc = pendingRail;
            pendingRail = -1;
            scrollTo(plist, sc);
        }
        if (pendingReply >= 0) {
            int sc = pendingReply;
            pendingReply = -1;
            scrollTo(replyList, sc);
        }
        if (shownEnv != DfAdminEnv.version) {                  // the fly key / another change: show it on the Explore page
            boolean first = shownEnv < 0;
            shownEnv = DfAdminEnv.version;
            if (!first && view.equals("explore")) {
                fillContent();
                return;
            }
        }
        if (dataWaiting && DfUiMapData.get() != null) {
            dataWaiting = false;
            fillContent();
            return;
        }
        if (armed.length() > 0 && System.currentTimeMillis() - armedAt > ARM_MS) {
            armed = "";
            fillContent();
            return;
        }
        long lg = LogTap.generation(), cg = DfUiChatTap.generation();
        if (lg != shownLog || cg != shownChat) {
            shownLog = lg;
            shownChat = cg;
            buildReplies();
        }
    }

    // ---- callbacks -------------------------------------------------------------------------------------------------------

    final class Act implements hcz {
        final String a, arg;

        Act(String a, String arg) {
            this.a = a;
            this.arg = arg;
        }

        public void w() {
            try {
                act(a, arg);
            } catch (Throwable t) {
                DfAdminSafe.log("action " + a, t);
            }
        }
    }

    final class EnterAct implements kii {
        final String a, arg;

        EnterAct(String a, String arg) {
            this.a = a;
            this.arg = arg;
        }

        public boolean cO() {
            try {
                if (a.equals("task")) {
                    collect();
                    refillSoon();       // Enter in a task's field: refresh its pickers / lists
                } else {
                    act(a, arg);
                }
            } catch (Throwable t) {
                DfAdminSafe.log("enter " + a, t);
            }
            return true;
        }
    }

    final class FrameCb implements hcz {
        public void w() {
            try {
                frame();
            } catch (Throwable t) {
                DfAdminSafe.log("frame", t);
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
            try {
                if (searchEdit != null) searchEdit.bTL().aGt();
            } catch (Throwable t) {
                // best effort
            }
            return true;
        }
    }
}
