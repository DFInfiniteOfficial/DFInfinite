"""Admin password for the panel: stored only as a salted scrypt hash (state/admin_password.json, mode 0600 on Linux).

    hash_password(pw) -> dict      verify_password(pw, rec) -> bool (constant time)
"""
import hashlib
import hmac
import json
import os
import secrets

N, R, P = 2 ** 15, 8, 1          # ~32 MB and ~0.1 s per check: slow for a guesser, fine for a login
MAXMEM = 128 * 2 ** 20


def hash_password(pw):
    salt = secrets.token_bytes(16)
    h = hashlib.scrypt(pw.encode("utf-8"), salt=salt, n=N, r=R, p=P, maxmem=MAXMEM, dklen=32)
    return {"algo": "scrypt", "n": N, "r": R, "p": P, "salt": salt.hex(), "hash": h.hex()}


def verify_password(pw, rec):
    if not rec or rec.get("algo") != "scrypt":
        hashlib.scrypt(b"x", salt=b"0" * 16, n=N, r=R, p=P, maxmem=MAXMEM, dklen=32)   # same cost either way
        return False
    try:
        h = hashlib.scrypt(pw.encode("utf-8"), salt=bytes.fromhex(rec["salt"]), n=int(rec["n"]), r=int(rec["r"]),
                           p=int(rec["p"]), maxmem=MAXMEM, dklen=32)
    except (ValueError, KeyError, TypeError):
        return False
    return hmac.compare_digest(h.hex(), rec.get("hash", ""))


def load(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def save(path, rec):
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(rec, f)
    os.replace(tmp, path)
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
