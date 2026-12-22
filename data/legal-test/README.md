# The Article 10 legal test as labels

Every argument in a run gets one **legal factor**: the step of the Court's own test that it is about. The list is in `src/main/resources/article10-factors.json`, which both the Java code and the Python tools read. Each entry names the paragraph it comes from. No label was chosen or changed by looking at our cases' outcomes.

## The test

The Court asks four questions in order (Article 10 § 2; *Karácsony and Others v. Hungary* [GC], § 121):

| Stage | Question | Factors |
|---|---|---|
| `interference` | Was the expression restricted at all? If not, there is no violation. | `interference` |
| `lawfulness` | Was the restriction prescribed by law? If not, there is a violation. | `legal_basis` |
| `aim` | Did it pursue a legitimate aim? If not, there is a violation. | `legitimate_aim` |
| `necessity` | Was it necessary in a democratic society? If not, there is a violation. | the 15 below |
| `none` | Outside the test | `other` |

The factors under necessity: `public_interest`, `speaker_role`, `target_status`, `prior_conduct`, `fact_or_opinion`, `good_faith`, `tone_and_form`, `reach_and_impact`, `incitement`, `competing_interest`, `domestic_reasoning`, `procedural_fairness`, `sanction`, `alternatives` and `necessity_overall`.

Exceptions to freedom of expression are construed strictly and the need for them must be established convincingly (*Karácsony*, § 132 (i)). So where the two sides are exactly even on lawfulness, aim or necessity, the State has not made its case.

The ids are the ones in `data/model-score/checklist.json`, so both scores use the same vocabulary. One was added: `necessity_overall`, for a bare claim that the restriction was or was not necessary. Without it such claims would be spread at random over the real factors.

## What a run saves

`assessments/<case>.json` holds one entry per argument, including arguments merged as duplicates:

```json
{
  "argument": {"id": "G1", "side": "government", "text": "..."},
  "factor": "interference",
  "secondFactor": null,
  "concession": true,
  "strength": 0.4,
  "category": "LAWFULNESS_AND_AIM",
  "duplicateOf": null,
  "rationale": "..."
}
```

- `factor`: always one id from the list. It says what the argument is about, not whether it is right.
- `secondFactor`: a second id, only when the argument makes a separate point there. Otherwise `null`.
- `concession`: `true` when the argument mainly admits something that helps the other side.
- `strength`: the judge's number from 0 to 1, before any weights.
- `category`: the old broad category, now derived from `factor`.

`graphs/<case>.json` repeats `factor`, `secondFactor` and `concession` for each argument, next to its edges.

A frozen run needs `assessments`, `structures` and `graphs` for every case. An unknown `factor` makes the judge answer again for that argument, like a missing score. Files saved before this change have no `factor`, and a run reuses saved files, so score the seven older cases into a new results folder if they need labels.

## Deciding with the test

`python tools/legal_graph.py <graphs folder>` decides saved graphs with several formulas and runs no model. `legal` is the graph built on the test:

1. An argument that answers a decision gives its final strength to the factor it is about, for the applicant or for the State. An argument that only answers other arguments acts by changing their strength. A concession counts for the other side.
2. Each factor gets one value from -1 to 1 with the Quadratic Energy curve (Potyka, KR 2018), so repeating a point adds less each time.
3. If the State disputes the interference and wins that step, there is no violation. If it loses lawfulness, aim or necessity, there is a violation. A step nobody disputes is settled.

### First look at the old saved runs

19 saved graphs, but only five different cases, with the factors labelled by Claude (`pilot-labels.json`):

| Formula | Violations found | Non-violations found |
|---|---|---|
| Always "violation" | 12 of 12 | 0 of 7 |
| DF-QuAD (current) | 8 of 12 | 3 of 7 |
| Quadratic Energy | 10 of 12 | 2 of 7 |
| Euler | 10 of 12 | 2 of 7 |
| Legal test, equal weights | 11 of 12 | 1 of 7 |

None is better than the others on this evidence: a difference of one or two graphs is chance, and the same five cases repeat. The steps before necessity changed no verdict here. Nothing was adjusted after seeing this table.

## Fitting the weights

`python tools/fit_weights.py <graphs folder>` needs `pip install scipy`. It compares every formula with "always violation" on the 100 test cases and fits the weights with a linear program. The top of the file explains the method and how overfitting is held back.

The program is linear although the graph is not: the verdict depends only on which side has more energy at the root, and that is a weighted sum. So nothing is approximated at that level. The strengths of the arguments below it are fixed by the frozen run.

Checked on made-up runs of the same 140 cases (averages of 12 or 20 runs, balanced accuracy, 50 is no skill):

| Made-up pattern | Quadratic Energy | Legal, fitted weights |
|---|---|---|
| No pattern at all | 50 | 49 |
| Weak pattern, every factor counts the same | 69 | 66 |
| Stronger pattern, every factor counts the same | 82 | 81 |
| Only "truth and care" matters | 61 | 67 |

So fitting does not invent skill, costs a little when there is nothing to learn, and helps when some factors really count more. The legal graph without fitting did worse than Quadratic Energy in the weak and stronger rows (60 and 68), because losing any one step is enough for a violation. These numbers say nothing about real cases. On the real 100, one non-violation moves the score by 3.3 points, so only a large difference between two formulas means something.
