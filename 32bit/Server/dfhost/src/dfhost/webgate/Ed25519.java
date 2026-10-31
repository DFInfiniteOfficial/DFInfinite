package dfhost.webgate;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * [server identity 2026-10-23, Source/notes/server_identity.md] Ed25519 (RFC 8032) for Java 6/8, which has no Ed25519 of its
 * own: the textbook algorithm on extended twisted-Edwards coordinates with BigInteger, a line-by-line port of
 * Source/patcher/ed25519.py (the launcher's verifier). Used by the web gate to SIGN this server's content manifest with this
 * server's own key (ServerKey); not constant time - signing happens on the server only, verification is public.
 * Checked against the RFC 8032 7.1 vectors (Ed25519Test) and against the Python verifier (test_delivery GateTests).
 */
public final class Ed25519 {

    private Ed25519() {
    }

    static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    static final BigInteger Q = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
    static final BigInteger TWO = BigInteger.valueOf(2);
    static final BigInteger D = BigInteger.valueOf(-121665).multiply(inv(BigInteger.valueOf(121666))).mod(P);
    static final BigInteger I = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    static final BigInteger[] B;
    static final BigInteger[] ZERO = {BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO};

    static {
        BigInteger by = BigInteger.valueOf(4).multiply(inv(BigInteger.valueOf(5))).mod(P);
        BigInteger bx = xrecover(by, 0);
        B = new BigInteger[] {bx, by, BigInteger.ONE, bx.multiply(by).mod(P)};
    }

    static BigInteger inv(BigInteger x) {
        return x.modPow(P.subtract(TWO), P);
    }

    static BigInteger xrecover(BigInteger y, int sign) {
        if (y.compareTo(P) >= 0) {
            return null;
        }
        BigInteger y2 = y.multiply(y);
        BigInteger xx = y2.subtract(BigInteger.ONE).multiply(inv(D.multiply(y2).add(BigInteger.ONE))).mod(P);
        if (xx.signum() == 0) {
            return sign != 0 ? null : BigInteger.ZERO;
        }
        BigInteger x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0) {
            x = x.multiply(I).mod(P);
        }
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0) {
            return null;
        }
        if (x.testBit(0) != (sign == 1)) {
            x = P.subtract(x);
        }
        return x;
    }

    static BigInteger[] add(BigInteger[] p, BigInteger[] q) {
        BigInteger a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0])).mod(P);
        BigInteger b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P);
        BigInteger c = TWO.multiply(p[3]).multiply(q[3]).multiply(D).mod(P);
        BigInteger d = TWO.multiply(p[2]).multiply(q[2]).mod(P);
        BigInteger e = b.subtract(a), f = d.subtract(c), g = d.add(c), h = b.add(a);
        return new BigInteger[] {e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P)};
    }

    static BigInteger[] mul(BigInteger s, BigInteger[] p) {
        BigInteger[] q = ZERO;
        while (s.signum() > 0) {
            if (s.testBit(0)) {
                q = add(q, p);
            }
            p = add(p, p);
            s = s.shiftRight(1);
        }
        return q;
    }

    static boolean equal(BigInteger[] p, BigInteger[] q) {
        return p[0].multiply(q[2]).subtract(q[0].multiply(p[2])).mod(P).signum() == 0
                && p[1].multiply(q[2]).subtract(q[1].multiply(p[2])).mod(P).signum() == 0;
    }

    static byte[] le(BigInteger v, int n) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[n];
        for (int i = 0; i < n && i < be.length; i++) {
            out[i] = be[be.length - 1 - i];
        }
        return out;
    }

    static BigInteger fromLe(byte[] b, int off, int len) {
        byte[] be = new byte[len + 1];
        for (int i = 0; i < len; i++) {
            be[len - i] = b[off + i];
        }
        return new BigInteger(be);
    }

    static byte[] compress(BigInteger[] p) {
        BigInteger zi = inv(p[2]);
        BigInteger x = p[0].multiply(zi).mod(P), y = p[1].multiply(zi).mod(P);
        if (x.testBit(0)) {
            y = y.setBit(255);
        }
        return le(y, 32);
    }

    static BigInteger[] decompress(byte[] s) {
        if (s.length != 32) {
            return null;
        }
        BigInteger y = fromLe(s, 0, 32);
        int sign = y.testBit(255) ? 1 : 0;
        y = y.clearBit(255);
        BigInteger x = xrecover(y, sign);
        if (x == null) {
            return null;
        }
        return new BigInteger[] {x, y, BigInteger.ONE, x.multiply(y).mod(P)};
    }

    static byte[] sha512(byte[]... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            for (byte[] p : parts) {
                md.update(p);
            }
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static BigInteger h(byte[]... parts) {
        return fromLe(sha512(parts), 0, 64).mod(Q);
    }

    static BigInteger[] expand(byte[] seed, byte[][] prefixOut) {
        if (seed.length != 32) {
            throw new IllegalArgumentException("Ed25519 seed must be 32 bytes");
        }
        byte[] hh = sha512(seed);
        BigInteger a = fromLe(hh, 0, 32);
        a = a.and(BigInteger.ONE.shiftLeft(254).subtract(BigInteger.valueOf(8))).setBit(254);
        byte[] prefix = new byte[32];
        System.arraycopy(hh, 32, prefix, 0, 32);
        prefixOut[0] = prefix;
        return new BigInteger[] {a};
    }

    public static byte[] publicKey(byte[] seed) {
        byte[][] pre = new byte[1][];
        BigInteger a = expand(seed, pre)[0];
        return compress(mul(a, B));
    }

    public static byte[] sign(byte[] seed, byte[] msg) {
        byte[][] pre = new byte[1][];
        BigInteger a = expand(seed, pre)[0];
        byte[] pub = compress(mul(a, B));
        BigInteger r = h(pre[0], msg);
        byte[] rs = compress(mul(r, B));
        BigInteger s = r.add(h(rs, pub, msg).multiply(a)).mod(Q);
        byte[] out = new byte[64];
        System.arraycopy(rs, 0, out, 0, 32);
        System.arraycopy(le(s, 32), 0, out, 32, 32);
        return out;
    }

    public static boolean verify(byte[] pub, byte[] msg, byte[] sig) {
        if (pub == null || sig == null || pub.length != 32 || sig.length != 64) {
            return false;
        }
        BigInteger[] a = decompress(pub);
        byte[] rb = new byte[32];
        System.arraycopy(sig, 0, rb, 0, 32);
        BigInteger[] r = decompress(rb);
        if (a == null || r == null) {
            return false;
        }
        BigInteger s = fromLe(sig, 32, 32);
        if (s.compareTo(Q) >= 0) {
            return false;
        }
        BigInteger hv = h(rb, pub, msg);
        return equal(mul(s, B), add(r, mul(hv, a)));
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    public static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** RFC 8032 7.1 tests 1 + 2; java -cp ... dfhost.webgate.Ed25519 */
    public static void main(String[] args) {
        String[][] v = {
            {"9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
             "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", "",
             "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"},
            {"4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
             "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c", "72",
             "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"}};
        boolean ok = true;
        for (String[] t : v) {
            byte[] sk = unhex(t[0]), msg = unhex(t[2]);
            ok &= hex(publicKey(sk)).equals(t[1]);
            ok &= hex(sign(sk, msg)).equals(t[3]);
            ok &= verify(unhex(t[1]), msg, unhex(t[3]));
            byte[] bad = unhex(t[3]);
            bad[63] ^= 1;
            ok &= !verify(unhex(t[1]), msg, bad);
        }
        System.out.println(ok ? "ED25519 OK" : "ED25519 FAIL");
        if (!ok) {
            System.exit(1);
        }
    }
}
