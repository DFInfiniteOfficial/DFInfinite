/*
 * [auction house 2026-10-30, Research/Notes/AUCTION_HOUSE_DESIGN.md] The Auction House (GameLogic, default package, game classes).
 *
 * [market stand 2026-10-31] The auctioneer's body is now the Auction House stand (r_Auction Stand, a trade kiosk with collision,
 * 64bit/Art/market_stall); auction.properties npc=true brings the NPC look back, place=false places nothing. Same vendor either way.
 *
 * One global market. Players use it at an "Auctioneer of <capital>" NPC that this class places next to the bank of each racial
 * capital (vendor template files df_auctioneer_<city>.xml are written into the data folder, the NPC is created through the game's own
 * vendor manager, 20225 lnk -> jwe). Using the NPC (dgy, SFUseObjectFO) opens the client's Auction House window ("[ah] open ...")
 * instead of a shop. Every request is a hidden "!ah ..." chat line (DfChatCommands); the server checks everything and answers with
 * "[ah] ..." machine lines. GM tools: "!ahgm".
 *
 * Money and items:
 *  - list: only an item in the player's BACKPACK (not equipped, not a non-empty container, not quest / GM / bound items). The item is
 *    serialized with the game's own persistence record (lwx, the gf.kB format, ProxyCodec) - durability, enchantments and every other
 *    attribute survive - and removed; the 2 % listing fee is taken from the BANK.
 *  - buy now: gold from the buyer's BANK; the item goes into his backpack (or bank when the backpack is too heavy / full).
 *  - bid: gold from the BANK is held; an outbid bid is refunded to the bank at once (or at the next login).
 *  - seller's gold (minus the 5 % cut), expired / cancelled items and refunds go to the owner's BANK, at once when he is online,
 *    else automatically at his next login.
 *
 * Crash safety (no duplication, no loss): the auction state is an append-only, fsynced journal (<dir>/ledger.log, CRC per line,
 * torn tail cut at start, compacted at start). Every change of a CHARACTER is: (1) journal the intent with the value of an indicator
 * (the count of identical items / the character's total gold) BEFORE anything moves; (2) change the character in memory; (3) ask
 * for the game's own single-character save (7185 hib, as at logout) with a request id; (4) when the save reply (7186 jkm, taken off
 * the message path: the save names this node's city manager ifj as sender, ifj hands the reply to onSaveReply) says it is stored,
 * journal the commit. A character's inventory, paperdoll and bank are ONE
 * storage object (gf), saved in one write, so the change is all or nothing. If the server dies between (1) and (4) the transaction
 * is resolved when that character is next loaded: the indicator tells whether the save with the change reached the database.
 *
 * Config: <dir>/auction.properties (re-read every 10 s; template 64bit/Server/server/auction.properties.template).
 * Logs: <dir>/audit.log (every listing, bid, sale, delivery, cancel, recovery: for GM review) and "[ah]" lines in the GL log.
 */
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.zip.CRC32;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public final class DfAuction {
    private DfAuction() {
    }

    static final String[] DETAILS = {
        "The Auction House: use the Auction House stand (next to the bank in every racial capital) to open the market window.",
        "Buy Now and Auction listings, 24 / 48 / 72 h; gold for buying and bidding comes from your bank; sales, refunds and",
        "unsold items go to your bank (at your next login when you are offline). The window sends these lines itself."};
    static final String[] GM_DETAILS = {
        "!ahgm status | list [First Last] | show <id> | cancel <id> [reason] | deliveries [First Last] | log [n]",
        "!ahgm stand <city> here [turn degrees] (= !ahgm npc ...): moves that city's Auction House stand (or NPC) to where you stand, facing where you look; saved",
        "cancel = the item goes back to the seller's bank, the high bid back to the bidder's bank. Every action is in audit.log.",
        "TEST DATA: !ahgm seed <n> (you list n generated items through the normal path + 7-day seed price history),",
        "!ahgm seedbids <n> (you bid on n seed auctions), !ahgm unseed (cancels every seed listing - items / bids go back - and drops the seed history)."};

    // ------------------------------------------------------------------ configuration
    static final String DIR = System.getProperty("dfhost.auction.dir", "../auction");
    // [market stand 2026-10-31] placeOn = put an auctioneer in every capital (auction.properties place=, default true);
    // npcLook = the old "Auctioneer of <city>" NPC body (npc=true) instead of the Auction House stand (r_Auction Stand, the
    // default: a trade kiosk, 64bit/Art/market_stall). Both are the same game vendor (df_auctioneer_<city>.xml), only the
    // vendor's InteractionResourceFile / NPCTypeName differ, so use, range check and walk-away close work the same.
    static volatile boolean enabled = true, placeOn = true, npcLook = false;
    static String standRes = "r_Auction Stand";
    static boolean relook;
    static double feePct = 2.0, cutPct = 5.0, bidStepPct = 5.0;
    static int[] hours = {24, 48, 72};
    static int maxListings = 20, pageSize = 15, historyDays = 7, rateMs = 700, burst = 10, snipeMinutes = 5, keepDays = 30;
    static long minPrice = 1, maxPrice = 2000000000L;
    static float useRange = 12f;
    static long msPerHour = 3600000L;   // test only: auction.properties secondsPerHour (default 3600)
    /** test only (-Ddfhost.auction.testHooks=true): "!ahgm test skipsave|skipack" - the NEXT change skips its save request / ignores its
     *  save reply, to prove the recovery at login after a hard kill of the stack */
    static final boolean TEST_HOOKS = "true".equalsIgnoreCase(System.getProperty("dfhost.auction.testHooks", "false"));
    static String testNext = "";
    static long fileStamp = -1, nextFileCheck = 0;

    static final class City {
        String key, name, race, npc;
        float x, y, z, rot;
        boolean spawned;

        City(String key, String name, String race, String npc, float x, float y, float z, float rot) {
            this.rot = rot;
            this.key = key;
            this.name = name;
            this.race = race;
            this.npc = npc;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        String npcName() {
            return "Auctioneer of " + name;
        }
    }

    /** next to the static bank (r_bank) nearest each capital's greater bindstone, towards the bindstone (Research/Notes): [2026-10-31
     *  market stand] 7 m from the bank's origin (was 2.5 m: the stand, 5.25 m deep, would have stood in the bank; 7 m leaves a walkway behind it), the counter (model -Z) facing
     *  away from the bank (rot = atan2(-dx, -dz) of the bank -> stand direction) */
    static final List<City> cities = new ArrayList<City>();

    static {
        cities.add(new City("sanguine", "Sanguine", "Human", "r_NPC Human Elder Male", 4495.96f, 245.8f, -2579.47f, -1.373f));
        cities.add(new City("ymirstear", "Ymir's Tear", "Dwarf", "r_NPC Dwarf Elder Male", -524.55f, 346.4f, 7562.00f, -0.036f));
        cities.add(new City("shoal", "Shoal", "Alfar", "r_NPC Alfar Elder Male", -2573.31f, 152.3f, -6514.69f, -0.056f));
        cities.add(new City("redmoon", "Red Moon", "Mahirim", "r_NPC Mahirim Elder Male", -6385.64f, 228.2f, 4837.55f, 3.021f));
        cities.add(new City("charybdis", "Charybdis", "Mirdain", "r_NPC Mirdain Elder Male", -8490.79f, 292.0f, -1553.37f, -2.924f));
        cities.add(new City("flamingskull", "Flaming Skull", "Ork", "r_NPC Ork Elder Male", 5713.65f, 252.2f, 3725.44f, -1.211f));
    }

    // ------------------------------------------------------------------ state
    static final char P = 'P', A = 'A', S = 'S', E = 'E', C = 'C', V = 'V', H = 'H', R = 'R', W = 'W', N = 'N', I = 'I', D = 'D';

    static final class Listing {
        long id, price, start, fee, created, ends, hb, hbid, busy, sold, endAt;
        char st, kind;
        int seller, res, qty, hours, bef, hbr, bids, buyer, sess, seed;
        String sname = "", rname = "", item = "", city = "", hbn = "", bname = "", run = "";
    }

    static final class Bid {
        long id, lid, amt, bef, at;
        char st;
        int m, sess;
        String name = "", run = "";
    }

    static final class Buy {
        long id, lid, amt, at;
        char st, dest;
        int m, bef, sess;
        String name = "", run = "";
    }

    static final class Delivery {
        long id, amt, ref, batch, bef, sum, at;
        char st, kind;
        int m, res, qty, sess;
        String name = "", item = "", rname = "", why = "", ind = "", run = "";
    }

    static final class Sale {
        int res, qty, seed;
        long price, at, lid;
    }

    static final Map<Long, Listing> listings = new LinkedHashMap<Long, Listing>();
    static final Map<Long, Bid> bids = new LinkedHashMap<Long, Bid>();
    static final Map<Long, Buy> buys = new LinkedHashMap<Long, Buy>();
    static final Map<Long, Delivery> deliveries = new LinkedHashMap<Long, Delivery>();
    static final List<Sale> sales = new ArrayList<Sale>();
    static long nextId = 1;
    static final String RUN = Long.toString(System.currentTimeMillis(), 36);

    /** a save request waiting for its reply: kind L listing, B bid, P purchase, D delivery batch */
    static final class Txn {
        char kind;
        long id;
        int m, tries;
        long sentAt;
        /** [security 2026-11-01, SEC-02] the character's online session (DfAuction.session) when the save was first requested */
        int sess = -1;
    }

    static final Map<Integer, Txn> txns = new HashMap<Integer, Txn>();
    static final List<Object[]> acks = new ArrayList<Object[]>();   // {Integer bu, String error} from HostBridge.ackTap (any thread)
    static int nextBu = 1;

    // per character: online session counter, when first seen in this session, inspected, last city, rate limit
    static final Map<Integer, Integer> session = new HashMap<Integer, Integer>();
    static final Map<Integer, Long> seenAt = new HashMap<Integer, Long>();
    static final Set<Integer> inspected = new HashSet<Integer>();
    static final Set<Integer> online = new HashSet<Integer>();
    static final Map<Integer, String> cityOf = new HashMap<Integer, String>();
    static final Map<Integer, long[]> rate = new HashMap<Integer, long[]>();
    static final Map<Integer, Long> fullWarned = new HashMap<Integer, Long>();
    static boolean registered, loaded, broken;
    static long nextScan = 0, firstTick = 0, npcAt = 0;
    static int listed, sold, bidsPlaced, delivered, refused, recovered;

    // ------------------------------------------------------------------ registration (dfhost.ChatCommandRelay)

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        try {
            DfPortalNet.register();   // [portal network 2026-11-01] "!pnet" / "!portalgm" (Research/Notes/PORTAL_NETWORK_DESIGN.md)
        } catch (Throwable t) {
            log("portal network not registered: " + t);
        }
        DfChatCommands.register("ah", "[open | list | hist | check | sell | buy | bid | cancel | mine]", "the Auction House (the market window sends these)",
                DETAILS, DfChatCommands.PLAYER, new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        command(c);
                    }
                });
        DfChatCommands.register("ahgm", "status | list [name] | show <id> | cancel <id> [reason] | deliveries [name] | log [n] | stand <city> here",
                "Auction House staff tools: listings, cancel / return, deliveries, audit log, auctioneer placement", GM_DETAILS, DfChatCommands.GM,
                new DfChatCommands.Handler() {
                    public void run(DfChatCommands.Ctx c) throws Exception {
                        gm(c);
                    }
                });
        try {
            dfhost.HostBridge.ackTap = new dfhost.HostBridge.MessageTap() {
                public boolean offer(Object o) {
                    return tapAck(o);
                }
            };
        } catch (Throwable t) {
            log("save-reply tap unavailable: " + t);
        }
    }

    /**
     * any thread (HostBridge.ackTap, ifj): a reply to OUR single-character saves (sent with the city manager bvd.cXs as sender).
     * [security 2026-11-01, SEC-02] Only a reply from a SERVER node counts as proof of a save: a 7186 whose sender is a client node
     * (0 / 1024..) is dropped here (consumed, logged) - the ingress filter and the node router refuse client jkm already; this is the
     * receiver's own check. The reply is then bound to the outstanding request (onAck: request id, character session).
     */
    static int forgedAcks = 0;

    static boolean tapAck(Object o) {
        if (!(o instanceof jkm)) return false;
        SFGUID to = ((jkm) o).alC();
        if (to == null || bvd.cXs == null || !to.equals(bvd.cXs)) return false;
        SFGUID from = ((jkm) o).cC();
        if (from == null || dfhost.ClientTrust.isClientNode(from.getNodeID())) {
            int n = ++forgedAcks;
            if (n <= 20 || n % 100 == 0) log("REFUSED a save reply from " + from + " (not a server node; request " + ((jkm) o).bu + ", #" + n + ")");
            return true;   // consumed: never queued, never committed
        }
        synchronized (acks) {
            acks.add(new Object[]{Integer.valueOf(((jkm) o).bu), ((jkm) o).ml});
        }
        return true;
    }

    /** ifj (SFCityManagerServer) receiveMessage case 7186: a reply to our save (the save requests carry its guid as the sender) */
    public static void onSaveReply(Object o) {
        if (!tapAck(o)) log("unexpected save reply at the city manager: " + o);
    }

    // ------------------------------------------------------------------ tick (GameLogic game thread)

    public static void tick() {
        DfPortalNet.tick();   // [portal network 2026-11-01] chambers, channels (own try/catch; runs even when the auction is broken)
        if (broken) return;
        try {
            tick0();
        } catch (Throwable t) {
            log("tick: " + t);
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            log(sw.toString());
        }
    }

    static void tick0() {
        long now = System.currentTimeMillis();
        if (firstTick == 0) firstTick = now;
        if (now >= nextFileCheck) {
            nextFileCheck = now + 10000;
            readConfig();
        }
        if (!loaded) {
            loaded = true;
            try {
                load();
            } catch (Throwable t) {
                broken = true;
                log("AUCTION HOUSE DISABLED: the journal could not be read: " + t);
                return;
            }
        }
        Object[][] got;
        synchronized (acks) {
            got = acks.isEmpty() ? null : acks.toArray(new Object[acks.size()][]);
            acks.clear();
        }
        if (got != null) for (Object[] a : got) onAck(((Integer) a[0]).intValue(), (String) a[1]);
        if (!jobs.isEmpty()) seedTick();
        if (relook) {
            relook = false;
            boolean any = false;
            for (City c : cities) any |= c.spawned;
            if (any) {
                for (City c : cities) {
                    despawn(c);
                    c.spawned = false;
                }
                npcAt = 0;
            }
        }
        if (placeOn && now - firstTick > 20000 && now >= npcAt) {
            npcAt = now + 30000;
            spawnNpcs();
        }
        if (now < nextScan) return;
        nextScan = now + 1000;
        Map<Integer, beo> on = bodies();
        for (Iterator<Integer> it = online.iterator(); it.hasNext();) {
            Integer m = it.next();
            if (!on.containsKey(m)) {
                it.remove();
                inspected.remove(m);
                seenAt.remove(m);
            }
        }
        for (Map.Entry<Integer, beo> e : on.entrySet()) {
            int m = e.getKey().intValue();
            if (online.add(Integer.valueOf(m))) {
                Integer s = session.get(m);
                session.put(m, Integer.valueOf(s == null ? 1 : s.intValue() + 1));
                seenAt.put(m, Long.valueOf(now));
            }
            beo body = e.getValue();
            if (!inspected.contains(m)) {
                Long at = seenAt.get(m);
                if (at == null || now - at.longValue() < 2000 || bank(body) == null) continue;
                inspected.add(Integer.valueOf(m));
                inspect(m, body);
            }
            deliver(m, body, now);
        }
        walkAway(on);
        retrySaves(now, on);
        expire(now);
    }

    // ------------------------------------------------------------------ config

    static File dir() {
        return new File(DIR);
    }

    static void readConfig() {
        File f = new File(dir(), "auction.properties");
        long st = f.exists() ? f.lastModified() : 0;
        if (st == fileStamp) return;
        fileStamp = st;
        Properties p = new Properties();
        if (st != 0) {
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    p.load(in);
                } finally {
                    in.close();
                }
            } catch (IOException e) {
                log("config " + f + ": " + e);
            }
        }
        enabled = !"false".equalsIgnoreCase(p.getProperty("enabled", "true").trim());
        placeOn = !"false".equalsIgnoreCase(p.getProperty("place", "true").trim());
        boolean look = "true".equalsIgnoreCase(p.getProperty("npc", "false").trim());
        String sr = p.getProperty("standResource", "r_Auction Stand").trim();
        if (look != npcLook || !sr.equals(standRes)) relook = true;   // look changed: replace every placed auctioneer (tick0)
        npcLook = look;
        standRes = sr;
        feePct = dbl(p, "listingFeePercent", 2.0, 0, 50);
        cutPct = dbl(p, "salesCutPercent", 5.0, 0, 50);
        bidStepPct = dbl(p, "minBidRaisePercent", 5.0, 0, 100);
        maxListings = (int) lng(p, "maxListingsPerCharacter", 20, 1, 500);
        pageSize = (int) lng(p, "pageSize", 15, 5, 40);
        historyDays = (int) lng(p, "historyDays", 7, 1, 30);
        rateMs = (int) lng(p, "minRequestGapMs", 700, 0, 10000);
        burst = (int) lng(p, "requestBurst", 10, 1, 100);
        snipeMinutes = (int) lng(p, "antiSnipeMinutes", 5, 0, 60);
        minPrice = lng(p, "minPrice", 1, 1, 1000000);
        maxPrice = lng(p, "maxPrice", 2000000000L, 1, 2000000000L);
        useRange = (float) dbl(p, "useRangeMeters", 12, 3, 200);
        msPerHour = 1000L * lng(p, "secondsPerHour", 3600, 1, 3600);
        String hs = p.getProperty("durationsHours", "24,48,72");
        try {
            String[] w = hs.split(",");
            int[] h = new int[w.length];
            for (int i = 0; i < w.length; i++) h[i] = Math.max(1, Math.min(24 * 30, Integer.parseInt(w[i].trim())));
            if (h.length > 0) hours = h;
        } catch (Throwable t) {
            log("config durationsHours '" + hs + "': " + t);
        }
        for (City c : cities) {
            String k = "city." + c.key + ".";
            c.x = (float) dbl(p, k + "x", c.x, -1e6, 1e6);
            c.y = (float) dbl(p, k + "y", c.y, -1e6, 1e6);
            c.z = (float) dbl(p, k + "z", c.z, -1e6, 1e6);
            c.rot = (float) dbl(p, k + "rot", c.rot, -10, 10);
            c.npc = p.getProperty(k + "npc", c.npc).trim();
        }
        log("config: enabled=" + enabled + " fee=" + feePct + "% cut=" + cutPct + "% durations=" + hs + " maxListings=" + maxListings + " place=" + placeOn
                + " look=" + (npcLook ? "npc" : "stand " + standRes)
                + (st == 0 ? " (no " + f + ": defaults)" : ""));
    }

    static double dbl(Properties p, String k, double def, double lo, double hi) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Math.max(lo, Math.min(hi, Double.parseDouble(v.trim())));
        } catch (Throwable t) {
            return def;
        }
    }

    static long lng(Properties p, String k, long def, long lo, long hi) {
        try {
            String v = p.getProperty(k);
            return v == null ? def : Math.max(lo, Math.min(hi, Long.parseLong(v.trim())));
        } catch (Throwable t) {
            return def;
        }
    }

    /** "!ahgm npc <city> here": the city's position goes into auction.properties (kept, the rest of the file untouched) */
    static void saveCityPosition(City c) throws IOException {
        File f = new File(dir(), "auction.properties");
        List<String> lines = new ArrayList<String>();
        if (f.exists()) {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                String l;
                while ((l = r.readLine()) != null) lines.add(l);
            } finally {
                r.close();
            }
        }
        String k = "city." + c.key + ".";
        String[] keys = {"x", "y", "z", "rot"};
        float[] vals = {c.x, c.y, c.z, c.rot};
        for (int i = 0; i < keys.length; i++) {
            String line = k + keys[i] + "=" + String.format(Locale.ROOT, "%.2f", vals[i]);
            boolean done = false;
            for (int j = 0; j < lines.size(); j++) {
                if (lines.get(j).trim().startsWith(k + keys[i] + "=")) {
                    lines.set(j, line);
                    done = true;
                }
            }
            if (!done) lines.add(line);
        }
        File tmp = new File(dir(), "auction.properties.tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            Writer w = new OutputStreamWriter(out, "UTF-8");
            for (String l : lines) w.write(l + "\n");
            w.flush();
            dfhost.dbgate.AtomicFiles.sync(out);
        } finally {
            out.close();
        }
        dfhost.dbgate.AtomicFiles.replace(tmp, f);
        fileStamp = f.lastModified();
    }

    // ------------------------------------------------------------------ the journal

    static RandomAccessFile journal;

    static File ledgerFile() {
        return new File(dir(), "ledger.log");
    }

    static void load() throws IOException {
        File d = dir();
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("cannot create " + d.getAbsolutePath());
        File f = ledgerFile();
        dfhost.dbgate.AtomicFiles.recover(f);
        int n = 0;
        long good = 0;
        if (f.exists()) {
            RandomAccessFile r = new RandomAccessFile(f, "r");
            try {
                long len = r.length();
                byte[] all = new byte[(int) len];
                r.readFully(all);
                int off = 0;
                while (off < all.length) {
                    int nl = off;
                    while (nl < all.length && all[nl] != '\n') nl++;
                    if (nl >= all.length) break;   // no newline: torn tail
                    String line = new String(all, off, nl - off, "UTF-8");
                    if (!apply(line)) {
                        log("journal: bad record at byte " + off + " - the rest (" + (all.length - off) + " bytes) is cut off");
                        break;
                    }
                    n++;
                    off = nl + 1;
                    good = off;
                }
                if (good < len) {
                    byte[] cut = new byte[(int) (len - good)];
                    System.arraycopy(all, (int) good, cut, 0, cut.length);
                    FileOutputStream o = new FileOutputStream(new File(d, "ledger.log.torn-" + System.currentTimeMillis()));
                    try {
                        o.write(cut);
                    } finally {
                        o.close();
                    }
                }
            } finally {
                r.close();
            }
        }
        for (Long id : listings.keySet()) nextId = Math.max(nextId, id.longValue() + 1);
        for (Long id : bids.keySet()) nextId = Math.max(nextId, id.longValue() + 1);
        for (Long id : buys.keySet()) nextId = Math.max(nextId, id.longValue() + 1);
        for (Long id : deliveries.keySet()) nextId = Math.max(nextId, id.longValue() + 1);
        for (Delivery x : deliveries.values()) nextId = Math.max(nextId, x.batch + 1);
        compact();
        journal = new RandomAccessFile(f, "rw");
        journal.seek(journal.length());
        log("journal: " + n + " records, " + listings.size() + " listings (" + count(A) + " active, " + count(P) + " pending), " + pendingDeliveries()
                + " deliveries waiting, " + sales.size() + " sales in the history; run " + RUN);
        audit("START journal " + n + " records, listings " + listings.size() + ", active " + count(A) + ", pending " + count(P));
    }

    static int count(char st) {
        int n = 0;
        for (Listing l : listings.values()) if (l.st == st) n++;
        return n;
    }

    static int pendingDeliveries() {
        int n = 0;
        for (Delivery x : deliveries.values()) if (x.st != D) n++;
        return n;
    }

    /** rewrite the journal with the live state (drops finished records older than keepDays) - start only */
    static void compact() throws IOException {
        long old = System.currentTimeMillis() - keepDays * 86400000L;
        List<String> out = new ArrayList<String>();
        for (Iterator<Listing> it = listings.values().iterator(); it.hasNext();) {
            Listing l = it.next();
            if ((l.st == S || l.st == E || l.st == C || l.st == V) && l.endAt > 0 && l.endAt < old) it.remove();
            else out.add(rec(l));
        }
        for (Iterator<Bid> it = bids.values().iterator(); it.hasNext();) {
            Bid b = it.next();
            if (b.st != P && b.st != H && b.at < old) it.remove();
            else out.add(rec(b));
        }
        for (Iterator<Buy> it = buys.values().iterator(); it.hasNext();) {
            Buy b = it.next();
            if (b.st != P && b.at < old) it.remove();
            else out.add(rec(b));
        }
        for (Iterator<Delivery> it = deliveries.values().iterator(); it.hasNext();) {
            Delivery x = it.next();
            if (x.st == D && x.at < old) it.remove();
            else out.add(rec(x));
        }
        for (Iterator<Sale> it = sales.iterator(); it.hasNext();) {
            Sale s = it.next();
            if (s.at < old) it.remove();
            else out.add(rec(s));
        }
        out.add("N\tnext=" + nextId);
        File f = ledgerFile(), tmp = new File(dir(), "ledger.log.tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        try {
            StringBuilder b = new StringBuilder();
            for (String s : out) b.append(seal(s));
            o.write(b.toString().getBytes("UTF-8"));
            dfhost.dbgate.AtomicFiles.sync(o);
        } finally {
            o.close();
        }
        if (f.exists()) {
            File prev = new File(dir(), "ledger.log.prev");
            if (prev.exists()) prev.delete();
            copy(f, prev);
        }
        dfhost.dbgate.AtomicFiles.replace(tmp, f);
    }

    static void copy(File a, File b) throws IOException {
        FileInputStream in = new FileInputStream(a);
        FileOutputStream o = new FileOutputStream(b);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        } finally {
            in.close();
            o.close();
        }
    }

    static String seal(String payload) {
        CRC32 c = new CRC32();
        try {
            c.update(payload.getBytes("UTF-8"));
        } catch (Exception e) {
            c.update(payload.getBytes());
        }
        return payload + "\t#" + Long.toHexString(c.getValue()) + "\n";
    }

    /** journal these records, durable on disk, BEFORE the caller changes anything (throws: nothing may move) */
    static void write(String... recs) throws IOException {
        StringBuilder b = new StringBuilder();
        for (String s : recs) b.append(seal(s));
        byte[] bytes = b.toString().getBytes("UTF-8");
        long at = journal.length();
        try {
            journal.seek(at);
            journal.write(bytes);
            journal.getFD().sync();
        } catch (IOException e) {
            try {
                journal.setLength(at);
            } catch (IOException e2) {
                broken = true;
                log("journal cut-back failed - AUCTION HOUSE STOPPED: " + e2);
            }
            throw e;
        }
        for (String s : recs) apply(s);
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\') b.append("\\\\");
            else if (ch == '\t') b.append("\\t");
            else if (ch == '\n') b.append("\\n");
            else if (ch == '\r') b.append("\\r");
            else b.append(ch);
        }
        return b.toString();
    }

    static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else b.append(ch);
        }
        return b.toString();
    }

    static final class Rec {
        final StringBuilder b;

        Rec(String type) {
            b = new StringBuilder(type);
        }

        Rec p(String k, Object v) {
            b.append('\t').append(k).append('=').append(esc(String.valueOf(v)));
            return this;
        }

        public String toString() {
            return b.toString();
        }
    }

    static String rec(Listing l) {
        return new Rec("L").p("id", l.id).p("st", l.st).p("kind", l.kind).p("seller", l.seller).p("sname", l.sname).p("res", l.res).p("rname", l.rname)
                .p("qty", l.qty).p("price", l.price).p("start", l.start).p("fee", l.fee).p("created", l.created).p("ends", l.ends).p("hours", l.hours)
                .p("city", l.city).p("hb", l.hb).p("hbid", l.hbid).p("hbr", l.hbr).p("hbn", l.hbn).p("bids", l.bids).p("busy", l.busy)
                .p("bef", l.bef).p("sold", l.sold).p("buyer", l.buyer).p("bname", l.bname).p("endAt", l.endAt).p("run", l.run).p("sess", l.sess)
                .p("seed", l.seed).p("item", l.item).toString();
    }

    static String rec(Bid b) {
        return new Rec("B").p("id", b.id).p("st", b.st).p("lid", b.lid).p("m", b.m).p("name", b.name).p("amt", b.amt).p("bef", b.bef).p("at", b.at)
                .p("run", b.run).p("sess", b.sess).toString();
    }

    static String rec(Buy b) {
        return new Rec("P").p("id", b.id).p("st", b.st).p("lid", b.lid).p("m", b.m).p("name", b.name).p("amt", b.amt).p("dest", b.dest).p("bef", b.bef)
                .p("at", b.at).p("run", b.run).p("sess", b.sess).toString();
    }

    static String rec(Delivery x) {
        return new Rec("D").p("id", x.id).p("st", x.st).p("m", x.m).p("name", x.name).p("kind", x.kind).p("amt", x.amt).p("res", x.res).p("qty", x.qty)
                .p("rname", x.rname).p("why", x.why).p("ref", x.ref).p("batch", x.batch).p("ind", x.ind).p("bef", x.bef).p("sum", x.sum).p("at", x.at)
                .p("run", x.run).p("sess", x.sess).p("item", x.item).toString();
    }

    static String rec(Sale s) {
        return new Rec("S").p("res", s.res).p("qty", s.qty).p("price", s.price).p("at", s.at).p("lid", s.lid).p("seed", s.seed).toString();
    }

    /** one journal line (with its CRC) or a payload produced here; false = damaged */
    static boolean apply(String line) {
        String payload = line;
        int h = line.lastIndexOf("\t#");
        if (h > 0 && line.indexOf('\t', h + 1) < 0) {
            payload = line.substring(0, h);
            CRC32 c = new CRC32();
            try {
                c.update(payload.getBytes("UTF-8"));
            } catch (Exception e) {
                return false;
            }
            if (!Long.toHexString(c.getValue()).equals(line.substring(h + 2).trim())) return false;
        }
        String[] f = payload.split("\t");
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 1; i < f.length; i++) {
            int e = f[i].indexOf('=');
            if (e > 0) m.put(f[i].substring(0, e), unesc(f[i].substring(e + 1)));
        }
        try {
            String t = f[0];
            if (t.equals("L")) {
                Listing l = new Listing();
                l.id = gl(m, "id");
                l.st = gc(m, "st");
                l.kind = gc(m, "kind");
                l.seller = gi(m, "seller");
                l.sname = gs(m, "sname");
                l.res = gi(m, "res");
                l.rname = gs(m, "rname");
                l.qty = gi(m, "qty");
                l.price = gl(m, "price");
                l.start = gl(m, "start");
                l.fee = gl(m, "fee");
                l.created = gl(m, "created");
                l.ends = gl(m, "ends");
                l.hours = gi(m, "hours");
                l.city = gs(m, "city");
                l.hb = gl(m, "hb");
                l.hbid = gl(m, "hbid");
                l.hbr = gi(m, "hbr");
                l.hbn = gs(m, "hbn");
                l.bids = gi(m, "bids");
                l.busy = gl(m, "busy");
                l.bef = gi(m, "bef");
                l.sold = gl(m, "sold");
                l.buyer = gi(m, "buyer");
                l.bname = gs(m, "bname");
                l.endAt = gl(m, "endAt");
                l.run = gs(m, "run");
                l.sess = gi(m, "sess");
                l.item = gs(m, "item");
                l.seed = gi(m, "seed");
                listings.put(Long.valueOf(l.id), l);
            } else if (t.equals("B")) {
                Bid b = new Bid();
                b.id = gl(m, "id");
                b.st = gc(m, "st");
                b.lid = gl(m, "lid");
                b.m = gi(m, "m");
                b.name = gs(m, "name");
                b.amt = gl(m, "amt");
                b.bef = gl(m, "bef");
                b.at = gl(m, "at");
                b.run = gs(m, "run");
                b.sess = gi(m, "sess");
                bids.put(Long.valueOf(b.id), b);
            } else if (t.equals("P")) {
                Buy b = new Buy();
                b.id = gl(m, "id");
                b.st = gc(m, "st");
                b.lid = gl(m, "lid");
                b.m = gi(m, "m");
                b.name = gs(m, "name");
                b.amt = gl(m, "amt");
                b.dest = gc(m, "dest");
                b.bef = gi(m, "bef");
                b.at = gl(m, "at");
                b.run = gs(m, "run");
                b.sess = gi(m, "sess");
                buys.put(Long.valueOf(b.id), b);
            } else if (t.equals("D")) {
                Delivery x = new Delivery();
                x.id = gl(m, "id");
                x.st = gc(m, "st");
                x.m = gi(m, "m");
                x.name = gs(m, "name");
                x.kind = gc(m, "kind");
                x.amt = gl(m, "amt");
                x.res = gi(m, "res");
                x.qty = gi(m, "qty");
                x.rname = gs(m, "rname");
                x.why = gs(m, "why");
                x.ref = gl(m, "ref");
                x.batch = gl(m, "batch");
                x.ind = gs(m, "ind");
                x.bef = gl(m, "bef");
                x.sum = gl(m, "sum");
                x.at = gl(m, "at");
                x.run = gs(m, "run");
                x.sess = gi(m, "sess");
                x.item = gs(m, "item");
                deliveries.put(Long.valueOf(x.id), x);
            } else if (t.equals("S")) {
                Sale s = new Sale();
                s.res = gi(m, "res");
                s.qty = gi(m, "qty");
                s.price = gl(m, "price");
                s.at = gl(m, "at");
                s.lid = gl(m, "lid");
                s.seed = gi(m, "seed");
                sales.add(s);
            } else if (t.equals("Z")) {   // [seed] "!ahgm unseed": the seed price history goes
                for (Iterator<Sale> it = sales.iterator(); it.hasNext();) if (it.next().seed == 1) it.remove();
            } else if (t.equals("N")) {
                nextId = Math.max(nextId, gl(m, "next"));
            } else return false;
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static String gs(Map<String, String> m, String k) {
        String v = m.get(k);
        return v == null ? "" : v;
    }

    static long gl(Map<String, String> m, String k) {
        String v = m.get(k);
        return v == null || v.length() == 0 ? 0 : Long.parseLong(v);
    }

    static int gi(Map<String, String> m, String k) {
        return (int) gl(m, k);
    }

    static char gc(Map<String, String> m, String k) {
        String v = m.get(k);
        return v == null || v.length() == 0 ? '?' : v.charAt(0);
    }

    // ------------------------------------------------------------------ audit log (GM review)

    static final SimpleDateFormat TS = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    static void audit(String s) {
        String line = TS.format(new Date()) + " " + s;
        try {
            FileOutputStream o = new FileOutputStream(new File(dir(), "audit.log"), true);
            try {
                o.write((line + "\n").getBytes("UTF-8"));
            } finally {
                o.close();
            }
        } catch (IOException e) {
            log("audit.log: " + e);
        }
        log("AUDIT " + s);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[ah] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfAuction", s);
        }
    }

    // ------------------------------------------------------------------ game access helpers

    static int gold() {
        return lft.las;
    }

    static gxu pack(beo body) {
        try {
            return (gxu) ((fba) body.eR()).rK();
        } catch (Throwable t) {
            return null;
        }
    }

    static hty bankObj(beo body) {
        try {
            arw s = body.yg();
            return s instanceof hnd ? ((hnd) s).bsI() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static gxu bank(beo body) {
        try {
            hty b = bankObj(body);
            return b == null || b.eR() == null ? null : (gxu) b.eR().rK();
        } catch (Throwable t) {
            return null;
        }
    }

    static long bankGold(beo body) {
        gxu b = bank(body);
        return b == null ? 0 : b.ccY().sN(gold());
    }

    static long totalGold(beo body) {
        gxu p = pack(body);
        return bankGold(body) + (p == null ? 0 : p.ccY().sN(gold()));
    }

    /** identical items (type and quantity) anywhere on the character: backpack, paperdoll and bank (one storage object, gf) */
    static int countLoose(beo body, int res, int qty) {
        int n = 0;
        gxu[] invs = {pack(body), bank(body)};
        for (gxu inv : invs) {
            if (inv == null) continue;
            for (Object o : inv.ccW().aoX().values()) {
                Object x = ((aji) o).xA();
                if (x instanceof buk && ((buk) x).br() == res && ((buk) x).eo() == qty) n++;
            }
        }
        return n;
    }

    static int bankEntries(beo body) {
        gxu b = bank(body);
        return b == null ? 99999 : b.ccW().aoX().size();
    }

    static Map<Integer, beo> bodies() {
        Map<Integer, beo> r = new HashMap<Integer, beo>();
        for (beo b : DfSkillExt.onlineBodies()) {
            try {
                r.put(Integer.valueOf(b.getGUID().getObjectSpaceGUID()), b);
            } catch (Throwable t) {
                // half built
            }
        }
        return r;
    }

    static beo bodyOf(int m) {
        return bodies().get(Integer.valueOf(m));
    }

    static String who(beo body) {
        return DfSkillExt.who(body);
    }

    static jis pso(beo body) {
        try {
            return body.Kw();
        } catch (Throwable t) {
            return null;
        }
    }

    static SFVector3 pos(beo body) {
        return DfInteractGuard.pos(body);
    }

    static String name(int res) {
        String n = hsj.bvJ().getName(res);
        if (n == null) return "#" + res;
        return n.startsWith("r_") ? n.substring(2) : n;
    }

    /** what may be sold: under r_Items, not gold, not bound (lft.Km: quest items, starting / natural weapons, trade-route
     *  goods, clan shards...), not a quest item, not a GM / developer item */
    static String unsellable(int res) {
        try {
            dux t = hsj.bvJ();
            if (res <= 0 || !t.isDescendant(res, lft.lau)) return "That is not an item that can be traded.";
            if (res == lft.las) return "Gold cannot be listed.";
            if (lft.laD > 0 && (res == lft.laD || t.isDescendant(res, lft.laD))) return "Quest items cannot be sold.";
            if (DfInventoryRules.isDevItem(res) || (lft.laK > 0 && t.isDescendant(res, lft.laK)) || (lft.laO > 0 && t.isDescendant(res, lft.laO)))
                return "GM and developer items cannot be sold.";
            if (lft.Km(res)) return "That item is bound to you and cannot be sold.";
        } catch (Throwable e) {
            return "That item cannot be checked right now.";
        }
        return null;
    }

    static ProxyCodecHolder codec;

    static final class ProxyCodecHolder {
        final dfhost.proxy.ProxyCodec c;

        ProxyCodecHolder() throws Exception {
            c = new dfhost.proxy.ProxyCodec(dfhost.proxy.ProxyTable.loadDefault());
        }
    }

    static dfhost.proxy.ProxyCodec codec() throws Exception {
        if (codec == null) codec = new ProxyCodecHolder();
        return codec.c;
    }

    /** the game's own persistence record of one inventory item (gjv's per-item lwx: type, quantity, persistent id, attributes) */
    static String serialize(buk b) throws Exception {
        lwx x = new lwx();
        x.Mb = b.getGUID();
        x.cRt = b.WS();
        x.ka = b.WQ();
        x.jW = b.eo();
        x.lzY = b.getResourceName();
        x.cRu = true;
        if (b.zu()) x.jZ = new dsy[0];
        else {
            kof o = jej.gcl.br(b.getGUID());
            x.jZ = o == null ? new dsy[0] : gjv.w(o);
        }
        return javax.xml.bind.DatatypeConverter.printBase64Binary(codec().encodeNested(x));
    }

    static lwx deserialize(String b64) throws Exception {
        Object o = codec().decodeNested(javax.xml.bind.DatatypeConverter.parseBase64Binary(b64));
        if (!(o instanceof lwx)) throw new IllegalStateException("not an item record: " + o);
        return (lwx) o;
    }

    static lwx goldRecord(long amount) {
        lwx x = new lwx();
        x.lzY = hsj.bvJ().getName(gold());
        x.jW = (int) amount;
        x.jZ = new dsy[0];
        x.cRu = true;
        return x;
    }

    static hdl factory;

    static hdl factory() {
        if (factory == null) factory = new hdl(true);
        return factory;
    }

    /** create the item of a persistence record live in an inventory (gjv's load path, then the live gxu.x add); returns it */
    static buk materialize(lwx x, gxu inv) throws Exception {
        guv md = (guv) inv.getMessageDelegator();
        buk b = new buk();
        b.jq(x.cRt);
        b.aa(x.jW);
        b.S(hsj.bvJ().getType(x.lzY));
        b.dG(true);
        b.jo(0);   // a fresh persistent id in the new inventory (gxu.z)
        b.setGUID(md.DT());
        cex def = (cex) hsj.bvJ().pi(b.br());
        if (def == null) throw new IllegalStateException("unknown item type " + x.lzY);
        b.a(def.zr());
        gcu obj = factory().E(b.br(), true);
        if (obj == null) throw new IllegalStateException("cannot create " + x.lzY);
        obj.setGUID(b.getGUID());
        if (!lft.Kg(def.getType()) && x.jZ != null && x.jZ.length > 0) {
            Map map = obj.aup().getAttributeMap();
            for (dsy a : x.jZ) {
                dsy have = (dsy) map.get(Integer.valueOf(a.getType()));
                if (have == null) {
                    a.a(null);
                    obj.aup().d(a);
                } else have.setValue(a.getValue());
            }
        }
        if (b.eo() > 1) {
            obj.aa(b.eo());
            obj.bbh();
        }
        md.a(obj);
        if (!inv.x(b)) throw new IllegalStateException("the inventory refused " + x.lzY);
        return b;
    }

    /** the game's single-character save (7185 hib, as the logout save); its reply (7186, same request id) comes back to bvd.cXs */
    static void save(beo body, char kind, long id, Txn old) {
        int m = body.getGUID().getObjectSpaceGUID();
        if (old == null && testNext.equals("skipsave")) {
            testNext = "";
            log("TEST: no save request for " + kind + id + " (as if the server died before saving)");
            return;
        }
        int bu = nextBu++;
        if (old == null && testNext.equals("skipack")) {
            testNext = "";
            bu = -1000000 - bu;   // the reply carries an id nobody waits for: as if the server died after the save
            log("TEST: the save reply for " + kind + id + " will be ignored");
        }
        Txn t = old != null ? old : new Txn();
        t.kind = kind;
        t.id = id;
        t.m = m;
        if (t.sess < 0) { Integer cur = session.get(m); t.sess = cur == null ? -1 : cur.intValue(); }   // [security 2026-11-01] bound to this session
        t.sentAt = System.currentTimeMillis();
        t.tries++;
        if (bu > 0) txns.put(Integer.valueOf(bu), t);
        try {
            exv md = body.getMessageDelegator();
            SFGUID from = bvd.cXs;   // the city manager (ifj) of this node: a live local object; ifj hands 7186 to onSaveReply
            hib h = (hib) md.a(7185, from, bvd.cEh);
            h.M = m;
            h.ibR = true;
            h.ibS = false;
            h.j(bu);
            md.d(h);
        } catch (Throwable e) {
            log("save request for M=" + m + " failed: " + e + " (resolved at the next login)");
        }
    }

    static void retrySaves(long now, Map<Integer, beo> on) {
        if (txns.isEmpty()) return;
        List<Integer> again = new ArrayList<Integer>();
        for (Map.Entry<Integer, Txn> e : txns.entrySet()) if (now - e.getValue().sentAt > 15000) again.add(e.getKey());
        for (Integer bu : again) {
            Txn t = txns.remove(bu);
            beo body = on.get(Integer.valueOf(t.m));
            if (body == null || t.tries >= 6) {
                log("no save reply for " + t.kind + t.id + " (M=" + t.m + ", " + t.tries + " tries): resolved when the character is next loaded");
                continue;
            }
            log("no save reply for " + t.kind + t.id + " yet - asking again");
            save(body, t.kind, t.id, t);
        }
    }

    static void onAck(int bu, String error) {
        Txn t = txns.remove(Integer.valueOf(bu));
        if (t == null) {
            boolean bank = false;
            try { bank = DfBank.onAck(bu, error); } catch (Throwable e) { }   // [bank tabs] the reply to a bank tab purchase save
            if (!bank) { try { DfTradeSave.onAck(bu, error); } catch (Throwable e) { } }   // [security 2026-11-01, SEC-04] trade / loot saves
            return;
        }
        Integer cur = session.get(t.m);
        if (t.sess >= 0 && (cur == null || cur.intValue() != t.sess)) {
            // [security 2026-11-01, SEC-02] the reply belongs to an earlier session of the character: not the proof for this one; the
            // pending change keeps its earlier-session stamp and the login check (inspect -> earlier()) resolves it from the inventory
            log("save reply for " + t.kind + t.id + " (M=" + t.m + ") arrived in a later session - not committed, left to the login check");
            return;
        }
        if (error != null) {
            log("save of M=" + t.m + " for " + t.kind + t.id + " failed: " + error + " - trying again shortly");
            t.sentAt = 0;   // retrySaves sends it again on its next pass
            txns.put(Integer.valueOf(-bu), t);
            return;
        }
        try {
            if (t.kind == 'L') commitListing(t.id, "saved");
            else if (t.kind == 'B') commitBid(t.id, "saved");
            else if (t.kind == 'P') commitBuy(t.id, "saved");
            else if (t.kind == 'D') commitBatch(t.id, "saved");
        } catch (IOException e) {
            log("journal write failed while committing " + t.kind + t.id + ": " + e + " (resolved at the next login)");
        }
    }

    // ------------------------------------------------------------------ commits / voids

    static void commitListing(long id, String how) throws IOException {
        Listing l = listings.get(Long.valueOf(id));
        if (l == null || l.st != P) return;
        Listing n = copy(l);
        n.st = A;
        long dur = n.ends - n.created;
        n.created = System.currentTimeMillis();
        n.ends = n.created + dur;
        if (n.seed == 1) n.ends = n.created + (long) (dur * (0.15 + RND.nextDouble() * 0.85));   // [seed] varied time left
        write(rec(n));
        listed++;
        audit("LISTED #" + id + " " + n.sname + " (M=" + n.seller + ") " + n.qty + "x " + n.rname + " " + (n.kind == 'B' ? "buy now " + n.price
                : "auction start " + n.start + (n.price > 0 ? " buyout " + n.price : "")) + " " + n.hours + "h fee " + n.fee + " at " + n.city + " (" + how + ")");
        tell(n.seller, "Listed: " + n.qty + "x " + n.rname + " for " + n.hours + " h (fee " + n.fee + " gold).");
        poke(n.seller);
    }

    static void voidListing(long id, String why) throws IOException {
        Listing l = listings.get(Long.valueOf(id));
        if (l == null || l.st != P) return;
        Listing n = copy(l);
        n.st = V;
        n.endAt = System.currentTimeMillis();
        write(rec(n));
        audit("LIST-VOID #" + id + " " + n.sname + " " + n.qty + "x " + n.rname + ": " + why);
    }

    static void commitBid(long id, String how) throws IOException {
        Bid b = bids.get(Long.valueOf(id));
        if (b == null || b.st != P) return;
        Listing l = listings.get(Long.valueOf(b.lid));
        List<String> recs = new ArrayList<String>();
        Bid nb = copy(b);
        nb.st = H;
        recs.add(rec(nb));
        Bid prev = l == null || l.hbid == 0 ? null : bids.get(Long.valueOf(l.hbid));
        if (prev != null && prev.st == H) {
            Bid np = copy(prev);
            np.st = R;
            recs.add(rec(np));
            recs.add(rec(goldDelivery(prev.m, prev.name, prev.amt, "outbid on " + (l == null ? "?" : l.rname), prev.lid)));
        }
        if (l != null) {
            Listing nl = copy(l);
            nl.busy = 0;
            if (nl.st == A) {
                nl.hb = b.amt;
                nl.hbid = b.id;
                nl.hbr = b.m;
                nl.hbn = b.name;
                nl.bids++;
                long left = nl.ends - System.currentTimeMillis();
                if (snipeMinutes > 0 && left < snipeMinutes * 60000L) nl.ends = System.currentTimeMillis() + snipeMinutes * 60000L;
            }
            recs.add(rec(nl));
        }
        write(recs.toArray(new String[recs.size()]));
        bidsPlaced++;
        audit("BID #" + b.lid + " " + b.name + " (M=" + b.m + ") " + b.amt + " gold" + (prev != null ? ", outbid " + prev.name + " (" + prev.amt + ", refunded)" : "") + " (" + how + ")");
        tell(b.m, "Your bid of " + b.amt + " gold on " + (l == null ? "?" : l.rname) + " is in. The gold is held until you are outbid or win.");
        if (prev != null && prev.m != b.m) tell(prev.m, "You were outbid on " + (l == null ? "?" : l.rname) + ". Your " + prev.amt + " gold goes back to your bank.");
        poke(b.m);
    }

    static void voidBid(long id, String why) throws IOException {
        Bid b = bids.get(Long.valueOf(id));
        if (b == null || b.st != P) return;
        Bid nb = copy(b);
        nb.st = V;
        Listing l = listings.get(Long.valueOf(b.lid));
        if (l != null && l.busy == id) {
            Listing nl = copy(l);
            nl.busy = 0;
            write(rec(nb), rec(nl));
        } else write(rec(nb));
        audit("BID-VOID #" + b.lid + " " + b.name + " " + b.amt + ": " + why);
    }

    static void commitBuy(long id, String how) throws IOException {
        Buy b = buys.get(Long.valueOf(id));
        if (b == null || b.st != P) return;
        Listing l = listings.get(Long.valueOf(b.lid));
        List<String> recs = new ArrayList<String>();
        Buy nb = copy(b);
        nb.st = D;
        recs.add(rec(nb));
        if (l != null) {
            Listing nl = copy(l);
            nl.busy = 0;
            nl.st = S;
            nl.sold = b.amt;
            nl.buyer = b.m;
            nl.bname = b.name;
            nl.endAt = System.currentTimeMillis();
            Bid prev = l.hbid == 0 ? null : bids.get(Long.valueOf(l.hbid));
            if (prev != null && prev.st == H) {
                Bid np = copy(prev);
                np.st = R;
                recs.add(rec(np));
                recs.add(rec(goldDelivery(prev.m, prev.name, prev.amt, "bought out: " + l.rname, l.id)));
                tell(prev.m, l.rname + " was bought out. Your bid of " + prev.amt + " gold goes back to your bank.");
            }
            long net = b.amt - cut(b.amt);
            recs.add(rec(goldDelivery(l.seller, l.sname, net, "sold " + l.qty + "x " + l.rname + " (" + b.amt + " - " + cut(b.amt) + " cut)", l.id)));
            recs.add(rec(sale(l, b.amt)));
            recs.add(rec(nl));
        }
        write(recs.toArray(new String[recs.size()]));
        sold++;
        audit("SOLD #" + b.lid + " " + (l == null ? "?" : l.qty + "x " + l.rname + " by " + l.sname) + " to " + b.name + " (M=" + b.m + ") for " + b.amt
                + " buy now, into the " + (b.dest == 'B' ? "bank" : "backpack") + ", seller gets " + (b.amt - cut(b.amt)) + " (" + how + ")");
        tell(b.m, "Bought " + (l == null ? "the item" : l.qty + "x " + l.rname) + " for " + b.amt + " gold. It is in your " + (b.dest == 'B' ? "bank (your backpack was full)" : "backpack") + ".");
        if (l != null) tell(l.seller, "Sold: " + l.qty + "x " + l.rname + " for " + b.amt + " gold. " + (b.amt - cut(b.amt)) + " gold goes to your bank.");
        poke(b.m);
    }

    static void voidBuy(long id, String why) throws IOException {
        Buy b = buys.get(Long.valueOf(id));
        if (b == null || b.st != P) return;
        Buy nb = copy(b);
        nb.st = V;
        Listing l = listings.get(Long.valueOf(b.lid));
        if (l != null && l.busy == id) {
            Listing nl = copy(l);
            nl.busy = 0;
            write(rec(nb), rec(nl));
        } else write(rec(nb));
        audit("BUY-VOID #" + b.lid + " " + b.name + " " + b.amt + ": " + why);
    }

    static void commitBatch(long batch, String how) throws IOException {
        List<String> recs = new ArrayList<String>();
        int m = 0;
        long goldSum = 0;
        int items = 0;
        for (Delivery x : deliveries.values()) {
            if (x.batch != batch || x.st != I) continue;
            Delivery n = copy(x);
            n.st = D;
            recs.add(rec(n));
            m = x.m;
            if (x.kind == 'G') goldSum += x.amt;
            else items++;
        }
        if (recs.isEmpty()) return;
        write(recs.toArray(new String[recs.size()]));
        delivered += recs.size();
        audit("DELIVERED batch " + batch + " to M=" + m + ": " + goldSum + " gold, " + items + " item(s) into the bank (" + how + ")");
        tell(m, "Auction House: " + (goldSum > 0 ? goldSum + " gold" : "") + (goldSum > 0 && items > 0 ? " and " : "") + (items > 0 ? items + " item(s)" : "")
                + " delivered to your bank.");
        poke(m);
    }

    static void revertBatch(long batch, String why) throws IOException {
        List<String> recs = new ArrayList<String>();
        for (Delivery x : deliveries.values()) {
            if (x.batch != batch || x.st != I) continue;
            Delivery n = copy(x);
            n.st = N;
            n.batch = 0;
            recs.add(rec(n));
        }
        if (recs.isEmpty()) return;
        write(recs.toArray(new String[recs.size()]));
        audit("DELIVERY-RETRY batch " + batch + ": " + why);
    }

    static long cut(long price) {
        return (long) Math.floor(price * cutPct / 100.0);
    }

    static long fee(long base) {
        if (feePct <= 0) return 0;
        return Math.max(1, Math.round(base * feePct / 100.0));
    }

    static Delivery goldDelivery(int m, String name, long amt, String why, long ref) {
        Delivery x = new Delivery();
        x.id = nextId++;
        x.st = N;
        x.m = m;
        x.name = name;
        x.kind = 'G';
        x.amt = amt;
        x.why = why;
        x.ref = ref;
        x.at = System.currentTimeMillis();
        return x;
    }

    static Delivery itemDelivery(Listing l, int m, String name, String why) {
        Delivery x = new Delivery();
        x.id = nextId++;
        x.st = N;
        x.m = m;
        x.name = name;
        x.kind = 'I';
        x.item = l.item;
        x.res = l.res;
        x.qty = l.qty;
        x.rname = l.rname;
        x.why = why;
        x.ref = l.id;
        x.at = System.currentTimeMillis();
        return x;
    }

    static Sale sale(Listing l, long price) {
        Sale s = new Sale();
        s.res = l.res;
        s.qty = Math.max(1, l.qty);
        s.price = price;
        s.at = System.currentTimeMillis();
        s.lid = l.id;
        return s;
    }

    static Listing copy(Listing l) {
        Listing n = new Listing();
        n.id = l.id; n.price = l.price; n.start = l.start; n.fee = l.fee; n.created = l.created; n.ends = l.ends; n.hb = l.hb; n.hbid = l.hbid;
        n.busy = l.busy; n.sold = l.sold; n.endAt = l.endAt; n.st = l.st; n.kind = l.kind; n.seller = l.seller; n.res = l.res; n.qty = l.qty;
        n.hours = l.hours; n.bef = l.bef; n.hbr = l.hbr; n.bids = l.bids; n.buyer = l.buyer; n.sess = l.sess; n.sname = l.sname; n.rname = l.rname;
        n.item = l.item; n.city = l.city; n.hbn = l.hbn; n.bname = l.bname; n.run = l.run; n.seed = l.seed;
        return n;
    }

    static Bid copy(Bid b) {
        Bid n = new Bid();
        n.id = b.id; n.lid = b.lid; n.amt = b.amt; n.bef = b.bef; n.at = b.at; n.st = b.st; n.m = b.m; n.sess = b.sess; n.name = b.name; n.run = b.run;
        return n;
    }

    static Buy copy(Buy b) {
        Buy n = new Buy();
        n.id = b.id; n.lid = b.lid; n.amt = b.amt; n.at = b.at; n.st = b.st; n.dest = b.dest; n.m = b.m; n.bef = b.bef; n.sess = b.sess; n.name = b.name;
        n.run = b.run;
        return n;
    }

    static Delivery copy(Delivery x) {
        Delivery n = new Delivery();
        n.id = x.id; n.amt = x.amt; n.ref = x.ref; n.batch = x.batch; n.bef = x.bef; n.sum = x.sum; n.at = x.at; n.st = x.st; n.kind = x.kind; n.m = x.m;
        n.res = x.res; n.qty = x.qty; n.sess = x.sess; n.name = x.name; n.item = x.item; n.rname = x.rname; n.why = x.why; n.ind = x.ind; n.run = x.run;
        return n;
    }

    // ------------------------------------------------------------------ recovery: a pending change of an earlier session / run

    static boolean earlier(String run, int sess, int m) {
        Integer cur = session.get(m);
        return !RUN.equals(run) || cur == null || sess != cur.intValue();
    }

    /** first look at a character after he was loaded: resolve every unfinished change of his from before */
    static void inspect(int m, beo body) {
        try {
            for (Listing l : new ArrayList<Listing>(listings.values())) {
                if (l.st != P || l.seller != m || !earlier(l.run, l.sess, m)) continue;
                int now = countLoose(body, l.res, l.qty);
                recovered++;
                if (now < l.bef) commitListing(l.id, "recovered at login: the item is gone from the character (" + now + " < " + l.bef + ")");
                else voidListing(l.id, "recovered at login: the item is still on the character (" + now + " >= " + l.bef + "), nothing was taken");
            }
            for (Buy b : new ArrayList<Buy>(buys.values())) {
                if (b.st != P || b.m != m || !earlier(b.run, b.sess, m)) continue;
                Listing l = listings.get(Long.valueOf(b.lid));
                int now = l == null ? 0 : countLoose(body, l.res, l.qty);
                recovered++;
                if (l != null && now >= b.bef + 1) commitBuy(b.id, "recovered at login: the item is on the buyer (" + now + " > " + b.bef + ")");
                else voidBuy(b.id, "recovered at login: the purchase did not reach the database (" + now + " <= " + b.bef + "), no gold was taken");
            }
            for (Bid b : new ArrayList<Bid>(bids.values())) {
                if (b.st != P || b.m != m || !earlier(b.run, b.sess, m)) continue;
                long now = totalGold(body);
                recovered++;
                if (now <= b.bef - b.amt) commitBid(b.id, "recovered at login: the gold is gone (" + now + " <= " + (b.bef - b.amt) + ")");
                else voidBid(b.id, "recovered at login: the gold is still on the character (" + now + "), no bid");
            }
            Set<Long> batches = new HashSet<Long>();
            for (Delivery x : deliveries.values()) if (x.st == I && x.m == m && earlier(x.run, x.sess, m)) batches.add(Long.valueOf(x.batch));
            for (Long batch : batches) {
                Delivery first = null;
                for (Delivery x : deliveries.values()) if (x.batch == batch.longValue() && x.st == I) { first = x; break; }
                if (first == null) continue;
                long now;
                if (first.ind.equals("G")) now = totalGold(body);
                else {
                    String[] rq = first.ind.split(":");
                    now = countLoose(body, Integer.parseInt(rq[0]), Integer.parseInt(rq[1]));
                }
                recovered++;
                if (now >= first.bef + first.sum) commitBatch(batch.longValue(), "recovered at login: in the bank (" + now + " >= " + (first.bef + first.sum) + ")");
                else revertBatch(batch.longValue(), "recovered at login: the delivery did not reach the database (" + now + " < " + (first.bef + first.sum) + "), delivering again");
            }
        } catch (Throwable t) {
            log("recovery for M=" + m + ": " + t);
            inspected.remove(Integer.valueOf(m));   // try again on the next pass
        }
    }

    // ------------------------------------------------------------------ deliveries into the bank (online characters)

    static boolean busy(int m) {
        for (Txn t : txns.values()) if (t.m == m) return true;
        for (Delivery x : deliveries.values()) if (x.m == m && x.st == I) return true;
        return false;
    }

    static void deliver(int m, beo body, long now) {
        List<Delivery> todo = new ArrayList<Delivery>();
        for (Delivery x : deliveries.values()) if (x.m == m && x.st == N) todo.add(x);
        if (todo.isEmpty() || busy(m)) return;
        gxu bank = bank(body);
        if (bank == null) return;
        int room = 1990 - bankEntries(body);
        long goldSum = 0;
        List<Delivery> batch = new ArrayList<Delivery>();
        for (Delivery x : todo) {
            if (x.kind == 'G') {
                if (goldSum + x.amt > 2000000000L) continue;
                goldSum += x.amt;
                batch.add(x);
            }
        }
        int slots = room - (goldSum > 0 ? 1 : 0);
        for (Delivery x : todo) {
            if (x.kind != 'I') continue;
            if (slots <= 0 || batch.size() >= 21) break;
            batch.add(x);
            slots--;
        }
        if (batch.isEmpty()) {
            Long w = fullWarned.get(m);
            if (w == null || now - w.longValue() > 300000) {
                fullWarned.put(Integer.valueOf(m), Long.valueOf(now));
                tell(m, "The Auction House has items for you, but your bank is full. Make room in your bank.");
            }
            return;
        }
        long bid = nextId++;
        String ind;
        long bef, sum = 0;
        if (goldSum > 0) {
            ind = "G";
            bef = totalGold(body);
            sum = goldSum;
        } else {
            Delivery f = batch.get(0);
            ind = f.res + ":" + f.qty;
            bef = countLoose(body, f.res, f.qty);
            for (Delivery x : batch) if (x.res == f.res && x.qty == f.qty) sum++;
        }
        Integer sess = session.get(m);
        List<String> recs = new ArrayList<String>();
        for (Delivery x : batch) {
            Delivery n = copy(x);
            n.st = I;
            n.batch = bid;
            n.ind = ind;
            n.bef = bef;
            n.sum = sum;
            n.run = RUN;
            n.sess = sess == null ? 0 : sess.intValue();
            recs.add(rec(n));
        }
        try {
            write(recs.toArray(new String[recs.size()]));
        } catch (IOException e) {
            log("journal write failed, delivery to M=" + m + " not started: " + e);
            return;
        }
        List<buk> made = new ArrayList<buk>();
        try {
            if (goldSum > 0) made.add(materialize(goldRecord(goldSum), bank));
            for (Delivery x : batch) if (x.kind == 'I') made.add(materialize(deserialize(x.item), bank));
        } catch (Throwable t) {
            log("delivery batch " + bid + " to M=" + m + " failed while creating: " + t + " - undoing " + made.size() + " created");
            for (buk b : made) {
                try {
                    bank.it(b.getGUID());
                } catch (Throwable t2) {
                    log("undo failed for " + b.getGUID() + ": " + t2);
                }
            }
            try {
                revertBatch(bid, "creation failed: " + t);
            } catch (IOException e) {
                log("revert journal failed: " + e);
            }
            return;
        }
        save(body, 'D', bid, null);
    }

    // ------------------------------------------------------------------ expiry

    static void expire(long now) {
        for (Listing l : new ArrayList<Listing>(listings.values())) {
            if (l.st != A || l.busy != 0 || l.ends > now) continue;
            try {
                finish(l, now);
            } catch (IOException e) {
                log("expiry of #" + l.id + " failed: " + e);
                return;
            }
        }
    }

    static void finish(Listing l, long now) throws IOException {
        Listing n = copy(l);
        n.endAt = now;
        Bid win = l.hbid == 0 ? null : bids.get(Long.valueOf(l.hbid));
        if (win != null && win.st == H) {
            n.st = S;
            n.sold = win.amt;
            n.buyer = win.m;
            n.bname = win.name;
            Bid nw = copy(win);
            nw.st = W;
            long net = win.amt - cut(win.amt);
            write(rec(nw), rec(itemDelivery(l, win.m, win.name, "won the auction for " + win.amt + " gold")),
                    rec(goldDelivery(l.seller, l.sname, net, "auction sold " + l.qty + "x " + l.rname + " (" + win.amt + " - " + cut(win.amt) + " cut)", l.id)),
                    rec(sale(l, win.amt)), rec(n));
            sold++;
            audit("AUCTION-WON #" + l.id + " " + l.qty + "x " + l.rname + " by " + l.sname + " -> " + win.name + " (M=" + win.m + ") for " + win.amt + ", seller gets " + net);
            tell(win.m, "You won the auction for " + l.qty + "x " + l.rname + " (" + win.amt + " gold). It goes to your bank.");
            tell(l.seller, "Your auction for " + l.qty + "x " + l.rname + " sold for " + win.amt + " gold. " + net + " gold goes to your bank.");
        } else {
            n.st = E;
            write(rec(itemDelivery(l, l.seller, l.sname, "expired unsold")), rec(n));
            audit("EXPIRED #" + l.id + " " + l.qty + "x " + l.rname + " by " + l.sname + " - back to the seller's bank");
            tell(l.seller, "Your listing of " + l.qty + "x " + l.rname + " expired unsold. It goes back to your bank.");
        }
    }

    /** seller cancel (no bids) or GM cancel: the item back to the seller, the high bid back to the bidder */
    static void cancel(Listing l, String by) throws IOException {
        List<String> recs = new ArrayList<String>();
        Listing n = copy(l);
        n.st = C;
        n.endAt = System.currentTimeMillis();
        Bid prev = l.hbid == 0 ? null : bids.get(Long.valueOf(l.hbid));
        if (prev != null && prev.st == H) {
            Bid np = copy(prev);
            np.st = R;
            recs.add(rec(np));
            recs.add(rec(goldDelivery(prev.m, prev.name, prev.amt, "listing cancelled: " + l.rname, l.id)));
            tell(prev.m, "The listing of " + l.rname + " was cancelled. Your bid of " + prev.amt + " gold goes back to your bank.");
        }
        recs.add(rec(itemDelivery(l, l.seller, l.sname, "cancelled by " + by)));
        recs.add(rec(n));
        write(recs.toArray(new String[recs.size()]));
        audit("CANCELLED #" + l.id + " " + l.qty + "x " + l.rname + " by " + l.sname + " (" + by + ")" + (prev != null ? ", refunded " + prev.name + " " + prev.amt : ""));
    }

    // ------------------------------------------------------------------ the NPCs

    static void spawnNpcs() {
        boolean all = true;
        for (City c : cities) if (!c.spawned) all = false;
        if (all) return;
        Object vm;
        try {
            vm = jej.gcl == null ? null : jej.gcl.br(bvd.cWF);
        } catch (Throwable t) {
            vm = null;
        }
        if (!(vm instanceof esw)) return;
        File vdir = vendorDir();
        for (City c : cities) {
            if (c.spawned) continue;
            c.spawned = true;
            try {
                writeVendorFile(vdir, c);
                spawn((esw) vm, c);
            } catch (Throwable t) {
                log("auctioneer of " + c.name + " not placed: " + t);
            }
        }
    }

    static File vendorDir() {
        String root = System.getProperty("dfhost.dataRoot", ".");
        return new File(root, "xml-files/server/vendor/vendors");
    }

    static String vendorFile(City c) {
        return "df_auctioneer_" + c.key + ".xml";
    }

    static void writeVendorFile(File vdir, City c) throws IOException {
        String x = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n<SFInteractionTemplate>\n"
                + "  <VersionInformation Incremental=\"0\" Major=\"0\" Minor=\"3\"/>\n  <SFInteraction>\n"
                + "    <InteractionResourceFile>\n      <SFString Value=\"" + (npcLook ? c.npc : standRes) + "\"/>\n    </InteractionResourceFile>\n"
                + "    <InteractionName>\n      <SFString Value=\"" + c.npcName().replace("'", "&apos;") + "\"/>\n    </InteractionName>\n"
                // the stand wears nothing ("NPC None": no paperdoll set); the NPC look keeps its robe
                + "    <NPCTypeName>\n      <SFString Value=\"" + (npcLook ? "NPC Robe Wearing 02" : "NPC None") + "\"/>\n    </NPCTypeName>\n"
                + "    <InteractionSellAdjustValue>\n      <SFFloat Value=\"1.0\"/>\n    </InteractionSellAdjustValue>\n"
                + "    <InteractionBuyAdjustValue>\n      <SFFloat Value=\"1.0\"/>\n    </InteractionBuyAdjustValue>\n"
                + "    <VendorBehaviorList/>\n    <InteractionBuySellInventoryList/>\n    <TrainingList/>\n    <RepairingList/>\n    <InteractionQuestList/>\n"
                + "    <InteractionType>\n      <SFInteger Value=\"4\"/>\n    </InteractionType>\n  </SFInteraction>\n</SFInteractionTemplate>\n";
        File f = new File(vdir, vendorFile(c));
        byte[] want = x.getBytes("UTF-8");
        if (f.exists() && f.length() == want.length) {
            byte[] have = new byte[want.length];
            FileInputStream in = new FileInputStream(f);
            try {
                int o = 0;
                while (o < have.length) {
                    int k = in.read(have, o, have.length - o);
                    if (k < 0) break;
                    o += k;
                }
            } finally {
                in.close();
            }
            if (java.util.Arrays.equals(have, want)) return;
        }
        if (!vdir.isDirectory()) throw new IOException("no vendor folder " + vdir.getAbsolutePath());
        FileOutputStream o = new FileOutputStream(f);
        try {
            o.write(want);
        } finally {
            o.close();
        }
        log("vendor template written: " + f.getName());
    }

    /** the game's own vendor creation (beq.a(edu) -> 20225 lnk -> jwe -> 11521 iqx) */
    static void spawn(esw vm, City c) {
        exv md = vm.getMessageDelegator();
        lnk l = (lnk) md.a(20225, bvd.cWF, bvd.cWF);
        l.rR(vendorFile(c));
        l.setPosition(new SFVector3(c.x, c.y, c.z));
        l.setRotation(new jei(new SFVector3(0f, c.rot, 0f)));
        l.pa(true);
        md.w(l);
        log((npcLook ? "auctioneer NPC" : "auction stand (" + standRes + ")") + " of " + c.name + " requested at "
                + String.format(Locale.ROOT, "[%.1f, %.1f, %.1f] rot %.2f", c.x, c.y, c.z, c.rot));
    }

    /** [market stand 2026-10-31] removes the placed auctioneer(s) of one city through the game's own vendor removal (20227 bzv to the
     *  vendor manager, as a player house removes its vendor, fxj.b(jlu)); the vendor manager destroys the object */
    static int despawn(City c) {
        Object vm;
        try {
            vm = jej.gcl == null ? null : jej.gcl.br(bvd.cWF);
        } catch (Throwable t) {
            vm = null;
        }
        if (!(vm instanceof esw)) return 0;
        scanNpcs();
        List<SFGUID> gone = new ArrayList<SFGUID>();
        synchronized (npcs) {
            for (Map.Entry<SFGUID, String> e : npcs.entrySet()) if (c.key.equals(e.getValue())) gone.add(e.getKey());
            for (SFGUID g : gone) npcs.remove(g);
        }
        exv md = ((esw) vm).getMessageDelegator();
        for (SFGUID g : gone) {
            // the vendor manager keeps a spawned vendor in one of two maps, chosen by lnk.acP() (ep(); our spawn leaves it false,
            // lnk.pa() is another flag): ask for the removal from both, a miss is a no-op (jwe.a(bzv): remove -> null -> return)
            try {
                for (int k = 0; k < 2; k++) {
                    bzv b = (bzv) md.a(20227, bvd.cWF, bvd.cWF);
                    b.dY(k == 1);
                    b.dW(g);
                    md.w(b);
                }
            } catch (Throwable t) {
                log("auctioneer of " + c.name + " not removed: " + t);
            }
        }
        if (!gone.isEmpty()) log("removed " + gone.size() + " auctioneer object(s) of " + c.name);
        return gone.size();
    }

    /** dgy (SFUseObjectFO), vendor branch: true = it is an auctioneer, the window was opened instead of a shop */
    public static boolean onVendorUse(SFGUID player, Object vendor) {
        try {
            if (DfPortalNet.onVendorUse(player, vendor)) return true;   // [portal network 2026-11-01] a "Portal Chamber of ..." vendor
            if (!(vendor instanceof gcu)) return false;
            String n = ((gcu) vendor).bbj();
            if (n == null || !n.startsWith("Auctioneer of ")) return false;
            City c = cityByName(n.substring("Auctioneer of ".length()));
            jis pso = DfChatCommands.pso(player);
            beo body = DfChatCommands.body(pso);
            if (pso == null || body == null) return true;
            if (!enabled || broken) {
                DfChatCommands.say(pso, "The Auction House is closed right now.", true);
                return true;
            }
            int m = body.getGUID().getObjectSpaceGUID();
            if (c != null && ((gcu) vendor).getGUID() != null) synchronized (npcs) {
                npcs.put(((gcu) vendor).getGUID(), c.key);
            }
            SFVector3 at = npcPos((gcu) vendor), p = pos(body);
            if (at == null || p == null || dist(p, at) > useRange) {   // [2026-10-31 range] the live NPC, not the configured spot
                DfChatCommands.say(pso, tooFar(), true);
                machine(pso, "close");
                return true;
            }
            if (c != null) cityOf.put(Integer.valueOf(m), c.key);
            openAt.put(Integer.valueOf(m), Long.valueOf(System.currentTimeMillis()));
            open(pso, body, c);
            return true;
        } catch (Throwable t) {
            log("vendor use: " + t);
            return false;
        }
    }

    static City cityByName(String s) {
        for (City c : cities) if (c.name.equalsIgnoreCase(s) || c.key.equalsIgnoreCase(s)) return c;
        return null;
    }

    // [2026-10-31 range] the range check uses the LIVE auctioneer NPC objects (wherever they stand now), found by name in the object
    // spaces ("Auctioneer of <capital>", jlu vendors), never the configured coordinates (those only say where to spawn them)
    static final Map<SFGUID, String> npcs = new HashMap<SFGUID, String>();   // auctioneer object -> city key
    static final Map<Integer, Long> openAt = new HashMap<Integer, Long>();     // M -> his window is open (closed by walking away)
    static long npcScanAt = 0, npcRescanAt = 0;

    static String tooFar() {
        return "You need to be within " + Math.round(useRange) + " m of " + (npcLook ? "an Auctioneer" : "an Auction House stand")
                + " (next to the bank in a capital city) to use the Auction House.";
    }

    static float dist(SFVector3 a, SFVector3 b) {
        float dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static SFVector3 npcPos(gcu o) {
        try {
            bdf b = o.bu();
            return b == null ? null : b.getPosition();
        } catch (Throwable t) {
            return null;
        }
    }

    /** every object space: the vendor objects named "Auctioneer of ..." (at most once every 3 s on a miss, else every 60 s) */
    static void scanNpcs() {
        long now = System.currentTimeMillis();
        npcScanAt = now;
        npcRescanAt = now + 60000;
        Map<SFGUID, String> found = new HashMap<SFGUID, String>();
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] spaces = ((List) f.get(jej.gcl)).toArray();
            for (Object sp : spaces) {
                if (!(sp instanceof guv)) continue;
                Object[] objs;
                try {
                    objs = ((guv) sp).bky().toArray();
                } catch (Throwable t) {
                    continue;
                }
                for (Object o : objs) {
                    if (!(o instanceof jlu)) continue;
                    String n = ((gcu) o).bbj();
                    if (n == null || !n.startsWith("Auctioneer of ")) continue;
                    City c = cityByName(n.substring("Auctioneer of ".length()));
                    SFGUID g = ((gcu) o).getGUID();
                    if (c != null && g != null) found.put(g, c.key);
                }
            }
        } catch (Throwable t) {
            log("auctioneer scan: " + t);
            return;
        }
        synchronized (npcs) {
            npcs.clear();
            npcs.putAll(found);
        }
    }

    /** the nearest live auctioneer within useRange of the player: {City, Float distance}, null = none in range */
    static Object[] nearNpc(beo body) {
        SFVector3 p = pos(body);
        if (p == null || jej.gcl == null) return null;
        long now = System.currentTimeMillis();
        if (now >= npcRescanAt) scanNpcs();
        Object[] r = nearNpc0(p);
        if (r == null && now - npcScanAt > 3000) {   // moved / respawned since the last scan
            scanNpcs();
            r = nearNpc0(p);
        }
        return r;
    }

    static Object[] nearNpc0(SFVector3 p) {
        Map<SFGUID, String> m;
        synchronized (npcs) {
            m = new HashMap<SFGUID, String>(npcs);
        }
        City best = null;
        float bd = Float.MAX_VALUE;
        for (Map.Entry<SFGUID, String> e : m.entrySet()) {
            Object o;
            try {
                o = jej.gcl.br(e.getKey());
            } catch (Throwable t) {
                o = null;
            }
            if (!(o instanceof gcu)) {   // gone (despawned)
                synchronized (npcs) {
                    npcs.remove(e.getKey());
                }
                continue;
            }
            SFVector3 at = npcPos((gcu) o);
            if (at == null) continue;
            float d = dist(p, at);
            if (d < bd) {
                bd = d;
                best = cityByName(e.getValue());
            }
        }
        return best != null && bd <= useRange ? new Object[]{best, Float.valueOf(bd)} : null;
    }

    static City nearCity(beo body) {
        Object[] r = nearNpc(body);
        return r == null ? null : (City) r[0];
    }

    /** once a second (tick0): a player whose window is open and who walked away from every auctioneer gets it closed */
    static void walkAway(Map<Integer, beo> on) {
        if (openAt.isEmpty()) return;
        for (Iterator<Map.Entry<Integer, Long>> it = openAt.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Integer, Long> e = it.next();
            beo body = on.get(e.getKey());
            if (body == null) {
                it.remove();
                continue;
            }
            if (nearNpc(body) != null) continue;
            it.remove();
            jis p = pso(body);
            if (p != null) {
                machine(p, "close");
                DfChatCommands.say(p, "You walked away from the " + (npcLook ? "Auctioneer" : "Auction House stand") + " - the Auction House closed.", false);
            }
        }
    }

    // ------------------------------------------------------------------ machine lines

    static void machine(jis pso, String s) {
        try {
            pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[ah] " + s)});
        } catch (Throwable t) {
            log("machine line: " + t);
        }
    }

    static void tell(int m, String text) {
        beo b = bodyOf(m);
        jis p = b == null ? null : pso(b);
        if (p == null) return;
        DfChatCommands.say(p, text, false);
        machine(p, "notice " + text);
    }

    /** the character's open window should ask again (his gold / listings changed) */
    static void poke(int m) {
        beo b = bodyOf(m);
        jis p = b == null ? null : pso(b);
        if (p != null) machine(p, "changed " + bankGold(b));
    }

    static String clean(String s) {
        return s == null ? "" : s.replace('|', '/').replace(';', ',').replace('\n', ' ');
    }

    static void open(jis pso, beo body, City c) {
        StringBuilder h = new StringBuilder();
        for (int i = 0; i < hours.length; i++) h.append(i > 0 ? "," : "").append(hours[i]);
        int m = body.getGUID().getObjectSpaceGUID();
        machine(pso, "open " + (c == null ? "-" : c.key) + "|" + clean(c == null ? "Auction House" : c.name) + "|" + feePct + "|" + cutPct + "|" + h + "|" + maxListings
                + "|" + bankGold(body) + "|" + mineCount(m) + "|" + bidStepPct + "|" + pageSize);
    }

    static int mineCount(int m) {
        int n = 0;
        for (Listing l : listings.values()) if (l.seller == m && (l.st == A || l.st == P)) n++;
        return n;
    }

    // ------------------------------------------------------------------ commands

    static boolean limited(int m, boolean change) {
        long now = System.currentTimeMillis();
        long[] r = rate.get(m);
        if (r == null) {
            r = new long[]{0, now, 0};
            rate.put(Integer.valueOf(m), r);
        }
        if (now - r[1] > 10000) {
            r[1] = now;
            r[2] = 0;
        }
        r[2]++;
        if (r[2] > burst * 2) return true;
        if (change) {
            if (now - r[0] < rateMs) return true;
            r[0] = now;
        }
        return false;
    }

    static void command(DfChatCommands.Ctx c) throws Exception {
        jis pso = c.pso;
        beo body = DfChatCommands.body(pso);
        if (body == null) return;
        if (!loaded) tick0();
        if (broken || !enabled) {
            reply(pso, false, "The Auction House is closed right now.");
            return;
        }
        int m = body.getGUID().getObjectSpaceGUID();
        String sub = c.args.length == 0 ? "help" : c.args[0].toLowerCase();
        if (sub.equals("bye")) {   // the client closed its window: no walk-away notice later
            openAt.remove(Integer.valueOf(m));
            return;
        }
        boolean change = sub.equals("sell") || sub.equals("buy") || sub.equals("bid") || sub.equals("cancel");
        if (limited(m, change)) {
            refused++;
            reply(pso, false, "Slow down - the Auction House is busy with your last request.");
            return;
        }
        if (sub.equals("help")) {
            for (String s : DETAILS) c.say(s);
            return;
        }
        City city = nearCity(body);
        if (city == null) {   // [2026-10-31 range] every request (open, list, hist, check, sell, buy, bid, cancel, mine), staff too
            refused++;
            DfChatCommands.say(pso, tooFar(), true);   // in the chat: the window closes (or never opens) so it cannot show it
            machine(pso, "close");
            openAt.remove(Integer.valueOf(m));
            return;
        }
        cityOf.put(Integer.valueOf(m), city.key);
        if (sub.equals("open")) {
            openAt.put(Integer.valueOf(m), Long.valueOf(System.currentTimeMillis()));
            open(pso, body, city);
        }
        else if (sub.equals("list")) list(pso, body, c.args);
        else if (sub.equals("hist")) hist(pso, c.args);
        else if (sub.equals("check")) check(pso, body, c.args);
        else if (sub.equals("sell")) sell(pso, body, c.args, city);
        else if (sub.equals("buy")) buy(pso, body, c.args);
        else if (sub.equals("bid")) bid(pso, body, c.args);
        else if (sub.equals("cancel")) cancelOwn(pso, body, c.args);
        else if (sub.equals("mine")) mine(pso, body);
        else reply(pso, false, "Unknown Auction House request: " + sub);
    }

    static void reply(jis pso, boolean ok, String text) {
        machine(pso, (ok ? "ok " : "error ") + text);
        if (!ok) refused++;
    }

    static long num(String[] a, int i, long def) {
        try {
            return i < a.length ? Long.parseLong(a[i].trim()) : def;
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    static String rest(String[] a, int i) {
        StringBuilder b = new StringBuilder();
        for (int k = i; k < a.length; k++) b.append(b.length() > 0 ? " " : "").append(a[k]);
        return b.toString().trim();
    }

    /** average unit price of the last historyDays days, -1 = no sale */
    static long avg(int res) {
        long since = System.currentTimeMillis() - historyDays * 86400000L, sum = 0;
        int n = 0;
        for (Sale s : sales) {
            if (s.res != res || s.at < since) continue;
            sum += s.price / Math.max(1, s.qty);
            n++;
        }
        return n == 0 ? -1 : sum / n;
    }

    static long current(Listing l) {
        return l.kind == 'B' ? l.price : l.hb > 0 ? l.hb : l.start;
    }

    /** !ah list <page> <sort> <node> <min> <max> <kind> [text]  (node = a resource tree node / item type, 0 = all) */
    static void list(jis pso, beo body, String[] a) {
        int page = (int) Math.max(0, num(a, 1, 0));
        String sort = a.length > 2 ? a[2] : "new";
        long node = num(a, 3, 0), lo = num(a, 4, 0), hi = num(a, 5, 0);
        String kind = a.length > 6 ? a[6].toLowerCase() : "all";
        String text = rest(a, 7).toLowerCase();
        int m = body.getGUID().getObjectSpaceGUID();
        long now = System.currentTimeMillis();
        dux tree = hsj.bvJ();
        List<Listing> r = new ArrayList<Listing>();
        for (Listing l : listings.values()) {
            if (l.st != A || l.ends <= now) continue;
            if (node > 0 && l.res != node && !tree.isDescendant(l.res, (int) node)) continue;
            long cur = current(l);
            if (lo > 0 && cur < lo) continue;
            if (hi > 0 && cur > hi) continue;
            if (kind.equals("buy") && l.kind != 'B' && l.price <= 0) continue;
            if (kind.equals("auction") && l.kind != 'A') continue;
            if (text.length() > 0 && l.rname.toLowerCase().indexOf(text) < 0 && l.sname.toLowerCase().indexOf(text) < 0) continue;
            r.add(l);
        }
        final String s = sort;
        Collections.sort(r, new Comparator<Listing>() {
            public int compare(Listing x, Listing y) {
                int c;
                if (s.equals("price")) c = cmp(unit(x), unit(y));
                else if (s.equals("-price")) c = cmp(unit(y), unit(x));
                else if (s.equals("time")) c = cmp(x.ends, y.ends);
                else if (s.equals("name")) c = x.rname.compareToIgnoreCase(y.rname);
                else if (s.equals("seller")) c = x.sname.compareToIgnoreCase(y.sname);
                else c = cmp(y.created, x.created);
                return c != 0 ? c : cmp(y.id, x.id);
            }
        });
        int pages = Math.max(1, (r.size() + pageSize - 1) / pageSize);
        if (page >= pages) page = pages - 1;
        machine(pso, "list begin " + page + "|" + pages + "|" + r.size() + "|" + node + "|" + bankGold(body));
        Map<Integer, Long> avgs = new HashMap<Integer, Long>();
        for (int i = page * pageSize; i < Math.min(r.size(), (page + 1) * pageSize); i++) {
            Listing l = r.get(i);
            Long av = avgs.get(l.res);
            if (av == null) {
                av = Long.valueOf(avg(l.res));
                avgs.put(Integer.valueOf(l.res), av);
            }
            machine(pso, "row " + row(l, m, now, av.longValue()));
        }
        machine(pso, "list end " + page);
    }

    static long unit(Listing l) {
        return current(l) / Math.max(1, l.qty);
    }

    static int cmp(long a, long b) {
        return a < b ? -1 : a > b ? 1 : 0;
    }

    /** id|res|name|qty|seller|secs left|kind|buyout|current bid or start|bids|avg unit 7d|mine|i am high bidder|min next bid */
    static String row(Listing l, int m, long now, long av) {
        long next = l.kind == 'A' ? (l.hb > 0 ? l.hb + Math.max(1, (long) Math.ceil(l.hb * bidStepPct / 100.0)) : l.start) : 0;
        return l.id + "|" + l.res + "|" + clean(l.rname) + "|" + l.qty + "|" + clean(l.sname) + "|" + Math.max(0, (l.ends - now) / 1000) + "|" + l.kind + "|" + l.price
                + "|" + (l.kind == 'A' ? (l.hb > 0 ? l.hb : l.start) : l.price) + "|" + l.bids + "|" + av + "|" + (l.seller == m ? 1 : 0) + "|" + (l.hbr == m && l.hb > 0 ? 1 : 0)
                + "|" + next;
    }

    /** !ah hist <res>: 7-day daily average / min / max / count and the last 30 sale prices (unit) */
    static void hist(jis pso, String[] a) {
        int res = (int) num(a, 1, 0);
        long now = System.currentTimeMillis();
        long dayMs = 86400000L;
        long[] sum = new long[historyDays], mn = new long[historyDays], mx = new long[historyDays];
        int[] n = new int[historyDays];
        List<Sale> recent = new ArrayList<Sale>();
        for (Sale s : sales) {
            if (s.res != res) continue;
            long age = now - s.at;
            int d = (int) (age / dayMs);
            if (d < 0 || d >= historyDays) continue;
            long u = s.price / Math.max(1, s.qty);
            int k = historyDays - 1 - d;
            sum[k] += u;
            mn[k] = n[k] == 0 ? u : Math.min(mn[k], u);
            mx[k] = Math.max(mx[k], u);
            n[k]++;
            recent.add(s);
        }
        StringBuilder b = new StringBuilder("hist " + res + "|" + avg(res) + "|" + historyDays + "|");
        for (int k = 0; k < historyDays; k++) b.append(k > 0 ? "," : "").append(n[k] == 0 ? -1 : sum[k] / n[k]).append(':').append(mn[k]).append(':').append(mx[k]).append(':').append(n[k]);
        b.append('|');
        int from = Math.max(0, recent.size() - 30);
        for (int i = from; i < recent.size(); i++) {
            Sale s = recent.get(i);
            b.append(i > from ? "," : "").append((now - s.at) / 1000).append(':').append(s.price / Math.max(1, s.qty));
        }
        machine(pso, b.toString());
    }

    /** an item of the player's backpack named by the client as "<objectspace>.<object>" (the client's own view of the guid) */
    static buk ownItem(beo body, String spec) {
        gxu inv = pack(body);
        if (inv == null || spec == null) return null;
        try {
            String[] p = spec.split("\\.");
            int os = Integer.parseInt(p[p.length - 2]), obj = Integer.parseInt(p[p.length - 1]);
            if (os != body.getGUID().getObjectSpaceGUID()) return null;
            return inv.e(new SFGUID(inv.getGUID().getNodeID(), os, obj));
        } catch (Throwable t) {
            return null;
        }
    }

    static String sellProblem(beo body, buk b) {
        if (b == null) return "That item is not in your backpack.";
        gxu inv = pack(body);
        aji node = inv.ccW().fp(b.getGUID());
        if (node == null || !DfAutoAmmo.inBackpack(node)) return "Only items in your backpack can be sold (not equipped ones).";
        if (node.xz() != null && !node.xz().isEmpty()) return "Empty the container first.";
        if (!inv.ccX().ix(b.getGUID())) return "That item is busy (a trade or another move is in progress).";
        String u = unsellable(b.br());
        if (u != null) return u;
        if (b.eo() <= 0) return "That item cannot be sold.";
        return null;
    }

    /** !ah check <guid>: the sell box asks whether an item may be sold */
    static void check(jis pso, beo body, String[] a) {
        String spec = a.length > 1 ? a[1] : "";
        buk b = ownItem(body, spec);
        String why = sellProblem(body, b);
        if (why != null) {
            machine(pso, "sell no " + clean(spec) + "|" + clean(why));
            return;
        }
        machine(pso, "sell ok " + clean(spec) + "|" + b.br() + "|" + clean(name(b.br())) + "|" + b.eo() + "|" + avg(b.br()) + "|" + bankGold(body));
    }

    /** !ah sell <guid> <B|A> <price> <buyout|0> <hours> */
    static void sell(jis pso, beo body, String[] a, City city) throws Exception {
        if (a.length < 6) {
            reply(pso, false, "Usage: !ah sell <item> <B|A> <price or start bid> <buyout or 0> <hours>");
            return;
        }
        int m = body.getGUID().getObjectSpaceGUID();
        buk b = ownItem(body, a[1]);
        String why = sellProblem(body, b);
        char kind = a[2].toUpperCase().charAt(0);
        long p1 = num(a, 3, 0), p2 = num(a, 4, 0), hrs = num(a, 5, 0);
        if (why == null && kind != 'B' && kind != 'A') why = "Choose Buy Now or Auction.";
        if (why == null && (p1 < minPrice || p1 > maxPrice)) why = "The price must be between " + minPrice + " and " + maxPrice + " gold.";
        if (why == null && kind == 'A' && p2 != 0 && (p2 <= p1 || p2 > maxPrice)) why = "The buyout price must be higher than the start bid (or 0 for none).";
        boolean okHours = false;
        for (int h : hours) if (h == hrs) okHours = true;
        if (why == null && !okHours) why = "Choose one of the durations offered.";
        if (why == null && !seeding && mineCount(m) >= maxListings) why = "You have " + maxListings + " listings already (the limit per character).";
        if (why == null && busy(m)) why = "The Auction House is still saving your last change - try again in a moment.";
        long price = kind == 'B' ? p1 : Math.max(0, p2), start = kind == 'A' ? p1 : 0;
        long fee = fee(kind == 'B' ? p1 : Math.max(p1, p2));
        if (why == null && fee > 0) why = DfBank.goldTotal(body) < fee ? "The listing fee is " + fee + " gold and your bank holds " + DfBank.goldTotal(body) + "."
                : !DfBank.ensureLiveGold(body, fee, true) ? "Gold is being moved from your other bank tabs - try again in a moment." : null;   // [bank tabs rev 3] every tab
        if (why != null) {
            reply(pso, false, why);
            return;
        }
        gxu inv = pack(body), bank = bank(body);
        String item = serialize(b);
        Listing l = new Listing();
        l.id = nextId++;
        l.st = P;
        l.kind = kind;
        l.seller = m;
        l.sname = who(body);
        l.res = b.br();
        l.rname = name(b.br());
        l.qty = b.eo();
        l.price = price;
        l.start = start;
        l.fee = fee;
        l.hours = (int) hrs;
        l.created = System.currentTimeMillis();
        l.ends = l.created + hrs * msPerHour;
        l.city = city == null ? "" : city.name;
        l.item = item;
        l.bef = countLoose(body, l.res, l.qty);
        l.run = RUN;
        Integer sess = session.get(m);
        l.sess = sess == null ? 0 : sess.intValue();
        l.seed = seeding ? 1 : 0;
        write(rec(l));   // the intent is on disk before anything moves
        if (fee > 0 && !bank.ccY().aU(gold(), (int) fee)) {
            voidListing(l.id, "the fee could not be taken");
            reply(pso, false, "The listing fee could not be taken from your bank.");
            return;
        }
        if (!inv.it(b.getGUID())) {
            if (fee > 0) {
                try {
                    materialize(goldRecord(fee), bank);
                } catch (Throwable t) {
                    log("fee refund to M=" + m + " failed: " + t + " - the void below is resolved at the next login");
                    reply(pso, false, "The item could not be taken. Your listing fee will be refunded.");
                    return;
                }
            }
            voidListing(l.id, "the item could not be removed");
            reply(pso, false, "The item could not be taken from your backpack.");
            return;
        }
        save(body, 'L', l.id, null);
        reply(pso, true, "Listing " + l.qty + "x " + l.rname + " ...");
    }

    static Listing open(String[] a, jis pso) {
        Listing l = listings.get(Long.valueOf(num(a, 1, -1)));
        if (l == null || l.st != A || l.ends <= System.currentTimeMillis()) {
            reply(pso, false, "That listing is no longer available.");
            return null;
        }
        if (l.busy != 0) {
            reply(pso, false, "Someone is buying or bidding on that listing right now - try again in a moment.");
            return null;
        }
        return l;
    }

    /** !ah buy <id> <expected price> */
    static void buy(jis pso, beo body, String[] a) throws Exception {
        Listing l = open(a, pso);
        if (l == null) return;
        int m = body.getGUID().getObjectSpaceGUID();
        long expect = num(a, 2, -1);
        String why = null;
        if (l.seller == m) why = "That is your own listing.";
        else if (l.price <= 0) why = "That listing is an auction without a buyout price - place a bid.";
        else if (expect != l.price) why = "The price changed - look again.";
        else if (DfBank.goldTotal(body) < l.price) why = "You need " + l.price + " gold in your bank (you have " + DfBank.goldTotal(body) + ").";
        else if (busy(m)) why = "The Auction House is still saving your last change - try again in a moment.";
        else if (!DfBank.ensureLiveGold(body, l.price, true)) why = "Gold is being moved from your other bank tabs - try again in a moment.";   // [bank tabs rev 3]
        gxu inv = pack(body), bank = bank(body);
        if (why == null && (inv == null || bank == null)) why = "Your inventory is not available right now.";
        if (why != null) {
            reply(pso, false, why);
            return;
        }
        lwx x = deserialize(l.item);
        char dest = fitsBackpack(inv, x) ? 'P' : 'B';
        if (dest == 'B' && bankEntries(body) >= 1990) {
            reply(pso, false, "Your backpack and your bank are both full.");
            return;
        }
        Buy p = new Buy();
        p.id = nextId++;
        p.st = P;
        p.lid = l.id;
        p.m = m;
        p.name = who(body);
        p.amt = l.price;
        p.dest = dest;
        p.at = System.currentTimeMillis();
        p.bef = countLoose(body, l.res, l.qty);
        p.run = RUN;
        Integer sess = session.get(m);
        p.sess = sess == null ? 0 : sess.intValue();
        Listing nl = copy(l);
        nl.busy = p.id;
        write(rec(p), rec(nl));
        buk made;
        try {
            made = materialize(x, dest == 'P' ? inv : bank);
            if (dest == 'P' && inv.cda() && bankEntries(body) < 1990) {   // too heavy for the backpack: into the bank instead
                inv.it(made.getGUID());
                made = materialize(x, bank);
                dest = 'B';
                Buy np = copy(p);
                np.dest = 'B';
                write(rec(np));
                p = np;
            }
        } catch (Throwable t) {
            log("purchase #" + l.id + " by M=" + m + ": the item could not be created: " + t);
            voidBuy(p.id, "item creation failed: " + t);
            reply(pso, false, "The purchase failed - nothing was taken.");
            return;
        }
        if (!bank.ccY().aU(gold(), (int) l.price)) {
            (dest == 'P' ? inv : bank).it(made.getGUID());
            voidBuy(p.id, "the gold could not be taken from the bank");
            reply(pso, false, "The gold could not be taken from your bank - nothing was bought.");
            return;
        }
        save(body, 'P', p.id, null);
        reply(pso, true, "Buying " + l.qty + "x " + l.rname + " ...");
    }

    /** room in the backpack by item count (the weight is checked after the item is created: gxu overweight -> bank) */
    static boolean fitsBackpack(gxu inv, lwx x) {
        try {
            return inv.ccW().aoX().size() < 1990 && !inv.cda();
        } catch (Throwable t) {
            return true;
        }
    }

    /** !ah bid <id> <amount> */
    static void bid(jis pso, beo body, String[] a) throws Exception {
        Listing l = open(a, pso);
        if (l == null) return;
        int m = body.getGUID().getObjectSpaceGUID();
        long amt = num(a, 2, -1);
        long min = l.hb > 0 ? l.hb + Math.max(1, (long) Math.ceil(l.hb * bidStepPct / 100.0)) : l.start;
        String why = null;
        if (l.kind != 'A') why = "That listing is Buy Now only.";
        else if (l.seller == m) why = "That is your own listing.";
        else if (amt < min) why = "The lowest bid now is " + min + " gold.";
        else if (amt > maxPrice) why = "That bid is too high.";
        else if (l.price > 0 && amt >= l.price) why = "That is the buyout price or more - use Buy Now.";
        else if (DfBank.goldTotal(body) < amt) why = "You need " + amt + " gold in your bank (you have " + DfBank.goldTotal(body) + ").";
        else if (busy(m)) why = "The Auction House is still saving your last change - try again in a moment.";
        else if (!DfBank.ensureLiveGold(body, amt, true)) why = "Gold is being moved from your other bank tabs - try again in a moment.";   // [bank tabs rev 3]
        gxu bank = bank(body);
        if (why == null && bank == null) why = "Your bank is not available right now.";
        if (why != null) {
            reply(pso, false, why);
            return;
        }
        Bid b = new Bid();
        b.id = nextId++;
        b.st = P;
        b.lid = l.id;
        b.m = m;
        b.name = who(body);
        b.amt = amt;
        b.bef = totalGold(body);
        b.at = System.currentTimeMillis();
        b.run = RUN;
        Integer sess = session.get(m);
        b.sess = sess == null ? 0 : sess.intValue();
        Listing nl = copy(l);
        nl.busy = b.id;
        write(rec(b), rec(nl));
        if (!bank.ccY().aU(gold(), (int) amt)) {
            voidBid(b.id, "the gold could not be taken from the bank");
            reply(pso, false, "The gold could not be taken from your bank - no bid.");
            return;
        }
        save(body, 'B', b.id, null);
        reply(pso, true, "Bidding " + amt + " gold on " + l.rname + " ...");
    }

    /** !ah cancel <id>: the seller's own listing without bids; the item goes back to his bank */
    static void cancelOwn(jis pso, beo body, String[] a) throws Exception {
        Listing l = open(a, pso);
        if (l == null) return;
        int m = body.getGUID().getObjectSpaceGUID();
        if (l.seller != m) {
            reply(pso, false, "That is not your listing.");
            return;
        }
        if (l.hbid != 0) {
            reply(pso, false, "That auction has bids and can no longer be cancelled.");
            return;
        }
        cancel(l, "the seller");
        reply(pso, true, "Cancelled. " + l.qty + "x " + l.rname + " goes back to your bank (the listing fee is kept).");
        poke(m);
    }

    /** !ah mine: my listings (active + recent), my bids, deliveries waiting */
    static void mine(jis pso, beo body) {
        int m = body.getGUID().getObjectSpaceGUID();
        long now = System.currentTimeMillis();
        List<Listing> mine = new ArrayList<Listing>();
        for (Listing l : listings.values()) if (l.seller == m && l.st != V) mine.add(l);
        Collections.sort(mine, new Comparator<Listing>() {
            public int compare(Listing x, Listing y) {
                boolean ax = x.st == A || x.st == P, ay = y.st == A || y.st == P;
                if (ax != ay) return ax ? -1 : 1;
                return cmp(y.created, x.created);
            }
        });
        machine(pso, "mine begin " + bankGold(body) + "|" + mineCount(m) + "|" + maxListings);
        int n = 0;
        for (Listing l : mine) {
            if (n++ >= 40) break;
            machine(pso, "my L|" + l.id + "|" + l.res + "|" + clean(l.rname) + "|" + l.qty + "|" + l.st + "|" + Math.max(0, (l.ends - now) / 1000) + "|" + l.kind + "|"
                    + l.price + "|" + (l.hb > 0 ? l.hb : l.start) + "|" + l.bids + "|" + l.sold + "|" + clean(l.bname));
        }
        n = 0;
        List<Bid> bl = new ArrayList<Bid>();
        for (Bid b : bids.values()) if (b.m == m && b.st != V) bl.add(b);
        for (int i = bl.size() - 1; i >= 0 && n < 30; i--, n++) {
            Bid b = bl.get(i);
            Listing l = listings.get(Long.valueOf(b.lid));
            boolean winning = l != null && l.hbid == b.id && l.st == A;
            machine(pso, "my B|" + b.id + "|" + b.lid + "|" + (l == null ? 0 : l.res) + "|" + clean(l == null ? "?" : l.rname) + "|" + b.amt + "|" + b.st + "|"
                    + (l == null ? 0 : Math.max(0, (l.ends - now) / 1000)) + "|" + (winning ? 1 : 0) + "|" + (l == null ? 0 : l.hb));
        }
        n = 0;
        for (Delivery x : deliveries.values()) {
            if (x.m != m || x.st == D || n++ >= 30) continue;
            machine(pso, "my D|" + x.id + "|" + x.kind + "|" + (x.kind == 'G' ? x.amt + " gold" : x.qty + "x " + clean(x.rname)) + "|" + x.st + "|" + clean(x.why));
        }
        machine(pso, "mine end");
    }

    // ------------------------------------------------------------------ TEST DATA: seed listings / bids / price history (GM)
    //
    // "!ahgm seed <n>": the GM's own character lists n generated items, one at a time, through the NORMAL path (the item is created
    // in his backpack, then sell(): journal intent, fee from his bank, item out, save, commit). Listings are marked seed=1 and get a
    // random part of their duration already used. Prices = the game's base cost (cex.acZ, what vendors pay) x 1.6-3.2 x quantity.
    // A 7-day seed price history (Sale seed=1) is written for every item type planned. "!ahgm seedbids <n>": the GM's character bids
    // (normal path, gold from his bank) on n seed auctions of other sellers. "!ahgm unseed": every active seed listing is cancelled the
    // normal way (item back to its seller's bank, high bid back to the bidder) and the seed history is dropped (journal record Z).

    static final java.util.Random RND = new java.util.Random();
    static boolean seeding;

    static final class Job {
        beo body;
        int m;
        boolean bids;
        final List<long[]> steps = new ArrayList<long[]>();   // seed: {res, qty, kind, p1, p2, hours}; bids: {listing id}
        int done, failed;
        long lastAt;
    }

    static final List<Job> jobs = new ArrayList<Job>();

    /** {root resource, weight, min stack, max stack} - the categories the seed draws from */
    static final Object[][] SEED_CATS = {
        {"r_Weapons", 22, 1, 1}, {"r_Apparel", 22, 1, 1}, {"r_Materials", 22, 10, 100}, {"r_Consumables", 10, 1, 10},
        {"r_Ammo", 8, 50, 500}, {"r_Figurines", 6, 1, 1}, {"r_Tools", 5, 1, 1}, {"r_Fish", 2, 5, 40}, {"r_Skinning Items", 2, 5, 40},
        {"r_Misc Loot", 1, 1, 20}};

    static void leaves(dux t, fcv at, List<Integer> out, int depth) {
        if (depth > 12) return;
        for (fcv c = t.d(at); c != null; c = t.e(c)) {
            if (t.d(c) == null) out.add(Integer.valueOf(c.getType()));
            else leaves(t, c, out, depth + 1);
        }
    }

    static String planSeed(beo body, int n) throws IOException {
        int m = body.getGUID().getObjectSpaceGUID();
        for (Job j : jobs) if (j.m == m) return "A seed job of yours is still running (" + j.done + " of " + j.steps.size() + ").";
        dux t = hsj.bvJ();
        int wsum = 0;
        for (Object[] c : SEED_CATS) wsum += ((Integer) c[1]).intValue();
        Job job = new Job();
        job.body = body;
        job.m = m;
        List<String> hist = new ArrayList<String>();
        StringBuilder per = new StringBuilder();
        long now = System.currentTimeMillis();
        for (Object[] c : SEED_CATS) {
            fcv root = t.hv((String) c[0]);
            if (root == null) continue;
            List<Integer> pool = new ArrayList<Integer>();
            leaves(t, root, pool, 0);
            Collections.shuffle(pool, RND);
            int want = Math.max(1, Math.round(n * ((Integer) c[1]).intValue() / (float) wsum)), got = 0;
            for (int i = 0; i < pool.size() && got < want; i++) {
                int res = pool.get(i).intValue();
                String nm = t.getName(res);
                boolean ammo = "r_Ammo".equals(c[0]);   // arrow types are named r_Arrow_01 ... in the game data
                if (nm == null || (!ammo && (name(res).indexOf('_') >= 0 || nm.matches(".*[0-9].*"))) || unsellable(res) != null) continue;   // no internal / numbered types
                fcv f = t.pi(res);
                if (!(f instanceof cex) || ((cex) f).acZ() <= 0f) continue;
                cex def = (cex) f;
                try {
                    if (factory().E(res, true) == null) continue;
                } catch (Throwable e) {
                    continue;
                }
                int lo = ((Integer) c[2]).intValue(), hi = ((Integer) c[3]).intValue();
                int qty = def.zu() ? lo + RND.nextInt(Math.max(1, hi - lo + 1)) : 1;
                if (def.zu() && qty >= 50) qty = qty / 10 * 10;
                long unit = Math.max(1, Math.round(def.acZ() * (1.6 + RND.nextDouble() * 1.6)));
                long total = Math.min(maxPrice / 2, Math.max(2, unit * qty));
                boolean auction = RND.nextInt(10) < 4;
                long p1 = auction ? Math.max(1, Math.round(total * (0.5 + RND.nextDouble() * 0.3))) : total;
                long p2 = auction && RND.nextBoolean() ? Math.max(p1 + 1, Math.round(total * (1.1 + RND.nextDouble() * 0.3))) : 0;
                int h = hours[RND.nextInt(hours.length)];
                job.steps.add(new long[]{res, qty, auction ? 'A' : 'B', p1, p2, h});
                got++;
                int k = 3 + RND.nextInt(10);   // past sales of this item over the last 7 days
                for (int s = 0; s < k; s++) {
                    Sale x = new Sale();
                    x.res = res;
                    x.qty = qty;
                    x.price = Math.max(1, Math.round(unit * qty * (0.75 + RND.nextDouble() * 0.5)));
                    x.at = now - (long) (RND.nextDouble() * 7 * 86400000L);
                    x.lid = -1;
                    x.seed = 1;
                    hist.add(rec(x));
                }
            }
            per.append(per.length() > 0 ? ", " : "").append(((String) c[0]).substring(2)).append(' ').append(got);
        }
        Collections.shuffle(job.steps, RND);
        if (!hist.isEmpty()) write(hist.toArray(new String[hist.size()]));
        jobs.add(job);
        audit("SEED by " + who(body) + " (M=" + m + "): " + job.steps.size() + " listings planned (" + per + "), " + hist.size() + " SEED history sales (marked seed=1)");
        return "Seeding " + job.steps.size() + " listings as " + who(body) + " (" + per + ") and " + hist.size() + " past sales.";
    }

    static String planBids(beo body, int n) {
        int m = body.getGUID().getObjectSpaceGUID();
        for (Job j : jobs) if (j.m == m) return "A seed job of yours is still running.";
        List<Listing> pool = new ArrayList<Listing>();
        for (Listing l : listings.values()) if (l.seed == 1 && l.st == A && l.kind == 'A' && l.seller != m && l.hbr != m) pool.add(l);
        Collections.shuffle(pool, RND);
        Job job = new Job();
        job.body = body;
        job.m = m;
        job.bids = true;
        for (int i = 0; i < pool.size() && i < n; i++) job.steps.add(new long[]{pool.get(i).id});
        jobs.add(job);
        audit("SEEDBIDS by " + who(body) + " (M=" + m + "): " + job.steps.size() + " bids planned");
        return "Bidding on " + job.steps.size() + " seed auctions as " + who(body) + ".";
    }

    static void seedTick() {
        long now = System.currentTimeMillis();
        for (Iterator<Job> it = jobs.iterator(); it.hasNext();) {
            Job j = it.next();
            jis pso = pso(j.body);
            boolean gone;
            try {
                gone = pso == null || j.body.aty() == null;
            } catch (Throwable t) {
                gone = true;
            }
            if (gone || j.done + j.failed >= j.steps.size()) {
                it.remove();
                audit((j.bids ? "SEEDBIDS" : "SEED") + " finished for M=" + j.m + ": " + j.done + " done, " + j.failed + " failed" + (gone ? " (character left)" : ""));
                if (pso != null) DfChatCommands.say(pso, "Seeding finished: " + j.done + " done, " + j.failed + " failed.", false);
                continue;
            }
            if (busy(j.m) || now - j.lastAt < 250) continue;
            j.lastAt = now;
            long[] s = j.steps.get(j.done + j.failed);
            long before = nextId;
            try {
                seeding = true;
                if (j.bids) {
                    Listing l = listings.get(Long.valueOf(s[0]));
                    if (l == null || l.st != A || l.busy != 0) {
                        j.failed++;
                        continue;
                    }
                    long min = l.hb > 0 ? l.hb + Math.max(1, (long) Math.ceil(l.hb * bidStepPct / 100.0)) : l.start;
                    long amt = Math.round(min * (1.0 + RND.nextDouble() * 0.15));
                    if (l.price > 0 && amt >= l.price) amt = min;
                    if (l.price > 0 && amt >= l.price) {
                        j.failed++;
                        continue;
                    }
                    bid(pso, j.body, new String[]{"bid", String.valueOf(l.id), String.valueOf(amt)});
                } else {
                    gxu inv = pack(j.body);
                    lwx x = new lwx();
                    x.lzY = hsj.bvJ().getName((int) s[0]);
                    x.jW = (int) s[1];
                    x.jZ = new dsy[0];
                    x.cRu = true;
                    buk b = materialize(x, inv);
                    SFGUID g = b.getGUID();
                    City city = cities.get(RND.nextInt(cities.size()));
                    sell(pso, j.body, new String[]{"sell", g.getObjectSpaceGUID() + "." + g.getObjectGUID(), String.valueOf((char) s[2]), String.valueOf(s[3]),
                        String.valueOf(s[4]), String.valueOf(s[5])}, city);
                    Listing made = listings.get(Long.valueOf(before));
                    if (made == null || made.st != P) {
                        try {
                            inv.it(g);   // the listing was refused: the generated item goes away again
                        } catch (Throwable t) {
                            log("seed: could not remove refused item " + g + ": " + t);
                        }
                    }
                }
                if (nextId > before) j.done++;
                else j.failed++;
            } catch (Throwable t) {
                j.failed++;
                log("seed step failed: " + t);
            } finally {
                seeding = false;
            }
        }
    }

    static String unseed(String actor) throws IOException {
        jobs.clear();
        int cancelled = 0, busyLeft = 0;
        for (Listing l : new ArrayList<Listing>(listings.values())) {
            if (l.seed != 1 || l.st != A) continue;
            if (l.busy != 0) {
                busyLeft++;
                continue;
            }
            cancel(l, "unseed by " + actor);
            cancelled++;
        }
        int hist = 0;
        for (Sale s : sales) if (s.seed == 1) hist++;
        write("Z\tunseed=sales");
        audit("UNSEED by " + actor + ": " + cancelled + " seed listings cancelled (items / bids back to their owners' banks), " + hist + " seed history sales removed"
                + (busyLeft > 0 ? ", " + busyLeft + " busy (run again)" : ""));
        return "Unseeded: " + cancelled + " listings cancelled (items and bids go back to their owners' banks), " + hist + " seed sales removed"
                + (busyLeft > 0 ? "; " + busyLeft + " were busy - run !ahgm unseed again" : "") + ".";
    }

    // ------------------------------------------------------------------ GM tools

    static void gm(DfChatCommands.Ctx c) throws Exception {
        if (!loaded) tick0();
        String sub = c.args.length == 0 ? "status" : c.args[0].toLowerCase();
        String actor = c.pso.kQ();
        if (sub.equals("status")) {
            c.say(report());
            for (City k : cities) c.say(String.format(Locale.ROOT, "  %s: %s at [%.1f, %.1f, %.1f]", k.key, k.npcName(), k.x, k.y, k.z));
            c.say("  journal " + new File(dir(), "ledger.log").getAbsolutePath() + ", audit " + new File(dir(), "audit.log").getName());
        } else if (sub.equals("list")) {
            String who = rest(c.args, 1).toLowerCase();
            int n = 0;
            for (Listing l : listings.values()) {
                if (l.st != A && l.st != P) continue;
                if (who.length() > 0 && !l.sname.toLowerCase().equals(who)) continue;
                if (n++ >= 25) {
                    c.say("... (more)");
                    break;
                }
                c.say(gmLine(l));
            }
            if (n == 0) c.say("No active listings" + (who.length() > 0 ? " of " + who : "") + ".");
        } else if (sub.equals("show")) {
            Listing l = listings.get(Long.valueOf(num(c.args, 1, -1)));
            if (l == null) c.error("No listing #" + (c.args.length > 1 ? c.args[1] : "?"));
            else {
                c.say(gmLine(l));
                for (Bid b : bids.values()) if (b.lid == l.id) c.say("  bid #" + b.id + " " + b.name + " " + b.amt + " [" + b.st + "] " + TS.format(new Date(b.at)));
            }
        } else if (sub.equals("cancel") || sub.equals("return")) {
            Listing l = listings.get(Long.valueOf(num(c.args, 1, -1)));
            if (l == null || l.st != A) c.error("No active listing #" + (c.args.length > 1 ? c.args[1] : "?") + ".");
            else if (l.busy != 0) c.error("Listing #" + l.id + " has a purchase / bid being saved - try again in a moment.");
            else {
                String why = rest(c.args, 2);
                cancel(l, "GM " + actor + (why.length() > 0 ? ": " + why : ""));
                tell(l.seller, "A GM cancelled your listing of " + l.qty + "x " + l.rname + ". It goes back to your bank.");
                c.say("Cancelled #" + l.id + ": the item goes back to " + l.sname + "'s bank" + (l.hbid != 0 ? ", the high bid back to " + l.hbn : "") + ".");
            }
        } else if (sub.equals("deliveries")) {
            String who = rest(c.args, 1).toLowerCase();
            int n = 0;
            for (Delivery x : deliveries.values()) {
                if (x.st == D || (who.length() > 0 && !x.name.toLowerCase().equals(who))) continue;
                if (n++ >= 25) break;
                c.say("#" + x.id + " " + x.name + " (M=" + x.m + ") " + (x.kind == 'G' ? x.amt + " gold" : x.qty + "x " + x.rname) + " [" + x.st + "] " + x.why);
            }
            if (n == 0) c.say("No deliveries waiting.");
        } else if (sub.equals("log")) {
            int n = (int) Math.max(1, Math.min(40, num(c.args, 1, 15)));
            for (String l : tail(new File(dir(), "audit.log"), n)) c.say(l);
        } else if (sub.equals("npc") || sub.equals("stand")) {
            // [market stand 2026-10-31] both move the city's auctioneer (stand or NPC, whichever look is configured) to the GM:
            // position = his feet, rotation = his facing (the stand's counter / the NPC faces where he looks) + optional degrees
            City k = c.args.length > 1 ? cityByName(c.args[1]) : null;
            beo body = DfChatCommands.body(c.pso);
            SFVector3 p = body == null ? null : pos(body);
            if (k == null || c.args.length < 3 || !c.args[2].equalsIgnoreCase("here") || p == null) {
                c.error("Usage: !ahgm " + sub + " <sanguine|ymirstear|shoal|redmoon|charybdis|flamingskull> here [turn degrees]");
                return;
            }
            float yaw = k.rot;
            try {
                yaw = body.bu().getRotation().bPc();
            } catch (Throwable t) {
                log("GM facing: " + t);
            }
            if (c.args.length > 3) {
                try {
                    yaw += (float) Math.toRadians(Double.parseDouble(c.args[3]));
                } catch (NumberFormatException e) {
                    c.error("turn degrees must be a number, e.g. !ahgm " + sub + " " + k.key + " here 180");
                    return;
                }
            }
            yaw = (float) Math.atan2(Math.sin(yaw), Math.cos(yaw));
            k.x = p.x;
            k.y = p.y;
            k.z = p.z;
            k.rot = yaw;
            saveCityPosition(k);
            int removed = despawn(k);
            Object vm = jej.gcl.br(bvd.cWF);
            if (vm instanceof esw) spawn((esw) vm, k);
            k.spawned = true;
            npcRescanAt = System.currentTimeMillis() + 3000;   // the range check finds the new auctioneer
            String what = npcLook ? "auctioneer" : "Auction House stand";
            audit("GM " + actor + " moved the " + what + " of " + k.name + String.format(Locale.ROOT, " to [%.1f, %.1f, %.1f] facing %.0f deg", p.x, p.y, p.z,
                    Math.toDegrees(yaw)));
            c.say("Saved. The " + what + " of " + k.name + " stands here now, facing where you look"
                    + (removed > 0 ? " (the old one was removed)." : "."));
        } else if (sub.equals("seed") || sub.equals("seedbids")) {
            beo body = DfChatCommands.body(c.pso);
            if (body == null) return;
            int n = (int) Math.max(1, Math.min(300, num(c.args, 1, 50)));
            c.say(sub.equals("seed") ? planSeed(body, n) : planBids(body, n));
        } else if (sub.equals("unseed")) {
            c.say(unseed(actor));
        } else if (sub.equals("test") && TEST_HOOKS && c.args.length > 1) {
            testNext = c.args[1].toLowerCase();
            c.say("TEST: the next change will " + testNext);
        } else c.error("Usage: " + GM_DETAILS[0]);
    }

    static String gmLine(Listing l) {
        long left = Math.max(0, (l.ends - System.currentTimeMillis()) / 60000);
        return "#" + l.id + " [" + l.st + "] " + l.qty + "x " + l.rname + " by " + l.sname + " (M=" + l.seller + ") " + (l.kind == 'B' ? "buy now " + l.price
                : "auction " + (l.hb > 0 ? "bid " + l.hb + " by " + l.hbn : "start " + l.start) + (l.price > 0 ? ", buyout " + l.price : "")) + ", " + left + " min left, " + l.city;
    }

    static List<String> tail(File f, int n) {
        List<String> all = new ArrayList<String>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                String l;
                while ((l = r.readLine()) != null) {
                    all.add(l);
                    if (all.size() > n) all.remove(0);
                }
            } finally {
                r.close();
            }
        } catch (IOException e) {
            all.add("audit.log: " + e);
        }
        return all;
    }

    public static String report() {
        return "auction: " + (broken ? "BROKEN " : enabled ? "" : "CLOSED ") + "listings active " + count(A) + ", pending " + count(P) + "; listed " + listed + ", sold "
                + sold + ", bids " + bidsPlaced + ", delivered " + delivered + ", refused " + refused + ", recovered " + recovered + "; saves waiting " + txns.size()
                + ", deliveries waiting " + pendingDeliveries();
    }
}
