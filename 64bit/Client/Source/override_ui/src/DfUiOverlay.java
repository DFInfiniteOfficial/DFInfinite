// override_ui (action bar steps 1-2): a sprite that never takes the mouse. The toolkit routes a press to the topmost
// child whose contains() is true (alc.c, java_1048debug/alc.java:407); att.e() is that test, so returning false makes the
// sprite click-through: presses on a slot's flash / sweep / badge still reach the slot button and its icon.
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiOverlay
extends att {
    public DfUiOverlay(bcs bcs2, SFPoint pos, SFSize size, lzk sprite) {
        super((hnf)bcs2, (String)null, pos, size, sprite);
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }
}
