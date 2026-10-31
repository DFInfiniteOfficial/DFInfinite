// override_ui (World Map points of interest + spawn markers, 2026-10-22, Source/notes/ui_overhaul.md 6g): the world map's
// "Show on the map" panel in its top-right corner: one row per layer (check box, the marker it draws, the name, how many
// there are) - click a row to show / hide that layer; under Monster spawns the colour key of the monster families; the
// header's bar collapses the panel to its header. Layers and the open / collapsed state are saved per character
// (DfUiLayout: DfLayout/WorldMapLayers, WorldMapLegend).
// ui_overhaul 6h: two more rows - "Clan & party" (member dots, DfUiMapDots) and "Player houses" (DfUiMapHouses) - and their
// marks in the row (clan circle + party diamond; house plot + owned house); the house key (plot / owned / yours) above the
// spawn colours once there are houses. Hover a mark on the map for its name / kind.
import java.util.ArrayList;
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiMapLegend
extends alc {
    static final int W = 224, HEAD = 34, ROW = 24, KEY_HEAD = 24, KEY_ROW = 17;
    static final lzk CHECK_ON = new lzk(16, 16, "gui/dfui/hud/map_check_on.dds");
    static final lzk CHECK_OFF = new lzk(16, 16, "gui/dfui/hud/map_check_off.dds");
    static final lzk FLAT = new lzk(4, 4, "gui/dfui/hud/city_flat_border.dds", true, true);
    static final int[] ROWS = {DfUiMapData.MEMBERS, DfUiMapData.HOUSES, DfUiMapData.CAPITAL, DfUiMapData.RACIAL, DfUiMapData.CLAN, DfUiMapData.HAMLET,
        DfUiMapData.DUNGEON, DfUiMapData.CHAOS, DfUiMapData.SPAWNS};
    private final bcs ud;
    private final DfAdminSkin sk;
    private final DfUiWorldMapView view;
    private final List comps = new ArrayList();
    private int counted = -1;
    private int membersCounted = -1, housesCounted = -1;

    DfUiMapLegend(bcs ud, DfUiWorldMapView view) {
        super(ud, null, SFPoint.ZERO, new SFSize(W, HEAD));
        this.ud = ud;
        this.sk = new DfAdminSkin(ud);
        this.view = view;
        this.build();
    }

    /** the house key only while the layer is on and there are houses to explain (keeps the panel short) */
    static boolean houseKey() {
        return (DfUiLayout.worldMapLayers & (1 << DfUiMapData.HOUSES)) != 0 && !DfUiMapHouses.all().isEmpty();
    }

    int height() {
        if (!DfUiLayout.worldMapLegend) return HEAD;
        int h = HEAD + ROWS.length * ROW + 6;
        if (houseKey()) h += KEY_HEAD + DfUiMapHouses.KIND_NAMES.length * KEY_ROW + 6;
        if ((DfUiLayout.worldMapLayers & (1 << DfUiMapData.SPAWNS)) != 0) h += KEY_HEAD + DfUiMapData.FAMILY_NAMES.length * KEY_ROW + 6;
        return h;
    }

    void build() {
        for (int i = 0; i < this.comps.size(); i++) ((eqi)this.comps.get(i)).remove();
        this.comps.clear();
        int h = this.height();
        this.e(new SFSize(W, h));
        this.add(new Bg(this.ud, new SFSize(W, h), this.sk.flatCard));                // click-through: presses reach G()
        this.add(new Edge(this.ud, new SFSize(W, h), this.sk.cardBorder));
        this.txt(12, 0, W - 50, HEAD, DfAdminSkin.text(13, 700, DfUiTheme.TEXT, false), "Show on the map");
        // the collapse / expand mark: a bar (open) or a plus (collapsed)
        this.add(new DfUiOverlay(this.ud, new SFPoint(W - 26, HEAD / 2 - 1), new SFSize(12, 2), FLAT));
        if (!DfUiLayout.worldMapLegend) this.add(new DfUiOverlay(this.ud, new SFPoint(W - 21, HEAD / 2 - 6), new SFSize(2, 12), FLAT));
        if (!DfUiLayout.worldMapLegend) return;
        DfUiMapData d = DfUiMapData.get();
        int y = HEAD;
        for (int r = 0; r < ROWS.length; r++) {
            int k = ROWS[r];
            boolean on = (DfUiLayout.worldMapLayers & (1 << k)) != 0;
            this.add(new DfUiOverlay(this.ud, new SFPoint(12, y + 4), new SFSize(16, 16), on ? CHECK_ON : CHECK_OFF));
            if (k == DfUiMapData.SPAWNS) {
                this.add(new DfUiOverlay(this.ud, new SFPoint(36, y + 6), new SFSize(12, 12), DfUiWorldMapView.SPAWN[0]));
                this.add(new DfUiOverlay(this.ud, new SFPoint(44, y + 6), new SFSize(12, 12), DfUiWorldMapView.SPAWN[1]));
            } else if (k == DfUiMapData.MEMBERS) {
                this.add(new DfUiOverlay(this.ud, new SFPoint(33, y + 4), new SFSize(16, 16), DfUiWorldMapView.DOT_CLAN));
                this.add(new DfUiOverlay(this.ud, new SFPoint(43, y + 3), new SFSize(18, 18), DfUiWorldMapView.DOT_PARTY));
            } else if (k == DfUiMapData.HOUSES) {
                this.add(new DfUiOverlay(this.ud, new SFPoint(33, y + 3), new SFSize(18, 18), DfUiWorldMapView.HOUSE[DfUiMapHouses.PLOT]));
                this.add(new DfUiOverlay(this.ud, new SFPoint(43, y + 3), new SFSize(18, 18), DfUiWorldMapView.HOUSE[DfUiMapHouses.OWNED]));
            } else {
                lzk ic = DfUiWorldMapView.POI[k];
                int s = Math.min(22, ic.ang.W);
                this.add(new DfUiOverlay(this.ud, new SFPoint(46 - s / 2, y + 12 - s / 2), new SFSize(s, s), ic));
            }
            this.txt(64, y, W - 64 - 48, ROW, DfAdminSkin.text(12, 400, on ? DfUiTheme.TEXT : DfUiTheme.TEXT_DIM, false), DfUiMapData.LAYER_NAMES[k]);
            boolean live = k == DfUiMapData.MEMBERS || k == DfUiMapData.HOUSES;
            this.txt(W - 52, y, 40, ROW, DfAdminSkin.text(11, 400, DfUiTheme.TEXT_DIM, false), d == null && !live ? "..." : String.valueOf(count(d, k)));
            y += ROW;
        }
        if (houseKey()) {                                                             // 6h: the house kinds (once there are houses)
            y += 6;
            this.add(new DfUiOverlay(this.ud, new SFPoint(12, y), new SFSize(W - 24, 1), FLAT));
            this.txt(12, y + 2, W - 24, KEY_HEAD - 2, DfAdminSkin.text(11, 700, DfUiTheme.TEXT_DIM, false), "Player houses");
            y += KEY_HEAD;
            for (int i = 0; i < DfUiMapHouses.KIND_NAMES.length; i++) {
                this.add(new DfUiOverlay(this.ud, new SFPoint(13, y + 1), new SFSize(14, 14), DfUiWorldMapView.HOUSE[i]));
                this.txt(34, y, W - 46, KEY_ROW, DfAdminSkin.text(11, 400, DfUiTheme.TEXT, false), DfUiMapHouses.KIND_NAMES[i]);
                y += KEY_ROW;
            }
        }
        if ((DfUiLayout.worldMapLayers & (1 << DfUiMapData.SPAWNS)) != 0) {
            y += 6;
            this.add(new DfUiOverlay(this.ud, new SFPoint(12, y), new SFSize(W - 24, 1), FLAT));
            this.txt(12, y + 2, W - 24, KEY_HEAD - 2, DfAdminSkin.text(11, 700, DfUiTheme.TEXT_DIM, false), "Spawn colours (monster family)");
            y += KEY_HEAD;
            for (int f = 0; f < DfUiMapData.FAMILY_NAMES.length; f++) {
                this.add(new DfUiOverlay(this.ud, new SFPoint(14, y + 2), new SFSize(12, 12), DfUiWorldMapView.SPAWN[f]));
                this.txt(34, y, W - 46, KEY_ROW, DfAdminSkin.text(11, 400, DfUiTheme.TEXT, false), DfUiMapData.FAMILY_NAMES[f]);
                y += KEY_ROW;
            }
        }
        this.counted = d == null ? -1 : 1;
        this.membersCounted = count(d, DfUiMapData.MEMBERS) * 2 + (DfUiMapDots.sharing() ? 1 : 0);
        this.housesCounted = DfUiMapHouses.all().size();
    }

    /** the counts arrive with the data: build again once; the member / house counts follow their feeds */
    void tick() {
        if (!DfUiLayout.worldMapLegend) return;
        if ((this.counted < 0 && DfUiMapData.get() != null)
                || this.membersCounted != count(null, DfUiMapData.MEMBERS) * 2 + (DfUiMapDots.sharing() ? 1 : 0)
                || this.housesCounted != DfUiMapHouses.all().size()) this.build();
    }

    static int count(DfUiMapData d, int k) {
        if (k == DfUiMapData.MEMBERS) return DfUiMapDots.dots.size();
        if (k == DfUiMapData.HOUSES) return DfUiMapHouses.all().size();
        if (d == null) return 0;
        if (k == DfUiMapData.SPAWNS) return d.spawns.size();
        int n = 0;
        for (int i = 0; i < d.pois.size(); i++) if (((DfUiMapData.Poi)d.pois.get(i)).kind == k) n++;
        return n;
    }

    private void add(eqi c) {
        this.c(c);
        this.comps.add(c);
    }

    private void txt(int x, int y, int w, int h, evp style, String t) {
        this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(x, y), new SFSize(w, h), style, t));
    }

    /** the card background and border never take the mouse (the toolkit hands a press to the topmost child that contains
     *  the point; these return false, so the press reaches the legend itself) */
    static final class Bg
    extends ids {
        Bg(bcs ud, SFSize size, bsp style) {
            super(ud, null, SFPoint.ZERO, size, style);
        }

        @Override
        protected boolean e(int x, int y) {
            return false;
        }
    }

    static final class Edge
    extends kkb {
        Edge(bcs ud, SFSize size, iri style) {
            super(ud, null, SFPoint.ZERO, size, style);
        }

        @Override
        protected boolean e(int x, int y) {
            return false;
        }
    }

    /** a press: the header collapses / expands, a layer row switches its layer */
    @Override
    protected void G() {
        try {
            SFPoint p = this.aFW();
            if (p.Y < HEAD) {
                DfUiLayout.worldMapLegend = !DfUiLayout.worldMapLegend;
            } else if (DfUiLayout.worldMapLegend) {
                int r = (p.Y - HEAD) / ROW;
                if (r < 0 || r >= ROWS.length) return;
                DfUiLayout.worldMapLayers ^= 1 << ROWS[r];
                this.view.rebuild();
            }
            this.build();
            if (this.view.host != null) ((bfg)this.view.host).dfPlaceLegend();
        } catch (Throwable t) {
            dkh.c(4, "DfUiMapLegend", "press: " + t);
        }
    }
}
