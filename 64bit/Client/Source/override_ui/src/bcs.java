// override_ui: copied from Source/override/reports/autofix_tree/bcs.java (autofixed java_merged), edited for the UI overhaul
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import spenefett.gamelogic.framework.enchantment.SFEnchantmentConstants$EnchantmentType;
import spenefett.gamelogic.framework.object.paperdoll.SFPaperdollConstants$LayerTypes;
import spenefett.gamelogic.framework.object.resource.SFRequirementForAttribute;
import spenefett.gamelogic.framework.object.resource.SFRequirementForSkill;
import spenefett.gamelogic.framework.object.resource.SFTrainingRule;
import spenefett.gamelogic.framework.webgate.SFWebGateRequestOwner;
import spenefett.gui.darkfall.SFGuiDarkfall$ClutterizerSelector;
import spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum;
import spenefett.gui.framework.components.SFComponentBorder$SelectorOfSection;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPersistence;
import spenefett.util.SFPersistentStore$Direction;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class bcs extends kns implements djv {
   private static final boolean byc = true;
   private static final SFPoint byd = new SFPoint(-10000, -10000);
   private static final int bye = 4;
   private static final ljj byf = new ljj(eab.eRk);
   public final kcc byg = new kcc();
   public final dhe byh = this.kCZ.aqI;
   public final evp byi = new hbq(this.kCZ.aqH, DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, false);
   public final evp byj = new hbq(this.kCZ.aqH, SFColorRGBA.BRIGHT_WHITE, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, false);
   public final lsv byk = new lsv(this.byg.kcT, this.byg.kdj, this.byg.kcX, this.byg.kdi, this.byg.kcU, this.byg.kcV);
   public final lsv byl = new lsv(this.byg.kcT, this.byg.kdl, this.byg.kcX, this.byg.kdk, this.byg.kcU, this.byg.kcV);
   public final lsv bym = new lsv(this.byg.kcT, this.byg.kdn, this.byg.kcX, this.byg.kdm, this.byg.kcU, this.byg.kcV);
   public final lsv byn = new lsv(this.byg.kcT, this.byg.kdp, this.byg.kcX, this.byg.kdo, this.byg.kcU, this.byg.kcV);
   public final kou byo = new kou(this.byn, this.byg.kcW, SFColorRGBA.COLORSHIFT_NEUTRAL, this.byg.kcX, 5.0F);
   public final ivu byp = new ivu(this.byg.kcT, this.byg.kdq, this.byg.kcT, this.byg.kdr, this.byg.kcT, this.byg.kds, this.byg.kdt);
   public final cmi byq = new cmi(new cax(this.byg.kdA, this.byg.kdB, this.byg.kdC, this.byg.kdy, this.byg.kdD, this.byg.kdz), this.byg.ked, this.byg.kee);
   public final cax byr = new cax(this.byg.kdI, this.byg.kdJ, this.byg.kdK, this.byg.kdG, this.byg.kdL, this.byg.kdH);
   public final cmi bys = new cmi(new cax(this.byg.kdR, this.byg.kdS, this.byg.kdT, this.byg.kdP, this.byg.kdU, this.byg.kdQ), this.byg.ked, this.byg.kee);
   public final cmi byt = new cmi(new cax(this.byg.kdZ, this.byg.kea, this.byg.keb, this.byg.kdX, this.byg.kec, this.byg.kdY), this.byg.ked, this.byg.kee);
   public final wg byu = new wg(this.kEH, this.kDL, eab.eXl, 5);
   private final atr byv = new atr(this.kEN, 16, this.kDk, this.kDf, this.kDe, this.kDk, this.kCZ.arS);
   public final gzy byw = new gzy(this.aLF, this.kEn, this.byv, this.kDZ);
   private final atr byx = new atr(this.kEN, 16, this.kDk, this.kDf, this.kDe, this.kDk, this.kCZ.arS);
   public final gzy byy = new gzy(this.aLF, this.kEn, this.byx, this.kDZ);
   public final dca byz = new dca(this.end, this.kDZ, this.byg.kga, 2, 1.5F);
   private final iri byA = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            28,
            20,
            "gui/dfui/border/backpack/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 20, "gui/dfui/border/backpack/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            30,
            20,
            "gui/dfui/border/backpack/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 30, 240, "gui/dfui/border/backpack/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            30,
            19,
            "gui/dfui/border/backpack/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 19, "gui/dfui/border/backpack/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            28,
            19,
            "gui/dfui/border/backpack/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 28, 240, "gui/dfui/border/backpack/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byB = new fkr(new img(new lnm(this.byA)), this.byg.kau, new SFPoint(-30, 7), -2);
   public final fkr byC = new fkr(this.kEW, null, null, 0);
   public final iri byD = new iri(
      32,
      0,
      32,
      0,
      32,
      0,
      32,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 8, 20, "gui/dfui/border/frame_fixed/nw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_LEFT, 32, 20, "gui/dfui/border/frame_fixed/nnw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 4, 20, "gui/dfui/border/frame_fixed/n", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT, 32, 20, "gui/dfui/border/frame_fixed/nne", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 8, 20, "gui/dfui/border/frame_fixed/ne", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 8, 4, "gui/dfui/border/frame_fixed/e", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, 8, 14, "gui/dfui/border/frame_fixed/se", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_RIGHT, 32, 14, "gui/dfui/border/frame_fixed/sse", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 14, "gui/dfui/border/frame_fixed/s", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_LEFT, 32, 14, "gui/dfui/border/frame_fixed/ssw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, 8, 14, "gui/dfui/border/frame_fixed/sw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 8, 4, "gui/dfui/border/frame_fixed/w", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final fkr byE = new fkr(new img(new lnm(this.byD)), this.kCZ.atK, this.kCZ.atL, -2);
   public final iri byF = new iri(
      2,
      0,
      2,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 4, 16, "gui/dfui/border/frame_narrow/nw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_LEFT, 2, 16, "gui/dfui/border/frame_narrow/nww", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 128, 16, "gui/dfui/border/frame_narrow/n", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT, 2, 16, "gui/dfui/border/frame_narrow/nee", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 4, 16, "gui/dfui/border/frame_narrow/ne", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 4, 32, "gui/dfui/border/frame_narrow/e", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, 4, 4, "gui/dfui/border/frame_narrow/se", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 4, "gui/dfui/border/frame_narrow/s", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, 4, 4, "gui/dfui/border/frame_narrow/sw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 4, 32, "gui/dfui/border/frame_narrow/w", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final fkr byG = new fkr(new img(new lnm(this.byF)), this.kCZ.atN, this.kCZ.atO, -2);
   public final fkr byH = new fkr(new img(new lnm(this.byF)), this.kCZ.atP, this.kCZ.atO, -2);
   public final iri byI = new iri(
      32,
      0,
      32,
      0,
      32,
      0,
      32,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 8, 20, "gui/dfui/border/frame_resizable/nw", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_LEFT, 32, 20, "gui/dfui/border/frame_resizable/nnw", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 4, 20, "gui/dfui/border/frame_resizable/n", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT, 32, 20, "gui/dfui/border/frame_resizable/nne", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 8, 20, "gui/dfui/border/frame_resizable/ne", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 8, 4, "gui/dfui/border/frame_resizable/e", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, 8, 14, "gui/dfui/border/frame_resizable/se", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_RIGHT,
            32,
            14,
            "gui/dfui/border/frame_resizable/sse",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Size
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 14, "gui/dfui/border/frame_resizable/s", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_LEFT,
            32,
            14,
            "gui/dfui/border/frame_resizable/ssw",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Size
         ),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, 8, 14, "gui/dfui/border/frame_resizable/sw", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 8, 4, "gui/dfui/border/frame_resizable/w", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final fkr byJ = new fkr(new img(new lnm(this.byI)), this.kCZ.atK, this.kCZ.atL, -2);
   private final iri byK = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 16, 16, "gui/dfui/border/bag/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 16, "gui/dfui/border/bag/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 16, 16, "gui/dfui/border/bag/corner_top_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 16, 200, "gui/dfui/border/bag/edge_right_simple", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            16,
            16,
            "gui/dfui/border/bag/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 16, "gui/dfui/border/bag/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            16,
            16,
            "gui/dfui/border/bag/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 16, 200, "gui/dfui/border/bag/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byL = new fkr(new img(new lnm(this.byK)), this.kCZ.atI, this.kCZ.atJ, -2);
   private final iri byM = new iri(
      0,
      0,
      40,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            1,
            0,
            7,
            16,
            "gui/dfui/item_counter/item_counter_horizontal_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_TOP,
            0,
            0,
            32,
            16,
            "gui/dfui/item_counter/item_counter_horizontal_top_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT,
            0,
            0,
            40,
            16,
            "gui/dfui/item_counter/item_counter_horizontal_top_main_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            0,
            0,
            7,
            16,
            "gui/dfui/item_counter/item_counter_all_top_main_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_RIGHT,
            0,
            0,
            7,
            4,
            "gui/dfui/item_counter/item_counter_horizontal_right_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            1,
            0,
            7,
            7,
            "gui/dfui/item_counter/item_counter_all_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_BOTTOM,
            0,
            0,
            32,
            7,
            "gui/dfui/item_counter/item_counter_horizontal_bottom_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            0,
            0,
            7,
            7,
            "gui/dfui/item_counter/item_counter_all_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_LEFT,
            1,
            0,
            7,
            4,
            "gui/dfui/item_counter/item_counter_horizontal_left_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         )
      }
   );
   private final iri byN = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            1,
            0,
            7,
            16,
            "gui/dfui/item_counter/item_counter_vertical_top_main_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_TOP,
            0,
            0,
            32,
            16,
            "gui/dfui/item_counter/item_counter_vertical_top_main_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            0,
            0,
            7,
            16,
            "gui/dfui/item_counter/item_counter_all_top_main_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_RIGHT,
            0,
            0,
            7,
            32,
            "gui/dfui/item_counter/item_counter_vertical_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            1,
            0,
            7,
            7,
            "gui/dfui/item_counter/item_counter_all_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_BOTTOM,
            0,
            0,
            32,
            7,
            "gui/dfui/item_counter/item_counter_vertical_bottom_middle",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            0,
            0,
            7,
            7,
            "gui/dfui/item_counter/item_counter_all_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(
            SFComponentBorder$SelectorOfSection.EDGE_LEFT,
            1,
            0,
            7,
            32,
            "gui/dfui/item_counter/item_counter_vertical_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         )
      }
   );
   private final iri byO = new iri(
      0,
      64,
      0,
      64,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            0,
            2,
            8,
            17,
            "gui/dfui/border/hotbar/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 0, 2, 8, 17, "gui/dfui/border/hotbar/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            0,
            2,
            8,
            17,
            "gui/dfui/border/hotbar/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 0, 15, 8, 240, "gui/dfui/border/hotbar/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            0,
            0,
            8,
            92,
            "gui/dfui/border/hotbar/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 0, 0, 8, 92, "gui/dfui/border/hotbar/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            0,
            0,
            8,
            92,
            "gui/dfui/border/hotbar/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 0, 15, 8, 240, "gui/dfui/border/hotbar/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byP = new fkr(new img(new lnm(this.byM)), null, this.byg.kao, -1);
   public final fkr byQ = new fkr(new img(new lnm(this.byN)), null, this.byg.kao, -1);
   public final fkr byR = new fkr(new img(new lnm(this.byO)), null, this.byg.kam, -2);
   public final fkr byS = new fkr(new img(new lnm(this.kDX)), SFPoint.ZERO, this.byg.kaq, 30);
   private final iri byT = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 19, 19, "gui/dfui/border/bank/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 19, "gui/dfui/border/bank/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 19, 19, "gui/dfui/border/bank/corner_top_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 19, 256, "gui/dfui/border/bank/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            19,
            19,
            "gui/dfui/border/bank/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 19, "gui/dfui/border/bank/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            19,
            19,
            "gui/dfui/border/bank/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 19, 256, "gui/dfui/border/bank/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byU = new fkr(new img(new lnm(this.byT)), this.byg.kaA, new SFPoint(-20, 5), -2);
   private final iri byV = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 16, "gui/dfui/border/boat_strongbox/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 16, 200, "gui/dfui/border/boat_strongbox/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 16, "gui/dfui/border/boat_strongbox/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 16, 200, "gui/dfui/border/boat_strongbox/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byW = new fkr(new img(new lnm(this.byV)), this.byg.kaG, new SFPoint(-20, 5), -2);
   private final iri byX = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 16, "gui/dfui/border/boat_strongbox/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 16, 200, "gui/dfui/border/boat_strongbox/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 16, "gui/dfui/border/boat_strongbox/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            16,
            16,
            "gui/dfui/border/boat_strongbox/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 16, 200, "gui/dfui/border/boat_strongbox/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr byY = new fkr(new img(new lnm(this.byX)), this.byg.kaJ, new SFPoint(-20, 5), -2);
   private final iri byZ = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            26,
            26,
            "gui/dfui/border/clanvault/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 604, 26, "gui/dfui/border/clanvault/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            26,
            26,
            "gui/dfui/border/clanvault/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 26, 498, "gui/dfui/border/clanvault/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            26,
            26,
            "gui/dfui/border/clanvault/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 604, 26, "gui/dfui/border/clanvault/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            26,
            26,
            "gui/dfui/border/clanvault/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 26, 498, "gui/dfui/border/clanvault/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr bza = new fkr(new img(new lnm(this.byZ)), this.byg.kaD, new SFPoint(-20, 5), -2);
   private final iri bzb = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 16, 16, "gui/dfui/border/bag/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 16, "gui/dfui/border/bag/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 16, 16, "gui/dfui/border/bag/corner_top_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 16, 200, "gui/dfui/border/bag/edge_right_simple", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            16,
            16,
            "gui/dfui/border/bag/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 16, "gui/dfui/border/bag/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            16,
            16,
            "gui/dfui/border/bag/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 16, 200, "gui/dfui/border/bag/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr bzc = new fkr(new img(new lnm(this.bzb)), this.kCZ.atG, this.kCZ.atH, -2);
   private final iri bzd = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 26, 26, "gui/dfui/border/monster/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 26, "gui/dfui/border/monster/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            26,
            26,
            "gui/dfui/border/monster/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 26, 242, "gui/dfui/border/monster/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            26,
            26,
            "gui/dfui/border/monster/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 26, "gui/dfui/border/monster/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            26,
            26,
            "gui/dfui/border/monster/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 26, 242, "gui/dfui/border/monster/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr bze = new fkr(new img(new lnm(this.bzd)), this.byg.kax, new SFPoint(-30, 9), -2);
   private final iri bzf = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT,
            16,
            16,
            "gui/dfui/border/woodencrate/corner_top_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 320, 16, "gui/dfui/border/woodencrate/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            16,
            16,
            "gui/dfui/border/woodencrate/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 16, 200, "gui/dfui/border/woodencrate/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            16,
            16,
            "gui/dfui/border/woodencrate/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 320, 16, "gui/dfui/border/woodencrate/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            16,
            16,
            "gui/dfui/border/woodencrate/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 16, 200, "gui/dfui/border/woodencrate/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr bzg = new fkr(new img(new lnm(this.bzf)), this.kCZ.atG, this.kCZ.atH, -2);
   public final bsp bzh = new bsp(this.byg.kek, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzi = new bsp(this.byg.keu, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzj = new bsp(this.byg.kex, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzk = new bsp(this.byg.kib, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final lpu bzl = new lpu(this.cvK, this.kEH, this.kEn, new gar(ggb.hjy), this.kDZ);
   private final iri bzm = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 21, 21, "gui/dfui/border/trading/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 388, 21, "gui/dfui/border/trading/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT,
            21,
            21,
            "gui/dfui/border/trading/corner_top_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 21, 240, "gui/dfui/border/trading/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            21,
            21,
            "gui/dfui/border/trading/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 388, 21, "gui/dfui/border/trading/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            21,
            21,
            "gui/dfui/border/trading/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.Move
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 21, 240, "gui/dfui/border/trading/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.Move)
      }
   );
   public final fkr bzn = new fkr(new img(new lnm(this.bzm)), this.kCZ.atG, this.kCZ.atH, -2);
   public final bsp bzo = new bsp(this.byg.kfy, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzp = new bsp(this.byg.kfx, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzq = new bsp(lzk.lEn, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzr = new bsp(this.byg.kfP, SFColorRGBA.COLORSHIFT_NEUTRAL);
   private final his bzs = new his(
      (String)null,
      "CLANS",
      this.byg.kgh,
      this.byg.kbb,
      eab.eUx,
      hip.ikn + "?CharacterKey=" + hip.OO + "&RequestOwner=" + SFWebGateRequestOwner.CLAN.Value,
      fti.gSA
   );
   // [help window 2026-11-01] the original opened the dead http://www.eu1.darkfallonline.com/help/index.html; now the help page of this server's own web host (the one the Clans / Journal windows use, clanweb /help/index.html)
   private final his bzt = new his((String)null, "HELP", this.byg.kgi, this.byg.kbb, eab.eUy, (hip.ikn.endsWith("/") ? hip.ikn : hip.ikn + "/") + "help/index.html", fti.gSC);
   private final his bzu = new his((String)null, "BOARDS", this.byg.kgj, this.byg.kbb, eab.eUw, hip.iko, fti.gSy);
   private final his bzv = new his(
      (String)null,
      "JOURNAL",
      this.byg.kgk,
      this.byg.kbb,
      eab.eUz,
      hip.ikn + "?CharacterKey=" + hip.OO + "&RequestOwner=" + SFWebGateRequestOwner.JOURNAL.Value,
      fti.gSE
   );
   private final baz bzw = new baz((String)null, "SKILLS", this.byg.kgr, this.byg.keg, eab.eUE, this.byw, bie.ctP, fti.gSJ);
   private final baz bzx = new baz((String)null, "SPELLS", this.byg.kgs, this.byg.kej, eab.eUF, this.byy, bie.ctQ, fti.gSK);
   public final bsp bzy = new bsp(this.byg.jZJ, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzz = new bsp(this.byg.kcF, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final bsp bzA = new bsp(this.byg.jZO, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final gyk bzB = new gyk(
      this.cvK, SFDimension.VERTICAL, this.byg.kiG, this.byg.kiH, this.byg.kiI, SFColorRGBA.COLORSHIFT_NEUTRAL, this.byg.kiJ, this.kCZ.ara
   );
   public bql bzC = new bql(new bsp(this.byg.kbE, this.kCZ.atU), 256, null, this.kCZ.atV);
   public final List bzD;
   private final double bzE;
   private final eys bzF = new eys();
   private final ajc bzG = new ajc(4);
   public final gkr bzH;
   public final xd bzI;
   public final abv bzJ;
   public final abv bzK;
   public final ldo bzL;
   public final eba bzM;
   public final btk bzN;
   public final btt bzO;
   public final dek bzP;
   public final mam bzQ;
   public final abv bzR;
   public final kks bzS;
   public final azm bzT;
   public final drd bzU;
   public final gmf bzV;
   public final gca bzW;
   public final bwx bzX;
   public final na bzY;
   public final kym bzZ;
   public final juy bAa;
   public final bng bAb;
   public final eun bAc;
   public final dxf bAd;
   public final dxf bAe;
   public final exy bAf;
   public final dji bAg;
   public final lhq bAh;
   public final xw bAi;
   public final kdr bAj;
   public final iet bAk;
   public final fqa bAl;
   public final jnf bAm;
   public final iyw bAn;
   public final lrd bAo;
   public final bbe bAp;
   public final cyt bAq;
   public final kcq bAr;
   private final lpx[] bAs = new lpx[10];
   private final List bAt;
   public final gyt bAu = new gyt();
   public final lzf bAv;
   private final hwz bAw;
   public final kdk bAx;
   public final ewm bAy;
   private final kmm bAz;
   private final djg bAA;
   public final aki bAB;
   private final gkx bAC;
   private final Collection bAD;
   public final ikl bAE;
   public final gur bAF;
   private final fdb bAG;
   private final bgs bAH;
   public final gko bAI;
   public final acs bAJ = new acs();
   private final fak bAK = new gzl(this);
   private final fak bAL = new gzm(this);
   private final fak bAM = new gzn(this);
   private final fak bAN = new gzq(this);
   private final fak bAO = new gzp(this);
   private final fak bAP = new gzt(this);
   private final hcz bAQ = new gzr(this);
   private final hcz bAR = new gzw(this);
   private final hcz bAS = new gzv(this);
   private final hcz bAT = new cly(this);
   private final hcz bAU = new cmd(this);
   private final hcz bAV = new cmc(this);
   private final hcz bAW = new cmj(this);
   private final fak bAX = new cmg(this);
   private final fak bAY = new cls(this);
   private final fak bAZ = new clr(this);
   private final fak bBa = new clu(this);
   private final fak bBb = new clt(this);
   private final aps bBc = new clv(this);
   private final hcz bBd = new clg(this);
   private final hcz bBe = new clf(this);
   private boolean bO;
   private boolean bBf;
   private boolean bBg;
   private int bBh;
   private kca bBi;
   private kca bBj;
   private heg bBk;
   public final hcz bBl = new clj(this);
   // $VF: synthetic field
   static final boolean s = !bcs.class.desiredAssertionStatus();

   public bcs(amh var1, how var2) {
      super(var1, var2, var1.cvs.Se().getSize());
      this.bzE = this.JP.auk();
      this.bzD = Collections.unmodifiableList(
         Arrays.asList(
            this.a(SFPaperdollConstants$LayerTypes.LAYER_ARMS, 0, this.byg.keJ, this.byg.keK),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_AMMUNITION, 0, this.byg.keL, this.byg.keM),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_SHOES, 0, this.byg.keN, this.byg.keO),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_RIGHT_EAR, 0, this.byg.keP, this.byg.keQ),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_ELBOW, 0, this.byg.keR, this.byg.keS),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_GIRDLE, 0, this.byg.keT, this.byg.keU),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_GLOVES, 0, this.byg.keV, this.byg.keW),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_GREAVES, 0, this.byg.keX, this.byg.keY),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_HELMET, 0, this.byg.keZ, this.byg.kfa),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_NECK, 0, this.byg.kfb, this.byg.kfc),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_PANTS, 0, this.byg.kfd, this.byg.kfe),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_PANTSARMOR, 0, this.byg.kff, this.byg.kfg),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_RINGS, 0, this.byg.kfh, this.byg.kfi),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_RINGS, 1, this.byg.kfj, this.byg.kfk),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_ROBE, 0, this.byg.kfl, this.byg.kfm),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_SHIELD, 0, this.byg.kfn, this.byg.kfo),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_SHIRT, 0, this.byg.kfp, this.byg.kfq),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_SHOULDERS, 0, this.byg.kfr, this.byg.kfs),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_WEAPON, 0, this.byg.kft, this.byg.kfu),
            this.a(SFPaperdollConstants$LayerTypes.LAYER_TORSO, 0, this.byg.kfv, this.byg.kfw)
         )
      );
      this.bAE = new ikl(this);
      this.bAv = new lzf(var1.aIb);
      this.bO = true;
      this.d(true);
      this.bAF = new gur(this, (String)null);
      this.iqK.c(this.bAF);
      this.bAG = new fdb(this, (String)null);
      this.bAF.c(this.bAG);
      this.bAI = new gko(this, (String)null);
      this.iqK.c(this.bAI);
      this.bAH = new bgs(this, (String)null);
      this.bAI.c(this.bAH);
      this.bzH = new gkr(this);
      this.bzI = new xd(this);
      this.bzJ = new abv(this, this.bzs);
      this.bzK = new abv(this, this.bzt);
      this.bzL = new ldo(this);
      this.bzM = new eba(this);
      this.bzN = new btk(this);
      this.bzO = new btt(this);
      this.bzP = new dek(this);
      this.bzQ = new mam(this);
      this.bAp = new bbe(this);
      this.bzR = new abv(this, this.bzv);
      this.bzS = new kks(this);
      this.bzT = new azm(this);
      this.bzU = new drd(this);
      this.bzV = new gmf(this);
      this.bzW = new gca(this);
      this.bzX = new bwx(this);
      this.bzY = new na(this);
      this.bzZ = new kym(this);
      this.bAa = new juy(this);
      this.bAb = new bng(this);
      this.bAc = new eun(this);
      this.bAd = new dxf(this, this.bzw);
      this.bAe = new dxf(this, this.bzx);
      this.bAf = new exy(this);
      this.bAg = new dji(this);
      this.bAh = new lhq(this);
      this.bAi = new xw(this);
      this.bAj = new kdr(this);
      this.bAk = new iet(this);
      this.bAl = (fqa)null;
      this.bAm = new jnf(this);
      this.bAn = new iyw(this);
      this.bAo = new lrd(this);
      this.bAq = new cyt(this);
      this.bAr = new kcq(this);

      for (int var3 = 0; var3 < this.bAs.length; var3++) {
         this.bAs[var3] = new lpx(this, var3);
      }

      this.bAt = Collections.unmodifiableList(Arrays.asList(this.bAs));
      this.bAw = new hwz(this);
      this.bAx = new kdk(this);
      this.bAy = new ewm(this);
      this.bAA = new djg(this);
      this.bAz = new kmm(this);
      this.bAB = new aki(this);
      this.bAC = new gkx(this);
      this.bAD = eoq.a(this.getClass(), eqn.class, this, false, true, false);

      for (eqn[] var5 : (Iterable<eqn[]>)(eoq.a(this.getClass(), eqn[].class, this, false, true, false))) {
         this.bAD.addAll(Arrays.asList(var5));
      }

      this.cN().cO(false);
      this.bBf = false;
      this.ci(false);
      hip.icS = true;
   }

   public final amh cN() {
      assert this.isConstructed();
      return (amh)this.fbb;
   }

   public final List IV() {
      return this.bAt;
   }

   public final gve IW() {
      assert this.bO;
      return this.bzF;
   }

   public final void c(boolean var1, boolean var2) {
      assert this.bO;
      if (var1 != this.bBf) {
         this.bBf = var1;
         this.ci(var2);
      }
   }

   public final void a(lqj var1, inm var2, List var3) {
      assert this.bO;
      if (var1 != null) {
         assert var1.hWb.d(var2);
      }

      var3.add(new az(this.kEC, (var1 != null && var1.aDl() != null ? var1.aDl() : var2.aDl()).h()));
      var3.add(new az(this.dEE, var2.bHg().h()));
      if (var2 instanceof aur) {
         aur var4 = (aur)var2;
         if (var4.EU()) {
            var3.add(new az(this.kEC, new lns(" ").h()));
            if (var4.EV()) {
               var3.add(new az(this.kEE, eab.eOI.h()));
            } else {
               var3.add(new az(this.kEE, eab.eOH.h()));
            }
         }
      }

      if (var1 != null) {
         if (!(var1 instanceof gft)) {
            gtl[] var15 = var1.cpj();

            for (int var18 = 0; var18 < var15.length; var18++) {
               hbe var22;
               if (var15[var18].hFD == null) {
                  var22 = var15[var18].bkL;
               } else {
                  var22 = eab.eWg.a(var15[var18].bkL, var15[var18].hFD);
               }

               var3.add(new az(this.dED, var22.h()));
            }
         }

         if (var1 instanceof clk) {
            clk var16 = (clk)var1;
            if (var16.agh()) {
               var3.add(new az(this.kEC, new lns(" ").h()));
               var3.add(new az(this.kED, new lns("Protections:").h()));
               var3.add(new az(this.kED, new lns("-------------").h()));
               ca var19 = this.dED;
               efr var23 = var16.jt(1680);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var41 = eab.eWg.a(eab.eOr, new jhx(var23.OX()));
                  var3.add(new az(var19, var41.h()));
               }

               var23 = var16.jt(1744);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var42 = eab.eWg.a(eab.eOB, new jhx(var23.OX()));
                  var3.add(new az(var19, var42.h()));
               }

               var23 = var16.jt(6416);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var43 = eab.eWg.a(eab.eOD, new jhx(var23.OX()));
                  var3.add(new az(var19, var43.h()));
               }

               var23 = var16.jt(1936);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var44 = eab.eWg.a(eab.eOs, new jhx(var23.OX()));
                  var3.add(new az(var19, var44.h()));
               }

               var23 = var16.jt(2096);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var45 = eab.eWg.a(eab.eOt, new jhx(var23.OX()));
                  var3.add(new az(var19, var45.h()));
               }

               var23 = var16.jt(2704);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var46 = eab.eWg.a(eab.eOu, new jhx(var23.OX()));
                  var3.add(new az(var19, var46.h()));
               }

               var23 = var16.jt(3248);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var47 = eab.eWg.a(eab.eOv, new jhx(var23.OX()));
                  var3.add(new az(var19, var47.h()));
               }

               var23 = var16.jt(3280);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var48 = eab.eWg.a(eab.eOw, new jhx(var23.OX()));
                  var3.add(new az(var19, var48.h()));
               }

               var23 = var16.jt(4464);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var49 = eab.eWg.a(eab.eOE, new jhx(var23.OX()));
                  var3.add(new az(var19, var49.h()));
               }

               var23 = var16.jt(3536);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var50 = eab.eWg.a(eab.eOx, new jhx(var23.OX()));
                  var3.add(new az(var19, var50.h()));
               }

               var23 = var16.jt(3568);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var51 = eab.eWg.a(eab.eOF, new jhx(var23.OX()));
                  var3.add(new az(var19, var51.h()));
               }

               var23 = var16.jt(4016);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var52 = eab.eWg.a(eab.eOC, new jhx(var23.OX()));
                  var3.add(new az(var19, var52.h()));
               }

               var23 = var16.jt(4496);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var53 = eab.eWg.a(eab.eOy, new jhx(var23.OX()));
                  var3.add(new az(var19, var53.h()));
               }

               var23 = var16.jt(4912);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var54 = eab.eWg.a(eab.eOz, new jhx(var23.OX()));
                  var3.add(new az(var19, var54.h()));
               }

               var23 = var16.jt(5536);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var55 = eab.eWg.a(eab.eOA, new jhx(var23.OX()));
                  var3.add(new az(var19, var55.h()));
               }

               var23 = var16.jt(4208);
               if (var23 != null && var23.OX() != 0.0F) {
                  hbe var56 = eab.eWg.a(eab.eOG, new jhx(var23.OX()));
                  var3.add(new az(var19, var56.h()));
               }
            }

            int var20 = 0;

            for (SFEnchantmentConstants$EnchantmentType var57 : (Iterable<SFEnchantmentConstants$EnchantmentType>)(SFEnchantmentConstants$EnchantmentType.ListOfValue)) {
               ca var58 = this.dED;
               bee var59 = var16.lG(var57.AttributeType);
               if (var59 != null && var59.getEnchantmentInfo() != null) {
                  if (var20 == 0) {
                     var3.add(new az(this.kEC, new lns(" ").h()));
                     var3.add(new az(this.kED, new lns("Enchantments:").h()));
                     var3.add(new az(this.kED, new lns("----------------").h()));
                  }

                  var20++;
                  bhq var61 = new bhq(var59.getEnchantmentName(), var59.Kf());
                  var3.add(new az(var58, var61.h()));
               }
            }
         } else if (var1 instanceof gft) {
            gft var17 = (gft)var1;
            bie var21 = (bie)var2;
            hbe var40 = eab.eWh.a(new jhx(var17.getLevel()));
            var3.add(new az(this.dED, var40.h()));
         }
      } else {
         if (var2 instanceof bie) {
            SFTrainingRule var14 = lji.Lk(var2.Type);
            if (var14 == null) {
               return;
            }

            kjq[] var5 = var14.Requirements;
            var3.add(new az(this.kED, eab.eWj.h()));

            for (kjq var9 : var5) {
               if (var9 instanceof SFRequirementForSkill) {
                  r var10 = new r(((SFRequirementForSkill)var9).SkillLevel);
                  fcv var11 = hsj.bvK().pi(((SFRequirementForSkill)var9).SkillType);
                  if (var11 != null) {
                     hbe var12 = eab.eWi.a(var11.KQ(), var10);
                     var3.add(new az(this.dED, var12.h()));
                  }
               } else if (var9 instanceof SFRequirementForAttribute) {
                  SFRequirementForAttribute var60 = (SFRequirementForAttribute)var9;
                  r var62 = new r(var60.AttributeValue);
                  lns var63 = new lns(var60.getAttributeName());
                  hbe var13 = eab.eWi.a(var63, var62);
                  var3.add(new az(this.dED, var13.h()));
               }
            }
         }
      }
   }

   public final void IX() {
      assert this.bO;
      assert this.bBi == null;
      this.bBi = this.a("This button is temporarily disabled.", null, new ljj[]{byf}, null, byf, byf, this.bAQ);
   }

   // $VF: Unable to simplify switch on enum
   // Please report this to the Vineflower issue tracker, at https://github.com/Vineflower/vineflower/issues with a copy of the class file (if you have the rights to distribute it!)
   public final ivp b(an var1) {
      assert this.bO;
      SFGuiDarkfall$ClutterizerSelector var2 = (SFGuiDarkfall$ClutterizerSelector)this.bAJ.sA().gL();
      switch (var2) {
         case ANIMATING:
            return new htu(this, this.bAJ.sB(), var1);
         case FADING:
            return new fbz(this, this.bAJ.sB(), var1);
         default:
            assert false : this.bAJ.sA();
            return new fbz(this, this.bAJ.sB(), var1);
      }
   }

   public final boolean IY() {
      assert this.bO;
      return this.bBf;
   }

   public final boolean IZ() {
      assert this.bO;
      return this.JP.auk() - this.bzE < 2.0;
   }

   public final float d(boolean var1, boolean var2) {
      if (var1 && !this.IY()) {
         return (float)this.bAJ.sJ().getValue();
      } else {
         return var2 ? (float)this.bAJ.sH().getValue() : (float)this.bAJ.sI().getValue();
      }
   }

   public final void Ja() {
      if (this.bAJ.sN().getValue()) {
         this.c(true, true);
         this.bBk = new heg(this, (String)null, this.bBd);
         this.bAF.c(this.bBk);
         this.bBk.aGt();
      }
   }

   @Override
   public final boolean persistentPersist(SFPersistence var1) {
      assert this.bO;
      var1.persist("GuiOptions", this.bAJ);
      SFPersistence var2 = var1.newScope("Chat");
      this.bAB.persistentPersist(var2);
      var2 = var1.newScope("WindowFactories_Predefined");
      this.f(var2);
      DfUiLayout.persist(this, var1.newScope("DfLayout"));   // ui_overhaul 6d: which windows were centred
      var1.persist("WindowFactories_Dynamic", this.bAz.kAJ);
      if (var1.isReading()) {
         this.bAx.bXm();
         this.bAy.aJP();
         this.bAz.ccN();
      }

      return var1.isReading();
   }

   @Override
   protected void ah() {
      assert this.bO;
      this.bAC.dispose();
      this.bAA.dispose();
      this.bAz.dispose();
      this.bAw.dispose();
      this.bAx.dispose();
      this.bAy.dispose();
      this.bAB.dispose();
      this.bAE.dispose();
      this.d(false);
      super.ah();
      assert this.bzF.isEmpty();
      this.bO = false;
      hip.icS = false;
   }

   @Override
   protected void cK() {
      assert this.bO;
      if (this.bBf) {
         super.cK();
      }
   }

   @Override
   protected hvg Jb() {
      assert this.bO;
      return new hvz();
   }

   @Override
   protected void a(hvg var1) {
      assert this.bO;
      hvz var2 = (hvz)var1;
      super.a(var1);
      var2.bBf = this.bBf;
   }

   @Override
   protected void b(hvg var1) {
      assert this.bO;
      hvz var2 = (hvz)var1;
      super.b(var1);
      this.c(var2.bBf, false);
   }

   @Override
   protected int Jc() {
      assert this.bO;
      return (int)this.bAJ.sx().getValue();
   }

   @Override
   protected double Jd() {
      assert this.bO;
      return this.bAJ.sF().getValue();
   }

   @Override
   protected void Je() {
      assert this.bO;
      if (!this.bBf) {
         this.c(true, true);
      }

      this.cdi();
   }

   @Override
   protected void Jf() {
      assert this.bO;
      this.cN().zG();
   }

   @Override
   protected void b(SFPersistentStore$Direction var1) {
      assert this.bO;
      String var2 = this.cN().cq("gui_persistence");
      boolean var3 = fbp.a(this, var1, var2, "GuiPersistence", hip.icW);
      if (var1 == SFPersistentStore$Direction.INPUT) {
         DfUiLayout.loaded(this, var3);      // ui_overhaul 6d: no file yet for this character -> the default layout
      }
   }

   /** ui_overhaul 6d (DfUiLayout): the window factories (MAIN_MENU, COMPASS, MINIMAP, HOTBAR, DESCRIPTION ...) */
   public final Collection dfFactories() {
      return this.bAD;
   }

   @Override
   protected void eG() {
      super.eG();
      this.bAE.bFE();
   }

   @Override
   protected void Jg() {
      if (this.bBf) {
         super.Jg();
      }
   }

   @Override
   protected zo Jh() {
      return this.bAF;
   }

   @Override
   protected hoh Ji() {
      List var1 = this.iqK.yk();

      for (int var2 = var1.size() - 1; var2 >= 0; var2--) {
         eqi var3 = (eqi)var1.get(var2);
         if (var3 instanceof hoh && !(var3 instanceof gko)) {
            return (hoh)var3;
         }
      }

      return null;
   }

   @Override
   protected void Jj() {
      assert this.bO;
      super.Jj();
      boolean var1 = this.bsS() != null;
      this.cN().cO(var1);
   }

   @Override
   protected void a(SFSize var1) {
      boolean[] dfCentred = DfUiLayout.centredNow(this);   // ui_overhaul 6d: centred windows stay centred
      HashMap var2 = new HashMap();

      for (eqi var4 : (Iterable<eqi>)(this.bAF.yk())) {
         if (!(var4 instanceof kca)) {
            this.bAF.a(var4, (float)0.0F);
         } else {
            SFPoint var5 = var4.aFX();
            var5 = this.d(var5, var4.getSize());
            var2.put(var4, var5);
         }
      }

      super.a(var1);

      for (eqi var7 : (Iterable<eqi>)(var2.keySet())) {
         SFPoint var9 = (SFPoint)var2.get(var7);
         var9 = this.e(var9, var7.getSize());
         var7.x(var9);
      }

      DfUiLayout.resized(this, dfCentred);
   }

   private void ci(boolean var1) {
      this.cN().cN(this.bBf);
      if (this.bBf) {
         if (var1) {
            this.a(this.byg.khM);
         }

         this.C(this.iqK.Se().getCenterPoint());
         this.c(this.iqq);
         this.bAF.qG().aGt();
      } else {
         if (this.bAE.acF()) {
            this.bAE.acx();
         }

         if (this.bth() != null) {
            this.u(null);
         }

         if (this.btm()) {
            this.aGl();
         }

         if (var1) {
            this.a(this.byg.khN);
         }

         this.C(byd);
         this.c((gdn)null);
         this.btB();
         this.bts();
         this.bAF.i((eqi)null);
      }

      this.bzF.aKM();
   }

   private void Jk() {
      this.bAB.cT();
   }

   private void f(SFPersistence var1) {
      for (eqn var3 : (Iterable<eqn>)(this.bAD)) {
         var1.persist(var3.buq, var3);
      }
   }

   protected final void Jl() {
      assert this.bAf.aGQ();
      this.bAf.aGT();
   }

   public final void Jm() {
      assert this.bBj == null;
      this.bBj = this.a(eab.eRw.h(), null, new ljj[]{byf}, null, byf, byf, this.bAS);
   }

   private void cX() {
      if (this.bAB != null) {
         int var1 = this.bzG.z(this.JP.auk());
         if (var1 != 0) {
            hip.axc = var1;
            this.bAB.cX();
         }
      }
   }

   private void Jn() {
      int var1 = this.JP.aum();
      if (var1 >= this.bBh + 2) {
         this.bBh = var1;
         this.c(!this.bBf, true);
      }
   }

   private void Jo() {
      this.c(true, true);
   }

   private void d(iya var1) {
      this.cN().c(var1);
   }

   public void b(clk var1) {
      if (this.bAb.aGQ()) {
         cif var2 = this.bAb.SY();
         var2.b(var1);
      }
   }

   private hse a(SFPaperdollConstants$LayerTypes var1, int var2, SFPoint var3, lzk var4) {
      lzk var5;
      switch (var4.ang.W) {
         case 32:
            var5 = this.byg.kcJ;
            break;
         case 64:
            var5 = this.byg.kcK;
            break;
         case 128:
            var5 = this.byg.kcI;
            break;
         default:
            assert false : var4.ang.W;
            var5 = null;
      }

      return new hse(var1, var2, var3, var4, var5);
   }

   private void d(boolean var1) {
      this.JP.aun().a(var1, this.bAU);
      this.bAJ.sy().gO().a(var1, this.bAR);
      this.cN().zC().a(var1, this.bAT);
      this.cN().aIw.a(var1, this.bBc);
      this.bAv.gO().a(var1, this.bAV);
      this.bAu.gO().a(var1, this.bAW);
      esj var2 = this.cN().gN;
      var2.a(var1, fti.gSm, this.bAX);
      var2.a(var1, fti.gSk, this.bAY);
      var2.a(var1, fti.gSl, this.bAZ);
      var2.a(var1, fti.gSj, this.bBa);
      var2.a(var1, fti.gTs, this.bBb);
   }

   // $VF: synthetic method
   static boolean d(bcs var0) {
      return var0.bO;
   }

   // $VF: synthetic method
   static boolean e(bcs var0) {
      return var0.bBf;
   }

   // $VF: synthetic method
   static kca f(bcs var0) {
      return var0.bBi;
   }

   // $VF: synthetic method
   static kca a(bcs var0, kca var1) {
      return var0.bBi = var1;
   }

   // $VF: synthetic method
   static kca g(bcs var0) {
      return var0.bBj;
   }

   // $VF: synthetic method
   static kca b(bcs var0, kca var1) {
      return var0.bBj = var1;
   }

   // $VF: synthetic method
   static void h(bcs var0) {
      var0.cX();
   }

   // $VF: synthetic method
   static void a(bcs var0, iya var1) {
      var0.d(var1);
   }

   // $VF: synthetic method
   static void i(bcs var0) {
      var0.Jk();
   }

   // $VF: synthetic method
   static void j(bcs var0) {
      var0.Jn();
   }

   // $VF: synthetic method
   static void k(bcs var0) {
      var0.Jo();
   }

   // $VF: synthetic method
   static boolean a(bcs var0, boolean var1) {
      return var0.bBg = var1;
   }

   // $VF: synthetic method
   static boolean l(bcs var0) {
      return var0.bBg;
   }

   // $VF: synthetic method
   static heg m(bcs var0) {
      return var0.bBk;
   }

   // $VF: synthetic method
   static heg a(bcs var0, heg var1) {
      return var0.bBk = var1;
   }
}
