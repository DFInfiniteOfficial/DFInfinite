/*
 * [fall rescue 2026-10-23, notes/fall_rescue.md] Server-authoritative rescue of players who fell below / through the world,
 * on a GameLogic node. dfhost.FallRescueRelay calls tick() on the game thread every game tick and hands it "!unstuck" requests.
 *
 * Threads: the game thread only takes a SNAPSHOT of every player every dfhost.fallRescue.sampleMs (500): position (the
 * client's movement stream as the GL holds it, player.bu().getPosition()), alive / swimming / mounted, health - and carries
 * out the moves the worker decided. All ground queries and the per-player history run on one daemon worker thread
 * ("dfhost-fall-rescue"), so a terrain tile or navmesh load never stalls a game tick. A snapshot round is dropped when the
 * worker is still busy with the previous one.
 *
 * Detection (worker):
 *   support = highest surface a character can stand on at the player's (x, z) between y - depth (400 m) and y + 1 m:
 *             every terrain layer (cave floors under overhangs), static floors of placed level geometry (houses, bridges,
 *             DUNGEON floors ~2000 m below their entrances), shipped navmeshes (dfhost.services.FallProbe).
 *   grounded (support within 1.5 m under the feet) -> a SAFE sample (kept: the last dfhost.fallRescue.safeKeep, one per
 *             safeEveryMs).
 *   UNDER THE WORLD = no support at all below the feet AND (the terrain top at (x, z) is more than `margin` (3 m) above the
 *             feet, or y < worldFloor (-2700, below every level of zones.xml)).
 *   Rescue when under the world for confirmSeconds (1.5) while still descending at least `descent` (4 m) since it began
 *             (a client in free fall below the world) - or, if stuckSeconds > 0, for that long without descent (off by
 *             default: a legit player standing on client geometry the server does not know must never be moved).
 * Never judged: dead / downed / dying players, swimming or in water, mounted (unless -Ddfhost.fallRescue.mounted=true),
 * the first graceSeconds (8) after login, after any position jump > `jump` m in one sample (GM teleport, recall, portal,
 * respawn - the history is cleared there) and after a rescue; and never while a static level near the point is still
 * loading (answer incomplete).
 * Falling off a cliff is not touched (terrain / floors are under the player all the way down; fall damage stays the game's).
 *
 * Rescue target, in order: the newest SAFE sample within maxSafeDistance (300 m) that still has ground under it (one used
 * for a rescue less than loopSeconds ago is skipped, so a hole at the spot cannot loop), raised by `raise` (0.5 m); the
 * nearest shipped navmesh point within 50 m of the fall (x, z) (searched at the height of the last safe sample, else the
 * terrain top); the top surface at the fall (x, z); the bindstone (kpe.aGL) - also used directly once maxRescues (3)
 * rescues happened in windowSeconds (300). Per player cooldown cooldownSeconds (10); at most globalPerMinute (30) in all.
 * Move = the game's own system teleport (11052 bts TELEPORTING to the session, as DfRecall / DfPortal / death use).
 * Chat to the player + a "[FallRescue] ..." line in the GL host log (old / new position, reason, target kind).
 *
 * "!unstuck" (any chat channel, forwarded by the gld as a 4617 cgs with CODE_UNSTUCK) and the game's own /stuck (4617 cgs
 * s_Stuck, whose server skill is an Empty Function and whose native 1039 unstuck request our host never answered): moves
 * the player to the newest safe sample at least 2 m away, else the nearest navmesh point (not where he stands), else the
 * terrain top when he is under it, else free ground 3-12 m around him, else the bindstone. Alive only, not within
 * unstuck.combatSeconds (20) of losing health, cooldown unstuck.cooldownSeconds (120).
 */
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;
import dfhost.services.FallProbe;

public final class DfFallRescue {
    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.fallRescue", "true"));
    static final long SAMPLE_MS = (long) dbl("sampleMs", 500);
    static final long SAFE_EVERY_MS = (long) dbl("safeEveryMs", 1000);
    static final int SAFE_KEEP = (int) dbl("safeKeep", 6);
    static final float GROUNDED = (float) dbl("grounded", 1.5);
    static final float MARGIN = (float) dbl("margin", 3);
    static final float DEPTH = (float) dbl("depth", 400);
    static final double CONFIRM = dbl("confirmSeconds", 1.5);
    static final float DESCENT = (float) dbl("descent", 4);
    static final double STUCK = dbl("stuckSeconds", 0);
    static final float WORLD_FLOOR = (float) dbl("worldFloor", -2700);
    static final double GRACE = dbl("graceSeconds", 8);
    static final float JUMP = (float) dbl("jump", 60);
    static final float MAX_SAFE_DIST = (float) dbl("maxSafeDistance", 300);
    static final float RAISE = (float) dbl("raise", 0.5);
    static final double COOLDOWN = dbl("cooldownSeconds", 10);
    static final int MAX_RESCUES = (int) dbl("maxRescues", 3);
    static final double WINDOW = dbl("windowSeconds", 300);
    static final double LOOP = dbl("loopSeconds", 60);
    static final boolean MOUNTED = "true".equalsIgnoreCase(System.getProperty("dfhost.fallRescue.mounted", "false"));
    static final int GLOBAL_PER_MIN = (int) dbl("globalPerMinute", 30);
    static final boolean UNSTUCK = !"false".equalsIgnoreCase(System.getProperty("dfhost.fallRescue.unstuck", "true"));
    static final double UNSTUCK_COOLDOWN = dbl("unstuck.cooldownSeconds", 120);
    static final double UNSTUCK_COMBAT = dbl("unstuck.combatSeconds", 20);
    static final boolean VERBOSE = "true".equalsIgnoreCase(System.getProperty("dfhost.fallRescue.verbose", "false"));
    /**
     * [admin tools 2026-10-27] staff movement bypass: a GM (15) / Admin (16) character is never judged or moved by the automatic
     * rescue (an admin flying / fast-moving through terrain on the test client must not be teleported back). !unstuck still works.
     * -Ddfhost.gmMovementBypass=true|false; default ON only on the private x64 stack (-Ddfhost.df64private=1), off elsewhere.
     */
    static final boolean GM_BYPASS = gmBypass();
    static final int GM_LEVEL = (int) dbl("gmLevel", 15);
    static long staffSkipped;

    static boolean gmBypass() {
        String v = System.getProperty("dfhost.gmMovementBypass");
        if (v != null && v.trim().length() > 0) return "true".equalsIgnoreCase(v.trim());
        return "1".equals(System.getProperty("dfhost.df64private"));
    }

    /** 4617 cgs SkillType for "!unstuck" (next to DfRecall's -0x5243000x codes). */
    public static final int CODE_UNSTUCK = -0x52430010;

    static double dbl(String key, double def) {
        try {
            return Double.parseDouble(System.getProperty("dfhost.fallRescue." + key, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** What the game thread hands the worker about one player (no game object is touched by the worker). */
    static final class Snap {
        int m;
        beo player;            // carried back to the game thread only
        float x, y, z, health;
        boolean alive, water, mounted, unstuck, staff;
        int flying;
        String via;
    }

    /** What the worker hands back: a move to carry out, or a line to tell the player. */
    static final class Action {
        beo player;
        int m;
        boolean unstuck, bindstone;
        float fx, fy, fz;      // from
        SFVector3 dest;        // null with bindstone = look it up on the game thread
        String kind, reason, sayText, sayMachine;
        long queued;
    }

    static final class Safe {
        float x, y, z;
        long t;
    }

    /** Worker-thread state of one character. */
    static final class Track {
        int m;
        float x, y, z;
        boolean have;
        long graceUntil;
        long lastSafe;
        final List safes = new ArrayList();   // Safe, oldest first
        long underSince;
        float underY;
        long lastRescue;
        float lrx, lry, lrz;
        final List rescues = new ArrayList();   // Long wall ms
        float health = Float.NaN;
        long lastHurt;
        long lastUnstuck;
        long seen;
    }

    // ---- game thread
    static long nextSample = 0, nextScan = 0;
    static final List players = new ArrayList();   // beo, refreshed every 2 s
    static boolean announced = false;
    static int dropped = 0;
    static final List pendingUnstuck = new ArrayList();   // Snap, game thread only
    static final List deferred = new ArrayList();         // Action waiting for its player to be in the world
    static int loginFixes = 0, tickErrors = 0;
    static final Map loginFixLogged = new HashMap();      // Integer M -> Long last log
    // ---- hand-over (synchronized on LOCK)
    static final Object LOCK = new Object();
    static List inbox = null;                      // the batch the worker should do next
    static final List outbox = new ArrayList();   // Action
    static Thread worker;
    // ---- worker thread
    static final Map tracks = new HashMap();   // Integer M -> Track
    static final List globalRescues = new ArrayList();
    static int samples = 0, undetermined = 0, teleportsSeen = 0, sampleErrors = 0, reportedSamples = 0;
    static long sampleNs = 0, maxBatchNs = 0, batches = 0, nextReport = 0;
    // ---- counters written on the game thread
    static int rescued = 0, refused = 0, unstucks = 0;

    private DfFallRescue() {
    }

    // ------------------------------------------------------------------ entry points (dfhost.FallRescueRelay, game thread)

    /** s_Stuck (the game's /stuck) or our "!unstuck" code. */
    public static boolean isRequestCode(int skill) {
        return skill == CODE_UNSTUCK || (UNSTUCK && skill == arc.aQI);
    }

    /** On the gld: "!unstuck" chat line -> 4617 cgs CODE_UNSTUCK to the player object on its GameLogic (DfRecall.forward's way). */
    public static String forward(Object message) {
        if (!(message instanceof cmt)) return "fallrescue: not a chat line: " + message;
        cmt c = (cmt) message;
        Map clients = DfRecall.chatClients();
        Object f = clients == null || c.cC() == null ? null : clients.get(bvd.i(bvd.cXO, c.cC().getNodeID()));
        if (!(f instanceof ffj) || ((ffj) f).mu == null) return "fallrescue: no chat client record for " + c.cC();
        String own = DfOwnership.denyChat(c, f, "fallrescue");   // [audit3 W0-C L1-04]
        if (own != null) return own;
        Object ccs = jej.gcl.br(bvd.cWb);
        exv md = ((esw) ccs).getMessageDelegator();
        cgs g = (cgs) md.a(4617, c.cC(), ((ffj) f).mu);
        g.SkillType = CODE_UNSTUCK;
        md.w(g);
        return "fallrescue: chat '" + c.dNk.trim() + "' from " + c.cC() + " -> 4617 unstuck to " + ((ffj) f).mu;
    }

    /** On the GameLogic: an unstuck request (4617 cgs) to the player object or the PSO. */
    public static String handle(Object message) {
        if (message instanceof cmt) return forward(message);
        if (!(message instanceof cgs)) return "fallrescue: unexpected " + message;
        // [audit3 W0-C L1-04] unstuck moves the player the request is addressed to: only his own client may ask
        String own = DfOwnership.deny(message, "fallrescue");
        if (own != null) return own;
        cgs g = (cgs) message;
        kof o = jej.gcl == null ? null : jej.gcl.br(g.alC());
        if (o instanceof jis) o = ((jis) o).bQR();
        if (!(o instanceof beo)) return "fallrescue: unstuck target " + g.alC() + " is not a player";
        beo p = (beo) o;
        String via = g.SkillType == arc.aQI ? "/stuck" : "!unstuck";
        jis pso = p.Kw();
        if (pso == null) return "fallrescue: unstuck from a player without PSO";
        if (!UNSTUCK) {
            say(pso, "Unstuck is switched off on this server.", "refused off");
            return "fallrescue: unstuck off";
        }
        Snap s = snap(p);
        if (s == null) {
            say(pso, "Cannot unstick you: your character is not in the world.", "refused no-body");
            return "fallrescue: unstuck refused (no body)";
        }
        if (!s.alive) {
            refused++;
            say(pso, "Cannot unstick you: you are dead or down.", "refused dead");
            return "fallrescue: unstuck refused " + s.m + " dead";
        }
        s.unstuck = true;
        s.via = via;
        pendingUnstuck.add(s);
        return "fallrescue: unstuck request of " + s.m + " via " + via + " queued";
    }

    public static void tick() {
        if (!ENABLED) return;
        try {
            tick0();
        } catch (Throwable e) {   // [hotfix 2026-10-23] never let one round switch the system off
            if (++tickErrors <= 10) log("[FallRescue] round failed: " + e + (tickErrors == 10 ? " (no more of these)" : ""));
        }
    }

    static void tick0() {
        long now = System.currentTimeMillis();
        if (!announced) {
            announced = true;
            log("[FallRescue] on: sample " + SAMPLE_MS + " ms, margin " + MARGIN + " m, depth " + DEPTH + " m, confirm " + CONFIRM + " s with descent >= " + DESCENT
                    + " m, stuck " + (STUCK > 0 ? STUCK + " s" : "off") + ", world floor " + WORLD_FLOOR + ", grace " + GRACE + " s, jump " + JUMP + " m, cooldown " + COOLDOWN
                    + " s, bindstone after " + MAX_RESCUES + " in " + WINDOW + " s, unstuck " + (UNSTUCK ? "on (cooldown " + UNSTUCK_COOLDOWN + " s)" : "off"));
            startWorker();
        }
        Object[] acts = null;
        synchronized (LOCK) {
            if (!outbox.isEmpty()) { acts = outbox.toArray(); outbox.clear(); }
        }
        if (acts != null) for (int i = 0; i < acts.length; i++) deferred.add(acts[i]);
        if (!deferred.isEmpty()) {
            // [hotfix 2026-10-23] one player's move can never switch the whole system off: each one alone, errors logged;
            // a player who is not in the world yet (login / loading limbo: no message delegator) is retried for 60 s
            Object[] d = deferred.toArray();
            deferred.clear();
            for (int i = 0; i < d.length; i++) {
                Action a = (Action) d[i];
                boolean first = a.queued == 0;
                if (first) a.queued = now;
                try {
                    if (!carryOut(a, first)) {
                        if (now - a.queued < 60000L) deferred.add(a);
                        else log("[FallRescue] " + a.m + " still not in the world after 60 s - move dropped (" + a.reason + ")");
                    }
                } catch (Throwable e) {
                    log("[FallRescue] move of " + a.m + " failed: " + e + " - skipped");
                }
            }
        }
        if (now < nextSample && pendingUnstuck.isEmpty()) return;
        List batch = new ArrayList(pendingUnstuck);
        if (now >= nextSample) {
            nextSample = now + SAMPLE_MS;
            scanPlayers(now);   // every round: also the login check of every PSO (saved below the world)
            for (int i = 0; i < players.size(); i++) {
                Snap s = snap((beo) players.get(i));
                if (s != null) batch.add(s);
            }
        }
        if (batch.isEmpty()) return;
        synchronized (LOCK) {
            if (inbox != null) {   // worker still busy: keep the unstuck requests for the next round, drop the samples
                dropped++;
                return;
            }
            inbox = batch;
            LOCK.notifyAll();
        }
        pendingUnstuck.clear();
    }

    // ------------------------------------------------------------------ game thread: players, snapshots, moves

    /** Every player object in this GameLogic: the PSO jis at (node, M, 50) of each object space, its player beo. */
    static void scanPlayers(long now) {
        players.clear();
        if (jej.gcl == null) return;
        try {
            java.lang.reflect.Field f = SFObjectSpaceManager.class.getDeclaredField("aFw");
            f.setAccessible(true);
            Object[] arr = ((List) f.get(jej.gcl)).toArray();
            for (int i = 0; i < arr.length; i++) {
                if (!(arr[i] instanceof guv)) continue;
                SFGUID g = ((guv) arr[i]).getGUID();
                if (g == null) continue;
                kof pso = ((guv) arr[i]).br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 50));
                if (!(pso instanceof jis)) continue;
                try {
                    loginCheck((guv) arr[i], g, (jis) pso, now);
                } catch (Throwable e) {
                    if (++tickErrors <= 10) log("[FallRescue] login check of " + g.getObjectSpaceGUID() + " failed: " + e);
                }
                beo b = ((jis) pso).bQR();
                if (b != null) players.add(b);
            }
        } catch (Throwable e) {
            log("[FallRescue] player scan failed: " + e);
        }
    }

    static Snap snap(beo p) {
        try {
            jis pso = p.Kw();
            if (pso == null || p.bu() == null || p.iH() == null || p.iH().LI() == null) return null;
            SFVector3 pos = p.bu().getPosition();
            if (pos == null || Float.isNaN(pos.x + pos.y + pos.z)) return null;
            keb st = p.iH().LI();
            Snap s = new Snap();
            s.m = pso.getGUID().getObjectSpaceGUID();
            s.player = p;
            s.x = pos.x; s.y = pos.y; s.z = pos.z;
            s.alive = st.isAlive();
            s.water = st.aYH() == 7 || st.bYc() || st.bXH() == 4;
            s.mounted = st.bXY();
            s.flying = st.bXH();
            if (GM_BYPASS) {
                try {
                    Enum lv = pso.bRw();                       // SFPlayerAccessLevelType (DfChatCommands reads it the same way)
                    s.staff = lv != null && lv.ordinal() >= GM_LEVEL;
                } catch (Throwable e) {
                    s.staff = false;
                }
            }
            s.health = health(p);
            return s;
        } catch (Throwable e) {
            return null;
        }
    }

    /** Game thread. False = the player is not in the world yet (login / loading limbo): try again next round. */
    static boolean carryOut(Action a, boolean first) {
        beo p = a.player;
        jis pso = p.Kw();
        if (pso == null) return true;
        if (a.dest == null && !a.bindstone) {   // only a line to tell (refusal)
            if (a.sayText != null || a.sayMachine != null) say(pso, a.sayText, a.sayMachine);
            if (a.unstuck) refused++;
            return true;
        }
        if (p.getMessageDelegator() == null || p.iH() == null) {
            if (first) log("[FallRescue] " + a.m + " is not in the world yet (loading) - move held, retried for 60 s");
            return false;
        }
        keb s = p.iH().LI();
        if (s == null || !s.isAlive()) { log("[FallRescue] " + a.m + " is no longer alive - not moved (" + a.reason + ")"); return true; }
        SFVector3 dest = a.dest;
        if (a.bindstone) {
            String[] kind = new String[1];
            SFVector3 b = bindstone(pso, kind);
            if (b != null) { dest = b; a.kind = kind[0]; }
        }
        if (dest == null) {
            refused++;
            log("[FallRescue] " + a.m + " NO TARGET at " + fmt(a.fx, a.fy, a.fz) + " (" + a.reason + ") - not moved");
            if (a.unstuck) say(pso, "Could not find a safe place to move you to.", "refused no-target");
            return true;
        }
        arw session = p.yg();
        if (session == null) return false;
        bts b = (bts) p.getMessageDelegator().a(11052, p.getGUID(), session.getGUID());
        if (b == null) return false;
        b.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
        // [safe arrival 2026-11-01] a bindstone target: a free spot 2..10 m from the stone; any other target kept unless occupied
        dest = a.bindstone && ("bindstone".equals(a.kind) || "capital".equals(a.kind)) ? DfSafeArrival.bind(dest, a.m, "fall rescue of " + a.m)
                : DfSafeArrival.teleport(dest, a.m, "fall rescue of " + a.m);
        b.Position = dest;
        if (a.unstuck) {
            unstucks++;
            say(pso, "You were moved to a safe place nearby.", "unstuck " + a.kind);
        } else {
            rescued++;
            say(pso, "You fell through the world and were moved back to safety.", "rescued " + a.kind);
        }
        log("[FallRescue] " + (a.unstuck ? "UNSTUCK " : "RESCUE ") + a.m + " from " + fmt(a.fx, a.fy, a.fz) + " to " + fmt(dest.x, dest.y, dest.z) + " target=" + a.kind
                + " reason=" + a.reason + " rescued=" + rescued + " unstuck=" + unstucks);
        ((esw) session).receiveMessage(b);
        return true;
    }

    // ------------------------------------------------------------------ [hotfix 2026-10-23] login with a position below the world

    static boolean badSpawn(SFVector3 v) {
        return v == null || Float.isNaN(v.x + v.y + v.z) || v.y < WORLD_FLOOR || v.y > 5000f;
    }

    /**
     * A character saved below the world (live 2026-10-23: 50002 at y -4000) makes his client load an empty zone forever.
     * The spawn the game uses at login is the PSO's spawn record kpe (jis.bQT() = kpe.cdV(): the logout / teleport spot
     * fvR while the flag fvT is set, else the bindstone spot fvQ). Every round, for every PSO on this node: if that spot is
     * below the world floor, it is replaced by the bindstone spot (not bound: the race capital's player spawn) - in the record, in the session's spawn position (hnd.L,
     * used for the player object at configureCharacterObject) and on the player object; if the world entry 11035 was already
     * sent with the bad spot (the client is stuck loading), it is sent again with the good one.
     */
    static void loginCheck(guv space, SFGUID g, jis pso, long now) {
        kpe k = pso.bRd();
        if (k == null || !k.aGO() || !badSpawn(k.aGM())) return;
        SFVector3 bad = k.aGM();
        SFVector3 bind = k.aGL();
        String spot = "bindstone spot";
        if (badSpawn(bind) || (bind.x == 0f && bind.y == 0f && bind.z == 0f)) {   // not bound: the race capital's player spawn
            String[] where = new String[1];
            try {
                bind = DfRecall.destination(pso, 2, where);
                spot = "capital spawn " + where[0];
            } catch (Throwable e) {
                bind = null;
            }
        }
        if (badSpawn(bind) || (bind.x == 0f && bind.y == 0f && bind.z == 0f)) {
            Long last = (Long) loginFixLogged.get(new Integer(g.getObjectSpaceGUID()));
            if (last == null || now - last.longValue() > 60000L) {
                loginFixLogged.put(new Integer(g.getObjectSpaceGUID()), new Long(now));
                log("[FallRescue] LOGIN-FIX " + g.getObjectSpaceGUID() + " saved at " + fmt(bad.x, bad.y, bad.z) + " below the world, but no valid bindstone spot (" + bind + ") - not fixed");
            }
            return;
        }
        SFVector3 dest = new SFVector3(bind);
        k.aS(dest);
        String what = "spawn record";
        kof so = space.br(new SFGUID(g.getNodeID(), g.getObjectSpaceGUID(), 51));
        if (so instanceof arw) {
            ((arw) so).L(new SFVector3(dest));
            what += ", session";
        }
        beo b = pso.bQR();
        if (b != null && b.bu() instanceof biw) {
            ((biw) b.bu()).setPosition(new SFVector3(dest));
            what += ", player object";
        }
        if (so instanceof hnd && b != null && b.getMessageDelegator() == null) {
            try {
                java.lang.reflect.Field sent = hnd.class.getDeclaredField("iqk");
                sent.setAccessible(true);
                if (sent.getBoolean(so)) {
                    java.lang.reflect.Method c = hnd.class.getDeclaredMethod("c", new Class[] {SFVector3.class, boolean.class});
                    c.setAccessible(true);
                    c.invoke(so, new Object[] {new SFVector3(dest), Boolean.TRUE});
                    what += ", world entry 11035 sent again";
                }
            } catch (Throwable e) {
                what += ", resend failed: " + e;
            }
        }
        loginFixes++;
        log("[FallRescue] LOGIN-FIX " + g.getObjectSpaceGUID() + " saved at " + fmt(bad.x, bad.y, bad.z) + " (below the world) -> " + spot + " " + fmt(dest.x, dest.y, dest.z)
                + " (" + what + ") loginFixes=" + loginFixes);
    }

    static SFVector3 bindstone(jis pso, String[] kind) {
        kpe k = pso == null ? null : pso.bRd();
        SFVector3 b = k == null ? null : k.aGL();
        if (b == null || (b.x == 0f && b.y == 0f && b.z == 0f)) {   // not bound: the race capital's player spawn
            try {
                String[] where = new String[1];
                SFVector3 c = pso == null ? null : DfRecall.destination(pso, 2, where);
                if (c != null) { kind[0] = "capital"; return new SFVector3(c); }
            } catch (Throwable ignored) {
            }
            return null;
        }
        kind[0] = "bindstone";
        return new SFVector3(b);
    }

    // ------------------------------------------------------------------ worker thread

    static synchronized void startWorker() {
        if (worker != null) return;
        worker = new Thread(new Runnable() {
            public void run() {
                workerLoop();
            }
        }, "dfhost-fall-rescue");
        worker.setDaemon(true);
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
    }

    static void workerLoop() {
        while (true) {
            List batch;
            synchronized (LOCK) {
                while (inbox == null) {
                    try {
                        LOCK.wait(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                batch = inbox;
            }
            long t0 = System.nanoTime(), now = System.currentTimeMillis();
            List acts = new ArrayList();
            for (int i = 0; i < batch.size(); i++) {
                Snap s = (Snap) batch.get(i);
                try {
                    Action a = s.unstuck ? unstuck(s, now) : sample(s, now);
                    if (a != null) acts.add(a);
                } catch (Throwable e) {
                    if (++sampleErrors <= 5) log("[FallRescue] sample error for " + s.m + ": " + e + (sampleErrors == 5 ? " (no more of these)" : ""));
                }
            }
            long dt = System.nanoTime() - t0;
            sampleNs += dt;
            if (dt > maxBatchNs) maxBatchNs = dt;
            batches++;
            for (Iterator it = tracks.values().iterator(); it.hasNext();) {
                Track t = (Track) it.next();
                if (now - t.seen > 600000L) it.remove();   // logged out 10 minutes ago
            }
            if (now >= nextReport) {
                if (samples != reportedSamples) log("[FallRescue] status " + report());
                reportedSamples = samples;
                nextReport = now + 600000L;
            }
            synchronized (LOCK) {
                outbox.addAll(acts);
                inbox = null;
            }
        }
    }

    static Track track(Snap s, long now) {
        Integer k = new Integer(s.m);
        Track t = (Track) tracks.get(k);
        if (t == null) {
            t = new Track();
            t.m = s.m;
            t.graceUntil = now + (long) (GRACE * 1000);
            tracks.put(k, t);
        }
        t.seen = now;
        return t;
    }

    static Action sample(Snap s, long now) {
        Track t = track(s, now);
        samples++;
        if (!Float.isNaN(s.health) && !Float.isNaN(t.health) && s.health < t.health - 0.01f) t.lastHurt = now;
        t.health = s.health;
        float x = s.x, y = s.y, z = s.z;
        if (t.have) {
            float dx = x - t.x, dy = y - t.y, dz = z - t.z;
            float horiz = (float) Math.sqrt(dx * dx + dz * dz);
            // a jump: GM teleport, recall, portal, respawn. A free fall below the world moves vertically only, so the
            // vertical part counts only beyond 3x the jump distance (a 60 m/s fall moves 30 m per 0.5 s sample).
            if (horiz > JUMP || Math.abs(dy) > 3 * JUMP) {
                teleportsSeen++;
                if (VERBOSE) log("[FallRescue] " + s.m + " jumped " + fmt(t.x, t.y, t.z) + " -> " + fmt(x, y, z) + ": history cleared, grace " + GRACE + " s");
                t.safes.clear();
                t.underSince = 0;
                t.graceUntil = now + (long) (GRACE * 1000);
            }
        }
        t.x = x; t.y = y; t.z = z; t.have = true;
        if (!s.alive) {   // dead, downed (gank mode), dying, limbo: never judged
            t.underSince = 0;
            t.graceUntil = Math.max(t.graceUntil, now + (long) (GRACE * 1000));
            return null;
        }
        if (s.water || (s.mounted && !MOUNTED)) { t.underSince = 0; return null; }
        if (s.staff) {                     // [admin tools] GM / Admin: flying, speed, noclip on the test client - never moved
            t.underSince = 0;
            t.graceUntil = Math.max(t.graceUntil, now + (long) (GRACE * 1000));   // and a grace after leaving staff mode
            staffSkipped++;
            return null;
        }
        int[] info = new int[2];
        float sup = FallProbe.support(x, y, z, 1.0f, DEPTH, info);
        boolean incomplete = info[1] != 0;
        if (!Float.isNaN(sup) && y - sup <= GROUNDED) {   // standing on something: safe
            t.underSince = 0;
            if (now - t.lastSafe >= SAFE_EVERY_MS) addSafe(t, x, sup, z, now);
            return null;
        }
        if (now < t.graceUntil) return null;
        if (!Float.isNaN(sup)) { t.underSince = 0; return null; }   // something below: falling / jumping / on ground the server does not know, above it
        if (incomplete) { undetermined++; return null; }           // a level near the point is still loading: no judgement
        float top = FallProbe.terrainTop(x, z);
        String why = null;
        if (y < WORLD_FLOOR) why = "below the world floor " + WORLD_FLOOR;
        else if (!Float.isNaN(top) && y < top - MARGIN) why = String.format(java.util.Locale.ROOT, "%.1f m under the terrain (%.1f), nothing below", top - y, top);
        if (why == null) { t.underSince = 0; return null; }
        if (t.underSince == 0) {
            t.underSince = now;
            t.underY = y;
            log("[FallRescue] " + s.m + " under the world at " + fmt(x, y, z) + ": " + why + " (watching; flying mode " + s.flying + ")");
            return null;
        }
        double secs = (now - t.underSince) / 1000.0;
        float drop = t.underY - y;
        boolean falling = secs >= CONFIRM && drop >= DESCENT;
        boolean floor = secs >= CONFIRM && y < WORLD_FLOOR;
        boolean stuck = STUCK > 0 && secs >= STUCK;
        if (!falling && !floor && !stuck) return null;
        if (now - t.lastRescue < (long) (COOLDOWN * 1000)) return null;
        prune(globalRescues, now - 60000L);
        if (globalRescues.size() >= GLOBAL_PER_MIN) {
            if (VERBOSE) log("[FallRescue] global limit " + GLOBAL_PER_MIN + "/min reached - " + s.m + " waits");
            return null;
        }
        String reason = (falling ? "falling" : floor ? "world-floor" : "stuck-under") + String.format(java.util.Locale.ROOT, " %.1f s, dropped %.1f m; ", secs, drop) + why;
        return decide(t, s, reason, now, false);
    }

    static Action decide(Track t, Snap s, String reason, long now, boolean unstuck) {
        Action a = new Action();
        a.player = s.player;
        a.m = s.m;
        a.unstuck = unstuck;
        a.fx = s.x; a.fy = s.y; a.fz = s.z;
        prune(t.rescues, now - (long) (WINDOW * 1000));
        boolean looping = !unstuck && t.rescues.size() >= MAX_RESCUES;
        String[] kind = new String[1];
        SFVector3 dest = looping ? null : target(t, now, unstuck, kind);
        if (dest == null && (looping || kind[0] == null)) { a.bindstone = true; kind[0] = "bindstone"; }
        a.dest = dest;
        a.kind = kind[0];
        a.reason = reason + (looping ? " (loop: " + t.rescues.size() + " rescues in " + (int) WINDOW + " s)" : "");
        if (!unstuck) {
            t.lastRescue = now;
            if (dest != null) { t.lrx = dest.x; t.lry = dest.y; t.lrz = dest.z; }
            t.rescues.add(new Long(now));
            globalRescues.add(new Long(now));
        } else {
            t.lastUnstuck = now;
        }
        t.underSince = 0;
        t.graceUntil = now + (long) (GRACE * 1000);
        t.safes.clear();
        if (dest != null) addSafe(t, dest.x, dest.y - RAISE, dest.z, now);
        t.have = false;   // the teleport itself is not a "jump"
        return a;
    }

    static void addSafe(Track t, float x, float ground, float z, long now) {
        Safe last = t.safes.isEmpty() ? null : (Safe) t.safes.get(t.safes.size() - 1);
        t.lastSafe = now;
        if (last != null && Math.abs(last.x - x) + Math.abs(last.z - z) < 1f && Math.abs(last.y - ground) < 1f) {
            last.t = now;   // standing still: refresh, do not fill the ring with one spot
            return;
        }
        Safe s = new Safe();
        s.x = x; s.y = ground; s.z = z; s.t = now;
        t.safes.add(s);
        while (t.safes.size() > SAFE_KEEP) t.safes.remove(0);
    }

    /** Where to put the player (worker): newest valid safe sample, nearest navmesh point, top surface; null = bindstone. */
    static SFVector3 target(Track t, long now, boolean unstuck, String[] kind) {
        int[] info = new int[2];
        for (int i = t.safes.size() - 1; i >= 0; i--) {
            Safe s = (Safe) t.safes.get(i);
            float dx = s.x - t.x, dz = s.z - t.z;
            float horiz = (float) Math.sqrt(dx * dx + dz * dz);
            if (horiz > MAX_SAFE_DIST) continue;
            if (unstuck && horiz + Math.abs(s.y - t.y) < 2f) continue;   // the spot he is stuck at
            if (now - t.lastRescue < (long) (LOOP * 1000) && Math.abs(s.x - t.lrx) + Math.abs(s.z - t.lrz) < 3f && Math.abs(s.y + RAISE - t.lry) < 3f) continue;
            float g = FallProbe.support(s.x, s.y + 1f, s.z, 1f, 4f, info);
            if (Float.isNaN(g)) {
                if (info[1] == 0) continue;   // ground gone (or the sample was wrong)
                g = s.y;                     // level still loading: the sample was checked when it was taken
            }
            kind[0] = "safe-" + (int) ((now - s.t) / 1000) + "s";
            return new SFVector3(s.x, g + RAISE, s.z);
        }
        float top = FallProbe.terrainTop(t.x, t.z);
        // navmesh search height: where he stands (unstuck), else where he last stood safely (a dungeon floor, not the
        // terrain 2000 m above it), else the terrain top over the fall
        float ref = unstuck ? t.y : !t.safes.isEmpty() ? ((Safe) t.safes.get(t.safes.size() - 1)).y : Float.isNaN(top) ? t.y : top;
        float[] nav = FallProbe.nearestNav(t.x, ref, t.z, 50f);
        if (nav != null && unstuck && Math.abs(nav[0] - t.x) + Math.abs(nav[2] - t.z) + Math.abs(nav[1] - t.y) < 2f) nav = null;   // where he already is
        if (nav != null) {
            kind[0] = "navmesh";
            return new SFVector3(nav[0], nav[1] + RAISE, nav[2]);
        }
        if (unstuck) {   // standing on the surface but wedged: the nearest free ground 3-12 m around him
            if (!Float.isNaN(top) && t.y < top - 1f) {
                kind[0] = "terrain-top";
                return new SFVector3(t.x, top + RAISE, t.z);
            }
            float[] ring = ring(t.x, t.y, t.z, info);
            if (ring != null) {
                kind[0] = "nearby";
                return new SFVector3(ring[0], ring[1] + RAISE, ring[2]);
            }
            return null;
        }
        if (!Float.isNaN(top)) {
            float g = FallProbe.support(t.x, top + 2f, t.z, 0f, 6f, info);
            kind[0] = "terrain-top";
            return new SFVector3(t.x, (Float.isNaN(g) ? top : g) + RAISE, t.z);
        }
        return null;
    }

    /** Ground 3, 6, 9 or 12 m around (x, z), within 3 m of the height y, in 8 directions; the first found, or null. */
    static float[] ring(float x, float y, float z, int[] info) {
        for (int r = 3; r <= 12; r += 3) {
            for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                float px = x + (float) (r * Math.cos(a)), pz = z + (float) (r * Math.sin(a));
                float g = FallProbe.support(px, y + 3f, pz, 0f, 6f, info);
                if (!Float.isNaN(g)) return new float[] {px, g, pz};
            }
        }
        return null;
    }

    /** Worker: an unstuck request (alive was checked on the game thread). */
    static Action unstuck(Snap s, long now) {
        Track t = track(s, now);
        if (!Float.isNaN(s.health) && !Float.isNaN(t.health) && s.health < t.health - 0.01f) t.lastHurt = now;
        t.health = s.health;
        t.x = s.x; t.y = s.y; t.z = s.z;
        long left = t.lastUnstuck + (long) (UNSTUCK_COOLDOWN * 1000) - now;
        if (t.lastUnstuck > 0 && left > 0) return refusal(s, "cooldown " + (left + 999) / 1000, "it is ready again in " + (left + 999) / 1000 + " s");
        if (t.lastHurt > 0 && now - t.lastHurt < (long) (UNSTUCK_COMBAT * 1000))
            return refusal(s, "combat", "you were hurt in the last " + (int) UNSTUCK_COMBAT + " s");
        return decide(t, s, "requested (" + s.via + ")", now, true);
    }

    static Action refusal(Snap s, String code, String why) {
        log("[FallRescue] unstuck refused for " + s.m + ": " + code);
        Action a = new Action();
        a.player = s.player;
        a.m = s.m;
        a.unstuck = true;
        a.sayText = "Cannot unstick you: " + why + ".";
        a.sayMachine = "refused " + code;
        return a;
    }

    // ------------------------------------------------------------------ helpers

    static float health(beo p) {
        try {
            return p.aup().q(352);
        } catch (Throwable e) {
            return Float.NaN;
        }
    }

    static void prune(List l, long before) {
        while (!l.isEmpty() && ((Long) l.get(0)).longValue() < before) l.remove(0);
    }

    static String fmt(float x, float y, float z) {
        return String.format(java.util.Locale.ROOT, "(%.1f, %.1f, %.1f)", x, y, z);
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog(s);   // the host log (GL: data/dfhost_gl_live.log), the file the log watcher reads
        } catch (Throwable e) {
            dkh.c(3, "DfFallRescue", s);
        }
    }

    static void say(jis pso, String text, String machine) {
        try {
            if (text != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns(text)});
            if (machine != null) pso.g(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC, new hbe[]{new lns("[fallrescue] " + machine)});
        } catch (Throwable e) {
            dkh.c(5, "DfFallRescue", "say: " + e);
        }
    }

    public static String report() {
        return "fallrescue: players=" + players.size() + " samples=" + samples + " rescued=" + rescued + " loginFixes=" + loginFixes + " held=" + deferred.size() + " unstuck=" + unstucks + " refused=" + refused
                + " undetermined=" + undetermined + " jumps=" + teleportsSeen + " dropped-rounds=" + dropped + (GM_BYPASS ? " staffBypass=true/" + staffSkipped : "")
                + String.format(java.util.Locale.ROOT, " worker: %.1f us/sample, slowest round %.1f ms (%d rounds)", samples == 0 ? 0.0 : sampleNs / 1000.0 / samples, maxBatchNs / 1e6, batches);
    }
}
