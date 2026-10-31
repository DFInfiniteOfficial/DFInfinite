# Enabling the per-class override (Phase 1, first GUI test)

Goal: prove that a class compiled from the decompiled source replaces the game's own class at
runtime, without touching the class-file cipher.

Mechanism (verified in code, not yet at runtime): `com.aventurine.loader.NativeClassLoader.loadClass`
asks native `loadClassBytes(name)` first (reads the encrypted `data/dev/dfdata/classes/<name>.class`);
if that returns null it calls the parent loader, i.e. the inner JVM class path from `standalone.xml`.

## One-time config change
In `Build\All\Bin\standalone.xml` change

    <VMOption Value='-Djava.class.path=<game folder>'/>

to

    <VMOption Value='-Djava.class.path=<game folder>;<workspace>\32bit\Client\Source\override'/>

(`standalone_original.xml` keeps the untouched 2015 version.)

## Test plan (needs the game window, so run it when the owner is not gaming or says go)
1. Pick a harmless, always-executed class with a log call, e.g. `spenefett.SFMainStandalone` is too
   small; use `esn` (SFStandaloneCentralControlUnit, 102 lines) and add one `dkh.c(0, "OVERRIDE",
   "esn loaded from Source/override")` line in the merged source copy.
2. `.\build_override.ps1 -Classes esn -Disable`
3. Launch via the Desktop shortcut; after exit, grep `data\standalone_<n>.log` for `OVERRIDE`.
4. If the line is there: override path works, Phase 1 can ship single-class fixes immediately.
   If the game fails to start: check the log for `ClassNotFoundException`/`NoClassDefFoundError`
   (class path not applied) or for a native check on the encrypted file; then `.\build_override.ps1
   -Restore esn` and revert standalone.xml.

## Whole-jar variant (Option B)
Rename `data\dev\dfdata\classes` to `classes.off` and put `32bit\Client\Game\Build\All\test1048.jar`
(later: the rebuilt jar) on the inner class path. Then every class comes from the plain jar.
