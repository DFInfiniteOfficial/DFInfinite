// override_ui (action bar step 2): frame callback of the action bar window while a strip message is showing
// (DfUiHotbar.statusTick: clears it after 4 s).
public final class DfUiHotbarTick
implements hcz {
    private final DfUiHotbar bar;

    public DfUiHotbarTick(DfUiHotbar bar) {
        this.bar = bar;
    }

    public final void w() {
        this.bar.statusTick();
    }
}
