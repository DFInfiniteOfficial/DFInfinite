// override_ui (2026-10-23, the owner: "when cycling through the action bar it should show the spell that is currently about
// to be cast ... When I press the button for the next spell and click, the previous spell is what is cast"; notes:
// Source/notes/actionbar_pairs_parry.md section 7).
//
// Cause: a CYCLE slot moved on to its next entry the moment its key READIED a spell (lxf.cv -> fic.dfAfterUse). With the
// Normal cast type (key readies, left mouse casts) and Quick / Release (cast on key up) the cast comes later, so the slot
// already showed spell B while spell A was readied and the click cast A - display and cast were off by one.
//
// Fix: for skills / spells of a cycle slot (cast types Normal, Quick, Release) the slot stays on the entry it readied
// until that entry is really CAST - seen as its restart window (gft.bdF / bdG, the cooldown the bar's sweep shows)
// changing. Then it moves on, and with Normal, if the cast spell is still the readied one, the next entry is readied
// at once, so the left mouse button always casts exactly the spell the slot shows. Pressing the slot key again while its
// shown spell is readied but not cast skips to the next entry and readies that one (cycling by key). Auto (casts on the
// press itself) and items (used on the press: potions, weapons, weapon pairs) keep moving on at the press - for them
// the press IS the use, so the shown entry is again the next one used.
// The core below takes plain values (pure, checked headless by Source/tools/ui_sim/PairParryCheck.java section 6); lxf
// feeds it the game's objects.
public final class DfUiSlotCycle {
    public static final int NONE = 0, DROPPED = 1, CAST = 2, CAST_READY_NEXT = 3;

    private static int col = -1, row = -1, idx = -1;
    private static Object skill;
    private static double st0, en0;
    private static boolean readyNext;

    private DfUiSlotCycle() {
    }

    /** the slot (col = set, row = slot) readied entry idx = skill s, whose restart window is (st, en) now */
    public static synchronized void arm(int c, int r, int i, Object s, double st, double en, boolean readyNextAfterCast) {
        col = c;
        row = r;
        idx = i;
        skill = s;
        st0 = st;
        en0 = en;
        readyNext = readyNextAfterCast;
    }

    /** a press of this slot while its shown entry is readied and not cast yet: skip to the next entry */
    public static synchronized boolean rePressSkips(int c, int r, int i, Object s, Object readiedNow) {
        return skill != null && c == col && r == row && i == idx && s == skill && readiedNow == s;
    }

    public static synchronized boolean armedOn(int c, int r) {
        return skill != null && c == col && r == row;
    }

    /**
     * every frame: the slot's current entry (index + instance), the armed skill's restart window now, the readied skill.
     * DROPPED = the slot changed under us (another entry picked, list edited, cleared); CAST = cast seen, move on;
     * CAST_READY_NEXT = cast seen while still readied (Normal): move on and ready the next entry.
     */
    public static synchronized int check(int curIdx, Object curSkill, double st, double en, Object readied) {
        if (skill == null) return NONE;
        if (curIdx != idx || curSkill != skill) {
            clear();
            return DROPPED;
        }
        if (en > en0 || st > st0) {                       // a new (later) restart window = it was cast
            boolean next = readyNext && readied == skill;
            clear();
            return next ? CAST_READY_NEXT : CAST;
        }
        return NONE;
    }

    public static synchronized void clear() {
        col = row = idx = -1;
        skill = null;
        readyNext = false;
    }

    public static synchronized int armedCol() { return col; }

    public static synchronized int armedRow() { return row; }
}
