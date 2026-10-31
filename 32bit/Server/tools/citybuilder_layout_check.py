r"""Check render of the City Builder window after the 2026-10-22 fix batch (owner screenshot images/33.webp at ~1527 x 784:
clipped words, the category label over the Map / List row, legend and hint over each other and over the map, the world
showing through, no reflow). A port of DfUiCityBuilder.build() / titleBar() / rail() / centre() / map() / details() /
ordersCard() - same numbers, same measured-text rules (Segoe UI at the client's pixel sizes) - drawn at a window size.
Every text is drawn into its box and the script asserts that the measured text fits that box (fit() elides only as the
last resort, and says so), that the cards / rail / centre never overlap, and that the map, legend and hint rows are
separate.

  python -I 32bit/Server/tools/citybuilder_layout_check.py
Renders Source/override_ui/citybuilder_mockups/layout_<w>x<h>.png and layout_sizes.png.
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import citybuilder_mockups as C
import citybuilder_maps as CM
import actionbar_mockups as M
from PIL import Image, ImageDraw, ImageFont

OUT = C.OUT
G, SUM_H, RAIL_W, ORD_H, ORD_MIN, LEGEND_H = 8, 40, 216, 156, 100, 46
EDGE, TITLE_H = 12, 48
FONTS = {400: "C:/Windows/Fonts/segoeui.ttf", 600: "C:/Windows/Fonts/seguisb.ttf", 700: "C:/Windows/Fonts/segoeuib.ttf"}
_F = {}


import newui_metrics as NM  # noqa: E402  (the game's real text metrics: dhe sizes are points, calibrated 2026-10-23)


def font(size, weight):
    return NM.font(size, weight, False)


class Win:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        self.d = ImageDraw.Draw(self.im)
        self.elided = []
        self.boxes = []

    def tw(self, t, size, weight):
        return int(round(self.d.textlength(t, font=font(size, weight))))

    def fit(self, t, w, size):
        if self.tw(t, size, 700) <= w:
            return t
        s = t
        while len(s) > 1 and self.tw(s + "...", size, 700) > w:
            s = s[:-1]
        self.elided.append(t)
        return s + "..."

    def text(self, x, y, w, h, t, size, weight, col, right=False, centre=False):
        if not t:
            return
        m = self.tw(t, size, weight)
        assert m <= w + 1, ("text does not fit its box", t, m, w)
        ax = x + w if right else x + w / 2 if centre else x
        self.d.text((ax, y + h / 2), t, font=font(size, weight), fill=col, anchor="rm" if right else "mm" if centre else "lm")

    def rect(self, x, y, w, h, fill, outline=None, r=0):
        if r:
            self.d.rounded_rectangle((x, y, x + w - 1, y + h - 1), radius=r, fill=fill, outline=outline)
        else:
            self.d.rectangle((x, y, x + w - 1, y + h - 1), fill=fill, outline=outline)

    def button(self, x, y, w, h, t, primary=False, size=13, disabled=False):
        self.rect(x, y, w, h, C.ACCENT if primary else (52, 58, 68, 255), None if primary else C.BORDER, 6)
        # the toolkit clips a button's text to its inner area (newui_metrics: ~9 px a side); demand the skin's 12
        self.text(x + NM.BUTTON_SAFE_PAD, y, w - 2 * NM.BUTTON_SAFE_PAD, h, t, size, 700, C.MUTED if disabled else C.TEXT, centre=True)

    def btnW(self, t, size):
        return self.tw(t, size, 700) + 30

    def chip(self, x, y, t, col):
        w = self.tw(t, 12, 700) + 16
        self.rect(x, y, w, 22, (52, 58, 68, 255))
        self.rect(x, y + 20, w, 2, col)
        self.text(x + 8, y, w - 8, 22, t, 12, 700, col)
        return w

    def q(self, x, y):
        self.d.ellipse((x, y, x + 21, y + 21), outline=C.DIM)
        self.d.text((x + 11, y + 11), "?", font=font(12, 700), fill=C.DIM, anchor="mm")

    def card(self, x, y, w, h):
        self.rect(x, y, w, h, C.CARD, C.BORDER, 8)
        self.boxes.append(("card", x, y, w, h))


def render(W, H, sel_res, sel_n=0, health=None, orders=(), modules=4820):
    C.example_state()
    try:
        C.spot("r_clan church alfar")["state"] = "building"     # the order rising in the orders card
    except IndexError:
        pass
    s = C.spot(sel_res, sel_n)
    if sel_res == "r_clan keep alfar":                     # built and at its highest level (from the 18705 answer)
        s["level"], s["max"], s["state"], s["maxed"] = 2, 2, "built", True
    w = Win(W, H)
    # frame: title bar + edge; client = window minus them
    w.rect(0, 0, W, H, C.WIN, C.IN_BORDER, 10)
    cx0, cy0 = EDGE, TITLE_H
    cw, ch = W - 2 * EDGE, H - TITLE_H - EDGE
    # title bar (titleBar)
    t = w.tw("City Builder", 18, 700)
    w.text(EDGE + G, 0, t + 8, TITLE_H, "City Builder", 18, 700, C.TEXT)
    bx = W - EDGE - G - 24 - 8 - 22 - 6
    cams = ["Near", "Medium", "Far"]
    bw = [w.btnW(c, 13) for c in cams]
    x0 = bx - sum(b + 4 for b in bw)
    lw = w.tw("Camera", 12, 600)
    cityX = EDGE + G + t + 14
    cityW = max(0, x0 - lw - 12 - cityX)
    if cityW > 40:
        w.text(cityX, 2, cityW, TITLE_H, w.fit(C.CITY, cityW, 15), 15, 600, C.DIM)
    w.text(x0 - lw - 8, 0, lw + 4, TITLE_H, "Camera", 12, 600, C.DIM)
    x = x0
    for i, c in enumerate(cams):
        w.button(x, (TITLE_H - 26) // 2, bw[i], 26, c, primary=i == 1)
        x += bw[i] + 4
    w.q(bx + 2, (TITLE_H - 22) // 2)
    w.d.text((W - EDGE - G - 12, TITLE_H // 2), "X", font=font(14, 700), fill=C.DIM, anchor="mm")
    # client: opaque body
    body = Image.new("RGBA", (cw, ch), C.WIN)
    cl = Win(cw, ch)
    cl.im = body
    cl.d = ImageDraw.Draw(body)
    cl.elided = w.elided
    # summary strip
    cl.rect(0, 0, cw, SUM_H, C.BAR)
    built = sum(1 for p in C.SPOTS if p["state"] == "built")
    ready = sum(1 for p in C.SPOTS if p["state"] == "ready")
    mod = "Modules in your backpack: %s" % format(modules, ",")
    mw = cl.tw(mod, 13, 600)
    modX = cw - 16 - 22 - 8 - mw
    x = RAIL_W + 16
    for txt, col in (("%d / %d built" % (built, len(C.SPOTS)), C.OK), ("%d can be built now" % ready, C.ACCENT),
                     ("%d in your orders" % len(orders) if orders else None, C.TEXT)):
        if txt is None:
            continue
        need = cl.tw(txt, 12, 700) + 16
        if x + need > modX - 40:
            break
        x += cl.chip(x, 9, txt, col) + 8
    cl.text(modX, 0, mw + 4, SUM_H, mod, 13, 600, C.TEXT)
    cl.q(cw - 16 - 22, 9)
    # rail
    cl.rect(0, SUM_H, RAIL_W, ch - SUM_H, C.RAIL)
    rows = [None] + [c for c in C.CAT_ORDER if any(p["cat"] == c for p in C.SPOTS)]
    rh = min(34, max(24, (ch - SUM_H - 24) // max(1, len(rows))))
    y = SUM_H + 12
    for c in rows:
        n = [p for p in C.SPOTS if c is None or p["cat"] == c]
        on = c is None
        cl.rect(8, y, RAIL_W - 16, rh - 4, C.ACCENT_DIM if on else C.RAIL, None, 6)
        tx = 16 if c is None else 40
        if c is not None:
            ic = cat_icon(c)                                # the game's category icon (r_Clan City Category_<n>)
            if ic is not None:
                body.alpha_composite(ic, (14, y + (rh - 4 - 20) // 2))
        count = "%d/%d" % (sum(1 for p in n if p["state"] == "built"), len(n))
        cwd = cl.tw(count, 12, 400) + 4
        dot = 16 if any(p["state"] == "ready" for p in n) else 0
        nameW = RAIL_W - 16 - tx - cwd - dot - 6
        name = "All structures" if c is None else C.CAT_NAMES[c]
        cl.text(tx, y, nameW, rh - 4, cl.fit(name, nameW, 15), 15, 600 if on else 400, C.TEXT)
        cl.text(RAIL_W - 14 - cwd, y, cwd, rh - 4, count, 12, 400, C.DIM)
        if dot:
            cl.d.ellipse((RAIL_W - 14 - cwd - 16, y + (rh - 16) // 2, RAIL_W - 14 - cwd - 4, y + (rh - 16) // 2 + 12), fill=C.ACCENT)
        y += rh
    assert y <= ch, ("rail rows run off the bottom", y, ch)
    # right column
    rightW = max(320, min(400, cw * 30 // 100))
    rx = cw - rightW - 16
    cx, cwid = RAIL_W + 16, rx - 16 - (RAIL_W + 16)
    cy, chh = SUM_H + 12, ch - SUM_H - 12 - 12
    # centre: tabs + filters
    t1, t2 = cl.btnW("Map", 12), cl.btnW("List", 12)
    cl.button(cx, cy, t1, 26, "Map", primary=True, size=12)
    cl.button(cx + t1 + 4, cy, t2, 26, "List", size=12)
    fl = ["Can build", "Built", "Locked"]
    fw = [cl.btnW(f, 12) for f in fl]
    total = 26 + sum(f + 4 for f in fw)
    wide = t1 + t2 + 4 + 16 + total <= cwid
    fx, fy = (cx + cwid - total, cy) if wide else (cx, cy + 32)
    for f, wd in zip(fl, fw):
        cl.button(fx, fy, wd, 26, f, primary=True, size=12)
        fx += wd + 4
    cl.q(fx, fy + 2)
    top = 36 if wide else 68
    my, mh = cy + top, chh - top
    # map: ground fills the area, the aerial square in the middle, legend + hint rows below
    areaH = max(120, mh - LEGEND_H)
    side = max(120, min(cwid, areaH))
    ox, oy = (cwid - side) // 2, (areaH - side) // 2
    cl.rect(cx, my, cwid, areaH, C.GROUND)
    _, pic, half = CM.picture(C.PLAN)
    body.alpha_composite(pic.resize((side, side), Image.BILINEAR).convert("RGBA"), (cx + ox, my + oy))
    sc = (side / 2) / half
    for p in C.SPOTS:
        px, py = cx + ox + side / 2 + p["x"] * sc, my + oy + side / 2 - p["z"] * sc
        dot = {"built": "built", "ready": "ready", "locked": "locked", "building": "building", "ordered": "building"}[p["state"]]
        body.alpha_composite(art("city_dot_" + dot), (int(px) - 8, int(py) - 8))
        if p is s:
            body.alpha_composite(art("city_sel", 28), (int(px) - 14, int(py) - 14))
    ly = my + areaH + 4
    lx = cx
    for txt, col in (("Built", "built"), ("Building", "building"), ("Can build", "ready"), ("Locked", "locked")):
        tw_ = cl.tw(txt, 12, 400)
        if lx + 20 + tw_ > cx + cwid:
            break
        body.alpha_composite(art("city_dot_" + col), (lx, ly + 2))
        cl.text(lx + 20, ly, tw_ + 6, 20, txt, 12, 400, C.DIM)
        lx += 20 + tw_ + 16
    hint = "Click a spot to select it - the camera flies there"
    hint = hint if cl.tw(hint, 12, 400) <= cwid else "Click a spot: the camera flies there"
    cl.text(cx, ly + 22, cwid, 20, cl.fit(hint, cwid, 12), 12, 400, C.DIM)
    assert ly + 42 <= cy + chh + 1, ("legend / hint below the centre", ly, cy + chh)
    # orders + details
    ordH = max(ORD_MIN, min(ORD_H, ch - SUM_H - 36 - 440))
    detH = ch - SUM_H - 12 - ordH - 12 - 12
    details(cl, rx, SUM_H + 12, rightW, detH, s, health, modules)
    orders_card(cl, rx, ch - ordH - 12, rightW, ordH, orders)
    # no overlaps between rail, centre and the two cards
    regions = [("rail", 0, SUM_H, RAIL_W, ch - SUM_H), ("centre", cx, cy, cwid, chh)] + [b[:5] for b in cl.boxes]
    for i in range(len(regions)):
        for j in range(i + 1, len(regions)):
            a, b = regions[i], regions[j]
            assert a[1] + a[3] <= b[1] or b[1] + b[3] <= a[1] or a[2] + a[4] <= b[2] or b[2] + b[4] <= a[2], ("overlap", a, b)
    w.im.alpha_composite(body, (cx0, cy0))
    return w.im, w.elided


def art(name, size=16):
    return M.load("gui/dfui/hud/%s.dds" % name).resize((size, size), Image.LANCZOS) if size != 16 else M.load("gui/dfui/hud/%s.dds" % name)


def cat_icon(cat):
    o = C.CATS.index(cat)
    rel = C.TREE_MAP.get("r_clan city category_%d" % (2 if o == 0 else o), (None, 0))[0]
    if not rel:
        return None
    try:
        return M.load(rel).resize((20, 20), Image.LANCZOS)
    except Exception:
        return None


def details(w, x, y, cw, h, s, health, modules):
    w.card(x, y, cw, h)
    d = w.d
    ic = None
    if s.get("icon"):
        try:
            ic = M.load(s["icon"]).resize((64, 64), Image.LANCZOS)
        except Exception:
            ic = None
    if ic:
        w.im.alpha_composite(ic, (x + 16, y + 16))
    title = s["name"] + (" (%s)" % s["variant"] if s.get("variant") else "")
    w.text(x + 92, y + 12, cw - 104, 26, w.fit(title, cw - 108, 17), 16, 700, C.TEXT)
    w.text(x + 92, y + 38, cw - 104, 18, C.CAT_NAMES[s["cat"]], 12, 400, C.DIM)
    st = s["state"]
    stt = {"built": "Built", "ready": "Can build", "locked": "Locked"}[st]
    if st == "built":
        stt += " - max level" if s.get("maxed") else " - level %d" % (s["level"] + 1)
    w.chip(x + 92, y + 60, stt, C.OK if st == "built" else C.DIM if st == "locked" else C.ACCENT)
    yy = y + 98
    w.text(x + 16, yy, 60, 20, "Level", 13, 600, C.DIM)
    if s.get("maxed"):
        w.text(x + 76, yy, cw - 92, 20, "level %d - the highest, nothing to upgrade" % (s["level"] + 1), 12, 400, C.DIM)
    elif s["max"] <= 0:
        w.text(x + 76, yy, cw - 92, 20, "single level - no upgrades", 12, 400, C.DIM)
    else:
        for i in range(min(8, s["max"] + 1)):
            w.rect(x + 76 + i * 34, yy + 6, 30, 8, C.OK if i <= s["level"] else (52, 58, 68, 255))
        w.text(x + 76 + min(8, s["max"] + 1) * 34 + 4, yy, 80, 20, "%d of %d" % (s["level"] + 1, s["max"] + 1), 12, 400, C.DIM)
    if st == "built" and health:
        yy += 24
        hv, hm = health
        w.text(x + 16, yy, 60, 20, "Health", 13, 600, C.DIM)
        w.text(x + 76, yy, cw - 92, 20, w.fit("%s / %s  (%d%%)" % (format(hv, ","), format(hm, ","), round(100.0 * hv / hm)), cw - 92, 13), 13, 600, C.WARN)
    yy += 28
    w.rect(x + 16, yy, cw - 32, 1, C.BORDER)
    yy += 12
    cost = int(s.get("cost") or 0)
    w.text(x + 16, yy, 60, 20, "Cost", 13, 600, C.DIM)
    w.text(x + 102, yy, cw - 150, 20, "%d Module Building" % cost, 14, 700, C.TEXT)
    w.q(x + cw - 38, yy)
    yy += 22
    enough = modules >= cost
    w.text(x + 102, yy, cw - 118, 18, ("You carry %s - enough" % format(modules, ",")) if enough else "You carry %s - %s short" % (format(modules, ","), format(cost - modules, ",")), 12, 600, C.OK if enough else C.WARN)
    yy += 18
    w.text(x + 102, yy, cw - 118, 18, w.fit("Paid when the build starts.", cw - 118, 12), 12, 400, C.DIM)
    yy += 26
    w.rect(x + 16, yy, cw - 32, 1, C.BORDER)
    yy += 12
    w.text(x + 16, yy, 60, 20, "Needs", 13, 600, C.DIM)
    w.q(x + cw - 38, yy)
    pre = s["pre"]
    if not pre:
        w.text(x + 76, yy, cw - 120, 20, "nothing", 13, 400, C.DIM)
        yy += 22
    by0 = h - 128
    maxNeeds = max(1, (by0 - (70 if st == "locked" else 34) - (yy - y)) // 22)
    if len(pre) > maxNeeds:
        maxNeeds -= 1
    missing = {r for r, _ in s["missing"]}
    for r, l in pre[:maxNeeds]:
        met = r not in missing or st != "locked"
        nm = C.display(r)[0] + (" level %d" % (l + 1) if l > 0 else "")
        w.im.alpha_composite(art("city_ok" if met else "city_no"), (x + 76, yy + 2))
        w.text(x + 98, yy, cw - 114, 20, w.fit(nm + ("" if met else "  - not yet"), cw - 114, 14), 14, 400, C.TEXT if met else C.WARN)
        yy += 22
    if len(pre) > maxNeeds:
        w.text(x + 98, yy, cw - 114, 20, w.fit("+ %d more - hover the spot on the map" % (len(pre) - maxNeeds), cw - 114, 12), 12, 400, C.DIM)
        yy += 22
    by = y + h - 128
    if st == "locked":
        w.rect(x + 16, by - 64, cw - 32, 54, (60, 43, 16, 255))
        w.rect(x + 16, by - 64, 3, 54, C.WARN)
        why = "Build the " + C.display(s["missing"][0][0])[0] + " first." if s["missing"] else "Not offered by the server yet."
        w.text(x + 28, by - 58, cw - 52, 20, w.fit(why, cw - 52, 12), 12, 600, C.WARN)
    assert yy <= by - (70 if st == "locked" else 4) + 1, ("needs run into the reason / button block", yy, by)
    btn = {"ready": "Build  -  %d modules" % cost, "locked": "Locked"}.get(st, "Fully built")
    w.button(x + 16, by + 44, cw - 32, 40, btn, primary=st == "ready", size=15, disabled=st != "ready")
    hw = (cw - 40) // 2
    fly = "Fly camera here" if w.btnW("Fly camera here", 13) <= hw else "Fly here"
    nxt = "Next one like this" if w.btnW("Next one like this", 13) <= hw else "Next like this" if w.btnW("Next like this", 13) <= hw else "Next"
    w.button(x + 16, by + 92, hw, 28, fly)
    w.button(x + 24 + hw, by + 92, hw, 28, nxt)


def orders_card(w, x, y, cw, h, orders):
    w.card(x, y, cw, h)
    tw = w.tw("Your orders", 16, 700)
    w.text(x + 14, y + 8, tw + 6, 22, "Your orders", 16, 700, C.TEXT)
    w.q(x + 14 + tw + 10, y + 9)
    yy = 38
    if not orders:
        w.text(x + 14, y + yy, cw - 28, 20, w.fit("Nothing ordered yet. Pick a spot that can be built and press Build.", cw - 28, 12), 12, 400, C.DIM)
    for name, right, col, bar in orders:
        if yy + 22 > h:
            break
        rw = max(w.tw(right, 12, 600), w.tw("99 s left", 12, 600)) + 6
        w.text(x + 14, y + yy, cw - 28 - rw - 8, 20, w.fit(name, cw - 28 - rw - 8, 14), 14, 700, C.TEXT)
        w.text(x + cw - 14 - rw, y + yy, rw, 20, right, 12, 600, col, right=True)
        if bar is not None:
            w.rect(x + 14, y + yy + 21, cw - 28, 5, (52, 58, 68, 255))
            w.rect(x + 14, y + yy + 21, max(2, int((cw - 28) * bar)), 5, col)
            yy += 32
        else:
            yy += 24


def main():
    orders = [("Clan Church (Alfar)", "6 s left", C.WARN, 0.6), ("Clan Bank", "done", C.OK, None)]
    cases = [((920, 680), "r_clan keep alfar", 0, (32000, 40000), orders),
             ((1120, 760), "r_clan wall alfar_03", 0, None, orders),
             ((1527, 784), "r_clan workbench", 0, None, orders)]
    pics = []
    for (W, H), res, n, hp, od in cases:
        im, el = render(W, H, res, n, hp, od)
        out = OUT + "/layout_%dx%d.png" % (W, H)
        im.save(out)
        pics.append((W, H, im, el))
        print(out, "elided:", el or "none")
    pad = 24
    SW = max(p[0] for p in pics) + 2 * pad
    SH = sum(p[1] + 40 for p in pics) + pad
    sheet = Image.new("RGBA", (SW, SH), (78, 70, 58, 255))
    d = ImageDraw.Draw(sheet)
    y = pad
    for W, H, im, el in pics:
        d.text((pad, y + 4), "%d x %d%s" % (W, H, ("   elided: " + ", ".join(el)) if el else "   nothing elided"), font=font(16, 700), fill=C.TEXT)
        sheet.alpha_composite(im, (pad, y + 32))
        y += H + 40
    sheet.save(OUT + "/layout_sizes.png")
    print(OUT + "/layout_sizes.png")


if __name__ == "__main__":
    main()
