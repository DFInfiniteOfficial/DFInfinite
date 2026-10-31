#!/bin/bash
# Build the UI-overhaul override tree (Source/override_ui): javac (Java 6 target, compile-only desynthesized jar)
# -> OverrideFinish binary check of every overridden GAME class against Build/All/test1048.jar -> install into
# Source/override_ui.  Bash twin of Source/tools/override.ps1 / build_admin.sh, so no PowerShell window opens.
#   bash 32bit/Server/tools/build_ui.sh [--no-install] [--skin]      (--skin: run ui_skin.py first)
# Everything in Source/override_ui/src is compiled.  Game classes (obfuscated names, 2-4 letters, and eab etc.) are
# binary-checked; the new Df* / dfadmin / dfui classes are not in the jar and need no check.
set -u
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
ROOT=$DFI_GAME32   # game install root (jre, Build, data)
JDK="$(dfi_jdk8)/bin"; [ -f "$JDK/javac.exe" ] || { echo "no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)" >&2; exit 2; }
OVR=$DFI_CLIENT32_SRC/override_ui
SRC=$OVR/src
TOOLS=$DFI_SERVER_TOOLS32
JAR=$ROOT/Build/All/test1048.jar
CJAR=$TOOLS/compile_jar/test1048_compile.jar
RT=$ROOT/jre/lib/rt.jar
BIN=$ROOT/Build/All/Bin
STAGE=${TEMP:-/tmp}/ui_override_stage
EMPTY=${TEMP:-/tmp}/ui_override_empty
REPORT=${TEMP:-/tmp}/ui_override_finish.tsv
NOINSTALL=0; SKIN=0
for a in "$@"; do case "$a" in --no-install) NOINSTALL=1;; --skin) SKIN=1;; esac; done
PA=${DFUI_PATCH_ARENA:-$DFI_DFHOST/arena/src/PatchArena.java}
PD=${DFUI_PATCH_DJW:-$TOOLS/classpatch/PatchDjwCastTime.java}
PK=${DFUI_PATCH_KCF:-$TOOLS/classpatch/PatchKcfRelease.java}
# L2-22: a missing patch input is a build failure (it used to skip the step silently and let stale_cleanup delete the previous
# gty.class, so the client quietly fell back to the jar's own class). The patchers write their class with temp + atomic rename.
for need in "$PA" "$PD" "$PK" "$SRC/DfUiArenaRules.java" "$SRC/DfUiCombatTuning.java"; do
    [ -f "$need" ] || { echo "build FAILED: patch input missing: $need (nothing installed or cleaned up)"; exit 1; }
done
if [ $SKIN = 1 ]; then python -I "$TOOLS/ui_skin.py" || { echo "ui_skin.py FAILED"; exit 1; }; fi
rm -rf "$STAGE"; mkdir -p "$STAGE" "$EMPTY"
w() { cygpath -w "$1"; }
LIBS=""
for j in commons-collections-3.1.jar xercesImpl.jar xmlParserAPIs.jar resin.jar javax.servlet.jar jgraph-2.0-java1.4.jar swing-layout-1.0.4.jar; do LIBS="$LIBS;$(w "$BIN/$j")"; done
# the stage itself is NOT on the class path (every class is compiled in one call); the compile-only jar supplies the game
CP="$(w "$CJAR")$LIBS"
FILES=$(find "$SRC" -name '*.java' | sort)
echo "javac $(echo "$FILES" | wc -l) files -> $STAGE"
"$JDK/javac.exe" -nowarn -Xlint:none -source 1.6 -target 1.6 -encoding UTF-8 -Xmaxerrs 10000 -implicit:none -proc:none \
    -bootclasspath "$(w "$RT")" -cp "$CP" -sourcepath "$(w "$EMPTY")" -d "$(w "$STAGE")" $FILES || { echo "javac FAILED"; exit 1; }
if [ ! -f "$TOOLS/perfile/OverrideFinish.class" ]; then
    "$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$TOOLS/perfile")" "$(w "$TOOLS/perfile/OverrideFinish.java")" || exit 1
fi
# game classes = sources whose simple name is not a Df*/dfadmin/dfui class
GAME=""
for f in $FILES; do
    rel=${f#$SRC/}; cls=${rel%.java}; cls=${cls//\//.}
    case "$cls" in Df*|dfadmin.*|dfui.*) ;; *) GAME="$GAME $cls";; esac
done
echo "binary check against $JAR:$GAME"
"$JDK/java.exe" -cp "$(w "$TOOLS/perfile")" OverrideFinish "$(w "$JAR")" "$(w "$STAGE")" "$(w "$REPORT")" $GAME
rc=$?
sed 's/^/  binary: /' "$REPORT"
[ $rc -ne 0 ] && { echo "binary check FAILED: nothing installed"; exit 1; }
[ $NOINSTALL = 1 ] && exit 0
# install (2026-10-23: never a moment without class files - the owner's client runs Source/override_ui LIVE and loads classes
# lazily; the old wipe-then-copy crashed his game with NoClassDefFoundError DfUiAutoTool mid-build): every class is copied to a
# temp name and renamed over the old one; classes no longer built are removed at the END of the script (stale_cleanup below),
# after the patch steps re-made gty / djw, and only if they are older than this install.
MARK="$STAGE.installmark"; touch "$MARK"; sleep 1
(cd "$STAGE" && find . -name '*.class' | while read f; do mkdir -p "$OVR/$(dirname "$f")"; cp "$f" "$OVR/$f.new$$" && mv -f "$OVR/$f.new$$" "$OVR/$f"; done)
stale_cleanup() {
    find "$OVR" -name '*.class' -not -path "$SRC/*" ! -newer "$MARK" -delete
    find "$OVR" -mindepth 1 -type d -empty -not -path "$SRC*" -not -path "$OVR/loading_art*" -not -path "$OVR/loading_mockups*" -delete   # art folders are not class folders
}
# L2-22: the cleanup runs ONLY after every patch step succeeded (armed at the end of the script). A missing patch input or a
# failed patch aborts with a non-zero exit and deletes nothing, so the previous gty / djw / kcf stay in place.
echo "done: $(find "$STAGE" -name '*.class' | wc -l) classes installed into Source/override_ui"
# [arena 2026-10-23, Source/notes/arena_server_vps.md 7] gty (SFResourceConstraint) has no source here: it is the jar's class with
# one call at the entry of o() / aLC() / P() / bjz() to DfUiArenaRules.prime, which does nothing unless the connected server is
# an arena server (DfUiArena.seen). Re-made after every install (the install above deletes every class file).
mkdir -p "$STAGE.patcharena"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$STAGE.patcharena")" "$(w "$PA")" || { echo "PatchArena javac FAILED"; exit 1; }
"$JDK/java.exe" -cp "$(w "$STAGE.patcharena")" PatchArena client "$(w "$JAR")" "$(w "$OVR")" DfUiArenaRules || { echo "gty patch FAILED"; exit 1; }
# [combat fluidity 2026-10-23, Source/notes/combat_fluidity.md] djw (SFSkillFunctions) has no source here: it is the jar's class
# with "sf_Spell Timer Casting" (djw.al, a constant 0.75 s) asking DfUiCombatTuning.spellCastSeconds(kor) instead - the
# start of a player's spell attack (noted for the early release below); the attack time itself stays the original 0.75 s.
mkdir -p "$STAGE.patchdjw"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$STAGE.patchdjw")" "$(w "$PD")" || { echo "PatchDjwCastTime javac FAILED"; exit 1; }
"$JDK/java.exe" -cp "$(w "$STAGE.patchdjw")" PatchDjwCastTime "$(w "$JAR")" "$(w "$OVR")" DfUiCombatTuning || { echo "djw patch FAILED"; exit 1; }
# [combat fluidity 2026-10-24, Source/notes/combat_fluidity.md 8] kcf (SFSkillManager) has no source here: the jar's class with
# kcf.Gr asking DfUiCombatTuning.blocks instead of hcm.a - a spell that has fired stops blocking other skills
# SPELL_LOCK_S (0.30 s) after its release while its original 0.75 s animation finishes. Re-made after every install.
mkdir -p "$STAGE.patchkcf"
"$JDK/javac.exe" -nowarn -XDignore.symbol.file -d "$(w "$STAGE.patchkcf")" "$(w "$PK")" || { echo "PatchKcfRelease javac FAILED"; exit 1; }
"$JDK/java.exe" -cp "$(w "$STAGE.patchkcf")" PatchKcfRelease "$(w "$JAR")" "$(w "$OVR")" || { echo "kcf patch FAILED"; exit 1; }
for c in gty djw kcf; do [ -s "$OVR/$c.class" ] || { echo "build FAILED: $c.class missing after patching"; exit 1; }; done
stale_cleanup
