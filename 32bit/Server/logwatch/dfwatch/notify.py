"""Alert delivery: Windows toast on this PC, optional Discord webhook (URL read from a local secret file)."""
import json
import os
import subprocess
import sys
import urllib.request

TOAST_PS = r"""
$ErrorActionPreference = 'Stop'
[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] > $null
$t = [Windows.UI.Notifications.ToastNotificationManager]::GetTemplateContent([Windows.UI.Notifications.ToastTemplateType]::ToastText02)
$n = $t.GetElementsByTagName('text')
$n.Item(0).AppendChild($t.CreateTextNode($env:DFW_TITLE)) > $null
$n.Item(1).AppendChild($t.CreateTextNode($env:DFW_BODY)) > $null
$toast = [Windows.UI.Notifications.ToastNotification]::new($t)
[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}\WindowsPowerShell\v1.0\powershell.exe').Show($toast)
"""


def toast(title, body, log):
    if sys.platform != "win32":
        return False
    env = dict(os.environ, DFW_TITLE=title[:120], DFW_BODY=body[:240])
    try:
        p = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass",
                            "-Command", TOAST_PS], env=env, capture_output=True, timeout=30, creationflags=0x08000000)
        if p.returncode != 0:
            log("toast failed rc=%d %s" % (p.returncode, p.stderr.decode("utf-8", "replace")[:200]))
            return False
        return True
    except Exception as e:       # a notification must never break the watcher
        log("toast error: %r" % e)
        return False


def webhook_url(data_dir, configured=""):
    """DFI_DISCORD_WEBHOOK (passed in as configured), else the first webhook line of data\\discord_webhook.txt"""
    if configured and configured.startswith("https://") and "/api/webhooks/" in configured:
        return configured
    p = os.path.join(data_dir, "discord_webhook.txt")
    try:
        with open(p, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith("https://") and "/api/webhooks/" in line:
                    return line
    except OSError:
        pass
    return None


def discord(url, text, log):
    body = json.dumps({"username": "DFI logwatch", "content": text[:1900]}).encode()
    req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json", "User-Agent": "dfi-logwatch/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return 200 <= r.status < 300
    except Exception as e:
        log("discord error: %r" % e)
        return False
