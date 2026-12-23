"""Tests for the learned boosts: python -m unittest discover -s tools"""
import copy
import random
import unittest

import numpy as np

import accuracy_score
import fit_boosts
import legal_graph
from fit_weights import GROUPS
from test_legal_graph import EXTRA, TEST, made_up_case, made_up_run


def boosted(graph, boosts):
    group = {f: g for g, factors in enumerate(GROUPS.values()) for f in factors}
    graph = copy.deepcopy(graph)
    for a in graph["arguments"]:
        if a["factor"] in group:
            a["baseScore"] = 1 - (1 - a["baseScore"]) ** boosts[group[a["factor"]]]
    return graph


class Boosts(unittest.TestCase):
    def test_the_array_version_gives_the_same_strengths_as_the_plain_one(self):
        dice = random.Random(2)
        graphs = {str(n): made_up_case(dice) for n in range(40)}
        tried = np.array([[1.0] * len(GROUPS), [dice.uniform(0, 3) for _ in GROUPS]])
        lead = fit_boosts.Cases(graphs, list(graphs)).lead(tried)
        for row, boosts in enumerate(tried):
            for column, graph in enumerate(graphs.values()):
                s = legal_graph.strengths(boosted(graph, boosts)["arguments"], legal_graph.df_quad)
                logit = [np.log(s[d] / (1 - s[d])) for d in ("V", "NV")]
                self.assertAlmostEqual(lead[row, column], logit[1] - logit[0], places=5)

    def test_a_boost_of_two_counts_an_argument_twice(self):
        twice = legal_graph.df_quad(0.5, [0.3, 0.3], [])
        self.assertAlmostEqual(legal_graph.df_quad(0.5, [1 - (1 - 0.3) ** 2], []), twice)

    def test_the_strongest_penalty_is_the_current_formula(self):
        data = fit_boosts.Data(made_up_run(4, 0.1), TEST, EXTRA)
        np.testing.assert_allclose(data.fit(data.test, fit_boosts.PENALTIES[-1]), 1, atol=1e-6)

    def test_finds_the_group_that_matters(self):
        data = fit_boosts.Data(made_up_run(7, 0.5, GROUPS["truth and care"]), TEST, EXTRA)
        boosts = data.fit(data.test, 0.01)
        self.assertEqual(int(np.argmax(boosts)), list(GROUPS).index("truth and care"))
        self.assertTrue((boosts >= 0).all())

    def test_repairs_scores_that_are_wrong_in_one_group(self):
        """The judge favours the wrong side on one group and the right side on two others."""
        good, bad = GROUPS["truth and care"] + GROUPS["sanction"], GROUPS["topic and people"]
        dice, run = random.Random(200), {}
        for i, outcome in {**TEST, **EXTRA}.items():
            run[i] = made_up_case(dice)
            for a in run[i]["arguments"]:
                right = (a["side"] == "government") == (outcome == "no_violation")
                shift = 0.3 * ((a["factor"] in good) - (a["factor"] in bad))
                a["baseScore"] = min(1, max(0, a["baseScore"] + (shift if right else -shift)))
        verdicts, _ = fit_boosts.cross_validate(fit_boosts.Data(run, TEST, EXTRA), 0)
        now = {i: legal_graph.decide(run[i])["df-quad"] for i in TEST}
        self.assertGreater(fit_boosts.difference(verdicts, now, TEST)[1], 0)

    def test_a_better_argument_never_hurts_its_side(self):
        dice = random.Random(5)
        boosts = np.array([dice.uniform(0, 3) for _ in GROUPS])
        for _ in range(200):
            graph = made_up_case(dice)
            better = copy.deepcopy(graph)
            chosen = dice.choice(better["arguments"])
            chosen["baseScore"] = min(1, chosen["baseScore"] + 0.2)
            before, after = fit_boosts.Cases({"a": graph, "b": better}, ["a", "b"]).lead(boosts[None])[0]
            self.assertGreaterEqual((after - before) * (1 if chosen["side"] == "government" else -1), -1e-6)


if __name__ == "__main__":
    unittest.main()
