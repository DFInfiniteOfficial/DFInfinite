#!/bin/bash
# [revive fix 2026-10-23, notes/revive_fix.md] Two simulated clients on the deathtest stack (port 21800): a target that is
# knocked down and answers the revive dialog, and a reviver that uses s_Revive on it, then both log out (11023 -> 11024).
#   revive_pair.sh <tag> <client classes dir> [target props] [-- reviver props]
#   e.g. revive_pair.sh after /path/scratch/tree -Ddeath.dialog=accept
# Logs: data/revive_<tag>_target.log, data/revive_<tag>_reviver.log. Never the live stack.
TAG=$1; CLS=$2; shift 2
TP=(); RP=()
while [ $# -gt 0 ] && [ "$1" != "--" ]; do TP+=("$1"); shift; done
[ "$1" = "--" ] && shift
while [ $# -gt 0 ]; do RP+=("$1"); shift; done
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
JAVA="$(dfi_jdk8)/bin/java.exe"; [ -f "$JAVA" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
G=$(dfi_win "$DFI_GAME32"); SH=$(dfi_win "$DFI_DFHOST"); TL=$(dfi_win "$DFI_SERVER_TOOLS32")   # game install root, server host, this folder (Windows form for java)
CP="$CLS;$TL/quest_check/xstream_jvm_shadow/classes;$G/Build/All/test1048.jar"
P="${REVIVE_POS:-3600,229,-2690}"
IFS=, read -r X Y Z <<< "$P"
X2=$(python -c "print($X+1.0)")
TA=${REVIVE_TARGET:-rvt_$TAG}; RA=${REVIVE_REVIVER:-rvr_$TAG}
cd "$DFI_GAME32" || exit 1
"$JAVA" -Ddfhost.deathtest=1 "${TP[@]}" -cp "$CP" dfhost.frontend.DeathMountTest --port 21800 --account "$TA" \
  --steps "${TARGET_STEPS:-cfg:20:true,cfg:11:true,gm,tp:$X,$Y,$Z,wait:12,act:1,waitlife:Alive/70,me,wait:3,logout:30,relog:45,me,quit}" \
  > data/revive_${TAG}_target.log 2>&1 &
T=$!
sleep 3
"$JAVA" -Ddfhost.deathtest=1 "${RP[@]}" -cp "$CP" dfhost.frontend.DeathMountTest --port 21800 --account "$RA" \
  --steps "${REVIVER_STEPS:-gm,tp:$X2,$Y,$Z,revive:45,me,logout:30,relog:45,me,revive:5,quit}" \
  > data/revive_${TAG}_reviver.log 2>&1 &
R=$!
wait $T; echo "target exit $?"
wait $R; echo "reviver exit $?"
