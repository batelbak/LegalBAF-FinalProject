import unittest

import compare_shapes as shapes


def argument(i, side, base, *edges):
    return {"id": i, "side": side, "baseScore": base, "edges": [{"to": t, "relation": r} for t, r in edges]}


class CompareShapesTest(unittest.TestCase):
    # A1 and G1 contradict each other, and A2 is a reason for A1
    GRAPH = [argument("A1", "applicant", 0.8, ("V", "support"), ("G1", "attack")),
             argument("G1", "government", 0.5, ("V", "attack"), ("A1", "attack")),
             argument("A2", "applicant", 0.0, ("A1", "support"))]

    def test_mutual_attacks_follow_the_formula(self):
        # p = 0.8(1 - d) and d = 0.5(1 - p), so p = 2/3 and d = 1/6
        self.assertAlmostEqual(shapes.score(self.GRAPH), 0.5)

    def test_two_roots_give_the_same_verdict_with_half_the_distance(self):
        self.assertAlmostEqual(shapes.score(shapes.two_roots(self.GRAPH)), 0.25)

    def test_the_new_run_may_be_saved_with_two_roots_or_one(self):
        one = shapes.rows({"x": self.GRAPH}, {"x": self.GRAPH}, {})
        two = shapes.rows({"x": self.GRAPH}, {"x": shapes.two_roots(self.GRAPH)}, {})
        self.assertEqual(one, two)
        self.assertAlmostEqual(one["2 new links, two roots"]["median score"], one["4 new links, one root"]["median score"])

    def test_shape(self):
        self.assertEqual(shapes.depths(self.GRAPH), {"A1": 1, "G1": 1, "A2": 2})
        r = shapes.row({"x": self.GRAPH, "y": self.GRAPH}, {"x": "violation", "y": "no_violation"})
        self.assertEqual(r["hits"], {"violation": (1, 1), "no_violation": (0, 1)})
        self.assertEqual((r["supports"], r["attacks"], r["deepest"]), (2, 4, 2))
        self.assertEqual(r["answer another argument"], 1)

    def test_one_root_counts_an_argument_once(self):
        both = [argument("A1", "applicant", 0.6, ("V", "support"), ("NV", "attack"))]
        self.assertEqual(shapes.one_root(both)[0]["edges"], [{"to": "V", "relation": "support"}])


if __name__ == "__main__":
    unittest.main()
