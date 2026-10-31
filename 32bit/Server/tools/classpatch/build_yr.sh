#!/bin/bash
# [tester token 2026-10-24] Builds the patched SERVER yr.class (see PatchYrTesterToken.java) into $1.
OUT=${1:?outdir}
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
T=$DFI_SERVER_TOOLS32/classpatch/out_yr
rm -rf "$T"; mkdir -p "$T"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(dfi_win "$T")" "$TL/classpatch/PatchYrTesterToken.java" || exit 1
"$JDK/java.exe" -cp "$(dfi_win "$T")" PatchYrTesterToken "$G/Build/All/test1048.jar" "$OUT" || exit 1
