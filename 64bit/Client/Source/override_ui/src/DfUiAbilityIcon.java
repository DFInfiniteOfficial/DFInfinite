// override_ui (Action Bar Settings, "Spells & skills" page, 2026-10-22): the game's skill / spell icon (cew) as the
// Spells and Skills windows use it - draggable (cew(..., true, true), like the rows of fds), so it drops onto any bar
// grid (hlw: the real bar or the window's slot picture) through the game's own drag code; double-click uses the
// skill (hgi.G) and the hover tooltip is the game's skill tooltip. Fitted to a side x side box like DfUiSlotIcon.
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiAbilityIcon
extends cew {
    private final int side;

    public DfUiAbilityIcon(bcs bcs2, SFPoint pos, int side, bie skill, gft instance) {
        super(bcs2, (String)null, pos, skill, instance, true, true);
        this.side = side;
        SFSize size = new SFSize(side, side);
        this.e(size);
        DfUiSlotIcon.fit(this.hM, skill.kV(), size);
    }

    @Override
    protected void A() {
        super.A();
        this.rk(this.side);                    // er's layout sets the art's 32 px + text; keep the box
        List kids = this.yk();
        for (int i = 0; i < kids.size(); i++) {
            Object o = kids.get(i);
            if (o instanceof att && o != this.hM && (((att)o).getWidth() != this.side || ((att)o).getHeight() != this.side)) {
                ((att)o).aJ(this.side, this.side);
            }
        }
    }
}
