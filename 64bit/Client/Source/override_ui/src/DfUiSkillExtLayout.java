// override_ui (skill extensions window 2026-10-24): where everything of DfUiSkillExtWindow goes - pure arithmetic over the model
// (DfUiSkillExt), so the simulator (Source/tools/ui_sim) checks every tab at several screen sizes without the game GUI.
// Client area: header (status line + tabs), body (the tab's rows), footer (notice line, Undo, Apply; spell pages).
import java.util.ArrayList;
import java.util.List;

public final class DfUiSkillExtLayout {
    private DfUiSkillExtLayout() {
    }

    public static final int W = 760, PAD = 16, HEAD = 80, FOOT = 58, GROUP_H = 28, NONE_H = 30, OPT_H = 46, OPT_H_COMPACT = 30,
            LOCK_H = 18, SPELL_H = 34, LEGEND_H = 44, LABEL_W = 170, NONE_W = 64, CHIP_W = 112, CHIP_GAP = 4, TAB_W = 150, TAB_H = 30;
    public static final String[] TABS = {"melee", "archery", "thrown", "spell"};
    public static final String[] TAB_LABELS = {"Melee", "Archery", "Thrown", "Spells"};

    /** client area height for a screen height (the window never covers the whole screen) */
    public static int clientH(int screenH) {
        return Math.max(400, Math.min(600, screenH - 110));
    }

    public static int clientW() {
        return W - 2 * DfAdminSkinData.WINDOW_EDGE;
    }

    public static int bodyTop() {
        return HEAD;
    }

    public static int bodyBottom(int clientH) {
        return clientH - FOOT;
    }

    /** one placed row */
    public static final class Row {
        public static final int GROUP = 0, NONE = 1, OPT = 2, SPELL = 3;
        public int type, y, h, group, ord = -1;
        public DfUiSkillExt.Skill skill;
        public boolean lock;
    }

    static int weaponHeight(List skills, boolean compact) {
        int h = 0;
        for (int i = 0; i < skills.size(); i++) {
            DfUiSkillExt.Skill s = (DfUiSkillExt.Skill) skills.get(i);
            int[] g = s.groups();
            for (int k = 0; k < g.length; k++) {
                h += GROUP_H + NONE_H;
                List o = s.opts(g[k]);
                for (int j = 0; j < o.size(); j++) h += (compact ? OPT_H_COMPACT : OPT_H) + (((DfUiSkillExt.Opt) o.get(j)).lock ? LOCK_H : 0);
            }
        }
        return h;
    }

    /** compact = one line per option (the description becomes the hover hint) when the full rows do not fit */
    public static boolean compact(List skills, int clientH) {
        return weaponHeight(skills, false) > bodyBottom(clientH) - bodyTop();
    }

    /** rows of a weapon tab (melee / archery / thrown): per group a heading, "None", the options */
    public static List weaponRows(List skills, int clientH) {
        boolean c = compact(skills, clientH);
        List rows = new ArrayList();
        int y = bodyTop();
        for (int i = 0; i < skills.size(); i++) {
            DfUiSkillExt.Skill s = (DfUiSkillExt.Skill) skills.get(i);
            int[] g = s.groups();
            for (int k = 0; k < g.length; k++) {
                rows.add(row(Row.GROUP, y, GROUP_H, s, g[k], -1, false));
                y += GROUP_H;
                rows.add(row(Row.NONE, y, NONE_H, s, g[k], -1, false));
                y += NONE_H;
                List o = s.opts(g[k]);
                for (int j = 0; j < o.size(); j++) {
                    DfUiSkillExt.Opt op = (DfUiSkillExt.Opt) o.get(j);
                    int h = (c ? OPT_H_COMPACT : OPT_H) + (op.lock ? LOCK_H : 0);
                    rows.add(row(Row.OPT, y, h, s, g[k], op.ord, op.lock));
                    y += h;
                }
            }
        }
        return rows;
    }

    public static int spellsPerPage(int clientH) {
        return Math.max(1, (bodyBottom(clientH) - bodyTop() - LEGEND_H) / SPELL_H);
    }

    public static int pages(int spells, int clientH) {
        return Math.max(1, (spells + spellsPerPage(clientH) - 1) / spellsPerPage(clientH));
    }

    /** rows of the spells tab, one page */
    public static List spellRows(List spells, int page, int clientH) {
        List rows = new ArrayList();
        int per = spellsPerPage(clientH);
        int y = bodyTop() + LEGEND_H;
        for (int i = page * per; i < spells.size() && i < (page + 1) * per; i++) {
            DfUiSkillExt.Skill s = (DfUiSkillExt.Skill) spells.get(i);
            rows.add(row(Row.SPELL, y, SPELL_H, s, s.groups().length > 0 ? s.groups()[0] : 1, -1, false));
            y += SPELL_H;
        }
        return rows;
    }

    /** x of a spell row's chip: 0 = None, 1.. = the options in order */
    public static int chipX(int i) {
        return i == 0 ? PAD + LABEL_W + 6 : PAD + LABEL_W + 6 + NONE_W + CHIP_GAP + (i - 1) * (CHIP_W + CHIP_GAP);
    }

    public static int chipW(int i) {
        return i == 0 ? NONE_W : CHIP_W;
    }

    /** the short chip label of a spell option */
    public static String chip(int ord) {
        switch (ord) {
            case 0: return "Jump";
            case 1: return "Damage";
            case 2: return "Velocity";
            case 3: return "Distance";
            default: return DfUiSkillExt.name(ord);
        }
    }

    /** tabs the player has (their index into TABS) */
    public static int[] tabs() {
        List l = new ArrayList();
        for (int i = 0; i < TABS.length; i++) if (!DfUiSkillExt.of(TABS[i]).isEmpty()) l.add(Integer.valueOf(i));
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = ((Integer) l.get(i)).intValue();
        return r;
    }

    static Row row(int type, int y, int h, DfUiSkillExt.Skill s, int group, int ord, boolean lock) {
        Row r = new Row();
        r.type = type;
        r.y = y;
        r.h = h;
        r.skill = s;
        r.group = group;
        r.ord = ord;
        r.lock = lock;
        return r;
    }
}
