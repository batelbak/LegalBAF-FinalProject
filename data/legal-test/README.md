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
