#!/bin/bash
# Build the admin-menu override classes (bash twin of Source/tools/override.ps1 for this class set, so no PowerShell
# window opens): javac (Java 6 target, compile-only desynthesized jar) -> OverrideFinish binary check against
# Build/All/test1048.jar -> install into Source/override.  Usage: bash 32bit/Server/tools/build_admin.sh [--no-install]
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
OVR=$DFI_CLIENT32_SRC/override
SRC=$OVR/src
TOOLS=$DFI_SERVER_TOOLS32
JAR=$ROOT/Build/All/test1048.jar
CJAR=$TOOLS/compile_jar/test1048_compile.jar
RT=$ROOT/jre/lib/rt.jar
BIN=$ROOT/Build/All/Bin
STAGE=${TEMP:-/tmp}/admin_override_stage
EMPTY=${TEMP:-/tmp}/admin_override_empty
REPORT=${TEMP:-/tmp}/admin_override_finish.tsv
rm -rf "$STAGE"; mkdir -p "$STAGE" "$EMPTY"
w() { cygpath -w "$1"; }
LIBS=""
for j in commons-collections-3.1.jar xercesImpl.jar xmlParserAPIs.jar resin.jar javax.servlet.jar jgraph-2.0-java1.4.jar swing-layout-1.0.4.jar; do LIBS="$LIBS;$(w "$BIN/$j")"; done
CP="$(w "$OVR");$(w "$CJAR")$LIBS"
FILES="$SRC/amh.java $SRC/dkh.java $SRC/DfAdminHook.java $SRC/DfAdminWindow.java $SRC/DfAdminResources.java $SRC/DfAdminSkin.java $SRC/DfAdminSkinData.java $SRC/dfadmin/*.java"
echo "javac -> $STAGE"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -encoding UTF-8 -Xmaxerrs 10000 -implicit:none -proc:none \
    -bootclasspath "$(w "$RT")" -cp "$CP" -sourcepath "$(w "$EMPTY")" -d "$(w "$STAGE")" $FILES || { echo "javac FAILED"; exit 1; }
if [ ! -f "$TOOLS/perfile/OverrideFinish.class" ]; then
    "$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$TOOLS/perfile")" "$(w "$TOOLS/perfile/OverrideFinish.java")" || exit 1
fi
echo "binary check against $JAR"
"$JDK/java.exe" -cp "$(w "$TOOLS/perfile")" OverrideFinish "$(w "$JAR")" "$(w "$STAGE")" "$(w "$REPORT")" amh dkh
rc=$?
sed 's/^/  binary: /' "$REPORT"
[ $rc -ne 0 ] && { echo "binary check FAILED: nothing installed"; exit 1; }
[ "${1:-}" = "--no-install" ] && exit 0
# install: remove previous builds of these classes, copy the stage in
rm -f "$OVR"/amh.class "$OVR"/amh\$*.class "$OVR"/dkh.class "$OVR"/dkh\$*.class "$OVR"/DfAdmin*.class
rm -rf "$OVR/dfadmin"
(cd "$STAGE" && find . -name '*.class' | while read f; do mkdir -p "$OVR/$(dirname "$f")"; cp "$f" "$OVR/$f"; echo "  installed Source/override/${f#./}"; done)
echo "done: $(find "$STAGE" -name '*.class' | wc -l) classes installed into Source/override"
