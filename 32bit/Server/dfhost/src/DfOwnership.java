/*
 * [audit3 W0-C 2026-10-27, closes L1-03, L1-04; hardens L1-05] "The source client must own the target" for every request our relays
 * take off the delivery path (chat commands, recalls / release, unstuck, city build rights, map sharing, voice, portal interrupts).
 *
 * Before, a relay ran a request for the DESTINATION player: a 2316 cmt "!give ..." addressed to an online GM's object ran with the
 * GM's access level, a 4617 cgs CODE_RELEASE addressed to a knocked-down player released (and fully looted) him, an unstuck moved
 * someone else. The legitimate path always has src = the player's own client node (the client's record, or the gld's forward
 * md.a(2316/4617, c.cC(), ffj.mu) which keeps the client's GUID as the source), so the rule never trips for real play.
 *
 * GameLogic (mode 9): deny(message) - Guid.node(message.cC()) must be the client node of the player the message is addressed to.
 *   That node is jis.uD() (the "ano" the LoginManager sets from cyr.NodeID at login, euz.a(SFGUID, SFGUID, cyr) -> jis.du), and as a
 *   cross-check the node of jis.kP() (the client's SystemOSGUID (C, 50 + jF(S), 0), jis.V at login; ClientSession.systemOsGuid()
 *   on the Frontend is the same formula). The first lookups are logged with both values.
 * gld (mode 10): denyChat(cmt, record) - the chat client record found for c.cC() must be the one of that node (its SystemOSGUID /
 *   chat client GUID on the same node); true by construction once the Frontend drops src-spoofed records (W0-A), checked anyway.
 * -Ddfhost.ownership=false switches the rule off (old behaviour).
 */
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public final class DfOwnership {
    public static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("dfhost.ownership", "true"));
    static int checked = 0, denied = 0, logged = 0;

    private DfOwnership() {
    }

    /** The client node (>= 1024) of the player whose PSO this is, or 0 when he has none (logged out, NPC). */
    public static int clientNodeOf(jis pso) {
        if (pso == null) return 0;
        int a = 0, b = 0;
        SFGUID sys = null;
        try {
            a = pso.uD();
        } catch (Throwable e) {
            // keep 0
        }
        try {
            sys = pso.kP();
            b = sys == null ? 0 : sys.getNodeID();
        } catch (Throwable e) {
            // keep 0
        }
        if (logged < 8) {
            logged++;
            log("client node of " + name(pso) + ": jis.uD() = " + a + ", jis.kP() = " + sys + (a >= 1024 && b >= 1024 && a != b ? " (DIFFERENT)" : ""));
        }
        return pickClientNode(a, b);
    }

    /** jis.uD() wins when it is a client node, else the node of jis.kP(), else 0 (unit-tested). */
    static int pickClientNode(int uD, int sysNode) {
        if (uD >= 1024) return uD;
        return sysNode >= 1024 ? sysNode : 0;
    }

    /** The rule: a request from client node srcNode may act on a player whose client node is targetClientNode (unit-tested). */
    static boolean owns(int srcNode, int targetClientNode) {
        return srcNode >= 1024 && srcNode == targetClientNode;
    }

    /** The PSO behind a GUID that names a PSO (node, M, 50) or a player object. */
    static jis psoOf(SFGUID g) {
        if (g == null || jej.gcl == null) return null;
        kof o = jej.gcl.br(g);
        if (o instanceof jis) return (jis) o;
        if (o instanceof beo) return ((beo) o).Kw();
        return null;
    }

    /**
     * GameLogic: null when the message's source client owns the player it is addressed to; otherwise the refusal line
     * ("&lt;what&gt;: DENIED (not owner) src=... dst=..."). A chat line addressed to a chat server on this node (standalone layouts)
     * is checked like the gld's forward ({@link #denyChat}).
     */
    public static String deny(Object message, String what) {
        if (!ENABLED) return null;
        checked++;
        if (!(message instanceof SFMessageBase)) return refuse(what, "not a message: " + message);
        SFMessageBase m = (SFMessageBase) message;
        return denyGuids(m.cC(), m.alC(), what, message);
    }

    /** Same rule for a (source, destination) pair (dfhost.PortalRelay keeps only the GUIDs). */
    public static String denyGuids(SFGUID src, SFGUID dst, String what) {
        if (!ENABLED) return null;
        checked++;
        return denyGuids(src, dst, what, null);
    }

    private static String denyGuids(SFGUID src, SFGUID dst, String what, Object message) {
        int sn = src == null ? 0 : src.getNodeID();
        jis pso = psoOf(dst);
        if (pso == null && message instanceof cmt) return denyChat(message, chatRecord((cmt) message), what);
        int cn = clientNodeOf(pso);
        if (owns(sn, cn)) return null;
        return refuse(what, "src=" + src + " (node " + sn + ") dst=" + dst + " (" + (pso == null ? "no player" : name(pso) + ", client node " + cn) + ")");
    }

    /** gld: the chat client record (ffj) the chat server keeps for the cmt's source node, or null. */
    static Object chatRecord(cmt c) {
        java.util.Map clients = DfRecall.chatClients();
        return clients == null || c.cC() == null ? null : clients.get(bvd.i(bvd.cXO, c.cC().getNodeID()));
    }

    /** gld: {@link #denyChat} with the chat server's own record for the line's source node (dfhost relays, mode 10). */
    public static String denyChatLine(Object message, String what) {
        if (!ENABLED) return null;
        checked++;
        if (!(message instanceof cmt)) return refuse(what, "not a chat line: " + message);
        return denyChat(message, chatRecord((cmt) message), what);
    }

    /** gld: null when {@code record} (an ffj) is the chat client of the cmt's own source node; else the refusal line. */
    public static String denyChat(Object message, Object record, String what) {
        if (!ENABLED) return null;
        if (!(message instanceof cmt)) return refuse(what, "not a chat line: " + message);
        cmt c = (cmt) message;
        int sn = c.cC() == null ? 0 : c.cC().getNodeID();
        if (!(record instanceof ffj)) return refuse(what, "src=" + c.cC() + ": no chat client record for node " + sn);
        ffj f = (ffj) record;
        int rn = f.HV != null ? f.HV.getNodeID() : f.cOJ != null ? f.cOJ.getNodeID() : 0;
        if (owns(sn, rn)) return null;
        return refuse(what, "src=" + c.cC() + " (node " + sn + ") but the chat client record is node " + rn + " (" + f.HV + ")");
    }

    private static String refuse(String what, String detail) {
        denied++;
        return what + ": DENIED (not owner) " + detail;
    }

    static String name(jis pso) {
        try {
            return pso.kQ() + " " + pso.getGUID();
        } catch (Throwable e) {
            return String.valueOf(pso);
        }
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("ownership: " + s);
        } catch (Throwable e) {
            // not on a host
        }
    }

    public static String report() {
        return "ownership: checked=" + checked + " denied=" + denied + (ENABLED ? "" : " (OFF, -Ddfhost.ownership=false)");
    }
}
