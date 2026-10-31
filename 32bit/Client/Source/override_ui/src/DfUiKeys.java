// override_ui (action bar step 2, Source/notes/actionbar_roa_comparison.md): key names -> short labels for the slot
// badges. Pure Java (no game classes), so the simulator (Source/tools/ui_sim/UiSim.java) tests it headless.
//
// Input: a binding as the game writes it (lmh.aqY(): "Q", "LEFT_SHIFT+Q", "LEFT_ALT+LEFT_SHIFT+F1", "BUTTON_1",
// "Mouse:BUTTON_3", "Keyboard:F1", "NUMPAD7", ...; names from the game's DirectInput key table ggw/bpw).
// Output: "Q", "S+Q", "AS+F1", "RMB", "M4", "F1", "N7" - modifiers as S (shift), C (ctrl), A (alt), mouse buttons as
// LMB / RMB / MMB / M4..M8. compact() drops the "+" ("SQ") for 32 px slots when the full label does not fit.
public final class DfUiKeys {
    private DfUiKeys() {
    }

    private static final String[][] NAMES = {
        {"BUTTON_0", "LMB"}, {"BUTTON_1", "RMB"}, {"BUTTON_2", "MMB"}, {"BUTTON_3", "M4"}, {"BUTTON_4", "M5"},
        {"BUTTON_5", "M6"}, {"BUTTON_6", "M7"}, {"BUTTON_7", "M8"}, {"AXIS_Z_0", "Whl"}, {"AXIS_X_0", "MsX"}, {"AXIS_Y_0", "MsY"},
        {"CAPITAL", "Caps"}, {"GRAVE", "`"}, {"TAB", "Tab"}, {"SPACE", "Spc"}, {"RETURN", "Ent"}, {"BACK", "Bks"},
        {"ESCAPE", "Esc"}, {"MINUS", "-"}, {"EQUALS", "="}, {"LBRACKET", "["}, {"RBRACKET", "]"}, {"SEMICOLON", ";"},
        {"APOSTROPHE", "'"}, {"COMMA", ","}, {"PERIOD", "."}, {"SLASH", "/"}, {"BACKSLASH", "\\"}, {"OEM_102", "<>"},
        {"MULTIPLY", "N*"}, {"SUBTRACT", "N-"}, {"ADD", "N+"}, {"DECIMAL", "N."}, {"DIVIDE", "N/"}, {"NUMPADENTER", "NEn"},
        {"NUMPADEQUALS", "N="}, {"NUMPADCOMMA", "N,"}, {"INSERT", "Ins"}, {"DELETE", "Del"}, {"HOME", "Hom"}, {"END", "End"},
        {"PRIOR", "PgU"}, {"NEXT", "PgD"}, {"UP", "Up"}, {"DOWN", "Dn"}, {"LEFT", "Lt"}, {"RIGHT", "Rt"},
        {"NUMLOCK", "Num"}, {"SCROLL", "Scr"}, {"PAUSE", "Pau"}, {"SYSRQ", "Prt"}, {"LEFT_WIN", "Win"}, {"RIGHT_WIN", "Win"},
        {"APPS", "App"}, {"LEFT_SHIFT", "Shf"}, {"RIGHT_SHIFT", "Shf"}, {"LEFT_CTRL", "Ctl"}, {"RIGHT_CTRL", "Ctl"},
        {"LEFT_CONTROL", "Ctl"}, {"RIGHT_CONTROL", "Ctl"}, {"LEFT_ALT", "Alt"}, {"RIGHT_ALT", "Alt"}};

    /** one key name (no modifiers, no device prefix) -> short label */
    public static String key(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        if (colon >= 0) name = name.substring(colon + 1);
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i][0].equals(name)) return NAMES[i][1];
        if (name.startsWith("NUMPAD") && name.length() == 7) return "N" + name.charAt(6);
        if (name.length() <= 4) return name;
        return name.substring(0, 4);
    }

    /** a modifier name -> S / C / A, or null if it is not a modifier */
    public static String modifier(String name) {
        if (name.endsWith("SHIFT")) return "S";
        if (name.endsWith("CTRL") || name.endsWith("CONTROL")) return "C";
        if (name.endsWith("ALT")) return "A";
        return null;
    }

    /** a full binding -> label: modifiers (fixed order C, A, S) + "+" + key; "" for null/empty */
    public static String label(String binding) {
        if (binding == null || binding.length() == 0) return "";
        int colon = binding.indexOf(':');
        if (colon >= 0 && binding.indexOf('+') < 0) binding = binding.substring(colon + 1);
        String[] parts = binding.split("\\+");
        String key = parts[parts.length - 1];
        boolean c = false, a = false, s = false;
        for (int i = 0; i < parts.length - 1; i++) {
            String m = modifier(parts[i].substring(parts[i].indexOf(':') + 1));
            if ("C".equals(m)) c = true;
            else if ("A".equals(m)) a = true;
            else if ("S".equals(m)) s = true;
        }
        String mods = (c ? "C" : "") + (a ? "A" : "") + (s ? "S" : "");
        String k = key(key);
        return mods.length() == 0 ? k : mods + "+" + k;
    }

    /** the same label without the "+" (for narrow slots) */
    public static String compact(String label) {
        int p = label.indexOf('+');
        return p < 0 ? label : label.substring(0, p) + label.substring(p + 1);
    }

    /**
     * The badge of slot (col, row) on a bar: its own key if it has one, else the row key - but only on the active set
     * (row keys 1..0 fire the active set). own / rowKey are the game's binding texts ("" = unbound). hlw.badgeText.
     */
    public static String badge(String own, String rowKey, int col, int active) {
        if (own != null && own.length() > 0) return label(own);
        if (col == active && rowKey != null) return label(rowKey);
        return "";
    }
}
