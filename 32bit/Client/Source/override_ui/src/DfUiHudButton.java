// override_ui (arena spectate, 2026-10-24): a clickable HUD piece (cursor mode): the "Spectating - F or Esc to return" pill of
// DfUiModeHud ends spectating when clicked. In mouse-look there is no cursor; F / Esc do the same (DfUiSpectate).
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public class DfUiHudButton
extends att {
    public DfUiHudButton(bcs ud, SFPoint pos, SFSize size, lzk sprite) {
        super((hnf)ud, (String)null, pos, size, sprite);
    }

    @Override
    protected void G() {
        super.G();
        DfUiSpectate.exitByPlayer();
    }
}
