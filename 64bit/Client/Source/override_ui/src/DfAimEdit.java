// override_ui (third-person aim, 2026-10-22/23, Source/notes/third_person_aim.md): the Options > Input window's edit
// model. The window (juy) normally hands its OK / Apply / Default / Cancel buttons one model, the mouse settings'
// hmy; this wraps it and adds the third-person switches, so they behave like every other option there: the controls
// edit a copy, Apply / OK writes DfAim (and switches the camera at once if a bow or spell is out), Default puts the
// defaults back (both off, right shoulder, medium offset), Cancel / closing without Apply puts them back.
public final class DfAimEdit implements aiw {
    static final boolean DEF_LEFT = false;
    static final int DEF_AMOUNT = 2;

    private final hmy mouse;
    private final gru frame;
    final dvq bowEdit = new dvq(DfAim.bow);
    final dvq magicEdit = new dvq(DfAim.magic);
    /** hold to attack (combat_fluidity.md 9): "Hold to keep attacking", default ON */
    final dvq holdEdit = new dvq(DfHoldAttack.on);
    /** 0 = right shoulder, 1 = left (a two-step slider like the other Input rows) */
    final dfq shoulderEdit = new dfq(new ksx(0, 1, 1), DfAim.shoulderLeft ? 1 : 0);
    /** DfShoulderMath.AMOUNT_M index 0..3 */
    final dfq amountEdit = new dfq(new ksx(0, DfShoulderMath.AMOUNT_M.length - 1, 1), DfAim.shoulderAmount);
    /** the slider rows' labels (set by DfUiAimPanel; they name the value) */
    dck shoulderLabel;
    dck amountLabel;
    private final hcz changed = new hcz() {
        public void w() {
            DfAimEdit.this.changed();
        }
    };

    public DfAimEdit(hmy mouse, gru frame) {
        this.mouse = mouse;
        this.frame = frame;
        this.bowEdit.gO().a(true, this.changed);
        this.magicEdit.gO().a(true, this.changed);
        this.holdEdit.gO().a(true, this.changed);
        this.shoulderEdit.gO().a(true, this.changed);
        this.amountEdit.gO().a(true, this.changed);
    }

    static String shoulderText(boolean left) {
        return "Shoulder: " + (left ? "Left" : "Right");
    }

    static String amountText(int index) {
        int i = Math.max(0, Math.min(DfShoulderMath.AMOUNT_NAME.length - 1, index));
        return "Shoulder offset: " + DfShoulderMath.AMOUNT_NAME[i];
    }

    String shoulderLabelText() {
        return shoulderText(this.shoulderEdit.getValue() == 1);
    }

    String amountLabelText() {
        return amountText(this.amountEdit.getValue());
    }

    private void changed() {
        this.frame.refresh();   // enables / disables Apply like a mouse setting does
        if (this.shoulderLabel != null) this.shoulderLabel.D(this.shoulderLabelText());
        if (this.amountLabel != null) this.amountLabel.D(this.amountLabelText());
    }

    /** at the defaults (Default button greyed) */
    public boolean wT() {
        return this.mouse.wT() && !this.bowEdit.getValue() && !this.magicEdit.getValue()
                && this.holdEdit.getValue() == DfHoldAttack.DEF_ON
                && (this.shoulderEdit.getValue() == 1) == DEF_LEFT && this.amountEdit.getValue() == DEF_AMOUNT;
    }

    /** nothing to apply */
    public boolean wU() {
        return this.mouse.wU() && this.bowEdit.getValue() == DfAim.bow && this.magicEdit.getValue() == DfAim.magic
                && this.holdEdit.getValue() == DfHoldAttack.on
                && (this.shoulderEdit.getValue() == 1) == DfAim.shoulderLeft && this.amountEdit.getValue() == DfAim.shoulderAmount;
    }

    public boolean isValid() {
        return this.mouse.isValid();
    }

    /** Apply / OK */
    public void wV() {
        this.mouse.wV();
        DfAim.shoulderLeft = this.shoulderEdit.getValue() == 1;   // DfShoulderCam follows on its next tick
        DfAim.shoulderAmount = this.amountEdit.getValue();
        DfHoldAttack.on = this.holdEdit.getValue();
        DfAim.set(this.bowEdit.getValue(), this.magicEdit.getValue());
        DfPrefsSave.request();   // options audit 2026-11-01: mouse (input_persistence) + aim (gui_persistence) saved within ~1.5 s
    }

    /** Default */
    public void wW() {
        this.mouse.wW();
        this.bowEdit.pi(false);
        this.magicEdit.pi(false);
        this.holdEdit.pi(DfHoldAttack.DEF_ON);
        this.shoulderEdit.l(DEF_LEFT ? 1 : 0);
        this.amountEdit.l(DEF_AMOUNT);
    }

    /** Cancel / revert */
    public void wX() {
        this.mouse.wX();
        this.bowEdit.pi(DfAim.bow);
        this.magicEdit.pi(DfAim.magic);
        this.holdEdit.pi(DfHoldAttack.on);
        this.shoulderEdit.l(DfAim.shoulderLeft ? 1 : 0);
        this.amountEdit.l(DfAim.shoulderAmount);
    }
}
