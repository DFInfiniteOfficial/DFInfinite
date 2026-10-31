package dfhost.net;

/**
 * The Rabbit stream cipher (eSTREAM / RFC 4503), plus the variant implemented by
 * Utils::StreamCipherRabbit in sfmiddleware.dll.
 *
 * <p>Standard mode ({@link #standard(byte[])}, {@link #standard(byte[], byte[])}) reproduces the published
 * test vectors (see {@link SelfTest}).
 *
 * <p>DLL mode ({@link #sfmiddleware(byte[])}), all observed in the disassembly:
 * <ul>
 * <li>no IV setup: the per-direction state is only x[8], c[8], carry, a 16-byte keystream buffer and its
 *     fill counter (0x5c bytes with the vtable) [O 0x00a9a190, 0x00a9a230];</li>
 * <li>the 20-byte SHA-1 session key is folded to 16 bytes: k[i &amp; 15] ^= key[i % len] for
 *     i &lt; max(16, len), i.e. k[0..3] = key[0..3] ^ key[16..19], k[4..15] = key[4..15] [O 0x00a9a190];</li>
 * <li>x/c initialisation, next-state, g function and the 16-byte extraction are standard [O 0x00a9a090,
 *     0x00a99d80, 0x00a9a230];</li>
 * <li><b>deviation 1</b>: after the four setup iterations the counters are mixed with counters, not with
 *     the state: c4..c7 ^= c0..c3, then c0..c3 ^= c4..c7 (standard is c[i] ^= x[(i+4) &amp; 7])
 *     [O 0x00a9a15b..0x00a9a188];</li>
 * <li><b>deviation 2</b>: a keystream block is extracted from the current state and the state is advanced
 *     afterwards, so block 0 comes from the state right after key setup (standard advances first)
 *     [O 0x00a9a230: extract, memcpy, then FUN_00a99d80].</li>
 * </ul>
 */
public final class Rabbit implements Mangler.Cipher {
    private static final int[] A = {0x4D34D34D, 0xD34D34D3, 0x34D34D34, 0x4D34D34D,
        0xD34D34D3, 0x34D34D34, 0x4D34D34D, 0xD34D34D3};

    private final int[] x = new int[8];
    private final int[] c = new int[8];
    private int carry;
    private final byte[] ks = new byte[16];
    private int ksUsed = 16;
    private final boolean extractBeforeAdvance;
    private final String name;

    private Rabbit(byte[] key16, boolean dllCounterMix, boolean extractBeforeAdvance, String name) {
        if (key16.length != 16) {
            throw new IllegalArgumentException("Rabbit key must be 16 bytes");
        }
        this.extractBeforeAdvance = extractBeforeAdvance;
        this.name = name;
        keySetup(key16, dllCounterMix);
    }

    /** Standard Rabbit, key only (RFC 4503 A.1). */
    public static Rabbit standard(byte[] key16) {
        return new Rabbit(key16, false, false, "Rabbit");
    }

    /** Standard Rabbit with the 64-bit IV setup (RFC 4503 A.2). */
    public static Rabbit standard(byte[] key16, byte[] iv8) {
        Rabbit r = new Rabbit(key16, false, false, "Rabbit+IV");
        r.ivSetup(iv8);
        return r;
    }

    /** Fold of an arbitrary-length key to 16 bytes, as FUN_00a9a190. */
    public static byte[] foldKey(byte[] key) {
        byte[] k = new byte[16];
        int n = Math.max(16, key.length);
        for (int i = 0; i < n; i++) {
            k[i & 15] ^= key[i % key.length];
        }
        return k;
    }

    /** The cipher exactly as the client builds it from a 20-byte session key. */
    public static Rabbit sfmiddleware(byte[] key) {
        return new Rabbit(foldKey(key), true, true, "Rabbit(sfmiddleware)");
    }

    /** Fully configurable instance, for experiments if a live test disagrees with the observed variant. */
    public static Rabbit custom(byte[] key16, boolean dllCounterMix, boolean extractBeforeAdvance) {
        return new Rabbit(key16, dllCounterMix, extractBeforeAdvance, "Rabbit(custom " + dllCounterMix + "," + extractBeforeAdvance + ")");
    }

    private static int rotl(int v, int n) {
        return (v << n) | (v >>> (32 - n));
    }

    private static int le(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    private void keySetup(byte[] key, boolean dllCounterMix) {
        int k0 = le(key, 0);
        int k1 = le(key, 4);
        int k2 = le(key, 8);
        int k3 = le(key, 12);
        x[0] = k0;
        x[2] = k1;
        x[4] = k2;
        x[6] = k3;
        x[1] = (k3 << 16) | (k2 >>> 16);
        x[3] = (k0 << 16) | (k3 >>> 16);
        x[5] = (k1 << 16) | (k0 >>> 16);
        x[7] = (k2 << 16) | (k1 >>> 16);
        c[0] = rotl(k2, 16);
        c[2] = rotl(k3, 16);
        c[4] = rotl(k0, 16);
        c[6] = rotl(k1, 16);
        c[1] = (k0 & 0xFFFF0000) | (k1 & 0xFFFF);
        c[3] = (k1 & 0xFFFF0000) | (k2 & 0xFFFF);
        c[5] = (k2 & 0xFFFF0000) | (k3 & 0xFFFF);
        c[7] = (k3 & 0xFFFF0000) | (k0 & 0xFFFF);
        carry = 0;
        for (int i = 0; i < 4; i++) {
            nextState();
        }
        if (dllCounterMix) {
            for (int i = 0; i < 4; i++) {
                c[i + 4] ^= c[i];
            }
            for (int i = 0; i < 4; i++) {
                c[i] ^= c[i + 4];
            }
        } else {
            for (int i = 0; i < 8; i++) {
                c[i] ^= x[(i + 4) & 7];
            }
        }
    }

    private void ivSetup(byte[] iv) {
        if (iv.length != 8) {
            throw new IllegalArgumentException("Rabbit IV must be 8 bytes");
        }
        int i0 = le(iv, 0);
        int i2 = le(iv, 4);
        int i1 = (i0 >>> 16) | (i2 & 0xFFFF0000);
        int i3 = (i2 << 16) | (i0 & 0x0000FFFF);
        c[0] ^= i0;
        c[1] ^= i1;
        c[2] ^= i2;
        c[3] ^= i3;
        c[4] ^= i0;
        c[5] ^= i1;
        c[6] ^= i2;
        c[7] ^= i3;
        for (int i = 0; i < 4; i++) {
            nextState();
        }
    }

    private static int g(int u) {
        long v = u & 0xffffffffL;
        long sq = v * v;
        return (int) (sq ^ (sq >>> 32));
    }

    private void nextState() {
        for (int i = 0; i < 8; i++) {
            int old = c[i];
            c[i] = c[i] + A[i] + carry;
            carry = (c[i] & 0xffffffffL) < (old & 0xffffffffL) ? 1 : 0;
        }
        int[] gg = new int[8];
        for (int i = 0; i < 8; i++) {
            gg[i] = g(x[i] + c[i]);
        }
        x[0] = gg[0] + rotl(gg[7], 16) + rotl(gg[6], 16);
        x[1] = gg[1] + rotl(gg[0], 8) + gg[7];
        x[2] = gg[2] + rotl(gg[1], 16) + rotl(gg[0], 16);
        x[3] = gg[3] + rotl(gg[2], 8) + gg[1];
        x[4] = gg[4] + rotl(gg[3], 16) + rotl(gg[2], 16);
        x[5] = gg[5] + rotl(gg[4], 8) + gg[3];
        x[6] = gg[6] + rotl(gg[5], 16) + rotl(gg[4], 16);
        x[7] = gg[7] + rotl(gg[6], 8) + gg[5];
    }

    private void extract() {
        putLe(ks, 0, x[0] ^ (x[5] >>> 16) ^ (x[3] << 16));
        putLe(ks, 4, x[2] ^ (x[7] >>> 16) ^ (x[5] << 16));
        putLe(ks, 8, x[4] ^ (x[1] >>> 16) ^ (x[7] << 16));
        putLe(ks, 12, x[6] ^ (x[3] >>> 16) ^ (x[1] << 16));
    }

    private static void putLe(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    private void nextBlock() {
        if (extractBeforeAdvance) {
            extract();
            nextState();
        } else {
            nextState();
            extract();
        }
        ksUsed = 0;
    }

    public void process(byte[] b, int off, int len) {
        for (int k = off; k < off + len; k++) {
            if (ksUsed == 16) {
                nextBlock();
            }
            b[k] ^= ks[ksUsed++];
        }
    }

    /** Next {@code n} keystream bytes (advances the cipher). */
    public byte[] keystream(int n) {
        byte[] z = new byte[n];
        process(z, 0, n);
        return z;
    }

    public String name() {
        return name;
    }

    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"rabbit"});
    }
}
