/*
 * [ai ranged strafe 2026-10-28] SERVER-SIDE override of lqx (SFAITactic, the base of every monster tactic), AI node only.
 * Source: the CFR 0.152 decompile of test1048.jar lqx (main build Source/java_1048debug/lqx.java; same jar on both builds); the rest of the
 * class is the decompile unchanged (javap-compared with the jar's lqx: equivalent code).
 *
 * Problem: ranged monsters "walk in place" while shooting / casting. The ranged actions (RANGE_ATTACK cqj, FORCED_RANGE_ATTACK
 * cpX, MAGIC_OFFENSIVE cqc, FORCED_MAGIC_ATTACK cpZ, RAW_MAGIC_ATTACK cpY) all end in the private a(ActionID), which stopped
 * the movement skill on every action change and on a 1 % roll per tick, and started a strafe only on a 0.5 % roll per tick.
 * The walk controller needs ~0.3 s of continuous pushes to reach speed, so the start / stop flapping showed as a walking
 * animation with (almost) no displacement; most of the time the archer simply stood.
 *
 * Change (dfhost.ai.rangedStrafe, default on): for those ranged actions a() keeps the per-tick turn toward the target
 * (map.cva) - the 4.4 degree facing gate (xp.b) that decides the shot is untouched in cqj / cpX / cqc - but instead of
 * stop() it holds ONE movement choice for 1-2 s: strafe left / right while that side is clear (xp.po / xp.pp = fzn side
 * probe 2 radii out, other monsters included), back up while the target is closer than backDistance (xp.pr), or stand
 * (standChance). It stops when every side is blocked, and a choice that does not move the monster (the walk controller
 * refuses: wall / ledge / no ground) is dropped and that side blocked for 3 s. Quadrupeds (ctL) and the cua() monsters keep
 * the original code. cqm (STOP) of a ranged tactic keeps a running strafe hold for its remaining time while the target is
 * still known (the gate closing for a tick while turning is no reason to stop) - dfhost.ai.rangedStrafe.holdThroughStop.
 * Melee tactics never reach these paths (COWARD_ATTACK, BAD_PATH, STAY_COVERED keep the original a()).
 * Switches (-D on the AI node): dfhost.ai.rangedStrafe=false (original behaviour), dfhost.ai.rangedStrafe.magic=false (casters
 * keep the original), dfhost.ai.rangedStrafe.holdThroughStop=false, dfhost.ai.rangedStrafe.backDistance (10 m),
 * dfhost.ai.rangedStrafe.standChance (0.15).
 */
import spenefett.gamelogic.framework.object.ai.monster.tactics.SFAITactic$ActionID;
import spenefett.gamelogic.framework.object.ai.monster.tactics.SFAITactic$SFAITacticType;
import spenefett.gamelogic.framework.object.ai.monster.tactics.SFAITactic$StuckMoveType;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.framework.object.skill.SFSkillConstants$MagicSkillCategoryTypes;
import spenefett.gamelogic.message.ai.SFAIMoveMessage$SFAIMoveDirectionTypes;
import spenefett.gamelogic.message.ai.SFAIMoveMessage$SFAIMoveModeTypes;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public abstract class lqx {
    public SFAITactic$ActionID lrG;
    private float lrH;
    protected int lrI = 0;
    protected int lrJ = 0;
    protected lzi WU;
    protected double lrK;
    protected double lrL;
    protected float lrM;
    protected double lrN;
    protected SFAITactic$StuckMoveType lrO;
    protected float lrP;
    protected float lrQ;
    protected float lrR = Float.MAX_VALUE;
    protected float lrS = Float.MAX_VALUE;
    protected SFVector2 lrT = new SFVector2();
    protected SFVector3 lrU = new SFVector3();
    protected SFVector3 lrV = new SFVector3();
    protected double lrW = 4.0;
    protected boolean lrX = false;
    protected boolean lrY = false;
    SFAITactic$SFAITacticType lrZ;
    // [ai ranged strafe 2026-10-28] switches + the per-tactic movement hold (see the header)
    static final boolean DF_STRAFE = !"false".equalsIgnoreCase(System.getProperty("dfhost.ai.rangedStrafe", "true"));
    static final boolean DF_STRAFE_MAGIC = !"false".equalsIgnoreCase(System.getProperty("dfhost.ai.rangedStrafe.magic", "true"));
    static final boolean DF_HOLD_THROUGH_STOP = !"false".equalsIgnoreCase(System.getProperty("dfhost.ai.rangedStrafe.holdThroughStop", "true"));
    static final float DF_BACK_DIST = dfFloat("dfhost.ai.rangedStrafe.backDistance", 10.0f);
    static final double DF_STAND = dfFloat("dfhost.ai.rangedStrafe.standChance", 0.15f);
    private static final int DF_NONE = -1, DF_STAND_STILL = 0, DF_LEFT = 1, DF_RIGHT = 2, DF_BACK = 3;
    private int dfMove = -1;
    private double dfHoldUntil;
    private double dfLastTick = -1.0;
    private double dfCheckAt;
    private float dfCheckX;
    private float dfCheckZ;
    private final double[] dfBlocked = new double[4];

    public static lqx a(SFAITactic$SFAITacticType sFAITactic$SFAITacticType, lzi lzi2, boolean bl2) {
        switch (sFAITactic$SFAITacticType) {
            case TACTIC_FIND_COVER: {
                return new ejc(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DANCE: {
                return new ede(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FOLLOW: {
                return new lqk(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_PATROL: {
                return new gak(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DUEL_MELEE: {
                return new fw(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DUEL_MAGIC: {
                return new ekq(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_AGGRESSIVE_MELEE: 
            case TACTIC_ANTITANK_MELEE: {
                return new kg(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FRENZY_MELEE: {
                return new cdt(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FRENZY_MAGIC_SHORT: 
            case TACTIC_FRENZY_MAGIC_LONG: {
                return new hoe(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DEFENSIVE_MELEE: {
                return new jvw(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_IDLE: {
                return new bip(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DIGGER_IDLE: {
                return new gsd(lzi2, sFAITactic$SFAITacticType, bl2);
            }
            case TACTIC_DIGGER_MELEE: {
                return new ewl(lzi2, sFAITactic$SFAITacticType, bl2);
            }
            case TACTIC_PROTECTED_IDLE: {
                return new frk(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_GO_HOME: {
                return new asc(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_ANTITANK_RANGE: 
            case TACTIC_RANGE: {
                return new gob(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_ANTITANK_COWARD_MELEE: 
            case TACTIC_COWARD_MELEE: {
                return new bvl(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_HITANDRUN_MAGIC: 
            case TACTIC_HITANDRUN_RANGE: {
                return new kgl(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_PANIC: {
                return new kpl(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_OFFENSIVE_LONG_RANGE_MAGIC: 
            case TACTIC_OFFENSIVE_SHORT_RANGE_MAGIC: 
            case TACTIC_DEBUFF_RANGE_MAGIC: 
            case TACTIC_ANTITANK_MAGIC: {
                return new eci(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_BUFF_RANGE_MAGIC: 
            case TACTIC_HEAL_RANGE_MAGIC: {
                return new fgg(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_BUFF_SELF_MAGIC: 
            case TACTIC_HEAL_SELF_MAGIC: {
                return new aag(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_COMMAND: {
                return new cbk(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLYRANDOM: {
                return new jqn(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLYDIVE: {
                return new lpr(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLYATTACK: {
                return new ebs(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLYSTOP: {
                return new hjp(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLYSPIRAL_UP: {
                return new bex(lzi2, sFAITactic$SFAITacticType, bl2);
            }
            case TACTIC_FLYSPIRAL_DOWN: {
                return new kpp(lzi2, sFAITactic$SFAITacticType, bl2);
            }
            case TACTIC_SWIMATTACK: {
                return new ifv(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SWIMRANDOM: {
                return new lgr(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SWIMSPIRAL: {
                return new kcr(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_FLEESPAWN: {
                return new irj(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SEARCH_AND_DESTROY: {
                return new ilr(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SHORT_BURST: {
                return new ewu(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SIMPLE_WATER_AGGRESSIVE_MELEE: 
            case TACTIC_COMPLEX_WATER_AGGRESSIVE_MELEE: 
            case TACTIC_ANTITANK_WATER_AGGRESSIVE_MELEE: {
                return new krx(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_WATER_IDLE: {
                return new eyr(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_WATER_FLEE: {
                return new hky(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_LEVEL_UP: {
                return new kci(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SHADE_TELEPORT: {
                return new fji(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_SHADE_HIDE: 
            case TACTIC_SHADE_HIDE_AND_TELEPORT: {
                return new kon(lzi2, sFAITactic$SFAITacticType);
            }
            case TACTIC_DEMON_SPECIAL: {
                return new jdw(lzi2, sFAITactic$SFAITacticType);
            }
        }
        return null;
    }

    public lqx() {
        this.lrO = SFAITactic$StuckMoveType.NO_STUCK;
    }

    public boolean cpx() {
        return this.lrX;
    }

    public void cpy() {
        ++this.lrI;
    }

    public void cpz() {
        ++this.lrJ;
    }

    public boolean cpA() {
        if (this.j(0.0, 0.9)) {
            return false;
        }
        return this.WU.cpA();
    }

    public boolean cpB() {
        if (this.i(0.0, 0.9)) {
            return false;
        }
        return this.WU.cpB();
    }

    public boolean cpC() {
        if (this.i(0.0, 0.9)) {
            return false;
        }
        return this.WU.cpC();
    }

    public boolean cpD() {
        if (this.i(0.0, 0.9)) {
            return false;
        }
        return this.WU.cpD();
    }

    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (object == null) {
            return false;
        }
        if (!(object instanceof lqx)) {
            return false;
        }
        lqx lqx2 = (lqx)object;
        return !(this.lrZ == null ? lqx2.lrZ != null : !this.lrZ.equals((Object)lqx2.lrZ));
    }

    public boolean a(SFVector3 sFVector3, boolean bl2) {
        return false;
    }

    public abstract boolean execute();

    public abstract SFVector3 em();

    public void end() {
    }

    public void i(double d2) {
    }

    public int cpE() {
        return this.lrI;
    }

    public int cpF() {
        return this.lrJ;
    }

    public SFAITactic$ActionID cpG() {
        return this.lrG;
    }

    public SFVector3 cpH() {
        return this.lrU;
    }

    public float cpI() {
        return this.lrR;
    }

    public double cpJ() {
        return this.lrW;
    }

    public SFAITactic$SFAITacticType cpK() {
        return this.lrZ;
    }

    public boolean cpL() {
        return this.b(this.lrT, true);
    }

    public boolean cpM() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.ALWAYS_LOOK_ENEMY;
        this.WU.lDf.cva();
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean ke(float f2) {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.AVOID_NEAR_ENEMY;
        float f3 = 1.0f;
        if (this.lrG == sFAITactic$ActionID) {
            f3 = 1.5f;
        }
        if (this.lrR > f3 * f2) {
            return false;
        }
        if (!this.WU.ctl().py().KO() && !this.WU.ctl().py().bZX() && (double)this.lrM > 0.3) {
            return false;
        }
        if (this.i(0.8, 1.0)) {
            return false;
        }
        boolean bl2 = false;
        this.WU.lDf.cva();
        if (this.lrR < f2) {
            if (this.WU.ctL()) {
                if (this.i(0.0, 0.4)) {
                    bl2 = this.WU.lDf.cvd();
                }
            } else {
                double d2 = 0.2;
                double d3 = 0.4;
                double d4 = 0.6;
                if (this.WU.ctl().py().KO() || this.WU.ctl().py().bZX()) {
                    d2 = 0.35;
                    d3 = 0.7;
                    d4 = 0.9;
                }
                if (this.i(0.0, d2)) {
                    bl2 = this.WU.lDf.cvj();
                }
                if (this.i(d2, d3)) {
                    bl2 = this.WU.lDf.cvh();
                }
                if (this.i(d3, d4)) {
                    bl2 = this.WU.lDf.cvd();
                }
            }
        }
        if (!bl2) {
            this.WU.stop();
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpN() {
        if (!(this.WU.ctq().aRv() || this.WU.ctq().aRx() || this.WU.ctq().aRu())) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.BAD_PATH;
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpO() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (!this.WU.w(this.WU.ctl().ap(4.0f))) {
            return false;
        }
        this.WU.csI();
        return false;
    }

    public boolean v(kfz kfz2) {
        if (kfz2 == null) {
            return false;
        }
        if (this.WU.lDf == null) {
            return false;
        }
        if (!this.WU.w(kfz2)) {
            return false;
        }
        this.WU.csI();
        this.WU.lDf.dl(kfz2.getPosition());
        return true;
    }

    public boolean cpP() {
        if (this.i(0.0, 0.95)) {
            return false;
        }
        kfz kfz2 = this.WU.ctl().py();
        switch (this.lrZ) {
            case TACTIC_AGGRESSIVE_MELEE: 
            case TACTIC_RANGE: 
            case TACTIC_OFFENSIVE_LONG_RANGE_MAGIC: 
            case TACTIC_OFFENSIVE_SHORT_RANGE_MAGIC: 
            case TACTIC_DEBUFF_RANGE_MAGIC: {
                float f2;
                if (kfz2 == null) {
                    return false;
                }
                float f3 = this.WU.cts().bZF();
                if (f3 >= (f2 = kfz2.bZF()) * 1.05f) {
                    this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_COMBAT_WINNING, kfz2);
                } else if (f3 * 1.05f <= f2) {
                    this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_COMBAT_LOOSING, kfz2);
                } else if (f2 >= 0.99f) {
                    this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_BEGINNING, kfz2);
                }
                return true;
            }
            case TACTIC_DEFENSIVE_MELEE: 
            case TACTIC_HITANDRUN_MAGIC: 
            case TACTIC_HITANDRUN_RANGE: 
            case TACTIC_PANIC: 
            case TACTIC_SEARCH_AND_DESTROY: {
                if (kfz2 == null) {
                    this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_COMBAT_SURPRISE, null);
                } else {
                    float f4 = this.WU.cts().bZF();
                    if (f4 < kfz2.bZF() && hpf.btR() > (double)f4) {
                        this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_FLEEING, kfz2);
                    }
                }
                return true;
            }
            case TACTIC_FOLLOW: 
            case TACTIC_PATROL: 
            case TACTIC_IDLE: {
                this.WU.a(SFChatConstants$ChatNotificationType.NOTIFICATION_AI_TALK_IDLE, null);
                return true;
            }
        }
        return false;
    }

    public boolean cpQ() {
        if (!this.WU.ctq().px()) {
            return false;
        }
        return this.b(this.WU.ctf(), false);
    }

    public boolean cpR() {
        if (!this.WU.ctq().px()) {
            return false;
        }
        return this.b(this.WU.ctf(), true);
    }

    public boolean cpS() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.COWARD_ATTACK;
        if (this.WU.z(this.WU.ctl().py()) && this.WU.ctl().b(this.lrP, this.lrS)) {
            this.WU.csF();
            this.WU.m(false, false);
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpT() {
        if (!this.WU.ctq().px()) {
            return false;
        }
        return this.b(this.WU.ctg(), true);
    }

    public boolean cpU() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (this.WU.ctK()) {
            return false;
        }
        if (this.WU.ctM()) {
            return false;
        }
        if (this.WU.ctl().py() == null) {
            return false;
        }
        if (!this.WU.ctl().ps()) {
            return false;
        }
        if (!this.WU.cty()) {
            return false;
        }
        if (this.lrR < 4.0f) {
            return false;
        }
        if (this.lrR > 16.0f) {
            return false;
        }
        if (this.i(0.0, 0.8)) {
            return false;
        }
        return this.WU.cte();
    }

    public boolean cpV() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (this.WU.cte()) {
            this.cqt();
        }
        if (!this.WU.ctL()) {
            double d2 = -Math.PI + Math.PI * 2 * this.lrK;
            this.WU.lDf.ks((float)d2);
        }
        this.WU.stop();
        return true;
    }

    public boolean pk(boolean bl2) {
        if (this.WU.lDe == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.FLY;
        this.WU.lDe.ei(bl2);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpW() {
        return this.pk(true);
    }

    public boolean kf(float f2) {
        if (this.lrR > f2) {
            return false;
        }
        if (!this.WU.ctl().al(false)) {
            return false;
        }
        return this.b(this.lrT, true);
    }

    public boolean cpX() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.FORCED_RANGE_ATTACK;
        if (this.lrR < 7.5f) {
            return false;
        }
        if (this.WU.ctl().b(this.lrP, this.lrS) && this.lrR < 150.0f) {
            this.WU.csG();
            this.WU.m(false, true);
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpY() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.RAW_MAGIC_ATTACK;
        if (this.lrR < this.cqb()) {
            this.WU.csE();
            this.WU.csI();
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cpZ() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.FORCED_MAGIC_ATTACK;
        if (this.lrR < 7.5f) {
            return false;
        }
        if (this.WU.ctl().b(this.lrP, this.lrS) && this.lrR < this.cqb()) {
            this.WU.csE();
            this.WU.m(true, false);
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqa() {
        if (this.WU.ctl().b(this.lrP, this.lrS) && this.lrR < this.cqb()) {
            this.WU.csE();
            this.WU.csI();
        }
        return true;
    }

    public boolean kg(float f2) {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.MAGIC_FROM_ABOVE;
        if (this.lrP > f2) {
            return false;
        }
        if (this.lrR > 200.0f) {
            return false;
        }
        if (this.lrS < 25.0f) {
            return false;
        }
        this.WU.csE();
        this.WU.csI();
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    private float cqb() {
        float f2 = 100.0f;
        float f3 = this.WU.ctv();
        if ((double)f3 > 0.0) {
            f2 = f3;
        } else {
            if (this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_FRONT_SINGLEHIT || this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_FRONT_MULTIHIT) {
                f2 = 25.0f;
            }
            if (this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_AREA_OF_EFFECT) {
                f2 = 40.0f;
            }
            if (this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_AREA_OF_EFFECT_ITSELF) {
                f2 = 7.5f;
            }
        }
        return 0.9f * f2;
    }

    public boolean cqc() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.MAGIC_OFFENSIVE;
        if (!this.WU.ctl().b(this.lrP, this.lrS)) {
            return false;
        }
        if (this.lrR > this.cqb()) {
            return false;
        }
        if (this.lrR > 100.0f && this.WU.ctq().px() && this.i(0.0, 0.33)) {
            return false;
        }
        if (this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_AREA_OF_EFFECT_ITSELF && this.WU.ctl().b(this.lrU, 4.0f, true) && this.i(0.4, 1.0)) {
            return false;
        }
        if (this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_MISSILE_AREA_OF_EFFECT || this.WU.csJ() == SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_AREA_OF_EFFECT) {
            if (this.j(0.6, 1.0) && this.lrR < 7.5f) {
                return false;
            }
            if (this.j(0.4, 1.0) && this.WU.ctl().b(this.lrU, 4.0f, true)) {
                return false;
            }
        }
        this.WU.csE();
        if (!this.WU.m(true, false) && this.i(0.4, 1.0)) {
            return false;
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqd() {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.MAGIC_SELF;
        if (!this.WU.csI()) {
            return false;
        }
        this.lrG = sFAITactic$ActionID;
        return false;
    }

    public boolean cqe() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.MAGIC_SUPPORT;
        if (!this.WU.ctl().b(this.lrP, this.lrS)) {
            return false;
        }
        if (this.lrR > this.cqb()) {
            return false;
        }
        this.WU.csE();
        if (!this.WU.m(true, false)) {
            return false;
        }
        this.WU.lDf.cva();
        this.WU.stop();
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean kv(float f2) {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.WATER_MELEE;
        float f3 = 0.9f;
        if (this.lrG == sFAITactic$ActionID) {
            f3 = 1.0f;
        }
        if (!this.WU.b(this.WU.ctl().py(), f3)) {
            return false;
        }
        this.lrG = sFAITactic$ActionID;
        if (!this.WU.ctl().b(this.lrP * f2, this.lrS)) {
            return false;
        }
        this.WU.csF();
        if (this.WU.m(false, false)) {
            this.WU.lDf.cva();
            this.WU.stop();
            return true;
        }
        return false;
    }

    private boolean cqg() {
        if (this.WU.lDf == null) {
            return false;
        }
        boolean bl2 = false;
        if (this.WU.ctK() && this.WU.ctU()) {
            bl2 = true;
        }
        if (this.WU.ctO() && this.WU.ctV()) {
            bl2 = true;
        }
        if (!bl2) {
            return false;
        }
        this.WU.lDf.cva();
        if (this.WU.lDf.abG()) {
            this.WU.stop();
        }
        return true;
    }

    public boolean cqh() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (!this.WU.z(this.WU.ctl().py())) {
            return false;
        }
        if (!this.WU.ctl().b(this.lrP, this.lrS)) {
            return false;
        }
        this.WU.csF();
        this.WU.m(false, false);
        return false;
    }

    public boolean cqi() {
        if (this.lrY) {
            return false;
        }
        if (this.cpB() || this.cpA()) {
            this.lrY = true;
        }
        return true;
    }

    public boolean ci(double d2) {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.RANDOM_MOVEMENT;
        if (d2 > 0.2) {
            d2 = 0.2;
        }
        if (d2 < 0.0) {
            d2 = 0.0;
        }
        boolean bl2 = false;
        if (!this.WU.ctL() && !this.WU.cua()) {
            if (this.i(0.0, d2)) {
                bl2 = this.WU.lDf.cvj();
            }
            if (this.i(d2, 2.0 * d2)) {
                bl2 = this.WU.lDf.cvh();
            }
        }
        if (this.i(2.0 * d2, 5.0 * d2)) {
            bl2 = this.WU.lDf.cvf();
        }
        if (!bl2) {
            return false;
        }
        double d3 = Math.PI * 3 * this.lrL;
        if (d3 < Math.PI * 2) {
            this.WU.lDf.ks((float)d3);
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqj() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.RANGE_ATTACK;
        if (!this.WU.ctl().b(this.lrP, this.lrS)) {
            return false;
        }
        if (this.lrR > 150.0f) {
            return false;
        }
        this.WU.csG();
        if (!this.WU.m(false, true) && this.i(0.4, 1.0)) {
            return false;
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqk() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.SIMPLE_PATH_READY;
        if (!this.WU.ctq().px()) {
            return false;
        }
        if (this.WU.lDf.l(this.WU.ctf())) {
            this.WU.lDf.cvq();
        } else {
            this.WU.stop();
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cql() {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.STAY_COVERED;
        if (!this.WU.ctl().pt()) {
            return false;
        }
        this.a(sFAITactic$ActionID);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqm() {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.STOP;
        if (!(DF_HOLD_THROUGH_STOP && this.dfKeepHold())) {   // [ai ranged strafe 2026-10-28] was: always stop()
            this.WU.stop();
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqn() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (!this.WU.ctl().pn()) {
            return false;
        }
        if (this.cqg()) {
            return false;
        }
        this.WU.lDf.pT(false);
        return true;
    }

    public boolean pl(boolean bl2) {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.STOP_NEAR_ENEMY;
        if (this.WU.ctl().pn()) {
            return false;
        }
        if (bl2 && !this.WU.ctl().al(false)) {
            return false;
        }
        if (this.cqg()) {
            return true;
        }
        this.WU.lDf.cva();
        boolean bl3 = false;
        if (!this.WU.ctL() && (this.WU.ctl().c(this.lrM, this.lrS) || this.WU.ctl().py().KO())) {
            double d2 = 0.2;
            double d3 = 0.4;
            if (this.WU.ctl().py().KO() || this.WU.ctl().py().bZX()) {
                d2 = 0.35;
                d3 = 0.7;
            }
            if (this.i(0.0, d2)) {
                bl3 = this.WU.lDf.cvj();
            }
            if (this.i(d2, d3)) {
                bl3 = this.WU.lDf.cvh();
            }
        }
        if (!bl3) {
            this.WU.stop();
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean cqo() {
        if (this.WU.lDf == null) {
            return false;
        }
        if (this.cqg()) {
            return true;
        }
        if (this.lrO == SFAITactic$StuckMoveType.NO_STUCK) {
            return false;
        }
        boolean bl2 = false;
        switch (this.lrO) {
            case TRY_JUMP_NOW: {
                bl2 = true;
                this.WU.lDf.cuX();
                this.cqs();
                break;
            }
            case TRY_JUMP_LATER: {
                if (this.lrN > (double)0.6f) {
                    bl2 = this.WU.lDf.cvd();
                    break;
                }
                if (this.lrN > (double)0.3f) {
                    bl2 = this.WU.lDf.cvf();
                    break;
                }
                bl2 = true;
                this.WU.lDf.cuX();
                this.cqs();
                break;
            }
            case TRY_LEFT: {
                bl2 = this.WU.lDf.cvi();
                break;
            }
            case TRY_RIGHT: {
                bl2 = this.WU.lDf.cvk();
                break;
            }
            case TRY_BACK: {
                bl2 = this.WU.lDf.cve();
            }
        }
        if (!bl2) {
            this.WU.stop();
        }
        this.lrG = SFAITactic$ActionID.STUCKED;
        return true;
    }

    public boolean cqp() {
        if (this.WU.lDg == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.SWIM;
        this.WU.lDg.Qz();
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    public boolean kh(float f2) {
        if (this.lrR > f2) {
            return false;
        }
        if (!this.WU.ctl().b(this.lrP, this.lrS)) {
            return false;
        }
        this.WU.csF();
        this.WU.m(false, false);
        return false;
    }

    public int hashCode() {
        int n2 = 31;
        int n3 = 1;
        n3 = 31 * n3 + (this.lrZ == null ? 0 : this.lrZ.hashCode());
        return n3;
    }

    public abstract void initialize();

    public boolean i(double d2, double d3) {
        return this.lrK >= d2 && this.lrK < d3;
    }

    public boolean j(double d2, double d3) {
        return this.lrL >= d2 && this.lrL < d3;
    }

    public boolean cqq() {
        if (!this.WU.ctq().px()) {
            return false;
        }
        return this.WU.ctq().aRs();
    }

    public abstract String name();

    public boolean rb() {
        return false;
    }

    public boolean aAh() {
        return false;
    }

    public boolean gP() {
        return false;
    }

    public boolean aDH() {
        return false;
    }

    public abstract boolean en();

    public void cqr() {
        this.lrI = 0;
        this.lrJ = 0;
    }

    public void cqs() {
        this.lrN = 0.0;
    }

    public void cqt() {
        this.lrK = hpf.btR();
        this.lrL = hpf.btR();
    }

    public void terminate() {
        this.WU = null;
    }

    public void cqu() {
        if (this.WU.ctl().py() == null) {
            return;
        }
        this.lrU.copyFrom(this.WU.ctl().pB());
        this.lrV.copyFrom(this.WU.ctl().pG());
        this.lrT.copyFrom(this.WU.ctl().pC());
        this.lrH = this.WU.ctl().pP();
        this.lrQ = this.WU.ctl().pQ();
        this.lrP = xp.a(this.WU.getPosition(), this.WU.bZC(), this.lrU);
        this.lrM = xp.a(this.lrU, this.lrH, this.WU.getPosition());
        this.lrR = this.WU.ctl().pz();
        this.lrS = this.WU.bZN().distanceLength(this.lrT);
    }

    public void k(double d2, double d3) {
        if (this.WU.lDf == null) {
            return;
        }
        this.lrN = this.WU.lDf.cuV() && this.lrO == SFAITactic$StuckMoveType.NO_STUCK ? (this.lrN += (double)(10.0f * (1.5f + hpf.btS())) * d2) : (this.lrN -= d2 / 2.0);
        if (this.lrN < 0.0) {
            this.lrN = 0.0;
        }
        if (this.lrN > 1.0) {
            this.lrN = 1.0;
        }
        if (this.lrN == 0.0) {
            this.lrO = SFAITactic$StuckMoveType.NO_STUCK;
        }
        if (this.lrO == SFAITactic$StuckMoveType.NO_STUCK && this.lrN == 1.0) {
            int n2 = hpf.btT() % 15;
            this.lrO = n2 < 2 ? SFAITactic$StuckMoveType.TRY_BACK : (n2 < 3 ? SFAITactic$StuckMoveType.TRY_LEFT : (n2 < 4 ? SFAITactic$StuckMoveType.TRY_RIGHT : (n2 < 11 ? SFAITactic$StuckMoveType.TRY_JUMP_NOW : SFAITactic$StuckMoveType.TRY_JUMP_LATER)));
            if (this.WU.ctL() && (this.lrO == SFAITactic$StuckMoveType.TRY_LEFT || this.lrO == SFAITactic$StuckMoveType.TRY_RIGHT)) {
                this.lrO = SFAITactic$StuckMoveType.TRY_BACK;
            }
            this.WU.ctw().a(this.WU.getPosition(), d3);
        }
    }

    private void a(SFAITactic$ActionID sFAITactic$ActionID) {
        if (this.WU.lDf == null) {
            return;
        }
        this.WU.lDf.cva();
        if (this.WU.ctL()) {
            this.WU.stop();
            return;
        }
        if (DF_STRAFE && dfRanged(sFAITactic$ActionID) && !this.WU.cua()) {   // [ai ranged strafe 2026-10-28]
            this.dfRangedMove();
            return;
        }
        boolean bl2 = this.WU.ctl().po();
        boolean bl3 = this.WU.ctl().pp();
        if (this.WU.ctl().c(this.lrM, this.lrS) || this.WU.ctl().py().KO() && this.lrR < 4.0f || this.lrI > 0 && this.j(0.0, 0.7)) {
            if (hpf.btR() < 0.005 && bl2) {
                this.WU.lDf.cvr();
            }
            if (hpf.btR() < 0.005 && bl3) {
                this.WU.lDf.cvs();
            }
        }
        boolean bl4 = false;
        if (!bl2 || !bl3) {
            bl4 = true;
        }
        if (hpf.btR() < 0.01) {
            bl4 = true;
        }
        if (sFAITactic$ActionID != this.lrG) {
            bl4 = true;
        }
        if (bl4) {
            this.WU.stop();
        }
    }

    // ---------------------------------------------------------------- [ai ranged strafe 2026-10-28] (see the header)

    private static float dfFloat(String key, float def) {
        try {
            String v = System.getProperty(key);
            return v == null ? def : Float.parseFloat(v.trim());
        } catch (RuntimeException e) {
            return def;
        }
    }

    /** the shooting / casting actions whose movement the hold replaces (melee never gets here) */
    private static boolean dfRanged(SFAITactic$ActionID id) {
        if (id == SFAITactic$ActionID.RANGE_ATTACK || id == SFAITactic$ActionID.FORCED_RANGE_ATTACK) {
            return true;
        }
        return DF_STRAFE_MAGIC && (id == SFAITactic$ActionID.MAGIC_OFFENSIVE || id == SFAITactic$ActionID.FORCED_MAGIC_ATTACK
                || id == SFAITactic$ActionID.RAW_MAGIC_ATTACK);
    }

    private void dfRangedMove() {
        double now = this.WU.ayN().TotalTime;
        if (this.dfLastTick < 0.0 || now - this.dfLastTick > 0.5) {
            this.dfMove = DF_NONE;   // a new engagement, or another action ran for a while: choose afresh
        }
        this.dfLastTick = now;
        if (this.dfMove > DF_STAND_STILL && !this.dfStillGood(now)) {
            this.dfMove = DF_NONE;
        }
        if (this.dfMove == DF_NONE || now >= this.dfHoldUntil) {
            this.dfChoose(now);
        }
        this.dfApply();
    }

    /** cqm (STOP) of a ranged tactic: keep a running strafe / back-up hold while it lasts and the target is known */
    private boolean dfKeepHold() {
        if (this.WU == null || this.WU.lDf == null || this.dfMove <= DF_STAND_STILL || this.dfLastTick < 0.0) {
            return false;
        }
        double now = this.WU.ayN().TotalTime;
        if (now - this.dfLastTick > 0.5 || now >= this.dfHoldUntil || this.WU.ctl() == null || this.WU.ctl().py() == null) {
            return false;
        }
        if (!this.dfStillGood(now)) {
            this.dfMove = DF_NONE;
            return false;
        }
        this.dfApply();
        return true;
    }

    /** the current movement choice is still clear and still moves the monster (walk controller refusals: wall / ledge / ground) */
    private boolean dfStillGood(double now) {
        if (!this.dfClear(this.dfMove)) {
            this.dfBlocked[this.dfMove] = now + 1.0;
            return false;
        }
        if (now < this.dfCheckAt) {
            return true;
        }
        SFVector3 p = this.WU.getPosition();
        if (p == null) {
            return true;
        }
        float dx = p.x - this.dfCheckX;
        float dz = p.z - this.dfCheckZ;
        if (dx * dx + dz * dz < 0.04f) {   // < 0.2 m in 0.5 s while told to move
            this.dfBlocked[this.dfMove] = now + 3.0;
            return false;
        }
        this.dfCheckX = p.x;
        this.dfCheckZ = p.z;
        this.dfCheckAt = now + 0.5;
        return true;
    }

    private boolean dfClear(int move) {
        switch (move) {
            case 1: {
                return this.WU.ctl().po();
            }
            case 2: {
                return this.WU.ctl().pp();
            }
            case 3: {
                return this.WU.ctl().pr();
            }
        }
        return true;
    }

    private boolean dfFree(int move, double now) {
        if (now < this.dfBlocked[move]) {
            return false;
        }
        if (!this.dfClear(move)) {
            this.dfBlocked[move] = now + 1.0;
            return false;
        }
        return true;
    }

    private void dfChoose(double now) {
        int prev = this.dfMove;
        int pick = DF_NONE;
        if (this.lrR < DF_BACK_DIST && this.dfFree(DF_BACK, now)) {
            pick = DF_BACK;
        } else if (prev != DF_STAND_STILL && hpf.btR() < DF_STAND) {
            pick = DF_STAND_STILL;
        } else {
            int first = prev == DF_LEFT || prev == DF_RIGHT ? (hpf.btR() < 0.65 ? 3 - prev : prev) : (hpf.btR() < 0.5 ? DF_LEFT : DF_RIGHT);
            if (this.dfFree(first, now)) {
                pick = first;
            } else if (this.dfFree(3 - first, now)) {
                pick = 3 - first;
            }
        }
        if (pick == DF_NONE) {
            pick = DF_STAND_STILL;   // both sides (and the back) blocked: stand, look again soon
        }
        this.dfMove = pick;
        if (pick == DF_STAND_STILL) {
            this.dfHoldUntil = now + 0.6 + 0.6 * hpf.btR();
        } else {
            this.dfHoldUntil = now + 1.0 + hpf.btR();
            SFVector3 p = this.WU.getPosition();
            if (p != null) {
                this.dfCheckX = p.x;
                this.dfCheckZ = p.z;
            }
            this.dfCheckAt = now + 0.6;   // the walk controller ramps up over 0.3 s; the AI sees the position a little later
        }
    }

    private void dfApply() {
        switch (this.dfMove) {
            case 1: {
                this.WU.lDf.cvr();
                break;
            }
            case 2: {
                this.WU.lDf.cvs();
                break;
            }
            case 3: {
                this.WU.lDf.cvp();
                break;
            }
            default: {
                if (this.WU.lDf.abG()) {
                    this.WU.stop();
                }
            }
        }
    }

    protected boolean cqv() {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.CONFIG_COMMAND;
        if (!(this.WU.cti() instanceof ah)) {
            return false;
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    protected boolean b(SFVector2 sFVector2, boolean bl2) {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.GO_TO;
        if (!this.WU.lDf.l(sFVector2)) {
            return false;
        }
        boolean bl3 = false;
        boolean bl4 = this.WU.ctl().pq();
        if (!(this.WU.cua() || bl4 || this.WU.ctl().ai(true))) {
            if (this.WU.ctL()) {
                bl4 = true;
            } else if (!this.WU.ctl().aj(true) && !this.WU.ctl().ak(true)) {
                bl4 = true;
            }
        }
        if (bl4) {
            this.WU.lDf.pT(bl2);
            bl3 = true;
        }
        if (!(this.WU.ctL() || this.WU.cua() || bl3)) {
            if (this.j(0.2, 0.5)) {
                bl3 = this.WU.lDf.cvh();
            }
            if (this.j(0.5, 0.8)) {
                bl3 = this.WU.lDf.cvj();
            }
        }
        if (!bl3) {
            this.WU.stop();
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    protected boolean cqw() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.MOVE_COMMAND;
        if (!(this.WU.cti() instanceof dag)) {
            return false;
        }
        dag dag2 = (dag)this.WU.cti();
        if (dag2.ND == SFAIMoveMessage$SFAIMoveModeTypes.WALK.ordinal()) {
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.FORWARD.ordinal()) {
                this.WU.lDf.cvq();
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.BACKWARD.ordinal()) {
                this.WU.lDf.cvp();
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.LEFT.ordinal()) {
                this.WU.lDf.cvr();
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.RIGHT.ordinal()) {
                this.WU.lDf.cvs();
            }
        }
        if (dag2.ND == SFAIMoveMessage$SFAIMoveModeTypes.RUN.ordinal()) {
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.FORWARD.ordinal()) {
                this.WU.lDf.pT(false);
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.BACKWARD.ordinal()) {
                this.WU.stop();
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.LEFT.ordinal()) {
                this.WU.lDf.cvb();
            }
            if (dag2.ekE == SFAIMoveMessage$SFAIMoveDirectionTypes.RIGHT.ordinal()) {
                this.WU.lDf.cvc();
            }
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    protected boolean cqx() {
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.PROPERTY_COMMAND;
        if (!(this.WU.cti() instanceof cwq)) {
            return false;
        }
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    protected boolean cqy() {
        if (this.WU.lDf == null) {
            return false;
        }
        SFAITactic$ActionID sFAITactic$ActionID = SFAITactic$ActionID.ROTATE_COMMAND;
        if (!(this.WU.cti() instanceof ciy)) {
            return false;
        }
        ciy ciy2 = (ciy)this.WU.cti();
        float f2 = ciy2.dGu;
        f2 = (float)((double)f2 * (Math.PI / 180));
        this.WU.lDf.ks(f2);
        this.lrG = sFAITactic$ActionID;
        return true;
    }

    protected boolean cqz() {
        return this.pm(true);
    }

    protected boolean cqA() {
        if (!this.WU.cua()) {
            return false;
        }
        if (this.WU.ctl().py() == null) {
            return false;
        }
        if (!this.WU.ctl().py().cae()) {
            return false;
        }
        float f2 = 0.2f;
        if (this.WU.ctl().py().bZX()) {
            f2 += 0.2f;
        }
        return hpf.btR() < (double)f2;
    }

    protected boolean pm(boolean bl2) {
        if (this.WU.ctl().py() == null) {
            return false;
        }
        if (!this.WU.ctl().py().bZX()) {
            return false;
        }
        float f2 = 0.15f;
        if (bl2) {
            float f3 = this.WU.cts().bZE() / 1000.0f;
            if (f3 > 1.0f) {
                f3 = 1.0f;
            }
            f2 = (float)((double)f2 + 0.1 * (double)f3);
        }
        if (this.WU.ctP() || this.WU.ctJ() || this.WU.ctD() || this.WU.ctF()) {
            f2 += 0.15f;
        }
        return hpf.btR() < (double)f2;
    }
}

