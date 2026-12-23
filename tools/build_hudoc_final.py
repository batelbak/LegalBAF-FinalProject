"""Collect "no violation" judgments for ONE final test, newest first. Nothing may be developed on them.

    python tools/build_hudoc_final.py [--count 45] [--cache DIR]

Run it after the other build scripts. It leaves out every case in data/cases, which includes the 100 test
cases, the 40 training cases and the model-score cases, and every judgment from the same dispute as one.
Each case is marked with the rules that let it in:
  same   the rules of the 100 test cases
  wider  one difference: longer than usual (WIDER below), Article 10 heard together with another Article,
         or a separate dispute of an applicant who already has a case
Writes to data/final-test, never to data/cases, so no ordinary run picks these cases up:
  ids.txt, cases.csv     the cases, newest first, without outcomes
  outcomes.csv           the Court's outcomes, kept apart
  cases/<id>.json        the case as CaseLoader reads it, with "outcome": null
  paragraphs/<id>.json   each side's submissions as whole paragraphs, before they are cut into arguments
"""
import argparse
import collections
import csv
import json
import pathlib
from concurrent.futures import ThreadPoolExecutor

import hudoc_extract
from build_hudoc_sample import ROOT, search, superseded, text_of
from build_hudoc_train import SHARED_WORDING, fingerprint

OUT = ROOT / "data/final-test"
WIDER = {"max_facts": 60000, "max_arguments": 45}
SAME_APPLICANT_WORDING = 0.01


def shared(a, b):
    return len(a["wording"] & b["wording"]) / max(1, min(len(a["wording"]), len(b["wording"])))


def relation(a, b):
    """'dispute' when two cases look like one dispute, 'applicant' for a separate dispute of the same applicant."""
    wording = shared(a, b)
    same_party = a["party"] == b["party"]
    if a["numbers"] & b["numbers"] or wording > (SAME_APPLICANT_WORDING if same_party else SHARED_WORDING):
        return "dispute"
    return "applicant" if same_party else None


def marks(title, facts, judgment, row):
    mark = fingerprint(title, facts, judgment)
    mark["numbers"] |= set(filter(None, row.get("appno", "").split(";")))
    return mark


def read(case_id, row, text):
    """(case, rules) or raises Rejected."""
    title = hudoc_extract.title_of(text, row["docname"])
    try:
        case, rules = hudoc_extract.extract(case_id, title, text), "same"
    except hudoc_extract.Rejected:
        return hudoc_extract.extract(case_id, title, text, **WIDER), "wider"
    if hudoc_extract.shares_heading(hudoc_extract.read_lines(text)):
        rules = "wider"
    return case, rules


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--count", type=int, default=45)
    args.add_argument("--cache", type=pathlib.Path, default=ROOT / "target" / "hudoc-cache")
    args = args.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)

    violation, non_violation = search("violation"), search("nonviolation")
    rows = {**violation, **non_violation}
    known = []
    used = sorted(p.stem for p in (ROOT / "data/cases").glob("*.json"))
    for case_id in used:
        case = json.loads((ROOT / "data/cases" / f"{case_id}.json").read_text(encoding="utf-8"))
        raw = ROOT / "data/raw" / f"{case_id}.txt"
        # The whole judgment where we have it, because the facts of the seven oldest cases were condensed.
        judgment = raw.read_text(encoding="utf-8") if raw.exists() else case["facts"]
        known.append(marks(case["title"], judgment, judgment, rows.get(case_id, {})))

    pool = sorted(non_violation.keys() - violation.keys() - superseded(rows) - set(used),
                  key=lambda i: (rows[i]["kpdate"], i), reverse=True)
    with ThreadPoolExecutor(6) as workers:
        texts = dict(zip(pool, workers.map(lambda i: text_of(i, args.cache), pool)))

    # Two passes, so that a case under the usual rules is never lost to a related one under the wider rules.
    chosen, skipped = {}, collections.Counter()
    for wanted in ("same", "wider"):
        for case_id in pool:
            if len(chosen) == args.count:
                break
            if case_id in chosen:
                continue
            last = wanted == "wider"
            if not texts[case_id]:
                skipped["no English text"] += last
                continue
            try:
                case, rules = read(case_id, rows[case_id], texts[case_id])
            except hudoc_extract.Rejected as reason:
                skipped[str(reason)] += last
                continue
            if case["outcome"] != "no_violation":
                skipped["operative part and HUDOC metadata disagree"] += last
                continue
            mark = marks(case["title"], case["facts"], texts[case_id], rows[case_id])
            relations = {relation(mark, other) for other in known}
            if "dispute" in relations:
                skipped["same dispute as another case"] += last
                continue
            if "applicant" in relations:
                rules = "wider"
            if rules != wanted:
                continue
            known.append(mark)
            chosen[case_id] = (case, rules)

    order = [i for i in pool if i in chosen]
    for folder in ("cases", "paragraphs"):
        (OUT / folder).mkdir(parents=True, exist_ok=True)
        for old in (OUT / folder).glob("*.json"):
            old.unlink()
    with open(OUT / "cases.csv", "w", encoding="utf-8", newline="") as table, \
            open(OUT / "outcomes.csv", "w", encoding="utf-8", newline="") as results:
        w, o = csv.writer(table, lineterminator="\n"), csv.writer(results, lineterminator="\n")
        w.writerow(["id", "title", "date", "respondent", "formation", "importance", "rules", "applicant_paragraphs",
                    "government_paragraphs", "applicant_arguments", "government_arguments", "facts_characters", "url"])
        o.writerow(["id", "outcome"])
        for case_id in order:
            case, rules = chosen[case_id]
            row = rows[case_id]
            applicant, government = hudoc_extract.merits_paragraphs(
                hudoc_extract.art10_section(hudoc_extract.read_lines(texts[case_id])))
            o.writerow([case_id, case["outcome"]])
            w.writerow([case_id, case["title"], row["kpdate"][:10], row["respondent"], row["doctypebranch"].lower(),
                        row["importance"], rules, len(applicant), len(government), len(case["applicantSubmissions"]),
                        len(case["governmentSubmissions"]), len(case["facts"]),
                        f"https://hudoc.echr.coe.int/eng?i={case_id}"])
            write(OUT / "cases" / f"{case_id}.json", {**case, "outcome": None})
            write(OUT / "paragraphs" / f"{case_id}.json",
                  {"id": case_id, "applicant": applicant, "government": government})
    (OUT / "ids.txt").write_text("".join(i + "\n" for i in order), encoding="utf-8", newline="\n")
    print(len(order), "cases:", dict(collections.Counter(rules for _, rules in chosen.values())))
    print("skipped:", json.dumps(dict(skipped.most_common()), indent=2))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
