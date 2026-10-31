// override_ui (skill extensions window 2026-10-24, Source/notes/skill_extensions.md "Picking extensions"): the model of the
// Skill Extensions window (DfUiSkillExtWindow). The server is the authority (DfSkillExt, "!ext"): it sends the character's
// extensions as "[ext] ..." machine lines (hidden from the chat, like [voice]) and checks / applies every change with the
// game's own add / remove paths. Here: parse those lines, keep the player's pending picks until the server has them, and build
// the request lines. Pure logic apart from the chat hooks (the simulator Source/tools/ui_sim tests it headless).
// [2026-10-28 toggles] a click on the lit choice switches it OFF (None), a click on another switches to it, and the change is
// sent to the server at once (toggle(); Apply only re-sends what the server refused, e.g. with a weapon out).
// [2026-10-28 client mirror] every server snapshot ("end") is mirrored into the client's own skill set (kcf: syncLocal()): the
// game's client learns extensions only through creature-state properties, and a pick persisted from an earlier session never
// reached this client after a relog (the Double Jump gate imb.c -> dll.atA().d(DOUBLE_JUMP) read an empty set: "[DF64 jump]
// DoubleJump on weapon NO" while the server listed [Double Jump]). The list is also requested once ~4 s after every login /
// zone load (new GUI), so the mirror is filled without opening the window. The server stays the authority: the mirror only
// ever copies what the server listed.
//
//   [ext] begin price=<0|1> cooldown=<s> left=<s> n=<skills>
//   [ext] skills <id>|<kind>|<group>.<ordinal>.<mana %>.<lock 0|1>.<price>.<picked 0|1>,...|<label>;...
//   [ext] end <lockout 0|1>
//   [ext] notice <text>
// requests (hidden chat lines, ~1 a second): "!ext list", "!ext apply <id>:<group>:<ordinal|->,..." (< 200 characters each).
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.object.skill.util.SFSkillExtension$ExtensionType;

public final class DfUiSkillExt {
    private DfUiSkillExt() {
    }

    /** the game's SFSkillExtension$ExtensionType order */
    static final String[] NAMES = {"Jump Shot", "Increased Damage", "Increased Velocity", "Increased Distance", "Aquatic Shot",
        "Efficient Archery", "Destroyer", "Double Jump", "Guardsman", "Indestructible", "Mage Hunter", "Mage Killer", "Mana Shield",
        "Master Scout", "Side Step", "Unfazed"};
    static final int JUMP = 0;
    public static final String LOCK_TEXT = "Locks Air, Arcane, Earth, Fire, Water and Necromancy magic";

    /** one plain line per extension (what the 1048 code does: notes/skill_extensions.md "What each extension does") */
    public static String describe(int ord, boolean spell) {
        switch (ord) {
            case 0: return spell ? "Start this spell while in the air (jumping during a cast is free for everyone here)."
                                 : "Start drawing your bow while in the air (jumping during a draw is free for everyone here).";
            case 1: return spell ? "This spell does 10% more damage." : "Thrown weapons do 10% more damage.";
            case 2: return spell ? "This spell's missile flies 40% faster." : "Thrown weapons fly 40% faster.";
            case 3: return spell ? "This spell's missile flies twice as far." : "Thrown weapons fly twice as far.";
            case 4: return "Shoot your bow under water.";
            case 5: return "Each bow shot costs 1 stamina less.";
            case 6: return "+40% melee damage against players holding a magic staff.";
            case 7: return "Press jump again in the air for a second jump (melee weapon out, 3 s cooldown).";
            case 8: return "Parrying costs 75% less stamina.";
            case 9: return "+7 to all magic protections and +10 max health while a melee weapon is out.";
            case 10: return "+3 to all magic protections and +10 max health while a bow is out.";
            case 11: return "+20% arrow damage against players holding a magic staff.";
            case 12: return "With a bow out, 15% of the damage you take comes off your mana instead.";
            case 13: return "With a bow out you see target information 15 m farther.";
            case 14: return "Double-tap a direction key on the ground to dash that way (melee weapon out, 0.8 s cooldown).";
            case 15: return "Hits drain 50% less of your stamina while a melee weapon is out.";
            default: return "";
        }
    }

    public static String name(int ord) {
        return ord >= 0 && ord < NAMES.length ? NAMES[ord] : "Extension " + ord;
    }

    /** a group's heading on the window */
    public static String groupTitle(String kind, int group, int groups) {
        if (groups <= 1) return "Pick one";
        if (kind.equals("melee")) return group == 1 ? "Fighting - pick one" : "Movement - pick one";
        if (kind.equals("archery")) return group == 1 ? "Bow - pick one" : "Technique - pick one";
        return "Group " + group + " - pick one";
    }

    public static final class Opt {
        public int group, ord, mana, price;
        public boolean lock, picked;
    }

    public static final class Skill {
        public int id;
        public String kind, label;
        public final List opts = new ArrayList();   // Opt

        public boolean spell() {
            return "spell".equals(this.kind);
        }

        /** group numbers in order (1, 2) */
        public int[] groups() {
            int max = 0;
            for (int i = 0; i < this.opts.size(); i++) max = Math.max(max, ((Opt) this.opts.get(i)).group);
            List l = new ArrayList();
            for (int g = 1; g <= max; g++) {
                for (int i = 0; i < this.opts.size(); i++) {
                    if (((Opt) this.opts.get(i)).group == g) {
                        l.add(Integer.valueOf(g));
                        break;
                    }
                }
            }
            int[] r = new int[l.size()];
            for (int i = 0; i < r.length; i++) r[i] = ((Integer) l.get(i)).intValue();
            return r;
        }

        public List opts(int group) {
            List l = new ArrayList();
            for (int i = 0; i < this.opts.size(); i++) if (((Opt) this.opts.get(i)).group == group) l.add(this.opts.get(i));
            return l;
        }

        /** the server's pick of that group (ordinal) or -1 */
        public int picked(int group) {
            for (int i = 0; i < this.opts.size(); i++) {
                Opt o = (Opt) this.opts.get(i);
                if (o.group == group && o.picked) return o.ord;
            }
            return -1;
        }

        public Opt opt(int ord) {
            for (int i = 0; i < this.opts.size(); i++) if (((Opt) this.opts.get(i)).ord == ord) return (Opt) this.opts.get(i);
            return null;
        }

        /** [2026-10-28] the server's picks of every group, sorted ordinals (what the client's skill set should hold) */
        public int[] pickedOrdinals() {
            List l = new ArrayList();
            for (int i = 0; i < this.opts.size(); i++) if (((Opt) this.opts.get(i)).picked) l.add(Integer.valueOf(((Opt) this.opts.get(i)).ord));
            int[] r = new int[l.size()];
            for (int i = 0; i < r.length; i++) r[i] = ((Integer) l.get(i)).intValue();
            java.util.Arrays.sort(r);
            return r;
        }
    }

    // ---- state ---------------------------------------------------------------------------------------------------------

    public static final List skills = new ArrayList();   // Skill, server order (melee, archery, thrown, spells by name)
    static final List building = new ArrayList();
    public static boolean loaded, priceOn, lockout;
    public static int cooldown, cooldownLeft;
    public static String notice = "";
    public static long noticeAt;
    /** "<id>:<group>" -> ordinal or -1 (= none): the player's choice not applied yet */
    public static final Map pending = new HashMap();
    public static int version;   // bumped on every server snapshot / notice (the window refreshes)
    public static long askedAt;
    static final LinkedList queue = new LinkedList();
    static long lastSent;
    /** [2026-10-28] when to ask for the list by itself (after a login / zone load), 0 = nothing due */
    static long askAt;
    /** [2026-10-28] a server snapshot arrived: mirror it into the client's skill set on the next frame (game thread) */
    static boolean syncWanted;
    /** [2026-10-28] what the last mirror did (for the window / the simulator): skills changed, -1 = no player object */
    public static int lastSync;

    public static void reset() {
        skills.clear();
        building.clear();
        pending.clear();
        queue.clear();
        loaded = false;
        notice = "";
        version++;
    }

    // ---- server lines --------------------------------------------------------------------------------------------------

    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;                    // only server notifications, never a player's chat line
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[ext] ");
        return k < 0 ? null : s.substring(k + 6).trim();
    }

    /** one machine line without "[ext] " (public: the simulator feeds it) */
    public static void onLine(String l) {
        if (l.startsWith("begin")) {
            building.clear();
            priceOn = key(l, "price", 0) == 1;
            cooldown = key(l, "cooldown", 0);
            cooldownLeft = key(l, "left", 0);
        } else if (l.startsWith("skills ")) {
            String[] entries = l.substring(7).split(";");
            for (int i = 0; i < entries.length; i++) {
                Skill s = parseSkill(entries[i]);
                if (s != null) building.add(s);
            }
        } else if (l.startsWith("end")) {
            skills.clear();
            skills.addAll(building);
            building.clear();
            lockout = l.trim().endsWith("1");
            loaded = true;
            // pending picks the server now has (or that no longer exist) are dropped
            for (Iterator it = pending.entrySet().iterator(); it.hasNext();) {
                Map.Entry en = (Map.Entry) it.next();
                String[] k = ((String) en.getKey()).split(":");
                Skill s = skill(Integer.parseInt(k[0]));
                if (s == null || s.picked(Integer.parseInt(k[1])) == ((Integer) en.getValue()).intValue()) it.remove();
            }
            syncWanted = true;
            version++;
        } else if (l.startsWith("notice ")) {
            notice = l.substring(7).trim();
            noticeAt = System.currentTimeMillis();
            version++;
        }
    }

    static int key(String l, String k, int def) {
        String[] w = l.split("\\s+");
        for (int i = 0; i < w.length; i++) {
            if (w[i].startsWith(k + "=")) {
                try {
                    return Integer.parseInt(w[i].substring(k.length() + 1));
                } catch (NumberFormatException e) {
                    return def;
                }
            }
        }
        return def;
    }

    static Skill parseSkill(String e) {
        String[] f = e.split("\\|", 4);
        if (f.length < 4) return null;
        try {
            Skill s = new Skill();
            s.id = Integer.parseInt(f[0].trim());
            s.kind = f[1].trim();
            s.label = f[3].trim();
            String[] os = f[2].split(",");
            for (int i = 0; i < os.length; i++) {
                String[] q = os[i].split("\\.");
                if (q.length < 6) continue;
                Opt o = new Opt();
                o.group = Integer.parseInt(q[0]);
                o.ord = Integer.parseInt(q[1]);
                o.mana = Integer.parseInt(q[2]);
                o.lock = q[3].equals("1");
                o.price = Integer.parseInt(q[4]);
                o.picked = q[5].equals("1");
                if (s.label.length() == 0 || s.label.toLowerCase().indexOf("rise of agon") >= 0) s.label = "Skill " + s.id;
                s.opts.add(o);
            }
            return s.opts.isEmpty() ? null : s;
        } catch (NumberFormatException x) {
            return null;
        }
    }

    public static Skill skill(int id) {
        for (int i = 0; i < skills.size(); i++) if (((Skill) skills.get(i)).id == id) return (Skill) skills.get(i);
        return null;
    }

    /** the skills of one tab: "melee", "archery", "thrown", "spell" (anything else = other) */
    public static List of(String kind) {
        List l = new ArrayList();
        for (int i = 0; i < skills.size(); i++) if (((Skill) skills.get(i)).kind.equals(kind)) l.add(skills.get(i));
        return l;
    }

    // ---- the player's choice -------------------------------------------------------------------------------------------

    /** what the window shows as chosen for that group: the pending choice, else the server's pick (-1 = none) */
    public static int shown(Skill s, int group) {
        Integer p = (Integer) pending.get(s.id + ":" + group);
        return p != null ? p.intValue() : s.picked(group);
    }

    public static boolean changed(Skill s, int group) {
        return pending.containsKey(s.id + ":" + group);
    }

    /** choose ord (-1 = none) for the group; choosing the server's pick again drops the pending change.
     *  [2026-10-28] returns true when the choice already was the server's pick with nothing pending (a click that changes
     *  nothing): the window then says so instead of staying silent. */
    public static boolean choose(Skill s, int group, int ord) {
        String k = s.id + ":" + group;
        if (s.picked(group) == ord) return pending.remove(k) == null;
        pending.put(k, Integer.valueOf(ord));
        return false;
    }

    /** the "already your pick" line for a click that changed nothing */
    public static String alreadyText(Skill s, int ord) {
        return "Already your pick: " + (ord < 0 ? "None" : name(ord)) + (s.spell() ? " for " + s.label : "") + " - nothing to apply.";
    }

    /** [2026-10-28] a toggle click on the window: the lit choice goes OFF (None), any other choice goes ON, and the change is
     *  sent to the server at once (the server checks it and answers with a fresh list; a refused change stays pending for
     *  Apply). Returns the notice to show ("" = sent). */
    public static String toggle(Skill s, int group, int ord) {
        int cur = shown(s, group);
        int target = ord >= 0 && cur == ord ? -1 : ord;
        if (choose(s, group, target)) return alreadyText(s, target);
        if (pending.isEmpty()) return "";                       // the click only undid a choice the server never got
        apply();
        return notice;
    }

    /** the ordinal the toggle click would ask for (the window's simulator checks it): -1 = off */
    public static int toggleTarget(Skill s, int group, int ord) {
        return ord >= 0 && shown(s, group) == ord ? -1 : ord;
    }

    public static int changes() {
        return pending.size();
    }

    public static void undo() {
        pending.clear();
    }

    /** the gold the pending picks cost (price on only) */
    public static int cost() {
        if (!priceOn) return 0;
        int c = 0;
        for (Iterator it = pending.entrySet().iterator(); it.hasNext();) {
            Map.Entry en = (Map.Entry) it.next();
            int ord = ((Integer) en.getValue()).intValue();
            Skill s = skill(Integer.parseInt(((String) en.getKey()).split(":")[0]));
            Opt o = s == null || ord < 0 ? null : s.opt(ord);
            if (o != null) c += o.price;
        }
        return c;
    }

    /** true when the pending picks (with the kept server picks) would lock magic */
    public static boolean wouldLock() {
        for (int i = 0; i < skills.size(); i++) {
            Skill s = (Skill) skills.get(i);
            int[] g = s.groups();
            for (int k = 0; k < g.length; k++) {
                int ord = shown(s, g[k]);
                Opt o = ord < 0 ? null : s.opt(ord);
                if (o != null && o.lock) return true;
            }
        }
        return false;
    }

    /** the apply request lines for the pending picks, each under 200 characters */
    public static List applyLines() {
        List out = new ArrayList();
        StringBuilder b = new StringBuilder();
        List keys = new ArrayList(pending.keySet());
        java.util.Collections.sort(keys);
        for (int i = 0; i < keys.size(); i++) {
            String k = (String) keys.get(i);
            int ord = ((Integer) pending.get(k)).intValue();
            String e = k + ":" + (ord < 0 ? "-" : String.valueOf(ord));
            if (b.length() > 0 && "!ext apply ".length() + b.length() + 1 + e.length() > 190) {
                out.add("!ext apply " + b);
                b.setLength(0);
            }
            b.append(b.length() > 0 ? "," : "").append(e);
        }
        if (b.length() > 0) out.add("!ext apply " + b);
        return out;
    }

    // ---- requests (hidden chat lines, ~1 a second) -------------------------------------------------------------------

    public static void requestList() {
        askedAt = System.currentTimeMillis();
        send("!ext list");
    }

    public static void apply() {
        List l = applyLines();
        for (int i = 0; i < l.size(); i++) send((String) l.get(i));
        notice = l.isEmpty() ? "Nothing to apply." : "Sending to the server...";
        noticeAt = System.currentTimeMillis();
        version++;
    }

    // ---- [2026-10-28] the client's own skill set mirrors the server's picks -----------------------------------------------

    /** copies the server's picks (the last snapshot) into the client's skill manager (kcf) with the game's own client-side
     *  add / remove paths (kcf.e / kcf.b: the ones the creature-state properties use), and refreshes the extensions of the
     *  weapon in hand (drx.k does that only at the next draw). Returns the number of skills changed, -1 without a player. */
    public static int syncLocal() {
        lastSync = -1;
        maa m = DfAim.mover();
        if (m == null) return -1;
        drx d = m.dy();
        if (d == null) return -1;
        kcf k = d.aty();
        if (k == null) return -1;
        int changed = 0;
        for (int i = 0; i < skills.size(); i++) {
            Skill s = (Skill) skills.get(i);
            int[] want = s.pickedOrdinals();
            efc cur = (efc) k.bWS().get(Integer.valueOf(s.id));
            int[] have = cur == null || cur.fil == null ? new int[0] : new int[cur.fil.length];
            for (int j = 0; j < have.length; j++) have[j] = cur.fil[j].ordinal();
            java.util.Arrays.sort(have);
            if (java.util.Arrays.equals(have, want)) continue;
            try {
                if (have.length > 0 && have.length <= 2) k.b(s.id, (SFSkillExtension$ExtensionType[]) cur.fil.clone());
                if (want.length > 0) k.e(s.id, want);
                changed++;
                log("mirror: " + s.label + " (" + s.id + ") " + ords(have) + " -> " + ords(want));
            } catch (Throwable t) {
                log("mirror: " + s.label + " (" + s.id + "): " + t);
            }
        }
        try {
            imm w = d.atA();
            if (w != null && w.bGo()) w.iXp = k.Gv(w.fmA);   // the weapon in hand sees the new set now, not at the next draw
        } catch (Throwable t) {
            log("mirror: weapon in hand: " + t);
        }
        lastSync = changed;
        if (changed > 0 || DfJumpTrace.ON) DfJumpTrace.out("skill set mirrored from the server: " + changed + " skill(s) changed, "
                + skills.size() + " listed | " + DfJumpTrace.skillSet(m));
        return changed;
    }

    static String ords(int[] a) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) b.append(i > 0 ? ", " : "").append(name(a[i]));
        return b.append("]").toString();
    }

    static void send(String line) {
        if (!queue.contains(line)) queue.add(line);
    }

    /** every frame (DfUiVoiceHud): hooks the window key, sends queued lines 1.2 s apart */
    static void frame(bcs ud) {
        hook(ud);
        DfJumpTrace.frame();   // [2026-10-28] Double Jump trace (x64 client only by default; reads, never changes anything)
        long now = System.currentTimeMillis();
        if (syncWanted) {
            syncWanted = false;
            try {
                syncLocal();
            } catch (Throwable t) {
                log("mirror: " + t);
            }
        }
        if (askAt > 0 && now >= askAt) {
            askAt = 0;
            requestList();
        }
        if (!queue.isEmpty() && now - lastSent > 1200L) {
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

    // ---- the window key (fti.dfSkillExt "Skill Extensions", default K, rebindable in Options > Input) ----------------

    static bcs ud;
    static amh hookedOn;

    static final fak KEY = new fak() {
        public void a(cef action, boolean down) {
            if (!down || DfTextFocus.active() || DfUiSkillExt.ud == null) return;
            DfUiSkillExtWindow.toggle(DfUiSkillExt.ud);
        }
    };

    /** [audit3 L2-03] the login the state belongs to: a new login key (hip.OO) = another character, so the list and
     *  the unapplied picks of the previous one are dropped (reset() had no caller). A zone load re-creates the GUI
     *  (a new amh) but keeps the login key, so unapplied picks survive it, as the window's hint promises. */
    static String stateFor;

    static void hook(bcs u) {
        String login = hip.OO == null ? "" : hip.OO;
        if (stateFor != null && !login.equals(stateFor)) {
            log("new login: dropping the previous character's list and " + pending.size() + " unapplied pick(s)");
            reset();
        }
        stateFor = login;
        ud = u;
        amh a = amh.aHw;
        if (a != null && a != hookedOn) {
            hookedOn = a;
            askAt = System.currentTimeMillis() + 4000L;   // [2026-10-28] a new GUI (login / zone load): ask for the list by itself
            try {
                a.gN.a(true, fti.dfSkillExt, KEY);
            } catch (Throwable t) {
                log("key hook: " + t);
            }
        }
    }

    /** the key's label for the window ("K", "not bound") */
    public static String keyLabel() {
        try {
            amh a = amh.aHw;
            String b = a == null || a.cM() == null ? "" : hlw.binding(a.cM(), fti.dfSkillExt);
            return b == null || b.length() == 0 ? "not bound" : DfUiKeys.label(b);
        } catch (Throwable t) {
            return "K";
        }
    }

    /** "/ext" (DfUiChatRoute) */
    static boolean isCommand(String line) {
        if (line == null) return false;
        String t = line.trim().toLowerCase();
        return t.equals("ext") || t.equals("extensions") || t.equals("skillext");
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfSkillExt", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }
}
