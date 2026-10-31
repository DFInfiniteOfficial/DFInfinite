# DFI logwatch - read-only log watcher for the Darkfall Infinite VPS

Runs on the **second PC** (`DFI_LOGWATCH_REMOTE`), reads the VPS (`DFI_VPS_HOST`) through a restricted read-only login,
and writes reports. It **only watches and reports**: it never restarts, fixes or changes anything on the VPS.
Rules decide (deterministic). A local AI model only adds a plain-English summary *next to* the raw log lines.

```
VPS (root cron, every minute)                 second PC (per-user tasks, at logon)              this PC
 dfiwatch-collect -> /var/lib/dfiwatch  <--ssh (forced command, key "dfiwatch")--  DFI-Logwatch (python, every 60 s)
   status.txt, backups.txt, deploys/*             pull log:<name>:<offset> ...            |  rules -> inbox\*.md, STATUS.md,
   logs/<name> (filtered log mirror)                                                      |  events.jsonl, toast, (Discord)
 dfiwatch-ro   (the forced command)                                       DFI-LlamaServer (llama.cpp Vulkan, 127.0.0.1:8765)
                                                                                           |  pull_mirror.ps1 -> data\logwatch\
```

## Where things are
| what | where |
|---|---|
| source (this folder) | `32bit\Server\logwatch\` (git) |
| deployed copy | second PC `%USERPROFILE%\logwatch\app\` |
| reports (inbox) | second PC `...\logwatch\data\inbox\` : `STATUS.md` (always current), one `.md` per alert, `digest_YYYY-MM-DD.md` |
| event history / state / log | `...\data\events.jsonl`, `...\data\state\state.json`, `...\data\watcher.log` |
| mirror on this PC | `32bit\Client\Game\data\logwatch\` (run `32bit\Server\logwatch\pull_mirror.ps1`; git-ignored) |
| python | `...\logwatch\python\` (python.org 3.12.10 embeddable, per user, stdlib only) |
| model server | `...\logwatch\llama\llama-server.exe` (llama.cpp b11829 Vulkan), model `...\logwatch\models\granite-4.2-8b-Q4_K_M.gguf` |
| VPS login | `config.json` keeps `vps` empty: `DFI_VPS_HOST`, `DFI_WATCH_USER` (`dfiwatch`), `DFI_WATCH_SSH_KEY` (e.g. `~/.ssh/dfiwatch_ed25519`) as user environment variables on the second PC (or `dfi.local.env` in a workspace) |
| VPS side | user `dfiwatch`, `/usr/local/bin/dfiwatch-ro`, `/usr/local/sbin/dfiwatch-collect`, `/usr/local/sbin/dfiwatch-mirror`, `/etc/cron.d/dfiwatch`, `/var/lib/dfiwatch/` |

## Alerts: how they reach the owner
* Always: a Markdown file in the inbox (and the mirror on this PC), plus `STATUS.md`.
* **Urgent**: a Windows toast on the second PC (while someone is logged in there - auto-login makes that the normal case).
* **Discord** (optional, off until a webhook exists): see below.
* Severities: `urgent` (act now), `warning` (look soon), `info` (restarts that match a deploy, RESOLVED notices).
* Conditions (host down, disk low, backup late...) are reported once when they appear, once when they clear
  (`RESOLVED: ...`), and urgent ones are repeated at most hourly (`STILL: ...`). Log events have a cooldown per key.

### Adding the Discord webhook
1. In Discord: channel settings > Integrations > Webhooks > New Webhook > Copy Webhook URL.
2. On the second PC put the URL (one line, `https://discord.com/api/webhooks/...`) into
   `%USERPROFILE%\logwatch\data\discord_webhook.txt` (or set `DFI_DISCORD_WEBHOOK`). It is a secret: it lives only there, never in git.
   Example from this PC: `echo https://discord.com/api/webhooks/ID/TOKEN | ssh user@192.0.2.5 "cd logwatch\data && more > discord_webhook.txt"`
   (or just paste it into the file with Notepad).
3. Nothing to restart: the file is read on every alert. Urgent alerts and the daily digest go to Discord
   (`discord_min_severity` and `digest_to_discord` in `config.json` change that; `warning` also works).

## The rules (all in `dfwatch/rules.py`, thresholds in `DEFAULTS`, override in `config.json -> thresholds`)
| rule | severity |
|---|---|
| a host JVM (dbgate, stats, gl, gld, ai, webgate, clanweb, frontend) is not running for 2 snapshots in a row | urgent (warning if a deploy log changed < 10 min ago) |
| a host restarted (process start time changed) | warning (info if a deploy ran) |
| a host is running but its log is silent > 180 s (the `alive:` line comes every 30 s) | urgent |
| `FATAL` / `dfhost exiting rc=N` (rc 4 = OOM, 5 = error storm) | urgent |
| `errors=N` in the host `alive:` line rising (new errors); +600 in a cycle | warning / urgent |
| new distinct error signature (`ERROR #n (new: Class @ frame)`, `error summary:`, stderr traces, dbgate/clanweb exceptions); the ones present at first start are recorded as baseline, silently | warning (+AI summary) |
| OutOfMemoryError / GC overhead / cannot create thread | urgent |
| JVM heap >= 92 % twice in a row / >= 97 % three times (from the `heap used/max` lines) | warning / urgent |
| tick rate < 90 % / < 70 % of target, mean lateness > 20 ms, work > 80 % of the tick (gl and ai only; stats/gld/webgate jitter is info) | warning / urgent |
| save-all: `saverelay: save-all <not OK>` or a save line with fail/exception/timeout | urgent (+AI) |
| save-all slower than 30 s; no completed periodic save for 20 min / 40 min | warning / urgent |
| newest DB backup older than 45 min / 120 min; no backup files; newest < 20 % of the average of the previous five; `backup.log` problem lines | warning / urgent |
| root disk < 15 % / < 8 % free; memory available < 10 % / < 5 %; swap > 50 % used | warning / urgent |
| systemd `dfi`, `dfi-master`, `dfi-panel` not `active` | urgent |
| frontend: clients drop by >= 3 and >= 50 % between two 60-s reports; a node link `down` in 2 reports in a row; report silent > 5 min; >= 5 node-link drops in a cycle; "refused" counter rising | warning (link down: urgent) |
| web gate: `loginFailures` +5 / +20 in a cycle; `rateLimited` rising; request `timeouts` rising | warning / urgent |
| AI `spawnhealth:` line: spawnpoints with a player in range and no monsters >= 2 / >= 15; >= 20 spawn sensors stuck in WAITING_REG/UNREG; >= 5 `spawnhealth: FAIL` lines in a cycle (Source/notes/spawn_health.md) | warning / urgent; warning; warning |
| deploy logs (`deployment_backups/*/apply.log`): a line with `rc=<non-zero>`, a rollback, or FAILED/ERROR | urgent (+AI) |
| VPS snapshot older than 5 / 15 min (the root collector stopped); VPS unreachable for 3 cycles | warning / urgent |

AI (only these, max 3 per cycle, ~10 s each; the report is written first and the AI text added after):
new error signatures, FATAL, save failures, deploy failures, backup log problems, and the daily digest (08:00 local).
If the model server is down the reports say "AI unavailable" and everything else is unchanged.

## What the VPS user can do (and nothing else)
`dfiwatch`: no password, no sudo, no group `dfi`, no ACL on `/opt/dfi` (see "why a mirror" below). Its only key
is `restrict,command="/usr/local/bin/dfiwatch-ro"` (no pty, no forwarding, no agent, no X11), in a root-owned
`authorized_keys`. `dfiwatch-ro` accepts only `help | ls | tail <name> <off> | pull ... | status | backups | deploys | deploy <name> | disk`;
log names must match `[A-Za-z0-9_.-]+\.(log|log.err)`, so no paths. It serves root-written files in `/var/lib/dfiwatch`
(logs filtered of client packet hex dumps; deploy logs with passwords redacted).

**Why a mirror instead of ACLs on /opt/dfi:** `/opt/dfi` is 0750, but below it `Source/server_host/dbgate/` (account DB,
`objects.dat`) and `accounts/accounts.properties` are **world-readable** (0755 / 0644). Any ACL that lets `dfiwatch` traverse
`/opt/dfi` would therefore expose them. A root cron job copies only the new bytes of the log files instead.
(Suggested fix for the owner, not done by this tool: `chmod 750 dbgate accounts; chmod 640 accounts.properties*`.)

## Operating it
* Status any time: open `...\data\inbox\STATUS.md` (or the mirror). Heartbeat: `...\data\heartbeat.txt` (unix time, rewritten every cycle).
* One cycle by hand: `...\python\python.exe ...\app\run.py --once`. Digest now: `run.py --digest`.
* Tests: `python -m unittest discover -s tests` (from this folder, 39 rule tests); `python tests/demo_alert.py` runs the full alert path
  with the real local model against injected log lines.
* Stop: `schtasks /end /tn DFI-Logwatch` and `/tn DFI-LlamaServer` (they restart at the next logon or within 5 min
  because of the repeat trigger - to stop for good use the next line).
* **Uninstall (second PC):** `powershell -ExecutionPolicy Bypass -File %USERPROFILE%\logwatch\app\install\register_tasks.ps1 -Remove`,
  then delete `%USERPROFILE%\logwatch` and `%USERPROFILE%\.ssh\dfiwatch_ed25519*`.
* **Uninstall (VPS, as root):** `rm /etc/cron.d/dfiwatch /usr/local/bin/dfiwatch-ro /usr/local/sbin/dfiwatch-collect /usr/local/sbin/dfiwatch-mirror; rm -r /var/lib/dfiwatch /home/dfiwatch; userdel dfiwatch`.
* Re-install the VPS side: `vps/install_vps.sh <public key file>` (idempotent).

## Known quirks (found while building)
* Windows OpenSSH 9.5 on the second PC does not exit after longer answers when its stdin is NUL, and stalls above ~32 KB. The
  client (`fetch.py`) keeps stdin as a pipe closed after 1 s, writes output to a file, stops at the `#END` line, and the VPS
  answers are zlib-compressed and capped at 22 KB (catch-up takes several calls).
* The second PC had only ~4 GB of free Windows commit memory (unexplained, 57 GB committed with 8 GB in processes), so the
  8B model cannot be loaded fully onto the Arc card; `run_llama.cmd` falls back through `-ngl 99, 22, 12, 0`. After a reboot
  it may fit completely and run 3-4x faster.
