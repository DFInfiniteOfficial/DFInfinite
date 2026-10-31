#!/bin/bash
# [audit 3 W1-G 2026-10-27] Applies PatchJuaZeroSale (no gold item for a zero-value sale) to <jua.class in>, writes <jua.class out>.
#   build_jua_zerosale.sh <in> <out>        main: in = Source/server_host/classes/jua.class (auto-ammo patched); arena: PatchArena's jua
IN=${1:?in}; OUT=${2:?out}
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
T=$DFI_SERVER_TOOLS32/classpatch/out_jua_zerosale
rm -rf "$T"; mkdir -p "$T"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(dfi_win "$T")" "$TL/classpatch/PatchJuaZeroSale.java" || exit 1
"$JDK/java.exe" -cp "$(dfi_win "$T")" PatchJuaZeroSale "$IN" "$OUT"
