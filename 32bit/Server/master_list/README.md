# Darkfall Infinite - master server list + Server Browser

Built 2026-10-22. Three parts:

| Part | Where | What it does |
|---|---|---|
| **Master list** | `Source\master_list\master_list.py` (one file, Python 3 standard library) | HTTPS service on **21900/tcp** (owner's VPS). Servers register with heartbeats; launchers read the list. |
| **Server announcer** | `Source\server_host\src\dfhost\webgate\MasterAnnouncer.java` (started by `ClanWebHost`) | Opt-in. When `listing.properties` says `enabled=true`, the web gate (clanweb) sends a heartbeat every ~60 s. Same code on Windows and Linux. |
| **Server Browser tab** | `Source\launcher_qt\browser_page.py` + `server_browser.py` | Lists servers, measures ping, shows details, CONNECT fills the login view. Also covers Favorites and Recently played. |

## How it works, end to end

1. The server operator copies `Source\server_host\listing.properties.example` to `listing.properties` and sets
   `enabled=true`, a name, and so on. The running web gate notices the change within ~15 s. No restart is needed once clanweb
   runs with the `listing=` argument (stack.ps1 and stack.sh pass it).
2. On first use the gate creates a random **listing secret** (`secrets\listing_secret.txt`, 64 hex). From then on its
   `/api/status` publishes `"listing": sha256("dfi-listing:" + secret)`.
3. Heartbeat: `POST https://<master>:21900/api/heartbeat` carries the name, description, region, max players, public host
   (or empty, meaning "the address you see me from"), game/web/HTTPS ports, version, the gate's own TLS certificate
   fingerprint, website/discord and the secret. The master's certificate is **pinned** (`masterPin`).
4. **Verify-back**: before listing, the master connects to `https://<host>:<https port>/api/status` itself. It requires
   **exactly the announced certificate** and **the listing key that matches the secret**. Only then is the entry listed. The
   player count, version and "game server up/down" in the list come from that answer, not from the heartbeat. Verification
   runs again whenever the address, port or certificate changes, and at least every 10 minutes.
5. The launcher's Server Browser tab does `GET /api/servers` (master certificate pinned, SHA-256
   `0C6D5C97AD46928267735F1765C1B65AF23AD08E7D3B3B8C52F8AE7D77BE53A5` built into the launcher). It pings each server
   (TCP connect time to the server's HTTPS port) and shows the list. Selecting a server fetches that server's own
   message of the day and news over HTTPS, pinned to the listed fingerprint.
6. **CONNECT**: on first use the launcher shows the server's certificate fingerprint and asks "Trust this server?". It shows
   a loud warning if the certificate differs from one trusted before. Then it fills the server address, port overrides and
   the certificate pin into the login view and switches to it. Pins are kept **per server** (`server_pins` in the launcher
   settings), so switching servers never mixes up certificates. Typing an address by hand still works as before.
7. A server that stops sending heartbeats disappears after ~200 s (3 missed beats). Switching listing off, or a clean stop
   (SIGTERM on Linux), removes the entry at once.

## Security measures

* **Nobody can list a fake address or someone else's server.** The master lists only what it reached itself, with the
  announced certificate *and* the key that only the real operator's gate publishes (and only while that operator has listing
  on). Tested: a foreign secret, a wrong certificate, a dead address and a gate without listing are all refused (422).
* **Only the original server can change or remove its entry.** The entry (`host:game_port`) is bound to the hash of the
  secret. A heartbeat or removal with another secret gets 403 while the entry is listed. After expiry, verify-back still
  protects it.
* **Verify-back is not an open proxy**: only public IPv4 addresses (no loopback, private, link-local or multicast unless
  `allow_private` is set for tests/LAN), ports >= 1024, 5 s timeouts, answers <= 64 KB, at most 8 verifications at once. A
  name is resolved once and the master connects to that IP.
* **Abuse limits**: per source IP 6 heartbeats/min and 60 list reads/min (token buckets), at most 5 servers per source IP and
  500 in total, bodies <= 4 KB, 64 concurrent connections, 10 s socket timeouts, and the TLS handshake runs in the worker
  thread (a slow client cannot block `accept`).
* **Strict validation**: name 3-40 characters, description <= 300, control characters removed, region from a fixed list
  (else "Other"), max players 1-10000, version printable ASCII <= 48, website `http(s)://...`, discord only
  `https://discord.gg/...` or `discord.com/invite/...`, fingerprint 64 hex, secret 32-128 `[A-Za-z0-9_-]`.
* **Launcher side**: the list is untrusted input. Every field is validated and clipped again, every label that shows server
  text is **plain text** (no HTML; tooltips escaped). The launcher's existing status line, news card and message of the day
  were switched to plain text too, because any listed server can now feed them. Links open only for `http(s)://`.
* **Moderation**: `banlist.txt` next to `master.json` (admin only). Lines can be an IPv4 address, a CIDR range, a host name
  (with its sub-domains) or a certificate fingerprint. It is re-read automatically, and a banned server is dropped and refused.
* The master runs as user `dfi` under a hardened systemd unit (read-only system, writes only `state/`, 256 MB memory cap).
  The secret never appears in logs (tested).
* **Later, with a domain**: give the master a domain plus a public certificate (e.g. Let's Encrypt), set
  `master_url=https://list.example.org:21900/` and `master_pin=` (empty) in the launcher settings, and `masterPin=` (empty) in
  `listing.properties`. Both sides then use normal CA verification. Nothing else changes.

## For server hosts: switching public listing on

`Source\server_host\listing.properties` (copy it from `listing.properties.example` in the same folder; UTF-8):

| Key | Default | Meaning |
|---|---|---|
| `enabled` | `false` | `true` lists the server publicly. A missing file also means off. |
| `master` | `https://@DFI_VPS_HOST@:21900/` | The master list (HTTPS only). |
| `masterPin` | the official master's SHA-256 | Empty means normal CA check (a master with a public certificate). |
| `name` | - | 3-40 characters, shown in the list. |
| `description` | empty | Up to 300 characters. |
| `region` | empty | NA East, NA West, NA Central, South America, EU West, EU East, Asia, Oceania, Africa, Middle East, Other. |
| `maxPlayers` | 200 | Shown as players / max. "Full" means online >= max. |
| `website`, `discord` | empty | `https://...`; discord `https://discord.gg/<code>`. |
| `publicHost` | empty | DNS name or IPv4 players connect to. Empty means the address the master sees. |
| `gamePort`, `webPort`, `httpsPort` | 21000 / 21080 / 21443 | Only needed when the router forwards different outside ports. |

Requirements: TCP **21443 reachable from the internet** (the master checks it; the launcher needs it anyway). Keep
`secrets\listing_secret.txt` with your other secrets. If you lose it, the old entry expires within ~3 minutes, and the
server then registers again with a new secret. The web gate log `data\clanweb.log` shows `listing: ...` lines, e.g.
`listing: listed as @DFI_VPS_HOST@:21000` or the master's reason for refusing.

## Deploy steps (staged, not applied)

### (a) The master list on the VPS (`<vps>` = DFI_VPS_HOST, Ubuntu 24.04, `/opt/dfi`, user `dfi`)
The certificate and key were generated on the owner's PC (now in the secrets folder `<secrets>` = DFI_SECRETS_DIR, default
`local\secrets`, never in git; ECDSA P-256, valid until 2046, SAN = the VPS address and its DNS name). **Back up that folder.** The launcher pins this certificate,
so losing the key means rebuilding and resending the launcher.
```
REM on the PC (cmd or PowerShell), from 32bit\Server\master_list
ssh ubuntu@<vps> "mkdir -p /tmp/dfi-master"
scp master_list.py dfi-master.service master.example.json banlist.example.txt <secrets>\master_cert.pem <secrets>\master_key.pem ubuntu@<vps>:/tmp/dfi-master/
ssh ubuntu@<vps>
  sudo install -d -o dfi -g dfi -m 750 /opt/dfi/master /opt/dfi/master/secrets /opt/dfi/master/state
  cd /tmp/dfi-master
  sudo install -o dfi -g dfi -m 644 master_list.py /opt/dfi/master/
  sudo install -o dfi -g dfi -m 644 master.example.json /opt/dfi/master/master.json
  sudo install -o dfi -g dfi -m 640 banlist.example.txt /opt/dfi/master/banlist.txt
  sudo install -o dfi -g dfi -m 644 master_cert.pem /opt/dfi/master/secrets/
  sudo install -o dfi -g dfi -m 600 master_key.pem /opt/dfi/master/secrets/
  sudo install -o root -g root -m 644 dfi-master.service /etc/systemd/system/
  shred -u master_key.pem; rm -rf /tmp/dfi-master
  sudo ufw allow 21900/tcp comment 'DFI master server list'
  sudo systemctl daemon-reload && sudo systemctl enable --now dfi-master
  sudo -u dfi python3 -I /opt/dfi/master/master_list.py --config /opt/dfi/master/master.json --fingerprint   # must print 0C6D5C97...BE53A5
  curl -sk https://127.0.0.1:21900/api/health          # {"ok":true,"master":"1.0","servers":0}
  journalctl -u dfi-master -n 20
```
From the PC: `curl -sk https://<vps>:21900/api/servers`, or open the launcher's SERVER BROWSER tab ("0 servers").
If OVH's optional network firewall is active in the control panel, allow 21900/tcp there too.

### (b) Public listing for the VPS game server
See `Source\server_host\deploy_delivery\DEPLOY.md` section "VPS (Linux)". In short: apply `dfi_delivery_bundle.tar.gz` with
`linux/deploy.sh --apply ... clanweb` (only clanweb restarts), then create `/opt/dfi/Source/server_host/listing.properties`
with `enabled=true`.

### (c) The home server (Windows)
`Source\server_host\deploy_delivery\DEPLOY.md` section "Home (Windows)": copy the 15 staged classes, then
`stack.ps1 restart -Only clanweb`. Listing stays **off** until you create `listing.properties` with `enabled=true`.

## Tests

* `python -I 32bit\Server\master_list\test_master_list.py` runs 16 tests, ~15 s. Validation (good / 18 bad
  heartbeats), rate limiter, ban list, private address refused; over HTTPS: register + verify-back + list (online taken from
  the verified status), **spoof rejected** (foreign secret, wrong certificate, dead address, gate without listing),
  **secret** (hijack and removal with another secret refused, removal by the owner), **expiry** (gone after 200 s, re-verify
  drops a server that stopped publishing its key), **rate limit** (7th heartbeat = 429, list reads), limits (413/400/405/404,
  max per IP), ban list (drop + refuse), state survives a restart, plain HTTP refused. **Announcer:** the REAL web gate
  (`ClanWebHost`, scratch javac build, throwaway PKCS12 keystore, ports 18980/18981) announces to the master, gets verified
  back and listed, a renamed server is picked up live, `enabled=false` removes the entry and the key disappears from
  `/api/status`, and the secret is not in the log.
* Launcher: `test_launcher_qt.py` BrowserLogicTests + BrowserUiTests (part of the launcher's 41 tests).

## Possible later (design only, not built)
* **Peer exchange between servers**: every listed web gate keeps a table of verified peers (signed records, verify-back as
  here), announces itself to seeds and gossips random samples; the launcher asks 2-3 known servers instead of one master.
  Removes the single list host. (Prototyped 2026-10-22 and set aside by the owner: "All servers report to my server, my
  server broadcasts those servers to the list.")
* **Optional BitTorrent mainline DHT background discovery**: servers announce a fixed info-hash on the public DHT; launchers
  look it up to find servers without any seed, then verify each one as above.
