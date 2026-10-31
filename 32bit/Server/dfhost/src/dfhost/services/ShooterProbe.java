package dfhost.services;

import java.lang.reflect.Method;

import spenefett.response.SFResponseBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * TEST ONLY (dfhost.services.testShooterProbe=true, for a lone GameLogic host): fires the game's own server missile
 * object (ddg = SFMissileObjectServer) the way SFContainerMissileSpell (bhl.d) does, so the whole chain runs headless:
 * ddg.initialize -> yc.ax (2309 dc) / yc.createVelocityAutoTimer (2308 jdj) -> ShooterService -> 6144 om -> yc.a(om)
 * stores the timer GUID -> 6146 ecr / 6145 anr -> ddg.a(ecr/anr) -> missile notification 14081 luz, 5635 ggn to the hit
 * object's owner, special effect 13057 gmp -> selfDestruct -> cleanUp -> yc.qi (2310 gxa). Without the service the
 * GL log shows "[SFMissileObject] receiveResponse() Unhandled response received: djr" for every shot.
 *
 * Three missiles from the live test spot (the owner's arrow of the 2026-10-21 GL log):
 *   A  m_Archery_Arrow_01 (type 1, physics) aimed 17 degrees down       -> hits the ground ~7 m ahead
 *   B  m_ManaMissile_01 (type 3, straight, 40 m/s, 150 m) into the void   -> MaxDistanceTravelled after ~3.8 s
 *   C  m_ManaMissile_01 at a synthetic indexed monster 20 m ahead         -> HasHit with that object (its owner GUID is
 *      not a real object here, so the Java's 5635 ggn to it goes nowhere; the point is that ddg consumed the result)
 * Runs on the game thread the way PathProbe does: a pseudo response is queued whose GC() (the first thing
 * SFObjectSpaceManager.b(SFResponseBase) calls while draining) runs the probe and returns null, so the manager drops
 * it. The objects are added through guv.a(kof), which initializes them at once. After the delay it reports whether
 * the missile objects are gone (= they consumed their result and self-destructed).
 */
final class ShooterProbe {
    static final boolean ON = Boolean.getBoolean("dfhost.services.testShooterProbe");
    static final long DELAY_MS = Long.getLong("dfhost.services.testShooterProbeDelayMs", 10000L);
    private final NativeServices s;
    private final long start = System.currentTimeMillis();
    private int stage = 0;
    private long firedAt;
    private Object space;
    private final SFGUID[] guids = new SFGUID[3];

    ShooterProbe(NativeServices s) { this.s = s; }

    /** Pseudo response: GC() runs on the game thread inside SFObjectSpaceManager.b(SFResponseBase) and returns null = drop. */
    final class Tick extends SFResponseBase {
        private boolean fired = false;
        Tick() { this.fdI = 0; this.cW = 0; }
        @Override public SFGUID GC() {
            if (!fired) {
                fired = true;
                maybeFire();
                if (stage < 2) s.sendResponse(new Tick());
            }
            return null;
        }
    }

    /** Host start: begin ticking (no-op unless the property is set). */
    void start() {
        if (!ON) return;
        NativeServices.log("services: testShooterProbe ON: three ddg missiles will be fired after " + DELAY_MS + " ms");
        s.sendResponse(new Tick());
    }

    private void maybeFire() {
        long now = System.currentTimeMillis();
        try {
            if (stage == 0 && now - start >= DELAY_MS) { stage = 1; firedAt = now; fire(); }
            else if (stage == 1 && now - firedAt >= DELAY_MS) { stage = 2; verify(); }
        } catch (Throwable e) {
            NativeServices.log("services: testShooterProbe threw " + e);
            e.printStackTrace();
            stage = 2;
        }
    }

    private void fire() throws Exception {
        Object osm = Class.forName("jej").getField("gcl").get(null);
        SFGUID cVv = (SFGUID) Refl.getStatic("bvd", "cVv");
        if (osm == null || cVv == null) { NativeServices.log("services: testShooterProbe: no object space manager / bvd.cVv"); return; }
        space = osm.getClass().getMethod("bx", SFGUID.class).invoke(osm, cVv);
        if (space == null) { NativeServices.log("services: testShooterProbe: object space " + cVv + " not found"); return; }
        String[] at = System.getProperty("dfhost.services.testShooterProbeAt", "-4055.278,232.95,942.15").split(",");
        SFVector3 pos = new SFVector3(Float.parseFloat(at[0]), Float.parseFloat(at[1]), Float.parseFloat(at[2]));
        // a synthetic monster 20 m ahead (+Z) for missile C; its GUIDs look like the GL's own monster records
        SFGUID mEngine = new SFGUID(NativeServices.OWN_NODE, 1102999, 10003), mOwner = new SFGUID(NativeServices.OWN_NODE, 1102999, 10003);
        s.sensors.objectCreated(mEngine, mOwner, null, 102016, new SFVector3(pos.x, pos.y - 1.5f, pos.z + 20f));
        NativeServices.log("services: testShooterProbe: synthetic monster " + mOwner + " indexed 20 m north of " + pos + "; missile object space " + cVv + " = " + space.getClass().getName());
        guids[0] = missile(cVv, 1, pos, new SFVector3(0f, -0.3f, 1f), "A arrow (physics) 17 deg down");
        guids[1] = missile(cVv, 3, pos, new SFVector3(0f, 0f, -1f), "B mana missile (straight) into the void");
        guids[2] = missile(cVv, 3, pos, new SFVector3(0f, 0f, 1f), "C mana missile (straight) at the synthetic monster");
    }

    private SFGUID missile(SFGUID cVv, int missileType, SFVector3 pos, SFVector3 dir, String what) throws Exception {
        Object ddg = Refl.newInstance("ddg");
        Method bk = space.getClass().getMethod("bk", SFGUID.class);
        SFGUID guid = (SFGUID) bk.invoke(space, cVv);
        find(ddg.getClass(), "setGUID", SFGUID.class).invoke(ddg, guid);
        Refl.set(ddg, "eoJ", guid);                 // the spell container that gets the 14081 luz notification: ourselves (ddg logs it as unhandled, harmless)
        Refl.set(ddg, "hQ", Integer.valueOf(1));    // session id
        Refl.set(ddg, "SkillLevel", Float.valueOf(50f));
        Refl.set(ddg, "Jb", Integer.valueOf(missileType));
        Refl.set(ddg, "Position", pos);
        Refl.set(ddg, "Rotation", Refl.newInstance("jei"));
        float n = (float) Math.sqrt(dir.x * dir.x + dir.y * dir.y + dir.z * dir.z);
        Refl.set(ddg, "StartDirection", new SFVector3(dir.x / n, dir.y / n, dir.z / n));
        Refl.set(ddg, "Power", Float.valueOf(0.5f));
        Refl.set(ddg, "fb", new SFGUID[] {new SFGUID(NativeServices.OWN_NODE, 50000, 10024)});   // the archer's body (bib.bQ)
        find(space.getClass(), "a", Class.forName("kof")).invoke(space, ddg);                   // guv.a(kof): sets the delegator, initialize() -> yc.ax / createVelocityAutoTimer
        NativeServices.log("services: testShooterProbe: missile " + what + " added as " + guid + " (missile info type " + missileType + ", XF=" + Refl.getOr(ddg, "XF", null) + ")");
        return guid;
    }

    private void verify() throws Exception {
        if (space == null) return;
        Method br = find(space.getClass(), "br", SFGUID.class);
        int gone = 0;
        StringBuilder sb = new StringBuilder();
        for (SFGUID g : guids) {
            if (g == null) continue;
            Object o = br.invoke(space, g);
            if (o == null) gone++;
            sb.append(' ').append(g).append(o == null ? "=gone" : "=STILL timer " + Refl.getOr(o, "XE", null));
        }
        NativeServices.log("services: testShooterProbe: after " + DELAY_MS + " ms " + gone + "/3 missile objects self-destructed (consumed their timer result):" + sb
                + " | " + s.shooter.report());
    }

    private static Method find(Class<?> c, String name, Class<?>... types) throws NoSuchMethodException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { Method m = k.getDeclaredMethod(name, types); m.setAccessible(true); return m; } catch (NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }
}
