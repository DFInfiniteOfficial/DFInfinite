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
 *
 * [portal log 2026-11-01] Every step is logged (level 4, tag DfPortal, gl300 log): "use" when an F reaches the portal branch of
 * dgy (player, position, portal, distance, resource), "channels" (start, destination), "refused" / "interrupted" with the
 * reason, "teleport" with the data target and the safe arrival spot, "stale" / "failed" below. An F that never shows a "use"
 * line did not reach the portal: it was refused earlier (DfInteractGuard "validate:" lines, or the use skill's own start rules -
 * a 4628 not-started reply to the client). A channel older than its length + 10 s (the tick never finished it) is dropped
 * when the player presses F again instead of swallowing every later F; one failing channel is cancelled instead of stopping
 * every channel on the node.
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
    static int started = 0, done = 0, cancelled = 0, refused = 0, used = 0, stale = 0, errors = 0;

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
    /** level 4: shown in the gl300 log of every stack (the VPS too) */
    static void log(String s) {
        dkh.c(4, "DfPortal", s);
    }

    public static void note(String s) {
        log("portal: " + s);
    }

    /** dgy: an F (s_Use Object) reached the portal branch - before the portal is asked for its destination */
    public static void used(SFGUID source, Object portalObject, int res) {
        try {
            used++;
            kof o = jej.gcl == null || source == null ? null : jej.gcl.br(source);
            if (o instanceof jis) o = ((jis) o).bQR();
            String who = o instanceof beo ? String.valueOf(m((beo) o)) : String.valueOf(source);
            SFVector3 at = o instanceof beo && ((beo) o).bu() != null ? ((beo) o).bu().getPosition() : null;
            SFVector3 pp = portalObject instanceof izr && ((izr) portalObject).bu() != null ? ((izr) portalObject).bu().getPosition() : null;
            String name = portalObject instanceof izr && ((izr) portalObject).bMQ() != null ? ((izr) portalObject).bMQ() : "?";
            String d = at != null && pp != null ? String.format(java.util.Locale.ROOT, "%.1f m", dist(at, pp)) : "?";
            log("portal: use by " + who + " at " + at + " on '" + name + "' " + (portalObject instanceof gcu ? ((gcu) portalObject).getGUID() : null)
                    + " at " + pp + " (" + d + ", " + hsj.bvJ().getName(res) + ")");
        } catch (Throwable e) {
            log("portal: use (log failed: " + e + ")");
        }
    }

    static float dist(SFVector3 a, SFVector3 b) {
        float dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    public static boolean channel(SFGUID source, Object portalObject, SFVector3 dest) {
        if (CHANNEL <= 0) {
            log("portal: " + source + " instant teleport (channel off) -> " + dest);
            return false;
        }
        kof o = jej.gcl == null || source == null ? null : jej.gcl.br(source);
        if (o instanceof jis) o = ((jis) o).bQR();
        if (!(o instanceof beo)) {
            dkh.c(5, "DfPortal", "channel: source " + source + " is not a player - no teleport");
            refused++;
            return true;
        }
        beo player = (beo) o;
        int m = m(player);
        String name = portalObject instanceof izr && ((izr) portalObject).bMQ() != null ? ((izr) portalObject).bMQ() : "the portal";
        String bad = blocker(player);
        if (bad != null) {
            refused++;
            say(player, "You cannot use the portal: " + words(bad) + ".", "cancel " + bad);
            log("portal: " + m + " refused at '" + name + "': " + bad);
            return true;
        }
        Integer key = new Integer(m);
        Channel old = (Channel) channels.get(key);
        if (old != null && System.currentTimeMillis() - old.start > (long) (CHANNEL * 1000) + 10000L) {
            stale++;
            log("portal: " + m + " stale channel at '" + old.name + "' (" + (System.currentTimeMillis() - old.start) / 1000 + " s old, the tick never finished it) - dropped");
            channels.remove(key);
            old = null;
        }
        if (old != null && old.portal != null && portalObject instanceof gcu && old.portal.equals(((gcu) portalObject).getGUID())) {
            log("portal: " + m + " pressed F again at '" + name + "' - channel continues (" + (System.currentTimeMillis() - old.start) / 1000 + " s in)");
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
        log("portal: " + m + " channels '" + name + "' " + c.portal + " for " + secs + " s from " + c.from + " (health " + c.health + ") -> " + c.dest);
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
            try {
                if (tick(c, now)) it.remove();
            } catch (Throwable e) {
                // one broken channel (a player half logged out, a failed teleport) must not stop every other channel
                it.remove();
                errors++;
                log("portal: " + c.m + " channel at '" + c.name + "' failed: " + e);
                try { say(c.player, "Portal failed - try again.", "cancel gone"); } catch (Throwable ignored) { }
            }
        }
    }

    /** one channel's tick: true = finished (teleported or interrupted) */
    static boolean tick(Channel c, long now) {
        {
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
                cancelled++;
                say(c.player, "Portal interrupted: " + words(bad) + ".", "cancel " + bad);
                log("portal: " + c.m + " channel at '" + c.name + "' interrupted: " + bad);
                return true;
            }
            if (now - c.start >= (long) (CHANNEL * 1000)) {
                teleport(c);
                return true;
            }
            return false;
        }
    }

    static void cancel(Channel c, String why) {
        if (channels.remove(new Integer(c.m)) == null) return;
        cancelled++;
        say(c.player, "Portal interrupted: " + words(why) + ".", "cancel " + why);
        log("portal: " + c.m + " channel at '" + c.name + "' interrupted: " + why);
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
        SFVector3 spot;
        try {
            spot = DfSafeArrival.teleport(c.dest, c.m, "portal '" + c.name + "' of " + c.m);   // [safe arrival 2026-11-01] free arrival spot
        } catch (Throwable e) {
            log("portal: " + c.m + " safe arrival failed (" + e + ") - the data spot");
            spot = null;
        }
        b.Position = spot != null ? spot : c.dest;
        done++;
        say(c.player, (c.dest.y < -1000f ? "Entering " : "Leaving ") + c.name + ".", "done " + c.name);
        log("portal: " + c.m + " teleport through '" + c.name + "' " + c.portal + " to " + b.Position + " (data target " + c.dest + ") after " + (System.currentTimeMillis() - c.start) / 1000.0 + " s");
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
        return "portal: channel=" + CHANNEL + " s uses=" + used + " started=" + started + " done=" + done + " cancelled=" + cancelled + " refused=" + refused
                + " stale=" + stale + " errors=" + errors + " channelling=" + channels.size();
    }
}
