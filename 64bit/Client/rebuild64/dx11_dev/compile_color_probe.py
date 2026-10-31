from pathlib import Path
from compile_original_effects import run

root = Path(__file__).resolve().parent
source = root/'src/legacy_color_probe.fx'
output = root/'out/color_probe'
output.mkdir(parents=True, exist_ok=True)
for entry, profile in [('VS', 'vs_5_0'), ('ColorRange', 'ps_5_0'), ('DotRange', 'ps_5_0'), ('ReflectColor', 'ps_5_0')]:
    status, diagnostics = run('compile', source, output/(entry+'.cso'), entry, profile)
    if status:
        raise RuntimeError(diagnostics)
compat = output/'compat.fx'
compat.write_text(source.read_text(encoding='utf-8')+'\nOutput VSCompat(Input input){Output output=VS(input);output.diffuse=saturate(output.diffuse);output.light=saturate(output.light);return output;}\n', encoding='utf-8')
status, diagnostics = run('compile', compat, output/'VSCompat.cso', 'VSCompat', 'vs_5_0')
if status:
    raise RuntimeError(diagnostics)
print('Compiled isolated legacy COLOR stage probes; no original materials changed')
