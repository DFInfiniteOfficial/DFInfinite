#!/bin/bash
# Headless checks of the New UI crosshair (Source/notes/crosshair.md): compile the pure crosshair classes + CrosshairSim
# (JDK 8, Java 6 target) and run them on the bundled JRE 1.6; writes Source/tools/crosshair_sim/crosshair_sim.json for
# crosshair_render.py.   bash 32bit/Server/tools/crosshair_sim.sh
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
SRC=$DFI_CLIENT32_SRC/override_ui/src
OUT=$DFI_SERVER_TOOLS32/crosshair_sim
w() { cygpath -w "$1"; }
mkdir -p "$OUT/classes"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -encoding UTF-8 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -d "$(w "$OUT/classes")" \
    "$(w "$SRC/DfCrosshairProfile.java")" "$(w "$SRC/DfCrosshairGeom.java")" "$(w "$SRC/DfCrosshairAtlas.java")" "$(w "$SRC/DfCrosshairPrefs.java")" \
    "$(w "$SRC/DfCrosshairLayout.java")" "$(w "$OUT/CrosshairSim.java")" || { echo "javac FAILED"; exit 1; }
"$ROOT/jre/bin/java.exe" -cp "$(w "$OUT/classes")" CrosshairSim "$(w "$OUT/crosshair_sim.json")"
