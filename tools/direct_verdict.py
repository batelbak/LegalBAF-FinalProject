"""The baseline without a graph: the model reads the facts and both sides' submissions and gives the verdict itself.

    python tools/direct_verdict.py ask data/local/<run>-direct qwen4:35b-a3b     (needs the faculty server)
    python tools/direct_verdict.py report data/local/<run>-direct data/local/<run>/graphs

The prompt was fixed on 23 December 2026, before any answer was compared with an outcome. Do not tune it.
"""
import json
import pathlib
import random
import sys

import accuracy_score
import legal_graph
import memory_check

PROMPT = """You are a judge of the European Court of Human Rights examining an Article 10 (freedom of expression) \
complaint. You receive the facts and the arguments of the applicant (who claims a violation) and of the \
Government (who claims no violation). Decide the case: has there been a violation of Article 10?

Decide only on these facts and arguments, under the Court's Article 10 case-law. Judge both sides by the same standard.
- reason: the main reason for your decision, in at most 60 words.
- outcome: "violation" or "no_violation".
- confidence: from 0.0 to 1.0, how sure you are of the outcome."""
FIELDS = {"reason": {"type": "string"},
          "outcome": {"type": "string", "enum": list(accuracy_score.OUTCOMES)}, "confidence": {"type": "number"}}


def content(case):
    saved = json.loads((accuracy_score.ROOT / f"data/cases/{case}.json").read_text(encoding="utf-8"))
    lines = [f"{letter}{n} ({side}): {text}" for letter, side in (("A", "applicant"), ("G", "government"))
             for n, text in enumerate(saved[side + "Submissions"], 1)]
    return f"<facts>\n{saved['facts']}\n</facts>\n\n<arguments>\n" + "\n".join(lines) + "\n</arguments>"


def paired(first, second, truth, resamples=5000):
    """Balanced accuracy of `first` minus `second` on the same cases, with a 95% range from redrawing the cases."""
    parts = [[(first.get(i) == o) - (second.get(i) == o) for i, real in sorted(truth.items()) if real == o]
             for o in accuracy_score.OUTCOMES]
    dice = random.Random(0)
    spread = sorted(50 * sum(sum(dice.choices(p, k=len(p))) / len(p) for p in parts) for _ in range(resamples))
    return 50 * sum(sum(p) / len(p) for p in parts), spread[int(.025 * resamples)], spread[int(.975 * resamples) - 1]


def report(folder, graphs):
    direct = {p.stem: json.loads(p.read_text(encoding="utf-8"))["outcome"] for p in sorted(folder.glob("0*.json"))}
    run = {i: legal_graph.decide(g)["df-quad"] for i, g in legal_graph.load(graphs).items()}
    rows = memory_check.cases()
    for label, group in (("THE 100 TEST CASES", [r for r in rows if r["test"]]), ("ALL 140 CASES", rows)):
        truth = {r["id"]: r["outcome"] for r in group}
        for who, verdicts in (("direct verdict", direct), ("the graph, current formula", run)):
            print(f"\n{label}, {who}\n{accuracy_score.report(accuracy_score.score(verdicts, truth))}")
        print("direct minus graph, balanced: %+.1f (%+.1f to %+.1f)" % paired(direct, run, truth))
        only = [sum(a.get(i) == o and b.get(i) != o for i, o in truth.items()) for a, b in ((direct, run), (run, direct))]
        print(f"only direct right: {only[0]}, only the graph right: {only[1]}")


if __name__ == "__main__":
    if sys.argv[1:2] == ["ask"] and len(sys.argv) == 4:
        memory_check.ask(pathlib.Path(sys.argv[2]), sys.argv[3], PROMPT, FIELDS, content)
    elif sys.argv[1:2] == ["report"] and len(sys.argv) == 4:
        report(pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3]))
    else:
        sys.exit(__doc__)
