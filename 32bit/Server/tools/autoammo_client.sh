#!/bin/bash
# [auto ammo 2026-10-23] Runs AutoAmmoTest against the autoammo stack (port 22410): autoammo_client.sh <log> [-Dprop..] -- <args>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JAVA="$(dfi_jdk8)/bin/java.exe"; [ -f "$JAVA" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
LOG=$DFI_GAME32/data/$1; shift
PROPS=()
while [ $# -gt 0 ] && [ "$1" != "--" ]; do PROPS+=("$1"); shift; done
[ "$1" = "--" ] && shift
CP="$SH/autoammo_scratch/classes;$SH/classes;$TL/quest_check/xstream_jvm_shadow/classes;$G/Build/All/test1048.jar"
cd "$DFI_GAME32" || exit 1
"$JAVA" -Ddfhost.autoammotest=1 "${PROPS[@]}" -cp "$CP" dfhost.frontend.AutoAmmoTest --port 22410 "$@" > "$LOG" 2>&1
echo "exit $? -> $LOG"; grep -c "CHECK.*FAIL" "$LOG"; grep "RESULT" "$LOG"
