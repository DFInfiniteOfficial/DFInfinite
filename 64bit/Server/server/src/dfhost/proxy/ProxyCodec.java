package dfhost.proxy;

import dfhost.proxy.ProxyTable.ProxyClass;
import dfhost.proxy.ProxyTable.WireField;

import java.lang.reflect.Array;
import java.lang.reflect.Field;

/**
 * Java game object <-> proxy payload bytes, as the client's native proxies (sfmiddleware.dll
 * writeStream / readStream) do it. See Source/notes/proxy_serialization_rules.md and
 * Source/notes/proxy_codec_impl.md.
 *
 * <ul>
 * <li>Top level: {@link #encode} returns the payload without the k header GUIDs; their u64 values
 *     come back separately for the record header (src = header[0], dst = header[1], absent = 0).
 *     {@link #decode} takes them back the same way.</li>
 * <li>Nested object (field, array element): u16 proxy id of the runtime class, then the k header
 *     GUIDs inline as u64, then the payload. Null = u16 0xFFFF.</li>
 * <li>Everything little-endian; strings modified UTF-8 with u16 length (0xFF01 + u32 when &gt;= 0xFF00);
 *     arrays u16 count (max 0xF000); conditional fields per the present_if predicate.</li>
 * </ul>
 * Thread-safe once configured (no per-call state is kept in the codec).
 */
public final class ProxyCodec {

    public static final int NULL16 = 0xFFFF;
    public static final int MAX_ARRAY = 0xF000;

    /** What to do with a null where the client does not permit one. */
    public enum NullPolicy {
        /** Send "" / an empty array / a default instance of the declared class (zero GUID for SFGUID). */
        SUBSTITUTE,
        /** Throw (the native fromJava would fail the whole message). */
        THROW
    }

    /** Result of a top-level encode. */
    public static final class Encoded {
        public final int proxyId;
        public final byte[] payload;
        /** u64 values of the k header GUID fields (length k = 0, 1 or 2). */
        public final long[] headerGuids;

        Encoded(int proxyId, byte[] payload, long[] headerGuids) {
            this.proxyId = proxyId;
            this.payload = payload;
            this.headerGuids = headerGuids;
        }

        /** Record-header source GUID (field 0, or 0 when k = 0). */
        public long src() { return headerGuids.length > 0 ? headerGuids[0] : 0L; }

        /** Record-header destination GUID (field 1, or 0 when k &lt; 2). */
        public long dst() { return headerGuids.length > 1 ? headerGuids[1] : 0L; }
    }

    private final ProxyTable table;
    private volatile NullPolicy nullPolicy = NullPolicy.SUBSTITUTE;
    private volatile boolean requireFullConsumption = true;

    public ProxyCodec(ProxyTable table) {
        this.table = table;
    }

    public ProxyTable table() { return table; }

    public void setNullPolicy(NullPolicy p) { nullPolicy = p; }

    /** When true (default) decode throws if the payload has bytes left over. */
    public void setRequireFullConsumption(boolean b) { requireFullConsumption = b; }

    // ================================================================== public API

    /** Encodes a top-level record: payload without header GUIDs + the header GUID values. */
    public Encoded encode(Object msg) throws ProxyCodecException {
        if (msg == null) throw new ProxyCodecException("cannot encode null");
        ProxyClass pc = classOf(msg);
        Sink out = new Sink(64);
        long[] hdr = new long[pc.header.length];
        for (int i = 0; i < hdr.length; i++) hdr[i] = table.guidValue(get(pc.header[i], msg));
        writeBody(out, pc, msg, false, 0);
        return new Encoded(pc.id, out.toByteArray(), hdr);
    }

    /** Decodes a top-level record. {@code headerGuids} may be shorter than k (missing = 0) or null. */
    public Object decode(int proxyId, byte[] payload, long[] headerGuids) throws ProxyCodecException {
        return decode(proxyId, payload, 0, payload.length, headerGuids);
    }

    public Object decode(int proxyId, byte[] buf, int off, int len, long src, long dst) throws ProxyCodecException {
        return decode(proxyId, buf, off, len, new long[]{src, dst});
    }

    public Object decode(int proxyId, byte[] buf, int off, int len, long[] headerGuids) throws ProxyCodecException {
        ProxyClass pc = table.byId(proxyId);
        if (pc == null) throw new ProxyCodecException("proxy id " + proxyId + " not registered");
        Source in = new Source(buf, off, len);
        Object o = newInstance(pc);
        for (int i = 0; i < pc.header.length; i++) {
            long g = headerGuids != null && i < headerGuids.length ? headerGuids[i] : 0L;
            set(pc.header[i], o, table.newGuid(g));
        }
        readBody(in, pc, o, 0);
        if (requireFullConsumption && in.remaining() != 0)
            throw new ProxyCodecException(pc + ": " + in.remaining() + " trailing payload bytes of " + len);
        return o;
    }

    /** Encodes an object the way it travels nested: u16 id, inline header GUIDs, payload (null = FFFF). */
    public byte[] encodeNested(Object o) throws ProxyCodecException {
        Sink out = new Sink(32);
        writeObject(out, o, true, null, 0);
        return out.toByteArray();
    }

    /** Inverse of {@link #encodeNested}. */
    public Object decodeNested(byte[] b) throws ProxyCodecException {
        Source in = new Source(b, 0, b.length);
        Object o = readObject(in, null, 0);
        if (requireFullConsumption && in.remaining() != 0)
            throw new ProxyCodecException(in.remaining() + " trailing bytes after nested object");
        return o;
    }

    /** Proxy class of an object's exact runtime class (no superclass fallback, like the native map). */
    public ProxyClass classOf(Object o) throws ProxyCodecException {
        ProxyClass pc = table.byClass(o.getClass());
        if (pc == null) throw new ProxyCodecException("no proxy for class " + o.getClass().getName());
        if (!pc.problems.isEmpty()) throw new ProxyCodecException(pc + " has unresolved bindings: " + pc.problems);
        return pc;
    }

    /** Whether payload field {@code f} is on the wire for {@code o} (true when unconditional). */
    public boolean present(WireField f, Object o) throws ProxyCodecException {
        return f.presentIf == null || evalCondition(f, o);
    }

    // ================================================================== encoding

    private static final int MAX_DEPTH = 64;

    private void writeBody(Sink out, ProxyClass pc, Object o, boolean withHeader, int depth)
            throws ProxyCodecException {
        if (depth > MAX_DEPTH) throw new ProxyCodecException("nesting deeper than " + MAX_DEPTH + " (cycle?)");
        if (withHeader)
            for (WireField h : pc.header) out.u64(table.guidValue(get(h, o)));
        for (WireField f : pc.payload) {
            if (f.presentIf != null && !evalCondition(f, o)) continue;
            writeField(out, f, o, depth);
        }
    }

    private void writeField(Sink out, WireField f, Object o, int depth) throws ProxyCodecException {
        Field jf = f.field;
        try {
            switch (f.kind) {
                case ProxyTable.K_BOOL: out.u8(jf.getBoolean(o) ? 1 : 0); return;
                case ProxyTable.K_BYTE: out.u8(jf.getByte(o)); return;
                case ProxyTable.K_SHORT: out.u16(jf.getShort(o)); return;
                case ProxyTable.K_CHAR: out.u16(jf.getChar(o)); return;
                case ProxyTable.K_INT: out.i32(jf.getInt(o)); return;
                case ProxyTable.K_FLOAT: out.i32(Float.floatToRawIntBits(jf.getFloat(o))); return;
                case ProxyTable.K_LONG: out.u64(jf.getLong(o)); return;
                case ProxyTable.K_DOUBLE: out.u64(Double.doubleToRawLongBits(jf.getDouble(o))); return;
                case ProxyTable.K_STRING: {
                    String s = (String) jf.get(o);
                    if (s == null && !f.nullable) s = substitute(f, "");
                    writeString(out, s);
                    return;
                }
                case ProxyTable.K_OBJECT: {
                    Object v = jf.get(o);
                    if (v == null && !f.nullable) v = substituteObject(f, f.field.getType());
                    writeObject(out, v, true, f, depth + 1);
                    return;
                }
                default: {
                    Object a = jf.get(o);
                    if (a == null && !f.nullable) a = substitute(f, Array.newInstance(f.componentType, 0));
                    writeArray(out, f, a, depth);
                }
            }
        } catch (IllegalAccessException e) {
            throw new ProxyCodecException("cannot read " + f, e);
        }
    }

    private void writeArray(Sink out, WireField f, Object a, int depth) throws ProxyCodecException {
        if (a == null) { out.u16(NULL16); return; }
        int n = Array.getLength(a);
        if (n > MAX_ARRAY) throw new ProxyCodecException(f + ": array length " + n + " > 0xF000");
        out.u16(n);
        switch (f.kind) {
            case ProxyTable.K_ABOOL: { boolean[] v = (boolean[]) a; for (int i = 0; i < n; i++) out.u8(v[i] ? 1 : 0); return; }
            case ProxyTable.K_ABYTE: { out.bytes((byte[]) a, 0, n); return; }
            case ProxyTable.K_ASHORT: { short[] v = (short[]) a; for (int i = 0; i < n; i++) out.u16(v[i]); return; }
            case ProxyTable.K_ACHAR: { char[] v = (char[]) a; for (int i = 0; i < n; i++) out.u16(v[i]); return; }
            case ProxyTable.K_AINT: { int[] v = (int[]) a; for (int i = 0; i < n; i++) out.i32(v[i]); return; }
            case ProxyTable.K_AFLOAT: { float[] v = (float[]) a; for (int i = 0; i < n; i++) out.i32(Float.floatToRawIntBits(v[i])); return; }
            case ProxyTable.K_ALONG: { long[] v = (long[]) a; for (int i = 0; i < n; i++) out.u64(v[i]); return; }
            case ProxyTable.K_ADOUBLE: { double[] v = (double[]) a; for (int i = 0; i < n; i++) out.u64(Double.doubleToRawLongBits(v[i])); return; }
            case ProxyTable.K_ASTRING: {
                Object[] v = (Object[]) a;
                for (int i = 0; i < n; i++) {
                    if (v[i] == null) throw new ProxyCodecException(f + "[" + i + "]: String is NULL - not permitted");
                    writeString(out, (String) v[i]);
                }
                return;
            }
            case ProxyTable.K_AOBJECT: {
                Object[] v = (Object[]) a;
                for (int i = 0; i < n; i++) {
                    if (v[i] == null) throw new ProxyCodecException(f + "[" + i + "]: Object is NULL - not permitted");
                    writeObject(out, v[i], false, f, depth + 1);
                }
                return;
            }
            default: throw new ProxyCodecException(f + ": unsupported kind");
        }
    }

    private void writeObject(Sink out, Object v, boolean nullOk, WireField f, int depth) throws ProxyCodecException {
        if (v == null) {
            if (!nullOk) throw new ProxyCodecException((f == null ? "object" : f.toString()) + ": null not permitted");
            out.u16(NULL16);
            return;
        }
        ProxyClass pc = classOf(v);
        out.u16(pc.id);
        writeBody(out, pc, v, true, depth);
    }

    /** JNI GetStringUTFChars bytes (modified UTF-8), u16 length or 0xFF01 + u32 length. */
    static void writeString(Sink out, String s) {
        if (s == null) { out.u16(NULL16); return; }
        int n = s.length(), blen = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            blen += (c != 0 && c < 0x80) ? 1 : c < 0x800 ? 2 : 3;
        }
        if (blen < 0xFF00) out.u16(blen);
        else { out.u16(0xFF01); out.i32(blen); }
        out.ensure(blen);
        byte[] b = out.buf;
        int p = out.len;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c != 0 && c < 0x80) b[p++] = (byte) c;
            else if (c < 0x800) {
                b[p++] = (byte) (0xC0 | (c >> 6));
                b[p++] = (byte) (0x80 | (c & 0x3F));
            } else {
                b[p++] = (byte) (0xE0 | (c >> 12));
                b[p++] = (byte) (0x80 | ((c >> 6) & 0x3F));
                b[p++] = (byte) (0x80 | (c & 0x3F));
            }
        }
        out.len = p;
    }

    private <T> T substitute(WireField f, T value) throws ProxyCodecException {
        if (nullPolicy == NullPolicy.THROW) throw new ProxyCodecException(f + ": null not permitted by the client");
        return value;
    }

    private Object substituteObject(WireField f, Class<?> declared) throws ProxyCodecException {
        if (nullPolicy == NullPolicy.THROW) throw new ProxyCodecException(f + ": null not permitted by the client");
        ProxyClass dc = table.byClass(declared);
        if (dc == null || !dc.usable())
            throw new ProxyCodecException(f + ": null not permitted and declared type " + declared.getName()
                    + " has no instantiable proxy to substitute");
        return dc.newInstance();
    }

    // ================================================================== decoding

    private void readBody(Source in, ProxyClass pc, Object o, int depth) throws ProxyCodecException {
        if (depth > MAX_DEPTH) throw new ProxyCodecException("nesting deeper than " + MAX_DEPTH);
        for (WireField f : pc.payload) {
            if (f.presentIf != null && !evalCondition(f, o)) continue;
            readField(in, f, o, depth);
        }
    }

    private void readField(Source in, WireField f, Object o, int depth) throws ProxyCodecException {
        Field jf = f.field;
        try {
            switch (f.kind) {
                case ProxyTable.K_BOOL: jf.setBoolean(o, in.u8() != 0); return;
                case ProxyTable.K_BYTE: jf.setByte(o, (byte) in.u8()); return;
                case ProxyTable.K_SHORT: jf.setShort(o, (short) in.u16()); return;
                case ProxyTable.K_CHAR: jf.setChar(o, (char) in.u16()); return;
                case ProxyTable.K_INT: jf.setInt(o, in.i32()); return;
                case ProxyTable.K_FLOAT: jf.setFloat(o, Float.intBitsToFloat(in.i32())); return;
                case ProxyTable.K_LONG: jf.setLong(o, in.i64()); return;
                case ProxyTable.K_DOUBLE: jf.setDouble(o, Double.longBitsToDouble(in.i64())); return;
                case ProxyTable.K_STRING: jf.set(o, readString(in)); return;
                case ProxyTable.K_OBJECT: jf.set(o, readObject(in, f, depth + 1)); return;
                default: jf.set(o, readArray(in, f, depth));
            }
        } catch (IllegalAccessException e) {
            throw new ProxyCodecException("cannot set " + f, e);
        } catch (IllegalArgumentException e) {
            throw new ProxyCodecException("value does not fit " + f + ": " + e.getMessage(), e);
        }
    }

    private Object readArray(Source in, WireField f, int depth) throws ProxyCodecException {
        int n = in.u16();
        if (n == NULL16) return null;
        if (n > MAX_ARRAY) throw new ProxyCodecException(f + ": array count 0x" + Integer.toHexString(n) + " > 0xF000");
        switch (f.kind) {
            case ProxyTable.K_ABOOL: { boolean[] v = new boolean[n]; for (int i = 0; i < n; i++) v[i] = in.u8() != 0; return v; }
            case ProxyTable.K_ABYTE: { byte[] v = new byte[n]; in.bytes(v, n); return v; }
            case ProxyTable.K_ASHORT: { short[] v = new short[n]; for (int i = 0; i < n; i++) v[i] = (short) in.u16(); return v; }
            case ProxyTable.K_ACHAR: { char[] v = new char[n]; for (int i = 0; i < n; i++) v[i] = (char) in.u16(); return v; }
            case ProxyTable.K_AINT: { in.need(4L * n); int[] v = new int[n]; for (int i = 0; i < n; i++) v[i] = in.i32(); return v; }
            case ProxyTable.K_AFLOAT: { in.need(4L * n); float[] v = new float[n]; for (int i = 0; i < n; i++) v[i] = Float.intBitsToFloat(in.i32()); return v; }
            case ProxyTable.K_ALONG: { in.need(8L * n); long[] v = new long[n]; for (int i = 0; i < n; i++) v[i] = in.i64(); return v; }
            case ProxyTable.K_ADOUBLE: { in.need(8L * n); double[] v = new double[n]; for (int i = 0; i < n; i++) v[i] = Double.longBitsToDouble(in.i64()); return v; }
            case ProxyTable.K_ASTRING: {
                Object v = Array.newInstance(f.componentType, n);
                Object[] a = (Object[]) v;
                for (int i = 0; i < n; i++) a[i] = readString(in);
                return v;
            }
            case ProxyTable.K_AOBJECT: {
                Object v = Array.newInstance(f.componentType, n);
                Object[] a = (Object[]) v;
                for (int i = 0; i < n; i++) {
                    Object e = readObject(in, f, depth + 1);
                    if (e != null && !f.componentType.isInstance(e))
                        throw new ProxyCodecException(f + "[" + i + "]: " + e.getClass().getName()
                                + " is not a " + f.componentType.getName());
                    a[i] = e;
                }
                return v;
            }
            default: throw new ProxyCodecException(f + ": unsupported kind");
        }
    }

    private Object readObject(Source in, WireField f, int depth) throws ProxyCodecException {
        int id = in.u16();
        if (id == NULL16) return null;
        if (id >= 0x801) throw new ProxyCodecException((f == null ? "object" : f.toString()) + ": invalid class id " + id);
        ProxyClass pc = table.byId(id);
        if (pc == null) throw new ProxyCodecException((f == null ? "object" : f.toString()) + ": class id " + id + " not registered");
        Object o = newInstance(pc);
        for (WireField h : pc.header) set(h, o, table.newGuid(in.i64()));
        readBody(in, pc, o, depth);
        return o;
    }

    /** Modified UTF-8 -> String (lenient: a malformed byte becomes the char of the same value). */
    static String readString(Source in) throws ProxyCodecException {
        int n = in.u16();
        if (n == NULL16) return null;
        if (n == 0xFF01) {
            long l = in.i32() & 0xFFFFFFFFL;
            if (l > Integer.MAX_VALUE) throw new ProxyCodecException("string length " + l);
            n = (int) l;
        } else if (n >= 0xFF00) throw new ProxyCodecException("invalid string length 0x" + Integer.toHexString(n));
        in.need(n);
        byte[] b = in.buf;
        int p = in.pos, end = p + n;
        char[] cs = new char[n];
        int k = 0;
        while (p < end) {
            int c = b[p] & 0xFF;
            if (c < 0x80) { cs[k++] = (char) c; p++; }
            else if ((c & 0xE0) == 0xC0 && p + 1 < end && (b[p + 1] & 0xC0) == 0x80) {
                cs[k++] = (char) (((c & 0x1F) << 6) | (b[p + 1] & 0x3F));
                p += 2;
            } else if ((c & 0xF0) == 0xE0 && p + 2 < end && (b[p + 1] & 0xC0) == 0x80 && (b[p + 2] & 0xC0) == 0x80) {
                cs[k++] = (char) (((c & 0x0F) << 12) | ((b[p + 1] & 0x3F) << 6) | (b[p + 2] & 0x3F));
                p += 3;
            } else { cs[k++] = (char) c; p++; }
        }
        in.pos = end;
        return new String(cs, 0, k);
    }

    // ================================================================== helpers

    private Object newInstance(ProxyClass pc) throws ProxyCodecException {
        if (!pc.problems.isEmpty()) throw new ProxyCodecException(pc + " has unresolved bindings: " + pc.problems);
        return pc.newInstance();
    }

    private static Object get(WireField f, Object o) throws ProxyCodecException {
        try {
            return f.field.get(o);
        } catch (Exception e) {
            throw new ProxyCodecException("cannot read " + f, e);
        }
    }

    private static void set(WireField f, Object o, Object v) throws ProxyCodecException {
        try {
            f.field.set(o, v);
        } catch (Exception e) {
            throw new ProxyCodecException("cannot set " + f, e);
        }
    }

    private boolean evalCondition(final WireField f, final Object o) throws ProxyCodecException {
        final WireField[] pl = f.owner.payload;
        try {
            return f.presentIf.test(new Condition.Values() {
                public long value(int i) {
                    return intValue(pl[i], o);
                }
            });
        } catch (RuntimeException e) {
            throw new ProxyCodecException("present_if of " + f + ": " + e.getMessage(), e);
        }
    }

    /** Integer view of a primitive field for conditions (boolean = 0/1). */
    static long intValue(WireField w, Object o) {
        try {
            Field jf = w.field;
            switch (w.kind) {
                case ProxyTable.K_BOOL: return jf.getBoolean(o) ? 1 : 0;
                case ProxyTable.K_BYTE: return jf.getByte(o);
                case ProxyTable.K_SHORT: return jf.getShort(o);
                case ProxyTable.K_CHAR: return jf.getChar(o);
                case ProxyTable.K_INT: return jf.getInt(o);
                case ProxyTable.K_LONG: return jf.getLong(o);
                default: throw new IllegalArgumentException("condition reads non-integral field " + w);
            }
        } catch (IllegalAccessException e) {
            throw new IllegalArgumentException("cannot read " + w, e);
        }
    }

    /** Growable little-endian output buffer. */
    public static final class Sink {
        byte[] buf;
        int len;

        public Sink(int cap) { buf = new byte[Math.max(16, cap)]; }

        void ensure(int n) {
            if (len + n > buf.length) {
                byte[] nb = new byte[Math.max(buf.length * 2, len + n)];
                System.arraycopy(buf, 0, nb, 0, len);
                buf = nb;
            }
        }

        void u8(int v) { ensure(1); buf[len++] = (byte) v; }

        void u16(int v) { ensure(2); buf[len++] = (byte) v; buf[len++] = (byte) (v >> 8); }

        void i32(int v) {
            ensure(4);
            buf[len++] = (byte) v; buf[len++] = (byte) (v >> 8); buf[len++] = (byte) (v >> 16); buf[len++] = (byte) (v >> 24);
        }

        void u64(long v) { i32((int) v); i32((int) (v >>> 32)); }

        void bytes(byte[] b, int off, int n) { ensure(n); System.arraycopy(b, off, buf, len, n); len += n; }

        public int length() { return len; }

        public byte[] toByteArray() {
            byte[] r = new byte[len];
            System.arraycopy(buf, 0, r, 0, len);
            return r;
        }
    }

    /** Little-endian input with bounds checks. */
    static final class Source {
        final byte[] buf;
        int pos;
        final int end;

        Source(byte[] b, int off, int len) {
            buf = b;
            pos = off;
            end = off + len;
            if (off < 0 || len < 0 || end > b.length) throw new IllegalArgumentException("bad range");
        }

        int remaining() { return end - pos; }

        void need(long n) throws ProxyCodecException {
            if (n > end - pos) throw new ProxyCodecException("payload truncated: need " + n + " bytes at offset "
                    + pos + ", have " + (end - pos));
        }

        int u8() throws ProxyCodecException { need(1); return buf[pos++] & 0xFF; }

        int u16() throws ProxyCodecException {
            need(2);
            int v = (buf[pos] & 0xFF) | ((buf[pos + 1] & 0xFF) << 8);
            pos += 2;
            return v;
        }

        int i32() throws ProxyCodecException {
            need(4);
            int v = (buf[pos] & 0xFF) | ((buf[pos + 1] & 0xFF) << 8) | ((buf[pos + 2] & 0xFF) << 16) | (buf[pos + 3] << 24);
            pos += 4;
            return v;
        }

        long i64() throws ProxyCodecException {
            long lo = i32() & 0xFFFFFFFFL;
            long hi = i32() & 0xFFFFFFFFL;
            return lo | (hi << 32);
        }

        void bytes(byte[] dst, int n) throws ProxyCodecException {
            need(n);
            System.arraycopy(buf, pos, dst, 0, n);
            pos += n;
        }
    }
}
