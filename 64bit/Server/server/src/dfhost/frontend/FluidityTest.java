package dfhost.frontend;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] TEST ONLY. Two transport-level clients (the EconomyTest
 * machinery: caster A, target B) on a private stack measure what the server does with fast combat input:
 * <ul>
 * <li>LOCK: A casts s_Heal Other at B exactly as the client does (4617 cgs, charge, 4620 es hR 4 at the release, es hR 5 with
 * the aim when the client's 0.75 s attack timer ends) and times the server's 4618 aow stop (the message the client waits
 * for before any other skill can start) after the es hR 5.</li>
 * <li>NEXT: after X's es hR 5, A starts spell Y d ms later; a 4628 ikw = the server refused it (still busy with X).</li>
 * <li>SPAM: five full cast sequences of one spell back to back; the GL log counts how many were performed.</li>
 * <li>SWAP: weapon swaps (7960 ctc item moves to the hands, slot -1 as the client sends them) every g ms; counts the
 * NOTIFICATION_INVENTORY_OPERATION_PAPERDOLL_BLOCKED refusals and checks no item was duplicated or lost.</li>
 * <li>HEAL: Heal Other and Sacrifice cast N times each at B (B's health set low first) at several distances; per cast
 * whether B's health rose. The GL log (-Ddfhost.combat.log=true) has one "spell check" line per performed cast with the
 * fizzle roll.</li>
 * </ul>
 * <pre>fluidtest_stack.sh client [--phases lock,next,spam,swap,heal] [--n 20] [--dists 4,7,12] [--attack 750]</pre>
 */
public final class FluidityTest {
    static final int P_AOW = 472, P_IKW = 1184, P_CDS = 995, P_LGN = 592;
    static EconomyTest.C a, b;
    static final List<Long> answerAt = new ArrayList<Long>();   // arrival time (ms) of A's answers, parallel to a.answers
    static long attackMs = 750, chargeMs = 1700;
    static double fireFrac = 0.2;   // client/skill/*.xml Synchronized_StateChange SFOffsetStart of most spells: es5 at 20 % of the attack time
    static java.io.PrintStream out;
    static String glLog;

    /** The GL log's DfCombatTuning "spell check" lines so far (-Ddfhost.combat.log=true on the GL). */
    static List<String> glChecks() {
        List<String> l = new ArrayList<String>();
        if (glLog == null) return l;
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(glLog), "ISO-8859-1"));
            for (String x; (x = r.readLine()) != null; ) if (x.contains("spell check #")) l.add(x.substring(x.indexOf("spell check #")));
            r.close();
        } catch (Exception e) { out.println("gl log: " + e); }
        return l;
    }

    public static void main(String[] args) throws Exception {
        int port = 21880, n = 20;
        String phases = "lock,next,spam,swap,heal", dists = "4,7,12", healSpells = "s_Heal Other,s_Sacrifice";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--phases")) phases = args[++i];
            else if (args[i].equals("--n")) n = Integer.parseInt(args[++i]);
            else if (args[i].equals("--dists")) dists = args[++i];
            else if (args[i].equals("--attack")) attackMs = Long.parseLong(args[++i]);
            else if (args[i].equals("--fire")) fireFrac = Double.parseDouble(args[++i]);
            else if (args[i].equals("--gllog")) glLog = args[++i];
            else if (args[i].equals("--spells")) healSpells = args[++i];
        }
        EconomyTest.port = port;
        EconomyTest.loadResourceTree();
        EconomyTest.table = dfhost.proxy.ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new dfhost.proxy.ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(474);    // es
        EconomyTest.LOGGED.add(P_IKW);  // ikw: skill start refused
        out = EconomyTest.out;
        long stamp = System.currentTimeMillis() % 100000;
        a = login("flua" + stamp);
        b = login("flub" + stamp);
        if (a == null || b == null) { out.println("RESULT login FAILED"); return; }

        // A: spells + schools at 100, a staff in the hand, drawn; reagents; a sword for the swap phase
        EconomyTest.skillAdd(a, "s_Greater Magic,s_Spell Chanting,s_Heal Other,s_Sacrifice,s_Lesser Magic,s_Arcane Magic,s_Necromancy,"
                + "s_Lay on Hands,s_Bless Other,s_Lend Mana,s_Unholy Caress,s_Heal Mount", 100f);
        holdBoth(5000);
        EconomyTest.skillSetAll(a, 100f);
        holdBoth(1500);
        EconomyTest.equip(a, "r_Alfar Staff:1;r_Leafblade:1;r_Mandrake:500;r_Ashes:500;r_Resin:500;r_Bone:500;r_Sulfur:500");
        holdBoth(4000);
        EconomyTest.Obj staff = item(a, "r_Alfar Staff"), sword = item(a, "r_Leafblade");
        if (staff == null || sword == null) { out.println("RESULT staff/sword not seen"); return; }
        long root = Guid.make(a.node, a.characterId, 10026), hands = Guid.make(a.node, a.characterId, 10121);
        long dstA = EconomyTest.serverGuid(a, a.playerObj);
        EconomyTest.moveItem(a, dstA, staff, root, hands, root, -1);
        holdBoth(2500);
        ParryTest.unsheathe(a);
        holdBoth(1000);
        placeB(4f);

        List<String> res = new ArrayList<String>();
        for (String ph : phases.split(",")) {
            if (ph.equals("lock")) res.addAll(phaseLock(n));
            else if (ph.equals("next")) res.addAll(phaseNext());
            else if (ph.equals("spam")) res.addAll(phaseSpam());
            else if (ph.equals("swap")) res.addAll(phaseSwap(staff, sword, root, hands));
            else if (ph.equals("heal")) res.addAll(phaseHeal(n, dists, healSpells));
        }
        out.println();
        out.println("==== SUMMARY ====");
        for (String r : res) out.println(r);
        a.login.c.close(); b.login.c.close();
    }

    static EconomyTest.C login(String account) throws Exception {
        for (int t = 0; t < 10; t++) {
            EconomyTest.C x = new EconomyTest.C();
            x.account = account;
            if (EconomyTest.enter(x)) return x;
            if (x.login != null && x.login.c != null) x.login.c.close();
            Thread.sleep(5000);
        }
        return null;
    }

    static EconomyTest.Obj item(EconomyTest.C c, String name) {
        int r = EconomyTest.res(name);
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.res == r && o.type == 30) return o;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.res == r) return o;
        return null;
    }

    static int countItems(EconomyTest.C c, String name) {
        int r = EconomyTest.res(name), k = 0;
        for (EconomyTest.Obj o : c.objs.values()) if (Guid.os(o.guid) == c.characterId && o.res == r && o.type == 30) k++;
        return k;
    }

    /** Pumps both clients (position stream every 100 ms each) and time-stamps A's new answers. */
    static void holdBoth(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms, next = 0;
        do {
            long now = System.currentTimeMillis();
            if (now >= next) { next = now + 100; EconomyTest.sendExx(a); EconomyTest.sendExx(b); }
            EconomyTest.drain(a, 4);
            while (answerAt.size() < a.answers.size()) answerAt.add(System.currentTimeMillis());
            EconomyTest.drain(b, 2);
        } while (System.currentTimeMillis() < end);
    }

    static void placeB(float dist) throws Exception {
        float[] p = {a.x, a.y, a.z + dist};
        EconomyTest.teleport(b, p);
        a.yaw = 0f;   // facing +z = towards B
        holdBoth(1500);
    }

    // ------------------------------------------------------------------ casting as the client does

    static final class Cast { int skill, hq; long tCgs, tEs4, tEs5; int answers0; }

    static int sid(String name) { return EconomyTest.skillIds.get(name); }

    static Cast start(String spell) throws Exception {
        Cast k = new Cast();
        k.skill = sid(spell);
        k.hq = ++a.hq;
        k.answers0 = a.answers.size();
        Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, EconomyTest.src(a, k.skill), EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", k.hq);
        EconomyTest.msgs.set(cgs, "SkillType", k.skill);
        EconomyTest.send(a, cgs);
        k.tCgs = System.currentTimeMillis();
        return k;
    }

    static void es(Cast k, int state) throws Exception {
        long src = EconomyTest.src(a, k.skill), dst = EconomyTest.serverGuid(a, a.playerObj);
        Object es = EconomyTest.msgs.create(EconomyTest.P_ES, src, dst);
        EconomyTest.msgs.set(es, "hQ", k.hq);
        EconomyTest.msgs.set(es, "hR", state);
        EconomyTest.msgs.set(es, "SkillType", k.skill);
        if (state == 5) {
            // aim from A's eyes at B's chest: rotation*(0,0,1) = direction (as SpellTest.cast)
            float[] from = {a.x, a.y + 1.5f, a.z}, to = {b.x, b.y + 1.2f, b.z};
            float dx = to[0] - from[0], dy = to[1] - from[1], dz = to[2] - from[2];
            float yaw = (float) Math.atan2(dx, dz), el = (float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
            float sy = (float) Math.sin(yaw / 2), cy = (float) Math.cos(yaw / 2), sx = (float) Math.sin(-el / 2), cx = (float) Math.cos(-el / 2);
            java.lang.reflect.Constructor<?> jc = Class.forName("jei").getDeclaredConstructor(float.class, float.class, float.class, float.class);
            jc.setAccessible(true);
            EconomyTest.msgs.set(es, "hS", Boolean.TRUE);
            EconomyTest.msgs.set(es, "Position", new spenefett.util.SFVector3(from[0], from[1], from[2]));
            EconomyTest.msgs.set(es, "Rotation", jc.newInstance(cy * sx, cx * sy, -sy * sx, cy * cx));
            EconomyTest.msgs.set(es, "hT", Double.valueOf(0.5));
        } else {
            EconomyTest.msgs.set(es, "hS", Boolean.FALSE);
        }
        EconomyTest.send(a, es);
        if (state == 4) k.tEs4 = System.currentTimeMillis(); else k.tEs5 = System.currentTimeMillis();
    }

    /** Full cast: cgs, charge, es 4 (release), the attack time, es 5 (the client's attack timer ran out). */
    static Cast cast(String spell) throws Exception {
        Cast k = start(spell);
        holdBoth(chargeMs);
        es(k, 4);
        long fire = Math.round(attackMs * fireFrac);
        holdBoth(fire);
        es(k, 5);
        holdBoth(attackMs - fire);   // the client's attack timer: nothing else starts before it ends
        return k;
    }

    /** First answer of a proxy id for this cast's skill + session after index from; [index, time] or null. */
    static long[] answer(Cast k, int proxyId, int from) {
        for (int i = from; i < a.answers.size(); i++) {
            Object m = a.answers.get(i);
            try {
                if (EconomyTest.msgs.codec().classOf(m).id != proxyId) continue;
                if (EconomyTest.msgs.getInt(m, "SkillType") != k.skill) continue;
                int hq = EconomyTest.msgs.getInt(m, "hQ");
                if (hq != k.hq) continue;
                return new long[] {i, i < answerAt.size() ? answerAt.get(i) : -1};
            } catch (Exception ignored) { }
        }
        return null;
    }

    /** 7961 hqm answers to item moves: eAN false = refused (aXI says why), true = done. */
    static int moveFailed(int from) { return hqm(from, false); }
    static int moveOk(int from) { return hqm(from, true); }

    static int hqm(int from, boolean done) {
        int n = 0;
        for (int i = from; i < a.answers.size(); i++) {
            Object m = a.answers.get(i);
            try {
                if (EconomyTest.msgs.codec().classOf(m).id != 388) continue;
                Object v = EconomyTest.getF(m, "eAN");
                if (Boolean.valueOf(done).equals(v)) n++;
            } catch (Exception ignored) { }
        }
        return n;
    }

    static int notifs(int from, String name) {
        int n = 0;
        for (int i = from; i < a.answers.size(); i++) {
            Object m = a.answers.get(i);
            try {
                if (EconomyTest.msgs.codec().classOf(m).id != EconomyTest.P_HEU) continue;
                if (EconomyTest.notif(EconomyTest.msgs.getInt(m, "aKM")).contains(name)) n++;
            } catch (Exception ignored) { }
        }
        return n;
    }

    /** /skill_stop_all + /skill_remove_cooldown_timers + vital stats max for A (as SpellTest.reset / refill). */
    static void reset() throws Exception {
        Object lgn = EconomyTest.msgs.create(P_LGN, Guid.make(a.node, 14, 125), EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(lgn, "mL", 13);
        EconomyTest.send(a, lgn);
        Object hhh = EconomyTest.msgs.create(EconomyTest.P_HHH, EconomyTest.proxyGuid(a), EconomyTest.serverGuid(a, a.playerObj));
        EconomyTest.msgs.set(hhh, "ConfigType", 4);
        wrap(a, hhh);
        ParryTest.refill(a);
        holdBoth(1500);
    }

    static void wrap(EconomyTest.C c, Object inner) throws Exception {
        Object bc = EconomyTest.msgs.create(EconomyTest.P_BC, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(bc, "bJ", inner);
        EconomyTest.send(c, bc);
    }

    // ------------------------------------------------------------------ phases

    static List<String> phaseLock(int n) throws Exception {
        List<String> res = new ArrayList<String>();
        long sum = 0, max = 0, min = Long.MAX_VALUE;
        int got = 0;
        for (int i = 0; i < Math.min(n, 10); i++) {
            reset();
            Cast k = cast("s_Heal Other");
            holdBoth(1500);
            long[] stop = answer(k, P_AOW, k.answers0), ref = answer(k, P_IKW, k.answers0);
            String line = String.format("LOCK #%d s_Heal Other: es4 +%d ms after cgs, es5 +%d after es4; server stop 4618 %s%s", i + 1,
                    k.tEs4 - k.tCgs, k.tEs5 - k.tEs4, stop == null ? "NOT SEEN" : "+" + (stop[1] - k.tEs5) + " ms after es5 (+" + (stop[1] - k.tEs4) + " after es4)",
                    ref == null ? "" : " REFUSED (ikw)");
            out.println(EconomyTest.ts() + " " + line);
            if (stop != null) { long d = stop[1] - k.tEs5; sum += d; got++; max = Math.max(max, d); min = Math.min(min, d); }
        }
        res.add(String.format("RESULT LOCK es5 -> server stop (client stays locked until it arrives): n=%d mean=%.0f ms min=%d max=%d (local stack, ~0 ms network)",
                got, got == 0 ? 0.0 : (double) sum / got, got == 0 ? 0 : min, max));
        return res;
    }

    static List<String> phaseNext() throws Exception {
        List<String> res = new ArrayList<String>();
        long[] offs = {100, 150, 200, 250, 300, 350, 450, 600, 700, 750, 800};
        for (long d : offs) {
            reset();
            Cast x = start("s_Heal Other");
            holdBoth(chargeMs);
            es(x, 4);
            Cast y = null;
            long rel = System.currentTimeMillis(), es5At = rel + Math.round(attackMs * fireFrac), yAt = rel + d;
            boolean sent5 = false;
            while (!sent5 || y == null) {
                long now = System.currentTimeMillis();
                if (!sent5 && now >= es5At) { es(x, 5); sent5 = true; }
                if (y == null && now >= yAt) y = start("s_Sacrifice");
                holdBoth(2);
            }
            holdBoth(800);
            long[] stopX = answer(x, P_AOW, x.answers0), refY = answer(y, P_IKW, y.answers0), stopY = answer(y, P_AOW, y.answers0);
            String line = String.format("NEXT Sacrifice started %d ms after Heal Other's release (es4; its es5 at +%d): %s", d,
                    x.tEs5 - x.tEs4,
                    (refY != null ? "REFUSED (ikw)" : stopY != null ? "stopped by server (aow)" : "ACCEPTED (charging)")
                    + (refY != null ? ", caster notices SKILL_NOT_STARTED: " + notifs(y.answers0, "SKILL_NOT_STARTED") : ""));
            out.println(EconomyTest.ts() + " " + line);
            res.add("RESULT " + line);
            // let Y go (client abort) so the next trial starts clean
            Object aow = EconomyTest.msgs.create(P_AOW, EconomyTest.src(a, y.skill), EconomyTest.serverGuid(a, a.playerObj));
            EconomyTest.msgs.set(aow, "SkillType", y.skill);
            EconomyTest.msgs.set(aow, "hQ", y.hq);
            EconomyTest.msgs.set(aow, "aNl", Boolean.FALSE);
            EconomyTest.msgs.set(aow, "aNm", Boolean.TRUE);
            EconomyTest.send(a, aow);
            holdBoth(500);
        }
        return res;
    }

    static List<String> phaseSpam() throws Exception {
        List<String> res = new ArrayList<String>();
        reset();
        out.println(EconomyTest.ts() + " SPAM-BEGIN five s_Heal Other sequences, 10 ms apart");
        int a0 = a.answers.size(), g0 = glChecks().size();
        for (int i = 0; i < 5; i++) {
            Cast k = start("s_Heal Other");
            holdBoth(10);
            es(k, 4);
            holdBoth(10);
            es(k, 5);
            holdBoth(10);
        }
        holdBoth(3000);
        int ikw = 0, aow = 0;
        for (int i = a0; i < a.answers.size(); i++) {
            int id = EconomyTest.msgs.codec().classOf(a.answers.get(i)).id;
            if (id == P_IKW) ikw++;
            if (id == P_AOW) aow++;
        }
        out.println(EconomyTest.ts() + " SPAM-END");
        int performed = glChecks().size() - g0;
        res.add("RESULT SPAM 5 x Heal Other in 150 ms: " + ikw + " ikw refusals, " + aow + " aow stops, performed (GL spell checks) " + performed
                + ", SKILL_NOT_STARTED notices " + notifs(a0, "SKILL_NOT_STARTED"));
        return res;
    }

    static List<String> phaseSwap(EconomyTest.Obj staff, EconomyTest.Obj sword, long root, long hands) throws Exception {
        List<String> res = new ArrayList<String>();
        long dst = EconomyTest.serverGuid(a, a.playerObj);
        long[] gaps = {700, 400, 250, 200, 150, 120, 100, 60, 0};
        int staff0 = countItems(a, "r_Alfar Staff"), sword0 = countItems(a, "r_Leafblade");
        for (long g : gaps) {
            reset();
            holdBoth(800);
            int a0 = a.answers.size();
            for (int i = 0; i < 6; i++) {
                EconomyTest.Obj it = i % 2 == 0 ? sword : staff;
                EconomyTest.moveItem(a, dst, it, root, hands, root, -1);
                holdBoth(Math.max(1, g));
            }
            holdBoth(1500);
            int blocked = notifs(a0, "PAPERDOLL_BLOCKED"), failed = moveFailed(a0), ok = moveOk(a0);
            String line = String.format("SWAP 6 moves %d ms apart: %d refused by the server (7961 hqm OPERATION_FAILED = chat \"The Inventory operation has failed\"), %d done, %d PAPERDOLL_BLOCKED notices; item objects: staffs %d, swords %d",
                    g, failed, ok, blocked, countItems(a, "r_Alfar Staff"), countItems(a, "r_Leafblade"));
            out.println(EconomyTest.ts() + " " + line);
            res.add("RESULT " + line);
        }
        res.add("RESULT SWAP items before " + staff0 + " staff / " + sword0 + " sword, after " + countItems(a, "r_Alfar Staff") + " / " + countItems(a, "r_Leafblade"));
        // the staff back in the hands for the heal phase
        reset();
        EconomyTest.moveItem(a, dst, staff, root, hands, root, -1);
        holdBoth(2000);
        ParryTest.unsheathe(a);
        holdBoth(800);
        return res;
    }

    static final Pattern NUM = Pattern.compile("(-?\\d+\\.\\d+(?:[Ee]-?\\d+)?)");

    static float health(EconomyTest.C c) {
        EconomyTest.Obj p = c.objs.get(c.playerObj);
        if (p == null) return -1;
        for (Map.Entry<String, String> e : p.attrs.entrySet()) {
            if (!e.getKey().endsWith("#352")) continue;
            Matcher m = NUM.matcher(e.getValue());
            float v = -1;
            while (m.find()) v = Float.parseFloat(m.group(1));
            return v;
        }
        return -1;
    }

    /** B sets its own Health (cds cpc 2 = efr.cL set value; cpc 1 = fw adds). */
    static void setHealth(EconomyTest.C c, float v) throws Exception {
        Object cds = EconomyTest.msgs.create(P_CDS, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cds, "cpc", 2);
        EconomyTest.msgs.set(cds, "AttributeType", 352);
        EconomyTest.msgs.set(cds, "dzS", v);
        wrap(c, cds);
    }

    static float attr(EconomyTest.C c, int tj) {
        EconomyTest.Obj p = c.objs.get(c.playerObj);
        if (p == null) return -1;
        for (Map.Entry<String, String> e : p.attrs.entrySet()) {
            if (!e.getKey().endsWith("#" + tj)) continue;
            Matcher m = NUM.matcher(e.getValue());
            float v = -1;
            while (m.find()) v = Float.parseFloat(m.group(1));
            return v;
        }
        return -1;
    }

    static void setAttr(EconomyTest.C c, int tj, float v) throws Exception {
        Object cds = EconomyTest.msgs.create(P_CDS, EconomyTest.proxyGuid(c), EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cds, "cpc", 2);
        EconomyTest.msgs.set(cds, "AttributeType", tj);
        EconomyTest.msgs.set(cds, "dzS", v);
        wrap(c, cds);
    }

    /** B's replicated attributes except the vital stats (they regenerate): key -> description. */
    static Map<String, String> otherAttrs(EconomyTest.C c) {
        Map<String, String> m = new java.util.TreeMap<String, String>();
        EconomyTest.Obj p = c.objs.get(c.playerObj);
        if (p == null) return m;
        for (Map.Entry<String, String> e : p.attrs.entrySet())
            if (!e.getKey().endsWith("#352") && !e.getKey().endsWith("#384") && !e.getKey().endsWith("#400")) m.put(e.getKey(), e.getValue());
        return m;
    }

    static List<String> phaseHeal(int n, String dists, String spells) throws Exception {
        List<String> res = new ArrayList<String>();
        for (String ds : dists.split(",")) {
            float d = Float.parseFloat(ds);
            placeB(d);
            for (String spell : spells.split(",")) {
                int hits = 0, refused = 0, fizzled = 0, performed = 0;
                for (int i = 0; i < n; i++) {
                    reset();
                    ParryTest.refill(b);
                    holdBoth(600);
                    boolean damage = spell.equals("s_Unholy Caress"), mana = spell.equals("s_Lend Mana"), other = spell.equals("s_Bless Other");
                    if (!damage) setHealth(b, 40f);
                    if (mana) setAttr(b, 384, 20f);
                    holdBoth(1200);
                    float h0 = mana ? attr(b, 384) : health(b);
                    Map<String, String> o0 = otherAttrs(b);
                    int g0 = glChecks().size();
                    Cast k = cast(spell);
                    holdBoth(spell.equals("s_Sacrifice") ? 5000 : 3500);
                    float h1 = mana ? attr(b, 384) : health(b);
                    Map<String, String> o1 = otherAttrs(b);
                    StringBuilder changed = new StringBuilder();
                    for (Map.Entry<String, String> e : o1.entrySet()) if (!e.getValue().equals(o0.get(e.getKey()))) changed.append(e.getKey()).append(' ');
                    boolean hit = damage ? h1 < h0 - 5f : other ? changed.length() > 0 : h1 > h0 + 10f;
                    if (hit) hits++;
                    List<String> gl = glChecks();
                    String check = gl.size() > g0 ? gl.get(gl.size() - 1) : "no spell check (not performed)";
                    if (gl.size() > g0) performed++;
                    if (check.contains("-> fizzled")) fizzled++;
                    if (answer(k, P_IKW, k.answers0) != null) refused++;
                    out.println(EconomyTest.ts() + String.format(" HEAL %s at %.0f m #%d: B %s %.1f -> %.1f, other attributes changed: [%s] %s | %s", spell, d, i + 1, mana ? "mana" : "health", h0, h1, changed.toString().trim(), hit ? "HIT" : "no effect", check));
                }
                String line = String.format("HEAL %-15s at %4.1f m: %d / %d landed (health / mana rose, Unholy: health fell, Bless: an attribute changed); performed %d, fizzled %d, refused starts %d", spell, d, hits, n, performed, fizzled, refused);
                out.println(EconomyTest.ts() + " " + line);
                res.add("RESULT " + line);
            }
        }
        return res;
    }
}
