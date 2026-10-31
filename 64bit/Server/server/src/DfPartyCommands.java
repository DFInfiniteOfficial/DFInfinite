/*
 * [party leader + kick 2026-10-23, notes/party_impl.md 8] Party leader and kick on top of the 1048 party (which has neither).
 * Server-authoritative, GameLogic, game thread. Commands (registered in DfChatCommands, typed as /partykick, /partyleader -
 * the New UI's DfUiSlash turns them into the hidden "!" chat line):
 *   !partykick First Last     leader only: the member leaves through the game's own leave path (17938 fga from his own PSO,
 *                             exactly what his /partyleave sends) + "You were removed from the party by X."
 *   !partyleader First Last   leader only: makes another member the leader
 *   !partyleader              shows the leader and the members
 * Leader = DfPartyInfo.leader(): the creator, then whoever the leader promoted; when the leader is gone (left, kicked, logged
 * out) the longest-standing member (lowest join index). Invites stay open to every member (1048 behaviour).
 * tick() (every second, from DfChatCommands.tick) watches every party of this GameLogic: on any change of members or leader it
 * sends each member the machine line "[party] leader <First Last>" (New UI: party frame caption marker; hidden in chat), and
 * a readable line when the leadership changes hands. A player who just left gets "[party] none".
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;

public final class DfPartyCommands {
    static final String[] KICK_DETAILS = {"/partykick First Last   remove a member from your party (party leader only)",
            "The member leaves exactly as with /partyleave and is told who removed him. He can be invited again."};
    static final String[] LEADER_DETAILS = {"/partyleader              who leads your party",
            "/partyleader First Last   make another member the leader (party leader only)",
            "The creator leads; when the leader leaves or logs out the longest-standing member takes over."};

    private DfPartyCommands() {
    }

    // ------------------------------------------------------------------ commands

    static void kick(DfChatCommands.Ctx c) {
        jis me = c.pso;
        SFGUID party = DfPartyInfo.partyGuid(me);
        if (party == null) { c.error("You are not in a party."); return; }
        String name = c.rest(0);
        if (name.length() == 0) { c.error("Usage: /partykick First Last"); return; }
        SFGUID lead = DfPartyInfo.leader(me);
        if (lead == null || !lead.equals(me.getGUID())) {
            jis l = DfChatCommands.pso(lead);
            c.error("Only the party leader" + (l != null ? " (" + l.kQ() + ")" : "") + " can remove members.");
            return;
        }
        jis t = member(me, name);
        if (t == null) { c.error(name + " is not in your party."); return; }
        if (t == me) { c.error("Use /partyleave to leave the party yourself."); return; }
        fga m = (fga) t.getMessageDelegator().a(17938, t.getGUID(), t.getGUID());   // his own /partyleave (gmc.a(fga) -> hys.b(fga))
        t.getMessageDelegator().w(m);
        kicked++;
        DfChatCommands.say(t, "You were removed from the party by " + me.kQ() + ".", false);
        for (Object g : DfPartyInfo.members(me)) {
            jis o = DfChatCommands.pso((SFGUID) g);
            if (o != null && o != t) DfChatCommands.say(o, t.kQ() + " was removed from the party by " + me.kQ() + ".", false);
        }
        dkh.c(3, "DfPartyCommands", "kick: " + me.kQ() + " removed " + t.kQ() + " from party " + party);
    }

    static void leader(DfChatCommands.Ctx c) {
        jis me = c.pso;
        SFGUID party = DfPartyInfo.partyGuid(me);
        if (party == null) { c.error("You are not in a party."); return; }
        SFGUID lead = DfPartyInfo.leader(me);
        String name = c.rest(0);
        if (name.length() == 0) {
            StringBuilder b = new StringBuilder();
            for (Object g : DfPartyInfo.members(me)) {
                jis o = DfChatCommands.pso((SFGUID) g);
                if (o != null) b.append(b.length() > 0 ? ", " : "").append(o.kQ()).append(g.equals(lead) ? " (leader)" : "");
            }
            c.say("Party: " + b);
            return;
        }
        if (lead == null || !lead.equals(me.getGUID())) {
            jis l = DfChatCommands.pso(lead);
            c.error("Only the party leader" + (l != null ? " (" + l.kQ() + ")" : "") + " can choose a new leader.");
            return;
        }
        jis t = member(me, name);
        if (t == null) { c.error(name + " is not in your party."); return; }
        if (t == me) { c.say("You already lead the party."); return; }
        DfPartyInfo.setLeader(party, t.getGUID());
        promoted++;
        dkh.c(3, "DfPartyCommands", "leader: " + me.kQ() + " made " + t.kQ() + " leader of party " + party);
        // the readable line and the machine line come from tick() (it sees the leader change)
    }

    /** A member of me's party by name (any case), or null. */
    static jis member(jis me, String name) {
        String want = DfChatCommands.norm(name);
        for (Object g : DfPartyInfo.members(me)) {
            jis o = DfChatCommands.pso((SFGUID) g);
            if (o != null && DfChatCommands.norm(o.kQ()).equalsIgnoreCase(want)) return o;
        }
        return null;
    }

    // ------------------------------------------------------------------ watcher

    static final class Seen {
        String sig;       // member PSOs in join order + leader
        SFGUID leader;
        List members;
        long resendAt;    // the line once more a few seconds after a change (a new member's frame may not exist yet)
    }

    static final Map seen = new HashMap();          // party SFGUID -> Seen
    static final Set inParty = new HashSet();       // member PSO GUIDs seen in a party last scan
    static long next = 0;
    static int kicked = 0, promoted = 0, handovers = 0, lines = 0, errors = 0;
    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.partyleader", "true"));

    /** Game thread, every GameLogic tick (DfChatCommands.tick); works once a second. */
    public static void tick() {
        if (!ENABLED) return;
        long now = System.currentTimeMillis();
        if (now < next) return;
        next = now + 1000;
        try {
            scan(now);
        } catch (Throwable e) {
            if (++errors <= 10) dkh.c(5, "DfPartyCommands", "scan: " + e);
        }
    }

    static void scan(long now) throws Exception {
        if (jej.gcl == null) return;
        Map parties = new HashMap();                     // party -> a member PSO
        Set nowIn = new HashSet();
        java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        Object[] spaces = ((List) f.get(jej.gcl)).toArray();
        for (int i = 0; i < spaces.length; i++) {
            if (!(spaces[i] instanceof guv)) continue;
            SFGUID g = ((guv) spaces[i]).getGUID();
            if (g == null) continue;
            kof o = ((guv) spaces[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
            if (!(o instanceof jis)) continue;
            SFGUID p = DfPartyInfo.partyGuid(o);
            if (p == null) continue;
            if (!parties.containsKey(p)) parties.put(p, o);
        }
        for (Iterator it = parties.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry) it.next();
            SFGUID party = (SFGUID) e.getKey();
            List members = DfPartyInfo.members(e.getValue());
            if (members.isEmpty()) continue;
            SFGUID lead = DfPartyInfo.leader(e.getValue());
            nowIn.addAll(members);
            String sig = members + "|" + lead;
            Seen s = (Seen) seen.get(party);
            boolean changed = s == null || !sig.equals(s.sig);
            if (s != null && changed && s.leader != null && lead != null && !lead.equals(s.leader)) {
                jis nl = DfChatCommands.pso(lead);
                boolean gone = !members.contains(s.leader);
                if (gone) handovers++;
                for (Object g : members) {
                    jis o = DfChatCommands.pso((SFGUID) g);
                    if (o == null || nl == null) continue;
                    DfChatCommands.say(o, (o == nl ? "You are" : nl.kQ() + " is") + " now the party leader" + (gone ? " (the leader left)." : "."), false);
                }
            }
            if (s == null) { s = new Seen(); seen.put(party, s); }
            if (changed || (s.resendAt > 0 && now >= s.resendAt)) {
                jis nl = DfChatCommands.pso(lead);
                for (Object g : members) {
                    jis o = DfChatCommands.pso((SFGUID) g);
                    if (o != null) { DfChatCommands.say(o, "[party] leader " + (nl != null ? nl.kQ() : "?"), false); lines++; }
                }
                s.resendAt = changed ? now + 3000 : 0;
            }
            s.sig = sig;
            s.leader = lead;
            s.members = members;
        }
        // parties that ended, players who left: forget, tell the leavers
        for (Iterator it = seen.keySet().iterator(); it.hasNext();) if (!parties.containsKey(it.next())) it.remove();
        for (Iterator it = inParty.iterator(); it.hasNext();) {
            SFGUID g = (SFGUID) it.next();
            if (nowIn.contains(g)) continue;
            jis o = DfChatCommands.pso(g);
            if (o != null) { DfChatCommands.say(o, "[party] none", false); lines++; }
        }
        inParty.clear();
        inParty.addAll(nowIn);
        DfPartyInfo.forgetEnded(parties.keySet());
    }

    public static String report() {
        return "party: kicks=" + kicked + " promotions=" + promoted + " handovers=" + handovers + " lines=" + lines + " parties=" + seen.size() + " errors=" + errors;
    }
}
