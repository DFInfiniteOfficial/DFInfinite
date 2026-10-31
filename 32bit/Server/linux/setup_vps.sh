#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu 22.04 / 24.04 server (x86_64 or arm64) for Darkfall Infinite. Run as root:
#   bash setup_vps.sh
# Does: packages (Temurin 8 JDK from the Adoptium apt repo, rsync, unzip, ufw), user "dfi", /opt/dfi, firewall (SSH +
# 21000/21080/21443 only), the systemd unit and the backup cron job. It does NOT copy game data or the database
# (docs/LINUX_VPS.md steps 3-4) and does not start the stack.
set -eu
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
export DEBIAN_FRONTEND=noninteractive
. /etc/os-release
apt-get update -qq
apt-get install -y -qq wget gpg apt-transport-https ca-certificates rsync unzip ufw tzdata
install -d -m 0755 /etc/apt/keyrings
wget -qO - https://packages.adoptium.net/artifactory/api/gpg/key/public | gpg --dearmor --yes -o /etc/apt/keyrings/adoptium.gpg
echo "deb [signed-by=/etc/apt/keyrings/adoptium.gpg] https://packages.adoptium.net/artifactory/deb $VERSION_CODENAME main" \
    > /etc/apt/sources.list.d/adoptium.list
apt-get update -qq
apt-get install -y -qq temurin-8-jdk
java -version

id dfi >/dev/null 2>&1 || useradd --system --create-home --home-dir /home/dfi --shell /bin/bash dfi
install -d -o dfi -g dfi -m 0750 /opt/dfi

# Firewall: only SSH and the three public ports. The node links (31xxx) bind to 127.0.0.1 anyway; never open them.
ufw default deny incoming
ufw default allow outgoing
ufw allow OpenSSH
ufw allow 21000/tcp comment 'Darkfall Infinite game (Frontend)'
ufw allow 21080/tcp comment 'Darkfall Infinite clan/journal pages, status, patches (HTTP)'
ufw allow 21443/tcp comment 'Darkfall Infinite launcher accounts + patches (HTTPS)'
ufw --force enable
ufw status verbose

# Swap: a safety net for a JVM heap spike (not a substitute for RAM)
if ! swapon --show | grep -q .; then
  fallocate -l 4G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile && echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
echo "done. Next: copy the server files to /opt/dfi (docs/LINUX_VPS.md step 3), then:"
echo "  bash /opt/dfi/linux/stack_env_merge.sh /opt/dfi/linux/stack.env.main /opt/dfi/linux/stack.env --apply   # heaps + GC flags FIRST (the unit carries none)"
echo "  cp /opt/dfi/linux/dfi.service /etc/systemd/system/ && systemctl daemon-reload && systemctl enable --now dfi"
echo "  (crontab -u dfi -l 2>/dev/null; echo '*/30 * * * * /opt/dfi/linux/backup_db.sh >> /opt/dfi/data/backup.log 2>&1'; echo '17 4 * * * DFI_ROOT=/opt/dfi /opt/dfi/linux/housekeeping.sh >> /opt/dfi/data/housekeeping.log 2>&1') | crontab -u dfi -"
