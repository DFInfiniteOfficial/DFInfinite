#!/bin/bash
# Runs dfhost.frontend.EconomyTest from the scratch build against the econtest stack (port 21700).
#   run_client.sh <logname> [-Dprop=..]... -- <EconomyTest args>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JAVA="$(dfi_jdk8)/bin/java.exe"; [ -f "$JAVA" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
LOG=$DFI_GAME32/data/$1; shift
PROPS=()
while [ $# -gt 0 ] && [ "$1" != "--" ]; do PROPS+=("$1"); shift; done
[ "$1" = "--" ] && shift
CP="$SH/econ_scratch/classes;$TL/quest_check/xstream_jvm_shadow/classes;$G/Build/All/test1048.jar"
cd "$DFI_GAME32" || exit 1
"$JAVA" -Ddfhost.econtest=1 "${PROPS[@]}" -cp "$CP" dfhost.frontend.EconomyTest --port 21700 "$@" > "$LOG" 2>&1
echo "exit $? -> $LOG"
