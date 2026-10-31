/*
 * [skill extensions window 2026-10-24, notes/skill_extensions.md "Picking extensions"] The player command "!ext" (default package,
 * game classes): list a character's skill extensions and set / clear his picks, for the New UI "Skill Extensions" window (and
 * typed by any client). In the original game players bought them at an SFInteractionSkillExtension vendor; none exists in our
 * world, so this replaces the vendor. Every rule is the game's:
 *   - what a skill offers = the game's data (lji.Lc = gamelogicinfo/skillextensions.xml); the character must have that skill (or,
 *     for a category like s_Melee Skills, a skill under it);
 *   - one pick per group (efc.a: melee 1 = Destroyer / Guardsman / Indestructible / Unfazed, 2 = Double Jump / Side Step;
 *     archery 1 = Aquatic Shot / Mage Hunter / Master Scout, 2 = Jump Shot / Mage Killer / Mana Shield; thrown and every spell:
 *     one group = one pick);
 *   - add = kcf.c(efc) (it replaces the pick of the same group), remove = kcf.b(skill, {type}): the buy / sell paths of the game's
 *     own vendor handler beo.a(jde), so replication, the SKILL_EXTENSIONS persistence category, the max-mana costs and the magic
 *     lockout (fwz) behave exactly as the game.
 * Refused while dead or with a weapon / spell out (the vendor never saw that; the game's "weapon out" effects - Indestructible's
 * protections - are only re-evaluated on the next draw, so a change with a weapon out could leave them up).
 *
 * Price and change cooldown: file data/skill_extensions.properties (re-read every 10 s; -Ddfhost.ext.file), or -Ddfhost.ext.<key>:
 *   price=off|on    on = the game's vendor prices (skillextensions.xml Price, gold from the backpack, the game's gold removal)
 *   cooldown=0      seconds between two changes of one character (0 = off; kept in memory for a server run)
 * Defaults: free, no cooldown (owner 2026-10-24).
 *
 * Normalizing: an extension the game's data does not define on that skill (the old max-out's Side Step on s_Weapon Skills) is
 * removed through the game's remove path - every online character once per server run (tick) and at every max-out.
 *
 * Machine lines (NOTIFICATION_GENERIC, "[ext] ..."), after "!ext list" and after every change:
 *   [ext] begin price=<0|1> cooldown=<s> left=<s> n=<skills>
 *   [ext] skills <id>|<kind>|<opts>|<label>;...      kind melee/archery/thrown/spell; opts <group>.<ordinal>.<mana %>.<lock 0|1>.<price>.<picked 0|1>,...
 *   [ext] end <lockout 0|1>
 *   [ext] notice <text>
 * Client -> server: "!ext list", "!ext apply <skillId>:<group>:<ordinal|->,..." (all checked first, then applied in order),
 * typed: "!ext", "!ext set <melee|archery|thrown|spell name> <extension>", "!ext clear <skill>".
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$BlockingGroupTypes;
import spenefett.gamelogic.framework.object.skill.util.SFSkillExtension$ExtensionType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;

public final class DfSkillExt {
    private DfSkillExt() {
    }

    static final String[] DETAILS = {
        "Skill extensions (the game's vendor upgrades) - the Skill Extensions window of the New UI (key K) uses this.",
        "!ext = your picks; !ext set <melee|archery|thrown|spell name> <extension> ; !ext clear <skill>",
        "One pick per group: melee (Destroyer/Guardsman/Indestructible/Unfazed) + (Double Jump/Side Step), archery",
        "(Aquatic Shot/Mage Hunter/Master Scout) + (Jump Shot/Mage Killer/Mana Shield), thrown and each spell: one.",
        "Destroyer, Indestructible, Mage Hunter, Mage Killer lock Air, Arcane, Earth, Fire, Water and Necromancy magic."};

    static String file = System.getProperty("dfhost.ext.file", "../skill_extensions.properties");
    static volatile boolean price = "on".equalsIgnoreCase(System.getProperty("dfhost.ext.price", "off"));
    static volatile int cooldown = intProp("dfhost.ext.cooldown", 0);
    static long fileStamp = -1, nextFileCheck = 0, nextScan = 0;
    static final Map<Integer, Long> lastChange = new HashMap<Integer, Long>();
    static final Set<Integer> normalized = new HashSet<Integer>();
    static int listed = 0, changes = 0, refusals = 0, removedBypass = 0;
    static boolean registered = false;

    static int intProp(String k, int def) {
        try {
            return Integer.parseInt(System.getProperty(k, String.valueOf(def)).trim());
        } catch (Throwable e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ hooks (dfhost.ChatCommandRelay: resolve + GL tick)

    /** registers "!ext" in DfChatCommands (the gld needs it to route the line, the GameLogic to run it) */
    public static synchronized void register() {
        if (registered) return;
        registered = true;
        DfChatCommands.register("ext", "[list | set <skill> <extension> | clear <skill>]", "skill extensions: your picks (the Skill Extensions window, key K)",
                DETAILS, DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
    }

    /** GameLogic game thread, every tick */
    public static void tick() {
        try {
            tick0();
        } catch (Throwable e) {
            log("tick: " + e);
        }
    }

    static void tick0() {
        long now = System.currentTimeMillis();
        if (now >= nextFileCheck) {
            nextFileCheck = now + 10000;
            readConfig();
        }
        if (now >= nextScan) {
            nextScan = now + 15000;
            for (beo b : onlineBodies()) {
                Integer m = Integer.valueOf(b.getGUID().getObjectSpaceGUID());
                if (normalized.contains(m)) continue;
                normalized.add(m);
                try {
                    normalize(b);
                } catch (Throwable e) {
                    log("normalize failed for " + who(b) + ": " + e);
                }
            }
        }
    }

    static void readConfig() {
        try {
            java.io.File f = new java.io.File(file);
            long st = f.isFile() ? f.lastModified() : 0;
            if (st == fileStamp) return;
            fileStamp = st;
            java.util.Properties p = new java.util.Properties();
            if (st != 0) {
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
            }
            boolean pr = "on".equalsIgnoreCase(p.getProperty("price", System.getProperty("dfhost.ext.price", "off")).trim());
            int cd;
            try {
                cd = Integer.parseInt(p.getProperty("cooldown", String.valueOf(intProp("dfhost.ext.cooldown", 0))).trim());
            } catch (NumberFormatException e) {
                cd = 0;
            }
            price = pr;
            cooldown = Math.max(0, cd);
            log("config " + f.getAbsolutePath() + (st == 0 ? " (missing: defaults)" : "") + ": price=" + (price ? "on" : "off") + " cooldown=" + cooldown + " s");
        } catch (Throwable e) {
            log("config read failed: " + e);
        }
    }

    // ------------------------------------------------------------------ the game's data

    static final SFSkillExtension$ExtensionType[] T = SFSkillExtension$ExtensionType.values();

    static dux tree() {
        return hsj.bvK();
    }

    static boolean isSpell(int skill) {
        return arc.aSL > 0 && tree().isDescendant(skill, arc.aSL);
    }

    static String kind(int skill) {
        dux t = tree();
        if (isSpell(skill)) return "spell";
        if (skill == arc.aRQ || t.isDescendant(skill, arc.aRQ)) return "melee";
        if (skill == arc.aRE || t.isDescendant(skill, arc.aRE)) return "archery";
        if (t.getName(skill) != null && t.getName(skill).toLowerCase().contains("thrown")) return "thrown";
        return "other";
    }

    /** the game's max-mana cost in percent (fwz.a(efc)); spells cost nothing */
    static int manaPct(int skill, SFSkillExtension$ExtensionType t) {
        if (isSpell(skill)) return 0;
        switch (t) {
            case ALLOW_JUMPING: case GUARDSMAN: case UNFAZED: return 10;
            case ALLOW_FIRING_UNDER_WATER: case DESTROYER: case DOUBLE_JUMP: case INDESTRUCTIBLE: case MAGE_HUNTER: case MAGE_KILLER: case SIDE_STEP: return 5;
            default: return 0;
        }
    }

    /** fwz.c: these register BLOCK_SPELLS_FOR_SKILLEXTENSIONS while owned (not on spells: fwz skips s_Spells) */
    static boolean locks(int skill, SFSkillExtension$ExtensionType t) {
        if (isSpell(skill)) return false;
        return t == SFSkillExtension$ExtensionType.DESTROYER || t == SFSkillExtension$ExtensionType.INDESTRUCTIBLE
                || t == SFSkillExtension$ExtensionType.MAGE_HUNTER || t == SFSkillExtension$ExtensionType.MAGE_KILLER;
    }

    static int group(int skill, SFSkillExtension$ExtensionType t) {
        return efc.a(skill, t);
    }

    static int priceOf(efc def, int i) {
        return def.fim != null && i < def.fim.length ? Math.max(0, def.fim[i]) : 0;
    }

    static String label(int skill) {
        String k = kind(skill);
        if (k.equals("melee")) return "Melee";
        if (k.equals("archery")) return "Archery";
        if (k.equals("thrown")) return "Thrown Weapons";
        String n = tree().getName(skill);
        if (n == null) return "Skill " + skill;
        if (n.startsWith("s_")) n = n.substring(2);
        StringBuilder b = new StringBuilder();
        boolean up = true;
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (ch == '_' || ch == ' ') {
                b.append(' ');
                up = true;
            } else {
                b.append(up ? Character.toUpperCase(ch) : ch);
                up = false;
            }
        }
        return b.toString().replace(';', ' ').replace('|', ' ').trim();
    }

    /** the player-facing name (the game's own vendor texts where it had one) */
    static String name(SFSkillExtension$ExtensionType t) {
        switch (t) {
            case ALLOW_JUMPING: return "Jump Shot";
            case EXTRA_DAMAGE: return "Increased Damage";
            case FASTER_MISSILE: return "Increased Velocity";
            case LONGER_MAX_TRAVEL: return "Increased Distance";
            case ALLOW_FIRING_UNDER_WATER: return "Aquatic Shot";
            case CONSUME_LESS_STAMINA: return "Efficient Archery";
            case DOUBLE_JUMP: return "Double Jump";
            case SIDE_STEP: return "Side Step";
            case MAGE_HUNTER: return "Mage Hunter";
            case MAGE_KILLER: return "Mage Killer";
            case MANA_SHIELD: return "Mana Shield";
            case MASTER_SCOUT: return "Master Scout";
            default: {
                String n = t.name().toLowerCase();
                return Character.toUpperCase(n.charAt(0)) + n.substring(1);
            }
        }
    }

    static SFSkillExtension$ExtensionType byName(String s) {
        String w = s.trim().toLowerCase().replace('_', ' ').replace('-', ' ');
        for (int i = 0; i < T.length; i++) {
            if (name(T[i]).toLowerCase().equals(w) || T[i].name().toLowerCase().replace('_', ' ').equals(w)) return T[i];
        }
        return null;
    }

    // ------------------------------------------------------------------ the character

    static Map skills(beo body) {
        return body.aty().bWP();
    }

    /** the character has the skill, or (a category) a skill under it */
    static boolean has(beo body, int skill) {
        Map m = skills(body);
        if (m.containsKey(Integer.valueOf(skill))) return true;
        dux t = tree();
        for (Object o : m.keySet()) {
            int id = ((Integer) o).intValue();
            if (t.isDescendant(id, skill)) return true;
        }
        return false;
    }

    /** skills with extensions the character may pick from: his skills and their ancestors that the game's data defines */
    static List<Integer> available(beo body) {
        dux t = tree();
        Set<Integer> seen = new HashSet<Integer>();
        List<Integer> cats = new ArrayList<Integer>(), spells = new ArrayList<Integer>();
        for (Object o : skills(body).keySet()) {
            int id = ((Integer) o).intValue();
            for (int a = id, guard = 0; a > 0 && guard < 32; a = t.ph(a), guard++) {
                if (!seen.add(Integer.valueOf(a))) break;
                efc def = lji.Lc(a);
                if (def == null || def.fil == null || def.fil.length == 0) continue;
                (isSpell(a) ? spells : cats).add(Integer.valueOf(a));
            }
        }
        java.util.Collections.sort(cats, new java.util.Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                return rank(x.intValue()) - rank(y.intValue());
            }
        });
        java.util.Collections.sort(spells, new java.util.Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                return label(x.intValue()).compareToIgnoreCase(label(y.intValue()));
            }
        });
        cats.addAll(spells);
        return cats;
    }

    static int rank(int skill) {
        String k = kind(skill);
        return k.equals("melee") ? 0 : k.equals("archery") ? 1 : k.equals("thrown") ? 2 : 3;
    }

    /** the current pick of that group on that skill, or null */
    static SFSkillExtension$ExtensionType picked(kcf k, int skill, int group) {
        efc cur = (efc) k.bWS().get(Integer.valueOf(skill));
        if (cur == null || cur.fil == null) return null;
        for (int i = 0; i < cur.fil.length; i++) if (group(skill, cur.fil[i]) == group) return cur.fil[i];
        return null;
    }

    /** a spell lockout (BLOCK_SPELLS_FOR_SKILLEXTENSIONS) is registered on the character */
    static boolean lockout(kcf k) {
        try {
            for (Object o : k.kiW) {
                if (o instanceof hkq && ((hkq) o).emb == SFSkillConstants$BlockingGroupTypes.BLOCK_SPELLS_FOR_SKILLEXTENSIONS) return true;
            }
        } catch (Throwable e) {
        }
        return false;
    }

    static String blocker(beo body) {
        if (body.bu() == null || body.iH() == null || body.iH().LI() == null) return "You cannot change skill extensions right now.";
        keb s = body.iH().LI();
        if (!s.isAlive()) return "You cannot change skill extensions while dead.";
        if (s.bXK() == 2 || s.bXK() == 3) return "Put your weapon away first (sheathe it), then apply your skill extension changes.";
        return null;
    }

    static long cooldownLeft(int m, long now) {
        if (cooldown <= 0) return 0;
        Long t = lastChange.get(Integer.valueOf(m));
        if (t == null) return 0;
        long left = t.longValue() + cooldown * 1000L - now;
        return left > 0 ? left : 0;
    }

    // ------------------------------------------------------------------ the command

    static void command(DfChatCommands.Ctx c) throws Exception {
        beo body = DfChatCommands.body(c.pso);
        if (body == null) {
            c.error("Skill extensions: your character is not in the world.");
            return;
        }
        String sub = c.args.length == 0 ? "" : c.args[0].toLowerCase();
        if (sub.equals("list")) {
            listed++;
            snapshot(c.pso, body);
        } else if (sub.equals("apply") && c.args.length >= 2) {
            apply(c, body, parse(c.rest(1)), true);
        } else if ((sub.equals("set") && c.args.length >= 3) || (sub.equals("clear") && c.args.length >= 2)) {
            typed(c, body, sub.equals("clear"));
        } else if (sub.equals("") || sub.equals("show") || sub.equals("status")) {
            readable(c, body);
        } else {
            c.error("Usage: !ext | !ext set <melee|archery|thrown|spell name> <extension> | !ext clear <skill>");
        }
    }

    /** one requested change */
    static final class Change {
        int skill, group;
        SFSkillExtension$ExtensionType type;   // null = clear the group
    }

    /** "<skill>:<group>:<ordinal|->,..." -> changes (null on a malformed entry) */
    static List<Change> parse(String s) {
        List<Change> l = new ArrayList<Change>();
        String[] parts = s.trim().split(",");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.length() == 0) continue;
            String[] f = p.split(":");
            if (f.length != 3) return null;
            try {
                Change ch = new Change();
                ch.skill = Integer.parseInt(f[0]);
                ch.group = Integer.parseInt(f[1]);
                if (f[2].equals("-")) ch.type = null;
                else {
                    int o = Integer.parseInt(f[2]);
                    if (o < 0 || o >= T.length) return null;
                    ch.type = T[o];
                }
                l.add(ch);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return l;
    }

    /** null = fine, else why this change is refused */
    static String check(beo body, Change ch) {
        if (ch.skill <= 0 || tree().getName(ch.skill) == null) return "unknown skill " + ch.skill;
        efc def = lji.Lc(ch.skill);
        if (def == null || def.fil == null) return label(ch.skill) + " has no skill extensions";
        if (!has(body, ch.skill)) return "you do not have " + label(ch.skill);
        if (ch.type != null) {
            if (!def.d(ch.type)) return name(ch.type) + " is not an extension of " + label(ch.skill);
            if (group(ch.skill, ch.type) != ch.group) return name(ch.type) + " is not in that group of " + label(ch.skill);
        } else {
            boolean any = false;
            for (int i = 0; i < def.fil.length; i++) if (group(ch.skill, def.fil[i]) == ch.group) any = true;
            if (!any) return label(ch.skill) + " has no group " + ch.group;
        }
        return null;
    }

    static void apply(DfChatCommands.Ctx c, beo body, List<Change> list, boolean machine) {
        jis pso = c.pso;
        if (list == null || list.isEmpty()) {
            refuse(pso, "That skill extension request was not understood. Nothing was changed.");
            return;
        }
        String why = blocker(body);
        int m = body.getGUID().getObjectSpaceGUID();
        long now = System.currentTimeMillis();
        kcf k = body.aty();
        // drop no-ops first (the window may send the whole state)
        List<Change> todo = new ArrayList<Change>();
        Set<String> slots = new HashSet<String>();
        for (Change ch : list) {
            String bad = check(body, ch);
            if (bad != null) {
                refuse(pso, "Skill extensions not changed: " + bad + ".");
                log("REFUSED " + who(body) + ": " + bad);
                return;
            }
            if (!slots.add(ch.skill + ":" + ch.group)) {
                refuse(pso, "Skill extensions not changed: two picks for the same group of " + label(ch.skill) + ".");
                return;
            }
            if (picked(k, ch.skill, ch.group) != ch.type) todo.add(ch);
        }
        if (todo.isEmpty()) {
            notice(pso, "Nothing to change - those are your picks already.");
            snapshot(pso, body);
            return;
        }
        if (why != null) {
            refuse(pso, why);
            return;
        }
        long left = cooldownLeft(m, now);
        if (left > 0) {
            refuse(pso, "You changed your skill extensions recently - wait " + ((left + 999) / 1000) + " s.");
            return;
        }
        int cost = 0;
        if (price) {
            for (Change ch : todo) {
                if (ch.type == null) continue;
                efc def = lji.Lc(ch.skill);
                for (int i = 0; i < def.fil.length; i++) if (def.fil[i] == ch.type) cost += priceOf(def, i);
            }
            if (cost > 0) {
                boolean paid;
                try {
                    paid = ((fba) body.eR()).rK().ccY().aU(lft.las, cost);   // the game's vendor gold removal (beo.a(jde))
                } catch (Throwable e) {
                    paid = false;
                    log("gold removal failed for " + who(body) + ": " + e);
                }
                if (!paid) {
                    refuse(pso, "Skill extensions not changed: they cost " + cost + " gold and you do not carry that much.");
                    return;
                }
            }
        }
        StringBuilder done = new StringBuilder();
        int ok = 0;
        for (Change ch : todo) {
            SFSkillExtension$ExtensionType old = picked(k, ch.skill, ch.group);
            try {
                if (ch.type == null) {
                    if (old != null) k.b(ch.skill, new SFSkillExtension$ExtensionType[]{old});
                } else {
                    k.c(new efc(ch.skill, ch.type));   // replaces the pick of the same group (kcf.c)
                }
            } catch (Throwable e) {
                log("change failed for " + who(body) + " " + label(ch.skill) + ": " + e);
            }
            SFSkillExtension$ExtensionType now2 = picked(k, ch.skill, ch.group);
            boolean good = now2 == ch.type;
            if (good) ok++;
            done.append(done.length() > 0 ? ", " : "").append(label(ch.skill)).append(": ")
                    .append(ch.type == null ? (old == null ? "none" : name(old) + " removed") : name(ch.type)).append(good ? "" : " (FAILED)");
        }
        changes += ok;
        if (ok > 0 && cooldown > 0) lastChange.put(Integer.valueOf(m), Long.valueOf(now));
        log(who(body) + " (M=" + m + "): " + done + (cost > 0 ? ", paid " + cost + " gold" : "") + (lockout(k) ? " [spell lockout on]" : ""));
        String text = "Skill extensions changed: " + done + "." + (cost > 0 ? " Paid " + cost + " gold." : "");
        if (machine) notice(pso, text);
        else DfChatCommands.say(pso, text, ok != todo.size());
        snapshot(pso, body);
    }

    /** "!ext set <skill words> <extension>" / "!ext clear <skill words>" (typed, any client) */
    static void typed(DfChatCommands.Ctx c, beo body, boolean clear) {
        List<Integer> av = available(body);
        int extWords = clear ? 0 : 1;
        SFSkillExtension$ExtensionType type = null;
        int skillEnd = c.args.length - extWords;
        if (!clear) {
            // the extension name may be two words ("Double Jump"): try 2 then 1
            for (int n = 2; n >= 1 && type == null; n--) {
                if (c.args.length - n < 2) continue;
                StringBuilder b = new StringBuilder();
                for (int i = c.args.length - n; i < c.args.length; i++) b.append(i > c.args.length - n ? " " : "").append(c.args[i]);
                SFSkillExtension$ExtensionType t = byName(b.toString());
                if (t != null) {
                    type = t;
                    skillEnd = c.args.length - n;
                }
            }
            if (type == null) {
                c.error("Unknown extension '" + c.args[c.args.length - 1] + "'. Type !ext to see the choices.");
                return;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < skillEnd; i++) sb.append(i > 1 ? " " : "").append(c.args[i]);
        String want = sb.toString().trim().toLowerCase();
        int skill = -1;
        for (Integer id : av) if (label(id.intValue()).toLowerCase().equals(want) || kind(id.intValue()).equals(want)) skill = id.intValue();
        if (skill < 0) {
            c.error("You have no skill '" + sb + "' with extensions. Type !ext to see yours.");
            return;
        }
        List<Change> l = new ArrayList<Change>();
        if (clear) {
            efc cur = (efc) body.aty().bWS().get(Integer.valueOf(skill));
            Set<Integer> groups = new HashSet<Integer>();
            if (cur != null) for (int i = 0; i < cur.fil.length; i++) groups.add(Integer.valueOf(group(skill, cur.fil[i])));
            if (groups.isEmpty()) {
                c.say(label(skill) + " has no extension picked.");
                return;
            }
            for (Integer g : groups) {
                Change ch = new Change();
                ch.skill = skill;
                ch.group = g.intValue();
                l.add(ch);
            }
        } else {
            Change ch = new Change();
            ch.skill = skill;
            ch.type = type;
            ch.group = group(skill, type);
            l.add(ch);
        }
        apply(c, body, l, false);
    }

    /** readable list (typed "!ext") */
    static void readable(DfChatCommands.Ctx c, beo body) {
        kcf k = body.aty();
        List<Integer> av = available(body);
        c.say("Skill extensions (" + (price ? "the game's prices" : "free") + (cooldown > 0 ? ", " + cooldown + " s between changes" : ", change any time")
                + "). Open the Skill Extensions window with K.");
        int spellsPicked = 0, spells = 0;
        for (Integer id : av) {
            int s = id.intValue();
            efc def = lji.Lc(s);
            if (isSpell(s)) {
                spells++;
                if (k.bWS().get(id) != null) spellsPicked++;
                continue;
            }
            StringBuilder b = new StringBuilder(label(s)).append(":");
            for (int g = 1; g <= 2; g++) {
                StringBuilder opts = new StringBuilder();
                for (int i = 0; i < def.fil.length; i++) if (group(s, def.fil[i]) == g) opts.append(opts.length() > 0 ? " / " : "").append(name(def.fil[i]));
                if (opts.length() == 0) continue;
                SFSkillExtension$ExtensionType p = picked(k, s, g);
                b.append(" [").append(p == null ? "none" : name(p)).append("] of ").append(opts).append(";");
            }
            c.say(b.toString());
        }
        if (spells > 0) c.say(spells + " of your spells have extensions (" + spellsPicked + " picked) - pick them in the window.");
        if (lockout(k)) c.say("Your picks lock Air, Arcane, Earth, Fire, Water and Necromancy magic.");
    }

    /** the machine snapshot for the window */
    static void snapshot(jis pso, beo body) {
        kcf k = body.aty();
        List<Integer> av = available(body);
        long left = cooldownLeft(body.getGUID().getObjectSpaceGUID(), System.currentTimeMillis());
        machine(pso, "begin price=" + (price ? 1 : 0) + " cooldown=" + cooldown + " left=" + ((left + 999) / 1000) + " n=" + av.size());
        StringBuilder line = new StringBuilder();
        for (Integer id : av) {
            int s = id.intValue();
            efc def = lji.Lc(s);
            StringBuilder e = new StringBuilder().append(s).append('|').append(kind(s)).append('|');
            for (int i = 0; i < def.fil.length; i++) {
                SFSkillExtension$ExtensionType t = def.fil[i];
                int g = group(s, t);
                e.append(i > 0 ? "," : "").append(g).append('.').append(t.ordinal()).append('.').append(manaPct(s, t)).append('.')
                        .append(locks(s, t) ? 1 : 0).append('.').append(priceOf(def, i)).append('.').append(picked(k, s, g) == t ? 1 : 0);
            }
            e.append('|').append(label(s));
            if (line.length() > 0 && line.length() + e.length() > 1500) {
                machine(pso, "skills " + line);
                line.setLength(0);
            }
            line.append(line.length() > 0 ? ";" : "").append(e);
        }
        if (line.length() > 0) machine(pso, "skills " + line);
        machine(pso, "end " + (lockout(k) ? 1 : 0));
    }

    static void machine(jis pso, String m) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[ext] " + m)});
        } catch (Throwable e) {
            log("send failed: " + e);
        }
    }

    static void notice(jis pso, String text) {
        machine(pso, "notice " + text);
    }

    static void refuse(jis pso, String text) {
        refusals++;
        notice(pso, text);
        DfChatCommands.say(pso, text, true);
    }

    // ------------------------------------------------------------------ normalizing (the old max-out bypass)

    /** removes every extension the game's data does not define on its skill; returns how many */
    static int normalize(beo body) {
        kcf k = body.aty();
        int n = 0;
        Object[] keys = k.bWS().keySet().toArray();
        for (int i = 0; i < keys.length; i++) {
            int skill = ((Integer) keys[i]).intValue();
            efc cur = (efc) k.bWS().get(keys[i]);
            if (cur == null || cur.fil == null) continue;
            efc def = lji.Lc(skill);
            SFSkillExtension$ExtensionType[] types = (SFSkillExtension$ExtensionType[]) cur.fil.clone();
            for (int j = 0; j < types.length; j++) {
                if (def != null && def.d(types[j])) continue;
                try {
                    k.b(skill, new SFSkillExtension$ExtensionType[]{types[j]});
                    n++;
                    removedBypass++;
                    log("normalized " + who(body) + ": removed " + types[j] + " from " + tree().getName(skill) + " (not an extension of that skill in the game's data)");
                } catch (Throwable e) {
                    log("normalize " + who(body) + " " + types[j] + ": " + e);
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ helpers

    /** every player body on this GameLogic (object spaces with a PSO at (node, M, 50), as DfChatCommands.findPlayer) */
    static List<beo> onlineBodies() {
        List<beo> l = new ArrayList<beo>();
        if (jej.gcl == null) return l;
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((List) f.get(jej.gcl)).toArray();
            for (int i = 0; i < spaces.length; i++) {
                if (!(spaces[i] instanceof guv)) continue;
                SFGUID g = ((guv) spaces[i]).getGUID();
                if (g == null) continue;
                kof pso = ((guv) spaces[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (!(pso instanceof jis)) continue;
                Object b = ((jis) pso).bQR();
                if (b instanceof beo && ((beo) b).aty() != null) l.add((beo) b);
            }
        } catch (Throwable e) {
            log("player scan failed: " + e);
        }
        return l;
    }

    static String who(beo body) {
        try {
            jis p = body.Kw();
            return p == null ? String.valueOf(body.getGUID()) : p.kQ();
        } catch (Throwable e) {
            return String.valueOf(body.getGUID());
        }
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[ext] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfSkillExt", s);
        }
    }

    public static String report() {
        return "ext: listed=" + listed + " changes=" + changes + " refused=" + refusals + " normalized=" + removedBypass
                + " price=" + (price ? "on" : "off") + " cooldown=" + cooldown;
    }
}
