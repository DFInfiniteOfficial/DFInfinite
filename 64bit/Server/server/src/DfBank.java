/*
 * [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md] Bank tabs (each tab a full bank page that adds storage), bank sort /
 * stack / search, vendor purchases paid from the bank, and the bank API for other server features (GameLogic, default package).
 *
 * STORAGE. The game caps one inventory at 2000 entries (gxu transfer check), which was the whole bank before tabs. Now:
 *  - the LIVE bank (the game's own bank inventory le, saved in the database with the character as before) holds the tab the player
 *    looks at (the "view" tab); every other tab is a server-side container: its item trees stored as the game's own persistence
 *    records (lwx with children, ProxyCodec - the format the auction house keeps listed items in), in <dir>/chars/<M>.txt;
 *  - a tab holds entriesPerTab places (default 1000: the 2 free tabs = the old 2000 entries); bought tabs 3..10 add 1000 each;
 *  - [rev 3, 2026-11-01] gold is an item like any other: it stays in the tab it was put in (tabs are isolated containers). Payments
 *    "from the bank" (vendors, tab purchases, the auction house, Prepare bag) use ensureLiveGold: the shown tab's gold first, then the
 *    other tabs in order, brought into the shown tab by a normal crash-safe swap (a stored stack is split when only part is needed);
 *    income lands in the live bank = the shown tab (the last shown tab while the bank is closed).
 * SWAPS (switching tab, moving an item to another tab, sort all, fetching an item for another feature): one transaction:
 *  (a) the leaving items are serialized; (b) in memory they leave the live bank and the arriving records are created in it;
 *  (c) the new stash AND a pending record (leaving items: persistent id + type; arriving items: their new persistent id + type +
 *  their record) are written to the file at once (tmp + fsync + atomic replace); (d) the game's single-character save (7185 hib, as
 *  at logout); (e) its reply clears the pending record. A crash before (c) changes nothing anywhere. A crash after (c) is resolved 2 s
 *  after the next login, item by item, from what the database loaded: a leaving item still in the bank -> its stash copy is dropped;
 *  an arriving item missing from the bank -> its record goes back into the stash. No duplicate, no loss. (Residual risk as in the
 *  auction house: an arriving stack merged by the player in the milliseconds between the database write and (e).)
 * MIGRATION. A bank of the old size (up to 2000 entries in one inventory) is split at the first sync: the view tab keeps
 * entriesPerTab places, the rest goes to the next tabs (a normal swap, so crash safe). Tab numbers of the first tab version
 * (p.<pid>=<tab> lines) are honoured.
 * BUYING A TAB: pend=<tab>,<bank gold before>,<price> journaled, gold taken, save; a crash is resolved at login by the bank gold.
 * VENDORS (lot / lvl overrides): the missing gold moves from the bank into the backpack right before the game's gold check; a failed
 * purchase gives it back. Selling is unchanged (gold into the backpack).
 * Transport: "!bank ..." chat lines from the bank window's tab bar, "[bank] ..." machine lines back. GM (tier 15+): "!bankgm".
 * Config: <dir>/bank.properties (re-read every 10 s; template 64bit/Server/server/bank.properties.template).
 *
 * API for other server features (game thread only), see BANK_TABS_DESIGN.md "API": find / fetch / moveInto / splitInto / saveSoon.
 */
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.util.SFGUID;

public final class DfBank {
    private DfBank() {
    }

    static final String[] DETAILS = {
        "Bank tabs: every tab is a full bank page. Buy more tabs with gold from your bank (the + on the bank window).",
        "The bank window's tab bar sends these lines itself: sync, view, move, buy, sort, sortall, find."};
    static final String[] GM_DETAILS = {
        "!bankgm info [First Last]  - tabs, places used per tab, pending purchase / swap",
        "!bankgm tabs <n> [First Last]  - set the number of tabs (test / support; logged in audit.log; never fewer than hold items)",
        "!bankgm status  - totals of this server",
        "TEST DATA: !bankgm fill <n> [r_Type] (an old-size bank, migrated at the next sync), !bankgm unfill [r_Type], !bankgm test skipack | skipsave"};

    // ------------------------------------------------------------------ configuration
    static final String DIR = System.getProperty("dfhost.bank.dir", "../bank");
    static volatile boolean enabled = true, vendorPay = true;
    static int startTabs = 2, maxTabs = 10, perTab = 1000;
    static long[] prices = {0, 0, 0, 5000, 10000, 20000, 35000, 60000, 100000, 150000, 250000};
    static long fileStamp = -1, nextFileCheck = 0;

    // ------------------------------------------------------------------ state

    /** one stored item tree of a tab that is not shown */
    static final class Stash {
        long id;
        int tab, res, entries, qty;
        String name = "", b64 = "", names = "";
    }

    /** a swap waiting for its save reply: leaving (now stashed) and arriving (now live) items */
    static final class Txn {
        long id;   // also its sequence: a save reply covers every txn with an id up to the cover of its request
        int prevView, newView;
        final List<long[]> out = new ArrayList<long[]>();   // {stash id, pid, res}
        final List<Stash> in = new ArrayList<Stash>();      // the records that arrived; Stash.qty reused as the new pid
        final List<Integer> inRes = new ArrayList<Integer>();
    }

    static final class Acc {
        int m, tabs, view = 1;
        long nextId = 1;
        final Map<Long, Stash> stash = new LinkedHashMap<Long, Stash>();
        Map<Integer, Integer> oldPid = new HashMap<Integer, Integer>();   // first tab version: pid -> tab (migration only)
        int pendTab;
        long pendBefore, pendPrice, pendSeq;
        final List<Txn> txns = new ArrayList<Txn>();   // swaps waiting for their save reply, oldest first
        boolean inFlight, checked, migrated;
        long lastReq;
    }

    static final Map<Integer, Acc> accs = new HashMap<Integer, Acc>();
    static final Map<Integer, Long> seenAt = new HashMap<Integer, Long>();
    static final Map<Integer, Integer> saves = new HashMap<Integer, Integer>();   // bu -> M
    static final Map<Integer, long[]> saveSent = new HashMap<Integer, long[]>();  // bu -> {sentAt, tries}
    /** [security 2026-11-01, SEC-02] bu -> the Acc (this load of the character's bank record) the save was requested for */
    static final Map<Integer, Acc> saveAcc = new HashMap<Integer, Acc>();
    static final Map<Integer, Long> saveCover = new HashMap<Integer, Long>();   // bu -> the highest txn / purchase id in memory at the request
    static int nextBu = 1000000000;
    static boolean registered;
    static long nextScan;
    static int bought, sorts, merges, swaps, migrations, recovered, refusedDeposits, vendorTopUps, vendorRefunds;
    static final Map<Integer, long[]> topUps = new HashMap<Integer, long[]>();

    // ------------------------------------------------------------------ registration (dfhost.ChatCommandRelay)

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("bank", "[sync | view | move | buy | sort | sortall | find]", "bank tabs, search and sort (the bank window sends these)",
                DETAILS, DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
        DfChatCommands.register("bankgm", "info [name] | tabs <n> [name] | status", "bank tabs staff tools", GM_DETAILS, DfChatCommands.GM,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        gm(c);
                    }
                });
    }

    // ------------------------------------------------------------------ tick (GameLogic game thread)

    public static void tick() {
        try {
            long now = System.currentTimeMillis();
            if (now >= nextFileCheck) {
                nextFileCheck = now + 10000;
                readConfig();
            }
            if (now < nextScan) return;
            nextScan = now + 1000;
            Map<Integer, beo> on = DfAuction.bodies();
            for (Iterator<Integer> it = seenAt.keySet().iterator(); it.hasNext();) {
                Integer m = it.next();
                if (!on.containsKey(m)) {
                    it.remove();
                    accs.remove(m);   // reloaded from the file at the next login (the file is always written before a save)
                }
            }
            for (Map.Entry<Integer, beo> e : on.entrySet()) {
                Integer m = e.getKey();
                Long at = seenAt.get(m);
                if (at == null) {
                    seenAt.put(m, Long.valueOf(now));
                    continue;
                }
                if (at.longValue() > 0 && now - at.longValue() > 2000 && DfAuction.bank(e.getValue()) != null) {
                    seenAt.put(m, Long.valueOf(-1));   // once per session, before the player can change anything
                    Acc a = acc(m.intValue());
                    if (!a.inFlight) {
                        long undone = a.txns.isEmpty() ? Long.MAX_VALUE : resolveTxns(a, DfAuction.bank(e.getValue()), "at login");
                        if (a.pendTab > 0) resolvePurchase(a, e.getValue(), "at login", undone);
                    }
                    a.checked = true;
                }
            }
            retrySaves(now, on);
        } catch (Throwable t) {
            log("tick: " + t);
        }
    }

    // ------------------------------------------------------------------ config

    static File dir() {
        File d = new File(DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static void readConfig() {
        File f = new File(dir(), "bank.properties");
        long st = f.exists() ? f.lastModified() : 0;
        if (st == fileStamp) return;
        fileStamp = st;
        Properties p = new Properties();
        if (st != 0) {
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
            } catch (IOException e) {
                log("config " + f + ": " + e);
            }
        }
        enabled = !"false".equalsIgnoreCase(p.getProperty("enabled", "true").trim());
        vendorPay = !"false".equalsIgnoreCase(p.getProperty("vendorPayFromBank", "true").trim());
        maxTabs = Math.max(1, Math.min(10, pi(p, "maxTabs", 10)));
        startTabs = Math.max(1, Math.min(maxTabs, pi(p, "startTabs", 2)));
        perTab = Math.max(10, Math.min(1000, pi(p, "entriesPerTab", 1000)));   // the live inventory must hold a tab with room to spare
        long[] def = {0, 0, 0, 5000, 10000, 20000, 35000, 60000, 100000, 150000, 250000};
        long[] np = new long[11];
        for (int t = 1; t <= 10; t++) {
            String v = p.getProperty("tabPrice." + t);
            try {
                np[t] = v == null ? def[t] : Math.max(0, Long.parseLong(v.trim()));
            } catch (NumberFormatException e) {
                np[t] = def[t];
            }
        }
        prices = np;
        log("config: enabled=" + enabled + " startTabs=" + startTabs + " maxTabs=" + maxTabs + " entriesPerTab=" + perTab + " vendorPayFromBank=" + vendorPay);
    }

    static int pi(Properties p, String k, int def) {
        try {
            return Integer.parseInt(p.getProperty(k, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    static long price(int tab) {
        return tab >= 1 && tab < prices.length ? prices[tab] : -1;
    }

    // ------------------------------------------------------------------ per character file

    static File file(int m) {
        File d = new File(dir(), "chars");
        if (!d.exists()) d.mkdirs();
        return new File(d, m + ".txt");
    }

    static String esc(String s) {
        return s == null ? "" : s.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
    }

    static Acc acc(int m) {
        Acc a = accs.get(Integer.valueOf(m));
        if (a != null) return a;
        a = new Acc();
        a.m = m;
        a.tabs = startTabs;
        File f = file(m);
        if (f.exists()) {
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
                try {
                    for (String l = r.readLine(); l != null; l = r.readLine()) {
                        int eq = l.indexOf('=');
                        if (eq <= 0) continue;
                        String k = l.substring(0, eq).trim(), v = l.substring(eq + 1);
                        String[] x = v.split("\\|", -1);
                        if (k.equals("tabs")) a.tabs = Math.max(1, Integer.parseInt(v.trim()));
                        else if (k.equals("view")) a.view = Math.max(1, Integer.parseInt(v.trim()));
                        else if (k.equals("next")) a.nextId = Long.parseLong(v.trim());
                        else if (k.equals("migrated")) a.migrated = true;
                        else if (k.equals("pend") && v.trim().length() > 0) {
                            String[] p = v.trim().split(",");
                            a.pendTab = Integer.parseInt(p[0]);
                            a.pendBefore = Long.parseLong(p[1]);
                            a.pendPrice = Long.parseLong(p[2]);
                            a.pendSeq = p.length > 3 ? Long.parseLong(p[3]) : 0;
                        } else if (k.equals("s")) {
                            Stash s = stashOf(x, 0);
                            a.stash.put(Long.valueOf(s.id), s);
                        } else if (k.equals("x")) {
                            Txn t = new Txn();
                            t.id = Long.parseLong(x[0]);
                            t.prevView = Integer.parseInt(x[1]);
                            t.newView = Integer.parseInt(x[2]);
                            a.txns.add(t);
                        } else if (k.equals("xo") && !a.txns.isEmpty()) {
                            a.txns.get(a.txns.size() - 1).out.add(new long[]{Long.parseLong(x[0]), Long.parseLong(x[1]), Long.parseLong(x[2])});
                        } else if (k.equals("xi") && !a.txns.isEmpty()) {
                            Txn t = a.txns.get(a.txns.size() - 1);
                            t.inRes.add(Integer.valueOf(Integer.parseInt(x[0])));   // new pid
                            t.in.add(stashOf(x, 1));
                        } else if (k.startsWith("p.")) a.oldPid.put(Integer.valueOf(Integer.parseInt(k.substring(2))), Integer.valueOf(Integer.parseInt(v.trim())));
                    }
                } finally {
                    r.close();
                }
            } catch (Throwable e) {
                log("chars/" + m + ".txt unreadable (" + e + "): kept as it is; tabs " + a.tabs);
            }
        }
        if (a.tabs < startTabs) a.tabs = startTabs;
        for (Stash s : a.stash.values()) if (s.tab > a.tabs) a.tabs = Math.min(10, s.tab);   // never fewer tabs than hold items
        if (a.view > a.tabs) a.view = 1;
        accs.put(Integer.valueOf(m), a);
        return a;
    }

    /** "s=id|tab|res|entries|qty|name|names|b64" (xi lines: newPid| then the same) */
    static Stash stashOf(String[] x, int o) {
        Stash s = new Stash();
        s.id = Long.parseLong(x[o]);
        s.tab = Integer.parseInt(x[o + 1]);
        s.res = Integer.parseInt(x[o + 2]);
        s.entries = Integer.parseInt(x[o + 3]);
        s.qty = Integer.parseInt(x[o + 4]);
        s.name = x[o + 5];
        s.names = x[o + 6];
        s.b64 = x[o + 7];
        return s;
    }

    static String line(Stash s) {
        return s.id + "|" + s.tab + "|" + s.res + "|" + s.entries + "|" + s.qty + "|" + esc(s.name) + "|" + esc(s.names) + "|" + s.b64;
    }

    static void write(Acc a) throws IOException {
        File f = file(a.m);
        File tmp = new File(f.getParentFile(), a.m + ".txt.tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            Writer w = new OutputStreamWriter(out, "UTF-8");
            w.write("tabs=" + a.tabs + "\nview=" + a.view + "\nnext=" + a.nextId + "\n");
            if (a.migrated) w.write("migrated=1\n");
            if (a.pendTab > 0) w.write("pend=" + a.pendTab + "," + a.pendBefore + "," + a.pendPrice + "," + a.pendSeq + "\n");
            for (Stash s : a.stash.values()) w.write("s=" + line(s) + "\n");
            for (Txn t : a.txns) {
                w.write("x=" + t.id + "|" + t.prevView + "|" + t.newView + "\n");
                for (long[] o : t.out) w.write("xo=" + o[0] + "|" + o[1] + "|" + o[2] + "\n");
                for (int i = 0; i < t.in.size(); i++) w.write("xi=" + t.inRes.get(i) + "|" + line(t.in.get(i)) + "\n");
            }
            if (!a.migrated) for (Map.Entry<Integer, Integer> e : a.oldPid.entrySet()) w.write("p." + e.getKey() + "=" + e.getValue() + "\n");
            w.flush();
            dfhost.dbgate.AtomicFiles.sync(out);
        } finally {
            out.close();
        }
        dfhost.dbgate.AtomicFiles.replace(tmp, f);
    }

    static void writeQuiet(Acc a) {
        try {
            write(a);
        } catch (IOException e) {
            log("chars/" + a.m + ".txt: " + e);
        }
    }

    // ------------------------------------------------------------------ the live bank

    static final class Top {
        buk b;
        aji node;
        String guid;
        int pid, entries, cat;
        long value;
        String name;
    }

    static String guid(SFGUID g) {
        return g.getObjectSpaceGUID() + "." + g.getObjectGUID();
    }

    static int count(aji n) {
        int c = 1;
        if (n.xB()) for (Object o : n.xz()) c += count((aji) o);
        return c;
    }

    static List<Top> tops(gxu bank) {
        List<Top> r = new ArrayList<Top>();
        aji root = bank.ccW().api();
        if (root == null || !root.xB()) return r;
        for (Object o : root.xz()) {
            aji n = (aji) o;
            if (!(n.xA() instanceof buk)) continue;
            Top t = new Top();
            t.b = (buk) n.xA();
            t.node = n;
            t.guid = guid(t.b.getGUID());
            t.pid = t.b.WQ() & Integer.MAX_VALUE;
            t.entries = count(n);
            t.name = DfAuction.name(t.b.br());
            r.add(t);
        }
        return r;
    }

    static int liveEntries(gxu bank) {
        return bank.ccW().aoX().size();
    }

    static int[] counts(Acc a, gxu bank) {
        int[] c = new int[11];
        for (Stash s : a.stash.values()) if (s.tab >= 1 && s.tab <= 10) c[s.tab] += s.entries;
        if (bank != null) c[a.view] += liveEntries(bank);
        return c;
    }

    static boolean isGold(buk b) {
        return b.br() == DfAuction.gold();
    }

    /** an item (and everything in it) is free to leave: not locked */
    static boolean free(gxu bank, aji n) {
        if (!(n.xA() instanceof buk) || !bank.ccX().ix(((buk) n.xA()).getGUID())) return false;
        if (n.xB()) for (Object o : n.xz()) if (!free(bank, (aji) o)) return false;
        return true;
    }

    // ------------------------------------------------------------------ item records (the game's persistence format)

    static lwx record(buk b, aji n) {
        lwx x = new lwx();
        x.Mb = b.getGUID();
        x.cRt = b.WS();
        x.ka = b.WQ();
        x.jW = b.eo();
        x.lzY = b.getResourceName();
        x.cRu = true;
        if (b.zu()) x.jZ = new dsy[0];
        else {
            kof o = jej.gcl.br(b.getGUID());
            x.jZ = o == null ? new dsy[0] : gjv.w(o);
        }
        if (n != null && n.xB()) {
            List<lwx> kids = new ArrayList<lwx>();
            for (Object o : n.xz()) {
                aji c = (aji) o;
                if (c.xA() instanceof buk) {
                    kids.add(record((buk) c.xA(), c));   // no back pointer (lzZ): the codec would see a cycle
                }
            }
            x.lAa = kids.toArray(new lwx[kids.size()]);
        }
        return x;
    }

    static String names(lwx x) {
        StringBuilder b = new StringBuilder();
        if (x.lAa != null) for (lwx k : x.lAa) {
            if (b.length() > 300) break;
            b.append(b.length() > 0 ? ";" : "").append(stripR(k.lzY)).append(k.lAa != null ? ";" + names(k) : "");
        }
        return b.toString();
    }

    static String stripR(String n) {
        return n == null ? "?" : n.startsWith("r_") ? n.substring(2) : n;
    }

    static int countRec(lwx x) {
        int c = 1;
        if (x.lAa != null) for (lwx k : x.lAa) c += countRec(k);
        return c;
    }

    static String b64(lwx x) throws Exception {
        lwx p = x.lzZ;
        x.lzZ = null;   // no back pointer at the top of a stored tree
        try {
            return javax.xml.bind.DatatypeConverter.printBase64Binary(DfAuction.codec().encodeNested(x));
        } finally {
            x.lzZ = p;
        }
    }

    static Stash stashFrom(Acc a, Top t, int tab) throws Exception {
        lwx x = record(t.b, t.node);
        Stash s = new Stash();
        s.id = a.nextId++;
        s.tab = tab;
        s.res = t.b.br();
        s.entries = t.entries;
        s.qty = t.b.eo();
        s.name = t.name;
        s.names = names(x);
        s.b64 = b64(x);
        return s;
    }

    /** the item tree of a record, created live in the bank (gjv's load path + the live add); children inside their container */
    static buk place(lwx x, gxu inv, aji parent) throws Exception {
        guv md = (guv) inv.getMessageDelegator();
        buk b = new buk();
        b.jq(x.cRt);
        b.aa(x.jW);
        b.S(hsj.bvJ().getType(x.lzY));
        b.dG(true);
        b.jo(0);   // a fresh persistent id in this inventory (gxu.z)
        b.setGUID(md.DT());
        cex def = (cex) hsj.bvJ().pi(b.br());
        if (def == null) throw new IllegalStateException("unknown item type " + x.lzY);
        b.a(def.zr());
        gcu obj = DfAuction.factory().E(b.br(), true);
        if (obj == null) throw new IllegalStateException("cannot create " + x.lzY);
        obj.setGUID(b.getGUID());
        if (!lft.Kg(def.getType()) && x.jZ != null && x.jZ.length > 0) {
            Map map = obj.aup().getAttributeMap();
            for (dsy at : x.jZ) {
                dsy have = (dsy) map.get(Integer.valueOf(at.getType()));
                if (have == null) {
                    at.a(null);
                    obj.aup().d(at);
                } else have.setValue(at.getValue());
            }
        }
        if (b.eo() > 1) {
            obj.aa(b.eo());
            obj.bbh();
        }
        md.a(obj);
        boolean ok = parent == null ? inv.x(b) : inv.a(b, parent, false);
        if (!ok) throw new IllegalStateException("the bank refused " + x.lzY);
        if (x.lAa != null && x.lAa.length > 0) {
            aji node = inv.ccW().fp(b.getGUID());
            for (lwx k : x.lAa) place(k, inv, node);
        }
        return b;
    }

    /** removes an item tree from the bank, contents first */
    static void removeTree(gxu inv, aji n) {
        if (n.xB()) for (Object o : new ArrayList(n.xz())) removeTree(inv, (aji) o);
        if (n.xA() instanceof buk) inv.it(((buk) n.xA()).getGUID());
    }

    static buk findPid(gxu bank, int pid, int res) {
        for (Object o : bank.ccW().aoX().values()) {
            Object x = ((aji) o).xA();
            if (x instanceof buk && (((buk) x).WQ() & Integer.MAX_VALUE) == pid && ((buk) x).br() == res) return (buk) x;
        }
        return null;
    }

    // ------------------------------------------------------------------ swaps (crash safe, see the header)

    /**
     * One swap: the live items {@code leave} go to the stash with the tabs given ({@code toTab}), the stash entries {@code arrive}
     * come into the live bank, the view becomes {@code newView}; retags of other stash entries are applied with it. Returns null or
     * the reason nothing was done. Several swaps may wait for their save replies at once (a.txns, oldest first).
     */
    static String swap(beo body, Acc a, gxu bank, List<Top> leave, List<Integer> toTab, List<Stash> arrive, int newView, Map<Long, Integer> retag) {
        if (a.txns.size() >= 8) return "your last bank changes are still being saved - try again in a moment";
        try {
            if (DfAuction.busy(a.m)) return "the Auction House is still saving your last change - try again in a moment";   // its gold indicator
        } catch (Throwable e) {
            // no auction house
        }
        // (a) serialize what leaves
        List<Stash> outRecs = new ArrayList<Stash>();
        try {
            for (int i = 0; i < leave.size(); i++) outRecs.add(stashFrom(a, leave.get(i), toTab.get(i).intValue()));
        } catch (Throwable e) {
            return "the items could not be stored (" + e + ")";
        }
        // decode what arrives before anything changes
        List<lwx> inRecs = new ArrayList<lwx>();
        try {
            for (Stash s : arrive) {
                Object o = DfAuction.codec().decodeNested(javax.xml.bind.DatatypeConverter.parseBase64Binary(s.b64));
                if (!(o instanceof lwx)) throw new IllegalStateException("not an item record");
                inRecs.add((lwx) o);
            }
        } catch (Throwable e) {
            return "a stored item could not be read (" + e + ")";
        }
        // (b) in memory: leave, then arrive
        Txn t = new Txn();
        t.id = a.nextId++;
        t.prevView = a.view;
        t.newView = newView;
        for (int i = 0; i < leave.size(); i++) {
            Top x = leave.get(i);
            int pid = x.pid, res = x.b.br();
            removeTree(bank, x.node);
            t.out.add(new long[]{outRecs.get(i).id, pid, res});
        }
        List<Stash> arrived = new ArrayList<Stash>();
        for (int i = 0; i < arrive.size(); i++) {
            Stash s = arrive.get(i);
            Set<String> pre = new HashSet<String>();
            for (Top x : tops(bank)) pre.add(x.guid);
            try {
                buk b = place(inRecs.get(i), bank, null);
                t.in.add(s);
                t.inRes.add(Integer.valueOf(b.WQ() & Integer.MAX_VALUE));
                arrived.add(s);
            } catch (Throwable e) {
                // a partly created tree is taken out again; the record stays in the stash
                log("swap M=" + a.m + ": " + s.name + " could not be created (" + e + ") - it stays in tab " + s.tab);
                try {
                    for (Top x : tops(bank)) if (!pre.contains(x.guid)) removeTree(bank, x.node);
                } catch (Throwable e2) {
                    // nothing more
                }
            }
        }
        // (c) the new stash and the pending record in one atomic file write
        for (Stash s : arrived) a.stash.remove(Long.valueOf(s.id));
        for (Stash s : outRecs) a.stash.put(Long.valueOf(s.id), s);
        if (retag != null) for (Map.Entry<Long, Integer> e : retag.entrySet()) {
            Stash s = a.stash.get(e.getKey());
            if (s != null) s.tab = e.getValue().intValue();
        }
        a.view = newView;
        a.txns.add(t);
        try {
            write(a);
        } catch (IOException e) {
            log("SWAP M=" + a.m + ": the file could not be written (" + e + ") - resolved from the database at the next login");
        }
        swaps++;
        save(body, a);   // (d); (e) = onAck
        return null;
    }

    /**
     * A crash after (c): every game save stores the whole character, so the database holds the state after some pending swap k
     * (all earlier ones included). Each swap is judged from what the database loaded (a leaving item still there = not saved; an
     * arriving item there = saved; an absent one counts only when no other pending swap explains it); the swaps after the last saved
     * one are undone newest first: their leaving items' stored copies are dropped (the database still has those items live), their
     * arriving records go back to their tabs. Returns the id of the oldest undone swap (Long.MAX_VALUE: none undone).
     */
    static long resolveTxns(Acc a, gxu bank, String how) {
        if (a.txns.isEmpty() || bank == null) return Long.MAX_VALUE;
        Set<String> arrivedAny = new HashSet<String>();
        for (Txn t : a.txns) for (int i = 0; i < t.in.size(); i++) arrivedAny.add(t.inRes.get(i) + ":" + t.in.get(i).res);
        int k = -1;
        for (int i = 0; i < a.txns.size(); i++) if (saved(a, i, bank, arrivedAny) == 1) k = i;
        long oldestUndone = Long.MAX_VALUE;
        int dropped = 0, back = 0, undone = 0;
        for (int i = a.txns.size() - 1; i > k; i--) {
            Txn t = a.txns.get(i);
            for (long[] o : t.out) if (a.stash.remove(Long.valueOf(o[0])) != null) dropped++;
            for (Stash s : t.in) {
                a.stash.put(Long.valueOf(s.id), s);
                back++;
            }
            a.view = t.prevView;
            oldestUndone = t.id;
            undone++;
        }
        recovered++;
        audit("RESOLVED " + a.txns.size() + " pending swap(s) for M=" + a.m + " " + how + ": " + (k + 1) + " reached the database, " + undone + " undone ("
                + dropped + " stored copies of items still in the bank dropped, " + back + " arriving item(s) back in their tabs); view tab " + a.view);
        a.txns.clear();
        writeQuiet(a);
        return oldestUndone;
    }

    /** 1 = this swap reached the database, 0 = it did not, -1 = no evidence */
    static int saved(Acc a, int idx, gxu bank, Set<String> arrivedAny) {
        Txn t = a.txns.get(idx);
        Set<String> leavingLater = new HashSet<String>();
        for (int j = idx + 1; j < a.txns.size(); j++) for (long[] o : a.txns.get(j).out) leavingLater.add(o[1] + ":" + o[2]);
        for (long[] o : t.out) if (findPid(bank, (int) o[1], (int) o[2]) != null) return 0;
        for (int i = 0; i < t.in.size(); i++) if (findPid(bank, t.inRes.get(i).intValue(), t.in.get(i).res) != null) return 1;
        for (long[] o : t.out) if (!arrivedAny.contains(o[1] + ":" + o[2])) return 1;   // an item that was in the bank is gone
        for (int i = 0; i < t.in.size(); i++) if (!leavingLater.contains(t.inRes.get(i) + ":" + t.in.get(i).res)) return 0;
        return -1;
    }

    // ------------------------------------------------------------------ gold across tabs

    /** the gold of the stored tabs (top-level gold stacks of each tab) */
    static long storedGold(Acc a) {
        long g = 0;
        for (Stash s : a.stash.values()) if (s.res == DfAuction.gold() && s.entries == 1) g += s.qty;
        return g;
    }

    /** gold per tab (index = tab): the live bank's top-level gold for the shown tab, the stored stacks for the others */
    static long[] goldPerTab(Acc a, gxu bank) {
        long[] g = new long[11];
        for (Stash s : a.stash.values()) if (s.res == DfAuction.gold() && s.entries == 1 && s.tab >= 1 && s.tab <= 10) g[s.tab] += s.qty;
        if (bank != null) g[a.view] += bank.ccY().sN(DfAuction.gold());
        return g;
    }

    /** all the gold of the bank, every tab (API: what a payment "from the bank" may use) */
    public static long goldTotal(beo body) {
        gxu bank = DfAuction.bank(body);
        if (bank == null) return 0;
        return bank.ccY().sN(DfAuction.gold()) + storedGold(acc(body.getGUID().getObjectSpaceGUID()));
    }

    /**
     * API: makes at least {@code amount} gold live in the bank (the shown tab) for a payment "from the bank": the shown tab first,
     * then stored tabs in order (1, 2, ...), moved by one crash-safe swap (a stored stack is split when only part of it is needed).
     * True = the live bank holds the amount now. With {@code settled}, also false while a swap still waits for its save (callers
     * with their own crash indicator - the auction house, tab purchases - try again a moment later: the live gold then counts).
     */
    public static boolean ensureLiveGold(beo body, long amount, boolean settled) {
        gxu bank = DfAuction.bank(body);
        if (bank == null) return false;
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        long live = bank.ccY().sN(DfAuction.gold());
        if (live >= amount) return !settled || (a.txns.isEmpty() && !a.inFlight);
        if (!a.checked) return false;
        long need = amount - live;
        if (storedGold(a) < need) return false;
        List<Stash> arrive = new ArrayList<Stash>();
        try {
            for (int tab = 1; tab <= a.tabs && need > 0; tab++) {
                for (Stash s : new ArrayList<Stash>(a.stash.values())) {
                    if (need <= 0) break;
                    if (s.tab != tab || s.res != DfAuction.gold() || s.entries != 1 || s.qty <= 0) continue;
                    if (s.qty <= need) {
                        arrive.add(s);
                        need -= s.qty;
                    } else {   // split: the rest stays in its tab, the part needed comes over
                        lwx x = (lwx) DfAuction.codec().decodeNested(javax.xml.bind.DatatypeConverter.parseBase64Binary(s.b64));
                        Stash part = new Stash();
                        part.id = a.nextId++;
                        part.tab = s.tab;
                        part.res = s.res;
                        part.entries = 1;
                        part.qty = (int) need;
                        part.name = s.name;
                        part.names = "";
                        x.jW = (int) need;
                        part.b64 = b64(x);
                        x.jW = s.qty - (int) need;
                        s.b64 = b64(x);
                        s.qty = x.jW;
                        a.stash.put(Long.valueOf(part.id), part);
                        arrive.add(part);
                        need = 0;
                    }
                }
            }
        } catch (Throwable e) {
            log("gold from the other tabs for M=" + a.m + ": " + e);
            return false;
        }
        String why = swap(body, a, bank, new ArrayList<Top>(), new ArrayList<Integer>(), arrive, a.view, null);
        if (why != null) {
            writeQuiet(a);   // a split above is kept (same gold, two stacks)
            log("gold from the other tabs for M=" + a.m + ": " + why);
            return false;
        }
        audit("GOLD M=" + a.m + ": " + (amount - live) + " gold brought from other tabs into tab " + a.view + " for a payment of " + amount);
        return !settled && bank.ccY().sN(DfAuction.gold()) >= amount;
    }

    // ------------------------------------------------------------------ migration of an old-size bank

    /** first sync of a bank that holds more than one tab's places, or tab numbers of the first tab version */
    static String migrate(beo body, Acc a, gxu bank) {
        List<Top> tops = tops(bank);
        int used = liveEntries(bank);
        boolean oldTabs = !a.migrated && !a.oldPid.isEmpty();
        if (!oldTabs && used <= perTab) {
            if (!a.migrated) {
                a.migrated = true;
                a.oldPid.clear();
                writeQuiet(a);
            }
            return null;
        }
        int[] c = counts(a, null);
        c[a.view] = used;
        List<Top> leave = new ArrayList<Top>();
        List<Integer> to = new ArrayList<Integer>();
        // tab numbers of the first version first
        for (Top t : tops) {
            Integer old = a.oldPid.get(Integer.valueOf(t.pid));
            if (old == null || old.intValue() == a.view || old.intValue() < 1 || !free(bank, t.node)) continue;
            int tab = Math.min(a.tabs, old.intValue());
            if (tab == a.view) continue;
            leave.add(t);
            to.add(Integer.valueOf(tab));
            c[a.view] -= t.entries;
            c[tab] += t.entries;
        }
        // then the overflow of an old full bank: from the end of the list into the next tabs with room
        for (int i = tops.size() - 1; i >= 0 && c[a.view] > perTab; i--) {
            Top t = tops.get(i);
            if (leave.contains(t) || isGold(t.b) || !free(bank, t.node)) continue;   // the gold stays where the game bank has it
            int tab = -1;
            for (int k = 1; k <= a.tabs; k++) if (k != a.view && c[k] + t.entries <= perTab) {
                tab = k;
                break;
            }
            if (tab < 0) for (int k = 1; k <= a.tabs; k++) if (k != a.view && (tab < 0 || c[k] < c[tab])) tab = k;   // over size: never lost
            if (tab < 0) break;
            leave.add(t);
            to.add(Integer.valueOf(tab));
            c[a.view] -= t.entries;
            c[tab] += t.entries;
        }
        a.migrated = true;
        a.oldPid.clear();
        if (leave.isEmpty()) {
            writeQuiet(a);
            return null;
        }
        migrations++;
        audit("MIGRATE M=" + a.m + ": " + used + " entries in the old bank; " + leave.size() + " item(s) to other tabs, view tab " + a.view + " keeps " + c[a.view]);
        return swap(body, a, bank, leave, to, new ArrayList<Stash>(), a.view, null);
    }

    // ------------------------------------------------------------------ the deposit check (le override, 7988 at the bank inventory)

    /** null = allow; else the reason. count = entries the item brings (the item and its contents). */
    public static String refuseDeposit(gxu inv, int count) {
        try {
            if (!enabled || inv == null) return null;
            for (beo body : DfSkillExt.onlineBodies()) {
                if (DfAuction.bank(body) != inv) continue;
                Acc a = acc(body.getGUID().getObjectSpaceGUID());
                int used = liveEntries(inv);
                if (used + Math.max(1, count) <= perTab) return null;
                refusedDeposits++;
                int[] c = counts(a, inv);
                int room = -1;
                for (int k = 1; k <= a.tabs; k++) if (k != a.view && c[k] + Math.max(1, count) <= perTab) {
                    room = k;
                    break;
                }
                String why = "Tab " + a.view + " is full (" + used + " of " + perTab + " places)."
                        + (room > 0 ? " Tab " + room + " has room." : a.tabs < maxTabs && price(a.tabs + 1) > 0 ? " Buy another tab with the + (" + fmt(price(a.tabs + 1)) + " gold)." : "");
                jis pso = DfAuction.pso(body);
                if (pso != null) {
                    DfChatCommands.say(pso, why, true);
                    machine(pso, "no " + why);
                }
                return why;
            }
        } catch (Throwable t) {
            log("deposit check: " + t);
        }
        return null;
    }

    // ------------------------------------------------------------------ commands

    static void command(DfChatCommands.Ctx c) throws Exception {
        jis pso = c.pso;
        beo body = DfChatCommands.body(pso);
        if (body == null) return;
        gxu bank = DfAuction.bank(body);
        String sub = c.args.length > 0 ? c.args[0].toLowerCase() : "sync";
        if (!enabled) {
            reply(pso, false, "Bank tabs are switched off on this server.");
            return;
        }
        if (bank == null) {
            reply(pso, false, "Your bank is not available right now.");
            return;
        }
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        long now = System.currentTimeMillis();
        if (!sub.equals("sync") && !sub.equals("find") && now - a.lastReq < 250) {
            reply(pso, false, "Slow down a little.");
            return;
        }
        a.lastReq = now;
        if (!a.checked) {
            reply(pso, false, "Your bank is still loading. Try again in a moment.");
            return;
        }
        boolean changes = !sub.equals("sync") && !sub.equals("find");
        if (!a.txns.isEmpty() && changes && !a.inFlight) save(body, a);   // no reply came: ask for the save again (the records stay until stored)
        if (sub.equals("sync")) {
            if (!a.migrated && a.txns.isEmpty()) {
                String why = migrate(body, a, bank);
                if (why != null) reply(pso, false, "Your bank could not be split into tabs: " + why);
            }
            sync(pso, a, bank);
        } else if (sub.equals("view")) {
            int to = c.args.length > 1 ? ip(c.args[1], -1) : -1;
            view(body, pso, a, bank, to);
        } else if (sub.equals("move")) {
            move(c, body, pso, a, bank);
        } else if (sub.equals("buy")) {
            buy(c, pso, body, a, bank);
        } else if (sub.equals("sort")) {
            sortTab(pso, a, bank);
        } else if (sub.equals("sortall")) {
            sortAll(body, pso, a, bank);
        } else if (sub.equals("find")) {
            find(pso, a, bank, c.rest(1));
        } else {
            reply(pso, false, "Unknown bank request: " + sub);
        }
    }

    static int ip(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable e) {
            return def;
        }
    }

    /** "[bank] s tabs|max|perTab|nextPrice|bankGold|view|count,count,...|busy" */
    static void sync(jis pso, Acc a, gxu bank) {
        int[] c = counts(a, bank);
        StringBuilder cs = new StringBuilder();
        for (int t = 1; t <= a.tabs; t++) cs.append(t > 1 ? "," : "").append(c[t]);
        long next = a.tabs < maxTabs ? price(a.tabs + 1) : -1;
        long gold = bank == null ? 0 : bank.ccY().sN(DfAuction.gold());
        long[] g = goldPerTab(a, bank);
        StringBuilder gs = new StringBuilder();
        long all = 0;
        for (int t = 1; t <= a.tabs; t++) {
            gs.append(t > 1 ? "," : "").append(g[t]);
            all += g[t];
        }
        // bankGold (field 5) = every tab's gold; field 9 = gold per tab
        machine(pso, "s " + a.tabs + "|" + maxTabs + "|" + perTab + "|" + next + "|" + all + "|" + a.view + "|" + cs + "|" + (a.pendTab > 0 || !a.txns.isEmpty() ? 1 : 0) + "|" + gs);
    }

    static void view(beo body, jis pso, Acc a, gxu bank, int to) {
        if (to < 1 || to > a.tabs) {
            reply(pso, false, "You have no tab " + to + ".");
            return;
        }
        if (to == a.view) {
            sync(pso, a, bank);
            return;
        }
        List<Top> leave = new ArrayList<Top>();
        List<Integer> tabs = new ArrayList<Integer>();
        int busy = 0;
        for (Top t : tops(bank)) {
            if (!free(bank, t.node)) {
                busy++;
                continue;
            }
            leave.add(t);
            tabs.add(Integer.valueOf(a.view));
        }
        List<Stash> arrive = new ArrayList<Stash>();
        for (Stash s : a.stash.values()) if (s.tab == to) arrive.add(s);
        String why = swap(body, a, bank, leave, tabs, arrive, to, null);
        if (why != null) reply(pso, false, "The tab could not be opened: " + why);
        else if (busy > 0) reply(pso, false, busy + " item(s) were busy (a move in progress) and stay on the shown tab.");
        sync(pso, a, bank);
        if (why == null) {   // the arriving items are new widgets: the client lays the tab out tidily in sort order
            List<Top> shown = tops(bank);
            describe(shown);
            Collections.sort(shown, ORDER);
            order(pso, a.view, shown);
        }
    }

    /** !bank move <tab> <guid>[,<guid>...]: shown items to another tab (a swap), within the room of that tab */
    static void move(DfChatCommands.Ctx c, beo body, jis pso, Acc a, gxu bank) {
        int to = c.args.length > 1 ? ip(c.args[1], -1) : -1;
        if (to < 1 || to > a.tabs) {
            reply(pso, false, "You have no tab " + (c.args.length > 1 ? c.args[1] : "?") + ".");
            return;
        }
        if (to == a.view || c.args.length < 3) return;
        Set<String> want = new HashSet<String>();
        for (int i = 2; i < c.args.length; i++) for (String g : c.args[i].split(",")) want.add(g.trim());
        int[] cnt = counts(a, bank);
        List<Top> leave = new ArrayList<Top>();
        List<Integer> tabs = new ArrayList<Integer>();
        int full = 0;
        for (Top t : tops(bank)) {
            if (!want.contains(t.guid)) continue;
            if (!free(bank, t.node)) continue;
            if (cnt[to] + t.entries > perTab) {
                full++;
                continue;
            }
            cnt[to] += t.entries;
            leave.add(t);
            tabs.add(Integer.valueOf(to));
        }
        if (!leave.isEmpty()) {
            String why = swap(body, a, bank, leave, tabs, new ArrayList<Stash>(), a.view, null);
            if (why != null) reply(pso, false, "Not moved: " + why);
            else reply(pso, true, "Moved " + leave.size() + " item" + (leave.size() == 1 ? "" : "s") + " to tab " + to + ".");
        } else if (full == 0) reply(pso, false, "That item is not in this tab (or it is busy).");
        if (full > 0) reply(pso, false, "Tab " + to + " is full (" + perTab + " places).");
        sync(pso, a, bank);
    }

    // ------------------------------------------------------------------ buying a tab

    static void buy(DfChatCommands.Ctx c, jis pso, beo body, Acc a, gxu bank) {
        int tab = a.tabs + 1;
        long p = price(tab);
        String why = null;
        if (a.tabs >= maxTabs) why = "You have the most tabs there are (" + maxTabs + ").";
        else if (a.pendTab > 0) why = "Your last tab purchase is still being saved. Try again in a few seconds.";
        else if (c.args.length > 1 && ip(c.args[1], -1) != p) why = "The price of tab " + tab + " is " + fmt(p) + " gold now. Check it and try again.";
        else if (goldTotal(body) < p) why = "Tab " + tab + " costs " + fmt(p) + " gold and your bank holds " + fmt(goldTotal(body)) + ".";
        else if (!ensureLiveGold(body, p, true)) why = "Gold is being moved from your other bank tabs - press + again in a moment.";
        if (why != null) {
            reply(pso, false, why);
            sync(pso, a, bank);
            return;
        }
        long before = DfAuction.bankGold(body);
        a.pendTab = tab;
        a.pendBefore = before;
        a.pendPrice = p;
        a.pendSeq = a.nextId++;
        a.tabs = tab;
        try {
            write(a);   // (1) the intent, fsynced, before any gold moves
        } catch (IOException e) {
            a.pendTab = 0;
            a.tabs = tab - 1;
            reply(pso, false, "The purchase could not be recorded (" + e.getMessage() + "). Nothing was paid.");
            return;
        }
        if (p > 0 && !bank.ccY().aU(DfAuction.gold(), (int) p)) {   // (2) the gold out of the bank
            a.pendTab = 0;
            a.tabs = tab - 1;
            writeQuiet(a);
            reply(pso, false, "The gold could not be taken from your bank. Nothing was bought.");
            return;
        }
        audit("BUY tab " + tab + " by " + DfAuction.who(body) + " (M=" + a.m + ") for " + p + " gold, bank " + before + " -> " + DfAuction.bankGold(body));
        bought++;
        save(body, a);
        reply(pso, true, "Bought tab " + tab + " for " + fmt(p) + " gold. Your bank now has " + tab + " tabs (" + (tab * perTab) + " places).");
        sync(pso, a, bank);
    }

    static void resolvePurchase(Acc a, beo body, String how, long oldestUndoneSwap) {
        long gold = DfAuction.bankGold(body);
        if (oldestUndoneSwap < a.pendSeq) gold = Long.MAX_VALUE;   // a swap before the purchase never reached the database: neither did the payment
        if (gold <= a.pendBefore - a.pendPrice) {
            audit("RESOLVED tab " + a.pendTab + " for M=" + a.m + " " + how + ": paid (bank " + gold + " <= " + (a.pendBefore - a.pendPrice) + ") - kept");
        } else {
            boolean holds = false;
            for (Stash s : a.stash.values()) if (s.tab >= a.pendTab) holds = true;
            if (holds || a.view >= a.pendTab) {
                audit("RESOLVED tab " + a.pendTab + " for M=" + a.m + " " + how + ": not paid in the database, but the tab already holds items - kept (nothing lost)");
            } else {
                audit("RESOLVED tab " + a.pendTab + " for M=" + a.m + " " + how + ": the save with the payment never reached the database (bank " + gold + ") - tab taken back, nothing was paid");
                a.tabs = Math.max(startTabs, a.pendTab - 1);
            }
        }
        a.pendTab = 0;
        writeQuiet(a);
    }

    /** the game's single-character save (7185 hib, as the logout save); its reply comes back through DfAuction's save-reply path */
    static void save(beo body, Acc a) {
        if (skipSave) {   // GM test: as if the server died before saving
            skipSave = false;
            a.inFlight = false;
            log("TEST: no save request for M=" + a.m);
            return;
        }
        int bu = nextBu++;
        boolean skip = skipAck;
        if (skip) {   // GM test: the reply carries an id nobody waits for, as if the server died after the save
            skipAck = false;
            bu = -bu;
            log("TEST: the save reply for M=" + a.m + " will be ignored");
        } else {
            saves.put(Integer.valueOf(bu), Integer.valueOf(a.m));
            saveSent.put(Integer.valueOf(bu), new long[]{System.currentTimeMillis(), 1});
            saveAcc.put(Integer.valueOf(bu), a);
            saveCover.put(Integer.valueOf(bu), Long.valueOf(a.nextId - 1));
        }
        a.inFlight = !skip;
        try {
            exv md = body.getMessageDelegator();
            hib h = (hib) md.a(7185, bvd.cXs, bvd.cEh);
            h.M = a.m;
            h.ibR = true;
            h.ibS = false;
            h.j(bu);
            md.d(h);
        } catch (Throwable e) {
            log("save request for M=" + a.m + " failed: " + e + " (resolved at the next login)");
            a.inFlight = false;
        }
    }

    /** DfAuction.onAck: a save reply that is not the auction's */
    public static boolean onAck(int bu, String error) {
        Integer m = saves.remove(Integer.valueOf(bu));
        long[] sent = saveSent.remove(Integer.valueOf(bu));
        Acc asked = saveAcc.remove(Integer.valueOf(bu));
        Long cover = saveCover.remove(Integer.valueOf(bu));
        long upTo = cover == null ? Long.MAX_VALUE : cover.longValue();
        if (m == null) return false;
        Acc a = accs.get(m);
        if (a == null) return true;
        if (asked != null && asked != a) {
            // [security 2026-11-01, SEC-02] the reply is for an earlier load of this character (relogged since): it proves nothing about
            // the current record; its pending purchase / swap stays and is resolved by the login check from the inventory
            log("save reply for M=" + m + " belongs to an earlier session - ignored (left to the login check)");
            return true;
        }
        a.inFlight = false;
        if (error != null) {
            log("save of M=" + m + " failed: " + error + " - resolved at the next login");
            return true;
        }
        boolean changed = false;
        if (a.pendTab > 0 && a.pendSeq <= upTo) {
            audit("SAVED tab " + a.pendTab + " for M=" + m + (sent != null ? " (" + (System.currentTimeMillis() - sent[0]) + " ms)" : ""));
            a.pendTab = 0;
            changed = true;
        }
        for (Iterator<Txn> it = a.txns.iterator(); it.hasNext();) if (it.next().id <= upTo) {
            it.remove();
            changed = true;
        }
        if (changed) writeQuiet(a);
        if (!a.txns.isEmpty() || (a.pendTab > 0)) {   // changed after this request: their own save is on its way (or is asked now)
            beo b = DfAuction.bodyOf(a.m);
            if (b != null && !a.inFlight) save(b, a);
        }
        return true;
    }

    static void retrySaves(long now, Map<Integer, beo> on) {
        if (saveSent.isEmpty()) return;
        List<Integer> again = new ArrayList<Integer>();
        for (Map.Entry<Integer, long[]> e : saveSent.entrySet()) if (now - e.getValue()[0] > 15000) again.add(e.getKey());
        for (Integer bu : again) {
            long[] s = saveSent.remove(bu);
            Integer m = saves.remove(bu);
            saveAcc.remove(bu);
            saveCover.remove(bu);
            Acc a = m == null ? null : accs.get(m);
            beo body = m == null ? null : on.get(m);
            if (a == null || body == null || s[1] >= 6) {
                if (a != null) a.inFlight = false;
                log("no save reply for M=" + m + ": resolved when the character is next loaded");
                continue;
            }
            int bu2 = nextBu;
            save(body, a);
            saveSent.put(Integer.valueOf(bu2), new long[]{now, s[1] + 1});
        }
    }

    // ------------------------------------------------------------------ search, sorting and stacking

    /** "[bank] f <tab>:<matches>,..." then "[bank] fr <tab>|<name>|<qty>|<res>" (at most 40), then "[bank] fe" */
    static void find(jis pso, Acc a, gxu bank, String q) {
        q = q.trim().toLowerCase();
        int[] n = new int[11];
        List<String> rows = new ArrayList<String>();
        if (q.length() > 0) {
            for (Object o : bank.ccW().aoX().values()) {
                Object x = ((aji) o).xA();
                if (!(x instanceof buk)) continue;
                String nm = DfAuction.name(((buk) x).br());
                if (nm.toLowerCase().indexOf(q) < 0) continue;
                n[a.view]++;
                if (rows.size() < 40) rows.add(a.view + "|" + esc(nm) + "|" + ((buk) x).eo() + "|" + ((buk) x).br());
            }
            for (Stash s : a.stash.values()) {
                boolean root = s.name.toLowerCase().indexOf(q) >= 0, inside = s.names.toLowerCase().indexOf(q) >= 0;
                if (!root && !inside) continue;
                n[s.tab]++;
                if (rows.size() < 40) rows.add(s.tab + "|" + esc(root ? s.name : s.name + " (inside)") + "|" + s.qty + "|" + s.res);
            }
        }
        StringBuilder b = new StringBuilder();
        for (int t = 1; t <= a.tabs; t++) b.append(t > 1 ? "," : "").append(t).append(':').append(n[t]);
        machine(pso, "f " + b);
        for (String r : rows) machine(pso, "fr " + r);
        machine(pso, "fe");
    }

    static final String[][] CATS = {
        {"Weapons", "r_Weapons"},
        {"Armor", "r_Apparel"},
        {"Materials", "r_Materials", "r_Skinning Items", "r_Fish", "r_Reagents"},
        {"Consumables", "r_Consumables"},
        {"Ammo", "r_Ammo"},
        {"Tools", "r_Tools"},
        {"Misc"}};
    static int[][] catTypes;

    static int category(int res) {
        try {
            dux t = hsj.bvJ();
            if (catTypes == null) {
                int[][] ct = new int[CATS.length][];
                for (int i = 0; i < CATS.length; i++) {
                    ct[i] = new int[CATS[i].length - 1];
                    for (int k = 1; k < CATS[i].length; k++) ct[i][k - 1] = t.getType(CATS[i][k]);
                }
                catTypes = ct;
            }
            for (int i = 0; i < catTypes.length; i++) {
                for (int k = 0; k < catTypes[i].length; k++) {
                    int c = catTypes[i][k];
                    if (c > 0 && (res == c || t.isDescendant(res, c))) return i;
                }
            }
        } catch (Throwable e) {
            // misc
        }
        return CATS.length - 1;
    }

    static long value(int res) {
        try {
            Object f = hsj.bvJ().pi(res);
            return f instanceof cex ? Math.round(((cex) f).acZ()) : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    static void describe(List<Top> tops) {
        for (Top t : tops) {
            t.cat = category(t.b.br());
            t.value = value(t.b.br());
        }
    }

    static final Comparator<Top> ORDER = new Comparator<Top>() {
        public int compare(Top x, Top y) {
            if (x.cat != y.cat) return x.cat - y.cat;
            int n = x.name.compareToIgnoreCase(y.name);
            if (n != 0) return n;
            if (x.value != y.value) return x.value > y.value ? -1 : 1;
            return y.b.eo() - x.b.eo();
        }
    };

    /** merges the partial stacks of each stackable type among the shown items (the game's own merge) */
    static int stack(gxu bank, List<Top> list) {
        Map<Integer, Top> keep = new HashMap<Integer, Top>();
        int n = 0;
        har locks = bank.ccX();
        for (Top t : new ArrayList<Top>(list)) {
            buk b = t.b;
            if (!b.zu() || b.eo() <= 0 || t.entries != 1 || !locks.ix(b.getGUID())) continue;
            Top into = keep.get(Integer.valueOf(b.br()));
            if (into == null || (long) into.b.eo() + b.eo() > Integer.MAX_VALUE - 1) {
                keep.put(Integer.valueOf(b.br()), t);
                continue;
            }
            long before = (long) into.b.eo() + b.eo();
            if (bank.a(b, into.b, true)) {
                if (into.b.eo() != before) log("WARNING merge of " + t.guid + " into " + into.guid + ": " + before + " expected, " + into.b.eo() + " now");
                list.remove(t);
                n++;
            }
        }
        merges += n;
        return n;
    }

    /** merges stored stacks of one stackable type in one tab (records without attributes: the quantities add up) */
    static int stackStash(Acc a) throws Exception {
        Map<String, Stash> keep = new HashMap<String, Stash>();
        List<Long> gone = new ArrayList<Long>();
        int n = 0;
        for (Stash s : a.stash.values()) {
            if (s.entries != 1) continue;
            cex def = (cex) hsj.bvJ().pi(s.res);
            if (def == null || !def.zu()) continue;
            String k = s.tab + ":" + s.res;
            Stash into = keep.get(k);
            if (into == null || (long) into.qty + s.qty > Integer.MAX_VALUE - 1) {
                keep.put(k, s);
                continue;
            }
            lwx x = (lwx) DfAuction.codec().decodeNested(javax.xml.bind.DatatypeConverter.parseBase64Binary(into.b64));
            x.jW = into.qty + s.qty;
            into.b64 = b64(x);
            into.qty = x.jW;
            gone.add(Long.valueOf(s.id));
            n++;
        }
        for (Long g : gone) a.stash.remove(g);
        merges += n;
        return n;
    }

    static void sortTab(jis pso, Acc a, gxu bank) {
        List<Top> in = tops(bank);
        int merged = stack(bank, in);
        in = tops(bank);
        describe(in);
        Collections.sort(in, ORDER);
        sorts++;
        sync(pso, a, bank);
        order(pso, a.view, in);
        reply(pso, true, "Sorted tab " + a.view + (merged > 0 ? ": " + merged + " partial stack" + (merged == 1 ? "" : "s") + " merged." : "."));
    }

    /** every tab: stacks merged, then each category on its own tab(s) when they fit, else in category order; one swap */
    static void sortAll(beo body, jis pso, Acc a, gxu bank) {
        int merged = stack(bank, tops(bank));
        try {
            merged += stackStash(a);
        } catch (Throwable e) {
            log("stack stored items M=" + a.m + ": " + e);
        }
        // every item of every tab: live (Top) and stored (Stash), with category and value
        final class It {
            Top t;
            Stash s;
            int cat, entries;
            long value;
            String name;
            int qty;
        }
        List<It> all = new ArrayList<It>();
        List<Top> live = tops(bank);
        describe(live);
        for (Top t : live) {
            if (isGold(t.b) || !free(bank, t.node)) continue;
            It i = new It();
            i.t = t;
            i.cat = t.cat;
            i.entries = t.entries;
            i.value = t.value;
            i.name = t.name;
            i.qty = t.b.eo();
            all.add(i);
        }
        for (Stash s : a.stash.values()) {
            It i = new It();
            i.s = s;
            i.cat = category(s.res);
            i.entries = s.entries;
            i.value = value(s.res);
            i.name = s.name;
            i.qty = s.qty;
            all.add(i);
        }
        Collections.sort(all, new Comparator<It>() {
            public int compare(It x, It y) {
                if (x.cat != y.cat) return x.cat - y.cat;
                int n = x.name.compareToIgnoreCase(y.name);
                if (n != 0) return n;
                if (x.value != y.value) return x.value > y.value ? -1 : 1;
                return y.qty - x.qty;
            }
        });
        int goldEntries = 0;
        for (Top t : live) if (isGold(t.b)) goldEntries += t.entries;
        int[] catEntries = new int[CATS.length];
        for (It i : all) catEntries[i.cat] += i.entries;
        int need = 0;
        for (int i = 0; i < CATS.length; i++) if (catEntries[i] > 0) need += (catEntries[i] + perTab - 1) / perTab;
        boolean own = need <= a.tabs;
        int[] cnt = new int[a.tabs + 2];
        cnt[1] = goldEntries;   // the gold sits on whatever tab is shown; counted once on tab 1
        int cur = 1, lastCat = -1;
        Map<Object, Integer> target = new HashMap<Object, Integer>();
        for (It i : all) {
            if (own && lastCat >= 0 && i.cat != lastCat && cnt[cur] > (cur == 1 ? goldEntries : 0)) cur++;
            lastCat = i.cat;
            while (cur <= a.tabs && cnt[cur] + i.entries > perTab && cnt[cur] > 0) cur++;
            int at = cur;
            if (at > a.tabs) {
                at = 1;
                for (int k = 2; k <= a.tabs; k++) if (cnt[k] < cnt[at]) at = k;
            }
            cnt[at] += i.entries;
            target.put(i, Integer.valueOf(at));
        }
        // the shown tab after sorting: tab 1. Live items not for tab 1 leave, stored items for tab 1 arrive, the rest is retagged.
        List<Top> leave = new ArrayList<Top>();
        List<Integer> to = new ArrayList<Integer>();
        List<Stash> arrive = new ArrayList<Stash>();
        Map<Long, Integer> retag = new HashMap<Long, Integer>();
        int newView = 1;
        for (It i : all) {
            int at = target.get(i).intValue();
            if (i.t != null) {
                if (at != newView) {
                    leave.add(i.t);
                    to.add(Integer.valueOf(at));
                }
            } else if (at == newView) arrive.add(i.s);
            else retag.put(Long.valueOf(i.s.id), Integer.valueOf(at));
        }
        String why = swap(body, a, bank, leave, to, arrive, newView, retag);
        if (why != null) {
            writeQuiet(a);   // the stored stacks merged above are kept
            reply(pso, false, "Not sorted: " + why);
            sync(pso, a, bank);
            return;
        }
        sorts++;
        sync(pso, a, bank);
        List<Top> shown = tops(bank);
        describe(shown);
        Collections.sort(shown, ORDER);
        order(pso, newView, shown);
        reply(pso, true, "Sorted all tabs by category" + (own ? " (one category per tab)" : " (not enough tabs for one category per tab)")
                + (merged > 0 ? "; " + merged + " partial stack" + (merged == 1 ? "" : "s") + " merged." : "."));
    }

    /** "[bank] o <tab> g,g,..." (the order the client lays the shown tab out in) and "[bank] oe <tab>" */
    static void order(jis pso, int tab, List<Top> in) {
        StringBuilder b = new StringBuilder();
        for (Top t : in) {
            if (b.length() > 160) {
                machine(pso, "o " + tab + " " + b);
                b.setLength(0);
            }
            b.append(b.length() > 0 ? "," : "").append(t.guid);
        }
        if (b.length() > 0) machine(pso, "o " + tab + " " + b);
        machine(pso, "oe " + tab);
    }

    // ------------------------------------------------------------------ API for other server features (game thread only)

    /** one bank item found by {@link #find}: live (in the shown tab: {@code item} set) or stored in another tab ({@code stashId}) */
    public static final class Hit {
        public int tab, res, qty;
        public boolean live;
        public buk item;        // live only (may be inside a bag in the bank)
        public long stashId;    // stored only: pass to fetch()
        public boolean inside;  // stored only: the type is inside a stored bag (fetch the bag)
        public String name;
    }

    /** every bank item of a resource type (res <= 0: every item), across ALL tabs; live items first. */
    public static List<Hit> find(beo body, int res) {
        List<Hit> r = new ArrayList<Hit>();
        gxu bank = DfAuction.bank(body);
        if (bank == null) return r;
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        for (Object o : bank.ccW().aoX().values()) {
            Object x = ((aji) o).xA();
            if (!(x instanceof buk) || (res > 0 && ((buk) x).br() != res)) continue;
            Hit h = new Hit();
            h.live = true;
            h.tab = a.view;
            h.item = (buk) x;
            h.res = h.item.br();
            h.qty = h.item.eo();
            h.name = DfAuction.name(h.res);
            r.add(h);
        }
        String want = res > 0 ? stripR(hsj.bvJ().getName(res)).toLowerCase() : null;
        for (Stash s : a.stash.values()) {
            boolean root = res <= 0 || s.res == res;
            boolean inside = !root && want != null && (";" + s.names.toLowerCase() + ";").indexOf(";" + want + ";") >= 0;
            if (!root && !inside) continue;
            Hit h = new Hit();
            h.tab = s.tab;
            h.stashId = s.id;
            h.res = s.res;
            h.qty = s.qty;
            h.inside = inside;
            h.name = s.name;
            r.add(h);
        }
        return r;
    }

    /** brings a stored item (tree) of another tab into the live bank (the shown tab), crash safe; returns it, or null (why in log) */
    public static buk fetch(beo body, long stashId) {
        gxu bank = DfAuction.bank(body);
        if (bank == null) return null;
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        Stash s = a.stash.get(Long.valueOf(stashId));
        if (s == null || !a.checked) return null;
        if (liveEntries(bank) + s.entries > 1990) return null;   // the game's own inventory limit
        Set<String> before = new HashSet<String>();
        for (Top t : tops(bank)) before.add(t.guid);
        List<Stash> one = new ArrayList<Stash>();
        one.add(s);
        String why = swap(body, a, bank, new ArrayList<Top>(), new ArrayList<Integer>(), one, a.view, null);
        if (why != null) {
            log("fetch M=" + a.m + " #" + stashId + ": " + why);
            return null;
        }
        for (Top t : tops(bank)) if (!before.contains(t.guid) && t.b.br() == s.res) return t.b;
        return null;
    }

    /** moves a live bank item (with its contents) into a container item of the live bank; same inventory, saved with the character */
    public static boolean moveInto(beo body, buk item, buk bag) {
        gxu bank = DfAuction.bank(body);
        if (bank == null || item == null || bag == null || item == bag || !bag.zv()) return false;
        aji in = bank.ccW().fp(item.getGUID()), into = bank.ccW().fp(bag.getGUID());
        if (in == null || into == null || !free(bank, in) || !bank.ccX().ix(bag.getGUID())) return false;
        for (aji p = into; p != null; p = p.xy()) if (p == in) return false;   // not into itself
        if (into.getDepth() + depth(in) > 5) return false;                      // the game's container depth limit
        if (in.xy() == into) return true;
        bank.b(item, into);
        return true;
    }

    static int depth(aji n) {
        int d = 1;
        if (n.xB()) for (Object o : n.xz()) d = Math.max(d, 1 + depth((aji) o));
        return d;
    }

    /** takes qty from a live stackable bank item into a NEW stack inside a container of the live bank (one step); returns the new stack */
    public static buk splitInto(beo body, buk stack, int qty, buk bag) {
        gxu bank = DfAuction.bank(body);
        if (bank == null || stack == null || bag == null || !stack.zu() || qty <= 0 || qty > stack.eo() || !bag.zv()) return null;
        if (qty == stack.eo()) return moveInto(body, stack, bag) ? stack : null;
        aji into = bank.ccW().fp(bag.getGUID());
        if (into == null || bank.ccW().fp(stack.getGUID()) == null || !bank.ccX().ix(stack.getGUID()) || into.getDepth() + 1 > 5) return null;
        lwx x = record(stack, null);
        x.jW = qty;
        buk made;
        try {
            made = place(x, bank, into);
        } catch (Throwable e) {
            log("splitInto: " + e);
            return null;
        }
        if (!bank.A(stack.getGUID(), qty)) {   // the game's decreaseItemQuantity; undo the new stack when it refuses
            removeTree(bank, bank.ccW().fp(made.getGUID()));
            return null;
        }
        return made;
    }

    /** asks for the game's character save now (after moveInto / splitInto, to put the result in the database at once) */
    public static void saveSoon(beo body) {
        save(body, acc(body.getGUID().getObjectSpaceGUID()));
    }

    // ------------------------------------------------------------------ vendor purchases paid from the bank (lot / lvl overrides)

    /** lot.a(gou), before the game's "enough gold?" query: the shortfall moves from the bank into the backpack */
    public static void vendorTopUp(SFGUID playerInventory, long price, int tag) {
        try {
            if (!vendorPay || playerInventory == null || price <= 0) return;
            beo body = DfAuction.bodyOf(playerInventory.getObjectSpaceGUID());
            if (body == null) return;
            gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
            if (pack == null || bank == null) return;
            long have = pack.ccY().sN(DfAuction.gold()), inBank = goldTotal(body);
            if (have >= price) return;
            long need = price - have;
            jis pso = DfAuction.pso(body);
            if (inBank >= need) ensureLiveGold(body, need, false);   // [rev 3] gold of other tabs into the shown tab first
            if (inBank < need || bank.ccY().sN(DfAuction.gold()) < need) {
                if (pso != null && inBank > 0)
                    DfChatCommands.say(pso, "Not enough gold: this costs " + fmt(price) + ", you carry " + fmt(have) + " and your bank holds " + fmt(inBank) + ".", true);
                return;
            }
            if (!bank.ccY().aU(DfAuction.gold(), (int) need)) return;
            try {
                DfAuction.materialize(DfAuction.goldRecord(need), pack);
            } catch (Throwable e) {
                DfAuction.materialize(DfAuction.goldRecord(need), bank);   // back where it was
                log("vendor top-up for M=" + playerInventory.getObjectSpaceGUID() + " undone: " + e);
                return;
            }
            topUps.put(Integer.valueOf(tag), new long[]{playerInventory.getObjectSpaceGUID(), need, have, System.currentTimeMillis()});
            vendorTopUps++;
        } catch (Throwable e) {
            log("vendor top-up: " + e);
        }
    }

    /** lvl.a(ard), the purchase's final answer: on failure the moved gold goes back to the bank; on success the player is told */
    public static void vendorDone(int tag, boolean ok) {
        long[] t = topUps.remove(Integer.valueOf(tag));
        if (t == null) return;
        try {
            beo body = DfAuction.bodyOf((int) t[0]);
            jis pso = body == null ? null : DfAuction.pso(body);
            if (ok) {
                if (pso != null) DfChatCommands.say(pso, "Paid " + fmt(t[2] + t[1]) + " gold: " + fmt(t[2]) + " from your backpack and " + fmt(t[1]) + " from your bank.", false);
                return;
            }
            if (body == null) return;
            gxu pack = DfAuction.pack(body), bank = DfAuction.bank(body);
            long back = Math.min(t[1], pack == null ? 0 : pack.ccY().sN(DfAuction.gold()));
            if (back > 0 && pack.ccY().aU(DfAuction.gold(), (int) back)) {
                try {
                    DfAuction.materialize(DfAuction.goldRecord(back), bank);
                    vendorRefunds++;
                    if (pso != null) DfChatCommands.say(pso, "The purchase did not go through. The " + fmt(back) + " gold taken from your bank went back to it.", false);
                } catch (Throwable e) {
                    DfAuction.materialize(DfAuction.goldRecord(back), pack);
                    log("vendor refund for M=" + t[0] + ": " + e + " (the gold stays in the backpack)");
                }
            }
        } catch (Throwable e) {
            log("vendor done: " + e);
        }
    }

    // ------------------------------------------------------------------ GM

    static void gm(DfChatCommands.Ctx c) throws Exception {
        String sub = c.args.length > 0 ? c.args[0].toLowerCase() : "status";
        if (sub.equals("status")) {
            c.say(report());
            return;
        }
        if (sub.equals("fill") || sub.equals("unfill") || sub.equals("test")) {
            testTools(c, sub);
            return;
        }
        int nameFrom = sub.equals("tabs") ? 2 : 1;
        jis who = c.args.length > nameFrom ? DfChatCommands.findPlayer(c.rest(nameFrom)) : c.pso;
        beo body = who == null ? null : DfChatCommands.body(who);
        if (body == null) {
            c.error("No such player online.");
            return;
        }
        gxu bank = DfAuction.bank(body);
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        if (sub.equals("tabs")) {
            int n = c.args.length > 1 ? ip(c.args[1], -1) : -1;
            int need = a.view;
            for (Stash s : a.stash.values()) need = Math.max(need, s.tab);
            if (n < 1 || n > 10) {
                c.error("Usage: !bankgm tabs <1-10> [First Last]");
                return;
            }
            if (n < need) {
                c.error("Tab " + need + " holds items (or is shown): at least " + need + " tabs.");
                return;
            }
            audit("GM " + DfChatCommands.norm(c.pso.kQ()) + " set tabs of " + DfAuction.who(body) + " (M=" + a.m + ") " + a.tabs + " -> " + n);
            a.tabs = n;
            writeQuiet(a);
        }
        int[] cnt = counts(a, bank);
        StringBuilder b = new StringBuilder(DfAuction.who(body) + " M=" + a.m + ": " + a.tabs + " tabs of " + perTab + " places, shown tab " + a.view
                + (bank == null ? " (bank not loaded)" : " (live " + liveEntries(bank) + " entries)") + ", stored items " + a.stash.size() + "; per tab:");
        for (int t = 1; t <= a.tabs; t++) b.append(" ").append(t).append("=").append(cnt[t]);
        if (a.pendTab > 0) b.append("; PENDING purchase of tab ").append(a.pendTab);
        if (!a.txns.isEmpty()) b.append("; PENDING swaps ").append(a.txns.size()).append(a.inFlight ? " (saving)" : "");
        long[] g = goldPerTab(a, bank);
        b.append("; gold per tab:");
        for (int t = 1; t <= a.tabs; t++) b.append(" ").append(t).append("=").append(g[t]);
        c.say(b.toString());
        jis pso = DfAuction.pso(body);
        if (pso != null && sub.equals("tabs")) sync(pso, a, bank);
    }

    // TEST DATA (GM): "fill <n> [r_Type]" puts n single entries (default r_Bone x1) straight into your live bank, past the tab size, and
    // marks the bank as from before tabs (the old 2000-entry bank) so the next sync migrates it; "unfill [r_Type]" removes every
    // entry of that type from the live bank AND the stored tabs (test data only); "test skipack" ignores the save reply of your next
    // change, so its pending record is resolved at your next login. Everything is in audit.log.
    static boolean skipAck, skipSave;

    static void testTools(DfChatCommands.Ctx c, String sub) throws Exception {
        beo body = DfChatCommands.body(c.pso);
        gxu bank = body == null ? null : DfAuction.bank(body);
        if (bank == null) {
            c.error("Your bank is not loaded.");
            return;
        }
        Acc a = acc(body.getGUID().getObjectSpaceGUID());
        if (sub.equals("test")) {
            skipAck = c.args.length > 1 && c.args[1].equalsIgnoreCase("skipack");
            skipSave = c.args.length > 1 && c.args[1].equalsIgnoreCase("skipsave");
            c.say("Test: " + (skipAck ? "the save reply of your next bank change will be ignored" : skipSave ? "your next bank change asks for no save (kill the server to test the recovery)" : "off"));
            return;
        }
        String type = "r_Bone";
        int n = 0;
        for (int i = 1; i < c.args.length; i++) {
            if (c.args[i].startsWith("r_")) type = c.rest(i);
            else n = ip(c.args[i], 0);
            if (c.args[i].startsWith("r_")) break;
        }
        int res = hsj.bvJ().getType(type);
        if (res <= 0) {
            c.error("Unknown type " + type);
            return;
        }
        if (sub.equals("fill")) {
            n = Math.max(1, Math.min(1990 - liveEntries(bank), n));
            int made = 0;
            for (int i = 0; i < n; i++) {
                lwx x = new lwx();
                x.lzY = hsj.bvJ().getName(res);
                x.jW = 1;
                x.jZ = new dsy[0];
                x.cRu = true;
                place(x, bank, null);
                made++;
            }
            a.migrated = false;
            writeQuiet(a);
            audit("GM TEST fill by " + DfAuction.who(body) + " (M=" + a.m + "): " + made + "x " + type + " into the live bank (now " + liveEntries(bank) + " entries), marked as an old bank");
            c.say("Filled " + made + "x " + type + "; the live bank holds " + liveEntries(bank) + " entries; the next sync splits it into tabs.");
            saveSoon(body);
            return;
        }
        int live = 0, stored = 0;
        for (Top t : tops(bank)) if (t.b.br() == res && free(bank, t.node)) {
            removeTree(bank, t.node);
            live++;
        }
        for (Iterator<Stash> it = a.stash.values().iterator(); it.hasNext();) if (it.next().res == res) {
            it.remove();
            stored++;
        }
        writeQuiet(a);
        audit("GM TEST unfill by " + DfAuction.who(body) + " (M=" + a.m + "): " + live + " live and " + stored + " stored " + type + " entries removed");
        c.say("Removed " + live + " live and " + stored + " stored " + type + " entries.");
        saveSoon(body);
    }

    // ------------------------------------------------------------------ lines and logs

    static void machine(jis pso, String s) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[bank] " + s)});
        } catch (Throwable t) {
            log("machine line: " + t);
        }
    }

    static void reply(jis pso, boolean ok, String text) {
        machine(pso, (ok ? "ok " : "no ") + text);
        DfChatCommands.say(pso, text, !ok);
    }

    static final SimpleDateFormat TS = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    static void audit(String s) {
        String line = TS.format(new Date()) + " " + s;
        try {
            FileOutputStream o = new FileOutputStream(new File(dir(), "audit.log"), true);
            try {
                o.write((line + "\n").getBytes("UTF-8"));
            } finally {
                o.close();
            }
        } catch (IOException e) {
            log("audit.log: " + e);
        }
        log("AUDIT " + s);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[bank] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfBank", s);
        }
    }

    static String fmt(long g) {
        if (g < 0) return "-";
        String s = Long.toString(g);
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < s.length(); k++) {
            if (k > 0 && (s.length() - k) % 3 == 0) b.append(',');
            b.append(s.charAt(k));
        }
        return b.toString();
    }

    public static String report() {
        return "bank: tabs bought=" + bought + " swaps=" + swaps + " migrations=" + migrations + " recovered=" + recovered + " sorts=" + sorts + " merges=" + merges
                + " full-refusals=" + refusedDeposits + " vendor top-ups=" + vendorTopUps + " refunds=" + vendorRefunds + " (startTabs=" + startTabs + " maxTabs=" + maxTabs
                + " perTab=" + perTab + ")";
    }
}
