"""Decide a saved graph with different formulas, including a graph built on the Court's Article 10 test.

    python tools/legal_graph.py data/local/<model>/graphs [--labels data/legal-test/pilot-labels.json]

It reads the graphs that RealGraphRun saved and runs no model. The formulas:

  df-quad, euler, qe   The saved graph as it is, with V and NV at the root. qe is Quadratic Energy (Potyka, KR 2018).
  legal                The Court's test. Arguments feed the factor they are about, factors feed the question of
                       necessity, and lawfulness and legitimate aim are separate questions. See `legal_verdict`.

The labels come from the saved graph (`factor`), or from --labels for graphs saved before there were labels.
"""
import argparse
import json
import math
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
FACTORS = {f["id"]: f for f in json.loads(
    (ROOT / "src/main/resources/article10-factors.json").read_text(encoding="utf-8"))["factors"]}
NECESSITY = [f for f, d in FACTORS.items() if d["stage"] == "necessity"]
DECISIONS = ("V", "NV")
EVEN = 1e-9


def df_quad(base, supporters, attackers):
    down = 1 - math.prod(1 - s for s in attackers)
    up = 1 - math.prod(1 - s for s in supporters)
    return base - base * (down - up) if down >= up else base + (1 - base) * (up - down)


def quadratic_energy(base, supporters, attackers):
    energy = sum(supporters) - sum(attackers)
    move = energy ** 2 / (1 + energy ** 2)
    return base + (1 - base) * move if energy > 0 else base - base * move


def euler(base, supporters, attackers):
    return 1 - (1 - base ** 2) / (1 + base * math.exp(sum(supporters) - sum(attackers)))


FORMULAS = {"df-quad": df_quad, "qe": quadratic_energy, "euler": euler}


def strengths(arguments, formula):
    """The final strength of every argument and of V and NV."""
    base = {a["id"]: a["baseScore"] for a in arguments} | {d: 0.5 for d in DECISIONS}
    incoming = {}
    for a in arguments:
        for e in a["edges"]:
            incoming.setdefault(e["to"], {"support": [], "attack": []})[e["relation"]].append(a["id"])
    known, waiting = dict(base), list(base)

    def move(node):
        links = incoming.get(node, {"support": [], "attack": []})
        return formula(base[node], [known[i] for i in links["support"]], [known[i] for i in links["attack"]])

    # From the leaves up. What is left has arguments that attack each other: every one starts at its base score and
    # they move together towards the formula until nothing changes, as in GradualSemantics.java.
    while waiting:
        ready = [n for n in waiting if not any(i in waiting for ids in incoming.get(n, {}).values() for i in ids)]
        if not ready:
            break
        for node in ready:
            known[node] = move(node)
        waiting = [n for n in waiting if n not in ready]
    change = 1 if waiting else 0
    for _ in range(100_000):
        if change < 1e-13:
            return known
        steps = {n: 0.5 * (move(n) - known[n]) for n in waiting}
        change = max(map(abs, steps.values()))
        known.update({n: known[n] + step for n, step in steps.items()})
    raise ValueError("the strengths did not settle")


def verdict(v, nv):
    return "violation" if v > nv + EVEN else "no_violation" if nv > v + EVEN else "undecided"


def factor_points(arguments, formula=quadratic_energy):
    """factor -> [points for the applicant, points for the State], from the arguments that answer a decision.

    An argument that only answers other arguments acts through them: it has already changed their strength.
    A concession counts for the other side.
    """
    final = strengths(arguments, formula)
    points = {f: [0.0, 0.0] for f in FACTORS}
    for a in arguments:
        if any(e["to"] in DECISIONS for e in a["edges"]):
            for_state = (a["side"] == "government") != bool(a.get("concession"))
            points[a["factor"]][for_state] += final[a["id"]]
    return points


def signed(energy):
    """The Quadratic Energy curve, from -1 to 1: more points always help, but each adds less."""
    return math.copysign(energy ** 2 / (1 + energy ** 2), energy)


def legal_verdict(points, weights=None):
    """The Court's test. Each step is above 0 when the State has the better of it, and below 0 when it has not.

    - No interference: no violation. The State must dispute the interference for this step to be open.
    - Lawfulness and aim: if the State loses either one, there is a violation. A step that the applicant does not
      dispute counts as met.
    - Necessity: every factor counts by its weight (1 by default). An even result is a violation, because the
      State has to establish the need for the restriction convincingly.
    """
    def step(factor, disputed_by):
        applicant, state = points[factor]
        return state - applicant if points[factor][disputed_by] > 0 else None

    interference = step("interference", 1)
    lawful = step("legal_basis", 0)
    aim = step("legitimate_aim", 0)
    necessity = sum((weights or {}).get(f, 1) * signed(points[f][1] - points[f][0]) for f in NECESSITY)
    steps = {"interference": interference, "lawfulness": lawful, "aim": aim, "necessity": necessity}
    if interference is not None and interference > EVEN:
        return "no_violation", steps
    failed = any(s is not None and s <= EVEN for s in (lawful, aim, necessity))
    return ("violation" if failed else "no_violation"), steps


def load(folder, labels=None):
    """case id -> saved graph, with a factor on every argument where one is known."""
    graphs = {}
    for path in sorted(pathlib.Path(folder).glob("*.json")):
        graph = json.loads(path.read_text(encoding="utf-8"))
        if "decisions" not in graph:
            continue  # saved before there were two decision nodes
        for a in graph["arguments"]:
            a.update((labels or {}).get(graph["caseId"], {}).get(a["id"], {}))
        graphs[graph["caseId"]] = graph
    return graphs


def decide(graph):
    """name of the formula -> verdict."""
    arguments = graph["arguments"]
    result = {}
    for name, formula in FORMULAS.items():
        s = strengths(arguments, formula)
        result[name] = verdict(s["V"], s["NV"])
    if all(a.get("factor") for a in arguments):
        result["legal"] = legal_verdict(factor_points(arguments))[0]
    return result


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("graphs", type=pathlib.Path, help="folder of saved graphs")
    args.add_argument("--labels", type=pathlib.Path, help="factors for graphs saved without them")
    args = args.parse_args()
    labels = json.loads(args.labels.read_text(encoding="utf-8")) if args.labels else None
    for case, graph in load(args.graphs, labels).items():
        print(case, "real:", graph["actualOutcome"], " ".join(f"{k}={v}" for k, v in decide(graph).items()))


if __name__ == "__main__":
    main()
