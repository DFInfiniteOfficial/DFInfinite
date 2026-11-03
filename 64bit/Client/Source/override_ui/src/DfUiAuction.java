// override_ui (auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md): the model of the Auction House window
// (DfUiAuctionWindow). The server is the authority (DfAuction, "!ah"): it opens the window when the player uses an "Auctioneer of
// <capital>" NPC ("[ah] open ..."), answers every request with "[ah] ..." machine lines (hidden from the chat, like [ext]) and checks
// and does every listing, purchase, bid and cancel itself. Here: parse those lines, build the request lines, keep the browse state,
// the item category tree (from the game's own resource tree, r_Items) and the sell box. Pure logic apart from the chat hooks.
//
//   [ah] open <city>|<name>|<fee %>|<cut %>|<hours,..>|<max listings>|<bank gold>|<my listings>|<bid raise %>|<page size>
//   [ah] list begin <page>|<pages>|<total>|<node>|<bank gold>   [ah] row <id>|<res>|<name>|<qty>|<seller>|<secs>|<B|A>|<buyout>|<bid or
//        start>|<bids>|<avg unit 7d>|<mine>|<high bidder>|<min next bid>   [ah] list end <page>
//   [ah] hist <res>|<avg>|<days>|<avg:min:max:n>,...(oldest first)|<secs ago:unit price>,...
//   [ah] sell ok <guid>|<res>|<name>|<qty>|<avg>|<bank gold>   [ah] sell no <guid>|<reason>
//   [ah] mine begin <gold>|<n>|<max>  [ah] my L|... / my B|... / my D|...  [ah] mine end
//   [ah] ok <text>  [ah] error <text>  [ah] notice <text>  [ah] changed <bank gold>
// requests (hidden chat lines, 0.6 s apart, < 200 characters): !ah open | list | hist | check | sell | buy | bid | cancel | mine
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

public final class DfUiAuction {
    private DfUiAuction() {
    }

    // ---- server state
    static String cityKey = "", cityName = "Auction House";
    static double feePct = 2, cutPct = 5, raisePct = 5;
    static int[] hours = {24, 48, 72};
    static int maxListings = 20, myCount = 0, pageSize = 15;
    static long bankGold = 0;
    static volatile int version = 0;
    static String notice = "";
    static boolean noticeError;
    static long noticeAt;

    static final class Row {
        long id, buyout, cur, avg, next;
        int res, qty, secs, bids;
        char kind;
        boolean mine, high;
        String name = "", seller = "";
        long receivedAt;

        long secsLeft() {
            return Math.max(0, this.secs - (System.currentTimeMillis() - this.receivedAt) / 1000);
        }
    }

    static final List rows = new ArrayList();
    static final List building = new ArrayList();
    static int page = 0, pages = 1, total = 0;
    static boolean listLoaded;

    // chart of the selected item
    static int histRes = -1;
    static long histAvg = -1;
    static long[] dayAvg = new long[0], dayMin = new long[0], dayMax = new long[0];
    static int[] dayN = new int[0];
    static long[][] recent = new long[0][];   // {secs ago, unit price}

    // my listings tab
    static final List mine = new ArrayList();   // String[] fields of "my X|..."
    static final List mineBuilding = new ArrayList();
    static boolean mineLoaded;

    // the sell box
    static String sellGuid = "";
    static int sellRes = -1, sellQty = 0;
    static String sellName = "", sellReason = "";
    static long sellAvg = -1;
    static boolean sellOk;

    // ---- browse state (the window)
    static int node = 0;            // selected tree node (resource type), 0 = everything
    static String sort = "new";
    static String search = "";
    static long minPrice = 0, maxPrice = 0;
    static String kindFilter = "all";

    // ---- server lines -----------------------------------------------------------------------------------------------

    static boolean fromChat(avz e, boolean history) {
        if (DfUiPortalNet.fromChat(e, history)) return true;   // [portal network 2026-11-01] a "[pnet] ..." line (the portal window)
        if (e.blZ == null) return false;                    // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) {
            try {
                onLine(m);
            } catch (Throwable t) {
                log("line '" + m + "': " + t);
            }
        }
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[ah] ");
        return k < 0 ? null : s.substring(k + 5).trim();
    }

    static long l(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    static int i(String s) {
        return (int) l(s);
    }

    static String[] split(String s) {
        List r = new ArrayList();
        int a = 0;
        for (int k = 0; k <= s.length(); k++) {
            if (k == s.length() || s.charAt(k) == '|') {
                r.add(s.substring(a, k));
                a = k + 1;
            }
        }
        return (String[]) r.toArray(new String[r.size()]);
    }

    /** one machine line without "[ah] " (public: a simulator feeds it) */
    public static void onLine(String l) {
        if (l.startsWith("open ")) {
            String[] f = split(l.substring(5));
            cityKey = f[0];
            cityName = f.length > 1 ? f[1] : "Auction House";
            if (f.length > 2) feePct = Double.parseDouble(f[2]);
            if (f.length > 3) cutPct = Double.parseDouble(f[3]);
            if (f.length > 4) {
                String[] h = f[4].split(",");
                int[] hs = new int[h.length];
                for (int k = 0; k < h.length; k++) hs[k] = i(h[k]);
                hours = hs;
            }
            if (f.length > 5) maxListings = i(f[5]);
            if (f.length > 6) bankGold = l(f[6]);
            if (f.length > 7) myCount = i(f[7]);
            if (f.length > 8) raisePct = Double.parseDouble(f[8]);
            if (f.length > 9) pageSize = i(f[9]);
            openWanted = true;
            requestList(0);
        } else if (l.startsWith("list begin ")) {
            String[] f = split(l.substring(11));
            building.clear();
            page = i(f[0]);
            pages = Math.max(1, i(f[1]));
            total = i(f[2]);
            if (f.length > 4) bankGold = l(f[4]);
        } else if (l.startsWith("row ")) {
            String[] f = split(l.substring(4));
            Row r = new Row();
            r.id = l(f[0]);
            r.res = i(f[1]);
            r.name = f[2];
            r.qty = i(f[3]);
            r.seller = f[4];
            r.secs = i(f[5]);
            r.kind = f[6].length() > 0 ? f[6].charAt(0) : 'B';
            r.buyout = l(f[7]);
            r.cur = l(f[8]);
            r.bids = i(f[9]);
            r.avg = l(f[10]);
            r.mine = f[11].equals("1");
            r.high = f[12].equals("1");
            r.next = f.length > 13 ? l(f[13]) : 0;
            r.receivedAt = System.currentTimeMillis();
            building.add(r);
        } else if (l.startsWith("list end")) {
            rows.clear();
            rows.addAll(building);
            building.clear();
            listLoaded = true;
            version++;
        } else if (l.startsWith("hist ")) {
            String[] f = split(l.substring(5));
            histRes = i(f[0]);
            histAvg = l(f[1]);
            String[] days = f.length > 3 && f[3].length() > 0 ? f[3].split(",") : new String[0];
            dayAvg = new long[days.length];
            dayMin = new long[days.length];
            dayMax = new long[days.length];
            dayN = new int[days.length];
            for (int k = 0; k < days.length; k++) {
                String[] d = days[k].split(":");
                dayAvg[k] = l(d[0]);
                dayMin[k] = l(d[1]);
                dayMax[k] = l(d[2]);
                dayN[k] = i(d[3]);
            }
            String[] rc = f.length > 4 && f[4].length() > 0 ? f[4].split(",") : new String[0];
            recent = new long[rc.length][];
            for (int k = 0; k < rc.length; k++) {
                String[] d = rc[k].split(":");
                recent[k] = new long[]{l(d[0]), l(d[1])};
            }
            version++;
        } else if (l.startsWith("sell ok ")) {
            String[] f = split(l.substring(8));
            if (!f[0].equals(sellGuid)) return;
            sellOk = true;
            sellRes = i(f[1]);
            sellName = f[2];
            sellQty = i(f[3]);
            sellAvg = l(f[4]);
            if (f.length > 5) bankGold = l(f[5]);
            sellReason = "";
            version++;
        } else if (l.startsWith("sell no ")) {
            String[] f = split(l.substring(8));
            if (!f[0].equals(sellGuid)) return;
            sellOk = false;
            sellReason = f.length > 1 ? f[1] : "That item cannot be sold.";
            version++;
        } else if (l.startsWith("mine begin")) {
            String[] f = split(l.substring(10).trim());
            mineBuilding.clear();
            bankGold = l(f[0]);
            if (f.length > 1) myCount = i(f[1]);
            if (f.length > 2) maxListings = i(f[2]);
        } else if (l.startsWith("my ")) {
            mineBuilding.add(split(l.substring(3)));
        } else if (l.startsWith("mine end")) {
            mine.clear();
            mine.addAll(mineBuilding);
            mineBuilding.clear();
            mineLoaded = true;
            version++;
        } else if (l.startsWith("ok ")) {
            say(l.substring(3), false);
        } else if (l.startsWith("error ")) {
            say(l.substring(6), true);
        } else if (l.startsWith("notice ")) {
            say(l.substring(7), false);
            refreshSoon();
        } else if (l.equals("close")) {   // [2026-10-31 range] the server: not (any more) within range of an auctioneer
            openWanted = false;
            DfUiAuctionWindow.closeFromServer();
        } else if (l.startsWith("changed")) {
            bankGold = l(l.substring(7));
            refreshSoon();
        }
    }

    static void say(String s, boolean error) {
        notice = s;
        noticeError = error;
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- requests ---------------------------------------------------------------------------------------------------

    static final LinkedList queue = new LinkedList();
    static long lastSent = 0, refreshAt = 0;
    static boolean openWanted;

    static void send(String line) {
        if (line.length() > 195) line = line.substring(0, 195);
        // a newer request of the same kind replaces a queued one (fast clicking through the tree sends only the last)
        String kind = line.indexOf(' ', 4) > 0 ? line.substring(0, line.indexOf(' ', 4)) : line;
        if (kind.equals("!ah list") || kind.equals("!ah hist") || kind.equals("!ah mine") || kind.equals("!ah check")) {
            for (int k = queue.size() - 1; k >= 0; k--) if (((String) queue.get(k)).startsWith(kind + " ") || queue.get(k).equals(kind)) queue.remove(k);
        }
        queue.add(line);
    }

    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < s.length() && b.length() < 40; k++) {
            char ch = s.charAt(k);
            if (Character.isLetterOrDigit(ch) || ch == ' ' || ch == '\'' || ch == '-') b.append(ch);
        }
        return b.toString().trim();
    }

    static void requestList(int p) {
        String t = clean(search);
        send("!ah list " + Math.max(0, p) + " " + sort + " " + node + " " + minPrice + " " + maxPrice + " " + kindFilter + (t.length() > 0 ? " " + t : ""));
    }

    static void requestHist(int res) {
        if (res > 0) send("!ah hist " + res);
    }

    static void requestMine() {
        send("!ah mine");
    }

    static void requestOpen() {
        send("!ah open");
    }

    static void refreshSoon() {
        refreshAt = System.currentTimeMillis() + 400;
    }

    /** an item went into the sell box (drag or double-click): the server says whether it may be sold */
    static void offer(int os, int obj, int res, int qty, String name) {
        sellGuid = os + "." + obj;
        sellRes = res;
        sellQty = qty;
        sellName = name == null ? "" : name;
        sellOk = false;
        sellReason = "Checking...";
        sellAvg = -1;
        send("!ah check " + sellGuid);
        version++;
    }

    static void clearSell() {
        sellGuid = "";
        sellRes = -1;
        sellQty = 0;
        sellName = "";
        sellReason = "";
        sellOk = false;
        version++;
    }

    /** hgi.G (double-click on an inventory item): while the Sell tab is open, a backpack item goes into the sell box */
    static boolean takeDoubleClick(hgi w) {
        try {
            if (!DfUiAuctionWindow.sellOpen() || w == null || !(w.fgo instanceof clk)) return false;
            alc parent = w.aFV();
            amh a = amh.aHw;
            if (!(parent instanceof eio) || a == null || ((eio) parent).fhC != a.aHN.kNV) return false;
            clk c = (clk) w.fgo;
            offer(c.abu.getObjectSpaceGUID(), c.abu.getObjectGUID(), c.hWb.Type, c.eo(), String.valueOf(c.agg()));
            return true;
        } catch (Throwable t) {
            log("double-click: " + t);
            return false;
        }
    }

    /** every frame (DfUiVoiceHud): sends queued lines 0.6 s apart, re-asks after a change */
    static void frame(bcs ud) {
        DfUiPortalNet.frame(ud);   // [portal network 2026-11-01] the portal window: open on the server's list, the channel bar, requests
        long now = System.currentTimeMillis();
        if (openWanted && ud != null) {
            openWanted = false;
            DfUiAuctionWindow.open(ud);
        }
        if (refreshAt > 0 && now >= refreshAt) {
            refreshAt = 0;
            if (DfUiAuctionWindow.isOpen()) {
                requestList(page);
                if (DfUiAuctionWindow.tab == DfUiAuctionWindow.TAB_MINE) requestMine();
            }
        }
        if (!queue.isEmpty() && now - lastSent > 600L) {
            try {
                amh a = amh.aHw;
                if (a != null) {
                    String l = (String) queue.removeFirst();
                    a.d("say '" + l + "'", null, "");
                    lastSent = now;
                }
            } catch (Throwable t) {
                log("send: " + t);
            }
        }
    }

    /** "/ah" (DfUiChatRoute): asks the server; the window opens only when the server says the player is at an auctioneer */
    static boolean isCommand(String line) {
        if (line == null) return false;
        String t = line.trim().toLowerCase();
        return t.equals("ah") || t.equals("auction") || t.equals("market");
    }

    // ---- the item category tree (the game's resource tree under r_Items) ---------------------------------------------

    static final class Node {
        int type;
        String name;
        Node parent;
        final List kids = new ArrayList();
        boolean leaf;
        int depth;
    }

    static Node tree;
    static final Map open = new HashMap();   // Integer type -> Boolean expanded
    static final String[] HIDDEN = {"r_Gold", "r_Quest Items", "r_Test Resources", "r_Traderoute Items", "r_Visual Features", "r_Delete when Possible",
        "r_Dynamic World Items", "r_Dynamic Clan Bindstone Items"};

    static String display(String n) {
        if (n == null) return "?";
        return n.startsWith("r_") ? n.substring(2) : n;
    }

    static Node tree() {
        if (tree != null) return tree;
        Node root = new Node();
        root.type = 0;
        root.name = "All items";
        try {
            dux t = hsj.bvJ();
            fcv items = t.hv("r_Items");
            if (items != null) build(t, items, root, 0);
        } catch (Throwable e) {
            log("tree: " + e);
        }
        tree = root;
        return root;
    }

    static void build(dux t, fcv at, Node into, int depth) {
        for (fcv c = t.d(at); c != null; c = t.e(c)) {
            String n = c.getName();
            boolean hidden = false;
            for (int k = 0; k < HIDDEN.length; k++) if (HIDDEN[k].equalsIgnoreCase(n)) hidden = true;
            if (hidden) continue;
            Node x = new Node();
            x.type = c.getType();
            x.name = display(n);
            x.parent = into;
            x.depth = depth;
            x.leaf = t.d(c) == null;
            if (x.leaf) {
                try {
                    if (lft.Km(x.type)) continue;   // bound items (quest, starting, trade-route...) are never on the market
                } catch (Throwable e) {
                    // keep it
                }
            } else {
                build(t, c, x, depth + 1);
                if (x.kids.isEmpty()) continue;
            }
            into.kids.add(x);
        }
    }

    static boolean expanded(Node n) {
        return Boolean.TRUE.equals(open.get(new Integer(n.type)));
    }

    static void toggle(Node n) {
        open.put(new Integer(n.type), Boolean.valueOf(!expanded(n)));
    }

    /** the visible rows of the tree (expanded categories), or with a search text every matching item */
    static List visible() {
        List r = new ArrayList();
        Node root = tree();
        String q = search.trim().toLowerCase();
        if (q.length() > 0) {
            collect(root, q, r);
            return r;
        }
        walk(root, r);
        return r;
    }

    static void walk(Node n, List r) {
        for (int k = 0; k < n.kids.size(); k++) {
            Node c = (Node) n.kids.get(k);
            r.add(c);
            if (!c.leaf && expanded(c)) walk(c, r);
        }
    }

    static void collect(Node n, String q, List r) {
        for (int k = 0; k < n.kids.size() && r.size() < 300; k++) {
            Node c = (Node) n.kids.get(k);
            if (c.name.toLowerCase().indexOf(q) >= 0) r.add(c);
            if (!c.leaf) collect(c, q, r);
        }
    }

    static Node find(Node n, int type) {
        if (n.type == type) return n;
        for (int k = 0; k < n.kids.size(); k++) {
            Node f = find((Node) n.kids.get(k), type);
            if (f != null) return f;
        }
        return null;
    }

    static String nodeName(int type) {
        if (type <= 0) return "All items";
        Node n = find(tree(), type);
        return n == null ? display(hsj.bvJ().getName(type)) : n.name;
    }

    // ---- formatting -----------------------------------------------------------------------------------------------------

    static String gold(long g) {
        if (g < 0) return "-";
        String s = Long.toString(g);
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < s.length(); k++) {
            if (k > 0 && (s.length() - k) % 3 == 0) b.append(',');
            b.append(s.charAt(k));
        }
        return b.toString();
    }

    static String left(long secs) {
        if (secs <= 0) return "ended";
        long d = secs / 86400, h = secs % 86400 / 3600, m = secs % 3600 / 60;
        if (d > 0) return d + "d " + h + "h";
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m";
        return secs + "s";
    }

    static long fee(long base) {
        if (feePct <= 0 || base <= 0) return 0;
        return Math.max(1, Math.round(base * feePct / 100.0));
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfAuction", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
