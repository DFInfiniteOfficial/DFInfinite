// override_ui (2026-10-22, Source/notes/ui_overhaul.md 5i): the actions whose keys the input router (gze.bmw) lets through
// to the action system while the cursor is out (GUI mode). The game's own list fti.gSU (window toggles, chat, zoom) plus
// every action bar action, so a slot key does in GUI mode what a click on the slot does: the row keys 1..0
// (Gui_Hotbar_Row_N), a slot's own key (Gui_Hotbar_Col_N_Row_M), Shift+1..0 (Gui_Hotbar_Col_N) and set / row prev / next.
// Pure lookup of fti's static actions (the simulator reads it).
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DfUiGuiModeKeys {
    private static List list;

    private DfUiGuiModeKeys() {
    }

    public static synchronized List actions() {
        if (list == null) {
            List l = new ArrayList(fti.gSU);
            for (int i = 0; i < fti.gSv.length; i++) l.add(fti.gSv[i]);
            for (int c = 0; c < fti.gSw.length; c++) for (int r = 0; r < fti.gSw[c].length; r++) l.add(fti.gSw[c][r]);
            for (int i = 0; i < fti.gSu.length; i++) l.add(fti.gSu[i]);
            l.add(fti.gSq);
            l.add(fti.gSr);
            l.add(fti.gSs);
            l.add(fti.gSt);
            l.add(fti.dfVoicePtt);   // voice_chat.md: push-to-talk works with the cursor out too
            l.add(fti.dfSkillExt);   // skill_extensions.md: the Skill Extensions window key works with the cursor out too
            list = Collections.unmodifiableList(l);
        }
        return list;
    }
}
