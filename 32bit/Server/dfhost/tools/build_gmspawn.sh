#!/bin/bash
# Whole-tree compile of Source/server_host/src (every package, recursively, INCLUDING the default-package game-class
# overrides in src/*.java: dcg, DfGmSpawn, DfGmSpawnpoint, grr ...) into a directory, against the plain jar.
#   build_gmspawn.sh <outdir>          test-compile, e.g. into a scratch dir; prints "javac exit N"
#   build_gmspawn.sh classes           install into Source/server_host/classes (only after a clean scratch build)
# notes/spawning_and_gm_spawn.md. The desynth compile-only jar is NOT needed: dcg compiles against test1048.jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
cd $DFI_DFHOST || exit 1
OUT=${1:?outdir}
mkdir -p "$OUT"
SRC=$(find src -name "*.java" | sort)
"$JDK8/bin/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 \
  -bootclasspath $G32W/jre/lib/rt.jar -cp "$G32W/Build/All/test1048.jar" -d "$OUT" $SRC 2>&1 | grep -v "^warning\|^Note\|bootstrap"
echo "javac exit ${PIPESTATUS[0]} ($(echo $SRC | wc -w) sources -> $OUT)"
