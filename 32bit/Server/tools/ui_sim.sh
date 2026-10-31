#!/bin/bash
# Compile (JDK 8, Java 6 target) and run the headless UI-overhaul simulator on the bundled JRE 1.6 against the real jar.
#   bash 32bit/Server/tools/ui_sim.sh
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
w() { cygpath -w "$1"; }
BIN=$ROOT/Build/All/Bin
LIBS=""
for j in commons-collections-3.1.jar xercesImpl.jar xmlParserAPIs.jar resin.jar javax.servlet.jar jgraph-2.0-java1.4.jar swing-layout-1.0.4.jar; do LIBS="$LIBS;$(w "$BIN/$j")"; done
CP="$(w "$DFI_CLIENT32_SRC/override_ui");$(w "$ROOT/Build/All/test1048.jar")$LIBS;$(w "$DFI_SERVER_TOOLS32/ui_sim")"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -cp "$CP" -d "$(w "$DFI_SERVER_TOOLS32/ui_sim")" "$(w "$DFI_SERVER_TOOLS32/ui_sim/UiSim.java")" || { echo "javac FAILED"; exit 1; }
cd "$ROOT" && "$ROOT/jre/bin/java.exe" -cp "$CP" UiSim
