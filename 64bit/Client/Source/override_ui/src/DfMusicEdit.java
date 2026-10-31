// override_ui (music switch, 2026-10-31, DfMusic): the Options > Audio window's edit model. The window (kym) normally hands
// its OK / Apply / Default / Cancel buttons the audio settings' hmy; this wraps it and adds the "Music Enabled" checkbox,
// the way DfAimEdit adds the third-person switches to Options > Input:
//   * dragging "Music Volume" or ticking "Music Enabled" is heard at once (DfMusic.preview), before Apply
//   * Apply / OK: the game's own apply (hmy -> ctg -> ibg -> ias -> fvx.gVR), the volume also straight into fvx.gVR,
//     the switch into DfMusic.enabled, and gui_manager_persistence.xml written now
//   * Default: the game's defaults (music volume 20) and music on
//   * Cancel / closing the window without Apply: the saved values are heard again
public final class DfMusicEdit implements aiw {
    /** the open Options > Audio window's model (GUI thread only), so /music updates its checkbox */
    static DfMusicEdit open;

    private final hmy audio;
    private final gru frame;
    private final ghc copy;
    final dvq musicEdit = new dvq(DfMusic.enabled);
    private boolean listening;
    private final hcz changed = new hcz() {
        public void w() {
            DfMusicEdit.this.changed();
        }
    };
    private final hcz closed = new hcz() {
        public void w() {
            DfMusicEdit.this.close();
        }
    };

    public DfMusicEdit(hmy audio, gru frame) {
        this.audio = audio;
        this.frame = frame;
        this.copy = (ghc)audio.bsD();
        this.copy.bed().gO().a(true, this.changed);
        this.musicEdit.gO().a(true, this.changed);
        frame.aFO().a(true, this.closed);
        this.listening = true;
        open = this;
    }

    private void changed() {
        if (!this.listening) return;
        this.frame.refresh();   // enables / disables Apply like the game's own audio settings do
        DfMusic.preview(this.copy.bed().getValue(), this.musicEdit.getValue() ? 1 : 0);
    }

    /** the window is torn down: nothing previewed stays */
    private void close() {
        if (!this.listening) return;
        this.listening = false;
        this.copy.bed().gO().a(false, this.changed);
        this.musicEdit.gO().a(false, this.changed);
        this.frame.aFO().a(false, this.closed);
        if (open == this) open = null;
        DfMusic.endPreview();
    }

    /** /music on|off while the window is open */
    static void liveChanged() {
        DfMusicEdit e = open;
        if (e == null) return;
        try {
            e.musicEdit.pi(DfMusic.enabled);
        } catch (Throwable t) {
            dkh.c(4, "DfMusicEdit", "checkbox: " + t);
        }
    }

    /** at the defaults (Default button greyed) */
    public boolean wT() {
        return this.audio.wT() && this.musicEdit.getValue() == DfMusic.DEF_ENABLED;
    }

    /** nothing to apply */
    public boolean wU() {
        return this.audio.wU() && this.musicEdit.getValue() == DfMusic.enabled;
    }

    public boolean isValid() {
        return this.audio.isValid();
    }

    /** Apply / OK */
    public void wV() {
        int volume = this.copy.bed().getValue();
        this.audio.wV();
        DfMusic.volumeApplied(volume);
        DfMusic.enabled = this.musicEdit.getValue();
        DfMusic.save();
        this.changed();
    }

    /** Default */
    public void wW() {
        this.audio.wW();
        this.musicEdit.pi(DfMusic.DEF_ENABLED);
    }

    /** Cancel / revert */
    public void wX() {
        this.audio.wX();
        this.musicEdit.pi(DfMusic.enabled);
        DfMusic.endPreview();
    }
}
