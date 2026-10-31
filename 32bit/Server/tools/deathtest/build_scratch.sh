#!/bin/bash
# Whole-tree compile of Source/server_host/src into a scratch dir (death/mount test; never into classes\).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
OUT=${1:-$DFI_DFHOST/death_scratch/classes}
SRC=$DFI_DFHOST/src
JAVAC="$(dfi_jdk8)/bin/javac.exe"; [ -f "$JAVAC" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32")
rm -rf "$OUT"; mkdir -p "$OUT"
find "$SRC" -name "*.java" | sed 's#^/\([a-z]\)/#\1:/#' > "$OUT/../srclist.txt"
echo "sources: $(wc -l < "$OUT/../srclist.txt")"
"$JAVAC" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$G/jre/lib/rt.jar" -cp "$G/Build/All/test1048.jar" -d "$(dfi_win "$OUT")" @"$OUT/../srclist.txt" 2>&1 | grep -v "^Note:\|warning: \[options\]" 
echo "javac exit ${PIPESTATUS[0]}"
