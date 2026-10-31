"""Read-only inventory of authored effect definitions; counts are definitions, not verified effects."""
from pathlib import Path
from collections import Counter
import hashlib
import json
import xml.etree.ElementTree as ET

import sys, pathlib
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi
PORT = dfi.REBUILD64
SOURCE = PORT.parent / "data/dev/dfdata/xml-files/common/specialeffect"
OUT = PORT / "reports/world_polish/effect_asset_inventory.json"


def value(node, name):
    parent = node.find(name)
    if parent is None or not len(parent):
        return None
    return dict(parent[0].attrib)


def main():
    files, definitions, counts, errors = [], [], Counter(), []
    for path in sorted(SOURCE.glob("*.xml")):
        raw = path.read_bytes()
        files.append(dict(name=path.name, sha256=hashlib.sha256(raw).hexdigest()))
        try:
            tree = ET.fromstring(raw)
        except ET.ParseError as error:
            errors.append(dict(file=path.name, error=str(error)))
            continue
        for effect in tree.iter("SFSpecialEffect"):
            kind = value(effect, "SFClassName")
            if not kind:
                continue
            label = kind.get("Value", "")
            counts[label] += 1
            definitions.append(dict(
                file=path.name, kind=label, name=value(effect, "SFName"),
                hdr=value(effect, "SFUseHDRLParticles"),
                depth_modifier=value(effect, "SFDepthModifier"),
                motion_blur=value(effect, "SFMotionBlurModifier"),
                texture=value(effect, "SFTextureName"),
            ))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(dict(
        scope="All nested definitions in common/specialeffect/*.xml, including duplicates and components; not runtime coverage",
        files=files, counts=dict(counts.most_common()), definitions=definitions, parse_errors=errors,
    ), indent=2) + "\n", encoding="utf-8")
    print(f"{len(files)} source files; {len(definitions)} definitions; {len(errors)} parse errors")
    for name, count in counts.most_common(10):
        print(f"{count:5} {name}")
    if errors:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
