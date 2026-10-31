package dfhost.net;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Handshake cryptography of Net::ClientToServerConnection, pinned down from the disassembly
 * (Utils::SHA1Hasher vtable 0x015c76e0: +4 update(ptr, len), +8 final (works on a copy, no reset),
 * +0xc reset; standard SHA-1 constants, padding and big-endian output [O 0x00a8f130..0x00a8f2e0]).
 *
 * <p>Inputs (client application object):
 * <ul>
 * <li>NAME = std::string at application +0xdc (bytes at +0xe0, length at +0xf0) = lobby block B
 *     (0x48) [O 0x00a365b3..0x00a365df]; it is also ConnectionSetupRequest.name;</li>
 * <li>SECRET = std::string at application +0xf8 (bytes at +0xfc, length at +0x10c) = the 40-character
 *     UPPER-case hex SHA-1 of lobby block C (0xcc, the password) [O 0x00a3663e..0x00a366a3 (SHA-1 of
 *     block C), 0x00a8dff0 (hex, 'A'..'F')]; see {@link #secretFromPassword(String)};</li>
 * <li>N = the 16-byte AuthenticationRequest nonce, D = the 20-byte AuthenticationResponse digest,
 *     R = bytes 0..15 of the ConnectionSetupResponse.</li>
 * </ul>
 * Digest and keys [O 0x00a76e40, 0x00a770c0, update order read from the call sequence]:
 * <pre>
 * D             = SHA1(N | SECRET | N | NAME | N)
 * clientRecvKey = SHA1(R | NAME | N | SECRET | D)   (client RC4/Rabbit state at +4, used for dir 0 = receive)
 * clientSendKey = SHA1(R | SECRET | N | NAME | D)   (state at +0x10c (RC4) / +0x60 (Rabbit), dir 1 = send)
 * </pre>
 * The server therefore encrypts with clientRecvKey and decrypts with clientSendKey. The hasher is reset
 * between the two keys (vtable +0xc) [O 0x00a77229..0x00a77236]. Strings are hashed without NUL.
 *
 * <p>{@link Order#SWAPPED} exchanges NAME and SECRET everywhere; it is only a fallback for a live test
 * that disagrees with the observed order.
 */
public final class Handshake {

    /** Hash input order. */
    public enum Order {
        /** As read from the disassembly. */
        OBSERVED,
        /** NAME and SECRET exchanged (fallback only). */
        SWAPPED
    }

    /** Server-side cipher pair. */
    public static final class SessionKeys {
        /** Key the client uses to decrypt = the key the server encrypts with. */
        public final byte[] clientRecvKey;
        /** Key the client encrypts with = the key the server decrypts with. */
        public final byte[] clientSendKey;

        public SessionKeys(byte[] clientRecvKey, byte[] clientSendKey) {
            this.clientRecvKey = clientRecvKey;
            this.clientSendKey = clientSendKey;
        }
    }

    private Handshake() {
    }

    static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static byte[] sha1(byte[] data) {
        return sha1().digest(data);
    }

    /** Upper-case hex as FUN_00a8dff0 prints it. */
    public static String hexUpper(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            int v = x & 0xff;
            sb.append(Character.toUpperCase(Character.forDigit(v >> 4, 16)));
            sb.append(Character.toUpperCase(Character.forDigit(v & 15, 16)));
        }
        return sb.toString();
    }

    /** SECRET for a lobby password (block C): HEX(SHA1(password)), 40 upper-case characters. */
    public static String secretFromPassword(String password) {
        return hexUpper(sha1(TransportPackets.bytes(password)));
    }

    public static byte[] authDigest(byte[] nonce, String secret, String name, Order order) {
        String a = order == Order.OBSERVED ? secret : name;
        String b = order == Order.OBSERVED ? name : secret;
        MessageDigest md = sha1();
        md.update(nonce, 0, 16);
        md.update(TransportPackets.bytes(a));
        md.update(nonce, 0, 16);
        md.update(TransportPackets.bytes(b));
        // [live test 2026-10-20] the real client's digest is SHA1(N | SECRET | N | NAME | N): brute-forced from an
        // observed nonce/digest pair with Source/tools/find_auth_formula.py (the pseudocode reading missed the
        // trailing nonce update).
        md.update(nonce, 0, 16);
        return md.digest();
    }

    public static SessionKeys deriveKeys(byte[] response60or16, String name, String secret, byte[] nonce, byte[] digest,
            Order order) {
        String first = order == Order.OBSERVED ? name : secret;
        String second = order == Order.OBSERVED ? secret : name;
        byte[] recv = key(response60or16, first, nonce, second, digest);
        byte[] send = key(response60or16, second, nonce, first, digest);
        return new SessionKeys(recv, send);
    }

    private static byte[] key(byte[] r, String s1, byte[] nonce, String s2, byte[] digest) {
        MessageDigest md = sha1();
        md.update(r, 0, 16);
        md.update(TransportPackets.bytes(s1));
        md.update(nonce, 0, 16);
        md.update(TransportPackets.bytes(s2));
        md.update(digest, 0, 20);
        return md.digest();
    }

    /** The cipher the client installs for a 20-byte key (byte 1 bit 0 of the response). */
    public static Mangler.Cipher newCipher(boolean rabbit, byte[] key20) {
        return rabbit ? Rabbit.sfmiddleware(key20) : new RC4(key20);
    }

    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"handshake"});
    }
}
