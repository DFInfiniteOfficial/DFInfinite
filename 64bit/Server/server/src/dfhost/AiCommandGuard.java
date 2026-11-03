package dfhost;

import java.util.HashSet;
import java.util.Set;

import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

/**
 * [ai-command guard 2026-10-31] The game's ai_* debug commands (SFChatProxyAI) go from the client straight to the targeted
 * monster on the AI node, and the monster (lzi.receiveMessage) runs them without any access check: 13316 = ai_die
 * ("Player wants me to DIE!"). With one client class set for everyone, a patched player client could send it. On an AI node
 * (mode 11) this drops every remote message of a denied type whose source is a client node (node 0 or >= 1024); the game's own
 * server-side senders (GameLogic / AI nodes) are not affected. The AI node has no account levels, so staff are refused too
 * (the admin window's ai_die button stops working; nothing else in the game sends 13316).
 * -Ddfhost.ai.clientDeny=13316[,...] sets the denied types (empty = off).
 *
 * [security pass 2026-11-01] Every ai_* debug message (13312..13329 on the wire: move, rotate, config, befriend, die ...) is in the
 * default list now, and a record the Frontend VOUCHED for (it checked the sender's account level, dfhost.ClientTrust, frame flag
 * FLAG_STAFF_OK; Router marks it) passes: staff keep ai_die and the other ai_* commands, a player's client gets none of them.
 */
public final class AiCommandGuard {
    private AiCommandGuard() { }

    private static final Set<Integer> DENY = new HashSet<Integer>();
    private static int refused = 0;
    static {
        for (String s : System.getProperty("dfhost.ai.clientDeny", "13312,13313,13315,13316,13322,13323,13324,13325,13326,13327,13328,13329").split(",")) {
            s = s.trim();
            if (s.length() > 0) { try { DENY.add(Integer.valueOf(s)); } catch (NumberFormatException ignored) { } }
        }
    }

    /** Router thread: true = consumed (dropped). */
    public static boolean offer(Object o, int runMode) {
        if (runMode != 11 || DENY.isEmpty() || !(o instanceof SFMessageBase)) return false;
        SFMessageBase m = (SFMessageBase) o;
        if (!DENY.contains(m.caC())) return false;
        SFGUID from = m.cC();
        if (from != null && from.getNodeID() != 0 && from.getNodeID() < 1024) return false;
        if (ClientTrust.vouched()) return false;   // [security 2026-11-01] the Frontend checked the sender's account level
        refused++;
        if (refused <= 20 || refused % 100 == 0) HostBridge.hostLog("ai-guard: REFUSED type " + m.caC() + " from " + from + " to " + m.alC() + " (client node, not checked by the Frontend; #" + refused + ")");
        return true;
    }
}
