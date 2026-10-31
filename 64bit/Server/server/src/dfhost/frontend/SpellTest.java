package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import dfhost.net.Record;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [area spells 2026-10-22, notes/area_spells.md] TEST ONLY. Two transport-level clients (the {@link TwoPlayerTest}
 * machinery) on a private stack: caster A and victim B. A gives itself the spells through the GM skill commands the
 * client's chat proxy sends (9235 afn f_Create Skill with amg[] = /skill_add, 4624 hhh ConfigType 9 = /skill_set_level_for_all
 * 100, 7 = /skill_always_succeed_all, 3 = /skill_remove_skill_check_rules, each wrapped in 11078 bc to the player object as
 * hwv.a(SFGUID, msg) does), waits out B's 120 s spawn protection, then casts every spell of the list the way the real client
 * does (live frontend_host.log 23:04:46 s_Fireball: 4617 cgs {ConfigType 0, hQ, SkillType} from the skill's own object,
 * ~1.1 s charge, 4620 es {hR 4}, then es {hR 5, hS true, Position, Rotation}). Before every cast both refill their vital
 * stats (10755 cds cpc 4 = /attribute_set_vitalstats_max). Per cast the result line says whether B lost health (own
 * attribute 352 updates) and how many 2305 heu DAMAGE_PRODUCED_TO_PLAYER (aKM 8) A received.
 * <pre>
 * spelltest_stack.sh client --spells spells.txt [--at x,y,z] [--only regex] [--monster]
 * spells.txt: name|category|class|targetinfo|subskill classes|line length|sphere radius
 * </pre>
 * Modes: missile spells twice (DIRECT at B's chest 10 m away, GROUND 1.5 m in front of B), line spells at B's chest
 * (B at 60 % of the line length, max 8 m), line spells with an area subskill at the ground 1.5 m in front of B, sphere /
 * self-centred spells with B 1.5 m from A. {@code --monster} adds a GM-spawned goblin and four casts at it (heu aKM 10).
 */
public final class SpellTest {
    static final int P_BID = 929, P_FT = 557, P_AFN = 706, P_HHH = 641, P_CDS = 995, P_BC = 1376, P_JRK = 582;
    static final int F_CREATE_SKILL = 134, F_SPAWN = 117;
    static final String[] SCHOOLS = {"s_Fire Magic", "s_Earth Magic", "s_Air Magic", "s_Water Magic", "s_Wild Magic", "s_Spell Chanting",
            "s_Greater Magic", "s_Lesser Magic", "s_Witchcraft", "s_Arcane Magic", "s_Necromancy"};

    static final class Spell { String name, cat, cls, ti, sub; float len, radius; int id; List<String> effects = new ArrayList<String>(); }
    static float[] base;
    /** x offsets west of the start town spawn; 180 m left out (a keep wall 2 m north of the caster there). */
    static final float[] SPOTS = {0f, 60f, 120f, 240f, 300f, 360f, 420f};
    static int castNo = 0;
    static dfhost.terrain.TerrainHeight terrain;
    static long chargeMs = 1600, settleMs = 4000;
    /** GROUND casts aim this far in front of B's centre: 0.15 m outside the 0.75 m body cylinder, inside even the smallest splash (Small = 0.5 m at low power). */
    static final float GROUND_OFFSET = 0.9f;
    static String staffName = System.getProperty("spelltest.staff", "r_Alfar Staff");

    public static void main(String[] args) throws Exception {
        int port = 21500;
        String spellsFile = null, only = null;
        float[] at = null;   // default: A's spawn point (the start town: no monsters around)
        boolean monster = false;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--spells")) spellsFile = args[++i];
            else if (args[i].equals("--only")) only = args[++i];
            else if (args[i].equals("--monster")) monster = true;
            else if (args[i].equals("--charge")) chargeMs = Long.parseLong(args[++i]);
            else if (args[i].equals("--at")) { String[] p = args[++i].split(","); at = new float[] {Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])}; }
        }
        java.io.PrintStream out = TwoPlayerTest.out;
        Map<String, Integer> ids = skillIds(new File(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/skilltree.xml")));
        List<Spell> spells = new ArrayList<Spell>();
        BufferedReader br = new BufferedReader(new FileReader(spellsFile));
        for (String l; (l = br.readLine()) != null; ) {
            String[] f = l.trim().split("\\|");
            if (f.length < 7) continue;
            if (only != null && !f[0].matches(only)) continue;
            Spell s = new Spell();
            s.name = f[0]; s.cat = f[1]; s.cls = f[2]; s.ti = f[3]; s.sub = f[4]; s.len = Float.parseFloat(f[5]); s.radius = Float.parseFloat(f[6]);
            Integer id = ids.get(s.name);
            if (id == null) { out.println("unknown skill " + s.name); continue; }
            s.id = id;
            s.effects = effects(s.name);
            spells.add(s);
        }
        br.close();
        try { terrain = new dfhost.terrain.TerrainHeight(new File(dfhost.Home.path("data/dev/dfdata")), true, 64); }
        catch (Throwable e) { out.println("terrain unavailable: " + e); }

        TwoPlayerTest.portArg = port;
        TwoPlayerTest.msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        TwoPlayerTest.t0 = System.currentTimeMillis();
        Random rnd = new Random();
        long stamp = System.currentTimeMillis() % 100000;
        TwoPlayerTest.P a = new TwoPlayerTest.P("A", "spla" + stamp), b = new TwoPlayerTest.P("B", "splb" + stamp);
        TwoPlayerTest.all.add(a); TwoPlayerTest.all.add(b);
        if (!TwoPlayerTest.enter(a, rnd, null)) return;
        if (at == null) at = new float[] {a.sx, a.sy, a.sz};
        base = at;
        place(a, at[0], at[2]);
        if (!TwoPlayerTest.enter(b, rnd, a)) return;
        long bSpawn = System.currentTimeMillis();
        place(b, at[0], at[2] + 10f);
        TwoPlayerTest.holdStill(3000);

        if (!gmSetup(a, spells, ids)) return;

        long wait = bSpawn + 125000L - System.currentTimeMillis();
        if (wait > 0) { out.println(TwoPlayerTest.ts() + " waiting " + wait / 1000 + " s for B's spawn protection"); TwoPlayerTest.holdStill(wait); }

        List<String> results = new ArrayList<String>();
        for (Spell s : spells) {
            if (!a.skillObj.containsKey(s.id)) { results.add(String.format("RESULT %-24s %-8s NO-SKILL-OBJECT", s.name, "-")); continue; }
            boolean missile = s.cls.equals("SFContainerMissileSpell");
            boolean line = s.ti.equals("TargetInfo_Line");
            boolean sphere = s.ti.equals("TargetInfo_Sphere") || s.ti.equals("-");
            boolean area = s.sub.contains("SFAreaModificationSkill");
            if (missile) {
                results.add(castAt(a, b, s, "DIRECT", 10f, false));
                results.add(castAt(a, b, s, "GROUND", 10f, true));
            } else if (line) {
                float d = Math.min(8f, s.len * 0.6f);
                results.add(castAt(a, b, s, area ? "GROUND" : "DIRECT", d, area));
                if (area) results.add(castAt(a, b, s, "DIRECT", d, false));
            } else if (sphere) {
                results.add(castAt(a, b, s, "NEAR", 1.5f, false));
            }
        }
        if (monster) results.addAll(monsterBlock(a, spells));
        out.println();
        out.println("==== SUMMARY ====");
        for (String r : results) out.println(r);
        a.login.c.close(); b.login.c.close();
    }

    /** The caster's GM setup (spells + schools at level 100, always succeed, no check rules, staff + reagents in hand).
     *  [spell effects 2026-10-23] shared with SpellFxTest. */
    static boolean gmSetup(TwoPlayerTest.P a, List<Spell> spells, Map<String, Integer> ids) throws Exception {
        java.io.PrintStream out = TwoPlayerTest.out;
        // GM: the spells (+ the magic schools), level 100, always succeed, no skill check rules
        List<Integer> add = new ArrayList<Integer>();
        for (String sc : SCHOOLS) if (ids.containsKey(sc)) add.add(ids.get(sc));
        for (Spell s : spells) add.add(s.id);
        Class<?> amgC = Class.forName("amg");
        Object amgs = java.lang.reflect.Array.newInstance(amgC, add.size());
        for (int i = 0; i < add.size(); i++) {
            Object m = amgC.newInstance();
            set(m, "SkillType", add.get(i));
            set(m, "SkillLevel", 100f);
            java.lang.reflect.Array.set(amgs, i, m);
        }
        long player = TwoPlayerTest.serverGuid(a, a.playerObj);
        Object afn = create(a, P_AFN, Guid.make(a.serverNode, Guid.os(a.playerObj), 0));
        TwoPlayerTest.msgs.set(afn, "bt", F_CREATE_SKILL);
        TwoPlayerTest.msgs.set(afn, "SourceObjectGUID", player);
        TwoPlayerTest.msgs.set(afn, "TargetObjectGUID", player);
        TwoPlayerTest.msgs.set(afn, "apl", amgs);
        TwoPlayerTest.msgs.set(afn, "apm", Boolean.TRUE);
        wrapSend(a, afn);
        out.println(TwoPlayerTest.ts() + " A: GM add " + add.size() + " skills (9235 afn f_Create Skill)");
        TwoPlayerTest.holdStill(6000);
        hhh(a, 9, 100f, 0); TwoPlayerTest.holdStill(1500);
        hhh(a, 7, 0f, 0); TwoPlayerTest.holdStill(1000);
        hhh(a, 3, 0f, 0); TwoPlayerTest.holdStill(1000);
        // a staff in the hand: spells are enabled only in "WeaponMode Spell" with a magic weapon whose skill is an ancestor
        // of the spell (loa.coh / loa.l). /equip "r_X" (16644 bid ConfigType 1 = into the backpack, from the inventory chat
        // proxy (C,14,127)), then the inventory move to the hand container (7960 ctc, as TwoPlayerTest) and s_Unsheathe Object.
        Integer staff = resIds().get(staffName);
        if (staff == null) { out.println("unknown staff " + staffName); return false; }
        Class<?> ftC = Class.forName("ft");
        // + the reagents of the spells (server/skill/*.xml Resource_Quantity_Constraint: sulfur, bone, ashes, resin, nacre, mandrake)
        String[] reagents = {"r_Sulfur", "r_Bone", "r_Ashes", "r_Resin", "r_Nacre", "r_Mandrake"};
        Object fts = java.lang.reflect.Array.newInstance(ftC, 1 + reagents.length);
        Object ft = ftC.newInstance(); set(ft, "ResourceType", staff); set(ft, "jW", 1);
        java.lang.reflect.Array.set(fts, 0, ft);
        for (int i = 0; i < reagents.length; i++) {
            Object r = ftC.newInstance(); set(r, "ResourceType", resIds().get(reagents[i])); set(r, "jW", 500);
            java.lang.reflect.Array.set(fts, 1 + i, r);
        }
        Object bid = TwoPlayerTest.msgs.create(P_BID, Guid.make(a.node, 14, 127), player);
        TwoPlayerTest.msgs.set(bid, "ConfigType", 1);
        TwoPlayerTest.msgs.set(bid, "ctM", fts);
        TwoPlayerTest.msgs.set(bid, "ctN", Boolean.FALSE);
        TwoPlayerTest.msgs.set(bid, "ctO", Boolean.FALSE);
        a.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(bid)));
        out.println(TwoPlayerTest.ts() + " A: GM equip " + staffName + " (" + staff + ") into the backpack");
        TwoPlayerTest.holdStill(4000);
        long item = 0;
        for (Map.Entry<Long, int[]> e : a.objs.entrySet()) if (Guid.os(e.getKey()) == a.characterId && e.getValue()[1] == staff) item = e.getKey();
        if (item == 0) { out.println(TwoPlayerTest.ts() + " A: the staff never appeared"); }
        else {
            long root = Guid.make(a.node, a.characterId, 10026), target = Guid.make(a.node, a.characterId, 10121);
            Object ctc = TwoPlayerTest.msgs.create(389, Guid.make(a.node, a.characterId, 10025), player);
            TwoPlayerTest.msgs.set(ctc, "dZf", root);
            TwoPlayerTest.msgs.set(ctc, "dZg", item);
            TwoPlayerTest.msgs.set(ctc, "dZi", target);
            TwoPlayerTest.msgs.set(ctc, "dZj", target);
            TwoPlayerTest.msgs.set(ctc, "dZh", root);
            TwoPlayerTest.msgs.set(ctc, "GU", 0);
            TwoPlayerTest.msgs.set(ctc, "bu", 77);
            a.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(ctc)));
            out.println(TwoPlayerTest.ts() + " A: staff " + Guid.str(item) + " -> hand container 10121");
            TwoPlayerTest.holdStill(2500);
            TwoPlayerTest.unsheathe(a);
        }
        int have = 0;
        for (Spell s : spells) if (a.skillObj.containsKey(s.id)) have++;
        out.println(TwoPlayerTest.ts() + " A owns " + have + " of " + spells.size() + " spell objects");
        return true;
    }

    static void place(TwoPlayerTest.P c, float x, float z) {
        c.x = x; c.z = z;
        if (terrain != null) { float h = terrain.heightAt(x, z); if (!Float.isNaN(h)) c.y = h; }
    }

    /** One cast of s by A at B (B moved to dist m north of A); ground = aim at the terrain GROUND_OFFSET m in front of B. */
    static String castAt(TwoPlayerTest.P a, TwoPlayerTest.P b, Spell s, String mode, float dist, boolean ground) throws Exception {
        // every cast at a fresh spot (8 spots 60 m apart, revisited after 8 casts) so a lasting area of an earlier spell
        // (Volcano, Ice Storm ...) cannot be counted for the next one
        float ax = base[0] - SPOTS[castNo++ % SPOTS.length], az = base[2];
        place(a, ax, az);
        place(b, ax, az + dist);
        reset(a);
        refill(a); refill(b);
        TwoPlayerTest.holdStill(1200);
        float[] from = {a.x, a.y + 1.5f, a.z};
        float[] to;
        if (ground) { float gz = b.z - GROUND_OFFSET; float gy = terrain == null ? b.y : terrain.heightAt(b.x, gz); to = new float[] {b.x, gy, gz}; }
        else to = new float[] {b.x, b.y + 1.2f, b.z};
        int dropsBefore = b.healthDrops.size(), a8 = count(a.notifs, 8), b9 = count(b.notifs, 9), a10 = count(a.notifs, 10), h0 = a.heuText.size(), k0 = got(b, "kzk/4623");
        float hBefore = b.health;
        cast(a, s.id, from, to);
        TwoPlayerTest.holdStill(settleMs);
        int drops = b.healthDrops.size() - dropsBefore, n8 = count(a.notifs, 8) - a8, n9 = count(b.notifs, 9) - b9;
        // attribution: A's DAMAGE_PRODUCED_TO_PLAYER notifications whose damage type is one of this spell's effects
        int matched = 0, self = 0;
        java.util.TreeSet<String> types = new java.util.TreeSet<String>();
        for (int i = h0; i < a.heuText.size(); i++) {
            String t = a.heuText.get(i);
            if (t.startsWith("21|") || t.startsWith("24|")) self++;   // DAMAGE_SELF_INFLICTED / DRAIN_SELF_INFLICTED
            if (!t.startsWith("8|")) continue;
            int q = t.lastIndexOf(": '");
            String ty = q < 0 ? "?" : t.substring(q + 3, Math.max(q + 3, t.lastIndexOf('\'')));
            types.add(ty);
            for (String e : s.effects) if (ty.equalsIgnoreCase(e)) { matched++; break; }
        }
        String r = String.format("RESULT %-24s %-7s %-34s B health drops %d (%.1f -> %.1f), A heu8 %d (this spell's %s: %d, seen %s), B heu9 %d, B force impulses (4623 kzk) %d, A self %d, spot x %.0f -> %s",
                s.name, mode, s.cls.replace("SFContainer", "") + "/" + s.ti.replace("TargetInfo_", "") + "/" + s.sub.replace("SF", ""),
                drops, hBefore, b.health, n8, s.effects, matched, types, n9, got(b, "kzk/4623") - k0, self, ax, matched > 0 ? "DAMAGE" : n8 > 0 ? "other-damage" : self > 0 ? "self-hit" : "none");
        TwoPlayerTest.out.println(TwoPlayerTest.ts() + " " + r);
        return r;
    }

    static List<String> monsterBlock(TwoPlayerTest.P a, List<Spell> spells) throws Exception {
        List<String> res = new ArrayList<String>();
        TwoPlayerTest.P b = TwoPlayerTest.other(a);
        place(b, a.x - 30f, a.z - 30f);   // out of the way
        long player = TwoPlayerTest.serverGuid(a, a.playerObj);
        Object jrk = create(a, P_JRK, Guid.make(a.serverNode, Guid.os(a.playerObj), 0));
        TwoPlayerTest.msgs.set(jrk, "bt", F_SPAWN);
        TwoPlayerTest.msgs.set(jrk, "ResourceType", 102016);
        TwoPlayerTest.msgs.set(jrk, "DisplayName", "r_Goblin Scout");
        TwoPlayerTest.msgs.set(jrk, "SourceObjectGUID", player);
        TwoPlayerTest.msgs.set(jrk, "TargetObjectGUID", player);
        Object bc = create(a, P_BC, player);
        TwoPlayerTest.msgs.set(bc, "bJ", jrk);
        a.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(bc)));
        TwoPlayerTest.out.println(TwoPlayerTest.ts() + " A: GM spawn r_Goblin Scout");
        long until = System.currentTimeMillis() + 60000;
        float[] mp = null;
        while (System.currentTimeMillis() < until && (mp = monsterPos(a)) == null) TwoPlayerTest.holdStill(500);
        if (mp == null) { res.add("RESULT monster: no goblin position seen"); return res; }
        String[] names = {"s_Fireball", "s_Fireball", "s_Volcano", "s_Lightning Bolt", "s_Mana Missile", "s_Firebolt"};
        boolean[] grounds = {false, true, true, false, false, true};
        for (int i = 0; i < names.length; i++) {
            Spell s = null;
            for (Spell x : spells) if (x.name.equals(names[i])) s = x;
            if (s == null || !a.skillObj.containsKey(s.id)) continue;
            reset(a); refill(a);
            TwoPlayerTest.holdStill(1200);
            mp = monsterPos(a);
            if (mp == null) { res.add("RESULT monster gone"); break; }
            float dx = mp[0] - a.x, dz = mp[2] - a.z, d = (float) Math.sqrt(dx * dx + dz * dz);
            float[] from = {a.x, a.y + 1.5f, a.z}, to;
            if (grounds[i] && d > 2f) {
                float gx = mp[0] - dx / d * 1.5f, gz = mp[2] - dz / d * 1.5f;
                to = new float[] {gx, terrain == null ? mp[1] : terrain.heightAt(gx, gz), gz};
            } else to = new float[] {mp[0], mp[1] + 1.0f, mp[2]};
            int a10 = count(a.notifs, 10);
            cast(a, s.id, from, to);
            TwoPlayerTest.holdStill(settleMs);
            int n10 = count(a.notifs, 10) - a10;
            String r = String.format("RESULT MONSTER %-20s %-7s goblin at %.1f m, A heu10 (damage to monster) %d -> %s", s.name, grounds[i] ? "GROUND" : "DIRECT", d, n10, n10 > 0 ? "DAMAGE" : "none");
            TwoPlayerTest.out.println(TwoPlayerTest.ts() + " " + r);
            res.add(r);
        }
        return res;
    }

    static float[] monsterPos(TwoPlayerTest.P a) {
        for (Map.Entry<Long, int[]> e : a.objs.entrySet()) {
            if (e.getValue()[1] != 102016) continue;
            long mesh = Guid.make(Guid.node(e.getKey()), Guid.os(e.getKey()), 10003);
            PosTest.Dest d = a.dests.get(mesh);
            if (d != null) return new float[] {d.lx, d.ly, d.lz};
        }
        return null;
    }

    /** cgs -> charge -> es hR 4 -> es hR 5 with the aim (rotation*(0,0,1) = direction from -> to). */
    static void cast(TwoPlayerTest.P c, int skill, float[] from, float[] to) throws Exception {
        Msgs msgs = TwoPlayerTest.msgs;
        long src = c.skillObj.get(skill);
        long dst = TwoPlayerTest.serverGuid(c, c.playerObj);
        float dx = to[0] - from[0], dy = to[1] - from[1], dz = to[2] - from[2];
        float yaw = (float) Math.atan2(dx, dz), el = (float) Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
        c.yaw = yaw;
        int hq = ++c.session_id;
        Object cgs = msgs.create(TwoPlayerTest.P_CGS, src, dst);
        msgs.set(cgs, "ConfigType", 0);
        msgs.set(cgs, "hQ", hq);
        msgs.set(cgs, "SkillType", skill);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(cgs)));
        TwoPlayerTest.holdStill(chargeMs);
        Object es4 = msgs.create(TwoPlayerTest.P_ES, src, dst);
        msgs.set(es4, "hQ", hq);
        msgs.set(es4, "hR", 4);
        msgs.set(es4, "SkillType", skill);
        msgs.set(es4, "hS", Boolean.FALSE);
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(es4)));
        TwoPlayerTest.holdStill(150);
        // q = qYaw(yaw) * qPitch(-el): rotation*(0,0,1) = (cos el sin yaw, sin el, cos el cos yaw)
        float sy = (float) Math.sin(yaw / 2), cy = (float) Math.cos(yaw / 2), sx = (float) Math.sin(-el / 2), cx = (float) Math.cos(-el / 2);
        float qx = cy * sx, qy = cx * sy, qz = -sy * sx, qw = cy * cx;
        Class<?> jei = Class.forName("jei");
        java.lang.reflect.Constructor<?> jc = jei.getDeclaredConstructor(float.class, float.class, float.class, float.class);
        jc.setAccessible(true);
        Object es = msgs.create(TwoPlayerTest.P_ES, src, dst);
        msgs.set(es, "hQ", hq);
        msgs.set(es, "hR", 5);
        msgs.set(es, "SkillType", skill);
        msgs.set(es, "hS", Boolean.TRUE);
        msgs.set(es, "Position", new spenefett.util.SFVector3(from[0], from[1], from[2]));
        msgs.set(es, "Rotation", jc.newInstance(qx, qy, qz, qw));
        msgs.set(es, "hT", Double.valueOf(0.5));
        c.login.c.send(SelfTest.toRecord(msgs.toFrame(es)));
        float[] chk = rotate(0, 0, 1, qx, qy, qz, qw);
        float n = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        TwoPlayerTest.out.println(String.format("%s %s cast %d hQ=%d from [%.1f,%.1f,%.1f] to [%.1f,%.1f,%.1f] dir [%.3f,%.3f,%.3f] (rot check [%.3f,%.3f,%.3f])",
                TwoPlayerTest.ts(), c.tag, skill, hq, from[0], from[1], from[2], to[0], to[1], to[2], dx / n, dy / n, dz / n, chk[0], chk[1], chk[2]));
    }

    static float[] rotate(float x, float y, float z, float qx, float qy, float qz, float qw) {
        float cx = qy * z - qz * y, cy = qz * x - qx * z, cz = qx * y - qy * x;
        float dx = qy * cz - qz * cy, dy = qz * cx - qx * cz, dz = qx * cy - qy * cx;
        return new float[] {x + 2 * (qw * cx + dx), y + 2 * (qw * cy + dy), z + 2 * (qw * cz + dz)};
    }

    /** /attribute_set_vitalstats_max on oneself: 10755 cds cpc 4 for Health 352, Mana 384, Stamina 400. */
    static void refill(TwoPlayerTest.P c) throws Exception {
        long player = TwoPlayerTest.serverGuid(c, c.playerObj);
        for (int attr : new int[] {352, 384, 400}) {
            Object cds = create(c, P_CDS, player);
            TwoPlayerTest.msgs.set(cds, "cpc", 4);
            TwoPlayerTest.msgs.set(cds, "AttributeType", attr);
            wrapSend(c, cds);
        }
    }

    /** Between casts: /skill_stop_all (16641 lgn mL 13, direct as hlg.bsj) and /skill_remove_cooldown_timers (hhh 4), so a
     *  spell left hanging by the previous one (e.g. an area function object that never got its 2819 answer) cannot
     *  block the next cast - every cast is judged on its own. */
    static void reset(TwoPlayerTest.P c) throws Exception {
        Object lgn = TwoPlayerTest.msgs.create(592, Guid.make(c.node, 14, 125), TwoPlayerTest.serverGuid(c, c.playerObj));
        TwoPlayerTest.msgs.set(lgn, "mL", 13);
        c.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(lgn)));
        hhh(c, 4, 0f, 0);
    }

    static void hhh(TwoPlayerTest.P c, int config, float level, int skill) throws Exception {
        Object m = create(c, P_HHH, TwoPlayerTest.serverGuid(c, c.playerObj));
        TwoPlayerTest.msgs.set(m, "ConfigType", config);
        TwoPlayerTest.msgs.set(m, "SkillLevel", level);
        TwoPlayerTest.msgs.set(m, "SkillType", skill);
        wrapSend(c, m);
        TwoPlayerTest.out.println(TwoPlayerTest.ts() + " " + c.tag + ": GM 4624 hhh ConfigType " + config + (level > 0 ? " level " + level : ""));
    }

    static Object create(TwoPlayerTest.P c, int proxy, long dst) throws Exception {
        return TwoPlayerTest.msgs.create(proxy, Guid.make(c.node, c.characterId, 1000004), dst);
    }

    /** hwv.a(SFGUID, msg): 11078 bc {bJ = msg} to the player object. */
    static void wrapSend(TwoPlayerTest.P c, Object inner) throws Exception {
        Object bc = create(c, P_BC, TwoPlayerTest.serverGuid(c, c.playerObj));
        TwoPlayerTest.msgs.set(bc, "bJ", inner);
        c.login.c.send(SelfTest.toRecord(TwoPlayerTest.msgs.toFrame(bc)));
    }

    static void set(Object o, String f, Object v) throws Exception {
        java.lang.reflect.Field fl = o.getClass().getDeclaredField(f);
        fl.setAccessible(true);
        fl.set(o, v);
    }

    /** [spell durations 2026-10-22] how many messages of a proxy class a client received (kzk 4623 = the force impulse htx sends to a pushed / pulled player). */
    static int got(TwoPlayerTest.P c, String proxy) { Integer n = c.got.get(proxy); return n == null ? 0 : n; }

    static int count(List<Integer> l, int v) { int n = 0; for (Integer i : l) if (i != null && i == v) n++; return n; }

    /** The SFEffectName values of the spell and its subskills (server/skill/*.xml): the damage types its hits carry. */
    static List<String> effects(String spell) throws Exception {
        List<String> out = new ArrayList<String>();
        List<String> todo = new ArrayList<String>();
        todo.add(spell);
        for (int k = 0; k < todo.size() && k < 8; k++) {
            File f = new File(dfhost.Home.path("data/dev/dfdata/xml-files/server/skill/") + todo.get(k).toLowerCase() + ".xml");
            if (!f.isFile()) continue;
            byte[] buf = new byte[(int) f.length()];
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
            in.readFully(buf); in.close();
            String t = new String(buf, "ISO-8859-1");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<SFEffectName>\\s*<SFString Value=\"([^\"]*)\"").matcher(t);
            while (m.find()) if (!out.contains(m.group(1))) out.add(m.group(1));
            m = java.util.regex.Pattern.compile("<SFSubSkillName>\\s*<SFString Value=\"([^\"]*)\"").matcher(t);
            while (m.find()) todo.add(m.group(1));
        }
        return out;
    }

    static Map<String, Integer> resIds() throws Exception {
        File f = new File(dfhost.Home.path("data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml"));
        byte[] buf = new byte[(int) f.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
        in.readFully(buf); in.close();
        Map<String, Integer> m = new HashMap<String, Integer>();
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("<SFName>\\s*<SFString Value=\"(r_[^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(new String(buf, "ISO-8859-1"));
        while (mt.find()) m.put(mt.group(1), Integer.valueOf(mt.group(2)));
        return m;
    }

    static Map<String, Integer> skillIds(File f) throws Exception {
        Map<String, Integer> m = new HashMap<String, Integer>();
        byte[] buf = new byte[(int) f.length()];
        java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f));
        in.readFully(buf); in.close();
        String t = new String(buf, "ISO-8859-1");
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("<SFName>\\s*<SFString Value=\"(s_[^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(t);
        while (mt.find()) m.put(mt.group(1), Integer.valueOf(mt.group(2)));
        return m;
    }
}
