package dfhost.frontend;

import java.io.PrintStream;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import dfhost.frontend.EconomyTest.C;
import dfhost.frontend.EconomyTest.Obj;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md] TEST ONLY. Transport-level simulated client for the Auction House
 * (DfAuction) on a PRIVATE stack instance. Re-uses the login / inventory model of {@link EconomyTest} and the chat helpers of
 * {@link TesterTokenTest} / {@link DeathMountTest}.
 * <pre>
 * java -cp classes;test1048.jar dfhost.frontend.AuctionTest --port 47000 --account NAME [--character M | --name "First Last"] --password-file FILE --db DIR --steps "..."
 * </pre>
 * Steps (comma separated; ';' inside an argument stands for ','; $1 = the last grab, $item = the last item picked, $M = this character):
 *   ah:TEXT        say "!ah TEXT" (the window's request line); gm:TEXT = say "!ahgm TEXT"
 *   item:RES       pick an own BACKPACK item of that resource (e.g. r_Hammer) as $item ("os.obj", the client's view)
 *   count:RES:N    own items of RES on the character (backpack + bank, client view): PASS when N
 *   usenpc         use the nearest "Auctioneer of ..." NPC (4617 s_Use Object) - the window opens with "[ah] open"
 *   dbgold:N       the SAVED record (private dbgate): bank gold == N;  dbitem:RES:N  saved count of RES (inventory + bank)
 *   + TesterTokenTest's: say, expect, expectno, grab, wait, inv, equip, tp, relog, quit, use (the Tester's Token: 1,000,000 bank gold)
 */
public final class AuctionTest {
    static PrintStream out = System.out;
    static String dbDir;
    static String item = "";

    public static void main(String[] args) throws Exception {
        String account = "df64dev2", steps = "", pw = null;
        int character = 0;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) EconomyTest.port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--steps")) steps = args[++i];
            else if (args[i].equals("--db")) dbDir = args[++i];
            else if (args[i].equals("--password-file")) pw = args[++i];
            else if (args[i].equals("--name")) { String[] nm = args[++i].split(" "); EconomyTest.newFirst = nm[0]; EconomyTest.newLast = nm[nm.length - 1]; }
        }
        if (pw != null) EconomyTest.password = dfhost.webgate.AccountWeb.Options.readSecret(new java.io.File(pw));
        EconomyTest.loadResourceTree();
        DeathMountTest.table = ProxyTable.loadDefault();
        DeathMountTest.msgs = new Msgs(new ProxyCodec(DeathMountTest.table));
        EconomyTest.table = DeathMountTest.table;
        EconomyTest.msgs = DeathMountTest.msgs;
        TesterTokenTest.dbDir = dbDir;
        DeathMountTest.dbDir = dbDir;
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(DeathMountTest.P_IKW);
        EconomyTest.LOGGED.add(EconomyTest.P_HEU);
        EconomyTest.LOGGED.add(EconomyTest.P_HQM);
        TesterTokenTest.TOKEN = EconomyTest.res("r_Testers Token");
        AutoAmmoTest.ARROWS = new int[] { TesterTokenTest.TOKEN };
        C c = new C();
        c.account = account;
        c.lobbyM = character;
        if (!DeathMountTest.enter(c)) { out.println("LOGIN FAILED"); System.exit(2); }
        out.println(ts() + " logged in as account " + account + " character M=" + c.characterId);
        out.println(ts() + " CHARACTER M=" + c.characterId);
        for (String stp : EconomyTest.splitSteps(steps)) {
            out.println();
            out.println(ts() + " ===== step " + stp);
            String arg = stp.indexOf(':') > 0 ? stp.substring(stp.indexOf(':') + 1) : "";
            String name = stp.indexOf(':') > 0 ? stp.substring(0, stp.indexOf(':')) : stp;
            arg = arg.replace(';', ',').replace("$1", ChatCmdTest.grabbed).replace("$item", item).replace("$M", String.valueOf(c.characterId));
            try {
                c = step(c, name, arg);
            } catch (Exception e) {
                out.println(ts() + " step " + stp + " threw " + e);
                e.printStackTrace(out);
                TesterTokenTest.fails++;
            }
        }
        out.println();
        int f = TesterTokenTest.fails;
        out.println(ts() + " ===== end; " + (f == 0 ? "ALL PASS" : f + " FAILURE(S)"));
        if (!c.closed) c.login.c.close();
        System.exit(f == 0 ? 0 : 1);
    }

    static String ts() { return EconomyTest.ts(); }

    static C step(C c, String name, String arg) throws Exception {
        if (CraftTest.step(c, name, arg)) return c;   // [crafting window 2026-10-31] craft:, wskill:, station, make:, have:, prep:
        if (BankTest.step(c, name, arg)) return c;   // [bank tabs 2026-10-31] bank:, bankgm:, bankopen, bankput:, shop:
        if (EnchantTest.step(c, name, arg)) return c;   // [enchanting window 2026-11-01] ench:, eskill:, estation, econt, eput:, enchant, ewear:, edraw, eback:, eunwear:, eskillset:
        if (name.equals("ah")) say(c, "!ah " + arg);
        else if (name.equals("gm")) say(c, "!ahgm " + arg);
        else if (name.equals("item")) pick(c, arg);
        else if (name.equals("count")) { String[] w = arg.split(":"); int n = own(c, EconomyTest.res(w[0])); TesterTokenTest.verdict("own " + w[0] + " = " + n + " (want " + w[1] + ")", n == Integer.parseInt(w[1])); }
        else if (name.equals("usenpc")) usenpc(c, arg);
        else if (name.equals("dbgold")) db(c, -1, Long.parseLong(arg), null);
        else if (name.equals("dbitem")) { String[] w = arg.split(":"); db(c, EconomyTest.res(w[0]), Long.parseLong(w[1]), w[0]); }
        else return TesterTokenTest.step(c, name, arg);
        return c;
    }

    static void say(C c, String text) throws Exception {
        TesterTokenTest.lineMark = c.answers.size();
        DeathMountTest.say(c, text);
        TesterTokenTest.hold(c, 2500);
        for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) out.println(ts() + "   LINE " + (l.length() > 240 ? l.substring(0, 240) : l));
    }

    static int own(C c, int res) {
        int n = 0;
        for (Obj o : c.objs.values()) if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId) n += Math.max(1, o.qty);
        return n;
    }

    static void pick(C c, String resName) {
        int res = EconomyTest.res(resName);
        for (Obj o : c.objs.values()) {
            if (o.type == 30 && o.res == res && Guid.os(o.guid) == c.characterId && !EconomyTest.inBank(c, o)) {
                item = Guid.os(o.guid) + "." + Guid.obj(o.guid);
                out.println(ts() + " ITEM " + o.label() + " -> $item = " + item);
                return;
            }
        }
        out.println(ts() + " FAIL item: no " + resName + " in the backpack");
        TesterTokenTest.fails++;
    }

    static void usenpc(C c, String want) throws Exception {
        Obj vendor = null;
        for (Obj o : c.objs.values()) if (o.type == 96 && String.valueOf(o.attrs.get("del#1328")).contains("Auctioneer of ")) {
            vendor = o;
            out.println(ts() + " AUCTIONEER IN VIEW " + Guid.str(o.guid) + " " + o.attrs.get("del#1328"));   // [market stand] a replaced stand must be gone
        }
        if (vendor == null) {
            StringBuilder b = new StringBuilder();
            for (Obj o : c.objs.values()) if (o.type == 96) b.append(' ').append(o.attrs.get("del#1328"));
            out.println(ts() + " FAIL usenpc: no auctioneer in view; vendors seen:" + b);
            TesterTokenTest.fails++;
            return;
        }
        Obj mesh = EconomyTest.meshOf(c, vendor);
        String body = EconomyTest.rn(vendor.res).replaceAll("\\(\\d+\\)$", "");   // the vendor creature's resource = its body
        out.println(ts() + " USENPC " + vendor.label() + " " + vendor.attrs.get("del#1328") + " body " + body + " (mesh "
                + (mesh == null ? "none" : mesh.label()) + ")");
        // [market stand 2026-10-31] usenpc:RES = the auctioneer's body must be RES (e.g. r_Auction Stand)
        if (want.length() > 0) TesterTokenTest.verdict("auctioneer body " + body + " (want " + want + ")", body.equalsIgnoreCase(want));
        TesterTokenTest.lineMark = c.answers.size();
        EconomyTest.useObject(c, vendor.guid, mesh == null ? vendor.guid : mesh.guid, mesh == null ? vendor.res : mesh.res, new float[] { c.x, c.y, c.z });
        TesterTokenTest.hold(c, 3000);
        for (String l : TesterTokenTest.lines(c, TesterTokenTest.lineMark)) out.println(ts() + "   LINE " + (l.length() > 240 ? l.substring(0, 240) : l));
    }

    /** the saved character record (54,M,0) in a copy of the private dbgate journal: bank gold, or the count of one resource */
    static void db(C c, int res, long want, String label) throws Exception {
        java.io.File src = new java.io.File(dbDir, "storage/objects.dat");
        java.io.File tmp = java.io.File.createTempFile("ahdump", ".dat");
        java.io.FileInputStream fin = new java.io.FileInputStream(src);
        java.io.FileOutputStream fout = new java.io.FileOutputStream(tmp);
        try { byte[] buf = new byte[65536]; int k; while ((k = fin.read(buf)) > 0) fout.write(buf, 0, k); } finally { fin.close(); fout.close(); }
        dfhost.dbgate.ObjectStore st = new dfhost.dbgate.ObjectStore(tmp);
        byte[] b = st.get(Guid.make(54, c.characterId, 0));
        st.close();
        tmp.delete();
        if (b == null) { out.println(ts() + " DB: no record - FAIL"); TesterTokenTest.fails++; return; }
        Object gf = DeathMountTest.msgs.codec().decodeNested(b);
        String rn = res < 0 ? "r_Gold" : EconomyTest.rn(res).replaceAll("\\(\\d+\\)$", "");
        long[] inv = new long[1], bank = new long[1];
        walk(EconomyTest.getF(gf, "kA"), rn, res < 0, inv);
        walk(EconomyTest.getF(gf, "kB"), rn, res < 0, bank);
        out.println(ts() + " DB (saved record M=" + c.characterId + "): " + rn + " inventory " + inv[0] + ", bank " + bank[0]);
        if (res < 0) TesterTokenTest.verdict("saved bank gold " + bank[0] + " == " + want, bank[0] == want);
        else TesterTokenTest.verdict("saved " + label + " " + (inv[0] + bank[0]) + " == " + want, inv[0] + bank[0] == want);
    }

    static void walk(Object n, String name, boolean qty, long[] sum) {
        if (n == null) return;
        String nm = String.valueOf(EconomyTest.getF(n, "lzY"));
        Object q = EconomyTest.getF(n, "jW");
        if (nm.equals(name)) sum[0] += qty ? (q instanceof Number ? ((Number) q).longValue() : 0) : (q instanceof Number ? Math.max(1, ((Number) q).intValue()) : 1);
        Object ch = EconomyTest.getF(n, "lAa");
        if (ch != null) for (int k = 0; k < Array.getLength(ch); k++) walk(Array.get(ch, k), name, qty, sum);
    }
}
