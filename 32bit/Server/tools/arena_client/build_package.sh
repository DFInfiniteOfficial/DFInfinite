#!/bin/bash
# [arena 2026-10-23, Source/notes/arena_server_vps.md 6] Build the ARENA TEST CLIENT package (Git Bash on the owner's PC):
#   bash 32bit/Server/tools/arena_client/build_package.sh [work dir]  ->  <work>/dist/DarkfallArenaTest + <out>/DarkfallArenaTest-<date>.zip
#   (<out> = DFI_OUT_DIR, default local/out; the arena server's address = DFI_VPS_HOST)
# 1. arena New UI = a COPY of Source/override_ui/src (the official New UI) + DfUiArena / DfUiArenaRules + the hooks (apply_hooks.py),
#    compiled with build_ui.sh's own steps into the work dir (the main tree's Source/override_ui is never written), then the
#    client gty patch (Source/server_host/arena/src/PatchArena.java "client") and ArenaUiCheck on the game's Java 6 (-Xverify:all).
# 2. arena_ui/ = those classes, minus what the official patch leaves out (DfAdmin* except DfAdminSkin*, dfadmin/, amh, dkh), plus
#    command_levels.txt - the same rule as publish_patch / build_player_package.
# 3. DarkfallArenaTest.exe = arena_launcher.py frozen with PyInstaller (console, no Qt), + arena_server.json + README.txt; zip.
set -eu
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build)
HERE=$DFI_SERVER_TOOLS32/arena_client
VPS=$(dfi_require DFI_VPS_HOST) || exit 2
W=${1:-${TEMP:-/tmp}/arena_client_build}
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
JAR=$ROOT/Build/All/test1048.jar
DATE=$(date +%Y-%m-%d)
PIN=3B77586C7DA7F8FAA55E9368F56392E628EEBE64DBED2A9F0C8E400931B4548D
rm -rf "$W"; mkdir -p "$W/ui/out" "$W/ui/chk" "$W/patchout"
cp -r "$DFI_CLIENT32_SRC/override_ui/src" "$W/ui/src"
cp "$HERE/ui/DfUiArena.java" "$HERE/ui/DfUiArenaRules.java" "$W/ui/src/"
python -I "$HERE/ui/apply_hooks.py" "$(cygpath -m "$W/ui/src")"
sed -e "s#^_d=.*#. '$DFI_ROOT/dfi_paths.sh'#" -e "s#^OVR=.*#OVR=$W/ui/out#" -e "s#^SRC=.*#SRC=$W/ui/src#" -e "s#^STAGE=.*#STAGE=$W/ui/stage#" \
    -e "s#^EMPTY=.*#EMPTY=$W/ui/empty#" -e "s#^REPORT=.*#REPORT=$W/ui/finish.tsv#" "$DFI_SERVER_TOOLS32/build_ui.sh" > "$W/ui/build.sh"
bash "$W/ui/build.sh" > "$W/ui/build.log" 2>&1 || { tail -20 "$W/ui/build.log"; exit 1; }
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(cygpath -w "$W/patchout")" "$(cygpath -w "$DFI_DFHOST/arena/src/PatchArena.java")"
"$JDK/java.exe" -cp "$(cygpath -w "$W/patchout")" PatchArena client "$(cygpath -w "$JAR")" "$(cygpath -w "$W/ui/out")" DfUiArenaRules
UI=$W/arena_ui; mkdir -p "$UI"
for f in "$W"/ui/out/*.class; do
  b=$(basename "$f")
  case "$b" in DfAdminSkin.class|DfAdminSkinData.class) cp "$f" "$UI/";; DfAdmin*|amh.class|amh\$*|dkh.class) ;; *) cp "$f" "$UI/";; esac
done
cp "$DFI_CLIENT32_SRC/override_ui/command_levels.txt" "$UI/"
"$JDK/javac.exe" -nowarn -source 1.6 -target 1.6 -d "$(cygpath -w "$W/ui/chk")" -cp "$(cygpath -w "$UI");$(cygpath -w "$JAR")" "$(cygpath -w "$HERE/ui/ArenaUiCheck.java")"
"$ROOT/jre/bin/java.exe" -Xverify:all -cp "$(cygpath -w "$W/ui/chk");$(cygpath -w "$UI");$(cygpath -w "$JAR")" ArenaUiCheck
(cd "$W" && python -m PyInstaller --noconfirm --onedir --console --name DarkfallArenaTest --distpath "$(cygpath -w "$W/dist")" \
   --workpath "$(cygpath -w "$W/pyi")" --specpath "$(cygpath -w "$W")" --paths "$DFI_LAUNCHER32/launcher_qt" --paths "$DFI_LAUNCHER32/launcher_gui" \
   --paths "$DFI_PATCHER32" --paths "$DFI_LAUNCHER32/launcher" --paths "$DFI_SERVER_TOOLS32/player_package" --exclude-module PySide6 --exclude-module tkinter \
   "$(cygpath -w "$HERE/arena_launcher.py")" > "$W/pyi.log" 2>&1) || { tail -20 "$W/pyi.log"; exit 1; }
D=$W/dist/DarkfallArenaTest
cp -r "$UI" "$D/arena_ui"
printf '{\n  "name": "Darkfall Infinite Arena",\n  "address": "%s:22000",\n  "tls_pin": "%s"\n}\n' "$VPS" "$PIN" > "$D/arena_server.json"
sed -e "s|@DFI_VPS_HOST@|$VPS|g" -e 's/$/\r/' "$HERE/README.txt" > "$D/README.txt"
mkdir -p "$DFI_OUT"
python -I "$HERE/mkzip.py" "$(cygpath -w "$D")" "$(cygpath -w "$DFI_OUT/DarkfallArenaTest-$DATE.zip")"
