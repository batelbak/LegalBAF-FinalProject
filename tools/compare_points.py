"""How much do repeated runs differ? Compares their legal points, and their verdicts with each other.

    python tools/compare_points.py data/local/<run> data/local/<repeat> [data/local/<repeat> ...]

Every pair of runs is compared on the cases they share. The Court's real outcome is never read or printed,
only whether two runs give the same verdict. To know what a different grouping adds, also compare two runs
that share the same points: links and scores can change by themselves.
"""
import argparse
import itertools
import json
import pathlib
import sys

SIDES = ("applicant", "government")


def pairs(side):
    """The pairs of sentences that are in one point."""
    return {pair for p in side["points"] for pair in itertools.combinations(sorted(p["sentences"]), 2)}


def compare_side(a, b):
    """(same grouping, pairs joined in both runs, pairs joined in at least one)."""
    if a["sentences"] != b["sentences"]:
        raise ValueError("the two runs don't have the same sentences")
    first, second = pairs(a), pairs(b)
    return first == second, len(first & second), len(first | second)


def load(run, folder):
    return {p.stem: json.loads(p.read_text(encoding="utf-8")) for p in sorted((run / folder).glob("*.json"))}


def compare_points(a, b):
    result = {"sides": 0, "same": 0, "both": 0, "either": 0, "cases": 0, "same_cases": 0, "changed": []}
    for case in sorted(a.keys() & b.keys()):
        same_case = True
        for side in SIDES:
            same, both, either = compare_side(a[case][side], b[case][side])
            result["sides"] += 1
            result["same"] += same
            result["both"] += both
            result["either"] += either
            if not same:
                same_case = False
                result["changed"].append((case, side, len(a[case][side]["points"]), len(b[case][side]["points"])))
        result["cases"] += 1
        result["same_cases"] += same_case
    return result


def gap(graph):
    return graph["violationStrength"] - graph["noViolationStrength"]


def compare_verdicts(a, b, close=0.01):
    """Cases whose verdict differs, how many of those were too close to call in a run, and the median change of the gap."""
    cases = sorted(a.keys() & b.keys())
    flipped = [c for c in cases if a[c]["predictedOutcome"] != b[c]["predictedOutcome"]]
    near = [c for c in flipped if min(abs(gap(a[c])), abs(gap(b[c]))) < close]
    moves = sorted(abs(gap(a[c]) - gap(b[c])) for c in cases)
    return {"cases": len(cases), "flipped": len(flipped), "close": len(near),
            "median_move": moves[len(moves) // 2] if moves else 0.0}


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("runs", type=pathlib.Path, nargs="+")
    runs = args.parse_args().runs
    if len(runs) < 2:
        args.error("give at least two runs")
    sys.stdout.reconfigure(encoding="utf-8")
    for a, b in itertools.combinations(runs, 2):
        print(f"{a.name}  against  {b.name}")
        points = compare_points(load(a, "points"), load(b, "points"))
        if points["cases"]:
            share = points["both"] / points["either"] if points["either"] else 1
            print(f"  points: same in {points['same_cases']} of {points['cases']} cases and {points['same']} of "
                  f"{points['sides']} sides; of the sentence pairs joined in either run, {share:.0%} are joined in both")
            for case, side, before, after in points["changed"]:
                print(f"    {case}  {side:<10}  {before} points -> {after}")
        verdicts = compare_verdicts(load(a, "graphs"), load(b, "graphs"))
        if verdicts["cases"]:
            print(f"  verdicts: {verdicts['flipped']} of {verdicts['cases']} cases flip, {verdicts['close']} of them "
                  f"too close to call in one of the runs; median change of V minus NV {verdicts['median_move']:.3f}")


if __name__ == "__main__":
    main()
