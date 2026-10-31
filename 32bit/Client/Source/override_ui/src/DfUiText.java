// override_ui (action bar steps 1-2): text with a 1 px dark shadow that never takes the mouse (fow = the game's
// shadowed text: two dck, the shadow one offset by aht.axP). Used for the cooldown seconds, stack counts and key labels.
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_X;
import spenefett.gui.framework.components.SFComponentText$ALIGNMENT_Y;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiText
extends fow {
    static final SFColorRGBA SHADOW = new SFColorRGBA(0.0f, 0.0f, 0.0f, 0.9f);
    static final SFSize OFFSET = new SFSize(1, 1);

    public DfUiText(bcs bcs2, SFPoint pos, SFSize size, dhe font, SFColorRGBA colour, SFComponentText$ALIGNMENT_X ax, SFComponentText$ALIGNMENT_Y ay) {
        super((hnf)bcs2, (String)null, pos, size, new aht(font, colour, SHADOW, ax, ay, false, OFFSET), "");
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }
}
