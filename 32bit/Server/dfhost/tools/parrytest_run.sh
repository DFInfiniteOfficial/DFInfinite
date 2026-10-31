#!/bin/bash
# One parry-test run: kill the old parrytest JVMs, start infra + AI with $PARRYTEST_CLASSES, wait until ready,
# run the ParryTest client with the given arguments, kill the stack.
#   PARRYTEST_CLASSES=<dir> PARRYTEST_CLIENT_CLASSES=<dir> parrytest_run.sh <tag> <client args...>  (keeps dbgate_parrytest between runs)
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
T=$DFI_DFHOST/tools
D=$DFI_GAME32/data
tag=$1; shift
export PARRYTEST_TAG=$tag
bash $T/parrytest_stack.sh kill
sleep 2
bash $T/parrytest_stack.sh infra $PARRYTEST_GL_OPTS
for i in $(seq 1 80); do grep -q "Load Completed: true" $D/dfhost_gld_parrytest_$tag.log 2>/dev/null && break; sleep 3; done
grep -q "Load Completed: true" $D/dfhost_gld_parrytest_$tag.log || { echo "gld never completed loading"; bash $T/parrytest_stack.sh kill; exit 1; }
bash $T/parrytest_stack.sh ai
for i in $(seq 1 80); do grep -q "alive: ticks=1500" $D/dfhost_ai400_parrytest_$tag.log 2>/dev/null && break; sleep 3; done
sleep 10
bash $T/parrytest_stack.sh client "$@" > $D/parrytest_client_$tag.log 2>&1
sleep 3
bash $T/parrytest_stack.sh kill
sleep 2
