# Does a weaker judge gain more from learned boosts?

Tamir's question, 23 December: a strong judge may gain nothing from the boosts while a weak one gains a lot, so that weak plus boosts wins. Produce this for any run with `python tools/compare_judges.py <reference run>/graphs <run>/graphs ...` (a few minutes per run). Method, folds and settings are those of `fit_boosts.py`, unchanged. The 100 cases have been looked at many times, so all of this is exploratory.

Balanced accuracy on the 100 test cases, best judge first:

| | qwen4:35b-a3b | gpt-oss:20b | Qwen3:4b-instruct |
|---|---|---|---|
| Current formula | 72.0 (59 to 84) | 67.1 (55 to 78) | 64.5 (52 to 76) |
| Violations / non-violations found | 71% / 73% | 54% / 80% | 62% / 67% |
| With learned boosts, first split | 68.0 (55 to 80) | 71.6 (61 to 81) | 66.9 (53 to 79) |
| Violations / non-violations found | 69% / 67% | 56% / 87% | 67% / 67% |
| Boosts minus no boosts, first split | -3.9 (-11.8 to +1.2) | +4.5 (-1.2 to +12.5) | +2.4 (-7.6 to +12.7) |
| **With boosts, mean of 20 splits (range)** | 71.0 (68.0 to 72.5) | 68.2 (64.7 to 71.6) | 64.1 (56.7 to 69.2) |
| **Average gain over the splits** | -1.0 | +1.1 | -0.4 |
| Splits where boosts were better / worse | 1 / 8 | 12 / 6 | 6 / 14 |
| Plain accuracy without / with boosts | 71% / 69% | 58% / 61% | 63% / 67% |
| Minus qwen4:35b-a3b, both without boosts | | -4.9 (-16.7 to +7.6) | -7.5 (-22.5 to +7.6) |
| With boosts, minus qwen4:35b-a3b without | | -0.4 (-9.4 to +10.8) | -5.1 (-20.4 to +10.2) |

- **A weaker judge does not gain more here.** The weakest of the three gains nothing on average, and its first split looks better than most of the others. The average gains, between -1.0 and +1.1, are all small next to the uncertainty.
- **Weak plus boosts did not beat strong**, for either weaker judge.
- **None of the judges is without skill.** The gaps between them are within chance as well.

## Consistent or random mistakes?

Mostly random by factor, with two possible exceptions. The table shows how often the judge's scores in a group point the right way (50 = chance, below 50 = the wrong way).

| Group | qwen4:35b-a3b | gpt-oss:20b | Qwen3:4b-instruct | Boosts, gpt-oss:20b | Boosts, Qwen3:4b-instruct |
|---|---|---|---|---|---|
| Lawfulness and aim | 57 (41 to 74) | 44 (31 to 57) | 53 (39 to 66) | 0.17 to 0.62 | 0.26 to 0.84 |
| Topic and people | 67 (53 to 81) | 65 (50 to 78) | 67 (50 to 83) | 0.57 to 1.00 | 0.81 to 1.00 |
| Truth and care | 54 (35 to 71) | 57 (44 to 70) | 55 (36 to 73) | 0.39 to 1.00 | 1.00 |
| Form and harm | 41 (21 to 61) | 37 (4 to 70) | 32 (14 to 52) | 0.00 to 1.00 | 0.00 to 0.82 |
| Domestic decision | 76 (65 to 86) | 64 (48 to 78) | 59 (42 to 75) | 0.90 to 1.00 | 1.00 |
| Sanction | 64 (42 to 83) | 52 (32 to 72) | 62 (40 to 81) | 1.00 | 1.00 |
| Necessity in general | 40 (19 to 61) | 55 (36 to 74) | 61 (43 to 78) | 1.00 | 1.00 |

Every fold turned down lawfulness and aim for both weaker judges, and form and harm for Qwen3:4b-instruct. Form and harm is also below 50 for all three judges. These are the only consistent signs, and every range still includes chance. Removing such groups did not raise the score on cases the fit had not seen. The three judges scored the same cases, so agreement between them is not independent proof.

## Could unreliable factor labels hold the boosts back?

Possibly. gpt-oss:20b and qwen4:35b-a3b agree on the main factor for only 49% of the arguments, and Qwen3:4b-instruct and qwen4:35b-a3b for 52%. With gpt-oss:20b's scores but qwen4:35b-a3b's labels, the boosts reach 72.7 on the first split (+5.7, range 0.0 to 14.1) and 71.5 on average over 10 splits (64.3 to 74.9), against 67.1 without boosts. This was tried afterwards, needs both models, and does not beat qwen4:35b-a3b alone. It shows only that better labels may help.
