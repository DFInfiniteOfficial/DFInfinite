#!/usr/bin/env bash
# [arena 2026-10-23, Source/notes/arena_server_vps.md] Install the ARENA server next to the main server on the VPS (as root).
#   sudo bash install_arena.sh <stage dir>      (stage = the uploaded folder with linux/ and arena/)
# Creates /opt/dfi-arena (owner dfi): copies of the main install's Build/, Source/catalog, Source/tools, gen/, webgate_static/,
# server classes and data/dev/dfdata (a REAL copy, nothing linked to /opt/dfi), then the arena on top (classes_arena, data
# overlay, island terrain removed from the server ground model, arena_mode.properties, server_content for the clients), own
# secrets (new TLS certificate + shared password), own empty database + accounts, listing.properties (off until switched on),
# systemd units dfi-arena.service + dfi-arena-watchdog.timer, ufw rules for 22000 / 22080 / 22443, a 30-min DB backup cron.
# The main server (/opt/dfi, dfi.service, its ports, classes and data) is only READ. Nothing is started here.
# Re-running refreshes code / data but KEEPS the arena's database, accounts, secrets, listing, news - and, [audit 3 L1-26], also its
# arena_mode.properties (GM placements; only keys it lacks are added), its linux/stack.env (merged, never overwritten: live heaps /
# GC flags stay) and its systemd units (replaced only with INSTALL_UNITS=1). It refuses to run while dfi-arena is active
# (INSTALL_ALLOW_ACTIVE=1 to override: classes are replaced under a running JVM).
set -eu
STAGE="${1:?usage: install_arena.sh <stage dir>}"
# [2026-10-30] the VPS address is not in the repo: @DFI_VPS_HOST@ below is filled in at deploy time (render_vps_host.py from
# DFI_VPS_HOST in dfi.local.env), or taken from DFI_VPS_HOST in the environment. Neither = STOP before anything is changed.
VPS_HOST="@DFI_VPS_HOST@"
T='@''DFI_VPS_HOST''@'
case "$VPS_HOST" in @*@) VPS_HOST="${DFI_VPS_HOST:-}" ;; esac
case "$VPS_HOST" in ''|@*@|*[!A-Za-z0-9.:-]*) echo "FATAL: the VPS address is not set (render the stage with render_vps_host.py, or run with DFI_VPS_HOST=<VPS address>)" >&2; exit 1 ;; esac
render() { local f; for f in "$@"; do if [ -f "$f" ] && grep -q "$T" "$f"; then sed -i "s|$T|$VPS_HOST|g" "$f"; fi; done; }
MAIN=/opt/dfi
A=/opt/dfi-arena
JDK=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin | head -1)
log() { echo "$(date -u '+%F %T') install_arena: $*"; }
asdfi() { sudo -u dfi "$@"; }
if systemctl is-active -q dfi-arena 2>/dev/null && [ "${INSTALL_ALLOW_ACTIVE:-0}" != "1" ]; then
  echo "dfi-arena is running - stop it first (systemctl stop dfi-arena) or set INSTALL_ALLOW_ACTIVE=1"; exit 1
fi

[ -d "$STAGE/arena/classes_arena" ] && [ -d "$STAGE/arena/data_server" ] || { echo "stage incomplete: $STAGE"; exit 1; }
install -d -o dfi -g dfi -m 750 "$A"
asdfi mkdir -p "$A/Source/server_host" "$A/data" "$A/linux" "$A/arena"

log "code + configs from the main install (read only)"
asdfi rsync -a --delete "$MAIN/Build/" "$A/Build/"
asdfi rsync -a --delete "$MAIN/Source/catalog/" "$A/Source/catalog/"
asdfi rsync -a --delete "$MAIN/Source/tools/" "$A/Source/tools/"
for d in gen webgate_static classes; do asdfi rsync -a --delete "$MAIN/Source/server_host/$d/" "$A/Source/server_host/$d/"; done
install -o dfi -g dfi -m 644 "$MAIN/Source/server_host/listing.properties.example" "$A/Source/server_host/"
asdfi rsync -a --delete "$STAGE/arena/classes_arena/" "$A/Source/server_host/classes_arena/"

log "game data: real copy of $MAIN/data/dev (low I/O priority)"
asdfi ionice -c3 nice -n 19 rsync -a --delete "$MAIN/data/dev/" "$A/data/dev/"
log "arena data overlay"
asdfi rsync -a "$STAGE/arena/data_server/dfdata/" "$A/data/dev/dfdata/"
n=0
while IFS= read -r rel; do
  case "$rel" in ''|'#'*) continue ;; esac
  case "$rel" in *..*|/*) echo "bad path in delete list: $rel"; exit 1 ;; esac
  if [ -e "$A/data/dev/dfdata/$rel" ]; then rm -f "$A/data/dev/dfdata/$rel"; n=$((n+1)); fi
done < "$STAGE/arena/data_server/delete.txt"
log "removed $n island terrain / collision files from the arena's server ground model"
if [ ! -f "$A/data/arena_mode.properties" ]; then
  install -o dfi -g dfi -m 644 "$STAGE/arena/data_server/arena_mode.properties" "$A/data/arena_mode.properties"
else   # [audit 3 L1-26] keep the live file (GM placements, layout.rev3 migration); append only the keys it lacks
  grep -E '^[A-Za-z0-9_.]+=' "$STAGE/arena/data_server/arena_mode.properties" | while IFS='=' read -r k v; do
    grep -q "^$k=" "$A/data/arena_mode.properties" || { echo "$k=$v" | asdfi tee -a "$A/data/arena_mode.properties" >/dev/null; log "arena_mode.properties + $k=$v"; }
  done
fi
asdfi rsync -a --delete "$STAGE/arena/server_content/" "$A/Source/server_host/server_content/"
asdfi touch "$A/Source/server_host/server_content/RELOAD"

log "scripts"
for f in stack.sh watchdog.sh backup_db.sh housekeeping.sh stack_env_merge.sh wait_clients_then.sh; do install -o dfi -g dfi -m 755 "$STAGE/linux/$f" "$A/linux/$f"; done
# the arena's own stack settings: a bare /opt/dfi-arena/linux/stack.sh then only ever acts on the arena (stack id dfi1000)
if [ ! -f "$A/linux/stack.env" ]; then install -o dfi -g dfi -m 644 "$STAGE/arena/stack.env" "$A/linux/stack.env"
else   # [audit 3 L1-26] never overwrite the live one: show what the repo template would change (merge with: stack_env_merge.sh <template> <live> --apply)
  log "stack.env exists - kept. Differences to the repo template:"; bash "$STAGE/linux/stack_env_merge.sh" "$STAGE/arena/stack.env" "$A/linux/stack.env" || true
fi
asdfi rsync -a "$STAGE/linux/fresh_db/" "$A/linux/fresh_db/"
asdfi rsync -a "$STAGE/arena/" "$A/arena/" --exclude classes_arena --exclude data_server --exclude server_content

log "secrets (kept when present)"
install -d -o dfi -g dfi -m 700 "$A/Source/server_host/secrets"
install -d -o dfi -g dfi -m 750 "$A/Source/server_host/tools"
install -o dfi -g dfi -m 644 "$STAGE/arena/make_release_secrets.py" "$A/Source/server_host/tools/"
asdfi python3 -I "$A/Source/server_host/tools/make_release_secrets.py" --dir "$A/Source/server_host/secrets" --ip "$VPS_HOST" \
  --keytool "$JDK/keytool" > "$A/data/secrets_setup.log" 2>&1 || { tail -5 "$A/data/secrets_setup.log"; exit 1; }
chmod 640 "$A/Source/server_host/secrets/"* ; chmod 600 "$A/Source/server_host/secrets/tls_keystore.p12" 2>/dev/null || true
chown -R dfi:dfi "$A/Source/server_host/secrets"
log "certificate fingerprint: $(cat "$A/Source/server_host/secrets/tls_fingerprint.txt")"

if [ ! -f "$A/Source/server_host/news.json" ]; then
  install -o dfi -g dfi -m 644 "$STAGE/arena/news.json" "$A/Source/server_host/news.json"
fi
if [ ! -f "$A/Source/server_host/listing.properties" ]; then
  install -o dfi -g dfi -m 640 "$STAGE/arena/listing.properties" "$A/Source/server_host/listing.properties"
fi
render "$A/Source/server_host/listing.properties" "$A/Source/server_host/listing.properties.example"

log "systemd + watchdog + firewall + backups"
# [audit 3 L1-26] units are installed when absent (or INSTALL_UNITS=1); otherwise a differing live unit is reported, not replaced
UNITS_CHANGED=0
for u in dfi-arena.service dfi-arena-watchdog.service dfi-arena-watchdog.timer; do
  if [ ! -f "/etc/systemd/system/$u" ] || [ "${INSTALL_UNITS:-0}" = "1" ]; then
    cmp -s "$STAGE/arena/$u" "/etc/systemd/system/$u" 2>/dev/null || UNITS_CHANGED=1
    install -m 644 -o root -g root "$STAGE/arena/$u" "/etc/systemd/system/$u"
  elif ! cmp -s "$STAGE/arena/$u" "/etc/systemd/system/$u"; then log "unit $u differs from the repo copy - kept (INSTALL_UNITS=1 replaces it; heaps must be in stack.env FIRST)"; fi
done
install -m 755 -o root -g root "$STAGE/linux/watchdog.sh" /usr/local/sbin/dfi-arena-watchdog
install -d -m 755 -o root -g root /var/lib/dfi-arena-watchdog
[ -f "$A/data/watchdog.log" ] || { touch "$A/data/watchdog.log"; chown dfi:dfi "$A/data/watchdog.log"; }
[ "$UNITS_CHANGED" = 1 ] && systemctl daemon-reload
systemctl enable dfi-arena.service >/dev/null 2>&1
ufw allow 22000/tcp comment 'Darkfall Infinite ARENA game (Frontend)' >/dev/null
ufw allow 22080/tcp comment 'Darkfall Infinite ARENA status, clan pages (HTTP)' >/dev/null
ufw allow 22443/tcp comment 'Darkfall Infinite ARENA launcher accounts + content (HTTPS)' >/dev/null
line="*/30 * * * * DFI_ROOT=$A $A/linux/backup_db.sh >> $A/data/backup.log 2>&1"
hk="17 4 * * * DFI_ROOT=$A $A/linux/housekeeping.sh >> $A/data/housekeeping.log 2>&1"   # [audit 3 L1-32 / L1-38] logs, torn files, GC logs
( crontab -u dfi -l 2>/dev/null | grep -v "$A/linux/backup_db.sh" | grep -v "$A/linux/housekeeping.sh"; echo "$line"; echo "$hk" ) | crontab -u dfi -
log "done. Start: systemctl start dfi-arena && systemctl enable --now dfi-arena-watchdog.timer"
