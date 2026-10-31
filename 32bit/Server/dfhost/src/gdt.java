/*
 * [gank timer 2026-10-22, notes/gank_mode.md] SERVER-SIDE override of gdt (SFGamelogicFunction). Source:
 * Source/java_merged/gdt.java (CFR 0.152), one change: the knocked-down ("gank mode") durations bci() (120 s) and
 * bcj() (15 s, short timer) come from DfGank (-Ddfhost.gank.seconds / -Ddfhost.gank.shortSeconds).
 * Installed in Source/server_host/classes only. Never copy it to a client override tree.
 */
import java.util.Map;
import spenefett.gamelogic.framework.object.skill.SFSkillFunctionConstants$SpecialCheckTypes;

public class gdt {
    private static Map hgb = kvs.cgz();
    private static dux Xl = hsj.bvK();

    private gdt() {
    }

    public static float vF(int n2) {
        switch (n2) {
            case 1: {
                return gdt.bch();
            }
            case 3: {
                return gdt.bci();
            }
            case 4: {
                return gdt.bcj();
            }
        }
        dkh.c(5, "SFGamelogicFunction", "computeFunction() Could not find function '" + kjo.Hq(n2) + "'");
        return 0.0f;
    }

    public static float a(int n2, drx drx2) {
        return gdt.a(n2, drx2, 0);
    }

    public static float a(int n2, drx drx2, int n3) {
        if (drx2 == null) {
            dkh.c(5, "SFGamelogicFunction", "computeFunction() CreaturObject is null.");
            return 0.0f;
        }
        if (!gdt.d(drx2)) {
            dkh.c(5, "SFGamelogicFunction", "computeFunction() CreaturObject is not properly initialized.");
            return 0.0f;
        }
        if (n3 < 0) {
            dkh.c(5, "SFGamelogicFunction", "computeFunction() SkillType is invalid.");
            return 0.0f;
        }
        switch (n2) {
            case 2: {
                return gdt.a(drx2, n3);
            }
            case 5: {
                return gdt.b(drx2, n3);
            }
            case 6: {
                return gdt.c(drx2, n3);
            }
            case 7: {
                return gdt.d(drx2, n3);
            }
            case 8: {
                return gdt.e(drx2, n3);
            }
        }
        dkh.c(5, "SFGamelogicFunction", "computeFunction() Could not find function '" + kjo.Hq(n2) + "'");
        return 0.0f;
    }

    private static float bch() {
        float f2 = 10.0f;
        return f2;
    }

    private static float a(drx drx2, int n2) {
        float f2 = drx2.aup().q(352);
        float f3 = 0.2f - 0.008f * f2;
        return f3;
    }

    private static float bci() {
        return DfGank.durationSeconds(false);   // game: 120.0f
    }

    private static float bcj() {
        return DfGank.durationSeconds(true);    // game: 15.0f
    }

    private static float b(drx drx2, int n2) {
        float f2;
        float f3 = drx2.aup().q(848);
        float f4 = gdt.vG(n2);
        float f5 = gdt.a(0.0f, f3 + f4, gdt.oa(5));
        float f6 = f2 = gdt.b(0.5f, f5, gdt.oa(5));
        return f6;
    }

    private static float c(drx drx2, int n2) {
        float f2 = gdt.a(drx2, SFSkillFunctionConstants$SpecialCheckTypes.TOTAL_ENCUMBRANCE);
        float f3 = drx2.aty().Gx(71899289);
        float f4 = (50.0f - f2) * (1.0f - 0.375f * (f3 / 100.0f));
        float f5 = gdt.b(0.0f, f4, gdt.oa(6));
        float f6 = -1.6f * f5;
        return f6;
    }

    private static float d(drx drx2, int n2) {
        float f2;
        float f3 = gdt.a(drx2, SFSkillFunctionConstants$SpecialCheckTypes.TOTAL_ENCUMBRANCE);
        float f4 = drx2.aty().Gx(433692538);
        float f5 = f3 - f4 / 5.0f;
        float f6 = f2 = gdt.a(0.0f, f5, gdt.oa(7));
        return f6;
    }

    private static float e(drx drx2, int n2) {
        float f2 = drx2.aty().Gx(898588411);
        float f3 = gdt.a(drx2, SFSkillFunctionConstants$SpecialCheckTypes.TOTAL_ENCUMBRANCE);
        float f4 = f2 - f3 + 50.0f;
        float f5 = gdt.b(0.0f, f4, gdt.oa(8));
        float f6 = -0.75f * f5;
        return f6;
    }

    private static boolean d(drx drx2) {
        if (drx2 == null) {
            dkh.c(5, "SFGamelogicFunction", "checkCreatureObject() CreatureObject is null.");
            return false;
        }
        if (drx2.eR() == null) {
            dkh.c(5, "SFGamelogicFunction", "checkCreatureObject() InventoryManager is null.");
            return false;
        }
        if (drx2.eR().rK() == null) {
            dkh.c(5, "SFGamelogicFunction", "checkCreatureObject() Inventory is null.");
            return false;
        }
        return true;
    }

    private static float a(float f2, float f3, boolean bl2) {
        if (f2 >= f3) {
            return f2;
        }
        return f3;
    }

    private static float b(float f2, float f3, boolean bl2) {
        if (f2 <= f3) {
            return f2;
        }
        return f3;
    }

    private static float vG(int n2) {
        big big2 = (big)Xl.pi(n2);
        if (big2 == null) {
            dkh.c(5, "SFGamelogicFunction", "getSkillTreeProperty() SkillType is invalid.");
            return 0.0f;
        }
        return big2.Nt();
    }

    private static float a(drx drx2, SFSkillFunctionConstants$SpecialCheckTypes sFSkillFunctionConstants$SpecialCheckTypes) {
        switch (sFSkillFunctionConstants$SpecialCheckTypes) {
            case TOTAL_ENCUMBRANCE: {
                return gdt.e(drx2);
            }
        }
        dkh.c(5, "SFGamelogicFunction", "getSpecialCheckValue() Invalid specialchecktype provided: " + (Object)((Object)sFSkillFunctionConstants$SpecialCheckTypes));
        return 0.0f;
    }

    private static float e(drx drx2) {
        return drx2.atL();
    }

    public static void a(eeo eeo2) {
        if (eeo2 == null) {
            dkh.c(5, "SFGamelogicFunction", "addGamelogicFunctionRule() Rule is null.");
            return;
        }
        if (gdt.vH(eeo2.fgG)) {
            dkh.c(5, "SFGamelogicFunction", "addGamelogicFunctionRule() The rule has already been added.");
            dkh.c(5, "SFGamelogicFunction", "addGamelogicFunctionRule() " + eeo2);
            return;
        }
        hgb.put(eeo2.fgG, eeo2);
    }

    public static boolean vH(int n2) {
        if (n2 <= 0) {
            dkh.c(5, "SFGamelogicFunction", "containsGamelogicFunctionRule() GamelogicFunctionType is invalid.");
            return false;
        }
        return hgb.containsKey(n2);
    }

    private static boolean oa(int n2) {
        eeo eeo2 = (eeo)hgb.get(n2);
        if (eeo2 != null) {
            return eeo2.egj;
        }
        return false;
    }
}

