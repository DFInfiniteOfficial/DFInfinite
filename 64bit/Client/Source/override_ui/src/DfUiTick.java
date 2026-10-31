// override_ui (action bar step 1): the per-frame callback of a hotbar slot (lto.tick), registered on the GUI's frame
// event (JP.aun(), the same event cew uses for its restart overlay). A named class instead of an anonymous lto$N so the
// binary check of lto stays clean.
public final class DfUiTick
implements hcz {
    private final lto slot;

    public DfUiTick(lto slot) {
        this.slot = slot;
    }

    public final void w() {
        this.slot.tick();
    }
}
