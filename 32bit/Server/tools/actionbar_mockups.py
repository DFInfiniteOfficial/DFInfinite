r"""Render mock-ups of the action bar (Source/override_ui) from the generated gui/dfui art and real game icons, so the
owner can see the intended look before starting the client. Not a screenshot of the game: the layout numbers mirror
DfUiHotbarLayout / hlw / lto, text is drawn with the same Segoe UI fonts through PIL.

  python -I 32bit/Server/tools/actionbar_mockups.py      -> Source/override_ui/actionbar_mockups/*.png
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dds_preview as D
from PIL import Image, ImageDraw, ImageFont

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
T = ROOT + "/data/dev/dfdata/texture/dds/"
OUT = CLIENT_SRC + "/override_ui/actionbar_mockups"
FB = "C:/Windows/Fonts/segoeuib.ttf"
FS = "C:/Windows/Fonts/seguisb.ttf"
ACCENT = (59, 130, 246, 255)
TEXT = (232, 236, 241, 255)
DIM = (154, 164, 177, 255)
WARN = (245, 158, 11, 255)
SCALE = 2


def load(rel, crop=None):
    w, h, px = D.decode_dds(T + rel)
    im = Image.new("RGBA", (w, h))
    im.putdata([tuple(int(round(c * 255)) for c in q) for q in px])
    return im.crop((0, 0, crop[0], crop[1])) if crop else im


def font(path, pt):
    return ImageFont.truetype(path, pt)


def shadow_text(d, xy, text, f, fill, anchor):
    d.text((xy[0] + 1, xy[1] + 1), text, font=f, fill=(0, 0, 0, 230), anchor=anchor)
    d.text(xy, text, font=f, fill=fill, anchor=anchor)


def badge(im, d, text, x, y, w, h, f, colour):
    bl = load("gui/dfui/hud/keybadge_l.dds", (4, 16)).resize((4, h))
    bm = load("gui/dfui/hud/keybadge_m.dds", (4, 16)).resize((max(1, w - 8), h))
    br = load("gui/dfui/hud/keybadge_r.dds", (4, 16)).resize((4, h))
    im.alpha_composite(bl, (x, y)); im.alpha_composite(bm, (x + 4, y)); im.alpha_composite(br, (x + w - 4, y))
    d.text((x + w / 2 + 1, y + h / 2 + 1), text, font=f, fill=(0, 0, 0, 230), anchor="mm")
    d.text((x + w / 2, y + h / 2), text, font=f, fill=colour, anchor="mm")


SKILLS = ["skills/combat_2hsword01.dds", "skills/spells/airmagic_electricjolt01.dds", "skills/spells/airmagic_balllightning01.dds",
          "skills/combat_archery_aimedshot01.dds", "skills/spells/airmagic_arrowshield.dds", None, "resources/arrows_01.dds",
          "resources/ambrosia_01.dds", "skills/spells/airmagic_dimensiondoor01.dds", None]
KEYS = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"]


def bar(slot, keys, state):
    """state: dict slot -> {'cool': frac, 'secs': '4', 'flash': a, 'count': '57', 'bind': True}"""
    gap, margin, padx = 2, 6, 6
    gw = margin + 10 * (slot + gap) - gap
    cw = max(gw + 2 * padx, 76)
    strip_h = 16
    ch = strip_h + 2 + slot + 12
    im = Image.new("RGBA", (cw, ch))
    l = load("gui/dfui/hud/menubar_l.dds", (8, 40)).resize((8, ch))
    m = load("gui/dfui/hud/menubar_m.dds", (4, 40)).resize((cw - 16, ch))
    r = load("gui/dfui/hud/menubar_r.dds", (8, 40)).resize((8, ch))
    im.alpha_composite(l); im.alpha_composite(m, (8, 0)); im.alpha_composite(r, (cw - 8, 0))
    d = ImageDraw.Draw(im)
    label, warn = state.get("label", ("Set 1", False))
    d.text((8, 8), label, font=font(FS, 10), fill=WARN if warn else (ACCENT[:3] + (255,) if label != "Set 1" else DIM), anchor="lm")
    x = cw - 4 - 16 - 44
    if state.get("gear"):                      # the simplified strip (settings window): gear, key, lock, next, prev
        icons = ["hb_gear", "hb_bindon" if state.get("bindmode") else "hb_bind", "hb_unlock", "hb_next", "hb_prev"]
        gap_after = 2
    else:
        icons = ["hb_soundon", "hb_bindon" if state.get("bindmode") else "hb_bind", "hb_size", "hb_bars", "hb_unlock", "hb_next", "hb_prev"]
        gap_after = 4
    for i, n in enumerate(icons):
        im.alpha_composite(load("gui/dfui/hud/%s_normal.dds" % n), (x, 0))
        x -= 22 if i == gap_after else 18
    # frame's own sticky / transparency glyphs at the right end
    im.alpha_composite(load("gui/dfui/button/sticky_no.dds", (11, 11)), (cw - 22, 2))
    im.alpha_composite(load("gui/dfui/button/transparency.dds", (11, 11)), (cw - 40, 2))
    gx, gy = padx, strip_h + 2
    tile = load("gui/dfui/hud/slot_%d.dds" % slot)
    marker = load("gui/dfui/hud/active_marker.dds", (4, 32)).resize((4, slot))
    im.alpha_composite(marker, (gx, gy))
    pt = 9 if slot <= 40 else 10 if slot <= 52 else 11
    bf = font(FB, pt)
    for i in range(10):
        sx = gx + margin + i * (slot + gap)
        im.alpha_composite(tile, (sx, gy))
        st = state.get(i, {})
        icon = SKILLS[i]
        if icon:
            ic = load("gui/" + icon)
            ic = ic.crop((0, 0, min(ic.width, 64), min(ic.height, 64))).resize((slot, slot), Image.BILINEAR)
            if st.get("cool"):
                ic = Image.eval(ic, lambda v: int(v * 0.7))           # cew dims the icon while it cools
            im.alpha_composite(ic, (sx, gy))
        if st.get("cool"):
            frac = st["cool"]
            k = max(0, min(23, int(-(-frac * 24 // 1)) - 1))
            sw = load("gui/dfui/hud/sweep_%02d.dds" % k).resize((slot, slot), Image.BILINEAR)
            im.alpha_composite(sw, (sx, gy))
            sp = 12 if slot <= 36 else 14 if slot <= 48 else 16
            shadow_text(d, (sx + slot / 2, gy + slot / 2), st["secs"], font(FB, sp), TEXT, "mm")
        if st.get("flash"):
            fl = load("gui/dfui/hud/flash.dds").resize((slot, slot), Image.BILINEAR)
            a = fl.split()[3].point(lambda v: int(v * st["flash"]))
            fl.putalpha(a)
            im.alpha_composite(fl, (sx, gy))
        # count (bottom right) and pip (bottom left) on dark badges, laid out like lto.layoutBadges
        cp = 10 if slot <= 36 else 11 if slot <= 48 else 12
        cf = font(FB, cp); bh = cp + 5
        def bw(t):
            return 0 if not t else int(max(bh, d.textlength(t, font=cf) + 6))
        cnt = st.get("count", ""); cw = bw(cnt)
        if cnt:
            badge(im, d, cnt, sx + slot - 1 - cw, gy + slot - 1 - bh, cw, bh, cf, (239, 68, 68, 255) if cnt == "0" else TEXT)
        pip = st.get("pip", "")
        if pip:
            pc = (34, 197, 94, 255) if st.get("prio") else (156, 195, 255, 255)
            room = slot - 2 - (cw + 2 if cw else 0)
            t = pip if bw(pip) <= room else pip.split("/")[0]
            if bw(t) <= room:
                badge(im, d, t, sx + 1, gy + slot - 1 - bh, bw(t), bh, cf, pc)
            elif slot >= 44:
                badge(im, d, pip, sx + 1, gy + 1, bw(pip), bh, cf, pc)
        if st.get("ready"):
            rd = load("gui/dfui/hud/slot_bind_%d.dds" % slot)
            rd.putalpha(rd.split()[3].point(lambda v: int(v * st["ready"])))
            im.alpha_composite(rd, (sx, gy))
        if st.get("bind"):
            im.alpha_composite(load("gui/dfui/hud/slot_bind_%d.dds" % slot), (sx, gy))
        key = keys[i]
        if key:
            tw = d.textlength(key, font=bf)
            if tw + 6 > slot - 6 and "+" in key:
                key = key.replace("+", ""); tw = d.textlength(key, font=bf)
            bw = int(max(pt + 5, tw + 6)); bh = pt + 5
            bx, by = sx + slot - 2 - bw, gy + 2
            bl = load("gui/dfui/hud/keybadge_l.dds", (4, 16)).resize((4, bh))
            bm = load("gui/dfui/hud/keybadge_m.dds", (4, 16)).resize((max(1, bw - 8), bh))
            br = load("gui/dfui/hud/keybadge_r.dds", (4, 16)).resize((4, bh))
            im.alpha_composite(bl, (bx, by)); im.alpha_composite(bm, (bx + 4, by)); im.alpha_composite(br, (bx + bw - 4, by))
            d.text((bx + bw / 2, by + bh / 2), key, font=bf, fill=TEXT, anchor="mm")
    grip = load("gui/dfui/hud/grip.dds", (12, 12))
    im.alpha_composite(grip, (cw - 12, ch - 12))
    return im


def tooltip(lines, w=330):
    f = font(FS, 11)
    h = 10 + 16 * len(lines)
    im = Image.new("RGBA", (w, h), (30, 33, 38, 245))
    d = ImageDraw.Draw(im)
    d.rectangle((0, 0, w - 1, h - 1), outline=(74, 82, 96, 255))
    for i, (t, c) in enumerate(lines):
        d.text((8, 6 + 16 * i), t, font=f, fill=c)
    return im


def scene(parts, title, note):
    pad = 14
    nf = font(FS, 10)
    w = max(max(p.width + x for p, x in parts), int(ImageDraw.Draw(Image.new("RGBA", (1, 1))).textlength(note, font=nf))) + 2 * pad
    h = 34 + sum(p.height + 10 for p, _ in parts) + 24
    bg = Image.new("RGBA", (w, h), (19, 22, 26, 255))
    d = ImageDraw.Draw(bg)
    d.text((pad, 10), title, font=font(FB, 13), fill=TEXT)
    y = 34
    for p, x in parts:
        bg.alpha_composite(p, (pad + x, y)); y += p.height + 10
    d.text((pad, h - 18), note, font=font(FS, 10), fill=DIM)
    return bg.resize((w * SCALE, h * SCALE), Image.NEAREST)


def options_window():
    """mock-up of DfUiSlotOptions (the /admin window's look: 48 px title bar, cards, blue primary buttons)"""
    W, H = 520, 620
    win = Image.new("RGBA", (W, H), (30, 33, 38, 255))
    d = ImageDraw.Draw(win)
    d.rectangle((0, 0, W - 1, 47), fill=(39, 43, 50, 255)); d.line((0, 47, W, 47), fill=(58, 65, 75, 255))
    d.rectangle((0, 0, W - 1, H - 1), outline=(74, 82, 96, 255))
    d.text((20, 24), "Slot options - set 1, slot 2", font=font(FB, 18), fill=TEXT, anchor="lm")
    d.line((W - 38, 16, W - 22, 32), fill=DIM, width=2); d.line((W - 22, 16, W - 38, 32), fill=DIM, width=2)
    y = 64
    d.text((16, y), "Ice Bolt   (entry 2 of 3)", font=font(FB, 14), fill=TEXT); y += 30

    def card(y, h, title):
        d.rounded_rectangle((16, y, W - 16, y + h), radius=8, fill=(42, 47, 55, 255), outline=(58, 65, 75, 255))
        d.text((32, y + 8), title, font=font(FB, 15), fill=TEXT)

    def btn(x, y, w, t, primary=False, danger=False):
        fill = (59, 130, 246, 255) if primary else (239, 68, 68, 255) if danger else (58, 65, 75, 255)
        d.rounded_rectangle((x, y, x + w, y + 28), radius=6, fill=fill, outline=fill if primary or danger else (75, 85, 99, 255))
        d.text((x + w / 2, y + 14), t, font=font(FB, 13), fill=TEXT, anchor="mm")
    names = ["Fireball", "Ice Bolt", "Lightning Bolt"]
    card(y, 30 + 3 * 34 + 22, "Entries  3 / 10")
    for i, n in enumerate(names):
        ry = y + 30 + i * 34
        d.text((32, ry + 14), ("> " if i == 1 else "") + n, font=font(FS if i != 1 else FB, 14), fill=ACCENT if i == 1 else TEXT, anchor="lm")
        bx = W - 32 - 4 * 64
        btn(bx, ry, 60, "Use", i == 1); btn(bx + 64, ry, 60, "Up"); btn(bx + 128, ry, 60, "Down"); btn(bx + 192, ry, 60, "Remove", danger=True)
    d.text((32, y + 30 + 3 * 34 + 2), "Ctrl+drop a skill, spell or item onto the slot to add it", font=font(FS, 12), fill=DIM)
    y += 30 + 3 * 34 + 22 + 16
    card(y, 84, "Mode")
    for i, t in enumerate(["Normal", "Cycle", "Priority"]):
        btn(32 + i * 112, y + 30, 104, t, i == 1)
    d.text((32, y + 64), "Cycle: each use moves on to the next entry.", font=font(FS, 12), fill=DIM)
    y += 84 + 16
    card(y, 138, "Cast type")
    for i, t in enumerate(["Normal", "Quick", "Auto", "Release"]):
        btn(32 + i * 112, y + 30, 104, t, i == 1)
    d.text((32, y + 64), "Quick: hold the key to aim or charge, let go to fire.", font=font(FS, 12), fill=DIM)
    d.text((32, y + 102), "Equip first:", font=font(FB, 13), fill=DIM, anchor="lm")
    d.text((132, y + 102), "Staff of the Arcane", font=font(FS, 14), fill=TEXT, anchor="lm")
    btn(W - 32 - 80 - 4 - 110, y + 88, 110, "In hand"); btn(W - 32 - 80, y + 88, 80, "Clear")
    d.text((32, y + 120), "The skill waits until that weapon is in your hands and drawn.", font=font(FS, 12), fill=DIM)
    y += 138 + 16
    card(y, 64, "After use, switch to set")
    bw = (W - 64 - 40) // 11
    for i in range(-1, 10):
        btn(32 + (i + 1) * (bw + 4), y + 30, bw, "Stay" if i < 0 else str(i + 1), i == 2)
    y += 64 + 16
    bg = Image.new("RGBA", (W + 40, y + 40), (19, 22, 26, 255))
    bg.alpha_composite(win.crop((0, 0, W, y + 8)), (20, 20))
    return bg.resize((bg.width * 2, bg.height * 2), Image.NEAREST)


def main():
    os.makedirs(OUT, exist_ok=True)
    keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "0"]
    normal = bar(32, keys, {6: {"count": "57"}, 7: {"count": "3"}, 0: {"flash": 0.8}})
    own = ["RMB", "Q", "S+E", "M4", "5", "6", "Tab", "A+F1", "9", "Caps"]
    normal2 = bar(48, own, {6: {"count": "57"}, 7: {"count": "0"}})
    scene([(normal, 0), (normal2, 0)], "Action bar - normal (32 px row keys; 48 px with per-slot binds)",
          "slot 1 just fired (accent flash), arrows / food show the backpack total (red 0 = none left); badges = the key that fires the slot").save(OUT + "/1_normal.png")
    cool = bar(48, own, {1: {"cool": 0.85, "secs": "13"}, 2: {"cool": 0.40, "secs": "5"}, 3: {"cool": 0.08, "secs": "0.7"}, 8: {"cool": 0.62, "secs": "2m"}, 6: {"count": "57"}})
    scene([(cool, 0)], "Action bar - cooldowns (radial sweep, seconds left)",
          "24-frame sweep clears clockwise from 12 o'clock; icon dimmed while cooling; seconds: 13, 5, 0.7, 2m").save(OUT + "/2_cooldown.png")
    bind = bar(48, own, {"bindmode": True, "label": ("Bind: point at a slot, press a key (Esc ends)", False), 2: {"bind": True}})
    tip = tooltip([("Electric Jolt", TEXT), ("Keys: S+E (this slot), 3 (row key, this set is active)", DIM)])
    moved = bar(48, ["RMB", "Q", "R", "M4", "5", "6", "Tab", "A+F1", "9", "Caps"], {"bindmode": True, "label": ("R -> Set 1, slot 3 (taken from Toggle Run)", False), 2: {"bind": True, "flash": 0.0}})
    refused = bar(48, own, {"bindmode": True, "label": ("RMB is Gui Mode Toggle - change it in Options first", True), 0: {"bind": True}})
    scene([(bind, 0), (tip, 160), (moved, 0), (refused, 0)], "Action bar - bind mode (key button lit, hovered slot outlined)",
          "press any key / mouse button (with Shift/Ctrl/Alt) over a slot; Backspace/Delete clears; Esc ends; GUI-mode, chat, trigger and movement keys are never taken").save(OUT + "/3_bind_mode.png")
    multi = bar(48, own, {1: {"pip": "2/3"}, 2: {"pip": "1/5"}, 7: {"pip": "1/3", "prio": True, "count": "12"}, 6: {"count": "57"}})
    tip1 = tooltip([("Ice Bolt", TEXT), ("Cycle: Fireball > Ice Bolt > Lightning Bolt (next: Ice Bolt)", (156, 195, 255, 255)),
                    ("Keys: Q (this slot), 2 (row key, this set is active)", DIM),
                    ("Ctrl+drop adds more to this slot; Alt+click: normal / cycle / priority; Shift+click: slot options", DIM)], 520)
    tip2 = tooltip([("Greater Healing Potion", TEXT), ("Priority: Greater Healing Potion, Healing Potion, Minor Healing Potion (uses: Greater Healing Potion)", (34, 197, 94, 255)),
                    ("Keys: A+F1 (this slot), 8 (row key, this set is active)", DIM)], 640)
    added = bar(48, own, {"label": ("Added to set 1, slot 3: 5 entries (cycle)", False), 1: {"pip": "2/3"}, 2: {"pip": "1/5", "flash": 0.6}, 7: {"pip": "1/3", "prio": True, "count": "12"}})
    scene([(multi, 0), (tip1, 60), (tip2, 200), (added, 0)], "Action bar - multi-item slots (step 4)",
          "pip bottom-left: blue = cycle (each use moves on), green = priority (first one you still have); Ctrl+drop adds, Alt+click switches mode").save(OUT + "/4_multi_item.png")
    small32 = bar(32, keys, {1: {"pip": "2/3"}, 6: {"count": "157"}, 7: {"pip": "10/10", "prio": True, "count": "12"}})
    scene([(small32, 0)], "Action bar - 32 px: pip and count badges never touch",
          "32 px: '2/3' fits; the potion's '10/10' cannot sit beside '12', so the count wins and the pip moves to the tooltip").save(OUT + "/4b_badges_32px.png")
    ready = bar(48, own, {1: {"pip": "2/3", "ready": 0.95}, 6: {"count": "57"}, 7: {"pip": "1/3", "prio": True, "count": "12"}})
    scene([(ready, 0)], "Action bar - readied spell (cast type Normal: aim with the crosshair, click)",
          "the slot whose spell is readied pulses (accent outline); Quick / Auto / Release fire it for you").save(OUT + "/6_readied.png")
    options_window().save(OUT + "/5_slot_options.png")
    for n in sorted(os.listdir(OUT)):
        print(OUT + "/" + n)


if __name__ == "__main__":
    main()
