package dfhost;

import java.io.File;
import java.io.FileInputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * [proximity voice 2026-10-24, notes/voice_chat.md] The voice relay of one GameLogic: a UDP socket (dfhost.voice.port,
 * default 21050 + the stack's port offset) that takes voice frames from players and forwards each frame ONLY to the
 * players within range (positions from the game thread, {@link #positions}). No game classes (self test: main()).
 *
 * Authentication = the game session: a player gets a random 64-bit token over his own game connection (the chat
 * notification "[voice] hello ..." that DfVoiceServer sends to his character only, after he asked with "!voice hello").
 * A UDP packet counts only when it carries the (M, token) pair of a character that is online on this GameLogic now;
 * voice frames also have to come from the address the HELLO came from. Tokens die when the character leaves.
 *
 * Wire (big endian):
 *   C->S  'H' ver=1 M(4) token(8)                         hello / keepalive (every 10 s); answer 'W' M(4) rangeDm(2)
 *   C->S  'V' M(4) token(8) seq(2) flags(1) payload(<=600)  a voice frame (flags bit 0 = last frame of a talk spurt)
 *   C->S  'B' M(4) token(8)                                voice off: nothing is forwarded to him any more
 *   S->C  'v' speaker(4) seq(2) flags(1) gain(1) dx(2) dz(2) payload   gain 0..255 by distance; dx/dz = speaker - listener, dm
 *   S->C  'n' speaker(4) len(1) utf8 name                    the speaker's name (before his first frame, then every 10 s)
 */
public final class VoiceHub implements Runnable {
    public static final int MAX_PAYLOAD = 600;
    static final long CLIENT_TIMEOUT = 45000L;      // no hello / frame for this long: endpoint dropped
    static final long NAME_EVERY = 10000L;

    /** one online character (position from the game thread) */
    public static final class Pos {
        public final int m;
        public final String name;
        public final float x, y, z;

        public Pos(int m, String name, float x, float y, float z) {
            this.m = m;
            this.name = name;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    static final class Client {
        final int m;
        final long token;
        SocketAddress addr;
        long lastHeard;
        boolean listening = true;
        double bucket = 10;          // token bucket: frames per second (rate limit)
        long bucketAt;

        Client(int m, long token) {
            this.m = m;
            this.token = token;
        }
    }

    private final SecureRandom rnd = new SecureRandom();
    private final Map<Integer, Client> clients = new HashMap<Integer, Client>();   // M -> client (token issued)
    private volatile Map<Integer, Pos> positions = new HashMap<Integer, Pos>();
    private final Map<Long, Long> nameSent = new HashMap<Long, Long>();             // (listener << 32 | speaker) -> ms
    private DatagramSocket socket;
    private Thread thread;
    public volatile double range = 35.0;
    public volatile boolean enabled = true;
    public volatile int maxFps = 30;                 // frames per second per speaker (40 ms frames = 25)
    public final int port;
    // counters (report)
    public volatile long framesIn, framesOut, dropAuth, dropRate, dropRange, hellos, bytesOut;

    public VoiceHub(int port) {
        this.port = port;
    }

    // ------------------------------------------------------------------------------------------------------------ setup

    public synchronized void start(String bind) throws Exception {
        if (this.socket != null) return;
        InetAddress a = bind == null || bind.length() == 0 ? null : InetAddress.getByName(bind);
        this.socket = new DatagramSocket(new InetSocketAddress(a, this.port));
        this.socket.setReceiveBufferSize(1 << 18);
        this.socket.setSendBufferSize(1 << 18);
        this.thread = new Thread(this, "dfhost-voice-" + this.port);
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public synchronized void stop() {
        if (this.socket != null) this.socket.close();
        this.socket = null;
    }

    public int localPort() {
        DatagramSocket s = this.socket;
        return s == null ? -1 : s.getLocalPort();
    }

    /** the default voice port: dfhost.voice.port, else 21050 + the stack's port offset (dfhost.stackId=dfi<offset>:<host>) */
    public static int defaultPort() {
        String p = System.getProperty("dfhost.voice.port");
        if (p != null) {
            try { return Integer.parseInt(p.trim()); } catch (NumberFormatException e) { }
        }
        int off = 0;
        String id = System.getProperty("dfhost.stackId", "");
        if (id.startsWith("dfi")) {
            int c = id.indexOf(':');
            try { off = Integer.parseInt(id.substring(3, c < 0 ? id.length() : c)); } catch (Exception e) { off = 0; }
        }
        return 21050 + off;
    }

    /** the address players send voice to: dfhost.voice.publicHost, else the first non-loopback IPv4 of this host, else "-" */
    public static String publicHost() {
        String h = System.getProperty("dfhost.voice.publicHost");
        if (h != null && h.trim().length() > 0) return h.trim();
        try {
            for (Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces(); e != null && e.hasMoreElements();) {
                NetworkInterface ni = e.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (Enumeration<InetAddress> a = ni.getInetAddresses(); a.hasMoreElements();) {
                    InetAddress x = a.nextElement();
                    if (x instanceof Inet4Address && !x.isLoopbackAddress() && !x.isLinkLocalAddress()) return x.getHostAddress();
                }
            }
        } catch (Throwable t) {
            // no interface list: the client falls back to 127.0.0.1
        }
        return "-";
    }

    /** dfhost.voice.file (properties: range, enabled, maxFps), re-read by the caller every 30 s */
    public void readConfig(File f) {
        double r = Double.parseDouble(System.getProperty("dfhost.voice.range", "35"));
        boolean on = !"false".equalsIgnoreCase(System.getProperty("dfhost.voice", "true"));
        int fps = Integer.parseInt(System.getProperty("dfhost.voice.maxFps", "30"));
        if (f != null && f.isFile()) {
            Properties p = new Properties();
            try {
                FileInputStream in = new FileInputStream(f);
                try { p.load(in); } finally { in.close(); }
                r = Double.parseDouble(p.getProperty("range", String.valueOf(r)).trim());
                on = !"false".equalsIgnoreCase(p.getProperty("enabled", String.valueOf(on)).trim());
                fps = Integer.parseInt(p.getProperty("maxFps", String.valueOf(fps)).trim());
            } catch (Exception e) {
                // a broken file keeps the defaults
            }
        }
        this.range = Math.max(2.0, Math.min(200.0, r));
        this.enabled = on;
        this.maxFps = Math.max(5, Math.min(100, fps));
    }

    // ------------------------------------------------------------------------------------------------------ game thread

    /** the token of character m for this login (a new one when he has none) */
    public synchronized long issue(int m) {
        Client c = this.clients.get(m);
        if (c == null) {
            long t;
            do { t = this.rnd.nextLong(); } while (t == 0L);
            c = new Client(m, t);
            this.clients.put(m, c);
        }
        return c.token;
    }

    public synchronized boolean hasToken(int m) {
        return this.clients.containsKey(m);
    }

    /** the online characters with their positions; characters not in the list lose their token */
    public void positions(List<Pos> list) {
        Map<Integer, Pos> p = new HashMap<Integer, Pos>();
        for (Pos x : list) p.put(x.m, x);
        this.positions = p;
        synchronized (this) {
            for (Iterator<Integer> it = this.clients.keySet().iterator(); it.hasNext();) if (!p.containsKey(it.next())) it.remove();
            if (this.nameSent.size() > 20000) this.nameSent.clear();
        }
    }

    public synchronized void forget(int m) {
        this.clients.remove(m);
    }

    public synchronized int connected() {
        int n = 0;
        for (Client c : this.clients.values()) if (c.addr != null) n++;
        return n;
    }

    public synchronized int issued() {
        return this.clients.size();
    }

    // ------------------------------------------------------------------------------------------------------ the relay

    public void run() {
        byte[] buf = new byte[2048];
        DatagramPacket in = new DatagramPacket(buf, buf.length);
        while (true) {
            DatagramSocket s = this.socket;
            if (s == null || s.isClosed()) return;
            try {
                in.setLength(buf.length);
                s.receive(in);
                this.packet(s, buf, in.getLength(), in.getSocketAddress());
            } catch (java.net.SocketException e) {
                if (this.socket == null || s.isClosed()) return;
            } catch (Throwable t) {
                // one bad packet never stops the relay
            }
        }
    }

    static int i32(byte[] b, int o) {
        return (b[o] & 0xff) << 24 | (b[o + 1] & 0xff) << 16 | (b[o + 2] & 0xff) << 8 | (b[o + 3] & 0xff);
    }

    static long i64(byte[] b, int o) {
        return ((long) i32(b, o) << 32) | (i32(b, o + 4) & 0xffffffffL);
    }

    static void put32(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    static void put16(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 8); b[o + 1] = (byte) v;
    }

    /** the client of an authentic (M, token) pair, or null */
    private Client auth(byte[] b, int off) {
        int m = i32(b, off);
        long t = i64(b, off + 4);
        Client c = this.clients.get(m);
        return c != null && c.token == t ? c : null;
    }

    void packet(DatagramSocket s, byte[] b, int n, SocketAddress from) throws Exception {
        if (n < 1) return;
        long now = System.currentTimeMillis();
        byte type = b[0];
        if (type == 'H') {
            if (n < 14) return;
            Client c;
            synchronized (this) {
                c = this.auth(b, 2);
                if (c == null) { this.dropAuth++; return; }
                c.addr = from;
                c.lastHeard = now;
                c.listening = true;
            }
            this.hellos++;
            byte[] w = new byte[7];
            w[0] = 'W';
            put32(w, 1, c.m);
            put16(w, 5, (int) Math.round(this.range * 10));
            s.send(new DatagramPacket(w, w.length, from));
            return;
        }
        if (type == 'B') {
            if (n < 13) return;
            synchronized (this) {
                Client c = this.auth(b, 1);
                if (c == null) { this.dropAuth++; return; }
                c.listening = false;
                c.lastHeard = now;
            }
            return;
        }
        if (type != 'V' || n < 16 || n - 16 > MAX_PAYLOAD) return;
        this.framesIn++;
        if (!this.enabled) return;
        Client sp;
        List<Client> targets = new ArrayList<Client>();
        Map<Integer, Pos> pos = this.positions;
        synchronized (this) {
            sp = this.auth(b, 1);
            if (sp == null || sp.addr == null || !sp.addr.equals(from)) { this.dropAuth++; return; }
            sp.lastHeard = now;
            // rate limit: maxFps frames a second, a burst of 10
            sp.bucket = Math.min(10, sp.bucket + (now - sp.bucketAt) * this.maxFps / 1000.0);
            sp.bucketAt = now;
            if (sp.bucket < 1) { this.dropRate++; return; }
            sp.bucket -= 1;
            for (Client c : this.clients.values()) {
                if (c == sp || c.addr == null || !c.listening) continue;
                if (now - c.lastHeard > CLIENT_TIMEOUT) { c.addr = null; continue; }
                targets.add(c);
            }
        }
        Pos me = pos.get(sp.m);
        if (me == null) { this.dropRange++; return; }
        int payload = n - 16;
        byte[] out = null;
        double r = this.range;
        for (Client c : targets) {
            Pos p = pos.get(c.m);
            if (p == null) continue;
            double dx = me.x - p.x, dy = me.y - p.y, dz = me.z - p.z;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > r) { this.dropRange++; continue; }
            if (out == null) {
                out = new byte[13 + payload];
                out[0] = 'v';
                put32(out, 1, sp.m);
                System.arraycopy(b, 13, out, 5, 3);                    // seq, flags
                System.arraycopy(b, 16, out, 13, payload);
            }
            out[8] = (byte) gain(d, r);
            put16(out, 9, clamp16(Math.round(dx * 10)));
            put16(out, 11, clamp16(Math.round(dz * 10)));
            this.name(s, c, me, now);
            s.send(new DatagramPacket(out, out.length, c.addr));
            this.framesOut++;
            this.bytesOut += out.length;
        }
    }

    static int clamp16(long v) {
        return (int) Math.max(-32768, Math.min(32767, v));
    }

    /** 0..255: full within 3 m, then falling linearly in amplitude (-6 dB at about the middle) to 8 % at the range edge */
    public static int gain(double d, double range) {
        if (d <= 3.0) return 255;
        if (d >= range) return 0;
        double t = 1.0 - (d - 3.0) / Math.max(0.1, range - 3.0);
        return (int) Math.round(255 * Math.max(0.08, t));
    }

    private void name(DatagramSocket s, Client to, Pos sp, long now) throws Exception {
        Long k = Long.valueOf(((long) to.m << 32) | (sp.m & 0xffffffffL));
        Long at;
        synchronized (this) {
            at = this.nameSent.get(k);
            if (at != null && now - at.longValue() < NAME_EVERY) return;
            this.nameSent.put(k, Long.valueOf(now));
        }
        byte[] nm = (sp.name == null ? "" : sp.name).getBytes("UTF-8");
        int len = Math.min(nm.length, 120);
        byte[] o = new byte[6 + len];
        o[0] = 'n';
        put32(o, 1, sp.m);
        o[5] = (byte) len;
        System.arraycopy(nm, 0, o, 6, len);
        s.send(new DatagramPacket(o, o.length, to.addr));
    }

    public String report() {
        return "voice: port=" + this.localPort() + " range=" + this.range + " on=" + this.enabled + " issued=" + this.issued()
                + " connected=" + this.connected() + " in=" + this.framesIn + " out=" + this.framesOut + " outKB=" + (this.bytesOut / 1024)
                + " hellos=" + this.hellos + " dropAuth=" + this.dropAuth + " dropRate=" + this.dropRate + " dropRange=" + this.dropRange;
    }

    // ------------------------------------------------------------------------------------------------------ self test

    static int fails = 0;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) fails++;
    }

    /** a scripted client for the tests (also used by dfhost.frontend.VoiceTest) */
    public static final class TestClient {
        public final DatagramSocket s;
        public final int m;
        public long token;
        final InetSocketAddress server;
        public final List<byte[]> got = new ArrayList<byte[]>();

        public TestClient(String host, int port, int m, long token) throws Exception {
            this.s = new DatagramSocket();
            this.s.setSoTimeout(50);
            this.m = m;
            this.token = token;
            this.server = new InetSocketAddress(host, port);
        }

        public void hello() throws Exception {
            byte[] b = new byte[14];
            b[0] = 'H';
            b[1] = 1;
            put32(b, 2, this.m);
            put32(b, 6, (int) (this.token >>> 32));
            put32(b, 10, (int) this.token);
            this.s.send(new DatagramPacket(b, b.length, this.server));
        }

        public void bye() throws Exception {
            byte[] b = new byte[13];
            b[0] = 'B';
            put32(b, 1, this.m);
            put32(b, 5, (int) (this.token >>> 32));
            put32(b, 9, (int) this.token);
            this.s.send(new DatagramPacket(b, b.length, this.server));
        }

        public void frame(int seq, byte[] payload) throws Exception {
            this.frameAs(this.m, this.token, seq, payload);
        }

        public void frameAs(int m, long token, int seq, byte[] payload) throws Exception {
            byte[] b = new byte[16 + payload.length];
            b[0] = 'V';
            put32(b, 1, m);
            put32(b, 5, (int) (token >>> 32));
            put32(b, 9, (int) token);
            put16(b, 13, seq);
            b[15] = 0;
            System.arraycopy(payload, 0, b, 16, payload.length);
            this.s.send(new DatagramPacket(b, b.length, this.server));
        }

        /** read everything that arrives within ms */
        public void drain(long ms) throws Exception {
            long end = System.currentTimeMillis() + ms;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    this.s.receive(p);
                } catch (java.net.SocketTimeoutException e) {
                    continue;
                }
                byte[] c = new byte[p.getLength()];
                System.arraycopy(buf, 0, c, 0, c.length);
                this.got.add(c);
            }
        }

        public int count(char type) {
            int n = 0;
            for (byte[] b : this.got) if (b.length > 0 && b[0] == type) n++;
            return n;
        }

        /** the voice frames heard from speaker m: {count, last gain, last dx dm} */
        public int[] heard(int speaker) {
            int n = 0, g = -1, dx = 0;
            for (byte[] b : this.got) {
                if (b.length >= 13 && b[0] == 'v' && i32(b, 1) == speaker) {
                    n++;
                    g = b[8] & 0xff;
                    dx = (short) ((b[9] & 0xff) << 8 | (b[10] & 0xff));
                }
            }
            return new int[] { n, g, dx };
        }

        public String nameOf(int speaker) throws Exception {
            for (byte[] b : this.got) if (b.length >= 6 && b[0] == 'n' && i32(b, 1) == speaker) return new String(b, 6, b[5] & 0xff, "UTF-8");
            return null;
        }

        public void close() {
            this.s.close();
        }
    }

    /** java -cp classes dfhost.VoiceHub : routing by distance, auth, rate limit on a loopback socket */
    public static void main(String[] args) throws Exception {
        VoiceHub hub = new VoiceHub(0 + (args.length > 0 ? Integer.parseInt(args[0]) : 39050));
        hub.start("127.0.0.1");
        int port = hub.localPort();
        List<Pos> at = new ArrayList<Pos>();
        at.add(new Pos(1, "Ann Alpha", 0, 0, 0));
        at.add(new Pos(2, "Bob Beta", 10, 0, 0));
        at.add(new Pos(3, "Cid Gamma", 200, 0, 0));
        at.add(new Pos(4, "Dan Delta", 0, 0, 34));
        hub.positions(at);
        TestClient a = new TestClient("127.0.0.1", port, 1, hub.issue(1));
        TestClient b = new TestClient("127.0.0.1", port, 2, hub.issue(2));
        TestClient c = new TestClient("127.0.0.1", port, 3, hub.issue(3));
        TestClient d = new TestClient("127.0.0.1", port, 4, hub.issue(4));
        TestClient[] all = { a, b, c, d };
        for (TestClient x : all) x.hello();
        for (TestClient x : all) x.drain(100);
        for (TestClient x : all) check("hello answered (W) for M=" + x.m, x.count('W') == 1);
        byte[] pl = new byte[163];
        for (int i = 0; i < 5; i++) { a.frame(i, pl); Thread.sleep(40); }
        for (TestClient x : all) x.drain(150);
        check("Bob (10 m) hears Ann: " + java.util.Arrays.toString(b.heard(1)), b.heard(1)[0] == 5 && b.heard(1)[1] > 100 && b.heard(1)[1] < 255);
        check("Bob's frames say Ann is 10 m to his -x (dx=-100 dm)", b.heard(1)[2] == -100);
        check("Bob got Ann's name: " + b.nameOf(1), "Ann Alpha".equals(b.nameOf(1)));
        check("Dan (34 m) hears Ann faintly: " + java.util.Arrays.toString(d.heard(1)), d.heard(1)[0] == 5 && d.heard(1)[1] < 40);
        check("Cid (200 m) hears nothing", c.heard(1)[0] == 0 && c.count('v') == 0 && c.count('n') == 0);
        check("Ann does not hear herself", a.count('v') == 0);
        // auth
        for (TestClient x : all) x.got.clear();
        c.frameAs(1, a.token, 9, pl);                                     // Cid forges Ann's frame with her real token from his own port
        c.frameAs(1, 12345L, 9, pl);                                      // a wrong token
        TestClient e = new TestClient("127.0.0.1", port, 9, 777L);         // a stranger with no token
        e.hello();
        e.frame(1, pl);
        for (TestClient x : all) x.drain(150);
        e.drain(100);
        check("forged / unauthenticated frames reach nobody (dropAuth=" + hub.dropAuth + ")", b.count('v') == 0 && d.count('v') == 0 && hub.dropAuth >= 4);
        check("a stranger's hello is not answered", e.count('W') == 0);
        // Cid walks over: now he hears
        at.set(2, new Pos(3, "Cid Gamma", 5, 0, 5));
        hub.positions(at);
        a.frame(10, pl);
        for (TestClient x : all) x.drain(120);
        check("Cid next to Ann now hears her", c.heard(1)[0] == 1);
        // voice off (BYE)
        b.bye();
        b.drain(50);
        b.got.clear();
        a.frame(11, pl);
        b.drain(120);
        check("Bob switched voice off: nothing forwarded to him", b.count('v') == 0);
        // logout = token gone
        at.remove(1);
        hub.positions(at);
        b.got.clear();
        b.frame(1, pl);
        a.drain(120);
        check("Bob logged out: his token is dead", a.heard(2)[0] == 0);
        // rate limit
        a.got.clear();
        c.got.clear();
        long before = hub.dropRate;
        for (int i = 0; i < 60; i++) a.frame(100 + i, pl);
        c.drain(200);
        check("flood of 60 frames at once is cut to the burst (" + c.heard(1)[0] + " forwarded, dropRate +" + (hub.dropRate - before) + ")", c.heard(1)[0] <= 12 && hub.dropRate > before);
        // range edge
        check("gain curve: 3 m 255, 34 m low, 35 m 0", gain(3, 35) == 255 && gain(34, 35) < 40 && gain(35, 35) == 0);
        System.out.println(hub.report());
        hub.stop();
        for (TestClient x : all) x.close();
        e.close();
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
