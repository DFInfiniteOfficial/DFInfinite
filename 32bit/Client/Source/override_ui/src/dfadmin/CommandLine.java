package dfadmin;

/**
 * Builds the text the chat command manager (jmd, GUID bvd.cXN) parses: `word p1 p2 ...` without the slash,
 * exactly what kxi.rd() hands to amh.d() after stripping the '/' of a typed command.
 *
 * jmd.pA() splits on spaces; a token that starts with " or ' is read by ivk.a (backslash escapes, closing quote
 * ends the token). STRING values that contain a space or a quote are therefore sent double-quoted and escaped
 * (same escaping as ivk.b, which the chat input uses for /say text). A SINGLE_STRING parameter is always last;
 * jmd joins the remaining tokens with single spaces and strips one pair of surrounding double quotes, so it is
 * sent raw. BOOLEAN goes through hnz.mb (true/false); numbers are parsed by the game, so they are sent as typed.
 * Trailing empty optional parameters are omitted; an empty parameter before a filled one gets a neutral value
 * because the parser is positional.
 */
public final class CommandLine {
    private CommandLine() {}

    public static String build(Command c, String[] values) {
        int last = -1;
        for (int i = 0; i < c.params.length; i++) {
            String v = values != null && i < values.length ? values[i] : null;
            if (v != null && v.trim().length() > 0) last = i;
        }
        StringBuilder sb = new StringBuilder(c.word);
        for (int i = 0; i <= last; i++) {
            Param p = c.params[i];
            String v = values[i] == null ? "" : values[i].trim();
            if (v.length() == 0) v = neutral(p);
            sb.append(' ').append(encode(p, v));
        }
        return sb.toString();
    }

    /** Names of required parameters that are still empty (the game would reject the line). */
    public static String missing(Command c, String[] values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.params.length; i++) {
            Param p = c.params[i];
            String v = values != null && i < values.length && values[i] != null ? values[i].trim() : "";
            if (!p.optional && v.length() == 0 && !p.isBoolean()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p.name);
            }
        }
        return sb.toString();
    }

    static String neutral(Param p) {
        if (p.isBoolean()) return "false";
        if (p.isNumeric()) return "0";
        return "\"\"";
    }

    static String encode(Param p, String v) {
        if (Param.SINGLE_STRING.equals(p.type)) return v;
        if (p.isBoolean()) return v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("yes") ? "true" : "false";
        if (p.isNumeric()) return v;
        if (needsQuotes(v)) return quote(v);
        return v;
    }

    static boolean needsQuotes(String v) {
        if (v.length() == 0) return true;
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == ' ' || ch == '"' || ch == '\'' || ch == '\\' || ch < ' ') return true;
        }
        return false;
    }

    /** Same output as ivk.b(v, '"') for the characters that matter: quote and backslash escaped, controls as \n etc. */
    public static String quote(String v) {
        StringBuilder sb = new StringBuilder(v.length() + 2);
        sb.append('"');
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch == '"' || ch == '\\') {
                sb.append('\\').append(ch);
            } else if (ch == '\n') {
                sb.append("\\n");
            } else if (ch == '\r') {
                sb.append("\\r");
            } else if (ch == '\t') {
                sb.append("\\t");
            } else if (ch > 0x7f) {
                String h = Integer.toHexString(ch);
                sb.append("\\u");
                for (int k = h.length(); k < 4; k++) sb.append('0');
                sb.append(h);
            } else {
                sb.append(ch);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
