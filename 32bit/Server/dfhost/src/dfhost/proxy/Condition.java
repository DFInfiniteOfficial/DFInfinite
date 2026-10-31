package dfhost.proxy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Presence predicate of a conditional payload field (proxy_wire_fields.csv column {@code present_if}).
 *
 * <p>Grammar accepted (both the raw CSV text and the normalised form of appendix A.4 of
 * proxy_serialization_rules.md):
 * <pre>
 *   present_if := clause ( " and " clause )*            -- all clauses must hold (nested ifs)
 *   clause     := mask | cfrag
 *   mask       := "(" NAME " &amp; " HEX ")" " != 0"      -- bit test on an earlier int field, by name
 *   cfrag      := "if " expr [ "{" ]                    -- raw Ghidra condition, possibly truncated:
 *                 a trailing "&amp;&amp; (cVarN = " (the writer-success test) is dropped and unclosed
 *                 parentheses are closed at end of text
 *   expr       := and ( "||" and )*
 *   and        := cmp ( "&amp;&amp;" cmp )*                     ("and" is a synonym of "&amp;&amp;")
 *   cmp        := bits [ ("=="|"!="|"&lt;"|"&gt;"|"&lt;="|"&gt;=") bits ]   (bare operand: true when != 0)
 *   bits       := prim ( "&amp;" prim )*
 *   prim       := "(" expr ")" | NUMBER | CHAR | NAME | DEREF
 *   DEREF      := "*(" CTYPE " *)(in_ECX + " OFF ")"   -- struct slot of an earlier field (struct_off)
 *   NUMBER     := decimal | 0xHEX ;  CHAR := '\0' | '\x01' | 'c'  (C char literal, value = code)
 * </pre>
 * A NAME resolves to the latest earlier payload field of that name, a DEREF to the earlier payload
 * field whose struct_off equals OFF (CTYPE char = 1-byte field, short = 2, int = 4). Field values
 * are integers: boolean 0/1, byte/short/char/int/long as is.
 */
public final class Condition {

    /** Resolves names / struct offsets to payload field indices of the same class. */
    public interface Resolver {
        int byName(String name);
        int byOffset(int structOffset, String ctype);
    }

    /** Supplies the integer value of a payload field. */
    public interface Values {
        long value(int fieldIndex);
    }

    /** Supplies field names for rendering. */
    public interface Names {
        String name(int fieldIndex);
    }

    static final int CONST = 0, REF = 1, BITAND = 2, EQ = 3, NE = 4, LT = 5, GT = 6, LE = 7, GE = 8,
            LAND = 9, LOR = 10;
    private static final String[] OPS = {"", "", "&", "==", "!=", "<", ">", "<=", ">=", "&&", "||"};

    static final class Node {
        final int op;
        final long value; // CONST: constant, REF: field index
        final Node l, r;

        Node(int op, long value, Node l, Node r) {
            this.op = op;
            this.value = value;
            this.l = l;
            this.r = r;
        }

        long eval(Values v) {
            switch (op) {
                case CONST: return value;
                case REF: return v.value((int) value);
                case BITAND: return l.eval(v) & r.eval(v);
                case EQ: return l.eval(v) == r.eval(v) ? 1 : 0;
                case NE: return l.eval(v) != r.eval(v) ? 1 : 0;
                case LT: return l.eval(v) < r.eval(v) ? 1 : 0;
                case GT: return l.eval(v) > r.eval(v) ? 1 : 0;
                case LE: return l.eval(v) <= r.eval(v) ? 1 : 0;
                case GE: return l.eval(v) >= r.eval(v) ? 1 : 0;
                case LAND: return (l.eval(v) != 0 && r.eval(v) != 0) ? 1 : 0;
                case LOR: return (l.eval(v) != 0 || r.eval(v) != 0) ? 1 : 0;
                default: throw new IllegalStateException("op " + op);
            }
        }

        void refs(Set<Integer> out) {
            if (op == REF) out.add(Integer.valueOf((int) value));
            if (l != null) l.refs(out);
            if (r != null) r.refs(out);
        }

        String render(Names n) {
            if (op == CONST) return value >= 16 ? "0x" + Long.toHexString(value) : Long.toString(value);
            if (op == REF) return n == null ? "#" + value : n.name((int) value);
            String a = l.render(n), b = r.render(n);
            if (l.op >= BITAND) a = "(" + a + ")";
            if (r.op >= BITAND) b = "(" + b + ")";
            return a + " " + OPS[op] + " " + b;
        }
    }

    private final Node root;
    private final String source;

    private Condition(Node root, String source) {
        this.root = root;
        this.source = source;
    }

    /** True when the field is on the wire. */
    public boolean test(Values v) {
        return root.eval(v) != 0;
    }

    /** Payload field indices this predicate reads. */
    public void refs(Set<Integer> out) {
        root.refs(out);
    }

    public String render(Names n) {
        return root.render(n);
    }

    public String source() {
        return source;
    }

    // ------------------------------------------------------------------ parsing

    private static final Pattern DEREF = Pattern.compile(
            "\\*\\(\\s*(char|uchar|byte|undefined1|bool|short|ushort|undefined2|int|uint|undefined4)\\s*\\*\\s*\\)"
                    + "\\s*\\(\\s*(\\w+)\\s*\\+\\s*(0x[0-9a-fA-F]+|\\d+)\\s*\\)");
    private static final Pattern TRUNC_TAIL = Pattern.compile("&&\\s*\\(\\s*\\w+\\s*=\\s*$");
    private static final Pattern CLAUSE_SPLIT = Pattern.compile("\\s+and\\s+(?=if\\b|\\()");

    /** Parses the raw CSV present_if text. Returns null for an empty text. */
    public static Condition parseCsv(String text, Resolver res) {
        if (text == null || text.trim().length() == 0) return null;
        String[] clauses = CLAUSE_SPLIT.split(text.trim());
        Node acc = null;
        for (String c : clauses) {
            Node n = parseClause(c, res);
            acc = acc == null ? n : new Node(LAND, 0, acc, n);
        }
        return new Condition(acc, text);
    }

    /** Parses the normalised form used by appendix A.4 (names only, "and" between clauses). */
    public static Condition parseNormalised(String text, Resolver res) {
        return new Condition(new Parser(tokenize(text.trim()), res, text).parseAll(), text);
    }

    private static Node parseClause(String clause, Resolver res) {
        String s = clause.trim();
        if (s.startsWith("if ") || s.startsWith("if(")) s = s.substring(2).trim();
        if (s.endsWith("{")) s = s.substring(0, s.length() - 1).trim();
        // derefs first, so the truncation pattern and the tokenizer never see their parentheses
        Matcher m = DEREF.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            if (!"in_ECX".equals(m.group(2)))
                throw new IllegalArgumentException("deref of " + m.group(2) + " (only in_ECX supported): " + clause);
            m.appendReplacement(sb, "#" + m.group(3) + "#" + m.group(1) + "#");
        }
        m.appendTail(sb);
        s = TRUNC_TAIL.matcher(sb.toString().trim()).replaceAll("").trim();
        return new Parser(tokenize(s), res, clause).parseAll();
    }

    private static final class Tok {
        final char t; // '(' ')' 'o' (operator) 'n' (number) 'i' (ident) 'd' (deref)
        final String s;
        final long v;

        Tok(char t, String s, long v) {
            this.t = t;
            this.s = s;
            this.v = v;
        }
    }

    private static List<Tok> tokenize(String s) {
        List<Tok> out = new ArrayList<Tok>();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) { i++; continue; }
            if (c == '(' || c == ')') { out.add(new Tok(c, String.valueOf(c), 0)); i++; continue; }
            if (c == '#') {
                int a = s.indexOf('#', i + 1), b = s.indexOf('#', a + 1);
                String off = s.substring(i + 1, a);
                long v = off.startsWith("0x") ? Long.parseLong(off.substring(2), 16) : Long.parseLong(off);
                out.add(new Tok('d', s.substring(a + 1, b), v));
                i = b + 1;
                continue;
            }
            String two = i + 1 < n ? s.substring(i, i + 2) : "";
            if (two.equals("&&") || two.equals("||") || two.equals("==") || two.equals("!=")
                    || two.equals("<=") || two.equals(">=")) {
                out.add(new Tok('o', two, 0));
                i += 2;
                continue;
            }
            if (c == '&' || c == '<' || c == '>') { out.add(new Tok('o', String.valueOf(c), 0)); i++; continue; }
            if (c == '\'') {
                int end = s.indexOf('\'', i + 1);
                while (end > 0 && s.charAt(end - 1) == '\\' && end - 2 > i && s.charAt(end - 2) != '\\')
                    end = s.indexOf('\'', end + 1);
                if (end < 0) throw new IllegalArgumentException("unterminated char literal: " + s);
                out.add(new Tok('n', s.substring(i, end + 1), charLiteral(s.substring(i + 1, end))));
                i = end + 1;
                continue;
            }
            if (Character.isDigit(c) || (c == '-' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)))) j++;
                String num = s.substring(i, j);
                long v;
                String body = num.startsWith("-") ? num.substring(1) : num;
                String bodyNoSuffix = body.replaceAll("[uUlL]+$", "");
                if (bodyNoSuffix.startsWith("0x") || bodyNoSuffix.startsWith("0X"))
                    v = Long.parseLong(bodyNoSuffix.substring(2), 16);
                else v = Long.parseLong(bodyNoSuffix);
                out.add(new Tok('n', num, num.startsWith("-") ? -v : v));
                i = j;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                String id = s.substring(i, j);
                if (id.equals("and")) out.add(new Tok('o', "&&", 0));
                else if (id.equals("or")) out.add(new Tok('o', "||", 0));
                else out.add(new Tok('i', id, 0));
                i = j;
                continue;
            }
            throw new IllegalArgumentException("unexpected '" + c + "' in condition: " + s);
        }
        return out;
    }

    private static long charLiteral(String body) {
        if (body.length() == 1) return body.charAt(0);
        if (body.startsWith("\\x")) return Long.parseLong(body.substring(2), 16);
        if (body.equals("\\0")) return 0;
        if (body.equals("\\n")) return '\n';
        if (body.equals("\\t")) return '\t';
        if (body.equals("\\r")) return '\r';
        if (body.equals("\\\\")) return '\\';
        if (body.equals("\\'")) return '\'';
        if (body.startsWith("\\") && body.length() > 1 && Character.isDigit(body.charAt(1)))
            return Long.parseLong(body.substring(1), 8);
        throw new IllegalArgumentException("char literal '" + body + "'");
    }

    private static final class Parser {
        private final List<Tok> toks;
        private final Resolver res;
        private final String src;
        private int p;

        Parser(List<Tok> toks, Resolver res, String src) {
            this.toks = toks;
            this.res = res;
            this.src = src;
        }

        Node parseAll() {
            Node n = or();
            // stray ')' left over from a truncated fragment are tolerated
            while (p < toks.size() && toks.get(p).t == ')') p++;
            if (p != toks.size()) throw err("trailing tokens");
            return n;
        }

        private IllegalArgumentException err(String m) {
            return new IllegalArgumentException(m + " at token " + p + " in: " + src);
        }

        private boolean isOp(String o) {
            return p < toks.size() && toks.get(p).t == 'o' && toks.get(p).s.equals(o);
        }

        Node or() {
            Node n = and();
            while (isOp("||")) { p++; n = new Node(LOR, 0, n, and()); }
            return n;
        }

        Node and() {
            Node n = cmp();
            while (isOp("&&")) { p++; n = new Node(LAND, 0, n, cmp()); }
            return n;
        }

        Node cmp() {
            Node n = bits();
            int op = -1;
            if (isOp("==")) op = EQ;
            else if (isOp("!=")) op = NE;
            else if (isOp("<=")) op = LE;
            else if (isOp(">=")) op = GE;
            else if (isOp("<")) op = LT;
            else if (isOp(">")) op = GT;
            if (op < 0) return n; // a bare operand is true when non-zero (eval of &&, || and test use != 0)
            p++;
            return new Node(op, 0, n, bits());
        }

        Node bits() {
            Node n = prim();
            while (isOp("&")) { p++; n = new Node(BITAND, 0, n, prim()); }
            return n;
        }

        Node prim() {
            if (p >= toks.size()) throw err("unexpected end");
            Tok t = toks.get(p++);
            switch (t.t) {
                case '(': {
                    Node n = or();
                    if (p < toks.size() && toks.get(p).t == ')') p++;
                    else if (p < toks.size()) throw err("expected ')'");
                    // else: end of a truncated fragment, close implicitly
                    return n;
                }
                case 'n': return new Node(CONST, t.v, null, null);
                case 'i': return new Node(REF, res.byName(t.s), null, null);
                case 'd': return new Node(REF, res.byOffset((int) t.v, t.s), null, null);
                default: throw err("unexpected '" + t.s + "'");
            }
        }
    }
}
