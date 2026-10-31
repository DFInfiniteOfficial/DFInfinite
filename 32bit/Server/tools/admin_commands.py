r"""Extract the chat-command registration tables of the Darkfall 1.0 chat proxies and generate
Source/override/src/dfadmin/CommandTable.java (the data behind the in-game /admin window).

Sources: Source/java_merged/*.java (CFR/Vineflower decompile). Every chat proxy extends hwv and registers
its commands in A() with one of these shapes (whitespace/newlines vary between CFR and Vineflower):

  A  this.a(SFPlayerAccessLevelType.LEVEL, Some$CommandTypes.NAME, (hbe)new fsj("desc"), new aan[]{ new aan("p", SFChatCommandParameter$TYPE.T, optional, new fsj("pdesc")), ... });
     -> command word = NAME.lower()                     (hba, dra, kq, hlg, cnr, lod, dhh)
  M  this.a(SFPlayerAccessLevelType.LEVEL, SFChatProxyForMiddleware$CommandTypes.NAME, "desc", new egq(this, "p", TYPE.T, "pdesc"), ...);
     -> command word = "mw_" + NAME.lower()             (qc)
  L  this.a(SFPlayerAccessLevelType.LEVEL, <int | Enum.X.ordinal()>, "word", <eab.CONST | new fsj("..")>, <VAR | new aan[]{..} | new aan[0] | iDF>);
     -> literal word                                    (iwg, kgk, kla, ccd, akg, cio, fwx, ...)
  U  new irt(SFPlayerAccessLevelType.LEVEL, SFChatUICommand.NAME, "desc", <params>)   (kzq table)

Also checks the resource tree (xml-files/gamelogicinfo/resourcetree.xml) that the window's resource picker reads
at run time through hsj.bvJ(): r_Monsters must exist and "r_Goblin Scout" must be one of its descendants.

Usage:  python -I 32bit/Server/tools/admin_commands.py [--check-only]
Output: Source/override/src/dfadmin/CommandTable.java, Source/override/admin_commands.json, a report on stdout.
Exit code 1 when a self-test fails.
"""
import json, os, re, sys

import sys, pathlib  # noqa: E401
sys.path.insert(0, str(next(p for p in pathlib.Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
ROOT = dfi.GAME32.as_posix()   # game install root (data, jre, Build)
CLIENT_SRC = dfi.CLIENT32_SRC.as_posix()   # override_ui, override (old Source\override*)
DECOMPILES = dfi.DECOMPILES.as_posix()     # java_* (old Source\java_*)
SRC = DECOMPILES + "/java_merged"
SRC2 = DECOMPILES + "/java_1048debug"
OUT_JAVA = CLIENT_SRC + "/override/src/dfadmin/CommandTable.java"
OUT_JSON = CLIENT_SRC + "/override/admin_commands.json"
CLASS_INDEX = dfi.DFHOST.as_posix() + "/catalog/class_index.csv"
RESOURCE_TREE = ROOT + "/data/dev/dfdata/xml-files/gamelogicinfo/resourcetree.xml"

LEVELS = ["PLAYER", "GAME_MASTER_01", "GAME_MASTER_02", "GAME_MASTER_03", "GAME_MASTER_04", "GAME_MASTER_05",
          "GAME_MASTER_06", "GAME_MASTER_07", "GAME_MASTER_08", "GAME_MASTER_09", "GAME_MASTER_10", "GAME_MASTER_11",
          "GAME_MASTER_12", "GAME_MASTER_13", "GAME_MASTER_14", "GAME_MASTER_15", "ADMIN", "TRAINEE", "NOOB",
          "EXPERIENCED", "SHIFTLEAD", "LEAD", "MASTER"]
TYPES = ["BOOLEAN", "INTEGER", "DOUBLE", "FLOAT", "STRING", "SINGLE_STRING"]

# window tabs, in display order
CATEGORIES = ["Player", "Teleport", "Spawn", "Items", "Skills", "Stats", "Server", "Debug", "Other"]


def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def load_class_index():
    names = {}
    if not os.path.exists(CLASS_INDEX):
        return names
    for line in read(CLASS_INDEX).splitlines()[1:]:
        parts = line.split(",")
        if len(parts) > 10:
            proposed = parts[4] or parts[10]
            if parts[0] and proposed:
                names[parts[0]] = proposed
    return names


def scan_balanced(text, start):
    """text[start] == '('; return index just past the matching ')' honouring string/char literals."""
    depth = 0
    i = start
    n = len(text)
    while i < n:
        c = text[i]
        if c == '"' or c == "'":
            q = c
            i += 1
            while i < n and text[i] != q:
                if text[i] == "\\":
                    i += 1
                i += 1
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("unbalanced parentheses at %d" % start)


def split_args(s):
    """split a comma separated argument list at depth 0 (parens, braces, strings)."""
    out, depth, cur, i, n = [], 0, [], 0, len(s)
    while i < n:
        c = s[i]
        if c == '"' or c == "'":
            q = c
            j = i + 1
            while j < n and s[j] != q:
                if s[j] == "\\":
                    j += 1
                j += 1
            cur.append(s[i:j + 1])
            i = j + 1
            continue
        if c in "({[":
            depth += 1
        elif c in ")}]":
            depth -= 1
        if c == "," and depth == 0:
            out.append("".join(cur).strip())
            cur = []
        else:
            cur.append(c)
        i += 1
    if "".join(cur).strip():
        out.append("".join(cur).strip())
    return out


def unquote(lit):
    lit = lit.strip()
    if len(lit) >= 2 and lit[0] == '"' and lit[-1] == '"':
        body = lit[1:-1]
        return body.replace('\\"', '"').replace("\\n", " ").replace("\\\\", "\\")
    return None


class Ctx:
    def __init__(self):
        self.eab = {}       # eab constant -> text
        self.text = ""      # current file
        self.fname = ""
        self.warnings = []

    def warn(self, msg):
        self.warnings.append("%s: %s" % (self.fname, msg))


def desc_text(ctx, expr):
    expr = expr.strip()
    if expr.startswith("(hbe)"):
        expr = expr[5:].strip()
    m = re.match(r"new\s+fsj\s*\((.*)\)\s*$", expr, re.S)
    if m:
        t = unquote(m.group(1))
        return t if t is not None else m.group(1)
    m = re.match(r"eab\.(\w+)$", expr)
    if m:
        return ctx.eab.get(m.group(1), "")
    t = unquote(expr)
    if t is not None:
        return t
    return ""


def parse_aan(ctx, expr):
    """new aan("name", SFChatCommandParameter$TYPE.T, optional, descExpr) -> dict"""
    m = re.match(r"new\s+aan\s*\((.*)\)\s*$", expr.strip(), re.S)
    if not m:
        ctx.warn("unparsed parameter: " + expr[:80])
        return None
    a = split_args(m.group(1))
    if len(a) != 4:
        ctx.warn("parameter with %d args: %s" % (len(a), expr[:80]))
        return None
    name = unquote(a[0])
    tm = re.search(r"TYPE\.(\w+)", a[1])
    if name is None or not tm or tm.group(1) not in TYPES:
        ctx.warn("bad parameter: " + expr[:80])
        return None
    return {"name": name, "type": tm.group(1), "optional": a[2].strip() == "true", "desc": desc_text(ctx, a[3])}


def parse_egq(ctx, expr):
    """new egq(this, "name", SFChatCommandParameter$TYPE.T, "desc") -> dict (middleware proxy, never optional)"""
    m = re.match(r"new\s+egq\s*\((.*)\)\s*$", expr.strip(), re.S)
    if not m:
        return None
    a = split_args(m.group(1))
    if len(a) != 4:
        return None
    name = unquote(a[1])
    tm = re.search(r"TYPE\.(\w+)", a[2])
    if name is None or not tm:
        return None
    return {"name": name, "type": tm.group(1), "optional": False, "desc": unquote(a[3]) or ""}


def params_from_array_literal(ctx, expr):
    expr = expr.strip()
    if re.match(r"new\s+aan\s*\[\s*0\s*\]\s*$", expr):
        return []
    m = re.match(r"new\s+aan\s*\[\s*\]\s*\{(.*)\}\s*$", expr, re.S)
    if not m:
        return None
    out = []
    for item in split_args(m.group(1)):
        p = parse_aan(ctx, item)
        if p:
            out.append(p)
    return out


def resolve_params(ctx, expr):
    expr = expr.strip()
    lit = params_from_array_literal(ctx, expr)
    if lit is not None:
        return lit
    name = re.sub(r"^(this\.|\w+\.)", "", expr)
    if name in ("iDF", "eH"):
        return []
    # static/instance array field in the same file:  aan[] NAME = new aan[]{...};  (may span lines)
    m = re.search(r"aan\s*\[\s*\]\s+" + re.escape(name) + r"\s*=\s*(new\s+aan\s*\[.*?)\s*;\s*\n", ctx.text, re.S)
    if m:
        lit = params_from_array_literal(ctx, m.group(1))
        if lit is not None:
            return lit
    ctx.warn("parameters not resolved: " + expr[:60])
    return []


def find_calls(text, head):
    """yield argument strings of every `<head>(` ... `)` call with balanced parentheses."""
    i = 0
    while True:
        j = text.find(head, i)
        if j < 0:
            return
        k = j + len(head) - 1          # index of '('
        try:
            end = scan_balanced(text, k)
        except ValueError:
            return
        yield text[k + 1:end - 1]
        i = end


def extract_file(ctx, cls, text):
    ctx.text = text
    ctx.fname = cls
    cmds = []
    for args in find_calls(text, "this.a("):
        a = split_args(args)
        if len(a) < 4 or not a[0].startswith("SFPlayerAccessLevelType."):
            continue
        level = a[0].split(".", 1)[1].strip()
        if level not in LEVELS:
            continue
        second = a[1].strip()
        enum_m = re.match(r"([\w$]+CommandTypes)\.(\w+)$", second)
        if enum_m and len(a) >= 3 and unquote(a[2]) is not None:   # shape M (middleware, egq varargs)
            word = "mw_" + enum_m.group(2).lower()
            params = []
            for rest in a[3:]:
                if re.match(r"new\s+egq\s*\[\s*0\s*\]", rest.strip()):
                    continue
                p = parse_egq(ctx, rest)
                if p:
                    params.append(p)
            cmds.append({"word": word, "enum": enum_m.group(2), "level": level,
                         "desc": unquote(a[2]) or "", "params": params})
            continue
        if enum_m and len(a) == 4:                         # shape A
            word = enum_m.group(2).lower()
            cmds.append({"word": word, "enum": enum_m.group(2), "level": level,
                         "desc": desc_text(ctx, a[2]), "params": resolve_params(ctx, a[3])})
            continue
        if len(a) == 5 and unquote(a[2]) is not None:          # shape L
            word = unquote(a[2])
            cmds.append({"word": word, "enum": None, "level": level,
                         "desc": desc_text(ctx, a[3]), "params": resolve_params(ctx, a[4])})
            continue
    # shape U: new irt(LEVEL, SFChatUICommand.NAME, "desc", params...)
    for args in find_calls(text, "new irt("):
        a = split_args(args)
        if len(a) < 4 or not a[0].startswith("SFPlayerAccessLevelType."):
            continue
        level = a[0].split(".", 1)[1].strip()
        em = re.match(r"SFChatUICommand\.(\w+)$", a[1].strip())
        if not em:
            continue
        rest = a[3].strip()
        params = []
        if rest.startswith("new aan("):
            p = parse_aan(ctx, rest)
            if p:
                params = [p]
        else:
            params = resolve_params(ctx, rest)
        cmds.append({"word": em.group(1).lower(), "enum": em.group(1), "level": level,
                     "desc": unquote(a[2]) or "", "params": params})
    return cmds


# ---- categories ------------------------------------------------------------------------------------------
PLAYER_PREFIXES = ("gm_godmode", "gm_invisibility", "gm_kick", "gm_ban", "gm_recall", "gm_force_recall", "adm_",
                   "gm_player", "gm_list_players", "gm_trial", "gm_set_newbie", "gm_enable_newbie", "gm_disable_newbie",
                   "gm_clan", "gm_inventory", "gm_seafortress", "set_player_name", "gm_play_monster", "gm_monitor",
                   "gm_notify", "gm_popup_tell", "gm_area_message", "gm_attach", "gm_detach", "gm_clearitems",
                   "action_revive", "action_gank", "action_commit_suicide", "action_set_bindposition", "gm_reset_camp",
                   "set_camp", "gm_jump", "summon_player")
TELEPORT_PREFIXES = ("gm_teleport", "gm_quick_teleport", "bindstone_recall", "house_recall", "stuck")
SPAWN_PREFIXES = ("spawn_", "action_create_pickup_spawner", "change_global_loot")
SERVER_PREFIXES = ("config_", "mw_", "n_")


def category_of(cls, proposed, word):
    w = word.lower()
    if cls == "hba":
        if w.startswith(TELEPORT_PREFIXES):
            return "Teleport"
        if w.startswith(SPAWN_PREFIXES):
            return "Spawn"
        if w.startswith(PLAYER_PREFIXES):
            return "Player"
        if w.startswith(SERVER_PREFIXES):
            return "Server"
        return "Debug"          # action_perform_*, action_dump_*, camera_*, specialeffect_*, transaction_*, xml_*
    if cls == "dra":
        return "Items"
    if cls == "hlg":
        return "Skills"
    if cls in ("cnr", "kq"):
        return "Stats"
    if cls in ("akg", "qc", "dhh"):
        return "Server"
    if cls == "lod":
        return "Player"
    if cls in ("ccd", "iwg", "kgk", "kla", "kzq"):
        return "Debug"
    if cls == "jhl":
        return "Player"       # clan_* commands
    return "Other"


def java_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ").replace("\r", "") + '"'


def main():
    check_only = "--check-only" in sys.argv
    ctx = Ctx()
    index = load_class_index()
    # eab: translation constants used as descriptions
    eab = read(SRC + "/eab.java")
    for m in re.finditer(r"public static final hbe (\w+) = new fsj\(\s*\"((?:[^\"\\]|\\.)*)\"\s*\)", eab):
        ctx.eab[m.group(1)] = m.group(2)

    table = []
    per_class = {}
    for fn in sorted(os.listdir(SRC)):
        if not fn.endswith(".java") or "/" in fn:
            continue
        path = SRC + "/" + fn
        text = read(path)
        if "SFPlayerAccessLevelType." not in text or ("extends hwv" not in text and "extends frd" not in text
                                                      and "new irt(" not in text):
            continue
        cls = fn[:-5]
        cmds = extract_file(ctx, cls, text)
        if not cmds:
            continue
        proposed = index.get(cls, "")
        if cls == "kzq":
            proposed = "SFChatProxyForChatGui"
        if cls == "qc":
            proposed = "SFChatProxyForMiddleware"
        for c in cmds:
            c["proxy"] = cls
            c["proxyName"] = proposed or cls
            c["category"] = category_of(cls, proposed, c["word"])
        per_class[cls] = len(cmds)
        table.extend(cmds)

    # ---- self tests on the table -------------------------------------------------------------------------
    failures = []
    expected = {"hba": 123, "dra": 26, "kq": 24, "hlg": 22, "cnr": 17, "qc": 13, "lod": 9, "dhh": 7, "kzq": 4,
                "iwg": 5, "kgk": 3, "kla": 1, "ccd": 10}
    for cls, n in expected.items():
        if per_class.get(cls, 0) != n:
            failures.append("%s: expected %d commands, extracted %d" % (cls, n, per_class.get(cls, 0)))
    words = {}
    for c in table:
        if not re.match(r"^[a-z0-9_]+$", c["word"]):
            failures.append("bad command word %r in %s" % (c["word"], c["proxy"]))
        words.setdefault(c["word"], []).append(c["proxy"])
        if c["level"] not in LEVELS:
            failures.append("bad level %s for %s" % (c["level"], c["word"]))
        if c["category"] not in CATEGORIES:
            failures.append("bad category for " + c["word"])
        seen_opt = False
        for i, p in enumerate(c["params"]):
            if p["type"] not in TYPES:
                failures.append("bad type in %s.%s" % (c["word"], p["name"]))
            if p["type"] == "SINGLE_STRING" and i != len(c["params"]) - 1:
                failures.append("SINGLE_STRING not last in " + c["word"])
            if seen_opt and not p["optional"]:
                failures.append("required after optional in " + c["word"])
            seen_opt = seen_opt or p["optional"]
    dups = {w: p for w, p in words.items() if len(p) > 1}
    if dups:
        # duplicates would collide in the game too (jmd asserts on duplicate registration), so just report them
        print("note: command words registered by more than one proxy:", dups)
    # spot checks against the typed syntax the owner uses
    sm = [c for c in table if c["word"] == "spawn_monster"]
    if not sm or [p["name"] for p in sm[0]["params"]][:1] != ["monster_resource_name"] and \
            [p["type"] for p in sm[0]["params"]][:1] != ["STRING"]:
        failures.append("spawn_monster signature unexpected: %s" % (sm and sm[0]["params"]))
    gm = [c for c in table if c["word"] == "gm_godmode"]
    if not gm or gm[0]["params"][0]["type"] != "BOOLEAN" or gm[0]["level"] != "TRAINEE":
        failures.append("gm_godmode signature unexpected")

    # ---- resource tree check (what the picker reads at run time through hsj.bvJ()) ------------------------
    res_report = {}
    if os.path.exists(RESOURCE_TREE):
        xml = read(RESOURCE_TREE)
        # build the parent chain from element nesting
        stack, nodes, children = [], {}, {}
        for m in re.finditer(r"<SFListItem>|</SFListItem>|<SFName>\s*<SFString Value=\"([^\"]*)\"", xml):
            if m.group(0) == "<SFListItem>":
                stack.append(None)
            elif m.group(0) == "</SFListItem>":
                stack.pop()
            else:
                name = m.group(1)
                if stack and stack[-1] is None:
                    stack[-1] = name
                    parent = stack[-2] if len(stack) > 1 else None
                    nodes[name] = parent
                    children.setdefault(parent, []).append(name)

        def descendants(n):
            out = []
            for ch in children.get(n, []):
                if ch in children:
                    out.extend(descendants(ch))
                else:
                    out.append(ch)
            return out
        monsters = descendants("r_Monsters") if "r_Monsters" in nodes else []
        leaves = [n for n in nodes if n not in children]
        res_report = {"nodes": len(nodes), "leaves": len(leaves), "monsters": len(monsters),
                      "goblin_scout_is_monster": "r_Goblin Scout" in monsters,
                      "top_level": children.get("Resource", [])[:40]}
        if "r_Monsters" not in nodes:
            failures.append("resourcetree.xml has no r_Monsters node")
        if "r_Goblin Scout" not in monsters:
            failures.append("r_Goblin Scout is not a descendant of r_Monsters")
        if len(monsters) < 100:
            failures.append("too few monsters found: %d" % len(monsters))
    else:
        failures.append("resourcetree.xml missing")

    # ---- report ------------------------------------------------------------------------------------------
    print("commands extracted: %d from %d proxies" % (len(table), len(per_class)))
    for cls in sorted(per_class, key=lambda k: -per_class[k]):
        print("  %-4s %-34s %3d" % (cls, index.get(cls, ""), per_class[cls]))
    cats = {}
    for c in table:
        cats[c["category"]] = cats.get(c["category"], 0) + 1
    print("per tab:", ", ".join("%s=%d" % (k, cats.get(k, 0)) for k in CATEGORIES))
    print("resource tree:", res_report)
    for w in ctx.warnings:
        print("warning:", w)
    for f in failures:
        print("FAIL:", f)

    if check_only:
        return 1 if failures else 0

    os.makedirs(os.path.dirname(OUT_JAVA), exist_ok=True)
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        json.dump({"commands": table, "perClass": per_class, "resourceTree": res_report}, f, indent=1)

    lines = []
    lines.append("package dfadmin;")
    lines.append("")
    lines.append("// GENERATED by Source/tools/admin_commands.py from the chat proxy registration tables in Source/java_merged.")
    lines.append("// Do not edit; rerun the script. %d commands from %d proxies." % (len(table), len(per_class)))
    lines.append("import java.util.ArrayList;")
    lines.append("import java.util.List;")
    lines.append("")
    lines.append("public final class CommandTable {")
    lines.append("    public static final String[] CATEGORIES = {" + ", ".join(java_str(c) for c in CATEGORIES) + "};")
    lines.append("    private static List commands;")
    lines.append("")
    lines.append("    private CommandTable() {}")
    lines.append("")
    lines.append("    public static synchronized List all() {")
    lines.append("        if (commands == null) {")
    lines.append("            List l = new ArrayList(%d);" % len(table))
    lines.append("            build(l);")
    lines.append("            commands = l;")
    lines.append("        }")
    lines.append("        return commands;")
    lines.append("    }")
    lines.append("")
    lines.append("    public static List forCategory(String category) {")
    lines.append("        List out = new ArrayList();")
    lines.append("        List a = all();")
    lines.append("        for (int i = 0; i < a.size(); i++) {")
    lines.append("            Command c = (Command) a.get(i);")
    lines.append("            if (c.category.equals(category)) out.add(c);")
    lines.append("        }")
    lines.append("        return out;")
    lines.append("    }")
    lines.append("")
    lines.append("    public static Command byWord(String word) {")
    lines.append("        List a = all();")
    lines.append("        for (int i = 0; i < a.size(); i++) {")
    lines.append("            Command c = (Command) a.get(i);")
    lines.append("            if (c.word.equals(word)) return c;")
    lines.append("        }")
    lines.append("        return null;")
    lines.append("    }")
    lines.append("")
    # split build into chunks so no method gets too large for javac/verifier
    chunk = 40
    nchunks = (len(table) + chunk - 1) // chunk
    lines.append("    private static void build(List l) {")
    for k in range(nchunks):
        lines.append("        build%d(l);" % k)
    lines.append("    }")
    for k in range(nchunks):
        lines.append("")
        lines.append("    private static void build%d(List l) {" % k)
        for c in table[k * chunk:(k + 1) * chunk]:
            ps = []
            for p in c["params"]:
                ps.append("new Param(%s, %s, %s, %s)" % (java_str(p["name"]), java_str(p["type"]),
                                                       "true" if p["optional"] else "false", java_str(p["desc"])))
            lines.append("        l.add(new Command(%s, %s, %s, %s, %s, %s, new Param[]{%s}));" % (
                java_str(c["word"]), java_str(c["category"]), java_str(c["level"]), java_str(c["proxy"]),
                java_str(c["proxyName"]), java_str(c["desc"]), ", ".join(ps)))
        lines.append("    }")
    lines.append("}")
    with open(OUT_JAVA, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("wrote", OUT_JAVA, "and", OUT_JSON)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
