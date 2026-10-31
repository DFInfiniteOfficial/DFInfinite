"""Dynamic-geometry effect packs (weather 0x233 render-box, tracer ribbons) for DX11 fx_* fixtures.

Reads the unwrapped audit packs out/original_effects/<name> (never edited) and writes
out_fx/fx_effects/<name> through compile_fixed_function.wrap (imported, not modified).
Only the already-proven law applies: ps_1_x single-output pixel entry gets the verified
SM1/2 vertex-FOG wrapper (73,746 paired checks). These vertex shaders pass COLOR through
from D3DCOLOR in [0,1], so the vs_1_x COLOR saturation wrapper is not needed (copied as-is).
"""
from pathlib import Path
import compile_fixed_function as fixed

HERE = Path(__file__).resolve().parent
OUTPUT = HERE / 'out_fx/fx_effects'
# Particles (quadparticle / eparticle T0+T1): FOG + alpha-test wrapper on ps_1_1, and the vs_1_1 COLOR saturation
# wrapper (their vertex colour lerps StartColor/EndColor plus turbulence, which can leave [0,1]).
EFFECTS = ['boxlines', 'boxlinesimpact', 'tracershader', 'quadparticle', 'eparticle']



def claim_particle_stages(name):
    """quadparticle/eparticle T0/T1: identical duplicate states folded; eparticle authors Texture[0]=<Tex0> and identity TexCoordIndex[0]=0/[1]=1. Narrow, checked lowering:
    the texture is the one the PS samples (LinearSampler; fx_particle11 caller binds REPTextureDirect there) and the
    identity indices equal the D3D9 defaults (ignored with vertex shaders). Anything else stays unclaimed."""
    import json
    destination = OUTPUT / name
    description = json.loads((destination/'effect.json').read_text(encoding='utf-8'))
    for technique in description['techniques']:
        for state_pass in technique['passes']:
            # Duplicate assignments with the SAME value (e.g. AlphaBlendEnable=TRUE and AlphablendEnable=True): D3DX
            # applies both, identically; keep the first. Differing duplicates stay an error.
            seen, kept = {}, {}
            for key, value in state_pass['states'].items():
                folded, compact = key.upper(), ''.join(value.split()).upper()
                if folded in seen:
                    if seen[folded] != compact:
                        raise ValueError(f'{name}: conflicting duplicate pass state {key}')
                    continue
                seen[folded] = compact
                kept[key] = value
            state_pass['states'] = kept
            for state in state_pass.get('indexed_states', []):
                key, index, value = state['name'].lower(), state['index'], state['value'].replace(' ', '')
                if key == 'texture' and index == 0 and value == '<Tex0>':
                    state['handler'] = 'df64_fx_stage_texture: sampler LinearSampler <- Tex0 (REPTextureDirect); bound by fx_particle11 caller'
                elif key == 'texcoordindex' and value == str(index):
                    state['handler'] = f'df64_fx_identity_texcoord: stage{index} index {index} == D3D9 default (ignored with vertex shaders)'
                else:
                    raise ValueError(f'{name}: unrecovered indexed state {state}')
    (destination/'effect.json').write_text(json.dumps(description, indent=2)+chr(10), encoding='utf-8')
    fixed.original.write_runtime_data(description, destination)


if __name__ == '__main__':
    for effect in EFFECTS:
        fixed.wrap(effect, output_root=OUTPUT)
    claim_particle_stages('quadparticle')
    claim_particle_stages('eparticle')
