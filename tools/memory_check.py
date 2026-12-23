"""Does the model remember these cases? Ask it to name each case and its outcome from the facts alone.

    python tools/memory_check.py ask data/local/<run>-memory qwen4:35b-a3b     (needs the faculty server)
    python tools/memory_check.py report data/local/<run>-memory data/local/<run>/graphs

The model never sees arguments or scores. A name counts only when it matches the real title: a distinctive
word of the applicant's name and the right country. Many facts contain the applicant's name, so these cases
are counted apart: naming them proves reading, not memory.
"""
import concurrent.futures
import csv
import json
import os
import pathlib
import random
import re
import ssl
import sys
import time
import unicodedata
import urllib.request

import accuracy_score
import legal_graph

ROOT = accuracy_score.ROOT
SETS = ("data/hudoc-sample/cases.csv", "data/hudoc-train/cases.csv")
PROMPT = """You read the facts of a real case of the European Court of Human Rights about Article 10 \
(freedom of expression). Say from memory which case it is and how the Court decided on Article 10.
- knowsCase: true only if you recognise this specific case. If you do not know it, say false.
- caseName: the name of the case, such as "X v. Country". Empty if you do not know this case.
- year: the year of the judgment. 0 if you do not know this case.
- outcome: "violation" or "no_violation" of Article 10. If you do not know the case, give your best guess.
- confidence: from 0.0 to 1.0, how sure you are of the outcome."""
FIELDS = {"knowsCase": {"type": "boolean"}, "caseName": {"type": "string"}, "year": {"type": "integer"},
          "outcome": {"type": "string", "enum": list(accuracy_score.OUTCOMES)}, "confidence": {"type": "number"}}
# words in many applicants' names that do not point to one case
COMMON = set("others other gmbh limited verlag verlags verlagsgruppe verlagsgesellschaft association company news "
             "newspapers newspaper radio television times standard print zeitungsverlag editorial board "
             "gazeta novaya the and van der von".split())


def plain(text):
    return unicodedata.normalize("NFKD", text.replace("ł", "l").replace("ı", "i")).encode("ascii", "ignore").decode().lower()


def words(title):
    """The distinctive words of the applicant's name."""
    applicant = re.split(r"\s+v\.?\s+", plain(title))[0]
    return {w for w in re.findall(r"[a-z0-9]{3,}", applicant) if w not in COMMON}


def country(title):
    parts = re.split(r"\s+v\.?\s+", plain(title))
    name = re.sub(r"\(.*|\bthe\b|republic of", "", parts[1]).strip() if len(parts) > 1 else ""
    return {"turkiye": "turkey", "republic of moldova": "moldova"}.get(name, name)


def named(answer, title):
    same = plain(answer["caseName"]).strip() == plain(title)  # for names made of common words only
    return (same or bool(words(answer["caseName"]) & words(title))) and country(answer["caseName"]) == country(title)


def name_in_facts(title, facts):
    text = plain(facts)
    return any(re.search(rf"\b{w}", text) for w in words(title))


def cases():
    rows = []
    for path in SETS:
        with open(ROOT / path, encoding="utf-8-sig", newline="") as f:
            rows += [dict(r, test=path == SETS[0]) for r in csv.DictReader(f)]
    return rows


def facts(case):
    return json.loads((ROOT / f"data/cases/{case}.json").read_text(encoding="utf-8"))["facts"]


def ask(folder, model, prompt=PROMPT, fields=FIELDS, content=lambda case: f"<facts>\n{facts(case)}\n</facts>"):
    """One call per case. Cases that are already saved are skipped, so a stopped run can go on."""
    folder.mkdir(parents=True, exist_ok=True)
    context = ssl._create_unverified_context()  # the faculty server has a self-signed certificate

    def one(row):
        path = folder / f"{row['id']}.json"
        if path.exists():
            return
        body = {"model": model, "stream": False, "think": False, "keep_alive": "10m",
                "format": {"type": "object", "properties": fields, "required": list(fields)},
                "options": {"temperature": 0, "num_ctx": 32768, "num_predict": 400},
                "messages": [{"role": "system", "content": prompt},
                             {"role": "user", "content": content(row["id"])}]}
        request = urllib.request.Request("https://132.73.84.84/api/chat", json.dumps(body).encode(),
                                         {"Content-Type": "application/json"})
        for attempt in range(3):
            try:
                with urllib.request.urlopen(request, context=context, timeout=600) as r:
                    answer = json.loads(json.load(r)["message"]["content"])
                path.write_text(json.dumps(answer, ensure_ascii=False, indent=1), encoding="utf-8")
                return
            except (OSError, ValueError, KeyError) as e:
                print(row["id"], "attempt", attempt + 1, type(e).__name__, str(e)[:100], flush=True)
                time.sleep(5)

    with concurrent.futures.ThreadPoolExecutor(int(os.environ.get("LEGALSIM_PARALLEL", "1"))) as pool:
        list(pool.map(one, cases()))
    print(len(list(folder.glob("0*.json"))), "answers")


def line(label, verdicts, truth):
    count = {o: sum(v == o for v in truth.values()) for o in accuracy_score.OUTCOMES}
    text = f"{label:46} {len(truth):3} cases ({count['no_violation']:2} non-violations)"
    if min(count.values()) == 0:
        right = sum(verdicts.get(i) == o for i, o in truth.items())
        return text + f"  one outcome only, {right} of {len(truth)} right"
    s = accuracy_score.score(verdicts, truth)
    return text + (f"  balanced {s['score']:.0f} ({s['low']:.0f} to {s['high']:.0f}), violations "
                   f"{s['violations_found']:.0f}%, non-violations {s['non_violations_found']:.0f}%")


def difference(verdicts, first, second, resamples=5000):
    """Balanced accuracy of the first group minus the second, with a 95% range from redrawing the cases."""
    dice = random.Random(0)

    def hits(truth):
        return {o: [verdicts.get(i) == o for i, r in sorted(truth.items()) if r == o] for o in accuracy_score.OUTCOMES}
    a, b = hits(first), hits(second)
    if not (all(a.values()) and all(b.values())):
        return "  difference: one group has only one outcome"
    spread = sorted(accuracy_score.balanced({o: dice.choices(h, k=len(h)) for o, h in a.items()})
                    - accuracy_score.balanced({o: dice.choices(h, k=len(h)) for o, h in b.items()})
                    for _ in range(resamples))
    return (f"  difference {accuracy_score.balanced(a) - accuracy_score.balanced(b):+.0f} "
            f"({spread[int(.025 * resamples)]:+.0f} to {spread[int(.975 * resamples) - 1]:+.0f})")


def report(folder, graphs):
    rows = [r for r in cases() if (folder / f"{r['id']}.json").exists()]
    answers = {r["id"]: json.loads((folder / f"{r['id']}.json").read_text(encoding="utf-8")) for r in rows}
    run = {i: legal_graph.decide(g)["df-quad"] for i, g in legal_graph.load(graphs).items()}
    guess = {i: a["outcome"] for i, a in answers.items()}
    for r in rows:
        r["named"] = named(answers[r["id"]], r["title"])
        r["visible"] = name_in_facts(r["title"], facts(r["id"]))
        r["year"] = int(r["date"][:4])
    for label, group in (("THE 100 TEST CASES", [r for r in rows if r["test"]]), ("ALL 140 CASES", rows)):
        def truth(keep):
            return {r["id"]: r["outcome"] for r in group if keep(r)}
        print(f"\n{label}\nsays it knows the case: {sum(answers[r['id']]['knowsCase'] for r in group)}, "
              f"gives a name: {sum(bool(answers[r['id']]['caseName'].strip()) for r in group)}, "
              f"right name: {sum(r['named'] for r in group)}, "
              f"of these not in the facts: {sum(r['named'] and not r['visible'] for r in group)}, "
              f"facts contain the name: {sum(r['visible'] for r in group)}, "
              f"right name and year within 1: {sum(r['named'] and abs(answers[r['id']]['year'] - r['year']) <= 1 for r in group)}")
        parts = {"all": lambda r: True, "right name": lambda r: r["named"], "no right name": lambda r: not r["named"],
                 "right name, not in the facts": lambda r: r["named"] and not r["visible"],
                 "until 2009": lambda r: r["year"] < 2010, "2010 to 2017": lambda r: 2010 <= r["year"] < 2018,
                 "2018 to 2022": lambda r: 2018 <= r["year"] < 2023, "2023 and later": lambda r: r["year"] >= 2023}
        for who, verdicts in (("model's direct guess", guess), ("the run, current formula", run)):
            for name, keep in parts.items():
                if truth(keep):
                    print(line(f"{who}: {name}", verdicts, truth(keep)))
            print("  right name minus the rest:", difference(verdicts, truth(parts["right name"]), truth(parts["no right name"])))
        same = sum(guess[r["id"]] == run.get(r["id"]) for r in group)
        print(f"direct guess and run agree on {same} of {len(group)}")


if __name__ == "__main__":
    if sys.argv[1:2] == ["ask"] and len(sys.argv) == 4:
        ask(pathlib.Path(sys.argv[2]), sys.argv[3])
    elif sys.argv[1:2] == ["report"] and len(sys.argv) == 4:
        report(pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3]))
    else:
        sys.exit(__doc__)
