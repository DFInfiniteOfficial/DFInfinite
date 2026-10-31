package dfhost.frontend;

import java.io.File;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [audit3 2026-10-27, AUDIT3_REPORT L1-01] Headless end-to-end check that a character-creation session (lobby M = 0) cannot
 * adopt another account's character by sending its own 264 bna{gQ=(0,M,0)} to the native login endpoint (C,1,1).
 * Runs against a multichar-style stack (Frontend + GL + gld + dbgate + clanweb; see tools/multichar_stack.sh):
 * <pre>
 * java -cp ... dfhost.frontend.AdoptTest --port 21960 --http http://127.0.0.1:39080 --dbgate &lt;dbgate dir&gt; [--frontendLog file]
 * </pre>
 * 1. victim account creates a character (M_v) the normal way; 2. a second account opens a creation session and sends
 * 264 bna gQ=(0,M_v,0): the Frontend ignores it (W1-G: only the GL 263 answer adopts), the accounts file is unchanged; 3. the second account's
 * login with lobby M_v is refused; 4. the victim still logs in with M_v; 5. the second account still creates its own character
 * and owns it. Ends with "E2E: N passed, M failed" (exit 0 = all passed).
 */
public final class AdoptTest {

    public static void main(String[] args) throws Exception {
        File feLog = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) MultiCharTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--http")) MultiCharTest.http = args[++i];
            else if (args[i].equals("--dbgate")) MultiCharTest.db = new File(args[++i]);
            else if (args[i].equals("--frontendLog")) feLog = new File(args[++i]);
        }
        EconomyTest.port = MultiCharTest.port;
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = MultiCharTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        MultiCharTest.waitFrontendUp();
        File accFile = new File(MultiCharTest.db, "accounts.properties");
        long tag = System.currentTimeMillis() % 100000;

        // 1. the victim's character
        String victim = MultiCharTest.register("Victim_" + tag);
        EconomyTest.C v = MultiCharTest.enter(victim, 0);
        MultiCharTest.check(v != null && v.characterId > 0, "victim " + victim + " created character " + (v == null ? -1 : v.characterId));
        if (v == null) {
            finish();
            return;
        }
        int mv = v.characterId;
        MultiCharTest.quit(v);
        Thread.sleep(2000);

        // 2. the attacker's creation session claims M_v
        String thief = MultiCharTest.register("Thief_" + tag);
        SelfTest.Login l = SelfTest.login(MultiCharTest.port, thief, MultiCharTest.PW, 0);
        MultiCharTest.check(l.resp != null, "thief creation session (M=0) logged in");
        if (l.resp == null) {
            finish();
            return;
        }
        int node = l.resp.clientNodeId, s = l.resp.value34;
        dfhost.net.SelfTest.SimClient sc = l.c;
        long systemOs = Guid.make(node, 50 + Guid.osOffset(s), 0);
        sc.send(SelfTest.toRecord(SelfTest.bsu(MultiCharTest.msgs, Guid.make(node, 14, 102), Guid.make(node, 1800, 2), 0, 0, systemOs, -1L, 500)));
        Object bna = MultiCharTest.msgs.create(Msgs.P_BNA, Guid.make(node, 50 + Guid.osOffset(s), 61), Guid.make(node, 1, 1));
        MultiCharTest.msgs.set(bna, "gQ", Guid.make(0, mv, 0));
        sc.send(SelfTest.toRecord(MultiCharTest.msgs.toFrame(bna)));
        // [audit3 r1 2026-10-27, W1-G] the 264 no longer adopts anything: it is logged and ignored (no FatalError needed);
        // only the GL's 263 answer to this session's own creation request adopts (FrontendHost.toClient)
        String answer = MultiCharTest.awaitFjo(l, 4000);
        MultiCharTest.check(answer == null || !answer.startsWith("FATAL:"),
                "264 bna gQ=(0," + mv + ",0) from the thief's creation session: ignored, not adopted (" + answer + ")");
        try {
            l.c.close();
        } catch (Exception e) {
            // gone already
        }
        Thread.sleep(1500);
        AccountStore st = new AccountStore(accFile, 0);
        MultiCharTest.check(!st.get(thief).owns(mv), "accounts file: " + thief + " does not own " + mv + " (" + st.get(thief).characters() + ")");
        MultiCharTest.check(st.get(victim).owns(mv) && st.ownerOf(mv).name.equals(victim), "accounts file: " + victim + " still owns " + mv);
        if (feLog != null) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            java.io.InputStream in = new java.io.FileInputStream(feLog);
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0;) bo.write(buf, 0, n);
            in.close();
            String t = new String(bo.toByteArray(), "UTF-8");
            MultiCharTest.check(t.contains("264 bna names character " + mv + " in a session without a character: not adopted"),
                    "Frontend log: 264 bna naming " + mv + " not adopted");
        }

        // 3. the attacker cannot log in with M_v
        Thread.sleep(3000);
        SelfTest.Login r = SelfTest.login(MultiCharTest.port, thief, MultiCharTest.PW, mv);
        for (int i = 0; i < 10 && r.fatal != null && r.fatal.contains("already connected"); i++) {
            if (r.c != null) r.c.close();
            Thread.sleep(3000);
            r = SelfTest.login(MultiCharTest.port, thief, MultiCharTest.PW, mv);
        }
        MultiCharTest.check(r.resp == null && r.fatal != null && r.fatal.startsWith("Character " + mv + " is not on account"),
                "thief login with lobby M " + mv + " refused: '" + r.fatal + "'");
        if (r.c != null) r.c.close();

        // 4. the victim still plays M_v
        EconomyTest.C v2 = MultiCharTest.enter(victim, mv);
        MultiCharTest.check(v2 != null && v2.characterId == mv, "victim logs in with " + mv + " as before");
        if (v2 != null) MultiCharTest.quit(v2);

        // 5. the attacker's own creation still works and is recorded
        EconomyTest.C t = MultiCharTest.enter(thief, 0);
        MultiCharTest.check(t != null && t.characterId > 0 && t.characterId != mv, "thief creates an own character " + (t == null ? -1 : t.characterId));
        if (t != null) {
            MultiCharTest.quit(t);
            Thread.sleep(1500);
            MultiCharTest.check(new AccountStore(accFile, 0).get(thief).owns(t.characterId), "... and owns it in the accounts file");
        }
        finish();
    }

    static void finish() {
        System.out.println("E2E: " + MultiCharTest.pass + " passed, " + MultiCharTest.fail + " failed");
        System.exit(MultiCharTest.fail == 0 ? 0 : 1);
    }
}
