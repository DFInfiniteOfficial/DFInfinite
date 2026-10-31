package dfhost.proxy;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The proxy catalog: proxy id <-> Java class, header GUID fields and payload fields in wire order.
 *
 * <p>Sources (both in Source/catalog):
 * <ul>
 * <li>{@code proxy_wire_fields.csv} - one row per payload field, in wire order (header GUIDs
 *     excluded, appendix A.3 bindings already re-inserted), with wire kind, null-permitted flag,
 *     struct offset and the presence predicate.</li>
 * <li>{@code proxy_table.csv} - one row per proxy class (1,716) with all bound fields; used for the
 *     class list (5 classes have no payload fields) and for the header GUID names.</li>
 * </ul>
 * Header GUID count k is derived: k = position, in the proxy_table binding list, of the first
 * payload field (all bindings when there is no payload). This reproduces appendix A.1/A.2 of
 * proxy_serialization_rules.md for all 1,716 classes ({@link #verifyHeaderCounts} checks it).
 */
public final class ProxyTable {

    public static final int GUID_PROXY_ID = 240;
    public static final String DEFAULT_CATALOG_DIR = dfhost.Home.path("Source/catalog");

    // field kinds
    public static final int K_BOOL = 1, K_BYTE = 2, K_SHORT = 3, K_CHAR = 4, K_INT = 5, K_FLOAT = 6,
            K_LONG = 7, K_DOUBLE = 8, K_STRING = 9, K_OBJECT = 10, K_ABOOL = 11, K_ABYTE = 12,
            K_AINT = 13, K_AFLOAT = 14, K_ALONG = 15, K_ADOUBLE = 16, K_ASTRING = 17, K_AOBJECT = 18,
            K_ASHORT = 19, K_ACHAR = 20;

    /** One bound field (header GUID or payload field). */
    public static final class WireField {
        public final ProxyClass owner;
        public final int index;          // payload index (wire order); header: 0..k-1
        public final boolean header;
        public final String name;
        public final String sig;         // JNI signature, '*' marker stripped
        public final String wireKind;    // CSV wire_kind (header: "guid8")
        public final boolean nullable;   // null permitted on send (strings, objects, arrays)
        public final int structOff;      // -1 if unknown
        public final String presentIfText;
        public final int kind;
        Condition presentIf;
        Field field;                     // null if unresolved
        Class<?> componentType;          // arrays
        String error;

        WireField(ProxyClass owner, int index, boolean header, String name, String sig, String wireKind,
                  boolean nullable, int structOff, String presentIf) {
            this.owner = owner;
            this.index = index;
            this.header = header;
            this.name = name;
            this.sig = sig;
            this.wireKind = wireKind;
            this.nullable = nullable;
            this.structOff = structOff;
            this.presentIfText = presentIf;
            this.kind = kindOf(sig);
        }

        public Condition presentIf() { return presentIf; }
        public Field field() { return field; }
        public String error() { return error; }
        public Class<?> componentType() { return componentType; }

        public String toString() {
            return owner.className + "." + name + ":" + sig;
        }
    }

    /** One proxy class. */
    public static final class ProxyClass {
        public final int id;
        public final String className;       // as in the CSV (obfuscated, or dotted package name)
        public final int javaMessageId;      // proxy_table java_message_id, -1 if empty
        Class<?> cls;
        WireField[] header = new WireField[0];
        WireField[] payload = new WireField[0];
        Constructor<?> ctor;
        String instantiation = "unresolved"; // ctor | unsafe | abstract | interface | no-class | error
        final List<String> problems = new ArrayList<String>();
        boolean hasConditions;

        ProxyClass(int id, String className, int javaMessageId) {
            this.id = id;
            this.className = className;
            this.javaMessageId = javaMessageId;
        }

        public Class<?> javaClass() { return cls; }
        public int headerCount() { return header.length; }
        public WireField[] header() { return header; }
        public WireField[] payload() { return payload; }
        public boolean hasConditions() { return hasConditions; }
        public String instantiation() { return instantiation; }
        public List<String> problems() { return problems; }

        /** True when every field resolved and the class can be instantiated. */
        public boolean usable() {
            return problems.isEmpty() && cls != null
                    && ("ctor".equals(instantiation) || "unsafe".equals(instantiation));
        }

        /** New instance via the no-arg constructor (restores the Java message id through super(id)). */
        public Object newInstance() throws ProxyCodecException {
            try {
                if (ctor != null) return ctor.newInstance();
                if ("unsafe".equals(instantiation)) return Unsafe.allocate(cls);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw new ProxyCodecException("constructor of " + className + " (" + id + ") threw "
                        + e.getCause(), e.getCause());
            } catch (ProxyCodecException e) {
                throw e;
            } catch (Throwable t) {
                throw new ProxyCodecException("cannot instantiate " + className + " (" + id + "): " + t, t);
            }
            throw new ProxyCodecException("cannot instantiate " + className + " (" + id + "): " + instantiation
                    + (problems.isEmpty() ? "" : " " + problems));
        }

        public String toString() {
            return id + " " + className;
        }
    }

    private final ProxyClass[] byId = new ProxyClass[0x800];
    private final Map<Class<?>, ProxyClass> byClass = new HashMap<Class<?>, ProxyClass>();
    private final Map<String, ProxyClass> byName = new HashMap<String, ProxyClass>();
    private final List<ProxyClass> all = new ArrayList<ProxyClass>();
    private final List<String> problems = new ArrayList<String>();
    private ProxyClass guid;
    private WireField guidValue;

    private ProxyTable() {
    }

    public static ProxyTable loadDefault() throws IOException {
        String dir = System.getProperty("dfhost.proxy.catalogDir", DEFAULT_CATALOG_DIR);
        return load(dir + "/proxy_wire_fields.csv", dir + "/proxy_table.csv", null);
    }

    /**
     * @param loader class loader for the game classes (null = this class's loader)
     */
    public static ProxyTable load(String wireCsv, String proxyTableCsv, ClassLoader loader) throws IOException {
        if (loader == null) loader = ProxyTable.class.getClassLoader();
        ProxyTable t = new ProxyTable();
        // 1. class list + all bindings
        Map<Integer, List<String[]>> bindings = new HashMap<Integer, List<String[]>>();
        List<String[]> rows = Csv.read(proxyTableCsv);
        String[] h = rows.get(0);
        int cId = col(h, "proxy_id"), cClass = col(h, "class"), cMsg = col(h, "java_message_id"),
                cFields = col(h, "fields");
        for (int i = 1; i < rows.size(); i++) {
            String[] r = rows.get(i);
            int id = Integer.parseInt(r[cId].trim());
            String m = r[cMsg].trim();
            ProxyClass pc = new ProxyClass(id, r[cClass].trim(), m.length() == 0 ? -1 : Integer.parseInt(m));
            if (id < 0 || id >= 0x800) throw new IOException("proxy id out of range: " + id);
            t.byId[id] = pc;
            t.all.add(pc);
            t.byName.put(pc.className, pc);
            bindings.put(Integer.valueOf(id), parseBindings(r[cFields]));
        }
        // 2. payload fields in wire order
        Map<Integer, List<String[]>> wire = new LinkedHashMap<Integer, List<String[]>>();
        rows = Csv.read(wireCsv);
        h = rows.get(0);
        int wId = col(h, "proxy_id"), wIdx = col(h, "index"), wField = col(h, "field"), wSig = col(h, "sig"),
                wKind = col(h, "wire_kind"), wNull = col(h, "nullable"), wOff = col(h, "struct_off"),
                wIf = col(h, "present_if");
        for (int i = 1; i < rows.size(); i++) {
            String[] r = rows.get(i);
            Integer id = Integer.valueOf(r[wId].trim());
            List<String[]> l = wire.get(id);
            if (l == null) wire.put(id, l = new ArrayList<String[]>());
            l.add(new String[]{r[wIdx], r[wField], r[wSig], r[wKind], r[wNull], r[wOff], r[wIf]});
        }
        for (ProxyClass pc : t.all) {
            List<String[]> b = bindings.get(Integer.valueOf(pc.id));
            List<String[]> w = wire.get(Integer.valueOf(pc.id));
            int k;
            if (w == null || w.isEmpty()) k = b.size();
            else {
                k = -1;
                for (int j = 0; j < b.size(); j++)
                    if (b.get(j)[0].equals(w.get(0)[1].trim())) { k = j; break; }
                if (k < 0) {
                    pc.problems.add("first payload field " + w.get(0)[1] + " not in proxy_table bindings");
                    k = 0;
                }
            }
            if (k > 2) pc.problems.add("derived header GUID count " + k + " > 2");
            pc.header = new WireField[k];
            for (int j = 0; j < k; j++) {
                pc.header[j] = new WireField(pc, j, true, b.get(j)[0], b.get(j)[1], "guid8", false, -1, "");
                if (!"Lspenefett/util/SFGUID;".equals(pc.header[j].sig))
                    pc.problems.add("header field " + pc.header[j].name + " is not an SFGUID: " + pc.header[j].sig);
            }
            int n = w == null ? 0 : w.size();
            pc.payload = new WireField[n];
            for (int j = 0; j < n; j++) {
                String[] r = w.get(j);
                if (Integer.parseInt(r[0].trim()) != j) pc.problems.add("wire index gap at " + j);
                String sig = r[2].trim();
                if (sig.endsWith("*")) sig = sig.substring(0, sig.length() - 1);
                String off = r[5].trim();
                pc.payload[j] = new WireField(pc, j, false, r[1].trim(), sig, r[3].trim(),
                        "1".equals(r[4].trim()), off.length() == 0 ? -1 : Integer.decode(off), r[6]);
                if (!kindMatches(pc.payload[j].kind, pc.payload[j].wireKind))
                    pc.problems.add("wire_kind " + pc.payload[j].wireKind + " does not fit sig " + sig + " of "
                            + pc.payload[j].name);
            }
        }
        for (Integer id : wire.keySet())
            if (id.intValue() >= 0x800 || t.byId[id.intValue()] == null)
                t.problems.add("wire CSV id " + id + " not in proxy_table.csv");
        // 3. conditions
        for (ProxyClass pc : t.all) {
            for (int j = 0; j < pc.payload.length; j++) {
                WireField f = pc.payload[j];
                if (f.presentIfText == null || f.presentIfText.trim().length() == 0) continue;
                pc.hasConditions = true;
                try {
                    f.presentIf = Condition.parseCsv(f.presentIfText, resolver(pc, j));
                } catch (RuntimeException e) {
                    pc.problems.add("present_if of " + f.name + ": " + e.getMessage());
                }
            }
        }
        // 4. Java classes, fields, constructors
        for (ProxyClass pc : t.all) t.resolveJava(pc, loader);
        t.guid = t.byId[GUID_PROXY_ID];
        if (t.guid == null || t.guid.payload.length != 1 || t.guid.payload[0].kind != K_LONG)
            throw new IOException("proxy 240 must be SFGUID with one long field");
        t.guidValue = t.guid.payload[0];
        for (ProxyClass pc : t.all)
            if (!pc.problems.isEmpty()) t.problems.add(pc + ": " + pc.problems);
        return t;
    }

    /** Resolver over the payload fields before index {@code before} of a class. */
    static Condition.Resolver resolver(final ProxyClass pc, final int before) {
        return new Condition.Resolver() {
            public int byName(String name) {
                for (int i = before - 1; i >= 0; i--) if (pc.payload[i].name.equals(name)) return i;
                throw new IllegalArgumentException("no earlier field named " + name);
            }

            public int byOffset(int off, String ctype) {
                for (int i = before - 1; i >= 0; i--) {
                    WireField f = pc.payload[i];
                    if (f.structOff == off) {
                        int w = ctype.indexOf("char") >= 0 || ctype.equals("byte") || ctype.equals("bool")
                                || ctype.endsWith("1") ? 1 : ctype.indexOf("short") >= 0 || ctype.endsWith("2") ? 2 : 4;
                        int fw = f.kind == K_BOOL || f.kind == K_BYTE ? 1 : f.kind == K_SHORT || f.kind == K_CHAR ? 2
                                : f.kind == K_INT ? 4 : -1;
                        if (w != fw)
                            throw new IllegalArgumentException("deref " + ctype + " at 0x" + Integer.toHexString(off)
                                    + " hits field " + f.name + ":" + f.sig);
                        return i;
                    }
                }
                throw new IllegalArgumentException("no earlier field at struct offset 0x" + Integer.toHexString(off));
            }
        };
    }

    private void resolveJava(ProxyClass pc, ClassLoader loader) {
        String jn = pc.className.replace('/', '.');
        try {
            pc.cls = Class.forName(jn, false, loader);
        } catch (Throwable e) {
            pc.instantiation = "no-class";
            pc.problems.add("class not found: " + e);
            return;
        }
        byClass.put(pc.cls, pc);
        for (WireField f : pc.header) bindField(pc, f, loader);
        for (WireField f : pc.payload) bindField(pc, f, loader);
        int mod = pc.cls.getModifiers();
        if (pc.cls.isInterface()) pc.instantiation = "interface";
        else if (Modifier.isAbstract(mod)) pc.instantiation = "abstract";
        else {
            try {
                Constructor<?> c = pc.cls.getDeclaredConstructor();
                c.setAccessible(true);
                pc.ctor = c;
                pc.instantiation = "ctor";
            } catch (NoSuchMethodException e) {
                pc.instantiation = Unsafe.available() ? "unsafe" : "error";
            } catch (Throwable e) {
                pc.instantiation = "error";
                pc.problems.add("constructor lookup: " + e);
            }
        }
    }

    private void bindField(ProxyClass pc, WireField f, ClassLoader loader) {
        Field found = null;
        try {
            for (Class<?> c = pc.cls; c != null && found == null; c = c.getSuperclass()) {
                for (Field x : c.getDeclaredFields()) {
                    if (Modifier.isStatic(x.getModifiers())) continue;
                    if (x.getName().equals(f.name) && descriptor(x.getType()).equals(f.sig)) { found = x; break; }
                }
            }
        } catch (Throwable e) {
            f.error = "field lookup failed: " + e;
            pc.problems.add(f.error);
            return;
        }
        if (found == null) {
            f.error = "no instance field " + f.name + ":" + f.sig + " in " + pc.className + " or its superclasses";
            pc.problems.add(f.error);
            return;
        }
        try {
            found.setAccessible(true);
        } catch (Throwable e) {
            f.error = "setAccessible: " + e;
            pc.problems.add(f.error);
            return;
        }
        f.field = found;
        if (found.getType().isArray()) f.componentType = found.getType().getComponentType();
        if (f.kind == 0) {
            f.error = "unsupported signature " + f.sig;
            pc.problems.add(f.error);
        }
    }

    // ------------------------------------------------------------------ lookups

    public ProxyClass byId(int id) {
        return id >= 0 && id < byId.length ? byId[id] : null;
    }

    /** Exact runtime class -> proxy (the native map is keyed by the class's own &lt;init&gt;()V). */
    public ProxyClass byClass(Class<?> c) {
        return byClass.get(c);
    }

    public ProxyClass byName(String className) {
        return byName.get(className);
    }

    public int idOf(Class<?> c) {
        ProxyClass pc = byClass.get(c);
        return pc == null ? -1 : pc.id;
    }

    public List<ProxyClass> all() {
        return Collections.unmodifiableList(all);
    }

    /** Load problems (class missing, field unresolved, unparsable present_if ...), one line per class. */
    public List<String> problems() {
        return Collections.unmodifiableList(problems);
    }

    public ProxyClass guidClass() {
        return guid;
    }

    /** New SFGUID instance holding {@code value}. */
    public Object newGuid(long value) throws ProxyCodecException {
        Object g = guid.newInstance();
        try {
            guidValue.field.setLong(g, value);
        } catch (IllegalAccessException e) {
            throw new ProxyCodecException("cannot set SFGUID.GUID", e);
        }
        return g;
    }

    /** u64 value of an SFGUID (0 for null). */
    public long guidValue(Object g) throws ProxyCodecException {
        if (g == null) return 0;
        try {
            return guidValue.field.getLong(g);
        } catch (Exception e) {
            throw new ProxyCodecException("not an SFGUID: " + g.getClass().getName(), e);
        }
    }

    /**
     * Cross-checks the derived header GUID counts against appendix A.1/A.2 of
     * proxy_serialization_rules.md. Returns the number of mismatches; details go to {@code out}.
     */
    public int verifyHeaderCounts(String rulesNote, List<String> out) throws IOException {
        String text = readAll(rulesNote);
        Collection<Integer> a1 = ranges(section(text, "### A.1"));
        Collection<Integer> a2 = ranges(section(text, "### A.2"));
        int bad = 0;
        for (ProxyClass pc : all) {
            int expect = a1.contains(Integer.valueOf(pc.id)) ? 1 : a2.contains(Integer.valueOf(pc.id)) ? 0 : 2;
            if (expect != pc.header.length) {
                bad++;
                out.add(pc + ": derived k=" + pc.header.length + ", appendix k=" + expect);
            }
        }
        return bad;
    }

    static String section(String text, String head) {
        int a = text.indexOf(head);
        if (a < 0) return "";
        int b = text.indexOf("\n\n", a);
        int c = text.indexOf("\n\n", b + 2);
        return text.substring(b + 2, c < 0 ? text.length() : c);
    }

    static Collection<Integer> ranges(String s) {
        TreeSet<Integer> out = new TreeSet<Integer>();
        for (String p : s.split(",")) {
            p = p.trim();
            if (p.length() == 0) continue;
            int d = p.indexOf('-');
            if (d > 0) {
                int a = Integer.parseInt(p.substring(0, d).trim()), b = Integer.parseInt(p.substring(d + 1).trim());
                for (int i = a; i <= b; i++) out.add(Integer.valueOf(i));
            } else out.add(Integer.valueOf(Integer.parseInt(p)));
        }
        return out;
    }

    static String readAll(String path) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(path)), "UTF-8"));
        try {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            return sb.toString().replace("\r\n", "\n");
        } finally {
            r.close();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static int col(String[] header, String name) throws IOException {
        for (int i = 0; i < header.length; i++) if (header[i].trim().equals(name)) return i;
        throw new IOException("missing CSV column " + name);
    }

    /** "gO:Lspenefett/util/SFGUID;;jse:Z;kss:I*;..." -> [name, sig] pairs (sig without '*'). */
    static List<String[]> parseBindings(String s) {
        List<String[]> out = new ArrayList<String[]>();
        int i = 0, n = s.length();
        while (i < n) {
            int c = s.indexOf(':', i);
            if (c < 0) break;
            String name = s.substring(i, c);
            int j = c + 1;
            while (j < n && s.charAt(j) == '[') j++;
            if (j < n && s.charAt(j) == 'L') j = s.indexOf(';', j) + 1;
            else j++;
            String sig = s.substring(c + 1, j);
            if (j < n && s.charAt(j) == '*') j++;
            out.add(new String[]{name, sig});
            if (j < n && s.charAt(j) == ';') j++;
            i = j;
        }
        return out;
    }

    static int kindOf(String sig) {
        if (sig.length() == 1) {
            switch (sig.charAt(0)) {
                case 'Z': return K_BOOL;
                case 'B': return K_BYTE;
                case 'S': return K_SHORT;
                case 'C': return K_CHAR;
                case 'I': return K_INT;
                case 'F': return K_FLOAT;
                case 'J': return K_LONG;
                case 'D': return K_DOUBLE;
                default: return 0;
            }
        }
        if (sig.equals("Ljava/lang/String;")) return K_STRING;
        if (sig.startsWith("L")) return K_OBJECT;
        if (sig.startsWith("[[")) return 0;
        if (sig.equals("[Z")) return K_ABOOL;
        if (sig.equals("[B")) return K_ABYTE;
        if (sig.equals("[S")) return K_ASHORT;
        if (sig.equals("[C")) return K_ACHAR;
        if (sig.equals("[I")) return K_AINT;
        if (sig.equals("[F")) return K_AFLOAT;
        if (sig.equals("[J")) return K_ALONG;
        if (sig.equals("[D")) return K_ADOUBLE;
        if (sig.equals("[Ljava/lang/String;")) return K_ASTRING;
        if (sig.startsWith("[L")) return K_AOBJECT;
        return 0;
    }

    private static boolean kindMatches(int kind, String wk) {
        switch (kind) {
            case K_BOOL: case K_BYTE: return wk.equals("b1");
            case K_SHORT: case K_CHAR: return wk.equals("b2");
            case K_INT: case K_FLOAT: return wk.equals("b4");
            case K_LONG: case K_DOUBLE: return wk.equals("b8");
            case K_STRING: return wk.equals("str");
            case K_OBJECT: return wk.equals("object");
            case K_ABOOL: return wk.equals("a_bool");
            case K_ABYTE: return wk.equals("a_1");
            case K_AINT: case K_AFLOAT: return wk.equals("a_4");
            case K_ALONG: case K_ADOUBLE: return wk.equals("a_8");
            case K_ASTRING: return wk.equals("a_str");
            case K_AOBJECT: return wk.equals("a_obj");
            default: return false;
        }
    }

    static String descriptor(Class<?> c) {
        if (c.isArray()) return "[" + descriptor(c.getComponentType());
        if (c == boolean.class) return "Z";
        if (c == byte.class) return "B";
        if (c == short.class) return "S";
        if (c == char.class) return "C";
        if (c == int.class) return "I";
        if (c == float.class) return "F";
        if (c == long.class) return "J";
        if (c == double.class) return "D";
        if (c == void.class) return "V";
        return "L" + c.getName().replace('.', '/') + ";";
    }

    /** sun.misc.Unsafe.allocateInstance, reached by reflection (fallback for classes with no no-arg ctor). */
    static final class Unsafe {
        private static Object theUnsafe;
        private static Method allocate;

        static {
            try {
                Class<?> u = Class.forName("sun.misc.Unsafe");
                Field f = u.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                theUnsafe = f.get(null);
                allocate = u.getMethod("allocateInstance", Class.class);
            } catch (Throwable t) {
                theUnsafe = null;
            }
        }

        static boolean available() {
            return theUnsafe != null;
        }

        static Object allocate(Class<?> c) throws Exception {
            return allocate.invoke(theUnsafe, c);
        }
    }

    /** Minimal RFC-4180 CSV reader (quoted fields may contain commas, quotes and newlines). */
    static final class Csv {
        static List<String[]> read(String path) throws IOException {
            String s = readAll(path);
            List<String[]> rows = new ArrayList<String[]>();
            List<String> row = new ArrayList<String>();
            StringBuilder cur = new StringBuilder();
            boolean q = false;
            int i = 0, n = s.length();
            if (n > 0 && s.charAt(0) == '\uFEFF') i = 1;
            for (; i < n; i++) {
                char c = s.charAt(i);
                if (q) {
                    if (c == '"') {
                        if (i + 1 < n && s.charAt(i + 1) == '"') { cur.append('"'); i++; }
                        else q = false;
                    } else cur.append(c);
                } else if (c == '"') q = true;
                else if (c == ',') { row.add(cur.toString()); cur.setLength(0); }
                else if (c == '\n') {
                    row.add(cur.toString());
                    cur.setLength(0);
                    rows.add(row.toArray(new String[row.size()]));
                    row.clear();
                } else cur.append(c);
            }
            if (cur.length() > 0 || !row.isEmpty()) {
                row.add(cur.toString());
                rows.add(row.toArray(new String[row.size()]));
            }
            return rows;
        }
    }
}
