import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import spenefett.util.SFGUID;

/**
 * [spell effects 2026-10-23, Source/notes/spell_effects.md 7] Who besides the shooter gets a missile state object (cqo):
 * every player subscriber (lek) of the shooter's body mesh state object (bph), i.e. every player whose area of interest holds the
 * shooter - the same set that gets the shooter's charging glow and other effects on him (kw.a(hgz)). The shooter's body
 * is the first entry of the missile's IgnoreGUIDs (cqo.fb = bib.bQ() = bu().Jr(), the same GUID as the mesh object in
 * this cluster); every entry is tried. Called by the kw override when the state object is created.
 * -Ddfhost.missilesForAll=false switches it off (the original: shooter only, monsters nobody).
 */
public final class DfMissileSeers {
    static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.missilesForAll", "true"));
    static final int LOG_FIRST = Integer.getInteger("dfhost.missilesForAll.log", 40).intValue();
    static final AtomicLong missiles = new AtomicLong(), withSeers = new AtomicLong(), noShooterMesh = new AtomicLong(), seerCopies = new AtomicLong();
    private static Field fb;

    private DfMissileSeers() {
    }

    public static Set seers(jnw qY, cqo missile) {
        if (!ON || qY == null || missile == null) return null;
        try {
            if (fb == null) {
                Field f = cqo.class.getDeclaredField("fb");
                f.setAccessible(true);
                fb = f;
            }
            SFGUID[] ignore = (SFGUID[]) fb.get(missile);
            long n = missiles.incrementAndGet();
            Set out = Collections.newSetFromMap(new IdentityHashMap());
            SFGUID shooter = null;
            if (ignore != null) for (int i = 0; i < ignore.length; i++) {
                if (ignore[i] == null) continue;
                gct mesh = qY.bSK().cn(ignore[i]);
                if (!(mesh instanceof bph)) continue;
                for (Object s : mesh.baW().keySet()) if (s instanceof lek) out.add(s);   // players only (no server / AI-node subscribers)
                shooter = ignore[i];
                break;
            }
            if (shooter == null) noShooterMesh.incrementAndGet();
            if (!out.isEmpty()) { withSeers.incrementAndGet(); seerCopies.addAndGet(out.size()); }
            if (n <= LOG_FIRST) {
                dfhost.HostBridge.hostLog("missiles for all: missile " + missile.getGUID() + " shooter node " + missile.aiP()
                        + " shooter mesh " + (shooter == null ? "NOT FOUND (ignore list " + java.util.Arrays.toString(ignore) + ")" : shooter.toString())
                        + " -> " + out.size() + " subscriber(s) that see the shooter" + (n == LOG_FIRST ? " (further missiles counted only)" : ""));
            }
            return out;
        } catch (Throwable t) {
            if (missiles.get() <= LOG_FIRST) dfhost.HostBridge.hostLog("missiles for all: failed, shooter-only for this missile: " + t);
            return null;
        }
    }

    /** report line */
    public static String report() {
        return "missiles for all: " + (ON ? "on" : "OFF") + " missiles=" + missiles.get() + " withSeers=" + withSeers.get()
                + " seerCopies=" + seerCopies.get() + " noShooterMesh=" + noShooterMesh.get();
    }
}
