package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;
import spenefett.gamelogic.framework.object.specialeffect.SFSpecialEffectConfig;

/**
 * [spell effects 2026-10-23, notes/spell_effects.md] TEST ONLY. What each player receives for a spell's visuals: caster A,
 * target B (10 m north of A) and bystander C (8 m east, 5 m north of A) on the private spell-test stack
 * ({@code spelltest_stack.sh}, never the live stack). A gets the spells as in {@link SpellTest} and casts them at B (missiles
 * DIRECT at B's chest and GROUND 0.9 m in front of B, line spells at B, area line spells also at the ground, sphere /
 * self-centred spells NEAR). Every client records
 * <ul>
 * <li>13062 ccc special-effect configs (proxy 823): effect name (abs(hashCode) of the name, lut.sl), sender (jnw subscription
 *     manager (S,8,4) for effects on an object, kjm positional distributor (S,8,14) for ground / engine-only effects),
 *     StartTime against this client's clock, target, power;</li>
 * <li>11033 brv creates / removes of missile objects (ObjectType 70) and effect state objects (ObjectType 73, the lasting
 *     Duration -2 effects).</li>
 * </ul>
 * A server StartTime is compared with the receiving client's connection clock (the Frontend's TimeSync base): an effect whose
 * definition has OverWriteStartTimeWithCurrentTime FALSE is scheduled at that StartTime on the client (hvt.c / X), so a
 * difference of more than a second is reported as LATE (it shows that many seconds late, or never).
 * <pre>
 * spelltest_stack.sh client-class dfhost.frontend.SpellFxTest --spells spells.txt [--only regex] [--settle ms]
 * </pre>
 */
public final class SpellFxTest {
    static final int P_CCC = 823;
    static final int MISSILE = 70, EFFECT_STATE = 73;

    static final Map<Integer, String> fxName = new HashMap<Integer, String>();
    static final Map<String, Boolean> fxOverwrite = new HashMap<String, Boolean>();
    static final Map<String, Double> fxDuration = new HashMap<String, Double>();
    static final Map<TwoPlayerTest.P, Long> clock0 = new HashMap<TwoPlayerTest.P, Long>();
    static final Map<TwoPlayerTest.P, Set<Long>> missiles = new HashMap<TwoPlayerTest.P, Set<Long>>();
    static final Map<TwoPlayerTest.P, Set<Long>> states = new HashMap<TwoPlayerTest.P, Set<Long>>();
    /** per cast label -> per client tag -> events */
    static final Map<String, Map<String, List<String>>> perCast = new LinkedHashMap<String, Map<String, List<String>>>();
    static String castLabel = "setup";
    static int late = 0, rejected = 0;

    public static void main(String[] args) throws Exception {
        int port = 21860;
        String spellsFile = null, only = null;
        long settle = 4000;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--spells")) spellsFile = args[++i];
            else if (args[i].equals("--only")) only = args[++i];
            else if (args[i].equals("--settle")) settle = Long.parseLong(args[++i]);
            else if (args[i].equals("--rapid")) rapid = Integer.parseInt(args[++i]);
            else if (args[i].equals("--monster")) monsterSecs = Integer.parseInt(args[++i]);
            else if (args[i].equals("--gaps")) { gaps.clear(); for (String g : args[++i].split(",")) gaps.add(Long.valueOf(g)); }
            else if (args[i].equals("--charge")) chargeMs = Long.parseLong(args[++i]);
            else if (args[i].equals("--rapid-spells")) rapidSpells = args[++i].split(",");
        }
        java.io.PrintStream out = TwoPlayerTest.out;
        loadEffects();
        out.println("special effects known: " + fxName.size());
        Map<String, Integer> ids = SpellTest.skillIds(new File(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/skilltree.xml")));
        List<SpellTest.Spell> spells = new ArrayList<SpellTest.Spell>();
        BufferedReader br = new BufferedReader(new FileReader(spellsFile));
        for (String l; (l = br.readLine()) != null; ) {
            String[] f = l.trim().split("\\|");
            if (f.length < 7) continue;
            if (only != null && !f[0].matches(only)) continue;
            SpellTest.Spell s = new SpellTest.Spell();
            s.name = f[0]; s.cat = f[1]; s.cls = f[2]; s.ti = f[3]; s.sub = f[4]; s.len = Float.parseFloat(f[5]); s.radius = Float.parseFloat(f[6]);
            Integer id = ids.get(s.name);
            if (id == null) { out.println("unknown skill " + s.name); continue; }
            s.id = id;
            spells.add(s);
        }
        br.close();
        try { SpellTest.terrain = new dfhost.terrain.TerrainHeight(new File(dfhost.Home.path("data/dev/dfdata")), true, 64); }
        catch (Throwable e) { out.println("terrain unavailable: " + e); }

        TwoPlayerTest.portArg = port;
        TwoPlayerTest.msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        TwoPlayerTest.t0 = System.currentTimeMillis();
        TwoPlayerTest.tap = new TwoPlayerTest.Tap() {
            public void accept(TwoPlayerTest.P c, Record r) throws Exception { tap(c, r); }
        };
        Random rnd = new Random();
        long stamp = System.currentTimeMillis() % 100000;
        TwoPlayerTest.P a = new TwoPlayerTest.P("A", "fxa" + stamp), b = new TwoPlayerTest.P("B", "fxb" + stamp), c = new TwoPlayerTest.P("C", "fxc" + stamp);
        for (TwoPlayerTest.P p : new TwoPlayerTest.P[] {a, b, c}) {
            TwoPlayerTest.all.add(p);
            missiles.put(p, new HashSet<Long>());
            states.put(p, new HashSet<Long>());
        }
        clock0.put(a, System.currentTimeMillis());
        if (!TwoPlayerTest.enter(a, rnd, null)) return;
        float[] at = {a.sx, a.sy, a.sz};
        SpellTest.base = at;
        SpellTest.place(a, at[0], at[2]);
        clock0.put(b, System.currentTimeMillis());
        if (!TwoPlayerTest.enter(b, rnd, a)) return;
        long bSpawn = System.currentTimeMillis();
        clock0.put(c, System.currentTimeMillis());
        if (!TwoPlayerTest.enter(c, rnd, a)) return;
        SpellTest.place(b, at[0], at[2] + 10f);
        SpellTest.place(c, at[0] + 8f, at[2] + 5f);
        TwoPlayerTest.holdStill(3000);
        if (!SpellTest.gmSetup(a, spells, ids)) return;
        if (rapid > 0 && !SpellTest.gmSetup(b, spells, ids)) return;
        long wait = bSpawn + 125000L - System.currentTimeMillis();
        if (wait > 0) { out.println(TwoPlayerTest.ts() + " waiting " + wait / 1000 + " s for B's spawn protection"); TwoPlayerTest.holdStill(wait); }

        int spot = 0;
        for (SpellTest.Spell s : spells) {
            if (!a.skillObj.containsKey(s.id)) { out.println("no skill object for " + s.name); continue; }
            boolean missile = s.cls.equals("SFContainerMissileSpell");
            boolean line = s.ti.equals("TargetInfo_Line");
            boolean area = s.sub.contains("SFAreaModificationSkill");
            List<String> modes = new ArrayList<String>();
            if (missile) { modes.add("DIRECT"); modes.add("GROUND"); }
            else if (line) { modes.add("DIRECT"); if (area) modes.add("GROUND"); }
            else modes.add("NEAR");
            for (String mode : modes) {
                float ax = at[0] - SpellTest.SPOTS[spot++ % SpellTest.SPOTS.length], az = at[2];
                float dist = missile ? 10f : mode.equals("NEAR") ? 1.5f : Math.min(8f, s.len * 0.6f);
                SpellTest.place(a, ax, az);
                SpellTest.place(b, ax, az + dist);
                SpellTest.place(c, ax + 8f, az + 5f);
                SpellTest.reset(a);
                SpellTest.refill(a); SpellTest.refill(b);
                TwoPlayerTest.holdStill(1500);
                castLabel = s.name + " " + mode;
                perCast.put(castLabel, new LinkedHashMap<String, List<String>>());
                float[] from = {a.x, a.y + 1.5f, a.z};
                float[] to;
                if (mode.equals("GROUND")) {
                    float gz = b.z - SpellTest.GROUND_OFFSET;
                    to = new float[] {b.x, SpellTest.terrain == null ? b.y : SpellTest.terrain.heightAt(b.x, gz), gz};
                } else to = new float[] {b.x, b.y + 1.2f, b.z};
                out.println();
                out.println(TwoPlayerTest.ts() + " ==== CAST " + castLabel);
                SpellTest.cast(a, s.id, from, to);
                TwoPlayerTest.holdStill(settle);
                castLabel = "between casts";
            }
        }
        if (rapid > 0) rapidBlock(a, b, c, spells, at);   // after the single casts (--only "x^" to run the rapid block alone)
        if (monsterSecs > 0) monsterBlock(a, b, c, at);
        out.println();
        out.println("==== SUMMARY (per cast: what each player received) ====");
        for (Map.Entry<String, Map<String, List<String>>> e : perCast.entrySet()) {
            out.println(e.getKey());
            for (String tag : new String[] {"A", "B", "C"}) {
                List<String> l = e.getValue().get(tag);
                out.println("   " + tag + ": " + (l == null ? "-" : l.toString()));
            }
        }
        for (String line : rapidSummary) out.println(line);
        out.println("LATE effects (OverWrite FALSE with a StartTime more than 1 s off the client's clock): " + late);
        out.println("effects the client rejects (power outside (0,1]): " + rejected);
        a.login.c.close(); b.login.c.close(); c.login.c.close();
    }

    static int rapid = 0, monsterSecs = 0;
    static float monsterRange = Float.parseFloat(System.getProperty("spellfx.monsterRange", "25"));

    static long records(TwoPlayerTest.P p) { long n = 0; for (Map.Entry<String, Integer> e : p.got.entrySet()) if (!e.getKey().startsWith("brv aGI")) n += e.getValue(); return n; }

    /** [missiles for all] a GM-spawned r_Goblin Scout (an archer) 15 m from A and B, left to shoot for monsterSecs s;
     *  every client should receive its arrows (missile creates) - before the kw override nobody did (aiP 0). */
    static void monsterBlock(TwoPlayerTest.P a, TwoPlayerTest.P b, TwoPlayerTest.P c, float[] at) throws Exception {
        java.io.PrintStream out = TwoPlayerTest.out;
        float ax = at[0] - 30f, az = at[2];
        SpellTest.place(a, ax, az); SpellTest.place(b, ax, az + 10f); SpellTest.place(c, ax + 8f, az + 5f);
        TwoPlayerTest.holdStill(2000);
        long player = TwoPlayerTest.serverGuid(a, a.playerObj);
        Object jrk = SpellTest.create(a, SpellTest.P_JRK, Guid.make(a.serverNode, Guid.os(a.playerObj), 0));
        TwoPlayerTest.msgs.set(jrk, "bt", SpellTest.F_SPAWN);
        TwoPlayerTest.msgs.set(jrk, "ResourceType", 102016);
        TwoPlayerTest.msgs.set(jrk, "DisplayName", "r_Goblin Scout");
        TwoPlayerTest.msgs.set(jrk, "SourceObjectGUID", player);
        TwoPlayerTest.msgs.set(jrk, "TargetObjectGUID", player);
        Object bc = SpellTest.create(a, SpellTest.P_BC, player);
        TwoPlayerTest.msgs.set(bc, "bJ", jrk);
        castLabel = "MONSTER goblin scout " + monsterSecs + " s";
        perCast.put(castLabel, new LinkedHashMap<String, List<String>>());
        a.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(bc)));
        out.println(TwoPlayerTest.ts() + " ==== " + castLabel + ": GM spawn r_Goblin Scout next to A, then everybody steps " + monsterRange + " m away (bow range)");
        TwoPlayerTest.holdStill(3000);
        SpellTest.place(a, ax, az + monsterRange); SpellTest.place(b, ax + 3f, az + monsterRange); SpellTest.place(c, ax - 3f, az + monsterRange);
        long end = System.currentTimeMillis() + monsterSecs * 1000L, refill = 0;
        while (System.currentTimeMillis() < end) {
            if (System.currentTimeMillis() > refill) { SpellTest.refill(a); SpellTest.refill(b); SpellTest.refill(c); refill = System.currentTimeMillis() + 5000; }
            TwoPlayerTest.holdStill(500);
        }
        TwoPlayerTest.holdStill(3000);
        for (String tag : new String[] {"A", "B", "C"}) {
            List<String> l = perCast.get(castLabel).get(tag);
            Map<String, Integer> n = new java.util.TreeMap<String, Integer>();
            if (l != null) for (String e : l) bump(n, e.replaceAll(" LATE.*", " LATE"));
            rapidSummary.add(castLabel + " " + tag + " received: " + n);
        }
        castLabel = "between casts";
    }
    static final Map<String, Long> stateBorn = new HashMap<String, Long>();
    static long chargeMs = 1250;
    static final List<Long> gaps = new ArrayList<Long>(java.util.Arrays.asList(Long.valueOf(150)));
    static String[] rapidSpells = {"s_Fireball", "s_Firebolt"};
    static final List<String> rapidSummary = new ArrayList<String>();
    static final Map<String, Integer> rapidCasts = new java.util.TreeMap<String, Integer>();
    static final Map<Integer, String> skillNames = new HashMap<Integer, String>();

    static String skillName(int id) { String n = skillNames.get(id); return n == null ? String.valueOf(id) : n; }

    static void bump(Map<String, Integer> m, String k) { Integer v = m.get(k); m.put(k, v == null ? 1 : v + 1); }

    /** [rapid casts] one player's cast loop: cgs -> charge -> es hR 4 -> 150 ms -> es hR 5 aimed at the other's chest -> gap -> next. */
    static final class Caster {
        final TwoPlayerTest.P p, target; final int[] skills; int k, phase, hq, sent; long at;
        Caster(TwoPlayerTest.P p, TwoPlayerTest.P target, int[] skills, long at) { this.p = p; this.target = target; this.skills = skills; this.at = at; }
        int skill() { return skills[k % skills.length]; }
        boolean busy(int n) { return sent < n || phase != 0; }
        void step(long now, long gap) throws Exception {
            if (now < at) return;
            Msgs msgs = TwoPlayerTest.msgs;
            long src = p.skillObj.get(skill()), dst = TwoPlayerTest.serverGuid(p, p.playerObj);
            if (phase == 0) {
                hq = ++p.session_id;
                Object cgs = msgs.create(TwoPlayerTest.P_CGS, src, dst);
                msgs.set(cgs, "ConfigType", 0); msgs.set(cgs, "hQ", hq); msgs.set(cgs, "SkillType", skill());
                p.login.c.send(SelfTest.toRecord(msgs.toFrame(cgs)));
                phase = 1; at = now + chargeMs;
            } else if (phase == 1) {
                Object es4 = msgs.create(TwoPlayerTest.P_ES, src, dst);
                msgs.set(es4, "hQ", hq); msgs.set(es4, "hR", 4); msgs.set(es4, "SkillType", skill()); msgs.set(es4, "hS", Boolean.FALSE);
                p.login.c.send(SelfTest.toRecord(msgs.toFrame(es4)));
                phase = 2; at = now + 150;
            } else {
                float[] from = {p.x, p.y + 1.5f, p.z}, to = {target.x, target.y + 1.2f, target.z};
                float dx = to[0] - from[0], dy = to[1] - from[1], dz = to[2] - from[2];
                float yaw = (float) Math.atan2(dx, dz), el = (float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
                p.yaw = yaw;
                float sy = (float) Math.sin(yaw / 2), cy = (float) Math.cos(yaw / 2), sx = (float) Math.sin(-el / 2), cx = (float) Math.cos(-el / 2);
                java.lang.reflect.Constructor<?> jc = Class.forName("jei").getDeclaredConstructor(float.class, float.class, float.class, float.class);
                jc.setAccessible(true);
                Object es = msgs.create(TwoPlayerTest.P_ES, src, dst);
                msgs.set(es, "hQ", hq); msgs.set(es, "hR", 5); msgs.set(es, "SkillType", skill()); msgs.set(es, "hS", Boolean.TRUE);
                msgs.set(es, "Position", new spenefett.util.SFVector3(from[0], from[1], from[2]));
                msgs.set(es, "Rotation", jc.newInstance(cy * sx, cx * sy, -sy * sx, cy * cx));
                msgs.set(es, "hT", Double.valueOf(0.5));
                p.login.c.send(SelfTest.toRecord(msgs.toFrame(es)));
                bump(rapidCasts, p.tag + " " + skillName(skill()));
                sent++; k++;
                phase = 0; at = now + gap;
            }
        }
    }

    /** [rapid casts] A and B cast at each other (Fireball / Firebolt alternately) with only `gap` ms between one cast's
     *  release and the next charge, B half a cycle behind A; C watches 8 m to the side. Every client should receive every
     *  impact effect; the per-client totals show what got lost. */
    static void rapidBlock(TwoPlayerTest.P a, TwoPlayerTest.P b, TwoPlayerTest.P c, List<SpellTest.Spell> spells, float[] at) throws Exception {
        java.io.PrintStream out = TwoPlayerTest.out;
        List<Integer> ids = new ArrayList<Integer>();
        for (String n : rapidSpells) for (SpellTest.Spell s : spells) if (s.name.equals(n)) { ids.add(s.id); skillNames.put(s.id, s.name); }
        int[] sk = new int[ids.size()];
        for (int i = 0; i < sk.length; i++) sk[i] = ids.get(i);
        for (int s : sk) if (!a.skillObj.containsKey(s) || !b.skillObj.containsKey(s)) { out.println("rapid: " + skillName(s) + " missing on A or B"); return; }
        if (sk.length == 0) { out.println("rapid: no spells"); return; }
        int spot = 0;
        for (long gap : gaps) {
            float ax = at[0] - SpellTest.SPOTS[spot++ % SpellTest.SPOTS.length], az = at[2];
            SpellTest.place(a, ax, az); SpellTest.place(b, ax, az + 10f); SpellTest.place(c, ax + 8f, az + 5f);
            SpellTest.reset(a); SpellTest.reset(b);
            SpellTest.refill(a); SpellTest.refill(b);
            TwoPlayerTest.holdStill(2500);
            castLabel = "RAPID gap " + gap + " ms";
            perCast.put(castLabel, new LinkedHashMap<String, List<String>>());
            rapidCasts.clear();
            long[] rec0 = {records(a), records(b), records(c)};
            long now = System.currentTimeMillis(), cycle = chargeMs + 150 + gap;
            Caster ca = new Caster(a, b, sk, now), cb = new Caster(b, a, sk, now + cycle / 2);
            out.println(TwoPlayerTest.ts() + " ==== " + castLabel + ": " + rapid + " casts each, charge " + chargeMs + " ms, cycle " + cycle + " ms");
            long lastRefill = now;
            while (ca.busy(rapid) || cb.busy(rapid)) {
                now = System.currentTimeMillis();
                if (ca.busy(rapid)) ca.step(now, gap);
                if (cb.busy(rapid)) cb.step(now, gap);
                if (now - lastRefill > 6000) { SpellTest.refill(a); SpellTest.refill(b); lastRefill = now; }
                TwoPlayerTest.holdStill(10);
            }
            TwoPlayerTest.holdStill(4000);
            rapidSummary.add(castLabel + ": casts released " + rapidCasts + "; records received (all kinds, incl. positions) A " + (records(a) - rec0[0]) + ", B " + (records(b) - rec0[1]) + ", C " + (records(c) - rec0[2]));
            for (String tag : new String[] {"A", "B", "C"}) {
                List<String> l = perCast.get(castLabel).get(tag);
                Map<String, Integer> n = new java.util.TreeMap<String, Integer>();
                if (l != null) for (String e : l) bump(n, e.replaceAll(" LATE.*", " LATE"));
                rapidSummary.add("   " + tag + " received: " + n);
            }
            castLabel = "between casts";
        }
    }

    static double clientClock(TwoPlayerTest.P c) {
        Long t = clock0.get(c);
        return t == null ? -1 : (System.currentTimeMillis() - t) / 1000.0;
    }

    static void add(TwoPlayerTest.P c, String ev) {
        Map<String, List<String>> m = perCast.get(castLabel);
        if (m == null) return;
        List<String> l = m.get(c.tag);
        if (l == null) { l = new ArrayList<String>(); m.put(c.tag, l); }
        l.add(ev);
    }

    static String describe(SFSpecialEffectConfig cfg, TwoPlayerTest.P c, StringBuilder flags) {
        String name = fxName.get(cfg.SpecialEffectType);
        if (name == null) name = "type" + cfg.SpecialEffectType;
        Boolean ow = fxOverwrite.get(name);
        double now = clientClock(c);
        double off = cfg.StartTime - now;
        if (ow != null && !ow && Math.abs(off) > 1.0) { flags.append(String.format(" LATE %+.1fs", off)); late++; }
        if ((cfg.ConfigType & 0x10) != 0 && (cfg.Power <= 0f || cfg.Power > 1f)) { flags.append(" POWER-REJECTED"); rejected++; }
        return String.format("%s ow=%s cfg=0x%x start=%.2f (client clock %.2f, %+.1fs) target=%s at %s src=%s dur=%.2f power=%.2f engineOnly=%s",
                name, ow, cfg.ConfigType, cfg.StartTime, now, off, guid(cfg.TargetObjectGUID), vec(cfg.TargetPosition), vec(cfg.SourcePosition),
                cfg.Duration, cfg.Power, cfg.TargetObjectExistsInEngineOnly);
    }

    static void tap(TwoPlayerTest.P c, Record r) throws Exception {
        Msgs msgs = TwoPlayerTest.msgs;
        if (r.type == P_CCC) {
            Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
            SFSpecialEffectConfig cfg = (SFSpecialEffectConfig) msgs.get(m, "dxf");
            if (cfg == null) return;
            StringBuilder flags = new StringBuilder();
            String d = describe(cfg, c, flags);
            int sender = Guid.obj(r.src);
            String via = sender == 14 ? "kjm(positional)" : sender == 4 ? "jnw(target subscribers)" : Guid.str(r.src);
            TwoPlayerTest.out.println(TwoPlayerTest.ts() + "   " + c.tag + ": FX ccc " + Guid.str(msgs.getGuid(m, "kl")) + " via " + via + ": " + d + flags);
            String name = fxName.get(cfg.SpecialEffectType);
            add(c, "fx " + (name == null ? cfg.SpecialEffectType : name) + (sender == 14 ? "@pos" : "") + flags);
        } else if (r.type == 368) {
            Object m = msgs.decode(r.type, r.payload, r.src, r.dst);
            int act = msgs.getInt(m, "aGI");
            int ot = msgs.getInt(m, "ObjectType");
            long bT = msgs.getGuid(m, "bT");
            Object li = msgs.get(m, "Li");
            if (act == 1 && ot == MISSILE) {
                missiles.get(c).add(bT);
                StringBuilder sb = new StringBuilder();
                int n = li == null ? 0 : java.lang.reflect.Array.getLength(li);
                for (int i = 0; i < n; i++) { Object e = java.lang.reflect.Array.get(li, i); sb.append(e == null ? "null" : msgs.describe(e)).append(i + 1 < n ? "; " : ""); }
                TwoPlayerTest.out.println(TwoPlayerTest.ts() + "   " + c.tag + ": MISSILE create " + Guid.str(bT) + " (client clock " + String.format("%.2f", clientClock(c)) + "): " + sb);
                add(c, "missile+");
            } else if (act == 2 && missiles.get(c).remove(bT)) {
                TwoPlayerTest.out.println(TwoPlayerTest.ts() + "   " + c.tag + ": MISSILE remove " + Guid.str(bT));
                add(c, "missile-");
            } else if (act == 1 && ot == EFFECT_STATE) {
                states.get(c).add(bT);
                stateBorn.put(c.tag + bT, Long.valueOf(System.currentTimeMillis()));
                Object izl = li == null || java.lang.reflect.Array.getLength(li) == 0 ? null : java.lang.reflect.Array.get(li, 0);
                SFSpecialEffectConfig cfg = null;
                if (izl != null) { java.lang.reflect.Field f = izl.getClass().getField("jqx"); cfg = (SFSpecialEffectConfig) f.get(izl); }
                StringBuilder flags = new StringBuilder();
                String d = cfg == null ? "(no config)" : describe(cfg, c, flags);
                TwoPlayerTest.out.println(TwoPlayerTest.ts() + "   " + c.tag + ": FX state create " + Guid.str(bT) + ": " + d + flags);
                String name = cfg == null ? null : fxName.get(cfg.SpecialEffectType);
                add(c, "state+ " + name + flags);
            } else if (act == 2 && states.get(c).remove(bT)) {
                Long born = stateBorn.remove(c.tag + bT);
                long life = born == null ? -1 : System.currentTimeMillis() - born.longValue();
                TwoPlayerTest.out.println(TwoPlayerTest.ts() + "   " + c.tag + ": FX state remove " + Guid.str(bT) + " after " + life + " ms");
                add(c, life >= 0 && life < chargeMs - 400 ? "state- EARLY" : "state-");
            }
        }
    }

    static String guid(Object g) {
        if (g == null) return "null";
        try { return Guid.str(TwoPlayerTest.msgs.codec().table().guidValue(g)); } catch (Throwable e) { return String.valueOf(g); }
    }

    static String vec(spenefett.util.SFVector3 v) {
        return v == null ? "null" : String.format("[%.1f,%.1f,%.1f]", v.x, v.y, v.z);
    }

    /** name / OverWriteStartTimeWithCurrentTime / Duration of every top-level effect of the three files the client loads (fwq.java:1100). */
    static void loadEffects() throws Exception {
        String dir = dfhost.Home.path("data/dev/dfdata/xml-files/common/specialeffect/");
        javax.xml.parsers.DocumentBuilder db = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder();
        for (String f : new String[] {"specialeffects.xml", "specialeffects_1air_arc_em_fm_gm.xml", "specialeffects_2lm_nm_sc_wat_wc.xml"}) {
            org.w3c.dom.Element root = db.parse(new File(dir + f)).getDocumentElement();
            for (org.w3c.dom.Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof org.w3c.dom.Element) || !n.getNodeName().equals("SFSpecialEffect")) continue;
                String name = null, ow = null, dur = null;
                for (org.w3c.dom.Node k = n.getFirstChild(); k != null; k = k.getNextSibling()) {
                    if (!(k instanceof org.w3c.dom.Element)) continue;
                    String v = value(k);
                    if (k.getNodeName().equals("SFName")) name = v;
                    else if (k.getNodeName().equals("SFOverWriteStartTimeWithCurrentTime")) ow = v;
                    else if (k.getNodeName().equals("SFDuration")) dur = v;
                }
                if (name == null) continue;
                fxName.put(Math.abs(name.hashCode()), name);
                fxOverwrite.put(name, ow == null || ow.equalsIgnoreCase("true"));
                if (dur != null) fxDuration.put(name, Double.valueOf(dur));
            }
        }
    }

    static String value(org.w3c.dom.Node k) {
        for (org.w3c.dom.Node s = k.getFirstChild(); s != null; s = s.getNextSibling())
            if (s instanceof org.w3c.dom.Element) return ((org.w3c.dom.Element) s).getAttribute("Value");
        return null;
    }
}
