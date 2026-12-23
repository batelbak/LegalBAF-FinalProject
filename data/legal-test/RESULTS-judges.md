# Does a weaker judge gain more from learned boosts?

Tamir's question, 23 December: a strong judge may gain nothing from the boosts while a weak one gains a lot, so that weak plus boosts wins. Produce this for any run with `python tools/compare_judges.py <reference run>/graphs <run>/graphs ...` (a few minutes per run). Method, folds and settings are those of `fit_boosts.py`, unchanged. The 100 cases have been looked at many times, so all of this is exploratory.

Balanced accuracy on the 100 test cases, best judge first:

| | qwen4:35b-a3b | qwen3.8:27b | gpt-oss:20b | Qwen3:4b-instruct | mistral |
| --- | --- | --- | --- | --- | --- |
| Current formula | 72.0 (59 to 84) | 68.6 (56 to 81) | 67.1 (55 to 78) | 64.5 (52 to 76) | 59.4 (47 to 73) |
| Violations / non-violations found | 71% / 73% | 71% / 67% | 54% / 80% | 62% / 67% | 59% / 60% |
| With learned boosts, first split | 68.0 (55 to 80) | 75.3 (63 to 85) | 71.6 (61 to 81) | 66.9 (53 to 79) | 55.5 (42 to 69) |
| Violations / non-violations found | 69% / 67% | 71% / 80% | 56% / 87% | 67% / 67% | 58% / 53% |
| Boosts minus no boosts, first split | -3.9 (-11.8 to +1.2) | +6.7 (-1.2 to +17.3) | +4.5 (-1.2 to +12.5) | +2.4 (-7.6 to +12.7) | -3.9 (-12.4 to +2.4) |
| **With boosts, mean of 20 splits (range)** | 71.0 (68.0 to 72.5) | 73.5 (66.3 to 78.0) | 68.2 (64.7 to 71.6) | 64.1 (56.7 to 69.2) | 57.9 (54.9 to 62.4) |
| **Average gain over the splits (95% range)** | -1.0 (-2.8 to +0.2) | +4.8 (-0.7 to +11.5) | +1.2 (-2.8 to +6.2) | -0.4 (-8.0 to +5.6) | -1.5 (-8.5 to +3.5) |
| Splits where boosts were better / worse | 1 / 8 | 17 / 2 | 12 / 6 | 6 / 14 | 5 / 13 |
| Plain accuracy without / with boosts | 71% / 69% | 70% / 72% | 58% / 61% | 63% / 67% | 59% / 57% |
| Minus qwen4:35b-a3b, both without boosts |  | -3.3 (-12.0 to +2.9) | -4.9 (-16.7 to +7.6) | -7.5 (-22.5 to +7.6) | -12.5 (-25.9 to +0.8) |
| With boosts, minus qwen4:35b-a3b without |  | +3.3 (-8.6 to +16.1) | -0.4 (-9.4 to +10.8) | -5.1 (-20.4 to +10.2) | -16.5 (-31.6 to -1.8) |

## Conclusion across the five judges

- **Boosts are not a general way to gain accuracy.** The average over the five judges is +0.6 points (-2.7 to +3.3). No judge's gain is clear of zero.
- **Weaker judges do not gain more.** The two weakest gain nothing. The one visible gain is for qwen3.8:27b, the second best.
- **qwen3.8:27b is worth one fresh test.** Boosts helped it in 17 of 20 splits. With the factor labels scrambled over all its arguments, 12 trials gained between -3.4 and +4.7, against +6.2 with the real labels on the same 4 splits. So the labels seem to matter. But it is the best of five judges, the range includes zero, and with boosts it is not clearly better than qwen4:35b-a3b without (+3.3, -8.6 to +16.1).
- **mistral is close to a judge without skill.** Its range includes 50, and boosts can only reweigh the information in a judge's scores.
- Without boosts, every other judge's gap to qwen4:35b-a3b is within chance.

**The fresh test:** `boosts-qwen3.8-27b.json` fixes the boosts now, fitted on all 140 cases. They should be tried once, unchanged, on new cases, next to qwen3.8:27b and qwen4:35b-a3b without boosts. Until then, use no boosts.

## Consistent or random mistakes?

Mostly random by factor. The table shows how often the judge's scores in a group point the right way (50 = chance, below 50 = the wrong way).

| Group | qwen4:35b-a3b | qwen3.8:27b | gpt-oss:20b | Qwen3:4b-instruct | mistral | Boosts, qwen3.8:27b | Boosts, gpt-oss:20b | Boosts, Qwen3:4b-instruct | Boosts, mistral |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Lawfulness and aim | 57 (41 to 74) | 47 (29 to 66) | 44 (31 to 57) | 53 (39 to 66) | 46 (28 to 64) | 0.07 to 0.88 | 0.17 to 0.62 | 0.26 to 0.84 | 0.54 to 1.00 |
| Topic and people | 67 (53 to 81) | 78 (64 to 90) | 65 (50 to 78) | 67 (50 to 83) | 64 (45 to 82) | 0.37 to 0.93 | 0.57 to 1.00 | 0.81 to 1.00 | 1.00 to 1.13 |
| Truth and care | 54 (35 to 71) | 64 (48 to 77) | 57 (44 to 70) | 55 (36 to 73) | 54 (41 to 67) | 1.00 | 0.39 to 1.00 | 1.00 | 0.00 to 1.00 |
| Form and harm | 41 (21 to 61) | 67 (46 to 87) | 37 (4 to 70) | 32 (14 to 52) | 54 (28 to 74) | 0.00 to 0.61 | 0.00 to 1.00 | 0.00 to 0.82 | 0.00 to 1.00 |
| Domestic decision | 76 (65 to 86) | 77 (63 to 90) | 64 (48 to 78) | 59 (42 to 75) | 54 (33 to 73) | 1.00 to 1.13 | 0.90 to 1.00 | 1.00 | 1.00 |
| Sanction | 64 (42 to 83) | 67 (45 to 87) | 52 (32 to 72) | 62 (40 to 81) | 46 (10 to 82) | 0.15 to 0.46 | 1.00 | 1.00 | 0.39 to 1.00 |
| Necessity in general | 40 (19 to 61) | 67 (50 to 81) | 55 (36 to 74) | 61 (43 to 78) | 69 (49 to 88) | 1.00 | 1.00 | 1.00 | 1.00 to 1.06 |

No group is below 50 beyond chance for any judge. For qwen3.8:27b the folds agree on what to change: form and harm, sanction, and lawfulness and aim are turned down in all five. Its scores in the first two do point the right way on their own, so this is not a repair of wrong scores; they may add little beside the other groups, or shift the balance between the two verdicts. For gpt-oss:20b and Qwen3:4b-instruct every fold also turned down lawfulness and aim, without a clear gain. For mistral the folds do not agree.

## Could unreliable factor labels hold the boosts back?

Possibly. gpt-oss:20b and qwen4:35b-a3b agree on the main factor for only 49% of the arguments, Qwen3:4b-instruct and qwen4:35b-a3b for 52%, and mistral and qwen4:35b-a3b for 47%. qwen3.8:27b agrees with it for 72%, and is the judge that gains, but qwen4:35b-a3b itself gains nothing. With gpt-oss:20b's scores but qwen4:35b-a3b's labels, the boosts reach 72.7 on the first split (+5.7, range 0.0 to 14.1) and 71.5 on average over 10 splits (64.3 to 74.9), against 67.1 without boosts. This was tried afterwards, needs both models, and does not beat qwen4:35b-a3b alone. It shows only that better labels may help.
