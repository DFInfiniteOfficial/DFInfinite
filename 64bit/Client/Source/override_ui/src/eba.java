// override_ui (crafting window 2026-10-31, Research/Notes/CRAFTING_UI_DESIGN.md): the game's CRAFTING window (opened by kdk when a
// crafting session starts at a workstation, closed when it ends). The original content (the aut panel) is replaced by the new
// crafting window built by DfUiCraftWindow; the window id, its name and its opening / closing by the game stay the same.
public class eba
extends eqn {
    private final hcz cQu = new hcz() {   // the original close callback field (kept for binary compatibility): ends the session
        public void w() {
            DfUiCraftWindow.close();
        }
    };

    public eba(bcs bcs2) {
        super(bcs2, null, "CRAFTING", 372, null);
    }

    @Override
    protected egc jT() {
        return DfUiCraftWindow.build(this);
    }
}
