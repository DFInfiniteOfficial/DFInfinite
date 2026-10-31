#!/usr/bin/env bash
# [stats OOM 2026-10-23, Source/notes/stats_oom_watchdog.md] Install / update the host watchdog (as root):
#   sudo bash /opt/dfi/linux/install_watchdog.sh            install + enable the timer (checks every 60 s)
#   sudo bash /opt/dfi/linux/install_watchdog.sh --no-enable install only (try: sudo dfi-watchdog --dry-run)
#   sudo bash install_watchdog.sh /opt/dfi-arena | /opt/dfi-arena-staging
#        [audit3 L1-12] re-install only the root-owned script copy + log of the ARENA / STAGING watchdog (their units and
#        timers come from install_arena.sh / install_staging.sh and are not touched; nothing is enabled or started)
#   sudo systemctl disable --now dfi-watchdog.timer          switch it off again;  sudo touch /var/lib/dfi-watchdog/PAUSE = pause
# The script is copied root-owned to /usr/local/sbin/<name> (a root job must not run a file the dfi user can edit). Its log is
# root-owned in /var/log/<name>.log; <root>/data/watchdog.log becomes a symlink to it (the log watcher reads data/), the old
# dfi-owned file is appended to the new log (read as dfi) and kept as data/watchdog.log.old.
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT=/opt/dfi; ENABLE=1
for a in "$@"; do
  case "$a" in
    --no-enable) ENABLE=0 ;;
    /opt/dfi|/opt/dfi-arena|/opt/dfi-arena-staging) ROOT=$a ;;
    *) echo "usage: $0 [--no-enable] [/opt/dfi|/opt/dfi-arena|/opt/dfi-arena-staging]" >&2; exit 2 ;;
  esac
done
case "$ROOT" in
  /opt/dfi) NAME=dfi-watchdog ;;
  /opt/dfi-arena) NAME=dfi-arena-watchdog ;;
  /opt/dfi-arena-staging) NAME=dfi-arena-staging-watchdog ;;
esac
install -m 0755 -o root -g root "$HERE/watchdog.sh" /usr/local/sbin/$NAME
install -d -m 0755 -o root -g root /var/lib/$NAME
NEW=/var/log/$NAME.log; OLD=$ROOT/data/watchdog.log
[ -L "$NEW" ] && rm -f "$NEW"
touch "$NEW"; chown root:root "$NEW"; chmod 0644 "$NEW"
if [ -d "$ROOT/data" ]; then
  if [ -L "$OLD" ]; then
    [ "$(readlink "$OLD")" = "$NEW" ] || sudo -u dfi ln -sfn "$NEW" "$OLD"
  else
    if [ -f "$OLD" ]; then sudo -u dfi cat "$OLD" >> "$NEW"; sudo -u dfi mv -f "$OLD" "$OLD.old"; fi
    sudo -u dfi ln -sfn "$NEW" "$OLD"
  fi
fi
if [ "$ROOT" = /opt/dfi ]; then
  install -m 0644 -o root -g root "$HERE/dfi-watchdog.service" /etc/systemd/system/dfi-watchdog.service
  install -m 0644 -o root -g root "$HERE/dfi-watchdog.timer" /etc/systemd/system/dfi-watchdog.timer
  systemctl daemon-reload
  if [ "$ENABLE" = 1 ]; then systemctl enable --now dfi-watchdog.timer; fi
fi
echo "installed /usr/local/sbin/$NAME (root 0755), state /var/lib/$NAME, log $NEW (data/watchdog.log -> $(readlink "$OLD" 2>/dev/null || echo none))"
systemctl list-timers "$NAME.timer" --no-pager 2>/dev/null | head -3 || true
