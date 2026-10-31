#!/bin/bash
# [multi-character 2026-10-23] MultiCharTest --phase gldown on the multichar stack (multichar_stack.sh keep/infra first, with
# MULTICHAR_FE_OPTS=-Ddfhost.createTimeoutMs=15000): kills the gld, then the GL, when the test asks (flag files in the dbgate dir).
#   multichar_gldown.sh [classesDir]
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
cd $DFI_DFHOST || exit 1
CLASSES="${1:-$DFHW/classes}"
DB=$DFI_DFHOST/dbgate_multichar
rm -f $DB/kill_gld_now $DB/kill_gl_now $DB/gld_killed $DB/gl_killed
killjvm() { # log-name fragment
  for pid in $(wmic process where "name='java.exe' and commandline like '%dfhost.multichar=1%' and commandline like '%$1%'" get processid 2>/dev/null | grep -o "[0-9]\+"); do
    MSYS_NO_PATHCONV=1 taskkill /PID $pid /F >/dev/null 2>&1 && echo "killed $1 pid $pid"
  done
}
(
  for i in $(seq 1 600); do [ -f $DB/kill_gld_now ] && break; sleep 0.5; done
  killjvm dfhost_gld_multichar.log; touch $DB/gld_killed
  for i in $(seq 1 600); do [ -f $DB/kill_gl_now ] && break; sleep 0.5; done
  killjvm dfhost_gl300_multichar.log; touch $DB/gl_killed
) &
bash tools/multichar_stack.sh e2e "$CLASSES" --phase gldown
wait
