"""Compare graph versions on the same cases: the verdicts, and how much of a real argument graph each one is.

    python tools/compare_shapes.py <old run> <new run> [--first 40]

<old run> was made with the old link rules and two roots, <new run> with the QBAF rules, with two roots or one. It runs no model.
Four rows come from the two runs:

  1  no change             the old run as it was saved
  2  new links, two roots  the new run, with every main point at its own side's decision (the default)
  3  old links, one root   the old run, with every link to V or NV read as one link to V
  4  new links, one root   the new run, with every main point at V

In row 2 the score is 2(V - NV), as in QbafSemantics.java, so its distance from 0 is on the same scale as with one root.
In row 1 it is V - NV, as those runs were saved, which is about half of that.

The cases are the first ids of data/hudoc-sample/ids.txt, which holds no outcomes. With --shape-only --ids, any other
cases: then the real outcomes are never read, and only the shape is printed.
"""
import argparse
import json
import pathlib
import statistics

import accuracy_score
import legal_graph

ROOT = pathlib.Path(__file__).resolve().parent.parent
ROOTS = legal_graph.DECISIONS
CLOSE = 0.01


def one_root(arguments):
    """Every argument that answers V or NV answers V, once."""
    return [a | {"edges": ([to_root(a)] if answers_root(a) else []) + between(a)} for a in arguments]


def two_roots(arguments):
    """Every main point supports the decision its own side asks for."""
    own = {"applicant": "V", "government": "NV"}
    return [a | {"edges": ([{"to": own[a["side"]], "relation": "support"}] if answers_root(a) else []) + between(a)}
            for a in arguments]


def flat(arguments):
    """Every argument straight at the root, and no links between arguments."""
    return [a | {"edges": [to_root(a)]} for a in arguments]


def to_root(a):
    return {"to": "V", "relation": "support" if a["side"] == "applicant" else "attack"}


def answers_root(a):
    return any(e["to"] in ROOTS for e in a["edges"])


def between(a):
    return [e for e in a["edges"] if e["to"] not in ROOTS]


def score(arguments):
    """From -1 (no violation) to 1 (violation)."""
    s = legal_graph.strengths(arguments, legal_graph.df_quad)
    return s["V"] - s["NV"] if any(e["to"] == "NV" for a in arguments for e in a["edges"]) else 2 * s["V"] - 1


def verdict(value):
    return legal_graph.verdict(value, 0)


def depths(arguments):
    """Argument -> layer: under the root if it answers the root, else under the argument it is a reason for, else under
    the nearest one it attacks. The same as in graph-view.html."""
    side = {a["id"]: a["side"] for a in arguments}
    depth, changed = dict.fromkeys(ROOTS, 0), True
    while changed:
        changed = False
        for a in arguments:
            own = [e for e in a["edges"] if side.get(e["to"]) == a["side"]]
            above = [depth[e["to"]] for e in ([] if answers_root(a) else own or a["edges"]) if e["to"] in depth]
            layer = 1 if answers_root(a) else min(above) + 1 if above else None
            if layer and depth.get(a["id"]) != layer:
                depth[a["id"]], changed = layer, True
    return {i: d for i, d in depth.items() if i not in ROOTS}


def row(graphs, truth, scale=1):
    """The numbers of one version. graphs: case id -> arguments. truth is empty when only the shape is wanted."""
    scores = {i: scale * score(g) for i, g in graphs.items()}
    hits = {o: [verdict(scores[i]) == o for i in graphs if truth.get(i) == o] for o in accuracy_score.OUTCOMES}
    arguments = [a for g in graphs.values() for a in g]
    depth = [d for g in graphs.values() for d in depths(g).values()]
    side = {(i, a["id"]): a["side"] for i, g in graphs.items() for a in g}
    links = [side[i, e["to"]] == a["side"] for i, g in graphs.items() for a in g for e in between(a)]
    return {
        "hits": {o: (sum(h), len(h)) for o, h in hits.items()},
        "balanced": statistics.mean(100 * sum(h) / len(h) for h in hits.values()) if all(hits.values()) else None,
        "close": sum(abs(s) < CLOSE for s in scores.values()),
        "median score": statistics.median(map(abs, scores.values())),
        "answer another argument": sum(bool(between(a)) for a in arguments) / len(arguments),
        "links per argument": len(links) / len(arguments),
        "supports": sum(links), "attacks": len(links) - sum(links),
        "deeper than 1": sum(d > 1 for d in depth) / len(arguments),
        "deepest": statistics.mean(max(depths(g).values()) for g in graphs.values()),
        "flat changes": sum(verdict(scores[i]) != verdict(score(flat(g))) for i, g in graphs.items()),
        "verdicts": {i: verdict(s) for i, s in scores.items()},
    }


def rows(old, new, truth):
    result = {"1 no change": row(old, truth)}
    if new:
        result["2 new links, two roots"] = row({i: two_roots(g) for i, g in new.items()}, truth, scale=2)
    result["3 old links, one root"] = row({i: one_root(g) for i, g in old.items()}, truth)
    if new:
        result["4 new links, one root"] = row({i: one_root(g) for i, g in new.items()}, truth)
    return result


def load(run, ids):
    graphs = {}
    for i in ids:
        path = pathlib.Path(run) / "graphs" / f"{i}.json"
        if path.exists():
            graphs[i] = json.loads(path.read_text(encoding="utf-8"))["arguments"]
    return graphs


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("old", type=pathlib.Path)
    args.add_argument("new", type=pathlib.Path, nargs="?", help="leave out to print only rows 1 and 3")
    args.add_argument("--ids", nargs="+", help="these cases instead of the first ones; needs --shape-only")
    args.add_argument("--shape-only", action="store_true", help="don't read the real outcomes")
    args.add_argument("--first", type=int, default=40, help="how many ids of data/hudoc-sample/ids.txt")
    args = args.parse_args()
    if args.ids and not args.shape_only:
        raise SystemExit("--ids needs --shape-only: the outcomes are only for the fixed table cases")
    ids = args.ids or (ROOT / "data/hudoc-sample/ids.txt").read_text(encoding="utf-8").split()[:args.first]
    old, new = load(args.old, ids), load(args.new, ids) if args.new else {}
    missing = [i for i in ids if i not in old or (args.new and i not in new)]
    if missing:
        raise SystemExit(f"{len(missing)} of {len(ids)} cases are missing: {' '.join(missing)}")
    truth = {} if args.shape_only else {i: o for i, o in accuracy_score.load_truth().items() if i in ids}
    table = rows(old, new, truth)
    print(f"{len(ids)} cases." if args.shape_only else f"{len(ids)} cases. Always 'violation': "
          + ", ".join(f"{sum(t == o for t in truth.values()) if o == 'violation' else 0}/"
                      f"{sum(t == o for t in truth.values())} {o}" for o in accuracy_score.OUTCOMES) + ", balanced 50.0")
    for name, r in table.items():
        right = "" if args.shape_only else "right: " + ", ".join(
            f"{h}/{n} {o}" for o, (h, n) in r["hits"].items()) + f"; balanced {r['balanced']:.1f}; "
        print(f"\n{name}\n  {right}too close to call {r['close']}; median distance from 0 {r['median score']:.3f}")
        print(f"  arguments that answer another argument {r['answer another argument']:.0%}; links between arguments "
              f"{r['links per argument']:.2f} per argument ({r['attacks']} attacks, {r['supports']} supports)")
        print(f"  not directly at the root {r['deeper than 1']:.0%}; deepest layer {r['deepest']:.1f} on average; verdicts that change when "
              f"every argument goes straight to the root {r['flat changes']}")
        changed = sum(r["verdicts"][i] != table["1 no change"]["verdicts"][i] for i in ids)
        print(f"  verdicts that differ from row 1: {changed}")


if __name__ == "__main__":
    main()
