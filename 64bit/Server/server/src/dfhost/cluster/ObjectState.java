package dfhost.cluster;

/** Host-only scene-index snapshot. Empty payload removes a remote replica; never sent to clients. */
public final class ObjectState {
    public static final int TYPE = 0x7F02;
    public static final int LENGTH = 48;
    private ObjectState() { }
    public static byte[] encode(long owner, long requester, int type, float[] transform) {
        byte[] b = new byte[LENGTH];
        putLong(b, 0, owner); putLong(b, 8, requester); PosData.putInt(b, 16, type);
        for (int i = 0; i < 7; i++) PosData.putInt(b, 20 + i * 4, Float.floatToRawIntBits(transform[i]));
        return b;
    }
    private static void putLong(byte[] b, int at, long value) {
        PosData.putInt(b, at, (int)value); PosData.putInt(b, at + 4, (int)(value >>> 32));
    }
    public static long getLong(byte[] b, int at) {
        return (PosData.getInt(b, at) & 0xFFFFFFFFL) | ((long)PosData.getInt(b, at + 4) << 32);
    }
    public static int resourceType(byte[] b) { return PosData.getInt(b, 16); }
    public static float[] transform(byte[] b) {
        if (b.length != LENGTH) throw new IllegalArgumentException("Invalid ObjectState length");
        byte[] t = new byte[ObjectMove.LENGTH]; System.arraycopy(b, 20, t, 0, t.length);
        return ObjectMove.decode(t);
    }
}
