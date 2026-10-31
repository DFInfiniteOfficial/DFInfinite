#!/bin/bash
# [tester token 2026-10-24, notes/tester_token.md] Headless cases for the Tester's Token on the PRIVATE stack (tokentest_stack.sh, 56xxx +
# client 22520; never the live stack, never a game client). Needs: infra running. Each case prints the TesterTokenTest transcript lines
# that matter; the verdict is the last "ALL PASS" / "FAILURE(S)" line. GL log: data/dfhost_gl300_tokentest.log ([testertoken] lines).
#   tokentest_cases.sh protect   new character: has 1 token; drop, bank deposit, vendor sale refused; death -> not in the corpse, still on the body
#   tokentest_cases.sh use       new character: use -> maxed + 1,000,000 in the bank + token gone; the used token's GUID again -> nothing;
#                                two GM-given tokens, each spammed (12 in a burst; 10 x 250 ms) -> exactly one USED each; relog -> saved
#                                record: bank 3,000,000, 0 tokens
#   tokentest_cases.sh gm        GM command: !testertoken <own name> gives one; status line
#   tokentest_cases.sh off       giveNew=false in the stack's properties file -> a new character gets NO token; back to true
#   tokentest_cases.sh fail      the gold never arrives (test switch testNoGold) -> token kept, ledger FAILED; then a normal use works
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
DFHW=$(dfi_win "$DFI_DFHOST" | tr '\\' /)
T=$(dirname "$0")/tokentest_stack.sh
DB=$DFHW/dbgate_tokentest
CLIENT() { bash "$T" client "$@" 2>&1 | grep --line-buffered -E "step |PASS|FAIL|TOKENS|CHAT|USE|DB |CORPSE|DROP|BANK|SELL|GRABBED|ALL PASS|FAILURE|logged in|LOGIN" ; }
case $1 in
  protect)
    CLIENT --steps "tokens:1,drop,tokens:1,tp:3569.05,226.77,-2664.04,bankput,tokens:1,sell,tokens:1,equip:r_Wood Axe:1,suicide,release,respawn,tp:3515,226.5,-2697,corpse,tokens:1" ;;
  use)
    CLIENT --steps "tokens:1,say:!attributes show,grab:Attributes of ([A-Za-z ]+):,use,expect:is working,wait:12,expect:maxed out,expect:1;000;000 gold is in your bank,tokens:0,\
say:!attributes show,expect:Strength 100,reuse,expectno:is working,tokens:0,\
say:!testertoken \$1,expect:Gave a Tester's Token,wait:3,tokens:1,spam:12,wait:6,tokens:0,\
say:!testertoken \$1,expect:Gave a Tester's Token,wait:3,tokens:1,spamslow:10,wait:6,tokens:0,reuse,expectno:is working,\
relog:75,tokens:0,db:3000000;0" ;;
  gm)
    CLIENT --steps "tokens:1,say:!testertoken,expect:new characters get one: true,say:!attributes show,grab:Attributes of ([A-Za-z ]+):,say:!testertoken \$1,expect:Gave a,wait:3,tokens:2,say:!testertoken Nobody Here,expect:No player" ;;
  off)
    printf 'giveNew=false\n' > $DB/tester_token.properties
    echo "giveNew=false written; waiting 15 s for the GL to re-read it"; sleep 15
    CLIENT --steps "tokens:0,say:!testertoken,expect:new characters get one: false"
    printf 'giveNew=true\n' > $DB/tester_token.properties
    echo "giveNew=true written; waiting 15 s"; sleep 15
    CLIENT --steps "tokens:1" ;;
  fail)
    # the gold never arrives (TEST switch testNoGold): after 15 s the token is KEPT, ledger FAILED, the player is told; then it works normally
    # one client: use (fails, token kept) ... the switch is removed meanwhile ... the SAME token again -> works
    printf 'testNoGold=true\n' > $DB/tester_token.properties
    echo "testNoGold=true written; waiting 15 s"; sleep 15
    ( sleep 40; printf 'giveNew=true\n' > $DB/tester_token.properties; echo "testNoGold removed (client is waiting)" ) &
    CLIENT --steps "tokens:1,use,wait:16,expect:was NOT used up,tokens:1,wait:35,use,wait:6,expect:maxed out,tokens:0"
    wait ;;
  *) echo "usage: $0 protect|use|gm|off|fail" ;;
esac
