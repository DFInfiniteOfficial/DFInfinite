package dfhost.frontend;

import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [monster combat polish 2026-10-21, notes/monster_combat_polish.md] TEST ONLY transport-level client for the
 * monster-archer test: logs in (ADMIN account, combattest_stack.sh), enters the world like {@link GmSpawnTest}, stands at
 * {@code --at}, GM-spawns {@code --resource} after {@code --after} s, then runs a list of movement phases while streaming
 * its own position (20483 exx, 10 Hz) and following the spawned monster's mesh position from the 404 jwu it receives:
 * <ul>
 * <li>{@code still:S} - stand at the current point for S seconds;</li>
 * <li>{@code strafeV:S} - circle the monster at {@code --radius} m with tangential speed V m/s (5 = run, 8 = sprint);</li>
 * <li>{@code zigV:S} - run back and forth across the monster's line of sight (+-8 m) at V m/s.</li>
 * </ul>
 * The y of every reported position is the terrain height (dfhost.terrain.TerrainHeight) so line-of-sight probes see a
 * player standing on the ground. Each phase start/end is printed with the wall clock (ms) so host-side counts
 * (combat-tap lines, -Ddfhost.services.combatTap=true) can be split per phase; the client itself counts 2305 heu damage
 * notifications per phase.
 * <pre>
 * java ... dfhost.frontend.CombatTest --port 21500 --at 5476,226,-3286 --after 15 --radius 18
 *      --pattern still:60,strafe5:60,still:60,strafe8:60 [--resource "r_Goblin Scout"] [--type 102016]
 * </pre>
 */
public final class CombatTest {
    static final int P_HEU = 356;

    static final class Phase { String kind; float speed; int seconds; long start, end; int damage, notifs; }

    public static void main(String[] args) throws Exception {
        int port = 21500, after = 15, type = 102016, function = 117;
        float radius = 18f;
        String resource = "r_Goblin Scout", pattern = "still:60,strafe5:60,still:60,strafe8:60";
        float[] at = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--after")) after = Integer.parseInt(args[++i]);
            else if (args[i].equals("--type")) type = Integer.parseInt(args[++i]);
            else if (args[i].equals("--resource")) resource = args[++i];
            else if (args[i].equals("--radius")) radius = Float.parseFloat(args[++i]);
            else if (args[i].equals("--pattern")) pattern = args[++i];
            else if (args[i].equals("--at")) { String[] p = args[++i].split(","); at = new float[] { Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2]) }; }
        }
        List<Phase> phases = new ArrayList<Phase>();
        for (String p : pattern.split(",")) {
            String[] kv = p.split(":");
            Phase ph = new Phase();
            String k = kv[0];
            ph.kind = k.replaceAll("[0-9.]+$", "");
            String v = k.substring(ph.kind.length());
            ph.speed = v.length() == 0 ? 0f : Float.parseFloat(v);
            ph.seconds = Integer.parseInt(kv[1]);
            phases.add(ph);
        }
        PrintStream out = System.out;
        dfhost.terrain.TerrainHeight terrain = null;
        try { terrain = new dfhost.terrain.TerrainHeight(new File(dfhost.Home.path("data/dev/dfdata")), true, 64); }
        catch (Throwable e) { out.println("terrain unavailable (" + e + "), using the start y"); }

        Msgs msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        Random rnd = new Random();
        long t0 = System.currentTimeMillis();
        GmSpawnTest.State c = new GmSpawnTest.State();
        c.name = "ct" + (System.currentTimeMillis() % 100000);
        c.login = SelfTest.login(port, c.name, "testpass", 0);
        if (c.login.resp == null) { out.println(c.name + ": no 2008 (fatal " + c.login.fatal + ")"); return; }
        c.node = c.login.resp.clientNodeId;
        c.serverNode = c.login.resp.value34;
        int s = c.serverNode;
        c.systemOs = Guid.make(c.node, 50 + Guid.osOffset(s), 0);
        dfhost.net.SelfTest.SimClient sc = c.login.c;
        sc.send(SelfTest.toRecord(SelfTest.bsu(msgs, Guid.make(c.node, 14, 102), Guid.make(c.node, 1800, 2), 0, 0, c.systemOs, -1L, 500)));
        Object bna = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna, "gQ", 0L);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna)));
        Object evo = msgs.create(Msgs.P_EVO, Guid.make(c.node, 21, 3), Guid.make(c.node, 1, 1));
        msgs.set(evo, "dSl", SelfTest.characterSheet(SelfTest.randomName(rnd), SelfTest.randomName(rnd)));
        sc.send(SelfTest.toRecord(msgs.toFrame(evo)));
        Record ak = GmSpawnTest.await(msgs, c, Msgs.P_AKJ, 60000);
        if (ak == null) { out.println(c.name + ": no 263 akj; got " + c.got); return; }
        long gq = msgs.getGuid(msgs.decode(ak.type, ak.payload, ak.src, ak.dst), "gQ");
        c.characterId = Guid.os(gq);
        Object bna2 = msgs.create(Msgs.P_BNA, Guid.make(c.node, 50 + Guid.osOffset(s), 61), Guid.make(c.node, 1, 1));
        msgs.set(bna2, "gQ", gq);
        sc.send(SelfTest.toRecord(msgs.toFrame(bna2)));
        Object khi = msgs.create(640, Guid.make(c.node, 21, 3), ak.src);
        msgs.set(khi, "M", c.characterId);
        sc.send(SelfTest.toRecord(msgs.toFrame(khi)));
        Record ibs = GmSpawnTest.await(msgs, c, GmSpawnTest.P_IBS, 60000);
        if (ibs == null) { out.println(c.name + ": no 11035 ibs; got " + c.got); return; }
        Object ibsm = msgs.decode(ibs.type, ibs.payload, ibs.src, ibs.dst);
        spenefett.util.SFVector3 aCl = (spenefett.util.SFVector3) msgs.get(ibsm, "aCl");
        c.systemOs = ibs.dst;
        c.session = ibs.src;
        c.x = aCl.x; c.y = aCl.y; c.z = aCl.z;
        if (at != null) { c.x = at[0]; c.y = at[1]; c.z = at[2]; }
        float y0 = c.y;
        if (terrain != null) { float h = terrain.heightAt(c.x, c.z); if (!Float.isNaN(h)) c.y = h; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(414, c.systemOs, c.session))));
        Record dfu = GmSpawnTest.await(msgs, c, 50, 30000);
        if (dfu == null) { out.println(c.name + ": no 11027 dfu; got " + c.got); return; }
        sc.send(SelfTest.toRecord(msgs.toFrame(msgs.create(416, c.systemOs, dfu.src))));
        out.println(String.format("[%6.1f] %s: node%d M=%d spawn aCl=[%.1f,%.1f,%.1f] -> standing at [%.1f,%.1f,%.1f] (start y %.1f)",
                (System.currentTimeMillis() - t0) / 1000.0, c.name, c.node, c.characterId, aCl.x, aCl.y, aCl.z, c.x, c.y, c.z, y0));
        Phase cur = null;
        int[] dmg = new int[2];
        pump(msgs, c, 2000, dmg, null);
        if (c.playerObj == 0) { out.println("   no player object (brv ObjectType 114) seen - cannot continue"); return; }

        // stand + GM spawn
        long spawnAt = System.currentTimeMillis() + after * 1000L, nextSend = 0;
        boolean sent = false;
        while (!sent || System.currentTimeMillis() < spawnAt + 8000) {
            long now = System.currentTimeMillis();
            if (now >= nextSend) { nextSend = now + 100; GmSpawnTest.sendExx(msgs, c, c.x, c.y, c.z, 0f); }
            if (!sent && now >= spawnAt) {
                sent = true;
                GmSpawnTest.sendSpawnMonster(msgs, c, function, type, resource);
                out.println(String.format("[%6.1f] wall=%d sent /spawn_monster \"%s\"", (now - t0) / 1000.0, now, resource));
            }
            pump(msgs, c, 20, dmg, null);
        }
        float[] home = new float[] { c.x, c.y, c.z };
        float ang = 0f;
        float zig = 0f, zigDir = 1f;
        for (Phase ph : phases) {
            cur = ph;
            ph.start = System.currentTimeMillis();
            long[] mon = monsterMesh(c, type);
            float[] mp = mon == null ? null : c.last.get(mon[0]);
            if (mp != null) ang = (float) Math.atan2(c.z - mp[2], c.x - mp[0]);
            out.println(String.format("[%6.1f] wall=%d PHASE %s%s for %d s; monster mesh %s at %s; me at [%.1f,%.1f,%.1f]",
                    (ph.start - t0) / 1000.0, ph.start, ph.kind, ph.speed > 0 ? String.valueOf(ph.speed) : "", ph.seconds,
                    mon == null ? "none" : Guid.str(mon[0]), mp == null ? "-" : String.format("[%.1f,%.1f,%.1f]", mp[0], mp[1], mp[2]), c.x, c.y, c.z));
            long end = ph.start + ph.seconds * 1000L, last = ph.start, nextReport = ph.start + 10000, nextPos = 0;
            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis();
                if (now >= nextSend) {
                    float dt = (now - last) / 1000f; last = now;
                    nextSend = now + 100;
                    mon = monsterMesh(c, type);
                    mp = mon == null ? null : c.last.get(mon[0]);
                    float cx = mp == null ? home[0] : mp[0], cz = mp == null ? home[2] : mp[2];
                    if (ph.kind.equals("strafe")) {
                        ang += ph.speed * dt / radius;
                        c.x = cx + radius * (float) Math.cos(ang); c.z = cz + radius * (float) Math.sin(ang);
                    } else if (ph.kind.equals("zig")) {
                        // across the line of sight, centred on the point radius m from the monster in the starting direction
                        zig += zigDir * ph.speed * dt;
                        if (zig > 8f) { zig = 8f; zigDir = -1f; } else if (zig < -8f) { zig = -8f; zigDir = 1f; }
                        float bx = cx + radius * (float) Math.cos(ang), bz = cz + radius * (float) Math.sin(ang);
                        c.x = bx - zig * (float) Math.sin(ang); c.z = bz + zig * (float) Math.cos(ang);
                    }
                    if (terrain != null) { float h = terrain.heightAt(c.x, c.z); if (!Float.isNaN(h)) c.y = h; }
                    float yaw = mp == null ? 0f : (float) Math.atan2(mp[0] - c.x, mp[2] - c.z);
                    GmSpawnTest.sendExx(msgs, c, c.x, c.y, c.z, yaw);
                    if (now >= nextPos) { nextPos = now + 500; out.println(String.format("POS wall=%d me=[%.2f,%.2f,%.2f] monster=%s", now, c.x, c.y, c.z,
                            mp == null ? "-" : String.format("[%.2f,%.2f,%.2f]", mp[0], mp[1], mp[2]))); }
                }
                pump(msgs, c, 20, dmg, ph);
                if (now >= nextReport) {
                    nextReport = now + 10000;
                    out.println(String.format("[%6.1f]   %s: damage notifications so far %d (all heu %d); me [%.1f,%.1f,%.1f] monster %s",
                            (now - t0) / 1000.0, ph.kind, ph.damage, ph.notifs, c.x, c.y, c.z, mp == null ? "-" : String.format("[%.1f,%.1f,%.1f] dist %.1f", mp[0], mp[1], mp[2],
                                    Math.hypot(mp[0] - c.x, mp[2] - c.z))));
                }
            }
            ph.end = System.currentTimeMillis();
        }
        out.println("SUMMARY (wall-clock windows for the host logs):");
        for (Phase ph : phases)
            out.println(String.format("  phase %-7s speed %4.1f  wall %d..%d  damage-received notifications %d (all heu %d)", ph.kind, ph.speed, ph.start, ph.end, ph.damage, ph.notifs));
        out.println(c.name + " received " + c.got);
        c.login.c.close();
    }

    /** {meshGuid} of the first spawned monster of the given resource type (client-side GUID), or null. */
    static long[] monsterMesh(GmSpawnTest.State c, int type) {
        for (Map.Entry<Long, Integer> e : c.resOf.entrySet()) {
            if (e.getValue().intValue() != type) continue;
            long mesh = Guid.make(Guid.node(e.getKey()), Guid.os(e.getKey()), 10003);
            if (c.last.containsKey(mesh)) return new long[] { mesh };
        }
        return null;
    }

    static void pump(Msgs msgs, GmSpawnTest.State c, long ms, int[] dmg, Phase ph) throws Exception {
        long end = System.currentTimeMillis() + ms;
        Record r;
        while (System.currentTimeMillis() < end && (r = SelfTest.nextApp(c.login.c, Math.max(1, end - System.currentTimeMillis()))) != null) {
            GmSpawnTest.note(msgs, c, r);
            if (r.type == P_HEU && ph != null) {
                try {
                    Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
                    int k = msgs.getInt(m, "aKM");
                    ph.notifs++;
                    if (k == 9 || k == 11 || k == 12) ph.damage++;   // DAMAGE_RECEIVED_FROM_PLAYER / _FROM_MONSTER / _FROM_OTHER
                } catch (Exception ignored) { }
            }
        }
    }
}
