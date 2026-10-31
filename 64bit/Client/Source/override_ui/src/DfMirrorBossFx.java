/*
 * DF64 Unity scene mirror - pirate boss effects (Research/Notes/PIRATE_BOSS_ABILITIES.md "Client event contract").
 * The server sends "[pb] <event> key=value ..." machine lines as NOTIFICATION_GENERIC chat notifications. em asks fromChat()
 * first: a "[pb] " line is never shown or kept in chat (with or without the mirror). With DF64_UNITY_MIRROR=1 every LIVE line
 * (not chat history) is handed to the Unity player (MirrorBossFx) by appending one text line to
 *     %TEMP%\DF64BossFx_<client pid>.log      (truncated at the first line of a client run)
 * as  "DFPB1 <unix ms when received> [pb] <event> ... [caster_actor=0x..] [target_actor=0x..] [boss_actor=0x..] [guid_actor=0x..]"
 * The *_actor keys are the ENGINE GUIDs of the objects' mesh objects (bdf.Jr(), the actorId of the mirror's actor table) when
 * this client has seen them: DfMirrorLife.tick reports every mesh object of a client game object (see()) when its life state
 * or engine guid changes. The Unity side falls back to the positions in the line when an actor key is missing.
 * Never throws into the game: any failure just stops the hand-over.
 */
import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import spenefett.util.SFGUID;

public final class DfMirrorBossFx {
    static final boolean ON = DfMirrorBossFx.enabled();
    static final String PREFIX = "[pb] ";
    private static final int MAX_OBJECTS = 8192;
    private static final Map<Long, Long> engineByObject = new LinkedHashMap<Long, Long>(256, 0.75f, false) {
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return this.size() > MAX_OBJECTS;
        }
    };
    private static FileOutputStream out = null;
    private static boolean failed = false;

    private DfMirrorBossFx() {
    }

    private static boolean enabled() {
        try {
            return "1".equals(System.getenv("DF64_UNITY_MIRROR"));
        }
        catch (Throwable throwable) {
            return false;
        }
    }

    /** em: true = a "[pb] " machine line (consumed, never shown); history = replayed chat history (not forwarded). */
    static boolean fromChat(avz e, boolean history) {
        if (e == null || e.blZ == null) return false;      // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history && ON) forward(m, System.currentTimeMillis());
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf(PREFIX);
        return k < 0 ? null : s.substring(k).trim();
    }

    /** DfMirrorLife.tick: game object / mesh object GUIDs -> the mesh object's engine GUID (the mirror actor id). */
    static void see(gcu owner, fr mesh, long engineGuid) {
        if (!ON || engineGuid == 0L) return;
        try {
            synchronized (engineByObject) {
                SFGUID g = owner == null ? null : owner.getGUID();
                if (g != null) engineByObject.put(Long.valueOf(g.getGUID()), Long.valueOf(engineGuid));
                g = mesh == null ? null : mesh.getGUID();
                if (g != null) engineByObject.put(Long.valueOf(g.getGUID()), Long.valueOf(engineGuid));
            }
        }
        catch (Throwable throwable) {
            // never disturb the game
        }
    }

    /** The line handed to Unity: "DFPB1 <ms> <line>" plus the actor keys this client can resolve. Public for the tests. */
    public static String envelope(String line, long ms, Map<Long, Long> map) {
        StringBuilder sb = new StringBuilder(line.length() + 96);
        sb.append("DFPB1 ").append(ms).append(' ').append(line);
        String[] keys = {"caster", "target", "boss", "guid"};
        for (int i = 0; i < keys.length; i++) {
            String v = value(line, keys[i]);
            if (v == null || !v.startsWith("0x")) continue;
            Long eng;
            try {
                long id = new java.math.BigInteger(v.substring(2), 16).longValue();
                synchronized (map) {
                    eng = map.get(Long.valueOf(id));
                }
            }
            catch (Throwable t) {
                continue;
            }
            if (eng != null) sb.append(' ').append(keys[i]).append("_actor=0x").append(Long.toHexString(eng.longValue()));
        }
        return sb.toString();
    }

    /** value of " key=" in a machine line (null when absent) */
    static String value(String line, String key) {
        String k = " " + key + "=";
        int a = line.indexOf(k);
        if (a < 0) return null;
        a += k.length();
        int b = line.indexOf(' ', a);
        return b < 0 ? line.substring(a) : line.substring(a, b);
    }

    private static void forward(String line, long ms) {
        if (failed) return;
        try {
            if (out == null) out = open();
            byte[] b = (envelope(line, ms, engineByObject) + "\n").getBytes("UTF-8");
            out.write(b);
            out.flush();
        }
        catch (Throwable throwable) {
            failed = true;   // a broken hand-over just stops; the game goes on
        }
    }

    static File file() {
        String tmp = System.getenv("TEMP");
        if (tmp == null || tmp.length() == 0) tmp = System.getProperty("java.io.tmpdir");
        return new File(tmp, "DF64BossFx_" + pid() + ".log");
    }

    static String pid() {
        try {
            String n = java.lang.management.ManagementFactory.getRuntimeMXBean().getName();   // "pid@host"
            int at = n.indexOf('@');
            return at > 0 ? n.substring(0, at) : n;
        }
        catch (Throwable t) {
            return "0";
        }
    }

    private static FileOutputStream open() throws Exception {
        File f = file();
        try {   // old runs' files (one per client pid) older than a day
            File[] old = f.getParentFile().listFiles();
            long cut = System.currentTimeMillis() - 86400000L;
            for (int i = 0; old != null && i < old.length; i++) {
                String n = old[i].getName();
                if (n.startsWith("DF64BossFx_") && n.endsWith(".log") && old[i].lastModified() < cut) old[i].delete();
            }
        }
        catch (Throwable t) {
            // ignore
        }
        return new FileOutputStream(f, false);
    }

    /** test hook: a fresh map for envelope() */
    public static Map<Long, Long> newMap() {
        return new HashMap<Long, Long>();
    }
}
