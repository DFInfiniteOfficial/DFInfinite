// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): draws one crosshair (DfCrosshairGeom's pieces) with
// its centre on the view's centre pixel. Used by the HUD (screen centre), the settings window's live preview and its
// gallery tiles. Never takes the mouse.
//
// Pieces: rectangles = the theme's white "flat" sprite stretched and tinted; rings / discs = 1:1 cut-outs of the
// DfCrosshairAtlas pages, tinted; Classic = gui/crosshair/02.dds (the game's), stretched to its size and tinted. A
// redraw with the same kinds of pieces (the moving spread, a colour change, a slider drag) moves / resizes / re-tints
// the existing sprites instead of making new ones.
import java.util.ArrayList;
import java.util.List;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

final class DfCrosshairView
extends alc {
    static final lzk FLAT = DfAdminSkin.stretch("flat");
    static final String CLASSIC_TEX = "gui/crosshair/02.dds";

    private final bcs ud;
    private final List sprites = new ArrayList();      // DfUiOverlay per piece
    private final List kinds = new ArrayList();        // int[] {type, layer, d, t} per piece
    private String shown = "";

    DfCrosshairView(bcs ud, SFPoint pos, SFSize size) {
        super(ud, null, pos, size);
        this.ud = ud;
    }

    @Override
    protected boolean e(int x, int y) {
        return false;
    }

    static SFColorRGBA colour(int rgb, int pct) {
        return new SFColorRGBA((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, Math.max(0, Math.min(100, pct)) / 100f);
    }

    /** draw p (scale: resolution factor, spread: px the arms are pushed out) */
    void show(DfCrosshairProfile p, double scale, int spread) {
        String key = p.encode() + "|" + scale + "|" + spread;
        if (key.equals(this.shown)) return;
        this.shown = key;
        DfCrosshairGeom g = DfCrosshairGeom.build(p, scale, spread);
        SFColorRGBA main = colour(p.rgb, p.opacity);
        SFColorRGBA out = colour(p.outlineRgb, p.outlineOpacity);
        int cx = this.getWidth() / 2, cy = this.getHeight() / 2;
        boolean reuse = g.prims.size() == this.sprites.size();
        for (int i = 0; reuse && i < g.prims.size(); i++) {
            int[] q = (int[]) g.prims.get(i);
            int[] k = (int[]) this.kinds.get(i);
            if (q[0] != k[0] || q[1] != k[1]) reuse = false;
        }
        if (!reuse) this.clear();
        for (int i = 0; i < g.prims.size(); i++) {
            int[] q = (int[]) g.prims.get(i);
            SFColorRGBA c = q[1] == DfCrosshairGeom.MAIN ? main : out;
            lzk sprite = sprite(q);
            if (sprite == null) continue;
            SFPoint at = new SFPoint(cx + q[2], cy + q[3]);
            SFSize sz = new SFSize(q[4], q[5]);
            if (reuse) {
                DfUiOverlay s = (DfUiOverlay) this.sprites.get(i);
                int[] k = (int[]) this.kinds.get(i);
                if (q[0] != DfCrosshairGeom.RECT && (k[2] != q[6] || k[3] != q[7])) {
                    s.b(sprite);
                    k[2] = q[6];
                    k[3] = q[7];
                }
                s.aJ(sz.W, sz.H);
                s.aI(at.X, at.Y);
                s.b(c);
            } else {
                DfUiOverlay s = new DfUiOverlay(this.ud, at, sz, sprite);
                s.b(c);
                this.c(s);
                this.sprites.add(s);
                this.kinds.add(new int[]{q[0], q[1], q[6], q[7]});
            }
        }
    }

    /** force the next show() to draw (e.g. after the view was re-added) */
    void invalidate() {
        this.shown = "";
    }

    private void clear() {
        for (int i = 0; i < this.sprites.size(); i++) {
            eqi s = (eqi) this.sprites.get(i);
            try {
                if (s.isInitialized()) s.remove();
                else this.a(s, false);
            } catch (Throwable t) {
                // already gone with its parent
            }
        }
        this.sprites.clear();
        this.kinds.clear();
    }

    static lzk sprite(int[] q) {
        switch (q[0]) {
            case DfCrosshairGeom.RECT:
                return FLAT;
            case DfCrosshairGeom.CLASSIC:
                return new lzk(32, 32, CLASSIC_TEX, true, true);
            case DfCrosshairGeom.RING: {
                int v = DfCrosshairAtlas.ring(q[6], q[7]);
                return v < 0 ? null : new lzk(DfCrosshairAtlas.x(v), DfCrosshairAtlas.y(v), q[6], q[6], DfCrosshairAtlas.PAGES[DfCrosshairAtlas.page(v)]);
            }
            case DfCrosshairGeom.DISC: {
                int v = DfCrosshairAtlas.disc(q[6]);
                return v < 0 ? null : new lzk(DfCrosshairAtlas.x(v), DfCrosshairAtlas.y(v), q[6], q[6], DfCrosshairAtlas.PAGES[DfCrosshairAtlas.page(v)]);
            }
            default:
                return null;
        }
    }
}
