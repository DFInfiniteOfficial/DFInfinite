// override_ui (City Builder overhaul, 2026-10-22; owner: "City Builder UI needs major overhaul" + "too small, you have
// to scroll", "feedback to things you already clicked, maybe progress bars", "camera zoomed out further", "the building
// should start immediately"; Source/notes/ui_overhaul.md 5h, mock-ups Source/override_ui/citybuilder_mockups/).
//
// The content of the city build mode window (DfUiCityWindow, built by iet for every session state):
//   title bar  - "City Builder" + the holding's name, camera distance Near / Medium / Far (gri.dfCamFactor), close;
//   summary    - built / can build now / under construction counts, Module Building in the backpack;
//   left       - categories with built/total counts and a dot when something can be built there;
//   centre     - Map (every build spot of the holding's plan, top-down, coloured by state: built / building /
//                can build / locked; click = select + the camera flies there) or List (spots grouped by type);
//                show filters Can build / Built / Locked;
//   right      - the selected structure: icon, name, category, state, level, cost (base cost of its resource type in
//                Module Building, from the backpack - kfi's rule) vs what you carry, its needs with ticks / crosses, the
//                reason when it cannot be built, ONE Build / Upgrade button, a progress bar, Fly camera here, Next one
//                like this; under it "Your orders" (queued / sent / building 15 s / built / refused + why).
//
// Messages: identical to the jar's panels. Every action goes through the GUI's city building manager juc
// (amh.aHU) the way the old category / item panels did: the category is selected first (juc.a(grk) -> 22020), and
// once its items are in (state ITEMS) the structure's entry is activated (juc.a(gb, Build|Upgrade) or juc.c(gb) for
// View -> 22022). gri then sends the server request (18714) exactly as before.
// Orders are sent ONE AT A TIME: the server's player object (acw) drops a second request while the first one's module
// payment is still running, which is how clicks used to vanish. Each order shows "Ordered" at once, "Sent" while the
// server works, then "Building" for the 15 s rise (jfm's mover duration) or "Refused: <why>" from the reply code.
import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import spenefett.gamelogic.message.city.SFCityBuildingOperationType;
import spenefett.gui.darkfall.managers.SFManagerForCitybuilding$SESSIONSTATE;
import spenefett.gui.framework.components.controls.SFControlButton$Mode;
import spenefett.input.framework.winmsg.SFKeyModifier;
import spenefett.util.SFColorRGBA;
import spenefett.util.SFPoint;
import spenefett.util.SFRectangle;
import spenefett.util.SFSize;

public final class DfUiCityBuilder {
    static final int G = 8;
    static final int SUM_H = 40;
    static final int RAIL_W = 216;
    static final int ORD_H = 156;
    static final int ORD_MIN = 100;
    static final long RISE_MS = 15000L;           // jfm.l / m: a new structure rises out of the ground for 15 s
    static final long SENT_TIMEOUT_MS = 12000L;
    static final float[] CAM = {1.0f, 2.0f, 3.2f};
    static final String[] CAM_NAMES = {"Near", "Medium", "Far"};
    static final String DIR = "data/dev/dfdata/xml-files/server/city";

    static final lzk DOT_BUILT = new lzk(16, 16, "gui/dfui/hud/city_dot_built.dds");
    static final lzk DOT_READY = new lzk(16, 16, "gui/dfui/hud/city_dot_ready.dds");
    static final lzk DOT_BUILDING = new lzk(16, 16, "gui/dfui/hud/city_dot_building.dds");
    static final lzk DOT_LOCKED = new lzk(16, 16, "gui/dfui/hud/city_dot_locked.dds");
    static final lzk DOT_DIM = new lzk(16, 16, "gui/dfui/hud/city_dot_dim.dds");
    static final lzk SEL = new lzk(28, 28, "gui/dfui/hud/city_sel.dds");
    static final lzk RING = new lzk(256, 256, "gui/dfui/hud/city_ring.dds", true, true);
    static final lzk OKMARK = new lzk(16, 16, "gui/dfui/hud/city_ok.dds");
    static final lzk NOMARK = new lzk(16, 16, "gui/dfui/hud/city_no.dds");
    static final lzk F_TRACK = new lzk(4, 4, "gui/dfui/hud/city_flat_track.dds", true, true);
    static final lzk F_ACCENT = new lzk(4, 4, "gui/dfui/hud/city_flat_accent.dds", true, true);
    static final lzk F_OK = new lzk(4, 4, "gui/dfui/hud/city_flat_ok.dds", true, true);
    static final lzk F_GROUND = new lzk(4, 4, "gui/dfui/hud/city_flat_ground.dds", true, true);
    static final lzk F_WARNBG = new lzk(4, 4, "gui/dfui/hud/city_flat_warnbg.dds", true, true);
    static final lzk F_WARN = new lzk(4, 4, "gui/dfui/hud/city_flat_warn.dds", true, true);
    static final lzk F_BORDER = new lzk(4, 4, "gui/dfui/hud/city_flat_border.dds", true, true);

    // ---- hints (plain words, an example each) -------------------------------------------------------------------------
    static final String[] H_CAMERA = {"Camera distance",
        "How high the camera stops above a structure when you",
        "select it - e.g. Far shows the building and its",
        "neighbours. Near is the old, close view."};
    static final String[] H_MODULES = {"Module Building",
        "Every build and every upgrade costs Module Building",
        "from your backpack - e.g. a Bank 10, a Keep 50.",
        "Carry them with you when you build."};
    static final String[] H_COST = {"Cost",
        "Taken from your backpack when the server starts it -",
        "e.g. 10 for a Bank. Every level costs the same.",
        "The server checks it again when you press Build."};
    static final String[] H_NEEDS = {"Needs",
        "Structures that must stand first - e.g. the Smithy",
        "needs a Smelter. The server unlocks a spot as soon",
        "as everything it needs is built."};
    static final String[] H_ORDERS = {"Your orders",
        "Orders go to the server one at a time, in order -",
        "e.g. press Build on three houses and they go out one",
        "after another. A new building rises for 15 seconds."};
    static final String[] H_FILTER = {"Show",
        "Hide spots you do not need right now - e.g. turn off",
        "Locked and Built to see only what you can build."};
    static final String[] H_VIEW = {"Map or List",
        "Map: every spot where it stands; click one to select it.",
        "List: the same spots grouped by type - e.g. all 29",
        "wall pieces in one row with how many are built."};
    static final String[] REASONS = {"",
        "the clan vault does not have enough Module Building",
        "your clan rank may not build in this holding",
        "it is already at that level",
        "too soon after the last change",
        "the server expected another level (the list was out of date - try again)",
        "it is being built or upgraded right now",
        "the server does not know this structure",
        "your clan is not known to this holding",
        "the list was out of date - try again",
        "not enough Module Building in your backpack",
        "it is disabled - something it needs is missing",
        "an unknown server error",
        "the holding is vulnerable right now - no building until the window ends"};

    // ---- session state (kept while the window is rebuilt) -------------------------------------------------------------
    static int cat = -1;                      // category ordinal, -1 = all
    static int view = 0;                      // 0 map, 1 list
    static boolean showReady = true, showBuilt = true, showLocked = true;
    static int selElement = -1, selPlan = -1;
    static int cam = 1;
    static DfUiCityPlan plan;
    static String planCity;
    static Object lastLive;
    static int lastBuiltSeq = -1;
    static final List orders = new ArrayList();
    static int seenSeq = -1;
    static int viewElement = -1;              // camera request waiting for its category
    static int askedCat = -1;
    static long askedAt;
    static String note = "";
    static boolean follow = true;            // fly the camera to an order the server started
    /** when the player last pointed the camera somewhere himself (a spot, Fly here, a camera distance) - a started order
     *  only takes the camera when it was ordered after that, so the follow never fights the player */
    static long userCamAt;
    static boolean noteWarn;
    static long noteAt;

    static final class Order {
        int element, op, catType, state;      // state: 0 queued, 1 sent, 2 rising, 3 done, 4 refused, 5 no answer
        String name, text = "";
        long t0, tSent, tReply;
    }

    // ---- this window --------------------------------------------------------------------------------------------------
    final bcs ud;
    final DfAdminSkin sk;
    final hcz closeCb;
    DfUiCityWindow win;
    private hfa root;
    private final List chrome = new ArrayList();
    private final List hints = new ArrayList();
    private boolean dirty;
    private int seenRights = -1;          // DfUiCityRights.changes at the last build (ui_overhaul 5j: read-only for low ranks)
    private long nextSlow;
    private int modules = -1;
    private long nextBuilt;
    /** when this window opened, and whether the "couldn't refresh" note is shown (the built list stopped answering) */
    private final long opened = System.currentTimeMillis();
    private boolean stale;
    // map geometry (root coordinates) for clicks / hover
    private int mapX, mapY, mapSide;
    private float mapSc, mapCx, mapCz;
    private final List mapSpots = new ArrayList();
    // live progress bars: {att fill, Integer fullWidth, Order, dck text}
    private final List bars = new ArrayList();
    private final kii escCb = new kii() {
        public boolean cO() {
            DfUiCityBuilder.this.close();
            return true;
        }
    };

    private DfUiCityBuilder(bcs ud, hcz closeCb) {
        this.ud = ud;
        this.sk = new DfAdminSkin(ud);
        this.closeCb = closeCb;
    }

    /** iet.jT: the window for the current session state */
    static egc window(bcs ud, hcz closeCb) {
        DfUiCityBuilder b = new DfUiCityBuilder(ud, closeCb);
        int sw = ud.iqK.getWidth(), sh = ud.iqK.getHeight();
        SFSize size = new SFSize(Math.min(DfUiCityWindow.DEF_W, Math.max(640, sw - 16)), Math.min(DfUiCityWindow.DEF_H, Math.max(480, sh - 16)));
        SFPoint pos = ud.e(new SFPoint(Math.max(0, (sw - size.W) / 2), Math.max(8, (sh - size.H) / 3)), size);
        b.win = new DfUiCityWindow(ud, pos, size, b.sk.windowFrame, b);
        b.root = new hfa(ud, null, SFPoint.ZERO, b.win.bWC(), b.sk.panelWindow);   // content added once the window is up
        b.win.y(b.root);
        b.win.a(true, b.escCb, 27, SFKeyModifier.SetOfNone);
        b.root.a(true, b.escCb, 27, SFKeyModifier.SetOfNone);
        return b.win;
    }

    static int camIndex() {
        return cam;
    }

    static void setCam(int i) {
        cam = Math.max(0, Math.min(CAM.length - 1, i));
        gri.dfCamFactor = CAM[cam];
    }

    private amh cN() {
        return this.ud.cN();
    }

    void close() {
        try {
            if (this.closeCb != null) this.closeCb.w();
        } catch (Throwable t) {
            dkh.c(4, "DfUiCityBuilder", "close: " + t);
        }
    }

    // ---- lifecycle ------------------------------------------------------------------------------------------------------

    void opened() {
        gri.dfCamFactor = CAM[cam];
        if (seenSeq < 0) seenSeq = gri.dfResultSeq;
        this.build();
    }

    void closed() {
        this.bars.clear();
    }

    void relayout() {
        if (this.root != null) {
            this.root.e(this.win.bWC());
            this.build();
        }
    }

    // ---- data ------------------------------------------------------------------------------------------------------------

    static File planDir() {
        String[] c = {DIR, System.getProperty("user.dir", ".") + "/" + DIR};
        for (int i = 0; i < c.length; i++) {
            File f = new File(c[i]);
            if (f.isDirectory()) return f;
        }
        File h = DfUiMapData.homeDir(DIR);   // the client root this class was loaded from, before any SFBASE
        if (h != null) return h;
        if (System.getenv("SFBASE") != null) {
            File f = new File(System.getenv("SFBASE") + "/" + DIR);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    /** the plan and the server's list -> plan.spots (true if anything changed) */
    private boolean refreshData() {
        String city = gri.dfCity == null ? "" : gri.dfCity;
        boolean changed = false;
        if (plan == null || planCity == null || !planCity.equalsIgnoreCase(city)) {
            plan = DfUiCityPlan.load(planDir(), city);
            if (plan == null) {
                plan = new DfUiCityPlan();
                plan.city = city;
            }
            planCity = city;
            lastLive = null;
            selElement = -1;
            selPlan = -1;
            changed = true;
            dkh.c(3, "DfUiCityBuilder", "holding " + city + ": " + (plan.fromFile ? plan.spots.size() + " spots in the plan" : "no plan file, server list only"));
        }
        log[] live = gri.dfList();
        if (gri.dfBuiltSeq != lastBuiltSeq) {                         // a new built-elements answer: merge again
            lastBuiltSeq = gri.dfBuiltSeq;
            lastLive = null;
        }
        if (live != null && live != lastLive) {
            int n = live.length;
            int[] c = new int[n], el = new int[n], ty = new int[n], lv = new int[n], mx = new int[n];
            String[] nm = new String[n];
            float[] x = new float[n], z = new float[n];
            for (int i = 0; i < n; i++) {
                log l = live[i];
                c[i] = l.aF;
                el[i] = l.kIe;
                ty[i] = l.ResourceType;
                lv[i] = l.dvo;
                mx[i] = l.dvl;
                nm[i] = typeName(l.ResourceType);
                x[i] = l.Position == null ? 0f : l.Position.x;
                z[i] = l.Position == null ? 0f : l.Position.z;
            }
            plan.merge(c, el, ty, nm, lv, mx, x, z);
            kbx[] built = gri.dfBuilt;
            if (built != null) {                                     // 18705: every built element, maxed ones too
                String[] bn = new String[built.length];
                int[] bl = new int[built.length], bc = new int[built.length];
                boolean[] be = new boolean[built.length];
                float[] bh = new float[built.length], bm = new float[built.length];
                for (int i = 0; i < built.length; i++) {
                    bn[i] = typeName(built[i].ResourceType);
                    bl[i] = built[i].dvo;
                    bc[i] = built[i].aF;
                    be[i] = built[i].Enabled;
                    bh[i] = built[i].jYX;
                    bm[i] = built[i].jYW;
                }
                plan.applyBuilt(bn, bl, bc, be, bh, bm);
            } else {
                plan.inferMaxed();                                   // until the answer is in: not offered + needs met = built
            }
            if (!plan.fromFile) {
                log ctr = gri.dfCenter();
                if (ctr != null && ctr.Position != null) {
                    plan.cx = ctr.Position.x;
                    plan.cz = ctr.Position.z;
                }
                plan.radius = plan.extent();
            }
            lastLive = live;
            changed = true;
        }
        return changed;
    }

    private static String aerialFor;
    private static lzk aerialSprite;

    /** gui/dfui/citybuilder/<slug>.dds (Source/tools/citybuilder_maps.py) when it exists for a holding with a plan file */
    static lzk aerial() {
        if (plan == null || !plan.fromFile || plan.city.length() == 0) return null;
        String slug = DfUiCityPlan.slug(plan.city);
        if (slug.equals(aerialFor)) return aerialSprite;
        aerialFor = slug;
        aerialSprite = null;
        File dir = planDir();
        if (dir != null) {
            File dfdata = dir.getParentFile().getParentFile().getParentFile();
            File f = new File(dfdata, "texture/dds/gui/dfui/citybuilder/" + slug + ".dds");
            if (f.isFile()) aerialSprite = new lzk(256, 256, "gui/dfui/citybuilder/" + slug + ".dds", true, true);
        }
        dkh.c(3, "DfUiCityBuilder", "aerial picture for " + plan.city + ": " + (aerialSprite != null ? "gui/dfui/citybuilder/" + slug + ".dds" : "none"));
        return aerialSprite;
    }

    static String typeName(int type) {
        try {
            String n = hsj.bvJ().getName(type);
            return n == null ? "" : n;
        } catch (Throwable t) {
            return "";
        }
    }

    static int typeOf(DfUiCityPlan.Spot s) {
        if (s.type > 0) return s.type;
        try {
            return hsj.bvJ().getType(s.res);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** kfi's price: the base cost of the structure's resource type, in Module Building (every level the same) */
    static int cost(DfUiCityPlan.Spot s) {
        try {
            fcv f = hsj.bvJ().pi(typeOf(s));
            if (f instanceof cex) return (int)((cex)f).acZ();
        } catch (Throwable t) {
            // unknown type
        }
        return -1;
    }

    /** Module Building in the backpack (every stack), as lto counts item stacks */
    private int carried() {
        try {
            Collection all = lxw.a(this.cN().aHN.kNU.arS(), aur.gb(lft.lfe));
            int n = 0;
            for (Iterator it = all.iterator(); it.hasNext();) {
                Object o = it.next();
                if (o instanceof clk) n += ((clk)o).eo();
            }
            return n;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** gri's category item type for an ordinal (0 is filed under 2, as gri does) */
    static int catType(int ordinal) {
        try {
            int o = ordinal == 0 ? 2 : ordinal;
            int t = hsj.bvJ().getType("r_Clan City Category_" + o);
            return t > 0 ? t : hsj.bvJ().getType("r_Clan City Category_unknown");
        } catch (Throwable t) {
            return -1;
        }
    }

    private DfUiCityPlan.Spot selected() {
        if (plan == null) return null;
        List l = plan.spots;
        for (int i = 0; i < l.size(); i++) {
            DfUiCityPlan.Spot s = (DfUiCityPlan.Spot)l.get(i);
            if (selElement >= 0 ? s.element == selElement : selPlan >= 0 && s.plan == selPlan) return s;
        }
        // default: the first one that can be built in the category, else the first one
        DfUiCityPlan.Spot first = null;
        for (int i = 0; i < l.size(); i++) {
            DfUiCityPlan.Spot s = (DfUiCityPlan.Spot)l.get(i);
            if (cat >= 0 && s.cat != cat) continue;
            if (first == null) first = s;
            if (s.state == DfUiCityPlan.ST_READY) {
                first = s;
                break;
            }
        }
        if (first != null) {
            selElement = first.element;
            selPlan = first.plan;
        }
        return first;
    }

    private Order orderOf(DfUiCityPlan.Spot s) {
        if (s == null || s.element < 0) return null;
        for (int i = orders.size() - 1; i >= 0; i--) {
            Order o = (Order)orders.get(i);
            if (o.element == s.element) return o;
        }
        return null;
    }

    /** the state shown: an open order overrides the server's (ordered / sent -> Ordered, rising -> Building) */
    private int shownState(DfUiCityPlan.Spot s) {
        Order o = this.orderOf(s);
        if (o != null && (o.state == 0 || o.state == 1)) return DfUiCityPlan.ST_ORDERED;
        if (o != null && o.state == 2) return DfUiCityPlan.ST_BUILDING;
        return s.state;
    }

    // ---- frame tick: replies, the order queue, progress bars ------------------------------------------------------------

    void tick() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        if (seenSeq != gri.dfResultSeq) {
            seenSeq = gri.dfResultSeq;
            changed |= this.reply(now);
        }
        for (int i = 0; i < orders.size(); i++) {
            Order o = (Order)orders.get(i);
            if (o.state == 2 && now - o.tReply >= RISE_MS) {
                o.state = 3;
                o.text = "built " + clock(now);
                changed = true;
            } else if (o.state == 1 && now - o.tSent > SENT_TIMEOUT_MS) {
                o.state = 5;
                o.text = "no answer - try again";
                this.say(o.name + ": the server did not answer. Press Build again.", true);
                changed = true;
            }
        }
        changed |= this.pump(now);
        if (seenRights != DfUiCityRights.changes) {                   // the server's "[citybuild] status" (opening / a refusal)
            seenRights = DfUiCityRights.changes;
            changed = true;
        }
        if (now >= this.nextSlow) {
            this.nextSlow = now + 250L;
            changed |= this.refreshData();
            if (now >= this.nextBuilt) {                               // the built elements every 10 s while open (clan mates)
                this.nextBuilt = now + 10000L;                    // the holdings agent: not faster than every 10 s
                gri.dfRequestBuilt();
            }
            boolean st = staleBuilt(gri.dfBuiltAskedAt, gri.dfBuiltAnsweredAt, this.opened);
            if (st != this.stale) {
                this.stale = st;
                changed = true;
            }
            int m = this.carried();
            if (m != this.modules) {
                this.modules = m;
                changed = true;
            }
        }
        if (changed || this.dirty) {
            this.dirty = false;
            this.build();
        } else {
            this.updateBars(now);
        }
    }

    /** the server answered (gri counted an 18695 reply): settle the order that was out */
    private boolean reply(long now) {
        Order o = null;
        for (int i = 0; i < orders.size(); i++) {
            Order q = (Order)orders.get(i);
            if (q.state == 1 && (gri.dfLastElement < 0 || q.element == gri.dfLastElement)) o = q;
        }
        if (o == null) return true;
        int r = gri.dfLastResult;
        o.tReply = now;
        if (r == 0) {
            this.nextBuilt = Math.min(this.nextBuilt, now + 16000L);    // the built list again once the rise is over
            if (o.op == 1) {
                o.state = 2;
                o.text = "building";
                this.say(o.name + ": the server started it - it rises for 15 seconds.", false);
            } else {
                o.state = 3;
                o.text = "upgraded " + clock(now);
                this.say(o.name + ": upgraded.", false);
            }
            if (follow && o.t0 >= userCamAt) viewElement = o.element;      // watch it rise: the newest started order
        } else {
            o.state = 4;
            String why = r > 0 && r < REASONS.length ? REASONS[r] : "code " + r;
            if (r == 4 && gri.dfLastWait > 0f) why = why + " - wait " + (int)Math.ceil(gri.dfLastWait) + " s";
            o.text = "refused";
            this.say(o.name + " was refused: " + why + ".", true);
        }
        return true;
    }

    /** send the next queued order / the camera request once its category's items are in (the old panels' order) */
    private boolean pump(long now) {
        juc j = this.cN().aHU;
        if (j.bUU() == SFManagerForCitybuilding$SESSIONSTATE.INACTIVE) return false;
        Order out = null, next = null;
        for (int i = 0; i < orders.size(); i++) {
            Order o = (Order)orders.get(i);
            if (o.state == 1) out = o;
            if (o.state == 0 && next == null) next = o;
        }
        if (out == null && next != null) {
            if (this.ensureCategory(j, next.catType, now)) {
                gb e = this.entry(j, next.element);
                SFCityBuildingOperationType op = next.op == 1 ? SFCityBuildingOperationType.Build : SFCityBuildingOperationType.Upgrade;
                if (e == null || !e.kt.contains(op)) {
                    next.state = 4;
                    next.text = "not offered";
                    this.say(next.name + ": the server does not offer " + (next.op == 1 ? "building" : "upgrading") + " it right now.", true);
                } else {
                    j.a(e, op);                                       // 22022 -> gri -> 18714 (the jar's request)
                    next.state = 1;
                    next.tSent = now;
                    next.text = "sent";
                    dkh.c(3, "DfUiCityBuilder", "order sent: " + (next.op == 1 ? "Build " : "Upgrade ") + next.name + " (element " + next.element + ")");
                }
                return true;
            }
            if (now - next.t0 > SENT_TIMEOUT_MS) {
                next.state = 5;
                next.text = "no answer - try again";
                this.say(next.name + ": its category did not open. Try again.", true);
                return true;
            }
        }
        if (viewElement >= 0) {
            DfUiCityPlan.Spot s = this.byElement(viewElement);
            if (s == null) {
                viewElement = -1;
            } else if (this.ensureCategory(j, catType(s.cat), now)) {
                gb e = this.entry(j, viewElement);
                if (e != null) j.c(e);                                // 22022 View -> gri.xd: the camera flies there
                viewElement = -1;
            }
        }
        return false;
    }

    /** true when juc shows the items of this category; else asks for it (22020), at most every 1.5 s */
    private boolean ensureCategory(juc j, int catType, long now) {
        grk cur = juc.e(j);
        if (j.bUU() == SFManagerForCitybuilding$SESSIONSTATE.ITEMS && cur != null && cur.fqV.Type == catType) return true;
        if (askedCat == catType && now - askedAt < 1500L) return false;
        List cats = j.bUV();
        for (int i = 0; i < cats.size(); i++) {
            grk g = (grk)cats.get(i);
            if (g.fqV.Type == catType) {
                j.a(g);
                askedCat = catType;
                askedAt = now;
                return false;
            }
        }
        askedCat = catType;
        askedAt = now;
        return false;
    }

    private gb entry(juc j, int element) {
        List l = j.bUW();
        for (int i = 0; i < l.size(); i++) {
            gb e = (gb)l.get(i);
            if (e.kq == element) return e;
        }
        return null;
    }

    private DfUiCityPlan.Spot byElement(int element) {
        if (plan == null) return null;
        for (int i = 0; i < plan.spots.size(); i++) {
            DfUiCityPlan.Spot s = (DfUiCityPlan.Spot)plan.spots.get(i);
            if (s.element == element) return s;
        }
        return null;
    }

    static String clock(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY), m = c.get(java.util.Calendar.MINUTE);
        return (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
    }

    private void say(String text, boolean warn) {
        note = text;
        noteWarn = warn;
        noteAt = System.currentTimeMillis();
        dkh.c(3, "DfUiCityBuilder", text);
    }

    // ---- actions ---------------------------------------------------------------------------------------------------------

    void act(int kind, int arg) {
        DfUiCityPlan.Spot s = this.selected();
        switch (kind) {
            case 0: this.close(); return;
            case 1: setCam(arg); userCamAt = System.currentTimeMillis(); if (s != null && s.element >= 0) viewElement = s.element; break;
            case 2: cat = arg; selElement = -1; selPlan = -1; this.selected(); break;
            case 3: view = arg; break;
            case 4: if (arg == 0) showReady = !showReady; else if (arg == 1) showBuilt = !showBuilt; else showLocked = !showLocked; break;
            case 5:                                                 // Build / Upgrade
                if (s == null || s.element < 0) break;
                if (DfUiCityRights.viewOnly()) {                       // ui_overhaul 5j: read-only for this rank
                    this.say(DfUiCityRights.why(), true);
                    break;
                }
                Order had = this.orderOf(s);
                if (had != null && had.state <= 2) {
                    this.say(s.title() + " is already " + (had.state == 0 ? "in the queue" : had.state == 1 ? "with the server" : "being built") + ".", false);
                    break;
                }
                Order o = new Order();
                o.element = s.element;
                o.op = s.level < 0 ? 1 : 2;
                o.catType = catType(s.cat);
                o.name = s.title();
                o.t0 = System.currentTimeMillis();
                o.text = "ordered";
                orders.add(o);
                while (orders.size() > 30) orders.remove(0);
                this.say((o.op == 1 ? "Build " : "Upgrade ") + o.name + ": ordered" + (this.queued() > 1 ? " - " + (this.queued() - 1) + " ahead of it." : "."), false);
                break;
            case 6: if (s != null && s.element >= 0) { viewElement = s.element; userCamAt = System.currentTimeMillis(); } break;   // fly here
            case 7: this.nextLike(s); break;
            case 8: this.selectGroup(arg); break;
            case 9: break;                                                                  // "?": hover shows it
            default: return;
        }
        this.dirty = true;                       // rebuilt on the next frame, never inside the pressed button's callback
    }

    private int queued() {
        int n = 0;
        for (int i = 0; i < orders.size(); i++) if (((Order)orders.get(i)).state <= 1) n++;
        return n;
    }

    private void select(DfUiCityPlan.Spot s, boolean fly) {
        if (s == null) return;
        selElement = s.element;
        selPlan = s.plan;
        if (fly && s.element >= 0) {
            viewElement = s.element;
            userCamAt = System.currentTimeMillis();
        }
    }

    private void nextLike(DfUiCityPlan.Spot s) {
        if (s == null) return;
        List same = new ArrayList();
        for (int i = 0; i < plan.spots.size(); i++) {
            DfUiCityPlan.Spot q = (DfUiCityPlan.Spot)plan.spots.get(i);
            if (q.name.equals(s.name) && q.cat == s.cat) same.add(q);
        }
        int at = same.indexOf(s);
        for (int k = 1; k <= same.size(); k++) {
            DfUiCityPlan.Spot q = (DfUiCityPlan.Spot)same.get((at + k) % same.size());
            if (q.state == DfUiCityPlan.ST_READY || k == same.size()) {
                this.select(q, true);
                return;
            }
        }
    }

    private void selectGroup(int index) {
        List g = plan.groups(cat);
        if (index < 0 || index >= g.size()) return;
        List l = (List)g.get(index);
        DfUiCityPlan.Spot pick = (DfUiCityPlan.Spot)l.get(0);
        for (int i = 0; i < l.size(); i++) {
            if (((DfUiCityPlan.Spot)l.get(i)).state == DfUiCityPlan.ST_READY) {
                pick = (DfUiCityPlan.Spot)l.get(i);
                break;
            }
        }
        this.select(pick, true);
    }

    /** a press on the map (root coordinates): the nearest shown spot within 12 px */
    void mapClick(SFPoint p) {
        DfUiCityPlan.Spot best = this.spotAt(p.X, p.Y);
        if (best != null) {
            this.select(best, true);
            this.dirty = true;
        }
    }

    private DfUiCityPlan.Spot spotAt(int x, int y) {
        DfUiCityPlan.Spot best = null;
        int bd = 12 * 12;
        for (int i = 0; i < this.mapSpots.size(); i++) {
            Object[] e = (Object[])this.mapSpots.get(i);
            int dx = ((Integer)e[1]).intValue() - x, dy = ((Integer)e[2]).intValue() - y;
            int d = dx * dx + dy * dy;
            if (d < bd) {
                bd = d;
                best = (DfUiCityPlan.Spot)e[0];
            }
        }
        return best;
    }

    /** hover: a hint control, or a spot on the map */
    String[] hintAt(DfUiCityWindow w, SFPoint p) {
        for (int i = 0; i + 1 < this.hints.size(); i += 2) {
            eqi c = (eqi)this.hints.get(i);
            try {
                if (c.isInitialized() && c.contains(c.b(w, p))) return (String[])this.hints.get(i + 1);
            } catch (Throwable t) {
                // stale control
            }
        }
        if (this.root != null && view == 0) {
            SFPoint r = this.root.b(w, p);
            DfUiCityPlan.Spot s = this.spotAt(r.X, r.Y);
            if (s != null) {
                int st = this.shownState(s);
                int c = cost(s);
                String l2 = DfUiCityPlan.ST_NAMES[st] + (st == DfUiCityPlan.ST_BUILT ? ", level " + (s.level + 1) + (s.max > s.level ? " of " + (s.max + 1) : "") : "")
                        + (c >= 0 ? "  -  " + c + " modules" : "");
                String l3 = st == DfUiCityPlan.ST_LOCKED ? DfUiCityPlan.reason(s) : "Click to select it; the camera flies there.";
                return new String[]{s.title() + " (" + DfUiCityPlan.catName(s.cat) + ")", l2, l3};
            }
        }
        return null;
    }

    // ---- building the content -----------------------------------------------------------------------------------------

    private void clear() {
        this.hints.clear();
        this.bars.clear();
        this.mapSpots.clear();
        for (int i = 0; i < this.chrome.size(); i++) {
            try {
                ((eqi)this.chrome.get(i)).remove();
            } catch (Throwable t) {
                // already gone
            }
        }
        this.chrome.clear();
        List kids = new ArrayList(this.root.yk());
        for (int i = 0; i < kids.size(); i++) {
            try {
                ((eqi)kids.get(i)).remove();
            } catch (Throwable t) {
                // already gone
            }
        }
    }

    void build() {
        if (this.root == null || this.win == null) return;
        try {
            this.refreshData();
            if (this.modules < 0) this.modules = this.carried();
            this.clear();
            SFSize client = this.win.bWC();
            int cw = client.W, ch = client.H;
            // an opaque body: nothing of the world shows through between the panels
            this.root.c(new ids(this.ud, null, SFPoint.ZERO, client, this.sk.flatWindow));
            this.titleBar();
            DfUiCityPlan.Spot s = this.selected();
            // summary strip
            int[] all = plan.counts(-1);
            int busy = 0;
            for (int i = 0; i < orders.size(); i++) if (((Order)orders.get(i)).state <= 2) busy++;
            ids strip = new ids(this.ud, null, SFPoint.ZERO, new SFSize(cw, SUM_H), this.sk.flatBar);
            this.root.c(strip);
            String mod = "Modules in your backpack: " + (this.modules < 0 ? "?" : fmt(this.modules));
            int mw = this.textW(mod, 13, 600);
            int modX = cw - 16 - 22 - 8 - mw;
            int x = RAIL_W + 16;
            String[] chips = {all[1] + " / " + all[0] + " built", all[2] + " can be built now", busy > 0 ? busy + " in your orders" : null};
            SFColorRGBA[] cols = {DfUiTheme.OK, DfUiTheme.ACCENT, DfUiTheme.TEXT_ACCENT};
            if (DfUiCityRights.viewOnly()) {                             // ui_overhaul 5j: the rank may only look
                chips = new String[]{"View only - " + DfUiCityRights.rule() + " can build", all[1] + " / " + all[0] + " built", null};
                cols = new SFColorRGBA[]{DfUiTheme.WARN, DfUiTheme.OK, DfUiTheme.TEXT_ACCENT};
            }
            for (int i = 0; i < chips.length; i++) {
                if (chips[i] == null) continue;
                int need = this.textW(chips[i], 12, 700) + 16;
                if (x + need > modX - 40) break;                         // never under the module count
                x += this.chip(strip, x, 9, chips[i], cols[i]) + 8;
            }
            this.text(strip, modX, 0, mw + 4, SUM_H, DfAdminSkin.text(13, 600, DfUiTheme.TEXT, false), mod);
            this.icon(strip, modX - 30, 8, 24, aur.gb(lft.lfe));
            this.q(strip, cw - 16 - 22, 9, H_MODULES);
            this.rail(ch);
            int rightW = Math.max(320, Math.min(400, cw * 30 / 100));
            int rx = cw - rightW - 16;
            int cx = RAIL_W + 16, cwid = rx - 16 - cx;
            this.centre(cx, SUM_H + 12, cwid, ch - SUM_H - 12 - 12);
            if (!gri.dfManaging() && plan.spots.isEmpty()) {
                this.label(this.root, cx, SUM_H + 60, cwid, 24, this.sk.subheading, "Waiting for the holding's list from the server...");
            }
            int ordH = Math.max(ORD_MIN, Math.min(ORD_H, ch - SUM_H - 36 - 440));   // the details card keeps 440 px when it can
            int detH = ch - SUM_H - 12 - ordH - 12 - 12;
            if (s != null) this.details(rx, SUM_H + 12, rightW, detH, s);
            this.ordersCard(rx, ch - ordH - 12, rightW, ordH);
            this.updateBars(System.currentTimeMillis());
        } catch (Throwable t) {
            dkh.c(4, "DfUiCityBuilder", "build: " + t);
        }
    }

    /** a button's width for its text (the card button style pads 12 px each side) */
    private int btnW(String t, int size) {
        return this.textW(t, size, 700) + 30;
    }

    private void titleBar() {
        int e = DfAdminSkinData.WINDOW_EDGE, barH = DfAdminSkinData.TITLE_BAR_H, w = this.win.getWidth();
        int tw = this.textW("City Builder", 18, 700);
        this.chrome.add(this.label(this.win, e + G, 0, tw + 8, barH, this.sk.title, "City Builder"));
        // camera buttons from the right: close, "?", Far, Medium, Near, "Camera"
        int bx = w - e - G - 24 - 8 - 22 - 6;
        int[] bw = new int[CAM.length];
        for (int i = 0; i < CAM.length; i++) bw[i] = this.btnW(CAM_NAMES[i], 13);
        int total = 0;
        for (int i = 0; i < CAM.length; i++) total += bw[i] + 4;
        int x0 = bx - total;
        int lw = this.textW("Camera", 12, 600);
        int cityX = e + G + tw + 14;
        int cityW = Math.max(0, x0 - lw - 12 - cityX);
        if (plan != null && plan.city.length() > 0 && cityW > 40) {
            this.chrome.add(this.label(this.win, cityX, 2, cityW, barH, DfAdminSkin.text(15, 600, DfUiTheme.TEXT_DIM, false), this.fit(plan.city, cityW, 15)));
        }
        this.chrome.add(this.label(this.win, x0 - lw - 8, 0, lw + 4, barH, DfAdminSkin.text(12, 600, DfUiTheme.TEXT_DIM, false), "Camera"));
        int x = x0;
        for (int i = 0; i < CAM.length; i++) {
            bua b = this.button(this.win, x, (barH - 26) / 2, bw[i], 26, i == cam ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, CAM_NAMES[i], new Act(1, i));
            this.chrome.add(b);
            this.hint(b, H_CAMERA);
            x += bw[i] + 4;
        }
        this.chrome.add(this.q(this.win, bx + 2, (barH - 22) / 2, H_CAMERA));
        this.chrome.add(this.iconButton(this.win, w - e - G - 24, (barH - 24) / 2, this.sk.iconClose, new Act(0, 0)));
    }

    private void rail(int ch) {
        ids rail = new ids(this.ud, null, new SFPoint(0, SUM_H), new SFSize(RAIL_W, ch - SUM_H), this.sk.flatRail);
        this.root.c(rail);
        List rows = new ArrayList();
        rows.add(new Integer(-1));
        for (int i = 0; i < DfUiCityPlan.CAT_ORDER.length; i++) {
            if (plan.counts(DfUiCityPlan.CAT_ORDER[i])[0] > 0) rows.add(new Integer(DfUiCityPlan.CAT_ORDER[i]));
        }
        int rh = Math.min(34, Math.max(24, (ch - SUM_H - 24) / Math.max(1, rows.size())));
        int y = 12;
        for (int i = 0; i < rows.size(); i++) {
            int c = ((Integer)rows.get(i)).intValue();
            int[] n = plan.counts(c);
            boolean on = c == cat;
            this.button(rail, 8, y, RAIL_W - 16, rh - 4, on ? this.sk.btnNavActive : this.sk.btnNav, "", new Act(2, c));
            int tx = 16;
            if (c >= 0) {
                try {
                    this.icon(rail, 14, y + (rh - 4 - 20) / 2, 20, aur.gb(catType(c)));
                } catch (Throwable t) {
                    // no category icon
                }
                tx = 40;
            }
            String count = n[1] + "/" + n[0];
            int cw = this.textW(count, 12, 400) + 4;
            int dot = n[2] > 0 ? 16 : 0;
            int nameW = RAIL_W - 16 - tx - cw - dot - 6;
            String name = c < 0 ? "All structures" : DfUiCityPlan.catName(c);
            this.text(rail, tx, y, nameW, rh - 4, on ? this.sk.navActiveText : this.sk.navText, this.fit(name, nameW, 15));
            this.text(rail, RAIL_W - 14 - cw, y, cw, rh - 4, DfAdminSkin.text(12, 400, DfUiTheme.TEXT_DIM, false), count);
            if (n[2] > 0) this.sprite(rail, RAIL_W - 14 - cw - 16, y + (rh - 4 - 12) / 2, 12, 12, DOT_READY);
            y += rh;
        }
    }

    /** the Map / List tabs and the filters (one row when they fit, else the filters get their own row) */
    private void centre(int x, int y, int w, int h) {
        int t1 = this.btnW("Map", 12), t2 = this.btnW("List", 12);
        this.button(this.root, x, y, t1, 26, view == 0 ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "Map", new Act(3, 0));
        bua lb = this.button(this.root, x + t1 + 4, y, t2, 26, view == 1 ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "List", new Act(3, 1));
        this.hint(lb, H_VIEW);
        String[] fl = {"Can build", "Built", "Locked"};
        boolean[] on = {showReady, showBuilt, showLocked};
        int[] fw = new int[3];
        int total = 26;
        for (int i = 0; i < 3; i++) {
            fw[i] = this.btnW(fl[i], 12);
            total += fw[i] + 4;
        }
        boolean wide = t1 + t2 + 4 + 16 + total <= w;
        int fx = wide ? x + w - total : x;
        int fy = wide ? y : y + 32;
        for (int i = 0; i < 3; i++) {
            bua b = this.button(this.root, fx, fy, fw[i], 26, on[i] ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, fl[i], new Act(4, i));
            this.hint(b, H_FILTER);
            fx += fw[i] + 4;
        }
        this.q(this.root, fx, fy + 2, H_FILTER);
        int top = wide ? 36 : 68;
        if (view == 0) this.map(x, y + top, w, h - top);
        else this.list(x, y + top, w, h - top);
    }

    // ---- the map ---------------------------------------------------------------------------------------------------------

    final class MapPanel
    extends hfa {
        MapPanel(SFPoint pos, SFSize size) {
            super(DfUiCityBuilder.this.ud, null, pos, size, DfUiCityBuilder.this.sk.panelTransparent);
        }

        @Override
        protected void G() {
            super.G();
            try {
                DfUiCityBuilder.this.mapClick(DfUiCityBuilder.this.root.b(this, this.aFW()));
            } catch (Throwable t) {
                dkh.c(4, "DfUiCityBuilder", "map click: " + t);
            }
        }
    }

    static final int LEGEND_H = 46;            // the legend row + the hint row under the map

    /**
     * The map fills its whole area with an opaque ground; the holding's square picture (or the plain ground) sits in the
     * middle at the largest size that fits, keeping its aspect; the legend and the hint get their own rows below it.
     */
    private void map(int x, int y, int w, int h) {
        int areaH = Math.max(120, h - LEGEND_H);
        int side = Math.max(120, Math.min(w, areaH));
        int ox = (w - side) / 2, oy = (areaH - side) / 2;              // the square centred in its area
        this.mapX = x + ox;
        this.mapY = y + oy;
        this.mapSide = side;
        MapPanel mp = new MapPanel(new SFPoint(x, y), new SFSize(w, areaH));
        this.root.c(mp);
        this.sprite(mp, 0, 0, w, areaH, F_GROUND);
        lzk aerial = aerial();
        float sc;
        if (aerial != null) {                                    // the game's world map around the holding (2 m / px)
            this.sprite(mp, ox, oy, side, side, aerial);
            sc = (side / 2f) / DfUiCityPlan.mapHalf(plan.extent());
        } else {
            sc = (side / 2f - 14f) / (plan.extent() * 1.08f);
        }
        this.mapSc = sc;
        this.mapCx = plan.cx;
        this.mapCz = plan.cz;
        int r = (int)(plan.radius * sc);
        if (r > 8 && r < side) this.sprite(mp, ox + side / 2 - r, oy + side / 2 - r, 2 * r, 2 * r, RING);
        int[] lens = {10, 20, 25, 50, 100, 200};
        int len = lens[0];
        for (int i = 0; i < lens.length; i++) if (lens[i] * sc <= side / 4f) len = lens[i];
        int bl = Math.max(8, (int)(len * sc));
        this.sprite(mp, ox + 12, oy + side - 16, bl, 2, F_BORDER);
        this.text(mp, ox + 16 + bl, oy + side - 26, 60, 20, DfAdminSkin.text(11, 600, DfUiTheme.TEXT, false), len + " m");
        DfUiCityPlan.Spot sel = this.selected();
        int[] order = {DfUiCityPlan.ST_LOCKED, DfUiCityPlan.ST_READY, DfUiCityPlan.ST_BUILT, DfUiCityPlan.ST_ORDERED, DfUiCityPlan.ST_BUILDING};
        for (int pass = 0; pass < order.length; pass++) {
            for (int i = 0; i < plan.spots.size(); i++) {
                DfUiCityPlan.Spot s = (DfUiCityPlan.Spot)plan.spots.get(i);
                int st = this.shownState(s);
                if (st != order[pass]) continue;
                if (st == DfUiCityPlan.ST_READY && !showReady || st == DfUiCityPlan.ST_BUILT && !showBuilt || st == DfUiCityPlan.ST_LOCKED && !showLocked) continue;
                int px = ox + side / 2 + (int)((s.x - plan.cx) * sc), py = oy + side / 2 - (int)((s.z - plan.cz) * sc);
                if (px < 4 || py < 4 || px > w - 4 || py > areaH - 4) continue;
                boolean other = cat >= 0 && s.cat != cat;
                lzk dot = other ? DOT_DIM : st == DfUiCityPlan.ST_BUILT ? DOT_BUILT : st == DfUiCityPlan.ST_READY ? DOT_READY
                        : st == DfUiCityPlan.ST_LOCKED ? DOT_LOCKED : DOT_BUILDING;
                this.sprite(mp, px - 8, py - 8, 16, 16, dot);
                if (!other) this.mapSpots.add(new Object[]{s, new Integer(x + px), new Integer(y + py)});
            }
        }
        if (sel != null && (cat < 0 || sel.cat == cat)) {
            int px = ox + side / 2 + (int)((sel.x - plan.cx) * sc), py = oy + side / 2 - (int)((sel.z - plan.cz) * sc);
            this.sprite(mp, px - 14, py - 14, 28, 28, SEL);
            String t = sel.title();
            int tw = this.textW(t, 12, 700) + 16;
            int lx = Math.max(4, Math.min(w - tw - 4, px - tw / 2));
            int ly = py - 40 > 4 ? py - 40 : py + 18;
            this.sprite(mp, lx, ly, tw, 22, F_TRACK);
            this.text(mp, lx + 8, ly, tw, 22, DfAdminSkin.text(12, 700, DfUiTheme.TEXT, false), t);
        }
        // legend row, then the hint row (both below the map, never over it)
        int ly = y + areaH + 4;
        int lx = x;
        lzk[] d = {DOT_BUILT, DOT_BUILDING, DOT_READY, DOT_LOCKED};
        String[] t = {"Built", "Building", "Can build", "Locked"};
        for (int i = 0; i < 4; i++) {
            int tw = this.textW(t[i], 12, 400);
            if (lx + 20 + tw > x + w) break;
            this.sprite(this.root, lx, ly + 2, 16, 16, d[i]);
            this.text(this.root, lx + 20, ly, tw + 6, 20, DfAdminSkin.text(12, 400, DfUiTheme.TEXT_DIM, false), t[i]);
            lx += 20 + tw + 16;
        }
        if (this.stale) {                                            // the built list stopped answering (big city / lag)
            String n = "Couldn't refresh the built list - showing the last known state, still trying";
            this.text(this.root, x, ly + 22, w, 20, DfAdminSkin.text(12, 600, DfUiTheme.WARN, false),
                    this.fit(this.textW(n, 12, 600) <= w ? n : "Couldn't refresh - still trying", w, 12));
            return;
        }
        String hint = this.textW("Click a spot to select it - the camera flies there", 12, 400) <= w ? "Click a spot to select it - the camera flies there" : "Click a spot: the camera flies there";
        this.text(this.root, x, ly + 22, w, 20, DfAdminSkin.text(12, 400, DfUiTheme.TEXT_DIM, false), this.fit(hint, w, 12));
    }

    // ---- the list (spots grouped by type) -------------------------------------------------------------------------------

    private void list(int x, int y, int w, int h) {
        List groups = plan.groups(cat);
        int cols = w >= 520 ? 2 : 1;
        int colw = (w - (cols - 1) * 8) / cols;
        int rowH = 42;
        int fit = Math.max(1, (h - 24) / (rowH + 4)) * cols;
        DfUiCityPlan.Spot sel = this.selected();
        int shown = 0;
        for (int i = 0; i < groups.size() && shown < fit; i++) {
            List g = (List)groups.get(i);
            int built = 0, ready = 0;
            boolean mine = false;
            for (int k = 0; k < g.size(); k++) {
                DfUiCityPlan.Spot q = (DfUiCityPlan.Spot)g.get(k);
                if (q.state == DfUiCityPlan.ST_BUILT) built++;
                if (q.state == DfUiCityPlan.ST_READY) ready++;
                if (q == sel) mine = true;
            }
            if (!(ready > 0 && showReady || built > 0 && showBuilt || (g.size() - built - ready) > 0 && showLocked)) continue;
            DfUiCityPlan.Spot first = (DfUiCityPlan.Spot)g.get(0);
            int rx = x + (shown % cols) * (colw + 8), ry = y + (shown / cols) * (rowH + 4);
            this.button(this.root, rx, ry, colw, rowH, mine ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, "", new Act(8, i));
            this.icon(this.root, rx + 6, ry + 7, 28, this.item(first));
            this.text(this.root, rx + 42, ry + 2, colw - 100, 20, DfAdminSkin.text(13, 700, DfUiTheme.TEXT, false), first.name);
            this.text(this.root, rx + 42, ry + 20, colw - 100, 18, DfAdminSkin.text(11, 600, ready > 0 ? DfUiTheme.TEXT_ACCENT : DfUiTheme.TEXT_DIM, false),
                    built + "/" + g.size() + " built" + (ready > 0 ? "  -  " + ready + " can build" : ""));
            int c = cost(first);
            if (c >= 0) this.text(this.root, rx + colw - 56, ry, 48, rowH, DfAdminSkin.text(12, 400, DfUiTheme.TEXT_DIM, false), String.valueOf(c));
            shown++;
        }
        if (shown < groups.size()) {
            this.text(this.root, x, y + ((shown + cols - 1) / cols) * (rowH + 4), w, 20, DfAdminSkin.text(12, 400, DfUiTheme.TEXT_DIM, false),
                    (groups.size() - shown) + " more types - pick a category on the left, or turn off a filter");
        }
    }

    // ---- details of the selected structure -------------------------------------------------------------------------------

    private aur item(DfUiCityPlan.Spot s) {
        try {
            int t = typeOf(s);
            return t > 0 ? aur.gb(t) : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private void details(int x, int y, int w, int h, DfUiCityPlan.Spot s) {
        ids c = this.card(x, y, w, h);
        int st = this.shownState(s);
        Order o = this.orderOf(s);
        this.icon(c, 16, 16, 64, this.item(s));
        this.label(c, 92, 12, w - 104, 26, this.sk.subheading, this.fit(s.title(), w - 108, 17));
        this.label(c, 92, 38, w - 104, 18, this.sk.small, DfUiCityPlan.catName(s.cat));
        SFColorRGBA sc = st == DfUiCityPlan.ST_BUILT ? DfUiTheme.OK : st == DfUiCityPlan.ST_LOCKED ? DfUiTheme.TEXT_DIM : DfUiTheme.ACCENT;
        String stt = DfUiCityPlan.ST_NAMES[st] + (st == DfUiCityPlan.ST_BUILT ? (s.maxed ? " - max level" : " - level " + (s.level + 1)) : "");
        this.chip(c, 92, 60, stt, sc);
        int yy = 98;
        this.label(c, 16, yy, 60, 20, this.sk.label, "Level");
        if (s.maxed) {
            this.label(c, 76, yy, w - 92, 20, this.sk.small, "level " + (s.level + 1) + " - the highest, nothing to upgrade");
        } else if (s.max <= 0) {
            this.label(c, 76, yy, w - 92, 20, this.sk.small, s.element < 0 && s.level < 0 ? "levels known once it is offered" : "single level - no upgrades");
        } else {
            for (int i = 0; i <= s.max && i < 8; i++) {
                boolean done = i <= s.level;
                boolean next = i == s.level + 1 && (st == DfUiCityPlan.ST_ORDERED || st == DfUiCityPlan.ST_BUILDING);
                this.sprite(c, 76 + i * 34, yy + 6, 30, 8, done ? F_OK : next ? F_ACCENT : F_TRACK);
            }
            this.label(c, 76 + Math.min(8, s.max + 1) * 34 + 4, yy, 80, 20, this.sk.small, (s.level + 1) + " of " + (s.max + 1));
        }
        if (st == DfUiCityPlan.ST_BUILT && s.healthMax > 0f && s.health >= 0f && s.health < s.healthMax) {
            yy += 24;                                                    // damaged (18705 jYX / jYW): health
            this.label(c, 16, yy, 60, 20, this.sk.label, "Health");
            this.label(c, 76, yy, w - 92, 20, DfAdminSkin.text(13, 600, DfUiTheme.WARN, false),
                    this.fit(fmt(Math.round(s.health)) + " / " + fmt(Math.round(s.healthMax)) + "  (" + Math.round(100f * s.health / s.healthMax) + "%)", w - 92, 13));
        }
        yy += 28;
        this.sprite(c, 16, yy, w - 32, 1, F_BORDER);
        yy += 12;
        int cost = cost(s);
        this.label(c, 16, yy, 60, 20, this.sk.label, "Cost");
        this.icon(c, 76, yy, 20, aur.gb(lft.lfe));
        this.label(c, 102, yy, w - 150, 20, this.sk.bodyBold, cost < 0 ? "unknown" : cost + " Module Building");
        this.q(c, w - 38, yy, H_COST);
        yy += 22;
        if (cost >= 0 && this.modules >= 0) {
            boolean enough = this.modules >= cost;
            this.label(c, 102, yy, w - 118, 18, DfAdminSkin.text(12, 600, enough ? DfUiTheme.OK : DfUiTheme.WARN, false),
                    enough ? "You carry " + fmt(this.modules) + " - enough" : "You carry " + fmt(this.modules) + " - " + fmt(cost - this.modules) + " short");
            yy += 18;
        }
        this.label(c, 102, yy, w - 118, 18, this.sk.small, this.fit("Paid when the build starts.", w - 118, 12));
        yy += 26;
        this.sprite(c, 16, yy, w - 32, 1, F_BORDER);
        yy += 12;
        this.label(c, 16, yy, 60, 20, this.sk.label, "Needs");
        this.q(c, w - 38, yy, H_NEEDS);
        if (s.preRes.length == 0) {
            this.label(c, 76, yy, w - 120, 20, this.sk.bodyDim, s.plan < 0 ? "not in the plan file" : "nothing");
            yy += 22;
        }
        int by0 = h - 128;
        int maxNeeds = Math.max(1, (by0 - (s.state == DfUiCityPlan.ST_LOCKED ? 70 : 34) - yy) / 22);
        if (s.preRes.length > maxNeeds) maxNeeds--;                  // room for the "+N more" line
        for (int k = 0; k < s.preRes.length && k < maxNeeds; k++) {
            boolean met = true;
            String nm = DfUiCityPlan.display(s.preRes[k])[0] + (s.preLvl[k] > 0 ? " level " + (s.preLvl[k] + 1) : "");
            for (int m = 0; m < s.missing.size(); m++) {
                String[] q = (String[])s.missing.get(m);
                if (q[0].equals(DfUiCityPlan.display(s.preRes[k])[0])) met = false;
            }
            if (s.state != DfUiCityPlan.ST_LOCKED) met = true;           // the server offers it: its needs are met
            this.sprite(c, 76, yy + 2, 16, 16, met ? OKMARK : NOMARK);
            this.label(c, 98, yy, w - 114, 20, met ? this.sk.body : DfAdminSkin.text(14, 400, DfUiTheme.WARN, false), nm + (met ? "" : "  - not yet"));
            yy += 22;
        }
        if (s.preRes.length > maxNeeds) {
            this.label(c, 98, yy, w - 114, 20, this.sk.small, "+ " + (s.preRes.length - maxNeeds) + " more - hover the spot on the map");
            yy += 22;
        }
        // reason / progress / the one button
        int by = h - 128;
        if (st == DfUiCityPlan.ST_LOCKED) {
            String why = DfUiCityPlan.reason(s);
            this.sprite(c, 16, by - 64, w - 32, 54, F_WARNBG);
            this.sprite(c, 16, by - 64, 3, 54, F_WARN);
            dck t = new dck(this.ud, null, new SFPoint(28, by - 58), new SFSize(w - 52, 46), DfAdminSkin.textWrap(12, 600, DfUiTheme.WARN), why);
            c.c(t);
        } else if (DfUiCityRights.viewOnly() && (st == DfUiCityPlan.ST_READY || st == DfUiCityPlan.ST_BUILT && s.level < s.max)) {
            dck t = new dck(this.ud, null, new SFPoint(16, by - 46), new SFSize(w - 32, 40), DfAdminSkin.textWrap(12, 600, DfUiTheme.WARN), DfUiCityRights.why());
            c.c(t);
        } else if (st == DfUiCityPlan.ST_READY && cost >= 0 && this.modules >= 0 && this.modules < cost) {
            this.label(c, 16, by - 30, w - 32, 20, DfAdminSkin.text(12, 600, DfUiTheme.WARN, false), "You need " + fmt(cost - this.modules) + " more Module Building.");
        } else if (o != null && o.state == 4) {
            this.label(c, 16, by - 30, w - 32, 20, DfAdminSkin.text(12, 600, DfUiTheme.WARN, false), this.fit("Last order refused - see Your orders", w - 32, 12));
        }
        String head = null;
        if (o != null && o.state == 0) head = "Ordered - queued, it goes out next";
        else if (o != null && o.state == 1) head = "Sent - the server is taking the modules";
        else if (o != null && o.state == 2) head = "Building - rising from the ground";
        if (head != null) {
            this.label(c, 16, by, w - 100, 20, this.sk.bodyBold, head);
            dck left = this.label(c, w - 96, by, 80, 20, DfAdmin(13, 700, DfUiTheme.TEXT_ACCENT, true), "");
            this.sprite(c, 16, by + 24, w - 32, 10, F_TRACK);
            att fill = this.sprite(c, 16, by + 24, 4, 10, o.state == 2 ? F_WARN : F_ACCENT);
            this.bars.add(new Object[]{fill, new Integer(w - 32), o, left});
        }
        String btn;
        boolean enabled = false;
        if (o != null && o.state <= 2) {
            btn = o.state == 0 ? "Ordered" : o.state == 1 ? "Sent..." : "Building...";
        } else if (DfUiCityRights.viewOnly() && (st == DfUiCityPlan.ST_READY || st == DfUiCityPlan.ST_BUILT && s.level < s.max)) {
            btn = "View only - your rank cannot build";              // ui_overhaul 5j (the server refuses it anyway)
        } else if (st == DfUiCityPlan.ST_READY) {
            btn = "Build" + (cost >= 0 ? "  -  " + cost + " modules" : "");
            enabled = true;
        } else if (st == DfUiCityPlan.ST_BUILT && s.level < s.max) {
            btn = "Upgrade to level " + (s.level + 2) + (cost >= 0 ? "  -  " + cost + " modules" : "");
            enabled = true;
        } else if (st == DfUiCityPlan.ST_BUILT) {
            btn = "Fully built";
        } else {
            btn = "Locked";
        }
        bua b = this.button(c, 16, by + 44, w - 32, 40, enabled ? this.sk.btnPrimaryCard : this.sk.btnSecondaryCard, btn, enabled ? new Act(5, 0) : null);
        if (!enabled) b.pv(true);
        int hw = (w - 40) / 2;
        String flyT = this.btnW("Fly camera here", 13) <= hw ? "Fly camera here" : "Fly here";
        String nextT = this.btnW("Next one like this", 13) <= hw ? "Next one like this" : this.btnW("Next like this", 13) <= hw ? "Next like this" : "Next";
        bua fly = this.button(c, 16, by + 92, hw, 28, this.sk.btnSecondaryCard, flyT, new Act(6, 0));
        if (s.element < 0) fly.pv(true);
        this.button(c, 24 + hw, by + 92, hw, 28, this.sk.btnSecondaryCard, nextT, new Act(7, 0));
    }

    private static evp DfAdmin(int size, int weight, SFColorRGBA col, boolean right) {
        return DfAdminSkin.text(size, weight, col, right);
    }

    // ---- orders ------------------------------------------------------------------------------------------------------------

    private void ordersCard(int x, int y, int w, int h) {
        ids c = this.card(x, y, w, h);
        int tw = this.textW("Your orders", 16, 700);
        this.label(c, 14, 8, tw + 6, 22, this.sk.subheading, "Your orders");
        this.q(c, 14 + tw + 10, 9, H_ORDERS);
        int yy = 38;
        if (note.length() > 0 && System.currentTimeMillis() - noteAt < 20000L) {   // the last message on its own (wrapped) row
            dck n = new dck(this.ud, null, new SFPoint(14, yy - 4), new SFSize(w - 28, 30), DfAdminSkin.textWrap(11, 600, noteWarn ? DfUiTheme.WARN : DfUiTheme.TEXT_ACCENT), note);
            c.c(n);
            yy += 30;
        }
        int shown = 0;
        if (orders.isEmpty()) {
            this.label(c, 14, yy, w - 28, 20, this.sk.small, "Nothing ordered yet. Pick a spot that can be built and press Build.");
        }
        for (int i = orders.size() - 1; i >= 0 && yy + 22 <= h; i--) {
            Order o = (Order)orders.get(i);
            SFColorRGBA col = o.state == 3 ? DfUiTheme.OK : o.state >= 4 || o.state == 2 ? DfUiTheme.WARN : DfUiTheme.ACCENT;   // rising = amber, as its map marker
            String right = o.state == 4 ? "refused" : o.text;
            int rw = Math.max(this.textW(right, 12, 600), this.textW("99 s left", 12, 600)) + 6;
            this.label(c, 14, yy, w - 28 - rw - 8, 20, this.sk.bodyBold, this.fit(o.name, w - 28 - rw - 8, 14));
            dck r = this.label(c, w - 14 - rw, yy, rw, 20, DfAdminSkin.text(12, 600, col, true), right);
            if (o.state <= 2) {
                this.sprite(c, 14, yy + 21, w - 28, 5, F_TRACK);
                att fill = this.sprite(c, 14, yy + 21, 2, 5, o.state == 2 ? F_WARN : F_ACCENT);
                this.bars.add(new Object[]{fill, new Integer(w - 28), o, r});
                yy += 32;
            } else {
                yy += 24;
            }
            if (++shown >= 5) break;
        }
    }

    /** progress bars and seconds without a rebuild (every frame) */
    private void updateBars(long now) {
        for (int i = 0; i < this.bars.size(); i++) {
            Object[] b = (Object[])this.bars.get(i);
            att fill = (att)b[0];
            int full = ((Integer)b[1]).intValue();
            Order o = (Order)b[2];
            dck t = (dck)b[3];
            float p;
            String txt;
            if (o.state == 2) {
                p = Math.min(1f, (now - o.tReply) / (float)RISE_MS);
                long left = Math.max(0L, (RISE_MS - (now - o.tReply) + 999L) / 1000L);
                txt = left + " s left";
            } else if (o.state == 1) {
                p = 0.08f + 0.04f * (float)Math.sin((now - o.tSent) / 300.0);
                txt = "sent";
            } else {
                p = 0.03f;
                txt = "queued";
            }
            try {
                fill.e(new SFSize(Math.max(2, (int)(full * p)), fill.getHeight()));
                if (t != null) t.D(txt);
            } catch (Throwable e) {
                // removed meanwhile
            }
        }
    }

    // ---- small factories -----------------------------------------------------------------------------------------------

    /**
     * The built list (18704 -> 18705) is asked every 10 s; "stale" once a question has been out 15 s or more past the last
     * answer (or past the opening of the window when none came yet) - at least two questions without an answer.
     */
    public static boolean staleBuilt(long askedAt, long answeredAt, long opened) {
        long last = Math.max(answeredAt, opened);
        return askedAt > 0L && askedAt - last >= 15000L;
    }

    static String fmt(int n) {
        String s = String.valueOf(Math.abs(n));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) b.append(',');
            b.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + b;
    }

    private int textW(String t, int size, int weight) {
        try {
            return this.ud.b(DfAdminSkin.font(size, weight), t).W;
        } catch (Throwable e) {
            return t.length() * size / 2;
        }
    }

    private String fit(String text, int w, int size) {
        if (this.textW(text, size, 700) <= w) return text;
        String t = text;
        while (t.length() > 1 && this.textW(t + "...", size, 700) > w) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    private void hint(eqi c, String[] lines) {
        this.hints.add(c);
        this.hints.add(lines);
    }

    private bua q(alc parent, int x, int y, String[] lines) {
        bua b = this.button(parent, x, y, 22, 22, this.sk.btnPickCard, "?", new Act(9, 0));
        this.hint(b, lines);
        return b;
    }

    /** a coloured state chip (text on a dark track) */
    private int chip(alc parent, int x, int y, String text, SFColorRGBA col) {
        int tw = this.textW(text, 12, 700) + 16;
        this.sprite(parent, x, y, tw, 22, F_TRACK);
        this.sprite(parent, x, y + 20, tw, 2, col == DfUiTheme.OK ? F_OK : F_ACCENT);
        this.text(parent, x + 8, y, tw, 22, DfAdminSkin.text(12, 700, col, false), text);
        return tw;
    }

    /** a click-through sprite (DfUiOverlay) */
    private att sprite(alc parent, int x, int y, int w, int h, lzk spr) {
        DfUiOverlay o = new DfUiOverlay(this.ud, new SFPoint(x, y), new SFSize(w, h), spr);
        parent.c(o);
        return o;
    }

    /** an item / structure icon fitted into a side x side box (click-through) */
    private void icon(alc parent, int x, int y, int side, aur it) {
        if (it == null) return;
        try {
            lzk spr = it.kS();
            if (spr == null) return;
            SFRectangle r = it.kW();
            if (r == null || r.W <= 0) r = it.kV();
            SFSize size = new SFSize(side, side);
            DfUiBarSettings.IconBox box = new DfUiBarSettings.IconBox(this.ud, new SFPoint(x, y), size);
            DfUiOverlay ic = new DfUiOverlay(this.ud, SFPoint.ZERO, null, spr);
            DfUiSlotIcon.fit(ic, r, size);
            box.c(ic);
            parent.c(box);
        } catch (Throwable t) {
            // no icon
        }
    }

    private DfUiBarSettings.Txt text(alc parent, int x, int y, int w, int h, evp style, String text) {
        DfUiBarSettings.Txt t = new DfUiBarSettings.Txt(this.ud, new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, text);
        parent.c(t);
        return t;
    }

    private dck label(alc parent, int x, int y, int w, int h, evp style, String text) {
        DfUiBarSettings.Txt t = new DfUiBarSettings.Txt(this.ud, new SFPoint(x, y), new SFSize(Math.max(1, w), h), style, text);
        parent.c(t);
        return t;
    }

    private bua button(alc parent, int x, int y, int w, int h, duq style, String text, hcz cb) {
        bua b = new bua(this.ud, null, new SFPoint(x, y), new SFSize(w, h), SFControlButton$Mode.Click, style, text);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private jat iconButton(alc parent, int x, int y, eig sprite, hcz cb) {
        jat b = new jat(this.ud, null, new SFPoint(x, y), null, SFControlButton$Mode.Click, this.sk.control, sprite);
        if (cb != null) b.eB().a(true, cb);
        parent.c(b);
        return b;
    }

    private ids card(int x, int y, int w, int h) {
        ids c = new ids(this.ud, null, new SFPoint(x, y), new SFSize(w, h), this.sk.flatCard);
        c.c(new kkb(this.ud, null, SFPoint.ZERO, new SFSize(w, h), this.sk.cardBorder));
        this.root.c(c);
        return c;
    }

    final class Act
    implements hcz {
        private final int kind, arg;

        Act(int kind, int arg) {
            this.kind = kind;
            this.arg = arg;
        }

        public void w() {
            try {
                DfUiCityBuilder.this.act(this.kind, this.arg);
            } catch (Throwable t) {
                dkh.c(4, "DfUiCityBuilder", "action " + this.kind + ": " + t);
            }
        }
    }
}
