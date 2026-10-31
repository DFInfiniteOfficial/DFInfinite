r"""Check render of the in-game admin window (Source/override_ui/src/DfAdminWindow.java), 2026-10-23.

A port of the window's build code with the same numbers (1400 x 900 at 2304 x 1296: title bar 48, rail 212, task
cards in a scrolling centre, the 320 px "Server replies" column, the command line), drawn and measured with the game's
real text metrics (newui_metrics: dhe sizes are points; DfAdminSkin.font converts the designed pixel sizes). Pickers
show real names from data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml with their item / CATEGORY counts.
Every text is measured against its box; overflow is drawn red and the script exits 1. "before_v3_quick_actions" ports
the previous window's opening view (Quick actions) in the metrics it was shipped with (text 4/3 too big).

  python -I 32bit/Server/tools/admin_window_check.py
Writes Source/override_ui/screenshots/admin_window/*.png.
"""
import os
import sys
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M  # noqa: E402
import newui_metrics as NM  # noqa: E402

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
OUT = CLIENT_SRC + "/override_ui/screenshots/admin_window"
WIN, BAR, RAIL, CARD = (30, 33, 38), (39, 43, 50), (26, 29, 34), (42, 47, 55)
INPUT, BORDER, INB, BTN2 = (21, 24, 28), (58, 65, 75), (67, 75, 87), (58, 65, 75)
ACCENT, ACC_DIM = (59, 130, 246), (31, 58, 102)
TEXT, DIM, MUTED, ACC_T, OK, WARN, ERR = (232, 236, 241), (154, 164, 177), (107, 116, 131), (156, 195, 255), (34, 197, 94), (245, 158, 11), (239, 68, 68)
G, RAIL_W, REPLY_W, NAV_H, FIELD_H, LABEL_H, BTN_H, PAD, VP = 8, 212, 320, 48, 30, 18, 30, 16, 34
E, TITLE = 12, 48


def need(t, px, w):
    return NM.need(t, px, w)


class C:
    def __init__(self, name, W, H):
        self.name, self.W, self.H = name, W, H
        self.im = Image.new("RGB", (W, H), WIN)
        self.d = ImageDraw.Draw(self.im)
        self.over = []
        self.d.rectangle((0, 0, W - 1, TITLE - 1), fill=BAR)
        self.d.rectangle((0, 0, W - 1, H - 1), outline=(74, 82, 96))
        self.clip = None

    def rect(self, x, y, w, h, fill, outline=None, r=6):
        self.d.rounded_rectangle((x, y, x + w - 1, y + h - 1), radius=r, fill=fill, outline=outline)

    def txt(self, x, y, w, h, t, px, weight, col, center=False):
        if not t:
            return
        f = NM.font(px, weight)
        n = self.d.textlength(t, font=f)
        if n > w + 0.5 or NM.text_h(px, weight) > h + 1:
            self.over.append((t, w, round(n)))
            self.d.rectangle((x, y, x + w, y + h), outline=ERR)
        self.d.text((x + (w - n) / 2 if center else x, y + h / 2), t, font=f, fill=col, anchor="lm")

    def fit(self, t, w, px, weight):
        if need(t, px, weight) <= w:
            return t
        while len(t) > 1 and need(t + "...", px, weight) > w:
            t = t[:-1]
        return t + "..."

    def lines(self, t, w, px, weight=400):
        out, cur = [], ""
        for wd in t.split(" "):
            cand = wd if not cur else cur + " " + wd
            if cur and need(cand, px, weight) > w:
                out.append(cur)
                cur = wd
            else:
                cur = cand
        out.append(cur)
        return out

    def wrap(self, x, y, w, px, weight, col, t):
        ls = self.lines(t, w, px, weight)
        for i, l in enumerate(ls):
            self.txt(x, y + i * (px + 6), w, px + 6, l, px, weight, col)
        return len(ls) * (px + 6)

    def button(self, x, y, w, h, t, kind="secondary", px=14):
        fill = {"secondary": BTN2, "primary": ACCENT, "danger": ERR, "nav": RAIL, "navon": ACC_DIM, "pick": (48, 53, 62)}[kind]
        self.rect(x, y, w, h, fill, outline=ACCENT if kind == "navon" else (75, 85, 99) if kind in ("secondary", "pick") else None)
        if t:
            self.txt(x + NM.BUTTON_SAFE_PAD, y, w - 2 * NM.BUTTON_SAFE_PAD, h, t, px, 700, TEXT, center=True)

    def edit(self, x, y, w, t="", h=FIELD_H):
        self.rect(x, y, w, h, INPUT, outline=INB, r=4)
        if t:
            self.txt(x + 8, y, w - 16, h, self.fit(t, w - 18, 14, 400), 14, 400, TEXT)

    def card(self, x, y, w, h, hi=False):
        self.rect(x, y, w, h, CARD, outline=ACCENT if hi else BORDER, r=8)

    def save(self):
        os.makedirs(OUT, exist_ok=True)
        p = OUT + "/" + self.name + ".png"
        self.im.save(p)
        return p


def bw(t, mn):
    return max(mn, int(need(t, 14, 700)) + 32)


# ---- real names from the resource tree --------------------------------------------------------------------------------
_TREE = None


def tree():
    global _TREE
    if _TREE is None:
        r = ET.parse(ROOT + "/data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml").getroot()
        _TREE = r
    return _TREE


def name_of(n):
    e = n.find("SFName")
    return e[0].get("Value") if e is not None and len(e) else None


def find_node(n, name):
    for c in n.iter("SFListItem"):
        if name_of(c) == name:
            return c
    return None


def leaves(n):
    kids = n.findall("SFListItem")
    return 1 if not kids else sum(leaves(k) for k in kids)


def entries(root_name, q, items=True, groups=True, mx=24):
    """DfAdminResources.entries"""
    out = []
    start = find_node(tree(), root_name)

    def walk(n):
        for c in n.findall("SFListItem"):
            nm, leaf = name_of(c), not c.findall("SFListItem")
            if ((leaf and items) or (not leaf and groups)) and q.lower() in (nm or "").lower():
                out.append((nm, 0 if leaf else leaves(c)))
            if not leaf:
                walk(c)
    walk(start)
    out.sort(key=lambda e: e[0].lower())
    return out[:mx + 1]


# ---- the window ----------------------------------------------------------------------------------------------------
TASKS = {}


def load_tasks():
    src = open(CLIENT_SRC + "/override_ui/src/dfadmin/Tasks.java", encoding="utf-8").read()
    import re
    views = re.findall(r'\{"(\w+)", "([^"]+)", "([^"]+)"\},', src.split("TASKS =")[0])
    tasks = re.findall(r'\{"(\w+)", "(\w+)", "([^"]+)", "([^"]+)", "([^"]*)", "(\d)"\},', src)
    return views, tasks


VIEWS, TASKLIST = load_tasks()


def window(name, view, W=1400, H=900, help_open=False, level="Admin", setup=None):
    c = C(name, W, H)
    cw_client, ch_client = W - 2 * E, H - TITLE - E
    ox, oy = E, TITLE
    # title bar
    c.txt(E + G, 0, 90, TITLE, "Admin", 18, 700, TEXT)
    c.txt(E + G + 90, 0, 220, TITLE, "you are " + level, 12, 400, DIM)
    sw = min(420, W // 3)
    sx = (W - sw) // 2
    ic = M.load("gui/dfadmin/icon_search_normal.dds").convert("RGBA")
    c.im.paste(ic, (sx - 30, (TITLE - 24) // 2), ic)
    c.edit(sx, (TITLE - FIELD_H) // 2, sw, (setup or {}).get("search", ""))
    c.d.line((W - E - G - 19, 17, W - E - G - 5, 31), fill=DIM, width=2)
    c.d.line((W - E - G - 5, 17, W - E - G - 19, 31), fill=DIM, width=2)
    hw = bw("? How it works", 140)
    c.button(W - E - G - 24 - G - hw, (TITLE - 28) // 2, hw, 28, "? How it works", "primary" if help_open else "secondary")
    # left: players + pages (DfAdminWindow.buildPlayers)
    s0 = setup or {}
    c.d.rectangle((ox, oy, ox + RAIL_W - 1, oy + ch_client - 1), fill=RAIL)
    y = G * 2
    c.txt(ox + 2 * G, oy + y, RAIL_W - 4 * G, 24, "Players", 16, 700, TEXT)
    y += 28
    iw = RAIL_W - 4 * G
    c.edit(ox + 2 * G, oy + y, iw, s0.get("pl_q", ""))
    y += FIELD_H + 6
    fw = (iw - G) // 2
    c.button(ox + 2 * G, oy + y, fw, 28, "Find")
    c.button(ox + 2 * G + fw + G, oy + y, iw - fw - G, 28, "Add")
    y += 28 + G
    pages = [v for v in VIEWS]
    navTop = ch_client - G * 2 - len(pages) * (NAV_H - 8 + 4)
    rows = [("", "Admin")] + list(s0.get("players", []))
    sel = s0.get("selected", "")
    for nm, tier in rows:
        if y + 34 > navTop - G:
            break
        me = nm == ""
        on = (sel == "" and me) or (nm == sel and not me)
        c.button(ox + G, oy + y, RAIL_W - 2 * G, 34, "", "navon" if on else "nav")
        tw0 = int(need(tier, 12, 600)) + 6 if tier else 0
        c.txt(ox + G + 12, oy + y, RAIL_W - 2 * G - 24 - tw0, 34, c.fit("Me" if me else nm, RAIL_W - 2 * G - 28 - tw0, 15, 700), 15, 700, TEXT if on else DIM)
        if tier:
            c.txt(ox + RAIL_W - G - 10 - tw0, oy + y, tw0, 34, tier, 12, 600, DIM)
        y += 36
    if len(rows) == 1:
        c.wrap(ox + 2 * G, oy + y + 4, RAIL_W - 4 * G, 12, 400, DIM, "Find online players, or type a name and press Add.")
    ny = navTop
    for key, title, sub in pages:
        on = key == view
        c.button(ox + G, oy + ny, RAIL_W - 2 * G, NAV_H - 8, "", "navon" if on else "nav")
        c.txt(ox + G + 12, oy + ny, RAIL_W - 2 * G - 20, NAV_H - 8, title, 15, 700 if on else 600, TEXT if on else DIM)
        ny += NAV_H - 8 + 4
    # centre
    cx = ox + RAIL_W + 2 * G
    cw = cw_client - RAIL_W - 2 * G - 2 * G - REPLY_W - 2 * G
    titles = {k: t for k, t, s in VIEWS}
    c.txt(cx, oy + 16, cw, 30, titles.get(view, "Search: " + (setup or {}).get("search", "")), 20, 700, TEXT)
    sub = {"actions": "Selected: " + ((setup or {}).get("selected") or "you (Me)"),
           "all": "Every chat command of this client, in groups. Click one to fill in its fields."}.get(
        view, "%d tasks" % len([t for t in TASKLIST if t[1] == view]))
    c.txt(cx, oy + 46, cw, 20, sub, 12, 400, DIM)
    cy0 = oy + 74
    cmdTop = oy + ch_client - 2 * G - FIELD_H
    chh = cmdTop - 2 * G - cy0
    c.txt(cx, cmdTop, 20, FIELD_H, "/", 16, 700, TEXT)
    sendW = bw("Send", 88)
    c.edit(cx + 20, cmdTop, cw - 20 - G - sendW, (setup or {}).get("cmd", ""))
    c.button(cx + cw - sendW, cmdTop, sendW, FIELD_H, "Send", "primary")
    # viewport + panel
    c.rect(cx, cy0, cw, chh, WIN, outline=BORDER)
    pw = cw - VP
    panel = C("panel", pw, 4000)
    panel.d.rectangle((0, 0, pw, 4000), fill=WIN)
    panel.over = c.over
    py = build_view(panel, pw, view, setup or {}, help_open)
    scroll = (setup or {}).get("scroll", 0)
    crop = panel.im.crop((0, scroll, pw, scroll + chh - 16))
    c.im.paste(crop, (cx + 8, cy0 + 8))
    sbx = cx + cw - 8 - 18
    c.rect(sbx, cy0 + 8, 18, chh - 16, (35, 39, 46), r=4)
    if py > chh - 16:
        th = max(24, (chh - 16) * (chh - 16) // py)
        c.rect(sbx + 3, cy0 + 8 + (chh - 16 - th) * scroll // max(1, py - chh + 16), 12, th, (75, 85, 99), r=4)
    # replies
    rx, ry, rh = ox + cw_client - 2 * G - REPLY_W, oy + 2 * G, ch_client - 4 * G
    c.card(rx, ry, REPLY_W, rh)
    clw, lgw = bw("Clear", 72), bw("Chat", 64)
    c.txt(rx + PAD, ry + 10, REPLY_W - 2 * PAD - clw - lgw - 2 * G, 24, "Server replies", 16, 700, TEXT)
    c.button(rx + REPLY_W - PAD - clw, ry + 8, clw, 28, "Clear")
    c.button(rx + REPLY_W - PAD - clw - G - lgw, ry + 8, lgw, 28, "Chat")
    ly = ry + 46
    for t, col in (setup or {}).get("replies", []):
        for l in c.lines(t, REPLY_W - 2 * PAD, 12):
            c.txt(rx + PAD, ly, REPLY_W - 2 * PAD, 18, l, 12, 400, col)
            ly += 18
        ly += 4
    if not (setup or {}).get("replies"):
        c.wrap(rx + PAD, ly, REPLY_W - 2 * PAD, 12, 400, DIM, "What the server answers to your commands shows here, newest on top.")
    return c


HELP = [
    "Click a player on the left (or Me) - the buttons in the middle act on that player.",
    "Find lists online players whose name contains the text; Add puts a name you type on the list.",
    "Item and monster pickers search the game's own lists; a CATEGORY makes every item under it.",
    "Red buttons change things for good: click, then click again to confirm.",
    "The right column shows what the server replied, newest on top.",
    "World & places, Clan tools, Server and All commands are under the list; the line at the bottom takes any command."]


def help_card(c, pw, y0):
    """first card in the list (DfAdminWindow.helpCard)"""
    w = pw - 8
    lw = w - 54
    n = sum(len(c.lines(t, lw, 13)) for t in HELP)
    h = 48 + n * 20 + len(HELP) * 4 + 50
    x, y = 4, y0
    c.card(x, y, w, h, True)
    c.txt(x + PAD, y + 10, w - 2 * PAD, 26, "How the admin window works", 16, 700, TEXT)
    yy = y + 46
    for i, t in enumerate(HELP):
        c.txt(x + PAD, yy, 20, 20, str(i + 1), 14, 700, ACCENT)
        for l in c.lines(t, lw, 13):
            c.txt(x + 38, yy, lw, 20, l, 13, 400, DIM)
            yy += 20
        yy += 4
    gw = bw("Got it", 96)
    c.button(x + w - PAD - gw, y + h - 40, gw, 30, "Got it", "primary")
    return y0 + h


class Form:
    def __init__(self, p, x, y, w):
        self.p, self.x0, self.y0, self.w = p, x, y, w
        self.y, self.x, self.rowH = PAD, PAD, 0
        self.ops = []
        self.locks = []

    def field(self, label, fw, val=""):
        if self.x + fw > self.w - PAD and self.x > PAD:
            self.row()
        self.ops.append(("label", self.x, self.y, fw, label))
        self.ops.append(("edit", self.x, self.y + LABEL_H + 2, fw, val))
        self.x += fw + 2 * G
        self.rowH = max(self.rowH, LABEL_H + 2 + FIELD_H)

    def row(self):
        if self.rowH:
            self.y += self.rowH + G
        self.x, self.rowH = PAD, 0

    def buttons(self, bs, allowed=True):
        self.row()
        bx = PAD
        for i, b in enumerate(bs):
            t, kind = (b, None) if isinstance(b, str) else b
            wdt = bw(t, 96)
            if bx + wdt > self.w - PAD and bx > PAD:
                self.y += BTN_H + G
                bx = PAD
            self.ops.append(("button", bx, self.y, wdt, t, kind or ("primary" if i == 0 and allowed else "secondary")))
            bx += wdt + G
        self.y += BTN_H + G

    def note(self, t, col=DIM):
        self.row()
        n = len(self.p.lines(t, self.w - 2 * PAD, 12))
        self.ops.append(("wrap", PAD, self.y, self.w - 2 * PAD, t, col))
        self.y += n * 18 + 4

    def raw(self, *op):
        self.ops.append(op)

    def draw(self):
        self.row()
        if getattr(self, "locks", None):
            self.note("Greyed: " + ", ".join(self.locks), MUTED)
            self.row()
        h = self.y + PAD - G
        p, X, Y = self.p, self.x0, self.y0
        p.card(X, Y, self.w, h)
        for op in self.ops:
            k = op[0]
            if k == "label":
                p.txt(X + op[1], Y + op[2], op[3], LABEL_H, p.fit(op[4], op[3], 13, 600), 13, 600, DIM)
            elif k == "edit":
                p.edit(X + op[1], Y + op[2], op[3], op[4])
            elif k == "button":
                p.button(X + op[1], Y + op[2], op[3], BTN_H, op[4], op[5])
            elif k == "wrap":
                p.wrap(X + op[1], Y + op[2], op[3], 12, 400, op[5], op[4])
            elif k == "txt":
                p.txt(X + op[1], Y + op[2], op[3], op[4], op[5], op[6], op[7], op[8])
            elif k == "btn":
                p.button(X + op[1], Y + op[2], op[3], op[4], op[5], op[6])
        return h


def task_card(p, pw, y, task, setup):
    tid, view, title, help_, gates, tier = task
    f = Form(p, 4, y, pw - 8)
    f.raw("txt", PAD, f.y, f.w - 2 * PAD, 24, p.fit(title, f.w - 2 * PAD - 2, 16, 700), 16, 700, TEXT)
    f.y += 28
    n = len(p.lines(help_, f.w - 2 * PAD, 12))
    f.raw("wrap", PAD, f.y, f.w - 2 * PAD, help_, DIM)
    f.y += n * 18 + G
    my = setup.get("my_tier", 3)
    if my < int(tier):
        f.raw("txt", PAD, f.y, f.w - 2 * PAD, 18, ["", "Support and above", "GM and above", "Admin only"][int(tier)] + ".", 12, 600, MUTED)
        f.y += 22
    body(f, tid, setup)
    return y + f.draw()


def picker(f, setup, label, root, q, sel, kind):
    f.field(label, 220, q)
    f.row()
    f.y -= FIELD_H + G
    f.raw("btn", PAD + 220 + G, f.y, bw("Find", 80), FIELD_H, "Find", "secondary")
    f.y += FIELD_H + G
    if q:
        found = entries(root, q, True, True, 24)
        col, colW = 0, (f.w - 2 * PAD - G) // 2
        for nm, n in found[:24]:
            tag = ("item" if kind != "monster" else "item") if n == 0 else ("GROUP - " if kind == "monster" else "CATEGORY - ") + str(n)
            bx = PAD + col * (colW + G)
            f.raw("btn", bx, f.y, colW, 28, "", "primary" if nm == sel else "secondary")
            tagW = int(need(tag, 11, 700)) + 8
            f.raw("txt", bx + 10, f.y, colW - tagW - 20, 28, f.p.fit(nm, colW - tagW - 24, 14, 400), 14, 400, TEXT)
            f.raw("txt", bx + colW - tagW - 6, f.y, tagW, 28, tag, 11, 700, MUTED if n == 0 else WARN)
            col += 1
            if col == 2:
                col = 0
                f.y += 32
        if col:
            f.y += 32
        if len(found) > 24:
            f.note("More than 24 matches - type more of the name.")
    f.row()
    f.raw("txt", PAD, f.y, 80, 24, "Chosen", 13, 600, DIM)
    f.raw("txt", PAD + 80, f.y, f.w - 2 * PAD - 80, 24, sel or "nothing yet", 14, 700 if sel else 400, ACC_T if sel else DIM)
    f.y += 28


def body(f, tid, s):
    if tid == "godmode":
        f.buttons(["God mode on", "God mode off", "Invisible", "Visible"])
    elif tid == "revive":
        f.buttons(["Revive me", "Revive my target"])
    elif tid == "kill_target":
        f.buttons([("Click again to confirm", "danger")] if s.get("armed") == "kill" else ["Kill target"])
    elif tid == "find_player":
        f.field("Part of the name", 240)
        f.buttons(["List players"])
    elif tid == "player_tp":
        f.field("Character name", 260, "Player Two")
        f.buttons(["Go to them", "Bring them here"])
    elif tid == "kick":
        f.field("Character name", 220)
        f.field("Reason (they see it)", 240)
        f.field("Ban length", 110, "1d")
        f.buttons(["Kick", "Ban"])
    elif tid == "access":
        f.field("Character name", 240)
        f.row()
        f.raw("txt", PAD, f.y, 200, LABEL_H, "Level", 13, 600, DIM)
        f.y += LABEL_H + 2
        bx = PAD
        for l in ("player", "trainee", "noob", "experienced", "shiftlead", "lead", "master", "admin"):
            w = bw(l, 64)
            if bx + w > f.w - PAD:
                f.y += 32
                bx = PAD
            f.raw("btn", bx, f.y, w, 28, l, "primary" if l == "master" else "secondary")
            bx += w + 4
        f.y += 28 + G
        f.buttons(["Set level", "Make game master"])
    elif tid == "give":
        sel = s.get("give_sel", "")
        picker(f, s, "Search items", "r_Items", s.get("give_q", ""), sel, "item")
        f.field("How many", 100, s.get("qty", "1"))
        n = leaves(find_node(tree(), sel)) if sel and find_node(tree(), sel) is not None and find_node(tree(), sel).findall("SFListItem") else 0
        if n:
            f.note("%s is a CATEGORY of %d items: it makes every one of them, %s each. Pick a single item unless that is what you want." % (sel, n, s.get("qty", "1")), WARN)
            f.buttons(["Give all %d" % n])
        else:
            f.buttons(["Give " + f.p.fit(sel, 220, 14, 700) if sel else "Give"])
    elif tid == "gold":
        f.field("Amount", 120, "1000")
        f.buttons(["Give gold", "1,000", "10,000", "100,000"])
    elif tid == "player_items":
        f.field("Character name", 260)
        f.buttons(["List items"])
    elif tid == "clear":
        f.buttons(["Clear backpack", "Clear everything I carry"])
    elif tid == "skills_all":
        f.field("Level", 100, "100")
        f.buttons(["Set all skills"])
    elif tid == "attributes":
        f.field("Value / options", 220, "100")
        f.buttons(["Set all attributes", "!help"])
    elif tid == "skill_one":
        f.field("Search skills", 220)
        f.row()
        f.raw("txt", PAD, f.y, 80, 24, "Chosen", 13, 600, DIM)
        f.raw("txt", PAD + 80, f.y, 300, 24, "nothing yet", 14, 400, DIM)
        f.y += 28
        f.field("Level", 100, "100")
        f.buttons(["Set level", "Learn it"])
    elif tid == "vitals":
        f.buttons(["Fill up"])
    elif tid == "cooldowns":
        f.buttons(["Clear cooldowns", "Always succeed", "Normal checks"])
    elif tid == "here":
        f.note("You are at [4776.5, 233.0, -2633.0]")
        f.field("Save as", 220, "Sanguine bank")
        f.buttons(["Save this spot", "Copy position"])
    elif tid == "spots":
        gw, dw = bw("Go", 64), bw("Delete", 84)
        for nm, pos in (("Goblin camp", "[3511.5, 226.5, -2700.2]"), ("Eanna smith", "[5397.5, 217.2, -2619.6]")):
            f.row()
            lw = f.w - 2 * PAD - gw - dw - 2 * G
            f.raw("txt", PAD, f.y, lw // 2, BTN_H, nm, 14, 700, TEXT)
            f.raw("txt", PAD + lw // 2, f.y, lw - lw // 2, BTN_H, pos, 12, 400, DIM)
            f.raw("btn", PAD + lw + G, f.y, gw, BTN_H, "Go", "primary")
            f.raw("btn", PAD + lw + G + gw + G, f.y, dw, BTN_H, "Delete", "secondary")
            f.y += BTN_H + 4
    elif tid == "places":
        bx = PAD
        for i, k in enumerate(("Capitals", "Racial cities", "Clan cities", "Hamlets", "Dungeons", "Chaos stones")):
            w = bw(k, 72)
            if bx + w > f.w - PAD:
                f.y += 32
                bx = PAD
            f.raw("btn", bx, f.y, w, 28, k, "primary" if i == 0 else "secondary")
            bx += w + 4
        f.y += 28 + G
        f.field("Filter by name", 220)
        f.row()
        gw = bw("Go", 64)
        for nm, x, y, z in (("Sanguine", 4776, 233, -2633), ("Ymir's Tear", -516, 412, 7326), ("Shoal", -2547, 205, -6982),
                            ("Red Moon", -6394, 231, 4903), ("Charybdis", -8474, 218, -1476), ("Flaming Skull", 5951, 266, 3636)):
            lw = f.w - 2 * PAD - gw - G
            f.raw("txt", PAD, f.y, lw * 3 // 5, BTN_H, nm, 14, 400, TEXT)
            f.raw("txt", PAD + lw * 3 // 5, f.y, lw - lw * 3 // 5, BTN_H, "[%d, %d, %d]" % (x, y, z), 12, 400, DIM)
            f.raw("btn", PAD + lw + G, f.y, gw, BTN_H, "Go", "primary")
            f.y += BTN_H + 4
    elif tid == "monster_spots":
        f.field("Monster name", 220)
        f.note("Type a monster name to list where it spawns.")
    elif tid == "exact":
        f.field("x", 100)
        f.field("y (height)", 100)
        f.field("z", 100)
        f.field("or tile", 90)
        f.buttons(["Go to x, y, z", "Go to tile"])
    elif tid == "spawn":
        picker(f, s, "Search monsters", "r_Monsters", s.get("mob_q", ""), s.get("mob_sel", ""), "monster")
        f.field("How many", 100, "1")
        f.buttons(["Spawn"])
    elif tid == "spawn_other":
        f.field("Resource name", 260)
        f.buttons(["Spawn wildlife", "Spawn resource"])
    elif tid == "switches":
        for t in ("Short corpse timer", "No teleport timers", "No recall timers", "No spawn invulnerability", "Stack new items"):
            f.row()
            f.raw("txt", PAD, f.y, f.w - 2 * PAD - 180, BTN_H, t, 14, 400, TEXT)
            f.raw("btn", f.w - PAD - 172, f.y, 84, BTN_H, "On", "secondary")
            f.raw("btn", f.w - PAD - 84, f.y, 84, BTN_H, "Off", "secondary")
            f.y += BTN_H + 4
    elif tid == "clan_lookup":
        f.field("Clan name", 260)
        f.buttons(["Overview", "Members", "Holdings", "Relations"])
    elif tid == "city_lookup":
        f.field("City name", 260)
        f.buttons(["Owner", "History", "Go there"])
    elif tid == "clan_rank":
        f.field("Clan", 180)
        f.field("First name", 140)
        f.field("Last name", 140)
        f.field("Rank", 140)
        f.buttons(["Set rank"])
    elif tid == "server_values":
        f.buttons(["Print values"])
    elif tid == "area_message":
        f.field("Message", 300)
        f.field("Radius (m)", 100, "100")
        f.buttons(["Send to the area"])
    elif tid == "bang":
        f.buttons(["List the server's commands"])


ACTIONS = None


def load_actions():
    import re
    src = open(CLIENT_SRC + "/override_ui/src/dfadmin/Actions.java", encoding="utf-8").read()
    return re.findall(r'\{"(\w+)", "(\w+)", "([^"]+)", "(\d)", "(\w+)", "([^"]*)", "([^"]*)"\},', src)


TIERN = ["Player", "Support", "GM", "Admin"]
LOCK = ["", "Support and above", "GM and above", "Admin only"]
DESTR = ("clear_backpack", "clear_inventory", "clear_items", "kill_target", "kick", "ban", "tier")


def actions_page(p, pw, y0, s):
    acts = load_actions()
    me = not s.get("selected")
    my = s.get("my_tier", 3)
    colW = (pw - 8 - G) // 2
    col = [y0, y0]
    for grp in ("Teleport", "Give", "Stats", "State", "Access", "Inventory"):
        a_in = [a for a in acts if a[1] == grp and not (me and a[4] == "other") and not (not me and a[4] == "me")]
        if not a_in and not (grp == "Give" and not me):
            continue
        ci = 0 if col[0] <= col[1] else 1
        h = group_card(p, 4 + ci * (colW + G), col[ci], colW, grp, a_in, me, my, s)
        col[ci] += h + G
    return max(col)


def action_buttons(f, labels, need_t, my, new_row=True, destructive=False):
    if new_row:
        f.row()
    ok = my >= need_t
    for lab, kind in labels:
        w = min(f.w - 2 * PAD, bw(lab, 96))
        if f.x + w > f.w - PAD and f.x > PAD:
            f.row()
        if f.rowH == 0:
            f.rowH = BTN_H
        f.raw("btn", f.x, f.y, w, BTN_H, lab, ("secondary" if not ok else kind))
        f.x += w + G
    if not ok and LOCK[need_t] not in f.locks:
        f.locks.append(LOCK[need_t])


def group_card(p, x, y, w, grp, acts, me, my, s):
    f = Form(p, x, y, w)
    f.raw("txt", PAD, f.y, w - 2 * PAD, 24, grp, 16, 700, TEXT)
    f.y += 30
    who = "you" if me else s.get("selected")
    spots = s.get("spots", ["Goblin camp", "Eanna smith"])
    if grp == "Teleport":
        for a in acts:
            if a[0] in ("tp_send", "tp_spot"):
                f.note(("Send %s to:" % who) if a[0] == "tp_send" else "Go to:")
                action_buttons(f, [(sp, "primary") for sp in spots], int(a[3]), my, False)
            else:
                action_buttons(f, [(a[2], "primary")], int(a[3]), my)
    elif grp == "Give":
        if not me:
            f.note("The game can only create items in your own backpack. Select Me to give, then trade them over.")
        else:
            sel = s.get("give_sel", "")
            picker(f, s, "Search items", "r_Items", s.get("give_q", ""), sel, "item")
            f.field("How many", 100, "1")
            node = find_node(tree(), sel) if sel else None
            n = leaves(node) if node is not None and node.findall("SFListItem") else 0
            if n:
                f.note("%s is a CATEGORY of %d items: it makes every one of them. Pick a single item unless that is what you want." % (sel, n), WARN)
                action_buttons(f, [("Give all %d" % n, "primary")], 2, my)
            else:
                action_buttons(f, [("Give " + sel if sel else "Give item", "primary")], 2, my)
            f.row()
            f.field("Gold", 120, "1000")
            action_buttons(f, [("Give gold", "primary")], 2, my)
    elif grp == "Stats":
        if my >= 2:
            f.field("Attribute value", 120, "100")
        for a in acts:
            if a[0] == "skill_one" and my >= 2:
                f.field("Search skills", 220)
                f.field("Level", 100, "100")
            action_buttons(f, [(a[2], "primary")], int(a[3]), my)
    elif grp == "State":
        if not me and my >= 2:
            f.field("Reason (they see it)", min(240, w - 2 * PAD))
            f.field("Ban length", 100, "1d")
        f.row()
        for a in acts:
            armed = s.get("armed") == a[0]
            lab = "Click again to confirm" if armed else a[2]
            action_buttons(f, [(lab, "danger" if armed else ("secondary" if a[0] in DESTR else "primary"))], int(a[3]), my, False)
    elif grp == "Access":
        f.note("Tier of %s (from their next login):" % who)
        action_buttons(f, [(t, "secondary") for t in ("Admin", "GM", "Support", "Player")], 3, my, False)
    else:
        for a in acts:
            action_buttons(f, [(a[2], "secondary" if a[0] in DESTR else "primary")], int(a[3]), my, False)
    return f.draw()


def build_view(p, pw, view, s, help_open=False):
    y = G
    if help_open:
        y = help_card(p, pw, y) + G
    if view == "actions":
        return actions_page(p, pw, y, s)
    if view == "home":
        f = Form(p, 4, y, pw - 8)
        f.raw("txt", PAD, f.y, pw - 40, 24, "Start here", 16, 700, TEXT)
        f.y += 30
        t = "Pick a topic on the left. Every card is one GM job. Press Pin on the cards you use most and they appear here."
        n = len(p.lines(t, pw - 8 - 2 * PAD, 13))
        f.raw("wrap13", 0)
        p_wrap = (PAD, f.y, pw - 8 - 2 * PAD, t)
        f.y += n * 19 + G
        bx = PAD
        for lab in ("Players", "Give items", "Teleport", "Spawn"):
            w = bw(lab, 96)
            f.raw("btn", bx, f.y, w, BTN_H, lab, "secondary")
            bx += w + G
        f.y += BTN_H + G
        h = f.draw()
        p.wrap(4 + p_wrap[0], y + p_wrap[1], p_wrap[2], 13, 400, DIM, p_wrap[3])
        y += h + G
        for tid in s.get("pins", ()):
            task = next(t for t in TASKLIST if t[0] == tid)
            y = task_card(p, pw, y, task, s) + G
        f = Form(p, 4, y, pw - 8)
        f.raw("txt", PAD, f.y, 300, 24, "Recent commands", 16, 700, TEXT)
        rec = s.get("recent", [])
        if rec:
            cw2 = bw("Clear list", 100)
            f.raw("btn", pw - 8 - PAD - cw2, f.y - 3, cw2, 28, "Clear list", "secondary")
        f.y += 32
        if not rec:
            f.raw("txt", PAD, f.y, pw - 40, 22, "Nothing sent yet.", 13, 400, DIM)
            f.y += 26
        rw, ew = bw("Resend", 92), bw("Edit", 72)
        for l in rec:
            lw = pw - 8 - 2 * PAD - rw - ew - 2 * G
            f.raw("txt", PAD, f.y, lw, BTN_H, p.fit("/" + l, lw - 2, 13, 400), 13, 400, TEXT)
            f.raw("btn", PAD + lw + G, f.y, rw, BTN_H, "Resend", "primary")
            f.raw("btn", PAD + lw + G + rw + G, f.y, ew, BTN_H, "Edit", "secondary")
            f.y += BTN_H + 4
        f.y += PAD - 4 - PAD + G
        return y + f.draw()
    if view == "all":
        return all_commands(p, pw, y, s)
    for task in [t for t in TASKLIST if t[1] == view]:
        y = task_card(p, pw, y, task, s) + G
    return y


def all_commands(p, pw, y, s):
    import json
    cmds = json.load(open(CLIENT_SRC + "/override_ui/admin_commands.json", encoding="utf-8"))["commands"]
    cats = ["Player", "Teleport", "Spawn", "Items", "Skills", "Stats", "Server", "Debug", "Other"]
    for cat in cats:
        inn = [c for c in cmds if c["category"] == cat]
        opn = cat in s.get("open", ())
        p.button(4, y, pw - 8, 30, "", "secondary")
        chev = M.load("gui/dfadmin/sb_arrow_%s_normal.dds" % ("down" if opn else "right")).convert("RGBA")
        p.im.paste(chev, (12, y + 7), chev)
        p.txt(36, y, pw - 160, 30, cat, 13, 700, ACC_T)
        cnt = "%d commands" % len(inn)
        cwid = int(need(cnt, 12, 600)) + 6
        p.txt(pw - 4 - 12 - cwid, y, cwid, 30, cnt, 12, 600, DIM)
        y += 34
        if not opn:
            continue
        for c in inn[:14]:
            if c["word"] == s.get("expanded"):
                y = command_form(p, pw, y, c) + 4
                continue
            p.button(4, y, pw - 8, 30, "", "pick")
            ww = min(300, int(need(c["word"], 13, 700)) + 8)
            p.txt(16, y, ww, 30, p.fit(c["word"], ww, 13, 700), 13, 700, TEXT)
            d = c.get("desc") or "(no description)"
            p.txt(16 + ww + G, y, pw - 8 - 16 - ww - G - 16, 30, p.fit(d, pw - 8 - 16 - ww - G - 18, 12, 400), 12, 400, DIM)
            y += 32
        y += 4
    return y


def command_form(p, pw, y, c):
    f = Form(p, 4, y, pw - 8)
    clW = bw("Close", 80)
    f.raw("txt", PAD, f.y, f.w - 2 * PAD - clW - G, 24, "/" + c["word"], 16, 700, TEXT)
    f.raw("btn", f.w - PAD - clW, f.y - 2, clW, 28, "Close", "secondary")
    f.y += 28
    t = (c.get("desc") or "(no description)") + "  -  Admin only, " + c["proxyName"]
    n = len(p.lines(t, f.w - 2 * PAD, 12))
    f.raw("wrap", PAD, f.y, f.w - 2 * PAD, t, DIM)
    f.y += n * 18 + G
    for prm in c["params"]:
        lab = prm["name"].replace("_", " ") + (" (optional)" if prm.get("optional") else "") + (" (true / false)" if prm["type"] == "BOOLEAN" else "")
        f.field(lab, min(f.w - 2 * PAD, 260), "r_Goblin Scout" if "resource" in prm["name"] else "")
    f.note("resource_name: monster, e.g. r_Goblin Scout  ('...' picks)")
    f.buttons(["Run", "Copy to command line"])
    return y + f.draw()


def before_v3(name):
    """the previous window's first view (Quick actions) in the metrics it shipped with (text 4/3 too big)"""
    keep = NM.MODE
    NM.MODE = "shipped"
    W, H = 1797 if False else 1400, 900
    c = C(name, W, H)
    RW = 232
    c.txt(E + G + 32, 0, 260, TITLE, "Darkfall Infinite admin", 18, 700, TEXT)
    sw = min(640, W // 2)
    sx = (W - sw) // 2
    c.edit(sx, (TITLE - 30) // 2, sw)
    c.txt(sx + sw + G, 0, 220, TITLE, "Enter searches every tab   Ctrl+F", 12, 400, DIM)
    ox, oy = E, TITLE
    ch_client = H - TITLE - E
    c.d.rectangle((ox, oy, ox + RW - 1, oy + ch_client - 1), fill=RAIL)
    y = 16
    c.txt(ox + 16, oy + y, RW - 32, 20, "VIEWS", 12, 400, DIM)
    y += 24
    navs = ["Quick actions", "Recent commands"] + ["%s   %d" % (k, n) for k, n in (("Player", 66), ("Teleport", 13), ("Spawn", 8), ("Items", 26),
                                                                                    ("Skills", 22), ("Stats", 41), ("Server", 83), ("Debug", 50), ("Other", 131))]
    for i, t in enumerate(navs):
        c.button(ox + 16, oy + y, RW - 32, 36, "", "navon" if i == 0 else "nav")
        c.txt(ox + 16 + 16, oy + y, RW - 32 - 24, 36, t, 15, 600, TEXT if i == 0 else DIM)
        y += 38
        if i == 1:
            y += 8
            c.txt(ox + 16, oy + y, RW - 32, 20, "TABS", 12, 400, DIM)
            y += 24
    mx = ox + RW + 16
    mw = W - 2 * E - RW - 32
    c.txt(mx, oy + 8, mw - 400, 32, "Quick actions", 20, 700, TEXT)
    # three columns of cards: Teleport section
    py = oy + 48
    c.txt(mx + 8, py, mw - 16, 28, "Teleport", 16, 700, TEXT)
    py += 36
    cols = 2
    cardW = (mw - 16 - (cols - 1) * 8) // cols
    cards = [("gm_teleport_to_coord", "teleports the game master to a specified coordinate   -  SFChatProxyForGamelogic, NOOB", [("coordinate", "map coords  1'2W 3'4S")]),
             ("gm_teleport_to_position", "teleports the game master to a specified position   -  SFChatProxyForGamelogic, NOOB", [("position", "[x, y, z]  e.g. [4000, 520, 3000]")]),
             ("gm_teleport_to_tile", "teleports the game master to a specified tile   -  SFChatProxyForGamelogic, NOOB", [("tile_name", "tile letter(s)+number  e.g. H12, Ab7")]),
             ("gm_teleport_to_player", "teleports the game master to the current position of a specified player   -  SFChatProxyForGamelogic, NOOB", [("player_name", "character name  First Last")])]
    for i, (w, d, ps) in enumerate(cards):
        x = mx + 8 + (i % cols) * (cardW + 8)
        yy = py + (i // cols) * 196
        c.card(x, yy, cardW, 188, True)
        c.txt(x + 16, yy + 16, cardW - 32, 24, w, 16, 700, TEXT)
        c.txt(x + 16, yy + 40, cardW - 32, 22, d, 12, 400, DIM)
        c.button(x + 16, yy + 64, 128, 32, "Run", "primary")
        c.txt(x + 16, yy + 108, 104, 30, ps[0][0], 13, 600, DIM)
        c.edit(x + 16 + 112, yy + 108, 176 - 42)
        c.button(x + 16 + 112 + 142, yy + 108, 34, 30, "...", "secondary", 14)
        c.wrap(x + 16, yy + 146, cardW - 32, 12, 400, DIM, ps[0][0] + ": " + ps[0][1])
    # drawer
    dt = oy + ch_client - 8 - 40 - 280
    c.txt(mx, dt - 8 - 32 + 6, 90, 22, "Command", 13, 600, DIM)
    c.edit(mx + 96, dt - 8 - 32, mw - 96 - 108)
    c.button(mx + mw - 100, dt - 8 - 32, 100, 32, "Send", "primary")
    c.rect(mx, dt, mw, 40, CARD, r=0)
    c.txt(mx + 40, dt, 260, 40, "Responses and errors", 14, 700, TEXT)
    c.txt(mx + 300, dt, 260, 40, "12 lines, 3 errors", 12, 400, DIM)
    c.txt(mx + mw - 302, dt, 190, 40, "all tags, not only chat", 12, 400, DIM)
    c.button(mx + mw - 108, dt + 6, 100, 28, "Clear")
    for i, (t, col) in enumerate((("21:14:03   AdminMenu:  sent: /spawn_monster \"r_Goblin Scout\"", OK),
                                  ("21:14:03   SFResourceConstants:  ResourceName 'r_tombscarab' is invalid", ERR),
                                  ("21:13:50   SFChatProxyForGamelogic:  Invalid coordinates: '12W 3S'", WARN))):
        c.txt(mx + 8, dt + 44 + i * 20, mw - 16, 20, t, 13, 400, col)
    NM.MODE = keep
    return c


def main():
    replies = [("21:14:07  Players found: Player Two, Owner Character", TEXT),
               ("21:14:05  sent: /gm_list_players Le", OK),
               ("21:13:58  sent: /equip \"r_Long Sword:1\"", OK),
               ("21:13:41  SFChatProxyForGamelogic: Invalid coordinates: '12W 3S'", WARN)]
    players = [("Player Two", "GM"), ("Owner Character", "Admin"), ("Jane Doe", ""), ("Brokk Ironfist", "Support")]
    shots = [
        before_v3("before_v3_quick_actions"),
        window("v5_first_visit", "actions", help_open=True, setup={"players": []}),
        window("v5_player_selected", "actions", setup={"players": players, "selected": "Player Two", "replies": replies}),
        window("v5_me_give_category", "actions", setup={"players": players, "selected": "", "give_q": "arrow", "give_sel": "r_Arrows", "replies": replies}),
        window("v5_support_view", "actions", level="Support", setup={"players": players, "selected": "Jane Doe", "my_tier": 1, "replies": replies}),
        window("v5_ban_armed", "actions", setup={"players": players, "selected": "Jane Doe", "armed": "ban", "replies": replies}),
        window("v5_world", "world", setup={"players": players, "replies": replies}),
        window("v5_clan_tools", "clans", setup={"players": players, "replies": replies}),
        window("v5_all_commands", "all", setup={"players": players, "open": ("Spawn",), "expanded": "spawn_monster", "replies": replies}),
        window("v5_1200x680", "actions", W=1200, H=680, setup={"players": players, "selected": "Player Two"}),
    ]
    bad = 0
    for c in shots:
        print(c.save())
        for t, w, n in c.over:
            if c.name.startswith("before"):
                print("   (before, as shipped) clipped: %r needs %d px in %d" % (t, n, w))
            else:
                bad += 1
                print("   OVERFLOW: %r needs %d px in %d" % (t, n, w))
    print("no clipped text in the after renders" if bad == 0 else "%d clipped texts" % bad)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
