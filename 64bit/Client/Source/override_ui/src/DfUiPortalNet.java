// override_ui (portal network 2026-11-01, Research/Notes/PORTAL_NETWORK_DESIGN.md): the model of the Portal Network window
// (DfUiPortalNetWindow). The server is the authority (DfPortalNet, "!pnet"): F on a Portal Chamber makes it send the destination list
// ("[pnet] open ..." + "dest" lines + "end", hidden from the chat), it runs the 30 s channel and the teleport. Here: parse those lines,
// keep the list / the selection / the channel state, send the request lines. Hooked from DfUiAuction.fromChat and DfUiAuction.frame
// (no change to em / DfUiVoiceHud).
//   [pnet] open <here id>|<here name>|<channel s>|<cost>     [pnet] dest <id>|<city|world>|<race>|<capital>|<name>|<region>|<tile>|<m>|<cost>
//   [pnet] end   [pnet] start <s>|<dest>   [pnet] cancel <code>|<words>   [pnet] done <dest>   [pnet] close   [pnet] error <text>
// requests (0.6 s apart): !pnet open | go <id> | cancel | bye
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

public final class DfUiPortalNet {
    private DfUiPortalNet() {
    }

    static final String[] RACES = {"human", "dwarf", "alfar", "mahirim", "mirdain", "ork"};
    static final String[] RACE_NAMES = {"Humans", "Dwarves", "Alfar", "Mahirim", "Mirdain", "Orks"};

    static final class Dest {
        String id = "", kind = "city", race = "", name = "", region = "", tile = "";
        boolean capital;
        int metres;
        long cost;

        boolean world() {
            return "world".equals(this.kind);
        }
    }

    static String hereId = "", hereName = "";
    static int channelSecs = 30;
    static long cost;
    static final List dests = new ArrayList();
    static final List building = new ArrayList();
    static String selected = "";
    static volatile int version;
    static String notice = "";
    static boolean noticeError;
    static long noticeAt;

    // channel
    static boolean channelling;
    static String channelTo = "";
    static long channelStart, channelEnd;

    static boolean openWanted;

    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) {
            try {
                onLine(m, System.currentTimeMillis());
            } catch (Throwable t) {
                log("line '" + m + "': " + t);
            }
        }
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[pnet] ");
        return k < 0 ? null : s.substring(k + 7).trim();
    }

    static Dest find(String id) {
        for (int i = 0; i < dests.size(); i++) if (((Dest) dests.get(i)).id.equals(id)) return (Dest) dests.get(i);
        return null;
    }

    /** one machine line without "[pnet] " (public: the simulator feeds it) */
    public static void onLine(String l, long now) {
        if (l.startsWith("open ")) {
            String[] f = DfUiAuction.split(l.substring(5));
            hereId = f[0];
            hereName = f.length > 1 ? f[1] : "";
            if (f.length > 2) channelSecs = Math.max(1, DfUiAuction.i(f[2]));
            if (f.length > 3) cost = DfUiAuction.l(f[3]);
            building.clear();
        } else if (l.startsWith("dest ")) {
            String[] f = DfUiAuction.split(l.substring(5));
            if (f.length < 9) return;
            Dest d = new Dest();
            d.id = f[0];
            d.kind = f[1];
            d.race = f[2];
            d.capital = f[3].equals("1");
            d.name = f[4];
            d.region = f[5];
            d.tile = f[6];
            d.metres = DfUiAuction.i(f[7]);
            d.cost = DfUiAuction.l(f[8]);
            building.add(d);
        } else if (l.equals("end")) {
            dests.clear();
            dests.addAll(building);
            building.clear();
            if (find(selected) == null || selected.equals(hereId)) selected = "";
            openWanted = true;
            version++;
        } else if (l.startsWith("start ")) {
            String[] f = DfUiAuction.split(l.substring(6));
            int s = Math.max(0, DfUiAuction.i(f[0]));
            channelling = true;
            channelTo = f.length > 1 ? f[1] : "";
            channelEnd = now + s * 1000L;
            channelStart = channelEnd - channelSecs * 1000L;
            say("Travelling to " + channelTo + " - stand still.", false);
        } else if (l.startsWith("cancel ")) {
            String[] f = DfUiAuction.split(l.substring(7));
            channelling = false;
            say("Interrupted: " + (f.length > 1 ? f[1] : f[0]) + ".", true);
        } else if (l.startsWith("done")) {
            channelling = false;
            say("Arriving at " + l.substring(4).trim() + ".", false);
            DfUiPortalNetWindow.closeFromServer();
        } else if (l.equals("close")) {
            DfUiPortalNetWindow.closeFromServer();
        } else if (l.startsWith("error ")) {
            say(l.substring(6), true);
        }
    }

    static void say(String s, boolean error) {
        notice = s;
        noticeError = error;
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- requests

    static final LinkedList queue = new LinkedList();
    static long lastSent;

    static void send(String line) {
        if (line.length() > 195) line = line.substring(0, 195);
        queue.add(line);
    }

    static void go(String id) {
        if (id == null || id.length() == 0) return;
        send("!pnet go " + id);
    }

    static void cancel() {
        send("!pnet cancel");
    }

    /** every frame (DfUiAuction.frame): opens the window the server asked for, sends queued lines 0.6 s apart */
    static void frame(bcs ud) {
        long now = System.currentTimeMillis();
        if (openWanted && ud != null) {
            openWanted = false;
            DfUiPortalNetWindow.open(ud);
        }
        if (channelling && now > channelEnd + 15000L) channelling = false;   // no answer (lost line): the window frees itself
        DfUiPortalNetWindow.poll();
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

    // ---- presentation helpers (pure)

    static String raceName(String race) {
        for (int i = 0; i < RACES.length; i++) if (RACES[i].equalsIgnoreCase(race)) return RACE_NAMES[i];
        return race;
    }

    static String singular(String race) {
        if (race == null || race.length() == 0) return "";
        return Character.toUpperCase(race.charAt(0)) + race.substring(1);
    }

    static String km(int m) {
        if (m < 1000) return m + " m";
        return (m / 100) / 10.0 + " km";
    }

    static String kindText(Dest d) {
        if (d.world()) return "World portal";
        return (d.capital ? "Racial capital" : "Racial city") + " - " + singular(d.race);
    }

    static String costText(long c) {
        return c <= 0 ? "Free" : DfUiAuction.gold(c) + " gold";
    }

    /** 0..1 of the channel */
    static float progress(long now) {
        if (!channelling || channelEnd <= channelStart) return 0f;
        return Math.max(0f, Math.min(1f, (now - channelStart) / (float) (channelEnd - channelStart)));
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfPortalNet", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
