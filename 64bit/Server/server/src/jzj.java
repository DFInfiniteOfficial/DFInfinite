/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [disabling blow parry debuff 2026-10-24, DfParryDisable]:
 * SFPerformAdvancedEffectFO. A(gcu, gsx, big, float), before the parry check: a Disabling Blow hit calls
 * DfParryDisable.onHit (stops the target's parry, applies "Parry Disabled" for -Ddfhost.parryDisabled.seconds), and a
 * target under "Parry Disabled" gets no parry reduction (DfParryDisable.blocked). One decompiler fix: n3 = boolean ? 1 : 0.
 * [pirate boss 2026-10-31] around the effect: DfPirateBoss.afterEffect (damage credit on the pirate captain, his phase melee multiplier).
 * Everything else is the jar's class unchanged.
 */
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.functionobject.SFFunctionConstants$FunctionObjectTypes;
import spenefett.gamelogic.framework.object.inventory.SFInventoryConstants$WeaponTypes;
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$HitLocationTypes;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$MagicSkillModeTypes;
import spenefett.gamelogic.framework.object.skill.util.SFSkillExtension$ExtensionType;
import spenefett.util.SFGUID;

public class jzj
extends epa {
    private static final boolean Xi = false;
    private gsx eHw = null;
    private static dux si = hsj.bvG();
    private static dux Xl = hsj.bvK();

    public jzj() {
        this.fuB = SFFunctionConstants$FunctionObjectTypes.PERFORM_ADVANCED_EFFECT;
    }

    @Override
    public final void a(int n2, ayz ayz2) {
        assert (ayz2 != null);
        if (ayz2.caC() != 9227) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "doFunction() FunctionMessage is not SFFunctionEffectMessage.");
            dkh.c(5, "SFPerformAdvancedEffectFO", "doFunction() FromGUID=" + ayz2.cC() + " Message is: " + ayz2.getClass().getName());
            this.aAC();
            return;
        }
        if (ayz2.IW == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "doFunction() : CauseObject is null!!! Cannot proceed!!! Message = " + ayz2.toString());
            this.aAC();
            return;
        }
        gcu gcu2 = (gcu)this.br(ayz2.TargetObjectGUID);
        if (gcu2 == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "doFunction() TargetObject " + ayz2.TargetObjectGUID + " was not found.");
            this.aAC();
            return;
        }
        big big2 = (big)Xl.pi(ayz2.IY);
        if (big2 == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "doFunction() No listitem mapped to skilltype " + ayz2.IY + " in skilltree.");
            this.aAC();
            return;
        }
        assert (ayz2 instanceof gsx);
        this.eHw = (gsx)ayz2;
        bei bei2 = (bei)si.pi(this.eHw.EffectType);
        boolean bl2 = si.isDescendant(bei2.getType(), mk.ud);
        boolean bl3 = this.eHw.IW.equals(gcu2.getGUID());
        if (this.eHw.Ja && bl2 && !bl3 && !gcu2.KL() && !gcu2.bbc()) {
            if (lft.Kn(this.eHw.TargetResourceType)) {
                this.g(this.eHw.IW, SFChatConstants$ChatNotificationType.NOTIFICATION_NEWBIE_PROTECTION_ON_SOURCE_PREVENTS_DAMAGE_ON_PLAYER_SOURCE, new hbe[0]);
            } else {
                this.g(this.eHw.IW, SFChatConstants$ChatNotificationType.NOTIFICATION_NEWBIE_PROTECTION_ON_SOURCE_PREVENTS_DAMAGE_ON_OBJECT_SOURCE, new hbe[0]);
            }
            if (gcu2 instanceof beo) {
                ((beo)gcu2).a(SFChatConstants$ChatNotificationType.NOTIFICATION_NEWBIE_PROTECTION_ON_SOURCE_PREVENTS_DAMAGE_TARGET, new hbe[0]);
            }
            if (ayz2.Cq()) {
                this.a(ayz2, false, ayz2.TargetObjectGUID);
            }
            return;
        }
        if (Xl.isDescendant(ayz2.IY, arc.aSL)) {
            boolean bl4 = false;
            if (ayz2.Cr()) {
                bl4 = false;
            } else if (big2.Ns() == SFSkillConstants$MagicSkillModeTypes.MODE_DEBUFF) {
                bl4 = this.a(gcu2, this.eHw.IW, this.eHw.hQ);
            } else if (big2.Ns() == SFSkillConstants$MagicSkillModeTypes.MODE_OFFENSIVE) {
                bl4 = this.a(gcu2, this.eHw.IW, this.eHw.hQ);
            }
            if (bl4) {
                ayz2.aYS |= 0x10;
                ayz2.TargetObjectGUID = ayz2.SourceObjectGUID;
                this.MessageDelegator.w(ayz2);
                this.aAC();
                return;
            }
        }
        float dfPbHp = DfPirateBoss.hpOf(gcu2);   // [pirate boss 2026-10-31] damage credit on the captain / the captain's phase melee multiplier
        this.a(this.eHw, gcu2, big2);
        if (dfPbHp > 0f) DfPirateBoss.afterEffect(gcu2, this.eHw, dfPbHp);
        this.aAC();
    }

    private void a(gcu gcu2, gsx gsx2, big big2, float f2) {
        int n2;
        int n3;
        assert (gcu2 != null);
        assert (gsx2 != null);
        assert (big2 != null);
        float f3 = gsx2.Magnitude;
        if (Xl.isDescendant(big2.getType(), arc.aUc) && f3 > 55.0f) {
            f3 = 55.0f;
        }
        float f4 = gcu2.aup().py(gsx2.EffectType);
        f3 = f3 - f4 + f2;
        if (Xl.isDescendant(big2.getType(), arc.aSL)) {
            if (f3 < 42.0f) {
                f3 = (int)this.iV(f3);
            } else if (f3 > 65.0f) {
                f3 = 65.0f;
            }
        } else {
            if (f3 > 55.0f) {
                f3 = 55.0f;
            }
            f3 = (int)this.iV(f3);
        }
        if (f3 == 0.0f) {
            if (gsx2.Cq()) {
                this.a((ayz)gsx2, false, gsx2.TargetObjectGUID);
            }
            return;
        }
        bei bei2 = (bei)si.pi(gsx2.EffectType);
        if (bei2 == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "applyEffect() ListItem is null for effecttype=" + gsx2.EffectType);
            return;
        }
        if (!bei2.Kn()) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "applyEffect() Effect '" + bei2.getName() + "' contains no AttributeAlterations.");
            return;
        }
        SFSkillExtension$ExtensionType[] sFSkillExtension$ExtensionTypeArray = null;
        if (gsx2.hFg != null && (sFSkillExtension$ExtensionTypeArray = SFSkillExtension$ExtensionType.getExtensionTypes(gsx2.hFg)) == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "applyEffect() ExtensionTypeOrdinals are invalid for skill '" + Xl.getName(gsx2.IY) + "'");
        }
        abm[] abmArray = bei2.Kl();
        boolean bl2 = false;
        boolean bl3 = false;
        float f5 = 0.0f;
        if (DfParryDisable.isDisablingBlow(gsx2.IY)) {
            DfParryDisable.onHit(this, gsx2, gcu2);
        }
        boolean dfNoParry = DfParryDisable.blocked(gcu2);
        if (!big2.Nu() && !dfNoParry) {
            int n4 = abmArray.length;
            for (n3 = 0; n3 < n4; ++n3) {
                if (abmArray[n3].AttributeType != 352) continue;
                bl3 = true;
                if (!(gcu2 instanceof drx)) continue;
                drx drx2 = (drx)gcu2;
                if (!arc.eX(gsx2.IY)) continue;
                bl2 = knm.kBG ? true : drx2.aty().Gq(arc.aST);
            }
        }
        n3 = si.isDescendant(bei2.getType(), mk.ud) ? 1 : 0;
        if (bl2) {
            drx drx3 = (drx)gcu2;
            f5 = this.a(gsx2.bjk(), drx3, n3 != 0 && bl3);
            float f6 = lgv.b(drx3, f5);
            if (f6 > 0.0f) {
                this.i(gsx2.SourceObjectGUID, -f6);
            }
            if (drx3.bbg()) {
                drx3.atU().yS(arc.aST);
            }
        } else {
            f5 = this.a(gsx2.bjk(), gcu2, n3 != 0 && bl3);
        }
        if (gcu2.KL() && Xl.isDescendant(gsx2.IY, arc.aUc)) {
            f5 *= 0.5f;
        }
        if (ResourceTree.isDescendant(gsx2.NG, lft.kYa)) {
            if (gcu2.KO()) {
                f5 = gsx2.bjk() == SFSkillConstants$HitLocationTypes.HIT_IN_THE_BACK ? (f5 += f5 * 0.2f / 2.0f) : (f5 += f5 * 0.2f);
            }
            if (gcu2.bbd()) {
                f5 *= 6.0f;
            }
            if (gcu2.bbe()) {
                f5 *= 2.0f;
            }
        }
        float f7 = 0.0f;
        boolean bl4 = false;
        SFGUID[] sFGUIDArray = new SFGUID[abmArray.length];
        int n5 = abmArray.length;
        for (n2 = 0; n2 < n5; ++n2) {
            int n6;
            Object object;
            float f8 = f3 * abmArray[n2].ado;
            if (f5 != 0.0f) {
                f8 *= f5;
            }
            if (sFSkillExtension$ExtensionTypeArray != null && gcu2 instanceof drx) {
                object = (drx)gcu2;
                int n7 = sFSkillExtension$ExtensionTypeArray.length;
                block6: for (n6 = 0; n6 < n7; ++n6) {
                    SFSkillExtension$ExtensionType sFSkillExtension$ExtensionType = sFSkillExtension$ExtensionTypeArray[n6];
                    switch (sFSkillExtension$ExtensionType) {
                        case DESTROYER: {
                            if (abmArray[n2].AttributeType != 352 || !Xl.isDescendant(gsx2.IY, arc.aRQ) || !((drx)object).atA().bGo() || !((drx)object).atA().bGk()) continue block6;
                            f8 += f8 * 0.4f;
                            continue block6;
                        }
                        case MAGE_KILLER: {
                            if (abmArray[n2].AttributeType != 352 || !Xl.isDescendant(gsx2.IY, arc.aRE) || !((drx)object).atA().bGo() || !((drx)object).atA().bGk()) continue block6;
                            f8 += f8 * 0.2f;
                            continue block6;
                        }
                    }
                }
            }
            if (gcu2 instanceof drx && bl3 && abmArray[n2].AttributeType == 400 && ((drx)(object = (drx)gcu2)).atA().d(SFSkillExtension$ExtensionType.UNFAZED)) {
                f8 += f8 * -0.5f;
            }
            object = new dsr();
            ((igd)object).setGUID(this.MessageDelegator.DT());
            ((igd)object).bm(gsx2.EffectDuration);
            ((igd)object).Cb(gsx2.dvb);
            ((igd)object).kF(gsx2.dva);
            ((bxz)object).fU(abmArray[n2].AttributeType);
            if (((igd)object).bDA() > 0.0 && ((igd)object).bDJ()) {
                n6 = (int)((igd)object).bDA() * 1;
                float f9 = f8 / (float)n6;
                ((igd)object).Cc(n6);
                ((dsr)object).fe(f9);
                ((dsr)object).fd(0.0f);
                ((dsr)object).ff(f8);
            } else if (((igd)object).btN() && ((igd)object).bDJ()) {
                ((igd)object).Cc(1);
                ((dsr)object).fe(f8);
                ((dsr)object).fd(0.0f);
                ((dsr)object).ff(0.0f);
            } else {
                ((igd)object).Cc(0);
                ((dsr)object).fe(0.0f);
                ((dsr)object).fd(f8);
                ((dsr)object).ff(f8);
            }
            ((igd)object).jU(gsx2.IW);
            ((igd)object).Cd(gsx2.NG);
            ((igd)object).Ce(gsx2.IY);
            ((igd)object).ab(gsx2.EffectType);
            ((igd)object).lR(gsx2.hQ);
            ((igd)object).g(this.GUID);
            sFGUIDArray[n2] = ((igd)object).getGUID();
            if (gcu2.a((dsr)object, gsx2.SourcePosition)) {
                bl4 = true;
            }
            if (!(Math.abs(f8) > f7)) continue;
            f7 = Math.abs(f8);
        }
        if (bl4 && gsx2.Co()) {
            assert (gcu2.bu() != null);
            n2 = 0;
            if (gsx2.EffectType == 3168 || gsx2.EffectType == 3648 || gsx2.EffectType == 5184) {
                n2 = 1;
            }
            afs afs2 = (afs)this.MessageDelegator.a(9220, this.GUID, gsx2.cC());
            afs2.bu = gsx2.bu;
            afs2.apV = gcu2.getGUID();
            afs2.IU = gcu2.cp();
            afs2.apW = sFGUIDArray;
            afs2.apX = n2 != 0 ? f7 : f3;
            this.MessageDelegator.w(afs2);
        }
        if (gsx2.Cq()) {
            this.a((ayz)gsx2, bl4, gsx2.TargetObjectGUID);
        }
    }

    private boolean a(gcu gcu2, SFGUID sFGUID, int n2) {
        if (sFGUID == null) {
            dkh.c(0, "SFPerformAdvancedEffectFO", "checkIfSpellIsReflected() CauseobjectGUID is null.");
            assert (false);
            return false;
        }
        if (n2 <= 0) {
            dkh.c(0, "SFPerformAdvancedEffectFO", "checkIfSpellIsReflected() SessionID is invalid.");
            assert (false);
            return false;
        }
        kmt kmt2 = (kmt)gcu2.aup().pq(1376);
        if (kmt2 == null) {
            return false;
        }
        if (kmt2.ccP() == null) {
            if (kmt2.getBooleanValue()) {
                kmt2.lW(sFGUID);
                kmt2.HB(n2);
                gcu2.baZ().aIR();
                return true;
            }
            return false;
        }
        if (!kmt2.ccP().equals(sFGUID)) {
            return false;
        }
        return kmt2.ccQ() == n2;
    }

    private float f(float f2, float f3, float f4, float f5) {
        float f6 = lbh.ckg().IL(1) * 200.0f - 100.0f;
        float f7 = f2 - f3 - f6;
        float f8 = lbh.ckg().IL(1) * 200.0f - 100.0f;
        float f9 = f2 - f3 - f8;
        float f10 = f7;
        if (Math.abs(f9) < Math.abs(f7)) {
            f10 = f9;
        }
        float f11 = 0.0f;
        f11 = f10 < 0.0f ? f10 * (1.0f - f5) / 100.0f + 1.0f : f10 * (f4 - 1.0f) / 100.0f + 1.0f;
        return f11;
    }

    private float a(gcu gcu2, int n2, boolean bl2) {
        assert (gcu2 != null);
        assert (n2 > 0);
        int n3 = this.Gh(n2);
        if (n3 < 0) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "computeResistance() BaseAttributeType is invald.");
            return 0.0f;
        }
        int n4 = this.Gi(n2);
        if (n4 < 0) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "computeResistance() ResistanceSkillType is invald.");
            return 0.0f;
        }
        float f2 = gcu2.aup().q(n2);
        float f3 = gcu2.aup().q(n3);
        float f4 = 0.0f;
        if (gcu2 instanceof drx) {
            drx drx2 = (drx)gcu2;
            f4 = drx2.aty().Gx(n4);
            if (bl2) {
                if (lft.Kj(this.eHw.NG)) {
                    drx2.atU().s(n4, 2.09f);
                } else if (lft.Kn(this.eHw.NG) && !drx2.bbf()) {
                    drx2.atU().yS(n4);
                }
            }
        }
        return f2 + 20.0f * f3 / 100.0f + 30.0f * f4 / 100.0f;
    }

    private int Gh(int n2) {
        switch (n2) {
            case 544: {
                return 224;
            }
            case 528: {
                return 192;
            }
            case 560: {
                return 240;
            }
            case 576: {
                return 160;
            }
            case 592: {
                return 176;
            }
        }
        dkh.c(5, "SFPerformAdvancedEffectFO", "getBaseAttribute() Invalid attributetype provided: " + n2);
        assert (false);
        return -1;
    }

    private float a(SFSkillConstants$HitLocationTypes sFSkillConstants$HitLocationTypes, gcu gcu2, boolean bl2) {
        switch (sFSkillConstants$HitLocationTypes) {
            case NO_HIT: {
                return 1.0f;
            }
            case HIT_IN_THE_FRONT: {
                if (gcu2 != null && bl2) {
                    this.b(gcu2, lut.lxY);
                }
                return 1.0f;
            }
            case HIT_IN_THE_BACK: {
                if (gcu2 != null && bl2) {
                    this.b(gcu2, lut.lxY);
                }
                return 1.4f;
            }
        }
        dkh.c(5, "SFPerformAdvancedEffectFO", "getDamageModifierWithoutParry() Invalid hitlocationtype provided: " + (Object)((Object)sFSkillConstants$HitLocationTypes));
        assert (false);
        return 0.0f;
    }

    private float a(SFSkillConstants$HitLocationTypes sFSkillConstants$HitLocationTypes, drx drx2, boolean bl2) {
        assert (drx2 != null);
        switch (sFSkillConstants$HitLocationTypes) {
            case NO_HIT: {
                return 0.95f;
            }
            case HIT_IN_THE_FRONT: {
                if (!bl2) break;
                this.b(drx2, lut.lxY);
                break;
            }
            case HIT_IN_THE_BACK: {
                if (bl2) {
                    this.b(drx2, lut.lxY);
                }
                return 1.35f;
            }
            default: {
                dkh.c(5, "SFPerformAdvancedEffectFO", "getDamageModifierWithParry() Invalid hitlocationtype provided: " + (Object)((Object)sFSkillConstants$HitLocationTypes));
                assert (false);
                return 0.0f;
            }
        }
        float f2 = 0.0f;
        jua jua2 = (jua)drx2.eR().rK();
        buk buk2 = jua2.c(SFPaperdollConstants$LayerTypes.LAYER_SHIELD);
        if (buk2 != null) {
            this.b(drx2, lut.lxT);
            f2 = lft.JA(buk2.br());
        } else {
            int n2 = this.Gj(this.eHw.IY);
            if (n2 > 0) {
                this.b(drx2, n2);
            }
            f2 = lft.JA(drx2.atA().ahJ);
        }
        assert (0.0f < f2 && f2 < 1.0f) : f2;
        float f3 = 1.0f - f2;
        return f3;
    }

    private int Gi(int n2) {
        switch (n2) {
            case 544: {
                return arc.aSn;
            }
            case 528: {
                return arc.aSo;
            }
            case 560: {
                return arc.aSp;
            }
            case 576: {
                return arc.aSq;
            }
            case 592: {
                return arc.aSr;
            }
        }
        dkh.c(5, "SFPerformAdvancedEffectFO", "getResistanceSkill() Invalid attributetype provided: " + n2);
        assert (false);
        return -1;
    }

    private int Gj(int n2) {
        int n3 = lji.Lo(n2);
        if (n3 <= 0) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "getSpecialEffectType() WeaponResourceType is invalid for skill '" + Xl.getName(n2) + "'");
            return -1;
        }
        SFInventoryConstants$WeaponTypes sFInventoryConstants$WeaponTypes = SFInventoryConstants$WeaponTypes.getWeaponType(n3);
        if (sFInventoryConstants$WeaponTypes == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "getSpecialEffectType() WeaponType is invalid for resource '" + ResourceTree.getName(n3) + "'");
            return -1;
        }
        switch (sFInventoryConstants$WeaponTypes) {
            case AXE: 
            case BOW: 
            case CLUB: 
            case SITHRA: 
            case SWORD: {
                return lut.lxU;
            }
            case GREATAXE: 
            case GREATCLUB: 
            case GREATSWORD: 
            case SIEGE_WEAPON: {
                return lut.lxV;
            }
            case KNIVES: {
                return lut.lxW;
            }
            case POLEARM: {
                return lut.lxX;
            }
        }
        dkh.c(5, "SFPerformAdvancedEffectFO", "getSpecialEffectType() Invalid weapontype provided: " + (Object)((Object)sFInventoryConstants$WeaponTypes));
        return -1;
    }

    /*
     * Enabled aggressive block sorting
     */
    private void a(gsx gsx2, gcu gcu2, big big2) {
        float f2;
        float f3;
        float f4;
        int n2;
        assert (gsx2 != null);
        assert (gcu2 != null);
        assert (big2 != null);
        if (big2.Nv() == null) {
            this.a(gcu2, gsx2, big2, 0.0f);
            return;
        }
        float f5 = 0.0f;
        float f6 = 0.0f;
        lig lig2 = big2.hQ(3);
        if (lig2 != null) {
            n2 = lig2.AttributeType;
            if (n2 <= 0) {
                dkh.c(5, "SFPerformAdvancedEffectFO", "performEffect(Magnitude) MagResistanceAttributeType is invalid for skill '" + Xl.getName(gsx2.IY) + "'");
                return;
            }
            f6 = f4 = this.a(gcu2, n2, true);
            f3 = lig2.akd;
            f2 = lig2.erV;
            f5 = this.f(gsx2.IZ, f4, f3, f2);
        } else {
            lig2 = big2.hQ(2);
            if (lig2 != null) {
                f6 = gcu2.aup().q(lig2.AttributeType);
                float f7 = lig2.akd;
                f4 = lig2.erV;
                f5 = this.f(0.0f, 0.0f, f7, f4);
            }
        }
        if ((lig2 = big2.hQ(1)) != null && gsx2.EffectDuration > 0.0) {
            n2 = lig2.AttributeType;
            if (f6 == 0.0f) {
                f6 = gcu2.aup().q(n2);
            }
            if (n2 <= 0) {
                dkh.c(5, "SFPerformAdvancedEffectFO", "performEffect() DurResistanceAttributeType is invalid for skill '" + Xl.getName(gsx2.IY) + "'");
                return;
            }
            f6 = f4 = this.a(gcu2, n2, false);
            f3 = lig2.akd;
            f2 = lig2.erV;
            float f8 = this.f(gsx2.IZ, f4, f3, f2);
            gsx2.EffectDuration *= (double)f8;
            if (gsx2.EffectDuration <= 0.0) {
                if (gsx2.Cq()) {
                    this.a((ayz)gsx2, false, gsx2.TargetObjectGUID);
                }
                return;
            }
        }
        if (Xl.isDescendant(big2.getType(), arc.aSL)) {
            float f9 = gcu2.aup().q(848);
            f4 = big2.Nt() * (1.0f + 3.0f * f9) * (f6 / 100.0f);
            if (this.bw(f4)) {
                if (gsx2.Cq()) {
                    this.a((ayz)gsx2, false, gsx2.TargetObjectGUID);
                }
                return;
            }
        }
        this.a(gcu2, gsx2, big2, f5);
    }

    private void i(SFGUID sFGUID, float f2) {
        cds cds2 = (cds)this.MessageDelegator.a(10755, this.GUID, sFGUID);
        cds2.cpc = 1;
        cds2.AttributeType = 400;
        cds2.dzS = f2;
        this.MessageDelegator.w(cds2);
    }

    private void g(SFGUID sFGUID, SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType, hbe ... hbeArray) {
        assert (sFGUID != null);
        assert (sFChatConstants$ChatNotificationType != null);
        SFGUID sFGUID2 = bvd.dO(sFGUID);
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.GUID, sFGUID2);
        heu2.a(sFChatConstants$ChatNotificationType);
        heu2.aKO = hbeArray;
        this.MessageDelegator.w(heu2);
    }

    private void b(gcu gcu2, int n2) {
        assert (gcu2 != null);
        assert (n2 > 0);
        gmp gmp2 = (gmp)this.MessageDelegator.a(13057, this.GUID, bvd.cZc);
        if (gcu2.bu() == null) {
            dkh.c(5, "SFPerformAdvancedEffectFO", "sendSpecialEffectStartMessage() MeshObject is null for targetobject " + gcu2.getGUID());
            if (gcu2.baX() == null) {
                dkh.c(5, "SFPerformAdvancedEffectFO", "sendSpecialEffectStartMessage() MeshObjectInfo is null for targetobject " + gcu2.getGUID());
                return;
            }
            if (gcu2.baX().getPosition() == null) {
                dkh.c(5, "SFPerformAdvancedEffectFO", "sendSpecialEffectStartMessage() MeshObjectInfo.Position is null for targetobject " + gcu2.getGUID());
                return;
            }
            gmp2.TargetObjectGUID = gcu2.cp();
            gmp2.TargetPosition = gcu2.baX().getPosition();
        } else {
            gmp2.TargetObjectGUID = gcu2.bu().getGUID();
            gmp2.TargetPosition = gcu2.bu().getPosition();
        }
        gmp2.SpecialEffectType = n2;
        this.MessageDelegator.w(gmp2);
    }

    private float iV(float f2) {
        float f3 = 56.0f * (float)Math.exp(0.092f * f2 - 2.348f) / (1.0f + (float)Math.exp(0.092f * f2 - 2.348f));
        return f3;
    }
}

