package dfhost.net;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** In-memory test of the actual handshake/timer/crypto boundary. No listeners,
 * connects, real accounts or game nodes. Reflection only drives private stages. */
public final class HandshakeBoundaryTest {
    private static int checks;
    private static void check(boolean ok, String text) {
        ++checks;
        if (!ok) throw new AssertionError(text);
    }
    private static void set(Object o, String name, Object v) throws Exception {
        Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); f.set(o, v);
    }
    private static Object get(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o);
    }
    private static void invoke(ServerSideHandshake h, String name, Record record) throws Exception {
        Method m = record == null ? ServerSideHandshake.class.getDeclaredMethod(name)
                : ServerSideHandshake.class.getDeclaredMethod(name, Record.class);
        m.setAccessible(true);
        if (record == null) m.invoke(h); else m.invoke(h, record);
    }
    private static final class Capture implements ServerSideHandshake.Listener {
        final List<Record> sent = new ArrayList<Record>();
        public void onRecordIn(ServerSideHandshake h, Record r) { }
        public void onRecordOut(ServerSideHandshake h, Record r) { sent.add(r); }
        public void onApplicationRecord(ServerSideHandshake h, Record r) { }
        public void onEvent(ServerSideHandshake h, String text) { } // No nonce/session keys in test logs.
        public void onClosed(ServerSideHandshake h, Throwable cause) { }
    }
    public static void main(String[] args) throws Exception {
        final boolean legacyRace = args.length == 1 && args[0].equals("--legacy-race");
        for (int i = 0; i < 128; ++i) {
            ServerSideHandshake.Config cfg = new ServerSideHandshake.Config();
            cfg.serverPingIntervalMs = 1; cfg.fileKeyDelayMs = 0; cfg.rabbit = (i & 1) != 0;
            Capture capture = new Capture();
            Socket socket = new Socket(); // Unconnected: no networking is performed.
            ServerSideHandshake h = new ServerSideHandshake(socket, cfg, capture);
            set(h, "out", new ByteArrayOutputStream());
            set(h, "phase", ServerSideHandshake.Phase.WAIT_SETUP_REQUEST);
            invoke(h, "tick", null);
            check(capture.sent.size() == 1 && capture.sent.get(0).type == TransportPackets.PING_PONG,
                    "clock-sync ping before authentication must remain enabled");
            capture.sent.clear(); set(h, "serverPingSentAt", 0L); set(h, "lastServerPing", 0L);
            invoke(h, "onSetupRequest", new Record(TransportPackets.CONNECTION_SETUP_REQUEST,
                    new TransportPackets.ConnectionSetupRequest("test", 0, "test").toPayload()));
            check(h.phase() == ServerSideHandshake.Phase.WAIT_AUTH_RESPONSE, "nonce must enter auth phase");
            check(capture.sent.size() == 1 && capture.sent.get(0).type == TransportPackets.AUTHENTICATION_REQUEST,
                    "setup request must send nonce first");
            final byte[] nonce = capture.sent.get(0).payload.clone();
            for (int tick = 0; tick < 100; ++tick) invoke(h, "tick", null);
            if (legacyRace) check(capture.sent.size() == 2 && capture.sent.get(1).type == TransportPackets.PING_PONG,
                    "legacy demonstration requires the vulnerable post-nonce ping");
            else check(capture.sent.size() == 1,
                    "PING_AFTER_NONCE: a plaintext pong can follow AuthenticationResponse and corrupt the new cipher stream");
            String secret = Handshake.secretFromPassword("");
            byte[] digest = Handshake.authDigest(nonce, secret, "test", cfg.order);
            invoke(h, "onAuthResponse", new Record(TransportPackets.AUTHENTICATION_RESPONSE, digest));
            check(h.phase() == ServerSideHandshake.Phase.SETUP_SENT, "authentication must install ciphers");
            Record response = capture.sent.get(capture.sent.size() - 1);
            check(response.type == TransportPackets.CONNECTION_SETUP_RESPONSE, "setup response must precede encrypted traffic");
            Handshake.SessionKeys keys = Handshake.deriveKeys(response.payload, "test", secret, nonce, digest, cfg.order);
            if (legacyRace) {
                // The real client handles nonce -> sends auth response, then
                // handles the queued plaintext ping -> sends plaintext pong.
                // Force the pong into a later recv chunk, after server install.
                byte[] pong = cfg.codec.encode(new TransportPackets.PingPong(false, 2, 1000L, 0).toRecord());
                Mangler.Recv installed = (Mangler.Recv) get(h, "recvMangler");
                boolean poisoned;
                try { poisoned = !Arrays.equals(installed.mangle(pong, 0, pong.length), pong); }
                catch (QuickLZ.CorruptDataException expected) { poisoned = true; }
                check(poisoned, "late plaintext pong must reproduce framing corruption or an incomplete poisoned block");
                h.close(); continue;
            }
            Record ping = new TransportPackets.PingPong(true, 100 + i, 1000L + i, 0).toRecord();
            byte[] plain = cfg.codec.encode(ping);
            Mangler.Send client = new Mangler.Send();
            client.install(new QuickLZ.Compressor(), Handshake.newCipher(cfg.rabbit, keys.clientSendKey));
            byte[] wire = client.mangle(plain);
            Mangler.Recv server = (Mangler.Recv) get(h, "recvMangler");
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            for (int off = 0; off < wire.length;) {
                int count = Math.min(1 + i % 7, wire.length - off);
                byte[] part = server.mangle(wire, off, count); received.write(part); off += count;
            }
            check(Arrays.equals(received.toByteArray(), plain), "first encrypted client ping must decode over split reads");
            set(h, "lastServerPing", 0L); set(h, "serverPingSentAt", 0L);
            invoke(h, "tick", null);
            check(h.phase() == ServerSideHandshake.Phase.RUNNING, "post-auth connection must run");
            check(capture.sent.get(capture.sent.size() - 1).type == TransportPackets.PING_PONG,
                    "post-auth encrypted clock pings must resume");
            h.close();
        }
        System.out.println("PASS " + checks + " actual handshake-boundary checks,128 random sessions,RC4/Rabbit,"
                + (legacyRace ? "legacy late-plaintext-pong corruption reproduced" : "split encrypted reads") + "; no sockets connected");
    }
}
