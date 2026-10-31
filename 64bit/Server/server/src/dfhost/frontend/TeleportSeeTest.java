package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [invisible after teleport 2026-10-23, notes/invisible_after_teleport.md] Two characters A and B on a private stack
 * (tools/portaltest_stack.sh, Frontend 21840). B stands next to A; A sees B. A then makes a SYSTEM teleport (the GM
 * teleport without the quick flag: 16645 gnw FO 6, hwl false -> 11052 bts TELEPORTING -> eac + 11035 ibs re-entry, the
 * same path as /gm_teleport_to_player, portals, recalls) to a spot 3 m from B. PASS when, after the re-entry, A's client
 * holds B's player object again (11033 brv aGI 1 for B's object space). Before the idi fix the re-entry removed B and
 * never created it again.
 *   java -cp ... dfhost.frontend.TeleportSeeTest --port 21840 --account NAME [--at x,y,z] [--rounds N]
 */
public final class TeleportSeeTest {
    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }

    public static void main(String[] args) throws Exception {
        String account = "tpsee" + (System.currentTimeMillis() % 100000);
        float[] at = { 3696.5f, 230.2f, -2687.6f };
        int rounds = 2;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--at")) at = EconomyTest.vec(args[++i]);
            else if (args[i].equals("--rounds")) rounds = Integer.parseInt(args[++i]);
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C a = new EconomyTest.C(), b = new EconomyTest.C();
        a.account = account + "a";
        b.account = account + "b";
        if (!HoldingsTest.enter(a)) { log("FAIL login A"); System.exit(2); }
        if (!HoldingsTest.enter(b)) { log("FAIL login B"); System.exit(2); }
        log("A characterId " + a.characterId + ", B characterId " + b.characterId);
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);   // keep 11035 / 11027 in c.answers: PortalTest.hold answers them
        EconomyTest.LOGGED.add(50);
        PortalTest.current = a; PortalTest.processedFor = a; PortalTest.processed = a.answers.size();
        PortalTest.attacker = b;   // PortalTest.hold streams and drains the second client too
        EconomyTest.teleport(a, at);
        EconomyTest.teleport(b, new float[] { at[0] + 3f, at[1], at[2] });
        PortalTest.processedFor = a;
        PortalTest.hold(a, 8000);
        int fails = 0;
        if (!seesB(a, b, "before any system teleport")) fails++;
        for (int r = 1; r <= rounds; r++) {
            float[] to = { at[0] - 0.5f * r, at[1], at[2] + 0.5f };
            Object gnw = EconomyTest.msgs.create(EconomyTest.P_GNW, EconomyTest.proxyGuid(a), EconomyTest.serverGuid(a, a.playerObj));
            EconomyTest.msgs.set(gnw, "FO", 6);
            EconomyTest.msgs.set(gnw, "hwl", Boolean.FALSE);
            EconomyTest.msgs.set(gnw, "Position", new spenefett.util.SFVector3(to[0], to[1], to[2]));
            EconomyTest.send(a, gnw);
            PortalTest.teleports = 0;
            log(String.format("round %d: A system teleport (gnw FO 6, hwl false) to [%.1f, %.1f, %.1f]", r, to[0], to[1], to[2]));
            PortalTest.hold(a, 15000);
            if (PortalTest.teleports == 0) { log("FAIL round " + r + ": no 11035 re-entry arrived"); fails++; continue; }
            if (!seesB(a, b, "after system teleport " + r)) fails++;
        }
        EconomyTest.out.println();
        log("===== end; " + (fails == 0 ? "ALL PASS" : fails + " FAILURE(S)"));
        System.exit(fails == 0 ? 0 : 1);
    }

    /** A's client knows B's player object (ObjectType 114 in B's object space). */
    static boolean seesB(EconomyTest.C a, EconomyTest.C b, String when) {
        int inSpace = 0;
        boolean player = false;
        for (EconomyTest.Obj o : a.objs.values()) {
            if (Guid.os(o.guid) != b.characterId) continue;
            inSpace++;
            if (o.type == 114) player = true;
        }
        log((player ? "PASS" : "FAIL") + " " + when + ": A's client holds " + inSpace + " object(s) of B's object space "
            + b.characterId + (player ? " including B's player object" : ", NOT B's player object"));
        return player;
    }
}
