#!/usr/bin/env bash
# Apply an update bundle to a Linux server (the Linux side of a release; docs/LINUX_VPS.md "Applying a fix or an update").
#   bash linux/deploy.sh BUNDLE.tar.gz                    check only: what would change
#   bash linux/deploy.sh --apply BUNDLE.tar.gz [host...]  DB backup, save replaced files, stop, unpack, start, wait for READY
#                                                         (hosts given = only those restart, plus their restart groups)
#   bash linux/deploy.sh --rollback DIR                   put the saved files back, remove the added ones, restart everything
# A bundle is a tar.gz whose paths are relative to the install root (made on Windows by linux/make_bundle.ps1 -Kind code):
#   Source/server_host/classes/...  Build/All/test1048.jar  Source/catalog/...  data/dev/dfdata/xml-files/...  linux/...
# Refused: bundles containing Source/server_host/dbgate, accounts, secrets or backups (the server's own state),
# absolute paths or "..".
set -eu
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="${DFI_ROOT:-$(cd "$SELF_DIR/.." && pwd)}"
STACK="$ROOT/linux/stack.sh"
stack() { bash "$STACK" "$@"; }       # via bash: a tar made on Windows does not carry the executable bit
# [audit 3 L1-43] This legacy path now behaves like the deploy_* packages: it takes <root>/deployment_backups/deploy.lock (so the
# watchdog and the other deploys see it for the WHOLE stop/unpack/start), refuses while another deploy script runs, and an --apply or
# --rollback refuses while players are connected (FORCE_CLIENTS=1 overrides; the stack stop saves, but players are kicked).
mkdir -p "$ROOT/deployment_backups"
others() { pgrep -af 'deployment_backups/.*\.sh|apply_classes_update|rollback_classes_update' | grep -v pgrep | grep -v "^$$ " | grep -v " $0" || true; }
clients_now() { grep -ah "frontend report" "$ROOT/data/frontend_host.log" 2>/dev/null | tail -1 | sed -nE 's/.*frontend report: ([0-9]+) client.*/\1/p'; }
guard() { # lock + other-deploy check + no players (called before anything is stopped)
  local o n
  o=$(others); [ -z "$o" ] || { echo "ABORT: another deploy script runs: $(echo "$o" | head -1)" >&2; exit 1; }
  exec 9>"$ROOT/deployment_backups/deploy.lock"
  flock -w 600 9 || { echo "ABORT: deploy.lock is held" >&2; exit 1; }
  n=$(clients_now)
  if [ "$n" != "0" ] && [ "${FORCE_CLIENTS:-0}" != 1 ]; then echo "ABORT: ${n:-?} client(s) connected (last Frontend report) - wait for 0 (linux/wait_clients_then.sh) or FORCE_CLIENTS=1" >&2; exit 1; fi
}
apply=0; rollback=""
case "${1:-}" in
  --apply) apply=1; shift ;;
  --rollback) rollback="${2:?folder}"; shift 2 ;;
esac
if [ -n "$rollback" ]; then
  guard
  stack stop
  [ -f "$rollback/replaced.tar.gz" ] && tar -xzf "$rollback/replaced.tar.gz" -C "$ROOT"
  [ -f "$rollback/new_files.txt" ] && while read -r f; do rm -f "$ROOT/$f"; done < "$rollback/new_files.txt"
  chmod +x "$ROOT"/linux/*.sh 2>/dev/null || true
  stack start 9>&- && stack check 600
  exit $?
fi
bundle="${1:?usage: deploy.sh [--apply] BUNDLE.tar.gz [host...]}"; shift
list=$(tar -tzf "$bundle" | grep -v '/$' | sed 's#^\./##')
if echo "$list" | grep -qE '^Source/server_host/(dbgate|accounts|secrets|backups)(/|$)'; then
  echo "REFUSED: the bundle contains server state (dbgate/accounts/secrets/backups)" >&2; exit 2
fi
if echo "$list" | grep -qE '(^/|(^|/)\.\.(/|$))'; then echo "REFUSED: absolute or .. paths in the bundle" >&2; exit 2; fi
existing=$(mktemp); added=$(mktemp); trap 'rm -f "$existing" "$added"' EXIT
while read -r f; do if [ -e "$ROOT/$f" ]; then echo "$f" >> "$existing"; else echo "$f" >> "$added"; fi; done <<< "$list"
echo "bundle $bundle: $(echo "$list" | wc -l) files ($(wc -l < "$existing") replace, $(wc -l < "$added") new)"
echo "$list" | cut -d/ -f1-3 | sort | uniq -c
[ $apply -eq 1 ] || { echo "(check only - add --apply)"; exit 0; }

stamp=$(date +%Y%m%d_%H%M%S); bk="$ROOT/deployment_backups/${stamp}_deploy"
guard
mkdir -p "$bk"
bash "$ROOT/linux/backup_db.sh"
tar -czf "$bk/replaced.tar.gz" -C "$ROOT" -T "$existing"
cp "$added" "$bk/new_files.txt"
echo "saved $(wc -l < "$existing") replaced file(s) in $bk"
stack stop "$@" 9>&-
tar -xzf "$bundle" -C "$ROOT"
chmod +x "$ROOT"/linux/*.sh 2>/dev/null || true
stack start "$@" 9>&-
if stack check 600; then echo "deployed; rollback: bash $ROOT/linux/deploy.sh --rollback $bk"
else echo "NOT READY after deploy - logs in $ROOT/data; rollback: bash $ROOT/linux/deploy.sh --rollback $bk" >&2; exit 1; fi
