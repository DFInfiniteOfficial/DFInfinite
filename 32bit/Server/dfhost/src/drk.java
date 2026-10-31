/*
 * Decompiled with CFR 0.152. Server override (GameLogic) - [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md]:
 * atv() (performSkillCheck of SFContainerSpell / SFContainerMissileSpell, the "fizzle" roll) still computes the chance and
 * rolls as the original, but the result goes through DfCombatTuning.spellCheck: with -Ddfhost.combat.spellFizzle=false
 * (default) a spell never fizzles. Everything else is the jar's class unchanged.
 */
import spenefett.gamelogic.framework.object.skill.util.SFSkillExtension$ExtensionType;

public class drk
extends bib {
    private float aaD = 0.0f;
    private float dwx = 0.0f;
    private float aaE = 0.0f;
    private float aaF = 0.0f;
    private float eBH = 0.0f;
    private float aaG = 0.0f;
    private float aaH = 0.0f;
    private float aaI = 0.0f;
    private float eBI = 0.0f;
    private int dvd = 0;

    public float Zs() {
        return this.aaD;
    }

    public void au(float f2) {
        this.aaD = f2;
    }

    public float abf() {
        return this.dwx;
    }

    public void dv(float f2) {
        this.dwx = f2;
    }

    public float atq() {
        return this.aaE;
    }

    public void av(float f2) {
        this.aaE = f2;
    }

    public float atr() {
        return this.aaF;
    }

    public void aw(float f2) {
        this.aaF = f2;
    }

    public float ats() {
        return this.eBH;
    }

    public void fa(float f2) {
        this.eBH = f2;
    }

    public float att() {
        return this.aaG;
    }

    public void ax(float f2) {
        this.aaG = f2;
    }

    public float aoC() {
        return this.aaH;
    }

    public void ay(float f2) {
        this.aaH = f2;
    }

    public float Zt() {
        return this.aaI;
    }

    public void az(float f2) {
        this.aaI = f2;
    }

    public float atu() {
        return this.eBI;
    }

    public void fb(float f2) {
        this.eBI = f2;
    }

    public int aaE() {
        return this.dvd;
    }

    public void kI(int n2) {
        this.dvd = n2;
    }

    @Override
    public float D(int n2) {
        switch (n2) {
            case 2: {
                return this.aaD;
            }
            case 3: {
                return this.dwx;
            }
            case 4: {
                return this.aaE;
            }
            case 5: {
                return this.aaF;
            }
            case 7: {
                return this.eBH;
            }
            case 8: {
                return this.aaG;
            }
            case 9: {
                return this.aaH;
            }
            case 10: {
                return this.aaI;
            }
            case 11: {
                return this.eBI;
            }
        }
        return super.D(n2);
    }

    @Override
    protected void a(oe oe2) {
        oe2.SourcePosition = this.HM.bWI().bu() != null ? this.HM.bWI().bu().getPosition() : oe2.TargetPosition;
        oe2.IW = this.HM.bWI().getGUID();
        oe2.IX = this.HM.bWI().getObjectType();
        oe2.IY = this.SkillType;
        oe2.IZ = djw.c((kor)this, 1285);
        oe2.Magnitude = dzg.pD(this.SkillType) ? djw.c((kor)this, 1294) : djw.c((kor)this, 1283);
        oe2.Duration = this.HG(this.dvd);
        float f2 = this.Nf();
        if (f2 > 0.0f) {
            oe2.Magnitude *= f2;
        }
        if (this.HM.e(this.SkillType, SFSkillExtension$ExtensionType.EXTRA_DAMAGE)) {
            oe2.Magnitude *= 1.1f;
        }
    }

    @Override
    protected void a(kor kor2) {
        super.a(kor2);
        drk drk2 = (drk)kor2;
        drk2.au(this.aaD);
        drk2.dv(this.dwx);
        drk2.av(this.aaE);
        drk2.aw(this.aaF);
        drk2.fa(this.eBH);
        drk2.ax(this.aaG);
        drk2.ay(this.aaH);
        drk2.az(this.aaI);
        drk2.fb(this.eBI);
        drk2.kI(this.dvd);
    }

    @Override
    protected final boolean atv() {
        assert (Xl.isDescendant(this.SkillType, arc.aSL));
        if (!djw.am(0, 1288)) {
            dkh.c(5, "SFContainerSpell", "performSkillCheck() SkillFunction '" + dzg.nv(1288) + "' was not defined.");
            return false;
        }
        float f2 = djw.c((kor)this, 1288);
        return DfCombatTuning.spellCheck(this.getName(), f2, this.bw(f2));
    }
}

