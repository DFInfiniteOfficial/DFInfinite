// [admin tools 2026-10-27, rebuild64\java_ui_patches\admin_tools1] a third action: dfAdminFly "a_Admin_Fly_Toggle" (group gSb),
// default Alt+F (F alone is a_Use; Alt+G / Alt+H already sit beside G / H the same way); pressed = DfAdminEnv.toggleFly.
// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): copied from Source/java_1048debug/fti.java (the game's
// input actions). One action added: dfVoicePtt "a_Voice_Push_To_Talk" (shown as "Voice Push To Talk" in Options > Input, group
// gSe like Toggle Camera View), default CAPS LOCK; held = talk (DfUiVoice). initialize() finds it by reflection like every
// other field, so the key options list, the saved bindings (input_persistence.xml) and the defaults all work unchanged.
// [skill extensions 2026-10-24] a second action: dfSkillExt "a_Skill_Extensions_Window" (group gSb like the other window
// toggles), default K (no game action uses K); pressed = DfUiSkillExtWindow.toggle (DfUiSkillExt.KEY).
/*
 * Decompiled with CFR 0.152.
 */
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

public class fti {
    protected static final aej aP = djs.esX;
    private static boolean Initialized;
    private static List fgA;
    public static final gq gSb;
    public static final gq gSc;
    public static final gq gSd;
    public static final gq gSe;
    public static final gq gSf;
    public static final gq gSg;
    public static final gq gSh;
    public static final cef gSi;
    public static final cef gSj;
    public static final cef gSk;
    public static final cef gSl;
    public static final cef gSm;
    public static final cef gSn;
    public static final kdn gSo;
    public static final kdn gSp;
    public static final cef gSq;
    public static final cef gSr;
    public static final cef gSs;
    public static final cef gSt;
    public static final cef[] gSu;
    public static final cef[] gSv;
    public static final cef[][] gSw;
    public static final cef gSx;
    public static final cef gSy;
    public static final cef gSz;
    public static final cef gSA;
    public static final cef gSB;
    public static final cef gSC;
    public static final cef gSD;
    public static final cef gSE;
    public static final cef gSF;
    public static final cef gSG;
    public static final cef gSH;
    public static final cef gSI;
    public static final cef gSJ;
    public static final cef gSK;
    public static final cef gSL;
    public static final cef gSM;
    public static final cef gSN;
    public static final cef gSO;
    public static final cef gSP;
    public static final cef gSQ;
    public static final cef gSR;
    public static final cef gSS;
    public static final cef gST;
    public static final List gSU;
    public static final cef gSV;
    public static final cef gSW;
    public static final cef gSX;
    public static final cef gSY;
    public static final cef gSZ;
    public static final cef gTa;
    public static final cef gTb;
    public static final cef gTc;
    public static final cef gTd;
    public static final cef gTe;
    public static final cef gTf;
    public static final cef gTg;
    public static final cef gTh;
    public static final cef gTi;
    public static final cef gTj;
    public static final cef gTk;
    public static final cef gTl;
    public static final cef gTm;
    public static final cef gTn;
    public static final cef gTo;
    public static final cef gTp;
    public static final cef gTq;
    public static final cef gTr;
    public static final cef gTs;
    public static final cef gTt;
    public static final cef gTu;
    public static final cef gTv;
    public static final cef gTw;
    public static final cef gTx;
    public static final cef gTy;
    public static final cef gTz;
    public static final cef gTA;
    public static final kdn gTB;
    public static final kdn gTC;
    public static final cef gTD;
    public static final cef gTE;
    public static final cef gTF;
    public static final cef gTG;
    public static final cef gTH;
    public static final cef gTI;
    public static final kdn gTJ;
    public static final cef gTK;
    public static final cef gTL;
    public static final cef lFO;
    public static final cef dfVoicePtt;   // voice chat
    public static final cef dfSkillExt;   // skill extensions window
    public static final cef dfAdminFly;   // [admin tools 2026-10-27] admin fly toggle (DfAdminEnv, GM / Admin only)
    public static final cef gTM;
    public static final cef gTN;
    public static final cef gTO;
    public static final cef gTP;
    public static final cef gTQ;
    public static final cef gTR;
    public static final cef gTS;
    public static final cef gTT;
    public static final cef gTU;
    public static final cef gTV;
    public static final cef gTW;
    public static final cef gTX;
    public static final cef gTY;
    public static final cef gTZ;
    public static final cef gUa;
    public static final cef gUb;
    public static final cef gUc;
    public static final cef gUd;

    public static List aWv() {
        if (!Initialized) {
            fti.initialize();
        }
        if (hip.ieg && !hip.ieh) {
            return Arrays.asList(gTe, gTf, gTg, gTh, gTi, gTj, gTk, gTl, gTr, gTs, gTt, gTu, gTy, gTB, gTC);
        }
        return fgA;
    }

    private static void initialize() {
        assert (!Initialized);
        ArrayList var0 = new ArrayList();
        var0.addAll(eoq.a(fti.class, bet.class, null, true, true, false));
        for (Object o : eoq.a(fti.class, bet[].class, null, true, true, false)) {
            var0.addAll(Arrays.asList((bet[]) o));
        }
        for (Object o : eoq.a(fti.class, bet[][].class, null, true, true, false)) {
            bet[][] var13 = (bet[][]) o;
            for (int i = 0; i < var13.length; i++) var0.addAll(Arrays.asList(var13[i]));
        }
        Collections.sort(var0);
        if (hip.acL != null && !hip.acL.canPerformCameraHack()) {
            bet[] var10 = new bet[]{gSi, gSV, gSW, gSX, gSY, gSZ, gTa, gTb, gTq, gTr, gTK, gTN, gTO, gTP, gTQ, gTR, gTS, gTZ, gUa, gUb, gUc, gUd};
            for (int i = 0; i < var10.length; i++) {
                while (var0.remove(var10[i])) {
                }
            }
        }
        fgA = Collections.unmodifiableList(var0);
        Initialized = true;
    }

    static {
        gSb = new gq();
        gSc = new gq();
        gSd = new gq();
        gSe = new gq();
        gSf = new gq();
        gSg = new gq();
        gSh = new gq();
        gSi = new cef(gSg, "Gui_Use_Toggle", "LEFT_ALT+Keyboard:G", new fsj("Description of 'Use Gui Toggle'"));
        gSj = new cef(gSg, "Gui_Hide_Toggle", "LEFT_ALT+Keyboard:H", new fsj("Description of 'Hide Gui Toggle'"));
        gSk = new cef(gSb, "Gui_GuiMode_Toggle", "Mouse:BUTTON_1", new fsj("Description of 'Gui Mode Toggle'"));
        gSl = new cef(gSb, "Gui_GuiMode_Enter", null, new fsj("Description of 'Gui Mode Enter'"));
        gSm = new cef(gSb, "Gui_ChatMode_Toggle", "Keyboard:RETURN", new fsj("Description of 'Chat Mode Toggle'"));
        gSn = new cef(gSe, "Gui_Logout", "LEFT_ALT+Keyboard:F4", new fsj("Description of 'Logout'"));
        gSo = new kdn(gSb, "Gui_Hotbar_Col_Scroll", "LEFT_SHIFT+Mouse:AXIS_Z_0", new fsj("Description of 'Browse Hotbar Rows'"));
        gSp = new kdn(gSb, "Gui_Hotbar_Row_Scroll", "Mouse:AXIS_Z_0", new fsj("Description of 'Browse Hotbar Columns'"));
        gSq = new cef(gSb, "Gui_Hotbar_Col_Prev", null, new fsj("Description of 'Previous Hotbar Column'"));
        gSr = new cef(gSb, "Gui_Hotbar_Col_Next", null, new fsj("Description of 'Next Hotbar Column'"));
        gSs = new cef(gSb, "Gui_Hotbar_Row_Prev", null, new fsj("Description of 'Previous Hotbar Row'"));
        gSt = new cef(gSb, "Gui_Hotbar_Row_Next", null, new fsj("Description of 'Next Hotbar Row'"));
        gSu = new cef[]{new cef(gSb, "Gui_Hotbar_Col_1", "LEFT_SHIFT+Keyboard:1", new fsj("Description of 'Activate Hotbar Column 1'")), new cef(gSb, "Gui_Hotbar_Col_2", "LEFT_SHIFT+Keyboard:2", new fsj("Description of 'Activate Hotbar Column 2'")), new cef(gSb, "Gui_Hotbar_Col_3", "LEFT_SHIFT+Keyboard:3", new fsj("Description of 'Activate Hotbar Column 3'")), new cef(gSb, "Gui_Hotbar_Col_4", "LEFT_SHIFT+Keyboard:4", new fsj("Description of 'Activate Hotbar Column 4'")), new cef(gSb, "Gui_Hotbar_Col_5", "LEFT_SHIFT+Keyboard:5", new fsj("Description of 'Activate Hotbar Column 5'")), new cef(gSb, "Gui_Hotbar_Col_6", "LEFT_SHIFT+Keyboard:6", new fsj("Description of 'Activate Hotbar Column 6'")), new cef(gSb, "Gui_Hotbar_Col_7", "LEFT_SHIFT+Keyboard:7", new fsj("Description of 'Activate Hotbar Column 7'")), new cef(gSb, "Gui_Hotbar_Col_8", "LEFT_SHIFT+Keyboard:8", new fsj("Description of 'Activate Hotbar Column 8'")), new cef(gSb, "Gui_Hotbar_Col_9", "LEFT_SHIFT+Keyboard:9", new fsj("Description of 'Activate Hotbar Column 9'")), new cef(gSb, "Gui_Hotbar_Col_0", "LEFT_SHIFT+Keyboard:0", new fsj("Description of 'Activate Hotbar Column 0'"))};
        gSv = new cef[]{new cef(gSb, "Gui_Hotbar_Row_1", "Keyboard:1", new fsj("Description of 'Activate Hotbar Row 1'")), new cef(gSb, "Gui_Hotbar_Row_2", "Keyboard:2", new fsj("Description of 'Activate Hotbar Row 2'")), new cef(gSb, "Gui_Hotbar_Row_3", "Keyboard:3", new fsj("Description of 'Activate Hotbar Row 3'")), new cef(gSb, "Gui_Hotbar_Row_4", "Keyboard:4", new fsj("Description of 'Activate Hotbar Row 4'")), new cef(gSb, "Gui_Hotbar_Row_5", "Keyboard:5", new fsj("Description of 'Activate Hotbar Row 5'")), new cef(gSb, "Gui_Hotbar_Row_6", "Keyboard:6", new fsj("Description of 'Activate Hotbar Row 6'")), new cef(gSb, "Gui_Hotbar_Row_7", "Keyboard:7", new fsj("Description of 'Activate Hotbar Row 7'")), new cef(gSb, "Gui_Hotbar_Row_8", "Keyboard:8", new fsj("Description of 'Activate Hotbar Row 8'")), new cef(gSb, "Gui_Hotbar_Row_9", "Keyboard:9", new fsj("Description of 'Activate Hotbar Row 9'")), new cef(gSb, "Gui_Hotbar_Row_0", "Keyboard:0", new fsj("Description of 'Activate Hotbar Row 0'"))};
        gSw = new cef[][]{{new cef(gSb, "Gui_Hotbar_Col_1_Row_1", null, new fsj("Description of 'Activate Hotbar Col 1, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_2", null, new fsj("Description of 'Activate Hotbar Col 1, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_3", null, new fsj("Description of 'Activate Hotbar Col 1, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_4", null, new fsj("Description of 'Activate Hotbar Col 1, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_5", null, new fsj("Description of 'Activate Hotbar Col 1, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_6", null, new fsj("Description of 'Activate Hotbar Col 1, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_7", null, new fsj("Description of 'Activate Hotbar Col 1, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_8", null, new fsj("Description of 'Activate Hotbar Col 1, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_9", null, new fsj("Description of 'Activate Hotbar Col 1, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_1_Row_0", null, new fsj("Description of 'Activate Hotbar Col 1, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_2_Row_1", null, new fsj("Description of 'Activate Hotbar Col 2, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_2", null, new fsj("Description of 'Activate Hotbar Col 2, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_3", null, new fsj("Description of 'Activate Hotbar Col 2, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_4", null, new fsj("Description of 'Activate Hotbar Col 2, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_5", null, new fsj("Description of 'Activate Hotbar Col 2, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_6", null, new fsj("Description of 'Activate Hotbar Col 2, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_7", null, new fsj("Description of 'Activate Hotbar Col 2, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_8", null, new fsj("Description of 'Activate Hotbar Col 2, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_9", null, new fsj("Description of 'Activate Hotbar Col 2, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_2_Row_0", null, new fsj("Description of 'Activate Hotbar Col 2, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_3_Row_1", null, new fsj("Description of 'Activate Hotbar Col 3, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_2", null, new fsj("Description of 'Activate Hotbar Col 3, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_3", null, new fsj("Description of 'Activate Hotbar Col 3, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_4", null, new fsj("Description of 'Activate Hotbar Col 3, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_5", null, new fsj("Description of 'Activate Hotbar Col 3, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_6", null, new fsj("Description of 'Activate Hotbar Col 3, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_7", null, new fsj("Description of 'Activate Hotbar Col 3, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_8", null, new fsj("Description of 'Activate Hotbar Col 3, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_9", null, new fsj("Description of 'Activate Hotbar Col 3, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_3_Row_0", null, new fsj("Description of 'Activate Hotbar Col 3, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_4_Row_1", null, new fsj("Description of 'Activate Hotbar Col 4, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_2", null, new fsj("Description of 'Activate Hotbar Col 4, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_3", null, new fsj("Description of 'Activate Hotbar Col 4, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_4", null, new fsj("Description of 'Activate Hotbar Col 4, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_5", null, new fsj("Description of 'Activate Hotbar Col 4, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_6", null, new fsj("Description of 'Activate Hotbar Col 4, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_7", null, new fsj("Description of 'Activate Hotbar Col 4, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_8", null, new fsj("Description of 'Activate Hotbar Col 4, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_9", null, new fsj("Description of 'Activate Hotbar Col 4, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_4_Row_0", null, new fsj("Description of 'Activate Hotbar Col 4, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_5_Row_1", null, new fsj("Description of 'Activate Hotbar Col 5, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_2", null, new fsj("Description of 'Activate Hotbar Col 5, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_3", null, new fsj("Description of 'Activate Hotbar Col 5, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_4", null, new fsj("Description of 'Activate Hotbar Col 5, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_5", null, new fsj("Description of 'Activate Hotbar Col 5, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_6", null, new fsj("Description of 'Activate Hotbar Col 5, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_7", null, new fsj("Description of 'Activate Hotbar Col 5, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_8", null, new fsj("Description of 'Activate Hotbar Col 5, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_9", null, new fsj("Description of 'Activate Hotbar Col 5, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_5_Row_0", null, new fsj("Description of 'Activate Hotbar Col 5, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_6_Row_1", null, new fsj("Description of 'Activate Hotbar Col 6, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_2", null, new fsj("Description of 'Activate Hotbar Col 6, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_3", null, new fsj("Description of 'Activate Hotbar Col 6, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_4", null, new fsj("Description of 'Activate Hotbar Col 6, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_5", null, new fsj("Description of 'Activate Hotbar Col 6, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_6", null, new fsj("Description of 'Activate Hotbar Col 6, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_7", null, new fsj("Description of 'Activate Hotbar Col 6, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_8", null, new fsj("Description of 'Activate Hotbar Col 6, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_9", null, new fsj("Description of 'Activate Hotbar Col 6, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_6_Row_0", null, new fsj("Description of 'Activate Hotbar Col 6, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_7_Row_1", null, new fsj("Description of 'Activate Hotbar Col 7, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_2", null, new fsj("Description of 'Activate Hotbar Col 7, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_3", null, new fsj("Description of 'Activate Hotbar Col 7, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_4", null, new fsj("Description of 'Activate Hotbar Col 7, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_5", null, new fsj("Description of 'Activate Hotbar Col 7, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_6", null, new fsj("Description of 'Activate Hotbar Col 7, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_7", null, new fsj("Description of 'Activate Hotbar Col 7, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_8", null, new fsj("Description of 'Activate Hotbar Col 7, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_9", null, new fsj("Description of 'Activate Hotbar Col 7, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_7_Row_0", null, new fsj("Description of 'Activate Hotbar Col 7, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_8_Row_1", null, new fsj("Description of 'Activate Hotbar Col 8, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_2", null, new fsj("Description of 'Activate Hotbar Col 8, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_3", null, new fsj("Description of 'Activate Hotbar Col 8, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_4", null, new fsj("Description of 'Activate Hotbar Col 8, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_5", null, new fsj("Description of 'Activate Hotbar Col 8, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_6", null, new fsj("Description of 'Activate Hotbar Col 8, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_7", null, new fsj("Description of 'Activate Hotbar Col 8, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_8", null, new fsj("Description of 'Activate Hotbar Col 8, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_9", null, new fsj("Description of 'Activate Hotbar Col 8, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_8_Row_0", null, new fsj("Description of 'Activate Hotbar Col 8, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_9_Row_1", null, new fsj("Description of 'Activate Hotbar Col 9, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_2", null, new fsj("Description of 'Activate Hotbar Col 9, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_3", null, new fsj("Description of 'Activate Hotbar Col 9, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_4", null, new fsj("Description of 'Activate Hotbar Col 9, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_5", null, new fsj("Description of 'Activate Hotbar Col 9, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_6", null, new fsj("Description of 'Activate Hotbar Col 9, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_7", null, new fsj("Description of 'Activate Hotbar Col 9, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_8", null, new fsj("Description of 'Activate Hotbar Col 9, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_9", null, new fsj("Description of 'Activate Hotbar Col 9, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_9_Row_0", null, new fsj("Description of 'Activate Hotbar Col 9, Row 0'"))}, {new cef(gSb, "Gui_Hotbar_Col_0_Row_1", null, new fsj("Description of 'Activate Hotbar Col 0, Row 1'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_2", null, new fsj("Description of 'Activate Hotbar Col 0, Row 2'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_3", null, new fsj("Description of 'Activate Hotbar Col 0, Row 3'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_4", null, new fsj("Description of 'Activate Hotbar Col 0, Row 4'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_5", null, new fsj("Description of 'Activate Hotbar Col 0, Row 5'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_6", null, new fsj("Description of 'Activate Hotbar Col 0, Row 6'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_7", null, new fsj("Description of 'Activate Hotbar Col 0, Row 7'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_8", null, new fsj("Description of 'Activate Hotbar Col 0, Row 8'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_9", null, new fsj("Description of 'Activate Hotbar Col 0, Row 9'")), new cef(gSb, "Gui_Hotbar_Col_0_Row_0", null, new fsj("Description of 'Activate Hotbar Col 0, Row 0'"))}};
        gSx = new cef(gSb, "Gui_Window_Backpack_Toggle", "Keyboard:B", new fsj("Description"));
        gSy = new cef(gSb, "Gui_Window_Boards_Toggle", null, new fsj("Description"));
        gSz = new cef(gSb, "Gui_Window_Chat_Toggle", null, new fsj("Description"));
        gSA = new cef(gSb, "Gui_Window_Clans_Toggle", null, new fsj("Description"));
        gSB = new cef(gSb, "Gui_Window_Description_Toggle", null, new fsj("Description"));
        gSC = new cef(gSb, "Gui_Window_Help_Toggle", null, new fsj("Description"));
        gSD = new cef(gSb, "Gui_Window_Hotbar_Toggle", null, new fsj("Description"));
        gSE = new cef(gSb, "Gui_Window_Journal_Toggle", null, new fsj("Description"));
        gSF = new cef(gSb, "Gui_Window_Minimap_Toggle", null, new fsj("Description"));
        gSG = new cef(gSb, "Gui_Window_Options_Toggle", null, new fsj("Description"));
        gSH = new cef(gSb, "Gui_Window_Playerstats_Toggle", null, new fsj("Description"));
        gSI = new cef(gSb, "Gui_Window_Paperdoll_Toggle", "Keyboard:P", new fsj("Description"));
        gSJ = new cef(gSb, "Gui_Window_Skills_Toggle", null, new fsj("Description"));
        gSK = new cef(gSb, "Gui_Window_Spells_Toggle", null, new fsj("Description"));
        gSL = new cef(gSb, "Gui_Window_Vitalstats_Toggle", null, new fsj("Description"));
        gSM = new cef(gSb, "Gui_Window_Compass_Toggle", null, new fsj("Description"));
        gSN = new cef(gSb, "Gui_Window_Worldmap_Toggle", "Keyboard:M", new fsj("Description"));
        gSO = new cef(gSb, "Gui_Window_ItemCounter_Toggle", "Keyboard:I", new fsj("Description"));
        gSP = new cef(gSb, "Gui_Minimap_Zoom_In", "Keyboard:EQUALS", new fsj("Description"));
        gSQ = new cef(gSb, "Gui_Minimap_Zoom_Out", "Keyboard:MINUS", new fsj("Description"));
        gSR = new cef(gSb, "Gui_Worldmap_Zoom_In", "RIGHT_SHIFT+Keyboard:EQUALS", new fsj("Description"));
        gSS = new cef(gSb, "Gui_Worldmap_Zoom_Out", "RIGHT_SHIFT+Keyboard:MINUS", new fsj("Description"));
        gST = new cef(gSb, "Gui_Hotbar_Expanded_Toggle", null, new fsj("Description"));
        gSU = Arrays.asList(gSx, gSy, gSz, gSA, gSB, gSC, gSD, gSE, gSF, gSG, gSH, gSI, gSJ, gSK, gSL, gSM, gSN, gSO, gSk, gSm, gSP, gSQ, gSR, gSS);
        gSV = new cef(gSg, "Gui_Test_1", "LEFT_SHIFT+Keyboard:F1", new fsj("Description of GUI Test action 1"));
        gSW = new cef(gSg, "Gui_Test_2", "LEFT_SHIFT+Keyboard:F2", new fsj("Description of GUI Test action 2"));
        gSX = new cef(gSg, "Gui_Test_3", "LEFT_SHIFT+Keyboard:F3", new fsj("Description of GUI Test action 3"));
        gSY = new cef(gSg, "Gui_Test_4", "LEFT_SHIFT+Keyboard:F4", new fsj("Description of GUI Test action 4"));
        gSZ = new cef(gSg, "Gui_Test_5", "LEFT_ALT+Keyboard:F1", new fsj("Description of GUI Test action 5"));
        gTa = new cef(gSg, "Gui_Test_6", "LEFT_ALT+Keyboard:F2", new fsj("Description of GUI Test action 6"));
        gTb = new cef(gSg, "Gui_Test_7", "LEFT_ALT+Keyboard:F3", new fsj("Description of GUI Test action 7"));
        gTc = new cef(gSe, "Input_Inverted_Mouse_Toggle", null, new fsj("Description of 'Inverted Mouse Toggle'"));
        gTd = new cef(gSe, "a_Screenshot", "LEFT_ALT+Keyboard:S", new fsj("Description of 'Screenshot'"));
        gTe = new cef(gSc, "a_Run_Forward", "Keyboard:W", new fsj("Description of a_Run_Forward"));
        gTf = new cef(gSc, "a_Run_Backward", "Keyboard:S", new fsj("Description of a_Run_Backward"));
        gTg = new cef(gSc, "a_Run_Left", "Keyboard:A", new fsj("Description of a_Run_Left"));
        gTh = new cef(gSc, "a_Run_Right", "Keyboard:D", new fsj("Description of a_Run_Right"));
        gTi = new cef(gSc, "a_Jump", "Keyboard:SPACE", new fsj("Description of a_Jump"));
        gTj = new cef(gSc, "a_Crouch", "Keyboard:C", new fsj("Description of a_Crouch"));
        gTk = new cef(gSc, "a_Sprint", "LEFT_SHIFT+Keyboard:LEFT_SHIFT", new fsj("Description of a_Sprint"));
        gTl = new cef(gSc, "a_Walk", "LEFT_CTRL+Keyboard:LEFT_CTRL", new fsj("Description of a_Walk"));
        gTm = new cef(gSc, "a_Rotate_Up", "Keyboard:UP", new fsj("Description of a_Rotate_Up"));
        gTn = new cef(gSc, "a_Rotate_Down", "Keyboard:DOWN", new fsj("Description of a_Rotate_Down"));
        gTo = new cef(gSc, "a_Rotate_Left", "Keyboard:LEFT", new fsj("Description of a_Rotate_Left"));
        gTp = new cef(gSc, "a_Rotate_Right", "Keyboard:RIGHT", new fsj("Description of a_Rotate_Right"));
        gTq = new cef(gSf, "a_Toggle_Camera_Relation", "Keyboard:F8", new fsj("Description of a_Toggle_Camera_Relation"));
        gTr = new cef(gSf, "a_Toggle_Move_Camera", "Keyboard:F7", new fsj("Description of a_Toggle_Move_Camera"));
        gTs = new cef(gSe, "a_Toggle_Mousesmoothing", null, new fsj("Description of a_Toggle_Mousesmoothin"));
        gTt = new cef(gSd, "a_Use", "Keyboard:F", new fsj("Description of a_Use"));
        gTu = new cef(gSd, "a_Alternative_Use", "Keyboard:G", new fsj("Description of a_Alternative_Use"));
        gTv = new cef(gSd, "a_Parry", "Keyboard:V", new fsj("Description of a_Parry"));
        gTw = new cef(gSd, "a_Trigger_Current_Item", "Mouse:BUTTON_0", new fsj("Description of a_Trigger_Current_Item"));
        gTx = new cef(gSc, "a_Toggle_AutoCrouch", "LEFT_ALT+Keyboard:C", new fsj("Description of a_Toggle_AutoCrouch"));
        gTy = new cef(gSc, "a_Toggle_AutoRun", "Keyboard:NUMLOCK", new fsj("Description of a_Toggle_AutoRun"));
        gTz = new cef(gSe, "a_Toggle_Camera_View", "Keyboard:F12", new fsj("Description of a_Toggle_Camera_View"));
        gTA = new cef(gSd, "a_Toggle_Unsheathe_Object", "Keyboard:R", new fsj("Description of a_Toggle_Unsheathe_Object"));
        gTB = new kdn(gSc, "a_Rotate_Along_X_Axis", "Mouse:AXIS_X_0", new fsj("Description of a_Rotate_Along_X_Axis"));
        gTC = new kdn(gSc, "a_Rotate_Along_Y_Axis", "Mouse:AXIS_Y_0", new fsj("Description of a_Rotate_Along_Y_Axis"));
        gTD = new cef(gSc, "a_Lean_Left", "Keyboard:Q", new fsj("Description of a_Lean_Left"));
        gTE = new cef(gSc, "a_Lean_Right", "Keyboard:E", new fsj("Description of a_Lean_Right"));
        gTF = new cef(gSd, "a_Select_Default_Skill", "LEFT_ALT+Keyboard:D", new fsj("Description of a_Select_Default_Skill"));
        gTG = new cef(gSd, "a_Select_Previous_Skill", "LEFT_ALT+Keyboard:P", new fsj("Description of a_Select_Previous_Skill"));
        gTH = new cef(gSd, "a_Select_Gank_Skill", "Keyboard:X", new fsj("Description of a_Select_Gank_Skill"));
        gTI = new cef(gSd, "a_Select_Revive_Skill", "Keyboard:Z", new fsj("Description of a_Select_Revive_Skill"));
        gTJ = new kdn(gSg, "a_Set_Camera_Speed", "Mouse:AXIS_Z_0", new fsj("Description of a_Set_Camera_Speed"));
        gTK = new cef(gSg, "a_Request_EngineData", "LEFT_ALT+Keyboard:E", new fsj("Description of 'Request Engine Data'"));
        gTL = new cef(gSd, "a_Unsheathe_Object", null, new fsj("Description of a_Unsheathe_Object"));
        lFO = new cef(gSd, "a_Rest", "Keyboard:H", new fsj("Sheathes any equiped items and starts the rest skill, thereby entering the rest state"));
        gTM = new cef(gSd, "a_Toggle_Enable_Alternative_Attack", "Keyboard:T", new fsj("Description of a_Toggle_Enable_Alternative_Attack"));
        gTN = new cef(gSg, "a_TestAction1", "LEFT_SHIFT+Keyboard:F10", new fsj("Description of a_TestAction1"));
        gTO = new cef(gSg, "a_TestAction2", "LEFT_SHIFT+Keyboard:F11", new fsj("Description of a_TestAction2"));
        gTP = new cef(gSg, "a_TestAction3", "LEFT_SHIFT+Keyboard:F12", new fsj("Description of a_TestAction3"));
        gTQ = new cef(gSg, "a_TestAction4", "LEFT_ALT+Keyboard:F12", new fsj("Description of a_TestAction4"));
        gTR = new cef(gSg, "a_Add_fixed_modifier", "LEFT_ALT+Keyboard:F9", new fsj("Description of a_Add_fixed_modifier"));
        gTS = new cef(gSg, "a_Add_random_modifier", "LEFT_ALT+Keyboard:F10", new fsj("Description of a_Add_random_modifier"));
        gTT = new cef(gSg, "a_Toggle_Third_Person_View", "Keyboard:F11", new fsj("Description of a_Toggle_Third_Person"));
        gTU = new cef(gSg, "a_Toggle_First_Person_Hands", "Keyboard:F10", new fsj("Description of .."));
        gTV = new cef(gSg, "a_Do_Camera_Front_View", "Keyboard:F6", new fsj("Description of .."));
        gTW = new cef(gSg, "a_Do_Camera_Left_View", "Keyboard:F7", new fsj("Description of .."));
        gTX = new cef(gSg, "a_Do_Camera_Back_View", "Keyboard:F8", new fsj("Description of .."));
        gTY = new cef(gSg, "a_Do_Camera_Right_View", "Keyboard:F9", new fsj("Description of .."));
        gTZ = new cef(gSg, "gl_Test1", "LEFT_CTRL+Keyboard:F1", new fsj("Description of Test1"));
        gUa = new cef(gSg, "gl_Test2", "LEFT_CTRL+Keyboard:F2", new fsj("Description of Test2"));
        gUb = new cef(gSg, "gl_Test3", "LEFT_CTRL+Keyboard:F3", new fsj("Description of Test3"));
        gUc = new cef(gSg, "gl_Test4", "LEFT_CTRL+Keyboard:F4", new fsj("Description of Test4"));
        gUd = new cef(gSg, "gl_Test5", "LEFT_CTRL+Keyboard:F5", new fsj("Description of Test5"));
        dfVoicePtt = new cef(gSe, "a_Voice_Push_To_Talk", "Keyboard:CAPITAL", new fsj("Hold to talk to the players near you (proximity voice chat)"));   // voice chat
        dfSkillExt = new cef(gSb, "a_Skill_Extensions_Window", "Keyboard:K", new fsj("Open / close the Skill Extensions window"));   // skill extensions window
        dfAdminFly = new cef(gSb, "a_Admin_Fly_Toggle", "LEFT_ALT+Keyboard:F", new fsj("Admin: fly on / off (GM and Admin characters only)"));   // admin tools
    }
}

