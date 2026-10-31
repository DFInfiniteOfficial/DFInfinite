package dfhost.cluster;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyCodecException;

/**
 * The GameLogic's position multicast record, as the native SFJNStub.sendMCPosUpdates built it
 * (sfmiddleware.dll: JNI stub FUN_00a5de90 -> FUN_00a64790, see notes/position_replication.md).
 *
 * <p>Native encoding [O 0x00a64790]: one Net::Packet of type 1 (PosData) per array entry,
 * {@code FUN_00a822e0(pkt, 1, 0x25, &senderGuid, &subscriberGuid[i])}: source = the subscription manager's GUID
 * (jnw, (G,8,4)), destination = jLW[i] (the client-side copy of the state object, or a multicast group GUID on
 * pseudo-node 65529). Payload, 37 bytes, little-endian, in the order the JNI arrays are passed:
 * <pre>
 *   +0x00 u8   vT   ObjectStopped          (jLX)
 *   +0x01 i32  vS   PhysicsStepNumber      (jLZ)
 *   +0x05 i32  fdQ  type class of the mover (jLY; jcj.EO(resource type): 0..4)
 *   +0x09 i32  vU   x, 16.16 fixed point   (jMa)
 *   +0x0d i32  vV   y                      (jMb)
 *   +0x11 i32  vW   z                      (jMc)
 *   +0x15 f32  vX   rotation x             (jMd)
 *   +0x19 f32  vY   rotation y             (jMe)
 *   +0x1d f32  vZ   rotation z             (jMf)
 *   +0x21 f32  wa   rotation w             (jMg)
 * </pre>
 * The packet is queued on the middleware's outgoing list (+0x138) like any other record; in the cluster it
 * travelled to the Frontend, which turned it into the client's form.
 *
 * <p>Client form: the client's dispatcher FUN_00a76a20 handles type 1 by decoding the Frontend's delta-compressed
 * stream (FUN_00a758e0, per-destination state) into proxy <b>404 jwu</b> (Java 11079
 * SFSystemSubscriptionPositionUpdateMessage: {@code vS, lN, jTC:ess{vT, fAe, fAf, fAg, fAk, fAh, fAi, fAj}}) and
 * routes that to the destination GUID (FUN_00a784d0 -> FUN_00a85190). The Java receiver (bdf case 11079) turns it
 * into the positional-data property with {@code jwu.bVC()}. Our Frontend sends the 404 record directly (uncompressed,
 * exact quaternion, lN = fdQ); the compressed type-1 form is documented in the note but not produced.
 */
public final class PosData {
    private PosData() {}

    /** Transport packet type of the native record. */
    public static final int TYPE = 1;
    /** Native payload size (0x25). */
    public static final int LENGTH = 37;
    /** Proxy id of the client-side message (jwu, Java 11079) and of its payload object (ess). */
    public static final int JWU = 404, ESS = 405;
    /** Size of the jwu payload we build: jse(1) + vS(4) + lN(4) + u16 class id + ess(1 + 7*4). */
    public static final int JWU_LENGTH = 1 + 4 + 4 + 2 + 1 + 28;

    /** One decoded entry. */
    public static final class Entry {
        public boolean stopped;
        public int step, typeClass, px, py, pz;
        public float rx, ry, rz, rw;

        public float x() { return px / 65536f; }
        public float y() { return py / 65536f; }
        public float z() { return pz / 65536f; }

        public String toString() {
            return "pos{step=" + step + " type=" + typeClass + " stopped=" + stopped + " at [" + x() + "," + y() + "," + z()
                    + "] rot [" + rx + "," + ry + "," + rz + "," + rw + "]}";
        }
    }

    // ------------------------------------------------------------------ native 37-byte form

    public static byte[] encode(boolean vT, int vS, int fdQ, int vU, int vV, int vW, float vX, float vY, float vZ, float wa) {
        byte[] b = new byte[LENGTH];
        b[0] = (byte) (vT ? 1 : 0);
        putInt(b, 1, vS);
        putInt(b, 5, fdQ);
        putInt(b, 9, vU);
        putInt(b, 13, vV);
        putInt(b, 17, vW);
        putInt(b, 21, Float.floatToRawIntBits(vX));
        putInt(b, 25, Float.floatToRawIntBits(vY));
        putInt(b, 29, Float.floatToRawIntBits(vZ));
        putInt(b, 33, Float.floatToRawIntBits(wa));
        return b;
    }

    public static Entry decode(byte[] b) {
        if (b == null || b.length != LENGTH) {
            throw new IllegalArgumentException("PosData payload must be " + LENGTH + " bytes, got " + (b == null ? -1 : b.length));
        }
        Entry e = new Entry();
        e.stopped = b[0] != 0;
        e.step = getInt(b, 1);
        e.typeClass = getInt(b, 5);
        e.px = getInt(b, 9);
        e.py = getInt(b, 13);
        e.pz = getInt(b, 17);
        e.rx = Float.intBitsToFloat(getInt(b, 21));
        e.ry = Float.intBitsToFloat(getInt(b, 25));
        e.rz = Float.intBitsToFloat(getInt(b, 29));
        e.rw = Float.intBitsToFloat(getInt(b, 33));
        return e;
    }

    // ------------------------------------------------------------------ client form: proxy 404 jwu

    /**
     * The proxy payload of a 404 jwu carrying this entry, as ProxyCodec would write it (proxy_wire_fields.csv rows
     * 404: jse:Z, vS:I, lN:I, jTC:Less; and 405: vT:Z, fAe, fAf, fAg:I, fAk, fAh, fAi, fAj:F; nested objects carry
     * their u16 class id first, proxy_serialization_rules.md 2.5). The header GUIDs travel in the record header.
     */
    public static byte[] toJwuPayload(Entry e) {
        byte[] b = new byte[JWU_LENGTH];
        int o = 0;
        b[o++] = 0;                                   // jse (SFMessageBase flag; the native converter writes 0)
        putInt(b, o, e.step); o += 4;                 // vS PhysicsStepNumber
        putInt(b, o, e.typeClass); o += 4;            // lN ResourceType class (the compressed stream sent -1 here)
        b[o++] = (byte) ESS; b[o++] = (byte) (ESS >> 8);
        b[o++] = (byte) (e.stopped ? 1 : 0);          // ess.vT
        putInt(b, o, e.px); o += 4;                   // fAe
        putInt(b, o, e.py); o += 4;                   // fAf
        putInt(b, o, e.pz); o += 4;                   // fAg
        putInt(b, o, Float.floatToRawIntBits(e.rw)); o += 4;   // fAk = rw
        putInt(b, o, Float.floatToRawIntBits(e.rx)); o += 4;   // fAh = rx
        putInt(b, o, Float.floatToRawIntBits(e.ry)); o += 4;   // fAi = ry
        putInt(b, o, Float.floatToRawIntBits(e.rz)); o += 4;   // fAj = rz
        return b;
    }

    /** Same as {@link #toJwuPayload(Entry)} straight from the native payload. */
    public static byte[] toJwuPayload(byte[] nativePayload) {
        return toJwuPayload(decode(nativePayload));
    }

    /** The Java jwu object a receiving node host hands to its Java (what the client's native did in FUN_00a76a20). */
    public static Object toJwu(ProxyCodec codec, byte[] nativePayload, long src, long dst) throws ProxyCodecException {
        byte[] p = toJwuPayload(nativePayload);
        return codec.decode(JWU, p, 0, p.length, src, dst);
    }

    // ------------------------------------------------------------------ helpers

    static void putInt(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24);
    }

    static int getInt(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    // ------------------------------------------------------------------ self test

    private static int passed, failed;

    private static void check(String what, boolean ok) {
        if (ok) passed++; else { failed++; System.out.println("  FAIL " + what); }
    }

    /**
     * {@code java -cp classes;test1048.jar dfhost.cluster.PosData}: layout, round trip, and the jwu payload against
     * ProxyCodec on the real game classes (jwu / ess / mq via jwu.bVC()).
     */
    public static void main(String[] args) throws Exception {
        // 1. native layout, byte for byte
        byte[] n = encode(true, 0x01020304, 2, 0x00112233, -65536, 0x7fffffff, 0.5f, -1f, 0.25f, 1f);
        check("length 37", n.length == LENGTH);
        check("vT at +0", n[0] == 1);
        check("vS at +1 LE", (n[1] & 0xff) == 4 && (n[2] & 0xff) == 3 && (n[3] & 0xff) == 2 && (n[4] & 0xff) == 1);
        check("fdQ at +5", getInt(n, 5) == 2);
        check("vU at +9", getInt(n, 9) == 0x00112233);
        check("vV at +13", getInt(n, 13) == -65536);
        check("vW at +17", getInt(n, 17) == 0x7fffffff);
        check("vX at +21", Float.intBitsToFloat(getInt(n, 21)) == 0.5f);
        check("vY at +25", Float.intBitsToFloat(getInt(n, 25)) == -1f);
        check("vZ at +29", Float.intBitsToFloat(getInt(n, 29)) == 0.25f);
        check("wa at +33", Float.intBitsToFloat(getInt(n, 33)) == 1f);
        Entry e = decode(n);
        check("round trip", e.stopped && e.step == 0x01020304 && e.typeClass == 2 && e.px == 0x00112233 && e.py == -65536
                && e.pz == 0x7fffffff && e.rx == 0.5f && e.ry == -1f && e.rz == 0.25f && e.rw == 1f);
        check("y() fixed point", e.y() == -1f);
        boolean threw = false;
        try { decode(new byte[36]); } catch (IllegalArgumentException x) { threw = true; }
        check("wrong length rejected", threw);

        // 2. jwu payload equals what ProxyCodec writes for a real jwu built from the same mq
        ProxyCodec codec = new ProxyCodec(dfhost.proxy.ProxyTable.loadDefault());
        dfhost.proxy.ProxyTable.ProxyClass jwuClass = codec.table().byId(JWU);
        check("proxy 404 is jwu", jwuClass != null && "jwu".equals(jwuClass.className) && jwuClass.javaMessageId == 11079);
        check("proxy 405 is ess", codec.table().byId(ESS) != null && "ess".equals(codec.table().byId(ESS).className));
        long src = new spenefett.util.SFGUID(300, 8, 4).getGUID(), dst = new spenefett.util.SFGUID(1024, 1102096, 10003).getGUID();
        Object jwu = jwuClass.newInstance();
        set(jwu, "gO", new spenefett.util.SFGUID(src));
        set(jwu, "vj", new spenefett.util.SFGUID(dst));
        set(jwu, "vS", Integer.valueOf(0x01020304));
        set(jwu, "lN", Integer.valueOf(2));
        Class<?> mqClass = Class.forName("mq");
        java.lang.reflect.Constructor<?> mqCtor = mqClass.getDeclaredConstructor(int.class, int.class, int.class, int.class,
                float.class, float.class, float.class, float.class, boolean.class);
        mqCtor.setAccessible(true);
        Object mq = mqCtor.newInstance(0x01020304, 0x00112233, -65536, 0x7fffffff, 0.5f, -1f, 0.25f, 1f, true);
        java.lang.reflect.Method essI = Class.forName("ess").getDeclaredMethod("i", mqClass);
        essI.setAccessible(true);
        set(jwu, "jTC", essI.invoke(null, mq));
        ProxyCodec.Encoded enc = codec.encode(jwu);
        byte[] ours = toJwuPayload(n);
        check("jwu payload length " + JWU_LENGTH, ours.length == JWU_LENGTH && enc.payload.length == JWU_LENGTH);
        check("jwu payload equals ProxyCodec's (" + hex(enc.payload) + ")", java.util.Arrays.equals(ours, enc.payload));
        check("header guids", enc.src() == src && enc.dst() == dst);

        // 3. decode our payload with the codec and run the client's conversion jwu.bVC() -> ckd.dHj (mq)
        Object back = toJwu(codec, n, src, dst);
        check("decodes to jwu", back != null && "jwu".equals(back.getClass().getName()));
        check("jwu.vS", ((Integer) get(back, "vS")).intValue() == 0x01020304);
        check("jwu.lN", ((Integer) get(back, "lN")).intValue() == 2);
        check("jwu header dst", ((spenefett.gamelogic.message.SFMessageBase) back).alC().getGUID() == dst);
        java.lang.reflect.Method bVC = back.getClass().getDeclaredMethod("bVC");
        bVC.setAccessible(true);
        Object ckd = bVC.invoke(back);
        Object mq2 = get(ckd, "dHj");
        check("mq.vS", ((Integer) get(mq2, "vS")).intValue() == 0x01020304);
        check("mq.vT", ((Boolean) get(mq2, "vT")).booleanValue());
        check("mq.vU/vV/vW", ((Integer) get(mq2, "vU")).intValue() == 0x00112233 && ((Integer) get(mq2, "vV")).intValue() == -65536
                && ((Integer) get(mq2, "vW")).intValue() == 0x7fffffff);
        check("mq.vX/vY/vZ/wa", ((Float) get(mq2, "vX")).floatValue() == 0.5f && ((Float) get(mq2, "vY")).floatValue() == -1f
                && ((Float) get(mq2, "vZ")).floatValue() == 0.25f && ((Float) get(mq2, "wa")).floatValue() == 1f);
        java.lang.reflect.Method jH = mqClass.getDeclaredMethod("jH");
        jH.setAccessible(true);
        spenefett.util.SFVector3 v = (spenefett.util.SFVector3) jH.invoke(mq2);
        check("mq.jH() = position in metres", v.x == 0x00112233 / 65536f && v.y == -1f);
        System.out.println("PosData self test: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static java.lang.reflect.Field field(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f; } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(o.getClass().getName() + "." + name);
    }

    private static void set(Object o, String name, Object v) throws Exception { field(o, name).set(o, v); }

    private static Object get(Object o, String name) throws Exception { return field(o, name).get(o); }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x ", x & 0xff));
        return sb.toString().trim();
    }
}
