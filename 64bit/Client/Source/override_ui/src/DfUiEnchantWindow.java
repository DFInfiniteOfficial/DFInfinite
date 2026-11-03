// override_ui (enchanting window 2026-11-01, pass 2 the same day: Research/Notes/ENCHANTING_UI_PASS2.md; rules in
// Research/Notes/ENCHANTING_SYSTEM.md): the content of the game's ENCHANTING window (btk, opened by the game when an enchanting
// session starts at an enchanting station, closed when it ends). One family with the crafting window: the creator's premium 9-slice
// art (gui/dfui/lobby/cc9: iron buttons, gold-framed go buttons, the panel, the gold ring), the same text styles, the game's
// resizable frame (bcs.byJ: drag by the title bar, resize by corner / edges, the layout follows when the grip is let go; place and
// size kept in %LOCALAPPDATA%\DFInfinite64\enchant_window.txt, always on the screen).
// A step strip (1 item -> 2 enchantment -> 3 enchant) over three columns:
//   1 ITEM: the item slot in the gold ring (drag an item from the backpack onto it, or double-click it in the backpack), the
//     queue (items to enchant) and the enchantable items in your backpack (+ Add).
//   2 ENCHANTMENTS: the item's prefix / postfix / transmutation tiles, tabs Available (grouped, each Ready / Need ingredients) and
//     Not possible (each with why).
//   3 RESULT: the resulting name, prefix or postfix, the effect, the strength range the game's formula gives, the ingredients have /
//     need / in bank, the gold, a checklist of every reason it cannot start, Enchant / Enchant all, Prepare bag (- n +), and the
//     progress of a running enchant.
// The game decides everything (DfUiEnchant: the game's own moves and enchanting request); this file is view only.
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFGUID;
import spenefett.util.SFPersistence;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;

final class DfUiEnchantWindow {
    static final int KEY_ESC = 27, PAD = 16, GAP = 14, IN = 14, BTN_H = 34, VP_CHROME = 34, SLOT = 96, RING = 108, OPT_H = 48, Q_ROW = 44,
            PACK_ROW = 38, GROUP_H = 32, MAX_UNITS = 50;
    static final int A_CLOSE = 0, A_ITEM = 1, A_ADD = 2, A_DROP = 3, A_OPT = 4, A_WHERE = 5, A_ENCHANT = 6, A_ALL = 7, A_STOP = 8, A_PREPARE = 9,
            A_CONFIRM = 10, A_BACK = 11, A_DELIVER = 12, A_NODELIVER = 13, A_TAKE = 14, A_UNITS = 15, A_TAB = 16, A_UNITS_DOWN = 17,
            A_UNITS_LIST = 18;
    static final lzk FLAT = DfAdminSkin.stretch("flat");

    // view state kept over rebuilds
    static String selKey = "";       // "E12" / "T3": the chosen recipe
    static int where = DfUiEnchant.PREFIX;
    static int units = 1;
    static boolean tabBlocked;       // false = Available, true = Not possible
    static int listScroll = -1, optScroll = -1, builtVersion = -1;
    static long sig, nextSig;

    static btk owner;
    static DfAdminSkin sk;
    static duq go, iron, ironSmall, panelSkin, ringSkin;
    static evp h1, h2, resultText, groupText, body, bodyB, dim, small, label, labelAccent, ok, err, warn, accent;
    static egc win;
    static hfa root;
    static Drop drop;
    static eio packRef;
    static cvv listView, optView;
    static att bar;
    static int barW;
    static final List hints = new ArrayList();
    static final List carried = new ArrayList();   // SFGUID, the "in your backpack" rows in order

    static final kii escCb = new kii() {
        public boolean cO() {
            close();
            return true;
        }
    };

    static bcs ud() {
        return owner.Ud;
    }

    static boolean isOpen() {
        return owner != null && owner.aGQ();
    }

    static eio dropPanel() {
        return drop != null && drop.isInitialized() ? drop : null;
    }

    /** a backpack item area that is not shown: the target of the game's move request (it only reads its inventory / container) */
    static eio packRef(bcs ud) {
        try {
            amh a = DfUiEnchant.game();
            for (int i = 0; i < eio.LIVE.size(); i++) {
                eio e = (eio) eio.LIVE.get(i);
                if (e.fhC == a.aHN.kNV) return e;
            }
            if (packRef == null || packRef.fhC != a.aHN.kNV) packRef = new eio(ud, null, SFPoint.ZERO, new SFSize(1, 1), ud.bzr, a.aHN.kNV, null);
            return packRef;
        } catch (Throwable t) {
            return null;
        }
    }

    static void close() {
        try {
            DfUiEnchant.cancelAll();
            DfUiEnchant.game().aHK.SS();   // ends the enchanting session, as the original window's close (btk.Wb)
        } catch (Throwable t) {
            if (owner != null) owner.hA(false);
        }
    }

    final static class Win
    extends egc {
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
            for (int i = hints.size() - 2; i >= 0; i -= 2) {   // the last added (topmost) first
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

    /** the item slot: an item area over the game's enchanting inventory (kNX), so a drag from the backpack is the game's own move
     *  into the ITEM slot (ordinal 0); it shows only the item slot's item (the window lists the ingredients itself) */
    final static class Drop
    extends eio {
        Drop(SFPoint pos) {
            super(ud(), null, pos, new SFSize(SLOT, SLOT), new bsp(FLAT, new SFColorRGBA(0f, 0f, 0f, 0f)), DfUiEnchant.game().aHN.kNX, null);   // no background: the window draws the slot (the game's item-area sprite tiled into stacked bars here)
        }

        @Override
        protected SFPoint c(clk c) {
            try {
                SFSize s = c.agc().kS().ang;
                return new SFPoint(Math.max(0, (SLOT - s.W) / 2), Math.max(0, (SLOT - s.H) / 2));
            } catch (Throwable t) {
                return new SFPoint(6, 6);
            }
        }

        @Override
        protected boolean a(fzj f, boolean bl2, boolean bl3, int n2) {
            clk c = f.aZr();
            if (!DfUiEnchant.enchantable(c)) {
                if (!bl2) DfUiEnchant.say(DfUiEnchant.name(c) + " cannot be enchanted. Drop a weapon, bow, staff, armor piece, shield or jewel (the window picks the ingredients itself).", true);
                return false;
            }
            if (DfUiEnchant.busy()) return false;
            boolean ok = super.a(f, bl2, bl3, 0);
            if (ok && !bl2) DfUiEnchant.add(c);
            return ok;
        }

        @Override
        protected void a(clk c, int n2, int n3, SFPoint p, int n4) {
            if (!DfUiEnchant.enchantable(c)) return;
            super.a(c, n2, n3, p, 0);
        }

        @Override
        protected java.util.Collection NO() {
            List r = new ArrayList();
            clk c = DfUiEnchant.inSlot(0);
            if (c != null) r.add(c);
            return r;
        }

        @Override
        protected void NN() {
            super.NN();
            DfUiEnchant.version++;
        }

        @Override
        protected boolean g(SFPersistence p) {
            return false;
        }

        @Override
        protected boolean a(clk c, SFPoint p) {
            return false;
        }
    }

    // ---- skins (the crafting window's premium art) --------------------------------------------------------------------------

    static void skins(bcs ud) {
        sk = new DfAdminSkin(ud);
        SFColorRGBA white = new SFColorRGBA(1f, 1f, 1f, 1f);
        go = DfUiCraftWindow.nine(ud, "go", 16, DfUiCraftWindow.centred(15, 700, white), 12, 4, 12, 4);
        iron = DfUiCraftWindow.nine(ud, "iron", 16, DfUiCraftWindow.centred(14, 600, sk.text), 12, 4, 12, 4);
        ironSmall = DfUiCraftWindow.nine(ud, "iron", 16, DfUiCraftWindow.centred(13, 600, sk.text), 6, 2, 6, 2);
        panelSkin = DfUiCraftWindow.nine(ud, "panel", 24, DfUiCraftWindow.centred(12, 400, sk.text), 0, 0, 0, 0);
        ringSkin = DfUiCraftWindow.nine(ud, "ring", 16, DfUiCraftWindow.centred(12, 400, sk.text), 0, 0, 0, 0);
        h1 = DfAdminSkin.text(18, 700, sk.text, false);
        h2 = DfAdminSkin.text(15, 700, sk.text, false);
        resultText = DfAdminSkin.text(20, 700, sk.accent, false);
        groupText = DfAdminSkin.text(14, 700, sk.accent, false);
        body = DfAdminSkin.text(14, 400, sk.text, false);
        bodyB = DfAdminSkin.text(14, 700, sk.text, false);
        dim = DfAdminSkin.text(13, 400, sk.textDim, false);
        small = DfAdminSkin.text(12, 400, sk.textDim, false);
        label = DfAdminSkin.text(12, 700, sk.textDim, false);
        labelAccent = DfAdminSkin.text(12, 700, sk.accent, false);
        ok = DfAdminSkin.text(13, 600, sk.ok, false);
        err = DfAdminSkin.text(13, 600, sk.danger, false);
        warn = DfAdminSkin.text(13, 600, sk.warn, false);
        accent = DfAdminSkin.text(14, 700, sk.accent, false);
    }

    // ---- build ------------------------------------------------------------------------------------------------------------

    static egc build(btk e) {
        boolean first = owner != e || win == null;
        owner = e;
        if (sk == null || first) skins(e.Ud);
        hints.clear();
        bar = null;
        builtVersion = DfUiEnchant.version;
        bcs ud = e.Ud;
        int sw = ud.iqK.getWidth(), sh = ud.iqK.getHeight();
        float lvl = DfUiEnchant.skillLevel(ud);
        fkr frame = ud.byJ;
        SFSize inset = frame.ggb.iWk.Tl.bIy();
        int[] saved = loadPlace();
        int cwant = saved != null ? saved[2] : Math.min(1280, sw - 40) - inset.W, hwant = saved != null ? saved[3] : Math.min(800, sh - 60) - inset.H;
        int CW = Math.max(MIN_W, Math.min(cwant, sw - inset.W)), CH = Math.max(MIN_H, Math.min(hwant, sh - inset.H));
        SFSize size = new SFSize(CW, CH).h(inset);
        int px = saved != null ? saved[0] : (sw - size.W) / 2, py = saved != null ? saved[1] : Math.max(8, (sh - size.H) / 3);
        SFPoint pos = onScreen(px, py, size, sw, sh);
        win = new Win(pos, size, new SFSize(MIN_W, MIN_H).h(inset), new SFSize(Math.max(size.W, sw), Math.max(size.H, sh)), "Enchanting");
        builtW = CW;
        builtH = CH;
        builtPos = pos;
        root = new hfa(ud, null, SFPoint.ZERO, new SFSize(CW, CH), sk.panelWindow);
        win.y(root);
        int cw = CW - 2 * PAD;
        try {
            if (first) DfUiEnchant.requestOpen();
            DfUiEnchant.prune();
            clk item = DfUiEnchant.byGuid(DfUiEnchant.selected);
            List opts = DfUiEnchant.options(item);
            DfUiEnchant.Option o = chosen(opts);
            header(PAD, 10, cw, lvl);
            steps(PAD, 40, cw, item, o);
            int y0 = 40 + BTN_H + GAP, foot = 30, h = CH - y0 - foot;
            int LW = cw < 1150 ? 270 : 300, RW = Math.max(400, cw * 36 / 100), MW = cw - LW - RW - 2 * GAP;
            left(PAD, y0, LW, h);
            middle(item, opts, PAD + LW + GAP, y0, MW, h, lvl);
            right(item, o, PAD + LW + GAP + MW + GAP, y0, RW, h, lvl);
            String n = DfUiEnchant.notice;
            if (n.length() > 0 && System.currentTimeMillis() - DfUiEnchant.noticeAt > 30000) n = "";
            boolean isErr = n.length() > 0 && DfUiEnchant.noticeError;
            if (n.length() == 0) n = "The item, the ingredients and " + gn() + " gold must be in your backpack. Prepare bag packs the ingredients from your bank.";
            dck f = text(root, PAD + 4, CH - 26, cw - 8, 22, isErr ? err : n.startsWith("Done") ? ok : small, fit(n, cw - 8, 13, 600));
            hint(f, new String[]{n});
        } catch (Throwable t) {
            dkh.c(4, "DfEnchant", "build: " + t);
            text(root, PAD, 40, cw, 22, err, "Could not build this window: " + t);
        }
        win.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        root.a(true, escCb, KEY_ESC, SFKeyModifier.SetOfNone);
        sig = signature();
        return win;
    }

    static int gn() {
        return DfUiEnchant.GOLD_BASE + DfUiEnchant.GOLD_PER;
    }

    static DfUiEnchant.Option chosen(List opts) {
        for (int i = 0; i < opts.size(); i++) {
            DfUiEnchant.Option x = (DfUiEnchant.Option) opts.get(i);
            if (x.listed && key(x.r).equals(selKey)) return x;
        }
        return null;
    }

    /** the character's numbers: skill, the quality it allows, Wisdom, backpack gold */
    static void header(int x, int y, int w, float lvl) {
        int mq = DfUiEnchant.maxQuality(lvl);
        String[][] parts = {
            {"ENCHANTMENT", DfUiCraft.fmt(lvl)},
            {"INGREDIENTS UP TO", mq <= 0 ? "none" : "Quality " + mq + (mq < 5 ? "  (Q" + (mq + 1) + " at " + (mq * 25) + ")" : "")},
            {"WISDOM", DfUiCraft.fmt(DfUiEnchant.wisdom)},
            {"GOLD IN BACKPACK", DfUiAuction.gold(DfUiEnchant.gold())}
        };
        int cx = x + 4;
        for (int i = 0; i < parts.length; i++) {
            int lw = textW(parts[i][0], 12, 700), vw = textW(parts[i][1], 14, 700);
            if (cx + lw + 8 + vw > x + w) break;
            text(root, cx, y + 2, lw + 2, 22, label, parts[i][0]);
            text(root, cx + lw + 8, y + 1, vw + 4, 22, i == 3 && DfUiEnchant.gold() < gn() ? warn : bodyB, parts[i][1]);
            cx += lw + 8 + vw + 30;
        }
        if (!DfUiEnchant.recipesLoaded && cx + 200 < x + w) text(root, cx, y + 1, x + w - cx, 22, dim, "Loading the recipes...");
        hint(hitArea(root, x, y, w, 26), new String[]{"Your enchanting", "Skill " + DfUiCraft.fmt(lvl) + ": ingredients up to quality " + mq + " (q1 below 25, q2 25+, q3 50+, q4 75+, q5 at 100).",
            "Wisdom raises the strength an enchantment can roll.", "Each enchant costs " + gn() + " gold from your backpack."});
    }

    /** 1 item -> 2 enchantment -> 3 enchant: the current step gold, finished ones marked done */
    static void steps(int x, int y, int w, clk item, DfUiEnchant.Option o) {
        boolean d1 = item != null, d2 = d1 && o != null && o.why == null;
        int cur = !d1 ? 1 : !d2 ? 2 : 3;
        String[] names = {"Choose the item", "Pick an enchantment", "Enchant"}, shortNames = {"Item", "Enchantment", "Enchant"};
        String[] done = {item == null ? "" : DfUiEnchant.name(item), o == null ? "" : o.r.title, ""};
        int sep = 26, sw = (w - 2 * sep) / 3;
        for (int i = 0; i < 3; i++) {
            int sx = x + i * (sw + sep);
            boolean isDone = i + 1 < cur, isCur = i + 1 == cur;
            String t = (i + 1) + "   " + (isDone && done[i].length() > 0 ? shortNames[i] + ":  " + done[i] : names[i]);
            bua b = button(root, sx, y, sw, BTN_H, isCur ? go : iron, fit(t, sw - 44, 15, 700), null);
            hint(b, new String[]{"Step " + (i + 1) + ": " + names[i], i == 0 ? "Drag an item onto the slot on the left, double-click it in your backpack, or click + Add."
                    : i == 1 ? "Click an enchantment in the middle list (Available tab)." : "Check the result on the right, then press Enchant.",
                isDone ? "Done" : isCur ? "You are here" : "After step " + i});
            if (i < 2) text(root, sx + sw, y + 6, sep, 22, isDone ? accent : dim, "  >");
        }
    }

    // ---- 1 ITEM: the item slot, the queue, the backpack --------------------------------------------------------------------

    static void left(int x, int y, int w, int h) {
        panel(root, x, y, w, h);
        int ix = x + IN, iw = w - 2 * IN, cy = y + IN;
        text(root, ix, cy - 2, iw, 20, DfUiEnchant.selected == null ? labelAccent : label, "1   ITEM TO ENCHANT");
        cy += 22;
        // the slot: dark well, the gold ring, the game's item area on top (the drag target)
        // the slot: a dark square well, a faint inner outline, the gold ring; the game's item area on top (the drag target)
        rect(root, ix + 4, cy + 4, RING - 8, RING - 8, new SFColorRGBA(0.035f, 0.04f, 0.05f, 0.95f));
        int o0 = (RING - SLOT) / 2 + 2, os = SLOT - 4;
        SFColorRGBA line = new SFColorRGBA(sk.textMuted.r, sk.textMuted.g, sk.textMuted.b, 0.35f);
        rect(root, ix + o0, cy + o0, os, 1, line);
        rect(root, ix + o0, cy + o0 + os - 1, os, 1, line);
        rect(root, ix + o0, cy + o0, 1, os, line);
        rect(root, ix + o0 + os - 1, cy + o0, 1, os, line);
        root.c(new bua(ud(), null, new SFPoint(ix, cy), new SFSize(RING, RING), SFControlButton$Mode.Click, ringSkin, ""));
        clk inItem = DfUiEnchant.inSlot(0);
        clk picked = inItem == null ? DfUiEnchant.byGuid(DfUiEnchant.selected) : null;
        if (picked != null) itemIcon(root, ix + (RING - 56) / 2, cy + (RING - 56) / 2, 56, DfUiEnchant.type(picked));
        else if (inItem == null) {
            evp faint = DfUiCraftWindow.centred(12, 600, sk.textMuted);
            text(root, ix + 8, cy + RING / 2 - 19, RING - 16, 18, faint, "Drop item");
            text(root, ix + 8, cy + RING / 2 + 1, RING - 16, 18, faint, "here");
        }
        drop = new Drop(new SFPoint(ix + (RING - SLOT) / 2, cy + (RING - SLOT) / 2));
        root.c(drop);
        hint(drop, new String[]{"Item to enchant", "Drag a weapon, bow, staff, armor piece, shield, ring or necklace here,", "or double-click it in your backpack."});
        int tx = ix + RING + 12, tw = iw - RING - 12;
        clk shown = inItem != null ? inItem : DfUiEnchant.byGuid(DfUiEnchant.selected);
        if (shown == null) {
            text(root, tx, cy + 2, tw, 22, bodyB, "No item yet");
            wrapped(root, tx, cy + 26, tw, 4, dim, 13, 400, "Drag an item onto the slot, or double-click it in your backpack.", 18);
        } else if (inItem == null) {
            String nm = DfUiEnchant.name(shown);
            dck t = text(root, tx, cy, tw, 22, bodyB, fit(nm, tw, 14, 700));
            hint(t, new String[]{nm, DfUiEnchant.summary(shown)});
            wrapped(root, tx, cy + 24, tw, 3, small, 12, 400, "Selected. It goes into the slot when you press Enchant.", 17);
        } else {
            String nm = DfUiEnchant.name(inItem);
            dck t = text(root, tx, cy, tw, 22, bodyB, fit(nm, tw, 14, 700));
            hint(t, new String[]{nm, DfUiEnchant.summary(inItem)});
            slotMark(inItem, DfUiEnchant.PREFIX, "Prefix", tx, cy + 24, tw);
            slotMark(inItem, DfUiEnchant.POSTFIX, "Postfix", tx, cy + 42, tw);
            slotMark(inItem, DfUiEnchant.TRANSMUTATION, "Transmuted", tx, cy + 60, tw);
            if (!DfUiEnchant.busy()) {
                bua b = button(root, tx, cy + RING - 26, Math.min(tw, 110), 26, ironSmall, "Take out", new Act(A_TAKE, 0));
                hint(b, new String[]{"Take out", "Back to your backpack (it stays in the queue)."});
            }
        }
        cy += RING + 14;
        // the queue and the backpack, one scroll list with two sections
        int lh = y + h - IN - cy, pw = iw - VP_CHROME + 8;
        hfa panel = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 2;
        int nq = DfUiEnchant.list.size();
        text(panel, 6, ry, pw - 12, 20, label, "QUEUE" + (nq > 0 ? "  (" + nq + ")" : ""));
        ry += 22;
        if (nq == 0) {
            ry = wrapped(panel, 8, ry, pw - 16, 2, small, 12, 400, "Items you add wait here. Enchant all does them one after the other.", 17) + 6;
        }
        for (int i = 0; i < nq; i++) {
            SFGUID g = (SFGUID) DfUiEnchant.list.get(i);
            clk c = DfUiEnchant.byGuid(g);
            if (c == null) continue;
            boolean sel = g.equals(DfUiEnchant.selected);
            if (sel) {
                rect(panel, 2, ry, pw - 4, Q_ROW - 4, sk.cardBg);
                rect(panel, 2, ry, 3, Q_ROW - 4, sk.accent);
            }
            itemIcon(panel, 10, ry + 5, 30, DfUiEnchant.type(c));
            String nm = DfUiEnchant.name(c), sum = DfUiEnchant.summary(c);
            int nw = pw - 48 - 38;
            text(panel, 48, ry + 2, nw, 20, sel ? bodyB : body, fit(nm, nw, 14, sel ? 700 : 400));
            text(panel, 48, ry + 21, nw, 17, small, fit(sum.length() == 0 ? "no enchantments yet" : sum, nw, 12, 400));
            hit(panel, 2, ry, pw - 40, Q_ROW - 4, new Act(A_ITEM, i), new String[]{nm, sum.length() == 0 ? "No enchantments yet" : sum, sel ? "Selected" : "Click: select it (it goes into the slot)"});
            if (!DfUiEnchant.busy()) {
                bua x0 = button(panel, pw - 34, ry + 7, 28, 26, ironSmall, "x", new Act(A_DROP, i));
                hint(x0, new String[]{"Remove from the queue", "The item stays in your backpack."});
            }
            ry += Q_ROW;
        }
        ry += 8;
        rect(panel, 6, ry, pw - 12, 1, sk.textMuted);
        ry += 10;
        List all = DfUiEnchant.items();
        carried.clear();
        for (int i = 0; i < all.size(); i++) {
            clk c = (clk) all.get(i);
            if (!DfUiEnchant.enchantable(c) || DfUiEnchant.list.contains(c.abu) || c.agf() != null) continue;
            carried.add(c.abu);
        }
        text(panel, 6, ry, pw - 12, 20, label, "IN YOUR BACKPACK" + (carried.isEmpty() ? "" : "  (" + carried.size() + ")"));
        ry += 22;
        if (carried.isEmpty()) ry = wrapped(panel, 8, ry, pw - 16, 2, small, 12, 400, "No other enchantable items on you.", 17);
        for (int k = 0; k < carried.size(); k++) {
            clk c = DfUiEnchant.byGuid((SFGUID) carried.get(k));
            if (c == null) continue;
            itemIcon(panel, 10, ry + 5, 26, DfUiEnchant.type(c));
            String nm = DfUiEnchant.name(c) + (c.Xa() ? "  (worn)" : ""), sum = DfUiEnchant.summary(c);
            int nw = pw - 44 - 70;
            text(panel, 44, ry + 7, nw, 22, body, fit(nm, nw, 14, 400));
            hit(panel, 2, ry, pw - 70, PACK_ROW - 2, new Act(A_ADD, k), new String[]{DfUiEnchant.name(c), sum.length() == 0 ? "No enchantments yet" : sum, "Click: add it to the queue and select it"});
            bua a = button(panel, pw - 66, ry + 5, 62, 28, ironSmall, "+ Add", new Act(A_ADD, k));
            hint(a, new String[]{"Add to the queue", DfUiEnchant.name(c)});
            ry += PACK_ROW;
        }
        panel.aJ(pw, Math.max(ry + 6, lh - 16));
        listView = new cvv(ud(), null, new SFPoint(ix - 4, cy), new SFSize(iw + 8, lh), sk.viewport);
        listView.akR().bPe().a(panel);
        root.c(listView);
    }

    static void slotMark(clk item, int attr, String name, int x, int y, int w) {
        boolean offered = DfUiEnchant.offers(item, attr);
        bee b = DfUiEnchant.existing(item, attr);
        String v = !offered ? "-" : b == null ? (attr == DfUiEnchant.TRANSMUTATION ? "no" : "free") : attr == DfUiEnchant.TRANSMUTATION ? "yes" : DfUiEnchant.enchName(b) + " " + DfUiCraft.fmt(DfUiEnchant.strength(b));
        int lw = 70;
        text(root, x, y, lw, 18, small, name);
        text(root, x + lw, y, w - lw, 18, !offered ? small : b == null ? ok : dim, fit(v, w - lw, 13, 600));
    }

    // ---- 2 ENCHANTMENTS: the item's slots and every recipe for it -------------------------------------------------------------

    static String key(DfUiEnchant.Rec r) {
        return (r.trans ? "T" : "E") + r.type;
    }

    static final String[] GROUPS = {"Attributes", "Slayer", "Weapon power", "Magestaff", "Apparel", "Protections", "Transmutation", "Other"};

    static int groupOf(DfUiEnchant.Rec r) {
        String g = r.group == null ? "" : r.group;
        if (r.trans) return 6;
        if (g.startsWith("magestaff")) return 3;
        if ("B".equals(r.cls)) return 1;
        if ("I".equals(r.cls)) return 2;
        if (g.startsWith("general")) return 0;
        if (g.startsWith("apparel")) return r.attr != null && r.attr.indexOf("Protection") >= 0 ? 5 : 4;
        return 7;
    }

    static void middle(clk item, List opts, int x, int y, int w, int h, float lvl) {
        panel(root, x, y, w, h);
        int ix = x + IN, iw = w - 2 * IN, cy = y + IN;
        boolean active = item != null && chosen(opts) == null;
        text(root, ix, cy - 2, iw, 20, active ? labelAccent : label, "2   ENCHANTMENTS");
        cy += 22;
        if (item == null) {
            text(root, ix, cy + 30, iw, 26, h2, "Choose an item first");
            wrapped(root, ix, cy + 58, iw, 3, dim, 13, 400, "Its free slots and every enchantment it can still take appear here, with what each one does and whether you carry the ingredients.", 19);
            return;
        }
        String nm = DfUiEnchant.name(item);
        dck t = text(root, ix, cy, iw, 26, h1, fit(nm, iw, 18, 700));
        hint(t, new String[]{nm, DfUiEnchant.summary(item)});
        cy += 32;
        // the slot tiles
        int tw = (iw - 16) / 3;
        slotTile(item, DfUiEnchant.PREFIX, "PREFIX", ix, cy, tw);
        slotTile(item, DfUiEnchant.POSTFIX, "POSTFIX", ix + tw + 8, cy, tw);
        slotTile(item, DfUiEnchant.TRANSMUTATION, "TRANSMUTATION", ix + 2 * (tw + 8), cy, iw - 2 * (tw + 8));
        cy += 56 + 12;
        // the tabs
        int nAvail = 0, nBlocked = 0;
        for (int i = 0; i < opts.size(); i++) {
            DfUiEnchant.Option o = (DfUiEnchant.Option) opts.get(i);
            if (!o.listed) continue;
            if (o.why == null) nAvail++;
            else nBlocked++;
        }
        int bw = (iw - 8) / 2;
        bua a = button(root, ix, cy, bw, 32, tabBlocked ? iron : go, "Available  " + nAvail, new Act(A_TAB, 0));
        hint(a, new String[]{"Available", "Enchantments this item can still take, and where they go."});
        bua b = button(root, ix + bw + 8, cy, iw - bw - 8, 32, tabBlocked ? go : iron, "Not possible  " + nBlocked, new Act(A_TAB, 1));
        hint(b, new String[]{"Not possible", "Enchantments for this item type that cannot go on it now, each with why."});
        cy += 32 + 10;
        int lh = y + h - IN - cy, pw = iw - VP_CHROME + 8;
        hfa panel = new hfa(ud(), null, SFPoint.ZERO, new SFSize(pw, 10), sk.panelTransparent);
        int ry = 2;
        if (!DfUiEnchant.recipesLoaded) {
            text(panel, 8, ry + 6, pw - 16, 22, dim, "Asking the server for the recipes...");
            ry += 32;
        } else if ((tabBlocked ? nBlocked : nAvail) == 0) {
            text(panel, 8, ry + 6, pw - 16, 22, bodyB, tabBlocked ? "Nothing is blocked." : "Nothing more can go on this item.");
            ry = wrapped(panel, 8, ry + 30, pw - 16, 3, dim, 13, 400, tabBlocked ? "Every enchantment for this item type can still be added." : "Its slots are full or it already has every enchantment its type allows. The Not possible tab says why for each one.", 19);
        }
        for (int g = 0; g < GROUPS.length; g++) {
            List rows = new ArrayList();
            for (int i = 0; i < opts.size(); i++) {
                DfUiEnchant.Option o = (DfUiEnchant.Option) opts.get(i);
                if (o.listed && (o.why != null) == tabBlocked && groupOf(o.r) == g) rows.add(o);
            }
            if (rows.isEmpty()) continue;
            java.util.Collections.sort(rows, new java.util.Comparator() {
                public int compare(Object p, Object q) {
                    return ((DfUiEnchant.Option) p).r.title.compareToIgnoreCase(((DfUiEnchant.Option) q).r.title);
                }
            });
            if (ry > 2) ry += 6;
            rect(panel, 0, ry, pw, GROUP_H - 4, sk.railBg);
            text(panel, 10, ry + 3, pw - 70, 22, groupText, GROUPS[g]);
            text(panel, pw - 50, ry + 4, 44, 22, dim, String.valueOf(rows.size()));
            ry += GROUP_H;
            for (int i = 0; i < rows.size(); i++) ry = optionRow(panel, ry, pw, (DfUiEnchant.Option) rows.get(i), lvl);
        }
        panel.aJ(pw, Math.max(ry + 6, lh - 16));
        optView = new cvv(ud(), null, new SFPoint(ix - 4, cy), new SFSize(iw + 8, lh), sk.viewport);
        optView.akR().bPe().a(panel);
        root.c(optView);
    }

    static int optionRow(hfa panel, int ry, int pw, DfUiEnchant.Option o, float lvl) {
        boolean sel = key(o.r).equals(selKey), blocked = o.why != null;
        if (sel) {
            rect(panel, 4, ry + 1, pw - 8, OPT_H - 2, sk.cardBg);
            rect(panel, 4, ry + 1, 3, OPT_H - 2, sk.accent);
        }
        String state, slots = o.trans ? "Transmutation" : o.pre && o.post ? "Prefix or postfix" : o.pre ? "Prefix" : "Postfix";
        evp stStyle;
        if (blocked) {
            state = "Not possible";
            stStyle = err;
        } else if (DfUiEnchant.ready(DfUiEnchant.picks(o.r, lvl))) {
            state = "Ready";
            stStyle = ok;
        } else {
            state = "Need ingredients";
            stStyle = warn;
        }
        int sw = textW(state, 13, 600) + 6, nw = pw - 18 - sw - 16;
        text(panel, 16, ry + 4, nw, 22, blocked ? dim : sel ? bodyB : body, fit(o.r.title, nw, 14, sel ? 700 : 400));
        text(panel, pw - sw - 8, ry + 5, sw, 22, stStyle, state);
        String second = blocked ? capital(o.why) : effectShort(o.r);
        int ww = blocked ? pw - 26 : pw - 26 - 130;
        text(panel, 16, ry + 25, ww, 18, blocked ? small : dim, fit(second, ww, blocked ? 12 : 13, 400));
        if (!blocked) text(panel, pw - 136, ry + 25, 128, 18, DfAdminSkin.text(12, 600, sk.accent, false), fitRight(slots, 128, 12, 600));
        hit(panel, 4, ry, pw - 8, OPT_H, new Act(A_OPT, DfUiEnchant.recipes.indexOf(o.r)), new String[]{o.r.title, effectShort(o.r),
            blocked ? "Not possible: " + o.why : "Goes in: " + slots.toLowerCase(), blocked ? "" : state.equals("Ready") ? "You carry the ingredients." : "You do not carry all the ingredients (see the right side)."});
        return ry + OPT_H;
    }

    static void slotTile(clk item, int attr, String name, int x, int y, int w) {
        boolean offered = DfUiEnchant.offers(item, attr);
        bee b = DfUiEnchant.existing(item, attr);
        rect(root, x, y, w, 56, sk.cardBg);
        rect(root, x, y, w, 2, !offered ? sk.textMuted : b == null ? sk.ok : sk.accent);
        text(root, x + 10, y + 7, w - 20, 18, label, fit(name, w - 22, 12, 700));
        String v, tip;
        evp st;
        if (!offered) {
            v = "Not on this item";
            st = small;
            tip = "This item type has no " + name.toLowerCase() + " slot.";
        } else if (b == null) {
            v = attr == DfUiEnchant.TRANSMUTATION ? "Not transmuted" : "Free";
            st = ok;
            tip = attr == DfUiEnchant.TRANSMUTATION ? "It can still be transmuted (once)." : "One " + name.toLowerCase() + " enchantment can go here.";
        } else if (attr == DfUiEnchant.TRANSMUTATION) {
            v = "Transmuted";
            st = bodyB;
            tip = "Already transmuted: it cannot be transmuted again.";
        } else {
            v = DfUiEnchant.enchName(b) + "  " + DfUiCraft.fmt(DfUiEnchant.strength(b));
            st = bodyB;
            tip = DfUiEnchant.enchName(b) + ", strength " + DfUiCraft.fmt(DfUiEnchant.strength(b)) + ". Taken: enchantments cannot be replaced or removed.";
        }
        text(root, x + 10, y + 27, w - 20, 22, st, fit(v, w - 20, 14, 700));
        hint(hitArea(root, x, y, w, 56), new String[]{name.charAt(0) + name.substring(1).toLowerCase(), tip});
    }

    // ---- what an enchantment does (the game's enchantment infos) ------------------------------------------------------------------

    static String effectShort(DfUiEnchant.Rec r) {
        if (r.trans) return "Turns it into a " + DfUiCraft.resName(r.target);
        if ("B".equals(r.cls)) return "Extra damage vs " + r.attr.replace(",", ", ");
        if ("I".equals(r.cls)) return r.attr + " of the item";
        if ("A".equals(r.cls)) return "Adds " + r.attr;
        return "+ " + friendly(r.attr);
    }

    static String friendly(String attr) {
        if (attr == null) return "?";
        if (attr.endsWith(" Bonus")) return attr.substring(0, attr.length() - 6);
        return attr;
    }

    static String capital(String s) {
        return s == null || s.length() == 0 ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** the full effect as one paragraph, with the numbers the game's formula gives for the chosen ingredients */
    static String effectLong(DfUiEnchant.Rec r, float[] range, boolean weapon) {
        String n = range == null ? "its strength" : DfUiCraft.fmt(range[0]).equals(DfUiCraft.fmt(range[1])) ? DfUiCraft.fmt(range[0]) : DfUiCraft.fmt(range[0]) + " to " + DfUiCraft.fmt(range[1]);
        if (r.trans) return "Turns the item into a " + DfUiCraft.resName(r.target) + ". Its prefix and postfix stay; the new item's level comes from the ingredient quality, your Wisdom and the weapon's rank. All ingredients are used.";
        if ("B".equals(r.cls)) return "Melee and ranged attacks deal " + (range == null ? "" : "+ ") + n + (range == null ? " as extra" : "") + " damage magnitude against " + r.attr.replace(",", ", ") + ", while the weapon is drawn.";
        if ("I".equals(r.cls)) return r.attr + " of the item + " + n + ": a lasting change of the item itself." + (weapon ? " Melee damage uses it x25; staffs use it for spell magnitude." : "");
        if ("C".equals(r.cls)) return friendly(r.attr) + " + " + n + (weapon ? " while the weapon is drawn." : " while it is worn.");
        return effectShort(r) + " (strength " + n + ").";
    }

    // ---- 3 RESULT: the chosen enchantment ---------------------------------------------------------------------------------------

    static void right(clk item, DfUiEnchant.Option o, int x, int y, int w, int h, float lvl) {
        panel(root, x, y, w, h);
        int ix = x + IN + 4, iw = w - 2 * IN - 8;
        if (DfUiEnchant.deliverOffer) {
            deliverView(ix, y + IN, iw, h - 2 * IN);
            return;
        }
        DfUiEnchant.Rec sr = selRec();
        if (DfUiEnchant.quoteWanted && sr != null) {
            prepareView(sr, ix, y + IN, iw, h - 2 * IN);
            return;
        }
        int ty = y + IN;
        boolean active = o != null && o.why == null;
        text(root, ix, ty - 2, iw, 20, active ? labelAccent : label, "3   RESULT");
        ty += 22;
        int jobH = DfUiEnchant.busy() ? 70 : 0;
        if (item == null || o == null) {
            text(root, ix, ty + 30, iw, 26, h2, item == null ? "Nothing chosen yet" : "Pick an enchantment");
            wrapped(root, ix, ty + 58, iw, 3, dim, 13, 400, item == null ? "Choose an item on the left, then an enchantment in the middle." : "Click one in the Available list. Its result, ingredients and the Enchant button appear here.", 19);
            if (jobH > 0) jobView(ix, y + h - IN - jobH + 6, iw);
            return;
        }
        DfUiEnchant.Rec r = o.r;
        // where: prefix / postfix
        if (r.trans) where = DfUiEnchant.TRANSMUTATION;
        else if (!(where == DfUiEnchant.PREFIX && o.pre) && !(where == DfUiEnchant.POSTFIX && o.post)) where = o.pre ? DfUiEnchant.PREFIX : o.post ? DfUiEnchant.POSTFIX : where;
        String base = DfUiEnchant.name(item);
        String result = r.trans ? DfUiCraft.resName(r.target) : where == DfUiEnchant.PREFIX ? (r.prefix.length() > 0 ? r.prefix + " " : "") + base : base + (r.postfix.length() > 0 ? " " + r.postfix : "");
        dck rt = text(root, ix, ty, iw, 28, o.why == null ? resultText : h1, fit(result, iw, 20, 700));
        hint(rt, new String[]{"Result", result});
        ty += 30;
        String sub = r.title + (r.trans ? "  -  transmutation" : where == DfUiEnchant.PREFIX ? "  -  as prefix" : "  -  as postfix");
        text(root, ix, ty, iw, 20, dim, fit(sub, iw, 13, 400));
        ty += 26;
        if (!r.trans && o.why == null && o.pre && o.post) {
            int bw = (iw - 8) / 2;
            bua b1 = button(root, ix, ty, bw, 32, where == DfUiEnchant.PREFIX ? go : iron, "As prefix", new Act(A_WHERE, DfUiEnchant.PREFIX));
            hint(b1, new String[]{"Prefix slot", "Result: " + (r.prefix.length() > 0 ? r.prefix + " " : "") + base});
            bua b2 = button(root, ix + bw + 8, ty, iw - bw - 8, 32, where == DfUiEnchant.POSTFIX ? go : iron, "As postfix", new Act(A_WHERE, DfUiEnchant.POSTFIX));
            hint(b2, new String[]{"Postfix slot", "Result: " + base + (r.postfix.length() > 0 ? " " + r.postfix : "")});
            ty += 32 + 10;
        }
        DfUiEnchant.Pick[] p = DfUiEnchant.picks(r, lvl);
        float[] range = DfUiEnchant.ready(p) && !r.trans ? DfUiEnchant.strengthRange(r, p) : null;
        boolean weapon = DfUiEnchant.offers(item, DfUiEnchant.TRANSMUTATION) || DfUiEnchant.offers(item, DfUiEnchant.PREFIX);
        // the bottom block first (buttons, checklist), then what fits above it
        int g = DfUiEnchant.gold();
        List why = blockers(item, o, p, g, lvl);
        boolean can = why.isEmpty();
        int by = y + h - IN - BTN_H - (DfUiEnchant.prepareOn ? BTN_H + 10 : 0);
        int checkN = can ? 2 : Math.min(3, why.size());
        int checkTop = by - 12 - 20 - checkN * 19 - (can || why.size() <= 3 ? 0 : 17) - jobH;
        int effLines = h < 600 ? 2 : 3;
        ty = wrapped(root, ix, ty, iw, effLines, body, 14, 400, effectLong(r, range, weapon), 19) + 4;
        if (!r.trans) {
            String s = range != null ? "Strength  " + (DfUiCraft.fmt(range[0]).equals(DfUiCraft.fmt(range[1])) ? DfUiCraft.fmt(range[0]) : DfUiCraft.fmt(range[0]) + " - " + DfUiCraft.fmt(range[1])) + "   (your ingredients and Wisdom)"
                    : "Strength  " + DfUiCraft.fmt(r.mag * 18f / 85f) + " (Q1) to " + DfUiCraft.fmt(r.mag * 100f / 85f) + " (Q5, Wisdom 100)";
            dck st = text(root, ix, ty, iw, 20, range != null ? accent : dim, fit(s, iw, 14, 700));
            hint(st, new String[]{"Strength", "The game rolls it when the enchant finishes: (1.2 x Q + 10 x random x (Wisdom - 20) / 80) x magnitude / 85,", "Q = 5 x the sum of the three ingredient qualities. There is no failure roll."});
            ty += 26;
        }
        // ingredients table
        int cS = ix + iw - 34, cB = cS - 64, cN = cB - 52, cH = cN - 60;
        int rowsRoom = Math.max(1, (checkTop - 8 - (ty + 22)) / 26);
        if (ty + 22 + 26 <= checkTop) {
            text(root, ix, ty, cH - ix - 8, 18, label, fit(cH - ix > 230 ? "INGREDIENTS (EACH ENCHANT)" : "INGREDIENTS", cH - ix - 10, 12, 700));
            text(root, cH, ty, 56, 18, label, "HAVE");
            text(root, cN, ty, 48, 18, label, "NEED");
            dck bh = text(root, cB, ty, 60, 18, label, DfUiEnchant.bankLoaded ? "BANK" : "BANK ..");
            hint(bh, new String[]{"In bank", "Usable ingredients (the quality your skill allows) lying loose in your bank, all tabs.", "Prepare bag packs from these."});
            ty += 22;
            int rows = 0;
            for (int k = 0; k < p.length && rows < rowsRoom; k++, rows++) {
                DfUiEnchant.Pick x0 = p[k];
                boolean rare = k == p.length - 1;
                if (rows % 2 == 0) rect(root, ix - 4, ty - 2, iw + 8, 26, sk.cardBg);
                int icon = x0.stack != null ? DfUiEnchant.type(x0.stack) : x0.group;
                itemIcon(root, ix, ty + 1, 20, icon);
                String nm = DfUiCraft.resName(x0.group) + (rare ? "  (rare)" : x0.stack != null ? "  Q" + (int) x0.q : "");
                text(root, ix + 28, ty + 1, cH - ix - 36, 20, body, fit(nm, cH - ix - 36, 14, 400));
                text(root, cH, ty + 1, 56, 20, x0.stack != null ? ok : warn, DfUiAuction.gold(x0.have));
                text(root, cN, ty + 1, 48, 20, body, String.valueOf(x0.need));
                text(root, cB, ty + 1, 60, 20, dim, DfUiEnchant.bankLoaded ? DfUiAuction.gold(x0.bank) : "..");
                text(root, cS, ty + 1, 34, 20, x0.stack != null ? ok : err, x0.stack != null ? "OK" : "short");
                hint(hitArea(root, ix - 4, ty - 2, iw + 8, 26), new String[]{DfUiCraft.resName(x0.group),
                    rare ? "Rare ingredient: exactly this type, 1 per enchant." : "Any " + DfUiCraft.resName(x0.group) + " of quality " + DfUiEnchant.maxQuality(lvl)
                        + " or lower (your skill), " + x0.need + " in ONE stack per enchant; the window uses the highest quality you carry.",
                    x0.tooHigh > 0 ? x0.tooHigh + " more you carry are above the quality your skill allows." : ""});
                ty += 26;
            }
            if (ty + 26 <= checkTop) {
                if (rows % 2 == 0) rect(root, ix - 4, ty - 2, iw + 8, 26, sk.cardBg);
                itemIcon(root, ix, ty + 1, 20, lft.las);
                text(root, ix + 28, ty + 1, cH - ix - 36, 20, body, fit("Gold (fee)", cH - ix - 36, 14, 400));
                text(root, cH, ty + 1, 56, 20, g >= gn() ? ok : warn, DfUiAuction.gold(g));
                text(root, cN, ty + 1, 48, 20, body, String.valueOf(gn()));
                text(root, cS, ty + 1, 34, 20, g >= gn() ? ok : err, g >= gn() ? "OK" : "short");
                ty += 26;
            }
        }
        // checklist: right below the table (never lower than the space kept for it)
        int cy = Math.min(checkTop, ty + 14);
        text(root, ix, cy, iw, 18, label, can ? "READY" : "WHY YOU CANNOT ENCHANT YET");
        cy += 20;
        if (can) {
            wrapped(root, ix, cy, iw, 2, ok, 13, 600, "Everything is in place. Takes 13 s at the station; stand still.", 19);
        } else {
            for (int i = 0; i < checkN; i++) {
                String s = (String) why.get(i);
                dck c = text(root, ix, cy + i * 19, iw, 19, err, fit("-  " + s, iw, 13, 600));
                hint(c, new String[]{"Cannot enchant yet", s});
            }
            if (why.size() > checkN) text(root, ix + 14, cy + checkN * 19, iw - 14, 17, small, "+ " + (why.size() - checkN) + " more (hover Enchant)");
        }
        if (jobH > 0) jobView(ix, by - 10 - jobH + 6, iw);
        // buttons
        int others = 0;
        for (int i = 0; i < DfUiEnchant.list.size(); i++) if (!DfUiEnchant.list.get(i).equals(DfUiEnchant.selected)) others++;
        int ew = others > 0 ? (iw - 8) / 2 : iw;
        String[] tip = new String[Math.min(6, why.size()) + 2];
        tip[0] = "Enchant";
        tip[1] = can ? "Puts the item and the ingredients into the station's slots and starts the game's enchanting (13 s)." : "Not yet:";
        for (int i = 0; i + 2 < tip.length; i++) tip[i + 2] = "- " + why.get(i);
        bua en = button(root, ix, by, ew, BTN_H, can ? go : iron, can ? "Enchant" : "Enchant  (not ready)", new Act(A_ENCHANT, 0));
        hint(en, tip);
        if (others > 0) {
            bua all = button(root, ix + ew + 8, by, iw - ew - 8, BTN_H, can ? go : iron, "Enchant all " + (others + 1) + " items", new Act(A_ALL, 0));
            hint(all, new String[]{"Enchant all", "The same enchantment on every queued item it fits, one after the other.", "Items it does not fit (conflicts) are skipped."});
        }
        if (DfUiEnchant.prepareOn) {
            int py = by + BTN_H + 10;
            bua m = button(root, ix, py, 34, BTN_H, ironSmall, "-", new Act(A_UNITS_DOWN, 0));
            hint(m, new String[]{"Fewer enchants to prepare"});
            rect(root, ix + 38, py + 2, 44, BTN_H - 4, sk.railBg);
            text(root, ix + 38, py + 6, 44, 22, DfUiCraftWindow.centred(15, 700, sk.text), String.valueOf(units));
            bua pl = button(root, ix + 86, py, 34, BTN_H, ironSmall, "+", new Act(A_UNITS, 0));
            hint(pl, new String[]{"More enchants to prepare (up to " + MAX_UNITS + ")"});
            int qx = ix + 126;
            if (DfUiEnchant.list.size() > 1) {
                bua ql = button(root, qx, py, 78, BTN_H, ironSmall, "= queue", new Act(A_UNITS_LIST, 0));
                hint(ql, new String[]{"As many as the queue", DfUiEnchant.list.size() + " items"});
                qx += 84;
            }
            bua pb = button(root, qx, py, ix + iw - qx, BTN_H, iron, fit(ix + iw - qx > 240 ? "Prepare bag for " + units + "..." : "Prepare bag...", ix + iw - qx - 24, 14, 600), new Act(A_PREPARE, 0));
            hint(pb, new String[]{"Prepare bag", "The server packs a bag in your bank with the ingredients for " + units + " enchant" + (units == 1 ? "" : "s") + ".",
                "Fee " + DfUiAuction.gold(DfUiEnchant.fee) + " gold. You confirm first; then you can have it delivered (" + DfUiAuction.gold(DfUiEnchant.deliveryFee) + ")."});
        }
    }

    /** every reason the enchant cannot start now (the game would refuse it or the window could not fill the slots) */
    static List blockers(clk item, DfUiEnchant.Option o, DfUiEnchant.Pick[] p, int gold, float lvl) {
        List l = new ArrayList();
        if (!DfUiEnchant.recipesLoaded) l.add("The recipes are still loading from the server.");
        if (o.why != null) l.add("Not possible on this item: " + o.why + ".");
        int mq = DfUiEnchant.maxQuality(lvl);
        if (mq <= 0) l.add("You need the Enchantment skill to use any ingredient.");
        else {
            for (int k = 0; k < p.length; k++) {
                DfUiEnchant.Pick x = p[k];
                if (x.stack != null) continue;
                boolean rare = k == p.length - 1;
                String nm = DfUiCraft.resName(x.group);
                String s;
                if (x.have >= x.need) s = nm + ": " + x.need + " must be in ONE stack (you have " + x.have + " in smaller stacks).";
                else s = nm + ": need " + x.need + (rare ? "" : " (Q" + mq + " or lower)") + ", you carry " + x.have + (x.bank > 0 ? ", " + DfUiAuction.gold(x.bank) + " in the bank" : "") + ".";
                if (x.tooHigh > 0 && x.stack == null) s += " " + x.tooHigh + " above your quality limit.";
                l.add(s);
            }
        }
        if (gold < gn()) l.add("Gold: " + gn() + " needed in your backpack, you carry " + DfUiAuction.gold(gold) + ".");
        if (DfUiEnchant.busy()) l.add("An enchant is running: wait for it or press Stop.");
        return l;
    }

    static void jobView(int x, int y, int w) {
        DfUiEnchant.Job j = DfUiEnchant.running;
        if (j == null && DfUiEnchant.jobs.isEmpty()) return;
        rect(root, x - 4, y, w + 8, 58, sk.cardBg);
        rect(root, x - 4, y, 3, 58, sk.accent);
        String s = j == null ? "Waiting to start" : j.phase < 2 ? "Putting the item in" : j.phase == 2 ? "Putting the ingredients in" : "Enchanting - stand still";
        String what = j == null ? "" : j.r.title + ":  ";
        text(root, x + 6, y + 5, w - 120, 22, accent, fit(what + s, w - 120, 14, 700));
        text(root, x + 6, y + 27, w - 120, 18, small, DfUiEnchant.jobs.isEmpty() ? "Last in the queue" : DfUiEnchant.jobs.size() + " more queued after this one");
        rect(root, x + 6, y + 47, w - 124, 5, sk.railBg);
        barW = w - 124;
        bar = rect(root, x + 6, y + 47, Math.max(1, (int) (barW * progress())), 5, sk.accent);
        bua b = button(root, x + w - 104, y + 12, 104, BTN_H, ironSmall, "Stop", new Act(A_STOP, 0));
        hint(b, new String[]{"Stop", "Empties the queue. An enchant the game already started finishes."});
    }

    /** the running enchant: the moves count to 15 %, the game's 13 s timer the rest */
    static float progress() {
        DfUiEnchant.Job j = DfUiEnchant.running;
        if (j == null) return 0f;
        if (j.phase < 3) return 0.05f * (j.phase + 1);
        long start = j.until - 17000L;
        float f = (System.currentTimeMillis() - start) / 13000f;
        return Math.max(0.15f, Math.min(1f, 0.15f + 0.85f * f));
    }

    // ---- Prepare bag: confirm, then the delivery question ---------------------------------------------------------------------

    static void prepareView(DfUiEnchant.Rec r, int ix, int y, int iw, int h) {
        int ty = y + 2, fy = y + h - BTN_H;
        text(root, ix, ty, iw, 26, h1, "Prepare bag");
        ty += 28;
        text(root, ix, ty, iw, 22, dim, fit(units + " x " + r.title + ", packed in your bank", iw, 13, 400));
        ty += 34;
        String[] q = DfUiEnchant.quote;
        if (q == null || q.length < 15 || !q[0].equals(key(r))) {
            text(root, ix, ty, iw, 22, dim, "Asking the server what it can pack...");
            button(root, ix, fy, 140, BTN_H, iron, "Back", new Act(A_BACK, 0));
            return;
        }
        int asked = (int) DfUiAuction.l(q[1]), n = (int) DfUiAuction.l(q[2]);
        String why = q[14];
        if (n < asked && n > 0) {
            text(root, ix, ty, iw, 22, warn, fit("Your bank holds enough for " + n + " complete enchant" + (n == 1 ? "" : "s") + ", not " + asked + ".", iw, 13, 600));
            ty += 24;
        }
        if (q[13].length() > 0) {
            text(root, ix, ty, iw, 18, label, "MISSING FOR " + asked);
            ty += 20;
            ty = pairs(q[13], ix + 8, ty, iw - 8, err, 13, 600) + 8;
        }
        if (why.length() > 0) {
            ty = wrapped(root, ix, ty + 4, iw, 3, err, 13, 600, why, 19);
            button(root, ix, fy, 140, BTN_H, iron, "Back", new Act(A_BACK, 0));
            return;
        }
        text(root, ix, ty, iw, 18, label, "PACKED FROM YOUR BANK - " + n + " COMPLETE ENCHANT" + (n == 1 ? "" : "S"));
        ty += 20;
        ty = pairs(q[12], ix + 8, ty, iw - 8, body, 14, 400) + 12;
        String bag = q[5].equals("bank") ? "An empty bag from your bank" : q[5].startsWith("buy:") ? "A new " + DfUiCraft.resName((int) DfUiAuction.l(q[5].substring(4))) : "-";
        ty = costRow(ix, ty, iw, "Bag", bag, DfUiAuction.l(q[4]));
        ty = costRow(ix, ty, iw, "Service fee", "Preparing the bag", DfUiAuction.l(q[3]));
        rect(root, ix, ty + 2, iw, 1, sk.textMuted);
        ty += 10;
        long total = DfUiAuction.l(q[9]);
        text(root, ix, ty, iw - 160, 26, h2, "Total");
        text(root, ix + iw - 160, ty, 160, 26, accent, fitRight(DfUiAuction.gold(total) + " gold", 160, 14, 700));
        ty += 30;
        ty = wrapped(root, ix, ty, iw, 2, small, 12, 400, "Paid from your backpack first (" + DfUiAuction.gold(DfUiAuction.l(q[10])) + "), then your bank (" + DfUiAuction.gold(DfUiAuction.l(q[11])) + ").", 18);
        wrapped(root, ix, ty, iw, 2, small, 12, 400, "After that you can have it delivered to your backpack for " + DfUiAuction.gold(DfUiAuction.l(q[8])) + " gold.", 18);
        bua okb = button(root, ix, fy, iw - 150, BTN_H, go, fit("Prepare the bag - " + DfUiAuction.gold(total) + " gold", iw - 180, 15, 700), new Act(A_CONFIRM, 0));
        hint(okb, new String[]{"Prepare the bag now", "The server checks everything again; nothing is charged if anything changed."});
        button(root, ix + iw - 140, fy, 140, BTN_H, iron, "Cancel", new Act(A_BACK, 0));
    }

    static int costRow(int x, int y, int w, String what, String detail, long price) {
        text(root, x, y, 110, 22, bodyB, what);
        text(root, x + 110, y, w - 110 - 120, 22, dim, fit(detail, w - 110 - 124, 13, 400));
        text(root, x + w - 120, y, 120, 22, price > 0 ? body : ok, fitRight(price > 0 ? DfUiAuction.gold(price) + " gold" : "free", 120, 14, 400));
        return y + 26;
    }

    /** the bag is ready in the bank: "Deliver it to your backpack for 2,000 gold?" */
    static void deliverView(int ix, int y, int iw, int h) {
        int ty = y + 2;
        text(root, ix, ty, iw, 26, h1, "Your bag is ready");
        ty += 34;
        ty = wrapped(root, ix, ty, iw, 2, ok, 13, 600, "It waits in your bank with the ingredients.", 20) + 18;
        ty = wrapped(root, ix, ty, iw, 2, h2, 15, 700, "Deliver it to your backpack for " + DfUiAuction.gold(DfUiEnchant.deliveryFee) + " gold?", 22) + 6;
        ty = wrapped(root, ix, ty, iw, 3, small, 12, 400, "Refused and not charged when the bag would put you over your weight limit - it then waits in your bank.", 18);
        int fy = ty + 20, bw = (iw - 10) / 2;
        bua d = button(root, ix, fy, bw, BTN_H + 4, go, fit("Deliver - " + DfUiAuction.gold(DfUiEnchant.deliveryFee) + " gold", bw - 24, 15, 700), new Act(A_DELIVER, 0));
        hint(d, new String[]{"Deliver", "The bag goes into your backpack now."});
        bua l = button(root, ix + bw + 10, fy, iw - bw - 10, BTN_H + 4, iron, "Leave in bank", new Act(A_NODELIVER, 0));
        hint(l, new String[]{"Leave in bank", "Free. Take the bag from your bank yourself (or ask for delivery within 15 minutes: !ench deliver)."});
    }

    static int pairs(String s, int x, int y, int w, evp style, int px, int weight) {
        String[] f = DfUiCraft.split(s, ';');
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < f.length; i++) {
            int c = f[i].indexOf(':');
            if (c <= 0) continue;
            String one = DfUiAuction.gold(DfUiAuction.l(f[i].substring(c + 1))) + " " + DfUiCraft.resName((int) DfUiAuction.l(f[i].substring(0, c)));
            String cand = line.length() > 0 ? line + ",  " + one : one;
            if (line.length() > 0 && textW(cand, px, weight) > w) {
                text(root, x, y, w, 20, style, fit(line.toString(), w, px, weight));
                y += 21;
                line.setLength(0);
                line.append(one);
            } else {
                line.setLength(0);
                line.append(cand);
            }
        }
        if (line.length() > 0) {
            text(root, x, y, w, 20, style, fit(line.toString(), w, px, weight));
            y += 21;
        }
        return y;
    }

    // ---- polling, actions ---------------------------------------------------------------------------------------------------

    /** what can change without an action: the items, their enchantments, the slots, the backpack ingredients, the gold */
    static long signature() {
        long s = DfUiEnchant.version * 31L + DfUiEnchant.list.size() + (DfUiEnchant.running == null ? 0 : 7 + DfUiEnchant.running.phase) + DfUiEnchant.jobs.size() * 131L;
        try {
            List a = DfUiEnchant.items();
            for (int i = 0; i < a.size(); i++) {
                clk c = (clk) a.get(i);
                s = s * 31 + c.hWb.Type * 7 + c.eo() + (c.agf() == null ? 0 : 1000 + c.agf().ordinal());
                if (DfUiEnchant.enchantable(c)) s = s * 31 + DfUiEnchant.summary(c).hashCode();
            }
            s = s * 31 + DfUiEnchant.slotItems().size();
        } catch (Throwable t) {
            // keep
        }
        return s;
    }

    static void poll() {
        btk o = owner;
        if (o == null || !o.aGQ()) return;
        long now = System.currentTimeMillis();
        try {
            if (watchPlace(now)) return;
        } catch (Throwable t) {
            // keep the window as it is
        }
        if (builtVersion != DfUiEnchant.version) {
            rebuild();
            return;
        }
        if (now >= nextSig) {
            nextSig = now + 700;
            if (signature() != sig) {
                rebuild();
                return;
            }
        }
        try {
            if (bar != null && bar.isInitialized()) bar.aJ(Math.max(1, (int) (barW * progress())), 5);
        } catch (Throwable t) {
            bar = null;
        }
        restoreScroll();
    }

    // ---- position / size (this client), on the screen (the crafting window's rules) --------------------------------------------

    static final int MIN_W = 1060, MIN_H = 660;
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

    static SFPoint onScreen(int x, int y, SFSize size, int sw, int sh) {
        return new SFPoint(Math.max(0, Math.min(x, sw - size.W)), Math.max(0, Math.min(y, sh - size.H)));
    }

    static java.io.File placeFile() {
        String base = System.getenv("LOCALAPPDATA");
        if (base == null || base.length() == 0) base = System.getProperty("user.home") + java.io.File.separator + "AppData" + java.io.File.separator + "Local";
        return new java.io.File(base + java.io.File.separator + "DFInfinite64", "enchant_window.txt");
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
            dkh.c(4, "DfEnchant", "window place: " + t);
        }
    }

    static void collect() {
        listScroll = DfUiAuctionWindow.scroll(listView);
        optScroll = DfUiAuctionWindow.scroll(optView);
    }

    static void restoreScroll() {
        try {
            if (listScroll > 0 && listView != null && listView.isInitialized()) {
                ((esa) listView.akR().bPe()).g(SFDimension.VERTICAL, listScroll);
                listScroll = -1;
            }
            if (optScroll > 0 && optView != null && optView.isInitialized()) {
                ((esa) optView.akR().bPe()).g(SFDimension.VERTICAL, optScroll);
                optScroll = -1;
            }
        } catch (Throwable t) {
            listScroll = optScroll = -1;
        }
    }

    static void rebuild() {
        btk o = owner;
        if (o == null || !o.aGQ()) return;
        collect();
        int ls = listScroll, os = optScroll;
        if (win != null && root != null && root.isInitialized()) {   // the next build places it from the remembered place
            SFPoint p = win.aFX();
            int[] cur = loadPlace();
            if (cur == null || cur[0] != p.X || cur[1] != p.Y || cur[2] != root.getWidth() || cur[3] != root.getHeight()) savePlace(p.X, p.Y, root.getWidth(), root.getHeight());
        }
        o.hA(false);
        o.hA(true);
        listScroll = ls;
        optScroll = os;
    }

    static DfUiEnchant.Rec selRec() {
        for (int i = 0; i < DfUiEnchant.recipes.size(); i++) if (key((DfUiEnchant.Rec) DfUiEnchant.recipes.get(i)).equals(selKey)) return (DfUiEnchant.Rec) DfUiEnchant.recipes.get(i);
        return null;
    }

    static void act(int kind, int arg) {
        collect();
        DfUiEnchant.Rec r = selRec();
        clk item = DfUiEnchant.byGuid(DfUiEnchant.selected);
        switch (kind) {
            case A_CLOSE:
                close();
                return;
            case A_ITEM:
                if (arg >= 0 && arg < DfUiEnchant.list.size()) {
                    DfUiEnchant.selected = (SFGUID) DfUiEnchant.list.get(arg);
                    DfUiEnchant.place(DfUiEnchant.byGuid(DfUiEnchant.selected));
                }
                DfUiEnchant.quoteWanted = false;
                optScroll = -1;
                break;
            case A_ADD:
                if (arg >= 0 && arg < carried.size()) {
                    clk c = DfUiEnchant.byGuid((SFGUID) carried.get(arg));
                    DfUiEnchant.add(c);
                    DfUiEnchant.place(c);
                }
                optScroll = -1;
                break;
            case A_DROP:
                if (arg >= 0 && arg < DfUiEnchant.list.size()) DfUiEnchant.remove((SFGUID) DfUiEnchant.list.get(arg));
                break;
            case A_OPT:
                if (arg >= 0 && arg < DfUiEnchant.recipes.size()) selKey = key((DfUiEnchant.Rec) DfUiEnchant.recipes.get(arg));
                DfUiEnchant.quoteWanted = false;
                break;
            case A_TAB:
                tabBlocked = arg == 1;
                optScroll = -1;
                break;
            case A_WHERE:
                where = arg;
                break;
            case A_TAKE: {
                clk c = DfUiEnchant.inSlot(0);
                eio pack = packRef(ud());
                if (c != null && pack != null) DfUiEnchant.game().a(c, pack, null, -1);
                break;
            }
            case A_ENCHANT: {
                if (item == null || r == null) {
                    DfUiEnchant.say(item == null ? "Choose an item first (step 1)." : "Pick an enchantment first (step 2).", true);
                    break;
                }
                DfUiEnchant.Option o = chosen(DfUiEnchant.options(item));
                if (o == null) return;
                float lvl = DfUiEnchant.skillLevel(ud());
                List why = blockers(item, o, DfUiEnchant.picks(r, lvl), DfUiEnchant.gold(), lvl);
                if (!why.isEmpty()) {
                    DfUiEnchant.say("Cannot enchant yet: " + why.get(0), true);
                    break;
                }
                DfUiEnchant.enqueue(item.abu, r, r.trans ? DfUiEnchant.TRANSMUTATION : where);
                break;
            }
            case A_ALL: {
                if (item == null || r == null) return;
                if (DfUiEnchant.busy()) {
                    DfUiEnchant.say("An enchant is running: wait for it or press Stop.", true);
                    break;
                }
                int n = 0;
                List order = new ArrayList();
                order.add(item.abu);
                for (int i = 0; i < DfUiEnchant.list.size(); i++) if (!DfUiEnchant.list.get(i).equals(item.abu)) order.add(DfUiEnchant.list.get(i));
                for (int i = 0; i < order.size(); i++) {
                    clk c = DfUiEnchant.byGuid((SFGUID) order.get(i));
                    if (c == null || !fits(c, r)) continue;
                    int w = r.trans ? DfUiEnchant.TRANSMUTATION : slotFor(c, r);
                    DfUiEnchant.enqueue(c.abu, r, w);
                    n++;
                }
                DfUiEnchant.say(n == 0 ? r.title + " fits none of the queued items now." : n + " item" + (n == 1 ? "" : "s") + " queued for " + r.title + ".", n == 0);
                break;
            }
            case A_STOP:
                DfUiEnchant.cancelAll();
                DfUiEnchant.say("Stopped (an enchant already started finishes).", false);
                break;
            case A_UNITS:
                units = Math.min(MAX_UNITS, units + 1);
                break;
            case A_UNITS_DOWN:
                units = Math.max(1, units - 1);
                break;
            case A_UNITS_LIST:
                units = Math.max(1, Math.min(MAX_UNITS, DfUiEnchant.list.size()));
                break;
            case A_PREPARE:
                if (r == null) return;
                DfUiEnchant.quoteWanted = true;
                DfUiEnchant.quote = null;
                DfUiEnchant.send("!ench quote " + (r.trans ? "T" : "E") + " " + r.type + " " + units);
                break;
            case A_CONFIRM: {
                String[] q = DfUiEnchant.quote;
                if (r == null || q == null || q.length < 15) return;
                DfUiEnchant.send("!ench prepare " + (r.trans ? "T" : "E") + " " + r.type + " " + units + " " + DfUiAuction.l(q[9]));
                DfUiEnchant.say("Preparing the bag...", false);
                break;
            }
            case A_BACK:
                DfUiEnchant.quoteWanted = false;
                break;
            case A_DELIVER:
                DfUiEnchant.deliverOffer = false;
                DfUiEnchant.send("!ench deliver");
                DfUiEnchant.say("Delivering the bag...", false);
                break;
            case A_NODELIVER:
                DfUiEnchant.deliverOffer = false;
                DfUiEnchant.say("The bag waits in your bank (delivery can still be asked within 15 minutes with !ench deliver).", false);
                break;
            default:
                return;
        }
        rebuild();
    }

    static boolean fits(clk c, DfUiEnchant.Rec r) {
        List o = DfUiEnchant.options(c);
        for (int i = 0; i < o.size(); i++) {
            DfUiEnchant.Option x = (DfUiEnchant.Option) o.get(i);
            if (x.r == r) return x.listed && x.why == null;
        }
        return false;
    }

    /** the chosen slot when it is free on that item, else the other one */
    static int slotFor(clk c, DfUiEnchant.Rec r) {
        List o = DfUiEnchant.options(c);
        for (int i = 0; i < o.size(); i++) {
            DfUiEnchant.Option x = (DfUiEnchant.Option) o.get(i);
            if (x.r != r) continue;
            if (where == DfUiEnchant.PREFIX && x.pre) return DfUiEnchant.PREFIX;
            if (where == DfUiEnchant.POSTFIX && x.post) return DfUiEnchant.POSTFIX;
            return x.pre ? DfUiEnchant.PREFIX : DfUiEnchant.POSTFIX;
        }
        return where;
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
                dkh.c(4, "DfEnchant", "action " + this.kind + ": " + t);
            }
        }

        public boolean cO() {
            this.w();
            return true;
        }
    }

    // ---- building blocks (the crafting window's) ----------------------------------------------------------------------------

    static int textW(String t, int size, int weight) {
        try {
            return ud().b(DfAdminSkin.font(size, weight), t).W;
        } catch (Throwable e) {
            return t.length() * (size / 2 + 1);
        }
    }

    /** the text cut to a measured width, with "..." */
    static String fit(String t, int w, int px, int weight) {
        if (t == null) return "";
        if (textW(t, px, weight) <= w) return t;
        int lo = 0, hi = t.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (textW(t.substring(0, mid).trim() + "...", px, weight) <= w) lo = mid;
            else hi = mid - 1;
        }
        return lo <= 0 ? "..." : t.substring(0, lo).trim() + "...";
    }

    /** right-aligned in a box of width w (left-aligned styles: padded on the left by measurement) */
    static String fitRight(String t, int w, int px, int weight) {
        String f = fit(t, w, px, weight);
        int pad = w - textW(f, px, weight), sp = Math.max(1, textW(" ", px, weight));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pad / sp - 1; i++) b.append(' ');
        return b.append(f).toString();
    }

    /** the text wrapped by measured width into at most maxLines lines (the last one with "..." when it does not fit); returns y below */
    static int wrapped(alc parent, int x, int y, int w, int maxLines, evp style, int px, int weight, String t, int lineH) {
        String[] words = t.split(" ");
        List lines = new ArrayList();
        String cur = "";
        for (int i = 0; i < words.length; i++) {
            String cand = cur.length() == 0 ? words[i] : cur + " " + words[i];
            if (cur.length() > 0 && textW(cand, px, weight) > w) {
                lines.add(cur);
                cur = words[i];
            } else cur = cand;
        }
        if (cur.length() > 0) lines.add(cur);
        boolean cut = lines.size() > maxLines;
        for (int i = 0; i < lines.size() && i < maxLines; i++) {
            String s = (String) lines.get(i);
            if (cut && i == maxLines - 1) s = fit(s + " " + lines.get(i + 1), w, px, weight);
            dck d = text(parent, x, y, w, lineH, style, fit(s, w, px, weight));
            if (cut) hint(d, new String[]{t});
            y += lineH;
        }
        return y;
    }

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

    static att rect(alc parent, int x, int y, int w, int h, SFColorRGBA c) {
        DfUiOverlay r = new DfUiOverlay(ud(), new SFPoint(x, y), new SFSize(Math.max(1, w), Math.max(1, h)), FLAT);
        r.b(c);
        parent.c(r);
        return r;
    }

    static void hit(alc parent, int x, int y, int w, int h, hcz cb, String[] hint) {
        if (w <= 0 || h <= 0) return;
        Hit a = new Hit(new SFPoint(x, y), new SFSize(w, h));
        if (cb != null) a.eB().a(true, cb);
        parent.c(a);
        if (hint != null) hint(a, hint);
    }

    /** a click-less area (for a tooltip over several texts) */
    static Hit hitArea(alc parent, int x, int y, int w, int h) {
        Hit a = new Hit(new SFPoint(x, y), new SFSize(Math.max(1, w), Math.max(1, h)));
        parent.c(a);
        return a;
    }

    final static class Hit
    extends gh {
        Hit(SFPoint pos, SFSize size) {
            super(ud(), null, pos, size, SFControlButton$Mode.Click, sk.control);
        }
    }
}
