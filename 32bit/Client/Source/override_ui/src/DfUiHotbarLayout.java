// override_ui (stage 3, resize handle; Source/notes/ui_overhaul.md section 5): the pure geometry of the action bar.
// No game classes are used here, so the simulator (Source/tools/ui_sim/UiSim.java) can test every wrap headless.
//
// A bar = the 10 slots of one set. WRAP = slots per row: 10 (10x1), 5 (5x2), 4 (4x3, last row 2), 2 (2x5), 1 (1x10).
// Horizontal-ish wraps (10/5/4) stack the bars top to bottom; vertical-ish wraps (2/1) put the bars side by side
// (three 1x10 bars stacked would be 30 slots tall). Every bar has a MARGIN on its left for the active-set marker.
// Slot size 32..64 px in 4 px steps (every DXT tile size is a multiple of 4).
public final class DfUiHotbarLayout {
    public static final int SLOTS = 10;
    public static final int GAP = 2;          // between slots
    public static final int MARGIN = 6;       // left of every bar: the active-set marker
    public static final int BAR_GAP = 6;      // between wrapped bars (a single-row bar keeps the old 2 px)
    public static final int MIN_SLOT = 32;
    public static final int MAX_SLOT = 64;
    public static final int STEP = 4;
    public static final int[] WRAPS = {10, 5, 4, 2, 1};
    // the content panel around the grid
    public static final int PAD_X = 6;        // left and right of the grid
    public static final int PAD_BOTTOM = 12;  // under the grid: room for the 12 px resize grip (never over a slot)
    public static final int ROW_H = 18;       // one strip row (16 px buttons + 2)
    /** 2026-10-22 compact frame (owner, images 35 / 36): the strip row starts 7 px into the content, so its 11 px glyphs
     *  (3 px into each 16 px button, ui_skin.py hb_*) sit 7 px under the frame's 11 px controls at window y 2 - the gap
     *  between the glyphs of a row - and the grid follows 2 px under the buttons (9 px less frame than before) */
    public static final int STRIP_Y = 7;
    public static final int GLYPH = 3;
    /** the "Set n" label (a child of the window, on the frame controls' row) ends this far from the content's right edge
     *  (6 px before the transparency control) */
    public static final int FRAME_CTRL = 61;
    public static final int MIN_W = 104;      // narrowest content: the five strip buttons fit one row (92 px + margins)
    /** the frame's controls, x from the window's right edge, y = 2: their glyph columns over gear / key / lock (window x =
     *  frame inset 8 + button x + GLYPH), so the right edges of the two rows line up */
    public static final int CLOSE_FROM_RIGHT = 27, STICKY_FROM_RIGHT = 45, SLIDER_FROM_RIGHT = 63;
    public static final int FULL_STRIP_W = 196; // the strip (5 buttons + label) fits on one row from this width on
    public static final int GRIP = 12;

    private DfUiHotbarLayout() {
    }

    public static int wrap(int perRow) {
        for (int i = 0; i < WRAPS.length; i++) if (WRAPS[i] == perRow) return perRow;
        return SLOTS;
    }

    public static int snapSlot(int s) {
        if (s <= MIN_SLOT) return MIN_SLOT;
        if (s >= MAX_SLOT) return MAX_SLOT;
        return MIN_SLOT + ((s - MIN_SLOT + STEP / 2) / STEP) * STEP;
    }

    public static int rows(int perRow) {
        return (SLOTS + perRow - 1) / perRow;
    }

    public static boolean sideBySide(int perRow) {
        return perRow <= 2;
    }

    public static int barGap(int perRow) {
        return perRow == SLOTS ? GAP : BAR_GAP;
    }

    public static int barW(int perRow, int s) {
        return MARGIN + perRow * (s + GAP) - GAP;
    }

    public static int barH(int perRow, int s) {
        return rows(perRow) * (s + GAP) - GAP;
    }

    public static int gridW(int bars, int perRow, int s) {
        return sideBySide(perRow) ? bars * barW(perRow, s) + (bars - 1) * barGap(perRow) : barW(perRow, s);
    }

    public static int gridH(int bars, int perRow, int s) {
        return sideBySide(perRow) ? barH(perRow, s) : bars * barH(perRow, s) + (bars - 1) * barGap(perRow);
    }

    public static int barX(int perRow, int s, int bar) {
        return sideBySide(perRow) ? bar * (barW(perRow, s) + barGap(perRow)) : 0;
    }

    public static int barY(int perRow, int s, int bar) {
        return sideBySide(perRow) ? 0 : bar * (barH(perRow, s) + barGap(perRow));
    }

    public static int slotX(int perRow, int s, int bar, int slot) {
        return barX(perRow, s, bar) + MARGIN + (slot % perRow) * (s + GAP);
    }

    public static int slotY(int perRow, int s, int bar, int slot) {
        return barY(perRow, s, bar) + (slot / perRow) * (s + GAP);
    }

    /** grid pixel -> bar * SLOTS + slot, or -1 (gaps, margins, the empty cells of 4x3, outside) */
    public static int hit(int bars, int perRow, int s, int x, int y) {
        if (x < 0 || y < 0) return -1;
        int bar;
        int lx = x, ly = y;
        if (sideBySide(perRow)) {
            int pitch = barW(perRow, s) + barGap(perRow);
            bar = x / pitch;
            lx = x - bar * pitch;
        } else {
            int pitch = barH(perRow, s) + barGap(perRow);
            bar = y / pitch;
            ly = y - bar * pitch;
        }
        if (bar >= bars) return -1;
        lx -= MARGIN;
        if (lx < 0) return -1;
        int pitch = s + GAP;
        int col = lx / pitch, row = ly / pitch;
        if (col >= perRow || lx % pitch >= s) return -1;
        if (row >= rows(perRow) || ly % pitch >= s) return -1;
        int slot = row * perRow + col;
        return slot < SLOTS ? bar * SLOTS + slot : -1;
    }

    /** strip buttons, left to right: 0 prev, 1 next, 2 lock, 3 bind (key), 4 gear (Action Bar Settings; bars, size and
     *  sound moved into that window) */
    public static final int BUTTONS = 5;
    /** index of the strip height in strip()'s result */
    public static final int SH = 2 + 2 * BUTTONS;

    /**
     * The strip over the grid for a content width w. Returns {labelX, labelW, x0, y0, x1, y1, ..., x4, y4, stripH}
     * (buttons in BUTTONS order). 2026-10-22 (owner: "these buttons should be to the right, under the other 3 ... and
     * maintain their positions when resizing"): row 0 = the "Set n" label from the left up to the frame's three controls
     * at the right end (FRAME_CTRL); the five strip buttons sit right-aligned on the row(s) below, anchored to the right
     * edge (gear rightmost, a little air before the lock); a very narrow bar flows the rest onto one more row, again
     * right-aligned. Same positions relative to the right edge for every shape, size and number of bars.
     */
    public static int[] strip(int w) {
        int[] r = new int[SH + 1];
        r[0] = 8;
        r[1] = Math.max(12, w - FRAME_CTRL - r[0]);
        int right = w - 6, x = right, row = 0;
        for (int i = BUTTONS - 1; i >= 0; i--) {
            int bx = x - 16;
            if (bx < 6) {
                row++;
                x = right;
                bx = x - 16;
            }
            r[2 + 2 * i] = bx;
            r[3 + 2 * i] = STRIP_Y + row * ROW_H;
            x = bx - ((i == 2) ? 6 : 2);           // 2 px between buttons, 6 px of air left of the lock
        }
        r[SH] = STRIP_Y + (row + 1) * ROW_H - 2;
        return r;
    }

    public static int contentW(int bars, int perRow, int s) {
        return Math.max(gridW(bars, perRow, s) + 2 * PAD_X, MIN_W);
    }

    public static int contentH(int bars, int perRow, int s) {
        return strip(contentW(bars, perRow, s))[SH] + 2 + gridH(bars, perRow, s) + PAD_BOTTOM;
    }

    /** the grid's top-left inside the content panel (centred when the strip makes the window wider than the grid) */
    public static int gridLeft(int bars, int perRow, int s) {
        return (contentW(bars, perRow, s) - gridW(bars, perRow, s)) / 2;
    }

    public static int gridTop(int bars, int perRow, int s) {
        return strip(contentW(bars, perRow, s))[SH] + 2;
    }

    /**
     * The resize grip: the content size the owner dragged to (w x h) -> {wrap, slot size} of the layout whose content
     * size is nearest (sum of the width and height differences; ties keep the wider wrap, then the smaller slot).
     */
    public static int[] choose(int bars, int w, int h) {
        int bestP = SLOTS, bestS = MIN_SLOT, best = Integer.MAX_VALUE;
        for (int i = 0; i < WRAPS.length; i++) {
            for (int s = MIN_SLOT; s <= MAX_SLOT; s += STEP) {
                int d = Math.abs(contentW(bars, WRAPS[i], s) - w) + Math.abs(contentH(bars, WRAPS[i], s) - h);
                if (d < best) {
                    best = d;
                    bestP = WRAPS[i];
                    bestS = s;
                }
            }
        }
        return new int[]{bestP, bestS};
    }

    /** "10x1", "5x2", "4x3", "2x5", "1x10" */
    public static String name(int perRow) {
        return perRow + "x" + rows(perRow);
    }
}
