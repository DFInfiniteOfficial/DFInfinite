package dfhost.frontend;

import java.io.File;
import java.io.FileWriter;
import java.util.Map;

import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * [parry blocked 2026-10-23, notes/actionbar_pairs_parry.md 8] TEST ONLY. One transport-level client (the
 * {@link EconomyTest} machinery) on the private parrytest stack (tools/parrytest_stack.sh, Frontend client port 26860).
 *
 * Why parry never started in the live game: the CLIENT's copy of s_Parry (xml-files/client/skill/s_parry.xml) carries an
 * Attribute_Boolean_Value_Constraint "Enable Parry" (10448) = TRUE, checked by the client's own skill object before the
 * request leaves (kcf.d -> loa.e -> cot(); mal.o() reads the client copy of the player's attributes, dxl.pr = FALSE when
 * the attribute is missing). The client's player attributes are the ones the server replicates (brv create Li; 10448 is in
 * nc.FL). So the decisive server-side fact is: does the server's player object carry Enable Parry = TRUE?
 *
 * Steps: log in (new character, or --character M = an existing one), report the own player object's replicated
 * attributes 10448 Enable Parry / 10912 Player Effect Bits, and the verdict the client's constraint would reach
 * (CLIENT-CHECK). Then sword + shield in the hands, drawn, stamina full, and the parry start exactly as the client
 * forwards it (4617 cgs s_Parry ConfigType 12, TargetObjectGUID = player, IU = player, TargetResourceType = the race
 * resource, TargetPosition = own position), the server's answers (4620 es skill states, 4628 ikw refusal, 2305 heu
 * notifications), 3 s held, then 4618 aow stop. Ends with PARRY lines and "RESULT ..." lines.
 * <pre>
 * parrytest_stack.sh client [--character M] [--account name] [--mfile file]
 * </pre>
 */
public final class ParryTest {
    static final int S_PARRY = 622370453, A_ENABLE_PARRY = 10448, A_EFFECT_BITS = 10912, P_IKW = 1184, P_AOW = 472, P_CDS = 995;

    public static void main(String[] args) throws Exception {
        int port = 26860, character = 0, relog = 0;
        String account = "parry" + (System.currentTimeMillis() % 100000), mfile = null, shield = "r_Alfar Buckler";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port")) port = Integer.parseInt(args[++i]);
            else if (args[i].equals("--account")) account = args[++i];
            else if (args[i].equals("--character")) character = Integer.parseInt(args[++i]);
            else if (args[i].equals("--mfile")) mfile = args[++i];
            else if (args[i].equals("--shield")) shield = args[++i];
            else if (args[i].equals("--relog")) relog = Integer.parseInt(args[++i]);
        }
        EconomyTest.port = port;
        EconomyTest.loadResourceTree();
        EconomyTest.table = ProxyTable.loadDefault();
        EconomyTest.msgs = new Msgs(new ProxyCodec(EconomyTest.table));
        EconomyTest.t0 = System.currentTimeMillis();
        EconomyTest.LOGGED.add(474);    // es: skill state changes
        EconomyTest.LOGGED.add(P_IKW);  // ikw: the server refused a skill start
        EconomyTest.LOGGED.add(471);    // cgs back to the client
        EconomyTest.LOGGED.add(473);    // kfh
        java.io.PrintStream out = EconomyTest.out;

        EconomyTest.C c = null;
        for (int t = 0; t < 20 && c == null; t++) {
            EconomyTest.C x = new EconomyTest.C();
            x.account = account; x.lobbyM = character;
            if (EconomyTest.enter(x)) c = x;
            else { if (x.login != null && x.login.c != null) x.login.c.close(); Thread.sleep(5000); }
        }
        if (c == null) { out.println("RESULT login FAILED"); return; }
        out.println(EconomyTest.ts() + " account " + account + " character M=" + c.characterId + (character == 0 ? " (new)" : " (existing)"));
        if (mfile != null) { FileWriter w = new FileWriter(new File(mfile)); w.write(account + " " + c.characterId + "\n"); w.close(); }
        EconomyTest.Obj player = c.objs.get(c.playerObj);
        String ep = attr(player, A_ENABLE_PARRY), bits = attr(player, A_EFFECT_BITS);
        Boolean epVal = boolValue(player, A_ENABLE_PARRY);
        out.println(EconomyTest.ts() + " player " + (player == null ? "-" : player.label()) + ": " + (player == null ? 0 : player.attrs.size()) + " replicated attributes");
        if (player != null) {
            java.util.TreeSet<Integer> types = new java.util.TreeSet<Integer>();
            for (String k : player.attrs.keySet()) { try { types.add(Integer.valueOf(k.substring(k.indexOf('#') + 1))); } catch (Exception ignored) { } }
            out.println("   attribute types: " + types);
            out.println("   1296 Alignment: " + attr(player, 1296));
        }
        out.println("RESULT attribute 10448 Enable Parry: " + (ep == null ? "MISSING" : ep));
        out.println("RESULT attribute 10912 Player Effect Bits: " + (bits == null ? "MISSING" : bits));
        out.println("RESULT CLIENT-CHECK (client s_parry.xml Attribute_Boolean_Value_Constraint Enable Parry = TRUE, mal.o / dxl.pr): "
                + (Boolean.TRUE.equals(epVal) ? "PASS - the client would send the parry start"
                : "BLOCKED - NOTIFICATION_CONSTRAINT_ATTRIBUTE_VALUE_WRONG {Enable Parry, required true, actual false} = \"Parry skill is currently blocked.\""));

        // sword + shield in the hands, drawn
        EconomyTest.equip(c, "r_Leafblade:1;" + shield + ":1");
        EconomyTest.hold(c, 4000);
        long root = Guid.make(c.node, c.characterId, 10026), hands = Guid.make(c.node, c.characterId, 10121);
        EconomyTest.Obj sword = null, shieldObj = null;
        int swordRes = EconomyTest.res("r_Leafblade"), shieldRes = EconomyTest.res(shield);
        for (EconomyTest.Obj o : c.objs.values()) {
            if (Guid.os(o.guid) != c.characterId) continue;
            if (o.res == swordRes && sword == null) sword = o;
            if (o.res == shieldRes && shieldObj == null) shieldObj = o;
        }
        long dst = EconomyTest.serverGuid(c, c.playerObj);
        if (sword != null) { EconomyTest.moveItem(c, dst, sword, root, hands, root, 0); EconomyTest.hold(c, 2500); }
        else out.println(EconomyTest.ts() + " no r_Leafblade seen");
        if (shieldObj != null) { EconomyTest.moveItem(c, dst, shieldObj, root, hands, root, -1); EconomyTest.hold(c, 2500); }
        else out.println(EconomyTest.ts() + " no " + shield + " seen");
        unsheathe(c);
        refill(c);
        EconomyTest.hold(c, 1500);

        // the parry start as the client forwards it (jhk crm.dXm -> a(s_Parry, OB, camera target, resource type, position))
        int answers0 = c.answers.size();
        Long so = EconomyTest.skillObj(c, S_PARRY);
        long src = so != null ? so : EconomyTest.proxyGuid(c);
        int hq = ++c.hq;
        Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, src, dst);
        EconomyTest.msgs.set(cgs, "ConfigType", 12);
        EconomyTest.msgs.set(cgs, "hQ", hq);
        EconomyTest.msgs.set(cgs, "SkillType", S_PARRY);
        EconomyTest.msgs.set(cgs, "TargetObjectGUID", dst);
        EconomyTest.msgs.set(cgs, "IU", dst);
        EconomyTest.msgs.set(cgs, "TargetResourceType", player == null ? 0 : player.res);
        EconomyTest.msgs.set(cgs, "TargetPosition", new spenefett.util.SFVector3(c.x, c.y, c.z));
        EconomyTest.send(c, cgs);
        out.println(EconomyTest.ts() + " PARRY start: 4617 cgs{s_Parry " + S_PARRY + ", ConfigType 12, hQ " + hq + ", target/IU " + Guid.str(dst)
                + "} from " + Guid.str(src) + (so == null ? " (skill object not seen)" : ""));
        EconomyTest.hold(c, 3000);
        int states = 0, refused = 0, blockedNotif = 0, stops = 0;
        StringBuilder seen = new StringBuilder();
        for (int i = answers0; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            int id = EconomyTest.msgs.codec().classOf(a).id;
            String d = EconomyTest.msgs.describe(a);
            boolean parry = d.contains(String.valueOf(S_PARRY));
            if (id == 474 && parry) states++;
            if (id == P_IKW && parry) refused++;
            if (id == P_AOW && parry) stops++;
            if (id == EconomyTest.P_HEU && d.contains("Enable Parry")) blockedNotif++;
            seen.append(EconomyTest.msgs.name(id)).append(' ');
        }
        int answersAfterStart = c.answers.size();
        Object aow = EconomyTest.msgs.create(P_AOW, src, dst);
        EconomyTest.msgs.set(aow, "SkillType", S_PARRY);
        EconomyTest.msgs.set(aow, "hQ", hq);
        EconomyTest.msgs.set(aow, "aNl", Boolean.FALSE);
        EconomyTest.msgs.set(aow, "aNm", Boolean.FALSE);
        EconomyTest.send(c, aow);
        out.println(EconomyTest.ts() + " PARRY stop: 4618 aow{s_Parry, hQ " + hq + "}");
        EconomyTest.hold(c, 2500);
        int statesAfterStop = 0;
        for (int i = answersAfterStart; i < c.answers.size(); i++) {
            Object a = c.answers.get(i);
            if (EconomyTest.msgs.codec().classOf(a).id == 474 && EconomyTest.msgs.describe(a).contains(String.valueOf(S_PARRY))) statesAfterStop++;
        }
        out.println("RESULT server answer to the parry start (3 s): " + states + " es state change(s), " + refused + " ikw refusal(s), " + stops
                + " aow, " + blockedNotif + " 'Enable Parry' notification(s); answers: " + seen.toString().trim()
                + " -> " + (states > 0 && refused == 0 ? "STARTED" : refused > 0 ? "REFUSED" : "NO ANSWER"));
        out.println("RESULT after the stop: " + statesAfterStop + " es state change(s)");
        EconomyTest.hold(c, 2000);
        c.login.c.close();
        c.closed = true;
        out.println(EconomyTest.ts() + " end; received " + c.got);
        if (relog > 0) {
            // the same character again after its logout save: the attribute comes from the race resource on every login
            out.println(EconomyTest.ts() + " waiting " + relog + " s for the logout save, then logging in again as M=" + c.characterId);
            Thread.sleep(relog * 1000L);
            EconomyTest.C r = null;
            for (int t = 0; t < 20 && r == null; t++) {
                EconomyTest.C x = new EconomyTest.C();
                x.account = account; x.lobbyM = c.characterId;
                if (EconomyTest.enter(x)) r = x;
                else { if (x.login != null && x.login.c != null) x.login.c.close(); Thread.sleep(5000); }
            }
            if (r == null) { out.println("RESULT relog FAILED"); return; }
            EconomyTest.Obj p2 = r.objs.get(r.playerObj);
            String ep2 = attr(p2, A_ENABLE_PARRY);
            out.println("RESULT relog M=" + r.characterId + " attribute 10448 Enable Parry: " + (ep2 == null ? "MISSING" : ep2)
                    + " -> CLIENT-CHECK " + (Boolean.TRUE.equals(boolValue(p2, A_ENABLE_PARRY)) ? "PASS" : "BLOCKED"));
            r.login.c.close();
        }
    }

    /** The description of a replicated attribute of the object by attribute type (Obj.attrs key "class#tj"). */
    static String attr(EconomyTest.Obj o, int type) {
        if (o == null) return null;
        for (Map.Entry<String, String> e : o.attrs.entrySet()) if (e.getKey().endsWith("#" + type)) return e.getKey() + " " + e.getValue();
        return null;
    }

    static Boolean boolValue(EconomyTest.Obj o, int type) {
        String d = attr(o, type);
        if (d == null) return null;
        String l = d.toLowerCase();
        if (l.contains("true")) return Boolean.TRUE;
        if (l.contains("false")) return Boolean.FALSE;
        return null;
    }

    /** s_Unsheathe Object, as a key press (cgs ConfigType 0 from the skill's own object). */
    static void unsheathe(EconomyTest.C c) throws Exception {
        long src = EconomyTest.src(c, EconomyTest.S_UNSHEATHE);
        Object cgs = EconomyTest.msgs.create(EconomyTest.P_CGS, src, EconomyTest.serverGuid(c, c.playerObj));
        EconomyTest.msgs.set(cgs, "ConfigType", 0);
        EconomyTest.msgs.set(cgs, "hQ", ++c.hq);
        EconomyTest.msgs.set(cgs, "SkillType", EconomyTest.S_UNSHEATHE);
        EconomyTest.send(c, cgs);
        EconomyTest.out.println(EconomyTest.ts() + " unsheathe: cgs{s_Unsheathe Object} from " + Guid.str(src));
        EconomyTest.hold(c, 2500);
    }

    /** /attribute_set_vitalstats_max on oneself (10755 cds cpc 4 for Health, Mana, Stamina), wrapped in 11078 bc. */
    static void refill(EconomyTest.C c) throws Exception {
        long player = EconomyTest.serverGuid(c, c.playerObj);
        for (int a : new int[] {352, 384, 400}) {
            Object cds = EconomyTest.msgs.create(P_CDS, EconomyTest.proxyGuid(c), player);
            EconomyTest.msgs.set(cds, "cpc", 4);
            EconomyTest.msgs.set(cds, "AttributeType", a);
            Object bc = EconomyTest.msgs.create(EconomyTest.P_BC, EconomyTest.proxyGuid(c), player);
            EconomyTest.msgs.set(bc, "bJ", cds);
            EconomyTest.send(c, bc);
        }
    }
}
