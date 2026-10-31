// override_ui (action bar step 6): the row key 1..0 (Gui_Hotbar_Row_N). Same press behaviour as the jar's fij (select
// the row, fire the active set's slot), plus key release, which the cast types Quick and Release need. Registered by our
// lxf instead of fij (the fij objects are still built, unused, so lxf keeps the jar's members).
public final class DfUiRowKey
implements fak {
    private final lxf model;
    private final int row;
    /** [audit3 L2-02] the set (column) active when the key went down: crP() may switch the set during the press
     *  ("switch set after use"), and every release consumer (pair hold, parry slot, cast types) keys on the pressed column */
    private int pressedCol = -1;

    public DfUiRowKey(lxf model, int row) {
        this.model = model;
        this.row = row;
    }

    public final void a(cef action, boolean pressed) {
        if (pressed) {
            this.model.lAC.l(this.row);
            this.pressedCol = this.model.lAA.getValue();
            this.model.crP();
        } else {
            int col = this.pressedCol >= 0 ? this.pressedCol : this.model.lAA.getValue();
            this.pressedCol = -1;
            this.model.dfReleased(col, this.row);
        }
    }
}
