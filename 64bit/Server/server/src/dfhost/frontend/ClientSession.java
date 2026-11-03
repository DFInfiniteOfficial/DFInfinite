package dfhost.frontend;

import java.util.concurrent.CountDownLatch;

import dfhost.net.ServerSideHandshake;

/** One authenticated client connection as the Frontend sees it (node C, account, character, home node). */
public final class ClientSession {
    public enum State {
        /** 269 sent, 2008 held back until the gld answers. */
        WAIT_GLD,
        /** 2008 sent; cmq not (yet) sent. */
        SETUP_SENT,
        /** 258 cmq{dMP=true} sent to the gld. */
        CONNECTED,
        CLOSED
    }

    public final ServerSideHandshake conn;
    public final int nodeId;
    public final AccountStore.Account account;
    /** M as the client was started with (lobby u32 @0x08 = 2007 @0x40); 0 = creation mode. */
    public final int lobbyCharacterId;
    public final int accessLevel;
    public final long createdAt = System.currentTimeMillis();

    public volatile int characterId;
    public volatile int serverNode = -1;
    public volatile State state = State.WAIT_GLD;
    public volatile boolean cmqConnectSent;
    public volatile boolean cmqDisconnectSent;
    public volatile boolean bnaSeen;
    public volatile long recordsIn, recordsOut;
    /** [revive fix 2026-10-23, notes/revive_fix.md] logout guard: when the client asked to log out (11023 jep) / whether an 11024 wr reached it since. */
    public volatile long logoutAskedAt;
    public volatile boolean logoutAnswered;
    /** [multi-character 2026-10-23] when the 262 evo went to the gld (0 = none) / whether a 263 akj or 265 fjo came back. */
    public volatile long createSentAt;
    public volatile boolean createAnswered;
    /** [audit3 W0-A 2026-10-27] client records refused by the ingress filter (IngressPolicy) in this session. */
    volatile int ingressRefused;
    /** [security pass 2026-11-01] position reports refused (never closes the session). */
    volatile int movementRefused;
    final MovementClock movementClock = new MovementClock();

    final CountDownLatch gldAnswer = new CountDownLatch(1);
    volatile int answeredServerNode = -1;
    volatile long gldAnsweredAt;

    ClientSession(ServerSideHandshake conn, int nodeId, AccountStore.Account account, int characterId, int accessLevel) {
        this.conn = conn;
        this.nodeId = nodeId;
        this.account = account;
        this.lobbyCharacterId = characterId;
        this.characterId = characterId;
        this.accessLevel = accessLevel;
    }

    /** The client's system object space GUID cUM = (C, 50 + jF(S), 0) (login_sequence 1.2). */
    public long systemOsGuid() {
        return Guid.make(nodeId, 50 + Guid.osOffset(serverNode), 0);
    }

    public String toString() {
        return "client node" + nodeId + " ('" + account.name + "' gP=" + account.accountId + " M=" + characterId + " S="
                + serverNode + " " + state + ")";
    }
}
