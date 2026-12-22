"""Build the HUDOC sample: 100 Article 10 judgments, with outcomes in their real proportion.

    python tools/build_hudoc_sample.py [--total 100] [--cache DIR]

Needs only Python and access to hudoc.echr.coe.int; no language model. Writes
  data/raw/<id>.txt, data/cases/<id>.json   the judgment and the case, as CaseLoader expects them
  data/hudoc-sample/cases.csv               one row per case, with the Court's real outcome
  data/hudoc-sample/ids.txt                 the ids alone, in the order to run them (no outcomes)
  data/hudoc-sample/population.json         the counts behind the proportion, and what was skipped
Cases already in data/cases are left out of the draw and are never overwritten.
"""
import argparse
import collections
import csv
import datetime
import hashlib
import json
import pathlib
import time
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

import hudoc_extract
import hudoc_fetch

ROOT = pathlib.Path(__file__).resolve().parent.parent
SEED = 20261222
QUERY = ('contentsitename:ECHR AND (NOT (doctype=PR OR doctype=HFCOMOLD OR doctype=HECOMOLD)) '
         'AND ((languageisocode="ENG")) AND ((documentcollectionid="CHAMBER") OR '
         '(documentcollectionid="GRANDCHAMBER") OR (documentcollectionid="COMMITTEE")) AND (({field}="10"))')
FIELDS = "itemid,docname,appno,conclusion,importance,kpdate,doctypebranch,respondent"


def search(field):
    """Every judgment HUDOC marks as a (non-)violation of Article 10, by id."""
    found = {}
    start, total = 0, 1
    while start < total:
        query = urllib.parse.urlencode({"query": QUERY.format(field=field), "select": FIELDS,
                                        "sort": "itemid Ascending", "start": start, "length": 500})
        request = urllib.request.Request("https://hudoc.echr.coe.int/app/query/results?" + query,
                                         headers={"User-Agent": "Mozilla/5.0 (compatible; research script)"})
        with urllib.request.urlopen(request, timeout=60) as response:
            page = json.load(response)
        rows = [r["columns"] for r in page["results"]]
        if not rows:
            break
        found.update((r["itemid"], r) for r in rows)
        start, total = start + len(rows), page["resultcount"]
        time.sleep(0.5)
    if len(found) != total:
        raise SystemExit(f"HUDOC listed {total} judgments but returned {len(found)}")
    return found


def superseded(rows):
    """Chamber judgments that a later Grand Chamber judgment in the same application replaced."""
    grand = [(set(r["appno"].split(";")), r["kpdate"]) for r in rows.values() if r["doctypebranch"] == "GRANDCHAMBER"]
    return {i for i, r in rows.items() if r["doctypebranch"] != "GRANDCHAMBER"
            and any(set(r["appno"].split(";")) & numbers and r["kpdate"] < date for numbers, date in grand)}


def text_of(case_id, cache):
    path = cache / f"{case_id}.txt"
    if not path.exists():
        try:
            text = hudoc_fetch.fetch(case_id)
        except hudoc_fetch.NoEnglishText:
            text = ""
        path.write_text(text, encoding="utf-8")
    return path.read_text(encoding="utf-8")


def draw(ids, wanted, outcome, rows, cache, skipped):
    """The first `wanted` usable cases of a random order."""
    # Ordering by a hash keeps the draw stable when HUDOC adds judgments.
    order = sorted(ids, key=lambda i: hashlib.sha256(f"{SEED}:{i}".encode()).digest())
    chosen, position = [], 0
    while len(chosen) < wanted and position < len(order):
        batch = order[position:position + 60]
        with ThreadPoolExecutor(6) as pool:
            texts = list(pool.map(lambda i: text_of(i, cache), batch))
        for case_id, text in zip(batch, texts):
            position += 1
            if not text:
                skipped[outcome]["no English text"] += 1
                continue
            try:
                case = hudoc_extract.extract(case_id, hudoc_extract.title_of(text, rows[case_id]["docname"]), text)
            except hudoc_extract.Rejected as reason:
                skipped[outcome][str(reason)] += 1
                continue
            if case["outcome"] != outcome:
                skipped[outcome]["operative part and HUDOC metadata disagree"] += 1
                continue
            chosen.append((case, text))
            if len(chosen) == wanted:
                break
    if len(chosen) < wanted:
        raise SystemExit(f"only {len(chosen)} usable {outcome} cases, wanted {wanted}")
    return chosen, position


def save(cases, rows, out):
    """Write the judgments and cases, and list them in `out`: ids.txt in the given order, cases.csv by id."""
    for case, text in cases:
        (ROOT / "data/raw" / f"{case['id']}.txt").write_text(text, encoding="utf-8", newline="\n")
        (ROOT / "data/cases" / f"{case['id']}.json").write_text(
            json.dumps(case, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    (out / "ids.txt").write_text("".join(c["id"] + "\n" for c, _ in cases), encoding="utf-8", newline="\n")
    with open(out / "cases.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["id", "title", "date", "respondent", "formation", "importance", "outcome", "applicant_arguments",
                    "government_arguments", "facts_characters", "url"])
        for c, _ in sorted(cases, key=lambda x: x[0]["id"]):
            r = rows[c["id"]]
            w.writerow([c["id"], c["title"], r["kpdate"][:10], r["respondent"], r["doctypebranch"].lower(),
                        r["importance"], c["outcome"], len(c["applicantSubmissions"]), len(c["governmentSubmissions"]),
                        len(c["facts"]), f"https://hudoc.echr.coe.int/eng?i={c['id']}"])


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--total", type=int, default=100)
    args.add_argument("--cache", type=pathlib.Path, default=ROOT / "target" / "hudoc-cache")
    args = args.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    cases_dir, raw_dir, out = ROOT / "data/cases", ROOT / "data/raw", ROOT / "data/hudoc-sample"
    out.mkdir(parents=True, exist_ok=True)

    violation, non_violation = search("violation"), search("nonviolation")
    both = violation.keys() & non_violation.keys()
    rows = {**violation, **non_violation}
    replaced = superseded(rows)
    left_out = both | replaced
    counts = {"violation": len(violation.keys() - left_out), "no_violation": len(non_violation.keys() - left_out)}
    share = counts["violation"] / sum(counts.values())

    ids_file = out / "ids.txt"
    training = ROOT / "data/hudoc-train/ids.txt"
    previous = set(ids_file.read_text(encoding="utf-8").split()) if ids_file.exists() else set()
    extra = set(training.read_text(encoding="utf-8").split()) if training.exists() else set()
    taken = {p.stem for p in cases_dir.glob("*.json")} - previous - extra
    wanted = {"violation": round(args.total * share)}
    wanted["no_violation"] = args.total - wanted["violation"]
    skipped = {k: collections.Counter() for k in wanted}
    pools = {"violation": violation.keys() - left_out - taken, "no_violation": non_violation.keys() - left_out - taken}
    chosen, looked_at = {}, {}
    for outcome in wanted:
        chosen[outcome], looked_at[outcome] = draw(pools[outcome], wanted[outcome], outcome, rows, args.cache, skipped)

    for case_id in previous:
        (cases_dir / f"{case_id}.json").unlink(missing_ok=True)
        (raw_dir / f"{case_id}.txt").unlink(missing_ok=True)
    # Spread the rarer outcome evenly, so the first 25 or 50 ids keep the same proportion.
    ranked = [((i + 0.5) / len(group), case, text) for group in chosen.values() for i, (case, text) in enumerate(group)]
    ranked.sort(key=lambda x: x[0])
    save([(case, text) for _, case, text in ranked], rows, out)
    report = {"date": datetime.date.today().isoformat(), "seed": SEED,
              "judgments_with_a_single_article_10_ruling": counts, "judgments_with_both_rulings": len(both),
              "chamber_judgments_replaced_by_the_grand_chamber": len(replaced - both),
              "violation_share": round(share, 4), "sample": {k: len(v) for k, v in chosen.items()},
              "judgments_looked_at": looked_at,
              "skipped": {k: dict(v.most_common()) for k, v in skipped.items()}}
    (out / "population.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
