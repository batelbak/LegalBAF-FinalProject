import unittest

from direct_verdict import content, paired


class Direct(unittest.TestCase):
    def test_paired_difference(self):
        truth = {"a": "no_violation", "b": "violation"}
        self.assertEqual(paired(truth, {"a": "violation", "b": "violation"}, truth, 100), (50, 50, 50))
        self.assertEqual(paired(truth, truth, truth, 100), (0, 0, 0))

    def test_the_model_sees_both_sides_but_not_the_outcome(self):
        text = content("001-96484")
        self.assertIn("A1 (applicant): ", text)
        self.assertIn("G1 (government): ", text)
        self.assertNotIn("Makarenko", text)
        self.assertNotIn("no_violation", text)


if __name__ == "__main__":
    unittest.main()
