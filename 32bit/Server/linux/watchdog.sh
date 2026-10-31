#!/usr/bin/env bash
# Darkfall Infinite - host watchdog for the Linux stack (Source/notes/stats_oom_watchdog.md).
# Run by root every 60 s from dfi-watchdog.timer. For every stack host that `stack.sh status` reports DOWN it restarts that
# host through `stack.sh restart <host>` as the dfi user with the dfi.service environment (heaps), so the stack rules apply
# unchanged: stats / gl / gld bring their group (stats gl gld ai webgate, save-all first when the GL and gld still run);
# ai, webgate, dbgate, clanweb and frontend restart alone. Then `stack.sh check 600`.
#
# It does nothing (logs "skip: ..." at most every 10 min) while
#   * a deploy runs: a process executing deployment_backups/*/{apply,deploy_*,run_queue,rollback}.sh, or deploy.lock is held;
#   * someone runs stack.sh start / stop / restart, or `systemctl start|stop|restart dfi` is in progress;
#   * dfi.service is not active (the stack was stopped on purpose) or $PAUSE exists (touch it for maintenance).
# A host must be DOWN in two looks 10 s apart. Rate limit: at most 3 restarts per host per hour; the next DOWN after that puts
# the host on HOLD (no more restarts, "ALERT" in the log every 30 min) until `watchdog.sh resume [host]`.
#
#   watchdog.sh              one check (what the timer runs)
#   watchdog.sh --dry-run    the same, but only logs what it would do (also DFI_WATCHDOG_DRYRUN=1)
#   watchdog.sh state        restarts in the last hour + held hosts
#   watchdog.sh resume [h]   clear the hold (and the restart history) of host h, or of all hosts
#
# Log: /var/log/<basename of the state dir>.log, root-owned (/var/log/dfi-watchdog.log, /var/log/dfi-arena-watchdog.log,
# /var/log/dfi-arena-staging-watchdog.log); install_watchdog.sh links $DFI_ROOT/data/watchdog.log to it for the log watcher
# (lines "RESTART", "ALERT" are its urgent events). [audit3 L1-12] Root never writes into a dfi-owned directory and never runs
# text read from a dfi-writable file: the old `eval` of stack.sh's GROUP line is the constant GROUP_GL below.
# Environment (for a private test stack): DFI_ROOT (/opt/dfi), DFI_PORT_OFFSET (0), DFI_WATCHDOG_HOSTS (all 8),
# DFI_WATCHDOG_STATE (/var/lib/dfi-watchdog), DFI_WATCHDOG_LOG, DFI_WATCHDOG_UNIT (dfi; "" = do not look at systemd and use
# the current environment), DFI_WATCHDOG_USER (dfi), DFI_WATCHDOG_MAX (3), DFI_WATCHDOG_WINDOW (3600), DFI_WATCHDOG_CONFIRM (10),
# DFI_WATCHDOG_CHECK (600; 0 = no stack.sh check after the restart).
set -u
ROOT="${DFI_ROOT:-/opt/dfi}"
STACK="$ROOT/linux/stack.sh"
Q="$ROOT/deployment_backups"
STATE="${DFI_WATCHDOG_STATE:-/var/lib/dfi-watchdog}"
LOG="${DFI_WATCHDOG_LOG:-/var/log/$(basename "$STATE").log}"
# stack.sh's restart groups (`declare -A GROUP=` in linux/stack.sh, ~line 82): gl, gld and stats restart this group together.
# DUPLICATED ON PURPOSE - keep both in step. Root must not eval a line of the dfi-writable stack.sh (audit3 L1-12).
GROUP_GL="stats gl gld ai webgate"
declare -A GROUP=([gl]="$GROUP_GL" [gld]="$GROUP_GL" [stats]="$GROUP_GL")
PAUSE="${DFI_WATCHDOG_PAUSE:-$STATE/PAUSE}"
UNIT="${DFI_WATCHDOG_UNIT-dfi}"
RUNAS="${DFI_WATCHDOG_USER:-dfi}"
MAX="${DFI_WATCHDOG_MAX:-3}"
WINDOW="${DFI_WATCHDOG_WINDOW:-3600}"
CONFIRM="${DFI_WATCHDOG_CONFIRM:-10}"
HOSTS="${DFI_WATCHDOG_HOSTS:-dbgate stats gl gld ai webgate clanweb frontend}"
DRY="${DFI_WATCHDOG_DRYRUN:-0}"
[ "${1:-}" = "--dry-run" ] && { DRY=1; shift; }
mkdir -p "$STATE"
NOW=$(date +%s)
say() { local l; l="$(date -u '+%F %T') watchdog: $*"; [ "$DRY" = "1" ] && l="$l [dry-run]"; echo "$l" >> "$LOG"; echo "$l"; }

# --- the dfi.service environment (heaps) and the stack's port offset
if [ -n "$UNIT" ]; then
  SVC_ENV=$(systemctl show -p Environment --value "$UNIT" 2>/dev/null)
else
  SVC_ENV="DFI_ROOT=$ROOT${DFI_PORT_OFFSET:+ DFI_PORT_OFFSET=$DFI_PORT_OFFSET}$(env | grep -E '^DFI_(HEAP_[A-Z]+|MAX_CHARACTERS|GANK_[A-Z_]+|SAVE_[A-Z]+|PUBLIC_BIND)=' | sed 's/^/ /' | tr -d '\n')"
fi
asdfi() { if [ "$(id -un)" = "$RUNAS" ]; then env $SVC_ENV "$@"; else sudo -u "$RUNAS" env $SVC_ENV "$@"; fi; }

hist() { echo "$STATE/restarts.$1"; }       # one epoch second per restart
recent() { local f; f=$(hist "$1"); [ -f "$f" ] || { echo 0; return; }; awk -v c=$((NOW - WINDOW)) '$1 >= c' "$f" | wc -l; }

case "${1:-check}" in
  state)
    for h in $HOSTS; do printf "%-8s restarts last %ss: %s%s\n" $h "$WINDOW" "$(recent $h)" "$([ -f "$STATE/held.$h" ] && echo "  HELD since $(date -u -d @$(cat "$STATE/held.$h") '+%F %T')")"; done
    [ -f "$PAUSE" ] && echo "PAUSED ($PAUSE exists)"; exit 0 ;;
  resume)
    for h in ${2:-$HOSTS}; do rm -f "$STATE/held.$h" "$STATE/alerted.$h" "$(hist $h)"; done
    say "resume: hold and restart history cleared for ${2:-all hosts}"; exit 0 ;;
  check) ;;
  *) echo "usage: $0 [--dry-run] [check|state|resume [host]]" >&2; exit 2 ;;
esac

# --- one watchdog at a time (a restart + check can take minutes; the timer does not overlap, a manual run might)
exec 8>"$STATE/run.lock"
flock -n 8 || exit 0

skip() { # reason: log at most every 10 min per reason
  local k f; k=$(echo "$1" | tr -c 'a-z' '_' | cut -c1-40); f="$STATE/skip.$k"
  if [ ! -f "$f" ] || [ $((NOW - $(stat -c %Y "$f"))) -ge 600 ]; then touch "$f"; say "skip: $1"; fi
  exit 0
}

[ -f "$PAUSE" ] && skip "paused ($PAUSE exists)"
if [ -n "$UNIT" ]; then
  st=$(systemctl is-active "$UNIT" 2>/dev/null)
  [ "$st" = "active" ] || skip "$UNIT.service is $st (stopped on purpose or starting)"
fi

# --- deploys and manual stack operations
busy=""
for p in $(pgrep -f '\.sh( |$)' 2>/dev/null); do
  [ "$p" = "$$" ] && continue
  args=$( { tr '\0' ' ' < /proc/$p/cmdline; } 2>/dev/null) || continue
  cwd=$(readlink /proc/$p/cwd 2>/dev/null)
  for a in $args; do
    case "$a" in *.sh) ;; *) continue ;; esac
    case "$a" in /*) s=$a ;; *) s="$cwd/$a" ;; esac
    s=$(readlink -f "$s" 2>/dev/null || echo "$s")
    case "$s" in
      "$Q"/*/apply.sh|"$Q"/*/deploy_*.sh|"$Q"/*/run_queue.sh|"$Q"/run_queue.sh|"$Q"/*/rollback.sh) busy="$busy deploy:$(basename "$(dirname "$s")")/$(basename "$s")" ;;
      "$STACK") case " $args " in *" start"*|*" stop"*|*" restart"*) busy="$busy stack.sh(pid $p)" ;; esac ;;
    esac
    break
  done
done
[ -n "$busy" ] && skip "busy:$busy"
if [ -f "$Q/deploy.lock" ]; then
  if ! flock -n "$Q/deploy.lock" true 2>/dev/null; then skip "deploy.lock is held"; fi
fi

down_hosts() { # hosts of $HOSTS that stack.sh status reports DOWN
  local out; out=$(asdfi bash "$STACK" status 2>/dev/null) || return 1
  for h in $HOSTS; do echo "$out" | grep -qE "^$h +DOWN" && echo $h; done
  return 0
}
d1=$(down_hosts | tr '\n' ' '); d1=${d1% }
[ -z "$d1" ] && { [ "$DRY" = "1" ] && say "all watched hosts up ($HOSTS); gl/gld/stats restart group: $GROUP_GL"; exit 0; }
sleep "$CONFIRM"
d2=$(down_hosts | tr '\n' ' '); d2=${d2% }
down=""; for h in $d1; do [[ " $d2 " == *" $h "* ]] && down="$down $h"; done; down=${down# }
[ -z "$down" ] && { say "DOWN at first look ($d1) but up again ${CONFIRM} s later - nothing to do"; exit 0; }

# --- rate limit / hold
go=""
for h in $down; do
  if [ -f "$STATE/held.$h" ]; then
    a="$STATE/alerted.$h"
    if [ ! -f "$a" ] || [ $((NOW - $(stat -c %Y "$a"))) -ge 1800 ]; then touch "$a"; say "ALERT $h is DOWN and HELD (restarted $MAX times within ${WINDOW} s) - not restarting; fix it, then: sudo $0 resume $h"; fi
    continue
  fi
  n=$(recent $h)
  if [ "$n" -ge "$MAX" ]; then
    [ "$DRY" = "1" ] || { echo $NOW > "$STATE/held.$h"; touch "$STATE/alerted.$h"; }
    say "ALERT $h is DOWN again after $n restarts within ${WINDOW} s - HOLD, no more automatic restarts (sudo $0 resume $h)"
    continue
  fi
  go="$go $h"
done
go=${go# }
[ -z "$go" ] && exit 0

# --- why (FATAL / exception lines at the end of each host's log) and what stack.sh will restart (its restart groups)
declare -A LOGF=([dbgate]=dbgate.log [stats]=dfhost_gl102_live.log [gl]=dfhost_gl_live.log [gld]=dfhost_gld_live.log
                 [ai]=dfhost_ai_live.log [webgate]=dfhost_webgate_live.log [clanweb]=clanweb.log [frontend]=frontend_host.log)
for h in $go; do
  why=$(asdfi tail -n 400 "$ROOT/data/${LOGF[$h]}" 2>/dev/null | grep -aE 'FATAL|dfhost exiting|OutOfMemory|Exception' | tail -n 2 | cut -c1-200 | tr '\n' '|')
  say "$h DOWN (confirmed after ${CONFIRM} s); last log hint: ${why:-none}"
done
group=$(for h in $go; do echo $h ${GROUP[$h]:-}; done | tr ' ' '\n' | awk 'NF && !s[$0]++' | tr '\n' ' ')
if [ "$DRY" = "1" ]; then
  say "would run: stack.sh restart $go (stack.sh restarts: ${group% }) with: $SVC_ENV"
  exit 0
fi
for h in $go; do echo $NOW >> "$(hist $h)"; done
say "RESTART $go (stack.sh restarts: ${group% }; restart $(for h in $go; do echo -n "$h=$(recent $h)/$MAX "; done)in ${WINDOW} s)"
# The JVMs must outlive this oneshot service (systemd kills what is left in a finished service's cgroup): start them in a
# transient scope of their own (the deploy scripts' JVMs live in the ssh session scope the same way; stack.sh stop finds both).
export SVC_ENV STACK
wrap=(); [ "$(id -u)" = "0" ] && command -v systemd-run >/dev/null && wrap=(systemd-run --scope --quiet --collect --unit "dfi-watchdog-restart-$NOW" --description "dfi hosts restarted by the watchdog: $go")
out=$("${wrap[@]}" bash -c 'h=("$@"); if [ "$(id -un)" = "$0" ]; then env $SVC_ENV bash "$STACK" restart "${h[@]}"; else sudo -u "$0" env $SVC_ENV bash "$STACK" restart "${h[@]}"; fi' "$RUNAS" $go 2>&1); rc=$?
echo "$out" | grep -E "^(started|stopped|save:|stop:)" | sed 's/^/    /' >> "$LOG"
CHECK="${DFI_WATCHDOG_CHECK:-600}"   # stack.sh check waits for EVERY host of the stack; 0 = skip (a private stack running a subset)
if [ "$CHECK" -gt 0 ]; then c=$(asdfi bash "$STACK" check "$CHECK" 2>&1 | tail -n 1); else sleep 5; c="skipped; now DOWN: $(down_hosts | tr '\n' ' ')"; fi
say "restart rc=$rc; check: $c"
exit 0
