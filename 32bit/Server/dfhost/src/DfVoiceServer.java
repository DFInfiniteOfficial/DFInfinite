/*
 * [proximity voice 2026-10-24, notes/voice_chat.md] The game side of proximity voice (GameLogic, game thread): runs the UDP
 * relay dfhost.VoiceHub of this GameLogic, feeds it the online characters' positions (object spaces -> PSO jis -> body beo,
 * every dfhost.voice.posMs = 200 ms while anybody uses voice, else every 2 s) and answers "!voice hello" (sent by the New UI
 * when it starts voice) with the machine line "[voice] hello <host> <port> <M> <token hex> <range dm>" - to that character
 * only, over his own game connection: that line IS the authentication of his UDP packets (dfhost.VoiceHub header).
 * Old clients never ask, so they never see a line. Config: dfhost.voice.file (default ../voice.properties = data/voice.properties
 * from the GL's cwd data/dev; keys range, enabled, maxFps; re-read every 30 s), -Ddfhost.voice=false, -Ddfhost.voice.range,
 * -Ddfhost.voice.port (default 21050 + the stack's port offset), -Ddfhost.voice.publicHost, -Ddfhost.voice.bind.
 */
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfVoiceServer {
    static final File FILE = new File(System.getProperty("dfhost.voice.file", "../voice.properties"));
    static final long POS_MS = Long.getLong("dfhost.voice.posMs", 200L).longValue();
    static dfhost.VoiceHub hub;
    static boolean startFailed = false;
    static String host;
    static long next = 0, configAt = 0;
    static int commands = 0, errors = 0, online = 0;

    private DfVoiceServer() {
    }

    static dfhost.VoiceHub hub() {
        if (hub != null || startFailed) return hub;
        try {
            dfhost.VoiceHub h = new dfhost.VoiceHub(dfhost.VoiceHub.defaultPort());
            h.readConfig(FILE);
            h.start(System.getProperty("dfhost.voice.bind", "0.0.0.0"));
            host = dfhost.VoiceHub.publicHost();
            hub = h;
            configAt = System.currentTimeMillis();
            dkh.c(3, "DfVoiceServer", "voice relay on UDP " + h.localPort() + " (players send to " + host + "), range " + h.range + " m");
        } catch (Throwable e) {
            startFailed = true;
            dkh.c(5, "DfVoiceServer", "voice relay could not start (voice off on this server): " + e);
        }
        return hub;
    }

    // ------------------------------------------------------------------ positions (game thread, every tick; self-throttled)

    public static void tick() {
        long now = System.currentTimeMillis();
        if (now < next) return;
        dfhost.VoiceHub h = hub();
        if (h == null) {
            next = now + 60000L;
            return;
        }
        next = now + (h.issued() > 0 ? POS_MS : 2000L);
        if (now - configAt > 30000L) {
            configAt = now;
            h.readConfig(FILE);
        }
        List list = new ArrayList();
        scan(list);
        online = list.size();
        h.positions(list);
    }

    /** every online player of this GameLogic with a body in the world */
    static void scan(List out) {
        if (jej.gcl == null) return;
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] arr = ((List) f.get(jej.gcl)).toArray();
            for (int i = 0; i < arr.length; i++) {
                if (!(arr[i] instanceof guv)) continue;
                SFGUID g = ((guv) arr[i]).getGUID();
                if (g == null) continue;
                kof o = ((guv) arr[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (!(o instanceof jis)) continue;
                jis pso = (jis) o;
                try {
                    beo b = pso.bQR();
                    if (b == null || b.bu() == null) continue;
                    SFVector3 p = b.bu().getPosition();
                    if (p == null || Float.isNaN(p.x + p.y + p.z)) continue;
                    out.add(new dfhost.VoiceHub.Pos(g.getObjectSpaceGUID(), pso.kQ(), p.x, p.y, p.z));
                } catch (Throwable e) {
                    if (++errors <= 10) dkh.c(5, "DfVoiceServer", "scan of " + g.getObjectSpaceGUID() + ": " + e);
                }
            }
        } catch (Throwable e) {
            if (++errors <= 10) dkh.c(5, "DfVoiceServer", "player scan failed: " + e);
        }
    }

    // ------------------------------------------------------------------ "!voice ..." (from dfhost.VoiceRelay)

    /** On the gld: the chat line goes on, in the client's name, to the player's object on his GameLogic (as !mapshare does). */
    public static String forward(Object message) {
        return "voice: " + DfMapShare.forward(message);
    }

    /** On the GameLogic: "!voice hello" -> the hello line with this login's token; "!voice status" -> a readable line. */
    public static String handle(Object message) {
        if (!(message instanceof cmt)) return "voice: unexpected " + message;
        cmt c = (cmt) message;
        kof o = jej.gcl == null || c.alC() == null ? null : jej.gcl.br(c.alC());
        jis pso = o instanceof jis ? (jis) o : o instanceof beo ? ((beo) o).Kw() : null;
        if (pso == null) return "voice: chat line without a player target on this GameLogic: " + c.alC();
        commands++;
        int m = pso.getGUID().getObjectSpaceGUID();
        String[] w = (c.dNk == null ? "" : c.dNk.trim()).split("\\s+");
        String what = w.length > 1 ? w[1].toLowerCase() : "hello";
        dfhost.VoiceHub h = hub();
        if (h == null || !h.enabled) {
            machine(pso, "off");
            if (what.equals("status")) say(pso, "Voice chat is not available on this server.");
            return "voice: " + what + " from " + pso.kQ() + " (" + m + "): voice is off on this server";
        }
        if (what.equals("status")) {
            say(pso, "Voice chat: on, range " + Math.round(h.range) + " m, " + h.connected() + " player(s) connected to voice.");
            return "voice: status for " + pso.kQ();
        }
        long t = h.issue(m);
        machine(pso, "hello " + host + " " + h.localPort() + " " + m + " " + Long.toHexString(t) + " " + Math.round(h.range * 10));
        return "voice: hello for " + pso.kQ() + " (" + m + ")";
    }

    static void say(jis pso, String text) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
        } catch (Throwable e) {
            if (++errors <= 10) dkh.c(5, "DfVoiceServer", "notify: " + e);
        }
    }

    static void machine(jis pso, String line) {
        say(pso, "[voice] " + line);
    }

    public static String report() {
        return (hub == null ? "voice: relay not started" + (startFailed ? " (FAILED)" : "") : hub.report()) + " online=" + online + " commands=" + commands;
    }
}
