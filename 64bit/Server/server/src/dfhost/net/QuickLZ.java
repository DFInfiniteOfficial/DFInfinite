package dfhost.net;

import java.io.IOException;
import java.util.Arrays;

/**
 * QuickLZ 1.5.0 block format, as linked into sfmiddleware.dll.
 *
 * <p>What the DLL uses (observed, see notes/transport_impl.md):
 * <ul>
 * <li>compression level 1 only: hash table of 4096 entries, 8-byte compressor entries (cache + offset),
 *     4-byte decompressor entries, a 4096-byte "hash_counter" validity array [O 0x00a98690, 0x00a988f0];</li>
 * <li>QLZ_STREAMING_BUFFER = 100000: blocks may reference the previous blocks of the same direction
 *     (threshold "99999 &lt; stream_counter + size - 1" in FUN_00a98cf0, "&lt; 100000" in FUN_00a98b60);</li>
 * <li>memory-safe decoder checks (offset inside history, match inside output, 4 bytes left before a fetch);</li>
 * <li>header byte = compressed | (9-byte header ? 2 : 0) | 0x54 (bit 6, level 1 in bits 2..3,
 *     streaming code 1 = 100000 in bits 4..5); 9-byte header when the input is 216 bytes or more.</li>
 * </ul>
 * One {@link Compressor} and one {@link Decompressor} exist per connection direction; their state must
 * live as long as the connection.
 *
 * <p>Level 3 decompression is also implemented (standard 1.5.0 offset coding) for completeness; the
 * client never produces it (its decoder does not even look at the level bits).
 */
public final class QuickLZ {

    /** Streaming buffer of the DLL build (bytes). */
    public static final int DLL_STREAMING_BUFFER = 100000;
    /** Largest decompressed block we accept (sanity limit against corrupt headers). */
    public static final int MAX_BLOCK = 16 * 1024 * 1024;

    static final int HASH_VALUES = 4096;
    private static final int[] BITLUT = {4, 0, 1, 0, 2, 0, 1, 0, 3, 0, 1, 0, 2, 0, 1, 0};

    /** Thrown for any malformed QuickLZ block. */
    public static final class CorruptDataException extends IOException {
        private static final long serialVersionUID = 1L;

        public CorruptDataException(String msg) {
            super("QuickLZ: " + msg);
        }
    }

    private QuickLZ() {
    }

    // ------------------------------------------------------------------ header helpers

    public static int headerSize(int flags) {
        return (flags & 2) == 2 ? 9 : 3;
    }

    /** Total block size (header included) announced by the header at {@code off}. */
    public static long sizeCompressed(byte[] b, int off) {
        if ((b[off] & 2) == 2) {
            return u32(b, off + 1);
        }
        return b[off + 1] & 0xff;
    }

    /** Decompressed size announced by the header at {@code off}. */
    public static long sizeDecompressed(byte[] b, int off) {
        if ((b[off] & 2) == 2) {
            return u32(b, off + 5);
        }
        return b[off + 2] & 0xff;
    }

    public static int level(int flags) {
        return (flags >> 2) & 3;
    }

    /** Streaming-buffer code of the header: 0 none, 1 = 100000, 2 = 1000000, 3 = other. */
    public static int streamingCode(int flags) {
        return (flags >> 4) & 3;
    }

    static int streamingCodeFor(int size) {
        if (size == 0) {
            return 0;
        }
        if (size == 100000) {
            return 1;
        }
        if (size == 1000000) {
            return 2;
        }
        return 3;
    }

    static long u32(byte[] b, int o) {
        return (b[o] & 0xffL) | (b[o + 1] & 0xffL) << 8 | (b[o + 2] & 0xffL) << 16 | (b[o + 3] & 0xffL) << 24;
    }

    /** Little-endian read of up to 4 bytes; bytes beyond the array read as 0. */
    static int le32(byte[] b, int o) {
        int v = 0;
        for (int i = 0; i < 4; i++) {
            int p = o + i;
            if (p < b.length) {
                v |= (b[p] & 0xff) << (8 * i);
            }
        }
        return v;
    }

    static int le24(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16;
    }

    static void putLe(byte[] b, int o, int v, int n) {
        for (int i = 0; i < n; i++) {
            b[o + i] = (byte) (v >>> (8 * i));
        }
    }

    static int hash(int fetch) {
        return ((fetch >>> 12) ^ fetch) & (HASH_VALUES - 1);
    }

    // ------------------------------------------------------------------ compressor

    /** Stateful level-1 compressor (one per direction). Port of FUN_00a98b60 / FUN_00a98690. */
    public static final class Compressor {
        private final int streamSize;
        private final byte[] stream;
        private int streamCounter;
        private final int[] hashCache = new int[HASH_VALUES];
        private final int[] hashOffset = new int[HASH_VALUES];
        private final byte[] hashCounter = new byte[HASH_VALUES];

        /** Compressor matching the DLL (streaming buffer 100000). */
        public Compressor() {
            this(DLL_STREAMING_BUFFER);
        }

        /** @param streamSize streaming buffer size, 0 for independent blocks */
        public Compressor(int streamSize) {
            this.streamSize = streamSize;
            this.stream = new byte[streamSize];
        }

        public byte[] compress(byte[] src) {
            return compress(src, 0, src.length);
        }

        /** Compresses one block; returns the complete block (header included). */
        public byte[] compress(byte[] src, int off, int size) {
            if (size <= 0) {
                throw new IllegalArgumentException("QuickLZ cannot compress an empty buffer");
            }
            int base = size < 216 ? 3 : 9;
            byte[] dst = new byte[size + 400 + 9];
            int r;
            boolean compressed;
            if (streamSize > 0 && (long) streamCounter + size - 1 < streamSize) {
                System.arraycopy(src, off, stream, streamCounter, size);
                int c = core(stream, streamCounter, size, dst, base);
                if (c == 0) {
                    System.arraycopy(stream, streamCounter, dst, base, size);
                    r = size + base;
                    compressed = false;
                    Arrays.fill(hashCounter, (byte) 0);
                } else {
                    r = c + base;
                    compressed = true;
                }
                streamCounter += size;
            } else {
                Arrays.fill(hashCounter, (byte) 0);
                byte[] in = Arrays.copyOfRange(src, off, off + size);
                int c = core(in, 0, size, dst, base);
                Arrays.fill(hashCounter, (byte) 0);
                if (c == 0) {
                    System.arraycopy(in, 0, dst, base, size);
                    r = size + base;
                    compressed = false;
                } else {
                    r = c + base;
                    compressed = true;
                }
                streamCounter = 0;
            }
            int flags = (compressed ? 1 : 0) | 0x40 | (1 << 2) | (streamingCodeFor(streamSize) << 4);
            if (base == 3) {
                dst[0] = (byte) flags;
                dst[1] = (byte) r;
                dst[2] = (byte) size;
            } else {
                dst[0] = (byte) (flags | 2);
                putLe(dst, 1, r, 4);
                putLe(dst, 5, size, 4);
            }
            return Arrays.copyOf(dst, r);
        }

        /** Level-1 core; returns the coded length (at least 9) or 0 when the data does not compress. */
        private int core(byte[] in, int s0, int size, byte[] out, int d0) {
            final int last = s0 + size - 1;
            int cwordPtr = d0;
            int dst = d0 + 4;
            int cword = 0x80000000;
            int src = s0;
            if (src <= last - 10) {
                int fetch = le32(in, src);
                do {
                    if ((cword & 1) != 0) {
                        int done = src - s0;
                        if (src > s0 + (size >>> 2) * 3 && done - (done >> 5) < dst - d0) {
                            return 0;
                        }
                        putLe(out, cwordPtr, (cword >>> 1) | 0x80000000, 4);
                        fetch = le32(in, src);
                        cwordPtr = dst;
                        dst += 4;
                        cword = 0x80000000;
                    }
                    int h = hash(fetch);
                    int cache = hashCache[h];
                    hashCache[h] = fetch;
                    int o = hashOffset[h];
                    hashOffset[h] = src;
                    if (((cache ^ fetch) & 0xffffff) == 0 && src - o > 2 && hashCounter[h] != 0) {
                        cword = (cword >>> 1) | 0x80000000;
                        if (in[o + 3] == in[src + 3]) {
                            int p = src + 4;
                            if (in[o + 4] == in[p]) {
                                p = src + 5;
                                if (in[o + 5] == in[p]) {
                                    int q = last - src - 3;
                                    int remaining = q > 255 ? 255 : q;
                                    p = src + 6;
                                    while (in[o + (p - src)] == in[p] && p - src < remaining) {
                                        p++;
                                    }
                                }
                            }
                            int matchlen = p - src;
                            if (matchlen < 18) {
                                putLe(out, dst, (matchlen - 2) | (h << 4), 2);
                                dst += 2;
                            } else {
                                putLe(out, dst, (matchlen << 16) | (h << 4), 3);
                                dst += 3;
                            }
                            src = p;
                        } else {
                            putLe(out, dst, (h << 4) | 1, 2);
                            dst += 2;
                            src += 3;
                        }
                    } else {
                        hashCounter[h] = 1;
                        out[dst++] = in[src++];
                        cword >>>= 1;
                    }
                    fetch = le32(in, src);
                } while (src <= last - 10);
            }
            for (; src <= last; src++) {
                if ((cword & 1) != 0) {
                    putLe(out, cwordPtr, (cword >>> 1) | 0x80000000, 4);
                    cwordPtr = dst;
                    dst += 4;
                    cword = 0x80000000;
                }
                if (src <= last - 3) {
                    int f = le32(in, src);
                    int h = hash(f);
                    hashCache[h] = f;
                    hashOffset[h] = src;
                    hashCounter[h] = 1;
                }
                out[dst++] = in[src];
                cword >>>= 1;
            }
            while ((cword & 1) == 0) {
                cword >>>= 1;
            }
            putLe(out, cwordPtr, (cword >>> 1) | 0x80000000, 4);
            return Math.max(9, dst - d0);
        }
    }

    // ------------------------------------------------------------------ decompressor

    /** Stateful decompressor (one per direction). Port of FUN_00a98cf0 / FUN_00a988f0. */
    public static final class Decompressor {
        private final int streamSize;
        private final byte[] stream;
        private int streamCounter;
        private final int[] hash = new int[HASH_VALUES];

        public Decompressor() {
            this(DLL_STREAMING_BUFFER);
        }

        /** @param streamSize streaming buffer size of the peer's compressor, 0 for independent blocks */
        public Decompressor(int streamSize) {
            this.streamSize = streamSize;
            this.stream = new byte[streamSize];
            Arrays.fill(hash, -1);
        }

        /** Decompresses the single block that fills {@code blk}. */
        public byte[] decompress(byte[] blk) throws CorruptDataException {
            long cs = blk.length >= 3 && blk.length >= headerSize(blk[0]) ? sizeCompressed(blk, 0) : -1;
            if (cs != blk.length) {
                throw new CorruptDataException("block length " + blk.length + " does not match header " + cs);
            }
            return decompress(blk, 0, blk.length);
        }

        /**
         * Decompresses the block starting at {@code off}; {@code avail} bytes are readable from there and
         * must cover the whole block.
         */
        public byte[] decompress(byte[] blk, int off, int avail) throws CorruptDataException {
            if (avail < 3) {
                throw new CorruptDataException("truncated header");
            }
            int flags = blk[off] & 0xff;
            int hdr = headerSize(flags);
            if (avail < hdr) {
                throw new CorruptDataException("truncated header");
            }
            long csize = sizeCompressed(blk, off);
            long dsizeL = sizeDecompressed(blk, off);
            if (csize < hdr || csize > avail) {
                throw new CorruptDataException("bad compressed size " + csize + " (header " + hdr + ", available " + avail + ")");
            }
            if (dsizeL == 0) {
                throw new CorruptDataException("decompressed size 0");
            }
            if (dsizeL > MAX_BLOCK) {
                throw new CorruptDataException("decompressed size " + dsizeL + " too large");
            }
            int dsize = (int) dsizeL;
            boolean compressed = (flags & 1) == 1;
            int lvl = level(flags);
            if (compressed && lvl != 1 && lvl != 3) {
                throw new CorruptDataException("unsupported level " + lvl);
            }
            if (!compressed && csize != hdr + dsize) {
                throw new CorruptDataException("stored block size " + csize + " != header + " + dsize);
            }
            byte[] result;
            if (streamSize == 0 || (long) streamCounter + dsize - 1 >= streamSize) {
                result = new byte[dsize];
                if (!compressed) {
                    System.arraycopy(blk, off + hdr, result, 0, dsize);
                } else {
                    Arrays.fill(hash, -1);
                    core(blk, off, (int) csize, hdr, result, 0, dsize, 0, lvl);
                }
                streamCounter = 0;
                Arrays.fill(hash, -1);
            } else {
                if (!compressed) {
                    System.arraycopy(blk, off + hdr, stream, streamCounter, dsize);
                    Arrays.fill(hash, -1);
                } else {
                    core(blk, off, (int) csize, hdr, stream, streamCounter, dsize, 0, lvl);
                }
                result = Arrays.copyOfRange(stream, streamCounter, streamCounter + dsize);
                streamCounter += dsize;
            }
            return result;
        }

        private void core(byte[] blk, int bOff, int csize, int hdr, byte[] out, int d0, int size, int histStart, int lvl)
                throws CorruptDataException {
            int src = bOff + hdr;
            final int lastSrc = bOff + csize - 1;
            int dst = d0;
            final int lastDst = d0 + size - 1;
            int cword = 1;
            int lastHashed = d0 - 1;
            for (;;) {
                if (cword == 1) {
                    if (src + 3 > lastSrc) {
                        throw new CorruptDataException("control word beyond end of block");
                    }
                    cword = le32(blk, src);
                    src += 4;
                }
                if (src + 3 > lastSrc) {
                    throw new CorruptDataException("fetch beyond end of block");
                }
                int fetch = le32(blk, src);
                if ((cword & 1) == 1) {
                    cword >>>= 1;
                    int offset2;
                    int matchlen;
                    if (lvl == 1) {
                        offset2 = hash[(fetch >>> 4) & 0xfff];
                        if ((fetch & 0xf) != 0) {
                            matchlen = (fetch & 0xf) + 2;
                            src += 2;
                        } else {
                            matchlen = blk[src + 2] & 0xff;
                            src += 3;
                        }
                    } else {
                        int offset;
                        if ((fetch & 3) == 0) {
                            offset = (fetch & 0xff) >>> 2;
                            matchlen = 3;
                            src += 1;
                        } else if ((fetch & 2) == 0) {
                            offset = (fetch & 0xffff) >>> 2;
                            matchlen = 3;
                            src += 2;
                        } else if ((fetch & 1) == 0) {
                            offset = (fetch & 0xffff) >>> 6;
                            matchlen = ((fetch >>> 2) & 15) + 3;
                            src += 2;
                        } else if ((fetch & 127) != 3) {
                            offset = (fetch >>> 7) & 0x1ffff;
                            matchlen = ((fetch >>> 2) & 0x1f) + 2;
                            src += 3;
                        } else {
                            offset = fetch >>> 15;
                            matchlen = ((fetch >>> 7) & 255) + 3;
                            src += 4;
                        }
                        offset2 = dst - offset;
                    }
                    if (matchlen < 3 && lvl == 1) {
                        throw new CorruptDataException("match length " + matchlen + " at output " + (dst - d0));
                    }
                    if (offset2 < histStart || offset2 > dst - 3) {
                        throw new CorruptDataException("match source " + offset2 + " outside history at output " + (dst - d0));
                    }
                    if (matchlen > lastDst - dst - 3) {
                        throw new CorruptDataException("match of " + matchlen + " runs past the end at output " + (dst - d0));
                    }
                    for (int k = 0; k < matchlen; k++) {
                        out[dst + k] = out[offset2 + k];
                    }
                    dst += matchlen;
                    if (lvl == 1) {
                        lastHashed = updateHashUpto(out, lastHashed, dst - matchlen);
                        lastHashed = dst - 1;
                    }
                } else {
                    if (dst < lastDst - 10) {
                        int n = BITLUT[cword & 0xf];
                        System.arraycopy(blk, src, out, dst, n);
                        cword >>>= n;
                        dst += n;
                        src += n;
                        if (lvl == 1) {
                            lastHashed = updateHashUpto(out, lastHashed, dst - 3);
                        }
                    } else {
                        while (dst <= lastDst) {
                            if (cword == 1) {
                                src += 4;
                                cword = 0x80000000;
                            }
                            if (src > lastSrc) {
                                throw new CorruptDataException("literal beyond end of block");
                            }
                            out[dst++] = blk[src++];
                            cword >>>= 1;
                        }
                        if (lvl == 1) {
                            updateHashUpto(out, lastHashed, lastDst - 3);
                        }
                        return;
                    }
                }
            }
        }

        private int updateHashUpto(byte[] out, int lastHashed, int max) {
            while (lastHashed < max) {
                lastHashed++;
                hash[hash(le24(out, lastHashed))] = lastHashed;
            }
            return lastHashed;
        }
    }

    /** Self-test entry point (the full suite is in {@link SelfTest}). */
    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"quicklz"});
    }
}
