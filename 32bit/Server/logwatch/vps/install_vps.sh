#!/bin/bash
# install_vps.sh - one-time root install of the read-only log user. Idempotent.
# Usage: sudo bash install_vps.sh <pubkey-file>
# Changes: creates user dfiwatch; /var/lib/dfiwatch snapshot dir; cron.d entry;
# two scripts. Does NOT touch sshd_config, ufw, game files, or group dfi.
set -eu
HERE="$(cd "$(dirname "$0")" && pwd)"
PUB=$(cat "$1")
id dfiwatch >/dev/null 2>&1 || useradd --system --home-dir /home/dfiwatch --no-create-home --shell /bin/bash --comment "read-only log watcher" dfiwatch
usermod -p '*' dfiwatch                       # no password login at all
install -d -o root -g root -m 0755 /home/dfiwatch /home/dfiwatch/.ssh /var/lib/dfiwatch
install -m 0755 -o root -g root "$HERE/dfiwatch-ro" /usr/local/bin/dfiwatch-ro
install -m 0755 -o root -g root "$HERE/dfiwatch-collect" /usr/local/sbin/dfiwatch-collect
# key: restricted (no pty / forwarding / agent / X11 / user-rc), forced read-only dispatcher;
# root-owned so the user cannot edit it
echo "restrict,command=\"/usr/local/bin/dfiwatch-ro\" $PUB" > /home/dfiwatch/.ssh/authorized_keys
chown root:root /home/dfiwatch/.ssh/authorized_keys; chmod 0644 /home/dfiwatch/.ssh/authorized_keys
# NO ACLs on /opt/dfi: dbgate/ and accounts.properties below it are world readable, so traversal would expose them.
# Logs reach the user through the root-written mirror (dfiwatch-mirror, run by dfiwatch-collect every minute).
install -m 0755 -o root -g root "$HERE/dfiwatch-mirror" /usr/local/sbin/dfiwatch-mirror
printf '%s\n' '# dfiwatch snapshot for the read-only log watcher (status, backups listing, deploy logs). Read-only on the game.' \
  '* * * * * root /usr/local/sbin/dfiwatch-collect >/dev/null 2>&1' > /etc/cron.d/dfiwatch
chmod 0644 /etc/cron.d/dfiwatch
/usr/local/sbin/dfiwatch-collect
echo INSTALLED
