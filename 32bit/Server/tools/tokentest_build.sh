#!/bin/bash
# [tester token 2026-10-24] Builds the Tester's Token overlay (patched yr + DfTesterToken + DfMaxOut + DfChatCommands + TesterTokenTest)
# into $1 (default Source/server_host/tokentest_scratch/classes), compiled against the installed classes + the jar.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
R=$DFI_DFHOST
OUT=${1:-$R/tokentest_scratch/classes}
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
rm -rf "$OUT"; mkdir -p "$OUT"
bash "$DFI_SERVER_TOOLS32/classpatch/build_yr.sh" "$OUT" || exit 1
"$JDK/javac.exe" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$G/jre/lib/rt.jar;$G/jre/lib/jsse.jar" \
  -cp "$(dfi_win "$OUT");$SH/classes;$G/Build/All/test1048.jar" -d "$(dfi_win "$OUT")" $R/src/DfTesterToken.java $R/src/DfMaxOut.java $R/src/DfChatCommands.java \
  $R/src/dfhost/frontend/TesterTokenTest.java 2>&1 | grep -v "warning: \[options\]"
exit ${PIPESTATUS[0]}
