r"""The game's resource tree (data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml): name -> path, icon, layer.
Used by loadout_sample.py (a realistic test catalog for ModeSim) and mode_render.py (item icons by resource name)."""
import re

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
XML = (dfi.GAME32 / "data" / "dev" / "dfdata" / "xml-files/gamelogicinfo/resourcetree.xml").as_posix()
_items = None


def items():
    global _items
    if _items is None:
        t = open(XML, encoding="utf-8", errors="replace").read()
        pat = re.compile(r'<SFListItem>|</SFListItem>|<SFName>\s*<SFString Value="([^"]*)"|<SFIconFileName>\s*<SFString Value="([^"]*)"'
                         r'|<SFLayerName>\s*<SFString Value="([^"]*)"')
        stack, out = [], {}
        for m in pat.finditer(t):
            g = m.group(0)
            if g == "<SFListItem>":
                stack.append({"name": None})
            elif g == "</SFListItem>":
                it = stack.pop()
                it["path"] = [s["name"] for s in stack]
                if it["name"]:
                    out[it["name"]] = it
            elif m.group(1) is not None:
                stack[-1]["name"] = m.group(1)
            elif m.group(2) is not None:
                stack[-1]["icon"] = m.group(2).replace("//", "/")
            elif m.group(3) is not None:
                stack[-1]["layer"] = m.group(3)
        _items = out
    return _items
