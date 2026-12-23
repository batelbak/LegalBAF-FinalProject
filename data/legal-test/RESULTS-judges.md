# Does a weaker judge gain more from learned boosts?

Tamir's question, 23 December: a strong judge may gain nothing from the boosts while a weak one gains a lot, so that weak plus boosts wins. Produce this for any run with `python tools/compare_judges.py <reference run>/graphs <run>/graphs ...` (a few minutes per run). Method, folds and settings are those of `fit_boosts.py`, unchanged. The 100 cases have been looked at many times, so all of this is exploratory.

Balanced accuracy on the 100 test cases:

| | qwen4:35b-a3b | gpt-oss:20b |
|---|---|---|
| Current formula | 72.0 (59 to 84) | 67.1 (55 to 78) |
| Violations / non-violations found | 71% / 73% | 54% / 80% |
| With learned boosts, first split | 68.0 (55 to 80) | 71.6 (61 to 81) |
| Violations / non-violations found | 69% / 67% | 56% / 87% |
| Boosts minus no boosts, first split | -3.9 (-11.8 to +1.2) | +4.5 (-1.2 to +12.5) |
| With boosts, mean of 20 splits (range) | 71.0 (68.0 to 72.5) | 68.2 (64.7 to 71.6) |
| Splits where boosts were better / worse | 1 / 8 | 12 / 6 |
| Plain accuracy without / with boosts | 71% / 69% | 58% / 61% |

- **The direction fits the idea, but the gain is small and unproven.** For gpt-oss:20b the first split happens to be the best of the 20. The average gain over the splits is about 1 point, and the range on the first split includes zero.
- **Weak plus boosts did not beat strong.** gpt-oss:20b with boosts minus qwen4:35b-a3b without: -0.4 on the first split (-9.4 to +10.8), and about 4 points lower on the average of the splits.
- **gpt-oss:20b is not a judge without skill.** Its 5-point gap to qwen4:35b-a3b is within chance (-16.7 to +7.6).

## Consistent or random mistakes?

Mostly random by factor, with one possible exception. The table shows how often the judge's scores in a group point the right way (50 = chance, below 50 = the wrong way).

| Group | qwen4:35b-a3b | gpt-oss:20b | Boosts for gpt-oss:20b in the five folds |
|---|---|---|---|
| Lawfulness and aim | 57 (41 to 74) | 44 (31 to 57) | 0.17 to 0.62 |
| Topic and people | 67 (53 to 81) | 65 (50 to 78) | 0.57 to 1.00 |
| Truth and care | 54 (35 to 71) | 57 (44 to 70) | 0.39 to 1.00 |
| Form and harm | 41 (21 to 61) | 37 (4 to 70) | 0.00 to 1.00 |
| Domestic decision | 76 (65 to 86) | 64 (48 to 78) | 0.90 to 1.00 |
| Sanction | 64 (42 to 83) | 52 (32 to 72) | 1.00 |
| Necessity in general | 40 (19 to 61) | 55 (36 to 74) | 1.00 |

Every fold turned down gpt-oss:20b's scores on lawfulness and aim. That is the one consistent sign, and its range still includes chance. gpt-oss:20b also gives most arguments 0.6 to 0.8, so its scores separate strong from weak arguments less. A boost for a whole group cannot repair that.

## Could unreliable factor labels hold the boosts back?

Possibly. The two judges agree on the main factor for only 49% of the arguments. With gpt-oss:20b's scores but qwen4:35b-a3b's labels, the boosts reach 72.7 on the first split (+5.7, range 0.0 to 14.1) and 71.5 on average over 10 splits (64.3 to 74.9), against 67.1 without boosts. This was tried afterwards, needs both models, and does not beat qwen4:35b-a3b alone. It shows only that better labels may help.
