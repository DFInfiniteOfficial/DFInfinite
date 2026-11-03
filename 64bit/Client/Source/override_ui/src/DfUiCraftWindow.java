// override_ui (crafting window 2026-10-31, round 2 2026-11-01; Research/Notes/CRAFTING_UI_DESIGN.md): the content of the game's
// CRAFTING window (eba). The station opens it at once (kdk: no skill chooser); the tabs at the top switch between the station's
// crafting skills (the one used last at a station is opened next time). Left: search, Favourites, Recent, the category tree (the
// game's resource tree under the station's crafting roots), filters "Can craft now", "Show locked" and a rank filter. Middle: the
// recipes GROUPED BY TYPE (weapons by their resource-tree category - Axes, Polearms, Bows, Magic Staffs ...; armour and clothing by
// the paperdoll piece), each type collapsible, and inside a type by RANK (the game's Weapon Rank values as Rank 1, 2 ...; items
// without one under "No rank"), names in order; each row "Can make N" or, when locked, the skill it needs. Right: the selected
// recipe (icon, stats, required skills, success chance, time), materials have / need / in bank, quantity with Max, Craft and Craft
// all, Prepare bag (confirm, then "Deliver it to your backpack?"), and the craft queue with progress and Stop / Cancel.
// Look: the premium 9-slice art of the character creator (gui/dfui/lobby/cc9: iron buttons, gold-framed green primary buttons, the
// creator panel) on the /admin skin's text styles. In the game's resizable frame (bcs.byJ, as the bank window eun): drag it by the
// title bar, resize it by corner / edges (the layout follows when the grip is let go); place and size kept in
// %LOCALAPPDATA%\DFInfinite64\craft_window.txt (this client), always on the screen.
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;

final class DfUiCraftWindow {
    static final int KEY_ESC = 27, KEY_ENTER = 13, FIELD_H = 32, PAD = 16, GAP = 14, IN = 14, ROW_H = 32, GROUP_H = 34, RANK_H = 26,
            TREE_ROW = 28, VP_CHROME = 34, BTN_H = 34;
    static final int A_CLOSE = 0, A_SKILL = 1, A_NODE = 2, A_ROW = 3, A_FIND = 4, A_CANNOW = 5, A_LOCKED = 6, A_RANK = 7, A_FAV = 8, A_MAX = 9,
            A_CRAFT = 10, A_ALL = 11, A_CANCEL = 12, A_PREPARE = 13, A_CONFIRM = 14, A_BACK = 15, A_DELIVER = 16, A_GROUP = 17, A_LEAVE = 18;
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    static final int NODE_ALL = 0, NODE_FAV = -1, NODE_RECENT = -2;

    // view state kept over rebuilds
    static int skill = -1, node = NODE_ALL, selRes = -1, rankFilter = -99;   // rank filter: -99 all, 0 no rank, else Rank n
    static boolean canNow, showLocked = true;
    static String searchText = "", qtyText = "1";
    static final Set open = new HashSet();        // Integer: expanded categories (left tree)
    static final Set collapsed = new HashSet();   // String: collapsed type groups (middle list)

    static eba owner;
    static DfAdminSkin sk;
    static duq go, iron, ironSmall, panelSkin;
    static evp h1, h2, groupText, rankText, body, bodyB, dim, small, label, ok, err, warn, accent;
    static egc win;
    static hfa root;
    static bpb searchEdit, qtyEdit;
    static cvv treeView, listView;
    static int treeScroll = -1, listScroll = -1, builtVersion = -1;
    static long sig, nextSig;
    static att bar;
    static int barW;
    static final List hints = new ArrayList(), groupArgs = new ArrayList();

    static final kii escCb = new kii() {
        public boolean cO() {
            close();
            return true;
        }
    };

    static bcs ud() {
        return owner.Ud;
    }

    static void close() {
        try {
            DfUiCraft.game().aHJ.Iv();   // ends the crafting session, as the original window's close (arz)
        } catch (Throwable t) {
            if (owner != null) owner.hA(false);
        }
    }

    /** kdk: the window opens for a station with this skill (the last used there, else the first) */
    static void opening(bie s) {
        if (s == null || s.Type == skill) return;
        skill = s.Type;
        node = NODE_ALL;
        selRes = -1;
        DfUiCraft.quoteWanted = DfUiCraft.deliverAsk = false;
        treeScroll = listScroll = -1;
    }

    final static class Win
    extends egc {
        /** the game's resizable frame (bcs.byJ, as the bank window eun): title bar to drag it, corner / edge grips, close button */
        Win(SFPoint pos, SFSize size, SFSize min, SFSize max, String title) {
            super(ud(), (String) null, pos, size, ud().byJ, new et(min, max), new kfn(new lns(title)), new coz(new hcz() {
                public void w() {
                    close();
                }
            }));
        }

        @Override
        protected void cK() {
            SFPoint p = this.aFW();
            for (int i = 0; i + 1 < hints.size(); i += 2) {
                eqi c = (eqi) hints.get(i);
                boolean hit;
                try {
                    hit = c.isInitialized() && c.contains(c.b(this, p));
                } catch (Throwable t) {
                    hit = false;
                }
                if (hit) {
                    String[] lines = (String[]) hints.get(i + 1);
                    LinkedList l = new LinkedList();
                    for (int k = 0; k < lines.length; k++) if (lines[k] != null && lines[k].length() > 0) l.add(new az(((bcs) this.fvt).dED, lines[k]));
                    while (l.size() < 2) l.add(new az(((bcs) this.fvt).dED, " "));
                    this.fvt.a(null, l);
                    return;
                }
            }
            super.cK();
        }
    }

    // ---- skins: the premium 9-slice art (gui/dfui/lobby/cc9, rebuild64/tools/premium_button_art.py) + text styles ---------------

    static final String NINE = "gui/dfui/lobby/cc9/";

    /** a 3x3 koc skin of the 9-slice pieces cc9/<style>_<normal|pressed>_<piece>.dds (as DfCcUi.nine, on the in-game desktop) */
    static duq nine(bcs ud, String style, int corner, evp text, int padL, int padT, int padR, int padB) {
        fvv[] grid = {new fvv(new int[]{corner, 16, corner}), new fvv(new int[]{corner, 16, corner})};
        String[][] names = {{"tl", "t", "tr"}, {"l", "m", "r"}, {"bl", "b", "br"}};
        eig[][] cells = new eig[3][3];
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int w = c == 1 ? 16 : corner, h = r == 1 ? 16 : corner;
                cells[r][c] = new eig(w, h, NINE + style + "_normal_" + names[r][c] + ".dds", NINE + style + "_pressed_" + names[r][c] + ".dds");
            }
        }
        return new duq(new koc(ud.Tm, grid, cells, new SFPoint(1, 1)), text, padL, padT, padR, padB, new SFSize(0, 1));
    }

    static evp centred(int size, int weight, SFColorRGBA c) {
        return new ilv(DfAdminSkin.font(size, weight), c, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
    }

    static void skins(bcs ud) {
        sk = new DfAdminSkin(ud);
        SFColorRGBA white = new SFColorRGBA(1f, 1f, 1f, 1f);
        go = nine(ud, "go", 16, centred(15, 700, white), 12, 4, 12, 4);
        iron = nine(ud, "iron", 16, centred(14, 600, sk.text), 12, 4, 12, 4);
        ironSmall = nine(ud, "iron", 16, centred(13, 600, sk.text), 8, 2, 8, 2);
        panelSkin = nine(ud, "panel", 24, centred(12, 400, sk.text), 0, 0, 0, 0);
        h1 = DfAdminSkin.text(18, 700, sk.text, false);
        h2 = DfAdminSkin.text(15, 700, sk.text, false);
        groupText = DfAdminSkin.text(15, 700, sk.accent, false);
        rankText = DfAdminSkin.text(13, 700, sk.textDim, false);
        body = DfAdminSkin.text(14, 400, sk.text, false);
        bodyB = DfAdminSkin.text(14, 700, sk.text, false);
        dim = DfAdminSkin.text(13, 400, sk.textDim, false);
        small = DfAdminSkin.text(12, 400, sk.textDim, false);
        label = DfAdminSkin.text(12, 700, sk.textDim, false);
        ok = DfAdminSkin.text(13, 600, sk.ok, false);
        err = DfAdminSkin.text(13, 600, sk.danger, false);
        warn = DfAdminSkin.text(13, 600, sk.warn, false);
        accent = DfAdminSkin.text(14, 700, sk.accent, false);
    }

    // ---- build ------------------------------------------------------------------------------------------------------------

    static egc build(eba e) {
        boolean first = owner != e || win == null;
        owner = e;
        if (sk == null || first) skins(e.Ud);
        hints.clear();
        groupArgs.clear();
        searchEdit = qtyEdit = null;
        bar = null;
        builtVersion = DfUiCraft.version;
        bcs ud = e.Ud;
        int sw = ud.iqK.getWidth(), sh = ud.iqK.getHeight();
        bie[] skills = DfUiCraft.stationSkills();
        bie cur = null;
        for (int i = 0; i < skills.length; i++) if (skills[i].Type == skill) cur = skills[i];
        if (cur == null) {
            try {
                bie chosen = ud.bAx.bXl();
                for (int i = 0; i < skills.length; i++) if (chosen != null && skills[i].Type == chosen.Type) cur = skills[i];
            } catch (Throwable t) {
                // not known
            }
        }
        if (cur == null && skills.length > 0) cur = skills[0];
        if (cur != null && cur.Type != skill) opening(cur);
        aur ws = DfUiCraft.station();
        if (cur != null && ws != null) DfUiCraft.rememberSkill(ws.Type, cur.Type);
        String title = "Crafting" + (ws != null ? " - " + DfUiCraft.nameOf(ws) : "") + (DfUiCraft.city.length() > 0 ? ", " + DfUiCraft.city : "");
        // size and place: the remembered ones (this client), kept on the screen; first time: centred, as large as fits
        fkr frame = ud.byJ;
        SFSize inset = frame.ggb.iWk.Tl.bIy();
        int[] saved = loadPlace();
        int cwant = saved != null ? saved[2] : Math.min(1320, sw - 40) - inset.W, hwant = saved != null ? saved[3] : Math.min(860, sh - 60) - inset.H;
        int CW = Math.max(MIN_W, Math.min(cwant, sw - inset.W)), CH = Math.max(MIN_H, Math.min(hwant, sh - inset.H));
        SFSize size = new SFSize(CW, CH).h(inset);
        int px = saved != null ? saved[0] : (sw - size.W) / 2, py = saved != null ? saved[1] : Math.max(8, (sh - size.H) / 3);
        SFPoint pos = onScreen(px, py, size, sw, sh);
        SFSize max = new SFSize(Math.max(size.W, sw), Math.max(size.H, sh));
        win = new Win(pos, size, new SFSize(MIN_W, MIN_H).h(inset), max, title);
        builtW = CW;
        builtH = CH;
        builtPos = pos;
        root = new hfa(ud, null, SFPoint.ZERO, new SFSize(CW, CH), sk.panelWindow);
        win.y(root);
        int cw = CW - 2 * PAD;
        try {
            if (first || DfUiCraft.builtSkill != skill) DfUiCraft.requestOpen();
            if (cur == null) {
                text(root, PAD, 20, cw, 24, body, "You have none of the crafting skills of this workstation.");
            } else {
                DfUiCraft.build(cur);
                // top: one tab per crafting skill of the station, the character's levels on the right
                int tx = PAD, ty = 12;
                StringBuilder lv = new StringBuilder();
                for (int i = 0; i < skills.length; i++) {
                    gft g = DfUiCraft.game().aHN.d(skills[i]);
                    String nm = DfUiCraft.nameOf(skills[i]);
                    String lvl = g == null ? "" : DfUiCraft.fmt(g.getLevel());
                    int tw = Math.max(150, textW(nm + "  " + lvl, 15, 700) + 40);
                    bua t = button(root, tx, ty, tw, BTN_H + 2, skills[i].Type == skill ? go : iron, nm + "  " + lvl, new Act(A_SKILL, skills[i].Type));
                    hint(t, new String[]{nm, "Your skill: " + lvl, skills[i].Type == skill ? "Shown now" : "Click: show its recipes"});
                    tx += tw + 8;
                    lv.append(lv.length() > 0 ? "    " : "").append(nm).append(' ').append(lvl);
                }
                int y0 = ty + BTN_H + 2 + GAP, foot = 30, h = CH - y0 - foot;
                int LW = 270, RW = Math.max(440, cw * 38 / 100), MW = cw - LW - RW - 2 * GAP;
                left(PAD, y0, LW, h);
                middle(PAD + LW + GAP, y0, MW, h);
                right(PAD + LW + GAP + MW + GAP, y0, RW, h);
            }
            String n = DfUiCraft.notice;
            if (n.length() > 0 && System.currentTimeMillis() - DfUiCraft.noticeAt > 30000) n = "";
            if (n.length() == 0) n = "Crafting uses the materials and the tool in your backpack. Prepare bag packs them from your bank.";
            text(root, PAD + 4, CH - 26, cw, 22, DfUiCraft.noticeError ? err : small, DfUiAuctionWindowText.shorten(n, 180));
        } catch (Throwable t) {
            dkh.c(4, "DfCraft", "build: " + t);
            text(root, PAD, 40, cw, 22, err, "Could not build this window: " + t);
        }
        win.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        root.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        sig = signature();
        return win;
    }

    static int textW(String t, int size, int weight) {
        try {
            return ud().b(DfAdminSkin.font(size, weight), t).W;
        } catch (Throwable e) {
            return t.length() * 8;
        }
    }

    // ---- left: search, filters, Favourites, Recent, categories --------------------------------------------------------------

    static void left(int x, int y, int w, int h) {
        panel(root, x, y, w, h);
        int ix = x + IN, iw = w - 2 * IN, cy = y + IN;
        text(root, ix, cy, iw, 18, label, "SEARCH");
        cy += 20;
        searchEdit = edit(root, ix, cy, iw - 70, sk.editCard, searchText, new Act(A_FIND, 0));
        bua f = button(root, ix + iw - 64, cy, 64, FIELD_H, iron, "Find", new Act(A_FIND, 0));
        hint(f, new String[]{"Search", "Part of a recipe name, then Enter or Find. Empty = everything."});
        cy += FIELD_H + 14;
        text(root, ix, cy, iw, 18, label, "SHOW");
        cy += 20;
        int hw = (iw - 8) / 2;
        bua a = button(root, ix, cy, hw, BTN_H, canNow ? go : iron, "Can craft now", new Act(A_CANNOW, 0));
        hint(a, new String[]{"Can craft now", "Only recipes you have the skill, the tool and the materials (in your backpack) for."});
        bua b = button(root, ix + hw + 8, cy, hw, BTN_H, showLocked ? go : iron, "Show locked", new Act(A_LOCKED, 0));
        hint(b, new String[]{"Show locked", "Also list the recipes your skill is too low for (with the skill they need)."});
        cy += BTN_H + 8;
        String rl = rankFilter == -99 ? "Every rank" : DfUiCraft.rankName(rankFilter);
        bua r = button(root, ix, cy, iw, BTN_H, rankFilter == -99 ? iron : go, "Rank: " + rl, new Act(A_RANK, 0));
        hint(r, new String[]{"Rank filter", "Click to step through the ranks of this skill's recipes.", "Rank 1 = the game's lowest Weapon Rank, Rank 2 the next ..."});
        cy += BTN_H + 14;
        text(root, ix, cy, iw, 18, label, "RECIPES");
        cy += 20;
        int th = y + h - IN - cy, pw = iw - VP_CHROME + 8;
        hfa list = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 2;
        ry = treeRow(list, ry, pw, NODE_ALL, "All recipes", DfUiCraft.recipes.size(), 0, false);
        ry = treeRow(list, ry, pw, NODE_FAV, "Favourites", countIn(DfUiCraft.fav), 0, false);
        ry = treeRow(list, ry, pw, NODE_RECENT, "Recent", countIn(DfUiCraft.recent), 0, false);
        rect(list, 6, ry + 5, pw - 12, 1, sk.textMuted);
        ry += 12;
        if (DfUiCraft.tree != null) ry = nodes(list, ry, pw, DfUiCraft.tree, 0);
        list.aJ(pw, Math.max(ry + 8, th - 16));
        treeView = new cvv(ud(), null, new SFPoint(ix - 4, cy), new SFSize(iw + 8, th), sk.viewport);
        treeView.akR().bPe().a(list);
        root.c(treeView);
    }

    static int countIn(List res) {
        int n = 0;
        for (int i = 0; i < res.size(); i++) if (DfUiCraft.find(((Integer) res.get(i)).intValue()) != null) n++;
        return n;
    }

    static int nodes(hfa panel, int ry, int pw, DfUiCraft.Node n, int depth) {
        for (int i = 0; i < n.kids.size(); i++) {
            DfUiCraft.Node k = (DfUiCraft.Node) n.kids.get(i);
            boolean exp = open.contains(new Integer(k.type));
            String sign = k.kids.isEmpty() ? "" : exp ? "-  " : "+  ";
            ry = treeRow(panel, ry, pw, k.type, sign + k.name, k.count, depth, !k.kids.isEmpty());
            if (exp) ry = nodes(panel, ry, pw, k, depth + 1);
        }
        return ry;
    }

    static int treeRow(hfa panel, int y, int w, int type, String name, int count, int depth, boolean folder) {
        boolean sel = node == type;
        if (sel) rect(panel, 2, y + 1, w - 4, TREE_ROW - 2, sk.cardBg);
        int ix = 10 + depth * 16;
        text(panel, ix, y + 4, w - ix - 46, 22, sel ? accent : folder || type <= 0 ? bodyB : body, name);
        text(panel, w - 44, y + 5, 40, 22, small, String.valueOf(count));
        hit(panel, 2, y, w - 4, TREE_ROW, new Act(A_NODE, type), folder ? new String[]{name.replaceFirst("^[-+] +", ""), "Click: show it, open / close it"} : null);
        return y + TREE_ROW;
    }

    // ---- middle: the recipes by type, then by rank ---------------------------------------------------------------------------

    static List shown() {
        List r = new ArrayList();
        String q = searchText.trim().toLowerCase();
        List src = DfUiCraft.recipes;
        if (node == NODE_FAV || node == NODE_RECENT) {
            src = new ArrayList();
            List ids = node == NODE_FAV ? DfUiCraft.fav : DfUiCraft.recent;
            for (int i = 0; i < ids.size(); i++) {
                DfUiCraft.Recipe x = DfUiCraft.find(((Integer) ids.get(i)).intValue());
                if (x != null) src.add(x);
            }
        }
        for (int i = 0; i < src.size(); i++) {
            DfUiCraft.Recipe x = (DfUiCraft.Recipe) src.get(i);
            if (node > 0 && !x.cats.contains(new Integer(node))) continue;
            if (q.length() > 0 && x.name.toLowerCase().indexOf(q) < 0) continue;
            boolean un = DfUiCraft.unlocked(x);
            if (!showLocked && !un) continue;
            if (canNow && (!un || DfUiCraft.canMake(x) <= 0)) continue;
            if (rankFilter != -99 && x.rankNo != rankFilter) continue;
            r.add(x);
        }
        if (node != NODE_RECENT) {
            java.util.Collections.sort(r, new java.util.Comparator() {
                public int compare(Object a, Object b) {
                    DfUiCraft.Recipe x = (DfUiCraft.Recipe) a, y = (DfUiCraft.Recipe) b;
                    if (x.groupOrder != y.groupOrder) return x.groupOrder - y.groupOrder;
                    int rx = x.rankNo <= 0 ? 999 : x.rankNo, ry = y.rankNo <= 0 ? 999 : y.rankNo;
                    if (rx != ry) return rx - ry;
                    return x.name.compareToIgnoreCase(y.name);
                }
            });
        }
        return r;
    }

    static void middle(int x, int y, int w, int h) {
        panel(root, x, y, w, h);
        List list = shown();
        String where = node == NODE_ALL ? "All recipes" : node == NODE_FAV ? "Favourites" : node == NODE_RECENT ? "Recent" : DfUiCraft.resName(node);
        int ix = x + IN, iw = w - 2 * IN;
        text(root, ix, y + IN - 2, iw - 120, 26, h1, where);
        text(root, ix + iw - 120, y + IN + 2, 120, 22, dim, list.size() + (list.size() == 1 ? " recipe" : " recipes"));
        int ly = y + IN + 34, lh = y + h - IN - ly, pw = iw - VP_CHROME + 8;
        hfa panel = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 2;
        if (list.isEmpty()) text(panel, 10, ry + 6, pw - 20, 22, dim, node == NODE_FAV ? "No favourites yet: select a recipe and press Favourite." : "No recipe matches.");
        boolean grouped = node != NODE_RECENT;
        String group = null;
        int rank = -1;
        boolean hide = false;
        for (int i = 0; i < list.size(); i++) {
            DfUiCraft.Recipe r = (DfUiCraft.Recipe) list.get(i);
            if (grouped && !r.group.equals(group)) {
                group = r.group;
                rank = -1;
                int n = 0;
                boolean anyRank = false;
                for (int k = i; k < list.size() && ((DfUiCraft.Recipe) list.get(k)).group.equals(group); k++) {
                    n++;
                    if (((DfUiCraft.Recipe) list.get(k)).rankNo > 0) anyRank = true;
                }
                hide = collapsed.contains(group);
                if (ry > 2) ry += 6;
                rect(panel, 0, ry, pw, GROUP_H - 4, sk.railBg);
                text(panel, 10, ry + 5, pw - 80, 24, groupText, (hide ? "+   " : "-   ") + group);
                text(panel, pw - 64, ry + 7, 58, 22, dim, String.valueOf(n));
                groupArgs.add(group);
                hit(panel, 0, ry, pw, GROUP_H - 4, new Act(A_GROUP, groupArgs.size() - 1), new String[]{group, n + (n == 1 ? " recipe" : " recipes"), hide ? "Click: open" : "Click: close"});
                ry += GROUP_H;
                if (!anyRank) rank = -2;   // no rank in this type: no rank sub-headers
            }
            if (hide) continue;
            if (grouped && rank != -2 && r.rankNo != rank) {
                rank = r.rankNo;
                text(panel, 14, ry + 4, pw - 28, 20, rankText, DfUiCraft.rankName(rank).toUpperCase());
                rect(panel, 14, ry + RANK_H - 3, pw - 28, 1, sk.textMuted);
                ry += RANK_H;
            }
            ry = recipeRow(panel, ry, pw, r, !grouped);
        }
        panel.aJ(pw, Math.max(ry + 6, lh - 16));
        listView = new cvv(ud(), null, new SFPoint(ix - 4, ly), new SFSize(iw + 8, lh), sk.viewport);
        listView.akR().bPe().a(panel);
        root.c(listView);
    }

    static int recipeRow(hfa panel, int ry, int pw, DfUiCraft.Recipe r, boolean showRank) {
        boolean sel = r.res == selRes, un = DfUiCraft.unlocked(r);
        int can = un ? DfUiCraft.canMake(r) : 0;
        if (sel) rect(panel, 6, ry + 1, pw - 12, ROW_H - 2, sk.cardBg);
        itemIcon(panel, 18, ry + 4, 24, r.res);
        int nx = 50, rw = 170;
        String name = DfUiAuctionWindowText.shorten(r.name, 34) + (DfUiCraft.isFav(r.res) ? "  *" : "") + (showRank && r.rankNo > 0 ? "   " + DfUiCraft.rankName(r.rankNo) : "");
        text(panel, nx, ry + 6, pw - nx - rw - 8, 22, !un ? dim : sel ? bodyB : body, name);
        String right = !un ? "Needs " + DfUiCraft.needText(r) : can > 0 ? "Can make " + can : "No materials";
        text(panel, pw - rw - 8, ry + 7, rw, 22, !un ? err : can > 0 ? ok : dim, right);
        hit(panel, 0, ry, pw, ROW_H, new Act(A_ROW, r.res), new String[]{r.name, DfUiCraft.rankName(r.rankNo) + (r.rank >= 0 ? " (Weapon Rank " + DfUiCraft.fmt(r.rank) + " in the game data)" : ""),
            un ? "Requires " + DfUiCraft.needText(r) : "Locked: needs " + DfUiCraft.needText(r), can > 0 ? "You can make " + can + " with what you carry." : "You do not carry the materials / tool for one."});
        return ry + ROW_H;
    }

    // ---- right: the selected recipe, craft, Prepare bag, the queue ----------------------------------------------------------

    static void right(int x, int y, int w, int h) {
        int qh = 46 + Math.min(4, Math.max(1, DfUiCraft.queue.size())) * 34;
        int dh = h - qh - GAP;
        panel(root, x, y, w, dh);
        DfUiCraft.Recipe r = DfUiCraft.find(selRes);
        if (r == null) {
            text(root, x + IN + 4, y + IN + 6, w - 2 * IN, 24, h2, "Pick a recipe");
            text(root, x + IN + 4, y + IN + 34, w - 2 * IN, 22, dim, "Its materials, success chance and the craft buttons appear here.");
        } else if (DfUiCraft.deliverAsk) {
            deliverView(x, y, w, dh);
        } else if (DfUiCraft.quoteWanted) {
            prepareView(r, x, y, w, dh);
        } else {
            details(r, x, y, w, dh);
        }
        queueView(x, y + dh + GAP, w, qh);
    }

    static void details(DfUiCraft.Recipe r, int x, int y, int w, int h) {
        int ix = x + IN + 4, iw = w - 2 * IN - 8, iy = y + IN + 2;
        rect(root, ix, iy, 72, 72, sk.cardBg);
        itemIcon(root, ix + 4, iy + 4, 64, r.res);
        int tx = ix + 86, tw = iw - 86;
        boolean fv = DfUiCraft.isFav(r.res);
        bua fb = button(root, ix + iw - 120, iy, 120, 30, fv ? go : ironSmall, fv ? "Favourite *" : "Favourite", new Act(A_FAV, 0));
        hint(fb, new String[]{fv ? "Remove from your favourites" : "Add to your favourites (kept per character)"});
        text(root, tx, iy, tw - 128, 26, h1, DfUiAuctionWindowText.shorten(r.name, 30));
        text(root, tx, iy + 28, tw, 20, accent, r.group + "   " + DfUiCraft.rankName(r.rankNo));
        boolean un = DfUiCraft.unlocked(r);
        int ly = iy + 52;
        jhw[] req = r.r.rp();
        if (req != null) for (int i = 0; i < req.length && i < 3; i++) {
            float mine = 0;
            try {
                gft g = DfUiCraft.game().aHN.d(bie.hP(req[i].SkillType));
                mine = g == null ? 0 : g.getLevel();
            } catch (Throwable t) {
                // unknown
            }
            text(root, tx, ly, tw, 20, mine >= req[i].SkillLevel ? ok : err, "Requires " + DfUiCraft.skillName(req[i].SkillType) + " " + DfUiCraft.fmt(req[i].SkillLevel)
                    + "   (you " + DfUiCraft.fmt(mine) + ")");
            ly += 20;
        }
        int sy = Math.max(ly, iy + 80) + 10;
        String chance = "-", time = "-";
        try {
            if (un) chance = Math.round(r.g.f(r.r) * 100f) + "%";
            double t = r.g.g(r.r);
            if (t > 0) time = DfUiCraft.fmt(t) + " s each";
        } catch (Throwable t) {
            // keep "-"
        }
        text(root, ix, sy, iw / 2, 22, un ? bodyB : err, un ? "Success chance  " + chance : "Locked: needs " + DfUiCraft.needText(r));
        text(root, ix + iw / 2, sy, iw / 2, 22, dim, "Time  " + time + (r.r.eo() > 1 ? ", makes " + r.r.eo() : ""));
        sy += 30;
        List st = stats(r);
        if (!st.isEmpty()) {
            text(root, ix, sy, iw, 18, label, "STATS");
            sy += 20;
            int col = 0;
            for (int i = 0; i < st.size() && i < 8; i++) {
                text(root, ix + col * (iw / 2), sy, iw / 2 - 12, 18, small, DfUiAuctionWindowText.shorten((String) st.get(i), 40));
                col = 1 - col;
                if (col == 0) sy += 19;
            }
            if (col == 1) sy += 19;
            sy += 10;
        }
        // materials
        hou[] in = DfUiCraft.ingredients(r);
        int[] have = DfUiCraft.have(r);
        int qty = qty();
        int[] cx = {ix, ix + iw - 236, ix + iw - 160, ix + iw - 84};
        text(root, cx[0], sy, 220, 18, label, "MATERIALS FOR " + qty);
        text(root, cx[1], sy, 70, 18, label, "HAVE");
        text(root, cx[2], sy, 70, 18, label, "NEED");
        dck bh = text(root, cx[3], sy, 84, 18, label, "IN BANK");
        hint(bh, new String[]{"In bank", "Lying loose in your bank, all tabs (what is inside bags is not counted).", "Prepare bag packs from these."});
        sy += 22;
        int maxRows = Math.max(1, (y + h - 150 - sy) / 26);
        for (int i = 0, shownRows = 0; i < in.length && shownRows < maxRows; i++) {
            if (in[i] == null) continue;
            shownRows++;
            boolean tool = i == 0;
            int need = tool ? Math.max(1, in[i].jW) : in[i].jW * qty;
            int hv = i < have.length ? have[i] : 0;
            if (shownRows % 2 == 1) rect(root, ix - 4, sy - 2, iw + 8, 26, sk.cardBg);
            itemIcon(root, cx[0], sy + 1, 20, in[i].ResourceType);
            text(root, cx[0] + 28, sy + 2, cx[1] - cx[0] - 32, 20, body, DfUiAuctionWindowText.shorten(DfUiCraft.resName(in[i].ResourceType), 28) + (tool ? "  (tool)" : ""));
            text(root, cx[1], sy + 2, 70, 20, hv >= need ? ok : warn, DfUiAuction.gold(hv));
            text(root, cx[2], sy + 2, 70, 20, body, tool ? "1" : DfUiAuction.gold(need));
            text(root, cx[3], sy + 2, 84, 20, dim, DfUiCraft.bankLoaded ? DfUiAuction.gold(DfUiCraft.bankOf(in[i].ResourceType)) : "...");
            sy += 26;
        }
        // quantity, Max, Craft, Craft all, Prepare bag
        int by = y + h - IN - BTN_H - (DfUiCraft.prepareOn ? BTN_H + 10 : 0);
        int can = un ? DfUiCraft.canMake(r) : 0;
        text(root, ix, by + 8, 70, 22, label, "QUANTITY");
        qtyEdit = edit(root, ix + 74, by + 1, 64, sk.editCard, qtyText, new Act(A_CRAFT, 0));
        bua mx = button(root, ix + 144, by, 62, BTN_H, ironSmall, "Max", new Act(A_MAX, 0));
        hint(mx, new String[]{"Max", "As many as your backpack's materials allow (" + can + ")."});
        int bw = (iw - 216 - 8) / 2;
        bua cr = button(root, ix + 216, by, bw, BTN_H, un && can > 0 ? go : iron, "Craft", new Act(A_CRAFT, 0));
        hint(cr, new String[]{"Craft", "Adds the quantity to the queue (the game crafts it item by item)."});
        bua ca = button(root, ix + 216 + bw + 8, by, bw, BTN_H, un && can > 0 ? go : iron, "Craft all (" + can + ")", new Act(A_ALL, 0));
        hint(ca, new String[]{"Craft all", "Queues everything your backpack's materials allow."});
        if (DfUiCraft.prepareOn) {
            bua pb = button(root, ix, by + BTN_H + 10, iw, BTN_H, iron, "Prepare bag from my bank for " + qty + "...", new Act(A_PREPARE, 0));
            hint(pb, new String[]{"Prepare bag", "The server packs a bag in your bank with the tool and the materials for this quantity.",
                "Fee " + DfUiAuction.gold(DfUiCraft.fee) + " gold. You confirm first; then you can have it delivered to your backpack (" + DfUiAuction.gold(DfUiCraft.deliveryFee) + ")."});
        }
    }

    static List stats(DfUiCraft.Recipe r) {
        List l = new ArrayList();
        try {
            dsy[] a = r.a.EW();
            for (int i = 0; a != null && i < a.length; i++) {
                if (a[i] == null) continue;
                String n = nc.bg(a[i].getType());
                if (n == null || n.equals("Display Name") || n.equals("Durability Max")) continue;
                if (n.equals("Weapon Attack Time Multiplier")) n = "Attack Speed";
                else if (n.equals("Durability")) n = "Base Durability";
                l.add(n + ": " + a[i].toString());
            }
        } catch (Throwable t) {
            // no stats
        }
        return l;
    }

    static int qty() {
        long q = DfUiAuction.l(qtyText);
        return (int) Math.max(1, Math.min(999, q));
    }

    // ---- Prepare bag: confirm, then the delivery question ---------------------------------------------------------------------

    static void prepareView(DfUiCraft.Recipe r, int x, int y, int w, int h) {
        int ix = x + IN + 4, iw = w - 2 * IN - 8, ty = y + IN + 2;
        text(root, ix, ty, iw, 26, h1, "Prepare bag");
        ty += 28;
        text(root, ix, ty, iw, 22, dim, qty() + " x " + DfUiAuctionWindowText.shorten(r.name, 36) + ", packed in your bank");
        ty += 34;
        String[] q = DfUiCraft.quote;
        int fy = y + h - IN - BTN_H;
        if (q == null || q.length < 15 || DfUiAuction.l(q[0]) != r.res) {
            text(root, ix, ty, iw, 22, dim, "Asking the server what it can pack...");
            button(root, ix, fy, 140, BTN_H, iron, "Back", new Act(A_BACK, 0));
            return;
        }
        int asked = (int) DfUiAuction.l(q[1]), crafts = (int) DfUiAuction.l(q[2]);
        String why = q[14];
        if (crafts < asked && crafts > 0) {
            text(root, ix, ty, iw, 22, warn, "Your bank holds enough for " + crafts + " complete craft" + (crafts == 1 ? "" : "s") + ", not " + asked + ".");
            ty += 24;
        }
        if (q[13].length() > 0) {
            text(root, ix, ty, iw, 18, label, "MISSING FOR " + asked);
            ty += 20;
            ty = pairs(q[13], ix + 8, ty, iw - 8, err) + 8;
        }
        if (why.length() > 0) {
            text(root, ix, ty + 4, iw, 22, err, DfUiAuctionWindowText.shorten(why, 80));
            button(root, ix, fy, 140, BTN_H, iron, "Back", new Act(A_BACK, 0));
            return;
        }
        text(root, ix, ty, iw, 18, label, "PACKED FROM YOUR BANK - " + crafts + " COMPLETE CRAFT" + (crafts == 1 ? "" : "S"));
        ty += 20;
        ty = pairs(q[12], ix + 8, ty, iw - 8, body) + 12;
        String bag = q[5].equals("bank") ? "An empty bag from your bank" : q[5].startsWith("buy:") ? "A new " + DfUiCraft.resName((int) DfUiAuction.l(q[5].substring(4))) : "-";
        String tool = q[7].equals("carried") ? "You carry one - not packed" : q[7].startsWith("bank") ? "Yours from the bank (most durability left)"
                : q[7].startsWith("buy:") ? "A new " + DfUiCraft.resName((int) DfUiAuction.l(q[7].substring(4))) + " at the vendor price" : "None needed";
        ty = costRow(ix, ty, iw, "Bag", bag, DfUiAuction.l(q[4]));
        ty = costRow(ix, ty, iw, "Tool", tool, DfUiAuction.l(q[6]));
        ty = costRow(ix, ty, iw, "Service fee", "Preparing the bag", DfUiAuction.l(q[3]));
        rect(root, ix, ty + 2, iw, 1, sk.textMuted);
        ty += 10;
        long total = DfUiAuction.l(q[9]);
        text(root, ix, ty, iw - 140, 26, h2, "Total");
        text(root, ix + iw - 140, ty, 140, 26, accent, DfUiAuction.gold(total) + " gold");
        ty += 28;
        text(root, ix, ty, iw, 20, small, "Paid from your backpack first (" + DfUiAuction.gold(DfUiAuction.l(q[10])) + "), then your bank (" + DfUiAuction.gold(DfUiAuction.l(q[11])) + ").");
        ty += 20;
        text(root, ix, ty, iw, 20, small, "After that you can have it delivered to your backpack for " + DfUiAuction.gold(DfUiAuction.l(q[8])) + " gold.");
        bua okb = button(root, ix, fy, iw - 150, BTN_H, go, "Prepare the bag - " + DfUiAuction.gold(total) + " gold", new Act(A_CONFIRM, 0));
        hint(okb, new String[]{"Prepare the bag now", "The server checks everything again; nothing is charged if anything changed."});
        button(root, ix + iw - 140, fy, 140, BTN_H, iron, "Cancel", new Act(A_BACK, 0));
    }

    static int costRow(int x, int y, int w, String what, String detail, long price) {
        text(root, x, y, 110, 22, bodyB, what);
        text(root, x + 110, y, w - 110 - 120, 22, dim, DfUiAuctionWindowText.shorten(detail, 44));
        text(root, x + w - 120, y, 120, 22, price > 0 ? body : ok, price > 0 ? DfUiAuction.gold(price) + " gold" : "free");
        return y + 26;
    }

    /** the bag is ready in the bank: "Deliver it to your backpack for 2,000 gold?" */
    static void deliverView(int x, int y, int w, int h) {
        int ix = x + IN + 4, iw = w - 2 * IN - 8, ty = y + IN + 2;
        text(root, ix, ty, iw, 26, h1, "Your bag is ready");
        ty += 34;
        text(root, ix, ty, iw, 22, ok, "It is in your bank with the tool and the materials.");
        ty += 40;
        text(root, ix, ty, iw, 26, h2, "Deliver it to your backpack for " + DfUiAuction.gold(DfUiCraft.deliveryFee) + " gold?");
        ty += 30;
        text(root, ix, ty, iw, 20, small, "Refused and not charged when the bag would put you over your weight limit - it then waits in your bank.");
        int fy = ty + 40;
        bua d = button(root, ix, fy, (iw - 10) / 2, BTN_H + 4, go, "Deliver - " + DfUiAuction.gold(DfUiCraft.deliveryFee) + " gold", new Act(A_DELIVER, 0));
        hint(d, new String[]{"Deliver", "The bag goes into your backpack now."});
        bua l = button(root, ix + (iw - 10) / 2 + 10, fy, (iw - 10) / 2, BTN_H + 4, iron, "Leave in bank", new Act(A_LEAVE, 0));
        hint(l, new String[]{"Leave in bank", "Free. Take the bag from your bank yourself."});
    }

    static int pairs(String s, int x, int y, int w, evp style) {
        String[] f = DfUiCraft.split(s, ';');
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < f.length; i++) {
            int c = f[i].indexOf(':');
            if (c <= 0) continue;
            String one = DfUiAuction.gold(DfUiAuction.l(f[i].substring(c + 1))) + " " + DfUiCraft.resName((int) DfUiAuction.l(f[i].substring(0, c)));
            if (line.length() > 0 && line.length() + one.length() > 56) {
                text(root, x, y, w, 20, style, line.toString());
                y += 21;
                line.setLength(0);
            }
            line.append(line.length() > 0 ? ",  " : "").append(one);
        }
        if (line.length() > 0) {
            text(root, x, y, w, 20, style, line.toString());
            y += 21;
        }
        return y;
    }

    // ---- the queue -----------------------------------------------------------------------------------------------------------

    static void queueView(int x, int y, int w, int h) {
        panel(root, x, y, w, h);
        int ix = x + IN + 4, iw = w - 2 * IN - 8;
        text(root, ix, y + IN - 2, iw, 20, label, "CRAFT QUEUE" + (DfUiCraft.queue.isEmpty() ? "" : "  (" + DfUiCraft.queue.size() + ")"));
        int ry = y + IN + 22;
        if (DfUiCraft.queue.isEmpty()) text(root, ix, ry + 4, iw, 22, dim, "Empty. Craft adds a series here; the game crafts it item by item.");
        for (int i = 0; i < DfUiCraft.queue.size() && i < 4; i++) {
            DfUiCraft.Job j = (DfUiCraft.Job) DfUiCraft.queue.get(i);
            itemIcon(root, ix, ry + 4, 24, j.res);
            text(root, ix + 32, ry + 6, iw - 300, 22, i == 0 ? bodyB : body, DfUiAuctionWindowText.shorten(j.name, 24) + "  x" + j.qty);
            String st = !j.sent ? "Waiting" : j.stopping ? "Stopping after this item" : j.seenActive ? "Crafting " + Math.max(1, j.started) + " of " + j.qty : "Starting...";
            text(root, ix + iw - 250, ry + 3, 140, 20, i == 0 && j.sent ? accent : dim, st);
            if (i == 0 && j.sent) {
                rect(root, ix + iw - 250, ry + 25, 130, 4, sk.railBg);
                barW = 130;
                bar = rect(root, ix + iw - 250, ry + 25, 1, 4, sk.accent);
            }
            bua c = button(root, ix + iw - 100, ry + 2, 100, 30, ironSmall, i == 0 && j.sent ? "Stop" : "Cancel", new Act(A_CANCEL, i));
            hint(c, new String[]{i == 0 && j.sent ? "Stop the series after the current item (nothing is lost)" : "Remove from the queue"});
            ry += 34;
        }
        if (DfUiCraft.queue.size() > 4) text(root, ix + 32, ry - 4, iw - 40, 18, small, "+ " + (DfUiCraft.queue.size() - 4) + " more");
    }

    // ---- polling, actions -------------------------------------------------------------------------------------------------------

    /** what the window shows that can change without an action: backpack materials, the queue, the running item */
    static long signature() {
        long s = DfUiCraft.version * 31L + DfUiCraft.queue.size();
        try {
            DfUiCraft.Recipe r = DfUiCraft.find(selRes);
            if (r != null) {
                int[] h = DfUiCraft.have(r);
                for (int i = 0; i < h.length; i++) s = s * 31 + h[i];
            }
            List l = DfUiCraft.recipes;
            for (int i = 0; i < l.size(); i++) s = s * 7 + DfUiCraft.canMake((DfUiCraft.Recipe) l.get(i));
        } catch (Throwable t) {
            // keep
        }
        return s;
    }

    static void poll() {
        eba o = owner;
        if (o == null || !o.aGQ()) return;
        long now = System.currentTimeMillis();
        try {
            if (watchPlace(now)) return;
        } catch (Throwable t) {
            // keep the window as it is
        }
        if (builtVersion != DfUiCraft.version) {
            rebuild();
            return;
        }
        if (now >= nextSig) {
            nextSig = now + 1000;
            if (signature() != sig) {
                rebuild();
                return;
            }
        }
        try {
            if (bar != null && bar.isInitialized()) bar.aJ(Math.max(1, (int) (barW * DfUiCraft.progress(ud()))), 4);
        } catch (Throwable t) {
            bar = null;
        }
        restoreScroll();
    }

    // ---- position / size (this client), on the screen -----------------------------------------------------------------------------

    static final int MIN_W = 1060, MIN_H = 640;
    static int builtW, builtH, lastW, lastH;
    static SFPoint builtPos, lastPos;
    static long placeChangedAt, resizedAt;

    /** a move or resize by the player: saved once it settles; a resize rebuilds the layout at the new size; off-screen = moved back */
    static boolean watchPlace(long now) {
        if (win == null || root == null || !root.isInitialized()) return false;
        int w = root.getWidth(), h = root.getHeight();
        SFPoint p = win.aFX();
        if (w != builtW || h != builtH) {
            if (resizedAt == 0 || w != lastW || h != lastH) {
                resizedAt = now;
                lastW = w;
                lastH = h;
            } else if (now - resizedAt > 600) {   // the grip was let go: a new layout at that size
                resizedAt = 0;
                savePlace(p.X, p.Y, w, h);
                rebuild();
                return true;
            }
            return false;
        }
        if (builtPos == null || p.X != builtPos.X || p.Y != builtPos.Y) {
            if (placeChangedAt == 0 || lastPos == null || p.X != lastPos.X || p.Y != lastPos.Y) {
                placeChangedAt = now;
                lastPos = p;
            } else if (now - placeChangedAt > 600) {   // dropped: keep it on the screen, remember it
                placeChangedAt = 0;
                SFPoint okp = onScreen(p.X, p.Y, win.getSize(), ud().iqK.getWidth(), ud().iqK.getHeight());
                if (okp.X != p.X || okp.Y != p.Y) win.x(okp);
                builtPos = okp;
                savePlace(okp.X, okp.Y, w, h);
            }
        }
        return false;
    }

    /** the whole window on the screen (when it is larger than the screen: its top left corner) */
    static SFPoint onScreen(int x, int y, SFSize size, int sw, int sh) {
        return new SFPoint(Math.max(0, Math.min(x, sw - size.W)), Math.max(0, Math.min(y, sh - size.H)));
    }

    static java.io.File placeFile() {
        String base = System.getenv("LOCALAPPDATA");
        if (base == null || base.length() == 0) base = System.getProperty("user.home") + java.io.File.separator + "AppData" + java.io.File.separator + "Local";
        return new java.io.File(base + java.io.File.separator + "DFInfinite64", "craft_window.txt");
    }

    /** {x, y, client w, client h} or null */
    static int[] loadPlace() {
        try {
            byte[] b = DfPrefsIO.readFile(placeFile());
            if (b == null) return null;
            String[] f = new String(b, "UTF-8").trim().split("\\s+");
            if (f.length < 4) return null;
            return new int[]{Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])};
        } catch (Throwable t) {
            return null;
        }
    }

    static void savePlace(int x, int y, int w, int h) {
        try {
            java.io.File f = placeFile();
            f.getParentFile().mkdirs();
            DfPrefsIO.writeFile(f, (x + " " + y + " " + w + " " + h + "\n").getBytes("UTF-8"));
        } catch (Throwable t) {
            dkh.c(4, "DfCraft", "window place: " + t);
        }
    }

    static void collect() {
        if (searchEdit != null) searchText = DfAdminWindow.text(searchEdit);
        if (qtyEdit != null) qtyText = DfAdminWindow.text(qtyEdit);
        treeScroll = DfUiAuctionWindow.scroll(treeView);
        listScroll = DfUiAuctionWindow.scroll(listView);
    }

    static void restoreScroll() {
        try {
            if (treeScroll > 0 && treeView != null && treeView.isInitialized()) {
                ((esa) treeView.akR().bPe()).g(SFDimension.VERTICAL, treeScroll);
                treeScroll = -1;
            }
            if (listScroll > 0 && listView != null && listView.isInitialized()) {
                ((esa) listView.akR().bPe()).g(SFDimension.VERTICAL, listScroll);
                listScroll = -1;
            }
        } catch (Throwable t) {
            treeScroll = listScroll = -1;
        }
    }

    static void rebuild() {
        eba o = owner;
        if (o == null || !o.aGQ()) return;
        collect();
        int ts = treeScroll, ls = listScroll;
        if (win != null && root != null && root.isInitialized()) {   // the next build places it from the remembered place
            SFPoint p = win.aFX();
            int[] cur = loadPlace();
            if (cur == null || cur[0] != p.X || cur[1] != p.Y || cur[2] != root.getWidth() || cur[3] != root.getHeight()) savePlace(p.X, p.Y, root.getWidth(), root.getHeight());
        }
        o.hA(false);
        o.hA(true);
        treeScroll = ts;
        listScroll = ls;
    }

    static void act(int kind, int arg) {
        collect();
        DfUiCraft.Recipe r = DfUiCraft.find(selRes);
        switch (kind) {
            case A_CLOSE:
                close();
                return;
            case A_SKILL: {
                aur ws = DfUiCraft.station();
                if (ws != null) DfUiCraft.rememberSkill(ws.Type, arg);
                skill = arg;
                node = NODE_ALL;
                selRes = -1;
                DfUiCraft.quoteWanted = DfUiCraft.deliverAsk = false;
                treeScroll = listScroll = -1;
                break;
            }
            case A_NODE:
                if (arg > 0) {
                    Integer k = new Integer(arg);
                    if (node == arg && open.contains(k)) open.remove(k);
                    else open.add(k);
                }
                node = arg;
                listScroll = -1;
                break;
            case A_GROUP: {
                if (arg < 0 || arg >= groupArgs.size()) return;
                Object g = groupArgs.get(arg);
                if (!collapsed.remove(g)) collapsed.add(g);
                break;
            }
            case A_ROW:
                selRes = arg;
                if (!DfUiCraft.deliverAsk) DfUiCraft.quoteWanted = false;
                break;
            case A_FIND:
                listScroll = -1;
                break;
            case A_CANNOW:
                canNow = !canNow;
                break;
            case A_LOCKED:
                showLocked = !showLocked;
                break;
            case A_RANK: {
                List ranks = new ArrayList();
                boolean none = false;
                for (int i = 0; i < DfUiCraft.recipes.size(); i++) {
                    int v = ((DfUiCraft.Recipe) DfUiCraft.recipes.get(i)).rankNo;
                    if (v <= 0) none = true;
                    else if (!ranks.contains(new Integer(v))) ranks.add(new Integer(v));
                }
                java.util.Collections.sort(ranks);
                List cyc = new ArrayList();
                cyc.add(new Integer(-99));
                cyc.addAll(ranks);
                if (none) cyc.add(new Integer(0));
                int at = cyc.indexOf(new Integer(rankFilter));
                rankFilter = ((Integer) cyc.get((at + 1) % cyc.size())).intValue();
                listScroll = -1;
                break;
            }
            case A_FAV:
                if (r != null) DfUiCraft.send("!craft fav " + r.res + " " + (DfUiCraft.isFav(r.res) ? 0 : 1));
                break;
            case A_MAX:
                if (r != null) qtyText = String.valueOf(Math.max(1, DfUiCraft.canMake(r)));
                break;
            case A_CRAFT:
                if (r == null) return;
                if (!DfUiCraft.unlocked(r)) {
                    DfUiCraft.say("Your skill is too low: " + r.name + " needs " + DfUiCraft.needText(r) + ".", true);
                    break;
                }
                DfUiCraft.enqueue(r, qty());
                break;
            case A_ALL: {
                if (r == null) return;
                int n = DfUiCraft.unlocked(r) ? DfUiCraft.canMake(r) : 0;
                if (n <= 0) DfUiCraft.say("You do not carry the materials and the tool for one " + r.name + ".", true);
                else DfUiCraft.enqueue(r, n);
                break;
            }
            case A_CANCEL:
                DfUiCraft.cancel(arg);
                break;
            case A_PREPARE:
                if (r == null) return;
                DfUiCraft.quoteWanted = true;
                DfUiCraft.deliverAsk = false;
                DfUiCraft.quote = null;
                DfUiCraft.send("!craft quote " + r.skill.Type + " " + r.res + " " + qty());
                break;
            case A_CONFIRM: {
                String[] q = DfUiCraft.quote;
                if (r == null || q == null || q.length < 15) return;
                DfUiCraft.send("!craft prepare " + r.skill.Type + " " + r.res + " " + qty() + " 0 " + DfUiAuction.l(q[9]));
                DfUiCraft.say("Preparing the bag...", false);
                break;
            }
            case A_DELIVER:
                DfUiCraft.send("!craft deliver");
                DfUiCraft.say("Delivering the bag...", false);
                break;
            case A_LEAVE:
                DfUiCraft.deliverAsk = false;
                DfUiCraft.quoteWanted = false;
                DfUiCraft.say("The bag waits in your bank.", false);
                break;
            case A_BACK:
                DfUiCraft.quoteWanted = false;
                break;
            default:
                return;
        }
        rebuild();
    }

    final static class Act
    implements hcz, kii {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfCraft", "action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    // ---- building blocks ---------------------------------------------------------------------------------------------------------

    static dck text(alc parent, int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(ud(), new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, s);
        parent.c(t);
        return t;
    }

    static void hint(eqi c, String[] lines) {
        hints.add(c);
        hints.add(lines);
    }

    static bua button(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(ud(), null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    /** the creator's 9-slice panel (cc9/panel, 24 px corners) as a backdrop: a text-less button without a click handler */
    static void panel(alc parent, int x, int y, int w, int h) {
        parent.c(new bua(ud(), null, new SFPoint(x, y), new SFSize(Math.max(48, w), Math.max(48, h)), SFControlButton$Mode.Click, panelSkin, ""));
    }

    static void itemIcon(alc parent, int x, int y, int s, int res) {
        try {
            aur a = res > 0 ? aur.gb(res) : null;
            lzk l = a == null ? null : a.kS();
            if (l == null) return;
            DfUiOverlay o = new DfUiOverlay(ud(), new SFPoint(x, y), new SFSize(s, s), l);
            o.a(new SFVector2((float) s / (float) l.ang.W, (float) s / (float) l.ang.H));
            parent.c(o);
        } catch (Throwable t) {
            // no icon for this type
        }
    }

    static bpb edit(alc parent, int x, int y, int w, alj style, String text, kii enter) {
        bpb e = new bpb(ud(), null, new SFPoint(x, y), new SFSize(w, FIELD_H), style, 60);
        e.Uy().iJ(text == null ? "" : text);
        if (enter != null) e.bTL().a(true, enter, KEY_ENTER, SFKeyModifier.SetOfNone);
        e.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        parent.c(e);
        return e;
    }

    static att rect(alc parent, int x, int y, int w, int h, SFColorRGBA c) {
        DfUiOverlay r = new DfUiOverlay(ud(), new SFPoint(x, y), new SFSize(Math.max(1, w), Math.max(1, h)), FLAT);
        r.b(c);
        parent.c(r);
        return r;
    }

    static void hit(alc parent, int x, int y, int w, int h, hcz cb, String[] hint) {
        if (w <= 0 || h <= 0) return;
        Hit a = new Hit(new SFPoint(x, y), new SFSize(w, h));
        a.eB().a(true, cb);
        parent.c(a);
        if (hint != null) hint(a, hint);
    }

    final static class Hit
    extends gh {
        Hit(SFPoint pos, SFSize size) {
            super(ud(), null, pos, size, SFControlButton$Mode.Click, sk.control);
        }
    }
}
