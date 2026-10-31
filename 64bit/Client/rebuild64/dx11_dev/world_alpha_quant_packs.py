"""EXPERIMENT ONLY (world scene): rebuild the fixed-function wrapper packs with 8-bit alpha-test quantization
into out_world/fixed_function_alphaq, leaving compile_fixed_function.py and out/fixed_function untouched.

Hypothesis from dfdx11_world_scene: D3D9 compares the alpha test on the 8-bit output alpha. Under perspective
interpolation a constant 1.0 COLOR alpha arrives as 0.99999994 in SM5, so ALPHAFUNC NOTEQUAL/ALPHAREF 255
(treepineshader*) wrongly ACCEPTS the transparent texels. Compare round(alpha*255) with round(ref*255).
Run normally (sibling import): python rebuild64/dx11_dev/world_alpha_quant_packs.py
"""
import types
from pathlib import Path

HERE = Path(__file__).resolve().parent
OLD_ALPHA = 'float alpha = saturate(result.a);'
OLD_REFERENCE = 'float reference = DF64FixedControl.z;'
source = (HERE / 'compile_fixed_function.py').read_text(encoding='utf-8')
if source.count(OLD_ALPHA) != 1 or source.count(OLD_REFERENCE) != 1:
    raise SystemExit('compile_fixed_function.py wrapper template changed; experiment not applied')
source = source.replace(OLD_ALPHA, 'float alpha = round(saturate(result.a) * 255.0f);')
source = source.replace(OLD_REFERENCE, 'float reference = round(DF64FixedControl.z * 255.0f);')
module = types.ModuleType('df64_fixed_function_alphaq')
module.__file__ = str(HERE / 'compile_fixed_function.py')
exec(compile(source, 'compile_fixed_function.py<alphaq>', 'exec'), module.__dict__)
output = HERE / 'out_world' / 'fixed_function_alphaq'
for effect in ['defaultshader', 'defaultshader_a', 'defaultshader_a_cw', 'tentshader', 'treepineshader', 'treepineshadervp',
               'armoursharp', 'prop_alphametal', 'sfx_nolight_textureanim_16f', *[f'terrain_new_{n}mat' for n in range(1, 8)],
               'water_coast', 'water_mud']:
    module.wrap(effect, output_root=output)
print('alpha-quantized experiment packs:', output)
