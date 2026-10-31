// override_ui (crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md): the model of the new crafting window (eba).
// Recipes, skill checks, success chance, "can make N" and the materials in the backpack all come from the game's own client
// crafting code (gft / euj / aur, the same calls the original crafting panel aut made). Crafting is the game's own request
// (bcc.a(skill, recipe, repeats): cgs ConfigType 16) - the server's crafting skill checks everything as before. The queue runs one
// series at a time: the next one is sent when the game shows no crafting skill running. Server helper "!craft" (DfCraft): bank
// counts, favourites, recent, stop a series after the current item, Prepare bag (quote / prepare). Its answers are "[craft] ..."
// machine lines (hidden by em).
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DfUiCraft {
    private DfUiCraft() {
    }

    // ---- server data ----------------------------------------------------------------------------------------------------
    static String city = "";
    static final List fav = new ArrayList();       // Integer res
    static final List recent = new ArrayList();    // Integer res
    static boolean prepareOn = false, bankLoaded = false;
    static long fee = 1000, deliveryFee = 2000;
    static final Map bank = new HashMap();         // Integer res -> Integer qty (all tabs)
    static final Map bankBuilding = new HashMap();
    static String[] quote;                         // the last "[craft] quote" fields
    static boolean quoteWanted;                    // the confirm panel is shown
    static String notice = "";
    static boolean noticeError;
    static long noticeAt;
    static volatile int version = 0;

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
        int k = s.indexOf("[craft] ");
        return k < 0 ? null : s.substring(k + 8).trim();
    }

    static long l(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    static String[] split(String s, char c) {
        List r = new ArrayList();
        int a = 0;
        for (int k = 0; k <= s.length(); k++) {
            if (k == s.length() || s.charAt(k) == c) {
                r.add(s.substring(a, k));
                a = k + 1;
            }
        }
        return (String[]) r.toArray(new String[r.size()]);
    }

    static void ints(String csv, List into) {
        into.clear();
        String[] f = split(csv, ',');
        for (int i = 0; i < f.length; i++) if (f[i].trim().length() > 0 && l(f[i]) > 0) into.add(new Integer((int) l(f[i])));
    }

    public static void onLine(String l) {
        if (l.startsWith("open ")) {
            String[] f = split(l.substring(5), '|');
            city = f.length > 0 ? f[0] : "";
            if (f.length > 1) ints(f[1], fav);
            if (f.length > 2) ints(f[2], recent);
            prepareOn = f.length > 3 && f[3].equals("1");
            if (f.length > 4) fee = l(f[4]);
            if (f.length > 5) deliveryFee = l(f[5]);
            bankBuilding.clear();
        } else if (l.startsWith("bank ")) {
            String[] f = split(l.substring(5), ',');
            for (int i = 0; i < f.length; i++) {
                int c = f[i].indexOf(':');
                if (c > 0) bankBuilding.put(new Integer((int) l(f[i].substring(0, c))), new Integer((int) l(f[i].substring(c + 1))));
            }
            return;
        } else if (l.startsWith("bankend")) {
            bank.clear();
            bank.putAll(bankBuilding);
            bankLoaded = true;
        } else if (l.startsWith("lists ")) {
            String[] f = split(l.substring(6), '|');
            if (f.length > 0) ints(f[0], fav);
            if (f.length > 1) ints(f[1], recent);
        } else if (l.startsWith("quote ")) {
            quote = split(l.substring(6), '|');
        } else if (l.startsWith("done ")) {
            String[] f = split(l.substring(5), '|');
            boolean ok = f.length > 2 && l(f[2]) > 0;
            say(f.length > 4 ? f[4] : l, !ok);
            if (ok) {
                quoteWanted = false;
                quote = null;
                requestOpen();   // the bank counts changed
            }
        } else if (l.startsWith("stopped ")) {
            say("The series stops after the current item.", false);
        } else if (l.startsWith("notice ")) {
            say(l.substring(7), true);
        } else return;
        version++;
    }

    static void say(String s, boolean error) {
        notice = s;
        noticeError = error;
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- requests -------------------------------------------------------------------------------------------------------
    static final LinkedList out = new LinkedList();
    static long lastSent = 0;

    static void send(String line) {
        if (line.length() > 195) line = line.substring(0, 195);
        String kind = line.indexOf(' ', 7) > 0 ? line.substring(0, line.indexOf(' ', 7)) : line;
        if (kind.equals("!craft open") || kind.equals("!craft quote")) {
            for (int k = out.size() - 1; k >= 0; k--) if (((String) out.get(k)).startsWith(kind)) out.remove(k);
        }
        out.add(line);
    }

    static void requestOpen() {
        StringBuilder b = new StringBuilder();
        bie[] s = stationSkills();
        for (int i = 0; i < s.length; i++) b.append(i > 0 ? "," : "").append(s[i].Type);
        send("!craft open " + (b.length() > 0 ? b.toString() : "0"));
    }

    static boolean isFav(int res) {
        return fav.contains(new Integer(res));
    }

    // ---- the station and its recipes --------------------------------------------------------------------------------------

    static amh game() {
        return amh.aHw;
    }

    /** the station's crafting skills the character has */
    static bie[] stationSkills() {
        try {
            bcc c = game().aHJ;
            if (!c.Is()) return new bie[0];
            bie[] all = c.It();
            List r = new ArrayList();
            for (int i = 0; i < all.length; i++) if (game().aHN.d(all[i]) != null) r.add(all[i]);
            return (bie[]) r.toArray(new bie[r.size()]);
        } catch (Throwable t) {
            return new bie[0];
        }
    }

    static aur station() {
        try {
            bcc c = game().aHJ;
            return c.Is() ? c.Iu() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static final class Recipe {
        bie skill;
        gft g;
        aur a;
        aax r;
        int res;
        String name;
        float rank = -1f;            // the game's Weapon Rank (weaponpropertylist SFWeaponRank, hsj.bwd fmy.ghU); -1 = none
        final Set cats = new HashSet();   // Integer: every category node above it
    }

    static final class Node {
        int type;
        String name;
        final List kids = new ArrayList();
        int count;
        int depth;
    }

    static int builtSkill = -1, builtStation = -1;
    static final List recipes = new ArrayList();
    static Node tree;

    static String display(String n) {
        if (n == null) return "?";
        return n.startsWith("r_") ? n.substring(2) : n;
    }

    static String nameOf(inm a) {
        try {
            String s = a.aDl().h();
            if (s != null && s.length() > 0) return s;
        } catch (Throwable t) {
            // below
        }
        return display(hsj.bvJ().getName(a.Type));
    }

    static String resName(int res) {
        try {
            return nameOf(aur.gb(res));
        } catch (Throwable t) {
            return display(hsj.bvJ().getName(res));
        }
    }

    /** the recipes of one skill at this station (the original panel's walk: euj.c roots, aur children, aur.eo(skill) recipes) */
    static void build(bie skill) {
        aur ws = station();
        int wst = ws == null ? 0 : ws.Type;
        if (skill.Type == builtSkill && wst == builtStation && tree != null) return;
        builtSkill = skill.Type;
        builtStation = wst;
        recipes.clear();
        Node root = new Node();
        root.type = 0;
        root.name = "All recipes";
        tree = root;
        gft g = game().aHN.d(skill);
        if (g == null || ws == null) return;
        int[] roots = euj.c(skill.Type, wst, true);
        if (roots == null) return;
        int st = g.bdE().gQ();
        Map ranks = hsj.bwd();
        for (int i = 0; i < roots.length; i++) {
            aur a = aur.gb(roots[i]);
            walk(a, root, new ArrayList(), skill, g, st, ranks, 0);
        }
        root.count = recipes.size();
        Collections.sort(recipes, new Comparator() {
            public int compare(Object x, Object y) {
                return ((Recipe) x).name.compareToIgnoreCase(((Recipe) y).name);
            }
        });
    }

    static void walk(aur a, Node into, List path, bie skill, gft g, int st, Map ranks, int depth) {
        if (a == null || depth > 12) return;
        if (a.bHi() == null) {
            aax r = a.eo(st);
            if (r == null) return;
            Recipe x = new Recipe();
            x.skill = skill;
            x.g = g;
            x.a = a;
            x.r = r;
            x.res = a.Type;
            x.name = nameOf(a);
            try {
                Object f = ranks == null ? null : ranks.get(hsj.bvJ().getName(a.Type));
                if (f instanceof fmy) x.rank = ((fmy) f).ghU;
            } catch (Throwable t) {
                // no rank
            }
            x.cats.addAll(path);
            recipes.add(x);
            return;
        }
        Node n = new Node();
        n.type = a.Type;
        n.name = nameOf(a);
        n.depth = depth;
        List p2 = new ArrayList(path);
        p2.add(new Integer(a.Type));
        int before = recipes.size();
        for (aur c = (aur) a.bHi(); c != null; c = (aur) c.bHj()) walk(c, n, p2, skill, g, st, ranks, depth + 1);
        n.count = recipes.size() - before;
        if (n.count > 0) into.kids.add(n);
    }

    static Recipe find(int res) {
        for (int i = 0; i < recipes.size(); i++) if (((Recipe) recipes.get(i)).res == res) return (Recipe) recipes.get(i);
        return null;
    }

    // ---- per recipe numbers (the game's client crafting code) -------------------------------------------------------------

    static boolean unlocked(Recipe x) {
        try {
            return x.g.c(x.a);
        } catch (Throwable t) {
            return false;
        }
    }

    /** ingredients incl. the tool at [0] (euj.n) */
    static hou[] ingredients(Recipe x) {
        try {
            hou[] h = x.g.e(x.r);
            return h == null ? new hou[0] : h;
        } catch (Throwable t) {
            return new hou[0];
        }
    }

    /** how many of each the backpack holds (euj.l) */
    static int[] have(Recipe x) {
        try {
            int[] h = x.g.c(x.r);
            return h == null ? new int[0] : h;
        } catch (Throwable t) {
            return new int[0];
        }
    }

    static int canMake(Recipe x) {
        hou[] in = ingredients(x);
        int[] h = have(x);
        if (in.length == 0 || h.length != in.length) return 0;
        if (in[0] != null && h[0] < Math.max(1, in[0].jW)) return 0;   // no tool
        int n = Integer.MAX_VALUE;
        for (int i = 1; i < in.length; i++) if (in[i] != null && in[i].jW > 0) n = Math.min(n, h[i] / in[i].jW);
        return n == Integer.MAX_VALUE ? 0 : n;
    }

    static int bankOf(int res) {
        Integer q = (Integer) bank.get(new Integer(res));
        return q == null ? 0 : q.intValue();
    }

    /** the skill the recipe checks (UseInCraftingCheck), else the first required skill: "Weaponsmithing 50" */
    static jhw mainSkill(Recipe x) {
        jhw[] s = x.r.rp();
        if (s == null || s.length == 0) return null;
        for (int i = 0; i < s.length; i++) if (s[i].jAE) return s[i];
        return s[0];
    }

    static String skillName(int type) {
        try {
            return nameOf(bie.hP(type));
        } catch (Throwable t) {
            return display(hsj.bvK().getName(type));
        }
    }

    static String needText(Recipe x) {
        jhw s = mainSkill(x);
        return s == null ? "" : skillName(s.SkillType) + " " + fmt(s.SkillLevel);
    }

    static String fmt(double d) {
        if (Math.abs(d - Math.round(d)) < 0.001) return Long.toString(Math.round(d));
        return String.valueOf(Math.round(d * 10) / 10.0);
    }

    /** "R4" for Weapon Rank 40 (rank / 10), "R6.5" for 65 */
    static String rankLabel(float v) {
        return v < 0 ? "-" : "R" + fmt(v / 10.0);
    }

    // ---- the craft queue ----------------------------------------------------------------------------------------------------

    static final class Job {
        bie skill;
        aur a;
        gft g;
        int res, qty, started;
        String name;
        boolean sent, seenActive, stopping;
        long sentAt, idleSince;
        double lastStart = -1;
    }

    static final List queue = new ArrayList();
    static final int CHUNK = 100;   // the original window's spinner limit per request
    static long lastEnd = 0;

    static void enqueue(Recipe x, int qty) {
        if (x == null || qty <= 0) return;
        while (qty > 0) {
            Job j = new Job();
            j.skill = x.skill;
            j.a = x.a;
            j.g = x.g;
            j.res = x.res;
            j.name = x.name;
            j.qty = Math.min(CHUNK, qty);
            qty -= j.qty;
            queue.add(j);
        }
        version++;
    }

    static boolean active() {
        try {
            return game().aHJ.Iy();
        } catch (Throwable t) {
            return false;
        }
    }

    static void cancel(int i) {
        if (i < 0 || i >= queue.size()) return;
        Job j = (Job) queue.get(i);
        if (j.sent) {
            if (!j.stopping) send("!craft stop " + j.skill.Type);
            j.stopping = true;
            say("Stopping after the current item...", false);
        } else queue.remove(i);
        version++;
    }

    /** current item progress 0..1 of the running series (gft start / end times against the game clock) */
    static double progress(bcs ud) {
        try {
            if (queue.isEmpty()) return 0;
            Job j = (Job) queue.get(0);
            if (!j.sent || !active()) return 0;
            double a = j.g.bdF(), b = j.g.bdG(), now = ud.JP.auk();
            if (b <= a) return 0;
            return Math.max(0, Math.min(1, (now - a) / (b - a)));
        } catch (Throwable t) {
            return 0;
        }
    }

    static void runQueue(long now) {
        bcc c;
        try {
            c = game().aHJ;
        } catch (Throwable t) {
            return;
        }
        if (!c.Is()) {   // left the station: the session (and any series) ended
            if (!queue.isEmpty()) {
                queue.clear();
                version++;
            }
            return;
        }
        if (queue.isEmpty()) return;
        Job j = (Job) queue.get(0);
        boolean act = c.Iy();
        if (!j.sent) {
            if (act || now - lastEnd < 500) return;
            c.a(j.skill, j.a, j.qty - 1);
            j.sent = true;
            j.sentAt = now;
            send("!craft recent " + j.res);
            version++;
            return;
        }
        if (act) {
            j.seenActive = true;
            j.idleSince = 0;
            double st = j.g.bdF();
            if (st != j.lastStart && st > 0) {
                j.lastStart = st;
                j.started = Math.min(j.qty, j.started + 1);
                version++;
            }
            return;
        }
        if (!j.seenActive) {
            if (now - j.sentAt > 6000) {
                queue.remove(0);
                lastEnd = now;
                say(j.name + ": the crafting did not start (materials, tool or skill - see the chat).", true);
            }
            return;
        }
        if (j.idleSince == 0) j.idleSince = now;
        if (now - j.idleSince > 1500) {
            queue.remove(0);
            lastEnd = now;
            say(j.name + ": series finished (" + j.started + " of " + j.qty + " attempted).", false);
        }
    }

    // ---- frame --------------------------------------------------------------------------------------------------------------

    static void frame(bcs ud) {
        long now = System.currentTimeMillis();
        try {
            runQueue(now);
        } catch (Throwable t) {
            log("queue: " + t);
        }
        if (!out.isEmpty() && now - lastSent > 600L) {
            try {
                amh a = amh.aHw;
                if (a != null) {
                    String l = (String) out.removeFirst();
                    a.d("say '" + l + "'", null, "");
                    lastSent = now;
                }
            } catch (Throwable t) {
                log("send: " + t);
            }
        }
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfCraft", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
