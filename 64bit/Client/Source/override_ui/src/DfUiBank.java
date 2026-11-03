// override_ui [bank tabs 2026-10-31, Research/Notes/BANK_TABS_DESIGN.md]: the client model of the bank tabs.
// The game's bank inventory holds the SHOWN tab; the server (DfBank) stores the other tabs and swaps them in on "!bank view <n>".
// Machine lines from the server ("[bank] ..."):
//   s tabs|max|perTab|nextPrice|bankGold|view|count,count,...|busy|gold,gold,...   the tab bar's state (bankGold = every tab;
//                                                                         the last field = the gold of each tab: tabs are isolated)
//   f 1:n,2:n,...  then  fr <tab>|<name>|<qty>|<res> (at most 40)  then  fe     search results over every tab
//   o <tab> guid,...  (any number)  then  oe <tab>                           the order to lay the shown tab out in
//   ok <text> / no <text>                                                     feedback
// The tab bar is part of the bank window itself (eun override). While a search is on, the bank window shows only the matching
// items of the shown tab and the tab buttons show how many matches each tab has.
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiBank {
    private DfUiBank() {
    }

    // ---- server state
    static int tabs = 2, maxTabs = 10, perTab = 1000, view = 1;
    static long nextPrice = -1, bankGold = 0;
    static int[] counts = new int[0];
    static long[] goldTabs = new long[0];
    static int[] matches = new int[11];
    static final List found = new ArrayList();   // String[] {tab, name, qty, res}
    static List foundBuilding;
    static boolean busy, synced;
    static final Map orderBuild = new HashMap();   // Integer tab -> List guid
    static final Map layout = new HashMap();       // guid -> SFPoint (where the shown tab's items go)
    static List pendingOrder;                      // guids still to place (their widgets may come after the order)
    static long pendingUntil;
    static volatile int version = 0;
    static String notice = "";
    static boolean noticeError;
    static long noticeAt;
    static String search = "";

    // ---- server lines -------------------------------------------------------------------------------------------------

    static boolean fromChat(avz e, boolean history) {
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
        int k = s.indexOf("[bank] ");
        return k < 0 ? null : s.substring(k + 7).trim();
    }

    static long l(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    /** one machine line without "[bank] " (public: a simulator feeds it) */
    public static void onLine(String l) {
        if (l.startsWith("s ")) {
            String[] f = l.substring(2).split("\\|", -1);
            tabs = (int) Math.max(1, l(f[0]));
            if (f.length > 1) maxTabs = (int) l(f[1]);
            if (f.length > 2) perTab = (int) l(f[2]);
            if (f.length > 3) nextPrice = l(f[3]);
            if (f.length > 4) bankGold = l(f[4]);
            if (f.length > 5) view = (int) Math.max(1, Math.min(tabs, l(f[5])));
            if (f.length > 6) {
                String[] c = f[6].length() == 0 ? new String[0] : f[6].split(",");
                int[] n = new int[c.length];
                for (int i = 0; i < c.length; i++) n[i] = (int) l(c[i]);
                counts = n;
            }
            busy = f.length > 7 && "1".equals(f[7]);
            if (f.length > 8) {
                String[] g = f[8].length() == 0 ? new String[0] : f[8].split(",");
                long[] n = new long[g.length];
                for (int i = 0; i < g.length; i++) n[i] = l(g[i]);
                goldTabs = n;
            }
            synced = true;
            version++;
        } else if (l.startsWith("f ") || l.equals("f")) {
            int[] n = new int[11];
            String[] p = l.length() > 2 ? l.substring(2).split(",") : new String[0];
            for (int i = 0; i < p.length; i++) {
                int c = p[i].indexOf(':');
                if (c <= 0) continue;
                int t = (int) l(p[i].substring(0, c));
                if (t >= 0 && t < n.length) n[t] = (int) l(p[i].substring(c + 1));
            }
            matches = n;
            foundBuilding = new ArrayList();
        } else if (l.startsWith("fr ")) {
            if (foundBuilding != null) foundBuilding.add(l.substring(3).split("\\|", -1));
        } else if (l.equals("fe")) {
            found.clear();
            if (foundBuilding != null) found.addAll(foundBuilding);
            foundBuilding = null;
            version++;
        } else if (l.startsWith("oe ")) {
            Integer tab = new Integer((int) l(l.substring(3)));
            List g = (List) orderBuild.remove(tab);
            if (g != null && tab.intValue() == view) layoutTab(g);
        } else if (l.startsWith("o ")) {
            int sp = l.indexOf(' ', 2);
            if (sp < 0) return;
            Integer tab = new Integer((int) l(l.substring(2, sp)));
            List g = (List) orderBuild.get(tab);
            if (g == null) orderBuild.put(tab, g = new ArrayList());
            String[] x = l.substring(sp + 1).split(",");
            for (int i = 0; i < x.length; i++) if (x[i].length() > 0) g.add(x[i].trim());
        } else if (l.startsWith("ok ")) {
            say(l.substring(3), false);
        } else if (l.startsWith("no ")) {
            say(l.substring(3), true);
        }
    }

    static void say(String text, boolean error) {
        notice = text == null ? "" : text;
        noticeError = error;
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- the bank window (eio hooks) ----------------------------------------------------------------------------------

    static String guid(clk c) {
        return c.abu.getObjectSpaceGUID() + "." + c.abu.getObjectGUID();
    }

    static String name(clk c) {
        try {
            Object n = c.agg();
            return n == null ? "?" : String.valueOf(n);
        } catch (Throwable t) {
            return "?";
        }
    }

    static boolean matches(clk c) {
        String q = search.trim().toLowerCase();
        return q.length() == 0 || name(c).toLowerCase().indexOf(q) >= 0;
    }

    /** eio.NO: the items the bank window shows - all of the shown tab, or the search matches */
    static Collection shows(eio e, Collection items) {
        try {
            if (!DfUiQuick.isBank(e) || search.trim().length() == 0) return items;
            List r = new ArrayList();
            for (Iterator it = items.iterator(); it.hasNext();) {
                Object o = it.next();
                if (!(o instanceof clk) || matches((clk) o)) r.add(o);
            }
            return r;
        } catch (Throwable t) {
            log("shows: " + t);
            return items;
        }
    }

    /** eio.c: the position of an item's new widget in the bank window (the tab's tidy layout) */
    static SFPoint place(eio e, clk c) {
        try {
            if (!DfUiQuick.isBank(e)) return null;
            return (SFPoint) layout.get(guid(c));
        } catch (Throwable t) {
            return null;
        }
    }

    static eio bankArea() {
        return DfUiQuick.find(true, false, false, null);
    }

    static void refresh() {
        eio b = bankArea();
        if (b != null) b.dfRefresh();
    }

    static void switchTab(int n) {
        if (n < 1 || n > tabs || n == view) return;
        send("!bank view " + n);
        say("Opening tab " + n + "...", false);
    }

    static void setSearch(String q) {
        search = q == null ? "" : q.trim();
        if (search.length() > 0) send("!bank find " + clean(search));
        else {
            matches = new int[11];
            found.clear();
        }
        refresh();
        version++;
    }

    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < s.length() && b.length() < 40; k++) {
            char ch = s.charAt(k);
            if (Character.isLetterOrDigit(ch) || ch == ' ' || ch == '\'' || ch == '-') b.append(ch);
        }
        return b.toString().trim();
    }

    /** the shown tab in a grid, in the server's order (left to right, top to bottom); widgets not there yet are placed when they come */
    static void layoutTab(List guids) {
        eio b = bankArea();
        eis bank = DfUiQuick.bank();
        if (bank == null) return;
        Map byGuid = byGuid(bank);
        int w = b != null ? b.getWidth() : 420;
        int x = 4, y = 4, rowH = 0, gap = 4;
        for (int i = 0; i < guids.size(); i++) {
            clk c = (clk) byGuid.get(guids.get(i));
            SFSize s;
            try {
                s = c != null ? c.agc().kS().ang : new SFSize(40, 40);
            } catch (Throwable t) {
                s = new SFSize(40, 40);
            }
            if (x > 4 && x + s.W > w - 2) {
                x = 4;
                y += rowH + gap;
                rowH = 0;
            }
            layout.put(guids.get(i), new SFPoint(x, y));
            x += s.W + gap;
            rowH = Math.max(rowH, s.H);
        }
        pendingOrder = new ArrayList(guids);
        pendingUntil = System.currentTimeMillis() + 4000;
        applyLayout();
    }

    /** the bank window got a new size: the shown items keep their reading order (top to bottom, left to right) in the new grid */
    static void reflow() {
        eio b = bankArea();
        if (b == null) return;
        List ws = new ArrayList(b.dfWidgets());
        java.util.Collections.sort(ws, new java.util.Comparator() {
            public int compare(Object p, Object q) {
                SFPoint a = ((fzj) p).aFX(), c = ((fzj) q).aFX();
                return a.Y != c.Y ? a.Y - c.Y : a.X - c.X;
            }
        });
        List g = new ArrayList();
        for (int i = 0; i < ws.size(); i++) {
            clk c = ((fzj) ws.get(i)).aZr();
            if (c != null) g.add(guid(c));
        }
        if (!g.isEmpty()) layoutTab(g);
    }

    static Map byGuid(eis bank) {
        Map m = new HashMap();
        for (Iterator it = bank.arS().iterator(); it.hasNext();) {
            Object o = it.next();
            if (o instanceof clk && ((lqj) o).isConstructed()) m.put(guid((clk) o), o);
        }
        return m;
    }

    /** moves the shown widgets to their layout spots; keeps the ones whose widget has not come yet */
    static void applyLayout() {
        List p = pendingOrder;
        eio b = bankArea();
        eis bank = DfUiQuick.bank();
        if (p == null || b == null || bank == null) return;
        Map byGuid = byGuid(bank);
        for (Iterator it = p.iterator(); it.hasNext();) {
            String g = (String) it.next();
            clk c = (clk) byGuid.get(g);
            SFPoint at = (SFPoint) layout.get(g);
            if (c == null || at == null) continue;
            if (b.dfMove(c, at)) it.remove();
        }
        if (p.isEmpty() || System.currentTimeMillis() > pendingUntil) pendingOrder = null;
    }

    static long goldOf(int tab) {
        return tab >= 1 && tab <= goldTabs.length ? goldTabs[tab - 1] : 0;
    }

    static int used(int tab) {
        return tab >= 1 && tab <= counts.length ? counts[tab - 1] : 0;
    }

    /** a bank item dropped on a tab button: it moves to that tab (the server checks the room) */
    static void dropOnTab(int tab, clk c, boolean fromBank) {
        if (!fromBank) {
            say("Put the item into the bank first, then drag it onto a tab.", true);
            return;
        }
        if (tab == view) return;
        send("!bank move " + tab + " " + guid(c));
    }

    // ---- requests -----------------------------------------------------------------------------------------------------

    static final LinkedList queue = new LinkedList();
    static long lastSent = 0;
    static boolean wasOpen;

    static void send(String line) {
        if (line.length() > 195) line = line.substring(0, 195);
        String kind = line.indexOf(' ', 6) > 0 ? line.substring(0, line.indexOf(' ', 6)) : line;
        if (kind.equals("!bank sync") || kind.equals("!bank find") || kind.equals("!bank view")) {
            for (int k = queue.size() - 1; k >= 0; k--) if (((String) queue.get(k)).startsWith(kind)) queue.remove(k);
        }
        queue.add(line);
    }

    /** every frame (DfUiVoiceHud): the bank window opening / closing, queued lines 0.6 s apart, late widgets of a layout */
    static void frame(bcs ud) {
        long now = System.currentTimeMillis();
        eio b = bankArea();
        if (b != null && !wasOpen) {
            synced = false;
            search = "";
            matches = new int[11];
            found.clear();
            send("!bank sync");
        }
        wasOpen = b != null;
        if (pendingOrder != null) applyLayout();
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
        DfUiQuick.frame();
        eun.dfPoll();
        DfUiLootWindow.poll(ud);
    }

    // ---- formatting -----------------------------------------------------------------------------------------------------

    static String gold(long g) {
        return DfUiAuction.gold(g);
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfBank", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
