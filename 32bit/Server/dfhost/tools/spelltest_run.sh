#!/bin/bash
# One full spell-test run: kill the old spelltest JVMs, start infra + AI with $SPELLTEST_CLASSES, wait until ready,
# run the SpellTest client with the given arguments, kill the stack.
#   SPELLTEST_CLASSES=<dir> spelltest_run.sh <tag> <client args...>
#   SPELLTEST_CLIENT=fxclient runs dfhost.frontend.SpellFxTest instead of SpellTest (notes/spell_effects.md)
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
T=$DFI_DFHOST/tools
D=$DFI_GAME32/data
tag=$1; shift
export SPELLTEST_TAG=$tag
bash $T/spelltest_stack.sh kill
sleep 2
bash $T/spelltest_stack.sh infra $SPELLTEST_GL_OPTS
for i in $(seq 1 80); do grep -q "Load Completed: true" $D/dfhost_gld_spelltest_$tag.log 2>/dev/null && break; sleep 3; done
grep -q "Load Completed: true" $D/dfhost_gld_spelltest_$tag.log || { echo "gld never completed loading"; bash $T/spelltest_stack.sh kill; exit 1; }
bash $T/spelltest_stack.sh ai
for i in $(seq 1 80); do grep -q "alive: ticks=1500" $D/dfhost_ai400_spelltest_$tag.log 2>/dev/null && break; sleep 3; done
sleep 10
bash $T/spelltest_stack.sh ${SPELLTEST_CLIENT:-client} "$@" > $D/spelltest_client_$tag.log 2>&1
sleep 3
bash $T/spelltest_stack.sh kill
sleep 2
