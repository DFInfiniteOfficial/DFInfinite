// override_ui (action bar step 2): listener on the GUI binding table (bcs.bAv change event) that refreshes a bar's key
// badges; a named class so hlw keeps no anonymous inner classes (clean binary check).
public final class DfUiRefresh
implements hcz {
    private final hlw grid;

    public DfUiRefresh(hlw grid) {
        this.grid = grid;
    }

    public final void w() {
        this.grid.bindingsChanged();
    }
}
