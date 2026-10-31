// override_ui: copied from Source/java_merged/kns.java (2026-10-21), edited for the UI overhaul (Source/notes/ui_overhaul.md)
import java.io.ByteArrayInputStream;
import java.io.InvalidObjectException;
import spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum;
import spenefett.gui.framework.components.SFComponentBorder$SelectorOfSection;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.SFComponentViewport$TypeOfBackgroundEnum;
import spenefett.gui.framework.components.SFComponentViewslit$TypeOfBackgroundEnum;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPersistentStore$Direction;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public abstract class kns extends grc {
   private static final ljj bbT = new ljj(eab.eRi);
   private static final ljj bbU = new ljj(eab.eRj);
   private static final SFColorRGBA kCY = new SFColorRGBA(0.8F, 0.8F, 0.8F, 1.0F);
   public final agd kCZ = new agd();
   private final hcz kDa = new iim(this);
   private final fak kDb = new iiu(this);
   public final evp ghV = new hbq(cvh.eaR, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp ghX = new hbq(cvh.eaK, cvh.eaI, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final iwf ghZ = new iwf(this.ghX, fna.gim);
   public final evp kDc = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDd = new hbq(this.kCZ.aqI, agd.ary, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDe = new hbq(this.kCZ.aqB, agd.arx, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDf = new ilv(this.kCZ.aqI, agd.arx, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDg = new ilv(this.kCZ.aqI, agd.arx, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDh = new ilv(
      this.kCZ.aqI, DfUiTheme.TEXT_DIM, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP
   );
   public final evp kDi = new ilv(this.kCZ.aqI, DfUiTheme.WARN, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDj = new ilv(this.kCZ.aqI, DfUiTheme.DANGER, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDk = new ilv(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDl = new ilv(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDm = new ilv(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDn = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDo = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final bsp kDp = new bsp(this.kCZ.arO, this.kCZ.asj);
   public final aht kDq = new aht(
      this.kCZ.aqI, agd.arz, agd.arz.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true, this.kCZ.aso
   );
   public final aht kDr = new aht(
      this.kCZ.aqD, agd.arB, agd.arB.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true, this.kCZ.aso
   );
   public final aht kDs = new aht(
      this.kCZ.aqE, agd.arC, agd.arC.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true, this.kCZ.aso
   );
   public final aht kDt = new aht(
      this.kCZ.aqF, agd.arD, agd.arD.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true, this.kCZ.aso
   );
   public final aht kDu = new aht(
      this.kCZ.aqI, agd.arz, agd.arz.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true, this.kCZ.aso
   );
   public final aht kDv = new aht(
      this.kCZ.aqI, agd.arz, agd.arz.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.TOP, true, this.kCZ.aso
   );
   public final aht kDw = new aht(
      this.kCZ.aqO, agd.arz, agd.arz.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true, this.kCZ.asq
   );
   public final aht kDx = new aht(
      this.kCZ.aqP, agd.arz, agd.arz.newShiftedBy(this.kCZ.asr), SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true, this.kCZ.asq
   );
   public final evp kDy = new ilv(DfUiTheme.font("Arial", 7, 400), agd.arx, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDz = new ilv(DfUiTheme.font("Arial", 7, 400), agd.arA, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDA = new ilv(DfUiTheme.font("Arial", 7, 400), agd.arx, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.BOTTOM);
   public final evp kDB = new ilv(DfUiTheme.font("Arial", 7, 400), agd.arA, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.BOTTOM);
   public final evp kDC = new ilv(this.kCZ.aqK, agd.arx, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDD = new hbq(this.kCZ.aqJ, agd.arx, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp kDE = new hbq(this.kCZ.aqJ, agd.arx, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp kDF = new ilv(this.kCZ.aqM, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDG = new ilv(this.kCZ.aqM, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDH = new ilv(this.kCZ.aqM, agd.arw, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDI = new hbq(this.kCZ.aqM, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp kDJ = new ilv(this.kCZ.aqM, agd.arz, SFComponentText$ALIGNMENT_X.RIGHT, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDK = new ilv(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
   public final evp kDL = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp kDM = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDN = new hbq(this.kCZ.aqC, agd.ary, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE, true);
   public final evp kDO = new ilv(this.kCZ.aqH, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.BOTTOM);
   public final evp kDP = new ilv(this.kCZ.aqM, agd.arG, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDQ = new ilv(this.kCZ.aqI, agd.arH, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDR = new ilv(this.kCZ.aqG, agd.arG, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDS = new hbq(this.kCZ.aqI, agd.arF, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final evp kDT = new ilv(this.kCZ.aqI, agd.arJ, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDU = new ilv(this.kCZ.aqM, agd.arI, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final evp kDV = new ilv(this.kCZ.aqL, agd.arE, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);
   public final aes cvK = new aes(this.kCZ.arp, this.kCZ.arq, this.kCZ.ari);
   public final iri kDW = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 2, 2, "gui/dfui/border/control/corner_top_left", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 4, 2, "gui/dfui/border/control/edge_top", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 2, 2, "gui/dfui/border/control/corner_top_right", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 2, 4, "gui/dfui/border/control/edge_right", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT,
            2,
            2,
            "gui/dfui/border/control/corner_bottom_right",
            SFComponentBorder$Section$STYLE$BehaviorEnum.None
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 2, "gui/dfui/border/control/edge_bottom", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT,
            2,
            2,
            "gui/dfui/border/control/corner_bottom_left",
            SFComponentBorder$Section$STYLE$BehaviorEnum.None
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 2, 4, "gui/dfui/border/control/edge_left", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final iri kDX = new iri(0, 0, 0, 0, 0, 0, 0, 0, new jjs[0]);
   public final bjl Tm = new bjl(this.cvK, this.kCZ.art, this.kCZ.arh, this.kCZ.arj, this.kCZ.ark, this.kCZ.arl);
   public final hkf gkd = new hkf(this.Tm, this.kCZ.ass, 10, this.kDF);
   public final koc kDY = new koc(
      this.Tm,
      new fvv[]{new fvv(new int[]{this.kCZ.asu.W, this.kCZ.asv.W, this.kCZ.asw.W}), new fvv(new int[]{this.kCZ.asu.H, this.kCZ.asv.H, this.kCZ.asw.H})},
      new eig[][]{{this.kCZ.asx, this.kCZ.asy, this.kCZ.asz}, {this.kCZ.asA, this.kCZ.asB, this.kCZ.asC}, {this.kCZ.asD, this.kCZ.asE, this.kCZ.asF}},
      new SFPoint(1, 1)
   );
   public final duq kDZ = new duq(this.kDY, this.kDK, 8, 8, 8, 8, this.kCZ.aqU);
   public final duq kEa = new duq(this.kDY, this.kDK, 5, 3, 5, 3, this.kCZ.aqU);
   public final djx kEb = new djx(new ilv(this.kCZ.aqQ, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP));
   public final djx kEc = new djx(new ilv(this.kCZ.aqR, agd.ary, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP));
   public final djx kEd = new djx(new ilv(this.kCZ.aqS, agd.arz, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP));
   public final icf kEe = new icf(this.kDp, this.kDk, this.kCZ.ask, this.kCZ.aun, 2, 2, this.kCZ.aqm, this.kCZ.asn);
   public final fnr kEf = new fnr(ggb.hjy, this.kDk, this.kCZ.ask, this.kCZ.aun, 2, 2, this.kCZ.aqm, this.kCZ.asn);
   public final evp kEg = new hbq(this.kCZ.aqI, agd.arz, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.TOP, true);
   public final fnr kEh = new fnr(ggb.hjy, this.kEg, this.kCZ.ask, this.kCZ.aun, 2, 2, this.kCZ.aqm, this.kCZ.asn);
   public final fnr kEi = new fnr(ggb.hjy, this.kDo, this.kCZ.ask, this.kCZ.aun, 2, 2, this.kCZ.aqm, this.kCZ.asn);
   public final djo kEj = new djo(
      SFDimension.HORIZONTAL,
      this.cvK,
      this.Tm,
      this.kCZ.atY,
      this.kCZ.atX,
      this.kCZ.aua,
      this.kCZ.atZ,
      a(this.Tm, SFDimension.HORIZONTAL, this.kCZ.aud, this.kCZ.auc, this.kCZ.aub)
   );
   public final djo kEk = new djo(
      SFDimension.VERTICAL,
      this.cvK,
      this.Tm,
      this.kCZ.aug,
      this.kCZ.auf,
      this.kCZ.aui,
      this.kCZ.auh,
      a(this.Tm, SFDimension.VERTICAL, this.kCZ.aul, this.kCZ.auk, this.kCZ.auj)
   );
   public final ffd kEl = new ffd(SFComponentViewport$TypeOfBackgroundEnum.Watermark, this.kDp, this.kCZ.aue, new djo[]{this.kEj, this.kEk});
   public final ffd kEm = new ffd(SFComponentViewport$TypeOfBackgroundEnum.Watermark, ggb.hjy, this.kCZ.aue, new djo[]{this.kEj, this.kEk});
   public final gcs ewK = new gcs(this.cvK, this.kDW);
   public final dnc Tq = new dnc(this.ewK, this.kEl);
   public final dnc kEn = new dnc(this.ewK, this.kEm);
   public final alj kEo = new alj(this.Tq, this.kEf);
   public final alj kEp = new alj(this.Tq, this.kEi);
   public final ket kEq = new ket(this.Tq, this.kEe);
   koc kEr = new koc(this.Tm, new fvv[]{new fvv(new int[]{16, 1, 16}), new fvv(32)}, new eig[][]{{this.kCZ.asW, this.kCZ.asX, this.kCZ.asV}}, new SFPoint(1, 0));
   koc kEs = new koc(this.Tm, new fvv[]{new fvv(new int[]{16, 1, 16}), new fvv(16)}, new eig[][]{{this.kCZ.atn, this.kCZ.ato, this.kCZ.atm}}, new SFPoint(1, 0));
   public final duq kEt = new duq(this.kEr, this.kDK, 16, 0, 16, 0, this.kCZ.aqU);
   public final duq kEu = new duq(this.kEs, this.kDO, 16, 0, 16, 0, this.kCZ.aqU);
   public final kik kEv = new kik(this.Tm, this.kCZ.atu, this.kCZ.atv);
   public final gyk kEw = new gyk(
      this.cvK, SFDimension.VERTICAL, this.kCZ.ard, this.kCZ.are, this.kCZ.arf, SFColorRGBA.COLORSHIFT_NEUTRAL, this.kCZ.arg, this.kCZ.ara
   );
   public final ask kEx = new ask(this.Tm, this.kEw);
   public final bsp kEy = new bsp(this.kCZ.aqT, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final tu end = new tu(this.kDp, this.kCZ.auG, this.kCZ.auI, this.kCZ.auH);
   public final tu kEz = new tu(ggb.hjy, this.kCZ.auG, this.kCZ.auI, this.kCZ.auH);
   public final dle aLF = new dle(
      this.end, this.kDZ, eab.eRk, this.kCZ.auK, eab.eRp, this.kCZ.auK, eab.eRr, this.kCZ.auK, eab.eVK, this.kCZ.auJ, eab.eRq, eab.eRi, eab.eRj
   );
   public final khr kEA = new khr(this.aLF, this.kEn);
   public final ca kEB = new ca(this.kDR);
   public final ca dED = new ca(this.kDQ);
   public final ca kEC = new ca(this.kDP);
   public final ca kED = new ca(this.kDU);
   public final ca dEE = new ca(this.kDS);
   public final ca kEE = new ca(this.kDT);
   public final ca kEF = new ca(this.kDV);
   public lzd kEG = new lzd(new bsp(this.kCZ.atQ, this.kCZ.atU), 200, null, this.kCZ.atR);
   public final lxi dBU = new lxi(ggb.hjy);
   public final bsp kEH = new bsp(this.kCZ.aqT, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final iio kEI = new iio(this.cvK, this.kDW, this.kEf, this.Tm, this.kCZ.aug, this.kCZ.auf);
   public final gyk baf = new gyk(this.cvK, SFDimension.HORIZONTAL, this.kCZ.aqV, this.kCZ.aqW, this.kCZ.aqX, this.kCZ.aqY, this.kCZ.aqZ, this.kCZ.ara);
   public final cey kEJ = new cey(this.dBU);
   public final fvi kEK = new fvi(this.kEJ, 16, SFColorRGBA.COLORSHIFT_NEUTRAL, this.kCZ.aru, this.kCZ.arq, this.kCZ.arp, lzk.lEn, this.kCZ.aun);
   public final bsp kEL = new bsp(this.kCZ.arP, this.kCZ.asj);
   public final cey gVa = new cey(this.dBU);
   public final cwe kEM = new cwe(this.Tm, this.kCZ.aur, this.kCZ.aus, 100, 24, 12, null, null, null);
   public final kvn kEN = new kvn(this.gVa, this.kEM);
   public final dfv kEO = new dfv(this.kDk, SFColorRGBA.COLORSHIFT_NEUTRAL);
   public final lsw kEP = new lsw(this.kEN, this.kCZ.aun, this.kCZ.arq, 16);
   public final fog kEQ = new fog(this.end, this.kDZ, this.kCZ.auK, this.kDD, this.kDI, this.gkd);
   public final uz kER = new uz(this.kDW, this.Tm, this.kDp, this.kDk, this.kCZ.auw, this.kEK, this.Tq, 180);
   public final hay kES = new hay(
      new hpj(SFComponentViewslit$TypeOfBackgroundEnum.NoMansLand, new bsp(this.kCZ.asS, SFColorRGBA.COLORSHIFT_NEUTRAL), this.Tm, this.kCZ.asZ, this.kCZ.ata),
      this.kCZ.asM,
      this.kCZ.asT,
      this.kCZ.asS,
      this.kCZ.asU,
      this.kCZ.asQ,
      this.kCZ.asR,
      this.kCZ.asO,
      this.kCZ.asN,
      this.kCZ.asP,
      this.kCZ.ats,
      new eps(
         new bsp(this.kCZ.asS, SFColorRGBA.COLORSHIFT_NEUTRAL),
         32,
         16,
         new fll(this.kEt, this.Tm, this.kCZ.att, this.kCZ.atw, new SFPoint(10, -1), 2),
         this.kCZ.asY,
         this.kCZ.asW,
         this.kCZ.asX,
         this.kCZ.asV
      )
   );
   public final hay kET = new hay(
      new hpj(SFComponentViewslit$TypeOfBackgroundEnum.NoMansLand, new bsp(this.kCZ.atj, SFColorRGBA.COLORSHIFT_NEUTRAL), this.Tm, this.kCZ.atq, this.kCZ.atr),
      this.kCZ.atd,
      this.kCZ.atk,
      this.kCZ.atj,
      this.kCZ.atl,
      this.kCZ.ath,
      this.kCZ.ati,
      this.kCZ.atf,
      this.kCZ.ate,
      this.kCZ.atg,
      this.kCZ.ats,
      new eps(
         new bsp(this.kCZ.atj, SFColorRGBA.COLORSHIFT_NEUTRAL),
         16,
         16,
         new fll(this.kEu, this.Tm, this.kCZ.att, this.kCZ.atw, new SFPoint(10, 4), 2),
         this.kCZ.atp,
         this.kCZ.atn,
         this.kCZ.ato,
         this.kCZ.atm
      )
   );
   public final iri kEU = new iri(
      32,
      0,
      32,
      0,
      32,
      0,
      32,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 8, 10, "gui/dfui/border/frame_captionless/nw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.SHOULDER_TOP_LEFT, 32, 10, "gui/dfui/border/frame_captionless/nnw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 4, 10, "gui/dfui/border/frame_captionless/n", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_TOP_RIGHT,
            32,
            10,
            "gui/dfui/border/frame_captionless/nne",
            SFComponentBorder$Section$STYLE$BehaviorEnum.None
         ),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 8, 10, "gui/dfui/border/frame_captionless/ne", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 8, 4, "gui/dfui/border/frame_captionless/e", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, 8, 10, "gui/dfui/border/frame_captionless/se", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_RIGHT,
            32,
            10,
            "gui/dfui/border/frame_captionless/sse",
            SFComponentBorder$Section$STYLE$BehaviorEnum.None
         ),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 10, "gui/dfui/border/frame_captionless/s", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(
            SFComponentBorder$SelectorOfSection.SHOULDER_BOTTOM_LEFT,
            32,
            10,
            "gui/dfui/border/frame_captionless/ssw",
            SFComponentBorder$Section$STYLE$BehaviorEnum.None
         ),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, 8, 10, "gui/dfui/border/frame_captionless/sw", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 8, 4, "gui/dfui/border/frame_captionless/w", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final lnm kEV = new lnm(this.kEU);
   public final img kEW = new img(new lnm(this.kEU));
   public final iri kEX = new iri(
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      0,
      new jjs[]{
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, 1, 1, "gui/dfui/border/highlight/corner", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_TOP, 4, 1, "gui/dfui/border/highlight/edge_horizontal", SFComponentBorder$Section$STYLE$BehaviorEnum.Move),
         a(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, 1, 1, "gui/dfui/border/highlight/corner", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, 1, 4, "gui/dfui/border/highlight/edge_vertical", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, 1, 1, "gui/dfui/border/highlight/corner", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, 4, 1, "gui/dfui/border/highlight/edge_horizontal", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
         a(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, 1, 1, "gui/dfui/border/highlight/corner", SFComponentBorder$Section$STYLE$BehaviorEnum.Size),
         a(SFComponentBorder$SelectorOfSection.EDGE_LEFT, 1, 4, "gui/dfui/border/highlight/edge_vertical", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
      }
   );
   public final lnm dEB = new lnm(this.kEX);
   private final hcz kEY = new iix(this);
   private final hcz aIx = new ija(this);
   public final bny kEZ = new bny(this.kDp, this.kCZ.auL, this.kCZ.auM, this.kCZ.auN, this.kCZ.aun, true, this.kDL);
   public final dgv kFa = new dgv(this.Tq, this.kEZ);
   private gdf kFb;
   private boolean Initialized;
   private kca kFc;
   public final iri kFd = new iri(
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
   // $VF: synthetic field
   static final boolean s = !kns.class.desiredAssertionStatus();

   public static final SFColorRGBA[] pl(String var0) {
      try {
         byte[] var2 = kqo.qD("bitmap/" + var0);
         ByteArrayInputStream var3 = new ByteArrayInputStream(var2);
         hpg var4 = new hpg();
         var4.read(var3);
         if (var4.btX() != 24) {
            throw new InvalidObjectException("expected 24 bits per pixel");
         }

         if (var4.getHeight() != 1) {
            throw new InvalidObjectException("expected 1 pixel height");
         }

         var3.close();
         byte[] var5 = var4.btY();
         SFColorRGBA[] var1 = new SFColorRGBA[var4.getWidth()];
         int var6 = 0;

         for (int var7 = 0; var7 < var1.length; var7++) {
            int var8 = var5[var6++] & 255;
            int var9 = var5[var6++] & 255;
            int var10 = var5[var6++] & 255;
            var1[var7] = new SFColorRGBA(var10 / 255.0F, var9 / 255.0F, var8 / 255.0F, 1.0F);
         }

         return var1;
      } catch (Exception var11) {
         return new SFColorRGBA[]{SFColorRGBA.BRIGHT_WHITE};
      }
   }

   public kns(bji var1, how var2, SFSize var3) {
      super(var1, new fol(kCY), var2, var3);
      this.Initialized = true;
      this.d(true);
   }

   public final void cdg() {
      this.Je();
   }

   public final void a(SFPersistentStore$Direction var1) {
      this.b(var1);
   }

   @Override
   protected kca a(String var1, String var2, ljj[] var3, String var4, boolean var5, Object var6, ljj var7, ljj var8) {
      assert this.Initialized;
      SFSize var9 = hcl.a(this, var1, var2, this.kEQ, var3, var4, 640);
      lnm var10 = this.kEV;
      SFSize var11 = var9.h(var10.Tl.bIy());
      SFPoint var12 = this.iqK.Se().getPointToCenter(var11);
      kca var13 = new kca(this, (String)null, var12, var11, var10);
      hcl var14 = new hcl(this, (String)null, SFPoint.ZERO, this.kEQ, var1, var2, var3, var4, var5, var6, var7, var8, new jer(this, var13), 640);
      var13.y(var14);
      return var13;
   }

   @Override
   protected void ah() {
      assert this.Initialized;
      this.d(false);
      super.ah();
      this.Initialized = false;
   }

   @Override
   protected int btv() {
      assert this.Initialized;
      return 8;
   }

   @Override
   protected int Jc() {
      assert this.Initialized;
      return 2000;
   }

   @Override
   protected double btw() {
      assert this.Initialized;
      return 0.2;
   }

   @Override
   protected int btx() {
      assert this.Initialized;
      return 3;
   }

   @Override
   protected float bty() {
      assert this.Initialized;
      return 8.0F;
   }

   @Override
   protected double Jd() {
      assert this.Initialized;
      return 0.2;
   }

   @Override
   protected lex btz() {
      return this.kCZ.arn;
   }

   @Override
   protected an a(SFPoint var1, lzk var2, az[] var3, az var4) {
      SFSize var5 = ei.a(this, this.kEG, var2, var3, var4);
      img var6 = this.kEW;
      ei var7 = new ei(this, (String)null, SFPoint.ZERO, var5, this.kEG, var2, var3, var4);
      var5 = var5.h(var6.iWk.Tl.bIy());
      ifx var8 = new ifx(this, (String)null, var1, var5, this.kEW, new ahq(true));
      var8.y(var7);
      return var8;
   }

   @Override
   protected SFSize btA() {
      return this.kCZ.atS;
   }

   protected abstract void Je();

   protected abstract void Jf();

   protected void b(SFPersistentStore$Direction var1) {
      assert kax.bz(var1);
   }

   protected abstract zo Jh();

   protected final boolean cdh() {
      return this.kFc != null;
   }

   protected final void cdi() {
      assert this.Initialized;
      assert this.kFc == null;
      this.kFc = this.a(eab.eRv.h(), null, new ljj[]{bbT, bbU}, null, bbT, bbU, this.kEY);
   }

   protected final void cdj() {
      assert this.Initialized;
      assert this.kFc != null;
      this.v(this.kFc);
      assert this.kFc == null;
   }

   private static koc a(bjl var0, SFDimension var1, eig var2, eig var3, eig var4) {
      fvv[] var5;
      eig[][] var6;
      SFPoint var7;
      switch (var1) {
         case HORIZONTAL:
            var5 = new fvv[]{new fvv(new int[]{var2.ang.W, var3.ang.W, var4.ang.W}), new fvv(var2.ang.H)};
            var6 = new eig[][]{{var2, var3, var4}};
            var7 = new SFPoint(1, 0);
            break;
         case VERTICAL:
            var5 = new fvv[]{new fvv(var2.ang.W), new fvv(new int[]{var2.ang.H, var3.ang.H, var4.ang.H})};
            var6 = new eig[][]{{var2}, {var3}, {var4}};
            var7 = new SFPoint(0, 1);
            break;
         default:
            assert false;
            return null;
      }

      return new koc(var0, var5, var6, var7);
   }

   protected static final jjs a(SFComponentBorder$SelectorOfSection var0, int var1, int var2, String var3, SFComponentBorder$Section$STYLE$BehaviorEnum var4) {
      return a(var0, 0, 0, var1, var2, var3, var4);
   }

   protected static final jjs a(
      SFComponentBorder$SelectorOfSection var0, int var1, int var2, int var3, int var4, String var5, SFComponentBorder$Section$STYLE$BehaviorEnum var6
   ) {
      lzk var7 = var5 == null ? lzk.lEn : new lzk(var1, var2, var3, var4, var5 + ".dds");
      ebl var8 = var5 == null ? null : ayv.dg("texture/dds/" + var5 + "_s.bmp");
      if (var8 != null && (var1 != 0 || var2 != 0)) {
         var8 = new kng(var1, var2, var3, var4, var8);
      }

      return new jjs(var0, var7, var8, var6);
   }

   private void cdk() {
      if (this.kFb != null) {
         this.kFb.remove();
         this.kFb = null;
      } else {
         kga var1 = new kga(
            new img(new lnm(this.kFd)),
            this.kEy,
            this.Tq,
            this.kEN,
            this.kDZ,
            this.kCZ.aun,
            this.kCZ.arq,
            16,
            this.kDF,
            this.kDk,
            this.dEB,
            this.kCZ.arr,
            this.dEB,
            this.kCZ.ars,
            this.dED,
            this.dEE
         );
         this.kFb = new gdf(this, (String)null, new SFPoint(100, 100), new SFSize(500, 500), var1, this.kDa);
         zo var2 = this.Jh();
         var2.c(this.kFb);
         this.kFb.refresh();
      }
   }

   private void d(boolean var1) {
      this.fbb.cvs.Sj().a(var1, this.aIx);
      esj var2 = this.fbb.gN;
      var2.a(var1, fti.gSV, this.kDb);
   }

   // $VF: synthetic method
   static boolean b(kns var0) {
      return var0.Initialized;
   }

   // $VF: synthetic method
   static void c(kns var0) {
      var0.cdk();
   }

   // $VF: synthetic method
   static kca d(kns var0) {
      return var0.kFc;
   }

   // $VF: synthetic method
   static ljj cdl() {
      return bbT;
   }

   // $VF: synthetic method
   static kca a(kns var0, kca var1) {
      return var0.kFc = var1;
   }
}
