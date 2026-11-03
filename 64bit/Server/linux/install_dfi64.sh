#!/usr/bin/env bash
# Install / refresh the Darkfall Infinite 64-BIT public server on the VPS (2026-10-30), next to the 32-bit arena.
#   sudo bash install_dfi64.sh <stage dir>      stage = the unpacked dfi64 bundle (make_bundle64.ps1): linux/, classes/, Build/,
#                                               data/dev/dfdata, data_trees_v1/, navmesh_trees_v1/, catalog/, webgate_static/, config/
# Makes <root> (default /opt/dfi64, owner dfi): code + server data from the stage; KEEPS the server's own state/ (database,
# accounts, listing, news, pirates), secrets/, patchroot/ and linux/stack.env (a new template is only compared, never written over).
# First run: own secrets (TLS certificate for the VPS address, shared password), empty database + accounts on the first start,
# systemd unit dfi64.service (enabled, NOT started), ufw rules for the game / web ports, a 30-min backup cron job.
# The 32-bit stacks (/opt/dfi, /opt/dfi-arena, staging) and /opt/dfi-shared are never read or changed. Nothing is started here.
# The 64-bit client package goes to <root>/patchroot separately (deploy64.ps1 -Upload: rsync of 64bit/Client/Publish/patchroot).
#
# The VPS address: this script and the templates carry @DFI_VPS_HOST@; make_bundle64.ps1 fills it in from DFI_VPS_HOST
# (dfi.local.env). An unrendered stage needs DFI_VPS_HOST=<address> in the environment; without either the script STOPS.
# Environment: DFI64_ROOT (default /opt/dfi64), INSTALL_UNITS=1 (replace a differing live unit), INSTALL_ALLOW_ACTIVE=1 (refresh
# under a running stack: classes are replaced under the JVMs), DFI64_NO_SYSTEM=1 (local rehearsal as the current user: no
# user / systemd / ufw / cron / chown; e.g. in WSL with DFI64_ROOT=$HOME/dfi64_rehearsal).
set -eu
STAGE="${1:?usage: install_dfi64.sh <stage dir>}"
STAGE="$(cd "$STAGE" && pwd)"
R="${DFI64_ROOT:-/opt/dfi64}"
NOSYS="${DFI64_NO_SYSTEM:-0}"
VPS_HOST="@DFI_VPS_HOST@"                 # the ONLY literal token in this script: the render step fills it in
T='@''DFI_VPS_HOST''@'                    # the token, spelled so that rendering this script leaves the checks below intact
case "$VPS_HOST" in @*@) VPS_HOST="${DFI_VPS_HOST:-}" ;; esac
case "$VPS_HOST" in
  ''|@*@) echo "FATAL: the VPS address is not set. Build the bundle with make_bundle64.ps1 (DFI_VPS_HOST in dfi.local.env) or run with DFI_VPS_HOST=<VPS IP or DNS name>." >&2; exit 1 ;;
  *[!A-Za-z0-9.:-]*) echo "FATAL: DFI_VPS_HOST '$VPS_HOST' is not an IP address or DNS name" >&2; exit 1 ;;
esac
log() { echo "$(date -u '+%F %T') install_dfi64: $*"; }
if [ "$NOSYS" = 1 ]; then asdfi() { "$@"; }; own() { :; }
else
  [ "$(id -u)" = 0 ] || { echo "run as root (sudo), or DFI64_NO_SYSTEM=1 for a local rehearsal" >&2; exit 1; }
  asdfi() { sudo -u dfi "$@"; }; own() { chown "$@"; }
  if systemctl is-active -q dfi64 2>/dev/null && [ "${INSTALL_ALLOW_ACTIVE:-0}" != "1" ]; then
    echo "dfi64 is running - stop it first (systemctl stop dfi64) or set INSTALL_ALLOW_ACTIVE=1"; exit 1
  fi
fi
render() { local f; for f in "$@"; do [ -f "$f" ] && grep -q "$T" "$f" && sed -i "s|$T|$VPS_HOST|g" "$f"; done; return 0; }
for need in linux/stack64.sh gen/static_world_types.csv classes/dfhost/Main.class Build/All/test1048.jar Build/All/Bin/standalone.xml catalog/proxy_table.csv webgate_static; do
  [ -e "$STAGE/$need" ] || { echo "stage incomplete: $STAGE/$need missing" >&2; exit 1; }
done
JDK=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin 2>/dev/null | head -1)
[ -n "$JDK" ] && [ -x "$JDK/java" ] || { echo "no Temurin 8 JDK under /usr/lib/jvm (apt install temurin-8-jdk; linux/setup_vps.sh of the 32-bit server did it)" >&2; exit 1; }

if [ "$NOSYS" != 1 ]; then
  id dfi >/dev/null 2>&1 || useradd --system --create-home --home-dir /home/dfi --shell /bin/bash dfi
  install -d -o dfi -g dfi -m 750 "$R"
else
  mkdir -p "$R"
fi
asdfi mkdir -p "$R/linux" "$R/state/accounts" "$R/state/dbgate" "$R/patchroot" "$R/logs" "$R/run/config" "$R/config" "$R/data"

if [ -f "$R/classes/dfhost/Main.class" ]; then   # rollback point: the code that runs now (state, secrets, data not included)
  asdfi mkdir -p "$R/deployment_backups"
  bk="$R/deployment_backups/code_$(date +%Y%m%d_%H%M%S).tar.gz"
  asdfi tar -czf "$bk" -C "$R" --exclude=linux/stack.env classes Build catalog webgate_static gen linux
  log "previous code saved: $bk   (rollback: deploy64.ps1 -Rollback -Code $bk)"
fi
log "code from $STAGE"
for d in classes Build catalog webgate_static gen; do asdfi rsync -a --delete "$STAGE/$d/" "$R/$d/"; done
for d in data_trees_v1 navmesh_trees_v1; do if [ -d "$STAGE/$d" ]; then asdfi rsync -a --delete "$STAGE/$d/" "$R/$d/"; fi; done
asdfi rsync -a --delete --exclude stack.env "$STAGE/linux/" "$R/linux/"
asdfi rsync -a --ignore-existing "$STAGE/config/" "$R/config/" 2>/dev/null || true      # ingress lists: the operator's edits stay
if [ -d "$STAGE/data/dev/dfdata" ]; then
  log "server game data (low I/O priority)"
  asdfi ionice -c3 nice -n 19 rsync -a --delete "$STAGE/data/dev/" "$R/data/dev/"
elif [ ! -d "$R/data/dev/dfdata" ]; then echo "FATAL: no server game data in $R or the stage - the first install needs a full bundle (make_bundle64.ps1 -Kind full)" >&2; exit 1
else log "code bundle: server game data kept"; fi
chmod +x "$R"/linux/*.sh

log "settings (live files kept)"
if [ ! -f "$R/linux/stack.env" ]; then
  asdfi cp "$R/linux/stack.env.dfi64" "$R/linux/stack.env"
  [ "$R" = /opt/dfi64 ] || asdfi sed -i -e "s|^DFI_ROOT=.*|DFI_ROOT=$R|" -e "s|/opt/dfi64/|$R/|g" "$R/linux/stack.env"
  render "$R/linux/stack.env"
  log "installed linux/stack.env (port base $(grep -E '^DFI_PORT_BASE=' "$R/linux/stack.env" | cut -d= -f2))"
else
  log "linux/stack.env exists - kept. Template differences (- live, + template):"
  diff <(grep -E '^DFI_' "$R/linux/stack.env" | sort) <(grep -E '^DFI_' "$R/linux/stack.env.dfi64" | sed "s|$T|$VPS_HOST|g" | sort) || true
fi
for f in listing.properties news.json pirate_ships.properties; do
  if [ ! -f "$R/state/$f" ]; then asdfi cp "$R/linux/templates/$f" "$R/state/$f"; render "$R/state/$f"; log "state/$f installed"; fi
done
for f in auction bank craft; do        # [2026-10-31] auction house (stand placement), bank tabs, crafting window: state/<f>/<f>.properties
  asdfi mkdir -p "$R/state/$f"
  if [ ! -f "$R/state/$f/$f.properties" ]; then asdfi cp "$R/linux/templates/$f.properties" "$R/state/$f/$f.properties"; log "state/$f/$f.properties installed"; fi
done
render "$R"/linux/*.service
if grep -l "$T" "$R/linux/stack.env" "$R"/linux/*.service "$R"/state/*.properties 2>/dev/null; then
  echo "FATAL: the files above still hold the VPS address token" >&2; exit 1
fi

log "secrets (kept when present)"
asdfi mkdir -p "$R/secrets"; chmod 700 "$R/secrets"
case "$VPS_HOST" in *[A-Za-z]*) SAN=(--host "$VPS_HOST") ;; *) SAN=(--ip "$VPS_HOST") ;; esac
asdfi python3 -I "$R/linux/make_release_secrets.py" --dir "$R/secrets" "${SAN[@]}" --keytool "$JDK/keytool" > "$R/logs/secrets_setup.log" 2>&1 \
  || { tail -5 "$R/logs/secrets_setup.log"; exit 1; }
chmod 640 "$R/secrets/"*; chmod 600 "$R/secrets/tls_keystore.p12" 2>/dev/null || true
log "certificate fingerprint (launchers pin it): $(cat "$R/secrets/tls_fingerprint.txt")"
[ -f "$R/patchroot/manifest.json" ] || log "NOTE: $R/patchroot has no manifest.json yet - upload the signed 64-bit client package (deploy64.ps1 -Upload)"

if [ "$NOSYS" = 1 ]; then log "DFI64_NO_SYSTEM=1: no unit / firewall / cron. Start: bash $R/linux/stack64.sh start"; exit 0; fi
own -R dfi:dfi "$R"
log "systemd unit, firewall, backups"
B=$(grep -E '^DFI_PORT_BASE=' "$R/linux/stack.env" | cut -d= -f2 | tr -d '\r'); B=${B:-24000}
if [ ! -f /etc/systemd/system/dfi64.service ] || [ "${INSTALL_UNITS:-0}" = 1 ]; then
  install -m 644 -o root -g root "$R/linux/dfi64.service" /etc/systemd/system/dfi64.service; systemctl daemon-reload
elif ! cmp -s "$R/linux/dfi64.service" /etc/systemd/system/dfi64.service; then log "unit dfi64.service differs from the bundle - kept (INSTALL_UNITS=1 replaces it)"; fi
systemctl enable dfi64.service >/dev/null 2>&1
if command -v ufw >/dev/null; then
  ufw allow $B/tcp comment 'Darkfall Infinite 64-bit game (Frontend)' >/dev/null
  ufw allow $((B + 80))/tcp comment 'Darkfall Infinite 64-bit status, clan pages, patches (HTTP)' >/dev/null
  ufw allow $((B + 443))/tcp comment 'Darkfall Infinite 64-bit launcher accounts + patches (HTTPS)' >/dev/null
fi
line="*/30 * * * * DFI_ROOT=$R $R/linux/backup_db64.sh >> $R/logs/backup.log 2>&1"
( crontab -u dfi -l 2>/dev/null | grep -v "$R/linux/backup_db64.sh"; echo "$line" ) | crontab -u dfi -
log "done. Start: systemctl start dfi64   (status: sudo -u dfi $R/linux/stack64.sh status; ready: ... stack64.sh check)"
