import json
import pathlib
import tempfile
import unittest

import accuracy_score
import check_points
import model_score


class CheckPointsTest(unittest.TestCase):
    SAVED = {"sentences": ["One.", "Two.", "Three."], "points": [{"sentences": [1, 3]}, {"sentences": [2]}]}

    def test_accepts_every_sentence_once_in_the_cases_own_words(self):
        self.assertEqual(check_points.check(self.SAVED, ["One. Two.", "Three."]), [])

    def test_reports_changed_text_and_a_lost_or_repeated_sentence(self):
        self.assertEqual(len(check_points.check(self.SAVED, ["One. Two.", "Four."])), 1)
        for points in ([[1, 3]], [[1, 2], [2, 3]], [[1, 2, 3, 4]]):
            saved = {**self.SAVED, "points": [{"sentences": p} for p in points]}
            self.assertEqual(len(check_points.check(saved, ["One. Two. Three."])), 1, points)

    def test_the_model_score_refuses_a_judge_who_rated_joined_submissions(self):
        with tempfile.TemporaryDirectory() as run:
            (pathlib.Path(run) / "points").mkdir()
            (pathlib.Path(run) / "points/001-1.json").write_text("{}")
            with self.assertRaises(ValueError):
                model_score.strengths(run, "001-1")

    def test_close_calls_are_counted_only_among_the_test_cases(self):
        with tempfile.TemporaryDirectory() as run:
            for name, v, nv in (("a", 0.95, 0.951), ("b", 0.9, 0.7), ("c", 0.9, 0.9)):
                (pathlib.Path(run) / f"{name}.json").write_text(json.dumps({"violationStrength": v, "noViolationStrength": nv}))
            self.assertEqual(accuracy_score.close_calls(run, {"a": "violation", "b": "violation"}), ["a"])


if __name__ == "__main__":
    unittest.main()
