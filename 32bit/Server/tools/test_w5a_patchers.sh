#!/bin/bash
# audit 3 / W5-A (L2-22) test: the three bytecode patchers (gty / djw / kcf) write their class atomically (temp + rename), twice
# gives identical bytes, and build_ui.sh fails loudly - installing and deleting nothing - when a patch input is missing.
# Works in a scratch folder only (never touches Source/override_ui):   bash 32bit/Server/tools/test_w5a_patchers.sh
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
T=${TEMP:-/tmp}/w5a_patchers_test; rm -rf "$T"; mkdir -p "$T/c" "$T/out"
w() { cygpath -w "$1"; }
fail() { echo "FAIL: $*"; exit 1; }
for p in "$DFI_SERVER_TOOLS32/classpatch/PatchKcfRelease.java" "$DFI_SERVER_TOOLS32/classpatch/PatchDjwCastTime.java" "$DFI_DFHOST/arena/src/PatchArena.java"; do
    "$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$T/c")" "$(w "$p")" 2>&1 | grep -v '^Note\|warning' ; done
J="$(w "$ROOT/Build/All/test1048.jar")"; O="$(w "$T/out")"
run() {
    "$JDK/java.exe" -cp "$(w "$T/c")" PatchArena client "$J" "$O" DfUiArenaRules >/dev/null &&
    "$JDK/java.exe" -cp "$(w "$T/c")" PatchDjwCastTime "$J" "$O" DfUiCombatTuning >/dev/null &&
    "$JDK/java.exe" -cp "$(w "$T/c")" PatchKcfRelease "$J" "$O" >/dev/null
}
run || fail "patchers run 1"
md5sum "$T"/out/*.class | sed "s|$T/||" > "$T/m1"
# a stale temp-named neighbour must not matter, and an existing class is replaced (run twice over the same folder)
run || fail "patchers run 2"
md5sum "$T"/out/*.class | sed "s|$T/||" | diff - "$T/m1" >/dev/null || fail "class md5 changed between two runs"
[ "$(ls "$T/out" | wc -l)" = 3 ] || fail "leftover temp files: $(ls -a "$T/out")"
# a concurrent reader (the live client loading kcf lazily) never sees a truncated / partial file while the patcher replaces it
full=$(stat -c %s "$T/out/kcf.class"); echo 0 > "$T/bad"
( while [ ! -f "$T/stop" ]; do s=$(stat -c %s "$T/out/kcf.class" 2>/dev/null); [ -n "$s" ] && [ "$s" != "$full" ] && echo 1 > "$T/bad"; done ) &
rd=$!
for i in 1 2 3 4 5; do run || { touch "$T/stop"; fail "patchers run $((2+i))"; }; done
touch "$T/stop"; wait $rd
[ "$(cat "$T/bad")" = 0 ] || fail "a reader saw a partial kcf.class while it was being replaced"
md5sum "$T"/out/*.class | sed "s|$T/||" | diff - "$T/m1" >/dev/null || fail "class md5 changed after the repeated runs"
# build_ui.sh with a missing patch input: non-zero exit, nothing installed or deleted (--no-install keeps it away from the live tree anyway)
for v in DFUI_PATCH_ARENA DFUI_PATCH_DJW DFUI_PATCH_KCF; do
    out=$(env $v=/nonexistent/Missing.java bash "$DFI_SERVER_TOOLS32/build_ui.sh" --no-install 2>&1); rc=$?
    [ $rc -ne 0 ] || fail "$v missing: build_ui.sh exited 0"
    echo "$out" | grep -q "patch input missing" || fail "$v missing: no loud message: $out"
done
echo "PASS: atomic patchers (3 classes, stable md5, no leftovers), build_ui.sh fails loudly on a missing patch input"
rm -rf "$T"
