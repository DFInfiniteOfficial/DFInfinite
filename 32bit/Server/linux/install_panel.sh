#!/usr/bin/env bash
# Install (or remove) the admin panel on the Linux server as the systemd unit dfi-panel (HTTPS 21190, login required).
# Run as root after Source/admin_panel and these linux/ files are in /opt/dfi:
#   bash /opt/dfi/linux/install_panel.sh            state dir (0700, owner dfi), self-signed TLS certificate (once),
#                                                    unit enabled + started, ufw 21190/tcp, fail2ban jail
#   bash /opt/dfi/linux/install_panel.sh --remove   stop + disable the unit, close 21190, remove the jail (state is kept)
# The admin password is set separately (it is never passed on a command line):
#   sudo -u dfi python3 -I /opt/dfi/Source/admin_panel/panelctl.py set-password [--save-copy]   (type it, or pipe it in)
set -eu
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
ROOT=/opt/dfi
P=$ROOT/Source/admin_panel
S=$P/state
PORT=21190
# [2026-10-30] the VPS address: @DFI_VPS_HOST@ is filled in at deploy time (make_bundle.ps1 / render_vps_host.py from DFI_VPS_HOST
# in dfi.local.env); else PANEL_IP or DFI_VPS_HOST from the environment; none of them = STOP.
VPS_HOST="@DFI_VPS_HOST@"
T='@''DFI_VPS_HOST''@'
case "$VPS_HOST" in @*@) VPS_HOST="${DFI_VPS_HOST:-}" ;; esac
IP=${PANEL_IP:-$VPS_HOST}
[ "${1:-}" = "--remove" ] || case "$IP" in ''|@*@|*[!A-Za-z0-9.:-]*) echo "FATAL: the VPS address is not set (render linux/ with render_vps_host.py, or run with DFI_VPS_HOST=<VPS address>)" >&2; exit 1 ;; esac
NAME=${PANEL_NAME:-$(hostname -f)}
if [ "${1:-}" = "--remove" ]; then
  systemctl disable --now dfi-panel 2>/dev/null || true
  rm -f /etc/systemd/system/dfi-panel.service && systemctl daemon-reload
  ufw delete allow $PORT/tcp 2>/dev/null || true
  rm -f /etc/fail2ban/jail.d/dfi-panel.local /etc/fail2ban/filter.d/dfi-panel.conf
  systemctl reload fail2ban 2>/dev/null || true
  echo "panel removed (state kept in $S)"; exit 0
fi
install -d -o dfi -g dfi -m 0700 "$S" "$S/tls"
if [ ! -f "$S/tls/panel_cert.pem" ]; then
  sudo -u dfi sh -c "umask 077; openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -sha256 -days 825 -nodes \
    -subj '/CN=$NAME' -addext 'subjectAltName=IP:$IP,DNS:$NAME' -addext 'extendedKeyUsage=serverAuth' \
    -keyout '$S/tls/panel_key.pem' -out '$S/tls/panel_cert.pem'" 2>/dev/null
  echo "made a self-signed certificate for $IP / $NAME"
fi
openssl x509 -in "$S/tls/panel_cert.pem" -noout -fingerprint -sha256 -enddate
sudo -u dfi sh -c "umask 077; touch '$S/auth.log'"
sed "s|$T|$IP|g" "$ROOT/linux/dfi-panel.service" > /etc/systemd/system/dfi-panel.service   # --allow-host <the VPS address>
if grep -q "$T" /etc/systemd/system/dfi-panel.service; then echo "FATAL: dfi-panel.service still holds the address token" >&2; exit 1; fi
systemctl daemon-reload
systemctl enable dfi-panel
systemctl restart dfi-panel
ufw allow $PORT/tcp comment 'Darkfall Infinite admin panel (HTTPS, login required)'
if command -v fail2ban-client >/dev/null; then
  cp "$ROOT/linux/fail2ban/dfi-panel.conf" /etc/fail2ban/filter.d/dfi-panel.conf
  cp "$ROOT/linux/fail2ban/dfi-panel.local" /etc/fail2ban/jail.d/dfi-panel.local
  systemctl reload fail2ban || systemctl restart fail2ban
fi
sleep 2
systemctl --no-pager --lines=0 status dfi-panel || true
[ -f "$S/admin_password.json" ] || echo "NOTE: no admin password yet - set one with panelctl.py set-password (see the top of this file)"
echo "panel: https://$IP:$PORT/  and  https://$NAME:$PORT/"
