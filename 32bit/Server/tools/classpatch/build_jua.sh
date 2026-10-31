#!/bin/bash
# [auto ammo 2026-10-23] Builds the patched jua.class (see PatchJuaAutoAmmo.java) into $1 (default: the autoammo scratch classes).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
OUT=${1:-$DFI_DFHOST/autoammo_scratch/classes}
T=$DFI_SERVER_TOOLS32/classpatch/out_jua
rm -rf "$T"; mkdir -p "$T"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(dfi_win "$T")" "$TL/classpatch/PatchJuaAutoAmmo.java" || exit 1
"$JDK/java.exe" -cp "$(dfi_win "$T")" PatchJuaAutoAmmo "$G/Build/All/test1048.jar" "$OUT" || exit 1
