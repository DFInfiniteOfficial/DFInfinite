package dfhost.net;

/**
 * Standard RC4 (KSA + PRGA, no discarded prefix), as Utils::StreamCipherRC4 in sfmiddleware.dll:
 * KSA with key[i % keylen] over the 20-byte session key [O 0x00a99b60], PRGA i++, j += S[i], swap,
 * out ^= S[S[i] + S[j]] [O 0x00a99d00]. BufferManglerCipher&lt;StreamCipherRC4&gt; keeps two independent
 * states, one per direction [O 0x00a77a80].
 */
public final class RC4 implements Mangler.Cipher {
    private final byte[] s = new byte[256];
    private int i;
    private int j;

    public RC4(byte[] key) {
        if (key == null || key.length == 0) {
            throw new IllegalArgumentException("RC4 key must not be empty");
        }
        for (int k = 0; k < 256; k++) {
            s[k] = (byte) k;
        }
        int jj = 0;
        for (int k = 0; k < 256; k++) {
            jj = (jj + (s[k] & 0xff) + (key[k % key.length] & 0xff)) & 0xff;
            byte t = s[k];
            s[k] = s[jj];
            s[jj] = t;
        }
        i = 0;
        j = 0;
    }

    public void process(byte[] b, int off, int len) {
        for (int k = off; k < off + len; k++) {
            i = (i + 1) & 0xff;
            j = (j + (s[i] & 0xff)) & 0xff;
            byte t = s[i];
            s[i] = s[j];
            s[j] = t;
            b[k] ^= s[((s[i] & 0xff) + (s[j] & 0xff)) & 0xff];
        }
    }

    public String name() {
        return "RC4";
    }

    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"rc4"});
    }
}
