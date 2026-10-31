// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): one crosshair's look - style, size, thickness, gap,
// centre dot, colours, outline, opacity, move spread - and its share code. Pure Java (no game classes): the headless
// checks (Source/tools/crosshair_sim) and the HUD / settings window use the same class.
//
// Size is the OUTER RADIUS in pixels for every style (the arms of a cross end there, a circle's radius, a diamond's
// corners), so switching styles keeps the crosshair about as big as it was. Gap = the empty radius around the centre.
// Classic = the game's own texture (gui/crosshair/02.dds), scaled by classicPct, tinted (white = the original).
public final class DfCrosshairProfile {
    // ---- styles (ids are part of the share code: append only) ---------------------------------------------------------
    public static final int CLASSIC = 0, DOT = 1, CROSS = 2, CROSS_GAP = 3, CIRCLE = 4, CIRCLE_DOT = 5, T_SHAPE = 6,
            CHEVRON = 7, X_CROSS = 8, WARD = 9, RUNE = 10, TRIAD = 11, CORNERS = 12, NONE = 13;
    public static final int STYLES = 14;
    /** gallery order */
    public static final int[] ORDER = {CLASSIC, DOT, CROSS, CROSS_GAP, CIRCLE, CIRCLE_DOT, T_SHAPE, CHEVRON, X_CROSS,
            CORNERS, WARD, RUNE, TRIAD, NONE};
    public static final String[] NAME = {"Classic", "Dot", "Cross", "Gap cross", "Circle", "Circle + dot", "T-shape",
            "Chevron", "X", "Ward", "Rune", "Triad", "Corners", "None"};
    public static final String[] DESC = {
        "The game's own crosshair. Size scales it; the colour tints it (white = original).",
        "A single round or square dot.",
        "A solid plus sign.",
        "A plus with an open centre - the classic shooter crosshair.",
        "A ring around the aim point.",
        "A ring with a dot in the middle.",
        "A cross without the top arm: the target stays visible above.",
        "A ^ whose tip is the aim point.",
        "A diagonal cross.",
        "A ring with four ticks outside it, like a warding sigil.",
        "A diamond rune around the aim point.",
        "Three dots around the aim point, like a triad rune.",
        "Four corner brackets around the aim point.",
        "No crosshair (e.g. for melee only)."};

    // ---- ranges -------------------------------------------------------------------------------------------------------
    public static final int SIZE_MIN = 2, SIZE_MAX = 32;
    public static final int THICK_MIN = 1, THICK_MAX = 4;
    public static final int GAP_MIN = 0, GAP_MAX = 24;
    public static final int DOT_MIN = 1, DOT_MAX = 12;
    public static final int OUTLINE_MIN = 1, OUTLINE_MAX = 2;
    public static final int OPACITY_MIN = 10, OPACITY_MAX = 100;
    public static final int CLASSIC_MIN = 50, CLASSIC_MAX = 300, CLASSIC_STEP = 10;

    // ---- the settings -------------------------------------------------------------------------------------------------
    public int style = CLASSIC;
    public int size = 8;            // outer radius, px
    public int thick = 2;
    public int gap = 3;
    public boolean dot = false;
    public int dotSize = 2;
    public boolean roundDot = true;
    public int rgb = 0xFFFFFF;
    public int opacity = 100;       // %
    public boolean outline = true;
    public int outlineThick = 1;
    public int outlineRgb = 0x000000;
    public int outlineOpacity = 70; // %
    public boolean spread = false;  // the arms open while you move
    public int classicPct = 100;

    public DfCrosshairProfile() {
    }

    public DfCrosshairProfile copy() {
        DfCrosshairProfile p = new DfCrosshairProfile();
        p.set(this);
        return p;
    }

    public void set(DfCrosshairProfile o) {
        style = o.style; size = o.size; thick = o.thick; gap = o.gap; dot = o.dot; dotSize = o.dotSize; roundDot = o.roundDot;
        rgb = o.rgb; opacity = o.opacity; outline = o.outline; outlineThick = o.outlineThick; outlineRgb = o.outlineRgb;
        outlineOpacity = o.outlineOpacity; spread = o.spread; classicPct = o.classicPct;
    }

    public boolean same(DfCrosshairProfile o) {
        return o != null && encode().equals(o.encode());
    }

    public void clamp() {
        style = style < 0 || style >= STYLES ? CLASSIC : style;
        size = c(size, SIZE_MIN, SIZE_MAX);
        thick = c(thick, THICK_MIN, THICK_MAX);
        gap = c(gap, GAP_MIN, GAP_MAX);
        dotSize = c(dotSize, DOT_MIN, DOT_MAX);
        rgb &= 0xFFFFFF;
        outlineRgb &= 0xFFFFFF;
        opacity = c(opacity, OPACITY_MIN, OPACITY_MAX);
        outlineOpacity = c(outlineOpacity, OPACITY_MIN, OPACITY_MAX);
        outlineThick = c(outlineThick, OUTLINE_MIN, OUTLINE_MAX);
        classicPct = c((classicPct + CLASSIC_STEP / 2) / CLASSIC_STEP * CLASSIC_STEP, CLASSIC_MIN, CLASSIC_MAX);
    }

    static int c(int v, int lo, int hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    /** the defaults: the game's own crosshair, exactly as before */
    public static DfCrosshairProfile defaults() {
        return new DfCrosshairProfile();
    }

    // ---- which settings a style uses (the window hides the others) ------------------------------------------------------
    public static final int F_SIZE = 1, F_THICK = 2, F_GAP = 4, F_DOT = 8, F_OUTLINE = 16, F_SPREAD = 32, F_COLOUR = 64, F_CLASSIC = 128;

    public static int uses(int style) {
        switch (style) {
            case CLASSIC: return F_CLASSIC | F_COLOUR;
            case DOT: return F_DOT | F_OUTLINE | F_COLOUR;
            case CROSS: return F_SIZE | F_THICK | F_OUTLINE | F_SPREAD | F_COLOUR;
            case CIRCLE: case WARD: case RUNE: return F_SIZE | F_THICK | F_DOT | F_OUTLINE | F_SPREAD | F_COLOUR;
            case CIRCLE_DOT: return F_SIZE | F_THICK | F_DOT | F_OUTLINE | F_SPREAD | F_COLOUR;
            case TRIAD: return F_SIZE | F_DOT | F_OUTLINE | F_SPREAD | F_COLOUR;     // the three dots use the dot size
            case NONE: return 0;
            default: return F_SIZE | F_THICK | F_GAP | F_DOT | F_OUTLINE | F_SPREAD | F_COLOUR;  // gap cross, T, chevron, X, corners
        }
    }

    /** the dot is part of the style itself (Dot, Circle + dot): its switch is shown on and cannot be turned off */
    public static boolean dotForced(int style) {
        return style == DOT || style == CIRCLE_DOT;
    }

    public boolean hasDot() {
        return dotForced(style) || (dot && (uses(style) & F_DOT) != 0);
    }

    // ---- share code ---------------------------------------------------------------------------------------------------
    // 98 bits of fields + 2 version bits -> 20 base-32 characters (Crockford: no I L O U) + 1 check character,
    // written "DF1-XXXXX-XXXXX-XXXXX-XXXXX-C". Reading ignores case, spaces and dashes and accepts O/I/L for 0/1/1.
    static final String B32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    static final int[][] FIELDS = {   // {bits} in order; values below
        {5}, {6}, {3}, {5}, {1}, {4}, {1}, {24}, {7}, {1}, {2}, {24}, {7}, {1}, {5}, {2}
    };

    private long[] values() {
        return new long[]{style, size, thick - 1, gap, dot ? 1 : 0, dotSize, roundDot ? 1 : 0, rgb, opacity, outline ? 1 : 0,
                outlineThick, outlineRgb, outlineOpacity, spread ? 1 : 0, (classicPct - CLASSIC_MIN) / CLASSIC_STEP, 1};
    }

    public String encode() {
        DfCrosshairProfile p = copy();
        p.clamp();
        long[] v = p.values();
        // pack into 100 bits (two longs, high first)
        boolean[] bits = new boolean[100];
        int at = 0;
        for (int i = 0; i < FIELDS.length; i++) {
            int n = FIELDS[i][0];
            for (int b = n - 1; b >= 0; b--) bits[at++] = ((v[i] >> b) & 1L) != 0;
        }
        StringBuilder raw = new StringBuilder();
        int check = 0;
        for (int i = 0; i < 20; i++) {
            int x = 0;
            for (int b = 0; b < 5; b++) x = x << 1 | (bits[i * 5 + b] ? 1 : 0);
            raw.append(B32.charAt(x));
            check = (check * 7 + x + 3) % 32;
        }
        raw.append(B32.charAt(check));
        String r = raw.toString();
        return "DF1-" + r.substring(0, 5) + "-" + r.substring(5, 10) + "-" + r.substring(10, 15) + "-" + r.substring(15, 20) + "-" + r.substring(20);
    }

    /** a share code -> profile, or null when it is not a valid code (wrong length, bad character, check failed) */
    public static DfCrosshairProfile decode(String code) {
        if (code == null) return null;
        StringBuilder s = new StringBuilder();
        String t = code.trim().toUpperCase();
        if (t.startsWith("DF1")) t = t.substring(3);
        else return null;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '-' || ch == ' ' || ch == '_') continue;
            if (ch == 'O') ch = '0';
            if (ch == 'I' || ch == 'L') ch = '1';
            if (B32.indexOf(ch) < 0) return null;
            s.append(ch);
        }
        if (s.length() != 21) return null;
        boolean[] bits = new boolean[100];
        int check = 0;
        for (int i = 0; i < 20; i++) {
            int x = B32.indexOf(s.charAt(i));
            check = (check * 7 + x + 3) % 32;
            for (int b = 0; b < 5; b++) bits[i * 5 + b] = ((x >> (4 - b)) & 1) != 0;
        }
        if (B32.indexOf(s.charAt(20)) != check) return null;
        long[] v = new long[FIELDS.length];
        int at = 0;
        for (int i = 0; i < FIELDS.length; i++) {
            long x = 0;
            for (int b = 0; b < FIELDS[i][0]; b++) x = x << 1 | (bits[at++] ? 1 : 0);
            v[i] = x;
        }
        if (v[15] != 1) return null;   // version
        DfCrosshairProfile p = new DfCrosshairProfile();
        p.style = (int) v[0]; p.size = (int) v[1]; p.thick = (int) v[2] + 1; p.gap = (int) v[3]; p.dot = v[4] != 0;
        p.dotSize = (int) v[5]; p.roundDot = v[6] != 0; p.rgb = (int) v[7]; p.opacity = (int) v[8]; p.outline = v[9] != 0;
        p.outlineThick = (int) v[10]; p.outlineRgb = (int) v[11]; p.outlineOpacity = (int) v[12]; p.spread = v[13] != 0;
        p.classicPct = CLASSIC_MIN + (int) v[14] * CLASSIC_STEP;
        if (p.style >= STYLES) return null;
        p.clamp();
        return p;
    }

    // ---- colours ------------------------------------------------------------------------------------------------------
    public static final int[] PRESETS = {0xFFFFFF, 0x3CFF5A, 0xFFE14D, 0x3EE8FF, 0xFF4040, 0xFF5CF0, 0xFF9A2E, 0xD9B45A};
    public static final String[] PRESET_NAMES = {"White", "Green", "Yellow", "Cyan", "Red", "Pink", "Orange", "Gold"};
    public static final int[] OUTLINE_PRESETS = {0x000000, 0x5E6570, 0xFFFFFF};
    public static final String[] OUTLINE_PRESET_NAMES = {"Black", "Grey", "White"};

    public static String hex(int rgb) {
        String h = Integer.toHexString(rgb & 0xFFFFFF).toUpperCase();
        while (h.length() < 6) h = "0" + h;
        return "#" + h;
    }

    /** "#RGB", "RRGGBB", "#rrggbb" -> rgb, or -1 */
    public static int parseHex(String s) {
        if (s == null) return -1;
        String t = s.trim();
        if (t.startsWith("#")) t = t.substring(1);
        if (t.startsWith("0x") || t.startsWith("0X")) t = t.substring(2);
        if (t.length() == 3) t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
        if (t.length() != 6) return -1;
        try {
            return Integer.parseInt(t, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
