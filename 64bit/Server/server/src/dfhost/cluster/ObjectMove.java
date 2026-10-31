package dfhost.cluster;

/**
 * [positions pass 2, 2026-10-21] Cross-host engine-object movement feed between our node hosts (not a client
 * record). In the cluster every node shared the Engine nodes' scene graph; here each host keeps its own sensor index,
 * so a host that applies a move to an engine object (bog 1025 / gng 1037 from its Java, the client's 20483 exx, or
 * the position multicast) forwards it to the other node hosts holding a copy of that object (AI node -> GameLogic for
 * monsters, GameLogic -> AI node for players). The receiving index applies it by engine GUID; the engine GUID of a
 * monster's mesh is (ownerNode, objectSpace, 10003) on each host, so the receiver also tries its own node id with the
 * same object space / object id. See notes/position_replication.md section 6.
 *
 * <p>NodeLink frame: proxyId {@link #TYPE} (not a proxy class id), src = the engine GUID on the sending host,
 * dst = (targetNode, 0, 0). Payload 28 bytes little-endian: x, y, z (metres) then the rotation quaternion x, y, z, w.
 */
public final class ObjectMove {
    private ObjectMove() {}

    /** Frame type: outside the proxy id range 2..1868 and below the u16 half used by nothing else. */
    public static final int TYPE = 0x7F01;
    public static final int LENGTH = 28;

    public static byte[] encode(float x, float y, float z, float qx, float qy, float qz, float qw) {
        byte[] b = new byte[LENGTH];
        PosData.putInt(b, 0, Float.floatToRawIntBits(x));
        PosData.putInt(b, 4, Float.floatToRawIntBits(y));
        PosData.putInt(b, 8, Float.floatToRawIntBits(z));
        PosData.putInt(b, 12, Float.floatToRawIntBits(qx));
        PosData.putInt(b, 16, Float.floatToRawIntBits(qy));
        PosData.putInt(b, 20, Float.floatToRawIntBits(qz));
        PosData.putInt(b, 24, Float.floatToRawIntBits(qw));
        return b;
    }

    /** Returns {x, y, z, qx, qy, qz, qw}. */
    public static float[] decode(byte[] b) {
        if (b == null || b.length != LENGTH) throw new IllegalArgumentException("ObjectMove payload must be " + LENGTH + " bytes");
        float[] f = new float[7];
        for (int i = 0; i < 7; i++) f[i] = Float.intBitsToFloat(PosData.getInt(b, 4 * i));
        return f;
    }
}
