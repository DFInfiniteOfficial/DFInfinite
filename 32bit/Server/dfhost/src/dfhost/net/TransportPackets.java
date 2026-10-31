package dfhost.net;

import java.io.UnsupportedEncodingException;
import java.util.Arrays;

/**
 * Builders and parsers for the transport packet types 1 and 2000..2012 (FUN_00a81850 registers them,
 * all with definition byte +0x20 = 1 and no short GUID forms). All integers are little-endian.
 * Layouts are observed unless the field comment says [I] (inferred) or "unknown".
 */
public final class TransportPackets {
    public static final int POS_DATA = 1;
    public static final int INITIALIZE = 2000;
    public static final int FATAL_ERROR = 2001;
    public static final int PING_PONG = 2002;
    public static final int TIME_SYNC = 2003;
    public static final int STATE_CHANGE_QUERY = 2004;
    public static final int STATE_CHANGE = 2005;
    public static final int STATE_UPDATE = 2006;
    public static final int CONNECTION_SETUP_REQUEST = 2007;
    public static final int CONNECTION_SETUP_RESPONSE = 2008;
    public static final int AUTHENTICATION_REQUEST = 2009;
    public static final int AUTHENTICATION_RESPONSE = 2010;
    public static final int FILE_KEY = 2011;
    public static final int DELIVERY_ERROR = 2012;

    /** Initialize.protocol and Initialize.appVersion the client requires (FUN_00a794f0). */
    public static final int PROTOCOL_VERSION = 3;
    public static final int APP_VERSION = 0x25;

    /** EApplicationType values (FUN_00a83ff0). */
    public static final int AT_CLIENT = 1;
    public static final int AT_FRONTEND = 5;
    /** Application state asRun; the client requires it from the server (FUN_00a76950). */
    public static final int AS_RUN = 6;

    private static final String[] NAMES = {"Initialize", "FatalError", "PingPong", "TimeSync", "StateChangeQuery",
        "StateChange", "StateUpdate", "ConnectionSetupRequest", "ConnectionSetupResponse", "AuthenticationRequest",
        "AuthenticationResponse", "FileKey", "DeliveryError"};
    private static final int[] SIZES = {20, 128, 17, 16, 5, 12, 4, 108, 60, 16, 20, 68, 0};

    private TransportPackets() {
    }

    public static String name(int type) {
        if (type == POS_DATA) {
            return "PosData";
        }
        if (type >= INITIALIZE && type <= DELIVERY_ERROR) {
            return NAMES[type - INITIALIZE];
        }
        return null;
    }

    /** Fixed payload size, or 0 for variable-size types. */
    public static int fixedSize(int type) {
        if (type >= INITIALIZE && type <= DELIVERY_ERROR) {
            return SIZES[type - INITIALIZE];
        }
        return 0;
    }

    // ------------------------------------------------------------------ helpers

    static int u32(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 | (b[o + 2] & 0xff) << 16 | (b[o + 3] & 0xff) << 24;
    }

    static long u64(byte[] b, int o) {
        return (u32(b, o) & 0xffffffffL) | ((long) u32(b, o + 4) << 32);
    }

    static void put32(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    static void put64(byte[] b, int o, long v) {
        put32(b, o, (int) v);
        put32(b, o + 4, (int) (v >>> 32));
    }

    static byte[] bytes(String s) {
        try {
            return s.getBytes("ISO-8859-1");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String str(byte[] b, int off, int len) {
        try {
            return new String(b, off, len, "ISO-8859-1");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** NUL-terminated string inside a fixed field. */
    static String cstr(byte[] b, int off, int max) {
        int n = 0;
        while (n < max && b[off + n] != 0) {
            n++;
        }
        return str(b, off, n);
    }

    /** Writes {@code s} into a fixed field, truncated so that a NUL terminator always fits. */
    static void putCstr(byte[] b, int off, int max, String s) {
        byte[] v = bytes(s);
        System.arraycopy(v, 0, b, off, Math.min(v.length, max - 1));
    }

    static void checkSize(byte[] p, int type) {
        int n = fixedSize(type);
        if (p == null || p.length != n) {
            throw new IllegalArgumentException(name(type) + " payload must be " + n + " bytes, got "
                    + (p == null ? "null" : String.valueOf(p.length)));
        }
    }

    // ------------------------------------------------------------------ 2000 Initialize (20)

    /** u32 protocol, u32 appVersion, u32 NodeID, u32 appType, u32 appState [O 0x00a765b0, 0x00a793c0]. */
    public static final class Initialize {
        public final int protocol;
        public final int appVersion;
        public final int nodeId;
        public final int appType;
        public final int appState;

        public Initialize(int protocol, int appVersion, int nodeId, int appType, int appState) {
            this.protocol = protocol;
            this.appVersion = appVersion;
            this.nodeId = nodeId;
            this.appType = appType;
            this.appState = appState;
        }

        public byte[] toPayload() {
            byte[] p = new byte[20];
            put32(p, 0, protocol);
            put32(p, 4, appVersion);
            put32(p, 8, nodeId);
            put32(p, 12, appType);
            put32(p, 16, appState);
            return p;
        }

        public static Initialize parse(byte[] p) {
            checkSize(p, INITIALIZE);
            return new Initialize(u32(p, 0), u32(p, 4), u32(p, 8), u32(p, 12), u32(p, 16));
        }

        /** The checks FUN_00a794f0 + FUN_00a76950 apply to a server's Initialize; null when acceptable. */
        public String clientRejectionReason() {
            if (appVersion != APP_VERSION) {
                return "Application version conflict";
            }
            if (protocol != PROTOCOL_VERSION) {
                return "Protocol version conflict";
            }
            if (nodeId == 0) {
                return "NodeID 0";
            }
            if (appType <= 4) {
                return "Server with incorrect node type";
            }
            if (appState != AS_RUN) {
                return "Server with incorrect node state";
            }
            return null;
        }

        public String toString() {
            return "Initialize{protocol=" + protocol + ", appVersion=0x" + Integer.toHexString(appVersion) + ", nodeId="
                    + nodeId + ", appType=" + appType + ", appState=" + appState + "}";
        }
    }

    public static Record initialize(int nodeId, int appType, int appState) {
        return new Record(INITIALIZE, new Initialize(PROTOCOL_VERSION, APP_VERSION, nodeId, appType, appState).toPayload());
    }

    // ------------------------------------------------------------------ 2001 FatalError (128)

    /** char text[128], NUL-terminated [O 0x00a79660 strlen + string ctor]. */
    public static Record fatalError(String text) {
        byte[] p = new byte[128];
        putCstr(p, 0, 128, text);
        return new Record(FATAL_ERROR, p);
    }

    public static String parseFatalError(byte[] p) {
        checkSize(p, FATAL_ERROR);
        return cstr(p, 0, 128);
    }

    // ------------------------------------------------------------------ 2002 PingPong (17)

    /**
     * u8 isPing (1 = request, 0 = reply), u32 id, u64 sender time, u32 sender value (application +0x190,
     * meaning unknown) [O 0x00a79250 builds a ping, 0x00a79a20 answers / matches by id].
     */
    public static final class PingPong {
        public final boolean ping;
        public final int id;
        public final long time;
        public final int extra;

        public PingPong(boolean ping, int id, long time, int extra) {
            this.ping = ping;
            this.id = id;
            this.time = time;
            this.extra = extra;
        }

        public byte[] toPayload() {
            byte[] p = new byte[17];
            p[0] = (byte) (ping ? 1 : 0);
            put32(p, 1, id);
            put64(p, 5, time);
            put32(p, 13, extra);
            return p;
        }

        public static PingPong parse(byte[] p) {
            checkSize(p, PING_PONG);
            return new PingPong(p[0] != 0, u32(p, 1), u64(p, 5), u32(p, 13));
        }

        public Record toRecord() {
            return new Record(PING_PONG, toPayload());
        }

        public String toString() {
            return (ping ? "Ping" : "Pong") + "{id=" + id + ", time=" + time + ", extra=" + extra + "}";
        }
    }

    // ------------------------------------------------------------------ 2003 TimeSync (16)

    /**
     * [I] u32 pingId, u32 value (the client adds value/2 to its stored ping time), u64 time; the client
     * matches pingId and the u64 against pings it answered (FUN_00a797c0).
     */
    public static final class TimeSync {
        public final int pingId;
        public final int value;
        public final long time;

        public TimeSync(int pingId, int value, long time) {
            this.pingId = pingId;
            this.value = value;
            this.time = time;
        }

        public byte[] toPayload() {
            byte[] p = new byte[16];
            put32(p, 0, pingId);
            put32(p, 4, value);
            put64(p, 8, time);
            return p;
        }

        public static TimeSync parse(byte[] p) {
            checkSize(p, TIME_SYNC);
            return new TimeSync(u32(p, 0), u32(p, 4), u64(p, 8));
        }

        public String toString() {
            return "TimeSync{pingId=" + pingId + ", value=" + value + ", time=" + time + "}";
        }
    }

    // ------------------------------------------------------------------ 2004..2006

    /** StateChangeQuery (5): u8 state, u32 node id [I from FUN_00a7cb20, which answers with the same shape]. */
    public static Record stateChangeQuery(int state, int nodeId) {
        byte[] p = new byte[5];
        p[0] = (byte) state;
        put32(p, 1, nodeId);
        return new Record(STATE_CHANGE_QUERY, p);
    }

    /**
     * StateChange (12): three u32 copied to application +0x154, +0x168, +0x16c; the client only accepts it
     * from a source GUID whose node field (bits 48..63) is 1 [O 0x00a7ca30].
     */
    public static Record stateChange(int a, int b, int c, long srcGuid, long dstGuid) {
        byte[] p = new byte[12];
        put32(p, 0, a);
        put32(p, 4, b);
        put32(p, 8, c);
        return new Record(STATE_CHANGE, p, srcGuid, dstGuid);
    }

    /** StateUpdate (4): u32 peer application state (stored at connection +0x68) [O 0x00a793a0]. */
    public static Record stateUpdate(int state) {
        byte[] p = new byte[4];
        put32(p, 0, state);
        return new Record(STATE_UPDATE, p);
    }

    // ------------------------------------------------------------------ 2007 ConnectionSetupRequest (108)

    /**
     * char name[64] (application +0xe0 = lobby block B), u32 @0x40 (application +0xb4 = lobby u32 @0x08),
     * char token[40] @0x44 (application +0x114 = lobby block A, cut to 40) [O 0x00a77710, 0x00a36450].
     */
    public static final class ConnectionSetupRequest {
        public final String name;
        public final int lobbyId;
        public final String token;

        public ConnectionSetupRequest(String name, int lobbyId, String token) {
            this.name = name;
            this.lobbyId = lobbyId;
            this.token = token;
        }

        public byte[] toPayload() {
            byte[] p = new byte[108];
            putCstr(p, 0, 64, name);
            put32(p, 0x40, lobbyId);
            byte[] t = bytes(token);
            System.arraycopy(t, 0, p, 0x44, Math.min(40, t.length));
            return p;
        }

        public static ConnectionSetupRequest parse(byte[] p) {
            checkSize(p, CONNECTION_SETUP_REQUEST);
            return new ConnectionSetupRequest(cstr(p, 0, 64), u32(p, 0x40), cstr(p, 0x44, 40));
        }

        public String toString() {
            return "ConnectionSetupRequest{name='" + name + "', lobbyId=" + lobbyId + ", token='" + token + "'}";
        }
    }

    // ------------------------------------------------------------------ 2008 ConnectionSetupResponse (60)

    /**
     * bytes 0..15: hashed into both session keys; byte 1 bit 0 selects the cipher (0 RC4, 1 Rabbit);
     * char @0x10 (NUL-terminated, assigned to application +0xc0, meaning unknown);
     * u32 @0x30 = the client's NodeID (FUN_00a54df0 "My NodeID is", also builds the client GUIDs);
     * u32 @0x34 -&gt; application +0xb0 (unknown); u32 @0x38 -&gt; application +0xbc (unknown; the standalone
     * sets 0x10 there) [O 0x00a770c0].
     */
    public static final class ConnectionSetupResponse {
        public final byte[] head16;
        public final String text;
        public final int clientNodeId;
        public final int value34;
        public final int value38;

        public ConnectionSetupResponse(byte[] head16, String text, int clientNodeId, int value34, int value38) {
            if (head16.length != 16) {
                throw new IllegalArgumentException("head must be 16 bytes");
            }
            this.head16 = head16.clone();
            this.text = text;
            this.clientNodeId = clientNodeId;
            this.value34 = value34;
            this.value38 = value38;
        }

        public boolean rabbit() {
            return (head16[1] & 1) != 0;
        }

        /** The same response with byte 1 bit 0 set for the chosen cipher. */
        public static byte[] headFor(byte[] random16, boolean rabbit) {
            byte[] h = random16.clone();
            h[1] = (byte) (rabbit ? (h[1] | 1) : (h[1] & ~1));
            return h;
        }

        public byte[] toPayload() {
            byte[] p = new byte[60];
            System.arraycopy(head16, 0, p, 0, 16);
            putCstr(p, 0x10, 0x20, text);
            put32(p, 0x30, clientNodeId);
            put32(p, 0x34, value34);
            put32(p, 0x38, value38);
            return p;
        }

        public static ConnectionSetupResponse parse(byte[] p) {
            checkSize(p, CONNECTION_SETUP_RESPONSE);
            return new ConnectionSetupResponse(Arrays.copyOf(p, 16), cstr(p, 0x10, 0x20), u32(p, 0x30), u32(p, 0x34),
                    u32(p, 0x38));
        }

        public String toString() {
            return "ConnectionSetupResponse{cipher=" + (rabbit() ? "Rabbit" : "RC4") + ", head=" + Record.hex(head16)
                    + ", text='" + text + "', clientNodeId=" + clientNodeId + ", @34=" + value34 + ", @38=" + value38 + "}";
        }
    }

    // ------------------------------------------------------------------ 2009 / 2010

    /** AuthenticationRequest (16): the server nonce [O 0x00a76e40 hashes 16 bytes from it]. */
    public static Record authenticationRequest(byte[] nonce16) {
        if (nonce16.length != 16) {
            throw new IllegalArgumentException("nonce must be 16 bytes");
        }
        return new Record(AUTHENTICATION_REQUEST, nonce16.clone());
    }

    /** AuthenticationResponse (20): the SHA-1 digest, see {@link Handshake#authDigest}. */
    public static Record authenticationResponse(byte[] digest20) {
        if (digest20.length != 20) {
            throw new IllegalArgumentException("digest must be 20 bytes");
        }
        return new Record(AUTHENTICATION_RESPONSE, digest20.clone());
    }

    // ------------------------------------------------------------------ 2011 FileKey (68)

    /** u8 index, 3 bytes padding, char key[64] @4 (the client copies 64 bytes and terminates) [O 0x00a77660]. */
    public static final class FileKey {
        public final int index;
        public final String key;

        public FileKey(int index, String key) {
            this.index = index;
            this.key = key;
        }

        public byte[] toPayload() {
            byte[] p = new byte[68];
            p[0] = (byte) index;
            byte[] k = bytes(key);
            if (k.length > 64) {
                throw new IllegalArgumentException("file key longer than 64 bytes");
            }
            System.arraycopy(k, 0, p, 4, k.length);
            return p;
        }

        public static FileKey parse(byte[] p) {
            checkSize(p, FILE_KEY);
            return new FileKey(p[0] & 0xff, cstr(p, 4, 64));
        }

        public Record toRecord() {
            return new Record(FILE_KEY, toPayload());
        }

        public String toString() {
            return "FileKey{index=" + index + ", key='" + key + "'}";
        }
    }

    // ------------------------------------------------------------------ 2012 DeliveryError (variable)

    /** DeliveryError: variable payload, layout unknown (RouteManager "No route for delivery error"). */
    public static Record deliveryError(byte[] payload, long src, long dst) {
        return new Record(DELIVERY_ERROR, payload, src, dst);
    }

    /** Human-readable decoding of a transport record payload for logs; null for other types. */
    public static String describePayload(Record r) {
        try {
            switch (r.type) {
                case INITIALIZE:
                    return Initialize.parse(r.payload).toString();
                case FATAL_ERROR:
                    return "FatalError{'" + parseFatalError(r.payload) + "'}";
                case PING_PONG:
                    return PingPong.parse(r.payload).toString();
                case TIME_SYNC:
                    return TimeSync.parse(r.payload).toString();
                case CONNECTION_SETUP_REQUEST:
                    return ConnectionSetupRequest.parse(r.payload).toString();
                case CONNECTION_SETUP_RESPONSE:
                    return ConnectionSetupResponse.parse(r.payload).toString();
                case FILE_KEY:
                    return FileKey.parse(r.payload).toString();
                default:
                    return null;
            }
        } catch (RuntimeException e) {
            return "unparsable: " + e.getMessage();
        }
    }
}
