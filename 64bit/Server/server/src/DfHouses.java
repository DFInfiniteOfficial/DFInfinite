/*
 * [housing 2026-10-23, notes/housing_impl.md "Map marker data"] World-map feed of the player houses for the New UI's
 * "Player houses" layer (DfUiMapHouses, notes/map_sharing.md section 5). Called from the fmx override's doTick on the
 * GameLogic (game thread, self-throttled to dfhost.houses.intervalMs, default 2500).
 *
 * Every online player (body in the world, same scan as DfMapShare) is sent, as a hidden machine line on the chat
 * notification channel (NOTIFICATION_GENERIC, like [recall] / [mapdots]):
 *   [houses] full | plot <x> <z> <name> | owned <x> <z> <name> | mine <x> <z> <name> | ...
 *   [houses] more | ...      (continuation lines, each at most dfhost.houses.chunkBytes = 3500 characters)
 * once dfhost.houses.settleMs (8000) after he appears (a line sent while he is still entering the world was seen to get
 * lost), and again whenever his list changes (a plot is claimed / abandoned / his own house changes). x / z in metres (one
 * decimal), name without '|'. Kinds: plot = unclaimed foundation (claimable with the matching deed), owned = another
 * player's house, mine = the recipient's own house. An empty world sends "[houses] clear". Off: -Ddfhost.houses=false.
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfHouses {
    static final boolean ON = !"false".equalsIgnoreCase(System.getProperty("dfhost.houses", "true"));
    static final long INTERVAL = Long.getLong("dfhost.houses.intervalMs", 2500L).longValue();
    static final long SETTLE = Long.getLong("dfhost.houses.settleMs", 8000L).longValue();
    static final Map firstSeen = new HashMap();   // Integer M -> Long
    static final Map lastSent = new HashMap();    // Integer M -> String
    static long next = 0;
    static int sent = 0, errors = 0;

    /** One house / plot: position, owner GUID (null = plot) and the name shown. */
    static final class House {
        float x, z; SFGUID owner; String name;
    }

    private DfHouses() { }

    static Object field(Object o, String name) {
        for (Class k = o.getClass(); k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f.get(o); }
            catch (NoSuchFieldException e) { }
            catch (Exception e) { return null; }
        }
        return null;
    }

    static String clean(String s) { return s == null ? "" : s.replace('|', '/').trim(); }

    static String kindName(int res) {
        switch (res) {
            case 103187: case 103182: return "Cottage";
            case 103188: case 103183: return "House";
            case 103189: case 103184: return "Villa";
            case 103190: case 103185: return "Large villa";
            case 103493: case 103494: return "Keep";
            default: return "House";
        }
    }

    /** All houses / plots of the villages of this GameLogic (fmx.ghQ -> byk -> ajh aCJ (plots) / aCK (built houses)). */
    static List houses(Map villages) {
        List out = new ArrayList();
        for (Object v : villages.values()) {
            if (!(v instanceof byk)) continue;
            byk village = (byk) v;
            Object mgr = field(village, "dpi");
            if (mgr == null) continue;
            for (String mapName : new String[] {"aCJ", "aCK"}) {
                Map m = (Map) field(mgr, mapName);
                if (m == null) continue;
                for (Object o : m.values()) {
                    if (!(o instanceof fxj)) continue;
                    fxj h = (fxj) o;
                    if (h.bu() == null || h.bu().getPosition() == null) continue;
                    SFVector3 p = h.bu().getPosition();
                    House e = new House();
                    e.x = p.x; e.z = p.z;
                    fhh owner = h.aYd();
                    String kind = kindName(h.br());
                    if (owner != null && owner.SE() != null) {
                        e.owner = owner.SE();
                        e.name = clean(kind + " of " + clean(owner.us()) + " " + clean(owner.ut()) + ", " + clean(village.Zv()));
                    } else {
                        e.name = clean(kind + " plot, " + clean(village.Zv()));
                    }
                    out.add(e);
                }
            }
        }
        return out;
    }

    static final int CHUNK = Integer.getInteger("dfhost.houses.chunkBytes", 3500).intValue();

    /** The recipient's lines: "full | ..." then "more | ..." continuations of at most CHUNK characters; entries ordered
     *  mine, owned, then plots nearest to the recipient first (a client that reads only the first line still gets the
     *  houses around him). */
    static List lines(List houses, SFGUID me, final float px, final float pz) {
        List out = new ArrayList();
        if (houses.isEmpty()) { out.add("clear"); return out; }
        List sorted = new ArrayList(houses);
        final SFGUID m = me;
        java.util.Collections.sort(sorted, new java.util.Comparator() {
            public int compare(Object a, Object b) {
                House x = (House) a, y = (House) b;
                int kx = x.owner == null ? 2 : x.owner.equals(m) ? 0 : 1, ky = y.owner == null ? 2 : y.owner.equals(m) ? 0 : 1;
                if (kx != ky) return kx - ky;
                float dx = (x.x - px) * (x.x - px) + (x.z - pz) * (x.z - pz), dy = (y.x - px) * (y.x - px) + (y.z - pz) * (y.z - pz);
                return Float.compare(dx, dy);
            }
        });
        StringBuilder sb = new StringBuilder("full");
        for (Object o : sorted) {
            House h = (House) o;
            String kind = h.owner == null ? "plot" : h.owner.equals(me) ? "mine" : "owned";
            String e = " | " + kind + " " + String.format(java.util.Locale.ROOT, "%.1f %.1f", h.x, h.z) + " " + h.name;
            if (sb.length() + e.length() > CHUNK) { out.add(sb.toString()); sb = new StringBuilder("more"); }
            sb.append(e);
        }
        out.add(sb.toString());
        return out;
    }

    /** fingerprint of what the recipient is shown (kinds and positions, not the order): resend only on a change */
    static String key(List houses, SFGUID me) {
        StringBuilder sb = new StringBuilder();
        for (Object o : houses) { House h = (House) o; sb.append(h.owner == null ? 'p' : h.owner.equals(me) ? 'm' : 'o').append(h.x).append(',').append(h.z).append(h.name).append(';'); }
        return sb.toString();
    }

    /** [house taxes 2026-11-01] the village map of the last tick (fmx.ghQ), for the !housetax GM tool (DfHouseTax) */
    static volatile Map villagesRef;

    public static void tick(Map villages) {
        villagesRef = villages;
        if (!ON) return;
        long now = System.currentTimeMillis();
        if (now < next) return;
        next = now + INTERVAL;
        try {
            List hs = houses(villages);
            Set here = new HashSet();
            for (Object o : players()) {
                jis pso = (jis) o;
                Integer key = new Integer(pso.getGUID().getObjectSpaceGUID());
                here.add(key);
                Long t = (Long) firstSeen.get(key);
                if (t == null) firstSeen.put(key, t = new Long(now));
                if (now - t.longValue() < SETTLE) continue;
                String fp = key(hs, pso.getGUID());
                if (fp.equals(lastSent.get(key))) continue;
                lastSent.put(key, fp);
                SFVector3 me = pso.bQR().bu().getPosition();
                List ls = lines(hs, pso.getGUID(), me.x, me.z);
                for (Object l : ls) {
                    pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[] {new lns("[houses] " + l)});
                    sent++;
                }
            }
            firstSeen.keySet().retainAll(here);
            lastSent.keySet().retainAll(here);
        } catch (Throwable e) {
            if (++errors <= 10) dkh.c(5, "DfHouses", "feed: " + e);
        }
    }

    /** every online player of this GameLogic with a body in the world (as DfMapShare.scan) */
    static List players() throws Exception {
        List out = new ArrayList();
        if (jej.gcl == null) return out;
        java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
        f.setAccessible(true);
        Object[] arr = ((List) f.get(jej.gcl)).toArray();
        for (int i = 0; i < arr.length; i++) {
            if (!(arr[i] instanceof guv)) continue;
            SFGUID g = ((guv) arr[i]).getGUID();
            if (g == null) continue;
            kof o = ((guv) arr[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
            if (!(o instanceof jis)) continue;
            beo b = ((jis) o).bQR();
            if (b == null || b.bu() == null || b.bu().getPosition() == null) continue;
            out.add(o);
        }
        return out;
    }

    public static String report() { return "houses: lines sent=" + sent + " errors=" + errors; }
}
