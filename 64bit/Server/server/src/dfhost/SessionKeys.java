package dfhost;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.Random;

/**
 * [audit3 2026-10-27, AUDIT3_REPORT L1-08] The clan / journal web session key (11035 ibs.OO, the CharacterKey of the clan
 * window URL) is made by the gld's GameLogicDistributor {@code ewj.aJA()} (JavaDump/ewj.java:1454-1460) from
 * {@code cmN.nextInt(36)} x 32, with {@code cmN = new Random()} (ewj.java:29): a 48-bit LCG whose state a player can recover
 * from his own key, and then predict the keys of the next logins. This replaces that field, once, on the gld's game thread,
 * with a {@link SecureRandom} (a Random subclass, so aJA's code and the 32-char [a-z0-9] format are unchanged).
 *
 * The distributor object is found through the game's own static object-space manager {@code jej.gcl} at {@code bvd.cWf}
 * (= (101,8,8), set where SFObjectLogicModuleManager creates ewj). Tried once a second until it is there (at most 10 minutes),
 * then never again. -Ddfhost.secureSessionKeys=false switches it off.
 */
public final class SessionKeys {

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.secureSessionKeys", "true"));
    private static final int EVERY_TICKS = 50;       // 1 s at 50 Hz
    private static final int MAX_TRIES = 600;
    private static int ticks = 0, tries = 0;
    private static boolean done = false;
    private static String state = "not yet";

    private SessionKeys() {
    }

    /** Game thread, gld (mode 10) only. */
    public static void drain(int mode) {
        if (!ENABLED || done || mode != 10) return;
        if (++ticks % EVERY_TICKS != 0) return;
        tries++;
        try {
            if (install()) {
                done = true;
            } else if (tries >= MAX_TRIES) {
                done = true;
                state = "FAILED (distributor not found)";
                HostBridge.hostLog("sessionkeys: WARNING the GameLogicDistributor (ewj) was not found within " + MAX_TRIES
                        + " s - the clan web session key stays on java.util.Random");
            }
        } catch (Throwable e) {
            done = true;
            state = "FAILED (" + e + ")";
            HostBridge.hostLog("sessionkeys: WARNING could not switch the clan web session key to SecureRandom: " + e);
        }
    }

    /** True once the field holds a SecureRandom (switched now or already). False = distributor not there yet. */
    static boolean install() throws Exception {
        Object gcl = Class.forName("jej").getField("gcl").get(null);
        Object guid = Class.forName("bvd").getField("cWf").get(null);
        if (gcl == null || guid == null) {
            return false;
        }
        Object ewj = null;
        for (Method m : gcl.getClass().getMethods()) {
            if (m.getName().equals("br") && m.getParameterTypes().length == 1 && m.getParameterTypes()[0].isInstance(guid)) {
                ewj = m.invoke(gcl, guid);
                break;
            }
        }
        if (ewj == null) {
            return false;
        }
        Class<?> c = Class.forName("ewj");
        if (!c.isInstance(ewj)) {
            throw new IllegalStateException("object at " + guid + " is " + ewj.getClass().getName() + ", not ewj");
        }
        Field f = c.getDeclaredField("cmN");
        f.setAccessible(true);
        Object old = f.get(ewj);
        if (old instanceof SecureRandom) {
            state = "SecureRandom (already)";
            return true;
        }
        if (old != null && !(old instanceof Random)) {
            throw new IllegalStateException("ewj.cmN is " + old.getClass().getName());
        }
        SecureRandom sr = new SecureRandom();
        sr.nextInt(36);   // seed now (game thread), not on the first login
        f.set(ewj, sr);
        state = "SecureRandom (" + sr.getAlgorithm() + ")";
        HostBridge.hostLog("sessionkeys: clan web session keys (ewj.cmN at " + guid + ") now from SecureRandom " + sr.getAlgorithm()
                + " instead of " + (old == null ? "null" : old.getClass().getName()) + " after " + tries + " s");
        return true;
    }

    public static String report() {
        return "sessionkeys: " + state;
    }
}
