#!/bin/bash
# run on the VPS as dfi: bash run_vps.sh <script> <log>   (password in <root>/arena/tests/.pw)
# [arena rev 2] ARENA_ROOT (default /opt/dfi-arena; the staging copy: /opt/dfi-arena-staging) and ARENA_PORT (22000 / 23000)
A=${ARENA_ROOT:-/opt/dfi-arena}; J=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin/java | head -1)
cd $A/data/dev
$J -Xmx768m -Dfile.encoding=Cp1252 -Ddfhost.proxy.catalogDir=$A/Source/catalog -Darenatest.data=$A/data/dev/dfdata -Darenatest.catalog=$A/Source/catalog \
  -Darenatest.bin=$A/Build/All/Bin -Darenatest.password="$(cat $A/arena/tests/.pw)" -Darenatest.accounts=$A/Source/server_host/accounts/accounts.properties \
  -cp "$A/arena/tests/classes:$A/Source/server_host/classes_arena:$A/Source/server_host/classes:$A/Source/tools/quest_check/xstream_jvm_shadow/classes:$A/Build/All/test1048.jar" \
  dfhost.frontend.ArenaTest --port ${ARENA_PORT:-22000} --config $A/data/arena_mode.properties --script "$1" > "$2" 2>&1
echo "exit $?"
