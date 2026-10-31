#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
df_content_common.py - shared helpers for new_monster.py / new_item.py.

Text-level editing of the Darkfall 1.0 XML files so the original formatting survives.
Nothing here touches the data tree unless a caller passes an output root and asks for it.
"""
import datetime
import json
import os
import re
import shutil
import xml.etree.ElementTree as ET

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
DEFAULT_ROOT = str(dfi.GAME32 / "data" / "dev" / "dfdata")
DOCS = str(dfi.NOTES / "docs")   # old <root>\docs
TREE_REL = "xml-files/gamelogicinfo/resourcetree.xml"
RES_DIR = "xml-files/server/resource"
MONSTER_INV_DIR = "xml-files/server/resourcecontainers/monster inventory"
SPAWN_DIR = "xml-files/object/spawnpoint"
SPAWN_TABLE_REL = "xml-files/zones/dynamic_objects_spawnpoints.xml"


class ToolError(Exception):
    pass


def slug(name):
    return re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")


def join(root, rel):
    return os.path.join(root, *rel.replace("\\", "/").split("/"))


def find_ci(root, rel):
    """Case-insensitive lookup of rel under root; returns the real path or None."""
    rel = rel.replace("\\", "/")
    d, _, base = rel.rpartition("/")
    full_dir = join(root, d) if d else root
    try:
        for n in os.listdir(full_dir):
            if n.lower() == base.lower():
                return os.path.join(full_dir, n)
    except OSError:
        return None
    return None


def read_text(path):
    with open(path, "r", encoding="utf-8", errors="surrogateescape") as fh:
        return fh.read()


def write_text(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", errors="surrogateescape", newline="") as fh:
        fh.write(text)


# ----------------------------------------------------------------------------- SF value editing

def set_sf_value(text, element, kind, value, count=1, after=None):
    """Replace <element><SFxxx Value="..."/></element> Value in XML text (first match, or the first
    match after position `after`).  Returns (new_text, number_of_replacements)."""
    pat = re.compile(r'(<%s>\s*<%s\s+Value=")([^"]*)(")' % (re.escape(element), re.escape(kind)))
    start = after or 0
    m = pat.search(text, start)
    if not m:
        return text, 0
    return text[:m.start(2)] + str(value) + text[m.end(2):], 1


def set_named_attribute(text, attr_name, new_value, max_value=None, maxmax_value=None):
    """Change the SFValue (and optionally SFMaxValue / SFMaxMaxValue) of the SFFloatAttribute /
    SFStringAttribute / SFIntegerAttribute whose SFAttributeName is attr_name (case-insensitive,
    like nc.ai()).  Returns (text, found)."""
    # find the attribute block
    pat = re.compile(r'<(SFFloatAttribute|SFStringAttribute|SFIntegerAttribute|SFBooleanAttribute)>'
                     r'(.*?)</\1>', re.S)
    for m in pat.finditer(text):
        body = m.group(2)
        nm = re.search(r'<SFAttributeName>\s*<SFString\s+Value="([^"]*)"', body)
        if not nm or nm.group(1).strip().lower() != attr_name.strip().lower():
            continue
        kind = {"SFFloatAttribute": "SFFloat", "SFStringAttribute": "SFString",
                "SFIntegerAttribute": "SFInteger", "SFBooleanAttribute": "SFBool"}[m.group(1)]
        new_body, n = set_sf_value(body, "SFValue", kind, new_value)
        if n == 0:
            raise ToolError("attribute '%s' has no <SFValue><%s Value=..>" % (attr_name, kind))
        if max_value is not None:
            new_body, _ = set_sf_value(new_body, "SFMaxValue", kind, max_value)
        if maxmax_value is not None:
            new_body, _ = set_sf_value(new_body, "SFMaxMaxValue", kind, maxmax_value)
        return text[:m.start(2)] + new_body + text[m.end(2):], True
    return text, False


def set_skill_level(text, skill_name, level):
    pat = re.compile(r'<SFSkill>(.*?)</SFSkill>', re.S)
    for m in pat.finditer(text):
        body = m.group(1)
        nm = re.search(r'<SFSkillName>\s*<SFString\s+Value="([^"]*)"', body)
        if not nm or nm.group(1).strip().lower() != skill_name.strip().lower():
            continue
        new_body, n = set_sf_value(body, "SFSkillLevel", "SFFloat", level)
        if n == 0:
            raise ToolError("skill '%s' has no SFSkillLevel" % skill_name)
        return text[:m.start(1)] + new_body + text[m.end(1):], True
    return text, False


def parse_set_args(items):
    """['Health=120', 'Health=120/150/200'] -> {name: (value, max, maxmax)}"""
    out = {}
    for it in items or []:
        if "=" not in it:
            raise ToolError("--set expects Name=Value[/Max[/MaxMax]], got '%s'" % it)
        k, v = it.split("=", 1)
        parts = v.split("/")
        out[k.strip()] = (parts[0], parts[1] if len(parts) > 1 else None, parts[2] if len(parts) > 2 else None)
    return out


# ----------------------------------------------------------------------------- resource tree (text level)

class TreeText:
    """resourcetree.xml as text plus a parsed view for lookups."""

    def __init__(self, path):
        self.path = path
        self.text = read_text(path)
        self.root = ET.fromstring(self.text.encode("utf-8", "surrogateescape"))
        self.by_lower = {}
        self.values = set()
        self.parent = {}

        def walk(node, parent):
            name = None
            sn = node.find("SFName/SFString")
            if sn is not None:
                name = sn.get("Value")
            sv = node.find("SFValue/SFInteger")
            if sv is not None:
                try:
                    self.values.add(int(sv.get("Value")))
                except (TypeError, ValueError):
                    pass
            if name:
                self.by_lower[name.lower()] = node
                self.parent[name.lower()] = parent
            for c in node:
                if c.tag == "SFListItem":
                    walk(c, node)
        for c in self.root:
            if c.tag == "SFListItem":
                walk(c, None)

    def has(self, name):
        return name.lower() in self.by_lower

    def node(self, name):
        return self.by_lower.get(name.lower())

    def next_id(self):
        return max(self.values) + 1 if self.values else 1

    def mesh_of(self, name):
        n = self.node(name)
        if n is None:
            return None
        m = n.find("SFMeshFileName/SFString")
        return m.get("Value") if m is not None else None

    def field(self, name, tag):
        n = self.node(name)
        if n is None:
            return None
        e = n.find(tag)
        if e is None:
            return None
        for c in e:
            return c.get("Value")
        return None

    def ancestors(self, name):
        out = []
        p = self.parent.get(name.lower())
        while p is not None:
            pn = p.find("SFName/SFString").get("Value")
            out.append(pn)
            p = self.parent.get(pn.lower())
        return out

    def is_under(self, name, ancestor):
        return ancestor.lower() in [a.lower() for a in self.ancestors(name)]

    def sibling_max_order(self, name):
        p = self.parent.get(name.lower())
        if p is None:
            return 0
        best = -1
        for c in p:
            if c.tag == "SFListItem":
                o = c.find("SFChildOrder/SFInteger")
                try:
                    best = max(best, int(o.get("Value")))
                except (AttributeError, TypeError, ValueError):
                    pass
        return best

    def block_span(self, name):
        """(start, end) offsets of the <SFListItem>...</SFListItem> block whose SFName is `name`."""
        pat = re.compile(r'<SFName>\s*<SFString\s+Value="%s"' % re.escape(name), re.I)
        m = None
        for cand in pat.finditer(self.text):
            # must be the SFName directly under an SFListItem (the only place SFName appears)
            m = cand
            break
        if m is None:
            raise ToolError("'%s' not found in %s" % (name, self.path))
        start = self.text.rfind("<SFListItem>", 0, m.start())
        if start < 0:
            raise ToolError("no <SFListItem> before '%s'" % name)
        # walk forward to the matching close
        depth = 0
        pos = start
        tag = re.compile(r"<(/?)SFListItem\s*>")
        while True:
            t = tag.search(self.text, pos)
            if t is None:
                raise ToolError("unbalanced SFListItem after '%s'" % name)
            if t.group(1) == "":
                depth += 1
            else:
                depth -= 1
                if depth == 0:
                    return start, t.end()
            pos = t.end()

    def clone_node_text(self, source, new_name, new_id, description=None, mesh=None, icon=None,
                        cost=None, child_order=None, stackable=None, layer=None, action=None):
        """Return (insert_offset, block_text) for a copy of `source`'s block (without its children)."""
        start, end = self.block_span(source)
        block = self.text[start:end]
        # strip nested children: remove inner <SFListItem> blocks
        inner = re.compile(r"<SFListItem>")
        first_inner = inner.search(block, len("<SFListItem>"))
        if first_inner:
            # keep everything up to the first nested item, then the final close tag
            close = block.rfind("</SFListItem>")
            block = block[:first_inner.start()].rstrip() + "\n" + block[close:]
        block, n = set_sf_value(block, "SFName", "SFString", new_name)
        if n != 1:
            raise ToolError("could not rewrite SFName")
        block, _ = set_sf_value(block, "SFValue", "SFInteger", new_id)
        block, _ = set_sf_value(block, "SFChildOrder", "SFInteger",
                                child_order if child_order is not None else self.sibling_max_order(source) + 1)
        if description is not None:
            block, _ = set_sf_value(block, "SFDescription", "SFString", description)
        if mesh is not None:
            block, _ = set_sf_value(block, "SFMeshFileName", "SFString", mesh)
        if icon is not None:
            block, _ = set_sf_value(block, "SFIconFileName", "SFString", icon)
        if cost is not None:
            block, _ = set_sf_value(block, "SFBaseCostValue", "SFFloat", cost)
        if stackable is not None:
            block, _ = set_sf_value(block, "SFStackable", "SFBool", "TRUE" if stackable else "FALSE")
        if layer is not None:
            block, _ = set_sf_value(block, "SFLayerName", "SFString", layer)
        if action is not None:
            block, _ = set_sf_value(block, "SFActivatableActionName", "SFString", action)
        block, _ = set_sf_value(block, "SFHasResourceFile", "SFBool", "TRUE")
        # indentation: reuse the source block's leading whitespace
        line_start = self.text.rfind("\n", 0, start) + 1
        indent = self.text[line_start:start]
        return end, "\n" + indent + block


# ----------------------------------------------------------------------------- output plan / manifest

class Plan:
    """Collects the files to create/modify, then applies them (or prints them for --dry-run)."""

    def __init__(self, root, out, tree_mode, dry_run, label):
        self.root = root
        self.out = out or root
        self.tree_mode = tree_mode
        self.dry_run = dry_run
        self.label = label
        self.creates = []    # (rel_path, text)
        self.modifies = []   # (rel_path, text, kind)  kind: 'resourcetree' | 'spawntable' | 'other'
        self.notes = []
        self.manifest = {"label": label, "created": [], "backups": [], "sidecars": [],
                         "when": datetime.datetime.now().isoformat(timespec="seconds"),
                         "root": root, "out": self.out}

    def create(self, rel, text):
        target = find_ci(self.out, rel)
        if target is not None:
            raise ToolError("refusing to overwrite existing file %s" % target)
        self.creates.append((rel, text))

    def modify(self, rel, text, kind="other"):
        self.modifies.append((rel, text, kind))

    def note(self, msg):
        self.notes.append(msg)

    def describe(self):
        lines = ["plan '%s' (root=%s, out=%s, tree-mode=%s)" % (self.label, self.root, self.out, self.tree_mode)]
        for rel, text in self.creates:
            lines.append("  CREATE  %s  (%d bytes)" % (join(self.out, rel), len(text)))
        for rel, text, kind in self.modifies:
            if self.out.lower() != self.root.lower():
                lines.append("  WRITE   %s  (patched copy of the original, %d bytes)" % (join(self.out, rel), len(text)))
            elif self.tree_mode == "inplace":
                lines.append("  MODIFY  %s  (backup kept)" % join(self.out, rel))
            else:
                lines.append("  SIDECAR %s.%s.patched  (original untouched; copy over it to apply)" % (join(self.out, rel), slug(self.label)))
        for n in self.notes:
            lines.append("  NOTE    " + n)
        return "\n".join(lines)

    def apply(self):
        if self.dry_run:
            return None
        for rel, text in self.creates:
            p = join(self.out, rel)
            write_text(p, text)
            self.manifest["created"].append(p)
        for rel, text, kind in self.modifies:
            p = join(self.out, rel)
            if self.out.lower() != self.root.lower():
                # writing into a separate output tree: a patched copy is a new file there
                existed = os.path.exists(p)
                if existed:
                    bak = p + ".bak-" + slug(self.label)
                    shutil.copy2(p, bak)
                    self.manifest["backups"].append({"file": p, "backup": bak})
                write_text(p, text)
                if not existed:
                    self.manifest["created"].append(p)
            elif self.tree_mode == "inplace":
                bak = p + ".bak-" + slug(self.label)
                shutil.copy2(p, bak)
                self.manifest["backups"].append({"file": p, "backup": bak})
                write_text(p, text)
            else:
                side = p + "." + slug(self.label) + ".patched"
                write_text(side, text)
                self.manifest["sidecars"].append({"for": p, "patched": side})
        mdir = os.path.join(self.out, "_added")
        os.makedirs(mdir, exist_ok=True)
        mpath = os.path.join(mdir, slug(self.label) + ".manifest.json")
        with open(mpath, "w", encoding="utf-8") as fh:
            json.dump(self.manifest, fh, indent=1)
        return mpath


def remove_from_manifest(mpath):
    """Undo a run: delete created files and sidecars, restore backups."""
    with open(mpath, encoding="utf-8") as fh:
        m = json.load(fh)
    done = []
    for p in m.get("created", []):
        if os.path.exists(p):
            os.remove(p)
            done.append("removed " + p)
    for s in m.get("sidecars", []):
        if os.path.exists(s["patched"]):
            os.remove(s["patched"])
            done.append("removed " + s["patched"])
    for b in m.get("backups", []):
        if os.path.exists(b["backup"]):
            shutil.copy2(b["backup"], b["file"])
            os.remove(b["backup"])
            done.append("restored " + b["file"])
    os.remove(mpath)
    done.append("removed " + mpath)
    return done
