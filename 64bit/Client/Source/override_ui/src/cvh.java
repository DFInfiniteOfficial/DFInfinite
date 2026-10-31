// override_ui (stage 4): lobby / character creation theme table = the jar's cvh with Segoe UI fonts, palette text colour,
// flat dfui buttons and panels; the panel textures are stretch sprites so one panel fills the full window height (Source/notes/ui_overhaul.md)
/*
 * Decompiled with CFR 0.152.
 */
import java.awt.Color;
import spenefett.util.SFColorRGBA;

public class cvh
extends agd {
    public static SFColorRGBA eaI = DfUiTheme.TEXT;
    public static dhe eaJ = DfUiTheme.font("Arial", 10, 400);
    public static dhe eaK = DfUiTheme.font("Arial", 10, 400);
    public static dhe eaL = DfUiTheme.font("Arial", 10, 800);
    public static dhe eaM = DfUiTheme.font("Arial", 8, 800);
    public static dhe eaN = DfUiTheme.font("Arial", 9, 400);
    public static dhe eaO = DfUiTheme.font("Arial", 19, 200);
    public static dhe eaP = DfUiTheme.font("Arial", 12, 800);
    public static dhe eaQ = DfUiTheme.font("Arial", 10, 800);
    public static dhe eaR = DfUiTheme.font("Arial", 12, 400);
    public static dhe eaS = DfUiTheme.font("Arial", 8, 200);
    public static eig eaT = new eig(100, 32, "gui/dfui/lobby/button_right_normal.dds", "gui/dfui/lobby/button_right_pressed.dds");
    public static eig eaU = new eig(100, 32, "gui/dfui/lobby/button_left_normal.dds", "gui/dfui/lobby/button_left_pressed.dds");
    public static eig eaV = new eig(64, 64, "gui/dfui/lobby/arrow_right_normal.dds", "gui/dfui/lobby/arrow_right_pressed.dds");
    public static eig eaW = new eig(64, 64, "gui/dfui/lobby/arrow_left_normal.dds", "gui/dfui/lobby/arrow_left_pressed.dds");
    public static eig eaX = new eig(32, 32, "gui/dfui/lobby/select_right_normal.dds", "gui/dfui/lobby/select_right_pressed.dds");
    public static eig eaY = new eig(32, 32, "gui/dfui/lobby/select_left_normal.dds", "gui/dfui/lobby/select_left_pressed.dds");
    public static lzk[] eaZ = new lzk[]{null, new lzk(128, 16, "gui/slider_shaft_color_skin_alfar.dds"), new lzk(128, 16, "gui/slider_shaft_color_skin_dwarf.dds"), new lzk(128, 16, "gui/slider_shaft_color_skin_human.dds"), new lzk(128, 16, "gui/slider_shaft_color_skin_mahirim.dds"), new lzk(128, 16, "gui/slider_shaft_color_skin_mirdain.dds"), new lzk(128, 16, "gui/slider_shaft_color_skin_ork.dds")};
    public static lzk[] eba = new lzk[]{null, new lzk(128, 16, "gui/slider_shaft_color_hair_alfar.dds"), new lzk(128, 16, "gui/slider_shaft_color_hair_dwarf.dds"), new lzk(128, 16, "gui/slider_shaft_color_hair_human.dds"), new lzk(128, 16, "gui/slider_shaft_color_hair_mahirim.dds"), new lzk(128, 16, "gui/slider_shaft_color_hair_mirdain.dds"), new lzk(128, 16, "gui/slider_shaft_color_hair_ork.dds")};
    public static lzk[] ebb = new lzk[]{null, new lzk(98, 98, "gui/character_creator/chr_cr_banner_alfar.dds"), new lzk(98, 98, "gui/character_creator/chr_cr_banner_dwarf.dds"), new lzk(98, 98, "gui/character_creator/chr_cr_banner_human.dds"), new lzk(98, 98, "gui/character_creator/chr_cr_banner_mahirim.dds"), new lzk(98, 98, "gui/character_creator/chr_cr_banner_mirdain.dds"), new lzk(98, 98, "gui/character_creator/chr_cr_banner_ork.dds")};
    public static lzk ebc = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebd = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebe = new lzk(256, 900, "gui/character_creator/chr_cr_element_gender_female.dds");
    public static lzk ebf = new lzk(256, 256, "gui/character_creator/chr_cr_element_gender_male.dds");
    public static lzk ebg = new lzk(512, 256, "gui/dfui/lobby/panel_small.dds", true, true);
    public static lzk ebh = new lzk(512, 256, "gui/dfui/lobby/panel_small.dds", true, true);
    public static lzk ebi = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebj = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebk = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebl = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebm = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebn = new lzk(512, 900, "gui/dfui/lobby/panel_tall.dds", true, true);
    public static lzk ebo = new lzk(512, 512, "gui/character_creator/chr_cr_start_map_background.dds");
}

