"""Tests for the two scores: python -m unittest discover -s tools"""
import copy
import json
import pathlib
import tempfile
import unittest
from unittest import mock

import accuracy_score
import model_score

LAW = {"issues": ["public_interest"], "grounded": True, "sound": True, "repeats": False}


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data), encoding="utf-8")


class Run:
    """A made-up run of ten cases for each score. Both kinds of result can be set freely."""

    def __init__(self, folder, good_cases, right_per_outcome):
        self.results = folder / "results"
        write(folder / "cases.json", [{"number": n, "id": f"m{n}", "use": "tune"} for n in range(1, 11)])
        points = {"public_interest": [3, ""]}
        self.analyses = [{"annotator": "tamir", "cases": {str(n): {
            "points": {"applicant": points, "government": points}, "weights": {"A1": 3, "G1": 1}} for n in range(1, 11)}}]
        for n in range(1, 11):
            write(self.results / "simulations" / f"m{n}.json", {"predicted": "violation", "transcript": [
                {"argumentId": i, "side": side, "text": f"{n}{i}", "reuse": False}
                for i, side in (("P1", "applicant"), ("D1", "government"))]})
            order = (0.9, 0.1) if n <= good_cases else (0.5, 0.5)
            write(self.results / "assessments" / f"m{n}.json",
                  [{"argument": {"id": i}, "strength": s} for i, s in zip(("A1", "G1"), order)])
            write(folder / "cases" / f"m{n}.json", {"facts": "f", "outcome": None, "applicantSubmissions": ["a"],
                                                    "governmentSubmissions": ["g"]})
        with mock.patch.object(model_score, "HOME", folder):
            self.grading = model_score.packet(self.results, folder / "cases")
        for number, case in self.grading["cases"].items():
            for marks in case["arguments"].values():
                marks.update(LAW, sound=int(number) <= good_cases)
            for real in case["real"].values():
                real["how_well"] = 3 if int(number) <= good_cases else 0
        self.home = folder
        self.truth = {f"{o}{n}": o for o in accuracy_score.OUTCOMES for n in range(10)}
        other = {"violation": "no_violation", "no_violation": "violation"}
        self.verdicts = {i: o if int(i[-1]) < right_per_outcome else other[o] for i, o in self.truth.items()}

    def model(self):
        with mock.patch.object(model_score, "HOME", self.home):
            return model_score.score(self.results, self.grading, self.analyses)

    def accuracy(self):
        return accuracy_score.score(self.verdicts, self.truth, resamples=40)


class TwoScores(unittest.TestCase):
    def run_of(self, model, accuracy):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        return Run(pathlib.Path(folder.name), model // 10, accuracy // 10)

    def test_every_combination_is_possible(self):
        for model in range(0, 101, 10):
            for accuracy in range(0, 101, 10):
                run = self.run_of(model, accuracy)
                self.assertAlmostEqual(run.model()["score"], model)
                self.assertAlmostEqual(run.accuracy()["score"], accuracy)

    def test_verdicts_do_not_touch_the_model_score(self):
        run = self.run_of(70, 50)
        before = run.model()
        for path in (run.results / "simulations").glob("*.json"):
            saved = json.loads(path.read_text(encoding="utf-8"))
            write(path, {**saved, "predicted": "no_violation", "actual": "violation", "violationStrength": 0.0})
        self.assertEqual(run.model(), before)

    def test_arguments_and_weights_do_not_touch_the_accuracy_score(self):
        with tempfile.TemporaryDirectory() as folder:
            graphs = pathlib.Path(folder)
            truth = {"a": "violation", "b": "no_violation"}
            for case_id in truth:
                write(graphs / f"{case_id}.json", {"predictedOutcome": "violation", "arguments": [{"strength": 0.9}]})
            before = accuracy_score.score(accuracy_score.load_verdicts(graphs), truth, 40)
            for case_id in truth:
                write(graphs / f"{case_id}.json", {"predictedOutcome": "violation", "arguments": []})
            self.assertEqual(accuracy_score.score(accuracy_score.load_verdicts(graphs), truth, 40), before)

    def test_the_two_sets_share_no_case(self):
        ours = {c["id"] for c in model_score.cases()}
        self.assertEqual(len(ours), 16)
        for listing in ("hudoc-sample", "hudoc-train"):
            ids = (model_score.ROOT / "data" / listing / "ids.txt").read_text(encoding="utf-8").split()
            self.assertFalse(ours & set(ids))
        for case_id in ours:
            self.assertIsNone(model_score.read(model_score.ROOT / "data/cases" / f"{case_id}.json")["outcome"])


class Accuracy(unittest.TestCase):
    def test_always_violation_on_the_real_sample(self):
        truth = accuracy_score.load_truth()
        s = accuracy_score.score({i: "violation" for i in truth}, truth, 40)
        self.assertEqual((s["score"], s["plain_accuracy"], s["always_violation"]), (50, 85, 85))
        self.assertEqual((s["violations_found"], s["non_violations_found"]), (100, 0))

    def test_ties_and_missing_verdicts_are_wrong(self):
        truth = {"a": "violation", "b": "no_violation", "c": "no_violation"}
        s = accuracy_score.score({"a": "undecided", "b": "no_violation", "z": "violation"}, truth, 40)
        self.assertEqual((s["score"], s["missing"]), (25, ["c"]))


class Model(unittest.TestCase):
    def test_a_missed_point_costs_more_than_a_weak_argument(self):
        points = {"public_interest": 3, "sanction": 3}
        both = {**LAW, "issues": ["public_interest", "sanction"]}
        weak = {**LAW, "issues": [], "sound": False}
        self.assertEqual(model_score.party(points, [both]), 1)
        self.assertGreater(model_score.party(points, [both, weak]), model_score.party(points, [LAW, LAW]))

    def test_carrying_over_the_real_arguments_is_half_of_what_was_found(self):
        points = {"public_interest": 3}
        self.assertEqual(model_score.party(points, [LAW], [(3, 3), (1, 3)]), 1)
        # Half of the recall is 1, the other half 1/3: a recall of 2/3 with full precision.
        self.assertAlmostEqual(model_score.party(points, [LAW], [(2, 1)]), 5 * (2 / 3) / (4 + 2 / 3))
        self.assertEqual(model_score.party(points, [LAW], [(3, 3), (0, 0)]), 1)

    def test_the_first_grader_decides_and_two_can_be_compared(self):
        tamir = {"run": "r", "cases": {"1": {"arguments": {"P1": {"grounded": False}}, "real": {"A1": {"how_well": 1}}}}}
        claude = {"run": "r", "cases": {"1": {"arguments": {"P1": {"grounded": True, "sound": True}},
                                              "real": {"A1": {"how_well": 3}}}}}
        case = model_score.merge([tamir, claude])["cases"]["1"]
        self.assertEqual(case, {"arguments": {"P1": {"grounded": False, "sound": True}}, "real": {"A1": {"how_well": 1}}})
        unsure = {"run": "r", "cases": {"1": {"real": {"A1": {"how_well": "?"}}}}}
        self.assertEqual(model_score.merge([unsure, claude])["cases"]["1"]["real"], {"A1": {"how_well": 3}})
        self.assertEqual(model_score.compare(unsure, claude)["real"], 0)
        self.assertEqual(model_score.compare(tamir, claude),
                         {"arguments": 1, "same_grounded": 0, "real": 1, "steps_apart": 2})

    def test_the_web_form_gets_sheets_and_gives_a_grading(self):
        with tempfile.TemporaryDirectory() as folder:
            run = Run(pathlib.Path(folder), 10, 10)
            sheets = model_score.sheets(run.grading)
            self.assertEqual([s["title"] for s in sheets.values()], [f"Case {n}" for n in range(1, 6)])
            self.assertEqual({a["id"] for a in sheets[run.grading["run"] + "-1"]["real"]}, {"A1", "G1"})
            answer = {"run": run.grading["run"], "number": 1, "arguments": {"P1": False},
                      "real": {"A1": {"how_well": 0, "carried_by": []}}}
            tamir = model_score.from_form([answer, {**answer, "run": "practice"}], answer["run"], "tamir")
            before = run.model()["score"]
            run.grading = model_score.merge([tamir, run.grading])
            self.assertLess(run.model()["score"], before)

    def test_an_invented_fact_earns_nothing(self):
        self.assertEqual(model_score.party({"public_interest": 3}, [{**LAW, "grounded": False}]), 0)

    def test_the_judge_is_scored_on_order_only(self):
        ratings = {"A1": [(1, 3)], "A2": [(1, 2)], "G1": [(1, 0)]}
        self.assertEqual(model_score.judge(ratings, {"A1": 0.3, "A2": 0.2, "G1": 0.1}), 1)
        self.assertEqual(model_score.judge(ratings, {"A1": 0.5, "A2": 0.5, "G1": 0.5}), 0)
        self.assertEqual(model_score.judge(ratings, {"A1": 0.1, "A2": 0.2, "G1": 0.3}), -1)

    def test_pairs_on_which_people_disagree_do_not_count(self):
        ratings = {"A1": [(1, 3), (2, 0)], "G1": [(1, 0), (2, 3)]}
        self.assertIsNone(model_score.judge(ratings, {"A1": 0.9, "G1": 0.1}))

    def test_a_law_student_counts_twice(self):
        case = {"points": {"applicant": {"sanction": [3, ""]}, "government": {}}, "weights": {}}
        empty = {"points": {}, "weights": {}}
        student = {"annotator": "s", "role": "law_student", "cases": {"1": case}}
        claude = {"annotator": "c", "cases": {"1": empty}}
        self.assertEqual(model_score.reference([student, claude], 1)["points"]["applicant"], {"sanction": 2})

    def test_an_ungraded_argument_stops_the_score(self):
        with tempfile.TemporaryDirectory() as folder:
            run = Run(pathlib.Path(folder), 10, 10)
            run.grading = copy.deepcopy(run.grading)
            run.grading["cases"]["1"]["arguments"]["P1"]["sound"] = None
            with self.assertRaises(ValueError):
                run.model()

    def test_a_sealed_analysis_can_be_read_again(self):
        with tempfile.TemporaryDirectory() as folder:
            plain, sealed = pathlib.Path(folder) / "a.json", pathlib.Path(folder) / "a.json.gz.b64"
            write(plain, {"annotator": "x", "cases": {}})
            with mock.patch("sys.argv", ["model_score.py", "seal", str(plain), str(sealed)]):
                model_score.main()
            self.assertNotIn("annotator", sealed.read_text(encoding="ascii"))
            self.assertEqual(model_score.read(sealed), {"annotator": "x", "cases": {}})


if __name__ == "__main__":
    unittest.main()
