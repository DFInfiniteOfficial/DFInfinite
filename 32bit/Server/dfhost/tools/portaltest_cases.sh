#!/bin/bash
# [dungeon portals 2026-10-23, notes/dungeon_portals.md] Headless portal-channel cases against the private portal stack
# (portaltest_stack.sh infra, Frontend 21840; the GL with the default dfhost.portal.channelSeconds = 20). One fresh
# character per case (the simulated client cannot continue after a system teleport). Logs:
# data/portaltest_<tag>_<case>.log; summary on stdout.
#   portaltest_cases.sh <tag> [case ...]      tag = before | after | anything; no case = all
# Client class path: $PORTAL_CLIENT_CP (a scratch build holding dfhost.frontend.PortalTest); Frontend port $PORTAL_PORT (21840).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
G32W=$(dfi_win "$DFI_GAME32" | tr '\\' /)
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
TOOLSW=$(dfi_win "$DFI_SERVER_TOOLS32" | tr '\\' /)
JDK8=$(dfi_jdk8); [ -n "$JDK8" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
TAG=${1:-run}; shift
CP="${PORTAL_CLIENT_CP:-$DFHW/portal_scratch/classes;$TOOLSW/quest_check/xstream_jvm_shadow/classes;$G32W/Build/All/test1048.jar}"
JAVA="$JDK8/bin/java.exe"
NB=2509,223,-2761            # 3.1 m from the Northern Broadherne entrance (2506.8, 222.4, -2763.1)
NBX=2650.6,-2014.9,-2540.7   # 2.2 m from its exit inside s19_dungeon1 (2649.1, -2015.4, -2542.2)
declare -A CASES=(
  # F -> 20 s channel -> teleport (nothing before 20 s)
  [channel_enter]="tp:$NB,use,expectline:start 20,wait:14,count:0,wait:9,count:1,expect:in,expectline:done"
  # a hit 6 s into the channel interrupts it, no teleport (wait 125 s first: the game's 120 s spawn protection)
  [channel_hit]="wait:125,tp:$NB,attacker,use,wait:3,hit,hit,expectline:cancel damage,wait:20,count:0"
  # moving 3 m interrupts
  [channel_move]="tp:$NB,use,wait:3,step:3,expectline:cancel moved,wait:20,count:0"
  # drawing a weapon interrupts
  [channel_draw]="tp:$NB,use,wait:3,wield,expectline:cancel,wait:20,count:0"
  # armed: the game's own use rule refuses at the start (no channel)
  [armed_start]="tp:$NB,wield,use,wait:22,count:0"
  # F again on the same portal does not restart the channel
  [f_again]="tp:$NB,use,wait:8,use,wait:12,count:1,expect:in"
  # exit inside the dungeon: same channel
  [exit_channel]="tp:$NBX,use,expectline:start,wait:23,count:1,expect:out"
  # walking onto the portal does nothing
  [walk_in]="tp:2506.8,222.9,-2763.1,wait:25,count:0"
  # the owner's GM teleport target at Ubelenfau: nothing until F, then the channel
  # Ahu Ishtra: its data arrival spots lie under the dungeon floor - the corrected spot must come out (run it a few times)
  [ahu_arrival]="tp:-1620,352,-4705,use,wait:23,count:1,expect:in,pos"
  [ubelenfau_owner_spot]="tp:-1342,435,-620,wait:5,count:0,use,wait:23,count:1,expect:in"
)
ORDER="ahu_arrival channel_enter channel_move channel_draw armed_start f_again exit_channel walk_in ubelenfau_owner_spot channel_hit"
[ $# -gt 0 ] && ORDER="$*"
cd $DFI_GAME32 || exit 1
for k in $ORDER; do
  log="data/portaltest_${TAG}_${k}.log"
  "$JAVA" -Ddfhost.portaltest=1 -cp "$CP" dfhost.frontend.PortalTest --port "${PORTAL_PORT:-21840}" --account "pt${TAG:0:3}${k:0:6}$((RANDOM % 1000))" --steps "${CASES[$k]}" > "$log" 2>&1
  rc=$?
  res=$(grep -a "===== end" "$log" | sed 's/.*end; //')
  printf '%-22s rc=%d %s | %s\n' "$k" "$rc" "${res:-NO END}" "$(grep -a 'TELEPORTED: 11035\|PORTAL LINE\|FAIL\|HIT' "$log" | grep -v '===== end' | sed 's/.*\] //' | cut -c1-90 | tr '\n' ';' | cut -c1-400)"
done
