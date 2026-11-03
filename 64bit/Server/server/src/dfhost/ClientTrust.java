package dfhost;

import java.lang.reflect.Method;
import java.util.BitSet;

/**
 * [security pass 2026-11-01, Research/Notes/SECURITY_FIXES_2026-11-01.md] What the cluster may believe about a record a CLIENT sent.
 * Shared by the Frontend (dfhost.frontend.IngressPolicy: decides with the SENDER's account level) and the node hosts
 * (dfhost.cluster.Router, AiCommandGuard: refuse client staff records the Frontend did not vouch for).
 *
 * <b>Staff records.</b> The game's own gates (SFCommandManagerPlayerServer ihx / SFPlayerObjectServer beo.a(bc) /
 * SFPlayerAccessLevelType) check the access level of the player object a command is ADDRESSED to, and a monster body (ihx KB())
 * or a body without a session skips the check; the ai_* debug messages and the direct staff function messages (9234 spawn_resource,
 * 9235 skill_add_all, 9241 addfeature, ...) have no check at all. So the Frontend, which knows the account, decides per record
 * with {@link #staffNeed}: the level the SENDER needs (mirror of the game's gates and of the owner's command_levels table), and
 * forwards a passing record with {@link #FLAG_STAFF_OK} in the node-link frame flags. A node host drops a client-sourced staff
 * record without that flag ({@link #isStaffType}) - so a Frontend in log / off mode or a forged path cannot reach the gates.
 *
 * <b>Server-only records.</b> {@link #isServerOnly}: the persistence manager family (7168..7231: 7185 hib save request, 7186 jkm
 * save reply that DfAuction / DfBank take as proof of a save, ...). No client sends them (every client record type seen in the
 * 2026-10-20..11-01 logs); the Frontend refuses them and a node host drops them when they arrive client-sourced.
 */
public final class ClientTrust {
    private ClientTrust() { }

    /** NodeLink.Frame.flags bit the Frontend sets on a client staff record it checked against the sender's account level. */
    public static final int FLAG_STAFF_OK = 0x40;

    public static final int SUPPORT = 1, GM2 = 2, GM = 15, ADMIN = 16, NEVER = 99;

    /** Need codes that depend on the payload (decoded by the caller). */
    public static final int NEED_GNW = -1, NEED_LGN = -2, NEED_BC = -3;

    /** proxy id -> fixed need (> 0) or a NEED_* code; 0 = not a staff record. */
    private static final int[] NEED = new int[65536];
    private static final BitSet SERVER_ONLY = new BitSet(65536), AI = new BitSet(65536);
    /** proxy id -> java message id for the payload-checked types (bc inner record). */
    private static final int[] PAYLOAD_NEED = new int[65536];
    /** java message id -> need, for the bc inner record (declared before the static block that fills it). */
    private static final java.util.Map<Integer, Integer> MSG_TO_NEED = new java.util.HashMap<Integer, Integer>();

    /** [security pass 2 2026-11-01, SEC-05] proxy ids of the server-internal inventory family (catalog/proxy_table.csv, java id 7936..8191). */
    static final int[] INVENTORY_INTERNAL = {17, 18, 19, 21, 22, 23, 24, 385, 386, 387, 388, 390, 391, 397, 398, 399, 562, 803, 809 /* ikh 7974 */,
            847, 848, 873, 874, 909, 910, 930, 1118, 1119, 1159, 1238, 1239, 1245, 1246, 1247, 1248, 1257, 1259, 1261, 1262,
            1391 /* knv 7993 */, 1392, 1394 /* ceu 7955 */, 1395, 1402, 1435, 1436, 1437, 1579, 1800, 1801};

    static {
        // --- the command message family 16641..16658 (ihx), always addressed to the sender's own player object
        NEED[592] = NEED_LGN;    // lgn 16641 action (revive = action_revive tier, every other ACTION_* Admin)
        NEED[1354] = ADMIN;      // djm 16642 admin (access level changes ...)
        NEED[929] = GM;          // bid 16644 equipment (isGM + MASTER = 15)
        NEED[1352] = NEED_GNW;   // gnw 16645 GameMaster command (FO -> command -> command_levels tier, DfAccessGate.needGnw)
        NEED[1097] = ADMIN;      // fq 16647 print config
        NEED[579] = ADMIN;       // fff 16648 set config
        NEED[1186] = ADMIN;      // jro 16649 set name
        NEED[1099] = ADMIN;      // fmn 16650 set property
        NEED[919] = ADMIN;       // lyf 16651 special effect
        NEED[593] = ADMIN;       // ern 16652 (payload table: Admin)
        NEED[1304] = GM2;        // gxl 16655 engine command (ihx.b: isGM)
        NEED[1311] = GM2;        // nn 16656 engine command (isGM)
        NEED[1312] = GM2;        // kav 16657 engine command (isGM)
        NEED[1717] = ADMIN;      // lpq 16658 create ingredients
        NEED[1376] = NEED_BC;    // bc 11078 system message payload: the inner record's need (beo.a(bc) -> hasMessagePayloadAccess)
        // --- the game's payload table (SFPlayerAccessLevelType.hasMessagePayloadAccess), wrapped in bc or sent straight to an object
        int[][] payload = {
            {774, 5377, ADMIN}, {775, 5379, ADMIN}, {1708, 6162, ADMIN}, {659, 7976, ADMIN}, {1216, 9234, ADMIN} /* spawn_resource */,
            {582, 9237, GM} /* jrk start monster session: DfGmSpawn.SPAWN_LEVEL (15) checks the requester on the GameLogic too */,
            {578, 9241, ADMIN} /* addfeature */, {1489, 10267, ADMIN}, {593, 16652, ADMIN}, {989, 23301, ADMIN}, {990, 23302, ADMIN},
            {641, 4624, GM}, {667, 4626, GM}, {706, 9235, GM} /* skill_add_all */, {994, 10753, GM}, {993, 10754, GM}, {995, 10755, GM},
            {996, 10756, GM}, {997, 10757, GM}, {1576, 13910, GM},
            {1353, 9245, SUPPORT}, {1572, 13908, SUPPORT}, {1574, 13912, SUPPORT},
        };
        for (int[] p : payload) {
            NEED[p[0]] = p[2];
            PAYLOAD_NEED[p[0]] = p[2];
            MSG_TO_NEED.put(p[1], p[2]);
        }
        // --- the ai_* debug commands (SFChatProxyAI -> the monster, lzi.receiveMessage: no access check at all)
        int[] ai = {362 /* yd 13312 */, 1284 /* fhf 13313 */, 363 /* cvy 13315 */, 1285 /* ilj 13316 ai_die */, 1120 /* ah 13322 */,
                1286 /* dag 13323 */, 1287 /* ciy 13324 */, 1329 /* hjz 13325 */, 1330 /* cwq 13326 */, 1350 /* hlk 13327 */,
                1351 /* eof 13328 */, 1465 /* ans 13329 */};
        for (int p : ai) { NEED[p] = GM; AI.set(p); }
        // --- server-only: the persistence manager family 7168..7231 (jwk), no client ever sends one
        int[] persistence = {668, 852, 853, 854, 858, 880, 861, 865, 877, 878, 879, 889, 890, 891, 896, 906, 911, 934 /* hib 7185 */,
                935 /* jkm 7186 save reply */, 916, 917, 918, 925, 949, 1017, 931, 932, 927, 928, 1019, 1095, 639, 658, 508, 511, 678, 679,
                682, 685, 965, 978, 979, 1000, 1003, 1092};
        for (int p : persistence) SERVER_ONLY.set(p);
        // --- [security pass 2 2026-11-01, SEC-05] server-only: the inventory message family 7936..8191 (jnu) EXCEPT the three client
        // requests (389 ctc 7960 move, 561 ivt 7969 split / merge, 1578 cfg 7999 container label) and the staff-checked 659 wf 7976.
        // The rest are the game's own server-side steps (resource credit 7993 knv, item tree 7974 ikh, item creation 7955 ceu, removal /
        // insertion / transfer checks, transaction replies, ...): created by server objects only (MessageDelegator.a(id, this.GUID, ..)),
        // and no client ever sent one (every client record type in the 2026-10-20..11-01 logs; the client builds only ctc / ivt / cfg).
        for (int p : INVENTORY_INTERNAL) SERVER_ONLY.set(p);
        // --- [security pass 2] server-only: the trading storages' own handshake (idp <-> idp, created with the storage's GUID as sender):
        // 1182 jvk 18442 transfer request, 1183 fxz 18443 transfer answer (carries item wrappers that are inserted), 1396 gxj 18444
        SERVER_ONLY.set(1182);
        SERVER_ONLY.set(1183);
        SERVER_ONLY.set(1396);
    }


    /**
     * [security pass 2 2026-11-01, SEC-05] Receiver side (GameLogic, DfInteractGuard): true = a message of the inventory family (java id
     * 7936..8191) that a CLIENT may send: 7960 ctc move, 7969 ivt split / merge, 7999 cfg container label, 7976 wf (staff-checked at the
     * Frontend + Router). Every other family member from a client node is refused.
     */
    public static boolean clientInventoryRequest(int javaMessageId) {
        return javaMessageId == 7960 || javaMessageId == 7969 || javaMessageId == 7999 || javaMessageId == 7976;
    }

    public static boolean inventoryFamily(int javaMessageId) {
        return javaMessageId >= 7936 && javaMessageId <= 8191;
    }

    /**
     * [security pass 2 2026-11-01] Receiver side (GameLogic, DfInteractGuard): true = a message no client may send - the inventory
     * family's server steps (see {@link #clientInventoryRequest}) and the trading storages' handshake 18442 jvk / 18443 fxz / 18444 gxj.
     */
    public static boolean serverOnlyMessage(int javaMessageId) {
        if (inventoryFamily(javaMessageId)) return !clientInventoryRequest(javaMessageId);
        return javaMessageId == 18442 || javaMessageId == 18443 || javaMessageId == 18444;
    }


    /** true = a record type whose effect must be authorised by the sender's account level. */
    public static boolean isStaffType(int proxyId) {
        return proxyId >= 0 && proxyId < 65536 && NEED[proxyId] != 0;
    }

    /** true = an ai_* debug command (to a monster). */
    public static boolean isAiType(int proxyId) {
        return proxyId >= 0 && proxyId < 65536 && AI.get(proxyId);
    }

    /** true = a cluster-internal record no client may send (persistence family). */
    public static boolean isServerOnly(int proxyId) {
        return proxyId >= 0 && proxyId < 65536 && SERVER_ONLY.get(proxyId);
    }

    /** true = staff command addressed to the sender's own player object (the command family and bc); ai_* go to a monster. */
    public static boolean mustTargetOwnSpace(int proxyId) {
        int n = isStaffType(proxyId) ? NEED[proxyId] : 0;
        if (n == NEED_GNW || n == NEED_LGN || n == NEED_BC) return true;
        return proxyId == 1354 || proxyId == 929 || proxyId == 1097 || proxyId == 579 || proxyId == 1186 || proxyId == 1099
                || proxyId == 919 || proxyId == 1304 || proxyId == 1311 || proxyId == 1312 || proxyId == 1717;
    }

    /** The raw need entry (fixed level, or a NEED_* code that needs the payload). */
    public static int rawNeed(int proxyId) {
        return isStaffType(proxyId) ? NEED[proxyId] : 0;
    }

    /** Need of a bc 11078 by its inner record's java message id; NEVER for anything the game's payload table does not list. */
    public static int bcInnerNeed(int javaMessageId) {
        Integer n = MSG_TO_NEED.get(javaMessageId);
        return n == null ? NEVER : n.intValue();
    }

    // ------------------------------------------------------------------ command_levels (DfAccessGate / DfCommandLevels, default package)

    private static Method needGnw, needAction, effective;
    private static boolean looked;

    private static synchronized void look() {
        if (looked) return;
        looked = true;
        try { needGnw = Class.forName("DfAccessGate").getMethod("needGnw", int.class, boolean.class); } catch (Throwable ignored) { }
        try { needAction = Class.forName("DfAccessGate").getMethod("needAction", int.class); } catch (Throwable ignored) { }
        try { effective = Class.forName("DfCommandLevels").getMethod("effective", String.class, int.class); } catch (Throwable ignored) { }
    }

    /** gnw 16645: the level FO (+ the kick/ban flag) needs = the game server's DfAccessGate.needGnw; GM when that is unavailable. */
    public static int gnwNeed(int fo, boolean flag) {
        look();
        try { if (needGnw != null) return ((Integer) needGnw.invoke(null, fo, flag)).intValue(); } catch (Throwable ignored) { }
        return GM;
    }

    /** lgn 16641: DfAccessGate.needAction (revive 10 = action_revive tier, else Admin); Admin when unavailable. */
    public static int lgnNeed(int code) {
        look();
        try { if (needAction != null) return ((Integer) needAction.invoke(null, code)).intValue(); } catch (Throwable ignored) { }
        return ADMIN;
    }

    /** ai_die's tier from the command table (GM by default). */
    public static int aiNeed(int proxyId) {
        if (proxyId != 1285) return GM;
        look();
        try { if (effective != null) return ((Integer) effective.invoke(null, "ai_die", GM)).intValue(); } catch (Throwable ignored) { }
        return GM;
    }

    // ------------------------------------------------------------------ node side: the Frontend vouched for the record being delivered

    private static final ThreadLocal<Boolean> VOUCHED = new ThreadLocal<Boolean>();

    /** Router: marks the record now being handed to HostBridge.deliverFromRemote as staff-checked by the Frontend. */
    public static void setVouched(boolean v) {
        if (v) VOUCHED.set(Boolean.TRUE); else VOUCHED.remove();
    }

    public static boolean vouched() {
        return VOUCHED.get() != null;
    }

    /** Client node (0 = none, 1024..65500). */
    public static boolean isClientNode(int node) {
        return node == 0 || (node >= 1024 && node <= 65500);
    }
}
