# usage: python -I override_autofix.py <javac.log>
# Checked-exception fixes for single decompiled classes compiled against the original jar. Edits the files
# named in the log in place and never changes the number of lines (so the same log can feed
# apply_generic_fixes.py too). Both fixes leave the produced bytecode unchanged in shape:
#
# 1. "unreported exception X; must be caught or declared to be thrown"
#    The obfuscator stripped most `throws` clauses (Exceptions attributes) from the jar, so a method that
#    throws X in its body no longer declares it. Fix: add `throws X` to the enclosing method/constructor.
#    A throws clause is not part of the method descriptor, so linking against the jar is unaffected.
# 2. "exception X is never thrown in body of corresponding try statement"
#    Same cause seen from the caller: the callee lost its throws clause, so javac thinks the catch is dead.
#    Fix: put `if (false) { throw (X)null; }` right after the matching `try {`. javac's flow analysis counts
#    the throw, and code generation drops an if(false) block entirely, so no instruction is added.
import re, sys, collections

B = chr(92)
rx = re.compile(r'^(.+?\.java):(\d+): error: (.*)$')
unrep = re.compile(r'^unreported exception ([\w.$]+); must be caught or declared to be thrown$')
never = re.compile(r'^exception ([\w.$]+) is never thrown in body of corresponding try statement$')
ctl = re.compile(r'^\s*(?:\}\s*)?(?:if|for|while|switch|catch|synchronized|do|try|else|finally)\b')
decl = re.compile(r'^\s*(?:@\w+\s+)*(?:(?:public|protected|private|static|final|synchronized|abstract|native|strictfp)\s+)*'
                  r'(?:[\w.$<>\[\], ?]+\s+)?[\w$]+\s*\([^;]*\)\s*(?:throws\s+[\w.$,\s]+)?\{\s*$')


def strip_literals(line):
    """Blank out string and char literals so braces inside them are ignored."""
    out = []; q = None; esc = False
    for ch in line:
        if q:
            if esc: esc = False
            elif ch == B: esc = True
            elif ch == q: q = None
            out.append(' ')
        else:
            if ch in '"' + "'": q = ch; out.append(' ')
            else: out.append(ch)
    return ''.join(out)


def enclosing_openers(S, n, col):
    """Yield (line, col) of every '{' that encloses position (n, col), innermost first (0-based lines)."""
    depth = 0
    li, ci = n, col
    while li >= 0:
        s = S[li]
        rng = range(min(ci, len(s)) - 1, -1, -1)
        for k in rng:
            ch = s[k]
            if ch == '}': depth += 1
            elif ch == '{':
                if depth == 0: yield li, k
                else: depth -= 1
        li -= 1
        ci = len(S[li]) if li >= 0 else 0


def matching_open(S, li, ci):
    """Given a '}' at (li, ci), return the (line, col) of its '{'."""
    depth = 0
    while li >= 0:
        s = S[li]
        for k in range(ci, -1, -1):
            ch = s[k]
            if ch == '}': depth += 1
            elif ch == '{':
                depth -= 1
                if depth == 0: return li, k
        li -= 1
        ci = len(S[li]) - 1 if li >= 0 else 0
    return None


def add_throws(L, S, n, exc):
    for li, k in enclosing_openers(S, n - 1, 0):
        line = L[li]
        if ctl.match(S[li]) or not decl.match(S[li]):
            if re.match(r'^\s*(static\s*)?\{\s*$', S[li]): return False    # initializer block: cannot declare
            continue
        head = line[:k].rstrip()
        m = re.search(r'\bthrows\s+([\w.$,\s]+)$', head)
        simple = exc.split('.')[-1]
        if m:
            names = [x.strip().split('.')[-1] for x in m.group(1).split(',')]
            if simple in names: return False
            head = head + ', ' + exc
        else:
            head = head + ' throws ' + exc
        L[li] = head + ' ' + line[k:]
        S[li] = strip_literals(L[li])
        return True
    return False


def add_fake_throw(L, S, n, exc):
    s = S[n - 1]
    c = s.find('catch')
    if c < 0: return False
    li, ci = n - 1, s.rfind('}', 0, c)
    while True:
        if ci < 0:     # the closing brace is on an earlier line
            li -= 1
            if li < 0: return False
            ci = S[li].rfind('}')
            if ci < 0: return False
        o = matching_open(S, li, ci)
        if not o: return False
        ol, oc = o
        before = S[ol][:oc].rstrip()
        if before.endswith('try'):
            ins = ' if (false) { throw (' + exc + ')null; }'
            L[ol] = L[ol][:oc + 1] + ins + L[ol][oc + 1:]
            S[ol] = strip_literals(L[ol])
            return True
        if re.search(r'catch\s*\([^)]*\)$', before):   # a previous catch block: keep walking to the try
            li, ci = ol, S[ol].rfind('}', 0, oc)
            continue
        return False


def main(log):
    lines = open(log, encoding='utf-8', errors='replace').read().split('\n')
    todo = collections.defaultdict(list)
    for l in lines:
        m = rx.match(l.rstrip())
        if not m: continue
        f = m.group(1).replace(B, '/'); n = int(m.group(2)); msg = m.group(3)
        mm = unrep.match(msg)
        if mm: todo[f].append((n, 'throws', mm.group(1))); continue
        mm = never.match(msg)
        if mm: todo[f].append((n, 'fake', mm.group(1)))
    cnt = collections.Counter()
    for f, items in todo.items():
        L = open(f, encoding='utf-8', errors='surrogateescape').read().split('\n')
        S = [strip_literals(x) for x in L]
        for n, kind, exc in sorted(set(items)):
            ok = add_throws(L, S, n, exc) if kind == 'throws' else add_fake_throw(L, S, n, exc)
            cnt[kind + (' ok' if ok else ' skipped')] += 1
        open(f, 'w', encoding='utf-8', errors='surrogateescape').write('\n'.join(L))
    print(dict(cnt), sum(cnt.values()))


if __name__ == '__main__':
    main(sys.argv[1])
