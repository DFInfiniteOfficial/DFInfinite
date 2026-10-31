"""Original post-process effect packs for the DX11 post graph (post11_*, POST_PROCESS_IMPL.md).

Quality-3 selection (01226e10, ps_3_0 hardware): PP_Down4 / PP_Down2 / PP_Bloom4 / PP_FinalHDRL_3.
The original injects SSAO_ENABLE="1" and SHADER_MB_ENABLE="1" (013cbcc0 -> 01227a50) as D3DX macros for EVERY effect.
Here the macros are written as `#define NAME 1` lines in front of a COPY of the .teq (the D3DX macro list is applied
before the source text, which is what a leading #define does); copied .frag includes sit next to it. Original assets are
never edited. compile_original_effects.compile_effect (imported, not modified) preprocesses, compiles the ORIGINAL entry
points to SM5 and reflects them. Variants: mb_ssao (original default), mb, ssao, plain (the private A/B switches).
Output: out_post/post_effects/<variant>/<effect>/ (effect.json, effect.dfe, *.cso) and reports/post_effects.json.
"""
import hashlib
import json
import shutil
from pathlib import Path

import compile_original_effects as original

HERE = Path(__file__).resolve().parent
OUTPUT = HERE / 'out_post'
EFFECTS = ['pp_down4', 'pp_down2', 'pp_bloom4', 'pp_finalhdrl_3']
VARIANTS = {'mb_ssao': ['SSAO_ENABLE', 'SHADER_MB_ENABLE'], 'mb': ['SHADER_MB_ENABLE'], 'ssao': ['SSAO_ENABLE'], 'plain': []}


def main():
    summary = {'source': str(original.ASSETS), 'variants': {}}
    for variant, macros in VARIANTS.items():
        src = OUTPUT / 'post_src' / variant
        if src.exists():
            shutil.rmtree(src)
        src.mkdir(parents=True)
        for frag in original.ASSETS.glob('*.frag'):
            shutil.copyfile(frag, src / frag.name)
        results = []
        for effect in EFFECTS:
            asset = original.ASSETS / (effect + '.teq')
            header = ''.join('#define %s 1\n' % m for m in macros)
            (src / asset.name).write_bytes(header.encode('ascii') + asset.read_bytes())
            report = original.compile_effect(src / asset.name, OUTPUT / 'post_effects' / variant)
            programs = report['programs']
            results.append({'effect': asset.name, 'asset_sha256': hashlib.sha256(asset.read_bytes()).hexdigest(), 'macros': macros,
                            'preprocess_exit': report['preprocess_exit'],
                            'programs': [{'stage': p['stage'], 'entry': p['entry'], 'legacy_profile': p['legacy_profile'],
                                          'exit': p.get('exit'), 'sha256': p.get('sha256'), 'diagnostics': p.get('diagnostics', '')[:400]}
                                         for p in programs]})
        summary['variants'][variant] = results
    failures = [(v, r['effect'], p['entry']) for v, rs in summary['variants'].items() for r in rs for p in r['programs'] if p['exit'] != 0]
    summary['failures'] = failures
    (HERE / 'reports').mkdir(exist_ok=True)
    (HERE / 'reports/post_effects.json').write_text(json.dumps(summary, indent=1) + '\n', encoding='utf-8')
    print(json.dumps({'variants': list(VARIANTS), 'effects': EFFECTS, 'failures': failures}))
    return 1 if failures else 0


if __name__ == '__main__':
    raise SystemExit(main())
