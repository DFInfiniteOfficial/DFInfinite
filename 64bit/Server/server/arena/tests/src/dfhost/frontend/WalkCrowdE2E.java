package dfhost.frontend;

import java.io.File;
import java.util.Random;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [walk bodies 2026-10-30] TEST ONLY: one transport-level GM client on a PRIVATE 64-bit instance (TwoPlayerTest machinery).
 * It logs in to an existing GM character, stands still, GM-spawns the given monsters at its own position (one after the other,
 * --gap ms apart) and stays for --seconds while they attack it. Evidence is in the host logs: the AI node's walk probe
 * (-Ddfhost.walk.probe=true: overlap / gap / walk tick) and the GameLogic's skill loading (r_Dragon Desert).
 * <pre>
 * java -Dtwotest.passwordFile=&lt;secrets&gt;\df64_dev_password.txt ... dfhost.frontend.WalkCrowdE2E --port 47000
 *      --gm-account df64dev2 --gm-character 50001 --spawn 102715:"r_Dragon Desert" --spawn 102042:"r_Goblin Marauder"x8 --seconds 90
 * </pre>
 */
public final class WalkCrowdE2E {
    public static void main(String[] args) throws Exception {
        int port = 47000, gmChar = 50001, seconds = 90, gap = 300, wait = 20;
        String gmAccount = "df64dev2";
        float[] at = null, move = null;
        java.util.List<String> spawns = new java.util.ArrayList<String>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--gm-account")) gmAccount = args[++i];
            else if (args[i].equals("--gm-character")) gmChar = Integer.parseInt(args[++i]);
            else if (args[i].equals("--seconds")) seconds = Integer.parseInt(args[++i]);
            else if (args[i].equals("--wait")) wait = Integer.parseInt(args[++i]);
            else if (args[i].equals("--gap")) gap = Integer.parseInt(args[++i]);
            else if (args[i].equals("--spawn")) spawns.add(args[++i]);
            else if (args[i].equals("--move")) { String[] q = args[++i].split(","); move = new float[] { Float.parseFloat(q[0]), Float.parseFloat(q[1]) }; }
            else if (args[i].equals("--at")) { String[] q = args[++i].split(","); at = new float[] { Float.parseFloat(q[0]), Float.parseFloat(q[1]), Float.parseFloat(q[2]) }; }
        }
        String pwFile = System.getProperty("twotest.passwordFile");
        String password = pwFile == null ? "testpass" : dfhost.webgate.AccountWeb.Options.readSecret(new File(pwFile));
        TwoPlayerTest.portArg = port;
        TwoPlayerTest.msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        TwoPlayerTest.t0 = System.currentTimeMillis();
        java.io.PrintStream out = TwoPlayerTest.out;
        TwoPlayerTest.P c = new TwoPlayerTest.P("C", gmAccount);
        TwoPlayerTest.all.add(c);
        if (!MeleeFaithfulE2E.enter(c, password, gmChar, new Random(), null)) { out.println("RESULT login failed"); return; }
        if (at != null) { c.x = at[0]; c.y = at[1]; c.z = at[2]; }   // the position stream jumps there (what walking there looks like to the server)
        out.println(TwoPlayerTest.ts() + String.format(" RESULT standing at %.2f, %.2f, %.2f; waiting %d s", c.x, c.y, c.z, wait));
        TwoPlayerTest.holdStill(wait * 1000L);
        for (String sp : spawns) {
            int colon = sp.indexOf(':');
            int type = Integer.parseInt(sp.substring(0, colon));
            String res = sp.substring(colon + 1), times = "1";
            int x = res.lastIndexOf('x');
            if (x > 0 && res.substring(x + 1).matches("\\d+")) { times = res.substring(x + 1); res = res.substring(0, x); }
            for (int k = 0; k < Integer.parseInt(times); k++) {
                MeleeFaithfulE2E.spawnMonster(c, type, res);
                out.println(TwoPlayerTest.ts() + " RESULT sent /spawn_monster \"" + res + "\" (" + type + ")");
                TwoPlayerTest.holdStill(gap);
            }
        }
        if (move != null) {   // step away so the crowd has to chase (GM spawns all stand on one spot beside the GM)
            TwoPlayerTest.holdStill(5000);
            c.x += move[0]; c.z += move[1];
            out.println(TwoPlayerTest.ts() + String.format(" RESULT moved to %.2f, %.2f", c.x, c.z));
        }
        TwoPlayerTest.holdStill(seconds * 1000L);
        out.println(String.format("%s RESULT done; health %.1f (drops %d)", TwoPlayerTest.ts(), c.health, c.healthDrops.size()));
        for (TwoPlayerTest.P p : TwoPlayerTest.all) if (p.login != null) p.login.c.close();
        System.exit(0);
    }
}
