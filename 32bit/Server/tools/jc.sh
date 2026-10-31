#!/bin/bash
# usage: jc.sh <outdir> <log> <sourcelist>
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
cd "$DFI_DECOMPILES" || exit 1   # java_*, build lists (old Source)
G=$(dfi_win "$DFI_GAME32")
J8="$(dfi_jdk8)/bin"; [ -f "$J8/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
rm -rf "$1"; mkdir -p "$1"
"$J8/javac" -J-Xmx8g -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -Xmaxerrs 1000000 -bootclasspath "$G/jre/lib/rt.jar" -cp "$G/Build/All/1048debug.jar;$G/Build/All/Bin/commons-collections-3.1.jar;$G/Build/All/Bin/xercesImpl.jar;$G/Build/All/Bin/xmlParserAPIs.jar;$G/Build/All/Bin/resin.jar;$G/Build/All/Bin/javax.servlet.jar;$G/Build/All/Bin/jgraph-2.0-java1.4.jar;$G/Build/All/Bin/swing-layout-1.0.4.jar" -d "$1" @"$3" > "$2" 2>&1
echo done
