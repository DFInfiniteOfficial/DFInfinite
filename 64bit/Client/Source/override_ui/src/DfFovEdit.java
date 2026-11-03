// override_ui (field of view, 2026-10-23, Source/notes/fov.md; display mode 2026-10-30): the Options > Video window's edit model. The window
// (na) normally hands its OK / Apply / Default / Cancel buttons one model, the video settings' hmy; this wraps it and
// adds the Field of View slider, so it behaves like every other video option: the slider edits a copy (and previews it
// on screen at once), Apply / OK keeps it (DfFov.set), Default puts it back to the original game, Cancel / closing
// without Apply restores the applied value.
public final class DfFovEdit implements aiw {
    private final hmy video;
    private final gru frame;
    /** the camera's aspect when the window opened: the slider's range and the original's position depend on it */
    final double aspect;
    /** the slider's value: horizontal degrees */
    final dfq edit;
    /** the row's label (set by DfUiVideoPanel) */
    dck label;
    /** display mode (2026-10-30, DfDisplayMode): the dropdown (set by DfUiVideoPanel), the applied and the picked mode */
    eyp modeBox;
    int modeApplied;
    int modePick;
    private boolean modeSelecting;
    private final hcz changed = new hcz() {
        public void w() {
            DfFovEdit.this.changed();
        }
    };

    public DfFovEdit(hmy video, gru frame) {
        this.video = video;
        this.frame = frame;
        this.aspect = DfFov.aspect();
        this.edit = new dfq(new ksx(DfFovMath.sliderMin(this.aspect), DfFovMath.sliderMax(this.aspect), 1),
                DfFovMath.toSlider(DfFov.hfov, this.aspect));
        this.edit.gO().a(true, this.changed);
        this.modeApplied = DfDisplayMode.current(this.videoEdit().bJD().getValue());
        this.modePick = this.modeApplied;
    }

    /** the video settings being edited (the window's copy) */
    itp videoEdit() {
        return (itp) this.video.bsD();
    }

    /** display mode: the dropdown's choice (Fullscreen also sets the game's own MEMBER_VIDEO_FULLSCREEN) */
    void modePicked(int pick) {
        if (this.modeSelecting || pick < 0 || pick >= DfDisplayMode.NAMES.length) return;
        this.modePick = pick;
        this.videoEdit().bJD().pi(pick == DfDisplayMode.FULLSCREEN);
        this.frame.refresh();               // enables / disables Apply
    }

    /** display mode: show a mode without treating it as a choice */
    void showMode(int pick) {
        this.modePick = pick;
        if (this.modeBox == null) return;
        this.modeSelecting = true;
        try {
            this.modeBox.aJK.qR(pick);
        } finally {
            this.modeSelecting = false;
        }
    }

    /** the setting the slider shows: 0 = original, else horizontal degrees */
    int stored() {
        return DfFovMath.fromSlider(this.edit.getValue(), this.aspect);
    }

    String labelText() {
        return DfFovMath.label(this.stored(), this.aspect);
    }

    private void changed() {
        this.frame.refresh();               // enables / disables Apply like a video setting does
        DfFov.preview(this.stored());       // live: the camera follows the slider
        if (this.label != null) this.label.D(this.labelText());
    }

    /** at the defaults (Default button greyed) */
    public boolean wT() {
        return this.video.wT() && this.stored() == 0 && this.modePick == DfDisplayMode.WINDOWED;
    }

    /** nothing to apply */
    public boolean wU() {
        return this.video.wU() && this.stored() == DfFov.hfov && this.modePick == this.modeApplied;
    }

    public boolean isValid() {
        return this.video.isValid();
    }

    /** Apply / OK */
    public void wV() {
        if (this.modePick != this.modeApplied) {   // display mode first, so fip.a finds nothing left to send
            DfDisplayMode.apply(this.modePick, this.videoEdit().bJB().getValue());
            this.modeApplied = this.modePick;
        }
        this.video.wV();
        DfFov.set(this.stored());
        DfMirrorGraphics.videoApplied(this.videoEdit());   // hdrp graphics (2026-11-01): the gamma also reaches the Unity picture
    }

    /** Default */
    public void wW() {
        this.video.wW();
        this.edit.l(DfFovMath.toSlider(0, this.aspect));
        this.showMode(DfDisplayMode.WINDOWED);
    }

    /** Cancel / revert */
    public void wX() {
        this.video.wX();
        this.edit.l(DfFovMath.toSlider(DfFov.hfov, this.aspect));
        this.showMode(this.modeApplied);
        DfFov.endPreview();
    }
}
