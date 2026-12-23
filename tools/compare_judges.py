"""The same table for any judge: the current formula, the learned boosts, and where the judge goes wrong.

    python tools/compare_judges.py data/local/<strong run>/graphs data/local/<other run>/graphs ...

The first run is the one the others are compared with. Method, folds and settings are those of fit_boosts.py.
"""
import argparse
import collections
import functools
import multiprocessing
import pathlib
import sys

import numpy as np

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import accuracy_score
import fit_boosts
import fit_weights
import legal_graph
from fit_weights import GROUPS


def ranking(values, no_violation, resamples=1000):
    """How often a random non-violation gets a higher value than a random violation, with a 95% range. 50 = chance."""
    def share(high, low):
        return 100 * np.mean((high[:, None] > low) + 0.5 * (high[:, None] == low))
    if not (no_violation.any() and (~no_violation).any()):
        return float("nan"), float("nan"), float("nan")
    dice, high, low = np.random.default_rng(0), values[no_violation], values[~no_violation]
    spread = [share(dice.choice(high, len(high)), dice.choice(low, len(low))) for _ in range(resamples)]
    return share(high, low), *np.percentile(spread, [2.5, 97.5])


def average_gain(runs, now, truth, resamples=5000):
    """Boosts minus no boosts, averaged over all the splits, with a 95% range from redrawing the cases."""
    ids = sorted(truth)
    gain = np.mean([[(v.get(i) == truth[i]) * 1.0 - (now.get(i) == truth[i]) for i in ids] for v, _ in runs], axis=0)
    parts = [gain[[truth[i] == o for i in ids]] for o in accuracy_score.OUTCOMES]
    dice = np.random.default_rng(0)
    spread = [50 * sum(dice.choice(p, len(p)).mean() for p in parts) for _ in range(resamples)]
    return 50 * sum(p.mean() for p in parts), *np.percentile(spread, [2.5, 97.5])


def by_group(graphs, outcomes):
    """For each group: do the judge's scores lean the right way? Only cases with an argument in the group count.

    The value of a case is the sum of the State's scores minus the applicant's. Below 50 means that the scores
    point the wrong way, which is what a boost could repair.
    """
    result = {}
    for name, factors in GROUPS.items():
        lead = {i: [a["baseScore"] * (1 if a["side"] == "government" else -1)
                    for a in graphs[i]["arguments"] if a["factor"] in factors] for i in outcomes}
        ids = [i for i in outcomes if lead[i]]
        result[name] = (len(ids), *ranking(np.array([sum(lead[i]) for i in ids]),
                                           np.array([outcomes[i] == "no_violation" for i in ids])))
    return result


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("graphs", type=pathlib.Path, nargs="+", help="folders of saved graphs, the reference first")
    args.add_argument("--splits", type=int, default=20, help="how many ways to split the folds; the first one counts")
    args.add_argument("--only-new", action="store_true", help="do not fit the first run again, only compare with it")
    args = args.parse_args()
    test = accuracy_score.load_truth()
    extra = accuracy_score.load_truth(fit_weights.ROOT / "data/hudoc-train/cases.csv")
    reference = None
    for folder in args.graphs:
        graphs = legal_graph.load(folder)
        data = fit_boosts.Data(graphs, test, extra)
        now = {i: legal_graph.decide(graphs[i])["df-quad"] for i in data.test}
        if reference is None and args.only_new:
            reference = now
            continue
        arguments = [a for g in graphs.values() for a in g["arguments"]]
        print(f"\n=== {folder.parent.name}: {len(graphs)} cases, {len(arguments)} arguments, "
              f"{sum(bool(a.get('secondFactor')) for a in arguments)} second factors, "
              f"{sum(bool(a.get('concession')) for a in arguments)} concessions, "
              f"{len(data.outcomes) - len(data.test) - len(data.extra)} cases missing")
        print("scores given:", " ".join(f"{s:.1f}:{n}" for s, n in sorted(collections.Counter(
            round(a["baseScore"], 1) for a in arguments).items())))
        with multiprocessing.Pool() as pool:
            runs = pool.map(functools.partial(fit_boosts.cross_validate, data), range(args.splits), chunksize=1)
        boosted, learned = runs[0]
        print(f"{'':<28}{'balanced (likely range)':<20}{'violations':>9}{'non-violations':>16}{'plain':>7}")
        print(fit_weights.row("df-quad", now, test))
        print(fit_weights.row("df-quad, learned boosts", boosted, test))
        print("boosts minus no boosts: %+.1f (%+.1f to %+.1f)" % fit_boosts.difference(boosted, now, test))
        plain = accuracy_score.score(now, test, 40)["score"]
        scores = [accuracy_score.score(v, test, 40)["score"] for v, _ in runs]
        print(f"over {len(scores)} splits: mean {np.mean(scores):.1f}, {min(scores):.1f} to {max(scores):.1f}; "
              f"better than no boosts in {sum(s > plain + 1e-9 for s in scores)}, "
              f"worse in {sum(s < plain - 1e-9 for s in scores)}")
        print("average gain over the splits: %+.1f (%+.1f to %+.1f)" % average_gain(runs, now, test))
        if reference is None:
            reference = now
        else:
            print("this judge minus the reference judge, no boosts: %+.1f (%+.1f to %+.1f)"
                  % fit_boosts.difference(now, reference, test))
            print("this judge with boosts minus the reference judge without: %+.1f (%+.1f to %+.1f)"
                  % fit_boosts.difference(boosted, reference, test))
        print("boosts in the five folds, and how well the judge's scores in that group point the right way "
              "(50 = chance, below = wrong way):")
        for g, (name, (n, value, low, high)) in enumerate(by_group(graphs, test).items()):
            print(f"  {name:<22}" + "".join(f"{f['boosts'][g]:>6.2f}" for f in learned)
                  + f"   {value:>3.0f} ({low:.0f} to {high:.0f}), {n} cases")


if __name__ == "__main__":
    main()
