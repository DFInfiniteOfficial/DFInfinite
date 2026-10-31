#!/bin/bash
# Party system cases (Source/notes/party_impl.md) for tools/partytest_stack.sh (Frontend 22500). Each case logs in fresh characters.
#   partytest_cases.sh core | ctx | life | info | dots | lead | vanilla  (one per run; info needs the probe build, see party_impl.md 5)
# Output: data/partytest_<case>.log; the last line says ALL PASS or N FAILURE(S).
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
cd "$(dirname "$0")" || exit 1
run() { bash partytest_stack.sh client --steps "$2" > $DFI_GAME32/data/partytest_$1.log 2>&1; echo "$1: rc=$? $(grep -a 'end;' $DFI_GAME32/data/partytest_$1.log)"; }
case $1 in
  core) # /partycreate, /invite (decline, accept), member list + names + health, member invites, party / area / whisper chat, waypoint, leave
    run core "A:login,B:login,C:login,wait:3,\
A:create,A:expect:CREATE .* type 97,\
A:invite:B,B:expect:giv/18179,B:decline,A:expect:PARTY_DECLINED_INVITATION,\
A:invite:B,B:accept,wait:3,A:expect:PARTY_ACCEPTED_INVITATION,A:expect:dng\{aGI=1; TZ=2,B:expect:CREATE .* type 97,B:expect:MEMBER Lh=1 .*tj1=,B:expect:health=,\
B:invite:C,C:accept,wait:3,B:expect:PARTY_ACCEPTED_INVITATION,A:expect:dng\{aGI=1; TZ=3,\
C:psay:party line from C,A:expect:party line from C,B:expect:party line from C,\
A:say:area line from A,B:expect:area line from A,C:expect:area line from A,\
A:tell:C:whisper from A,C:expect:whisper from A,B:expectno:whisper from A,\
A:waypoint,wait:2,B:expect:UPDATE .* type 97 .*gne.*blw=\[,C:expect:UPDATE .* type 97 .*gne.*blw=\[,\
B:waypointremove,wait:2,A:expect:gne\{tj=1; ftF=39; blw=null,\
B:leave,wait:2,A:expect:dng\{aGI=4; TZ=2,B:psay:after leave,A:expectno:after leave,C:expectno:after leave" ;;
  ctx) # right-click a player: menu offers INVITE_TO_PARTY (4); the command creates the party on the fly and invites
    run ctx "A:login,B:login,C:login,wait:3,A:menu:B,A:expect:jxs.*jTQ=\[4,\
A:ctxinvite:B,wait:3,B:expect:giv/18179,B:accept,wait:3,A:expect:PARTY_ACCEPTED_INVITATION,B:psay:ctx party line,A:expect:ctx party line,\
A:ctxinvite:C,wait:2,C:accept,wait:3,C:expect:dng\{aGI=1; TZ=2" ;;
  life) # a dropped member leaves when the logout completes (~40 s parking); relog = not in a party any more (1048 behaviour); a new party works
    run life "A:login,B:login,C:login,wait:3,A:create,A:invite:B,B:accept,B:invite:C,C:accept,wait:3,\
C:quit,wait:50,A:expect:dng\{aGI=4; TZ=3,B:expect:dng\{aGI=4; TZ=3,\
A:relog,wait:50,B:expect:dng\{aGI=4; TZ=1,A:expectno:CREATE .* type 97,\
B:leave,A:create,A:invite:B,B:accept,wait:3,B:expect:CREATE .* type 97,A:psay:new party works,B:expect:new party works" ;;
  info) # DfPartyInfo (the API for map dots) through the scratch-only !partyinfo probe
    run info "A:login,B:login,C:login,wait:3,A:say:!partyinfo,A:expect:key=null size=0 members=0,\
A:create,A:invite:B,B:accept,wait:3,A:say:!partyinfo,A:expect:size=2 members=2,B:say:!partyinfo,B:expect:size=2 members=2,\
C:say:!partyinfo,C:expect:key=null,B:leave,wait:2,A:say:!partyinfo,A:expect:size=1 members=1,B:say:!partyinfo,B:expect:key=null" ;;
  dots) # map dots (DfMapShare, needs its classes: PARTYTEST_CLASSES="<party_scratch>;<mapdots_scratch>"): party mates get each other as "p", others do not
    run dots "A:login,B:login,C:login,wait:6,A:expectno:mapdots.* p @B ,A:create,A:invite:B,B:accept,wait:8,A:expect:mapdots.* p @B ,B:expect:mapdots.* p @A ,C:expectno:mapdots.* p @A ,C:expectno:mapdots.* p @B ,B:leave,wait:8,A:expect:mapdots.*- @B" ;;
  lead) # leader + kick (party_impl.md 8): creator leads, only the leader kicks / promotes, kick = leave path + line, re-invite,
        # promote, leader leaves -> longest-standing member, leader logs out -> handover; map dots follow the kick
    run lead "A:login,B:login,C:login,wait:3,A:create,A:invite:B,B:accept,A:invite:C,C:accept,wait:6,B:expect:\[party\] leader %A,C:expect:\[party\] leader %A,A:expect:mapdots.* p @C ,B:kick:C,B:expect:Only the party leader,wait:2,A:expectno:dng\{aGI=4,A:say:!partyleader,A:expect:Party: .*%A \(leader\),A:kick:C,wait:3,C:expect:You were removed from the party by %A,A:expect:dng\{aGI=4; TZ=3,B:expect:%C was removed from the party by %A,C:expect:\[party\] none,wait:4,A:expect:mapdots.*- @C,C:psay:after kick,A:expectno:after kick,A:invite:C,C:accept,wait:3,A:expect:dng\{aGI=1; TZ=4,C:expect:\[party\] leader %A,A:leader:B,wait:3,B:expect:You are now the party leader,C:expect:%B is now the party leader,C:expect:\[party\] leader %B,A:kick:C,A:expect:Only the party leader \(%B\),B:leave,wait:3,A:expect:You are now the party leader \(the leader left\),C:expect:\[party\] leader %A,A:quit,wait:55,C:expect:You are now the party leader \(the leader left\)" ;;
  vanilla) # the game's own party markers (map_sharing.md 7): a member's position (composite property 5) reaches another member
        # only when both share; names / health always. Needs the ggl override + DfMapShare (PARTYTEST_CLASSES=<vanillamarker_scratch>).
    run vanilla "A:login,B:login,C:login,wait:10,B:say:!mapshare off,wait:3,B:expect:Position sharing is OFF,A:create,A:invite:B,B:accept,wait:4,A:expect:MEMBER Lh=2 .*tj1=,A:expectno:MEMBER Lh=2 .*tj5 pos,B:expect:MEMBER Lh=1 .*tj1=,B:expectno:MEMBER Lh=1 .*tj5 pos,A:invite:C,C:accept,wait:4,A:expect:MEMBER Lh=3 .*tj5 pos,C:expect:MEMBER Lh=1 .*tj5 pos,C:expectno:MEMBER Lh=2 .*tj5 pos,B:expect:MEMBER Lh=3 .*tj1=,B:expectno:MEMBER Lh=3 .*tj5 pos" ;;
  *) echo "usage: $0 core|ctx|life|info|dots|lead|vanilla"; exit 2 ;;
esac
