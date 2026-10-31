r"""Crosshair art (2026-10-23, Source/notes/crosshair.md): anti-aliased rings and discs drawn 1:1 by the New UI crosshair,
packed into 1024 x 1024 DXT5 pages, the two sample scenes of the settings window's live preview, and the generated
Java table Source/override_ui/src/DfCrosshairAtlas.java (where each ring / disc sits).

  python -I 32bit/Server/tools/crosshair_atlas.py

Rings: outer diameter D (3..RING_MAX) x thickness t (1..RING_T_MAX, t <= (D-1)/2), white, alpha = area coverage (8 x 8
samples per pixel). Discs: diameter 1..DISC_MAX. Each sits in a slot rounded up to 4 px with >= 1 px of clear border
so the GUI's sampling never picks up a neighbour. Textures go to data/dev/dfdata/texture/dds/gui/dfcrosshair/.
"""
import os
import struct
import sys

import numpy as np

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
OUT = ROOT + "/data/dev/dfdata/texture/dds/gui/dfcrosshair"
REL = "gui/dfcrosshair/"
JAVA = CLIENT_SRC + "/override_ui/src/DfCrosshairAtlas.java"
PAGE = 1024
RING_MAX = 72
RING_T_MAX = 10
DISC_MAX = 28
SS = 8


def coverage_ring(D, t):
    n = D * SS
    c = (np.arange(n) + 0.5) / SS - D / 2.0
    x, y = np.meshgrid(c, c)
    r = np.sqrt(x * x + y * y)
    ro, ri = D / 2.0, D / 2.0 - t
    m = ((r < ro) & (r >= ri)).astype(np.float32)
    return m.reshape(D, SS, D, SS).mean(axis=(1, 3))


def coverage_disc(D):
    n = D * SS
    c = (np.arange(n) + 0.5) / SS - D / 2.0
    x, y = np.meshgrid(c, c)
    m = (np.sqrt(x * x + y * y) < D / 2.0).astype(np.float32)
    if D <= 2:
        m[:] = 1.0                                   # 1-2 px: a full square (the Java draws these as squares anyway)
    return m.reshape(D, SS, D, SS).mean(axis=(1, 3))


def shape(a):
    # a slight lift of partial pixels so 1 px rings are not fainter than 1 px lines next to them
    return np.clip(a, 0, 1) ** 0.85


def encode_alpha_dxt5(alpha):
    """alpha: (H, W) floats 0..1, colour white -> DXT5 bytes (vectorised)"""
    h, w = alpha.shape
    a8 = np.clip(np.round(alpha * 255), 0, 255).astype(np.int32)
    blk = a8.reshape(h // 4, 4, w // 4, 4).transpose(0, 2, 1, 3).reshape(h // 4, w // 4, 16)
    a0 = blk.max(axis=2)
    a1 = blk.min(axis=2)
    lv = np.stack([a0, a1] + [((7 - i) * a0 + i * a1) // 7 for i in range(1, 7)], axis=2)     # (bh, bw, 8)
    d = np.abs(blk[:, :, :, None] - lv[:, :, None, :])                                     # (bh, bw, 16, 8)
    idx = d.argmin(axis=3)
    idx[a0 == a1] = 0
    out = bytearray()
    white = struct.pack("<HHI", 0xFFFF, 0xFFFF, 0)
    bh, bw = a0.shape
    for by in range(bh):
        for bx in range(bw):
            bits = 0
            ii = idx[by, bx]
            for i in range(16):
                bits |= int(ii[i]) << (3 * i)
            out += struct.pack("<BB", int(a0[by, bx]), int(a1[by, bx])) + bits.to_bytes(6, "little") + white
    return bytes(out)


def dds_header(w, h, size):
    pf = struct.pack("<II4sIIIII", 32, 0x4, b"DXT5", 0, 0, 0, 0, 0)
    hd = b"DDS " + struct.pack("<7I", 124, 0x81007, h, w, size, 0, 0) + b"\0" * 44 + pf + struct.pack("<5I", 0x1000, 0, 0, 0, 0)
    assert len(hd) == 128
    return hd


def write_alpha_dds(path, alpha):
    data = encode_alpha_dxt5(alpha)
    with open(path, "wb") as f:
        f.write(dds_header(alpha.shape[1], alpha.shape[0], len(data)) + data)


def r4(v):
    return (v + 3) // 4 * 4


def pack(cells):
    """cells: list of (key, img) -> pages (list of arrays), placement {key: (page, x, y)} (shelf packing, tallest first)"""
    order = sorted(cells, key=lambda c: (-c[1].shape[0], c[0]))
    pages, place = [], {}
    cur, sx, sy, shelf = None, 0, 0, 0
    for key, img in order:
        s = r4(img.shape[0] + 2)
        if cur is None or sx + s > PAGE:
            sx, sy = 0, sy + shelf
            shelf = 0
            if cur is None or sy + s > PAGE:
                cur = np.zeros((PAGE, PAGE), np.float32)
                pages.append(cur)
                sx, sy, shelf = 0, 0, 0
        x, y = sx + 1, sy + 1
        cur[y:y + img.shape[0], x:x + img.shape[1]] = img
        place[key] = (len(pages) - 1, x, y)
        sx += s
        shelf = max(shelf, s)
    return pages, place


# ---- sample scenes (the live preview's backgrounds) ------------------------------------------------------------------
def scene(kind, w=128, h=128, seed=7):
    rng = np.random.default_rng(seed)
    yy = np.linspace(0, 1, h)[:, None] * np.ones((1, w))
    img = np.zeros((h, w, 3), np.float32)
    horizon = 0.52
    if kind == "dark":       # dusk over a dark forest
        sky_top, sky_bot = np.array([0.10, 0.13, 0.19]), np.array([0.20, 0.20, 0.25])
        g_top, g_bot = np.array([0.08, 0.11, 0.08]), np.array([0.04, 0.06, 0.04])
    else:                    # bright day over snow and sand
        sky_top, sky_bot = np.array([0.62, 0.76, 0.90]), np.array([0.88, 0.92, 0.95])
        g_top, g_bot = np.array([0.93, 0.92, 0.88]), np.array([0.80, 0.75, 0.62])
    t = np.clip(yy / horizon, 0, 1)[..., None]
    sky = sky_top * (1 - t) + sky_bot * t
    tg = np.clip((yy - horizon) / (1 - horizon), 0, 1)[..., None]
    ground = g_top * (1 - tg) + g_bot * tg
    # soft value noise (two octaves) for texture
    def noise(n):
        small = rng.random((n, n)).astype(np.float32)
        big = np.kron(small, np.ones((h // n, w // n), np.float32))
        k = np.ones(5, np.float32) / 5
        for _ in range(2):
            big = np.apply_along_axis(lambda m: np.convolve(m, k, mode="same"), 0, big)
            big = np.apply_along_axis(lambda m: np.convolve(m, k, mode="same"), 1, big)
        return big - big.mean()
    nz = noise(16) * 0.6 + noise(32) * 0.4
    # a ragged tree / dune line at the horizon
    edge = horizon + 0.04 * np.sin(np.linspace(0, 9, w)) + 0.05 * (rng.random(w) - 0.5)
    below = (yy >= edge[None, :])[..., None]
    img = np.where(below, ground, sky)
    amp = 0.10 if kind == "dark" else 0.06
    img = img + nz[..., None] * amp * (1.0 if kind == "dark" else 1.0)
    return np.clip(img, 0, 1)


def write_rgb_dds(path, rgb):
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import admin_skin as AS
    h, w, _ = rgb.shape
    img = AS.Img(w, h)
    for y in range(h):
        for x in range(w):
            r, g, b = rgb[y, x]
            img.px[y * w + x] = [float(r), float(g), float(b), 1.0]
    AS.write_dds_dxt5(path, img)


def main():
    os.makedirs(OUT, exist_ok=True)
    cells = []
    for t in range(1, RING_T_MAX + 1):
        for D in range(2 * t + 1, RING_MAX + 1):
            cells.append((("r", D, t), shape(coverage_ring(D, t))))
    for D in range(1, DISC_MAX + 1):
        cells.append((("d", D, 0), shape(coverage_disc(D))))
    pages, place = pack(cells)
    used = int(np.nonzero(pages[-1].any(axis=1))[0].max()) + 2           # the last page: cut to a power of two
    hh = 4
    while hh < used:
        hh *= 2
    pages[-1] = pages[-1][:hh].copy()
    names = []
    for i, pg in enumerate(pages):
        name = "atlas_%d.dds" % i
        write_alpha_dds(OUT + "/" + name, pg)
        names.append(REL + name)
        np.save(os.environ.get("TEMP", "/tmp") + "/crosshair_atlas_%d.npy" % i, pg)
    write_rgb_dds(OUT + "/scene_dark.dds", scene("dark"))
    write_rgb_dds(OUT + "/scene_light.dds", scene("light", seed=11))
    # Java table
    ring = [-1] * ((RING_T_MAX + 1) * (RING_MAX + 1))
    disc = [-1] * (DISC_MAX + 1)
    for (k, D, t), (pg, x, y) in place.items():
        v = (pg << 24) | (y << 12) | x
        if k == "r":
            ring[t * (RING_MAX + 1) + D] = v
        else:
            disc[D] = v
    def arr(a):
        lines, row = [], []
        for v in a:
            row.append(str(v))
            if len(row) == 24:
                lines.append("        " + ", ".join(row) + ",")
                row = []
        if row:
            lines.append("        " + ", ".join(row) + ",")
        return "\n".join(lines)
    src = """// GENERATED by Source/tools/crosshair_atlas.py - where each anti-aliased ring / disc of the crosshair sits in the
// texture pages under data/dev/dfdata/texture/dds/gui/dfcrosshair/ (white, alpha = coverage, drawn 1:1 and tinted).
// Do not edit: change the script, rerun it, then build_ui.sh. Pure Java.
public final class DfCrosshairAtlas {
    private DfCrosshairAtlas() {
    }

    public static final String[] PAGES = {%s};
    public static final String SCENE_DARK = "%sscene_dark.dds", SCENE_LIGHT = "%sscene_light.dds";
    public static final int SCENE_W = 128, SCENE_H = 128;
    public static final int PAGE = %d;
    /** largest ring diameter / thickness and disc diameter in the pages */
    public static final int RING_MAX = %d, RING_T_MAX = %d, DISC_MAX = %d;

    /** packed page << 24 | y << 12 | x of ring (d, t), or -1 */
    public static int ring(int d, int t) {
        if (t < 1 || t > RING_T_MAX || d < 1 || d > RING_MAX) return -1;
        return RING[t * (RING_MAX + 1) + d];
    }

    /** packed page << 24 | y << 12 | x of disc d, or -1 */
    public static int disc(int d) {
        if (d < 1 || d > DISC_MAX) return -1;
        return DISC[d];
    }

    public static int page(int v) {
        return v >>> 24;
    }

    public static int x(int v) {
        return v & 0xFFF;
    }

    public static int y(int v) {
        return (v >>> 12) & 0xFFF;
    }

    private static final int[] RING = {
%s
    };
    private static final int[] DISC = {
%s
    };
}
""" % (", ".join('"%s"' % n for n in names), REL, REL, PAGE, RING_MAX, RING_T_MAX, DISC_MAX, arr(ring), arr(disc))
    with open(JAVA, "w", encoding="utf-8", newline="\n") as f:
        f.write(src)
    print("pages: %d, cells: %d (rings %d), java table -> %s" % (len(pages), len(cells), sum(1 for c in cells if c[0][0] == "r"), JAVA))


if __name__ == "__main__":
    main()
