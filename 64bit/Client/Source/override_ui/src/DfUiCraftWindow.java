// override_ui (crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md, mockup v1 "build it as shown"): the content of
// the game's CRAFTING window (eba). Title: the workstation, its city and the relevant skill levels. Left: recipe search,
// Favourites, Recent, the category tree (the game's resource tree under the station's crafting roots), filters "Can craft now",
// "Show locked" and a rank filter. Middle: the recipe list GROUPED BY RANK (the game's Weapon Rank, R0 R1 ... = rank 0 10 ...; one
// header per rank, names in order within it, recipes without a rank last), each row with "can make N" or, when locked, the
// skill it needs. Right: the selected recipe (icon, stats, required skills, success chance, time), materials have / need and
// what the bank holds, quantity with Max, Craft and Craft all, Prepare bag (confirm panel), and the craft queue with progress
// and a cancel per entry. Built in the /admin skin like the Auction House window; rebuilt when the model changes.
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

final class DfUiCraftWindow {
    static final int KEY_ESC = 27, KEY_ENTER = 13, FIELD_H = 30, PAD = 12, ROW_H = 26, TREE_ROW = 24, VP_CHROME = 34;
    static final int A_CLOSE = 0, A_SKILL = 1, A_NODE = 2, A_ROW = 3, A_FIND = 4, A_CANNOW = 5, A_LOCKED = 6, A_RANK = 7, A_FAV = 8, A_MAX = 9,
            A_CRAFT = 10, A_ALL = 11, A_CANCEL = 12, A_PREPARE = 13, A_CONFIRM = 14, A_BACK = 15, A_DELIVER = 16, A_TOGGLE = 17;
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    static final int NODE_ALL = 0, NODE_FAV = -1, NODE_RECENT = -2;

    // view state kept over rebuilds
    static int skill = -1, node = NODE_ALL, selRes = -1, rankFilter = -99;   // -99 all ranks, -1 no rank
    static boolean canNow, showLocked = true, deliver;
    static String searchText = "", qtyText = "1";
    static final java.util.Set open = new java.util.HashSet();   // Integer: expanded categories

    static eba owner;
    static DfAdminSkin sk;
    static egc win;
    static hfa root;
    static bpb searchEdit, qtyEdit;
    static cvv treeView, listView;
    static int treeScroll = -1, listScroll = -1, builtVersion = -1;
    static long sig, nextSig;
    static att bar;
    static int barW;
    static final List hints = new ArrayList(), args = new ArrayList();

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

    final static class Win
    extends egc {
        Win(SFPoint pos, SFSize size) {
            super(ud(), (String) null, pos, size, sk.windowFrame);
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

    // ---- build ------------------------------------------------------------------------------------------------------------

    static egc build(eba e) {
        boolean first = owner != e || win == null;
        owner = e;
        if (sk == null || first) sk = new DfAdminSkin(e.Ud);
        hints.clear();
        args.clear();
        searchEdit = qtyEdit = null;
        bar = null;
        builtVersion = DfUiCraft.version;
        bcs ud = e.Ud;
        int ed = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H;
        int sw = ud.iqK.getWidth(), sh = ud.iqK.getHeight();
        int W = Math.max(980, Math.min(1260, sw - 40)), H = Math.max(620, Math.min(820, sh - 60));
        SFSize size = new SFSize(W, H);
        SFPoint pos = ud.e(new SFPoint(Math.max(0, (sw - W) / 2), Math.max(8, (sh - H) / 3)), size);
        win = new Win(pos, size);
        bie[] skills = DfUiCraft.stationSkills();
        bie cur = null;
        for (int i = 0; i < skills.length; i++) if (skills[i].Type == skill) cur = skills[i];
        if (cur == null) {
            try {
                bie chosen = ud.bAx.bXl();
                for (int i = 0; i < skills.length; i++) if (chosen != null && skills[i].Type == chosen.Type) cur = skills[i];
            } catch (Throwable t) {
                // the prompt's choice is not known
            }
        }
        if (cur == null && skills.length > 0) cur = skills[0];
        if (cur != null && cur.Type != skill) {
            skill = cur.Type;
            node = NODE_ALL;
            selRes = -1;
            DfUiCraft.quoteWanted = false;
        }
        aur ws = DfUiCraft.station();
        String title = "Crafting" + (ws != null ? " - " + DfUiCraft.nameOf(ws) : "") + (DfUiCraft.city.length() > 0 ? ", " + DfUiCraft.city : "");
        label(win, ed + 8, 0, 520, barH, sk.title, title);
        StringBuilder lv = new StringBuilder();
        for (int i = 0; i < skills.length; i++) {
            gft g = DfUiCraft.game().aHN.d(skills[i]);
            if (g != null) lv.append(lv.length() > 0 ? "   " : "").append(DfUiCraft.nameOf(skills[i])).append(' ').append(DfUiCraft.fmt(g.getLevel()));
        }
        label(win, ed + 530, 0, W - ed - 580, barH, sk.small, lv.toString());
        jat cl = icon(win, W - ed - 8 - 24, (barH - 24) / 2, sk.iconClose, new Act(A_CLOSE, 0));
        hint(cl, new String[]{"Close", "Leaves the workstation (Esc too). A running series stops."});
        SFSize client = win.bWC();
        root = new hfa(ud, null, SFPoint.ZERO, client, sk.panelWindow);
        win.y(root);
        int cw = client.W - 2 * PAD, ch = client.H;
        try {
            if (first || DfUiCraft.builtSkill != skill) DfUiCraft.requestOpen();
            if (cur == null) {
                text(root, PAD, 16, cw, 22, sk.body, "You have none of the crafting skills of this workstation.");
            } else {
                DfUiCraft.build(cur);
                int y0 = 8;
                for (int i = 0; i < skills.length && skills.length > 1; i++) {
                    button(root, PAD + i * 170, y0, 160, 28, skills[i].Type == skill ? sk.btnNavActive : sk.btnNav, DfUiCraft.nameOf(skills[i]), new Act(A_SKILL, skills[i].Type));
                }
                if (skills.length > 1) y0 += 36;
                int foot = 28, h = ch - y0 - foot;
                int LW = 240, MW = Math.max(340, (cw - LW) * 44 / 100), RW = cw - LW - MW - 20;
                left(PAD, y0, LW, h);
                middle(PAD + LW + 10, y0, MW, h);
                right(PAD + LW + MW + 20, y0, RW, h);
            }
            String n = DfUiCraft.notice;
            if (n.length() > 0 && System.currentTimeMillis() - DfUiCraft.noticeAt > 30000) n = "";
            if (n.length() == 0) n = "Crafting uses the materials and the tool in your backpack. Prepare bag packs them from your bank.";
            text(root, PAD, ch - 24, cw, 22, DfUiCraft.noticeError ? sk.errText : sk.small, DfUiAuctionWindowText.shorten(n, 170));
        } catch (Throwable t) {
            dkh.c(4, "DfCraft", "build: " + t);
            text(root, PAD, 40, cw, 22, sk.errText, "Could not build this window: " + t);
        }
        win.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        root.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        sig = signature();
        return win;
    }

    // ---- left: search, Favourites, Recent, categories, filters ---------------------------------------------------------------

    static void left(int x, int y, int w, int h) {
        searchEdit = edit(root, x, y, w - 64, sk.editCard, searchText, new Act(A_FIND, 0));
        bua f = button(root, x + w - 58, y, 58, FIELD_H, sk.btnSecondaryCard, "Find", new Act(A_FIND, 0));
        hint(f, new String[]{"Search", "Part of a recipe name, then Enter or Find. Empty = everything."});
        int fy = y + FIELD_H + 6;
        bua a = button(root, x, fy, w / 2 - 3, 28, canNow ? sk.btnPrimaryCard : sk.btnSecondaryCard, "Can craft now", new Act(A_CANNOW, 0));
        hint(a, new String[]{"Can craft now", "Only recipes you have the skill, the tool and the materials (in your backpack) for."});
        bua b = button(root, x + w / 2 + 3, fy, w / 2 - 3, 28, showLocked ? sk.btnPrimaryCard : sk.btnSecondaryCard, "Show locked", new Act(A_LOCKED, 0));
        hint(b, new String[]{"Show locked", "Also list the recipes your skill is too low for (with the skill they need)."});
        fy += 34;
        bua r = button(root, x, fy, w, 28, rankFilter == -99 ? sk.btnSecondaryCard : sk.btnPrimaryCard, "Rank: " + (rankFilter == -99 ? "all" : rankFilter == -1 ? "no rank" : DfUiCraft.rankLabel(rankFilter)), new Act(A_RANK, 0));
        hint(r, new String[]{"Rank filter", "Click to step through the ranks of this skill's recipes (the game's Weapon Rank)."});
        int ty = fy + 34, th = y + h - ty;
        int pw = w - VP_CHROME;
        hfa panel = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 4;
        ry = treeRow(panel, ry, pw, NODE_ALL, "All recipes (" + DfUiCraft.recipes.size() + ")", 0, false);
        ry = treeRow(panel, ry, pw, NODE_FAV, "Favourites (" + countIn(DfUiCraft.fav) + ")", 0, false);
        ry = treeRow(panel, ry, pw, NODE_RECENT, "Recent (" + countIn(DfUiCraft.recent) + ")", 0, false);
        ry += 6;
        if (DfUiCraft.tree != null) ry = nodes(panel, ry, pw, DfUiCraft.tree, 0);
        panel.aJ(pw, Math.max(ry + 8, th - 16));
        treeView = new cvv(ud(), null, new SFPoint(x, ty), new SFSize(w, th), sk.viewport);
        treeView.akR().bPe().a(panel);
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
            String sign = k.kids.isEmpty() ? "   " : exp ? "-  " : "+  ";
            ry = treeRow(panel, ry, pw, k.type, DfUiAuctionWindow.indent(depth) + sign + k.name + " (" + k.count + ")", depth, !k.kids.isEmpty());
            if (exp) ry = nodes(panel, ry, pw, k, depth + 1);
        }
        return ry;
    }

    static int treeRow(hfa panel, int y, int w, int type, String label, int depth, boolean folder) {
        boolean sel = node == type;
        if (sel) rect(panel, 2, y, w - 4, TREE_ROW - 2, sk.cardBg);
        text(panel, 8, y + 2, w - 12, 22, sel ? sk.accentText : folder || type <= 0 ? sk.bodyBold : sk.body, label);
        hit(panel, 2, y, w - 4, TREE_ROW - 2, new Act(A_NODE, type), folder ? new String[]{"Click: show this category, open / close it"} : null);
        return y + TREE_ROW;
    }

    // ---- middle: the recipe list grouped by rank ---------------------------------------------------------------------------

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
            if (rankFilter != -99 && (rankFilter == -1 ? x.rank >= 0 : x.rank != rankFilter)) continue;
            r.add(x);
        }
        if (node != NODE_RECENT) {
            java.util.Collections.sort(r, new java.util.Comparator() {
                public int compare(Object a, Object b) {
                    DfUiCraft.Recipe x = (DfUiCraft.Recipe) a, y = (DfUiCraft.Recipe) b;
                    float rx = x.rank < 0 ? 1e9f : x.rank, ry = y.rank < 0 ? 1e9f : y.rank;
                    if (rx != ry) return rx < ry ? -1 : 1;
                    return x.name.compareToIgnoreCase(y.name);
                }
            });
        }
        return r;
    }

    static void middle(int x, int y, int w, int h) {
        List list = shown();
        String where = node == NODE_ALL ? "All recipes" : node == NODE_FAV ? "Favourites" : node == NODE_RECENT ? "Recent" : DfUiCraft.resName(node);
        text(root, x, y + 4, w, 22, sk.label, where + " - " + list.size() + (list.size() == 1 ? " recipe" : " recipes"));
        int ly = y + 30, lh = h - 30, pw = w - VP_CHROME;
        hfa panel = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 2;
        if (list.isEmpty()) text(panel, 8, ry + 4, pw - 16, 22, sk.small, node == NODE_FAV ? "No favourites yet: select a recipe and press Favourite." : "No recipe matches.");
        float group = -2f;
        boolean grouped = node != NODE_RECENT;
        for (int i = 0; i < list.size(); i++) {
            DfUiCraft.Recipe r = (DfUiCraft.Recipe) list.get(i);
            float g = r.rank < 0 ? -1f : r.rank;
            if (grouped && g != group) {
                group = g;
                int n = 0;
                for (int k = i; k < list.size() && (((DfUiCraft.Recipe) list.get(k)).rank < 0 ? -1f : ((DfUiCraft.Recipe) list.get(k)).rank) == g; k++) n++;
                rect(panel, 0, ry + 2, pw, 22, sk.railBg);
                text(panel, 8, ry + 2, pw - 16, 22, sk.subheading, (g < 0 ? "No rank" : DfUiCraft.rankLabel(g) + "   (Weapon Rank " + DfUiCraft.fmt(g) + ")") + "  - " + n);
                ry += 28;
            }
            boolean sel = r.res == selRes, un = DfUiCraft.unlocked(r);
            int can = un ? DfUiCraft.canMake(r) : 0;
            if (sel) rect(panel, 0, ry, pw, ROW_H - 2, sk.cardBg);
            itemIcon(panel, 4, ry + 1, ROW_H - 4, r.res);
            String badge = r.rank >= 0 ? DfUiCraft.rankLabel(r.rank) : "";
            text(panel, 4 + ROW_H, ry + 2, 34, 22, sk.accentText, badge);
            text(panel, 40 + ROW_H, ry + 2, pw - 40 - ROW_H - 150, 22, !un ? sk.bodyDim : sel ? sk.bodyBold : sk.body, DfUiAuctionWindowText.shorten(r.name, 34) + (DfUiCraft.isFav(r.res) ? "  *" : ""));
            String right = !un ? "needs " + DfUiCraft.needText(r) : can > 0 ? "can make " + can : "no materials";
            text(panel, pw - 150, ry + 2, 146, 22, !un ? sk.errText : can > 0 ? sk.okText : sk.bodyDim, right);
            hit(panel, 0, ry, pw, ROW_H - 2, new Act(A_ROW, r.res), new String[]{r.name, un ? "Required: " + DfUiCraft.needText(r) : "Locked: needs " + DfUiCraft.needText(r),
                can > 0 ? "You can make " + can + " with what you carry." : "You do not carry the materials / tool for one."});
            ry += ROW_H;
        }
        panel.aJ(pw, Math.max(ry + 4, lh - 16));
        listView = new cvv(ud(), null, new SFPoint(x, ly), new SFSize(w, lh), sk.viewport);
        listView.akR().bPe().a(panel);
        root.c(listView);
    }

    // ---- right: the selected recipe, craft, Prepare bag, the queue ----------------------------------------------------------

    static void right(int x, int y, int w, int h) {
        int qh = 30 + Math.min(4, Math.max(1, DfUiCraft.queue.size())) * 30 + 8;
        int dh = h - qh - 8;
        card(root, x, y, w, dh, false);
        DfUiCraft.Recipe r = DfUiCraft.find(selRes);
        if (r == null) {
            text(root, x + 14, y + 16, w - 28, 22, sk.body, "Pick a recipe in the list.");
            text(root, x + 14, y + 40, w - 28, 22, sk.small, "Its materials, success chance and the craft buttons appear here.");
        } else if (DfUiCraft.quoteWanted) {
            prepareView(r, x, y, w, dh);
        } else {
            details(r, x, y, w, dh);
        }
        queueView(x, y + dh + 8, w, qh);
    }

    static void details(DfUiCraft.Recipe r, int x, int y, int w, int h) {
        int ix = x + 12, iy = y + 10;
        card(root, ix, iy, 72, 72, true);
        itemIcon(root, ix + 4, iy + 4, 64, r.res);
        int tx = ix + 84;
        text(root, tx, iy, w - 84 - 140, 24, sk.subheading, DfUiAuctionWindowText.shorten(r.name, 32));
        boolean fv = DfUiCraft.isFav(r.res);
        bua fb = button(root, x + w - 130, iy, 118, 26, fv ? sk.btnPrimaryCard : sk.btnSecondaryCard, fv ? "Favourite *" : "Favourite", new Act(A_FAV, 0));
        hint(fb, new String[]{fv ? "Remove from your favourites" : "Add to your favourites (kept per character)"});
        boolean un = DfUiCraft.unlocked(r);
        jhw[] req = r.r.rp();
        int ly = iy + 26;
        if (r.rank >= 0) {
            text(root, tx, ly, w - 100, 20, sk.accentText, DfUiCraft.rankLabel(r.rank) + "  (Weapon Rank " + DfUiCraft.fmt(r.rank) + ")");
            ly += 20;
        }
        if (req != null) for (int i = 0; i < req.length && i < 3; i++) {
            float mine = 0;
            try {
                gft g = DfUiCraft.game().aHN.d(bie.hP(req[i].SkillType));
                mine = g == null ? 0 : g.getLevel();
            } catch (Throwable t) {
                // unknown
            }
            text(root, tx, ly, w - 100, 20, mine >= req[i].SkillLevel ? sk.okText : sk.errText, "Requires " + DfUiCraft.skillName(req[i].SkillType) + " " + DfUiCraft.fmt(req[i].SkillLevel)
                    + " (you: " + DfUiCraft.fmt(mine) + ")");
            ly += 18;
        }
        int sy = Math.max(ly, iy + 76) + 6;
        String chance = "-", time = "-";
        try {
            if (un) chance = Math.round(r.g.f(r.r) * 100f) + "%";
            double t = r.g.g(r.r);
            if (t > 0) time = DfUiCraft.fmt(t) + " s each";
        } catch (Throwable t) {
            // keep "-"
        }
        text(root, ix, sy, w / 2, 20, un ? sk.bodyBold : sk.errText, un ? "Success chance: " + chance : "Locked: needs " + DfUiCraft.needText(r));
        text(root, ix + w / 2, sy, w / 2 - 24, 20, sk.bodyDim, "Time: " + time + (r.r.eo() > 1 ? ", makes " + r.r.eo() : ""));
        sy += 24;
        // stats (the original panel's attribute list)
        List st = stats(r);
        int col = 0;
        for (int i = 0; i < st.size() && i < 8; i++) {
            text(root, ix + col * (w / 2), sy, w / 2 - 16, 18, sk.small, DfUiAuctionWindowText.shorten((String) st.get(i), 40));
            col = 1 - col;
            if (col == 0) sy += 18;
        }
        if (col == 1) sy += 18;
        sy += 6;
        // materials
        hou[] in = DfUiCraft.ingredients(r);
        int[] have = DfUiCraft.have(r);
        int qty = qty();
        int[] cx = {ix, ix + w - 300, ix + w - 220, ix + w - 130};
        text(root, cx[0], sy, 200, 20, sk.label, "Materials (x" + qty + ")");
        text(root, cx[1], sy, 70, 20, sk.label, "Have");
        text(root, cx[2], sy, 80, 20, sk.label, "Need");
        dck bh = text(root, cx[3], sy, 110, 20, sk.label, DfUiCraft.bankLoaded ? "In bank" : "In bank ...");
        hint(bh, new String[]{"In bank", "Lying loose in your bank, all tabs (what is inside bags is not counted).", "Prepare bag packs from these."});
        sy += 22;
        for (int i = 0; i < in.length; i++) {
            if (in[i] == null) continue;
            boolean tool = i == 0;
            int need = tool ? Math.max(1, in[i].jW) : in[i].jW * qty;
            int hv = i < have.length ? have[i] : 0;
            itemIcon(root, cx[0], sy, 20, in[i].ResourceType);
            text(root, cx[0] + 24, sy, cx[1] - cx[0] - 28, 20, sk.body, DfUiAuctionWindowText.shorten(DfUiCraft.resName(in[i].ResourceType), 30) + (tool ? " (tool)" : ""));
            text(root, cx[1], sy, 70, 20, hv >= need ? sk.okText : sk.warnText, String.valueOf(hv));
            text(root, cx[2], sy, 80, 20, sk.body, tool ? "1" : String.valueOf(need));
            int bk = DfUiCraft.bankOf(in[i].ResourceType);
            text(root, cx[3], sy, 110, 20, sk.bodyDim, DfUiCraft.bankLoaded ? String.valueOf(bk) : "");
            sy += 22;
        }
        // quantity, Max, Craft, Craft all, Prepare bag
        int by = y + h - 84;
        int can = un ? DfUiCraft.canMake(r) : 0;
        text(root, ix, by + 5, 70, 22, sk.label, "Quantity");
        qtyEdit = edit(root, ix + 72, by, 70, sk.editCard, qtyText, new Act(A_CRAFT, 0));
        bua mx = button(root, ix + 148, by, 56, FIELD_H, sk.btnSecondaryCard, "Max", new Act(A_MAX, 0));
        hint(mx, new String[]{"Max", "As many as your backpack's materials allow (" + can + ")."});
        bua cr = button(root, ix + 214, by, 110, FIELD_H, un && can > 0 ? sk.btnPrimaryCard : sk.btnSecondaryCard, "Craft", new Act(A_CRAFT, 0));
        hint(cr, new String[]{"Craft", "Adds the quantity to the queue (the game crafts it item by item)."});
        bua ca = button(root, ix + 330, by, Math.max(120, w - 354), FIELD_H, un && can > 0 ? sk.btnPrimaryCard : sk.btnSecondaryCard, "Craft all (" + can + ")", new Act(A_ALL, 0));
        hint(ca, new String[]{"Craft all", "Queues everything your backpack's materials allow."});
        if (DfUiCraft.prepareOn) {
            bua pb = button(root, ix, by + 40, w - 24, FIELD_H, sk.btnSecondaryCard, "Prepare bag from my bank (x" + qty + ")...", new Act(A_PREPARE, 0));
            hint(pb, new String[]{"Prepare bag", "The server packs a bag in your bank with the tool and the materials for this quantity.",
                "Fee " + DfUiAuction.gold(DfUiCraft.fee) + " gold, optional delivery to your backpack " + DfUiAuction.gold(DfUiCraft.deliveryFee) + ". You confirm first."});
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

    // ---- Prepare bag: the confirm panel ---------------------------------------------------------------------------------------

    static void prepareView(DfUiCraft.Recipe r, int x, int y, int w, int h) {
        int ix = x + 14, ty = y + 12;
        text(root, ix, ty, w - 28, 24, sk.subheading, "Prepare bag: " + qty() + " x " + DfUiAuctionWindowText.shorten(r.name, 28));
        ty += 30;
        String[] q = DfUiCraft.quote;
        if (q == null || q.length < 15 || DfUiAuction.l(q[0]) != r.res) {
            text(root, ix, ty, w - 28, 22, sk.small, "Asking the server what it can pack...");
            button(root, ix, y + h - 44, 120, 30, sk.btnSecondaryCard, "Back", new Act(A_BACK, 0));
            return;
        }
        int asked = (int) DfUiAuction.l(q[1]), crafts = (int) DfUiAuction.l(q[2]);
        String why = q[14];
        if (crafts < asked && crafts > 0) {
            text(root, ix, ty, w - 28, 20, sk.warnText, "Your bank holds enough for " + crafts + " complete craft" + (crafts == 1 ? "" : "s") + ", not " + asked + ".");
            ty += 22;
        }
        if (q[13].length() > 0) {
            text(root, ix, ty, w - 28, 20, sk.label, "Missing for " + asked + ":");
            ty += 20;
            ty = pairs(q[13], ix + 12, ty, w - 40, sk.errText);
        }
        if (why.length() > 0) {
            text(root, ix, ty + 4, w - 28, 22, sk.errText, DfUiAuctionWindowText.shorten(why, 80));
            button(root, ix, y + h - 44, 120, 30, sk.btnSecondaryCard, "Back", new Act(A_BACK, 0));
            return;
        }
        text(root, ix, ty + 4, w - 28, 20, sk.label, "Packed from your bank (" + crafts + " complete crafts):");
        ty += 26;
        ty = pairs(q[12], ix + 12, ty, w - 40, sk.body);
        ty += 6;
        String bag = q[5].equals("bank") ? "an empty bag from your bank - free" : q[5].startsWith("buy:") ? "a new " + DfUiCraft.resName((int) DfUiAuction.l(q[5].substring(4))) + " - " + DfUiAuction.gold(DfUiAuction.l(q[4])) + " gold" : "-";
        String tool = q[7].equals("carried") ? "you already carry one - not packed" : q[7].startsWith("bank") ? "your tool from the bank (most durability left) - free"
                : q[7].startsWith("buy:") ? "a new " + DfUiCraft.resName((int) DfUiAuction.l(q[7].substring(4))) + " at the vendor price - " + DfUiAuction.gold(DfUiAuction.l(q[6])) + " gold" : "none needed";
        text(root, ix, ty, w - 28, 20, sk.body, "Bag: " + bag);
        ty += 22;
        text(root, ix, ty, w - 28, 20, sk.body, "Tool: " + tool);
        ty += 22;
        text(root, ix, ty, w - 28, 20, sk.body, "Service fee: " + DfUiAuction.gold(DfUiAuction.l(q[3])) + " gold");
        ty += 26;
        long del = DfUiAuction.l(q[8]), base = DfUiAuction.l(q[9]), total = base + (deliver ? del : 0);
        bua d = button(root, ix, ty, w - 28, 28, deliver ? sk.btnPrimaryCard : sk.btnSecondaryCard, (deliver ? "[x] " : "[  ] ") + "Deliver it to my backpack now (+" + DfUiAuction.gold(del) + " gold)", new Act(A_DELIVER, 0));
        hint(d, new String[]{"Delivery", "Refused (and not charged) when the bag would put you over your weight limit - it then waits in your bank."});
        ty += 36;
        text(root, ix, ty, w - 28, 24, sk.accentText, "Total: " + DfUiAuction.gold(total) + " gold");
        ty += 24;
        text(root, ix, ty, w - 28, 20, sk.small, "Paid from your backpack first (" + DfUiAuction.gold(DfUiAuction.l(q[10])) + "), then your bank (" + DfUiAuction.gold(DfUiAuction.l(q[11])) + ").");
        bua ok = button(root, ix, y + h - 44, 200, 32, sk.btnPrimaryCard, "Confirm - " + DfUiAuction.gold(total), new Act(A_CONFIRM, 0));
        hint(ok, new String[]{"Prepare the bag now", "The server checks everything again; nothing is charged if anything changed."});
        button(root, ix + 210, y + h - 44, 120, 32, sk.btnSecondaryCard, "Cancel", new Act(A_BACK, 0));
    }

    static int pairs(String s, int x, int y, int w, evp style) {
        String[] f = DfUiCraft.split(s, ';');
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < f.length; i++) {
            int c = f[i].indexOf(':');
            if (c <= 0) continue;
            String one = DfUiAuction.gold(DfUiAuction.l(f[i].substring(c + 1))) + " " + DfUiCraft.resName((int) DfUiAuction.l(f[i].substring(0, c)));
            if (line.length() > 0 && line.length() + one.length() > 60) {
                text(root, x, y, w, 20, style, line.toString());
                y += 20;
                line.setLength(0);
            }
            line.append(line.length() > 0 ? ", " : "").append(one);
        }
        if (line.length() > 0) {
            text(root, x, y, w, 20, style, line.toString());
            y += 20;
        }
        return y;
    }

    // ---- the queue -----------------------------------------------------------------------------------------------------------

    static void queueView(int x, int y, int w, int h) {
        card(root, x, y, w, h, false);
        text(root, x + 12, y + 4, w - 24, 22, sk.label, "Craft queue" + (DfUiCraft.queue.isEmpty() ? " - empty" : " (" + DfUiCraft.queue.size() + ")"));
        int ry = y + 30;
        for (int i = 0; i < DfUiCraft.queue.size() && i < 4; i++) {
            DfUiCraft.Job j = (DfUiCraft.Job) DfUiCraft.queue.get(i);
            itemIcon(root, x + 12, ry, 24, j.res);
            text(root, x + 42, ry + 2, w - 300, 22, i == 0 ? sk.bodyBold : sk.body, DfUiAuctionWindowText.shorten(j.name, 26) + " x" + j.qty);
            String st = !j.sent ? "waiting" : j.stopping ? "stopping after this item" : j.seenActive ? "crafting " + Math.max(1, j.started) + " / " + j.qty : "starting...";
            text(root, x + w - 250, ry + 2, 130, 22, i == 0 && j.sent ? sk.accentText : sk.bodyDim, st);
            if (i == 0 && j.sent) {
                rect(root, x + w - 250, ry + 22, 120, 4, sk.railBg);
                barW = 120;
                bar = rect(root, x + w - 250, ry + 22, 1, 4, sk.accent);
            }
            bua c = button(root, x + w - 110, ry, 98, 26, sk.btnDangerCard, i == 0 && j.sent ? "Stop" : "Cancel", new Act(A_CANCEL, i));
            hint(c, new String[]{i == 0 && j.sent ? "Stop the series after the current item (nothing is lost)" : "Remove from the queue"});
            ry += 30;
        }
        if (DfUiCraft.queue.size() > 4) text(root, x + 42, ry - 6, w - 60, 18, sk.small, "+ " + (DfUiCraft.queue.size() - 4) + " more");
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
        SFPoint keep = win == null ? null : win.aFX();
        o.hA(false);
        o.hA(true);
        if (win != null && keep != null) win.x(keep);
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
            case A_SKILL:
                skill = arg;
                node = NODE_ALL;
                selRes = -1;
                DfUiCraft.quoteWanted = false;
                treeScroll = listScroll = -1;
                break;
            case A_NODE:
                if (arg > 0) {
                    Integer k = new Integer(arg);
                    if (node == arg && open.contains(k)) open.remove(k);
                    else open.add(k);
                }
                node = arg;
                listScroll = -1;
                break;
            case A_ROW:
                selRes = arg;
                DfUiCraft.quoteWanted = false;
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
                    float v = ((DfUiCraft.Recipe) DfUiCraft.recipes.get(i)).rank;
                    if (v < 0) none = true;
                    else if (!ranks.contains(new Float(v))) ranks.add(new Float(v));
                }
                java.util.Collections.sort(ranks);
                List cyc = new ArrayList();
                cyc.add(new Float(-99));
                cyc.addAll(ranks);
                if (none) cyc.add(new Float(-1));
                int at = cyc.indexOf(new Float(rankFilter));
                rankFilter = (int) ((Float) cyc.get((at + 1) % cyc.size())).floatValue();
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
                DfUiCraft.quote = null;
                DfUiCraft.send("!craft quote " + r.skill.Type + " " + r.res + " " + qty());
                break;
            case A_DELIVER:
                deliver = !deliver;
                break;
            case A_CONFIRM: {
                String[] q = DfUiCraft.quote;
                if (r == null || q == null || q.length < 15) return;
                long total = DfUiAuction.l(q[9]) + (deliver ? DfUiAuction.l(q[8]) : 0);
                DfUiCraft.send("!craft prepare " + r.skill.Type + " " + r.res + " " + qty() + " " + (deliver ? 1 : 0) + " " + total);
                DfUiCraft.say("Preparing the bag...", false);
                break;
            }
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

    // ---- building blocks (the Auction House window's) --------------------------------------------------------------------------

    static dck text(alc parent, int x, int y, int w, int h, evp style, String s) {
        dck t = new DfUiCrosshairWindow.Txt(ud(), new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, s);
        parent.c(t);
        return t;
    }

    static void hint(eqi c, String[] lines) {
        hints.add(c);
        hints.add(lines);
    }

    static dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        dck l = new dck(ud(), null, new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, text == null ? "" : text);
        parent.c(l);
        return l;
    }

    static bua button(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(ud(), null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    static jat icon(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(ud(), null, new SFPoint(x, y), null, SFControlButton$Mode.Click, sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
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

    static ids card(alc parent, int x, int y, int w, int h, boolean hi) {
        ids c = new ids(ud(), null, new SFPoint(x, y), new SFSize(w, h), sk.flatCard);
        c.c(new kkb(ud(), null, SFPoint.ZERO, new SFSize(w, h), hi ? sk.cardHiBorder : sk.cardBorder));
        parent.c(c);
        return c;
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
