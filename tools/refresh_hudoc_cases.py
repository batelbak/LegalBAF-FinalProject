"""Re-extract the cases already chosen, after a change to hudoc_extract.py. The selection stays the same.

    python tools/refresh_hudoc_cases.py

Reads the saved judgments in data/raw, so it needs no network. Rewrites data/cases/<id>.json and the
argument counts in cases.csv for the ids listed in data/hudoc-sample and data/hudoc-train.
(The build scripts would draw again, and could choose other cases.)
"""
import csv
import json
import pathlib

import hudoc_extract

ROOT = pathlib.Path(__file__).resolve().parent.parent


def main():
    for name in ("hudoc-sample", "hudoc-train"):
        table = ROOT / "data" / name / "cases.csv"
        with open(table, encoding="utf-8", newline="") as f:
            rows = list(csv.DictReader(f))
        for row in rows:
            path = ROOT / "data/cases" / f"{row['id']}.json"
            text = (ROOT / "data/raw" / f"{row['id']}.txt").read_text(encoding="utf-8")
            old = json.loads(path.read_text(encoding="utf-8"))
            new = hudoc_extract.extract(row["id"], row["title"], text)
            if new["outcome"] != row["outcome"]:
                raise SystemExit(f"{row['id']}: the outcome changed")
            if new == old:
                continue
            path.write_text(json.dumps(new, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
            row["applicant_arguments"] = len(new["applicantSubmissions"])
            row["government_arguments"] = len(new["governmentSubmissions"])
            row["facts_characters"] = len(new["facts"])
            print("updated", row["id"], row["title"])
        with open(table, "w", encoding="utf-8", newline="") as f:
            w = csv.DictWriter(f, rows[0].keys(), lineterminator="\n")
            w.writeheader()
            w.writerows(rows)


if __name__ == "__main__":
    main()
