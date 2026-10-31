#!/bin/bash
# Headless checks + window dump of the New UI game-mode windows (Source/notes/game_mode_protocol.md, client section): compile
# ModeSim + PlayerPatchCheck (JDK 8, Java 6 target) against the built Source/override_ui + the jar, run them on the bundled
# JRE 1.6; writes Source/tools/mode_sim/mode_sim.json for mode_render.py (-> Source/override_ui/arena_mockups/).
#   bash 32bit/Server/tools/mode_sim.sh [captured_lines.txt]   (chat lines captured from a server: its [mode] lines are replayed too)
# PlayerPatchCheck: the player patch's class set (Source/override_ui minus OVERRIDE_UI_DROP, made by mode_player_set.py) on
# the game's Java 6 with -Xverify:all - amh + DfUiChatRoute load without any admin class, /admin is not plugged in, our /
# commands still become hidden ! lines.
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
OUT=$DFI_SERVER_TOOLS32/mode_sim
w() { cygpath -w "$1"; }
BIN=$ROOT/Build/All/Bin
LIBS=""
for j in commons-collections-3.1.jar xercesImpl.jar xmlParserAPIs.jar resin.jar javax.servlet.jar jgraph-2.0-java1.4.jar swing-layout-1.0.4.jar; do LIBS="$LIBS;$(w "$BIN/$j")"; done
mkdir -p "$OUT/classes"
CP="$(w "$DFI_CLIENT32_SRC/override_ui");$(w "$ROOT/Build/All/test1048.jar")$LIBS"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -cp "$CP" \
    -d "$(w "$OUT/classes")" "$(w "$OUT/ModeSim.java")" "$(w "$OUT/PlayerPatchCheck.java")" || { echo "javac FAILED"; exit 1; }
"$ROOT/jre/bin/java.exe" -cp "$(w "$OUT/classes");$CP" ModeSim "$(w "$OUT/mode_sim.json")" ${1:+"$(w "$1")"}
rc=$?
PS=${TEMP:-/tmp}/mode_player_set
python -I "$OUT/mode_player_set.py" "$(w "$PS")" || exit 1
"$ROOT/jre/bin/java.exe" -Xverify:all -cp "$(w "$OUT/classes");$(w "$PS");$(w "$ROOT/Build/All/test1048.jar")$LIBS" PlayerPatchCheck || rc=1
exit $rc
