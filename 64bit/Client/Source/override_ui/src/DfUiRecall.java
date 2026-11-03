// override_ui (recall buttons, 2026-10-22, Source/notes/ui_overhaul.md 6f; API: Source/notes/recalls.md, holdings agent):
// the state of the three recalls (Bindstone / House / Capital) as the server reports it, and the requests.
//
// Requests: the chat line "!recall bind|house|capital|status|cancel" (the API's UI path: amh.d("say '!recall x'"), the
// same as typing it; the gld takes it and never broadcasts it). The chat proxy allows one line a second, so lines are
// queued 1.2 s apart.
// Replies: chat notifications; the machine line "[recall] ..." is taken out of the chat (em.a hands it here, it is not
// shown or kept in the history), the readable line before it stays in the System tab.
//   status bind=<s> house=<s|-1> capital=<s> channel=<none|type:s> cd=<b>,<h>,<c>
//   start <type> <s> / done <type> <cooldown> / cancel <type> <reason> / refused <type> <code> [n]
// Seconds are kept as an end time and counted down locally; "status" is asked for when the minimap opens, every 30 s
// while it is open, and 1.5 s after every done / cancel / refused (the server is the authority).
// Pure state + parsing (no game classes in parse / format), so the simulator tests it headless.
public final class DfUiRecall {
    public static final String[] TYPES = {"bind", "house", "capital"};
    public static final String[] TITLES = {"Bindstone Recall", "House Recall", "Capital Recall"};
    public static final int BIND = 0, HOUSE = 1, CAPITAL = 2;

    /** end of the cooldown, epoch ms (0 = ready) */
    static final long[] readyAt = new long[3];
    /** full cooldowns in seconds (for the sweep) */
    static final int[] full = {600, 600, 3600};
    static boolean hasHouse = true;
    static boolean known;                  // a status line has been seen
    static int channel = -1;               // channelling type, -1 none
    static long channelEnd;
    static int channelLen = 10;
    static final String[] note = new String[3];   // the last refusal / cancel, in words
    static final long[] noteAt = new long[3];
    static long statusDueAt;               // ask for status at (0 = not planned)
    static int changes;                    // bumped on every reply (the bar redraws)

    private DfUiRecall() {
    }

    public static int index(String type) {
        for (int i = 0; i < 3; i++) if (TYPES[i].equals(type)) return i;
        return -1;
    }

    // ---- replies -----------------------------------------------------------------------------------------------------

    /** the machine part of a chat text ("[recall] status ...") or null */
    public static String machine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[recall] ");
        if (p < 0) return null;
        return text.substring(p + 9).trim();
    }

    /** one machine line at time now (ms) */
    public static void onLine(String line, long now) {
        String[] w = line.trim().split("\\s+");
        if (w.length == 0) return;
        changes++;
        if (w[0].equals("status")) {
            for (int i = 1; i < w.length; i++) {
                int eq = w[i].indexOf('=');
                if (eq < 0) continue;
                String k = w[i].substring(0, eq), v = w[i].substring(eq + 1);
                int t = index(k);
                if (t >= 0) {
                    int s = parseInt(v, 0);
                    if (t == HOUSE) hasHouse = s >= 0;
                    readyAt[t] = s > 0 ? now + s * 1000L : 0L;
                } else if (k.equals("channel")) {
                    if (v.equals("none")) {
                        channel = -1;
                    } else {
                        int c = v.indexOf(':');
                        int t2 = index(c > 0 ? v.substring(0, c) : v);
                        if (t2 >= 0) {
                            channel = t2;
                            channelEnd = now + parseInt(c > 0 ? v.substring(c + 1) : "0", 0) * 1000L;
                        }
                    }
                } else if (k.equals("cd")) {
                    String[] p = v.split(",");
                    for (int j = 0; j < 3 && j < p.length; j++) full[j] = Math.max(1, parseInt(p[j], full[j]));
                }
            }
            known = true;
            return;
        }
        int t = w.length > 1 ? index(w[1]) : -1;
        if (w[0].equals("start") && t >= 0) {
            channel = t;
            channelLen = Math.max(1, parseInt(w.length > 2 ? w[2] : "10", 10));
            channelEnd = now + channelLen * 1000L;
            note[t] = null;
        } else if (w[0].equals("done") && t >= 0) {
            if (channel == t) channel = -1;
            int cd = parseInt(w.length > 2 ? w[2] : "0", full[t]);
            readyAt[t] = cd > 0 ? now + cd * 1000L : 0L;
            note[t] = null;
            statusDueAt = now + 1500L;
        } else if (w[0].equals("cancel")) {
            if (t >= 0) {
                if (channel == t) channel = -1;
                note[t] = "Cancelled: " + cancelWords(w.length > 2 ? w[2] : "");
                noteAt[t] = now;
            } else {
                channel = -1;
            }
            statusDueAt = now + 1500L;
        } else if (w[0].equals("refused") && t >= 0) {
            String code = w.length > 2 ? w[2] : "";
            int n = parseInt(w.length > 3 ? w[3] : "0", 0);
            if (code.equals("cooldown") && n > 0) readyAt[t] = now + n * 1000L;
            if (code.equals("no-house")) hasHouse = false;
            note[t] = refusedWords(code, n);
            noteAt[t] = now;
            statusDueAt = now + 1500L;
        }
    }

    static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    public static String cancelWords(String r) {
        if (r.equals("moved")) return "you moved";
        if (r.equals("damage")) return "you took damage";
        if (r.equals("attack")) return "you attacked";
        if (r.equals("request")) return "you used a skill";
        if (r.equals("armed")) return "you drew a weapon or spell";
        if (r.equals("dead")) return "you died";
        if (r.equals("mounted")) return "you mounted";
        if (r.equals("swimming")) return "you are swimming";
        if (r.equals("climbing")) return "you are climbing";
        return r.length() == 0 ? "stopped" : r;
    }

    public static String refusedWords(String code, int n) {
        if (code.equals("cooldown")) return "Not ready yet - " + clock(n) + " left";
        if (code.equals("combat")) return "In combat - wait " + n + " s (no damage, weapon away)";
        if (code.equals("busy")) return "You are already recalling";
        if (code.equals("armed")) return "Sheathe your weapon or spell first";
        if (code.equals("dead")) return "Not while dead";
        if (code.equals("mounted")) return "Get off your mount first";
        if (code.equals("swimming")) return "Not while swimming";
        if (code.equals("climbing")) return "Not while climbing";
        if (code.equals("no-house")) return "You do not own a house";
        if (code.equals("no-destination")) return "No destination known (are you bound to a bindstone?)";
        if (code.equals("no-body")) return "Your character is not in the world yet";
        return "Refused: " + code;
    }

    // ---- for the buttons --------------------------------------------------------------------------------------------

    /** seconds of cooldown left at now (0 = ready) */
    public static int left(int t, long now) {
        return readyAt[t] <= now ? 0 : (int)((readyAt[t] - now + 999L) / 1000L);
    }

    /** cooldown progress 0..1 (1 = just started) for the sweep */
    public static float sweep(int t, long now) {
        int l = left(t, now);
        return l <= 0 ? 0f : Math.min(1f, l / (float)Math.max(1, full[t]));
    }

    public static boolean available(int t) {
        return t != HOUSE || hasHouse;
    }

    public static int channelLeft(long now) {
        return channel < 0 || channelEnd <= now ? 0 : (int)((channelEnd - now + 999L) / 1000L);
    }

    /** "3:30", "42:10", "1:00:00", "45" */
    public static String clock(int s) {
        if (s < 60) return String.valueOf(Math.max(0, s));
        int h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        String ss = (sec < 10 ? "0" : "") + sec;
        return h > 0 ? h + ":" + (m < 10 ? "0" : "") + m + ":" + ss : m + ":" + ss;
    }

    /** the six capitals by the game's race index (igs.Cv: 1 Alfar, 2 Dwarf, 3 Human, 4 Mahirim, 5 Mirdain, 6 Ork; recalls.md) */
    public static final String[] CAPITALS = {null, "Shoal", "Ymir's Tear", "Sanguine", "Red Moon", "Charybdis", "Flaming Skull"};

    public static String capitalName(int race) {
        return race >= 1 && race < CAPITALS.length ? CAPITALS[race] : null;
    }

    /**
     * The character's race as the client knows it: ltp.cqN() (SFClientStateInfo) keeps the character's resource type
     * (r_Human Male, r_Alfar Female ...), set when the character is assembled (cgk.notifyCharacterAssembled,
     * hBz.Fm(ecW)); igs.Cv maps it to the race index - the same lookup the client's own race-restricted item check
     * uses (atl: igs.bB(ltp.cqN().bQU(), ResourceType)). 0 = not known yet.
     */
    static int race() {
        try {
            return igs.Cv(ltp.cqN().bQU());
        } catch (Throwable t) {
            return 0;
        }
    }

    /** the tooltip's first line after the title */
    static String where(int t) {
        if (t == BIND) return "Takes you to your bindstone (where you are bound).";
        if (t == HOUSE) return "Takes you to your house.";
        String c = capitalName(race());
        return c != null ? "Recall to " + c + " (your capital)." : "Recall to your capital city.";
    }

    // ---- requests ---------------------------------------------------------------------------------------------------

    private static final java.util.LinkedList queue = new java.util.LinkedList();
    private static long nextSend;

    /** queue "!recall <what>" (bind / house / capital / status / cancel); sent 1.2 s apart by tick() */
    static void request(String what) {
        if (queue.contains(what)) return;
        queue.add(what);
    }

    /** every frame while the minimap is up: the queue and the planned status */
    static void tick(long now) {
        if (statusDueAt > 0 && now >= statusDueAt) {
            statusDueAt = 0;
            request("status");
        }
        if (queue.isEmpty() || now < nextSend) return;
        String what = (String)queue.removeFirst();
        nextSend = now + 1200L;
        try {
            amh.aHw.d("say '!recall " + what + "'", null, "");
            if (!what.equals("status")) dkh.c(3, "DfUiRecall", "request: !recall " + what);
        } catch (Throwable e) {
            dkh.c(4, "DfUiRecall", "request " + what + ": " + e);
        }
    }

    static void planStatus(long now, long delay) {
        long at = now + delay;
        if (statusDueAt == 0 || at < statusDueAt) statusDueAt = at;
    }

    /** a chat entry (em.a): true = it was a machine line (taken out of the chat) */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;                       // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) {
            String pm = portalMachine(e.bD);
            if (pm == null) pm = portalMachine(e.blY);
            if (pm == null && e.bma != null) {
                for (int i = 0; i < e.bma.length && pm == null; i++) pm = portalMachine(e.bma[i]);
            }
            if (pm == null) return false;
            if (!history) onPortalLine(pm, System.currentTimeMillis());
            return true;
        }
        if (!history) onLine(m, System.currentTimeMillis());
        return true;
    }

    // ---- [dungeon portals 2026-10-23, Source/notes/dungeon_portals.md] the portal channel shares the channel band ------
    // Server machine lines (DfPortal): "[portal] start <seconds> <portal name>", "[portal] cancel <reason>",
    // "[portal] done <portal name>". While it runs, channel == PORTAL and the minimap band reads "Entering <name>...".

    public static final int PORTAL = 3;
    static String portalName = "the portal";

    /** the machine part of a chat text ("[portal] start ...") or null */
    public static String portalMachine(String text) {
        if (text == null) return null;
        int p = text.indexOf("[portal] ");
        if (p < 0) return null;
        return text.substring(p + 9).trim();
    }

    public static void onPortalLine(String line, long now) {
        String[] w = line.trim().split("\\s+");
        if (w.length == 0) return;
        dkh.c(3, "DfPortal", "server: [portal] " + line.trim());   // [portal log 2026-11-01] the server's answer to F at a portal, in the client log
        changes++;
        if (w[0].equals("start")) {
            channel = PORTAL;
            channelLen = Math.max(1, parseInt(w.length > 1 ? w[1] : "20", 20));
            channelEnd = now + channelLen * 1000L;
            int first = 2;
            boolean inside = false;                       // "start <s> in|out <name>" (server rev 3); "start <s> <name>" before
            if (w.length > 3 && (w[2].equals("in") || w[2].equals("out"))) {
                inside = w[2].equals("out");
                first = 3;
            }
            StringBuilder n = new StringBuilder();
            for (int i = first; i < w.length; i++) n.append(i > first ? " " : "").append(w[i]);
            portalName = n.length() > 0 ? n.toString() : "the portal";
            portalLeaving = inside;
            DfUiPortalBar.start(portalName, channelLen, inside, now);   // the centre-screen bar
        } else if (w[0].equals("cancel")) {
            if (channel == PORTAL) channel = -1;
            DfUiPortalBar.cancel(w.length > 1 ? w[1] : "", now);
        } else if (w[0].equals("done")) {
            if (channel == PORTAL) channel = -1;
            DfUiPortalBar.done();
        }
    }

    static boolean portalLeaving;

    /** the band's text while a channel runs */
    public static String bandText() {
        if (channel == PORTAL) return (portalLeaving ? "Leaving " : "Entering ") + portalName + "...";
        String cap = capitalName(race());
        return "Recalling to " + (channel == 0 ? "the bindstone" : channel == 1 ? "your house" : cap != null ? cap : "your capital") + "...";
    }
}
