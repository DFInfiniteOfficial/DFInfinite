#!/bin/bash
# run.sh <prefix> [tiles]: optionally rebuild tiles in the sandbox, then render shots.txt as <prefix>_<tag>.png into Screenshots\cliff
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
U=$(dfi_setting DFI_UNITY_EDITOR "/c/Program Files/Unity/Hub/Editor/6000.0.37f1/Editor/Unity.exe"); P=$(dfi_win "$DFI_UNITY/Project_cliff")
L="$DFI_UNITY/Logs/cliff"; D="$DFI_UNITY/Tools/cliff"
if [ -n "$2" ]; then "$U" -batchmode -quit -projectPath "$P" -executeMethod DFWorldGen.Batch -dfTiles $2 -dfWorldMode -logFile "$(cygpath -w "$L/$1_build.log")"; echo build exit $?; fi
sed "s/ \([a-z0-9_]*\) / $1_\1 /" "$D/shots.txt" > "$D/shots_$1.txt"
"$U" -batchmode -quit -projectPath "$P" -executeMethod DFWorldSpot.Run -dfShotList "$(cygpath -w "$D/shots_$1.txt")" -logFile "$(cygpath -w "$L/$1_shots.log")"; echo shots exit $?
for f in $(grep -v '^#' "$D/shots_$1.txt" | awk '{print $2}'); do cp "$DFI_UNITY_WORLD/Screenshots/$f.png" "$DFI_UNITY/Screenshots/cliff/" 2>/dev/null || echo missing $f; done
grep -E "error CS|Exception|Shader error" "$L"/$1_*.log | head
