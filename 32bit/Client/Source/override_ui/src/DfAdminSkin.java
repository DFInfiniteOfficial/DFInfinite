import spenefett.gui.framework.components.SFComponentBorder$Section$STYLE$BehaviorEnum;
import spenefett.gui.framework.components.SFComponentBorder$SelectorOfSection;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.gui.framework.components.SFComponentViewport$TypeOfBackgroundEnum;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFDimension;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

/**
 * The /admin window's own skin, assembled from the generated textures (DfAdminSkinData, art under
 * data/dev/dfdata/texture/dds/gui/dfadmin/) into the toolkit's style objects. Nothing of the game's skin (kns/agd)
 * is drawn; only its sound names (lex) and the control-colour class are reused.
 *
 *  window   fkr(img(lnm(iri)))  9-slice frame whose top sections are the 48 px title bar (drag = move)
 *  panels   tu / bsp            "flat" white sprite tinted with a palette colour
 *  buttons  duq(koc(...))       3x3 eig grid per style, hover = tint, pressed = second texture, disabled = tint
 *  check    kik                 20x20 off/on
 *  edit     alj(dnc, fnr)       rounded 1 px border, dark input, accent caret/selection
 *  viewport dnc                 rounded border + own scrollbars (djo)
 *  text     ilv / hbq           Segoe UI (falls back to the system default if missing), 14 body, 20 headings
 */
public final class DfAdminSkin {
    public static final String FONT = "Segoe UI";

    /**
     * Text size knob (2026-10-23, owner screenshots images/42 + 43): the toolkit's dhe size is in POINTS - SFUI asks GDI
     * for a 96 dpi font, so dhe(14) draws 18.7 px text - while every layout of the New UI windows was designed (and
     * checked) in PIXELS. That 4/3 is why "? How it works", "Spells", "Expand all", "Reset defaults" were cut in game.
     * font(px) converts a designed pixel size to points; TEXT_PCT scales the whole New UI text (100 = as designed;
     * larger values need wider layouts - run Source/tools/newui_fit_check.py after changing it).
     */
    public static final int TEXT_PCT = 100;

    /** the designed size in pixels -> the point size dhe wants (rounded half up: 14 px -> 11 pt = 14.7 px) */
    public static int pt(int px) {
        return Math.max(6, (int)Math.floor(px * 0.75 * TEXT_PCT / 100.0 + 0.5));
    }

    /** the window font at a designed pixel size (every New UI text and every measurement goes through here) */
    public static dhe font(int px, int weight) {
        return new dhe(FONT, pt(px), weight, false);
    }

    // palette as toolkit colours
    public final SFColorRGBA windowBg = c(DfAdminSkinData.WINDOW_BG);
    public final SFColorRGBA barBg = c(DfAdminSkinData.BAR_BG);
    public final SFColorRGBA railBg = c(DfAdminSkinData.RAIL_BG);
    public final SFColorRGBA cardBg = c(DfAdminSkinData.CARD_BG);
    public final SFColorRGBA inputBg = c(DfAdminSkinData.INPUT_BG);
    public final SFColorRGBA accent = c(DfAdminSkinData.ACCENT);
    public final SFColorRGBA text = c(DfAdminSkinData.TEXT);
    public final SFColorRGBA textDim = c(DfAdminSkinData.TEXT_DIM);
    public final SFColorRGBA textMuted = c(DfAdminSkinData.TEXT_MUTED);
    public final SFColorRGBA danger = c(DfAdminSkinData.DANGER);
    public final SFColorRGBA warn = c(DfAdminSkinData.WARN);
    public final SFColorRGBA ok = c(DfAdminSkinData.OK);

    // text styles
    public final evp body = text(14, 400, text, false);
    public final evp bodyBold = text(14, 700, text, false);
    public final evp bodyDim = text(13, 400, textDim, false);
    public final evp small = text(12, 400, textDim, false);
    public final evp smallWrap = textWrap(12, 400, textDim);
    public final evp heading = text(20, 700, text, false);
    public final evp subheading = text(16, 700, text, false);
    public final evp title = text(18, 700, text, false);
    public final evp label = text(13, 600, textDim, false);
    public final evp accentText = text(14, 700, accent, false);
    public final evp errText = text(13, 600, danger, false);
    public final evp warnText = text(13, 600, warn, false);
    public final evp okText = text(13, 600, ok, false);
    public final evp logText = text(13, 400, text, false);
    public final evp buttonText = new ilv(font(14, 700), text, SFComponentText$ALIGNMENT_X.CENTER, SFComponentText$ALIGNMENT_Y.MIDDLE);
    public final evp navText = new ilv(font(15, 600), textDim, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
    public final evp navActiveText = new ilv(font(15, 700), text, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
    public final evp editText = new ilv(font(14, 400), text, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP);

    // control colours: normal tint, hover tint (slightly brighter towards the accent), disabled tint
    public final aes controlColours;
    public final bjl control;
    public final bsp flatWindow;
    public final bsp flatBar;
    public final bsp flatRail;
    public final bsp flatCard;
    public final bsp flatInput;
    public final bsp flatTransparent;
    public final tu panelWindow;
    public final tu panelCard;
    public final tu panelTransparent;
    public final fkr windowFrame;
    public final duq btnPrimaryCard;
    public final duq btnPrimaryWin;
    public final duq btnSecondaryCard;
    public final duq btnSecondaryWin;
    public final duq btnSecondaryBar;
    public final duq btnNav;
    public final duq btnNavActive;
    public final duq btnDangerCard;
    public final duq btnPickCard;      // small "..." button
    public final kik checkBox;
    public final eig iconClose;
    public final eig iconUp;
    public final eig iconDown;
    public final eig iconSearch;
    public final iri cardBorder;
    public final iri cardHiBorder;
    public final iri viewportBorder;
    public final dnc viewport;
    public final alj editCard;
    public final alj editBar;
    public final alj editWin;

    public DfAdminSkin(kns skin) {
        // tints: hover = brighter/cooler, disabled = darker and translucent. (The toolkit multiplies by the tint, so
        // hover cannot exceed the texture's own brightness; the textures are drawn slightly dark to leave room.)
        controlColours = new aes(new SFColorRGBA(0.55f, 0.58f, 0.62f, 0.7f), new SFColorRGBA(1.0f, 1.0f, 1.0f, 1.0f), skin.kCZ.ari);
        control = new bjl(controlColours, new SFColorRGBA(0.92f, 0.95f, 1.0f, 1.0f), skin.kCZ.arh, skin.kCZ.arj, skin.kCZ.ark, skin.kCZ.arl);
        lzk flat = stretch("flat");
        flatWindow = new bsp(flat, windowBg);
        flatBar = new bsp(flat, barBg);
        flatRail = new bsp(flat, railBg);
        flatCard = new bsp(flat, cardBg);
        flatInput = new bsp(flat, inputBg);
        flatTransparent = ggb.hjy;
        panelWindow = new tu(flatWindow, new SFPoint(0, 0), new SFPoint(0, 0), new SFSize(0, 0));
        panelCard = new tu(flatCard, new SFPoint(0, 0), new SFPoint(0, 0), new SFSize(0, 0));
        panelTransparent = new tu(flatTransparent, new SFPoint(0, 0), new SFPoint(0, 0), new SFSize(0, 0));

        windowFrame = new fkr(new img(new lnm(frame("win_", SFComponentBorder$Section$STYLE$BehaviorEnum.Move))), new SFPoint(0, 0), null, 0);

        btnPrimaryCard = button("primary_card", buttonText, 14, 4, 14, 4);
        btnPrimaryWin = button("primary_win", buttonText, 14, 4, 14, 4);
        btnSecondaryCard = button("secondary_card", buttonText, 12, 4, 12, 4);
        btnSecondaryWin = button("secondary_win", buttonText, 12, 4, 12, 4);
        btnSecondaryBar = button("secondary_bar", buttonText, 12, 4, 12, 4);
        btnNav = button("nav_rail", navText, 16, 4, 8, 4);
        btnNavActive = button("navactive_rail", navActiveText, 16, 4, 8, 4);
        btnDangerCard = button("danger_card", buttonText, 12, 4, 12, 4);
        btnPickCard = button("secondary_card", buttonText, 4, 2, 4, 2);
        checkBox = new kik(control, two("chk_off"), two("chk_on"));
        iconClose = two("icon_close");
        iconUp = two("icon_up");
        iconDown = two("icon_down");
        iconSearch = two("icon_search");
        cardBorder = border("card_", SFComponentBorder$Section$STYLE$BehaviorEnum.None);
        cardHiBorder = border("cardhi_", SFComponentBorder$Section$STYLE$BehaviorEnum.None);
        viewportBorder = border("vp_", SFComponentBorder$Section$STYLE$BehaviorEnum.None);

        // scrollbars (same constructor shapes as kns.kEj/kEk and the private kns.a(bjl, dim, eig, eig, eig))
        djo hbar = new djo(SFDimension.HORIZONTAL, controlColours, control, two("sb_arrow_left"), two("sb_arrow_right"),
                two("sb_hshaft"), two("sb_hshaft"), thumb(SFDimension.HORIZONTAL, two("sb_hthumb_left"), two("sb_hthumb_mid"), two("sb_hthumb_right")));
        djo vbar = new djo(SFDimension.VERTICAL, controlColours, control, two("sb_arrow_up"), two("sb_arrow_down"),
                two("sb_vshaft"), two("sb_vshaft"), thumb(SFDimension.VERTICAL, two("sb_vthumb_top"), two("sb_vthumb_mid"), two("sb_vthumb_bottom")));
        ffd vpBackground = new ffd(SFComponentViewport$TypeOfBackgroundEnum.None, flatWindow, sprite("sb_corner"), new djo[]{hbar, vbar});
        viewport = new dnc(new gcs(controlColours, viewportBorder), vpBackground);

        ffd editBackground = new ffd(SFComponentViewport$TypeOfBackgroundEnum.None, flatInput, sprite("sb_corner"), new djo[]{hbar, vbar});
        // 2026-10-23 (owner screenshot images/49: "_100" with a dark strip in every field): the editor component sizes
        // itself to its text and painted its own dark fill over the box, with a 6 px caret; now exactly the game's own
        // edit boxes (kns.kEf): transparent editor, the skin's caret / selection / focus overlay, 2 px caret and padding.
        fnr editor = new fnr(ggb.hjy, editText, skin.kCZ.ask, skin.kCZ.aun, 2, 2, skin.kCZ.aqm, skin.kCZ.asn);
        editCard = new alj(new dnc(new gcs(controlColours, border("edit_card_", SFComponentBorder$Section$STYLE$BehaviorEnum.None)), editBackground), editor);
        editBar = new alj(new dnc(new gcs(controlColours, border("edit_bar_", SFComponentBorder$Section$STYLE$BehaviorEnum.None)), editBackground), editor);
        editWin = new alj(new dnc(new gcs(controlColours, border("edit_win_", SFComponentBorder$Section$STYLE$BehaviorEnum.None)), editBackground), editor);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    static SFColorRGBA c(float[] rgba) {
        return new SFColorRGBA(rgba[0], rgba[1], rgba[2], rgba[3]);
    }

    static evp text(int size, int weight, SFColorRGBA colour, boolean center) {
        return new ilv(font(size, weight), colour, center ? SFComponentText$ALIGNMENT_X.CENTER : SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.MIDDLE);
    }

    static evp textWrap(int size, int weight, SFColorRGBA colour) {
        return new hbq(font(size, weight), colour, SFComponentText$ALIGNMENT_X.LEFT, SFComponentText$ALIGNMENT_Y.TOP, true);
    }

    /** a sprite covering the whole texture, drawn at its own size (tiles if the component is larger). */
    static lzk sprite(String name) {
        return new lzk(DfAdminSkinData.width(name), DfAdminSkinData.height(name), DfAdminSkinData.file(name));
    }

    /** a sprite that stretches to the component's size. */
    static lzk stretch(String name) {
        return new lzk(DfAdminSkinData.width(name), DfAdminSkinData.height(name), DfAdminSkinData.file(name), true, true);
    }

    /** normal + pressed pair "<name>_normal" / "<name>_pressed". */
    static eig two(String name) {
        return new eig(DfAdminSkinData.width(name + "_normal"), DfAdminSkinData.height(name + "_normal"),
                DfAdminSkinData.file(name + "_normal"), DfAdminSkinData.file(name + "_pressed"));
    }

    /** 9-slice border from "<prefix>tl", "<prefix>t", ... (no middle; the component paints its own background). */
    static iri border(String prefix, SFComponentBorder$Section$STYLE$BehaviorEnum behaviour) {
        return frame(prefix, behaviour);
    }

    static iri frame(String prefix, SFComponentBorder$Section$STYLE$BehaviorEnum behaviour) {
        return new iri(0, 0, 0, 0, 0, 0, 0, 0, new jjs[]{
            section(SFComponentBorder$SelectorOfSection.CORNER_TOP_LEFT, prefix + "tl", behaviour),
            section(SFComponentBorder$SelectorOfSection.EDGE_TOP, prefix + "t", behaviour),
            section(SFComponentBorder$SelectorOfSection.CORNER_TOP_RIGHT, prefix + "tr", behaviour),
            section(SFComponentBorder$SelectorOfSection.EDGE_RIGHT, prefix + "r", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
            section(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_RIGHT, prefix + "br", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
            section(SFComponentBorder$SelectorOfSection.EDGE_BOTTOM, prefix + "b", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
            section(SFComponentBorder$SelectorOfSection.CORNER_BOTTOM_LEFT, prefix + "bl", SFComponentBorder$Section$STYLE$BehaviorEnum.None),
            section(SFComponentBorder$SelectorOfSection.EDGE_LEFT, prefix + "l", SFComponentBorder$Section$STYLE$BehaviorEnum.None)
        });
    }

    static jjs section(SFComponentBorder$SelectorOfSection sel, String name, SFComponentBorder$Section$STYLE$BehaviorEnum behaviour) {
        return new jjs(sel, sprite(name), null, behaviour);
    }

    /** 3x3 button skin "btn_<style>_<state>_<piece>" with 8 px corners and a stretching middle. */
    duq button(String style, evp textStyle, int padL, int padT, int padR, int padB) {
        String p = "btn_" + style + "_";
        int cw = DfAdminSkinData.width(p + "normal_tl");
        int ch = DfAdminSkinData.height(p + "normal_tl");
        int mw = DfAdminSkinData.width(p + "normal_m");
        int mh = DfAdminSkinData.height(p + "normal_m");
        fvv[] grid = {new fvv(new int[]{cw, mw, cw}), new fvv(new int[]{ch, mh, ch})};
        eig[][] cells = {
            {piece(style, "tl"), piece(style, "t"), piece(style, "tr")},
            {piece(style, "l"), piece(style, "m"), piece(style, "r")},
            {piece(style, "bl"), piece(style, "b"), piece(style, "br")}
        };
        koc skin = new koc(control, grid, cells, new SFPoint(1, 1));
        return new duq(skin, textStyle, padL, padT, padR, padB, new SFSize(0, 1));
    }

    /** button piece "btn_<style>_normal_<piece>" / "btn_<style>_pressed_<piece>". */
    static eig piece(String style, String piece) {
        String n = "btn_" + style + "_normal_" + piece;
        return new eig(DfAdminSkinData.width(n), DfAdminSkinData.height(n), DfAdminSkinData.file(n), DfAdminSkinData.file("btn_" + style + "_pressed_" + piece));
    }

    koc thumb(SFDimension dim, eig a, eig b, eig cc) {
        if (dim == SFDimension.HORIZONTAL) {
            return new koc(control, new fvv[]{new fvv(new int[]{a.ang.W, b.ang.W, cc.ang.W}), new fvv(a.ang.H)}, new eig[][]{{a, b, cc}}, new SFPoint(1, 0));
        }
        return new koc(control, new fvv[]{new fvv(a.ang.W), new fvv(new int[]{a.ang.H, b.ang.H, cc.ang.H})}, new eig[][]{{a}, {b}, {cc}}, new SFPoint(0, 1));
    }
}
