# Fitting results on frozen run 1

Run: `data/local/ollama-qwen4-35b-a3b-frozen1` (commit 3402bda), one run of one model. Reproduce the first table with `python tools/fit_weights.py data/local/ollama-qwen4-35b-a3b-frozen1/graphs`.

The fitting method was written before this run existed and was not changed afterwards. Weights and the penalty were chosen inside the training part of each fold. The 40 extra cases were only trained on. Outcomes are read from the case lists and used only to train and to score.

## The five planned comparisons, on the 100 test cases

| Formula | Balanced accuracy (95% range) | Violations found | Non-violations found | Plain accuracy |
|---|---|---|---|---|
| Always "violation" | 50.0 | 100% | 0% | 85% |
| DF-QuAD, the current formula, no fitting | 72.0 (59 to 84) | 71% | 73% | 71% |
| Euler | 69.4 (57 to 80) | 59% | 80% | 62% |
| Quadratic Energy | 67.3 (55 to 79) | 61% | 73% | 63% |
| Legal test, equal weights | 64.1 (51 to 76) | 68% | 60% | 67% |
| Legal test, fitted weights | 71.0 (60 to 80) | 55% | 87% | 60% |

Differences in balanced accuracy, comparing the same cases (95% range):

| | Difference |
|---|---|
| Fitted minus current | -1.0 (-10.0 to 9.6) |
| Fitted minus legal with equal weights | +6.9 (-8.8 to 22.5) |
| Current minus always "violation" | +22.0 (9.2 to 33.7) |
| Fitted minus always "violation" | +21.0 (10.2 to 30.0) |

If outcomes are shuffled among the cases, a score as high as the current formula's or the fitted one's comes up about 2 times in 1,000. The ranges treat the fitted verdicts as given, so they leave out the luck of the split: 19 other splits give 68.8 to 75.1 for the fitted weights.

- **Fitting did not beat the current formula.** It finds more non-violations and fewer violations, which is a different balance and not more skill.
- **There is little sign that some factors count more.** In four of the five folds the weights came out equal or nearly so.
- **No visible overfitting:** 75.1 on the training cases against 71.0 on the test cases.
- **Plain accuracy is below the 85% of always "violation"** for every formula.

## Where the skill comes from (looked at afterwards)

- With every judge score set to 0.5, the current formula drops from 72.0 to 58.0 (45 to 70). Most of the skill is in the judge's scores, not in the links.
- The number of arguments on each side, with no model, gives 55.3.
- The average score of the State's arguments minus the applicant's, with no graph, gives 71.8. The highest score on each side gives 75.7 (63 to 87). That is the best of the simple measures tried here, so part of it is luck.

## How much depends on the links

| Links used | Current formula | Fitted weights |
|---|---|---|
| Majority of 3 shuffles (the run) | 72.0 | 71.0 |
| Shuffle 1, 2, 3 alone | 72.5, 65.9, 67.8 | 69.2, 70.0, 67.1 |
| Kept if any shuffle has it | 64.9 | 72.7 |
| Kept only if all three agree | 72.0 | 68.2 |
| Arguments linked only to other arguments left out | 73.5 | 73.9 |
| The same arguments moved to their own side's decision | 69.2 | 67.8 |
| No links: every argument supports its own side | 67.5 | 67.8 |

Leaving out the links between arguments costs nothing measurable. All of these are within chance of each other. The links were rebuilt from `link-votes`; the rebuilt majority graph matches the saved one in 139 of 140 cases.

## How many things were tried

Five formulas as planned. Then, to understand the result: 8 measures without a full graph or with constant scores, and 8 other ways to use the links, each with four formulas. No setting was picked from these.

## Limits

- 15 non-violations: one of them moves balanced accuracy by 3.3 points.
- The model may remember some of these judgments. A text search of its rationales found none that states this case's real outcome, but that does not rule it out.
- One model and one run. A second frozen run would show how much the judge's scores themselves vary.

# Learned boosts on top of the judge's scores (23 December, Tamir's idea)

Exploratory: these 100 cases had already been looked at in many ways. Reproduce with `python tools/fit_boosts.py data/local/ollama-qwen4-35b-a3b-frozen1/graphs --splits 20`.

DF-QuAD stays as it is, and every argument gets two numbers: the judge's score, and a learned boost for its group of legal factors (7 groups). The score used is `1 - (1 - score) ^ boost`. A boost of 1 changes nothing, 2 counts the argument twice, 0 removes it.

This is not strictly a linear program, because DF-QuAD is not linear in the boosts. It is a series of linear programs, each finding a small step that is kept only if it helps on the real formula.

| Formula | Balanced accuracy (95% range) | Violations found | Non-violations found | Plain accuracy |
|---|---|---|---|---|
| Always "violation" | 50.0 | 100% | 0% | 85% |
| DF-QuAD | 72.0 (59 to 84) | 71% | 73% | 71% |
| DF-QuAD with learned boosts | 68.0 (55 to 80) | 69% | 67% | 69% |

- **No improvement:** boosts minus no boosts is -3.9 (95% range -11.8 to +1.2), from 6 changed verdicts. Over 20 ways to split the folds, the result was the same as DF-QuAD in 11, lower in 8 and higher in 1 (72.5).
- **Three of the five folds chose boosts of 1**, so the training cases themselves gave no reason to change anything.
- **The method can find a pattern when there is one.** On made-up runs where the judge scored one group in favour of the wrong side, it gained 13 to 35 points (12 runs at each of 3 strengths). Where the scores were noisy but not wrong, it gained nothing, as here. So this run shows no group of factors that the judge scores wrongly in a consistent way, as far as 140 cases can tell.
- **Why not simply pick the best boosts on all 100 cases?** The best of 5,000 random sets scores 82.5 that way, but those are the cases it was picked on. The honest test above gives 68.

One version was run on the real cases, with nothing adjusted afterwards. To confirm any later gain: fix the formula first, then test it once on fresh cases with enough non-violations.
