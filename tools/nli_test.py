"""Can a small non-LLM entailment (NLI) model help the judge? Offline test on the saved runs.

An NLI model reads two texts and returns three numbers: contradiction, neutral, entailment.
Three uses are measured, each against a simple baseline:
  facts    does it notice a statement or an argument that conflicts with the case facts?
  links    does it find which argument another argument answers, and tell attack from support?
  verdict  what happens to the saved verdicts when the judge's scores are lowered by the NLI score?

Only the five older sample cases are used, never the 100 test cases or the 16 model-score cases.

  python tools/nli_test.py score <model folder> data/nli-test/<name>.json    (slow, needs torch and transformers)
  python tools/nli_test.py report data/nli-test/<name>.json                  (instant)
"""
import glob
import json
import math
import os
import pickle
import random
import re
import sys
from collections import Counter

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data")
CASES = ["001-102358", "001-127395", "001-164453", "001-59207", "001-85085"]
LINK_REFERENCE = "claude-opus-5-5"
WINDOW, STRIDE, KEEP = 3, 2, 6  # sentences per passage, step, passages read per statement; fixed before scoring


def load(*path):
    with open(os.path.join(ROOT, *path), encoding="utf-8") as f:
        return json.load(f)


def sentences(text):
    parts = re.split(r'(?<=[.!?"”])\s+(?=[A-Z"“\[(-])|\n+', text)
    out = []
    for p in (p.strip() for p in parts):
        if not p:
            continue
        # do not split after "Mr S." and the like
        if out and re.search(r"\b(Mr|Mrs|Ms|no|v|[A-Z])\.$", out[-1]):
            out[-1] += " " + p
        else:
            out.append(p)
    return out


def passages(facts):
    s = sentences(facts)
    return [" ".join(s[i:i + WINDOW]) for i in range(0, max(1, len(s) - WINDOW + STRIDE), STRIDE)]


def words(text):
    return [w for w in re.findall(r"[a-zà-ž0-9]+", text.lower()) if len(w) > 2 or w.isdigit()]


class Overlap:
    """TF-IDF cosine: picks the passages to read, and is the baseline to beat."""

    def __init__(self, texts):
        df = Counter(w for t in texts for w in set(words(t)))
        self.idf = {w: math.log((1 + len(texts)) / (1 + n)) + 1 for w, n in df.items()}
        self.default = math.log(1 + len(texts)) + 1

    def vector(self, text):
        v = {w: n * self.idf.get(w, self.default) for w, n in Counter(words(text)).items()}
        size = math.sqrt(sum(x * x for x in v.values())) or 1
        return {w: x / size for w, x in v.items()}

    def __call__(self, a, b):
        a, b = self.vector(a), self.vector(b)
        return sum(x * b.get(w, 0) for w, x in a.items())


def submissions(case):
    c = load("cases", case + ".json")
    return {f"{p}{i}": t for p, k in (("A", "applicantSubmissions"), ("G", "governmentSubmissions"))
            for i, t in enumerate(c[k], 1)}


def fact_pairs(case, text, overlap=None, texts=None):
    """(passage, sentence) pairs for a text, plus the best word overlap of each sentence."""
    texts = texts or passages(load("cases", case + ".json")["facts"])
    overlap = overlap or Overlap(texts)
    result = []
    for s in sentences(text):
        ranked = sorted(texts, key=lambda p: -overlap(p, s))[:KEEP]
        result.append((s, ranked, overlap(ranked[0], s)))
    return result


def fact_texts():
    test = load("nli-test", "fact_check.json")
    for c in test["claims"]:
        for kind in ("supported", "contradicted", "not_in_facts"):
            yield c["case"], c[kind]
    for a in test["arguments"]:
        yield a["case"], a["original"]
        yield a["case"], a["wrong"]
    for case in CASES:
        for t in submissions(case).values():
            yield case, t


def link_cases():
    return [c for c in CASES if os.path.exists(os.path.join(ROOT, "local", LINK_REFERENCE, "structures", c + ".json"))]


def wanted():
    pairs = set()
    for case, text in fact_texts():
        for s, ranked, _ in fact_pairs(case, text):
            pairs.update((p, s) for p in ranked)
    for case in link_cases():
        subs = list(submissions(case).values())
        pairs.update((a, b) for a in subs for b in subs if a != b)
    return sorted(pairs, key=lambda p: len(p[0]) + len(p[1]))


class TensorsOnly:
    """The official files are in PyTorch's old format, which can run code when opened. Only allow tensors."""

    class Unpickler(pickle.Unpickler):
        def find_class(self, module, name):
            if (module, name) in {("collections", "OrderedDict"), ("torch._utils", "_rebuild_tensor_v2")} \
                    or (module == "torch" and name.endswith("Storage")):
                return super().find_class(module, name)
            raise pickle.UnpicklingError(f"not allowed: {module}.{name}")

    @classmethod
    def load(cls, file, **options):
        return cls.Unpickler(file, **options).load()


def score(model_dir, out):
    import time
    import torch
    from transformers import AutoConfig, AutoModelForSequenceClassification, RobertaTokenizerFast
    config = AutoConfig.from_pretrained(model_dir)
    config.num_labels = 3  # both models: 0 contradiction, 1 neutral, 2 entailment
    tokenizer = RobertaTokenizerFast(os.path.join(model_dir, "vocab.json"), os.path.join(model_dir, "merges.txt"))
    model = AutoModelForSequenceClassification.from_config(config)
    state = torch.load(os.path.join(model_dir, "pytorch_model.bin"), map_location="cpu",
                       weights_only=False, pickle_module=TensorsOnly)
    print(model.load_state_dict(state, strict=False))
    model.eval()
    pairs = wanted()
    print(len(pairs), "pairs", flush=True)
    result, start = [], time.time()
    with torch.inference_mode():
        for i in range(0, len(pairs), 16):
            batch = pairs[i:i + 16]
            x = tokenizer([a for a, _ in batch], [b for _, b in batch], padding=True, truncation="only_first",
                          max_length=512, return_tensors="pt")
            p = model(input_ids=x["input_ids"], attention_mask=x["attention_mask"]).logits.softmax(-1)
            result += [[a, b, *[round(v, 4) for v in row]] for (a, b), row in zip(batch, p.tolist())]
            if i % 800 == 0:
                print(i, round(time.time() - start), "s", flush=True)
    with open(out, "w", encoding="utf-8") as f:
        texts = sorted({t for r in result for t in r[:2]})
        index = {t: i for i, t in enumerate(texts)}
        json.dump({"seconds": round(time.time() - start), "texts": texts,
                   "pairs": [[index[a], index[b], *p] for a, b, *p in result]}, f, ensure_ascii=False)


# ---------------------------------------------------------------- report

def auc(high, low):
    return sum((h > l) + .5 * (h == l) for h in high for l in low) / (len(high) * len(low))


def interval(items, statistic, n=1000):
    rnd = random.Random(1)
    values = sorted(statistic([rnd.choice(items) for _ in items]) for _ in range(n))
    return f"{statistic(items):.2f} [{values[int(.025 * n)]:.2f}-{values[int(.975 * n)]:.2f}]"


def strengths(arguments, base):
    """DF-QuAD on a saved graph, as in DfQuadSemantics.java. Returns the score from -1 to 1: V minus NV,
    or 2V - 1 when the graph has the single root V."""
    incoming = {}
    for a in arguments:
        for e in a["edges"]:
            incoming.setdefault(e["to"], []).append((a["id"], e["relation"]))
    memo = {}

    def strength(x):
        if x not in memo:
            free = {"attack": 1.0, "support": 1.0}
            for i, relation in incoming.get(x, []):
                free[relation] *= 1 - strength(i)
            b, va, vs = base.get(x, .5), 1 - free["attack"], 1 - free["support"]
            memo[x] = b - b * (va - vs) if va >= vs else b + (1 - b) * (vs - va)
        return memo[x]

    return strength("V") - (strength("NV") if "NV" in incoming else 1 - strength("V"))


def report(path):
    with open(path, encoding="utf-8") as f:
        data = json.load(f)
    nli = {(data["texts"][a], data["texts"][b]): (c, n, e) for a, b, c, n, e in data["pairs"]}
    cache = {}

    def check(case, text):
        """conflict: strongest contradiction of any sentence. support: weakest sentence's best entailment."""
        if (case, text) not in cache:
            rows = fact_pairs(case, text)
            cache[case, text] = {
                "conflict": max(max(nli[p, s][0] for p in ranked) for s, ranked, _ in rows),
                "support": min(max(nli[p, s][2] for p in ranked) for s, ranked, _ in rows),
                "overlap": min(o for _, _, o in rows)}
        return cache[case, text]

    test = load("nli-test", "fact_check.json")
    print(f"\n=== {os.path.basename(path)}  ({len(nli)} pairs in {data['seconds']} s)")
    print("\n1a. Short statements (AUC: 0.50 = guessing, 1.00 = perfect; 95% range)")
    claims = [{k: check(c["case"], c[k]) for k in ("supported", "contradicted", "not_in_facts")} for c in test["claims"]]
    for bad in ("contradicted", "not_in_facts"):
        print(f"  true against {bad}:")
        for name, f in (("support", lambda x: x["support"]), ("conflict", lambda x: -x["conflict"]),
                        ("support - conflict", lambda x: x["support"] - x["conflict"]),
                        ("word overlap (baseline)", lambda x: x["overlap"])):
            print(f"    {name:25}", interval(claims, lambda s: auc([f(c["supported"]) for c in s], [f(c[bad]) for c in s])))
    label = lambda x: "supported" if x["support"] >= .5 and x["support"] >= x["conflict"] else \
        "contradicted" if x["conflict"] >= .5 else "not_in_facts"
    print("  label given at a fixed threshold of 0.5:")
    for k in claims[0]:
        print(f"    really {k:13}", dict(Counter(label(c[k]) for c in claims)))

    print("\n1b. Whole agent arguments with one wrong fact put in")
    args = [(check(a["case"], a["original"]), check(a["case"], a["wrong"])) for a in test["arguments"]]
    for name, f in (("conflict", lambda x: x["conflict"]), ("no support", lambda x: -x["support"])):
        print(f"  {name:12} AUC", interval(args, lambda s: auc([f(b) for _, b in s], [f(a) for a, _ in s])),
              f" wrong version scored worse than its original: {sum(f(b) > f(a) for a, b in args)}/{len(args)}")
    print(f"  flagged as conflicting (>= 0.5): original {sum(a['conflict'] >= .5 for a, _ in args)}/{len(args)},"
          f" with the wrong fact {sum(b['conflict'] >= .5 for _, b in args)}/{len(args)}")

    # looking only at the sentence that was changed, as if something had pointed the model to it
    changed = []
    for a in test["arguments"]:
        for old, new in zip(sentences(a["original"]), sentences(a["wrong"]), strict=True):
            if old != new:
                changed.append((check(a["case"], old), check(a["case"], new)))
    for name, f in (("conflict", lambda x: x["conflict"]), ("no support", lambda x: -x["support"])):
        print(f"  changed sentence only, {name:10} AUC",
              interval(changed, lambda s: auc([f(b) for _, b in s], [f(a) for a, _ in s])),
              f" wrong version scored worse: {sum(f(b) > f(a) for a, b in changed)}/{len(changed)}")

    print("\n1c. The parties' real submissions (nothing planted)")
    real = {(c, i): check(c, t) for c in CASES for i, t in submissions(c).items()}
    for side, name in (("A", "applicant"), ("G", "government")):
        x = [v for (c, i), v in real.items() if i[0] == side]
        print(f"  {name:10} flagged as conflicting {sum(v['conflict'] >= .5 for v in x)}/{len(x)},"
              f" fully supported {sum(v['support'] >= .5 for v in x)}/{len(x)}")

    print(f"\n2. Links between real submissions (reference: {LINK_REFERENCE})")
    both = lambda a, b, k: (nli[a, b][k] + nli[b, a][k]) / 2
    ranks = {"contradiction": [], "contradiction or entailment": [], "word overlap (baseline)": []}
    chance, linked, everything = [], {"attack": [], "support": []}, {"attack": [], "support": []}
    for case in link_cases():
        subs = submissions(case)
        overlap = Overlap(list(subs.values()))
        structure = load("local", LINK_REFERENCE, "structures", case + ".json")
        tone = lambda a, b: both(subs[a], subs[b], 0) - both(subs[a], subs[b], 2)
        for a in subs:
            for b in subs:
                if a < b:
                    everything["support" if a[0] == b[0] else "attack"].append(tone(a, b))
        for a, targets in structure.items():
            for t in (t for t in targets if t in subs):
                linked["support" if a[0] == t[0] else "attack"].append(tone(a, t))
                if a[0] == t[0]:
                    continue
                options = [b for b in subs if b[0] != a[0]]
                chance.append((1 / len(options), sum(1 / r for r in range(1, len(options) + 1)) / len(options)))
                for name, f in (("contradiction", lambda b: both(subs[a], subs[b], 0)),
                                ("contradiction or entailment", lambda b: 1 - both(subs[a], subs[b], 1)),
                                ("word overlap (baseline)", lambda b: overlap(subs[a], subs[b]))):
                    ranks[name].append(1 + sum(f(b) > f(t) for b in options if b != t))
    print(f"  {len(chance)} attacks: is the argument it answers ranked first among the other side's?")
    mean = lambda x: sum(x) / len(x)
    for name, r in ranks.items():
        print(f"    {name:28} first {sum(x == 1 for x in r)}/{len(r)}   mean 1/rank",
              interval(r, lambda s: mean([1 / x for x in s])))
    print(f"    {'random order':28} first {sum(c for c, _ in chance):.1f}/{len(chance)}   mean 1/rank {mean([m for _, m in chance]):.2f}")
    for name, x in (("linked pairs", linked), ("all pairs", everything)):
        if x["support"]:
            print(f"  attack against support, {name} ({len(x['attack'])} and {len(x['support'])}): AUC {auc(x['attack'], x['support']):.2f}")

    print("\n3. Saved verdicts when each judge score is multiplied by an NLI factor (no model calls)")
    totals = Counter()
    n = 0
    for file in sorted(glob.glob(os.path.join(ROOT, "local", "*", "graphs", "*.json"))):
        with open(file, encoding="utf-8") as f:
            g = json.load(f)
        if g["caseId"] not in CASES or "decisions" not in g:
            continue
        n += 1
        base = {a["id"]: a["baseScore"] for a in g["arguments"]}
        x = {i: real[g["caseId"], i] for i in base}
        versions = {"as saved": base,
                    "x (1 - conflict)": {i: b * (1 - x[i]["conflict"]) for i, b in base.items()},
                    "x support": {i: b * x[i]["support"] for i, b in base.items()},
                    "all scores 0.5": dict.fromkeys(base, .5)}
        gap = {k: strengths(g["arguments"], b) for k, b in versions.items()}
        assert (gap["as saved"] > 0) == (g["predictedOutcome"] == "violation"), file
        for k, v in gap.items():
            verdict = "violation" if v > 0 else "no_violation" if v < 0 else "tie"
            totals[k, "right"] += verdict == g["actualOutcome"]
            totals[k, "violations right"] += verdict == g["actualOutcome"] == "violation"
            totals[k, "changed"] += (v > 0) != (gap["as saved"] > 0)
            totals[k, "violations"] += g["actualOutcome"] == "violation"
        totals["always violation", "right"] += g["actualOutcome"] == "violation"
    for k in ("as saved", "x (1 - conflict)", "x support", "all scores 0.5"):
        v, nv = totals[k, "violations"], n - totals[k, "violations"]
        vr, nr = totals[k, "violations right"], totals[k, "right"] - totals[k, "violations right"]
        print(f"  {k:18} right {totals[k, 'right']}/{n}   violations {vr}/{v}   no violation {nr}/{nv}"
              f"   changed {totals[k, 'changed']}")
    print(f"  always violation   right {totals['always violation', 'right']}/{n}")


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "score":
        score(sys.argv[2], sys.argv[3])
    elif len(sys.argv) == 3 and sys.argv[1] == "report":
        report(sys.argv[2])
    else:
        sys.exit(__doc__)
