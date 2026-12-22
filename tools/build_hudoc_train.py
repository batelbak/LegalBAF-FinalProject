"""Add extra "no violation" judgments for training only, next to the 100 test cases.

    python tools/build_hudoc_train.py [--count 40] [--cache DIR]

Run it after build_hudoc_sample.py. The selection rules are the same, plus one: a judgment is left out
when it comes from the same dispute as a case already in data/cases, or as another extra case. Two
judgments count as one dispute when they share an application number, an applicant (against the same
State) or more than 2% of the wording of their facts. This is deliberately strict.
Writes the cases to data/raw and data/cases, and lists them in data/hudoc-train (ids.txt, cases.csv).
"""
import argparse
import collections
import hashlib
import json
import pathlib
import re
from concurrent.futures import ThreadPoolExecutor

import hudoc_extract
from build_hudoc_sample import ROOT, SEED, save, search, superseded, text_of

OUT = ROOT / "data/hudoc-train"
SHARED_WORDING = 0.02


def wording(text):
    words = re.findall(r"\w+", text.lower())
    return {tuple(words[i:i + 8]) for i in range(len(words) - 7)}


def fingerprint(title, facts, judgment):
    applicant, _, state = re.sub(r"\(nos?\. [^)]*\)", "", title, flags=re.I).lower().rpartition(" v. ")
    numbers = re.search(r"Applications? nos?\. ([^)]*)\)", judgment[:3000])
    return {"party": (applicant.strip(), state.strip()), "wording": wording(facts),
            "numbers": set(re.findall(r"\d+/\d\d", numbers.group(1))) if numbers else set()}


def same_dispute(a, b):
    shared = len(a["wording"] & b["wording"]) / max(1, min(len(a["wording"]), len(b["wording"])))
    return a["party"] == b["party"] or bool(a["numbers"] & b["numbers"]) or shared > SHARED_WORDING


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--count", type=int, default=40)
    args.add_argument("--cache", type=pathlib.Path, default=ROOT / "target" / "hudoc-cache")
    args = args.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)

    previous = set((OUT / "ids.txt").read_text(encoding="utf-8").split()) if (OUT / "ids.txt").exists() else set()
    known = []
    kept_ids = {p.stem for p in (ROOT / "data/cases").glob("*.json")} - previous
    for case_id in sorted(kept_ids):
        case = json.loads((ROOT / "data/cases" / f"{case_id}.json").read_text(encoding="utf-8"))
        # The whole judgment, because the facts of the older cases were condensed. The model-score cases have
        # no judgment in data/raw, but their facts are the judgment's own words.
        raw = ROOT / "data/raw" / f"{case_id}.txt"
        judgment = raw.read_text(encoding="utf-8") if raw.exists() else case["facts"]
        known.append(fingerprint(case["title"], judgment, judgment))

    violation, rows = search("violation"), search("nonviolation")
    left_out = violation.keys() | superseded({**violation, **rows}) | kept_ids
    order = sorted(rows.keys() - left_out, key=lambda i: hashlib.sha256(f"{SEED}:{i}".encode()).digest())
    with ThreadPoolExecutor(6) as pool:
        texts = list(pool.map(lambda i: text_of(i, args.cache), order))
    chosen, skipped = [], collections.Counter()
    for case_id, text in zip(order, texts):
        if len(chosen) == args.count:
            break
        if not text:
            skipped["no English text"] += 1
            continue
        try:
            case = hudoc_extract.extract(case_id, hudoc_extract.title_of(text, rows[case_id]["docname"]), text)
        except hudoc_extract.Rejected as reason:
            skipped[str(reason)] += 1
            continue
        if case["outcome"] != "no_violation":
            skipped["operative part and HUDOC metadata disagree"] += 1
            continue
        mark = fingerprint(case["title"], case["facts"], text)
        if any(same_dispute(mark, other) for other in known):
            skipped["same dispute as a case already chosen"] += 1
            print("same dispute:", case_id, case["title"])
            continue
        known.append(mark)
        chosen.append((case, text))

    for case_id in previous - {c["id"] for c, _ in chosen}:
        (ROOT / "data/cases" / f"{case_id}.json").unlink(missing_ok=True)
        (ROOT / "data/raw" / f"{case_id}.txt").unlink(missing_ok=True)
    save(chosen, rows, OUT)
    print(len(chosen), "cases;", "skipped:", json.dumps(dict(skipped.most_common()), indent=2))


if __name__ == "__main__":
    main()
