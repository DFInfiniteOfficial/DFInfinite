// override_ui (2026-10-24): a click-through box holding an item icon (DfUiModeWindow.icon): the jar's item fit (er.a) places the
// sprite inside its parent, so the icon needs a parent of its own size; clicks go to what lies under it (the tile buttons).
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiIconBox
extends alc {
    public DfUiIconBox(bcs ud, SFPoint pos, SFSize size) {
        super(ud, (String)null, pos, size);
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }
}
