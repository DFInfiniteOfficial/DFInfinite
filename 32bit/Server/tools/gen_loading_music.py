r"""Generate the Darkfall Infinite loading music with the ElevenLabs Music API, then make game-ready OGG loops.

Key   : environment variable ELEVENLABS_API_KEY, or the one-line file named by ELEVENLABS_KEY_FILE
        (default <home>\.elevenlabs_key). The key is never printed or written anywhere else.
Out   : Source\override_ui\loading_music\loading_NN_<name>.mp3   (raw API result, kept as the source)
        Source\override_ui\loading_music\loading_NN_<name>.ogg   (trimmed, loudness-matched, crossfaded loop)
Prompts: docs\loading_music_prompts.md (full-sentence versions; ElevenLabs reads sentences better than Suno tags).

Usage : python -I gen_loading_music.py [--only 1,3] [--seconds 120] [--convert-only] [--dry-run]
Existing MP3s are not regenerated (delete one to redo it), so a failed run can simply be repeated.
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request

API = "https://api.elevenlabs.io/v1"
HERE = os.path.dirname(os.path.abspath(__file__))
import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = str(dfi.GAME32)   # game install root
CLIENT_SRC = str(dfi.CLIENT32_SRC)   # override_ui, music_replacements (old Source)
OUT = os.path.join(CLIENT_SRC, "override_ui", "loading_music")

STYLE = ("Dark epic fantasy MMO soundtrack, orchestral and cinematic, grim medieval atmosphere, instrumental only, "
         "no vocals with lyrics, slow build, no sudden ending, steady level suitable for looping under a loading screen.")

TRACKS = [
    ("main_theme", "Main theme, 'Agon Never Falls'. Slow, brooding main theme. Low cellos and contrabass drone, a lone "
     "French horn carrying a proud, melancholic melody, distant war drums entering halfway, a wordless low male choir "
     "swelling once and fading back. Minor key, 70 BPM."),
    ("night_watch", "Night watch. Ambient and tense. Soft low strings, a cold solo violin, sparse harp plucks, wind and "
     "distant wolf howls, a deep frame drum heartbeat. Minor key, 60 BPM, very sparse."),
    ("clan_war", "Clan war. Driving and heavy. Pounding taiko and war drums, staccato low strings, brass stabs, a wordless "
     "chanting choir, rising tension that never resolves. Quotes the main theme's horn melody. 100 BPM, minor key."),
    ("open_sea", "Open sea. Rolling and stormy. Low string ostinato like waves, a hurdy-gurdy and bodhran folk colour, a "
     "brass call over it, creaking ship and wind texture underneath. 6/8 time, 80 BPM."),
    ("frozen_north", "Frozen north. Nordic and cold. Throat-singing drone, tagelharpa and nyckelharpa, deep frame drums, "
     "icy bowed metal textures, a slow solemn melody on low flute. 65 BPM."),
    ("into_the_depths", "Into the depths. Dark dungeon ambience. Sub-bass drones, scraping metal, a distant tolling bell, "
     "dissonant low choir clusters, slow tribal percussion far away. No clear melody. 55 BPM."),
    ("dawn_after_battle", "Dawn after battle. Bittersweet and hopeful. Solo cello and soft piano, warm string pad, a quiet "
     "flute answering, the main theme's melody played gently at the end. Major-leaning, 72 BPM."),
]


def load_key():
    key = os.environ.get("ELEVENLABS_API_KEY", "").strip()
    path = os.environ.get("ELEVENLABS_KEY_FILE") or os.path.join(os.path.expanduser("~"), ".elevenlabs_key")
    if not key and os.path.isfile(path):
        with open(path, "r", encoding="utf-8") as f:
            key = f.read().strip()
    if not key:
        sys.exit("No key: set ELEVENLABS_API_KEY or put the key alone in %s" % path)
    return key


def http(method, url, key, body=None, timeout=600):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("xi-api-key", key)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as ex:
        detail = ex.read()[:600].decode("utf-8", "replace")
        raise SystemExit("HTTP %s from %s: %s" % (ex.code, url.split("?")[0], detail))


def credits(key):
    try:
        s = json.loads(http("GET", API + "/user/subscription", key, timeout=30))
        return "%s/%s credits used (tier %s)" % (s.get("character_count"), s.get("character_limit"), s.get("tier"))
    except SystemExit as ex:
        return "subscription unknown (%s)" % ex


def generate(key, n, name, desc, seconds, dry):
    mp3 = os.path.join(OUT, "loading_%02d_%s.mp3" % (n, name))
    if os.path.isfile(mp3) and os.path.getsize(mp3) > 10000:
        print("keep  %s (exists)" % os.path.basename(mp3))
        return mp3
    body = {"prompt": STYLE + " " + desc, "music_length_ms": int(seconds * 1000), "model_id": "music_v1",
            "force_instrumental": True}
    if dry:
        print("would generate %s: %d s" % (os.path.basename(mp3), seconds))
        return None
    t = time.time()
    audio = http("POST", API + "/music?output_format=mp3_44100_192", key, body)
    if len(audio) < 10000:
        raise SystemExit("suspiciously small answer for %s (%d bytes)" % (name, len(audio)))
    with open(mp3, "wb") as f:
        f.write(audio)
    print("made  %s  %.0f KB in %.0f s" % (os.path.basename(mp3), len(audio) / 1024, time.time() - t))
    return mp3


def make_loop(mp3, fade_s=4.0, target_rms_db=-20.0):
    """Trim silence, match loudness, and crossfade the tail into the head so the OGG loops without a seam."""
    import numpy as np
    import soundfile as sf
    x, sr = sf.read(mp3, always_2d=True, dtype="float32")
    mono = np.abs(x).mean(axis=1)
    loud = np.where(mono > 10 ** (-50 / 20))[0]
    if len(loud):
        x = x[loud[0]:loud[-1] + 1]
    rms = float(np.sqrt(np.mean(x ** 2))) or 1e-9
    x = x * (10 ** (target_rms_db / 20) / rms)
    peak = float(np.abs(x).max())
    if peak > 0.95:
        x = x * (0.95 / peak)
    f = int(fade_s * sr)
    if len(x) > 4 * f:
        head, body, tail = x[:f], x[f:-f], x[-f:]
        w = np.linspace(0.0, 1.0, f, dtype="float32")[:, None]
        w_in, w_out = np.sin(w * np.pi / 2), np.cos(w * np.pi / 2)   # equal-power crossfade
        x = np.concatenate([body, tail * w_out + head * w_in])
    ogg = mp3[:-4] + ".ogg"
    # libsndfile crashes when a long Vorbis stream is written in one call; write it in blocks
    with sf.SoundFile(ogg, "w", samplerate=sr, channels=x.shape[1], format="OGG", subtype="VORBIS") as out:
        for i in range(0, len(x), 32768):
            out.write(np.ascontiguousarray(x[i:i + 32768]))
    print("loop  %s  %.1f s" % (os.path.basename(ogg), len(x) / sr))
    return ogg


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="comma-separated track numbers, e.g. 1,3")
    ap.add_argument("--seconds", type=float, default=120.0)
    ap.add_argument("--convert-only", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    os.makedirs(OUT, exist_ok=True)
    pick = {int(v) for v in a.only.split(",") if v.strip()} or set(range(1, len(TRACKS) + 1))
    key = None if a.convert_only else load_key()
    if key:
        print("before:", credits(key))
    for n, (name, desc) in enumerate(TRACKS, 1):
        if n not in pick:
            continue
        mp3 = os.path.join(OUT, "loading_%02d_%s.mp3" % (n, name))
        if not a.convert_only:
            mp3 = generate(key, n, name, desc, a.seconds, a.dry_run)
        if mp3 and os.path.isfile(mp3) and not a.dry_run:
            make_loop(mp3)
    if key:
        print("after: ", credits(key))


if __name__ == "__main__":
    main()
