r"""Darkfall Infinite - make the server's release secrets (once). The 64-bit server's own copy (2026-10-30) of the 32-bit
tool; install_dfi64.sh runs it with --dir <root>/secrets on the server. Default folder: the workspace's secrets folder
(DFI_SECRETS_DIR, default local\secrets, untracked); on a server (no workspace around the script) ..\secrets next to it.

  python3 -I linux/make_release_secrets.py --dir /opt/dfi64/secrets [--host play.example.org] [--ip 203.0.113.7]
  python -I ...\make_release_secrets.py --show            (print paths + the certificate fingerprint, change nothing)

Writes (never overwrites an existing file unless --force-<what> is given):
  shared_password.txt        the internal shared password (replaces "testpass"): clanweb passwordFile= and the Frontend's
                             -Ddfhost.password (stack.ps1 reads it). Only accounts WITHOUT their own password use it.
  tls_keystore_password.txt  the password of the PKCS12 keystore below
  tls_keystore.p12           the web gate's HTTPS key + self-signed certificate (RSA 2048, SHA-256, 20 years)
  tls_cert.pem               the certificate alone (public; handy for a browser or curl --cacert)
  tls_fingerprint.txt        SHA-256 of the certificate (64 upper-hex chars, public): the launcher pins exactly this, and
                             build_player_package.py writes it into the package (player_defaults.json "tls_pin")

A NEW certificate (--force-cert) breaks every launcher that pinned the old one: players then need a new package (or Advanced >
Certificate pin cleared). Keep tls_keystore.p12 + its password backed up (not in git).
The certificate's host names only matter for browsers (the launcher pins the fingerprint, not the name).
Standard library + the JDK's keytool (the workspace's JDK 8 (DFI_JDK8 / auto-detected) by default, --keytool to change).
"""
import argparse
import base64
import hashlib
import os
import secrets
import pathlib
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
# workspace paths when the script sits in the workspace; a copy on the VPS has no dfi_paths.py and passes --dir / --keytool
_ws = next((p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file()), None)
if _ws:
    sys.path.insert(0, str(_ws))
    import dfi_paths as dfi
    SECRETS = str(dfi.SECRETS)
    KEYTOOL = os.path.join(dfi.jdk8(), "bin", "keytool.exe") if dfi.jdk8() else "keytool"
else:
    SECRETS = os.path.normpath(os.path.join(HERE, "..", "secrets"))
    KEYTOOL = "keytool"
ALIAS = "dfweb"


def write_secret(path, value):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="ascii", newline="\n") as f:
        f.write(value + "\n")


def read_first_line(path):
    with open(path, "r", encoding="utf-8-sig") as f:
        return f.readline().strip()


def pem_to_der(pem):
    body = "".join(l.strip() for l in pem.splitlines() if l.strip() and not l.startswith("-----"))
    return base64.b64decode(body)


def fingerprint_of_pem(pem):
    return hashlib.sha256(pem_to_der(pem)).hexdigest().upper()


def run_keytool(keytool, args, storepass):
    env = dict(os.environ)
    env["DF_KS_PASS"] = storepass          # keytool -storepass:env keeps the password off the command line
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    r = subprocess.run([keytool] + args, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                       creationflags=flags)
    if r.returncode != 0:
        sys.exit("keytool failed (%d): %s" % (r.returncode, r.stdout.strip()[-400:]))
    return r.stdout


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dir", default=SECRETS, help="secrets folder (default %(default)s)")
    ap.add_argument("--host", action="append", default=[], help="DNS name for the certificate (repeatable)")
    ap.add_argument("--ip", action="append", default=[], help="IPv4 for the certificate (repeatable; 127.0.0.1 is always in)")
    ap.add_argument("--keytool", default=KEYTOOL)
    ap.add_argument("--force-shared", action="store_true", help="make a new shared password")
    ap.add_argument("--force-cert", action="store_true", help="make a new keystore + certificate (breaks pinned launchers)")
    ap.add_argument("--show", action="store_true", help="only print what exists")
    a = ap.parse_args()
    d = os.path.abspath(a.dir)
    shared = os.path.join(d, "shared_password.txt")
    kspw = os.path.join(d, "tls_keystore_password.txt")
    ks = os.path.join(d, "tls_keystore.p12")
    pem = os.path.join(d, "tls_cert.pem")
    fpf = os.path.join(d, "tls_fingerprint.txt")
    if a.show:
        for p in (shared, kspw, ks, pem, fpf):
            print("%-8s %s" % ("exists" if os.path.isfile(p) else "MISSING", p))
        if os.path.isfile(fpf):
            print("certificate SHA-256: " + read_first_line(fpf))
        return 0
    os.makedirs(d, exist_ok=True)
    gi = os.path.join(d, ".gitignore")
    if not os.path.isfile(gi):
        with open(gi, "w", encoding="ascii", newline="\n") as f:
            f.write("# everything in here is secret (the repo .gitignore ignores the folder too)\n*\n")

    if not os.path.isfile(shared) or a.force_shared:
        write_secret(shared, secrets.token_urlsafe(24))
        print("wrote %s (new shared password)" % shared)
    else:
        print("kept  %s" % shared)

    if not os.path.isfile(ks) or a.force_cert:
        if not os.path.isfile(a.keytool):
            sys.exit("keytool not found: %s (--keytool)" % a.keytool)
        pw = secrets.token_urlsafe(24)
        write_secret(kspw, pw)
        for p in (ks, pem, fpf):
            if os.path.exists(p):
                os.replace(p, p + ".old")
        san = ["dns:localhost", "ip:127.0.0.1"] + ["dns:" + h for h in a.host] + ["ip:" + i for i in a.ip]
        cn = a.host[0] if a.host else (a.ip[0] if a.ip else "Darkfall Infinite")
        run_keytool(a.keytool, ["-genkeypair", "-alias", ALIAS, "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
                                "-validity", "7300", "-dname", "CN=%s, O=Darkfall Infinite" % cn.replace(",", " "),
                                "-ext", "SAN=" + ",".join(san), "-storetype", "PKCS12", "-keystore", ks,
                                "-storepass:env", "DF_KS_PASS", "-keypass:env", "DF_KS_PASS", "-noprompt"], pw)
        print("wrote %s (new certificate, SAN %s)" % (ks, ",".join(san)))
    else:
        print("kept  %s" % ks)
        pw = read_first_line(kspw)
    out = run_keytool(a.keytool, ["-exportcert", "-rfc", "-alias", ALIAS, "-storetype", "PKCS12", "-keystore", ks,
                                  "-storepass:env", "DF_KS_PASS"], pw)
    start = out.find("-----BEGIN CERTIFICATE-----")
    if start < 0:
        sys.exit("keytool -exportcert gave no PEM: " + out[:200])
    cert_pem = out[start:].strip() + "\n"
    with open(pem, "w", encoding="ascii", newline="\n") as f:
        f.write(cert_pem)
    fp = fingerprint_of_pem(cert_pem)
    with open(fpf, "w", encoding="ascii", newline="\n") as f:
        f.write(fp + "\n")
    print("certificate SHA-256 (the launcher pins this): " + fp)
    return 0


if __name__ == "__main__":
    sys.exit(main())
