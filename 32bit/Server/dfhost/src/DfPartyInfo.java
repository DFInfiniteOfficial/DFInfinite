/*
 * [party 2026-10-23, notes/party_impl.md] Read-only view of the game's own party state on a GameLogic, for other server code
 * (first user: DfMapShare's party dots, which finds this class by name). Nothing here changes a party.
 *
 * Where the game keeps it (1048, all on the GameLogic that holds the player's PSO):
 *   - every PSO (jis) has a party manager gmc = pso.bRx(); its jfz = gmc.bfH() holds GUID (the party object's GUID, null when
 *     not in a party), eqK (member count as last told by the party), eqJ (max size, 10). gmc.bfI() = "is in a party".
 *     The GUID is set by 17930 dgs (join / every membership change) and cleared by 17939 ebz cW=2 (left) or the logout path
 *     (jis.bQQ / bQW -> gmc.bfJ()).
 *   - the party itself is an hys object (SFParty, server side) created by the party module "for" (bvd.cZe, one per GameLogic);
 *     its private TreeMap dEJ maps member PSO GUID -> jcc (join index TZ, character GUID cD(), names, race, alignment).
 * Must run on the game thread of that GameLogic (as DfMapShare does).
 *
 * Leader (our addition, 1048 has none; notes/party_impl.md 8): the member promoted with /partyleader if he is still in the
 * party, else the longest-standing member (lowest join index = the creator while he stays). DfPartyCommands uses it.
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import spenefett.util.SFGUID;

public final class DfPartyInfo {
    private static java.lang.reflect.Field membersField;

    private DfPartyInfo() {
    }

    /** The party's GUID for a PSO (jis), or null when the player is not in a party. Equal for all members of one party. */
    public static Object partyKey(Object pso) {
        return partyGuid(pso);
    }

    /** Same as partyKey, typed. */
    public static SFGUID partyGuid(Object pso) {
        if (!(pso instanceof jis)) return null;
        gmc pm = ((jis) pso).bRx();
        if (pm == null || !pm.bfI()) return null;
        jfz st = pm.bfH();
        return st == null ? null : st.GUID;
    }

    /** Member count as the party last told this member (17930 dgs eqK); 0 when not in a party. */
    public static int partySize(Object pso) {
        if (partyGuid(pso) == null) return 0;
        return ((jis) pso).bRx().bfH().eqK;
    }

    /**
     * Member PSO GUIDs (node, character id, 50) of the player's party, in join order, read from the party object itself;
     * empty when not in a party or when the party object is not on this node (the live servers run one GameLogic).
     */
    public static List members(Object pso) {
        List out = new ArrayList();
        SFGUID g = partyGuid(pso);
        if (g == null) return out;
        try {
            kof o = ((jis) pso).getMessageDelegator().aKm().bkz().br(g);
            if (!(o instanceof hys)) return out;
            if (membersField == null) {
                java.lang.reflect.Field f = hys.class.getDeclaredField("dEJ");
                f.setAccessible(true);
                membersField = f;
            }
            Map m = (Map) membersField.get(o);
            List rows = new ArrayList(m.values());
            java.util.Collections.sort(rows, new java.util.Comparator() {
                public int compare(Object a, Object b) { return ((jcc) a).TZ - ((jcc) b).TZ; }
            });
            for (int i = 0; i < rows.size(); i++) out.add(((jcc) rows.get(i)).YO());
        } catch (Throwable e) {
            dkh.c(5, "DfPartyInfo", "members(): " + e);
        }
        return out;
    }

    private static final Map promoted = new java.util.HashMap();   // party SFGUID -> leader PSO SFGUID (set by /partyleader)

    /** The leader's PSO GUID of the player's party (see the header), or null when not in a party / party not on this node. */
    public static SFGUID leader(Object pso) {
        SFGUID g = partyGuid(pso);
        if (g == null) return null;
        List m = members(pso);
        if (m.isEmpty()) return null;
        SFGUID p = (SFGUID) promoted.get(g);
        return p != null && m.contains(p) ? p : (SFGUID) m.get(0);
    }

    /** True when this PSO leads its party. */
    public static boolean isLeader(Object pso) {
        SFGUID l = leader(pso);
        return l != null && pso instanceof jis && l.equals(((jis) pso).getGUID());
    }

    static void setLeader(SFGUID party, SFGUID memberPso) {
        promoted.put(party, memberPso);
    }

    /** Drops the promotions of parties that no longer exist (DfPartyCommands' scan). */
    static void forgetEnded(java.util.Set live) {
        promoted.keySet().retainAll(live);
    }

    /** True when both PSOs are in the same party. */
    public static boolean sameParty(Object a, Object b) {
        SFGUID x = partyGuid(a), y = partyGuid(b);
        return x != null && x.equals(y);
    }
}
