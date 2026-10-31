/*
 * DF64 Unity scene mirror (MIRROR_PROTOCOL.md v1.5 "life state"): reports the life state of the game object that owns a
 * mesh object to the native mirror writer, keyed by the mesh object's ENGINE GUID (bdf.Jr(), the id the native actor table
 * uses). Life state = keb.bBF() of the owner's object state (drx.iH().LI()): 1 alive, 2 downed (GANKMODE controller),
 * 3 / 4 dead (DEAD controller) - gfo.bdi(). Sent only when the value (or the engine GUID) changes, through the existing
 * SFJNStub.log native on the channel "DF64MirrorLife" ("<engine guid> <state>"), which the native n_log consumes and never
 * writes to the log. Off (one static boolean) unless DF64_UNITY_MIRROR=1. Server objects are ignored.
 */
import spenefett.util.SFGUID;
import spenefett.util.jni.SFJNStub;

public final class DfMirrorLife {
    static final boolean ON = DfMirrorLife.enabled();
    private static SFJNStub stub = null;
    private static boolean failed = false;

    private DfMirrorLife() {
    }

    private static boolean enabled() {
        try {
            return "1".equals(System.getenv("DF64_UNITY_MIRROR"));
        }
        catch (Throwable throwable) {
            return false;
        }
    }

    static void tick(fr fr2) {
        if (failed) {
            return;
        }
        try {
            gcu gcu2 = fr2.Jv();
            if (!(gcu2 instanceof drx) || gcu2.isServerObject()) {
                return;
            }
            bga bga2 = ((drx)gcu2).iH();
            if (bga2 == null) {
                return;
            }
            keb keb2 = bga2.LI();
            SFGUID sFGUID = fr2.Jr();
            if (keb2 == null || sFGUID == null) {
                return;
            }
            int n2 = keb2.bBF();
            long l2 = sFGUID.getGUID();
            if (n2 == fr2.dfMirrorLife && l2 == fr2.dfMirrorId) {
                return;
            }
            fr2.dfMirrorLife = n2;
            fr2.dfMirrorId = l2;
            DfMirrorBossFx.see(gcu2, fr2, l2);   // pirate boss effects: game object guid -> mirror actor id (on change only)
            if (stub == null) {
                stub = new SFJNStub();
            }
            stub.log(1, "DF64MirrorLife", Long.toString(l2) + " " + n2);
        }
        catch (Throwable throwable) {
            failed = true;   // never disturb the game: a broken bridge just stops reporting
        }
    }
}
