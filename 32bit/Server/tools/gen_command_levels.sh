#!/bin/bash
# Regenerate the built-in DEFAULT table in Source/override_ui/src/DfCommandLevels.java from the master file command_levels.txt.
#   bash 32bit/Server/tools/gen_command_levels.sh
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
cd "$DFI_CLIENT32_SRC/override_ui" || exit 1
J=src/DfCommandLevels.java
{
  sed -n '1,/\/\/GENERATED-BEGIN/p' $J
  echo '    static final String DEFAULT = ""'
  grep -v '^\s*#' command_levels.txt | grep '=' | sed 's/[\\"]//g; s/^\s*//; s/\s*$//' | while read -r l; do echo "        + \"$l\n\""; done
  echo '        ;'
  sed -n '/\/\/GENERATED-END/,$p' $J
} > $J.new && mv $J.new $J
echo "DEFAULT regenerated: $(grep -c '^        + "' $J) entries"
