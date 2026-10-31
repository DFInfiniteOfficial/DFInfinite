package dfhost.frontend;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [parity dbhandlers 2026-10-29, notes/parity_dbhandlers.md] Headless test of the GM ban / kick path (test-only, not shipped).
 *   victim: java ... dfhost.frontend.BanTest --port P --account B [--character M | --name First_Last] --hold 90
 *           logs in, streams its position for --hold seconds and reports a 265 fjo (kick) and whether the server closed
 *           the connection. A refused login prints "LOGIN REFUSED" and exits 3.
 *   gm:     java ... dfhost.frontend.BanTest --port P --account A [--character M] --ban "First Last" --minutes 5 --reason text [--kick]
 *           sends what /gm_ban (hba.af) or /gm_kick (hba.ae) sends: 16645 gnw FO 7, hwl ban flag, cV name, hwi reason, hwj minutes,
 *           and prints the GM notifications for 8 s (ChatCmdTest.hold).
 */
public final class BanTest {
    public static void main(String[] args) throws Exception {
        String account = "bantest", ban = null, reason = "parity ban test";
        int character = 0, minutes = 5, holdS = 60;
        boolean kickOnly = false;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--name")) { String[] n = args[++i].split("_", 2); HoldingsTest.firstName = n[0]; HoldingsTest.lastName = n[1]; }
            else if (args[i].equals("--ban")) ban = args[++i];
            else if (args[i].equals("--minutes")) minutes = Integer.parseInt(args[++i]);
            else if (args[i].equals("--reason")) reason = args[++i];
            else if (args[i].equals("--hold")) holdS = Integer.parseInt(args[++i]);
            else if (args[i].equals("--kick")) kickOnly = true;
        }
        try { EconomyTest.loadResourceTree(); } catch (Exception e) { // dev-tree path only (EconomyTest.java:169); names are cosmetic
        }
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.C c = new EconomyTest.C();
        c.account = account;
        c.lobbyM = character;
        boolean in;
        try {
            in = HoldingsTest.enter(c);
        } catch (Exception e) {
            ChatCmdTest.log("LOGIN REFUSED / failed: " + e);
            System.exit(3);
            return;
        }
        if (!in) { ChatCmdTest.log("LOGIN REFUSED / failed (see above)"); System.exit(3); }
        ChatCmdTest.log("logged in as account " + account + " character M=" + c.characterId);
        EconomyTest.LOGGED.add(EconomyTest.P_IBS);
        if (ban == null) {
            long end = System.currentTimeMillis() + holdS * 1000L;
            while (System.currentTimeMillis() < end && !c.closed) ChatCmdTest.hold(c, 1000);
            Integer fjo = c.got.get("fjo");
            ChatCmdTest.log("victim: 265 fjo received " + (fjo == null ? 0 : fjo) + "x; connection " + (c.closed ? "CLOSED by the server" : "still open"));
            if (!c.closed) c.login.c.close();
            System.exit(0);
        }
        Object m = EconomyTest.msgs.create(EconomyTest.msgs.codec().classOf(ChatCmdTest.newOf("gnw")).id, EconomyTest.proxyGuid(c),
                EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(m, "FO", 7);
        EconomyTest.msgs.set(m, "hwl", !kickOnly);
        EconomyTest.msgs.set(m, "cV", ban);
        EconomyTest.msgs.set(m, "hwi", reason);
        EconomyTest.msgs.set(m, "hwj", minutes);
        EconomyTest.send(c, m);
        ChatCmdTest.log("GM: 16645 gnw FO 7 " + (kickOnly ? "kick" : "ban " + minutes + " min") + " '" + ban + "' reason '" + reason + "'");
        ChatCmdTest.hold(c, 8000);
        for (String l : ChatCmdTest.lines) ChatCmdTest.log("GM notification: " + l);
        c.login.c.close();
        System.exit(0);
    }
}
