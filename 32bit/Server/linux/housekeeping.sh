#!/usr/bin/env bash
# [audit 3, W1-B L1-32 + W1-C L1-38] Daily housekeeping of ONE stack root: nothing here touches a running process or the database
# tables; every deletion is old logs / old diagnostics.
#   * dbgate: events.log (append-only audit log) over DFI_EVENTS_MAX_MB -> gzip copy into data/events_archive/, then truncated
#     in place (copytruncate: the gate keeps its append handle); *.torn-* / *.tmp.stale-* files older than DFI_TORN_DAYS are MOVED to
#     dbgate/recovery/ (kept DFI_RECOVERY_DAYS, then deleted) - the backups skip events.log and recovery/.
#   * GC logs data/gc_*.log* older than DFI_GC_DAYS (7) are deleted.
#   * data/watchdog.log over DFI_LOG_MAX_MB (20) -> gzip into data/logs_archive/, truncated; keeps the newest 5 archives.
#   * data/logs/<run folders> over DFI_LOGS_MAX_MB (3072) in total -> the oldest are removed (the newest 3 always stay).
#   linux/housekeeping.sh [--dry-run]
# cron (as the dfi user, once per stack root):
#   17 4 * * * DFI_ROOT=/opt/dfi /opt/dfi/linux/housekeeping.sh >> /opt/dfi/data/housekeeping.log 2>&1
set -u
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
HERE="$ROOT/Source/server_host"; DATA="$ROOT/data"; DB="$HERE/dbgate"
DRY=0; [ "${1:-}" = "--dry-run" ] && DRY=1
EVENTS_MAX_MB="${DFI_EVENTS_MAX_MB:-50}"; TORN_DAYS="${DFI_TORN_DAYS:-2}"; RECOVERY_DAYS="${DFI_RECOVERY_DAYS:-30}"
GC_DAYS="${DFI_GC_DAYS:-7}"; LOG_MAX_MB="${DFI_LOG_MAX_MB:-20}"; LOGS_MAX_MB="${DFI_LOGS_MAX_MB:-3072}"
say() { echo "$(date -u '+%F %T') housekeeping[$(basename "$ROOT")]: $*$([ "$DRY" = 1 ] && echo ' [dry-run]')"; }
do_() { if [ "$DRY" = 1 ]; then say "would: $*"; else "$@"; fi; }
size_mb() { local b; b=$(stat -c %s "$1" 2>/dev/null || echo 0); echo $(( b / 1048576 )); }

rotate_copytruncate() { # file archive-dir keep
  local f=$1 dir=$2 keep=$3 base stamp
  base=$(basename "$f"); stamp=$(date +%Y%m%d_%H%M%S)
  say "rotating $f ($(size_mb "$f") MB) -> $dir/${base}_$stamp.gz"
  [ "$DRY" = 1 ] && return 0
  mkdir -p "$dir" && gzip -c "$f" > "$dir/${base}_$stamp.gz" && gzip -t "$dir/${base}_$stamp.gz" && : > "$f" || { say "WARNING: rotation of $f failed - file left as it is"; return 0; }
  ls -1 "$dir/${base}_"*.gz 2>/dev/null | sort -r | tail -n +$((keep + 1)) | while read -r o; do rm -f "$o"; say "pruned $(basename "$o")"; done
}

# --- dbgate events.log
if [ -f "$DB/events.log" ] && [ "$(size_mb "$DB/events.log")" -ge "$EVENTS_MAX_MB" ]; then rotate_copytruncate "$DB/events.log" "$DATA/events_archive" 20; fi
# --- torn / stale-temp files -> dbgate/recovery
if [ -d "$DB" ]; then
  find "$DB" -path "$DB/recovery" -prune -o -type f \( -name '*.torn-*' -o -name '*.tmp.stale-*' \) -mtime +"$((TORN_DAYS > 0 ? TORN_DAYS - 1 : 0))" -print 2>/dev/null |
  while read -r f; do
    rel=${f#"$DB/"}
    say "moving $rel -> recovery/"
    if [ "$DRY" != 1 ]; then mkdir -p "$DB/recovery" && mv -n "$f" "$DB/recovery/$(echo "$rel" | tr '/' '_')"; fi
  done
  if [ -d "$DB/recovery" ]; then
    find "$DB/recovery" -type f -mtime +"$RECOVERY_DAYS" -print 2>/dev/null | while read -r f; do say "deleting old recovery file $(basename "$f")"; do_ rm -f "$f"; done
  fi
fi
# --- GC logs
find "$DATA" -maxdepth 1 -type f -name 'gc_*.log*' -mtime +"$GC_DAYS" -print 2>/dev/null | while read -r f; do say "deleting old GC log $(basename "$f")"; do_ rm -f "$f"; done
# --- watchdog.log
if [ -f "$DATA/watchdog.log" ] && [ "$(size_mb "$DATA/watchdog.log")" -ge "$LOG_MAX_MB" ]; then rotate_copytruncate "$DATA/watchdog.log" "$DATA/logs_archive" 5; fi
# --- run folders by total size
if [ -d "$DATA/logs" ]; then
  total=$(du -sm "$DATA/logs" 2>/dev/null | cut -f1)
  if [ "${total:-0}" -gt "$LOGS_MAX_MB" ]; then
    say "data/logs is ${total} MB (> $LOGS_MAX_MB): removing the oldest run folders"
    ls -1d "$DATA"/logs/*/ 2>/dev/null | sort | head -n -3 | while read -r d; do
      [ "$(du -sm "$DATA/logs" | cut -f1)" -le "$LOGS_MAX_MB" ] && break
      say "removing $(basename "$d")"; do_ rm -rf "$d"
      [ "$DRY" = 1 ] && break
    done
  fi
fi
exit 0
