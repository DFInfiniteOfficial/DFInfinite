"""Character creation rework (2026-10-31): the green "Choose ..." button of the lobby (kqk race screen, dhx gender screen).

    python -I 64bit/Client/rebuild64/tools/lobby_go_button.py

Writes data/dev/dfdata/texture/dds/gui/dfui/lobby/button_go_normal.dds and button_go_pressed.dds (256x48, DXT5) in the
64-bit client tree with the DXT5 writer and rounded-rectangle painter of 32bit/Server/tools/admin_skin.py (the generator
of the rest of the dfui art). The Java side declares them as eig(256, 48, ...) in kqk.GO.
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
WS = os.path.abspath(os.path.join(HERE, "..", "..", "..", ".."))          # workspace root
sys.path.insert(0, os.path.join(WS, "32bit", "Server", "tools"))
import admin_skin as A  # noqa: E402

# RETIRED 2026-10-31: the premium art (premium_button_art.py --install) owns these file names in the client data now. This
# script only writes into a staging folder for comparison and never into gui/dfui/lobby.
OUT = os.path.join(WS, "64bit", "Client", "rebuild64", "tmp", "lobby_go_button_retired")
W, H = 256, 48
FILL = {"normal": A.rgb("22c55e"), "pressed": A.rgb("16a34a")}
BORDER = A.rgb("86efac")


def write(name, im):
    path = os.path.join(OUT, name)
    if os.sep + "dfui" + os.sep in path:
        raise SystemExit("lobby_go_button.py is retired: it must not write into the client's dfui art")
    A.write_dds_dxt5(path, im)
    print("wrote", path, A.read_dds_size(path))


def main():
    os.makedirs(OUT, exist_ok=True)
    for state, fill in FILL.items():
        im = A.Img(W, H)
        im.rounded_rect(0, 2, W, H - 2, 8, fill, BORDER, 1.0)
        write("button_go_%s.dds" % state, im)
    # [2026-10-31 round 2] the creator's own buttons: dark glass with a light rim (race / gender / Back / Random), pressed a
    # shade lighter, and the selection ring (accent outline drawn over the selected button)
    glass = {"normal": (0.10, 0.12, 0.15, 0.86), "pressed": (0.19, 0.23, 0.29, 0.94)}
    for state, fill in glass.items():
        im = A.Img(W, H)
        im.rounded_rect(0, 2, W, H - 2, 8, fill, (1.0, 1.0, 1.0, 0.30), 1.0)
        write("cc_button_%s.dds" % state, im)
    im = A.Img(W, H)
    im.rounded_rect(0, 1, W, H - 1, 9, (0.23, 0.51, 0.96, 0.18), A.rgb("3b82f6"), 3.0)
    write("cc_button_ring.dds", im)
    # [2026-10-31 round 3] tabs (race / gender): text on the row's backing, a faint lift when pressed; the gold selection
    # underline with a soft glow; the translucent panel behind the tab row and the description / option panels
    tab = {"normal": (1.0, 1.0, 1.0, 0.0), "pressed": (1.0, 1.0, 1.0, 0.10)}
    for state, fill in tab.items():
        im = A.Img(W, H)
        if fill[3] > 0:
            im.rounded_rect(2, 4, W - 2, H - 4, 8, fill, None)
        write("cc_tab_%s.dds" % state, im)
    gold = A.rgb("f2c14e")
    im = A.Img(256, 16)
    im.rounded_rect(8, 2, 248, 14, 6, (gold[0], gold[1], gold[2], 0.22), None)
    im.rounded_rect(24, 6, 232, 10, 2, gold, None)
    write("cc_tab_underline.dds", im)
    im = A.Img(512, 256)
    im.rounded_rect(0, 0, 512, 256, 14, (0.035, 0.045, 0.065, 0.66), (1.0, 1.0, 1.0, 0.14), 1.0)
    write("cc_panel.dds", im)


if __name__ == "__main__":
    main()
