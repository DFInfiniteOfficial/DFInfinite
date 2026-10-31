/*
 * [dungeon portals 2026-10-23, notes/dungeon_portals.md] Dungeon entrances and exits (SFPortal dqt, r_Portal Planar /
 * r_Portal Vortex, zones/dynamic_objects_portals.xml) on a GameLogic node: F on a portal starts a CHANNEL; only a
 * completed channel teleports.
 *
 * The game's path up to the destination is unchanged: the client's F = 4617 cgs s_Use Object (TargetObjectGUID = the
 * portal, IU = its mesh) -> kcn SFUseObjectSkill (start constraints: MovementMode Idle, WeaponMode Unarmed, not crouching
 * / resting; 1028 range check) -> dgy SFUseObjectFO r_Portals branch -> 23044 / 23045 (key) / 23046 to the portal ->
 * 23047 nt{a random target of the portal}. There the 1.0 game sent 11052 bts TELEPORTING at once (an instant teleport -
 * no timer exists for portals in this data: s_Use Object runs on "Infinite Basic Timer" / sf_Timer Infinite). Our dgy
 * override (Source/server_host/src/dgy.java) hands the destination to {@link #channel} instead.
 *
 * Channel (the owner's description of the original: a bar of ~20 s before you are sent in, interrupted by a hit - an
 * anti-abuse rule against hopping in and out of dungeons to escape PvP): dfhost.portal.channelSeconds (default 20) of
 * standing at the portal. Interrupted by: losing health (any hit / damage), moving more than dfhost.portal.moveTolerance m
 * (1.5; the use skill's own MovementMode Idle rule), drawing a weapon or spell (its WeaponMode Unarmed rule), dying /
 * being knocked down, mounting, swimming, any other non-movement skill (attack, spell, another use), logging out.
 * On completion: 11052 bts TELEPORTING to the session with the destination the portal chose (the path dgy / DfRecall use).
 * No teleport without a completed channel.
 *
 * Replies: chat notification NOTIFICATION_GENERIC - a readable line plus a machine line for the New UI channel bar:
 *   [portal] start <seconds> in|out <portal name>   [portal] cancel <reason>   [portal] done <portal name>
 * (in = into a dungeon, out = back to the surface; the New UI titles its centre bar "Entering" / "Leaving")
 * reasons: damage moved armed dead mounted swimming skill gone
 * -Ddfhost.portal.channelSeconds=0 restores the game's instant teleport.
 */
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfPortal {
    static final double CHANNEL = dbl("dfhost.portal.channelSeconds", 20);
    static final double MOVE_TOLERANCE = dbl("dfhost.portal.moveTolerance", 1.5);

    static final class Channel {
        beo player;
        int m;
        String name;
        SFGUID portal;
        SFVector3 dest;
        SFVector3 from;
        float health;
        long start;
    }

    /** character id -> channel */
    static final Map channels = new HashMap();
    static int started = 0, done = 0, cancelled = 0, refused = 0;

    private DfPortal() {
    }

    static double dbl(String key, double def) {
        try {
            return Double.parseDouble(System.getProperty(key, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ entry points

    /**
     * dgy (SFUseObjectFO) after the portal answered with its destination: start the channel. True = handled here (dgy must
     * not teleport); false = channel switched off (dgy teleports at once, the 1.0 behaviour).
     */
    public static boolean channel(SFGUID source, Object portalObject, SFVector3 dest) {
        if (CHANNEL <= 0) return false;
        kof o = jej.gcl == null || source == null ? null : jej.gcl.br(source);
        if (o instanceof jis) o = ((jis) o).bQR();
        if (!(o instanceof beo)) {
            dkh.c(5, "DfPortal", "channel: source " + source + " is not a player - no teleport");
            return true;
        }
        beo player = (beo) o;
        int m = m(player);
        String name = portalObject instanceof izr && ((izr) portalObject).bMQ() != null ? ((izr) portalObject).bMQ() : "the portal";
        String bad = blocker(player);
        if (bad != null) {
            refused++;
            say(player, "You cannot use the portal: " + words(bad) + ".", "cancel " + bad);
            dkh.c(3, "DfPortal", "portal: " + m + " refused at '" + name + "': " + bad);
            return true;
        }
        Integer key = new Integer(m);
        Channel old = (Channel) channels.get(key);
        if (old != null && old.portal != null && portalObject instanceof gcu && old.portal.equals(((gcu) portalObject).getGUID())) {
            dkh.c(3, "DfPortal", "portal: " + m + " pressed F again at '" + name + "' - channel continues");
            return true;
        }
        Channel c = new Channel();
        c.player = player;
        c.m = m;
        c.name = name;
        c.portal = portalObject instanceof gcu ? ((gcu) portalObject).getGUID() : null;
        c.dest = arrival(dest);
        c.from = new SFVector3(player.bu().getPosition());
        c.health = health(player);
        c.start = System.currentTimeMillis();
        channels.put(key, c);
        started++;
        int secs = (int) Math.round(CHANNEL);
        say(player, (c.dest.y < -1000f ? "Entering " : "Leaving ") + name + " in " + secs + " s - stand still, a hit interrupts.", "start " + secs + (c.dest.y < -1000f ? " in " : " out ") + name);
        dkh.c(3, "DfPortal", "portal: " + m + " channels '" + name + "' " + c.portal + " for " + secs + " s from " + c.from + " (health " + c.health + ") -> " + c.dest);
        return true;
    }

    /**
     * The arrival spot for a portal target: the floor spot of DfPortalArrivals (generated by dfhost.terrain.PortalArrivals)
     * when the data target lies under a dungeon floor, else the target itself.
     */
    public static SFVector3 arrival(SFVector3 t) {
        float[][] f = DfPortalArrivals.FIX;
        for (int i = 0; i < f.length; i++) {
            if (Math.abs(f[i][0] - t.x) < 0.05f && Math.abs(f[i][1] - t.y) < 0.05f && Math.abs(f[i][2] - t.z) < 0.05f) {
                SFVector3 r = new SFVector3(f[i][3], f[i][4], f[i][5]);
                dkh.c(3, "DfPortal", "portal: arrival " + t + " is under the floor - using " + r);
                return r;
            }
        }
        return new SFVector3(t);
    }

    /** dfhost.PortalRelay: a client's skill request (any cgs) to its player object - a non-movement skill cancels. */
    public static void action(SFGUID dst, int skill) {
        if (channels.isEmpty() || dst == null) return;
        kof o = jej.gcl == null ? null : jej.gcl.br(dst);
        if (o instanceof jis) o = ((jis) o).bQR();
        if (!(o instanceof beo)) return;
        Channel c = (Channel) channels.get(new Integer(m((beo) o)));
        // movement, putting a weapon away and another F (handled by channel(): same portal continues) do not interrupt
        if (c == null || DfRecall.movementSkill(skill) || isSheathe(skill) || skill == arc.aQL) return;
        if (System.currentTimeMillis() - c.start < 1000L) return;   // the F that started it (its use skill may still be finishing)
        cancel(c, "skill");
    }

    /** putting a weapon away is not an action that breaks the channel */
    static boolean isSheathe(int skill) {
        try {
            String n = hsj.bvK().getName(skill);
            return n != null && n.toLowerCase().equals("s_sheathe object");
        } catch (Throwable e) {
            return false;
        }
    }

    /** Every game tick (dfhost.PortalRelay.drain). */
    public static void tick() {
        if (channels.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Iterator it = channels.values().iterator(); it.hasNext();) {
            Channel c = (Channel) it.next();
            String bad = c.player.bu() == null || c.player.Kw() == null ? "gone" : blocker(c.player);
            if (bad == null) {
                SFVector3 p = c.player.bu().getPosition();
                float dx = p.x - c.from.x, dy = p.y - c.from.y, dz = p.z - c.from.z;
                if (Math.sqrt(dx * dx + dy * dy + dz * dz) > MOVE_TOLERANCE) bad = "moved";
            }
            if (bad == null) {
                float h = health(c.player);
                if (h < c.health - 0.01f) bad = "damage";
                else if (h > c.health) c.health = h;   // regeneration / healing does not count
            }
            if (bad != null) {
                it.remove();
                cancelled++;
                say(c.player, "Portal interrupted: " + words(bad) + ".", "cancel " + bad);
                dkh.c(3, "DfPortal", "portal: " + c.m + " channel at '" + c.name + "' interrupted: " + bad);
                continue;
            }
            if (now - c.start >= (long) (CHANNEL * 1000)) {
                it.remove();
                teleport(c);
            }
        }
    }

    static void cancel(Channel c, String why) {
        if (channels.remove(new Integer(c.m)) == null) return;
        cancelled++;
        say(c.player, "Portal interrupted: " + words(why) + ".", "cancel " + why);
        dkh.c(3, "DfPortal", "portal: " + c.m + " channel at '" + c.name + "' interrupted: " + why);
    }

    // ------------------------------------------------------------------ the move

    static void teleport(Channel c) {
        arw session = c.player.yg();
        if (session == null) {
            say(c.player, "Portal failed: no session.", "cancel gone");
            return;
        }
        bts b = (bts) c.player.getMessageDelegator().a(11052, c.player.getGUID(), session.getGUID());
        b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
        b.Position = c.dest;
        done++;
        say(c.player, (c.dest.y < -1000f ? "Entering " : "Leaving ") + c.name + ".", "done " + c.name);
        dkh.c(3, "DfPortal", "portal: " + c.m + " through '" + c.name + "' " + c.portal + " to " + c.dest + " after " + (System.currentTimeMillis() - c.start) / 1000.0 + " s");
        ((esw) session).receiveMessage(b);
    }

    static String blocker(beo player) {
        if (player.bu() == null || player.iH() == null || player.iH().LI() == null) return "gone";
        keb s = player.iH().LI();
        if (!s.isAlive()) return "dead";
        if (s.bXY()) return "mounted";
        if (s.aYH() == 7 || s.bYc()) return "swimming";
        if (s.bXK() == 2 || s.bXK() == 3) return "armed";
        return null;
    }

    static String words(String code) {
        if (code.equals("damage")) return "you were hit";
        if (code.equals("moved")) return "you moved";
        if (code.equals("armed")) return "weapon or spell drawn";
        if (code.equals("dead")) return "you are down";
        if (code.equals("mounted")) return "dismount first";
        if (code.equals("swimming")) return "not while swimming";
        if (code.equals("skill")) return "you used a skill";
        if (code.equals("gone")) return "your character left the world";
        return code;
    }

    static float health(beo player) {
        try {
            return player.aup().q(352);
        } catch (Throwable e) {
            return Float.NaN;
        }
    }

    static int m(beo player) {
        jis pso = player.Kw();
        return pso == null ? -1 : pso.getGUID().getObjectSpaceGUID();
    }

    static void say(beo player, String text, String machine) {
        try {
            jis pso = player.Kw();
            if (pso == null) return;
            if (text != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[portal] " + machine)});
        } catch (Throwable e) {
            dkh.c(5, "DfPortal", "say: " + e);
        }
    }

    public static String report() {
        return "portal: channel=" + CHANNEL + " s started=" + started + " done=" + done + " cancelled=" + cancelled + " refused=" + refused
                + " channelling=" + channels.size();
    }
}
