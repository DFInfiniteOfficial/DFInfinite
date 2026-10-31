#!/bin/bash
# One full combat-test run: kill the old combattest JVMs, start infra + AI with $COMBATTEST_CLASSES, wait until ready,
# run the CombatTest client with the given arguments, kill the stack, print the per-phase summary.
#   COMBATTEST_CLASSES=<dir> combattest_run.sh <tag> <client args...>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
T=$DFI_DFHOST/tools
D=$DFI_GAME32/data
tag=$1; shift
export COMBATTEST_TAG=$tag
bash $T/combattest_stack.sh kill
sleep 2
bash $T/combattest_stack.sh infra
for i in $(seq 1 80); do grep -q "Load Completed: true" $D/dfhost_gld_combattest_$tag.log 2>/dev/null && break; sleep 3; done
grep -q "Load Completed: true" $D/dfhost_gld_combattest_$tag.log || { echo "gld never completed loading"; bash $T/combattest_stack.sh kill; exit 1; }
bash $T/combattest_stack.sh ai
for i in $(seq 1 80); do grep -q "alive: ticks=1500" $D/dfhost_ai400_combattest_$tag.log 2>/dev/null && break; sleep 3; done
sleep 10
bash $T/combattest_stack.sh client "$@" > $D/combattest_client_$tag.log 2>&1
sleep 3
bash $T/combattest_stack.sh kill
sleep 2
python -I $T/combattest_summary.py $tag
