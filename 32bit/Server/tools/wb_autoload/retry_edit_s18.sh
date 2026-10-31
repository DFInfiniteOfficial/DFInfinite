#!/bin/sh
# Retry the scripted s18 edit (WbAutoLoad) until one run gets past the native start-up (the SFRenderModule
# access violation after "Could not load this file: xml-files/shaders/*.teq" hit 14 of 15 starts on 2026-10-21 15:16-15:35).
# Starts from the unedited tile (data\wb\s18_lvl.xml.before-example-edit). If every attempt crashes, the hand-made
# equivalent edit (same move, same added object, guid 10001 = what the editor's allocator returned at 15:21) is put back.
# Usage: sh retry_edit_s18.sh [attempts] [handmade-edit.xml]
N=${1:-20}
HAND=$2
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
D=$DFI_GAME32/data
T=$D/wb/Data/Dev/dfdata/xml-files/objectspace/built_tiles/s18/s18_lvl.xml
cp $D/wb/s18_lvl.xml.before-example-edit $T
i=1
while [ $i -le $N ]; do
  cmd //c "$(dfi_win "$DFI_SERVER_TOOLS32/wb_autoload/RunWbAutoLoad.bat") -autoload $(dfi_win "$T") -move 50662 101 6 0 4 -add 50662 xml/prop/all/all_hay_pile001.xml 2708 252.1 -1640 0.5 -autosave -autoquit -delay 90 -debug INFO"
  if grep -q "Save Worlddata requested" $D/worldbuilder_autoload_console.log; then
    cp $D/worldbuilder_autoload_console.log $D/worldbuilder_autoload_edit_ok.log
    cp $D/worldbuilder_1.log $D/worldbuilder_attempt14_autoedit_ok.log
    echo "attempt $i: editor ran, edit saved"
    exit 0
  fi
  echo "attempt $i: crashed at start"
  i=$((i + 1))
  sleep 20
done
echo "gave up after $N attempts"
if [ -n "$HAND" ]; then cp "$HAND" $T; echo "hand-made edit restored to $T"; fi
exit 1
