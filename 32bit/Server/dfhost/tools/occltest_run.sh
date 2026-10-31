#!/bin/bash
# One full static-occlusion run (copy of combattest_run.sh): kill the old occltest JVMs, start infra + AI with $OCCLTEST_CLASSES, wait until ready,
# run the CombatTest client with the given arguments, kill the stack, print the static-world / shooter lines.
#   OCCLTEST_CLASSES=<dir> occltest_run.sh <tag> <client args...>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
T=$DFI_DFHOST/tools
D=$DFI_GAME32/data
tag=$1; shift
export OCCLTEST_TAG=$tag
bash $T/occltest_stack.sh kill
sleep 2
bash $T/occltest_stack.sh infra
for i in $(seq 1 80); do grep -q "Load Completed: true" $D/dfhost_gld_occltest_$tag.log 2>/dev/null && break; sleep 3; done
grep -q "Load Completed: true" $D/dfhost_gld_occltest_$tag.log || { echo "gld never completed loading"; bash $T/occltest_stack.sh kill; exit 1; }
bash $T/occltest_stack.sh ai
for i in $(seq 1 80); do grep -q "alive: ticks=1500" $D/dfhost_ai400_occltest_$tag.log 2>/dev/null && break; sleep 3; done
sleep 10
bash $T/occltest_stack.sh client "$@" > $D/occltest_client_$tag.log 2>&1
sleep 3
bash $T/occltest_stack.sh kill
sleep 2
grep -h "static world\|shooter: \|walk blocked\|losBlocked\|Exception" $D/dfhost_*_occltest_$tag.log | tail -40
