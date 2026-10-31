"""Compile original animation templates and animation state templates (read-only data -> rebuild64 assets).

Evidence for the semantics (JavaDump):
  avq.java  SFAnimationTemplateParser: SFWorldMeshObject -> FileName; state template reference.
  cqs.java  state template parser: loads xml-files/object/animation/states/<name>; accepts version (0,2) and
            (0,3) only; (0,3) reads AnimationState attributes ID, Loop, Partial, Duration, RemovePartial, SetName,
            PlaybackType, Speed, StopAtPosition, FallbackState, StopPositionNormalized (0.7 < f < 0.95 -> 0.95),
            AlternativeSets, ChainedStates. (0,2) uses a different element layout (aL) that asserts in the
            original; it is recorded here as unsupported, never reinterpreted.
  jny.java  FF(id): id 396 is special; ids > 65535 are masked with 0xFFFF; lookup by ID.
Output: out/assets/animation_templates.bin (DFAT v1) and reports/animation_templates.json.
"""
import json, struct, xml.etree.ElementTree as ET
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
ROOT = dfi.CLIENT64; PORT = ROOT / 'rebuild64'; DATA = ROOT / 'data/dev/dfdata'
ANIM = DATA / 'xml-files/object/animation'


def parse(path):
    raw = path.read_bytes()
    if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():
        raise ValueError('DTD/entity forbidden')
    return ET.fromstring(raw)


def ref(root, tag):
    node = root.find(tag)
    if node is None:
        return ''
    s = node.find('SFString')
    return (s.get('Value') or '').strip() if s is not None else ''


def boolean(v):
    # Java Boolean.parseBoolean: true only for case-insensitive "true".
    return v is not None and v.strip().lower() == 'true'


def main():
    templates, unsupported_templates = [], []
    referenced = set()
    for p in sorted(ANIM.glob('*.xml')):
        try:
            root = parse(p)
            if root.tag != 'SFAnimationTemplate':
                raise ValueError('not SFAnimationTemplate')
            states = ref(root, 'SFAnimationStateTemplateReference')
            templates.append(dict(name=p.name.lower(), world_mesh=ref(root, 'SFWorldMeshObject'), states=states.lower(),
                                  transitions=ref(root, 'SFAnimationTransitionTemplateReference').lower()))
            if states:
                referenced.add(states.lower())
        except (ValueError, ET.ParseError) as e:
            unsupported_templates.append(dict(file=p.name, error=str(e)))
    state_templates, unsupported_states = [], []
    for p in sorted((ANIM / 'states').glob('*.xml')):
        try:
            root = parse(p)
            if root.tag != 'SFAnimationStateTemplate':
                raise ValueError('not SFAnimationStateTemplate')
            v = root.find('VersionInformation')
            version = (int(v.get('Major')), int(v.get('Minor'))) if v is not None else None
            if version != (0, 3):
                raise ValueError('version %s not decoded (Java accepts (0,2) via a different layout, rejects others)' % (version,))
            lst = root.find('AnimationStateList')
            states = []
            for s in (lst if lst is not None else []):
                if s.tag != 'AnimationState':
                    continue
                a = s.attrib
                stop = float(a.get('StopPositionNormalized', '0'))
                if 0.7 < stop < 0.95:
                    stop = 0.95
                states.append(dict(
                    id=int(a['ID']) if 'ID' in a else 0, set=a.get('SetName', ''), loop=boolean(a.get('Loop')),
                    partial=boolean(a.get('Partial')), duration=float(a.get('Duration', '0')),
                    remove_partial=boolean(a.get('RemovePartial')), playback=int(a.get('PlaybackType', '0')),
                    speed=float(a.get('Speed', '0')), stop_at=boolean(a.get('StopAtPosition')),
                    fallback=boolean(a.get('FallbackState')), stop_normalized=stop,
                    alternatives=[x.get('SetName', '') for x in s.findall('AlternativeSets/AlternativeSet')],
                    chained=[int(x.get('StateID')) for x in s.findall('ChainedStates/ChainedState')]))
            state_templates.append(dict(name=p.name.lower(), states=states))
        except (ValueError, KeyError, ET.ParseError) as e:
            unsupported_states.append(dict(file=p.name, error=str(e)))
    b = bytearray(b'DFAT' + struct.pack('<III', 1, len(templates), len(state_templates)))

    def text(s):
        raw = s.encode('utf-8'); b.extend(struct.pack('<I', len(raw))); b.extend(raw)
    for t in templates:
        for k in ('name', 'world_mesh', 'states', 'transitions'):
            text(t[k])
    for st in state_templates:
        text(st['name']); b.extend(struct.pack('<I', len(st['states'])))
        for s in st['states']:
            b.extend(struct.pack('<i', s['id'])); text(s['set'])
            b.extend(struct.pack('<BBBBBB', s['loop'], s['partial'], s['remove_partial'], s['stop_at'], s['fallback'], 0))
            b.extend(struct.pack('<ifff', s['playback'], s['duration'], s['speed'], s['stop_normalized']))
            b.extend(struct.pack('<I', len(s['alternatives'])))
            for x in s['alternatives']:
                text(x)
            b.extend(struct.pack('<I', len(s['chained'])))
            for x in s['chained']:
                b.extend(struct.pack('<i', x))
    (PORT / 'out/assets/animation_templates.bin').write_bytes(b)
    known = {s['name'] for s in state_templates}
    missing = sorted(r for r in referenced if r not in known)
    report = dict(templates=len(templates), state_templates=len(state_templates), unsupported_templates=unsupported_templates,
                  unsupported_state_templates=unsupported_states, referenced_state_templates_absent_or_unsupported=missing,
                  templates_without_state_reference=[t['name'] for t in templates if not t['states']])
    (PORT / 'reports/animation_templates.json').write_text(json.dumps(report, indent=1))
    print('Animation templates: %d templates, %d state templates, %d unsupported state templates, %d referenced missing'
          % (len(templates), len(state_templates), len(unsupported_states), len(missing)))


if __name__ == '__main__':
    main()
