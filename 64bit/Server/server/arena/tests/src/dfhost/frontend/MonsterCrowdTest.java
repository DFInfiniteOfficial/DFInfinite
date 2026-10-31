package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileReader;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [monstercollision 2026-10-29, notes/parity_monstercollision.md] TEST ONLY: ArenaTest's script runner plus two verbs for the
 * monster crowd tests (everything else is handed to ArenaTest.step):
 * <pre>
 *   A swingat X Y Z SKILL     swing / cast SKILL at the point X Y Z (aim at a spot, e.g. into a monster crowd; no target client)
 *   A castat X Y Z SKILL      cast SKILL (charged 1.6 s, like ArenaTest cast) at the point X Y Z (ground-target spells: Volcano ...)
 *   A face X Y Z              turn A toward the point (the yaw is streamed with A's position)
 * </pre>
 * Run like ArenaTest (run_vps.sh with this class name).
 */
public final class MonsterCrowdTest {
    public static void main(String[] args) throws Exception {
        String script = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--script")) script = args[++i];
            else if (args[i].equals("--config")) { ArenaTest.cfgPath = args[++i]; ArenaTest.cfg.load(new java.io.FileInputStream(ArenaTest.cfgPath)); }
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        EconomyTest.LOGGED.add(50);
        BufferedReader r = new BufferedReader(new FileReader(script));
        String l;
        while ((l = r.readLine()) != null) {
            l = l.trim();
            if (l.length() == 0 || l.startsWith("#")) continue;
            EconomyTest.out.println();
            ArenaTest.log("===== " + l);
            try {
                String[] w = l.split("\\s+", 3);
                EconomyTest.C c = ArenaTest.clients.get(w[0]);
                if (c != null && w.length > 2 && w[1].equals("spawnmany")) {   // spawnmany N RESOURCE: N GM spawns, 150 ms apart
                    String[] q = w[2].trim().split("\\s+", 2);
                    int n = Integer.parseInt(q[0]);
                    for (int i = 0; i < n; i++) {
                        Object cmt = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(RecallTest.newCmt()).id, Guid.make(c.node, 21, 6), Guid.make(101, 8, 6));
                        EconomyTest.msgs.set(cmt, "dNi", 1);
                        EconomyTest.msgs.set(cmt, "dNk", "!arena pve spawn " + q[1].trim());
                        EconomyTest.send(c, cmt);
                        ArenaTest.pump(150);
                    }
                    ArenaTest.log("SPAWNMANY " + n + " x " + q[1].trim());
                    ArenaTest.pump(2000);
                } else if (c != null && w.length > 2 && (w[1].equals("swingat") || w[1].equals("castat") || w[1].equals("face"))) {
                    String[] q = w[2].trim().split("\\s+", 4);
                    EconomyTest.C t = new EconomyTest.C();
                    t.x = Float.parseFloat(q[0]); t.y = Float.parseFloat(q[1]); t.z = Float.parseFloat(q[2]);
                    if (w[1].equals("face")) { c.yaw = (float) Math.atan2(t.x - c.x, t.z - c.z); ArenaTest.log("FACE yaw " + Math.toDegrees(c.yaw)); ArenaTest.pump(500); }
                    else { ArenaTest.label.put(t, "point(" + q[0] + "," + q[1] + "," + q[2] + ")"); ArenaTest.cast(c, q[3].trim(), t, w[1].equals("castat") ? 1600L : 600L); ArenaTest.pump(1500); }
                } else ArenaTest.step(l);
            } catch (Throwable t) {
                ArenaTest.result(false, "step '" + l + "' threw " + t);
                t.printStackTrace(EconomyTest.out);
            }
        }
        EconomyTest.out.println();
        ArenaTest.log("==== SUMMARY: " + ArenaTest.passes + " PASS, " + ArenaTest.fails + " FAIL");
        for (EconomyTest.C c : ArenaTest.clients.values()) try { c.login.c.close(); } catch (Throwable t) { }
        System.exit(0);
    }
}
