/*
 * Decompiled with CFR 0.152.
 * [safe arrival 2026-11-01] exr = SFTeleportToPlayerFO (/gm_teleport_to_player, gnw FO 4). The decompile, unchanged except the
 * arrival: the target player's position goes through DfSafeArrival.teleport - the GM lands on a free spot next to him (within
 * 4 m, clear line), not inside him.
 */
import spenefett.gamelogic.framework.clientcontrol.SFSessionObjectPlayer$LimboStates;
import spenefett.gamelogic.framework.object.functionobject.SFFunctionConstants$FunctionObjectTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public class exr
extends epa {
    private beo aFg = null;

    public exr() {
        this.fuB = SFFunctionConstants$FunctionObjectTypes.TELEPORT_TO_PLAYER;
    }

    @Override
    public final void a(int n2, ayz ayz2) {
        assert (ayz2 != null);
        avg avg2 = (avg)ayz2;
        if (avg2.cV == null) {
            dkh.c(5, "SFTeleportToPlayerFO", "doFunction() PlayerName is null.");
            this.aAC();
            return;
        }
        this.aFg = (beo)this.br(ayz2.TargetObjectGUID);
        if (this.aFg == null) {
            dkh.c(5, "SFTeleportToPlayerFO", "doFunction() TargetObject " + ayz2.TargetObjectGUID + " was not found.");
            this.aAC();
            return;
        }
        if (hip.bqA()) {
            if (!knm.kBK) {
                dkh.c(5, "SFTeleportToPlayerFO", "doFunction() Admin commands are currently disabled in standalone.");
                this.aAC();
                return;
            }
            lh lh2 = (lh)this.MessageDelegator.a(5639, this.GUID, this.GUID);
            lh2.kT = this.aFg.Kw().getGUID();
            this.MessageDelegator.w(lh2);
            return;
        }
        lh lh3 = (lh)this.MessageDelegator.a(5639, this.GUID, bvd.cWf);
        lh3.rH = avg2.cV;
        this.MessageDelegator.w(lh3);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 1028: {
                this.a((djh)sFMessageBase);
                break;
            }
            case 5636: {
                this.a((apm)sFMessageBase);
                break;
            }
            case 5639: {
                this.a((lh)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    private void a(apm apm2) {
        assert (apm2 != null);
        if (apm2.bp == null) {
            dkh.c(5, "SFTeleportToPlayerFO", "handleObjectInfoGUIDResponseMessage() MeshObjectGUID is null.");
            this.aAC();
            return;
        }
        djh djh2 = (djh)this.MessageDelegator.a(1028, this.GUID, apm2.bp);
        djh2.jse = true;
        this.MessageDelegator.w(djh2);
    }

    private void a(lh lh2) {
        if (lh2.kT == null) {
            dkh.c(5, "SFTeleportToPlayerFO", "handleObjectInfoNameLookupMessage() PSOGUID is null.");
            this.aAC();
            return;
        }
        ggn ggn2 = (ggn)this.MessageDelegator.a(5635, this.GUID, lh2.kT);
        ggn2.aNN = 2;
        this.MessageDelegator.w(ggn2);
    }

    private void a(djh djh2) {
        if (djh2.Position == null) {
            dkh.c(5, "SFTeleportToPlayerFO", "handleObjectPositionInfoMessage() Position is null.");
            this.aAC();
            return;
        }
        SFGUID sFGUID = this.aFg.yg().getGUID();
        bts bts2 = (bts)this.MessageDelegator.a(11052, this.GUID, sFGUID);
        bts2.a(SFSessionObjectPlayer$LimboStates.TELEPORTING);
        bts2.Position = DfSafeArrival.teleport(djh2.Position, this.aFg.getGUID() == null ? 0 : this.aFg.getGUID().getObjectSpaceGUID(), "gm teleport to player");   // [safe arrival 2026-11-01]
        this.MessageDelegator.w(bts2);
    }
}

