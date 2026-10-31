import java.util.ArrayList;
import java.util.List;

// override_ui (auto tool, Source/notes/auto_tool.md): F (a_Use) at a harvestable node puts the right tool in the hands
// and starts the harvest, in one press:
//   right tool in the hands, drawn       -> the harvest starts (the left-mouse trigger, as a click would);
//   right tool in the hands, sheathed    -> drawn, then the harvest;
//   right tool only in the backpack      -> the game's item use (equips it; whatever was in the hands goes back to the
//                                           backpack exactly as a manual swap), drawn, then the harvest;
//   no such tool at all                  -> nothing new: hiv runs the game's own F (as before).
// Node -> skill -> tool, from the skills' own definitions (server/skill/*.xml Resource_Quantity_Constraint +
// Targeting_Constraint target groups, gamelogicinfo/targetgroups.xml):
//   tg_Logging        (r_Logging Spawns, r_Clan Spawn Timber, r_Player House Logging)               s_Logging        r_Wood Axe
//   tg_Mining         (r_Mining Spawns, r_Clan Spawn Metal_01/02/03, r_Clan Spawn Stone)            s_Mining         r_Pickaxe
//   tg_Herb Gathering (r_Herb Spawns, r_Clan Spawn Farm, r_Player House Herb Gathering)             s_Herb Gathering r_Sickle
//   tg_Water          (r_Water)                                                                      s_Fishing        r_Fishing Pole
// Only the client's existing requests are sent (no server change): item use (kwk.m -> 7959 -> the client inventory
// manager's ATTACH = 7960 ctc to the paperdoll), s_Unsheathe Object (4617, as R / DfUiWeaponChain), and the trigger
// (12803 coa pressed + released, as a left click / DfUiCast). The server checks everything as it always did (tool in
// the hands and drawn, idle, standing, stamina, target group, range, node depletion) and moves the items itself, so the
// tool is moved, never copied.
//
// Threads: hiv.iY (game-logic thread) decides with want(); the steps run on the GUI thread from the action bar's frame
// tick (jhk.doTick -> DfUiBarPolls -> poll(), audit3 L2-05; was lto.tick), like DfUiWeaponChain. Each stage waits for the server's inventory update (3 s timeout).
public final class DfUiAutoTool {
    static final long STAGE_NS = 3000L * 1000000L;
    static final long FALLBACK_NS = 1200L * 1000000L;
    static final long SETTLE_NS = 150L * 1000000L;      // after "drawn": let the client make the tool's skill current
    static final int DURABILITY = 1232;                  // nc: attribute "Durability"

    static final String[][] KINDS = {
        { "s_Logging", "r_Wood Axe", "r_Logging Spawns", "r_Clan Spawn Timber", "r_Player House Logging" },
        { "s_Mining", "r_Pickaxe", "r_Mining Spawns", "r_Clan Spawn Metal_01", "r_Clan Spawn Metal_02", "r_Clan Spawn Metal_03", "r_Clan Spawn Stone" },
        { "s_Herb Gathering", "r_Sickle", "r_Herb Spawns", "r_Clan Spawn Farm", "r_Player House Herb Gathering" },
        { "s_Fishing", "r_Fishing Pole", "r_Water" },
    };
    private static int[] skillIds, toolIds;
    private static int[][] nodeIds;

    static final int IDLE = 0, START = 1, EQUIP = 2, DRAW = 3, SETTLE = 4;
    private static volatile int requestTool, requestSkill, requestSeq;
    private static int doneSeq;
    private static int stage = IDLE, tool, skill;
    private static clk item;
    private static long stageStart;
    private static boolean fallbackSent;

    private DfUiAutoTool() {
    }

    static void trace(String msg) {
        dkh.c(3, "DfUiAutoTool", msg);
    }

    private static synchronized void ids() {
        if (skillIds != null) return;
        dux rt = hsj.bvJ();
        int[] s = new int[KINDS.length], t = new int[KINDS.length];
        int[][] n = new int[KINDS.length][];
        for (int i = 0; i < KINDS.length; i++) {
            s[i] = hsj.bvK().getType(KINDS[i][0]);         // the skill tree (arc's own lookup is private)
            t[i] = rt.getType(KINDS[i][1]);
            n[i] = new int[KINDS[i].length - 2];
            for (int j = 2; j < KINDS[i].length; j++) n[i][j - 2] = rt.getType(KINDS[i][j]);
        }
        nodeIds = n;
        toolIds = t;
        skillIds = s;
    }

    /** the KINDS row of a node resource type, or -1 */
    static int kind(int nodeType) {
        if (nodeType <= 0) return -1;
        ids();
        dux rt = hsj.bvJ();
        for (int i = 0; i < nodeIds.length; i++)
            for (int j = 0; j < nodeIds[i].length; j++) {
                int c = nodeIds[i][j];
                if (c > 0 && (nodeType == c || rt.isDescendant(nodeType, c))) return i;
            }
        return -1;
    }

    /**
     * hiv.iY (game-logic thread), F pressed at a target within the use range. True = this class takes the press over
     * (the steps follow on the GUI thread); false = the game's own F runs, unchanged.
     */
    public static boolean want(hiv h, dll player, int nodeType) {
        try {
            int k = kind(nodeType);
            if (k < 0) return false;
            if (toolIds[k] <= 0 || skillIds[k] <= 0) return false;
            keb s = player.iH().LI();
            // the game's own refusals stay the game's: dead / knocked down, not standing (mounted, swimming, resting,
            // crouching, climbing, attached), not on the ground
            if (s.GR(3) != 1 || s.GR(5) != 6 || s.GR(1) != 3) return false;
            if (player.atT().lx(skillIds[k])) return false;      // blocked: already harvesting / casting -> as before
            amh gui = amh.aHw;
            if (gui == null || gui.aHN == null) return false;
            if (!DfUiBarPolls.alive()) {                         // [audit3 L2-05] nothing would run the steps: the game's own F
                trace("F at " + KINDS[k][2] + ": no poll ticker alive - the game's own F");
                return false;
            }
            clk best = choose(gui.aHN, toolIds[k]);
            if (best == null) {
                trace("F at " + KINDS[k][2] + ": no usable " + KINDS[k][1] + " - the game's own F");
                return false;
            }
            requestTool = toolIds[k];
            requestSkill = skillIds[k];
            requestSeq++;
            trace("F at a node (" + KINDS[k][0] + "): take over, tool " + DfUiWeaponChain.desc(best));
            return true;
        } catch (Throwable t) {
            dkh.c(4, "DfUiAutoTool", "decision failed, the game's own F: " + t);
            return false;
        }
    }

    static boolean isTool(clk c, int toolType) {
        try {
            int r = c.agc().Type;
            return r == toolType || hsj.bvJ().isDescendant(r, toolType);
        } catch (Throwable t) {
            return false;
        }
    }

    static float durability(clk c) {
        try {
            dsy d = c.lH(DURABILITY);
            Object v = d == null ? null : d.getValue();
            return v instanceof Number ? ((Number)v).floatValue() : -1.0f;   // -1 = not reported (counts as usable)
        } catch (Throwable t) {
            return -1.0f;
        }
    }

    /**
     * The tool to use: one already in the hands (equipped) wins; else the backpack copy with the most durability left.
     * Broken tools (durability reported as 0 or less) are never chosen.
     */
    static clk choose(kwk k, int toolType) {
        List all = new ArrayList(k.kNU.arS());
        clk best = null;
        float bestD = 0.0f;
        for (int i = 0; i < all.size(); i++) {
            Object o = all.get(i);
            if (!(o instanceof clk)) continue;
            clk c = (clk)o;
            if (!isTool(c, toolType)) continue;
            float d = durability(c);
            if (d == 0.0f || (d < 0.0f && d != -1.0f)) continue;    // broken
            if (c.Xa()) return c;                                   // in the hands already
            float rank = d < 0.0f ? 0.5f : d;
            if (best == null || rank > bestD) {
                best = c;
                bestD = rank;
            }
        }
        return best;
    }

    /** every game tick (jhk.doTick -> DfUiBarPolls.tick; was lto.tick, audit3 L2-05) */
    public static void poll() {
        try {
            int seq = requestSeq;
            if (seq != doneSeq) {
                doneSeq = seq;
                begin(requestTool, requestSkill);
            }
            if (stage != IDLE) step();
        } catch (Throwable t) {
            dkh.c(4, "DfUiAutoTool", "step failed: " + t);
            stage = IDLE;
        }
    }

    private static void enter(int s) {
        stage = s;
        stageStart = System.nanoTime();
        fallbackSent = false;
    }

    private static void begin(int toolType, int skillType) {
        kwk k = player();
        if (k == null) return;
        if (DfUiWeaponChain.isBusy()) DfUiWeaponChain.cancel();       // F wins over a half-done weapon swap
        tool = toolType;
        skill = skillType;
        item = choose(k, toolType);
        if (item == null) {
            stage = IDLE;
            return;
        }
        if (!item.Xa()) {
            trace("equip " + DfUiWeaponChain.desc(item) + " (hands: " + DfUiWeaponChain.desc(k.chR()) + ")");
            enter(EQUIP);
            k.m(item);                                  // the game's item use: ATTACH -> 7960 to the paperdoll
        } else if (!item.Xc()) {
            trace("draw " + DfUiWeaponChain.desc(item));
            enter(DRAW);
            DfUiWeaponChain.requestDraw(k, false);
        } else {
            trace("in the hands, drawn: harvest");
            enter(SETTLE);
        }
    }

    private static void step() {
        kwk k = player();
        if (k == null) {
            stage = IDLE;
            return;
        }
        long age = System.nanoTime() - stageStart;
        clk now = current(k);
        if (stage == EQUIP) {
            if (now != null && now.Xa()) {
                item = now;
                if (now.Xc()) {
                    enter(SETTLE);
                } else {
                    enter(DRAW);
                    DfUiWeaponChain.requestDraw(k, false);
                }
                return;
            }
        } else if (stage == DRAW) {
            if (now != null && now.Xa() && now.Xc()) {
                enter(SETTLE);
                return;
            }
            if (!fallbackSent && age > FALLBACK_NS) {
                fallbackSent = true;
                DfUiWeaponChain.requestDraw(k, true);
            }
        } else if (stage == SETTLE) {
            // click only when the client's current skill IS the harvest skill (drawing the tool makes it current) -
            // never click blindly: with a spell readied a click would cast it
            gft cur = k.bFC();
            boolean ready = cur != null && inm.Du(cur.hWb.Type) == skill;
            if (ready) {
                if (age < SETTLE_NS) return;
                trace("trigger: harvest skill is current");
                stage = IDLE;
                trigger(k, true);
                trigger(k, false);
                return;
            }
            if (!fallbackSent && age > SETTLE_NS * 2) {
                fallbackSent = true;
                gft g = skillOf(k, skill);
                trace("harvest skill not current (" + (cur == null ? "none" : String.valueOf(inm.Du(cur.hWb.Type))) + "): readying it the hotbar way" + (g == null ? " - skill not found" : ""));
                if (g != null) k.m(g);                  // 12809, what a hotbar slot with the skill sends
            }
            if (age > STAGE_NS) {
                trace("gave up: the harvest skill did not become current");
                stage = IDLE;
                DfUiHotbar.sayActive("Tool ready - press the left mouse button to harvest", false);
            }
            return;
        }
        if (age > STAGE_NS) {
            String what = stage == EQUIP ? "the tool was not equipped" : "the tool was not drawn";
            trace("gave up after 3 s: " + what);
            stage = IDLE;
            DfUiHotbar.sayActive("Tool swap gave up: " + what + " within 3 s", true);
        }
    }

    /** the same tool item as the client sees it now (GUID match; the object may have been replaced by an update) */
    private static clk current(kwk k) {
        List all = new ArrayList(k.kNU.arS());
        for (int i = 0; i < all.size(); i++) {
            Object o = all.get(i);
            if (o instanceof clk && DfUiWeaponChain.same((clk)o, item)) return (clk)o;
        }
        return null;
    }

    /** the player's skill object of this skill type (the hotbar's kind of thing), or null */
    private static gft skillOf(kwk k, int skillType) {
        List all = new ArrayList(k.kNU.arS());
        for (int i = 0; i < all.size(); i++) {
            Object o = all.get(i);
            if (o instanceof gft && inm.Du(((gft)o).hWb.Type) == skillType) return (gft)o;
        }
        return null;
    }

    private static kwk player() {
        amh gui = amh.aHw;
        return gui == null ? null : gui.aHN;
    }

    /** the left-mouse trigger, as a click: 12803 coa to the player object (jhk.B / DfUiCast.trigger) */
    static void trigger(kwk k, boolean down) {
        try {
            kki pipe = amh.aHw.fq;
            coa m = (coa)pipe.kyT.bR(12803);
            m.dQW = down;
            m.hD(k.gQ);
            pipe.kyU.l(m);
        } catch (Throwable t) {
            dkh.c(4, "DfUiAutoTool", "trigger failed: " + t);
        }
    }

    public static boolean isBusy() {
        return stage != IDLE;
    }
}
