# dfhost server source: one truth (audit3 W2-D, 2026-10-28)

> **Superseded 2026-10-29:** the 64-bit side no longer reads or copies the 32-bit tree. The private stack has its own source
> (`64bit\Server\server\src`, forked once from the 32-bit server) built by `64bit\Server\server\build.ps1`; its own proxy catalog
> (`64bit\Server\catalog`), clanweb pages (`64bit\Server\server\webgate_static`) and build tools (`rebuild64\tools\compile_jar`,
> `perfile`). The converged build, `sync_from_main.py`, `audit_copy.py` and `parity_check.py` below describe the retired process.

| Copy | Status |
|---|---|
| `C:\DFStandalone0.31\Source\server_host\src` (main, git) | **the truth**; runs on the VPS (main + arena) |
| `C:\DFInfinite64\Source\server_host\src` | obsolete one-way sync at `064bb92` (`README_OBSOLETE.md`); not built, not run |
| `rebuild64\server\src` (hand-edited private copy) | **retired**: moved into `out\server_converged\backup\applied_20261028_051338\src` |

## How the private stack gets its classes

`rebuild64\out\server_converged\build_converged.ps1`: copy main's src -> `src\` (+ `server\private_layer\extra_sources.txt`, today
only `DfCommandLevels.java` from main's `Source\override_ui\src`) -> apply `server\private_layer\patches\*.diff` (none today; a patch
that does not apply fails the build) -> javac of the whole tree with `toolchain\jdk8` (same Temurin 8u472, flags and boot class path
as main's `build.ps1 -FullTree` / the VPS deploy packages) -> `classes\` + the binary game classes of
`private_layer\binary_classes.txt` from main's newest deploy package. `apply_converged.ps1` installs it into `server\classes`
(backup + `-Rollback`). Result: every class is byte-identical to main's build; the private behaviour is ONLY run-time properties.

## Private behaviour = properties (main defaults = live behaviour)

Set by `server\private_stack.ps1`: `dfhost.home` (= `server\UNSET_DEFAULT`, replaces the 39 hand-rewritten path files),
`movementClock.normalizeReceiverStep`, `gankTimers.clientClock` / `releaseSeconds`, `disc.rayFan` / `disc.log` / `disc.actorCollision`,
`handshake.noPingInAuth`, `browserUrlBase`, `stopFile`, `bind`, `log.console` (dbgate), `collisionOverlay`, `navmeshOverlay`,
clanweb `bind=`, `ingress.denyFile/allowFile` (`server\config`), `gmSpawnKeyFile` (local dev secret), `df64private=1` (FallRescue
staff bypass default). Main's defaults leave every one off.

## Drift alarm

`python rebuild64\tools\parity_check.py` (also run by build_converged / apply_converged): SOURCE (build src == main src + extras),
CLASS (build classes == main full-tree compile, md5), BINARY (== main's newest deploy copy), FLAGS (main still reads each property,
the launcher still sets it), INSTALLED (`server\classes` == build). Exit 1 on any NO-MATCH row.

## Changing server code

Change main (flag new behaviour behind a `-Ddfhost.*` property defaulting to the live behaviour), then
`private_stack.ps1 stop` -> `build_converged.ps1` -> `apply_converged.ps1` -> `private_stack.ps1 start -WithAI`. A change that must
stay private goes into `server\private_layer\patches\<name>.diff` (one-line reason at the top), never into a source copy.
