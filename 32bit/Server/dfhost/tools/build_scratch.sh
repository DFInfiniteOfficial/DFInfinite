#!/bin/bash
# Compile the host tree (the 2026-10-21 source set: dfhost core, proxy, cluster, services, frontend, net, dbgate,
# terrain, spenefett replacements - not an in-flight package such as webgate) into a directory.
#   build_scratch.sh <outdir>      e.g. build_scratch.sh /tmp/posbuild   or   build_scratch.sh classes
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
cd $DFI_DFHOST || exit 1
OUT=${1:-/tmp/posbuild}
mkdir -p "$OUT"
SRC=$(ls src/dfhost/*.java src/dfhost/proxy/*.java src/dfhost/cluster/*.java src/dfhost/services/*.java src/dfhost/frontend/*.java \
         src/dfhost/net/*.java src/dfhost/dbgate/*.java src/dfhost/terrain/*.java src/dfhost/tools/*.java 2>/dev/null; find src/spenefett -name "*.java")
"$JDK8/bin/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 \
  -bootclasspath $G32W/jre/lib/rt.jar -cp "$G32W/Build/All/test1048.jar" -d "$OUT" $SRC 2>&1 | grep -v "^warning\|^Note\|bootstrap"
echo "javac exit ${PIPESTATUS[0]} ($(echo $SRC | wc -w) sources -> $OUT)"
