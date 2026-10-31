// override_ui (action bar step 7): the follow-up of the weapon chain for a skill slot with a linked weapon - once the
// weapon is in the hands and drawn, use the skill the way the slot would have (its cast type), and if the slot's key
// already went up while the weapon was being swapped, deliver that release too (Quick / Release fire then).
public final class DfUiSkillAfterWeapon
implements Runnable {
    private final lxf model;
    private final gft skill;
    private final int cast, col, row;

    public DfUiSkillAfterWeapon(lxf model, gft skill, int cast, int col, int row) {
        this.model = model;
        this.skill = skill;
        this.cast = cast;
        this.col = col;
        this.row = row;
    }

    public final void run() {
        this.model.dfUseSkill(this.skill, this.cast, this.col, this.row);
        if (!this.model.dfKeyDown(this.col, this.row)) {
            this.model.dfReleased(this.col, this.row);
        }
    }
}
