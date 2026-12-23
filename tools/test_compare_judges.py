"""Tests for the comparison of judges: python -m unittest discover -s tools"""
import unittest

import numpy as np

from compare_judges import average_gain, by_group, ranking
from test_legal_graph import argument


class Compare(unittest.TestCase):
    def test_ranking(self):
        real = np.array([True, True, False, False])
        self.assertEqual(ranking(np.array([3, 4, 1, 2]), real, 10)[0], 100)
        self.assertEqual(ranking(np.array([1, 2, 3, 4]), real, 10)[0], 0)
        self.assertEqual(ranking(np.ones(4), real, 10)[0], 50)

    def test_average_gain(self):
        truth = {"a": "no_violation", "b": "violation"}
        now = {"a": "violation", "b": "violation"}
        self.assertEqual(average_gain([(truth, None), (now, None)], now, truth, 10), (25, 25, 25))

    def test_a_group_scored_the_wrong_way_is_below_chance(self):
        outcomes = {"a": "no_violation", "b": "violation", "c": "violation"}
        graphs = {i: {"arguments": [argument("G1", "government", "sanction", score)]}
                  for i, score in zip("abc", (0.2, 0.7, 0.8))}
        groups = by_group(graphs, outcomes)
        self.assertEqual(groups["sanction"][:2], (3, 0))
        self.assertEqual(groups["truth and care"][0], 0)


if __name__ == "__main__":
    unittest.main()
