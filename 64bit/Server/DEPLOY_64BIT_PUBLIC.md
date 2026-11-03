# 64-bit public server: owner checklist (2026-10-30)

What goes live: the 64-bit server (`64bit/Server/server/src`) on the VPS next to the 32-bit arena, in `/opt/dfi64`, unit
`dfi64`, ports **24000** (game), **24080** (HTTP) and **24443** (HTTPS, launcher accounts + client download). The arena
(22xxx), staging (23xxx), the admin panel (21190), the master list (21900) and `/opt/dfi-shared` are not touched. Players
use launcher **1.2.0**: the server shows "64-BIT" in the Server Browser, PLAY installs the Modern client from it.

All commands run in PowerShell from the workspace root. Scripts: `64bit/Server/linux/` (stack64.sh, install_dfi64.sh,
make_bundle64.ps1, deploy64.ps1, verify64.py). Nothing below has been run against the VPS.

## 0. Once: settings

`dfi.local.env` (untracked) must have `DFI_VPS_HOST` (filled in on 2026-10-30), `DFI_VPS_USER` (the sudo login, e.g.
`ubuntu`) and `DFI_VPS_SSH_KEY` (empty = ssh default key). Every deploy step stops when `DFI_VPS_HOST` is missing.
The patch root upload uses `rsync` in WSL (installed).

## 1. Sign with your real key

The official key is not in the workspace. Copy it from your offline backup (or from the old folder,
`C:\DFStandalone0.31\Source\server_host\secrets\official_signing_key.json`) to:

```
local\secrets\official_signing_key.json        (DFI_SECRETS_DIR; git-ignored)
```

## 2. Publish the 64-bit client package (signed)

```
python -I 32bit\Client\Patcher\publish_client64.py
python -I 32bit\Client\Patcher\dfi_sign.py verify --patchroot 64bit\Client\Publish\patchroot
```

The first command reads `64bit\UnityClient\WAVES_BUILD.txt`, copies the Modern package (about 16 GB, 107,000 files) into
`64bit\Client\Publish\patchroot\files`, ships the ONE client class set `out\java_client` exactly as built (admin window included: it opens only for
staff accounts and the server checks every command; a class set that differs from the build output is refused) and signs with the key from step 1. The second must print `ok ... (client64-manifest x64-...)` for `manifest.json`.
No `--no-copy` for the VPS: the server serves the files from `patchroot/files`.

## 3. Deploy, install, start

```
.\64bit\Server\linux\make_bundle64.ps1
.\64bit\Server\linux\deploy64.ps1 -Bundle local\out\dfi64\dfi64_full_<stamp>.tar.gz -Upload
.\64bit\Server\linux\deploy64.ps1 -Bundle local\out\dfi64\dfi64_full_<stamp>.tar.gz -Install
.\64bit\Server\linux\deploy64.ps1 -Start
```

* `make_bundle64.ps1` builds the server classes fresh from `64bit/Server/server/src` into `local\out\dfi64` (not into the
  private stack's `classes`) and packs code + server data (~3 GB) with the VPS address filled in.
* `-Upload` copies the bundle to `/tmp` (checksum checked) and rsyncs the signed patch root to `/opt/dfi64/patchroot`
  (resumable; the first run moves about 16 GB).
* `-Install` runs `install_dfi64.sh` as root: `/opt/dfi64` (owner `dfi`), new secrets (TLS certificate for the VPS address,
  shared password), `state/` templates (listing on, news, pirate ships), unit `dfi64` (enabled), ufw 24000/24080/24443, a
  30-minute backup cron. It needs Temurin 8 (already on the VPS for the arena).
* `-Start` = `systemctl start dfi64` and waits until all 8 hosts are ready (about 3-5 minutes; AI 10 GB, GL 6 GB, the old
  main server's heaps: change them in `/opt/dfi64/linux/stack.env`).

Later updates: `make_bundle64.ps1 -Kind code` (no game data), then `deploy64.ps1 -Stop`, `-Upload`, `-Install`, `-Start`.
A new client build: step 2 again, then `deploy64.ps1 -Bundle <any bundle> -Upload` (only changed files move; launchers
update on their next PLAY).

## 4. Verify

```
.\64bit\Server\linux\deploy64.ps1 -Verify
python -I 64bit\Server\linux\verify64.py --host <VPS> --master https://<VPS>:21900/
```

Expect `ALL OK`: status up, client type x64 / protocol 64048 / modern, signed x64 manifest, account API refused on plain
HTTP, game port open, and with `--master` the master list entry with client `x64`. The entry appears about a minute after
the start. If it shows client `x86`, the master list in `/opt/dfi-shared` predates the 2026-10-30 `master_list.py`
(optional `client` field): copy `32bit/Server/master_list/master_list.py` there and restart the master.
Then play: launcher 1.2.0 > Server Browser > "Darkfall Infinite 64" > trust the certificate > create an account > PLAY.

## 5. Roll back

```
.\64bit\Server\linux\deploy64.ps1 -Rollback
```

Stops and disables `dfi64` and closes 24000/24080/24443. `/opt/dfi64` stays (database, accounts, secrets); nothing else on
the VPS changed. Start again with `-Start`. A bad update: every `-Install` saves the code that ran before as
`/opt/dfi64/deployment_backups/code_<stamp>.tar.gz` (printed by the install); put it back with

```
.\64bit\Server\linux\deploy64.ps1 -Rollback -Code /opt/dfi64/deployment_backups/code_<stamp>.tar.gz
```

Remove completely (only if wanted): `ssh <user>@<VPS> "sudo systemctl disable --now dfi64; sudo rm /etc/systemd/system/dfi64.service; sudo crontab -u dfi -l | grep -v dfi64 | sudo crontab -u dfi -"`, then delete `/opt/dfi64`.

## Launcher 1.2.0

Built into `32bit\Client\Release\DarkfallInfiniteLauncher_1.2.0\DarkfallInfiniteLauncher\` (the 1.1.11 build in
`32bit\Client\Release\DarkfallInfiniteLauncher` is unchanged). Hand it out as a zip, and/or publish the self-update for 1.1.x
launchers: `python -I 32bit\Client\Patcher\dfi_sign.py publish-launcher --dist 32bit\Client\Release\DarkfallInfiniteLauncher_1.2.0\DarkfallInfiniteLauncher --version 1.2.0 --patchroot <the official 32-bit patch root>`
and copy that patch root's `launcher/` to the server that serves the official source (`https://<VPS>:21443/patch/`; that was
the old 32-bit main server, stopped since 2026-10-30, so self-updates need it, or the zip).

Done 2026-11-01: the 1.2.0 self-update is signed (publish-launcher into `local\out\officialpatch\patchroot`) and served by
`dfi-officialpatch.service` (`32bit\Server\official_patch`): `/opt/dfi-officialpatch`, HTTPS 21443 with the old main
server's certificate (the pin in every launcher), ONLY `/patch/launcher/...`; the 32-bit game server stays stopped. A new
launcher build: publish-launcher again, rsync that patch root to `/opt/dfi-officialpatch/patchroot` (as dfi). Before the
old 32-bit main is started again: `sudo systemctl disable --now dfi-officialpatch` (the unit also Conflicts= dfi.service).

## Launcher 1.2.1: fast up-to-date check (2026-11-01)

Launcher 1.2.1 fetches only a tiny signed version fingerprint at PLAY: `patchroot/history/manifest_fingerprint.json` +
`.sig.json` (kind `client64-fingerprint`, the official key; version + SHA-256 of `manifest.json`). It sits in `history/`
because every web gate already serves `/patch/history/manifest_*.json`: no server code change. Same fingerprint as the
installed one = a stat-only check of the play folder (about 1 s for 107,139 files); otherwise the manifest and only the
changed files. A gate without it (404) = the full check as 1.2.0; launchers before 1.2.1 never ask for it.
`publish_client64.py` writes it with every signature (step 2); for an already published version:
`python -I 32bit\Client\Patcher\dfi_sign.py fingerprint-client64 --patchroot 64bit\Client\Publish\patchroot` (the manifest
and its signature are not touched), then `dfi_sign.py verify` must print `ok ... manifest_fingerprint.json`.

Upload (signature first, so a launcher never sees the fingerprint without it), `<user>@<VPS>` = DFI_VPS_USER@DFI_VPS_HOST:

```
scp 64bit\Client\Publish\patchroot\history\manifest_fingerprint.sig.json 64bit\Client\Publish\patchroot\history\manifest_fingerprint.json <user>@<VPS>:/tmp/
ssh <user>@<VPS> "sudo install -o dfi -g dfi -m 644 /tmp/manifest_fingerprint.sig.json /opt/dfi64/patchroot/history/ && sudo install -o dfi -g dfi -m 644 /tmp/manifest_fingerprint.json /opt/dfi64/patchroot/history/ && rm /tmp/manifest_fingerprint.sig.json /tmp/manifest_fingerprint.json"
curl -sk https://<VPS>:24443/patch/history/manifest_fingerprint.json
```

(`deploy64.ps1 -Upload` rsyncs the whole patch root and carries it too.) Remove it again: delete both files on the VPS.

Self-update 1.2.1 (build: `32bit\Client\Release\DarkfallInfiniteLauncher_1.2.1\DarkfallInfiniteLauncher`):

```
python -I 32bit\Client\Patcher\dfi_sign.py publish-launcher --dist 32bit\Client\Release\DarkfallInfiniteLauncher_1.2.1\DarkfallInfiniteLauncher --version 1.2.1 --patchroot local\out\officialpatch\patchroot
python -I 32bit\Client\Patcher\dfi_sign.py verify --patchroot local\out\officialpatch\patchroot
wsl.exe rsync -a --delete -e "ssh -o BatchMode=yes" --rsync-path="sudo -u dfi rsync" "$((wsl.exe wslpath -a ((Resolve-Path local\out\officialpatch\patchroot).Path -replace '\','/')).Trim())/" <user>@<VPS>:/opt/dfi-officialpatch/patchroot/
curl -sk https://<VPS>:21443/patch/launcher/manifest.json
```

The last line must show `"version": "1.2.1"`; no restart of `dfi-officialpatch` is needed (it reads the files per request).
