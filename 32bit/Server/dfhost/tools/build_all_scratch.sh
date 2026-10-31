#!/bin/bash
# Compile the WHOLE host tree (every src/**/*.java, incl. webgate and the default-package GM-spawn files) into <outdir>.
#   build_all_scratch.sh <outdir>
# Same flags as DEVELOPER_GUIDE 6.1. Never point it at classes\ directly: compile to scratch, install when clean.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
cd $DFI_DFHOST || exit 1
OUT=${1:?outdir}
mkdir -p "$OUT"
find src -name "*.java" > "$OUT.srclist"
"$JDK8/bin/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 \
  -bootclasspath "$G32W/jre/lib/rt.jar;$G32W/jre/lib/jsse.jar" -cp "$G32W/Build/All/test1048.jar" -d "$OUT" @"$OUT.srclist" 2>&1 \
  | grep -v "^warning: \[options\]\|^Note:\|^1 warning\|^[0-9]* warnings"
rc=${PIPESTATUS[0]}
echo "javac exit $rc ($(wc -l < "$OUT.srclist") sources -> $OUT)"
exit $rc
