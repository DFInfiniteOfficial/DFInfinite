package dfhost.net;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * The per-socket mangler chain of IP::TCPSocket (3 slots at sock+0xc8/+0xcc/+0xd0).
 *
 * <p>Observed in sfmiddleware.dll:
 * <ul>
 * <li>send (FUN_00a88460): every buffer that FUN_00a7a080 queued (one encoder batch) is passed through
 *     slot0, slot1, slot2 with dir = 1, then written in chunks of at most 0x2000 bytes;</li>
 * <li>receive (FUN_00a88860): every recv() chunk (4 KB reads, FUN_00a88df0) is passed through slot2,
 *     slot1, slot0 with dir = 0;</li>
 * <li>slot0 is never set, slot1 = BufferManglerQuickLZ, slot2 = BufferManglerCipher&lt;RC4|Rabbit&gt;; both
 *     are null until the client handles ConnectionSetupResponse (FUN_00a770c0), so the handshake up to
 *     and including 2008 is plaintext and uncompressed;</li>
 * <li>QuickLZ send (FUN_00a6b200): the whole batch becomes exactly one QuickLZ block;</li>
 * <li>QuickLZ receive (FUN_00a6b080): input is accumulated; while at least 9 bytes are buffered the
 *     header is read; decompressed size 0 or compressed size 0 is an error; an incomplete block waits
 *     for more input; complete blocks are decompressed in order (blocks span recv chunks).</li>
 * </ul>
 * So the order is: send = QuickLZ then cipher; receive = cipher then QuickLZ.
 */
public final class Mangler {

    /** A byte-stream cipher state for one direction. */
    public interface Cipher {
        void process(byte[] b, int off, int len);

        String name();
    }

    private Mangler() {
    }

    /** Outgoing direction of one connection. */
    public static final class Send {
        private QuickLZ.Compressor qlz;
        private Cipher cipher;

        /** Installs QuickLZ and the cipher (what the peer does on ConnectionSetupResponse). */
        public synchronized void install(QuickLZ.Compressor compressor, Cipher c) {
            this.qlz = compressor;
            this.cipher = c;
        }

        public synchronized boolean isActive() {
            return qlz != null || cipher != null;
        }

        /** Mangles one batch; returns the bytes to write to the socket. */
        public synchronized byte[] mangle(byte[] batch) {
            byte[] out = batch;
            if (qlz != null) {
                out = qlz.compress(batch, 0, batch.length);
            } else {
                out = Arrays.copyOf(batch, batch.length);
            }
            if (cipher != null) {
                cipher.process(out, 0, out.length);
            }
            return out;
        }
    }

    /** Incoming direction of one connection. */
    public static final class Recv {
        private QuickLZ.Decompressor qlz;
        private Cipher cipher;
        private byte[] pending = new byte[0];
        private int pendingLen;

        public synchronized void install(QuickLZ.Decompressor decompressor, Cipher c) {
            this.qlz = decompressor;
            this.cipher = c;
        }

        public synchronized boolean isActive() {
            return qlz != null || cipher != null;
        }

        /** Bytes received but not yet forming a complete QuickLZ block. */
        public synchronized int pendingCompressedBytes() {
            return pendingLen;
        }

        /**
         * Mangles one received chunk; returns the plaintext record bytes that became available
         * (possibly none while a QuickLZ block is incomplete).
         */
        public synchronized byte[] mangle(byte[] chunk, int off, int len) throws QuickLZ.CorruptDataException {
            byte[] data = Arrays.copyOfRange(chunk, off, off + len);
            if (cipher != null) {
                cipher.process(data, 0, data.length);
            }
            if (qlz == null) {
                return data;
            }
            append(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int pos = 0;
            while (pendingLen - pos >= 9) {
                long dsize = QuickLZ.sizeDecompressed(pending, pos);
                if (dsize == 0) {
                    throw new QuickLZ.CorruptDataException("block announces 0 decompressed bytes");
                }
                long csize = QuickLZ.sizeCompressed(pending, pos);
                if (csize == 0) {
                    throw new QuickLZ.CorruptDataException("block announces 0 compressed bytes");
                }
                if (csize > QuickLZ.MAX_BLOCK + 409L || dsize > QuickLZ.MAX_BLOCK) {
                    throw new QuickLZ.CorruptDataException("block header announces " + csize + "/" + dsize + " bytes");
                }
                if (pendingLen - pos < csize) {
                    break;
                }
                byte[] plain = qlz.decompress(pending, pos, (int) csize);
                out.write(plain, 0, plain.length);
                pos += (int) csize;
            }
            if (pos > 0) {
                System.arraycopy(pending, pos, pending, 0, pendingLen - pos);
                pendingLen -= pos;
            }
            return out.toByteArray();
        }

        private void append(byte[] data) {
            if (pendingLen + data.length > pending.length) {
                pending = Arrays.copyOf(pending, Math.max(pending.length * 2, pendingLen + data.length));
            }
            System.arraycopy(data, 0, pending, pendingLen, data.length);
            pendingLen += data.length;
        }
    }

    public static void main(String[] args) throws Exception {
        SelfTest.main(new String[] {"mangler"});
    }
}
