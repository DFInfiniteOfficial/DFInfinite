#!/bin/sh
# Run the worldbuilder's own level converter (SFMainWorldbuilder -makelevel s18, class bqz) in the SANDBOX for evidence,
# keep what it wrote under data\wb\native_makelevel\, then restore every sandbox file it touches from the live tree
# (and the patched level\s18.lvl from data\wb\native_makelevel\keep_s18.lvl). Retries the start-up crash.
# Usage: sh native_makelevel_s18.sh [attempts]
N=${1:-6}
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
D=$DFI_GAME32/data
SB=$D/wb/Data/Dev/dfdata
LV=$D/dev/dfdata
OUT=$D/wb/native_makelevel
mkdir -p $OUT
cp -p $SB/level/s18.lvl $OUT/keep_s18.lvl
TOUCH="level/s18.lvl level/full/s18_full.lvl level/empty/s18_empty.lvl xml-files/server/globalevents/globalevents.xml worldbuilder/processed_terrain_tiles.txt"
for z in bindstones effects guardtowers portals spawnpoints vendors sound_emitters; do TOUCH="$TOUCH xml-files/zones/dynamic_objects_$z.xml"; done
touch $OUT/.start
i=1
ok=0
while [ $i -le $N ]; do
  cmd //c "$(dfi_win "$DFI_SERVER_TOOLS32/wb_autoload/RunWbAutoLoad.bat") -startwait 9999 -debug INFO -makelevel s18"
  if [ $SB/level/full/s18_full.lvl -nt $OUT/.start ] || grep -q "Done Level Preprocessing\|LevelConverter" $D/worldbuilder_1.log; then ok=1; break; fi
  echo "attempt $i: no output (start-up crash?)"
  i=$((i + 1))
  sleep 20
done
cp $D/worldbuilder_1.log $OUT/worldbuilder_makelevel.log
cp $D/worldbuilder_autoload_console.log $OUT/console_makelevel.log
for f in $TOUCH; do
  if [ -f $SB/$f ] && [ $SB/$f -nt $OUT/.start ]; then
    mkdir -p $OUT/$(dirname $f); cp -p $SB/$f $OUT/$f; echo "native wrote $f"
  fi
  if [ -f $LV/$f ]; then cp -p $LV/$f $SB/$f; elif [ -f $SB/$f ] && [ $SB/$f -nt $OUT/.start ]; then rm -f $SB/$f; fi
done
cp -p $OUT/keep_s18.lvl $SB/level/s18.lvl
echo "ok=$ok attempts=$i"
