"""Compare a level written by the worldbuilder's own converter (-makelevel) with the shipped one, object by object,
matched by position + rotation: type ids, guids, tree coverage. Evidence for Source/notes/worldbuilder.md 9.2.

  python -I compare_native.py <shipped.lvl> <native.lvl> <tile.xml>
"""
import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import wb_lvlpatch as P  # noqa: E402


def key(r):
    return tuple(round(v, 2) for v in r["pos"]) + (round(r["rot"][1], 3),)


def main(shipped, native, xmlp):
    a = P.Lvl(open(shipped, "rb").read())
    b = P.Lvl(open(native, "rb").read())
    ra = [P.Lvl.rec(r) for r in a.recs]
    rb = [P.Lvl.rec(r) for r in b.recs]
    objs, _ = P.read_tile_xml(xmlp)
    path_at = {tuple(round(v, 2) for v in o["pos"]) + (round(o["rot"][1], 3),): o["path"] for o in objs}
    ka = collections.defaultdict(list)
    for r in ra:
        ka[key(r)].append(r)
    same_id = diff_id = unmatched = 0
    pairs = collections.Counter()
    for r in rb:
        m = ka.get(key(r))
        if not m:
            unmatched += 1
            continue
        if m[0]["type"] == r["type"]:
            same_id += 1
        else:
            diff_id += 1
            pairs[(m[0]["type"], r["type"], path_at.get(key(r)))] += 1
    print("shipped: %d records, %d slots, %d nodes, guid block %s" % (len(ra), len(a.slots), len(a.nodes), collections.Counter(x["guid"] >> 20 for x in ra).most_common(1)))
    print("native : %d records, %d slots, %d nodes, guid block %s, second field %s" % (len(rb), len(b.slots), len(b.nodes), collections.Counter(x["guid"] >> 20 for x in rb).most_common(1), collections.Counter(x["two"] for x in rb).most_common(2)))
    print("native records matched to a shipped record by transform: %d (same type id %d, different %d), unmatched %d" % (same_id + diff_id, same_id, diff_id, unmatched))
    offs = collections.Counter(n - s for (s, n, p) in pairs.elements())
    print("type id offsets native - shipped (top):", offs.most_common(8))
    for (s, n, p), c in pairs.most_common(8):
        print("  shipped %d -> native %d  x%d  %s" % (s, n, c, p))
    print("shipped records with no native counterpart: %d" % (len(ra) - same_id - diff_id))


if __name__ == "__main__":
    main(*sys.argv[1:4])
