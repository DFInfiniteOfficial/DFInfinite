#!/bin/bash
# [client/server timing sync 2026-10-24, Source/notes/client_server_timing_sync.md] ONE COMMAND REVERT: puts the ORIGINAL client
# spell files back into data/dev/dfdata/xml-files/client/skill (every client value changed by client_cooldowns_2026-10-23 and
# client_sync2_2026-10-23). A file is restored only if it is still exactly our synced version (else it is listed and kept -
# someone changed it since). Run:  bash 32bit/Server/dfhost/data_patches/revert_client_timing_sync.sh [--force]
# Then publish the client data again. The server files are not touched.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
P=$DFI_DFHOST/data_patches
DST=${REVERT_DST:-$DFI_GAME32/data/dev/dfdata/xml-files/client/skill}
FORCE=0; [ "${1:-}" = "--force" ] && FORCE=1
declare -A orig synced
# later patch first, the earlier one overwrites: the original = the oldest orig/ copy; our version = the newest new/ copy
for p in client_sync2_2026-10-23 client_cooldowns_2026-10-23; do
  for f in "$P/$p/orig/"*.xml; do orig["$(basename "$f")"]="$f"; done
done
for p in client_cooldowns_2026-10-23 client_sync2_2026-10-23; do
  for f in "$P/$p/new/"*.xml; do synced["$(basename "$f")"]="$f"; done
done
n=0; kept=0
for name in "${!orig[@]}"; do
  cur="$DST/$name"
  if [ $FORCE = 0 ] && ! cmp -s "$cur" "${synced[$name]}"; then echo "KEPT (changed since the sync): $name"; kept=$((kept+1)); continue; fi
  cp "${orig[$name]}" "$cur" && n=$((n+1)) && echo "restored $name"
done
echo "restored $n original client file(s), kept $kept"
