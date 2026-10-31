r"""Mock-ups of the Action Bar Settings window (design before build). Same look as the /admin window and the bar:
dark panels, one blue accent, Segoe UI, 8 px grid. Renders into Source/override_ui/actionbar_mockups/settings_*.png.

  python -I 32bit/Server/tools/actionbar_settings_mockups.py
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import actionbar_mockups as M
from PIL import Image, ImageDraw

OUT = M.OUT
FB, FS = M.FB, M.FS
TEXT, DIM, ACCENT = M.TEXT, M.DIM, M.ACCENT
MUTED = (107, 116, 131, 255)
WIN, BAR, RAIL, CARD = (30, 33, 38, 255), (39, 43, 50, 255), (26, 29, 34, 255), (42, 47, 55, 255)
BORDER, IN_BORDER = (58, 65, 75, 255), (75, 85, 99, 255)
W, H = 880, 660
RAIL_W = 168
G = 8


class Win:
    def __init__(self, title, page):
        self.im = Image.new("RGBA", (W, H), WIN)
        self.d = ImageDraw.Draw(self.im)
        d = self.d
        d.rectangle((0, 0, W - 1, 47), fill=BAR)
        d.line((0, 47, W, 47), fill=BORDER)
        d.rectangle((0, 0, W - 1, H - 1), outline=(74, 82, 96, 255))
        cog = M.load("gui/dfui/hud/hb_gear_normal.dds") if os.path.exists(M.T + "hud/hb_gear_normal.dds") else None
        d.text((20, 24), title, font=M.font(FB, 18), fill=TEXT, anchor="lm")
        d.line((W - 38, 16, W - 22, 32), fill=DIM, width=2)
        d.line((W - 22, 16, W - 38, 32), fill=DIM, width=2)
        d.rectangle((0, 48, RAIL_W, H - 2), fill=RAIL)
        y = 64
        for name, sub in (("Bar", "layout, size, behaviour"), ("Keys", "which key fires a slot"), ("Slots", "what each slot does"),
                          ("Spells & skills", "drag them onto slots")):
            on = name == page
            if on:
                d.rounded_rectangle((8, y, RAIL_W - 8, y + 44), radius=6, fill=(31, 58, 102, 255), outline=ACCENT)
            d.text((22, y + 14), name, font=M.font(FB if on else FS, 15), fill=TEXT if on else DIM, anchor="lm")
            d.text((22, y + 32), sub, font=M.font(FS, 11), fill=DIM if on else MUTED, anchor="lm")
            y += 52
        self.btn(16, H - 48, RAIL_W - 32, "Reset to defaults")
        d.text((16, H - 70), "Changes apply at once", font=M.font(FS, 11), fill=MUTED)
        self.x0 = RAIL_W + 16
        self.cw = W - self.x0 - 16

    def btn(self, x, y, w, t, primary=False, danger=False, h=28, size=13):
        d = self.d
        fill = ACCENT if primary else (239, 68, 68, 255) if danger else (58, 65, 75, 255)
        d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=fill, outline=fill if primary or danger else IN_BORDER)
        d.text((x + w / 2, y + h / 2), t, font=M.font(FB, size), fill=TEXT, anchor="mm")

    def card(self, x, y, w, h, title, hint=None):
        d = self.d
        d.rounded_rectangle((x, y, x + w, y + h), radius=8, fill=CARD, outline=BORDER)
        d.text((x + 16, y + 10), title, font=M.font(FB, 15), fill=TEXT)
        if hint:
            tw = d.textlength(title, font=M.font(FB, 15))
            self.q(x + 16 + tw + 8, y + 11)

    def q(self, x, y):
        d = self.d
        d.ellipse((x, y, x + 16, y + 16), fill=(31, 58, 102, 255), outline=ACCENT)
        d.text((x + 8, y + 8), "?", font=M.font(FB, 11), fill=TEXT, anchor="mm")

    def label(self, x, y, t, dim=False, size=13, bold=False):
        self.d.text((x, y), t, font=M.font(FB if bold else FS, size), fill=DIM if dim else TEXT, anchor="lm")

    def toggle(self, x, y, on, text, hint=False):
        d = self.d
        d.rounded_rectangle((x, y, x + 36, y + 20), radius=10, fill=ACCENT if on else (58, 65, 75, 255), outline=ACCENT if on else IN_BORDER)
        cx = x + 26 if on else x + 10
        d.ellipse((cx - 7, y + 3, cx + 7, y + 17), fill=TEXT)
        d.text((x + 46, y + 10), text, font=M.font(FS, 13), fill=TEXT, anchor="lm")
        if hint:
            self.q(x + 46 + d.textlength(text, font=M.font(FS, 13)) + 8, y + 2)

    def segmented(self, x, y, items, active, w):
        for i, t in enumerate(items):
            self.btn(x + i * (w + 4), y, w, t, i == active)

    def tooltip(self, x, y, lines, w=330):
        f = M.font(FS, 12)
        h = 12 + 18 * len(lines)
        self.d.rounded_rectangle((x, y, x + w, y + h), radius=6, fill=(21, 24, 28, 250), outline=ACCENT)
        for i, (t, c) in enumerate(lines):
            self.d.text((x + 10, y + 7 + 18 * i), t, font=f, fill=c)

    def save(self, name, bar=None):
        pad = 20
        bh = 0 if bar is None else bar.height + 24
        bg = Image.new("RGBA", (W + 2 * pad, H + 2 * pad + bh), (19, 22, 26, 255))
        if bar is not None:
            bg.alpha_composite(bar, (pad, pad))
        bg.alpha_composite(self.im, (pad, pad + bh))
        bg = bg.resize((bg.width * 2, bg.height * 2), Image.NEAREST)
        bg.save(OUT + "/" + name)
        return OUT + "/" + name


def mini_bar(w, x, y, slot, keys, icons, selected=-1, pips=None, counts=None, key_sel=False):
    """a picture of one bar inside the window: tiles, icons, key badges; selected slot outlined"""
    im, d = w.im, w.d
    gap = 4
    for i in range(10):
        sx = x + i * (slot + gap)
        tile = M.load("gui/dfui/hud/slot_%d.dds" % slot)
        im.alpha_composite(tile, (sx, y))
        if icons[i]:
            ic = M.load("gui/" + icons[i])
            ic = ic.crop((0, 0, min(ic.width, 64), min(ic.height, 64))).resize((slot, slot), Image.BILINEAR)
            im.alpha_composite(ic, (sx, y))
        k = keys[i]
        if k:
            f = M.font(FB, 9 if slot <= 40 else 10)
            tw = d.textlength(k, font=f)
            bw, bh = int(max(14, tw + 6)), 14
            M.badge(im, d, k, sx + slot - 2 - bw, y + 2, bw, bh, f, TEXT)
        if pips and pips.get(i):
            f = M.font(FB, 10)
            t, prio = pips[i]
            bw = int(max(15, d.textlength(t, font=f) + 6))
            M.badge(im, d, t, sx + 1, y + slot - 16, bw, 15, f, (34, 197, 94, 255) if prio else (156, 195, 255, 255))
        if counts and counts.get(i):
            f = M.font(FB, 10)
            t = counts[i]
            bw = int(max(15, d.textlength(t, font=f) + 6))
            M.badge(im, d, t, sx + slot - 1 - bw, y + slot - 16, bw, 15, f, TEXT)
        if i == selected:
            d.rounded_rectangle((sx - 2, y - 2, sx + slot + 1, y + slot + 1), radius=6, outline=ACCENT, width=3)
            d.text((sx + slot / 2, y + slot + 12), "selected" if not key_sel else "press a key...", font=M.font(FB, 11), fill=ACCENT, anchor="mm")


ICONS = M.SKILLS
OWN = ["RMB", "Q", "S+E", "M4", "5", "6", "Tab", "A+F1", "9", "Caps"]


def page_bar():
    w = Win("Action Bar Settings", "Bar")
    x, cw = w.x0, w.cw
    y = 64
    w.card(x, y, cw, 172, "Layout")
    w.label(x + 16, y + 52, "Bars shown", dim=True); w.segmented(x + 160, y + 38, ["1", "2", "3"], 1, 44)
    w.q(x + 160 + 3 * 48 + 4, y + 44)
    w.label(x + 16, y + 92, "Shape", dim=True); w.segmented(x + 160, y + 78, ["10 x 1", "5 x 2", "4 x 3", "2 x 5", "1 x 10"], 0, 64)
    w.label(x + 16, y + 132, "Slot size", dim=True)
    w.btn(x + 160, y + 118, 28, "-"); w.label(x + 200, y + 132, "48 px", bold=True); w.btn(x + 252, y + 118, 28, "+")
    w.label(x + 296, y + 132, "or drag the corner grip of the bar", dim=True, size=12)
    y += 172 + 16
    w.card(x, y, cw, 128, "Sets on the bars", hint=True)
    w.label(x + 16, y + 52, "Bar 1", dim=True); w.label(x + 160, y + 52, "follows the active set (Shift+1..0, the arrows)")
    w.label(x + 16, y + 92, "Bar 2", dim=True); w.btn(x + 160, y + 78, 28, "<"); w.label(x + 200, y + 92, "Set 2", bold=True); w.btn(x + 252, y + 78, 28, ">")
    w.label(x + 296, y + 92, "always shows this set", dim=True, size=12)
    y += 128 + 16
    w.card(x, y, cw, 196, "Behaviour")
    w.toggle(x + 16, y + 42, False, "Lock the slots (no dragging out by accident)", hint=True)
    w.toggle(x + 16, y + 72, True, "Click sound when a slot fires")
    w.toggle(x + 16, y + 102, True, "Show key labels on the slots")
    w.toggle(x + 16, y + 132, True, "Show cooldown seconds")
    w.toggle(x + 16, y + 162, True, "Weapon slots: in your hands and drawn in one press", hint=True)
    w.tooltip(x + 360, y + 62, [("Weapon slots: in your hands and drawn", TEXT), ("On: one press equips the weapon and draws it -", DIM),
                                 ("e.g. press your bow slot while holding a sword:", DIM), ("the bow comes out ready to shoot.", DIM),
                                 ("Off: the game's way (equip, then press R).", DIM)], 320)
    bar = M.bar(40, ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"], {"gear": True})
    return w.save("settings_1_bar.png", bar)


def page_keys():
    w = Win("Action Bar Settings", "Keys")
    x, cw = w.x0, w.cw
    y = 64
    w.card(x, y, cw, 150, "Set 1", hint=True)
    mini_bar(w, x + 16, y + 44, 48, OWN, ICONS, selected=2, key_sel=True)
    w.label(x + 16, y + 132, "Click a slot, then press the key or mouse button you want (Shift / Ctrl / Alt work too).", dim=True, size=12)
    y += 150 + 16
    w.card(x, y, cw, 128, "Slot 3: Electric Jolt")
    w.label(x + 16, y + 48, "Keys that fire it", dim=True)
    w.label(x + 150, y + 48, "S+E", bold=True); w.label(x + 196, y + 48, "its own key, from any set", dim=True, size=12)
    w.label(x + 150, y + 70, "3", bold=True); w.label(x + 196, y + 70, "slot 3 of the active set", dim=True, size=12)
    w.btn(x + 16, y + 90, 120, "Set key...", primary=True); w.btn(x + 144, y + 90, 100, "Clear key"); w.q(x + 252, y + 96)
    tip_y = y + 8
    y += 128 + 16
    w.card(x, y, cw, 150, "How keys work")
    lines = ["1 .. 0 fire the slots of the active set.  Shift+1 .. 0 switch sets.",
             "A slot can also have its own key: it fires that slot from any set.",
             "Taking a key that does something else moves it here and tells you which action lost it.",
             "Never taken: GUI mode, chat, attack (left mouse), movement - change those in Options.",
             "Shortcut on the bar: the key button, then point at a slot and press a key (Esc ends)."]
    for i, t in enumerate(lines):
        w.label(x + 16, y + 48 + i * 20, t, dim=i > 1, size=12)
    w.tooltip(x + 340, tip_y, [("A slot's own key", TEXT), ("fires that slot even when another set is active -", DIM),
                               ("e.g. Q always drinks your healing potion,", DIM), ("whatever set the bar shows.", DIM)], 320)
    return w.save("settings_2_keys.png")


def page_slots():
    w = Win("Action Bar Settings", "Slots")
    x, cw = w.x0, w.cw
    y = 64
    w.btn(x, y, 28, "<"); w.label(x + 40, y + 14, "Set 1", bold=True); w.btn(x + 92, y, 28, ">")
    w.label(x + 136, y + 14, "Click a slot to change what it does. Shift+click on the bar opens this page.", dim=True, size=12)
    y += 40
    mini_bar(w, x, y, 52, OWN, ICONS, selected=1, pips={1: ("2/3", False), 7: ("1/3", True)}, counts={6: "57", 7: "12"})
    y += 52 + 28
    lw = 300
    # left: entries
    w.card(x, y, lw, 312, "Entries  3 / 10", hint=True)
    names = ["Fireball", "Ice Bolt", "Lightning Bolt"]
    for i, n in enumerate(names):
        ry = y + 40 + i * 34
        cur = i == 1
        w.d.rounded_rectangle((x + 10, ry, x + lw - 10, ry + 30), radius=6, fill=(31, 58, 102, 255) if cur else (36, 40, 47, 255), outline=ACCENT if cur else BORDER)
        w.label(x + 20, ry + 15, n, bold=cur, size=13)
        for j, g in enumerate(["^", "v", "x"]):
            w.btn(x + lw - 10 - (3 - j) * 30, ry + 3, 26, g, danger=g == "x", h=24, size=12)
    w.label(x + 16, y + 40 + 3 * 34 + 14, "Click an entry to use it next.", dim=True, size=12)
    w.d.rounded_rectangle((x + 10, y + 176, x + lw - 10, y + 300), radius=6, outline=IN_BORDER)
    w.label(x + 24, y + 196, "Add more:", bold=True, size=12)
    for i, t in enumerate(["Hold Ctrl and drag a skill, spell or item", "onto this slot on your bar.", "Up to 10 per slot."]):
        w.label(x + 24, y + 218 + i * 18, t, dim=True, size=12)
    # right: settings
    rx, rw = x + lw + 12, cw - lw - 12
    w.card(rx, y, rw, 92, "When pressed", hint=True)
    w.segmented(rx + 16, y + 38, ["Normal", "Cycle", "Priority"], 1, 108)
    w.label(rx + 16, y + 80, "Uses the next entry each time.", dim=True, size=12)
    yy = y + 92 + 10
    w.card(rx, yy, rw, 132, "Cast", hint=True)
    w.segmented(rx + 16, yy + 38, ["Normal", "Quick", "Auto", "Release"], 0, 80)
    w.label(rx + 16, yy + 80, "Equip first:", dim=True, size=12); w.q(rx + 96, yy + 72); w.label(rx + 122, yy + 80, "nothing", size=12)
    w.btn(rx + 16, yy + 94, 110, "Weapon in hand", h=26, size=12); w.btn(rx + 132, yy + 94, 70, "Clear", h=26, size=12)
    yy += 132 + 10
    w.card(rx, yy, rw, 78, "After it is used", hint=True)
    w.label(rx + 16, yy + 52, "Switch the bar to", dim=True, size=12)
    w.btn(rx + 140, yy + 38, 28, "<"); w.label(rx + 180, yy + 52, "stay", bold=True); w.btn(rx + 232, yy + 38, 28, ">")
    w.btn(x + cw - 150, H - 48, 150, "Reset this slot")
    w.tooltip(rx + 10, yy + 82, [("After it is used", TEXT), ("Switch the whole bar to another set once this", DIM),
                                 ("slot has fired - e.g. a 'Bow' slot that then shows", DIM), ("your archery set. 'stay' keeps the set you are on.", DIM)], 340)
    return w.save("settings_3_slots.png")


SCHOOLS = [("Air Magic", "spells", "airmagic_", 30), ("Fire Magic", "spells", "firemagic_", 9), ("Combat", "", "combat_", 7)]


def page_abilities():
    w = Win("Action Bar Settings", "Spells & skills")
    x, cw = w.x0, w.cw
    y = 64
    w.card(x, y, cw, 118, "")
    w.btn(x + 16, y + 12, 28, "<"); w.label(x + 56, y + 26, "Set 1", bold=True); w.btn(x + 108, y + 12, 28, ">")
    w.label(x + 152, y + 26, "Drop on a slot here or on your bar.  Ctrl+drop adds another entry.  Drag a slot out to clear it.", dim=True, size=12)
    mini_bar(w, x + 16, y + 50, 44, OWN, ICONS, selected=5)
    y += 118 + 12
    # search + groups + pages
    d = w.d
    d.rounded_rectangle((x, y, x + 260, y + 30), radius=6, fill=(21, 24, 28, 255), outline=IN_BORDER)
    d.text((x + 12, y + 15), "Search spells and skills...", font=M.font(FS, 13), fill=MUTED, anchor="lm")
    w.btn(x + 268, y + 1, 70, "All", primary=True, h=28, size=12)
    w.btn(x + 342, y + 1, 70, "Spells", h=28, size=12)
    w.btn(x + 416, y + 1, 70, "Skills", h=28, size=12)
    w.btn(x + cw - 120, y + 1, 28, "<", h=28); w.label(x + cw - 84, y + 15, "1 / 6", size=12); w.btn(x + cw - 28, y + 1, 28, ">", h=28)
    y += 42
    import os as _os
    root = M.T + "gui/skills/spells/"
    def nice(f, pre):
        n = f[len(pre):].replace(".dds", "").rstrip("0123456789")
        words = {"lightningbolt": "Lightning Bolt", "balllightning": "Ball Lightning", "electricjolt": "Electric Jolt",
                 "comehither": "Come Hither", "dimensiondoor": "Dimension Door", "explodingcharge": "Exploding Charge",
                 "arrowshield": "Arrow Shield", "arrowward": "Arrow Ward", "deepbreath": "Deep Breath", "guidingwind": "Guiding Wind",
                 "lightningshield": "Lightning Shield", "lightningstorm": "Lightning Storm", "lightningstrike": "Lightning Strike",
                 "lightningward": "Lightning Ward", "stormblast": "Storm Blast", "telekineticfist": "Telekinetic Fist",
                 "createteleportrune": "Teleport Rune", "invisibilitypurge": "Invisibility Purge", "absorbmana": "Absorb Mana",
                 "absorbspellpower": "Absorb Spellpower", "arcanesphere": "Arcane Sphere", "astralform": "Astral Form",
                 "augmentmagic": "Augment Magic", "augmentspells": "Augment Spells", "chargecrystal": "Charge Crystal"}
        return words.get(n, n.title())
    groups = [("Air Magic", "airmagic_", 12), ("Arcane Magic", "arcanemagic_", 6)]
    colw = (cw - 16) // 3
    ry = y
    for school, pre, n in groups:
        d.text((x + 2, ry + 10), school, font=M.font(FB, 13), fill=(156, 195, 255, 255), anchor="lm")
        d.text((x + 2 + d.textlength(school, font=M.font(FB, 13)) + 10, ry + 10), "spells", font=M.font(FS, 11), fill=MUTED, anchor="lm")
        ry += 22
        files = sorted(f for f in _os.listdir(root) if f.startswith(pre))[:n]
        for i, f in enumerate(files):
            rx, yy = x + (i % 3) * (colw + 8), ry + (i // 3) * 40
            sel = "balllightning" in f
            d.rounded_rectangle((rx, yy, rx + colw, yy + 34), radius=6, fill=(31, 58, 102, 255) if sel else (42, 47, 55, 255), outline=ACCENT if sel else BORDER)
            ic = M.load("gui/skills/spells/" + f).resize((28, 28), Image.BILINEAR)
            w.im.alpha_composite(ic, (rx + 4, yy + 3))
            d.text((rx + 40, yy + 11), nice(f, pre), font=M.font(FB, 12), fill=TEXT, anchor="lm")
            d.text((rx + 40, yy + 26), "level %d" % (40 + (i * 7) % 60), font=M.font(FS, 11), fill=DIM, anchor="lm")
        ry += ((len(files) + 2) // 3) * 40 + 6
    w.label(x, H - 64, "Click a row to put it in the selected slot (set 1, slot 6). Only what your character knows is listed.", dim=True, size=12)
    w.tooltip(x + colw - 70, y + 104, [("Ball Lightning", TEXT), ("Air Magic spell - your level 61", DIM),
              ("Drag it onto a slot, or click to put it in slot 6.", DIM), ("Ctrl while dropping adds it as another entry.", DIM)], 310)
    return w.save("settings_4_abilities.png")


def main():
    for f in (page_bar(), page_keys(), page_slots(), page_abilities()):
        print(f)


if __name__ == "__main__":
    main()
