def rc4(key, data):
    S = list(range(256)); j = 0
    for i in range(256):
        j = (j + S[i] + key[i % len(key)]) & 255; S[i], S[j] = S[j], S[i]
    i = j = 0; out = bytearray(len(data))
    for n, c in enumerate(data):
        i = (i + 1) & 255; j = (j + S[i]) & 255; S[i], S[j] = S[j], S[i]
        out[n] = c ^ S[(S[i] + S[j]) & 255]
    return bytes(out)
KEYS10 = {1:b'kaUfXlUujjmg0JGamJtP11m8EZhKPg4nur0hQ3sW',2:b'tAanVcl4tw6yEu8EH3gbAY11Rm3KtvRQ3s0K5l78',3:b'Utood9dRzY2ugHYi9jl9ug2UNytIIxjk6Ptouaig',4:b'wEhdfGXzbPYhmdIWAz8MGGbo39jXPCS6kuQO1v3b'}
