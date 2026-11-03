/*
 * [parity validation 2026-10-29, notes/parity_validation.md] SERVER-SIDE check of player interaction requests, at ONE choke point:
 * gcw.bbk() (the GameLogic's pump of every message that arrives from the network, Source/server_host/src/gcw.java) hands each batch
 * to filter() before the game dispatches it. Only messages whose source is a CLIENT node (>= 1024) are looked at; a refused message
 * is dropped (never dispatched) and logged ("validate: REFUSED ..."). Proven holes on the staging arena (ValidationTest):
 *
 *  foreign  A client's message addressed to ANOTHER player's own objects (player object, its skills / skill manager, inventory and
 *           inventory manager, session manager / handlers) ran as that player: 7960 ctc moved the victim's gold into the sender's
 *           backpack or deleted the victim's items (fba has no owner check for a player inventory), 4617 cgs s_Use Object made the
 *           victim use a vendor. Rule (DfOwnership's, now for every message): the source node must be the owner's client node.
 *           The same for an inventory named inside a request (foreign-inventory): 7960 ctc / 7969 ivt target inventory dZh (an own
 *           item was moved into another player's backpack) and 11781 ggz gce, the inventory a vendor purchase / sale uses (an item
 *           bought by A landed in B's backpack; on a priced vendor B's gold pays).
 *  claim    4617 cgs s_Use Object carries the client's view Position; kcn compares the object with THAT (fgx.a, up to 26 m) and a
 *           static workstation session starts there. 4873 hhj with a static bank (aau RESERVED) opens the bank at hhj.Position.
 *           Rule: the claimed position must be within claimSlack m of the player's server position.
 *  static   A RESERVED target (static level object) is never looked up: bank anywhere (hhj), workstation / static bank anywhere
 *           (s_Use Object), harvest anywhere (s_Logging / s_Mining / s_Herb Gathering / s_Fishing, IU = free map key).
 *           Rule: a static object of that resource type (DfStaticObjects, the .lvl records) must be within range of the player;
 *           a bank command needs a bank-type object.
 * Switches (each: enforce | log | off; log = count + log "WOULD REFUSE", dispatch anyway):
 *   -Ddfhost.validate.mode (default enforce; the default of the three below)   -Ddfhost.validate.foreign / .claim / .static
 *   -Ddfhost.validate.claimSlack=15 (m)  -Ddfhost.validate.staticRange=10 (m, player to the object's bounds, use / bank)
 *   -Ddfhost.validate.harvestRange=8 (m)  -Ddfhost.validate.harvestKey=false (true: the harvest node key becomes the matched
 *   .lvl record instead of the client's IU, so one tree is one 50-use counter; off by default until real-client IUs are seen)
 * The source node is only trustworthy while the Frontend refuses src-spoofed records (data/ingress_deny.txt mode=enforce).
 *
 * [refusal reply 2026-11-01, live bug report: paperdoll / weapons locked after looting] A refused 4617 cgs was dropped SILENTLY.
 * The client had already started that skill locally (kcf.a -> loa.e) and registered its session block (s_Use Object:
 * Block_All_Skills_Except_Movement_Skills, client/skill/s_use object.xml); it ends only on the server's answer. With no answer
 * the client kept every non-movement skill blocked for the rest of the session (draw / sheathe the weapon, archery, spells, use /
 * loot) until relog. VPS 2026-11-01: the player pressed F at a corpse, the crosshair hit r_Terrain (static owner since the 10-31 hiv
 * change), REFUSED use-static at 4986 s, no fight / loot after it, logout 7 min later. Now a refused cgs gets the game's own
 * "not started" reply - 4628 ikw {SkillType, session id} from the skill owner to its client counterpart, exactly what kcf.d
 * sends when startSkill fails - and the client aborts the skill (kcf.a(ikw) -> loa.col) and drops the block.
 *
 * [confirm-only 2026-11-01] The static rule refused real objects whose type the table does not know (972 unresolved type ids,
 * ambiguous ids such as water / lava plains read as r_acid, a clan smelter used as r_Smelter). It now refuses only what the index
 * can CONFIRM is fake (DfStaticObjects.find: FAKE = the area is fully indexed, no unresolved-type record nearby, the wanted type is
 * one the table resolves, and nothing of that type is within range). When it cannot confirm (UNSURE) the use is allowed and logged
 * ("ALLOWED unconfirmed", first 20 then every 100th; counted in the report). A use far from any real object of a known type is
 * still refused.
 */
import java.util.List;
import java.util.Locale;

import spenefett.gamelogic.framework.object.session.SFContextConstants$ContextCommandTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfInteractGuard {
    static final int OFF = 0, LOG = 1, ENFORCE = 2;
    static final int DEFAULT = mode("dfhost.validate.mode", ENFORCE);
    static final int FOREIGN = mode("dfhost.validate.foreign", DEFAULT);
    static final int CLAIM = mode("dfhost.validate.claim", DEFAULT);
    static final int STATIC = mode("dfhost.validate.static", DEFAULT);
    /** [security pass 2 2026-11-01, SEC-05] -Ddfhost.validate.internal: client-sent server-only inventory messages. */
    static final int INTERNAL = mode("dfhost.validate.internal", DEFAULT);
    static final float CLAIM_SLACK = num("dfhost.validate.claimSlack", 15f);
    static final float STATIC_RANGE = num("dfhost.validate.staticRange", 10f);
    static final float HARVEST_RANGE = num("dfhost.validate.harvestRange", 8f);
    static final boolean HARVEST_KEY = "true".equalsIgnoreCase(System.getProperty("dfhost.validate.harvestKey", "false"));

    static final int P_CGS = 4617, P_HHJ = 4873;
    static int useObjectSkill = -1;
    static int[] harvestSkills;
    static long seen, refused, wouldRefuse, errors, keyMatch, keyMiss, unconfirmed;
    static int lines;
    static boolean announced, warming;
    static long nextReport, reported;

    private DfInteractGuard() {
    }

    static int mode(String key, int def) {
        String v = System.getProperty(key);
        if (v == null) return def;
        v = v.trim().toLowerCase(Locale.ROOT);
        return v.equals("off") || v.equals("false") ? OFF : v.equals("log") ? LOG : ENFORCE;
    }

    static float num(String key, float def) {
        try { return Float.parseFloat(System.getProperty(key, String.valueOf(def))); } catch (NumberFormatException e) { return def; }
    }

    static String name(int m) { return m == OFF ? "off" : m == LOG ? "log" : "enforce"; }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("validate: " + s);
        } catch (Throwable e) {
            System.out.println("validate: " + s);
        }
    }

    /** gcw.bbk(): the batch without the refused client messages (the same array when nothing is refused). */
    public static SFMessageBase[] filter(SFMessageBase[] a) {
        if (a == null || a.length == 0 || (FOREIGN == OFF && CLAIM == OFF && STATIC == OFF && INTERNAL == OFF)) return a;
        if (!announced) {
            announced = true;
            log("interaction checks: foreign=" + name(FOREIGN) + " internal-inventory=" + name(INTERNAL) + " claim=" + name(CLAIM) + " (slack " + CLAIM_SLACK + " m) static=" + name(STATIC)
                    + " (range " + STATIC_RANGE + " m, harvest " + HARVEST_RANGE + " m, harvest key " + (HARVEST_KEY ? "= matched record" : "= client IU") + ")");
        }
        long now = System.currentTimeMillis();
        if (now >= nextReport) {
            if (nextReport > 0 && (refused + wouldRefuse + errors) > reported) log(report());
            reported = refused + wouldRefuse + errors;
            nextReport = now + 30 * 60 * 1000L;
        }
        boolean[] drop = null;
        int dropped = 0;
        for (int i = 0; i < a.length; i++) {
            SFMessageBase m = a[i];
            if (m == null) continue;
            SFGUID src = m.cC();
            if (src == null || src.getNodeID() < 1024) continue;
            if (!warming && STATIC != OFF) {   // the first client message: this is a GameLogic - load the static index off the game thread
                warming = true;
                Thread t = new Thread(new Runnable() { public void run() { DfStaticObjects.get(); } }, "dfhost-validate-init");
                t.setDaemon(true);
                t.start();
            }
            String why = null;
            try {
                seen++;
                why = check(m);
            } catch (Throwable t) {
                errors++;
                if (errors <= 5) log("check of " + m.getClass().getName() + " threw " + t + " (allowed)");
            }
            if (why == null) continue;
            notStarted(m);   // [refusal reply] the client must hear that the skill did not start
            if (drop == null) drop = new boolean[a.length];
            drop[i] = true;
            dropped++;
        }
        if (dropped == 0) return a;
        SFMessageBase[] r = new SFMessageBase[a.length - dropped];
        int k = 0;
        for (int i = 0; i < a.length; i++) if (!drop[i]) r[k++] = a[i];
        return r;
    }

    /** null = dispatch; otherwise the (already logged) refusal. */
    static String check(SFMessageBase m) {
        SFGUID dst = m.alC();
        if (dst == null || jej.gcl == null) return null;
        int srcNode = m.cC().getNodeID();
        // [security pass 2 2026-11-01, SEC-05] the inventory family's server-side steps (resource credit, item tree, item creation,
        // removal / insertion, transaction replies ...) are never a client's request: only ctc / ivt / cfg (and the staff-checked wf)
        int id = m.caC();
        // (+ the trading storages' own handshake 18442..18444, whose answer carries item wrappers)
        if (dfhost.ClientTrust.serverOnlyMessage(id)) {
            String w = verdict(INTERNAL, "internal-inventory", m, null, "server-only inventory / trade message " + id + " from client node " + srcNode + " (dst " + dst + ")");
            if (w != null) return w;
        }
        // an inventory named INSIDE the request: ctc / ivt target inventory, ggz (vendor buy / sell) paying inventory
        SFGUID inv = m instanceof ctc ? ((ctc) m).dZh : m instanceof ivt ? ((ivt) m).dZh : m instanceof ggz ? ((ggz) m).gce : null;
        if (inv != null && !reserved(inv)) {
            kof t = jej.gcl.br(new SFGUID(dst.getNodeID(), inv.getObjectSpaceGUID(), inv.getObjectGUID()));
            beo tp = t == null ? null : playerOf(t);
            jis tpso = tp == null ? null : tp.Kw();
            int on = tpso == null ? 0 : clientNode(tpso);
            if (on >= 1024 && on != srcNode) {
                String w = verdict(FOREIGN, "foreign-inventory", m, tpso, "src node " + srcNode + " names the inventory " + inv + " of client node " + on + " (dst " + dst + ")");
                if (w != null) return w;
            }
            // [security pass 2 2026-11-01, SEC-06] a player's inventory whose owner has no client node now (logged out, link-dead body,
            // session gone) belongs to nobody who could send this: before, an unknown owner node let the request through
            if (tp != null && on < 1024) {
                String w = verdict(FOREIGN, "foreign-inventory", m, tpso, "src node " + srcNode + " names the inventory " + inv + " of a player without a client node (dst " + dst + ")");
                if (w != null) return w;
            }
        }
        kof o = jej.gcl.br(dst);
        if (o == null) return null;
        beo player = playerOf(o);
        jis pso = player != null ? player.Kw() : o instanceof jis ? (jis) o : null;
        // [security pass 2 2026-11-01, SEC-06] a player's own inventory / inventory manager (or an inventory request addressed to his
        // body, which hands it to the manager): the sender must be that player's client
        // node, also when the owner's node is unknown (no session, logged out, link-dead) - only the owner may move, split, label or
        // delete his personal items; loot (corpse duc), trade (trading storage), bank (hty) and clan bank (bfv) have other owners
        if (player != null && (o instanceof exn || o instanceof kna || dfhost.ClientTrust.inventoryFamily(id)) && (pso == null || clientNode(pso) < 1024)) {
            String w = verdict(FOREIGN, "foreign", m, pso, "src node " + srcNode + " acts on the inventory of a player without a client node (dst " + dst + " " + o.getClass().getName() + ")");
            if (w != null) return w;
        }
        if (pso == null) return null;
        int owner = clientNode(pso);
        if (owner >= 1024 && owner != srcNode) {
            String w = verdict(FOREIGN, "foreign", m, pso, "src node " + srcNode + " is not the owner's client node " + owner + " (dst " + dst + " " + o.getClass().getName() + ")");
            if (w != null) return w;
        }
        if (player == null) return null;
        int type = m.caC();
        if (type == P_CGS && m instanceof cgs) return checkSkill(m, player, pso, (cgs) m);
        if (type == P_HHJ && m instanceof hhj) return checkContext(m, player, pso, (hhj) m);
        return null;
    }

    /** The client node (>= 1024) of a player's PSO, 0 when unknown: jis.uD() (the login's NodeID), else the node of jis.kP() (as DfOwnership). */
    static int clientNode(jis pso) {
        int a = 0, b = 0;
        try { a = pso.uD(); } catch (Throwable e) { }
        try { SFGUID sys = pso.kP(); b = sys == null ? 0 : sys.getNodeID(); } catch (Throwable e) { }
        return a >= 1024 ? a : b >= 1024 ? b : 0;
    }

    /** The player an object belongs to: the player object itself, its skills / skill manager, inventory (manager), session parts. */
    static beo playerOf(kof o) {
        if (o instanceof beo) return (beo) o;
        Object owner = null;
        if (o instanceof kor) { kcf k = ((kor) o).aty(); owner = k == null ? null : k.bWI(); }
        else if (o instanceof exn) owner = ((exn) o).aKg();
        else if (o instanceof kna) owner = ((kna) o).fGQ;
        else if (o instanceof jdx) owner = ((jdx) o).vK();
        else if (o instanceof cbg) { jdx j = ((cbg) o).aaZ(); owner = j == null ? null : j.vK(); }
        return owner instanceof beo ? (beo) owner : null;
    }

    static SFVector3 pos(beo p) {
        try {
            bdf b = p.bu();
            return b == null ? null : b.getPosition();
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean reserved(SFGUID g) {
        return g != null && (g.equals(bvd.cVR) || g.equals(SFGUID.RESERVED_GUID));
    }

    static float dist(SFVector3 a, SFVector3 b) {
        float dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static String v(SFVector3 p) { return p == null ? "null" : String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", p.x, p.y, p.z); }

    // ------------------------------------------------------------------ 4617 cgs: use object, harvesting

    static void skills() {
        if (harvestSkills != null) return;
        int[] h = new int[0];
        try {
            java.io.File root = new java.io.File(System.getProperty("dfhost.dataRoot", dfhost.terrain.TerrainHeight.DEFAULT_ROOT));
            String s = new String(DfStaticObjects.read(new java.io.File(root, "xml-files/gamelogicinfo/skilltree.xml")), "UTF-8");
            java.util.regex.Matcher mm = java.util.regex.Pattern.compile("<SFName>\\s*<SFString Value=\"([^\"]*)\"\\s*/>\\s*</SFName>\\s*<SFValue>\\s*<SFInteger Value=\"(-?\\d+)\"").matcher(s);
            java.util.List<Integer> hs = new java.util.ArrayList<Integer>();
            while (mm.find()) {
                String n = mm.group(1).toLowerCase(Locale.ROOT);
                int id = Integer.parseInt(mm.group(2));
                if (n.equals("s_use object")) useObjectSkill = id;
                if (n.equals("s_logging") || n.equals("s_mining") || n.equals("s_herb gathering") || n.equals("s_fishing")) hs.add(id);
            }
            h = new int[hs.size()];
            for (int i = 0; i < h.length; i++) h[i] = hs.get(i);
            log("skills: s_Use Object " + useObjectSkill + ", harvesting " + java.util.Arrays.toString(h));
        } catch (Throwable t) {
            log("skill table unreadable (" + t + "): use / harvest checks off");
        }
        harvestSkills = h;
    }

    static boolean harvesting(int skill) {
        for (int h : harvestSkills) if (h == skill) return true;
        return false;
    }

    static String checkSkill(SFMessageBase m, beo player, jis pso, cgs c) {
        skills();
        boolean use = c.SkillType == useObjectSkill, harvest = !use && harvesting(c.SkillType);
        if (!use && !harvest) return null;
        SFVector3 at = pos(player);
        if (at == null) return null;
        if (use && (c.ConfigType & 0x20) != 0 && c.Position != null) {
            float d = dist(c.Position, at);
            if (d > CLAIM_SLACK) {
                String w = verdict(CLAIM, "use-position", m, pso, String.format(Locale.ROOT, "claimed view position %s is %.1f m from the player at %s (slack %.0f m), target %s res %d",
                        v(c.Position), d, v(at), CLAIM_SLACK, c.TargetObjectGUID, c.TargetResourceType));
                if (w != null) return w;
            }
        }
        if ((c.ConfigType & 0x8) == 0 || !reserved(c.TargetObjectGUID) || c.TargetResourceType <= 0) return null;
        float range = use ? STATIC_RANGE : HARVEST_RANGE;
        DfStaticObjects.Hit h = staticMatch(at, range, c.TargetResourceType, c.IU, c.TargetPosition, false, use ? "use-static" : "harvest-static", m);
        if (h == null) {
            return verdict(STATIC, use ? "use-static" : "harvest-static", m, pso, String.format(Locale.ROOT, "no static %s (res %d) within %.0f m of the player at %s (claimed target %s, IU %s)",
                    resName(c.TargetResourceType), c.TargetResourceType, range, v(at), v(c.TargetPosition), c.IU));
        }
        if (harvest && c.IU != null && h.level != null && !h.level.startsWith("(")) {
            boolean match = (c.IU.getObjectGUID() & 0xfffff) == (h.guid & 0xfffff);
            if (match) keyMatch++; else keyMiss++;
            if (keyMatch + keyMiss <= 20) log("harvest key: client IU " + c.IU + (match ? " = " : " != ") + "record " + h + (HARVEST_KEY && !match ? " -> key replaced" : ""));
            if (HARVEST_KEY && !match) c.IU = new SFGUID(c.IU.getNodeID(), 1, h.guid & 0xfffff);
        }
        return null;
    }

    // ------------------------------------------------------------------ 4873 hhj: context command on a static object (bank)

    static String checkContext(SFMessageBase m, beo player, jis pso, hhj h) {
        if (!reserved(h.aau) || h.Position == null) return null;   // a dynamic object: the server looks its mesh up (aqr.kC)
        SFVector3 at = pos(player);
        if (at == null) return null;
        float d = dist(h.Position, at);
        if (d > CLAIM_SLACK) {
            String w = verdict(CLAIM, "bank-position", m, pso, String.format(Locale.ROOT, "claimed position %s is %.1f m from the player at %s (slack %.0f m)", v(h.Position), d, v(at), CLAIM_SLACK));
            if (w != null) return w;
        }
        boolean bankCommand = h.hXS == SFContextConstants$ContextCommandTypes.OPEN_PERSONAL_ACCOUNT.ordinal()
                || h.hXS == SFContextConstants$ContextCommandTypes.OPEN_CLAN_ACCOUNT.ordinal() || h.hXS == SFContextConstants$ContextCommandTypes.OPEN_LOCAL_SAFE.ordinal();
        if (bankCommand && !bank(h.ResourceType))
            return verdict(STATIC, "bank-static", m, pso, "command " + h.hXS + " on " + resName(h.ResourceType) + " (res " + h.ResourceType + "), not a bank");
        DfStaticObjects.Hit hit = staticMatch(at, STATIC_RANGE, h.ResourceType, h.bp, h.Position, bankCommand, "bank-static", m);
        if (hit == null)
            return verdict(STATIC, "bank-static", m, pso, String.format(Locale.ROOT, "no static %s (res %d) within %.0f m of the player at %s (claimed %s)",
                    resName(h.ResourceType), h.ResourceType, STATIC_RANGE, v(at), v(h.Position)));
        return null;
    }

    static boolean bank(int res) {
        try {
            return res > 0 && (res == lft.lcT || lft.Kf(res) || hsj.bvJ().isDescendant(res, lft.lcT));
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean matches(int objRes, int want) {
        if (objRes == want) return true;
        try {
            return hsj.bvJ().isDescendant(objRes, want) || hsj.bvJ().isDescendant(want, objRes);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * The static record of type {@code res} within {@code range} m of the player: the one whose .lvl guid matches the client's
     * key, else the one nearest to the claimed target point. Null ONLY when the index confirms there is none (refuse); no index
     * (data missing) or an unconfirmable case (unresolved types nearby, type unknown to the table, index loading) = allow (a dummy
     * hit whose level is "(...)").
     */
    static DfStaticObjects.Hit staticMatch(SFVector3 at, float range, int res, SFGUID key, SFVector3 target, final boolean bankOnly, String rule, SFMessageBase m) {
        final DfStaticObjects idx = DfStaticObjects.get();
        if (idx == null) {
            DfStaticObjects.Hit h = new DfStaticObjects.Hit();
            h.level = "(no index)";
            return h;
        }
        DfStaticObjects.Verdict v = idx.find(at.x, at.y, at.z, range, res, key == null ? -1 : key.getObjectGUID() & 0xfffff,
                target == null ? null : new float[] { target.x, target.y, target.z }, new DfStaticObjects.ResMatch() {
                    public boolean matches(int objRes, int want) {
                        return (!bankOnly || bank(objRes)) && (DfInteractGuard.matches(objRes, want) || idx.related(objRes, want));
                    }
                });
        if (v.hit != null || v.unsure == null) return v.hit;
        unconfirmed++;
        if (unconfirmed <= 20 || unconfirmed % 100 == 0)
            log(String.format(Locale.ROOT, "ALLOWED unconfirmed %s (#%d): %s/%d from %s, %s (res %d) within %.0f m of %s not in the index, but %s",
                    rule, unconfirmed, m.getClass().getName(), m.caC(), m.cC(), resName(res), res, range, v(at), v.unsure));
        DfStaticObjects.Hit h = new DfStaticObjects.Hit();
        h.level = "(unconfirmed)";
        return h;
    }

    static String resName(int res) {
        try {
            return hsj.bvJ().getName(res);
        } catch (Throwable t) {
            return "res " + res;
        }
    }

    // ------------------------------------------------------------------ [refusal reply]

    static long notStartedSent, notStartedFailed;

    /** A refused 4617 skill start: the game's 4628 ikw "not started" reply (kcf.d), so the client ends its local skill session. */
    static void notStarted(SFMessageBase m) {
        if (!(m instanceof cgs)) return;
        try {
            cgs c = (cgs) m;
            if (c.SkillType <= 0 || c.hQ <= 0) return;   // the client handler ignores these anyway
            kof o = jej.gcl == null || m.alC() == null ? null : jej.gcl.br(m.alC());
            beo p = o == null ? null : playerOf(o);
            // only to the sender's OWN client: a foreign cgs (A names B's player) must never make the server end B's skill
            if (p == null || p.Kw() == null || clientNode(p.Kw()) != m.cC().getNodeID()) return;
            kcf k = p.aty();
            if (!(k instanceof hdb) || ((hdb) k).boz() == null) { notStartedFailed++; return; }
            drx owner = k.bWI();
            exv md = owner.getMessageDelegator();
            ikw r = (ikw) md.a(4628, owner.getGUID(), ((hdb) k).boz());
            r.SkillType = c.SkillType;
            r.hQ = c.hQ;
            md.w(r);
            notStartedSent++;
        } catch (Throwable t) {
            notStartedFailed++;
            if (notStartedFailed <= 5) log("not-started reply failed: " + t);
        }
    }

    // ------------------------------------------------------------------ verdicts

    /** Logs the finding; returns the refusal (enforce) or null (log / off). */
    static String verdict(int mode, String rule, SFMessageBase m, jis pso, String detail) {
        if (mode == OFF) return null;
        String who;
        try { who = pso.kQ() + " (M " + pso.getGUID().getObjectSpaceGUID() + ")"; } catch (Throwable t) { who = String.valueOf(pso); }
        String line = (mode == ENFORCE ? "REFUSED " : "WOULD REFUSE ") + rule + ": " + m.getClass().getName() + "/" + m.caC() + " from " + m.cC() + " for " + who + ": " + detail;
        if (mode == ENFORCE) refused++; else wouldRefuse++;
        lines++;
        if (lines <= 500 || lines % 100 == 0) log(line);
        return mode == ENFORCE ? line : null;
    }

    public static String report() {
        DfStaticObjects s = DfStaticObjects.get();
        return "validate: checked " + seen + " client messages, refused " + refused + ", allowed unconfirmed " + unconfirmed + " (not-started replies " + notStartedSent
                + (notStartedFailed > 0 ? ", failed " + notStartedFailed : "") + "), would refuse " + wouldRefuse + ", errors " + errors
                + ", harvest keys matched " + keyMatch + " / missed " + keyMiss + (s == null ? "" : "; " + s.report());
    }
}
