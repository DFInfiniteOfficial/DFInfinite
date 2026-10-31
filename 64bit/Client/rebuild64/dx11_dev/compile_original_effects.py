"""Recover effect descriptions and compile original HLSL to SM5, without editing assets.

Effect state remains data: D3D11 must explicitly emulate fixed-function fog/alpha test.
Compiler acceptance is not a visual-parity result.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import struct

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
ASSETS = ROOT / 'data/dev/dfdata/xml-files/shaders'
TOOL = HERE / 'out/Release/dfdx11_shader_tool.exe'


def annotated_blocks(source, keyword):
    """Yield (name, annotation text or None, body). `keyword NAME < ... > { ... }` is the
    D3DX annotated form (e.g. pp_finalhdrl.teq techniques carry ScaleX/ScaleY)."""
    pattern = re.compile(r'\b' + keyword + r'\s+(\w+)\s*(?:<([^<>]*)>\s*)?\{')
    position = 0
    while match := pattern.search(source, position):
        depth, end = 1, match.end()
        while depth and end < len(source):
            depth += (source[end] == '{') - (source[end] == '}')
            end += 1
        if depth:
            raise ValueError('unclosed ' + keyword)
        yield match.group(1), match.group(2), source[match.end():end-1]
        position = end


def blocks(source, keyword):
    for name, annotation_text, body in annotated_blocks(source, keyword):
        if annotation_text is not None:
            raise ValueError(f'{keyword} {name} has annotations; use annotated_blocks')
        yield name, body


def annotations(text):
    """D3DX annotations `type name = value;` in authored order; anything else fails loudly."""
    if text is None:
        return []
    found = [{'type': t, 'name': n, 'value': v.strip()} for t, n, v in re.findall(r'\b(\w+)\s+(\w+)\s*=\s*([^;]+);', text)]
    if len(found) != text.count(';') or len({a['name'] for a in found}) != len(found):
        raise ValueError('unrecognised annotation: ' + ' '.join(text.split()))
    return found


def assignments(body):
    return {key: value.strip() for key, value in re.findall(r'\b(\w+)\s*=\s*([^;]+);', body)}


def indexed_assignments(body):
    """Stage/register-indexed states (Texture[0], TexCoordIndex[1], AddressU[0], ColorOp[n],
    VertexShaderConstantF[n] ...), authored order. Preserved verbatim; never executed here.
    `handler` stays empty unless a documented narrow lowering consumes the state."""
    found = [{'name': n, 'index': int(i), 'value': v.strip(), 'handler': ''}
             for n, i, v in re.findall(r'\b(\w+)\s*\[\s*(\d+)\s*\]\s*=\s*([^;]+);', body)]
    if len(found) != len(re.findall(r'\]\s*=', body)):
        raise ValueError('non-literal indexed effect state: ' + ' '.join(body.split())[:200])
    keys = [(a['name'].upper(), a['index']) for a in found]
    if len(set(keys)) != len(keys):
        raise ValueError('duplicate indexed effect state')
    return found


def run(*args):
    result = subprocess.run([str(TOOL), *map(str, args)], capture_output=True)
    return result.returncode, result.stderr.decode('utf-8', errors='replace').replace('\x00', '')


def write_runtime_data(report, out):
    """Lossless authored state and stage code; unsupported stages remain explicit."""
    # v2: + uniform_defaults, sampler/pass indexed states (name, index, value, handler),
    #     technique/pass annotations (type, name, value). See src/effect_data.cpp.
    data = bytearray(struct.pack('<II', 0x58454644, 2))

    def number(value):
        data.extend(struct.pack('<I', value))

    def string(value):
        encoded = value.encode('utf-8')
        number(len(encoded))
        data.extend(encoded)

    def assignments(values):
        number(len(values))
        for key, value in values.items():
            string(key)
            string(value)

    def indexed(values):
        number(len(values))
        for value in values:
            string(value['name'])
            number(value['index'])
            string(value['value'])
            string(value['handler'])

    def annotated(values):
        number(len(values))
        for value in values:
            for field in ['type', 'name', 'value']:
                string(value[field])

    string(report['effect'])
    assignments(report['uniform_semantics'])
    assignments(report['uniform_defaults'])
    assignments(report['textures'])
    number(len(report['samplers']))
    for sampler in report['samplers']:
        string(sampler['name'])
        assignments(sampler['states'])
        indexed(sampler['indexed_states'])
    number(len(report['programs']))
    for program in report['programs']:
        number(0 if program['stage'] == 'vs' else 1)
        for field in ['entry', 'profile', 'legacy_profile']:
            string(program[field])
        string(program.get('unsupported', '') or (program.get('diagnostics', '') if program.get('exit') else ''))
        code = (out / f"{program['index']}_{program['stage']}.cso").read_bytes() if program.get('exit') == 0 else b''
        number(len(code))
        data.extend(code)
    number(len(report['techniques']))
    for technique in report['techniques']:
        string(technique['name'])
        annotated(technique['annotations'])
        number(len(technique['passes']))
        for effect_pass in technique['passes']:
            string(effect_pass['name'])
            annotated(effect_pass['annotations'])
            assignments(effect_pass['states'])
            indexed(effect_pass['indexed_states'])
            for stage in ['vs', 'ps']:
                index = effect_pass['stages'].get(stage)
                number(index if isinstance(index, int) else 0xffffffff)
    (out / 'effect.dfe').write_bytes(data)


def compile_effect(path, destination):
    out = destination / path.stem
    out.mkdir(parents=True, exist_ok=True)
    flat = out / 'original.hlsl'
    code, messages = run('preprocess', path, flat)
    report = {'effect': path.name, 'source_sha256': hashlib.sha256(path.read_bytes()).hexdigest(),
              'preprocess_exit': code, 'warnings': messages, 'techniques': [], 'programs': []}
    if code:
        return report
    source = flat.read_text(encoding='utf-8').replace('\x00', '')
    flat.write_text(source, encoding='utf-8')
    # Preserve semantics as strings. Reflection supplies actual SM5 byte offsets and packing.
    # Declarations with an initializer (`float4 DiffMaterial : REPGlobalMaterialDiffuse = {1,1,1,1};`,
    # `texture Texture0 : REPTexture0 = NULL;`) keep their semantic; the authored initializer text
    # is kept in uniform_defaults (SM5 reflection also carries numeric defaults).
    declared = re.findall(r'\b(\w+)\s*(?:\[[^]]+\])?\s*:\s*(RE\w+)\s*(?:=\s*([^;]*?))?\s*;', source)
    report['uniform_semantics'] = {name: semantic for name, semantic, _ in declared}
    report['uniform_defaults'] = {name: default for name, _, default in declared if default}
    report['samplers'] = []
    for match in re.finditer(r'\bsampler\w*\s+(\w+)\s*=\s*sampler_state\s*\{([^}]+)\}\s*;', source):
        report['samplers'].append({'name': match[1], 'states': assignments(match[2]), 'indexed_states': indexed_assignments(match[2])})
    report['textures'] = {name: semantic for name, semantic in re.findall(r'\btexture\w*\s+(\w+)\s*:\s*(\w+)\s*(?:=\s*[^;]*?)?\s*;', source)}
    programs = {}
    for name, technique_annotations, technique in annotated_blocks(source, 'technique'):
        passes = []
        for pass_name, pass_annotations, body in annotated_blocks(technique, 'pass'):
            states = assignments(body)
            entry = {'name': pass_name, 'annotations': annotations(pass_annotations), 'states': states,
                     'indexed_states': indexed_assignments(body), 'stages': {}}
            for field, stage in [('VertexShader', 'vs'), ('PixelShader', 'ps')]:
                expression = states.get(field, '')
                match = re.fullmatch(r'compile\s+(\w+)\s+(\w+)\s*\((.*?)\)', expression, re.S)
                if not match:
                    entry['stages'][stage] = {'unsupported': expression or 'missing/inherited'}
                    continue
                old_profile, function, arguments = match.groups()
                key = (stage, function, arguments.strip())
                if key not in programs:
                    index = len(programs)
                    program = {'stage': stage, 'entry': function, 'legacy_profile': old_profile,
                               'arguments': arguments.strip(), 'profile': stage + '_5_0', 'index': index}
                    if arguments.strip():
                        program['unsupported'] = 'effect compile arguments require specialization'
                    else:
                        binary = out / f'{index}_{stage}.cso'
                        status, diagnostic = run('compile', flat, binary, function, stage + '_5_0')
                        program.update(exit=status, diagnostics=diagnostic)
                        if status == 0:
                            reflection = out / f'{index}_{stage}.json'
                            rc, error = run('reflect', binary, reflection)
                            if rc:
                                raise RuntimeError(error)
                            program['reflection'] = json.loads(reflection.read_text(encoding='utf-8'))
                            program['sha256'] = hashlib.sha256(binary.read_bytes()).hexdigest()
                    programs[key] = program
                entry['stages'][stage] = programs[key]['index']
            # Record required shader emulation explicitly. Never silently drop effect states.
            entry['requires_fog_emulation'] = states.get('FogEnable', '').upper() == 'TRUE'
            entry['requires_alpha_test_emulation'] = states.get('AlphaTestEnable', '').upper() == 'TRUE'
            passes.append(entry)
        report['techniques'].append({'name': name, 'annotations': annotations(technique_annotations), 'passes': passes})
    report['programs'] = list(programs.values())
    report['flattened_sha256'] = hashlib.sha256(flat.read_bytes()).hexdigest()
    write_runtime_data(report, out)
    (out / 'effect.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('effects', nargs='*')
    args = parser.parse_args()
    destination = HERE / 'out/original_effects'
    paths = [ASSETS / name for name in args.effects] if args.effects else sorted(ASSETS.glob('*.teq'))
    # Explicit allowlist root: this compiler never runs a legacy launcher or writes assets.
    for path in paths:
        if path.parent.resolve() != ASSETS.resolve() or path.suffix.lower() != '.teq':
            raise ValueError('effect must be a filename in the copied shader directory')
    results = [compile_effect(path, destination) for path in paths]
    programs = [p for effect in results for p in effect['programs']]
    summary = {'effects': len(results), 'preprocessed': sum(r['preprocess_exit'] == 0 for r in results),
               'programs': len(programs), 'compiled': sum(p.get('exit') == 0 for p in programs),
               'compile_failures': sum(p.get('exit', 0) != 0 for p in programs),
               'unsupported_specializations': sum('unsupported' in p for p in programs),
               'techniques': sum(len(r['techniques']) for r in results),
               'annotated_techniques': sum(bool(t['annotations']) for r in results for t in r['techniques']),
               'passes': sum(len(t['passes']) for r in results for t in r['techniques']),
               'passes_with_indexed_states': sum(bool(p['indexed_states']) for r in results for t in r['techniques'] for p in t['passes']),
               'indexed_pass_states': sum(len(p['indexed_states']) for r in results for t in r['techniques'] for p in t['passes']),
               'indexed_sampler_states': sum(len(s['indexed_states']) for r in results for s in r.get('samplers', [])),
               'initialized_uniforms': sum(len(r.get('uniform_defaults', {})) for r in results),
               'results': results,
               'limitation': 'SM5 compilation and recovered state only; fixed fog/alpha test and GPU appearance need verification'}
    report = HERE / 'reports/original_effects.json'
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text(json.dumps(summary, indent=2) + '\n', encoding='utf-8')
    print(json.dumps({k: v for k, v in summary.items() if k != 'results'}))


if __name__ == '__main__':
    main()
