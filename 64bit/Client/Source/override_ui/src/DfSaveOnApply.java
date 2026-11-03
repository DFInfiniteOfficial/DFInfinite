// override_ui (options audit, 2026-11-01): an Options window's edit model (aiw) that also asks for a settings save
// when the player presses Apply / OK. Wraps the window's own model unchanged (every call is passed through); after the
// game's own apply (wV) it calls DfPrefsSave.request(), so the changed store (gui_persistence.xml for GUI / Chat
// options, input_persistence.xml / gui_persistence.xml for Input options) is written within ~1.5 s instead of at the
// next periodic check (up to 60 s) or the exit save - a crash right after changing an option no longer loses it.
// Used by bwx (Options > GUI) and em.cZ (Options > Chat).
public final class DfSaveOnApply implements aiw {
    private final aiw inner;

    public DfSaveOnApply(aiw inner) {
        this.inner = inner;
    }

    public boolean wT() {
        return this.inner.wT();
    }

    public boolean wU() {
        return this.inner.wU();
    }

    public boolean isValid() {
        return this.inner.isValid();
    }

    /** Apply / OK: the game's apply, then a save soon */
    public void wV() {
        this.inner.wV();
        DfPrefsSave.request();
    }

    public void wW() {
        this.inner.wW();
    }

    public void wX() {
        this.inner.wX();
    }
}
