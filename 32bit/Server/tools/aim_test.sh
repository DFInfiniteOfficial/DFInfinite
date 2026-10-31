#!/bin/bash
# Third-person aim tests (Source/notes/third_person_aim.md): compile Source/tools/aim_test/AimTest.java (JDK 8, Java 6
# target) and run it on the bundled JRE 1.6 against the INSTALLED Source/override_ui classes and the real jar.
#   bash 32bit/Server/tools/build_ui.sh && bash 32bit/Server/tools/aim_test.sh
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
w() { cygpath -w "$1"; }
CP="$(w "$DFI_CLIENT32_SRC/override_ui");$(w "$ROOT/Build/All/test1048.jar");$(w "$DFI_SERVER_TOOLS32/aim_test")"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -bootclasspath "$(w "$ROOT/jre/lib/rt.jar")" -cp "$CP" -d "$(w "$DFI_SERVER_TOOLS32/aim_test")" "$(w "$DFI_SERVER_TOOLS32/aim_test/AimTest.java")" || { echo "javac FAILED"; exit 1; }
cd "$ROOT" && "$ROOT/jre/bin/java.exe" -cp "$CP" AimTest
