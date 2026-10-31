#!/bin/bash
# [auto ammo 2026-10-23] Builds the auto-ammo overlay (patched jua + DfAutoAmmo* + AutoAmmoTest) into $1
# (default Source/server_host/autoammo_scratch/classes), compiled against the installed classes + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
R=$DFI_DFHOST
OUT=${1:-$R/autoammo_scratch/classes}
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
rm -rf "$OUT"; mkdir -p "$OUT"
bash "$DFI_SERVER_TOOLS32/classpatch/build_jua.sh" "$OUT" || exit 1
"$JDK/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$G/jre/lib/rt.jar;$G/jre/lib/jsse.jar" \
  -cp "$(dfi_win "$OUT");$SH/classes;$G/Build/All/test1048.jar" -d "$(dfi_win "$OUT")" $R/src/DfAutoAmmo.java $R/src/DfAutoAmmoHost.java $R/src/dfhost/frontend/AutoAmmoTest.java $R/src/dfhost/frontend/EconomyTest.java 2>&1 | grep -v "warning: \[options\]"
exit ${PIPESTATUS[0]}
