r"""Copy the PLAYER patch's New UI class set into a folder (for PlayerPatchCheck, Source/tools/mode_sim.sh).

  python -I mode_player_set.py <out dir>

Uses build_player_package's own OVERRIDE_UI_DROP rule (override_skip("ui")) and its check_ui_override_clean on the result, so
the folder is exactly what the official patch would carry from Source/override_ui. Exit 1 if the clean check fails.
"""
import os
import shutil
import sys

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
sys.path.insert(0, str(dfi.SERVER_TOOLS32))
import build_player_package as bpp  # noqa: E402


def main():
    out = sys.argv[1]
    src = str(dfi.CLIENT32_SRC / "override_ui")
    skip = bpp.override_skip("ui")
    if os.path.isdir(out):
        shutil.rmtree(out)
    files = []
    for d, _, fs in os.walk(src):
        for f in fs:
            rel = os.path.relpath(os.path.join(d, f), src).replace(os.sep, "/")
            if skip(rel) or not rel.endswith(".class"):
                continue
            dst = os.path.join(out, rel)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy2(os.path.join(d, f), dst)
            files.append(dst)
    bad = bpp.check_ui_override_clean(files)
    names = set(os.path.basename(f) for f in files)
    print("player set: %d classes -> %s; amh shipped: %s; dkh shipped: %s; check_ui_override_clean: %s"
          % (len(files), out, "amh.class" in names, "dkh.class" in names, "OK" if not bad else "FAILED %s" % bad))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
