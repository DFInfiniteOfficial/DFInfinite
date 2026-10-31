#!/bin/bash
# Headless check of action bar weapon pairs + Parry Hold / Toggle (Source/notes/actionbar_pairs_parry.md) against the
# installed Source/override_ui classes and the real jar (JDK 8 compile, Java 6 target, bundled JRE 1.6 run).
#   bash 32bit/Server/tools/pair_parry_check.sh [class-dir-to-test-first]
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
w() { cygpath -w "$1"; }
BIN=$ROOT/Build/All/Bin
LIBS=""
for j in commons-collections-3.1.jar xercesImpl.jar xmlParserAPIs.jar resin.jar javax.servlet.jar jgraph-2.0-java1.4.jar swing-layout-1.0.4.jar; do LIBS="$LIBS;$(w "$BIN/$j")"; done
FIRST=""
[ $# -ge 1 ] && FIRST="$(w "$1");"
OUT=${TEMP:-/tmp}/pair_parry_check
mkdir -p "$OUT"
CP="$FIRST$(w "$DFI_CLIENT32_SRC/override_ui");$(w "$ROOT/Build/All/test1048.jar")$LIBS"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -cp "$CP" -d "$(w "$OUT")" "$(w "$DFI_SERVER_TOOLS32/ui_sim/PairParryCheck.java")" || { echo "javac FAILED"; exit 1; }
cd "$ROOT" && "$ROOT/jre/bin/java.exe" -cp "$CP;$(w "$OUT")" PairParryCheck
