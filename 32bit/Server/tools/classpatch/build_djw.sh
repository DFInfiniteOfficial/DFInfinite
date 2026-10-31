#!/bin/bash
# [combat fluidity 2026-10-23] Builds the patched djw.class (see PatchDjwCastTime.java) into $1 with holder $2
# (DfCombatTuning = server classes, DfUiCombatTuning = Source/override_ui).
OUT=${1:?outdir}; HOLDER=${2:?holder class}
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
T=$DFI_SERVER_TOOLS32/classpatch/out_djw
rm -rf "$T"; mkdir -p "$T"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(dfi_win "$T")" "$TL/classpatch/PatchDjwCastTime.java" || exit 1
"$JDK/java.exe" -cp "$(dfi_win "$T")" PatchDjwCastTime "$G/Build/All/test1048.jar" "$OUT" "$HOLDER" || exit 1
