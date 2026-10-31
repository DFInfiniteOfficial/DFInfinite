/*
 * [figurine placement 2026-10-24, Source/notes/figurine_placement.md] SERVER-SIDE override of yr (SFUseObjectFunction, the
 * GameLogic's "use an object" function: figurines -> boat / gun / mount / warhulk managers). Source: Source/java_1048debug/yr.java
 * (CFR 0.152). Replaces the ASM-patched yr of the tester token (Source/tools/classpatch/PatchYrTesterToken.java): the same
 * DfTesterToken.onUse call at the entry of a(int, ayz) (through DfFigurinePlacement.testerToken, a no-op where the class is
 * absent, e.g. the arena). Two edits, marked "figurine placement": boats (case 1) and mounts (case 3) get their spawn point and a yaw-only
 * rotation from DfFigurinePlacement (aim point; ships only on open water, else refused with the figurine kept).
 * Installed in Source/server_host/classes only. Never copy it to a client override tree.
 */
import spenefett.gamelogic.framework.object.functionobject.SFFunctionConstants$FunctionObjectTypes;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.util.SFGUID;

public class yr
extends epa {
    private static final int YD = 1;
    private static final int YE = 2;
    private static final int YF = 3;
    private static final int YG = 4;
    private static int[] YH = null;
    private ghu YI = null;
    private dwb YJ = null;
    private gyo YK = null;
    private int Ti = 0;

    public yr() {
        this.fuB = SFFunctionConstants$FunctionObjectTypes.USE_OBJECT;
        YH = new int[5];
        yr.YH[0] = 1328;
        yr.YH[1] = 1360;
        yr.YH[2] = 9472;
        yr.YH[3] = 9488;
        yr.YH[4] = 9504;
    }

    @Override
    public final void a(int n2, ayz ayz2) {
        ayz2 = DfFigurinePlacement.testerToken(this, n2, ayz2);   // [tester token 2026-10-24] was the ASM patch PatchYrTesterToken
        if (ayz2 == null) {
            this.aAC();
            return;
        }
        if (ayz2.caC() != 9239) {
            this.aAC();
            return;
        }
        if (!ayz2.SourceObjectGUID.equalsObjectSpace(this.GUID)) {
            if (ayz2.Cq()) {
                this.a(ayz2, false);
            }
            this.aAC();
            return;
        }
        this.YI = (ghu)ayz2;
        drx drx2 = (drx)this.MessageDelegator.br(ayz2.SourceObjectGUID);
        assert (drx2 != null);
        buk buk2 = drx2.atB().e(this.YI.hoB);
        if (buk2 == null) {
            if (ayz2.Cq()) {
                this.a(ayz2, false);
            }
            this.aAC();
            return;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lfH)) {
            if (drx2 instanceof beo) {
                beo beo2 = (beo)drx2;
                if (!beo2.KB() && beo2.Kw() != null) {
                    beo2.Kw().bRB().s(this.YI.TargetPosition, this.YI.hoC);
                }
            } else assert (false);
            this.aAC();
            return;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lgA)) {
            beo beo3;
            if (drx2 instanceof beo && !(beo3 = (beo)drx2).KB() && beo3.Kw() != null && beo3.Kw().bRJ() != null) {
                beo3.Kw().bRJ().gr(buk2.br());
            }
            this.aAC();
            return;
        }
        if (hsj.bvW().containsKey(buk2.br())) {
            if (drx2 instanceof beo) {
                beo beo4 = (beo)drx2;
                if (!beo4.KB()) {
                    bgp bgp2 = (bgp)this.MessageDelegator.a(26372, this.getGUID(), beo4.getGUID());
                    bgp2.ahJ = buk2.br();
                    beo4.Kw().receiveMessage(bgp2);
                }
            } else assert (false);
            this.aAC();
            return;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lgp)) {
            beo beo5;
            if (drx2 instanceof beo && !(beo5 = (beo)drx2).KB() && beo5.Kw() != null && beo5.Kw().bRC() != null) {
                beo5.Kw().bRC().Bn(buk2.br());
            }
            this.aAC();
            return;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lfa)) {
            if (drx2 instanceof beo) {
                beo beo6 = (beo)drx2;
                if (beo6.Kw() != null && !beo6.KB()) {
                    beo6.Kw().bRq().iL(buk2.br());
                }
            } else assert (false);
            this.aAC();
            return;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lfI)) {
            if (drx2 instanceof beo) {
                beo beo7 = (beo)drx2;
                if (beo7.Kw() != null && !beo7.KB()) {
                    beo7.Kw().bRB().h(buk2.br(), this.YI.aCl);
                }
            } else assert (false);
            this.aAC();
            return;
        }
        ajo ajo2 = drx2.eR().rK().ccX().iA(buk2.getGUID());
        if (ajo2 == null) {
            if (ayz2.Cq()) {
                this.a(ayz2, false);
            }
            this.aAC();
            return;
        }
        SFGUID sFGUID = drx2.eR().rK().getGUID();
        if ((float)buk2.eo() > 1.0f) {
            this.YK = (gyo)this.MessageDelegator.a(7953, this.GUID, sFGUID);
            this.YK.Mb = this.YI.hoB;
            this.YK.ahZ = ajo2;
            this.YK.hNM = 1;
            this.YK.hNN = false;
        } else {
            this.YJ = (dwb)this.MessageDelegator.a(9232, this.GUID, this.fuC.getGUID());
            this.YJ.bt = lmr.lnN;
            this.YJ.aYS = 8;
            this.YJ.SourceObjectGUID = this.GUID;
            this.YJ.TargetObjectGUID = this.YI.hoB;
            this.YJ.eIf = drx2.br();
            this.YJ.Mc = this.YJ.aNO = drx2.eR().rK().getGUID();
            this.YJ.Mb = this.YI.hoB;
            this.YJ.ahZ = ajo2;
        }
        if (ResourceTree.isDescendant(buk2.br(), lft.lcN)) {
            this.Ti = buk2.br();
            this.cH(buk2.br());
        } else {
            if (ayz2.Cq()) {
                this.a(ayz2, false);
            }
            this.aAC();
        }
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        switch (sFMessageBase.caC()) {
            case 1037: {
                this.a((bdu)sFMessageBase);
                break;
            }
            case 5634: {
                this.a((kjg)sFMessageBase);
                break;
            }
            case 7946: {
                this.a((kvq)sFMessageBase);
                break;
            }
            case 9219: {
                this.a((aw)sFMessageBase);
                break;
            }
            default: {
                super.receiveMessage(sFMessageBase);
            }
        }
    }

    @Override
    public final void setScheduledForRemoval() {
        if (this.YJ != null && this.YJ.ahZ != null) {
            this.a(this.YJ.aNO, this.YJ.Mb, this.YJ.ahZ);
        }
        if (this.YK != null && this.YK.ahZ != null) {
            this.a(this.YK.alC(), this.YK.Mb, this.YK.ahZ);
        }
    }

    private void cH(int n2) {
        assert (this.YI != null);
        assert (this.YI.TargetPosition != null);
        assert (this.YI.hoC != null);
        if (ResourceTree.isDescendant(n2, lft.lcO)) {
            this.b(this.YI.hoB, 1, YH);
        } else if (ResourceTree.isDescendant(n2, lft.lcP)) {
            this.b(this.YI.hoB, 2, bbb.buA);
        } else if (ResourceTree.isDescendant(n2, lft.lcQ)) {
            int[] nArray = new int[]{1360, 9472, 9552};
            this.b(this.YI.hoB, 3, nArray);
        } else if (ResourceTree.isDescendant(n2, lft.lcR)) {
            int[] nArray = new int[]{1360, 9472, 9568};
            this.b(this.YI.hoB, 4, nArray);
        } else {
            if (this.YI.Cq()) {
                this.a(this.YI, false);
            }
            this.aAC();
        }
    }

    private dsy a(int n2, dsy[] dsyArray) {
        assert (n2 > 0);
        assert (dsyArray != null);
        int n3 = dsyArray.length;
        for (int i2 = 0; i2 < n3; ++i2) {
            if (dsyArray[i2] == null || dsyArray[i2].getType() != n2) continue;
            return dsyArray[i2];
        }
        return null;
    }

    private int b(int n2, dsy[] dsyArray) {
        dsy dsy2 = this.a(n2, dsyArray);
        if (dsy2 == null) {
            return -1;
        }
        switch (n2) {
            case 9488: {
                efr efr2 = (efr)dsy2;
                return (int)efr2.OX();
            }
            case 9504: {
                eme eme2 = (eme)dsy2;
                return ResourceTree.getType(eme2.getStringValue());
            }
            case 9536: {
                eme eme3 = (eme)dsy2;
                return ResourceTree.getType(eme3.getStringValue());
            }
            case 9520: {
                eme eme4 = (eme)dsy2;
                return ResourceTree.getType(eme4.getStringValue());
            }
            case 9552: {
                eme eme5 = (eme)dsy2;
                return ResourceTree.getType(eme5.getStringValue());
            }
            case 9568: {
                eme eme6 = (eme)dsy2;
                return ResourceTree.getType(eme6.getStringValue());
            }
        }
        return -1;
    }

    private float b(dsy[] dsyArray) {
        efr efr2 = (efr)this.a(9472, dsyArray);
        if (efr2 == null) {
            return 0.0f;
        }
        return efr2.OX();
    }

    private String c(dsy[] dsyArray) {
        eme eme2 = (eme)this.a(1360, dsyArray);
        if (eme2 == null) {
            return null;
        }
        return eme2.getStringValue();
    }

    private void a(aw aw2) {
        if (aw2.bs && this.YJ != null) {
            this.YJ.ahZ = null;
        }
        if (this.YI.Cq()) {
            this.a(this.YI, aw2.bs);
        }
        this.aAC();
    }

    private void a(kvq kvq2) {
        if (kvq2.FO == 7) {
            if (kvq2.fm) {
                // empty if block
            }
            if (this.YI.Cq()) {
                this.a(this.YI, kvq2.fm);
            }
        }
        this.aAC();
    }

    private void a(bdu bdu2) {
        assert (this.YJ != null || this.YK != null);
        if (bdu2.bT == null) {
            this.aAC();
            return;
        }
        if (bdu2.clU) {
            if (this.YJ != null) {
                this.MessageDelegator.x(this.YJ);
            } else {
                this.MessageDelegator.x(this.YK);
            }
            ifr ifr2 = (ifr)this.MessageDelegator.a(3597, this.GUID, bvd.cZm);
            ifr2.kT = bvd.dO(this.YI.SourceObjectGUID);
            ifr2.aCl = this.YI.aCl;
            ifr2.Ti = this.Ti;
            this.MessageDelegator.w(ifr2);
        } else {
            if (this.YI.Cq()) {
                this.a(this.YI, false);
            }
            this.aAC();
        }
    }

    private void a(kjg kjg2) {
        switch (kjg2.ac()) {
            case 1: {
                dsy[] dsyArray = kjg2.jZ;
                if (dsyArray == null) {
                    this.aAC();
                    return;
                }
                String string = this.c(dsyArray);
                int n2 = this.b(9504, dsyArray);
                int n3 = this.b(9488, dsyArray);
                float f2 = this.b(dsyArray);
                boolean bl2 = true;
                if (string == null) {
                    bl2 = false;
                } else if (n2 <= 0) {
                    bl2 = false;
                } else if (n3 < 0) {
                    bl2 = false;
                } else if (f2 < 0.0f) {
                    bl2 = false;
                }
                if (!bl2) {
                    if (this.YI.Cq()) {
                        this.a(this.YI, false);
                    }
                    this.aAC();
                    return;
                }
                // figurine placement: the ship goes to the aim point, only on open water
                DfFigurinePlacement.Spot spot1 = DfFigurinePlacement.place(true, n2, this.YI.TargetPosition, this.YI.hoC, this.YI.aCl, this.MessageDelegator.br(this.YI.SourceObjectGUID));
                if (spot1 == null) {
                    if (this.YI.Cq()) {
                        this.a(this.YI, false);
                    }
                    this.aAC();
                    return;
                }
                fja fja2 = (fja)this.MessageDelegator.a(3073, this.GUID, bvd.cWt);
                fja2.ResourceType = n2;
                fja2.geU = n3;
                fja2.Position = spot1.pos;
                fja2.Rotation = spot1.rot;
                fja2.Lf = string;
                fja2.Ld = f2;
                fja2.vK = bvd.dO(this.getGUID());
                this.MessageDelegator.w(fja2);
                break;
            }
            case 2: {
                dsy[] dsyArray = kjg2.jZ;
                if (dsyArray == null) {
                    this.aAC();
                    return;
                }
                String string = this.c(dsyArray);
                int n4 = this.b(9536, dsyArray);
                int n5 = this.b(9520, dsyArray);
                float f3 = this.b(dsyArray);
                boolean bl3 = true;
                if (string == null) {
                    bl3 = false;
                } else if (n4 <= 0) {
                    bl3 = false;
                } else if (n5 <= 0) {
                    bl3 = false;
                } else if (f3 < 0.0f) {
                    bl3 = false;
                }
                if (!bl3) {
                    if (this.YI.Cq()) {
                        this.a(this.YI, false);
                    }
                    this.aAC();
                    return;
                }
                khv khv2 = (khv)this.MessageDelegator.a(8449, this.GUID, bvd.cWv);
                khv2.S(n4);
                khv2.Hl(n5);
                khv2.setPosition(this.YI.TargetPosition);
                khv2.setRotation(this.YI.hoC);
                khv2.gM(true);
                khv2.nH(true);
                khv2.eu(null);
                khv2.ep(false);
                khv2.Lf = string;
                khv2.Ld = f3;
                this.MessageDelegator.w(khv2);
                break;
            }
            case 3: {
                dsy[] dsyArray = kjg2.jZ;
                if (dsyArray == null) {
                    this.aAC();
                    return;
                }
                String string = this.c(dsyArray);
                int n6 = this.b(9552, dsyArray);
                float f4 = this.b(dsyArray);
                String string2 = ResourceTree.getName(n6);
                boolean bl4 = true;
                if (string == null) {
                    bl4 = false;
                } else if (n6 <= 0) {
                    bl4 = false;
                } else if (!ResourceTree.b(n6, lft.kYe, false)) {
                    bl4 = false;
                } else if (f4 < 0.0f) {
                    bl4 = false;
                }
                if (!bl4) {
                    if (this.YI.Cq()) {
                        this.a(this.YI, false);
                    }
                    this.aAC();
                    return;
                }
                // figurine placement: the mount goes to the aim point (never refused; no free spot = the old point)
                DfFigurinePlacement.Spot spot3 = DfFigurinePlacement.place(false, n6, this.YI.TargetPosition, this.YI.hoC, this.YI.aCl, this.MessageDelegator.br(this.YI.SourceObjectGUID));
                ink ink2 = (ink)this.MessageDelegator.a(14593, this.GUID, bvd.cWy);
                ink2.ResourceType = n6;
                ink2.Position = spot3.pos;
                ink2.Rotation = spot3.rot;
                ink2.Lf = string;
                ink2.Ld = f4;
                ink2.vK = bvd.dO(this.getGUID());
                this.MessageDelegator.w(ink2);
                break;
            }
            case 4: {
                dsy[] dsyArray = kjg2.jZ;
                if (dsyArray == null) {
                    this.aAC();
                    return;
                }
                String string = this.c(dsyArray);
                int n7 = this.b(9568, dsyArray);
                float f5 = this.b(dsyArray);
                boolean bl5 = true;
                if (string == null) {
                    bl5 = false;
                } else if (n7 <= 0) {
                    bl5 = false;
                } else if (f5 < 0.0f) {
                    bl5 = false;
                }
                if (!bl5) {
                    if (this.YI.Cq()) {
                        this.a(this.YI, false);
                    }
                    this.aAC();
                    return;
                }
                dzp dzp2 = (dzp)this.MessageDelegator.a(17665, this.GUID, bvd.cWx);
                dzp2.ResourceType = n7;
                dzp2.Position = this.YI.TargetPosition;
                dzp2.Rotation = this.YI.hoC;
                dzp2.Lf = string;
                dzp2.Ld = f5;
                dzp2.vK = bvd.dO(this.getGUID());
                this.MessageDelegator.w(dzp2);
                break;
            }
            default: {
                return;
            }
        }
    }

    private void a(SFGUID sFGUID, SFGUID sFGUID2, ajo ajo2) {
        assert (sFGUID != null);
        assert (sFGUID2 != null);
        assert (ajo2 != null);
        fnm fnm2 = (fnm)this.MessageDelegator.a(7952, this.GUID, sFGUID);
        fnm2.ie = new SFGUID[]{sFGUID2};
        fnm2.eJx = new ajo[]{ajo2};
        this.MessageDelegator.w(fnm2);
    }
}

