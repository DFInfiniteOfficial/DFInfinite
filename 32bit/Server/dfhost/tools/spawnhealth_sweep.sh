#!/bin/bash
# [spawn health 2026-10-23, notes/spawn_health.md] Pre-deploy regression: "a player in range of a spawnpoint sees its monsters, and
# they go when he leaves". Starts the private stack (spawnhealth_stack.sh, 54xxx + client 21970, never the live stack), waits for
# the AI node's first health line, runs dfhost.frontend.SpawnSweep, kills the stack. Exit 0 = every visited spawnpoint spawned a
# monster body and had none left 170 s after the players went away.
#   SPAWNHEALTH_CP=<server classes;...>  SWEEP_CP=<dir with dfhost/frontend/SpawnSweep.class>  bash spawnhealth_sweep.sh [SpawnSweep args]
#   default args: --sample 300 --clients 16 --wait 150 (add --all for every spawnpoint, ~30 min with 16 characters)
# Known, accepted non-spawners (data, original): cc30_spawns_01, j16_spawns_01, r08_spawns_01, u13_spawns_04 (no navmesh),
# cc05_spawns_03 / f06_spawns_05 (0 monsters configured), z04_spawns_01 (r_lorathain does not parse), a07_dungeon1_spawns_01 (named twice).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
here=$(cd "$(dirname "$0")" && pwd)
D=$DFI_GAME32/data
bash "$here/spawnhealth_stack.sh" kill >/dev/null
bash "$here/spawnhealth_stack.sh" infra 0 && bash "$here/spawnhealth_stack.sh" ai 0 -Ddfhost.spawnHealth.fileSec=3
for i in $(seq 1 120); do [ "$(grep -c 'spawnhealth: spawnpoints=2' $D/dfhost_ai400_spawnhealth.log 2>/dev/null)" -ge 2 ] && break; sleep 5; done
args=("$@"); [ ${#args[@]} -eq 0 ] && args=(--sample 300 --clients 16 --wait 150)
CENSUS_CLIENT_CP="${SWEEP_CP:-$DFHW/spawnhealth_scratch/client}" CENSUS_CLIENT=dfhost.frontend.SpawnSweep \
  bash "$here/spawnhealth_stack.sh" client "${args[@]}" --out $D/spawnsweep_regression.tsv > $D/spawnsweep_regression.log 2>&1
rc=$?
grep -E "SWEEP RESULT|despawn check:" $D/spawnsweep_regression.log
bash "$here/spawnhealth_stack.sh" kill >/dev/null
exit $rc
