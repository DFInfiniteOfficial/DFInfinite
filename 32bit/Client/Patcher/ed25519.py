r"""Ed25519 signatures (RFC 8032), pure Python, standard library only.

Used to sign the OFFICIAL Darkfall Infinite base manifest and launcher builds (Source\patcher\dfi_sign.py, owner side) and
to verify them in the launcher (dfi_content.verify_signed). Python's stdlib has no Ed25519, and the launcher ships without
third-party packages, so this is the textbook algorithm on extended twisted-Edwards coordinates: correct, not constant
time. That is fine for VERIFYING (public data). Signing happens only on the owner's own PC.
Checked against the RFC 8032 section 7.1 test vectors and against OpenSSL (test_delivery.py).

    pub = public_key(seed32)                 # 32-byte public key from a 32-byte secret seed
    sig = sign(seed32, message)              # 64 bytes
    ok  = verify(pub, message, sig)          # True / False (never raises for bad input)
"""
import hashlib

p = 2 ** 255 - 19
q = 2 ** 252 + 27742317777372353535851937790883648493


def _inv(x):
    return pow(x, p - 2, p)


d = -121665 * _inv(121666) % p
_I = pow(2, (p - 1) // 4, p)


def _xrecover(y, sign):
    if y >= p:
        return None
    xx = (y * y - 1) * _inv(d * y * y + 1) % p
    if xx == 0:
        return None if sign else 0
    x = pow(xx, (p + 3) // 8, p)
    if (x * x - xx) % p != 0:
        x = x * _I % p
    if (x * x - xx) % p != 0:
        return None
    if (x & 1) != sign:
        x = p - x
    return x


_By = 4 * _inv(5) % p
_Bx = _xrecover(_By, 0)
B = (_Bx, _By, 1, _Bx * _By % p)
_ZERO = (0, 1, 1, 0)


def _add(P, Q):
    A = (P[1] - P[0]) * (Q[1] - Q[0]) % p
    Bv = (P[1] + P[0]) * (Q[1] + Q[0]) % p
    C = 2 * P[3] * Q[3] * d % p
    D = 2 * P[2] * Q[2] % p
    E, F, G, H = Bv - A, D - C, D + C, Bv + A
    return (E * F % p, G * H % p, F * G % p, E * H % p)


def _mul(s, P):
    Q = _ZERO
    while s > 0:
        if s & 1:
            Q = _add(Q, P)
        P = _add(P, P)
        s >>= 1
    return Q


def _equal(P, Q):
    return (P[0] * Q[2] - Q[0] * P[2]) % p == 0 and (P[1] * Q[2] - Q[1] * P[2]) % p == 0


def _compress(P):
    zi = _inv(P[2])
    x, y = P[0] * zi % p, P[1] * zi % p
    return int.to_bytes(y | ((x & 1) << 255), 32, "little")


def _decompress(s):
    if len(s) != 32:
        return None
    y = int.from_bytes(s, "little")
    sign = y >> 255
    y &= (1 << 255) - 1
    x = _xrecover(y, sign)
    if x is None:
        return None
    return (x, y, 1, x * y % p)


def _h(m):
    return int.from_bytes(hashlib.sha512(m).digest(), "little") % q


def _expand(seed):
    if len(seed) != 32:
        raise ValueError("Ed25519 secret seed must be 32 bytes")
    h = hashlib.sha512(seed).digest()
    a = int.from_bytes(h[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    return a, h[32:]


def public_key(seed):
    a, _ = _expand(seed)
    return _compress(_mul(a, B))


def sign(seed, msg):
    a, prefix = _expand(seed)
    A = _compress(_mul(a, B))
    r = _h(prefix + msg)
    Rs = _compress(_mul(r, B))
    s = (r + _h(Rs + A + msg) * a) % q
    return Rs + int.to_bytes(s, 32, "little")


def verify(public, msg, sig):
    try:
        if len(public) != 32 or len(sig) != 64:
            return False
        A = _decompress(public)
        R = _decompress(sig[:32])
        if A is None or R is None:
            return False
        s = int.from_bytes(sig[32:], "little")
        if s >= q:
            return False
        h = _h(sig[:32] + public + msg)
        return _equal(_mul(s, B), _add(R, _mul(h, A)))
    except (TypeError, ValueError):
        return False
