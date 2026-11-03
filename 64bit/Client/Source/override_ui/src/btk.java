// override_ui (enchanting window 2026-11-01, Research/Notes/ENCHANTING_SYSTEM.md): the game's ENCHANTING window (opened by the game
// when an enchanting session starts at an enchanting station, closed when it ends). The original content (the jap panel) is
// replaced by the new enchanting window built by DfUiEnchantWindow; the window id, its name, its opening / closing by the game and
// the session close when the window is disposed (Wb, as the original) stay the same.
public class btk
extends eqn {
    private final hcz cQc = new hcz() {   // the original close callback field (kept for binary compatibility): ends the session
        public void w() {
            DfUiEnchantWindow.close();
        }
    };

    public btk(bcs bcs2) {
        super(bcs2, null, "ENCHANTING", 372, null);
    }

    @Override
    protected egc jT() {
        return DfUiEnchantWindow.build(this);
    }

    @Override
    protected void ah() {
        if (this.aGQ()) {
            this.Wb();
        }
        super.ah();
    }

    private void Wb() {
        this.Ud.cN().aHK.SS();
    }

    static /* synthetic */ void a(btk btk2) {
        btk2.Wb();
    }
}
