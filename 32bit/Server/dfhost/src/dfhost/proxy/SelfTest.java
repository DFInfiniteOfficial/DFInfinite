package dfhost.proxy;

import dfhost.proxy.ProxyTable.ProxyClass;
import dfhost.proxy.ProxyTable.WireField;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Self-test of the proxy codec.
 *
 * <pre>
 * java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.proxy.SelfTest [catalogDir] [rulesNote]
 * </pre>
 */
public final class SelfTest {

    private static ProxyTable table;
    private static ProxyCodec codec;
    private static int pass, fail;
    private static final List<String> failures = new ArrayList<String>();

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ProxyTable.DEFAULT_CATALOG_DIR;
        String note = args.length > 1 ? args[1] : dfhost.Home.path("Source/notes/proxy_serialization_rules.md");
        long t0 = System.nanoTime();
        table = ProxyTable.load(dir + "/proxy_wire_fields.csv", dir + "/proxy_table.csv", null);
        long t1 = System.nanoTime();
        codec = new ProxyCodec(table);
        int fields = 0, conds = 0;
        for (ProxyClass pc : table.all()) {
            fields += pc.payload.length;
            for (WireField f : pc.payload) if (f.presentIf != null) conds++;
        }
        System.out.printf("loaded %d proxy classes, %d payload fields, %d conditional fields in %.0f ms%n",
                table.all().size(), fields, conds, (t1 - t0) / 1e6);
        System.out.println("load problems: " + table.problems().size());
        for (String p : table.problems()) System.out.println("  " + p);
        Map<String, List<String>> inst = new LinkedHashMap<String, List<String>>();
        for (ProxyClass pc : table.all()) {
            List<String> l = inst.get(pc.instantiation);
            if (l == null) inst.put(pc.instantiation, l = new ArrayList<String>());
            l.add(pc.id + " " + pc.className);
        }
        for (Map.Entry<String, List<String>> e : inst.entrySet())
            System.out.println("instantiation " + e.getKey() + ": " + e.getValue().size()
                    + (e.getValue().size() <= 20 ? " " + e.getValue() : ""));

        section("header GUID counts vs appendix A.1/A.2");
        List<String> hc = new ArrayList<String>();
        int bad = table.verifyHeaderCounts(note, hc);
        check("derived k matches appendix for all " + table.all().size() + " classes", bad == 0, hc.toString());

        section("present_if (CSV) vs appendix A.4 (semantic, random assignments)");
        crossCheckConditions(note);
        checkConditionalTestedFields();

        section("known-answer byte layouts");
        knownAnswers();

        section("representative round trips (200 random instances each)");
        int[] rep = {66, 234, 68, 61, 196, 454, 1582, 278, 239, 240, 276, 543, 62, 18, 26, 712, 151, 204, 136, 73, 98,
                104, 50, 394, 170, 174, 1317};
        for (int id : rep) roundTripClass(table.byId(id), 200, true);

        section("message id restored by the no-arg constructor");
        checkMessageId(66, "bxp", 258);
        checkMessageId(68, "bxp", 257);
        checkMessageId(61, "krg", 18703);

        section("sweep: every proxy class, 5 random instances, encode -> decode -> compare -> re-encode");
        sweep();

        section("performance");
        perf();

        System.out.println();
        System.out.println("TOTAL: " + pass + " passed, " + fail + " failed");
        for (String f : failures) System.out.println("  FAILED: " + f);
        System.exit(fail == 0 ? 0 : 1);
    }

    // ------------------------------------------------------------------ helpers

    private static void section(String s) {
        System.out.println();
        System.out.println("== " + s);
    }

    private static boolean check(String what, boolean ok, String detail) {
        if (ok) pass++;
        else {
            fail++;
            failures.add(what + (detail == null ? "" : ": " + detail));
        }
        System.out.println((ok ? "PASS " : "FAIL ") + what + (ok || detail == null ? "" : " -- " + detail));
        return ok;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02x", b[i] & 0xFF));
        }
        return sb.toString();
    }

    static byte[] unhex(String s) {
        s = s.replace(" ", "").replace("|", "");
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static Field findField(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                // continue
            }
        }
        throw new IllegalArgumentException("no field " + name + " in " + c.getName());
    }

    static void setF(Object o, String name, Object v) throws Exception {
        findField(o.getClass(), name).set(o, v);
    }

    static Object getF(Object o, String name) throws Exception {
        return findField(o.getClass(), name).get(o);
    }

    // ------------------------------------------------------------------ A.4 cross-check

    private static void crossCheckConditions(String note) throws Exception {
        String text = ProxyTable.readAll(note);
        int a = text.indexOf("### A.4");
        String a4 = a < 0 ? "" : text.substring(a);
        Pattern line = Pattern.compile("(?m)^- \\*\\*(\\d+) (\\S+)\\*\\*: (.*)$");
        Pattern entry = Pattern.compile("([\\w,]+) if `([^`]*)`");
        Random r = new Random(42);
        int listed = 0, equal = 0;
        Set<String> seen = new HashSet<String>();
        List<String> mism = new ArrayList<String>();
        Matcher m = line.matcher(a4);
        while (m.find()) {
            ProxyClass pc = table.byId(Integer.parseInt(m.group(1)));
            if (pc == null) { mism.add("A.4 id " + m.group(1) + " unknown"); continue; }
            Matcher e = entry.matcher(m.group(3));
            while (e.find()) {
                for (String fname : e.group(1).split(",")) {
                    listed++;
                    int j = -1;
                    for (int i = 0; i < pc.payload.length; i++) if (pc.payload[i].name.equals(fname)) j = i;
                    if (j < 0) { mism.add(pc + " A.4 field " + fname + " not in payload"); continue; }
                    seen.add(pc.id + "." + j);
                    WireField f = pc.payload[j];
                    if (f.presentIf == null) { mism.add(pc + "." + fname + ": A.4 lists it, CSV has no present_if"); continue; }
                    Condition norm;
                    try {
                        norm = Condition.parseNormalised(e.group(2), ProxyTable.resolver(pc, j));
                    } catch (RuntimeException ex) {
                        mism.add(pc + "." + fname + ": cannot parse A.4 text: " + ex.getMessage());
                        continue;
                    }
                    String why = sameSemantics(f.presentIf, norm, r);
                    if (why == null) equal++;
                    else mism.add(pc + "." + fname + ": " + why + " | csv=" + f.presentIf.render(names(pc))
                            + " | A.4=" + norm.render(names(pc)));
                }
            }
        }
        int csvConds = 0;
        for (ProxyClass pc : table.all())
            for (WireField f : pc.payload)
                if (f.presentIf != null) {
                    csvConds++;
                    if (!seen.contains(pc.id + "." + f.index)) mism.add(pc + "." + f.name + ": CSV conditional, not in A.4");
                }
        System.out.println("A.4 fields listed: " + listed + ", CSV conditional fields: " + csvConds
                + ", semantically equal: " + equal);
        if (!mism.isEmpty()) for (int i = 0; i < Math.min(30, mism.size()); i++) System.out.println("  " + mism.get(i));
        check("every CSV present_if equals the A.4 condition", mism.isEmpty() && equal == csvConds,
                mism.size() + " mismatches");
        // print the normalised rendering of a few
        for (int id : new int[]{151, 204, 136, 394, 174}) {
            ProxyClass pc = table.byId(id);
            for (WireField f : pc.payload)
                if (f.presentIf != null) {
                    System.out.println("  e.g. " + pc + "." + f.name + " if " + f.presentIf.render(names(pc)));
                    break;
                }
        }
    }

    private static Condition.Names names(final ProxyClass pc) {
        return new Condition.Names() {
            public String name(int i) {
                return pc.payload[i].name;
            }
        };
    }

    private static final long[] PROBES = {0, 1, 2, 3, 4, 5, 0x10, -1, 0x8001, 0x801, 0x1001, 0xFFFF, 0x7FFFFFFF};

    private static String sameSemantics(Condition a, Condition b, Random r) {
        Set<Integer> ra = new TreeSet<Integer>(), rb = new TreeSet<Integer>();
        a.refs(ra);
        b.refs(rb);
        if (!ra.equals(rb)) return "different fields " + ra + " vs " + rb;
        final Integer[] refs = ra.toArray(new Integer[ra.size()]);
        final long[] vals = new long[refs.length];
        Condition.Values v = new Condition.Values() {
            public long value(int i) {
                for (int k = 0; k < refs.length; k++) if (refs[k].intValue() == i) return vals[k];
                throw new IllegalStateException();
            }
        };
        for (int t = 0; t < 400; t++) {
            for (int k = 0; k < vals.length; k++) {
                int c = r.nextInt(3);
                vals[k] = c == 0 ? PROBES[r.nextInt(PROBES.length)] : c == 1 ? r.nextInt() : (1L << r.nextInt(16));
            }
            if (a.test(v) != b.test(v)) return "differ at " + Arrays.toString(vals);
        }
        return null;
    }

    private static void checkConditionalTestedFields() {
        int n = 0;
        List<String> l = new ArrayList<String>();
        for (ProxyClass pc : table.all())
            for (WireField f : pc.payload)
                if (f.presentIf != null) {
                    Set<Integer> refs = new TreeSet<Integer>();
                    f.presentIf.refs(refs);
                    for (Integer i : refs)
                        if (pc.payload[i].presentIf != null) {
                            n++;
                            if (l.size() < 10) l.add(pc + "." + f.name + " tests conditional " + pc.payload[i].name);
                        }
                }
        System.out.println("conditions that test a field which is itself conditional: " + n + " " + l);
    }

    // ------------------------------------------------------------------ known answers

    private static void knownAnswers() throws Exception {
        // cmq (66): login success, int str str byte int str byte int int int
        String cmqHex = "04030201 | 0400 75736572 | 0500 74c3a9c080 | 01 | 07000000 | 0000 | 00 | ffffffff"
                + " | 2c010000 | ffffff7f";
        byte[] cmqBytes = unhex(cmqHex);
        Object cmq = codec.decode(66, cmqBytes, new long[]{0x0102030405060708L, 0x1112131415161718L});
        boolean ok = Integer.valueOf(0x01020304).equals(getF(cmq, "gP")) && "user".equals(getF(cmq, "gS"))
                && "t\u00e9\u0000".equals(getF(cmq, "dMT")) && Boolean.TRUE.equals(getF(cmq, "dMS"))
                && Integer.valueOf(7).equals(getF(cmq, "M")) && "".equals(getF(cmq, "OO"))
                && Boolean.FALSE.equals(getF(cmq, "dMP")) && Integer.valueOf(-1).equals(getF(cmq, "dMQ"))
                && Integer.valueOf(300).equals(getF(cmq, "NodeID")) && Integer.valueOf(0x7fffffff).equals(getF(cmq, "dMR"))
                && table.guidValue(getF(cmq, "gO")) == 0x0102030405060708L
                && table.guidValue(getF(cmq, "vj")) == 0x1112131415161718L;
        check("cmq (66) known-answer decode (fields + header GUIDs)", ok, null);
        ProxyCodec.Encoded e = codec.encode(cmq);
        check("cmq (66) known-answer re-encode is byte-identical (" + cmqBytes.length + " bytes)",
                Arrays.equals(e.payload, cmqBytes) && e.proxyId == 66 && e.src() == 0x0102030405060708L
                        && e.dst() == 0x1112131415161718L, hex(e.payload));

        // long string escape 0xFF01 + u32
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 70000; i++) sb.append('a');
        setF(cmq, "gS", sb.toString());
        e = codec.encode(cmq);
        byte[] p = e.payload;
        ok = (p[4] & 0xFF) == 0x01 && (p[5] & 0xFF) == 0xFF && (p[6] & 0xFF) == 0x70 && (p[7] & 0xFF) == 0x11
                && (p[8] & 0xFF) == 0x01 && p[9] == 0;
        Object back = codec.decode(66, p, e.headerGuids);
        check("string >= 0xFF00 bytes uses 0xFF01 + u32 length and round-trips", ok
                && sb.toString().equals(getF(back, "gS")), hex(Arrays.copyOfRange(p, 4, 10)));
        sb.setLength(0xFEFF);
        setF(cmq, "gS", sb.toString());
        p = codec.encode(cmq).payload;
        boolean b1 = (p[4] & 0xFF) == 0xFF && (p[5] & 0xFF) == 0xFE;
        sb.append('a');
        setF(cmq, "gS", sb.toString());
        p = codec.encode(cmq).payload;
        check("string length boundary: 0xFEFF -> u16, 0xFF00 -> escape", b1 && (p[4] & 0xFF) == 0x01 && (p[5] & 0xFF) == 0xFF, null);

        // null where not permitted (cmq.gS is non-nullable)
        setF(cmq, "gS", null);
        p = codec.encode(cmq).payload;
        boolean sub = p[4] == 0 && p[5] == 0;
        codec.setNullPolicy(ProxyCodec.NullPolicy.THROW);
        boolean threw = false;
        try {
            codec.encode(cmq);
        } catch (ProxyCodecException ex) {
            threw = true;
        }
        codec.setNullPolicy(ProxyCodec.NullPolicy.SUBSTITUTE);
        check("non-nullable null string: SUBSTITUTE sends \"\", THROW throws", sub && threw, null);

        // SFColorRGBA (239): wire order a, b, g, r
        Object rgba = table.byId(239).newInstance();
        setF(rgba, "a", 1.0f);
        setF(rgba, "r", 2.0f);
        setF(rgba, "g", 3.0f);
        setF(rgba, "b", 4.0f);
        byte[] nb = codec.encodeNested(rgba);
        check("SFColorRGBA nested = ef00 + a,b,g,r (18 bytes)",
                Arrays.equals(nb, unhex("ef00 0000803f 00008040 00004040 00000040")), hex(nb));
        Object rgba2 = codec.decodeNested(nb);
        check("SFColorRGBA decode a,r,g,b = 1,2,3,4", Float.valueOf(1f).equals(getF(rgba2, "a"))
                && Float.valueOf(2f).equals(getF(rgba2, "r")) && Float.valueOf(3f).equals(getF(rgba2, "g"))
                && Float.valueOf(4f).equals(getF(rgba2, "b")), null);
        // SFVector3 (278)
        Object v3 = table.byId(278).newInstance();
        setF(v3, "x", 1.0f);
        setF(v3, "y", 2.0f);
        setF(v3, "z", 3.0f);
        nb = codec.encodeNested(v3);
        check("SFVector3 nested = 1601 + x,y,z (14 bytes)", Arrays.equals(nb, unhex("1601 0000803f 00000040 00004040")), hex(nb));
        // SFGUID (240)
        nb = codec.encodeNested(table.newGuid(0x1122334455667788L));
        check("SFGUID nested = f000 + u64 LE (10 bytes)", Arrays.equals(nb, unhex("f000 8877665544332211")), hex(nb));
        check("null object nested = ffff", Arrays.equals(codec.encodeNested(null), unhex("ffff")), null);

        // hms (61): SFMessageBase field jse written between ipA and ipx
        ProxyClass hmsPc = table.byId(61);
        Object hms = hmsPc.newInstance();
        for (String a : new String[]{"fGE", "fGF", "fGG", "ipu", "ipx", "ipw", "ipy", "ipv", "ipz"}) setF(hms, a, null);
        setF(hms, "ipA", 5);
        setF(hms, "jse", true);
        setF(hms, "bu", 9);
        e = codec.encode(hms);
        check("hms (61) layout: 4 null arrays, ipA, jse(base field), 4 null arrays, bu, null [Z",
                Arrays.equals(e.payload, unhex("ffffffffffffffff 05000000 01 ffffffffffffffff 09000000 ffff")), hex(e.payload));
        setF(hms, "ipx", new int[]{1, -2});
        setF(hms, "fGE", Array.newInstance(table.guidClass().cls, 1));
        Array.set(getF(hms, "fGE"), 0, table.newGuid(0xABCDEFL));
        setF(hms, "ipz", new boolean[]{true, false, true});
        e = codec.encode(hms);
        check("hms (61) arrays: SFGUID[] element = f000+u64, [I raw, [Z bytes",
                Arrays.equals(e.payload, unhex("0100 f000 efcdab0000000000 ffffffffffff 05000000 01 0200 01000000 feffffff"
                        + " ffffffffffff 09000000 0300 010001")), hex(e.payload));

        // cdl (712): nested SFMessageBase subclass carries its k=2 header GUIDs inline
        ProxyClass cdl = table.byId(712);
        Class<?> smb = table.byId(392).cls;
        ProxyClass inner = null;
        for (ProxyClass pc : table.all())
            if (pc.usable() && smb.isAssignableFrom(pc.cls) && pc.header.length == 2 && !pc.hasConditions
                    && (inner == null || pc.payload.length < inner.payload.length) && instantiable(pc))
                inner = pc;
        Random r = new Random(7);
        Object outer = randomInstance(cdl, r, 0);
        Object in = randomInstance(inner, r, 0);
        setF(in, "gO", table.newGuid(0x0A0B0C0D01020304L));
        setF(in, "vj", table.newGuid(0x1A1B1C1D11121314L));
        setF(outer, "dzr", in);
        e = codec.encode(outer);
        byte[] innerBytes = codec.encodeNested(in);
        boolean tail = e.payload.length >= innerBytes.length && Arrays.equals(innerBytes,
                Arrays.copyOfRange(e.payload, e.payload.length - innerBytes.length, e.payload.length));
        byte[] head = Arrays.copyOfRange(innerBytes, 0, 18);
        byte[] expHead = new byte[18];
        expHead[0] = (byte) inner.id;
        expHead[1] = (byte) (inner.id >> 8);
        System.arraycopy(unhex("040302010d0c0b0a 141312111d1c1b1a"), 0, expHead, 2, 16);
        check("cdl (712) nested message " + inner + ": u16 id + gO + vj inline, then body (" + innerBytes.length
                + " bytes)", tail && Arrays.equals(head, expHead), hex(innerBytes));
        Object outer2 = codec.decode(712, e.payload, e.headerGuids);
        Object in2 = getF(outer2, "dzr");
        check("cdl (712) nested message decodes to " + in2.getClass().getName() + " with inline GUIDs",
                in2.getClass() == in.getClass() && table.guidValue(getF(in2, "gO")) == 0x0A0B0C0D01020304L
                        && table.guidValue(getF(in2, "vj")) == 0x1A1B1C1D11121314L, null);

        // decoder robustness
        boolean trunc = false;
        try {
            codec.decode(66, Arrays.copyOf(cmqBytes, cmqBytes.length - 1), null);
        } catch (ProxyCodecException ex) {
            trunc = true;
        }
        boolean trail = false;
        try {
            codec.decode(66, Arrays.copyOf(cmqBytes, cmqBytes.length + 1), null);
        } catch (ProxyCodecException ex) {
            trail = true;
        }
        check("truncated and over-long payloads are rejected", trunc && trail, null);
    }

    private static void checkMessageId(int proxyId, String field, int expect) throws Exception {
        ProxyClass pc = table.byId(proxyId);
        Object o = randomInstance(pc, new Random(1), 0);
        ProxyCodec.Encoded e = codec.encode(o);
        Object d = codec.decode(proxyId, e.payload, e.headerGuids);
        Object v = getF(d, field);
        check(pc + " decoded object has Java message id " + field + "=" + expect, Integer.valueOf(expect).equals(v), "got " + v);
    }

    // ------------------------------------------------------------------ random instances

    private static final Map<Class<?>, List<ProxyClass>> candidates = new HashMap<Class<?>, List<ProxyClass>>();
    private static final Map<ProxyClass, String> initFailures = new LinkedHashMap<ProxyClass, String>();

    static boolean instantiable(ProxyClass pc) {
        if (!pc.usable()) return false;
        if (initFailures.containsKey(pc)) return false;
        try {
            pc.newInstance();
            return true;
        } catch (Throwable t) {
            initFailures.put(pc, String.valueOf(t.getMessage()));
            return false;
        }
    }

    private static int weight(ProxyClass pc) {
        int w = 0;
        for (WireField f : pc.payload) if (f.kind == ProxyTable.K_OBJECT || f.kind == ProxyTable.K_AOBJECT) w++;
        return w;
    }

    private static List<ProxyClass> candidatesFor(Class<?> declared) {
        List<ProxyClass> l = candidates.get(declared);
        if (l == null) {
            l = new ArrayList<ProxyClass>();
            ProxyClass exact = table.byClass(declared);
            if (exact != null && instantiable(exact)) l.add(exact);
            for (ProxyClass pc : table.all())
                if (pc != exact && pc.cls != null && declared.isAssignableFrom(pc.cls) && instantiable(pc)) l.add(pc);
            candidates.put(declared, l);
        }
        return l;
    }

    static Object randomInstance(ProxyClass pc, Random r, int depth) throws Exception {
        Object o = pc.newInstance();
        for (WireField h : pc.header) h.field.set(o, table.newGuid(r.nextLong()));
        for (WireField f : pc.payload) f.field.set(o, randomValue(f, f.kind, f.field.getType(), r, depth));
        return o;
    }

    private static final String POOL = "abcXYZ019 _-\u0000\u00e9\u00df\u20ac\u4e2d";

    private static String randomString(Random r) {
        int n = r.nextInt(12);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (r.nextInt(20) == 0) sb.append("\uD83D\uDE00"); // supplementary: surrogate pair, 6 bytes in MUTF-8
            else sb.append(POOL.charAt(r.nextInt(POOL.length())));
        }
        return sb.toString();
    }

    private static final int[] SMALL = {0, 1, 2, 3, 4, 5, 0x10};

    private static int randomInt(Random r) {
        int c = r.nextInt(4);
        return c == 0 ? SMALL[r.nextInt(SMALL.length)] : c == 1 ? r.nextInt() : c == 2 ? (1 << r.nextInt(16)) | 1 : r.nextInt(1000) - 500;
    }

    private static Object randomValue(WireField f, int kind, Class<?> type, Random r, int depth) throws Exception {
        boolean mayNull = f.nullable;
        switch (kind) {
            case ProxyTable.K_BOOL: return Boolean.valueOf(r.nextBoolean());
            case ProxyTable.K_BYTE: return Byte.valueOf((byte) r.nextInt());
            case ProxyTable.K_SHORT: return Short.valueOf((short) r.nextInt());
            case ProxyTable.K_CHAR: return Character.valueOf((char) r.nextInt());
            case ProxyTable.K_INT: return Integer.valueOf(randomInt(r));
            case ProxyTable.K_FLOAT: return Float.valueOf((float) (r.nextGaussian() * 1000));
            case ProxyTable.K_LONG: return Long.valueOf(r.nextLong());
            case ProxyTable.K_DOUBLE: return Double.valueOf(r.nextGaussian() * 1e6);
            case ProxyTable.K_STRING: return mayNull && r.nextInt(10) == 0 ? null : randomString(r);
            case ProxyTable.K_OBJECT: return randomObject(type, mayNull, r, depth + 1);
            default: {
                if (mayNull && r.nextInt(10) == 0) return null;
                Class<?> ct = type.getComponentType();
                int n = depth > 3 && kind == ProxyTable.K_AOBJECT ? 0 : r.nextInt(5);
                Object a = Array.newInstance(ct, n);
                for (int i = 0; i < n; i++) {
                    Object v;
                    switch (kind) {
                        case ProxyTable.K_ABOOL: v = Boolean.valueOf(r.nextBoolean()); break;
                        case ProxyTable.K_ABYTE: v = Byte.valueOf((byte) r.nextInt()); break;
                        case ProxyTable.K_ASHORT: v = Short.valueOf((short) r.nextInt()); break;
                        case ProxyTable.K_ACHAR: v = Character.valueOf((char) r.nextInt()); break;
                        case ProxyTable.K_AINT: v = Integer.valueOf(r.nextInt()); break;
                        case ProxyTable.K_AFLOAT: v = Float.valueOf((float) r.nextGaussian()); break;
                        case ProxyTable.K_ALONG: v = Long.valueOf(r.nextLong()); break;
                        case ProxyTable.K_ADOUBLE: v = Double.valueOf(r.nextGaussian()); break;
                        case ProxyTable.K_ASTRING: v = randomString(r); break;
                        default: v = randomObject(ct, false, r, depth + 1);
                    }
                    Array.set(a, i, v);
                }
                return a;
            }
        }
    }

    private static Object randomObject(Class<?> declared, boolean mayNull, Random r, int depth) throws Exception {
        if (mayNull && (r.nextInt(7) == 0 || depth > 3)) return null;
        List<ProxyClass> c = candidatesFor(declared);
        if (c.isEmpty()) {
            if (mayNull) return null;
            throw new IllegalStateException("no instantiable proxy class for declared type " + declared.getName());
        }
        ProxyClass pick;
        if (depth > 3) {
            pick = c.get(0);
            for (ProxyClass pc : c) if (weight(pc) < weight(pick)) pick = pc;
        } else pick = r.nextInt(3) == 0 ? c.get(r.nextInt(c.size())) : c.get(0);
        if (depth > 12) throw new IllegalStateException("recursion too deep generating " + declared.getName());
        return randomInstance(pick, r, depth);
    }

    // ------------------------------------------------------------------ comparison

    /** null when equal; compares bound fields only, absent conditional fields against a fresh default. */
    static String diff(ProxyClass pc, Object a, Object b, boolean nested, String path) throws Exception {
        if (a.getClass() != b.getClass()) return path + ": class " + a.getClass().getName() + " vs " + b.getClass().getName();
        if (nested)
            for (WireField h : pc.header)
                if (table.guidValue(h.field.get(a)) != table.guidValue(h.field.get(b)))
                    return path + "." + h.name + ": header GUID differs";
        Object fresh = null;
        for (WireField f : pc.payload) {
            Object va;
            if (codec.present(f, a)) va = f.field.get(a);
            else {
                if (fresh == null) fresh = pc.newInstance();
                va = f.field.get(fresh);
            }
            String d = diffValue(f.kind, va, f.field.get(b), path + "." + f.name);
            if (d != null) return d;
        }
        return null;
    }

    private static String diffValue(int kind, Object a, Object b, String path) throws Exception {
        if (a == null || b == null) return a == b ? null : path + ": " + a + " vs " + b;
        if (kind == ProxyTable.K_OBJECT) {
            ProxyClass pc = table.byClass(a.getClass());
            if (pc == null) return path + ": unproxied class " + a.getClass().getName();
            return diff(pc, a, b, true, path);
        }
        if (a.getClass().isArray()) {
            int n = Array.getLength(a);
            if (n != Array.getLength(b)) return path + ": length " + n + " vs " + Array.getLength(b);
            if (a.getClass().getComponentType() != b.getClass().getComponentType()) return path + ": array type";
            for (int i = 0; i < n; i++) {
                Object x = Array.get(a, i), y = Array.get(b, i);
                int ek = kind == ProxyTable.K_AOBJECT ? ProxyTable.K_OBJECT : 0;
                String d = diffValue(ek, x, y, path + "[" + i + "]");
                if (d != null) return d;
            }
            return null;
        }
        return a.equals(b) ? null : path + ": " + str(a) + " vs " + str(b);
    }

    private static String str(Object o) {
        if (o instanceof String) {
            StringBuilder sb = new StringBuilder("\"");
            for (char c : ((String) o).toCharArray()) sb.append(c < 0x20 || c > 0x7e ? String.format("\\u%04x", (int) c) : String.valueOf(c));
            return sb.append('"').toString();
        }
        return String.valueOf(o);
    }

    /** One random round trip; returns null on success or the failure reason. */
    static String roundTrip(ProxyClass pc, Random r, int[] presence) {
        Object o;
        try {
            o = randomInstance(pc, r, 0);
        } catch (Throwable t) {
            return "generate: " + t;
        }
        try {
            if (presence != null)
                for (int i = 0; i < pc.payload.length; i++)
                    if (pc.payload[i].presentIf != null) presence[i] += codec.present(pc.payload[i], o) ? 1 : 0;
            ProxyCodec.Encoded e = codec.encode(o);
            if (e.proxyId != pc.id) return "encode reported id " + e.proxyId;
            Object d = codec.decode(pc.id, e.payload, e.headerGuids);
            for (int i = 0; i < pc.header.length; i++)
                if (table.guidValue(pc.header[i].field.get(d)) != e.headerGuids[i]) return "header GUID " + i;
            String df = diff(pc, o, d, false, pc.className);
            if (df != null) return "field mismatch " + df;
            ProxyCodec.Encoded e2 = codec.encode(d);
            if (!Arrays.equals(e.payload, e2.payload)) return "re-encode differs";
            return null;
        } catch (Throwable t) {
            return t.toString();
        }
    }

    private static void roundTripClass(ProxyClass pc, int n, boolean verbose) {
        if (!instantiable(pc)) {
            check(pc + " round trip", false, "not instantiable: " + pc.instantiation + " " + pc.problems + " "
                    + (initFailures.containsKey(pc) ? initFailures.get(pc) : ""));
            return;
        }
        Random r = new Random(pc.id * 7919L);
        int[] presence = new int[pc.payload.length];
        String err = null;
        int ok = 0;
        for (int i = 0; i < n; i++) {
            String e = roundTrip(pc, r, presence);
            if (e == null) ok++;
            else if (err == null) err = e;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(pc).append(" k=").append(pc.header.length).append(" fields=").append(pc.payload.length);
        if (pc.hasConditions) {
            int both = 0, conds = 0;
            for (int i = 0; i < pc.payload.length; i++)
                if (pc.payload[i].presentIf != null) {
                    conds++;
                    if (presence[i] > 0 && presence[i] < n) both++;
                }
            sb.append(" conditional=").append(conds).append(" (both branches seen: ").append(both).append(")");
        }
        sb.append(" ").append(ok).append("/").append(n);
        check(sb.toString(), ok == n, err);
    }

    // ------------------------------------------------------------------ sweep

    private static void sweep() {
        int tried = 0, okClasses = 0;
        List<String> notInst = new ArrayList<String>();
        List<String> bad = new ArrayList<String>();
        long t0 = System.nanoTime();
        for (ProxyClass pc : table.all()) {
            if (!instantiable(pc)) {
                notInst.add(pc + " [" + pc.instantiation + (pc.problems.isEmpty() ? "" : " " + pc.problems)
                        + (initFailures.containsKey(pc) ? " " + initFailures.get(pc) : "") + "]");
                continue;
            }
            tried++;
            Random r = new Random(pc.id);
            String err = null;
            for (int i = 0; i < 5 && err == null; i++) err = roundTrip(pc, r, null);
            if (err == null) okClasses++;
            else bad.add(pc + ": " + err);
        }
        long t1 = System.nanoTime();
        System.out.println("not instantiable / unusable: " + notInst.size());
        for (String s : notInst) System.out.println("  " + s);
        System.out.println("round-trip failures: " + bad.size());
        for (String s : bad) System.out.println("  " + s);
        System.out.printf("sweep: %d classes tried, %d passed 5/5, %.0f ms%n", tried, okClasses, (t1 - t0) / 1e6);
        check("sweep: all " + tried + " instantiable classes round-trip", bad.isEmpty(), bad.size() + " failed");
    }

    // ------------------------------------------------------------------ performance

    private static void perf() throws Exception {
        for (int id : new int[]{66, 234, 61, 151, 712, 68, 485, 564, 1341}) {
            ProxyClass pc = table.byId(id);
            Object o = randomInstance(pc, new Random(99), 0);
            ProxyCodec.Encoded e = codec.encode(o);
            int iters = 200000;
            for (int i = 0; i < 20000; i++) { codec.encode(o); codec.decode(id, e.payload, e.headerGuids); }
            long t0 = System.nanoTime();
            for (int i = 0; i < iters; i++) codec.encode(o);
            long t1 = System.nanoTime();
            for (int i = 0; i < iters; i++) codec.decode(id, e.payload, e.headerGuids);
            long t2 = System.nanoTime();
            System.out.printf("  %-12s payload %4d bytes: encode %.2f us, decode %.2f us%n", pc.toString(),
                    e.payload.length, (t1 - t0) / 1e3 / iters, (t2 - t1) / 1e3 / iters);
        }
        // whole catalogue, one random instance per class
        List<Object> objs = new ArrayList<Object>();
        List<ProxyCodec.Encoded> encs = new ArrayList<ProxyCodec.Encoded>();
        for (ProxyClass pc : table.all()) {
            if (!instantiable(pc)) continue;
            try {
                Object o = randomInstance(pc, new Random(pc.id + 1), 0);
                encs.add(codec.encode(o));
                objs.add(o);
            } catch (Throwable t) {
                // reported by the sweep
            }
        }
        for (int w = 0; w < 5; w++) for (int i = 0; i < objs.size(); i++) codec.encode(objs.get(i));
        int rounds = 20;
        long bytes = 0;
        long t0 = System.nanoTime();
        for (int w = 0; w < rounds; w++) for (int i = 0; i < objs.size(); i++) bytes += codec.encode(objs.get(i)).payload.length;
        long t1 = System.nanoTime();
        for (int w = 0; w < rounds; w++)
            for (int i = 0; i < encs.size(); i++) {
                ProxyCodec.Encoded e = encs.get(i);
                codec.decode(e.proxyId, e.payload, e.headerGuids);
            }
        long t2 = System.nanoTime();
        long n = (long) rounds * objs.size();
        // slowest decoders (constructor cost dominates)
        final Map<String, Double> per = new HashMap<String, Double>();
        long ctorTotal = 0;
        for (int i = 0; i < encs.size(); i++) {
            ProxyCodec.Encoded e = encs.get(i);
            ProxyClass pc = table.byId(e.proxyId);
            long a = System.nanoTime();
            for (int w = 0; w < 5; w++) codec.decode(e.proxyId, e.payload, e.headerGuids);
            long b = System.nanoTime();
            for (int w = 0; w < 5; w++) pc.newInstance();
            long c = System.nanoTime();
            ctorTotal += c - b;
            per.put(pc.toString(), (b - a) / 5e3);
        }
        List<Map.Entry<String, Double>> sl = new ArrayList<Map.Entry<String, Double>>(per.entrySet());
        java.util.Collections.sort(sl, new java.util.Comparator<Map.Entry<String, Double>>() {
            public int compare(Map.Entry<String, Double> x, Map.Entry<String, Double> y) {
                return y.getValue().compareTo(x.getValue());
            }
        });
        StringBuilder top = new StringBuilder();
        for (int i = 0; i < 8 && i < sl.size(); i++)
            top.append(String.format("%s %.0f us; ", sl.get(i).getKey(), sl.get(i).getValue()));
        System.out.println("  slowest decodes: " + top);
        System.out.printf("  of which the no-arg constructors alone: %.2f us per message on average%n",
                ctorTotal / 1e3 / (5.0 * encs.size()));
        System.out.printf("  all %d classes (random instances, avg payload %d bytes): encode %.2f us, decode %.2f us per message%n",
                objs.size(), bytes / n, (t1 - t0) / 1e3 / n, (t2 - t1) / 1e3 / n);
    }
}
