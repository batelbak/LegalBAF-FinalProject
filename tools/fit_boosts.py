"""Learn a boost for each group of legal factors, on top of the judge's scores, inside DF-QuAD.

    python tools/fit_boosts.py data/local/<model>/graphs

Needs scipy. It runs no model. Every argument has two numbers: the judge's score, and the boost of its group.

    score used = 1 - (1 - judge's score) ^ boost

A boost of 1 changes nothing, 2 makes the argument count like two copies of itself (that is how DF-QuAD adds up
supporters), and 0 removes it. The score stays between 0 and 1, and a better argument still never hurts its side.

DF-QuAD is not linear in the boosts, so this is not one linear program but a series of them: around the current
boosts the formula is replaced by a straight line, a linear program finds the best small step, and the step is
kept only if it helps on the real formula. This finds a good solution, not a guaranteed best one.

Folds, related cases, the 40 training-only cases and the choice of the penalty are as in fit_weights.py. The
penalty pulls every boost towards 1, so the strongest penalty is the current formula itself.
"""
import argparse
import pathlib
import sys

import numpy as np
from scipy.optimize import linprog

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import accuracy_score
import fit_weights
import legal_graph
from fit_weights import GROUPS, balanced, folds, predict

PENALTIES = (0.01, 0.03, 0.1, 0.3, 10.0)
LARGEST = 4.0
STEPS = 25


class Cases:
    """All graphs as arrays, so that DF-QuAD runs on every case and several sets of boosts at once."""

    def __init__(self, graphs, ids):
        group = {f: g for g, factors in enumerate(GROUPS.values()) for f in factors}
        size = max(len(graphs[i]["arguments"]) for i in ids) + 2
        shape = (len(ids), size)
        self.base = np.zeros(shape)
        self.group = np.full(shape, len(GROUPS))  # the last one is "no group": its boost stays 1
        self.links = {r: np.zeros(shape + (size,), bool) for r in ("support", "attack")}
        for c, i in enumerate(ids):
            order = self._leaves_first(graphs[i]["arguments"])
            place = {a["id"]: n for n, a in enumerate(order)} | {"V": size - 2, "NV": size - 1}
            for a in order:
                self.base[c, place[a["id"]]] = a["baseScore"]
                self.group[c, place[a["id"]]] = group.get(a["factor"], len(GROUPS))
                for e in a["edges"]:
                    self.links[e["relation"]][c, place[e["to"]], place[a["id"]]] = True
            self.base[c, -2:] = 0.5

    @staticmethod
    def _leaves_first(arguments):
        """Every argument after all the arguments that answer it."""
        waiting, done = list(arguments), []
        while waiting:
            targets = {e["to"] for a in waiting for e in a["edges"]}
            ready = [a for a in waiting if a["id"] not in targets]
            if not ready:
                raise ValueError("the graph has a cycle")
            done += ready
            waiting = [a for a in waiting if a["id"] in targets]
        return done

    def lead(self, boosts):
        """The lead of NV over V for each set of boosts (rows) and case (columns), on the logit scale.

        The logit keeps the order of the two strengths, and does not flatten when both are close to 1.
        """
        boosts = np.column_stack([boosts, np.ones(len(boosts))])
        base = 1 - (1 - self.base) ** boosts[:, self.group]
        base[:, :, -2:] = 0.5
        rest = np.ones_like(base)  # 1 - strength, filled in from the leaves up
        up = down = None
        for n in range(base.shape[2]):
            down = np.where(self.links["attack"][:, n], rest, 1).prod(axis=2)
            up = np.where(self.links["support"][:, n], rest, 1).prod(axis=2)
            move = down - up  # (1 - up) - (1 - down): positive when the supporters are stronger
            b = base[:, :, n]
            rest[:, :, n] = 1 - np.where(move <= 0, b + b * move, b + (1 - b) * move)
        gap = np.clip(rest[:, :, -2:], 1e-12, 1 - 1e-12)
        logit = np.log((1 - gap) / gap)
        return logit[:, :, 1] - logit[:, :, 0]


def loss(lead, y, share, boosts, penalty):
    return share @ np.maximum(0, 1 - y * lead) + penalty * np.abs(boosts - 1).sum()


def fit(cases, rows, y, penalty):
    """Boosts for the cases in `rows`. y is 1 for no violation and -1 for violation."""
    k = len(GROUPS)
    boosts = np.ones(k)
    scale = np.median(np.abs(cases.lead(boosts[None])[0, rows])) or 1.0
    share = np.where(y > 0, 1 / (y > 0).sum(), 1 / (y < 0).sum())
    lead = cases.lead(boosts[None])[0, rows] / scale
    best, reach, n = loss(lead, y, share, boosts, penalty), 0.5, len(rows)
    for _ in range(STEPS):
        small = 1e-4
        slope = (cases.lead(boosts + small * np.eye(k))[:, rows] / scale - lead).T / small
        # unknowns: k new boosts, k gaps from 1, n misses
        signs = y[:, None]
        left = np.vstack([np.hstack([-signs * slope, np.zeros((n, k)), -np.eye(n)]),
                          np.hstack([np.eye(k), -np.eye(k), np.zeros((k, n))]),
                          np.hstack([-np.eye(k), -np.eye(k), np.zeros((k, n))])])
        right = np.concatenate([y * (lead - slope @ boosts) - 1, np.ones(k), -np.ones(k)])
        solved = linprog(np.concatenate([np.zeros(k), np.full(k, penalty), share]), A_ub=left, b_ub=right,
                         bounds=[(max(0, b - reach), min(LARGEST, b + reach)) for b in boosts]
                         + [(0, None)] * (k + n), method="highs")
        if not solved.success:
            raise RuntimeError(solved.message)
        tried = solved.x[:k]
        new_lead = cases.lead(tried[None])[0, rows] / scale
        value = loss(new_lead, y, share, tried, penalty)
        if value < best - 1e-6:
            boosts, lead, best = tried, new_lead, value
        else:
            reach /= 4
            if reach < 0.01:
                break
    return boosts


class Data:
    def __init__(self, graphs, test, extra):
        checked = fit_weights.Data(graphs, test, extra)  # the same checks on the cases
        self.outcomes, self.test, self.extra = checked.outcomes, checked.test, checked.extra
        ids = self.test + self.extra
        self.row = {i: n for n, i in enumerate(ids)}
        self.cases = Cases(graphs, ids)

    def y(self, ids):
        return np.array([1 if self.outcomes[i] == "no_violation" else -1 for i in ids])

    def fit(self, ids, penalty):
        ids = ids + self.extra
        return fit(self.cases, np.array([self.row[i] for i in ids]), self.y(ids), penalty)

    def predict(self, ids, boosts):
        lead = self.cases.lead(boosts[None])[0, [self.row[i] for i in ids]]
        return predict(lead[:, None], np.ones(1), 0.0)


def cross_validate(data, seed):
    verdicts, learned = {}, []
    for fold in folds(data.test, data.outcomes, 5, seed):
        train = [i for i in data.test if i not in fold]
        parts, best = folds(train, data.outcomes, 4, seed), (-1, None)
        for penalty in PENALTIES:
            guesses = [data.predict(p, data.fit([i for i in train if i not in p], penalty)) for p in parts]
            best = max(best, (round(balanced(np.concatenate(guesses), data.y(sum(parts, []))), 9), penalty))
        boosts = data.fit(train, best[1])
        for i, guess in zip(fold, data.predict(fold, boosts)):
            verdicts[i] = "no_violation" if guess > 0 else "violation"
        learned.append({"penalty": best[1], "boosts": boosts,
                        "train_score": 100 * balanced(data.predict(train, boosts), data.y(train))})
    return verdicts, learned


def difference(first, second, truth, resamples=5000):
    """Balanced accuracy of `first` minus `second` on the same cases, with a 95% range."""
    dice, ids = np.random.default_rng(0), sorted(truth)
    gain = np.array([(first.get(i) == truth[i]) * 1.0 - (second.get(i) == truth[i]) for i in ids])
    parts = [gain[[truth[i] == o for i in ids]] for o in accuracy_score.OUTCOMES]
    spread = [50 * sum(dice.choice(p, len(p)).mean() for p in parts) for _ in range(resamples)]
    return 50 * sum(p.mean() for p in parts), *np.percentile(spread, [2.5, 97.5])


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("graphs", type=pathlib.Path, help="folder of saved graphs of one frozen run")
    args.add_argument("--splits", type=int, default=1, help="also try this many other ways to split the folds")
    args = args.parse_args()
    test = accuracy_score.load_truth()
    extra = accuracy_score.load_truth(fit_weights.ROOT / "data/hudoc-train/cases.csv")
    graphs = legal_graph.load(args.graphs)
    data = Data(graphs, test, extra)
    now = {i: legal_graph.decide(graphs[i])["df-quad"] for i in data.test}
    verdicts, learned = cross_validate(data, 0)
    print(f"{'':<28}{'balanced (likely range)':<20}{'violations':>9}{'non-violations':>16}{'plain':>7}")
    print(fit_weights.row("always violation", {i: "violation" for i in test}, test))
    print(fit_weights.row("df-quad", now, test))
    print(fit_weights.row("df-quad, learned boosts", verdicts, test))
    print("\nBoosts minus no boosts: %+.1f (95%% range %+.1f to %+.1f)" % difference(verdicts, now, test))
    print(f"Verdicts changed: {sum(verdicts[i] != now[i] for i in data.test)}")
    print(f"On the cases they were fitted on: {np.mean([f['train_score'] for f in learned]):.1f}")
    print("\nBoost of each group in the five folds (1 = no change):")
    for g, name in enumerate(GROUPS):
        print(f"  {name:<22}" + "".join(f"{f['boosts'][g]:>7.2f}" for f in learned))
    print(f"  {'penalty':<22}" + "".join(f"{f['penalty']:>7.2f}" for f in learned))
    for seed in range(1, args.splits):
        s = accuracy_score.score(cross_validate(data, seed)[0], test, 40)["score"]
        print(f"split {seed}: {s:.1f}", flush=True)


if __name__ == "__main__":
    main()
