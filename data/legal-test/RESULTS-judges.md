# Does a weaker judge gain more from learned boosts?

Tamir's question, 23 December: a strong judge may gain nothing from the boosts while a weak one gains a lot, so that weak plus boosts wins. Produce this for any run with `python tools/compare_judges.py <reference run>/graphs <run>/graphs ...` (a few minutes per run). Method, folds and settings are those of `fit_boosts.py`, unchanged. The 100 cases have been looked at many times, so all of this is exploratory.

Balanced accuracy on the 100 test cases, best judge first:

| | qwen4:35b-a3b | gpt-oss:20b | Qwen3:4b-instruct | mistral |
|---|---|---|---|---|
| Current formula | 72.0 (59 to 84) | 67.1 (55 to 78) | 64.5 (52 to 76) | 59.4 (47 to 73) |
| Violations / non-violations found | 71% / 73% | 54% / 80% | 62% / 67% | 59% / 60% |
| With learned boosts, first split | 68.0 (55 to 80) | 71.6 (61 to 81) | 66.9 (53 to 79) | 55.5 (42 to 69) |
| Violations / non-violations found | 69% / 67% | 56% / 87% | 67% / 67% | 58% / 53% |
| Boosts minus no boosts, first split | -3.9 (-11.8 to +1.2) | +4.5 (-1.2 to +12.5) | +2.4 (-7.6 to +12.7) | -3.9 (-12.4 to +2.4) |
| **With boosts, mean of 20 splits (range)** | 71.0 (68.0 to 72.5) | 68.2 (64.7 to 71.6) | 64.1 (56.7 to 69.2) | 57.9 (54.9 to 62.4) |
| **Average gain over the splits** | -1.0 | +1.1 | -0.4 | -1.5 |
| Splits where boosts were better / worse | 1 / 8 | 12 / 6 | 6 / 14 | 5 / 13 |
| Plain accuracy without / with boosts | 71% / 69% | 58% / 61% | 63% / 67% | 59% / 57% |
| Minus qwen4:35b-a3b, both without boosts | | -4.9 (-16.7 to +7.6) | -7.5 (-22.5 to +7.6) | -12.5 (-25.9 to +0.8) |
| With boosts, minus qwen4:35b-a3b without | | -0.4 (-9.4 to +10.8) | -5.1 (-20.4 to +10.2) | -16.5 (-31.6 to -1.8) |

- **Weaker judges do not gain more here.** The two weakest gain nothing on average. The average gains, between -1.5 and +1.1, are all small next to the uncertainty.
- **Weak plus boosts did not beat strong**, for any of the weaker judges. mistral with boosts is clearly worse than qwen4:35b-a3b without.
- **mistral is close to a judge without skill.** Its range includes 50. Boosts can only reweigh the information in a judge's scores, so there is little for them to work with.
- The gaps between the judges without boosts are within chance, though mistral's only just.

## Consistent or random mistakes?

Mostly random by factor. The table shows how often the judge's scores in a group point the right way (50 = chance, below 50 = the wrong way).

| Group | qwen4:35b-a3b | gpt-oss:20b | Qwen3:4b-instruct | mistral | Boosts, gpt-oss:20b | Boosts, Qwen3:4b-instruct | Boosts, mistral |
|---|---|---|---|---|---|---|---|
| Lawfulness and aim | 57 (41 to 74) | 44 (31 to 57) | 53 (39 to 66) | 46 (28 to 64) | 0.17 to 0.62 | 0.26 to 0.84 | 0.54 to 1.00 |
| Topic and people | 67 (53 to 81) | 65 (50 to 78) | 67 (50 to 83) | 64 (45 to 82) | 0.57 to 1.00 | 0.81 to 1.00 | 1.00 to 1.13 |
| Truth and care | 54 (35 to 71) | 57 (44 to 70) | 55 (36 to 73) | 54 (41 to 67) | 0.39 to 1.00 | 1.00 | 0.00 to 1.00 |
| Form and harm | 41 (21 to 61) | 37 (4 to 70) | 32 (14 to 52) | 54 (28 to 74) | 0.00 to 1.00 | 0.00 to 0.82 | 0.00 to 1.00 |
| Domestic decision | 76 (65 to 86) | 64 (48 to 78) | 59 (42 to 75) | 54 (33 to 73) | 0.90 to 1.00 | 1.00 | 1.00 |
| Sanction | 64 (42 to 83) | 52 (32 to 72) | 62 (40 to 81) | 46 (10 to 82) | 1.00 | 1.00 | 0.39 to 1.00 |
| Necessity in general | 40 (19 to 61) | 55 (36 to 74) | 61 (43 to 78) | 69 (49 to 88) | 1.00 | 1.00 | 1.00 to 1.06 |

No group is below 50 beyond chance for any judge. Every fold turned down lawfulness and aim for gpt-oss:20b and Qwen3:4b-instruct, and form and harm for Qwen3:4b-instruct, but this did not raise the score on cases the fit had not seen. For the first three judges form and harm was below 50, but not for mistral, so it does not look like a general problem. For mistral, two folds left everything as it was and three removed two whole groups, so the training cases do not agree on what to correct.

## Could unreliable factor labels hold the boosts back?

Possibly. gpt-oss:20b and qwen4:35b-a3b agree on the main factor for only 49% of the arguments, Qwen3:4b-instruct and qwen4:35b-a3b for 52%, and mistral and qwen4:35b-a3b for 47%. With gpt-oss:20b's scores but qwen4:35b-a3b's labels, the boosts reach 72.7 on the first split (+5.7, range 0.0 to 14.1) and 71.5 on average over 10 splits (64.3 to 74.9), against 67.1 without boosts. This was tried afterwards, needs both models, and does not beat qwen4:35b-a3b alone. It shows only that better labels may help.
