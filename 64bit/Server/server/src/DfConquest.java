/*
 * [city conquest 2026-11-01, Research/Notes/SIEGE_HOUSING_TEST_2026-11-01.md] GM tool "!conquest" for the game's own city conquest
 * (default package, game classes; runs on the GameLogic). The conquest itself is the original 1.0 Java, unchanged:
 *   iit  SFClanConquestManager (one per clan, asd.Dj()): countdown bEX()/br(), wager SQL (clan_wager)
 *   jgg  attacker side (iit.iTg): stage aok 1 siege stone placement 1 h, 2 countdown to 22 h, 3 attack 1 h (walls), 4 vulnerable 2 h
 *   aez  defender side (iit.iTh): the same stages from the defender's side
 * The stage clocks are hard-coded seconds in jgg/aez (3600 / 75600 / 79200 / 7200), measured against the game clock TotalTime and
 * the per-clan countdown. Nothing here changes those defaults. "skip" moves ONE running challenge forward in time by shifting both
 * sides' start time (aoi) and both countdowns by the same amount - exactly what waiting that long would have done; the game's own
 * doTick then runs the stage change. Admin only (a test / support tool).
 *
 *   !conquest                 every running challenge on this GameLogic (attacker, defender, city, stage, countdown, walls, wager)
 *   !conquest skip <seconds>  move every running challenge forward by that many seconds (test tool)
 *   !conquest vault [Clan]    gold in a clan's vault (default: your clan)
 *   !conquest stonehp <hp>    TEST TOOL: health of the nearest clan stone / village control point within 30 m (the invulnerability
 *                             block is put back as it was, so a player's blow still decides; the capture needs a real attacker)
 */
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import spenefett.util.SFGUID;

public final class DfConquest {
    private DfConquest() { }

    static final String[] STAGE = {"none", "siege stone placement", "countdown", "attack (walls)", "city vulnerable"};
    static final String[] DETAILS = {
        "/conquest                 running city challenges: attacker, defender, city, stage, time left, walls, wager",
        "/conquest skip <seconds>  TEST TOOL: move every running challenge forward in time (both sides, the game runs the stage change)",
        "/conquest vault [Clan] [add <n>]  gold in a clan vault (default your clan); add = TEST TOOL credit through the game's vault path",
        "/conquest stonehp <hp>    TEST TOOL: set the health of the nearest clan stone / control point / sea fortress main (30 m); its invulnerability stays as it was",
        "/conquest wallhp <hp>     TEST TOOL: set the health of every clan wall within 400 m (invulnerability kept, like stonehp)",
        "/conquest fort [skip <s>]  sea fortresses: owner, time until vulnerable; skip = TEST TOOL, take that many seconds off the timer",
        "Stages (original 1.0): 1 siege stones 1 h, 2 countdown until 22 h after the challenge, 3 attack 1 h (half the walls must fall),",
        "4 city vulnerable 2 h (destroy the clan stone to take the city).",
        "/conquest cp               village control points: owner, time since the capture, protected / vulnerable",
        "/conquest cpskip <seconds> TEST TOOL: move every captured control point forward in time (capture time and hourly income clock)",
        "Control points (original 1.0): destroy one to capture it for your clan; protected 12 h, then vulnerable; free again 17 h after",
        "the capture unless recaptured; the owner clan gets 55 gold per house of the village every hour."};

    public static void register() {
        DfHouseTax.register();   // [house taxes 2026-11-01] "!housetax", same kind of test tool
        DfChatCommands.register("conquest", "[skip <seconds> | vault [Clan] [add <n>] | stonehp <hp>]", "city conquest status / test time skip (Admin)", DETAILS, DfChatCommands.ADMIN,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        String sub = c.args.length > 0 ? c.args[0].toLowerCase() : "";
                        if (sub.equals("skip")) skip(c);
                        else if (sub.equals("vault")) vault(c);
                        else if (sub.equals("stonehp")) stoneHp(c);
                        else if (sub.equals("wallhp")) wallHp(c);
                        else if (sub.equals("fort")) fortresses(c, c.args.length > 2 && c.args[1].equalsIgnoreCase("skip") ? c.args[2] : null);
                        else if (sub.equals("cp")) controlPoints(c, 0);
                        else if (sub.equals("cpskip")) {
                            double s;
                            try { s = Double.parseDouble(c.args.length > 1 ? c.args[1] : ""); } catch (NumberFormatException e) { c.error("usage: /conquest cpskip <seconds>"); return; }
                            if (s <= 0 || s > 86400) { c.error("seconds must be 1..86400"); return; }
                            controlPoints(c, s);
                        }
                        else status(c);
                    }
                });
    }

    // ------------------------------------------------------------------ reflection helpers

    static Object get(Object o, String name) throws Exception {
        for (Class k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); } catch (NoSuchFieldException e) { }
        }
        throw new NoSuchFieldException(name);
    }

    static void set(Object o, String name, Object v) throws Exception {
        for (Class k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); f.set(o, v); return; } catch (NoSuchFieldException e) { }
        }
        throw new NoSuchFieldException(name);
    }

    static double d(Object o, String n) throws Exception { return ((Number) get(o, n)).doubleValue(); }
    static int i(Object o, String n) throws Exception { return ((Number) get(o, n)).intValue(); }

    /** every clan object (asd) the GameLogic's clan manager (ifa at bvd.cZd) holds */
    static List<asd> clans() throws Exception {
        List<asd> out = new ArrayList<asd>();
        if (jej.gcl == null) return out;
        Object mgr = jej.gcl.br(bvd.cZd);
        if (!(mgr instanceof ifa)) return out;
        Map m = (Map) get(mgr, "iNL");
        for (Object o : m.values().toArray()) if (o instanceof asd) out.add((asd) o);
        return out;
    }

    static double now(Object anyEsw) throws Exception {
        Object md = get(anyEsw, "MessageDelegator");
        Object t = md.getClass().getMethod("yx").invoke(md);
        return ((Number) get(t, "TotalTime")).doubleValue();
    }

    static String fmt(double s) {
        if (s < 0) return "-" + fmt(-s);
        long t = (long) s;
        return String.format("%dh%02dm%02ds", t / 3600, (t / 60) % 60, t % 60);
    }

    // ------------------------------------------------------------------ subcommands

    static void status(DfChatCommands.Ctx c) throws Exception {
        int n = 0;
        for (asd clan : clans()) {
            iit cq = clan.Dj();
            if (cq == null) continue;
            Object att = get(cq, "iTg"), def = get(cq, "iTh");
            double t = now(att);
            if (get(att, "anY") != null) {
                n++;
                int stage = i(att, "aok");
                double aoi = d(att, "aoi");
                String left;
                if (stage == 1) left = fmt(cq.bEX() - 75600.0) + " of siege stone placement left";
                else if (stage == 2) left = fmt(cq.bEX()) + " until the attack";
                else if (stage == 3) left = fmt(aoi + 3600.0 - t) + " until the walls are judged (fail at " + fmt(aoi + 10800.0 - t) + ")";
                else left = fmt(aoi + 10800.0 - t) + " of vulnerability left";
                c.say("[conquest] " + clan.oP() + " attacks " + get(att, "anZ") + " for " + get(att, "jyU") + ": stage " + stage + " " + STAGE[Math.min(4, stage)]
                        + ", " + left + "; walls standing " + i(att, "aoq") + "/" + i(att, "aop") + ", siege stones " + ((jgg) att).bPJ()
                        + ", attacker has a city " + get(att, "jza") + ", wager " + i(att, "jyZ") + " + stones " + i(att, "jzd"));
            }
            if (get(def, "anY") != null) {
                n++;
                c.say("[conquest] " + clan.oP() + " defends against " + get(def, "anZ") + ": stage " + i(def, "aok") + ", countdown " + fmt(cq.bEX())
                        + ", started " + fmt(t - d(def, "aoi")) + " ago, walls standing " + i(def, "aoq") + "/" + i(def, "aop"));
            }
        }
        c.say("[conquest] " + n + " running challenge side(s) on this GameLogic; " + clans().size() + " clans loaded.");
    }

    static void skip(DfChatCommands.Ctx c) throws Exception {
        double s;
        try { s = Double.parseDouble(c.args.length > 1 ? c.args[1] : ""); } catch (NumberFormatException e) { c.error("usage: /conquest skip <seconds>"); return; }
        if (s <= 0 || s > 86400) { c.error("seconds must be 1..86400"); return; }
        int n = 0;
        for (asd clan : clans()) {
            iit cq = clan.Dj();
            if (cq == null) continue;
            boolean moved = false;
            for (String side : new String[]{"iTg", "iTh"}) {
                Object o = get(cq, side);
                if (get(o, "anY") == null) continue;
                set(o, "aoi", Double.valueOf(d(o, "aoi") - s));
                moved = true;
            }
            if (moved) {
                cq.br(cq.bEX() - s);
                n++;
                DfChatCommands.audit(c.pso.kQ() + " /conquest skip " + (long) s + " s: " + clan.oP());
            }
        }
        c.say("[conquest] moved " + n + " clan(s) " + fmt(s) + " forward; the stage changes on the next tick.");
    }

    static void vault(DfChatCommands.Ctx c) throws Exception {
        String want = c.rest(1);
        int add = 0;
        java.util.regex.Matcher am = java.util.regex.Pattern.compile("^(.*?)\\s*\\badd\\s+(\\d+)$").matcher(want);
        if (am.find()) { want = am.group(1).trim(); add = Integer.parseInt(am.group(2)); }
        SFGUID mine = c.pso.nu();
        for (asd clan : clans()) {
            if (want.length() > 0 ? !want.equalsIgnoreCase(clan.oP()) : (mine == null || !mine.equals(clan.getGUID()))) continue;
            int lo = 0, hi = 1 << 30;   // asd.x(type, n) = "has at least n" (the game's own vault check)
            while (lo < hi) { int mid = lo + (hi - lo + 1) / 2; if (clan.x(lft.las, mid)) lo = mid; else hi = mid - 1; }
            if (add > 0) {
                // the game's own vault credit (asd.y: 9229 equipment message to the clan vault object aZN, as a returned wager);
                // the 1.0 GM /equip_clanvault (16644 bid ConfigType 3) addresses the clan object instead and is refused by
                // SFEquipmentCreatorFO ("TargetObjectResourceType is invalid")
                clan.y(lft.las, add);
                DfChatCommands.audit(c.pso.kQ() + " /conquest vault " + clan.oP() + " add " + add);
                c.say("[conquest] vault of " + clan.oP() + ": " + lo + " gold, adding " + add + " (check again in a moment)");
                return;
            }
            c.say("[conquest] vault of " + clan.oP() + ": " + lo + " gold");
            return;
        }
        c.error("no such clan on this GameLogic: " + (want.length() > 0 ? want : "(you are not in a clan)"));
    }

    /** every SFControlPoint (mar) of this GameLogic's object spaces */
    static List<mar> cps() throws Exception {
        List<mar> out = new ArrayList<mar>();
        java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        for (Object space : ((List) f.get(jej.gcl)).toArray()) {
            if (!(space instanceof guv)) continue;
            Map objs = (Map) get(space, "hJm");
            for (Object o : objs.values().toArray()) if (o instanceof mar) out.add((mar) o);
        }
        return out;
    }

    /** mar: iBG owner clan, iCV its name, aiy capture time (TotalTime), lFp last hourly income, gki = attackable (not protected) */
    static void controlPoints(DfChatCommands.Ctx c, double skip) throws Exception {
        int n = 0, owned = 0;
        for (mar m : cps()) {
            n++;
            if (get(m, "iBG") == null) continue;
            owned++;
            if (skip > 0) {
                set(m, "aiy", Double.valueOf(d(m, "aiy") - skip));
                set(m, "lFp", Double.valueOf(d(m, "lFp") - Math.min(skip, 3600.0)));
                DfChatCommands.audit(c.pso.kQ() + " /conquest cpskip " + (long) skip + " s: control point " + m.getGUID());
            }
            double age = now(m) - d(m, "aiy");
            String village = "?";
            try { village = ((lwp) get(m, "dph")).bzN(); } catch (Exception ignored) { }
            c.say("[conquest] control point " + village + " " + m.getGUID() + ": owner " + get(m, "iCV") + ", captured " + fmt(age) + " ago, "
                    + (Boolean.TRUE.equals(get(m, "gki")) ? "VULNERABLE" : "protected for " + fmt(43200.0 - age)) + ", free again in " + fmt(61200.0 - age)
                    + ", next income in " + fmt(d(m, "lFp") + 3600.0 - now(m)));
        }
        c.say("[conquest] " + n + " control point(s) on this GameLogic, " + owned + " owned" + (skip > 0 ? "; moved " + fmt(skip) + " forward" : "") + ".");
    }

    /** [city conquest 2026-11-01] wallhp: every built clan wall (r_Clan Walls descendants) within 400 m, same health edit as stoneHp */
    static void wallHp(DfChatCommands.Ctx c) throws Exception {
        float hp;
        try { hp = Float.parseFloat(c.args.length > 1 ? c.args[1] : ""); } catch (NumberFormatException e) { c.error("usage: /conquest wallhp <hp>"); return; }
        if (hp < 1) { c.error("hp must be at least 1 (a blow must finish it)"); return; }
        beo me = c.pso.bQR();
        if (me == null || me.bu() == null) { c.error("no body"); return; }
        spenefett.util.SFVector3 at = me.bu().getPosition();
        int walls = hsj.bvJ().getType("r_Clan Walls"), n = 0;
        java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        for (Object space : ((List) f.get(jej.gcl)).toArray()) {
            if (!(space instanceof guv)) continue;
            Map objs = (Map) get(space, "hJm");
            for (Object o : objs.values().toArray()) {
                if (!(o instanceof gcu)) continue;
                gcu g = (gcu) o;
                if (!hsj.bvJ().isDescendant(g.br(), walls)) continue;
                if (g.bu() == null || g.bu().getPosition() == null) continue;
                spenefett.util.SFVector3 p = g.bu().getPosition();
                float dd = (float) Math.sqrt((p.x - at.x) * (p.x - at.x) + (p.y - at.y) * (p.y - at.y) + (p.z - at.z) * (p.z - at.z));
                if (dd > 400f) continue;
                Object a = g.aup().js(352);
                if (!(a instanceof bka)) continue;
                bka h = (bka) a;
                Object block = get(h, "cxo");
                float before = h.OX();
                h.a(spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes.BLOCK_NOTHING);
                h.cL(hp);
                h.a((spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes) block);
                n++;
                c.say("[conquest] wall " + hsj.bvJ().getName(g.br()) + " " + g.getGUID() + " at " + (int) dd + " m [" + (int) p.x + "," + (int) p.y + "," + (int) p.z
                        + "]: health " + (int) before + " -> " + (int) h.OX() + ", block " + block);
            }
        }
        DfChatCommands.audit(c.pso.kQ() + " /conquest wallhp " + hp + " on " + n + " wall(s)");
        c.say("[conquest] " + n + " wall(s) within 400 m set to " + (int) hp + " health.");
    }

    /** [sea fortress 2026-11-01] jnz SFFortressSystemServer: dHB name, abW owner clan, jMs ada (abY = seconds until vulnerable, 0 = vulnerable) */
    static void fortresses(DfChatCommands.Ctx c, String skip) throws Exception {
        double s = 0;
        if (skip != null) {
            try { s = Double.parseDouble(skip); } catch (NumberFormatException e) { c.error("usage: /conquest fort skip <seconds>"); return; }
            if (s <= 0 || s > 864000) { c.error("seconds must be 1..864000"); return; }
        }
        int n = 0;
        java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        for (Object space : ((List) f.get(jej.gcl)).toArray()) {
            if (!(space instanceof guv)) continue;
            Map objs = (Map) get(space, "hJm");
            for (Object o : objs.values().toArray()) {
                if (!(o instanceof jnz)) continue;
                jnz fz = (jnz) o;
                ada t = (ada) get(fz, "jMs");
                if (s > 0) {
                    t.x(Math.max(0.0, t.tC() - s));
                    DfChatCommands.audit(c.pso.kQ() + " /conquest fort skip " + (long) s + " s: " + fz.bAw());
                }
                n++;
                String owner = fz.aRO();
                c.say("[conquest] fortress " + fz.bAw() + ": owner " + (owner == null || owner.length() == 0 ? "none" : owner)
                        + (t.tC() > 0 ? ", vulnerable in " + fmt(t.tC()) : ", VULNERABLE") + elementInfo(t));
            }
        }
        c.say("[conquest] " + n + " fortress(es) on this GameLogic" + (s > 0 ? "; moved " + fmt(s) + " forward" : "") + ".");
    }

    /** [sea fortress capture 2026-11-02] ada's live element: aiq = the Main (while vulnerable), ais = Invulnerable, air = Main Rubble.
     *  The client only knows the fortress base position (the main sits on the base's "AttachPoint Fortress Main"), so the GM / test
     *  client reads the main's server position here. */
    static String elementInfo(ada t) {
        try {
            for (String f : new String[] { "aiq", "ais", "air" }) {
                Object o = get(t, f);
                if (!(o instanceof gcu)) continue;
                gcu g = (gcu) o;
                spenefett.util.SFVector3 p = g.bu() == null ? null : g.bu().getPosition();
                Object h = g.aup() == null ? null : g.aup().js(352);
                return "; " + hsj.bvJ().getName(g.br()) + " " + g.getGUID()
                        + (p == null ? "" : String.format(" at %.1f/%.1f/%.1f", p.x, p.y, p.z))
                        + (h instanceof bka ? ", health " + (int) ((bka) h).OX() : "");
            }
        } catch (Exception e) { return "; element ?" + e; }
        return "; no element";
    }

    static void stoneHp(DfChatCommands.Ctx c) throws Exception {
        float hp;
        try { hp = Float.parseFloat(c.args.length > 1 ? c.args[1] : ""); } catch (NumberFormatException e) { c.error("usage: /conquest stonehp <hp>"); return; }
        if (hp < 1) { c.error("hp must be at least 1 (a blow must finish it)"); return; }
        beo me = c.pso.bQR();
        if (me == null || me.bu() == null) { c.error("no body"); return; }
        spenefett.util.SFVector3 at = me.bu().getPosition();
        int city = hsj.bvJ().getType("r_Clanstone City"), hamlet = hsj.bvJ().getType("r_Clanstone Hamlet"), cp = hsj.bvJ().getType("r_Village Control Point"), fort = hsj.bvJ().getType("r_Sea Fortress Main");   // [2026-11-01] also the sea fortress main element
        gcu best = null; float bestD = 30f;
        java.lang.reflect.Field f = spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        for (Object space : ((List) f.get(jej.gcl)).toArray()) {
            if (!(space instanceof guv)) continue;
            Map objs = (Map) get(space, "hJm");
            for (Object o : objs.values().toArray()) {
                if (!(o instanceof gcu)) continue;
                gcu g = (gcu) o;
                int r = g.br();
                if (r != city && r != hamlet && r != cp && r != fort) continue;
                if (g.bu() == null || g.bu().getPosition() == null) continue;
                spenefett.util.SFVector3 p = g.bu().getPosition();
                float dd = (float) Math.sqrt((p.x - at.x) * (p.x - at.x) + (p.y - at.y) * (p.y - at.y) + (p.z - at.z) * (p.z - at.z));
                if (dd < bestD) { bestD = dd; best = g; }
            }
        }
        if (best == null) { c.error("no clan stone / control point within 30 m"); return; }
        Object a = best.aup().js(352);
        if (!(a instanceof bka)) { c.error("no health attribute on " + best.getGUID()); return; }
        bka h = (bka) a;
        Object block = get(h, "cxo");
        float before = h.OX();
        h.a(spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes.BLOCK_NOTHING);
        h.cL(hp);
        h.a((spenefett.gamelogic.framework.attribute.SFAttributeTypes$AttributeBlockingTypes) block);
        DfChatCommands.audit(c.pso.kQ() + " /conquest stonehp " + hp + " on " + best.getGUID());
        c.say("[conquest] " + hsj.bvJ().getName(best.br()) + " " + best.getGUID() + " at " + (int) bestD + " m: health " + (int) before + " -> " + (int) h.OX()
                + ", block " + block + " (unchanged)");
    }
}
