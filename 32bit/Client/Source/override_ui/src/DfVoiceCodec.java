// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): the voice codec - IMA ADPCM, 4 bits a sample, at
// 8 kHz mono (32 kbit/s), one self-contained frame per packet (3-byte header: predictor int16 + step index, then two samples
// a byte, low nibble first), so a lost packet never breaks the next one. Plus the rate helpers (capture at 8/16/48 kHz ->
// 8 kHz, 8 kHz -> the playback rate). Pure Java (no game classes): main() is the headless loopback test.
public final class DfVoiceCodec {
    public static final int RATE = 8000;
    public static final int FRAME = 320;                    // samples per frame = 40 ms at 8 kHz
    public static final int BYTES = 3 + FRAME / 2;          // 163 bytes per encoded frame

    private static final int[] STEP = {
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060,
        1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
        7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767};
    private static final int[] INDEX = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};

    private DfVoiceCodec() {
    }

    /** the encoder's running state (kept across frames for a smooth predictor; each frame still carries it) */
    public static final class State {
        int pred, index;
    }

    /** n samples (16-bit) -> header + n / 2 bytes into out at off; returns the byte count */
    public static int encode(short[] pcm, int n, State st, byte[] out, int off) {
        int pred = st.pred, index = st.index;
        out[off] = (byte) pred;
        out[off + 1] = (byte) (pred >> 8);
        out[off + 2] = (byte) index;
        int o = off + 3;
        for (int i = 0; i < n; i++) {
            int step = STEP[index];
            int diff = pcm[i] - pred;
            int code = 0;
            if (diff < 0) {
                code = 8;
                diff = -diff;
            }
            int delta = step >> 3;
            if (diff >= step) { code |= 4; diff -= step; delta += step; }
            step >>= 1;
            if (diff >= step) { code |= 2; diff -= step; delta += step; }
            step >>= 1;
            if (diff >= step) { code |= 1; delta += step; }
            pred += (code & 8) != 0 ? -delta : delta;
            if (pred > 32767) pred = 32767;
            else if (pred < -32768) pred = -32768;
            index += INDEX[code];
            if (index < 0) index = 0;
            else if (index > 88) index = 88;
            if ((i & 1) == 0) out[o] = (byte) code;
            else out[o++] |= (byte) (code << 4);
        }
        if ((n & 1) != 0) o++;
        st.pred = pred;
        st.index = index;
        return o - off;
    }

    /** one frame (header + nibbles, len bytes) -> samples; returns the sample count, 0 for a broken frame */
    public static int decode(byte[] in, int off, int len, short[] out) {
        if (len < 4) return 0;
        int pred = (short) ((in[off] & 0xff) | (in[off + 1] << 8));
        int index = in[off + 2] & 0xff;
        if (index > 88) return 0;
        int n = Math.min(out.length, (len - 3) * 2);
        for (int i = 0; i < n; i++) {
            int b = in[off + 3 + (i >> 1)] & 0xff;
            int code = (i & 1) == 0 ? b & 15 : b >> 4;
            int step = STEP[index];
            int delta = step >> 3;
            if ((code & 4) != 0) delta += step;
            if ((code & 2) != 0) delta += step >> 1;
            if ((code & 1) != 0) delta += step >> 2;
            pred += (code & 8) != 0 ? -delta : delta;
            if (pred > 32767) pred = 32767;
            else if (pred < -32768) pred = -32768;
            index += INDEX[code];
            if (index < 0) index = 0;
            else if (index > 88) index = 88;
            out[i] = (short) pred;
        }
        return n;
    }

    /** 16-bit little-endian mono at `factor` x 8 kHz -> 8 kHz (box average of each group), times gain; returns the RMS (0..1) */
    public static double down(byte[] raw, int factor, short[] out, int n, double gain) {
        double sum = 0;
        for (int i = 0; i < n; i++) {
            int acc = 0;
            for (int k = 0; k < factor; k++) {
                int j = (i * factor + k) * 2;
                acc += (short) ((raw[j] & 0xff) | (raw[j + 1] << 8));
            }
            double v = acc / (double) factor * gain;
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            out[i] = (short) v;
            sum += v * v;
        }
        return Math.sqrt(sum / Math.max(1, n)) / 32768.0;
    }

    // ------------------------------------------------------------------------------------------------- loopback test

    /** java -cp Source/override_ui DfVoiceCodec : encode/decode a sweep, a voice-like mix and silence; SNR must be usable */
    public static void main(String[] args) {
        int fails = 0;
        short[] in = new short[FRAME * 25];                     // 1 s
        for (int i = 0; i < in.length; i++) {
            double t = i / (double) RATE;
            double f = 150 + 1800 * t;                          // a 150 -> 1950 Hz sweep plus a 220 Hz voice-like tone
            in[i] = (short) (9000 * Math.sin(2 * Math.PI * f * t) + 5000 * Math.sin(2 * Math.PI * 220 * t) * Math.sin(2 * Math.PI * 3 * t));
        }
        State st = new State();
        byte[] pkt = new byte[BYTES];
        short[] fr = new short[FRAME], dec = new short[FRAME];
        double sig = 0, err = 0;
        int frames = 0, bytes = 0;
        for (int f = 0; f < in.length / FRAME; f++) {
            System.arraycopy(in, f * FRAME, fr, 0, FRAME);
            int len = encode(fr, FRAME, st, pkt, 0);
            bytes += len;
            int n = decode(pkt, 0, len, dec);
            if (n != FRAME) fails++;
            for (int i = 0; i < FRAME; i++) {
                sig += (double) fr[i] * fr[i];
                double e = fr[i] - dec[i];
                err += e * e;
            }
            frames++;
        }
        double snr = 10 * Math.log10(sig / Math.max(1, err));
        System.out.println((snr > 15 ? "PASS" : "FAIL") + " loopback SNR " + Math.round(snr * 10) / 10.0 + " dB over " + frames + " frames");
        if (snr <= 15) fails++;
        System.out.println((bytes == frames * BYTES ? "PASS" : "FAIL") + " frame size " + (bytes / frames) + " bytes = " + (bytes * 8 / 1000) + " kbit/s payload");
        if (bytes != frames * BYTES) fails++;
        // a lost frame: the next one decodes on its own (its header carries the state)
        State s2 = new State();
        byte[] a = new byte[BYTES], b = new byte[BYTES];
        System.arraycopy(in, 0, fr, 0, FRAME);
        encode(fr, FRAME, s2, a, 0);
        System.arraycopy(in, FRAME, fr, 0, FRAME);
        encode(fr, FRAME, s2, b, 0);
        decode(b, 0, BYTES, dec);
        double e2 = 0, s2s = 0;
        for (int i = 0; i < FRAME; i++) { double e = fr[i] - dec[i]; e2 += e * e; s2s += (double) fr[i] * fr[i]; }
        double snr2 = 10 * Math.log10(s2s / Math.max(1, e2));
        System.out.println((snr2 > 15 ? "PASS" : "FAIL") + " frame 2 decoded without frame 1: SNR " + Math.round(snr2 * 10) / 10.0 + " dB");
        if (snr2 <= 15) fails++;
        // silence stays silent
        short[] z = new short[FRAME];
        int len = encode(z, FRAME, new State(), pkt, 0);
        decode(pkt, 0, len, dec);
        int peak = 0;
        for (int i = 0; i < FRAME; i++) peak = Math.max(peak, Math.abs(dec[i]));
        System.out.println((peak < 64 ? "PASS" : "FAIL") + " silence peak " + peak);
        if (peak >= 64) fails++;
        // a broken frame is refused, never an exception
        byte[] bad = new byte[]{1, 2, (byte) 200, 4, 5};
        System.out.println((decode(bad, 0, bad.length, dec) == 0 ? "PASS" : "FAIL") + " broken frame (index 200) refused");
        if (decode(bad, 0, bad.length, dec) != 0) fails++;
        // down-sampling 16 kHz -> 8 kHz with gain 2 and the RMS level
        byte[] raw = new byte[FRAME * 2 * 2];
        for (int i = 0; i < FRAME * 2; i++) { short v = (short) (i % 2 == 0 ? 1000 : 3000); raw[i * 2] = (byte) v; raw[i * 2 + 1] = (byte) (v >> 8); }
        double rms = down(raw, 2, fr, FRAME, 2.0);
        System.out.println((fr[0] == 4000 && Math.abs(rms - 4000 / 32768.0) < 1e-3 ? "PASS" : "FAIL") + " 16 kHz -> 8 kHz box average x2 gain = " + fr[0] + ", rms " + rms);
        if (fr[0] != 4000) fails++;
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
