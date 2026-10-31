// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): a profile -> the pieces the HUD draws. Pure Java.
//
// Pixel model: pixel i covers [i, i+1); pixel (0, 0) is the screen pixel right / below the screen centre (W/2, H/2).
// The crosshair is symmetric about its centre c = p / 2 on both axes, where the parity p = thickness % 2 (odd lines
// are centred on pixel 0, even lines on the pixel boundary), so every line edge falls on a whole pixel: crisp at any
// size. Lines, square dots and diagonals (45-degree row spans 2t-1 wide) are painted into a pixel mask; the outline is
// that mask grown by the outline width (square) minus the mask itself, so the outline never sits under the colour
// (no darker overlap at reduced opacity). Both masks are cut into the fewest rectangles (row runs merged downwards).
// Circles and round dots are anti-aliased textures drawn 1:1 from DfCrosshairAtlas (outline = a ring / disc 2 * width
// larger and thicker, drawn first). A typical cross is 4 colour + 8 outline rectangles.
import java.util.ArrayList;
import java.util.List;

public final class DfCrosshairGeom {
    public static final int RECT = 0, RING = 1, DISC = 2, CLASSIC = 3;
    public static final int MAIN = 0, OUTLINE = 1;
    /** one piece: {type, layer, x, y, w, h, d, t} (d, t: ring / disc diameter and ring thickness; classic: w = h = size) */
    public final List prims = new ArrayList();
    public int minX, minY, maxX, maxY;
    /** 1: centred on pixel 0, 0: centred on the boundary left / above pixel 0 */
    public int parity;

    // the mask: a square grid centred on pixel 0
    private static final int H = 128;          // half size (covers radius 32 x 2 scale + spread + outline)
    private static final int N = 2 * H;
    private final boolean[] main = new boolean[N * N];
    private boolean any;

    private DfCrosshairGeom() {
    }

    /** the classic texture's size for a percentage */
    public static int classicSize(int pct, double scale) {
        int s = (int) Math.round(32 * pct / 100.0 * scale / 2.0) * 2;
        return Math.max(8, s);
    }

    /**
     * Build the pieces of p, everything scaled by scale (1 = as set; "scale with resolution" passes height / 1080),
     * with the moving-spread s pixels (0 = still).
     */
    public static DfCrosshairGeom build(DfCrosshairProfile p0, double scale, int s) {
        DfCrosshairProfile p = p0.copy();
        p.clamp();
        DfCrosshairGeom g = new DfCrosshairGeom();
        int st = p.style;
        if (st == DfCrosshairProfile.NONE) return g.done();
        if (st == DfCrosshairProfile.CLASSIC) {
            int sz = classicSize(p.classicPct, scale);
            g.add(new int[]{CLASSIC, MAIN, -sz / 2, -sz / 2, sz, sz, sz, 0});
            return g.done();
        }
        int R = sc(p.size, scale, 2), t = sc(p.thick, scale, 1), gp = sc(p.gap, scale, 0), d = sc(p.dotSize, scale, 1);
        int o = p.outline ? sc(p.outlineThick, scale, 1) : 0;
        if (!p.spread) s = 0;
        boolean thickUsed = (DfCrosshairProfile.uses(st) & DfCrosshairProfile.F_THICK) != 0;
        int par = thickUsed ? t % 2 : d % 2;
        if (st == DfCrosshairProfile.DOT) par = d % 2;
        g.parity = par;
        int dd = d % 2 == par ? d : d + 1;                     // the dot follows the lines' centre
        boolean round = p.roundDot && dd >= 3;
        int fr = (t + par) / 2, bk = (t - par) / 2;            // band = [-bk, fr)
        switch (st) {
            case DfCrosshairProfile.DOT:
                break;
            case DfCrosshairProfile.CROSS: {
                g.rect(-bk, -bk, fr, fr);                      // the centre square, then four arms from its edges
                int a = fr + s, b = R + par + s;
                if (b > a) {
                    g.rect(a, -bk, b, fr);
                    g.rect(-b + par, -bk, -a + par, fr);
                    g.rect(-bk, a, fr, b);
                    g.rect(-bk, -b + par, fr, -a + par);
                }
                break;
            }
            case DfCrosshairProfile.CROSS_GAP:
            case DfCrosshairProfile.T_SHAPE: {
                int a = gp + par + s, b = R + par + s;
                if (b <= a) b = a + 1;
                g.rect(a, -bk, b, fr);                         // right
                g.rect(-b + par, -bk, -a + par, fr);           // left
                g.rect(-bk, a, fr, b);                         // down
                if (st == DfCrosshairProfile.CROSS_GAP) g.rect(-bk, -b + par, fr, -a + par);   // up
                break;
            }
            case DfCrosshairProfile.X_CROSS: {
                int rd = Math.max(gp + 1, (int) Math.round(R * 0.8));
                g.diag(gp + par + s, rd + par + s, t, par, true, 0);
                g.diag(gp + par + s, rd + par + s, t, par, false, 0);
                g.diag(-rd - s, -gp - s, t, par, true, 0);
                g.diag(-rd - s, -gp - s, t, par, false, 0);
                break;
            }
            case DfCrosshairProfile.CHEVRON: {
                int len = Math.max(2, R - gp);
                // the tip is gp pixels below the aim point; right arm goes down-right, left arm down-left
                g.diag(gp, gp + len, t, par, true, -gp + s);
                g.diag(gp, gp + len, t, par, false, gp - s);
                break;
            }
            case DfCrosshairProfile.CORNERS: {
                int ge = Math.min(gp, Math.max(0, R - t));           // each bracket keeps at least its thickness
                int ex = R + par + s, nx = -R - s;                   // the box edges, moved out by the spread
                int la = ge + par + s, ln = -ge - s;                 // where the runs along an edge stop (the side gaps)
                g.rect(nx, nx, ln, nx + t);                          // top-left: along the top edge
                g.rect(nx, nx, nx + t, ln);                          //           along the left edge
                g.rect(la, nx, ex, nx + t);                          // top-right
                g.rect(ex - t, nx, ex, ln);
                g.rect(nx, ex - t, ln, ex);                          // bottom-left
                g.rect(nx, la, nx + t, ex);
                g.rect(la, ex - t, ex, ex);                          // bottom-right
                g.rect(ex - t, la, ex, ex);
                break;
            }
            case DfCrosshairProfile.CIRCLE:
            case DfCrosshairProfile.CIRCLE_DOT:
                g.ring(R + s, t, par, o);
                break;
            case DfCrosshairProfile.WARD: {
                int tick = Math.max(2, R / 3);
                int rr = Math.max(t + 2, R - tick - 1);              // the ring, then four ticks 1 px outside it
                g.ring(rr + s, t, par, o);
                int a = rr + 1 + par + s, b = Math.max(a + 2, R + par + s);
                g.rect(a, -bk, b, fr);
                g.rect(-b + par, -bk, -a + par, fr);
                g.rect(-bk, a, fr, b);
                g.rect(-bk, -b + par, fr, -a + par);
                break;
            }
            case DfCrosshairProfile.RUNE:
                g.diamond(R + s, t, par);
                break;
            case DfCrosshairProfile.TRIAD: {
                int r = R + s;
                int[][] at = {{0, -r}, {(int) Math.round(-r * 0.866), (int) Math.round(r * 0.5)}, {(int) Math.round(r * 0.866), (int) Math.round(r * 0.5)}};
                for (int i = 0; i < 3; i++) g.dot(at[i][0], at[i][1], dd, par, round, o);
                break;
            }
            default:
                break;
        }
        if (p.hasDot()) g.dot(0, 0, dd, par, round, o);
        g.outline(o);
        g.cut(g.main, MAIN);
        return g.done();
    }

    static int sc(int v, double scale, int min) {
        return Math.max(min, (int) Math.round(v * scale));
    }

    // ---- painting ----------------------------------------------------------------------------------------------------

    /** fill [x0, x1) x [y0, y1) */
    void rect(int x0, int y0, int x1, int y1) {
        for (int y = Math.max(y0, -H); y < Math.min(y1, H); y++) {
            for (int x = Math.max(x0, -H); x < Math.min(x1, H); x++) {
                main[(y + H) * N + x + H] = true;
                any = true;
            }
        }
    }

    /**
     * A 45-degree line as row spans 2t-1 wide, rows k in [k0, k1). down = the main diagonal (x grows with y), else the
     * anti-diagonal. shift moves the line sideways (x).
     */
    void diag(int k0, int k1, int t, int par, boolean down, int shift) {
        for (int k = k0; k < k1; k++) {
            int x0 = down ? k - t + 1 : par - k - t;
            rect(x0 + shift, k, x0 + shift + 2 * t - 1, k + 1);
        }
    }

    /** a diamond with corners R from the centre (four diagonal edges, the corner rows shared) */
    void diamond(int R, int t, int par) {
        for (int k = -R; k < par; k++) {               // upper half
            rect(R + k - t + 1, k, R + k + t, k + 1);                 // upper right edge
            rect(par - R - k - t, k, par - R - k + t - 1, k + 1);     // upper left edge
        }
        for (int k = 0; k < R + par; k++) {             // lower half
            rect(par + R - k - t, k, par + R - k + t - 1, k + 1);     // lower right edge
            rect(k - R - t + 1, k, k - R + t, k + 1);                 // lower left edge
        }
    }

    /** a dot of diameter d centred on (cx, cy) offsets: round = an anti-aliased disc texture, else a square */
    void dot(int cx, int cy, int d, int par, boolean round, int o) {
        int x0 = cx + (par - d) / 2, y0 = cy + (par - d) / 2;
        if (!round) {
            rect(x0, y0, x0 + d, y0 + d);
            return;
        }
        int dm = Math.min(d, DfCrosshairAtlas.DISC_MAX - 2 * o);
        if (dm % 2 != par) dm--;
        x0 = cx + (par - dm) / 2;
        y0 = cy + (par - dm) / 2;
        if (o > 0) add(new int[]{DISC, OUTLINE, x0 - o, y0 - o, dm + 2 * o, dm + 2 * o, dm + 2 * o, 0});
        add(new int[]{DISC, MAIN, x0, y0, dm, dm, dm, 0});
    }

    /** a ring of outer radius r (diameter 2r + par, box [-r, r + par)) and thickness t */
    void ring(int r, int t, int par, int o) {
        int D = 2 * r + par;
        int max = DfCrosshairAtlas.RING_MAX - 2 * o;
        while (D > max) D -= 2;                         // keep the parity, stay inside the atlas
        int tt = Math.min(t, Math.min(DfCrosshairAtlas.RING_T_MAX - 2 * o, (D - 1) / 2));
        int x0 = (par - D) / 2;
        int to = Math.min(tt + 2 * o, Math.min(DfCrosshairAtlas.RING_T_MAX, (D + 2 * o - 1) / 2));   // a thick ring's outline keeps a hole
        if (o > 0) add(new int[]{RING, OUTLINE, x0 - o, x0 - o, D + 2 * o, D + 2 * o, D + 2 * o, to});
        add(new int[]{RING, MAIN, x0, x0, D, D, D, tt});
    }

    // ---- outline and cutting -------------------------------------------------------------------------------------------

    void outline(int o) {
        if (o <= 0 || !any) return;
        boolean[] grown = new boolean[N * N];
        // separable square dilation: rows, then columns
        boolean[] rows = new boolean[N * N];
        for (int y = 0; y < N; y++) {
            for (int x = 0; x < N; x++) {
                if (!main[y * N + x]) continue;
                for (int k = Math.max(0, x - o); k <= Math.min(N - 1, x + o); k++) rows[y * N + k] = true;
            }
        }
        for (int x = 0; x < N; x++) {
            for (int y = 0; y < N; y++) {
                if (!rows[y * N + x]) continue;
                for (int k = Math.max(0, y - o); k <= Math.min(N - 1, y + o); k++) grown[k * N + x] = true;
            }
        }
        for (int i = 0; i < N * N; i++) grown[i] = grown[i] && !main[i];
        cut(grown, OUTLINE);
    }

    /** a mask -> rectangles: runs per row, a run continues downwards while the next row has exactly the same run */
    void cut(boolean[] m, int layer) {
        if (!any) return;
        List open = new ArrayList();      // int[]{x0, x1, y0}
        for (int y = 0; y <= N; y++) {
            List runs = new ArrayList();
            if (y < N) {
                int x = 0;
                while (x < N) {
                    if (!m[y * N + x]) {
                        x++;
                        continue;
                    }
                    int x0 = x;
                    while (x < N && m[y * N + x]) x++;
                    runs.add(new int[]{x0, x});
                }
            }
            List next = new ArrayList();
            for (int i = 0; i < open.size(); i++) {
                int[] r = (int[]) open.get(i);
                boolean cont = false;
                for (int j = 0; j < runs.size(); j++) {
                    int[] q = (int[]) runs.get(j);
                    if (q != null && q[0] == r[0] && q[1] == r[1]) {
                        cont = true;
                        runs.set(j, null);
                        break;
                    }
                }
                if (cont) {
                    next.add(r);
                } else {
                    add(new int[]{RECT, layer, r[0] - H, r[2] - H, r[1] - r[0], y - r[2], 0, 0});
                }
            }
            for (int j = 0; j < runs.size(); j++) {
                int[] q = (int[]) runs.get(j);
                if (q != null) next.add(new int[]{q[0], q[1], y});
            }
            open = next;
        }
    }

    void add(int[] prim) {
        prims.add(prim);
    }

    DfCrosshairGeom done() {
        // outlines first (drawn under the colour), keeping each layer's own order
        List out = new ArrayList();
        for (int pass = 0; pass < 2; pass++) {
            int want = pass == 0 ? OUTLINE : MAIN;
            for (int i = 0; i < prims.size(); i++) {
                int[] q = (int[]) prims.get(i);
                if (q[1] == want) out.add(q);
            }
        }
        prims.clear();
        prims.addAll(out);
        minX = minY = Integer.MAX_VALUE;
        maxX = maxY = Integer.MIN_VALUE;
        for (int i = 0; i < prims.size(); i++) {
            int[] q = (int[]) prims.get(i);
            minX = Math.min(minX, q[2]);
            minY = Math.min(minY, q[3]);
            maxX = Math.max(maxX, q[2] + q[4]);
            maxY = Math.max(maxY, q[3] + q[5]);
        }
        if (prims.isEmpty()) minX = minY = maxX = maxY = 0;
        return this;
    }

    /** a short text of the pieces (headless checks and logs) */
    public String describe() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < prims.size(); i++) {
            int[] q = (int[]) prims.get(i);
            if (i > 0) b.append(' ');
            b.append(q[0] == RECT ? "R" : q[0] == RING ? "O" : q[0] == DISC ? "D" : "C").append(q[1] == MAIN ? "" : "o")
                    .append('(').append(q[2]).append(',').append(q[3]).append(',').append(q[4]).append(',').append(q[5]);
            if (q[0] == RING) b.append(",t").append(q[7]);
            b.append(')');
        }
        return b.toString();
    }
}
