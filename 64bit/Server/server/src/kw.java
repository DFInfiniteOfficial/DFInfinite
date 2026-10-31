/*
 * [spell effects 2026-10-23, Source/notes/spell_effects.md 7] SERVER-SIDE override of kw (SFSubscriptionLogic).
 * Source: Source/java_1048debug/kw.java (CFR 0.152), one change in b(gct) (handleStateObjectCreated): a missile state
 * object (cqo, ObjectType 70) went only to the subscriber on the shooter's client node (aiP), and a monster's (aiP 0) to
 * nobody, so nobody but the shooter ever saw a projectile in flight. Now it also goes to every subscriber that sees the
 * shooter (subscribed to the shooter's body mesh, the first IgnoreGUID = bib.bQ()), see DfMissileSeers. The shooter's own
 * client is selected exactly as before (no second missile); creation-time only, so a player who arrives later does not
 * get a missile already in flight; the delete (self-destruct after the timer result) reaches every subscriber that has
 * the object, the game's normal removal path. -Ddfhost.missilesForAll=false restores the original.
 * Installed in Source/server_host/classes only (default package, before the jar on the class path).
 */
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import spenefett.gamelogic.framework.clientcontrol.SFObjectSpaceInfoManager$SFObjectSpaceConfigType;
import spenefett.gamelogic.framework.clientcontrol.stateobject.SFStateObjectConstants$StateObjectTypes;
import spenefett.gamelogic.framework.object.clan.SFClanAccessLevelType;
import spenefett.util.SFGUID;

public class kw {
    public static final boolean bX = false;
    public final jnw qY;
    public final ezn qZ;
    public final cdc ra;

    kw(jnw jnw2) {
        this.qY = jnw2;
        this.qZ = jnw2.qZ;
        this.ra = jnw2.ra;
    }

    private static final boolean a(gct gct2) {
        if (!(gct2 instanceof djb)) {
            return false;
        }
        return !(gct2 instanceof ejf);
    }

    public final void b(gct gct2) {
        Object object;
        assert (gct2 != null);
        boolean bl2 = gct2 instanceof cqo;
        java.util.Set dfSeers = bl2 ? DfMissileSeers.seers(this.qY, (cqo)gct2) : null;   // [spell effects 2026-10-23]
        if (bl2 && ((cqo)(object = (cqo)gct2)).aiP() == 0 && (dfSeers == null || dfSeers.isEmpty())) {
            return;
        }
        object = this.qZ.gB(gct2.getGUID().getOSGUID());
        if (object == null) {
            return;
        }
        IdentityHashMap identityHashMap = this.qZ.gD(gct2.getGUID().getOSGUID());
        if (identityHashMap == null || identityHashMap.isEmpty()) {
            return;
        }
        boolean bl3 = !bl2 && gct2 instanceof bph;
        boolean bl4 = !bl2 && !bl3 && gct2 instanceof czj;
        boolean bl5 = !bl2 && !bl3 && !bl4 && gct2 instanceof lzu;
        for (Object entry__o : identityHashMap.entrySet()) {
            Map.Entry entry = (Map.Entry)entry__o;
            cqo cqo2;
            cyl cyl2 = (cyl)entry.getKey();
            hmo hmo2 = (hmo)entry.getValue();
            if (hmo2.isIgnore()) continue;
            if (((kjs)object).kyB) {
                if (bl3) {
                    continue;
                }
            } else if (!bl2 ? !bl4 && !bl5 : (cqo2 = (cqo)gct2).aiP() != cyl2.GUID.getNodeID() && (dfSeers == null || !dfSeers.contains(cyl2))) continue;
            if (!this.a(cyl2, gct2, false, hmo2)) continue;
            this.qY.a(cyl2, gct2, hmo2, false);
        }
    }

    public final void c(gct gct2) {
        assert (gct2 != null);
        if (SFStateObjectConstants$StateObjectTypes.containsRelatedObjects(gct2.baN())) {
            if (gct2 instanceof bph) {
                this.qY.ll(gct2.getGUID());
            } else if (gct2 instanceof hgz) {
                hgz hgz2 = (hgz)gct2;
                this.qY.R(hgz2.bpM().TargetObjectGUID, gct2.getGUID());
            }
        }
        if (gct2.baW().isEmpty()) {
            return;
        }
        boolean bl2 = gct2 instanceof bph;
        if (bl2) {
            return;
        }
        this.qY.b(gct2, false);
    }

    public final void a(hgz hgz2) {
        assert (hgz2 != null);
        SFGUID sFGUID = hgz2.bpM().TargetObjectGUID;
        bph bph2 = (bph)this.qY.bSK().cn(sFGUID);
        if (bph2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "handleSpecialEffectStateObjectCreated(): Could not find MeshStateObject " + sFGUID + " for " + hgz2);
            assert (false);
            return;
        }
        if (!this.qY.Q(sFGUID, hgz2.getGUID())) {
            dkh.c(5, "SFSubscriptionLogic", "handleSpecialEffectStateObjectCreated(): Could not associate " + hgz2 + " with " + sFGUID + " - already added");
        }
        for (Object cyl2__o : bph2.baW().keySet()) {
            cyl cyl2 = (cyl)cyl2__o;
            this.a(cyl2, hgz2);
        }
    }

    public final void a(cyl cyl2, aer aer2) {
        Map map2 = this.qY.bSK().bYy().Gz();
        for (Object map3__o : map2.values()) {
            Map map3 = (Map)map3__o;
            block5: for (Object gct2__o : map3.values()) {
                gct gct2 = (gct)gct2__o;
                Object object;
                kzn kzn2 = gct2.baO();
                assert (kzn2 != null);
                if (kzn2.gYN != aer2.Type) continue;
                switch (kzn2.gYN) {
                    case 1: {
                        assert (gct2 instanceof jgr);
                        assert (kzn2 instanceof bns);
                        object = (bns)kzn2;
                        aer aer3 = ((bns)object).cHt;
                        assert (aer3 != null);
                        if (aer2.equals(aer3)) break;
                        continue block5;
                    }
                    case 3: {
                        assert (gct2 instanceof czj);
                        assert (kzn2 instanceof bns);
                        object = (bns)kzn2;
                        aer aer3 = ((bns)object).cHt;
                        assert (aer3 != null);
                        if (aer2.equals(aer3)) break;
                        continue block5;
                    }
                    default: {
                        return;
                    }
                }
                object = this.qZ.a(cyl2, gct2.getGUID().getOSGUID(), SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
                ((hmo)object).je(null);
                if (this.a(cyl2, gct2, false, (hmo)object)) {
                    this.qY.a(cyl2, gct2, (hmo)object, true);
                }
                ((hmo)object).jf(null);
            }
        }
    }

    public final void b(cyl cyl2, aer aer2) {
        Iterator iterator = cyl2.alV().values().iterator();
        ArrayList arrayList = null;
        while (iterator.hasNext()) {
            fxk fxk2 = (fxk)iterator.next();
            kzn kzn2 = fxk2.eqI.baO();
            if (kzn2.gYN != aer2.Type || kzn2.gYN != 3) continue;
            assert (fxk2.eqI instanceof czj);
            assert (kzn2 instanceof bns);
            bns bns2 = (bns)kzn2;
            aer aer3 = bns2.cHt;
            assert (aer3 != null);
            if (!aer2.equals(aer3)) continue;
            if (arrayList == null) {
                arrayList = kvs.cgy();
            }
            arrayList.add(fxk2);
        }
        if (arrayList != null) {
            int n2 = arrayList.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                this.qY.c((fxk)arrayList.get(i2), true);
            }
        }
    }

    private final void a(cyl cyl2, hgz hgz2) {
        if (cyl2.egR) {
            return;
        }
        SFGUID sFGUID = hgz2.bpM().IgnoreSubscriberGUID;
        if (sFGUID != null && sFGUID.equals(cyl2.GUID)) {
            return;
        }
        hmo hmo2 = this.qZ.a(cyl2, hgz2.getGUID().getOSGUID());
        if (hmo2 != null && hmo2.isIgnore()) {
            return;
        }
        this.qY.a(cyl2, hgz2, hmo2, false);
    }

    private final void a(cyl cyl2, gct gct2) {
        Collection collection = this.qY.lm(gct2.getGUID());
        if (collection == null || collection.isEmpty()) {
            return;
        }
        for (Object sFGUID__o : collection) {
            SFGUID sFGUID = (SFGUID)sFGUID__o;
            hgz hgz2 = (hgz)this.qY.bSK().cn(sFGUID);
            if (hgz2 == null) continue;
            this.a(cyl2, hgz2);
        }
    }

    public final void a(lek lek2) {
        ArrayList arrayList = kvs.cgy();
        for (Object fxk2__o : lek2.alV().values()) {
            fxk fxk2 = (fxk)fxk2__o;
            if (SFStateObjectConstants$StateObjectTypes.skipRemoveWhenRemovingAOI(fxk2.eqI.baN())) continue;
            arrayList.add(fxk2);
        }
        int n2 = arrayList.size();
        for (int i2 = 0; i2 < n2; ++i2) {
            fxk fxk3 = (fxk)arrayList.get(i2);
            if (!lek2.fa(fxk3.eqI.getGUID())) continue;
            this.qY.c(fxk3, true);
        }
    }

    public final void a(cyl cyl2, gct gct2, boolean bl2, glu glu2) {
        Object object;
        boolean bl3;
        boolean bl4 = bl3 = cyl2 instanceof lek && (gct2.getGUID().equalsObjectSpace(cyl2.ry()) || gct2.getGUID().getObjectSpaceGUID() == cyl2.ry().getObjectSpaceGUID() - 20000000) && gct2 instanceof igt;
        if (bl3) {
            object = null;
            for (Object fxk2__o : cyl2.alV().values()) {
                fxk fxk2 = (fxk)fxk2__o;
                if (!fxk2.eqI.getGUID().equalsObjectSpace(gct2.getGUID()) || !(fxk2.eqI instanceof igt)) continue;
                object = fxk2;
                break;
            }
            if (object != null) {
                this.qY.c((fxk)object, false);
            }
        }
        object = gct2.getGUID().getOSGUID();
        if (gct2 instanceof hcc) {
            assert (false) : "can this happen?";
            dkh.c(5, "SFSubscriptionLogic", "handleAOIAddition(): Ignoring " + gct2 + " for subscriber " + cyl2);
            return;
        }
        if (!bl2 && !(gct2 instanceof bph)) {
            dkh.c(5, "SFSubscriptionLogic", "handleAOIAddition(): Subscriber " + cyl2 + " stateobject " + gct2 + " is not a meshobject");
            return;
        }
        hmo hmo2 = this.qZ.a(cyl2, (SFGUID)object, SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
        if (hmo2.ipr == SFObjectSpaceInfoManager$SFObjectSpaceConfigType.IGNORE) {
            return;
        }
        hmo2.je(null);
        if (hmo2.ips.kyB) {
            this.qY.a(cyl2, gct2, hmo2, false);
        } else {
            this.qY.a(cyl2, gct2, hmo2, false);
        }
        this.qY.a(gct2, false);
        hmo2.jf(null);
    }

    public final void a(cyl cyl2, fxk fxk2) {
        gct gct2 = fxk2.eqI;
        hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID());
        if (hmo2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "handleAOIRemoval(): Subscriber " + cyl2 + " has no OSI for stateobject " + gct2);
            return;
        }
        if (hmo2.ips.kyB) {
            this.qY.c(fxk2, false);
            this.qY.b(cyl2, gct2.getGUID().getOSGUID());
        } else {
            this.qY.c(fxk2, false);
        }
    }

    public final void b(cyl cyl2, gct gct2) {
        hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID(), SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
        boolean bl2 = this.a(cyl2, gct2, true, hmo2);
        if (!bl2) {
            return;
        }
        assert (!(gct2 instanceof bph));
        this.qY.a(cyl2, gct2, hmo2, true);
    }

    public final void b(cyl cyl2, fxk fxk2) {
        gct gct2 = fxk2.eqI;
        hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID());
        if (hmo2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "handleExplicitRemoval(): Subscriber " + cyl2 + " has no OSI for stateobject " + gct2);
            return;
        }
        assert (!(gct2 instanceof bph));
        this.qY.c(fxk2, true);
    }

    public final boolean a(cyl cyl2, gct gct2, boolean bl2, hmo hmo2) {
        if (cyl2.fa(gct2.getGUID())) {
            return false;
        }
        if (hmo2 == null) {
            hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID());
        }
        kzn kzn2 = gct2.baO();
        assert (kzn2 != null);
        switch (kzn2.gYN) {
            case 1: {
                assert (gct2 instanceof jgr);
                assert (kzn2 instanceof bns);
                bns bns2 = (bns)kzn2;
                aer aer2 = bns2.cHt;
                assert (aer2 != null);
                return cyl2.c(aer2);
            }
            case 2: {
                return bl2;
            }
            case 3: {
                assert (gct2 instanceof czj);
                assert (kzn2 instanceof bns);
                bns bns3 = (bns)kzn2;
                aer aer3 = bns3.cHt;
                assert (aer3 != null);
                return cyl2.c(aer3);
            }
            case 4: {
                cyl cyl3 = this.ra.ep(gct2.getGUID().getOSGUID());
                if (cyl3 == null) {
                    dkh.c(5, "SFSubscriptionLogic", "shouldSubscriptionBeCreated(): OwnerSubscriber was not found for " + gct2);
                    return false;
                }
                aer aer4 = cyl3.mV(4);
                if (aer4 == null) {
                    dkh.c(5, "SFSubscriptionLogic", "shouldSubscriptionBeCreated(): Key 'Private' was not found in subscriber " + cyl3);
                    return false;
                }
                return cyl2.c(aer4);
            }
            case 5: {
                return !(hmo2 == null ? !bl2 : hmo2.isIgnore());
            }
            case 6: {
                assert (gct2 instanceof lzu);
                lzu lzu2 = (lzu)gct2;
                if (!cyl2.fa(lzu2.rG())) {
                    return false;
                }
                return lzu2.gX() || cyl2.fa(lzu2.rH());
            }
        }
        dkh.c(5, "SFSubscriptionLogic", "shouldSubscriptionBeCreated(): Invalid keytype provided: Subscriber " + cyl2 + " Definition " + kzn2 + " SO " + gct2);
        return false;
    }

    public void a(cyl cyl2, fxk fxk2, hmo hmo2, boolean bl2) {
        Object object;
        Map map2;
        gct gct2 = fxk2.eqI;
        boolean bl3 = gct2 instanceof bph;
        if (hmo2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "handleSubscriptionCreated(): Subscriber " + cyl2 + " Subscription " + fxk2 + " OSI is null");
            assert (false);
            return;
        }
        if (bl2) {
            this.f(cyl2, gct2, bl2);
        } else if (hmo2.ips.kyB) {
            if (bl3) {
                this.qY.a(cyl2, gct2.getGUID().getOSGUID(), hmo2, bl2);
                this.d(cyl2, gct2, bl2);
                this.c(cyl2, gct2, bl2);
            } else {
                this.c(cyl2, gct2, bl2);
            }
        } else if (bl3) {
            this.e(cyl2, gct2, bl2);
            this.d(cyl2, gct2, bl2);
        } else {
            this.e(cyl2, gct2, bl2);
            this.g(cyl2, gct2, bl2);
        }
        if (SFStateObjectConstants$StateObjectTypes.containsRelatedObjects(gct2.baN())) {
            this.a(cyl2, gct2);
        }
        if (gct2.baN() == SFStateObjectConstants$StateObjectTypes.INVENTORY_SERVER && awq.gl(gct2.baO().gYN) && !fxk2.aYg() && !(map2 = ((irq)(object = (hez)gct2)).aoX()).isEmpty()) {
            this.qY.a(cyl2, map2);
        }
        if (gct2.getObjectType() == 68) {
            this.qY.e(cyl2, gct2);
        }
        while ((object = cyl2.eY(gct2.getGUID())) != null) {
            this.qY.b((inw)object);
        }
    }

    public void b(cyl cyl2, fxk fxk2, hmo hmo2, boolean bl2) {
        gct gct2 = fxk2.eqI;
        boolean bl3 = gct2 instanceof bph;
        if (bl3) {
            this.c(cyl2, gct2);
        }
        if (bl2) {
            this.b(cyl2, gct2, bl2);
        } else {
            if (hmo2 == null) {
                dkh.c(5, "SFSubscriptionLogic", "handleSubscriptionRemoved():  Subscriber " + cyl2 + " Subscription " + fxk2 + ": OSI is null");
                return;
            }
            if (hmo2.ips.kyB) {
                if (bl3) {
                    this.qY.b(cyl2, gct2.getGUID().getOSGUID());
                }
            } else if (bl3) {
                this.a(cyl2, gct2, true);
            } else {
                this.b(cyl2, gct2, bl2);
                this.a(cyl2, gct2, bl2);
            }
        }
    }

    private void c(cyl cyl2, gct gct2) {
        gct gct3;
        lzu lzu2;
        SFGUID sFGUID;
        int n2;
        int n3;
        List list = this.qY.bSK().cr(gct2.getGUID());
        if (list != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || !(lzu2 instanceof ko) || (gct3 = this.qY.bSK().cn(lzu2.rG())) == null || !cyl2.fa(lzu2.getGUID())) continue;
                this.qY.h(cyl2, lzu2, false);
            }
        }
        if ((list = this.qY.bSK().cu(gct2.getGUID())) != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || !(lzu2 instanceof ko) || lzu2.rG().getNodeID() == lzu2.rH().getNodeID() && (gct3 = this.qY.bSK().cn(lzu2.rH())) == null || !cyl2.fa(lzu2.getGUID())) continue;
                this.qY.h(cyl2, lzu2, false);
            }
        }
    }

    private void a(cyl cyl2, gct gct2, boolean bl2) {
        List list = this.qY.bSK().cr(gct2.getGUID());
        if (list != null) {
            int n2 = list.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                gct gct3;
                SFGUID sFGUID = (SFGUID)list.get(i2);
                lzu lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || (gct3 = this.qY.bSK().cn(lzu2.rG())) == null || !cyl2.fa(lzu2.getGUID()) || !cyl2.fa(gct3.getGUID())) continue;
                this.qY.h(cyl2, gct3, bl2);
                this.qY.h(cyl2, lzu2, bl2);
            }
        }
    }

    private void b(cyl cyl2, gct gct2, boolean bl2) {
        List list = this.qY.bSK().cu(gct2.getGUID());
        if (list != null) {
            int n2 = list.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                gct gct3;
                SFGUID sFGUID = (SFGUID)list.get(i2);
                lzu lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || (gct3 = this.qY.bSK().cn(lzu2.rH())) == null || !cyl2.fa(lzu2.getGUID()) || !cyl2.fa(gct3.getGUID())) continue;
                this.qY.h(cyl2, lzu2, bl2);
                if (gct3 instanceof bph || kw.a(gct3)) continue;
                this.qY.h(cyl2, gct3, bl2);
            }
        }
    }

    private void c(cyl cyl2, gct gct2, boolean bl2) {
        gct gct3;
        lzu lzu2;
        SFGUID sFGUID;
        int n2;
        int n3;
        assert (cyl2 != null);
        assert (gct2 != null);
        List list = this.qY.bSK().cu(gct2.getGUID());
        if (list != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rH())) == null || !cyl2.fa(gct3.getGUID())) continue;
                this.qY.a(cyl2, lzu2, null, bl2);
            }
        }
        if ((list = this.qY.bSK().cr(gct2.getGUID())) != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rG())) == null || !cyl2.fa(gct3.getGUID())) continue;
                this.qY.a(cyl2, lzu2, null, bl2);
            }
        }
    }

    public void d(cyl cyl2, gct gct2, boolean bl2) {
        gct gct3;
        lzu lzu2;
        SFGUID sFGUID;
        int n2;
        int n3;
        assert (cyl2 != null);
        assert (gct2 != null);
        List list = this.qY.bSK().cu(gct2.getGUID());
        if (list != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || !(lzu2 instanceof ko) || cyl2.fa(lzu2.getGUID()) || !lzu2.gX() && ((gct3 = this.qY.bSK().cn(lzu2.rH())) == null || !cyl2.fa(gct3.getGUID()))) continue;
                this.qY.a(cyl2, lzu2, null, bl2);
            }
        }
        if ((list = this.qY.bSK().cr(gct2.getGUID())) != null) {
            n3 = list.size();
            for (n2 = 0; n2 < n3; ++n2) {
                sFGUID = (SFGUID)list.get(n2);
                lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || !(lzu2 instanceof ko) || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rG())) == null || !cyl2.fa(gct3.getGUID())) continue;
                this.qY.a(cyl2, lzu2, null, bl2);
            }
        }
    }

    void e(cyl cyl2, gct gct2, boolean bl2) {
        assert (cyl2 != null);
        assert (gct2 != null);
        List list = this.qY.bSK().cr(gct2.getGUID());
        if (list != null) {
            int n2 = list.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                gct gct3;
                SFGUID sFGUID = (SFGUID)list.get(i2);
                lzu lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rG())) == null || cyl2.fa(gct3.getGUID())) continue;
                hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID(), SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
                hmo2.je(null);
                if (this.a(cyl2, gct3, bl2, hmo2)) {
                    this.qY.a(cyl2, lzu2, hmo2, bl2);
                    this.qY.a(cyl2, gct3, hmo2, bl2);
                }
                hmo2.jf(null);
            }
        }
    }

    void f(cyl cyl2, gct gct2, boolean bl2) {
        assert (cyl2 != null);
        assert (gct2 != null);
        List list = this.qY.bSK().cu(gct2.getGUID());
        if (list != null) {
            int n2 = list.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                gct gct3;
                SFGUID sFGUID = (SFGUID)list.get(i2);
                lzu lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rH())) == null || kw.a(gct3) || cyl2.fa(gct3.getGUID())) continue;
                hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID(), SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
                hmo2.je(null);
                if (this.a(cyl2, gct3, bl2, (hmo)null)) {
                    this.qY.a(cyl2, lzu2, hmo2, bl2);
                    this.qY.a(cyl2, gct3, hmo2, bl2);
                }
                hmo2.jf(null);
            }
        }
    }

    void g(cyl cyl2, gct gct2, boolean bl2) {
        assert (cyl2 != null);
        assert (gct2 != null);
        List list = this.qY.bSK().cu(gct2.getGUID());
        if (list != null) {
            int n2 = list.size();
            for (int i2 = 0; i2 < n2; ++i2) {
                gct gct3;
                SFGUID sFGUID = (SFGUID)list.get(i2);
                lzu lzu2 = this.qY.bSK().cs(sFGUID);
                if (lzu2 == null || cyl2.fa(lzu2.getGUID()) || (gct3 = this.qY.bSK().cn(lzu2.rH())) == null || cyl2.fa(gct3.getGUID())) continue;
                hmo hmo2 = this.qZ.a(cyl2, gct2.getGUID().getOSGUID(), SFObjectSpaceInfoManager$SFObjectSpaceConfigType.SUBSCRIBE);
                hmo2.je(null);
                if (this.a(cyl2, gct3, bl2, (hmo)null)) {
                    this.qY.a(cyl2, lzu2, hmo2, bl2);
                    this.qY.a(cyl2, gct3, hmo2, bl2);
                }
                hmo2.jf(null);
            }
        }
    }

    public final boolean d(cyl cyl2, gct gct2) {
        le le2 = (le)this.qY.getMessageDelegator().aKm().bkz().br(gct2.getGUID());
        if (le2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "canSubscriberSeeInventoryContent(): Subscriber " + cyl2 + " SO " + gct2 + ": Can't find inventory");
            return false;
        }
        bfv bfv2 = (bfv)le2.aKg();
        SFGUID sFGUID = bfv2.hv(cyl2.GUID.getNodeID());
        if (sFGUID == null) {
            dkh.c(5, "SFSubscriptionLogic", "canSubscriberSeeInventoryContent(): Subscriber " + cyl2 + " SO " + gct2 + ": SessionHandlerGUID is null");
            return false;
        }
        SFGUID sFGUID2 = bvd.dO(sFGUID);
        bxt bxt2 = bfv2.Lz().bQ(sFGUID2);
        if (bxt2 == null) {
            dkh.c(5, "SFSubscriptionLogic", "canSubscriberSeeInventoryContent(): Subscriber " + cyl2 + " SO " + gct2 + ": Could not find clan member " + sFGUID2);
            return false;
        }
        SFClanAccessLevelType sFClanAccessLevelType = bxt2.YP();
        return sFClanAccessLevelType.canSeeInventoryContent();
    }
}

