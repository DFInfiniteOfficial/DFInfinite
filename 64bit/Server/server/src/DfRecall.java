/*
 * [recalls 2026-10-22, notes/recalls.md] Player recalls on a GameLogic node: Bindstone Recall, House Recall, Capital Recall.
 * Server-authoritative: dfhost.RecallRelay takes the client's request off the router thread (a chat line "!recall <what>"
 * in any channel = 2316 cmt, or the game's own /bindstone_recall and /house_recall = 4617 cgs with s_Bindstone Recall /
 * s_House Recall) and hands it to this class on the game thread, which also gets tick() every game tick.
 *
 * Destination (decided here, never by the client):
 *   bind    = kpe.aGL(), the spawn spot of the bindstone the character is bound to (what a respawn uses)
 *   house   = icm.bBp(), the house manager's teleport spot (the game's own house recall target, beo.a(dtz)); refused without a house
 *   capital = the player-spawn spot (acz.tj(), mesh attach point AttachPoint_Player_Spawn_Location) of the race capital's
 *             greater bindstone, found by name in the GameLogic's bindstone manager bi (bvd.cWz)
 * Move: the game's own system teleport, 11052 bts{LimboStates.TELEPORTING, Position} to the player's session (the path
 * beo.a(dtz) - the original house/bindstone recall - and the summon skill axh use): parking, despawn, respawn at the spot.
 * Channel: dfhost.recall.channelSeconds (10) standing still; cancelled by moving more than dfhost.recall.moveTolerance m
 * (1.5), by losing health, by drawing a weapon or spell, by dying/mounting/swimming, or by "!recall cancel".
 * Refused: dead, mounted, swimming, climbing, weapon/spell drawn, health lost or weapon drawn within
 * dfhost.recall.combatSeconds (30), cooldown running, another recall channelling.
 * Cooldowns (seconds, -Ddfhost.recall.cooldown.bind/house/capital, defaults 600/600/3600) start when the teleport is sent
 * and persist per character in dfhost.recall.file (default ../recall_cooldowns.properties from the host's cwd data/dev,
 * i.e. data/recall_cooldowns.properties) as wall-clock times, so they survive logout and restarts.
 * Replies: chat notification NOTIFICATION_GENERIC (heu 2305) - a readable line plus a machine line "[recall] ..." (notes/recalls.md).
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Properties;
import spenefett.gamelogic.darkfall.SFDarkfallConstants$Races;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfRecall {
    static final String[] TYPES = {"bind", "house", "capital"};
    static final String[] LABEL = {"your bindstone", "your house", "your capital"};
    static final double CHANNEL = dbl("dfhost.recall.channelSeconds", 10);
    static final double COMBAT = dbl("dfhost.recall.combatSeconds", 30);
    static final double MOVE_TOLERANCE = dbl("dfhost.recall.moveTolerance", 1.5);
    static final long[] COOLDOWN = {(long) (dbl("dfhost.recall.cooldown.bind", 600) * 1000), (long) (dbl("dfhost.recall.cooldown.house", 600) * 1000),
            (long) (dbl("dfhost.recall.cooldown.capital", 3600) * 1000)};
    static final File FILE = new File(System.getProperty("dfhost.recall.file", "../recall_cooldowns.properties"));
    /** race enum name (SFDarkfallConstants$Races) -> capital greater bindstone name (dynamic_objects_bindstones.xml) */
    static final Map CAPITALS = new HashMap();

    static {
        CAPITALS.put("DF_RACE_HUMAN_ENUM", System.getProperty("dfhost.recall.capital.human", "Sanguine"));
        CAPITALS.put("DF_RACE_DWARF_ENUM", System.getProperty("dfhost.recall.capital.dwarf", "Ymir's Tear"));
        CAPITALS.put("DF_RACE_ALFAR_ENUM", System.getProperty("dfhost.recall.capital.alfar", "Shoal"));
        CAPITALS.put("DF_RACE_MAHIRIM_ENUM", System.getProperty("dfhost.recall.capital.mahirim", "Red Moon"));
        CAPITALS.put("DF_RACE_MIRDAIN_ENUM", System.getProperty("dfhost.recall.capital.mirdain", "Charybdis"));
        CAPITALS.put("DF_RACE_ORK_ENUM", System.getProperty("dfhost.recall.capital.ork", "Flaming Skull"));
    }

    static final class Channel {
        beo player;
        jis pso;
        int type;
        long start;
        SFVector3 from;
        SFVector3 dest;
        String where;
    }

    /** per character id: last use (wall ms) per type */
    static final Map lastUse = new HashMap();
    /** per character id: last time health dropped or a weapon/spell was out (wall ms) */
    static final Map lastCombat = new HashMap();
    static final Map lastHealth = new HashMap();
    static final Map channels = new HashMap();
    static boolean loaded = false;
    static long nextPoll = 0;
    static int done = 0, refused = 0, cancelled = 0;

    private DfRecall() {
    }

    static double dbl(String key, double def) {
        try {
            return Double.parseDouble(System.getProperty(key, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ entry points (dfhost.RecallRelay, game thread)

    /** Request codes in 4617 cgs.SkillType besides s_Bindstone Recall / s_House Recall (notes/recalls.md). */
    public static final int CODE_STATUS = -0x52430001, CODE_CANCEL = -0x52430002, CODE_CAPITAL = -0x52430003;
    /** [gank 2, 2026-10-23, notes/gank_mode.md 6] "!recall release": a knocked-down player dies now (DfGank.release); the New UI
     * sends it when Space hits a focused dialog button while the player is down. Rides on the recall transport (gld chat ->
     * 4617 code -> GameLogic game thread). */
    public static final int CODE_RELEASE = -0x52430004;

    public static boolean isRequestCode(int skill) {
        return skill == arc.aQB || skill == arc.aQE || skill == CODE_STATUS || skill == CODE_CANCEL || skill == CODE_CAPITAL
                || skill == CODE_RELEASE;
    }

    /**
     * On the gld (chat server ccs at (101,8,6)): a chat line "!recall <what>" from a client becomes a 4617 cgs with the
     * request code, sent in the client's name to its player object on the GameLogic (ffj.mu of the chat client record).
     */
    public static String forward(Object message) {
        if (!(message instanceof cmt)) return "recall: not a chat line: " + message;
        cmt c = (cmt) message;
        Map clients = chatClients();
        Object f = clients == null || c.cC() == null ? null : clients.get(bvd.i(bvd.cXO, c.cC().getNodeID()));
        if (!(f instanceof ffj) || ((ffj) f).mu == null) return "recall: no chat client record for " + c.cC();
        String own = DfOwnership.denyChat(c, f, "recall");   // [audit3 W0-C L1-04]
        if (own != null) return own;
        String[] w = c.dNk.trim().toLowerCase().split(" +");
        String what = w.length > 1 ? w[1] : "status";
        int code = what.startsWith("bind") ? arc.aQB : what.startsWith("house") ? arc.aQE : what.startsWith("cap") ? CODE_CAPITAL
                : what.equals("cancel") || what.equals("stop") ? CODE_CANCEL : what.equals("release") ? CODE_RELEASE : CODE_STATUS;
        Object ccs = jej.gcl.br(bvd.cWb);
        exv md = ((esw) ccs).getMessageDelegator();
        cgs g = (cgs) md.a(4617, c.cC(), ((ffj) f).mu);
        g.SkillType = code;
        md.w(g);
        return "recall: chat '" + c.dNk.trim() + "' from " + c.cC() + " -> 4617 code " + code + " to " + ((ffj) f).mu;
    }

    /** On the GameLogic: a recall request (4617 cgs with a request code) to the player object or the PSO. */
    public static String handle(Object message) {
        load();
        if (message instanceof cmt) return forward(message);   // a chat server on this node (standalone layouts)
        if (message instanceof cgs) {
            cgs g = (cgs) message;
            // [audit3 W0-C L1-04] recall / release act on the player the request is addressed to: only his own client may ask
            String own = DfOwnership.deny(message, "recall");
            if (own != null) return own;
            kof o = jej.gcl == null ? null : jej.gcl.br(g.alC());
            if (o instanceof jis) o = ((jis) o).bQR();
            if (!(o instanceof beo)) return "recall: cgs target " + g.alC() + " is not a player object or PSO";
            int k = g.SkillType;
            if (k == CODE_RELEASE) return DfGank.release((beo) o);
            return request((beo) o, k == arc.aQB ? "bind" : k == arc.aQE ? "house" : k == CODE_CAPITAL ? "capital" : k == CODE_CANCEL ? "cancel" : "status");
        }
        return "recall: unexpected " + message;
    }

    /** A skill request of a player that is not a recall (attack, spell, ...): cancels his channel. */
    public static void action(Object message) {
        if (!(message instanceof cgs)) return;
        cgs g = (cgs) message;
        kof o = jej.gcl == null ? null : jej.gcl.br(g.alC());
        if (!(o instanceof beo)) return;
        // [audit3 W0-C L1-04] only the player's own skill use cancels his channel (not a request addressed to him by another client)
        String own = DfOwnership.deny(message, "recall action");
        if (own != null) {
            if (DfOwnership.denied <= 20 || DfOwnership.denied % 100 == 0) DfOwnership.log(own);
            return;
        }
        beo player = (beo) o;
        if (player.Kw() == null) return;
        Integer m = new Integer(player.Kw().getGUID().getObjectSpaceGUID());
        Channel ch = (Channel) channels.get(m);
        if (ch != null && !movementSkill(g.SkillType)) cancel(ch, "attack", "you used a skill");
    }

    static boolean movementSkill(int skill) {
        String n = null;
        try {
            n = hsj.bvK().getName(skill);
        } catch (Throwable ignored) {
        }
        if (n == null) return false;
        n = n.toLowerCase();
        return n.equals("s_run") || n.equals("s_sprint") || n.equals("s_jump") || n.equals("s_walk") || n.contains("crouch") || n.contains("swim")
                || n.equals("s_mahirim run");
    }

    public static void tick() {
        long now = System.currentTimeMillis();
        if (now >= nextPoll) {
            nextPoll = now + 500;
            pollCombat(now);
        }
        if (channels.isEmpty()) return;
        for (Iterator it = channels.values().iterator(); it.hasNext();) {
            Channel ch = (Channel) it.next();
            String bad = blocker(ch.player, false);
            if (bad == null && ch.player.bu() != null) {
                SFVector3 p = ch.player.bu().getPosition();
                float dx = p.x - ch.from.x, dy = p.y - ch.from.y, dz = p.z - ch.from.z;
                if (Math.sqrt(dx * dx + dy * dy + dz * dz) > MOVE_TOLERANCE) bad = "moved";
            }
            if (bad == null) {
                Long c = (Long) lastCombat.get(new Integer(m(ch)));
                if (c != null && c.longValue() > ch.start) bad = "damage";
            }
            if (bad != null) {
                it.remove();
                cancelled++;
                say(ch.pso, "Recall to " + ch.where + " interrupted (" + reason(bad) + ").", "cancel " + TYPES[ch.type] + " " + bad);
                continue;
            }
            if (now - ch.start >= (long) (CHANNEL * 1000)) {
                it.remove();
                teleport(ch, now);
            }
        }
    }

    // ------------------------------------------------------------------ requests

    static String request(beo player, String what) {
        jis pso = player.Kw();
        if (pso == null) return "recall: player " + player.getGUID() + " has no PSO";
        int m = pso.getGUID().getObjectSpaceGUID();
        if (what.equals("status")) {
            say(pso, null, status(pso, m));
            return "recall: status for " + m;
        }
        if (what.equals("cancel")) {
            Channel ch = (Channel) channels.remove(new Integer(m));
            if (ch != null) {
                cancelled++;
                say(pso, "Recall cancelled.", "cancel " + TYPES[ch.type] + " request");
            } else {
                say(pso, null, "cancel none");
            }
            return "recall: cancel for " + m;
        }
        int type = what.startsWith("bind") ? 0 : what.startsWith("house") ? 1 : what.startsWith("cap") ? 2 : -1;
        if (type < 0) {
            say(pso, "Usage: !recall bind | house | capital | status | cancel", "refused ? unknown");
            return "recall: unknown '" + what + "' from " + m;
        }
        if (channels.containsKey(new Integer(m))) return refuse(pso, type, "busy", "you are already recalling");
        long now = System.currentTimeMillis();
        long left = remaining(m, type, now);
        if (left > 0) return refuse(pso, type, "cooldown " + (left + 999) / 1000, "it is ready again in " + clock((left + 999) / 1000));
        String bad = blocker(player, true);
        if (bad != null) return refuse(pso, type, bad, reason(bad));
        Long c = (Long) lastCombat.get(new Integer(m));
        if (c != null && now - c.longValue() < (long) (COMBAT * 1000)) {
            long wait = ((long) (COMBAT * 1000) - (now - c.longValue()) + 999) / 1000;
            return refuse(pso, type, "combat " + wait, "you were in combat; wait " + wait + " s");
        }
        Channel ch = new Channel();
        ch.player = player;
        ch.pso = pso;
        ch.type = type;
        ch.start = now;
        ch.from = player.bu() == null ? new SFVector3() : player.bu().getPosition();
        String[] where = new String[1];
        ch.dest = destination(pso, type, where);
        ch.where = where[0];
        if (ch.dest == null) return refuse(pso, type, type == 1 ? "no-house" : "no-destination", where[0]);
        channels.put(new Integer(m), ch);
        say(pso, "Recalling to " + ch.where + " in " + (int) CHANNEL + " s - stand still.", "start " + TYPES[type] + " " + (int) CHANNEL);
        return "recall: " + m + " channels " + TYPES[type] + " to " + ch.where + " " + ch.dest;
    }

    static String refuse(jis pso, int type, String code, String why) {
        refused++;
        say(pso, "Cannot recall to " + LABEL[type] + ": " + why + ".", "refused " + TYPES[type] + " " + code);
        return "recall: refused " + TYPES[type] + " for " + pso.getGUID().getObjectSpaceGUID() + ": " + code;
    }

    static void cancel(Channel ch, String code, String why) {
        channels.remove(new Integer(m(ch)));
        cancelled++;
        say(ch.pso, "Recall to " + ch.where + " interrupted (" + why + ").", "cancel " + TYPES[ch.type] + " " + code);
    }

    static int m(Channel ch) {
        return ch.pso.getGUID().getObjectSpaceGUID();
    }

    /** Why the player cannot recall now, or null. initial = at the request (a drawn weapon refuses; during the channel it cancels). */
    static String blocker(beo player, boolean initial) {
        if (player.bu() == null || player.iH() == null || player.iH().LI() == null) return "no-body";
        keb s = player.iH().LI();
        if (!s.isAlive()) return "dead";
        if (s.bXY()) return "mounted";
        if (s.aYH() == 7 || s.bYc()) return "swimming";
        if (s.bXU()) return "climbing";
        if (s.bXK() == 2 || s.bXK() == 3) return "armed";
        return null;
    }

    static String reason(String code) {
        if (code.equals("dead")) return "you are dead";
        if (code.equals("mounted")) return "dismount first";
        if (code.equals("swimming")) return "not while swimming";
        if (code.equals("climbing")) return "not while climbing";
        if (code.equals("armed")) return "sheathe your weapon or spell first";
        if (code.equals("moved")) return "you moved";
        if (code.equals("damage")) return "you took damage";
        if (code.equals("no-body")) return "your character is not in the world";
        return code;
    }

    // ------------------------------------------------------------------ destinations

    static SFVector3 destination(jis pso, int type, String[] where) {
        if (type == 0) {
            kpe k = pso.bRd();
            SFVector3 p = k == null ? null : k.aGL();
            where[0] = "your bindstone";
            if (p == null || (p.x == 0f && p.y == 0f && p.z == 0f)) {
                where[0] = "you are not bound to a bindstone";
                return null;
            }
            return new SFVector3(p);
        }
        if (type == 1) {
            icm h = pso.bRB();
            if (h == null || h.bBq() == null || h.bBp() == null) {
                where[0] = "you do not own a house";
                return null;
            }
            where[0] = "your house";
            return new SFVector3(h.bBp());
        }
        String race = raceName(pso);
        String stone = (String) CAPITALS.get(race);
        if (stone == null) {
            where[0] = "your race has no capital (" + race + ")";
            return null;
        }
        where[0] = stone;
        SFVector3 p = bindstoneSpawn(stone);
        if (p == null) where[0] = "the bindstone of " + stone + " is not loaded on this server";
        return p;
    }

    static String raceName(jis pso) {
        Object[] v = SFDarkfallConstants$Races.class.getEnumConstants();
        int r = pso.uw();
        return r >= 0 && r < v.length ? v[r].toString() : "race " + r;
    }

    /** The player-spawn spot of a world bindstone by name (bi.cn: bindstone GUID -> jxq). */
    static SFVector3 bindstoneSpawn(String name) {
        try {
            Object bi = jej.gcl.br(bvd.cWz);
            java.lang.reflect.Field f = bi.getClass().getDeclaredField("cn");
            f.setAccessible(true);
            Map stones = (Map) f.get(bi);
            for (Iterator it = stones.values().iterator(); it.hasNext();) {
                jxq s = (jxq) it.next();
                if (name.equalsIgnoreCase(s.wC()) && s.tj() != null) return new SFVector3(s.tj());
            }
        } catch (Throwable e) {
            dkh.c(5, "DfRecall", "bindstoneSpawn(" + name + ") " + e);
        }
        return null;
    }

    // ------------------------------------------------------------------ teleport

    static void teleport(Channel ch, long now) {
        arw session = ch.player.yg();
        if (session == null) {
            say(ch.pso, "Recall failed: no session.", "cancel " + TYPES[ch.type] + " no-session");
            return;
        }
        bts b = (bts) ch.player.getMessageDelegator().a(11052, ch.player.getGUID(), session.getGUID());
        b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
        int m = m(ch);
        // [safe arrival 2026-11-01] a bindstone / capital recall lands on a free spot 2..10 m from the stone (as a respawn does), a house
        // recall on the house's teleport spot unless someone / something occupies it; chosen now, at the teleport
        b.Position = ch.type == 1 ? DfSafeArrival.teleport(ch.dest, m, "house recall of " + m) : DfSafeArrival.bind(ch.dest, m, TYPES[ch.type] + " recall of " + m);
        b.cQt = ch.type == 0;
        long[] t = uses(m);
        t[ch.type] = now;
        save();
        done++;
        say(ch.pso, "Recalled to " + ch.where + ".", "done " + TYPES[ch.type] + " " + COOLDOWN[ch.type] / 1000);
        dkh.c(3, "DfRecall", "recall " + TYPES[ch.type] + " of " + m + " to " + ch.where + " " + b.Position + " (spot " + ch.dest + ", done=" + done + ")");
        ((esw) session).receiveMessage(b);
    }

    // ------------------------------------------------------------------ combat tracking

    /** Every 0.5 s: health of every chat-known player (ccs map) - a drop marks combat; a drawn weapon/spell does too. */
    static void pollCombat(long now) {
        Map clients = chatClients();
        if (clients == null) return;
        for (Iterator it = clients.values().iterator(); it.hasNext();) {
            Object f = it.next();
            if (!(f instanceof ffj)) continue;
            ffj c = (ffj) f;
            if (c.mu == null || c.kT == null) continue;
            kof o = jej.gcl.br(c.mu);
            if (!(o instanceof beo)) continue;
            beo p = (beo) o;
            Integer m = new Integer(c.kT.getObjectSpaceGUID());
            float h;
            try {
                h = p.aup().q(352);
            } catch (Throwable e) {
                continue;
            }
            Float before = (Float) lastHealth.put(m, new Float(h));
            boolean combat = before != null && h < before.floatValue() - 0.01f;
            keb s = p.iH() == null ? null : p.iH().LI();
            if (s != null && (s.bXK() == 2 || s.bXK() == 3)) combat = true;
            if (combat) lastCombat.put(m, new Long(now));
        }
    }

    static Map chatClients() {
        try {
            Object ccs = jej.gcl.br(bvd.cWb);
            java.lang.reflect.Field f = ccs.getClass().getDeclaredField("dyp");
            f.setAccessible(true);
            return (Map) f.get(ccs);
        } catch (Throwable e) {
            return null;
        }
    }

    static beo playerOfChatClient(SFGUID from) {
        Map clients = chatClients();
        if (clients == null || from == null) return null;
        Object f = clients.get(bvd.i(bvd.cXO, from.getNodeID()));
        if (!(f instanceof ffj) || ((ffj) f).mu == null) return null;
        kof o = jej.gcl.br(((ffj) f).mu);
        return o instanceof beo ? (beo) o : null;
    }

    // ------------------------------------------------------------------ cooldowns + persistence

    static long[] uses(int m) {
        long[] t = (long[]) lastUse.get(new Integer(m));
        if (t == null) {
            t = new long[3];
            lastUse.put(new Integer(m), t);
        }
        return t;
    }

    static long remaining(int m, int type, long now) {
        long t = uses(m)[type];
        if (t <= 0) return 0;
        long left = t + COOLDOWN[type] - now;
        return left > 0 ? left : 0;
    }

    static String status(jis pso, int m) {
        long now = System.currentTimeMillis();
        icm h = pso.bRB();
        boolean house = h != null && h.bBq() != null && h.bBp() != null;
        Channel ch = (Channel) channels.get(new Integer(m));
        String chan = ch == null ? "none" : TYPES[ch.type] + ":" + Math.max(0, (long) (CHANNEL * 1000) - (now - ch.start) + 999) / 1000;
        return "status bind=" + (remaining(m, 0, now) + 999) / 1000 + " house=" + (house ? String.valueOf((remaining(m, 1, now) + 999) / 1000) : "-1")
                + " capital=" + (remaining(m, 2, now) + 999) / 1000 + " channel=" + chan
                + " cd=" + COOLDOWN[0] / 1000 + "," + COOLDOWN[1] / 1000 + "," + COOLDOWN[2] / 1000;
    }

    static void load() {
        if (loaded) return;
        loaded = true;
        for (Iterator it = CAPITALS.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry) it.next();
            dkh.c(3, "DfRecall", "capital of " + e.getKey() + " = '" + e.getValue() + "' player spawn " + bindstoneSpawn((String) e.getValue()));
        }
        if (!FILE.isFile()) return;
        Properties p = new Properties();
        try {
            FileInputStream in = new FileInputStream(FILE);
            try {
                p.load(in);
            } finally {
                in.close();
            }
        } catch (Exception e) {
            dkh.c(5, "DfRecall", "load " + FILE + ": " + e);
            return;
        }
        for (Iterator it = p.keySet().iterator(); it.hasNext();) {
            String k = (String) it.next();
            int dot = k.indexOf('.');
            if (dot < 0) continue;
            try {
                int m = Integer.parseInt(k.substring(0, dot));
                String t = k.substring(dot + 1);
                for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(t)) uses(m)[i] = Long.parseLong(p.getProperty(k));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    static void save() {
        Properties p = new Properties();
        for (Iterator it = lastUse.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry) it.next();
            long[] t = (long[]) e.getValue();
            for (int i = 0; i < TYPES.length; i++) if (t[i] > 0) p.setProperty(e.getKey() + "." + TYPES[i], String.valueOf(t[i]));
        }
        try {
            File tmp = new File(FILE.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                p.store(out, "dfhost recall cooldowns: <character id>.<bind|house|capital> = last use, epoch ms (DfRecall)");
            } finally {
                out.close();
            }
            if (FILE.exists() && !FILE.delete()) dkh.c(5, "DfRecall", "could not replace " + FILE);
            if (!tmp.renameTo(FILE)) dkh.c(5, "DfRecall", "could not write " + FILE);
        } catch (Exception e) {
            dkh.c(5, "DfRecall", "save " + FILE + ": " + e);
        }
    }

    // ------------------------------------------------------------------ chat

    static String clock(long s) {
        return s >= 60 ? (s / 60) + " min " + (s % 60) + " s" : s + " s";
    }

    /** text (may be null) as a readable line, then the machine line "[recall] <machine>". */
    static void say(jis pso, String text, String machine) {
        try {
            if (text != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[recall] " + machine)});
        } catch (Throwable e) {
            dkh.c(5, "DfRecall", "say: " + e);
        }
    }

    public static String report() {
        return "recall: done=" + done + " refused=" + refused + " cancelled=" + cancelled + " channelling=" + channels.size();
    }
}
