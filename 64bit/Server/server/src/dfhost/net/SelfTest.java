package dfhost.net;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;

/**
 * Self-tests of the transport layer: known-answer tests (QuickLZ hand-traced blocks, RC4, Rabbit RFC 4503,
 * SHA-1), round trips, corruption handling, and an end-to-end loopback run of {@link FrontendListener}
 * against a simulated client that follows the client-side steps of sfmiddleware.dll.
 *
 * <pre>java -cp Source/server_host/classes dfhost.net.SelfTest [quicklz|rc4|rabbit|handshake|records|mangler|e2e]... [-v]</pre>
 */
public final class SelfTest {
    private static int passed;
    private static int failed;
    private static boolean verbose;

    private SelfTest() {
    }

    static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            if (verbose) {
                System.out.println("  ok   " + name);
            }
        } else {
            failed++;
            System.out.println("  FAIL " + name);
        }
    }

    static byte[] hex(String s) {
        s = s.replace(" ", "");
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    static byte[] reverse(byte[] b) {
        byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            r[i] = b[b.length - 1 - i];
        }
        return r;
    }

    public static void main(String[] args) throws Exception {
        List<String> sel = new ArrayList<String>();
        for (String a : args) {
            if (a.equals("-v")) {
                verbose = true;
            } else {
                sel.add(a);
            }
        }
        boolean all = sel.isEmpty();
        long t0 = System.currentTimeMillis();
        if (all || sel.contains("quicklz")) {
            section("QuickLZ");
            testQuickLZ();
        }
        if (all || sel.contains("rc4")) {
            section("RC4");
            testRC4();
        }
        if (all || sel.contains("rabbit")) {
            section("Rabbit");
            testRabbit();
        }
        if (all || sel.contains("handshake")) {
            section("SHA-1 / handshake crypto");
            testHandshake();
        }
        if (all || sel.contains("records")) {
            section("Record codec");
            testRecords();
        }
        if (all || sel.contains("mangler")) {
            section("Mangler chain");
            testMangler();
        }
        if (all || sel.contains("e2e")) {
            section("End-to-end loopback");
            testEndToEnd(false);
            testEndToEnd(true);
            testWrongPassword();
        }
        System.out.println();
        System.out.println("SelfTest: " + passed + " passed, " + failed + " failed (" + (System.currentTimeMillis() - t0) + " ms)");
        if (failed != 0) {
            System.exit(1);
        }
    }

    static void section(String s) {
        System.out.println("== " + s);
    }

    // ================================================================== QuickLZ

    static void testQuickLZ() throws Exception {
        // KAT 1, hand-traced through FUN_00a98690: 3 literals, control word 0x80000000, padded to 9 core bytes.
        byte[] kat1 = new QuickLZ.Compressor().compress("abc".getBytes("ISO-8859-1"));
        check("KAT literal-only block", Arrays.equals(kat1, hex("55 0c 03 00 00 00 80 61 62 63 00 00")));
        // KAT 2, hand-traced: 8 literals, one 8-byte match through hash slot 0x457 (code 0x4576), 10 literals.
        byte[] in2 = "abcdefghabcdefghXYZ0123456".getBytes("ISO-8859-1");
        byte[] kat2 = new QuickLZ.Compressor().compress(in2);
        byte[] exp2 = hex("55 1b 1a 00 01 00 80 61 62 63 64 65 66 67 68 76 45 58 59 5a 30 31 32 33 34 35 36");
        check("KAT match block", Arrays.equals(kat2, exp2));
        check("KAT match block decodes", Arrays.equals(new QuickLZ.Decompressor().decompress(exp2), in2));
        check("KAT literal block decodes", Arrays.equals(new QuickLZ.Decompressor().decompress(
                hex("55 0c 03 00 00 00 80 61 62 63 00 00")), "abc".getBytes("ISO-8859-1")));
        // Header helpers
        check("header: 9-byte form", QuickLZ.headerSize(0x57) == 9 && QuickLZ.headerSize(0x55) == 3);
        check("header: level 1, streaming code 1", QuickLZ.level(0x55) == 1 && QuickLZ.streamingCode(0x55) == 1);

        // KAT 3: a hand-built level-3 block (QuickLZ 1.5.0 offset coding, not used by the client):
        // "abcabcabcabcXYZ0123456" = 3 literals, match offset 3 length 9 (code 0b...10, 2 bytes), 10 literals.
        byte[] in3 = "abcabcabcabcXYZ0123456".getBytes("ISO-8859-1");
        int code = (3 << 6) | ((9 - 3) << 2) | 2; // (fetch & 3) == 2: offset = (fetch & 0xffff) >> 6, len = ((fetch >> 2) & 15) + 3
        ByteArrayOutputStream b3 = new ByteArrayOutputStream();
        int cw = 0x80000000 | (1 << 3); // bits: 3 literals, 1 match, then literals
        b3.write(new byte[] {(byte) 0x4d, 0, (byte) in3.length});
        b3.write(new byte[] {(byte) cw, (byte) (cw >>> 8), (byte) (cw >>> 16), (byte) (cw >>> 24)});
        b3.write(in3, 0, 3);
        b3.write(code & 0xff);
        b3.write(code >>> 8);
        b3.write(in3, 12, 10);
        byte[] blk3 = b3.toByteArray();
        blk3[1] = (byte) blk3.length;
        check("KAT level-3 block decodes", Arrays.equals(new QuickLZ.Decompressor(0).decompress(blk3), in3));

        Random rnd = new Random(12345);
        // Round trips, independent compressor/decompressor pair per test, streaming across blocks.
        QuickLZ.Compressor comp = new QuickLZ.Compressor();
        QuickLZ.Decompressor dec = new QuickLZ.Decompressor();
        boolean ok = true;
        long rawTotal = 0;
        long compTotal = 0;
        int stored = 0;
        for (int i = 0; i < 400; i++) {
            byte[] data = sample(rnd, i);
            byte[] c = comp.compress(data);
            if ((c[0] & 1) == 0) {
                stored++;
            }
            rawTotal += data.length;
            compTotal += c.length;
            byte[] d = dec.decompress(c);
            if (!Arrays.equals(d, data)) {
                ok = false;
                System.out.println("    mismatch at block " + i + " size " + data.length);
                break;
            }
        }
        check("streaming round trip, 400 blocks / " + rawTotal + " bytes -> " + compTotal + " (" + stored
                + " stored), crosses the 100000-byte stream reset several times", ok);

        // Large blocks (non-streaming branch, > 100000)
        byte[] big = new byte[250000];
        for (int i = 0; i < big.length; i++) {
            big[i] = (byte) ("the quick brown fox ".charAt(i % 20) + (i / 5000));
        }
        byte[] bigC = comp.compress(big);
        check("250000-byte block round trip (" + bigC.length + " bytes, 9-byte header)", (bigC[0] & 2) == 2
                && Arrays.equals(dec.decompress(bigC), big));
        byte[] after = sample(rnd, 3);
        check("stream continues after a non-streaming block", Arrays.equals(dec.decompress(comp.compress(after)), after));

        // Non-streaming instance pair
        QuickLZ.Compressor c0 = new QuickLZ.Compressor(0);
        QuickLZ.Decompressor d0 = new QuickLZ.Decompressor(0);
        ok = true;
        for (int i = 0; i < 100; i++) {
            byte[] data = sample(rnd, i);
            byte[] c = c0.compress(data);
            ok &= (c[0] & 0x30) == 0 && Arrays.equals(d0.decompress(c), data);
        }
        check("non-streaming round trip (streaming code 0)", ok);

        // Repetitive data compresses, random data is stored
        byte[] rep = new byte[4500];
        for (int i = 0; i < rep.length; i++) {
            rep[i] = (byte) "ABCDEFGHIJKLMNOPQRSTUVWXYZ".charAt((i * 7) % 26 / 3);
        }
        byte[] repC = new QuickLZ.Compressor().compress(rep);
        check("repetitive 4500 bytes compress to " + repC.length, repC.length < 1500 && (repC[0] & 1) == 1);
        byte[] rnd4500 = new byte[4500];
        rnd.nextBytes(rnd4500);
        byte[] rndC = new QuickLZ.Compressor().compress(rnd4500);
        check("random 4500 bytes are stored (flag bit 0 clear, 9 + 4500 bytes)", (rndC[0] & 1) == 0 && rndC.length == 4509);

        // Corruption: every single-byte change must decode to an exception or to (possibly different) data,
        // never to a runtime error; truncation must throw.
        byte[] good = new QuickLZ.Compressor().compress(sample(rnd, 7));
        int corruptThrown = 0;
        boolean noRuntime = true;
        for (int pos = 0; pos < good.length; pos++) {
            for (int bit = 0; bit < 8; bit++) {
                byte[] bad = good.clone();
                bad[pos] ^= (byte) (1 << bit);
                try {
                    new QuickLZ.Decompressor().decompress(bad, 0, bad.length);
                } catch (QuickLZ.CorruptDataException e) {
                    corruptThrown++;
                } catch (RuntimeException e) {
                    noRuntime = false;
                    System.out.println("    runtime error for flip at " + pos + "/" + bit + ": " + e);
                }
            }
        }
        check("bit flips: " + corruptThrown + " of " + (good.length * 8) + " rejected, no runtime errors", noRuntime && corruptThrown > 0);
        boolean truncThrows = true;
        for (int n = 0; n < good.length; n++) {
            try {
                new QuickLZ.Decompressor().decompress(Arrays.copyOf(good, n));
                truncThrows = false;
            } catch (QuickLZ.CorruptDataException e) {
                // expected
            }
        }
        check("every truncation rejected", truncThrows);
        boolean zero = false;
        try {
            new QuickLZ.Decompressor().decompress(hex("55 0c 00 00 00 00 80 61 62 63 00 00"));
        } catch (QuickLZ.CorruptDataException e) {
            zero = true;
        }
        check("decompressed size 0 rejected", zero);
    }

    /** Mixed test data: text-like, repetitive, random, tiny, near-batch sizes. */
    static byte[] sample(Random rnd, int i) {
        int kind = i % 5;
        int size;
        switch (kind) {
            case 0:
                size = 1 + rnd.nextInt(40);
                break;
            case 1:
                size = 200 + rnd.nextInt(300);
                break;
            case 2:
                size = 4400 + rnd.nextInt(100);
                break;
            default:
                size = 1 + rnd.nextInt(4500);
        }
        byte[] b = new byte[size];
        if (kind == 3) {
            rnd.nextBytes(b);
        } else {
            String words = "spenefett darkfall agon guid proxy entity message packet ";
            int p = rnd.nextInt(words.length());
            for (int k = 0; k < size; k++) {
                b[k] = (byte) (rnd.nextInt(10) == 0 ? rnd.nextInt(256) : words.charAt((p + k) % words.length()));
            }
        }
        return b;
    }

    // ================================================================== RC4

    static void testRC4() throws Exception {
        String[][] v = {{"Key", "Plaintext", "BBF316E8D940AF0AD3"}, {"Wiki", "pedia", "1021BF0420"},
            {"Secret", "Attack at dawn", "45A01F645FC35B383552544B9BF5"}};
        for (String[] t : v) {
            byte[] p = t[1].getBytes("ISO-8859-1");
            new RC4(t[0].getBytes("ISO-8859-1")).process(p, 0, p.length);
            check("RC4 KAT key '" + t[0] + "'", Arrays.equals(p, hex(t[2])));
        }
        byte[] key = new byte[20];
        new Random(1).nextBytes(key);
        byte[] data = new byte[10000];
        new Random(2).nextBytes(data);
        byte[] enc = data.clone();
        RC4 a = new RC4(key);
        a.process(enc, 0, 1);
        a.process(enc, 1, 4095);
        a.process(enc, 4096, enc.length - 4096);
        new RC4(key).process(enc, 0, enc.length);
        check("RC4 split-stream round trip", Arrays.equals(enc, data));
    }

    // ================================================================== Rabbit

    static void testRabbit() throws Exception {
        // RFC 4503 Appendix A writes keys, IVs and each 16-byte output block as big-endian integers;
        // the eSTREAM byte order used by the implementation is the byte-reversed form of each.
        String[][] keyOnly = {
            {"00000000000000000000000000000000", "B15754F036A5D6ECF56B45261C4AF702", "88E8D815C59C0C397B696C4789C68AA7",
                "F416A1C3700CD451DA68D1881673D696"},
            {"912813292E3D36FE3BFC62F1DC51C3AC", "3D2DF3C83EF627A1E97FC38487E2519C", "F576CD61F4405B8896BF53AA8554FC19",
                "E5547473FBDB43508AE53B20204D4C5E"},
            {"83957415 87E0C733E9E9AB01C09B0043", "0CB10DCDA041CDAC32EB5CFD02D0609B", "95FC9FCA0F17015A7B7092114CFF3EAD",
                "9649E5DE8BFC7F3F924147AD3A947428"}};
        for (String[] t : keyOnly) {
            Rabbit r = Rabbit.standard(reverse(hex(t[0])));
            boolean ok = true;
            for (int blk = 0; blk < 3; blk++) {
                ok &= Arrays.equals(r.keystream(16), reverse(hex(t[1 + blk])));
            }
            check("Rabbit RFC 4503 A.1 key " + t[0].replace(" ", "").substring(0, 8) + ".. (3 blocks)", ok);
        }
        // eSTREAM byte order cross-check of the first vector (stream[0..15] of key 0)
        check("Rabbit eSTREAM order key 0 = 02F74A1C26456BF5..", Arrays.equals(Rabbit.standard(new byte[16]).keystream(8),
                hex("02F74A1C26456BF5")));
        String[][] withIv = {
            {"0000000000000000", "C6A7275EF85495D87CCD5D376705B7ED", "5F29A6AC04F5EFD47B8F293270DC4A8D",
                "2ADE822B29DE6C1EE52BDB8A47BF8F66"},
            {"C373F575C1267E59", "1FCD4EB9580012E2E0DCCC9222017D6D", "A75F4E10D12125017B2499FFED936F2E",
                "EBC112C393E738392356BDD012029BA7"},
            {"A6EB561AD2F41727", "445AD8C805858DBF70B6AF23A151104D", "96C8F27947F42C5BAEAE67C6ACC35B03",
                "9FCBFC895FA71C17313DF034F01551CB"}};
        for (String[] t : withIv) {
            Rabbit r = Rabbit.standard(new byte[16], reverse(hex(t[0])));
            boolean first = Arrays.equals(r.keystream(16), reverse(hex(t[1])));
            boolean rest = Arrays.equals(r.keystream(16), reverse(hex(t[2]))) & Arrays.equals(r.keystream(16), reverse(hex(t[3])));
            check("Rabbit RFC 4503 A.2 IV " + t[0] + " block 0", first);
            check("Rabbit RFC 4503 A.2 IV " + t[0] + " blocks 1-2", rest);
        }
        // DLL variant
        byte[] k20 = new byte[20];
        for (int i = 0; i < 20; i++) {
            k20[i] = (byte) (i * 17 + 3);
        }
        byte[] f = Rabbit.foldKey(k20);
        boolean foldOk = true;
        for (int i = 0; i < 16; i++) {
            foldOk &= f[i] == (byte) (i < 4 ? k20[i] ^ k20[16 + i] : k20[i]);
        }
        check("DLL key fold 20 -> 16 bytes", foldOk);
        byte[] data = new byte[5000];
        new Random(3).nextBytes(data);
        byte[] enc = data.clone();
        Rabbit e = Rabbit.sfmiddleware(k20);
        e.process(enc, 0, 5);
        e.process(enc, 5, 11);
        e.process(enc, 16, 3);
        e.process(enc, 19, enc.length - 19);
        Rabbit d = Rabbit.sfmiddleware(k20);
        d.process(enc, 0, 2500);
        d.process(enc, 2500, 2500);
        check("DLL-variant Rabbit split-stream round trip", Arrays.equals(enc, data));
        byte[] std = Rabbit.standard(f).keystream(32);
        byte[] dll = Rabbit.sfmiddleware(k20).keystream(32);
        check("DLL variant differs from standard Rabbit (counter mix + extract-first)", !Arrays.equals(std, dll));
        check("custom(false,false) == standard", Arrays.equals(Rabbit.custom(f, false, false).keystream(48),
                Rabbit.standard(f).keystream(48)));
        if (verbose) {
            System.out.println("    DLL-variant keystream, key 00*20: " + Record.hex(Rabbit.sfmiddleware(new byte[20]).keystream(16)));
        }
    }

    // ================================================================== SHA-1 / handshake

    static void testHandshake() throws Exception {
        check("SHA-1 KAT 'abc'", Arrays.equals(Handshake.sha1("abc".getBytes("ISO-8859-1")),
                hex("a9993e364706816aba3e25717850c26c9cd0d89d")));
        check("SECRET of empty password", Handshake.secretFromPassword("").equals("DA39A3EE5E6B4B0D3255BFEF95601890AFD80709"));
        check("SECRET of 'abc'", Handshake.secretFromPassword("abc").equals("A9993E364706816ABA3E25717850C26C9CD0D89D"));
        byte[] n = new byte[16];
        for (int i = 0; i < 16; i++) {
            n[i] = (byte) i;
        }
        String secret = Handshake.secretFromPassword("password");
        byte[] d = Handshake.authDigest(n, secret, "tester", Handshake.Order.OBSERVED);
        ByteArrayOutputStream cat = new ByteArrayOutputStream();
        cat.write(n);
        cat.write(secret.getBytes("ISO-8859-1"));
        cat.write(n);
        cat.write("tester".getBytes("ISO-8859-1"));
        cat.write(n); // Original-client live correction already present in Handshake.authDigest.
        check("auth digest = SHA1(N|SECRET|N|NAME|N)", Arrays.equals(d, Handshake.sha1(cat.toByteArray())));
        check("auth digest fixed native/Java known answer", Arrays.equals(d, hex("13b3a682f6c163c6a2e470aca04c2f26dbcb1bbc")));
        byte[] r = new byte[16];
        Arrays.fill(r, (byte) 0x5a);
        Handshake.SessionKeys k = Handshake.deriveKeys(r, "tester", secret, n, d, Handshake.Order.OBSERVED);
        cat.reset();
        cat.write(r);
        cat.write("tester".getBytes("ISO-8859-1"));
        cat.write(n);
        cat.write(secret.getBytes("ISO-8859-1"));
        cat.write(d);
        check("client receive key = SHA1(R|NAME|N|SECRET|D)", Arrays.equals(k.clientRecvKey, Handshake.sha1(cat.toByteArray())));
        cat.reset();
        cat.write(r);
        cat.write(secret.getBytes("ISO-8859-1"));
        cat.write(n);
        cat.write("tester".getBytes("ISO-8859-1"));
        cat.write(d);
        check("client send key = SHA1(R|SECRET|N|NAME|D)", Arrays.equals(k.clientSendKey, Handshake.sha1(cat.toByteArray())));
        Handshake.SessionKeys ks = Handshake.deriveKeys(r, "tester", secret, n, d, Handshake.Order.SWAPPED);
        check("SWAPPED order exchanges the two keys", Arrays.equals(ks.clientRecvKey, k.clientSendKey)
                && Arrays.equals(ks.clientSendKey, k.clientRecvKey));
        if (verbose) {
            System.out.println("    vector: N=000102..0f name=tester password=password R=5a*16");
            System.out.println("    D       = " + Record.hex(d));
            System.out.println("    recvKey = " + Record.hex(k.clientRecvKey));
            System.out.println("    sendKey = " + Record.hex(k.clientSendKey));
        }
    }

    // ================================================================== records

    static void testRecords() throws Exception {
        RecordCodec c = RecordCodec.permissive();
        byte[] init = c.encode(TransportPackets.initialize(1, 5, 6));
        check("Initialize record: DF D0 07 + 20 bytes", init.length == 23 && (init[0] & 0xff) == 0xDF
                && (init[1] & 0xff) == 0xD0 && init[2] == 7 && Arrays.equals(Arrays.copyOfRange(init, 3, 23),
                        hex("03000000 25000000 01000000 05000000 06000000")));
        byte[] small = c.encode(new Record(0x36, new byte[] {1, 2, 3}));
        check("small proxy record starts FF 36 03", Arrays.equals(small, hex("FF 36 03 01 02 03")));
        long g1 = 0x0400000070a00001L;
        long g2 = 0x0001000073c00000L;
        byte[] withG = c.encode(new Record(0x36, new byte[] {9}, g1, g2));
        check("8-byte GUIDs: flags F0, src then dst little-endian", Arrays.equals(withG,
                hex("F0 36 01 0100a070 00000004 0000c073 00000100 09")));
        byte[] longLen = c.encode(new Record(0x188, new byte[300]));
        check("2-byte type + 3-byte big-endian length: CF 88 01 00 01 2C", Arrays.equals(Arrays.copyOf(longLen, 6),
                hex("CF 88 01 00 01 2C")) && longLen.length == 306);
        // 6-byte GUID decode (no client type uses it, but the decoder accepts it)
        byte[] shortG = hex("F5 36 02 11223344 5566 AABBCCDD EEFF 7A 7B");
        Record sr = c.decodeAll(shortG).get(0);
        check("6-byte GUID form decodes", sr.src == 0x665544332211L && sr.dst == 0xFFEEDDCCBBAAL && sr.srcForm == Record.GUID_SHORT
                && Arrays.equals(sr.payload, new byte[] {0x7a, 0x7b}));
        check("6-byte GUID form re-encodes identically", Arrays.equals(c.encode(sr.withGuidForms(Record.GUID_SHORT,
                Record.GUID_SHORT)), shortG));
        // Round trips over the combinations
        Random rnd = new Random(9);
        List<Record> recs = new ArrayList<Record>();
        int[] types = {1, 2, 0x36, 0xff, 0x100, 0x188, 0x74c, 0x7ff};
        int[] lens = {0, 1, 2, 255, 256, 1000, 4479, 4480, 70000};
        long[] guids = {0, 1, 0x0400000070a00001L, -1L};
        for (int t : types) {
            for (int l : lens) {
                byte[] p = new byte[l];
                rnd.nextBytes(p);
                recs.add(new Record(t, p, guids[rnd.nextInt(4)], guids[rnd.nextInt(4)]));
            }
        }
        for (int t = TransportPackets.INITIALIZE; t < TransportPackets.DELIVERY_ERROR; t++) {
            byte[] p = new byte[TransportPackets.fixedSize(t)];
            rnd.nextBytes(p);
            recs.add(new Record(t, p));
        }
        recs.add(new Record(TransportPackets.DELIVERY_ERROR, new byte[] {1, 2, 3, 4, 5}, 7, 8));
        List<byte[]> batches = c.encodeBatches(recs);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        boolean sizes = true;
        for (byte[] b : batches) {
            all.write(b);
            List<Record> inBatch = c.decodeAll(b);
            sizes &= b.length <= RecordCodec.BATCH_LIMIT || inBatch.size() == 1;
        }
        check(recs.size() + " records -> " + batches.size() + " batches, each <= 4500 bytes unless a single big record", sizes);
        List<Record> back = c.decodeAll(all.toByteArray());
        boolean same = back.size() == recs.size();
        for (int i = 0; same && i < back.size(); i++) {
            Record a = recs.get(i);
            Record b = back.get(i);
            same = a.type == b.type && a.src == b.src && a.dst == b.dst && Arrays.equals(a.payload, b.payload);
        }
        check("all records round trip (types 1..0x7ff, lengths 0..70000, GUIDs absent/8)", same);
        // Batching rule: payload + batch + 21 <= 4500
        List<Record> two = new ArrayList<Record>();
        two.add(new Record(0x36, new byte[2000]));
        two.add(new Record(0x36, new byte[2475]));
        check("2005 + 2475 + 21 > 4500 -> 2 batches", c.encodeBatches(two).size() == 2);
        two.set(1, new Record(0x36, new byte[2474]));
        check("2005 + 2474 + 21 = 4500 -> 1 batch", c.encodeBatches(two).size() == 1);
        // Stream decoding byte by byte
        RecordCodec.StreamDecoder sd = c.newDecoder();
        byte[] stream = all.toByteArray();
        int count = 0;
        for (int i = 0; i < stream.length; i++) {
            sd.feed(stream, i, 1);
            while (sd.next() != null) {
                count++;
            }
        }
        check("byte-at-a-time stream decoding (" + count + " records, " + stream.length + " bytes)", count == recs.size());
        // Strictness
        check("undefined type rejected", throwsCorrupt(new RecordCodec(false), hex("FF 36 01 00")));
        check("invalid source GUID form (10) rejected", throwsCorrupt(c, hex("FB 36 01 00")));
        check("invalid destination GUID form (10) rejected", throwsCorrupt(c, hex("FE 36 01 00")));
        check("trailing partial record rejected", throwsCorrupt(c, hex("FF 36 05 00 01")));
        check("type 0x800+ rejected", throwsCorrupt(c, hex("DF 00 08 00")));
        boolean fixed = false;
        try {
            c.encode(new Record(TransportPackets.INITIALIZE, new byte[19]));
        } catch (IllegalArgumentException e) {
            fixed = true;
        }
        check("fixed-size mismatch refused on encode", fixed);
        File table = new File(dfhost.Home.path("Source/catalog/proxy_table.csv"));
        if (table.isFile()) {
            RecordCodec strict = RecordCodec.strict(table);
            check("strict codec from proxy_table.csv knows proxy 2 ('" + strict.typeName(2) + "') and transport types",
                    strict.def(2) != null && strict.def(2000) != null && strict.typeName(2001).equals("FatalError"));
        }
        // Transport packet layouts
        TransportPackets.ConnectionSetupRequest req = new TransportPackets.ConnectionSetupRequest("acct", 77,
                "0123456789012345678901234567890123456789XYZ");
        TransportPackets.ConnectionSetupRequest req2 = TransportPackets.ConnectionSetupRequest.parse(req.toPayload());
        check("ConnectionSetupRequest round trip (token cut to 40)", req2.name.equals("acct") && req2.lobbyId == 77
                && req2.token.equals("0123456789012345678901234567890123456789"));
        TransportPackets.ConnectionSetupResponse resp = new TransportPackets.ConnectionSetupResponse(
                TransportPackets.ConnectionSetupResponse.headFor(new byte[16], true), "text", 1024, 3, 16);
        TransportPackets.ConnectionSetupResponse resp2 = TransportPackets.ConnectionSetupResponse.parse(resp.toPayload());
        check("ConnectionSetupResponse round trip, byte 1 bit 0 = Rabbit", resp2.rabbit() && resp.toPayload()[1] == 1
                && resp2.clientNodeId == 1024 && resp2.text.equals("text") && resp2.value38 == 16);
        TransportPackets.FileKey fk = TransportPackets.FileKey.parse(new TransportPackets.FileKey(3, "abc").toPayload());
        check("FileKey: index byte 0, key at 4", fk.index == 3 && fk.key.equals("abc")
                && new TransportPackets.FileKey(3, "abc").toPayload()[4] == 'a');
        TransportPackets.PingPong pp = TransportPackets.PingPong.parse(new TransportPackets.PingPong(true, 5, 1234567890123L, 9).toPayload());
        check("PingPong round trip", pp.ping && pp.id == 5 && pp.time == 1234567890123L && pp.extra == 9);
    }

    static boolean throwsCorrupt(RecordCodec c, byte[] data) {
        try {
            c.decodeAll(data);
            return false;
        } catch (RecordCodec.CorruptStreamException e) {
            if (verbose) {
                System.out.println("    (" + e.getMessage() + ")");
            }
            return true;
        }
    }

    // ================================================================== mangler

    static void testMangler() throws Exception {
        for (int pass = 0; pass < 2; pass++) {
            boolean rabbit = pass == 1;
            byte[] k1 = new byte[20];
            byte[] k2 = new byte[20];
            new Random(5).nextBytes(k1);
            new Random(6).nextBytes(k2);
            Mangler.Send serverSend = new Mangler.Send();
            Mangler.Recv clientRecv = new Mangler.Recv();
            serverSend.install(new QuickLZ.Compressor(), Handshake.newCipher(rabbit, k1));
            clientRecv.install(new QuickLZ.Decompressor(), Handshake.newCipher(rabbit, k1));
            Random rnd = new Random(11);
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            ByteArrayOutputStream expect = new ByteArrayOutputStream();
            for (int i = 0; i < 300; i++) {
                byte[] batch = sample(rnd, i);
                expect.write(batch);
                wire.write(serverSend.mangle(batch));
            }
            byte[] w = wire.toByteArray();
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            int pos = 0;
            while (pos < w.length) {
                int n = Math.min(w.length - pos, 1 + rnd.nextInt(4096));
                got.write(clientRecv.mangle(w, pos, n));
                pos += n;
            }
            check((rabbit ? "Rabbit" : "RC4") + " + QuickLZ chain, 300 batches through random recv() chunk sizes",
                    Arrays.equals(got.toByteArray(), expect.toByteArray()) && clientRecv.pendingCompressedBytes() == 0);
        }
        Mangler.Send plain = new Mangler.Send();
        byte[] x = {1, 2, 3};
        check("no manglers installed = plaintext", Arrays.equals(plain.mangle(x), x));
    }

    // ================================================================== end to end

    /**
     * Client side, following Net::ClientToServerConnection step by step.
     * [frontend addition 2026-10-20] public (was package-private) so dfhost.frontend.SelfTest can reuse it.
     */
    public static final class SimClient {
        public final Socket s;
        public final InputStream in;
        public final OutputStream out;
        public final RecordCodec codec = RecordCodec.permissive();
        public final RecordCodec.StreamDecoder dec = codec.newDecoder();
        public final Mangler.Send send = new Mangler.Send();
        public final Mangler.Recv recv = new Mangler.Recv();
        public final LinkedList<Record> inbox = new LinkedList<Record>();
        int pingId;

        public SimClient(int port) throws IOException {
            s = new Socket("127.0.0.1", port);
            s.setSoTimeout(100);
            in = s.getInputStream();
            out = s.getOutputStream();
        }

        public void send(Record r) throws IOException {
            for (byte[] b : codec.encodeBatches(Collections.singletonList(r))) {
                out.write(send.mangle(b));
            }
            out.flush();
        }

        /** Next record; whole recv() chunks are mangled before decoding, like the client. */
        public Record next(long timeoutMs) throws IOException {
            long end = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[4096];
            while (inbox.isEmpty()) {
                if (System.currentTimeMillis() > end) {
                    return null;
                }
                int n;
                try {
                    n = in.read(buf);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (n < 0) {
                    throw new EOFException("server closed");
                }
                byte[] p = recv.mangle(buf, 0, n);
                dec.feed(p, 0, p.length);
                Record r;
                while ((r = dec.next()) != null) {
                    inbox.add(r);
                }
            }
            return inbox.removeFirst();
        }

        public Record expect(int type, long timeoutMs, List<Record> skipped) throws IOException {
            long end = System.currentTimeMillis() + timeoutMs;
            while (true) {
                Record r = next(Math.max(1, end - System.currentTimeMillis()));
                if (r == null) {
                    return null;
                }
                if (r.type == type) {
                    return r;
                }
                if (skipped != null) {
                    skipped.add(r);
                }
            }
        }

        public void close() throws IOException {
            s.close();
        }
    }

    static FrontendListener startListener(boolean rabbit) throws IOException {
        FrontendListener.Options o = new FrontendListener.Options();
        o.port = 0;
        o.bind = "127.0.0.1";
        o.logFile = new File(System.getProperty("java.io.tmpdir"), "dfnet_selftest.log").getPath();
        o.echoToStdout = verbose;
        o.rabbit = rabbit;
        o.passwords.add("hunter2");
        o.fileKeyDelayMs = 2000;
        FrontendListener l = new FrontendListener(o);
        l.setApplicationHandler(new FrontendListener.ApplicationHandler() {
            public void onRecord(ServerSideHandshake c, Record r) {
                try {
                    c.send(new Record(r.type, r.payload, r.dst, r.src));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        });
        l.start();
        return l;
    }

    static void testEndToEnd(boolean rabbit) throws Exception {
        String tag = rabbit ? "[Rabbit] " : "[RC4] ";
        FrontendListener l = startListener(rabbit);
        SimClient c = new SimClient(l.localPort());
        try {
            c.send(new Record(TransportPackets.INITIALIZE, new TransportPackets.Initialize(3, 0x25, 0, 1, 1).toPayload()));
            Record ri = c.expect(TransportPackets.INITIALIZE, 3000, null);
            TransportPackets.Initialize si = ri == null ? null : TransportPackets.Initialize.parse(ri.payload);
            check(tag + "server Initialize passes the client checks (" + si + ")", si != null
                    && si.clientRejectionReason() == null && si.appType == 5 && si.appState == 6 && si.nodeId == 1);
            c.send(new TransportPackets.PingPong(true, 41, 100, 0).toRecord());
            Record pong = c.expect(TransportPackets.PING_PONG, 3000, null);
            check(tag + "plaintext ping answered with pong id 41", pong != null && !TransportPackets.PingPong.parse(pong.payload).ping
                    && TransportPackets.PingPong.parse(pong.payload).id == 41);
            c.send(new Record(TransportPackets.CONNECTION_SETUP_REQUEST,
                    new TransportPackets.ConnectionSetupRequest("tester", 42, "TOKEN").toPayload()));
            Record ar = c.expect(TransportPackets.AUTHENTICATION_REQUEST, 3000, null);
            check(tag + "AuthenticationRequest with a 16-byte nonce", ar != null && ar.payload.length == 16);
            String secret = Handshake.secretFromPassword("hunter2");
            byte[] d = Handshake.authDigest(ar.payload, secret, "tester", Handshake.Order.OBSERVED);
            c.send(TransportPackets.authenticationResponse(d));
            Record sr = c.expect(TransportPackets.CONNECTION_SETUP_RESPONSE, 3000, null);
            check(tag + "ConnectionSetupResponse received", sr != null);
            TransportPackets.ConnectionSetupResponse resp = TransportPackets.ConnectionSetupResponse.parse(sr.payload);
            check(tag + "cipher bit = " + (rabbit ? 1 : 0) + ", client NodeID 1024", resp.rabbit() == rabbit && resp.clientNodeId == 1024);
            check(tag + "nothing follows 2008 in the same chunk", c.inbox.isEmpty());
            Handshake.SessionKeys k = Handshake.deriveKeys(resp.head16, "tester", secret, ar.payload, d, Handshake.Order.OBSERVED);
            c.send.install(new QuickLZ.Compressor(), Handshake.newCipher(rabbit, k.clientSendKey));
            c.recv.install(new QuickLZ.Decompressor(), Handshake.newCipher(rabbit, k.clientRecvKey));
            long t0 = System.currentTimeMillis();
            c.send(new TransportPackets.PingPong(true, 42, 300, 0).toRecord());
            List<Record> got = new ArrayList<Record>();
            for (int i = 0; i < 5; i++) {
                Record r = c.next(3000);
                if (r != null) {
                    got.add(r);
                }
            }
            boolean pong42 = got.size() == 5 && got.get(0).type == TransportPackets.PING_PONG
                    && TransportPackets.PingPong.parse(got.get(0).payload).id == 42;
            check(tag + "encrypted ping answered with an encrypted pong", pong42);
            List<TransportPackets.FileKey> expectKeys = FrontendListener.loadFileKeys(
                    new File(dfhost.Home.path("Build/All/Bin/standalone.xml")));
            boolean keysOk = got.size() == 5;
            for (int i = 0; keysOk && i < 4; i++) {
                Record r = got.get(i + 1);
                keysOk = r.type == TransportPackets.FILE_KEY;
                if (keysOk) {
                    TransportPackets.FileKey fk = TransportPackets.FileKey.parse(r.payload);
                    keysOk = fk.index == expectKeys.get(i).index && fk.key.equals(expectKeys.get(i).key);
                }
            }
            check(tag + "four FileKeys from standalone.xml right after the client's first encrypted packet ("
                    + (System.currentTimeMillis() - t0) + " ms, not the 2000 ms fallback)", keysOk
                    && System.currentTimeMillis() - t0 < 1500);
            // Application records: small, big (> batch, 3-byte length), with GUIDs; the test handler echoes them.
            Random rnd = new Random(4);
            List<Record> sent = new ArrayList<Record>();
            for (int i = 0; i < 20; i++) {
                byte[] p = sample(rnd, i);
                if (i == 7) {
                    p = new byte[20000];
                    rnd.nextBytes(p);
                }
                Record r = new Record(0x188 + i, p, 0x0400000070a00001L + i, i % 2 == 0 ? 0 : 0x0001000073c00000L);
                sent.add(r);
                c.send(r);
            }
            boolean echo = true;
            for (int i = 0; i < sent.size() && echo; i++) {
                Record r = c.next(3000);
                Record e = sent.get(i);
                echo = r != null && r.type == e.type && Arrays.equals(r.payload, e.payload) && r.src == e.dst && r.dst == e.src;
            }
            check(tag + "20 application records (incl. one of 20000 bytes) delivered to the handler and echoed back", echo);
            // send() through the listener API
            boolean viaApi = l.send(new Record(0x55, new byte[] {1, 2, 3}, 0, 0x0400000070a00001L));
            Record api = c.next(3000);
            check(tag + "FrontendListener.send(Record) reaches the client", viaApi && api != null && api.type == 0x55
                    && api.dst == 0x0400000070a00001L);
        } finally {
            c.close();
            l.stop();
        }
    }

    static void testWrongPassword() throws Exception {
        FrontendListener l = startListener(false);
        SimClient c = new SimClient(l.localPort());
        try {
            c.send(new Record(TransportPackets.INITIALIZE, new TransportPackets.Initialize(3, 0x25, 0, 1, 1).toPayload()));
            c.send(new Record(TransportPackets.CONNECTION_SETUP_REQUEST,
                    new TransportPackets.ConnectionSetupRequest("tester", 42, "TOKEN").toPayload()));
            Record ar = c.expect(TransportPackets.AUTHENTICATION_REQUEST, 3000, null);
            byte[] d = Handshake.authDigest(ar.payload, Handshake.secretFromPassword("wrong"), "tester", Handshake.Order.OBSERVED);
            c.send(TransportPackets.authenticationResponse(d));
            Record fe = null;
            boolean eof = false;
            try {
                fe = c.expect(TransportPackets.FATAL_ERROR, 3000, null);
                c.next(1000);
            } catch (EOFException e) {
                eof = true;
            } catch (IOException e) {
                eof = true;
            }
            check("[auth] wrong password -> FatalError 'Authentication failed' and disconnect", fe != null
                    && TransportPackets.parseFatalError(fe.payload).equals("Authentication failed") && eof);
        } finally {
            c.close();
            l.stop();
        }
    }
}
