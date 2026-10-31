r"""Stage the generated world music into the game folder (does NOT publish anything).

1. One-time backup of every original ambience .ogg to data\dev\dfdata\audio\ambience_original_backup\ (never overwritten).
2. Quality check of each Source\music_replacements\<name>.ogg (decodes, 44.1 kHz stereo, not silent, sane length).
3. Copy the .ogg files over data\dev\dfdata\audio\ambience\<same name>.ogg.
Restore: python -I stage_world_music.py --restore   (copies the backup back over the ambience folder).
"""
import os
import shutil
import sys

import numpy as np
import soundfile as sf

HERE = os.path.dirname(os.path.abspath(__file__))
import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32)   # game install root
SRC = str(dfi.CLIENT32_SRC / "music_replacements")
AMB = os.path.join(ROOT, "data", "dev", "dfdata", "audio", "ambience")
BAK = os.path.join(ROOT, "data", "dev", "dfdata", "audio", "ambience_original_backup")


def check(path):
    i = sf.info(path)
    x, _ = sf.read(path, always_2d=True, dtype="float32")
    rms = 20 * np.log10(float(np.sqrt(np.mean(x ** 2))) + 1e-12)
    # the loudest 1 s window and quietest 1 s window: catches tracks that are mostly silence
    w = i.samplerate
    wins = [float(np.sqrt(np.mean(x[k:k + w] ** 2))) for k in range(0, len(x) - w, w)]
    quiet = 20 * np.log10(min(wins) + 1e-12)
    problems = []
    if i.samplerate != 44100 or i.channels != 2:
        problems.append("format %d/%d" % (i.samplerate, i.channels))
    if not (120 <= i.duration <= 160):
        problems.append("duration %.1f" % i.duration)
    if rms < -30 or rms > -12:
        problems.append("rms %.1f" % rms)
    if quiet < -60:
        problems.append("silent stretch %.1f dB" % quiet)
    return i.duration, rms, quiet, problems


def main():
    if "--restore" in sys.argv:
        for f in os.listdir(BAK):
            shutil.copy2(os.path.join(BAK, f), os.path.join(AMB, f))
        print("restored", len(os.listdir(BAK)), "files")
        return
    os.makedirs(BAK, exist_ok=True)
    nb = 0
    for f in os.listdir(AMB):
        if f.lower().endswith(".ogg") and not os.path.exists(os.path.join(BAK, f)):
            shutil.copy2(os.path.join(AMB, f), os.path.join(BAK, f))
            nb += 1
    print("backed up %d originals (already present: skipped)" % nb)
    bad = 0
    names = sorted(f for f in os.listdir(SRC) if f.endswith(".ogg"))
    for f in names:
        d, rms, quiet, pr = check(os.path.join(SRC, f))
        print("%-36s %6.1f s  rms %6.1f  quietest %6.1f  %s" % (f, d, rms, quiet, "; ".join(pr) or "ok"))
        bad += bool(pr)
    if bad:
        raise SystemExit("%d tracks failed the check; nothing copied" % bad)
    for f in names:
        if not os.path.exists(os.path.join(BAK, f)):
            raise SystemExit("no backup for " + f)
        shutil.copy2(os.path.join(SRC, f), os.path.join(AMB, f))
    print("staged %d tracks" % len(names))


if __name__ == "__main__":
    main()
