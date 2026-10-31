#!/bin/bash
# Settings persistence tests (Source/notes/settings_persistence.md): compile Source/tools/prefs_test/PrefsTest.java (JDK 8,
# Java 6 target) and run it on the bundled JRE 1.6 against the override classes and the real jar.
#   bash 32bit/Server/tools/build_ui.sh && bash 32bit/Server/tools/prefs_test.sh [classes dir, default Source/override_ui]
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
CLS=${1:-$DFI_CLIENT32_SRC/override_ui}
T=$DFI_SERVER_TOOLS32/prefs_test
w() { cygpath -w "$1"; }
CP="$(w "$CLS");$(w "$ROOT/Build/All/test1048.jar");$(w "$T")"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -cp "$CP" -d "$(w "$T")" "$(w "$T/PrefsTest.java")" || { echo "javac FAILED"; exit 1; }
cd "$ROOT" && "$ROOT/jre/bin/java.exe" -cp "$CP" PrefsTest
