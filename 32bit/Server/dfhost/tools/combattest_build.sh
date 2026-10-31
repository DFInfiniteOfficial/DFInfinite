#!/bin/bash
# Whole-tree compile of Source/server_host/src (every package, including the root-level game-class overrides) into a
# scratch directory, the DEVELOPER_GUIDE 6.1 flags. Used by the monster-combat work (notes/monster_combat_polish.md).
#   combattest_build.sh <outdir>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
cd $DFI_DFHOST || exit 1
OUT=${1:?usage: combattest_build.sh <outdir>}
mkdir -p "$OUT"
find src -name "*.java" > "$OUT.srclist"
"$JDK8/bin/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 \
  -bootclasspath $G32W/jre/lib/rt.jar -cp "$G32W/Build/All/test1048.jar" -d "$OUT" @"$OUT.srclist" 2>&1 \
  | grep -v "^warning: \[options\]\|^Note:\|^1 warning"
rc=${PIPESTATUS[0]}
echo "javac exit $rc ($(wc -l < "$OUT.srclist") sources -> $OUT)"
exit $rc
