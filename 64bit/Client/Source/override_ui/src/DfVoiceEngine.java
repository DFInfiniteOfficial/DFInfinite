// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): the client's voice engine - the UDP link to the
// server's voice relay (dfhost.VoiceHub, wire format in its header), microphone capture while push-to-talk is held, and
// playback that mixes every nearby speaker (jitter buffer per speaker, distance gain from the server, left / right pan from
// the camera). javax.sound.sampled only (Java 6), no game classes: the game glue is DfUiVoice. Three daemon threads while
// voice is on: "dfui-voice-net" (receive + hello every 10 s), "dfui-voice-mic" (capture, only while talking + 30 s), and
// "dfui-voice-out" (the mixer, 40 ms frames, paced by the sound card).
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;

public final class DfVoiceEngine {
    static final int JITTER_START = 2;        // frames buffered before a speaker starts (80 ms)
    static final int JITTER_MAX = 8;          // more than this queued: the oldest are dropped (congestion / clock drift)
    static final long TAIL_MS = 200L;         // keep sending this long after the key is released (no clipped last word)
    static final long MIC_IDLE_MS = 30000L;   // the microphone is closed after this long without talking

    // ---- settings (DfUiVoice loads / saves them)
    public static volatile boolean enabled = true;
    public static volatile int outVolume = 100;       // % (0..200)
    public static volatile int micGain = 100;         // % (0..400)
    public static volatile String inputDevice = "";   // a mixer name, "" = the system default
    public static final Set muted = new HashSet();    // speaker names (lower case)

    // ---- state the HUD reads
    public static volatile boolean ptt;               // the key is held
    public static volatile boolean sending;           // frames are going out now
    public static volatile double micLevel;           // RMS of the last frame sent (0..1)
    public static volatile String status = "off";     // a short text for the settings window
    public static volatile String micError = "";
    public static volatile double rightX = 1, rightZ = 0;   // the camera's right vector (world x / z), set by DfUiVoice every frame

    /** a speaker heard recently */
    public static final class Speaker {
        public final int m;
        public volatile String name = "";
        public volatile long lastFrame;
        volatile int gain;
        volatile int dx, dz;
        final List queue = new ArrayList();           // byte[] frames (seq ascending), guarded by itself
        int lastSeq = -1;
        boolean started;
        int empty;
        long firstQueued;

        Speaker(int m) {
            this.m = m;
        }

        public boolean talking(long now) {
            return now - this.lastFrame < 350L;
        }
    }

    static final Map speakers = new HashMap();        // Integer M -> Speaker, guarded by speakers

    // ---- connection
    static volatile DatagramSocket sock;
    static volatile InetSocketAddress server;
    static volatile String serverHost = "";
    static volatile int myM;
    static volatile long token;
    public static volatile int rangeDm;
    public static volatile boolean welcomed;
    static volatile long lastHello, lastWelcome;
    static int seq;
    static Thread netT, micT, outT;
    static volatile long releasedAt;
    static final Object lock = new Object();
    public static volatile long framesSent, framesHeard, framesDropped;

    private DfVoiceEngine() {
    }

    static void log(String s) {
        DfUiVoice.log(s);
    }

    // ------------------------------------------------------------------------------------------------------- connect

    /** the server's hello: (re)connect to host:port as M with this login's token */
    public static void connect(String host, int port, int m, long tok, int range) {
        synchronized (lock) {
            boolean same = server != null && sock != null && myM == m && token == tok && server.getPort() == port
                    && host.equals(serverHost);
            rangeDm = range;
            if (same) return;
            close();
            try {
                server = new InetSocketAddress(host, port);
                serverHost = host;
                myM = m;
                token = tok;
                DatagramSocket s = new DatagramSocket();
                s.setSoTimeout(500);
                s.setReceiveBufferSize(1 << 17);
                sock = s;
                welcomed = false;
                status = "connecting to " + host + ":" + port;
                hello();
                netT = thread("dfui-voice-net", new Runnable() { public void run() { netLoop(); } });
                if (outT == null) outT = thread("dfui-voice-out", new Runnable() { public void run() { outLoop(); } });
                if (micT == null) micT = thread("dfui-voice-mic", new Runnable() { public void run() { micLoop(); } });
                log("voice: connecting to " + host + ":" + port + " as " + m + ", range " + (range / 10) + " m");
            } catch (Throwable t) {
                status = "cannot open the voice link: " + t;
                log("voice: " + status);
                sock = null;
            }
        }
    }

    static Thread thread(String name, Runnable r) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY - 1);
        t.start();
        return t;
    }

    /** logout / voice off / the server said off */
    public static void close() {
        synchronized (lock) {
            DatagramSocket s = sock;
            if (s != null) {
                try { send(s, header('B', 13)); } catch (Throwable t) { }
                s.close();
            }
            sock = null;
            server = null;
            welcomed = false;
            sending = false;
            status = "off";
            synchronized (speakers) { speakers.clear(); }
        }
    }

    public static boolean connected() {
        return sock != null && welcomed;
    }

    static byte[] header(char type, int len) {
        byte[] b = new byte[len];
        b[0] = (byte) type;
        int m = myM;
        long t = token;
        int o = type == 'H' ? 2 : 1;
        if (type == 'H') b[1] = 1;
        b[o] = (byte) (m >>> 24); b[o + 1] = (byte) (m >>> 16); b[o + 2] = (byte) (m >>> 8); b[o + 3] = (byte) m;
        for (int i = 0; i < 8; i++) b[o + 4 + i] = (byte) (t >>> (56 - 8 * i));
        return b;
    }

    static void send(DatagramSocket s, byte[] b) throws Exception {
        InetSocketAddress a = server;
        if (s != null && a != null) s.send(new DatagramPacket(b, b.length, a));
    }

    static void hello() {
        try {
            send(sock, header('H', 14));
            lastHello = System.currentTimeMillis();
        } catch (Throwable t) {
            status = "voice link error: " + t;
        }
    }

    static int i32(byte[] b, int o) {
        return (b[o] & 0xff) << 24 | (b[o + 1] & 0xff) << 16 | (b[o + 2] & 0xff) << 8 | (b[o + 3] & 0xff);
    }

    static void netLoop() {
        byte[] buf = new byte[2048];
        DatagramSocket mine = sock;
        while (mine != null && sock == mine) {
            long now = System.currentTimeMillis();
            if (now - lastHello > (welcomed ? 10000L : 2000L)) hello();
            if (welcomed && now - lastWelcome > 40000L) {
                welcomed = false;
                status = "voice server not answering";
            }
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            try {
                mine.receive(p);
            } catch (java.net.SocketTimeoutException e) {
                continue;
            } catch (Throwable e) {
                if (sock != mine) return;
                continue;
            }
            try {
                packet(buf, p.getLength(), now);
            } catch (Throwable t) {
                // a broken packet is dropped
            }
        }
    }

    static void packet(byte[] b, int n, long now) {
        if (n < 1) return;
        if (b[0] == 'W' && n >= 7) {
            if (!welcomed) log("voice: connected (range " + (((b[5] & 0xff) << 8 | (b[6] & 0xff)) / 10) + " m)");
            welcomed = true;
            lastWelcome = now;
            rangeDm = (b[5] & 0xff) << 8 | (b[6] & 0xff);
            status = "connected";
            return;
        }
        if (b[0] == 'n' && n >= 6) {
            int len = Math.min(b[5] & 0xff, n - 6);
            String name;
            try { name = new String(b, 6, len, "UTF-8"); } catch (Exception e) { return; }
            speaker(i32(b, 1)).name = name;
            return;
        }
        if (b[0] != 'v' || n < 14) return;
        Speaker s = speaker(i32(b, 1));
        if (!enabled || isMuted(s.name)) return;
        int sq = (b[5] & 0xff) << 8 | (b[6] & 0xff);
        s.gain = b[8] & 0xff;
        s.dx = (short) ((b[9] & 0xff) << 8 | (b[10] & 0xff));
        s.dz = (short) ((b[11] & 0xff) << 8 | (b[12] & 0xff));
        byte[] f = new byte[n - 13 + 3];
        f[0] = b[5];                                 // seq, flags kept in front of the payload
        f[1] = b[6];
        f[2] = b[7];
        System.arraycopy(b, 13, f, 3, n - 13);
        framesHeard++;
        synchronized (s.queue) {
            if (s.lastSeq >= 0 && !newer(sq, s.lastSeq)) return;          // late or duplicate
            int at = s.queue.size();
            while (at > 0 && newer(seqOf((byte[]) s.queue.get(at - 1)), sq)) at--;
            if (at > 0 && seqOf((byte[]) s.queue.get(at - 1)) == sq) return;
            s.queue.add(at, f);
            if (s.queue.size() == 1) s.firstQueued = now;
            while (s.queue.size() > JITTER_MAX) { s.queue.remove(0); framesDropped++; }
        }
        s.lastFrame = now;
    }

    static int seqOf(byte[] f) {
        return (f[0] & 0xff) << 8 | (f[1] & 0xff);
    }

    /** a is after b (16-bit sequence numbers that wrap) */
    static boolean newer(int a, int b) {
        int d = (a - b) & 0xffff;
        return d != 0 && d < 0x8000;
    }

    static Speaker speaker(int m) {
        synchronized (speakers) {
            Integer k = new Integer(m);
            Speaker s = (Speaker) speakers.get(k);
            if (s == null) {
                s = new Speaker(m);
                speakers.put(k, s);
            }
            return s;
        }
    }

    /** the speakers heard in the last `ms` (for the HUD and the mute list) */
    public static List recent(long ms) {
        long now = System.currentTimeMillis();
        List l = new ArrayList();
        synchronized (speakers) {
            for (Iterator it = speakers.values().iterator(); it.hasNext();) {
                Speaker s = (Speaker) it.next();
                if (s.lastFrame > 0 && now - s.lastFrame < ms && s.name.length() > 0) l.add(s);
            }
        }
        return l;
    }

    public static boolean isMuted(String name) {
        if (name == null || name.length() == 0) return false;
        synchronized (muted) { return muted.contains(name.toLowerCase()); }
    }

    public static void setMuted(String name, boolean on) {
        if (name == null || name.length() == 0) return;
        synchronized (muted) {
            if (on) muted.add(name.toLowerCase());
            else muted.remove(name.toLowerCase());
        }
    }

    // ------------------------------------------------------------------------------------------------------- talking

    /** push-to-talk key down / up (DfUiVoice) */
    public static void key(boolean down) {
        if (down == ptt) return;
        ptt = down;
        if (!down) releasedAt = System.currentTimeMillis();
    }

    static boolean wantSend(long now) {
        return enabled && connected() && (ptt || now - releasedAt < TAIL_MS);
    }

    static void micLoop() {
        TargetDataLine line = null;
        int factor = 1;
        byte[] raw = null;
        short[] pcm = new short[DfVoiceCodec.FRAME];
        DfVoiceCodec.State st = new DfVoiceCodec.State();
        long lastTalk = 0;
        String openFor = null;
        boolean wasSending = false;
        while (true) {
            try {
                long now = System.currentTimeMillis();
                boolean want = wantSend(now);
                if (want) lastTalk = now;
                if (line != null && (!inputDevice.equals(openFor) || (!want && now - lastTalk > MIC_IDLE_MS) || !enabled)) {
                    line.close();
                    line = null;
                    log("voice: microphone closed");
                }
                if (!want) {
                    if (wasSending) {
                        wasSending = false;
                        sending = false;
                        micLevel = 0;
                        if (line != null) { line.stop(); line.flush(); }
                    }
                    Thread.sleep(10);
                    continue;
                }
                if (line == null) {
                    int[] rates = {8000, 16000, 48000, 32000, 24000};
                    String err = "";
                    for (int i = 0; i < rates.length && line == null; i++) {
                        try {
                            AudioFormat fmt = new AudioFormat(rates[i], 16, 1, true, false);
                            DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
                            Mixer mx = mixer(inputDevice, info);
                            TargetDataLine l = (TargetDataLine) (mx != null ? mx.getLine(info) : AudioSystem.getLine(info));
                            l.open(fmt, rates[i] / 1000 * 2 * 40 * 4);       // 4 frames of buffer
                            line = l;
                            factor = rates[i] / DfVoiceCodec.RATE;
                        } catch (Throwable t) {
                            err = t.toString();
                        }
                    }
                    openFor = inputDevice;
                    if (line == null) {
                        micError = "no microphone could be opened" + (err.length() > 0 ? ": " + err : "");
                        log("voice: " + micError);
                        Thread.sleep(2000);
                        continue;
                    }
                    micError = "";
                    raw = new byte[DfVoiceCodec.FRAME * factor * 2];
                    log("voice: microphone open at " + factor * 8 + " kHz" + (inputDevice.length() > 0 ? " (" + inputDevice + ")" : ""));
                }
                if (!wasSending) {
                    wasSending = true;
                    line.flush();
                    line.start();
                }
                int got = 0;
                while (got < raw.length) {
                    int r = line.read(raw, got, raw.length - got);
                    if (r <= 0) break;
                    got += r;
                }
                if (got < raw.length) continue;
                micLevel = DfVoiceCodec.down(raw, factor, pcm, DfVoiceCodec.FRAME, micGain / 100.0);
                boolean last = !ptt && System.currentTimeMillis() - releasedAt >= TAIL_MS - 45;
                byte[] pkt = header('V', 16 + DfVoiceCodec.BYTES);
                int s = seq++ & 0xffff;
                pkt[13] = (byte) (s >> 8);
                pkt[14] = (byte) s;
                pkt[15] = (byte) (last ? 1 : 0);
                DfVoiceCodec.encode(pcm, DfVoiceCodec.FRAME, st, pkt, 16);
                send(sock, pkt);
                sending = true;
                framesSent++;
            } catch (Throwable t) {
                micError = t.toString();
                try { if (line != null) line.close(); } catch (Throwable u) { }
                line = null;
                try { Thread.sleep(1000); } catch (InterruptedException e) { }
            }
        }
    }

    /** the mixer named `name` that has this line, or null (= the default) */
    static Mixer mixer(String name, Line.Info info) {
        if (name == null || name.length() == 0) return null;
        Mixer.Info[] all = AudioSystem.getMixerInfo();
        for (int i = 0; i < all.length; i++) {
            if (!all[i].getName().equals(name)) continue;
            Mixer m = AudioSystem.getMixer(all[i]);
            if (m.isLineSupported(info)) return m;
        }
        return null;
    }

    /** the names of the microphones (mixers with a capture line) */
    public static List inputDevices() {
        List l = new ArrayList();
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, new AudioFormat(16000, 16, 1, true, false));
            Mixer.Info[] all = AudioSystem.getMixerInfo();
            for (int i = 0; i < all.length; i++) {
                try {
                    if (AudioSystem.getMixer(all[i]).isLineSupported(info)) l.add(all[i].getName());
                } catch (Throwable t) {
                    // a device that cannot be asked is left out
                }
            }
        } catch (Throwable t) {
            // no sound system
        }
        return l;
    }

    // ------------------------------------------------------------------------------------------------------- playback

    static void outLoop() {
        SourceDataLine line = null;
        int up = 1;
        short[] dec = new short[DfVoiceCodec.FRAME];
        int[] mixL = new int[DfVoiceCodec.FRAME], mixR = new int[DfVoiceCodec.FRAME];
        byte[] out = null;
        while (true) {
            try {
                if (!enabled || sock == null) {
                    if (line != null) { line.close(); line = null; }
                    Thread.sleep(50);
                    continue;
                }
                if (line == null) {
                    int[] rates = {8000, 16000, 48000, 32000, 24000};
                    for (int i = 0; i < rates.length && line == null; i++) {
                        try {
                            AudioFormat fmt = new AudioFormat(rates[i], 16, 2, true, false);
                            SourceDataLine l = AudioSystem.getSourceDataLine(fmt);
                            l.open(fmt, rates[i] / 1000 * 4 * 40 * 3);        // 3 frames (120 ms) of buffer
                            l.start();
                            line = l;
                            up = rates[i] / DfVoiceCodec.RATE;
                        } catch (Throwable t) {
                            // next rate
                        }
                    }
                    if (line == null) {
                        status = "no sound output for voice";
                        Thread.sleep(2000);
                        continue;
                    }
                    out = new byte[DfVoiceCodec.FRAME * up * 4];
                }
                java.util.Arrays.fill(mixL, 0);
                java.util.Arrays.fill(mixR, 0);
                long now = System.currentTimeMillis();
                Object[] all;
                synchronized (speakers) { all = speakers.values().toArray(); }
                double vol = outVolume / 100.0;
                for (int i = 0; i < all.length; i++) {
                    Speaker s = (Speaker) all[i];
                    byte[] f = null;
                    synchronized (s.queue) {
                        if (!s.started) {
                            if (s.queue.size() >= JITTER_START || (!s.queue.isEmpty() && now - s.firstQueued > 120L)) s.started = true;
                        }
                        if (s.started) {
                            if (s.queue.isEmpty()) {
                                if (++s.empty > 10) { s.started = false; s.empty = 0; }
                            } else {
                                f = (byte[]) s.queue.remove(0);
                                s.empty = 0;
                                s.lastSeq = seqOf(f);
                                if ((f[2] & 1) != 0) s.started = false;              // end of the talk spurt
                                if (!s.queue.isEmpty()) s.firstQueued = now;
                            }
                        }
                    }
                    if (f == null || isMuted(s.name)) continue;
                    int n = DfVoiceCodec.decode(f, 3, f.length - 3, dec);
                    double g = s.gain / 255.0 * vol;
                    double d = Math.sqrt((double) s.dx * s.dx + (double) s.dz * s.dz);
                    double pan = d < 5 ? 0 : (s.dx * rightX + s.dz * rightZ) / d;   // -1 left .. +1 right
                    double gl = g * Math.min(1.0, 1.0 - 0.7 * pan), gr = g * Math.min(1.0, 1.0 + 0.7 * pan);
                    for (int k = 0; k < n; k++) {
                        mixL[k] += (int) (dec[k] * gl);
                        mixR[k] += (int) (dec[k] * gr);
                    }
                }
                int o = 0;
                for (int k = 0; k < DfVoiceCodec.FRAME; k++) {
                    int l = Math.max(-32768, Math.min(32767, mixL[k])), r = Math.max(-32768, Math.min(32767, mixR[k]));
                    int nl = k + 1 < DfVoiceCodec.FRAME ? Math.max(-32768, Math.min(32767, mixL[k + 1])) : l;
                    int nr = k + 1 < DfVoiceCodec.FRAME ? Math.max(-32768, Math.min(32767, mixR[k + 1])) : r;
                    for (int u = 0; u < up; u++) {                         // linear up-sampling to the line's rate
                        int sl = l + (nl - l) * u / up, sr = r + (nr - r) * u / up;
                        out[o++] = (byte) sl; out[o++] = (byte) (sl >> 8);
                        out[o++] = (byte) sr; out[o++] = (byte) (sr >> 8);
                    }
                }
                line.write(out, 0, out.length);                             // blocks: the sound card paces the mixer
                // forget speakers not heard for 5 minutes
                if ((framesHeard & 255) == 0) {
                    synchronized (speakers) {
                        for (Iterator it = speakers.values().iterator(); it.hasNext();) {
                            Speaker s = (Speaker) it.next();
                            if (now - s.lastFrame > 300000L && s.lastFrame > 0) it.remove();
                        }
                    }
                }
            } catch (Throwable t) {
                try { if (line != null) line.close(); } catch (Throwable u) { }
                line = null;
                try { Thread.sleep(1000); } catch (InterruptedException e) { }
            }
        }
    }
}
