/*
 * [audit3 W0-C 2026-10-27] Unit test of two pure predicates: DfOwnership.owns / pickClientNode ("may a request from client node S act
 * on the player whose client node is T") and the GM-spawn stamp (DfGmSpawn.macOf / stampMatches / hmac: stamped values accepted,
 * tampered ones rejected). Synthetic numbers only; nothing is sent anywhere.
 * java -Ddfhost.gmSpawnKeyFile=<file> -Ddfhost.log=<scratch log> -cp "scratch;Source/server_host/classes;Build/All/test1048.jar" DfOwnershipStampTest
 */
public final class DfOwnershipStampTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    public static void main(String[] args) {
        System.out.println("== ownership predicate");
        check("own client node owns its player", DfOwnership.owns(1030, 1030));
        check("another client node does not", !DfOwnership.owns(1031, 1030));
        check("a player with no client node (0) is owned by nobody", !DfOwnership.owns(1030, 0));
        check("a server node owns no player", !DfOwnership.owns(300, 300));
        check("src 0 owns nothing", !DfOwnership.owns(0, 0));
        check("client node: uD() wins when it is a client node", DfOwnership.pickClientNode(1030, 1031) == 1030);
        check("client node: the kP() node when uD() is 0", DfOwnership.pickClientNode(0, 1031) == 1031);
        check("client node: 0 when neither is a client node", DfOwnership.pickClientNode(0, 300) == 0);

        System.out.println("== gm-spawn requester (server-side GM check)");
        check("own client, GM 15 allowed", DfGmSpawn.requesterAllowed(1030, 1030, 15));
        check("own client, Admin 16 allowed", DfGmSpawn.requesterAllowed(1030, 1030, 16));
        check("own client, Player 0 refused", !DfGmSpawn.requesterAllowed(1030, 1030, 0));
        check("own client, Support 1 refused", !DfGmSpawn.requesterAllowed(1030, 1030, 1));
        check("another client naming a GM refused", !DfGmSpawn.requesterAllowed(1031, 1030, 16));
        check("client src with no source player refused", !DfGmSpawn.requesterAllowed(1030, 0, -1));
        check("src 0 refused", !DfGmSpawn.requesterAllowed(0, 0, 16));
        check("a server node's own session passes", DfGmSpawn.requesterAllowed(300, 0, -1));

        System.out.println("== gm-spawn stamp");
        int[] w = DfGmSpawn.macOf(102016, true, 5476f, 226f, -3286f, "Goblin Scout");
        check("stamp words are 24-bit", w[0] >= 0 && w[0] < (1 << 24) && w[1] >= 0 && w[1] < (1 << 24));
        check("same values give the same stamp", java.util.Arrays.equals(w, DfGmSpawn.macOf(102016, true, 5476f, 226f, -3286f, "Goblin Scout")));
        check("stamped values accepted", DfGmSpawn.stampMatches(false, (float) w[0], (float) w[1], w));
        check("no stamp (0, 0) rejected", !DfGmSpawn.stampMatches(false, 0f, 0f, w));
        check("ecV = true rejected", !DfGmSpawn.stampMatches(true, (float) w[0], (float) w[1], w));
        check("a stamp word off by one rejected", !DfGmSpawn.stampMatches(false, (float) w[0] + 1, (float) w[1], w));
        check("another type gives another stamp", !java.util.Arrays.equals(w, DfGmSpawn.macOf(102017, true, 5476f, 226f, -3286f, "Goblin Scout")));
        check("another position gives another stamp", !java.util.Arrays.equals(w, DfGmSpawn.macOf(102016, true, 5476.5f, 226f, -3286f, "Goblin Scout")));
        check("another name gives another stamp", !java.util.Arrays.equals(w, DfGmSpawn.macOf(102016, true, 5476f, 226f, -3286f, "Goblin Scouts")));
        try {
            byte[] h = DfGmSpawn.hmac("key".getBytes("UTF-8"), "The quick brown fox jumps over the lazy dog".getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b & 0xff));
            check("HMAC-SHA256 equals the published test vector", sb.toString().equals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8"));
        } catch (Exception e) {
            check("hmac: " + e, false);
        }
        System.out.println("DfOwnershipStampTest: " + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
