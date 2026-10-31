#!/usr/bin/env bash
# [fresh wipe 2026-10-24] Fresh-world wipe of the MAIN server (/opt/dfi) - see fresh_wipe.sh and Source/notes/fresh_wipe_2026-10-24.md.
# Run as root from a /tmp copy (never from a deployment_backups path):
#   cp /opt/dfi/linux/fresh_wipe.sh /opt/dfi/linux/wipe_main.sh /tmp/ && sudo DFI_WIPE_GM=1 bash /tmp/wipe_main.sh live
#   sudo bash /tmp/wipe_main.sh restore <backup dir>        (rollback; systemctl stop dfi first, start after)
#   sudo bash /tmp/wipe_main.sh inventory
D="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
act=${1:-inventory}; dir=${2:-/opt/dfi/wipe_backups/$(date -u +%Y%m%d_%H%M)}
exec bash "$D/fresh_wipe.sh" "$act" /opt/dfi "$dir" "${@:3}"
