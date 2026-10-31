package dfhost.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Server side of one client connection: the mirror image of Net::ClientToServerConnection.
 *
 * <p>Sequence (client behaviour observed in sfmiddleware.dll, server order inferred from it):
 * <ol>
 * <li>both sides send Initialize (2000) on connect; ours carries protocol 3, appVersion 0x25, our NodeID
 *     (must be != 0), appType 5 (atFrontend, client needs &gt; 4) and appState 6 (asRun, required);
 *     the client accepts exactly one Initialize, and only while its connection state is 0;</li>
 * <li>the client pings (2002, byte 0 = 1) every 100 ms from then on; we answer each ping with a pong
 *     carrying the same id (the client does not ping again while a ping is outstanding);</li>
 * <li>the client sends ConnectionSetupRequest (2007; state 2, its ping timer stops) when its
 *     ConnectionManager tick says so (FUN_00a74e50, once per manager);</li>
 * <li>we send AuthenticationRequest (2009) with a random 16-byte nonce; the client answers with
 *     AuthenticationResponse (2010) = SHA1(N | SECRET | N | NAME | N);</li>
 * <li>we verify it against the secrets known for the account, send ConnectionSetupResponse (2008, still
 *     plaintext) and install QuickLZ + the cipher on both directions; the client does the same when it
 *     processes 2008 and moves to state 3;</li>
 * <li>in state 3 the client handles FileKey (2011) itself and routes everything else, so we send the
 *     configured FileKeys first, then queued application records. We wait for the first record the
 *     client sends through its new ciphers (or {@code fileKeyDelayMs}) before sending them, because the
 *     client mangles a whole recv() chunk before decoding it: encrypted bytes arriving in the same chunk as
 *     the plaintext 2008 would be misread.</li>
 * </ol>
 * Records other than the handshake ones are passed to {@link Listener#onApplicationRecord} once the
 * session is set up.
 */
public final class ServerSideHandshake implements Runnable {
    /** [audit3 W2-D] no server ping while the client's AuthenticationResponse is outstanding (see the ping block in tick) */
    static final boolean NO_PING_IN_AUTH = Boolean.getBoolean("dfhost.handshake.noPingInAuth");

    /** Callbacks; all are called on the connection's reader thread except {@link #onRecordOut}. */
    public interface Listener {
        void onRecordIn(ServerSideHandshake c, Record r);

        void onRecordOut(ServerSideHandshake c, Record r);

        void onApplicationRecord(ServerSideHandshake c, Record r);

        void onEvent(ServerSideHandshake c, String message);

        void onClosed(ServerSideHandshake c, Throwable cause);
    }

    /** Candidate SECRET strings (see {@link Handshake}) for an account name. */
    public interface SecretProvider {
        List<String> secretsFor(String accountName);
    }

    /**
     * [frontend addition, 2026-10-20, used by dfhost.frontend.FrontendHost] Lets the owner of the connection
     * decide the ConnectionSetupResponse (2008) fields after authentication succeeded. {@link #beforeSetupResponse}
     * runs on the connection's reader thread and MAY BLOCK (the Frontend waits there for the gld's 269 answer):
     * the client sends nothing that needs an answer in that phase (its ping timer stops with 2007).
     * Returning null or a refusal sends FatalError and closes. {@link #afterSetupResponse} runs right after
     * 2008 went out and the ciphers are installed. Without a hook the behaviour is unchanged.
     */
    public interface SetupHook {
        SetupValues beforeSetupResponse(ServerSideHandshake c, String accountName);

        void afterSetupResponse(ServerSideHandshake c);
    }

    /**
     * [audit3 W1-E 2026-10-27, L1-14] Failed-login back-off (dfhost.frontend.LoginGuard). {@link #beforeAuth} runs before the
     * 2010 digest is checked (non-null = refuse with that FatalError text); {@link #failed} after a wrong digest (returns the
     * delay in ms before the refusal goes out); {@link #ipBlocked} lets the listener close a connection at accept.
     */
    public interface AuthGuard {
        String beforeAuth(String ip, String accountName);

        long failed(String ip, String accountName);

        boolean ipBlocked(String ip);
    }

    /** [frontend addition] 2008 fields chosen by a {@link SetupHook}. */
    public static final class SetupValues {
        /** u32 @0x30: the client's NodeID (replaces {@link Config#clientNodeId}). */
        public int clientNodeId;
        /** u32 @0x34 -&gt; application +0xb0: ServerNodeID per notes/login_sequence.md 3.1. */
        public int value34;
        /** u32 @0x38 -&gt; application +0xbc: access level (SFPlayerAccessLevelType ordinal). */
        public int value38;
        /** char @0x10. */
        public String text = "";
        /** Non-null: refuse the login with this FatalError text. */
        public String refuseReason;

        public static SetupValues refuse(String reason) {
            SetupValues v = new SetupValues();
            v.refuseReason = reason;
            return v;
        }
    }

    /**
     * [frontend addition, 2026-10-20, read by dfhost.frontend.ConnectionSensors] Live numbers of one connection,
     * the ones the native Net::ConnectionManager reports in SFMiddlewareConnectionSensorEvent (268 dgc,
     * FUN_00a7c190): wire bytes each way, ping round trips (last, minimum, mean of the last 180 = the native
     * window, outstanding ping) and the u32 @0x0d the peer puts in its pings/pongs (stored by the native at
     * connection +0x20 and reported as "ImmediateFPS").
     */
    public static final class Stats {
        public static final int RTT_WINDOW = 180;
        public volatile long bytesIn, bytesOut;
        public volatile long lastRttMs = -1, minRttMs = -1, rttSamples;
        /** Time our outstanding ping was sent (0 = none outstanding). */
        public volatile long pingSentAt;
        /** u32 @0x0d of the peer's last ping or pong. */
        public volatile int peerExtra;
        private final long[] window = new long[RTT_WINDOW];
        private int count, pos;
        private long sum;

        synchronized void addRtt(long rtt) {
            lastRttMs = rtt;
            minRttMs = minRttMs < 0 ? rtt : Math.min(minRttMs, rtt);
            rttSamples++;
            if (count == RTT_WINDOW) {
                sum -= window[pos];
            } else {
                count++;
            }
            window[pos] = rtt;
            sum += rtt;
            pos = (pos + 1) % RTT_WINDOW;
        }

        /** Mean of the last {@link #RTT_WINDOW} round trips (-1 before the first one). */
        public synchronized long stabilizedRttMs() {
            return count == 0 ? -1 : sum / count;
        }

        /** Last round trip, or the age of the outstanding ping if that is larger (native +0x2548 / +0x2538). */
        public long immediateRttMs(long now) {
            long last = Math.max(0, lastRttMs);
            long sent = pingSentAt;
            return sent != 0 ? Math.max(last, now - sent) : last;
        }
    }

    private final Stats stats = new Stats();

    /** [frontend addition] byte / round-trip counters of this connection. */
    public Stats stats() {
        return stats;
    }

    /** Per-connection settings. */
    public static final class Config {
        public int serverNodeId = 1;
        public int appType = TransportPackets.AT_FRONTEND;
        public int appState = TransportPackets.AS_RUN;
        public boolean rabbit = false;
        public int clientNodeId = 1024;
        public String setupText = "";
        public int setupValue34 = 0;
        public int setupValue38 = 0x10;
        public List<TransportPackets.FileKey> fileKeys = new ArrayList<TransportPackets.FileKey>();
        public SecretProvider secrets = new SecretProvider() {
            public List<String> secretsFor(String accountName) {
                return Collections.singletonList(Handshake.secretFromPassword(""));
            }
        };
        public boolean acceptUnverified = false;
        public Handshake.Order order = Handshake.Order.OBSERVED;
        public long fileKeyDelayMs = 300;
        public int pongExtra = 0;
        // [live-test finding 2026-10-20] the client only synchronizes its clock from pings WE send: its ping
        // handler records (ping.id, ping.time) and a later TimeSync with that pair sets app+0x1c0, which gates
        // asInitialize -> ConnectionSetupRequest. frontend1.xml: ClientInitPingInterval 200.
        public long serverPingIntervalMs = 200;
        public int readTimeoutMs = 50;
        public RecordCodec codec = RecordCodec.permissive();
        /** [frontend addition] optional; null = 2008 from the fields above (old behaviour). */
        public SetupHook setupHook;
        /**
         * [audit3 W1-E 2026-10-27, L1-14] handshake deadlines from connect (0 = none): no 2007 ConnectionSetupRequest within
         * setupDeadlineMs, or not past authentication (2008 sent) within authDeadlineMs -&gt; the connection is closed. Before,
         * a peer that never sent anything held its thread forever.
         */
        public long setupDeadlineMs = 15000, authDeadlineMs = 30000;
        /** [audit3 W1-E] optional failed-login back-off. */
        public AuthGuard authGuard;
    }

    public enum Phase {
        WAIT_INITIALIZE, WAIT_SETUP_REQUEST, WAIT_AUTH_RESPONSE, SETUP_SENT, RUNNING, CLOSED
    }

    private final Socket socket;
    private final Config cfg;
    private final Listener listener;
    private final RecordCodec codec;
    private final RecordCodec.StreamDecoder decoder;
    private final Mangler.Send sendMangler = new Mangler.Send();
    private final Mangler.Recv recvMangler = new Mangler.Recv();
    private final Object sendLock = new Object();
    private final SecureRandom random = new SecureRandom();
    private final List<Record> queued = new ArrayList<Record>();
    private final long startMillis = System.currentTimeMillis();
    private OutputStream out;

    private volatile Phase phase = Phase.WAIT_INITIALIZE;
    private TransportPackets.Initialize peerInit;
    private TransportPackets.ConnectionSetupRequest setupRequest;
    private byte[] nonce;
    private String secret;
    private long setupSentAt;
    private boolean trafficAfterSetup;
    private int serverPingId;
    private long serverPingSentAt;
    private long serverPingTime;
    private int serverPingsAnswered;
    private long lastServerPing;
    private volatile boolean closed;
    private boolean closeNotified;

    public ServerSideHandshake(Socket socket, Config cfg, Listener listener) {
        this.socket = socket;
        this.cfg = cfg;
        this.listener = listener;
        this.codec = cfg.codec;
        this.decoder = codec.newDecoder();
    }

    public Phase phase() {
        return phase;
    }

    public Socket socket() {
        return socket;
    }

    public RecordCodec codec() {
        return codec;
    }

    public TransportPackets.ConnectionSetupRequest setupRequest() {
        return setupRequest;
    }

    public TransportPackets.Initialize peerInitialize() {
        return peerInit;
    }

    public int clientNodeId() {
        return cfg.clientNodeId;
    }

    /**
     * [I] The client's own GUID as FUN_00a54df0 builds it from the NodeID in ConnectionSetupResponse:
     * low word 0x70a00001, high word NodeID &lt;&lt; 16 (the node field is bits 48..63).
     */
    public long clientGuid() {
        return ((long) (cfg.clientNodeId & 0xffff) << 48) | 0x70a00001L;
    }

    public String peer() {
        return String.valueOf(socket.getRemoteSocketAddress());
    }

    /** [audit3 W1-E L1-14] null while the handshake is in time; else why the connection is closed (unit-tested). */
    static String deadlineProblem(Phase phase, boolean setupSeen, long ageMs, long setupDeadlineMs, long authDeadlineMs) {
        if (phase.ordinal() >= Phase.SETUP_SENT.ordinal()) return null;
        if (!setupSeen && setupDeadlineMs > 0 && ageMs > setupDeadlineMs) return "no ConnectionSetupRequest within " + setupDeadlineMs + " ms";
        if (authDeadlineMs > 0 && ageMs > authDeadlineMs) return "not authenticated within " + authDeadlineMs + " ms (phase " + phase + ")";
        return null;
    }

    /** [audit3 W1-E] the peer's IP address as text (null if unknown). */
    public String peerIp() {
        return ipOf(socket);
    }

    /** [audit3 W1-E] IP of a socket's remote end as text (null if unknown). */
    public static String ipOf(Socket s) {
        java.net.SocketAddress a = s.getRemoteSocketAddress();
        return a instanceof java.net.InetSocketAddress && ((java.net.InetSocketAddress) a).getAddress() != null
                ? ((java.net.InetSocketAddress) a).getAddress().getHostAddress() : null;
    }

    /** [audit3 W1-E] still in the handshake (no 2008 sent yet) and open: counts against the listener's pre-auth caps. */
    public boolean preAuth() {
        return !closed && phase.ordinal() < Phase.SETUP_SENT.ordinal();
    }

    // [arrow visuals 2026-10-21, notes/arrow_visuals.md] BEGIN
    /**
     * This connection's clock in ms: the time base of our pings and TimeSync (serverPingTime = now - startMillis), which
     * the client adopts as its game time ("Started gametime"; its Java SFGameTime.TotalTime = this / 1000). Server-clock
     * timestamps (a GameLogic's TotalTime is that host's uptime) must be mapped onto it before the client compares them
     * with its own TotalTime.
     */
    public long clockMillis() {
        return System.currentTimeMillis() - startMillis;
    }
    // [arrow visuals 2026-10-21] END

    // ------------------------------------------------------------------ reader loop

    public void run() {
        Throwable cause = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(cfg.readTimeoutMs);
            out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            sendNow(TransportPackets.initialize(cfg.serverNodeId, cfg.appType, cfg.appState));
            byte[] buf = new byte[4096];
            while (!closed) {
                int n;
                try {
                    n = in.read(buf);
                } catch (SocketTimeoutException e) {
                    tick();
                    continue;
                }
                if (n < 0) {
                    event("peer closed the connection");
                    break;
                }
                stats.bytesIn += n;   // [frontend addition] only this reader thread writes it
                boolean viaCipher = recvMangler.isActive();
                byte[] plain = recvMangler.mangle(buf, 0, n);
                decoder.feed(plain, 0, plain.length);
                Record r;
                while (!closed && (r = decoder.next()) != null) {
                    if (viaCipher) {
                        trafficAfterSetup = true;
                    }
                    handle(r);
                }
                tick();
            }
        } catch (Throwable t) {
            if (!closed) {
                cause = t;
                event("connection error: " + t);
            }
        } finally {
            close(cause);
        }
    }

    private void tick() throws IOException {
        long now = System.currentTimeMillis();
        // [audit3 W1-E L1-14] handshake deadlines (Config.setupDeadlineMs / authDeadlineMs)
        String late = deadlineProblem(phase, setupRequest != null, now - startMillis, cfg.setupDeadlineMs, cfg.authDeadlineMs);
        if (late != null) {
            event("handshake deadline: " + late + "; closing");
            closed = true;
            return;
        }
        if (phase == Phase.SETUP_SENT && (trafficAfterSetup || now - setupSentAt >= cfg.fileKeyDelayMs)) {
            List<Record> recs = new ArrayList<Record>();
            for (TransportPackets.FileKey k : cfg.fileKeys) {
                recs.add(k.toRecord());
            }
            synchronized (sendLock) {
                int pend = queued.size();
                recs.addAll(queued);
                queued.clear();
                phase = Phase.RUNNING;
                event("sending " + cfg.fileKeys.size() + " FileKey packets" + (pend == 0 ? "" : " and " + pend
                        + " queued records") + (trafficAfterSetup ? " (client traffic seen)" : " (after delay)"));
                if (!recs.isEmpty()) {
                    sendNow(recs);
                }
            }
        }
        // A ping sent after the nonce can make the client emit a plaintext pong
        // after its AuthenticationResponse. We install receive encryption when
        // handling that response, so a later TCP chunk containing the plaintext
        // pong would be decrypted as ciphertext and poison QuickLZ framing.
        // Earlier pings precede the nonce in TCP order; post-setup pings are encrypted.
        // [audit3 W2-D] -Ddfhost.handshake.noPingInAuth=true (the private x64 stack) applies this; default false = main's
        // behaviour (the 32-bit servers ping in WAIT_AUTH_RESPONSE as before).
        if (cfg.serverPingIntervalMs > 0 && phase.ordinal() >= Phase.WAIT_SETUP_REQUEST.ordinal()
                && !(NO_PING_IN_AUTH && phase == Phase.WAIT_AUTH_RESPONSE) && phase != Phase.CLOSED
                && serverPingSentAt == 0 && now - lastServerPing >= cfg.serverPingIntervalMs) {
            serverPingId++;
            serverPingSentAt = now;
            lastServerPing = now;
            serverPingTime = now - startMillis;
            stats.pingSentAt = now;
            sendNow(new TransportPackets.PingPong(true, serverPingId, serverPingTime, cfg.pongExtra).toRecord());
        }
    }

    // ------------------------------------------------------------------ record handling

    private void handle(Record r) throws IOException {
        listener.onRecordIn(this, r);
        switch (r.type) {
            case TransportPackets.INITIALIZE:
                onInitialize(r);
                return;
            case TransportPackets.PING_PONG:
                onPingPong(r);
                return;
            case TransportPackets.FATAL_ERROR:
                event("client FatalError: " + TransportPackets.parseFatalError(r.payload));
                closed = true;
                return;
            case TransportPackets.CONNECTION_SETUP_REQUEST:
                onSetupRequest(r);
                return;
            case TransportPackets.AUTHENTICATION_RESPONSE:
                onAuthResponse(r);
                return;
            case TransportPackets.AUTHENTICATION_REQUEST:
            case TransportPackets.CONNECTION_SETUP_RESPONSE:
            case TransportPackets.FILE_KEY:
                event("unexpected server-to-client packet " + TransportPackets.name(r.type) + " from the client; ignored");
                return;
            default:
                if (phase == Phase.SETUP_SENT || phase == Phase.RUNNING) {
                    listener.onApplicationRecord(this, r);
                } else {
                    event("record type " + r.type + " before the session is set up (phase " + phase + "); dropped");
                }
        }
    }

    private void onInitialize(Record r) {
        TransportPackets.Initialize init = TransportPackets.Initialize.parse(r.payload);
        if (peerInit != null) {
            event("multiple Initialize packets; ignored " + init);
            return;
        }
        peerInit = init;
        String warn = "";
        if (init.protocol != TransportPackets.PROTOCOL_VERSION || init.appVersion != TransportPackets.APP_VERSION) {
            warn = " (WARNING: expected protocol 3 / appVersion 0x25)";
        }
        event("client " + init + warn);
        if (phase == Phase.WAIT_INITIALIZE) {
            phase = Phase.WAIT_SETUP_REQUEST;
        }
    }

    private void onPingPong(Record r) throws IOException {
        TransportPackets.PingPong p = TransportPackets.PingPong.parse(r.payload);
        stats.peerExtra = p.extra;
        if (p.ping) {
            long pongTime = System.currentTimeMillis() - startMillis;
            sendNow(new TransportPackets.PingPong(false, p.id, pongTime, cfg.pongExtra).toRecord());
            // (TimeSync is answered to the pongs of OUR pings, below - the client's table is filled from pings it receives)
        } else if (serverPingSentAt != 0 && p.id == serverPingId) {
            long rtt = System.currentTimeMillis() - serverPingSentAt;
            serverPingSentAt = 0;
            stats.addRtt(rtt);
            stats.pingSentAt = 0;
            if (serverPingsAnswered++ < 3 || serverPingsAnswered % 50 == 0) event("server ping " + p.id + " answered in " + rtt + " ms -> TimeSync");
            // TimeSync for the pair the client recorded from our ping: (id, our ping time); value = measured delay
            sendNow(new Record(TransportPackets.TIME_SYNC, new TransportPackets.TimeSync(p.id, (int) rtt, serverPingTime).toPayload()));
        } else {
            event("pong with unknown id " + p.id);
        }
    }

    private void onSetupRequest(Record r) throws IOException {
        TransportPackets.ConnectionSetupRequest req = TransportPackets.ConnectionSetupRequest.parse(r.payload);
        if (phase != Phase.WAIT_SETUP_REQUEST && phase != Phase.WAIT_INITIALIZE) {
            event("ConnectionSetupRequest in phase " + phase + "; ignored " + req);
            return;
        }
        if (phase == Phase.WAIT_INITIALIZE) {
            event("ConnectionSetupRequest before the client's Initialize; continuing");
        }
        setupRequest = req;
        nonce = new byte[16];
        random.nextBytes(nonce);
        event("client " + req + "; sending AuthenticationRequest nonce " + Record.hex(nonce));
        phase = Phase.WAIT_AUTH_RESPONSE;
        sendNow(TransportPackets.authenticationRequest(nonce));
    }

    private void onAuthResponse(Record r) throws IOException {
        if (phase != Phase.WAIT_AUTH_RESPONSE) {
            event("AuthenticationResponse in phase " + phase + "; ignored");
            return;
        }
        byte[] digest = r.payload;
        String name = setupRequest.name;
        if (cfg.authGuard != null) {   // [audit3 W1-E L1-14] failed-login back-off, before the password is even checked
            String why = cfg.authGuard.beforeAuth(peerIp(), name);
            if (why != null) {
                event("login of account '" + name + "' refused by the back-off: " + why);
                sendNow(TransportPackets.fatalError(why));
                closed = true;
                return;
            }
        }
        List<String> candidates = cfg.secrets.secretsFor(name);
        String found = null;
        for (String s : candidates) {
            if (Arrays.equals(Handshake.authDigest(nonce, s, name, cfg.order), digest)) {
                found = s;
                break;
            }
        }
        if (found == null) {
            event("AuthenticationResponse does not match any of " + candidates.size() + " secret(s) for account '" + name
                    + "' (nonce " + Record.hex(nonce) + ", digest " + Record.hex(digest) + ", order " + cfg.order + ")");
            if (!cfg.acceptUnverified || candidates.isEmpty()) {
                if (cfg.authGuard != null) {   // [audit3 W1-E] counted per IP and name; the refusal goes out after the delay
                    long delay = cfg.authGuard.failed(peerIp(), name);
                    if (delay > 0) {
                        try {
                            Thread.sleep(delay);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
                sendNow(TransportPackets.fatalError("Authentication failed"));
                closed = true;
                return;
            }
            found = candidates.get(0);
            event("acceptUnverified: continuing with the first candidate secret; the session keys will only match if it is right");
        } else {
            event("authentication ok for account '" + name + "'");
        }
        secret = found;
        // [frontend addition] let the hook pick NodeID / ServerNodeID / access level (may block, see SetupHook)
        if (cfg.setupHook != null) {
            SetupValues v;
            try {
                v = cfg.setupHook.beforeSetupResponse(this, name);
            } catch (RuntimeException e) {
                v = SetupValues.refuse("Login failed: " + e.getMessage());
            }
            if (v == null || v.refuseReason != null) {
                String why = v == null ? "Login refused" : v.refuseReason;
                event("setup hook refused the login: " + why);
                sendNow(TransportPackets.fatalError(why));
                closed = true;
                return;
            }
            cfg.clientNodeId = v.clientNodeId;
            cfg.setupValue34 = v.value34;
            cfg.setupValue38 = v.value38;
            cfg.setupText = v.text == null ? "" : v.text;
        }
        byte[] rnd = new byte[16];
        random.nextBytes(rnd);
        TransportPackets.ConnectionSetupResponse resp = new TransportPackets.ConnectionSetupResponse(
                TransportPackets.ConnectionSetupResponse.headFor(rnd, cfg.rabbit), cfg.setupText, cfg.clientNodeId,
                cfg.setupValue34, cfg.setupValue38);
        Handshake.SessionKeys keys = Handshake.deriveKeys(resp.head16, name, secret, nonce, digest, cfg.order);
        synchronized (sendLock) {
            sendNow(new Record(TransportPackets.CONNECTION_SETUP_RESPONSE, resp.toPayload()));
            sendMangler.install(new QuickLZ.Compressor(), Handshake.newCipher(cfg.rabbit, keys.clientRecvKey));
            recvMangler.install(new QuickLZ.Decompressor(), Handshake.newCipher(cfg.rabbit, keys.clientSendKey));
            setupSentAt = System.currentTimeMillis();
            phase = Phase.SETUP_SENT;
        }
        event("sent " + resp + "; QuickLZ + " + (cfg.rabbit ? "Rabbit" : "RC4") + " installed (send key "
                + Record.hex(keys.clientRecvKey) + ", recv key " + Record.hex(keys.clientSendKey) + ")");
        if (cfg.setupHook != null) {
            cfg.setupHook.afterSetupResponse(this);   // [frontend addition]
        }
    }

    // ------------------------------------------------------------------ sending

    /**
     * Sends a record. Before the session is running, records other than transport packets are queued
     * and sent right after the FileKeys.
     */
    public void send(Record r) throws IOException {
        send(Collections.singletonList(r));
    }

    /** Sends records packed into as few 4500-byte batches as the client's encoder would use. */
    public void send(List<Record> records) throws IOException {
        List<Record> now = new ArrayList<Record>();
        synchronized (sendLock) {
            for (Record r : records) {
                boolean transport = r.type >= TransportPackets.INITIALIZE && r.type <= TransportPackets.DELIVERY_ERROR;
                if (phase != Phase.RUNNING && !transport) {
                    queued.add(r);
                } else {
                    now.add(r);
                }
            }
            if (!now.isEmpty()) {
                sendNow(now);
            }
        }
    }

    private void sendNow(Record r) throws IOException {
        sendNow(Collections.singletonList(r));
    }

    private void sendNow(List<Record> records) throws IOException {
        if (closed) {
            throw new IOException("connection closed");
        }
        synchronized (sendLock) {
            for (byte[] batch : codec.encodeBatches(records)) {
                byte[] wire = sendMangler.mangle(batch);
                out.write(wire);
                stats.bytesOut += wire.length;   // [frontend addition] under sendLock
            }
            out.flush();
        }
        for (Record r : records) {
            listener.onRecordOut(this, r);
        }
    }

    // ------------------------------------------------------------------ close

    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException e) {
            // ignore
        }
    }

    private synchronized void close(Throwable cause) {
        closed = true;
        phase = Phase.CLOSED;
        try {
            socket.close();
        } catch (IOException e) {
            // ignore
        }
        if (!closeNotified) {
            closeNotified = true;
            listener.onClosed(this, cause);
        }
    }

    public boolean isClosed() {
        return closed;
    }

    private void event(String msg) {
        listener.onEvent(this, msg);
    }
}
