"""Brute-force the client's AuthenticationResponse formula from one observed exchange.
Known: nonce N (16 bytes, from our 2009), account name, password (lobby block C), token (block A),
lobby id, and the 20-byte digest the real client sent (2010).
Tries SHA-1 over concatenations (length 1..5, with repeats) of candidate components in many encodings.
Usage: python -I find_auth_formula.py <nonce_hex> <digest_hex> <name> <password> <token> <lobbyid>
"""
import hashlib, itertools, struct, sys

nonce = bytes.fromhex(sys.argv[1].replace(" ", ""))
digest = bytes.fromhex(sys.argv[2].replace(" ", ""))
name, password, token, lobby = sys.argv[3], sys.argv[4], sys.argv[5], int(sys.argv[6])

def h(b): return hashlib.sha1(b).digest()
def hexs(b): return b.hex()

def variants(label, s):
    out = {}
    b = s.encode("utf-8")
    out[label] = b
    out[label + "+nul"] = b + b"\0"
    out[label + ".upper"] = s.upper().encode()
    out[label + ".lower"] = s.lower().encode()
    out[label + ".utf16"] = s.encode("utf-16-le")
    out["sha1(" + label + ")"] = h(b)
    out["sha1hex(" + label + ").upper"] = hexs(h(b)).upper().encode()
    out["sha1hex(" + label + ").lower"] = hexs(h(b)).lower().encode()
    out["sha1hex(" + label + ").upper+nul"] = hexs(h(b)).upper().encode() + b"\0"
    out["md5hex(" + label + ")"] = hashlib.md5(b).hexdigest().encode()
    out["md5hex(" + label + ").upper"] = hashlib.md5(b).hexdigest().upper().encode()
    return out

comps = {}
comps["N"] = nonce
comps["Nhex"] = nonce.hex().encode()
comps["Nhex.upper"] = nonce.hex().upper().encode()
comps.update(variants("name", name))
comps.update(variants("pw", password))
comps.update(variants("token", token))
comps["lobby.u32"] = struct.pack("<I", lobby)
comps["lobby.str"] = str(lobby).encode()
comps["sha1(name+pw)"] = h((name + password).encode())
comps["sha1hex(name+pw).upper"] = hexs(h((name + password).encode())).upper().encode()
comps["sha1hex(pw+name).upper"] = hexs(h((password + name).encode())).upper().encode()
comps["sha1hex(name.lower+pw).upper"] = hexs(h((name.lower() + password).encode())).upper().encode()
comps["sha1hex(name:pw).upper"] = hexs(h((name + ":" + password).encode())).upper().encode()

keys = list(comps.keys())
found = []
for n in range(1, 6):
    for combo in itertools.product(keys, repeat=n):
        data = b"".join(comps[k] for k in combo)
        if h(data) == digest:
            found.append(" | ".join(combo))
            print("MATCH:", found[-1])
        # also try with separators
    if found:
        break
if not found:
    # separators between components
    for sep in (b"\0", b":", b"\n", b" "):
        for n in range(2, 5):
            for combo in itertools.product(keys, repeat=n):
                if h(sep.join(comps[k] for k in combo)) == digest:
                    print("MATCH with sep %r:" % sep, " | ".join(combo)); found.append(combo)
            if found: break
        if found: break
print("done;", len(found), "match(es);", len(keys), "components")
