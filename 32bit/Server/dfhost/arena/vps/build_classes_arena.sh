#!/usr/bin/env bash
# [arena rev 2 2026-10-24, Source/notes/arena_server_vps.md 12] Rebuild an arena install's classes_arena from the repo sources,
# ON THE VPS (as dfi), against THAT install's own main classes + jar (so DfChatCommands / dgy match its main build):
#   sudo -u dfi bash build_classes_arena.sh <root> <src dir>        e.g. /opt/dfi-arena-staging /tmp/arena_src
# <src dir> = a copy of Source/server_host/arena/src (DfGameMode, DfArena, DfArenaRules, lvl, DfChatCommands.java.arena,
# dgy.java.arena, PatchArena). The bytecode-patched gty / jua / bib already in classes_arena are KEPT (their hook class name
# DfArenaRules did not change); pass --patch to re-make them too (gty + bib from the jar, jua from <root>'s main classes).
# The old folder is kept as classes_arena.prev. Nothing is restarted.
set -eu
ROOT=${1:?root}; SRC=${2:?src}; PATCH=${3:-}
JDK=$(ls -d /usr/lib/jvm/temurin-8-jdk*/bin | head -1)
CL=$ROOT/Source/server_host/classes
JAR=$ROOT/Build/All/test1048.jar
OUT=$ROOT/Source/server_host/classes_arena
NEW=$(mktemp -d /tmp/classes_arena.XXXXXX)
W=$(mktemp -d /tmp/arena_src.XXXXXX)
for f in "$SRC"/*.java; do case "$(basename "$f")" in PatchArena.java) ;; *) cp "$f" "$W/" ;; esac; done   # DfGameMode, DfArena, DfArenaPve, DfArenaRules, lvl, ...
cp "$SRC"/DfChatCommands.java.arena "$W/DfChatCommands.java"
cp "$SRC"/dgy.java.arena "$W/dgy.java"
"$JDK/javac" -nowarn -source 1.6 -target 1.6 -encoding UTF-8 -cp "$CL:$JAR" -d "$NEW" "$W"/*.java 2>&1 | grep -v "bootstrap class path" || true
[ -f "$NEW/DfArena.class" ] && [ -f "$NEW/DfGameMode.class" ] || { echo "javac FAILED"; exit 1; }
if [ "$PATCH" = "--patch" ]; then
  P=$(mktemp -d /tmp/patcharena.XXXXXX)
  "$JDK/javac" -nowarn -XDignore.symbol.file -d "$P" "$SRC/PatchArena.java"
  "$JDK/java" -cp "$P" PatchArena server "$JAR" "$CL/jua.class" "$NEW"
else
  for c in gty.class jua.class bib.class; do [ -f "$OUT/$c" ] && cp "$OUT/$c" "$NEW/$c"; done
fi
rm -rf "$OUT.prev"; [ -d "$OUT" ] && mv "$OUT" "$OUT.prev"
mv "$NEW" "$OUT"; chmod 755 "$OUT"
echo "classes_arena rebuilt: $(ls "$OUT" | wc -l) files in $OUT (previous: $OUT.prev)"
