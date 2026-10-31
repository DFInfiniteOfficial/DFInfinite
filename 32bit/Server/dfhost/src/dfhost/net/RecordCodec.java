package dfhost.net;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Net::PacketEncoder / Net::PacketDecoder record framing and the 4500-byte batching.
 *
 * <p>Rules (all observed; FUN_00a822e0 Packet ctor, FUN_00a82ca0 encoder, FUN_00a825b0 decoder):
 * <pre>
 * flags  0x80 always set by the Packet ctor (decoder ignores it)
 *        0x40 copy of definition byte +0x20 (1 for every type this client registers; decoder ignores it)
 *        0x20 type is 1 byte (type &lt; 0x100), else u16 little-endian
 *        0x10 length is 1 byte (payload &lt; 0x100), else 3 bytes big-endian (hi, mid, lo);
 *             there is no length field at all for fixed-size types (definition +0x22 != 0)
 *        bits 3..2 source GUID, bits 1..0 destination GUID:
 *             00 = 8 bytes (u32 lo, u32 hi), 01 = 6 bytes (u32 lo, u16 hi), 11 = absent (GUID == 0),
 *             10 = invalid (decoder fails)
 * order  flags, type, [length], [source GUID], [destination GUID], payload
 * </pre>
 * GUID form on encode: absent when the GUID is 0; 6 bytes only if the type definition has the
 * short-source (+0x24) / short-destination (+0x25) byte set, which no type registered by this client
 * does (FUN_00a514b0 / FUN_00a83270 write 0), so the client always sends 8-byte GUIDs.
 *
 * <p>Batching: a record is appended to the current 4500-byte batch when the batch is empty or
 * batchLength + payloadLength + 21 &lt;= 4500; otherwise a new batch starts. A single record bigger than
 * a batch gets a batch of its own.
 *
 * <p>Decoder note: the client's decoder only starts on a record when at least 6 bytes are buffered,
 * so a record shorter than 6 bytes at the very end of a stream stays undelivered until more data
 * arrives. This decoder is not limited that way.
 */
public final class RecordCodec {
    public static final int BATCH_LIMIT = 0x1194;
    public static final int BATCH_RESERVE = 0x15;
    public static final int MAX_TYPE = 0x7ff;
    public static final int MAX_LENGTH = 0xffffff;

    /** Thrown when the record stream cannot be decoded ("Corrupted data stream" in the client). */
    public static final class CorruptStreamException extends IOException {
        private static final long serialVersionUID = 1L;

        public CorruptStreamException(String msg) {
            super("record stream: " + msg);
        }
    }

    /** One packet type definition (DAT_0198bc78[type]). */
    public static final class Def {
        public final int type;
        public final String name;
        public final int fixedSize;
        public final boolean flag40;
        public final boolean shortSrc;
        public final boolean shortDst;

        public Def(int type, String name, int fixedSize, boolean flag40, boolean shortSrc, boolean shortDst) {
            this.type = type;
            this.name = name;
            this.fixedSize = fixedSize;
            this.flag40 = flag40;
            this.shortSrc = shortSrc;
            this.shortDst = shortDst;
        }
    }

    private final Def[] defs = new Def[MAX_TYPE + 1];

    /**
     * Codec with the transport types (1, 2000..2012) and, when {@code acceptAllProxyIds}, every other id
     * in 2..0x7ff as a variable-size type (strictness about unknown proxy ids then comes from
     * {@link #loadProxyTable(File)}).
     */
    public RecordCodec(boolean acceptAllProxyIds) {
        if (acceptAllProxyIds) {
            for (int t = 2; t <= MAX_TYPE; t++) {
                defs[t] = new Def(t, null, 0, true, false, false);
            }
        }
        define(new Def(TransportPackets.POS_DATA, "PosData", 0, true, false, false));
        for (int t = TransportPackets.INITIALIZE; t <= TransportPackets.DELIVERY_ERROR; t++) {
            define(new Def(t, TransportPackets.name(t), TransportPackets.fixedSize(t), true, false, false));
        }
    }

    /** Default codec: transport types plus every id &lt;= 0x7ff accepted as a variable-size proxy type. */
    public static RecordCodec permissive() {
        return new RecordCodec(true);
    }

    /**
     * Strict codec: transport types plus exactly the proxy ids of {@code proxy_table.csv}
     * (Source/catalog, column 1 = proxy id = packet type, column 2 = class), like the client registry.
     */
    public static RecordCodec strict(File proxyTableCsv) throws IOException {
        RecordCodec c = new RecordCodec(false);
        c.loadProxyTable(proxyTableCsv);
        return c;
    }

    /** Adds or names the proxy types of a proxy_table.csv. Returns the number of rows read. */
    public int loadProxyTable(File csv) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(csv), "UTF-8"));
        int n = 0;
        try {
            String line = r.readLine();
            while ((line = r.readLine()) != null) {
                String[] f = line.split(",", 3);
                if (f.length < 2) {
                    continue;
                }
                int id;
                try {
                    id = Integer.parseInt(f[0].trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (id < 2 || id > MAX_TYPE || (id >= TransportPackets.INITIALIZE && id <= TransportPackets.DELIVERY_ERROR)) {
                    continue;
                }
                define(new Def(id, "proxy " + f[1].trim(), 0, true, false, false));
                n++;
            }
        } finally {
            r.close();
        }
        return n;
    }

    public synchronized void define(Def d) {
        if (d.type < 0 || d.type > MAX_TYPE) {
            throw new IllegalArgumentException("packet type out of range: " + d.type);
        }
        defs[d.type] = d;
    }

    public synchronized Def def(int type) {
        return type < 0 || type > MAX_TYPE ? null : defs[type];
    }

    public String typeName(int type) {
        Def d = def(type);
        return d == null ? null : d.name;
    }

    // ------------------------------------------------------------------ encode

    /** Flags byte the client's encoder would produce for this record. */
    public int flagsFor(Record r) {
        Def d = requireDef(r.type);
        int len = d.fixedSize != 0 ? d.fixedSize : r.payload.length;
        int f = 0x80;
        if (len < 0x100) {
            f |= 0x10;
        }
        if (r.type < 0x100) {
            f |= 0x20;
        }
        if (d.flag40) {
            f |= 0x40;
        }
        f |= guidBits(r.src, r.srcForm, d.shortSrc) << 2;
        f |= guidBits(r.dst, r.dstForm, d.shortDst);
        return f;
    }

    private static int guidBits(long guid, int pref, boolean defShort) {
        if (guid == 0) {
            return 3;
        }
        if (pref == Record.GUID_SHORT || (pref == Record.GUID_AUTO && defShort)) {
            return 1;
        }
        return 0;
    }

    private Def requireDef(int type) {
        Def d = def(type);
        if (d == null) {
            throw new IllegalArgumentException("Can't pack packet type " + type + " - Not defined");
        }
        return d;
    }

    /** Encoded size of one record. */
    public int encodedSize(Record r) {
        Def d = requireDef(r.type);
        int f = flagsFor(r);
        int n = 1 + ((f & 0x20) != 0 ? 1 : 2);
        if (d.fixedSize == 0) {
            n += r.payload.length < 0x100 ? 1 : 3;
        }
        n += guidSize((f >> 2) & 3) + guidSize(f & 3);
        return n + r.payload.length;
    }

    private static int guidSize(int bits) {
        return bits == 0 ? 8 : bits == 1 ? 6 : 0;
    }

    public void encodeTo(Record r, ByteArrayOutputStream out) {
        Def d = requireDef(r.type);
        if (d.fixedSize != 0 && r.payload.length != d.fixedSize) {
            throw new IllegalArgumentException("Packet type '" + d.name + "' has fixed size " + d.fixedSize
                    + ", can't initialize with datasize " + r.payload.length);
        }
        if (r.payload.length > MAX_LENGTH) {
            throw new IllegalArgumentException("payload too long: " + r.payload.length);
        }
        int f = flagsFor(r);
        out.write(f);
        if ((f & 0x20) != 0) {
            out.write(r.type);
        } else {
            out.write(r.type & 0xff);
            out.write(r.type >>> 8);
        }
        if (d.fixedSize == 0) {
            int len = r.payload.length;
            if (len < 0x100) {
                out.write(len);
            } else {
                out.write(len >>> 16);
                out.write(len >>> 8);
                out.write(len);
            }
        }
        writeGuid(out, r.src, (f >> 2) & 3);
        writeGuid(out, r.dst, f & 3);
        out.write(r.payload, 0, r.payload.length);
    }

    private static void writeGuid(ByteArrayOutputStream out, long g, int bits) {
        int n = guidSize(bits);
        for (int i = 0; i < n; i++) {
            out.write((int) (g >>> (8 * i)));
        }
    }

    public byte[] encode(Record r) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encodeTo(r, out);
        return out.toByteArray();
    }

    /** Packs records into batches exactly like FUN_00a82ca0 (each batch is one send buffer). */
    public List<byte[]> encodeBatches(List<Record> records) {
        List<byte[]> batches = new ArrayList<byte[]>();
        ByteArrayOutputStream cur = new ByteArrayOutputStream();
        for (Record r : records) {
            if (cur.size() != 0 && cur.size() + r.payload.length + BATCH_RESERVE >= BATCH_LIMIT + 1) {
                batches.add(cur.toByteArray());
                cur = new ByteArrayOutputStream();
            }
            encodeTo(r, cur);
        }
        if (cur.size() != 0) {
            batches.add(cur.toByteArray());
        }
        return batches;
    }

    // ------------------------------------------------------------------ decode

    /** Decodes a complete buffer; any leftover or malformed byte is an error. */
    public List<Record> decodeAll(byte[] data) throws CorruptStreamException {
        StreamDecoder dec = new StreamDecoder();
        dec.feed(data, 0, data.length);
        List<Record> out = new ArrayList<Record>();
        Record r;
        while ((r = dec.next()) != null) {
            out.add(r);
        }
        if (dec.buffered() != 0) {
            throw new CorruptStreamException(dec.buffered() + " trailing bytes do not form a complete record");
        }
        return out;
    }

    public StreamDecoder newDecoder() {
        return new StreamDecoder();
    }

    /** Incremental decoder over a byte stream (records may span input chunks). Not thread-safe. */
    public final class StreamDecoder {
        private byte[] buf = new byte[8192];
        private int start;
        private int end;
        private boolean failed;
        private long consumed;

        public void feed(byte[] b, int off, int len) {
            if (end + len > buf.length) {
                if (end - start + len <= buf.length) {
                    System.arraycopy(buf, start, buf, 0, end - start);
                } else {
                    byte[] nb = new byte[Math.max(buf.length * 2, end - start + len)];
                    System.arraycopy(buf, start, nb, 0, end - start);
                    buf = nb;
                }
                end -= start;
                start = 0;
            }
            System.arraycopy(b, off, buf, end, len);
            end += len;
        }

        public int buffered() {
            return end - start;
        }

        /** Bytes consumed by complete records so far. */
        public long consumed() {
            return consumed;
        }

        /** Next complete record, or null when more bytes are needed. */
        public Record next() throws CorruptStreamException {
            if (failed) {
                throw new CorruptStreamException("decoder already failed");
            }
            int avail = end - start;
            if (avail < 2) {
                return null;
            }
            int p = start;
            int flags = buf[p++] & 0xff;
            int type;
            if ((flags & 0x20) != 0) {
                type = buf[p++] & 0xff;
            } else {
                if (avail < 3) {
                    return null;
                }
                type = (buf[p] & 0xff) | (buf[p + 1] & 0xff) << 8;
                p += 2;
            }
            Def d = def(type);
            if (d == null) {
                return fail("Undefined type " + type + " (flags 0x" + Integer.toHexString(flags) + ")");
            }
            int len;
            if (d.fixedSize != 0) {
                len = d.fixedSize;
            } else if ((flags & 0x10) != 0) {
                if (end - p < 1) {
                    return null;
                }
                len = buf[p++] & 0xff;
            } else {
                if (end - p < 3) {
                    return null;
                }
                len = (buf[p] & 0xff) << 16 | (buf[p + 1] & 0xff) << 8 | (buf[p + 2] & 0xff);
                p += 3;
            }
            int sb = (flags >> 2) & 3;
            int db = flags & 3;
            if (sb == 2) {
                return fail("invalid source GUID form (flags 0x" + Integer.toHexString(flags) + ", type " + type + ")");
            }
            if (db == 2) {
                return fail("invalid destination GUID form (flags 0x" + Integer.toHexString(flags) + ", type " + type + ")");
            }
            int need = (p - start) + guidSize(sb) + guidSize(db) + len;
            if (avail < need) {
                return null;
            }
            long src = readGuid(p, sb);
            p += guidSize(sb);
            long dst = readGuid(p, db);
            p += guidSize(db);
            byte[] payload = Arrays.copyOfRange(buf, p, p + len);
            p += len;
            consumed += p - start;
            start = p;
            if (start == end) {
                start = 0;
                end = 0;
            }
            return new Record(type, payload, src, dst, flags, formOf(sb), formOf(db));
        }

        private int formOf(int bits) {
            return bits == 0 ? Record.GUID_LONG : bits == 1 ? Record.GUID_SHORT : Record.GUID_ABSENT;
        }

        private long readGuid(int p, int bits) {
            int n = guidSize(bits);
            long g = 0;
            for (int i = 0; i < n; i++) {
                g |= (buf[p + i] & 0xffL) << (8 * i);
            }
            return g;
        }

        private Record fail(String msg) throws CorruptStreamException {
            failed = true;
            throw new CorruptStreamException(msg + " at stream offset " + consumed + ", next bytes "
                    + Record.hex(buf, start, Math.min(16, end - start)));
        }
    }

    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"records"});
    }
}
