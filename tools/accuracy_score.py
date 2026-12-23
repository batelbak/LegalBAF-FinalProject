"""The accuracy score: how often the final verdict matches the Court. It looks at nothing else.

    python tools/accuracy_score.py data/local/ollama-gpt-oss-20b/graphs
    python tools/accuracy_score.py verdicts.csv          (columns: id,predicted)

Use it to improve the graph and the algorithm. The score is balanced accuracy: the average of the share
of real violations found and the share of real non-violations found. Always giving the same verdict
scores 50, whatever the mix of cases. A tie or a missing verdict counts as wrong.
The arguments, their weights and the model score are never read. Verdicts that are too close to call are
reported next to the score, and still count.
"""
import argparse
import csv
import json
import pathlib
import random

ROOT = pathlib.Path(__file__).resolve().parent.parent
TRUTH = ROOT / "data/hudoc-sample/cases.csv"
OUTCOMES = ("violation", "no_violation")


def load_truth(path=TRUTH):
    with open(path, encoding="utf-8", newline="") as f:
        return {row["id"]: row["outcome"] for row in csv.DictReader(f)}


def load_verdicts(source):
    """Only the verdict of each case: from a folder of graphs or simulations, or from a CSV file."""
    source = pathlib.Path(source)
    if source.is_file():
        with open(source, encoding="utf-8", newline="") as f:
            return {row["id"]: row["predicted"] for row in csv.DictReader(f)}
    verdicts = {}
    for path in sorted(source.glob("*.json")):
        saved = json.loads(path.read_text(encoding="utf-8"))
        verdicts[path.stem] = saved.get("predictedOutcome", saved.get("predicted"))
    return verdicts


def close_calls(source, truth, gap=0.01):
    """Cases of `truth` whose two decisions are less than `gap` apart (QbafSemantics.CLOSE_CALL), or None without strengths."""
    source = pathlib.Path(source)
    if source.is_file():
        return None
    found = []
    for path in sorted(source.glob("*.json")):
        saved = json.loads(path.read_text(encoding="utf-8"))
        if path.stem in truth and "violationStrength" in saved \
                and abs(saved["violationStrength"] - saved["noViolationStrength"]) < gap:
            found.append(path.stem)
    return found


def balanced(hits):
    """hits: outcome -> list of True/False. The average of the two shares, from 0 to 100."""
    return 100 * sum(sum(h) / len(h) for h in hits.values()) / len(hits)


def score(verdicts, truth, resamples=2000):
    """Every case in `truth` counts. Verdicts on other cases are ignored."""
    hits = {o: [verdicts.get(i) == o for i, real in sorted(truth.items()) if real == o] for o in OUTCOMES}
    if not all(hits.values()):
        raise ValueError("the cases must include both outcomes")
    dice = random.Random(0)
    spread = sorted(balanced({o: dice.choices(h, k=len(h)) for o, h in hits.items()}) for _ in range(resamples))
    return {
        "score": balanced(hits),
        "low": spread[int(0.025 * resamples)], "high": spread[int(0.975 * resamples) - 1],
        "violations_found": 100 * sum(hits["violation"]) / len(hits["violation"]),
        "non_violations_found": 100 * sum(hits["no_violation"]) / len(hits["no_violation"]),
        "plain_accuracy": 100 * sum(map(sum, hits.values())) / len(truth),
        "always_violation": 100 * len(hits["violation"]) / len(truth),
        "cases": len(truth), "missing": sorted(truth.keys() - verdicts.keys()),
    }


def report(s, close=None):
    lines = [f"ACCURACY SCORE  {s['score']:.0f} / 100   (likely between {s['low']:.0f} and {s['high']:.0f}; "
             "always giving one verdict = 50)",
             f"  violations found      {s['violations_found']:.0f}%",
             f"  non-violations found  {s['non_violations_found']:.0f}%",
             f"  plain accuracy        {s['plain_accuracy']:.0f}%   (always \"violation\" = {s['always_violation']:.0f}%)"]
    if close is not None:
        lines.append(f"  too close to call     {len(close)} of {s['cases']} cases (gap under 0.01; still counted above)")
    if s["missing"]:
        lines.append(f"  WARNING: {len(s['missing'])} of {s['cases']} cases have no verdict and were counted as wrong")
    return "\n".join(lines)


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("verdicts", help="folder of graphs or simulations, or a CSV file")
    args.add_argument("--truth", type=pathlib.Path, default=TRUTH, help="CSV file with the columns id and outcome")
    args = args.parse_args()
    truth = load_truth(args.truth)
    print(report(score(load_verdicts(args.verdicts), truth), close_calls(args.verdicts, truth)))


if __name__ == "__main__":
    main()
