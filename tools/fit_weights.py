"""Fit how much each part of the Court's test counts, with a linear program, on a frozen run.

    python tools/fit_weights.py data/local/<model>/graphs [--save data/legal-test/weights.json]

Needs scipy (pip install scipy). It runs no model: it reads the graphs that RealGraphRun saved for the 100 test cases
and the 40 training-only cases, and the real outcomes.

What is fitted: 7 weights, one per group of factors, and one constant for how much the State has to show. The
verdict is "no violation" when constant + sum(weight * points for the State minus points for the applicant) > 0.
Weights cannot be negative, so an argument can never hurt the side it supports.

How overfitting is held back:
- The 100 are split into 5 folds with the same mix. Every verdict comes from weights fitted without that fold.
- The 40 extra cases are only ever trained on. Related cases stay in the same fold.
- Both outcomes count equally in the fit, whatever their number.
- A penalty pulls the weights towards each other, so a group only counts for more or less than the rest when the
  cases show it clearly. The strongest penalty is the plain legal graph with a fitted constant. Its size is chosen
  inside the training folds by balanced accuracy, and an even result goes to the larger penalty.

The number to report is the one on the first split. The other splits only show how much luck the split brings.
"""
import argparse
import json
import pathlib
import random
import sys

import numpy as np
from scipy.optimize import linprog

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import accuracy_score
import legal_graph

ROOT = pathlib.Path(__file__).resolve().parent.parent
GROUPS = {
    "lawfulness and aim": ["interference", "legal_basis", "legitimate_aim"],
    "topic and people": ["public_interest", "speaker_role", "target_status", "prior_conduct"],
    "truth and care": ["fact_or_opinion", "good_faith"],
    "form and harm": ["tone_and_form", "reach_and_impact", "incitement"],
    "domestic decision": ["competing_interest", "domestic_reasoning", "procedural_fairness"],
    "sanction": ["sanction", "alternatives"],
    "necessity in general": ["necessity_overall"],
}
# The six related cases among the 100, from data/hudoc-train/README.md.
RELATED = {"001-167799", "001-108433", "001-78561", "001-78571", "001-218077", "001-216356"}
PENALTIES = (0.01, 0.03, 0.1, 0.3, 1.0)
SPLITS = 20


def features(graph):
    """Points for the State minus points for the applicant, for each group.

    As in legal_verdict, a step that is met settles nothing: lawfulness and aim can only count against the State,
    and interference only against the applicant. This also keeps every argument from hurting its own side.
    """
    points = legal_graph.factor_points(graph["arguments"])
    lead = {f: legal_graph.signed(state - applicant) for f, (applicant, state) in points.items()}
    lead["interference"] = max(0, lead["interference"])
    for step in ("legal_basis", "legitimate_aim"):
        lead[step] = min(0, lead[step])
    return [sum(lead[f] for f in factors) for factors in GROUPS.values()]


def fit(x, y, penalty):
    """The linear program. y is 1 for no violation and -1 for violation. Returns the weights and the constant.

    Minimise  sum(share * miss) + penalty * sum(gap)
    so that   y * (weights . x + constant) >= 1 - miss,  weights >= 0,  miss >= 0
              gap >= weight - common  and  gap >= common - weight,  for each weight,  common >= 0
    where the shares of each outcome add up to 1, and `common` is one weight that all groups are pulled towards.
    """
    x, y = np.asarray(x, float), np.asarray(y, float)
    n, k = x.shape
    share = np.where(y > 0, 1 / max((y > 0).sum(), 1), 1 / max((y < 0).sum(), 1))
    # the unknowns, in order: k weights, constant, common, k gaps, n misses
    cost = np.concatenate([np.zeros(k + 2), np.full(k, penalty), share])
    signs, one, none = y[:, None], np.ones((k, 1)), np.zeros((k, 1))
    left = np.vstack([
        np.hstack([-signs * x, -signs, np.zeros((n, 1 + k)), -np.eye(n)]),
        np.hstack([np.eye(k), none, -one, -np.eye(k), np.zeros((k, n))]),
        np.hstack([-np.eye(k), none, one, -np.eye(k), np.zeros((k, n))]),
    ])
    solved = linprog(cost, A_ub=left, b_ub=np.concatenate([-np.ones(n), np.zeros(2 * k)]), method="highs",
                     bounds=[(0, None)] * k + [(None, None), (0, None)] + [(0, None)] * (k + n))
    if not solved.success:
        raise RuntimeError(solved.message)
    return solved.x[:k], solved.x[k]


def predict(x, weights, constant):
    """1 for no violation. An even result is a violation: the State has to establish the need convincingly."""
    return np.where(np.asarray(x) @ weights + constant > 1e-9, 1, -1)


def balanced(predicted, y):
    return sum(np.mean(predicted[y == side] == side) for side in (1, -1)) / 2


def folds(ids, outcomes, count, seed):
    """Lists of ids with the same mix of outcomes. The related cases share a list."""
    dice = random.Random(seed)
    result = [[] for _ in range(count)]
    together = sorted(RELATED & set(ids))
    result[0] += together
    for outcome in accuracy_score.OUTCOMES:
        rest = sorted(i for i in ids if outcomes[i] == outcome and i not in together)
        dice.shuffle(rest)
        for i in rest:
            min(result, key=lambda f: sum(outcomes[j] == outcome for j in f)).append(i)
    return result


class Data:
    def __init__(self, graphs, test, extra):
        overlap = test.keys() & extra.keys()
        if overlap:
            raise ValueError(f"training-only cases among the test cases: {sorted(overlap)}")
        self.outcomes = {**test, **extra}
        self.missing = sorted(self.outcomes.keys() - graphs.keys())
        self.test = sorted(test.keys() & graphs.keys())
        self.extra = sorted(extra.keys() & graphs.keys())
        for i in self.test + self.extra:
            if not all(a.get("factor") for a in graphs[i]["arguments"]):
                raise ValueError(f"{i} has arguments without a legal factor. See data/legal-test/README.md")
        self.x = {i: features(graphs[i]) for i in self.test + self.extra}

    def arrays(self, ids):
        return (np.array([self.x[i] for i in ids]).reshape(len(ids), len(GROUPS)),
                np.array([1 if self.outcomes[i] == "no_violation" else -1 for i in ids]))

    def fit(self, ids, penalty):
        """Fit on some of the test cases plus all the extra ones."""
        return fit(*self.arrays(ids + self.extra), penalty)


def choose_penalty(data, ids, seed):
    """The penalty with the best balanced accuracy inside `ids`; the larger one when even."""
    parts = folds(ids, data.outcomes, 4, seed)
    best = (-1, None)
    for penalty in PENALTIES:
        guesses = []
        for part in parts:
            model = data.fit([i for i in ids if i not in part], penalty)
            guesses.append(predict(data.arrays(part)[0], *model))
        score = round(balanced(np.concatenate(guesses), data.arrays(sum(parts, []))[1]), 9)
        best = max(best, (score, penalty))
    return best[1]


def cross_validate(data, seed):
    """Verdicts for the test cases, each from weights that never saw the case, and what each fold learned."""
    verdicts, learned = {}, []
    for fold in folds(data.test, data.outcomes, 5, seed):
        train = [i for i in data.test if i not in fold]
        penalty = choose_penalty(data, train, seed)
        weights, constant = data.fit(train, penalty)
        for i, guess in zip(fold, predict(data.arrays(fold)[0], weights, constant)):
            verdicts[i] = "no_violation" if guess > 0 else "violation"
        x, y = data.arrays(train)
        learned.append({"penalty": penalty, "weights": weights, "constant": constant,
                        "train_score": 100 * balanced(predict(x, weights, constant), y)})
    return verdicts, learned


def row(name, verdicts, truth):
    s = accuracy_score.score(verdicts, truth)
    return (f"{name:<28}{s['score']:>6.1f}  ({s['low']:.0f} to {s['high']:.0f})".ljust(48)
            + f"{s['violations_found']:>8.0f}%{s['non_violations_found']:>12.0f}%{s['plain_accuracy']:>9.0f}%")


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("graphs", type=pathlib.Path, help="folder of saved graphs of one frozen run")
    args.add_argument("--save", type=pathlib.Path, help="write weights fitted on all the cases, for new cases")
    args = args.parse_args()
    test = accuracy_score.load_truth()
    extra = accuracy_score.load_truth(ROOT / "data/hudoc-train/cases.csv")
    graphs = legal_graph.load(args.graphs)
    data = Data(graphs, test, extra)
    if data.missing:
        print(f"WARNING: {len(data.missing)} of {len(data.outcomes)} cases have no graph. "
              "Missing test cases count as wrong.\n")

    if any(sum(test[i] == o for i in data.test) < 5 for o in accuracy_score.OUTCOMES):
        sys.exit("Too few test cases to split into five folds.")
    print(f"{'':<28}{'balanced (likely range)':<20}{'violations':>9}{'non-violations':>16}{'plain':>7}")
    print(row("always violation", {i: "violation" for i in test}, test))
    decided = {i: legal_graph.decide(graphs[i]) for i in data.test}
    for name in ("df-quad", "euler", "qe", "legal"):
        print(row(name, {i: d[name] for i, d in decided.items()}, test))
    verdicts, learned = cross_validate(data, seed=0)
    print(row("legal, fitted weights", verdicts, test))

    train = np.mean([f["train_score"] for f in learned])
    others = [accuracy_score.score(cross_validate(data, seed)[0], test, 40)["score"] for seed in range(1, SPLITS)]
    print(f"\nFitted weights on the cases they were fitted on: {train:.1f}. A large gap to the score above "
          f"means overfitting.\nOther ways to split the folds give {min(others):.1f} to {max(others):.1f}.")
    print("\nWeight of each group in the five folds:")
    for g, name in enumerate(GROUPS):
        print(f"  {name:<22}" + "".join(f"{f['weights'][g]:>7.2f}" for f in learned))
    print(f"  {'constant':<22}" + "".join(f"{f['constant']:>7.2f}" for f in learned))

    if args.save:
        penalty = choose_penalty(data, data.test, 0)
        weights, constant = data.fit(data.test, penalty)
        args.save.write_text(json.dumps({
            "run": args.graphs.as_posix(), "penalty": penalty, "constant": round(constant, 6),
            "groups": {name: {"weight": round(w, 6), "factors": GROUPS[name]} for name, w in zip(GROUPS, weights)},
            "note": "Fitted on every case, so do not score these weights on the same cases.",
        }, indent=1) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
