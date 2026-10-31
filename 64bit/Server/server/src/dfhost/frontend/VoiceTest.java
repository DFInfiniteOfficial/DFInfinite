package dfhost.frontend;

import java.util.ArrayList;
import java.util.List;

import dfhost.VoiceHub;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [proximity voice 2026-10-24, notes/voice_chat.md] Headless end-to-end test of proximity voice with three simulated game
 * clients (tools/voicetest_stack.sh, Frontend 22700, voice UDP 22750): each logs in, asks "!voice hello" in chat like the New
 * UI, reads its "[voice] hello host port M token range" machine line and opens a scripted UDP voice client
 * (VoiceHub.TestClient). Then: Ann talks; Bob 10 m away hears her (loud), Cid 200 m away hears nothing; Cid walks up to
 * 20 m and hears her; Bob at 30 m hears her quietly, at 45 m nothing; Cid forges Ann's frames (her M, a guessed token / her
 * token from his own address) - nobody hears them; a client that never asked never gets a [voice] line.
 * <pre>
 * java ... dfhost.frontend.VoiceTest --port 22700 [--tag X]
 * </pre>
 */
public final class VoiceTest {
    static int fails = 0;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }
    static void check(String what, boolean ok) { log((ok ? "PASS " : "FAIL ") + what); if (!ok) fails++; }

    static final class Cl {
        final String label, account, first, last;
        EconomyTest.C c;
        int seen = 0, voiceLines = 0;
        String hello;            // the last hello line
        VoiceHub.TestClient v;

        Cl(String label, String account, String name) {
            this.label = label;
            this.account = account;
            String[] nm = name.split(" ", 2);
            first = nm[0];
            last = nm[1];
        }

        void read() {
            for (; seen < c.answers.size(); seen++) {
                Object a = c.answers.get(seen);
                if (a == null || !a.getClass().getName().equals("heu")) continue;
                String d = EconomyTest.msgs.describe(a);
                int k = d.indexOf("[voice] ");
                if (k < 0) continue;
                int e = d.indexOf('\'', k);
                String l = d.substring(k + 8, e < 0 ? d.length() : e).trim();
                voiceLines++;
                if (l.startsWith("hello ")) hello = l;
                log(label + " got [voice] " + l.replaceAll(" [0-9a-f]{6,16} ", " <token> "));
            }
        }
    }

    static final List<Cl> ALL = new ArrayList<Cl>();

    static void hold(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        do {
            for (Cl x : ALL) if (x.c != null && !x.c.closed) EconomyTest.hold(x.c, 60);
        } while (System.currentTimeMillis() < end);
        for (Cl x : ALL) if (x.c != null) x.read();
    }

    static void login(Cl x) throws Exception {
        HoldingsTest.firstName = x.first;
        HoldingsTest.lastName = x.last;
        EconomyTest.C c = new EconomyTest.C();
        c.account = x.account;
        c.lobbyM = 0;
        if (!HoldingsTest.enter(c)) { log("FAIL login " + x.label); System.exit(2); }
        x.c = c;
        log(x.label + " logged in: account " + x.account + " M=" + c.characterId);
    }

    static void tp(Cl x, float px, float py, float pz) throws Exception {
        EconomyTest.teleport(x.c, new float[] { px, py, pz });
        hold(500);
    }

    /** "!voice hello" -> the hello line -> a UDP client, hello on UDP, welcome */
    static boolean join(Cl x) throws Exception {
        RecallTest.say(x.c, "!voice hello");
        for (int i = 0; i < 20 && x.hello == null; i++) hold(500);
        if (x.hello == null) return false;
        String[] w = x.hello.split("\\s+");
        x.v = new VoiceHub.TestClient(w[1], Integer.parseInt(w[2]), Integer.parseInt(w[3]), new java.math.BigInteger(w[4], 16).longValue());
        x.v.hello();
        x.v.drain(300);
        return x.v.count('W') > 0 && Integer.parseInt(w[3]) == x.c.characterId;
    }

    /** Ann sends n frames (40 ms apart); everybody's UDP inbox is read afterwards */
    static void talk(Cl who, int n) throws Exception {
        for (Cl x : ALL) if (x.v != null) x.v.got.clear();
        byte[] pl = new byte[163];
        for (int i = 0; i < n; i++) { who.v.frame(seq++, pl); Thread.sleep(40); }
        for (Cl x : ALL) if (x.v != null) x.v.drain(150);
    }

    static int seq = 0;

    public static void main(String[] args) throws Exception {
        String tag = String.valueOf(System.currentTimeMillis() % 100000);
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--tag")) tag = args[++i];
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        String letters = tag.replaceAll("[^A-Za-z]", "").toLowerCase();
        Cl ann = new Cl("ANN", "voicea" + tag, "Ann Voice" + letters), bob = new Cl("BOB", "voiceb" + tag, "Bob Voice" + letters),
                cid = new Cl("CID", "voicec" + tag, "Cid Voice" + letters);
        ALL.add(ann); ALL.add(bob); ALL.add(cid);

        log("===== 1. three clients log in; Ann 0 m, Bob 10 m, Cid 200 m (Monkfield)");
        for (Cl x : ALL) { login(x); hold(1000); }
        tp(ann, 3696.5f, 230.2f, -2687.6f);
        tp(bob, 3706.5f, 230.2f, -2687.6f);
        tp(cid, 3896.5f, 230.2f, -2687.6f);
        hold(9000);
        check("nobody got a [voice] line before asking (old clients never see one)", ann.voiceLines + bob.voiceLines + cid.voiceLines == 0);

        log("===== 2. '!voice hello' -> token over the game connection -> UDP hello");
        for (Cl x : ALL) check(x.label + " joined voice (hello line, own M, UDP welcome)", join(x));
        hold(1000);

        log("===== 3. Ann talks for 1 s");
        talk(ann, 25);
        int[] b = bob.v.heard(ann.c.characterId), c = cid.v.heard(ann.c.characterId);
        check("Bob (10 m) heard Ann's frames: " + java.util.Arrays.toString(b), b[0] >= 20 && b[1] > 120);
        check("Bob got Ann's name: " + bob.v.nameOf(ann.c.characterId), (ann.first + " " + ann.last).equals(bob.v.nameOf(ann.c.characterId)));
        check("Cid (200 m) heard nothing: " + java.util.Arrays.toString(c), c[0] == 0 && cid.v.count('v') == 0);
        check("Ann did not hear herself", ann.v.count('v') == 0);

        log("===== 4. Cid walks up to 20 m, Bob steps back to 30 m");
        tp(cid, 3716.5f, 230.2f, -2687.6f);
        tp(bob, 3696.5f, 230.2f, -2657.6f);
        hold(1500);
        talk(ann, 10);
        b = bob.v.heard(ann.c.characterId);
        c = cid.v.heard(ann.c.characterId);
        check("Cid (20 m) hears Ann now: " + java.util.Arrays.toString(c), c[0] >= 8 && c[1] > b[1]);
        check("Bob (30 m) hears Ann quietly: " + java.util.Arrays.toString(b), b[0] >= 8 && b[1] < 60);

        log("===== 5. Bob goes to 45 m (range 35 m)");
        tp(bob, 3696.5f, 230.2f, -2642.6f);
        hold(1500);
        talk(ann, 10);
        b = bob.v.heard(ann.c.characterId);
        check("Bob (45 m) hears nothing: " + java.util.Arrays.toString(b), b[0] == 0);

        log("===== 6. forged frames");
        for (Cl x : ALL) x.v.got.clear();
        byte[] pl = new byte[163];
        cid.v.frameAs(ann.c.characterId, 0x1234567890L, 900, pl);       // a guessed token
        cid.v.frameAs(ann.c.characterId, ann.v.token, 901, pl);         // Ann's real token, but from Cid's address
        hold(500);
        for (Cl x : ALL) x.v.drain(200);
        check("forged frames reached nobody", ann.v.count('v') + bob.v.count('v') + cid.v.count('v') == 0);

        log("===== 7. Cid asks again: the same login keeps the same token; voice off (BYE) stops his frames");
        String before = cid.hello;
        cid.hello = null;
        RecallTest.say(cid.c, "!voice hello");
        for (int i = 0; i < 10 && cid.hello == null; i++) hold(500);
        check("same token on a repeated hello", before != null && before.equals(cid.hello));
        cid.v.bye();
        hold(500);
        talk(ann, 5);
        check("Cid turned voice off: nothing forwarded to him", cid.v.count('v') == 0);

        for (Cl x : ALL) if (x.v != null) x.v.close();
        log(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
