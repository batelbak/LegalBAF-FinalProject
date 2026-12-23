"""Check that a run's legal points hold every sentence of the submissions exactly once, and print them for reading.

    python tools/check_points.py data/local/<run>            (checks and counts)
    python tools/check_points.py data/local/<run> --read     (also prints every point; no outcomes)

The sentences are compared with data/cases, so a changed, lost or repeated word is an error (exit code 1).
"""
import argparse
import json
import pathlib
import sys
from collections import Counter

ROOT = pathlib.Path(__file__).resolve().parent.parent
SIDES = (("applicant", "applicantSubmissions", "A"), ("government", "governmentSubmissions", "G"))


def check(saved, submissions):
    """The problems of one side, as a list of texts."""
    problems = []
    if "".join("".join(saved["sentences"]).split()) != "".join("".join(submissions).split()):
        problems.append("the sentences are not the case's own text")
    used = Counter(n for p in saved["points"] for n in p["sentences"])
    if used != Counter(range(1, len(saved["sentences"]) + 1)):
        problems.append("a sentence is missing, repeated or unknown")
    return problems


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("run", type=pathlib.Path)
    args.add_argument("--read", action="store_true")
    args.add_argument("--data", type=pathlib.Path, default=ROOT / "data", help="folder that holds cases/ (default data)")
    args = args.parse_args()
    sys.stdout.reconfigure(encoding="utf-8")
    files = sorted((args.run / "points").glob("*.json"))
    wrong = before = after = repaired = 0
    for path in files:
        grouping = json.loads(path.read_text(encoding="utf-8"))
        case = json.loads((args.data / "cases" / path.name).read_text(encoding="utf-8"))
        for side, field, letter in SIDES:
            saved = grouping[side]
            problems = check(saved, case[field])
            wrong += len(problems)
            before += len(case[field])
            after += len(saved["points"])
            repaired += len(saved["repaired"])
            lone = len(saved["points"]) == 1 and len(saved["sentences"]) > 5
            print(f"{path.stem}  {side:<10}  {len(saved['sentences'])} sentences, {len(case[field])} pieces -> "
                  f"{len(saved['points'])} points"
                  + (f", placed by rule: {saved['repaired']}" if saved["repaired"] else "")
                  + (", LOOK: everything in one point" if lone else "")
                  + "".join(f", ERROR: {p}" for p in problems))
            if args.read:
                for i, p in enumerate(saved["points"], 1):
                    print(f"\n  {letter}{i}  [{p['point']}]  sentences {p['sentences']}")
                    for n in p["sentences"]:
                        print(f"      {n}. {saved['sentences'][n - 1]}")
                print()
    print(f"\n{len(files)} cases, {before} pieces -> {after} points, {repaired} sentences placed by rule, {wrong} errors")
    return 1 if wrong or not files else 0


if __name__ == "__main__":
    sys.exit(main())
