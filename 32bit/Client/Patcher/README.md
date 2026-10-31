# Darkfall 1.0 patcher (Phase 5, patcher half)

Three Python 3 scripts, standard library only, no GUI. Run every one with `python -I` (isolated mode;
the scripts put their own folder on `sys.path` themselves so `patchlib.py` is found). Every script
has `--help` and `--dry-run`.

| File | Role |
|---|---|
| `patchlib.py` | shared: manifest format, hashing (whole + per-chunk SHA-256), path safety, include/exclude rules |
| `build_manifest.py` | publisher side: walk an install, hash it, write `manifest.json` (+ delta against an older manifest) |
| `serve_patches.py` | publisher side: HTTP server for `manifest.json`, `serverlist.json` and the file bodies (supports `Range`) |
| `patch_client.py` | player side: verify an install against a manifest, download only what differs, backup, rollback, prune |
| `manifest_real.json` | the manifest of this install as of 2026-10-20 (version `1048-2026.10.20`), see `results.txt` |
| `results.txt` | the end-to-end test log and the real-install numbers |

What a client install consists of (the default include roots, relative to the install root):
`Build/All/Bin`, `Build/All/test1048.jar`, `jre`, `data/dev/dfdata`. Default excludes: `*.log`,
`*_backup*`, `logs`, `Source`, `docs`, `.patch_backup`, `.patch_state.json`, `*.patchtmp`, `Thumbs.db`,
`desktop.ini`. The `data/dfdata_00NN.sfad` archives (13 x 500 MB) are **not** included by default: with
`LookupMode NativeOnly` the loose tree is what the game reads and the archives are fallback
(`Source/notes/content_layout.md`). Add them with `--include data/dfdata_0000.sfad ...` if you want to
ship them; they are exactly the case the chunk hashes exist for.

## 1. Publishing a build

```powershell
# 1. hash the install you want to ship (read-only on the install; ~1-2 min for the whole 12.7 GB tree)
python -I 32bit\Client\Patcher\build_manifest.py --root 32bit\Client\Game `
    --version 1048-2026.10.21 --out C:\patchroot\manifest.json `
    --base C:\patchroot\manifest_previous.json --reuse-unchanged --delta-out C:\patchroot\delta.json

# 2. either copy the bodies under the patch root ...
#       C:\patchroot\files\Build\All\Bin\...  C:\patchroot\files\jre\...  C:\patchroot\files\data\dev\dfdata\...
#    (robocopy 32bit\Client\Game C:\patchroot\files /E /XD Source docs logs .patch_backup /XF *.log)
#    ... or serve them straight out of the install with --files-root (no copy; fine for LAN / dev)

# 3. write the server list (once), check the root, serve
python -I 32bit\Client\Patcher\serve_patches.py --root C:\patchroot --files-root 32bit\Client\Game `
    --init-serverlist "Owner EU1" 192.168.1.10 21000 "Frontend on the LAN" --dry-run
python -I 32bit\Client\Patcher\serve_patches.py --root C:\patchroot --files-root 32bit\Client\Game --bind 0.0.0.0 --port 8080
```

* `--base old.json` prints `N added, N changed, N removed` and `--delta-out` writes those lists; with
  `--reuse-unchanged` files whose size and mtime equal the old entry are not re-hashed (a rebuild then
  takes seconds instead of minutes). Only trust `--reuse-unchanged` on the machine that built the base.
* `--chunk-size` (default 4 MiB) / `--chunk-threshold` (default 8 MiB): every file at least
  `chunk-threshold` bytes carries one SHA-256 per chunk. The client re-downloads only the changed chunks
  (HTTP `Range`), as long as the file size did not change and no more than `--chunk-ratio` (75 %) of
  the chunks differ.
* The version string is free text; it becomes the backup folder name on the player's machine, so keep
  it filesystem-safe (`1048-2026.10.21`, `1.1`, ...). Never reuse a version for different content.
* `serve_patches.py` is `http.server` with single-range GET, `Cache-Control: no-cache` on the two JSON
  files and path checks (no `..`, no absolute paths). No TLS, no auth: for the internet put it behind
  nginx/caddy, or just upload `manifest.json`, `serverlist.json` and `files/` to any static host - the
  client only needs GET (+ optional Range) on those URLs.

### Manifest format (`manifest.json`, `"format": 1`)

```json
{
  "format": 1,
  "version": "1048-2026.10.20",
  "created": "2026-10-21T02:58:00Z",
  "chunk_size": 4194304,
  "chunk_threshold": 8388608,
  "files_base": "files/",
  "roots": ["Build/All/Bin", "Build/All/test1048.jar", "jre", "data/dev/dfdata"],
  "excludes": ["*.log", "*_backup*", "logs", "Source", "docs", ".patch_backup", ".patch_state.json", "*.patchtmp", "Thumbs.db", "desktop.ini"],
  "file_count": 100369,
  "total_size": 13659000000,
  "files": {
    "Build/All/Bin/sfmiddleware.dll": {"size": 14093824, "sha256": "...", "mtime_ns": 1404806400000000000,
                                       "chunks": ["<sha256 chunk 0>", "<sha256 chunk 1>", "..."]},
    "data/dev/dfdata/xml/character.xml": {"size": 1234, "sha256": "...", "mtime_ns": 0}
  }
}
```

Paths are relative to the install root with forward slashes. `files_base` is resolved relative to
the manifest URL (`http://host/manifest.json` + `files/` -> `http://host/files/<path>`). `roots` and
`excludes` are what `--prune` uses to decide which stray files it may move away.

### Server list format (`serverlist.json`)

```json
[
  {"name": "Owner EU1", "host": "192.168.1.10", "port": 21000, "description": "Frontend on the LAN"},
  {"name": "Local",     "host": "127.0.0.1",    "port": 21000, "description": "same machine"}
]
```

`name`, `host`, `port` are required (`host` may be a DNS name; the launcher resolves it to IPv4
because the lobby block holds an IPv4), `description` is free text. Optional keys the launcher may
honour later: `"manifest": "http://.../manifest.json"` (a server that needs a different build),
`"id_a"`, `"id_b"` (the two lobby ids, default 1/1), `"patch_notes": "http://..."`.

## 2. How a player's machine patches

```powershell
python -I patch_client.py http://host:8080/manifest.json --target C:\Darkfall            # patch
python -I patch_client.py http://host:8080/manifest.json --target C:\Darkfall --verify-only
python -I patch_client.py http://host:8080/manifest.json --target C:\Darkfall --dry-run  # plan only
python -I patch_client.py http://host:8080/manifest.json --target C:\Darkfall --prune    # also move stray files away
python -I patch_client.py --target C:\Darkfall --list-backups
python -I patch_client.py --target C:\Darkfall --rollback latest                           # or --rollback 1048-2026.10.21
```

1. Fetch the manifest (3 retries), validate every path (absolute paths, drive letters and `..` are
   rejected - the manifest is untrusted input).
2. Verify: hash every listed file in `--workers` threads (4). Status per file: `ok`, `missing`,
   `changed` (+ the list of differing chunk indexes when the file is chunked and the size matches).
3. Download only `missing`/`changed`. A chunked file with few bad chunks is copied to a temp file
   next to it, the bad chunks are fetched by `Range` and verified against their chunk hash, then the
   whole temp file is re-hashed. Everything else is streamed whole into the temp file while hashing.
   A size/hash mismatch deletes the temp file and retries (3 times); if the server does not answer
   `206` the client falls back to whole-file downloads.
4. Place: the old file is **moved** to `<target>\.patch_backup\<version>\<relative path>` (never
   overwritten if an earlier run of the same version already stashed it), the temp file is
   `os.replace`d into place (atomic on NTFS). New files are recorded as `added` in
   `.patch_backup\<version>\index.json`.
5. Files that are under the manifest roots but not in the manifest are listed and **kept**. Only with
   `--prune` are they moved into the backup (`pruned` in the index). Nothing outside the manifest
   roots is ever looked at. Nothing is ever deleted by the patcher except temp files and a rolled-back
   `added` file.
6. Re-verify everything that was written; on success write `<target>\.patch_state.json`
   (`{"version": ..., "manifest": ..., "time": ...}`). Exit 0 = install matches the manifest, 1 =
   differences remain or a download failed, 2 = bad arguments.
7. `--rollback <version>|latest` reads `index.json`, moves `replaced`/`pruned` files back, removes
   `added` files, sets the state version to the index's `from_version` and removes that backup folder.
   Rollbacks must be undone newest first (`1.1` then `1.0`), which is what `latest` does.

Temp files are `<file>.patchtmp` in the destination folder (so the rename is atomic and on the same
volume). A crash leaves at most `.patchtmp` files and a consistent install; the next run ignores them
(they are excluded) and overwrites them.

## 3. Spec for the GUI launcher (the other half of Phase 5)

Target: one window, Python 3 (tkinter is in the standard library and is enough) or any other stack,
that replaces `SFLobby.exe`. It must do these things, in this order. All the pieces exist and are
tested except the GUI itself.

### 3.1 Settings it keeps (JSON next to the launcher, e.g. `launcher.json`)

```json
{"install_dir": "D:\\Games\\Darkfall",
 "patch_url": "http://host:8080/",
 "account": "tester", "remember_password": false,
 "last_server": "Owner EU1", "id_a": 1, "id_b": 1}
```

### 3.2 Startup sequence

1. `GET <patch_url>serverlist.json` -> fill the server dropdown (name, description, host:port).
   Offline: keep the last list cached (`serverlist.cache.json`) and say so.
2. `GET <patch_url>manifest.json`, compare `version` with `<install_dir>\.patch_state.json`
   (`version`) and show "up to date" / "update <old> -> <new>". A `Verify files` button runs the
   verify-only path (repair).
3. **Patch**: run `patch_client.main()` in a worker thread or as a subprocess
   `python -I patch_client.py <patch_url>manifest.json --target <install_dir>` and show its stdout
   lines (`verified N/M`, `N/M files, X downloaded`) as progress. Exit code 0 is the only green light to
   enable `Play`. Expose `--rollback latest` behind an "Undo last patch" button.
4. **Fill the lobby block** exactly as `Source/launcher/dflaunch.py` does (that file is the reference
   implementation, read it, do not copy it wholesale, it is being edited). Layout from
   `Source/notes/lobby_shared_memory.md`, 272 bytes (`0x110`), named mapping `SFLOBBY_LOGININFO_DATA`,
   named manual-reset event `SFLOBBY_LOGININFO_EVENT`:

   | Offset | Size | Value |
   |---|---|---|
   | 0x00 | u32 LE | magic `0x00010000` |
   | 0x04 | u32 LE | `id_a` (default 1; copied to application+0xb8) |
   | 0x08 | u32 LE | `id_b` (default 1; becomes the `u32 @0x40` of ConnectionSetupRequest 2007) |
   | 0x10 | u16 LE | `2` (AF_INET) |
   | 0x12 | u16 BE | port, network order (not read by the 1.0 client, fill anyway) |
   | 0x14 | 4 bytes | Frontend IPv4, network order (`socket.inet_aton(socket.gethostbyname(host))`) |
   | 0x18 | u32 LE | port (this is the field the 1.0 client reads) |
   | 0x1c | 44 bytes | string A = login **token**, NUL-terminated, at most 40 characters used |
   | 0x48 | 132 bytes | string B = **account name**, NUL-terminated (ConnectionSetupRequest name[64]) |
   | 0xcc | 68 bytes | string C = **password**, NUL-terminated; the client only ever sends `SHA1(password)` upper-case hex derived digests, never the password |

   Win32 calls (ctypes, `kernel32`): `CreateFileMappingA(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE,
   0, 0x110, b"SFLOBBY_LOGININFO_DATA")` **before** the client starts (the client must get
   `ERROR_ALREADY_EXISTS` and become the consumer), `MapViewOfFile(h, FILE_MAP_ALL_ACCESS, 0, 0,
   0x110)`, `memmove` the 272 bytes in, `CreateEventA(NULL, TRUE, FALSE, b"SFLOBBY_LOGININFO_EVENT")`,
   `SetEvent`. Keep the mapping, view and event handles open until the client process exits (it reads
   the block once during startup; `dflaunch.py` watches the view and reports the offsets the client
   zeroes, keep that as a debug log line).
5. **Start the client.** The game client is the Java entry point, not `SFClient.exe` (that is an
   engine test tool). Exact command line, taken from `dflaunch.py`, with `root` = `install_dir`
   (the dev tree: `32bit/Client/Game`), working directory = `root`:

   ```
   <root>/jre/bin/java.exe -Xmx160m -Xms160m -Djava.library.path=<root>/Build/All/Bin -cp <root>/Build/All/test1048.jar spenefett.SFMainClient
   ```

   `spenefett.SFMainClient` is native run mode 1 and reads `Build/All/Bin/client.xml` next to
   `sfmiddleware.dll` (Standalone FALSE, Java config `configuration_client_dfhost.xml`). Alternative
   (`--exe` in `dflaunch.py`): start `<root>\Build\All\Bin\SFClient.exe` with cwd `Build\All\Bin`;
   not the default. The heap is the 2015 value; Phase 2 may raise `-Xmx` - read it from `launcher.json`
   rather than hard-coding it. Start with `subprocess.Popen(cmd, cwd=root)`; the launcher stays open
   (minimised is fine) until `proc.poll()` is not None, then releases the handles and shows the exit
   code. Never start the client while a patch is running or failed.
6. Password handling: the block carries the plain password to the client (the client hashes it);
   do not log it, do not write it to `launcher.json` unless `remember_password` is on (and then say so
   in the UI). The token (string A) is whatever the server hands out; with `dfhost.net.FrontendListener`
   any string works, default `TOKEN-A` like `dflaunch.py`.

### 3.3 Conventions to keep

* Run with `python -I`; standard library only (ctypes, tkinter, urllib, json, hashlib, threading).
* Never delete a player's file: use `patch_client.py`'s backup/rollback, offer `--prune` as a checkbox
  defaulting to off.
* Everything the launcher does must also be doable from the command line (`dflaunch.py` +
  `patch_client.py` already are), so the GUI is a thin shell over them.
* Do not touch `Source/launcher/dflaunch.py` (another agent owns it); import it or copy
  `build_block()` into the launcher when it is done.

## 4. Tests done (2026-10-20/21)

See `results.txt`. Short version: scratch install (Bin + jar + 300 XML files, 332 files, 89.7 MB)
served on `127.0.0.1:18080`; a second copy with one corrupted chunk in `sfmiddleware.dll`, a truncated
`SFUI.dll`, a deleted `standalone.xml`, an edited XML and an extra file: verify found exactly those,
the patch downloaded 6.3 MB instead of 18.7 MB (1.0 MB by range), re-verify clean, rollback restored
the pre-patch bytes, `--prune` moved the extra file to the backup and rollback brought it back, a
second version (1.1) built with `--base --reuse-unchanged` re-hashed only 2 files, patched 1.2 KB, and
`--rollback latest` went 1.1 -> 1.0. The real install: see the numbers in `results.txt`.

## 5. Publishing for the live server (2026-10-22)

`python -I 32bit\Client\Patcher\publish_patch.py` hashes the shipped set (the player package's rules: Bin runtime,
test1048.jar, jre, data\dev\dfdata minus developer leftovers), copies new/changed files into `Publish\patchroot\files\`, keeps the
manifest history in `Publish\patchroot\history\` and switches `manifest.json` atomically (new version `1048p-<date>[.N]`; nothing
changed = no new version). `--check` compares the install with what is published, `--dry-run` only counts. The web gate serves
`Publish\patchroot` under `/patch/` on 21443 (HTTPS) and 21080 (HTTP) and only manifest-listed paths. First publish: 101,227 files,
8.9 GB, 38 s hashing + 251 s copying.

HTTPS: `patch_client.py --tls-pin <sha256>` (or `--tls-known <json>` = trust on first use) checks the server certificate
(`tlspin.py`); the launchers pass the pin from `player_defaults.json`. `serve_patches.py --files-root` now also serves only
manifest-listed paths.

Packs (launcher 1.1.1, 2026-10-22): `publish_patch.py` also bundles every file under 1 MB into ~32 MB content-addressed packs
(`dfi_packs.py`; `packs\<sha256>.pack` + `packs\index-<sha256>.json`) and names the index in the manifest's additional
`"packs"` key, which the signature covers. First publish with packs: 107 packs, 91,549 files, 3.3 GB, 475 s (later publishes
re-use unchanged packs). `--no-packs` skips them. `dfi_sign.py verify` checks the index and every pack's SHA-256. Format,
launcher behaviour and numbers: `docs\DELIVERY.md`, "Download speed".
