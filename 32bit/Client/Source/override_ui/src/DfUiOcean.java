// [modern ocean 2026-10-28, Research\Reports64\MODERN_OCEAN_2026-10-28.md] the 64-bit client's side of the ocean sync:
//   * once in the world (6 s after the first frame of a login) the client asks the server with the hidden chat line
//     "!ocean hello", again every 20 s until answered, then every 60 s (a live scale change on the server follows);
//   * the server's machine line "[ocean] mode=normal" / "[ocean] mode=modern seed=<u32> scale=<f> utc=<server utc ms>" is read,
//     never shown or kept, and forwarded to the native SFMiddleWare64 through the existing SFJNStub.log native on the channel
//     "DF64Ocean" (mw_natives.cpp n_log -> ocean_state.hpp): physics, DX11 water and the Unity mirror header follow it.
//   * ONLY in the 64-bit client (os.arch amd64): the 32-bit client never asks (an older server without "!ocean" would echo the
//     line as local chat), and it is refused by modern-ocean servers at login anyway.
// Hooks: DfUiVoice.fromChat (every chat line passes there) and DfUiVoice.frame (every frame).
import spenefett.util.jni.SFJNStub;

public final class DfUiOcean {
    static final boolean X64 = x64();
    static long firstFrame, askedAt, lastLoginKey;
    static String loadedFor;
    static int asked;
    static boolean answered;
    static String lastLine = "";
    static SFJNStub stub;
    static boolean bridgeFailed;

    private DfUiOcean() {
    }

    static boolean x64() {
        try {
            return "amd64".equals(System.getProperty("os.arch")) || "64".equals(System.getProperty("sun.arch.data.model"));
        } catch (Throwable t) {
            return false;
        }
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfOcean", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }

    /** a chat line: true when it was an "[ocean] ..." machine line (consumed) */
    static boolean fromChat(avz e, boolean history) {
        if (e == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[ocean] ");
        return k < 0 ? null : s.substring(k + 8).trim();
    }

    /** one machine line (public: tests feed it) */
    public static void onLine(String l) {
        answered = true;
        if (l.equals(lastLine)) return;
        lastLine = l;
        log("ocean: server says '" + l + "'" + (X64 ? " -> native" : " (32-bit client: ignored)"));
        if (!X64 || bridgeFailed) return;
        try {
            if (stub == null) stub = new SFJNStub();
            stub.log(1, "DF64Ocean", l);
        } catch (Throwable t) {
            bridgeFailed = true;
            log("ocean: native bridge failed: " + t);
        }
    }

    /** every frame (DfUiVoice.frame) */
    static void frame() {
        if (!X64) return;
        long now = System.currentTimeMillis();
        String key = hip.OO == null ? "" : hip.OO;
        if (!key.equals(loadedFor)) {                       // a new login
            loadedFor = key;
            firstFrame = now;
            askedAt = 0;
            asked = 0;
            answered = false;
            lastLine = "";
        }
        if (now - firstFrame < 6000L) return;
        long every = !answered ? (asked < 3 ? 20000L : 60000L) : 60000L;
        if (now - askedAt < every) return;
        amh a = amh.aHw;
        if (a == null) return;
        askedAt = now;
        asked++;
        try {
            a.d("say '!ocean hello'", null, "");
        } catch (Throwable t) {
            // no chat yet: the next round
        }
    }
}
