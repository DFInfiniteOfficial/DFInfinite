// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): the Crosshair settings window's layout, as calls on
// a Sink. Pure Java: the game window (DfUiCrosshairWindow) turns the calls into New UI components; the headless check
// (Source/tools/crosshair_sim + crosshair_render.py) records them and draws the same window to PNG.
//
//   left   Live preview (dark + bright sample scene, real size) | Crosshair for (all / each weapon, Melee Bow Magic,
//          grow with resolution) | Share code (copy, paste, use)
//   right  Style gallery (14 tiles, click to pick, the style's one-line description) | tabs Shape / Colour / Outline
//          with sliders (live), switches, colour swatches, hex fields
public final class DfCrosshairLayout {
    // window
    public static final int W = 920, CLIENT_H = 600, G = 8;
    // text styles
    public static final int T_TITLE = 0, T_SUB = 1, T_BODY = 2, T_BOLD = 3, T_SMALL = 4, T_LABEL = 5, T_ACCENT = 6, T_OK = 7,
            T_WARN = 8, T_MUTED = 9, T_SMALL_CENTER = 10, T_WRAP = 11, T_VALUE = 12, T_LABEL_MUTED = 13, T_ACCENT_CENTER = 14, T_OK_WRAP = 15, T_WARN_WRAP = 16;
    // panels / buttons
    public static final int P_CARD = 0, P_HILITE = 1, P_PANE = 2;
    public static final int B_PRIMARY = 0, B_SECONDARY = 1, B_DANGER = 2, B_PICK = 3;
    // actions
    public static final int A_CLOSE = 0, A_STYLE = 1, A_PERWEAPON = 2, A_SLOT = 3, A_SCALERES = 4, A_DOT = 5, A_ROUND = 6,
            A_SPREAD = 7, A_OUTLINE = 8, A_PRESET = 9, A_OUT_PRESET = 10, A_HEX = 11, A_OUT_HEX = 12, A_COPY = 13, A_PASTE = 14,
            A_USE = 15, A_RESET = 16, A_TAB = 17, A_OUT_THICK = 18;
    // sliders (their value labels have id + 100)
    public static final int S_SIZE = 1, S_THICK = 2, S_GAP = 3, S_DOT = 4, S_CLASSIC = 5, S_R = 6, S_G = 7, S_B = 8,
            S_OPACITY = 9, S_OUT_OPACITY = 10;
    public static final int VALUE = 100;
    // edit boxes
    public static final int E_CODE = 1, E_HEX = 2, E_OUT_HEX = 3;
    // crosshair views
    public static final int V_DARK = 0, V_LIGHT = 1, V_TILE = 10;    // V_TILE + style
    public static final int TAB_SHAPE = 0, TAB_COLOUR = 1, TAB_OUTLINE = 2;
    public static final String[] TABS = {"Shape", "Colour", "Outline"};

    // columns
    public static final int LX = 16, LW = 300, RX = 332;
    public static final int PANE = 130;
    public static final int TILE = 60, PITCH = 73, TILE_ROW = 86, PER_ROW = 7;
    public static final int ROW = 34, LABEL_W = 110, SLIDER_X_OFF = 116, SLIDER_W = 280, SLIDER_H = 20;
    public static final int SW = 28, SW_PITCH = 34;

    public interface Sink {
        void panel(int x, int y, int w, int h, int style);
        void image(int x, int y, int w, int h, String texture);
        void text(int x, int y, int w, int h, int style, String s, int id);
        void button(int x, int y, int w, int h, int style, String s, int act, int arg, String[] hint);
        void toggle(int x, int y, boolean on, String label, int act, int arg, String[] hint);
        void slider(int x, int y, int w, int h, int id, int min, int max, int step, int value, String[] hint);
        void swatch(int x, int y, int w, int h, int rgb, boolean selected, int act, int arg, String[] hint);
        void crosshair(int x, int y, int w, int h, int id);
        void edit(int x, int y, int w, int h, int id, String text);
    }

    /** what the window shows (kept between openings) */
    public static final class State {
        public DfCrosshairPrefs prefs;
        public int slot = DfCrosshairPrefs.ALL;       // which crosshair is being edited
        public int tab = TAB_SHAPE;
        public String msg = "";
        public boolean msgWarn;
        public boolean resetArmed;

        public DfCrosshairProfile edited() {
            int s = prefs.perWeapon ? Math.max(1, slot) : DfCrosshairPrefs.ALL;
            return prefs.profiles[s];
        }

        public int editedSlot() {
            return prefs.perWeapon ? Math.max(1, slot) : DfCrosshairPrefs.ALL;
        }
    }

    // ---- hints (hover) ------------------------------------------------------------------------------------------------
    static final String[] H_SCALERES = {"Grow with screen resolution",
        "On: sizes are for a 1080p screen and grow with taller",
        "screens (1440p x 1.33, 4K x 2), so the crosshair looks",
        "the same on every monitor. Off: exact pixels."};
    static final String[] H_EACH = {"Each weapon",
        "A different crosshair for melee, the bow and magic -",
        "e.g. no crosshair for melee, a fine dot for the bow."};
    static final String[] H_SPREAD = {"Spread while moving",
        "The crosshair opens up a little while you run, so you",
        "see at a glance whether you are standing still."};
    static final String[] H_ROUND = {"Round dot", "Round (smooth) instead of square. Dots of 1-2 px are always square."};
    static final String[] H_CODE = {"Share code",
        "The whole look of the crosshair in one line of text -",
        "post it in chat; /crosshair <code> also uses one."};
    static final String[] H_HEX = {"Hex colour", "Type a colour like #3CFF5A or 3cf, then Set."};
    static final String[] H_RESET = {"Reset to default", "Back to the game's own crosshair for every weapon. Click twice."};

    // ---- build --------------------------------------------------------------------------------------------------------

    public static void build(Sink s, State st, int clientW, int clientH) {
        DfCrosshairProfile p = st.edited();
        int rw = clientW - RX - 16;
        left(s, st, p);
        right(s, st, p, rw, clientH);
    }

    static String slotLabel(State st) {
        int sl = st.editedSlot();
        return sl == DfCrosshairPrefs.ALL ? "for all weapons" : sl == DfCrosshairPrefs.MELEE ? "for melee (and unarmed, tools)"
                : sl == DfCrosshairPrefs.BOW ? "for the bow" : "for magic";
    }

    static void left(Sink s, State st, DfCrosshairProfile p) {
        int x = LX, ix = LX + 16, iw = LW - 32;
        // preview
        s.panel(x, 16, LW, 232, P_CARD);
        s.text(ix, 26, iw, 24, T_SUB, "Live preview", -1);
        s.text(ix, 50, iw, 18, T_SMALL, "Real size - exactly as in game", -1);
        int px2 = ix + iw - PANE;
        s.image(ix, 76, PANE, PANE, DfCrosshairAtlas.SCENE_DARK);
        s.crosshair(ix, 76, PANE, PANE, V_DARK);
        s.image(px2, 76, PANE, PANE, DfCrosshairAtlas.SCENE_LIGHT);
        s.crosshair(px2, 76, PANE, PANE, V_LIGHT);
        s.text(ix, 210, PANE, 18, T_SMALL_CENTER, "Dark scene", -1);
        s.text(px2, 210, PANE, 18, T_SMALL_CENTER, "Bright scene", -1);

        // which weapons
        s.panel(x, 260, LW, 156, P_CARD);
        s.text(ix, 270, iw, 24, T_SUB, "Crosshair for", -1);
        int bw = (iw - 4) / 2;
        s.button(ix, 300, bw, 30, st.prefs.perWeapon ? B_SECONDARY : B_PRIMARY, "All weapons", A_PERWEAPON, 0, null);
        s.button(ix + bw + 4, 300, bw, 30, st.prefs.perWeapon ? B_PRIMARY : B_SECONDARY, "Each weapon", A_PERWEAPON, 1, H_EACH);
        if (st.prefs.perWeapon) {
            int tw = (iw - 8) / 3;
            for (int i = 1; i <= 3; i++) {
                s.button(ix + (i - 1) * (tw + 4), 336, tw, 28, st.editedSlot() == i ? B_PRIMARY : B_SECONDARY,
                        DfCrosshairPrefs.MODE_NAMES[i], A_SLOT, i, null);
            }
            String[] when = {"", "shown with melee weapons, unarmed, tools", "shown while a bow is out", "shown while a spell is readied"};
            s.text(ix, 365, iw, 18, T_SMALL, when[st.editedSlot()], -1);
        } else {
            s.text(ix, 336, iw, 36, T_WRAP, "One crosshair everywhere. Each weapon: a different one for melee, bow and magic.", -1);
        }
        s.toggle(ix, 386, st.prefs.scaleRes, "Grow with screen resolution", A_SCALERES, 0, H_SCALERES);

        // share
        s.panel(x, 428, LW, 156, P_CARD);
        s.text(ix, 438, 110, 24, T_SUB, "Share code", -1);
        s.text(ix + 112, 441, iw - 112, 20, T_SMALL, "for friends and chat", -1);
        s.edit(ix, 468, iw, 30, E_CODE, p.encode());
        s.button(ix, 504, 78, 28, B_SECONDARY, "Copy", A_COPY, 0, H_CODE);
        s.button(ix + 82, 504, 78, 28, B_SECONDARY, "Paste", A_PASTE, 0, H_CODE);
        s.button(ix + 164, 504, iw - 164, 28, B_PRIMARY, "Use code", A_USE, 0, H_CODE);
        if (st.msg != null && st.msg.length() > 0) s.text(ix, 538, iw, 40, st.msgWarn ? T_WARN_WRAP : T_OK_WRAP, st.msg, -1);
    }

    static void right(Sink s, State st, DfCrosshairProfile p, int rw, int clientH) {
        int x = RX, ix = RX + 16, iw = rw - 32;
        // style gallery
        s.panel(x, 16, rw, 232, P_CARD);
        s.text(ix, 26, 70, 24, T_SUB, "Style", -1);
        s.text(ix + 64, 29, iw - 64, 20, T_ACCENT, slotLabel(st), -1);
        int[] order = DfCrosshairProfile.ORDER;
        for (int i = 0; i < order.length; i++) {
            int st0 = order[i];
            int col = i % PER_ROW, row = i / PER_ROW;
            int cx = ix + col * PITCH, ty = 56 + row * TILE_ROW, tx = cx + (PITCH - TILE) / 2;
            boolean sel = p.style == st0;
            if (sel) s.panel(tx - 3, ty - 3, TILE + 6, TILE + 6, P_HILITE);
            s.button(tx, ty, TILE, TILE, B_SECONDARY, "", A_STYLE, st0,
                    new String[]{DfCrosshairProfile.NAME[st0], DfCrosshairProfile.DESC[st0]});
            s.crosshair(tx, ty, TILE, TILE, V_TILE + st0);
            s.text(cx, ty + TILE + 3, PITCH, 18, sel ? T_ACCENT_CENTER : T_SMALL_CENTER, DfCrosshairProfile.NAME[st0], -1);
        }
        s.text(ix, 226, iw, 18, T_SMALL, DfCrosshairProfile.NAME[p.style] + ": " + DfCrosshairProfile.DESC[p.style], -1);

        // tabs + the tab's card
        int tw = 110;
        for (int i = 0; i < TABS.length; i++) {
            s.button(x + i * (tw + 4), 260, tw, 30, st.tab == i ? B_PRIMARY : B_SECONDARY, TABS[i], A_TAB, i, null);
        }
        int cy = 298, ch = clientH - cy - 16;
        s.panel(x, cy, rw, ch, P_CARD);
        int uses = DfCrosshairProfile.uses(p.style);
        String sty = DfCrosshairProfile.NAME[p.style];
        if (p.style == DfCrosshairProfile.NONE) {
            s.text(ix, cy + 14, iw, 24, T_BODY, "No crosshair is drawn " + slotLabel(st) + ".", -1);
            s.text(ix, cy + 40, iw, 18, T_SMALL, "Pick a style above to show one again.", -1);
            return;
        }
        if (st.tab == TAB_SHAPE) shapeTab(s, p, uses, sty, ix, iw, cy);
        else if (st.tab == TAB_COLOUR) colourTab(s, p, uses, ix, iw, cy);
        else outlineTab(s, p, uses, sty, ix, iw, cy);
    }

    static void sliderRow(Sink s, int ix, int y, String label, boolean used, String unusedBy, int id, int min, int max, int step,
            int value, String valueText, String[] hint) {
        s.text(ix, y, LABEL_W, 28, used ? T_LABEL : T_LABEL_MUTED, label, -1);
        if (used) {
            s.slider(ix + SLIDER_X_OFF, y + 4, SLIDER_W, SLIDER_H, id, min, max, step, value, hint);
            s.text(ix + SLIDER_X_OFF + SLIDER_W + 12, y, 90, 28, T_VALUE, valueText, id + VALUE);
        } else {
            s.text(ix + SLIDER_X_OFF, y, SLIDER_W + 100, 28, T_MUTED, "not used by " + unusedBy, -1);
        }
    }

    static void shapeTab(Sink s, DfCrosshairProfile p, int uses, String sty, int ix, int iw, int cy) {
        int y = cy + 12;
        if ((uses & DfCrosshairProfile.F_CLASSIC) != 0) {
            sliderRow(s, ix, y, "Size", true, sty, S_CLASSIC, DfCrosshairProfile.CLASSIC_MIN, DfCrosshairProfile.CLASSIC_MAX,
                    DfCrosshairProfile.CLASSIC_STEP, p.classicPct, valueText(S_CLASSIC, p), null);
            y += ROW;
            s.text(ix, y + 4, iw, 40, T_WRAP, "The game's own crosshair. 100 % is its original size; the Colour tab tints it "
                    + "(white keeps the original colours).", -1);
            return;
        }
        boolean dotStyle = p.style == DfCrosshairProfile.DOT;
        sliderRow(s, ix, y, p.style == DfCrosshairProfile.TRIAD ? "Spacing" : "Size", (uses & DfCrosshairProfile.F_SIZE) != 0, sty,
                S_SIZE, DfCrosshairProfile.SIZE_MIN, DfCrosshairProfile.SIZE_MAX, 1, p.size, valueText(S_SIZE, p), null);
        y += ROW;
        sliderRow(s, ix, y, "Thickness", (uses & DfCrosshairProfile.F_THICK) != 0, sty, S_THICK, DfCrosshairProfile.THICK_MIN,
                DfCrosshairProfile.THICK_MAX, 1, p.thick, valueText(S_THICK, p), null);
        y += ROW;
        sliderRow(s, ix, y, "Gap", (uses & DfCrosshairProfile.F_GAP) != 0, sty, S_GAP, DfCrosshairProfile.GAP_MIN,
                DfCrosshairProfile.GAP_MAX, 1, p.gap, valueText(S_GAP, p), null);
        y += ROW;
        sliderRow(s, ix, y, dotStyle ? "Dot size" : p.style == DfCrosshairProfile.TRIAD ? "Dot size" : "Centre dot", (uses & DfCrosshairProfile.F_DOT) != 0,
                sty, S_DOT, DfCrosshairProfile.DOT_MIN, DfCrosshairProfile.DOT_MAX, 1, p.dotSize, valueText(S_DOT, p), null);
        y += ROW + 6;
        int tx = ix;
        if ((uses & DfCrosshairProfile.F_DOT) != 0 && !DfCrosshairProfile.dotForced(p.style)) {
            s.toggle(tx, y, p.dot, p.style == DfCrosshairProfile.TRIAD ? "Centre dot" : "Centre dot", A_DOT, 0, null);
            tx += 150;
        }
        if ((uses & DfCrosshairProfile.F_DOT) != 0) {
            s.toggle(tx, y, p.roundDot, "Round dot", A_ROUND, 0, H_ROUND);
            tx += 150;
        }
        if ((uses & DfCrosshairProfile.F_SPREAD) != 0) {
            s.toggle(tx, y, p.spread, "Spread while moving", A_SPREAD, 0, H_SPREAD);
        }
        y += ROW + 4;
        s.text(ix, y, iw, 40, T_WRAP, shapeHelp(p.style), -1);
    }

    static String shapeHelp(int style) {
        switch (style) {
            case DfCrosshairProfile.DOT: return "Dot size is the diameter. Small square dots stay sharpest; round dots from 3 px.";
            case DfCrosshairProfile.CROSS: return "Size is how far each arm reaches from the centre.";
            case DfCrosshairProfile.CIRCLE: case DfCrosshairProfile.CIRCLE_DOT:
                return "Size is the circle's radius; the centre dot sits exactly on the aim point.";
            case DfCrosshairProfile.WARD: return "Size is how far the ticks reach; the ring sits inside them.";
            case DfCrosshairProfile.RUNE: return "Size is the distance from the centre to the diamond's points.";
            case DfCrosshairProfile.TRIAD: return "Spacing is the distance of the three dots from the aim point.";
            case DfCrosshairProfile.CORNERS: return "Size is the box's half width; Gap opens the middle of each side.";
            case DfCrosshairProfile.CHEVRON: return "The tip is the aim point; Gap moves it down, Size sets the arms' reach.";
            default: return "Size is how far the arms reach from the centre; Gap is the open space in the middle.";
        }
    }

    static void colourTab(Sink s, DfCrosshairProfile p, int uses, int ix, int iw, int cy) {
        int y = cy + 12;
        s.text(ix, y, LABEL_W, 28, T_LABEL, "Presets", -1);
        int[] pr = DfCrosshairProfile.PRESETS;
        for (int i = 0; i < pr.length; i++) {
            s.swatch(ix + SLIDER_X_OFF + i * SW_PITCH, y, SW, SW, pr[i], p.rgb == pr[i], A_PRESET, i,
                    new String[]{DfCrosshairProfile.PRESET_NAMES[i], DfCrosshairProfile.hex(pr[i])});
        }
        y += ROW + 2;
        s.text(ix, y, LABEL_W, 28, T_LABEL, "Hex", -1);
        s.edit(ix + SLIDER_X_OFF, y - 1, 110, 30, E_HEX, DfCrosshairProfile.hex(p.rgb));
        s.button(ix + SLIDER_X_OFF + 116, y, 60, 28, B_SECONDARY, "Set", A_HEX, 0, H_HEX);
        s.swatch(ix + SLIDER_X_OFF + 186, y, SW, SW, p.rgb, false, -1, 0, null);
        y += ROW + 4;
        int r = p.rgb >> 16 & 255, g = p.rgb >> 8 & 255, b = p.rgb & 255;
        sliderRow(s, ix, y, "Red", true, "", S_R, 0, 255, 1, r, String.valueOf(r), null);
        y += ROW;
        sliderRow(s, ix, y, "Green", true, "", S_G, 0, 255, 1, g, String.valueOf(g), null);
        y += ROW;
        sliderRow(s, ix, y, "Blue", true, "", S_B, 0, 255, 1, b, String.valueOf(b), null);
        y += ROW;
        sliderRow(s, ix, y, "Opacity", true, "", S_OPACITY, DfCrosshairProfile.OPACITY_MIN, DfCrosshairProfile.OPACITY_MAX, 5,
                p.opacity, valueText(S_OPACITY, p), null);
        y += ROW + 4;
        s.text(ix, y, iw, 40, T_WRAP, p.style == DfCrosshairProfile.CLASSIC
                ? "Tints the game's crosshair: white keeps its own colours."
                : "Bright, saturated colours stand out best - check both scenes in the preview.", -1);
    }

    static void outlineTab(Sink s, DfCrosshairProfile p, int uses, String sty, int ix, int iw, int cy) {
        int y = cy + 12;
        if ((uses & DfCrosshairProfile.F_OUTLINE) == 0) {
            s.text(ix, y, iw, 24, T_BODY, sty + " has no outline.", -1);
            s.text(ix, y + 26, iw, 18, T_SMALL, "The classic crosshair keeps the game's own look.", -1);
            return;
        }
        s.toggle(ix, y, p.outline, "Outline", A_OUTLINE, 0, null);
        s.text(ix + 130, y, iw - 130, 28, T_SMALL, "a dark edge keeps it readable on any background", -1);
        y += ROW + 4;
        boolean on = p.outline;
        s.text(ix, y, LABEL_W, 28, on ? T_LABEL : T_LABEL_MUTED, "Colour", -1);
        int[] op = DfCrosshairProfile.OUTLINE_PRESETS;
        for (int i = 0; i < op.length; i++) {
            s.swatch(ix + SLIDER_X_OFF + i * SW_PITCH, y, SW, SW, op[i], p.outlineRgb == op[i], A_OUT_PRESET, i,
                    new String[]{DfCrosshairProfile.OUTLINE_PRESET_NAMES[i]});
        }
        int hx = ix + SLIDER_X_OFF + op.length * SW_PITCH + 10;
        s.edit(hx, y - 1, 110, 30, E_OUT_HEX, DfCrosshairProfile.hex(p.outlineRgb));
        s.button(hx + 116, y, 60, 28, B_SECONDARY, "Set", A_OUT_HEX, 0, H_HEX);
        y += ROW + 2;
        s.text(ix, y, LABEL_W, 28, on ? T_LABEL : T_LABEL_MUTED, "Width", -1);
        for (int i = DfCrosshairProfile.OUTLINE_MIN; i <= DfCrosshairProfile.OUTLINE_MAX; i++) {
            s.button(ix + SLIDER_X_OFF + (i - 1) * 68, y, 64, 28, p.outlineThick == i ? B_PRIMARY : B_SECONDARY, i + " px", A_OUT_THICK, i, null);
        }
        y += ROW + 2;
        sliderRow(s, ix, y, "Opacity", true, sty, S_OUT_OPACITY, DfCrosshairProfile.OPACITY_MIN, DfCrosshairProfile.OPACITY_MAX, 5,
                p.outlineOpacity, valueText(S_OUT_OPACITY, p), null);
        y += ROW + 4;
        s.text(ix, y, iw, 40, T_WRAP, "Black at 60-80 % suits most colours. Changes to colour, width and opacity show at once in the preview.", -1);
    }

    /** the text right of a slider (also used to refresh it while dragging) */
    public static String valueText(int id, DfCrosshairProfile p) {
        switch (id) {
            case S_SIZE: return p.size + " px";
            case S_THICK: return p.thick + " px";
            case S_GAP: return p.gap + " px";
            case S_DOT: return p.dotSize + " px";
            case S_CLASSIC: return p.classicPct + " %";
            case S_R: return String.valueOf(p.rgb >> 16 & 255);
            case S_G: return String.valueOf(p.rgb >> 8 & 255);
            case S_B: return String.valueOf(p.rgb & 255);
            case S_OPACITY: return p.opacity + " %";
            case S_OUT_OPACITY: return p.outlineOpacity + " %";
            default: return "";
        }
    }

    /** a slider moved: write the value into the profile */
    public static void sliderSet(int id, int v, DfCrosshairProfile p) {
        switch (id) {
            case S_SIZE: p.size = v; break;
            case S_THICK: p.thick = v; break;
            case S_GAP: p.gap = v; break;
            case S_DOT: p.dotSize = v; break;
            case S_CLASSIC: p.classicPct = v; break;
            case S_R: p.rgb = (p.rgb & 0x00FFFF) | (v & 255) << 16; break;
            case S_G: p.rgb = (p.rgb & 0xFF00FF) | (v & 255) << 8; break;
            case S_B: p.rgb = (p.rgb & 0xFFFF00) | (v & 255); break;
            case S_OPACITY: p.opacity = v; break;
            case S_OUT_OPACITY: p.outlineOpacity = v; break;
            default: break;
        }
        p.clamp();
    }

    /** the profile a gallery tile shows: its style at a standard size, in the edited crosshair's colours */
    public static DfCrosshairProfile tileProfile(int style, DfCrosshairProfile p) {
        DfCrosshairProfile t = p.copy();
        t.style = style;
        t.size = style == DfCrosshairProfile.TRIAD ? 10 : style == DfCrosshairProfile.WARD ? 16 : 12;
        t.thick = 2;
        t.gap = style == DfCrosshairProfile.CHEVRON ? 0 : style == DfCrosshairProfile.CORNERS ? 6 : 4;
        t.dotSize = style == DfCrosshairProfile.DOT ? 6 : style == DfCrosshairProfile.TRIAD ? 4 : 2;
        t.dot = style == DfCrosshairProfile.RUNE;
        t.spread = false;
        t.classicPct = 100;
        t.opacity = 100;
        return t;
    }

    /** the window's height for a screen (smaller screens: the window is cut, never taller than the screen) */
    public static int clientHeight(int screenH, int barH, int edge) {
        return Math.max(300, Math.min(CLIENT_H, screenH - 16 - barH - edge));
    }
}
