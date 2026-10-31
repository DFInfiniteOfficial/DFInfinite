r"""Check render of the Action Bar Settings window (Source/override_ui/src/DfUiBarSettings.java), 2026-10-22.

A port of the window's build code with the SAME numbers (client 856 x 640 under a 48 px title bar, rail 180, cards,
the Spells & skills list of DfUiAbilityGroups.layout, the Keys page, the "How it works" card), drawn with Segoe UI at
the sizes the Java asks for, plus the game's own spell / skill icons. Every text is measured against the box the Java
gives it; any overflow is listed (and drawn as a red box) and the script exits 1 - the owner hates cut-off text.
"before_*" renders port the code of the previous commit (pages of 3 columns, no help) for the before/after pair.

  python -I 32bit/Server/tools/actionbar_settings_check.py
Writes Source/override_ui/screenshots/actionbar_settings/*.png (2x, nearest).
Not the game's renderer: SFUI's Segoe UI metrics may differ by a pixel or two; the layout arithmetic is exact.
"""
import glob
import os
import sys

from PIL import Image, ImageDraw, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M  # noqa: E402  (DDS loader, data root)
if "--shipped" in sys.argv:          # render the classes as they shipped (text 4/3 too big) to compare with images/42.png
    import newui_metrics
    newui_metrics.MODE = "shipped"

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
OUT = CLIENT_SRC + "/override_ui/screenshots/actionbar_settings"
FONTS = {400: "C:/Windows/Fonts/segoeui.ttf", 600: "C:/Windows/Fonts/seguisb.ttf", 700: "C:/Windows/Fonts/segoeuib.ttf"}
# palette (DfAdminSkinData / ui_skin.py PALETTE)
WIN, BAR, RAIL, CARD = (30, 33, 38), (39, 43, 50), (26, 29, 34), (42, 47, 55)
INPUT, BORDER, INB = (21, 24, 28), (58, 65, 75), (67, 75, 87)
ACCENT, ACC_DIM = (59, 130, 246), (31, 58, 102)
TEXT, DIM, MUTED, ACC_T, OK, WARN = (232, 236, 241), (154, 164, 177), (107, 116, 131), (156, 195, 255), (34, 197, 94), (245, 158, 11)
BTN2 = (58, 65, 75)

W, CLIENT_H, RAIL_W, G, E, TITLE = 880, 640, 180, 8, 12, 48
CW_CLIENT = W - 2 * E
PIC = 44
AB_ROW, AB_HEAD, AB_GAP, VP_CHROME = 40, 30, 6, 34
SEARCH_W, FILTER_X, FILTER_W, ALL_W = 176, 184, 64, 108
HELP_W, HELP_LINE, HELP_BTN_W = 470, 24, 136
HELP = [
    "Drag a spell, skill or item onto a slot - here or on your bar.",
    "Hold Ctrl while dropping to add it as another entry of that slot.",
    "Drag a slot off the bar to clear it.",
    "1 .. 0 fire the slots of the active set; Shift+1 .. 0 or < > switch sets.",
    "Keys page: click a slot, then Set key... and press a key.",
    "Shift+click a slot on your bar to change what it does (Slots page)."]

_fonts = {}


import newui_metrics as NM  # noqa: E402  (the game's real text metrics, calibrated on the owner's screenshots)


def font(size, weight, theme=False):
    """the font the GAME draws for a designed size (newui_metrics: dhe sizes are points at 96 dpi)"""
    return NM.font(size, weight, theme)


class Canvas:
    def __init__(self, name):
        self.name = name
        self.im = Image.new("RGB", (W, CLIENT_H + TITLE + E), WIN)
        self.d = ImageDraw.Draw(self.im)
        self.over = []          # (text, box w, needed w)
        self.ox, self.oy = E, TITLE          # client origin in the window
        d = self.d
        d.rectangle((0, 0, W - 1, TITLE - 1), fill=BAR)
        d.rectangle((0, 0, W - 1, self.im.height - 1), outline=(74, 82, 96))
        self.txt(E + G - self.ox, -TITLE, W - 2 * E - 48, TITLE, "Action Bar Settings", 18, 700, TEXT, client=True)
        d.line((W - E - G - 19, 17, W - E - G - 5, 31), fill=DIM, width=2)
        d.line((W - E - G - 5, 17, W - E - G - 19, 31), fill=DIM, width=2)

    # all coordinates are client coordinates (the Java's root panel) unless noted
    def X(self, x):
        return self.ox + x

    def Y(self, y):
        return self.oy + y

    def rect(self, x, y, w, h, fill, outline=None, r=6, width=1):
        self.d.rounded_rectangle((self.X(x), self.Y(y), self.X(x + w - 1), self.Y(y + h - 1)), radius=r, fill=fill, outline=outline, width=width)

    def txt(self, x, y, w, h, t, size, weight, colour, center=False, client=True):
        """dck / Txt: one line, vertically centred in h, clipped at w"""
        if not t:
            return
        f = font(size, weight)
        need = self.d.textlength(t, font=f)
        th = NM.text_h(size, weight)
        if th > h + 1:
            self.over.append((t + " [height %d in %d]" % (th, h), w, round(need)))
        if need > w + 0.5:
            self.over.append((t, w, round(need)))
            self.d.rectangle((self.X(x), self.Y(y), self.X(x + w), self.Y(y + h)), outline=(239, 68, 68))
        tx = x + (w - need) / 2 if center else x
        self.d.text((self.X(tx), self.Y(y + h / 2)), t, font=f, fill=colour, anchor="lm")

    def wrap(self, x, y, w, h, t, size=12, weight=400, colour=DIM, line_h=None):
        """hbq (smallWrap): word-wrapped from the top; every line must fit w and all lines h"""
        line_h = line_h or NM.line_h(size)
        f, lines, line = font(size, weight), [], ""
        for wd in t.split():
            cand = (line + " " + wd).strip()
            if self.d.textlength(cand, font=f) > w and line:
                lines.append(line)
                line = wd
            else:
                line = cand
        lines.append(line)
        if len(lines) * line_h > h:
            self.over.append((t + " [%d lines]" % len(lines), h, len(lines) * line_h))
        for i, l in enumerate(lines):
            self.txt(x, y + i * line_h, w, line_h, l, size, weight, colour)

    def button(self, x, y, w, h, t, kind="secondary", size=14, pad=12):
        fill = {"secondary": BTN2, "primary": ACCENT, "danger": (239, 68, 68), "pick": BTN2}[kind]
        self.rect(x, y, w, h, fill, outline=fill if kind != "secondary" else (75, 85, 99))
        if t:
            self.txt(x + pad, y, w - 2 * pad, h, t, size, 700, TEXT, center=True)

    def q(self, x, y):
        self.button(x, y, 22, 22, "?", "pick", 14, 4)

    def card(self, x, y, w, h, hi=False):
        self.rect(x, y, w, h, CARD, outline=ACCENT if hi else BORDER, r=8)

    def icon(self, path, x, y, side):
        try:
            ic = M.load(path).convert("RGBA")
            ic = ic.crop((0, 0, min(ic.width, 64), min(ic.height, 64))).resize((side, side), Image.BILINEAR)
            self.im.paste(ic, (self.X(x), self.Y(y)), ic)
        except Exception:
            self.rect(x, y, side, side, (60, 70, 85), r=3)

    def save(self):
        os.makedirs(OUT, exist_ok=True)
        big = self.im.resize((self.im.width * 2, self.im.height * 2), Image.NEAREST)
        p = OUT + "/" + self.name + ".png"
        big.save(p)
        return p


# ---- sample character (real names from skilltree.xml, grouped as DfUiAbilityGroups.group does) -------------------------
SPELLS = {
    "Air Magic": ["Agility", "Arrow Shield", "Ball Lightning", "Come Hither", "Lightning Bolt", "Lightning Shield", "Tornado"],
    "Earth Magic": ["Acid Arrow", "Brawn", "Stamina Leech", "Stoneskin"],
    "Fire Magic": ["Dragonbreath", "Explosion", "Fire Shield", "Fireball", "Firebolt", "Haste", "Inferno", "Magma Storm", "Volcano", "Wall of Fire"],
    "Greater Magic": ["Begone", "Heal Other", "Insight", "Levitation", "Shield of Protection"],
    "Lesser Magic": ["Blast", "Heal Self", "Health to Mana", "Light", "Magic Shield", "Mana Missile", "Mana to Stamina", "Stamina to Health"],
    "Necromancy": ["Cursed Bolt", "Death Fog", "Unholy Caress", "Vampiric Touch"],
    "Water Magic": ["Blizzard", "Clear Thoughts", "Frostbite", "Icicle", "Water Breathing", "Weakening Chill"],
    "Witchcraft": ["Disease", "Mana Leech", "Witches Brew"],
}
SKILLS = {
    "Archery Skills": ["Aimed Shot", "Crippling Shot", "Precise Shot", "Rapid Shot"],
    "Basic Movement Skills": ["Jog", "Strafe Left", "Strafe Right", "Walk"],
    "General Skills": ["Jump", "Push"],
    "Magic Skills": ["Bindstone Recall", "House Recall", "Teleport Anchor"],
    "Melee Skills": ["Defensive Stance"],
    "Positioning Skills": ["Crouch", "Kneel", "Lie"],
    "Stealth Skills": ["Backstab", "Pick Pockets", "Stealth"],
    "Sword Skills": ["Critical Strike", "Knockdown", "Power Attack", "Quick Strike"],
}
PREFIX = {"Air Magic": "airmagic", "Earth Magic": "earthmagic", "Fire Magic": "firemagic", "Greater Magic": "greatermagic",
          "Lesser Magic": "lessermagic", "Necromancy": "necromancy", "Water Magic": "watermagic", "Witchcraft": "witchcraft"}


def icon_path(group, name, spell):
    k = name.lower().replace(" ", "").replace("'", "").replace("to", "2") if " to " in name else name.lower().replace(" ", "").replace("'", "")
    if spell:
        hits = glob.glob(M.T + "gui/skills/spells/%s_%s*.dds" % (PREFIX.get(group, "x"), k))
        if not hits:
            hits = glob.glob(M.T + "gui/skills/spells/*_%s*.dds" % k)
    else:
        hits = glob.glob(M.T + "gui/skills/*%s*.dds" % k) or glob.glob(M.T + "gui/skills/*/*%s*.dds" % k)
    if hits:
        return hits[0].replace("\\", "/")[len(M.T):]
    return None


def items(filt=0, search=""):
    out = []
    for spell, table in ((True, SPELLS), (False, SKILLS)):
        if filt == 1 and not spell or filt == 2 and spell:
            continue
        for g in sorted(table, key=str.lower):
            for i, n in enumerate(sorted(table[g], key=str.lower)):
                if search and search not in n.lower() and search not in g.lower():
                    continue
                out.append({"group": g, "name": n, "spell": spell, "key": ("S:" if spell else "K:") + g,
                            "level": (37 + 11 * i + len(g)) % 100})
    return out


def layout(keys, open_, searching, hidden, cols=3, head=AB_HEAD, row=AB_ROW, gap=AB_GAP):
    """DfUiAbilityGroups.layout, line for line"""
    out, y, i = [], 0, 0
    while i < len(keys):
        end = i
        while end < len(keys) and keys[end] == keys[i]:
            end += 1
        out.append((0, i, end - i, y))
        y += head
        show = (keys[i] not in hidden) if searching else (keys[i] in open_)
        if show:
            y += 4
            for k in range(i, end):
                c = (k - i) % cols
                if c == 0 and k > i:
                    y += row
                out.append((1, k, c, y))
            y += row
        y += gap
        i = end
    out.append((-1, 0, 0, y))
    return out


def fitw(c, t, w, size, weight):
    f = font(size, weight)
    if c.d.textlength(t, font=f) <= w:
        return t
    while len(t) > 1 and c.d.textlength(t + "...", font=f) > w:
        t = t[:-1]
    return t + "..."


# ---- window parts ------------------------------------------------------------------------------------------------
PAGES = [("Bar", "layout, size, behaviour"), ("Keys", "which key fires a slot"), ("Slots", "what each slot does"),
         ("Spells & skills", "drag them onto slots")]


def rail(c, page, msg="", new=True):
    h = CLIENT_H
    c.d.rectangle((c.X(0), c.Y(0), c.X(RAIL_W - 1), c.Y(h - 1)), fill=RAIL)
    y = G * 2
    for i, (n, sub) in enumerate(PAGES):
        on = i == page
        c.rect(G, y, RAIL_W - 2 * G, 48, ACC_DIM if on else RAIL, outline=ACCENT if on else None)
        c.txt(G + 14, y + 4, RAIL_W - 2 * G - 20, 22, n, 15, 700 if on else 600, TEXT if on else DIM)
        c.txt(G + 14, y + 25, RAIL_W - 2 * G - 20, 18, sub, 12, 400, DIM)
        y += 56
    if msg:
        my = h - G * 2 - 32 - 22 - 132
        c.rect(G, my, RAIL_W - 2 * G, 126, CARD, outline=BORDER)
        # smallWrap: wrapped, measured per line
        words, line, ly = msg.split(), "", my + 6
        for wd in words:
            t = (line + " " + wd).strip()
            if c.d.textlength(t, font=font(12, 400)) > RAIL_W - 4 * G:
                c.txt(G * 2, ly, RAIL_W - 4 * G, 16, line, 12, 400, DIM)
                line, ly = wd, ly + 16
            else:
                line = t
        c.txt(G * 2, ly, RAIL_W - 4 * G, 16, line, 12, 400, DIM)
    c.txt(G * 2, h - G * 2 - 32 - 22, RAIL_W - 4 * G, 18, "Changes apply at once", 12, 400, DIM)
    if new and NM.MODE == "fixed":   # 2026-10-23: the reset button spans the rail
        c.button(G, h - G * 2 - 32, RAIL_W - 2 * G - 30, 32, "Reset defaults")
        c.q(RAIL_W - G - 22, h - G * 2 - 27)
    else:
        c.button(G * 2, h - G * 2 - 32, RAIL_W - 4 * G - 30, 32, "Reset defaults" if new else "Reset to defaults")
        c.q(RAIL_W - G * 2 - 22, h - G * 2 - 27)


def title_help(c, open_):
    # title bar "? How it works" (window coordinates -> client: y is negative)
    x = W - E - G - 24 - 8 - HELP_BTN_W - c.ox
    c.button(x, (TITLE - 28) // 2 - TITLE, HELP_BTN_W, 28, "? How it works", "primary" if open_ else "secondary")


def help_card(c):
    h = 48 + len(HELP) * HELP_LINE + 46
    x, y = CW_CLIENT - G * 2 - HELP_W, G
    c.card(x, y, HELP_W, h, hi=True)
    c.txt(x + 16, y + 10, HELP_W - 32, 26, "How the action bar works", 16, 700, TEXT)
    for i, t in enumerate(HELP):
        ly = y + 46 + i * HELP_LINE
        c.txt(x + 16, ly, 20, 20, str(i + 1), 14, 700, ACCENT)
        c.txt(x + 38, ly, HELP_W - 54, 20, t, 13, 400, DIM)
    c.button(x + HELP_W - 16 - 96, y + h - 40, 96, 30, "Got it", "primary")


BAR_ICONS = ["skills/combat_2hsword01.dds", "skills/spells/airmagic_electricjolt01.dds", "skills/spells/airmagic_balllightning01.dds",
             None, "skills/spells/firemagic_fireball01.dds", None, None, "skills/spells/lessermagic_healself01.dds", None, None]


def picture(c, x, y, shown_set, active_set, sel, keys_page=False, new=True, own=None):
    """hlw (one set, 44 px) + selection outline + (new) "+" on empty slots and the active-set note"""
    icons = BAR_ICONS if shown_set == 0 else ["skills/spells/lessermagic_mana2stamina01.dds", "skills/spells/lessermagic_stamina2health01.dds",
                                              "skills/spells/lessermagic_health2mana01.dds", "skills/spells/greatermagic_healother01.dds", None, None, None, None, None, None]
    for r in range(10):
        sx = x + r * (PIC + 2) + 6        # hlw MARGIN 6, GAP 2
        tile = M.load("gui/dfui/hud/slot_44.dds").convert("RGBA")
        c.im.paste(tile, (c.X(sx), c.Y(y)), tile)
        if icons[r]:
            c.icon("gui/" + icons[r], sx, y, PIC)
        elif new:
            c.txt(sx, y, PIC, PIC, "+", 20, 400, MUTED, center=True)
        k = (own or {}).get(r) or (str((r + 1) % 10) if shown_set == active_set else "")
        if k:
            f = font(10, 700, True)
            bw = max(15, int(c.d.textlength(k, font=f)) + 6)
            c.rect(sx + PIC - 2 - bw, y + 2, bw, 15, (20, 23, 28), outline=(75, 85, 99), r=3)
            c.txt(sx + PIC - 2 - bw, y + 2, bw, 15, k, 10, 700, TEXT, center=True)
        if r == sel:
            c.d.rounded_rectangle((c.X(sx - 1), c.Y(y - 1), c.X(sx + PIC), c.Y(y + PIC)), radius=5, outline=ACCENT, width=3)
    c.q(x + 10 * (PIC + 2) + 14, y + (PIC - 22) // 2)
    if new:
        nx, w = x + 10 * (PIC + 2) + 44, 108
        if shown_set == active_set:
            c.txt(nx, y + 2, w, 20, "Active set", 13, 600, OK)
            c.txt(nx, y + 22, w, 18, "keys 1..0 fire it", 12, 400, DIM)
        else:
            c.txt(nx, y + 2, w, 20, "Not active", 13, 600, DIM)
            c.txt(nx, y + 22, w, 18, "press S+%d for it" % (shown_set + 1), 12, 400, DIM)
    if keys_page:
        pass


def set_picker(c, x, y, s):
    c.button(x, y, 32, 28, "<", pad=4)
    c.txt(x + 40, y, 64, 28, "Set %d" % (s + 1), 16, 700, TEXT)
    c.button(x + 104, y, 32, 28, ">", pad=4)
    c.q(x + 142, y + 3)


def page_abilities(c, new=True, filt=0, open_=(), search="", shown_set=0, active_set=0, hidden=(), scroll=0):
    x, cw, h = RAIL_W + 2 * G, CW_CLIENT - RAIL_W - 4 * G, CLIENT_H
    y, lx = G * 2, 16
    c.card(x, y, cw, 118)
    set_picker(c, x + lx, y + 8, shown_set)
    if new:
        c.wrap(x + lx + 170, y + 6, cw - lx - 190, 40, "Drag an icon from the list below onto a slot - here or on your bar. Ctrl+drop adds it as another entry.")
    else:   # the old dck with the small style: one line, clipped
        c.txt(x + lx + 170, y + 8, cw - lx - 190, 28, "Drop on a slot here or on your bar. Ctrl+drop adds another entry. Drag a slot out to clear it.", 12, 400, DIM)
    picture(c, x + lx, y + 50, shown_set, active_set, 5, new=new)
    y += 118 + 12
    if new:
        if NM.MODE == "fixed":       # 2026-10-23: magnifier + field, no placeholder (the edit box drew over it in game)
            ic = M.load("gui/dfadmin/icon_search_normal.dds").convert("RGBA")
            c.im.paste(ic, (c.X(x), c.Y(y + 3)), ic)
            c.rect(x + 28, y, SEARCH_W - 28, 30, INPUT, outline=INB, r=4)
            if search:
                c.txt(x + 36, y, SEARCH_W - 44, 30, search, 14, 400, TEXT)
        else:
            c.rect(x, y, SEARCH_W, 30, INPUT, outline=INB, r=4)
            if search:
                c.txt(x + 8, y, SEARCH_W - 16, 30, search, 14, 400, TEXT)
            else:
                c.txt(x + 12, y, SEARCH_W - 20, 30, "Search...", 13, 400, MUTED)
        for i, n in enumerate(("All", "Spells", "Skills")):
            c.button(x + FILTER_X + i * (FILTER_W + 4), y + 1, FILTER_W, 28, n, "primary" if filt == i else "secondary")
        c.q(x + FILTER_X + 3 * (FILTER_W + 4), y + 4)
        c.button(x + cw - 2 * ALL_W - 6, y + 1, ALL_W, 28, "Expand all")
        c.button(x + cw - ALL_W, y + 1, ALL_W, 28, "Collapse all")
        res_y, res_h = y + 42, h - (y + 42) - 46
        list_new(c, x, res_y, cw, res_h, filt, set(open_), search, set(hidden), scroll)
    else:
        c.rect(x, y, 260, 30, INPUT, outline=INB, r=4)
        c.txt(x + 12, y, 220, 30, "Search spells and skills...", 13, 400, MUTED)
        for i, n in enumerate(("All", "Spells", "Skills")):
            c.button(x + 268 + i * 74, y + 1, 70, 28, n, "primary" if filt == i else "secondary")
        c.q(x + 268 + 3 * 74 + 2, y + 4)
        res_y, res_h = y + 42, h - (y + 42) - 74
        list_old(c, x, res_y, cw, res_h, filt)
    c.txt(x, h - 36, cw, 20, "Click a row to put it into the selected slot (set %d, slot 6). Only what your character knows is listed." % (shown_set + 1), 12, 400, DIM)


def row_box(c, rx, y, colw, it):
    c.rect(rx, y, colw, AB_ROW - 6, BTN2, outline=(75, 85, 99))
    p = icon_path(it["group"], it["name"], it["spell"])
    if p:
        c.icon(p, rx + 4, y + 3, AB_ROW - 12)
    else:
        c.rect(rx + 4, y + 3, AB_ROW - 12, AB_ROW - 12, (60, 70, 85), r=3)
    tw = colw - AB_ROW - 6
    c.txt(rx + AB_ROW, y + 1, tw, 18, fitw(c, it["name"], tw - 4, 12, 700), 12, 700, TEXT)
    c.txt(rx + AB_ROW, y + 17, tw, 16, "level %d" % it["level"], 11, 400, DIM)


def list_new(c, x, y0, cw, h, filt, open_, search, hidden, scroll):
    lst = items(filt, search.lower())
    pw = cw - VP_CHROME
    colw = (pw - 8 - 16) // 3
    rows = layout([it["key"] for it in lst], open_, bool(search), hidden)
    total = rows[-1][3]
    # viewport: rounded border, inner area (8 px border), scrollbar 18 px at the right
    c.rect(x, y0, cw, h, WIN, outline=BORDER, r=6)
    inner = Image.new("RGB", (pw, max(total + 4, 40, h - 16 + 400)), WIN)   # the viewport shows its background below short content
    sub = Canvas.__new__(Canvas)
    sub.im, sub.d, sub.over, sub.ox, sub.oy, sub.name = inner, ImageDraw.Draw(inner), c.over, 0, 0, ""
    for kind, i, col, yy in rows[:-1]:
        it = lst[i]
        if kind == 0:
            opened = (it["key"] not in hidden) if search else (it["key"] in open_)
            sub.rect(4, yy, pw - 8, AB_HEAD - 2, BTN2, outline=(75, 85, 99))
            chev = M.load("gui/dfadmin/sb_arrow_%s_normal.dds" % ("down" if opened else "right")).convert("RGBA")
            inner.paste(chev, (12, yy + (AB_HEAD - 2 - 16) // 2), chev)
            n = col
            count = "%d %s" % (n, ("spell" if n == 1 else "spells") if it["spell"] else ("skill" if n == 1 else "skills"))
            cwid = int(sub.d.textlength(count, font=font(12, 600))) + 4
            name_w = pw - 8 - 36 - cwid - 20
            sub.txt(36, yy, name_w, AB_HEAD - 2, fitw(sub, it["group"], name_w - 4, 13, 700), 13, 700, ACC_T)
            sub.txt(pw - 4 - 12 - cwid, yy, cwid + 2, AB_HEAD - 2, count, 12, 600, DIM)
        else:
            row_box(sub, 4 + col * (colw + 8), yy, colw, it)
    if not lst:
        sub.txt(8, 8, pw - 16, 22, 'Nothing matches "%s".' % search if search else "No spells or skills found for this character yet.", 13, 400, DIM)
    vis_h = h - 16
    crop = inner.crop((0, scroll, pw, scroll + vis_h))
    c.im.paste(crop, (c.X(x + 8), c.Y(y0 + 8)))
    # scrollbar
    sbx = x + cw - 8 - 18
    c.rect(sbx, y0 + 8, 18, vis_h, (35, 39, 46), r=4)
    if total > vis_h:
        th = max(24, vis_h * vis_h // total)
        ty = y0 + 8 + (vis_h - th) * scroll // max(1, total - vis_h)
        c.rect(sbx + 3, ty, 12, th, (75, 85, 99), r=4)


def list_old(c, x, y0, cw, h, filt):
    """the previous commit's paged list (page 1)"""
    lst = items(filt)
    colw = (cw - 16) // 3
    y, col, g = 0, 0, None
    for it in lst:
        if it["group"] != g:
            if g is not None and col > 0:
                y += AB_ROW
            if y + 24 + AB_ROW > h:
                break
            g, col = it["group"], 0
            c.txt(x + 4, y0 + y, cw - 8, 22, it["group"] + "   " + ("spells" if it["spell"] else "skills"), 13, 700, ACC_T)
            y += 24
        if y + AB_ROW > h:
            break
        row_box(c, x + col * (colw + 8), y0 + y, colw, it)
        col += 1
        if col == 3:
            col, y = 0, y + AB_ROW
    py = y0 + h + 4
    c.button(x + cw - 128, py, 28, 26, "<", pad=4)
    c.txt(x + cw - 96, py, 64, 26, "1 / 6", 12, 600, DIM, center=True)
    c.button(x + cw - 28, py, 28, 26, ">", pad=4)


def page_keys(c, new=True, shown_set=0, active_set=0):
    x, cw = RAIL_W + 2 * G, CW_CLIENT - RAIL_W - 4 * G
    y, lx = G * 2, 16
    c.card(x, y, cw, 150)
    set_picker(c, x + lx, y + 8, shown_set)
    picture(c, x + lx, y + 44, shown_set, active_set, 2, keys_page=True, new=new)
    c.txt(x + lx, y + 118, cw - 32, 20, "Click a slot, then Set key... and press the key or mouse button you want (Shift / Ctrl / Alt work too).", 12, 400, DIM)
    y += 150 + G * 2
    c.card(x, y, cw, 136)
    c.txt(x + lx, y + 8, cw - 32, 24, "Set %d, slot 3: Ball Lightning" % (shown_set + 1), 16, 700, TEXT)
    c.txt(x + lx, y + 42, 130, 22, "Keys that fire it", 13, 600, DIM)
    c.txt(x + 150, y + 42, 60, 22, "none", 13, 400, DIM)
    c.txt(x + 214, y + 42, cw - 240, 22, "no key of its own yet", 12, 400, DIM)
    c.txt(x + 150, y + 66, 60, 22, "3", 14, 700, TEXT)
    c.txt(x + 214, y + 66, cw - 240, 22, "slot 3 of the active set (this set is active)", 12, 400, DIM)
    c.button(x + lx, y + 96, 170, 30, "Set key...", "primary")
    c.button(x + lx + 178, y + 96, 110, 30, "Clear key")
    c.q(x + lx + 296, y + 100)
    y += 136 + G * 2
    c.card(x, y, cw, 160)
    c.txt(x + lx, y + 8, cw - 32, 24, "How keys work", 16, 700, TEXT)
    lines = ["1 .. 0 fire the slots of the active set.  Shift+1 .. 0 switch sets.",
             "A slot can also have its own key: it fires that slot from any set.",
             "Taking a key that does something else moves it here and tells you which action lost it.",
             "Never taken: GUI mode, chat, attack (left mouse), movement - change those in Options.",
             "Shortcut on the bar: the key button, then point at a slot and press a key (Esc ends)."]
    for i, t in enumerate(lines):
        c.txt(x + lx, y + 40 + i * 22, cw - 32, 20, t, 14 if i < 2 else 12, 400, TEXT if i < 2 else DIM)



TGL = {True: (59, 130, 246), False: (75, 85, 99)}


def toggle(c, x, y, on, text, hint=True, cw=None):
    """DfUiBarSettings.toggle: 40x20 switch, label = its own text width + 8 (14 px), '?' after it"""
    c.rect(x, y + 4, 40, 20, TGL[on], r=10)
    c.d.ellipse((c.X(x + (22 if on else 2)), c.Y(y + 6), c.X(x + (38 if on else 18)), c.Y(y + 22)), fill=TEXT)
    tw = int(NM.need(text, 14, 400))
    c.txt(x + 50, y, tw + 8, 28, text, 14, 400, TEXT)
    if hint:
        c.q(x + 50 + tw + 10, y + 3)
        if cw is not None and x + 50 + tw + 10 + 22 > cw:
            c.over.append((text + " [the ? leaves the card]", cw, x + 50 + tw + 32))


def page_bar(c):
    """DfUiBarSettings.pageBar with an open bar of one row"""
    x, cw = RAIL_W + 2 * G, CW_CLIENT - RAIL_W - 4 * G
    y, lx, cx = G * 2, 16, 170
    c.card(x, y, cw, 150)
    c.txt(x + lx, y + 8, 200, 24, "Layout", 16, 700, TEXT)
    c.txt(x + lx, y + 40, 150, 28, "Bars shown", 13, 600, DIM)
    for i in range(3):
        c.button(x + cx + i * 48, y + 40, 44, 28, str(i + 1), "primary" if i == 0 else "secondary")
    c.q(x + cx + 3 * 48 + 4, y + 43)
    c.txt(x + lx, y + 78, 150, 28, "Shape", 13, 600, DIM)
    for i, (p, r) in enumerate(((10, 1), (5, 2), (4, 3), (2, 5), (1, 10))):
        c.button(x + cx + i * 76, y + 78, 72, 28, "%d x %d" % (p, r), "primary" if i == 0 else "secondary")
    c.q(x + cx + 5 * 76 + 4, y + 81)
    c.txt(x + lx, y + 114, 150, 28, "Slot size", 13, 600, DIM)
    c.button(x + cx, y + 114, 32, 28, "-", pad=4)
    c.txt(x + cx + 40, y + 114, 64, 28, "44 px", 14, 700, TEXT)
    c.button(x + cx + 104, y + 114, 32, 28, "+", pad=4)
    c.txt(x + cx + 150, y + 114, cw - cx - 170, 28, "or drag the corner grip of the bar", 12, 400, DIM)
    y += 150 + G * 2
    rows = 1
    ch = 44 + rows * 36
    c.card(x, y, cw, ch)
    c.txt(x + lx, y + 8, 220, 24, "Sets on the bars", 16, 700, TEXT)
    c.q(x + lx + 150, y + 11)
    if NM.need("Sets on the bars", 16, 700) > 150 - 6:
        c.over.append(("Sets on the bars [runs under its ?]", 144, int(NM.need("Sets on the bars", 16, 700))))
    ry = y + 42
    c.txt(x + lx, ry, 150, 28, "Bar 1", 13, 600, DIM)
    c.button(x + cx, ry, 32, 28, "<", pad=4)
    c.txt(x + cx + 40, ry, 64, 28, "Set 1", 14, 700, TEXT)
    c.button(x + cx + 104, ry, 32, 28, ">", pad=4)
    c.txt(x + cx + 150, ry, cw - cx - 170, 28, "the active set - Shift+1..0 and the arrows change it too", 12, 400, DIM)
    y += ch + G * 2
    c.card(x, y, cw, 44 + 6 * 34)
    c.txt(x + lx, y + 8, 220, 24, "Behaviour", 16, 700, TEXT)
    ry = y + 42
    for on, t in ((False, "Lock the slots (no dragging out by accident)"), (True, "Click sound when a slot fires"),
                  (True, "Show key labels on the slots"), (True, "Show cooldown seconds"),
                  (True, "Weapon slots: in your hands and drawn in one press")):
        toggle(c, x + lx, ry, on, t, cw=x + cw)
        ry += 34
    # 2026-10-23: Parry Hold / Toggle row (DfUiBarSettings.pageBar)
    c.txt(x + lx, ry, 150, 28, "Parry", 13, 600, DIM)
    c.button(x + cx, ry, 72, 28, "Hold", "primary")
    c.button(x + cx + 76, ry, 72, 28, "Toggle")
    c.q(x + cx + 156, ry + 3)
    c.txt(x + cx + 186, ry, cw - cx - 202, 28, "up while the key is held", 12, 400, DIM)


def page_slots(c):
    """DfUiBarSettings.pageSlots, a skill slot with two entries"""
    x, cw = RAIL_W + 2 * G, CW_CLIENT - RAIL_W - 4 * G
    y, lx = G * 2, 16
    c.card(x, y, cw, 128)
    set_picker(c, x + lx, y + 8, 0)
    c.wrap(x + lx + 170, y + 4, cw - lx - 190, 36, "Click a slot to change it; drop spells, skills or items on it. Shift+click on the bar opens this page.")
    picture(c, x + lx, y + 44, 0, 0, 2)
    y += 128 + G * 2
    entries = ["Ball Lightning", "Lightning Bolt"]
    lw = 268
    eh = 44 + len(entries) * 32 + 28 + 70
    c.card(x, y, lw, eh)
    c.txt(x + lx, y + 8, 200, 24, "Entries  2 / 10", 16, 700, TEXT)
    c.q(x + lx + 150, y + 11)
    for i, n in enumerate(entries):
        ry = y + 42 + i * 32
        nw = lw - 16 - 3 * 30 - 12
        c.button(x + 8, ry, nw, 28, n, "primary" if i == 0 else "secondary")
        c.button(x + 8 + nw + 4, ry + 1, 26, 26, "^", "pick", pad=4)
        c.button(x + 8 + nw + 34, ry + 1, 26, 26, "v", "pick", pad=4)
        c.button(x + 8 + nw + 64, ry + 1, 26, 26, "x", "danger", pad=4)
    fy = y + 42 + len(entries) * 32
    c.txt(x + lx, fy, lw - 32, 20, "Click an entry to use it next.", 12, 400, DIM)
    c.rect(x + 8, fy + 26, lw - 16, 64, INPUT, outline=BORDER)
    c.txt(x + 18, fy + 30, lw - 36, 18, "Add more:", 14, 700, TEXT)
    c.txt(x + 18, fy + 48, lw - 36, 18, "Hold Ctrl and drag a skill, spell or item", 12, 400, DIM)
    c.txt(x + 18, fy + 66, lw - 36, 18, "onto this slot on your bar. Up to 10.", 12, 400, DIM)
    rx, rw, ry = x + lw + 12, cw - lw - 12, y
    c.card(rx, ry, rw, 96)
    c.txt(rx + lx, ry + 8, 200, 24, "When pressed", 16, 700, TEXT)
    c.q(rx + lx + 130, ry + 11)
    bw = (rw - 32 - 8) // 3
    for i, m in enumerate(("Normal", "Cycle", "Priority")):
        c.button(rx + lx + i * (bw + 4), ry + 40, bw, 28, m, "primary" if i == 0 else "secondary")
    c.txt(rx + lx, ry + 72, rw - 32, 18, "Uses the selected entry.", 12, 400, DIM)
    ry += 96 + G
    c.card(rx, ry, rw, 152)
    c.txt(rx + lx, ry + 8, 200, 24, "Cast", 16, 700, TEXT)
    c.q(rx + lx + 50, ry + 11)
    cbw = (rw - 32 - 12) // 4
    for i, m in enumerate(("Normal", "Quick", "Auto", "Release")):
        c.button(rx + lx + i * (cbw + 4), ry + 40, cbw, 28, m, "primary" if i == 1 else "secondary")
    c.txt(rx + lx, ry + 72, rw - 32, 18, "Hold the key to aim, let go to fire.", 12, 400, DIM)
    c.txt(rx + lx, ry + 96, 90, 22, "Equip first:", 13, 600, DIM)
    c.q(rx + lx + 92, ry + 97)
    c.txt(rx + lx + 122, ry + 96, rw - lx - 140, 22, "nothing", 13, 400, DIM)
    c.button(rx + lx, ry + 120, 140, 26, "Weapon in hand")
    c.button(rx + lx + 146, ry + 120, 70, 26, "Clear")
    ry += 152 + G
    c.card(rx, ry, rw, 82)
    c.txt(rx + lx, ry + 8, 200, 24, "After it is used", 16, 700, TEXT)
    c.q(rx + lx + 140, ry + 11)
    c.txt(rx + lx, ry + 44, 130, 28, "Switch the bar to", 13, 600, DIM)
    c.button(rx + lx + 136, ry + 44, 32, 28, "<", pad=4)
    c.txt(rx + lx + 176, ry + 44, 64, 28, "stay", 14, 700, TEXT)
    c.button(rx + lx + 240, ry + 44, 32, 28, ">", pad=4)
    ry += 82 + G
    c.button(x + cw - 170, ry, 170, 30, "Reset this slot")


def fit_name(t, w):
    """DfUiBarSettings.fit: cut to the width with ..."""
    if NM.need(t, 14, 400) <= w:
        return t
    while len(t) > 1 and NM.need(t + "...", 14, 400) > w:
        t = t[:-1]
    return t + "..."


def page_slots_pair(c):
    """DfUiBarSettings.pageSlotsPair (2026-10-23): a weapon pair slot (sword + shield)"""
    x, cw = RAIL_W + 2 * G, CW_CLIENT - RAIL_W - 4 * G
    y, lx = G * 2, 16
    c.card(x, y, cw, 128)
    set_picker(c, x + lx, y + 8, 0)
    c.wrap(x + lx + 170, y + 4, cw - lx - 190, 36, "Click a slot to change it; drop spells, skills or items on it. Shift+click on the bar opens this page.")
    picture(c, x + lx, y + 44, 0, 0, 2)
    y += 128 + G * 2
    lw = 268
    c.card(x, y, lw, 44 + 2 * 32 + 70)
    c.txt(x + lx, y + 8, 200, 24, "Weapon pair", 16, 700, TEXT)
    c.q(x + lx + 116, y + 11)
    if NM.need("Weapon pair", 16, 700) > 116 - 6:
        c.over.append(("Weapon pair [runs under its ?]", 110, int(NM.need("Weapon pair", 16, 700))))
    for i, (what, name) in enumerate((("Weapon", "Mercian Longsword of the North"), ("Off-hand", "Dwarven Battle Shield"))):
        ry = y + 42 + i * 32
        nw = lw - 16 - 70 - 34
        c.txt(x + lx, ry, 70, 28, what, 13, 600, DIM)
        c.txt(x + lx + 72, ry, nw - 8, 28, fit_name(name, nw - 8), 14, 400, TEXT)
        c.button(x + lw - 8 - 26, ry + 1, 26, 26, "x", "danger", pad=4)
    c.txt(x + lx, y + 42 + 64 + 4, lw - 32, 18, "Drop another weapon or shield on the", 12, 400, DIM)
    c.txt(x + lx, y + 42 + 64 + 24, lw - 32, 18, "slot to swap that half. x splits it.", 12, 400, DIM)
    rx, rw, ry = x + lw + 12, cw - lw - 12, y
    c.card(rx, ry, rw, 176)
    c.txt(rx + lx, ry + 8, 200, 24, "When pressed", 16, 700, TEXT)
    c.txt(rx + lx, ry + 40, rw - 32, 20, "Weapon in your hands, off-hand on,", 14, 400, TEXT)
    c.txt(rx + lx, ry + 62, rw - 32, 20, "then drawn - in one press.", 14, 400, TEXT)
    toggle(c, rx + lx, ry + 92, True, "Parry with this key", cw=rx + rw)
    c.txt(rx + lx, ry + 126, rw - 32, 18, "Tap: both out. Hold: both out, then parry while held.", 12, 400, DIM)
    c.txt(rx + lx, ry + 146, rw - 32, 18, "Already out: every press parries until you let go.", 12, 400, DIM)
    ry += 176 + G
    c.card(rx, ry, rw, 82)
    c.txt(rx + lx, ry + 8, 200, 24, "After it is used", 16, 700, TEXT)
    c.q(rx + lx + 140, ry + 11)
    c.txt(rx + lx, ry + 44, 130, 28, "Switch the bar to", 13, 600, DIM)
    c.button(rx + lx + 136, ry + 44, 32, 28, "<", pad=4)
    c.txt(rx + lx + 176, ry + 44, 64, 28, "stay", 14, 700, TEXT)
    c.button(rx + lx + 240, ry + 44, 32, 28, ">", pad=4)
    ry += 82 + G
    c.card(rx, ry, rw, 116)
    c.txt(rx + lx, ry + 8, 200, 24, "Weapon", 16, 700, TEXT)
    toggle(c, rx + lx, ry + 44, True, "Draw on press", cw=rx + rw)
    toggle(c, rx + lx, ry + 78, False, "Auto parry", cw=rx + rw)


def render(name, page, new=True, help_open=False, msg="", **kw):
    c = Canvas(name)
    if new:
        title_help(c, help_open)
    rail(c, page, msg, new)
    if page == 3:
        page_abilities(c, new=new, **kw)
    elif page == 0:
        page_bar(c)
    elif page == 2:
        page_slots(c)
    elif page == 22:
        page_slots_pair(c)
    else:
        page_keys(c, new=new, **kw)
    if help_open:
        help_card(c)
    return c


def main():
    shots = [
        render("before_spells_skills_paged", 3, new=False),
        render("after_spells_skills_collapsed", 3),
        render("after_spells_skills_two_open", 3, open_=("S:Fire Magic", "S:Lesser Magic")),
        render("after_spells_skills_scrolled", 3, open_=("S:Fire Magic", "S:Lesser Magic", "S:Air Magic", "K:Sword Skills"), scroll=260),
        render("after_spells_skills_search_heal", 3, search="heal"),
        render("after_spells_skills_set2_not_active", 3, filt=2, open_=("K:Archery Skills", "K:Sword Skills"), shown_set=1, active_set=0),
        render("before_keys", 1, new=False),
        render("after_keys_first_visit_help", 1, help_open=True),
        render("after_keys_set2_not_active", 1, shown_set=1, active_set=0),
        render("after_bar", 0),
        render("after_slots", 2),
        render("after_slots_weapon_pair", 22),
    ]
    if NM.MODE == "shipped":      # the calibration pair for images/42.png: the classes as shipped, in the game's metrics
        shots = [render("ingame_as_shipped_spells_skills", 3, open_=()), render("ingame_as_shipped_keys", 1),
                 render("ingame_as_shipped_bar", 0), render("ingame_as_shipped_slots", 2)]
        for c in shots:
            print(c.save())
            for t, w, need in c.over:
                print("   clipped in game: %r needs %d px in %d" % (t, need, w))
        return 0
    bad = 0
    for c in shots:
        p = c.save()
        print(p)
        for t, w, need in c.over:
            if c.name.startswith("before_"):
                print("   (before) overflow: %r needs %d px in %d" % (t, need, w))
            else:
                bad += 1
                print("   OVERFLOW: %r needs %d px in %d" % (t, need, w))
    print("no clipped text in the after renders" if bad == 0 else "%d clipped texts" % bad)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
