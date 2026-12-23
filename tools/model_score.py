"""The model score: how good the three agents' legal work is, compared with people's own analyses.

    python tools/model_score.py packet RESULTS_DIR packet.json      what a grader needs, without the model's name
    python tools/model_score.py score RESULTS_DIR GRADING.json...   the score
    python tools/model_score.py sheets packet.json OUT_DIR          cases 1 to 5 as documents for the web form
    python tools/model_score.py from-form ANSWERS.json RUN GRADER OUT.json    the form's answers as a grading
    python tools/model_score.py compare GRADING.json GRADING.json   how far two graders agree
    python tools/model_score.py agreement                           how close the annotators are to each other
    python tools/model_score.py seal ANALYSIS.json OUT.json.gz.b64  hide an analysis from people still working

Use it to improve prompts and to choose models. RESULTS_DIR is a model's folder, such as
data/local/ollama-gpt-oss-20b. See data/model-score/README.md for the method.
Verdicts, V and NV strengths and the real outcomes are never read: the cases do not even contain one.
"""
import argparse
import base64
import gzip
import hashlib
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
HOME = ROOT / "data/model-score"
SIDES = {"applicant": "prosecutor", "government": "defence"}
LETTER = {"applicant": "A", "government": "G"}   # the ids of the real arguments: A1, A2... and G1, G2...
BETA = 2                 # finding a point counts more than avoiding a weak one
NOT_SURE = "?"           # an answer in the web form; the next grader's answer counts
IN_THE_CASE = 1.0        # average importance from which an issue is part of the case
ANNOTATOR_WEIGHT = {"law_student": 2.0}   # everyone else counts once


def read(path):
    text = pathlib.Path(path).read_text(encoding="utf-8")
    return json.loads(gzip.decompress(base64.b64decode(text)) if str(path).endswith(".b64") else text)


def cases():
    return read(HOME / "cases.json")


def analyses(folder=HOME / "analyses"):
    return [read(p) for p in sorted(pathlib.Path(folder).glob("*.json*"))]


# --- the reference: everybody's analyses of one case, joined ---

def reference(all_analyses, number):
    """{'points': {side: {issue: importance}}, 'weights': {submission: [(annotator weight, rating)]}}, or None."""
    done = [(ANNOTATOR_WEIGHT.get(a.get("role"), 1.0), a["cases"][str(number)])
            for a in all_analyses if str(number) in a["cases"]]
    if not done:
        return None
    total = sum(w for w, _ in done)
    points = {}
    for side in SIDES:
        joined = {}
        for w, case in done:
            for issue, (importance, *_) in case["points"].get(side, {}).items():
                joined[issue] = joined.get(issue, 0) + w * importance / total
        points[side] = {i: v for i, v in joined.items() if v >= IN_THE_CASE}
    ratings = {}
    for w, case in done:
        for submission, rating in case["weights"].items():
            ratings.setdefault(submission, []).append((w, rating))
    return {"points": points, "weights": ratings}


# --- prosecutor and defence: F2 of what they found and the arguments that hold up ---

def party(points, graded, carried=()):
    """A score from 0 to 1.

    points: issue -> importance, from the analyses. graded: one dict per argument with issues, grounded,
    sound, repeats. carried: (weight, how well from 0 to 3) for each real argument of this side.
    """
    carried = [(w, well) for w, well in carried if w > 0]
    if not points and not carried:
        return None
    if not graded:
        return 0.0
    good = [g for g in graded if g["grounded"] and g["sound"] and not g["repeats"]]
    raised = {issue for g in good for issue in g["issues"]}
    found = []
    if points:
        found.append(sum(v for i, v in points.items() if i in raised) / sum(points.values()))
    if carried:
        found.append(sum(w * well / 3 for w, well in carried) / sum(w for w, _ in carried))
    recall = mean(found)
    precision = len(good) / len(graded)
    if recall == 0 or precision == 0:
        return 0.0
    return (1 + BETA ** 2) * precision * recall / (BETA ** 2 * precision + recall)


# --- judge: does it put the arguments in the same order as people do? ---

def judge(ratings, strengths):
    """1 = same order as people, 0 = no relation (or the same number for everything), -1 = reversed order."""
    ids = [i for i in ratings if i in strengths]
    agree = pairs = 0
    for n, a in enumerate(ids):
        for b in ids[n + 1:]:
            gaps = [(w, x - y) for (w, x), (_, y) in zip(ratings[a], ratings[b])]
            gap = sum(w * g for w, g in gaps)
            if gap == 0 or (any(g > 0 for _, g in gaps) and any(g < 0 for _, g in gaps)):
                continue  # people see no difference, or disagree about it
            pairs += 1
            difference = (strengths[a] - strengths[b]) * gap
            agree += (difference > 0) - (difference < 0)
    return agree / pairs if pairs else None


# --- a run ---

def arguments(results, case_id):
    """The arguments that the two sides wrote in the simulation. The verdict in the same file is not read."""
    path = pathlib.Path(results) / "simulations" / f"{case_id}.json"
    if not path.exists():
        return None
    return [{"id": t["argumentId"], "side": t["side"], "text": t["text"]}
            for t in read(path)["transcript"] if not t["reuse"]]


def strengths(results, case_id):
    """The judge's ratings of the real submissions, which are the same for every model."""
    if (pathlib.Path(results) / "points" / f"{case_id}.json").exists():
        raise ValueError(f"{case_id}: this run joined the submissions into legal points, so its A1, G1... are not the "
                         "submissions that people rated. Run RealGraphRun with --no-points for the model score")
    path = pathlib.Path(results) / "assessments" / f"{case_id}.json"
    return {s["argument"]["id"]: s["strength"] for s in read(path)} if path.exists() else None


def run_name(results):
    """A code that depends on the arguments, so that a grader does not see which model wrote them."""
    text = json.dumps([arguments(results, c["id"]) for c in cases()], sort_keys=True)
    return "run-" + hashlib.sha256(text.encode()).hexdigest()[:8]


def packet(results, case_dir=ROOT / "data/cases"):
    grading = {}
    for c in cases():
        wrote = arguments(results, c["id"])
        if wrote is None:
            continue
        case = read(pathlib.Path(case_dir) / f"{c['id']}.json")
        real = [(f"{letter}{n}", side, text) for letter, side in (("A", "applicant"), ("G", "government"))
                for n, text in enumerate(case[f"{side}Submissions"], 1)]
        grading[str(c["number"])] = {
            "facts": case["facts"],
            "arguments": {a["id"]: {"side": a["side"], "text": a["text"], "issues": None, "grounded": None,
                                    "sound": None, "repeats": None} for a in wrote},
            "real": {i: {"side": side, "text": text, "carried_by": None, "how_well": None} for i, side, text in real}}
    return {"run": run_name(results), "grader": "", "cases": grading}


def sheets(packed, first=5):
    """The first cases of a packet as documents for the web form (tools/form), by document id."""
    return {f"{packed['run']}-{n}": {
        "title": f"Case {n}", "order": int(n), "run": packed["run"], "number": int(n), "facts": case["facts"],
        "arguments": [{"id": i, "side": a["side"], "text": a["text"]} for i, a in case["arguments"].items()],
        "real": [{"id": i, "side": a["side"], "text": a["text"]} for i, a in case["real"].items()]}
        for n, case in packed["cases"].items() if int(n) <= first}


def from_form(answers, run, grader):
    """The form's saved answers (a list of documents) for one run, as a grading."""
    return {"run": run, "grader": grader, "cases": {str(a["number"]): {
        "arguments": {i: {"grounded": v} for i, v in a["arguments"].items()}, "real": a["real"]}
        for a in answers if a["run"] == run}}


def merge(gradings):
    """Gradings of one run by several people. Where two answered the same question, the first one counts."""
    if len({g["run"] for g in gradings}) != 1:
        raise ValueError("these gradings belong to different runs")
    joined = {}
    for grading in gradings:
        for number, case in grading["cases"].items():
            for part in ("arguments", "real"):
                for i, answers in case.get(part, {}).items():
                    mine = joined.setdefault(number, {"arguments": {}, "real": {}})[part].setdefault(i, {})
                    mine.update({k: v for k, v in answers.items() if v not in (None, NOT_SURE) and k not in mine})
    return {"run": gradings[0]["run"], "cases": joined}


def compare(one, two):
    """Where both graders answered: how often they agree on invented facts, and how far apart they are on real arguments."""
    if one["run"] != two["run"]:
        raise ValueError("these gradings belong to different runs")
    same, apart = [], []
    for number in one["cases"].keys() & two["cases"].keys():
        for part, key, out in (("arguments", "grounded", same), ("real", "how_well", apart)):
            a, b = one["cases"][number].get(part, {}), two["cases"][number].get(part, {})
            for i in a.keys() & b.keys():
                x, y = a[i].get(key), b[i].get(key)
                if not {x, y} & {None, NOT_SURE}:
                    out.append(x == y if key == "grounded" else abs(x - y))
    return {"arguments": len(same), "same_grounded": mean(same), "real": len(apart), "steps_apart": mean(apart)}


def mean(values):
    values = [v for v in values if v is not None]
    return sum(values) / len(values) if values else None


def score(results, grading, all_analyses, use=None):
    """Scores from 0 to 100. use: 'tune' or 'check' for one group of cases, None for all."""
    if grading["run"] != run_name(results):
        raise ValueError("this grading belongs to another run")
    per = {"prosecutor": [], "defence": [], "judge": []}
    graded_arguments = invented = 0
    missing = []
    for c in cases():
        ref = reference(all_analyses, c["number"])
        if ref is None or (use and c["use"] != use):
            continue
        wrote, rated = arguments(results, c["id"]), strengths(results, c["id"])
        if wrote is None or rated is None:
            missing.append(c["number"])
        graded = grading["cases"].get(str(c["number"]), {})
        marks, real = graded.get("arguments", {}), graded.get("real", {})
        for a in wrote or []:
            if None in (marks.get(a["id"], {}).get(k) for k in ("issues", "grounded", "sound", "repeats")):
                raise ValueError(f"case {c['number']}: argument {a['id']} is not fully graded")
        for i in ref["weights"] if wrote else ():
            if real.get(i, {}).get("how_well") is None:
                raise ValueError(f"case {c['number']}: real argument {i} is not graded")
        for a in wrote or []:
            graded_arguments += 1
            invented += not marks[a["id"]]["grounded"]
        for side, agent in SIDES.items():
            carried = [(sum(w * v for w, v in ratings) / sum(w for w, _ in ratings), real[i]["how_well"] if wrote else 0)
                       for i, ratings in ref["weights"].items() if i[0] == LETTER[side]]
            per[agent].append(party(ref["points"][side], [marks[a["id"]] for a in wrote or [] if a["side"] == side],
                                    carried))
        per["judge"].append(judge(ref["weights"], rated or {}) if rated else 0.0)
    if not per["judge"]:
        return None
    agents = {agent: 100 * max(0.0, mean(values) or 0.0) for agent, values in per.items()}
    return {"score": sum(agents.values()) / 3, **agents, "cases": len(per["judge"]), "missing": missing,
            "arguments": graded_arguments, "invented": invented}


def agreement(all_analyses):
    """Each annotator scored against the others, as if they were the agents: what a good human gets."""
    result = {}
    for me in all_analyses:
        others = [a for a in all_analyses if a is not me]
        points, order = [], []
        for number, mine in me["cases"].items():
            ref = reference(others, number)
            if ref is None:
                continue
            for side in SIDES:
                raised = [{"issues": [i], "grounded": True, "sound": i in ref["points"][side], "repeats": False}
                          for i, (importance, *_) in mine["points"].get(side, {}).items() if importance >= 2]
                points.append(party(ref["points"][side], raised))
            order.append(judge(ref["weights"], mine["weights"]))
        if order:
            result[me["annotator"]] = {"cases": len(order), "points": 100 * max(0.0, mean(points) or 0.0),
                                       "order": 100 * max(0.0, mean(order) or 0.0)}
    return result


def report(results, grading, all_analyses):
    lines = []
    for use, title in ((None, "MODEL SCORE"), ("tune", "tuning cases"), ("check", "check cases")):
        s = score(results, grading, all_analyses, use)
        if s is None:
            continue
        if use is None:
            lines += [f"{title}     {s['score']:.0f} / 100   ({s['cases']} cases)",
                      f"  prosecutor  {s['prosecutor']:.0f}", f"  defence     {s['defence']:.0f}",
                      f"  judge       {s['judge']:.0f}   (same number for every argument = 0)",
                      f"  arguments with invented facts: {s['invented']} of {s['arguments']}"]
            if s["missing"]:
                lines.append(f"  WARNING: no complete run for cases {s['missing']}, counted as 0")
        else:
            lines.append(f"  {title}: {s['score']:.0f}   ({s['cases']})")
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for name, names in (("packet", ("results", "out")), ("score", ("results",)), ("compare", ("one", "two")),
                        ("sheets", ("packet", "out")), ("from-form", ("answers", "run", "grader", "out")),
                        ("agreement", ()), ("seal", ("analysis", "out"))):
        command = commands.add_parser(name)
        for argument in names:
            command.add_argument(argument, type=str if argument in ("run", "grader") else pathlib.Path)
        if name == "score":
            command.add_argument("grading", type=pathlib.Path, nargs="+", help="the first answer to a question counts")
    args = parser.parse_args()
    if args.command == "packet":
        args.out.write_text(json.dumps(packet(args.results), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    elif args.command == "sheets":
        args.out.mkdir(parents=True, exist_ok=True)
        for name, sheet in sheets(read(args.packet)).items():
            (args.out / f"{name}.json").write_text(json.dumps(sheet, ensure_ascii=False), encoding="utf-8")
    elif args.command == "from-form":
        args.out.write_text(json.dumps(from_form(read(args.answers), args.run, args.grader), ensure_ascii=False,
                                       indent=1) + "\n", encoding="utf-8")
    elif args.command == "score":
        print(report(args.results, merge([read(g) for g in args.grading]), analyses()))
    elif args.command == "compare":
        c = compare(read(args.one), read(args.two))
        print(f"invented facts: same answer on {100 * (c['same_grounded'] or 0):.0f}% of {c['arguments']} arguments\n"
              f"real arguments: {c['steps_apart'] or 0:.1f} steps apart on average (scale 0 to 3, {c['real']} arguments)")
    elif args.command == "agreement":
        for name, a in agreement(analyses()).items():
            print(f"{name}: key points {a['points']:.0f}, order of arguments {a['order']:.0f}   ({a['cases']} shared cases)")
    else:
        data = gzip.compress(json.dumps(read(args.analysis), ensure_ascii=False).encode(), mtime=0)
        args.out.write_text(base64.b64encode(data).decode() + "\n", encoding="ascii")


if __name__ == "__main__":
    main()
