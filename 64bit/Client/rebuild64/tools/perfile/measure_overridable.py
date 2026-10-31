# usage: python -I 64bit/Client/rebuild64/tools/perfile/measure_overridable.py
# Measures how many of the 9,485 game classes can be rebuilt ONE AT A TIME with their ORIGINAL names
# (each file alone against the jar) AND stay binary compatible with the jar, and writes
# Source/override/compilable_classes.txt. About 4 minutes on 16 threads.
#
#  1. Source/tools/compile_jar/test1048_compile.jar = test1048.jar with synthetic flags cleared
#     (desynth_jar.py; compile-only, never run the game with it).
#  2. PerFileCompile over java_merged and java_1048debug, against the plain jar AND the compile jar.
#  3. Files that fail in both trees: copy to a scratch tree, run the mechanical fixers
#     (apply_generic_fixes.py = raw-type casts, override_autofix.py = stripped throws clauses), recompile,
#     up to 3 rounds.
#  4. Compile the best copy of every clean file into Source/override/reports/all_classes and run
#     OverrideFinish (copies missing synthetic bridges/accessors from the jar, fails classes that lost a
#     real member). all_classes is then a ready "every class recompiled" overlay for a boot test.
#  5. Report + compilable_classes.txt.
import os, sys, shutil, subprocess, collections

import pathlib  # noqa: E402
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.CLIENT64.as_posix()        # 64-bit install root (jre, Build)
SRC = dfi.DECOMPILES.as_posix()       # java_merged, java_1048debug, build (old Source)
TOOLS = (dfi.REBUILD64 / "tools").as_posix()
OVR = dfi.CLIENT64.as_posix() + '/override'
J8 = dfi.jdk8().replace(os.sep, '/')
if not J8: sys.exit('no JDK 8 found: set DFI_JDK8 in dfi.local.env (see dfi.local.env.example)')
J8 += '/bin'
REP = OVR + '/reports'
JAR = ROOT + '/Build/All/test1048.jar'
CJAR = TOOLS + '/compile_jar/test1048_compile.jar'
LIBS = [ROOT + '/Build/All/Bin/' + j for j in ('commons-collections-3.1.jar', 'xercesImpl.jar', 'xmlParserAPIs.jar',
        'resin.jar', 'javax.servlet.jar', 'jgraph-2.0-java1.4.jar', 'swing-layout-1.0.4.jar')]
THREADS = '16'
SCR = REP + '/autofix_tree'
KEYWORD = {'do_', 'for_', 'if_', 'int_'}
NL = '\n'
TAB = '\t'
# the server host ships its own versions of these: an overlay must never shadow them
HOST_OWNED = ('grr', 'spenefett/util/jni/SFJNIUtils', 'spenefett/util/jni/SFJNStub')


def run(*a):
    r = subprocess.run(list(a), cwd=SRC, capture_output=True, text=True)
    if r.returncode != 0: sys.exit('failed: %s%s%s%s' % (a, NL, r.stdout, r.stderr))
    return r.stdout


def harness(lst, tsv, jar, log=None, outdir=None):
    a = [J8 + '/java', '-Xmx8g', '-cp', TOOLS + '/perfile', 'PerFileCompile', lst, tsv, THREADS, ';'.join([jar] + LIBS)]
    if outdir or log: a += [outdir or '-']
    if log: a += [log]
    print('  ' + run(*a).strip().split(NL)[-1])
    return {l.split(TAB)[0]: l.rstrip(NL).split(TAB) for l in open(tsv, encoding='utf-8')}


def rel(p):
    return p.split('/', 1)[1]


def main():
    os.makedirs(REP, exist_ok=True)
    if not os.path.exists(CJAR):
        os.makedirs(os.path.dirname(CJAR), exist_ok=True)
        print(run(sys.executable, '-I', TOOLS + '/desynth_jar.py', JAR, CJAR).strip())
    lists = {'java_merged': SRC + '/build/sources_java_merged.txt', 'java_1048debug': SRC + '/build/sources_game.txt'}
    res = {}
    for tree, lst in lists.items():
        for tag, jar in (('plain', JAR), ('desynth', CJAR)):
            print(tree, tag)
            res[tree, tag] = {rel(k): v for k, v in harness(lst, REP + '/perfile_%s_%s.tsv' % (tree, tag), jar).items()}
    files = sorted(res['java_merged', 'plain'])
    best = {}
    for r in files:
        if res['java_merged', 'desynth'][r][1] == '0': best[r] = 'java_merged'
        elif r in res['java_1048debug', 'desynth'] and res['java_1048debug', 'desynth'][r][1] == '0': best[r] = 'java_1048debug'
    # 3. mechanical fixes on what is left (the java_merged copy, else the CFR copy if it has fewer errors)
    left = [r for r in files if r not in best]
    if os.path.exists(SCR): shutil.rmtree(SCR)
    origin = {}
    for r in left:
        a = int(res['java_merged', 'desynth'][r][1]); b = int(res['java_1048debug', 'desynth'].get(r, ['', '999'])[1])
        t = 'java_merged' if a <= b else 'java_1048debug'
        origin[r] = t
        os.makedirs(os.path.dirname(SCR + '/' + r) or SCR, exist_ok=True)
        shutil.copyfile(SRC + '/' + t + '/' + r, SCR + '/' + r)
    lst = REP + '/autofix_list.txt'
    for rnd in range(1, 4):
        todo = [r for r in left if r not in best]
        open(lst, 'w', encoding='utf-8').write(NL.join(SCR + '/' + r for r in todo) + NL)
        log = REP + '/autofix_round%d.log' % rnd
        print('autofix round', rnd, len(todo), 'files')
        out = harness(lst, REP + '/autofix_round%d.tsv' % rnd, CJAR, log)
        newly = 0
        for p, v in out.items():
            r = p[len(SCR) + 1:]
            if v[1] == '0' and rnd > 1: best[r] = 'autofix:' + origin[r]; newly += 1
        if rnd > 1: print('  newly clean', newly)
        if rnd == 3: break
        print('  ' + run(sys.executable, '-I', TOOLS + '/apply_generic_fixes.py', log).strip())
        print('  ' + run(sys.executable, '-I', TOOLS + '/override_autofix.py', log).strip())

    # 4. compile the best copy of every clean file into one class dir, then the binary-compatibility gate
    def cls(r): return r[:-5].replace('/', '.')
    def path(r):
        return SCR + '/' + r if best[r].startswith('autofix') else SRC + '/' + best[r] + '/' + r
    allc = REP + '/all_classes'
    if os.path.exists(allc): shutil.rmtree(allc)
    blist = REP + '/best_list.txt'
    open(blist, 'w', encoding='utf-8').write(NL.join(path(r) for r in sorted(best)) + NL)
    print('compiling the best copies into', allc)
    harness(blist, REP + '/best_compile.tsv', CJAR, None, allc)
    for g in HOST_OWNED:
        d, b = os.path.split(allc + '/' + g)
        for fn in (os.listdir(d) if os.path.isdir(d) else []):
            if fn == b + '.class' or fn.startswith(b + '$'): os.remove(d + '/' + fn)
    r2 = subprocess.run([J8 + '/java', '-cp', TOOLS + '/perfile', 'OverrideFinish', JAR, allc, REP + '/binary_check.tsv'],
                        cwd=SRC, capture_output=True, text=True)
    print('  binary check: ' + r2.stdout.strip().split(NL)[-1])
    by_base = collections.defaultdict(list)   # every '$' prefix of a class name -> statuses
    for l in open(REP + '/binary_check.tsv', encoding='utf-8'):
        c, st = l.split(TAB)[:2]
        if st == 'FAIL': os.remove(allc + '/' + c + '.class')
        by_base[c].append(st)
        k = c.rfind('$')
        while k > 0:
            by_base[c[:k]].append(st)
            k = c.rfind('$', 0, k)
    def file_status(r):
        sts = by_base.get(r[:-5], [])
        if 'FAIL' in sts: return 'FAIL'
        if 'PATCHED' in sts: return 'PATCHED'
        if 'OK' in sts: return 'OK'
        return 'NEW' if sts else 'NONE'
    fst = {r: file_status(r) for r in best}

    # 5. report
    n = len(files)
    pm = sum(1 for r in files if res['java_merged', 'plain'][r][1] == '0')
    pd = sum(1 for r in files if res['java_1048debug', 'plain'].get(r, ['', '1'])[1] == '0')
    dm = sum(1 for r in files if res['java_merged', 'desynth'][r][1] == '0')
    dd = sum(1 for r in files if res['java_1048debug', 'desynth'].get(r, ['', '1'])[1] == '0')
    c = collections.Counter(v.split(':')[0] for v in best.values())
    kw = [r for r in best if r.split('/')[-1][:-5] in KEYWORD]
    good = [r for r in best if fst[r] in ('OK', 'PATCHED') and r not in kw]
    named = [r for r in good if '/' in r]
    fs = collections.Counter(fst.values())
    summary = [
        'files measured                                  %d' % n,
        'clean vs plain jar, java_merged                 %d' % pm,
        'clean vs plain jar, java_1048debug              %d' % pd,
        'clean vs compile jar, java_merged               %d' % dm,
        'clean vs compile jar, java_1048debug            %d' % dd,
        'best source per file (union + autofix)          %d  (%s)' % (len(best), ', '.join('%s %d' % kv for kv in sorted(c.items()))),
        'binary check of those files                     %s' % ', '.join('%s %d' % kv for kv in sorted(fs.items())),
        'OVERRIDABLE (compiles + binary compatible)      %d  (%.1f%% of %d; %d in named packages)' % (len(good), 100.0 * len(good) / n, n, len(named)),
    ]
    print(NL.join(summary))
    hdr = [
        'Game classes that can be rebuilt ONE AT A TIME with their ORIGINAL name and replace the jar copy (2026-10-20).',
        'Produced by Source/tools/perfile/measure_overridable.py; per-file details in Source/override/reports/.',
        'Columns: class <TAB> source <TAB> binary.',
        '  source  java_merged = compiles as-is from Source/java_merged;',
        '          autofix:<tree> = compiles after override.ps1 -AutoFix (raw-type casts, stripped throws clauses).',
        '  binary  OK = member set matches the jar; PATCHED = OverrideFinish copies synthetic bridges/accessors',
        '          from the jar or widens an access flag (override.ps1 always runs it).',
        'Every row needs the compile-only jar Source/tools/compile_jar/test1048_compile.jar on the javac class path',
        '(override.ps1 does this). Excluded: files that do not compile, keyword-renamed classes (do_/if_/...),',
        'and classes the binary check FAILs (missing non-synthetic member, e.g. a method literally named do).',
    ] + ['  ' + s for s in summary]
    with open(OVR + '/compilable_classes.txt', 'w', encoding='utf-8', newline=NL) as w:
        for s in hdr: w.write('# ' + s + NL)
        for r in sorted(good, key=cls):
            w.write(cls(r) + TAB + best[r] + TAB + fst[r] + NL)


if __name__ == '__main__':
    main()
