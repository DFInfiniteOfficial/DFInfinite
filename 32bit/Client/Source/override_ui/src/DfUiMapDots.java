// override_ui (map sharing, 2026-10-23; owner: clan and party member dots on the minimap and the world map, only for fellow
// members, and a "Share my position" toggle on the world map; Source/notes/ui_overhaul.md 6h, server side
// Source/notes/map_sharing.md).
//
// What the server says about the player's clan / party mates. The GameLogic (DfMapShare) sends chat notifications with
// machine lines, read here and never shown or kept (em.a, like DfUiRecall's "[recall] ..."):
//   "[mapdots] full share=1 n=<k> | p 50004 3696.5 -2687.6 Lea Leader | c ..."   the complete list (replaces ours)
//   "[mapdots] more | c ..."                                                     its continuation (40 entries per line)
//   "[mapdots] delta | c 50004 3700.1 -2680.0 Lea Leader | - 50005"              changed / new entries; "- M" = gone
//   "[mapdots] off"                                                              sharing is off: no dots
//   "[mapdots] share=<0|1>"                                                      the toggle's state (reply to !mapshare)
// kind p = party member, c = clan member (the server sends p when both). The server only ever sends mates who share too;
// nobody else's position reaches this client. Entries not refreshed for STALE_MS (the server refreshes every 15 s) are dropped.
// The toggle sends the chat line "!mapshare on|off" (amh.d "say '...'", the same path as the recall buttons).
// Pure state + parsing (no game classes in onLine / visible / hover texts), so the simulator tests it headless.
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public final class DfUiMapDots {
    public static final char CLAN = 'c', PARTY = 'p';
    static final long STALE_MS = 45000L;

    public static final class Dot {
        public int m;
        public char kind;
        public float x, z;
        public String name;
        public long seen;
    }

    static final Map dots = new HashMap();      // Integer M -> Dot
    /** -1 unknown (nothing heard yet: the toggle shows "on", the server's default), 0 off, 1 on */
    static int share = -1;
    /** bumped on every change; the map layers rebuild when it moves */
    static int changes;
    static long lastAsk;

    private DfUiMapDots() {
    }

    /** the machine part of a chat text ("[mapdots] full ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[mapdots] ");
        if (p < 0) return null;
        return text.substring(p + 10).trim();
    }

    public static void onLine(String line, long now) {
        String[] parts = line.split(" \\| ");
        String head = parts[0].trim();
        changes++;
        if (head.equals("off")) {
            dots.clear();
            share = 0;
            return;
        }
        if (head.startsWith("share=")) {
            share = head.endsWith("1") ? 1 : 0;
            if (share == 0) dots.clear();
            return;
        }
        if (head.startsWith("full")) {
            dots.clear();
            share = 1;
        } else if (head.startsWith("delta") || head.startsWith("more")) {
            if (share < 0) share = 1;
        } else {
            return;
        }
        for (int i = 1; i < parts.length; i++) {
            String[] w = parts[i].trim().split(" ", 5);
            try {
                if (w[0].equals("-") && w.length >= 2) {
                    dots.remove(Integer.valueOf(w[1]));
                    continue;
                }
                if (w.length < 5 || w[0].length() != 1) continue;
                Dot d = new Dot();
                d.kind = w[0].charAt(0) == PARTY ? PARTY : CLAN;
                d.m = Integer.parseInt(w[1]);
                d.x = Float.parseFloat(w[2]);
                d.z = Float.parseFloat(w[3]);
                d.name = w[4];
                d.seen = now;
                dots.put(Integer.valueOf(d.m), d);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** the dots to draw now (stale ones dropped): clan first, party last (drawn on top) */
    public static List visible(long now) {
        return visibleInto(now, new ArrayList());
    }

    /** visible(), filling a caller-owned list (cleared first): the minimap calls it every frame and, with no dots (the usual
     *  case), allocates nothing */
    public static List visibleInto(long now, List out) {
        out.clear();
        if (dots.isEmpty()) return out;
        boolean dropped = false;
        for (Iterator it = dots.values().iterator(); it.hasNext();) {
            Dot d = (Dot)it.next();
            if (now - d.seen > STALE_MS) {
                it.remove();
                dropped = true;
            }
        }
        if (dropped) changes++;
        for (Iterator it = dots.values().iterator(); it.hasNext();) {
            Dot d = (Dot)it.next();
            if (d.kind == CLAN) out.add(d);
        }
        for (Iterator it = dots.values().iterator(); it.hasNext();) {
            Dot d = (Dot)it.next();
            if (d.kind == PARTY) out.add(d);
        }
        return out;
    }

    /**
     * [vanilla markers 2026-10-23, notes/map_sharing.md 7] May the game's own party / clan marker of character m be drawn?
     * Only when both sides share: this player's toggle is on AND the server lists m in the feed (it lists only mates who
     * share too). Before the feed has said anything (the first seconds after login, or a server without the feed) the
     * marker follows the game, as long as its position really arrived (positionKnown). Never with sharing off.
     */
    public static boolean vanillaMarker(int m, boolean positionKnown, long now) {
        if (!positionKnown || share == 0) return false;
        if (share < 0) return true;
        Dot d = (Dot)dots.get(Integer.valueOf(m));
        return d != null && now - d.seen <= STALE_MS;
    }

    public static boolean sharing() {
        return share != 0;
    }

    /** the toggle: the server answers with share=0/1 (and the dots) */
    static void toggle() {
        boolean want = !sharing();
        if (!send("!mapshare " + (want ? "on" : "off"))) return;
        share = want ? 1 : 0;              // shown at once; the server's answer confirms it
        if (!want) dots.clear();
        changes++;
    }

    /** once when the world map opens (at most every 60 s): the state, if nothing was heard yet */
    static void askOnce() {
        long now = System.currentTimeMillis();
        if (share >= 0 || now - lastAsk < 60000L) return;
        lastAsk = now;
        send("!mapshare status");
    }

    static long lastSend;

    /** a chat line to the server (the chat proxy takes 1 line / s: a second click within 1.2 s is ignored) */
    static boolean send(String line) {
        long now = System.currentTimeMillis();
        if (now - lastSend < 1200L) return false;
        lastSend = now;
        try {
            amh.aHw.d("say '" + line + "'", null, "");
            dkh.c(3, "DfUiMapDots", "request: " + line);
            return true;
        } catch (Throwable e) {
            dkh.c(4, "DfUiMapDots", "request " + line + ": " + e);
            return false;
        }
    }

    public static String kindName(char k) {
        return k == PARTY ? "Party member" : "Clan member";
    }

    /** the tooltip lines for a member dot: name, kind, distance (metres) */
    public static String[] hover(Dot d, float px, float pz) {
        float dx = d.x - px, dz = d.z - pz;
        int m = (int)Math.sqrt(dx * dx + dz * dz);
        String dist = m >= 1000 ? (m / 100) / 10.0 + " km away" : m + " m away";
        return new String[]{d.name, kindName(d.kind) + " - " + dist};
    }

    /** the toggle's tooltip */
    public static String[] toggleHint() {
        return sharing()
                ? new String[]{"Share my position: ON", "Your clan and party see you on their maps, and you see them.", "Click to stop sharing (you will not see them either)."}
                : new String[]{"Share my position: OFF", "Your clan and party do not see you, and you do not see them.", "Click to share again."};
    }

    /** em.a: true when the notification was a "[mapdots] ..." machine line (read here, never shown) */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;                       // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m, System.currentTimeMillis());
        return true;
    }
}
