# Regenerating the untracked trees (decompiles, manifests, native exports)

The git repository (see `docs/GIT_WORKFLOW.md`) does not track the decompiler output
(`Source/java_1048debug*`, `Source/java_merged*`, about 180 MB), `JavaDump/`, `DLLDump/`,
`Source/native/` (2 GB of Ghidra exports) or the generated navmeshes. Everything below is derived from
`Build/All/1048debug.jar` / `test1048.jar` and the DLLs, which are kept outside git (the pristine
`C:\DFStandalone0.31.rar` has them). This file says how each tree was produced so it can be re-created.

## 1. `Source/java_1048debug/` - CFR 0.152 decompile of the whole jar (9,974 .java files)

CFR 0.152 (`Research\DumpTools\dump\tools\cfr.jar`; https://www.benf.org/other/cfr/), JDK 8 or 17. In this workspace the
trees live in `Research\Decompiles` (old `Source`), the jar in `32bit\Client\Game\Build\All`, the tools in `32bit\Server\tools`:

```
cd Research\Decompiles
java -Xmx6g -jar ..\DumpTools\dump\tools\cfr.jar ..\..\32bit\Client\Game\Build\All\1048debug.jar --outputdir java_1048debug --silent true
```
Log: `Source/logs/cfr_1048debug.log` (not tracked). Expect about 10 minutes. This tree is the reference the
notes quote line numbers from; never edit it.

## 2. `Source/java_1048debug_vf*` and `Source/java_merged*` - Vineflower runs and the CFR/Vineflower merge

Full procedure and rationale: `Source/notes/recompile_cleanup.md` (steps 1-3). Short form:

```
cd Research\Decompiles
REM Vineflower 1.12.0 from https://repo1.maven.org/maven2/org/vineflower/vineflower/1.12.0/vineflower-1.12.0.jar
REM (1,633,863 bytes) saved as 32bit\Server\tools\vineflower-1.12.0.jar; JDK 17 (its java.exe); tools\kwren\KwRenamer renames keyword identifiers.
java -Xmx8g -cp "../../32bit/Server/tools/vineflower-1.12.0.jar;../../32bit/Server/tools/kwren" org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler --lambda-to-anonymous-class=1 --decompile-generics=1 --thread-count=16 --skip-extra-files=1 --rename-members=1 --user-renamer-class=KwRenamer --remove-synthetic=0 ..\..\32bit\Client\Game\Build\All\1048debug.jar java_1048debug_vf2
REM then the merge passes (CFR by default, Vineflower for the files listed in build/*.txt):
python ..\..\32bit\Server\tools\merge_init.py      (INIT run -> java_merged)
python ..\..\32bit\Server\tools\merge_pass.py      (swap passes -> java_merged_pkg, java_merged_pkg_fix; exact invocations in the note)
```
The file lists the merge uses (`Source/build/sources_*.txt`, `syntax_broken_files.txt`, `vf_parse_bad.txt`,
`merge_state*.json`) ARE tracked, so the merge is reproducible from the two decompiles.

## 3. `docs/manifests/pathgraphs_generated.txt` - the generated navmeshes

`data/dev/dfdata/pathgraphs_generated/` (2,103 files, 2.2 GB) comes from the worldbuilder
(`Source/RunWorldbuilder_AllNavmeshes.bat`, `Source/notes/terrain_and_navmesh_gen.md`). Refresh the listing after a
navmesh run (Git Bash, from the workspace root; the listing lives in `Research/Notes/docs/manifests`):
```
( cd 32bit/Client/Game/data/dev/dfdata/pathgraphs_generated && echo "# header" && find . -type f -printf '%s\t%TY-%Tm-%Td %TH:%TM\t%p\n' | sort -k3 ) > Research/Notes/docs/manifests/pathgraphs_generated.txt
```

## 4. `Source/native/`, `DLLDump/`, `JavaDump/`

* `Source/native/`: Ghidra 12 exports of `sfmiddleware.dll` / `SFClient.dll` (projects in `DLLDump/ghidra_project/*.gpr`,
  reports in `DLLDump/ghidra_outputs/`). Re-export from the Ghidra project (File > Export Program, C/C++ and XML).
  `Source/notes/native_boundary_and_wire.md` quotes the addresses, so the export is only needed for new research.
* `JavaDump/`: January 2026 JVMTI runtime class dump (7,265 classes) - superseded by the CFR tree; keep the copy in the .rar.
* `JavaDump_Deobfuscated/` (mappings and analysis) IS tracked.

## 5. Build outputs

`Source/server_host/classes/` is rebuilt by `Source/server_host/build.ps1` plus the hand javac lines in
`Source/notes/frontend_host_impl.md` 5 and `dbgate_impl.md` 6 (until build.ps1 compiles all nine packages, ROADMAP WP4.1).
`Source/override/*.class` (the client admin menu) is rebuilt by `Source/tools/build_admin.sh`.
