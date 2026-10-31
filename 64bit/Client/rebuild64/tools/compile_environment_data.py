"""Compile the original client environment configuration into out/assets/environment_data.bin.

Read-only port of the Java data path (see rebuild64/ENVIRONMENT_DESIGN.md section 2 and ENVIRONMENT_IMPL.md):
  * fvk/hip config keys (UseEnvironmentSystem, EnvironmentRealsSecondsInGametimeSeconds, EnvironmentDefaultConfig)
    from the deployed client configuration configuration_client_dfhost.xml (Source/launcher_qt/delivery.py:72).
  * btu.a: default EnvironmentConfig (xml-files/object/environment/<name>) -> EnvironmentOS objectspace files.
  * gyv.bmh: xml-files/zones/env_weather_settings.xml -> per-area weather variants (keyframes 259/360/1296/28 min,
    2 min interpolation) plus area 1 = dungeon_lightsetting.xml (259/28/1296/28 min, 60 min interpolation).
  * ilt: records emitted per object: atmosphere 3 CloudColor / 4 AtmosphericLight, fog 1 color / 3 end / 2 start,
    planet 6 LightColor (+4 rotation only when CharacterCreatorEnv is set on the config).
  * hjh parsers: first SFAtmosphere / first SFWorldGlobalLinearFogObject per file (constructor flags), planets keyed by
    XMLFilename type (last wins per GUID as in the result map), fog start/end clamped through izm.bML in float32.
The record set follows fio.compareTo (StartTime, PropertyID, type ordinal) with TreeSet duplicate rejection.
No values are invented: absent files/fields are reported, not substituted.
"""
import json, struct, xml.etree.ElementTree as ET
from pathlib import Path

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT = dfi.REBUILD64
XML = PORT.parent / 'data/dev/dfdata/xml-files'
CONFIG = XML / 'config/configuration_client_dfhost.xml'
OUT = PORT / 'out/assets/environment_data.bin'
REPORT = PORT / 'reports/environment_data.json'

# SFEnvironmentObjectTypes ordinals (Java enum order).
INVALID, MOON_BLUE, MOON_RED, SUN, WIND, ATMOSPHERE, HEMISPHERE, FOG, MOON_GHOST = range(9)
KIND_COLOR, KIND_FLOAT, KIND_VECTOR, KIND_BOOL = 1, 2, 3, 4
gaps = []


def f32(x):
    return struct.unpack('<f', struct.pack('<f', float(x)))[0]


def clamp(f, lo, hi):  # izc.r
    return lo if f < lo else hi if f > hi else f


def parse(path):
    raw = path.read_bytes()
    if b'<!DOCTYPE' in raw.upper() or b'<!ENTITY' in raw.upper():
        raise ValueError('DTD/entity forbidden: %s' % path)
    return ET.fromstring(raw)


def value_node(node):
    return next(iter(node), None)


def sf_float(node):
    v = value_node(node)
    return f32(v.attrib['Value'])


def sf_bool(node):
    return value_node(node).attrib['Value'].strip().lower() == 'true'


def sf_vec(node):
    v = value_node(node)
    return [f32(v.attrib['X']), f32(v.attrib['Y']), f32(v.attrib['Z'])]


def sf_color(node):
    v = value_node(node)
    return [f32(v.attrib['R']), f32(v.attrib['G']), f32(v.attrib['B']), f32(v.attrib['A'])]


def fog_clamp(start, end):  # izm.bML, float32 arithmetic
    start = clamp(start, 0.0, 1.0)
    end = clamp(end, 0.0, 1.0)
    if start < end:
        return start, end
    d = f32(start - end)
    start = f32(start - d)
    start = f32(start - f32(0.05))
    end = f32(end + f32(0.05))
    return clamp(start, f32(0.01), 1.0), clamp(end, f32(0.01), 1.0)


def objectspace(path):
    """Environment objects of one objectspace file, as hjh would create them for ilt."""
    if not path.is_file():
        gaps.append('missing objectspace file: %s' % path.relative_to(XML))
        return []
    root = parse(path)
    objects, atmosphere, fog, planets = [], False, False, {}
    for node in root:
        fields = {c.tag: c for c in node}
        if node.tag == 'SFAtmosphere' and not atmosphere:
            if 'CloudColor' not in fields or 'AtmosphericLight' not in fields:
                gaps.append('atmosphere without CloudColor/AtmosphericLight: %s' % path.name)
                continue
            atmosphere = True
            objects.append(('atmosphere', ATMOSPHERE, sf_color(fields['CloudColor']), sf_color(fields['AtmosphericLight'])))
        elif node.tag == 'SFWorldGlobalLinearFogObject' and not fog:
            if 'FogColor' not in fields:
                gaps.append('fog without FogColor: %s' % path.name)
                continue
            fog = True
            start, end = f32(0.03), f32(0.98)  # izm constructor defaults before bu()/bv()
            start, end = fog_clamp(sf_float(fields['FogStart']) if 'FogStart' in fields else 0.0, end)
            start, end = fog_clamp(start, sf_float(fields['FogEnd']) if 'FogEnd' in fields else 0.0)
            objects.append(('fog', FOG, sf_color(fields['FogColor']), start, end))
        elif node.tag == 'SFPlanet':
            name = value_node(fields['XMLFilename']).attrib['Value'].lower() if 'XMLFilename' in fields else ''
            kind = SUN if 'sun.xml' in name else MOON_BLUE if 'blue_moon.xml' in name else MOON_RED if 'red_moon.xml' in name else MOON_GHOST if 'ghost_moon.xml' in name else None
            if kind is None or any(k not in fields for k in ('Distance', 'Rotation', 'LocalRotation', 'SelfLightingDirection')):
                gaps.append('planet skipped (type or required field): %s %s' % (path.name, name))
                continue
            if 'LightColor' not in fields:
                gaps.append('planet without LightColor: %s %s' % (path.name, name))
                continue
            planets[kind] = ('planet', kind, sf_color(fields['LightColor']), sf_vec(fields['Rotation']))
    return objects + list(planets.values())


class RecordSet:
    """TreeSet<fio> ordered by fio.compareTo; equal (start, property, type) records are rejected."""
    def __init__(self):
        self.items = {}

    def add(self, kind, ordinal, prop, start, interp, value):
        if not (0 <= start <= 86400) or not (0 <= interp < 86400):
            gaps.append('record time out of range: type %d prop %d start %d interp %d' % (ordinal, prop, start, interp))
            return
        key = (start, prop, ordinal)
        if key in self.items:
            gaps.append('duplicate record rejected by TreeSet order: type %d prop %d start %d' % (ordinal, prop, start))
            return
        self.items[key] = (ordinal, kind, prop, start, interp, value)

    def ordered(self):
        return [self.items[k] for k in sorted(self.items)]


def emit(records, obj, start_minutes, interp_minutes, character_creator):  # ilt.a
    start, interp = start_minutes * 60, interp_minutes * 60
    if obj[0] == 'atmosphere':
        records.add(KIND_COLOR, obj[1], 3, start, interp, obj[2])
        records.add(KIND_COLOR, obj[1], 4, start, interp, obj[3])
    elif obj[0] == 'fog':
        records.add(KIND_COLOR, obj[1], 1, start, interp, obj[2])
        records.add(KIND_FLOAT, obj[1], 3, start, interp, [obj[4]])
        records.add(KIND_FLOAT, obj[1], 2, start, interp, [obj[3]])
    elif obj[0] == 'planet':
        records.add(KIND_COLOR, obj[1], 6, start, interp, obj[2])
        if character_creator:
            records.add(KIND_VECTOR, obj[1], 4, start, interp, obj[3])


def pack_str(s):
    b = s.encode('utf-8')
    return struct.pack('<I', len(b)) + b


def pack_records(records):
    out = [struct.pack('<I', len(records))]
    for ordinal, kind, prop, start, interp, value in records:
        v = (list(value) + [0.0] * 4)[:4]
        out.append(struct.pack('<BBBBiii4f', ordinal, kind, 1, 0, prop, start, interp, *v))
    return b''.join(out)


def config():
    use, ikp, default, found = True, 8.0, 'human_test.xml', CONFIG.is_file()  # hip.java:1070/1101/1102 defaults
    if found:
        root = parse(CONFIG)
        node = root.find('UseEnvironmentSystem')
        if node is not None:
            use = sf_bool(node)
        node = root.find('EnvironmentRealsSecondsInGametimeSeconds')
        if node is not None:
            ikp = float(int(value_node(node).attrib['Value']))
        node = root.find('EnvironmentDefaultConfig')
        if node is not None:
            default = value_node(node).attrib['Value']
    else:
        gaps.append('client configuration missing; Java defaults used')
    return use, ikp, default, found


def default_timeline(name):
    path = XML / 'object/environment' / name
    records = RecordSet()
    if not path.is_file():
        gaps.append('default environment config missing: %s' % name)
        return False, records
    root = parse(path)
    version = root.find('VersionInformation')
    if version is not None and (version.attrib.get('Major') != '0' or version.attrib.get('Minor') != '1'):
        gaps.append('default environment config has wrong version: %s' % name)
        return False, records
    cc = root.find('CharacterCreatorEnv')
    character_creator = cc is not None and sf_bool(cc)
    for entry in root.findall('EnvironmentOS'):
        for obj in objectspace(XML / 'objectspace/environment' / entry.attrib['File']):
            emit(records, obj, int(entry.attrib['StartTime']), int(entry.attrib['InterpolationTime']), character_creator)
    return character_creator, records


LETTERS = ['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M', 'N', 'O', 'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', 'AA', 'BB', 'CC', 'DD', 'EE', 'FF']


def tile_area(name):  # hip.lJ via hip.lI/lH/j: 100 + (number-1)*32 + letter index (inverse of hip.zm)
    name = name.lower()
    n = 2 if len(name) > 1 and name[1] in 'abcdef' else 1
    letters, number = name[:n].upper(), int(name[n:])
    x = LETTERS.index(letters) if letters in LETTERS else 0
    y = number - 1
    return 100 + y * 32 + x if 0 <= x < 32 and 0 <= y < 32 else 0


def weather_areas():
    settings, tiles = [], {}
    dungeon = RecordSet()
    for obj in objectspace(XML / 'objectspace/environment/weather/dungeon_lightsetting.xml'):
        for minute in (259, 28, 1296, 28):
            emit(dungeon, obj, minute, 60, False)
    settings.append(('dungeon_lightsetting', 0, [(0, dungeon.ordered())]))
    tiles[1] = 0
    root = parse(XML / 'zones/env_weather_settings.xml')
    for area in root.iter('Area'):
        lists = [[m.attrib['File'] for m in area.find(tag).findall('Music')] for tag in ('Sunrise', 'Midday', 'Sunset', 'Midnight')]
        random_effect = int(area.attrib.get('RandomEffect', '0'))
        variants, index = [], 0
        while True:
            records, used = RecordSet(), 0
            for files, minute in zip(lists, (259, 360, 1296, 28)):
                if len(files) > index:
                    for obj in objectspace(XML / 'objectspace/environment/weather' / files[index]):
                        emit(records, obj, minute, 2, False)
                    used += 1
            if not used:
                break
            variants.append((random_effect, records.ordered()))
            index += 1
        settings.append((area.attrib['Name'], random_effect, variants))
        for tile in area.attrib['Tiles'].split(','):
            tile = tile.strip()
            if not tile:
                continue
            area_id = tile_area(tile)
            if area_id in tiles:
                gaps.append('tile assigned twice (Java asserts): %s' % tile)
            tiles[area_id] = len(settings) - 1
    if len(tiles) != 1025:
        gaps.append('area map size %d (gyv.bmh asserts 1025)' % len(tiles))
    return settings, tiles


def main():
    use, ikp, default, found = config()
    character_creator, records = default_timeline(default)
    settings, tiles = weather_areas()
    blob = [b'DFEV', struct.pack('<I', 1), struct.pack('<BdB', int(use), ikp, int(found)), pack_str(default),
            struct.pack('<B', int(character_creator)), pack_records(records.ordered()), struct.pack('<I', len(settings))]
    for name, random_effect, variants in settings:
        blob += [pack_str(name), struct.pack('<iI', random_effect, len(variants))]
        blob += [pack_records(r) for _, r in variants]
    blob.append(struct.pack('<I', len(tiles)))
    blob += [struct.pack('<II', a, tiles[a]) for a in sorted(tiles)]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(b''.join(blob))
    REPORT.write_text(json.dumps(dict(
        config=str(CONFIG), config_found=found, use_environment_system=use, real_seconds_in_gametime_seconds=ikp,
        default_config=default, default_character_creator=character_creator, default_records=len(records.items),
        area_settings=len(settings), areas=len(tiles), variants=sum(len(s[2]) for s in settings),
        gaps=gaps, scope='Original Java client/server environment data; values interpreted by native/environment_driver.hpp'), indent=2))
    print('Environment data: %d default records, %d area settings, %d areas, %d gaps' % (len(records.items), len(settings), len(tiles), len(gaps)))


if __name__ == '__main__':
    main()
