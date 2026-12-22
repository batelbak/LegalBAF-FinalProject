"""Draw the cases for the model score: judgments that are in none of the other sets.

    python tools/build_model_score_cases.py [--cache DIR]

Run it after build_hudoc_sample.py and build_hudoc_train.py. The extraction rules are the same. Three
more keep the reading short and the analysis fair: moderate length, few submissions, and only judgments
that HUDOC gives a low importance level, because a famous case may be remembered instead of analysed.

People analyse these cases without knowing how they ended, so the outcome is written nowhere: the case
files have "outcome": null, the judgments are not saved to data/raw, and nothing about it is printed.
Writes data/cases/<id>.json and data/model-score/cases.json.
"""
import argparse
import hashlib
import json
import pathlib
from concurrent.futures import ThreadPoolExecutor

import hudoc_extract
from build_hudoc_sample import ROOT, SEED, search, superseded, text_of
from build_hudoc_train import fingerprint, same_dispute

OUT = ROOT / "data/model-score"
PER_OUTCOME = 8
CHECK = 6        # cases kept back from prompt tuning
FIRST = 5        # the cases a new annotator starts with
FACTS = (3000, 12500)
SUBMISSIONS = (5, 16)
LOW_IMPORTANCE = {"3", "4"}


def order_of(ids, salt):
    return sorted(ids, key=lambda i: hashlib.sha256(f"{SEED}:model-score:{salt}:{i}".encode()).digest())


def arrange(chosen):
    """An order in which the first cases, and the cases kept back, both hold a mix. Which is which is not recorded."""
    outcome = {c["id"]: c["outcome"] for c in chosen}
    for salt in range(10000):
        ids = order_of(outcome, salt)
        check = set(ids[FIRST - 2:FIRST] + ids[-(CHECK - 2):])
        first = sum(outcome[i] == "violation" for i in ids[:FIRST])
        if first in (2, 3) and sum(outcome[i] == "violation" for i in check) == CHECK // 2:
            return ids, check
    raise SystemExit("no order found")


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--cache", type=pathlib.Path, default=ROOT / "target" / "hudoc-cache")
    args = args.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    listing = OUT / "cases.json"
    previous = {c["id"] for c in json.loads(listing.read_text(encoding="utf-8"))} if listing.exists() else set()

    known, taken = [], set()
    for path in sorted((ROOT / "data/cases").glob("*.json")):
        if path.stem in previous:
            continue
        case = json.loads(path.read_text(encoding="utf-8"))
        judgment = (ROOT / "data/raw" / f"{path.stem}.txt").read_text(encoding="utf-8")
        known.append(fingerprint(case["title"], judgment, judgment))
        taken.add(path.stem)

    found = {"violation": search("violation"), "no_violation": search("nonviolation")}
    rows = {**found["violation"], **found["no_violation"]}
    left_out = (found["violation"].keys() & found["no_violation"].keys()) | superseded(rows) | taken
    chosen = []
    for outcome, listed in found.items():
        pool = order_of([i for i in listed if i not in left_out and rows[i]["importance"] in LOW_IMPORTANCE], 0)
        got = 0
        for start in range(0, len(pool), 60):
            batch = pool[start:start + 60]
            with ThreadPoolExecutor(6) as executor:
                texts = list(executor.map(lambda i: text_of(i, args.cache), batch))
            for case_id, text in zip(batch, texts):
                if got == PER_OUTCOME or not text:
                    continue
                try:
                    case = hudoc_extract.extract(case_id, hudoc_extract.title_of(text, rows[case_id]["docname"]), text)
                except hudoc_extract.Rejected:
                    continue
                count = len(case["applicantSubmissions"]) + len(case["governmentSubmissions"])
                if case["outcome"] != outcome or not FACTS[0] <= len(case["facts"]) <= FACTS[1] \
                        or not SUBMISSIONS[0] <= count <= SUBMISSIONS[1]:
                    continue
                mark = fingerprint(case["title"], case["facts"], text)
                if any(same_dispute(mark, other) for other in known):
                    continue
                known.append(mark)
                chosen.append(case)
                got += 1
            if got == PER_OUTCOME:
                break
    if len(chosen) != 2 * PER_OUTCOME:
        raise SystemExit("not enough usable cases")

    ids, check = arrange(chosen)
    by_id = {c["id"]: c for c in chosen}
    for case_id in previous - set(ids):
        (ROOT / "data/cases" / f"{case_id}.json").unlink(missing_ok=True)
    for case_id in ids:
        case = {**by_id[case_id], "outcome": None}
        (ROOT / "data/cases" / f"{case_id}.json").write_text(
            json.dumps(case, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    listing.write_text(json.dumps([{"number": n, "id": i, "use": "check" if i in check else "tune"}
                                   for n, i in enumerate(ids, 1)], indent=1) + "\n", encoding="utf-8", newline="\n")
    print(len(ids), "cases written, outcomes left out")


if __name__ == "__main__":
    main()
