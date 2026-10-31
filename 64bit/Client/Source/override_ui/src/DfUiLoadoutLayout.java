// override_ui (arena loadouts, 2026-10-24, Source/notes/game_mode_protocol.md 9.6): the layout of the Loadouts window (the
// server's "open loadouts <team>" at the Loadouts stone), pure, through DfUiModeLayout.Sink (drawn headless by mode_render.py).
//   Saved tab    the player's loadouts (slot, name, summary, item icons): Equip / Edit / Rename / Delete; an empty slot: "Save
//                what I wear" / "Build"; one name field for Save and Rename
//   Builder tab  left: search box + category chips + slot chips (armour / jewellery) + the filtered catalog (icon, name,
//                category and slot, Add / Remove) with pages; right: the loadout being built on a paperdoll (click a slot to
//                empty it) and the backpack (click to take one off); bottom: target slot 1..max, name, Save / Save and equip,
//                Clear
// compact = small screens (smaller paperdoll boxes, fewer rows): fits 1280 x 720.
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class DfUiLoadoutLayout {
    private DfUiLoadoutLayout() {
    }

    public static final int W = 960, G = DfUiModeLayout.G;
    public static final int A_TAB = 10, A_CAT = 11, A_SLOTF = 12, A_PAGE = 13, A_ADD = 14, A_UNWEAR = 15, A_UNPACK = 16, A_TARGET = 17,
            A_LSAVE = 18, A_LEQUIP = 19, A_LEDIT = 20, A_LRENAME = 21, A_LDELETE = 22, A_BSAVE = 23, A_BCLEAR = 24, A_SEARCH = 25, A_NEWBUILD = 26,
            A_REMOVE = 27, A_SLOTSTEP = 28;
    public static final int E_NAME = 1, E_SEARCH = 2, E_BNAME = 3;
    public static final int ID_COUNT = 20;
    static final int T_BODY = DfUiModeLayout.T_BODY, T_BOLD = DfUiModeLayout.T_BOLD, T_SMALL = DfUiModeLayout.T_SMALL, T_LABEL = DfUiModeLayout.T_LABEL,
            T_MUTED = DfUiModeLayout.T_MUTED, T_TAG = DfUiModeLayout.T_TAG, T_OK = DfUiModeLayout.T_OK, T_SUB = DfUiModeLayout.T_SUB;
    static final int B_PRIMARY = DfUiModeLayout.B_PRIMARY, B_SECONDARY = DfUiModeLayout.B_SECONDARY, B_DANGER = DfUiModeLayout.B_DANGER;
    static final int RGB_ACCENT = 0x3B82F6, RGB_BODY = 0x262B33;
    /** button styles for item tiles (no text): an empty / a filled slot */
    public static final int TILE = -1, TILE_ON = -2;

    /** a category's tile colour and letter (an item without a resource name) */
    public static int catColour(String c) {
        if (c.equals("set") || c.equals("armour")) return 0x64748B;
        if (c.equals("weapon")) return 0xB45309;
        if (c.equals("shield")) return 0x475569;
        if (c.equals("bow")) return 0x15803D;
        if (c.equals("staff")) return 0x7C3AED;
        if (c.equals("jewel")) return 0xCA8A04;
        if (c.equals("potion")) return 0xBE123C;
        if (c.equals("food")) return 0xA16207;
        return 0x3A4150;
    }

    public static String catLetter(String c) {
        if (c.equals("set")) return "SET";
        String n = DfUiLoadout.catName(c);
        return n.length() > 0 ? n.substring(0, 1) : "?";
    }

    /** a button / field action (pure: the model and the request queue); true = the window rebuilds */
    public static boolean act(int kind, String a, long now) {
        int n = DfUiMode.parseInt(a, 0);
        switch (kind) {
            case A_TAB:
                DfUiLoadout.tab = n;
                if (n == DfUiLoadout.TAB_BUILD && !DfUiLoadout.catalogComplete) DfUiLoadout.requestCatalog();
                return true;
            case A_CAT:
                DfUiLoadout.cat = a;
                DfUiLoadout.slotFilter = "";
                DfUiLoadout.page = 0;
                return true;
            case A_SLOTF:
                DfUiLoadout.slotFilter = a;
                DfUiLoadout.page = 0;
                return true;
            case A_PAGE:
                DfUiLoadout.page += n;
                return true;
            case A_SEARCH:
                DfUiLoadout.page = 0;
                return true;
            case A_ADD: DfUiLoadout.add(n); return true;
            case A_UNWEAR: DfUiLoadout.unwear(a); return true;
            case A_UNPACK: DfUiLoadout.unpack(n); return true;
            case A_REMOVE: DfUiLoadout.remove(n); return true;
            case A_SLOTSTEP: {                                 // the slot stepper: Any slot -> each slot of the category -> Any slot
                List sl = DfUiLoadout.slotsOf(DfUiLoadout.cat);
                sl.add(0, "");
                int at = Math.max(0, sl.indexOf(DfUiLoadout.slotFilter));
                DfUiLoadout.slotFilter = (String)sl.get(((at + n) % sl.size() + sl.size()) % sl.size());
                DfUiLoadout.page = 0;
                return true;
            }
            case A_TARGET: DfUiLoadout.target = n; return true;
            case A_NEWBUILD:
                DfUiLoadout.clearBuild();
                DfUiLoadout.target = n;
                DfUiLoadout.tab = DfUiLoadout.TAB_BUILD;
                if (!DfUiLoadout.catalogComplete) DfUiLoadout.requestCatalog();
                return true;
            case A_LSAVE: DfUiLoadout.save(n, DfUiLoadout.buildName); return false;
            case A_LEQUIP: DfUiLoadout.equip(n); return false;
            case A_LEDIT:
                DfUiLoadout.loadSaved(n);
                if (!DfUiLoadout.catalogComplete) DfUiLoadout.requestCatalog();
                return true;
            case A_LRENAME:
                if (DfUiLoadout.cleanName(DfUiLoadout.buildName).length() == 0) {
                    DfUiMode.notice = "Type the new name in the Name field first.";
                    DfUiMode.noticeAt = now;
                    return true;
                }
                DfUiLoadout.rename(n, DfUiLoadout.buildName);
                return false;
            case A_LDELETE:
                if (DfUiLoadout.deleteArmed == n && now - DfUiLoadout.deleteArmedAt < 5000L) {
                    DfUiLoadout.deleteArmed = 0;
                    DfUiLoadout.delete(n);
                } else {
                    DfUiLoadout.deleteArmed = n;
                    DfUiLoadout.deleteArmedAt = now;
                }
                return true;
            case A_BSAVE:
                if (DfUiLoadout.buildSize() == 0) {
                    DfUiMode.notice = "Add some items first.";
                    DfUiMode.noticeAt = now;
                    return true;
                }
                DfUiLoadout.saveBuild(DfUiLoadout.target, n == 1);
                return false;
            case A_BCLEAR: DfUiLoadout.clearBuild(); return true;
            default: return false;
        }
    }

    public static String title() {
        return "Loadouts";
    }

    /** the window; returns the client height */
    public static int build(DfUiModeLayout.Sink s, int w, long now, boolean compact) {
        int y = G;
        // tabs + what the server said last
        s.button(G, y, 170, 34, DfUiLoadout.tab == DfUiLoadout.TAB_SAVED ? B_PRIMARY : B_SECONDARY, "Saved loadouts", A_TAB, "0");
        s.button(G + 178, y, 170, 34, DfUiLoadout.tab == DfUiLoadout.TAB_BUILD ? B_PRIMARY : B_SECONDARY, "Builder", A_TAB, "1");
        s.text(G + 364, y, w - 2 * G - 364, 34, T_SMALL, -1, DfUiModeLayout.clip(DfUiMode.noticeText(now), w - 2 * G - 364, 12), DfUiModeLayout.ID_NOTICE);
        y += 34 + 12;
        if (DfUiLoadout.tab == DfUiLoadout.TAB_SAVED) return saved(s, y, w, now, compact);
        return builder(s, y, w, now, compact);
    }

    // ---- saved ------------------------------------------------------------------------------------------------------------------

    static int saved(DfUiModeLayout.Sink s, int y, int w, long now, boolean compact) {
        int rowH = compact ? 72 : 80;
        boolean armedLive = now - DfUiLoadout.deleteArmedAt < 5000L;
        for (int slot = 1; slot <= DfUiLoadout.max; slot++) {
            String name = DfUiLoadout.names[slot];
            s.panel(G, y, w - 2 * G, rowH, DfUiModeLayout.P_CARD);
            s.fill(G + 12, y + 12, 28, 28, name != null ? RGB_ACCENT : DfUiModeLayout.RGB_TAG);
            s.text(G + 12, y + 12, 28, 28, T_TAG, 0xFFFFFF, String.valueOf(slot), -1);
            int bx = w - G - 12;                                   // buttons from the right
            if (name == null) {
                bx -= 150;
                s.button(bx, y + (rowH - 36) / 2, 150, 36, B_SECONDARY, "Build new...", A_NEWBUILD, String.valueOf(slot));
                bx -= 8 + 190;
                s.button(bx, y + (rowH - 36) / 2, 190, 36, B_PRIMARY, "Save what I wear", A_LSAVE, String.valueOf(slot));
                s.text(G + 52, y + 12, bx - G - 64, 22, T_MUTED, -1, "Empty slot", -1);
                s.text(G + 52, y + 34, bx - G - 64, 18, T_SMALL, -1, DfUiModeLayout.clip("Save your current gear here, or build one from the catalog.", bx - G - 64, 12), -1);
            } else {
                boolean armed = armedLive && DfUiLoadout.deleteArmed == slot;
                bx -= 96;
                s.button(bx, y + (rowH - 36) / 2, 96, 36, armed ? B_DANGER : B_SECONDARY, armed ? "Sure?" : "Delete", A_LDELETE, String.valueOf(slot));
                bx -= 8 + 92;
                s.button(bx, y + (rowH - 36) / 2, 92, 36, B_SECONDARY, "Rename", A_LRENAME, String.valueOf(slot));
                bx -= 8 + 76;
                s.button(bx, y + (rowH - 36) / 2, 76, 36, B_SECONDARY, "Edit", A_LEDIT, String.valueOf(slot));
                bx -= 8 + 104;
                s.button(bx, y + (rowH - 36) / 2, 104, 36, B_PRIMARY, "Equip", A_LEQUIP, String.valueOf(slot));
                int tw = bx - G - 64;
                s.text(G + 52, y + 8, tw, 22, T_BOLD, -1, DfUiModeLayout.clip(name, tw, 14), -1);
                String sum = DfUiLoadout.summaries[slot] != null ? DfUiLoadout.summaries[slot] : "";
                s.text(G + 52, y + 28, tw, 16, T_SMALL, -1, DfUiModeLayout.clip(sum, tw, 12), -1);
                // the items as icons (worn first)
                List l = DfUiLoadout.savedItems(slot);
                int ix = G + 52, isz = compact ? 20 : 24, n = 0;
                for (int pass = 1; pass >= 0; pass--) {
                    for (int i = 0; i < l.size(); i++) {
                        int[] e = (int[])l.get(i);
                        if (e[2] != pass) continue;
                        if (ix + isz > bx - 12) break;
                        DfUiLoadout.Item it = DfUiLoadout.item(e[0]);
                        s.icon(ix, y + rowH - isz - 8, isz, it != null ? it.res : null, it != null ? it.cat : "other", e[0]);
                        ix += isz + 4;
                        n++;
                    }
                }
                if (l.isEmpty()) s.text(G + 52, y + rowH - 26, tw, 18, T_MUTED, -1, "(items not sent)", -1);
            }
            y += rowH + 8;
        }
        // one name field for Save / Rename
        y += 4;
        s.text(G, y, 60, 32, T_LABEL, -1, "NAME", -1);
        s.edit(G + 60, y, 280, 32, E_NAME, DfUiLoadout.buildName);
        s.text(G + 352, y, w - 2 * G - 352, 32, T_SMALL, -1, "Type a name first, then Save what I wear or Rename. Equip replaces your current arena gear.", -1);
        return y + 32 + G;
    }

    // ---- builder ----------------------------------------------------------------------------------------------------------------

    static int chipW(String t) {
        return 28 + (int)(t.length() * 9.0);                   // 14 px bold button text + the skin's padding
    }

    /** a row of chips that wraps at maxW; returns the y below it */
    static int chips(DfUiModeLayout.Sink s, int x, int y, int maxW, List keys, List labels, String selected, int act) {
        int cx = x;
        for (int i = 0; i < keys.size(); i++) {
            String k = (String)keys.get(i), t = (String)labels.get(i);
            int cw = chipW(t);
            if (cx + cw > x + maxW) {
                cx = x;
                y += 34;
            }
            s.button(cx, y, cw, 28, k.equals(selected) ? B_PRIMARY : B_SECONDARY, t, act, k);
            cx += cw + 6;
        }
        return y + 34;
    }

    static int builder(DfUiModeLayout.Sink s, int y0, int w, long now, boolean compact) {
        int lw = 560, rx = G + lw + G, rw = w - rx - G;
        int bottomH = 56;
        int bodyH = compact ? 500 : 580;
        bottomH = compact ? 52 : 56;
        // ---- left: search row (search box, Search, the slot stepper) + a category rail + the list
        int y = y0;
        s.edit(G, y, 250, 32, E_SEARCH, DfUiLoadout.query);
        s.button(G + 256, y, 76, 32, B_SECONDARY, "Search", A_SEARCH, "");
        List found = DfUiLoadout.filter(DfUiLoadout.query, DfUiLoadout.cat, DfUiLoadout.slotFilter);
        List sk = DfUiLoadout.slotsOf(DfUiLoadout.cat);
        if (!sk.isEmpty()) {                                   // slot filter: one compact stepper instead of a chip row
            int sx0 = G + lw - 200;
            s.button(sx0, y, 36, 32, B_SECONDARY, "<", A_SLOTSTEP, "-1");
            s.button(sx0 + 40, y, 120, 32, DfUiLoadout.slotFilter.length() > 0 ? B_PRIMARY : B_SECONDARY,
                    DfUiLoadout.slotFilter.length() > 0 ? DfUiLoadout.slotName(DfUiLoadout.slotFilter) : "Any slot", A_SLOTSTEP, "1");
            s.button(sx0 + 164, y, 36, 32, B_SECONDARY, ">", A_SLOTSTEP, "1");
        } else {
            s.text(G + 344, y, lw - 344, 32, T_SMALL, -1, "", -1);
        }
        y += 40;
        // category rail (left) - one button per category the catalog has, with its count
        int railW = 120, lx = G + railW + 8, lw2 = lw - railW - 8;
        List ck = DfUiLoadout.cats();
        int ry0 = y;
        for (int i = 0; i < ck.size(); i++) {
            String c = (String)ck.get(i);
            s.button(G, ry0 + i * 34, railW, 30, c.equals(DfUiLoadout.cat) ? B_PRIMARY : B_SECONDARY, DfUiLoadout.catName(c), A_CAT, c);
        }
        s.text(G, ry0 + ck.size() * 34 + 4, railW, 18, DfUiModeLayout.T_CAPTION, -1,
                !DfUiLoadout.catalogComplete ? "loading..." : found.size() + (found.size() == 1 ? " item" : " items"), ID_COUNT);
        int listTop = y, listBottom = y0 + bodyH - 36;
        int rowH = 40, rows = Math.max(3, (listBottom - listTop) / rowH);
        int pages = Math.max(1, (found.size() + rows - 1) / rows);
        if (DfUiLoadout.page >= pages) DfUiLoadout.page = pages - 1;
        if (DfUiLoadout.page < 0) DfUiLoadout.page = 0;
        s.panel(lx, listTop, lw2, rows * rowH + 4, DfUiModeLayout.P_CARD);
        for (int i = 0; i < rows; i++) {
            int k = DfUiLoadout.page * rows + i;
            if (k >= found.size()) break;
            DfUiLoadout.Item it = (DfUiLoadout.Item)found.get(k);
            int ry = listTop + 2 + i * rowH;
            boolean in = DfUiLoadout.inBuild(it.id);
            if (i % 2 == 1) s.fill(lx + 2, ry, lw2 - 4, rowH, DfUiModeLayout.RGB_STRIPE);
            if (in) s.fill(lx + 2, ry, 3, rowH, RGB_ACCENT);
            s.icon(lx + 10, ry + 4, 32, it.res, it.cat, it.id);
            String sl = it.slot();
            String sub = DfUiLoadout.catName(it.cat) + (sl != null ? " - " + DfUiLoadout.slotName(sl)
                    : it.cat.equals("set") ? " - " + DfUiLoadout.setPieces(it).length + " pieces, each in its slot" : " - backpack");
            s.text(lx + 52, ry + 2, lw2 - 52 - 112, 20, in ? T_BOLD : T_BODY, in ? DfUiModeLayout.RGB_ME : -1, DfUiModeLayout.clip(it.label, lw2 - 52 - 112, 14), -1);
            s.text(lx + 52, ry + 21, lw2 - 52 - 112, 16, T_SMALL, -1, DfUiModeLayout.clip(sub, lw2 - 52 - 112, 12), -1);
            boolean stack = it.cat.equals("potion") || it.cat.equals("food") || it.cat.equals("other");   // these add 5 / 1 more per click
            if (in && !stack) s.button(lx + lw2 - 100, ry + 6, 88, 28, B_SECONDARY, "Remove", A_REMOVE, String.valueOf(it.id));
            else s.button(lx + lw2 - 100, ry + 6, 88, 28, B_PRIMARY, in ? "Add more" : "Add", A_ADD, String.valueOf(it.id));
        }
        if (found.isEmpty()) s.text(lx + 16, listTop + 12, lw2 - 32, 22, T_MUTED, -1,
                DfUiLoadout.catalogComplete ? "Nothing matches - try fewer words or another category." : "Asking the server for its catalog...", -1);
        int py = listTop + rows * rowH + 10;
        s.button(lx, py, 96, 28, B_SECONDARY, "< Prev", A_PAGE, "-1");
        s.text(lx + 104, py, lw2 - 208, 28, DfUiModeLayout.T_CAPTION, -1, "Page " + (DfUiLoadout.page + 1) + " of " + pages, -1);
        s.button(lx + lw2 - 96, py, 96, 28, B_SECONDARY, "Next >", A_PAGE, "1");
        // ---- right: the paperdoll + backpack
        s.panel(rx, y0, rw, bodyH, DfUiModeLayout.P_CARD);
        s.text(rx + 14, y0 + 10, rw - 28, 20, T_LABEL, -1, "LOADOUT BEING BUILT", -1);
        String used = DfUiLoadout.names[DfUiLoadout.target];
        s.text(rx + 14, y0 + 30, rw - 28, 18, used != null ? DfUiModeLayout.T_WARN : T_SMALL, -1,
                DfUiModeLayout.clip(DfUiLoadout.buildSize() + " items - saves to slot " + DfUiLoadout.target + (used != null ? ", replacing " + used : " (empty)"), rw - 28, 12), -1);
        int box = compact ? 30 : 44, lab = 14, rowStep = box + lab + 4;
        // a body-shaped grid on aligned rows: the body down the middle, arms and hands beside it, jewellery / cloak / weapons
        // on the outside; a faint silhouette (torso, arms, legs) behind the slots
        String[][] grid = {
            {"ear", null, "head", null, "neck"},
            {"cape", null, "shoulders", null, "robe"},
            {null, "arms", "chest", "elbows", null},
            {null, "hands", "belt", "ring", null},
            {"main", null, "leggings", null, "off"},
            {null, null, "greaves", null, null},
            {null, null, "feet", null, null}};
        int colW = (rw - 28) / 5;
        int top = y0 + 54;
        int mid = rx + 14 + 2 * colW + colW / 2;
        s.fill(mid - box / 2 - 6, top + rowStep - 4, box + 12, 3 * rowStep - 4, RGB_BODY);            // torso
        s.fill(rx + 14 + colW + colW / 2 - 4, top + 2 * rowStep + box / 2 - 3, 2 * colW + 8, 6, RGB_BODY);   // shoulders to hands
        s.fill(mid - box / 2 - 6, top + 4 * rowStep - 4, box + 12, 3 * rowStep - lab, RGB_BODY);      // legs
        Integer setId = (Integer)DfUiLoadout.worn.get("set");
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < 5; c++) {
                String key = grid[r][c];
                if (key == null) continue;
                int cx = rx + 14 + c * colW + (colW - box) / 2, by = top + r * rowStep;
                Integer id = (Integer)DfUiLoadout.worn.get(key);
                boolean fromSet = id == null && setId != null && DfUiLoadout.isArmourSlot(key);
                // a tile button (TILE / TILE_ON: no text; click empties the slot), the icon on top (icons are click-through)
                s.button(cx, by, box, box, id != null || fromSet ? TILE_ON : TILE, "", A_UNWEAR, key);
                if (id != null) {
                    DfUiLoadout.Item it = DfUiLoadout.item(id.intValue());
                    s.icon(cx + 4, by + 4, box - 8, it != null ? it.res : null, it != null ? it.cat : "other", id.intValue());
                } else if (fromSet) {
                    s.text(cx, by, box, box, T_TAG, DfUiModeLayout.RGB_DIM, "SET", -1);
                }
                s.text(rx + 14 + c * colW - 6, by + box, colW + 12, lab, DfUiModeLayout.T_CAPTION, -1, DfUiLoadout.slotName(key), -1);
            }
        }
        int packY = top + 7 * rowStep + 4;
        String setLabel = setId != null && DfUiLoadout.item(setId.intValue()) != null ? DfUiLoadout.item(setId.intValue()).label : null;
        int setW = setLabel != null ? rw - 28 - 96 : rw - 28;
        s.text(rx + 14, packY, setW, 18, T_LABEL, -1, setLabel != null ? DfUiModeLayout.clip("SET: " + setLabel.toUpperCase(), setW, 13) : "BACKPACK", -1);
        if (setLabel != null) {
            s.button(rx + rw - 14 - 88, packY - 5, 88, 26, B_SECONDARY, "Remove", A_UNWEAR, "set");
            packY += 22;
            s.text(rx + 14, packY, rw - 28, 18, T_LABEL, -1, "BACKPACK", -1);
        }
        int px = rx + 14, pyy = packY + 22, ps = 36;
        if (DfUiLoadout.pack.isEmpty()) s.text(rx + 14, pyy, rw - 28, 20, T_MUTED, -1, "Potions, food and spare weapons go here.", -1);
        for (Iterator i = DfUiLoadout.pack.entrySet().iterator(); i.hasNext();) {
            Map.Entry e = (Map.Entry)i.next();
            int id = ((Integer)e.getKey()).intValue(), q = ((Integer)e.getValue()).intValue();
            if (px + ps > rx + rw - 14) {
                px = rx + 14;
                pyy += ps + 6;
                if (pyy + ps > y0 + bodyH - 6) break;
            }
            DfUiLoadout.Item it = DfUiLoadout.item(id);
            s.button(px, pyy, ps, ps, TILE_ON, "", A_UNPACK, String.valueOf(id));
            s.icon(px + 2, pyy + 2, ps - 4, it != null ? it.res : null, it != null ? it.cat : "other", id);
            if (q > 1) s.text(px, pyy + ps - 14, ps - 2, 14, DfUiModeLayout.T_TAG, 0xFFFFFF, "x" + q, -1);
            px += ps + 6;
        }
        // ---- bottom: target slot, name, save
        int by = y0 + bodyH + 12;
        s.panel(G, by, w - 2 * G, bottomH, DfUiModeLayout.P_CARD);
        s.text(G + 14, by, 70, bottomH, T_LABEL, -1, "SAVE TO", -1);
        int sx = G + 84;
        for (int slot = 1; slot <= DfUiLoadout.max; slot++) {
            boolean sel = slot == DfUiLoadout.target;
            s.button(sx, by + (bottomH - 32) / 2, 34, 32, sel ? B_PRIMARY : B_SECONDARY, String.valueOf(slot), A_TARGET, String.valueOf(slot));
            sx += 40;
        }
        s.edit(sx + 8, by + (bottomH - 32) / 2, 220, 32, E_BNAME, DfUiLoadout.buildName);
        int rb = w - G - 14;
        s.button(rb - 96, by + (bottomH - 32) / 2, 96, 32, B_SECONDARY, "Clear", A_BCLEAR, "");
        s.button(rb - 96 - 8 - 150, by + (bottomH - 32) / 2, 150, 32, B_PRIMARY, "Save and equip", A_BSAVE, "1");
        s.button(rb - 96 - 8 - 150 - 8 - 84, by + (bottomH - 32) / 2, 84, 32, B_SECONDARY, "Save", A_BSAVE, "0");
        return by + bottomH + G;
    }
}
