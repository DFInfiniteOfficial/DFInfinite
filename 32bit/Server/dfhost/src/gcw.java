/*
 * Decompiled with CFR 0.152 (Source/java_1048debug/gcw.java), SERVER-SIDE override.
 * [parity validation 2026-10-29, notes/parity_validation.md] gcw.bbk() is the game's pump of every message that arrived from the
 * network (SFObjectSpaceManager polls it each tick; cze.amu -> SFJNStub.recvMessages -> dfhost.HostBridge). The only change: the batch
 * goes through DfInteractGuard.filter, which drops client requests that act on another player's objects or claim a position /
 * static object the server does not see (switches -Ddfhost.validate.*, see DfInteractGuard). Same class on every host type; the
 * filter only looks at messages from client nodes, which only a GameLogic receives.
 */
import spenefett.gamelogic.message.SFMessageBase;

public class gcw
extends ahn {
    @Override
    public int fa() {
        return 217;
    }

    public SFMessageBase[] bbk() {
        SFMessageBase[] sFMessageBaseArray = this.axp.amu();
        return DfInteractGuard.filter(sFMessageBaseArray);
    }
}
