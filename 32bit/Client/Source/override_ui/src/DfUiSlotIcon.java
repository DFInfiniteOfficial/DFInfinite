// override_ui (stage 3, resize handle; Source/notes/ui_overhaul.md section 5): the skill / spell icon of an action bar
// slot, scaled with the slot.
//
// Why a subclass: the jar's icon base er fits its sprite with er.a(att, SFRectangle, SFSize) (java_1048debug/er.java
// 46-61), which clamps the scale to 1 (er.java:52 "f4 = Math.min(f4, 1.0f)") - icons may shrink but never grow - and
// cew (the skill icon) has no size parameter at all, so it is always its art's 32x32 (er.java:25 takes the rectangle's
// size when the size is null). The sprite itself CAN be drawn bigger: att keeps a free scale vector (att.d(float,
// float), att.java:52-59) that the stretch flags of lzk already drive above 1 for every stretched bar piece
// (att.Eh, att.java:123-127). So this class does the same fit as er.a without the clamp: at a 32 px slot the scale is
// exactly 1 (the art is drawn 1:1, crisp, as before); at 48 / 64 px it is 1.5 / 2 (the 32 px skill art is magnified by
// the sampler, so it is softer than at 32 - the art itself has only 32x32 pixels).
//
// Items (fzj) are fitted by the jar into the slot already (their art is 64 or 128 px, shrunk to the slot); fit() is
// applied to them too, so small item art also grows with the slot.
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public class DfUiSlotIcon
extends cew {
    public static final float MAX_SCALE = 2.0f;
    private final int side;

    public DfUiSlotIcon(bcs bcs2, SFPoint pos, int side, bie skill, gft instance) {
        super(bcs2, (String)null, pos, skill, instance, false, false);
        this.side = side;
        SFSize size = new SFSize(side, side);
        this.e(size);                              // not initialized yet: no layout callbacks
        fit(this.hM, skill.kV(), size);
        this.fitOverlays();
    }

    /** er.a without the clamp to 1 (scale capped at MAX_SCALE); call before the icon is initialized */
    public static void fit(att sprite, SFRectangle rect, SFSize size) {
        if (rect == null || rect.W <= 0 || rect.H <= 0) return;
        float f = Math.min((float)size.W / (float)rect.W, (float)size.H / (float)rect.H);
        f = Math.min(f, MAX_SCALE);
        int x = (int)((float)rect.X * f);
        int y = (int)((float)rect.Y * f);
        int w = (int)((float)rect.W * f);
        int h = (int)((float)rect.H * f);
        int ox = (size.W - w) / 2;
        int oy = (size.H - h) / 2;
        sprite.f(-(x - ox), -(y - oy), w + rect.X, h + rect.Y);
        sprite.d(f, f);
    }

    @Override
    protected void A() {
        super.A();
        // er.A() -> er.layout() sets the height to the art's 32 (+ text); the slot icon keeps the slot's size
        this.rk(this.side);
        this.fitOverlays();
    }

    /**
     * Action bar step 1: on the bar the radial sweep of the slot (lto) replaces cew's sliding restart overlay, so the
     * overlay (cew's private att, recreated per cooldown) is hidden; cew's dimming of the icon while it cools stays.
     * The skills / spells windows still use the plain cew with its slide.
     */
    public final void hideRestartOverlay() {
        java.util.List kids = this.yk();
        for (int i = 0; i < kids.size(); i++) {
            Object o = kids.get(i);
            if (o instanceof att && o != this.hM) {
                ((att)o).ht(true);       // no-op when already hidden
            }
        }
    }

    /** the restart overlay (cew's private att, created while the skill cools down) covers the whole slot */
    private void fitOverlays() {
        java.util.List kids = this.yk();
        for (int i = 0; i < kids.size(); i++) {
            Object o = kids.get(i);
            if (o instanceof att && o != this.hM && (((att)o).getWidth() != this.side || ((att)o).getHeight() != this.side)) {
                ((att)o).aJ(this.side, this.side);
            }
        }
    }
}
