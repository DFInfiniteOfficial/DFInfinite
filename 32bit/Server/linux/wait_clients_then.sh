#!/usr/bin/env bash
# [audit 3 L1-28] Wait for 0 connected players (the Frontend's own report, zero twice in a row, 60 s apart), THEN run a deploy
# script. The wait holds no lock and the process that waits is THIS script (not a deployment_backups/*/deploy_*.sh), so
#   * the watchdog keeps watching the stack during the wait (it treats a running deploy script as busy and a held deploy.lock as busy),
#   * other deploys / rollbacks are not blocked for up to 12 h,
# and the deploy script, started with DFI_CLIENTS_WAITED=1, takes deploy.lock itself and re-checks the player count under it.
#   linux/wait_clients_then.sh [--max-hours N] [--zeros N] <deploy script> [args...]
# The deploy script's path must be <root>/deployment_backups/<dir>/<script> (the root is derived from it). deploy_voice.sh and
# deploy_perf.sh call this by themselves when it is installed in <root>/linux/. Exit 1 = timed out / bad usage (nothing deployed).
set -u
MAXH=12; ZEROS=2
while [ $# -gt 0 ]; do
  case "$1" in --max-hours) MAXH=${2:?}; shift 2 ;; --zeros) ZEROS=${2:?}; shift 2 ;; *) break ;; esac
done
SCRIPT=${1:?usage: wait_clients_then.sh [--max-hours N] [--zeros N] <deploy script> [args...]}; shift
case "$SCRIPT" in /*) ;; *) SCRIPT="$(cd "$(dirname "$SCRIPT")" && pwd)/$(basename "$SCRIPT")" ;; esac
[ -f "$SCRIPT" ] || { echo "no such deploy script: $SCRIPT" >&2; exit 1; }
case "$SCRIPT" in */deployment_backups/*/*) ROOT=${SCRIPT%%/deployment_backups/*} ;; *) echo "not below <root>/deployment_backups/<dir>/: $SCRIPT" >&2; exit 1 ;; esac
FE="$ROOT/data/frontend_host.log"
LOG="$(dirname "$SCRIPT")/apply.log"
say() { echo "$(date -u '+%F %T') [$(basename "$ROOT")] wait_clients: $*" | tee -a "$LOG"; }
zeros=0; deadline=$(( $(date +%s) + MAXH * 3600 ))
say "waiting for 0 clients ($ZEROS reports in a row, max ${MAXH} h) before $(basename "$SCRIPT"); no lock held"
while [ "$zeros" -lt "$ZEROS" ]; do
  [ "$(date +%s)" -gt "$deadline" ] && { say "TIMEOUT - nothing deployed"; exit 1; }
  line=$(grep -ah "frontend report" "$FE" 2>/dev/null | tail -1)
  age=$(( $(date +%s) - $(date -u -d "$(echo "$line" | cut -c1-19)" +%s 2>/dev/null || echo 0) ))
  n=$(echo "$line" | sed -nE 's/.*frontend report: ([0-9]+) client.*/\1/p')
  if [ "$n" = "0" ] && [ "$age" -lt 180 ]; then zeros=$((zeros + 1)); else zeros=0; fi
  say "clients=${n:-?} (report ${age}s old) zero-streak=$zeros"
  [ "$zeros" -ge "$ZEROS" ] || sleep "${DFI_WAIT_POLL:-60}"
done
say "0 clients - starting $(basename "$SCRIPT")"
DFI_CLIENTS_WAITED=1 exec bash "$SCRIPT" "$@"
