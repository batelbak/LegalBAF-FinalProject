"""Tests for the legal-test graph and the fitting step: python -m unittest discover -s tools"""
import copy
import json
import random
import unittest
import unittest.mock

import numpy as np

import accuracy_score
import fit_weights
import legal_graph
from legal_graph import NECESSITY, factor_points, legal_verdict

TEST = accuracy_score.load_truth()
EXTRA = accuracy_score.load_truth(fit_weights.ROOT / "data/hudoc-train/cases.csv")


def argument(i, side, factor, score, targets=None, concession=False):
    own = "V" if side == "applicant" else "NV"
    edges = [{"from": i, "to": t, "relation": "support" if t in (own,) or t[0] == i[0] else "attack"}
             for t in targets or [own]]
    return {"id": i, "side": side, "factor": factor, "baseScore": score, "concession": concession, "edges": edges}


def made_up_case(dice, lean=0.0, factors=None):
    """Random arguments. lean > 0 makes the State's arguments stronger, on `factors` only if given."""
    arguments = []
    for n in range(1, dice.randint(4, 9)):
        for letter, side in (("A", "applicant"), ("G", "government")):
            factor = dice.choice(list(legal_graph.FACTORS))
            shift = lean * (1 if side == "government" else -1) if factors is None or factor in factors else 0
            earlier = [a["id"] for a in arguments]
            targets = [dice.choice(earlier)] if earlier and dice.random() < 0.3 else None
            arguments.append(argument(f"{letter}{n}", side, factor,
                                      min(1, max(0, dice.uniform(0.2, 0.8) + shift)), targets))
    return {"arguments": arguments}


def made_up_run(seed, lean, factors=None):
    dice = random.Random(seed)
    return {i: made_up_case(dice, lean if o == "no_violation" else -lean, factors)
            for i, o in {**TEST, **EXTRA}.items()}


class LegalGraph(unittest.TestCase):
    def test_df_quad_gives_the_strengths_the_java_code_saved(self):
        compared = 0
        for folder in (legal_graph.ROOT / "data/local").glob("*/graphs"):
            for graph in legal_graph.load(folder).values():
                s = legal_graph.strengths(graph["arguments"], legal_graph.df_quad)
                self.assertAlmostEqual(s["V"], graph["violationStrength"], places=6)
                # one root: Java saves 1 - V. Two roots: its own strength, also when no argument answers NV
                nv = min((s["NV"], 1 - s["V"]), key=lambda x: abs(x - graph["noViolationStrength"]))
                if any(e["to"] == "NV" for a in graph["arguments"] for e in a["edges"]):
                    nv = s["NV"]
                self.assertAlmostEqual(nv, graph["noViolationStrength"], places=6)
                compared += 1
        self.assertGreaterEqual(compared, 15)

    def test_quadratic_energy_by_hand(self):
        # energy 0.5 + 0.7 - 0.2 = 1, so half of the way from the base score to 1
        self.assertAlmostEqual(legal_graph.quadratic_energy(0.5, [0.5, 0.7], [0.2]), 0.75)
        self.assertAlmostEqual(legal_graph.quadratic_energy(0.4, [], [1.0]), 0.2)
        self.assertEqual(legal_graph.quadratic_energy(0.3, [0.6], [0.6]), 0.3)

    def verdict(self, *arguments):
        return legal_verdict(factor_points(list(arguments)))[0]

    def test_the_steps_of_the_test(self):
        strong_state = argument("G1", "government", "competing_interest", 0.9)
        self.assertEqual(self.verdict(strong_state), "no_violation")
        self.assertEqual(self.verdict(), "violation", "with nothing said, the State has not shown the need")
        self.assertEqual(self.verdict(strong_state, argument("A1", "applicant", "legal_basis", 0.6)), "violation")
        self.assertEqual(self.verdict(strong_state, argument("A1", "applicant", "legal_basis", 0.6),
                                      argument("G2", "government", "legal_basis", 0.8)), "no_violation")
        strong_applicant = argument("A1", "applicant", "public_interest", 0.9)
        self.assertEqual(self.verdict(strong_applicant), "violation")
        denial = argument("G1", "government", "interference", 0.7)
        self.assertEqual(self.verdict(strong_applicant, denial), "no_violation")
        self.assertEqual(self.verdict(strong_applicant, {**denial, "concession": True}), "violation")

    def test_a_stronger_argument_never_hurts_its_own_side(self):
        dice = random.Random(1)
        weights = np.array([dice.random() for _ in fit_weights.GROUPS])
        for _ in range(400):
            graph = made_up_case(dice)
            better = copy.deepcopy(graph)
            chosen = dice.choice(better["arguments"])
            chosen["baseScore"] = min(1, chosen["baseScore"] + dice.uniform(0, 0.8))
            sign = 1 if chosen["side"] == "government" else -1
            before, after = (np.dot(fit_weights.features(g), weights) for g in (graph, better))
            self.assertGreaterEqual(sign * (after - before), -1e-9)
            before, after = (legal_verdict(factor_points(g["arguments"]))[0] == "no_violation" for g in (graph, better))
            self.assertGreaterEqual(sign * (after - before), 0)

    def test_every_factor_is_in_one_group_except_other(self):
        grouped = [f for factors in fit_weights.GROUPS.values() for f in factors]
        self.assertEqual(sorted(grouped), sorted(set(legal_graph.FACTORS) - {"other"}))
        self.assertEqual(len(NECESSITY), 15)

    def test_the_pilot_labels_cover_the_saved_graphs(self):
        labels = json.loads((legal_graph.ROOT / "data/legal-test/pilot-labels.json").read_text(encoding="utf-8"))
        for graph in legal_graph.load(legal_graph.ROOT / "data/local/ollama-gemma4-31b/graphs", labels).values():
            self.assertIn("legal", legal_graph.decide(graph))


class Fitting(unittest.TestCase):
    def test_folds_keep_the_mix_and_the_related_cases_together(self):
        for seed in range(10):
            parts = fit_weights.folds(sorted(TEST), TEST, 5, seed)
            self.assertEqual(sorted(sum(parts, [])), sorted(TEST))
            self.assertEqual([sum(TEST[i] == "no_violation" for i in p) for p in parts], [3] * 5)
            self.assertEqual([len(p) for p in parts], [20] * 5)
            self.assertEqual(sum(bool(fit_weights.RELATED & set(p)) for p in parts), 1)

    def test_extra_cases_are_trained_on_and_never_scored(self):
        data = fit_weights.Data(made_up_run(0, 0.2), TEST, EXTRA)
        with unittest.mock.patch.object(fit_weights, "fit", wraps=fit_weights.fit) as fit:
            verdicts, _ = fit_weights.cross_validate(data, 0)
        self.assertEqual(verdicts.keys(), TEST.keys())
        self.assertIn(120, {len(call.args[1]) for call in fit.call_args_list})
        with self.assertRaises(ValueError):
            fit_weights.Data({}, TEST, {next(iter(TEST)): "violation"})

    def test_a_verdict_does_not_depend_on_that_case_s_own_outcome(self):
        """Flipping the real outcomes of one whole fold must not change the verdicts on that fold."""
        data = fit_weights.Data(made_up_run(3, 0.1), TEST, EXTRA)
        parts = fit_weights.folds(data.test, data.outcomes, 5, 0)
        before, _ = fit_weights.cross_validate(data, 0)
        real = data.outcomes
        data.outcomes = {i: ({"violation": "no_violation", "no_violation": "violation"}[o] if i in parts[2] else o)
                         for i, o in real.items()}
        with unittest.mock.patch.object(fit_weights, "folds", side_effect=lambda ids, outcomes, count, seed:
                                        parts if count == 5 else REAL_FOLDS(ids, real, count, seed)):
            after, _ = fit_weights.cross_validate(data, 0)
        self.assertEqual([before[i] for i in parts[2]], [after[i] for i in parts[2]])

    def test_finds_a_real_pattern_and_no_pattern_in_noise(self):
        clear = fit_weights.Data(made_up_run(5, 0.35), TEST, EXTRA)
        self.assertGreater(accuracy_score.score(fit_weights.cross_validate(clear, 0)[0], TEST, 40)["score"], 80)
        noise = [accuracy_score.score(fit_weights.cross_validate(
            fit_weights.Data(made_up_run(seed, 0), TEST, EXTRA), 0)[0], TEST, 40)["score"] for seed in range(12)]
        self.assertLess(abs(np.mean(noise) - 50), 7)

    def test_puts_the_weight_where_the_pattern_is(self):
        data = fit_weights.Data(made_up_run(7, 0.6, fit_weights.GROUPS["truth and care"]), TEST, EXTRA)
        weights, _ = data.fit(data.test, 0.03)
        self.assertEqual(int(np.argmax(weights)), list(fit_weights.GROUPS).index("truth and care"))
        self.assertTrue((weights >= 0).all())


REAL_FOLDS = fit_weights.folds

if __name__ == "__main__":
    unittest.main()
