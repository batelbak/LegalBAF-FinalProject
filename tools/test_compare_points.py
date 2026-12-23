import unittest

import compare_points as cp


def side(*points):
    return {"sentences": ["a.", "b.", "c."], "points": [{"point": "p", "sentences": list(p)} for p in points]}


def graph(v, nv):
    return {"predictedOutcome": "violation" if v > nv else "no_violation", "violationStrength": v, "noViolationStrength": nv}


class ComparePointsTest(unittest.TestCase):
    def test_order_and_names_of_points_do_not_matter(self):
        self.assertEqual(cp.compare_side(side([1, 2], [3]), side([3], [2, 1])), (True, 1, 1))

    def test_a_split_and_a_merge_are_counted_as_pairs(self):
        self.assertEqual(cp.compare_side(side([1, 2, 3]), side([1, 2], [3])), (False, 1, 3))

    def test_other_sentences_are_refused(self):
        with self.assertRaises(ValueError):
            cp.compare_side(side([1, 2, 3]), {"sentences": ["x."], "points": []})

    def test_a_case_is_the_same_only_when_both_sides_are(self):
        a = {"1": {"applicant": side([1, 2, 3]), "government": side([1], [2], [3])}}
        b = {"1": {"applicant": side([1, 2, 3]), "government": side([1, 2], [3])}, "2": {}}
        result = cp.compare_points(a, b)
        self.assertEqual((result["cases"], result["same_cases"], result["same"]), (1, 0, 1))
        self.assertEqual(result["changed"], [("1", "government", 3, 2)])

    def test_flips_and_close_calls(self):
        a = {"1": graph(.9, .5), "2": graph(.9, .895), "3": graph(.4, .8)}
        b = {"1": graph(.5, .9), "2": graph(.895, .9), "3": graph(.4, .7)}
        result = cp.compare_verdicts(a, b)
        self.assertEqual((result["cases"], result["flipped"], result["close"]), (3, 2, 1))
        self.assertAlmostEqual(result["median_move"], .1)


if __name__ == "__main__":
    unittest.main()
