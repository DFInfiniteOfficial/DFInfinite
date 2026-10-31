// override_ui (recall strip fix, 2026-10-22, Source/notes/ui_overhaul.md 6f): the minimap window's content = this
// container: the map (khq) on top, the opaque recall strip (DfUiRecallBar) under it, the channel band over the map's
// bottom edge. The window lays THIS out to its client area (kca); the container lays out its own children in cL, so the
// map shrinks to make room for the strip and nothing fights over the map's size (the first version resized the map from
// the window while kca resized it back every layout - the map, its title labels and the strip jumped between two
// layouts, which showed as doubled coordinates and a half-visible strip).
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public final class DfUiMinimapBody
extends alc {
    final hiq map;
    final DfUiRecallBar bar;
    private final ids stripBg;
    private final ids band;
    private final dck bandText, bandSecs;
    private final att bandTrack, bandFill;
    private boolean Initialized;
    // ui_overhaul 6h: clan / party member dots over the map (clamped to the map's edge when they are further away, dimmed
    // there), a hover tooltip on each, and a soft pulse ring around the player at the map's centre
    private final bcs ud;
    private final List dots = new ArrayList();             // Mark
    private final List vis = new ArrayList();              // perf: reused every frame (DfUiMapDots.visibleInto)
    private static final SFColorRGBA DOT_FULL = new SFColorRGBA(1f, 1f, 1f, 1f), DOT_DIM = new SFColorRGBA(1f, 1f, 1f, 0.6f);
    private int dotsBuilt = -1;
    private DfUiOverlay ring;
    private boolean framing;
    static final int RING_MIN = 20, RING_MAX = 48, EDGE = 9;
    static final float RING_ALPHA = 0.7f;
    private final hcz frame = new hcz() {
        public void w() {
            DfUiMinimapBody.this.frame();
        }
    };

    DfUiMinimapBody(bcs ud, SFSize size, hiq map) {
        super(ud, null, SFPoint.ZERO, size);
        this.ud = ud;
        this.map = map;
        DfAdminSkin sk = new DfAdminSkin(ud);
        this.c(map);
        this.band = new ids(ud, null, SFPoint.ZERO, new SFSize(10, DfUiRecallBar.BAND_H), sk.flatWindow);
        this.c(this.band);
        this.bandText = new dck(ud, null, SFPoint.ZERO, new SFSize(10, 16), DfAdminSkin.text(11, 700, DfUiTheme.TEXT, false), "");
        this.c(this.bandText);
        this.bandSecs = new dck(ud, null, SFPoint.ZERO, new SFSize(40, 16), DfAdminSkin.text(11, 700, DfUiTheme.ACCENT, true), "");
        this.c(this.bandSecs);
        this.bandTrack = new DfUiOverlay(ud, SFPoint.ZERO, new SFSize(10, 7), DfUiCityBuilder.F_TRACK);
        this.c(this.bandTrack);
        this.bandFill = new DfUiOverlay(ud, SFPoint.ZERO, new SFSize(2, 7), DfUiCityBuilder.F_ACCENT);
        this.c(this.bandFill);
        this.stripBg = new ids(ud, null, SFPoint.ZERO, new SFSize(10, DfUiRecallBar.BAR_H), sk.flatWindow);   // opaque
        this.c(this.stripBg);
        this.bar = new DfUiRecallBar(ud, SFPoint.ZERO, 10);
        this.c(this.bar);
        this.ring = new DfUiOverlay(ud, SFPoint.ZERO, new SFSize(RING_MIN, RING_MIN), DfUiWorldMapView.ME_RING);
        this.c(this.ring);
        this.layout();
    }

    @Override
    protected void A() {
        super.A();
        this.Initialized = true;
        this.layout();
        if (!this.framing) {
            this.ud.JP.aun().a(true, this.frame);
            this.framing = true;
        }
    }

    @Override
    protected void B() {
        if (this.framing) {
            this.ud.JP.aun().a(false, this.frame);
            this.framing = false;
        }
        super.B();
        this.Initialized = false;
    }

    // ---- 6h ---------------------------------------------------------------------------------------------------------

    /** a member dot that shows its name on hover (it takes the mouse; the minimap itself is not dragged) */
    static final class Mark
    extends att {
        DfUiMapDots.Dot d;
        int tint = -1;                                     // perf: 0 full / 1 dimmed (clamped to the edge), set only on change

        Mark(bcs ud, lzk spr, DfUiMapDots.Dot d) {
            super((hnf)ud, (String)null, SFPoint.ZERO, spr.ang, spr);
            this.d = d;
        }

        @Override
        protected void cK() {
            try {
                bcs ud = (bcs)this.fvt;
                SFVector3 me = ud.cN().aHN.getPosition();
                String[] t = DfUiMapDots.hover(this.d, me.x, me.z);
                LinkedList l = new LinkedList();
                l.add(new az(ud.kEC, t[0]));
                for (int i = 1; i < t.length; i++) l.add(new az(ud.dED, t[i]));
                this.fvt.a(null, l);
            } catch (Throwable e) {
                dkh.c(4, "DfUiMinimapBody", "hover: " + e);
            }
        }
    }

    void frame() {
        try {
            if (!this.Initialized) return;
            long now = System.currentTimeMillis();
            boolean show = (DfUiLayout.worldMapLayers & (1 << DfUiMapData.MEMBERS)) != 0;
            List vis = DfUiMapDots.visibleInto(now, this.vis);
            if (DfUiMapDots.changes != this.dotsBuilt || (show ? vis.size() : 0) != this.dots.size()) {
                for (int i = 0; i < this.dots.size(); i++) ((eqi)this.dots.get(i)).remove();
                this.dots.clear();
                this.ring.remove();
                if (show) {
                    for (int i = 0; i < vis.size(); i++) {
                        DfUiMapDots.Dot d = (DfUiMapDots.Dot)vis.get(i);
                        Mark m = new Mark(this.ud, d.kind == DfUiMapDots.PARTY ? DfUiWorldMapView.DOT_PARTY : DfUiWorldMapView.DOT_CLAN, d);
                        this.c(m);
                        this.dots.add(m);
                    }
                }
                this.ring = new DfUiOverlay(this.ud, SFPoint.ZERO, new SFSize(RING_MIN, RING_MIN), DfUiWorldMapView.ME_RING);
                this.c(this.ring);                                   // the ring over the dots
                this.dotsBuilt = DfUiMapDots.changes;
            }
            int w = this.getWidth(), mapH = Math.max(40, this.getHeight() - DfUiRecallBar.BAR_H);
            int bottom = mapH - (this.band.aGc() ? 0 : DfUiRecallBar.BAND_H);
            int cx = this.map.getWidth() / 2, cy = this.map.getHeight() / 2;
            for (int i = 0; i < this.dots.size(); i++) {
                Mark m = (Mark)this.dots.get(i);
                SFPoint q = this.map.e(new SFVector2(m.d.x, m.d.z));
                int[] c = clampToEdge(q.X, q.Y, cx, cy, EDGE, EDGE, w - EDGE, bottom - EDGE);
                int sz = m.getWidth();
                m.aI(c[0] - sz / 2, c[1] - sz / 2);
                if (c[2] != m.tint) {
                    m.tint = c[2];
                    m.b(c[2] == 1 ? DOT_DIM : DOT_FULL);
                }
            }
            float ph = DfUiWorldMapView.pulsePhase(now);
            int sz = (RING_MIN + (int)((RING_MAX - RING_MIN) * ph)) & ~1;
            this.ring.aJ(sz, sz);
            this.ring.aI(cx - sz / 2, cy - sz / 2);
            this.ring.b(new SFColorRGBA(1f, 1f, 1f, RING_ALPHA * (1f - ph)));
        } catch (Throwable t) {
            dkh.c(4, "DfUiMinimapBody", "frame: " + t);
        }
    }

    /** a point outside the rectangle moves onto its edge along the line from the centre; {x, y, 1 = clamped} */
    static int[] clampToEdge(int x, int y, int cx, int cy, int x0, int y0, int x1, int y1) {
        if (x >= x0 && x <= x1 && y >= y0 && y <= y1) return new int[]{x, y, 0};
        double dx = x - cx, dy = y - cy, t = 1.0;
        if (dx > 0) t = Math.min(t, (x1 - cx) / dx);
        if (dx < 0) t = Math.min(t, (x0 - cx) / dx);
        if (dy > 0) t = Math.min(t, (y1 - cy) / dy);
        if (dy < 0) t = Math.min(t, (y0 - cy) / dy);
        t = Math.max(0.0, t);
        return new int[]{(int)Math.round(cx + dx * t), (int)Math.round(cy + dy * t), 1};
    }

    @Override
    protected void cL() {
        super.cL();
        this.layout();
    }

    /** map = everything above the strip; the strip = the bottom BAR_H; the band = the map's bottom BAND_H */
    private void layout() {
        int w = this.getWidth(), h = this.getHeight();
        int mapH = Math.max(40, h - DfUiRecallBar.BAR_H);
        if (this.map.getWidth() != w || this.map.getHeight() != mapH) this.map.e(new SFSize(w, mapH));
        this.stripBg.x(new SFPoint(0, mapH));
        this.stripBg.e(new SFSize(w, DfUiRecallBar.BAR_H));
        this.bar.x(new SFPoint(0, mapH));
        this.bar.e(new SFSize(w, DfUiRecallBar.BAR_H));
        this.bar.place();
        int by = mapH - DfUiRecallBar.BAND_H;
        this.band.x(new SFPoint(0, by));
        this.band.e(new SFSize(w, DfUiRecallBar.BAND_H));
        this.bandText.x(new SFPoint(8, by + 3));
        this.bandText.e(new SFSize(Math.max(10, w - 60), 16));
        this.bandSecs.x(new SFPoint(w - 48, by + 3));
        int tw = Math.max(10, w - 16);
        this.bandTrack.x(new SFPoint(8, by + 22));
        this.bandTrack.e(new SFSize(tw, 7));
        this.bandFill.x(new SFPoint(8, by + 22));
        this.bar.band(this.band, this.bandText, this.bandSecs, this.bandTrack, this.bandFill, tw);
        boolean on = DfUiRecall.channel >= 0 && DfUiRecall.channelLeft(System.currentTimeMillis()) > 0;
        this.band.ht(!on);
        this.bandText.ht(!on);
        this.bandSecs.ht(!on);
        this.bandTrack.ht(!on);
        this.bandFill.ht(!on);
    }
}
