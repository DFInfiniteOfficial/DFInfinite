/*
 * [tradesave 2026-10-30, Source/notes/parity_tradesave.md] Server (GameLogic) helper for the idp override (SFStorageObjectTrading).
 *
 * A completed player-to-player trade changes two characters' inventories (gf, storage category 54) in memory and the game saved
 * NEITHER (1.0 had no per-change character save: only logout hnd.lq and clan creation ifa.a(gwv) send 7185, plus the periodic
 * save-all). So: A trades with B, A logs out (A saved with the trade), the server crashes before B's logout / the next save-all ->
 * B restarts as before the trade: gold / items duplicated or lost.
 *
 * Fix: when the host's trading storage sees both transfers confirmed (idp.a(kvq), both cQg), ask the persistence manager for the
 * game's own single-character save of BOTH characters, back to back: 7185 hib{M, ibR=true (character gf + skill extensions, as
 * the logout save), ibS=false} to bvd.cEh - exactly what hnd.lq sends at logout (jwk.a(hib) -> jsf SAVE_ONE_CHARACTER; jwk
 * forwards to the right node and serializes saves of one character itself). The reply (7186 jkm) goes to the trading storage,
 * which ignores it (esw default) - never to the player session object, whose 7186 handler finishes a LOGOUT.
 *
 * Throttle (a trade spam must not hammer the storage): one save per character per -Ddfhost.trade.saveMinMs (default 1000) and at
 * most -Ddfhost.trade.savePerSec (default 20) saves per second on this node. A save that is throttled stays pending and goes out
 * with the next trade completion on this node once allowed; the periodic save-all (300 s) remains the backstop.
 *
 * -Ddfhost.trade.saveBoth=false = the original behaviour (no save on trade completion).
 *
 * [tradesave2 2026-10-30] The same window for two more cross-owner moves, through the same throttled saves:
 *  - a player's corpse looted (by anyone): arw.bw(true) (player death, hnd.CJ) records corpse -> victim M; when an item move between
 *    the corpse's inventory and a character's inventory completes (cid 7960 move / k 7969 split, a(true)), both the victim and the
 *    looter are saved. Without it: looter logs out (saved), crash -> the victim restarts with the gear = duplicate.
 *  - clan bank deposit / withdraw: the bank items live in the clan object (w.ah, asd.java:143, storage CLAN), saved only at clan
 *    creation and save-all. When a move between a clan bank (bfv) inventory and a character completes, the character (7185) and the
 *    clan (7193 gpq -> ilz, the game's own clan save, as ifa.a(gwv)) are saved.
 *  Dropped items: 1.0 has no ground drop - a "drop" (7960 without target) removes the item into the PSO's RemovedItems list (jis.H,
 *  300 s, only for the owner's own corpse), so nobody else can pick it up; nothing to fix.
 *  -Ddfhost.move.saveBoth=false = the original behaviour for these moves (the trade keeps its own switch).
 *
 * [security pass 2026-11-01, SEC-04, Research/Notes/SECURITY_FIXES_2026-11-01.md] Deferred saves no longer wait for the next trade:
 * {@link #tick} (GameLogic game thread, from dfhost.ChatCommandRelay like DfAuction / DfBank) drains them every
 * -Ddfhost.trade.drainMs (default 500) as soon as the throttle allows. Every character save now carries a request id (1.5e9..) and
 * is sent with the city manager bvd.cXs as sender, so its 7186 reply comes back through DfAuction's save-reply path (server-node
 * senders only) to {@link #onAck}: an error reply re-queues the save; no reply within 15 s = asked again (6 tries, then logged as
 * UNSAVED - the 300 s save-all and the logout save remain the backstop). A character no longer online needs no deferred save: his
 * logout save (hnd.lq, after the trade) has it. NOT done: one durable transaction over both characters - the game's persistence
 * manager (jwk -> jsf SAVE_ONE_CHARACTER) writes one character per operation; a crash between the two writes can still restore one
 * side only (window: the two back-to-back saves, normally milliseconds).
 */
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import spenefett.util.SFGUID;

public final class DfTradeSave {
    private DfTradeSave() { }

    public static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.trade.saveBoth", "true"));
    public static final boolean MOVES = !"false".equalsIgnoreCase(System.getProperty("dfhost.move.saveBoth", "true"));
    private static final long MIN_MS = Math.max(0L, Long.getLong("dfhost.trade.saveMinMs", 1000L).longValue());
    private static final int PER_SEC = Math.max(1, Integer.getInteger("dfhost.trade.savePerSec", 20).intValue());

    // game thread only (idp messages)
    private static final Map<Integer, Long> lastSave = new LinkedHashMap<Integer, Long>();
    private static final Map<Integer, Boolean> pending = new LinkedHashMap<Integer, Boolean>();
    private static final Map<Object, Long> clanLast = new java.util.WeakHashMap<Object, Long>();
    private static final Map<Object, Boolean> clanPending = new java.util.WeakHashMap<Object, Boolean>();
    private static final Map<Object, Integer> corpseVictim = new java.util.WeakHashMap<Object, Integer>();
    private static long moves = 0L, clanSaves = 0L;
    private static boolean announcedMoves = false;
    private static long windowStart = 0L;
    private static int windowCount = 0;
    private static long trades = 0L, saves = 0L, deferred = 0L;
    private static boolean announced = false;

    // [security 2026-11-01, SEC-04] periodic drain + save replies (game thread)
    private static final long DRAIN_MS = Math.max(50L, Long.getLong("dfhost.trade.drainMs", 500L).longValue());
    private static final int MAX_TRIES = 6;
    private static exv lastMd;
    private static SFGUID lastFrom;
    private static long nextDrain = 0L, acked = 0L, failed = 0L, retried = 0L, unsaved = 0L, dropped = 0L;
    private static int nextBu = 1500000000;
    /** bu -> {M, sentAt, tries} of a character save waiting for its 7186 reply */
    private static final Map<Integer, long[]> inFlight = new LinkedHashMap<Integer, long[]>();
    private static final Map<Integer, Integer> tries = new java.util.HashMap<Integer, Integer>();

    private static boolean isCharacter(int m) {
        return m >= 50000 && m < 0x100000;
    }

    /** Called by the host idp when both trade transfers are confirmed. hostInv / partInv = the two characters' inventories (os = M). */
    public static void tradeCompleted(exv md, SFGUID from, SFGUID hostInv, SFGUID partInv) {
        if (!ENABLED || md == null || from == null) return;
        try {
            if (!announced) {
                announced = true;
                dkh.c(4, "DfTradeSave", "[tradesave] save both characters on trade completion: ON (minMs " + MIN_MS + ", perSec " + PER_SEC + ")");
            }
            if (!hip.bqD()) return;   // only where the logout save uses 7185 too (GameLogic modes)
            trades++;
            lastMd = md;
            lastFrom = from;
            long now = System.currentTimeMillis();
            flushPending(md, from, now);
            int a = hostInv == null ? -1 : hostInv.getObjectSpaceGUID();
            int b = partInv == null ? -1 : partInv.getObjectSpaceGUID();
            String ra = request(md, from, a, now), rb = b == a ? "same" : request(md, from, b, now);
            dkh.c(4, "DfTradeSave", "[tradesave] trade completed: M=" + a + " " + ra + ", M=" + b + " " + rb
                    + " (trades " + trades + ", saves " + saves + ", deferred " + deferred + ", pending " + pending.size() + ")");
        } catch (Throwable t) {
            dkh.c(5, "DfTradeSave", "[tradesave] save request failed: " + t);
        }
    }

    private static String request(exv md, SFGUID from, int m, long now) {
        if (!isCharacter(m)) return "not a character";
        Long last = lastSave.get(m);
        if ((last != null && now - last.longValue() < MIN_MS) || !budget(now)) {
            if (pending.put(m, Boolean.TRUE) == null) deferred++;
            return "deferred";
        }
        send(md, from, m, now);
        return "save requested";
    }

    private static void flushPending(exv md, SFGUID from, long now) {
        for (Iterator<Integer> it = pending.keySet().iterator(); it.hasNext();) {
            int m = it.next().intValue();
            Long last = lastSave.get(m);
            if (last != null && now - last.longValue() < MIN_MS) continue;
            if (!budget(now)) return;
            it.remove();
            send(md, from, m, now);
            dkh.c(4, "DfTradeSave", "[tradesave] deferred save of M=" + m + " requested");
        }
        for (Iterator<Object> it = clanPending.keySet().iterator(); it.hasNext();) {
            Object clan = it.next();
            Long last = clanLast.get(clan);
            if (last != null && now - last.longValue() < MIN_MS) continue;
            if (!budget(now)) return;
            it.remove();
            sendClan(md, from, clan, now);
            dkh.c(4, "DfTradeSave", "[tradesave] deferred clan save requested");
        }
    }

    // ------------------------------------------------------------------ [tradesave2] corpse loot, clan bank

    /** arw.bw(true): a player's corpse was created for character M (the victim). */
    public static void corpseCreated(Object corpse, int m) {
        if (corpse != null && isCharacter(m)) corpseVictim.put(corpse, Integer.valueOf(m));
    }

    private static Object owner(exv md, SFGUID inv) {
        if (inv == null) return null;
        try {
            Object k = md.aKm().bkz().br(inv);
            return k instanceof kna ? ((kna) k).aKg() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** cid / k a(true): an item move or split between inventory src and inventory dst completed. */
    public static void itemMoved(exv md, SFGUID from, SFGUID src, SFGUID dst) {
        if (!MOVES || md == null || from == null || src == null || dst == null || src.equals(dst)) return;
        try {
            Object so = owner(md, src), dO = owner(md, dst);
            Object special = so instanceof duc || so instanceof bfv ? so : dO instanceof duc || dO instanceof bfv ? dO : null;
            if (special == null || !hip.bqD()) return;
            SFGUID charInv = special == so ? dst : src;
            int m = charInv.getObjectSpaceGUID();
            long now = System.currentTimeMillis();
            if (!announcedMoves) {
                announcedMoves = true;
                dkh.c(4, "DfTradeSave", "[tradesave] save both owners on corpse loot / clan bank moves: ON");
            }
            moves++;
            lastMd = md;
            lastFrom = from;
            flushPending(md, from, now);
            if (special instanceof duc) {
                Integer v = corpseVictim.get(special);
                if (v == null) return;   // not a player's corpse (monster) or created before this class ran
                String rv = request(md, from, v.intValue(), now), rm = m == v.intValue() ? "same" : request(md, from, m, now);
                dkh.c(4, "DfTradeSave", "[tradesave] corpse loot: victim M=" + v + " " + rv + ", M=" + m + " " + rm + " (moves " + moves + ", saves " + saves + ")");
            } else {
                Object clan = ((bfv) special).Lz();
                String rm = request(md, from, m, now), rc;
                if (clan == null) rc = "no clan";
                else {
                    Long last = clanLast.get(clan);
                    if ((last != null && now - last.longValue() < MIN_MS) || !budget(now)) { clanPending.put(clan, Boolean.TRUE); deferred++; rc = "deferred"; }
                    else { sendClan(md, from, clan, now); rc = "save requested"; }
                }
                dkh.c(4, "DfTradeSave", "[tradesave] clan bank move: M=" + m + " " + rm + ", clan " + (clan == null ? "-" : ((asd) clan).getGUID()) + " " + rc + " (moves " + moves + ", clan saves " + clanSaves + ")");
            }
        } catch (Throwable t) {
            dkh.c(5, "DfTradeSave", "[tradesave] move save failed: " + t);
        }
    }

    private static void sendClan(exv md, SFGUID from, Object clan, long now) {
        windowCount++;
        clanSaves++;
        clanLast.put(clan, now);
        gpq g = (gpq) md.a(7193, from, ((asd) clan).getGUID());   // the clan's own save (ilz.mh: w incl. the bank items, components, conquest)
        g.hxu = false;
        md.y(g);
    }

    private static boolean budget(long now) {
        if (now - windowStart >= 1000L) { windowStart = now; windowCount = 0; }
        return windowCount < PER_SEC;
    }

    // ------------------------------------------------------------------ [security 2026-11-01, SEC-04] drain, replies, retries

    /** Game thread, every GameLogic tick (ChatCommandRelay): deferred saves out as soon as the throttle allows; unanswered saves again. */
    public static void tick() {
        if (lastMd == null) return;
        long now = System.currentTimeMillis();
        if (now < nextDrain) return;
        nextDrain = now + DRAIN_MS;
        try {
            if (!inFlight.isEmpty()) {
                java.util.List<Integer> late = new java.util.ArrayList<Integer>();
                for (Map.Entry<Integer, long[]> e : inFlight.entrySet()) if (now - e.getValue()[1] > 15000L) late.add(e.getKey());
                for (Integer bu : late) {
                    long[] f = inFlight.remove(bu);
                    int m = (int) f[0];
                    if (f[2] >= MAX_TRIES) {
                        unsaved++;
                        tries.remove(m);
                        dkh.c(5, "DfTradeSave", "[tradesave] UNSAVED: no reply to " + f[2] + " save requests for M=" + m + " (the logout save / 300 s save-all remain)");
                        continue;
                    }
                    retried++;
                    tries.put(m, Integer.valueOf((int) f[2]));
                    if (pending.put(m, Boolean.TRUE) == null) deferred++;
                    dkh.c(4, "DfTradeSave", "[tradesave] no save reply for M=" + m + " after 15 s - asking again (try " + (f[2] + 1) + ")");
                }
            }
            if (pending.isEmpty() && clanPending.isEmpty()) return;
            Map<Integer, beo> on = DfAuction.bodies();
            for (Iterator<Integer> it = pending.keySet().iterator(); it.hasNext();) {
                Integer m = it.next();
                if (!on.isEmpty() && !on.containsKey(m)) {   // logged out since: his logout save came after the trade
                    it.remove();
                    tries.remove(m);
                    dropped++;
                    dkh.c(4, "DfTradeSave", "[tradesave] deferred save of M=" + m + " dropped: the character logged out (logout save)");
                }
            }
            flushPending(lastMd, lastFrom, now);
        } catch (Throwable t) {
            dkh.c(5, "DfTradeSave", "[tradesave] tick: " + t);
        }
    }

    /** DfAuction.onAck (after DfBank): a 7186 reply to one of our character saves (server-node sender, checked there). True = ours. */
    public static boolean onAck(int bu, String error) {
        long[] f = inFlight.remove(Integer.valueOf(bu));
        if (f == null) return false;
        int m = (int) f[0];
        if (error != null) {
            failed++;
            tries.put(m, Integer.valueOf((int) f[2]));
            if (f[2] >= MAX_TRIES) {
                unsaved++;
                tries.remove(m);
                dkh.c(5, "DfTradeSave", "[tradesave] UNSAVED: save of M=" + m + " failed " + f[2] + " times (" + error + ")");
                return true;
            }
            if (pending.put(m, Boolean.TRUE) == null) deferred++;
            dkh.c(5, "DfTradeSave", "[tradesave] save of M=" + m + " failed: " + error + " - queued again");
            return true;
        }
        acked++;
        tries.remove(m);
        dkh.c(4, "DfTradeSave", "[tradesave] save of M=" + m + " confirmed (" + (System.currentTimeMillis() - f[1]) + " ms, try " + f[2] + ")");
        return true;
    }

    public static String report() {
        return "tradesave: trades " + trades + ", moves " + moves + ", saves " + saves + " (confirmed " + acked + ", failed " + failed + ", retried " + retried
                + ", unsaved " + unsaved + "), deferred " + deferred + ", pending " + pending.size() + ", waiting for a reply " + inFlight.size()
                + ", dropped at logout " + dropped;
    }

    private static void send(exv md, SFGUID from, int m, long now) {
        windowCount++;
        saves++;
        lastSave.remove(m);
        lastSave.put(m, now);
        if (lastSave.size() > 4096) {   // forget the oldest entries (insertion order = save order)
            Iterator<Integer> it = lastSave.keySet().iterator();
            for (int i = 0; i < 1024 && it.hasNext(); i++) { it.next(); it.remove(); }
        }
        // [security 2026-11-01, SEC-04] sender = the city manager bvd.cXs + a request id: the reply reaches onAck (via DfAuction's save-reply
        // path, which only believes server-node senders); before, it went to the trading storage, which ignored it (no failure handling)
        SFGUID sender = bvd.cXs != null ? bvd.cXs : from;
        int bu = 0;
        if (bvd.cXs != null) {
            bu = nextBu++;
            if (nextBu > 2000000000) nextBu = 1500000000;
            Integer t = tries.get(m);
            inFlight.put(Integer.valueOf(bu), new long[]{m, now, (t == null ? 0 : t.intValue()) + 1});
        }
        hib h = (hib) md.a(7185, sender, bvd.cEh);
        h.M = m;
        h.ibR = true;    // character gf + skill extensions (as the logout save)
        h.ibS = false;
        if (bu != 0) h.j(bu);
        md.d(h);
    }
}
