package df64;

import dfhost.net.Handshake;
import dfhost.net.Mangler;
import dfhost.net.QuickLZ;
import dfhost.net.RC4;
import dfhost.net.Rabbit;
import dfhost.net.Record;
import dfhost.net.RecordCodec;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Reference side of rebuild64\native\middleware\net_tests.cpp: the same deterministic inputs run through the dfhost
 * reference classes (rebuild64\server\classes, the codec that interoperated with the real 32-bit client). The output
 * must be byte-identical to reports\net_vectors_cpp.txt. Run: tools\test_net_vectors.ps1.
 */
public final class NetVectors {
    static int s;

    static int next() {
        s ^= s << 13;
        s ^= s >>> 17;
        s ^= s << 5;
        return s;
    }

    static int below(int n) {
        return Integer.remainderUnsigned(next(), n);
    }

    static final String WORDS = "the quick brown fox jumps over the lazy dog SFGUID proxy record batch 0123456789 ";

    static byte[] block(int size, boolean text) {
        byte[] b = new byte[size];
        int p = below(97);
        for (int k = 0; k < size; k++) {
            if (text) {
                b[k] = below(10) == 0 ? (byte) below(256) : (byte) WORDS.charAt((p + k) % WORDS.length());
            } else {
                b[k] = (byte) below(256);
            }
        }
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        Writer f = new OutputStreamWriter(new FileOutputStream(args.length > 0 ? args[0] : "reports/net_vectors_java.txt"), "ISO-8859-1");
        f.write("sha1 abc " + hex(Handshake.sha1("abc".getBytes("ISO-8859-1"))) + "\n");
        byte[] n = new byte[16];
        for (int i = 0; i < 16; i++) {
            n[i] = (byte) i;
        }
        String secret = Handshake.secretFromPassword("password");
        byte[] d = Handshake.authDigest(n, secret, "tester", Handshake.Order.OBSERVED);
        byte[] r16 = new byte[16];
        Arrays.fill(r16, (byte) 0x5a);
        Handshake.SessionKeys k = Handshake.deriveKeys(r16, "tester", secret, n, d, Handshake.Order.OBSERVED);
        f.write("secret " + secret + "\ndigest " + hex(d) + "\nrecvKey " + hex(k.clientRecvKey) + "\nsendKey " + hex(k.clientSendKey) + "\n");
        s = 0x12345678;
        byte[] key20 = new byte[20];
        for (int i = 0; i < 20; i++) {
            key20[i] = (byte) below(256);
        }
        byte[] z = new byte[64];
        new RC4(key20).process(z, 0, 64);
        f.write("rc4 " + hex(z) + "\n");
        z = new byte[64];
        Rabbit rb = Rabbit.sfmiddleware(key20);
        rb.process(z, 0, 7);
        rb.process(z, 7, 57);
        f.write("rabbit " + hex(z) + "\n");
        f.write("rabbit0 " + hex(Rabbit.sfmiddleware(new byte[20]).keystream(16)) + "\n");
        QuickLZ.Compressor comp = new QuickLZ.Compressor();
        QuickLZ.Decompressor dec = new QuickLZ.Decompressor();
        long total = 0;
        boolean roundTrip = true;
        for (int i = 0; i < 260; i++) {
            int size = i == 120 ? 120000 : (below(4) == 0 ? 1 + below(300) : 300 + below(4700));
            boolean text = below(5) != 0;
            byte[] in = block(size, text);
            byte[] c = comp.compress(in);
            total += in.length;
            roundTrip &= Arrays.equals(dec.decompress(c), in);
            f.write("qlz " + i + " " + in.length + " " + c.length + " " + hex(Handshake.sha1(c)) + "\n");
        }
        f.write("qlz total " + total + " roundtrip " + (roundTrip ? "ok" : "FAIL") + "\n");
        RecordCodec codec = RecordCodec.permissive();
        for (int mode = 0; mode < 2; mode++) {
            Mangler.Send sm = new Mangler.Send();
            sm.install(new QuickLZ.Compressor(), Handshake.newCipher(mode != 0, key20));
            List<Record> recs = new ArrayList<Record>();
            for (int i = 0; i < 40; i++) {
                int type = 2 + below(0x7fd);
                if (type >= 2000 && type <= 2012) {
                    type = 5;
                }
                long src = 0, dst = 0;
                if (below(3) != 0) {
                    long hi = next() & 0xffffffffL;
                    src = hi << 32 | (next() & 0xffffffffL);
                }
                if (below(3) != 0) {
                    long hi = next() & 0xffffffffL;
                    dst = hi << 32 | (next() & 0xffffffffL);
                }
                int len = below(3) != 0 ? below(200) : below(3000);
                recs.add(new Record(type, block(len, true), src, dst));
            }
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            for (byte[] b : codec.encodeBatches(recs)) {
                wire.write(sm.mangle(b));
            }
            byte[] w = wire.toByteArray();
            f.write((mode != 0 ? "chain rabbit " : "chain rc4 ") + w.length + " " + hex(Handshake.sha1(w)) + "\n");
            // consume the generator exactly like the C++ receive loop (chunk sizes)
            int off = 0;
            while (off < w.length) {
                int n2 = Math.min(w.length - off, 1 + below(4096));
                off += n2;
            }
        }
        f.close();
    }
}
