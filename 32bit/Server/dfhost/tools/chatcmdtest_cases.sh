#!/bin/bash
# [chat commands 2026-10-23, notes/chat_commands.md] Headless test cases for !gmhelp / attributes on the PRIVATE chatcmd stack
# (chatcmdtest_stack.sh, ports 29xxx + client 22300; never the live stack, never a real client). Needs: fresh + infra running.
#   chatcmdtest_cases.sh basic      GM account: help, show, set, max, min, clamps, errors, unknown player
#   chatcmdtest_cases.sh perms      tiers Player 0 / Support 1 / GM 15 / Admin 16; player channels work at level 0; /citybuild by clan rank only
#   chatcmdtest_cases.sh other      two GMs online: gm sets the other's attributes (the other sees the notice and the values)
#   chatcmdtest_cases.sh persist    set, relog (70 s save wait), show; then restart-game, relog, show
# Each case prints the ChatCmdTest transcript tail; the verdict is the last "ALL PASS" / "FAILURE(S)" line.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
T=$(dirname "$0")/chatcmdtest_stack.sh
CLIENT() { bash "$T" client "$@" 2>&1 | grep --line-buffered -E "step |SAY |CHAT |PASS|FAIL|GRABBED|NOTE|ALL PASS|FAILURE|logged in|CREATE .*r_Gold" ; }
what=$1
case $what in
  basic)
    CLIENT --account gmbasic --steps "\
say:!gmhelp,expect:/attributes,expect:/gmhelp,expect:/citybuild,expect:/gmcitybuild,expectno:!attributes,\
say:!gmhelp attributes,expect:Same effect,expect:Needs GM or higher,\
say:!attributes,expect:Attributes of,expect:Strength 20,expect:Health,\
say:!attributes show,expect:Willpower,\
say:!attributes 77,expect:set to 77,expect:Strength 77; Dexterity 77,\
say:!attributes max,expect:their maximum,\
say:!attributes min,expect:their minimum,\
say:!attributes 12.5,expect:Strength 12.5,\
say:!attributes abc,expect:is not a number,\
say:!attributes -5,expect:limited,expect:Strength 0; Dexterity 0,expect:Willpower -5,\
say:!attributes 1e99,expect:ordinary number,\
say:!attributes 9999,expect:limited,\
say:!attributes 50 Nobody Here,expect:No player,\
say:!attributes 63,expect:Strength 63" ;;
  perms)
    # PLAYER (0): no staff command exists; every player-level channel still works (recall buttons' !recall lines, City building panel / /citybuild)
    CLIENT --account lowbie --steps "say:!gmhelp,expect:unknown command: gmhelp,expectno:Needs,say:!attributes 99,expect:unknown command: attributes,expectno:Needs,say:!gmcitybuild rank 5 clan X,expect:unknown command: gmcitybuild,say:!recall status,expect:[recall] status,say:!citybuild,expect:not in a clan,say:!citybuild rank Sergeant,expect:not in a clan"
    # SUPPORT (1): the listing shows only what Support may use (nothing of ours yet); staff commands of GM say what they need
    CLIENT --account support --steps "say:!gmhelp,expect:Staff chat commands for Support,expectno:/attributes,expectno:/gmcitybuild,say:!attributes 5,expect:Needs GM,expectno:unknown command,say:!gmcitybuild rank 5 clan X,expect:Needs GM"
    # GM (15): /attributes on self and others, /gmcitybuild (staff tool for other clans)
    CLIENT --account gmtier --steps "say:!gmhelp,expect:/attributes,expect:/gmcitybuild,expect:GM or higher,say:!attributes 40,expect:Strength 40,say:!attributes show Somebody Else,expect:No player,say:!gmcitybuild rank Sergeant clan Test Clan,expect:City building in Test Clan,say:!gmcitybuild rank Sergeant,expect:Usage"
    # clan features follow the clan rank only: an Admin (16) typing the PLAYER command gets no staff power
    CLIENT --account adminclan --steps "say:!citybuild,expect:not in a clan,say:!citybuild rank Sergeant,expect:not in a clan,say:!citybuild rank Sergeant clan Test Clan,expect:your own clan,expectno:City building in Test Clan" ;;
  other)
    # B logs in first and waits; A (level 16 = above MASTER) sets B's attributes by name
    LOGB=/tmp/chatcmd_other_b.log
    ( CLIENT --account gmother_b --steps "say:!attributes show,wait:50,expect:set your attributes,say:!attributes,expect:Strength 33" > $LOGB ) &
    sleep 25
    NAME=$(grep -o "Attributes of [A-Za-z' ]*:" $LOGB | head -1 | sed 's/Attributes of //; s/:$//')
    echo "B is: $NAME"
    CLIENT --account gmother_a --steps "say:!attributes 33 $NAME,expect:Attributes of $NAME set to 33,expect:Strength 33,say:!attributes show $NAME,expect:Strength 33,say:!attributes 33 $(echo $NAME | tr a-z A-Z),expect:set to 33"
    wait
    echo "--- B's transcript"; cat $LOGB ;;
  tiers)
    # The SERVER gates (SFPlayerAccessLevelType patched by AccessGatePatch -> DfAccessGate, command_levels.txt): raw game command messages from accounts of each
    # tier; allowed = no "[accessgate] ... refused" line for it in the GL log, refused = exactly that line. FO 19 gm_list_players (Support), 4 teleport to player
    # (Support), 2 god mode (GM), 7 flag 0 kick (GM) / flag 1 ban (Admin); lgn 10 revive (Support), lgn 1 = another ACTION command (Admin).
    GL=$DFI_GAME32/data/dfhost_gl300_chatcmdtest.log
    TF=0
    gate() { # label account steps ; then expectation lines "allow:FO" / "deny:text" are checked by gate_check
      n=$(wc -l < $GL); CLIENT --account "$2" --steps "$3" | grep -E "ALL PASS|FAILURE"; sleep 1; tail -n +$((n+1)) $GL | grep "\[accessgate\]" > /tmp/gate_$1.txt
      echo "--- $1 gate lines:"; cat /tmp/gate_$1.txt; }
    chk() { # label pattern yes|no
      if grep -q -- "$2" /tmp/gate_$1.txt; then r=yes; else r=no; fi
      if [ "$r" = "$3" ]; then echo "PASS $1: '$2' refused=$r"; else echo "FAIL $1: '$2' refused=$r (expected $3)"; TF=$((TF+1)); fi; }
    gate player lowbie "gnw:19;0;,gnw:4;0;Nobody Here,lgn:10"
    chk player "FO 19 .*refused at level 0 (needs 1)" yes
    chk player "FO 4 .*refused at level 0 (needs 1)" yes
    chk player "action command 10 refused at level 0 (needs 1)" yes
    gate support support "gnw:19;0;,gnw:4;0;Nobody Here,gnw:6;0;1;2;3,gnw:31;0;Some Clan,gnw:42;0;Nobody Here,gnw:2;1;,gnw:24;0;Nobody Here,gnw:30;0;hello,lgn:10,lgn:1"
    CLIENT --account support --steps "say:!give r_Gold Nobody Here,expect:Needs GM,say:!gmunstuck Nobody Here,expect:No player,say:!attributes 5,expect:Needs GM" | grep -E "FAIL|ALL PASS"
    chk support "FO 19 " no
    chk support "FO 4 " no
    chk support "FO 6 " no
    chk support "FO 31 " no
    chk support "FO 42 " no
    chk support "action command 10 " no
    chk support "FO 2+ .*refused at level 1 (needs 15)" yes
    chk support "FO 24 .*refused at level 1 (needs 15)" yes
    chk support "FO 30 .*refused at level 1 (needs 15)" yes
    chk support "action command 1 refused at level 1 (needs 16)" yes
    gate gm gmtier "gnw:19;0;,gnw:4;0;Nobody Here,gnw:2;1;,gnw:24;0;Nobody Here,gnw:30;0;hello,gnw:7;0;Nobody Here;x,gnw:7;1;Nobody Here;x,lgn:10,lgn:1"
    CLIENT --account gmtier --steps "say:!give r_Gold:5 Nobody Here,expect:No player,say:!attributes show,grab:Attributes of ([A-Za-z ]+):,say:!give \"*sword:2\" $1,expect:add --all,say:!give r_Gold:5000 $1,expect:Quantity must be,say:!give r_Nothing $1,expect:There is no item,say:!give r_Gold:abc $1,expect:not a quantity" | grep -E "FAIL|ALL PASS"
    chk gm "FO 19 " no
    chk gm "FO 2 " no
    chk gm "FO 24 " no
    chk gm "FO 30 " no
        chk gm "FO 7+ .*refused at level 15 (needs 16)" yes
    chk gm "FO 7 \[gm_kick\] refused" no
    chk gm "action command 10 " no
    chk gm "action command 1 refused at level 15 (needs 16)" yes
    gate admin adminclan "gnw:7;1;Nobody Here;x,lgn:1,lgn:10"
    chk admin "refused" no
    echo "tiers: $TF failure(s)" ;;
  give)
    # /give into another player's backpack: B waits; A gives; B's client log shows the new item (CREATE of r_Gold) and a notice line
    LOGB=/tmp/chatcmd_give_b.log
    ( CLIENT --account givetarget_b --steps "say:!attributes show,wait:45,expect:gave you" > $LOGB ) &
    sleep 25
    NAME=$(grep -o "Attributes of [A-Za-z' ]*:" $LOGB | head -1 | sed 's/Attributes of //; s/:$//')
    echo "B is: $NAME"
    CLIENT --account givegiver_a --steps "say:!give r_Gold:7 $NAME,expect:Gave 7 x r_Gold to $NAME,say:!give r_Gold:7 $NAME --all,expect:Gave,say:!give *Gold:1 $NAME,expect:add --all"
    wait
    echo "--- B's transcript"; cat $LOGB ;;
  persist)
    CLIENT --account gmpersist --steps "say:!attributes 61,expect:Strength 61,relog,say:!attributes show,expect:Strength 61; Dexterity 61,echo:now restart the game hosts and run: persist2" ;;
  persist2)
    CLIENT --account gmpersist --character ${2:?character id} --steps "say:!attributes show,expect:Strength 61; Dexterity 61" ;;
  *) echo "usage: $0 basic|perms|other|persist|persist2 <M>"; exit 2 ;;
esac
