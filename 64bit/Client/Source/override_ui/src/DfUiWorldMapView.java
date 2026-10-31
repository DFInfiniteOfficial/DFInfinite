// override_ui (World Map points of interest + spawn markers, 2026-10-22, Source/notes/ui_overhaul.md 6g): the world map's
// picture (the jar's icq) with our markers as its own children, so they pan with the map for free:
//   POI badges (racial capital / racial city / clan city / hamlet / dungeon entrance / chaos bindstone) with decluttered
//   name labels (capitals always; racial and clan cities from 0.05 px/m; the rest from 0.2 px/m; never two over each
//   other), spawn points as dots in their monster family's colour, grouped into count badges at the wide zooms
//   (DfUiMapData.cluster). Only the area around the view (3 x 3 views) is built; it is rebuilt when the zoom changes,
//   when the view leaves that area, when a layer is switched (DfUiMapLegend) and once the data has loaded.
// Hover: the jar's tooltip (region, coordinates, distance, its own markers) plus what is under the mouse: a POI's name and
// kind, a spawn point's monsters / how many / respawn, a cluster's count and its most common monsters.
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;
import spenefett.util.SFVector2;
import spenefett.util.SFVector3;

public class DfUiWorldMapView
extends icq {
    static final lzk[] POI = {
        new lzk(28, 28, "gui/dfui/hud/map_capital.dds"), new lzk(20, 20, "gui/dfui/hud/map_racial.dds"),
        new lzk(20, 20, "gui/dfui/hud/map_clan.dds"), new lzk(16, 16, "gui/dfui/hud/map_hamlet.dds"),
        new lzk(20, 20, "gui/dfui/hud/map_dungeon.dds"), new lzk(16, 16, "gui/dfui/hud/map_chaos.dds")};
    static final lzk[] SPAWN = {
        new lzk(12, 12, "gui/dfui/hud/map_spawn_0.dds"), new lzk(12, 12, "gui/dfui/hud/map_spawn_1.dds"),
        new lzk(12, 12, "gui/dfui/hud/map_spawn_2.dds"), new lzk(12, 12, "gui/dfui/hud/map_spawn_3.dds"),
        new lzk(12, 12, "gui/dfui/hud/map_spawn_4.dds"), new lzk(12, 12, "gui/dfui/hud/map_spawn_5.dds"),
        new lzk(12, 12, "gui/dfui/hud/map_spawn_6.dds"), new lzk(12, 12, "gui/dfui/hud/map_spawn_7.dds")};
    static final lzk CLUSTER = new lzk(24, 24, "gui/dfui/hud/map_cluster.dds");
    static final lzk LABEL_BG = new lzk(4, 4, "gui/dfui/hud/city_flat_ground.dds", true, true);
    static final SFColorRGBA GOLD = new SFColorRGBA(250 / 255f, 204 / 255f, 21 / 255f, 1f);
    /** draw order: later = on top (capitals last) */
    static final int[] ORDER = {DfUiMapData.CHAOS, DfUiMapData.DUNGEON, DfUiMapData.HAMLET, DfUiMapData.CLAN, DfUiMapData.RACIAL, DfUiMapData.CAPITAL};

    // ---- ui_overhaul 6h (map sharing): clan / party member dots, player houses, the player's own marker -----------------
    /** the player's own marker: a bright arrow pre-rotated in 16 steps of 22.5 degrees (frame k = k * 22.5 clockwise from north;
     *  no sprite rotation, so no question of the renderer's pivot) */
    static final lzk[] ME = {
        new lzk(32, 32, "gui/dfui/hud/map_me_00.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_01.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_02.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_03.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_04.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_05.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_06.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_07.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_08.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_09.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_10.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_11.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_12.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_13.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_14.dds"),
        new lzk(32, 32, "gui/dfui/hud/map_me_15.dds")};
    /** the pulse: a soft ring that grows from RING_MIN to RING_MAX px and fades out, every PULSE_MS */
    static final lzk ME_RING = new lzk(64, 64, "gui/dfui/hud/map_me_ring.dds", true, true);
    static final int RING_MIN = 30, RING_MAX = 76;
    static final long PULSE_MS = 1500L;
    static final float RING_ALPHA = 0.8f;
    static final lzk DOT_CLAN = new lzk(16, 16, "gui/dfui/hud/map_member_clan.dds");
    static final lzk DOT_PARTY = new lzk(18, 18, "gui/dfui/hud/map_member_party.dds");
    static final lzk[] HOUSE = {new lzk(18, 18, "gui/dfui/hud/map_house_plot.dds"), new lzk(18, 18, "gui/dfui/hud/map_house_owned.dds"),
        new lzk(22, 22, "gui/dfui/hud/map_house_mine.dds")};
    private final List dotComps = new ArrayList();
    /** hover targets of the member dots: {Integer x, Integer y, Integer r, DfUiMapDots.Dot} */
    private final List dotMarks = new ArrayList();
    private int dotsBuilt = -1, housesBuilt = -1, meFrame = -1;
    private float dotsPpm = -1f;
    private boolean dotsShown, framing;
    private att meRing, meArrow;
    private final hcz frame = new hcz() {
        public void w() {
            DfUiWorldMapView.this.frame();
        }
    };

    /** the world map (bfg) this picture belongs to: its size is the view */
    hiq host;
    private final List comps = new ArrayList();
    /** hover targets: {Integer kind (-1 spawn, -2 cluster, else POI kind), Integer x, Integer y, Integer r, payload} */
    private final List marks = new ArrayList();
    private float builtX0, builtZ0, builtX1, builtZ1, builtPpm = -1f;
    private boolean on, polling;
    private static final Map FAMILY = new HashMap();      // monster resource name -> Integer family
    private static final Map DISPLAY = new HashMap();     // monster resource name -> display name
    private final hcz poll = new hcz() {
        public void w() {
            if (DfUiMapData.get() != null) {
                DfUiWorldMapView.this.stopPoll();
                DfUiWorldMapView.this.rebuild();
                if (DfUiWorldMapView.this.host instanceof bfg) ((bfg)DfUiWorldMapView.this.host).dfLegendTick();
            }
        }
    };

    public DfUiWorldMapView(bcs ud, String name, float scale, iey level) {
        super(ud, name, scale, level);
        DfUiMapData.get();                                     // start reading the data now
        try {                                                  // 6h: the jar's tiny cursor (a red dot in a frame) is replaced by ours
            java.lang.reflect.Field f = icq.class.getDeclaredField("iKz");
            f.setAccessible(true);
            ((eqi)f.get(this)).ht(true);
        } catch (Throwable t) {
            dkh.c(4, "DfUiWorldMapView", "jar cursor: " + t);
        }
        this.raiseMe();
    }

    @Override
    protected void A() {
        super.A();
        this.on = true;
        this.rebuild();
        if (!this.framing) {
            ((bcs)this.fvt).JP.aun().a(true, this.frame);
            this.framing = true;
        }
        DfUiMapDots.askOnce();
    }

    @Override
    protected void B() {
        this.stopPoll();
        if (this.framing) {
            ((bcs)this.fvt).JP.aun().a(false, this.frame);
            this.framing = false;
        }
        this.on = false;
        super.B();
    }

    @Override
    protected void Lb() {
        super.Lb();
        if (this.on) this.rebuild();
    }

    @Override
    protected void ve() {
        super.ve();
        if (this.on && this.host != null && this.left()) this.rebuild();
    }

    private void stopPoll() {
        if (this.polling) {
            ((bcs)this.fvt).JP.aun().a(false, this.poll);
            this.polling = false;
        }
    }

    /** pixels per metre at the current zoom */
    float ppm() {
        SFPoint a = this.b(new SFVector2(0f, 0f)), b = this.b(new SFVector2(1000f, 0f));
        return Math.abs(b.X - a.X) / 1000f;
    }

    /** the world rectangle the host shows: {x0, z0, x1, z1} */
    private float[] visible() {
        SFVector2 a = this.host.B(new SFPoint(0, 0)), b = this.host.B(new SFPoint(this.host.getWidth(), this.host.getHeight()));
        return new float[]{Math.min(a.x, b.x), Math.min(a.y, b.y), Math.max(a.x, b.x), Math.max(a.y, b.y)};
    }

    /** the view has moved out of the built area (keep a third of a view as margin) */
    private boolean left() {
        if (this.builtPpm < 0f) return true;
        float[] v = this.visible();
        float mx = (v[2] - v[0]) / 3f, mz = (v[3] - v[1]) / 3f;
        return v[0] - mx < this.builtX0 || v[1] - mz < this.builtZ0 || v[2] + mx > this.builtX1 || v[3] + mz > this.builtZ1;
    }

    void rebuild() {
        try {
            for (int i = 0; i < this.comps.size(); i++) ((eqi)this.comps.get(i)).remove();
            this.comps.clear();
            this.marks.clear();
            this.builtPpm = -1f;
            if (!this.on || this.host == null) return;
            DfUiMapData d = DfUiMapData.get();
            if (d == null) {
                if (!this.polling) {
                    ((bcs)this.fvt).JP.aun().a(true, this.poll);
                    this.polling = true;
                }
                return;
            }
            // game mode map view ("[mode] map"): no world-wide layers (cities, spawns, houses); member dots stay
            int layers = DfUiMode.mapOn ? DfUiLayout.worldMapLayers & (1 << DfUiMapData.MEMBERS) : DfUiLayout.worldMapLayers;
            float ppm = this.ppm();
            float[] v = this.visible();
            float w = v[2] - v[0], h = v[3] - v[1];
            this.builtX0 = v[0] - w;
            this.builtZ0 = v[1] - h;
            this.builtX1 = v[2] + w;
            this.builtZ1 = v[3] + h;
            this.builtPpm = ppm;
            // spawn points: dots, or count badges where they crowd
            if ((layers & (1 << DfUiMapData.SPAWNS)) != 0) {
                List in = new ArrayList();
                for (int i = 0; i < d.spawns.size(); i++) {
                    DfUiMapData.Spawn s = (DfUiMapData.Spawn)d.spawns.get(i);
                    if (s.x >= this.builtX0 && s.x <= this.builtX1 && s.z >= this.builtZ0 && s.z <= this.builtZ1) in.add(s);
                }
                float[] sx = new float[in.size()], sy = new float[in.size()];
                for (int i = 0; i < in.size(); i++) {
                    DfUiMapData.Spawn s = (DfUiMapData.Spawn)in.get(i);
                    SFPoint p = this.b(new SFVector2(s.x, s.z));
                    sx[i] = p.X;
                    sy[i] = p.Y;
                }
                List groups = DfUiMapData.cluster(sx, sy, in.size(), DfUiMapData.grid(ppm), DfUiMapData.singles(ppm));
                for (int g = 0; g < groups.size(); g++) {
                    int[] idx = (int[])groups.get(g);
                    if (idx.length == 1) {
                        DfUiMapData.Spawn s = (DfUiMapData.Spawn)in.get(idx[0]);
                        int x = (int)sx[idx[0]], y = (int)sy[idx[0]];
                        this.sprite(x - 6, y - 6, 12, 12, SPAWN[Math.max(0, Math.min(7, family(s)))]);
                        this.marks.add(new Object[]{new Integer(-1), new Integer(x), new Integer(y), new Integer(7), s});
                    } else {
                        float mx = 0f, my = 0f;
                        DfUiMapData.Spawn[] list = new DfUiMapData.Spawn[idx.length];
                        for (int k = 0; k < idx.length; k++) {
                            mx += sx[idx[k]];
                            my += sy[idx[k]];
                            list[k] = (DfUiMapData.Spawn)in.get(idx[k]);
                        }
                        int x = (int)(mx / idx.length), y = (int)(my / idx.length);
                        this.sprite(x - 12, y - 12, 24, 24, CLUSTER);
                        this.text(x - 12, y - 12, 24, 24, DfAdminSkin.text(idx.length >= 100 ? 9 : 10, 700, DfUiTheme.TEXT, true), String.valueOf(idx.length));
                        this.marks.add(new Object[]{new Integer(-2), new Integer(x), new Integer(y), new Integer(12), list});
                    }
                }
            }
            // POIs, the important ones last (on top); then labels from the most important, never over each other
            List labels = new ArrayList();
            for (int o = 0; o < ORDER.length; o++) {
                int kind = ORDER[o];
                if ((layers & (1 << kind)) == 0) continue;
                int sz = POI[kind].ang.W;
                for (int i = 0; i < d.pois.size(); i++) {
                    DfUiMapData.Poi p = (DfUiMapData.Poi)d.pois.get(i);
                    if (p.kind != kind || p.x < this.builtX0 || p.x > this.builtX1 || p.z < this.builtZ0 || p.z > this.builtZ1) continue;
                    SFPoint q = this.b(new SFVector2(p.x, p.z));
                    this.sprite(q.X - sz / 2, q.Y - sz / 2, sz, sz, POI[kind]);
                    this.marks.add(new Object[]{new Integer(kind), new Integer(q.X), new Integer(q.Y), new Integer(sz / 2 + 1), p});
                    if (DfUiMapData.labelled(kind, ppm)) labels.add(new Object[]{p, q});
                }
            }
            List kept = new ArrayList();
            for (int o = ORDER.length - 1; o >= 0; o--) {
                for (int i = 0; i < labels.size(); i++) {
                    Object[] l = (Object[])labels.get(i);
                    DfUiMapData.Poi p = (DfUiMapData.Poi)l[0];
                    if (p.kind != ORDER[o]) continue;
                    SFPoint q = (SFPoint)l[1];
                    String n = name(p);
                    boolean cap = p.kind == DfUiMapData.CAPITAL;
                    int size = cap ? 13 : 11;
                    int tw = this.fvt.b(DfAdminSkin.font(size, 700), n).W + 10;
                    int th = cap ? 18 : 16;
                    int lx = q.X - tw / 2, ly = q.Y + POI[p.kind].ang.H / 2 + 1;
                    if (!DfUiMapData.free(kept, lx, ly, tw, th)) continue;
                    this.sprite(lx, ly, tw, th, LABEL_BG);
                    this.text(lx, ly, tw, th, DfAdminSkin.text(size, 700, cap ? GOLD : DfUiTheme.TEXT, true), n);
                }
            }
            // 6h: player houses (DfUiMapHouses: plots, owned, yours last = on top)
            this.housesBuilt = DfUiMapHouses.changes;
            if ((layers & (1 << DfUiMapData.HOUSES)) != 0) {
                List hs = DfUiMapHouses.all();
                for (int k = 0; k < 3; k++) {
                    for (int i = 0; i < hs.size(); i++) {
                        DfUiMapHouses.House hh = (DfUiMapHouses.House)hs.get(i);
                        if (hh.kind != k || hh.x < this.builtX0 || hh.x > this.builtX1 || hh.z < this.builtZ0 || hh.z > this.builtZ1) continue;
                        int sz = HOUSE[k].ang.W;
                        SFPoint q = this.b(new SFVector2(hh.x, hh.z));
                        this.sprite(q.X - sz / 2, q.Y - sz / 2, sz, sz, HOUSE[k]);
                        this.marks.add(new Object[]{new Integer(-3), new Integer(q.X), new Integer(q.Y), new Integer(sz / 2 + 1), hh});
                    }
                }
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiWorldMapView", "rebuild: " + t);
        }
        this.rebuildDots();                                    // 6h: member dots and the own marker over everything built here
    }

    // ---- 6h: member dots + own marker -------------------------------------------------------------------------------

    /** every frame while the map is open: dots when the feed or the zoom changed, houses when their data changed, the marker */
    void frame() {
        try {
            if (!this.on) return;
            boolean show = (DfUiLayout.worldMapLayers & (1 << DfUiMapData.MEMBERS)) != 0;
            DfUiMapDots.visible(System.currentTimeMillis());   // drops stale entries (bumps changes)
            if (DfUiMapHouses.changes != this.housesBuilt) {
                this.rebuild();                                // houses are part of the built area (this also redoes the dots)
            } else if (DfUiMapDots.changes != this.dotsBuilt || show != this.dotsShown || Math.abs(this.ppm() - this.dotsPpm) > 1e-6f) {
                this.rebuildDots();
            }
            this.updateMe(System.currentTimeMillis());
            if (this.host instanceof bfg) ((bfg)this.host).dfToggleTick();
        } catch (Throwable t) {
            dkh.c(4, "DfUiWorldMapView", "frame: " + t);
        }
    }

    void rebuildDots() {
        for (int i = 0; i < this.dotComps.size(); i++) ((eqi)this.dotComps.get(i)).remove();
        this.dotComps.clear();
        this.dotMarks.clear();
        this.dotsBuilt = DfUiMapDots.changes;
        this.dotsShown = (DfUiLayout.worldMapLayers & (1 << DfUiMapData.MEMBERS)) != 0;
        this.dotsPpm = this.ppm();
        if (this.dotsShown) {
            List vis = DfUiMapDots.visible(System.currentTimeMillis());
            this.dotsBuilt = DfUiMapDots.changes;
            for (int i = 0; i < vis.size(); i++) {
                DfUiMapDots.Dot d = (DfUiMapDots.Dot)vis.get(i);
                lzk spr = d.kind == DfUiMapDots.PARTY ? DOT_PARTY : DOT_CLAN;
                int sz = spr.ang.W;
                SFPoint q = this.b(new SFVector2(d.x, d.z));
                DfUiOverlay o = new DfUiOverlay((bcs)this.fvt, new SFPoint(q.X - sz / 2, q.Y - sz / 2), new SFSize(sz, sz), spr);
                this.c(o);
                this.dotComps.add(o);
                this.dotMarks.add(new Object[]{new Integer(q.X), new Integer(q.Y), new Integer(sz / 2 + 2), d});
            }
        }
        this.raiseMe();
    }

    /** the own marker (ring under arrow) as the last children: always drawn over every other marker */
    void raiseMe() {
        if (this.meRing != null) this.meRing.remove();
        if (this.meArrow != null) this.meArrow.remove();
        this.meRing = new DfUiOverlay((bcs)this.fvt, SFPoint.ZERO, new SFSize(RING_MIN, RING_MIN), ME_RING);
        this.meArrow = new DfUiOverlay((bcs)this.fvt, SFPoint.ZERO, new SFSize(32, 32), ME[Math.max(0, this.meFrame)]);
        this.c(this.meRing);
        this.c(this.meArrow);
        this.updateMe(System.currentTimeMillis());
    }

    /** marker position, facing frame and the pulse */
    void updateMe(long now) {
        if (this.meArrow == null) return;
        SFVector3 pos = this.cN().aHN.getPosition();
        SFPoint p = this.b(new SFVector2(pos.x, pos.z));
        float yaw = this.cN().aHN.getRotation().getY();
        float[] f = facing(yaw);
        SFPoint q = this.b(new SFVector2(pos.x + f[0] * 100f, pos.z + f[1] * 100f));
        int k = meFrame(q.X - p.X, q.Y - p.Y);
        if (k != this.meFrame) {
            this.meFrame = k;
            this.meArrow.b(ME[k]);
        }
        this.meArrow.aI(p.X - 16, p.Y - 16);
        float ph = pulsePhase(now);
        int sz = ringSize(ph);
        this.meRing.aJ(sz, sz);
        this.meRing.aI(p.X - sz / 2, p.Y - sz / 2);
        this.meRing.b(new SFColorRGBA(1f, 1f, 1f, ringAlpha(ph)));
    }

    /**
     * The world (x, z) direction the character faces for the rotation the client keeps (aHN.getRotation().getY()). It is
     * (-sin, -cos), NOT (sin, cos): the jar's minimap turns its up-pointing arrow by yaw + PI (khq.Lg), i.e. the stored yaw
     * is the back direction. The first 6h build used (sin, cos) and the arrow pointed backwards (owner, 2026-10-23).
     */
    static float[] facing(float yaw) {
        return new float[]{-(float)Math.sin(yaw), -(float)Math.cos(yaw)};
    }

    /** the arrow frame for a yaw on a north-up map (x right, z up): the same as the jar's minimap rotation yaw + PI */
    static int meFrameForYaw(float yaw) {
        float[] f = facing(yaw);
        return meFrame(Math.round(f[0] * 1000f), Math.round(-f[1] * 1000f));
    }

    /** which of the 16 arrow frames points along the screen vector (dx, dy) (y down; frame 0 = up, clockwise) */
    static int meFrame(int dx, int dy) {
        if (dx == 0 && dy == 0) return 0;
        double a = Math.atan2(dx, -dy);                        // 0 = up, clockwise positive
        int k = (int)Math.round(a / (Math.PI / 8.0));
        return ((k % 16) + 16) % 16;
    }

    static float pulsePhase(long now) {
        return (now % PULSE_MS) / (float)PULSE_MS;
    }

    static int ringSize(float ph) {
        int s = RING_MIN + (int)((RING_MAX - RING_MIN) * ph);
        return s & ~1;
    }

    static float ringAlpha(float ph) {
        return RING_ALPHA * (1f - ph);
    }

    private void sprite(int x, int y, int w, int h, lzk spr) {
        DfUiOverlay o = new DfUiOverlay((bcs)this.fvt, new SFPoint(x, y), new SFSize(w, h), spr);
        this.c(o);
        this.comps.add(o);
    }

    private void text(int x, int y, int w, int h, evp style, String t) {
        DfUiBarSettings.Txt l = new DfUiBarSettings.Txt((bcs)this.fvt, new SFPoint(x, y), new SFSize(w, h), style, t);
        this.c(l);
        this.comps.add(l);
    }

    /** a racial city is named by the region the game shows there (the minimap's title) */
    static String name(DfUiMapData.Poi p) {
        if (p.name.length() == 0) {
            try {
                String n = hsj.k(hip.bX(new SFVector3(p.x, 0f, p.z))).getDisplayName();
                p.name = n == null || n.length() == 0 ? DfUiMapData.KIND_NAMES[p.kind] : n;
            } catch (Throwable t) {
                p.name = DfUiMapData.KIND_NAMES[p.kind];
            }
        }
        return p.name;
    }

    /** the spawn point's family: the one with the highest summed chance among its monsters (game resource tree) */
    static int family(DfUiMapData.Spawn s) {
        if (s.family >= 0) return s.family;
        int[] sum = new int[DfUiMapData.FAMILY_NAMES.length];
        for (int i = 0; i < s.mobs.length; i++) sum[mobFamily(s.mobs[i])] += Math.max(1, s.chance[i]);
        int best = 0;
        for (int f = 1; f < sum.length; f++) if (sum[f] > sum[best]) best = f;
        s.family = best;
        return best;
    }

    static int mobFamily(String res) {
        Integer f = (Integer)FAMILY.get(res);
        if (f != null) return f.intValue();
        int fam = 0;
        try {
            int t = hsj.bvJ().getType(res);
            if (t > 0) {
                List path = new ArrayList();
                for (inm a = aur.gb(t); a != null && path.size() < 20; a = a.bHe()) path.add(a.bHf().toLowerCase());
                fam = DfUiMapData.family(path);
            }
        } catch (Throwable e) {
            fam = 0;
        }
        FAMILY.put(res, new Integer(fam));
        return fam;
    }

    static String mobName(String res) {
        String n = (String)DISPLAY.get(res);
        if (n != null) return n;
        try {
            int t = hsj.bvJ().getType(res);
            n = t > 0 ? aur.gb(t).aDl().h() : null;
        } catch (Throwable e) {
            n = null;
        }
        if (n == null || n.length() == 0) n = res.startsWith("r_") ? res.substring(2) : res;
        DISPLAY.put(res, n);
        return n;
    }

    // ---- hover ------------------------------------------------------------------------------------------------------------

    @Override
    protected void R(List lines) {
        super.R(lines);
        try {
            SFPoint m = this.aFW();
            Object[] dot = null;                                     // 6h: a member dot (drawn on top) wins
            int dotD = Integer.MAX_VALUE;
            for (int i = 0; i < this.dotMarks.size(); i++) {
                Object[] k = (Object[])this.dotMarks.get(i);
                int dx = ((Integer)k[0]).intValue() - m.X, dy = ((Integer)k[1]).intValue() - m.Y, r = ((Integer)k[2]).intValue();
                int dd = dx * dx + dy * dy;
                if (dd <= r * r && dd < dotD) {
                    dotD = dd;
                    dot = k;
                }
            }
            if (dot != null) {
                SFVector3 me = this.cN().aHN.getPosition();
                String[] t = DfUiMapDots.hover((DfUiMapDots.Dot)dot[3], me.x, me.z);
                lines.add(new az(this.cM().dED, "\r\n"));
                lines.add(new az(this.cM().kEC, t[0]));
                for (int i = 1; i < t.length; i++) lines.add(new az(this.cM().dED, t[i]));
                return;
            }
            Object[] best = null;
            int bestD = Integer.MAX_VALUE;
            for (int i = 0; i < this.marks.size(); i++) {
                Object[] k = (Object[])this.marks.get(i);
                int dx = ((Integer)k[1]).intValue() - m.X, dy = ((Integer)k[2]).intValue() - m.Y, r = ((Integer)k[3]).intValue() + 2;
                int dd = dx * dx + dy * dy;
                if (dd > r * r) continue;
                int kind = ((Integer)k[0]).intValue();
                if (kind >= 0 || kind == -3) dd -= 100000;               // a POI / house wins over spawns under it
                if (dd < bestD) {
                    bestD = dd;
                    best = k;
                }
            }
            if (best == null) return;
            lines.add(new az(this.cM().dED, "\r\n"));
            int kind = ((Integer)best[0]).intValue();
            if (kind >= 0) {
                DfUiMapData.Poi p = (DfUiMapData.Poi)best[4];
                lines.add(new az(this.cM().kEC, name(p)));
                String what = DfUiMapData.KIND_NAMES[p.kind];
                if (p.race >= 0) what += " (" + DfUiMapData.RACE_NAMES[p.race] + ")";
                lines.add(new az(this.cM().dED, what));
            } else if (kind == -1) {
                spawnLines(lines, (DfUiMapData.Spawn)best[4]);
            } else if (kind == -3) {
                String[] t = DfUiMapHouses.hover((DfUiMapHouses.House)best[4]);
                lines.add(new az(this.cM().kEC, t[0]));
                for (int i = 1; i < t.length; i++) lines.add(new az(this.cM().dED, t[i]));
            } else {
                DfUiMapData.Spawn[] list = (DfUiMapData.Spawn[])best[4];
                lines.add(new az(this.cM().kEC, list.length + " spawn points here"));
                Map count = new HashMap();
                List names = new ArrayList();
                int[] fams = new int[DfUiMapData.FAMILY_NAMES.length];
                for (int i = 0; i < list.length; i++) {
                    fams[family(list[i])]++;
                    for (int k = 0; k < list[i].mobs.length; k++) {
                        String n = mobName(list[i].mobs[k]);
                        Integer c = (Integer)count.get(n);
                        if (c == null) names.add(n);
                        count.put(n, new Integer(c == null ? 1 : c.intValue() + 1));
                    }
                }
                StringBuffer top = new StringBuffer();
                for (int shown = 0; shown < 4 && !names.isEmpty(); shown++) {
                    int bi = 0;
                    for (int i = 1; i < names.size(); i++) {
                        if (((Integer)count.get(names.get(i))).intValue() > ((Integer)count.get(names.get(bi))).intValue()) bi = i;
                    }
                    if (top.length() > 0) top.append(", ");
                    top.append(names.remove(bi));
                }
                if (!names.isEmpty()) top.append(" +" + names.size() + " more");
                lines.add(new az(this.cM().dED, top.toString()));
                StringBuffer fb = new StringBuffer();
                for (int shown = 0; shown < 3; shown++) {
                    int bf = -1;
                    for (int f = 0; f < fams.length; f++) if (fams[f] > 0 && (bf < 0 || fams[f] > fams[bf])) bf = f;
                    if (bf < 0) break;
                    if (fb.length() > 0) fb.append(" / ");
                    fb.append(DfUiMapData.FAMILY_NAMES[bf] + " " + fams[bf]);
                    fams[bf] = 0;
                }
                lines.add(new az(this.cM().dED, fb.toString()));
                lines.add(new az(this.cM().dED, "Zoom in (mouse wheel) to see each one"));
            }
        } catch (Throwable t) {
            dkh.c(4, "DfUiWorldMapView", "hover: " + t);
        }
    }

    private void spawnLines(List lines, DfUiMapData.Spawn s) {
        StringBuffer b = new StringBuffer();
        int n = 0;
        for (int i = 0; i < s.mobs.length; i++) {
            if (n == 4) {
                b.append(" +" + (s.mobs.length - 4) + " more");
                break;
            }
            if (b.length() > 0) b.append(", ");
            b.append(mobName(s.mobs[i]));
            if (s.chance[i] > 0 && s.chance[i] < 100) b.append(" (" + s.chance[i] + "%)");
            n++;
        }
        lines.add(new az(this.cM().kEC, b.length() == 0 ? "Spawn point" : b.toString()));
        String count = s.nMin == s.nMax ? String.valueOf(s.nMin) : s.nMin + "-" + s.nMax;
        lines.add(new az(this.cM().dED, DfUiMapData.FAMILY_NAMES[family(s)] + " - " + count + " at a time"));
        String r = DfUiMapData.respawn(s.respawnMin, s.respawnMax);
        if (r.length() > 0) lines.add(new az(this.cM().dED, "Respawn " + r + " after a kill"));
    }
}
