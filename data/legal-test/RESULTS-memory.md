# Does qwen4:35b-a3b remember these cases?

23 December 2026. The judgments are public, so the model may have read them in training. For each of the 140 cases it got only the facts and was asked for the case name, the year, the outcome on Article 10 and how sure it is. Reproduce with `python tools/memory_check.py report data/local/ollama-qwen4-35b-a3b-memory data/local/ollama-qwen4-35b-a3b-frozen1/graphs`.

**Little sign of memory.** It almost never names a case unless the name is written in the facts, and its direct outcome guess is much worse than our accuracy.

| | 100 test cases | All 140 |
|---|---|---|
| Says it knows the case | 70 | 95 |
| Gives a name | 89 | 123 |
| Right name (applicant and country) | 34 | 46 |
| Right name that is not written in the facts | 2 | 2 |
| Right name, and the year within 1 | 12 | 21 |

It usually invents a name that sounds right for the country. Its "I know this case" means nothing.

Balanced accuracy, with 95% ranges:

| Cases | Direct guess | Frozen run 1, current formula |
|---|---|---|
| 100 test cases | 58 (48 to 69) | 72 (59 to 84) |
| All 140 | 58 (52 to 63) | 71 (63 to 79) |
| Right name, of the 140 (46 cases, 16 non-violations) | 56 (46 to 67) | 69 (55 to 84) |
| No right name, of the 140 (94 cases, 39 non-violations) | 58 (52 to 66) | 71 (62 to 80) |

- The direct guess is "violation" for almost every case: 95% of the violations and 20% of the non-violations come out right.
- Among the 100, frozen run 1 is not better on the cases it named: 60 against 76, a difference of -16 (-44 to +12). Only 4 of the 34 named cases are non-violations, so this split is too small to conclude anything. Over the 140 the difference is -2 (-19 to +14).

By year of the judgment, over all 140 (the last two columns are balanced accuracy):

| Year | Cases | Non-violations | Direct guess | Frozen run 1 |
|---|---|---|---|---|
| Until 2009 | 35 | 7 | 45 (38 to 50) | 54 (34 to 73) |
| 2010 to 2017 | 53 | 28 | 57 (49 to 64) | 64 (51 to 77) |
| 2018 to 2022 | 38 | 15 | 63 (53 to 77) | 83 (71 to 96) |
| 2023 and later | 14 | 5 | 70 (50 to 90) | 84 (63 to 100) |

If memory drove the score, older and more discussed judgments should do better. They do worse.

## Limits

- This cannot prove that there is no memory. A model can lean towards an outcome without being able to name the case.
- The model came out on 4 December 2026 and we found no published training cutoff. So we cannot say that any of the 140 is newer than its training data. Only two are from 2026, too few to score apart.
- The name check is a rule: a distinctive word of the applicant's name and the right country. One of the 2 hidden names is a magazine publisher whose facts do mention the magazine, so 2 is an upper estimate.
- Only qwen4:35b-a3b was asked, without thinking mode.
