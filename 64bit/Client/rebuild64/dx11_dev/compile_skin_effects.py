"""Skinned-actor compatibility packs for the DX11 actor diagnostics (skin_* reports).

Reads the unwrapped audit pack out/original_effects/<name> (never edited) and writes
out_actor/skin_effects/<name>. Applies ONLY the two laws already established for the
SM1 prop materials (see compile_fixed_function.py / CLAUDE_DX11_HANDOFF.md):
  * vs_1_x COLOR outputs saturate before interpolation (paired COLOR probe, 21 cases);
  * ps_1_x/ps_2_x single-output pixel entry gets the verified fog/alpha wrapper.
Third law, ps_1_1 literal constants clip to [-1,+1] (legacy_constant_range.json), is applied
ONLY to effects in PS1_SOFT_BUMP: their D3DX31 assembly (reports/skin_d3d9_<effect>.asm, dumped by
dfdx11_actor_visual_tests) shows `def c0, 2, 2, 2` + `mad r1.xyz, t0, c0, c1(-1,0,-1)` for the
CalculateSpeneBumpPixelSoft normal decode, i.e. the same pattern as the tree lowering.
compile_fixed_function.py is not modified by this script (its wrapper template is reused verbatim).
Initialized uniform semantics come from the shared parser (compile_original_effects.py); the
former local re-recovery was removed once the audit packs kept them.
"""
import copy, hashlib, json, re, sys
from pathlib import Path
import compile_original_effects as original
import compile_fixed_function as fixed

HERE = Path(__file__).resolve().parent
SOURCE = HERE / 'out/original_effects'
OUTPUT = HERE / 'out_actor/skin_effects'
# effect -> bump-decode function whose `(Pixel-0.5)*2` / `Pixel.y*2` normal decode D3DX31 emits as
# `def c0, 2, 2, 2` + `mad rN.xyz, src, c0, c1(-1,0,-1)` under ps_1_1 (c0 clipped to 1 on hardware:
# reports/legacy_constant_range.json). Applied only after the dumped D3D9 asm of that effect
# (reports/skin_d3d9_<effect>.teq.asm, written by dfdx11_actor_visual_tests) is re-checked for the pattern.
PS1_BUMP_DECODE = {'standardanimation': 'CalculateSpeneBumpPixelSoft', 'standardanimationckey': 'CalculateSpeneBumpPixelSoft',
                   'animationelemental': 'CalculateSpeneBumpPixelSoft', 'animationfurskin': 'CalculateSpeneBumpPixel',
                   'sword1': 'CalculateSpeneBumpPixel', 'weaponswing': 'CalculateSpeneBumpPixel',
                   'armoursharp': 'CalculateSpeneBumpPixelReflect', 'eyeshader': 'CalculateSpeneBumpPixelReflect'}
PS1_SOFT_BUMP = set(PS1_BUMP_DECODE)
ASM = HERE / 'reports'


def asm_shows_decode(name):
    path = ASM / f'skin_d3d9_{name}.teq.asm'
    text = path.read_text(encoding='utf-8', errors='replace')
    ps = text[text.find('ps_1_1'):]
    if ('ps_1_1' not in text or not re.search(r'def c0, 2, 2, 2\b', ps) or not re.search(r'def c1, -1, -?0, -1\b', ps)
            or not re.search(r'mad [rt]\d\.xyz, [rt]\d, c0, c1', ps)):
        raise ValueError(f'{name}: dumped D3D9 asm {path.name} lacks the def c0=2 normal decode')
# Effects whose pass carries indexed fixed-function stage states. Only the three narrow forms below are
# claimed; each claim is re-verified per draw against the D3D9 device state after BeginPass by
# dfdx11_actor_visual_tests --effects (reports/skin_state_<effect>_<device>.json). Any other form stays
# unclaimed, so effect_state keeps rejecting the pass.
INDEXED_STAGE_EFFECTS = {'animationfurskin', 'animationalphaglowalternative'}
# Actor/equipment effects added after the first six (see reports/actor_effect_inventory.json).
EXTENDED = ['animationelemental', 'animationalphaglowmetal', 'animationfurskin', 'animationalphaglowalternative',
            'prop_alphametal', 'prop_alphametal_ccw', 'prop_alphametal_cw', 'sword1', 'alphaglowmetal', 'armoursharp',
            'defaultshader_a', 'eyeshader', 'hairshader', 'sfx_meshexplotion', 'sfx_meshexplotion_slow',
            'sfx_nolight_textureanim_4f', 'weaponlightning', 'weaponlightning_16f', 'weaponswing',
            'crystalshader_highlight', 'propshadertransparent', 'lavashadersoft']


def claim_indexed_stage_states(name, description, source):
    bound = {s for s, _ in re.findall(r'\bsampler\w*\s+(\w+)\s*=\s*sampler_state\s*\{([^}]*\btexture\s*=[^}]*)\}', source, re.I)}
    textures = dict(re.findall(r'\btexture\s+(\w+)\s*:\s*(\w+)\s*;', source))
    for technique in description['techniques']:
        for state_pass in technique['passes']:
            pixel = next(p for p in description['programs'] if p['index'] == state_pass['stages']['ps'])
            used = sorted({r['name'] for r in pixel['reflection'].get('resources', []) if r.get('type') == 2})
            for state in state_pass.get('indexed_states', []):
                key, index, value = state['name'].upper(), state['index'], state['value'].replace(' ', '')
                if key == 'TEXTURE' and re.fullmatch(r'[(<](\w+)[)>]', value):
                    variable = re.fullmatch(r'[(<](\w+)[)>]', value)[1]
                    unbound = [u for u in used if u not in bound]
                    if index != 0 or variable not in textures or len(unbound) != 1:
                        raise ValueError(f'{name}: Texture[{index}]={value} has no single unbound PS sampler {unbound}')
                    state['handler'] = (f'df64_actor_stage_texture: sampler {unbound[0]} <- {variable} ({textures[variable]}); '
                                        f'D3D9 CTAB s{index} + GetTexture({index}) checked per draw')
                elif key == 'TEXTURE' and value.upper() == 'NULL':
                    state['handler'] = f'df64_actor_stage_null: stage{index} unbound; D3D9 CTAB must have no sampler at s{index} (checked per draw)'
                elif key in ('ADDRESSU', 'ADDRESSV') and value.upper() == 'WRAP':
                    state['handler'] = f'df64_actor_stage_wrap: stage{index} {key} WRAP == DX11 WRAP sampler; D3D9 GetSamplerState checked per draw'


def lower_soft_bump(source, function_name='CalculateSpeneBumpPixelSoft'):
    function = re.search(r'\bfloat\s+' + function_name + r'\s*\([^)]*\)\s*\{.*?\n\}', source, re.S)
    if not function:
        raise ValueError('original soft bump function changed')
    body, count = re.subn(r'n\s*=\s*\(\s*Pixel\s*-\s*0\.5f?\s*\)\s*\*\s*2\s*;', 'n = Pixel + float3(-1,0,-1);', function[0])
    body, second = re.subn(r'n\s*\.\s*y\s*=\s*Pixel\s*\.\s*y\s*\*\s*2\s*;', 'n.y=Pixel.y;', body)
    if count != 1 or second != 1:
        raise ValueError('original soft bump normal decode changed')
    return source[:function.start()] + body + source[function.end():]


def build(name):
    source_dir, destination = SOURCE / name, OUTPUT / name
    destination.mkdir(parents=True, exist_ok=True)
    description = copy.deepcopy(json.loads((source_dir/'effect.json').read_text(encoding='utf-8')))
    source = (source_dir/'original.hlsl').read_text(encoding='utf-8').replace('\x00', '')
    # Initialized uniform semantics (`float4 DiffMaterial : REPGlobalMaterialDiffuse = {1,1,1,1};`,
    # AmbMaterial REPMaterialAmbient = {0,...}) are recorded by compile_original_effects.py itself
    # (uniform_semantics + uniform_defaults); this pack only verifies none is missing.
    missing = {k: v for k, v in re.findall(r'\b(\w+)\s*(?:\[[^]]+\])?\s*:\s*(RE\w+)\s*=', source)
               if description['uniform_semantics'].get(k) != v}
    if missing:
        raise RuntimeError(f'{name}: audit pack lacks initialized uniform semantics {sorted(missing)}')
    for program in description['programs']:
        if program.get('exit') != 0:
            raise RuntimeError(f'{name}: original stage {program["index"]} did not compile')
        index, stage = program['index'], program['stage']
        if stage == 'vs':
            if not re.fullmatch(r'vs_1_\w+', program['legacy_profile']):
                raise ValueError('COLOR saturation law only verified for vs_1_x')
            signature = re.search(r'\b(\w+)\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)', source)
            output_type, input_type = signature[1], signature[2]
            fields = next(body for struct_name, body in original.blocks(source, 'struct') if struct_name == output_type)
            colors = re.findall(r'\b(\w+)\s*:\s*COLOR\d*\s*;', fields)
            wrapper = '\n' + output_type + ' DF64Vertex(' + input_type + ' input){' + output_type + ' result=' + program['entry'] + '(input);'
            wrapper += ''.join(f'result.{field}=saturate(result.{field});' for field in colors) + 'return result;}\n'
            generated, entry, cso = destination/f'{index}_wrapped_vs.hlsl', 'DF64Vertex', destination/f'{index}_vs.cso'
            generated.write_text(source + wrapper, encoding='utf-8')
            status, diagnostics = original.run('compile', generated, cso, entry, 'vs_5_0')
            scope = 'SM1 vertex COLOR saturation before interpolation'
        else:
            if not re.fullmatch(r'ps_[12]_\w+', program['legacy_profile']):
                raise ValueError('fog wrapper only verified for ps_1_x/ps_2_x')
            # compile_fixed_function.wrap() is name-gated and owned elsewhere; extract its
            # wrapper template verbatim so the emitted fog/alpha code stays byte-identical.
            template = re.search(r"wrapper = f'''(.*?)'''", Path(fixed.__file__).read_text(encoding='utf-8'), re.S)[1]
            signature = re.search(r'\bfloat4\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)\s*:\s*COLOR\d*\b', source)
            member = None
            if signature:
                input_type = signature[1]
            else:
                # Struct return (e.g. animationghost STD_PS_OUTPUT): accepted ONLY when the struct has exactly
                # one member and it is float4 : COLOR/COLOR0. MRT (STD_PS_OUTPUT_3), DEPTH etc. fail loudly.
                signature = re.search(r'\b(\w+)\s+' + re.escape(program['entry']) + r'\s*\(\s*(\w+)\s+(\w+)\s*\)\s*\{', source)
                if not signature:
                    raise ValueError(f'{name}: unrecognised original pixel signature')
                output = next((body for struct_name, body in original.blocks(source, 'struct') if struct_name == signature[1]), None)
                members = re.findall(r'(\w+)\s+(\w+)\s*:\s*(\w+)\s*;', output or '')
                if len(members) != 1 or members[0][0] != 'float4' or members[0][2].upper() not in ('COLOR', 'COLOR0'):
                    raise ValueError(f'{name}: pixel struct return is not a single float4 COLOR0: {members}')
                member, input_type = members[0][1], signature[2]
            fields = next(body for struct_name, body in original.blocks(source, 'struct') if struct_name == input_type)
            fog = re.search(r'\b(\w+)\s*:\s*FOG\s*;', fields)
            wrapper = eval('f' + repr(template).replace('{{', '\x01').replace('}}', '\x02').replace('\x01', '{{').replace('\x02', '}}'),
                           {}, {'input_type': input_type, 'program': program, 'fog': fog})
            if member:
                call = program['entry'] + '(input);'
                if wrapper.count(call) != 1:
                    raise ValueError('fixed-function wrapper template changed')
                wrapper = wrapper.replace(call, program['entry'] + '(input).' + member + ';')
                scope_extra = f' ; single-member struct return .{member}'
            else:
                scope_extra = ''
            generated, entry, cso = destination/f'{index}_wrapped.hlsl', 'DF64FixedPixel', destination/f'{index}_ps.cso'
            pixel_source = source
            if name in PS1_SOFT_BUMP:
                if program['legacy_profile'] != 'ps_1_1':
                    raise ValueError('PS1 constant-range lowering requires ps_1_1')
                asm_shows_decode(name)
                pixel_source = lower_soft_bump(source, PS1_BUMP_DECODE[name])
                scope_extra += f' ; ps_1_1 def c0=2 clipped to 1 in {PS1_BUMP_DECODE[name]} (asm-verified)'
            generated.write_text(pixel_source + '\n' + wrapper, encoding='utf-8')
            status, diagnostics = original.run('compile', generated, cso, entry, 'ps_5_0')
            scope = 'SM1/2 vertex FOG, alpha comparison (same template as compile_fixed_function.py)' + scope_extra
        if status:
            raise RuntimeError(diagnostics)
        reflection = destination/f'{index}_{stage}.json'
        status, error = original.run('reflect', cso, reflection)
        if status:
            raise RuntimeError(error)
        program.update(original_entry=program['entry'], original_sha256=program['sha256'], entry=entry, exit=0,
                       sha256=hashlib.sha256(cso.read_bytes()).hexdigest(),
                       generated_source_sha256=hashlib.sha256(generated.read_bytes()).hexdigest(),
                       reflection=json.loads(reflection.read_text(encoding='utf-8')))
        description.setdefault('emulation', []).append({'program': index, 'scope': scope})
    if name in INDEXED_STAGE_EFFECTS:
        claim_indexed_stage_states(name, description, source)
        unclaimed = [f"{x['name']}[{x['index']}]" for t in description['techniques'] for q in t['passes'] for x in q.get('indexed_states', []) if not x['handler']]
        if unclaimed:
            raise RuntimeError(f'{name}: unclaimed indexed states {unclaimed}')
    (destination/'effect.json').write_text(json.dumps(description, indent=2) + '\n', encoding='utf-8')
    original.write_runtime_data(description, destination)
    print('Compiled skin compatibility pack:', name)


if __name__ == '__main__':
    for effect in sys.argv[1:] or ['animationalphametal', 'standardanimation', 'standardanimationckey', 'animface', 'defaultshader', 'animationghost', 'animorkface'] + EXTENDED:
        build(effect)
