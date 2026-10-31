"""Read-only native stream/local-step comparison; reports stay in the private server."""
import argparse
import json
import re
import statistics
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
server = dfi.SERVER64 / "server"
parser = argparse.ArgumentParser()
parser.add_argument("--tag", required=True)
parser.add_argument("--mode", choices=("legacy", "normalized"), required=True)
args = parser.parse_args()
if not re.fullmatch(r"[A-Za-z0-9_-]+", args.tag):
    parser.error("tag must be a safe filename")
log = server.parent / "reports/sfmiddleware64_client.log"
rows = []
for line in log.read_text(encoding="utf-8", errors="replace").splitlines():
    match = re.search(r"AnimationStream: sample object (\d+) tick (-?\d+) local (-?\d+)", line)
    if match:
        tick, local = int(match[2]), int(match[3])
        rows.append(dict(object=match[1], sample_step=tick, local_step=local,
                         lead_steps=tick-local, line=line))
if not rows:
    raise SystemExit("No stream samples yet; world/remote objects must load before measuring.")
leads = [row["lead_steps"] for row in rows]
report = dict(tag=args.tag, mode=args.mode, observations=len(rows), step_seconds=.04,
              lead_steps_min=min(leads), lead_steps_max=max(leads),
              lead_steps_median=statistics.median(leads),
              median_seconds=statistics.median(leads)*.04,
              zero_stamp_samples=sum(row["sample_step"] == 0 for row in rows),
              note="All captured samples included; negative lead means timestamp behind local step. Not a screen-alignment proof.",
              evidence=rows)
out = server / "reports/movement_clock" / (args.tag + ".json")
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps(report, indent=2)+"\n", encoding="utf-8")
print(json.dumps({k:v for k,v in report.items() if k != "evidence"}))
