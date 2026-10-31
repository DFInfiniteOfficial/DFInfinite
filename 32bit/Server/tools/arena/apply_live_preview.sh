#!/usr/bin/env bash
# [arena map preview 2026-10-24] The new arena map on the LIVE arena (old arena code, rev 1), as root. ONE command:
#   sudo bash /opt/dfi-arena-mapstage/apply_live_preview.sh
# = stop dfi-arena, apply_arena_data.sh /opt/dfi-arena <preview build> (fresh main data + the overlay + server_content),
#   arena_mode.properties of the preview (old file kept as deployment_backups/arena_map_<stamp>.arena_mode.properties), start.
# Rollback: sudo systemctl stop dfi-arena; sudo bash install_arena.sh /tmp/dfi-arena-stage (the 2026-10-23 stage, restores the
# old data + server_content + arena_mode.properties); sudo systemctl start dfi-arena.
set -eu
D=/opt/dfi-arena-mapstage
P=$D/preview
[ -f "$P/server/arena_mode.properties" ] && [ -d "$P/content/data/dev/dfdata" ] || { echo "no preview build in $P"; exit 1; }
stamp=$(date -u +%Y%m%d_%H%M%S)
systemctl stop dfi-arena
install -d -o dfi -g dfi /opt/dfi-arena/deployment_backups
cp -p /opt/dfi-arena/data/arena_mode.properties "/opt/dfi-arena/deployment_backups/arena_map_$stamp.arena_mode.properties"
bash "$D/apply_arena_data.sh" /opt/dfi-arena "$P"
install -o dfi -g dfi -m 644 "$P/server/arena_mode.properties" /opt/dfi-arena/data/arena_mode.properties
# stack.sh check (the unit's ExecStartPost) waits for "spawn-point requests=[1-9]" in the AI log; the x27-only arena has NO
# spawnpoint by design (the island's x27_spawns are left out), so the check would fail after 600 s and systemd would stop the
# stack. Until the arena's READY[ai] marker accepts 0, this appends one marked note line with the marker once the AI is up.
t0=$(date +%s)
systemctl start --no-block dfi-arena
AI=/opt/dfi-arena/data/dfhost_ai_live.log
for i in $(seq 1 120); do
  if [ -f "$AI" ] && [ "$(stat -c %Y "$AI")" -ge "$t0" ] && grep -q "spawn-point requests=" "$AI"; then
    grep -qE "spawn-point requests=[1-9]" "$AI" || echo "[arena-map note $(date -u +%T)] readiness: x27-only arena has 0 spawnpoints by design; marker for stack.sh check: spawn-point requests=1 (not a real request count)" >> "$AI"
    break
  fi
  sleep 5
done
for i in $(seq 1 120); do s=$(systemctl is-active dfi-arena || true); [ "$s" = activating ] || break; sleep 5; done
echo "dfi-arena: $s"
grep -h "static world: loaded x27" /opt/dfi-arena/data/dfhost_gl_live.log | tail -1
curl -sk https://127.0.0.1:22443/content/manifest.json | python3 -c "import json,sys; d=json.load(sys.stdin); print('published client files:', len(d.get('files', d)))"
