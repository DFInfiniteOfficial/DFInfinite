r"""Mock-ups of the City Builder overhaul (design before build). Same look as the /admin window, the action bar and its
settings window: dark panels, one blue accent, Segoe UI, 8 px grid. The holding is real: Mar Shral's plan
(data/dev/dfdata/xml-files/server/city/mar shral.xml: every build spot, its category, position and prerequisites) and
the game's own icons and base costs (resourcetree.xml). The build state shown is an example.

  python -I 32bit/Server/tools/citybuilder_mockups.py
Renders into Source/override_ui/citybuilder_mockups/.
"""
import math, os, sys
import xml.etree.ElementTree as ET
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

ROOT = M.ROOT
CLIENT_SRC = M.CLIENT_SRC
OUT = CLIENT_SRC + "/override_ui/citybuilder_mockups"
PLAN = ROOT + "/data/dev/dfdata/xml-files/server/city/mar shral.xml"
TREE = ROOT + "/data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml"
FB, FS = M.FB, M.FS
FR = "C:/Windows/Fonts/segoeui.ttf"
TEXT, DIM, ACCENT, WARN = M.TEXT, M.DIM, M.ACCENT, M.WARN
MUTED = (107, 116, 131, 255)
OK = (34, 197, 94, 255)
DANGER = (239, 68, 68, 255)
WIN, BAR, RAIL, CARD = (30, 33, 38, 255), (39, 43, 50, 255), (26, 29, 34, 255), (42, 47, 55, 255)
BORDER, IN_BORDER = (58, 65, 75, 255), (75, 85, 99, 255)
GROUND = (24, 28, 33, 255)
ACCENT_DIM = (31, 58, 102, 255)

# ---- names and categories (same rules as DfUiCityPlan.java) ------------------------------------------------------------
CATS = ["NONE", "WALLS", "EXTRAS", "GUARD_TOWERS", "CANNONS", "RESOURCES", "HOUSING", "CRAFTING", "TRADE", "WONDERS",
        "TOWERS", "HARBOUR", "GUILDS", "KEEPS", "RELIGION", "PALISADES", "TRANSPORTATION"]
CAT_NAMES = {"KEEPS": "Keep", "WALLS": "Walls", "TOWERS": "Towers", "GUARD_TOWERS": "Guard towers", "CANNONS": "Cannons",
             "HOUSING": "Housing", "CRAFTING": "Crafting", "TRADE": "Trade", "GUILDS": "Guilds", "RELIGION": "Religion",
             "RESOURCES": "Resources", "WONDERS": "Wonders", "HARBOUR": "Harbour", "EXTRAS": "Extras",
             "PALISADES": "Palisades", "TRANSPORTATION": "Transport", "NONE": "Clan stone"}
CAT_ORDER = ["KEEPS", "WALLS", "TOWERS", "GUARD_TOWERS", "CANNONS", "HOUSING", "CRAFTING", "TRADE", "GUILDS", "RELIGION",
             "RESOURCES", "HARBOUR", "TRANSPORTATION", "PALISADES", "WONDERS", "EXTRAS"]
RACES = {"alfar", "human", "humans", "dwarf", "dwarven", "dwarves", "mirdain", "orc", "orcs", "orcish", "mahirim"}
SPAWN = {"metal": "Metal mine", "stone": "Quarry", "timber": "Lumber camp", "farm": "Farm"}


def display(name):
    """'r_clan wall tower alfar_02' -> ('Wall tower', 2); 'r_clan tower cannon alfar acid base' -> ('Acid cannon', 0)"""
    s = name.lower().strip()
    if s.startswith("r_"):
        s = s[2:]
    variant = 0
    if len(s) > 3 and s[-3] == "_" and s[-2:].isdigit():
        variant = int(s[-2:]); s = s[:-3]
    if s.startswith("clanstone"):
        return "Clan stone", 0
    wonder = s.startswith("wonder ")
    if wonder:
        s = s[7:]
    if s.startswith("clan "):
        s = s[5:]
    words = [w for w in s.split() if w not in RACES]
    if words[:1] == ["spawn"] and len(words) > 1:
        return SPAWN.get(words[1], words[1].capitalize() + " node"), variant
    if words[:2] == ["tower", "cannon"]:
        rest = [w for w in words[2:] if w != "base"]
        return ((" ".join(rest) + " cannon").capitalize() if rest else "Cannon"), variant
    text = " ".join(words)
    text = text[:1].upper() + text[1:]
    return ("Wonder: " + text.title()) if wonder else text, variant


def tree():
    r = ET.parse(TREE).getroot()
    m = {}
    for it in r.iter("SFListItem"):
        n = it.find("SFName/SFString")
        if n is None:
            continue
        ic = it.find("SFIconFileName/SFString"); c = it.find("SFBaseCostValue/SFFloat")
        m[n.get("Value").lower()] = (ic.get("Value").replace("//", "/") if ic is not None else None, float(c.get("Value")) if c is not None else 0.0)
    return m


def plan():
    r = ET.parse(PLAN).getroot()
    c = r.find("SFPosition/SFVector3")
    cx, cz = float(c.get("X")), float(c.get("Z"))
    spots = []
    for i, e in enumerate(r.iter("ElementInfo")):
        p = e.find("SFPosition/SFVector3")
        pre = [(q.get("Resource").lower(), int(q.get("Level"))) for q in e.iter("SFPair")]
        spots.append(dict(i=i, cat=e.get("Category")[9:], res=e.get("ResourceTypeName").lower(),
                          x=float(p.get("X")) - cx, z=float(p.get("Z")) - cz, pre=pre))
    return r.get("Name"), float(r.get("Radius")), spots


TREE_MAP = tree()
CITY, RADIUS, SPOTS = plan()
MAXLEVEL = {"r_clan keep alfar": 3, "r_clan wall entrance alfar": 1, "r_clan church alfar": 2, "r_clan barracks alfar": 2,
            "r_clan smithy": 1}


def example_state(building=None, ordered=None):
    """an example holding: clan stone, bank, general store built; keep level 1 (of 3); the rest from the rules"""
    lvl = {}
    for s in SPOTS:
        lvl[s["i"]] = -1
    def first(res):
        return next(s for s in SPOTS if s["res"] == res)
    for res, l in (("r_clanstone city", 0), ("r_clan bank", 0), ("r_clan general store", 0), ("r_clan keep alfar", 1)):
        lvl[first(res)["i"]] = l
    built = {}
    for s in SPOTS:
        if lvl[s["i"]] >= 0:
            built[s["res"]] = max(built.get(s["res"], -1), lvl[s["i"]])
    for s in SPOTS:
        s["level"] = lvl[s["i"]]
        s["max"] = MAXLEVEL.get(s["res"], 0)
        missing = [(r, l) for r, l in s["pre"] if built.get(r, -1) < l]
        s["missing"] = missing
        if s["level"] >= 0:
            s["state"] = "built"
        elif missing:
            s["state"] = "locked"
        else:
            s["state"] = "ready"
        s["name"], s["variant"] = display(s["res"])
        s["icon"], s["cost"] = TREE_MAP.get(s["res"], (None, 0.0))
    if building is not None:
        building["state"] = "building"
    if ordered is not None:
        ordered["state"] = "ordered"


def spot(res, n=0):
    return [s for s in SPOTS if s["res"] == res][n]


# ---- drawing --------------------------------------------------------------------------------------------------------------
W, H = 1040, 700
TITLE_H = 48
SUM_H = 40
LEFT_W = 216
RIGHT_W = 360
G = 8


def f(path, pt):
    return M.font(path, pt)


class Win:
    def __init__(self, w=W, h=H):
        self.w, self.h = w, h
        self.im = Image.new("RGBA", (w, h), WIN)
        self.d = ImageDraw.Draw(self.im)

    def chrome(self, cam=1):
        d, w = self.d, self.w
        d.rectangle((0, 0, w - 1, TITLE_H - 1), fill=BAR)
        d.line((0, TITLE_H - 1, w, TITLE_H - 1), fill=BORDER)
        d.text((20, TITLE_H / 2), "City Builder", font=f(FB, 18), fill=TEXT, anchor="lm")
        tw = d.textlength("City Builder", font=f(FB, 18))
        d.text((20 + tw + 12, TITLE_H / 2 + 1), CITY, font=f(FS, 15), fill=DIM, anchor="lm")
        # camera distance
        x = w - 56 - 3 * 70 - 70
        d.text((x, TITLE_H / 2), "Camera", font=f(FS, 12), fill=DIM, anchor="lm")
        for i, t in enumerate(["Near", "Medium", "Far"]):
            self.btn(x + 56 + i * 70, 12, 66, t, i == cam, h=24, size=12)
        self.q(x + 56 + 3 * 70 + 2, 16)
        d.line((w - 40, 16, w - 24, 32), fill=DIM, width=2); d.line((w - 24, 16, w - 40, 32), fill=DIM, width=2)
        # grip
        for k, c in ((3, TEXT), (7, DIM), (11, MUTED)):
            d.line((w - 2 - k, self.h - 2, w - 2, self.h - 2 - k), fill=c, width=1)
        d.rectangle((0, 0, w - 1, self.h - 1), outline=(74, 82, 96, 255))

    def btn(self, x, y, w, t, primary=False, danger=False, h=28, size=13, disabled=False, ghost=False):
        d = self.d
        fill = (ACCENT if primary else DANGER if danger else (58, 65, 75, 255))
        if disabled:
            fill = (44, 49, 57, 255)
        if ghost:
            d.rounded_rectangle((x, y, x + w, y + h), radius=6, outline=IN_BORDER)
        else:
            d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=fill, outline=fill if (primary or danger) else IN_BORDER)
        d.text((x + w / 2, y + h / 2), t, font=f(FB, size), fill=MUTED if disabled else TEXT, anchor="mm")

    def q(self, x, y):
        d = self.d
        d.ellipse((x, y, x + 16, y + 16), fill=ACCENT_DIM, outline=ACCENT)
        d.text((x + 8, y + 8), "?", font=f(FB, 11), fill=TEXT, anchor="mm")

    def card(self, x, y, w, h, title=None, hint=False):
        d = self.d
        d.rounded_rectangle((x, y, x + w, y + h), radius=8, fill=CARD, outline=BORDER)
        if title:
            d.text((x + 14, y + 18), title, font=f(FB, 14), fill=TEXT, anchor="lm")
            if hint:
                self.q(x + 14 + d.textlength(title, font=f(FB, 14)) + 8, y + 10)

    def chip(self, x, y, text, colour, fill=None, size=12):
        d = self.d
        tw = d.textlength(text, font=f(FB, size))
        d.rounded_rectangle((x, y, x + tw + 16, y + 22), radius=11, fill=fill or (colour[0] // 5, colour[1] // 5, colour[2] // 5, 255), outline=colour)
        d.text((x + 8 + tw / 2, y + 11), text, font=f(FB, size), fill=colour, anchor="mm")
        return tw + 16

    def icon(self, rel, x, y, s):
        if not rel:
            self.d.rounded_rectangle((x, y, x + s, y + s), radius=4, fill=(52, 58, 68, 255))
            return
        try:
            ic = M.load(rel).resize((s, s), Image.LANCZOS)
            self.im.alpha_composite(ic, (int(x), int(y)))
        except Exception:
            self.d.rounded_rectangle((x, y, x + s, y + s), radius=4, fill=(52, 58, 68, 255))

    def tooltip(self, x, y, lines, w=330):
        h = 12 + 18 * len(lines)
        self.d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=(21, 24, 28, 250), outline=ACCENT)
        for i, (t, c) in enumerate(lines):
            self.d.text((x + 10, y + 7 + 18 * i), t, font=f(FS, 12), fill=c)

    def save(self, name):
        pad = 20
        bg = Image.new("RGBA", (self.w + 2 * pad, self.h + 2 * pad), (19, 22, 26, 255))
        bg.alpha_composite(self.im, (pad, pad))
        bg = bg.resize((bg.width * 2, bg.height * 2), Image.NEAREST)
        os.makedirs(OUT, exist_ok=True)
        bg.save(OUT + "/" + name)
        return OUT + "/" + name


STATE_COL = {"built": OK, "building": ACCENT, "ordered": ACCENT, "ready": ACCENT, "locked": MUTED}
STATE_TEXT = {"built": "Built", "building": "Building", "ordered": "Ordered", "ready": "Can build", "locked": "Locked"}


def summary(w, x, y, width, modules=4820):
    built = sum(1 for s in SPOTS if s["state"] == "built")
    ready = sum(1 for s in SPOTS if s["state"] == "ready")
    busy = sum(1 for s in SPOTS if s["state"] in ("building", "ordered"))
    cx = x
    cx += w.chip(cx, y, "%d / %d built" % (built, len(SPOTS)), OK) + 8
    cx += w.chip(cx, y, "%d can be built now" % ready, ACCENT) + 8
    if busy:
        cx += w.chip(cx, y, "%d under construction" % busy, ACCENT, fill=ACCENT_DIM) + 8
    t = "Modules in your backpack: %s" % format(modules, ",")
    tw = w.d.textlength(t, font=f(FS, 12))
    w.icon("gui/resources/construction_unit_01.dds", x + width - 24 - tw - 34, y - 1, 24)
    w.d.text((x + width - 24 - tw - 6, y + 11), t, font=f(FS, 12), fill=TEXT, anchor="lm")
    w.q(x + width - 16, y + 3)


def categories(w, x, y, h, active="ALL", filters=(True, True, True)):
    d = w.d
    d.rectangle((0, y - 1, LEFT_W, w.h - 2), fill=RAIL)
    rows = [("ALL", "All structures")] + [(c, CAT_NAMES[c]) for c in CAT_ORDER if any(s["cat"] == c for s in SPOTS)]
    ry = y + G
    for key, name in rows:
        mine = SPOTS if key == "ALL" else [s for s in SPOTS if s["cat"] == key]
        built = sum(1 for s in mine if s["state"] == "built")
        ready = sum(1 for s in mine if s["state"] == "ready")
        on = key == active
        if on:
            d.rounded_rectangle((8, ry, LEFT_W - 8, ry + 30), radius=6, fill=ACCENT_DIM, outline=ACCENT)
        if key != "ALL":
            ic = TREE_MAP.get("r_clan city category_%d" % CATS.index(key), (None, 0))[0]
            w.icon(ic, 14, ry + 5, 20)
        d.text((40 if key != "ALL" else 16, ry + 15), name, font=f(FB if on else FS, 13), fill=TEXT if on else (205, 211, 219, 255), anchor="lm")
        d.text((LEFT_W - 16, ry + 15), "%d/%d" % (built, len(mine)), font=f(FS, 12), fill=DIM, anchor="rm")
        if ready:
            d.ellipse((LEFT_W - 60, ry + 11, LEFT_W - 52, ry + 19), fill=ACCENT)
        ry += 33


def marker(d, px, py, s, selected=False, progress=None, small=False):
    st = s["state"]
    r = 5 if small else 7
    if st == "built":
        d.ellipse((px - r, py - r, px + r, py + r), fill=OK, outline=(16, 80, 40, 255))
    elif st in ("building", "ordered"):
        d.ellipse((px - r, py - r, px + r, py + r), fill=GROUND, outline=ACCENT, width=2)
        p = 0.0 if progress is None else progress
        if p > 0:
            d.pieslice((px - r + 2, py - r + 2, px + r - 2, py + r - 2), -90, -90 + 360 * p, fill=ACCENT)
    elif st == "ready":
        d.ellipse((px - r, py - r, px + r, py + r), fill=ACCENT_DIM, outline=ACCENT, width=2)
    else:
        d.ellipse((px - 4, py - 4, px + 4, py + 4), fill=(48, 54, 63, 255), outline=(70, 78, 90, 255))
    if selected:
        d.ellipse((px - r - 5, py - r - 5, px + r + 5, py + r + 5), outline=TEXT, width=2)


def holding_map(w, x, y, size, cat="ALL", selected=None, progress=None, filters=(True, True, True)):
    d = w.d
    d.rounded_rectangle((x, y, x + size, y + size), radius=8, fill=GROUND, outline=BORDER)
    import citybuilder_maps as CM                      # the game's world map around the holding (2 m / px)
    _, pic, half = CM.picture(PLAN)
    w.im.paste(pic.resize((size, size), Image.BILINEAR).convert("RGBA"), (int(x), int(y)))
    d.rectangle((x, y, x + size, y + size), outline=BORDER)
    sc = (size / 2) / half
    cx, cy = x + size / 2, y + size / 2
    rr = RADIUS * sc
    d.ellipse((cx - rr, cy - rr, cx + rr, cy + rr), outline=(44, 50, 58, 255), width=1)
    # compass + scale
    bar = 50 * sc
    d.line((x + 14, y + size - 14, x + 14 + bar, y + size - 14), fill=DIM, width=2)
    d.text((x + 18 + bar, y + size - 14), "50 m", font=f(FS, 11), fill=DIM, anchor="lm")
    show = {"ready": filters[0], "ordered": True, "building": True, "built": filters[1], "locked": filters[2]}
    order = sorted(SPOTS, key=lambda s: ["locked", "ready", "built", "ordered", "building"].index(s["state"]))
    for s in order:
        if not show[s["state"]]:
            continue
        px, py = cx + s["x"] * sc, cy - s["z"] * sc
        dim = cat != "ALL" and s["cat"] != cat
        if dim:
            d.ellipse((px - 2, py - 2, px + 2, py + 2), fill=(52, 58, 66, 255))
            continue
        marker(d, px, py, s, selected is s, progress if s["state"] in ("building", "ordered") else None)
    if selected is not None:
        px, py = cx + selected["x"] * sc, cy - selected["z"] * sc
        label = selected["name"] + (" (%d)" % selected["variant"] if selected["variant"] else "")
        tw = d.textlength(label, font=f(FB, 12))
        lx = min(max(px - tw / 2 - 8, x + 6), x + size - tw - 22)
        ly = py - 34 if py - 34 > y + 6 else py + 16
        d.rounded_rectangle((lx, ly, lx + tw + 16, ly + 22), radius=6, fill=(21, 24, 28, 240), outline=ACCENT)
        d.text((lx + 8 + tw / 2, ly + 11), label, font=f(FB, 12), fill=TEXT, anchor="mm")
    # legend
    ly = y + size + 10
    lx = x + 2
    for st, t in (("built", "Built"), ("building", "Building"), ("ready", "Can build"), ("locked", "Locked")):
        marker(d, lx + 8, ly + 9, {"state": st}, progress=0.6 if st == "building" else None)
        d.text((lx + 22, ly + 9), t, font=f(FS, 12), fill=DIM, anchor="lm")
        lx += 30 + d.textlength(t, font=f(FS, 12)) + 14
    d.text((x + size, ly + 30), "Click a spot to select it - the camera flies there", font=f(FS, 12), fill=DIM, anchor="rm")


def tabs(w, x, y, active=0, width=420, filters=(True, True, True)):
    for i, t in enumerate(["Map", "List"]):
        w.btn(x + i * 76, y, 72, t, i == active, h=26, size=12)
    fx, fy = x, y + 32                                   # a narrow centre: the filters get their own row
    for i, t in enumerate(["Can build", "Built", "Locked"]):
        w.btn(fx + i * 84, fy, 80, t, filters[i], h=26, size=12)
    w.q(fx + 3 * 84 + 4, fy + 5)


def details(w, x, y, width, h, s, phase=None, left=None, modules=4820, reason=None):
    d = w.d
    w.card(x, y, width, h)
    w.icon(s["icon"], x + 16, y + 16, 64)
    name = s["name"] + (" (%d)" % s["variant"] if s["variant"] else "")
    d.text((x + 92, y + 30), name, font=f(FB, 17), fill=TEXT, anchor="lm")
    d.text((x + 92, y + 54), CAT_NAMES[s["cat"]], font=f(FS, 12), fill=DIM, anchor="lm")
    st = s["state"]
    w.chip(x + 92, y + 66, STATE_TEXT[st] + (" - level %d" % (s["level"] + 1) if st == "built" else ""), STATE_COL[st])
    yy = y + 104
    # levels
    d.text((x + 16, yy), "Level", font=f(FB, 12), fill=DIM, anchor="lm")
    n = s["max"] + 1
    if n == 1:
        d.text((x + 70, yy), "single level - no upgrades", font=f(FS, 12), fill=DIM, anchor="lm")
    for i in range(n if n > 1 else 0):
        filled = i <= s["level"]
        nxt = i == s["level"] + 1 and st in ("building", "ordered")
        bx = x + 70 + i * 40
        d.rounded_rectangle((bx, yy - 6, bx + 34, yy + 6), radius=3, fill=OK if filled else ACCENT if nxt else (52, 58, 68, 255))
    if n > 1:
        d.text((x + 70 + n * 40 + 4, yy), "%d of %d" % (max(0, s["level"] + 1), n), font=f(FS, 12), fill=DIM, anchor="lm")
    yy += 24
    d.line((x + 16, yy, x + width - 16, yy), fill=BORDER)
    yy += 16
    # cost
    d.text((x + 16, yy), "Cost", font=f(FB, 12), fill=DIM, anchor="lm")
    w.icon("gui/resources/construction_unit_01.dds", x + 70, yy - 10, 20)
    cost = int(s["cost"])
    d.text((x + 96, yy), "%d Module Building" % cost, font=f(FB, 13), fill=TEXT, anchor="lm")
    w.q(x + width - 32, yy - 8)
    yy += 22
    enough = modules >= cost
    d.text((x + 96, yy), ("You carry %s - enough" % format(modules, ",")) if enough else ("You carry %s - %s short" % (format(modules, ","), format(cost - modules, ","))),
           font=f(FS, 12), fill=OK if enough else WARN, anchor="lm")
    yy += 18
    d.text((x + 96, yy), "Taken from your backpack when you build", font=f(FS, 12), fill=DIM, anchor="lm")
    yy += 20
    d.line((x + 16, yy, x + width - 16, yy), fill=BORDER)
    yy += 16
    # requirements
    d.text((x + 16, yy), "Needs", font=f(FB, 12), fill=DIM, anchor="lm")
    if not s["pre"]:
        d.text((x + 70, yy), "nothing", font=f(FS, 13), fill=DIM, anchor="lm")
        yy += 22
    for r, l in s["pre"]:
        ok = (r, l) not in s["missing"]
        nm = display(r)[0] + (" level %d" % (l + 1) if l > 0 else "")
        if ok:
            d.line((x + 72, yy, x + 76, yy + 4), fill=OK, width=2); d.line((x + 76, yy + 4, x + 84, yy - 5), fill=OK, width=2)
        else:
            d.line((x + 72, yy - 5, x + 82, yy + 5), fill=DANGER, width=2); d.line((x + 82, yy - 5, x + 72, yy + 5), fill=DANGER, width=2)
        d.text((x + 92, yy), nm + ("" if ok else "  - not yet"), font=f(FS, 13), fill=TEXT if ok else WARN, anchor="lm")
        yy += 22
    yy += 4
    # reason / progress / button
    by = y + h - 112
    if reason:
        d.rounded_rectangle((x + 16, by - 66, x + width - 16, by - 10), radius=6, fill=(60, 44, 16, 255), outline=WARN)
        for i, t in enumerate(reason):
            d.text((x + 28, by - 52 + i * 18), t, font=f(FS, 12), fill=(250, 214, 150, 255), anchor="lm")
    if phase in ("ordered", "building"):
        d.text((x + 16, by + 4), "Ordered - waiting for the server..." if phase == "ordered" else "Building - rising from the ground",
               font=f(FB, 13), fill=TEXT, anchor="lm")
        if left is not None:
            d.text((x + width - 16, by + 4), "%d s left" % left, font=f(FB, 13), fill=ACCENT, anchor="rm")
        d.rounded_rectangle((x + 16, by + 16, x + width - 16, by + 26), radius=5, fill=(52, 58, 68, 255))
        p = 0.08 if phase == "ordered" else 1.0 - left / 15.0
        d.rounded_rectangle((x + 16, by + 16, x + 16 + (width - 32) * p, by + 26), radius=5, fill=ACCENT)
        w.btn(x + 16, by + 42, width - 32, "Ordered" if phase == "ordered" else "Building...", disabled=True, h=40, size=15)
    else:
        if st == "ready":
            w.btn(x + 16, by + 42, width - 32, "Build  -  %d modules" % cost, primary=True, h=40, size=15)
        elif st == "built" and s["level"] < s["max"]:
            w.btn(x + 16, by + 42, width - 32, "Upgrade to level %d  -  %d modules" % (s["level"] + 2, cost), primary=True, h=40, size=15)
        elif st == "built":
            w.btn(x + 16, by + 42, width - 32, "Fully built", disabled=True, h=40, size=15)
        else:
            w.btn(x + 16, by + 42, width - 32, "Locked", disabled=True, h=40, size=15)
    w.btn(x + 16, by + 90, (width - 40) // 2, "Fly camera here", ghost=True, h=26, size=12)
    w.btn(x + 24 + (width - 40) // 2, by + 90, (width - 40) // 2, "Next one like this", ghost=True, h=26, size=12)


def orders(w, x, y, width, h, rows):
    d = w.d
    w.card(x, y, width, h, "Your orders", hint=True)
    yy = y + 40
    for name, state, extra in rows:
        col = {"building": ACCENT, "ordered": ACCENT, "built": OK, "refused": WARN}[state]
        d.text((x + 14, yy), name, font=f(FB, 12), fill=TEXT, anchor="lm")
        d.text((x + width - 14, yy), extra, font=f(FS, 12), fill=col, anchor="rm")
        if state in ("building", "ordered"):
            p = 0.4 if state == "building" else 0.06
            d.rounded_rectangle((x + 14, yy + 10, x + width - 14, yy + 16), radius=3, fill=(52, 58, 68, 255))
            d.rounded_rectangle((x + 14, yy + 10, x + 14 + (width - 28) * p, yy + 16), radius=3, fill=ACCENT)
            yy += 32
        else:
            yy += 24


def layout(w):
    top = TITLE_H + SUM_H
    w.d.rectangle((0, TITLE_H, w.w, top), fill=(34, 38, 44, 255))
    w.d.line((0, top, w.w, top), fill=BORDER)
    return top


def mock_ready():
    example_state()
    s = spot("r_clan workbench")
    w = Win(); top = layout(w)
    summary(w, LEFT_W + 16, TITLE_H + 9, W - LEFT_W - 32)
    categories(w, 0, top, H - top)
    mx = LEFT_W + 16
    tabs(w, mx, top + 12)
    w.d.text((mx + 160, top + 25), "86 spots", font=f(FS, 12), fill=DIM, anchor="lm")
    holding_map(w, mx, top + 80, 400, selected=s)
    details(w, W - RIGHT_W - 16, top + 12, RIGHT_W, 410, s)
    orders(w, W - RIGHT_W - 16, top + 434, RIGHT_W, H - top - 450,
           [("General store", "built", "built 22:51"), ("Bank", "built", "built 22:50")])
    w.tooltip(W - RIGHT_W - 16 - 332, top + 120, [("Cost", TEXT), ("Each build or upgrade takes Module Building from", DIM),
              ("your backpack - e.g. a Bank costs 10, a Keep 50.", DIM), ("The server checks it again when you press Build.", DIM)], 320)
    w.chrome(cam=1)
    return w.save("citybuilder_1_ready.png")


def mock_building():
    example_state()
    s = spot("r_clan workbench")
    s["state"] = "building"
    o = spot("r_clan house alfar_01")
    o["state"] = "ordered"
    w = Win(); top = layout(w)
    summary(w, LEFT_W + 16, TITLE_H + 9, W - LEFT_W - 32, modules=4800)
    categories(w, 0, top, H - top)
    mx = LEFT_W + 16
    tabs(w, mx, top + 12)
    w.d.text((mx + 160, top + 25), "86 spots", font=f(FS, 12), fill=DIM, anchor="lm")
    holding_map(w, mx, top + 80, 400, selected=s, progress=0.4)
    details(w, W - RIGHT_W - 16, top + 12, RIGHT_W, 410, s, phase="building", left=9, modules=4800)
    orders(w, W - RIGHT_W - 16, top + 434, RIGHT_W, H - top - 450,
           [("House", "ordered", "sent - waiting"), ("Workbench", "building", "9 s left"), ("General store", "built", "built 22:51")])
    w.chrome(cam=2)
    return w.save("citybuilder_2_building.png")


def mock_locked():
    example_state()
    s = spot("r_clan wall alfar_03", 2)
    w = Win(); top = layout(w)
    summary(w, LEFT_W + 16, TITLE_H + 9, W - LEFT_W - 32)
    categories(w, 0, top, H - top, active="WALLS")
    mx = LEFT_W + 16
    tabs(w, mx, top + 12)
    w.d.text((mx + 160, top + 25), "36 spots", font=f(FS, 12), fill=DIM, anchor="lm")
    holding_map(w, mx, top + 80, 400, cat="WALLS", selected=s)
    details(w, W - RIGHT_W - 16, top + 12, RIGHT_W, 410, s,
            reason=["Build the Wall entrance first (it needs the Keep", "at level 3; yours is level 2)."])
    orders(w, W - RIGHT_W - 16, top + 434, RIGHT_W, H - top - 450,
           [("Smithy", "refused", "refused: needs Smelter"), ("General store", "built", "built 22:51")])
    w.chrome(cam=1)
    return w.save("citybuilder_3_locked.png")


def mock_list():
    example_state()
    s = spot("r_clan house alfar_01")
    w = Win(); top = layout(w)
    summary(w, LEFT_W + 16, TITLE_H + 9, W - LEFT_W - 32)
    categories(w, 0, top, H - top, active="ALL")
    mx = LEFT_W + 16
    tabs(w, mx, top + 12, active=1)
    w.d.text((mx + 160, top + 25), "by type", font=f(FS, 12), fill=DIM, anchor="lm")
    groups = {}
    for sp in SPOTS:
        groups.setdefault((sp["cat"], sp["name"]), []).append(sp)
    keys = sorted(groups, key=lambda k: (CAT_ORDER.index(k[0]) if k[0] in CAT_ORDER else 99, k[1]))
    d = w.d
    lw = 420
    gx, gy = mx, top + 80
    colw = (lw - 8) // 2
    i = 0
    for k in keys:
        if k[0] == "NONE":
            continue
        g = groups[k]
        col, row = i % 2, i // 2
        rx, ry = gx + col * (colw + 8), gy + row * 40
        if ry + 36 > H - 16:
            break
        sel = s in g
        d.rounded_rectangle((rx, ry, rx + colw, ry + 36), radius=6, fill=ACCENT_DIM if sel else CARD, outline=ACCENT if sel else BORDER)
        w.icon(g[0]["icon"], rx + 6, ry + 6, 24)
        d.text((rx + 36, ry + 12), k[1], font=f(FB, 12), fill=TEXT, anchor="lm")
        built = sum(1 for q in g if q["state"] == "built"); ready = sum(1 for q in g if q["state"] == "ready")
        sub = "%d/%d built" % (built, len(g)) + ("  -  %d can build" % ready if ready else "")
        d.text((rx + 36, ry + 27), sub, font=f(FS, 11), fill=ACCENT if ready else DIM, anchor="lm")
        d.text((rx + colw - 8, ry + 18), "%d" % int(g[0]["cost"]), font=f(FS, 11), fill=DIM, anchor="rm")
        i += 1
    details(w, W - RIGHT_W - 16, top + 12, RIGHT_W, 410, s)
    orders(w, W - RIGHT_W - 16, top + 434, RIGHT_W, H - top - 450, [("General store", "built", "built 22:51")])
    w.chrome(cam=1)
    return w.save("citybuilder_4_list.png")


def main():
    for p in (mock_ready(), mock_building(), mock_locked(), mock_list()):
        print(p)


if __name__ == "__main__":
    main()
