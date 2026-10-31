"""Isolate actual tree VS COLOR1 while preserving original alpha/silhouette.

This is a diagnostic shader and must never be selected for the playable renderer.
"""
import json
import re
import shutil
import sys
from compile_fixed_function import HERE, wrap

probe = 'texture' if '--texture' in sys.argv else 'diffuse' if '--diffuse' in sys.argv else 'dot' if '--dot' in sys.argv else 'color'
source_root = HERE/('out/tree_'+probe+'_sources')
output_root = HERE/('out/tree_'+probe+'_probe')
for name in ['treepineshader', 'treepineshadervp']:
    original = HERE/'out/original_effects'/name
    target = source_root/name
    target.mkdir(parents=True, exist_ok=True)
    source = (original/'original.hlsl').read_text(encoding='utf-8')
    source, count = re.subn(r'\bfloat4\s+PS\s*\(', 'float4 OriginalTreePS(', source)
    if count != 1:
        raise ValueError('tree signature changed')
    position = re.search(r'\btechnique\s+', source).start()
    diagnostic = '\nfloat4 PS(VS_OUTPUT input):COLOR{float4 original=OriginalTreePS(input);return float4(input.Light.xyz*.25+.5,original.a);}\n'
    if probe == 'texture':
        diagnostic = '\nfloat4 PS(VS_OUTPUT input):COLOR{float4 original=OriginalTreePS(input);return float4(tex2D(LinearSampler_2,input.Tex).rgb,original.a);}\n'
    if probe == 'diffuse':
        diagnostic = '\nfloat4 PS(VS_OUTPUT input):COLOR{float4 original=OriginalTreePS(input);return float4(input.Diff.rgb,original.a);}\n'
    if probe == 'dot':
        diagnostic = '\nfloat4 PS(VS_OUTPUT input):COLOR{float4 original=OriginalTreePS(input);float d=CalculateSpeneBumpPixelReflect(tex2D(LinearSampler_2,input.Tex).rgb,input.Light);return float4(d*.125+.5,d*.125+.5,d*.125+.5,original.a);}\n'
    source = source[:position]+diagnostic+source[position:]
    (target/'original.hlsl').write_text(source, encoding='utf-8')
    shutil.copyfile(original/'effect.json', target/'effect.json')
    description = json.loads((original/'effect.json').read_text(encoding='utf-8'))
    for program in description['programs']:
        if program.get('exit') == 0:
            filename = f"{program['index']}_{program['stage']}.cso"
            shutil.copyfile(original/filename, target/filename)
    wrap(name, source_root, output_root)
