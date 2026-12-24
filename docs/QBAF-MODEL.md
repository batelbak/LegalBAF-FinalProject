# How LegalBAF implements a QBAF

This note maps the code to its theoretical sources. Both papers are in this folder:

- **Baroni, Rago & Toni (2019)**, *From fine-grained properties to broad principles for gradual argumentation: A principled spectrum*, International Journal of Approximate Reasoning 105:252–286. File: `Baroni-Rago-Toni-2019-QBAF-Gradual-Argumentation-IJAR.pdf`. This is the journal version of the AAAI 2018 paper that defined QBAFs; the file is the authors' accepted manuscript, CC BY-NC-ND 4.0. Cited below as **IJAR**.
- **Baroni, Romano, Toni, Aurisicchio & Bertanza (2015)**, *Automatic evaluation of design alternatives with quantitative argumentation*, Argument & Computation 6(1):24–49. File: `Baroni-et-al-2015-QuAD-Quantitative-Argumentation-Debates.pdf`. Cited below as **QuAD**.

## The framework (IJAR Definition 1)

A QBAF is a quadruple ⟨X, R⁻, R⁺, τ⟩:

| Paper | Code (`qbaf/QbafGraph.java`) |
|---|---|
| X, the arguments | `arguments()`: the roots V and NV plus every argument the agents enter |
| R⁻, attack | an `Edge` with `Relation.ATTACK` |
| R⁺, support | an `Edge` with `Relation.SUPPORT` |
| τ, the base score in [0,1] | `Argument.baseScore`, set **only** by the judge (`score`) |
| σ, the strength (Def. 2) | computed by a `GradualSemantics` |

**Edges have no weights.** An argument's influence on its targets comes from its own final strength σ.

## The shape of the graph (QuAD Definition 2.1)

QuAD is not restricted to a tree: in QuAD Figure 3, P1 supports both A1 and A2, and C1 attacks both A2 and P1. The code follows that definition, with one extension: QuAD requires an **acyclic** relation, and here two arguments may attack each other (see "Arguments that contradict each other").

- **One argument can answer several nodes.** Each argument has one or more outgoing edges, to a root and/or to other arguments.
- **One node can receive many attackers and supporters.**
- **There are two roots**: V, "There has been a violation of Article 10", and NV, "There has been no violation of Article 10."
  - A main point of the applicant supports V, and a main point of the Government supports NV. An argument answers only the root of its own side, so it counts once and both sides are treated the same.
  - τ(V) = τ(NV) = 0.5, which QuAD §4.3 identifies as the right base score "when there is no a-priori attitude".
  - Only the arguments move them. The stronger root decides the case (see "The verdict").

`QbafGraph` enforces these invariants, whatever the agents ask for:

| Invariant | How |
|---|---|
| No circle of support | An edge to an argument of the same side is refused if that argument already supports the source, directly or through others (`canAddEdge`) |
| An argument answers only its own side's root | An edge to the other side's root is refused |
| A reason reaches the root through what it supports | An argument that supports an argument of its own side doesn't also answer its root. It would count twice |
| Every argument reaches a root | A group of arguments that only answer each other is connected to its side's root, through every member that isn't a reason for another one |
| At most one edge between two nodes | An argument cannot both attack and support the same target |
| A root answers nothing, and its τ is fixed | `addEdge` and `score` refuse |

The agent chooses **whether** an argument is a main point. In `structures/` a main point of either side is written as V, and the code links it to the root of its own side (`QbafGraph.ownRoot`), whichever root the model named.

**One root as a setting.** With `LEGALSIM_ROOTS=1` the graph has the single root V: the applicant's main points support it and the Government's attack it, and the agents and the judge read the graph in those words. With the same links and base scores, the verdict and the score are exactly the same as with two roots (tested in `QbafSemanticsTest`). The same `structures/` fit both settings.

**Older runs.** Before December 24, 2026 an argument could be linked to both roots, and then counted twice. Those runs are read as they were saved (`RecordedHearing.hasOldRules`).

### The rules for links

Until December 2026 the graphs of real cases were almost flat. Reading four cases by hand showed two causes. The agents were asked one question, "which nodes does this respond to?", and never once linked an argument to another one of its own side that it was a reason for. And when two arguments answered each other, the code dropped both links, because the graph had to be acyclic. Now:

- **Two separate questions.** First, for each submission: which arguments of the other side does it answer, and does it stand on its own (`PartyAgent.Link`)? Then, with only the side's own submissions in view: arrange them as an outline, with reasons under the conclusion they help to prove (`PartyAgent.Outline`). Asked together, the model placed no reasons at all in most answers and nearly every one in a few. If most of the three votes call a submission a reason but name different headings, it goes under the one named most often, then the wider one (`PartyAgent.majority`).
- **Arguments that contradict each other** attack each other, and both edges stay. This is the symmetric "rebuttal" of argumentation theory. An argument that only weakens another one, without the reverse, gives one edge ("undercutting").
- **Support never runs in a circle.** An argument can't make itself stronger.

The rules are in `RecordedHearing.graphRules`. None of them depends on the order of the list or on the side.

With mutual attacks there is no leaf to start from. `GradualSemantics` then looks for strengths that satisfy the **same formula** at every node at once: every argument starts at its base score, and all move together towards the formula in small steps until nothing changes. This follows the idea of continuous semantics for cyclic graphs (Potyka, KR 2018 and AAMAS 2019). On an acyclic graph the result is exactly the usual one. For P and D that attack each other, p = τp(1 − d) and d = τd(1 − p). There is no general proof here that DF-QuAD always settles; `QbafSemanticsTest` checks random graphs with many mutual attacks, and the code stops with an error if one doesn't.

**What support can and can't change.** Under DF-QuAD a claim with base score b and supporters sᵢ has strength 1 − (1 − b)Π(1 − sᵢ) when nobody attacks it. That is what its root would get if the claim and its reasons were all linked to it directly. So placing reasons under a claim changes the score only when the claim is attacked. The depth then shows what the attack hits, and which reasons defend it.

The relation of each edge follows from the sides (`PartyAgent.relationTo`):
- an argument → its own side's root: support (with one root, a Government argument attacks V);
- an argument → the other side's argument: attack;
- an argument → its own side's argument: support.

Real submissions and simulated arguments follow the same rules, and the agents read them in the same words (`PartyAgent.targetRules`). A submission may target its root and other submissions together. An answer that names more than three other submissions is treated as a copied list and asked again; no simulated argument so far named more than three at once.

So one argument can attack one node and support another (for example, attack D2 and support V). That is allowed in a QBAF, where R⁻ and R⁺ are independent relations. It is more general than strict QuAD, where each argument is either a pro or a con for everything it points at.

## What is open to the agents

| Decision | Who | In the code |
|---|---|---|
| Which nodes an argument answers (one or several), and whether it speaks to the claim | Party agents | `Draft.targets` |
| Reuse an earlier argument of its own against further nodes, instead of restating it | Party agents | `Draft.reuse` → `PartyAgent.reuse` → `QbafGraph.addEdge` |
| Which sentences of the real submissions make one legal point (stage A) | One prompt for both sides | `LegalPoints` → `points/<case>.json` |
| Which nodes each real submission answers (stage A) | Party agents | `Link.targets` → `structures/<case>.json` |
| Category and base score τ of each argument | Judge | `ArgumentScore.category`, `strength` |
| The extremes: τ = 0 (no effect) or τ = 1 (decisive) | Judge | see "Extreme values" below |
| Whether an argument merely restates an earlier one of the same side | Judge | `ArgumentScore.duplicateOf` → `QbafGraph.merge` |

Anything invalid is dropped, and the hearing continues: an unknown target, an edge that would close a circle of support, a reuse of someone else's argument, or a duplicate flag that cannot be honoured.

### One legal point is one node

`data/cases` holds the submissions cut by length, at about 450 characters, so one long argument used to become several nodes. `LegalPoints` puts them back together before anything else happens:

- The model sees one party's sentences with numbers and gives each one the number of its point. It never writes text for the graph, so every node is word for word what the judgment reports.
- Every sentence is in exactly one point. An answer that breaks this is asked again with the reason, up to three times in all. After that a fixed rule places a forgotten sentence with the one before it, and `repaired` lists it. If more than a tenth is missing, or the answer has leaked JSON in it, the case fails instead.
- `python tools/check_points.py <run> --read` checks this against `data/cases` and prints the points for reading.
- Runs without a `points` folder are read as before.

### Admissions

When the judge marks an argument as mainly a concession, its base score is τ = 0, whatever number the judge gave (kept as `strength`). The admission then adds nothing to its own side. Another argument that supports it still counts with its own strength. This applies to real and simulated hearings.

### Duplicates: one argument is one node

**The papers do not define a pruning rule.** What they define is the shared node: when the same argument bears on several places, it is one node with several edges (QuAD Figure 3). designVUE keeps a "closed list" so such a node is scored once and reused (QuAD §6).

That matters numerically. Under DF-QuAD, two copies of an argument with strength v aggregate to 2v − v², so a repeated point would count more than once.

The code realises "one argument, one node" in two ways:
- **Reuse** (party agent): a new edge from the existing node.
- **Merge** (judge): `QbafGraph.merge(duplicate, original)` deletes the duplicate and moves its edges to the original.
  - Whoever attacked or supported the duplicate now attacks or supports the original.
  - The duplicate's targets become targets of the original.
  - An edge that would be a self-loop, a repeat, a circle of support, or a second way to the root is dropped.
  - The merge is refused, and the argument is weighed normally, if the two arguments are on different sides, if the "original" is not the earlier one, or if some argument would be left with no edge.

### Extreme values (QuAD §4.1)

- An attacker or supporter with final strength **0** "has no effect on the final score and could be ignored". All three semantics behave this way.
- A final strength of **1** saturates: nothing else on that side matters.
- QuAD notes that extremes should enter "only by a deliberate choice of the expert providing the base scores". The judge's prompt says the same.

## The semantics

IJAR Table 1 lists three semantics for a general QBAF on [0,1]. All three are implemented, selectable with the environment variable `LEGALSIM_SEMANTICS` (`df-quad`, `quad`, `euler`). Every verdict also reports σ(V) and σ(NV) under all three; if the verdict changes between them, the case is fragile.

| Semantics | Source | Balanced | Monotonic | Code |
|---|---|---|---|---|
| **DF-QuAD** (default) | IJAR §5.8, eqs. 27–34 | yes | yes (Prop. 37) | `DfQuadSemantics` |
| QuAD | QuAD §3; IJAR eqs. 17–26 | **no** | yes (Prop. 36) | `QuadSemantics` |
| Euler-based | IJAR §5.9, eqs. 35–36 | yes | strictly (Prop. 38) | `EulerSemantics` |

DF-QuAD:

```
σ(α) = c(τ(α), F'(σ(attackers)), F'(σ(supporters)))
F'(v1..vn) = 1 − Π(1 − vi)                      (F'() = 0)
c(v0, va, vs) = v0 − v0·|vs − va|        if va ≥ vs
c(v0, va, vs) = v0 + (1 − v0)·|vs − va|  if va < vs
```

DF-QuAD is the default because QuAD has a discontinuity: an argument with strong attackers and no supporter can fall to 0, and one weak supporter lifts it to at least τ/2 (QuAD §4.2). DF-QuAD was designed to remove that.

### The principles are checked, not assumed

IJAR §4 reduces its 11 group properties to two principles. `qbaf/Principles.java` implements both checks, using the set comparison of Definition 3 in its σ/⊥ form (zero-strength arguments do not count):

- **Balance** (Principle 1): equivalent attackers and supporters ⇒ σ = τ; stronger attackers ⇒ σ ≤ τ; stronger supporters ⇒ σ ≥ τ.
- **Monotonicity** (Principle 2): a shaping triple (τ, supporters, attackers) that boosts at least as much ⇒ a strength at least as high.

`PrinciplesTest` runs them on 400 random acyclic graphs with multi-target arguments. DF-QuAD and Euler must satisfy both; QuAD must satisfy monotonicity. `QbafSemanticsTest` reproduces the papers' worked examples, including the one showing QuAD is not balanced.

## The verdict

`qbaf/QbafSemantics.java` reads the final strengths of the two roots. The stronger one is the verdict, and equal strengths mean **undecided**.

One **score** sums up both, from −1 (no violation) to 1 (violation), where 0 is even. A root gets only support, so its strength lies between 0.5 and 1. The score is 2(σ(V) − σ(NV)): how far each side lifted its own root, on a scale from 0 to 1, and the difference between them.

Under DF-QuAD that is A − G, where A = 1 − ∏(1 − σ) over the applicant's main points, and G is the same for the Government's. With one root the score is 2σ(V) − 1, which is also A − G. (Under the restricted Euler semantics the two settings can give different scores, because Euler treats attack and support differently.)

The score only changes how the result is read. The formula and the verdict stay the same, and the arguments keep strengths from 0 to 1. The files keep `violationStrength` = σ(V), `noViolationStrength` = σ(NV) (1 − σ(V) with one root), and `score`. For runs saved with the old rules, the score is σ(V) − σ(NV), about half as large for the same distance between the sides.

A score between −0.01 and 0.01 is also reported as **too close to call** (`closeCall`). The verdict itself stays, and accuracy still counts it.

**Saturation.** Under DF-QuAD the supporters of a node aggregate as 1 − Π(1 − σᵢ). When each side places many main points directly on its root, both A and G approach 1 and the score crowds around 0. This is a property of the semantics, not of the code, and the number of roots does not change it. Links between the arguments are what separate the sides.

During a hearing the ruling is computed on `QbafGraph.scoredSubgraph()`: the arguments the judge has already weighed, and the edges among them.

## Who does what

| Role | Does | Never does |
|---|---|---|
| Prosecution / defence agents | Write arguments, choose what each answers, reuse their own | Set scores |
| Judge | Category and τ for each argument; flags exact restatements | Add arguments or edges, or pick the winner |
| Semantics | Computes σ for every node and the verdict | — |

## What the papers define that is not used here

- **Attack-only or support-only frameworks, and fixed base scores** (IJAR §3). These are restrictions of the general QBAF; the semantics that exist only for them (h-categoriser, social models, and others in IJAR §5) do not apply to a bipolar graph with judged base scores.

## Consequences for stage B

The stage-A plan calibrated θ per category with a **linear program**, which assumed the old "sum of edge weights" decision. None of the three semantics is linear in τ, so `WeightCalibrator` needs a different method. Options include searching over θ, gradient-based fitting, or an LP over a linearised semantics. The θ hook remains: τ = judge's strength × θ(category).

**Update:** the linear program is now `tools/fit_weights.py`. It keeps the argument strengths fixed and fits only the weights between the legal factors and the verdict, where the decision is linear. See `data/legal-test/README.md`.
