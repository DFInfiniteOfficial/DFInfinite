package dfhost.frontend;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [map sharing 2026-10-23, notes/map_sharing.md] Headless test of the clan / party map dots feed with three simulated clients
 * in one process (tools/mapdotstest_stack.sh, Frontend 21970, clan web 21971, ADMIN test accounts). Each client keeps the dots
 * the way the New UI does (full / more / delta / off / share lines) and the scenario checks who sees whom:
 *   Ann (clan leader) and Bob (applies, accepted) are clan mates 1,080 m apart (far outside the area of interest);
 *   Cid stands next to Ann and is in no clan. Then Bob turns sharing off / on, Ann turns it off, Bob relogs with it off.
 * Built on HoldingsTest / EconomyTest plumbing (login, GM teleport, clan create / apply / accept through the web gate).
 * <pre>
 * java ... dfhost.frontend.MapDotsTest --port 21970 --web http://127.0.0.1:21971 [--tag X] [--relog-wait 75] [--no-relog]
 * </pre>
 */
public final class MapDotsTest {
    static int fails = 0;
    static int relogWait = 75;

    static void log(String s) { EconomyTest.out.println(EconomyTest.ts() + " " + s); }
    static void check(String what, boolean ok) { log((ok ? "PASS " : "FAIL ") + what); if (!ok) fails++; }

    /** one simulated client and the dots it would show */
    static final class Cl {
        final String label, account, first, last;
        EconomyTest.C c;
        String sessionKey;
        final Map<String, String[]> dots = new TreeMap<String, String[]>();   // M -> {kind, x, z, name}
        final List<String> lines = new ArrayList<String>();
        int seen = 0, mark = 0, share = -1;
        boolean gotOff;

        Cl(String label, String account, String name) {
            this.label = label;
            this.account = account;
            String[] nm = name.split(" ", 2);
            first = nm[0];
            last = nm[1];
        }

        String name() { return first + " " + last; }

        void read() {
            for (; seen < c.answers.size(); seen++) {
                Object a = c.answers.get(seen);
                if (a == null || !a.getClass().getName().equals("heu")) continue;
                String d = EconomyTest.msgs.describe(a);
                int k = d.indexOf("[mapdots] ");
                if (k < 0) {
                    int j = d.indexOf("Position sharing");
                    if (j >= 0) log(label + " NOTICE " + d.substring(j, Math.min(d.length(), j + 120)));
                    continue;
                }
                int e = d.indexOf('\'', k);
                String l = d.substring(k + 10, e < 0 ? d.length() : e).trim();
                lines.add(l);
                log(label + " MAPDOTS " + l);
                apply(l);
            }
        }

        void apply(String l) {
            String[] parts = l.split(" \\| ");
            String head = parts[0].trim();
            if (head.equals("off")) { dots.clear(); share = 0; gotOff = true; return; }
            if (head.startsWith("share=")) { share = head.endsWith("1") ? 1 : 0; if (share == 0) dots.clear(); return; }
            if (head.startsWith("full")) { dots.clear(); share = 1; }
            for (int i = 1; i < parts.length; i++) {
                String[] w = parts[i].trim().split(" ", 5);
                if (w[0].equals("-") && w.length >= 2) { dots.remove(w[1]); continue; }
                if (w.length < 5) continue;
                dots.put(w[1], new String[] { w[0], w[2], w[3], w[4] });
            }
        }

        String[] byName(String n) {
            for (String[] d : dots.values()) if (d[3].equalsIgnoreCase(n)) return d;
            return null;
        }

        String describe() {
            StringBuilder b = new StringBuilder();
            for (String[] d : dots.values()) {
                if (b.length() > 0) b.append(", ");
                b.append(d[0]).append(':').append(d[3]).append('@').append(d[1]).append(',').append(d[2]);
            }
            return b.length() == 0 ? "none" : b.toString();
        }

        void mark() { read(); mark = lines.size(); gotOff = false; }

        boolean namedSinceMark(String n) {
            for (int i = mark; i < lines.size(); i++) if (lines.get(i).contains(" " + n) && !lines.get(i).startsWith("share")) return true;
            return false;
        }

        int linesSinceMark() { return lines.size() - mark; }
    }

    static final List<Cl> ALL = new ArrayList<Cl>();

    /** keep every client alive (position heartbeats + reading) for ms */
    static void hold(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        do {
            for (Cl x : ALL) if (x.c != null && !x.c.closed) EconomyTest.hold(x.c, 60);
        } while (System.currentTimeMillis() < end);
        for (Cl x : ALL) if (x.c != null) x.read();
    }

    static void login(Cl x, int character) throws Exception {
        HoldingsTest.firstName = x.first;
        HoldingsTest.lastName = x.last;
        EconomyTest.C c = new EconomyTest.C();
        c.account = x.account;
        c.lobbyM = character;
        if (!HoldingsTest.enter(c)) { log("FAIL login " + x.label); System.exit(2); }
        x.c = c;
        x.sessionKey = HoldingsTest.sessionKey;
        x.seen = 0;
        log(x.label + " logged in: account " + x.account + " M=" + c.characterId + " '" + x.name() + "'");
    }

    static void use(Cl x) { HoldingsTest.sessionKey = x.sessionKey; }

    static void tp(Cl x, float px, float py, float pz) throws Exception {
        EconomyTest.teleport(x.c, new float[] { px, py, pz });
        hold(500);
    }

    static void say(Cl x, String text) throws Exception {
        RecallTest.say(x.c, text);
        hold(500);
    }

    static void expectDot(Cl x, Cl of, String kind) {
        x.read();
        String[] d = x.byName(of.name());
        check(x.label + " sees " + of.label + (kind == null ? "" : " as '" + kind + "'") + " (" + x.describe() + ")", d != null && (kind == null || kind.equals(d[0])));
    }

    static void expectNoDot(Cl x, Cl of) {
        x.read();
        boolean named = x.namedSinceMark(of.name());
        check(x.label + " does not see " + of.label + " (dots: " + x.describe() + "; named since mark: " + named + ")", x.byName(of.name()) == null && !named);
    }

    static float[] dotPos(Cl x, Cl of) {
        String[] d = x.byName(of.name());
        return d == null ? null : new float[] { Float.parseFloat(d[1]), Float.parseFloat(d[2]) };
    }

    public static void main(String[] args) throws Exception {
        String tag = String.valueOf(System.currentTimeMillis() % 100000);
        boolean relog = true;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--web")) HoldingsTest.web = args[++i];
            else if (args[i].equals("--tag")) tag = args[++i];
            else if (args[i].equals("--relog-wait")) relogWait = Integer.parseInt(args[++i]);
            else if (args[i].equals("--no-relog")) relog = false;
        }
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        String letters = tag.replaceAll("[^A-Za-z]", "").toLowerCase();   // character and clan names are unique: one set per tag
        Cl ann = new Cl("ANN", "dotsa" + tag, "Ann Alpha" + letters), bob = new Cl("BOB", "dotsb" + tag, "Bob Beta" + letters), cid = new Cl("CID", "dotsc" + tag, "Cid Gamma" + letters);
        ALL.add(ann); ALL.add(bob); ALL.add(cid);
        String clan = letters.length() == 0 ? "Map Wolves" : "Map Wolves " + letters;   // a new name per run (clan names are unique)

        log("===== 1. three clients log in (new characters)");
        for (Cl x : ALL) { login(x, 0); hold(1000); }
        EconomyTest.equip(ann.c, "r_Gold:60000");
        hold(3000);

        log("===== 2. Ann at Monkfield, Bob at Sanguine (1,080 m east), Cid next to Ann");
        tp(ann, 3696.5f, 230.2f, -2687.6f);
        tp(bob, 4777.3f, 234.2f, -2654.5f);
        tp(cid, 3700.0f, 230.2f, -2690.0f);
        hold(6000);
        check("before any clan: Ann sees nobody (" + ann.describe() + ")", ann.dots.isEmpty());
        check("before any clan: Cid sees nobody (" + cid.describe() + ")", cid.dots.isEmpty());
        check("every client got its share state (full share=1 n=0)", ann.share == 1 && bob.share == 1 && cid.share == 1);

        log("===== 3. Ann creates '" + clan + "', Bob applies, Ann accepts");
        use(ann);
        HoldingsTest.clan(ann.c, clan);
        hold(2000);
        use(bob);
        HoldingsTest.apply(bob.c, clan);
        hold(2000);
        use(ann);
        HoldingsTest.accept(ann.c);
        hold(8000);
        for (Cl x : ALL) x.mark = 0;
        expectDot(ann, bob, "c");
        expectDot(bob, ann, "c");
        float[] p = dotPos(ann, bob);
        check("Bob's dot is at Sanguine, 1,080 m from Ann (beyond the area of interest): " + (p == null ? "none" : p[0] + "," + p[1]),
                p != null && Math.abs(p[0] - 4777.3f) < 5 && Math.abs(p[1] + 2654.5f) < 5);
        expectNoDot(ann, cid);
        expectNoDot(bob, cid);
        expectNoDot(cid, ann);
        expectNoDot(cid, bob);
        check("Cid (no clan, standing next to Ann) never got a single entry: " + cid.lines, cid.dots.isEmpty() && !cid.namedSinceMark(ann.name()) && !cid.namedSinceMark(bob.name()));

        log("===== 4. Bob moves 300 m: Ann gets the new position, Cid gets nothing");
        for (Cl x : ALL) x.mark();
        tp(bob, 4477.3f, 234.2f, -2654.5f);
        hold(6000);
        p = dotPos(ann, bob);
        check("Ann's dot of Bob followed him (" + (p == null ? "none" : p[0] + "," + p[1]) + ")", p != null && Math.abs(p[0] - 4477.3f) < 5);
        check("Cid got no line at all", cid.linesSinceMark() == 0);

        log("===== 5. Bob turns sharing OFF: neither sees the other (reciprocal)");
        for (Cl x : ALL) x.mark();
        say(bob, "!mapshare off");
        hold(4000);
        check("Bob got 'off' / share=0 and has no dots (" + bob.describe() + ")", bob.share == 0 && bob.dots.isEmpty());
        expectNoDot(ann, bob);
        bob.mark();
        tp(ann, 3796.5f, 230.2f, -2687.6f);
        hold(6000);
        check("Bob (off) received no position of Ann after her move: " + bob.lines.subList(bob.mark, bob.lines.size()), !bob.namedSinceMark(ann.name()) && bob.dots.isEmpty());
        say(bob, "!mapshare status");
        hold(2000);
        check("!mapshare status says share=0", bob.share == 0);

        log("===== 6. Bob turns sharing ON again");
        for (Cl x : ALL) x.mark();
        say(bob, "!mapshare on");
        hold(5000);
        expectDot(bob, ann, "c");
        expectDot(ann, bob, "c");
        check("Cid still got nothing", cid.linesSinceMark() == 0);

        log("===== 7. Ann turns sharing OFF (the other side)");
        for (Cl x : ALL) x.mark();
        say(ann, "!mapshare off");
        hold(5000);
        check("Ann got 'off' and has no dots", ann.share == 0 && ann.dots.isEmpty());
        expectNoDot(bob, ann);
        bob.mark();
        tp(bob, 4577.3f, 234.2f, -2654.5f);
        hold(6000);
        check("Ann (off) received no position of Bob after his move", !ann.namedSinceMark(bob.name()));
        say(ann, "!mapshare on");
        hold(5000);
        expectDot(ann, bob, "c");

        if (relog) {
            log("===== 8. persistence: Bob turns sharing OFF and relogs");
            ann.mark();
            say(bob, "!mapshare off");
            hold(3000);
            bob.c.login.c.close();
            bob.c.closed = true;
            log("waiting " + relogWait + " s for the logout save");
            hold(relogWait * 1000L);
            int m = bob.c.characterId;
            bob.lines.clear();
            bob.mark = 0;
            bob.dots.clear();
            bob.share = -1;
            login(bob, m);
            hold(14000);                                       // DfMapShare sends nothing in the first 8 s (dfhost.mapshare.settleMs)
            check("after the relog Bob is still OFF ('off' received, no dots): " + bob.lines, bob.gotOff && bob.share == 0 && bob.dots.isEmpty());
            expectNoDot(ann, bob);
            say(bob, "!mapshare on");
            hold(5000);
            expectDot(bob, ann, "c");
        }

        EconomyTest.out.println();
        for (Cl x : ALL) { log("===== end " + x.label + ": " + x.lines.size() + " [mapdots] lines, received " + x.c.got); if (!x.c.closed) x.c.login.c.close(); }
        log(fails == 0 ? "ALL PASS" : fails + " FAILURE(S)");
        System.exit(fails == 0 ? 0 : 1);
    }
}
